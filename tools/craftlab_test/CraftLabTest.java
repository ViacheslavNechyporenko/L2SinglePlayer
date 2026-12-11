package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Core 26.11b harness (no game): AiCraft's set-by-set grade, the chosen set, the S stock from 70, the priority journal, the lab's names -
 * on the real kb\*.json (data/aibots/kb of the run folder; class_gear.json with Tallum first for healers).
 */
public class CraftLabTest
{
	static int ok;
	static int bad;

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

	/** Worn scores for these items (a full chest also fills the legs). */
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
			int si = -1;
			for (int i = 0; i < AiBrain.SLOTS.length; i++)
			{
				if (AiBrain.SLOTS[i].equals(g.slot()) && (worn[i] == 0))
				{
					si = i;
					break;
				}
			}
			if (si >= 0)
			{
				worn[si] = Math.max(1, AiBrain.score(g, p, level));
				if (g.slot().equals("chest") && g.full())
				{
					worn[2] = worn[si];
				}
			}
		}
		return worn;
	}

	static List<Integer> kit(String role, int grade, boolean weapon, boolean set2)
	{
		final AiData.GearPlan plan = AiData.gearPlan(role, grade);
		final List<Integer> out = new ArrayList<>(set2 ? plan.set2() : plan.set1());
		if (weapon && !plan.weapons().isEmpty())
		{
			out.add(plan.weapons().get(0));
		}
		if (!plan.shields().isEmpty() && role.equals("TANK"))
		{
			out.add(plan.shields().get(0));
		}
		return out;
	}

	static AiBrain.Snapshot snap(String role, int level, List<Integer> worn, Map<Integer, Integer> wh)
	{
		final AiBrain.Profile p = profile(role);
		return new AiBrain.Snapshot(level, p, 1_000_000, new HashMap<>(), wh, wear(p, level, worn), 0, false, 0, 0, 0, false, 0, 0, 0, 0);
	}

	/** Core 06.12c: the jewels have their own grade (AiCraft.jewelTarget - by the means) and are no set part: checked in CraftChainTest. */
	static boolean jewel(String slot)
	{
		return slot.equals("neck") || slot.equals("ear") || slot.equals("finger");
	}

	/** The grades of the armor / weapon / shield candidates (the jewels apart - Core 06.12c). */
	static Set<Integer> grades(List<AiCraft.Target> t)
	{
		final Set<Integer> g = new HashSet<>();
		for (AiCraft.Target x : t)
		{
			if (!jewel(AiData.getGear(x.item()).slot()))
			{
				g.add(AiData.getGear(x.item()).grade());
			}
		}
		return g;
	}

	static boolean armorFrom(List<AiCraft.Target> t, Set<Integer> set)
	{
		for (AiCraft.Target x : t)
		{
			final String slot = AiData.getGear(x.item()).slot();
			if (!slot.equals("weapon") && !slot.equals("shield") && !jewel(slot) && !set.contains(x.item()))
			{
				System.out.println("     not of the set: " + x.name());
				return false;
			}
		}
		return true;
	}

	static String names(List<AiCraft.Target> t)
	{
		final List<String> n = new ArrayList<>();
		for (AiCraft.Target x : t)
		{
			n.add(x.name() + (x.unseal() ? "*" : ""));
		}
		return String.join(", ", n);
	}

	@SuppressWarnings("unchecked")
	static String[] last(String bot) throws Exception
	{
		final java.lang.reflect.Field f = AiCraft.class.getDeclaredField("LAST");
		f.setAccessible(true);
		return ((Map<String, String[]>) f.get(null)).get(bot);
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			AiData.loadKb();
			final int B = 3, A = 4, S = 5;
			final List<Integer> cN = kit("NUKER", 2, true, false);
			final List<Integer> bN = kit("NUKER", B, true, false);
			final List<Integer> aN = kit("NUKER", A, true, false);

			System.out.println("T1 NUKER Lv56 in full C -> B, Avadon set");
			AiBrain.Snapshot s = snap("NUKER", 56, cN, Map.of());
			List<AiCraft.Target> t = AiCraft.candidates(s, null);
			System.out.println("     " + names(t));
			check(AiCraft.craftGrade(s) == B, "craft grade B");
			check(!t.isEmpty() && grades(t).equals(Set.of(B)), "all candidates B");
			check(armorFrom(t, AiData.gearPlan("NUKER", B).set1()), "armor from set 1 " + AiData.gearPlan("NUKER", B).set1Name());

			System.out.println("T2 NUKER Lv61, B robe + B weapon, the rest C -> armor B (finish the set), weapon A (26.11c)");
			final List<Integer> partB = new ArrayList<>(cN);
			final AiData.GearPlan pb = AiData.gearPlan("NUKER", B);
			partB.removeIf(id -> AiData.getGear(id).slot().equals("chest") || AiData.getGear(id).slot().equals("weapon"));
			for (int id : pb.set1())
			{
				if (AiData.getGear(id).slot().equals("chest"))
				{
					partB.add(id);
				}
			}
			partB.add(pb.weapons().get(0));
			s = snap("NUKER", 61, partB, Map.of());
			t = AiCraft.candidates(s, null);
			System.out.println("     set grade " + AiCraft.setGrade(s) + ": " + names(t));
			check(AiCraft.craftGrade(s) == B, "B path: craft grade B at 61 with an incomplete B set");
			check((AiCraft.armorTarget(s, null) == B) && (AiCraft.weaponTarget(s, null) == A), "armor B (B pieces held), weapon A");
			check(t.stream().noneMatch(x -> AiData.getGear(x.item()).slot().equals("chest")), "no chest (done)");
			check(t.stream().filter(x -> AiData.getGear(x.item()).slot().equals("weapon")).allMatch(x -> AiData.getGear(x.item()).grade() == A) && t.stream().anyMatch(x -> AiData.getGear(x.item()).slot().equals("weapon")), "the weapon candidate is A");
			check(t.stream().filter(x -> !AiData.getGear(x.item()).slot().equals("weapon")).allMatch(x -> AiData.getGear(x.item()).grade() == B), "the armor candidates are B");

			System.out.println("T3 NUKER Lv61 full B -> A, " + AiData.gearPlan("NUKER", A).set1Name());
			s = snap("NUKER", 61, bN, Map.of());
			t = AiCraft.candidates(s, null);
			System.out.println("     " + names(t));
			check(AiCraft.craftGrade(s) == A, "craft grade A");
			check(!t.isEmpty() && grades(t).equals(Set.of(A)), "all candidates A");
			check(armorFrom(t, AiData.gearPlan("NUKER", A).set1()), "armor from the NUKER A set 1");

			System.out.println("T4 HEALER Lv61 full B -> A Tallum Tunic");
			s = snap("HEALER", 61, kit("HEALER", B, true, false), Map.of());
			t = AiCraft.candidates(s, null);
			System.out.println("     " + names(t));
			check("Tallum Tunic".equals(AiData.gearPlan("HEALER", A).set1Name()), "healer A set 1 = Tallum Tunic");
			check(armorFrom(t, AiData.gearPlan("HEALER", A).set1()), "healer armor candidates from Tallum");

			System.out.println("T5 S stock: Lv69 none, Lv70 S recipes / parts");
			final Set<Integer> keep69 = new HashSet<>();
			check(AiCraft.stock(snap("NUKER", 69, bN, Map.of()), null, keep69).isEmpty(), "Lv69: no stock");
			final Set<Integer> keep70 = new HashSet<>();
			final Map<Integer, Integer> st70 = AiCraft.stock(snap("NUKER", 70, bN, Map.of()), null, keep70);
			final List<String> stn = new ArrayList<>();
			st70.forEach((k, v) -> stn.add(AiData.getGood(k).name() + " x" + v));
			System.out.println("     stock " + st70.size() + ": " + stn);
			check(!st70.isEmpty(), "Lv70: stock not empty");
			check(st70.keySet().stream().allMatch(id -> (AiData.getGood(id) != null) && ("part".equals(AiData.getGood(id).cls()) || "recipe".equals(AiData.getGood(id).cls()))), "stock = parts / recipes only");
			check(keep70.containsAll(st70.keySet()), "stock items are kept");
			final AiBrain.Wish w70 = AiCraft.wish(snap("NUKER", 70, bN, Map.of()), null);
			check(w70.keep().containsAll(st70.keySet()) && !w70.stock().isEmpty(), "wish(): keep + stock at 70 (goal " + w70.targets() + ")");
			check(AiBrain.use(st70.keySet().iterator().next(), false, w70.items()) == AiBrain.Use.STORE, "an S stock part is STORED, not traded");

			System.out.println("T6 NUKER Lv76 A weapon + A robe, the rest B -> finish A, stock on");
			final List<Integer> mixed = new ArrayList<>();
			final AiData.GearPlan pa = AiData.gearPlan("NUKER", A);
			mixed.add(pa.weapons().get(0));
			for (int id : pa.set1())
			{
				if (AiData.getGear(id).slot().equals("chest"))
				{
					mixed.add(id);
				}
			}
			for (int id : pb.set1())
			{
				if (!AiData.getGear(id).slot().equals("chest"))
				{
					mixed.add(id);
				}
			}
			s = snap("NUKER", 76, mixed, Map.of());
			t = AiCraft.candidates(s, null);
			System.out.println("     set grade " + AiCraft.setGrade(s) + ": " + names(t));
			check(AiCraft.craftGrade(s) == A, "craft grade A at 76 (the A set first)");
			check(!AiCraft.stock(s, null, new HashSet<>()).isEmpty(), "S stock while finishing A");

			System.out.println("T7 NUKER Lv76 full A -> S");
			s = snap("NUKER", 76, aN, Map.of());
			t = AiCraft.candidates(s, null);
			System.out.println("     " + names(t));
			check(AiCraft.craftGrade(s) == S, "craft grade S");
			check(!t.isEmpty() && grades(t).equals(Set.of(S)), "all candidates S");
			check(AiCraft.stock(s, null, new HashSet<>()).isEmpty(), "no stock (S is the goal)");

			System.out.println("T8 set choice: Lv65 wearing 2 pieces of set 2 -> set 2");
			final AiData.GearPlan pa2 = AiData.gearPlan("NUKER", A);
			final List<Integer> two = new ArrayList<>(bN);
			int put = 0;
			for (int id : pa2.set2())
			{
				final String slot = AiData.getGear(id).slot();
				if ((put < 2) && !slot.equals("chest"))
				{
					two.removeIf(x -> AiData.getGear(x).slot().equals(slot));
					two.add(id);
					put++;
				}
			}
			s = snap("NUKER", 65, two, Map.of());
			check(AiCraft.chosenSet(pa2, s, A) == 2, "chosen set 2 (" + pa2.set2Name() + ")");
			t = AiCraft.candidates(s, null);
			System.out.println("     " + names(t));
			check(armorFrom(t, pa2.set2()), "armor candidates from set 2");

			System.out.println("T9 journal: first goal, then grade B -> A");
			AiCraft.wish(snap("NUKER", 56, cN, Map.of()), "Tjournal");
			final String[] j1 = last("Tjournal");
			check((j1 != null) && j1[0].equals("3/3"), "journal grade B: " + (j1 == null ? "-" : j1[3]));
			AiCraft.wish(snap("NUKER", 61, bN, Map.of()), "Tjournal");
			final String[] j2 = last("Tjournal");
			check((j2 != null) && j2[0].equals("4/4"), "journal grade A: " + (j2 == null ? "-" : j2[3]));

			System.out.println("T10 every role: a goal at 56 (C), 61 (B), 76 (A), a stock at 70 (B)");
			for (String role : List.of("NUKER", "HEALER", "SUMMONER", "BUFFER", "WARRIOR", "TANK", "ARCHER", "DAGGER"))
			{
				final int c56 = AiCraft.candidates(snap(role, 56, kit(role, 2, true, false), Map.of()), null).size();
				final int c61 = AiCraft.candidates(snap(role, 61, kit(role, B, true, false), Map.of()), null).size();
				final int c76 = AiCraft.candidates(snap(role, 76, kit(role, A, true, false), Map.of()), null).size();
				final int st = AiCraft.stock(snap(role, 70, kit(role, B, true, false), Map.of()), null, new HashSet<>()).size();
				System.out.println("     " + role + ": candidates B " + c56 + ", A " + c61 + ", S " + c76 + "; S stock items " + st);
				check((c56 > 0) && (c61 > 0) && (c76 > 0) && (st > 0), role + " has goals in B / A / S and an S stock");
			}

			System.out.println("T11 lab names");
			final List<String> n = AiCraftLab.plannedNames();
			System.out.println("     " + n);
			check(n.size() == 31, "31 bots");
			check(new HashSet<>(n).size() == n.size(), "unique");
			check(n.stream().allMatch(AiBot::isValidName), "valid names (<= 16, latin)");
			final Map<Integer, Integer> perLevel = new HashMap<>();
			for (String x : n)
			{
				perLevel.merge(Integer.parseInt(x.substring(2, 4)), 1, Integer::sum);
			}
			System.out.println("     per level " + perLevel);
			check(perLevel.keySet().equals(Set.of(51, 60, 69, 75)), "levels 51 / 60 / 69 / 75");
			System.out.println("T13 arrows in the GM shop (Silver / Mithril only in Dion / Goddard, Shining nowhere) - Core 05.12: paid, the reference price");
			final AiBrain.Profile ap = profile("ARCHER");
			final Map<Integer, Integer> archBag = new HashMap<>(Map.of(1539, 1000, 5592, 200, 1465, 10000, 736, 4, 737, 5));
			final AiBrain.Snapshot arch = new AiBrain.Snapshot(69, ap, 0, archBag, new HashMap<>(), wear(ap, 69, kit("ARCHER", B, true, false)), B, true, 0, 0, 0, false, 0, 0, 0, 0);
			final String need = AiBrain.tripNeed(arch);
			System.out.println("     tripNeed with 0 adena: " + need);
			check(need == null, "an archer with 0 arrows and 0 adena does not go for arrows (nothing to pay with - Core 05.12)");
			final AiBrain.TripPlan tp = AiBrain.planTrip(arch);
			System.out.println("     plan: " + tp.supplies() + " - " + tp.reason());
			check(tp.supplies().getOrDefault(1343, 0) == 0, "no Silver Arrows planned without money (Core 05.12: nothing is free)");
			final AiBrain.Snapshot archRich = new AiBrain.Snapshot(69, ap, 2_000_000, archBag, new HashMap<>(), wear(ap, 69, kit("ARCHER", B, true, false)), B, true, 0, 0, 0, false, 0, 0, 0, 0);
			final String needRich = AiBrain.tripNeed(archRich);
			System.out.println("     tripNeed with 2 000 000 adena: " + needRich);
			check((needRich != null) && needRich.contains("Silver Arrow"), "with money it goes for its arrows");
			check(AiBrain.isGmShopItem(1343) && AiBrain.isGmShopItem(1344) && AiBrain.isGmShopItem(1345) && (AiBrain.gmBotPrice(1343) == 7) && (AiBrain.gmBotPrice(1345) == 10), "Silver / Mithril / Shining arrows - GM shop, reference price");
			System.out.println("T14 behind the level (26.11c): Lv76 in C, no B piece -> A at once (armor and weapon), never S");
			String normal = null;
			String bpath = null;
			int bCount = 0;
			for (int i = 0; i < 2000; i++)
			{
				final String nm = "Bot" + i;
				if (AiCraft.throughB(nm))
				{
					bCount++;
					bpath = bpath == null ? nm : bpath;
				}
				else if (normal == null)
				{
					normal = nm;
				}
			}
			System.out.println("     B path: " + bCount + " of 2000 names");
			check((bCount >= 140) && (bCount <= 260), "about 10% of the bots go through B (" + bCount + "/2000)");
			s = snap("NUKER", 76, cN, Map.of());
			t = AiCraft.candidates(s, normal);
			System.out.println("     " + names(t));
			check((AiCraft.armorTarget(s, normal) == A) && (AiCraft.weaponTarget(s, normal) == A), "armor A, weapon A");
			check(!t.isEmpty() && grades(t).equals(Set.of(A)), "all candidates A");
			check(!AiCraft.stock(s, normal, new HashSet<>()).isEmpty(), "S stock on (Lv76, crafting A)");
			System.out.println("T15 Lv65 in C, a B robe in the warehouse -> finish B, weapon A");
			int bRobe = 0;
			for (int id : pb.set1())
			{
				if (AiData.getGear(id).slot().equals("chest"))
				{
					bRobe = id;
				}
			}
			s = snap("NUKER", 65, cN, Map.of(bRobe, 1));
			t = AiCraft.candidates(s, normal);
			System.out.println("     " + names(t));
			check(AiCraft.holdsB(s), "holds a B piece");
			check((AiCraft.armorTarget(s, normal) == B) && (AiCraft.weaponTarget(s, normal) == A), "armor B, weapon A");
			System.out.println("T16 the B path: Lv76 in C -> B everything (top B weapon)");
			s = snap("NUKER", 76, cN, Map.of());
			t = AiCraft.candidates(s, bpath);
			System.out.println("     " + bpath + ": " + names(t));
			check((AiCraft.armorTarget(s, bpath) == B) && (AiCraft.weaponTarget(s, bpath) == B), "armor B, weapon B");
			check(t.stream().anyMatch(x -> AiData.getGear(x.item()).slot().equals("weapon") && (AiData.getGear(x.item()).grade() == B)), "a B weapon candidate");
			System.out.println("T17 normal Lv76 A weapon + A robe, the rest B: no S weapon before the A set is done");
			s = snap("NUKER", 76, mixed, Map.of());
			check((AiCraft.armorTarget(s, normal) == A) && (AiCraft.weaponTarget(s, normal) == A), "armor A, weapon stays A");
			System.out.println("T18 lab kit (26.11c): a mixed 75 with a non-full A body gets the B legs");
			final List<Integer> healerKit = AiCraftLab.kitItems(profile("HEALER"), 75, true);
			final List<Integer> nukerKit = AiCraftLab.kitItems(profile("NUKER"), 75, true);
			final java.util.function.Function<List<Integer>, String> kn = l -> String.join(", ", l.stream().map(id -> AiData.getGear(id) == null ? "?" + id : AiData.getGear(id).name() + "(" + AiData.getGear(id).slot() + ")").toList());
			System.out.println("     HEALER: " + kn.apply(healerKit));
			System.out.println("     NUKER: " + kn.apply(nukerKit));
			check(healerKit.stream().anyMatch(id -> (AiData.getGear(id) != null) && AiData.getGear(id).slot().equals("legs")), "HEALER (Tallum Tunic) has legs");
			check(nukerKit.stream().noneMatch(id -> (AiData.getGear(id) != null) && AiData.getGear(id).slot().equals("legs")), "NUKER (full robe) has no legs");
			System.out.println("T19 limits: the request words");
			final java.lang.reflect.Field askF = AiLimits.class.getDeclaredField("ASK");
			askF.setAccessible(true);
			final java.util.regex.Pattern ask = (java.util.regex.Pattern) askF.get(null);
			for (String yes : List.of("слей меня под лимиты", "Слить под лимит?", "сливай", "drain me", "под лимиты плз"))
			{
				check(ask.matcher(yes).find(), "asks: " + yes);
			}
			for (String no : List.of("следи за мобами", "го в пати", "бафни"))
			{
				check(!ask.matcher(no).find(), "not a request: " + no);
			}
			check(!AiCraftLab.isLabClan(0), "no lab clan id 0");
			System.out.println("T12 quest item bonus outside the lab");
			check(AiCraftLab.questItemBonus(null) == 1f, "1 for nobody / a non-lab player");
			check(AiCraftLab.speed("SomeBot") == 1, "speed 1 outside the lab");
		}
		catch (Throwable e)
		{
			e.printStackTrace();
			bad++;
		}
		System.out.println(bad == 0 ? "ALL OK (" + ok + " checks)" : "FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
