/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Banter of the companions (ADR-0038, section 3; owner quiz 09.12: "once in 3-6 minutes, the player's line is more important"): the
 * companions of a live player, his animated NPCs and now and then an ordinary bot nearby talk, quarrel or discuss a topic among themselves.
 * One request to the local model for the whole exchange (label BANTER), the lines go out one by one with a pause; the owner's line drops
 * the rest. Logic: no Mobius core calls - Player getters, World.getPlayer and the methods of the module.
 */
package org.l2jmobius.gameserver.aibots;

import static org.l2jmobius.gameserver.aibots.AiBanterTalk.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * The banter (ADR-0038, sections 3 and 5).
 * <ul>
 * <li><b>Who</b>: for every live player in the game - the bots serving him ({@link AiCompanion#companionsOf}), his animated
 * ({@link AiPuppet#cards}) and, at most in every {@value AiBanterTalk#THIRD_EVERY}rd banter, an ordinary bot within {@value AiBanterTalk#THIRD_RANGE} of him. At
 * least two speakers, within {@value AiBanterTalk#GROUP_RANGE} of each other and of the owner, alive, not in a fight.</li>
 * <li><b>When</b>: a random time between {@code BanterMinMinutes} and {@code BanterMaxMinutes} after the last banter or after the owner
 * came ({@code max} = 0 - never), the owner silent for {@value AiBanterTalk#QUIET_MS} ms. The owner's request starts it at once.</li>
 * <li><b>What</b>: a random topic of the ones known now (the place, a recent fight, the owner, a miracle, the lore of the world, each
 * other) or the owner's; a quarrel by the {@code quarrel} of the tempers; the model writes 2-4 lines, the code keeps only the lines of the
 * speakers.</li>
 * <li><b>Out</b>: a line every 5-10 s ({@link #tick} every {@value AiBanterTalk#TICK_MS} ms): a bot in the general chat ({@link AiSocial#sayModel} -
 * a companion's line goes to the voice queue there, an ordinary bot's does not), an animated one - {@link AiPuppet#say}.</li>
 * <li><b>Cancel</b>: the owner spoke - the lines not said and an answer asked before his line are dropped; a speaker in a fight, dead,
 * released or gone - the rest is dropped.</li>
 * <li><b>Memory</b>: an ordinary bot that spoke - one line into its memory at most once per {@value AiBanterTalk#MEMORY_GAP_MS} ms; the talk
 * transcripts of the bots are not touched.</li>
 * </ul>
 * The family: AiBanter (the facade - the schedule, the lines out, the cancel, the game facts) and {@link AiBanterTalk} (the pure rules, the
 * prompt, the answer, the owner's request in words); outside the family only AiBanter is called. The harness {@code tools\banter_test}.
 */
final class AiBanter
{
	private static final Logger LOGGER = Logger.getLogger(AiBanter.class.getName());

	private static final String CATEGORY = "CHAT";

	/** The banter of one owner: the schedule, the answer waited for, the lines to say. Every method on the clock passed in. */
	static final class Run
	{
		final String owner;
		private long _nextAt;
		private long _lastAt = NONE;
		private long _heardAt = NONE;
		private int _gen;
		private boolean _waiting;
		private long _askedAt = NONE;
		private boolean _byRequest;
		private final Deque<Line> _lines = new ArrayDeque<>();
		private long _lineAt = NONE;
		private List<Member> _who = List.of();
		private String _topic = "";
		private int _sinceThird = THIRD_EVERY - 1;
		private Ask _ask;
		private long _askAt = NONE;

		Run(String owner, long now, int min, int max, Random rnd)
		{
			this.owner = owner;
			_nextAt = nextAt(now, min, max, rnd);
		}

		/** The owner said something: the silence counts anew; a banter running (not his fresh request) is dropped. @return {@code true} - dropped */
		synchronized boolean heard(long now)
		{
			_heardAt = now;
			if ((_ask != null) && ((now - _askAt) > REQUEST_GRACE_MS))
			{
				_ask = null;
			}
			if ((_waiting || !_lines.isEmpty()) && !(_byRequest && ((now - _askedAt) <= REQUEST_GRACE_MS)))
			{
				drop();
				return true;
			}
			return false;
		}

		/** The model is asked now. @return the generation the answer must bring */
		synchronized int begin(long now, boolean byRequest)
		{
			_gen++;
			_waiting = true;
			_askedAt = now;
			_byRequest = byRequest;
			_lines.clear();
			return _gen;
		}

		/** The model refused the request: as if not asked. */
		synchronized void abandon(int gen)
		{
			if (gen == _gen)
			{
				_waiting = false;
			}
		}

		/** The request is on its way: the schedule moves on. */
		synchronized void sent(long now, List<Member> who, String topic, boolean third, long next)
		{
			_lastAt = now;
			_nextAt = next;
			_who = List.copyOf(who);
			_topic = topic;
			_sinceThird = third ? 0 : (_sinceThird + 1);
			if (_byRequest)
			{
				_ask = null;
			}
		}

		/** The answer came. @return {@code true} - the lines will be said */
		synchronized boolean answer(int gen, long now, List<Line> got)
		{
			if ((gen != _gen) || !_waiting)
			{
				return false;
			}
			_waiting = false;
			if (!fresh(_askedAt, _heardAt, _byRequest) || (got == null) || (got.size() < LINES_MIN))
			{
				return false;
			}
			_lines.addAll(got);
			_lineAt = now;
			return true;
		}

		/** A line is due now. */
		synchronized boolean ready(long now)
		{
			return !_lines.isEmpty() && (now >= _lineAt);
		}

		/** The next line and the pause after it; {@code null} - none due. */
		synchronized Line take(long now, Random rnd)
		{
			if (!ready(now))
			{
				return null;
			}
			_lineAt = now + pause(rnd);
			return _lines.poll();
		}

		/** Drops the lines not said and the answer waited for. */
		synchronized void drop()
		{
			_lines.clear();
			_waiting = false;
			_gen++;
		}

		/** An answer waited too long is given up. */
		synchronized void expire(long now)
		{
			if (_waiting && ((now - _askedAt) > ANSWER_WAIT_MS))
			{
				drop();
			}
			if ((_ask != null) && ((now - _askAt) > REQUEST_RETRY_MS))
			{
				_ask = null;
			}
		}

		/** A banter of its own accord is due: nothing running, the time came, the owner silent. */
		synchronized boolean due(long now)
		{
			return !busy() && (now >= _nextAt) && quiet(_heardAt, now);
		}

		synchronized boolean busy()
		{
			return _waiting || !_lines.isEmpty();
		}

		synchronized void reschedule(long now, int min, int max, Random rnd)
		{
			_nextAt = nextAt(now, min, max, rnd);
		}

		synchronized void request(Ask ask, long now)
		{
			_ask = ask;
			_askAt = now;
		}

		synchronized Ask pendingAsk()
		{
			return busy() ? null : _ask;
		}

		synchronized int sinceThird()
		{
			return _sinceThird;
		}

		synchronized List<Member> who()
		{
			return _who;
		}

		/** The word of the last topic ("" - none yet). */
		synchronized String topic()
		{
			return _topic;
		}

		synchronized int left()
		{
			return _lines.size();
		}

		synchronized String json(long now)
		{
			final StringBuilder names = new StringBuilder();
			for (Member m : _who)
			{
				names.append(names.length() > 0 ? "," : "").append(AiLlm.jsonString(m.name()));
			}
			final long next = _nextAt == Long.MAX_VALUE ? -1 : Math.max(0, (_nextAt - now) / 1000);
			return "{\"owner\":" + AiLlm.jsonString(owner) + ",\"running\":" + busy() + ",\"last\":" + (_lastAt == NONE ? -1 : (now - _lastAt) / 1000) + ",\"topic\":" + AiLlm.jsonString(_topic) + ",\"speakers\":[" + names + "],\"next\":" + next + "}";
		}
	}

	private static volatile LongSupplier _clock = System::currentTimeMillis;
	private static volatile int _min = DEFAULT_MIN_MINUTES;
	private static volatile int _max = DEFAULT_MAX_MINUTES;
	/** Lower-case owner name -> his banter. */
	private static final Map<String, Run> RUNS = new ConcurrentHashMap<>();
	/** Lower-case ordinary bot name -> when a banter went into its memory. */
	private static final Map<String, Long> MEMORY = new HashMap<>();

	private AiBanter()
	{
	}

	/** For the harness: a clock instead of the system one (milliseconds). */
	static void setClock(LongSupplier clock)
	{
		_clock = clock;
	}

	/** For the harness: forgets every banter and memory mark (as after a restart). */
	static void reset()
	{
		RUNS.clear();
		synchronized (MEMORY)
		{
			MEMORY.clear();
		}
	}

	// ---------------------------------------------------------------- the interface (ADR-0038, section 5)

	/** life.ini {@code BanterMinMinutes} / {@code BanterMaxMinutes}, minutes; {@code max} = 0 - the banter is off. The schedules start anew. */
	static void setMinutes(int min, int max)
	{
		_max = Math.max(0, max);
		_min = Math.max(0, Math.min(min, _max));
		final long now = _clock.getAsLong();
		for (Run run : RUNS.values())
		{
			run.reschedule(now, _min, _max, ThreadLocalRandom.current());
		}
	}

	/** The owner said something (any channel, typed or by voice): the silence counts anew, a running banter is dropped. */
	static void heard(String owner)
	{
		if ((owner == null) || owner.isBlank())
		{
			return;
		}
		final Run run = run(owner, _clock.getAsLong());
		if (run.heard(_clock.getAsLong()))
		{
			dbg(owner, "the owner spoke - the banter dropped");
		}
	}

	/** From the 5-second task of AiBotManager. Never throws. */
	static void tick()
	{
		try
		{
			final long now = _clock.getAsLong();
			final Set<String> online = new HashSet<>();
			for (Player owner : AiSocial.realPlayers())
			{
				final String key = key(owner.getName());
				online.add(key);
				final List<Member> group = group(owner);
				if (group.isEmpty())
				{
					RUNS.remove(key); // Nobody serves him: the schedule starts anew when somebody does ("after he came").
					continue;
				}
				tickOwner(owner, run(owner.getName(), now), group, now);
			}
			RUNS.keySet().removeIf(k -> !online.contains(k));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBanter: the tick failed", e);
		}
	}

	/**
	 * The owner asks for a banter ("поговорите между собой", "обсудите <тема>", "поругайтесь", "поговори с <имя>").
	 * @return {@code true} - the line was a request and is handled (the banter asked for, or "Не с кем." said)
	 */
	static boolean request(Player owner, String text)
	{
		if ((owner == null) || (text == null))
		{
			return false;
		}
		final List<Member> group = group(owner);
		final List<Member> near = bystanders(owner, LEAVE_RANGE);
		final List<String> names = new ArrayList<>();
		group.forEach(m -> names.add(m.name()));
		near.forEach(m -> names.add(m.name()));
		final Ask ask = ask(text, names);
		if (ask == null)
		{
			return false;
		}
		final List<Member> pool = new ArrayList<>(group);
		for (Member m : near)
		{
			if (m.name().equalsIgnoreCase(ask.named()))
			{
				pool.add(m);
			}
		}
		final List<Member> who = speakers(pool, null);
		if (who.size() < LINES_MIN)
		{
			return refuse(owner, group);
		}
		final long now = _clock.getAsLong();
		final Run run = run(owner.getName(), now);
		run.drop();
		run.request(ask, now);
		dbg(owner.getName(), "the owner asks a banter: " + ask);
		launch(owner, run, who, ask, false, now);
		return true;
	}

	/** The act TALK_TO of an animated one: {@code speaker} talks with {@code target} about {@code topic}. @return {@code true} - asked */
	static boolean request(String owner, String speaker, String target, String topic)
	{
		final Player o = (owner == null) ? null : World.getPlayer(owner);
		if ((o == null) || !o.isOnline() || (speaker == null) || (target == null) || speaker.equalsIgnoreCase(target))
		{
			return false;
		}
		final List<Member> pool = new ArrayList<>();
		for (Member m : group(o))
		{
			if (m.name().equalsIgnoreCase(speaker) || m.name().equalsIgnoreCase(target))
			{
				pool.add(m);
			}
		}
		for (Member m : bystanders(o, LEAVE_RANGE))
		{
			if (m.name().equalsIgnoreCase(target))
			{
				pool.add(m);
			}
		}
		final List<Member> who = speakers(pool, null);
		if (who.size() < LINES_MIN)
		{
			return false;
		}
		final long now = _clock.getAsLong();
		final Run run = run(owner, now);
		run.drop();
		final Ask ask = new Ask(toneOf(topic), ((topic == null) || topic.isBlank()) ? null : clip(topic, LINE_MAX), target);
		run.request(ask, now);
		launch(o, run, who, ask, false, now);
		return true;
	}

	/** {@code {"enabled","min","max","owners":[{"owner","running","last","topic","speakers","next"}]}}: seconds; -1 - never / off. */
	static String statusJson()
	{
		final long now = _clock.getAsLong();
		final StringBuilder sb = new StringBuilder();
		for (Run run : RUNS.values())
		{
			sb.append(sb.length() > 0 ? "," : "").append(run.json(now));
		}
		return "{\"enabled\":" + (_max > 0) + ",\"min\":" + _min + ",\"max\":" + _max + ",\"owners\":[" + sb + "]}";
	}

	// ---------------------------------------------------------------- the game side

	private static Run run(String owner, long now)
	{
		return RUNS.computeIfAbsent(key(owner), k -> new Run(owner, now, _min, _max, ThreadLocalRandom.current()));
	}

	private static void tickOwner(Player owner, Run run, List<Member> group, long now)
	{
		run.expire(now);
		if (run.ready(now))
		{
			final List<Member> current = new ArrayList<>(group);
			current.addAll(bystanders(owner, LEAVE_RANGE));
			final String gone = broken(run.who(), current, LEAVE_RANGE, AiCompanion.companionsOf(owner.getName()));
			if (gone != null)
			{
				run.drop();
				dbg(owner.getName(), "banter dropped: " + gone + " is in a fight, dead, released or gone");
				return;
			}
			final Line line = run.take(now, ThreadLocalRandom.current());
			if (line != null)
			{
				deliver(owner, run, line, now);
			}
			return;
		}
		if (run.busy())
		{
			return;
		}
		final Ask ask = run.pendingAsk();
		if (ask != null)
		{
			final List<Member> pool = new ArrayList<>(group);
			for (Member m : bystanders(owner, LEAVE_RANGE))
			{
				if (m.name().equalsIgnoreCase(ask.named()))
				{
					pool.add(m);
				}
			}
			final List<Member> who = speakers(pool, null);
			if (who.size() >= LINES_MIN)
			{
				launch(owner, run, who, ask, false, now);
			}
			return;
		}
		if ((_max <= 0) || !run.due(now) || group.stream().anyMatch(m -> (m.role() == Role.COMPANION) && AiCompanion.asking(AiBotManager.getInstance().getBot(m.name()))))
		{
			return; // A companion waits for the owner's "да / нет" (a dangerous power, "позвать старшую?"): no banter of its own accord meanwhile.
		}
		final Random rnd = ThreadLocalRandom.current();
		Member third = null;
		if (thirdDue(run.sinceThird(), rnd))
		{
			final List<Member> near = bystanders(owner, THIRD_RANGE);
			third = near.isEmpty() ? null : near.get(rnd.nextInt(near.size()));
		}
		final List<Member> who = speakers(group, third);
		if (who.size() < LINES_MIN)
		{
			run.reschedule(now, _min, _max, rnd);
			return;
		}
		launch(owner, run, who, null, who.contains(third), now);
	}

	/** Asks the model for the whole exchange; refused (busy, down) - the next tick tries again. */
	private static void launch(Player owner, Run run, List<Member> who, Ask ask, boolean third, long now)
	{
		final AiLlm llm = AiBotManager.getInstance().llm();
		if (llm == null)
		{
			return;
		}
		final Random rnd = ThreadLocalRandom.current();
		final Facts facts = facts(owner, who, rnd);
		final Topic topic = (ask != null) && (ask.topic() != null) ? Topic.ASKED : pickTopic(topics(facts), rnd);
		final Tone tone = (ask != null) ? ask.tone() : (quarrels(who, rnd) ? Tone.QUARREL : Tone.TALK);
		final String topicText = topicText(topic, facts, (ask == null) ? null : ask.topic());
		final List<String> names = new ArrayList<>();
		who.forEach(m -> names.add(m.name()));
		final String ownerName = owner.getName();
		final int gen = run.begin(now, ask != null);
		final boolean asked = llm.requestDecision(who.get(0).name(), WHAT, system(ownerName, who), user(topicText, tone), schema(names), 0.9, 600, json ->
		{
			final List<Line> lines = parse(json, names);
			final boolean taken = run.answer(gen, _clock.getAsLong(), lines);
			dbg(ownerName, "banter answer: " + (taken ? lines.size() + " lines" : "dropped (" + (lines.size() < LINES_MIN ? "fewer than " + LINES_MIN + " good lines" : "the owner spoke or it is stale") + ")"));
		});
		if (!asked)
		{
			run.abandon(gen);
			return;
		}
		run.sent(now, who, topic.word, third, nextAt(now, _min, _max, rnd));
		dbg(ownerName, "banter asked: " + names + ", " + topic + ", " + tone);
	}

	private static void deliver(Player owner, Run run, Line line, long now)
	{
		Member m = null;
		for (Member w : run.who())
		{
			if (w.name().equalsIgnoreCase(line.who()))
			{
				m = w;
			}
		}
		if (m == null)
		{
			return;
		}
		if (m.role() == Role.PUPPET)
		{
			AiPuppet.say(owner.getName(), m.name(), line.say());
			return;
		}
		final AiBot bot = AiBotManager.getInstance().getBot(m.name());
		final Player p = (bot == null) ? null : bot.getPlayer();
		if (p == null)
		{
			return;
		}
		AiSocial.sayModel(p, ChatType.GENERAL, line.say());
		if ((m.role() == Role.BOT) && (bot.getPersona() != null))
		{
			final boolean due;
			synchronized (MEMORY)
			{
				due = memoryDue(MEMORY, m.name(), now);
			}
			if (due)
			{
				bot.getPersona().remember(memoryLine(bot.getPersona().g("Болтал", "Болтала"), owner.getName(), run.who(), m.name(), run.topic()), owner.getName());
			}
		}
	}

	/** The companions on service in the game and the animated ones of the owner. */
	private static List<Member> group(Player owner)
	{
		final List<Member> out = new ArrayList<>();
		for (String name : AiCompanion.companionsOf(owner.getName()))
		{
			final AiBot bot = AiBotManager.getInstance().getBot(name);
			final Member m = (bot == null) ? null : botMember(bot, owner, Role.COMPANION);
			if (m != null)
			{
				out.add(m);
			}
		}
		for (AiPuppet.Card c : AiPuppet.cards(owner.getName()))
		{
			final AiTemper.Temper t = temperNamed(c.temper());
			final String about = switch (c.kind())
			{
				case "mob" -> "оживлённый монстр на службе у " + owner.getName();
				case "raid" -> "оживлённый владыка (рейд-босс) на службе у " + owner.getName();
				case "epic" -> "воплощение древнего владыки на службе у " + owner.getName();
				default -> "оживлённый житель мира на службе у " + owner.getName();
			};
			out.add(new Member(c.name(), Role.PUPPET, about, (t == null) ? "Нрав: свой, обычный для таких, как он." : oneLine(AiTemper.block(t)), (t != null) && t.swear(), (t == null) ? -1 : t.quarrel(), true, false, false, 0, 0, 0, 0));
		}
		return out;
	}

	/** The ordinary bots in the game within {@code range} of the owner (not on service), as possible speakers. */
	private static List<Member> bystanders(Player owner, int range)
	{
		final List<Member> out = new ArrayList<>();
		for (AiBot bot : AiBotManager.getInstance().getBots())
		{
			final Player p = bot.getPlayer();
			if ((p == null) || !bot.isSpawned() || AiCompanion.serving(bot) || (p.calculateDistance3D(owner) > range))
			{
				continue;
			}
			final Member m = botMember(bot, owner, Role.BOT);
			if (m != null)
			{
				out.add(m);
			}
		}
		return out;
	}

	private static Member botMember(AiBot bot, Player owner, Role role)
	{
		final Player p = bot.getPlayer();
		final AiPersona persona = bot.getPersona();
		if ((p == null) || !bot.isSpawned() || (persona == null))
		{
			return null;
		}
		final AiTemper.Temper t = (role == Role.COMPANION) ? AiTemper.of(bot.getName(), owner.getName()) : null;
		final String who = persona.raceWord() + ", " + p.getPlayerClass() + " " + p.getLevel() + " уровня";
		final String about = (role == Role.COMPANION) ? persona.g("спутник", "спутница") + " " + owner.getName() + ", " + who : "прохожий, не на службе, " + who;
		final String traits = "Характер: " + persona.traitsText() + ".";
		final String card = (t == null) ? traits + " Мат: " + persona.swearingText() + "." : oneLine(AiTemper.block(t)) + " Под нравом — своя личность. " + traits;
		final boolean swear = (t != null) ? t.swear() : (persona.traits().swearing() > 0);
		return new Member(bot.getName(), role, about, card, swear, (t == null) ? -1 : t.quarrel(), !p.isDead(), p.isInCombat(), true, p.getX(), p.getY(), p.getZ(), p.calculateDistance3D(owner));
	}

	/** The temper of an animated one by the name on its card (the epic incarnation's included), or {@code null}. */
	private static AiTemper.Temper temperNamed(String name)
	{
		if ((name == null) || name.isEmpty())
		{
			return null;
		}
		final AiTemper.Temper epic = AiTemper.epic();
		if ((epic != null) && name.equals(epic.name()))
		{
			return epic;
		}
		for (AiTemper.Temper t : AiTemper.all())
		{
			if (name.equals(t.name()))
			{
				return t;
			}
		}
		return null;
	}

	private static Facts facts(Player owner, List<Member> who, Random rnd)
	{
		String fight = null;
		String activity = "";
		for (Member m : who)
		{
			final AiBot bot = (m.role() == Role.PUPPET) ? null : AiBotManager.getInstance().getBot(m.name());
			if ((bot == null) || (m.role() != Role.COMPANION))
			{
				continue;
			}
			final String kills = bot.getMemory().killsText();
			if ((fight == null) && !"никого".equals(kills))
			{
				fight = m.name() + " за последний час одолел(а): " + kills;
			}
			if (activity.isEmpty())
			{
				activity = bot.getGoals().activityForPrompt();
			}
		}
		final String ownerText = owner.getName() + ", " + owner.getPlayerClass() + " " + owner.getLevel() + " уровня" + (activity.isEmpty() ? "" : "; по его слову спутники сейчас: " + activity);
		return new Facts(AiRoutes.areaName(owner.getX(), owner.getY()), fight, ownerText, AiWitness.lastMiracle(owner.getName(), MIRACLE_FRESH_MS), loreFact(AiChronicle.lore(), rnd));
	}

	/** "Не с кем.": a companion in the game whispers it, else an animated one says it; nobody - the line is not handled. */
	private static boolean refuse(Player owner, List<Member> group)
	{
		for (Member m : group)
		{
			if (m.role() == Role.COMPANION)
			{
				final AiBot bot = AiBotManager.getInstance().getBot(m.name());
				if ((bot != null) && (bot.getPlayer() != null))
				{
					AiSocial.whisper(bot.getPlayer(), owner, SAY_NOBODY);
					return true;
				}
			}
		}
		for (Member m : group)
		{
			if ((m.role() == Role.PUPPET) && AiPuppet.say(owner.getName(), m.name(), SAY_NOBODY))
			{
				return true;
			}
		}
		return false;
	}

	private static void dbg(String owner, String text)
	{
		if (AiDebugLog.on(owner))
		{
			AiDebugLog.log(owner, CATEGORY, "BANTER " + text);
		}
	}

}
