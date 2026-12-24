/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0101, ADR-0103 (owner quiz 24.12): what the bots break into crystals by themselves - only the pieces of the owner's list. The list
 * is edited on the page crystals.html (by grade: weapons, armor, jewels; names and icons) and kept in data\aibots\crystals.json
 * ({"format": 2, "enabled", "list": [item ids]}); a weapon of the list is broken with any special ability on it, enchanted or not. A
 * piece outside the list is broken only by the order of a live player (AiCrystalDeal). The automatic tiers Low / Mid / Top
 * (kb\gear_tier.json) are gone - the owner's word 24.12. Logic only: no Mobius core API - KB data, the getters of Player / Item, the
 * module's methods (the candidates come only out of AiSocial.sortBag - every guard of the bag is passed there).
 * The facade of the family: AiCrystalDeal (the orders to a crystallizer bot) and AiCrystalAsk are reached through it from outside.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;

public final class AiCrystal
{
	private static final Logger LOGGER = Logger.getLogger(AiCrystal.class.getName());

	/** data\aibots\crystals.json, the format this code writes (1 - the file of ADR-0101: only "enabled" is taken from it). */
	static final int FORMAT = 2;
	/** The owner's list - written by the page crystals.html (POST /api/ai/crystals/save), read at the start and by the button "read again". */
	static final Path CONFIG_FILE = Path.of("data", "aibots", "crystals.json");
	/** The default list (the owner's choice of 24.12, kb\crystals_default.json): a missing crystals.json starts from it, the page offers it by a button. */
	static final Path DEFAULT_FILE = AiData.KB_DIR.resolve("crystals_default.json");
	/** The lowest grade that has crystals (AiData.GRADES: D 1 .. S 5). */
	static final int GRADE_D = 1;
	static final int GRADE_S = 5;

	/**
	 * The owner's config, built whole and put into its field once after the file was read (CLAUDE.md, ADR-0063 review: a reader thread never
	 * sees a half-read config). {@code list} - the item ids the bots break by themselves (base items: a special ability weapon follows its
	 * base weapon).
	 */
	record Config(boolean enabled, Set<Integer> list, String error)
	{
		static final Config DEFAULT = new Config(true, Set.of(), null);
	}

	/** One row of the page: a piece of gear D-S. {@code cat} - weapon / armor / jewel. */
	record Row(int id, String name, String grade, String cat, String slot, String kind)
	{
	}

	private static volatile Config _config = Config.DEFAULT;
	/** The ids of {@link #DEFAULT_FILE} as read at the load (empty - no file, or a broken one). */
	private static volatile Set<Integer> _defaults = Set.of();
	private static volatile long _configRead;
	/** Review 23.12: a piece the trip through Giran could not break is not sent there again for this long - it is sold as junk (ms). */
	static final long NOT_BROKEN_MS = 6 * 60 * 60_000L;
	/** Object id -> when a trip through Giran left it unbroken (memory only, a bot's own piece). */
	private static final Map<Integer, Long> NOT_BROKEN = new java.util.concurrent.ConcurrentHashMap<>();

	private static final String COMMENT = "Кристаллизация ботами (ADR-0103). list - id вещей, которые боты бьют на кристаллы сами (оружие из списка бьётся с любым SA). Всё, чего в списке нет, бьётся только по заказу живого игрока. enabled - true / false: бить ли самим вообще. Список правится на странице crystals.html (кнопка в настройках ботов); после правки файла руками - кнопка «Перечитать» там же или //aibot reload.";

	private AiCrystal()
	{
	}

	// ---------------------------------------------------------------- loading

	/** AiData.loadKb (also //aibot reload): the owner's list. */
	static void load()
	{
		final String cfg = reloadConfig();
		final Config c = _config;
		LOGGER.info("AiCrystal: the bots break " + c.list().size() + " item(s) of the owner's list by themselves" + (c.enabled() ? "" : " (switched off)") + ", " + CONFIG_FILE + (cfg == null ? "" : " - " + cfg) + ".");
	}

	/** @return the default list of a text of kb\crystals_default.json (pure): its ids; a broken text - empty */
	static Set<Integer> defaultsOf(String text)
	{
		return text == null ? Set.of() : parseConfig(text).list();
	}

	/** @return the config a missing crystals.json starts from (pure): on, the default list */
	static Config firstConfig(Set<Integer> defaults)
	{
		return new Config(Config.DEFAULT.enabled(), Set.copyOf(defaults), null);
	}

	private static Set<Integer> readDefaults()
	{
		try
		{
			return Files.exists(DEFAULT_FILE) ? defaultsOf(Files.readString(DEFAULT_FILE, StandardCharsets.UTF_8)) : Set.of();
		}
		catch (Exception e)
		{
			LOGGER.warning("AiCrystal: cannot read " + DEFAULT_FILE + ": " + e.getMessage() + " - no default list.");
			return Set.of();
		}
	}

	/** The button of the page and the start: the config read again (a missing file is written from the default list). @return the problem, or {@code null} */
	static String reloadConfig()
	{
		String text = null;
		String problem = null;
		final Set<Integer> defaults = readDefaults();
		_defaults = defaults;
		try
		{
			if (!Files.exists(CONFIG_FILE))
			{
				AiChronicle.writeAtomic(CONFIG_FILE, text(firstConfig(defaults)));
				LOGGER.info("AiCrystal: " + CONFIG_FILE.toAbsolutePath() + " written from the default list (" + defaults.size() + " item(s)); the owner edits it on the page crystals.html.");
			}
			text = Files.readString(CONFIG_FILE, StandardCharsets.UTF_8);
		}
		catch (Exception e)
		{
			problem = "cannot read " + CONFIG_FILE + ": " + e.getMessage();
		}
		final Config c = text == null ? new Config(Config.DEFAULT.enabled(), Set.of(), problem) : parseConfig(text);
		_config = c; // One write after the whole file was read.
		_configRead = System.currentTimeMillis();
		if (c.error() != null)
		{
			LOGGER.warning("AiCrystal: " + CONFIG_FILE + " - " + c.error());
		}
		return c.error();
	}

	/**
	 * The config of a text (pure, tools\crystal_test). A broken file is not half-applied: an empty list with the error (the bots break
	 * nothing by themselves); a key that is not there - its default; an entry of the list that is not a number - skipped and named.
	 * The file of ADR-0101 (format 1: "grades", "never", "always_low") gives only "enabled" - its list is empty.
	 */
	static Config parseConfig(String text)
	{
		final Object root;
		try
		{
			root = AiData.parseJson(text);
		}
		catch (RuntimeException e)
		{
			return new Config(Config.DEFAULT.enabled(), Set.of(), "not JSON (" + e.getMessage() + ") - an empty list");
		}
		if (!(root instanceof Map<?, ?>))
		{
			return new Config(Config.DEFAULT.enabled(), Set.of(), "not a JSON object - an empty list");
		}
		final List<String> problems = new ArrayList<>();
		final Object fmt = AiData.get(root, "format");
		final int format = fmt == null ? FORMAT : AiData.getInt(root, "format");
		if ((format != FORMAT) && (format != 1))
		{
			problems.add("format " + format + " (this code reads " + FORMAT + ")");
		}
		final Object on = AiData.get(root, "enabled");
		final boolean enabled = on == null ? Config.DEFAULT.enabled() : Boolean.TRUE.equals(on);
		if ((on != null) && !(on instanceof Boolean))
		{
			problems.add("enabled is true / false - off");
		}
		final Set<Integer> list = new HashSet<>();
		if (AiData.get(root, "list") != null)
		{
			for (Object o : AiData.getList(root, "list"))
			{
				final Integer id = idOf(o);
				if (id != null)
				{
					list.add(id);
				}
				else
				{
					problems.add("an entry of list skipped (" + o + " is not an item id)");
				}
			}
		}
		return new Config(enabled, Set.copyOf(list), problems.isEmpty() ? null : String.join("; ", problems));
	}

	/** @return the item id of a JSON value (a whole positive number, or its text), {@code null} - not one */
	static Integer idOf(Object o)
	{
		if (o instanceof Double d)
		{
			return ((d > 0) && (d < Integer.MAX_VALUE) && (d == Math.rint(d))) ? Integer.valueOf(d.intValue()) : null;
		}
		final String s = o == null ? "" : String.valueOf(o).trim();
		if (s.isEmpty() || (s.length() > 9) || !s.chars().allMatch(Character::isDigit))
		{
			return null;
		}
		final int id = Integer.parseInt(s);
		return id > 0 ? Integer.valueOf(id) : null;
	}

	/** The text of the file for a config (pure): the ids sorted, one line of ten. */
	static String text(Config c)
	{
		final List<Integer> ids = new ArrayList<>(c.list());
		Collections.sort(ids);
		final StringBuilder sb = new StringBuilder("{\n\t\"format\": ").append(FORMAT).append(",\n\t\"comment\": \"").append(COMMENT).append("\",\n\t\"enabled\": ").append(c.enabled()).append(",\n\t\"list\": [");
		for (int i = 0; i < ids.size(); i++)
		{
			sb.append(i == 0 ? "" : ",").append((i % 10) == 0 ? "\n\t\t" : " ").append(ids.get(i));
		}
		return sb.append(ids.isEmpty() ? "" : "\n\t").append("]\n}\n").toString();
	}

	// ---------------------------------------------------------------- the verdict

	/** @return the item of the list that speaks for this one: a special ability weapon - its base weapon, else the item itself */
	static int baseOf(int itemId)
	{
		final AiData.Bestow b = AiData.bestowOf(itemId);
		return b == null ? itemId : b.weapon();
	}

	/**
	 * The one rule (pure, tools\crystal_test): may a bot break this piece of its own into crystals by itself?
	 * @param baseId {@link #baseOf} of the item, {@code grade} - AiData grade 0..5
	 * @return {@code null} - break it; else the reason it stays
	 */
	static String refusal(int baseId, int grade, Config c)
	{
		if (!c.enabled())
		{
			return "crystallization off (crystals.json)";
		}
		if ((grade < GRADE_D) || (grade > GRADE_S))
		{
			return "grade not broken";
		}
		return c.list().contains(baseId) ? null : "not in the owner's list";
	}

	/** The rule on a piece of a bot's bag (getters only). @return {@code null} - break it, else why not */
	static String refusal(Player p, Item item)
	{
		if ((item == null) || item.isEquipped())
		{
			return "worn";
		}
		final AiData.Gear g = AiData.getGear(item.getId());
		if (g == null)
		{
			return "not gear";
		}
		if (AiCompanion.keeps(p, item) || AiCrystalDeal.held(item.getObjectId()) || AiBag.expensive(item.getId()))
		{
			return "kept"; // ADR-0089: the companion's kit; a piece of a live player's order; a dear item of the map tab.
		}
		return refusal(baseOf(item.getId()), g.grade(), _config);
	}

	/** AiSocial.sortBag / tradeGear: a piece the rule breaks - not held for the Market, not listed at a premium. */
	static boolean low(Player p, Item item)
	{
		return (refusal(p, item) == null) && AiSocial.canCrystallize(item);
	}

	/** The candidates of the bag: AiSocial.sortBag of the bot's wish (every guard of the bag passed), then {@link #candidates(Player, Map)}. */
	static List<Item> candidates(Player p, Set<Integer> wish)
	{
		return candidates(p, AiSocial.sortBag(p, AiSocial.profile(p), wish));
	}

	/**
	 * The pieces to break - only of the lists SELL (to the merchant until now) and TRADE (the kept gear, the warehouse until now); not one
	 * of a live Market lot, only what the rule breaks.
	 */
	static List<Item> candidates(Player p, Map<AiBrain.Use, List<Item>> sorted)
	{
		final Set<Integer> listed = AiBazaar.listedObjects(p.getObjectId());
		final List<Item> out = new ArrayList<>();
		final long now = System.currentTimeMillis();
		for (AiBrain.Use u : List.of(AiBrain.Use.SELL, AiBrain.Use.TRADE))
		{
			for (Item item : sorted.getOrDefault(u, List.of()))
			{
				if (!item.isStackable() && !listed.contains(item.getObjectId()) && !resting(item.getObjectId(), now) && low(p, item))
				{
					out.add(item);
				}
			}
		}
		return out;
	}

	/** Review 23.12: a piece left unbroken by a trip through Giran rests {@value #NOT_BROKEN_MS} ms - no candidate, sold as junk meanwhile. */
	static boolean resting(int objectId, long now)
	{
		final Long since = NOT_BROKEN.get(objectId);
		if ((since != null) && ((now - since) >= NOT_BROKEN_MS))
		{
			NOT_BROKEN.remove(objectId, since);
			return false;
		}
		return since != null;
	}

	/**
	 * Review 23.12 (AiTrip CRYSTALLIZE, after the Supply Crafter): the candidates still in the bag were not broken (the fee, a full bag) -
	 * they do not send the next trip through Giran again (no loop); a later trip sells them as junk. @return how many rest now
	 */
	static int notBroken(Player p, Set<Integer> wish)
	{
		final long now = System.currentTimeMillis();
		final List<Item> left = candidates(p, wish);
		left.forEach(item -> NOT_BROKEN.put(item.getObjectId(), now));
		NOT_BROKEN.values().removeIf(t -> (now - t) >= NOT_BROKEN_MS);
		return left.size();
	}

	/** tools\crystal_test: a piece left unbroken at {@code since}. */
	static void restForTest(int objectId, long since)
	{
		NOT_BROKEN.put(objectId, since);
	}

	/** Review 23.12: the crystals (id -> count) the crystallizer owes live players - kept in its bag until the second trade. */
	static Map<Integer, Integer> owedBy(String gnome)
	{
		return AiCrystalDeal.owedBy(gnome);
	}

	/** Review 23.12: of {@code itemId} the crystallizer {@code gnome} owes this many (0 - none). */
	static int owes(String gnome, int itemId)
	{
		return AiCrystalDeal.owedBy(gnome).getOrDefault(itemId, 0);
	}

	/** @return the object ids of {@link #candidates(Player, Set)} (AiTrip SHOP: these are not sold to the merchant) */
	static Set<Integer> candidateIds(Player p, Set<Integer> wish)
	{
		final Set<Integer> out = new HashSet<>();
		for (Item item : candidates(p, wish))
		{
			out.add(item.getObjectId());
		}
		return out;
	}

	// ---------------------------------------------------------------- the facade of AiCrystalDeal (the orders)

	/** A piece of a live player's order in a crystallizer's bag: not its gear (AiSocial.countsAsGear / sortBag / equipBest). */
	static boolean held(int objectId)
	{
		return AiCrystalDeal.held(objectId);
	}

	/** AiBotManager.heard, a whisper to a bot: a live player's order of crystallization. @return handled */
	static boolean onWord(AiBot bot, Player player, String text)
	{
		return AiCrystalDeal.onWord(bot, player, text);
	}

	/** AiBotManager.heard, a line aloud: the one bot the player named. @return handled */
	static boolean onNear(Player player, String text, List<AiBot> named)
	{
		return AiCrystalDeal.onNear(player, text, named);
	}

	/** AiBotManager.onTradeRequest (hook H4): a live player's trade with a crystallizer that has his order. @return handled */
	static boolean onTradeRequest(AiBot bot, Player player)
	{
		return AiCrystalDeal.onTradeRequest(bot, player);
	}

	/** AiBot.tick: a crystallizer's orders and its own pieces of the list. */
	static void tick(AiBot bot, Player me)
	{
		AiCrystalDeal.tick(bot, me);
	}

	/** AiTrip: a crystallizer breaks its own pieces of the list. @return the candidates left (they send the trip through Giran) */
	static int breakOwn(AiBot bot, Player me, Set<Integer> wish)
	{
		return AiCrystalDeal.breakOwn(bot, me, wish);
	}

	/** AiTrip: a bot's pieces to the crystallizer bot next to it. @return the pieces broken */
	static int orderNear(AiBot bot, Player me, List<Item> items, Set<Integer> wish, boolean onlyWished)
	{
		return AiCrystalDeal.orderNear(bot, me, items, wish, onlyWished);
	}

	/** //aibot wipe, step 0: what a crystallizer owes live players. @return the lines of the answer */
	static List<String> wipe(String gnome, Player bp)
	{
		return AiCrystalDeal.wipe(gnome, bp);
	}

	// ---------------------------------------------------------------- the pages

	/** @return this piece is a row of the page: D-S, a real name, not a special ability variant (it follows its base), not a Shadow item */
	static boolean listed(AiData.Gear g)
	{
		final String n = g.name() == null ? "" : g.name().trim();
		return (g.grade() >= GRADE_D) && (g.grade() <= GRADE_S) && (n.length() > 1) && n.chars().anyMatch(Character::isLetter) && (g.temp() == 0) && (AiData.bestowOf(g.id()) == null);
	}

	/** @return weapon / armor / jewel of a slot of kb\gear.json (pure) */
	static String category(String slot)
	{
		return switch (slot == null ? "" : slot)
		{
			case "weapon" -> "weapon";
			case "neck", "ear", "finger" -> "jewel";
			default -> "armor";
		};
	}

	/** The rows of the page: every listed piece, by grade (D first), category, slot, name. */
	static List<Row> rows()
	{
		final List<Row> out = new ArrayList<>();
		for (AiData.Gear g : AiData.getAllGear())
		{
			if (listed(g))
			{
				out.add(new Row(g.id(), g.name().trim(), AiData.GRADES.get(g.grade()), category(g.slot()), g.slot(), g.kind() == null ? "" : g.kind()));
			}
		}
		final List<String> cats = List.of("weapon", "armor", "jewel");
		out.sort(java.util.Comparator.<Row> comparingInt(r -> AiData.GRADES.indexOf(r.grade())).thenComparingInt(r -> cats.indexOf(r.cat())).thenComparing(Row::slot).thenComparing(Row::kind).thenComparing(Row::name).thenComparingInt(Row::id));
		return out;
	}

	/** The part "crystals" of GET /api/ai/state: the config as read. */
	static Map<String, Object> state()
	{
		final Config c = _config;
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("file", CONFIG_FILE.toString());
		m.put("enabled", c.enabled());
		m.put("listed", (double) c.list().size());
		m.put("error", c.error());
		m.put("read", _configRead == 0 ? null : new java.text.SimpleDateFormat("dd.MM HH:mm:ss").format(new java.util.Date(_configRead)));
		m.put("orders", (double) AiCrystalDeal.openOrders());
		return m;
	}

	/** POST /api/ai/crystals/reload: the config read again. @return the state with {@code ok} and the problem of the file */
	static Map<String, Object> reloadFromPage()
	{
		final String why = reloadConfig();
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", true);
		m.put("error", why);
		m.put("crystals", state());
		return m;
	}

	/** POST /api/ai/crystals/list: the rows of the page crystals.html with the owner's marks. */
	static Map<String, Object> listForPage()
	{
		final Config c = _config;
		final List<Object> items = new ArrayList<>();
		for (Row r : rows())
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", (double) r.id());
			m.put("name", r.name());
			m.put("grade", r.grade());
			m.put("cat", r.cat());
			m.put("slot", r.slot());
			m.put("kind", r.kind());
			m.put("on", c.list().contains(r.id()));
			items.add(m);
		}
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", true);
		m.put("crystals", state());
		m.put("items", items);
		final List<Integer> defs = new ArrayList<>(_defaults);
		Collections.sort(defs);
		final List<Object> defaults = new ArrayList<>();
		defs.forEach(id -> defaults.add((double) id));
		m.put("defaults", defaults);
		return m;
	}

	/**
	 * The new config of a body of the page (pure, tools\crystal_test): {@code {"enabled": true / false, "list": [ids]}}. Only the rows of
	 * the page go into the list; a key that is not there keeps its value.
	 * @param known the ids of {@link #rows}
	 * @return the config; its {@code error} names what was not taken ({@code null} - all of it)
	 */
	static Config fromPage(Object body, Config was, Set<Integer> known)
	{
		if (!(body instanceof Map<?, ?>))
		{
			return new Config(was.enabled(), was.list(), "not a JSON object");
		}
		final Object on = AiData.get(body, "enabled");
		if ((on != null) && !(on instanceof Boolean))
		{
			return new Config(was.enabled(), was.list(), "enabled is true / false");
		}
		if (AiData.get(body, "list") == null)
		{
			return new Config(on == null ? was.enabled() : Boolean.TRUE.equals(on), was.list(), null);
		}
		final Set<Integer> list = new HashSet<>();
		int skipped = 0;
		for (Object o : AiData.getList(body, "list"))
		{
			final Integer id = idOf(o);
			if ((id != null) && known.contains(id))
			{
				list.add(id);
			}
			else
			{
				skipped++;
			}
		}
		return new Config(on == null ? was.enabled() : Boolean.TRUE.equals(on), Set.copyOf(list), skipped == 0 ? null : skipped + " entr" + (skipped == 1 ? "y is" : "ies are") + " not a piece of the page - skipped");
	}

	/** POST /api/ai/crystals/save: the owner's list written to the file and taken at once. */
	static synchronized Map<String, Object> saveFromPage(Object body)
	{
		final Set<Integer> known = new HashSet<>();
		rows().forEach(r -> known.add(r.id()));
		final Map<String, Object> m = new LinkedHashMap<>();
		final Object on = body instanceof Map<?, ?> ? AiData.get(body, "enabled") : null;
		if (!(body instanceof Map<?, ?>) || ((on != null) && !(on instanceof Boolean)))
		{
			m.put("ok", false);
			m.put("error", fromPage(body, _config, known).error());
			return m;
		}
		final Config c = fromPage(body, _config, known); // Its error now only names the entries that are not rows of the page.
		final Config clean = new Config(c.enabled(), c.list(), null);
		try
		{
			AiChronicle.writeAtomic(CONFIG_FILE, text(clean));
		}
		catch (Exception e)
		{
			m.put("ok", false);
			m.put("error", "cannot write " + CONFIG_FILE + ": " + e.getMessage());
			return m;
		}
		_config = clean;
		_configRead = System.currentTimeMillis();
		LOGGER.info("AiCrystal: the owner's list saved from the page - " + clean.list().size() + " item(s)" + (clean.enabled() ? "" : ", switched off") + ".");
		m.put("ok", true);
		m.put("error", c.error());
		m.put("crystals", state());
		return m;
	}

	/** @return the config as read now (tools\crystal_test) */
	static Config config()
	{
		return _config;
	}

	/** tools\crystal_test: a config without the file. */
	static void configForTest(Config c)
	{
		_config = c;
	}
}
