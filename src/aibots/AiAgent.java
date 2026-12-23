/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0095 (owner 21.12: "an agent that helps to solve every problem ... it must really play, not choose a script"): the cloud agent - it is given
 * a work and characters, writes open commands for them, sees the outcomes and goes on until the work is done. No core calls (getters only): the
 * hands are AiAgentRun, the money goes through AiCloud.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * A mission: what is to be done ({@link Work}), the characters ({@link AiAgentRun}, one line of commands each, all at once), the conversation with
 * the model and its own notebook. Three kinds of works: a request of a player (here), a quest nobody passes (AiAgentQuests), a raid
 * (AiAgentRaid). The facade of the family: outside of it only {@code AiAgent.*} and {@code AiAgentGuides.*} are called.
 */
final class AiAgent
{
	private static final Logger LOGGER = Logger.getLogger(AiAgent.class.getName());
	private static final int PUMP_MS = 500;
	/** The conversation is begun anew from the notebook when it has grown so long, characters. */
	private static final int TALK_MAX = 90_000;
	private static final int OUTCOME_MAX = 9500;
	private static final int REQUEST_STEPS = 40;
	private static final long REQUEST_MS = 40 * 60_000L;
	/** A request goes to the strong model after so many failures or questions. */
	private static final int STRONG_FAILS = 2;
	private static final int STRONG_STEPS = 8;
	private static final int ROWS_MAX = 40;

	/** What the mission is about. All calls under the lock of the mission. */
	interface Work
	{
		String title();

		/** The task and everything known about it: the first message. */
		String head();

		/** What changes from question to question, "" - nothing. */
		String status();

		/** A command of this work alone; {@code null} - an ordinary one. */
		String command(String who, String cmd);

		/** May this bot be taken. */
		boolean may(AiBot bot);

		/** Is the lead character itself led by commands (a raid's commander holds nobody). */
		default boolean takesLead()
		{
			return true;
		}

		AiAgentRun.Right right(AiBot bot);

		/** The quest of the work, 0 - none. */
		int quest();

		/** 0 - the next question when all the commands are over; else a question every so many ms while they go on. */
		long everyMs();

		int maxSteps();

		boolean strong(int steps, int failed);

		/** The work has lost its meaning: why, {@code null} - it goes on. */
		String gone();

		void over(boolean ok, String report, String lesson, String why);
	}

	private static final class Mission
	{
		final String lead;
		final Work work;
		final String asker;
		final String said;
		final Consumer<String> mouth;
		final long since = System.currentTimeMillis();
		final Map<String, AiAgentRun> runs = new LinkedHashMap<>();
		final List<String[]> talk = new ArrayList<>();
		final List<String> news = new ArrayList<>();
		String notes = "";
		int steps;
		int commands;
		int silent;
		long askedAt;
		boolean asking;
		boolean refusedEnd;
		volatile boolean over;
		long toldAt; // ADR-0096: the last word on the way.

		Mission(String lead, Work work, String asker, String said, Consumer<String> mouth)
		{
			this.lead = lead;
			this.work = work;
			this.asker = asker;
			this.said = said;
			this.mouth = mouth;
		}

		int failed()
		{
			return runs.values().stream().mapToInt(AiAgentRun::failures).sum();
		}
	}

	/** ADR-0096: a word on the way of a request not oftener than this (ms). */
	private static final long WAY_EVERY_MS = 60_000L;
	private static final Map<String, Mission> MISSIONS = new ConcurrentHashMap<>();
	/** Every character held by a mission: name -> its line of commands. */
	private static final Map<String, AiAgentRun> RUNS = new ConcurrentHashMap<>();
	private static final ArrayDeque<String> ROWS = new ArrayDeque<>();
	private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(4, 4, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(8), r ->
	{
		final Thread t = new Thread(r, "AiAgent");
		t.setDaemon(true);
		return t;
	});
	static
	{
		WORKERS.allowCoreThreadTimeOut(true);
	}

	/** The commands: what the model may write. Everything else the game has is reached through the last lines. */
	static final String COMMANDS = "КОМАНДЫ. Одна команда - одна строка: глагол, пробел, аргументы через «|». Делаются по очереди, после неудачи остаток очереди отменяется.\n" //
		+ "Смотреть (мгновенно): look - что вокруг; self; bag <часть названия>; skills; quest <номер> - шаг и переменные квеста у персонажа; dialog - открытое окно NPC; npc <имя или номер> - номер, уровень, места в мире; item <название или номер> - откуда берётся; kb <вопрос>; web <запрос> - поиск в интернете; route <куда>; how <что сделать> - как это делают в игре, какие есть действия бота.\n" //
		+ "Исходники (только чтение): files <папка>; read <файл> | <с какой строки>; find <текст> | <папка или файл>. Корни: scripts (квесты: scripts/quests, поведение мобов: scripts/ai), stats, html, spawns, multisell, buylists, teleporters, zones, kb (база знаний), java (ядро сервера), bots (код ботов). Условия квеста, способности босса, формулы - всё там: не гадай, прочти.\n" //
		+ "Идти: go <x,y,z или имя NPC, моба, игрока, города> - пешком и телепортами гейткиперов на любое расстояние; верхом на виверне - по воздуху; way <откуда> | <куда> - есть ли дорога; wayback <название места> - последний пеший путь развернуть и записать всем ботам дорогой к месту, где он начался.\n" //
		+ "Говорить с NPC: talk <NPC> - сам дойдёт и откроет окно; press <кнопка>.\n" //
		+ "Вещи: wear, takeoff, use <предмет или номер>; pickup.\n" //
		+ "Бой: attack <имя моба> - до победы; hunt <номера или имена мобов через запятую> | <сколько> - сам найдёт и убьёт; skill <умение> | <на кого>.\n" //
		+ "Речь: say <текст> (рядом), party <текст>, shout <текст>, whisper <ник> | <текст>. wait <секунд>.\n" //
		+ "Движения: walk <forward|back|left|right|...> <шагов>, stand <сторона> <около кого> <шагов>, near / away / circle / turn / target <имя>, run, slow.\n" //
		+ "Любое действие бота: <действие> <предмет> | <количество> | <цель>. Среди них follow, assist, sit, stay, buy, restock, withdraw, deposit, go_town, teleport, invite_party, give_item, emote; полный список и примеры - how.\n";
	private static final String GM = "Команды ГМа: gm <команда> | <над кем> - любая команда ГМа (без //), например gm ride_wyvern | Ник, gm heal, gm effect ...; какие бывают - find admin_ | scripts/handlers. Над кем пусто - над собой, @ - над тем, кто попросил. jump <место> - перенестись.\n";
	private static final String TASK = "Ты - агент внутри живого сервера: управляешь персонажами Lineage 2 Interlude, как игрок за клавиатурой, и решаешь задачу до конца. Ты знаешь игру, её механику и ядро L2J Mobius, можешь читать исходники и базу знаний и давать команды сразу нескольким персонажам.\n" //
		+ "Как работать. Сначала пойми причину, потом действуй. Проверяй догадки исходниками и опытом, а не верой. Не вышло - прочти итог, найди причину, попробуй иначе; одно и то же третий раз не повторяй. Итоги команд - правда игры: если их нет, дело не сделано. Просьба, для которой нет готовой команды, собирается из нескольких простых. Давай за раз столько команд, сколько нужно: персонажи работают одновременно.\n" //
		+ "Ответ: think - мысль коротко; cmds - команды: who - имя персонажа (пусто - главный, all - все твои, можно несколько имён через запятую), cmd - строка команды; notes - твоя записная книжка целиком (заменяет прежнюю): что выяснил, что пробовал, план - разговор длинный, и начало его забудется; say - что сказать вслух тому, кто попросил, обычно пусто; state - go (дальше), done (сделано, есть подтверждение в итогах) или failed (честно: не вышло и почему); report - при done или failed: что сделано и как, коротко и по делу; lesson - чему стоит научиться на будущее, одной фразой, или пусто.\n";
	static final String SCHEMA = "{\"type\":\"object\",\"properties\":{\"think\":{\"type\":\"string\",\"maxLength\":700},\"cmds\":{\"type\":\"array\",\"maxItems\":14,\"items\":{\"type\":\"object\",\"properties\":{\"who\":{\"type\":\"string\",\"maxLength\":160},\"cmd\":{\"type\":\"string\",\"maxLength\":600}},\"required\":[\"who\",\"cmd\"]}}," //
		+ "\"notes\":{\"type\":\"string\",\"maxLength\":3000},\"say\":{\"type\":\"string\",\"maxLength\":300},\"state\":{\"type\":\"string\",\"enum\":[\"go\",\"done\",\"failed\"]},\"report\":{\"type\":\"string\",\"maxLength\":3000},\"lesson\":{\"type\":\"string\",\"maxLength\":220}},\"required\":[\"think\",\"cmds\",\"notes\",\"say\",\"state\",\"report\",\"lesson\"]}";

	private AiAgent()
	{
	}

	// ---------------------------------------------------------------- the facade

	/** Server start. */
	static void wake()
	{
		AiAgentQuests.init();
	}

	/** The bot's own tick: {@code true} - the agent holds the character. */
	static boolean tick(AiBot bot, Player me)
	{
		final AiAgentRun run = RUNS.get(bot.getName().toLowerCase(Locale.ROOT));
		return (run != null) && run.holds() && !me.isDead();
	}

	/** The bot is in a mission (as its lead or one of the taken). */
	static boolean busy(String bot)
	{
		return RUNS.containsKey(bot.toLowerCase(Locale.ROOT)) || MISSIONS.containsKey(bot.toLowerCase(Locale.ROOT));
	}

	/** Why the agent does not begin a work of its own now (Russian), {@code null} - it may. */
	static String block()
	{
		return !AiCloud.agentOn() ? "агент выключен (CloudAgent = false)" : AiCloud.tutorHourLimit() <= 0 ? "наставник выключен (CloudTutorUsdPerHour = 0)" : AiCloud.agentBlock();
	}

	/** A request of a player to a bot with the cloud model (AiHands.start). */
	static boolean request(AiBot bot, String asker, String goal, String said, String first, Consumer<String> mouth)
	{
		final Mission m = new Mission(bot.getName(), new Request(bot, asker, goal, said, first), asker, said, mouth);
		return begin(m, bot);
	}

	/** A work of the agent itself. */
	static boolean work(AiBot lead, Work work)
	{
		return (block() == null) && AiModels.tutored(lead.getName()) && !busy(lead.getName()) && begin(new Mission(lead.getName(), work, "", "", line -> dbg(lead.getName(), "says: " + line)), lead);
	}

	/** Another line of the same player: a remark to his request. */
	static boolean hears(AiBot bot, String speaker, String text)
	{
		final Mission m = MISSIONS.get(bot.getName().toLowerCase(Locale.ROOT));
		if ((m == null) || m.asker.isEmpty() || !m.asker.equalsIgnoreCase(speaker))
		{
			return false;
		}
		synchronized (m)
		{
			if (m.over)
			{
				return false;
			}
			m.news.add("игрок сказал ещё: «" + AiChronicle.cut(text, 300) + "»");
			if (AiDirector.heard(bot.getName(), speaker, text))
			{
				m.news.add("хозяин сказал «да» на сцену: опасные команды этой сцены теперь идут без вопросов - повтори отложенное и ставь сцену до конца");
			}
			m.refusedEnd = true;
		}
		return true;
	}

	/** An order came or the bot is wanted elsewhere: the mission it leads is over, a taken bot is let go. */
	static void stop(String bot, String why)
	{
		final String key = bot.toLowerCase(Locale.ROOT);
		final Mission m = MISSIONS.get(key);
		if (m != null)
		{
			end(m, false, "", "", why, true);
			return;
		}
		final AiAgentRun run = RUNS.remove(key);
		if (run != null)
		{
			run.leave();
		}
	}

	static void journal(String text)
	{
		synchronized (ROWS)
		{
			ROWS.addFirst(new java.text.SimpleDateFormat("HH:mm").format(new java.util.Date()) + " " + AiChronicle.cut(text, 400));
			while (ROWS.size() > ROWS_MAX)
			{
				ROWS.pollLast();
			}
		}
		LOGGER.info("AiAgent: " + text);
	}

	/** The settings page. */
	static Map<String, Object> state()
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		final String why = block();
		m.put("on", why == null);
		m.put("reason", why);
		m.put("steps", AiCloud.agentSteps());
		final List<String> now = new ArrayList<>();
		MISSIONS.values().forEach(x -> now.add(x.work.title() + " - вопросов " + x.steps + ", " + ((System.currentTimeMillis() - x.since) / 60_000) + " мин, персонажи: " + String.join(", ", x.runs.values().stream().map(r -> r.bot.getName() + (r.doing().isEmpty() ? "" : " (" + AiChronicle.cut(r.doing(), 60) + ")")).toList())));
		m.put("now", now);
		m.put("guides", AiAgentGuides.rows());
		m.put("queue", AiAgentQuests.queue());
		synchronized (ROWS)
		{
			m.put("journal", new ArrayList<>(ROWS));
		}
		return m;
	}

	// ---------------------------------------------------------------- the loop

	private static boolean begin(Mission m, AiBot lead)
	{
		if (WORKERS.getQueue().remainingCapacity() == 0)
		{
			return false;
		}
		AiTutorDrive.leave(m.lead, "agent");
		if (m.work.takesLead())
		{
			take(m, lead);
		}
		MISSIONS.put(m.lead.toLowerCase(Locale.ROOT), m);
		dbg(m.lead, "BEGINS: " + m.work.title());
		ThreadPool.execute(() -> pump(m));
		return true;
	}

	private static AiAgentRun take(Mission m, AiBot bot)
	{
		final String key = bot.getName().toLowerCase(Locale.ROOT);
		final AiAgentRun run = new AiAgentRun(bot, m.asker, m.said, m.work.quest(), m.work.right(bot));
		m.runs.put(key, run);
		RUNS.put(key, run);
		bot.getHunt().setHunting(false);
		if (!m.work.takesLead() && bot.getCombat().isFighting())
		{
			bot.getCombat().abandon("a command of the raid's commander");
		}
		return run;
	}

	private static void pump(Mission m)
	{
		try
		{
			String gone = null;
			synchronized (m)
			{
				if (m.over)
				{
					return;
				}
				gone = m.work.gone();
				if (gone == null)
				{
					boolean idle = true;
					for (AiAgentRun run : new ArrayList<>(m.runs.values()))
					{
						if (RUNS.get(run.bot.getName().toLowerCase(Locale.ROOT)) != run)
						{
							m.runs.remove(run.bot.getName().toLowerCase(Locale.ROOT)); // Let go by somebody's order.
							m.news.add(run.bot.getName() + " больше не под твоим управлением");
							continue;
						}
						run.pump();
						idle &= run.idle();
						if (run.idle() && !m.work.takesLead())
						{
							// One of a raid has done its own command: back to the common fight.
							run.take().forEach(line -> m.news.add(run.bot.getName() + ": " + line));
							run.leave();
							m.runs.remove(run.bot.getName().toLowerCase(Locale.ROOT));
							RUNS.remove(run.bot.getName().toLowerCase(Locale.ROOT), run);
						}
					}
					final long every = m.work.everyMs();
					if (!m.asking && (every > 0 ? (System.currentTimeMillis() - m.askedAt) >= every : idle))
					{
						if (m.steps >= m.work.maxSteps())
						{
							gone = "вопросов истрачено " + m.steps;
						}
						else
						{
							question(m);
						}
					}
				}
			}
			if (gone != null)
			{
				end(m, false, "", "", gone, false);
				return;
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiAgent: the work \"" + m.work.title() + "\" failed", e);
			end(m, false, "", "", "ошибка " + e, false);
			return;
		}
		ThreadPool.schedule(() -> pump(m), PUMP_MS);
	}

	/** Under the lock: the outcomes and the eyes go to the model. */
	private static void question(Mission m)
	{
		final StringBuilder user = new StringBuilder();
		for (AiAgentRun run : m.runs.values())
		{
			run.right(m.work.right(run.bot)); // The powers mode may have been switched off meanwhile.
			for (String line : run.take())
			{
				user.append(m.runs.size() > 1 ? run.bot.getName() + ": " : "").append(line.length() > OUTCOME_MAX ? line.substring(0, OUTCOME_MAX) + "…" : line).append('\n');
			}
		}
		m.news.forEach(line -> user.append(line).append('\n'));
		m.news.clear();
		for (AiAgentRun run : m.runs.values())
		{
			final Player me = run.bot.getPlayer();
			if (me != null)
			{
				user.append(run.bot.getName()).append(": ").append(run.self(me)).append('\n');
			}
		}
		final String status = m.work.status();
		user.append(status.isEmpty() ? "" : status + "\n").append("Осталось вопросов: ").append(m.work.maxSteps() - m.steps).append('.');
		if (m.talk.stream().mapToInt(t -> t[1].length()).sum() > TALK_MAX)
		{
			m.talk.clear();
			user.insert(0, "Разговор был длинным и начат заново. Твоя записная книжка: " + m.notes + "\nПоследние итоги:\n");
		}
		if (m.talk.isEmpty())
		{
			m.talk.add(new String[]
			{
				"system",
				AiTutor.KNOW + "\n\n" + TASK + COMMANDS + (m.work.right(null) == AiAgentRun.Right.HONEST ? "" : GM)
			});
			user.insert(0, m.work.head() + "\n\nСЕЙЧАС:\n");
		}
		m.talk.add(new String[]
		{
			"user",
			m.asker.isEmpty() ? AiTutor.withoutLiveNames(user.toString()) : user.toString()
		});
		final List<String[]> messages = List.copyOf(m.talk);
		final boolean strong = m.work.strong(m.steps, m.failed());
		m.asking = true;
		m.steps++;
		m.askedAt = System.currentTimeMillis();
		try
		{
			WORKERS.execute(() ->
			{
				String answer = null;
				try
				{
					answer = AiCloud.agent(m.lead, "агент: " + AiChronicle.cut(m.work.title(), 60), messages, SCHEMA, 1600, strong, !m.asker.isEmpty());
				}
				catch (RuntimeException e)
				{
					LOGGER.log(Level.WARNING, "AiAgent: no answer for \"" + m.work.title() + "\"", e);
				}
				try
				{
					answered(m, answer);
				}
				catch (RuntimeException e)
				{
					LOGGER.log(Level.WARNING, "AiAgent: the answer for \"" + m.work.title() + "\" was not used", e);
					end(m, false, "", "", "ошибка " + e, false);
				}
			});
		}
		catch (RejectedExecutionException e)
		{
			m.asking = false; // Asked again by the next pump.
			m.steps--;
			m.talk.remove(m.talk.size() - 1);
		}
	}

	private static void answered(Mission m, String answer)
	{
		boolean ok = false;
		String over = null;
		String report = "";
		String lesson = "";
		String say = "";
		synchronized (m)
		{
			m.asking = false;
			if (m.over)
			{
				return;
			}
			if (answer == null)
			{
				final String why = m.asker.isEmpty() ? block() : AiCloud.block();
				if ((why != null) || (++m.silent >= 3))
				{
					over = "нет ответа облака" + (why == null ? "" : ": " + why);
				}
				else
				{
					m.askedAt = System.currentTimeMillis();
					m.talk.remove(m.talk.size() - 1);
					m.news.add("(прошлый ответ не дошёл)");
				}
			}
			else
			{
				m.silent = 0;
				m.talk.add(new String[]
				{
					"assistant",
					answer
				});
				final Object json = AiData.parseJson(answer);
				dbg(m.lead, "answer " + m.steps + ": " + AiChronicle.cut(answer, 1500));
				final String notes = AiData.getString(json, "notes", "");
				m.notes = notes.isBlank() ? m.notes : notes;
				say = AiData.getString(json, "say", "");
				final String state = AiData.getString(json, "state", "go");
				if (state.equals("done") && (m.commands == 0) && !m.refusedEnd)
				{
					m.refusedEnd = true;
					m.news.add("done не принят: в игре ещё ничего не сделано");
				}
				else if (!state.equals("go"))
				{
					ok = state.equals("done");
					over = ok ? "сделано" : "не вышло";
					report = AiData.getString(json, "report", "");
					report = !m.asker.isEmpty() && !say.isBlank() ? say : report; // To a player - in the character's own words.
					lesson = AiData.getString(json, "lesson", "");
				}
				else
				{
					orders(m, AiData.getList(json, "cmds"));
				}
			}
		}
		if (!say.isBlank() && (over == null) && (m.asker.isEmpty() || ((System.currentTimeMillis() - m.toldAt) > WAY_EVERY_MS)))
		{
			m.toldAt = System.currentTimeMillis();
			if (m.asker.isEmpty())
			{
				m.mouth.accept(say);
			}
			else
			{
				AiHands.onTheWay(m.mouth, say, () -> m.over); // ADR-0096: a quick deed is told once, by its end.
			}
		}
		if (over != null)
		{
			end(m, ok, report, lesson, over, false);
		}
	}

	/** Under the lock: the commands go to the characters, several of one character in their order. */
	private static void orders(Mission m, List<?> cmds)
	{
		final Map<AiAgentRun, List<String>> to = new LinkedHashMap<>();
		for (Object c : cmds)
		{
			final String cmd = AiData.getString(c, "cmd", "").replaceAll("[\\r\\n]+", " ").trim();
			final String who = AiData.getString(c, "who", "").trim();
			if (cmd.isEmpty())
			{
				continue;
			}
			m.commands++;
			final String own = m.work.command(who, cmd);
			if (own != null)
			{
				m.news.add(cmd + " -> " + own);
				continue;
			}
			final List<AiAgentRun> runs = new ArrayList<>();
			if (who.isEmpty())
			{
				runs.add(m.runs.get(m.lead.toLowerCase(Locale.ROOT)));
			}
			else if (who.equalsIgnoreCase("all"))
			{
				runs.addAll(m.runs.values());
			}
			else
			{
				for (String name : who.split(","))
				{
					final AiAgentRun run = run(m, name.trim());
					if (run != null)
					{
						runs.add(run);
					}
				}
			}
			runs.stream().filter(java.util.Objects::nonNull).forEach(run -> to.computeIfAbsent(run, k -> new ArrayList<>()).add(cmd));
		}
		to.forEach(AiAgentRun::order);
		if (cmds.isEmpty() && (m.work.everyMs() == 0))
		{
			m.news.add("команд не было: дай команды или закончи (done / failed)");
		}
	}

	/** The line of a named bot: taken already or taken now. */
	private static AiAgentRun run(Mission m, String name)
	{
		final AiAgentRun have = m.runs.get(name.toLowerCase(Locale.ROOT));
		if (have != null)
		{
			return have;
		}
		final AiBot bot = AiBotManager.getInstance().getBot(name);
		if ((bot == null) || (bot.getPlayer() == null) || !m.work.may(bot) || busy(name))
		{
			m.news.add(name + " -> не вышло: " + (bot == null ? "такого бота нет в игре" : busy(name) ? "он занят другой задачей агента" : "этого бота брать нельзя"));
			return null;
		}
		return take(m, bot);
	}

	private static void end(Mission m, boolean ok, String report, String lesson, String why, boolean silent)
	{
		synchronized (m)
		{
			if (m.over)
			{
				return;
			}
			m.over = true;
		}
		MISSIONS.remove(m.lead.toLowerCase(Locale.ROOT), m);
		m.runs.forEach((key, run) ->
		{
			run.leave();
			RUNS.remove(key, run);
		});
		dbg(m.lead, "ENDS (" + why + "): " + (ok ? "done" : "NOT done") + ", questions " + m.steps + ", " + ((System.currentTimeMillis() - m.since) / 1000) + " s. " + AiChronicle.cut(report, 600));
		if (m.work instanceof Request r)
		{
			r.mouth = silent ? null : m.mouth;
			r.quiet = m.runs.get(m.lead.toLowerCase(Locale.ROOT)) != null && m.runs.get(m.lead.toLowerCase(Locale.ROOT)).inMode();
		}
		try
		{
			m.work.over(ok, report, lesson, why);
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiAgent: the end of \"" + m.work.title() + "\"", e);
		}
	}

	static void dbg(String bot, String message)
	{
		if (AiDebugLog.on(bot))
		{
			AiDebugLog.log(bot, "AGENT", message);
		}
	}

	// ---------------------------------------------------------------- a request of a player

	/** "Give me a wyvern, take one yourself and fly after me": whatever a player has asked a bot with the cloud model for. */
	private static final class Request implements Work
	{
		private final AiBot _bot;
		private final String _asker;
		private final String _goal;
		private final String _said;
		private final String _first;
		private final long _since = System.currentTimeMillis();
		private final AiGoals.Mode _mode;
		private final String _modePlayer;
		private final boolean _strong;
		/** ADR-0097: asked by the owner in the powers mode - the director: the strong model from the first question, a scene with its one "yes". */
		private final boolean _director;
		Consumer<String> mouth;
		/** The last command put the bot into a mode the player wanted: it stays in it. */
		boolean quiet;

		Request(AiBot bot, String asker, String goal, String said, String first)
		{
			_bot = bot;
			_asker = asker;
			_goal = AiChronicle.cut(goal, 600);
			_said = said;
			_first = first;
			_mode = bot.getGoals().getMode();
			_modePlayer = bot.getGoals().getModePlayer();
			_strong = AiCloud.isStrong(bot.getName());
			AiCloud.setStrong(bot.getName(), false);
			_director = AiCompanion.powersFor(bot, asker, said);
			if (_director)
			{
				AiDirector.begin(bot.getName(), asker);
			}
			else
			{
				AiDirector.end(bot.getName());
			}
		}

		@Override
		public String title()
		{
			return "просьба к " + _bot.getName() + ": " + AiChronicle.cut(_goal, 80);
		}

		@Override
		public String head()
		{
			final Player asker = _bot.findPlayer(_asker);
			final StringBuilder sb = new StringBuilder("ЗАДАЧА: просьба живого игрока ").append(_asker).append(" (в командах его можно звать @) к персонажу ").append(_bot.getName()).append(": «").append(_goal).append("»\n");
			sb.append(AiHandsBody.eyes(_bot, asker, _goal));
			sb.append("Говорит (say) главный персонаж: живой речью, по-русски, коротко, без слов «ИИ» и «бот». По дороге say почти всегда пустая; в конце - одна живая реплика, а не доклад: не пересказывай просьбу и то, что игрок видит сам, скажи только то, чего он не знает, или пошути. ").append(AiLlm.brief(_bot, _asker, 1200)).append('\n');
			if (right(_bot) == AiAgentRun.Right.OWNER)
			{
				sb.append("Хозяин включил режим сил: можно команды ГМа и силы (power <глагол> | что | сколько | кому). ").append(AiPowers.promptBlock(_goal)).append('\n').append(AiDirector.HEAD);
			}
			else
			{
				sb.append("Режима сил нет: только то, что может обычный игрок. Просят невозможное - честно скажи и предложи, что можешь.\n");
			}
			if (!_bot.getPersona().lessons().isEmpty())
			{
				sb.append("Чему учили: ").append(String.join("; ", _bot.getPersona().lessons())).append('\n');
			}
			return sb.append(_first == null ? "" : "Уже пробовал: " + _first + "\n").append("Можно брать под управление и других ботов: своей пати").append(right(_bot) == AiAgentRun.Right.OWNER ? " и любых, кого назовёшь по имени" : "").append(" - просто дай им команду.").toString();
		}

		@Override
		public String status()
		{
			return "";
		}

		@Override
		public String command(String who, String cmd)
		{
			return null;
		}

		@Override
		public boolean may(AiBot bot)
		{
			final Player me = _bot.getPlayer();
			if (AiCompanion.serving(bot) && !_asker.equalsIgnoreCase(AiCompanion.owner(bot)))
			{
				return false; // Somebody else's companion.
			}
			return !AiCraftLab.isLab(bot.getName()) && !AiQuestLab.is(bot.getName()) && (((me != null) && me.isInParty() && (bot.getPlayer().getParty() == me.getParty())) || (right(_bot) == AiAgentRun.Right.OWNER));
		}

		@Override
		public AiAgentRun.Right right(AiBot bot)
		{
			// The right is the lead's: asked by the owner's own line in the powers mode (checked again at every question).
			return AiCompanion.powersFor(_bot, _asker, _said) && ((bot == null) || (bot == _bot)) ? AiAgentRun.Right.OWNER : AiAgentRun.Right.HONEST;
		}

		@Override
		public int quest()
		{
			return 0;
		}

		@Override
		public long everyMs()
		{
			return 0;
		}

		@Override
		public int maxSteps()
		{
			return Math.min(REQUEST_STEPS, AiCloud.agentSteps());
		}

		@Override
		public boolean strong(int steps, int failed)
		{
			return _strong || _director || (failed >= STRONG_FAILS) || (steps >= STRONG_STEPS);
		}

		@Override
		public String gone()
		{
			final Player me = _bot.getPlayer();
			return (me == null) || !_bot.isSpawned() ? "нет в игре" : me.isDead() ? "погиб" : (System.currentTimeMillis() - _since) > REQUEST_MS ? "слишком долго" : null;
		}

		@Override
		public void over(boolean ok, String report, String lesson, String why)
		{
			if (_director)
			{
				AiDirector.end(_bot.getName());
			}
			if (_bot.getPlayer() == null)
			{
				return;
			}
			if (ok && !lesson.isBlank())
			{
				_bot.getPersona().addLesson(_asker, lesson);
			}
			if (!ok)
			{
				AiHands.wish(_bot.getName(), _goal, why, report);
			}
			if (mouth == null)
			{
				return; // Another order has come: silently.
			}
			mouth.accept(!report.isBlank() ? AiChronicle.cut(report, 300) : ok ? "Готово." : _bot.getPersona().g("Не смог", "Не смогла") + " это сделать - не вышло.");
			final AiGoals.Action back = AiHands.after(ok, quiet, _mode);
			if (back != null)
			{
				ThreadPool.execute(() -> _bot.getGoals().command(List.of(new AiGoals.Step(back, _modePlayer == null ? _asker : _modePlayer))));
			}
		}
	}
}
