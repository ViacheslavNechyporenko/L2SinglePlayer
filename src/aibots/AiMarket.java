/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 14.11 (user 14.11: "they can also buy and sell resources among themselves - like the buffs or by a separate mechanic, think
 * what is better and do it"). The 08.11 run: no bot ever sat in a private store in Giran ("minutes since market never") - two bots
 * almost never are in Giran at the same 12 minutes, so the store market of 29.10 never met a buyer.
 * No core calls: inventories through Player getters, the meeting AiMeet, the trade window AiSocial.tradeGoods.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;

/**
 * Resources between bots - like the buffs: the buyer asks, the seller comes (ARCHITECTURE 18r).
 * <ol>
 * <li><b>Surplus</b>: what a bot holds (bag + warehouse) of materials, parts, recipes and crystals that its own craft goal does not
 * use - the spoil of 50 bots is the stock of the market.</li>
 * <li><b>The buyer</b> (AiTrip step BOT_MARKET, in a town): the missing items of its goal that no merchant sells -> the bot with the
 * most of them that is free (hunting, not in a party, a deal, a meeting, a trip) and can come to this town within
 * {@value #MAX_ETA_S} s.</li>
 * <li><b>The price</b>: the reference value of the goods, the seller asks more and the buyer offers less by their greed; they meet
 * in the middle in two whispers (at most 1.6x the value, the buyer's limit of the store market).</li>
 * <li><b>The hand-over</b>: AiMeet with goods - the seller flies / walks to the town's gatekeeper, takes the goods out of the
 * warehouse there, comes to the buyer who waits in town; a real trade window: goods against adena.</li>
 * </ol>
 */
final class AiMarket
{
	/** The seller must reach the meeting town within this (journey estimate: walking, teleports, SoE). */
	static final int MAX_ETA_S = 480;
	/** Goods types in one deal at most. */
	private static final int MAX_TYPES = 6;
	/** The buyer's limit: x the reference value (AiBrain.maxBuyPrice). */
	private static final double MAX_PRICE = 1.6;
	/** Surplus of every bot is counted again after this. */
	private static final long SURPLUS_MS = 60_000;
	private static final Set<String> CLASSES = Set.of("material", "part", "recipe", "crystal");

	private static volatile long _surplusAt;
	private static volatile Map<String, Map<Integer, Integer>> _surplus = Map.of();
	/** Buyer name -> when it last looked for a seller (one try per trip; the planner waits {@link #RETRY_MS}). */
	private static final Map<String, Long> LAST_TRY = new ConcurrentHashMap<>();
	static final long RETRY_MS = 40 * 60_000L;

	private AiMarket()
	{
	}

	/** An item bots trade among themselves: materials, parts, recipes, crystals (not gear, not quest items). */
	static boolean tradable(int itemId)
	{
		final AiData.Good g = AiData.getGood(itemId);
		return (g != null) && CLASSES.contains(g.cls());
	}

	/**
	 * What this bot can sell: tradable items of the bag (not worn) and the warehouse that its own craft goal does not use. Core 26.11c (user
	 * quiz 26.11: the lab's TK listed 9 999 free B soulshots at 66 each): never its own consumables (AiBrain.isBagSupply; Core 05.12 - nothing is free now).
	 * Core 06.12c (owner quiz 06.12: "keep the raw materials for your own plan"): by count - what is over the plan's need (AiBrain.Wish.plan:
	 * the goal, the rest of the set, the weapon, the jewels), AiCraftChain.surplus.
	 */
	static Map<Integer, Integer> surplusOf(AiBot bot)
	{
		final Map<Integer, Integer> held = new HashMap<>();
		final Player p = bot.getPlayer();
		if (p == null)
		{
			return held;
		}
		final AiBrain.Wish wish = bot.getGoals().getWish();
		final Set<Integer> keep = wish.items();
		for (Item it : p.getInventory().getItems())
		{
			if (!it.isEquipped() && tradable(it.getId()) && !keep.contains(it.getId()) && !AiBrain.isBagSupply(it.getId())) // Core 05.12: its own consumables are not surplus (were free - Core 26.11c)
			{
				held.merge(it.getId(), (int) Math.min(Integer.MAX_VALUE, it.getCount()), Integer::sum);
			}
		}
		for (Item it : p.getWarehouse().getItems())
		{
			if (tradable(it.getId()) && !keep.contains(it.getId()) && !AiBrain.isBagSupply(it.getId()))
			{
				held.merge(it.getId(), (int) Math.min(Integer.MAX_VALUE, it.getCount()), Integer::sum);
			}
		}
		return AiCraftChain.surplus(held, keep, wish.plan());
	}

	/** Surplus of every bot in the world (cached for {@value #SURPLUS_MS} ms). */
	private static Map<String, Map<Integer, Integer>> surplus()
	{
		final long now = System.currentTimeMillis();
		if ((now - _surplusAt) > SURPLUS_MS)
		{
			final Map<String, Map<Integer, Integer>> all = new HashMap<>();
			for (AiBot b : AiBotManager.getInstance().getBots())
			{
				if (b.isSpawned() && (b.getPlayer() != null) && !AiCompanion.serving(b)) // Companion (09.12, owner quiz): on service her surplus is not for sale.
				{
					final Map<Integer, Integer> s = surplusOf(b);
					if (!s.isEmpty())
					{
						all.put(b.getName(), s);
					}
				}
			}
			_surplus = all;
			_surplusAt = now;
		}
		return _surplus;
	}

	/** How many of the item the bots hold to sell (all of them, busy or not). */
	static int offered(int itemId)
	{
		int n = 0;
		for (Map<Integer, Integer> s : surplus().values())
		{
			n += s.getOrDefault(itemId, 0);
		}
		return n;
	}

	/** A bot that may leave its hunt to sell: in the world, hunting on its own, nothing else going on. */
	static boolean free(AiBot b)
	{
		final Player p = b.getPlayer();
		return b.isSpawned() && (p != null) && !p.isDead() && !p.isInParty() && (AiMeet.of(b) == null) && !b.getBuffs().isDealing() && !b.getGoals().hasStep() && (b.getGoals().getMode() == AiGoals.Mode.HUNT) && !b.getGoals().isOnTrip() && !b.isEscaping() && !p.isInCombat() && !AiCompanion.serving(b); // Companion (09.12, owner quiz): on service she leaves for no sale.
	}

	/** One possible deal: the seller, the goods (id -> count) from the buyer's list it holds, their value, its way in seconds. */
	record Offer(AiBot seller, Map<Integer, Integer> goods, long value, int eta)
	{
	}

	/** Items of the wish no merchant sells (those the trip buys itself). */
	static Map<Integer, Integer> wanted(AiBrain.Wish wish)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		for (Map.Entry<Integer, Integer> e : wish.missing().entrySet())
		{
			final AiData.Supply sup = AiData.getSupply(e.getKey());
			if (((sup == null) || sup.sellers().isEmpty()) && tradable(e.getKey()))
			{
				out.put(e.getKey(), e.getValue());
			}
		}
		return out;
	}

	/** Can some bot sell any of these (for the trip planner; busy bots count - they may be free when the buyer is in town)? */
	static boolean anyOffer(String buyer, Map<Integer, Integer> wanted)
	{
		for (Map.Entry<String, Map<Integer, Integer>> e : surplus().entrySet())
		{
			if (e.getKey().equalsIgnoreCase(buyer))
			{
				continue;
			}
			for (int id : wanted.keySet())
			{
				if (e.getValue().getOrDefault(id, 0) > 0)
				{
					return true;
				}
			}
		}
		return false;
	}

	/** The planner may send the buyer to town for a bot deal now (one try per {@link #RETRY_MS}). */
	static boolean mayTry(String buyer)
	{
		final Long last = LAST_TRY.get(buyer.toLowerCase());
		return (last == null) || ((System.currentTimeMillis() - last) > (RETRY_MS / AiCraftLab.speed(buyer))); // Core 26.11b: the lab x4.
	}

	/** The best seller for the buyer in this town: the most value of the wanted goods, then the shortest way. */
	static Offer bestOffer(AiBot buyer, Map<Integer, Integer> wanted, int townIndex)
	{
		LAST_TRY.put(buyer.getName().toLowerCase(), System.currentTimeMillis());
		if (wanted.isEmpty() || (townIndex < 0))
		{
			return null;
		}
		final AiData.Town town = AiData.getTowns().get(townIndex);
		final AiKb.Npc gk = AiKb.getNpc(town.gk());
		final int tx = gk != null ? gk.x() : town.x();
		final int ty = gk != null ? gk.y() : town.y();
		final int tz = gk != null ? gk.z() : town.z();
		Offer best = null;
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			if ((b == buyer) || !free(b))
			{
				continue;
			}
			final Map<Integer, Integer> stock = surplusOf(b);
			final Map<Integer, Integer> goods = new LinkedHashMap<>();
			long value = 0;
			for (Map.Entry<Integer, Integer> e : wanted.entrySet())
			{
				final int n = Math.min(e.getValue(), stock.getOrDefault(e.getKey(), 0));
				if ((n > 0) && (goods.size() < MAX_TYPES))
				{
					goods.put(e.getKey(), n);
					value += (long) n * AiCraftChain.unitValue(e.getKey());
				}
			}
			if (goods.isEmpty() || ((best != null) && (value < best.value())))
			{
				continue;
			}
			final int eta = AiBuffs.etaSeconds(b.getPlayer(), tx, ty, tz, b.escapeArrival());
			if ((eta < 0) || (eta > MAX_ETA_S))
			{
				continue;
			}
			if ((best == null) || (value > best.value()) || (eta < best.eta()))
			{
				best = new Offer(b, goods, value, eta);
			}
		}
		return best;
	}

	/**
	 * The talk and the price: the buyer asks in a whisper, the seller names its price (value x 1.1-1.4 by greed), the buyer offers
	 * (value x 0.8-1.0 by greed), they settle in the middle - never above {@value #MAX_PRICE}x the value.
	 * @return the price
	 */
	static int haggle(AiBot buyer, Offer o)
	{
		final Player me = buyer.getPlayer();
		final Player seller = o.seller().getPlayer();
		final double sg = AiBuffs.greedOf(o.seller());
		final double bg = AiBuffs.greedOf(buyer);
		// Owner report 11.12 (quiz 11.12): goods the GM shop sells - the seller asks under the GM shop's price by its greed, the buyer pays at
		// most the cap of greed 1 (95 %); the ceilings come after the rounding to 100, so the rounding never lifts a price over them.
		final long ask = Math.min(round(o.value() * (1.1 + (0.3 * sg))), gmCeiling(o.goods(), sg, 1.1 + (0.3 * sg)));
		final long bid = round(o.value() * (1.0 - (0.2 * bg)));
		final long price = Math.min(Math.min(round(o.value() * MAX_PRICE), round((ask + bid) / 2.0)), Math.min(ask, gmCeiling(o.goods(), 1.0, MAX_PRICE)));
		final long offer = Math.min(bid, price);
		final String list = describe(o.goods());
		if ((me != null) && (seller != null))
		{
			AiSocial.whisper(me, seller, pick("есть " + list + "? куплю", "слышал, у тебя " + list + " завалялось - продашь?", "нужно " + list + ", продашь?"));
			AiSocial.whisper(seller, me, pick("есть. " + ask + " адены за всё", list + " - " + ask + ", дешевле не найдёшь", "отдам за " + ask));
			AiSocial.whisper(me, seller, pick(offer + "?", "давай " + offer, "дорого, " + offer + " и по рукам"));
			AiSocial.whisper(seller, me, pick(price + " и иду", "ладно, " + price + ". где ты?", "сойдёмся на " + price));
		}
		return (int) Math.min(Integer.MAX_VALUE, price);
	}

	/**
	 * Owner report 11.12 (quiz 11.12): the most a bot deal may cost for these goods - an item the GM shop sells at its GM shop cap
	 * (AiBazaar.gmCap by {@code greed}), any other item at its value x {@code plainMult} (the deal's own rule); no item of the GM shop -
	 * no ceiling ({@link Long#MAX_VALUE}: the deal's price stays exactly as before).
	 */
	private static long gmCeiling(Map<Integer, Integer> goods, double greed, double plainMult)
	{
		double sum = 0;
		boolean any = false;
		for (Map.Entry<Integer, Integer> e : goods.entrySet())
		{
			final long gm = AiMultisell.gmPrice(e.getKey());
			any |= gm >= 0;
			sum += (gm >= 0 ? AiBazaar.gmCap(gm, greed, 0) : AiCraftChain.unitValue(e.getKey()) * plainMult) * e.getValue();
		}
		return any ? Math.max(1, (long) Math.floor(sum)) : Long.MAX_VALUE;
	}

	private static long round(double v)
	{
		return Math.max(100, Math.round(v / 100.0) * 100);
	}

	static String describe(Map<Integer, Integer> goods)
	{
		final List<String> out = new ArrayList<>();
		for (Map.Entry<Integer, Integer> e : goods.entrySet())
		{
			final AiData.Good g = AiData.getGood(e.getKey());
			out.add((g != null ? g.name() : String.valueOf(e.getKey())) + " x" + e.getValue());
		}
		return String.join(", ", out);
	}

	private static String pick(String... options)
	{
		return options[Rnd.get(options.length)];
	}
}
