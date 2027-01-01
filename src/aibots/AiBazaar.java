/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 15.11e - the Market (user 15.11: "let's make an NPC Market where the bots put their offers to buy and to sell, and the player
 * and the bots look at them and buy right there; the buyer pays what the seller wants and gets the item into his bag, the seller's
 * item may lie in his warehouse or his bag; no buying without enough means - an error; an item gone from the seller - the lot is gone;
 * several items in one lot; open from Alt+B for players and bots; check that nothing can be duplicated").
 * Quiz answers (15.11): items go through the market, the chat ads call to it; NPC in every big town, Alt+B anywhere out of a fight;
 * lots of an offline player are sold too (through the database - his login waits for the deal); 48 h, 10 lots (Core 16.11b: no limit), no fee; "per unit"
 * tick - every item its own unit price (adena / barter), else the bundle whole; the minimum enchant of a wanted item; a "Buy" tab
 * (WTB: the owner pays adena for items); a message on the screen + the history, an offline seller sees his sales at login.
 * Body file (CLAUDE.md 2.3): core calls allowed - inventories, warehouses, item containers, the database through ItemContainer.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.OptionData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PrivateStoreType;
import org.l2jmobius.gameserver.entity.item.Armor;
import org.l2jmobius.gameserver.entity.item.EtcItem;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.Weapon;
import org.l2jmobius.gameserver.entity.item.enums.BodyPart;
import org.l2jmobius.gameserver.entity.item.type.EtcItemType;
import org.l2jmobius.gameserver.entity.item.enums.ItemLocation;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.ItemContainer;
import org.l2jmobius.gameserver.mechanics.options.Options;
import org.l2jmobius.gameserver.mechanics.stats.functions.AbstractFunction;
import org.l2jmobius.gameserver.network.serverpackets.ExShowScreenMessage;

/**
 * The Market (ARCHITECTURE 18u): lots "I give [items] - I want [adena + items]" of players and bots.
 * <ul>
 * <li><b>SELL lot</b>: the owner's items (his bag or warehouse; an exact item for gear - its enchant and augmentation; any stack for
 * stackables); the price in adena and / or items (barter, with a minimum enchant). Per unit: every line its own unit price, the taker
 * takes any count of any line; else the bundle is taken whole.</li>
 * <li><b>BUY lot</b> (WTB): the items the owner wants (minimum enchant); he pays adena - per unit of every line, or for the bundle.</li>
 * <li><b>Nothing is reserved</b>: the goods stay with the owner until a deal; a lot whose goods / adena the owner no longer has is not
 * offered (and is dropped once its owner is online and still lacks them).</li>
 * <li><b>A deal</b> (under one lock): both sides are checked again, then every piece moves with {@code ItemContainer#transferItem} -
 * the core's own move (stack merge, the database row, the object). A failed move rolls the done ones back. An offline side is an
 * item container of his database rows ({@link OfflineBox}: bag / warehouse), written back and dropped from the world after the deal;
 * his login (hook H8 {@link #loginGate}) waits for a running deal and a deal never starts while he is logging in.</li>
 * <li><b>Stored</b> in {@code data/aibots/market.json} (lots, history); a lot lives {@value #LOT_HOURS} h, any number of lots a
 * character (Core 16.11b, user: "let's lift the limit of lots"), no fee.</li>
 * <li><b>Core 16.11d - a barter offer</b> ({@link Offer}; user 16.11: "they may have no money but offer a roughly equal swap - a Tallum
 * part for my Dark Crystal; between themselves too; sometimes a little less, sometimes a little more; the difference in resources, adena,
 * enchant scrolls"): someone offers his items + adena for (a part of) a SELL lot; the owner accepts (the deal is {@link #take} with the
 * offer as the price - the same checks and moves) or declines; at most {@value #MAX_OFFERS_LOT} offers a lot, {@value #OFFER_HOURS} h.</li>
 * </ul>
 */
public final class AiBazaar
{
	private static final Logger LOGGER = Logger.getLogger(AiBazaar.class.getName());
	static final int ADENA = 57;
	static final int LOT_HOURS = 48;
	static final long LOT_LIFE_MS = LOT_HOURS * 3_600_000L;
	static final int MAX_LINES = 8;
	static final int MAX_WANTS = 6;
	/** A private lot made for one player after a bargain in whispers lives this long. */
	static final long RESERVE_MS = 15 * 60_000L;
	private static final int HISTORY_PER_CHAR = 40;
	private static final long LOGIN_GATE_MS = 120_000;
	private static final long OFFLINE_CACHE_MS = 60_000;
	private static final Path FILE = Path.of("data", "aibots", "market.json");
	/** Core 16.11d: offers a lot holds at most; an offer lives this long (or until its lot is gone). */
	static final int MAX_OFFERS_LOT = 5;
	static final int OFFER_HOURS = 24;
	static final long OFFER_LIFE_MS = OFFER_HOURS * 3_600_000L;
	/** Core 16.11d: bot offers a player gets in an hour at most (no spam). */
	static final int BOT_OFFERS_HOUR = 6;
	/** Every deal, every post and every removal runs under this lock; the login gate takes it too. */
	private static final Object LOCK = new Object();

	enum Kind
	{
		SELL,
		BUY
	}

	/** An item wanted / paid: id, count, the minimum enchant (0 = any). */
	record Want(int itemId, int count, int minEnchant)
	{
	}

	/**
	 * One line of a lot. SELL: the owner's item (objectId of the exact item for gear, 0 for a stack), its enchant / augmentation as
	 * listed. BUY: the wanted item, {@code enchant} = the minimum enchant. Per unit: {@code unitAdena} + {@code unitItems} per piece.
	 */
	static final class Line
	{
		final int itemId;
		int count;
		final int enchant;
		final int objectId;
		final int augment;
		long unitAdena;
		final List<Want> unitItems = new ArrayList<>();

		Line(int itemId, int count, int enchant, int objectId, int augment)
		{
			this.itemId = itemId;
			this.count = count;
			this.enchant = enchant;
			this.objectId = objectId;
			this.augment = augment;
		}

		boolean hasUnitPrice()
		{
			return (unitAdena > 0) || !unitItems.isEmpty();
		}
	}

	static final class Lot
	{
		final int id;
		final Kind kind;
		final int ownerId;
		final String owner;
		final boolean bot;
		final boolean perUnit;
		final long created;
		final long expires;
		final List<Line> lines = new ArrayList<>();
		/** The bundle price: SELL - paid by the taker; BUY - paid by the owner. */
		long adena;
		/** The bundle barter (SELL): items the taker gives. */
		final List<Want> items = new ArrayList<>();
		/** A private lot: only this character sees and takes it, until {@link #reservedUntil}. */
		String reservedFor;
		long reservedUntil;

		Lot(int id, Kind kind, int ownerId, String owner, boolean bot, boolean perUnit, long created, long expires)
		{
			this.id = id;
			this.kind = kind;
			this.ownerId = ownerId;
			this.owner = owner;
			this.bot = bot;
			this.perUnit = perUnit;
			this.created = created;
			this.expires = expires;
		}

		boolean barter()
		{
			if (!items.isEmpty())
			{
				return true;
			}
			for (Line l : lines)
			{
				if (!l.unitItems.isEmpty())
				{
					return true;
				}
			}
			return false;
		}

		/** The whole hours the lot has left. */
		int hours()
		{
			return (int) Math.max(0, (expires - System.currentTimeMillis()) / 3_600_000L);
		}

		boolean visibleTo(String name)
		{
			if (!AiCraftLab.sameMarket(owner, name))
			{
				return false; // Core 28.11: the lab's own Market.
			}
			return (reservedFor == null) || (reservedUntil < System.currentTimeMillis()) || reservedFor.equalsIgnoreCase(name) || owner.equalsIgnoreCase(name);
		}
	}

	/**
	 * Core 16.11d: a barter offer on a SELL lot - {@code from} gives {@link #items} (minimum enchant = the enchant he offers) + {@link #adena}
	 * for {@link #qty} of every line of the lot (a bundle - all of it).
	 */
	static final class Offer
	{
		final int id;
		final int lotId;
		final int fromId;
		final String from;
		final boolean bot;
		final int[] qty;
		final List<Want> items = new ArrayList<>();
		final long adena;
		final long created;
		final long expires;
		final String note;

		Offer(int id, int lotId, int fromId, String from, boolean bot, int[] qty, long adena, long created, long expires, String note)
		{
			this.id = id;
			this.lotId = lotId;
			this.fromId = fromId;
			this.from = from;
			this.bot = bot;
			this.qty = qty;
			this.adena = adena;
			this.created = created;
			this.expires = expires;
			this.note = note == null ? "" : note;
		}
	}

	/** One line of a character's history. */
	record Hist(long time, int charId, String text, boolean seen)
	{
	}

	private static final Map<Integer, Lot> LOTS = new ConcurrentHashMap<>();
	private static final Map<Integer, Offer> OFFERS = new ConcurrentHashMap<>();
	private static volatile int _nextOffer = 1;
	private static final Map<Integer, Deque<Hist>> HISTORY = new ConcurrentHashMap<>();
	private static final Map<Integer, Long> LOGGING_IN = new ConcurrentHashMap<>();
	/** Characters that left the game lately: their logout may still be writing their items - no offline deal for {@value #LEFT_MS} ms. */
	private static final Map<Integer, Long> LEFT = new ConcurrentHashMap<>();
	private static final long LEFT_MS = 60_000;
	private static final Map<Integer, Snapshot> OFFLINE = new ConcurrentHashMap<>();
	/** ADR-0078 (owner quiz 17.12): the records "stood" - (character id << 32 | shot recipe id) -> the expiry of the lot it stood in (ms); read without {@link #LOCK}. */
	private static final Map<Long, Long> STOOD = new ConcurrentHashMap<>();
	/** ADR-0078: records "stood" at most; past it the one with the oldest time goes. */
	static final int STOOD_MAX = 2000;
	private static volatile int _nextId = 1;
	private static volatile boolean _loaded;

	private AiBazaar()
	{
	}

	// ---------------------------------------------------------------- start, login

	/** Loads the market, sweeps expired lots every 5 min, shows the history to players at login. */
	static synchronized void init()
	{
		if (_loaded)
		{
			return;
		}
		_loaded = true;
		load();
		ThreadPool.scheduleAtFixedRate(AiBazaar::sweep, 30_000, 300_000); // Core 15.11f: the first sweep soon after the start (stale owners).
		org.l2jmobius.gameserver.mechanics.events.Containers.Global().addListener(new org.l2jmobius.gameserver.mechanics.events.listeners.ConsumerEventListener(org.l2jmobius.gameserver.mechanics.events.Containers.Global(), org.l2jmobius.gameserver.mechanics.events.EventType.ON_PLAYER_LOGIN, (org.l2jmobius.gameserver.mechanics.events.holders.actor.player.OnPlayerLogin e) -> onLogin(e.getPlayer()), AiBazaar.class));
		org.l2jmobius.gameserver.mechanics.events.Containers.Global().addListener(new org.l2jmobius.gameserver.mechanics.events.listeners.ConsumerEventListener(org.l2jmobius.gameserver.mechanics.events.Containers.Global(), org.l2jmobius.gameserver.mechanics.events.EventType.ON_PLAYER_LOGOUT, (org.l2jmobius.gameserver.mechanics.events.holders.actor.player.OnPlayerLogout e) -> left(e.getPlayer()), AiBazaar.class));
		LOGGER.info("AiBazaar: the market - " + LOTS.size() + " lot(s), " + OFFERS.size() + " offer(s), " + HISTORY.size() + " character(s) with history.");
	}

	/**
	 * Hook H8 (CharacterSelect, before the character is loaded from the database): waits for a market deal on this character's rows to
	 * end and marks him as logging in - no offline deal starts for him now.
	 */
	public static void loginGate(int objectId)
	{
		synchronized (LOCK)
		{
			LOGGING_IN.put(objectId, System.currentTimeMillis());
			OFFLINE.remove(objectId);
		}
	}

	private static void onLogin(Player player)
	{
		if (player == null)
		{
			return;
		}
		LOGGING_IN.remove(player.getObjectId());
		if (AiBotManager.getInstance().isBot(player))
		{
			return;
		}
		// Core 16.11e (user: "if I left before I got the buffs - at my next login the bot offers the money back or buffs for the sum"):
		// the bots that owe him ask, the ones he owes remind, a wiped bot's debt is told (system chat).
		ThreadPool.schedule(() ->
		{
			if (!player.isOnline())
			{
				return;
			}
			try
			{
				for (String line : AiBuffs.onPlayerLogin(player))
				{
					player.sendMessage(line);
				}
			}
			catch (Exception e)
			{
				LOGGER.warning("AiBazaar: buff debts at the login of " + player.getName() + ": " + e);
			}
		}, 12_000);
		final List<String> unseen = new ArrayList<>();
		synchronized (LOCK)
		{
			final Deque<Hist> h = HISTORY.get(player.getObjectId());
			if (h != null)
			{
				final List<Hist> all = new ArrayList<>(h);
				h.clear();
				for (Hist x : all)
				{
					if (!x.seen())
					{
						unseen.add(x.text());
					}
					h.addLast(new Hist(x.time(), x.charId(), x.text(), true));
				}
			}
		}
		if (!unseen.isEmpty())
		{
			ThreadPool.schedule(() ->
			{
				player.sendMessage("Market: while you were away (" + unseen.size() + "):");
				for (String s : unseen)
				{
					player.sendMessage("Market: " + s);
				}
				player.sendPacket(new ExShowScreenMessage("Market: " + unseen.size() + " deal(s) while you were away - Alt+B, Market, My lots", 8000));
			}, 8000);
			save();
		}
	}

	private static void left(Player player)
	{
		if (player != null)
		{
			LEFT.put(player.getObjectId(), System.currentTimeMillis());
			OFFLINE.remove(player.getObjectId());
		}
	}

	/** Logging in, or left less than {@value #LEFT_MS} ms ago (the logout may still be writing his items). */
	private static boolean loggingIn(int objectId)
	{
		final Long gone = LEFT.get(objectId);
		if (gone != null)
		{
			if ((System.currentTimeMillis() - gone) < LEFT_MS)
			{
				return true;
			}
			LEFT.remove(objectId);
		}
		return loggingIn0(objectId);
	}

	private static boolean loggingIn0(int objectId)
	{
		final Long t = LOGGING_IN.get(objectId);
		if ((t != null) && ((System.currentTimeMillis() - t) > LOGIN_GATE_MS))
		{
			LOGGING_IN.remove(objectId);
			return World.getPlayer(objectId) != null;
		}
		return t != null;
	}

	// ---------------------------------------------------------------- reading

	static Collection<Lot> lots()
	{
		return LOTS.values();
	}

	/** Core 28.11 (user): the lots this character's Market shows - the lab's own for its bots, the main one for everybody else. */
	static List<Lot> lotsFor(String name)
	{
		final List<Lot> out = new ArrayList<>();
		final boolean lab = AiCraftLab.labSide(name); // ADR-0091: asked once, not for every lot.
		for (Lot l : lots())
		{
			if (AiCraftLab.labSide(l.owner) == lab)
			{
				out.add(l);
			}
		}
		return out;
	}

	static Lot get(int id)
	{
		return LOTS.get(id);
	}

	static List<Lot> lotsOf(int ownerId)
	{
		final List<Lot> out = new ArrayList<>();
		for (Lot l : LOTS.values())
		{
			if (l.ownerId == ownerId)
			{
				out.add(l);
			}
		}
		out.sort(Comparator.comparingLong((Lot l) -> l.created).reversed());
		return out;
	}

	static List<Hist> history(int charId)
	{
		final Deque<Hist> h = HISTORY.get(charId);
		return h == null ? List.of() : new ArrayList<>(h);
	}

	/** The owner online (a bot or a player in the game), or null. */
	static Player onlineOwner(Lot lot)
	{
		final Player p = World.getPlayer(lot.ownerId);
		return (p != null) && p.isOnline() ? p : null;
	}

	/** What an offline character holds - item id -> count (bag + warehouse, not worn), object ids; read from the database. */
	record Snapshot(long at, Map<Integer, Long> counts, Set<Integer> objects)
	{
	}

	/**
	 * Read only (a plain SELECT - no item objects, nothing written, nothing in the world): a view may run while the character logs in
	 * or out; only a deal ({@link #take}) touches his rows, under the lock and the login gate.
	 */
	private static Snapshot offlineSnapshot(int charId)
	{
		final Snapshot s = OFFLINE.get(charId);
		if ((s != null) && ((System.currentTimeMillis() - s.at()) < OFFLINE_CACHE_MS))
		{
			return s;
		}
		final Map<Integer, Long> counts = new HashMap<>();
		final Set<Integer> objects = new HashSet<>();
		try (java.sql.Connection con = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
			java.sql.PreparedStatement ps = con.prepareStatement("SELECT object_id, item_id, count FROM items WHERE owner_id=? AND (loc='INVENTORY' OR loc='WAREHOUSE')"))
		{
			ps.setInt(1, charId);
			try (java.sql.ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					counts.merge(rs.getInt(2), rs.getLong(3), Long::sum);
					objects.add(rs.getInt(1));
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("AiBazaar: cannot read the items of " + charId + ": " + e.getMessage());
		}
		final Snapshot fresh = new Snapshot(System.currentTimeMillis(), counts, objects);
		OFFLINE.put(charId, fresh);
		return fresh;
	}

	/**
	 * How many of each line the owner can give now (SELL: his items; BUY: units his adena pays). A bundle is all or nothing: 0 for
	 * every line when one is short. Offline owners - from the database (cached a minute); a bot that is not in the game - 0.
	 */
	static int[] available(Lot lot)
	{
		final int[] out = new int[lot.lines.size()];
		final Player owner = onlineOwner(lot);
		if ((owner == null) && (lot.bot || loggingIn(lot.ownerId)))
		{
			return out;
		}
		if (lot.kind == Kind.BUY)
		{
			final long adena = owner != null ? adenaOf(owner) : offlineSnapshot(lot.ownerId).counts().getOrDefault(ADENA, 0L);
			if (!lot.perUnit)
			{
				if (adena >= lot.adena)
				{
					for (int i = 0; i < out.length; i++)
					{
						out[i] = lot.lines.get(i).count;
					}
				}
				return out;
			}
			for (int i = 0; i < out.length; i++)
			{
				final Line l = lot.lines.get(i);
				out[i] = l.unitAdena <= 0 ? 0 : (int) Math.min(l.count, adena / l.unitAdena);
			}
			return out;
		}
		final Snapshot snap = owner == null ? offlineSnapshot(lot.ownerId) : null;
		boolean all = true;
		for (int i = 0; i < out.length; i++)
		{
			final Line l = lot.lines.get(i);
			long have;
			if (l.objectId > 0)
			{
				if (owner != null)
				{
					final Item it = find(owner, l.objectId);
					have = (it == null) || it.isEquipped() || (it.getId() != l.itemId) ? 0 : it.getCount();
				}
				else
				{
					have = snap.objects().contains(l.objectId) ? l.count : 0;
				}
			}
			else
			{
				have = owner != null ? countFree(owner, l.itemId) : snap.counts().getOrDefault(l.itemId, 0L);
			}
			out[i] = (int) Math.min(l.count, have);
			all &= out[i] >= l.count;
		}
		if (!lot.perUnit && !all)
		{
			java.util.Arrays.fill(out, 0);
		}
		return out;
	}

	static boolean offered(Lot lot)
	{
		for (int n : available(lot))
		{
			if (n > 0)
			{
				return true;
			}
		}
		return false;
	}

	private static Item find(Player p, int objectId)
	{
		final Item it = p.getInventory().getItemByObjectId(objectId);
		return it != null ? it : p.getWarehouse().getItemByObjectId(objectId);
	}

	/** Adena of a player: bag + warehouse. */
	/**
	 * Core 15.11g - a fair price a piece (the user's mockup, 15.11: "bots should sell the weapons, armor and jewelry they no longer use"):
	 * No grade - C gear at half the shop price (the GM shop sells it so) + 12% a level of enchant; B+ gear (craft only) at 95% of the shop
	 * price + 12% a level; goods - their market value (kb trade.json) or the shop price.
	 */
	static long fair(int itemId, int enchant)
	{
		// Core 16.11c (user 16.11 08:09 - the x25 market: DC Robe ~105kk, Arcana Mace ~350kk): B+ gear, the kept C gear (AiBrain.keptGear:
		// weapons, jewelry, top-set pieces) and the parts / recipes of C+ gear - the middle of kb/market_prices.json, +12% a level of enchant.
		final long[] market = marketRange(itemId);
		if (market != null)
		{
			return Math.max(1, (long) (market[1] * (1 + (0.12 * Math.max(0, enchant)))));
		}
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		if (t == null)
		{
			return 1;
		}
		final long price = Math.max(1, t.getReferencePrice());
		if ((t instanceof Weapon) || (t instanceof Armor))
		{
			final org.l2jmobius.gameserver.entity.item.type.CrystalType c = t.getCrystalType();
			final double base = (c == null) || (c.ordinal() <= org.l2jmobius.gameserver.entity.item.type.CrystalType.C.ordinal()) ? price * 0.5 : price * 0.95;
			return Math.max(1, (long) (base * (1 + (0.12 * Math.max(0, enchant)))));
		}
		final AiData.Good g = AiData.getGood(itemId);
		return (g != null) && (g.value() > 0) ? g.value() : price;
	}

	/**
	 * Core 16.11c: the market price {low, mid, high} of an item if the market (not the GM shop / the NPC) sets it: B+ gear, kept C gear,
	 * parts / recipes of C+ gear; {@code null} for the rest (No grade - C gear the GM shop sells, materials) - their old price stays.
	 */
	static long[] marketRange(int itemId)
	{
		final long[] m = AiData.getMarketPrice(itemId);
		if (m == null)
		{
			return null;
		}
		final AiData.Gear g = AiData.getGear(itemId);
		return (g == null) || (g.grade() >= 3) || AiBrain.keptGear(g) ? m : null;
	}

	// ---------------------------------------------------------------- the GM shop cap (owner report 11.12, quiz 11.12)

	/**
	 * Owner report 11.12 (quiz 11.12: "a bot sold Crystal D at 781 while the GM shop has it at 650 - the bots must sell cheaper than the
	 * GM shop, by the GM shop itself, not by fixed prices"). Assumption of the lead (not in the quiz; the owner sees it in the ADR): a
	 * seller bot asks at most this part of the GM shop's price at greed 0 ...
	 */
	static final double GM_SHARE_MIN = 0.75;
	/** ... and at most this part at greed 1 (between them by greed); a buyer bot pays at most this part (the cap at greed 1). */
	static final double GM_SHARE_MAX = 0.95;

	/**
	 * Owner report 11.12 (quiz 11.12): the highest price a bot may name for an item the GM shop sells at {@code gmPrice} adena a piece:
	 * the GM shop's price x (0.75 .. 0.95 by greed), always strictly under the GM shop's price, never under 1 adena (assumption: a GM shop
	 * price of 0 or 1 gives the cap 1 - a lot of 0 adena is not posted); enchant (assumption): the cap is for +0, +12% a level on top
	 * (AiBazaarBot.ENCHANT_STEP - the GM shop sells +0 only). {@code gmPrice} &lt; 0 (not sold by the GM shop) - {@link Long#MAX_VALUE}.
	 */
	static long gmCap(long gmPrice, double greed, int enchant)
	{
		if (gmPrice < 0)
		{
			return Long.MAX_VALUE;
		}
		final double share = GM_SHARE_MIN + ((GM_SHARE_MAX - GM_SHARE_MIN) * Math.max(0, Math.min(1, greed)));
		final long base = Math.max(1, Math.min(gmPrice - 1, (long) Math.floor(gmPrice * share)));
		return enchant <= 0 ? base : Math.max(base, Math.round(base * (1 + (AiBazaarBot.ENCHANT_STEP * enchant))));
	}

	/** Owner report 11.12 (quiz 11.12): {@code price} cut down to the GM shop cap of a +0 item ({@link #gmCap}); a lower price stays as it is. */
	static long underGm(long price, long gmPrice, double greed)
	{
		return underGm(price, gmPrice, greed, 0);
	}

	/** Owner report 11.12 (quiz 11.12): {@code price} cut down to the GM shop cap ({@link #gmCap}); not in the GM shop / lower - unchanged. */
	static long underGm(long price, long gmPrice, double greed, int enchant)
	{
		return gmPrice < 0 ? price : Math.min(price, gmCap(gmPrice, greed, enchant));
	}

	/**
	 * Owner report 11.12 (quiz 11.12): {@link #underGm} by the live price of the server's GM shop ({@link AiMultisell#gmPrice}). A seller bot
	 * passes its greed; a buyer bot passes 1 (it pays at most {@value #GM_SHARE_MAX} of the GM shop's price).
	 */
	static long gmCapped(int itemId, int enchant, long price, double greed)
	{
		return underGm(price, AiMultisell.gmPrice(itemId), greed, enchant);
	}

	/**
	 * Owner report 11.12 (quiz 11.12), assumption of the lead: in a barter ("worth to me") an item of the GM shop is worth at most the GM
	 * shop's price (+12% a level of enchant on top, AiBazaarBot.ENCHANT_STEP); not in the GM shop - {@code value} unchanged.
	 */
	static long worthUnderGm(long value, long gmPrice, int enchant)
	{
		if (gmPrice < 0)
		{
			return value;
		}
		return Math.min(value, enchant <= 0 ? gmPrice : Math.round(gmPrice * (1 + (AiBazaarBot.ENCHANT_STEP * enchant))));
	}

	/** Owner report 11.12 (quiz 11.12): {@link #worthUnderGm} by the live GM shop price. */
	static long gmWorth(int itemId, int enchant, long value)
	{
		return worthUnderGm(value, AiMultisell.gmPrice(itemId), enchant);
	}

	/** Owner report 11.12 (quiz 11.12): the debug mark of a price cut by the GM shop cap - " (GM cap 650)", or "" if it was not cut. */
	static String gmNote(int itemId, long before, long after)
	{
		return after < before ? " (GM cap " + AiMultisell.gmPrice(itemId) + ")" : "";
	}

	/** Core 15.11g: the exact items (object ids) in the SELL lots of an owner. */
	static Set<Integer> listedObjects(int ownerId)
	{
		final Set<Integer> out = new HashSet<>();
		for (Lot l : LOTS.values())
		{
			if ((l.ownerId == ownerId) && (l.kind == Kind.SELL))
			{
				for (Line x : l.lines)
				{
					if (x.objectId > 0)
					{
						out.add(x.objectId);
					}
				}
			}
		}
		return out;
	}

	static long adenaOf(Player p)
	{
		return (long) p.getInventory().getAdena() + p.getWarehouse().getAdena();
	}

	/** Free (not worn, tradeable) count of an item in the bag and the warehouse. */
	static long countFree(Player p, int itemId)
	{
		long n = 0;
		for (ItemContainer c : containers(p))
		{
			for (Item it : c.getItems())
			{
				if ((it.getId() == itemId) && !it.isEquipped() && ((itemId == ADENA) || it.isTradeable()))
				{
					n += it.getCount();
				}
			}
		}
		return n;
	}

	/** Free count of an item with at least this enchant (for a want). */
	static long countFree(Player p, int itemId, int minEnchant)
	{
		long n = 0;
		for (ItemContainer c : containers(p))
		{
			for (Item it : c.getItems())
			{
				if ((it.getId() == itemId) && !it.isEquipped() && ((itemId == ADENA) || it.isTradeable()) && (it.isStackable() || (it.getEnchantLevel() >= minEnchant)))
				{
					n += it.getCount();
				}
			}
		}
		return n;
	}

	private static List<ItemContainer> containers(Player p)
	{
		final List<ItemContainer> out = new ArrayList<>(2);
		out.add(p.getInventory());
		out.add(p.getWarehouse());
		return out;
	}

	// ---------------------------------------------------------------- posting, removing

	/** A post / take result: {@code ok} and the words for the player. */
	record Result(boolean ok, String text, int lotId)
	{
		static Result fail(String text)
		{
			return new Result(false, text, 0);
		}
	}

	/**
	 * Posts a lot. SELL lines name the owner's items (objectId for gear, 0 for a stack); BUY lines the wanted items.
	 * @param adena the bundle price (SELL: the taker pays; BUY: the owner pays) - ignored per unit
	 * @param items the bundle barter of a SELL lot
	 */
	static Result post(Player owner, Kind kind, boolean perUnit, List<Line> lines, long adena, List<Want> items, String reservedFor)
	{
		if (owner == null)
		{
			return Result.fail("No owner.");
		}
		synchronized (LOCK)
		{
			final String why = busy(owner);
			if (why != null)
			{
				return Result.fail(why);
			}
			if (lines.isEmpty() || (lines.size() > MAX_LINES))
			{
				return Result.fail("A lot holds 1-" + MAX_LINES + " items.");
			}
			final Map<Integer, Long> listed = listedBy(owner.getObjectId(), kind);
			final Set<Integer> objects = new HashSet<>();
			for (Line l : lines)
			{
				final ItemTemplate t = ItemData.getInstance().getTemplate(l.itemId);
				if ((t == null) || (l.count <= 0))
				{
					return Result.fail("Unknown item or count.");
				}
				if (perUnit && !l.hasUnitPrice())
				{
					return Result.fail(t.getName() + ": no unit price.");
				}
				if (kind == Kind.BUY)
				{
					if (l.itemId == ADENA)
					{
						return Result.fail("Adena is the price, not the goods.");
					}
					continue;
				}
				if (l.objectId > 0)
				{
					final Item it = find(owner, l.objectId);
					if ((it == null) || (it.getId() != l.itemId) || it.isEquipped() || !it.isTradeable() || it.isQuestItem() || !objects.add(l.objectId) || listed.containsKey(-l.objectId))
					{
						return Result.fail(t.getName() + ": not yours to sell (worn, untradeable or listed already).");
					}
					l.count = Math.min(l.count, it.getCount());
				}
				else
				{
					if (!t.isStackable() && !(t instanceof EtcItem))
					{
						return Result.fail(t.getName() + ": pick the exact item.");
					}
					final long free = countFree(owner, l.itemId) - listed.getOrDefault(l.itemId, 0L);
					if ((free < l.count) || (l.itemId == ADENA))
					{
						return Result.fail(t.getName() + ": you have " + Math.max(0, free) + " not listed yet.");
					}
				}
			}
			final List<Want> wants = items == null ? List.of() : items;
			if (!perUnit && (adena <= 0) && wants.isEmpty())
			{
				return Result.fail("Set the price: adena and / or items.");
			}
			if (wants.size() > MAX_WANTS)
			{
				return Result.fail("At most " + MAX_WANTS + " items in the price.");
			}
			if (kind == Kind.BUY)
			{
				long need = adena;
				if (perUnit)
				{
					need = 0;
					for (Line l : lines)
					{
						need += l.unitAdena * l.count;
					}
				}
				if (adenaOf(owner) < need)
				{
					return Result.fail("You need " + fmt(need) + " adena (bag + warehouse) for this order.");
				}
			}
			final long now = System.currentTimeMillis();
			final Lot lot = new Lot(_nextId++, kind, owner.getObjectId(), owner.getName(), AiBotManager.getInstance().isBot(owner), perUnit, now, reservedFor == null ? now + LOT_LIFE_MS : now + RESERVE_MS);
			lot.lines.addAll(lines);
			lot.adena = perUnit ? 0 : Math.max(0, adena);
			if (!perUnit)
			{
				lot.items.addAll(wants);
			}
			if (reservedFor != null)
			{
				lot.reservedFor = reservedFor;
				lot.reservedUntil = now + RESERVE_MS;
			}
			LOTS.put(lot.id, lot);
			save();
			if (AiDebugLog.on(owner.getName()))
			{
				AiDebugLog.log(owner.getName(), "MARKET", "lot #" + lot.id + " POSTED: " + describe(lot));
			}
			LOGGER.info("AiBazaar: " + owner.getName() + " posted lot #" + lot.id + " " + describe(lot));
			return new Result(true, "Lot #" + lot.id + " is on the market for " + (reservedFor == null ? LOT_HOURS + " h." : "15 min, for " + reservedFor + " only."), lot.id);
		}
	}

	/** What the owner has listed already (SELL / BUY): item id -> count of stacks, -objectId -> 1 for exact items. */
	private static Map<Integer, Long> listedBy(int ownerId, Kind kind)
	{
		final Map<Integer, Long> out = new HashMap<>();
		for (Lot l : LOTS.values())
		{
			if ((l.ownerId != ownerId) || (l.kind != kind))
			{
				continue;
			}
			for (Line x : l.lines)
			{
				if (x.objectId > 0)
				{
					out.put(-x.objectId, 1L);
				}
				else
				{
					out.merge(x.itemId, (long) x.count, Long::sum);
				}
			}
		}
		return out;
	}

	static Result remove(Player who, int lotId)
	{
		synchronized (LOCK)
		{
			final Lot lot = LOTS.get(lotId);
			if (lot == null)
			{
				return Result.fail("No such lot.");
			}
			if ((who != null) && (lot.ownerId != who.getObjectId()) && !who.isGM())
			{
				return Result.fail("Not your lot.");
			}
			LOTS.remove(lotId);
			dropOffers(lotId, "the lot was removed");
			save();
			return new Result(true, "Lot #" + lotId + " removed.", lotId);
		}
	}

	// ---------------------------------------------------------------- ADR-0058 (owner quiz 13.12): one lot an item

	/**
	 * ADR-0058 (owner quiz 13.12: "only merge the lots" - one lot an item, a new batch goes into the same lot): adds {@code add} pieces to
	 * the stack line of {@code itemId} in the owner's per-unit SELL lot. The lot keeps its id, price, offers and time; the owner must hold
	 * the pieces not listed yet (the lots reserve nothing: free = countFree - listed, as in {@link #post}).
	 */
	static Result topUp(Player owner, int lotId, int itemId, int add)
	{
		if (owner == null)
		{
			return Result.fail("No owner.");
		}
		if (add <= 0)
		{
			return Result.fail("Nothing to add.");
		}
		synchronized (LOCK)
		{
			final String why = busy(owner);
			if (why != null)
			{
				return Result.fail(why);
			}
			final Lot lot = LOTS.get(lotId);
			if (lot == null)
			{
				return Result.fail("No such lot.");
			}
			if (lot.ownerId != owner.getObjectId())
			{
				return Result.fail("Not your lot.");
			}
			if ((lot.kind != Kind.SELL) || !lot.perUnit)
			{
				return Result.fail("Only a per-unit sale lot takes more pieces.");
			}
			final long now = System.currentTimeMillis();
			if ((lot.expires < now) || (lot.reservedFor != null))
			{
				return Result.fail("The lot is over or private.");
			}
			Line line = null;
			for (Line l : lot.lines)
			{
				if ((l.itemId == itemId) && (l.objectId == 0))
				{
					line = l;
					break;
				}
			}
			if (line == null)
			{
				return Result.fail(name(itemId) + " is not in lot #" + lotId + ".");
			}
			final long free = countFree(owner, itemId) - listedBy(owner.getObjectId(), Kind.SELL).getOrDefault(itemId, 0L);
			if (free < add)
			{
				return Result.fail(name(itemId) + ": you have " + Math.max(0, free) + " not listed yet.");
			}
			if (((long) line.count + add) > Integer.MAX_VALUE)
			{
				return Result.fail(name(itemId) + ": the line is full.");
			}
			line.count += add;
			save();
			if (AiDebugLog.on(owner.getName()))
			{
				AiDebugLog.log(owner.getName(), "MARKET", "lot #" + lotId + " TOPPED UP: " + name(itemId) + " +" + add + " = " + line.count);
			}
			return new Result(true, "Lot #" + lotId + ": " + name(itemId) + " +" + fmt(add) + " (" + fmt(line.count) + " in all).", lotId);
		}
	}

	/** ADR-0058: one stack line of an owner's SELL lot for {@link #planMerge}; {@code free} - the whole lot may be changed. */
	record MergeRow(int lotId, long created, int line, int itemId, long count, boolean free)
	{
	}

	/** ADR-0058: move {@code count} of {@code itemId} from line {@code fromLine} of lot {@code fromLot} to line {@code toLine} of lot {@code toLot}. */
	record MergeMove(int fromLot, int fromLine, int toLot, int toLine, int itemId, long count)
	{
	}

	/** ADR-0058: the moves and the lots left with no line. */
	record MergePlan(List<MergeMove> moves, Set<Integer> emptied)
	{
	}

	/**
	 * ADR-0058 (owner quiz 13.12): the pure core of {@link #mergeStacks}. Every item of the free lots goes into its line in the earliest free
	 * lot that holds it (created, then lot id, then line); the other lines of that item (later lots, or a second line in the same lot) move
	 * there and leave. A lot not free is neither a source nor a target. A move that would push a line past {@link Integer#MAX_VALUE} is not
	 * made. A lot is emptied when every one of its rows moved.
	 * @param rows every line of the owner's SELL lots (rows of the lots not free too: they only count for the emptiness)
	 */
	static MergePlan planMerge(List<MergeRow> rows)
	{
		final List<MergeRow> sorted = new ArrayList<>(rows);
		sorted.sort(Comparator.comparingLong(MergeRow::created).thenComparingInt(MergeRow::lotId).thenComparingInt(MergeRow::line));
		final Map<Integer, MergeRow> target = new HashMap<>();
		final Map<Integer, Long> total = new HashMap<>();
		final Map<Integer, Integer> rowsOf = new HashMap<>();
		final Map<Integer, Integer> movedOf = new HashMap<>();
		final List<MergeMove> moves = new ArrayList<>();
		for (MergeRow r : sorted)
		{
			rowsOf.merge(r.lotId(), 1, Integer::sum);
			if (!r.free() || (r.count() <= 0))
			{
				continue;
			}
			final MergeRow to = target.get(r.itemId());
			if (to == null)
			{
				target.put(r.itemId(), r);
				total.put(r.itemId(), r.count());
				continue;
			}
			final long sum = total.get(r.itemId()) + r.count();
			if (sum > Integer.MAX_VALUE)
			{
				continue;
			}
			total.put(r.itemId(), sum);
			moves.add(new MergeMove(r.lotId(), r.line(), to.lotId(), to.line(), r.itemId(), r.count()));
			movedOf.merge(r.lotId(), 1, Integer::sum);
		}
		final Set<Integer> emptied = new HashSet<>();
		for (Map.Entry<Integer, Integer> e : movedOf.entrySet())
		{
			if (e.getValue().equals(rowsOf.get(e.getKey())))
			{
				emptied.add(e.getKey());
			}
		}
		return new MergePlan(moves, emptied);
	}

	/**
	 * ADR-0058 (owner quiz 13.12: the bots bring their old duplicate lots to the rule themselves): the per-unit SELL lots of the owner made
	 * of stack lines only (no exact item, no barter, not private, no open offer - an offer counts its pieces by the line numbers) give every
	 * item to its line in the earliest such lot (its price stays); the emptied lots go.
	 * @return the number of the lots removed
	 */
	static int mergeStacks(Player owner)
	{
		if (owner == null)
		{
			return 0;
		}
		synchronized (LOCK)
		{
			final long now = System.currentTimeMillis();
			final Map<Integer, Lot> mine = new HashMap<>();
			final List<MergeRow> rows = new ArrayList<>();
			for (Lot l : LOTS.values())
			{
				if ((l.ownerId != owner.getObjectId()) || (l.kind != Kind.SELL))
				{
					continue;
				}
				boolean free = l.perUnit && !l.barter() && (l.reservedFor == null) && (l.expires >= now) && offersFor(l.id).isEmpty();
				for (Line x : l.lines)
				{
					free &= (x.objectId == 0) && (x.count > 0);
				}
				mine.put(l.id, l);
				for (int i = 0; i < l.lines.size(); i++)
				{
					final Line x = l.lines.get(i);
					rows.add(new MergeRow(l.id, l.created, i, x.itemId, x.count, free));
				}
			}
			final MergePlan plan = planMerge(rows);
			if (plan.moves().isEmpty())
			{
				return 0;
			}
			// The line numbers of the plan are the ones read above: add first, remove the moved lines after (by identity).
			final Set<Line> gone = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
			final Set<Integer> sources = new HashSet<>();
			for (MergeMove m : plan.moves())
			{
				final Line from = mine.get(m.fromLot()).lines.get(m.fromLine());
				final Line to = mine.get(m.toLot()).lines.get(m.toLine());
				to.count += (int) m.count();
				gone.add(from);
				sources.add(m.fromLot());
			}
			for (int id : sources)
			{
				mine.get(id).lines.removeIf(gone::contains);
			}
			for (int id : plan.emptied())
			{
				LOTS.remove(id);
				dropOffers(id, "merged into an earlier lot of the seller");
			}
			save();
			if (AiDebugLog.on(owner.getName()))
			{
				AiDebugLog.log(owner.getName(), "MARKET", "MERGED " + plan.moves().size() + " line(s), " + plan.emptied().size() + " lot(s) removed");
			}
			return plan.emptied().size();
		}
	}

	/**
	 * Core 15.11g - a new adena price of the owner's lot (My lots - Price): a lot of one item per piece - the price a piece; a whole lot -
	 * the price for all. A trade (items in the price) and a lot of several items per piece keep their price - remove and post again.
	 * @param price the new price, &gt; 0
	 */
	static Result reprice(Player who, int lotId, long price)
	{
		if (who == null)
		{
			return Result.fail("No owner.");
		}
		if ((price <= 0) || (price > 2_000_000_000L))
		{
			return Result.fail("Type the new price in the field next to Price (15000, 15k, 1.5kk).");
		}
		synchronized (LOCK)
		{
			final Lot lot = LOTS.get(lotId);
			if (lot == null)
			{
				return Result.fail("No such lot.");
			}
			if (lot.ownerId != who.getObjectId())
			{
				return Result.fail("Not your lot.");
			}
			if (lot.barter() || (lot.perUnit && (lot.lines.size() != 1)))
			{
				return Result.fail("This lot keeps its price - remove it and post it again.");
			}
			if (lot.kind == Kind.BUY)
			{
				final long need = lot.perUnit ? price * lot.lines.get(0).count : price;
				if (adenaOf(who) < need)
				{
					return Result.fail("You need " + fmt(need) + " adena (bag + warehouse) for this order.");
				}
			}
			final long old;
			if (lot.perUnit)
			{
				old = lot.lines.get(0).unitAdena;
				lot.lines.get(0).unitAdena = price;
			}
			else
			{
				old = lot.adena;
				lot.adena = price;
			}
			save();
			LOGGER.info("AiBazaar: " + who.getName() + " repriced lot #" + lotId + " " + old + " -> " + price);
			return new Result(true, "Lot #" + lotId + ": " + fmt(price) + (lot.perUnit ? " a piece." : " for all."), lotId);
		}
	}

	// ---------------------------------------------------------------- Core 16.11d: barter offers

	/**
	 * Core 16.11d: offers {@code items} (+ {@code adena}) for {@code qty} of the lines of a SELL lot (a bundle: all of it). Nothing is
	 * reserved: the offerer's means are checked now and again at the deal. One offer of a character a lot (a new one replaces his old one).
	 * The owner hears of it (a bot judges it, a player sees it in My lots / a message / his history).
	 */
	static Result offer(Player from, int lotId, int[] qty, List<Want> items, long adena, String note)
	{
		if (from == null)
		{
			return Result.fail("No one offers.");
		}
		final Offer o;
		final Lot lot;
		synchronized (LOCK)
		{
			lot = LOTS.get(lotId);
			final long now = System.currentTimeMillis();
			if ((lot == null) || (lot.expires < now) || (lot.kind != Kind.SELL))
			{
				return Result.fail("The lot is gone.");
			}
			if (!AiCraftLab.sameMarket(lot.owner, from.getName()))
			{
				return Result.fail("The craft lab trades only with the lab."); // Core 28.11 (user)
			}
			if (lot.ownerId == from.getObjectId())
			{
				return Result.fail("It is your own lot.");
			}
			if ((lot.reservedFor != null) && !lot.reservedFor.equalsIgnoreCase(from.getName()))
			{
				return Result.fail("This lot is private - no offers."); // ADR-1010: the one it is for may offer things instead of adena.
			}
			final List<Want> give = items == null ? List.of() : items;
			if ((give.isEmpty() && (adena <= 0)) || (give.size() > MAX_WANTS) || (adena < 0))
			{
				return Result.fail("An offer is 1-" + MAX_WANTS + " items and / or adena.");
			}
			final int[] q = new int[lot.lines.size()];
			for (int i = 0; i < q.length; i++)
			{
				final int max = lot.lines.get(i).count;
				q[i] = !lot.perUnit ? max : (qty != null) && (i < qty.length) ? Math.max(0, Math.min(max, qty[i])) : 0;
			}
			if (java.util.Arrays.stream(q).sum() <= 0)
			{
				return Result.fail("Set how many you want.");
			}
			for (Want w : give)
			{
				if ((w.itemId() == ADENA) || (w.count() <= 0) || (ItemData.getInstance().getTemplate(w.itemId()) == null))
				{
					return Result.fail("Bad item in the offer.");
				}
				if (countFree(from, w.itemId(), w.minEnchant()) < w.count())
				{
					return Result.fail("You have no " + wantWords(w) + " now.");
				}
			}
			if (adenaOf(from) < adena)
			{
				return Result.fail("You have no " + fmt(adena) + " adena (bag + warehouse).");
			}
			OFFERS.values().removeIf(x -> (x.lotId == lotId) && (x.fromId == from.getObjectId()));
			int onLot = 0;
			int lastHour = 0;
			final boolean bot = AiBotManager.getInstance().isBot(from);
			for (Offer x : OFFERS.values())
			{
				onLot += x.lotId == lotId ? 1 : 0;
				final Lot xl = LOTS.get(x.lotId);
				lastHour += bot && x.bot && (xl != null) && (xl.ownerId == lot.ownerId) && ((now - x.created) < 3_600_000L) ? 1 : 0;
			}
			if (onLot >= MAX_OFFERS_LOT)
			{
				return Result.fail("Lot #" + lotId + " has " + MAX_OFFERS_LOT + " offers already - try later.");
			}
			if (!lot.bot && (lastHour >= BOT_OFFERS_HOUR))
			{
				return Result.fail(lot.owner + " got enough offers this hour.");
			}
			o = new Offer(_nextOffer++, lotId, from.getObjectId(), from.getName(), bot, q, adena, now, Math.min(lot.expires, now + OFFER_LIFE_MS), note);
			o.items.addAll(give);
			OFFERS.put(o.id, o);
			if (!lot.bot)
			{
				addHistory(lot.ownerId, new Hist(now, lot.ownerId, from.getName() + " offers for your lot #" + lotId + ": " + offerWords(o) + " - Alt+B, Market, My lots.", onlineOwner(lot) != null));
			}
			save();
			LOGGER.info("AiBazaar: " + from.getName() + " offers #" + o.id + " for lot #" + lotId + " of " + lot.owner + ": " + offerWords(o));
		}
		final Player owner = onlineOwner(lot);
		if (owner != null)
		{
			final AiBot bot = AiBotManager.getInstance().getBot(owner.getName());
			if (bot != null)
			{
				bot.getBazaar().onOffer(o.id);
			}
			else
			{
				owner.sendMessage("Market: " + from.getName() + " offers for your lot #" + lotId + ": " + offerWords(o) + " - Alt+B, Market, My lots.");
				owner.sendPacket(new ExShowScreenMessage("Market: an offer for your lot #" + lotId + " from " + from.getName() + " - Alt+B, My lots", 7000));
			}
		}
		return new Result(true, "Offer sent to " + lot.owner + " (lot #" + lotId + ").", o.id);
	}

	/** Core 16.11d: items + adena in words (exact enchants). */
	static String goodsWordsPublic(List<Want> items, long adena)
	{
		return goodsWords(items, adena, true);
	}

	/** Core 16.11d: what the offer gives, in words («Tallum Gloves Part x3, +2 Keshanberk, 2 000 000 adena»). */
	static String offerWords(Offer o)
	{
		return goodsWords(o.items, o.adena, true);
	}

	static Offer getOffer(int id)
	{
		return OFFERS.get(id);
	}

	/** Core 16.11d: the offers on a lot, oldest first. */
	static List<Offer> offersFor(int lotId)
	{
		final List<Offer> out = new ArrayList<>();
		for (Offer o : OFFERS.values())
		{
			if (o.lotId == lotId)
			{
				out.add(o);
			}
		}
		out.sort(Comparator.comparingLong((Offer o) -> o.created));
		return out;
	}

	/** Core 16.11d: the offers on the lots of an owner. */
	static List<Offer> offersTo(int ownerId)
	{
		final List<Offer> out = new ArrayList<>();
		for (Offer o : OFFERS.values())
		{
			final Lot l = LOTS.get(o.lotId);
			if ((l != null) && (l.ownerId == ownerId))
			{
				out.add(o);
			}
		}
		return out;
	}

	/** Core 16.11d: the open offers a character made. */
	static List<Offer> offersBy(int fromId)
	{
		final List<Offer> out = new ArrayList<>();
		for (Offer o : OFFERS.values())
		{
			if (o.fromId == fromId)
			{
				out.add(o);
			}
		}
		return out;
	}

	/**
	 * Core 16.11d: the owner accepts an offer - the deal of {@link #take} with the offer as the price (the offerer must be in the game:
	 * his items move from his bag / warehouse). The offerer's means short - the offer goes.
	 */
	static Result acceptOffer(Player owner, int offerId)
	{
		if (owner == null)
		{
			return Result.fail("No owner.");
		}
		final Offer o;
		final Result r;
		final String[] words = new String[1];
		synchronized (LOCK)
		{
			o = OFFERS.get(offerId);
			final Lot lot = o == null ? null : LOTS.get(o.lotId);
			if ((o == null) || (lot == null) || (o.expires < System.currentTimeMillis()))
			{
				if (o != null)
				{
					OFFERS.remove(offerId);
				}
				return Result.fail("The offer is gone.");
			}
			if (lot.ownerId != owner.getObjectId())
			{
				return Result.fail("Not your lot.");
			}
			final Player taker = World.getPlayer(o.fromId);
			if ((taker == null) || !taker.isOnline())
			{
				return Result.fail(o.from + " is not in the game now - the offer waits; try later.");
			}
			r = take0(taker, o.lotId, o.qty, o, words);
			if (!r.ok() && r.text().startsWith("Not enough means"))
			{
				OFFERS.remove(offerId);
				addHistory(o.fromId, new Hist(System.currentTimeMillis(), o.fromId, "your offer for lot #" + o.lotId + " of " + owner.getName() + " is void: " + r.text(), taker.isOnline()));
				save();
			}
		}
		final AiBot from = AiBotManager.getInstance().getBot(o.from);
		if (from != null)
		{
			from.getBazaar().onOfferAnswer(o, r.ok(), owner.getName());
		}
		final AiBot own = AiBotManager.getInstance().getBot(owner.getName());
		if ((own != null) && r.ok())
		{
			own.getBazaar().onSwapped(o, true);
		}
		return r.ok() ? new Result(true, "Swap done: " + (words[0] != null ? words[0] : r.text()), o.lotId) : Result.fail(r.text().startsWith("Not enough means") ? o.from + " no longer has what he offered - the offer is void." : r.text());
	}

	/** Core 16.11d: the owner declines an offer (or the offerer takes it back). */
	static Result declineOffer(Player who, int offerId, String why)
	{
		if (who == null)
		{
			return Result.fail("No one.");
		}
		final Offer o;
		final Lot lot;
		synchronized (LOCK)
		{
			o = OFFERS.get(offerId);
			lot = o == null ? null : LOTS.get(o.lotId);
			if (o == null)
			{
				return Result.fail("The offer is gone.");
			}
			final boolean mine = (lot != null) && (lot.ownerId == who.getObjectId());
			if (!mine && (o.fromId != who.getObjectId()) && !who.isGM())
			{
				return Result.fail("Not your offer or lot.");
			}
			OFFERS.remove(offerId);
			if (mine && !o.bot)
			{
				addHistory(o.fromId, new Hist(System.currentTimeMillis(), o.fromId, who.getName() + " declined your offer for lot #" + o.lotId + (why == null || why.isEmpty() ? "." : ": " + why + "."), World.getPlayer(o.fromId) != null));
			}
			save();
		}
		if ((lot != null) && (lot.ownerId == who.getObjectId()))
		{
			final AiBot from = AiBotManager.getInstance().getBot(o.from);
			if (from != null)
			{
				from.getBazaar().onOfferAnswer(o, false, who.getName());
			}
		}
		return new Result(true, "Offer #" + offerId + " declined.", o.lotId);
	}

	/** Core 16.11d: the offers of a lot that is gone; their makers hear of it in their history. */
	private static void dropOffers(int lotId, String why)
	{
		for (Offer o : new ArrayList<>(OFFERS.values()))
		{
			if (o.lotId == lotId)
			{
				OFFERS.remove(o.id);
				if (!o.bot)
				{
					addHistory(o.fromId, new Hist(System.currentTimeMillis(), o.fromId, "your offer for lot #" + lotId + " is over: " + why + ".", World.getPlayer(o.fromId) != null));
				}
			}
		}
	}

	/**
	 * Core 16.11d: what a character wants on the market - the items of his WTB orders and the barter items of his SELL lots (item id ->
	 * count). A bot offering a swap puts these first.
	 */
	static Map<Integer, Integer> wantsOf(int charId)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		for (Lot l : LOTS.values())
		{
			if (l.ownerId != charId)
			{
				continue;
			}
			if (l.kind == Kind.BUY)
			{
				for (Line x : l.lines)
				{
					out.merge(x.itemId, x.count, Integer::sum);
				}
				continue;
			}
			for (Want w : l.items)
			{
				out.merge(w.itemId(), w.count(), Integer::sum);
			}
			for (Line x : l.lines)
			{
				for (Want w : x.unitItems)
				{
					out.merge(w.itemId(), w.count() * x.count, Integer::sum);
				}
			}
		}
		out.remove(ADENA);
		return out;
	}

	/** Core 16.11d: the price of {@code qty} of a SELL lot in adena, the items of the price counted at {@code value}. */
	static long askFor(Lot lot, int[] qty, java.util.function.ToLongFunction<Want> value)
	{
		long a = 0;
		if (!lot.perUnit)
		{
			a = lot.adena;
			for (Want w : lot.items)
			{
				a += value.applyAsLong(w);
			}
			return a;
		}
		for (int i = 0; i < lot.lines.size(); i++)
		{
			final int n = (qty != null) && (i < qty.length) ? qty[i] : 0;
			if (n <= 0)
			{
				continue;
			}
			final Line l = lot.lines.get(i);
			a += l.unitAdena * n;
			for (Want w : l.unitItems)
			{
				a += value.applyAsLong(new Want(w.itemId(), w.count() * n, w.minEnchant()));
			}
		}
		return a;
	}

	/**
	 * Core 15.11f (user 15.11: "does the wipe clear the market? after it the bots that posted their lots are gone"): the lots of these
	 * characters, the private lots made for them and their history go - {@code //aibot wipe} calls it after the characters are deleted.
	 * Their object ids are free again (IdManager) and may be given to new characters: a lot left behind would sell the items or spend the
	 * adena of a stranger.
	 * @return the lots removed
	 */
	/** Core 28.11 (user): closing the craft lab clears its own Market - every lot and offer of a lab bot (by its name too). */
	static int forgetLab()
	{
		init();
		synchronized (LOCK)
		{
			final int before = LOTS.size();
			LOTS.values().removeIf(l -> AiCraftLab.labSide(l.owner));
			OFFERS.values().removeIf(o -> AiCraftLab.labSide(o.from) || !LOTS.containsKey(o.lotId));
			save();
			return before - LOTS.size();
		}
	}

	static int forget(Collection<Integer> charIds, Collection<String> names)
	{
		init(); // Loaded before the save below - never write an empty market over the players' lots.
		synchronized (LOCK)
		{
			final Set<Integer> ids = new HashSet<>(charIds);
			final Set<String> low = new HashSet<>();
			for (String n : names)
			{
				low.add(n.toLowerCase());
			}
			final int before = LOTS.size();
			LOTS.values().removeIf(l -> ids.contains(l.ownerId) || low.contains(l.owner.toLowerCase()) || ((l.reservedFor != null) && low.contains(l.reservedFor.toLowerCase())));
			OFFERS.values().removeIf(o -> ids.contains(o.fromId) || low.contains(o.from.toLowerCase()) || !LOTS.containsKey(o.lotId)); // Core 16.11d
			for (Integer id : ids)
			{
				HISTORY.remove(id);
				OFFLINE.remove(id);
				LOGGING_IN.remove(id);
				LEFT.remove(id);
			}
			forgetStood(STOOD, ids); // ADR-0078: their ids may be given again - a record "stood" is not a stranger's.
			save();
			return before - LOTS.size();
		}
	}

	/**
	 * Core 15.11f: the owner of the lot is still the character who posted it - his object id now names another character (an id freed
	 * by a deleted character and given again) means the lot is stale. A character not found (deleted, or the database did not answer) is
	 * left to {@link #take} - it drops the lot when the owner is really gone.
	 */
	private static boolean ownerChanged(Lot l)
	{
		final String now = CharInfoTable.getInstance().getNameById(l.ownerId);
		return (now != null) && !now.equalsIgnoreCase(l.owner);
	}

	/**
	 * Expired lots and private lots past their time go; a lot of an online owner who lacks its goods goes too. ADR-0078 (owner quiz 17.12):
	 * before the expired lots go, the shot recipes that stood their term unsold are recorded ({@link #stoodItems}, the same save); a record goes
	 * when its owner, in the world, holds the recipe no more (bag and warehouse).
	 */
	static void sweep()
	{
		synchronized (LOCK)
		{
			final long now = System.currentTimeMillis();
			boolean changed = false;
			for (Lot l : LOTS.values())
			{
				final List<Integer> stood = stoodItems(l, now, AiCraftLab::labSide);
				if (!stood.isEmpty() && !ownerChanged(l)) // An owner id given to another character - not his record.
				{
					for (int itemId : stood)
					{
						noteStood(STOOD, l.ownerId, itemId, l.expires);
					}
					changed = true;
				}
			}
			for (Long key : new ArrayList<>(STOOD.keySet()))
			{
				final Player p = World.getPlayer((int) (key >>> 32));
				if ((p != null) && (countFree(p, key.intValue()) == 0))
				{
					STOOD.remove(key);
					changed = true;
				}
			}
			changed |= LOTS.values().removeIf(l -> (l.expires < now) || ((l.reservedFor != null) && (l.reservedUntil < now)) || ownerChanged(l));
			changed |= OFFERS.values().removeIf(o -> (o.expires < now) || !LOTS.containsKey(o.lotId)); // Core 16.11d
			for (Lot l : new ArrayList<>(LOTS.values()))
			{
				if ((onlineOwner(l) != null) && !offered(l))
				{
					LOTS.remove(l.id);
					changed = true;
				}
			}
			if (changed)
			{
				save();
			}
		}
	}

	// ---------------------------------------------------------------- ADR-0078: the shot recipes that stood a term

	/**
	 * ADR-0078 (owner quiz 17.12: "the shot recipes stand on the Market first"): the shot recipes ({@link AiMarket.RecipeFate#SHOTS}) still in
	 * this lot when it ran out its term - a public SELL lot of a bot not of a lab, past its expiry. A part sold does not lengthen the term: the
	 * rest stood. A lot gone for another reason (no goods, a private lot of 15 min) is not asked. Pure: no world, no lock.
	 * @param lab whether a name is a bot of a lab (AiCraftLab.labSide)
	 * @return the recipe ids, each once; empty - nothing stood
	 */
	static List<Integer> stoodItems(Lot l, long now, Predicate<String> lab)
	{
		final List<Integer> out = new ArrayList<>();
		if ((l.expires >= now) || !l.bot || (l.kind != Kind.SELL) || (l.reservedFor != null) || lab.test(l.owner))
		{
			return out;
		}
		for (Line x : l.lines)
		{
			if ((x.count > 0) && (AiMarket.recipeFate(x.itemId) == AiMarket.RecipeFate.SHOTS) && !out.contains(x.itemId))
			{
				out.add(x.itemId);
			}
		}
		return out;
	}

	/** ADR-0078: the key of a record "stood" - one per character and recipe. */
	static long stoodKey(int charId, int itemId)
	{
		return ((long) charId << 32) | (itemId & 0xFFFFFFFFL);
	}

	/** ADR-0078: records a pair (a repeat renews its time); past {@link #STOOD_MAX} the records with the oldest time go. */
	static void noteStood(Map<Long, Long> map, int charId, int itemId, long time)
	{
		map.put(stoodKey(charId, itemId), time);
		while (map.size() > STOOD_MAX)
		{
			Map.Entry<Long, Long> oldest = null;
			for (Map.Entry<Long, Long> e : map.entrySet())
			{
				if ((oldest == null) || (e.getValue() < oldest.getValue()))
				{
					oldest = e;
				}
			}
			map.remove(oldest.getKey());
		}
	}

	/** ADR-0078: the records of these characters go (a wipe, a deleted bot - their ids may be given again). */
	static void forgetStood(Map<Long, Long> map, Set<Integer> charIds)
	{
		map.keySet().removeIf(k -> charIds.contains((int) (k >>> 32)));
	}

	/** ADR-0078: the records for market.json - {c: character id, i: recipe id, t: the expiry of the lot}. */
	static List<Object> stoodJson(Map<Long, Long> map)
	{
		final List<Object> out = new ArrayList<>();
		for (Map.Entry<Long, Long> e : map.entrySet())
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("c", (double) (int) (e.getKey() >>> 32));
			m.put("i", (double) e.getKey().intValue());
			m.put("t", (double) e.getValue());
			out.add(m);
		}
		return out;
	}

	/** ADR-0078: reads the records of market.json (an old file without the key - none). */
	static void readStood(Map<Long, Long> map, Object root)
	{
		for (Object o : AiData.getList(root, "stood"))
		{
			final int itemId = AiData.getInt(o, "i");
			if (itemId > 0)
			{
				noteStood(map, AiData.getInt(o, "c"), itemId, (long) AiData.getDouble(o, "t"));
			}
		}
	}

	/** ADR-0078: this character's shot recipe stood a whole term on the Market unsold. Without the lock - the map is concurrent. */
	static boolean stood(int charId, int itemId)
	{
		return STOOD.containsKey(stoodKey(charId, itemId));
	}

	// ---------------------------------------------------------------- the deal

	/** Why a character cannot trade now (a trade window, a private store, enchanting), or null. */
	static String busy(Player p)
	{
		if (p.getActiveTradeList() != null)
		{
			return "Close the trade window first.";
		}
		if (p.getPrivateStoreType() != PrivateStoreType.NONE)
		{
			return "Close your private store first.";
		}
		if (p.getActiveEnchantItemId() != Player.ID_NONE)
		{
			return "Finish the enchant first.";
		}
		return null;
	}

	/** A piece of a move: from this container, this item object, this count. */
	private record Piece(ItemContainer from, int objectId, int count)
	{
	}

	/** A done piece (for the roll back): moved into {@code to} as object {@code movedId}. */
	private record Done(ItemContainer from, ItemContainer to, int movedId, int count, Player fromActor)
	{
	}

	/**
	 * Takes a lot (all of a bundle, {@code qty[i]} of every line of a per-unit lot).
	 * @return the words for the taker
	 */
	static Result take(Player taker, int lotId, int[] qty)
	{
		return take0(taker, lotId, qty, null, null);
	}

	/**
	 * The deal. Core 16.11d: {@code offer} (accepted by the owner) - the taker pays the offer's items and adena instead of the lot's price,
	 * the amounts are the offer's; {@code ownerWords} receives the owner's view of the deal.
	 */
	private static Result take0(Player taker, int lotId, int[] qty, Offer offer, String[] ownerWords)
	{
		if (taker == null)
		{
			return Result.fail("No buyer.");
		}
		final List<String> ownerNote = new ArrayList<>();
		final Result r;
		Player ownerOnline = null;
		synchronized (LOCK)
		{
			final Lot lot = LOTS.get(lotId);
			if ((lot == null) || (lot.expires < System.currentTimeMillis()))
			{
				return Result.fail("The lot is gone.");
			}
			if (ownerChanged(lot))
			{
				LOTS.remove(lotId); // Core 15.11f: the id of a deleted owner names another character now.
				save();
				return Result.fail("The seller is gone; the lot is removed.");
			}
			if (lot.ownerId == taker.getObjectId())
			{
				return Result.fail("It is your own lot.");
			}
			if (!AiCraftLab.sameMarket(lot.owner, taker.getName()))
			{
				return Result.fail("The craft lab trades only with the lab."); // Core 28.11 (user)
			}
			if ((offer == null) && !lot.visibleTo(taker.getName()))
			{
				return Result.fail("This lot is for " + lot.reservedFor + " only.");
			}
			if ((offer != null) && ((offer.lotId != lotId) || (lot.kind != Kind.SELL) || (offer.qty.length != lot.lines.size())))
			{
				return Result.fail("The offer does not fit the lot any more.");
			}
			final String tb = busy(taker);
			if (tb != null)
			{
				return Result.fail(tb);
			}
			// The amounts.
			final int[] q = new int[lot.lines.size()];
			final int[] want = offer != null ? offer.qty : qty;
			for (int i = 0; i < q.length; i++)
			{
				final int max = lot.lines.get(i).count;
				q[i] = !lot.perUnit ? max : (want != null) && (i < want.length) ? Math.max(0, Math.min(max, want[i])) : 0;
				if ((offer != null) && lot.perUnit && (want[i] > max))
				{
					return Result.fail("The lot has fewer " + name(lot.lines.get(i).itemId) + " now than the offer takes.");
				}
			}
			if (java.util.Arrays.stream(q).sum() <= 0)
			{
				return Result.fail("Set how many you take.");
			}
			// The owner: online, or offline (not logging in).
			ownerOnline = onlineOwner(lot);
			if (ownerOnline == null)
			{
				if (lot.bot)
				{
					return Result.fail(lot.owner + " is not in the game right now - try in a minute.");
				}
				if (loggingIn(lot.ownerId))
				{
					return Result.fail(lot.owner + " is logging in - try again in a minute.");
				}
				if (CharInfoTable.getInstance().getNameById(lot.ownerId) == null)
				{
					LOTS.remove(lotId);
					save();
					return Result.fail("The seller is gone; the lot is removed.");
				}
			}
			else
			{
				final String ob = busy(ownerOnline);
				if (ob != null)
				{
					return Result.fail(lot.owner + " is busy (" + ob.toLowerCase().replace(" first.", "") + ") - try later.");
				}
			}
			// What moves which way.
			final List<Want> ownerGives = new ArrayList<>();
			final List<Integer> ownerObjects = new ArrayList<>();
			final List<Want> takerGives = new ArrayList<>();
			long ownerAdena = 0;
			long takerAdena = 0;
			if (lot.kind == Kind.SELL)
			{
				for (int i = 0; i < q.length; i++)
				{
					final Line l = lot.lines.get(i);
					if (q[i] <= 0)
					{
						continue;
					}
					ownerGives.add(new Want(l.itemId, q[i], l.enchant));
					ownerObjects.add(l.objectId);
					if (lot.perUnit)
					{
						takerAdena += l.unitAdena * q[i];
						for (Want w : l.unitItems)
						{
							takerGives.add(new Want(w.itemId(), w.count() * q[i], w.minEnchant()));
						}
					}
				}
				if (!lot.perUnit)
				{
					takerAdena = lot.adena;
					takerGives.addAll(lot.items);
				}
				if (offer != null)
				{
					// Core 16.11d: the accepted offer is the price.
					takerAdena = offer.adena;
					takerGives.clear();
					takerGives.addAll(offer.items);
				}
			}
			else
			{
				for (int i = 0; i < q.length; i++)
				{
					final Line l = lot.lines.get(i);
					if (q[i] > 0)
					{
						takerGives.add(new Want(l.itemId, q[i], l.enchant));
						if (lot.perUnit)
						{
							ownerAdena += l.unitAdena * q[i];
						}
					}
				}
				if (!lot.perUnit)
				{
					ownerAdena = lot.adena;
				}
			}
			if (takerAdena > 0)
			{
				takerGives.add(new Want(ADENA, (int) Math.min(Integer.MAX_VALUE, takerAdena), 0));
			}
			// The sides' containers.
			final OfflineBox offInv = ownerOnline == null ? new OfflineBox(lot.ownerId, ItemLocation.INVENTORY) : null;
			final OfflineBox offWh = ownerOnline == null ? new OfflineBox(lot.ownerId, ItemLocation.WAREHOUSE) : null;
			if (offInv != null)
			{
				offInv.restore();
				offWh.restore();
			}
			try
			{
				final List<ItemContainer> ownerFrom = ownerOnline != null ? containers(ownerOnline) : List.of(offInv, offWh);
				final ItemContainer ownerTo = ownerOnline != null ? ownerOnline.getInventory() : offInv;
				final List<ItemContainer> takerFrom = containers(taker);
				final ItemContainer takerTo = taker.getInventory();
				// Plan every piece (both sides) before anything moves.
				final List<Piece> fromTaker = new ArrayList<>();
				final Set<Integer> used = new HashSet<>();
				final List<String> lack = new ArrayList<>();
				for (Want w : takerGives)
				{
					final List<Piece> p = allocate(takerFrom, w.itemId(), w.count(), 0, w.minEnchant(), used);
					if (p == null)
					{
						lack.add(name(w.itemId()) + (w.minEnchant() > 0 ? " +" + w.minEnchant() : "") + " x" + w.count());
					}
					else
					{
						fromTaker.addAll(p);
					}
				}
				if (!lack.isEmpty())
				{
					return Result.fail("Not enough means (ne dostatochno sredstv): " + String.join(", ", lack) + ".");
				}
				final List<Piece> fromOwner = new ArrayList<>();
				final Set<Integer> usedOwner = new HashSet<>();
				for (int i = 0; i < ownerGives.size(); i++)
				{
					final Want w = ownerGives.get(i);
					final List<Piece> p = allocate(ownerFrom, w.itemId(), w.count(), ownerObjects.get(i), 0, usedOwner);
					if (p == null)
					{
						dropShort(lot, ownerOnline != null);
						return Result.fail(lot.owner + " no longer has " + name(w.itemId()) + " - the lot is " + (ownerOnline != null ? "removed." : "not offered now."));
					}
					fromOwner.addAll(p);
				}
				if (ownerAdena > 0)
				{
					final List<Piece> p = allocate(ownerFrom, ADENA, (int) Math.min(Integer.MAX_VALUE, ownerAdena), 0, 0, usedOwner);
					if (p == null)
					{
						dropShort(lot, ownerOnline != null);
						return Result.fail(lot.owner + " has no " + fmt(ownerAdena) + " adena for this order now.");
					}
					fromOwner.addAll(p);
				}
				if (!takerTo.validateCapacity(fromOwner.size()))
				{
					return Result.fail("Your bag is full.");
				}
				// Move: the taker's pieces to the owner, then the owner's to the taker; any failure rolls all back.
				final List<Done> done = new ArrayList<>();
				final boolean ok = move(fromTaker, ownerTo, taker, done) && move(fromOwner, takerTo, ownerOnline, done);
				if (!ok)
				{
					rollback(done);
					LOGGER.warning("AiBazaar: lot #" + lotId + " deal of " + taker.getName() + " FAILED in a move - rolled back " + done.size() + " piece(s).");
					return Result.fail("The deal failed and was rolled back - try again.");
				}
				// The lot.
				final String got = goodsWords(ownerGives, ownerAdena, lot.kind == Kind.SELL);
				final String gave = goodsWords(takerGives, 0, (lot.kind == Kind.BUY) || (offer != null)); // Core 16.11d: an offer names exact enchants.
				for (int i = 0; i < q.length; i++)
				{
					lot.lines.get(i).count -= q[i];
				}
				lot.lines.removeIf(l -> l.count <= 0);
				if (!lot.perUnit || lot.lines.isEmpty())
				{
					LOTS.remove(lotId);
					dropOffers(lotId, "the lot is sold");
				}
				else
				{
					OFFERS.values().removeIf(o -> (o.lotId == lotId) && (o.qty.length != lot.lines.size())); // Lines gone: those offers no longer fit.
				}
				if (offer != null)
				{
					OFFERS.remove(offer.id);
				}
				final long now = System.currentTimeMillis();
				final String ownerText = offer != null ? "swap with " + taker.getName() + " on lot #" + lotId + ": you gave " + got + ", you got " + gave + "." : taker.getName() + " took lot #" + lotId + ": you gave " + got + ", you got " + gave + ".";
				addHistory(lot.ownerId, new Hist(now, lot.ownerId, ownerText, ownerOnline != null));
				addHistory(taker.getObjectId(), new Hist(now, taker.getObjectId(), (offer != null ? "swap, " : "") + "lot #" + lotId + " of " + lot.owner + ": you got " + got + ", you gave " + gave + ".", true));
				ownerNote.add(ownerText);
				if (ownerWords != null)
				{
					ownerWords[0] = ownerText;
				}
				OFFLINE.remove(lot.ownerId);
				save();
				LOGGER.info("AiBazaar: " + taker.getName() + " took lot #" + lotId + " of " + lot.owner + (ownerOnline == null ? " (offline)" : "") + ": got " + got + ", gave " + gave + ".");
				AiCraftLab.onTrade(lot.kind == Kind.SELL ? lot.owner : taker.getName(), lot.kind == Kind.SELL ? taker.getName() : lot.owner, lot.kind == Kind.SELL ? got : gave, lot.reservedFor != null); // Core 26.11b
				r = new Result(true, "Done: you got " + got + ", you gave " + gave + ".", lotId);
			}
			finally
			{
				if (offInv != null)
				{
					offInv.drop();
					offWh.drop();
				}
			}
			for (String who : new String[]
			{
				taker.getName(),
				lot.owner
			})
			{
				if (AiDebugLog.on(who))
				{
					AiDebugLog.log(who, "MARKET", "lot #" + lotId + " DEAL " + taker.getName() + " <- " + lot.owner + ": " + r.text());
				}
			}
		}
		taker.sendItemList(false);
		if (ownerOnline != null)
		{
			ownerOnline.sendItemList(false);
			if ((offer == null) && !ownerNote.isEmpty() && !AiBotManager.getInstance().isBot(ownerOnline))
			{
				ownerOnline.sendMessage("Market: " + ownerNote.get(0));
				ownerOnline.sendPacket(new ExShowScreenMessage("Market: " + ownerNote.get(0), 7000));
			}
			final AiBot bot = AiBotManager.getInstance().getBot(ownerOnline.getName());
			if ((bot != null) && (offer == null))
			{
				bot.getBazaar().onSold(taker.getName(), lotId);
			}
		}
		return r;
	}

	/** A lot whose owner lacks its goods: dropped when he is online (his own doing), kept (not offered) while he is offline. */
	private static void dropShort(Lot lot, boolean online)
	{
		if (online)
		{
			LOTS.remove(lot.id);
			save();
		}
		else
		{
			OFFLINE.remove(lot.ownerId);
		}
	}

	/**
	 * The pieces that make {@code count} of an item: the exact object, or stacks / items (the least enchanted first, not augmented
	 * first) with at least the enchant, not worn, tradeable; bag first, then warehouse. null = not enough.
	 */
	private static List<Piece> allocate(List<ItemContainer> from, int itemId, int count, int objectId, int minEnchant, Set<Integer> used)
	{
		final List<Piece> out = new ArrayList<>();
		if (objectId > 0)
		{
			for (ItemContainer c : from)
			{
				final Item it = c.getItemByObjectId(objectId);
				if ((it != null) && (it.getId() == itemId) && !it.isEquipped() && it.isTradeable() && (it.getCount() >= count) && used.add(objectId))
				{
					out.add(new Piece(c, objectId, count));
					return out;
				}
			}
			return null;
		}
		final List<Object[]> cands = new ArrayList<>();
		for (ItemContainer c : from)
		{
			for (Item it : c.getItems())
			{
				if ((it.getId() == itemId) && !it.isEquipped() && ((itemId == ADENA) || it.isTradeable()) && !used.contains(it.getObjectId()) && (it.isStackable() || (it.getEnchantLevel() >= minEnchant)))
				{
					cands.add(new Object[]
					{
						c,
						it
					});
				}
			}
		}
		cands.sort(Comparator.comparingInt((Object[] o) -> ((Item) o[1]).getEnchantLevel()).thenComparing(o -> ((Item) o[1]).isAugmented()));
		int left = count;
		for (Object[] o : cands)
		{
			if (left <= 0)
			{
				break;
			}
			final Item it = (Item) o[1];
			final int n = Math.min(left, it.getCount());
			out.add(new Piece((ItemContainer) o[0], it.getObjectId(), n));
			used.add(it.getObjectId());
			left -= n;
		}
		return left > 0 ? null : out;
	}

	private static boolean move(List<Piece> pieces, ItemContainer to, Player actor, List<Done> done)
	{
		for (Piece p : pieces)
		{
			Item moved = null;
			try
			{
				moved = p.from().transferItem(ItemProcessType.TRANSFER, p.objectId(), p.count(), to, actor, "Market");
			}
			catch (Exception e)
			{
				LOGGER.warning("AiBazaar: move of " + p.objectId() + " x" + p.count() + " failed: " + e);
			}
			if (moved == null)
			{
				return false;
			}
			done.add(new Done(p.from(), to, moved.getObjectId(), p.count(), actor));
		}
		return true;
	}

	private static void rollback(List<Done> done)
	{
		for (int i = done.size() - 1; i >= 0; i--)
		{
			final Done d = done.get(i);
			try
			{
				d.to().transferItem(ItemProcessType.TRANSFER, d.movedId(), d.count(), d.from(), d.fromActor(), "Market rollback");
			}
			catch (Exception e)
			{
				LOGGER.severe("AiBazaar: ROLLBACK of " + d.movedId() + " x" + d.count() + " failed: " + e);
			}
		}
	}

	private static void addHistory(int charId, Hist h)
	{
		final Deque<Hist> d = HISTORY.computeIfAbsent(charId, k -> new ArrayDeque<>());
		d.addFirst(h);
		while (d.size() > HISTORY_PER_CHAR)
		{
			d.removeLast();
		}
	}

	/**
	 * The items of an offline character (one location: bag or warehouse) as an item container - his rows of the database. Moves in
	 * and out of it are the core's own ({@code transferItem}); {@link #drop} writes every item that stayed and takes the objects out of
	 * the world again.
	 */
	static final class OfflineBox extends ItemContainer
	{
		private final int _charId;
		private final ItemLocation _loc;

		OfflineBox(int charId, ItemLocation loc)
		{
			_charId = charId;
			_loc = loc;
		}

		@Override
		protected Creature getOwner()
		{
			return null;
		}

		@Override
		protected ItemLocation getBaseLocation()
		{
			return _loc;
		}

		@Override
		public int getOwnerId()
		{
			return _charId;
		}

		@Override
		public String getName()
		{
			return "MarketBox";
		}

		void drop()
		{
			for (Item it : getItems())
			{
				try
				{
					it.updateDatabase(true);
				}
				catch (Exception e)
				{
					LOGGER.warning("AiBazaar: cannot write " + it + ": " + e);
				}
			}
			deleteMe();
		}
	}

	// ---------------------------------------------------------------- words

	static String name(int itemId)
	{
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		return itemId == ADENA ? "adena" : t == null ? "item " + itemId : t.getName();
	}

	static String icon(int itemId)
	{
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		final String icon = t == null ? null : t.getIcon();
		return (icon == null) || icon.isEmpty() ? "icon.NOIMAGE" : icon;
	}

	static String fmt(long n)
	{
		final String s = String.valueOf(n);
		final StringBuilder sb = new StringBuilder();
		for (int i = 0; i < s.length(); i++)
		{
			if ((i > 0) && (((s.length() - i) % 3) == 0))
			{
				sb.append(' ');
			}
			sb.append(s.charAt(i));
		}
		return sb.toString();
	}

	static String lineWords(Line l, Kind kind)
	{
		return (l.enchant > 0 ? (kind == Kind.BUY ? "+" + l.enchant + "+ " : "+" + l.enchant + " ") : "") + name(l.itemId) + (l.count > 1 ? " x" + l.count : "");
	}

	static String wantWords(Want w)
	{
		return w.itemId() == ADENA ? fmt(w.count()) + " adena" : (w.minEnchant() > 0 ? "+" + w.minEnchant() + "+ " : "") + name(w.itemId()) + (w.count() > 1 ? " x" + w.count() : "");
	}

	/** @param exact the enchants are the items' own (+5), not a minimum (+5+) */
	private static String goodsWords(List<Want> list, long adena, boolean exact)
	{
		final List<String> parts = new ArrayList<>();
		long a = adena;
		for (Want w : list)
		{
			if (w.itemId() == ADENA)
			{
				a += w.count();
			}
			else
			{
				parts.add(exact ? (w.minEnchant() > 0 ? "+" + w.minEnchant() + " " : "") + name(w.itemId()) + (w.count() > 1 ? " x" + w.count() : "") : wantWords(w));
			}
		}
		if (a > 0)
		{
			parts.add(fmt(a) + " adena");
		}
		return parts.isEmpty() ? "nothing" : String.join(", ", parts);
	}

	/** The price of a bundle / of one unit of a line, in words. */
	static String priceWords(long adena, List<Want> items)
	{
		final List<String> parts = new ArrayList<>();
		if (adena > 0)
		{
			parts.add(fmt(adena) + " a");
		}
		for (Want w : items)
		{
			parts.add(wantWords(w));
		}
		return parts.isEmpty() ? "-" : String.join(" + ", parts);
	}

	static String describe(Lot lot)
	{
		final List<String> goods = new ArrayList<>();
		for (Line l : lot.lines)
		{
			goods.add(lineWords(l, lot.kind) + (lot.perUnit ? " @ " + priceWords(l.unitAdena, l.unitItems) : ""));
		}
		return lot.kind + (lot.perUnit ? " per unit" : "") + ": " + String.join(", ", goods) + (lot.perUnit ? "" : " for " + priceWords(lot.adena, lot.items)) + (lot.reservedFor != null ? " (for " + lot.reservedFor + ")" : "");
	}

	/** Category of an item for the filters: Weapon, Armor, Jewel, Recipe, Part, Material, Consumable, Other. */
	static String category(int itemId)
	{
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		if (t == null)
		{
			return "Other";
		}
		if (t instanceof Weapon)
		{
			return "Weapon";
		}
		if (t instanceof Armor)
		{
			final BodyPart b = t.getBodyPart();
			return (b == BodyPart.NECK) || (b == BodyPart.R_EAR) || (b == BodyPart.L_EAR) || (b == BodyPart.LR_EAR) || (b == BodyPart.R_FINGER) || (b == BodyPart.L_FINGER) || (b == BodyPart.LR_FINGER) ? "Jewel" : "Armor";
		}
		if (t instanceof EtcItem e)
		{
			final AiData.Good g = AiData.getGood(itemId);
			if ((g != null) && "part".equals(g.cls()))
			{
				return "Part";
			}
			final EtcItemType et = e.getItemType();
			switch (et)
			{
				case RECIPE:
					return "Recipe";
				case MATERIAL:
					return "Material";
				case POTION:
				case SCROLL:
				case SCRL_ENCHANT_WP:
				case SCRL_ENCHANT_AM:
				case BLESS_SCRL_ENCHANT_WP:
				case BLESS_SCRL_ENCHANT_AM:
				case ARROW:
				case ELIXIR:
				case SHOT:
					return "Consumable";
				default:
					return t.getName().startsWith("Crystal:") || t.getName().startsWith("Gemstone") ? "Material" : "Other";
			}
		}
		return "Other";
	}

	/** The augmentation of an item in words: its stats and skills ("" = none). */
	static String augmentWords(int augmentId)
	{
		if (augmentId <= 0)
		{
			return "";
		}
		final List<String> parts = new ArrayList<>();
		for (int id : new int[]
		{
			augmentId & 0xFFFF,
			augmentId >> 16
		})
		{
			final Options op = OptionData.getInstance().getOptions(id);
			if (op == null)
			{
				continue;
			}
			try
			{
				for (AbstractFunction f : op.getStatFuncs(null, null))
				{
					parts.add(statName(f.getStat().name()) + " +" + trim(f.getValue()));
				}
			}
			catch (Exception e)
			{
				// Not shown.
			}
			if (op.hasActiveSkill())
			{
				parts.add("active: " + op.getActiveSkill().getName() + " " + op.getActiveSkill().getLevel());
			}
			if (op.hasPassiveSkill())
			{
				parts.add("passive: " + op.getPassiveSkill().getName() + " " + op.getPassiveSkill().getLevel());
			}
			if (op.hasActivationSkills())
			{
				for (org.l2jmobius.gameserver.mechanics.options.OptionSkillHolder h : op.getActivationSkills())
				{
					parts.add("chance: " + h.getSkill().getName() + " " + h.getSkill().getLevel());
				}
			}
		}
		return parts.isEmpty() ? "augmented" : String.join(", ", parts);
	}

	private static String trim(double v)
	{
		return v == Math.rint(v) ? String.valueOf((long) v) : String.format(java.util.Locale.ROOT, "%.1f", v);
	}

	private static String statName(String stat)
	{
		final String s = stat.toUpperCase(java.util.Locale.ROOT);
		final Map<String, String> m = Map.ofEntries(Map.entry("POWER_ATTACK", "P.Atk"), Map.entry("MAGIC_ATTACK", "M.Atk"), Map.entry("POWER_DEFENCE", "P.Def"), Map.entry("MAGIC_DEFENCE", "M.Def"), Map.entry("MAX_HP", "Max HP"), Map.entry("MAX_MP", "Max MP"), Map.entry("MAX_CP", "Max CP"), Map.entry("REGENERATE_HP_RATE", "HP regen"), Map.entry("REGENERATE_MP_RATE", "MP regen"), Map.entry("STAT_STR", "STR"), Map.entry("STAT_CON", "CON"), Map.entry("STAT_DEX", "DEX"), Map.entry("STAT_INT", "INT"), Map.entry("STAT_MEN", "MEN"), Map.entry("STAT_WIT", "WIT"), Map.entry("ACCURACY_COMBAT", "Accuracy"), Map.entry("EVASION_RATE", "Evasion"), Map.entry("CRITICAL_RATE", "Crit.rate"), Map.entry("POWER_ATTACK_SPEED", "Atk.Spd"), Map.entry("MAGIC_ATTACK_SPEED", "Cast.Spd"), Map.entry("MOVE_SPEED", "Speed"));
		final String n = m.get(s);
		return n != null ? n : stat.toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
	}

	// ---------------------------------------------------------------- storage

	private static void load()
	{
		if (!Files.exists(FILE))
		{
			return;
		}
		try
		{
			final Object root = AiData.parseJson(Files.readString(FILE, StandardCharsets.UTF_8));
			_nextId = Math.max(1, AiData.getInt(root, "next"));
			for (Object o : AiData.getList(root, "lots"))
			{
				final Lot lot = new Lot(AiData.getInt(o, "id"), "BUY".equals(AiData.getString(o, "kind", "SELL")) ? Kind.BUY : Kind.SELL, AiData.getInt(o, "owner"), AiData.getString(o, "name", "?"), AiData.getBoolean(o, "bot", false), AiData.getBoolean(o, "unit", false), (long) AiData.getDouble(o, "created"), (long) AiData.getDouble(o, "expires"));
				lot.adena = (long) AiData.getDouble(o, "adena");
				lot.items.addAll(wants(AiData.getList(o, "items")));
				final String res = AiData.getString(o, "res", "");
				if (!res.isEmpty())
				{
					lot.reservedFor = res;
					lot.reservedUntil = (long) AiData.getDouble(o, "resUntil");
				}
				for (Object x : AiData.getList(o, "lines"))
				{
					final Line l = new Line(AiData.getInt(x, "id"), AiData.getInt(x, "n"), AiData.getInt(x, "e"), AiData.getInt(x, "obj"), AiData.getInt(x, "aug"));
					l.unitAdena = (long) AiData.getDouble(x, "ua");
					l.unitItems.addAll(wants(AiData.getList(x, "ui")));
					lot.lines.add(l);
				}
				if (!lot.lines.isEmpty() && (lot.id > 0))
				{
					LOTS.put(lot.id, lot);
					_nextId = Math.max(_nextId, lot.id + 1);
				}
			}
			_nextOffer = Math.max(1, AiData.getInt(root, "nextOffer"));
			final long now = System.currentTimeMillis();
			for (Object o : AiData.getList(root, "offers"))
			{
				final List<?> q = AiData.getList(o, "q");
				final int[] qty = new int[q.size()];
				for (int i = 0; i < qty.length; i++)
				{
					qty[i] = ((Double) q.get(i)).intValue();
				}
				final Offer of = new Offer(AiData.getInt(o, "id"), AiData.getInt(o, "lot"), AiData.getInt(o, "from"), AiData.getString(o, "name", "?"), AiData.getBoolean(o, "bot", false), qty, (long) AiData.getDouble(o, "adena"), (long) AiData.getDouble(o, "created"), (long) AiData.getDouble(o, "expires"), AiData.getString(o, "note", ""));
				of.items.addAll(wants(AiData.getList(o, "items")));
				if ((of.id > 0) && (of.expires > now) && LOTS.containsKey(of.lotId))
				{
					OFFERS.put(of.id, of);
					_nextOffer = Math.max(_nextOffer, of.id + 1);
				}
			}
			for (Object o : AiData.getList(root, "hist"))
			{
				final Hist h = new Hist((long) AiData.getDouble(o, "t"), AiData.getInt(o, "c"), AiData.getString(o, "x", ""), AiData.getBoolean(o, "seen", true));
				HISTORY.computeIfAbsent(h.charId(), k -> new ArrayDeque<>()).addLast(h);
			}
			readStood(STOOD, root); // ADR-0078
		}
		catch (Exception e)
		{
			LOGGER.warning("AiBazaar: cannot read " + FILE.toAbsolutePath() + ": " + e.getMessage());
		}
	}

	private static List<Want> wants(List<?> list)
	{
		final List<Want> out = new ArrayList<>();
		for (Object o : list)
		{
			if (o instanceof List<?> a && (a.size() >= 3))
			{
				out.add(new Want(((Double) a.get(0)).intValue(), ((Double) a.get(1)).intValue(), ((Double) a.get(2)).intValue()));
			}
		}
		return out;
	}

	private static List<Object> wantsJson(List<Want> list)
	{
		final List<Object> out = new ArrayList<>();
		for (Want w : list)
		{
			out.add(new ArrayList<Object>(List.of((double) w.itemId(), (double) w.count(), (double) w.minEnchant())));
		}
		return out;
	}

	static void save()
	{
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("next", (double) _nextId);
		final List<Object> lots = new ArrayList<>();
		for (Lot l : LOTS.values())
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", (double) l.id);
			m.put("kind", l.kind.name());
			m.put("owner", (double) l.ownerId);
			m.put("name", l.owner);
			m.put("bot", l.bot);
			m.put("unit", l.perUnit);
			m.put("created", (double) l.created);
			m.put("expires", (double) l.expires);
			m.put("adena", (double) l.adena);
			m.put("items", wantsJson(l.items));
			if (l.reservedFor != null)
			{
				m.put("res", l.reservedFor);
				m.put("resUntil", (double) l.reservedUntil);
			}
			final List<Object> lines = new ArrayList<>();
			for (Line x : l.lines)
			{
				final Map<String, Object> lm = new LinkedHashMap<>();
				lm.put("id", (double) x.itemId);
				lm.put("n", (double) x.count);
				lm.put("e", (double) x.enchant);
				lm.put("obj", (double) x.objectId);
				lm.put("aug", (double) x.augment);
				lm.put("ua", (double) x.unitAdena);
				lm.put("ui", wantsJson(x.unitItems));
				lines.add(lm);
			}
			m.put("lines", lines);
			lots.add(m);
		}
		root.put("lots", lots);
		root.put("nextOffer", (double) _nextOffer);
		final List<Object> offers = new ArrayList<>();
		for (Offer o : OFFERS.values())
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", (double) o.id);
			m.put("lot", (double) o.lotId);
			m.put("from", (double) o.fromId);
			m.put("name", o.from);
			m.put("bot", o.bot);
			final List<Object> q = new ArrayList<>();
			for (int n : o.qty)
			{
				q.add((double) n);
			}
			m.put("q", q);
			m.put("items", wantsJson(o.items));
			m.put("adena", (double) o.adena);
			m.put("created", (double) o.created);
			m.put("expires", (double) o.expires);
			m.put("note", o.note);
			offers.add(m);
		}
		root.put("offers", offers);
		final List<Object> hist = new ArrayList<>();
		for (Deque<Hist> d : HISTORY.values())
		{
			for (Hist h : d)
			{
				final Map<String, Object> m = new LinkedHashMap<>();
				m.put("t", (double) h.time());
				m.put("c", (double) h.charId());
				m.put("x", h.text());
				m.put("seen", h.seen());
				hist.add(m);
			}
		}
		root.put("hist", hist);
		root.put("stood", stoodJson(STOOD)); // ADR-0078
		AiChronicle.writeAtomic(FILE, AiLlm.toJsonText(root));
	}
}
