/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1010 (owner quiz 30.12, "where the bots take gems and crystals": "the easiest way to D crystals is to break cheap D weapons of the shop ...
 * C crystals - cheap C duals of D swords made at blacksmith Pushkin ... A and S gems are bought when there is no AA and no stones"): the crystals and
 * gems of a goal, when everything else for it is there. Part of the family AiDwarfWork (body: ItemData, ItemTemplate).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.instance.Item;

/**
 * AiTrip CRAFT_BUY, Giran (ARCHITECTURE 18zzzzn):
 * <ul>
 * <li><b>D crystals</b>: a crystallizer buys D gear at a merchant and breaks it, when that is cheaper than the crystals it lacks ({@link #cheapest}).</li>
 * <li><b>C crystals</b>: Crimson Sword + Elven Sword + 54 D crystals at a town blacksmith (multisell 1001) -> a C dual of 784 crystals, broken at
 * once; about 2 600 adena a crystal, two millions at a time - only when the lacking crystals alone cost more.</li>
 * <li><b>B crystals</b>: no such way - no merchant sells the C swords of a B dual, on the Market they cost more than the crystals.</li>
 * <li><b>A and S gems</b>: for the Ancient Adena in the bag at the Merchant of Mammon when he stands here ({@link #step}); the seal stones
 * would pay - the craft waits for them to be changed ({@link #waitsForMammon}); else for adena; for sale - dearer ({@link #asking}).</li>
 * <li><b>D crystals for sale</b> (ADR-1011, owner quiz 01.01.2027: "yes, to the Market cheaper than the Luxury Shop"): a crystallizer with
 * spare adena buys the cheapest D pieces of a merchant, breaks them ({@link #forSale}, AiTrip SHOP) and lists the crystals on the Market a
 * quarter under the Luxury Shop ({@link #asking}); what a clanmate's goal lacks goes to the clan warehouse first (AiClanWork.brings).</li>
 * </ul>
 */
final class AiCrystalWork
{
	static final int CRYSTAL_D = 1458;
	static final int CRYSTAL_C = 1459;
	static final int GEM_A = 2133;
	static final int GEM_S = 2134;
	/** Pieces bought at a time. */
	static final int PIECES = 8;
	/** The dual of multisell 1001: the two swords, the D crystals, the fee, the product. */
	static final int SWORD_ONE = 127;
	static final int SWORD_TWO = 130;
	static final int DUAL_CRYSTALS_D = 54;
	static final int DUAL_FEE = 35_100;
	static final int DUAL = 2552;
	/** The blacksmiths of multisell 1001. */
	private static final Set<Integer> SMITHS = Set.of(30283, 30298, 30300, 30307, 30317, 30363, 30458, 30471, 30526, 30527, 30564, 30688, 30898, 31583, 31990, 31271, 31316, 31960);
	/** A and S gems on the Market: the price of other goods times this, a little under the Luxury Shop. */
	static final double DEAR = 1.5;
	static final double UNDER_LUXURY = 0.95;
	/** Milliseconds a goal waits for the Merchant of Mammon before its gems are bought for adena after all. */
	static final long MAMMON_MS = 2 * 60 * 60_000L;
	/** ADR-1011: crystals on the Market - this share of the Luxury Shop's price; a crystallizer keeps at most so many D crystals for sale. */
	static final double SALE_UNDER = 0.75;
	static final int SALE_STOCK = 400;
	/** ADR-1011: the pieces to break for sale take at most 1 / this of the bag's adena, once in so many milliseconds. */
	static final int SALE_MONEY_PART = 3;
	static final long SALE_MS = 60 * 60_000L;

	/** A piece a merchant in reach sells: what it costs, how many crystals it gives. */
	record Piece(int item, int npc, int price, int crystals)
	{
	}

	/** What to buy and break: {@code count} of {@code piece}. */
	record Break(Piece piece, int count)
	{
		long cost()
		{
			return (long) piece.price() * count;
		}
	}

	/** The work of a trip: its shopping list (one plan a list), the pieces to break, the dual. */
	private static final class Work
	{
		final Map<Integer, Integer> buy;
		final Set<Integer> gemsTried = new HashSet<>();
		Break pieces;
		boolean swords;
		boolean dual;

		Work(Map<Integer, Integer> buy)
		{
			this.buy = buy;
		}
	}

	private static final Map<String, Work> WORK = new ConcurrentHashMap<>();
	private static final Map<String, Break> SALE = new ConcurrentHashMap<>();
	private static final Map<String, Long> SALE_AT = new ConcurrentHashMap<>();
	private static final Map<String, Long> MAMMON = new ConcurrentHashMap<>();
	private static volatile Set<Integer> _sellersD;

	private AiCrystalWork()
	{
	}

	// ---------------------------------------------------------------- pure rules (harness)

	/** The cheapest way to {@code lack} crystals out of the pieces on sale, {@code null} - the crystals themselves at {@code price} are not dearer. */
	static Break cheapest(List<Piece> pieces, int lack, long price)
	{
		Break best = null;
		for (Piece p : pieces)
		{
			final int n = (p.crystals() <= 0) || (p.price() <= 0) || (lack <= 0) ? 0 : ((lack + p.crystals()) - 1) / p.crystals();
			if ((n > 0) && (n <= PIECES))
			{
				final Break b = new Break(p, n);
				best = (b.cost() < (price * lack)) && ((best == null) || (b.cost() < best.cost())) ? b : best;
			}
		}
		return best;
	}

	/** ADR-1011: the Market price of a crystal - {@link #SALE_UNDER} of the Luxury Shop's ({@code luxury} below 1 - it sells none: 0). */
	static long sale(long luxury)
	{
		return luxury > 0 ? Math.max(1, Math.round(luxury * SALE_UNDER)) : 0;
	}

	/**
	 * ADR-1011: the pieces a crystallizer buys to break for sale - the cheapest a crystal among those whose crystals cost at most
	 * AiDwarfWork.BREAK_SHARE of the Market price {@code sale}; as many as {@code money} pays, {@link #PIECES} at most, up to {@link #SALE_STOCK}
	 * crystals with the {@code stock} it holds. {@code null} - nothing pays.
	 */
	static Break forSale(List<Piece> pieces, long money, int stock, long sale)
	{
		Break best = null;
		for (Piece p : pieces)
		{
			if ((p.crystals() <= 0) || (p.price() <= 0) || (((double) p.price() / p.crystals()) > (sale * AiDwarfWork.BREAK_SHARE)))
			{
				continue;
			}
			final int room = Math.max(0, ((SALE_STOCK - stock) + p.crystals()) - 1) / p.crystals();
			final int n = (int) Math.min(PIECES, Math.min(money / p.price(), room));
			if ((n > 0) && ((best == null) || (((long) p.price() * best.piece().crystals()) < ((long) best.piece().price() * p.crystals()))))
			{
				best = new Break(p, n);
			}
		}
		return best;
	}

	/** The dual pays: its whole cost is under that of the crystals lacking (what is left over is a gain, not counted). */
	static boolean dualPays(long swords, long crystalD, int lack, int gives, long price)
	{
		return (swords > 0) && (crystalD > 0) && (lack > 0) && (lack <= gives) && ((swords + (DUAL_CRYSTALS_D * crystalD) + DUAL_FEE) < (price * lack));
	}

	/** The Market price of a gem no merchant sells: dearer, but under the Luxury Shop ({@code luxury} below 1 - it does not sell it). */
	static long dear(long price, long luxury)
	{
		final long up = Math.round(price * DEAR);
		return luxury > 0 ? Math.min(up, Math.max(1, (long) (luxury * UNDER_LUXURY))) : up;
	}

	/**
	 * The gems wait: the Merchant of Mammon stands here, the Ancient Adena in the bag does not pay him yet, with the spare seal stones it does
	 * (the priest changes them - AiSignsTrade), and the goal has not waited too long. Enough in the bag - no wait: bought on this trip.
	 */
	static boolean waits(boolean here, long inBag, long withStones, long need, Long since, long now)
	{
		return here && (need > 0) && (inBag < need) && (withStones >= need) && ((since == null) || ((now - since) < MAMMON_MS));
	}

	// ---------------------------------------------------------------- the gems

	/** AiBazaarBot.list: the price of a stack. */
	static long asking(int item, long price)
	{
		if ((item == GEM_A) || (item == GEM_S))
		{
			return dear(price, AiTraders.price(item));
		}
		final long sale = (item >= CRYSTAL_D) && (item <= CRYSTAL_D + 4) ? sale(AiTraders.price(item)) : 0; // ADR-1011: the crystals D..S.
		return sale > 0 ? Math.min(price, sale) : price;
	}

	// ---------------------------------------------------------------- D crystals for sale (ADR-1011)

	/** AiTrip SHOP, the shopping done: a crystallizer with no lack of its own plans the pieces to break for sale. @return planned */
	static boolean plansSale(AiTrip trip, AiBot bot, Player me)
	{
		final long now = System.currentTimeMillis();
		final Long at = SALE_AT.get(bot.getName());
		if ((AiSocial.crystallizeLevel(me) <= 0) || !AiCrystal.config().enabled() || (AiBag.freeSlots(me) < (PIECES + 2)) || ((at != null) && ((now - at) < SALE_MS)) || (bot.getGoals().getWish().missing().getOrDefault(CRYSTAL_D, 0) > 0))
		{
			return false;
		}
		final long money = Math.max(0, (long) me.getAdena() - AiBuffs.owedBy(me.getName())) / SALE_MONEY_PART;
		final Break b = forSale(piecesHere(trip, me), money, count(me, CRYSTAL_D), sale(AiTraders.price(CRYSTAL_D)));
		if (b == null)
		{
			return false;
		}
		SALE.put(bot.getName(), b);
		log(bot, "for sale: " + AiBrain.itemName(b.piece().item()) + " x" + b.count() + " for " + b.cost() + " -> " + (b.count() * b.piece().crystals()) + " D crystals, the Market pays " + sale(AiTraders.price(CRYSTAL_D)) + " each");
		return true;
	}

	/** AiTrip SHOP: walks to the merchant of {@link #plansSale}, buys the pieces and breaks them. @return {@code true} - still on the way */
	static boolean sells(AiTrip trip, AiBot bot, Player me)
	{
		final Break b = SALE.get(bot.getName());
		final Npc shop = b == null ? null : trip.find(me, n -> n.getId() == b.piece().npc());
		if (shop == null)
		{
			SALE.remove(bot.getName());
			return false;
		}
		if (!trip.walkTo(me, shop))
		{
			return true;
		}
		trip.acted();
		SALE.remove(bot.getName());
		SALE_AT.put(bot.getName(), System.currentTimeMillis());
		final int before = count(me, CRYSTAL_D);
		int broken = 0;
		for (int i = 0; i < b.count(); i++)
		{
			if (!AiSocial.buyFromNpc(me, b.piece().item(), 1, b.piece().price(), shop) || !breakOne(me, b.piece().item()))
			{
				break; // Not bought or not broken: no second one.
			}
			broken++;
		}
		final int got = count(me, CRYSTAL_D) - before;
		if (got > 0)
		{
			bot.event("craft", "купил" + bot.getPersona().g("", "а") + " у торговца " + AiBrain.itemName(b.piece().item()) + " x" + broken + " и разбил" + bot.getPersona().g("", "а") + " на кристаллы D на продажу: " + got);
			AiClanWork.brings(bot, CRYSTAL_D); // A clanmate's goal lacks them - the clan warehouse first, the Market gets the rest.
		}
		log(bot, "for sale: bought and broke " + AiBrain.itemName(b.piece().item()) + " " + broken + "/" + b.count() + " at " + shop.getName() + " -> " + got + " D crystals");
		return false;
	}

	/** AiTrip CRAFT_BUY: the goal lacks A / S gems the bot can have for Ancient Adena - the craft waits for the Merchant of Mammon (AiSignsTrade buys). */
	static boolean waitsForMammon(AiTrip trip, AiBot bot, Player me, Map<Integer, Integer> buy, long now)
	{
		final int need = AiSignsTrade.gemCost(GEM_A, buy.getOrDefault(GEM_A, 0)) + AiSignsTrade.gemCost(GEM_S, buy.getOrDefault(GEM_S, 0));
		if (need <= 0)
		{
			MAMMON.remove(bot.getName());
			return false;
		}
		final boolean here = trip.find(me, n -> n.getId() == AiSignsRules.MAMMON_MERCHANT) != null;
		if (!waits(here, me.getAncientAdena(), (long) me.getAncientAdena() + AiSignsTrade.spareStoneValue(me), need, MAMMON.get(bot.getName()), now))
		{
			return false;
		}
		MAMMON.putIfAbsent(bot.getName(), now);
		log(bot, "gems for " + need + " AA at the Merchant of Mammon after the seal stones are changed - not for adena");
		return true;
	}

	// ---------------------------------------------------------------- the crystals

	/**
	 * AiTrip CRAFT_BUY: the materials are out of the warehouse, {@code buy} is still to be bought. @return {@code true} - on the way to a merchant or
	 * just did something here
	 */
	static boolean step(AiTrip trip, AiBot bot, Player me, Map<Integer, Integer> buy)
	{
		Work w = WORK.get(bot.getName());
		if ((w == null) || (w.buy != buy))
		{
			w = plan(trip, bot, me, buy);
			WORK.put(bot.getName(), w);
		}
		for (int gem : new int[]
		{
			GEM_A,
			GEM_S
		})
		{
			// A / S gems: for the Ancient Adena in the bag at the Merchant of Mammon when he stands here; the rest - for adena below.
			final int each = AiSignsTrade.gemCost(gem, 1);
			final int n = each <= 0 ? 0 : Math.min(buy.getOrDefault(gem, 0), me.getAncientAdena() / each);
			final Npc mammon = (n <= 0) || w.gemsTried.contains(gem) ? null : trip.find(me, npc -> npc.getId() == AiSignsRules.MAMMON_MERCHANT);
			if (mammon == null)
			{
				continue;
			}
			if (!trip.walkTo(me, mammon))
			{
				return true;
			}
			trip.acted();
			w.gemsTried.add(gem);
			final int got = AiSignsTrade.buyGems(bot, me, mammon, gem, n);
			buy.computeIfPresent(gem, (k, v) -> v > got ? v - got : null);
			if (got > 0)
			{
				bot.event("buy", "купил" + bot.getPersona().g("", "а") + " у Маммона " + AiBrain.itemName(gem) + " x" + got + " за Ancient Adena");
			}
			log(bot, "gems at the Merchant of Mammon: " + AiBrain.itemName(gem) + " " + got + "/" + n + " for AA, AA left " + me.getAncientAdena());
			return true;
		}
		if (w.swords)
		{
			final Npc shop = seller(trip, me, SWORD_ONE, SWORD_TWO);
			if (shop == null)
			{
				w.swords = false;
				return false;
			}
			if (!trip.walkTo(me, shop))
			{
				return true;
			}
			trip.acted();
			w.swords = false;
			if (AiSocial.buyFromNpc(me, SWORD_ONE, 1, price(shop.getId(), SWORD_ONE), shop) && AiSocial.buyFromNpc(me, SWORD_TWO, 1, price(shop.getId(), SWORD_TWO), shop))
			{
				w.dual = true;
				buy.remove(CRYSTAL_C);
				buy.merge(CRYSTAL_D, DUAL_CRYSTALS_D, Integer::sum);
				bot.event("buy", "купил" + bot.getPersona().g("", "а") + " Crimson Sword и Elven Sword - сделаю у кузнеца дуалы и разобью на кристаллы C");
			}
			return true;
		}
		if (w.pieces == null)
		{
			return false;
		}
		final Break b = w.pieces;
		final Npc shop = trip.find(me, n -> n.getId() == b.piece().npc());
		if (shop == null)
		{
			w.pieces = null;
			return false;
		}
		if (!trip.walkTo(me, shop))
		{
			return true;
		}
		trip.acted();
		w.pieces = null;
		final int before = me.getInventory().getInventoryItemCount(CRYSTAL_D, -1, false);
		int broken = 0;
		for (int i = 0; i < b.count(); i++)
		{
			if (!AiSocial.buyFromNpc(me, b.piece().item(), 1, b.piece().price(), shop) || !breakOne(me, b.piece().item()))
			{
				break; // Not bought or not broken: no second one.
			}
			broken++;
		}
		final int got = me.getInventory().getInventoryItemCount(CRYSTAL_D, -1, false) - before;
		buy.computeIfPresent(CRYSTAL_D, (k, n) -> n > got ? n - got : null);
		if (broken > 0)
		{
			bot.event("craft", "купил" + bot.getPersona().g("", "а") + " у торговца " + AiBrain.itemName(b.piece().item()) + " x" + broken + " и разбил" + bot.getPersona().g("", "а") + " на кристаллы D: " + got);
		}
		log(bot, "bought and broke " + AiBrain.itemName(b.piece().item()) + " " + broken + "/" + b.count() + " at " + shop.getName() + " for " + b.cost() + " -> " + got + " D crystals");
		return true;
	}

	/** AiTrip CRAFT_BUY: everything is bought - the swords become a dual at the blacksmith, the dual becomes crystals. @return like {@link #step} */
	static boolean smith(AiTrip trip, AiBot bot, Player me)
	{
		final Work w = WORK.get(bot.getName());
		if ((w == null) || !w.dual)
		{
			return false;
		}
		final Npc smith = trip.find(me, n -> SMITHS.contains(n.getId()));
		if ((smith != null) && !trip.walkTo(me, smith))
		{
			return true;
		}
		trip.acted();
		w.dual = false;
		final Item made = smith == null ? null : AiSocial.smithExchange(me, SWORD_ONE, Map.of(SWORD_TWO, 1, CRYSTAL_D, DUAL_CRYSTALS_D), DUAL_FEE, DUAL, smith, "dual to break");
		final boolean ok = (made != null) && AiSocial.crystallizeOwn(me, made.getObjectId()).success();
		if (ok)
		{
			bot.event("craft", "сделал" + bot.getPersona().g("", "а") + " у " + smith.getName() + " C-дуалы и разбил" + bot.getPersona().g("", "а") + " их на кристаллы");
		}
		log(bot, "C dual at " + (smith == null ? "nobody" : smith.getName()) + ": " + (ok ? "broken, C crystals now " + me.getInventory().getInventoryItemCount(CRYSTAL_C, -1, false) : made == null ? "NOT made" : "made, NOT broken"));
		return true;
	}

	private static Work plan(AiTrip trip, AiBot bot, Player me, Map<Integer, Integer> buy)
	{
		final Work w = new Work(buy);
		final int level = AiSocial.crystallizeLevel(me);
		if ((level <= 0) || !AiCrystal.config().enabled() || (AiBag.freeSlots(me) < (PIECES + 2))) // crystals.json "enabled": the owner's switch.
		{
			return w;
		}
		final int lackD = buy.getOrDefault(CRYSTAL_D, 0);
		final long unitD = AiShotKit.goalPrice(AiData.getSupply(CRYSTAL_D));
		w.pieces = lackD <= 0 ? null : cheapest(piecesHere(trip, me), lackD, unitD);
		final int lackC = buy.getOrDefault(CRYSTAL_C, 0);
		final Npc shop = (level < 2) || (lackC <= 0) || (count(me, SWORD_ONE) > 0) || (count(me, SWORD_TWO) > 0) ? null : seller(trip, me, SWORD_ONE, SWORD_TWO);
		if (shop != null)
		{
			final ItemTemplate dual = ItemData.getInstance().getTemplate(DUAL);
			w.swords = (dual != null) && dualPays((long) price(shop.getId(), SWORD_ONE) + price(shop.getId(), SWORD_TWO), unitD, lackC, dual.getCrystalCount(), AiShotKit.goalPrice(AiData.getSupply(CRYSTAL_C))) && (trip.find(me, n -> SMITHS.contains(n.getId())) != null);
		}
		if ((w.pieces != null) || w.swords)
		{
			log(bot, "plan: " + (w.pieces == null ? "" : lackD + " D crystals (" + unitD + " each) out of " + AiBrain.itemName(w.pieces.piece().item()) + " x" + w.pieces.count() + " for " + w.pieces.cost()) + (w.swords ? " a C dual for " + lackC + " C crystals" : ""));
		}
		return w;
	}

	/** The D gear of the merchants in reach that the bot has none of: only what was bought for it is broken. */
	private static List<Piece> piecesHere(AiTrip trip, Player me)
	{
		final List<Piece> out = new ArrayList<>();
		for (int npc : sellersD())
		{
			if (trip.find(me, n -> n.getId() == npc) == null)
			{
				continue;
			}
			for (AiData.Gear g : AiData.getAllGear())
			{
				final int price = g.grade() != AiCrystal.GRADE_D ? 0 : price(npc, g.id());
				final ItemTemplate t = price > 0 ? ItemData.getInstance().getTemplate(g.id()) : null;
				if ((t != null) && t.isCrystallizable() && (t.getCrystalItemId() == CRYSTAL_D) && (count(me, g.id()) == 0))
				{
					out.add(new Piece(g.id(), npc, price, t.getCrystalCount()));
				}
			}
		}
		return out;
	}

	private static Set<Integer> sellersD()
	{
		Set<Integer> sellers = _sellersD;
		if (sellers == null)
		{
			sellers = new HashSet<>();
			for (AiData.Gear g : AiData.getAllGear())
			{
				if (g.grade() == AiCrystal.GRADE_D)
				{
					sellers.addAll(AiKb.sellersOf(g.id()));
				}
			}
			sellers.remove(AiBrain.GM_SHOP_NPC);
			_sellersD = sellers;
		}
		return sellers;
	}

	/** One merchant in reach that sells both. */
	private static Npc seller(AiTrip trip, Player me, int one, int two)
	{
		final Set<Integer> both = AiKb.sellersOf(one);
		both.retainAll(AiKb.sellersOf(two));
		both.remove(AiBrain.GM_SHOP_NPC);
		return trip.find(me, n -> both.contains(n.getId()));
	}

	private static int price(int npc, int item)
	{
		final int price = AiKb.shopPrice(npc, item);
		return price > 0 ? AiBrain.botPrice(item, price) : 0;
	}

	private static int count(Player me, int item)
	{
		return me.getInventory().getInventoryItemCount(item, -1);
	}

	private static boolean breakOne(Player me, int item)
	{
		for (Item it : me.getInventory().getItems())
		{
			if ((it.getId() == item) && !it.isEquipped())
			{
				return AiSocial.crystallizeOwn(me, it.getObjectId()).success();
			}
		}
		return false;
	}

	static void forget(AiBot bot)
	{
		WORK.remove(bot.getName());
		MAMMON.remove(bot.getName());
		SALE.remove(bot.getName());
	}

	private static void log(AiBot bot, String text)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "CRAFT", "CRYSTALS " + text);
		}
	}
}
