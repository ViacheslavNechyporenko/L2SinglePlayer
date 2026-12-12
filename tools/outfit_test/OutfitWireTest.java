package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Core 08.12 harness, wave 2 (owner quiz 08.12): the bot's choice of the class table carried by its profile (AiOutfitFit.Choice in
 * AiBrain.Profile) and what reads it - AiBrain.score (the class's weapons over the rest, a piece of another armor type is no use, the
 * jewel groups and the epic order), the plans of the consumers (AiBrain.planSet, AiCraft.chosenSet / chooseSa), the locks of the worn set
 * (slotOpen, AiOutfitFit.changes, raiseByBag), the reload hook of AiData. A profile without the choice scores as before (the old
 * constructors; the same numbers with the table loaded and without it). No DB, no live Player: the real KB in data/aibots/kb of the run
 * folder (run.ps1 copies kb\ there - the class table lives in kb\class_gear.json).
 */
public class OutfitWireTest
{
	static int ok;
	static int bad;
	static final List<String> FAILS = new ArrayList<>();

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("ok   " + what);
		}
		else
		{
			bad++;
			FAILS.add(what);
			System.out.println("FAIL " + what);
		}
	}

	static final int SORC = 12;
	static final int C = 2;
	static final int B = 3;
	static final Set<Integer> KARMIAN = Set.of(439, 471, 2454);
	static final Set<Integer> DIVINE = Set.of(442, 473, 2463);
	static final Set<Integer> DEMON = Set.of(441, 472, 2459);

	public static void main(String[] args)
	{
		try
		{
			run();
		}
		catch (Throwable e)
		{
			e.printStackTrace();
			bad++;
			FAILS.add("exception " + e);
		}
		System.out.println(bad == 0 ? "ALL OK, " + ok : "FAIL " + bad + " of " + (ok + bad) + ": " + String.join("; ", FAILS));
		System.exit(bad == 0 ? 0 : 1);
	}

	static long score(int id, AiBrain.Profile p, int level)
	{
		return AiBrain.score(AiData.getGear(id), p, level);
	}

	static AiOutfitFit.Choice choice(int classKey, String role, String armor, String bot, int level, List<Integer> owned, Map<String, Integer> worn, Map<String, String> career)
	{
		return AiOutfitFit.Choice.of(classKey, false, role, armor, bot, 0.5, level, AiOutfitFit.Have.of(owned, worn), career::get, career::put);
	}

	static void run()
	{
		// 1) The reload hook: AiData.loadKb reads the class table of the same file (//aibot reload).
		AiData.loadKb();
		check(AiOutfit.hasPlan() && (AiOutfit.kb().plans().size() >= 31), "1: AiData.loadKb loads the class table (" + AiOutfit.kb().plans().size() + " classes)");
		AiOutfit.reset();
		AiData.loadKb();
		check(AiOutfit.hasPlan(), "1: a second loadKb (reload) loads it again");
		check(new AiBrain.Profile(List.of("MAGIC"), "MAGIC", false, true).outfit() == null && new AiBrain.Profile(List.of("MAGIC"), "MAGIC", false, true, "NUKER").outfit() == null, "1: the old constructors - no choice");

		final AiBrain.Profile sorcBase = AiBrain.profile(List.of(SORC, 11, 10));
		check("NUKER".equals(sorcBase.role()) && "MAGIC".equals(sorcBase.armor()), "1: Sorcerer profile NUKER / MAGIC (" + sorcBase.role() + ")");

		// 2) Sorcerer C with Karmian: its parts over every other C piece of the slot; only grades up to one above the level kept.
		final Map<String, String> career = new HashMap<>();
		career.put("outfit.C", "a=14;w=84;sa=Acumen;by=code;asked=0");
		final AiOutfitFit.Choice karmian = choice(SORC, "NUKER", "MAGIC", "WireSorc", 45, List.of(), Map.of(), career);
		final AiBrain.Profile p = sorcBase.withOutfit(karmian);
		check("14".equals(karmian.pick(C).armor()) && (karmian.pick(C).weapon() == 84), "2: the kept pick C - Karmian, Homunkulus's Sword");
		check(career.containsKey("outfit.NONE") && career.containsKey("outfit.D") && career.containsKey("outfit.B") && !career.containsKey("outfit.A") && !career.containsKey("outfit.S"), "2: picks kept up to one grade above the level's (" + career.keySet() + ")");
		check((karmian.pick(5) != null) && "MAGIC".equals(karmian.armorType(C)), "2: grades above are picked, not kept; the C type MAGIC");
		for (int part : KARMIAN)
		{
			final AiData.Gear kg = AiData.getGear(part);
			final long ks = score(part, p, 45);
			long other = 0;
			String otherName = "";
			for (AiData.Gear g : AiData.getAllGear())
			{
				if ((g.grade() == C) && g.slot().equals(kg.slot()) && !KARMIAN.contains(g.id()))
				{
					final long s = AiBrain.score(g, p, 45);
					if (s > other)
					{
						other = s;
						otherName = g.name();
					}
				}
			}
			check((ks > other) && (AiBrain.wornSet(ks) == 1), "2: " + kg.name() + " " + ks + " over every other C " + kg.slot() + " (best " + otherName + " " + other + "), wornSet 1");
		}
		final AiBrain.Profile noChoice = sorcBase;
		check(score(442, noChoice, 45) > 0, "2: without a choice the role's plan scores as before (Divine Tunic " + score(442, noChoice, 45) + ")");

		// 3) A piece of another armor type is no use for the bot's type: Blue Wolf Gloves for a mage.
		{
			final AiOutfitFit.Choice b = choice(SORC, "NUKER", "MAGIC", "WireSorcB", 55, List.of(), Map.of(), new HashMap<>());
			final AiBrain.Profile pb = sorcBase.withOutfit(b);
			check("HEAVY".equals(AiOutfit.sets().pieceType().get(5718)) && "MAGIC".equals(AiOutfit.sets().pieceType().get(5720)), "3: piece_type - Blue Wolf Gloves heavy HEAVY, robe MAGIC");
			check(score(5718, pb, 55) == 0, "3: Blue Wolf Gloves - Heavy Armor for a mage = 0");
			check(score(5719, pb, 55) == 0, "3: Blue Wolf Gloves - Light Armor for a mage = 0");
			check(score(5720, pb, 55) > 0, "3: Blue Wolf Gloves - Robe for a mage > 0 (" + score(5720, pb, 55) + ")");
			check(score(5718, noChoice, 55) > 0, "3: without a choice (a live player) the old rule - worse, still wearable (" + score(5718, noChoice, 55) + ")");
		}

		// 4) The class's weapons over any other of the grade; the bot's pick first; any kind, no caster penalty.
		{
			final List<Integer> listed = p.plan(C).weapons();
			check(listed.get(0) == 84, "4: plan C weapons - the pick first (" + listed + ")");
			long minListed = Long.MAX_VALUE;
			for (int id : listed)
			{
				if (AiData.getGear(id) != null)
				{
					minListed = Math.min(minListed, score(id, p, 45));
				}
			}
			long maxOut = 0;
			String maxName = "";
			for (AiData.Gear g : AiData.getAllGear())
			{
				if ((g.grade() == C) && g.slot().equals("weapon") && !listed.contains(g.id()) && ((AiData.bestowOf(g.id()) == null) || !listed.contains(AiData.bestowOf(g.id()).weapon())))
				{
					final long s = AiBrain.score(g, p, 45);
					if (s > maxOut)
					{
						maxOut = s;
						maxName = g.name();
					}
				}
			}
			check(minListed > maxOut, "4: the worst listed C weapon " + minListed + " over the best out of the list " + maxName + " " + maxOut);
			boolean firstTop = true;
			for (int id : listed)
			{
				firstTop &= (id == 84) || (AiData.getGear(id) == null) || (score(id, p, 45) < score(84, p, 45));
			}
			check(firstTop, "4: the picked weapon scores highest of the list");
			check(((score(84, p, 45) % 1_000_000_000L) < 1_000_000_000L) && ((score(84, p, 45) / 1_000_000_000L) == C), "4: the bonus stays inside the grade");
			AiData.Bestow acumen = null;
			AiData.Bestow other = null;
			for (AiData.Bestow b : AiData.bestowFor(84))
			{
				if (b.sa().equalsIgnoreCase("Acumen"))
				{
					acumen = b;
				}
				else if (other == null)
				{
					other = b;
				}
			}
			check((acumen != null) && (other != null), "4: Homunkulus's Sword has Acumen and another SA in the KB");
			if ((acumen != null) && (other != null))
			{
				check(score(acumen.product(), p, 45) > score(other.product(), p, 45) && score(other.product(), p, 45) > score(84, p, 45), "4: the picked SA (Acumen) over another SA over none");
				check(AiCraft.chooseSa(p, 84) != null && AiCraft.chooseSa(p, 84).sa().equalsIgnoreCase("Acumen"), "4: chooseSa - the picked Acumen");
			}
			// Warlock C lists a Crystal Dagger (a mage, kind DAGGER): usable with the table, 0 without it.
			final AiBrain.Profile lockBase = AiBrain.profile(List.of(14, 11, 10));
			final AiBrain.Profile lock = lockBase.withOutfit(choice(14, lockBase.role(), lockBase.armor(), "WireLock", 45, List.of(), Map.of(), new HashMap<>()));
			check(score(228, lockBase, 45) == 0 && score(228, lock, 45) > (C * 1_000_000_000L) + 700_000_000L, "4: Crystal Dagger of the Warlock table - any kind (" + score(228, lockBase, 45) + " -> " + score(228, lock, 45) + ")");
			// Hawkeye No grade lists a Cedar Staff (a fighter, M.Atk over P.Atk): no caster penalty.
			final AiBrain.Profile hawkBase = AiBrain.profile(List.of(9, 7, 0));
			final AiBrain.Profile hawk = hawkBase.withOutfit(choice(9, hawkBase.role(), hawkBase.armor(), "WireHawk", 10, List.of(), Map.of(), new HashMap<>()));
			check(score(9, hawk, 10) > 700_000_000L && score(9, hawk, 10) > score(9, hawkBase, 10), "4: Cedar Staff of the Hawkeye table - no caster penalty (" + score(9, hawkBase, 10) + " -> " + score(9, hawk, 10) + ")");
			// The SA of the pick on another variant: Ecliptic Sword with Empower.
			final Map<String, String> ec = new HashMap<>();
			ec.put("outfit.C", "a=14;w=7888;sa=Empower;by=code;asked=0");
			final AiBrain.Profile pe = sorcBase.withOutfit(choice(SORC, "NUKER", "MAGIC", "WireEcl", 45, List.of(), Map.of(), ec));
			final AiData.Bestow sa = AiCraft.chooseSa(pe, 7888);
			check((sa != null) && sa.sa().equalsIgnoreCase("Empower"), "4: chooseSa - the picked Empower on Ecliptic Sword (" + (sa == null ? "none" : sa.sa()) + ")");
		}

		// 5) Epics by epic_order, over every jewel of their grade, never a set part (wornSet 0).
		{
			final List<Integer> epics = AiOutfit.kb().epic();
			check(epics.size() == 8, "5: epic_order has 8 epics");
			long last = Long.MAX_VALUE;
			boolean down = true;
			boolean under = true;
			for (int id : epics)
			{
				final long b = AiOutfitFit.jewelBonus(id, AiData.getGear(id).grade(), true, AiBrain.EPIC_BONUS);
				down &= b < last;
				under &= (b > AiBrain.EPIC_BONUS) && (b < 300_000_000L);
				last = b;
			}
			check(down && under, "5: the epic bonus falls along epic_order, between EPIC_BONUS and the set bonus 2");
			boolean over = true;
			String why = "";
			for (int id : epics)
			{
				final AiData.Gear e = AiData.getGear(id);
				final long es = score(id, p, 80);
				over &= AiBrain.wornSet(es) == 0;
				for (AiData.Gear g : AiData.getAllGear())
				{
					if ((g.grade() == e.grade()) && g.slot().equals(e.slot()) && !epics.contains(g.id()) && (AiBrain.score(g, p, 80) >= es))
					{
						over = false;
						why = e.name() + " <= " + g.name();
					}
				}
			}
			check(over, "5: every epic over every jewel of its grade and slot, wornSet 0 " + why);
		}

		// 6) jewels_common: a group higher in the list over a lower one (same grade, same slot).
		{
			int pairs = 0;
			boolean order = true;
			String why = "";
			for (Map.Entry<Integer, List<List<Integer>>> e : AiOutfit.kb().jewels().entrySet())
			{
				final List<List<Integer>> groups = e.getValue();
				for (int i = 0; i < groups.size(); i++)
				{
					for (int j = i + 1; j < groups.size(); j++)
					{
						for (int a : groups.get(i))
						{
							for (int b : groups.get(j))
							{
								final AiData.Gear ga = AiData.getGear(a);
								final AiData.Gear gb = AiData.getGear(b);
								if ((ga == null) || (gb == null) || !ga.slot().equals(gb.slot()))
								{
									continue;
								}
								pairs++;
								if (score(a, p, 80) <= score(b, p, 80))
								{
									order = false;
									why = ga.name() + " <= " + gb.name();
								}
							}
						}
					}
				}
			}
			check((pairs > 10) && order, "6: jewels_common order inside the grade (" + pairs + " pairs) " + why);
		}

		// 7) The consumers read the bot's plan: set 1 = the choice, chosenSet keeps it, the role plan without a choice.
		{
			final AiData.GearPlan plan = p.plan(C);
			check(plan.set1().equals(KARMIAN) && plan.set2().equals(DIVINE), "7: Profile.plan C - set1 Karmian, set2 Divine (" + plan.set1Name() + " / " + plan.set2Name() + ")");
			check(AiBrain.planSet(p, AiData.getGear(439)) == 1 && AiBrain.planSet(p, AiData.getGear(442)) == 2 && AiBrain.planSet(p, AiData.getGear(441)) == 0, "7: planSet - Karmian 1, Divine 2, Demon 0");
			final Map<Integer, Integer> bag = new HashMap<>();
			for (int id : DIVINE)
			{
				bag.put(id, 1);
			}
			final long[] worn = new long[AiBrain.SLOTS.length];
			final AiBrain.Snapshot s = new AiBrain.Snapshot(45, p, 100_000, bag, Map.of(), worn, C, false, 0, 0, 0, false, 0, 0, 0, 0);
			check(AiCraft.chosenSet(plan, s, C) == 1, "7: chosenSet with three Divine parts held - still the choice (1)");
			final AiData.GearPlan role = noChoice.plan(C);
			check((role != null) && (role == AiData.gearPlan("NUKER", C)), "7: without a choice Profile.plan is the role's plan");
			if ((role != null) && !role.set2().isEmpty())
			{
				final Map<Integer, Integer> bag2 = new HashMap<>();
				for (int id : role.set2())
				{
					bag2.put(id, 1);
				}
				final AiBrain.Snapshot s2 = new AiBrain.Snapshot(45, noChoice, 100_000, bag2, Map.of(), worn, C, false, 0, 0, 0, false, 0, 0, 0, 0);
				check(AiCraft.chosenSet(role, s2, C) == 2, "7: without a choice chosenSet follows the parts held (2) as before");
			}
			final AiBrain.Profile pre = AiBrain.profile(List.of(3, 1, 0));
			final AiOutfitFit.Choice preChoice = AiOutfitFit.Choice.of(3, true, pre.role(), pre.armor(), "WirePre", 0.5, 25, AiOutfitFit.Have.of(List.of(), Map.of()), new HashMap<String, String>()::get, (k, v) ->
			{
			});
			check(preChoice.plan(1).weapons().equals(AiOutfit.plan(3, pre.role(), preChoice.pick(1), 1, true).weapons()), "7: before the 2nd profession - the plan of pre");
		}

		// 8) The locks of the worn set: loose pieces stay out, the new set goes on whole, a piece of another type comes off.
		{
			final Map<String, Integer> wornDemon = Map.of("chest", 441, "legs", 472, "gloves", 2459);
			final Map<String, String> c8 = new HashMap<>();
			c8.put("outfit.C", "a=14;w=84;sa=Acumen;by=code;asked=0");
			final AiOutfitFit.Choice demon = choice(SORC, "NUKER", "MAGIC", "WireLockSet", 45, List.of(441, 472, 2459), wornDemon, c8);
			final AiBrain.Profile pd = sorcBase.withOutfit(demon);
			check(demon.target().setId() == 20, "8: only Demon complete - the target is Demon (" + demon.target().setId() + ")");
			check(pd.locked("chest") && pd.locked("legs") && pd.locked("gloves") && !pd.locked("head") && !pd.locked("feet"), "8: Demon locks chest / legs / gloves, the head and feet are free");
			AiData.Gear looseChest = null;
			for (AiData.Gear g : AiData.getAllGear())
			{
				if ((g.grade() == C) && g.slot().equals("chest") && (AiBrain.score(g, pd, 45) > 0) && (AiBrain.planSet(pd, g) == 0) && !DEMON.contains(g.id()))
				{
					looseChest = g;
					break;
				}
			}
			check((looseChest != null) && !AiBrain.slotOpen(pd, looseChest), "8: a loose C robe for the locked chest is not bought (" + (looseChest == null ? "none" : looseChest.name()) + ")");
			check(AiBrain.slotOpen(pd, AiData.getGear(439)) && AiBrain.slotOpen(pd, AiData.getGear(442)), "8: a part of set 1 / set 2 may be bought for the locked chest (gathered in the bag)");
			AiData.Gear helmet = null;
			for (AiData.Gear g : AiData.getAllGear())
			{
				if ((g.grade() == C) && g.slot().equals("head") && (AiBrain.score(g, pd, 45) > 0))
				{
					helmet = g;
					break;
				}
			}
			check((helmet != null) && AiBrain.slotOpen(pd, helmet), "8: a C helmet - the free head slot is open");
			check(AiBrain.slotOpen(noChoice, looseChest), "8: without a choice nothing is locked");
			// Karmian complete in the bag: the whole set goes on in one call.
			final List<Integer> owned = new ArrayList<>(List.of(441, 472, 2459));
			owned.addAll(KARMIAN);
			final AiOutfitFit.Choice both = choice(SORC, "NUKER", "MAGIC", "WireBoth", 45, owned, wornDemon, c8);
			final Map<String, Integer> ch = AiOutfitFit.changes(both.target(), wornDemon);
			check(both.target().setId() == 14 && ch.equals(Map.of("chest", 439, "legs", 471, "gloves", 2454)), "8: Karmian complete - changes put on all 3 parts (" + ch + ")");
			// No set: a robe and heavy Blue Wolf gloves worn - the gloves come off.
			final Map<String, Integer> soup = Map.of("chest", 439, "gloves", 5718);
			final AiOutfitFit.Choice soupChoice = choice(SORC, "NUKER", "MAGIC", "WireSoup", 55, List.of(439, 5718), soup, new HashMap<>());
			check(AiOutfitFit.changes(soupChoice.target(), soup).equals(Map.of("gloves", 0)), "8: a robe with heavy gloves - the gloves come off (" + AiOutfitFit.changes(soupChoice.target(), soup) + ")");
			// raiseByBag: a Karmian Tunic in the bag - the trip plans the chest as covered by it.
			final long[] planned = new long[AiBrain.SLOTS.length];
			planned[1] = score(441, pd, 45);
			AiOutfitFit.raiseByBag(planned, List.of(439), id -> score(id, pd, 45), id -> AiData.getGear(id) == null ? null : AiData.getGear(id).slot());
			check(planned[1] == score(439, pd, 45), "8: raiseByBag - the bag's Karmian Tunic covers the chest");
			check(score(442, pd, 45) <= planned[1], "8: then a Divine Tunic is no upgrade for the trip");
			// Review 3: the bag already gathers a part for the locked chest - no second one, set 1 and set 2 never together.
			final List<Integer> withTunic = new ArrayList<>(List.of(441, 472, 2459, 439));
			final AiBrain.Profile pt = sorcBase.withOutfit(choice(SORC, "NUKER", "MAGIC", "WireBagTunic", 45, withTunic, wornDemon, c8));
			check(!AiBrain.slotOpen(pt, AiData.getGear(442)), "8: Karmian Tunic in the bag - a Divine Tunic (set 2) for the chest is closed");
			check(!AiBrain.slotOpen(pt, AiData.getGear(439)), "8: Karmian Tunic in the bag - a second Karmian Tunic is closed");
			check(AiBrain.slotOpen(pt, AiData.getGear(471)), "8: Karmian Tunic in the bag - Karmian Stockings (another slot) stay open");
			final List<Integer> withDivine = new ArrayList<>(List.of(441, 472, 2459, 473));
			final AiBrain.Profile pv = sorcBase.withOutfit(choice(SORC, "NUKER", "MAGIC", "WireBagDivine", 45, withDivine, wornDemon, c8));
			check(!AiBrain.slotOpen(pv, AiData.getGear(471)), "8: Divine Stockings (set 2) in the bag - Karmian Stockings (set 1) are closed");
			// Review 11: the target is built of what the bot may put on now - a part it may not wear does not complete a set.
			final Map<String, String> c11 = new HashMap<>(c8);
			final AiOutfitFit.Choice notWearable = AiOutfitFit.Choice.of(SORC, false, "NUKER", "MAGIC", "WireWear", 0.5, 45, new AiOutfitFit.Have(owned, List.of(441, 472, 2459, 439, 471), List.of(439, 471, 2454), wornDemon), c11::get, c11::put);
			check(notWearable.target().setId() == 20, "8: Karmian Gloves not wearable now - the target stays Demon (" + notWearable.target().setId() + ")");
			final AiOutfitFit.Choice wearable = AiOutfitFit.Choice.of(SORC, false, "NUKER", "MAGIC", "WireWear", 0.5, 45, new AiOutfitFit.Have(owned, owned, List.of(439, 471, 2454), wornDemon), c11::get, c11::put);
			check(wearable.target().setId() == 14, "8: all wearable - the target is Karmian (" + wearable.target().setId() + ")");
		}

		// 10) Review 7: life stone skills of the class list match the datapack's names too.
		check(AiEnchant.sameSkill("Item Skill: Wild Magic", "Wild Magic") && AiEnchant.sameSkill("Item Skill: Empower Lv 3", "empower"), "10: 'Item Skill: ' and a level at the end are not compared");
		check(!AiEnchant.sameSkill("Item Skill: Might", "Duel Might") && !AiEnchant.sameSkill("Item Skill: Might", "Р’Рё"), "10: another skill and an unreadable name do not match");
		check(!AiEnchant.sameSkill("", "") && !AiEnchant.sameSkill(null, "Might"), "10: empty names match nothing");

		// 9) A profile without the choice scores the same with the class table loaded and without it.
		{
			final List<AiBrain.Profile> profiles = new ArrayList<>();
			for (int[] chain : new int[][]
			{
				{
					SORC,
					11,
					10
				},
				{
					3,
					1,
					0
				},
				{
					9,
					7,
					0
				},
				{
					5,
					4,
					0
				},
				{
					16,
					15,
					10
				},
				{
					51,
					50,
					49
				},
				{
					55,
					54,
					53
				},
				{
					0
				}
			})
			{
				final List<Integer> c = new ArrayList<>();
				for (int id : chain)
				{
					c.add(id);
				}
				profiles.add(AiBrain.profile(c));
			}
			final int[] levels =
			{
				15,
				30,
				45,
				55,
				70,
				80
			};
			final List<Long> with = new ArrayList<>();
			for (AiBrain.Profile pr : profiles)
			{
				for (int level : levels)
				{
					for (AiData.Gear g : AiData.getAllGear())
					{
						with.add(AiBrain.score(g, pr, level));
					}
				}
			}
			AiOutfit.reset();
			final List<Long> without = new ArrayList<>();
			for (AiBrain.Profile pr : profiles)
			{
				for (int level : levels)
				{
					for (AiData.Gear g : AiData.getAllGear())
					{
						without.add(AiBrain.score(g, pr, level));
					}
				}
			}
			AiData.loadKb();
			check(with.equals(without), "9: " + with.size() + " scores of 8 profiles without a choice - the same with the class table and without it");
		}
	}
}
