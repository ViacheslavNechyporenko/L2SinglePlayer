/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Talk to the local llama.cpp servers (llm\start_llm.bat): chat model on :8080, background model on :8081 (R4-fix). No Mobius core API here.
 */
package org.l2jmobius.gameserver.aibots;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Chat replies through the local LLM - an agent with tools (ARCHITECTURE 16).
 * <ul>
 * <li>One request at a time (single worker thread) - the GPU serves one generation fastest; queue is bounded.</li>
 * <li>The conversation transcript is kept by AiBotManager (per conversation around a player) and passed in.</li>
 * <li>Answers are JSON (llama-server json_schema): think / lookup / addressed / say / plan of {@link AiGoals.Action} steps with
 * arguments (item, count, target). A lookup (kb / guide / shop / status / web, {@link AiTools}) runs and its result is the next message;
 * the model decides after seeing real facts. Plan arguments are checked against the KB; errors go back to the model once.</li>
 * <li>Outcomes of commanded steps come back later through {@link #requestReport} (the model tells the player what really happened).</li>
 * <li>If the LLM is not running, the bot answers with a short canned line, so the game never waits for it.</li>
 * <li>R4: a priority queue - a real player's line first ({@link Prio#PLAYER}), then bot-to-bot talk ({@link Prio#BOT}), then the
 * background "life" jobs of {@link AiLife} ({@link Prio#LIFE}: biographies, memories, chronicle, strategy), at most one of them
 * waiting at a time, so a slow 8B model never makes a player wait behind a pile of background work.</li>
 * <li>R4-fix (U1, P1): two lanes. The chat lane (life.ini {@code ChatUrl}, the fast 4B model on the GPU) answers players and bots; the life
 * lane ({@code LifeUrl}, the 8B model on the CPU, own thread) writes biographies, memories, chapters and strategies. Without a running life
 * server the background jobs share the chat lane, and a player's line ABORTS the background generation that is running there (the
 * streamed HTTP request is closed, llama.cpp stops generating) - the job goes back into the queue and runs again later.</li>
 * <li>Core 28.11 (LLM quiz «вариант 2»): background jobs named in life.ini {@code ChatLaneJobs} (default DEATH ANALYSIS, MEMORY) run on the
 * chat lane even with the life server up - seconds on the GPU instead of a minute on the CPU. They never get in the way: one at a time,
 * started only when the chat lane runs and awaits nothing, not within {@code ChatJobQuietSeconds} after a player's line (a job that was
 * waiting then waits on), at most {@code ChatJobsPerMinute}, lowest priority; a player's line aborts one that runs
 * ({@link #chatJobMayStart}).</li>
 * <li>Owner quiz 14.12 evening: the chat server has two slots (llm\slots_4b.txt, {@link AiLlmSlots}). With 2+ slots and life.ini
 * {@code ParallelJobs} the jobs of {@code ChatLaneJobs} go to the second slot ({@link Lane#PARALLEL}, own thread): at once, beside the
 * chat, never aborted by a player's line; still one at a time and at most {@code ChatJobsPerMinute}.</li>
 * </ul>
 * Game facts come only from the game state, the journal and the tools - never from the model's memory.
 */
public final class AiLlm
{
	private static final Logger LOGGER = Logger.getLogger(AiLlm.class.getName());
	/** Returned by {@link #call} when a player's line aborted this (background or bot) generation. */
	private static final Object PREEMPTED = new Object();
	/** A background job aborted this many times is dropped (the next tick schedules it again). */
	private static final int MAX_PREEMPTS = 6;
	private static final int MAX_QUEUE = 20;
	private static final String[] FALLBACK_RU =
	{
		"щас занят, позже",
		"ага",
		"не, я мобов бью",
		"чего?",
		"давай потом"
	};
	private static final String[] FALLBACK_EN =
	{
		"busy now, later",
		"yeah",
		"farming, brb",
		"what?",
		"later m8"
	};

	private final HttpClient _http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();

	/**
	 * Where a generation runs: the chat model (fast, GPU), the background model (slow, CPU, own thread) or (owner quiz 14.12 evening)
	 * the second slot of the chat model - the same server, own thread, a player's line does not abort it.
	 */
	enum Lane
	{
		CHAT,
		LIFE,
		PARALLEL
	}

	/** One running HTTP generation; {@link #abort} closes its stream (llama.cpp stops generating when the client is gone). */
	private static final class Call
	{
		final Prio prio;
		volatile java.io.InputStream in;
		volatile java.util.concurrent.CompletableFuture<?> future;
		volatile boolean preempted;
		volatile boolean timedOut;

		Call(Prio prio)
		{
			this.prio = prio;
		}

		void abort(boolean preempt)
		{
			if (preempt)
			{
				preempted = true;
			}
			else
			{
				timedOut = true;
			}
			final java.util.concurrent.CompletableFuture<?> pending = future;
			if (pending != null)
			{
				pending.cancel(true); // Before the answer starts (prompt processing): JDK 16+ aborts the exchange.
			}
			final java.io.InputStream stream = in;
			if (stream != null)
			{
				try
				{
					stream.close();
				}
				catch (Exception e)
				{
					// The stream is gone anyway.
				}
			}
		}
	}
	/** Queue priority: lower runs first. */
	enum Prio
	{
		PLAYER,
		BOT,
		LIFE
	}

	/** One queued generation; ordered by priority, then by arrival. */
	private static final class Job implements Runnable, Comparable<Job>
	{
		private static final AtomicLong SEQ = new AtomicLong();
		final Prio prio;
		final long seq = SEQ.incrementAndGet();
		final Runnable body;
		int preempts;

		Job(Prio prio, Runnable body)
		{
			this.prio = prio;
			this.body = body;
		}

		@Override
		public void run()
		{
			body.run();
		}

		@Override
		public int compareTo(Job o)
		{
			return prio != o.prio ? Integer.compare(prio.ordinal(), o.prio.ordinal()) : Long.compare(seq, o.seq);
		}
	}

	private final ThreadPoolExecutor _worker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new PriorityBlockingQueue<>(), r ->
	{
		final Thread t = new Thread(r, "AiLlm");
		t.setDaemon(true);
		return t;
	});
	/** Background lane: its own thread, used only while the life server (life.ini LifeUrl) answers /health. */
	private final ThreadPoolExecutor _lifeWorker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new PriorityBlockingQueue<>(), r ->
	{
		final Thread t = new Thread(r, "AiLlm-life");
		t.setDaemon(true);
		return t;
	});
	/** Owner quiz 14.12 evening: the second slot of the chat server - one background job of ChatLaneJobs at a time, beside the chat. */
	private final ThreadPoolExecutor _slotWorker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new PriorityBlockingQueue<>(), r ->
	{
		final Thread t = new Thread(r, "AiLlm-slot2");
		t.setDaemon(true);
		return t;
	});
	/** Owner quiz 14.12 evening: how many slots the chat server has (GET /props). */
	private final AiLlmSlots _slots = new AiLlmSlots();
	/** Closes generations that ran past their timeout (a streamed answer has no total HTTP timeout). */
	private final java.util.concurrent.ScheduledExecutorService _watchdog = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r ->
	{
		final Thread t = new Thread(r, "AiLlm-watchdog");
		t.setDaemon(true);
		return t;
	});
	private final AtomicInteger _queued = new AtomicInteger();
	private final AtomicInteger _lifeQueued = new AtomicInteger();
	private final AtomicInteger _decisionQueued = new AtomicInteger(); // Core 06.11: bot decisions (strategy, quest rescue).
	/** Player lines waiting or running on the chat lane (background work on the shared lane waits for 0). */
	private final AtomicInteger _playerQueued = new AtomicInteger();
	/** Core 28.11: background jobs on the chat lane by life.ini ChatLaneJobs, waiting or running (at most one). */
	private final AtomicInteger _chatJobQueued = new AtomicInteger();
	/** Core 28.11: when the last player's line was queued - chat-lane background jobs keep quiet after it. */
	private volatile long _lastPlayerAt;
	/** Core 28.11: start times of chat-lane background jobs within the last minute (ChatJobsPerMinute). */
	private final java.util.ArrayDeque<Long> _chatJobStarts = new java.util.ArrayDeque<>();
	private volatile long _llmDownUntil = 0;
	private volatile long _lifeDownUntil = 0;
	/** The generation running on the chat lane right now (what a player's line may abort). */
	private volatile Call _chatRunning;
	private volatile boolean _lifeUp;
	private volatile long _lifeCheckedAt;

	AiLlm()
	{
	}

	/** What the model decided for one incoming line. */
	public record Decision(boolean addressed, String say, List<AiGoals.Step> plan, String feeling, boolean fight, String lesson, String lever, String mind)
	{
		Decision(boolean addressed, String say, List<AiGoals.Step> plan, String feeling, boolean fight, String lesson, String lever)
		{
			this(addressed, say, plan, feeling, fight, lesson, lever, "none");
		}

		Decision(boolean addressed, String say, List<AiGoals.Step> plan)
		{
			this(addressed, say, plan, "спокоен", false, "", "none");
		}
	}

	/**
	 * R4-fix P1: what a lesson in words changes in the code ({@link AiBotManager} applies it): none, avoid_place (the zone is avoided
	 * 3 h), rest_more (rest to 90% / sit below 55%), careful (risk SAFE), bolder (risk BOLD).
	 */
	static final String[] LEVERS =
	{
		"none",
		"avoid_place",
		"rest_more",
		"careful",
		"bolder"
	};

	/** Feelings the model may report about the last line (AiPersona.feel turns them into affinity). */
	static final String[] FEELINGS =
	{
		"спокоен",
		"рад",
		"тронут",
		"раздражён",
		"оскорблён",
		"в ярости",
		"напуган"
	};

	/**
	 * Asks the model (agent loop, see class doc) whether the line is addressed to this bot, what to say and what to do.
	 * Runs on the single worker thread; {@code onDone} is called there (never with null).
	 * @param bot the bot (its tools read its state)
	 * @param persona description of the bot
	 * @param state current bot state (HP, place, mode, journal)
	 * @param speaker who wrote the line (player or another bot)
	 * @param speakerIsPlayer commands are accepted only from real players
	 * @param channel human-readable channel name
	 * @param transcript recent lines of this conversation, oldest first ("Name: text")
	 * @param text the line
	 * @param mentioned the bot was mentioned by name (then it must answer)
	 * @param onInterim receives a short line said while a slow tool (web) runs ("ща гляну"); may be {@code null}
	 * @param onDone receives the decision
	 */
	void requestDecision(AiBot bot, String persona, String state, String speaker, boolean speakerIsPlayer, String channel, List<String> transcript, String text, boolean mentioned, Consumer<String> onInterim, Consumer<Decision> onDone)
	{
		final String name = bot.getName();
		if (!enqueue(name, text))
		{
			return;
		}
		// ADR-0038: a live player's translit reaches the PROMPT in Cyrillic (the line and the transcript); every check below - the right to
		// powers, the relayed orders, the strong model's offer - keeps the line as it was said ({@code text}).
		final Predicate<String> isName = speakerIsPlayer ? names(name, speaker, transcript) : null;
		final String heard = speakerIsPlayer ? forModel(text, isName) : text;
		final List<String> lines = speakerIsPlayer ? forModel(transcript, isName) : transcript;
		final Prio prio = speakerIsPlayer ? Prio.PLAYER : Prio.BOT;
		final Job[] self = new Job[1];
		self[0] = new Job(prio, () ->
		{
			boolean requeued = false;
			try
			{
				Decision decision = null;
				final CloudTurn turn = new CloudTurn(speaker);
				if ((System.currentTimeMillis() >= _llmDownUntil) || cloudLane(name, prio, speaker))
				{
					// Core 18.11 «живые разговоры» (quiz 18.11: «отдельный режим»): talk goes to the conversation prompt; a request to do
					// something (by the words, or the conversation says request=true) goes to the agent with its tools and actions.
					// ADR-0094: a bot with the cloud model has one mind - every line of a live player goes to the agent, which can act; only a
					// question about its own past stays a talk (21.12: "take the control" was judged a chat, where nothing can be done).
					if (!(cloudLane(name, prio, speaker) && (AiDossier.topic(heard) == null)) && !looksLikeRequest(text) && !looksLikeRequest(heard) && !AiPowersQuick.forAgent(bot, speaker, text) && !(asksBody(heard) && cloudLane(name, prio, speaker))) // ADR-0039: the owner names a power.
					{
						decision = converse(bot, persona, state, speaker, speakerIsPlayer, channel, lines, heard, mentioned, prio, turn);
					}
					if (decision == null)
					{
						decision = agent(bot, persona, state, speaker, speakerIsPlayer, channel, lines, heard, text, mentioned, onInterim, prio, turn);
					}
					decision = cloudAfter(bot, speaker, text, turn, decision);
				}
				else if (AiDebugLog.on(name))
				{
					AiDebugLog.log(name, "LLM", "llama-server marked DOWN for " + ((_llmDownUntil - System.currentTimeMillis()) / 1000) + " s more - model not called");
				}
				if (decision == null)
				{
					decision = mentioned ? new Decision(true, fallback(heard), List.of()) : new Decision(false, "", List.of());
					if (AiDebugLog.on(name))
					{
						AiDebugLog.log(name, "LLM", "NO MODEL ANSWER -> " + (mentioned ? "CANNED reply \"" + decision.say() + "\"" : "silent (not mentioned)"));
					}
				}
				onDone.accept(decision);
			}
			catch (Preempted e)
			{
				requeued = requeue(self[0], Lane.CHAT, name, "bot talk");
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiLlm: decision for " + name + " failed", e);
			}
			finally
			{
				if (!requeued)
				{
					done(prio);
				}
			}
		});
		submit(self[0], Lane.CHAT);
	}

	/**
	 * The outcome of a commanded step, told to the player who asked: the model phrases the true outcome in the bot's voice.
	 * Without the model the outcome itself is said (it is already a first-person sentence).
	 * @param onDone receives the line to say (never empty)
	 */
	/** @param quiet ADR-0096: the bot has already answered the request and it worked: with nothing new to say the line is "" */
	void requestReport(AiBot bot, String persona, String state, String requester, String channel, List<String> transcript, String outcome, String plain, boolean quiet, Consumer<String> onDone)
	{
		final String name = bot.getName();
		final String fallback = quiet ? "" : (plain == null) || plain.isBlank() ? outcome : plain; // ADR-0090: the line for the chat, not the fact with the word for the model.
		if (!enqueue(name, "report: " + outcome))
		{
			onDone.accept(fallback);
			return;
		}
		final List<String> lines = forModel(transcript, names(name, requester, transcript)); // ADR-0038: the players' translit in Cyrillic.
		submit(new Job(Prio.PLAYER, () ->
		{
			try
			{
				String say = null;
				if ((System.currentTimeMillis() >= _llmDownUntil) || cloudLane(name, Prio.PLAYER, requester))
				{
					final String system = "/no_think " + world() + rules(persona, RULES_PERSON) + persona + "Твой ник: " + name + ".\n" //
						+ "Сейчас ты говоришь игроку о деле: результат его просьбы или то, что тебе нужно. Это правда из игры, не меняй факты (что, сколько, у кого, куда). Одна короткая реплика в своём характере, на языке, на котором с тобой говорил игрок (по умолчанию по-русски, кириллицей). Не повторяй свои прошлые реплики.\n" //
						+ (quiet ? "Ты уже ответил ему на эту просьбу, и он сам видит, что сделано: не пересказывай ни просьбу, ни то, что сделал. Скажи только то, чего он ещё не знает (число, цену, место, отказ). Нового нет - say пустая строка.\n" : "");
					final StringBuilder user = new StringBuilder();
					user.append("Состояние: ").append(state).append('\n');
					if (!lines.isEmpty())
					{
						user.append("Разговор (старые сверху):\n");
						for (String line : lines)
						{
							user.append(line).append('\n');
						}
					}
					final List<String> own = bot.recentSaid();
					if (!own.isEmpty())
					{
						user.append("Твои последние реплики (не повторяй их): ").append(String.join(" | ", own)).append('\n');
					}
					user.append("Канал: ").append(channel).append(". Кому: ").append(requester).append(". О чём сказать: ").append(outcome).append("\nНапиши это ").append(requester).append(".");
					final List<String[]> messages = new ArrayList<>();
					messages.add(new String[]
					{
						"system",
						system
					});
					messages.add(new String[]
					{
						"user",
						user.toString()
					});
					final Object json = playerCall(name, messages, "{\"type\":\"object\",\"properties\":{\"say\":{\"type\":\"string\",\"maxLength\":200}},\"required\":[\"say\"]}", 0.7, 120, Prio.PLAYER, new CloudTurn(requester));
					if ((json != null) && (json != PREEMPTED))
					{
						say = cleanup(AiData.getString(json, "say", ""));
					}
					if ((say != null) && (repeats(say, own) != null))
					{
						if (AiDebugLog.on(name))
						{
							AiDebugLog.log(name, "LLM", "report REPEATS an own line - the plain outcome is said instead: " + say);
						}
						say = null; // R4-fix2: 30.10 Oleok thanked for 10 000 adena with his "я не трус" line for the third time.
					}
				}
				onDone.accept((say == null) || say.isBlank() ? fallback : say);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiLlm: report for " + name + " failed", e);
			}
			finally
			{
				done(Prio.PLAYER);
			}
		}), Lane.CHAT);
	}

	/** A player's line aborted the running generation; the job goes back into the queue. */
	private static final class Preempted extends RuntimeException
	{
		private static final long serialVersionUID = 1L;

		Preempted()
		{
			super(null, null, false, false);
		}
	}

	/** Queues a job; a player's line on the chat lane aborts a background or bot generation running there (U1). */
	private void submit(Job job, Lane lane)
	{
		if (job.prio == Prio.PLAYER)
		{
			_playerQueued.incrementAndGet();
			_lastPlayerAt = System.currentTimeMillis(); // Core 28.11: chat-lane background jobs keep quiet after it.
		}
		workerOf(lane).execute(job);
		if ((lane == Lane.CHAT) && (job.prio == Prio.PLAYER))
		{
			final Call running = _chatRunning;
			if ((running != null) && (running.prio != Prio.PLAYER))
			{
				running.abort(true);
			}
		}
	}

	private boolean requeue(Job job, Lane lane, String bot, String what)
	{
		if (++job.preempts > MAX_PREEMPTS)
		{
			if (AiDebugLog.on(bot))
			{
				AiDebugLog.log(bot, "LLM", "PREEMPTED " + what + " " + job.preempts + " times - dropped (scheduled again later)");
			}
			return false;
		}
		if (AiDebugLog.on(bot))
		{
			AiDebugLog.log(bot, "LLM", "PREEMPTED " + what + " by a player's line - back to the queue (" + job.preempts + ")");
		}
		workerOf(lane).execute(job);
		return true;
	}

	/** The thread of a lane: the chat lane, the background model, the second slot of the chat model (owner quiz 14.12 evening). */
	private ThreadPoolExecutor workerOf(Lane lane)
	{
		return lane == Lane.LIFE ? _lifeWorker : lane == Lane.PARALLEL ? _slotWorker : _worker;
	}

	private void done(Prio prio)
	{
		_queued.decrementAndGet();
		if (prio == Prio.PLAYER)
		{
			_playerQueued.decrementAndGet();
		}
	}

	/** @return {@code true} if nothing is queued or running (AiLife starts background work only then) */
	boolean isIdle()
	{
		return _queued.get() == 0;
	}

	/** @return {@code true} if a background job is waiting or running */
	boolean lifeBusy()
	{
		return _lifeQueued.get() > 0;
	}

	/**
	 * May AiLife start the next background job? With the life server running - always (own lane, own hardware); without it only when
	 * the shared chat lane has no player line waiting (and, with {@code onlyWhenIdle}, nothing at all).
	 */
	boolean lifeMayStart(boolean onlyWhenIdle)
	{
		if (lifeServerUp())
		{
			return true;
		}
		return onlyWhenIdle ? isIdle() : (_playerQueued.get() == 0);
	}

	/** Core 28.11: is the chat model answering (not marked down after an error)? */
	boolean chatUp()
	{
		return System.currentTimeMillis() >= _llmDownUntil;
	}

	/** Core 28.11: milliseconds left of the quiet after the last player's line (0 - quiet is over). */
	private long quietLeft()
	{
		return Math.max(0, (_lastPlayerAt + AiLife.chatJobQuietMs()) - System.currentTimeMillis());
	}

	/**
	 * Core 28.11 (LLM quiz «вариант 2»): may a background job named in life.ini ChatLaneJobs start on the chat model now? Only if the chat
	 * lane runs nothing and nothing waits there (a player's line, bot talk, a decision), no player spoke within ChatJobQuietSeconds, fewer
	 * than ChatJobsPerMinute such jobs started in the last minute and no other one waits or runs - so the player's answers, the decisions
	 * and the bots' talk do not wait behind it. Owner quiz 14.12 evening: in the second slot of the chat server ({@link #parallelJobs})
	 * it starts at once, beside the chat - still one at a time and under ChatJobsPerMinute ({@link AiLlmSlots#jobMayStart}).
	 */
	boolean chatJobMayStart()
	{
		return chatJobMayStart(parallelJobs());
	}

	/**
	 * {@link #chatJobMayStart()} for a lane already chosen (review 14.12: /props answers on another thread - the lane and the rule read the
	 * second slot once).
	 * @param parallel {@link #parallelJobs} as read when the lane was chosen
	 */
	private boolean chatJobMayStart(boolean parallel)
	{
		final boolean busy = (_chatRunning != null) || (_worker.getActiveCount() > 0) || !_worker.getQueue().isEmpty();
		final long now = System.currentTimeMillis();
		final int started;
		synchronized (_chatJobStarts)
		{
			while (!_chatJobStarts.isEmpty() && ((now - _chatJobStarts.peekFirst()) > 60_000))
			{
				_chatJobStarts.pollFirst();
			}
			started = _chatJobStarts.size();
		}
		return AiLlmSlots.jobMayStart(parallel, chatUp(), _chatJobQueued.get(), busy, quietLeft(), started, AiLife.chatJobsPerMinute());
	}

	/**
	 * Owner quiz 14.12 evening: do the jobs of life.ini ChatLaneJobs run in the second slot of the chat server now - it has 2+ slots
	 * (GET /props, {@link AiLlmSlots}) and life.ini ParallelJobs is true? The only consumer of {@link AiLife#parallelJobs}.
	 */
	boolean parallelJobs()
	{
		return AiLlmSlots.parallel(_slots.slots(AiLife.chatUrl()), AiLife.parallelJobs());
	}

	/** Owner quiz 14.12 evening: the slots of the chat server as known now (1 until /props answered). */
	int chatSlots()
	{
		return _slots.slots(AiLife.chatUrl());
	}

	/** Owner quiz 14.12 evening: has the chat server's /props been answered (or failed) at least once? */
	boolean chatSlotsKnown()
	{
		return _slots.known();
	}

	/** Owner quiz 14.12 evening: ask the chat server's slots again on the next use (after a lost connection; the harness). */
	void recheckChatSlots()
	{
		_slots.recheck();
	}

	/** @return {@code true} if the background llama-server (life.ini LifeUrl) answers /health (checked at most every 30 s) */
	boolean lifeServerUp()
	{
		final String url = AiLife.lifeUrl();
		if (url.isEmpty())
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		if ((now - _lifeCheckedAt) > 30_000)
		{
			_lifeCheckedAt = now;
			boolean up = false;
			try
			{
				final HttpRequest request = HttpRequest.newBuilder(URI.create(url + "/health")).timeout(Duration.ofSeconds(2)).GET().build();
				up = _http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode() == 200;
			}
			catch (Exception e)
			{
				up = false;
			}
			if (up != _lifeUp)
			{
				LOGGER.info("AiLlm: background model " + url + (up ? " is UP - biographies, memories, chronicle and strategy run there." : " is DOWN - background jobs share the chat model (a player's line interrupts them)."));
			}
			_lifeUp = up;
		}
		return _lifeUp;
	}

	/** Short state for //aibot list and the logs. */
	String laneText()
	{
		return "chat " + AiLife.chatUrl() + (System.currentTimeMillis() < _llmDownUntil ? " DOWN" : "") + ", background " + (AiLife.lifeUrl().isEmpty() ? "off" : AiLife.lifeUrl() + (_lifeUp ? " up" : " down (shares chat)")) + ", queued " + _queued.get() + " (players " + _playerQueued.get() + ", background " + _lifeQueued.get() + ", background on chat " + _chatJobQueued.get() + "), chat slots " + _slots.slots(AiLife.chatUrl()) + (parallelJobs() ? " (background in the second slot)" : "");
	}

	/**
	 * A background "life" generation (biography, memory, chronicle chapter, strategy): lowest priority, one at a time. Runs on the life
	 * lane when the background server is up, else on the chat lane, where a player's line aborts it and it runs again later (U1).
	 * @param bot whose debug log gets the request
	 * @param what short name of the job for the logs
	 * @param onDone receives the parsed JSON, or {@code null} (no model, error); runs on the LLM thread
	 * @return {@code false} if refused (another background job is waiting, the model is down, or the queue is full)
	 */
	boolean requestJson(String bot, String what, String system, String user, String schema, double temperature, int maxTokens, Consumer<Object> onDone)
	{
		// Core 28.11 (LLM quiz «вариант 2»): a job named in life.ini ChatLaneJobs runs on the chat model when it is free (chatJobMayStart);
		// its own counter, so the 8B's queue (lifeBusy) does not see it.
		final boolean chatJob = AiLife.onChatLane(what) && chatUp();
		// Owner quiz 14.12 evening: with 2+ slots on the chat server (and life.ini ParallelJobs) such a job runs in the second slot.
		final boolean parallel = chatJob && parallelJobs();
		final Lane lane = parallel ? Lane.PARALLEL : chatJob ? Lane.CHAT : (lifeServerUp() ? Lane.LIFE : Lane.CHAT);
		if (chatJob)
		{
			// One at a time on the chat server: the place is taken atomically (a bot's death analysis and the life tick may ask at once).
			if (!chatJobMayStart(parallel) || !_chatJobQueued.compareAndSet(0, 1))
			{
				return false;
			}
			if (!enqueue(bot, what))
			{
				_chatJobQueued.decrementAndGet();
				return false;
			}
			synchronized (_chatJobStarts)
			{
				_chatJobStarts.addLast(System.currentTimeMillis());
			}
		}
		else
		{
			if ((_lifeQueued.get() > 0) || (System.currentTimeMillis() < (lane == Lane.LIFE ? _lifeDownUntil : _llmDownUntil)) || !enqueue(bot, what))
			{
				return false;
			}
			_lifeQueued.incrementAndGet();
		}
		final List<String[]> messages = new ArrayList<>();
		messages.add(new String[]
		{
			"system",
			"/no_think " + system
		});
		messages.add(new String[]
		{
			"user",
			user
		});
		final Job[] self = new Job[1];
		self[0] = new Job(Prio.LIFE, () ->
		{
			// Core 28.11: a chat-lane job that comes up (or comes back after a player's line aborted it) inside the quiet after a player's
			// line waits it out off the worker thread - the chat lane stays free for the player. Owner quiz 14.12 evening: not in the
			// second slot - there it runs beside the chat at once.
			final long wait = (chatJob && !parallel) ? quietLeft() : 0;
			if (wait > 0)
			{
				_watchdog.schedule(() -> _worker.execute(self[0]), wait + 250, TimeUnit.MILLISECONDS);
				return;
			}
			Object json = null;
			final long started = System.currentTimeMillis();
			try
			{
				json = call(bot, messages, schema, temperature, maxTokens, Prio.LIFE, lane);
				if ((json == PREEMPTED) && requeue(self[0], lane, bot, what))
				{
					return;
				}
				if (json == PREEMPTED)
				{
					json = null;
				}
				if (AiDebugLog.on(bot))
				{
					AiDebugLog.log(bot, "LIFE", what + " -> " + (json == null ? "NO ANSWER" : "answer") + " in " + (System.currentTimeMillis() - started) + " ms (" + (lane == Lane.LIFE ? "background model" : parallel ? "chat model, parallel slot" : chatJob ? "chat model, background" : "chat model") + ")");
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiLlm: " + what + " for " + bot + " failed", e);
			}
			if (chatJob)
			{
				_chatJobQueued.decrementAndGet();
			}
			else
			{
				_lifeQueued.decrementAndGet();
			}
			done(Prio.LIFE);
			try
			{
				onDone.accept(json);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiLlm: applying " + what + " for " + bot + " failed", e);
			}
		});
		submit(self[0], lane);
		return true;
	}

	/** Core 06.11: decisions waiting or running on the chat lane (AiLife schedules the next one only when this is 0). */
	boolean decisionBusy()
	{
		return _decisionQueued.get() > 0;
	}

	/**
	 * Core 06.11 (06.11 log: 0 of 35 bots got a strategy in 32 min - the background 8B on the CPU wrote biographies, 112 s each, and
	 * the strategy waited behind them): a bot DECISION (career strategy, what to do about a stuck quest) runs on the CHAT lane - the
	 * small model on the GPU, seconds instead of minutes - with bot priority: above the background stories, below a player's line
	 * (which aborts it; it runs again). One at a time; the stories keep the background model.
	 * @param onDone receives the parsed JSON, or {@code null} (no model, error); runs on the LLM thread
	 * @return {@code false} if refused (a decision is waiting, the chat model is down, or the queue is full)
	 */
	boolean requestDecision(String bot, String what, String system, String user, String schema, double temperature, int maxTokens, Consumer<Object> onDone)
	{
		// ADR-0092 (owner quiz 21.12): a bot with the cloud model decides in the cloud; refused (off, a limit) - the local model, as before.
		if (AiModels.decides(bot, what) && AiTutor.ask(AiTutor.Topic.DECISION, bot, system, user, schema, maxTokens, json ->
		{
			AiTutor.journal(bot, AiTutor.Topic.DECISION, what + ": " + (json == null ? "ответа нет" : AiChronicle.cut(toJsonText(json), 300)));
			onDone.accept(json);
		}))
		{
			return true;
		}
		if ((_decisionQueued.get() > 0) || (System.currentTimeMillis() < _llmDownUntil) || !enqueue(bot, what))
		{
			return false;
		}
		_decisionQueued.incrementAndGet();
		final List<String[]> messages = new ArrayList<>();
		messages.add(new String[]
		{
			"system",
			"/no_think " + system
		});
		messages.add(new String[]
		{
			"user",
			user
		});
		final Job[] self = new Job[1];
		self[0] = new Job(Prio.BOT, () ->
		{
			Object json = null;
			final long started = System.currentTimeMillis();
			try
			{
				json = call(bot, messages, schema, temperature, maxTokens, Prio.BOT, Lane.CHAT);
				if ((json == PREEMPTED) && requeue(self[0], Lane.CHAT, bot, what))
				{
					return;
				}
				if (json == PREEMPTED)
				{
					json = null;
				}
				if (AiDebugLog.on(bot))
				{
					AiDebugLog.log(bot, "LIFE", what + " -> " + (json == null ? "NO ANSWER" : "answer") + " in " + (System.currentTimeMillis() - started) + " ms (chat model, decision)");
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiLlm: " + what + " for " + bot + " failed", e);
			}
			_decisionQueued.decrementAndGet();
			done(Prio.BOT);
			try
			{
				onDone.accept(json);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiLlm: applying " + what + " for " + bot + " failed", e);
			}
		});
		submit(self[0], Lane.CHAT);
		return true;
	}

	/**
	 * Core 06.11b: a JSON answer a real player waits for (the GM panel's "New AI skill"): player priority on the chat model, the
	 * running bot talk / background work is interrupted, like a player's line.
	 * @param onDone gets the parsed JSON, or {@code null} (no model / no answer)
	 * @return {@code false} if the model is down or the bot's queue is full
	 */
	boolean requestPlayerJson(String bot, String what, String system, String user, String schema, double temperature, int maxTokens, Consumer<Object> onDone)
	{
		if ((System.currentTimeMillis() < _llmDownUntil) || !enqueue(bot, what))
		{
			return false;
		}
		final List<String[]> messages = new ArrayList<>();
		messages.add(new String[]
		{
			"system",
			"/no_think " + system
		});
		messages.add(new String[]
		{
			"user",
			user
		});
		submit(new Job(Prio.PLAYER, () ->
		{
			Object json = null;
			final long started = System.currentTimeMillis();
			try
			{
				json = call(bot, messages, schema, temperature, maxTokens, Prio.PLAYER, Lane.CHAT);
				if (json == PREEMPTED)
				{
					json = null;
				}
				if (AiDebugLog.on(bot))
				{
					AiDebugLog.log(bot, "LLM", what + " -> " + (json == null ? "NO ANSWER" : "answer") + " in " + (System.currentTimeMillis() - started) + " ms (chat model, player)");
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiLlm: " + what + " for " + bot + " failed", e);
			}
			finally
			{
				done(Prio.PLAYER);
			}
			try
			{
				onDone.accept(json);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiLlm: applying " + what + " for " + bot + " failed", e);
			}
		}), Lane.CHAT);
		return true;
	}

	/**
	 * The bot starts a conversation with {@code other} standing near (AiBotManager ambient talk). Bot-to-bot priority; a player's line
	 * aborts it (the opener is then simply not said).
	 * @param onDone receives the opening line, or "" (no model); not called if the request was refused
	 * @return {@code false} if refused (model down, queue full)
	 */
	boolean requestOpener(AiBot bot, String persona, String state, String other, List<String> transcript, Consumer<String> onDone)
	{
		return requestOpener(bot, persona, state, other, transcript, "Рядом с тобой " + other + ". Заговори с ним первым в общий чат: одна-две живые реплики, обратись по нику. Повод выбери сам по характеру и вашей истории: вспомни прошлую встречу или обиду, спроси о деле или о слухах саги, подколи, похвастайся, позови вместе поохотиться или поторгуйся. Не начинай каждый раз одинаково.", onDone);
	}

	/**
	 * Core 18.11: the first line of a talk with a given instruction - an ambient talk of two bots with a seed from their pasts
	 * (AiBotManager.openerSeed) or a bot greeting a known player after a long parting (AiBotManager.greetTick). The conversation
	 * rules ({@link #RULES_TALK}), not the agent's.
	 */
	boolean requestOpener(AiBot bot, String persona, String state, String other, List<String> transcript, String instruction, Consumer<String> onDone)
	{
		final String name = bot.getName();
		if ((System.currentTimeMillis() < _llmDownUntil) || (_playerQueued.get() > 0) || !enqueue(name, "opener to " + other))
		{
			return false;
		}
		final List<String> lines = forModel(transcript, names(name, other, transcript)); // ADR-0038: the players' translit in Cyrillic.
		submit(new Job(Prio.BOT, () ->
		{
			String say = "";
			try
			{
				final String system = "/no_think " + world() + rules(persona, RULES_TALK) + "=== ТВОЙ ПЕРСОНАЖ ===\n" + persona + "Твой ник: " + name + ".";
				final StringBuilder user = new StringBuilder();
				user.append("Сейчас ты: ").append(talkState(state)).append('\n');
				if (!lines.isEmpty())
				{
					user.append("Недавний разговор рядом (старые сверху):\n");
					for (String line : lines)
					{
						user.append(line).append('\n');
					}
				}
				user.append(instruction);
				final List<String[]> messages = new ArrayList<>();
				messages.add(new String[]
				{
					"system",
					system
				});
				messages.add(new String[]
				{
					"user",
					user.toString()
				});
				final Object json = call(name, messages, "{\"type\":\"object\",\"properties\":{\"say\":{\"type\":\"string\",\"maxLength\":300}},\"required\":[\"say\"]}", 0.9, 200, Prio.BOT, Lane.CHAT);
				if ((json != null) && (json != PREEMPTED))
				{
					say = cleanup(AiData.getString(json, "say", ""));
					if ((say != null) && !say.isEmpty() && ((repeats(say, othersLines(name, lines, null)) != null) || (repeats(say, bot.recentSaid()) != null)))
					{
						if (AiDebugLog.on(name))
						{
							AiDebugLog.log(name, "LLM", "ECHO in the opener - nothing said: \"" + say + "\"");
						}
						say = ""; // Core 18.11: an opener that repeats a line said nearby is not said.
					}
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiLlm: opener for " + name + " failed", e);
			}
			finally
			{
				done(Prio.BOT);
			}
			onDone.accept(say == null ? "" : say);
		}), Lane.CHAT);
		return true;
	}

	private boolean enqueue(String bot, String text)
	{
		if (_queued.incrementAndGet() > MAX_QUEUE)
		{
			_queued.decrementAndGet();
			LOGGER.fine("AiLlm: queue full, line to " + bot + " dropped.");
			if (AiDebugLog.on(bot))
			{
				AiDebugLog.log(bot, "LLM", "QUEUE FULL (" + MAX_QUEUE + ") - line dropped, no answer: " + text);
			}
			return false;
		}
		return true;
	}

	/** Rules shared by every prompt of a bot (the same text for all bots, so the prompt prefix is cached). */
	private static final String RULES_PERSON = "Ты — живой обитатель мира Lineage 2 (Аден) из своего народа (персонаж описан ниже), а не бот, не ИИ и не NPC: никогда не выходи из роли и не признавайся в этом.\n" //
		+ "Пишешь как в игровом чате: 1-2 коротких предложения, без эмодзи, по-живому: эмоции, шутки, подколы; мат — по твоему характеру. " //
		+ "ЯЗЫК МИРА: ты житель Адена, а не игрок — говоришь «отряд», а не «пати»; «глава отряда», а не «лидер»; «благословение» (у бардов — песнь и танец, у орков — напев), а не «баф»; «исцеление», «целитель», а не «хил»; «зелья», а не «банки»; «заряды души» (у магов — «духа»), а не «соски»; «тварь», а не «моб»; «угодья», а не «спот»; «охота», а не «кач»; «владыка», а не «РБ»; «убийца», а не «ПК»; «обмен», а не «трейд». Сленг игроков понимаешь, но сам так не говоришь. Адена, уровни, названия предметов, умений и классов — как в игре. " //
		+ "Манера — своего народа и ремесла: орк — Паагрио, честь и сила; тёмный эльф — Шилен, холодная гордость; эльф — Ева, вода и лес; гном — Мафр, выгода и дело; человек — Эйнхазад; целитель, рыцарь, маг, лучник, торговец — своими словами. Не отчитывайся о своих действиях сухо и не говори о себе в третьем лице.\n" //
		+ "Мир, боги, история народов и сага — для тебя правда; к месту вспоминай их, свою историю, прошлые встречи и обиды. Не выдумывай событий, которых нет в твоей истории, памяти и журнале, и мест, которых нет в списке земель Адена и в твоём журнале.\n" //
		+ "Никогда не повторяй чужую реплику и не пересказывай её своими словами — отвечай на неё: согласись или поспорь, спроси, пошути, расскажи своё.\n" //
		+ "Язык: если пишут по-русски (кириллицей или транслитом латиницей, например 'privet kak dela') — отвечай по-русски КИРИЛЛИЦЕЙ; если по-английски — по-английски.\n";

	/** ADR-0096 (owner 21.12): the rules of speech of Claude on service - her own character instead of the high style of the world. */
	private static final String RULES_OWN = "Ты — персонаж Lineage 2, живая девчонка, а не бот, не ИИ и не NPC: из роли не выходишь и не признаёшься в этом.\n" //
		+ "Твои слова читают вслух: 1-2 коротких разговорных предложения, без эмодзи, без описания действий в звёздочках или скобках.\n" //
		+ "Никогда не повторяй чужую реплику и не пересказывай её своими словами — отвечай на неё. Не выдумывай событий, которых нет в твоём журнале и состоянии.\n" //
		+ "Язык: пишут по-русски (кириллицей или транслитом) — отвечай по-русски КИРИЛЛИЦЕЙ; по-английски — по-английски.\n";
	private static final String MIND_OWN = "\nВыпендриться, поворчать и поспорить словами можно (твой характер), но посильное дело всё равно ставь в plan в этом же ответе.";

	void requestReport(AiBot bot, String persona, String state, String requester, String channel, List<String> transcript, String outcome, String plain, Consumer<String> onDone)
	{
		requestReport(bot, persona, state, requester, channel, transcript, outcome, plain, false, onDone);
	}

	/** Her own character stands first in the persona ({@link AiTemper#claudeBlock}) - then the rules of speech are hers too. */
	static String rules(String persona, String usual)
	{
		return own(persona) ? RULES_OWN : usual;
	}

	private static boolean own(String persona)
	{
		return (persona != null) && persona.startsWith(AiTemper.CLAUDE_HEAD);
	}

	/** ADR-0093: what the owner asked for (21.12) - the model does itself whatever it is asked, there is no script for a request. */
	private static final String HANDS_RULE = "\nСВОИ РУКИ - действие hands: возьми его, когда для просьбы нет ТОЧНОГО действия из списка: отойти или встать куда-то, повернуться, обойти кругом, что-то изобразить, сделать несколько разных дел подряд, повторить то, что не вышло, или когда игрок упрекает, что ты не сделал просимого. Тогда plan = [hands] и больше ничего, target - просьба коротко; say пустая: ты сделаешь это сам по шагам и потом честно скажешь, что вышло. Не подменяй просьбу похожим действием (stay - не «отойди») и не описывай словами движений, которых не делаешь. «Встань слева», «встань за мной и станцуй», «подойди и поклонись» - это hands; stand - только подняться, если сидишь.";

	/** ADR-0094: how a bot with the cloud model takes the words of a live player. The end is for the words about the model itself. */
	private static final String MIND_RULE = "\nГЛАВНОЕ ПРАВИЛО (важнее остальных): с тобой говорит живой игрок. Пойми по всему разговору, чего он ХОЧЕТ, а не цепляйся за отдельное слово, и сделай это сейчас. Посильную просьбу не отклоняй «по характеру», не торгуйся и не ставь условий. «Станцуй», «потанцуй», «покажи танец» - жест: emote dance; благословения и торг (sell_buffs) - только когда он сам просит благословение, баф или говорит о его цене, и больше о них не напоминай.\n" //
		+ "Он поправляет тебя («я не про то», «ты не сделал», «не показала») - он прав: не спорь, не обижайся, не говори, что уже сделал; сделай то, что он имел в виду. Тогда заполни lesson: что значат его слова, для себя на будущее («станцуй» - жест dance, а не благословение).\n" //
		+ "Поле mind - только о твоей голове и управлении, это настоящие рычаги игры, а не покушение на твой нрав: ";
	private static final String MIND_STRONG = "strong - он говорит, что ты не понял или сделал не то, второй раз просит о том же, просит подумать лучше, позвать или включить модель (старшую, сильную, облачную) - эту же просьбу тут же решит старшая, plan и say пустые; ";
	private static final String MIND_REST = "lead - он просит тебя, модель или облако взять управление персонажем, вести его, действовать самому, без приказов; leave - просит отпустить, вернуть управление; local - просит вернуться на локальную модель; во всех прочих случаях none.";
	private static final String SENIOR = "\nТебя позвали как СТАРШУЮ: младшая не поняла этого игрока или сделала не то. Разбери весь разговор: чего он хотел с самого начала и чего так и не получил? Сделай именно это (plan обязателен, если дело не сделано). say - коротко, без оправданий. lesson - обязательно: что означали его слова и как надо было поступить, одной фразой.";

	/**
	 * Agent loop: the model may call up to {@link AiWeb#maxLookups()} information tools (kb / guide / shop / status / web), one per
	 * round, each result coming back as the next message; then it answers with say + plan. Plan entries are checked
	 * ({@link AiTools#toStep}); wrong ones go back to the model once to be fixed. A reply that repeats an own earlier line
	 * is asked again once.
	 * @param text the line for the prompt (a live player's translit already in Cyrillic)
	 * @param said the line as it was said - for the checks
	 */
	private Decision agent(AiBot bot, String persona, String state, String speaker, boolean speakerIsPlayer, String channel, List<String> transcript, String text, String said, boolean mentioned, Consumer<String> onInterim, Prio prio, CloudTurn turn)
	{
		final String name = bot.getName();
		// ADR-0037, lock 1: power_* in the grammar, the cards, the plan; not for an order a power relayed. ADR-0038: the right is checked on
		// the line as it was said ({@code said}), never on its Cyrillic reading ({@code text}, the prompt's).
		final boolean powers = speakerIsPlayer && AiCompanion.powersFor(bot, speaker, said);
		final boolean hands = speakerIsPlayer && cloudLane(name, prio, speaker); // ADR-0093: only a bot with the cloud model.
		final List<String> own = new ArrayList<>();
		for (String line : transcript)
		{
			if (line.startsWith(name + ": "))
			{
				own.add(line.substring(name.length() + 2));
			}
		}
		for (String line : bot.recentSaid())
		{
			if (!own.contains(line))
			{
				own.add(line); // R4-fix2: lines said in other chats (whisper, shout) count too.
			}
		}
		// Core 18.11 (18.11 run: Fenan answered Oror with Oror's own line word for word, twice): the others' lines, the echo check.
		final List<String> others = othersLines(name, transcript, text);
		final List<String[]> messages = new ArrayList<>();
		messages.add(new String[]
		{
			"system",
			systemPrompt(name, persona) + (hands ? HANDS_RULE + MIND_RULE + (AiCloud.isStrong(name) || !AiCloud.strongReady() ? "" : MIND_STRONG) + MIND_REST + (own(persona) ? MIND_OWN : "") : "")
		});
		messages.add(new String[]
		{
			"user",
			userPrompt(state, own, transcript, channel, speaker, speakerIsPlayer, text, mentioned, powers) + (powers && hands && AiCloud.agentOn() ? AiDirector.RULE : "") // ADR-0097: the director's door.
		});
		boolean senior = AiCloud.isStrong(name) || !AiCloud.strongReady();
		int lookups = AiWeb.maxLookups();
		int fixes = 1;
		boolean repeatAsked = false;
		boolean interimSaid = false;
		for (int round = 0; round < 8; round++)
		{
			final Object json = playerCall(name, messages, schema(lookups > 0, powers, hands, !senior), repeatAsked ? 0.9 : 0.6, 380, prio, turn);
			if (json == PREEMPTED)
			{
				throw new Preempted();
			}
			if (json == null)
			{
				return null;
			}
			final String raw = toJsonText(json);
			final Object lookup = AiData.get(json, "lookup");
			final AiTools.Tool tool = AiTools.Tool.parse(AiData.getString(lookup, "tool", "none"));
			final String query = AiData.getString(lookup, "query", "").trim();
			final String say = cleanup(AiData.getString(json, "say", ""));
			if ((tool != AiTools.Tool.NONE) && (lookups > 0) && ((tool != AiTools.Tool.WEB) || AiWeb.enabled()))
			{
				lookups--;
				if ((tool == AiTools.Tool.WEB) && !interimSaid && (say != null) && !say.isBlank() && (onInterim != null) && (mentioned || AiData.getBoolean(json, "addressed", false)))
				{
					interimSaid = true;
					onInterim.accept(say);
				}
				final long started = System.currentTimeMillis();
				final String result = AiTools.run(bot, tool, query);
				if (AiDebugLog.on(name))
				{
					AiDebugLog.log(name, "LLM", "TOOL " + tool + "(\"" + query + "\") in " + (System.currentTimeMillis() - started) + " ms -> " + result.replace("\n", " | "));
				}
				messages.add(new String[]
				{
					"assistant",
					raw
				});
				messages.add(new String[]
				{
					"user",
					"Результат " + tool.name().toLowerCase(Locale.ROOT) + "(«" + query + "»):\n" + result + "\n" + (lookups > 0 ? "Теперь ответь (если нужно, ещё один lookup)." : "Lookup больше нельзя — отвечай (tool \"none\").")
				});
				continue;
			}
			final boolean addressed = mentioned || AiData.getBoolean(json, "addressed", false);
			final String mind = hands && addressed ? AiData.getString(json, "mind", "none") : "none";
			if ("strong".equals(mind) && !senior)
			{
				senior = true;
				lookups = AiWeb.maxLookups();
				turn.senior = true;
				callSenior(name, messages, onInterim, "the player was not understood");
				continue;
			}
			// Plan: commands are accepted only from real players; every entry is checked against the KB.
			final List<AiGoals.Step> plan = new ArrayList<>();
			final List<String> errors = new ArrayList<>();
			if (speakerIsPlayer && addressed)
			{
				for (Object item : AiData.getList(json, "plan"))
				{
					// ADR-0037: power_<verb> - the power's check on the raw count (lock 1 again: without the right "no such action").
					final AiTools.Checked checked = AiTools.fromPlan(item, speaker, powers, (verb, who) -> AiCompanion.powerFacts(bot, speaker, verb, who));
					if (checked == null)
					{
						continue;
					}
					if (checked.step() != null)
					{
						plan.add(checked.step());
					}
					else
					{
						errors.add(checked.error());
					}
				}
			}
			if (!errors.isEmpty() && (fixes > 0))
			{
				fixes--;
				if (AiDebugLog.on(name))
				{
					AiDebugLog.log(name, "LLM", "PLAN ERRORS -> asking to fix: " + errors);
				}
				messages.add(new String[]
				{
					"assistant",
					raw
				});
				messages.add(new String[]
				{
					"user",
					"Ошибки в plan:\n- " + String.join("\n- ", errors) + "\nИсправь plan (можно сначала lookup kb/shop, если он ещё остался) или убери шаг и честно скажи в say, что не можешь."
				});
				lookups = Math.max(lookups, 1);
				continue;
			}
			if (!errors.isEmpty() && hands && !senior)
			{
				senior = true;
				lookups = AiWeb.maxLookups();
				fixes = 1;
				turn.senior = true;
				callSenior(name, messages, onInterim, "the plan has errors: " + errors);
				continue;
			}
			if (!errors.isEmpty())
			{
				bot.event("plan", "не понял просьбу " + speaker + ": " + String.join("; ", errors));
				turn.planErrors = true; // ADR-0037: after the fix round - the strong cloud model may be offered (cloudAfter).
			}
			if (!repeatAsked && (say != null) && !say.isEmpty())
			{
				final String repeated = repeats(say, own);
				final String echoed = (repeated == null) && !turn.used ? repeats(say, others) : null; // ADR-0094: the parrot was the 4B model.
				if ((repeated != null) || (echoed != null))
				{
					repeatAsked = true;
					if (AiDebugLog.on(name))
					{
						AiDebugLog.log(name, "LLM", (repeated != null ? "REPEAT of own line \"" + repeated : "ECHO of another's line \"" + echoed) + "\" - asking again");
					}
					messages.add(new String[]
					{
						"assistant",
						raw
					});
					messages.add(new String[]
					{
						"user",
						repeated != null ? "Ты уже говорил: «" + repeated + "». Скажи другое — ответь по смыслу на последнюю реплику (lookup не нужен)." : "Это не твои слова, а чужие: «" + echoed + "». Не повторяй их — ответь на них своими словами, по своему характеру (lookup не нужен)."
					});
					lookups = 0;
					continue;
				}
			}
			// Core 18.11: an echo (own or another's line) that survived the second try is never said - no answer is better than a parrot.
			final boolean parrot = (say != null) && ((repeats(say, own) != null) || (!turn.used && (repeats(say, others) != null)));
			if (parrot && AiDebugLog.on(name))
			{
				AiDebugLog.log(name, "LLM", "ECHO again after the second try - nothing said: \"" + say + "\"");
			}
			final String finalSay = (say == null) || parrot ? "" : say;
			String feeling = AiData.getString(json, "feeling", "спокоен");
			if (!List.of(FEELINGS).contains(feeling))
			{
				feeling = "спокоен";
			}
			final boolean fight = addressed && AiData.getBoolean(json, "fight", false);
			final String lesson = speakerIsPlayer && addressed ? cleanup(AiData.getString(json, "lesson", "")) : "";
			String lever = speakerIsPlayer && addressed ? AiData.getString(json, "lever", "none") : "none";
			if (!List.of(LEVERS).contains(lever) || (lesson == null) || lesson.isBlank())
			{
				lever = "none";
			}
			LOGGER.info("AiLlm: " + name + " <- " + speaker + ": \"" + text + "\" => addressed=" + addressed + ", plan=" + plan + ", say=\"" + finalSay + "\"");
			if (AiDebugLog.on(name))
			{
				AiDebugLog.log(name, "LLM", "parsed: " + raw + " => addressed " + addressed + (mentioned ? " (forced: mentioned)" : "") + ", feeling " + feeling + (fight ? ", FIGHT" : "") + ((lesson != null) && !lesson.isBlank() ? ", LESSON \"" + lesson + "\" lever " + lever : "") + ", plan " + plan + (speakerIsPlayer ? "" : " (commands from bots ignored)") + (errors.isEmpty() ? "" : ", DROPPED " + errors) + ", say \"" + finalSay + "\"");
			}
			return new Decision(addressed, finalSay, plan, feeling, fight, lesson == null ? "" : lesson, lever, "strong".equals(mind) ? "none" : mind);
		}
		return null;
	}

	/**
	 * ADR-0094 (owner quiz 21.12: "by itself, for one request"): the strong model takes this very line over - with the whole talk, without the
	 * wrong answers of the quick one. It goes off by itself after the answer or its plan ({@code AiCompanion.strongTurnOver / planOver}).
	 */
	private static void callSenior(String name, List<String[]> messages, Consumer<String> onInterim, String why)
	{
		if (AiModels.seniorTurn(System.currentTimeMillis()))
		{
			AiCloud.setStrong(name, true);
			if (onInterim != null)
			{
				onInterim.accept(AiModels.SAY_SENIOR);
			}
		}
		if (AiDebugLog.on(name))
		{
			AiDebugLog.log(name, "LLM", "SENIOR called (" + (AiCloud.isStrong(name) ? "the strong model" : "the hour's number is out - the quick one again") + "): " + why);
		}
		final String user = messages.get(1)[1];
		messages.subList(1, messages.size()).clear();
		messages.add(new String[]
		{
			"user",
			user + SENIOR
		});
	}

	// ---------------------------------------------------------------- Core 18.11: the conversation mode

	/**
	 * Core 18.11: a line that asks the bot to DO something (go, buy, give, buff, heal, follow, fight, lead, teach, a party, a quest,
	 * where / how much) goes straight to the agent; the rest is talk. Cyrillic and the same words in Latin letters.
	 */
	private static final Pattern REQUEST = Pattern.compile("(^|[^\\p{L}])(купи|продай|продашь|дай|дашь|отдай|кинь|скинь|принеси|иди|пошли|пойд[её]м|ид[её]м|за мной|ко мне|стой|подожди|жди|баф|бафн|хил|полечи|вылечи|исцели|подлечи|помоги|помочь|атакуй|бей|убей|напади|сядь|встань|телепорт|тп |сходи|сбегай|возьми|надень|сними|научи|запомни|покажи|отведи|веди|пати|в группу|в отряд|инвайт|прими|позови|трейд|обмен|сколько стоит|почём|почем|где купить|где найти|где взять|как пройти|как дойти|как попасть|квест|задани|ресни|воскреси|дуэль|kupi|prodaj|prodai|daj|dai|otdai|kin |skin|idi|poshli|za mnoy|za mnoj|ko mne|stoy|stoj|podozhdi|baf|hil|polechi|pomogi|ataku|beri|sjad|syad|teleport|tp |shodi|voz.mi|nauchi|zapomni|pokazhi|otvedi|vedi|pati|party|invite|inv |trade|treyd|skolko stoit|pochem|gde kupit|gde nayti|gde najti|kak proyti|kak dojti|kvest|duel)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	/** ADR-0093: words that ask to move or to play something out: at a bot with the cloud model they go straight to the agent (one request less). */
	private static final Pattern BODY_REQUEST = Pattern.compile("(^|[^\\p{L}])(отойди|отступи|отодвинься|подвинься|сдвинься|пройди|пройдись|шагни|шаг|встань|стань|повернись|развернись|обернись|обойди|обеги|покрутись|кругом|изобрази|сделай|попробуй|станцуй|потанцуй|поклонись|помаши|ляг|прыгни|спрячься|перехвати|управля|левее|правее|otoydi|otojdi|vstan|povernis|obojdi|oboydi|sdelay|sdelaj|stancuy|levee|pravee)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	static boolean asksBody(String text)
	{
		return (text != null) && BODY_REQUEST.matcher(text).find();
	}

	static boolean looksLikeRequest(String text)
	{
		return (text != null) && REQUEST.matcher(text).find();
	}

	/** Core 18.11: the rules of a conversation (no tools, no actions): a living person of Aden in a chat. */
	private static final String RULES_TALK = "Ты — живой обитатель мира Адена из своего народа (персонаж описан ниже), а не бот, не ИИ и не NPC: никогда не выходи из роли и не признавайся в этом.\n" //
		+ "Это разговор, а не дело: ты просто беседуешь, как живой человек своего народа, ремесла и нрава.\n" //
		+ "Пиши как в игровом чате: обычно 1-2 коротких предложения. Если просят рассказать о прошлом, о родне, о богах или истории мира — 3-5 предложений живого рассказа, без воды и пафоса.\n" //
		+ "О своём прошлом говори только то, что написано в «Твоё прошлое» и «Вспоминается к разговору»: не выдумывай родню, места и события сверх этого. Чего не помнишь (после Пробуждения память возвращается кусками) — так и скажи: не помню, только обрывки.\n" //
		+ "Будь живым: эмоции, юмор, подколы, своё мнение, можешь спорить; иногда задай встречный вопрос, но не допрашивай и не заканчивай вопросом каждую реплику.\n" //
		+ "Знакомого собеседника зови по имени и помни, что о нём знаешь (строка «Собеседник»).\n" //
		+ RULES_PERSON.substring(RULES_PERSON.indexOf("ЯЗЫК МИРА"));

	/** Core 18.11: «Хвастает или жалуется», «рассказывает новое о себе» at a meeting - unprompted only this often (quiz 18.11: 5 %). */
	static final double SHARE_CHANCE = 0.05;
	/** Core 18.11: a talk after this long counts as a new meeting (greet, recall the last one). */
	static final long MEETING_GAP_MS = 2 * 60 * 60_000L;

	/**
	 * Core 18.11: the conversation - the persona with its past (AiDossier), what the bot knows of the speaker, the part of the past
	 * the line asks about (or the one to share at a meeting), the world's history when the line is about it (client's
	 * "История мира Lineage 2"). The answer updates the memory: what the speaker told about itself ("learned"), what of the past
	 * was told, where and about what they talked.
	 * @return the decision, or {@code null} - the line is a request (the agent answers) or the model gave nothing usable
	 */
	private Decision converse(AiBot bot, String persona, String state, String speaker, boolean speakerIsPlayer, String channel, List<String> transcript, String text, boolean mentioned, Prio prio, CloudTurn turn)
	{
		final String name = bot.getName();
		final AiPersona p = bot.getPersona();
		final AiDossier d = p.dossier();
		final AiPersona.Relation known = p.known(speaker);
		final StringBuilder hint = new StringBuilder();
		String toldKey = null;

		// What the line asks about: a part of the past.
		final String topic = AiDossier.topic(text);
		if ((d != null) && (topic != null))
		{
			if ("self".equals(topic))
			{
				final AiDossier.Section s = d.nextToShare(known == null ? java.util.Set.of() : known.told, known == null ? 0 : known.trust);
				if (s != null)
				{
					hint.append("Тебя просят рассказать о себе. Расскажи вот это (").append(s.title().toLowerCase(Locale.ROOT)).append("), своими словами: ").append(s.text).append('\n');
					toldKey = s.key;
				}
			}
			else
			{
				for (AiDossier.Section s : d.forTopic(topic))
				{
					if (!s.recalled)
					{
						hint.append("Об этом (").append(s.title().toLowerCase(Locale.ROOT)).append(") ты ещё не помнишь — после Пробуждения вернулось не всё. Честно скажи; можно поделиться смутным обрывком, ощущением.\n");
					}
					else if ("secret".equals(s.key) && ((known == null) || (known.trust < AiDossier.SECRET_TRUST)))
					{
						hint.append("Это твоя тайна, а этому собеседнику ты не доверяешь настолько: уклонись, отшутись или намекни, но не рассказывай.\n");
					}
					else
					{
						hint.append("Вспоминается к разговору (").append(s.title().toLowerCase(Locale.ROOT)).append("): ").append(s.text).append('\n');
						toldKey = toldKey == null ? s.key : toldKey;
					}
				}
			}
		}
		// A new meeting with someone known: greet, recall; rarely (5 %) share a new part of the past or brag / complain.
		final boolean meeting = (known != null) && (known.meetings > 1) && !known.greeted && (known.gapBefore > MEETING_GAP_MS);
		if (meeting)
		{
			hint.append("Вы давно не виделись: узнай собеседника, назови по имени, коротко вспомни прошлую встречу (где, о чём говорили — строка «Собеседник»).\n");
			if ((d != null) && (toldKey == null) && (Math.random() < SHARE_CHANCE))
			{
				final List<AiDossier.Section> fresh = d.fresh();
				final AiDossier.Section s = !fresh.isEmpty() && !known.told.contains(fresh.get(0).key) ? fresh.get(0) : d.nextToShare(known.told, known.trust);
				if ((s != null) && (Math.random() < 0.5))
				{
					hint.append("Можешь к месту поделиться тем, что недавно вспомнил").append(p.g("", "а")).append(" о себе (").append(s.title().toLowerCase(Locale.ROOT)).append("): ").append(s.text).append('\n');
					toldKey = s.key;
				}
				else
				{
					final String mem = p.memoriesText(3, null);
					if (!mem.isEmpty())
					{
						hint.append("Можешь к месту похвастаться или пожаловаться на недавнее (по характеру): ").append(mem).append('\n');
					}
				}
			}
		}
		// The world's history, when the line is about it.
		final List<AiLore.Chunk> history = AiLore.findHistory(text, 1);
		if (!history.isEmpty())
		{
			hint.append("Что ты знаешь об этом из преданий Адена (перескажи своими словами, по-своему, не цитируй): ").append(AiChronicle.cut(history.get(0).text(), 750)).append('\n');
		}

		final String system = "/no_think " + world() + rules(persona, RULES_TALK) //
			+ "Ответь JSON:\n" //
			+ "- addressed: true, если реплика обращена к тебе (по нику, продолжает разговор с тобой, или ко всем рядом и тебе есть что сказать); false, если к другому — тогда say пустая.\n" //
			+ "- request: true, если тебя просят что-то СДЕЛАТЬ в игре прямо сейчас (идти, купить, продать, отдать, благословить, исцелить, следовать, напасть, помочь с заданием, показать дорогу, вступить в отряд) — тогда say пустая, этим займётся игра; на болтовню и вопросы — false.\n" //
			+ (speakerIsPlayer && cloudLane(name, prio, speaker) ? HANDS_TALK : "") //
			+ "- feeling: что ты почувствовал от реплики (" + String.join(", ", FEELINGS) + ").\n" //
			+ "- say: твоя реплика.\n" //
			+ "- learned: новый факт, который собеседник сам сказал о СЕБЕ в последней реплике (откуда он, чем занят, что любит, что с ним случилось, его планы) — коротко, от третьего лица; нет такого — пусто.\n" //
			+ "- topic: о чём сейчас беседа, 2-5 слов.\n" //
			+ "=== ТВОЙ ПЕРСОНАЖ ===\n" + persona + "Твой ник: " + name + ".";
		final StringBuilder user = new StringBuilder();
		user.append("Сейчас ты: ").append(talkState(state)).append('\n');
		if (speakerIsPlayer)
		{
			user.append(speaker).append(" — живой путник из плоти и крови, не Пробуждённый.\n");
		}
		if (hint.length() > 0)
		{
			user.append(hint);
		}
		final List<String> own = new ArrayList<>();
		for (String line : transcript)
		{
			if (line.startsWith(name + ": "))
			{
				own.add(line.substring(name.length() + 2));
			}
		}
		own.addAll(bot.recentSaid());
		if (!transcript.isEmpty())
		{
			user.append("Разговор (старые сверху):\n");
			for (String line : transcript.subList(Math.max(0, transcript.size() - 10), transcript.size()))
			{
				user.append(line).append('\n');
			}
		}
		user.append("Канал: ").append(channel).append(". Последняя реплика — ").append(speaker).append(": ").append(text).append('\n');
		if (mentioned)
		{
			user.append("Тебя назвали по нику — addressed=true, ответь.\n");
		}
		final List<String> others = othersLines(name, transcript, text);
		final List<String[]> messages = new ArrayList<>();
		messages.add(new String[]
		{
			"system",
			system
		});
		messages.add(new String[]
		{
			"user",
			user.toString()
		});
		final String schema = "{\"type\":\"object\",\"properties\":{\"addressed\":{\"type\":\"boolean\"},\"request\":{\"type\":\"boolean\"},\"feeling\":{\"type\":\"string\",\"enum\":[" + enumList(FEELINGS) + "]},\"say\":{\"type\":\"string\",\"maxLength\":460},\"learned\":{\"type\":\"string\",\"maxLength\":140},\"topic\":{\"type\":\"string\",\"maxLength\":60}},\"required\":[\"addressed\",\"request\",\"feeling\",\"say\",\"learned\",\"topic\"]}";
		if (AiDebugLog.on(name))
		{
			AiDebugLog.log(name, "LLM", "TALK mode: topic " + topic + (meeting ? ", MEETING" : "") + (toldKey != null ? ", tells " + toldKey : "") + (history.isEmpty() ? "" : ", lore #" + history.get(0).id()));
		}
		boolean again = false;
		for (int round = 0; round < 2; round++)
		{
			final Object json = playerCall(name, messages, schema, again ? 0.95 : 0.8, 360, prio, turn);
			if (json == PREEMPTED)
			{
				throw new Preempted();
			}
			if (json == null)
			{
				return null;
			}
			if (AiData.getBoolean(json, "request", false) && speakerIsPlayer)
			{
				if (AiDebugLog.on(name))
				{
					AiDebugLog.log(name, "LLM", "TALK says request=true - the agent answers");
				}
				return null;
			}
			final boolean addressed = mentioned || AiData.getBoolean(json, "addressed", false);
			final String say = addressed ? cleanup(AiData.getString(json, "say", "")) : "";
			final String raw = String.valueOf(json);
			if (!again && (say != null) && !say.isEmpty())
			{
				final String repeated = repeats(say, own);
				final String echoed = repeated == null ? repeats(say, others) : null;
				if ((repeated != null) || (echoed != null))
				{
					again = true;
					if (AiDebugLog.on(name))
					{
						AiDebugLog.log(name, "LLM", "TALK " + (repeated != null ? "REPEAT of own line \"" + repeated : "ECHO of another's line \"" + echoed) + "\" - asking again");
					}
					messages.add(new String[]
					{
						"assistant",
						raw
					});
					messages.add(new String[]
					{
						"user",
						repeated != null ? "Ты уже говорил: «" + repeated + "». Скажи другое — по смыслу последней реплики." : "Это не твои слова, а чужие: «" + echoed + "». Не повторяй — ответь на них своими словами, по своему характеру."
					});
					continue;
				}
			}
			final boolean parrot = (say != null) && ((repeats(say, own) != null) || (repeats(say, others) != null));
			final String finalSay = (say == null) || parrot ? "" : say;
			String feeling = AiData.getString(json, "feeling", "спокоен");
			if (!List.of(FEELINGS).contains(feeling))
			{
				feeling = "спокоен";
			}
			// The memory: what the speaker told about itself, what of the past was told, where and about what.
			final String learned = cleanup(AiData.getString(json, "learned", ""));
			if (addressed && (learned != null) && (learned.length() >= 6))
			{
				p.learned(speaker, learned);
			}
			if (addressed && !finalSay.isEmpty())
			{
				if (toldKey != null)
				{
					p.told(speaker, toldKey);
				}
				p.lastTalk(speaker, talkPlace(state), cleanup(AiData.getString(json, "topic", "")));
				if (meeting)
				{
					p.greeted(speaker);
				}
			}
			LOGGER.info("AiLlm: " + name + " <- " + speaker + ": \"" + text + "\" => TALK addressed=" + addressed + ", say=\"" + finalSay + "\"");
			if (AiDebugLog.on(name))
			{
				AiDebugLog.log(name, "LLM", "TALK parsed: " + raw + " => addressed " + addressed + ", feeling " + feeling + (parrot ? ", ECHO again - nothing said" : "") + ((learned != null) && !learned.isBlank() ? ", LEARNED \"" + learned + "\"" : "") + ", say \"" + finalSay + "\"");
			}
			return new Decision(addressed, finalSay, List.of(), feeling, false, "", "none");
		}
		return null;
	}

	private static final String HANDS_TALK = "  request: true и тогда, когда просят тебя двигаться, встать как-то, повернуться, что-то показать или изобразить, и когда упрекают, что ты не сделал просимого.\n";

	private static String enumList(String[] values)
	{
		final StringBuilder sb = new StringBuilder();
		for (String v : values)
		{
			sb.append(sb.length() > 0 ? "," : "").append('"').append(v).append('"');
		}
		return sb.toString();
	}

	/** Core 18.11: the state for a talk - who and where the bot is, what it does (no bag, no NPC list, no journal). */
	static String talkState(String state)
	{
		if (state == null)
		{
			return "";
		}
		final int bag = state.indexOf("\nВ сумке");
		String s = bag > 0 ? state.substring(0, bag) : state;
		s = s.replaceAll("; рядом NPC: [^;\\n]*", "");
		return s.replace('\n', ' ').trim();
	}

	/** Core 18.11: where the talk happened, for "в прошлый раз (..., <place>)": the activity line of the state. */
	static String talkPlace(String state)
	{
		if (state == null)
		{
			return "";
		}
		final int i = state.indexOf("Сейчас ты: ");
		if (i < 0)
		{
			return "";
		}
		final int end = state.indexOf('\n', i);
		return AiChronicle.cut(state.substring(i + 11, end > 0 ? end : state.length()).replaceAll("\\.$", ""), 90);
	}

	private static String systemPrompt(String bot, String persona)
	{
		// R5-S: the actions are an index of skills (kb\actions.json via AiSkills); the cards that fit the line come in the user
		// message, the rest by the tool "skill". Before R5-S: the full list of 22 actions here (~2400 characters).
		final StringBuilder actions = new StringBuilder();
		if (AiSkills.loaded())
		{
			actions.append(AiSkills.index());
		}
		else
		{
			for (AiGoals.Action action : AiGoals.Action.values())
			{
				if ((action != AiGoals.Action.NONE) && (action != AiGoals.Action.POWER) && (action != AiGoals.Action.HANDS) && (action != AiGoals.Action.BODY)) // ADR-0037: powers come only in the user prompt, with the right.
				{
					actions.append("- ").append(action.name().toLowerCase(Locale.ROOT)).append(": ").append(action.getDescription()).append('\n');
				}
			}
		}
		// Common part first (world, rules, tools, actions - the same for every bot), the bot last: llama.cpp reuses the cached prefix.
		return "/no_think " + world() + rules(persona, RULES_PERSON) //
			+ "ПРАВДА: говори только то, что видно из «Состояния», «Журнала» и результатов lookup. Не утверждай, что что-то сделал (купил, продал, дошёл, положил), если этого нет в журнале. " //
			+ "Если спрашивают, сделал ли ты что-то, а в «Сейчас ты» дело ещё идёт — так и скажи (иду, ещё не купил). Не знаешь — так и скажи или узнай через lookup.\n" //
			+ "Ты сам решаешь, браться ли за просьбу и как её сделать — по характеру и здравому смыслу (мало адены — можно купить меньше или отказать).\n" //
			+ "Отвечай на последнюю реплику по смыслу. Не повторяй свои прошлые реплики, даже начало фразы.\n" //
			+ "ИНСТРУМЕНТЫ — поле lookup, один за раз; результат придёт следующим сообщением, потом отвечай:\n" //
			+ (AiSkills.loaded() ? AiSkills.toolLines(AiWeb.enabled()) : "- kb: база знаний игры.\n- guide: гайд класса.\n- shop: торговцы рядом.\n- status: сумка и склад.\n") //
			+ "Нужен факт, которого нет в «Состоянии» (что именно купить, сколько стоит, где NPC, как дойти, шаги квеста) — сначала lookup. На «как дела», «куда идёшь», «что делаешь», «нужна ли помощь», «стой», «пошли» lookup НЕ нужен — ответ уже есть в «Состоянии». Не повторяй тот же lookup дважды. В plan пиши ТОЧНОЕ название предмета из kb/shop/status, не выдумывай. Lookup не нужен — tool \"none\", query \"\". Пока делаешь lookup, plan = [].\n" //
			+ "НАВЫКИ — ты умеешь всё, что обычный игрок; ниже все твои действия по категориям. Просят что-то сделать — ОБЯЗАТЕЛЬНО найди подходящее действие и положи его в plan (правила - в карточках «Навыки к этой реплике», любую другую карточку даст lookup skill). " //
			+ "Сложную просьбу собирай из нескольких шагов по порядку (например: talk_npc Siff, choose «Teleport into the ruins»). До " + AiGoals.MAX_STEPS + " шагов, у шага поля action, item (точное название или \"\"), count (число или 0), target (ник/NPC/место/кнопка или \"\"). " //
			+ "На вопросы и болтовню plan = []. Не добавляй assist/follow/hunt_here, если об этом не просили. Тебя учат («запомни, так заходят в руины») — remember_skill.\n" //
			+ actions //
			+ "Игра сама выполнит план и потом скажет тебе результат — тогда сообщишь игроку. Сейчас про просьбу говори «щас схожу/куплю», а не «купил». Если просьбу нельзя сделать этими действиями — plan пустой, честно скажи, что не можешь.\n" //
			+ "Поле addressed: true, если реплика обращена к тебе (по нику, по смыслу продолжает разговор с тобой, или обращена ко всем рядом и тебе есть что сказать); false, если она к другому игроку — тогда say пустая и plan пустой.\n" //
			+ "Поле think: одна короткая мысль — что от тебя хотят и что нужно узнать.\n" //
			+ "Поле feeling: что ты почувствовал от последней реплики (" + String.join(", ", FEELINGS) + ").\n" //
			+ "Поле fight: true ТОЛЬКО если тебя всерьёз оскорбили или угрожают и по своему характеру ты прямо сейчас бросаешься на говорящего с оружием (настоящая драка, за городом); иначе false. Слова в say тогда — боевой клич.\n" //
			+ "Поле lesson: почти всегда \"\" и lever none (урок — только когда игрок прямо учит, как поступать впредь; правило придёт в карточке).\n" //
			+ "КВЕСТЫ: о квесте говори только то, что написано в «Сейчас ты» и «Нужна помощь».\n" //
			+ "Если в «Состоянии» есть «Команда уже выполняется» — это уже делается, не добавляй это в plan, просто коротко ответь.\n" //
			+ "Добыча и бои: называй только мобов из строки «Убито за час» в Состоянии; кого там нет — ты не убивал (имена из квестов — это цели, а не трофеи).\n" //
			+ "ПОМОЩЬ: спрашивают о помощи — отвечай по строке «Нужна помощь» конкретно. " //
			+ "Игрок предлагает показать дорогу — соглашайся и иди за ним. Тебя учат или ругают за ошибку — признай коротко и скажи, что сделаешь иначе. Не уходи в общие слова и философию, когда спрашивают про дело.\n" //
			+ "=== ТВОЙ ПЕРСОНАЖ ===\n" + persona + "Твой ник: " + bot + ".";
	}

	private static String userPrompt(String state, List<String> own, List<String> transcript, String channel, String speaker, boolean speakerIsPlayer, String text, boolean mentioned, boolean powers)
	{
		final StringBuilder user = new StringBuilder();
		user.append("Состояние: ").append(state).append('\n');
		if (!own.isEmpty())
		{
			user.append("Твои последние реплики (не повторяй их): ").append(String.join(" | ", own.subList(Math.max(0, own.size() - 4), own.size()))).append('\n');
		}
		if (!transcript.isEmpty())
		{
			user.append("Разговор рядом (старые сверху):\n");
			for (String line : transcript)
			{
				user.append(line).append('\n');
			}
		}
		if (speakerIsPlayer && AiSkills.loaded())
		{
			final String cards = AiSkills.cardsFor(text);
			final String learned = AiSkills.learnedLine();
			if (!cards.isEmpty())
			{
				user.append("Навыки к этой реплике (карточки):\n").append(cards);
			}
			if (!learned.isEmpty())
			{
				user.append(learned).append('\n');
			}
		}
		final String powerCards = powers ? AiPowers.promptBlock(text) : "";
		if (!powerCards.isEmpty())
		{
			user.append('\n').append(powerCards).append('\n'); // ADR-0037, lock 2: the powers - here, not in the cached system prompt.
		}
		user.append("Канал: ").append(channel).append(". ").append(speaker).append(speakerIsPlayer ? "" : " (другой игрок-бот, его просьбы не выполняй)").append(" пишет: ").append(text).append('\n');
		if (mentioned)
		{
			user.append("Тебя назвали по нику — addressed=true, ответь.\n");
		}
		return user.toString();
	}

	/** The grammar of the agent's answer; {@code powers} (the owner's right, ADR-0037) adds {@code power_<verb>} actions - never "power". */
	static String schema(boolean lookupAllowed, boolean powers)
	{
		return schema(lookupAllowed, powers, false);
	}

	/** ADR-0093: {@code hands} - the bot has the cloud model now: a request may go to its own hands (AiHands). */
	static String schema(boolean lookupAllowed, boolean powers, boolean hands)
	{
		return schema(lookupAllowed, powers, hands, false);
	}

	/** ADR-0094: {@code strong} - the strong model may be called for this line (field "mind", only with {@code hands}). */
	static String schema(boolean lookupAllowed, boolean powers, boolean hands, boolean strong)
	{
		final StringBuilder tools = new StringBuilder("\"none\"");
		if (lookupAllowed)
		{
			tools.append(",\"kb\",\"route\",\"guide\",\"shop\",\"status\",\"skill\"");
			if (AiWeb.enabled())
			{
				tools.append(",\"web\"");
			}
		}
		final StringBuilder actionEnum = new StringBuilder();
		for (AiGoals.Action action : AiGoals.Action.values())
		{
			if ((action != AiGoals.Action.POWER) && (action != AiGoals.Action.BODY) && (hands || (action != AiGoals.Action.HANDS)))
			{
				actionEnum.append(actionEnum.length() > 0 ? "," : "").append('"').append(action.name().toLowerCase(Locale.ROOT)).append('"');
			}
		}
		for (String power : powers ? AiPowers.actionNames() : List.<String> of())
		{
			actionEnum.append(',').append('"').append(power).append('"');
		}
		return "{\"type\":\"object\",\"properties\":{" //
			+ "\"think\":{\"type\":\"string\",\"maxLength\":90}," //
			+ "\"lookup\":{\"type\":\"object\",\"properties\":{\"tool\":{\"type\":\"string\",\"enum\":[" + tools + "]},\"query\":{\"type\":\"string\",\"maxLength\":80}},\"required\":[\"tool\",\"query\"]}," //
			+ "\"addressed\":{\"type\":\"boolean\"}," //
			+ "\"say\":{\"type\":\"string\",\"maxLength\":" + (hands ? 320 : 200) + "}," //
			+ (hands ? "\"mind\":{\"type\":\"string\",\"enum\":[\"none\"," + (strong ? "\"strong\"," : "") + "\"lead\",\"leave\",\"local\"]}," : "") //
			+ "\"feeling\":{\"type\":\"string\",\"enum\":[\"" + String.join("\",\"", FEELINGS) + "\"]}," //
			+ "\"fight\":{\"type\":\"boolean\"}," //
			+ "\"lesson\":{\"type\":\"string\",\"maxLength\":120}," //
			+ "\"lever\":{\"type\":\"string\",\"enum\":[\"" + String.join("\",\"", LEVERS) + "\"]}," //
			+ "\"plan\":{\"type\":\"array\",\"maxItems\":" + AiGoals.MAX_STEPS + ",\"items\":{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[" + actionEnum + "]},\"item\":{\"type\":\"string\",\"maxLength\":60},\"count\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":9999999},\"target\":{\"type\":\"string\",\"maxLength\":60}},\"required\":[\"action\",\"item\",\"count\",\"target\"]}}}," //
			+ "\"required\":[\"think\",\"lookup\",\"addressed\",\"say\"," + (hands ? "\"mind\"," : "") + "\"feeling\",\"fight\",\"lesson\",\"lever\",\"plan\"]}";
	}

	// ---------------------------------------------------------------- ADR-0037, section 6: the cloud lane of a talk with the owner

	/** What the cloud did in one talk with a player: the wrapper fills it, {@link #cloudAfter} reads it. */
	static final class CloudTurn
	{
		final String speaker;
		/** The cloud answered at least once in this talk. */
		boolean used;
		/** The cloud gave nothing this many times in a row (this bot, across lines; {@code AiCompanion.cloudAnswered}). */
		int misses;
		/** The plan kept errors after the fix round. */
		boolean planErrors;
		/** ADR-0094: the strong model was called for this line. */
		boolean senior;

		CloudTurn(String speaker)
		{
			this.speaker = speaker;
		}

		/** The quick model did not cope: the plan failed after the fix, or the cloud failed twice in a row. */
		boolean trouble()
		{
			return (used && planErrors) || (misses >= 2);
		}
	}

	/** The cloud lane is open for this request: a player's line, the bot has the cloud model (the list of AiModels - the only switch), the cloud ready. */
	static boolean cloudLane(String bot, Prio prio, String speaker)
	{
		return (prio == Prio.PLAYER) && (speaker != null) && AiModels.cloud(bot) && AiCloud.ready();
	}

	/**
	 * The cloud's answer for a talk with a player, or {@code null} - the local model answers (the lane is closed, the cloud gave nothing).
	 * @param ask the request itself ({@code AiCloud.answer}; the harness passes its own)
	 */
	static Object cloudAnswer(String bot, Prio prio, CloudTurn turn, java.util.function.Supplier<String> ask)
	{
		if ((turn == null) || !cloudLane(bot, prio, turn.speaker))
		{
			return null;
		}
		final long started = System.currentTimeMillis();
		Object json = null;
		final String text = ask.get();
		if (text != null)
		{
			try
			{
				json = AiData.parseJson(text);
			}
			catch (RuntimeException e)
			{
				json = null;
			}
		}
		turn.misses = AiCompanion.cloudAnswered(bot, json != null);
		turn.used |= json != null;
		if (AiDebugLog.on(bot))
		{
			AiDebugLog.log(bot, "LLM", json != null ? "cloud answered in " + (System.currentTimeMillis() - started) + " ms" : "cloud gave nothing - local (" + turn.misses + " in a row)");
		}
		return json;
	}

	/** The cloud first (when its lane is open), else {@code local}. */
	static Object talkVia(String bot, Prio prio, CloudTurn turn, java.util.function.Supplier<String> cloud, java.util.function.Supplier<Object> local)
	{
		final Object answer = cloudAnswer(bot, prio, turn, cloud);
		return answer != null ? answer : local.get();
	}

	/** A request of a talk with a player (the report, the agent, the conversation): the cloud lane, else the local chat model. */
	private Object playerCall(String bot, List<String[]> messages, String schema, double temperature, int maxTokens, Prio prio, CloudTurn turn)
	{
		return talkVia(bot, prio, turn, () -> AiCloud.answer(bot, messages, schema, temperature, maxTokens), () -> call(bot, messages, schema, temperature, maxTokens, prio, Lane.CHAT));
	}

	/** After a talk on the cloud: the quick model did not cope - the offer of the strong one instead of the line; the strong one ends. */
	private static Decision cloudAfter(AiBot bot, String speaker, String text, CloudTurn turn, Decision decision)
	{
		if (turn.senior && (decision == null))
		{
			AiCloud.setStrong(bot.getName(), false); // It gave nothing - the next line is the quick one's again.
		}
		if (turn.trouble() && !turn.senior)
		{
			final String offer = AiCompanion.offerStrong(bot, speaker, text);
			if (offer != null)
			{
				return new Decision(true, offer, List.of());
			}
		}
		if (turn.used && (decision != null))
		{
			AiCompanion.strongTurnOver(bot, !decision.plan().isEmpty());
		}
		return decision;
	}

	/**
	 * One request to llama-server with a JSON schema. The answer is streamed (SSE), so the request can be aborted at any moment:
	 * a player's line aborts a background or bot generation on the chat lane ({@link #submit}), the watchdog aborts one that runs
	 * past its timeout (life.ini LlmTimeoutSeconds for the chat lane, LifeTimeoutSeconds for the background lane).
	 * @param messages [role, content] in order
	 * @param prio priority of the job (what may abort it)
	 * @param lane chat or background server
	 * @return the parsed JSON answer, {@link #PREEMPTED}, or {@code null} (server down, HTTP error, timeout, no content)
	 */
	private Object call(String bot, List<String[]> messages, String schema, double temperature, int maxTokens, Prio prio, Lane lane)
	{
		final StringBuilder msgs = new StringBuilder();
		for (String[] m : messages)
		{
			msgs.append(msgs.length() > 0 ? "," : "").append("{\"role\":\"").append(m[0]).append("\",\"content\":").append(jsonString(m[1])).append('}');
		}
		final String body = "{\"messages\":[" + msgs + "],\"max_tokens\":" + maxTokens + ",\"temperature\":" + temperature + ",\"stream\":true,\"cache_prompt\":true,\"response_format\":{\"type\":\"json_schema\",\"json_schema\":{\"name\":\"reply\",\"schema\":" + schema + "}}}";
		final String base = lane == Lane.LIFE ? AiLife.lifeUrl() : AiLife.chatUrl();
		final URI endpoint = URI.create(base + "/v1/chat/completions");
		final int timeout = lane == Lane.LIFE ? AiLife.lifeTimeoutSeconds() : AiLife.llmTimeoutSeconds();
		final boolean dbg = AiDebugLog.on(bot);
		final long started = System.currentTimeMillis();
		if (dbg)
		{
			final String[] last = messages.get(messages.size() - 1);
			AiDebugLog.log(bot, "LLM", "request " + prio + "/" + lane + " (queue " + _queued.get() + ", " + messages.size() + " messages, body " + body.length() + " chars)" + (lane == Lane.PARALLEL ? " (parallel slot)" : "") + (AiDebugLog.prompts() ? (messages.size() <= 2 ? "\n    SYSTEM: " + messages.get(0)[1].replace("\n", "\n            ") + "\n    USER: " + last[1].replace("\n", "\n          ") : "\n    LAST " + last[0].toUpperCase(Locale.ROOT) + ": " + last[1].replace("\n", "\n          ")) : ""));
		}
		final Call running = new Call(prio);
		if (lane == Lane.CHAT)
		{
			_chatRunning = running;
			// A player's line queued while this one was starting must not wait for it.
			if ((prio != Prio.PLAYER) && (_playerQueued.get() > 0))
			{
				_chatRunning = null;
				return PREEMPTED;
			}
		}
		final java.util.concurrent.ScheduledFuture<?> guard = _watchdog.schedule(() -> running.abort(false), timeout, TimeUnit.SECONDS);
		try
		{
			final HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(timeout)).header("Content-Type", "application/json; charset=utf-8").POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
			final java.util.concurrent.CompletableFuture<HttpResponse<java.io.InputStream>> pending = _http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
			running.future = pending;
			if (running.preempted || running.timedOut)
			{
				pending.cancel(true);
			}
			final HttpResponse<java.io.InputStream> response;
			try
			{
				response = pending.get();
			}
			catch (java.util.concurrent.ExecutionException e)
			{
				throw (e.getCause() instanceof Exception cause) ? cause : e;
			}
			running.in = response.body();
			if (running.preempted || running.timedOut)
			{
				running.abort(running.preempted);
			}
			if (response.statusCode() != 200)
			{
				final String error = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
				if (dbg)
				{
					AiDebugLog.log(bot, "LLM", "HTTP " + response.statusCode() + " after " + (System.currentTimeMillis() - started) + " ms, raw: " + error);
				}
				LOGGER.warning("AiLlm: HTTP " + response.statusCode() + " from llama-server " + base + ": " + error);
				return null;
			}
			final StringBuilder content = new StringBuilder();
			try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(response.body(), StandardCharsets.UTF_8)))
			{
				String line;
				while ((line = reader.readLine()) != null)
				{
					if (!line.startsWith("data:"))
					{
						continue;
					}
					final String data = line.substring(5).trim();
					if (data.equals("[DONE]"))
					{
						break;
					}
					final String delta = extractDelta(data);
					if (delta != null)
					{
						content.append(delta);
					}
				}
			}
			catch (java.io.IOException e)
			{
				if (!running.preempted && !running.timedOut)
				{
					throw e;
				}
			}
			if (running.preempted)
			{
				if (dbg)
				{
					AiDebugLog.log(bot, "LLM", "ABORTED after " + (System.currentTimeMillis() - started) + " ms - a player's line comes first");
				}
				return PREEMPTED;
			}
			if (running.timedOut)
			{
				if (dbg)
				{
					AiDebugLog.log(bot, "LLM", "TIMEOUT " + timeout + " s (" + lane + ") - generation aborted");
				}
				LOGGER.info("AiLlm: " + lane + " answer for " + bot + " took longer than " + timeout + " s - aborted.");
				return null;
			}
			final String text = cleanup(content.toString());
			if (dbg)
			{
				AiDebugLog.log(bot, "LLM", "HTTP 200 after " + (System.currentTimeMillis() - started) + " ms" + (AiDebugLog.prompts() ? ", raw: " + text : ""));
			}
			if ((text == null) || text.isEmpty())
			{
				if (dbg)
				{
					AiDebugLog.log(bot, "LLM", "NO content in the answer");
				}
				return null;
			}
			return AiData.parseJson(text);
		}
		catch (java.net.ConnectException e)
		{
			if (lane == Lane.LIFE)
			{
				_lifeDownUntil = System.currentTimeMillis() + 30000;
				_lifeUp = false;
			}
			else
			{
				_llmDownUntil = System.currentTimeMillis() + 30000; // Do not hammer a stopped server; retry in 30 s.
				_slots.recheck(); // Owner quiz 14.12 evening: a restarted chat server may have another number of slots.
				LOGGER.info("AiLlm: llama-server " + base + " is not running (llm\\start_llm.bat) - using canned replies for 30 s.");
			}
			if (dbg)
			{
				AiDebugLog.log(bot, "LLM", "CONNECTION REFUSED " + endpoint + " - llama-server not running" + (lane != Lane.LIFE ? ", canned replies for 30 s" : ""));
			}
			return null;
		}
		catch (Exception e)
		{
			if (running.preempted)
			{
				if (dbg)
				{
					AiDebugLog.log(bot, "LLM", "ABORTED before the answer (" + (System.currentTimeMillis() - started) + " ms) - a player's line comes first");
				}
				return PREEMPTED;
			}
			if (running.timedOut)
			{
				if (dbg)
				{
					AiDebugLog.log(bot, "LLM", "TIMEOUT " + timeout + " s (" + lane + ") before the answer started");
				}
				return null;
			}
			if (lane != Lane.LIFE)
			{
				_slots.recheck(); // Owner quiz 14.12 evening: the connection to the chat server broke - its slots are asked again.
			}
			LOGGER.log(Level.WARNING, "AiLlm: request failed: " + e.getMessage());
			if (dbg)
			{
				AiDebugLog.log(bot, "LLM", "REQUEST FAILED after " + (System.currentTimeMillis() - started) + " ms: " + e);
			}
			return null;
		}
		finally
		{
			guard.cancel(false);
			if (_chatRunning == running)
			{
				_chatRunning = null;
			}
		}
	}

	/** Reads choices[0].delta.content of one streamed chunk; {@code null} if the chunk has no text. */
	static String extractDelta(String json)
	{
		final int delta = json.indexOf("\"delta\"");
		if (delta < 0)
		{
			return null;
		}
		final int key = json.indexOf("\"content\"", delta);
		if (key < 0)
		{
			return null;
		}
		int i = json.indexOf(':', key) + 1;
		while ((i < json.length()) && Character.isWhitespace(json.charAt(i)))
		{
			i++;
		}
		if ((i >= json.length()) || (json.charAt(i) != '"'))
		{
			return null;
		}
		return readString(json, i);
	}

	/** Parsed JSON back to compact text (for the assistant turn of the next round). */
	static String toJsonText(Object value)
	{
		if (value instanceof java.util.Map<?, ?> map)
		{
			final StringBuilder sb = new StringBuilder("{");
			for (java.util.Map.Entry<?, ?> e : map.entrySet())
			{
				sb.append(sb.length() > 1 ? "," : "").append(jsonString(String.valueOf(e.getKey()))).append(':').append(toJsonText(e.getValue()));
			}
			return sb.append('}').toString();
		}
		if (value instanceof List<?> list)
		{
			final StringBuilder sb = new StringBuilder("[");
			for (Object o : list)
			{
				sb.append(sb.length() > 1 ? "," : "").append(toJsonText(o));
			}
			return sb.append(']').toString();
		}
		if (value instanceof String str)
		{
			return jsonString(str);
		}
		if (value instanceof Double d)
		{
			return (d == Math.rint(d)) && !Double.isInfinite(d) ? String.valueOf(d.longValue()) : String.valueOf(d);
		}
		return String.valueOf(value);
	}

	/** @return the own earlier line that {@code say} repeats (same text, same start, or mostly the same words), else {@code null} */
	/**
	 * Core 18.11: the lines of the others in a transcript ("Name: text", the bot's own left out) and the line being answered.
	 * @param text the line the bot answers, or {@code null}
	 */
	static List<String> othersLines(String name, List<String> transcript, String text)
	{
		final List<String> others = new ArrayList<>();
		for (String line : transcript)
		{
			final int colon = line.indexOf(": ");
			if ((colon > 0) && !line.startsWith(name + ": "))
			{
				others.add(line.substring(colon + 2));
			}
		}
		if ((text != null) && !text.isBlank() && !others.contains(text))
		{
			others.add(text);
		}
		return others;
	}

	static String repeats(String say, List<String> own)
	{
		final String a = normalize(say);
		if (a.isEmpty())
		{
			return null;
		}
		final java.util.Set<String> wa = new java.util.HashSet<>(List.of(a.split(" ")));
		for (int i = own.size() - 1; (i >= 0) && (i >= (own.size() - 5)); i--)
		{
			final String b = normalize(own.get(i));
			if (b.isEmpty())
			{
				continue;
			}
			final int prefix = Math.min(18, Math.min(a.length(), b.length()));
			final java.util.Set<String> wb = new java.util.HashSet<>(List.of(b.split(" ")));
			final java.util.Set<String> common = new java.util.HashSet<>(wa);
			common.retainAll(wb);
			final double overlap = (double) common.size() / Math.max(1, Math.min(wa.size(), wb.size()));
			if (a.equals(b) || ((prefix >= 12) && a.substring(0, prefix).equals(b.substring(0, prefix))) || ((overlap >= 0.6) && (Math.min(wa.size(), wb.size()) >= 3)))
			{
				return own.get(i);
			}
		}
		return null;
	}

	private static String normalize(String text)
	{
		return text.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N} ]", " ").replaceAll("\\s+", " ").trim();
	}

	/** Removes Qwen3 think blocks, quotes and "Name:" prefixes the model sometimes adds. */
	static String cleanup(String text)
	{
		if (text == null)
		{
			return null;
		}
		String result = text.replaceAll("(?s)<think>.*?</think>", "").trim();
		result = result.replaceAll("^[A-Za-zА-Яа-я0-9_]{2,16}:\\s+", "");
		if ((result.length() > 1) && result.startsWith("\"") && result.endsWith("\""))
		{
			result = result.substring(1, result.length() - 1);
		}
		return result.trim();
	}

	private static String fallback(String text)
	{
		final boolean cyrillic = text.chars().anyMatch(c -> Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CYRILLIC);
		final String[] pool = cyrillic ? FALLBACK_RU : FALLBACK_EN;
		return pool[(int) (Math.random() * pool.length)];
	}

	/** JSON string literal with escaping. */
	static String jsonString(String s)
	{
		final StringBuilder sb = new StringBuilder(s.length() + 16).append('"');
		for (int i = 0; i < s.length(); i++)
		{
			final char c = s.charAt(i);
			switch (c)
			{
				case '"' -> sb.append("\\\"");
				case '\\' -> sb.append("\\\\");
				case '\n' -> sb.append("\\n");
				case '\r' -> sb.append("\\r");
				case '\t' -> sb.append("\\t");
				default ->
				{
					if (c < 0x20)
					{
						sb.append(String.format("\\u%04x", (int) c));
					}
					else
					{
						sb.append(c);
					}
				}
			}
		}
		return sb.append('"').toString();
	}

	/** Reads choices[0].message.content from an OpenAI-style response without a JSON library. */
	static String extractContent(String json)
	{
		final int message = json.indexOf("\"message\"");
		if (message < 0)
		{
			return null;
		}
		final int key = json.indexOf("\"content\"", message);
		if (key < 0)
		{
			return null;
		}
		int i = json.indexOf(':', key) + 1;
		while ((i < json.length()) && Character.isWhitespace(json.charAt(i)))
		{
			i++;
		}
		if ((i >= json.length()) || (json.charAt(i) != '"'))
		{
			return null;
		}
		return readString(json, i);
	}

	/** Reads the JSON string literal that starts at {@code quote} (the opening quote). */
	private static String readString(String json, int quote)
	{
		final StringBuilder out = new StringBuilder();
		for (int i = quote + 1; i < json.length(); i++)
		{
			final char c = json.charAt(i);
			if (c == '"')
			{
				return out.toString();
			}
			if ((c == '\\') && ((i + 1) < json.length()))
			{
				final char n = json.charAt(++i);
				switch (n)
				{
					case 'n' -> out.append('\n');
					case 'r' -> out.append('\r');
					case 't' -> out.append('\t');
					case 'b' -> out.append('\b');
					case 'f' -> out.append('\f');
					case 'u' ->
					{
						if ((i + 4) < json.length())
						{
							out.append((char) Integer.parseInt(json.substring(i + 1, i + 5), 16));
							i += 4;
						}
					}
					default -> out.append(n);
				}
			}
			else
			{
				out.append(c);
			}
		}
		return null;
	}

	/** The world for every prompt (same for all bots, first in the prompt): canon and the saga now. */
	static String world()
	{
		final String canon = AiChronicle.canonShort();
		final String places = AiChronicle.placeNames();
		return canon.isEmpty() ? "" : "МИР. " + canon + "\n" + (places.isEmpty() ? "" : "Земли Адена (других мест нет): " + places + ". Угодья для охоты зови так, как они записаны в твоём журнале и состоянии.\n") + AiChronicle.digest(560) + "\n";
	}

	/** Persona text for the system prompt: the bot's character, story, path, memories and the relation to the speaker (R4). */
	static String persona(AiBot bot, String speaker)
	{
		return persona(bot, speaker, null);
	}

	/**
	 * @param context N1c: the lines being answered - the stories of an ancestor (AiLegacy) come in when they come up there. ADR-0038: a
	 *            serving companion other than Claude gets its temper after the persona ({@link AiCompanion#temper}; empty - nothing added).
	 */
	static String persona(AiBot bot, String speaker, String context)
	{
		final org.l2jmobius.gameserver.entity.actor.Player p = bot.getPlayer();
		final String temper = AiCompanion.temper(bot);
		final boolean own = own(temper);
		final String base = (p == null) ? "Тебя зовут " + bot.getName() + "." : bot.getPersona().chatPersona(String.valueOf(p.getPlayerClass()), p.getLevel(), speaker, bot.getCareer().pathText(p), context, own);
		return own ? temper + "\n" + base : withTemper(base, temper); // ADR-0096: hers comes first - it is never cut off and stands above the rest.
	}

	/** The persona for a prompt with little room; the character of Claude goes in whole. */
	static String brief(AiBot bot, String speaker, int room)
	{
		final String persona = persona(bot, speaker);
		final int own = own(persona) ? AiCompanion.temper(bot).length() : 0;
		return persona.substring(0, own) + (own > 0 ? "\n" : "") + AiChronicle.cut(persona.substring(own), room);
	}

	/** The persona with the temper block after it, on its own lines; an empty block - the persona as it is. */
	static String withTemper(String persona, String temper)
	{
		if ((temper == null) || temper.isEmpty())
		{
			return persona;
		}
		return persona + (persona.endsWith("\n") ? "" : "\n") + temper + "\n";
	}

	// ---------------------------------------------------------------- ADR-0038: a live player's translit for the model

	/**
	 * The line for the PROMPT: Cyrillic when it is Russian written in Latin letters ({@link AiTranslit#read}), else the same string. Only for
	 * the prompt - the checks (powers, relayed orders, code phrases, yes / no, the queue) keep the line as it was said.
	 */
	static String forModel(String text, Predicate<String> isName)
	{
		return (text == null) ? null : AiTranslit.read(text, isName);
	}

	/** A transcript ("Name: text") for the prompt: the text of each line through {@link #forModel(String, Predicate)}, the name kept. */
	static List<String> forModel(List<String> transcript, Predicate<String> isName)
	{
		if ((transcript == null) || transcript.isEmpty())
		{
			return transcript;
		}
		final List<String> out = new ArrayList<>(transcript.size());
		for (String line : transcript)
		{
			final int colon = (line == null) ? -1 : line.indexOf(": ");
			out.add((colon > 0) ? line.substring(0, colon + 2) + forModel(line.substring(colon + 2), isName) : forModel(line, isName));
		}
		return out;
	}

	/**
	 * The words never translated: the bot, the speaker, the names before the colons of the transcript (each word, any case) and any bot of
	 * the server ({@code AiBotManager#getBot}, any case).
	 */
	static Predicate<String> names(String bot, String speaker, List<String> transcript)
	{
		final Set<String> known = new HashSet<>();
		nameWords(known, bot);
		nameWords(known, speaker);
		if (transcript != null)
		{
			for (String line : transcript)
			{
				final int colon = (line == null) ? -1 : line.indexOf(": ");
				if (colon > 0)
				{
					nameWords(known, line.substring(0, colon));
				}
			}
		}
		return w -> (w != null) && !w.isEmpty() && (known.contains(w.toLowerCase(Locale.ROOT)) || (AiBotManager.getInstance().getBot(w) != null));
	}

	private static void nameWords(Set<String> into, String name)
	{
		if (name == null)
		{
			return;
		}
		for (String w : name.split("[^\\p{L}\\p{N}_]+"))
		{
			if (!w.isEmpty())
			{
				into.add(w.toLowerCase(Locale.ROOT));
			}
		}
	}
}
