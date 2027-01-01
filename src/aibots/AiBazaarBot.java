/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 15.11e - a bot on the Market (user 15.11: "I don't like them wasting time sitting in stores; they can trade in the chat,
 * buying and selling now and then; several messages if one does not hold it"; quiz: items through the market, the chat calls to it
 * every ~10 min with prices per unit (WTS / WTB / WTT); the bots look at the market out of a fight every ~10 min - buy what their goal
 * needs (up to 1.6x the value), list their surplus (value x greed), barter for what their goal lacks, post WTB orders; a bargain in
 * whispers about a lot ends with «a private lot for you or a trade when we meet?»).
 * No core calls: the market (AiBazaar), chat (AiSocial), the trade window (AiSocial.sellTrade).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.EtcItem;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.ItemContainer;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * A bot on the market (ARCHITECTURE 18u).
 * <ol>
 * <li><b>Every ~{@value #GAP_MIN} min out of a fight</b> (not in a deal, not escaping): take SELL lots with what its craft goal lacks (or
 * the goal's item itself) at most {@value #MAX_PRICE}x the value, from bag + bank minus the buff wallet; fill others' BUY orders with
 * its surplus at {@value #MIN_SELL}x the value or more; list its surplus (materials, parts, recipes, crystals its goal does not use;
 * sealed / top gear it does not wear) - stacks per unit at value x (1.1 + 0.3 greed), gear one lot each (a third of them part
 * barter: a missing item of its goal instead of some adena); post WTB orders (per unit) for missing items no merchant sells.</li>
 * <li><b>The chat</b> (user 18.11, too much spam): each bot at most once in {@value #AD_GAP_MIN} min one «WTS» (or «WTT») line - only its
 * most expensive offer, and at most once in {@value #AD_GAP_MIN} min one «WTB» line - only what it needs most (the goal's item, then what
 * the goal lacks), «- na rynke (Alt+B)», at most {@value #CHAT_MAX} characters (plus the trade channel slot of AiBuffs: one line in 15 s
 * server-wide).</li>
 * <li><b>A player bargains in whispers</b> about a lot («#12 za 15k?», an item name and a number): the bot's floor is 80-90 % of its price
 * by greed (a friend - 75 %); agreed - «1) a private lot (15 min, Alt+B) or 2) a trade when we meet?». 1 - the goods move to a lot for him
 * only at the agreed price; 2 - one stack in the bag: «come to me and open a trade» (hook H4), else the private lot.</li>
 * <li><b>Core 16.11d - swaps</b> (user 16.11: "no money - a roughly equal swap: a Tallum part for my Dark Crystal; between themselves
 * too; a little less or a little more; the difference in resources, adena, enchant scrolls"): a lot with what the bot needs (its craft
 * goal, gear better than worn) that a plain purchase does not take - an offer ({@link #propose}) of its surplus (what the owner wants
 * first: a bot's goal, a player's WTB orders and barter wants; then gear, parts, recipes, enchant scrolls, materials) for 0.82-1.06 of
 * the price by its greed, the gap in adena; an offer on its own lot ({@link #judge}) - the items at value, x1.15 what it needs, x0.8
 * plain materials it does not; accepted at 0.86-0.98 of the price by greed (a friend - 5 % less).</li>
 * </ol>
 */
final class AiBazaarBot
{
	static final int GAP_MIN = 10;
	private static final long GAP_MS = GAP_MIN * 60_000L;
	static final double MAX_PRICE = 1.6;
	static final double MIN_SELL = 0.8;
	private static final int CHAT_MAX = 190;
	private static final int MAX_ORDERS = 2;
	private static final long TALK_TTL_MS = 10 * 60_000L;
	private static final Pattern LOT_REF = Pattern.compile("(?:#|lot\\s*|лот\\s*|лоте\\s*|лота\\s*)(\\d{1,6})");

	/** Core 15.11g: outgrown gear worth less than this (a piece, fair price) goes to the merchant at once. */
	static final long MIN_GEAR_LOT = 20_000;
	/** Core 15.11g: outgrown gear waits this long in the bag for its lot to be posted (10 lots full, fights) - then the merchant. */
	private static final long HOLD_MS = 3 * 3_600_000L;
	/** Core 15.11g: at most this part of the bot's max load is outgrown gear kept for the market. */
	private static final int HOLD_LOAD_PART = 5;
	/** Core 15.11g: the object ids of outgrown gear seen in a bag, when first seen. */
	private static final Map<Integer, Long> HOLD_SINCE = new ConcurrentHashMap<>();
	/** Core 15.11g: outgrown gear of the bag already listed once - when its lot is over, the merchant. */
	private static final Set<Integer> TRIED = ConcurrentHashMap.newKeySet();
	/** Core 15.11g: a bot buys gear it would wear (or grows into) on the market at most at the GM shop's price (+12% a level). */
	static final double ENCHANT_STEP = 0.12;

	private final AiBot _bot;
	private long _next = System.currentTimeMillis() + Rnd.get(90_000, 600_000);
	private long _nextAd = System.currentTimeMillis() + Rnd.get(120_000, 600_000);
	/** User 18.11: the bot's WTS (its most expensive lot) and WTB (its most needed item) - each at most once in {@value #AD_GAP_MIN} min. */
	private long _nextWtb = System.currentTimeMillis() + Rnd.get(300_000, 900_000);
	static final int AD_GAP_MIN = 15;
	private static final long AD_GAP_MS = AD_GAP_MIN * 60_000L;
	private int _bought;
	private int _sold;

	/** A bargain with a player about one lot. */
	private static final class Talk
	{
		final int lotId;
		final long ask;
		long last;
		int rounds;
		long agreed;
		boolean asked;
		long at = System.currentTimeMillis();

		Talk(int lotId, long ask)
		{
			this.lotId = lotId;
			this.ask = ask;
			last = ask;
		}
	}

	private final Map<String, Talk> _talks = new ConcurrentHashMap<>();
	/** A sale agreed for a trade when they meet: player -> {item id, count, price}. */
	private final Map<String, int[]> _trades = new ConcurrentHashMap<>();

	AiBazaarBot(AiBot bot)
	{
		_bot = bot;
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String text)
	{
		AiDebugLog.log(_bot.getName(), "MARKET", text);
	}

	// ---------------------------------------------------------------- values

	/** The reference value of an item (goods: kb value; gear: its price), 0 = unknown (never traded by the bots). */
	static long value(int itemId)
	{
		final long[] market = AiBazaar.marketRange(itemId);
		if (market != null)
		{
			return market[1]; // Core 16.11c: the x25 market (kb/market_prices.json) - B+ gear, kept C gear, parts / recipes of C+ gear.
		}
		final AiData.Good g = AiData.getGood(itemId);
		if (g != null)
		{
			return g.value();
		}
		final AiData.Gear gear = AiData.getGear(itemId);
		if (gear != null)
		{
			return gear.price();
		}
		final AiData.Supply s = AiData.getSupply(itemId);
		if ((s == null) && AiBag.marketGood(itemId))
		{
			// Core 28.11b: life stones, clan eggs, Lunargent, Moonstone Shards - the item's reference (shop) price.
			final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
			return t == null ? 0 : Math.max(1, t.getReferencePrice());
		}
		return s == null ? 0 : s.price();
	}

	/**
	 * Core 16.11b / 16.11c: the asking price of kept gear and of the market's goods - between low and high of kb/market_prices.json by the
	 * bot's greed (0 - low, 1 - high), +12% a level of enchant; not in the table - value x (1.1 + 0.3 x greed) as before.
	 */
	static long premium(int itemId, int enchant, double greed)
	{
		final long[] market = AiBazaar.marketRange(itemId);
		final double base = market != null ? market[0] + ((market[2] - market[0]) * Math.max(0, Math.min(1, greed))) : value(itemId) * (1.1 + (0.3 * greed));
		return Math.max(1, Math.round(base * (1 + (ENCHANT_STEP * Math.max(0, enchant)))));
	}

	/**
	 * Owner report 11.12 (quiz 11.12): the asking price of this bot for an item - {@code price} (its own rule: premium, value x mult, fair)
	 * cut under the live GM shop price by its greed (AiBazaar.gmCapped); not sold by the GM shop - unchanged.
	 */
	private long ask(int itemId, int enchant, long price)
	{
		return AiBazaar.gmCapped(itemId, enchant, price, greed());
	}

	/** Owner report 11.12 (quiz 11.12): an item of a barter price at its value, at most the GM shop's price ("worth to me"). */
	static long barterValue(int itemId, int enchant)
	{
		return AiBazaar.gmWorth(itemId, enchant, value(itemId));
	}

	/**
	 * Owner report 11.12 (quiz 11.12), assumption of the lead: the most a buyer bot pays for a whole bundle (not per unit) whose every line
	 * the GM shop sells - the lines at the GM shop cap of greed 1 ({@value AiBazaar#GM_SHARE_MAX} of the price); a line the GM shop does
	 * not sell - no ceiling ({@link Long#MAX_VALUE}).
	 */
	private static long gmBundleCeiling(AiBazaar.Lot lot, int[] avail)
	{
		long sum = 0;
		for (int i = 0; i < lot.lines.size(); i++)
		{
			final AiBazaar.Line l = lot.lines.get(i);
			final long gm = AiMultisell.gmPrice(l.itemId);
			if (gm < 0)
			{
				return Long.MAX_VALUE;
			}
			sum += AiBazaar.gmCap(gm, 1.0, l.enchant) * Math.max(0, i < avail.length ? avail[i] : l.count);
		}
		return sum;
	}

	/** Owner report 11.12 (quiz 11.12): the debug marks of the stack lines cut by the GM shop cap ("" - none was cut). */
	private static String gmNotes(List<AiBazaar.Line> lines, Map<AiBazaar.Line, Long> before)
	{
		final StringBuilder sb = new StringBuilder();
		for (AiBazaar.Line l : lines)
		{
			final Long raw = before.get(l);
			if ((raw != null) && (l.unitAdena < raw))
			{
				sb.append(' ').append(AiBazaar.name(l.itemId)).append(AiBazaar.gmNote(l.itemId, raw, l.unitAdena));
			}
		}
		return sb.toString();
	}

	private double greed()
	{
		return AiBuffs.greedOf(_bot);
	}

	/** ADR-0074 (second pass 16.12): adena of one deal on the market - {@link #funds}, a small part of them while the bot saves for its weapon. */
	private long budget(Player p)
	{
		return AiGearDeal.marketLimit(_bot.getName(), null, null, funds(p));
	}

	/** ADR-0074: the same for an item - the weapon of a better grade and a piece for an empty slot are not held by the saving. */
	private long budget(Player p, int itemId)
	{
		final AiBrain.Profile prof = AiSocial.profile(p);
		return AiGearDeal.marketLimit(_bot.getName(), AiData.getGear(itemId), prof == null ? null : AiSocial.lastingScores(p, prof, null), funds(p));
	}

	/** Adena the bot may spend on the market: bag + bank minus the buff wallet and the road. */
	private long funds(Player p)
	{
		return Math.max(0, AiBazaar.adenaOf(p) - AiBuffs.walletFor(p.getLevel()) - AiRoutes.travelReserve(p.getLevel(), p.getX(), p.getY(), p.getAdena()));
	}

	/**
	 * Core 15.11g: this outgrown piece of the bag (AiBrain.Use.SELL gear) waits for the market instead of the merchant: its lot is up, or it
	 * has not been listed yet (for {@value #HOLD_MS} ms since first seen, and only while such gear weighs at most 1/{@value #HOLD_LOAD_PART}
	 * of the max load). A piece listed once whose lot is over goes to the merchant.
	 * @param listed the object ids in the bot's SELL lots
	 * @param heldWeight the weight of the gear already kept
	 */
	static boolean holdForMarket(Player p, Item it, Set<Integer> listed, long heldWeight)
	{
		if ((it == null) || it.isEquipped() || !it.isTradeable() || it.isQuestItem() || (AiBazaar.fair(it.getId(), it.getEnchantLevel()) < MIN_GEAR_LOT))
		{
			return false;
		}
		if (listed.contains(it.getObjectId()))
		{
			return true;
		}
		if (TRIED.contains(it.getObjectId()) || ((heldWeight + ((long) it.getTemplate().getWeight() * it.getCount())) > (p.getMaxLoad() / HOLD_LOAD_PART)))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		return (now - HOLD_SINCE.computeIfAbsent(it.getObjectId(), k -> now)) < HOLD_MS;
	}

	// ---------------------------------------------------------------- the tick (AiBot slow block)

	private boolean busy(Player p)
	{
		return p.isDead() || p.isInCombat() || _bot.isUnderAttack() || _bot.getCombat().isFighting() || _bot.getBuffs().isDealing() || p.isTeleporting() || p.isCastingNow();
	}

	/** ADR-0146: a stage of the bot's quest began to wait for the Market - the next look is soon, not in {@value #GAP_MIN} minutes. */
	void lookSoon()
	{
		_next = Math.min(_next, System.currentTimeMillis() + 5_000);
	}

	void tick(Player p)
	{
		final long now = System.currentTimeMillis();
		if (p == null)
		{
			return;
		}
		final boolean busy = busy(p);
		if (!busy && (now >= _nextAd))
		{
			_nextAd = now + AD_GAP_MS + Rnd.get(0, 120_000);
			advertiseSell(p); // User 18.11: once in 15 min, its most expensive lot.
		}
		if (!busy && (now >= _nextWtb))
		{
			_nextWtb = now + AD_GAP_MS + Rnd.get(0, 120_000);
			advertiseBuy(p, _bot.getGoals().getWish()); // User 18.11: once in 15 min, what it needs most.
		}
		if (now < _next)
		{
			return;
		}
		if (busy)
		{
			_next = now + 30_000;
			return;
		}
		_next = now + ((GAP_MS + Rnd.get(0, 180_000)) / AiCraftLab.speed(_bot.getName())); // Core 26.11b: the craft lab's bots look x4 as often.
		_talks.values().removeIf(t -> (now - t.at) > TALK_TTL_MS);
		try
		{
			final AiBrain.Wish wish = _bot.getGoals().getWish();
			if (!buyGear(p) && !buy(p, wish))
			{
				AiDwarfWork.buyToBreak(_bot, p, budget(p)); // ADR-1009: a crystallizer buys what is cheaper than its crystals.
			}
			fill(p, wish);
			list(p, wish);
			order(p, wish);
			AiFarmAsk.marketTick(_bot, p, wish, budget(p), this::orderUnit); // F2 (owner quiz 14.12): an outgrown item - a paid request to a bot of a fitting level.
			propose(p, wish); // Core 16.11d
		}
		catch (Exception e)
		{
			if (dbg())
			{
				dbg("market tick EXCEPTION " + e);
			}
		}
	}

	/**
	 * What the goal needs: the missing items and the goal's item itself (bought whole if offered). Core 06.12c (owner quiz 06.12): and the
	 * plan's intermediates of the Resource Crafter (bought ready when not dearer than their chain - {@link #worth}).
	 */
	private static Map<Integer, Integer> needs(AiBrain.Wish wish)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>(wish.missing());
		if (wish.item() > 0)
		{
			out.putIfAbsent(wish.item(), 1);
		}
		for (Map.Entry<Integer, Integer> e : wish.make().entrySet())
		{
			out.putIfAbsent(e.getKey(), e.getValue());
		}
		return out;
	}

	/**
	 * Core 06.12c (owner quiz 06.12: "a ready intermediate only if it costs no more than its leaves and the Resource Crafter's fee"): the value of
	 * one unit for a purchase - an intermediate of the plan that is not a missing leaf at most its chain (AiCraftChain.unitCost / {@value #MAX_PRICE},
	 * so the price limit is the chain), anything else {@link #value}.
	 */
	private static double worth(AiBrain.Wish wish, int itemId)
	{
		final long v = AiBazaar.gmWorth(itemId, 0, value(itemId)); // Owner report 11.12 (quiz 11.12): worth to me - at most the GM shop's price.
		if (wish.make().containsKey(itemId) && !wish.missing().containsKey(itemId))
		{
			return Math.min((double) v, AiCraftChain.unitCost(itemId) / MAX_PRICE);
		}
		return v;
	}

	/** Core 26.11b: bag + bank adena from which a bot also buys its next grade's stock (S recipes, parts) on the Market. */
	private static final long STOCK_BUY_MIN = 3_000_000L;

	/** Core 26.11b: the goal's needs and, with {@value #STOCK_BUY_MIN} adena or more, the stock of the next grade (AiCraft.stock). */
	private static Map<Integer, Integer> needs(AiBrain.Wish wish, Player p)
	{
		final Map<Integer, Integer> out = needs(wish);
		if (!wish.stock().isEmpty() && (AiBazaar.adenaOf(p) >= STOCK_BUY_MIN) && !AiGearDeal.stockWaits(p.getName())) // ADR-0074: the weapon first.
		{
			for (Map.Entry<Integer, Integer> e : wish.stock().entrySet())
			{
				out.putIfAbsent(e.getKey(), e.getValue());
			}
		}
		return out;
	}

	private static boolean hasRecipe(Player p, int itemId)
	{
		return (p.getInventory().getInventoryItemCount(itemId, -1) > 0) || (p.getWarehouse().getInventoryItemCount(itemId, -1) > 0);
	}

	/** Counts the filters encountered during a single D-recipe check, keeping one example of each. */
	private static final class RecipePurchaseLog
	{
		private final int itemId;
		private final Map<String, Integer> reasons = new LinkedHashMap<>();
		private final Map<String, String> examples = new LinkedHashMap<>();
		private int sellLots;
		private long availableUnits;

		RecipePurchaseLog(int itemId)
		{
			this.itemId = itemId;
		}

		void record(String reason, String example)
		{
			reasons.merge(reason, 1, Integer::sum);
			examples.putIfAbsent(reason, example);
		}

		String summary()
		{
			final String status = reasons.isEmpty() && (sellLots == 0) ? "NO_SELL_LOT" : reasons.toString();
			return " sellLots=" + sellLots + " availableUnits=" + availableUnits + " reasons=" + status + " examples=" + examples;
		}
	}

	/** Before a new farm for this recipe, try the same market trade as on the regular tick. */
	boolean getDRecipeBeforeFarm(AiBrain.Wish wish, int itemId)
	{
		final Player p = _bot.getPlayer();
		if (p == null)
		{
			return false;
		}
		if (hasRecipe(p, itemId))
		{
			return true;
		}
		if (busy(p))
		{
			logRecipePurchase(wish, itemId, false, " reasons=BOT_BUSY");
			return false;
		}
		final String marketBusy = AiBazaar.busy(p);
		if (marketBusy != null)
		{
			logRecipePurchase(wish, itemId, false, " reasons=MARKET_BUSY detail=" + marketBusy);
			return false;
		}
		final RecipePurchaseLog trace = dbg() ? new RecipePurchaseLog(itemId) : null;
		final boolean bought = buy(p, wish, Map.of(itemId, 1), trace);
		if (trace != null)
		{
			logRecipePurchase(wish, itemId, bought, trace.summary());
		}
		return bought;
	}

	private void logRecipePurchase(AiBrain.Wish wish, int itemId, boolean bought, String details)
	{
		AiDebugLog.log(_bot.getName(), "FARM", "D_RECIPE PRE_FARM " + (bought ? "BOUGHT " : "NO DEAL ") + AiBazaar.name(itemId) + " (#" + itemId + ") for " + wish.targets() + details);
	}

	/** Takes SELL lots with what the goal needs. */
	private boolean buy(Player p, AiBrain.Wish wish)
	{
		final Map<Integer, Integer> need = needs(wish, p);
		_bot.getQuest().marketNeeds().forEach((id, n) -> need.merge(id, n, Math::max)); // ADR-0146: what a stage of its quest waits for.
		final int recipe = AiFarm.goalRecipeD(wish);
		if ((recipe > 0) && hasRecipe(p, recipe))
		{
			need.remove(recipe); // A market or farm purchase can be newer than the town trip's wish.
		}
		return buy(p, wish, need, null);
	}

	private boolean buy(Player p, AiBrain.Wish wish, Map<Integer, Integer> need, RecipePurchaseLog trace)
	{
		if (need.isEmpty())
		{
			return false;
		}
		// Core 28.11b (28.11 run: 3 376 deals "Your bag is full" in 4.5 h, the same lots every tick): no room - no deal until a trip
		// unloads the bag (AiBag: spellbooks, old shots to the merchant, the unknown to the warehouse).
		final int freeSlots = AiBag.freeSlots(p);
		if (freeSlots < AiBag.ROOM_BUY)
		{
			if (trace != null)
			{
				trace.record("BAG_FULL", "free=" + freeSlots + " required=" + AiBag.ROOM_BUY);
			}
			final long now = System.currentTimeMillis();
			if (dbg() && ((now - _fullSaid) > 600_000))
			{
				_fullSaid = now;
				dbg("BUY skipped: the bag has " + AiBag.freeSlots(p) + " free slots (" + p.getInventory().getSize() + " stacks) - waits for a trip");
			}
			return false;
		}
		for (AiBazaar.Lot lot : new ArrayList<>(AiBazaar.lotsFor(_bot.getName())))
		{
			final boolean recipeLot = (trace != null) && (lot.kind == AiBazaar.Kind.SELL) && lot.lines.stream().anyMatch(l -> l.itemId == trace.itemId);
			if (recipeLot)
			{
				trace.sellLots++;
			}
			if ((lot.kind != AiBazaar.Kind.SELL) || (lot.ownerId == p.getObjectId()) || !lot.visibleTo(p.getName()))
			{
				if (recipeLot)
				{
					trace.record(lot.ownerId == p.getObjectId() ? "OWN_LOT" : "NOT_VISIBLE", "lot=" + lot.id);
				}
				continue;
			}
			final int[] avail = AiBazaar.available(lot);
			final int[] q = new int[lot.lines.size()];
			long price = 0;
			long useful = 0;
			long recipeAvailable = 0;
			boolean barterOk = true;
			for (int i = 0; i < q.length; i++)
			{
				final AiBazaar.Line l = lot.lines.get(i);
				final int want = need.getOrDefault(l.itemId, 0);
				final boolean recipeLine = recipeLot && (l.itemId == trace.itemId);
				if (recipeLine)
				{
					recipeAvailable += avail[i];
					trace.availableUnits += avail[i];
				}
				if (lot.perUnit)
				{
					q[i] = Math.min(avail[i], want);
					if (q[i] <= 0)
					{
						continue;
					}
					final double ceiling = worth(wish, l.itemId) * MAX_PRICE; // Core 06.12c: an intermediate - at most its chain.
					if (l.unitAdena > ceiling)
					{
						if (recipeLine)
						{
							trace.record("PRICE_LIMIT", "lot=" + lot.id + " available=" + avail[i] + " price=" + l.unitAdena + " cap=" + (long) ceiling);
						}
						q[i] = 0;
						continue;
					}
					final long gmCeiling = AiBazaar.gmCapped(l.itemId, l.enchant, l.unitAdena, 1.0); // Owner report 11.12 (quiz 11.12): under the GM shop's price.
					if (l.unitAdena > gmCeiling)
					{
						if (recipeLine)
						{
							trace.record("GM_PRICE_LIMIT", "lot=" + lot.id + " available=" + avail[i] + " price=" + l.unitAdena + " cap=" + gmCeiling);
						}
						q[i] = 0;
						continue;
					}
					price += l.unitAdena * q[i];
					for (AiBazaar.Want w : l.unitItems)
					{
						barterOk &= canPay(p, wish, w.itemId(), w.count() * q[i], w.minEnchant());
					}
				}
				else
				{
					q[i] = avail[i];
				}
				useful += Math.round(Math.min(q[i], want) * worth(wish, l.itemId));
			}
			if (recipeLot && (recipeAvailable <= 0))
			{
				trace.record("UNAVAILABLE", "lot=" + lot.id + " available=0");
			}
			if (!lot.perUnit)
			{
				if ((avail.length == 0) || (avail[0] <= 0))
				{
					continue;
				}
				price = lot.adena;
				for (AiBazaar.Want w : lot.items)
				{
					barterOk &= canPay(p, wish, w.itemId(), w.count(), w.minEnchant());
					price += barterValue(w.itemId(), w.minEnchant()) * w.count();
				}
				final double ceiling = useful * MAX_PRICE;
				if ((useful <= 0) || (price > ceiling))
				{
					if (recipeLot && (useful > 0))
					{
						trace.record("BUNDLE_PRICE_LIMIT", "lot=" + lot.id + " available=" + recipeAvailable + " value=" + price + " cap=" + (long) ceiling);
					}
					continue;
				}
				final long gmCeiling = gmBundleCeiling(lot, avail);
				if (price > gmCeiling)
				{
					if (recipeLot)
					{
						trace.record("GM_BUNDLE_PRICE_LIMIT", "lot=" + lot.id + " available=" + recipeAvailable + " value=" + price + " cap=" + gmCeiling);
					}
					continue;
				}
				price = lot.adena;
			}
			if ((useful <= 0) || !barterOk)
			{
				if (recipeLot && (useful > 0))
				{
					trace.record("BARTER_REQUIRED", "lot=" + lot.id + " available=" + recipeAvailable + " adena=" + price);
				}
				continue;
			}
			final long limit = lot.lines.size() == 1 ? budget(p, lot.lines.get(0).itemId) : budget(p); // ADR-0074: the saving for the weapon.
			if (price > limit)
			{
				if (recipeLot)
				{
					trace.record("BUDGET_LIMIT", "lot=" + lot.id + " available=" + recipeAvailable + " price=" + price + " budget=" + limit);
				}
				continue;
			}
			final int[] ids = new int[q.length]; // ADR-0085: the items by the line before the deal - a line sold out leaves the lot.
			for (int i = 0; (i < q.length) && (i < lot.lines.size()); i++)
			{
				ids[i] = lot.lines.get(i).itemId;
			}
			final AiBazaar.Result r = AiBazaar.take(p, lot.id, q);
			if (dbg())
			{
				dbg("BUY lot #" + lot.id + " of " + lot.owner + " (" + AiBazaar.describe(lot) + "): " + r.text());
			}
			if (r.ok())
			{
				if (recipeLot)
				{
					trace.record("TRANSACTION_OK", "lot=" + lot.id + " available=" + recipeAvailable + " price=" + price + " budget=" + limit);
				}
				for (int i = 0; i < q.length; i++)
				{
					AiEconomy.made(AiEconomy.Way.MARKET, ids[i], q[i], p.getName()); // ADR-0085: the ECONOMY line counts the gear.
				}
				_bought++;
				_bot.event("market", "купил" + _bot.getPersona().g("", "а") + " на рынке у " + lot.owner + ": " + r.text().replace("Done: ", ""));
				return true; // One deal a tick - the wish is computed again next time.
			}
			if (recipeLot)
			{
				trace.record("TRANSACTION_REFUSED", "lot=" + lot.id + " available=" + recipeAvailable + " price=" + price + " budget=" + limit + " reply=" + r.text());
			}
		}
		return false;
	}

	/**
	 * Core 15.11g: gear on sale the bot would wear now (better than its worn piece of the slot) or grows into (its next grade, within 3
	 * levels) - for adena only, at most the GM shop's price (No grade - C: half the shop price; B+: the shop price) + 12% a level of enchant,
	 * one piece a tick. Other bots' outgrown gear goes round this way.
	 * @return a piece was bought
	 */
	private boolean buyGear(Player p)
	{
		final AiBrain.Profile prof = AiSocial.profile(p);
		if (prof == null)
		{
			return false;
		}
		final long[] worn = AiSocial.lastingScores(p, prof, null);
		final int grade = AiBrain.gradeForLevel(p.getLevel());
		final boolean nearNext = AiCraft.nearNext(p.getLevel()); // ADR-0084: D / C 10 levels before the grade opens, B and up 3.
		final long budget = budget(p);
		final List<Integer> spares = AiEnchantSpare.sparesToGet(p); // A3 (owner quiz 14.12 evening): the enchant spare - after every upgrade (gain 1).
		// A3 (review 14.12): the spare is bought only on the money left after the saving for the profession - as the trip plan (gearFund).
		final long spareBudget = Math.max(0, budget - (p.isSubClassActive() ? 0 : AiBrain.professionFund(p.getPlayerClass().level(), p.getLevel(), AiSocial.weaponGrade(p), AiCraftGrade.setGrade(prof, worn)))); // ADR-0074
		final long funds = funds(p);
		AiBazaar.Lot best = null;
		int bestLine = -1;
		long bestGain = 0;
		for (AiBazaar.Lot lot : AiBazaar.lotsFor(_bot.getName()))
		{
			if ((lot.kind != AiBazaar.Kind.SELL) || (lot.ownerId == p.getObjectId()) || !lot.visibleTo(p.getName()) || !lot.items.isEmpty() || (!lot.perUnit && (lot.lines.size() != 1)))
			{
				continue;
			}
			for (int i = 0; i < lot.lines.size(); i++)
			{
				final AiBazaar.Line l = lot.lines.get(i);
				final AiData.Gear g = AiData.getGear(l.itemId);
				if ((g == null) || !l.unitItems.isEmpty() || g.sealed() || (AiBazaar.countFree(p, l.itemId) > 0))
				{
					continue;
				}
				final long price = lot.perUnit ? l.unitAdena : lot.adena;
				// Core 16.11c: B+ - at most the market's middle price (was the reference price - 20 times under the x25 market for A).
				// Owner report 11.12 (quiz 11.12): and under the live GM shop price (the cap at greed 1; the KB gmPrice may differ from it).
				final long limit = AiBazaar.gmCapped(l.itemId, l.enchant, g.grade() <= 2 ? Math.round(g.gmPrice() * (1 + (ENCHANT_STEP * l.enchant))) : AiBazaar.fair(l.itemId, l.enchant), 1.0);
				if ((price <= 0) || (price > limit) || (price > AiGearDeal.marketLimit(_bot.getName(), g, worn, funds)))
				{
					continue;
				}
				final long upgrade = gearGain(p, prof, worn, grade, nearNext, g);
				final boolean spare = (upgrade <= 0) && spares.contains(l.itemId);
				if (spare && (price > spareBudget))
				{
					continue;
				}
				final long gain = spare ? 1 : upgrade;
				if ((gain > bestGain) && (AiBazaar.available(lot)[i] > 0))
				{
					best = lot;
					bestLine = i;
					bestGain = gain;
				}
			}
		}
		if (best == null)
		{
			return false;
		}
		final int[] q = new int[best.lines.size()];
		q[bestLine] = 1;
		final int bought = bestLine < best.lines.size() ? best.lines.get(bestLine).itemId : 0; // ADR-0085: before the deal - a line sold out leaves the lot.
		final AiBazaar.Result r = AiBazaar.take(p, best.id, q);
		if (dbg())
		{
			dbg("BUY GEAR lot #" + best.id + " of " + best.owner + " (" + AiBazaar.describe(best) + "): " + r.text());
		}
		if (r.ok())
		{
			_bought++;
			AiEconomy.made(AiEconomy.Way.MARKET, bought, 1, p.getName()); // ADR-0085: the ECONOMY line.
			_bot.event("market", "купил" + _bot.getPersona().g("", "а") + " на рынке у " + best.owner + ": " + r.text().replace("Done: ", ""));
		}
		return r.ok();
	}

	/**
	 * Core 16.11d (from buyGear): how much better this piece is than the worn one of its slot; 1 - the bot grows into it (its next grade
	 * within 3 levels; ADR-0084: D / C within 10, one piece a place of the slot); 0 - no use (ADR-0084: a piece below C for a slot with D or
	 * better from Lv 45).
	 */
	static long gearGain(Player p, AiBrain.Profile prof, long[] worn, int grade, boolean nearNext, AiData.Gear g)
	{
		if ((prof == null) || (worn == null) || (g == null))
		{
			return 0;
		}
		final long sc = AiBrain.score(g, prof, p.getLevel());
		final int slot = AiBrain.worstSlot(g.slot(), worn);
		if ((slot >= 0) && AiCraft.dStopped(p.getLevel(), g.grade(), worn[slot]))
		{
			return 0; // ADR-0084 (owner 19.12: "nobody walks in D after 45"): a slot with D or better takes no other piece below C.
		}
		if (AiFirstSet.slots(prof).contains(g.slot()) && AiFirstSet.waits(prof, AiFirstSet.due(prof, p.getLevel(), worn, id -> AiSocial.warehouseCounts(p).containsKey(id)), g))
		{
			return 0; // ADR-0112: the Devotion set of a mage comes before any other body piece.
		}
		long gain = (sc > 0) && (slot >= 0) && (sc > worn[slot]) && AiBrain.slotOpen(prof, g) ? sc - worn[slot] : 0; // Core 08.12: not a loose piece for a slot of the worn set.
		// ADR-0084: once a place of the slot - the window is 10 levels for D / C now, a bot would buy every such piece on sale.
		if ((gain <= 0) && nearNext && (g.grade() == (grade + 1)) && (AiBrain.score(g, prof, 99) > 0) && AiBrain.slotOpen(prof, g) && !AiCraft.aheadHeld(prof, AiSocial.bagCounts(p), AiSocial.warehouseCounts(p), g))
		{
			gain = 1; // Grows into it: bought before the level, worn at it.
		}
		return gain;
	}

	/**
	 * The bot can pay this barter item without touching its goal. Core 06.12c (owner quiz 06.12: "keep the raw materials for your own plan"):
	 * nor what its plan takes by count (AiBrain.Wish.plan - counted on the bag + the warehouse, like countFree). ADR-0076 (owner quiz 16.12): nor
	 * the crystals of its next piece of the Luxury Shop (AiMarket.luxuryKept).
	 */
	private static boolean canPay(Player p, AiBrain.Wish wish, int itemId, int count, int minEnchant)
	{
		final int luxury = (itemId == AiPet.CRYSTAL_D) || (itemId == AiPet.CRYSTAL_C) ? AiMarket.luxuryKept(p).getOrDefault(itemId, 0) : 0;
		return (itemId == AiBazaar.ADENA) || (!wish.items().contains(itemId) && ((AiBazaar.countFree(p, itemId, minEnchant) - wish.plan().getOrDefault(itemId, 0) - luxury) >= count));
	}

	/** Fills others' BUY orders with its surplus. */
	private void fill(Player p, AiBrain.Wish wish)
	{
		final Map<Integer, Integer> surplus = AiMarket.surplusOf(_bot);
		final Set<Integer> petKeep = AiPet.stock(p).keySet();
		for (AiBazaar.Lot lot : new ArrayList<>(AiBazaar.lotsFor(_bot.getName())))
		{
			if ((lot.kind != AiBazaar.Kind.BUY) || (lot.ownerId == p.getObjectId()) || !lot.visibleTo(p.getName()) || AiFarmAsk.pinnedAway(lot.id, p.getName())) // F2: a request lot pinned to its executor.
			{
				continue;
			}
			final int[] avail = AiBazaar.available(lot);
			final int[] q = new int[lot.lines.size()];
			boolean any = false;
			boolean all = true;
			long got = 0;
			long worth = 0;
			for (int i = 0; i < q.length; i++)
			{
				final AiBazaar.Line l = lot.lines.get(i);
				final int have = petKeep.contains(l.itemId) || wish.items().contains(l.itemId) ? 0 : surplus.getOrDefault(l.itemId, 0);
				q[i] = Math.min(Math.min(avail[i], l.count), have);
				all &= q[i] >= l.count;
				any |= q[i] > 0;
				if (lot.perUnit && (q[i] > 0) && (l.unitAdena < (value(l.itemId) * MIN_SELL)))
				{
					q[i] = 0;
				}
				got += lot.perUnit ? l.unitAdena * q[i] : 0;
				worth += value(l.itemId) * q[i];
			}
			if (!any || (!lot.perUnit && (!all || (lot.adena < (worth * MIN_SELL)))) || (lot.perUnit && (got <= 0)))
			{
				continue;
			}
			final AiBazaar.Result r = AiBazaar.take(p, lot.id, q);
			if (dbg())
			{
				dbg("FILL order #" + lot.id + " of " + lot.owner + " (" + AiBazaar.describe(lot) + "): " + r.text());
			}
			if (r.ok())
			{
				_sold++;
				AiFarmAsk.onFilled(lot.id, p.getName(), q); // F2: a delivery to a request lot.
				_bot.event("market", "продал" + _bot.getPersona().g("", "а") + " по заявке " + lot.owner + ": " + r.text().replace("Done: ", ""));
				return;
			}
		}
	}

	/**
	 * Lists the surplus: stacks per unit, gear one lot each. Core 16.11b: no limit of lots (user) - still none. ADR-0058 (owner quiz 13.12):
	 * one lot an item - the old duplicate lots are merged first ({@link AiBazaar#mergeStacks}); an item already in a lot of the bot gets its
	 * new pieces in that lot ({@link AiBazaar#topUp}, the lot keeps its price); only the items in no lot go into one new lot (up to 8 lines).
	 */
	private void list(Player p, AiBrain.Wish wish)
	{
		final int merged = AiBazaar.mergeStacks(p); // ADR-0058 (owner quiz 13.12)
		if ((merged > 0) && dbg())
		{
			dbg("LIST merged " + merged + " lots");
		}
		final List<AiBazaar.Lot> mine = AiBazaar.lotsOf(p.getObjectId());
		int room = Integer.MAX_VALUE;
		final Map<Integer, Long> listed = new HashMap<>();
		final Set<Integer> listedObjects = new java.util.HashSet<>();
		final Map<Integer, AiBazaar.Lot> home = homeLots(mine); // ADR-0058: item id -> its lot of the bot.
		for (AiBazaar.Lot l : mine)
		{
			for (AiBazaar.Line x : l.lines)
			{
				if (x.objectId > 0)
				{
					listedObjects.add(x.objectId);
				}
				else if (l.kind == AiBazaar.Kind.SELL)
				{
					listed.merge(x.itemId, (long) x.count, Long::sum);
				}
			}
		}
		final double mult = 1.1 + (0.3 * greed());
		final Set<Integer> petKeep = AiPet.stock(p).keySet();
		// Stacks.
		final List<AiBazaar.Line> stacks = new ArrayList<>();
		final Map<AiBazaar.Line, Long> uncapped = new java.util.IdentityHashMap<>(); // Owner report 11.12: the prices before the GM shop cap (debug).
		final Set<Integer> placed = new HashSet<>(); // ADR-0058: one item once a tick - never two lines of it.
		for (Map.Entry<Integer, Integer> e : AiMarket.surplusOf(_bot).entrySet())
		{
			final int id = e.getKey();
			final ItemTemplate t = ItemData.getInstance().getTemplate(id);
			if ((t == null) || !t.isStackable() || petKeep.contains(id) || (value(id) <= 0) || AiClanWork.holds(_bot.getName(), id) || AiDwarfWork.holds(_bot.getName(), id)) // ADR-1008 / 1009: farmed for the clan, for its own craft.
			{
				continue;
			}
			final long free = Math.min(e.getValue(), AiBazaar.countFree(p, id)) - listed.getOrDefault(id, 0L);
			if (free <= 0)
			{
				continue;
			}
			final long raw = AiBazaar.marketRange(id) != null ? premium(id, 0, greed()) : Math.max(1, Math.round(value(id) * mult)); // Core 16.11c
			placeStack(p, id, free, AiCrystalWork.asking(id, raw), home, placed, stacks, uncapped); // ADR-1010: A / S gems - dearer.
		}
		// Core 16.11d: enchant scrolls - the bots never read them (user: "sell what they do not need"); one at a time, not stackable.
		for (Map.Entry<Integer, Integer> e : scrolls(p).entrySet())
		{
			final int id = e.getKey();
			final long free = Math.min(e.getValue(), AiBazaar.countFree(p, id)) - listed.getOrDefault(id, 0L);
			if ((free <= 0) || (value(id) <= 0))
			{
				continue;
			}
			placeStack(p, id, free, premium(id, 0, greed()), home, placed, stacks, uncapped);
		}
		// Core 28.11b (user quiz 28.11: "the extra life stones - to the Market; clan eggs, Lunargent, Moonstone Shards when not needed - to
		// the Market"): the goods the KB does not price, at the item's reference price x (1.1 + 0.3 x greed).
		for (Map.Entry<Integer, Integer> e : AiBag.marketGoods(p, AiSocial.profile(p)).entrySet())
		{
			final int id = e.getKey();
			final long free = Math.min(e.getValue(), AiBazaar.countFree(p, id)) - listed.getOrDefault(id, 0L);
			if ((free <= 0) || (value(id) <= 0))
			{
				continue;
			}
			placeStack(p, id, free, premium(id, 0, greed()), home, placed, stacks, uncapped);
		}
		// ADR-0058 (owner quiz 13.12): the spare manor seeds - not in the KB (value() is 0), the price is AiManor's; the same one-lot rule.
		for (Map.Entry<Integer, Integer> e : AiManor.marketSeeds(p).entrySet())
		{
			final int id = e.getKey();
			final long free = Math.min(e.getValue(), AiBazaar.countFree(p, id)) - listed.getOrDefault(id, 0L);
			final long seedPrice = AiManor.seedAsk(id);
			if ((free <= 0) || (seedPrice <= 0))
			{
				continue;
			}
			placeStack(p, id, free, seedPrice, home, placed, stacks, uncapped);
		}
		if (!stacks.isEmpty() && (room > 0))
		{
			final AiBazaar.Result r = AiBazaar.post(p, AiBazaar.Kind.SELL, true, stacks, 0, List.of(), null);
			if (dbg())
			{
				dbg("LIST stacks: " + r.text() + gmNotes(stacks, uncapped));
			}
			if (r.ok())
			{
				room--;
			}
		}
		// Gear (sealed / top, not worn, not needed) - bag and bank. Core 15.11g: and the outgrown gear (No grade - C at half the shop price,
		// B+ at about the shop price, +12% a level of enchant) - of the bag (kept for the market by AiSocial.sortBag) and of the bank.
		final List<Item> gear = new ArrayList<>();
		final Set<Integer> outgrown = new java.util.HashSet<>();
		final AiBrain.Profile profile = AiSocial.profile(p);
		gear.addAll(AiSocial.tradeGear(p, profile, wish.items())); // Core 16.11b: not the spare / the gear it grows into.
		for (Item it : AiSocial.marketGear(p, profile, wish.items()))
		{
			if (!it.isStackable() && outgrown.add(it.getObjectId()))
			{
				gear.add(it);
			}
		}
		final Set<Integer> spares = AiEnchantSpare.spareObjects(p); // A3 (owner quiz 14.12 evening): the enchant spare of a worn piece is not listed.
		final Set<Integer> firstSet = AiSocial.firstSetKept(p, profile); // ADR-0112: nor a part of a mage's first set waiting in the warehouse.
		for (Item it : p.getWarehouse().getItems())
		{
			if (it.isStackable() || !it.isTradeable() || it.isQuestItem() || spares.contains(it.getObjectId()))
			{
				continue;
			}
			if (firstSet.contains(it.getObjectId()))
			{
				continue;
			}
			final AiBrain.Use use = AiBrain.use(it.getId(), false, wish.items());
			if (use == AiBrain.Use.TRADE)
			{
				gear.add(it);
			}
			else if ((use == AiBrain.Use.SELL) && (AiData.getGear(it.getId()) != null) && (AiBazaar.fair(it.getId(), it.getEnchantLevel()) >= MIN_GEAR_LOT) && outgrown.add(it.getObjectId()))
			{
				gear.add(it);
			}
		}
		final List<Integer> missing = new ArrayList<>(AiMarket.wanted(wish).keySet());
		for (Item it : gear)
		{
			// Outgrown gear (No grade, D, C / B armor outside the top sets) - its fair price, then the merchant. Core 16.11b (user: "not at
			// the usual price"): the kept gear (AiBrain.keptGear - A / S, C+ weapons, jewelry, top-set pieces, sealed) - the reference price
			// x (1.1 + 0.3 x greed) x (1 + 0.12 x enchant); unsold - the warehouse, listed again.
			final boolean old = outgrown.contains(it.getObjectId());
			if ((room <= 0) || listedObjects.contains(it.getObjectId()) || (!old && (value(it.getId()) <= 0)))
			{
				continue;
			}
			final long rawPrice = old ? AiBazaar.fair(it.getId(), it.getEnchantLevel()) : premium(it.getId(), it.getEnchantLevel(), greed());
			final long price = ask(it.getId(), it.getEnchantLevel(), rawPrice); // Owner report 11.12 (quiz 11.12): under the GM shop's price.
			if (clanFirst(p, it, price))
			{
				continue; // Core 26.11b: a clanmate takes it with a discount (or has 15 min to take it) - not the open market.
			}
			long adena = price;
			final List<AiBazaar.Want> barter = new ArrayList<>();
			if (!missing.isEmpty() && (Rnd.get(3) == 0))
			{
				final int w = missing.get(Rnd.get(missing.size()));
				final long wValue = barterValue(w, 0); // Owner report 11.12 (quiz 11.12): the wanted item at most at the GM shop's price.
				if ((wValue > 0) && (wValue <= (price / 2)))
				{
					barter.add(new AiBazaar.Want(w, 1, 0));
					adena = price - wValue;
				}
			}
			final AiBazaar.Line l = new AiBazaar.Line(it.getId(), 1, it.getEnchantLevel(), it.getObjectId(), it.isAugmented() ? it.getAugmentation().getAugmentationId() : 0);
			final AiBazaar.Result r;
			if (old && barter.isEmpty())
			{
				// Outgrown gear: per piece for adena - one click for the buyer.
				l.unitAdena = adena;
				r = AiBazaar.post(p, AiBazaar.Kind.SELL, true, List.of(l), 0, List.of(), null);
			}
			else
			{
				r = AiBazaar.post(p, AiBazaar.Kind.SELL, false, List.of(l), adena, barter, null);
			}
			if (dbg())
			{
				dbg("LIST " + it.getName() + (old ? " (outgrown)" : "") + ": " + r.text() + AiBazaar.gmNote(it.getId(), rawPrice, price));
			}
			if (r.ok())
			{
				room--;
				if (old && (it.getItemLocation() != org.l2jmobius.gameserver.entity.item.enums.ItemLocation.WAREHOUSE))
				{
					TRIED.add(it.getObjectId()); // Its lot over - the merchant.
				}
			}
		}
	}

	/**
	 * ADR-0058 (owner quiz 13.12): the lot of the bot that holds each stack item - a per-unit public lot first, then the earliest (created,
	 * then id). An item only in a private or bundle lot maps to it too: it is listed already, no second lot.
	 */
	private static Map<Integer, AiBazaar.Lot> homeLots(List<AiBazaar.Lot> mine)
	{
		final Map<Integer, AiBazaar.Lot> out = new HashMap<>();
		for (AiBazaar.Lot l : mine)
		{
			if (l.kind != AiBazaar.Kind.SELL)
			{
				continue;
			}
			for (AiBazaar.Line x : l.lines)
			{
				if (x.objectId == 0)
				{
					out.merge(x.itemId, l, AiBazaarBot::betterHome);
				}
			}
		}
		return out;
	}

	/** ADR-0058: a lot that takes more pieces (per unit, public) wins; then the earlier one. */
	private static AiBazaar.Lot betterHome(AiBazaar.Lot a, AiBazaar.Lot b)
	{
		final boolean openA = a.perUnit && (a.reservedFor == null);
		final boolean openB = b.perUnit && (b.reservedFor == null);
		if (openA != openB)
		{
			return openA ? a : b;
		}
		return (a.created < b.created) || ((a.created == b.created) && (a.id < b.id)) ? a : b;
	}

	/**
	 * ADR-0058 (owner quiz 13.12): one stack item of the surplus - in a lot of the bot already: its {@code free} pieces go into that lot
	 * ({@link AiBazaar#topUp}, the lot's price stays); in no lot: a line of the new lot at {@code ask(raw)} while it has room (the rest - the
	 * next market tick). An item is placed once a tick.
	 */
	private void placeStack(Player p, int id, long free, long raw, Map<Integer, AiBazaar.Lot> home, Set<Integer> placed, List<AiBazaar.Line> stacks, Map<AiBazaar.Line, Long> uncapped)
	{
		if (!placed.add(id))
		{
			return;
		}
		final AiBazaar.Lot lot = home.get(id);
		if (lot != null)
		{
			if (!lot.perUnit || (lot.reservedFor != null))
			{
				if (dbg())
				{
					dbg("LIST keep " + AiBazaar.name(id) + ": in private / bundle lot #" + lot.id + " - no second lot");
				}
				return;
			}
			final int add = (int) Math.min(Integer.MAX_VALUE, free);
			final AiBazaar.Result r = AiBazaar.topUp(p, lot.id, id, add);
			if (dbg())
			{
				dbg("LIST top-up #" + lot.id + " " + AiBazaar.name(id) + " +" + add + ": " + r.text());
			}
			return;
		}
		if (stacks.size() >= AiBazaar.MAX_LINES)
		{
			return;
		}
		final AiBazaar.Line l = new AiBazaar.Line(id, (int) Math.min(Integer.MAX_VALUE, free), 0, 0, 0);
		l.unitAdena = ask(id, 0, raw);
		uncapped.put(l, raw);
		stacks.add(l);
	}

	/** Core 26.11b: gear asked in the clan (item object id -> time); one piece is offered to the clan once in {@value #CLAN_ASK_HOURS} h. */
	private static final Map<Integer, Long> CLAN_ASKED = new ConcurrentHashMap<>();
	private static final int CLAN_ASK_HOURS = 6;
	/** Core 26.11b: when this bot last asked its clan "who needs it" (one question at a time). */
	private long _clanSaid;
	/** Core 28.11b: when the bot last logged "no room for a deal" (once in 10 min). */
	private long _fullSaid;

	/**
	 * Core 26.11b (user 26.11: "after crafting the grade above - ask the clan if someone needs it; if so, sell it to the clanmate with a
	 * discount first; if not - the market"): B+ gear the bot no longer wears. The clanmate online for whom it is the biggest upgrade gets a
	 * lot reserved for him (15 min) at the price minus 15-40 % (honor up, greed down); a bot clanmate with the adena takes it at once, a live
	 * player hears it in the clan chat. Nobody fits - the clan hears the offer, the market gets the piece.
	 * @return {@code true} when the piece went to (or waits for) a clanmate
	 */
	private boolean clanFirst(Player p, Item it, long price)
	{
		final AiData.Gear g = AiData.getGear(it.getId());
		if ((g == null) || (g.grade() < AiCraft.GRADE_B) || g.sealed() || (g.temp() > 0) || (p.getClan() == null) || it.isEquipped())
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final Long asked = CLAN_ASKED.get(it.getObjectId());
		if ((asked != null) && ((now - asked) < ((CLAN_ASK_HOURS * 3_600_000L) / AiCraftLab.speed(_bot.getName()))))
		{
			return false;
		}
		CLAN_ASKED.put(it.getObjectId(), now);
		Player best = null;
		long gain = 0;
		for (org.l2jmobius.gameserver.entity.clan.ClanMember m : p.getClan().getMembers())
		{
			final Player c = m.getPlayer();
			if ((c == null) || (c == p) || !c.isOnline() || AiCompanion.serving(c.getName()))
			{
				continue; // Companion (09.12, owner quiz): on service she buys no gear from clanmates - she asks her master.
			}
			final AiBrain.Profile cp = AiSocial.profile(c);
			final long sc = AiBrain.score(g, cp, c.getLevel());
			final long[] worn = AiSocial.lastingScores(c, cp, null);
			final int si = AiBrain.worstSlot(g.slot(), worn);
			if ((sc <= 0) || (si < 0) || (sc <= worn[si]) || !AiBrain.slotOpen(cp, g))
			{
				continue;
			}
			if ((sc - worn[si]) > gain)
			{
				gain = sc - worn[si];
				best = c;
			}
		}
		final AiPersona.Traits t = _bot.getPersona().traits();
		final double discount = Math.max(0.15, Math.min(0.40, (0.30 + (0.10 * t.honor())) - (0.20 * t.greed())));
		final long clanPrice = Math.max(1, Math.round(price * (1 - discount)));
		final int pct = (int) Math.round(discount * 100);
		if (best == null)
		{
			if ((now - _clanSaid) > 120_000L)
			{
				_clanSaid = now; // One question in the clan chat at a time - the other pieces of this look go to the market quietly.
				AiClanCore.say(p, ChatType.CLAN, "Есть " + it.getName() + (it.getEnchantLevel() > 0 ? " +" + it.getEnchantLevel() : "") + " — кому надо? Своим за " + AiBazaar.fmt(clanPrice) + " (-" + pct + "%), иначе на рынок.", false);
			}
			dbg("CLAN offer " + it.getName() + ": nobody online in the clan would wear it - the market");
			return false;
		}
		final AiBazaar.Line l = new AiBazaar.Line(it.getId(), 1, it.getEnchantLevel(), it.getObjectId(), it.isAugmented() ? it.getAugmentation().getAugmentationId() : 0);
		final AiBazaar.Result r = AiBazaar.post(p, AiBazaar.Kind.SELL, false, List.of(l), clanPrice, List.of(), best.getName());
		if (!r.ok())
		{
			dbg("CLAN offer " + it.getName() + " to " + best.getName() + ": " + r.text());
			return false;
		}
		final boolean bot = AiBotManager.getInstance().isBot(best);
		String deal = "";
		if (bot && (AiBazaar.adenaOf(best) >= clanPrice))
		{
			final AiBazaar.Result took = AiBazaar.take(best, r.lotId(), null);
			deal = took.ok() ? "DONE" : took.text();
			if (took.ok())
			{
				AiEconomy.made(AiEconomy.Way.MARKET, it.getId(), 1, best.getName()); // ADR-0085: the ECONOMY line.
			}
		}
		if (bot)
		{
			AiClanCore.say(p, ChatType.CLAN, it.getName() + " — " + best.getName() + ", тебе как раз. Своим за " + AiBazaar.fmt(clanPrice) + " (-" + pct + "%).", false);
		}
		else
		{
			AiClanCore.say(p, ChatType.CLAN, best.getName() + ", тебе подойдёт " + it.getName() + ": своим за " + AiBazaar.fmt(clanPrice) + " (-" + pct + "%). Лот #" + r.lotId() + " в Alt+B → Market, 15 минут твой.", false);
		}
		_bot.event("market", "предложил" + _bot.getPersona().g("", "а") + " соклановцу " + best.getName() + " " + it.getName() + " со скидкой " + pct + "%" + ("DONE".equals(deal) ? " — забрал" : ""));
		dbg("CLAN offer " + it.getName() + " to " + best.getName() + " for " + clanPrice + " (-" + pct + "%): lot #" + r.lotId() + (deal.isEmpty() ? "" : ", take: " + deal));
		AiCraftLab.onClanSale(_bot.getName(), best.getName(), it.getName(), clanPrice, "DONE".equals(deal));
		return true;
	}

	/**
	 * The unit price of this bot's WTB order line: value x (1.2 - 0.3 greed). Owner report 11.12 (quiz 11.12): a buyer bot offers under the GM
	 * shop's price (the cap at greed 1). F2: the same rule prices a request lot (AiFarmAsk).
	 */
	private long orderUnit(int itemId)
	{
		final long raw = Math.max(1, Math.round(value(itemId) * (1.2 - (0.3 * greed()))));
		return AiBazaar.gmCapped(itemId, 0, raw, 1.0);
	}

	/** WTB orders for missing items no merchant sells (at most {@value #MAX_ORDERS}). */
	private void order(Player p, AiBrain.Wish wish)
	{
		final List<AiBazaar.Lot> mine = AiBazaar.lotsOf(p.getObjectId());
		final Set<Integer> ordered = new java.util.HashSet<>();
		int orders = 0;
		for (AiBazaar.Lot l : mine)
		{
			if (l.kind == AiBazaar.Kind.BUY)
			{
				orders++;
				l.lines.forEach(x -> ordered.add(x.itemId));
			}
		}
		final double mult = 1.2 - (0.3 * greed());
		long budget = budget(p);
		final List<AiBazaar.Line> lines = new ArrayList<>();
		final Map<AiBazaar.Line, Long> uncapped = new java.util.IdentityHashMap<>(); // Owner report 11.12: the prices before the GM shop cap (debug).
		final Map<Integer, Integer> wanted = new LinkedHashMap<>(_bot.getQuest().marketNeeds()); // ADR-0146: the quest's item first.
		AiMarket.wanted(wish).forEach(wanted::putIfAbsent);
		for (Map.Entry<Integer, Integer> e : wanted.entrySet())
		{
			if ((orders >= MAX_ORDERS) || ordered.contains(e.getKey()) || (value(e.getKey()) <= 0))
			{
				continue;
			}
			final AiBazaar.Line l = new AiBazaar.Line(e.getKey(), e.getValue(), 0, 0, 0);
			final long raw = Math.max(1, Math.round(value(e.getKey()) * mult));
			l.unitAdena = orderUnit(e.getKey());
			uncapped.put(l, raw);
			if ((l.unitAdena * l.count) > budget)
			{
				continue;
			}
			budget -= l.unitAdena * l.count;
			lines.add(l);
			if (lines.size() >= 4)
			{
				break;
			}
		}
		if (!lines.isEmpty() && (orders < MAX_ORDERS))
		{
			final AiBazaar.Result r = AiBazaar.post(p, AiBazaar.Kind.BUY, true, lines, 0, List.of(), null);
			if (dbg())
			{
				dbg("ORDER " + lines.size() + " item(s): " + r.text() + gmNotes(lines, uncapped));
			}
			if (r.ok())
			{
				orders++;
				budget -= lines.stream().mapToLong(x -> x.unitAdena * x.count).sum();
			}
		}
		// Core 15.11g (user 15.11: "no bot posts what it wants to buy - does nobody need a weapon or armor?"): the weapon of the next grade
		// (No grade - C) a few levels before it, a tenth under the GM shop's price; the goal's item of a crafter (B+) under the shop price.
		if (orders >= MAX_ORDERS)
		{
			return;
		}
		int want = 0;
		long price = 0;
		final AiBrain.Profile prof = AiSocial.profile(p);
		final int grade = AiBrain.gradeForLevel(p.getLevel());
		final int next = Math.max(AiBrain.gradeForLevel(p.getLevel() + 3), AiCraft.planGrade(p.getLevel())); // ADR-0084: D / C 10 levels ahead.
		final AiData.GearPlan plan = (prof == null) || prof.role().isEmpty() || (next <= grade) || (next > 2) ? null : prof.plan(next);
		if ((plan != null) && !plan.weapons().isEmpty())
		{
			final AiData.Gear g = AiData.getGear(plan.weapons().get(0));
			if ((g != null) && (AiBazaar.countFree(p, g.id()) == 0) && !AiCraft.aheadHeld(prof, AiSocial.bagCounts(p), AiSocial.warehouseCounts(p), g)) // ADR-0084: one weapon ahead.
			{
				want = g.id();
				price = Math.round(g.gmPrice() * 0.9);
			}
		}
		else if ((wish.item() > 0) && (AiData.getGear(wish.item()) != null) && (AiBazaar.countFree(p, wish.item()) == 0))
		{
			want = wish.item();
			price = Math.round(value(want) * (0.95 - (0.1 * greed())));
		}
		// Owner report 11.12 (quiz 11.12): under the live GM shop price (the KB gmPrice above may differ from what the GM shop has now).
		final long rawPrice = price;
		price = want > 0 ? AiBazaar.gmCapped(want, 0, price, 1.0) : price;
		if ((want <= 0) || (price <= 0) || ordered.contains(want) || (price > ((budget + budget(p, want)) - budget(p)))) // ADR-0074: the weapon is not held by the saving for it.
		{
			return;
		}
		final AiBazaar.Line l = new AiBazaar.Line(want, 1, 0, 0, 0);
		l.unitAdena = price;
		final AiBazaar.Result r = AiBazaar.post(p, AiBazaar.Kind.BUY, true, List.of(l), 0, List.of(), null);
		if (dbg())
		{
			dbg("ORDER gear " + AiBazaar.name(want) + " for " + AiBazaar.fmt(price) + AiBazaar.gmNote(want, rawPrice, price) + ": " + r.text());
		}
	}

	// ---------------------------------------------------------------- the chat

	/** The worth of a price: adena plus the bartered items at their reference value. */
	private static long worth(long adena, List<AiBazaar.Want> items)
	{
		long w = adena;
		for (AiBazaar.Want x : items)
		{
			w += barterValue(x.itemId(), x.minEnchant()) * Math.max(1, x.count()); // Owner report 11.12 (quiz 11.12): at most the GM shop's price.
		}
		return w;
	}

	/**
	 * User 18.11: one WTS line - only its most expensive SELL offer (a whole bundle, or one line of a per-unit lot), «WTT» if it is a barter;
	 * at most once in {@value #AD_GAP_MIN} min per bot.
	 */
	private void advertiseSell(Player p)
	{
		if (AiCraftLab.labSide(_bot.getName()))
		{
			return; // Core 28.11 (user): the lab's Market is its own - no ads to the main trade chat.
		}
		String best = null;
		boolean barter = false;
		long top = 0;
		for (AiBazaar.Lot lot : AiBazaar.lotsOf(p.getObjectId()))
		{
			if ((lot.reservedFor != null) || !AiBazaar.offered(lot) || (lot.kind == AiBazaar.Kind.BUY))
			{
				continue;
			}
			if (lot.perUnit)
			{
				for (AiBazaar.Line l : lot.lines)
				{
					final long w = worth(l.unitAdena, l.unitItems) * Math.max(1, l.count);
					if (w > top)
					{
						top = w;
						barter = !l.unitItems.isEmpty();
						best = AiBazaar.lineWords(l, lot.kind) + " po " + AiBazaar.priceWords(l.unitAdena, l.unitItems).replace(" a", "");
					}
				}
				continue;
			}
			final long w = worth(lot.adena, lot.items);
			if (w > top)
			{
				top = w;
				barter = !lot.items.isEmpty();
				final List<String> goods = new ArrayList<>();
				lot.lines.forEach(l -> goods.add(AiBazaar.lineWords(l, lot.kind)));
				best = String.join(" + ", goods) + " za " + AiBazaar.priceWords(lot.adena, lot.items).replace(" a", "");
			}
		}
		if ((best == null) || !AiBuffs.realPlayerOnline() || !AiBuffs.tradeChatSlot())
		{
			return;
		}
		AiSocial.say(p, ChatType.TRADE, cut((barter ? "WTT: " : "WTS: ") + best));
		_bot.event("market", "написал" + _bot.getPersona().g("", "а") + " в торговый чат свой самый дорогой лот на рынке");
	}

	/**
	 * User 18.11: one WTB line - only the most needed of its BUY lines: the goal's item, then what the goal lacks most (by value), else the
	 * dearest order; at most once in {@value #AD_GAP_MIN} min per bot.
	 */
	private void advertiseBuy(Player p, AiBrain.Wish wish)
	{
		if (AiCraftLab.labSide(_bot.getName()))
		{
			return; // Core 28.11 (user): the lab's Market is its own - no ads to the main trade chat.
		}
		final Map<Integer, Integer> need = needs(wish);
		AiBazaar.Line best = null;
		AiBazaar.Lot bestLot = null;
		double top = -1;
		for (AiBazaar.Lot lot : AiBazaar.lotsOf(p.getObjectId()))
		{
			if ((lot.reservedFor != null) || !AiBazaar.offered(lot) || (lot.kind != AiBazaar.Kind.BUY))
			{
				continue;
			}
			for (AiBazaar.Line l : lot.lines)
			{
				final long v = Math.max(1, value(l.itemId)) * Math.max(1, l.count);
				final double score = (l.itemId == wish.item() ? 1e15 : 0) + (need.containsKey(l.itemId) ? 1e12 + (Math.max(1, value(l.itemId)) * need.get(l.itemId)) : v);
				if (score > top)
				{
					top = score;
					best = l;
					bestLot = lot;
				}
			}
		}
		if ((best == null) || !AiBuffs.realPlayerOnline() || !AiBuffs.tradeChatSlot())
		{
			return;
		}
		AiSocial.say(p, ChatType.TRADE, cut("WTB: " + AiBazaar.lineWords(best, bestLot.kind) + (bestLot.perUnit ? " po " + AiBazaar.fmt(best.unitAdena) : "")));
		_bot.event("market", "написал" + _bot.getPersona().g("", "а") + " в торговый чат, что ему нужнее всего купить");
	}

	/** One message of at most {@value #CHAT_MAX} characters with «- na rynke (Alt+B)» at the end. */
	private static String cut(String text)
	{
		final String tail = " - na rynke (Alt+B)";
		return (text.length() + tail.length()) > CHAT_MAX ? text.substring(0, CHAT_MAX - tail.length() - 3) + "..." + tail : text + tail;
	}

	// ---------------------------------------------------------------- bargaining with a player (whispers / by name)

	/**
	 * A player's line about one of the bot's lots: «#12 skidka?», «za 15k otdash Zubei's Gaiter Material?», then a number, «ok», or the
	 * answer 1 / 2 (private lot / trade).
	 * @return {@code true} if answered here (no model)
	 */
	boolean playerLine(Player player, String text)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || (player == null) || (text == null))
		{
			return false;
		}
		final String key = player.getName().toLowerCase(Locale.ROOT);
		final String low = text.toLowerCase(Locale.ROOT).trim();
		final Talk open = _talks.get(key);
		if ((open != null) && open.asked && (open.agreed > 0))
		{
			// Flag U: without it "\b" after a Russian word is never found (JDK 19+) - "лот" and "трейд" in Cyrillic went unheard (ADR-0058).
			final boolean lot = low.matches("(?U)^(1|лот|lot|личный лот|lichnyi lot|rynok|рынок)\\b.*");
			final boolean trade = low.matches("(?U)^(2|трейд|treyd|trade|trejd|встреча|vstrecha)\\b.*");
			if (lot || trade)
			{
				_talks.remove(key);
				deliver(me, player, open, trade);
				return true;
			}
		}
		final AiBazaar.Lot lot = lotIn(me, low, open);
		if (lot == null)
		{
			return false;
		}
		final long ask = askOf(lot);
		if (ask <= 0)
		{
			AiSocial.whisper(me, player, "лот #" + lot.id + " поштучный - бери на рынке сколько нужно (Alt+B), цены там");
			return true;
		}
		Talk t = ((open != null) && (open.lotId == lot.id)) ? open : null;
		if (t == null)
		{
			t = new Talk(lot.id, ask);
			_talks.put(key, t);
		}
		t.at = System.currentTimeMillis();
		final int offer = AiBuffs.money(low);
		final boolean yes = AiBuffs.agrees(text);
		final int affinity = _bot.getPersona().affinity(player.getName());
		final long floor = Math.round(ask * floorPart(affinity, greed()));
		if (yes && (offer <= 0))
		{
			agree(me, player, t, t.last);
			return true;
		}
		if (offer <= 0)
		{
			AiSocial.whisper(me, player, "лот #" + lot.id + ": " + AiBazaar.describe(lot).replaceFirst("^SELL: ", "") + " - " + AiBazaar.fmt(t.last) + " адены. сколько дашь?");
			return true;
		}
		t.rounds++;
		if (offer >= floor)
		{
			agree(me, player, t, Math.min(offer, t.last));
			return true;
		}
		final long counter = t.rounds >= 2 ? floor : Math.max(floor, (t.last + offer) / 2);
		t.last = counter;
		AiSocial.whisper(me, player, t.rounds >= 2 ? "последняя цена " + AiBazaar.fmt(counter) + ", дешевле не отдам" : "за " + AiBazaar.fmt(offer) + " нет. давай " + AiBazaar.fmt(counter));
		return true;
	}

	/** Pure (harness): the least part of the lot's price the bot takes - a friend 75 %, else 80-90 %: the greedier, the more (ADR-0123: it was the other way round). */
	static double floorPart(int affinity, double greed)
	{
		return affinity >= 30 ? 0.75 : 0.8 + (0.1 * greed);
	}

	/** The bundle price of a SELL lot in adena (barter counted at value), 0 for a per-unit lot. */
	private static long askOf(AiBazaar.Lot lot)
	{
		if ((lot.kind != AiBazaar.Kind.SELL) || lot.perUnit)
		{
			return 0;
		}
		long a = lot.adena;
		for (AiBazaar.Want w : lot.items)
		{
			a += barterValue(w.itemId(), w.minEnchant()) * w.count(); // Owner report 11.12 (quiz 11.12): at most the GM shop's price.
		}
		return a;
	}

	private void agree(Player me, Player player, Talk t, long price)
	{
		t.agreed = price;
		t.asked = true;
		AiSocial.whisper(me, player, "договорились: " + AiBazaar.fmt(price) + " адены. как заберёшь: 1) личный лот на рынке (Alt+B, 15 мин) или 2) трейд при встрече? напиши 1 или 2");
	}

	/** The lot named in the line (#id, «лот 12») or by an item name of the bot's lots; or the lot of the open talk. */
	private static AiBazaar.Lot lotIn(Player me, String low, Talk open)
	{
		final Matcher m = LOT_REF.matcher(low);
		if (m.find())
		{
			final AiBazaar.Lot l = AiBazaar.get(Integer.parseInt(m.group(1)));
			return (l != null) && (l.ownerId == me.getObjectId()) ? l : null;
		}
		AiBazaar.Lot best = null;
		for (AiBazaar.Lot l : AiBazaar.lotsOf(me.getObjectId()))
		{
			if ((l.kind != AiBazaar.Kind.SELL) || (l.reservedFor != null))
			{
				continue;
			}
			for (AiBazaar.Line x : l.lines)
			{
				final String n = AiBazaar.name(x.itemId).toLowerCase(Locale.ROOT);
				if ((n.length() >= 4) && (low.contains(n) || ((n.length() > 8) && low.contains(n.substring(0, 8)))))
				{
					best = l;
				}
			}
		}
		if (best != null)
		{
			return best;
		}
		return open == null ? null : AiBazaar.get(open.lotId);
	}

	/** The agreed sale: a private lot (1) or a trade when they meet (2; one stack in the bag, else the private lot). */
	private void deliver(Player me, Player player, Talk t, boolean trade)
	{
		final AiBazaar.Lot lot = AiBazaar.get(t.lotId);
		if ((lot == null) || !AiBazaar.offered(lot))
		{
			AiSocial.whisper(me, player, "увы, лота #" + t.lotId + " уже нет");
			return;
		}
		if (trade && (lot.lines.size() == 1))
		{
			final AiBazaar.Line l = lot.lines.get(0);
			final Item it = l.objectId > 0 ? me.getInventory().getItemByObjectId(l.objectId) : me.getInventory().getItemByItemId(l.itemId);
			if ((it != null) && !it.isEquipped() && (it.getCount() >= l.count))
			{
				AiBazaar.remove(me, lot.id);
				_trades.put(player.getName().toLowerCase(Locale.ROOT), new int[]
				{
					l.itemId,
					l.count,
					(int) Math.min(Integer.MAX_VALUE, t.agreed)
				});
				AiSocial.whisper(me, player, (me.calculateDistance3D(player) <= 1500 ? "я рядом" : "я тут: " + AiBuffs.meetPlace(me, _bot)) + " - подходи и кидай трейд, положу " + AiBazaar.lineWords(l, lot.kind));
				return;
			}
			AiSocial.whisper(me, player, "товар у меня на складе - пока выставлю тебе личный лот, так быстрее");
		}
		final List<AiBazaar.Line> lines = new ArrayList<>();
		for (AiBazaar.Line l : lot.lines)
		{
			lines.add(new AiBazaar.Line(l.itemId, l.count, l.enchant, l.objectId, l.augment));
		}
		AiBazaar.remove(me, lot.id);
		final AiBazaar.Result r = AiBazaar.post(me, AiBazaar.Kind.SELL, false, lines, t.agreed, List.of(), player.getName());
		AiSocial.whisper(me, player, r.ok() ? "готово: лот #" + r.lotId() + " только для тебя, 15 мин - Alt+B, Market" : "не вышло выставить: " + r.text());
		if (dbg())
		{
			dbg("bargain with " + player.getName() + " on lot #" + t.lotId + " -> " + AiBazaar.fmt(t.agreed) + ", " + (trade ? "trade" : "private lot") + ": " + r.text());
		}
	}

	/**
	 * Hook H4: the player opened a trade with the bot after a bargain «2) trade»: the bot puts the goods in, he the adena.
	 * @return {@code true} if the trade is this sale
	 */
	boolean onTradeRequest(Player player)
	{
		final Player me = _bot.getPlayer();
		final int[] s = player == null ? null : _trades.remove(player.getName().toLowerCase(Locale.ROOT));
		if ((me == null) || (s == null))
		{
			return false;
		}
		AiSocial.whisper(me, player, "кладу " + AiBazaar.name(s[0]) + (s[1] > 1 ? " x" + s[1] : "") + " - положи " + AiBazaar.fmt(s[2]) + " адены и жми ок");
		AiSocial.sellTrade(me, player, s[0], s[1], s[2], got ->
		{
			if (got >= s[2])
			{
				_sold++;
				_bot.event("market", "продал" + _bot.getPersona().g("", "а") + " " + player.getName() + " " + AiBazaar.name(s[0]) + " трейдом за " + got);
				AiSocial.whisper(me, player, "спасибо, носи на здоровье");
			}
			if (dbg())
			{
				dbg("trade with " + player.getName() + ": " + AiBazaar.name(s[0]) + " x" + s[1] + " for " + s[2] + " -> got " + got);
			}
		});
		return true;
	}

	/** A lot of the bot was taken (AiBazaar.take). */
	void onSold(String taker, int lotId)
	{
		_sold++;
		_bot.event("market", taker + " купил мой лот #" + lotId + " на рынке");
	}

	// ---------------------------------------------------------------- Core 16.11d: swaps (barter offers)

	/** Core 16.11d: open offers of a bot at most. */
	private static final int MAX_OPEN_OFFERS = 3;
	/** Core 16.11d: a lot whose owner declined is not offered on again for this long. */
	private static final long DECLINED_MS = 6 * 3_600_000L;
	/** Core 16.11d: an offer is at most this part of the lot's price (adena + the price items at value). */
	static final double OFFER_CAP = 1.12;
	/** Core 16.11d: items are at least this part of a swap (all adena - a purchase: buy / buyGear / a bargain). */
	static final double MIN_BARTER_PART = 0.25;
	/** Core 16.11d: the owner counts what its goal needs (or gear better than worn) this much more, plain materials it does not need less. */
	static final double NEEDED_WEIGHT = 1.15;
	static final double LIQUID_WEIGHT = 0.95;
	static final double PLAIN_WEIGHT = 0.8;

	/** Lot id -> until when the bot does not offer on it again (declined). */
	private final Map<Integer, Long> _offerPause = new ConcurrentHashMap<>();
	private int _swapped;
	private int _offersMade;

	/** Core 16.11d: one thing the bot can give in a swap: {@code unit} - the value of one piece; {@code prio} 1 - gear, parts, recipes, enchant scrolls; 2 - materials. */
	record Stock(int itemId, int enchant, int count, long unit, int prio)
	{
	}

	/** Core 16.11d: what the bot gives in a swap - items (their value at the market's middle price) and adena. */
	record SwapPlan(List<AiBazaar.Want> items, long adena, long itemsValue)
	{
		long total()
		{
			return itemsValue + adena;
		}
	}

	/** Core 16.11d: an enchant scroll (normal, blessed, crystal) - the bots never read them. */
	static boolean isEnchantScroll(ItemTemplate t)
	{
		if (!(t instanceof EtcItem e))
		{
			return false;
		}
		return switch (e.getItemType())
		{
			case SCRL_ENCHANT_WP, SCRL_ENCHANT_AM, BLESS_SCRL_ENCHANT_WP, BLESS_SCRL_ENCHANT_AM -> true;
			default -> false;
		};
	}

	/** Core 16.11d: the enchant scrolls of the bag and the warehouse (item id -> count). */
	static Map<Integer, Integer> scrolls(Player p)
	{
		final Map<Integer, Integer> out = new HashMap<>();
		for (ItemContainer c : new ItemContainer[]
		{
			p.getInventory(),
			p.getWarehouse()
		})
		{
			for (Item it : c.getItems())
			{
				// Core 28.11b (user quiz 28.11: "enchant to +6 when a scroll comes"): the bag's scrolls a worn piece takes are read, not sold.
				if (!it.isEquipped() && it.isTradeable() && isEnchantScroll(it.getTemplate()) && ((c != p.getInventory()) || !AiEnchant.usableScroll(p, it)))
				{
					out.merge(it.getId(), (int) Math.min(Integer.MAX_VALUE, it.getCount()), Integer::sum);
				}
			}
		}
		return out;
	}

	/** Core 16.11d: what the bot can give in a swap - its surplus (not its goal's items, not the pet's, not the {@code exclude} ids). */
	private List<Stock> stock(Player p, AiBrain.Wish wish, Set<Integer> exclude)
	{
		final List<Stock> out = new ArrayList<>();
		final Set<Integer> keep = wish.items();
		final Set<Integer> petKeep = AiPet.stock(p).keySet();
		for (Map.Entry<Integer, Integer> e : AiMarket.surplusOf(_bot).entrySet())
		{
			final int id = e.getKey();
			final long v = ask(id, 0, value(id)); // Owner report 11.12 (quiz 11.12): what the bot gives in a swap - under the GM shop's price.
			final long free = Math.min(e.getValue(), AiBazaar.countFree(p, id));
			if (exclude.contains(id) || petKeep.contains(id) || keep.contains(id) || (v <= 0) || (free <= 0))
			{
				continue;
			}
			final AiData.Good g = AiData.getGood(id);
			out.add(new Stock(id, 0, (int) Math.min(Integer.MAX_VALUE, free), v, (g != null) && ("part".equals(g.cls()) || "recipe".equals(g.cls())) ? 1 : 2));
		}
		for (Map.Entry<Integer, Integer> e : scrolls(p).entrySet())
		{
			final long v = ask(e.getKey(), 0, value(e.getKey())); // Owner report 11.12 (quiz 11.12): under the GM shop's price.
			if (!exclude.contains(e.getKey()) && (v > 0))
			{
				out.add(new Stock(e.getKey(), 0, e.getValue(), v, 1));
			}
		}
		final AiBrain.Profile prof = AiSocial.profile(p);
		final List<Item> gear = new ArrayList<>(AiSocial.tradeGear(p, prof, keep));
		gear.addAll(AiSocial.marketGear(p, prof, keep));
		final Set<Integer> firstSet = AiSocial.firstSetKept(p, prof); // ADR-0112: a part of a mage's first set is not given in a swap.
		for (Item it : p.getWarehouse().getItems())
		{
			if (it.isStackable() || !it.isTradeable() || it.isQuestItem() || (AiData.getGear(it.getId()) == null) || firstSet.contains(it.getObjectId()))
			{
				continue;
			}
			final AiBrain.Use use = AiBrain.use(it.getId(), false, keep);
			if ((use == AiBrain.Use.TRADE) || (use == AiBrain.Use.SELL))
			{
				gear.add(it);
			}
		}
		final Set<Integer> seen = new HashSet<>();
		for (Item it : gear)
		{
			if (it.isStackable() || it.isEquipped() || exclude.contains(it.getId()) || !seen.add(it.getObjectId()))
			{
				continue;
			}
			final long v = ask(it.getId(), it.getEnchantLevel(), AiBazaar.fair(it.getId(), it.getEnchantLevel())); // Owner report 11.12 (quiz 11.12).
			if (v > 0)
			{
				out.add(new Stock(it.getId(), it.getEnchantLevel(), 1, v, 1));
			}
		}
		return out;
	}

	/**
	 * Core 16.11d: a swap worth about {@code target} (at most {@code cap}): first what the owner wants (most valuable first), then gear /
	 * parts / recipes / enchant scrolls, then materials - up to the target; the gap in adena (at most {@code budget}). {@code null} - the
	 * bot has too little, or it would be all adena (a purchase, not a swap).
	 */
	static SwapPlan compose(long target, long cap, Map<Integer, Integer> ownerWants, List<Stock> stock, long budget)
	{
		if ((target <= 0) || (cap < target))
		{
			return null;
		}
		final Map<String, int[]> pick = new LinkedHashMap<>();
		long sum = 0;
		final List<Stock> wanted = new ArrayList<>();
		final List<Stock> rest = new ArrayList<>();
		for (Stock s : stock)
		{
			if (s.unit() > 0)
			{
				(ownerWants.containsKey(s.itemId()) ? wanted : rest).add(s);
			}
		}
		wanted.sort(Comparator.comparingLong(Stock::unit).reversed());
		final Map<Integer, Integer> left = new HashMap<>(ownerWants);
		for (Stock s : wanted)
		{
			final String key = s.itemId() + ":" + s.enchant();
			final int n = (int) Math.min(Math.min(s.count(), left.getOrDefault(s.itemId(), 0)), (cap - sum) / s.unit());
			if ((n <= 0) || (!pick.containsKey(key) && (pick.size() >= AiBazaar.MAX_WANTS)))
			{
				continue;
			}
			pick.computeIfAbsent(key, k -> new int[]
			{
				s.itemId(),
				s.enchant(),
				0
			})[2] += n;
			sum += n * s.unit();
			left.merge(s.itemId(), -n, Integer::sum);
		}
		rest.sort(Comparator.comparingInt(Stock::prio).thenComparing(Comparator.comparingLong(Stock::unit).reversed()));
		for (Stock s : rest)
		{
			if (sum >= target)
			{
				break;
			}
			final String key = s.itemId() + ":" + s.enchant();
			final long room = target - sum;
			final int n = (int) Math.min(s.count(), Math.min((cap - sum) / s.unit(), (room + s.unit() - 1) / s.unit()));
			if ((n <= 0) || (!pick.containsKey(key) && (pick.size() >= AiBazaar.MAX_WANTS)))
			{
				continue;
			}
			pick.computeIfAbsent(key, k -> new int[]
			{
				s.itemId(),
				s.enchant(),
				0
			})[2] += n;
			sum += n * s.unit();
		}
		final long adena = sum < target ? Math.min(target - sum, Math.max(0, budget)) : 0;
		final long total = sum + adena;
		if (pick.isEmpty() || (total < (target * 0.95)) || (total > cap) || (sum < (MIN_BARTER_PART * total)))
		{
			return null;
		}
		final List<AiBazaar.Want> items = new ArrayList<>();
		for (int[] x : pick.values())
		{
			items.add(new AiBazaar.Want(x[0], x[2], x[1]));
		}
		return new SwapPlan(items, adena, sum);
	}

	/** Core 16.11d: the value of an item of an offer at the market's middle price, its enchant counted (+12 % a level). */
	static long worth(AiBazaar.Want w)
	{
		final long unit = AiData.getGear(w.itemId()) != null ? AiBazaar.fair(w.itemId(), w.minEnchant()) : value(w.itemId());
		return AiBazaar.gmWorth(w.itemId(), w.minEnchant(), unit) * w.count(); // Owner report 11.12 (quiz 11.12): worth to me - at most the GM shop's price.
	}

	/** Core 16.11d: what the bot's goal needs (item -> count) - for an owner bot's wishes in a swap. */
	private static Map<Integer, Integer> needsOf(String botName)
	{
		final AiBot b = AiBotManager.getInstance().getBot(botName);
		return b == null ? Map.of() : needs(b.getGoals().getWish());
	}

	/**
	 * Core 16.11d: an offer for a lot with what the bot needs that a plain purchase does not take (no adena, or the price in items it
	 * lacks): its goal's items, gear better than worn. One offer a tick, at most {@value #MAX_OPEN_OFFERS} open.
	 * @return an offer was made
	 */
	private boolean propose(Player p, AiBrain.Wish wish)
	{
		final List<AiBazaar.Offer> open = AiBazaar.offersBy(p.getObjectId());
		if (open.size() >= MAX_OPEN_OFFERS)
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		_offerPause.values().removeIf(t -> t < now);
		final Set<Integer> offeredOn = new HashSet<>();
		open.forEach(o -> offeredOn.add(o.lotId));
		final Map<Integer, Integer> need = needs(wish);
		final AiBrain.Profile prof = AiSocial.profile(p);
		final long[] worn = prof == null ? null : AiSocial.lastingScores(p, prof, null);
		final int grade = AiBrain.gradeForLevel(p.getLevel());
		final boolean nearNext = AiCraft.nearNext(p.getLevel()); // ADR-0084: D / C 10 levels before the grade opens, B and up 3.
		final long budget = budget(p);
		record Cand(AiBazaar.Lot lot, int[] q, long useful, long ask)
		{
		}
		final List<Cand> cands = new ArrayList<>();
		for (AiBazaar.Lot lot : AiBazaar.lotsFor(_bot.getName()))
		{
			if ((lot.kind != AiBazaar.Kind.SELL) || (lot.ownerId == p.getObjectId()) || (lot.reservedFor != null) || !lot.visibleTo(p.getName()) || offeredOn.contains(lot.id) || _offerPause.containsKey(lot.id))
			{
				continue;
			}
			final int[] avail = AiBazaar.available(lot);
			final int[] q = new int[lot.lines.size()];
			long useful = 0;
			long goods = 0;
			boolean plainPrice = lot.items.isEmpty();
			for (int i = 0; i < q.length; i++)
			{
				final AiBazaar.Line l = lot.lines.get(i);
				plainPrice &= l.unitItems.isEmpty();
				int wantN = need.getOrDefault(l.itemId, 0);
				if (wantN <= 0)
				{
					final AiData.Gear g = AiData.getGear(l.itemId);
					if ((g != null) && !g.sealed() && (AiBazaar.countFree(p, l.itemId) == 0) && (gearGain(p, prof, worn, grade, nearNext, g) > 0))
					{
						wantN = 1;
					}
				}
				q[i] = lot.perUnit ? Math.min(avail[i], wantN) : avail[i];
				final long unit = worth(new AiBazaar.Want(l.itemId, 1, l.enchant));
				goods += unit * q[i];
				useful += unit * Math.min(q[i], wantN);
			}
			if ((useful <= 0) || (java.util.Arrays.stream(q).sum() <= 0))
			{
				continue;
			}
			final long ask = AiBazaar.askFor(lot, q, AiBazaarBot::worth);
			if ((ask <= 0) || (ask > (goods * MAX_PRICE)) || (useful < (ask / 2)))
			{
				continue; // Overpriced, or mostly what it does not need.
			}
			if (plainPrice && (ask <= budget) && (ask <= goods))
			{
				continue; // A purchase at the value it can pay - buy / buyGear take it.
			}
			cands.add(new Cand(lot, q, useful, ask));
		}
		if (cands.isEmpty())
		{
			return false;
		}
		cands.sort(Comparator.comparingLong(Cand::useful).reversed());
		for (int c = 0; c < Math.min(3, cands.size()); c++)
		{
			final Cand cand = cands.get(c);
			final AiBazaar.Lot lot = cand.lot();
			final double r = Math.max(0.82, Math.min(1.06, 0.86 + (0.14 * (1 - greed())) + ((Rnd.nextDouble() - 0.5) * 0.08)));
			// Owner report 11.12 (quiz 11.12): a buyer bot offers under the GM shop's price for goods the GM shop sells (the cap at greed 1).
			final long gmCeiling = gmBundleCeiling(lot, cand.q());
			final long target = Math.min(Math.round(cand.ask() * r), gmCeiling);
			final long cap = Math.min(Math.round(cand.ask() * OFFER_CAP), gmCeiling);
			final Map<Integer, Integer> ownerWants = lot.bot ? needsOf(lot.owner) : AiBazaar.wantsOf(lot.ownerId);
			final Set<Integer> exclude = new HashSet<>();
			lot.lines.forEach(l -> exclude.add(l.itemId));
			final SwapPlan plan = compose(target, cap, ownerWants, stock(p, wish, exclude), budget);
			if (plan == null)
			{
				continue;
			}
			final List<String> matched = new ArrayList<>();
			for (AiBazaar.Want w : plan.items())
			{
				if (ownerWants.containsKey(w.itemId()))
				{
					matched.add(AiBazaar.name(w.itemId()));
				}
			}
			final AiBazaar.Result res = AiBazaar.offer(p, lot.id, cand.q(), plan.items(), plan.adena(), matched.isEmpty() ? "" : "has what you want: " + String.join(", ", matched));
			if (dbg())
			{
				dbg("OFFER lot #" + lot.id + " of " + lot.owner + " (" + AiBazaar.describe(lot) + ", ask " + AiBazaar.fmt(cand.ask()) + "): " + AiBazaar.goodsWordsPublic(plan.items(), plan.adena()) + " = " + AiBazaar.fmt(plan.total()) + " (" + Math.round((100.0 * plan.total()) / cand.ask()) + "%)" + (gmCeiling < Math.round(cand.ask() * r) ? " (GM cap " + AiBazaar.fmt(gmCeiling) + ")" : "") + " -> " + res.text());
			}
			if (!res.ok())
			{
				_offerPause.put(lot.id, now + 3_600_000L);
				continue;
			}
			_offersMade++;
			_bot.event("market", "предложил" + _bot.getPersona().g("", "а") + " " + lot.owner + " обмен за лот #" + lot.id + ": " + AiBazaar.goodsWordsPublic(plan.items(), plan.adena()));
			final Player owner = lot.bot ? null : AiBazaar.onlineOwner(lot);
			if (owner != null)
			{
				final String text = "за твой лот #" + lot.id + " (" + AiBazaar.lineWords(lot.lines.get(0), lot.kind) + (lot.lines.size() > 1 ? " и ещё" : "") + ") предлагаю обмен: " + AiBazaar.goodsWordsPublic(plan.items(), plan.adena()) + (matched.isEmpty() ? "" : ". у тебя на рынке спрос на " + String.join(", ", matched) + " - как раз есть") + ". глянь Alt+B, Market, My lots";
				ThreadPool.schedule(() -> AiSocial.whisper(p, owner, text), Rnd.get(2000, 6000));
			}
			return true;
		}
		return false;
	}

	/** Core 16.11d: an offer on the bot's lot (AiBazaar.offer) - judged a little later, like a player reads it. */
	void onOffer(int offerId)
	{
		ThreadPool.schedule(() -> judge(offerId, 0), Rnd.get(15_000, 90_000));
	}

	/** Core 16.11d: what an offer is worth to this bot - the items at value, its needs x{@value #NEEDED_WEIGHT}, plain materials x{@value #PLAIN_WEIGHT}. */
	static long perceived(Player me, Map<Integer, Integer> need, AiBazaar.Offer o)
	{
		final AiBrain.Profile prof = me == null ? null : AiSocial.profile(me);
		final long[] worn = prof == null ? null : AiSocial.lastingScores(me, prof, null);
		final int grade = me == null ? 0 : AiBrain.gradeForLevel(me.getLevel());
		final boolean nearNext = (me != null) && AiCraft.nearNext(me.getLevel()); // ADR-0084.
		double v = o.adena;
		for (AiBazaar.Want w : o.items)
		{
			final long unit = worth(new AiBazaar.Want(w.itemId(), 1, w.minEnchant()));
			final int needed = Math.min(w.count(), need.getOrDefault(w.itemId(), 0));
			final AiData.Gear g = AiData.getGear(w.itemId());
			final boolean upgrade = (g != null) && (me != null) && (gearGain(me, prof, worn, grade, nearNext, g) > 0);
			final ItemTemplate t = ItemData.getInstance().getTemplate(w.itemId());
			final boolean liquid = (g != null) || (AiBazaar.marketRange(w.itemId()) != null) || isEnchantScroll(t);
			final double rest = upgrade ? NEEDED_WEIGHT : liquid ? LIQUID_WEIGHT : PLAIN_WEIGHT;
			v += (unit * needed * NEEDED_WEIGHT) + (unit * (w.count() - needed) * rest);
		}
		return Math.round(v);
	}

	/** Core 16.11d: accept or decline an offer on the bot's lot. */
	private void judge(int offerId, int tries)
	{
		final Player me = _bot.getPlayer();
		final AiBazaar.Offer o = AiBazaar.getOffer(offerId);
		final AiBazaar.Lot lot = o == null ? null : AiBazaar.get(o.lotId);
		if ((me == null) || (o == null) || (lot == null) || (lot.ownerId != me.getObjectId()))
		{
			return;
		}
		if (me.isDead() || (AiBazaar.busy(me) != null) || _bot.getBuffs().isDealing())
		{
			if (tries < 5)
			{
				ThreadPool.schedule(() -> judge(offerId, tries + 1), 60_000);
			}
			return;
		}
		final AiBrain.Wish wish = _bot.getGoals().getWish();
		for (AiBazaar.Line l : lot.lines)
		{
			if (wish.items().contains(l.itemId))
			{
				AiBazaar.declineOffer(me, offerId, "I need it myself now");
				return;
			}
		}
		final long ask = AiBazaar.askFor(lot, o.qty, AiBazaarBot::worth);
		final long got = perceived(me, needs(wish), o);
		final int affinity = _bot.getPersona().affinity(o.from);
		final double bar = (0.86 + (0.12 * greed()) + ((Rnd.nextDouble() - 0.5) * 0.06)) - (affinity >= 30 ? 0.05 : 0);
		final boolean yes = got >= (ask * bar);
		if (dbg())
		{
			dbg("OFFER #" + offerId + " of " + o.from + " for lot #" + lot.id + ": " + AiBazaar.offerWords(o) + " - worth to me " + AiBazaar.fmt(got) + " vs ask " + AiBazaar.fmt(ask) + " (bar " + Math.round(bar * 100) + "%) -> " + (yes ? "ACCEPT" : "decline"));
		}
		if (!yes)
		{
			AiBazaar.declineOffer(me, offerId, "too little for me");
			final Player from = World.getPlayer(o.fromId);
			if (!o.bot && (from != null))
			{
				AiSocial.whisper(me, from, "за лот #" + lot.id + " маловато, извини. добавь что-нибудь - посмотрю ещё");
			}
			return;
		}
		final AiBazaar.Result r = AiBazaar.acceptOffer(me, offerId);
		if (dbg())
		{
			dbg("OFFER #" + offerId + " accept: " + r.text());
		}
	}

	/** Core 16.11d: the owner answered the bot's offer. */
	void onOfferAnswer(AiBazaar.Offer o, boolean accepted, String owner)
	{
		if (accepted)
		{
			_swapped++;
			_bot.event("market", "обменял" + _bot.getPersona().g("ся", "ась") + " с " + owner + " по лоту #" + o.lotId + ": отдал" + _bot.getPersona().g("", "а") + " " + AiBazaar.offerWords(o));
		}
		else
		{
			_offerPause.put(o.lotId, System.currentTimeMillis() + DECLINED_MS);
		}
		if (dbg())
		{
			dbg("OFFER #" + o.id + " for lot #" + o.lotId + " of " + owner + ": " + (accepted ? "ACCEPTED" : "declined / failed"));
		}
	}

	/** Core 16.11d: an offer on the bot's lot went through. */
	void onSwapped(AiBazaar.Offer o, boolean owner)
	{
		_swapped++;
		_bot.event("market", "обменял" + _bot.getPersona().g("ся", "ась") + " с " + o.from + ": за лот #" + o.lotId + " получил" + _bot.getPersona().g("", "а") + " " + AiBazaar.offerWords(o));
	}

	/** For the GM panel. */
	String panelLine()
	{
		final Player me = _bot.getPlayer();
		return "рынок: лотов " + (me == null ? 0 : AiBazaar.lotsOf(me.getObjectId()).size()) + ", куплено " + _bought + ", продано " + _sold + ", обменов " + _swapped + ", предложений " + _offersMade + (me == null ? "" : " (открыто " + AiBazaar.offersBy(me.getObjectId()).size() + ")") + (_talks.isEmpty() ? "" : ", торг: " + String.join(", ", _talks.keySet()));
	}
}
