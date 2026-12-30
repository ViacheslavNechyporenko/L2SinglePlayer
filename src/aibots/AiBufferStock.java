/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1004 (owner 28.12: "a buffer on the server by the principle of the GM shop: switched on and off, a page where I say which buffs
 * it gives, which of them the bots may take; hero buffs - a category that is off by default").
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The owner's stock of the NPC buffer (the project's own NPC 50104, its window is made here): what the page "Buffer" saved to
 * {@code data\aibots\buffer.json} - the level the buffer casts ({@code tier}: 1, 2 or 0 - the highest), the price of a full set of
 * {@value #SLOTS} buffs for each of the three, every category on / off and "for the bots", every buff on / off, "for the bots", its
 * own price (-1 - by the level) and its own level (0 - the buffer's). With no file the stock is {@link #defaults}: everything on and
 * for the bots but the hero buffs, the highest level, a full set for 350 000 adena (owner 28.12).
 * <p>
 * The price is paid in {@code currency} (an item id, adena by default) for every buff the NPC casts - a single one and a full set,
 * a player's and a bot's alike.
 * <p>
 * Logic file (CLAUDE.md 2.3): JDK only. The world (the NPC, the payment, the page's JSON) - {@link AiBufferBody}.
 */
final class AiBufferStock
{
	private static final Logger LOGGER = Logger.getLogger(AiBufferStock.class.getName());

	/** The file (the harness points it into its own folder). */
	static volatile Path _file = Path.of("data", "aibots", "buffer.json");
	static final int FORMAT = 1;
	static final long PRICE_MAX = 2_000_000_000L;
	static final int LEVEL_MAX = 200;
	/**
	 * The buff places of a character: the core's MaxBuffAmount, songs and dances count too (the review of 28.12; the owner's "24" of
	 * 28.12 did not fit - the buffs over 20 pushed the first ones out). A full set and a scheme hold this many; the price of one
	 * buff is the price of the full set by this.
	 */
	static final int SLOTS = 20;
	/**
	 * Owner 28.12 ("they may buy every buff one by one, and the whole set at once too"): a bot takes the full set in one go when it
	 * lacks at least {@value #SET_FROM} buffs of its profession and wears at most {@value #SET_WORN_MAX} (the set would push more
	 * than that out); else - the buffs it lacks, one by one.
	 */
	static final int SET_FROM = 8;
	static final int SET_WORN_MAX = 4;
	/** The tier "the highest level". */
	static final int TIER_MAX = 0;
	/** Owner 28.12: a full set costs 100 000 at level 1, 240 000 at level 2, 350 000 at the highest - until the page says otherwise. */
	static final Map<Integer, Long> SET_PRICES = Map.of(1, 100_000L, 2, 240_000L, TIER_MAX, 350_000L);
	static final int ADENA = 57;
	/** Owner 28.12 ("make the saved schemes of a player"): a player keeps this many schemes of up to {@value #SLOTS} buffs each. */
	static final int SCHEMES_MAX = 4;
	static final int SCHEME_NAME_MAX = 12;
	/** The bypass of the NPC window: the script LiveServer hands "buffer ..." to the body (talk). */
	static final String BYPASS = "bypass -h Script LiveServer buffer ";

	/** A category of the page: {@code type} - its name in the NPC window (the core's SchemeBufferSkills.xml), {@code on} - its state with no file. */
	record Category(String id, String ru, String type, boolean on, List<Integer> skills)
	{
	}

	record Flag(boolean on, boolean bots)
	{
	}

	/** One buff of the stock: {@code price} -1 - by the level ({@link #priceOf}); {@code level} 0 - the buffer's tier ({@link #levelOf}). */
	record Line(int id, boolean on, boolean bots, long price, int level)
	{
	}

	/** One buff the NPC gives now. */
	record Sold(int id, String type, long price, int level, boolean bots)
	{
	}

	record Stock(Map<String, Flag> cats, Map<Integer, Line> lines, int tier, Map<Integer, Long> sets, int currency)
	{
		/** The price of a full set at the tier (1, 2, {@link #TIER_MAX}). */
		long set(int tier)
		{
			final Long v = sets.get(tier);
			return v != null ? v : SET_PRICES.get(tier);
		}

		Flag flag(String cat)
		{
			final Flag f = cats.get(cat);
			if (f != null)
			{
				return f;
			}
			final Category c = category(cat);
			return new Flag((c == null) || c.on(), (c == null) || c.on());
		}

		Line line(int id)
		{
			final Line l = lines.get(id);
			if (l != null)
			{
				return l;
			}
			final Category c = categoryOf(id);
			final boolean on = (c != null) && c.on();
			return new Line(id, on, on, -1, 0);
		}
	}

	/** Pure: the price of one buff of a full set: the set by {@value #SLOTS}, to a hundred. */
	static long unit(long set)
	{
		return Math.round(set / (double) SLOTS / 100.0) * 100;
	}

	/** Pure: the tier a level is paid as - 1, 2, or the highest. */
	static int tierOf(int level)
	{
		return (level == 1) || (level == 2) ? level : TIER_MAX;
	}

	/** The price of the buff: its own, or by the level it is cast at - its own level, else the buffer's tier. */
	static long priceOf(Stock stock, Line line)
	{
		return line.price() >= 0 ? line.price() : unit(stock.set(line.level() > 0 ? tierOf(line.level()) : stock.tier()));
	}

	/** The level the buff is cast at: its own, else the buffer's tier; never over {@code max} - the highest the server has. */
	static int levelOf(Stock stock, Line line, int max)
	{
		final int want = line.level() > 0 ? line.level() : stock.tier() == TIER_MAX ? max : stock.tier();
		return Math.min(want, max);
	}

	/**
	 * The catalog: the lists of the core's own file (dist/game/data/SchemeBufferSkills.xml) and the owner's additions of 28.12 - the Hot
	 * Springs buffs (4551-4554), the cat's and the horse's (4699-4703), Noblesse Blessing, Victories of Pa'agrio, the hero buffs.
	 * A skill stands in one category (the dances and songs the core repeats under "Resist" stay with the dances and songs).
	 */
	static final List<Category> CATEGORIES = List.of( //
		new Category("buffs", "Бафы", "Buffs", true, List.of(1035, 1036, 1040, 1044, 1045, 1048, 1059, 1062, 1068, 1077, 1078, 1085, 1086, 1087, 1204, 1240, 1242, 1243, 1268, 1303, 1304, 1388, 1389, 1390, 1391, 1397, 1043)), //
		new Category("dances", "Танцы", "Dances", true, List.of(271, 272, 273, 274, 275, 276, 277, 307, 309, 310, 311, 365)), //
		new Category("songs", "Песни", "Songs", true, List.of(264, 265, 266, 267, 268, 269, 270, 304, 305, 306, 308, 349, 363, 364)), //
		new Category("chants", "Чанты орков", "Chants", true, List.of(1002, 1251, 1252, 1253, 1284, 1006, 1007, 1009, 1362, 1310, 1309, 1308)), //
		new Category("special", "Пророчества и особые", "Special", true, List.of(1355, 1356, 1357, 1363, 1413, 1414, 1323)), //
		new Category("summons", "Кот и конь", "Summons", true, List.of(4699, 4700, 4702, 4703)), //
		new Category("resist", "Защиты", "Resist", true, List.of(1259, 1393, 1392, 1033, 1182, 1189, 1191, 1352, 1353, 1354, 1032)), //
		new Category("springs", "Горячие источники: малярия, флу", "HotSprings", true, List.of(4551, 4552, 4553, 4554)), //
		new Category("hero", "Геройские", "Hero", false, List.of(395, 396, 1374)));

	/** The full sets of the NPC window - a mage's and a fighter's (the sets of the core's Scheme Buffer): what of them the stock sells. */
	/*
	 * The review of 28.12 ("the buffer sells more buffs than fit: the core's limit is 20 with the songs and the dances, an extra
	 * buff pushes the oldest out - a player pays for 22 and the first two are gone at once"): the lists go from the most needed
	 * to the least, a set is its first SLOTS buffs the stock sells ({@link #fullSet}) - the tail waits for a buff ahead of it to
	 * be switched off on the page. A mage: Acumen, Empower, Wild Magic, Concentration, Shield, Magic Barrier, Bless the Body,
	 * Bless the Soul, Wind Walk, Berserker Spirit, Prophecy of Water, 3 dances, 6 songs; the tail - Mental Shield, Resist Shock.
	 * A fighter: Might, Shield, Haste, Focus, Death Whisper, Guidance, Vampiric Rage, Berserker Spirit, Bless the Body, Wind Walk,
	 * Magic Barrier, Prophecy of Fire, 3 dances, 5 songs; the tail - Song of Champion, Song of Renewal, Mental Shield,
	 * Elemental Protection.
	 */
	static final List<Integer> AUTO_MAGE = List.of(1085, 1059, 1303, 1078, 1040, 1036, 1045, 1048, 1204, 1062, 1355, 273, 276, 365, 264, 267, 268, 304, 349, 363, 1035, 1259);
	static final List<Integer> AUTO_FIGHTER = List.of(1068, 1040, 1086, 1077, 1242, 1240, 1268, 1062, 1045, 1204, 1036, 1356, 271, 275, 274, 264, 267, 268, 269, 304, 364, 349, 1035, 1352);

	private static final Map<Integer, Category> CATEGORY_OF = new LinkedHashMap<>();
	static
	{
		for (Category c : CATEGORIES)
		{
			for (int id : c.skills())
			{
				CATEGORY_OF.put(id, c);
			}
		}
	}

	private static volatile Stock _stock;
	private static volatile boolean _read;

	private AiBufferStock()
	{
	}

	static Category category(String id)
	{
		for (Category c : CATEGORIES)
		{
			if (c.id().equals(id))
			{
				return c;
			}
		}
		return null;
	}

	/** @return the category of the skill, or {@code null} - not a buff of the catalog */
	static Category categoryOf(int skillId)
	{
		return CATEGORY_OF.get(skillId);
	}

	/** Every skill id of the catalog, in the order of the page. */
	static List<Integer> skills()
	{
		return new ArrayList<>(CATEGORY_OF.keySet());
	}

	/** The stock with no file: everything but the hero buffs, for the bots too, the highest level, the prices of {@link #SET_PRICES} (owner 28.12). */
	static Stock defaults()
	{
		return new Stock(Map.of(), Map.of(), TIER_MAX, SET_PRICES, ADENA);
	}

	/** The stock of now: the owner's file, or {@link #defaults}. */
	static Stock stock()
	{
		if (!_read)
		{
			synchronized (AiBufferStock.class)
			{
				if (!_read)
				{
					_stock = readFile();
					_read = true;
				}
			}
		}
		final Stock s = _stock;
		return s == null ? defaults() : s;
	}

	/** @return has the owner saved a stock of his own */
	static boolean custom()
	{
		stock();
		return _stock != null;
	}

	static void set(Stock stock)
	{
		_stock = stock;
		_read = true;
	}

	/** The harness: read the file again. */
	static void reset()
	{
		_stock = null;
		_read = false;
	}

	private static Stock readFile()
	{
		try
		{
			final Stock read = Files.exists(_file) ? parse(Files.readString(_file, StandardCharsets.UTF_8)) : null;
			if ((read == null) && Files.exists(_file))
			{
				LOGGER.warning("AiBufferStock: " + _file + " is not a buffer's stock - the buffer gives its default set.");
				AiLateWrite.aside(_file); // The review of 29.12 (third look): the unread file goes aside as .bad - the next write does not wipe what a hand may still mend.
			}
			return read;
		}
		catch (IOException | RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiBufferStock: cannot read " + _file + " - the buffer gives its default set: " + e.getMessage());
			AiLateWrite.aside(_file); // The review of 29.12 (third look): the unread file goes aside as .bad - the next write does not wipe what a hand may still mend.
			return null;
		}
	}

	static Stock parse(String json)
	{
		final Object root = AiData.parseJson(json);
		if (!(root instanceof Map<?, ?> m))
		{
			return null;
		}
		final Map<String, Flag> cats = new LinkedHashMap<>();
		if (m.get("cats") instanceof Map<?, ?> cm)
		{
			for (Map.Entry<?, ?> e : cm.entrySet())
			{
				final Category c = category(String.valueOf(e.getKey()));
				if ((c != null) && (e.getValue() instanceof Map<?, ?> f))
				{
					cats.put(c.id(), new Flag(bool(f.get("on"), c.on()), bool(f.get("bots"), c.on())));
				}
			}
		}
		final Map<Integer, Line> lines = new TreeMap<>();
		if (m.get("buffs") instanceof List<?> list)
		{
			for (Object o : list)
			{
				final Line line = o instanceof Map<?, ?> lm ? line(lm, null) : null;
				if (line != null)
				{
					lines.put(line.id(), line);
				}
			}
		}
		return new Stock(java.util.Collections.unmodifiableMap(cats), java.util.Collections.unmodifiableMap(lines), tier(m.get("tier"), TIER_MAX), sets(m.get("sets"), SET_PRICES), currency(m.get("cur"), ADENA));
	}

	/** The currency of a file or of the page: an item id; anything else - {@code def}. */
	private static int currency(Object o, int def)
	{
		final long c = num(o, def);
		return (c > 0) && (c <= Integer.MAX_VALUE) ? (int) c : def;
	}

	/** The tier of a file or of the page: 1, 2 or 0; anything else - {@code def}. */
	private static int tier(Object o, int def)
	{
		final long t = num(o, def);
		return (t == 1) || (t == 2) || (t == TIER_MAX) ? (int) t : def;
	}

	/** The three prices of a full set {"1": n, "2": n, "max": n}; a missing or bad one - from {@code def}. */
	private static Map<Integer, Long> sets(Object o, Map<Integer, Long> def)
	{
		final Map<Integer, Long> out = new TreeMap<>(def);
		if (o instanceof Map<?, ?> m)
		{
			for (int t : List.of(1, 2, TIER_MAX))
			{
				final long v = num(m.get(t == TIER_MAX ? "max" : String.valueOf(t)), -1);
				if ((v >= 0) && (v <= PRICE_MAX))
				{
					out.put(t, v);
				}
			}
		}
		return java.util.Collections.unmodifiableMap(out);
	}

	/** One line from a map {id, on, bots, price, level}; a missing field - from {@code base} (or the default of its category). */
	static Line line(Map<?, ?> m, Line base)
	{
		final long id = num(m.get("id"), base == null ? 0 : base.id());
		final Category c = (id > 0) && (id <= Integer.MAX_VALUE) ? categoryOf((int) id) : null;
		if (c == null)
		{
			return null;
		}
		final Line b = base == null ? new Line((int) id, c.on(), c.on(), -1, 0) : base;
		final long price = m.get("price") instanceof Number ? num(m.get("price"), 0) : b.price();
		final long level = num(m.get("level"), b.level());
		if ((price < -1) || (price > PRICE_MAX) || (level < 0) || (level > LEVEL_MAX))
		{
			return null;
		}
		return new Line((int) id, bool(m.get("on"), b.on()), bool(m.get("bots"), b.bots()), price, (int) level);
	}

	private static boolean bool(Object o, boolean def)
	{
		return o instanceof Boolean b ? b : def;
	}

	/** A whole number of a JSON value; a fraction - a value no rule accepts; not a number - {@code def}. */
	private static long num(Object o, long def)
	{
		return o instanceof Number n ? ((n.doubleValue() == Math.rint(n.doubleValue())) ? n.longValue() : Long.MIN_VALUE) : def;
	}

	/**
	 * The stock after "Save" of the page: only what the page names changes.
	 * @param cats category id - {on, bots}
	 * @param changes the lines the page names (each {id, ...})
	 * @param refused gets the ids left out (not a buff of the catalog, a bad price or level)
	 */
	static Stock saved(Stock old, Map<?, ?> cats, List<?> changes, List<Long> refused)
	{
		return saved(old, cats, changes, null, null, null, refused);
	}

	static Stock saved(Stock old, Map<?, ?> cats, List<?> changes, Object tier, Object sets, List<Long> refused)
	{
		return saved(old, cats, changes, tier, sets, null, refused);
	}

	/**
	 * @param tier the level the buffer casts the page names (1, 2, 0), or {@code null} - as it was
	 * @param sets the prices of a full set the page names {"1", "2", "max"}, or {@code null}
	 * @param cur the currency (an item id) the page names, or {@code null}; the body checks that the server has the item
	 */
	static Stock saved(Stock old, Map<?, ?> cats, List<?> changes, Object tier, Object sets, Object cur, List<Long> refused)
	{
		final Map<String, Flag> flags = new LinkedHashMap<>(old.cats());
		if (cats != null)
		{
			for (Map.Entry<?, ?> e : cats.entrySet())
			{
				final Category c = category(String.valueOf(e.getKey()));
				if ((c != null) && (e.getValue() instanceof Map<?, ?> f))
				{
					final Flag was = old.flag(c.id());
					flags.put(c.id(), new Flag(bool(f.get("on"), was.on()), bool(f.get("bots"), was.bots())));
				}
			}
		}
		final Map<Integer, Line> lines = new TreeMap<>(old.lines());
		if (changes != null)
		{
			for (Object o : changes)
			{
				if (!(o instanceof Map<?, ?> m))
				{
					continue;
				}
				final long id = num(m.get("id"), 0);
				final Line line = (id > 0) && (id <= Integer.MAX_VALUE) && (categoryOf((int) id) != null) ? line(m, old.line((int) id)) : null;
				if (line == null)
				{
					refused.add(id);
					continue;
				}
				lines.put(line.id(), line);
			}
		}
		return new Stock(java.util.Collections.unmodifiableMap(flags), java.util.Collections.unmodifiableMap(lines), tier(tier, old.tier()), sets(sets, old.sets()), currency(cur, old.currency()));
	}

	static String json(Stock stock)
	{
		final StringBuilder sb = new StringBuilder("{\"format\":").append(FORMAT).append(",\"tier\":").append(stock.tier()).append(",\"sets\":{\"1\":").append(stock.set(1)).append(",\"2\":").append(stock.set(2)).append(",\"max\":").append(stock.set(TIER_MAX)).append("},\"cur\":").append(stock.currency()).append(",\"cats\":{");
		boolean first = true;
		for (Category c : CATEGORIES)
		{
			final Flag f = stock.flag(c.id());
			sb.append(first ? "" : ",").append('"').append(c.id()).append("\":{\"on\":").append(f.on()).append(",\"bots\":").append(f.bots()).append('}');
			first = false;
		}
		sb.append("},\"buffs\":[");
		first = true;
		for (int id : skills())
		{
			sb.append(first ? "" : ",").append(lineJson(stock.line(id)));
			first = false;
		}
		return sb.append("]}").toString();
	}

	static String lineJson(Line l)
	{
		return "{\"id\":" + l.id() + ",\"on\":" + l.on() + ",\"bots\":" + l.bots() + ",\"price\":" + l.price() + ",\"level\":" + l.level() + "}";
	}

	/** What the NPC gives: the buffs that are on in a category that is on; "for the bots" - both flags of the buff and of its category. */
	static List<Sold> sold(Stock stock)
	{
		final List<Sold> out = new ArrayList<>();
		for (Category c : CATEGORIES)
		{
			final Flag f = stock.flag(c.id());
			if (!f.on())
			{
				continue;
			}
			for (int id : c.skills())
			{
				final Line l = stock.line(id);
				if (l.on())
				{
					out.add(new Sold(id, c.type(), priceOf(stock, l), l.level(), f.bots() && l.bots()));
				}
			}
		}
		return out;
	}

	/** @return the buff as the NPC gives it to a bot, or {@code null} - not sold, or not for the bots */
	static Sold forBot(Stock stock, int skillId)
	{
		final Category c = categoryOf(skillId);
		if (c == null)
		{
			return null;
		}
		final Flag f = stock.flag(c.id());
		final Line l = stock.line(skillId);
		return f.on() && f.bots() && l.on() && l.bots() ? new Sold(skillId, c.type(), priceOf(stock, l), l.level(), true) : null;
	}

	/** The buffs of a full set the NPC gives now: a mage's or a fighter's. */
	static List<Sold> fullSet(Stock stock, boolean mage)
	{
		final Map<Integer, Sold> byId = new LinkedHashMap<>();
		for (Sold s : sold(stock))
		{
			byId.put(s.id(), s);
		}
		final List<Sold> out = new ArrayList<>();
		for (int id : mage ? AUTO_MAGE : AUTO_FIGHTER)
		{
			if (byId.containsKey(id) && (out.size() < SLOTS))
			{
				out.add(byId.get(id)); // Never more than fits on a character: the buff over the limit would push the first one out.
			}
		}
		return out;
	}

	/** The full set as the NPC gives it to a bot: the buffs of {@link #fullSet} that are for the bots. */
	static List<Sold> botSet(Stock stock, boolean mage)
	{
		final List<Sold> out = new ArrayList<>();
		for (Sold s : fullSet(stock, mage))
		{
			if (s.bots())
			{
				out.add(s);
			}
		}
		return out;
	}

	/**
	 * Does a bot take the full set at once.
	 * @param missing how many buffs of its profession it lacks that the NPC gives
	 * @param worn the buffs, songs and dances on it now
	 * @param setSize the buffs of the set for the bots
	 * @param price the price of that set
	 * @param purse what it may spend at the NPC now
	 */
	static boolean takesSet(int missing, int worn, int setSize, long price, long purse)
	{
		return (setSize >= SET_FROM) && (missing >= SET_FROM) && (worn <= SET_WORN_MAX) && (price <= purse);
	}

	static long total(List<Sold> set)
	{
		long sum = 0;
		for (Sold s : set)
		{
			sum += s.price();
		}
		return sum;
	}

	/** "icon.skill1204" of the server - "skill1204", the file name of the page's picture (kb\tools\gen_skill_icons.py). */
	static String icon(String serverIcon)
	{
		final String s = serverIcon == null ? "" : serverIcon.substring(serverIcon.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.ROOT);
		return s.matches("[a-z0-9_]+") ? s : "";
	}

	/** "12 300" - a price in the NPC window. */
	static String money(long n)
	{
		return String.format(java.util.Locale.ROOT, "%,d", n).replace(',', ' ');
	}

	/** Text of the server put into the NPC window: no markup of its own. */
	static String plain(String text)
	{
		return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "'");
	}

	private static String wrap(String body)
	{
		return "<html><title>Buffer</title><body><center>" + body + "</center></body></html>"; // The review of 28.12: not all against the left edge.
	}

	private static String note(String note)
	{
		return (note == null) || note.isEmpty() ? "" : "<font color=\"LEVEL\">" + plain(note) + "</font><br>";
	}

	/**
	 * The first window of the NPC: the two full sets with their prices, then a button for every category that gives something.
	 * @param curName the name of the currency
	 * @param note a line about the last click (bought, not enough), or {@code null}
	 */
	static String mainWindow(Stock stock, String curName, String note)
	{
		final StringBuilder sb = new StringBuilder(note(note));
		final List<Sold> sold = sold(stock);
		if (sold.isEmpty())
		{
			return wrap(sb.append("I have no buffs for you now.").toString());
		}
		sb.append("Every buff is paid in <font color=\"LEVEL\">").append(plain(curName)).append("</font>.<br>");
		for (int g = 0; g < 2; g++)
		{
			final List<Sold> set = fullSet(stock, g == 1);
			if (!set.isEmpty())
			{
				sb.append("<button value=\"").append(g == 1 ? "Mage set" : "Fighter set").append("\" action=\"").append(BYPASS).append("set ").append(g == 1 ? "m" : "f").append("\" width=96 height=23 back=\"L2UI_ch3.bigbutton_down\" fore=\"L2UI_ch3.bigbutton\">");
				sb.append(set.size()).append(" buffs, ").append(money(total(set))).append("<br>");
			}
		}
		sb.append("<button value=\"My schemes\" action=\"").append(BYPASS).append("schemes\" width=96 height=23 back=\"L2UI_ch3.bigbutton_down\" fore=\"L2UI_ch3.bigbutton\">");
		sb.append("<br>One buff at a time:<br>");
		for (Category c : CATEGORIES)
		{
			if (sold.stream().anyMatch(x -> x.type().equals(c.type())))
			{
				sb.append("<button value=\"").append(c.type()).append("\" action=\"").append(BYPASS).append("cat ").append(c.id()).append("\" width=96 height=23 back=\"L2UI_ch3.bigbutton_down\" fore=\"L2UI_ch3.bigbutton\">");
			}
		}
		return wrap(sb.toString());
	}

	/**
	 * The window of one category: every buff it gives - a link with its name, level and price.
	 * @param names skill id - its name; {@code levels} skill id - the level cast (a skill the server lacks is not there)
	 */
	static String categoryWindow(Stock stock, Category cat, Map<Integer, String> names, Map<Integer, Integer> levels, String curName, String note)
	{
		final StringBuilder sb = new StringBuilder(note(note));
		sb.append("<font color=\"LEVEL\">").append(cat.type()).append("</font> - the price in ").append(plain(curName)).append(":<br>");
		for (Sold s : sold(stock))
		{
			if (s.type().equals(cat.type()) && (levels.getOrDefault(s.id(), 0) > 0))
			{
				sb.append("<a action=\"").append(BYPASS).append("buff ").append(s.id()).append("\">").append(plain(names.getOrDefault(s.id(), "Skill " + s.id()))).append(" Lv ").append(levels.get(s.id())).append("</a> - ").append(s.price() == 0 ? "free" : money(s.price())).append("<br1>");
			}
		}
		sb.append("<br><a action=\"").append(BYPASS).append("main\">Back</a>");
		return wrap(sb.toString());
	}

	/** Owner 28.12: a bot with this much adena buys at the buffer whatever its greed ("with a few millions they can afford the buff"). */
	static final long RICH_ADENA = 2_000_000;
	/** Owner 28.12 ("more than a million... you may sometimes afford it"): from here on only a greedy bot still saves, and not always. */
	static final long WELL_OFF_ADENA = 1_000_000;
	/** A bot this greedy saves where it can (AiPersona: "greedy for gold" from 0.7). */
	static final double GREEDY = 0.7;
	/** Of a hundred hours a greedy well-off bot buys at the buffer in this many; a greedy poor one - in {@value #GREEDY_POOR_PERCENT}. */
	static final int GREEDY_WELL_OFF_PERCENT = 50;
	static final int GREEDY_POOR_PERCENT = 15;

	/**
	 * Owner 28.12 ("the bots know the buffer is on and choose what matters more: enough for the buff at the buffer, or save and buy from
	 * each other; the greedier save where they can, but with good money they buy at the buffer all the same - it is quicker"): how much
	 * of its buff budget a bot spends at the NPC buffer now; the buffs that do not fit it it looks for at the players' shops, as before.
	 * @param adena what the bot has
	 * @param budget what it may spend on buffs at all (AiBuffs.budget)
	 * @param greed its trait, 0..1
	 * @param roll 0..99, the same for one bot within an hour
	 */
	static long botAllowance(long adena, long budget, double greed, int roll)
	{
		if (budget <= 0)
		{
			return 0;
		}
		if (adena >= RICH_ADENA)
		{
			return budget;
		}
		final boolean greedy = greed >= GREEDY;
		if (adena >= WELL_OFF_ADENA)
		{
			return !greedy || (roll < GREEDY_WELL_OFF_PERCENT) ? budget : 0;
		}
		if (greedy)
		{
			return roll < GREEDY_POOR_PERCENT ? budget / 2 : 0;
		}
		return (long) (budget * (1.0 - Math.max(0, Math.min(1, greed))));
	}

	/** A bot that did not get to the buffer in one visit does not try again for this long (ms) - it goes to the sellers meanwhile. */
	static final long UNREACHED_MS = 10 * 60_000L;

	/**
	 * The review of 28.12 (the limit of 20): how many of the buffs a bot lacks it may still take - no more than its free buff
	 * places, or the new buff pushes its oldest one out and the bot buys that one again, in a circle.
	 * @param wanted how many buffs it lacks
	 * @param max the buff places of the character (the core's MaxBuffAmount, songs and dances count too)
	 * @param worn the buffs, songs and dances on it now
	 */
	static int room(int wanted, int max, int worn)
	{
		return Math.max(0, Math.min(wanted, max - worn));
	}

	/**
	 * The review of 28.12 ("a greedy or poor bot does not save: the limit is counted anew every minute and a half and it buys more at
	 * the same buffer"): the allowance is one for the whole hour of the roll - what is left of it after what the bot already paid
	 * the buffer in this hour.
	 */
	/**
	 * The review of 29.12 (third look; owner: "they pay, but with a limit and the guards"): what a bot may give the buffer in an hour
	 * of a currency that is not adena - what it has less what is not its own to spend (the crystals it owes a live player, the ones
	 * it keeps for its next piece of the Luxury Shop, the reserve of ancient adena), and not more than one full set costs.
	 */
	static long otherAllowance(long has, long kept, long setPrice)
	{
		return Math.max(0, Math.min(has - Math.max(0, kept), Math.max(0, setPrice)));
	}

	static long left(long allowance, long spentThisHour)
	{
		return Math.max(0, allowance - Math.max(0, spentThisHour));
	}

	/** The name of a scheme as the player typed it: letters and digits, up to {@value #SCHEME_NAME_MAX}; anything else - {@code null}. */
	static String schemeName(String typed)
	{
		final String n = typed == null ? "" : typed.trim();
		return n.matches("[\\p{L}\\p{Nd}]{1," + SCHEME_NAME_MAX + "}") ? n : null;
	}

	/**
	 * The buffs of a scheme the buffer gives now, in the scheme's order (a buff switched off since is left out, and not paid).
	 * The review of 29.12 (second look): no more than {@value #SLOTS} of them - a scheme that came over from the core's table may
	 * be longer (its ids are kept for the editor); the same cut set is shown, paid and cast.
	 */
	static List<Sold> schemeSet(Stock stock, List<Integer> ids)
	{
		final Map<Integer, Sold> byId = new LinkedHashMap<>();
		for (Sold s : sold(stock))
		{
			byId.put(s.id(), s);
		}
		final List<Sold> out = new ArrayList<>();
		for (int id : ids)
		{
			if ((out.size() < SLOTS) && byId.containsKey(id) && out.stream().noneMatch(x -> x.id() == id))
			{
				out.add(byId.get(id));
			}
		}
		return out;
	}

	/** May the buff be put into the scheme: the buffer gives it, the scheme lacks it and has a free slot. */
	static boolean fits(Stock stock, List<Integer> ids, int skillId)
	{
		return (ids.size() < SLOTS) && !ids.contains(skillId) && sold(stock).stream().anyMatch(x -> x.id() == skillId);
	}

	/**
	 * The window "My schemes": every scheme of the player with its size and price and the links "Buff me", "Edit", "Delete"; a box for
	 * the name of a new one while there are fewer than {@value #SCHEMES_MAX}.
	 * @param schemes name - skill ids, in the order shown
	 */
	static String schemesWindow(Stock stock, Map<String, List<Integer>> schemes, String curName, String note)
	{
		final StringBuilder sb = new StringBuilder(note(note));
		sb.append("<font color=\"LEVEL\">My schemes</font> (").append(schemes.size()).append(" of ").append(SCHEMES_MAX).append(") - the price in ").append(plain(curName)).append(":<br>");
		for (Map.Entry<String, List<Integer>> e : schemes.entrySet())
		{
			final List<Sold> set = schemeSet(stock, e.getValue());
			final String n = plain(e.getKey());
			sb.append("<font color=\"LEVEL\">").append(n).append("</font> - ").append(set.size()).append(" buffs, ").append(money(total(set))).append("<br1>");
			sb.append("<a action=\"").append(BYPASS).append("use ").append(n).append("\">Buff me</a>&nbsp;&nbsp;<a action=\"").append(BYPASS).append("edit ").append(n).append(" buffs\">Edit</a>&nbsp;&nbsp;<a action=\"").append(BYPASS).append("drop ").append(n).append("\">Delete</a><br>");
		}
		if (schemes.size() < SCHEMES_MAX)
		{
			sb.append("New scheme (letters and digits):<br1><edit var=\"name\" width=120><br1>");
			sb.append("<button value=\"Create\" action=\"").append(BYPASS).append("new $name\" width=66 height=21 back=\"L2UI_ch3.smallbutton2_down\" fore=\"L2UI_ch3.smallbutton2\"><br>");
		}
		sb.append("<a action=\"").append(BYPASS).append("main\">Back</a>");
		return wrap(sb.toString());
	}

	/**
	 * The window of one scheme: its size and price, the categories, and the buffs of the chosen category - a click puts a buff into the
	 * scheme or takes it out.
	 * @param ids the buffs of the scheme
	 * @param names skill id - its name; {@code levels} skill id - the level cast (a skill the server lacks is not there)
	 */
	static String schemeWindow(Stock stock, String name, List<Integer> ids, Category cat, Map<Integer, String> names, Map<Integer, Integer> levels, String curName, String note)
	{
		final StringBuilder sb = new StringBuilder(note(note));
		final List<Sold> sold = sold(stock);
		final String n = plain(name);
		sb.append("Scheme <font color=\"LEVEL\">").append(n).append("</font>: ").append(ids.size()).append(" of ").append(SLOTS).append(" buffs, ").append(money(total(schemeSet(stock, ids)))).append(' ').append(plain(curName)).append("<br>");
		for (Category c : CATEGORIES)
		{
			if (sold.stream().anyMatch(x -> x.type().equals(c.type())))
			{
				sb.append(c == cat ? "<font color=\"LEVEL\">" + c.type() + "</font>" : "<a action=\"" + BYPASS + "edit " + n + " " + c.id() + "\">" + c.type() + "</a>").append("&nbsp; ");
			}
		}
		sb.append("<br>");
		for (Sold x : sold)
		{
			if (x.type().equals(cat.type()) && (levels.getOrDefault(x.id(), 0) > 0))
			{
				final boolean in = ids.contains(x.id());
				sb.append("<a action=\"").append(BYPASS).append(in ? "del " : "add ").append(n).append(' ').append(x.id()).append(' ').append(cat.id()).append("\">").append(in ? "[x] " : "[&nbsp;&nbsp;] ").append(plain(names.getOrDefault(x.id(), "Skill " + x.id()))).append(" Lv ").append(levels.get(x.id())).append("</a> - ").append(x.price() == 0 ? "free" : money(x.price())).append("<br1>");
			}
		}
		sb.append("<br><a action=\"").append(BYPASS).append("use ").append(n).append("\">Buff me</a>&nbsp;&nbsp;<a action=\"").append(BYPASS).append("schemes\">Back</a>");
		return wrap(sb.toString());
	}

	/** Pure: the place of the buffer by a place of the GM shop {x, y, z, heading}: {@code step} units to the side number {@code side} (0 right, 1 left, 2 behind, 3 in front). */
	static int[] beside(int[] place, int side, int step)
	{
		final double facing = ((place[3] & 0xFFFF) * 2 * Math.PI) / 65536.0;
		final double a = facing + (side == 0 ? -Math.PI / 2 : side == 1 ? Math.PI / 2 : side == 2 ? Math.PI : 0);
		return new int[]
		{
			place[0] + (int) Math.round(Math.cos(a) * step),
			place[1] + (int) Math.round(Math.sin(a) * step),
			place[2],
			place[3]
		};
	}
}
