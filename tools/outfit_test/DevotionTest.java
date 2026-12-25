package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ADR-0077 harness (owner quiz 16.12: "Devotion for the battle mages until C"): the D row of the four mages in the real kb\class_gear.json, the No
 * grade set of that row counted as D (AiBrain.planGrade - the score, the set, the armor type), the whole set (AiOutfitFit.target), the old kept
 * choice, the purchases and the craft goals of a mage of 20-40, the gear lag of the hunt (by the text).
 * Arguments: the sources to read, kb\class_gear.json of HEAD (or a file that does not exist). Run from a folder with data\aibots\kb.
 */
public class DevotionTest
{
	static int ok;
	static int bad;
	static final int TUNIC = 1101;
	static final int STOCKINGS = 1104;
	static final int HELMET = 44;
	static final List<Integer> DEVOTION = List.of(TUNIC, STOCKINGS, HELMET);
	static final List<Integer> KNOWLEDGE = List.of(436, 469, 2447);
	static final List<Integer> MITHRIL = List.of(437, 470, 2450);
	static final List<Integer> KARMIAN = List.of(439, 471, 2454);
	static final int DEVOTION_SET = 2;
	static final int GHOST_STAFF = 188;
	/** Sorcerer, Necromancer, Spellsinger, Spellhowler and their chains. */
	static final Map<Integer, List<Integer>> MAGES = new java.util.TreeMap<>(Map.of(12, List.of(12, 11, 10), 13, List.of(13, 11, 10), 27, List.of(27, 26, 25), 40, List.of(40, 39, 38)));
	static final List<Integer> WARLOCK = List.of(14, 11, 10);

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
		}
		else
		{
			bad++;
		}
		System.out.println((c ? "ok   " : "FAIL ") + what);
	}

	static long score(int id, AiBrain.Profile p, int level)
	{
		return AiBrain.score(AiData.getGear(id), p, level);
	}

	/** A bot: what it owns (worn included), what it wears, what its career keeps. */
	static AiBrain.Profile bot(List<Integer> chain, boolean pre, int level, List<Integer> owned, List<Integer> worn, Map<String, String> career)
	{
		final AiBrain.Profile base = AiBrain.profile(chain);
		final Map<String, Integer> on = new HashMap<>();
		for (int id : worn)
		{
			on.put(AiData.getGear(id).slot(), id);
		}
		final List<Integer> all = new ArrayList<>(owned);
		all.addAll(worn);
		return base.withOutfit(AiOutfitFit.Choice.of(chain.get(0), pre, base.role(), base.armor(), "Devo" + chain.get(0), 0.5, level, AiOutfitFit.Have.of(all, on), career::get, career::put));
	}

	static AiBrain.Profile mage(int level)
	{
		return bot(MAGES.get(12), false, level, List.of(), List.of(), new HashMap<>());
	}

	/** The snapshot of a mage in these pieces; the jewels are the best there are (they are not asked about here). */
	static AiBrain.Snapshot snap(AiBrain.Profile p, int level, List<Integer> worn, int adena)
	{
		final long[] scores = new long[AiBrain.SLOTS.length];
		int weapon = 0;
		for (int i = 0; i < scores.length; i++)
		{
			final String slot = AiBrain.SLOTS[i];
			scores[i] = Set.of("neck", "ear", "finger").contains(slot) ? 5_999_000_000L : 0;
			for (int id : worn)
			{
				if (AiData.getGear(id).slot().equals(slot))
				{
					scores[i] = score(id, p, level);
					weapon = slot.equals("weapon") ? AiData.getGear(id).grade() : weapon;
				}
			}
		}
		return new AiBrain.Snapshot(level, p, adena, Map.of(), Map.of(), scores, weapon, false, 0, 0, 0, false, 0, 0, 0, 0, Map.of(), false, List.of(), true);
	}

	static List<Integer> buys(AiBrain.Snapshot s, int fund)
	{
		return AiGearDeal.pickBuys(s, new HashMap<>(), s.worn().clone(), fund, fund, fund, new StringBuilder()).ids();
	}

	static List<String> slotsOf(List<Integer> ids)
	{
		return ids.stream().map(id -> AiData.getGear(id).slot()).toList();
	}

	static void table(Path head) throws Exception
	{
		MAGES.forEach((cls, chain) ->
		{
			for (boolean pre : new boolean[]{true, false})
			{
				final List<AiOutfit.Variant> allowed = AiOutfit.gradePlan(cls, 1, pre).allowed();
				check((allowed.size() == 1) && (allowed.get(0).set() == DEVOTION_SET) && allowed.get(0).parts().containsAll(DEVOTION), "1: " + AiOutfit.classPlan(cls).name() + (pre ? " before" : " after") + " the 2nd profession: D - Devotion only");
			}
		});
		if (!Files.exists(head))
		{
			System.out.println("note: no class_gear.json of HEAD - the other classes are not compared");
			return;
		}
		final Object root = AiData.readKb("head_class_gear.json");
		final AiOutfit.Kb old = AiOutfitFit.parseKb(root);
		int same = 0;
		final List<String> other = new ArrayList<>();
		for (Map.Entry<Integer, AiOutfit.ClassPlan> e : AiOutfit.kb().plans().entrySet())
		{
			if (MAGES.containsKey(e.getKey()))
			{
				continue;
			}
			if (e.getValue().equals(old.plans().get(e.getKey())))
			{
				same++;
			}
			else
			{
				other.add(e.getValue().name());
			}
		}
		check((same >= 27) && other.isEmpty(), "1: the " + same + " other classes - as in HEAD " + other);
	}

	static void scores()
	{
		MAGES.forEach((cls, chain) ->
		{
			for (int level : new int[]{20, 30, 39})
			{
				for (boolean pre : new boolean[]{true, false})
				{
					final AiBrain.Profile p = bot(chain, pre, level, List.of(), List.of(), new HashMap<>());
					for (int part : DEVOTION)
					{
						final String slot = AiData.getGear(part).slot();
						long best = 0;
						String name = "-";
						for (AiData.Gear g : AiData.getAllGear())
						{
							final long sc = !DEVOTION.contains(g.id()) && g.slot().equals(slot) ? AiBrain.score(g, p, level) : 0;
							if (sc > best)
							{
								best = sc;
								name = g.name();
							}
						}
						check((score(part, p, level) > best) && (best > 1_000_000_000L), "2: " + cls + (pre ? " pre" : "") + " Lv " + level + " " + AiData.getGear(part).name() + " over any other " + slot + " (best " + name + ")");
					}
				}
			}
		});
		final AiBrain.Profile p19 = mage(19);
		check(DEVOTION.stream().allMatch(id -> (score(id, p19, 19) > 0) && (score(id, p19, 19) < 1_000_000_000L)) && (score(436, p19, 19) == 0), "2: Lv 19 - Devotion is No grade as it was");
		final AiBrain.Profile p40 = mage(40);
		check((score(439, p40, 40) > score(TUNIC, p40, 40)) && (score(471, p40, 40) > score(STOCKINGS, p40, 40)), "2: Lv 40 - Karmian over Devotion");
		check((score(TUNIC, p40, 40) > score(436, p40, 40)) && (score(STOCKINGS, p40, 40) > score(469, p40, 40)), "2: Lv 40 - Devotion over Knowledge");
		final AiBrain.Profile lock = bot(WARLOCK, false, 30, List.of(), List.of(), new HashMap<>());
		check((score(436, lock, 30) > score(TUNIC, lock, 30)) && (score(TUNIC, lock, 30) < 1_000_000_000L), "2: a Warlock of 30 - Knowledge over Devotion, as before");
		// Only No grade in the D row: the sets of a lower grade in the other rows stay what they are.
		int lower = 0;
		for (AiOutfit.ClassPlan cp : AiOutfit.kb().plans().values())
		{
			final AiBrain.Profile p = bot(List.of(cp.classId()), false, 80, List.of(), List.of(), new HashMap<>());
			for (int grade = 1; grade <= 5; grade++)
			{
				final AiData.GearPlan plan = p.plan(grade);
				final List<Integer> parts = new ArrayList<>(plan == null ? List.of() : plan.set1());
				parts.addAll(plan == null ? List.of() : plan.set2());
				for (int id : parts)
				{
					final AiData.Gear g = AiData.getGear(id);
					if ((g != null) && (g.grade() > 0))
					{
						lower += AiBrain.planGrade(p, g, 80) == g.grade() ? 0 : 1;
					}
				}
			}
		}
		check(lower == 0, "2: every D - S piece of every plan counts as its own grade");
	}

	static int target(List<Integer> chain, int level, List<List<Integer>> sets, List<Integer> worn)
	{
		final List<Integer> owned = new ArrayList<>();
		sets.forEach(owned::addAll);
		return bot(chain, false, level, owned, worn, new HashMap<>()).outfit().target().setId();
	}

	static int setOf(List<Integer> parts)
	{
		return AiOutfit.sets().sets().values().stream().filter(s -> s.chest() == parts.get(0)).findFirst().orElseThrow().id();
	}

	static void targets()
	{
		final List<Integer> sorc = MAGES.get(12);
		for (int level : new int[]{20, 30, 39})
		{
			check(target(sorc, level, List.of(DEVOTION, KNOWLEDGE), List.of()) == DEVOTION_SET, "3: Lv " + level + ", both full - Devotion");
			check(target(sorc, level, List.of(DEVOTION, MITHRIL), List.of()) == DEVOTION_SET, "3: Lv " + level + ", with Mithril - Devotion");
			check(target(sorc, level, List.of(KNOWLEDGE), List.of()) == setOf(KNOWLEDGE), "3: Lv " + level + ", only Knowledge full - Knowledge");
		}
		check(target(sorc, 30, List.of(DEVOTION), KNOWLEDGE) == DEVOTION_SET, "3: Knowledge worn, Devotion full in the bag - Devotion");
		check(target(sorc, 40, List.of(DEVOTION, KNOWLEDGE, KARMIAN), List.of()) == setOf(KARMIAN), "3: Lv 40 - Karmian");
		check(target(sorc, 40, List.of(DEVOTION, KNOWLEDGE), List.of()) == DEVOTION_SET, "3: Lv 40 without Karmian - Devotion");
		final int lock = target(WARLOCK, 30, List.of(DEVOTION, KNOWLEDGE, MITHRIL), List.of());
		check((lock == setOf(KNOWLEDGE)) || (lock == setOf(MITHRIL)), "3: a Warlock - Knowledge / Mithril, as before (set " + lock + ")");
		final Map<String, Integer> none = Map.of();
		final List<Integer> both = new ArrayList<>(DEVOTION);
		both.addAll(KNOWLEDGE);
		check(AiOutfitFit.target(both, none, "MAGIC", List.of(DEVOTION_SET), 1, AiOutfit.sets()).setId() == setOf(KNOWLEDGE), "3: the old signature - by the grade, as before");
		check(AiOutfitFit.target(both, none, "MAGIC", List.of(DEVOTION_SET), 0, AiOutfit.sets(), Set.copyOf(DEVOTION)).setId() == DEVOTION_SET, "3: No grade allowed only - Devotion");
	}

	static void choices() throws Exception
	{
		final List<Integer> sorc = MAGES.get(12);
		// ADR-0112: No grade has Devotion only - a kept pick of Cotton is made again.
		final String cotton = AiOutfit.gradePlan(12, 0, false).armor().stream().filter(v -> v.parts().contains(1100)).findFirst().orElseThrow().key();
		final Map<String, String> career = new HashMap<>(Map.of(AiOutfit.careerKey(0), "a=" + cotton + ";w=100;sa=;by=code;asked=0"));
		final AiBrain.Profile p = bot(sorc, false, 25, DEVOTION, List.of(1100, 1103), career);
		check(Integer.toString(DEVOTION_SET).equals(p.outfit().pick(0).armor()) && (p.outfit().target().setId() == DEVOTION_SET) && (score(TUNIC, p, 25) > score(1100, p, 25)), "4: the kept No grade pick Cotton becomes Devotion, worn from 20 on");
		// The kept choice Knowledge of an older version.
		final Map<String, String> old = new HashMap<>(Map.of(AiOutfit.careerKey(1), "a=" + setOf(KNOWLEDGE) + ";w=" + GHOST_STAFF + ";sa=;by=code;asked=0"));
		final AiBrain.Profile q = bot(sorc, false, 30, List.of(), List.of(), old);
		check(Integer.toString(DEVOTION_SET).equals(q.outfit().pick(1).armor()) && old.get(AiOutfit.careerKey(1)).startsWith("a=" + DEVOTION_SET + ";"), "4: the kept choice Knowledge becomes Devotion (" + old.get(AiOutfit.careerKey(1)) + ")");
		check(q.outfit().pick(1).weapon() == GHOST_STAFF, "4: ... the kept weapon stays");
		check(AiBrain.slotOpen(bot(sorc, false, 30, List.of(), KNOWLEDGE, new HashMap<>()), AiData.getGear(TUNIC)), "4: a mage in a full Knowledge gathers Devotion");
		check(!AiBrain.slotOpen(bot(sorc, false, 30, List.of(), DEVOTION, new HashMap<>()), AiData.getGear(436)), "4: a mage in Devotion takes no Knowledge");
	}

	static void trips()
	{
		final List<Integer> sorc = MAGES.get(12);
		for (int level : new int[]{20, 30})
		{
			final List<Integer> got = buys(snap(mage(level), level, List.of(), 5_000_000), 5_000_000);
			check(got.containsAll(DEVOTION) && got.stream().noneMatch(id -> KNOWLEDGE.subList(0, 2).contains(id) || MITHRIL.subList(0, 2).contains(id)), "5: Lv " + level + " without armor, 5 000 000 - buys Devotion: " + got);
		}
		final AiBrain.Profile dressed = bot(sorc, false, 30, List.of(), DEVOTION, new HashMap<>());
		final List<Integer> more = buys(snap(dressed, 30, DEVOTION, 5_000_000), 5_000_000);
		check(slotsOf(more).stream().noneMatch(List.of("chest", "legs", "head")::contains), "5: in Devotion at 30 - no other body armor, no helmet: " + more);
		check(more.stream().filter(id -> AiData.getGear(id).grade() == 1).map(id -> AiData.getGear(id).slot()).collect(java.util.stream.Collectors.toSet()).containsAll(Set.of("weapon", "gloves", "feet")), "5: ... but the D weapon, gloves and boots");
		// The set takes all the money left; the kept No grade pick Leather is Devotion too (ADR-0112).
		final String leather = AiOutfit.gradePlan(12, 0, false).armor().stream().filter(v -> v.parts().contains(429)).findFirst().orElseThrow().key();
		final AiBrain.Profile p = bot(sorc, false, 20, List.of(), List.of(), new HashMap<>(Map.of(AiOutfit.careerKey(0), "a=" + leather + ";w=100;sa=;by=code;asked=0")));
		check((AiBrain.planSet(p, AiData.getGear(TUNIC)) == 1) && (AiBrain.planSet(p, AiData.getGear(TUNIC), 19) == 1) && (AiBrain.planSet(p, AiData.getGear(TUNIC), 20) == 1), "5: the tunic - set 1 of No grade, set 1 of D from 20 on");
		final int fund = (int) (AiGearDeal.townPrice(AiData.getGear(TUNIC)) * 2);
		final List<Integer> poor = buys(snap(p, 20, List.of(GHOST_STAFF), fund), fund);
		check(poor.contains(TUNIC), "5: " + fund + " adena - the tunic of the set with half of it: " + poor);
		// ADR-0084 (owner 19.12): C is planned from Lv 30 - a mage in Devotion (it counts as D) has the Karmian goals at 39 already; without
		// armor it is still D first, and Devotion is bought.
		for (int level : new int[]{20, 25, 29, 39})
		{
			for (boolean worn : new boolean[]{true, false})
			{
				if (worn && (level >= 30))
				{
					continue;
				}
				final AiBrain.Profile m = bot(sorc, false, level, List.of(), worn ? DEVOTION : List.of(), new HashMap<>());
				final AiBrain.Snapshot s = snap(m, level, worn ? DEVOTION : List.of(), 3_000_000);
				check(AiCraft.candidates(s, null).stream().noneMatch(t -> List.of("chest", "legs", "head").contains(t.slot())), "6: Lv " + level + (worn ? " in Devotion" : " without armor") + " - no craft goal for the body and the helmet");
			}
		}
	}

	static void text(Path src) throws Exception
	{
		check(Files.readString(src.resolve("AiHunt.java")).contains("(cg.grade() == 0) && (expected >= 1) ? AiBrain.planGrade(AiSocial.profile(player), cg, player.getLevel()) : cg.grade();"), "7: AiHunt.gearLag counts the robe of the D row as D; the profile only when it matters");
	}

	/** The armor type of the grade a piece counts as: the No grade pick of another type does not make Devotion useless (last - it changes the table). */
	@SuppressWarnings("unchecked")
	static void types() throws Exception
	{
		final Field f = AiOutfit.class.getDeclaredField("_kb");
		f.setAccessible(true);
		final AiOutfit.Kb kb = (AiOutfit.Kb) f.get(null);
		final AiOutfit.ClassPlan cp = kb.plans().get(12);
		final Map<Integer, AiOutfit.GradePlan> grades = new HashMap<>(cp.grades());
		final AiOutfit.Variant light = new AiOutfit.Variant("Light test", 0, List.of(21), "LIGHT", 0, false);
		grades.put(0, new AiOutfit.GradePlan(List.of(light), cp.grades().get(0).weapons()));
		final Map<Integer, AiOutfit.ClassPlan> plans = new HashMap<>(kb.plans());
		plans.put(12, new AiOutfit.ClassPlan(12, cp.name(), grades, cp.pre(), cp.sa(), cp.ls()));
		f.set(null, new AiOutfit.Kb(kb.sets(), plans, kb.jewels(), kb.epic()));
		final AiBrain.Profile p = mage(30);
		check("LIGHT".equals(p.armorFor(0)) && "MAGIC".equals(p.armorFor(1)), "8: (No grade - light, D - a robe)");
		check(score(TUNIC, p, 30) > score(436, p, 30), "8: the No grade pick is a light set - Devotion is still the best of 30 (" + score(TUNIC, p, 30) + ")");
	}

	public static void main(String[] args)
	{
		try
		{
			AiData.loadKb();
			AiKb.load();
			AiGearDeal.gmLive = id -> -1; // No core multisells here: the KB gmPrice.
			table(Path.of(args[1]));
			scores();
			targets();
			choices();
			trips();
			text(Path.of(args[0]));
			types();
		}
		catch (Throwable e)
		{
			e.printStackTrace();
			bad++;
			System.out.println("FAIL exception " + e);
		}
		System.out.println(bad == 0 ? "ALL OK, " + ok : "FAIL " + bad + " of " + (ok + bad));
		System.out.flush();
		Runtime.getRuntime().halt(bad == 0 ? 0 : 1);
	}
}
