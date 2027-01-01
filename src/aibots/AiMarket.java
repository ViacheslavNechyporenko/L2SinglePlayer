/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 14.11 (user 14.11: "they can also buy and sell resources among themselves - like the buffs or by a separate mechanic, think
 * what is better and do it"). The 08.11 run: no bot ever sat in a private store in Giran ("minutes since market never") - two bots
 * almost never are in Giran at the same 12 minutes, so the store market of 29.10 never met a buyer.
 * No core calls: inventories through Player getters, the meeting AiMeet, the trade window AiSocial.tradeGoods.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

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
	 * the goal, the rest of the set, the weapon, the jewels), AiCraftChain.surplus. ADR-0076 (owner quiz 16.12): nor the crystals of its next piece
	 * of the Luxury Shop ({@link #luxuryKept}). ADR-0078 (owner quiz 17.12): nor a recipe that goes to a merchant ({@link #toMerchant}) - a recipe
	 * somebody needs stays in it (the BUY lots and BOT_MARKET take it); a shot recipe that stood its term unsold is not posted nor topped up
	 * again while nobody needs it ({@link #toMerchant(int, int, Set)} with the owner) - a need come back makes it surplus again.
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
			if (!it.isEquipped() && tradable(it.getId()) && !keep.contains(it.getId()) && !AiBrain.isBagSupply(it.getId()) && !toMerchant(p.getObjectId(), it.getId(), keep)) // Core 05.12: its own consumables are not surplus (were free - Core 26.11c). ADR-0078: nor a recipe for the merchant.
			{
				held.merge(it.getId(), (int) Math.min(Integer.MAX_VALUE, it.getCount()), Integer::sum);
			}
		}
		for (Item it : p.getWarehouse().getItems())
		{
			if (tradable(it.getId()) && !keep.contains(it.getId()) && !AiBrain.isBagSupply(it.getId()) && !toMerchant(p.getObjectId(), it.getId(), keep))
			{
				held.merge(it.getId(), (int) Math.min(Integer.MAX_VALUE, it.getCount()), Integer::sum);
			}
		}
		final Map<Integer, Integer> out = AiCraftChain.surplus(held, keep, wish.plan());
		if (out.containsKey(AiPet.CRYSTAL_D) || out.containsKey(AiPet.CRYSTAL_C))
		{
			luxuryKept(p).forEach((id, n) -> out.computeIfPresent(id, (k, v) -> v > n ? v - n : null));
		}
		AiCrystal.owedBy(p.getName()).forEach((id, n) -> out.computeIfPresent(id, (k, v) -> v > n ? v - n : null)); // Review 23.12: a live player's crystals.
		return out;
	}

	/** ADR-0076: the crystals (id -> count) this bot keeps for its next piece of the Luxury Shop (AiGearDeal.luxuryKeep); empty - none. */
	static Map<Integer, Integer> luxuryKept(Player p)
	{
		final AiBrain.Profile prof = AiSocial.profile(p);
		return prof == null ? Map.of() : AiGearDeal.luxuryKeep(prof, p.getLevel(), AiSocial.lastingScores(p, prof, null));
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

	// ---------------------------------------------------------------- ADR-0078 (owner quiz 17.12): the recipes nobody needs - a merchant

	/** ADR-0078: the kinds of a recipe (kb\trade.json cls "recipe") by its products - {@link #recipeFate}. */
	enum RecipeFate
	{
		/** A top recipe (trade.json top) - the Market at a premium, as before. */
		TOP,
		/** A product is a soulshot / spiritshot of any grade, a compressed package of them too - the warehouse and the Market, as before. */
		SHOTS,
		/** The highest grade of the products is C or above - the warehouse and the Market, as before. */
		HIGH,
		/** Every product is No grade gear - the merchant always. */
		NONE_GEAR,
		/** D gear, a No grade / D resource, arrows, potions, elixirs - the merchant when nobody needs it ({@link #toMerchant}). */
		LOW,
		/** A product the KB does not know (kb\items.json not loaded yet) - the warehouse, as before. */
		UNKNOWN
	}

	/** ADR-0078: a recipe whose products reach this grade (C, AiData.GRADES) is kept as before. */
	static final int RECIPE_KEPT_GRADE = 2;

	/** ADR-0078: the bots' craft goals of the world (name -> wish); a harness puts its own world instead. */
	static volatile Supplier<Map<String, AiBrain.Wish>> goals = AiMarket::liveGoals;
	/** ADR-0078: the lots of the Market; a harness puts its own instead. */
	static volatile Supplier<Collection<AiBazaar.Lot>> lots = AiBazaar::lots;
	/** ADR-0078: the clock of the demand cache and of the live lots; a harness puts its own. */
	static volatile LongSupplier clock = System::currentTimeMillis;
	/** ADR-0078: whether this owner's shot recipe stood a term on the Market unsold (owner id, recipe id); a harness puts its own. */
	static volatile BiPredicate<Integer, Integer> stood = AiBazaar::stood;
	private static volatile long _demandAt;
	private static volatile Set<Integer> _demand = Set.of();

	/** ADR-0078: what a recipe is (kb\trade.json products; the grade - kb\gear.json for gear, kb\items.json for the rest); {@code null} - not a recipe. */
	static RecipeFate recipeFate(int itemId)
	{
		final AiData.Good good = AiData.getGood(itemId);
		if ((good == null) || !"recipe".equals(good.cls()))
		{
			return null;
		}
		if (good.top())
		{
			return RecipeFate.TOP;
		}
		int grade = -1;
		boolean unknown = good.products().isEmpty();
		boolean noneGear = true;
		for (int product : good.products())
		{
			final AiData.Gear gear = AiData.getGear(product);
			final AiKb.Item item = gear == null ? AiKb.getItem(product) : null;
			if (AiBrain.isShot(product) || ((item != null) && shotName(item.name())))
			{
				return RecipeFate.SHOTS;
			}
			if ((gear == null) && (item == null))
			{
				unknown = true;
				continue;
			}
			final int g = gear != null ? gear.grade() : AiData.grade(item.grade());
			grade = Math.max(grade, g);
			noneGear &= (gear != null) && (g == 0);
		}
		if (grade >= RECIPE_KEPT_GRADE)
		{
			return RecipeFate.HIGH;
		}
		if (unknown)
		{
			return RecipeFate.UNKNOWN;
		}
		return noneGear ? RecipeFate.NONE_GEAR : RecipeFate.LOW;
	}

	/** ADR-0078: a soulshot / spiritshot by the name of kb\items.json - the plain, the blessed, the beast ones and their compressed packages. */
	static boolean shotName(String name)
	{
		final String n = name.toLowerCase(Locale.ROOT);
		return n.contains("soulshot") || n.contains("spiritshot");
	}

	/**
	 * ADR-0078 (owner quiz 17.12): the one rule - this recipe goes to a merchant: not of the bot's own goals ({@code wish}, the plan of the
	 * other places and the stock come with {@link #demand} - the bot itself is in it); No grade gear always, a {@link RecipeFate#LOW} one when no
	 * BUY lot of the Market wants it and no bot's craft goal needs it. Top, C and above, unknown - never; shots - only with the owner
	 * ({@link #toMerchant(int, int, Set)}); a dear one (keep_items, AiBag.expensive) never.
	 */
	static boolean toMerchant(int itemId, Set<Integer> wish)
	{
		if (AiBag.expensive(itemId))
		{
			return false; // Core 03.12: the user marked it dear - the Market, the warehouse, never a merchant (nor in and out of the warehouse).
		}
		if (wish.contains(itemId))
		{
			return false;
		}
		final RecipeFate fate = recipeFate(itemId);
		return (fate == RecipeFate.NONE_GEAR) || ((fate == RecipeFate.LOW) && !demand().contains(itemId));
	}

	/**
	 * ADR-0078 (owner quiz 17.12: "the shot recipes stand on the Market first"): the rule above for this owner, and a {@link RecipeFate#SHOTS}
	 * recipe too - after a public lot of its owner held it unsold a whole term ({@link #stood}, AiBazaar.sweep), when it is not dear, not of the
	 * bot's own goals and nobody needs it ({@link #demand}). Without the owner a shot recipe never goes.
	 */
	static boolean toMerchant(int ownerId, int itemId, Set<Integer> wish)
	{
		if (toMerchant(itemId, wish))
		{
			return true;
		}
		return (recipeFate(itemId) == RecipeFate.SHOTS) && !AiBag.expensive(itemId) && !wish.contains(itemId) && stood.test(ownerId, itemId) && !demand().contains(itemId);
	}

	/** ADR-0078: what a craft goal needs - the goal's items (keep, missing), the stock of the next grade, the plan of the other places. */
	static Set<Integer> needs(AiBrain.Wish wish)
	{
		final Set<Integer> out = new HashSet<>(wish.items());
		out.addAll(wish.stock().keySet());
		out.addAll(wish.plan().keySet());
		return out;
	}

	/**
	 * ADR-0078: the recipes somebody needs - a craft goal of a bot in the world (not of a lab, AiCraftLab.isLab) or a live BUY lot of the Market
	 * (any owner but a lab bot, the asks of AiFarmAsk too). Counted again after {@value #SURPLUS_MS} ms, like the surplus; an immutable set swapped whole
	 * (sortBag and the snapshot run on other threads too); the goals are read without a lock (AiGoals.getWish - ADR-0050).
	 */
	static Set<Integer> demand()
	{
		final long now = clock.getAsLong();
		if ((now - _demandAt) > SURPLUS_MS)
		{
			_demand = demandOf(goals.get(), lots.get(), AiCraftLab::isLab, now); // Not of the labs' bots (the quest lab too - AiCraftLab.isLab).
			_demandAt = now;
		}
		return _demand;
	}

	/** ADR-0078: the pure part of {@link #demand} - the recipes of the goals and of the live BUY lots, neither of a {@code lab} bot (by name). */
	static Set<Integer> demandOf(Map<String, AiBrain.Wish> goals, Collection<AiBazaar.Lot> lots, Predicate<String> lab, long now)
	{
		final Set<Integer> out = new HashSet<>();
		for (Map.Entry<String, AiBrain.Wish> e : goals.entrySet())
		{
			if (!lab.test(e.getKey()))
			{
				for (int id : needs(e.getValue()))
				{
					if (recipeFate(id) != null)
					{
						out.add(id);
					}
				}
			}
		}
		for (AiBazaar.Lot l : lots)
		{
			if ((l.kind == AiBazaar.Kind.BUY) && (l.expires >= now) && !lab.test(l.owner))
			{
				out.addAll(lineItems(l));
			}
		}
		return Set.copyOf(out);
	}

	/** ADR-0078: the spawned bots and their goals (a volatile read each). */
	private static Map<String, AiBrain.Wish> liveGoals()
	{
		final Map<String, AiBrain.Wish> out = new HashMap<>();
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			final AiBrain.Wish wish = (b.isSpawned() && (b.getPlayer() != null)) ? b.getGoals().getWish() : null;
			if (wish != null)
			{
				out.put(b.getName(), wish);
			}
		}
		return out;
	}

	/**
	 * ADR-0078: the item is a recipe in a live SELL lot of its owner - it waits for its lot (the goods stay with the owner until a deal), not
	 * for a merchant; after the lot the recipe goes by the rule.
	 */
	static boolean inOwnLot(int ownerId, int itemId)
	{
		if (recipeFate(itemId) == null)
		{
			return false;
		}
		final long now = clock.getAsLong();
		for (AiBazaar.Lot l : lots.get())
		{
			if ((l.ownerId == ownerId) && (l.kind == AiBazaar.Kind.SELL) && (l.expires >= now) && lineItems(l).contains(itemId))
			{
				return true;
			}
		}
		return false;
	}

	/** The item ids of a lot's lines (they change under AiBazaar's lock: read as an array - no ConcurrentModificationException here). */
	private static Set<Integer> lineItems(AiBazaar.Lot l)
	{
		final Set<Integer> out = new HashSet<>();
		for (AiBazaar.Line x : l.lines.toArray(new AiBazaar.Line[0]))
		{
			if (x != null)
			{
				out.add(x.itemId);
			}
		}
		return out;
	}

	/** A bot that may leave its hunt to sell: in the world, hunting on its own, nothing else going on. */
	static boolean free(AiBot b)
	{
		return free(b, false);
	}

	/** ADR-1006: the same; {@code partyToo} - a bot in a party counts as free too (AiFarmAsk: a request is taken in a party of the bots). */
	static boolean free(AiBot b, boolean partyToo)
	{
		final Player p = b.getPlayer();
		return b.isSpawned() && (p != null) && !p.isDead() && (partyToo || !p.isInParty()) && (AiMeet.of(b) == null) && !b.getBuffs().isDealing() && !b.getGoals().hasStep() && (b.getGoals().getMode() == AiGoals.Mode.HUNT) && !b.getGoals().isOnTrip() && !b.isEscaping() && !p.isInCombat() && !AiCompanion.serving(b); // Companion (09.12, owner quiz): on service she leaves for no sale.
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
