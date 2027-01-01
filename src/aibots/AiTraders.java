/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * T1 (owner quiz 14.12): the goods of the Luxury Shop of Giran (Trader Alexandria, NPC 30098) while the GM shop is closed - Mana Potion,
 * Greater CP Potion, the crystals D - S by default, "dear, and the prices follow the rates of the server - never cheap": the auto price is
 * the reference price x 1.5 x sqrt(the adena rate) (crystals and gemstones - x 1.5 alone, ADR-1011), up to three significant figures; the owner switches every good on / off, sets a price
 * of his own (not below the reference one), adds and removes goods on the settings page (AiConsole, tab "Traders"). The ready shots are
 * not among the defaults (only the craft from crystals and ore); the owner may add any good himself.
 * ADR-0101 (owner quiz 23.12: "the gemstones D - S, on"): the gemstones D - S are defaults too. A default the file has never been offered is
 * added once at load (on, auto price) - the file keeps the defaults already offered ({@code "offered"}), so a good the owner removed does not
 * come back; the format stays 1 (a build of another format sells nothing).
 * One price for the bots and the live player; one way to buy for both - buy(...) over AiSocial.buyFromNpc. The bots' "counter"
 * (counterNpc / counterPrice): the GM shop while it is open, the Luxury Shop while it is closed.
 * Logic (CLAUDE.md 2.3): no Mobius core call - the core types Player / WorldObject are only handed on to AiSocial. Public: the datapack
 * script custom\LuxuryGoods calls open / offers / price / buy. The adena rate is given by the body (AiBotManager: start, //aibot reload).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * The state file {@code data\aibots\traders.json}, {@code "format": 1}:
 * {@code {"format": 1, "traders": [{"npc": 30098, "goods": [{"id": 728, "name": "Mana Potion", "on": true}, {"id": 1459, "name": "...",
 * "on": true, "price": 30000}]}]}} - {@code price} missing or {@code null}: the auto price; {@code name} is written for the reader and
 * ignored when read. This version sells only the record of NPC {@value #LUXURY_NPC}; a record of another NPC is kept in the file as it
 * is (one warning). No file - made with the defaults; a broken file or another format - nothing is sold, one warning, the file is not
 * written over until the owner saves from the page (the broken text is kept beside it once, {@code traders.json.broken}). Written only by
 * the write methods under one lock (a temporary file, then a replace); the readers (the bots, the script) take a volatile immutable
 * snapshot. ADR-0101: {@code "offered": [728, ...]} - the default ids the file has been offered once (missing - the first
 * {@value #LEGACY_DEFAULTS}); any other key of the top object is kept as read.
 */
public final class AiTraders
{
	private static final Logger LOGGER = Logger.getLogger(AiTraders.class.getName());

	/** Trader Alexandria of the Giran Luxury Shop ("Buy miscellaneous goods"; spawns\Giran\GiranNPCs.xml). */
	public static final int LUXURY_NPC = 30098;
	/** The {@code "format"} of traders.json this code reads and writes. */
	static final int FORMAT = 1;
	/** At most this many pieces in one purchase (pieces). */
	public static final int MAX_COUNT = 10_000;
	/** The auto price: the reference price times this (owner quiz 14.12). */
	static final double MARKUP = 1.5;
	static final Path FILE = Path.of("data", "aibots", "traders.json");
	/** A failed replace of the file is tried this many times in all, {@value #WRITE_RETRY_MS} ms apart. */
	private static final int WRITE_TRIES = 5;
	private static final long WRITE_RETRY_MS = 50;
	private static final int ADENA = 57;
	/**
	 * The default goods (ids and names from kb\items.json): Mana Potion, Greater CP Potion, Crystal D, C, B, A, S; ADR-0101 - Gemstone D, C,
	 * B, A, S.
	 */
	static final int[] DEFAULT_IDS =
	{
		728,
		5592,
		1458,
		1459,
		1460,
		1461,
		1462,
		2130,
		2131,
		2132,
		2133,
		2134
	};
	/** ADR-0101: the defaults before the gemstones (the first ones of {@link #DEFAULT_IDS}) - offered to a file that has no {@code "offered"}. */
	static final int LEGACY_DEFAULTS = 7;
	static final String[] DEFAULT_NAMES =
	{
		"Mana Potion",
		"Greater CP Potion",
		"Crystal: D-Grade",
		"Crystal: C-Grade",
		"Crystal: B-Grade",
		"Crystal: A-Grade",
		"Crystal: S Grade",
		"Gemstone D",
		"Gemstone C",
		"Gemstone B",
		"Gemstone A",
		"Gemstone S"
	};
	/** The keys of the file this code reads and writes itself; any other key of the top object is kept as it was read (ADR-0101). */
	private static final List<String> OWN_KEYS = List.of("format", "comment", "offered", "traders");

	/** One good of the Luxury Shop: {@code price} {@code null} - the auto price; a price below 1 or below the reference one is not sold. */
	record Good(int id, String name, boolean on, Integer price)
	{
	}

	/**
	 * The snapshot: the goods of NPC {@value #LUXURY_NPC}, the records of other NPCs as read, the reason nothing is sold ({@code null} - none);
	 * ADR-0101: the defaults already offered to the file (ids) and the other keys of its top object as read (kept on a write).
	 */
	record State(List<Good> goods, List<Object> others, String error, List<Integer> offered, Map<String, Object> extra)
	{
	}

	/** What the live player sees in the window: a good on sale and its price a piece now. */
	public record Offer(int id, String name, int price)
	{
	}

	private static final Object WRITE = new Object();
	private static volatile State _state = new State(List.of(), List.of(), "traders.json not loaded yet", allDefaults(), Map.of());
	/** The adena rate of the server (Rates.ini DropAmountMultiplierByItemId for 57; given by AiBotManager). */
	private static volatile double _adenaRate = 1;

	private AiTraders()
	{
	}

	// ---------------------------------------------------------------- loading

	/**
	 * AiBotManager at the start and in //aibot reload: the adena rate of the server, then traders.json is read (made with the defaults when
	 * there is none).
	 * @param adenaRate the adena drop multiplier of the server (x; below 1 counts as 1 in the auto price)
	 */
	static void load(double adenaRate)
	{
		_adenaRate = Double.isNaN(adenaRate) ? 1 : adenaRate;
		synchronized (WRITE)
		{
			if (!Files.exists(FILE))
			{
				final List<Good> goods = new ArrayList<>();
				for (int i = 0; i < DEFAULT_IDS.length; i++)
				{
					goods.add(new Good(DEFAULT_IDS[i], DEFAULT_NAMES[i], true, null));
				}
				final State made = new State(List.copyOf(goods), List.of(), null, allDefaults(), Map.of());
				final String failed = write(made);
				_state = made;
				LOGGER.info("AiTraders: " + FILE + (failed == null ? " made with the defaults (" + goods.size() + " goods, auto prices)." : " not written (" + failed + ") - the defaults in memory."));
				return;
			}
			_state = read();
			if (_state.error() != null)
			{
				LOGGER.warning("AiTraders: " + _state.error());
			}
			else
			{
				final State read = _state;
				final State full = withDefaults(read);
				if (full != read)
				{
					final String failed = write(full);
					_state = full;
					final List<Integer> added = new ArrayList<>(full.offered());
					added.removeAll(read.offered());
					LOGGER.info("AiTraders: " + FILE + " - the new default good(s) " + added + " offered once (on, auto price)" + (failed == null ? "." : ", in memory only (" + failed + ")."));
				}
				LOGGER.info("AiTraders: " + _state.goods().size() + " good(s) of the Luxury Shop, adena rate x" + _adenaRate + ", the GM shop " + (AiGmShop.open() ? "open - the Luxury Shop sells none of them now." : "closed - the Luxury Shop sells them."));
			}
		}
	}

	/** Reads traders.json: a broken file or another format - no goods and the reason. */
	private static State read()
	{
		final Object root;
		try
		{
			root = AiData.parseJson(Files.readString(FILE, StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			return new State(List.of(), List.of(), FILE + " is not readable JSON (" + e.getMessage() + ") - the Luxury Shop sells nothing until it is saved from the settings page.", allDefaults(), Map.of());
		}
		final Object format = AiData.get(root, "format");
		if (!(format instanceof Double d) || (d.doubleValue() != FORMAT))
		{
			return new State(List.of(), List.of(), FILE + " has format " + format + ", this build reads only " + FORMAT + " - the Luxury Shop sells nothing until it is saved from the settings page.", allDefaults(), Map.of());
		}
		final List<Good> goods = new ArrayList<>();
		final List<Object> others = new ArrayList<>();
		boolean seen = false;
		for (Object t : AiData.getList(root, "traders"))
		{
			if (!(AiData.get(t, "npc") instanceof Double npcId) || (npcId.intValue() != LUXURY_NPC) || seen)
			{
				others.add(t);
				LOGGER.warning("AiTraders: " + FILE + " - the record of NPC " + AiData.get(t, "npc") + " is kept in the file but not used (this build sells only at NPC " + LUXURY_NPC + ", one record).");
				continue;
			}
			seen = true;
			for (Object o : AiData.getList(t, "goods"))
			{
				final Good g = good(o);
				if (g == null)
				{
					LOGGER.warning("AiTraders: " + FILE + " - a good without a numeric id is skipped: " + AiLlm.toJsonText(o));
				}
				else if (find(goods, g.id()) != null)
				{
					LOGGER.warning("AiTraders: " + FILE + " - item " + g.id() + " is listed twice, the first one is used.");
				}
				else
				{
					goods.add(g);
					if ((g.price() != null) && (live(g, _adenaRate) < 0))
					{
						LOGGER.warning("AiTraders: " + FILE + " - item " + g.id() + " has the price " + g.price() + " (below 1 or below the reference price " + ref(g.id()) + ") - it is not sold.");
					}
				}
			}
		}
		final Map<String, Object> extra = new LinkedHashMap<>();
		if (root instanceof Map<?, ?> map)
		{
			for (Map.Entry<?, ?> e : map.entrySet())
			{
				if (!OWN_KEYS.contains(String.valueOf(e.getKey())))
				{
					extra.put(String.valueOf(e.getKey()), e.getValue());
				}
			}
		}
		return new State(List.copyOf(goods), List.copyOf(others), null, offeredOf(AiData.get(root, "offered")), java.util.Collections.unmodifiableMap(extra));
	}

	/**
	 * ADR-0101: the defaults the file has been offered - its list {@code "offered"} (the numbers of it); a file without that list (written
	 * before the gemstones) has been offered the first {@value #LEGACY_DEFAULTS} defaults.
	 */
	static List<Integer> offeredOf(Object offered)
	{
		final List<Integer> out = new ArrayList<>();
		if (!(offered instanceof List<?> list))
		{
			for (int i = 0; i < LEGACY_DEFAULTS; i++)
			{
				out.add(DEFAULT_IDS[i]);
			}
			return List.copyOf(out);
		}
		for (Object o : list)
		{
			if ((o instanceof Double d) && (d == Math.rint(d)) && !out.contains(d.intValue()))
			{
				out.add(d.intValue());
			}
		}
		return List.copyOf(out);
	}

	/** @return every default id - offered all at once (a new file, a list the owner saved over a broken file) */
	static List<Integer> allDefaults()
	{
		final List<Integer> out = new ArrayList<>();
		for (int id : DEFAULT_IDS)
		{
			out.add(id);
		}
		return List.copyOf(out);
	}

	/**
	 * ADR-0101: the state with every default it has never been offered - added at the end of the list (on, auto price) unless it is listed
	 * already, and marked offered; a default once offered is never added again (the owner may have removed it). The same state when nothing
	 * is new.
	 */
	static State withDefaults(State s)
	{
		final List<Good> goods = new ArrayList<>(s.goods());
		final List<Integer> offered = new ArrayList<>(s.offered());
		for (int i = 0; i < DEFAULT_IDS.length; i++)
		{
			if (offered.contains(DEFAULT_IDS[i]))
			{
				continue;
			}
			offered.add(DEFAULT_IDS[i]);
			if (find(goods, DEFAULT_IDS[i]) == null)
			{
				goods.add(new Good(DEFAULT_IDS[i], DEFAULT_NAMES[i], true, null));
			}
		}
		return offered.size() == s.offered().size() ? s : new State(List.copyOf(goods), s.others(), s.error(), List.copyOf(offered), s.extra());
	}

	/** One good of the file, or {@code null} without a numeric id. A price that is not a whole number of adena is kept as 0 (not sold). */
	private static Good good(Object o)
	{
		if (!(AiData.get(o, "id") instanceof Double id))
		{
			return null;
		}
		final Object p = AiData.get(o, "price");
		Integer price = null;
		if (p != null)
		{
			price = (p instanceof Double d) && (d == Math.rint(d)) && (d <= Integer.MAX_VALUE) && (d >= Integer.MIN_VALUE) ? d.intValue() : 0;
		}
		return new Good(id.intValue(), AiData.getString(o, "name", ""), AiData.getBoolean(o, "on", true), price);
	}

	private static Good find(List<Good> goods, int itemId)
	{
		for (Good g : goods)
		{
			if (g.id() == itemId)
			{
				return g;
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- prices

	/** @return the adena rate the auto prices follow now */
	static double adenaRate()
	{
		return _adenaRate;
	}

	/** @return is the Luxury Shop selling (the GM shop is closed - life.ini GmShop) */
	public static boolean open()
	{
		return !AiGmShop.open();
	}

	/**
	 * The auto price of one piece: {@code ref x 1.5 x sqrt(max(1, adenaRate))}, rounded up to three significant figures, never below
	 * {@code ref x 1.5}.
	 * @return adena a piece, -1 for a reference price below 1
	 */
	static int auto(int ref, double adenaRate)
	{
		if (ref < 1)
		{
			return -1;
		}
		final double rate = Double.isNaN(adenaRate) ? 1 : Math.max(1, adenaRate);
		final long floor = up3((long) Math.ceil(ref * MARKUP));
		final long price = Math.max(floor, up3((long) Math.ceil((ref * MARKUP * Math.sqrt(rate)) - 1e-9)));
		return (int) Math.min(Integer.MAX_VALUE, price);
	}

	/**
	 * ADR-1011 (owner quiz 01.01.2027: "remove the rate mark-up"): the grade crystals and gemstones - what the bots' shots and crafts are
	 * made of - cost the reference price x 1.5 at any adena rate (x5: a D crystal 980 instead of 2 190, a quarter of all the bots spent).
	 */
	static boolean plain(int itemId)
	{
		return ((itemId >= 1458) && (itemId <= 1462)) || ((itemId >= 2130) && (itemId <= 2134));
	}

	/** The auto price of this item: {@link #auto(int, double)}, the crystals and gemstones ({@link #plain}) - without the rate. */
	static int auto(int itemId, int ref, double adenaRate)
	{
		return auto(ref, plain(itemId) ? 1 : adenaRate);
	}

	/** @return {@code value} rounded up to three significant figures (999 -> 999, 1001 -> 1010, 4875 -> 4880) */
	static long up3(long value)
	{
		long step = 1;
		while ((value / step) >= 1000)
		{
			step *= 10;
		}
		return ((value + step - 1) / step) * step;
	}

	/** @return the reference price of the item (AiSupply.price), -1 when the KB knows none */
	static int ref(int itemId)
	{
		if (itemId == AiBrain.MANA_POTION)
		{
			return AiSupply.price(itemId);
		}
		final AiKb.Item it = AiKb.getItem(itemId);
		final AiData.Supply s = AiData.getSupply(itemId);
		return ((it != null) && (it.price() > 0)) || ((s != null) && (s.price() > 0)) ? AiSupply.price(itemId) : -1;
	}

	/** @return what one piece of the good costs at this rate (on or off): its own price, else the auto one; -1 - not sold at any price */
	private static int live(Good g, double adenaRate)
	{
		final int ref = ref(g.id());
		if (g.price() == null)
		{
			return auto(g.id(), ref, adenaRate);
		}
		return (g.price() < 1) || (g.price() < ref) ? -1 : g.price();
	}

	/** @return adena a piece of the item in the Luxury Shop now; -1 - the GM shop is open, the item is not listed or switched off */
	public static int price(int itemId)
	{
		if (!open())
		{
			return -1;
		}
		final Good g = find(_state.goods(), itemId);
		return (g == null) || !g.on() ? -1 : live(g, _adenaRate);
	}

	/** @return the ids of the goods on sale now (empty while the GM shop is open) - the window of the live player */
	private static List<Integer> offerIds()
	{
		final List<Integer> out = new ArrayList<>();
		for (Offer o : offers())
		{
			out.add(o.id());
		}
		return out;
	}

	public static List<Offer> offers()
	{
		final List<Offer> out = new ArrayList<>();
		if (!open())
		{
			return out;
		}
		for (Good g : _state.goods())
		{
			final int price = g.on() ? live(g, _adenaRate) : -1;
			if (price > 0)
			{
				out.add(new Offer(g.id(), AiSupply.name(g.id()), price));
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- the bots' counter

	/** @return the NPC a bot buys the counter goods from: the GM shop while it is open, the Luxury Shop while it is closed */
	static int counterNpc()
	{
		return AiGmShop.open() ? AiGmShop.NPC_ID : LUXURY_NPC;
	}

	/** @return adena a piece at the counter now: the GM shop's price while it is open, the Luxury Shop's while it is closed; -1 - not sold there */
	static int counterPrice(int itemId)
	{
		return AiGmShop.open() ? AiBrain.gmBotPrice(itemId) : price(itemId);
	}

	/** @return is a purchase at this NPC a purchase of the Luxury Shop goods (it is open and the NPC is {@value #LUXURY_NPC}) - then only {@link #buy} */
	static boolean luxuryAt(int npcId)
	{
		return (npcId == LUXURY_NPC) && open();
	}

	// ---------------------------------------------------------------- the purchase

	/**
	 * The only way to buy the Luxury Shop goods, for the live player and the bot: the shop sells (the GM shop is closed), the good is on,
	 * the price of this moment, 1 - {@value #MAX_COUNT} pieces, the cost in {@code long}; then AiSocial.buyFromNpc (the bag, the weight and
	 * the adena are checked there). The caller gives the NPC {@value #LUXURY_NPC} it stands at.
	 * @return {@code null} - bought, else the reason in English
	 */
	public static String buy(Player player, WorldObject npc, int itemId, int count)
	{
		if (!open())
		{
			return "These goods are sold by the GM Shop now.";
		}
		final int price = price(itemId);
		if (price < 1)
		{
			return "This item is not sold now.";
		}
		if ((count < 1) || (count > MAX_COUNT))
		{
			return "Buy from 1 to " + String.format(Locale.US, "%,d", MAX_COUNT) + " pieces at a time.";
		}
		final long cost = (long) price * count;
		if (cost > Integer.MAX_VALUE)
		{
			return "Too dear for one purchase - buy fewer pieces.";
		}
		if ((player == null) || (npc == null))
		{
			return "Nobody to buy from.";
		}
		return AiSocial.buyFromNpc(player, itemId, count, price, npc) ? null : "Not enough adena, no free slot in the bag or the goods are too heavy.";
	}

	// ---------------------------------------------------------------- the settings page (AiConsole)

	/**
	 * The block {@code traders} of the settings page: {@code open}, {@code adenaRate}, {@code error} (or {@code null}) and {@code goods} -
	 * {@code {id, name, on, price | null, auto, ref, live}} ({@code auto} / {@code ref} -1 without a reference price, {@code live} the
	 * price a piece now, -1 - not sold now).
	 */
	static Map<String, Object> state()
	{
		final State s = _state;
		final double rate = _adenaRate;
		final List<Object> goods = new ArrayList<>();
		for (Good g : s.goods())
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", g.id());
			m.put("name", nameOf(g));
			m.put("on", g.on());
			m.put("price", g.price());
			m.put("auto", auto(g.id(), ref(g.id()), rate));
			m.put("ref", ref(g.id()));
			m.put("live", open() && g.on() ? live(g, rate) : -1);
			goods.add(m);
		}
		final Map<String, Object> out = new LinkedHashMap<>();
		out.put("open", open());
		out.put("adenaRate", rate);
		out.put("error", s.error());
		out.put("goods", goods);
		return out;
	}

	/** Switches a listed good on / off. @return {@code null} or the reason in English */
	static String setOn(int itemId, boolean on)
	{
		synchronized (WRITE)
		{
			final Good g = find(_state.goods(), itemId);
			if (g == null)
			{
				return "Item " + itemId + " is not in the list.";
			}
			return replace(itemId, new Good(itemId, nameOf(g), on, g.price()));
		}
	}

	/** Sets a price of its own (adena a piece): 1 or more and not below the reference price. @return {@code null} or the reason in English */
	static String setPrice(int itemId, int price)
	{
		synchronized (WRITE)
		{
			final Good g = find(_state.goods(), itemId);
			if (g == null)
			{
				return "Item " + itemId + " is not in the list.";
			}
			if (!AiKb.isReady())
			{
				return "The item base is still loading - try again in a minute."; // Without it the reference price is unknown and any price would pass.
			}
			final String bad = badPrice(itemId, price);
			return bad != null ? bad : replace(itemId, new Good(itemId, nameOf(g), g.on(), price));
		}
	}

	/** Back to the auto price. @return {@code null} or the reason in English */
	static String resetPrice(int itemId)
	{
		synchronized (WRITE)
		{
			final Good g = find(_state.goods(), itemId);
			if (g == null)
			{
				return "Item " + itemId + " is not in the list.";
			}
			if (!AiKb.isReady())
			{
				return "The item base is still loading - try again in a minute.";
			}
			if (ref(itemId) < 1)
			{
				return "Item " + itemId + " has no reference price - it needs a price of its own.";
			}
			return replace(itemId, new Good(itemId, nameOf(g), g.on(), null));
		}
	}

	/**
	 * Adds a good, switched on: the item is in the KB, it is not adena, it has a reference price of 1 or more or {@code price} is given.
	 * @param price a price of its own (adena a piece), -1 - the auto price
	 * @return {@code null} or the reason in English
	 */
	static String add(int itemId, int price)
	{
		synchronized (WRITE)
		{
			if (itemId == ADENA)
			{
				return "Adena is not a good.";
			}
			if (!AiKb.isReady())
			{
				return "The item base is still loading - try again in a minute.";
			}
			if (AiKb.getItem(itemId) == null)
			{
				return "There is no item " + itemId + " in the item base.";
			}
			if (find(_state.goods(), itemId) != null)
			{
				return "Item " + itemId + " is in the list already.";
			}
			if ((price == -1) && (ref(itemId) < 1))
			{
				return "Item " + itemId + " has no reference price - give it a price of its own.";
			}
			if (price != -1)
			{
				final String bad = badPrice(itemId, price);
				if (bad != null)
				{
					return bad;
				}
			}
			final List<Good> goods = new ArrayList<>(_state.goods());
			goods.add(new Good(itemId, AiSupply.name(itemId), true, price == -1 ? null : price));
			return commit(goods);
		}
	}

	/** Removes a good from the list. @return {@code null} or the reason in English */
	static String remove(int itemId)
	{
		synchronized (WRITE)
		{
			final List<Good> goods = new ArrayList<>(_state.goods());
			if (!goods.removeIf(g -> g.id() == itemId))
			{
				return "Item " + itemId + " is not in the list.";
			}
			return commit(goods);
		}
	}

	/** @return {@code null} for a price that may be set, else the reason: below 1 adena, below the reference price */
	static String badPrice(int itemId, int price)
	{
		if (price < 1)
		{
			return "The price must be 1 adena or more - nothing is given away.";
		}
		final int ref = ref(itemId);
		if (price < ref)
		{
			return "The price " + price + " is below the reference price " + ref + " - a merchant buys the item back for half of it, it would be resold.";
		}
		return null;
	}

	private static String nameOf(Good g)
	{
		final AiKb.Item it = AiKb.getItem(g.id());
		return it != null ? it.name() : (g.name().isEmpty() ? AiSupply.name(g.id()) : g.name());
	}

	/** Under WRITE: the list with one good replaced. */
	private static String replace(int itemId, Good next)
	{
		final List<Good> goods = new ArrayList<>(_state.goods());
		for (int i = 0; i < goods.size(); i++)
		{
			if (goods.get(i).id() == itemId)
			{
				goods.set(i, next);
			}
		}
		return commit(goods);
	}

	/** Under WRITE: writes the new list (a broken file is kept beside it once) and publishes it only when written. */
	private static String commit(List<Good> goods)
	{
		final State current = _state;
		final State next = new State(List.copyOf(goods), current.others(), null, current.offered(), current.extra()); // A broken file: all defaults count as offered (allDefaults in read).
		if ((current.error() != null) && Files.exists(FILE))
		{
			try
			{
				final Path kept = FILE.resolveSibling(FILE.getFileName() + ".broken");
				if (!Files.exists(kept))
				{
					Files.copy(FILE, kept);
					LOGGER.warning("AiTraders: the unreadable " + FILE + " is kept as " + kept + " - the settings page writes a new one.");
				}
			}
			catch (Exception e)
			{
				return "Cannot keep the unreadable traders.json aside: " + e.getMessage();
			}
		}
		final String failed = write(next);
		if (failed != null)
		{
			return failed;
		}
		final List<Integer> before = offerIds();
		_state = next;
		AiShopNews.tell("Luxury shop", before, offerIds(), null); // ADR-1005 (owner 28.12): what appeared and what is gone - in the server log.
		return null;
	}

	/**
	 * Writes the file (a temporary file, then a replace; the replace is tried again up to {@value #WRITE_TRIES} times - Windows may hold the
	 * old file a moment, e.g. a virus scanner). @return {@code null} or the reason
	 */
	private static String write(State s)
	{
		Exception last = null;
		for (int attempt = 0; attempt < WRITE_TRIES; attempt++)
		{
			try
			{
				if (FILE.getParent() != null)
				{
					Files.createDirectories(FILE.getParent());
				}
				final Path tmp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
				Files.writeString(tmp, text(s), StandardCharsets.UTF_8);
				Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
				return null;
			}
			catch (Exception e)
			{
				last = e;
				try
				{
					Thread.sleep(WRITE_RETRY_MS);
				}
				catch (InterruptedException ie)
				{
					Thread.currentThread().interrupt();
					break;
				}
			}
		}
		final String why = last == null ? "interrupted" : last.getClass().getSimpleName() + " " + last.getMessage();
		LOGGER.warning("AiTraders: cannot write " + FILE.toAbsolutePath() + ": " + why);
		return "Cannot write traders.json: " + why;
	}

	/** The text of the file: one good a line; the records of other NPCs as they were read. */
	static String text(State s)
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("{\"format\": ").append(FORMAT).append(",\r\n");
		sb.append(" \"comment\": \"Goods of the Giran Luxury Shop (NPC ").append(LUXURY_NPC).append("), sold only while the GM shop is closed (life.ini GmShop = false). on - sold; price - adena a piece of your own (1 or more, not below the reference price); no price - auto: the reference price x 1.5 x sqrt(the adena rate). offered - the default goods this file has been offered once (a default not listed there is added at the next load; to stop selling one, remove it from goods, not from offered). Written by the settings page; after a hand edit - //aibot reload.\",\r\n");
		sb.append(" \"offered\": [");
		for (int i = 0; i < s.offered().size(); i++)
		{
			sb.append(i == 0 ? "" : ", ").append(s.offered().get(i));
		}
		sb.append("],\r\n");
		for (Map.Entry<String, Object> e : s.extra().entrySet())
		{
			sb.append(' ').append(quote(e.getKey())).append(": ").append(AiLlm.toJsonText(e.getValue())).append(",\r\n");
		}
		sb.append(" \"traders\": [{\"npc\": ").append(LUXURY_NPC).append(", \"goods\": [");
		for (int i = 0; i < s.goods().size(); i++)
		{
			final Good g = s.goods().get(i);
			sb.append(i == 0 ? "\r\n" : ",\r\n").append("   {\"id\": ").append(g.id()).append(", \"name\": ").append(quote(g.name())).append(", \"on\": ").append(g.on());
			if (g.price() != null)
			{
				sb.append(", \"price\": ").append(g.price());
			}
			sb.append('}');
		}
		sb.append("\r\n ]}");
		for (Object o : s.others())
		{
			sb.append(",\r\n  ").append(AiLlm.toJsonText(o));
		}
		sb.append("]}\r\n");
		return sb.toString();
	}

	private static String quote(String text)
	{
		final StringBuilder sb = new StringBuilder("\"");
		for (char c : text.toCharArray())
		{
			if ((c == '"') || (c == '\\'))
			{
				sb.append('\\').append(c);
			}
			else if (c < 0x20)
			{
				sb.append(String.format("\\u%04x", (int) c));
			}
			else
			{
				sb.append(c);
			}
		}
		return sb.append('"').toString();
	}
}
