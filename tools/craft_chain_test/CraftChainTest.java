package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Core 06.12c harness (no game): the Resource Crafter chain (AiCraftChain - expand, make, unitCost, source, surplus) and the jewels by the
 * means (AiCraft.jewelTarget, candidates, wish; AiBrain.score of the epics; AiSignsTrade.sealedOf of the S jewels) - on the real kb\*.json
 * (data/aibots/kb of the run folder) and the Mammon multisells (data/multisell: 311262504-311262507).
 */
public class CraftChainTest
{
	static int ok;
	static int bad;
	static final int B = 3;
	static final int A = 4;
	static final int S = 5;
	static final List<String> ROLES = List.of("NUKER", "HEALER", "SUMMONER", "BUFFER", "WARRIOR", "TANK", "ARCHER", "DAGGER");

	static void check(boolean cond, String what)
	{
		if (cond)
		{
			ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("  FAIL " + what);
		}
	}

	static AiBrain.Profile profile(String role)
	{
		final Map<String, Object[]> r = Map.of( //
			"NUKER", new Object[] { List.of("MAGIC"), "MAGIC", false, true }, //
			"HEALER", new Object[] { List.of("MAGIC"), "MAGIC", false, true }, //
			"SUMMONER", new Object[] { List.of("MAGIC"), "MAGIC", false, true }, //
			"BUFFER", new Object[] { List.of("MAGIC"), "MAGIC", false, true }, //
			"WARRIOR", new Object[] { List.of("SWORD2H", "BLUNT2H", "POLE"), "HEAVY", false, false }, //
			"TANK", new Object[] { List.of("SWORD1H", "BLUNT1H"), "HEAVY", true, false }, //
			"ARCHER", new Object[] { List.of("BOW"), "LIGHT", false, false }, //
			"DAGGER", new Object[] { List.of("DAGGER"), "LIGHT", false, false });
		final Object[] o = r.get(role);
		@SuppressWarnings("unchecked")
		final List<String> w = (List<String>) o[0];
		return new AiBrain.Profile(w, (String) o[1], (Boolean) o[2], (Boolean) o[3], role);
	}

	/** Worn scores for these items (a full chest also fills the legs; the 2nd ear / finger the next free place). */
	static long[] wear(AiBrain.Profile p, int level, List<Integer> ids)
	{
		final long[] worn = new long[AiBrain.SLOTS.length];
		for (int id : ids)
		{
			final AiData.Gear g = AiData.getGear(id);
			if (g == null)
			{
				continue;
			}
			for (int i = 0; i < AiBrain.SLOTS.length; i++)
			{
				if (AiBrain.SLOTS[i].equals(g.slot()) && (worn[i] == 0))
				{
					worn[i] = Math.max(1, AiBrain.score(g, p, level));
					if (g.slot().equals("chest") && g.full())
					{
						worn[2] = worn[i];
					}
					break;
				}
			}
		}
		return worn;
	}

	/** The set 1 armor, the best weapon and the shield of a role's plan of a grade (no jewels). */
	static List<Integer> kit(String role, int grade)
	{
		final AiData.GearPlan plan = AiData.gearPlan(role, grade);
		final List<Integer> out = new ArrayList<>(plan.set1());
		if (!plan.weapons().isEmpty())
		{
			out.add(plan.weapons().get(0));
		}
		if (!plan.shields().isEmpty() && role.equals("TANK"))
		{
			out.add(plan.shields().get(0));
		}
		return out;
	}

	static AiBrain.Snapshot snap(String role, int level, List<Integer> worn, int adena, Map<Integer, Integer> bag, Map<Integer, Integer> wh)
	{
		final AiBrain.Profile p = profile(role);
		return new AiBrain.Snapshot(level, p, adena, bag, wh, wear(p, level, worn), 0, false, 0, 0, 0, false, 0, 0, 0, 0);
	}

	static boolean jewel(String slot)
	{
		return slot.equals("neck") || slot.equals("ear") || slot.equals("finger");
	}

	static String name(int id)
	{
		final AiData.Good g = AiData.getGood(id);
		final AiData.Gear gear = AiData.getGear(id);
		return (g != null ? g.name() : gear != null ? gear.name() : "?") + " " + id;
	}

	/** All products of the Resource Crafter (item -> recipe). */
	static Map<Integer, AiData.Recipe> products()
	{
		final Map<Integer, AiData.Recipe> out = new LinkedHashMap<>();
		for (List<Integer> page : AiData.getCrafter(AiCraftChain.RESOURCE_CRAFTER).pages())
		{
			for (int id : page)
			{
				final AiData.Recipe r = AiData.getRecipe(id);
				if (r != null)
				{
					out.put(r.product(), r);
				}
			}
		}
		return out;
	}

	/** The real depth of an item's chain without a limit; -1 = a cycle. */
	static int realDepth(int item, Map<Integer, AiData.Recipe> prod, Set<Integer> stack)
	{
		final AiData.Recipe r = prod.get(item);
		if (r == null)
		{
			return 0;
		}
		if (!stack.add(item))
		{
			return -1;
		}
		int d = 0;
		for (int[] ing : r.ingredients())
		{
			final int sub = realDepth(ing[0], prod, stack);
			if (sub < 0)
			{
				return -1;
			}
			d = Math.max(d, sub);
		}
		stack.remove(item);
		return d + 1;
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			AiData.loadKb();
			final Map<Integer, AiData.Recipe> prod = products();

			System.out.println("C1 every Resource Crafter product expands to leaves without a recipe; depth, cycles");
			int maxDepth = 0;
			boolean cycle = false;
			for (Map.Entry<Integer, AiData.Recipe> e : prod.entrySet())
			{
				final int d = realDepth(e.getKey(), prod, new HashSet<>());
				cycle |= d < 0;
				maxDepth = Math.max(maxDepth, d);
				final AiCraftChain.Bom bom = AiCraftChain.expand(Map.of(e.getKey(), e.getValue().count()), new HashMap<>(), -1);
				boolean leavesOk = !bom.leaves().isEmpty() && bom.make().containsKey(e.getKey());
				for (int leaf : bom.leaves().keySet())
				{
					leavesOk &= AiCraftChain.resourceRecipe(leaf) == null;
				}
				// Children before parents.
				final List<Integer> order = new ArrayList<>(bom.make().keySet());
				boolean orderOk = true;
				for (int i = 0; i < order.size(); i++)
				{
					for (int[] ing : prod.get(order.get(i)).ingredients())
					{
						final int at = order.indexOf(ing[0]);
						orderOk &= (at < 0) || (at < i);
					}
				}
				check(leavesOk && orderOk, name(e.getKey()) + ": depth " + d + ", " + bom.leaves().size() + " leaves, " + bom.make().size() + " intermediates (children first)");
			}
			System.out.println("     real max depth " + maxDepth + ", MAX_DEPTH " + AiCraftChain.MAX_DEPTH + ", products " + prod.size());
			check(!cycle, "no cycles in the Resource Crafter recipes");
			check((maxDepth > 0) && (maxDepth <= AiCraftChain.MAX_DEPTH), "the real depth " + maxDepth + " <= MAX_DEPTH " + AiCraftChain.MAX_DEPTH + " (no chain cut)");

			System.out.println("C2 what expand says to hoard, make crafts");
			int c2 = 0;
			for (Map.Entry<Integer, AiData.Recipe> e : prod.entrySet())
			{
				final int x = e.getKey();
				final int n = e.getValue().count();
				final AiCraftChain.Bom bom = AiCraftChain.expand(Map.of(x, n), new HashMap<>(), -1);
				final AiCraftChain.Made made = AiCraftChain.make(Map.of(x, n), new HashMap<>(bom.leaves()), Integer.MAX_VALUE);
				final boolean whole = made.left().getOrDefault(x, 0) >= n;
				boolean noNegative = true;
				for (int v : made.left().values())
				{
					noNegative &= v >= 0;
				}
				if (!whole || !noNegative)
				{
					System.out.println("     " + name(x) + ": crafts " + made.crafts().size() + ", left of it " + made.left().getOrDefault(x, 0) + "/" + n);
				}
				c2 += whole && noNegative ? 1 : 0;
			}
			check(c2 == prod.size(), "make() turns the leaves of expand() into the product: " + c2 + "/" + prod.size());

			System.out.println("C3 unitCost = (leaves + fees) / count >= leaves / count");
			int c3 = 0;
			for (Map.Entry<Integer, AiData.Recipe> e : prod.entrySet())
			{
				final int n = e.getValue().count();
				final AiCraftChain.Bom bom = AiCraftChain.expand(Map.of(e.getKey(), n), new HashMap<>(), -1);
				final long u = AiCraftChain.unitCost(e.getKey());
				c3 += (u == ((bom.value() + bom.fees()) / n)) && (u >= (bom.value() / n)) && (bom.fees() > 0) ? 1 : 0;
			}
			check(c3 == prod.size(), "unitCost of every product: " + c3 + "/" + prod.size());
			final int mithril = prod.keySet().iterator().next();
			System.out.println("     e.g. " + name(mithril) + ": unitValue " + AiCraftChain.unitValue(mithril) + ", unitCost " + AiCraftChain.unitCost(mithril));
			check(AiCraftChain.unitCost(57) == AiCraftChain.unitValue(57), "no recipe: unitCost = unitValue");

			System.out.println("C4 blockers are leaves, never an intermediate (real snapshots, every role, B / A / S)");
			int seen = 0;
			int deep = 0;
			String example = null;
			boolean c4 = true;
			for (String role : ROLES)
			{
				for (Object[] g : new Object[][] { { 56, 2 }, { 61, B }, { 76, A } })
				{
					final AiBrain.Snapshot s = snap(role, (int) g[0], kit(role, (int) g[1]), 1_000_000, new HashMap<>(), new HashMap<>());
					for (AiCraft.Target t : AiCraft.candidates(s, null))
					{
						final Set<Integer> direct = new HashSet<>();
						for (int[] ing : t.recipe().ingredients())
						{
							direct.add(ing[0]);
						}
						for (int b : t.blockers())
						{
							seen++;
							final boolean leafOk = t.missing().containsKey(b) && (AiCraftChain.source(b, s.level()) == null) && !t.make().containsKey(b);
							c4 &= leafOk;
							if (leafOk && !direct.contains(b) && (example == null))
							{
								deep++;
								example = t.name() + " Lv " + s.level() + ": blocker " + name(b) + " under " + t.make().keySet().stream().map(CraftChainTest::name).toList();
							}
							else if (leafOk && !direct.contains(b))
							{
								deep++;
							}
						}
						for (int m : t.make().keySet())
						{
							c4 &= !t.blockers().contains(m) && !t.missing().containsKey(m);
						}
					}
				}
			}
			System.out.println("     blockers seen " + seen + ", under an intermediate " + deep + "; " + example);
			check(c4 && (seen > 0), "every blocker is a missing leaf without a source, no intermediate is a blocker or missing");
			check(deep > 0, "a blocker found under an intermediate (the leaf, not the intermediate): " + example);
			int crafterWord = 0;
			for (int x : prod.keySet())
			{
				for (int lv = 1; lv <= 80; lv += 10)
				{
					crafterWord += "Resource Crafter".equals(AiCraftChain.source(x, lv)) ? 1 : 0;
				}
			}
			check(crafterWord == 0, "source() never says Resource Crafter");

			System.out.println("C5 an intermediate with a source of its own stays a leaf when its tree needs an item without a source");
			int ownLeaf = 0;
			int ownExpanded = 0;
			String ownEx = null;
			boolean c5 = true;
			for (int x : prod.keySet())
			{
				for (int lv = 20; lv <= 80; lv += 4)
				{
					if (AiCraftChain.source(x, lv) == null)
					{
						continue;
					}
					final AiCraftChain.Bom plain = AiCraftChain.expand(Map.of(x, 1), new HashMap<>(), -1);
					boolean blocked = false;
					for (int leaf : plain.leaves().keySet())
					{
						blocked |= AiCraftChain.source(leaf, lv) == null;
					}
					// The inner intermediates with a source of their own become leaves first, so a plain tree with a blocker may still be
					// crafted; the invariant: a leaf only with a blocked plain tree, crafted only with every leaf sourced at this level.
					final AiCraftChain.Bom at = AiCraftChain.expand(Map.of(x, 1), new HashMap<>(), lv);
					final boolean isLeaf = at.leaves().equals(Map.of(x, 1)) && at.make().isEmpty() && (at.fees() == 0);
					if (isLeaf)
					{
						c5 &= blocked;
						ownLeaf++;
						if (ownEx == null)
						{
							ownEx = name(x) + " at Lv " + lv + " (" + AiCraftChain.source(x, lv) + ")";
						}
					}
					else
					{
						boolean sourced = at.make().containsKey(x);
						for (int leaf : at.leaves().keySet())
						{
							sourced &= AiCraftChain.source(leaf, lv) != null;
						}
						c5 &= sourced;
						ownExpanded++;
					}
				}
			}
			System.out.println("     with own source: kept as a leaf " + ownLeaf + " times (e.g. " + ownEx + "), expanded " + ownExpanded);
			check(c5 && (ownLeaf > 0), "own source + a blocked tree = a leaf; own source + a free tree = crafted");

			System.out.println("C6 jewelTarget at Lv 78 (NUKER in A)");
			final AiBrain.Snapshot poor = snap("NUKER", 78, kit("NUKER", A), 0, new HashMap<>(), new HashMap<>());
			final long costA = AiCraft.jewelSetCost(poor, A);
			final long costS = AiCraft.jewelSetCost(poor, S);
			System.out.println("     jewel set cost: A " + costA + ", S " + costS);
			check((costA > 0) && (costS > costA), "S set costs more than A");
			check(AiCraft.jewelTarget(poor, null, -1) == B, "0 adena, 0 bank, income unknown -> B");
			check(AiCraft.jewelTarget(poor, null, 0) == B, "0 adena, 0 bank, income 0 -> B");
			final AiBrain.Snapshot rich = snap("NUKER", 78, kit("NUKER", A), Integer.MAX_VALUE, new HashMap<>(), new HashMap<>(Map.of(57, Integer.MAX_VALUE)));
			check(AiCraft.jewelTarget(rich, null, 1e12) == S, "huge means -> S");
			final long mid = (costA + costS) / 2;
			final AiBrain.Snapshot middle = snap("NUKER", 78, kit("NUKER", A), (int) Math.min(Integer.MAX_VALUE, mid / 2), new HashMap<>(), new HashMap<>(Map.of(57, (int) Math.min(Integer.MAX_VALUE, mid / 4))));
			final double income = (mid - (mid / 2) - (mid / 4)) / (double) AiCraft.MEANS_HOURS;
			check(AiCraft.jewelTarget(middle, null, income) == A, "means " + mid + " between A and S (adena + bank + 10 h of income) -> A");
			check(AiCraft.jewelTarget(middle, null, -1) == (((mid / 2) + (mid / 4)) >= costA ? A : B), "the same without the income (unknown = 0)");
			check(AiCraft.jewelTarget(snap("NUKER", 50, kit("NUKER", 2), Integer.MAX_VALUE, new HashMap<>(), new HashMap<>()), null, 1e12) == 0, "below B (Lv 50) -> 0");

			System.out.println("C7 candidates: every role x B / A / S - no epic, jewels where the plan has a craftable one");
			for (String role : ROLES)
			{
				for (Object[] g : new Object[][] { { 56, 2, B }, { 61, B, A }, { 76, A, S } })
				{
					final AiBrain.Snapshot s = snap(role, (int) g[0], kit(role, (int) g[1]), Integer.MAX_VALUE, new HashMap<>(), new HashMap<>());
					final int jg = AiCraft.jewelTarget(s, null, 1e12);
					final List<AiCraft.Target> t = AiCraft.candidates(s, null, 1e12);
					final boolean noEpic = t.stream().noneMatch(x -> AiGearGift.EPIC.contains(x.item()) || AiGearGift.EPIC.contains(x.crafted()));
					final Set<String> expected = new HashSet<>();
					final AiData.GearPlan plan = AiData.gearPlan(role, jg);
					for (int id : plan == null ? List.<Integer> of() : plan.jewels())
					{
						final AiData.Gear gear = AiData.getGear(id);
						final AiData.Gear sealed = AiCraft.sealedOf(id);
						if ((gear != null) && !AiGearGift.EPIC.contains(id) && (!gear.recipes().isEmpty() || ((sealed != null) && !sealed.recipes().isEmpty())))
						{
							expected.add(gear.slot());
						}
					}
					final Set<String> got = new HashSet<>();
					t.stream().filter(x -> jewel(x.slot())).forEach(x -> got.add(x.slot()));
					final boolean gradeOk = t.stream().filter(x -> jewel(x.slot())).allMatch(x -> AiData.getGear(x.item()).grade() == jg);
					check(noEpic && (jg == (int) g[2]) && got.equals(expected) && gradeOk, role + " Lv " + g[0] + ": jewels " + AiCraft.gradeName(jg) + " " + got + " (plan craftable " + expected + "), no epic");
				}
			}

			System.out.println("C8 pairs: one Majestic Earring worn -> the other ear is still a goal; a spare in the bag -> none");
			final int majestic = 862;
			final List<Integer> wornOne = new ArrayList<>(kit("NUKER", B));
			wornOne.add(majestic);
			final AiBrain.Snapshot one = snap("NUKER", 70, wornOne, Integer.MAX_VALUE, new HashMap<>(), new HashMap<>());
			check(AiCraft.jewelTarget(one, null, 1e12) == A, "Lv 70 rich: jewels A");
			final List<AiCraft.Target> ears = AiCraft.candidates(one, null, 1e12).stream().filter(x -> x.slot().equals("ear")).toList();
			System.out.println("     ear goals: " + ears.stream().map(x -> x.name() + (x.unseal() ? " (Sealed " + x.crafted() + ")" : "")).toList());
			check(ears.stream().anyMatch(x -> x.item() == majestic), "the second ear: Majestic Earring (or its Sealed piece)");
			final AiBrain.Snapshot spare = snap("NUKER", 70, wornOne, Integer.MAX_VALUE, new HashMap<>(Map.of(majestic, 1)), new HashMap<>());
			check(AiCraft.candidates(spare, null, 1e12).stream().noneMatch(x -> x.slot().equals("ear")), "a spare Majestic Earring in the bag: no ear goal");

			System.out.println("C9 Wish.make: the goal's intermediates first; Wish.plan >= what the goal takes from the stocks");
			AiBrain.Snapshot ws = snap("NUKER", 61, kit("NUKER", B), 1_000_000, new HashMap<>(), new HashMap<>());
			AiBrain.Wish w = AiCraft.wish(ws, null, -1);
			AiCraftChain.Bom goal = AiCraftChain.expand(AiCraftChain.needOf(AiData.getRecipe(w.recipe()), 1), AiCraftChain.holdings(ws), ws.level());
			// Half of the goal's leaves and every intermediate of the plan in the warehouse: the plan keeps them by count.
			final Map<Integer, Integer> wh = new HashMap<>();
			goal.leaves().forEach((k, v) -> wh.put(k, Math.max(1, v / 2)));
			w.make().forEach((k, v) -> wh.merge(k, 1, Integer::sum));
			ws = snap("NUKER", 61, kit("NUKER", B), 1_000_000, new HashMap<>(), wh);
			w = AiCraft.wish(ws, null, -1);
			goal = AiCraftChain.expand(AiCraftChain.needOf(AiData.getRecipe(w.recipe()), 1), AiCraftChain.holdings(ws), ws.level());
			System.out.println("     goal " + w.targets() + ": goal make " + goal.make().size() + ", wish make " + w.make().size() + ", goal used " + goal.used().size() + ", plan " + w.plan().size());
			final List<Integer> keys = new ArrayList<>(w.make().keySet());
			final List<Integer> goalKeys = new ArrayList<>(goal.make().keySet());
			check(!goalKeys.isEmpty() && (keys.size() >= goalKeys.size()) && keys.subList(0, goalKeys.size()).equals(goalKeys), "the goal's intermediates first, in their order");
			check(w.make().size() > goal.make().size(), "the plan adds intermediates of other pieces");
			boolean planOk = !goal.used().isEmpty();
			for (Map.Entry<Integer, Integer> e : goal.used().entrySet())
			{
				planOk &= w.plan().getOrDefault(e.getKey(), 0) >= e.getValue();
			}
			check(planOk, "plan >= the goal's used for every item (" + goal.used().size() + " items)");
			check(w.missing().equals(goal.leaves()), "missing = the goal's leaves");
			final AiBrain.Wish empty = new AiBrain.Wish(Map.of(), List.of());
			check(empty.make().isEmpty() && empty.plan().isEmpty() && new AiBrain.Wish(Map.of(), List.of(), 0, 0, Set.of(), Map.of()).plan().isEmpty(), "the old constructors: empty make / plan");

			System.out.println("C10 surplus by count");
			check(AiCraftChain.surplus(Map.of(1, 500), Set.of(), Map.of(1, 300)).equals(Map.of(1, 200)), "held 500, plan 300 -> 200");
			check(AiCraftChain.surplus(Map.of(1, 500), Set.of(1), Map.of(1, 300)).isEmpty(), "kept whole -> 0");
			check(AiCraftChain.surplus(Map.of(1, 500), Set.of(), Map.of()).equals(Map.of(1, 500)), "no plan -> all");
			check(AiCraftChain.surplus(Map.of(1, 200), Set.of(), Map.of(1, 300)).isEmpty(), "held under the plan -> nothing");

			System.out.println("C11 epic jewels: over the Tateossian of their grade, under the next grade");
			final AiBrain.Profile np = profile("NUKER");
			final long antharas = AiBrain.score(AiData.getGear(6656), np, 80);
			final long tateEar = AiBrain.score(AiData.getGear(858), np, 80);
			final long core = AiBrain.score(AiData.getGear(6662), np, 80);
			final long tateRing = AiBrain.score(AiData.getGear(889), np, 80);
			System.out.println("     Antharas " + antharas + ", Tateossian Earring " + tateEar + ", Ring of Core " + core + ", Tateossian Ring " + tateRing);
			check(antharas > tateEar, "Earring of Antharas > Tateossian Earring (S)");
			check(core < tateRing, "Ring of Core (A) < Tateossian Ring (S)");
			check(AiBrain.wornSet(antharas) == 0, "an epic is never taken for a set part (wornSet 0)");

			System.out.println("C13 afterCrafts: the trip's crafts played in order (AiTrip CRAFT_BUY sees the goal's intermediates)");
			// A gear recipe with an intermediate of the deepest chain among its ingredients.
			AiData.Recipe gearR = null;
			int inter = 0;
			int bestH = 0;
			for (AiData.Gear gear : AiData.getAllGear())
			{
				for (int rid : gear.recipes())
				{
					final AiData.Recipe gr = AiData.getRecipe(rid);
					for (int[] ing : gr == null ? new int[0][] : gr.ingredients())
					{
						final int h = AiCraftChain.height(ing[0], 0);
						if (prod.containsKey(ing[0]) && (h > bestH))
						{
							bestH = h;
							gearR = gr;
							inter = ing[0];
						}
					}
				}
			}
			// One craft of the intermediate (a whole need of 3 Craftsman Molds is over the trip's cap of crafts - AiCraftChain.MAX_CRAFTS).
			final int interNeed = prod.get(inter).count();
			final AiCraftChain.Bom chain = AiCraftChain.expand(Map.of(inter, interNeed), new HashMap<>(), -1);
			final Map<Integer, Integer> start = new HashMap<>(chain.leaves());
			final Map<Integer, Integer> startCopy = new HashMap<>(start);
			final AiCraftChain.Made tripMade = AiCraftChain.make(Map.of(inter, interNeed), start, Integer.MAX_VALUE);
			final List<Integer> trip = tripMade.crafts();
			final Map<Integer, Integer> after = AiCraftChain.afterCrafts(trip, start);
			System.out.println("     " + gearR.name() + " needs " + name(inter) + " x" + interNeed + " (chain height " + bestH + "): " + trip.size() + " crafts from " + start.size() + " leaves -> after " + after.getOrDefault(inter, 0));
			check((bestH >= 2) && (after.getOrDefault(inter, 0) >= interNeed) && (start.getOrDefault(inter, 0) == 0), "leaves -> intermediates -> the goal's ingredient is there after");
			boolean eaten = false;
			for (int child : chain.make().keySet())
			{
				if ((child != inter) && (start.getOrDefault(child, 0) == 0))
				{
					eaten |= after.getOrDefault(child, 0) < chain.make().get(child); // Made by an earlier craft, eaten by a later one.
				}
			}
			check(eaten && after.values().stream().allMatch(v -> v >= 0), "a craft eats the product of an earlier craft (no count below 0)");
			check(start.equals(startCopy), "the input is not changed");
			boolean sameAsMake = true;
			for (Map.Entry<Integer, Integer> e : tripMade.left().entrySet())
			{
				sameAsMake &= after.getOrDefault(e.getKey(), 0).intValue() == e.getValue().intValue();
			}
			check(sameAsMake && (trip.size() <= AiCraftChain.MAX_CRAFTS), "played in order, the crafts of make() leave what make() says (" + trip.size() + " crafts)");
			// A recipe without its ingredients (and an unknown id) is skipped, the next ones are made.
			final List<AiData.Recipe> two = new ArrayList<>(prod.values()).subList(0, 2);
			final Map<Integer, Integer> only2 = new HashMap<>();
			for (int[] ing : two.get(1).ingredients())
			{
				only2.merge(ing[0], ing[1], Integer::sum);
			}
			final boolean disjoint = java.util.Arrays.stream(two.get(0).ingredients()).noneMatch(ing -> only2.containsKey(ing[0]));
			final Map<Integer, Integer> skip = AiCraftChain.afterCrafts(List.of(-1, two.get(0).id(), two.get(1).id()), only2);
			System.out.println("     skip " + two.get(0).name() + ", make " + two.get(1).name() + ": " + skip);
			boolean usedUp = true;
			for (int[] ing : two.get(1).ingredients())
			{
				usedUp &= skip.getOrDefault(ing[0], 0) == 0;
			}
			check(disjoint && (skip.getOrDefault(two.get(0).product(), 0) == 0) && (skip.getOrDefault(two.get(1).product(), 0) == two.get(1).count()) && usedUp, "a recipe without its ingredients and an unknown id are skipped, the next one is made");

			System.out.println("C14 one trip: crafts(), tripBudget(), readyCost only when the whole chain fits one trip");
			int ceil = 0;
			for (Map.Entry<Integer, Integer> e : chain.make().entrySet())
			{
				ceil += (int) Math.ceil(e.getValue() / (double) prod.get(e.getKey()).count());
			}
			check((AiCraftChain.crafts(chain) == ceil) && (ceil == trip.size()), "crafts() of the C13 chain = the sum of ceil = " + ceil + " (make: " + trip.size() + ")");
			check(AiCraftChain.tripBudget(0, 0) == 0, "tripBudget 0 -> 0");
			check(AiCraftChain.tripBudget(1_000_000, 3_000_000) == 1_000_000, "tripBudget 1 000 000 + 3 000 000 -> 1 000 000");
			check((AiCraftChain.tripBudget(Long.MAX_VALUE, Long.MAX_VALUE) == Integer.MAX_VALUE) && (AiCraftChain.tripBudget(20_000_000_000L, 0) == Integer.MAX_VALUE), "tripBudget over int -> Integer.MAX_VALUE");
			final AiBrain.Wish goalWish = new AiBrain.Wish(Map.of(), List.of(gearR.name()), gearR.id(), gearR.product(), Set.of());
			final AiCraftChain.Bom full = AiCraftChain.expand(AiCraftChain.needOf(gearR, 1), new HashMap<>(), -1);
			final AiBrain.Snapshot allLeaves = snap("WARRIOR", 61, kit("WARRIOR", 2), Integer.MAX_VALUE, new HashMap<>(), new HashMap<>(full.leaves()));
			System.out.println("     " + gearR.name() + " from the leaves: " + AiCraftChain.crafts(full) + " crafts, fees " + full.fees());
			check((AiCraftChain.crafts(full) > AiCraftChain.MAX_CRAFTS) && (AiCraftChain.readyCost(allLeaves, goalWish) == -1), "every leaf held, money enough, chain > " + AiCraftChain.MAX_CRAFTS + " crafts -> -1");
			// The same goal with its intermediates held but the deepest one (Craftsman Mold, C13): only that is crafted on the trip.
			final Map<Integer, Integer> nearly = new HashMap<>(full.leaves());
			final int interId = inter;
			full.make().forEach((k, v) ->
			{
				if (k != interId)
				{
					nearly.merge(k, v, Integer::sum);
				}
			});
			final AiBrain.Snapshot held = snap("WARRIOR", 61, kit("WARRIOR", 2), Integer.MAX_VALUE, new HashMap<>(), new HashMap<>(nearly));
			final AiCraftChain.Bom rest = AiCraftChain.expand(AiCraftChain.needOf(gearR, 1), AiCraftChain.holdings(held), -1);
			final int restCrafts = AiCraftChain.crafts(rest);
			System.out.println("     with the intermediates held: " + restCrafts + " crafts, fees " + rest.fees() + ", readyCost " + AiCraftChain.readyCost(held, goalWish));
			check((restCrafts > 0) && (restCrafts <= AiCraftChain.MAX_CRAFTS) && (AiCraftChain.readyCost(held, goalWish) >= 0), "intermediates held, chain <= " + AiCraftChain.MAX_CRAFTS + " -> ready (>= 0)");
			final int poorAdena = (int) (rest.fees() - 1);
			final AiBrain.Snapshot poorHeld = snap("WARRIOR", 61, kit("WARRIOR", 2), poorAdena, new HashMap<>(), new HashMap<>(nearly));
			System.out.println("     adena " + poorAdena + " (trip budget " + AiCraftChain.tripBudget(poorAdena, 0) + ", chain fees " + rest.fees() + ", goal fee " + AiSocial.botCraftFee(gearR.fee()) + ")");
			check((AiCraftChain.tripBudget(poorAdena, 0) < rest.fees()) && (AiCraftChain.readyCost(poorHeld, goalWish) == -1), "adena below the chain's fees -> -1");

			System.out.println("C12 the S jewels at the Blacksmith of Mammon (multisell 311262505)");
			check((AiSignsTrade.sealedOf(858) == 6724) && (AiSignsTrade.sealedOf(889) == 6725) && (AiSignsTrade.sealedOf(920) == 6726), "sealedOf 858 / 889 / 920 = 6724 / 6725 / 6726");
			check((AiCraft.sealedOf(858) != null) && (AiCraft.sealedOf(858).id() == 6724), "AiCraft.sealedOf(Tateossian Earring) = Sealed Tateossian Earring");
		}
		catch (Throwable e)
		{
			e.printStackTrace();
			bad++;
		}
		System.out.println(bad == 0 ? "ALL OK, " + ok : "FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
