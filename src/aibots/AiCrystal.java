/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0101 (owner quiz 23.12): what the bots break into crystals - only the Low gear of its grade (kb\gear_tier.json, gen_gear_tier.py),
 * never the top and the good pieces (those go to the Market), never an enchanted, augmented or special ability piece. The owner's config
 * data\aibots\crystals.json (on / off, the grades, "never", "always_low") goes over the tiers; it is written at the first start and read
 * again by the button of the settings page (POST /api/ai/crystals/reload). Logic only: no Mobius core API - KB data, the getters of
 * Player / Item, the module's methods (the candidates come only out of AiSocial.sortBag - every guard of the bag is passed there).
 * The facade of the family: AiCrystalDeal (the orders to a crystallizer bot) is reached through it from outside.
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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;

public final class AiCrystal
{
	private static final Logger LOGGER = Logger.getLogger(AiCrystal.class.getName());

	/** The tier of a piece of gear in its grade (kb\gear_tier.json). */
	public enum Tier
	{
		LOW,
		MID,
		TOP
	}

	/** kb\gear_tier.json, the format this code reads. */
	static final int FORMAT = 1;
	/** The owner's config - written at the first start, edited by hand, read again by the button of the settings page. */
	static final Path CONFIG_FILE = Path.of("data", "aibots", "crystals.json");
	/** The lowest grade that has crystals (AiData.GRADES: D 1 .. S 5). */
	static final int GRADE_D = 1;
	static final int GRADE_S = 5;

	/**
	 * The owner's config, built whole and put into its field once after the file was read (CLAUDE.md, ADR-0063 review: a reader thread never
	 * sees a half-read config). {@code grades} - AiData grade numbers that may be broken; {@code never} / {@code alwaysLow} - item ids;
	 * {@code neverNames} / {@code lowNames} - exact item names in lower case.
	 */
	record Config(boolean enabled, Set<Integer> grades, Set<Integer> never, Set<String> neverNames, Set<Integer> alwaysLow, Set<String> lowNames, String error)
	{
		static final Config DEFAULT = new Config(true, Set.of(1, 2, 3, 4, 5), Set.of(), Set.of(), Set.of(), Set.of(), null);
	}

	private static volatile Map<Integer, Tier> _tiers = Map.of();
	private static volatile String _tierError = "kb\\gear_tier.json not loaded yet";
	private static volatile Config _config = Config.DEFAULT;
	private static volatile long _configRead;
	/** Review 23.12: a Low piece the trip through Giran could not break is not sent there again for this long - it is sold as junk (ms). */
	static final long NOT_BROKEN_MS = 6 * 60 * 60_000L;
	/** Object id -> when a trip through Giran left it unbroken (memory only, a bot's own piece). */
	private static final Map<Integer, Long> NOT_BROKEN = new java.util.concurrent.ConcurrentHashMap<>();

	/** The text of the config written when there is none (the owner edits it by hand; the keys are read by {@link #parseConfig}). */
	static final String DEFAULT_CONFIG = "{\n"
		+ "\t\"format\": 1,\n"
		+ "\t\"comment\": \"Кристаллизация ботами (ADR-0101). Боты бьют на кристаллы только вещи уровня Low своего грейда (kb\\\\gear_tier.json); топовое и хорошее идёт на Рынок; заточенное, аугментированное и с SA не бьётся никогда. enabled - true / false: бить ли вообще. grades - грейды, которые можно бить (D, C, B, A, S). never - id или точные имена вещей, которые не бить никогда. always_low - id или имена, которые считать Low (бить), даже если таблица считает их Mid или Top. После правки - кнопка «Перечитать» на странице настроек (вкладка «Настройки ботов») или //aibot reload.\",\n"
		+ "\t\"enabled\": true,\n"
		+ "\t\"grades\": [\"D\", \"C\", \"B\", \"A\", \"S\"],\n"
		+ "\t\"never\": [],\n"
		+ "\t\"always_low\": []\n"
		+ "}\n";

	private AiCrystal()
	{
	}

	// ---------------------------------------------------------------- loading

	/** AiData.loadKb (also //aibot reload): kb\gear_tier.json, then the owner's config. No file / another format - a warning, no piece is Low. */
	static void load(Object root)
	{
		final String why = loadTiers(root);
		if (why != null)
		{
			LOGGER.warning("AiCrystal: " + why + " - no piece counts as Low, the bots break nothing into crystals (run python kb\\tools\\gen_gear_tier.py, then setup\\09).");
		}
		final String cfg = reloadConfig();
		LOGGER.info("AiCrystal: " + _tiers.size() + " gear tiers (kb\\gear_tier.json), config " + CONFIG_FILE + (cfg == null ? "" : " - " + cfg) + ".");
	}

	/** @return {@code null} when the tiers were read, else the reason (the old tiers are dropped: nothing is Low) */
	static String loadTiers(Object root)
	{
		final Map<Integer, Tier> out = new HashMap<>();
		String why = null;
		if (root == null)
		{
			why = "kb\\gear_tier.json missing or unreadable";
		}
		else if (AiData.getInt(root, "format") != FORMAT)
		{
			why = "kb\\gear_tier.json has format " + AiData.getInt(root, "format") + ", this code reads " + FORMAT;
		}
		else if (AiData.get(root, "items") instanceof Map<?, ?> items)
		{
			for (Map.Entry<?, ?> e : items.entrySet())
			{
				final Tier t = tierOf(AiData.getString(e.getValue(), "tier", ""));
				final Integer id = number(String.valueOf(e.getKey()));
				if ((t != null) && (id != null))
				{
					out.put(id, t);
				}
			}
		}
		else
		{
			why = "kb\\gear_tier.json has no \"items\"";
		}
		_tiers = Collections.unmodifiableMap(out);
		_tierError = why;
		return why;
	}

	/** The button of the settings page and the start: the config read again (a missing file is written with the defaults). @return the problem, or {@code null} */
	static String reloadConfig()
	{
		String text = null;
		String problem = null;
		try
		{
			if (!Files.exists(CONFIG_FILE))
			{
				AiChronicle.writeAtomic(CONFIG_FILE, DEFAULT_CONFIG);
				LOGGER.info("AiCrystal: " + CONFIG_FILE.toAbsolutePath() + " written with the defaults (the owner edits it by hand).");
			}
			text = Files.readString(CONFIG_FILE, StandardCharsets.UTF_8);
		}
		catch (Exception e)
		{
			problem = "cannot read " + CONFIG_FILE + ": " + e.getMessage();
		}
		final Config c = text == null ? new Config(Config.DEFAULT.enabled(), Config.DEFAULT.grades(), Set.of(), Set.of(), Set.of(), Set.of(), problem) : parseConfig(text);
		_config = c; // One write after the whole file was read.
		_configRead = System.currentTimeMillis();
		if (c.error() != null)
		{
			LOGGER.warning("AiCrystal: " + CONFIG_FILE + " - " + c.error());
		}
		return c.error();
	}

	/**
	 * The config of a text (pure, tools\crystal_test). A broken file is not half-applied: the defaults with the error; a key that is not
	 * there - its default; an unknown grade / an empty name - skipped and named in the error.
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
			return new Config(Config.DEFAULT.enabled(), Config.DEFAULT.grades(), Set.of(), Set.of(), Set.of(), Set.of(), "not JSON (" + e.getMessage() + ") - the defaults");
		}
		if (!(root instanceof Map<?, ?>))
		{
			return new Config(Config.DEFAULT.enabled(), Config.DEFAULT.grades(), Set.of(), Set.of(), Set.of(), Set.of(), "not a JSON object - the defaults");
		}
		final List<String> problems = new ArrayList<>();
		final Object fmt = AiData.get(root, "format");
		if ((fmt != null) && (AiData.getInt(root, "format") != FORMAT))
		{
			problems.add("format " + AiData.getInt(root, "format") + " (this code reads " + FORMAT + ")");
		}
		final Object on = AiData.get(root, "enabled");
		final boolean enabled = on == null ? Config.DEFAULT.enabled() : Boolean.TRUE.equals(on);
		if ((on != null) && !(on instanceof Boolean))
		{
			problems.add("enabled is true / false - off");
		}
		Set<Integer> grades = Config.DEFAULT.grades();
		if (AiData.get(root, "grades") != null)
		{
			final Set<Integer> g = new HashSet<>();
			for (Object o : AiData.getList(root, "grades"))
			{
				final int i = AiData.GRADES.indexOf(String.valueOf(o).trim().toUpperCase(Locale.ROOT));
				if ((i >= GRADE_D) && (i <= GRADE_S))
				{
					g.add(i);
				}
				else
				{
					problems.add("grade " + o + " skipped (D, C, B, A, S)");
				}
			}
			grades = Set.copyOf(g);
		}
		final Set<Integer> never = new HashSet<>();
		final Set<String> neverNames = new HashSet<>();
		names(AiData.getList(root, "never"), never, neverNames, "never", problems);
		final Set<Integer> low = new HashSet<>();
		final Set<String> lowNames = new HashSet<>();
		names(AiData.getList(root, "always_low"), low, lowNames, "always_low", problems);
		return new Config(enabled, grades, Set.copyOf(never), Set.copyOf(neverNames), Set.copyOf(low), Set.copyOf(lowNames), problems.isEmpty() ? null : String.join("; ", problems));
	}

	private static void names(List<?> list, Set<Integer> ids, Set<String> names, String key, List<String> problems)
	{
		for (Object o : list)
		{
			if (o instanceof Double d)
			{
				ids.add(d.intValue());
				continue;
			}
			final String s = o == null ? "" : String.valueOf(o).trim();
			final Integer id = number(s);
			if (id != null)
			{
				ids.add(id);
			}
			else if (!s.isEmpty())
			{
				names.add(s.toLowerCase(Locale.ROOT));
			}
			else
			{
				problems.add("an empty entry of " + key + " skipped");
			}
		}
	}

	private static Integer number(String s)
	{
		if ((s == null) || s.isEmpty() || (s.length() > 9) || !s.chars().allMatch(Character::isDigit))
		{
			return null;
		}
		return Integer.valueOf(s);
	}

	private static Tier tierOf(String s)
	{
		return switch (s)
		{
			case "Low" -> Tier.LOW;
			case "Mid" -> Tier.MID;
			case "Top" -> Tier.TOP;
			default -> null;
		};
	}

	// ---------------------------------------------------------------- the verdict

	/** @return the tier of the piece, {@code null} - kb\gear_tier.json does not know it (no grade, not gear, no file) */
	public static Tier tier(int itemId)
	{
		return _tiers.get(itemId);
	}

	/**
	 * The one rule (pure, tools\crystal_test): may a bot break this piece of its own into crystals?
	 * @param name the item's name (for the names of the config), {@code grade} - AiData grade 0..5
	 * @param enchant the enchant level; {@code augmented}, {@code special} (a special ability weapon) - never broken
	 * @param top the runtime top marks of AiData (gear.json top, the top sets) - protected like a Top tier
	 * @return {@code null} - break it; else the reason it stays
	 */
	static String refusal(int itemId, String name, int grade, int enchant, boolean augmented, boolean special, boolean top, Tier tier, Config c)
	{
		if (!c.enabled())
		{
			return "crystallization off (crystals.json)";
		}
		if ((grade < GRADE_D) || (grade > GRADE_S) || !c.grades().contains(grade))
		{
			return "grade not broken";
		}
		final String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
		if (c.never().contains(itemId) || c.neverNames().contains(lower))
		{
			return "never (crystals.json)";
		}
		if (enchant > 0)
		{
			return "enchanted +" + enchant;
		}
		if (augmented)
		{
			return "augmented";
		}
		if (special)
		{
			return "special ability";
		}
		if (c.alwaysLow().contains(itemId) || c.lowNames().contains(lower))
		{
			return null; // The owner's word goes over the table.
		}
		if (top || (tier == Tier.TOP))
		{
			return "top";
		}
		if (tier == null)
		{
			return "no tier";
		}
		return tier == Tier.LOW ? null : "mid";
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
		return refusal(item.getId(), g.name(), g.grade(), item.getEnchantLevel(), item.isAugmented(), AiData.bestowOf(item.getId()) != null, AiData.isTopGear(item.getId()) || AiData.isTopSetPiece(item.getId()), tier(item.getId()), _config);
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

	/** AiBot.tick: a crystallizer's orders and its own Low pieces. */
	static void tick(AiBot bot, Player me)
	{
		AiCrystalDeal.tick(bot, me);
	}

	/** AiTrip: a crystallizer breaks its own Low pieces. @return the candidates left (they send the trip through Giran) */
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

	// ---------------------------------------------------------------- the settings page

	/** The part "crystals" of GET /api/ai/state: the config as read, the tiers, the counts. */
	static Map<String, Object> state()
	{
		final Config c = _config;
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("file", CONFIG_FILE.toString());
		m.put("enabled", c.enabled());
		final List<String> grades = new ArrayList<>();
		for (int g = GRADE_D; g <= GRADE_S; g++)
		{
			if (c.grades().contains(g))
			{
				grades.add(AiData.GRADES.get(g));
			}
		}
		m.put("grades", grades);
		m.put("never", (double) (c.never().size() + c.neverNames().size()));
		m.put("alwaysLow", (double) (c.alwaysLow().size() + c.lowNames().size()));
		m.put("error", c.error());
		m.put("read", _configRead == 0 ? null : new java.text.SimpleDateFormat("dd.MM HH:mm:ss").format(new java.util.Date(_configRead)));
		final Map<String, Object> tiers = new LinkedHashMap<>();
		for (Tier t : Tier.values())
		{
			tiers.put(t.name(), (double) _tiers.values().stream().filter(t::equals).count());
		}
		m.put("tiers", tiers);
		m.put("tierError", _tierError);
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

	/** @return the config as read now (tools\crystal_test) */
	static Config config()
	{
		return _config;
	}
}
