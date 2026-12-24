/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0091 (owner quiz 21.12: "a cloud model by an API key that takes the problems apart in real time, makes point changes of the behaviour
 * and teaches the bots; from a closed list by itself, and takes a bot under control when that helps; few tokens, with limits"): the cloud
 * tutor. No core calls: getters of Player, the bots' own methods, the cloud through AiCloud.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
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
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * Every case is one bot's own: its facts, what was tried on it already, the pages of the knowledge base it needs - one short request.
 * <ul>
 * <li><b>Cases</b>: a lost raid (AiRaidReview asks), a bot that keeps dying (AiCoach), a stuck quest (AiQuest), a failed dungeon outing
 * (AiSignsDungeon), one step of a bot under control (AiTutorDrive).</li>
 * <li><b>What it may do</b> - {@link Fix}, a closed list of the bots' own temporary measures; a measure that was used for the same trouble
 * within {@value #AGAIN_MS} ms did not help: it is told so and the same one is not taken again. No items, no adena, no levels.</li>
 * <li><b>Money</b>: its own limits, an hour and a day (life.ini CloudTutorUsdPerHour / CloudTutorUsdPerDay; the first at 0 - the tutor is
 * off), its own number of cases an hour a topic; the general limits of the cloud do not count it and it does not touch them.</li>
 * <li><b>Names</b> of live players never go to the cloud: "Игрок" instead.</li>
 * </ul>
 * Everything it said and did - {@code log/aibots/tutor.log} and the settings page.
 */
final class AiTutor
{
	private static final Logger LOGGER = Logger.getLogger(AiTutor.class.getName());
	static final Path JOURNAL = Path.of("log", "aibots", "tutor.log");
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
	/** The same bot's next case of the same topic not sooner than this (ms). */
	static final long BOT_GAP_MS = 30 * 60_000L;
	/** The same trouble again this soon after a measure - the measure did not help (ms). */
	static final long AGAIN_MS = 90 * 60_000L;
	/**
	 * Owner quiz 21.12 (first run: 54 requests in 2 minutes, 0.137 dollars, 48 of them "no weapon, no shots, alone"): one case of the general
	 * analysis in this time (ms); the obvious is the code's until it has met it {@value #OBVIOUS_TIMES} times on this bot within
	 * {@value #OBVIOUS_MS} ms; an answer about a place, a quest step or a dungeon serves every bot for {@value #ANSWER_MS} ms.
	 */
	static final long CASE_GAP_MS = 3 * 60_000L;
	static final int OBVIOUS_TIMES = 2;
	static final long OBVIOUS_MS = 3 * 3_600_000L;
	static final long ANSWER_MS = 3 * 3_600_000L;
	private static final int JOURNAL_ROWS = 30;
	private static final int QUEUE = 16;

	/** What it is asked about: the strong model or the quick one, at most so many requests an hour. */
	enum Topic
	{
		RAID("разбор рейда", true, 4),
		DEATH("смерти", false, 12),
		QUEST("застрявший квест", false, 8),
		DUNGEON("неудача в подземелье", false, 4),
		DRIVE("ведёт бота", true, 20),
		/** ADR-0092: the usual step of the full control (the quick model; every tenth step is a DRIVE - the strong one looks at the whole). */
		FULL("полное управление", false, 90),
		/** ADR-0092: a decision of a bot with the cloud model (its strategy, its outfit, a stuck quest). */
		DECISION("решение", false, 40);

		final String words;
		final boolean strong;
		final int perHour;

		Topic(String words, boolean strong, int perHour)
		{
			this.words = words;
			this.strong = strong;
			this.perHour = perHour;
		}
	}

	/** The closed list of measures; every one is a method the bots use themselves and ends by itself. */
	enum Fix
	{
		PULL_ONE("берёт мобов по одному"),
		WEAKER_MOBS("берёт мобов не выше своего уровня"),
		SAFER_ZONE("уходит в зону послабее"),
		BUY_SUPPLIES("едет за банками и зарядами"),
		FARM_GEAR("зарабатывает на шмот и одевается"),
		ASK_PARTY("ищет пати"),
		PAUSE_QUEST("откладывает квест"),
		DROP_QUEST("бросает квест"),
		REST_FROM_DUNGEONS("не ходит в подземелья"),
		TAKE_CONTROL("берёт под управление"),
		NOTHING("ничего не меняет");

		final String words;

		Fix(String words)
		{
			this.words = words;
		}
	}

	private record Answer(Object json, long at)
	{
	}

	/** A measure used on a bot. */
	private record Used(Topic topic, Fix fix, long at)
	{
	}

	private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(2, 2, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(QUEUE), r ->
	{
		final Thread t = new Thread(r, "AiTutor");
		t.setDaemon(true);
		return t;
	});
	static
	{
		WORKERS.allowCoreThreadTimeOut(true);
	}

	private static final Map<Topic, ArrayDeque<Long>> ASKED = new ConcurrentHashMap<>();
	private static final Map<String, Long> LAST = new ConcurrentHashMap<>();
	private static final Map<String, ArrayDeque<Used>> USED = new ConcurrentHashMap<>();
	/** What it told others about the same quest step / dungeon: "topic:key" -> the last lines (memory only). */
	private static final Map<String, ArrayDeque<String>> TOLD = new ConcurrentHashMap<>();
	/** The bots that do not go to the dungeons, until when (memory only). */
	private static final Map<String, Long> RESTS = new ConcurrentHashMap<>();
	/** "topic:key" -> the cloud's answer about it, for the next bots. */
	private static final Map<String, Answer> ANSWERS = new ConcurrentHashMap<>();
	/** The failures with an obvious cause the code has treated: bot -> when. */
	private static final Map<String, ArrayDeque<Long>> OBVIOUS = new ConcurrentHashMap<>();
	private static long _lastCase;
	private static final ArrayDeque<String> ROWS = new ArrayDeque<>();

	/** The rules of the world every request starts with (the same text every time: the cloud caches it). */
	static final String KNOW = "Ты - опытный игрок и тренер Lineage 2 хроник Interlude. Ты помогаешь ботам: каждый бот - обычный персонаж, играет по правилам, качается с 1 уровня. Отвечай по фактам из запроса и по правилам ниже; чего не знаешь - не выдумывай: названия предметов, NPC и мест бери только из запроса. Пиши по-русски, коротко.\n" //
		+ "Правила мира.\n" //
		+ "Грейды по уровню: D с 20, C с 40, B с 52, A с 61, S с 76. Вещь выше своего грейда даёт штраф. Профессии на 20, 40 и 76 уровне. Оружие важнее брони: сначала оружие своего грейда, потом полный сет, потом бижутерия.\n" //
		+ "Заряды: воинам Soulshot, магам Blessed Spiritshot своего грейда; без зарядов урон почти вдвое ниже. Банки HP и свиток возврата должны быть всегда.\n" //
		+ "Охота: одному - мобы своего уровня или чуть ниже и по одному; моб красного имени выше на 3 и более уровней бьёт больно и плохо пробивается, за моба намного ниже почти нет опыта и дропа. Группы социальных мобов приходят вместе. Агрессивные мобы нападают сами. HP ниже трети и двое на тебе - уходить.\n" //
		+ "Роли. Танк (Knight и его линии) держит врагов скиллами Aggression и Hate. Хил (Cleric, Oracle, Bishop, Elder) стоит сзади и бережёт ману. Бафферы дают бафы перед боем. Маги и лучники бьют издали, держат дистанцию и не начинают раньше танка. Кинжальщики бьют в спину. Destroyer силён при низком HP. Spoiler снимает спойл с моба, Crafter делает вещи.\n" //
		+ "Рейдовый босс: приходит с охраной, охрана опаснее босса для магов и хилов. Порядок: танк берёт босса, второй танк или танк с Aura of Hate держит охрану, урон убивает охрану по одному, потом босса. Персонаж выше босса на 9 и более уровней получает проклятие (паралич). Нужны хилы с полной маной, бафы, заряды и оружие своего грейда. Смерть хила - время отступать.\n" //
		+ "Катакомбы и некрополи (Семь Печатей): мобы плотнее и сильнее обычных, стоят группами в комнатах; одиночке туда идти только своего уровня, с бафами, полными банками и зарядами; лучше пачкой.\n" //
		+ "Квесты: шаг - поговорить с NPC, принести предметы, убить нужных мобов. Предмет падает только с мобов этого квеста и только на нужном шаге. Застрял - проверь, тот ли NPC и тот ли моб, хватает ли предметов, нажата ли нужная кнопка в диалоге.\n" //
		+ "Дорога: пешком, через гейткипера города за адену, свитком возврата в ближайший город.";

	private static final String CASE_TASK = "Разбери беду этого бота и выбери меру. cause - причина одной фразой. fixes - одна или две меры из списка: pull_one (брать мобов по одному), weaker_mobs (мобы не выше своего уровня), safer_zone (зона послабее), buy_supplies (банки и заряды), farm_gear (заработать и одеться), ask_party (искать пати), pause_quest (отложить квест), drop_quest (бросить квест), rest_from_dungeons (не ходить в подземелья), take_control (ты сам поведёшь бота по шагам - только для застрявшего квеста, который решают несколько действий: дойти, поговорить с NPC, нажать кнопку; не ради покупок), nothing. " //
		+ "minutes - на сколько минут мера, 10-120. goal - для take_control: что именно сделать, одной фразой; иначе пусто. lesson - урок на будущее от первого лица, одной фразой, без имени и класса: его прочтут и другие боты. Мера, которая уже не помогла, не годится.";
	static final String CASE_SCHEMA = "{\"type\":\"object\",\"properties\":{\"cause\":{\"type\":\"string\",\"maxLength\":160},\"fixes\":{\"type\":\"array\",\"maxItems\":2,\"items\":{\"type\":\"string\",\"enum\":[\"" + String.join("\",\"", java.util.Arrays.stream(Fix.values()).map(x -> x.name().toLowerCase(Locale.ROOT)).toList()) + "\"]}},\"minutes\":{\"type\":\"integer\",\"minimum\":10,\"maximum\":120},\"goal\":{\"type\":\"string\",\"maxLength\":160},\"lesson\":{\"type\":\"string\",\"maxLength\":140}},\"required\":[\"cause\",\"fixes\",\"minutes\",\"goal\",\"lesson\"]}";

	private AiTutor()
	{
	}

	// ---------------------------------------------------------------- the request

	/** @return why the tutor does not work now (Russian), {@code null} - it works */
	static String block()
	{
		return AiCloud.tutorHourLimit() <= 0 ? "наставник выключен (CloudTutorUsdPerHour = 0)" : AiCloud.tutorBlock();
	}

	/**
	 * One request to the cloud, answered on the tutor's own thread.
	 * @param bot whose case it is
	 * @param done gets the parsed answer, {@code null} - none came
	 * @return {@code false} - not taken (off, a limit, busy): the caller goes its usual way
	 */
	static boolean ask(Topic topic, String bot, String task, String user, String schema, int maxTokens, Consumer<Object> done)
	{
		if (!AiModels.tutored(bot) || (block() != null) || !allowed(topic, System.currentTimeMillis()))
		{
			return false;
		}
		final List<String[]> messages = List.of(new String[]
		{
			"system",
			KNOW + "\n\n" + task
		}, new String[]
		{
			"user",
			withoutLiveNames(user)
		});
		try
		{
			WORKERS.execute(() ->
			{
				Object json = null;
				try
				{
					final String answer = AiCloud.tutor(bot, topic.words, messages, schema, maxTokens, topic.strong);
					json = answer == null ? null : AiData.parseJson(answer);
				}
				catch (RuntimeException e)
				{
					LOGGER.log(Level.WARNING, "AiTutor: " + topic + " for " + bot + " failed", e);
				}
				try
				{
					done.accept(json);
				}
				catch (RuntimeException e)
				{
					LOGGER.log(Level.WARNING, "AiTutor: the answer about " + topic + " for " + bot + " was not used", e);
				}
			});
		}
		catch (RejectedExecutionException e)
		{
			return false;
		}
		count(topic, System.currentTimeMillis());
		return true;
	}

	/** The topic's requests of the last hour are under its number. */
	static boolean allowed(Topic topic, long now)
	{
		final ArrayDeque<Long> q = ASKED.computeIfAbsent(topic, k -> new ArrayDeque<>());
		synchronized (q)
		{
			while (!q.isEmpty() && ((now - q.peekFirst()) > 3_600_000L))
			{
				q.pollFirst();
			}
			return q.size() < topic.perHour;
		}
	}

	private static void count(Topic topic, long now)
	{
		final ArrayDeque<Long> q = ASKED.computeIfAbsent(topic, k -> new ArrayDeque<>());
		synchronized (q)
		{
			q.addLast(now);
		}
	}

	/** Every live player in the game becomes "Игрок" (owner quiz 21.12: their names do not go to the cloud). */
	static String withoutLiveNames(String text)
	{
		final List<String> live = new ArrayList<>();
		for (Player p : World.getPlayers())
		{
			if (!AiBotManager.getInstance().isBot(p))
			{
				live.add(p.getName());
			}
		}
		return hide(text, live);
	}

	/** Pure: the names replaced, whole words, any case. */
	static String hide(String text, List<String> names)
	{
		String out = text;
		for (String n : names)
		{
			if ((n != null) && !n.isBlank())
			{
				out = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(n) + "(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(out).replaceAll("Игрок");
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- the cases

	/** Pure: is a failure worth the cloud - the code sees no cause, or it has treated the obvious one {@code before} times in vain. */
	static boolean worth(boolean obvious, int before)
	{
		return !obvious || (before >= OBVIOUS_TIMES);
	}

	/** A bot that keeps dying (AiCoach, from the second failure at one place). @return taken by the tutor */
	static boolean death(AiBot bot, String facts, int placeId, boolean obvious)
	{
		final long now = System.currentTimeMillis();
		final ArrayDeque<Long> q = OBVIOUS.computeIfAbsent(bot.getName().toLowerCase(Locale.ROOT), k -> new ArrayDeque<>());
		synchronized (q)
		{
			q.removeIf(t -> (now - t) > OBVIOUS_MS);
			if (!worth(obvious, q.size()))
			{
				q.addLast(now);
				return false; // The code has already done the measure (AiCoach.fix); the local model words the lesson.
			}
		}
		return consider(Topic.DEATH, bot, String.valueOf(placeId), facts, "", "");
	}

	/** A quest step the bot does not pass (AiQuest: before the rescue ladder). */
	static boolean quest(AiBot bot, int questId, String name, int cond, String step, String why)
	{
		return consider(Topic.QUEST, bot, questId + "/" + cond, "Квест #" + questId + " «" + name + "», шаг " + cond + ": " + step + ".\nЧто не вышло: " + why, name, "");
	}

	/** An outing to a Seven Signs dungeon that ended in a death or a flight (AiSignsDungeon.endOuting). */
	static boolean dungeon(AiBot bot, String name, AiSignsDungeon.OutingEnd end, long minutes, String detail)
	{
		return ((end == AiSignsDungeon.OutingEnd.DEATH) || (end == AiSignsDungeon.OutingEnd.PANIC)) && consider(Topic.DUNGEON, bot, name, "Поход в " + name + " кончился через " + minutes + " мин: " + end.words + (detail == null ? "" : " (" + detail + ")") + ".", "", "соло и пати в катакомбах");
	}

	private static boolean consider(Topic topic, AiBot bot, String key, String facts, String kb, String guide)
	{
		final Player me = bot.getPlayer();
		final long now = System.currentTimeMillis();
		if ((me == null) || AiCompanion.serving(bot) || AiCraftLab.isLab(bot.getName()) || AiQuestLab.is(bot.getName()) || (block() != null) || !allowed(topic, now) || AiTutorDrive.driving(bot.getName()) || !AiModels.tutored(bot.getName()))
		{
			return false;
		}
		final String gap = topic + ":" + bot.getName().toLowerCase(Locale.ROOT);
		final Long last = LAST.get(gap);
		if ((last != null) && ((now - last) < BOT_GAP_MS))
		{
			return false;
		}
		final String told = topic + ":" + key;
		final List<Fix> tried = tried(bot.getName(), topic, now);
		final Answer known = ANSWERS.get(told);
		if ((known != null) && ((now - known.at()) < ANSWER_MS) && !pick(AiData.getList(known.json(), "fixes"), tried, topic == Topic.QUEST).isEmpty())
		{
			LAST.put(gap, now);
			use(topic, bot, told, known.json(), tried, true); // Owner quiz 21.12: the same trouble of another bot - the same answer, no request.
			return true;
		}
		if (!AiModels.cloud(bot.getName())) // ADR-0092: a chosen bot does not stand in the line of the general analysis.
		{
			synchronized (ANSWERS)
			{
				if ((now - _lastCase) < CASE_GAP_MS)
				{
					return false;
				}
				_lastCase = now;
			}
		}
		final StringBuilder user = new StringBuilder("Бот: ").append(AiGroup.className(me)).append(", ").append(me.getLevel()).append(" ур., HP ").append(me.getMaxHp()).append(", MP ").append(me.getMaxMp()).append(", адены ").append(me.getAdena()).append(".\nСумка: ").append(AiChronicle.cut(AiTools.run(bot, AiTools.Tool.STATUS, ""), 500)).append('\n').append(facts);
		if (!kb.isEmpty())
		{
			user.append("\nИз базы знаний: ").append(AiChronicle.cut(AiTools.run(bot, AiTools.Tool.KB, kb), 900));
		}
		else
		{
			user.append("\nГайд класса: ").append(AiChronicle.cut(AiTools.run(bot, AiTools.Tool.GUIDE, guide), 600));
		}
		if (!tried.isEmpty())
		{
			user.append("\nУже пробовал при такой же беде, не помогло: ").append(String.join(", ", tried.stream().map(f -> f.name().toLowerCase(Locale.ROOT)).toList())).append('.');
		}
		final ArrayDeque<String> others = TOLD.get(told);
		if (others != null)
		{
			synchronized (others)
			{
				user.append("\nТы уже говорил другим ботам об этом же месте: ").append(String.join("; ", others)).append('.');
			}
		}
		if (!ask(topic, bot.getName(), CASE_TASK, user.toString(), CASE_SCHEMA, 320, json -> use(topic, bot, told, json, tried, false)))
		{
			return false;
		}
		LAST.put(gap, now);
		return true;
	}

	/** The measures used for the same trouble lately - they did not help (the trouble is here again). */
	private static List<Fix> tried(String bot, Topic topic, long now)
	{
		final ArrayDeque<Used> q = USED.get(bot.toLowerCase(Locale.ROOT));
		if (q == null)
		{
			return List.of();
		}
		synchronized (q)
		{
			q.removeIf(u -> (now - u.at()) > AGAIN_MS);
			return q.stream().filter(u -> u.topic() == topic).map(Used::fix).distinct().toList();
		}
	}

	/** The measures of an answer that may be taken (pure): of the list, at most two, not one that did not help already. */
	static List<Fix> pick(List<?> names, List<Fix> tried, boolean control)
	{
		final List<Fix> out = new ArrayList<>();
		for (Object o : names)
		{
			for (Fix f : Fix.values())
			{
				if (f.name().equalsIgnoreCase(String.valueOf(o).trim()) && (f != Fix.NOTHING) && (control || (f != Fix.TAKE_CONTROL)) && !tried.contains(f) && !out.contains(f) && (out.size() < 2))
				{
					out.add(f);
				}
			}
		}
		return out;
	}

	private static void use(Topic topic, AiBot bot, String told, Object json, List<Fix> tried, boolean known)
	{
		if (json == null)
		{
			journal(bot.getName(), topic, "ответа нет");
			return;
		}
		final long now = System.currentTimeMillis();
		if (!known && !told.endsWith(String.valueOf(Integer.MIN_VALUE))) // A death on the road has no place of its own.
		{
			ANSWERS.put(told, new Answer(json, now));
		}
		final int minutes = Math.max(10, Math.min(120, AiData.getInt(json, "minutes")));
		final String cause = AiData.getString(json, "cause", "");
		final String lesson = AiLlm.cleanup(AiData.getString(json, "lesson", ""));
		final List<String> did = new ArrayList<>();
		for (Fix f : pick(AiData.getList(json, "fixes"), tried, topic == Topic.QUEST))
		{
			if (apply(bot, f, now + (minutes * 60_000L), AiData.getString(json, "goal", ""), cause))
			{
				did.add(f.words);
				final ArrayDeque<Used> q = USED.computeIfAbsent(bot.getName().toLowerCase(Locale.ROOT), k -> new ArrayDeque<>());
				synchronized (q)
				{
					q.addLast(new Used(topic, f, now));
				}
			}
		}
		if ((lesson != null) && !lesson.isBlank())
		{
			bot.getPersona().addLesson("наставник", lesson);
		}
		bot.event("analysis", "обдумал неудачу: " + cause + (did.isEmpty() ? "" : " - " + String.join(", ", did)));
		final ArrayDeque<String> others = TOLD.computeIfAbsent(told, k -> new ArrayDeque<>());
		synchronized (others)
		{
			others.addLast(AiChronicle.cut(cause + " -> " + (did.isEmpty() ? "без мер" : String.join(", ", did)), 140));
			while (others.size() > 2)
			{
				others.pollFirst();
			}
		}
		journal(bot.getName(), topic, (known ? "(готовый ответ, без запроса) " : "") + cause + " | меры: " + (did.isEmpty() ? "нет" : String.join(", ", did) + ", " + minutes + " мин") + " | урок: " + lesson);
	}

	/** The measure REST_FROM_DUNGEONS holds (AiSignsDungeon, the choice of an outing). */
	static boolean restsFromDungeons(AiBot bot, long now)
	{
		return now < RESTS.getOrDefault(bot.getName().toLowerCase(Locale.ROOT), 0L);
	}

	/** One measure through the bot's own methods. @return used */
	private static boolean apply(AiBot bot, Fix fix, long until, String goal, String cause)
	{
		final AiHunt hunt = bot.getHunt();
		switch (fix)
		{
			case PULL_ONE:
			{
				hunt.pullOne(until);
				return true;
			}
			case WEAKER_MOBS:
			{
				hunt.levelCap(until);
				return true;
			}
			case SAFER_ZONE:
			{
				hunt.retreat(until);
				return true;
			}
			case BUY_SUPPLIES:
			{
				hunt.markSupplyDeath();
				bot.getGoals().checkTripSoon();
				return true;
			}
			case FARM_GEAR:
			{
				hunt.markGearDeath();
				hunt.retreat(until);
				return true;
			}
			case ASK_PARTY:
			{
				bot.getQuest().noteHelp("нужна пати: " + AiChronicle.cut(cause, 80));
				return true;
			}
			case PAUSE_QUEST:
			{
				final Player me = bot.getPlayer();
				if ((me == null) || bot.getQuest().panelText().isEmpty())
				{
					return false;
				}
				bot.getQuest().pause(until, me.getLevel() + 1);
				return true;
			}
			case DROP_QUEST:
			{
				return bot.getQuest().gmDrop("по совету наставника: " + AiChronicle.cut(cause, 80)).isEmpty();
			}
			case REST_FROM_DUNGEONS:
			{
				RESTS.put(bot.getName().toLowerCase(Locale.ROOT), until);
				return true;
			}
			case TAKE_CONTROL:
			{
				return AiTutorDrive.start(bot, goal.isBlank() ? cause : goal);
			}
			default:
			{
				return false;
			}
		}
	}

	// ---------------------------------------------------------------- the journal and the page

	static void journal(String bot, Topic topic, String text)
	{
		final String row = LocalDateTime.now().format(TIME) + " " + bot + " [" + topic.words + "] " + text.replace('\n', ' ');
		synchronized (ROWS)
		{
			ROWS.addFirst(row);
			while (ROWS.size() > JOURNAL_ROWS)
			{
				ROWS.pollLast();
			}
			try
			{
				Files.createDirectories(JOURNAL.getParent());
				Files.writeString(JOURNAL, row + System.lineSeparator(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			}
			catch (IOException e)
			{
				LOGGER.warning("AiTutor: cannot write " + JOURNAL + ": " + e.getMessage());
			}
		}
		AiDebugLog.log(bot, "TUTOR", topic + ": " + text);
	}

	/** The part {@code tutor} of the settings page. */
	static Map<String, Object> state()
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		final String why = block();
		m.put("on", why == null);
		m.put("reason", why);
		m.put("all", AiCloud.tutorAll());
		m.put("usdHour", AiCloud.tutorSpent(1));
		m.put("usdDay", AiCloud.tutorSpent(24));
		m.put("limitHour", AiCloud.tutorHourLimit());
		m.put("limitDay", AiCloud.tutorDayLimit());
		m.put("drives", AiTutorDrive.lines());
		synchronized (ROWS)
		{
			m.put("journal", new ArrayList<>(ROWS));
		}
		return m;
	}
}
