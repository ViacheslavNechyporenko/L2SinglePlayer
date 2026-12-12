package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Core 08.12 harness (owner quiz 08.12, rules 3-4): the bot's own choice of the class table variants (AiOutfit.pick), its keeping in the
 * career map, the live bots, the model's answer, the plan in the old form and "pre" before the 2nd profession. Arguments: the fixture
 * path, optionally the real kb\class_gear.json (a smoke run when it has "class_plan"). Run from a folder with data/aibots/kb (server\game)
 * - the role plans of AiData for the KB without a class table.
 */
public class OutfitPickTest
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

	public static void main(String[] args) throws Exception
	{
		try
		{
			run(args);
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

	static Object fixture(String path) throws Exception
	{
		return AiData.parseJson(Files.readString(Path.of(path), StandardCharsets.UTF_8));
	}

	static AiOutfit.Pick pick(String name, double curiosity, int key, int grade, boolean pre, List<Integer> owned, int wornChest, Map<String, String> career)
	{
		return AiOutfit.pick(name, curiosity, key, grade, pre, owned, wornChest, career::get, career::put);
	}

	static void run(String[] args) throws Exception
	{
		final Object root = fixture(args[0]);
		// Core 08.12 wave 2: AiData.loadKb loads the class table of data\aibots\kb too (the reload hook) - the lazy load of AiData must come
		// before the fixture, or it replaces it in section 10.
		AiData.loadKb();
		AiOutfit.load(root);
		check(AiOutfit.hasPlan(), "fixture loaded: class table present");
		check(AiOutfit.classKey(List.of(94, 12, 11, 10)) == 12, "classKey: Archmage chain -> Sorcerer");
		check(AiOutfit.classKey(List.of(3, 1, 0)) == 3, "classKey: Warrior called to Warlord -> Warlord");
		check(AiOutfit.classKey(List.of(5, 4, 0)) == -1, "classKey: a class without a table -> -1");

		// 7) 1 000 names, curiosity even 0..1: share of "not the first" 27-33 %, the 2nd more often than the 3rd, off never.
		{
			final AiOutfit.GradePlan gp = AiOutfit.gradePlan(SORC, C, false);
			final List<String> keys = new ArrayList<>();
			for (AiOutfit.Variant v : gp.armor())
			{
				keys.add(v.key());
			}
			final String offKey = gp.armor().get(3).key();
			check(gp.armor().get(3).off(), "7: the 4th C variant is off");
			final int[] armor = new int[gp.armor().size()];
			final int[] weapon = new int[gp.weapons().size()];
			int same = 0;
			for (int i = 0; i < 1_000; i++)
			{
				final String name = "Bot" + i + "x";
				final double cur = i / 999.0;
				final Map<String, String> career = new HashMap<>();
				final AiOutfit.Pick p = pick(name, cur, SORC, C, false, List.of(), 0, career);
				armor[keys.indexOf(p.armor())]++;
				for (int w = 0; w < gp.weapons().size(); w++)
				{
					if (gp.weapons().get(w).ids().contains(p.weapon()))
					{
						weapon[w]++;
					}
				}
				final AiOutfit.Pick again = pick(name, cur, SORC, C, false, List.of(), 0, new HashMap<>());
				same += again.equals(p) ? 1 : 0;
			}
			final double notFirst = (1_000 - armor[0]) / 10.0;
			final double wNotFirst = (1_000 - weapon[0]) / 10.0;
			System.out.println("     armor counts " + java.util.Arrays.toString(armor) + ", weapon counts " + java.util.Arrays.toString(weapon));
			check((notFirst >= 27) && (notFirst <= 33), "7: armor not the first " + notFirst + " % (27-33)");
			check(armor[1] > armor[2], "7: armor 2nd (" + armor[1] + ") more often than 3rd (" + armor[2] + ")");
			check(armor[3] == 0, "7: off variant never (" + armor[3] + ", key " + offKey + ")");
			check((wNotFirst >= 27) && (wNotFirst <= 33), "7: weapon not the first " + wNotFirst + " % (27-33)");
			check((weapon[1] > weapon[2]) && (weapon[2] > weapon[3]), "7: weapon alternatives halve (" + weapon[1] + " > " + weapon[2] + " > " + weapon[3] + ")");
			check(same == 1_000, "7: the same name - the same choice with a fresh map (" + same + ")");
			// Curiosity moves the share: 0 -> 15 %, 1 -> 45 %.
			int lo = 0;
			int hi = 0;
			for (int i = 0; i < 1_000; i++)
			{
				lo += pick("Lo" + i, 0, SORC, C, false, List.of(), 0, new HashMap<>()).armor().equals(keys.get(0)) ? 0 : 1;
				hi += pick("Hi" + i, 1, SORC, C, false, List.of(), 0, new HashMap<>()).armor().equals(keys.get(0)) ? 0 : 1;
			}
			System.out.println("     curiosity 0: " + lo + " / 1000 not first, curiosity 1: " + hi + " / 1000");
			check((lo >= 120) && (lo <= 180) && (hi >= 410) && (hi <= 490), "7: curiosity 0 ~15 %, 1 ~45 % (" + lo + ", " + hi + ")");
		}
		// 7) Kept in the career map; a permuted table keeps it; a vanished id is chosen anew.
		{
			final Map<String, String> career = new HashMap<>();
			// A name that takes an alternative (so the permutation would change a fresh roll).
			String name = null;
			AiOutfit.Pick first = null;
			for (int i = 0; (i < 1_000) && (name == null); i++)
			{
				career.clear();
				final AiOutfit.Pick p = pick("Keep" + i, 1, SORC, C, false, List.of(), 0, career);
				if (!p.armor().equals("21") && (p.weapon() != 84))
				{
					name = "Keep" + i;
					first = p;
				}
			}
			check(name != null, "7: found a bot with alternatives (" + name + ")");
			final String value = career.get("outfit.C");
			check((value != null) && value.equals(first.encode()), "7: written to the career map (" + value + ")");
			check(value.matches("a=[^;]*;w=\\d+;sa=[^;]*;by=(code|model);asked=[01]"), "7: career value format");
			final AiOutfit.Pick read = pick(name, 1, SORC, C, false, List.of(), 0, career);
			check(read.equals(first), "7: read back the same");
			check(pick(name, 0, SORC, C, false, List.of(), 0, career).equals(first), "7: kept even when the curiosity changed");
			// Permute the table: reverse the C armor and weapons.
			final Object perm = fixture(args[0]);
			@SuppressWarnings("unchecked")
			final Map<String, Object> cC = (Map<String, Object>) AiData.get(AiData.get(AiData.get(AiData.get(perm, "class_plan"), "12"), "grades"), "C");
			Collections.reverse((List<?>) cC.get("armor"));
			Collections.reverse((List<?>) cC.get("weapons"));
			AiOutfit.load(perm);
			check(!AiOutfit.gradePlan(SORC, C, false).armor().get(0).key().equals("21"), "7: table permuted");
			check(pick(name, 1, SORC, C, false, List.of(), 0, career).equals(first), "7: permuted table - the same choice");
			AiOutfit.load(root);
			// A vanished id.
			final Map<String, String> gone = new HashMap<>();
			gone.put("outfit.C", "a=99999;w=88888;sa=Acumen;by=model;asked=1");
			final AiOutfit.Pick re = pick(name, 1, SORC, C, false, List.of(), 0, gone);
			check(List.of("21", "20", "19").contains(re.armor()) && (re.weapon() != 88888), "7: vanished ids - chosen anew (" + re + ")");
			check(gone.get("outfit.C").equals(re.encode()) && re.by().equals("code") && !re.asked(), "7: re-chosen by the code, written, asked reset (the model may be asked about the new pick)");
			final Map<String, String> offStored = new HashMap<>();
			offStored.put("outfit.C", "a=Light/Heavy;w=84;sa=Acumen;by=code;asked=0");
			check(!pick(name, 1, SORC, C, false, List.of(), 0, offStored).armor().equals("Light/Heavy"), "7: a kept off variant is chosen anew");
		}
		// 8) Two parts of variant 3 (Demon) owned -> Demon, whatever the roll; Demon Tunic worn alone -> Demon too.
		{
			int demon = 0;
			int chest = 0;
			for (int i = 0; i < 200; i++)
			{
				demon += pick("Own" + i, i / 199.0, SORC, C, false, List.of(441, 472), 0, new HashMap<>()).armor().equals("19") ? 1 : 0;
				chest += pick("Own" + i, i / 199.0, SORC, C, false, List.of(441), 441, new HashMap<>()).armor().equals("19") ? 1 : 0;
			}
			check(demon == 200, "8: two Demon parts -> Demon (" + demon + " / 200)");
			check(chest == 200, "8: Demon Tunic worn -> Demon (" + chest + " / 200)");
			int one = 0;
			for (int i = 0; i < 200; i++)
			{
				one += pick("Own" + i, 0, SORC, C, false, List.of(2459), 0, new HashMap<>()).armor().equals("19") ? 1 : 0;
			}
			check(one < 200, "8: one Demon glove in the bag does not decide (" + one + " / 200 Demon)");
			check(pick("Own1", 0, SORC, C, false, List.of(7888), 0, new HashMap<>()).weapon() == 7888, "8: an owned Ecliptic Sword -> its variant and that id");
		}
		// 9) The model's answer.
		{
			final Map<String, String> career = new HashMap<>();
			final AiOutfit.Pick code = pick("Asker", 0, SORC, C, false, List.of(), 0, career);
			final List<AiOutfit.Option> opts = AiOutfit.options(SORC, C, false, code, id -> "Item" + id);
			check((opts.size() >= 2) && (opts.size() <= 4), "9: 2-4 options (" + opts.size() + ")");
			check(AiOutfit.codeIndex(opts, code) >= 0, "9: the code's pick is an option");
			boolean noOff = true;
			for (AiOutfit.Option o : opts)
			{
				noOff &= !o.armor().equals("Light/Heavy");
			}
			check(noOff, "9: no off variant among the options");
			final String q = AiOutfit.question("Sorcerer", 40, C, "любопытный", opts);
			System.out.println("     question:\n" + q.replace("\n", "\n     "));
			check(q.contains("Sorcerer") && q.contains("40") && q.contains("C-грейд") && q.contains("любопытный") && q.contains("1) ") && q.contains("2) ") && q.contains("[Acumen]"), "9: the question has class, level, grade, traits, numbered options, SA");
			check(AiOutfit.schema(opts.size()).contains("\"maximum\":" + opts.size()), "9: schema limits the number");
			final AiOutfit.Option second = opts.get(1);
			final AiOutfit.Pick m = AiOutfit.applyAnswer(AiData.parseJson("{\"choice\": 2}"), opts, code, false, career::put);
			check(m.by().equals("model") && m.asked() && m.armor().equals(second.armor()) && (m.weapon() == second.weapon()), "9: answer 2 -> by=model, option 2 (" + m + ")");
			check(career.get("outfit.C").equals(m.encode()) && career.get("outfit.C").contains("by=model;asked=1"), "9: model's choice written");
			check(pick("Asker", 0, SORC, C, false, List.of(), 0, career).equals(m), "9: model's choice kept by pick");
			for (Object bad : new Object[]
			{
				AiData.parseJson("{\"choice\": 7}"),
				AiData.parseJson("{\"choice\": 0}"),
				AiData.parseJson("{\"choice\": 1.5}"),
				AiData.parseJson("{\"choice\": \"мусор\"}"),
				AiData.parseJson("\"abc\""),
				AiData.parseJson("{\"other\": 2}")
			})
			{
				final Map<String, String> c2 = new HashMap<>();
				final AiOutfit.Pick r = AiOutfit.applyAnswer(bad, opts, code, false, c2::put);
				check(r.by().equals("code") && r.armor().equals(code.armor()) && (r.weapon() == code.weapon()) && r.asked(), "9: answer " + bad + " -> the code's choice, asked");
			}
			final Map<String, String> c3 = new HashMap<>();
			final AiOutfit.Pick none = AiOutfit.applyAnswer(null, opts, code, false, c3::put);
			check(none.equals(code) && !none.asked() && c3.isEmpty(), "9: no answer (null) -> the code's choice, may be asked again");
			final AiOutfit.Pick late = AiOutfit.applyAnswer(AiData.parseJson("{\"choice\": 2}"), opts, code, true, c3::put);
			check(late.by().equals("code") && late.armor().equals(code.armor()) && late.asked(), "9: answer after the first part was bought -> not applied");
			final AiOutfit.Variant codeArmor = armorByKey(AiOutfit.gradePlan(SORC, C, false), code.armor());
			check(AiOutfit.committed(SORC, C, false, code, List.of(AiOutfit.partsOf(codeArmor).get(0))) && !AiOutfit.committed(SORC, C, false, code, List.of(5716)), "9: committed - a part of the pick owned");
			check(AiOutfit.applyAnswer(Double.valueOf(2), opts, code, false, (k, v) -> {}).by().equals("model"), "9: a bare number 2 -> model");
			check(AiOutfit.traitsText(new AiPersona.Traits(0.2, 0.8, 0.5, 0.7, 0.5, 0.9, 0)).contains("любопытный"), "9: traits in words");
		}
		// 10) plan(): set1 / set2 / weapons / jewels / shields; a KB without class_plan - the role's plan.
		{
			final AiData.GearPlan role = AiData.gearPlan("NUKER", C);
			check(role != null, "10: the server KB has the NUKER C plan (run from server\\game)");
			final AiOutfit.Pick divine = new AiOutfit.Pick(C, "20", 198, "Acumen", "code", false);
			final AiData.GearPlan p = AiOutfit.plan(SORC, "NUKER", divine, C);
			check(p.set1().equals(Set.of(442, 473, 2463)) && p.set1Name().equals("Divine Set"), "10: set1 = the choice (Divine)");
			check(p.set2().equals(Set.of(441, 472, 2459)), "10: set2 = the next allowed (Demon)");
			check(p.weapons().get(0) == 198 && p.weapons().containsAll(List.of(84, 201, 145, 7888, 192)) && (p.weapons().size() == 6), "10: weapons - the choice first, then the rest (" + p.weapons() + ")");
			check(p.jewels().equals(List.of(919, 119, 917, 855, 857, 854, 886, 888, 885)), "10: jewels from jewels_common C");
			check((role != null) && p.shields().equals(role.shields()), "10: shields as in the role's plan");
			final AiData.GearPlan last = AiOutfit.plan(SORC, "NUKER", new AiOutfit.Pick(C, "19", 84, "Acumen", "code", false), C);
			check(last.set2().equals(Set.of(439, 471, 2454)), "10: choice is the last allowed -> set2 = the first (Karmian)");
			final AiData.GearPlan none = AiOutfit.plan(SORC, "NUKER", null, C);
			check(none.set1().equals(Set.of(439, 471, 2454)) && none.set2().equals(Set.of(442, 473, 2463)) && none.weapons().get(0) == 84, "10: no pick - the table's first");
			check(!p.set1().contains(60) && !p.set2().contains(60), "10: the off variant is in no set");
			check(AiOutfit.plan(4, "TANK", null, C) == AiData.gearPlan("TANK", C), "10: a class without a table - the role's plan");
			AiOutfit.WeaponVariant ecliptic = null;
			for (AiOutfit.WeaponVariant w : AiOutfit.gradePlan(SORC, C, false).weapons())
			{
				ecliptic = w.ids().contains(7888) ? w : ecliptic;
			}
			check((ecliptic != null) && AiOutfit.saFor(AiOutfit.classPlan(SORC), ecliptic).equals(List.of("Empower", "Magic Power")), "10: saFor - the variant's SA in the class order");
			check(AiOutfit.lsOrder(SORC).size() == 2 && AiOutfit.lsOrder(SORC).get(0).name().equals("Item Skill: Wild Magic"), "10: lsOrder");
			check(AiOutfit.epicRank(6658) == 0 && AiOutfit.epicRank(8191) == 7 && AiOutfit.epicRank(919) == -1, "10: epicRank");
			AiOutfit.load(AiData.parseJson("{\"roles\": {}, \"sets\": {}}"));
			check(!AiOutfit.hasPlan() && AiOutfit.classKey(List.of(12, 11, 10)) == -1, "10: KB without class_plan - no class table");
			check(AiOutfit.plan(-1, "NUKER", null, C) == role && AiOutfit.plan(SORC, "NUKER", divine, C) == role, "10: KB without class_plan - plan() is the role's plan");
			check(AiOutfit.pick("X", 0.5, SORC, C, false, List.of(), 0, k -> null, (k, v) -> {}) == null, "10: KB without class_plan - no pick");
			AiOutfit.reset();
			check(!AiOutfit.hasPlan(), "10: reset");
			AiOutfit.load(root);
		}
		// 11) A fighter without the 2nd profession, level 25, heading for Warlord: weapons and armor from "pre".
		{
			final int key = AiOutfit.classKey(List.of(3, 1, 0));
			final int grade = AiBrain.gradeForLevel(25);
			check(grade == 1, "11: level 25 -> D");
			final Map<String, String> career = new HashMap<>();
			final AiOutfit.Pick p = pick("Fighter25", 0.5, key, grade, true, List.of(), 0, career);
			check(p.armor().equals("3") && p.weapon() == 297, "11: pick from pre D - Brigandine, Glaive (" + p + ")");
			final AiData.GearPlan plan = AiOutfit.plan(key, "POLEARM", p, grade, true);
			check(plan.set1().equals(Set.of(352, 2378, 2411)) && plan.weapons().equals(List.of(297)), "11: plan from pre D (" + plan.set1() + ", " + plan.weapons() + ")");
			final AiData.GearPlan after = AiOutfit.plan(key, "POLEARM", null, grade, false);
			check(after.set1().equals(Set.of(58, 59, 47)) && after.weapons().equals(List.of(292)), "11: with the 2nd profession - grades D");
			career.put("outfit.D", p.withAsked().encode());
			final AiOutfit.Pick re = pick("Fighter25", 0.5, key, grade, false, List.of(), 0, career);
			check(re.weapon() == 292, "11: after the 2nd profession the pre pick is gone from the list - chosen anew (" + re + ")");
			check(!re.asked() && !career.get("outfit.D").contains("asked=1"), "11: the pick made anew is not asked yet (review 10)");
			check(AiOutfit.gradePlan(key, 2, true) == AiOutfit.gradePlan(key, 2, false), "11: pre has no C - grades C");
			check(AiOutfit.plan(key, "POLEARM", null, 0, true).weapons().equals(List.of(2501)), "11: No grade from pre");
		}
		// Smoke on the real kb\class_gear.json when the generator has written the class table.
		if (args.length > 1)
		{
			final Path real = Path.of(args[1]);
			final Object kb = Files.exists(real) ? fixture(args[1]) : null;
			if ((kb == null) || !(AiData.get(kb, "class_plan") instanceof Map))
			{
				System.out.println("     smoke: SKIPPED - " + real + " has no class_plan yet");
			}
			else
			{
				smoke(kb);
			}
		}
	}

	static AiOutfit.Variant armorByKey(AiOutfit.GradePlan gp, String key)
	{
		for (AiOutfit.Variant v : gp.armor())
		{
			if (v.key().equals(key))
			{
				return v;
			}
		}
		return null;
	}

	static void smoke(Object kb)
	{
		AiOutfit.load(kb);
		// AiOutfit.reachable reads the Sealed pieces of Mammon's lists too: AiData.loadKb (run) loaded them from data\multisell of server\game.
		final AiOutfit.Kb k = AiOutfit.kb();
		check(!k.plans().isEmpty(), "smoke: real class table loaded (" + k.plans().size() + " classes, " + k.sets().sets().size() + " sets)");
		int picks = 0;
		int broken = 0;
		int closedPicks = 0;
		int closedVariants = 0;
		final Set<String> closedNames = new java.util.TreeSet<>();
		final List<String> problems = new ArrayList<>();
		for (AiOutfit.ClassPlan cp : k.plans().values())
		{
			for (boolean pre : new boolean[]
			{
				false,
				true
			})
			{
				for (int g = 0; g <= 5; g++)
				{
					final AiOutfit.GradePlan gp = AiOutfit.gradePlan(cp.classId(), g, pre);
					if (gp == null)
					{
						continue;
					}
					for (AiOutfit.Variant v : gp.armor())
					{
						if ((v.set() > 0) && (k.sets().get(v.set()) == null))
						{
							broken++;
							problems.add(cp.name() + " " + g + ": set " + v.set() + " not in sets");
						}
					}
					final List<AiOutfit.Variant> open = AiOutfit.openArmor(gp.allowed());
					for (AiOutfit.Variant v : gp.allowed())
					{
						if (!open.contains(v))
						{
							closedVariants++;
							closedNames.add(v.name());
						}
					}
					final List<AiOutfit.WeaponVariant> openWeapons = AiOutfit.openWeapons(gp.weapons());
					for (int i = 0; i < 20; i++)
					{
						final Map<String, String> career = new HashMap<>();
						final AiOutfit.Pick p = AiOutfit.pick("Smoke" + i, i / 19.0, cp.classId(), g, pre, List.of(), 0, career::get, career::put);
						picks++;
						if ((p == null) || (!gp.allowed().isEmpty() && p.armor().isEmpty()) || (!gp.weapons().isEmpty() && (p.weapon() <= 0)))
						{
							broken++;
							problems.add(cp.name() + " " + g + (pre ? " pre" : "") + ": bad pick " + p);
						}
						// Review 8: nothing owned - never a variant with a part the bot cannot get (when the grade has another one).
						final AiOutfit.Variant av = p == null ? null : armorByKey(gp, p.armor());
						final boolean weaponOpen = (p == null) || gp.weapons().isEmpty() || (openWeapons.size() == gp.weapons().size()) || (AiOutfit.reachable(p.weapon()) && openWeapons.stream().anyMatch(w -> w.ids().contains(p.weapon())));
						if (((av != null) && !open.contains(av)) || !weaponOpen)
						{
							closedPicks++;
							problems.add(cp.name() + " " + g + (pre ? " pre" : "") + ": picked a variant it cannot get " + p);
						}
						final AiData.GearPlan plan = AiOutfit.plan(cp.classId(), "", p, g, pre);
						if ((plan != null) && (open.size() > 1) && (open.size() < gp.allowed().size()))
						{
							for (int id : plan.set2())
							{
								if (!AiOutfit.reachable(id))
								{
									closedPicks++;
									problems.add(cp.name() + " " + g + ": set 2 with a part it cannot get " + plan.set2Name());
									break;
								}
							}
						}
						if (plan == null)
						{
							broken++;
							problems.add(cp.name() + " " + g + ": no plan");
						}
					}
				}
			}
		}
		System.out.println("     smoke: " + picks + " picks" + (problems.isEmpty() ? "" : ", problems: " + problems.subList(0, Math.min(10, problems.size()))));
		System.out.println("     smoke: " + closedVariants + " allowed variants with a part no bot can get: " + closedNames);
		check((picks > 0) && (broken == 0), "smoke: every class / grade picks and plans (" + picks + " picks, " + broken + " broken)");
		check((picks > 0) && (closedPicks == 0), "smoke: none of " + picks + " picks (nothing owned) on a variant with a part it cannot get, nor set 2 (" + closedPicks + ")");
		check(closedVariants > 0, "smoke: the table has variants no bot can get - the check is not empty (" + closedVariants + ")");
		// Owned parts of such a variant: it is taken; kept with nothing of it owned - chosen anew.
		boolean ownedTaken = false;
		for (AiOutfit.ClassPlan cp : k.plans().values())
		{
			for (int g = 0; (g <= 5) && !ownedTaken; g++)
			{
				final AiOutfit.GradePlan gp = AiOutfit.gradePlan(cp.classId(), g, false);
				if (gp == null)
				{
					continue;
				}
				final List<AiOutfit.Variant> open = AiOutfit.openArmor(gp.allowed());
				for (AiOutfit.Variant v : gp.allowed())
				{
					final List<Integer> parts = AiOutfit.partsOf(v);
					if (!open.contains(v) && (parts.size() >= 2))
					{
						final Map<String, String> career = new HashMap<>();
						final AiOutfit.Pick p = AiOutfit.pick("Owner", 0, cp.classId(), g, false, parts.subList(0, 2), 0, career::get, career::put);
						check(p.armor().equals(v.key()), "smoke: two owned parts of " + v.name() + " (" + cp.name() + ") - the variant is taken (" + p.armor() + ")");
						final Map<String, String> kept = new HashMap<>();
						kept.put(AiOutfit.careerKey(g), new AiOutfit.Pick(g, v.key(), p.weapon(), p.sa(), "code", true).encode());
						final AiOutfit.Pick anew = AiOutfit.pick("Owner", 0, cp.classId(), g, false, List.of(), 0, kept::get, kept::put);
						check(!anew.armor().equals(v.key()) && !anew.asked(), "smoke: kept " + v.name() + " with nothing of it owned - chosen anew, not asked (" + anew + ")");
						ownedTaken = true;
						break;
					}
				}
			}
		}
		check(ownedTaken, "smoke: a variant no bot can get, owned - tested");
	}
}
