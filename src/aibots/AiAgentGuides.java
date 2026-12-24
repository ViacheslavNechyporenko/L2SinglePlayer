/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0095 (owner quiz 21.12: "a test character finds the way, a live bot walks it honestly, the others get it after my approval"): what the
 * cloud agent has found out - corrections of the quest plan and tactics against raid bosses. No core calls: data and AiQuestPlan only.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * A guide of a quest is not a text to be read but a correction of its plan ({@link Fix} by cond): the quest engine (AiQuest) walks by it, so what
 * the agent has found serves any bot without a model. The way of a guide ({@link State}):
 * <ol>
 * <li>{@code DRAFT} - written by the agent, used by its test character only;</li>
 * <li>{@code TRIAL} - at most {@value #TRIAL_BOTS} live bots walk by it, without any help of a GM;</li>
 * <li>{@code READY} - one of them has passed every corrected step: waits for the owner's word on the settings page;</li>
 * <li>{@code APPROVED} - every bot walks by it; {@code REJECTED} - nobody, and the agent does not take this quest again.</li>
 * </ol>
 * An approved guide that only fails ({@value #SPOILT} failures, no pass) goes back to DRAFT by itself. A tactic against a boss ({@link Tactic})
 * is used by the raid the agent leads; by the others - after the owner's approval too.
 */
final class AiAgentGuides
{
	private static final Logger LOGGER = Logger.getLogger(AiAgentGuides.class.getName());
	static final int FORMAT = 1;
	/** The state file; a harness points it to a temp folder (then {@link #forgetLoaded()}). */
	static volatile Path file = Path.of("data", "aibots", "agent_guides.json");
	static final int TRIAL_BOTS = 3;
	/** So many failed live bots without one pass - the trial has failed. */
	static final int TRIAL_FAILS = 3;
	static final int SPOILT = 5;
	private static final List<String> KINDS = List.of("talk", "hunt", "kill", "ask");

	enum State
	{
		DRAFT("черновик"),
		TRIAL("проверяют живые боты"),
		READY("ждёт твоего одобрения"),
		APPROVED("одобрен, по нему идут все"),
		REJECTED("отклонён");

		final String words;

		State(String words)
		{
			this.words = words;
		}
	}

	/**
	 * The correction of one step; an empty field keeps what the plan says.
	 * @param kind talk / hunt / kill / ask, "" - as in the plan
	 * @param npc whom to talk to, 0 - as in the plan
	 * @param at where that NPC (or the place) is: x, y, z
	 * @param items [id, count] to collect
	 * @param equip an item of the bag to hold while hunting here (a quest weapon the script looks for), 0 - none
	 * @param buttons the links to press in the dialogs of this step, in order of preference (the event or a part of the label)
	 * @param run commands of a player (AiAgentRun) done one after another instead of the engine's own step
	 */
	record Fix(int cond, String kind, int npc, int[] at, List<int[]> items, Set<Integer> mobs, int[][] spots, int equip, List<String> buttons, List<String> run, String text)
	{
	}

	/** A parsed correction, or why it was not understood. */
	record Parsed(Fix fix, String error)
	{
	}

	static final class Guide
	{
		final int quest;
		String name = "";
		volatile State state = State.DRAFT;
		/** Replaced whole, never changed in place (bots read it from their ticks). */
		volatile Map<Integer, Fix> fixes = Map.of();
		String text = "";
		int tries;
		long at;
		final Set<String> trial = new LinkedHashSet<>();
		final Set<Integer> proven = new LinkedHashSet<>();
		int passed;
		int failed;
		String lastFail = "";

		Guide(int quest)
		{
			this.quest = quest;
		}
	}

	/**
	 * What a raid does against one boss besides the usual rules of AiRaid.
	 * @param far healers, buffers, mages and archers stay at least so far from the boss (game units, 0 - as the code decides)
	 * @param melee "in" - melee hits, "out" - it keeps out of {@code far} and does not hit
	 * @param focus "guards", "boss", the name of a monster, "" - as the code decides
	 * @param rebuff "calm" - only while nobody is badly hurt, "tank" - the tank only, "never", "" - as the code decides
	 * @param heal the HP percent a member is healed below (0 - as the code decides)
	 */
	record Tactic(int boss, String name, State state, int far, String melee, String focus, String rebuff, int heal, String text, int tries, int wins, long at)
	{
	}

	private static final Map<Integer, Guide> GUIDES = new TreeMap<>();
	private static final Map<Integer, Tactic> TACTICS = new TreeMap<>();
	/** The guides a bot may walk by now (TRIAL, APPROVED, a test character's DRAFT) - read without the lock. */
	private static volatile Map<Integer, Guide> _live = Map.of();
	private static volatile Map<Integer, Tactic> _tactics = Map.of();
	private static volatile boolean _loaded;
	/** A newer format or a broken file that could not be put aside: nothing is written over it. */
	private static boolean _frozen;

	private AiAgentGuides()
	{
	}

	// ---------------------------------------------------------------- a correction in words

	/**
	 * Pure: {@code "2 do=kill; mobs=20190,20191; equip=3027; text=the sword must be in the hand"} - a correction of cond 2.
	 */
	static Parsed parse(String line)
	{
		final String[] head = (line == null ? "" : line.trim()).split("\\s+", 2);
		final int cond = number(head[0]);
		if (!head[0].matches("\\d{1,3}") || (head.length < 2))
		{
			return new Parsed(null, "нужно: fix <номер шага> ключ=значение; ключ=значение");
		}
		String kind = "";
		int npc = 0;
		int[] at = null;
		int equip = 0;
		String text = "";
		final List<int[]> items = new ArrayList<>();
		final Set<Integer> mobs = new LinkedHashSet<>();
		final List<int[]> spots = new ArrayList<>();
		final List<String> buttons = new ArrayList<>();
		final List<String> run = new ArrayList<>();
		for (String part : head[1].split(";"))
		{
			final int eq = part.indexOf('=');
			if (eq < 0)
			{
				if (!part.isBlank())
				{
					return new Parsed(null, "«" + part.trim() + "» - нет знака «=»");
				}
				continue;
			}
			final String key = part.substring(0, eq).trim().toLowerCase(Locale.ROOT);
			final String value = part.substring(eq + 1).trim();
			switch (key)
			{
				case "do" ->
				{
					kind = value.toLowerCase(Locale.ROOT);
					if (!KINDS.contains(kind))
					{
						return new Parsed(null, "do=" + value + ": бывает " + KINDS);
					}
				}
				case "npc" -> npc = number(value);
				case "equip" -> equip = number(value);
				case "at" ->
				{
					at = point(value);
					if (at == null)
					{
						return new Parsed(null, "at=" + value + ": нужно x,y,z");
					}
				}
				case "mobs" ->
				{
					for (String m : value.split("[,\\s]+"))
					{
						if (number(m) <= 0)
						{
							return new Parsed(null, "mobs=" + value + ": нужны номера мобов через запятую");
						}
						mobs.add(number(m));
					}
				}
				case "items" ->
				{
					for (String i : value.split("[,\\s]+"))
					{
						final String[] p = i.split(":");
						if (number(p[0]) <= 0)
						{
							return new Parsed(null, "items=" + value + ": нужно номер:количество через запятую");
						}
						items.add(new int[]
						{
							number(p[0]),
							p.length > 1 ? Math.max(1, number(p[1])) : 1
						});
					}
				}
				case "spots" ->
				{
					for (String s : value.split("/"))
					{
						final int[] p = point(s);
						if (p == null)
						{
							return new Parsed(null, "spots=" + value + ": нужно x,y,z/x,y,z");
						}
						spots.add(p);
					}
				}
				case "buttons" -> Arrays.stream(value.split(",")).map(String::trim).filter(s -> !s.isEmpty()).forEach(buttons::add);
				case "run" -> Arrays.stream(value.split(">")).map(String::trim).filter(s -> !s.isEmpty()).forEach(run::add);
				case "text" -> text = AiChronicle.cut(value, 300);
				default ->
				{
					return new Parsed(null, "ключа «" + key + "» нет: do, npc, at, mobs, items, spots, equip, buttons, run, text");
				}
			}
		}
		if (kind.isEmpty() && (npc == 0) && (at == null) && (equip == 0) && items.isEmpty() && mobs.isEmpty() && spots.isEmpty() && buttons.isEmpty() && run.isEmpty())
		{
			return new Parsed(null, "в правке нечего менять (только text)");
		}
		return new Parsed(new Fix(cond, kind, npc, at, List.copyOf(items), Set.copyOf(mobs), spots.toArray(new int[0][]), equip, List.copyOf(buttons), List.copyOf(run), text), null);
	}

	private static int number(String s)
	{
		try
		{
			return Integer.parseInt(s.trim());
		}
		catch (NumberFormatException e)
		{
			return 0;
		}
	}

	/** "x,y,z" (or with spaces), {@code null} - not a point. */
	static int[] point(String s)
	{
		final String[] p = s.trim().split("[,\\s]+");
		if (p.length != 3)
		{
			return null;
		}
		try
		{
			return new int[]
			{
				Integer.parseInt(p[0]),
				Integer.parseInt(p[1]),
				Integer.parseInt(p[2])
			};
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	// ---------------------------------------------------------------- the quest engine asks

	/** Pure: the step of the plan with the correction over it. */
	static AiQuestPlan.Step merge(AiQuestPlan.Step base, Fix f)
	{
		final List<AiQuestPlan.Need> items = new ArrayList<>();
		for (int[] i : f.items())
		{
			final AiKb.Item known = AiKb.getItem(i[0]);
			items.add(new AiQuestPlan.Need(i[0], i[1], known == null ? "#" + i[0] : known.name()));
		}
		int[][] spots = f.spots();
		if ((spots.length == 0) && !f.mobs().isEmpty())
		{
			final List<int[]> found = new ArrayList<>();
			for (int mob : f.mobs())
			{
				found.addAll(Arrays.asList(AiKb.spawnsOf(mob)));
			}
			spots = found.toArray(new int[0][]);
		}
		final boolean own = !f.items().isEmpty() || !f.mobs().isEmpty();
		return new AiQuestPlan.Step(f.cond(), !f.kind().isEmpty() ? f.kind() : base == null ? "ask" : base.kind(), f.npc() > 0 ? f.npc() : base == null ? 0 : base.npc(), f.at() != null ? f.at() : f.npc() > 0 ? place(f.npc()) : base == null ? null : base.xyz(), //
			f.items().isEmpty() ? base == null ? List.of() : base.items() : List.copyOf(items), f.mobs().isEmpty() ? base == null ? Set.of() : base.mobs() : f.mobs(), spots.length > 0 ? spots : base == null ? new int[0][] : base.spots(), //
			!f.text().isEmpty() ? f.text() : base == null ? "" : base.title(), base == null ? 0 : base.mobMax(), own || (base == null) ? List.of() : base.picks());
	}

	private static int[] place(int npc)
	{
		final int[][] at = AiKb.spawnsOf(npc);
		return at.length == 0 ? null : new int[]
		{
			at[0][0],
			at[0][1],
			at[0][2]
		};
	}

	/** The correction this bot walks by at this cond, {@code null} - the plan as it is. */
	static Fix fix(String bot, int quest, int cond)
	{
		load();
		final Guide g = _live.get(quest);
		return (g == null) || !serves(g, bot) ? null : g.fixes.get(cond);
	}

	private static boolean serves(Guide g, String bot)
	{
		if (AiQuestLab.is(bot))
		{
			return g.state != State.REJECTED;
		}
		if (g.state == State.APPROVED)
		{
			return true;
		}
		if (g.state != State.TRIAL)
		{
			return false;
		}
		synchronized (GUIDES)
		{
			// Whoever stands at this quest first may try it: the trial does not wait for a bot named beforehand.
			return g.trial.contains(bot.toLowerCase(Locale.ROOT)) || ((g.trial.size() < TRIAL_BOTS) && g.trial.add(bot.toLowerCase(Locale.ROOT)));
		}
	}

	/** The plan's step for this bot. */
	static AiQuestPlan.Step step(String bot, AiQuestPlan.Plan plan, int cond)
	{
		final Fix f = fix(bot, plan.id(), cond);
		return f == null ? plan.step(cond) : merge(plan.step(cond), f);
	}

	/** Pure: the link of the page the correction names, {@code null} - none of them is there. {@code links}: [event, label]. */
	static String button(Fix f, List<String[]> links, Set<String> seen)
	{
		if (f == null)
		{
			return null;
		}
		for (String want : f.buttons())
		{
			for (String[] link : links)
			{
				if (!seen.contains(link[0]) && (link[0].equalsIgnoreCase(want) || link[1].toLowerCase(Locale.ROOT).contains(want.toLowerCase(Locale.ROOT))))
				{
					return link[0];
				}
			}
		}
		return null;
	}

	/** A bot went on from the cond (AiQuest): a corrected step that worked is proven. */
	static void passed(String bot, int quest, int cond)
	{
		if ((fix(bot, quest, cond) == null) || AiQuestLab.is(bot))
		{
			return;
		}
		String news = null;
		synchronized (GUIDES)
		{
			final Guide g = GUIDES.get(quest);
			if (g == null)
			{
				return;
			}
			g.passed++;
			g.proven.add(cond);
			if ((g.state == State.TRIAL) && g.proven.containsAll(g.fixes.keySet()))
			{
				g.state = State.READY;
				g.trial.clear();
				news = "гайд по квесту «" + g.name + "» проверен живым ботом - ждёт одобрения на странице настроек ИИ";
			}
			publish();
			save();
		}
		AiTutor.journal(bot, AiTutor.Topic.QUEST, news != null ? news : "прошёл исправленный шаг " + cond + " квеста #" + quest);
	}

	/** A bot did not pass the corrected step (AiQuest, the timeout). */
	static void failed(String bot, int quest, int cond, String why)
	{
		if ((fix(bot, quest, cond) == null) || AiQuestLab.is(bot))
		{
			return;
		}
		String news = null;
		synchronized (GUIDES)
		{
			final Guide g = GUIDES.get(quest);
			if (g == null)
			{
				return;
			}
			g.failed++;
			g.lastFail = AiChronicle.cut("шаг " + cond + ": " + why, 200);
			if (((g.state == State.TRIAL) && (g.failed >= TRIAL_FAILS)) || ((g.state == State.APPROVED) && (g.failed >= SPOILT) && (g.passed == 0)))
			{
				g.state = State.DRAFT;
				g.trial.clear();
				news = "гайд по квесту «" + g.name + "» не помог живым ботам (" + g.lastFail + ") - вернул в работу";
			}
			publish();
			save();
		}
		if (news != null)
		{
			AiTutor.journal(bot, AiTutor.Topic.QUEST, news);
		}
	}

	// ---------------------------------------------------------------- the agent writes

	/** The guide of a quest as it is now, {@code null} - none. */
	static Guide guide(int quest)
	{
		load();
		synchronized (GUIDES)
		{
			return GUIDES.get(quest);
		}
	}

	/** The agent corrects a step; the test character walks by it at once. */
	static void put(int quest, String name, Fix f)
	{
		load();
		synchronized (GUIDES)
		{
			final Guide g = GUIDES.computeIfAbsent(quest, Guide::new);
			g.name = name;
			final Map<Integer, Fix> next = new TreeMap<>(g.fixes);
			next.put(f.cond(), f);
			g.fixes = Map.copyOf(next);
			g.state = State.DRAFT; // A changed guide is not the one the owner has approved.
			g.trial.clear();
			g.at = System.currentTimeMillis();
			publish();
			save();
		}
	}

	/** The agent has walked the quest to its end by the corrections: the live bots try. No corrections - there is nothing to try. */
	static boolean trial(int quest, String text)
	{
		load();
		synchronized (GUIDES)
		{
			final Guide g = GUIDES.get(quest);
			if (g == null)
			{
				return false;
			}
			g.text = AiChronicle.cut(text, 3000);
			if (g.fixes.isEmpty())
			{
				save();
				return false;
			}
			g.state = State.TRIAL;
			g.trial.clear();
			g.proven.clear();
			g.passed = 0;
			g.failed = 0;
			publish();
			save();
			return true;
		}
	}

	/** One more try of the agent at this quest is counted. @return the tries so far */
	static int tried(int quest, String name, String text)
	{
		load();
		synchronized (GUIDES)
		{
			final Guide g = GUIDES.computeIfAbsent(quest, Guide::new);
			g.name = name;
			g.tries++;
			g.at = System.currentTimeMillis();
			if (!text.isBlank())
			{
				g.text = AiChronicle.cut(text, 3000);
			}
			save();
			return g.tries;
		}
	}

	// ---------------------------------------------------------------- raids

	/** The tactic a raid of the clan uses: the leader-agent's own draft for its raid, an approved one for everybody; {@code null} - none. */
	static Tactic tactic(int boss)
	{
		load();
		final Tactic t = _tactics.get(boss);
		return (t != null) && (t.state() == State.APPROVED) ? t : null;
	}

	static Tactic known(int boss)
	{
		load();
		return _tactics.get(boss);
	}

	/** The tactic after a fight; one that has won waits for the owner's approval. */
	static void keep(Tactic t, boolean won)
	{
		load();
		synchronized (GUIDES)
		{
			final Tactic was = TACTICS.get(t.boss());
			final State state = (was != null) && (was.state() == State.APPROVED || was.state() == State.REJECTED) ? was.state() : won ? State.READY : was != null ? was.state() : State.DRAFT;
			// What the owner has approved or what has won once is not written over by a try he has not seen: only counted.
			final Tactic of = (was != null) && ((was.state() == State.APPROVED) || ((was.state() == State.READY) && !won)) ? was : t;
			TACTICS.put(t.boss(), new Tactic(t.boss(), t.name(), state, of.far(), of.melee(), of.focus(), of.rebuff(), of.heal(), AiChronicle.cut(of.text(), 1500), (was == null ? 0 : was.tries()) + 1, (was == null ? 0 : was.wins()) + (won ? 1 : 0), System.currentTimeMillis()));
			publish();
			save();
		}
	}

	// ---------------------------------------------------------------- the settings page

	/** The owner's word. {@code kind} quest / raid; {@code word} approve / reject / again. @return why not (Russian), {@code null} - done */
	static String decide(String kind, int id, String word)
	{
		load();
		synchronized (GUIDES)
		{
			final State to = switch (word == null ? "" : word)
			{
				case "approve" -> State.APPROVED;
				case "reject" -> State.REJECTED;
				case "again" -> State.DRAFT;
				default -> null;
			};
			if (to == null)
			{
				return "нужно approve, reject или again";
			}
			if ("raid".equals(kind))
			{
				final Tactic t = TACTICS.get(id);
				if (t == null)
				{
					return "нет тактики на босса " + id;
				}
				TACTICS.put(id, new Tactic(t.boss(), t.name(), to, t.far(), t.melee(), t.focus(), t.rebuff(), t.heal(), t.text(), t.tries(), t.wins(), t.at()));
			}
			else
			{
				final Guide g = GUIDES.get(id);
				if (g == null)
				{
					return "нет гайда по квесту " + id;
				}
				if ((to == State.APPROVED) && g.fixes.isEmpty())
				{
					return "в гайде нет ни одной правки шагов - применять нечего";
				}
				g.state = to;
				g.trial.clear();
				g.passed = 0;
				g.failed = 0;
				g.tries = to == State.DRAFT ? 0 : g.tries;
			}
			publish();
			save();
		}
		LOGGER.info("AiAgentGuides: the owner's word \"" + word + "\" about " + kind + " " + id + ".");
		return null;
	}

	/** Rows of the page. */
	static List<Map<String, Object>> rows()
	{
		load();
		final List<Map<String, Object>> out = new ArrayList<>();
		synchronized (GUIDES)
		{
			for (Guide g : GUIDES.values())
			{
				final Map<String, Object> m = new LinkedHashMap<>();
				m.put("kind", "quest");
				m.put("id", g.quest);
				m.put("name", g.name);
				m.put("state", g.state.name());
				m.put("words", g.state.words);
				m.put("text", g.text);
				m.put("steps", g.fixes.values().stream().map(AiAgentGuides::words).toList());
				m.put("passed", g.passed);
				m.put("failed", g.failed);
				m.put("tries", g.tries);
				m.put("lastFail", g.lastFail);
				out.add(m);
			}
			for (Tactic t : TACTICS.values())
			{
				final Map<String, Object> m = new LinkedHashMap<>();
				m.put("kind", "raid");
				m.put("id", t.boss());
				m.put("name", t.name());
				m.put("state", t.state().name());
				m.put("words", t.state().words);
				m.put("text", t.text());
				m.put("steps", List.of(words(t)));
				m.put("passed", t.wins());
				m.put("failed", t.tries() - t.wins());
				m.put("tries", t.tries());
				m.put("lastFail", "");
				out.add(m);
			}
		}
		return out;
	}

	static String words(Fix f)
	{
		final StringBuilder sb = new StringBuilder("шаг ").append(f.cond()).append(":");
		sb.append(f.kind().isEmpty() ? "" : " do=" + f.kind()).append(f.npc() > 0 ? " npc=" + f.npc() : "").append(f.at() != null ? " at=" + f.at()[0] + "," + f.at()[1] + "," + f.at()[2] : "");
		sb.append(f.mobs().isEmpty() ? "" : " mobs=" + f.mobs()).append(f.items().isEmpty() ? "" : " items=" + f.items().stream().map(i -> i[0] + ":" + i[1]).toList());
		sb.append(f.spots().length == 0 ? "" : " мест " + f.spots().length).append(f.equip() > 0 ? " equip=" + f.equip() : "").append(f.buttons().isEmpty() ? "" : " buttons=" + f.buttons()).append(f.run().isEmpty() ? "" : " run=" + f.run());
		return sb.append(f.text().isEmpty() ? "" : " - " + f.text()).toString();
	}

	static String words(Tactic t)
	{
		return "дальние и хилы не ближе " + t.far() + ", ближний бой: " + (t.melee().isEmpty() ? "как решит код" : t.melee()) + ", бить: " + (t.focus().isEmpty() ? "как решит код" : t.focus()) + ", перебаф: " + (t.rebuff().isEmpty() ? "как решит код" : t.rebuff()) + ", лечить ниже " + t.heal() + "%";
	}

	// ---------------------------------------------------------------- the file

	/** Under the monitor of GUIDES: the maps the ticks of the bots read. */
	private static void publish()
	{
		final Map<Integer, Guide> live = new TreeMap<>();
		GUIDES.forEach((id, g) ->
		{
			if (!g.fixes.isEmpty())
			{
				live.put(id, g);
			}
		});
		_live = Map.copyOf(live);
		_tactics = Map.copyOf(TACTICS);
	}

	static void forgetLoaded()
	{
		synchronized (GUIDES)
		{
			GUIDES.clear();
			TACTICS.clear();
			_frozen = false;
			_loaded = false;
			publish();
		}
	}

	private static void load()
	{
		if (_loaded)
		{
			return;
		}
		synchronized (GUIDES)
		{
			if (_loaded)
			{
				return;
			}
			try
			{
				if (Files.exists(file))
				{
					read(AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8)));
				}
			}
			catch (IOException | IllegalArgumentException e)
			{
				LOGGER.log(Level.WARNING, "AiAgentGuides: " + file + " was not read - put aside", e);
				GUIDES.clear();
				TACTICS.clear();
				try
				{
					Files.move(file, file.resolveSibling(file.getFileName() + ".bad-" + System.currentTimeMillis()));
				}
				catch (IOException e2)
				{
					_frozen = true;
				}
			}
			publish();
			_loaded = true;
		}
	}

	private static void read(Object root)
	{
		if (AiData.getInt(root, "format") > FORMAT)
		{
			LOGGER.warning("AiAgentGuides: " + file + " has a newer format - not read and not written over.");
			_frozen = true;
			return;
		}
		for (Object o : AiData.getList(root, "quests"))
		{
			final Guide g = new Guide(AiData.getInt(o, "quest"));
			g.name = AiData.getString(o, "name", "");
			g.state = state(AiData.getString(o, "state", ""));
			g.text = AiData.getString(o, "text", "");
			g.tries = AiData.getInt(o, "tries");
			g.passed = AiData.getInt(o, "passed");
			g.failed = AiData.getInt(o, "failed");
			g.lastFail = AiData.getString(o, "lastFail", "");
			g.at = (long) AiData.getDouble(o, "at");
			AiQuestPlan.ints(AiData.getList(o, "proven")).forEach(g.proven::add);
			AiData.getList(o, "trial").forEach(t -> g.trial.add(String.valueOf(t)));
			final Map<Integer, Fix> fixes = new TreeMap<>();
			for (Object f : AiData.getList(o, "fixes"))
			{
				final List<int[]> items = new ArrayList<>();
				AiData.getList(f, "items").forEach(i -> items.add(AiQuestPlan.toArray(AiQuestPlan.ints((List<?>) i))));
				final List<int[]> spots = new ArrayList<>();
				AiData.getList(f, "spots").forEach(s -> spots.add(AiQuestPlan.toArray(AiQuestPlan.ints((List<?>) s))));
				final int[] at = AiQuestPlan.toArray(AiQuestPlan.ints(AiData.getList(f, "at")));
				final int cond = AiData.getInt(f, "cond");
				fixes.put(cond, new Fix(cond, AiData.getString(f, "kind", ""), AiData.getInt(f, "npc"), at.length == 3 ? at : null, List.copyOf(items), Set.copyOf(AiQuestPlan.ints(AiData.getList(f, "mobs"))), spots.toArray(new int[0][]), AiData.getInt(f, "equip"), //
					AiData.getList(f, "buttons").stream().map(String::valueOf).toList(), AiData.getList(f, "run").stream().map(String::valueOf).toList(), AiData.getString(f, "text", "")));
			}
			g.fixes = Map.copyOf(fixes);
			GUIDES.put(g.quest, g);
		}
		for (Object o : AiData.getList(root, "raids"))
		{
			final int boss = AiData.getInt(o, "boss");
			TACTICS.put(boss, new Tactic(boss, AiData.getString(o, "name", ""), state(AiData.getString(o, "state", "")), AiData.getInt(o, "far"), AiData.getString(o, "melee", ""), AiData.getString(o, "focus", ""), AiData.getString(o, "rebuff", ""), AiData.getInt(o, "heal"), //
				AiData.getString(o, "text", ""), AiData.getInt(o, "tries"), AiData.getInt(o, "wins"), (long) AiData.getDouble(o, "at")));
		}
	}

	private static State state(String name)
	{
		for (State s : State.values())
		{
			if (s.name().equals(name))
			{
				return s;
			}
		}
		return State.DRAFT;
	}

	/** Under the monitor of GUIDES. */
	private static void save()
	{
		if (_frozen)
		{
			return;
		}
		final List<Object> quests = new ArrayList<>();
		for (Guide g : GUIDES.values())
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("quest", g.quest);
			m.put("name", g.name);
			m.put("state", g.state.name());
			m.put("text", g.text);
			m.put("tries", g.tries);
			m.put("passed", g.passed);
			m.put("failed", g.failed);
			m.put("lastFail", g.lastFail);
			m.put("at", g.at);
			m.put("proven", new ArrayList<>(g.proven));
			m.put("trial", new ArrayList<>(g.trial));
			final List<Object> fixes = new ArrayList<>();
			for (Fix f : new TreeMap<>(g.fixes).values())
			{
				final Map<String, Object> x = new LinkedHashMap<>();
				x.put("cond", f.cond());
				x.put("kind", f.kind());
				x.put("npc", f.npc());
				x.put("at", list(f.at()));
				x.put("items", f.items().stream().map(AiAgentGuides::list).toList());
				x.put("mobs", new ArrayList<>(f.mobs()));
				x.put("spots", Arrays.stream(f.spots()).map(AiAgentGuides::list).toList());
				x.put("equip", f.equip());
				x.put("buttons", f.buttons());
				x.put("run", f.run());
				x.put("text", f.text());
				fixes.add(x);
			}
			m.put("fixes", fixes);
			quests.add(m);
		}
		final List<Object> raids = new ArrayList<>();
		for (Tactic t : TACTICS.values())
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("boss", t.boss());
			m.put("name", t.name());
			m.put("state", t.state().name());
			m.put("far", t.far());
			m.put("melee", t.melee());
			m.put("focus", t.focus());
			m.put("rebuff", t.rebuff());
			m.put("heal", t.heal());
			m.put("text", t.text());
			m.put("tries", t.tries());
			m.put("wins", t.wins());
			m.put("at", t.at());
			raids.add(m);
		}
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("format", FORMAT);
		root.put("quests", quests);
		root.put("raids", raids);
		AiLearned.write(file, root); // The temp file moved over.
	}

	private static List<Integer> list(int[] a)
	{
		return a == null ? List.of() : Arrays.stream(a).boxed().toList();
	}
}
