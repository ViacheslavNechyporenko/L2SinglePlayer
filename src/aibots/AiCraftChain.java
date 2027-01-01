/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 06.12c (owner quiz 06.12: "a little less selling of the resources, a little more crafting"): what a craft is made of and where
 * the bot gets it - the whole tree of the Resource Crafter down to the base resources.
 * No core calls here: the KB (AiData, AiQuestPlan), the bots' surplus (AiMarket.offered), the bots' share of a fee (AiSocial.botCraftFee).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * From what a craft is made and where to get it (ARCHITECTURE 18r):
 * <ol>
 * <li><b>The bill of materials</b> ({@link #expand}): the stocks first, the rest through the Resource Crafter (Grent, NPC
 * {@value #RESOURCE_CRAFTER}) down to the leaves - items it has no recipe for, items a shop sells; an intermediate with a source of its own
 * (a zone, a quest, a bot on the Market) stays a leaf when its tree would need an item without a source.</li>
 * <li><b>The crafts of a trip</b> ({@link #make}): the intermediates from the bag + the warehouse, children before parents, at most
 * {@value #MAX_CRAFTS} a trip.</li>
 * <li><b>The prices</b>: {@link #unitValue} (the reference value of one unit), {@link #unitCost} (one unit through the chain: the leaves and
 * the fees).</li>
 * <li><b>Where</b> ({@link #source}): a shop, a resource quest, a zone of the bot's level, another bot's surplus - leaves only.</li>
 * </ol>
 */
final class AiCraftChain
{
	/** The Resource Crafter (Grent): the intermediates (Mithril Alloy, Compound Braid, Crafted Leather, molds...). */
	static final int RESOURCE_CRAFTER = 50110;
	/**
	 * Core 06.12c: the recipe levels of one chain, the same in {@link #expand} and {@link #make} (the KB's chains are up to 4 deep:
	 * Maestro Mold, Warsmith's Holder...).
	 */
	static final int MAX_DEPTH = 4;
	/** Resource Crafter crafts on one trip at most. */
	static final int MAX_CRAFTS = 80;
	/** A zone counts as a source of an item when the item's zone score (sum of drop / spoil % x monsters; AiData keeps it x100) is at least this. */
	private static final double ZONE_SCORE_MIN = 1.0;
	/** A zone fits the bot's level from this far below to this far above. */
	private static final int ZONE_BELOW = 10;
	private static final int ZONE_ABOVE = 3;

	/**
	 * Core 06.12c (owner quiz 06.12): the bill of materials of a need.
	 * @param leaves the leaves still missing (item -> count)
	 * @param make the intermediates the Resource Crafter makes (item -> count; children before parents)
	 * @param used taken out of the stocks (item -> count)
	 * @param value the leaves at {@link #unitValue}
	 * @param fees the Resource Crafter crafts at the bots' fee
	 */
	record Bom(Map<Integer, Integer> leaves, Map<Integer, Integer> make, Map<Integer, Integer> used, long value, long fees)
	{
	}

	/**
	 * Core 06.12c: the Resource Crafter crafts of a trip.
	 * @param crafts recipe ids, one entry per craft, in order
	 * @param left the stocks after the crafts
	 */
	record Made(List<Integer> crafts, Map<Integer, Integer> left)
	{
	}

	/** The running sums of one {@link #expand}; copied for the trial of an intermediate with a source of its own. */
	private static final class Acc
	{
		final Map<Integer, Integer> leaves = new LinkedHashMap<>();
		final Map<Integer, Integer> make = new LinkedHashMap<>();
		final Map<Integer, Integer> used = new LinkedHashMap<>();
		/** The products over the need returned to the holdings (taken back without counting them as stock). */
		final Map<Integer, Integer> spare = new HashMap<>();
		long value;
		long fees;

		Acc()
		{
		}

		Acc(Acc o)
		{
			set(o);
		}

		void set(Acc o)
		{
			if (o == this)
			{
				return;
			}
			leaves.clear();
			leaves.putAll(o.leaves);
			make.clear();
			make.putAll(o.make);
			used.clear();
			used.putAll(o.used);
			spare.clear();
			spare.putAll(o.spare);
			value = o.value;
			fees = o.fees;
		}
	}

	private AiCraftChain()
	{
	}

	// ---------------------------------------------------------------- the bill of materials

	/**
	 * Core 06.12c (owner quiz 06.12: "down to the base resources"): what the need is made of. Each item is taken from {@code holdings} first;
	 * the rest is crafted by the Resource Crafter (ceil(rest / product count) crafts, the products over the need go back to the holdings) or
	 * is a leaf: no recipe, a shop sells it, {@value #MAX_DEPTH} levels reached, a cycle. With {@code level >= 0}: an intermediate with a
	 * source of its own ({@link #source}) whose tree would need a leaf without a source is a leaf itself.
	 * @param need item -> count
	 * @param holdings the bag + the warehouse - changed: what is taken is gone (one copy for the whole call)
	 * @param level the bot's level for the sources; below 0 - the plain tree (prices)
	 */
	static Bom expand(Map<Integer, Integer> need, Map<Integer, Integer> holdings, int level)
	{
		final Acc acc = new Acc();
		final Set<Integer> stack = new HashSet<>();
		for (Map.Entry<Integer, Integer> e : need.entrySet())
		{
			take(acc, holdings, e.getKey(), e.getValue(), level, 0, stack);
		}
		return new Bom(acc.leaves, ordered(acc.make), acc.used, acc.value, acc.fees);
	}

	private static void take(Acc acc, Map<Integer, Integer> holdings, int item, int n, int level, int depth, Set<Integer> stack)
	{
		if (n <= 0)
		{
			return;
		}
		final int held = Math.max(0, holdings.getOrDefault(item, 0));
		final int fromSpare = Math.min(n, Math.min(held, acc.spare.getOrDefault(item, 0)));
		final int fromStock = Math.min(n - fromSpare, held - fromSpare);
		if ((fromSpare + fromStock) > 0)
		{
			holdings.put(item, held - fromSpare - fromStock);
		}
		if (fromSpare > 0)
		{
			acc.spare.merge(item, -fromSpare, Integer::sum);
		}
		if (fromStock > 0)
		{
			acc.used.merge(item, fromStock, Integer::sum);
		}
		final int rest = n - fromSpare - fromStock;
		if (rest <= 0)
		{
			return;
		}
		final AiData.Recipe r = (depth < MAX_DEPTH) && !stack.contains(item) && !shopSells(item) ? resourceRecipe(item) : null;
		if ((r == null) || (r.count() <= 0))
		{
			leaf(acc, item, rest);
			return;
		}
		if ((level >= 0) && (source(item, level) != null))
		{
			// The intermediate has a source of its own: its tree is tried on copies and dropped if it needs an item without a source.
			final Acc trial = new Acc(acc);
			final Map<Integer, Integer> trialHeld = new HashMap<>(holdings);
			craft(trial, trialHeld, item, rest, r, level, depth, stack);
			if (blocked(acc, trial, level))
			{
				leaf(acc, item, rest);
				return;
			}
			acc.set(trial);
			holdings.clear();
			holdings.putAll(trialHeld);
			return;
		}
		craft(acc, holdings, item, rest, r, level, depth, stack);
	}

	private static void craft(Acc acc, Map<Integer, Integer> holdings, int item, int rest, AiData.Recipe r, int level, int depth, Set<Integer> stack)
	{
		final int crafts = (rest + r.count() - 1) / r.count();
		stack.add(item);
		for (int[] ing : r.ingredients())
		{
			take(acc, holdings, ing[0], (int) Math.min(Integer.MAX_VALUE, (long) ing[1] * crafts), level, depth + 1, stack);
		}
		stack.remove(item);
		acc.make.merge(item, crafts * r.count(), Integer::sum);
		acc.fees += (long) crafts * AiSocial.botCraftFee(r.fee());
		final int extra = (crafts * r.count()) - rest;
		if (extra > 0)
		{
			holdings.merge(item, extra, Integer::sum);
			acc.spare.merge(item, extra, Integer::sum);
		}
	}

	private static void leaf(Acc acc, int item, int n)
	{
		acc.leaves.merge(item, n, Integer::sum);
		acc.value += (long) n * unitValue(item);
	}

	/** The trial added a leaf without a source at this level. */
	private static boolean blocked(Acc before, Acc after, int level)
	{
		for (Map.Entry<Integer, Integer> e : after.leaves.entrySet())
		{
			if ((e.getValue() > before.leaves.getOrDefault(e.getKey(), 0)) && (source(e.getKey(), level) == null))
			{
				return true;
			}
		}
		return false;
	}

	/** The intermediates, children before parents (by the height of their chain; the order of the need kept within a height). */
	private static Map<Integer, Integer> ordered(Map<Integer, Integer> make)
	{
		final List<Map.Entry<Integer, Integer>> list = new ArrayList<>(make.entrySet());
		final Map<Integer, Integer> heights = new HashMap<>();
		for (Map.Entry<Integer, Integer> e : list)
		{
			heights.put(e.getKey(), height(e.getKey(), 0));
		}
		list.sort((a, b) -> Integer.compare(heights.get(a.getKey()), heights.get(b.getKey())));
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		for (Map.Entry<Integer, Integer> e : list)
		{
			out.put(e.getKey(), e.getValue());
		}
		return out;
	}

	/** Core 06.12c: the Resource Crafter crafts of a bill of materials - ceil(count / product count) of every intermediate's recipe. */
	static int crafts(Bom bom)
	{
		long n = 0;
		for (Map.Entry<Integer, Integer> e : bom.make().entrySet())
		{
			final AiData.Recipe r = resourceRecipe(e.getKey());
			if ((r != null) && (r.count() > 0))
			{
				n += (e.getValue() + r.count() - 1) / r.count();
			}
		}
		return (int) Math.min(Integer.MAX_VALUE, n);
	}

	/**
	 * Core 06.12c: the Resource Crafter fees one trip may pay - a quarter of the adena of the bag and the bank (the bank is the gear fund:
	 * AiTrip WAREHOUSE_OUT takes the fees over the bag out of it), not below 0, at most Integer.MAX_VALUE.
	 */
	static int tripBudget(long adena, long bank)
	{
		final long a = Math.max(0, adena);
		final long b = Math.max(0, bank);
		final long sum = a > (Long.MAX_VALUE - b) ? Long.MAX_VALUE : a + b;
		return (int) Math.min(Integer.MAX_VALUE, sum / 4);
	}

	/** Recipe levels under the item (0 - a leaf). */
	static int height(int itemId, int depth)
	{
		final AiData.Recipe r = depth < MAX_DEPTH ? resourceRecipe(itemId) : null;
		if (r == null)
		{
			return 0;
		}
		int h = 0;
		for (int[] ing : r.ingredients())
		{
			h = Math.max(h, height(ing[0], depth + 1));
		}
		return h + 1;
	}

	/** The ingredients of {@code times} crafts of a recipe (item -> count). */
	static Map<Integer, Integer> needOf(AiData.Recipe r, int times)
	{
		final Map<Integer, Integer> need = new LinkedHashMap<>();
		for (int[] ing : r.ingredients())
		{
			need.merge(ing[0], (int) Math.min(Integer.MAX_VALUE, (long) ing[1] * times), Integer::sum);
		}
		return need;
	}

	/** A new copy of the bot's stocks: the bag + the warehouse (item -> count). */
	static Map<Integer, Integer> holdings(AiBrain.Snapshot s)
	{
		final Map<Integer, Integer> out = new HashMap<>(s.bag());
		s.wh().forEach((k, v) -> out.merge(k, v, Integer::sum));
		return out;
	}

	// ---------------------------------------------------------------- the crafts of a trip

	/**
	 * Core 06.12c: the Resource Crafter crafts of a trip - the intermediates of {@code want} in its order (the goal first, then the plan),
	 * from the stocks, each with its missing intermediates first ({@value #MAX_DEPTH} levels); an item without the raw materials or the fee
	 * is skipped, the next one is tried. At most {@value #MAX_CRAFTS} crafts.
	 * @param want item -> count
	 * @param counts the bag + the warehouse (not changed)
	 * @param budget adena for the fees
	 */
	static Made make(Map<Integer, Integer> want, Map<Integer, Integer> counts, int budget)
	{
		final List<Integer> crafts = new ArrayList<>();
		final Map<Integer, Integer> left = new HashMap<>(counts);
		int money = budget;
		for (Map.Entry<Integer, Integer> e : want.entrySet())
		{
			final AiData.Recipe r = resourceRecipe(e.getKey());
			if ((r == null) || (r.count() <= 0))
			{
				continue;
			}
			int got = 0;
			while ((got < e.getValue()) && (crafts.size() < MAX_CRAFTS))
			{
				final List<Integer> trial = new ArrayList<>();
				final Map<Integer, Integer> trialLeft = new HashMap<>(left);
				final int[] trialMoney =
				{
					money
				};
				if (!makeOnce(r, trialLeft, trial, trialMoney, 0))
				{
					break;
				}
				crafts.addAll(trial);
				left.clear();
				left.putAll(trialLeft);
				money = trialMoney[0];
				got += r.count();
			}
		}
		return new Made(crafts, left);
	}

	/**
	 * Core 06.12c: the stocks after the crafts of a trip, played in their order on a copy - a recipe with all its ingredients takes them and
	 * gives its product x count; a recipe without them or unknown is skipped (the crafter would not make it either). The success rate is not
	 * rolled.
	 * @param recipes recipe ids in the order of the trip (AiTrip CRAFT)
	 * @param counts the stocks before (not changed)
	 * @return the stocks after the crafts
	 */
	static Map<Integer, Integer> afterCrafts(List<Integer> recipes, Map<Integer, Integer> counts)
	{
		final Map<Integer, Integer> left = new HashMap<>(counts);
		for (int id : recipes)
		{
			final AiData.Recipe r = AiData.getRecipe(id);
			if (r == null)
			{
				continue;
			}
			boolean all = true;
			for (int[] ing : r.ingredients())
			{
				all &= left.getOrDefault(ing[0], 0) >= ing[1];
			}
			if (!all)
			{
				continue;
			}
			for (int[] ing : r.ingredients())
			{
				left.merge(ing[0], -ing[1], Integer::sum);
			}
			left.merge(r.product(), r.count(), Integer::sum);
		}
		return left;
	}

	/** One craft of r, first crafting its missing intermediates (the levels of {@link #expand}; a shop item is bought, not crafted). */
	private static boolean makeOnce(AiData.Recipe r, Map<Integer, Integer> left, List<Integer> crafts, int[] money, int depth)
	{
		if ((depth >= MAX_DEPTH) || (AiSocial.botCraftFee(r.fee()) > money[0]))
		{
			return false;
		}
		for (int[] ing : r.ingredients())
		{
			while (left.getOrDefault(ing[0], 0) < ing[1])
			{
				final AiData.Recipe sub = shopSells(ing[0]) ? null : resourceRecipe(ing[0]);
				if ((sub == null) || (sub.count() <= 0) || !makeOnce(sub, left, crafts, money, depth + 1))
				{
					return false;
				}
			}
			left.merge(ing[0], -ing[1], Integer::sum);
		}
		money[0] -= AiSocial.botCraftFee(r.fee());
		crafts.add(r.id());
		left.merge(r.product(), r.count(), Integer::sum);
		return true;
	}

	/** Resource Crafter recipe that makes this material, or {@code null}. */
	static AiData.Recipe resourceRecipe(int itemId)
	{
		final AiData.Crafter c = AiData.getCrafter(RESOURCE_CRAFTER);
		if (c != null)
		{
			for (List<Integer> page : c.pages())
			{
				for (int id : page)
				{
					final AiData.Recipe r = AiData.getRecipe(id);
					if ((r != null) && (r.product() == itemId))
					{
						return r;
					}
				}
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- the prices

	/** Reference value of one unit (trade goods value, the merchant's price, or 1000). */
	static int unitValue(int itemId)
	{
		final AiData.Good good = AiData.getGood(itemId);
		if ((good != null) && (good.value() > 0))
		{
			return good.value();
		}
		final AiData.Supply sup = AiData.getSupply(itemId);
		return sup != null ? Math.max(1, sup.price()) : 1000;
	}

	/**
	 * Core 06.12c (owner quiz 06.12: "a ready intermediate on the Market only if it is not dearer than its leaves and the fee"): one unit
	 * through the chain - (the leaves at {@link #unitValue} + the Resource Crafter fees) / the product count; {@link #unitValue} without a
	 * recipe.
	 */
	static long unitCost(int itemId)
	{
		final AiData.Recipe r = resourceRecipe(itemId);
		if ((r == null) || (r.count() <= 0))
		{
			return unitValue(itemId);
		}
		final Bom bom = expand(Map.of(itemId, r.count()), new HashMap<>(), -1);
		return (bom.value() + bom.fees()) / r.count();
	}

	/**
	 * Core 14.11: is the goal ready to be crafted on a trip - Core 06.12c: its recipe through the chain from the bag + the warehouse, every
	 * leaf sold by a merchant / the GM shop, and the adena (bag + bank) pays for the leaves, the Resource Crafter fees and the bot's fee?
	 * Core 06.12c: "ready" only when one trip makes the whole chain - at most {@value #MAX_CRAFTS} Resource Crafter crafts ({@link #crafts}) and
	 * their fees within {@link #tripBudget}; a longer chain is made by the Resource Crafter on the ordinary trips (AiTrip WAREHOUSE_OUT,
	 * {@link #make} of the plan) until the rest fits one trip.
	 * @return the adena the craft needs in hand (shop items + fees), or -1 if not ready
	 */
	static int readyCost(AiBrain.Snapshot s, AiBrain.Wish wish)
	{
		final long cost = goalCost(s, wish);
		return (cost >= 0) && (cost <= freeMoney(s)) ? (int) cost : -1;
	}

	/** ADR-1008: the adena the craft of the goal lacks when everything else of it is there or sold in a shop; 0 - it lacks none, or not only adena. */
	static long shortfall(AiBrain.Snapshot s, AiBrain.Wish wish)
	{
		return Math.max(0, goalCost(s, wish) - freeMoney(s));
	}

	private static long freeMoney(AiBrain.Snapshot s)
	{
		return ((long) s.adena() + s.wh().getOrDefault(57, 0)) - s.travelReserve();
	}

	/** What the craft of the goal costs now (shop items + fees), -1 - not everything is there or sold in a shop. */
	private static long goalCost(AiBrain.Snapshot s, AiBrain.Wish wish)
	{
		final AiData.Recipe r = wish.recipe() > 0 ? AiData.getRecipe(wish.recipe()) : null;
		if (r == null)
		{
			return -1;
		}
		final Bom bom = expand(needOf(r, 1), holdings(s), -1);
		if ((crafts(bom) > MAX_CRAFTS) || (bom.fees() > tripBudget(s.adena(), s.wh().getOrDefault(57, 0))))
		{
			return -1; // Core 06.12c: the chain is longer than one trip - the Resource Crafter makes it on the ordinary trips first.
		}
		long cost = AiSocial.botCraftFee(r.fee()) + bom.fees();
		for (Map.Entry<Integer, Integer> e : bom.leaves().entrySet())
		{
			final int unit = leafPrice(e.getKey());
			if (unit < 0)
			{
				return -1;
			}
			cost += (long) unit * e.getValue();
		}
		return cost;
	}

	/**
	 * Core 06.12c (owner quiz 06.12: "keep the raw materials for your own plan"): what the bot may sell of what it holds - nothing of
	 * {@code keepWhole}, of the rest what is over {@code plan}.
	 * @param held item -> count (the bag not worn + the warehouse)
	 * @param keepWhole kept whole (the goal's ingredients, the recipe, the stock)
	 * @param plan item -> count the bot's plan takes from the stocks (AiBrain.Wish.plan)
	 * @return item -> count over the plan (only positive)
	 */
	static Map<Integer, Integer> surplus(Map<Integer, Integer> held, Set<Integer> keepWhole, Map<Integer, Integer> plan)
	{
		final Map<Integer, Integer> out = new HashMap<>();
		for (Map.Entry<Integer, Integer> e : held.entrySet())
		{
			if (keepWhole.contains(e.getKey()))
			{
				continue;
			}
			final int over = e.getValue() - plan.getOrDefault(e.getKey(), 0);
			if (over > 0)
			{
				out.put(e.getKey(), over);
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- where

	/** T1 (owner 14.12): a merchant or the open GM shop sells it now (a closed GM shop is no seller). */
	private static boolean shopSells(int itemId)
	{
		return leafPrice(itemId) >= 0;
	}

	/**
	 * T1 (owner 14.12): what one piece of a leaf costs a bot in a shop now - the bot price of the reference one (supplies.json; 0 is a legal
	 * price) when a merchant or the open GM shop sells it (AiGmShop.sellers); S (owner quiz 14.12): else, while the GM shop is closed, the
	 * Luxury Shop's price of the counter (AiTraders.counterPrice - the crystals D - S); -1 - nobody sells it now. The same sellers and prices
	 * AiTrip CRAFT_BUY buys the goal's leaves at (AiShotKit.sellsAt / goalPrice).
	 */
	private static int leafPrice(int itemId)
	{
		final AiData.Supply sup = AiData.getSupply(itemId);
		final int shop = (sup != null) && !AiGmShop.sellers(itemId, sup.sellers()).isEmpty() ? AiBrain.botPrice(itemId, sup.price()) : -1;
		return (shop < 0) && (sup != null) && !AiGmShop.open() ? AiTraders.counterPrice(itemId) : shop;
	}

	/**
	 * Where a bot of this level gets the item now, in words for the log, or {@code null} (no source yet): a merchant / the GM shop, a resource
	 * quest of its level, a zone of its level where it drops or is spoiled, another bot's surplus. Core 06.12c: no "Resource Crafter" - an
	 * intermediate is judged by its leaves ({@link #expand}). ADR-0101 (owner quiz 23.12: "no source" of the crystals C while the Luxury Shop
	 * sells them): the same sellers as {@link #leafPrice} - while the GM shop is closed, the Luxury Shop's counter with a price ("luxury").
	 */
	static String source(int itemId, int level)
	{
		final AiData.Supply sup = AiData.getSupply(itemId);
		final List<Integer> sellers = sup == null ? List.of() : AiGmShop.sellers(itemId, sup.sellers()); // G1a: a closed GM shop is no seller.
		if (!sellers.isEmpty())
		{
			return sellers.contains(AiGmShop.NPC_ID) ? "GM shop" : "shop";
		}
		if ((sup != null) && !AiGmShop.open() && (AiTraders.counterPrice(itemId) > 0))
		{
			return "luxury"; // ADR-0101: the leaf leafPrice prices at the Luxury Shop (AiTrip CRAFT_BUY buys it there - AiShotKit.counterSells).
		}
		for (AiData.CraftQuest q : AiData.getCraftQuests())
		{
			final AiQuestPlan.Plan plan = AiQuestPlan.get(q.id());
			if ((plan == null) || (level < plan.min()) || ((plan.max() > 0) && (level > (plan.max() + 5))))
			{
				continue;
			}
			for (AiData.QuestOption o : q.options())
			{
				if (o.item() == itemId)
				{
					return "quest " + q.id();
				}
			}
		}
		final AiData.Good good = AiData.getGood(itemId);
		if (good != null)
		{
			for (int[] z : good.zones())
			{
				final AiData.Zone zone = AiData.getZone(z[0]);
				if ((zone != null) && (z.length > 1) && (z[1] >= (int) (ZONE_SCORE_MIN * 100)) && (zone.lvlMin() <= (level + ZONE_ABOVE)) && (zone.lvlMax() >= (level - ZONE_BELOW)))
				{
					return "zone #" + z[0];
				}
			}
		}
		if (AiMarket.offered(itemId) > 0)
		{
			return "bots";
		}
		return null;
	}

	static String names(Collection<Integer> ids)
	{
		final List<String> out = new ArrayList<>();
		for (int id : ids)
		{
			final AiData.Good g = AiData.getGood(id);
			out.add(g != null ? g.name() : String.valueOf(id));
		}
		return String.join(", ", out);
	}
}
