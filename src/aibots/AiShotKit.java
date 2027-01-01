/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * S (owner quiz 14.12: the GM shop is closed for everybody - "spoil, get the recipe and the parts, craft"; the ready shots are not sold in
 * the Luxury Shop, only crafted): the weapon's shots D - S nobody sells while the GM shop is closed are crafted at the Supply Crafter of
 * Giran. The line of the shots in the shopping list of a trip becomes a kit - the ore of the recipe (merchants), its crystals (the bot's own
 * junk crystallized first, then a Market lot, then the Luxury Shop through the counter, AiTraders) and the crafter's fee
 * (AiSocial.botCraftFee). How many shots - the line of the consumables (AiSupply.plan), only read here.
 * Logic (CLAUDE.md 2.3): no Mobius core call and no core import; AiTrip buys (AiTraders.buy, AiSocial.buyFromNpc) and crafts
 * (AiSocial.craft in the step CRYSTALLIZE), AiBrain plans the trip.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;
import java.util.logging.Logger;

/**
 * The kit of the weapon's shots: pure functions over a recipe of the Supply Crafter (kb\crafting.json) and the prices of the counter and the
 * merchants; the gates read the switch of the GM shop (AiGmShop.open) - while it is open nothing here changes the bots' way.
 */
final class AiShotKit
{
	private static final Logger LOGGER = Logger.getLogger(AiShotKit.class.getName());

	/** Crafts of one tick of the step CRYSTALLIZE with a kit (owner quiz 14.12: at most 10 a tick, the rest on the next ticks). */
	static final int CRAFTS_PER_TICK = 10;
	/** Crafts of one visit of CRYSTALLIZE without a kit - the rule before S (ingredients already in the bag). */
	static final int PLAIN_CRAFTS = 3;

	/**
	 * A kit: the recipe, the shots wanted, the crafts ({@code ceil(want / recipe.count())}; left to make while the trip crafts), what to buy
	 * (item -> count), what the bag gives (item -> count), the crystals the junk gives, the fee of all the crafts (adena).
	 */
	record Kit(AiData.Recipe recipe, int want, int crafts, Map<Integer, Integer> buy, Map<Integer, Integer> fromBag, int fromJunk, int fee)
	{
		int shot()
		{
			return recipe.product();
		}

		/** @return adena of the purchases at {@code price} (adena a piece; below 0 - nobody sells it: Long.MAX_VALUE) plus the fee */
		long cost(IntUnaryOperator price)
		{
			long sum = fee;
			for (Map.Entry<Integer, Integer> e : buy.entrySet())
			{
				final int p = price.applyAsInt(e.getKey());
				if (p < 0)
				{
					return Long.MAX_VALUE;
				}
				sum += (long) p * e.getValue();
			}
			return sum;
		}

		/** ADR-0076: the crystals the crafts left take from the bag (crystal id -> count) - without those the junk gives in CRYSTALLIZE. */
		Map<Integer, Integer> crystals()
		{
			for (int[] ing : recipe.ingredients())
			{
				final long need = ((long) crafts * ing[1]) - fromJunk;
				if ((ing[0] == crystalOf(recipe)) && (need > 0))
				{
					return Map.of(ing[0], (int) Math.min(Integer.MAX_VALUE, need));
				}
			}
			return Map.of();
		}

		/** The same kit with {@code made} crafts done (no fewer than 0 left). */
		Kit after(int made)
		{
			return new Kit(recipe, want, Math.max(0, crafts - Math.max(0, made)), buy, fromBag, fromJunk, fee);
		}
	}

	private AiShotKit()
	{
	}

	// ---------------------------------------------------------------- the kit (pure)

	/** @return the crafts that make {@code want} shots, {@code perCraft} a craft: {@code ceil(want / perCraft)}; 0 for nothing wanted */
	static int crafts(int want, int perCraft)
	{
		if ((want <= 0) || (perCraft <= 0))
		{
			return 0;
		}
		return (int) Math.min(Integer.MAX_VALUE, (want + (long) perCraft - 1) / perCraft);
	}

	/** @return the crystal of a shot recipe - its ingredient that is not Soul / Spirit Ore; -1 - none */
	static int crystalOf(AiData.Recipe r)
	{
		if (r != null)
		{
			for (int[] ing : r.ingredients())
			{
				if (!AiBrain.isOre(ing[0]))
				{
					return ing[0];
				}
			}
		}
		return -1;
	}

	/**
	 * The kit of {@code want} shots: {@code ceil(want / recipe.count())} crafts; of every ingredient the crafts need what the bag holds is used,
	 * of the crystal also what the junk gives when crystallized; the rest is bought. The fee - the bots' share of the crafter's fee
	 * (AiSocial.botCraftFee) for every craft.
	 * @param bag item -> count the bag holds
	 * @param crystalsFromJunk the crystals of the recipe's grade the bot's junk gives in the step CRYSTALLIZE
	 */
	static Kit kit(AiData.Recipe r, int want, Map<Integer, Integer> bag, int crystalsFromJunk)
	{
		final int crafts = crafts(want, r.count());
		final int crystal = crystalOf(r);
		final Map<Integer, Integer> buy = new LinkedHashMap<>();
		final Map<Integer, Integer> fromBag = new LinkedHashMap<>();
		int junkUsed = 0;
		for (int[] ing : r.ingredients())
		{
			final long need = (long) crafts * ing[1];
			final int have = Math.max(0, bag.getOrDefault(ing[0], 0));
			final long used = Math.min(need, have);
			long rest = need - used;
			if (used > 0)
			{
				fromBag.put(ing[0], (int) used);
			}
			if (ing[0] == crystal)
			{
				final long junk = Math.min(rest, Math.max(0, crystalsFromJunk));
				junkUsed = (int) junk;
				rest -= junk;
			}
			if (rest > 0)
			{
				buy.merge(ing[0], (int) Math.min(Integer.MAX_VALUE, rest), Integer::sum);
			}
		}
		final long fee = (long) crafts * AiSocial.botCraftFee(r.fee());
		return new Kit(r, Math.max(0, want), crafts, Map.copyOf(buy), Map.copyOf(fromBag), junkUsed, (int) Math.min(Integer.MAX_VALUE, fee));
	}

	/**
	 * One shot by craft at the prices given: the ingredients of one craft and the bots' fee over the shots it makes, rounded up.
	 * @return adena a shot, -1 - an ingredient nobody sells
	 */
	static int unitCost(AiData.Recipe r, IntUnaryOperator price)
	{
		if ((r == null) || (r.count() <= 0))
		{
			return -1;
		}
		long craft = AiSocial.botCraftFee(r.fee());
		for (int[] ing : r.ingredients())
		{
			final int p = price.applyAsInt(ing[0]);
			if (p < 0)
			{
				return -1;
			}
			craft += (long) p * ing[1];
		}
		return (int) Math.min(Integer.MAX_VALUE, (craft + r.count() - 1) / r.count());
	}

	/** One shot by craft at the prices of the counter and the merchants now ({@link #buyPrice}) - to set against a Market lot, the budget of a trip. */
	static int unitCost(AiData.Recipe r)
	{
		return unitCost(r, AiShotKit::buyPrice);
	}

	/**
	 * The most crafts of the kit of up to {@code want} shots that {@code money} pays (the bag's ingredients used first; the costs grow with
	 * the crafts - a binary search). @return crafts, 0 - not one
	 */
	static int affordable(AiData.Recipe r, int want, Map<Integer, Integer> bag, long money, IntUnaryOperator price)
	{
		int lo = 0;
		int hi = crafts(want, r.count());
		while (lo < hi)
		{
			final int mid = (int) (((long) lo + hi + 1) / 2);
			if (kit(r, mid * r.count(), bag, 0).cost(price) <= money)
			{
				lo = mid;
			}
			else
			{
				hi = mid - 1;
			}
		}
		return lo;
	}

	/** @return the kit when {@code made} crafts were done now and {@code more} can still be made: the crafts left, or {@code null} - done or ended */
	static Kit next(Kit kit, int made, boolean more)
	{
		if (kit == null)
		{
			return null;
		}
		final Kit left = kit.after(made);
		return (left.crafts() > 0) && more ? left : null;
	}

	/** @return the crafts of this tick of CRYSTALLIZE: {@value #PLAIN_CRAFTS} without a kit of these shots (as before S), the kit's left - at most {@value #CRAFTS_PER_TICK} */
	static int craftsNow(Kit kit, AiData.Recipe shots)
	{
		if ((kit == null) || (shots == null) || (kit.recipe().id() != shots.id()))
		{
			return PLAIN_CRAFTS;
		}
		return Math.min(kit.crafts(), CRAFTS_PER_TICK);
	}

	// ---------------------------------------------------------------- the gates (the GM shop open - no kit)

	/** @return a kit replaces the shots: the GM shop closed, a recipe of grade D or higher, nobody sells the shots (no merchant, not the counter) */
	static boolean gate(boolean gmShopOpen, int grade, boolean soldSomewhere)
	{
		return !gmShopOpen && (grade >= 1) && !soldSomewhere;
	}

	/**
	 * @return adena a piece of the item at its cheapest seller of any town for a bot now - a town merchant ({@link #townMerchant}, KB
	 *         buylists) or the counter (AiTraders); -1 - nobody
	 */
	static int buyPrice(int itemId)
	{
		int best = AiTraders.counterPrice(itemId);
		for (int npcId : AiKb.sellersOf(itemId))
		{
			final int shop = townMerchant(npcId) ? AiKb.shopPrice(npcId, itemId) : -1;
			if (shop > 0)
			{
				final int price = AiBrain.botPrice(itemId, shop);
				best = best < 0 ? price : Math.min(best, price);
			}
		}
		return best;
	}

	/** @return does a town merchant of the KB sell the item ({@link #townMerchant}) */
	private static boolean merchantSells(int itemId)
	{
		for (int npcId : AiKb.sellersOf(itemId))
		{
			if (townMerchant(npcId) && (AiKb.shopPrice(npcId, itemId) > 0))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * @return a merchant a bot reaches on a trip: not the GM shop, one of its KB spawns within a town (AiRoutes.nearestTown - as the SHOP
	 *         step's towns of a seller). A buylist of an NPC that never stands in a town (the test server's helper "Mr. Cat" sells the D / C
	 *         shots and crystals, kb\shops.json) is no seller.
	 */
	static boolean townMerchant(int npcId)
	{
		if (npcId == AiBrain.GM_SHOP_NPC)
		{
			return false;
		}
		for (int[] spawn : AiKb.spawnsOf(npcId))
		{
			if (AiRoutes.nearestTown(spawn[0], spawn[1]) >= 0)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * AiTrip SHOP: the line of these shots becomes a kit - the GM shop closed, the trip goes to Giran (CRYSTALLIZE), the list wants the
	 * shots, nobody here sells them ({@code soldHere}), no merchant and not the counter anywhere.
	 */
	static boolean applies(AiData.Recipe r, Map<Integer, Integer> toBuy, boolean giran, IntPredicate soldHere)
	{
		return (r != null) && giran && (toBuy.getOrDefault(r.product(), 0) > 0) && !soldHere.test(r.product()) && gate(AiGmShop.open(), r.grade(), merchantSells(r.product()) || (AiTraders.counterPrice(r.product()) > 0));
	}

	/**
	 * AiBrain.planTrip: the recipe of the weapon's shots when their line in {@code buy} becomes a kit (the GM shop closed, nobody sells them,
	 * not paused as not sold lately - AiSupply.Rates#unsold); {@code null} - the line stays as it is.
	 */
	/** ADR-1011: the shots of the weapon a list buys - a mystic's plain spiritshots when the list has them (AiThrift.shot), else AiBrain.shotFor. */
	static int shotIn(Map<Integer, Integer> buy, AiBrain.Profile p, int weaponGrade)
	{
		final int plain = AiBrain.plainSpiritshotFor(weaponGrade);
		return p.mage() && (buy.getOrDefault(plain, 0) > 0) ? plain : AiBrain.shotFor(p, weaponGrade);
	}

	static AiData.Recipe planned(AiBrain.Snapshot s, AiSupply.Rates rates, Map<Integer, Integer> buy)
	{
		if (s.profile() == null)
		{
			return null;
		}
		final int shot = shotIn(buy, s.profile(), s.weaponGrade()); // ADR-1011: the plain spiritshots of a thrifty mystic.
		final AiData.Recipe r = AiBrain.shotGrade(shot) >= 1 ? AiBrain.shotRecipe(shot) : null;
		if ((r == null) || (buy.getOrDefault(shot, 0) <= 0) || rates.unsold().contains(shot))
		{
			return null;
		}
		return gate(AiGmShop.open(), r.grade(), merchantSells(shot) || (AiTraders.counterPrice(shot) > 0)) ? r : null;
	}

	/** ADR-0076: AiBrain.planTrip - the crystals of the bag (id -> count) the kit of the planned shots takes: they pay for no piece of the Luxury Shop. */
	static Map<Integer, Integer> bagCrystals(AiBrain.Snapshot s, AiSupply.Rates rates, Map<Integer, Integer> buy)
	{
		final AiData.Recipe r = planned(s, rates, buy);
		final int crystal = crystalOf(r);
		final int n = r == null ? 0 : kit(r, buy.get(r.product()), s.bag(), 0).fromBag().getOrDefault(crystal, 0);
		return n > 0 ? Map.of(crystal, n) : Map.of();
	}

	/**
	 * AiBrain.planTrip: the line of the shots ({@link #planned}) is paid at the kit's cost - the reference price AiSupply.plan took for it
	 * comes back, the kit of as many shots as that and SupplySharePercent (%) of the budget left pay goes out (the line's count at most; none -
	 * the line is dropped). The rest of the budget stays for the escape and resurrection scrolls, the gear.
	 * @return the budget left
	 */
	static int plan(AiBrain.Snapshot s, AiSupply.Rates rates, Map<Integer, Integer> buy, int budget, StringBuilder why)
	{
		final AiData.Recipe r = planned(s, rates, buy);
		if (r == null)
		{
			return budget;
		}
		final int n = buy.get(r.product());
		final long paid = (long) n * AiSupply.price(r.product());
		final long money = paid + ((Math.max(0L, budget) * Math.max(0, Math.min(100, AiLife.supplySharePercent()))) / 100);
		final int crafts = affordable(r, n, s.bag(), money, AiShotKit::buyPrice);
		final int shots = (int) Math.min(n, (long) crafts * r.count());
		final long cost = shots > 0 ? kit(r, shots, s.bag(), 0).cost(AiShotKit::buyPrice) : 0;
		if (shots > 0)
		{
			buy.put(r.product(), shots);
			why.append(' ').append(r.name()).append(" x").append(shots).append(" by craft (").append(crafts).append(" craft(s) at the Supply Crafter, ~").append(unitCost(r)).append(" a shot)");
		}
		else
		{
			buy.remove(r.product());
			why.append(" (no money for one craft of ").append(r.name()).append(')');
		}
		return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, ((long) budget + paid) - cost));
	}

	/**
	 * AiBrain.tripNeed / tripUrgent: the shots a kit would make start no trip and are not urgent when the bag and the bank do not pay one
	 * craft (the ore and the crystals bought, the fee) - a trip would buy nothing (the poor bot waits as for an item not sold lately).
	 * @return {@code rates}, or a copy with the shots among {@code unsold}
	 */
	static AiSupply.Rates tripRates(AiBrain.Snapshot s, AiSupply.Rates rates)
	{
		if (s.profile() == null)
		{
			return rates;
		}
		final int shot = AiThrift.shot(s); // ADR-1011: the plain spiritshots of a thrifty mystic.
		final AiData.Recipe r = AiBrain.shotGrade(shot) >= 1 ? AiBrain.shotRecipe(shot) : null;
		if ((r == null) || rates.unsold().contains(shot) || !gate(AiGmShop.open(), r.grade(), merchantSells(shot) || (AiTraders.counterPrice(shot) > 0)))
		{
			return rates;
		}
		final long money = (long) Math.max(0, s.adena() - s.travelReserve()) + Math.max(0, s.bank());
		if (kit(r, r.count(), s.bag(), 0).cost(AiShotKit::buyPrice) <= money)
		{
			return rates;
		}
		final Set<Integer> unsold = new java.util.HashSet<>(rates.unsold());
		unsold.add(shot);
		return new AiSupply.Rates(rates.perHour(), rates.income(), Set.copyOf(unsold), rates.allowance());
	}

	/**
	 * AiTrip marketSupplies: the most a bot pays a Market lot of an item nobody in its town sells - the reference price (AiSupply.price);
	 * the shots a kit makes - their craft cost when that is higher (a lot cheaper than the craft is the better buy).
	 */
	static int marketPrice(int itemId)
	{
		final int ref = AiSupply.price(itemId);
		final AiData.Recipe r = AiBrain.shotGrade(itemId) >= 1 ? AiBrain.shotRecipe(itemId) : null;
		if ((r == null) || !gate(AiGmShop.open(), r.grade(), merchantSells(itemId) || (AiTraders.counterPrice(itemId) > 0)))
		{
			return ref;
		}
		return Math.max(ref, unitCost(r));
	}

	// ---------------------------------------------------------------- the goal's leaves at the counter (AiTrip CRAFT_BUY)

	/** @return a leaf of a craft goal is bought at the counter: the GM shop closed, no merchant of supplies.json sells it, the Luxury Shop does */
	static boolean counterSells(AiData.Supply sup)
	{
		return (sup != null) && !AiGmShop.open() && AiGmShop.sellers(sup.itemId(), sup.sellers()).isEmpty() && (AiTraders.counterPrice(sup.itemId()) > 0);
	}

	/** @return does this NPC sell the leaf to a bot: the Luxury Shop for a counter leaf, else the sellers of supplies.json (as before T1) */
	static boolean sellsAt(AiData.Supply sup, int npcId)
	{
		return counterSells(sup) ? npcId == AiTraders.LUXURY_NPC : AiGmShop.sellers(sup.itemId(), sup.sellers()).contains(npcId); // The review of 29.12 (second look): the GM shop only while it sells the item to the bots.
	}

	/**
	 * The review of 29.12 (second look): adena a piece of a supply at this very NPC for a bot, asked when the purchase is planned
	 * and again right before the payment - the Luxury Shop's counter price; in the GM shop the price of the owner's stock (page
	 * "GM shop"; while he has saved none - the reference one); at a merchant the reference one. -1 - this NPC does not sell it to
	 * a bot now (the shop closed, the item switched off or "players only" meanwhile): AiSocial.buyFromNpc refuses such a price.
	 */
	static int priceAt(AiData.Supply sup, int npcId)
	{
		if ((sup == null) || !sellsAt(sup, npcId))
		{
			return -1;
		}
		if (counterSells(sup))
		{
			return AiTraders.counterPrice(sup.itemId());
		}
		if ((npcId == AiGmShop.NPC_ID) && AiGmStock.custom())
		{
			return (int) Math.min(Integer.MAX_VALUE, AiGmShop.botPrice(sup.itemId()));
		}
		return AiBrain.botPrice(sup.itemId(), sup.price());
	}

	/** @return adena a piece of the leaf: the counter's price for a counter leaf, else the bot price of the reference one (as before T1) */
	static int goalPrice(AiData.Supply sup)
	{
		if (counterSells(sup))
		{
			return AiTraders.counterPrice(sup.itemId());
		}
		int most = -1; // The dearest of its sellers now: the adena taken out of the bank is enough at any of them.
		for (int npcId : AiGmShop.sellers(sup.itemId(), sup.sellers()))
		{
			most = Math.max(most, priceAt(sup, npcId));
		}
		return most < 0 ? AiBrain.botPrice(sup.itemId(), sup.price()) : most;
	}

	// ---------------------------------------------------------------- the trip (AiTrip)

	/**
	 * AiTrip SHOP: the line of the kit's shots leaves {@code toBuy}, its purchases come in (merged with the lines already there); one SHOTS line
	 * of the debug log. @return the kit
	 */
	static Kit swap(String bot, Map<Integer, Integer> toBuy, AiData.Recipe r, Map<Integer, Integer> bag, int crystalsFromJunk)
	{
		final Integer want = toBuy.remove(r.product());
		final Kit k = kit(r, want == null ? 0 : want, bag, crystalsFromJunk);
		k.buy().forEach((id, n) -> toBuy.merge(id, n, Integer::sum));
		if (AiDebugLog.on(bot))
		{
			final Map<String, String> where = new LinkedHashMap<>();
			k.buy().forEach((id, n) -> where.put(AiSupply.name(id) + " x" + n, where(id)));
			AiDebugLog.log(bot, "SHOTS", "SHOTS kit " + r.name() + " (recipe " + r.id() + "): " + k.want() + " shot(s) -> " + k.crafts() + " craft(s) of " + r.count() + " (" + (((long) k.crafts() * r.count()) - k.want()) + " over); to buy " + (where.isEmpty() ? "nothing" : where) + ", from the bag " + names(k.fromBag()) + ", from the junk " + k.fromJunk() + " crystal(s); fee " + k.fee() + ", ~" + unitCost(r) + " adena a shot");
		}
		return k;
	}

	/**
	 * AiTrip CRYSTALLIZE (and DONE with {@code shots} {@code null}): {@code made} crafts of {@code shots} were done now. The kit goes on while
	 * crafts are left and {@code more} can be made; else it ends - one SHOTS line, and crafts left undone pause the shots for
	 * {@link AiSupply#UNSOLD_PAUSE_MS} ms (AiSupply.Meter#unsold: no trip of its own for them, no round of trips).
	 * @return the kit with the crafts left, or {@code null}
	 */
	static Kit crafted(AiBot bot, Kit kit, AiData.Recipe shots, int made, boolean more)
	{
		if (kit == null)
		{
			return null;
		}
		final boolean same = (shots != null) && (shots.id() == kit.recipe().id());
		final Kit next = same ? next(kit, made, more) : null;
		if (next != null)
		{
			return next;
		}
		final int left = kit.after(same ? made : 0).crafts();
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "SHOTS", "SHOTS kit " + kit.recipe().name() + (left == 0 ? " done" : " ended") + ": made " + (kit.crafts() - left) + " of the " + kit.crafts() + " craft(s) left" + (left == 0 ? "" : ", " + left + " not made (" + (same ? "the ingredients or the fee ran out" : "the trip left the crafter") + ") - no trip of its own for the shots for " + (AiSupply.UNSOLD_PAUSE_MS / 60_000) + " min"));
		}
		if (left > 0)
		{
			bot.getSupply().unsold(kit.shot(), System.currentTimeMillis() + AiSupply.UNSOLD_PAUSE_MS);
			LOGGER.info("AiBot: " + bot.getName() + " did not make " + left + " craft(s) of " + kit.recipe().name() + " (a kit of " + kit.want() + " shots) - no trip of its own for them for " + (AiSupply.UNSOLD_PAUSE_MS / 60_000) + " min.");
		}
		return null;
	}

	/** Where a purchase of the kit is made, in words for the log. */
	private static String where(int itemId)
	{
		if (merchantSells(itemId))
		{
			return "merchant";
		}
		if (AiTraders.counterPrice(itemId) > 0)
		{
			return (AiGmShop.open() ? "Market or GM shop" : "Market or Luxury Shop") + " at " + AiTraders.counterPrice(itemId);
		}
		return "nobody sells it";
	}

	private static String names(Map<Integer, Integer> items)
	{
		final Map<String, Integer> out = new HashMap<>();
		items.forEach((id, n) -> out.put(AiSupply.name(id), n));
		return out.isEmpty() ? "nothing" : out.toString();
	}
}
