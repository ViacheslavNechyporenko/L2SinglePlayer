/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0091 (owner quiz 21.12: "it may take a bot under control when needed, to help and do it right and teach it something; thriftily"):
 * a bot under the control of the cloud tutor - step by step, with the player's own actions. No core calls: getters of Player, the steps
 * through AiGoals as an order in the chat goes. The family of AiTutor.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * One session: the tutor sees the state of the bot and what its last steps came to, names ONE next action, the bot does it with its own
 * code (the way, the fight on the road, the prices), the outcome goes into the next question. {@value #MAX_STEPS} answers and
 * {@value #MAX_MS} ms at most, life.ini CloudTutorDrives sessions at once. The actions are a closed list ({@link #ALLOWED}): no player is
 * attacked, nothing is given away. A word of a live player to the bot, a death or a raid ends the session at once. At the end the bot goes
 * back to its own life with the lesson.
 */
final class AiTutorDrive
{
	private static final Logger LOGGER = Logger.getLogger(AiTutorDrive.class.getName());
	/** The "player" of the steps the tutor gives. */
	static final String TEACHER = "Наставник";
	static final int MAX_STEPS = 10;
	/** Owner quiz 21.12: this many bots are led out of a stuck quest an hour. */
	static final int PER_HOUR = 2;
	/** ADR-0092, the full control: every so many steps the strong model looks; the hunt goes on this long before the next question (ms). */
	private static final int STRONG_EVERY = 10;
	private static final long HUNT_MS = 4 * 60_000L;
	private static final int LOG_KEPT = 12;
	static final long MAX_MS = 15 * 60_000L;
	private static final int LOOK_MS = 2500;
	/** A step that ended without a word is taken as done after this (ms). */
	private static final long SILENT_MS = 8000;
	/** A session starts only while the tutor's hour has this much of its money left (share). */
	private static final double SPARE = 0.35;

	static final Set<AiGoals.Action> ALLOWED = EnumSet.of(AiGoals.Action.GO_TO, AiGoals.Action.GO_TOWN, AiGoals.Action.TELEPORT, AiGoals.Action.TALK_NPC, AiGoals.Action.CHOOSE, AiGoals.Action.BUY, AiGoals.Action.RESTOCK, AiGoals.Action.WITHDRAW, AiGoals.Action.EQUIP, AiGoals.Action.USE_ITEM, AiGoals.Action.USE_SKILL, AiGoals.Action.ATTACK, AiGoals.Action.PICKUP, AiGoals.Action.SIT, AiGoals.Action.STAND, AiGoals.Action.UNSTUCK, AiGoals.Action.HUNT_HERE);
	/** After these the bot fights on by itself - it is not told to stand. */
	private static final Set<AiGoals.Action> FREE = EnumSet.of(AiGoals.Action.ATTACK, AiGoals.Action.HUNT_HERE, AiGoals.Action.SIT);

	private static final String TASK = "Ты ведёшь бота сам, как игрок за клавиатурой: одно действие за ответ, потом увидишь его итог. Бот сам находит дорогу и отбивается. think - мысль одной фразой. action: go_to (target - NPC или город), go_town, teleport (target - город или место), talk_npc (target - имя NPC, подойдёт и откроет диалог), choose (target - текст или номер кнопки открытого диалога), buy (item, count), restock (закупить банки и заряды), withdraw (item, count - со склада), equip (item), use_item (item), use_skill (item - умение, target), attack (target - моб), pickup, sit, stand, unstuck (в ближайший город), hunt_here (бить мобов тут), " //
		+ "kb (target - вопрос к базе знаний: квест, NPC, предмет, моб), route (target - куда: дорога и цена), finish (дело сделано или сделать его нельзя). item, count, target - пустые, если не нужны. success - при finish: получилось ли. lesson - при finish: чему бот научился, от первого лица, одной фразой. Не повторяй действие, которое уже не вышло. Делай как можно меньше шагов.";
	static final String SCHEMA = "{\"type\":\"object\",\"properties\":{\"think\":{\"type\":\"string\",\"maxLength\":140},\"action\":{\"type\":\"string\",\"enum\":[\"" + String.join("\",\"", ALLOWED.stream().map(a -> a.name().toLowerCase(Locale.ROOT)).toList()) + "\",\"kb\",\"route\",\"finish\"]},\"item\":{\"type\":\"string\",\"maxLength\":60},\"count\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":9999},\"target\":{\"type\":\"string\",\"maxLength\":60},\"success\":{\"type\":\"boolean\"},\"lesson\":{\"type\":\"string\",\"maxLength\":140}},\"required\":[\"think\",\"action\",\"item\",\"count\",\"target\",\"success\",\"lesson\"]}";

	private static final String FULL = "\nПолное управление: игрок отдал тебе бота насовсем, пока не отпустит. Просьба игрока - главная цель; исполнил её или её нет - развивай персонажа, как опытный игрок: оружие и заряды своего грейда, квесты и профессия, охота на мобов своего уровня. hunt_here длится несколько минут, это обычное занятие между делами. finish - только если просьба игрока исполнена и он просил закончить.";

	/** ADR-0094 (owner quiz 21.12: "live next to me by herself"): the full control of a companion on service. */
	private static final String BESIDE = "Сейчас ты не тренер: ты ведёшь персонажа-спутника сам, как живой игрок за клавиатурой. Он на службе у живого игрока (в тексте - Игрок) и живёт рядом с ним без приказов, как верный товарищ. Одно действие за ответ; игра сделает и покажет итог.\n" //
		+ "Что делать: смотри, где вы и чем занят Игрок, и веди себя к месту. Обычное занятие - assist (target - Игрок): идти с ним и драться вместе; бой, отдых и дорогу игра в этом занятии ведёт сама. Между делами: подойти ближе или встать сбоку (near, stand), осмотреться, повернуться к нему, поднять добычу, благословить или исцелить его умением (use_skill), присесть рядом, когда он стоит, показать чувства жестом (emote), заговорить с NPC или прохожим. Не суетись: если нечего делать - finish, следующий вопрос будет через пару минут.\n" //
		+ "Слова Игрока из «Сделано» важнее твоих затей: чего он хотел, то и держи в уме, но его просьбу ты уже исполняешь отдельно - второй раз её не делай и на неё не отвечай; велел ждать - не уходи с места. Дальше 40 шагов от него сам не уходи, на игроков не нападай, вещей и адены не раздавай. Не повторяй подряд одно и то же дело.\n" //
		+ "say - живая реплика персонажа вслух, его голосом, одним предложением; чаще всего пусто: говори не чаще, чем раз в несколько ответов, и только по делу или к месту. think - мысль одной фразой.\n" //
		+ "Движения (dir, steps, target): walk, stand (встать около target со стороны dir), near, away, circle, turn, run, slow, target, wait. Действия (item, count, target): go_to, talk_npc, choose, use_item, use_skill, attack (target - моб), pickup, emote (hello, bow, yes, no, laugh, dance, victory, applause, sad, waiting), sit, stand_up, stay, follow, assist, kb, status, finish. Пустые поля: \"\", 0, dir none.";
	/** The way back after a pause: the usual company of the owner; between two deeds (ms). */
	private static final long BESIDE_REST_MS = 120_000L;
	private static final long BESIDE_STEP_MS = 10_000L;
	/** He is talking to her: her own deeds wait this long (ms). */
	private static final long TALK_MS = 60_000L;
	/** ADR-0096: of her own accord she speaks not oftener than this, and not over a talk with him (ms). */
	private static final long OWN_WORD_MS = 180_000L;
	private static final int FAST_MS = 500;

	private static final class Session
	{
		/** ADR-0094: a companion on service, led beside her owner. */
		boolean beside;
		/** The last talk with a live player; her last word of her own accord. */
		long talkedAt;
		long saidAt;
		/** The step now is a simple movement: it is looked at often. */
		boolean moving;
		/** The last deed was the driver's own; false - the owner said something since («стой»): her place is his word's. */
		boolean mine = true;
		/** ADR-0092: led until a player's word; {@code asker} - who asked (null - the settings page). */
		final boolean full;
		final String asker;
		long nextAsk;
		/** The questions of the hour are out: the bot lives by itself till the next ones. */
		boolean resting;
		final String bot;
		final String goal;
		final long since = System.currentTimeMillis();
		final List<String> log = new ArrayList<>();
		int steps;
		int misses;
		/** The step the bot does now, {@code null} - the tutor is to be asked. */
		String doing;
		volatile String outcome;
		long doneSince;
		boolean asking;
		boolean over;

		Session(String bot, String goal, boolean full, String asker)
		{
			this.full = full;
			this.asker = asker;
			this.bot = bot;
			this.goal = goal;
		}
	}

	private static final Map<String, Session> SESSIONS = new ConcurrentHashMap<>();
	private static final java.util.ArrayDeque<Long> STARTS = new java.util.ArrayDeque<>();

	private AiTutorDrive()
	{
	}

	static boolean driving(String bot)
	{
		return SESSIONS.containsKey(bot.toLowerCase(Locale.ROOT));
	}

	/** One line a session for the settings page. */
	static List<String> lines()
	{
		final List<String> out = new ArrayList<>();
		for (Session s : SESSIONS.values())
		{
			synchronized (s)
			{
				out.add(s.bot + ": " + s.goal + (s.full ? " (полное управление)" : "") + " - шаг " + s.steps + (s.doing == null ? "" : ", " + s.doing));
			}
		}
		return out;
	}

	/** Free for the tutor: AiRaid.free, alone, no order of a live player. */
	private static boolean free(AiBot bot)
	{
		return AiRaid.free(bot) && !bot.getPlayer().isInParty() && !bot.getGoals().hasStep();
	}

	/** Takes the bot under control. @return {@code false} - not now (busy, the limit of sessions, little money left) */
	static boolean start(AiBot bot, String goal)
	{
		final int max = AiCloud.tutorDrives();
		if ((max <= 0) || (SESSIONS.size() >= max) || !free(bot) || (AiCloud.tutorSpent(1) > (AiCloud.tutorHourLimit() * (1 - SPARE))))
		{
			return false;
		}
		synchronized (STARTS)
		{
			final long now = System.currentTimeMillis();
			STARTS.removeIf(t -> (now - t) > 3_600_000L);
			if (STARTS.size() >= PER_HOUR)
			{
				return false;
			}
			STARTS.addLast(now);
		}
		final Session s = new Session(bot.getName(), AiChronicle.cut(goal, 160), false, null);
		if (SESSIONS.putIfAbsent(bot.getName().toLowerCase(Locale.ROOT), s) != null)
		{
			return false;
		}
		AiTutor.journal(bot.getName(), AiTutor.Topic.DRIVE, "взят под управление: " + s.goal);
		look(s);
		return true;
	}

	/**
	 * ADR-0092: the full control by a player's word (AiModels) or from the settings page - until {@link #leave}; a new word gives a new goal.
	 * @return why not now (Russian), {@code null} - led
	 */
	static String lead(AiBot bot, String goal, String asker)
	{
		final String block = AiTutor.block();
		if (block != null)
		{
			return block;
		}
		if ((bot.getPlayer() == null) || !bot.isSpawned() || AiCraftLab.isLab(bot.getName()) || AiQuestLab.is(bot.getName()))
		{
			return "меня сейчас нельзя вести";
		}
		if (AiRaid.busy(bot))
		{
			return "я в походе на владыку";
		}
		leave(bot.getName(), "новая просьба");
		final Session s = new Session(bot.getName(), goal, true, asker);
		s.beside = AiCompanion.serving(bot);
		SESSIONS.put(bot.getName().toLowerCase(Locale.ROOT), s);
		AiTutor.journal(bot.getName(), AiTutor.Topic.FULL, "полное управление: " + s.goal);
		// The old order (follow, stay by somebody's word) is over - the player gave the bot away.
		rest(s, bot);
		later(s);
		return null;
	}

	/** Ends any session of the bot. @return it was led */
	static boolean leave(String bot, String why)
	{
		final Session s = SESSIONS.get(bot.toLowerCase(Locale.ROOT));
		if (s == null)
		{
			return false;
		}
		end(s, AiBotManager.getInstance().getBot(s.bot), true, why, "");
		return true;
	}

	/** Its usual business between the steps: its own life; a companion on service - the company of the owner. */
	private static void rest(Session s, AiBot bot)
	{
		final String owner = s.beside ? AiCompanion.owner(bot) : null;
		final AiGoals.Step step = owner == null ? new AiGoals.Step(AiGoals.Action.RESUME, TEACHER) : new AiGoals.Step(AiGoals.Action.ASSIST, owner);
		ThreadPool.execute(() -> bot.getGoals().command(List.of(step)));
	}

	/** A live player speaks to a led bot: the driver knows his words and gives him time. */
	static void heard(String bot, String text)
	{
		final Session s = SESSIONS.get(bot.toLowerCase(Locale.ROOT));
		if ((s == null) || !s.full)
		{
			return;
		}
		synchronized (s)
		{
			s.log.add("Игрок сказал: «" + AiChronicle.cut(text, 160) + "» (на это ты уже отвечаешь и это уже делаешь - не повторяй)");
			trim(s);
			s.nextAsk = Math.max(s.nextAsk, System.currentTimeMillis() + TALK_MS);
			s.mine = false;
			s.talkedAt = System.currentTimeMillis();
		}
	}

	/** ADR-0096: what she answered him and did - the driver used to take the same line and do it all over again 20 seconds later. */
	static void answered(String bot, String say, String plan)
	{
		final Session s = SESSIONS.get(bot.toLowerCase(Locale.ROOT));
		if ((s == null) || !s.full)
		{
			return;
		}
		synchronized (s)
		{
			s.log.add("ты уже ответил ему: «" + AiChronicle.cut(say == null ? "" : say, 160) + "», сделано: " + AiChronicle.cut(plan, 200) + " - с этим покончено");
			trim(s);
			s.nextAsk = Math.max(s.nextAsk, System.currentTimeMillis() + TALK_MS);
			s.talkedAt = System.currentTimeMillis();
		}
	}

	/** Pure: may she speak of her own accord now. */
	static boolean mayRemark(long now, long talkedAt, long saidAt)
	{
		return ((now - talkedAt) > TALK_MS) && ((now - saidAt) > OWN_WORD_MS);
	}

	private static void trim(Session s)
	{
		while (s.log.size() > LOG_KEPT)
		{
			s.log.remove(0);
		}
	}

	/** A live player's own order runs, or a raid, or the bot lies dead: the full control waits, it does not end. */
	private static boolean waits(Session s, AiBot bot)
	{
		if (s.beside)
		{
			// Every step of hers is "of the owner" here: a step that is not the driver's is his own order.
			return AiHands.busy(s.bot) || bot.getPlayer().isDead() || bot.getPlayer().isInCombat() || AiRaid.busy(bot) || (bot.findPlayer(AiCompanion.owner(bot)) == null) || ((s.doing == null) && bot.getGoals().hasStep());
		}
		final String by = bot.getGoals().stepPlayer();
		final String mode = bot.getGoals().getModePlayer();
		return s.full && (AiHands.busy(s.bot) || bot.getPlayer().isDead() || AiRaid.busy(bot) || ((by != null) && !TEACHER.equals(by)) || ((mode != null) && !TEACHER.equals(mode)));
	}

	private static void later(Session s)
	{
		ThreadPool.schedule(() -> look(s), s.moving && (s.doing != null) ? FAST_MS : LOOK_MS);
	}

	/** Every {@value #LOOK_MS} ms: is the session still in order, is the step done, the next question. */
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
				final String stop = stop(s, bot);
				if (stop != null)
				{
					end(s, bot, false, stop, "");
					return;
				}
				if (!s.asking && !waits(s, bot) && stepOver(s, bot))
				{
					if (s.doing != null)
					{
						s.log.add(s.doing + " -> " + (s.outcome == null ? "закончил" : AiChronicle.cut(s.outcome, 220)));
						s.doing = null;
						s.moving = false;
						trim(s);
					}
					if (System.currentTimeMillis() >= s.nextAsk)
					{
						question(s, bot);
					}
				}
			}
			if (s.moving && (s.doing != null) && (s.outcome == null) && bot.getGoals().hasStep() && !bot.getPlayer().isInCombat())
			{
				bot.getGoals().tick(); // As in AiHands: a simple movement ends within a second or two.
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiTutorDrive: the session of " + s.bot + " failed", e);
			end(s, AiBotManager.getInstance().getBot(s.bot), false, "ошибка: " + e.getClass().getSimpleName(), "");
			return;
		}
		later(s);
	}

	/** Why the session is over by itself, {@code null} - it goes on. */
	private static String stop(Session s, AiBot bot)
	{
		if ((bot == null) || (bot.getPlayer() == null) || !bot.isSpawned())
		{
			return "бот вышел из мира";
		}
		if (s.beside && !AiCompanion.serving(bot))
		{
			return "служба окончена";
		}
		if (s.full)
		{
			return AiTutor.block(); // Its money, the cloud itself; everything else it waits out.
		}
		if (bot.getPlayer().isDead())
		{
			return "бот погиб";
		}
		final String by = bot.getGoals().stepPlayer();
		if (AiHands.busy(s.bot) || ((by != null) && !TEACHER.equals(by)))
		{
			return "бота позвал игрок";
		}
		if (AiRaid.busy(bot) || bot.getPlayer().isInParty())
		{
			return "бот занят с другими";
		}
		if ((System.currentTimeMillis() - s.since) > MAX_MS)
		{
			return "вышло время";
		}
		return (s.steps >= MAX_STEPS) && (s.doing == null) && !s.asking ? "вышли шаги" : null;
	}

	/** The step has reported, or its order is gone for a while without a word. */
	private static boolean stepOver(Session s, AiBot bot)
	{
		if ((s.doing == null) || (s.outcome != null))
		{
			return true;
		}
		if (bot.getGoals().hasStep())
		{
			s.doneSince = 0;
			return false;
		}
		final long now = System.currentTimeMillis();
		if (s.doneSince == 0)
		{
			s.doneSince = now;
		}
		return (now - s.doneSince) > SILENT_MS;
	}

	/** The next question (s held). */
	private static void question(Session s, AiBot bot)
	{
		final long now = System.currentTimeMillis();
		final AiTutor.Topic topic = s.beside ? AiTutor.Topic.FULL : !s.full || (((s.steps % STRONG_EVERY) == 0) && AiTutor.allowed(AiTutor.Topic.DRIVE, now)) ? AiTutor.Topic.DRIVE : AiTutor.Topic.FULL;
		if (s.full && !AiTutor.allowed(topic, now))
		{
			s.nextAsk = now + 60_000L; // The number of an hour is out: its own life till then, it does not stand and wait.
			if (!s.resting)
			{
				s.resting = true;
				if (!s.beside || s.mine)
				{
					rest(s, bot);
				}
			}
			return;
		}
		s.resting = false;
		final Player me = bot.getPlayer();
		final StringBuilder user = s.beside ? besideUser(s, bot) : new StringBuilder("Цель: ").append(s.goal).append("\nБот: ").append(AiGroup.className(me)).append(", ").append(me.getLevel()).append(" ур., HP ").append((int) me.getCurrentHpPercent()).append("%, адены ").append(me.getAdena()).append(", стоит у «").append(AiKb.townName(AiRoutes.nearestTownAnyDistance(me.getX(), me.getY()))).append("».\nКвест: ").append(bot.getQuest().panelText()).append("\nСостояние: ").append(AiChronicle.cut(bot.stateForPrompt(), 1600));
		user.append("\nСделано").append(s.full ? ":" : " (осталось ответов: " + (MAX_STEPS - s.steps) + "):");
		for (String line : s.log)
		{
			user.append("\n- ").append(line);
		}
		s.asking = true;
		s.outcome = null;
		s.steps++;
		if (!AiTutor.ask(topic, s.bot, s.beside ? BESIDE : s.full ? TASK + FULL : TASK, user.toString(), s.beside ? AiHands.schema(false) : SCHEMA, 260, json -> answer(s, json)))
		{
			s.asking = false;
			if (s.full && (AiTutor.block() == null))
			{
				s.nextAsk = now + 30_000L; // The line of the tutor is full for a moment.
				return;
			}
			end(s, bot, false, "облако больше не берёт запросы (лимит)", "");
		}
	}

	private static void answer(Session s, Object json)
	{
		synchronized (s)
		{
			s.asking = false;
			final AiBot bot = AiBotManager.getInstance().getBot(s.bot);
			if (s.over || (bot == null) || (bot.getPlayer() == null))
			{
				return;
			}
			if (json == null)
			{
				s.nextAsk = System.currentTimeMillis() + 20_000L;
				if (++s.misses >= (s.full ? 5 : 2))
				{
					end(s, bot, false, "облако не отвечает", "");
				}
				return;
			}
			s.misses = 0;
			if (s.beside)
			{
				beside(s, bot, json);
				return;
			}
			final String name = AiData.getString(json, "action", "");
			final String target = AiData.getString(json, "target", "");
			final String item = AiData.getString(json, "item", "");
			final String shown = name + (item.isEmpty() ? "" : " " + item) + (target.isEmpty() ? "" : " " + target);
			AiTutor.journal(s.bot, AiTutor.Topic.DRIVE, "шаг " + s.steps + ": " + shown + " (" + AiData.getString(json, "think", "") + ")");
			switch (name)
			{
				case "finish" ->
				{
					if (s.full && Boolean.TRUE.equals(AiData.get(json, "success")))
					{
						AiModels.ledNoMore(bot, s.asker, "просьба исполнена");
					}
					end(s, bot, Boolean.TRUE.equals(AiData.get(json, "success")), "сам закончил", AiData.getString(json, "lesson", ""));
					return;
				}
				case "kb", "route" ->
				{
					s.log.add(shown + " -> " + AiChronicle.cut(AiTools.run(bot, name.equals("kb") ? AiTools.Tool.KB : AiTools.Tool.ROUTE, target), 700));
					return;
				}
				default ->
				{
					// An action of the bot.
				}
			}
			final String no = !s.full && name.equals("restock") ? "это не поход за покупками" : refusal(name, target, World.getPlayer(target.trim()) != null);
			if (no != null)
			{
				s.log.add(shown + " -> " + no);
				s.nextAsk = System.currentTimeMillis() + (s.full ? 15_000L : 0L); // A wrong word is not worth a quick second one.
				return;
			}
			final AiTools.Checked checked = AiTools.fromPlan(json, TEACHER, false, null);
			if ((checked == null) || (checked.step() == null))
			{
				s.log.add(shown + " -> " + (checked == null ? "пустое действие" : checked.error()));
				return;
			}
			s.doing = shown;
			s.outcome = null;
			s.doneSince = 0;
			s.nextAsk = System.currentTimeMillis() + switch (checked.step().action())
			{
				case HUNT_HERE -> s.full ? HUNT_MS : 60_000L;
				case ATTACK, SIT -> 30_000L;
				default -> s.full ? 8000L : 0L;
			};
			final List<AiGoals.Step> plan = new ArrayList<>();
			plan.add(checked.step().withReporter(outcome -> s.outcome = outcome == null ? "" : outcome));
			if (!FREE.contains(checked.step().action()))
			{
				plan.add(new AiGoals.Step(AiGoals.Action.STAY, TEACHER)); // Between two steps it stands and waits for the next one.
			}
			// Off this monitor: the goals have their own (AiGoals.command runs the first step at once and may report from inside).
			ThreadPool.execute(() -> bot.getGoals().command(plan));
		}
	}

	private static StringBuilder besideUser(Session s, AiBot bot)
	{
		final String owner = AiCompanion.owner(bot);
		final Player boss = bot.findPlayer(owner);
		final StringBuilder user = new StringBuilder("Зачем он отдал тебе управление: ").append(s.goal).append("\nПерсонаж: ").append(AiLlm.brief(bot, owner, 900));
		if (!bot.getPersona().lessons().isEmpty())
		{
			user.append("\nЧему он тебя учил: ").append(String.join("; ", bot.getPersona().lessons()));
		}
		user.append("\nТвои умения: ").append(String.join(", ", AiHandsBody.skills(bot.getPlayer())));
		if (boss != null)
		{
			user.append("\nИгрок: ").append(AiGroup.className(boss)).append(", ").append(boss.getLevel()).append(" ур., HP ").append((int) boss.getCurrentHpPercent()).append("%, ").append(boss.isInCombat() ? "в бою" : boss.isSitting() ? "сидит" : boss.isMoving() ? "идёт" : "стоит");
		}
		return user.append('\n').append(AiHandsBody.eyes(bot, boss, s.goal));
	}

	/** One answer of the driver of a companion on service (s held): the simple movements and the actions of AiHands, never the powers. */
	private static void beside(Session s, AiBot bot, Object json)
	{
		final long now = System.currentTimeMillis();
		final String owner = AiCompanion.owner(bot);
		if (owner == null)
		{
			return; // The next look ends the session.
		}
		if ((now - s.talkedAt) < TALK_MS)
		{
			s.nextAsk = Math.max(s.nextAsk, s.talkedAt + TALK_MS);
			return; // ADR-0096: he has spoken while the model was thinking - its idea is older than his words.
		}
		final java.util.Map<String, Object> said = new java.util.LinkedHashMap<>();
		for (String key : List.of("think", "action", "dir", "steps", "target", "item", "count"))
		{
			said.put(key, AiData.get(json, key));
		}
		final String name = AiData.getString(json, "action", "").trim().toLowerCase(Locale.ROOT);
		String target = AiData.getString(json, "target", "").trim();
		if (target.equalsIgnoreCase("Игрок")) // The live names do not go to the cloud (AiTutor.withoutLiveNames).
		{
			target = owner;
			said.put("target", owner);
		}
		final String item = AiData.getString(json, "item", "").trim();
		final int steps = AiData.getInt(json, "steps");
		final String shown = AiHands.shown(name, AiData.getString(json, "dir", ""), steps, target, item);
		AiTutor.journal(s.bot, AiTutor.Topic.FULL, "рядом с хозяином, шаг " + s.steps + ": " + shown + " (" + AiData.getString(json, "think", "") + ")");
		final String line = AiLlm.cleanup(AiData.getString(json, "say", ""));
		if ((line != null) && !line.isBlank() && !line.contains("Игрок") && mayRemark(now, s.talkedAt, s.saidAt))
		{
			s.saidAt = now;
			AiSocial.sayModel(bot.getPlayer(), org.l2jmobius.gameserver.network.enums.ChatType.GENERAL, line.trim());
			bot.noteSaid(line.trim());
			s.log.add("сказано вслух: «" + line.trim() + "»");
		}
		s.nextAsk = Math.max(s.nextAsk, now + BESIDE_STEP_MS);
		if (name.equals("finish"))
		{
			s.nextAsk = now + BESIDE_REST_MS;
			if (s.mine)
			{
				rest(s, bot);
			}
			return;
		}
		if (AiHands.ASKS.contains(name))
		{
			s.log.add(shown + " -> " + AiChronicle.cut(name.equals("how") ? AiHands.how(bot, target) : AiTools.run(bot, AiTools.Tool.parse(name), target), 700));
			return;
		}
		if (name.equals("say_to"))
		{
			return;
		}
		final AiTools.Checked checked = AiHands.step(owner, bot, said, name, target, item, steps, false);
		if ((checked == null) || (checked.step() == null))
		{
			s.log.add(shown + " -> " + (checked == null ? "не вышло: пустое действие" : checked.error()));
			return;
		}
		final AiGoals.Action action = checked.step().action();
		s.doing = shown;
		s.outcome = null;
		s.doneSince = 0;
		s.moving = action == AiGoals.Action.BODY;
		s.mine = true;
		if ((action == AiGoals.Action.ASSIST) || (action == AiGoals.Action.FOLLOW) || (action == AiGoals.Action.SIT))
		{
			s.nextAsk = now + BESIDE_REST_MS;
		}
		final List<AiGoals.Step> plan = new ArrayList<>();
		plan.add(checked.step().withReporter(outcome -> s.outcome = outcome == null ? "" : outcome));
		if (!AiHands.MODES.contains(action))
		{
			plan.add(new AiGoals.Step(AiGoals.Action.STAY, owner));
		}
		ThreadPool.execute(() -> bot.getGoals().command(plan));
	}

	/** Why this action is not done (pure), {@code null} - it is on the list. */
	static String refusal(String name, String target, boolean targetIsPlayer)
	{
		if (!ALLOWED.contains(AiGoals.Action.parse(name)))
		{
			return "такого действия нет";
		}
		return targetIsPlayer && (name.equals("attack") || name.equals("use_skill")) ? "на игрока нельзя" : null;
	}

	private static void end(Session s, AiBot bot, boolean success, String why, String lesson)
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
		final String learnt = AiLlm.cleanup(lesson);
		AiTutor.journal(s.bot, AiTutor.Topic.DRIVE, "отпущен: " + (success ? "получилось" : "не получилось") + " (" + why + "), шагов " + s.steps + ", " + ((System.currentTimeMillis() - s.since) / 1000) + " с" + ((learnt == null) || learnt.isBlank() ? "" : " | урок: " + learnt));
		if ((bot == null) || (bot.getPlayer() == null))
		{
			return;
		}
		if (s.full && !success)
		{
			AiModels.ledNoMore(bot, s.asker, why);
		}
		if ((learnt != null) && !learnt.isBlank())
		{
			bot.getPersona().addLesson("наставник", learnt);
		}
		final String by = bot.getGoals().stepPlayer();
		if (s.beside ? AiCompanion.serving(bot) && !AiHands.busy(s.bot) : (by == null) || TEACHER.equals(by))
		{
			rest(s, bot);
		}
	}
}
