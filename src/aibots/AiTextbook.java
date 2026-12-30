/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1005 (owner's quiz 28.12: "a textbook with a button"): how what the labs learned gets to the live bots.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The textbook: the rules of the Seven Signs dungeons (numbers) and the starting plans against raid bosses, each in two copies.
 * <ul>
 * <li>The <b>draft</b> is what the labs work by: the dungeon lab reads its numbers from it (AiDungeonLabTactic), the page
 * "Textbook" edits it, a clan that beat a boss leaves its plan in it (AiRaidReview).</li>
 * <li>The <b>released</b> copy is what the live bots go by (AiSignsTactic, AiRaidReview.plan). Nothing gets into it by itself:
 * the owner presses "release to the bots" ({@link #release}) - the draft is copied over it and the version grows by one.</li>
 * </ul>
 * So a try in a lab never changes the world, and the owner decides when a lesson is ready for everybody. A server with no file
 * starts with the defaults below in both copies - what the dungeon lab had learned by 28.12 and the owner's answers of that day
 * (ADR-1001, ADR-1005), version 1.
 * <p>
 * The file - {@code data/aibots/textbook.json} (setup step 23: the roads - the owner's knowledge, it names no character).
 * <p>
 * Logic file (CLAUDE.md 2.3): JDK only.
 */
final class AiTextbook
{
	private static final Logger LOGGER = Logger.getLogger(AiTextbook.class.getName());
	static final Path FILE = Path.of("data", "aibots", "textbook.json");

	/** A number of the dungeon rules: its default and the least and the most the page may set. */
	record Key(int def, int min, int max)
	{
	}

	/** The dungeon rules, in the order of the page. The first eight are the lab's (ADR-1001), the rest - the live outings (ADR-1005). */
	static final Map<String, Key> KEYS = keys();

	private static Map<String, Key> keys()
	{
		final Map<String, Key> m = new LinkedHashMap<>();
		m.put("corridorMax", new Key(AiDungeonLabTactic.CORRIDOR_MAX, 1, 9)); // The biggest group that pulls to a corridor; a bigger one clears the room where it stands.
		m.put("pack1", new Key(1, 1, 3)); // Monsters of one pull: alone.
		m.put("pack2", new Key(2, 1, 4)); // Two or three.
		m.put("pack4", new Key(3, 1, 6)); // Four or five.
		m.put("pack6", new Key(4, 1, 8)); // Six and more.
		m.put("levelBelow", new Key(AiDungeonLabTactic.LEVEL_BELOW, 0, 10)); // Monsters from this many levels below the group...
		m.put("levelAbove", new Key(AiDungeonLabTactic.LEVEL_ABOVE, 0, 6)); // ...to this many above it,
		m.put("levelAboveBig", new Key(AiDungeonLabTactic.LEVEL_ABOVE_BIG, 0, 8)); // this many above for a group that does not pull.
		m.put("pullerHp", new Key(AiDungeonLabTactic.PULLER_HP, 10, 90)); // The puller takes the next pull from this HP, percent.
		m.put("healerMp", new Key(AiDungeonLabTactic.HEALER_MP, 5, 90)); // The healer's mana the group waits for, percent.
		m.put("soloAbove", new Key(5, 0, 8)); // Owner 28.12: a strong melee class in the set of its grade stands alone against monsters up to this many levels above it.
		m.put("soloMageBelow", new Key(3, 0, 10)); // A mage alone - only where the monsters are this many levels below it,
		m.put("soloMageOneIn", new Key(4, 1, 10)); // and only one time of this many ("mages can too, but less often").
		m.put("soloFailMin", new Key(10, 1, 60)); // Dead or fled alone sooner than this many minutes inside - it did not manage: help is called next time.
		m.put("quotaMin", new Key(30, 0, 600)); // Owner 28.12: a bot is in the dungeons from this many minutes a day...
		m.put("quotaMax", new Key(180, 0, 600)); // ...to this many - every bot its own number, another one every day.
		m.put("outingMin", new Key(30, 10, 180)); // One outing lasts from this many minutes...
		m.put("outingMax", new Key(60, 10, 240)); // ...to this many,
		m.put("gapMin", new Key(30, 5, 240)); // and this many minutes pass before the next one ("not there all the time").
		return java.util.Collections.unmodifiableMap(m);
	}

	/** A copy of the dungeon rules. */
	record Rules(Map<String, Integer> values)
	{
		int of(String key)
		{
			final Integer v = values.get(key);
			return v != null ? v : KEYS.get(key).def();
		}
	}

	/**
	 * The starting plan against a raid boss - the numbers of AiRaidReview.Plan and where it came from.
	 * @param from "the win of clan X", "the page" - a few words for the owner
	 */
	record Raid(int healers, int tanks, int waitMs, int manaPct, int retreatDead, int margin, boolean bossFirst, String from)
	{
	}

	private static volatile Path _file = FILE;
	private static boolean _loaded;
	private static int _version = 1;
	private static long _at;
	private static final Map<String, Integer> DRAFT = new LinkedHashMap<>();
	private static final Map<String, Integer> RELEASED = new LinkedHashMap<>();
	private static final Map<Integer, Raid> RAID_DRAFT = new TreeMap<>();
	private static final Map<Integer, Raid> RAID_RELEASED = new TreeMap<>();
	/**
	 * Owner 29.12 (third look: "the plans the clans won with are the main ones; when every such plan fails for a crew, it takes the
	 * plan written by hand"): the plans the owner wrote on the page - a win of a clan never replaces one of them.
	 */
	private static final Map<Integer, Raid> HAND_DRAFT = new TreeMap<>();
	private static final Map<Integer, Raid> HAND_RELEASED = new TreeMap<>();
	private static volatile Rules _lab = new Rules(Map.of());
	private static volatile Rules _live = new Rules(Map.of());

	private AiTextbook()
	{
	}

	/** The harness: another file, read anew. */
	static synchronized void use(Path file)
	{
		_file = file;
		_loaded = false;
	}

	/** The rules the labs work by. */
	static Rules lab()
	{
		load();
		return _lab;
	}

	/** The rules the live bots go by. */
	static Rules live()
	{
		load();
		return _live;
	}

	static synchronized int version()
	{
		load();
		return _version;
	}

	/** Is anything in the draft that the bots do not have yet? */
	static synchronized boolean pending()
	{
		load();
		return differs();
	}

	private static boolean differs()
	{
		return !DRAFT.equals(RELEASED) || !RAID_DRAFT.equals(RAID_RELEASED) || !HAND_DRAFT.equals(HAND_RELEASED);
	}

	/**
	 * A number of the draft is set (the page, the lab).
	 * @return {@code null}, or why not (English)
	 */
	static synchronized String set(String key, int value)
	{
		load();
		final String out = bounds(key, value);
		if (out != null)
		{
			return out;
		}
		if (pairBroken(key, value, "quotaMin", "quotaMax") || pairBroken(key, value, "outingMin", "outingMax"))
		{
			return key + ": the least is over the most";
		}
		DRAFT.put(key, value);
		publish();
		save();
		return null;
	}

	/** The pairs "the least - the most" of the rules. */
	private static final String[][] PAIRS =
	{
		{
			"quotaMin",
			"quotaMax"
		},
		{
			"outingMin",
			"outingMax"
		}
	};
	/** The last write of the file failed (the page is told). */
	private static boolean _unsaved;

	/** Is the number a rule and within its bounds: {@code null}, or why not. */
	private static String bounds(String key, int value)
	{
		final Key k = KEYS.get(key);
		return k == null ? "no such rule: " + key : (value < k.min()) || (value > k.max()) ? key + " is " + k.min() + ".." + k.max() : null;
	}

	private static String raidBounds(int bossId, Raid plan)
	{
		return bossId <= 0 ? "no boss" : (plan.healers() < 1) || (plan.healers() > 3) || (plan.tanks() < 1) || (plan.tanks() > 2) || (plan.waitMs() < 4000) || (plan.waitMs() > 13_000) || (plan.manaPct() < 0) || (plan.manaPct() > 100) || (plan.retreatDead() < 0) || (plan.retreatDead() > 40) || (plan.margin() < 0) || (plan.margin() > 4) ? "the plan is out of the bounds of a raid plan" : null;
	}

	private static boolean pairBroken(String key, int value, String least, String most)
	{
		final int lo = key.equals(least) ? value : DRAFT.getOrDefault(least, KEYS.get(least).def());
		final int hi = key.equals(most) ? value : DRAFT.getOrDefault(most, KEYS.get(most).def());
		return (key.equals(least) || key.equals(most)) && (lo > hi);
	}

	/** The starting plan of the draft against a boss ({@code null} - none). */
	static synchronized Raid raidDraft(int bossId)
	{
		load();
		return RAID_DRAFT.get(bossId);
	}

	/** The starting plan the clans take against a boss they have no lesson of their own for ({@code null} - none: the usual start). */
	static synchronized Raid raid(int bossId)
	{
		load();
		final Raid won = RAID_RELEASED.get(bossId);
		return won != null ? won : HAND_RELEASED.get(bossId); // Owner 29.12: a plan a clan won with goes first; none - the owner's.
	}

	/** The released plan a clan won with ({@code null} - none). */
	static synchronized Raid won(int bossId)
	{
		load();
		return RAID_RELEASED.get(bossId);
	}

	/** The released plan the owner wrote by hand ({@code null} - none): a crew the won plan failed takes it (AiRaidReview.finish). */
	static synchronized Raid hand(int bossId)
	{
		load();
		return HAND_RELEASED.get(bossId);
	}

	/** The owner's plan in the draft ({@code null} - none). */
	static synchronized Raid handDraft(int bossId)
	{
		load();
		return HAND_DRAFT.get(bossId);
	}

	/**
	 * The owner's plan is put into the draft (the page); {@code null} takes it out.
	 * @return {@code null}, or why not (English)
	 */
	static synchronized String setHand(int bossId, Raid plan)
	{
		return setPlan(HAND_DRAFT, bossId, plan);
	}

	/**
	 * A plan a clan won with is put into the draft; {@code null} takes it out.
	 * @return {@code null}, or why not (English)
	 */
	static synchronized String setRaid(int bossId, Raid plan)
	{
		return setPlan(RAID_DRAFT, bossId, plan);
	}

	private static String setPlan(Map<Integer, Raid> draft, int bossId, Raid plan)
	{
		load();
		if (bossId <= 0)
		{
			return "no boss";
		}
		if (plan == null)
		{
			draft.remove(bossId);
		}
		else
		{
			if (raidBounds(bossId, plan) != null)
			{
				return raidBounds(bossId, plan);
			}
			draft.put(bossId, new Raid(plan.healers(), plan.tanks(), plan.waitMs(), plan.manaPct(), plan.retreatDead(), plan.margin(), plan.bossFirst(), cut(plan.from())));
		}
		save();
		return null;
	}

	/**
	 * The owner's button "release to the bots": the draft becomes what the live bots go by.
	 * @return the new version; the old one - nothing was pending
	 */
	static synchronized int release(long now)
	{
		load();
		if (!differs())
		{
			if (_unsaved)
			{
				save(); // The review of 29.12 (third look): the last release did not reach the disk - the button writes it again.
			}
			return _version;
		}
		RELEASED.clear();
		RELEASED.putAll(DRAFT);
		RAID_RELEASED.clear();
		RAID_RELEASED.putAll(RAID_DRAFT);
		HAND_RELEASED.clear();
		HAND_RELEASED.putAll(HAND_DRAFT);
		_version++;
		_at = now;
		publish();
		save();
		LOGGER.info("AiTextbook: version " + _version + " is released to the bots - " + RELEASED.size() + " dungeon number(s) set by the owner, " + RAID_RELEASED.size() + " raid plan(s) of the clans, " + HAND_RELEASED.size() + " of the owner.");
		return _version;
	}

	/** The draft goes back to what the bots have (a try in a lab that did not work). */
	static synchronized void revert()
	{
		load();
		DRAFT.clear();
		DRAFT.putAll(RELEASED);
		RAID_DRAFT.clear();
		RAID_DRAFT.putAll(RAID_RELEASED);
		HAND_DRAFT.clear();
		HAND_DRAFT.putAll(HAND_RELEASED);
		publish();
		save();
	}

	private static void publish()
	{
		_lab = new Rules(Map.copyOf(DRAFT));
		_live = new Rules(Map.copyOf(RELEASED));
	}

	private static String cut(String s)
	{
		final String t = s == null ? "" : s.replaceAll("[\\p{Cntrl}\"\\\\]", " ").trim();
		return t.length() > 80 ? t.substring(0, 80) : t;
	}

	// ---------------------------------------------------------------- the file and the page

	/** The state for the page and the file: the version, the keys with their bounds, both copies. */
	static synchronized String json()
	{
		load();
		final StringBuilder sb = new StringBuilder("{\"format\":1,\"version\":").append(_version).append(",\"at\":").append(_at).append(",\"pending\":").append(differs());
		sb.append(",\n\"keys\":[");
		boolean first = true;
		for (Map.Entry<String, Key> e : KEYS.entrySet())
		{
			final Key k = e.getValue();
			sb.append(first ? "" : ",").append("{\"key\":\"").append(e.getKey()).append("\",\"def\":").append(k.def()).append(",\"min\":").append(k.min()).append(",\"max\":").append(k.max());
			sb.append(",\"draft\":").append(DRAFT.getOrDefault(e.getKey(), k.def())).append(",\"released\":").append(RELEASED.getOrDefault(e.getKey(), k.def())).append('}');
			first = false;
		}
		sb.append("],\n\"dungeon\":{\"draft\":").append(numbers(DRAFT)).append(",\"released\":").append(numbers(RELEASED)).append('}');
		sb.append(",\n\"raid\":{\"draft\":").append(raids(RAID_DRAFT)).append(",\"released\":").append(raids(RAID_RELEASED)).append('}');
		sb.append(",\n\"hand\":{\"draft\":").append(raids(HAND_DRAFT)).append(",\"released\":").append(raids(HAND_RELEASED)).append("}}\n");
		return sb.toString();
	}

	private static String numbers(Map<String, Integer> m)
	{
		final StringBuilder sb = new StringBuilder("{");
		boolean first = true;
		for (Map.Entry<String, Integer> e : m.entrySet())
		{
			sb.append(first ? "" : ",").append('"').append(e.getKey()).append("\":").append(e.getValue());
			first = false;
		}
		return sb.append('}').toString();
	}

	private static String raids(Map<Integer, Raid> m)
	{
		final StringBuilder sb = new StringBuilder("{");
		boolean first = true;
		for (Map.Entry<Integer, Raid> e : m.entrySet())
		{
			final Raid r = e.getValue();
			sb.append(first ? "" : ",").append('"').append(e.getKey()).append("\":{\"healers\":").append(r.healers()).append(",\"tanks\":").append(r.tanks()).append(",\"waitMs\":").append(r.waitMs()).append(",\"manaPct\":").append(r.manaPct());
			sb.append(",\"retreatDead\":").append(r.retreatDead()).append(",\"margin\":").append(r.margin()).append(",\"bossFirst\":").append(r.bossFirst()).append(",\"from\":\"").append(r.from()).append("\"}");
			first = false;
		}
		return sb.append('}').toString();
	}

	/**
	 * The page "Textbook" (POST /api/textbook): {@code {"set":{key:number,...}}} - numbers of the draft; {@code {"raid":{"boss":id,
	 * "healers":n,"tanks":n,"waitSec":n,"manaPct":n,"retreatDead":n,"margin":n,"bossFirst":bool}}} - a starting plan of the draft;
	 * {@code {"raidDrop":id}} - it is taken out; {@code {"release":true}} - the draft goes to the bots; {@code {"revert":true}} - the
	 * draft goes back to what the bots have.
	 * @return the state ({@link #json}) with {@code ok} and, when something was refused, {@code error}
	 */
	static synchronized String post(Object body, long now)
	{
		final StringBuilder error = new StringBuilder();
		if (body instanceof Map<?, ?> m)
		{
			// The review of 29.12 (second look: "a refused request changed a part of the draft, the order of the fields changed the
			// result"): the whole request is checked first, on the numbers as they would be after it; one thing refused - nothing of
			// the request is done.
			load();
			final Map<String, Integer> changes = new LinkedHashMap<>();
			if (m.get("set") instanceof Map<?, ?> set)
			{
				for (Map.Entry<?, ?> e : set.entrySet())
				{
					final String key = String.valueOf(e.getKey());
					final String why = e.getValue() instanceof Number n ? bounds(key, n.intValue()) : key + " is not a number";
					if (why != null)
					{
						error.append(error.length() == 0 ? "" : "; ").append(why);
					}
					else
					{
						changes.put(key, ((Number) e.getValue()).intValue());
					}
				}
				for (String[] pair : PAIRS)
				{
					final int lo = changes.getOrDefault(pair[0], DRAFT.getOrDefault(pair[0], KEYS.get(pair[0]).def()));
					final int hi = changes.getOrDefault(pair[1], DRAFT.getOrDefault(pair[1], KEYS.get(pair[1]).def()));
					if ((changes.containsKey(pair[0]) || changes.containsKey(pair[1])) && (lo > hi))
					{
						error.append(error.length() == 0 ? "" : "; ").append(pair[0]).append(": the least is over the most");
					}
				}
			}
			int boss = 0;
			Raid plan = null;
			if (m.get("raid") instanceof Map<?, ?> r)
			{
				boss = num(r.get("boss"), 0);
				plan = new Raid(num(r.get("healers"), 2), num(r.get("tanks"), 1), num(r.get("waitSec"), 4) * 1000, num(r.get("manaPct"), 90), num(r.get("retreatDead"), 0), num(r.get("margin"), 0), Boolean.TRUE.equals(r.get("bossFirst")), "the page");
				final String why = raidBounds(boss, plan);
				if (why != null)
				{
					error.append(error.length() == 0 ? "" : "; ").append(why);
				}
			}
			// The review of 29.12 (third look): a plan to take out is looked at before anything is changed, like the rest.
			final int drop = m.get("raidDrop") instanceof Number n ? n.intValue() : m.containsKey("raidDrop") ? -1 : 0;
			final int handDrop = m.get("handDrop") instanceof Number n ? n.intValue() : m.containsKey("handDrop") ? -1 : 0;
			if ((drop != 0) && !RAID_DRAFT.containsKey(drop))
			{
				error.append(error.length() == 0 ? "" : "; ").append("no plan of a clan for the boss ").append(drop).append(" in the draft");
			}
			if ((handDrop != 0) && !HAND_DRAFT.containsKey(handDrop))
			{
				error.append(error.length() == 0 ? "" : "; ").append("no plan of the owner for the boss ").append(handDrop).append(" in the draft");
			}
			if (error.length() == 0)
			{
				if (!changes.isEmpty())
				{
					DRAFT.putAll(changes);
					publish();
					save();
				}
				String why = plan == null ? null : setHand(boss, plan); // Owner 29.12: the page writes the owner's plan - the clans' won one stays.
				why = (why == null) && (drop != 0) ? setRaid(drop, null) : why;
				why = (why == null) && (handDrop != 0) ? setHand(handDrop, null) : why;
				if (why != null)
				{
					error.append(why);
				}
				if (Boolean.TRUE.equals(m.get("revert")))
				{
					revert();
				}
				if (Boolean.TRUE.equals(m.get("release")))
				{
					release(now);
				}
				if (_unsaved)
				{
					save(); // Third look: whatever was not written before is written now - the answer is by the result of the write.
				}
				if (_unsaved)
				{
					error.append(error.length() == 0 ? "" : "; ").append("the textbook file was not written - the change lives until the server stops");
				}
			}
		}
		else
		{
			error.append("no request");
		}
		return "{\"ok\":" + (error.length() == 0) + ",\"error\":\"" + cut(error.toString()) + "\"," + json().substring(1);
	}

	private static void save()
	{
		final Path file = _file;
		try
		{
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, json(), StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
			_unsaved = false;
		}
		catch (IOException e)
		{
			_unsaved = true;
			LOGGER.log(Level.WARNING, "AiTextbook: " + file + " was not written - the textbook lives in memory until the next change", e);
		}
	}

	private static synchronized void load()
	{
		if (_loaded)
		{
			return;
		}
		_loaded = true;
		_version = 1;
		_at = 0;
		DRAFT.clear();
		RELEASED.clear();
		RAID_DRAFT.clear();
		RAID_RELEASED.clear();
		HAND_DRAFT.clear();
		HAND_RELEASED.clear();
		_unsaved = false;
		final Path file = _file;
		if (Files.exists(file))
		{
			try
			{
				if (AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8)) instanceof Map<?, ?> root)
				{
					_version = Math.max(1, num(root.get("version"), 1));
					_at = root.get("at") instanceof Number n ? n.longValue() : 0;
					if (root.get("dungeon") instanceof Map<?, ?> d)
					{
						readNumbers(d.get("draft"), DRAFT);
						readNumbers(d.get("released"), RELEASED);
					}
					if (root.get("raid") instanceof Map<?, ?> r)
					{
						readRaids(r.get("draft"), RAID_DRAFT);
						readRaids(r.get("released"), RAID_RELEASED);
					}
					if (root.get("hand") instanceof Map<?, ?> h)
					{
						readRaids(h.get("draft"), HAND_DRAFT);
						readRaids(h.get("released"), HAND_RELEASED);
					}
				}
				else
				{
					LOGGER.warning("AiTextbook: " + file + " is not a textbook - the defaults are used.");
					AiLateWrite.aside(file); // The review of 29.12 (third look): the unread file goes aside as .bad - the next write does not wipe what a hand may still mend.
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiTextbook: " + file + " was not read - the defaults are used", e);
				AiLateWrite.aside(file); // The review of 29.12 (third look): the unread file goes aside as .bad - the next write does not wipe what a hand may still mend.
			}
		}
		publish();
	}

	private static int num(Object o, int def)
	{
		return o instanceof Number n ? n.intValue() : def;
	}

	private static void readNumbers(Object o, Map<String, Integer> into)
	{
		if (!(o instanceof Map<?, ?> m))
		{
			return;
		}
		for (Map.Entry<String, Key> e : KEYS.entrySet())
		{
			if (m.get(e.getKey()) instanceof Number n)
			{
				into.put(e.getKey(), Math.max(e.getValue().min(), Math.min(e.getValue().max(), n.intValue()))); // A number out of its bounds (edited by hand) is brought into them.
			}
		}
	}

	private static void readRaids(Object o, Map<Integer, Raid> into)
	{
		if (!(o instanceof Map<?, ?> m))
		{
			return;
		}
		for (Map.Entry<?, ?> e : m.entrySet())
		{
			if (!(e.getValue() instanceof Map<?, ?> r))
			{
				continue;
			}
			try
			{
				into.put(Integer.parseInt(String.valueOf(e.getKey())), new Raid(clamp(num(r.get("healers"), 2), 1, 3), clamp(num(r.get("tanks"), 1), 1, 2), clamp(num(r.get("waitMs"), 4000), 4000, 13_000), clamp(num(r.get("manaPct"), 90), 0, 100), clamp(num(r.get("retreatDead"), 0), 0, 40), clamp(num(r.get("margin"), 0), 0, 4), Boolean.TRUE.equals(r.get("bossFirst")), cut(r.get("from") == null ? "" : String.valueOf(r.get("from")))));
			}
			catch (NumberFormatException ex)
			{
				// A key that is no boss id: skipped.
			}
		}
	}

	private static int clamp(int v, int min, int max)
	{
		return Math.max(min, Math.min(max, v));
	}
}
