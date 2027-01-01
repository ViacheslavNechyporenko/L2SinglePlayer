/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1009 (owner quizzes 30.12: spoilers purposely gather what the clan and the Market lack; crafters craft with their own skill; crystals -
 * by breaking gear, "look more actively for what can be broken"): the work of the dwarves.
 * Body file: the core's recipe book of a character (RecipeData) is read here; the craft itself - AiAct.makeByRecipe, the deals - AiBazaar.take.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.data.holders.RecipeHolder;
import org.l2jmobius.gameserver.data.xml.RecipeData;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.recipe.RecipeList;

/**
 * What a dwarf does besides its own gear (ARCHITECTURE 18zzzzm):
 * <ul>
 * <li><b>Gathers</b> ({@link #jobs}) what the goals of the bots of the world lack and nobody offers: recipes and parts before materials;
 * its surplus goes to the Market as ever. A crafter - first what one of the recipes of its book lacks, when somebody wants the thing.</li>
 * <li><b>Crafts itself</b> ({@link #ownCraft}) - no fee, the recipe stays in the book for ever; {@link #tick} makes for sale what its spare
 * materials allow.</li>
 * <li><b>Breaks gear</b> ({@link #buyToBreak}): buys on the Market a piece of the owner's list (ADR-0103) cheaper than its crystals.</li>
 * </ul>
 */
final class AiDwarfWork
{
	static final int CREATE_ITEM = 172;
	/** Milliseconds between two looks at what may be made for sale. */
	static final long MAKE_MS = 10 * 60_000L;
	/** Milliseconds the deficit of the world is kept. */
	static final long DEFICIT_MS = 5 * 60_000L;
	/** Different items offered to one look of AiFarm. */
	static final int OFFERS = 12;
	/** A piece to break costs at most this share of its crystals. */
	static final double BREAK_SHARE = 0.8;
	/** A thing is made for sale only when it is worth this many times its materials, the chance counted. */
	static final double MAKE_GAIN = 1.1;

	private static volatile Map<Integer, Integer> _deficit = Map.of();
	private static volatile long _deficitAt;
	private static final Map<String, Long> NEXT = new ConcurrentHashMap<>();
	/** What a crafter gathers for a recipe of its book: not for sale meanwhile. */
	private static final Map<String, Project> PROJECT = new ConcurrentHashMap<>();

	private AiDwarfWork()
	{
	}

	// ---------------------------------------------------------------- pure rules (harness)

	/** The goals' lacks less what is offered, the most wanted first: recipes, parts, then materials; inside one class - by the value lacking. */
	static Map<Integer, Integer> deficit(List<Map<Integer, Integer>> lacks, java.util.function.IntUnaryOperator offered, java.util.function.IntFunction<String> classOf, java.util.function.IntToLongFunction value)
	{
		final Map<Integer, Integer> sum = new HashMap<>();
		lacks.forEach(m -> m.forEach((id, n) -> sum.merge(id, Math.max(0, n), Integer::sum)));
		final List<Map.Entry<Integer, Integer>> rows = new ArrayList<>();
		sum.forEach((id, n) ->
		{
			final int left = n - offered.applyAsInt(id);
			if ((left > 0) && (rank(classOf.apply(id)) < 3))
			{
				rows.add(Map.entry(id, left));
			}
		});
		rows.sort(Comparator.<Map.Entry<Integer, Integer>> comparingInt(e -> rank(classOf.apply(e.getKey()))).thenComparing(Comparator.comparingLong((Map.Entry<Integer, Integer> e) -> value.applyAsLong(e.getKey()) * e.getValue()).reversed()).thenComparingInt(Map.Entry::getKey));
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		rows.forEach(e -> out.put(e.getKey(), e.getValue()));
		return out;
	}

	/** Crystals and gems come from no monster of this server (npc drop data) - never gathered. */
	static int rank(String cls)
	{
		return cls == null ? 9 : switch (cls)
		{
			case "recipe" -> 0;
			case "part" -> 1;
			case "material", "ore" -> 2;
			default -> 9;
		};
	}

	/** A piece at this price is worth breaking. */
	static boolean worthBreaking(long price, int crystals, long crystalValue)
	{
		return (price > 0) && (crystals > 0) && (price <= (long) (crystals * crystalValue * BREAK_SHARE));
	}

	/** A thing is worth making for sale. */
	static boolean worthMaking(long product, long materials, int ratePct)
	{
		return (product * ratePct / 100.0) >= (materials * MAKE_GAIN);
	}

	// ---------------------------------------------------------------- the gathering

	private static Map<Integer, Integer> deficit()
	{
		final long now = System.currentTimeMillis();
		if ((now - _deficitAt) > DEFICIT_MS)
		{
			_deficitAt = now;
			final List<Map<Integer, Integer>> lacks = new ArrayList<>();
			for (AiBot b : AiBotManager.getInstance().getBots())
			{
				if (b.isSpawned() && !AiClanStock.lab(b.getName()))
				{
					lacks.add(AiMarket.wanted(b.getGoals().getWish()));
				}
			}
			_deficit = deficit(lacks, AiMarket::offered, AiDwarfWork::classOf, AiBazaarBot::value);
		}
		return _deficit;
	}

	private static String classOf(int item)
	{
		final AiData.Good g = AiData.getGood(item);
		return g == null ? null : g.cls();
	}

	/** AiClanWork.jobs: what this dwarf gathers when neither its goal nor its clan has work for it. */
	static Map<Integer, Integer> jobs(AiBot bot, Player p)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		final boolean crafter = crafter(p);
		if (!crafter && !AiSpoilRule.canSpoil(p))
		{
			return out;
		}
		if (crafter)
		{
			project(bot, p).forEach(out::put);
		}
		if (AiSpoilRule.canSpoil(p))
		{
			for (Map.Entry<Integer, Integer> e : deficit().entrySet())
			{
				if (out.size() >= OFFERS)
				{
					break;
				}
				out.putIfAbsent(e.getKey(), Math.min(e.getValue(), AiClanWork.cap(classOf(e.getKey()))));
			}
		}
		return out;
	}

	/** What one craft of a recipe of the book lacks (item -> count, the shop's things too) and all it takes. */
	record Project(int recipeItem, Map<Integer, Integer> lacks, Set<Integer> all)
	{
	}

	/** The recipe of the book whose thing some bot wants now and that lacks the fewest kinds; its farmed lacks go to the hunt. */
	private static Map<Integer, Integer> project(AiBot bot, Player p)
	{
		final Set<Integer> wanted = new HashSet<>();
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			if ((b != bot) && b.isSpawned() && !AiClanStock.lab(b.getName()))
			{
				wanted.add(b.getGoals().getWish().item());
			}
		}
		Project best = null;
		for (RecipeList list : p.getDwarvenRecipeBook())
		{
			if (wanted.contains(list.getItemId()) && (list.getLevel() <= p.getSkillLevel(CREATE_ITEM)))
			{
				final Project now = projectOf(bot, p, list);
				best = (best == null) || (now.lacks().size() < best.lacks().size()) ? now : best;
			}
		}
		if (best == null)
		{
			PROJECT.remove(bot.getName());
			return Map.of();
		}
		PROJECT.put(bot.getName(), best);
		final Map<Integer, Integer> farmed = new LinkedHashMap<>(best.lacks());
		farmed.keySet().removeIf(id -> rank(classOf(id)) >= 3);
		return farmed;
	}

	/** The lacks of one craft over what the bot's own goal of now takes. */
	private static Project projectOf(AiBot bot, Player p, RecipeList list)
	{
		final AiBrain.Wish wish = bot.getGoals().getWish();
		final Map<Integer, Integer> used = AiCraft.bill(bot.getName()).goalUsed();
		final Map<Integer, Integer> lacks = new LinkedHashMap<>();
		final Set<Integer> all = new HashSet<>();
		for (RecipeHolder r : list.getRecipes())
		{
			final int id = r.getItemId();
			all.add(id);
			final int lack = lack(r.getQuantity(), held(p, id), used.getOrDefault(id, 0) + wish.missing().getOrDefault(id, 0));
			if (lack > 0)
			{
				lacks.put(id, lack);
			}
		}
		return new Project(list.getRecipeId(), lacks, all);
	}

	/** Pure (harness): what a craft for others lacks; the own goal's need of the item is served first. */
	static int lack(int quantity, int held, int own)
	{
		return Math.max(0, quantity - (held - own));
	}

	private static int held(Player p, int item)
	{
		return p.getInventory().getInventoryItemCount(item, -1, false) + p.getWarehouse().getInventoryItemCount(item, -1, false);
	}

	private static Project renewed(AiBot bot, Player p)
	{
		final Project old = crafter(p) ? PROJECT.get(bot.getName()) : null;
		final RecipeList list = old == null ? null : RecipeData.getInstance().getRecipeByItemId(old.recipeItem());
		return (list == null) || !p.hasRecipeList(list.getId()) ? null : projectOf(bot, p, list);
	}

	/** AiTrip SHOP: everything of the project is there but the gems / crystals - bought, a third of the purse at most. */
	static Map<Integer, Integer> shopping(AiBot bot, Player p)
	{
		final Project now = renewed(bot, p);
		if ((now == null) || now.lacks().isEmpty())
		{
			return Map.of();
		}
		long cost = 0;
		for (Map.Entry<Integer, Integer> e : now.lacks().entrySet())
		{
			final AiData.Supply sup = AiData.getSupply(e.getKey());
			if ((rank(classOf(e.getKey())) < 3) || (sup == null) || AiGmShop.sellers(sup.itemId(), sup.sellers()).isEmpty())
			{
				return Map.of(); // Still to be farmed, or nobody sells it.
			}
			cost += (long) AiBrain.botPrice(sup.itemId(), sup.price()) * e.getValue();
		}
		return cost <= (p.getAdena() / 3) ? now.lacks() : Map.of();
	}

	/** AiTrip WAREHOUSE_IN: everything of the project is in the bag and the warehouse - takes it out and makes the thing. */
	static void atKeeper(AiBot bot, Player p, Npc keeper)
	{
		final Project now = renewed(bot, p);
		if ((now == null) || !now.lacks().isEmpty())
		{
			return;
		}
		final RecipeList list = RecipeData.getInstance().getRecipeByItemId(now.recipeItem());
		for (RecipeHolder r : list.getRecipes())
		{
			final int out = r.getQuantity() - p.getInventory().getInventoryItemCount(r.getItemId(), -1, false);
			if ((out > 0) && (AiSocial.withdraw(p, r.getItemId(), out, keeper, true) < out))
			{
				return; // No room, no fee: the next trip.
			}
		}
		sold(bot, list, make(bot, p, list));
	}

	private static void sold(AiBot bot, RecipeList list, AiSocial.CraftResult result)
	{
		if (result.performed())
		{
			PROJECT.remove(bot.getName());
		}
		if (result.success())
		{
			AiEconomy.made(AiEconomy.Way.CRAFT, list.getItemId(), 1, bot.getName());
			bot.event("craft", "сделал" + bot.getPersona().g("", "а") + " своими руками " + AiBrain.itemName(list.getItemId()) + " на продажу");
		}
	}

	/** AiBazaarBot.list: the part is gathered for a recipe of the book - not for sale now. */
	static boolean holds(String bot, int item)
	{
		final Project p = PROJECT.get(bot);
		return (p != null) && p.all().contains(item);
	}

	// ---------------------------------------------------------------- the own craft

	static boolean crafter(Player p)
	{
		return (p != null) && (p.getSkillLevel(CREATE_ITEM) > 0);
	}

	/** AiSocial.snapshot: the recipes of the dwarf's book count as recipes held (the scroll is gone once it is learned). */
	static Map<Integer, Integer> withBook(Player p, Map<Integer, Integer> bag)
	{
		if (crafter(p) && AiBotManager.getInstance().isBot(p))
		{
			p.getDwarvenRecipeBook().forEach(r -> bag.merge(r.getRecipeId(), 1, Math::max));
		}
		return bag;
	}

	/**
	 * AiSocial.craft: a bot dwarf makes the thing itself when its Create Item is high enough and the recipe is in its book or bag.
	 * @return the result, or {@code null} - an NPC crafter makes it as ever
	 */
	static AiSocial.CraftResult ownCraft(Player p, AiData.Recipe recipe)
	{
		final AiBot bot = (recipe.recipeItem() > 0) && crafter(p) ? AiBotManager.getInstance().getBot(p.getName()) : null;
		final RecipeList list = bot == null ? null : RecipeData.getInstance().getRecipeByItemId(recipe.recipeItem());
		if ((list == null) || !list.isDwarvenRecipe() || (list.getItemId() != recipe.product()) || (list.getLevel() > p.getSkillLevel(CREATE_ITEM)) || (!p.hasRecipeList(list.getId()) && (p.getInventory().getInventoryItemCount(recipe.recipeItem(), -1) <= 0)))
		{
			return null;
		}
		for (RecipeHolder r : list.getRecipes())
		{
			if (p.getInventory().getInventoryItemCount(r.getItemId(), -1, false) < r.getQuantity())
			{
				return p.hasRecipeList(list.getId()) ? new AiSocial.CraftResult(false, false, "Not enough: " + AiBrain.itemName(r.getItemId()) + ".") : null;
			}
		}
		if (!AiBag.roomFor(p, list.getItemId()) || !p.getInventory().validateWeight(0))
		{
			return new AiSocial.CraftResult(false, false, "Your inventory is full.");
		}
		return make(bot, p, list);
	}

	private static AiSocial.CraftResult make(AiBot bot, Player p, RecipeList list)
	{
		final int probe = list.getRecipes()[0].getItemId();
		final long before = p.getInventory().getInventoryItemCount(probe, -1);
		final long had = p.getInventory().getInventoryItemCount(list.getItemId(), -1);
		final String said = AiAct.makeByRecipe(bot, list.getRecipeId());
		final boolean ok = p.getInventory().getInventoryItemCount(list.getItemId(), -1) > had;
		final boolean tried = ok || (p.getInventory().getInventoryItemCount(probe, -1) < before);
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "CRAFT", "DWARF own craft of " + AiBrain.itemName(list.getItemId()) + " (" + list.getSuccessRate() + "%): " + (ok ? "SUCCESS" : tried ? "FAILED, the materials are lost" : "not made") + " - " + said);
		}
		return new AiSocial.CraftResult(tried, ok, said);
	}

	/** AiBot.tick: every {@value #MAKE_MS} ms a crafter in peace makes one thing for sale out of what lies over its own plan. */
	static void tick(AiBot bot, Player p)
	{
		final long now = System.currentTimeMillis();
		if (!crafter(p) || (NEXT.getOrDefault(bot.getName(), 0L) > now) || p.isInCombat() || p.isDead() || bot.isUnderAttack() || p.isCastingNow() || AiClanStock.lab(bot.getName()))
		{
			return;
		}
		NEXT.put(bot.getName(), now + MAKE_MS);
		final Map<Integer, Integer> spare = AiMarket.surplusOf(bot);
		RecipeList best = null;
		long gain = 0;
		final List<RecipeList> known = new ArrayList<>(p.getDwarvenRecipeBook());
		for (int id : spare.keySet())
		{
			final RecipeList r = "recipe".equals(classOf(id)) ? RecipeData.getInstance().getRecipeByItemId(id) : null;
			if ((r != null) && r.isDwarvenRecipe() && !known.contains(r))
			{
				known.add(r); // A spare scroll of the bag: learned when everything for it is there.
			}
		}
		for (RecipeList list : known)
		{
			long cost = 0;
			boolean ready = (list.getLevel() <= p.getSkillLevel(CREATE_ITEM)) && AiBag.roomFor(p, list.getItemId());
			for (RecipeHolder r : list.getRecipes())
			{
				ready &= Math.min(spare.getOrDefault(r.getItemId(), 0), p.getInventory().getInventoryItemCount(r.getItemId(), -1, false)) >= r.getQuantity();
				cost += AiBazaarBot.value(r.getItemId()) * r.getQuantity();
			}
			final long value = AiBazaarBot.value(list.getItemId());
			if (ready && worthMaking(value, cost, list.getSuccessRate()) && ((value - cost) > gain))
			{
				best = list;
				gain = value - cost;
			}
		}
		if (best != null)
		{
			sold(bot, best, make(bot, p, best));
		}
	}

	// ---------------------------------------------------------------- the crystals

	/** AiBazaarBot.tick: buys one piece it may break that costs less than its crystals; AiCrystal breaks it as its own. @return bought */
	static boolean buyToBreak(AiBot bot, Player p, long budget)
	{
		final int level = AiSocial.crystallizeLevel(p);
		if ((level <= 0) || (AiBag.freeSlots(p) < AiBag.ROOM_BUY))
		{
			return false;
		}
		AiBazaar.Lot best = null;
		int line = -1;
		long gain = 0;
		for (AiBazaar.Lot lot : new ArrayList<>(AiBazaar.lotsFor(bot.getName())))
		{
			if ((lot.kind != AiBazaar.Kind.SELL) || (lot.ownerId == p.getObjectId()) || !lot.visibleTo(p.getName()) || !lot.items.isEmpty() || (!lot.perUnit && (lot.lines.size() != 1)))
			{
				continue;
			}
			final int[] avail = AiBazaar.available(lot);
			for (int i = 0; (i < lot.lines.size()) && (i < avail.length); i++)
			{
				final AiBazaar.Line l = lot.lines.get(i);
				final AiData.Gear g = AiData.getGear(l.itemId);
				if ((g == null) || (avail[i] <= 0) || !l.unitItems.isEmpty() || (l.augment != 0) || (g.grade() > level) || (AiCrystal.refusal(AiCrystal.baseOf(l.itemId), g.grade(), AiCrystal.config()) != null))
				{
					continue;
				}
				final ItemTemplate t = org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(l.itemId);
				final long price = lot.perUnit ? l.unitAdena : lot.adena;
				final long unit = t == null ? 0 : AiBazaar.gmWorth(t.getCrystalItemId(), 0, AiBazaarBot.value(t.getCrystalItemId()));
				if ((t != null) && t.isCrystallizable() && (price <= budget) && worthBreaking(price, t.getCrystalCount(), unit) && (((t.getCrystalCount() * unit) - price) > gain))
				{
					best = lot;
					line = i;
					gain = (t.getCrystalCount() * unit) - price;
				}
			}
		}
		if (best == null)
		{
			return false;
		}
		final int item = best.lines.get(line).itemId;
		final String owner = best.owner;
		final int[] q = new int[best.lines.size()];
		q[line] = 1;
		final AiBazaar.Result r = AiBazaar.take(p, best.id, q);
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "CRAFT", "DWARF buys " + AiBrain.itemName(item) + " of " + owner + " to break (gain " + gain + "): " + r.text());
		}
		if (r.ok())
		{
			bot.event("market", "купил" + bot.getPersona().g("", "а") + " у " + owner + " " + AiBrain.itemName(item) + " - разобью на кристаллы");
			AiCrystal.breakOwn(bot, p, bot.getGoals().getWish().items()); // At once: the next look would post it for sale.
		}
		return r.ok();
	}
}
