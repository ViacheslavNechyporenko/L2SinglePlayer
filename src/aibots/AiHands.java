/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0093 (owner 21.12: "I do not want a script for her, I want the neural net itself to do whatever I ask"; "if there is no fitting action,
 * may she look herself how to do it?" - yes): hands, eyes and the loop of a bot with the cloud model. No core calls: getters of Player, the
 * movements in AiHandsBody, the other actions as steps of AiGoals.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * A request of a live player that no ready action covers: the cloud model sees what is around ({@link AiHandsBody#eyes}), names ONE simple
 * action, the game does it and says what it came to, and so on until the request is done. No script stands behind a request - the model puts
 * it together itself from {@link #MOVES}, the actions of AiGoals ({@link #ALLOWED}) and, with the owner's right only, the powers. When it does
 * not know how, it asks ({@code how}, {@code kb}, {@code route}, {@code status}, {@code web}) and tries; what worked after a search is kept as a
 * skill. It says "done" only after the outcome; a request it found no way for goes to {@link #WISHES} for the developer.
 */
final class AiHands
{
	private static final Logger LOGGER = Logger.getLogger(AiHands.class.getName());
	/** The requests nobody could do yet - for the developer, not a file of the world. */
	static final Path WISHES = Path.of("log", "aibots", "wishes.log");
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
	/** One step, game units. */
	static final int STEP = 40;
	/** The player who asked, in the spec of a movement (a learned skill serves another player too). */
	static final String ASKER = "@";
	/** Answers of the cloud one request may take, and its time (ms). */
	static final int MAX_STEPS = 16;
	static final long MAX_MS = 6 * 60_000L;
	private static final int LOOK_MS = 500;
	private static final long SILENT_MS = 6000;
	private static final long FIGHT_MS = 45_000;
	/** After so many failed steps the strong model looks (none set - the quick one goes on). */
	private static final int STRONG_AFTER = 2;
	private static final int STRONG_STEPS = 5;

	static final List<String> SIDES = List.of("forward", "forward_right", "right", "back_right", "back", "back_left", "left", "forward_left");
	/** The simple movements (AiHandsBody). */
	static final List<String> MOVES = List.of("walk", "stand", "near", "away", "circle", "turn", "run", "slow", "target", "wait");
	static final List<String> ASKS = List.of("how", "kb", "route", "status", "web");
	static final Set<AiGoals.Action> ALLOWED = EnumSet.of(AiGoals.Action.GO_TO, AiGoals.Action.GO_TOWN, AiGoals.Action.TELEPORT, AiGoals.Action.TALK_NPC, AiGoals.Action.CHOOSE, AiGoals.Action.BUY, AiGoals.Action.RESTOCK, AiGoals.Action.DEPOSIT, AiGoals.Action.WITHDRAW, AiGoals.Action.EQUIP, AiGoals.Action.UNEQUIP, AiGoals.Action.USE_ITEM, AiGoals.Action.USE_SKILL, AiGoals.Action.ATTACK, AiGoals.Action.PICKUP, AiGoals.Action.EMOTE, AiGoals.Action.SIT, AiGoals.Action.STAND, AiGoals.Action.STAY, AiGoals.Action.UNSTUCK, AiGoals.Action.HUNT_HERE, AiGoals.Action.FOLLOW, AiGoals.Action.ASSIST, AiGoals.Action.DO_SKILL);
	/** After these the bot is not told to stand: they go on by themselves. */
	static final Set<AiGoals.Action> MODES = EnumSet.of(AiGoals.Action.HUNT_HERE, AiGoals.Action.FOLLOW, AiGoals.Action.ASSIST, AiGoals.Action.SIT, AiGoals.Action.STAY, AiGoals.Action.ATTACK);
	/** A failure of these is worth another try by the hands ({@link #rescue}). */
	private static final Set<AiGoals.Action> RESCUED = EnumSet.of(AiGoals.Action.GO_TO, AiGoals.Action.TALK_NPC, AiGoals.Action.CHOOSE, AiGoals.Action.EQUIP, AiGoals.Action.UNEQUIP, AiGoals.Action.USE_ITEM, AiGoals.Action.USE_SKILL, AiGoals.Action.PICKUP, AiGoals.Action.EMOTE, AiGoals.Action.DO_SKILL);

	private static final String TASK = "Ты управляешь своим персонажем в Lineage 2 сам, как игрок за клавиатурой. Живой игрок о чём-то попросил - исполни это в игре. Одно действие за ответ; игра его сделает и покажет итог, потом следующее. Готового сценария нет: собери просьбу из простых действий.\n" //
		+ "Движения (поля dir, steps, target): walk - пройти steps шагов в сторону dir; target пусто - от своего взгляда, target = ник - от ЕГО взгляда (игрок говорит «левее», «правее», «назад» - обычно от своего взгляда: ставь его ник). stand - встать около target на steps шагов со стороны dir (forward - перед ним, back - за спиной). near - подойти к target на steps шагов. away - отойти от target на steps шагов. circle - обойти target кругом, steps - радиус. turn - повернуться: к target или в сторону dir. run, slow - бегом, шагом. target - взять target в цель. wait - подождать steps секунд.\n" //
		+ "Действия (поля item, count, target): go_to (NPC, город, ник), go_town, teleport (город), talk_npc (target - NPC), choose (target - кнопка диалога), buy, restock, deposit, withdraw (item, count), equip, unequip, use_item (item), use_skill (item - умение, target - на кого), attack (target - моб), pickup, emote (target: hello, bow, yes, no, laugh, dance, victory, charge, applause, sad, unaware, waiting), sit, stand_up, stay, unstuck, hunt_here, follow, assist, do_skill (target - выученный навык). say_to - сказать не тому, кто просит: text в say, target: near, shout, party или ник.\n" //
		+ "Не знаешь, как это сделать, - сначала поищи: how (target - что нужно сделать: действия, твои умения, выученные навыки), kb (target - вопрос о мире), route (target - куда), status (сумка), web (target). Потом пробуй. Действие не вышло - попробуй другим способом, не повторяй то же.\n" //
		+ "finish - просьба исполнена либо исполнить её нечем. Тогда say обязательна: живая реплика по итогам из «Сделано», а не доклад - не пересказывай просьбу и то, что он видит сам; узнал что-то для него - скажи это; не вышло - честно скажи, почему. success - получилось ли. stay - true, если надо остаться там, где стоишь (просили куда-то встать, ждать); false - вернуться к прежнему занятию. skill - короткое название приёма, если ты искал способ и нашёл; иначе пусто.\n" //
		+ "say до finish - обычно пусто; не говори, что сделал то, чего нет в «Сделано». think - мысль одной фразой. Лишних действий не делай: исполнил - сразу finish. Пустые поля: \"\", 0, dir none.\n";
	private static final String VOICE = "Реплики (say) - живой речью своего персонажа, 1-2 коротких предложения, по-русски, без слов «ИИ», «бот», «программа», «команда», «шаг цикла». Персонаж:\n";

	private static final class Session
	{
		final String bot;
		final String asker;
		/** The line as it was said - the right to powers is checked on it. */
		final String said;
		final Consumer<String> mouth;
		/** The strong model took the line over (ADR-0094): it also does the first {@value #STRONG_STEPS} steps. */
		final boolean strong;
		final long since = System.currentTimeMillis();
		final AiGoals.Mode mode;
		final String modePlayer;
		final List<String> log = new ArrayList<>();
		/** What worked: [action, target, itemId, count] - the skill. */
		final List<String[]> done = new ArrayList<>();
		String goal;
		int steps;
		int failed;
		int asks;
		boolean moved;
		/** The last step put the bot into a mode the player wanted (follow, sit...): it stays in it. */
		boolean lastMode;
		boolean refusedEnd;
		boolean asking;
		volatile boolean over;
		boolean told; // ADR-0096: a word on the way has been given.
		String doing;
		AiGoals.Step step;
		volatile String outcome;
		long silentSince;
		long fightUntil;

		Session(AiBot bot, String asker, String goal, String said, Consumer<String> mouth)
		{
			this.bot = bot.getName();
			this.asker = asker;
			this.goal = goal;
			this.said = said;
			this.mouth = mouth;
			strong = AiCloud.isStrong(this.bot);
			if (strong)
			{
				AiCloud.setStrong(this.bot, false); // Its steps are counted here.
			}
			// Led by the tutor (full control): it goes on after the request, not into the tutor's "stand and wait".
			final boolean led = AiTutorDrive.TEACHER.equals(bot.getGoals().getModePlayer());
			mode = led ? AiGoals.Mode.HUNT : bot.getGoals().getMode();
			modePlayer = led ? AiTutorDrive.TEACHER : bot.getGoals().getModePlayer();
		}
	}

	/** One movement: the words of the model checked, and back from the text of a step. */
	record Move(String verb, String dir, int steps, String of)
	{
		static Move parse(String spec, int steps)
		{
			final String[] p = (spec == null ? "" : spec).split("\\|", 3);
			return of(p[0], p.length > 1 ? p[1] : "", steps, p.length > 2 ? p[2] : "");
		}

		static Move of(String verb, String dir, int steps, String of)
		{
			final String v = verb == null ? "" : verb.trim().toLowerCase(Locale.ROOT);
			final String d = (dir != null) && SIDES.contains(dir) ? dir : "forward";
			final int max = v.equals("wait") ? 60 : 100;
			return new Move(v, d, Math.max(v.equals("wait") || v.equals("walk") || v.equals("away") ? 1 : 0, Math.min(max, steps)), of == null ? "" : of.trim().replace("|", " "));
		}

		String spec()
		{
			return verb + "|" + dir + "|" + of;
		}

		String words()
		{
			final String at = of.isEmpty() ? "" : of.equals(ASKER) ? " игрока" : " " + of;
			return switch (verb)
			{
				case "walk" -> dirWords(dir) + (of.isEmpty() ? "" : " от взгляда" + at);
				case "stand" -> dirWords(dir) + " от" + at;
				case "near" -> "ближе к" + at;
				case "away" -> "дальше от" + at;
				case "circle" -> "кругом вокруг" + at;
				default -> verb + at;
			};
		}
	}

	private static final Map<String, Session> SESSIONS = new ConcurrentHashMap<>();
	private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(2, 2, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(8), r ->
	{
		final Thread t = new Thread(r, "AiHands");
		t.setDaemon(true);
		return t;
	});
	static
	{
		WORKERS.allowCoreThreadTimeOut(true);
	}

	private AiHands()
	{
	}

	// ---------------------------------------------------------------- the geometry (pure)

	/** The angle of a side from the look, units of a heading (65 536 = the circle; y of the world grows to the south: right = +90). */
	static int turned(int heading, String dir)
	{
		return (heading + (Math.max(0, SIDES.indexOf(dir)) * 8192)) & 0xFFFF;
	}

	static int[] shift(int x, int y, int heading, String dir, int dist)
	{
		final double a = (turned(heading, dir) * 2 * Math.PI) / 65536;
		return new int[]
		{
			x + (int) Math.round(Math.cos(a) * dist),
			y + (int) Math.round(Math.sin(a) * dist)
		};
	}

	/** On which side of the one who looks the point is. */
	static String side(int x, int y, int heading, int px, int py)
	{
		if ((x == px) && (y == py))
		{
			return "на том же месте";
		}
		final double a = (Math.atan2(py - y, px - x) * 65536) / (2 * Math.PI);
		return dirWords(SIDES.get((int) (Math.round((a - heading) / 8192) & 7)));
	}

	static String dirWords(String dir)
	{
		return switch (dir)
		{
			case "forward_right" -> "впереди справа";
			case "right" -> "справа";
			case "back_right" -> "сзади справа";
			case "back" -> "сзади";
			case "back_left" -> "сзади слева";
			case "left" -> "слева";
			case "forward_left" -> "впереди слева";
			default -> "впереди";
		};
	}

	static int steps(double units)
	{
		return (int) Math.round(units / STEP);
	}

	// ---------------------------------------------------------------- who and when

	/** The bot has the cloud model and it answers now. */
	static boolean can(AiBot bot)
	{
		return (bot != null) && (bot.getPlayer() != null) && bot.isSpawned() && AiModels.cloud(bot.getName()) && AiCloud.ready();
	}

	/** Words of a place or a side: «встань слева от меня» is not the short order «встань» (AiGoals.instant takes a tail of three words). */
	private static final Pattern PLACED = Pattern.compile("(^|[^\\p{L}])(слева|справа|сзади|спереди|впереди|позади|левее|правее|ближе|дальше|подальше|назад|вперед|вперёд|влево|вправо|шаг|вокруг|кругом|лицом|спиной|спину|спиной|напротив|между|перед|рядом с|возле|около|на \\d|sleva|sprava|szadi|speredi|levee|pravee|vokrug|shag|nazad|vpered|vlevo|vpravo)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	static boolean placed(String text)
	{
		return (text != null) && PLACED.matcher(text).find();
	}

	/** Pure: the plan of a line about a place holds only an order or a gesture that forgets the place («встань слева от меня» -> stand). */
	static boolean instead(String text, List<AiGoals.Step> plan)
	{
		return placed(text) && !plan.isEmpty() && plan.stream().allMatch(step -> NO_PLACE.contains(step.action()));
	}

	private static final Set<AiGoals.Action> NO_PLACE = EnumSet.of(AiGoals.Action.STAND, AiGoals.Action.STAY, AiGoals.Action.SIT, AiGoals.Action.EMOTE);

	static boolean busy(String bot)
	{
		return SESSIONS.containsKey(bot.toLowerCase(Locale.ROOT)) || AiAgent.busy(bot);
	}

	/**
	 * Takes a request.
	 * @param goal the request in the player's words
	 * @param said the line as it was said
	 * @param first what was already tried ("action -> outcome"), {@code null} - nothing
	 * @param mouth says a line to the player who asked, in the chat he used
	 * @return {@code false} - not taken (no cloud model, dead)
	 */
	static boolean start(AiBot bot, String asker, String goal, String said, String first, Consumer<String> mouth)
	{
		if (!can(bot) || bot.getPlayer().isDead())
		{
			return false;
		}
		stop(bot.getName(), "новая просьба");
		if (AiCloud.agentOn())
		{
			return AiAgent.request(bot, asker, goal, said, first, mouth); // ADR-0095: open commands instead of the closed list below (CloudAgent = false - as before).
		}
		final Session s = new Session(bot, asker, AiChronicle.cut(goal, 400), said, mouth);
		if (first != null)
		{
			s.log.add(first);
			s.failed++;
		}
		SESSIONS.put(s.bot.toLowerCase(Locale.ROOT), s);
		dbg(s, "TAKES the request of " + asker + ": \"" + s.goal + "\"" + (first == null ? "" : " after: " + first));
		ThreadPool.execute(() -> look(s));
		return true;
	}

	/** A step of the usual plan failed: the hands look for another way. @return {@code false} - they do not, the failure is reported as it is */
	static boolean rescue(AiBot bot, String asker, String said, AiGoals.Step step, String outcome, Consumer<String> mouth)
	{
		return bad(outcome) && RESCUED.contains(step.action()) && !busy(bot.getName()) && start(bot, asker, said, said, step.action().name().toLowerCase(Locale.ROOT) + " " + String.valueOf(step.target()).replace(AiGoals.ARG_SEP, " ") + " -> " + outcome, mouth);
	}

	/** A line of the same player while the hands work: a remark to the request. @return taken */
	static boolean hears(AiBot bot, String speaker, String text)
	{
		if (AiAgent.hears(bot, speaker, text))
		{
			return true;
		}
		final Session s = SESSIONS.get(bot.getName().toLowerCase(Locale.ROOT));
		if ((s == null) || !s.asker.equalsIgnoreCase(speaker))
		{
			return false;
		}
		synchronized (s)
		{
			if (s.over)
			{
				return false;
			}
			s.log.add("игрок сказал ещё: «" + AiChronicle.cut(text, 200) + "»");
			s.refusedEnd = true; // It may be just a talk now - an end without an action is fine.
		}
		dbg(s, "hears: " + text);
		return true;
	}

	/** Another order came: the hands let go at once, silently. */
	static void stop(String bot, String why)
	{
		AiAgent.stop(bot, why);
		final Session s = SESSIONS.remove(bot.toLowerCase(Locale.ROOT));
		if (s != null)
		{
			synchronized (s)
			{
				s.over = true;
			}
			dbg(s, "STOPPED: " + why);
		}
	}

	/** An outcome that says "it did not work". */
	static boolean bad(String outcome)
	{
		final String o = outcome == null ? "" : outcome.trim().toLowerCase(Locale.ROOT);
		return o.startsWith("не ") || o.startsWith("до ") || o.contains(": не ") || o.startsWith("нет ");
	}

	/** ADR-0096: what the player sees himself when it has worked. */
	private static final Set<AiGoals.Action> SEEN = EnumSet.of(AiGoals.Action.COME, AiGoals.Action.FOLLOW, AiGoals.Action.ASSIST, AiGoals.Action.HUNT_HERE, AiGoals.Action.STAY, AiGoals.Action.SIT, AiGoals.Action.STAND, AiGoals.Action.RESUME, AiGoals.Action.EQUIP, AiGoals.Action.UNEQUIP, AiGoals.Action.USE_ITEM, AiGoals.Action.USE_SKILL, AiGoals.Action.ATTACK, AiGoals.Action.PICKUP, AiGoals.Action.EMOTE, AiGoals.Action.DO_SKILL, AiGoals.Action.POWER, AiGoals.Action.BODY);
	/** A word said on the way waits this long: a deed over sooner is told once, by its end (ms). */
	private static final long WAY_WORD_MS = 8_000L;

	/** ADR-0096 (owner 21.12: "every request answered twice at least"): the bot has answered, the deed worked and is in plain sight - no report. */
	static boolean seen(AiGoals.Action action, String outcome, boolean spoke)
	{
		return spoke && SEEN.contains(action) && !bad(outcome) && ((outcome == null) || !outcome.contains("?"));
	}

	/** A word on the way (AiHands, AiAgent): said after a pause if the deed still goes on. */
	static void onTheWay(Consumer<String> mouth, String say, java.util.function.BooleanSupplier over)
	{
		ThreadPool.schedule(() ->
		{
			if (!over.getAsBoolean())
			{
				mouth.accept(say);
			}
		}, WAY_WORD_MS);
	}

	// ---------------------------------------------------------------- the loop

	private static void look(Session s)
	{
		try
		{
			final AiBot bot = AiBotManager.getInstance().getBot(s.bot);
			synchronized (s)
			{
				if (s.over)
				{
					return;
				}
				if ((bot == null) || (bot.getPlayer() == null) || !bot.isSpawned() || bot.getPlayer().isDead())
				{
					stop(s.bot, "not in the world or dead");
					return;
				}
				if (!s.asking && stepOver(s, bot))
				{
					if (s.doing != null)
					{
						noted(s, bot);
					}
					if ((s.steps >= MAX_STEPS) || ((System.currentTimeMillis() - s.since) > MAX_MS))
					{
						end(s, bot, false, null, false, "", "out of steps or time");
						return;
					}
					question(s, bot);
				}
			}
			if (!s.asking && (s.doing != null) && (s.step != null) && (s.step.action() == AiGoals.Action.BODY) && (s.outcome == null) && bot.getGoals().hasStep() && !bot.getCombat().isFighting() && !bot.getCombat().isFleeing())
			{
				bot.getGoals().tick(); // A simple movement ends within a second or two: the bot's own tick (3 s) would make it stop and think.
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiHands: the request to " + s.bot + " failed", e);
			end(s, AiBotManager.getInstance().getBot(s.bot), false, null, false, "", "error " + e);
			return;
		}
		ThreadPool.schedule(() -> look(s), LOOK_MS);
	}

	private static boolean stepOver(Session s, AiBot bot)
	{
		final long now = System.currentTimeMillis();
		if (s.doing == null)
		{
			return true;
		}
		if (s.outcome != null)
		{
			// "I attack" is not yet "killed": the fight itself is waited for.
			return (s.fightUntil == 0) || bad(s.outcome) || (now > s.fightUntil) || (AiHandsBody.fight(bot) == null);
		}
		if (bot.getGoals().hasStep())
		{
			s.silentSince = 0;
			return false;
		}
		s.silentSince = s.silentSince == 0 ? now : s.silentSince;
		return MODES.contains(s.step.action()) || (s.step.action() == AiGoals.Action.STAND) || ((now - s.silentSince) > SILENT_MS);
	}

	/** The outcome of the step goes to the log of the request (s held). */
	private static void noted(Session s, AiBot bot)
	{
		final AiGoals.Mode now = bot.getGoals().getMode();
		if ((now == AiGoals.Mode.STAY) || (now == AiGoals.Mode.SIT))
		{
			AiCompanion.waitHere(bot); // On service she waits where the step left her, not at the old spot.
		}
		if ((s.outcome == null) && (s.step.action() == AiGoals.Action.POWER))
		{
			s.log.add(s.doing + " -> ещё не сделано: спросила у хозяина «да», исполнится после его слова");
			s.doing = null;
			s.step = null;
			return;
		}
		String o = s.outcome == null ? "сделано" : s.outcome;
		if ((s.fightUntil > 0) && !bad(o))
		{
			final String fight = AiHandsBody.fight(bot);
			o += fight == null ? ", цель повержена или пропала" : ", " + fight;
		}
		final boolean failed = bad(o);
		s.log.add(s.doing + " -> " + AiChronicle.cut(o, 260));
		s.lastMode = !failed && MODES.contains(s.step.action()) && (s.step.action() != AiGoals.Action.ATTACK);
		dbg(s, "step " + s.steps + " " + s.doing + " -> " + o);
		if (failed)
		{
			s.failed++;
		}
		else
		{
			s.moved |= (s.step.action() == AiGoals.Action.BODY) && List.of("walk", "stand", "near", "away").contains(Move.parse(s.step.target(), 0).verb());
			s.done.add(new String[]
			{
				s.step.action().name().toLowerCase(Locale.ROOT),
				s.step.target() == null ? "" : s.step.target(),
				String.valueOf(s.step.itemId()),
				String.valueOf(s.step.count())
			});
		}
		s.doing = null;
		s.step = null;
		s.fightUntil = 0;
	}

	private static void question(Session s, AiBot bot)
	{
		final Player asker = bot.findPlayer(s.asker);
		final boolean powers = AiCompanion.powersFor(bot, s.asker, s.said);
		final StringBuilder user = new StringBuilder();
		user.append("Просьба игрока ").append(s.asker).append(": «").append(s.goal).append("»\n").append(AiHandsBody.eyes(bot, asker, s.goal));
		if (powers)
		{
			user.append(AiPowers.promptBlock(s.goal)).append('\n');
		}
		if (!bot.getPersona().lessons().isEmpty())
		{
			user.append("Чему тебя учили: ").append(String.join("; ", bot.getPersona().lessons())).append('\n');
		}
		user.append("Сделано (осталось ответов: ").append(MAX_STEPS - s.steps).append("):");
		for (String line : s.log)
		{
			user.append("\n- ").append(line);
		}
		if (s.log.isEmpty())
		{
			user.append(" пока ничего");
		}
		final List<String[]> messages = List.of(new String[]
		{
			"system",
			TASK + VOICE + AiLlm.brief(bot, s.asker, 1200)
		}, new String[]
		{
			"user",
			user.toString()
		});
		final boolean strong = (s.failed >= STRONG_AFTER) || (s.strong && (s.steps < STRONG_STEPS));
		final String schema = schema(powers);
		s.asking = true;
		s.steps++;
		s.outcome = null;
		try
		{
			WORKERS.execute(() ->
			{
				Object json = null;
				try
				{
					final String answer = AiCloud.hands(s.bot, messages, schema, 320, strong);
					json = answer == null ? null : AiData.parseJson(answer);
				}
				catch (RuntimeException e)
				{
					LOGGER.log(Level.WARNING, "AiHands: no answer for " + s.bot, e);
				}
				try
				{
					answered(s, json, powers);
				}
				catch (RuntimeException e)
				{
					LOGGER.log(Level.WARNING, "AiHands: the answer for " + s.bot + " was not used", e);
					end(s, AiBotManager.getInstance().getBot(s.bot), false, null, false, "", "error " + e);
				}
			});
		}
		catch (RejectedExecutionException e)
		{
			s.asking = false;
			end(s, bot, false, null, false, "", "the line is full");
		}
	}

	/** The grammar of one answer. */
	static String schema(boolean powers)
	{
		final List<String> names = new ArrayList<>(MOVES);
		for (AiGoals.Action a : ALLOWED)
		{
			names.add(a == AiGoals.Action.STAND ? "stand_up" : a.name().toLowerCase(Locale.ROOT));
		}
		names.add("say_to");
		names.addAll(ASKS);
		names.add("finish");
		if (powers)
		{
			names.addAll(AiPowers.actionNames());
		}
		return "{\"type\":\"object\",\"properties\":{\"think\":{\"type\":\"string\",\"maxLength\":140},\"action\":{\"type\":\"string\",\"enum\":[\"" + String.join("\",\"", names) + "\"]},\"dir\":{\"type\":\"string\",\"enum\":[\"none\",\"" + String.join("\",\"", SIDES) + "\"]},\"steps\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":100},\"target\":{\"type\":\"string\",\"maxLength\":80},\"item\":{\"type\":\"string\",\"maxLength\":60},\"count\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":9999999},\"say\":{\"type\":\"string\",\"maxLength\":240},\"success\":{\"type\":\"boolean\"},\"stay\":{\"type\":\"boolean\"},\"skill\":{\"type\":\"string\",\"maxLength\":40}}," //
			+ "\"required\":[\"think\",\"action\",\"dir\",\"steps\",\"target\",\"item\",\"count\",\"say\",\"success\",\"stay\",\"skill\"]}";
	}

	private static void answered(Session s, Object json, boolean powers)
	{
		final AiBot bot = AiBotManager.getInstance().getBot(s.bot);
		List<AiGoals.Step> plan = null;
		synchronized (s)
		{
			s.asking = false;
			if (s.over || (bot == null) || (bot.getPlayer() == null))
			{
				return;
			}
			if (json == null)
			{
				end(s, bot, false, null, false, "", "no answer of the cloud");
				return;
			}
			final String name = AiData.getString(json, "action", "").trim().toLowerCase(Locale.ROOT);
			final String target = AiData.getString(json, "target", "").trim();
			final String item = AiData.getString(json, "item", "").trim();
			final int steps = AiData.getInt(json, "steps");
			final String line = AiLlm.cleanup(AiData.getString(json, "say", ""));
			final String say = line == null ? "" : line.trim();
			dbg(s, "answer " + s.steps + ": " + json);
			if (name.equals("finish"))
			{
				final boolean success = AiData.getBoolean(json, "success", false);
				if (success && s.done.isEmpty() && !s.refusedEnd)
				{
					// The owner's report of 21.12: "I made a few steps" - and not one was made.
					s.refusedEnd = true;
					s.log.add("finish не принят: в игре ещё ничего не сделано - сделай или честно скажи, что не можешь (success false)");
					return;
				}
				end(s, bot, success, say, AiData.getBoolean(json, "stay", s.moved), AiData.getString(json, "skill", ""), "finish");
				return;
			}
			final String shown = shown(name, AiData.getString(json, "dir", ""), steps, target, item);
			if (ASKS.contains(name))
			{
				s.asks++;
				s.log.add(shown + " -> " + AiChronicle.cut(name.equals("how") ? how(bot, target.isEmpty() ? s.goal : target) : AiTools.run(bot, AiTools.Tool.parse(name), target), 900));
				return;
			}
			if (name.equals("say_to"))
			{
				s.log.add(shown + " -> " + sayTo(s, bot, target, say));
				return;
			}
			if (!say.isEmpty() && !s.told)
			{
				s.told = true; // One word on the way is enough, the end is told anyway.
				onTheWay(s.mouth, say, () -> s.over);
			}
			final AiTools.Checked checked = step(s.asker, bot, json, name, target, item, steps, powers);
			if ((checked == null) || (checked.step() == null))
			{
				s.log.add(shown + " -> " + (checked == null ? "не вышло: пустое действие" : checked.error()));
				s.failed++;
				return;
			}
			final AiGoals.Action action = checked.step().action();
			s.doing = shown;
			s.step = checked.step();
			s.outcome = null;
			s.silentSince = 0;
			s.fightUntil = action == AiGoals.Action.ATTACK ? System.currentTimeMillis() + FIGHT_MS : 0;
			plan = new ArrayList<>();
			plan.add(checked.step().withReporter(outcome -> s.outcome = outcome == null ? "" : outcome));
			if (!MODES.contains(action))
			{
				plan.add(new AiGoals.Step(AiGoals.Action.STAY, s.asker)); // Between two steps it stands where the step left it.
			}
		}
		// Off this monitor: the goals have their own (the first step runs at once and may report from inside).
		bot.getGoals().command(plan);
	}

	static String shown(String name, String dir, int steps, String target, String item)
	{
		return name + (MOVES.contains(name) && SIDES.contains(dir) ? " " + dir : "") + (steps > 0 ? " " + steps : "") + (item.isEmpty() ? "" : " " + item) + (target.isEmpty() ? "" : " " + target);
	}

	/** The model's action as a step of the goals, checked; the error text for the model otherwise. */
	static AiTools.Checked step(String asker, AiBot bot, Object json, String name, String target, String item, int steps, boolean powers)
	{
		if (MOVES.contains(name))
		{
			final Move m = Move.of(name, AiData.getString(json, "dir", ""), steps, target.equalsIgnoreCase(asker) ? ASKER : target);
			return new AiTools.Checked(new AiGoals.Step(AiGoals.Action.BODY, asker, 0, m.steps(), m.spec(), null), null);
		}
		final boolean power = name.startsWith(AiPowers.ACTION_PREFIX);
		final AiGoals.Action action = name.equals("stand_up") ? AiGoals.Action.STAND : AiGoals.Action.parse(name);
		if (!power && !ALLOWED.contains(action))
		{
			return new AiTools.Checked(null, "не вышло: такого действия нет");
		}
		if (action == AiGoals.Action.STAND)
		{
			return new AiTools.Checked(new AiGoals.Step(action, asker), null);
		}
		final String no = AiHandsBody.refusal(bot, name, item, target);
		return no != null ? new AiTools.Checked(null, no) : AiTools.fromPlan(json, asker, powers, (verb, who) -> AiCompanion.powerFacts(bot, asker, verb, who));
	}

	private static String sayTo(Session s, AiBot bot, String target, String say)
	{
		if (say.isEmpty())
		{
			return "не сказал: пустые слова";
		}
		final boolean channel = List.of("near", "shout", "party").contains(target.toLowerCase(Locale.ROOT)) || target.isEmpty();
		final Player to = channel ? null : bot.findPlayer(target);
		if (!channel && (to == null))
		{
			return "не сказал: нет в игре «" + target + "»";
		}
		AiAct.speak(bot.getPlayer(), channel ? (target.isEmpty() ? "near" : target.toLowerCase(Locale.ROOT)) : "whisper", to, say);
		bot.noteSaid(say);
		s.done.add(new String[]
		{
			"say",
			"",
			"0",
			"0"
		});
		return "сказал: «" + say + "»";
	}

	/** The search "how do I do it in the game": the cards of the actions, the learned skills, its own skills. */
	static String how(AiBot bot, String what)
	{
		return AiSkills.cardsFor(what) + "Твои умения: " + String.join(", ", AiHandsBody.skills(bot.getPlayer())) + ".\n" + AiSkills.learnedLine() + "\nЛюбое движение собери из walk, stand, circle, turn, wait; выражение чувств - emote и say_to; у NPC - talk_npc и choose; о мире - kb.";
	}

	/** The end: the honest line, the skill, the wish, back to what it did before. {@code say} null - the code's own words. */
	private static void end(Session s, AiBot bot, boolean success, String say, boolean stay, String skill, String why)
	{
		synchronized (s)
		{
			if (s.over)
			{
				return;
			}
			s.over = true;
		}
		SESSIONS.remove(s.bot.toLowerCase(Locale.ROOT), s);
		dbg(s, "ENDS (" + why + "): " + (success ? "done" : "NOT done") + ", answers " + s.steps + ", " + ((System.currentTimeMillis() - s.since) / 1000) + " s");
		if ((bot == null) || (bot.getPlayer() == null))
		{
			return;
		}
		if (!success)
		{
			wish(s.bot, s.goal, why, s.log.isEmpty() ? "" : s.log.get(s.log.size() - 1));
		}
		else if (teaches(skill, s.asks, s.failed, s.done))
		{
			dbg(s, AiSkills.learn(skill.trim(), skillSteps(s.done), s.asker));
		}
		s.mouth.accept((say != null) && !say.isBlank() ? say : success ? "Готово." : bot.getPersona().g("Не смог", "Не смогла") + " это сделать - не вышло.");
		final AiGoals.Action back = after(success, stay || s.lastMode, s.mode);
		if (back != null)
		{
			ThreadPool.execute(() -> bot.getGoals().command(List.of(new AiGoals.Step(back, s.modePlayer == null ? s.asker : s.modePlayer))));
		}
	}

	/** Pure: a skill is kept only when the way had to be found and it is made of steps of the game. */
	static boolean teaches(String skill, int asks, int failed, List<String[]> done)
	{
		return (skill != null) && (skill.trim().length() >= 3) && ((asks > 0) || (failed > 0)) && !skillSteps(done).isEmpty();
	}

	/** Pure: the steps a skill can repeat (a word said and a power are not among them). */
	static List<String[]> skillSteps(List<String[]> done)
	{
		return done.stream().filter(d -> !d[0].equals("say") && !d[0].equals("power")).toList();
	}

	/** Pure: what the bot goes back to, {@code null} - it stays where the request left it. */
	static AiGoals.Action after(boolean success, boolean stay, AiGoals.Mode before)
	{
		if ((success && stay) || (before == null))
		{
			return null;
		}
		return switch (before)
		{
			case FOLLOW -> AiGoals.Action.FOLLOW;
			case ASSIST -> AiGoals.Action.ASSIST;
			case SIT -> AiGoals.Action.SIT;
			case HUNT -> AiGoals.Action.RESUME;
			default -> null;
		};
	}

	/** A request nobody could do: one line for the developer (the name of the player is not written). */
	static void wish(String bot, String goal, String why, String last)
	{
		try
		{
			Files.createDirectories(WISHES.getParent());
			Files.writeString(WISHES, (TIME.format(LocalDateTime.now()) + " | " + bot + " | " + goal + " | " + why + " | " + last).replaceAll("[\\r\\n]+", " ") + "\r\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiHands: " + WISHES + " was not written", e);
		}
	}

	private static void dbg(Session s, String message)
	{
		if (AiDebugLog.on(s.bot))
		{
			AiDebugLog.log(s.bot, "HANDS", message);
		}
	}
}
