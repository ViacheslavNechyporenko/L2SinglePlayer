package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * ADR-0074 harness (owner quiz 16.12: "the weapon first", "the 3rd profession when the gear is C or better", "use and the queue" of the craft
 * goals). On the real kb\*.json (copies in data\aibots\kb of the run folder), without the game: what is hard to get (the table of the weapon
 * recipes), the best weapon a bot can get, the trips of a fighter / a mage of 45, the bots of 55, 65 and 78, the hours of stock and the CP potions,
 * the special ability and the re-roll, the jewels, the saving for the profession, the order of the goals, the crowd, 300 bots of a role.
 * The spoiled copies of the sources (a rule taken out) are compiled and run by run.ps1: each must fail here.
 */
public class MoneyOrderTest
{
	static int ok;
	static int bad;
	static final int D = 1;
	static final int C = 2;
	static final int B = 3;
	static final int A = 4;
	static final String[] ROLES =
	{
		"TANK",
		"WARRIOR",
		"DUELIST",
		"POLEARM",
		"DESTROYER",
		"DAGGER",
		"ARCHER",
		"FIST",
		"DWARF_LIGHT",
		"DWARF_HEAVY",
		"NUKER",
		"SUMMONER",
		"HEALER",
		"BUFFER"
	};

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

	// ---------------------------------------------------------------- the snapshots

	static AiBrain.Profile profile(String role)
	{
		return switch (role)
		{
			case "TANK" -> new AiBrain.Profile(List.of("SWORD1H", "BLUNT1H"), "HEAVY", true, false, role);
			case "WARRIOR" -> new AiBrain.Profile(List.of("SWORD2H", "BLUNT2H", "POLE"), "HEAVY", false, false, role);
			case "DUELIST" -> new AiBrain.Profile(List.of("DUAL", "SWORD2H", "SWORD1H"), "HEAVY", false, false, role);
			case "POLEARM" -> new AiBrain.Profile(List.of("POLE", "SWORD2H", "BLUNT2H"), "HEAVY", false, false, role);
			case "DESTROYER" -> new AiBrain.Profile(List.of("BLUNT2H", "SWORD2H", "POLE"), "HEAVY", false, false, role);
			case "DAGGER" -> new AiBrain.Profile(List.of("DAGGER"), "LIGHT", false, false, role);
			case "ARCHER" -> new AiBrain.Profile(List.of("BOW"), "LIGHT", false, false, role);
			case "FIST" -> new AiBrain.Profile(List.of("FIST"), "LIGHT", false, false, role);
			case "DWARF_LIGHT" -> new AiBrain.Profile(List.of("BLUNT1H", "SWORD1H", "DAGGER"), "LIGHT", true, false, role);
			case "DWARF_HEAVY" -> new AiBrain.Profile(List.of("BLUNT1H", "SWORD1H", "BLUNT2H"), "HEAVY", true, false, role);
			default -> new AiBrain.Profile(List.of("MAGIC"), "MAGIC", false, true, role);
		};
	}

	/** A bot in a grade all over: the plan's first weapon of {@code weapon}, its set 1 of {@code armor}; the places left empty are filled in that grade. */
	static long[] wear(AiBrain.Profile p, int level, int weapon, int armor)
	{
		final long[] worn = new long[AiBrain.SLOTS.length];
		final List<Integer> ids = new ArrayList<>();
		ids.add(p.plan(weapon).weapons().get(0));
		ids.addAll(p.plan(armor).set1());
		for (int id : ids)
		{
			final AiData.Gear g = AiData.getGear(id);
			final int i = AiBrain.worstSlot(g.slot(), worn);
			worn[i] = Math.max(1, AiBrain.score(g, p, level));
			if (g.full())
			{
				worn[2] = worn[i];
			}
		}
		for (int i = 1; i < worn.length; i++)
		{
			if ((worn[i] == 0) && (p.shield() || !AiBrain.SLOTS[i].equals("shield")))
			{
				worn[i] = (armor * 1_000_000_000L) + 999_000_000L; // The best of the grade: only a higher grade is better.
			}
		}
		return worn;
	}

	/** {@code prof} - the profession due (0 - the 1st ... 2 - the 3rd, -1 - none); the saving as AiSocial.snapshot counts it. */
	static AiBrain.Snapshot snap(String role, int level, int weapon, int armor, int adena, int bank, int prof, Map<Integer, Integer> more)
	{
		final AiBrain.Profile p = profile(role);
		final long[] worn = wear(p, level, weapon, armor);
		final Map<Integer, Integer> wh = new HashMap<>();
		if (bank > 0)
		{
			wh.put(57, bank);
		}
		final int fund = prof < 0 ? 0 : AiBrain.professionFund(prof, level, weapon, AiCraftGrade.setGrade(p, worn));
		return new AiBrain.Snapshot(level, p, adena, new HashMap<>(more), wh, worn, weapon, role.equals("ARCHER"), 0, 0, 0, false, 0, 0, 0, fund);
	}

	static AiBrain.Snapshot snap(String role, int level, int weapon, int armor, int adena)
	{
		return snap(role, level, weapon, armor, adena, 0, -1, Map.of());
	}

	static AiBrain.Snapshot worn(AiBrain.Snapshot s, long[] worn)
	{
		return new AiBrain.Snapshot(s.level(), s.profile(), s.adena(), s.bag(), s.wh(), worn, s.weaponGrade(), s.bow(), 0, 0, 0, false, 0, 0, 0, s.professionFund());
	}

	/** The same bot with the worst weapon of a grade in its hand. */
	static AiBrain.Snapshot weaponWorn(AiBrain.Snapshot s, int grade)
	{
		final long[] worn = s.worn().clone();
		worn[0] = (grade * 1_000_000_000L) + 1;
		return new AiBrain.Snapshot(s.level(), s.profile(), s.adena(), s.bag(), s.wh(), worn, grade, s.bow(), 0, 0, 0, false, 0, 0, 0, s.professionFund());
	}

	/** The wiring by the text: what the pure rules above cannot see. */
	static void wiring(java.nio.file.Path src) throws Exception
	{
		System.out.println("W the wiring by the text");
		final String[][] rules =
		{
			{"AiTrip", "final boolean tooSoon = !plan.isEmpty() && !_forced && !cheap && !urgent && !weaponDue &&", "the hourly pause does not hold the trip for the weapon"},
			{"AiTrip", "AiGearDeal.weaponTripDue(snap, plan.gmGear(), sinceLast)", "the trip for the weapon by the gear of the plan"},
			{"AiTrip", "AiGearDeal.noteSaving(_bot.getName(), snap);", "the trip check tells the Market"},
			{"AiTrip", "if (AiGearDeal.jewelWaits(s, _wish.item(), cost))", "CRAFT_BUY: no jewel before the weapon"},
			{"AiTrip", "AiBrain.planTrip(snap, _bot.getCareer().saveShare(), rates, _gear.weaponUnsold())", "the plan knows of a weapon nobody sold"},
			{"AiTripGear", "_unsold.put(itemId, System.currentTimeMillis() + FAILED_PAUSE_MS);", "a failed purchase of a weapon pauses it"},
			{"AiBazaarBot", "return AiGearDeal.marketLimit(_bot.getName(), null, null, funds(p));", "every deal of the Market within the limit"},
			{"AiBazaarBot", "price > AiGearDeal.marketLimit(_bot.getName(), g, worn, funds)", "buyGear: the limit by the piece"},
			{"AiBazaarBot", "!AiGearDeal.stockWaits(p.getName())", "the stock of S waits"},
			{"AiBazaarBot", "AiSocial.weaponGrade(p), AiCraftGrade.setGrade(prof, worn)", "the spare after the saving by the set"},
			{"AiSocial", "AiBrain.professionFund(player.getPlayerClass().level(), player.getLevel(), weaponGrade(player), AiCraftGrade.setGrade(profile, worn))", "the snapshot: the saving by the set"},
		};
		for (String[] r : rules)
		{
			final String text = java.nio.file.Files.readString(src.resolve(r[0] + ".java"));
			check(text.contains(r[1]), r[0] + ": " + r[2]);
		}
		final String trip = java.nio.file.Files.readString(src.resolve("AiTrip.java"));
		check(trip.split("_gear\\.unpaused\\(AiBrain\\.planTrip\\(", -1).length == trip.split("_gear\\.weaponUnsold\\(\\)", -1).length, "AiTrip: every plan knows of it");
	}

	static String name(int id)
	{
		final AiData.Gear g = AiData.getGear(id);
		return g == null ? "item " + id : g.name() + " (" + AiCraft.gradeName(g.grade()) + ")";
	}

	static AiData.Gear weaponOf(AiBrain.TripPlan plan)
	{
		for (int id : plan.gmGear())
		{
			final AiData.Gear g = AiData.getGear(id);
			if (g.slot().equals("weapon"))
			{
				return g;
			}
		}
		return null;
	}

	static long gearPrice(AiBrain.TripPlan plan)
	{
		long sum = 0;
		for (int id : plan.gmGear())
		{
			sum += AiGearDeal.townPrice(AiData.getGear(id));
		}
		return sum;
	}

	static long supplyPrice(AiBrain.TripPlan plan)
	{
		long sum = 0;
		for (Map.Entry<Integer, Integer> e : plan.supplies().entrySet())
		{
			sum += (long) AiSupply.price(e.getKey()) * e.getValue();
		}
		return sum;
	}

	static AiSupply.Line line(AiBrain.Snapshot s, AiSupply.Rates r, int itemId)
	{
		return AiSupply.lines(s, r).stream().filter(l -> l.itemId() == itemId).findFirst().orElseThrow();
	}

	/** ADR-0074: the leftover of the trip that buys the weapon pays for its shots (an hour at least), it does not go to the bank. */
	static void shots(String who, AiBrain.Snapshot s)
	{
		final int n = AiBrain.planTrip(s, 40, RICH).supplies().getOrDefault(AiBrain.shotFor(s.profile(), C), 0);
		check(n > 0, who + ": C shots for the new weapon (" + n + ")");
	}

	/** The meter of a bot that earns far more than it burns: 12 hours of stock by the old rule. */
	static final AiSupply.Rates RICH = new AiSupply.Rates(Map.of(), 1e9);

	static void setShop(boolean open) throws Exception
	{
		final Field f = AiLife.class.getDeclaredField("_gmShop");
		f.setAccessible(true);
		f.setBoolean(null, open);
	}

	@SuppressWarnings("unchecked")
	static Map<String, Integer> sticky() throws Exception
	{
		final Field f = AiCraft.class.getDeclaredField("STICKY");
		f.setAccessible(true);
		return (Map<String, Integer>) f.get(null);
	}

	/**
	 * The surplus of the other bots (AiMarket.offered): with {@code open} - every material, ore, gem and crystal of the KB, as in a world of hundreds
	 * of bots (nobody sells the recipes and the key parts); else nothing.
	 */
	static void market(boolean open) throws Exception
	{
		final Map<Integer, Integer> goods = new HashMap<>();
		for (AiData.Recipe r : open ? allRecipes() : List.<AiData.Recipe> of())
		{
			for (int[] ing : r.ingredients())
			{
				final AiData.Good g = AiData.getGood(ing[0]);
				if ((g != null) && !g.cls().equals("recipe") && !g.cls().equals("part"))
				{
					goods.put(g.id(), 1_000);
				}
			}
		}
		final Field f = AiMarket.class.getDeclaredField("_surplus");
		f.setAccessible(true);
		f.set(null, Map.of("Seller", goods));
		final Field at = AiMarket.class.getDeclaredField("_surplusAt");
		at.setAccessible(true);
		at.setLong(null, Long.MAX_VALUE / 2);
	}

	/** The recipes of the gear and of the Resource Crafter. */
	static List<AiData.Recipe> allRecipes()
	{
		final List<AiData.Recipe> out = new ArrayList<>();
		for (AiData.Gear g : AiData.getAllGear())
		{
			g.recipes().stream().map(AiData::getRecipe).filter(java.util.Objects::nonNull).forEach(out::add);
		}
		for (List<Integer> page : AiData.getCrafter(AiCraftChain.RESOURCE_CRAFTER).pages())
		{
			page.stream().map(AiData::getRecipe).filter(java.util.Objects::nonNull).forEach(out::add);
		}
		return out;
	}

	// ---------------------------------------------------------------- 1. hard recipes, the best weapon

	static double chance(AiData.Recipe r)
	{
		return AiData.getFarmMobs(r.recipeItem()).stream().mapToDouble(AiData.FarmMob::chance).max().orElse(0);
	}

	static void recipes()
	{
		System.out.println("R the recipes of the weapons: the best drop chance in the KB, % at x1 (hard: below " + AiCraft.HARD_CHANCE + ")");
		final Map<Integer, int[]> count = new TreeMap<>();
		final AiBrain.Snapshot s = snap("WARRIOR", 80, C, C, 0);
		boolean rule = true;
		for (AiData.Gear g : AiData.getAllGear())
		{
			if (!g.slot().equals("weapon") || g.recipes().isEmpty() || (g.grade() < B))
			{
				continue;
			}
			final StringBuilder row = new StringBuilder();
			for (int rid : g.recipes())
			{
				final AiData.Recipe r = AiData.getRecipe(rid);
				final boolean hard = AiCraft.hard(g, r, s);
				final String from = AiCraftChain.source(r.recipeItem(), s.level());
				final int[] n = count.computeIfAbsent(g.grade(), k -> new int[2]);
				n[0]++;
				n[1] += hard ? 1 : 0;
				row.append("  ").append(r.rate()).append("%: ").append(chance(r)).append(from == null ? "" : " " + from).append(hard ? " HARD" : "");
				rule &= hard == ((chance(r) < 0.05) && ((from == null) || from.startsWith("zone")));
			}
			System.out.println("     " + AiCraft.gradeName(g.grade()) + " " + g.name() + ":" + row);
		}
		count.forEach((g, n) -> System.out.println("     " + AiCraft.gradeName(g) + ": recipes " + n[0] + ", hard " + n[1]));
		check(rule, "hard = below 0.05% and no merchant, no quest, no bot with it");
		check((count.get(B)[1] * 100) >= (count.get(B)[0] * 75), "B weapons: 3 of 4 recipes or more are hard (" + count.get(B)[1] + " of " + count.get(B)[0] + ")");
		final AiData.Gear keshanberk = AiData.getAllGear().stream().filter(g -> g.name().equals("Keshanberk")).findFirst().orElseThrow();
		final AiData.Recipe r = AiData.getRecipe(keshanberk.recipes().get(0));
		check(AiCraft.hard(keshanberk, r, s), "Keshanberk: hard");
		check(!AiCraft.hard(keshanberk, r, snap("WARRIOR", 80, C, C, 0, 0, -1, Map.of(r.recipeItem(), 1))), "Keshanberk with its recipe in the bag: not hard");
		System.out.println("     the best weapon a bot can get (AiCraftGrade.weaponReach):");
		for (String role : ROLES)
		{
			final int at45 = AiCraftGrade.weaponReach(snap(role, 45, D, D, 0));
			final int at55 = AiCraftGrade.weaponReach(snap(role, 55, C, C, 0));
			final int at65 = AiCraftGrade.weaponReach(snap(role, 65, C, C, 0));
			final int at78 = AiCraftGrade.weaponReach(snap(role, 78, C, C, 0));
			final boolean recipe = profile(role).plan(A).weapons().stream().anyMatch(id -> !AiData.getGear(id).recipes().isEmpty());
			final boolean bOpen = !AiCraftGrade.openRecipes(snap(role, 55, C, C, 0), B).isEmpty();
			System.out.println("     " + role + ": 45 " + AiCraft.gradeName(at45) + ", 55 " + AiCraft.gradeName(at55) + (bOpen ? " (a B weapon of the plan has a recipe that drops)" : "") + ", 65 " + AiCraft.gradeName(at65) + ", 78 " + AiCraft.gradeName(at78));
			check((at45 == C) && (at55 == C) && (at65 == (recipe ? A : C)) && (at78 == at65), role + ": 45 and 55 - C, 61+ - " + (recipe ? "A (a recipe of the plan drops)" : "C (no weapon of the A plan has a recipe)"));
		}
		check(AiCraftGrade.weaponReach(snap("WARRIOR", 25, 0, 0, 0)) == D, "Lv 25: D");
		check(!AiGearDeal.weaponBehind(snap("WARRIOR", 15, 0, 0, 0)), "Lv 15: never behind");
	}

	// ---------------------------------------------------------------- 2. the trips

	/** A bot with a weapon below C and the money: the weapon is bought on this trip, the whole trip is within its means. */
	static void buysWeapon(String who, AiBrain.Snapshot s)
	{
		final AiBrain.TripPlan plan = AiBrain.planTrip(s, 40, RICH);
		final AiData.Gear w = weaponOf(plan);
		System.out.println("     " + who + ": supplies " + supplyPrice(plan) + ", gear " + plan.gmGear().stream().map(MoneyOrderTest::name).toList() + " " + gearPrice(plan) + ", from the bank " + plan.fromBank() + " + " + plan.supplyFromBank() + " [" + plan.reason() + "]");
		check(AiGearDeal.weaponBehind(s) && AiGearDeal.weaponNow(s), who + ": the weapon is behind and the money is there");
		check((w != null) && (w.grade() == C), who + ": a C weapon is bought (" + (w == null ? "none" : w.name()) + ")");
		check((supplyPrice(plan) + gearPrice(plan)) <= (s.adena() + s.bank()), who + ": the consumables and the gear cost no more than the bag and the bank");
		check(AiBrain.gearNeed(s, plan) != null, who + ": the weapon is a need of its own (" + AiBrain.gearNeed(s, plan) + ")");
		check(AiGearDeal.weaponTripDue(s, plan.gmGear(), 10 * 60_000L) && !AiGearDeal.weaponTripDue(s, plan.gmGear(), (10 * 60_000L) - 1), who + ": the trip waits 10 minutes after the last one, not an hour");
		check(!AiGearDeal.weaponTripDue(s, List.of(), 3_600_000L), who + ": a weapon nobody sold (taken out of the list) makes no trip");
		if (s.bank() > 0)
		{
			check((plan.fromBank() + plan.supplyFromBank()) >= ((supplyPrice(plan) + gearPrice(plan)) - s.adena()), who + ": what the bag lacks comes out of the bank");
			check((plan.fromBank() + plan.supplyFromBank()) <= s.bank(), who + ": not more than the bank has");
		}
	}

	static void trips() throws Exception
	{
		System.out.println("T the trips: the weapon first");
		buysWeapon("fighter 45, D weapon, 2 500 000 in the bag", snap("WARRIOR", 45, D, D, 2_500_000));
		buysWeapon("fighter 45, D weapon, 100 000 + 2 400 000 in the bank", snap("WARRIOR", 45, D, D, 100_000, 2_400_000, -1, Map.of()));
		buysWeapon("mage 45, D weapon, 2 500 000", snap("NUKER", 45, D, D, 2_500_000));
		buysWeapon("fighter 45, D weapon, 2 300 000 - the price and 10 000 more", snap("WARRIOR", 45, D, D, 2_300_000));
		shots("fighter 45, D weapon, 2 500 000", snap("WARRIOR", 45, D, D, 2_500_000));
		buysWeapon("archer 45, D bow, 2 500 000", snap("ARCHER", 45, D, D, 2_500_000));
		buysWeapon("fighter 55, D weapon, 2 600 000", snap("WARRIOR", 55, D, C, 2_600_000));
		final AiBrain.Snapshot poor = snap("WARRIOR", 45, D, D, 300_000);
		final AiBrain.TripPlan plan = AiBrain.planTrip(poor, 40, RICH);
		System.out.println("     fighter 45, 300 000: " + plan.gmGear().stream().map(MoneyOrderTest::name).toList() + " [" + plan.reason() + "]");
		final long price = AiGearDeal.townWeaponPrice(poor.profile(), C);
		check(AiGearDeal.weaponBehind(poor) && !AiGearDeal.weaponNow(poor) && (weaponOf(plan) == null), "fighter 45 with 300 000: behind, no weapon bought yet");
		check((price > (4L * 300_000)) && plan.reason().contains("the weapon first: saving for a C weapon"), "fighter 45 with 300 000: saves for a C weapon (" + price + ") though it costs more than 4 times the fund");
		check(plan.gmGear().stream().allMatch(id -> AiGearDeal.townPrice(AiData.getGear(id)) <= (price / 20)), "fighter 45 with 300 000: buys only things below 1/20 of the weapon");
		check(!AiGearDeal.weaponTripDue(poor, plan.gmGear(), 3_600_000L), "fighter 45 with 300 000: no trip for the weapon");
		final AiBrain.Snapshot mid = snap("WARRIOR", 45, D, D, 2_000_000);
		final AiBrain.TripPlan midPlan = AiBrain.planTrip(mid, 40, RICH);
		System.out.println("     fighter 45, 2 000 000: " + midPlan.gmGear().stream().map(MoneyOrderTest::name).toList() + " [" + midPlan.reason() + "]");
		check(midPlan.gmGear().stream().allMatch(id -> AiGearDeal.townPrice(AiData.getGear(id)) <= (price / 20)), "fighter 45 with 2 000 000: the money is kept for the weapon, no C armor");
		// Review 16.12: the saving for C does not go on a weapon in between; No grade in the hand - a cheap D is a step.
		final AiBrain.Snapshot noGrade = weaponWorn(snap("WARRIOR", 45, D, D, 1_900_000), 0);
		final AiBrain.TripPlan step = AiBrain.planTrip(noGrade, 40, RICH);
		System.out.println("     fighter 45, No grade weapon, 1 900 000: " + step.gmGear().stream().map(MoneyOrderTest::name).toList());
		check((weaponOf(step) != null) && (weaponOf(step).grade() == D) && (AiGearDeal.townPrice(weaponOf(step)) <= (price / AiGearDeal.STEP_PART)), "fighter 45, No grade, 1 900 000: a D weapon for 1/" + AiGearDeal.STEP_PART + " of the C price at most (" + (weaponOf(step) == null ? "none" : weaponOf(step).name() + " " + AiGearDeal.townPrice(weaponOf(step))) + ")");
		for (int level : new int[]
		{
			45,
			65
		})
		{
			final AiBrain.TripPlan same = AiBrain.planTrip(weaponWorn(snap("WARRIOR", level, D, D, 2_000_000), D), 40, RICH);
			check((weaponOf(same) == null) || (AiGearDeal.townPrice(weaponOf(same)) <= (price / AiGearDeal.SAVING_PART)), "fighter " + level + " with the worst D weapon, 2 000 000: no better D (" + (weaponOf(same) == null ? "none" : weaponOf(same).name()) + "), the money is for C");
		}
		// Review 16.12: nobody in reach sold the weapon - its price does not hold the consumables; a lot of money - no overflow.
		final AiBrain.Snapshot exact = snap("WARRIOR", 45, D, D, (int) price + 1_000);
		check(supplyPrice(AiBrain.planTrip(exact, 40, RICH, false)) <= 1_000, "fighter 45 with the price of the weapon and 1 000: the consumables from the 1 000 only");
		check(supplyPrice(AiBrain.planTrip(exact, 40, RICH, true)) > 1_000, "the same, the weapon not sold here lately: the consumables as usual");
		check(supplyPrice(AiBrain.planTrip(snap("WARRIOR", 55, C, C, 1_500_000_000, 1_500_000_000, -1, Map.of()), 40, RICH)) > 0, "1.5 + 1.5 billion: the consumables are bought (no int overflow)");
		check(supplyPrice(AiBrain.planTrip(snap("WARRIOR", 45, D, D, 1_500_000_000, 1_500_000_000, -1, Map.of()), 40, RICH)) > 0, "the same with the weapon behind");
		final long[] noHelmet = poor.worn().clone();
		noHelmet[3] = 0;
		check(AiBrain.planTrip(worn(mid, noHelmet)).gmGear().stream().anyMatch(id -> AiData.getGear(id).slot().equals("head")), "fighter 45 with 2 000 000 and no helmet: the empty slot is filled");
		final AiBrain.Snapshot due = snap("WARRIOR", 45, D, D, 2_400_000, 0, 1, Map.of());
		check((due.professionFund() == AiBrain.professionFee(1, true)) && !AiGearDeal.weaponNow(due) && (weaponOf(AiBrain.planTrip(due)) == null), "fighter 45, 2 400 000, the 2nd profession due: its fee first, as before (quiz 03.12)");
		final int shadow = AiData.getAllGear().stream().filter(g -> (g.temp() >= 90) && (g.grade() == C) && g.slot().equals("weapon") && profile("WARRIOR").weapons().contains(g.kind())).mapToInt(AiData.Gear::id).findFirst().orElseThrow();
		final AiBrain.Snapshot covered = snap("WARRIOR", 45, D, D, 2_500_000, 0, -1, Map.of(shadow, 4)); // ADR-0107: 6 hours at x10 and more (3 before).
		final AiBrain.TripPlan coveredPlan = AiBrain.planTrip(covered);
		check(!AiGearDeal.weaponBehind(covered) && (weaponOf(coveredPlan) == null) && coveredPlan.reason().contains("armor first"), "fighter 45 with Shadow C weapons for hours (" + name(shadow) + " x4): not behind, the armor first as before");
		setShop(false);
		final AiBrain.Snapshot closed = snap("WARRIOR", 45, D, D, 2_500_000);
		System.out.println("     the GM shop closed: a weapon of WARRIOR in a town - C " + AiGearDeal.townWeaponPrice(closed.profile(), C) + ", D " + AiGearDeal.townWeaponPrice(closed.profile(), D) + ", reach " + AiCraftGrade.weaponReach(closed));
		check((AiGearDeal.townWeaponPrice(closed.profile(), C) == AiGearDeal.NO_PRICE) && !AiGearDeal.weaponNow(closed) && (weaponOf(AiBrain.planTrip(closed)) == null), "the GM shop closed: \"-1\" is no price - no C weapon is bought");
		check((AiCraftGrade.weaponReach(closed) == C) && AiGearDeal.weaponBehind(closed), "the GM shop closed: the C weapon is crafted - the bot is behind all the same");
		int hardSlots = 0;
		final List<String> shut = new ArrayList<>();
		for (String role : ROLES)
		{
			for (int level : new int[]
			{
				30,
				45
			})
			{
				final AiBrain.Snapshot s = snap(role, level, level == 45 ? D : 0, 0, 1_000_000); // 45 with a D weapon: the C weapons no town sells are hard.
				final Set<String> slots = AiGearDeal.craftSlots(s);
				for (AiCraft.Target x : AiCraft.candidates(s, null))
				{
					hardSlots += x.hard() ? 1 : 0;
					if (x.hard() && slots.contains(x.slot()) && AiCraft.candidates(s, null).stream().noneMatch(y -> y.slot().equals(x.slot()) && !y.hard()))
					{
						shut.add(role + " " + x.name());
					}
				}
			}
		}
		check((hardSlots > 0) && shut.isEmpty(), "the GM shop closed: a hard D / C piece (" + hardSlots + " of them) does not shut its slot for a purchase " + shut);
		setShop(true);
	}

	// ---------------------------------------------------------------- 3. the consumables, the blacksmith, the jewels

	/** A recipe's ingredients, all of them. */
	static Map<Integer, Integer> all(AiData.Recipe r)
	{
		return AiCraftChain.needOf(r, 1);
	}

	static void spending()
	{
		System.out.println("S the consumables");
		final AiBrain.Snapshot behind = snap("WARRIOR", 45, D, D, 300_000);
		final AiBrain.Snapshot even = snap("WARRIOR", 45, C, D, 300_000);
		final AiBrain.Snapshot c55 = snap("WARRIOR", 55, C, C, 300_000);
		final AiBrain.Snapshot c65 = snap("WARRIOR", 65, C, C, 300_000);
		final int potion = AiBrain.potionFor(45);
		final int shot = AiBrain.shotFor(behind.profile(), D);
		check(AiSupply.plan(behind, RICH, 300_000, 0, false).hours() == 2, "behind: 2 hours of stock, whatever the bot earns");
		check(AiSupply.plan(even, RICH, 300_000, 0, false).hours() == 12, "the weapon of its grade: 12 hours as before");
		check(AiSupply.plan(c55, RICH, 300_000, 0, false).hours() == 12, "55 in C: 12 hours as before (not behind)");
		check(AiSupply.plan(c65, RICH, 300_000, 0, false).hours() == 2, "65 in C: 2 hours (an A weapon can be made)");
		check(line(behind, RICH, AiBrain.CP_POTION).target() == 20, "behind: 20 CP potions at most (" + line(behind, RICH, AiBrain.CP_POTION).target() + ")");
		check(line(behind, new AiSupply.Rates(Map.of(AiBrain.CP_POTION, 7.0), 1e9), AiBrain.CP_POTION).target() == 7, "behind, 7 CP potions an hour: 7");
		check(line(even, RICH, AiBrain.CP_POTION).target() > 200, "the weapon of its grade: the CP potions as before (" + line(even, RICH, AiBrain.CP_POTION).target() + ")");
		check(line(behind, RICH, potion).target() >= (2 * AiSupply.HP_POTIONS_PER_HOUR), "behind: the HP potions for 2 hours (" + line(behind, RICH, potion).target() + ")");
		check(line(behind, RICH, shot).target() >= (2 * AiSupply.SOULSHOTS_PER_HOUR), "behind: the shots for 2 hours (" + line(behind, RICH, shot).target() + ")");

		// Review 16.12: before a siege / raid (prep) the same 2 hours, but the CP potions for them, not 20.
		final AiSupply.Rates war = new AiSupply.Rates(Map.of(AiBrain.CP_POTION, 60.0), 1e9);
		final int usual = AiSupply.plan(behind, war, 50_000_000, 0, false).buy().getOrDefault(AiBrain.CP_POTION, 0);
		final AiSupply.Plan siege = AiSupply.plan(behind, war, 50_000_000, 0, true);
		check((usual == 20) && (siege.buy().getOrDefault(AiBrain.CP_POTION, 0) >= 120) && (siege.hours() == 2), "behind, 60 CP potions an hour: " + usual + " on a trip, " + siege.buy().getOrDefault(AiBrain.CP_POTION, 0) + " before a siege, both for 2 hours");

		System.out.println("B the blacksmith");
		final int c = profile("WARRIOR").plan(C).weapons().get(0);
		check(AiCraft.chooseSa(profile("WARRIOR"), c) != null, "the KB has a special ability for " + name(c));
		check(AiCraft.smithJobs(snap("WARRIOR", 55, C, C, 30_000_000), c).stream().anyMatch(AiCraft.SmithJob::sa), "55 in C: the special ability as before");
		check(AiCraft.smithJobs(snap("WARRIOR", 65, C, C, 30_000_000), c).stream().noneMatch(AiCraft.SmithJob::sa), "65 in C: no special ability - the weapon first");
		final AiCraft.SmithJob reroll = new AiCraft.SmithJob(false, 1, Map.of(), 100_000, AiEnchant.AUGMENT, Set.of(), "re-roll");
		final AiCraft.SmithJob first = new AiCraft.SmithJob(false, 1, Map.of(), 0, AiEnchant.AUGMENT, Set.of(), "first");
		check(AiCraft.waitsForWeapon(reroll, c65) && !AiCraft.waitsForWeapon(reroll, c55), "the paid re-roll waits at 65 in C, not at 55 in C");
		check(!AiCraft.waitsForWeapon(first, c65) && !AiCraft.waitsForWeapon(null, c65), "the first augmentation (no fee) does not wait");

		System.out.println("J the jewels");
		final AiData.Gear ring = AiData.getAllGear().stream().filter(g -> (g.grade() == B) && g.slot().equals("finger") && !g.recipes().isEmpty()).findFirst().orElseThrow();
		final AiData.Recipe r = AiData.getRecipe(ring.recipes().get(0));
		final AiBrain.Snapshot poor = snap("WARRIOR", 65, C, C, 1_000_000, 0, -1, all(r));
		final AiBrain.Snapshot rich = snap("WARRIOR", 65, C, C, 2_000_000_000, 0, -1, all(r));
		final AiBrain.Snapshot free = snap("WARRIOR", 55, C, C, 1_000_000, 0, -1, all(r));
		System.out.println("     " + ring.name() + " ready; the A weapon costs a bot of 65 " + AiGearDeal.weaponCost(poor));
		check(AiGearDeal.weaponCost(poor) > 1_000_000, "65 in C: the weapon costs more than 1 000 000");
		check(!AiBrain.planTrip(poor).crafts().contains(r.id()), "65 in C, 1 000 000: the ready ring waits");
		check(AiBrain.planTrip(rich).crafts().contains(r.id()), "65 in C, money for both: the ring is crafted");
		check(AiBrain.planTrip(free).crafts().contains(r.id()), "55 in C, 1 000 000: the ring is crafted as before");
		check(!AiGearDeal.jewelWaits(poor, profile("WARRIOR").plan(B).set1().iterator().next(), 1_000_000_000L), "an armor piece never waits");
	}

	static void marketDeals()
	{
		System.out.println("M the Market while the weapon is behind");
		final AiBrain.Snapshot s = snap("WARRIOR", 45, D, D, 1_500_000);
		final long price = AiGearDeal.townWeaponPrice(s.profile(), C);
		final AiData.Gear cWeapon = AiData.getGear(profile("WARRIOR").plan(C).weapons().get(0));
		final AiData.Gear dWeapon = AiData.getGear(profile("WARRIOR").plan(D).weapons().get(0));
		final AiData.Gear helmet = AiData.getAllGear().stream().filter(g -> (g.grade() == C) && g.slot().equals("head")).findFirst().orElseThrow();
		check(AiGearDeal.marketLimit("Saver", null, null, 1_400_000) == 1_400_000, "no trip check yet: no limit");
		AiGearDeal.noteSaving("Saver", s);
		check(AiGearDeal.marketLimit("Saver", null, null, 1_400_000) == (price / 20), "45 in D, a C weapon costs " + price + ": a deal of " + (price / 20) + " at most");
		check(AiGearDeal.marketLimit("Saver", null, null, 10_000) == 10_000, "and no more than it has");
		check(AiGearDeal.marketLimit("Saver", helmet, s.worn(), 1_400_000) == (price / 20), "a C helmet over a D one: the same limit");
		final long[] bare = s.worn().clone();
		bare[3] = 0;
		check(AiGearDeal.marketLimit("Saver", helmet, bare, 1_400_000) == 1_400_000, "a helmet for an empty slot: no limit");
		check(AiGearDeal.marketLimit("Saver", cWeapon, s.worn(), 1_400_000) == 1_400_000, "the C weapon itself: no limit");
		check(AiGearDeal.marketLimit("Saver", dWeapon, s.worn(), 1_400_000) == (price / 20), "another D weapon: the limit");
		check(AiGearDeal.marketLimit("Other", null, null, 1_400_000) == 1_400_000, "another bot: no limit");
		check(AiGearDeal.stockWaits("Saver") && !AiGearDeal.stockWaits("Other"), "the stock of the next grade waits");
		AiGearDeal.noteSaving("Saver", snap("WARRIOR", 45, C, D, 1_500_000));
		check((AiGearDeal.marketLimit("Saver", helmet, s.worn(), 1_400_000) == 1_400_000) && !AiGearDeal.stockWaits("Saver"), "the C weapon in hand: no limit, the stock is bought");
		AiGearDeal.noteSaving("Saver", snap("WARRIOR", 65, C, C, 5_000_000));
		check((AiGearDeal.marketLimit("Saver", helmet, s.worn(), 5_000_000) == 5_000_000) && AiGearDeal.stockWaits("Saver"), "65 in C (an A weapon is crafted, no town sells it): the parts are bought without the limit, the stock of S waits");
	}

	// ---------------------------------------------------------------- 4. the profession

	static void profession()
	{
		System.out.println("P the 3rd profession");
		final int fee = AiBrain.professionFee(2, true);
		check(fee == 25_000_000, "its fee is 25 000 000");
		final AiBrain.Snapshot c78 = snap("WARRIOR", 78, C, C, 30_000_000, 0, 2, Map.of());
		final AiBrain.Snapshot d78 = snap("WARRIOR", 78, C, D, 30_000_000, 0, 2, Map.of());
		final AiBrain.Snapshot w78 = snap("WARRIOR", 78, D, C, 30_000_000, 0, 2, Map.of());
		check(c78.professionFund() == fee, "78 in the C set: saves the fee");
		check(d78.professionFund() == 0, "78 in D armor: saves nothing for it");
		check(w78.professionFund() == 0, "78 with a D weapon: saves nothing for it");
		check((AiBrain.professionFund(1, 45, D, 0) == AiBrain.professionFee(1, true)) && (AiBrain.professionFund(0, 20, 0, 0) == AiBrain.professionFee(0, true)), "the 1st and the 2nd profession: as before");
		final AiBrain.TripPlan plan = AiBrain.planTrip(d78, 40, RICH);
		System.out.println("     78 in D armor, 30 000 000: " + plan.gmGear().stream().map(MoneyOrderTest::name).toList() + " [" + plan.reason() + "]");
		check(plan.gmGear().stream().filter(id -> AiData.getGear(id).grade() == C).count() >= 3, "78 in D armor with 30 000 000: buys C armor (was: the fund took it all)");
		check(!plan.reason().contains("profession"), "78 in D armor: the plan says nothing of the profession");
		final AiData.Gear w = weaponOf(AiBrain.planTrip(w78, 40, RICH));
		check((w != null) && (w.grade() == C), "78 with a D weapon and 30 000 000: buys a C weapon");
		final AiBrain.TripPlan saved = AiBrain.planTrip(c78, 40, RICH);
		check((supplyPrice(saved) + gearPrice(saved) + fee) <= 30_000_000, "78 in C with 30 000 000: the trip leaves the fee in the bag");
		// A craft goal with everything gathered is not held by the saving.
		final AiData.Recipe r = AiCraftGrade.openRecipes(snap("WARRIOR", 78, C, C, 0), A).get(0);
		final AiBrain.Snapshot ready = snap("WARRIOR", 78, C, C, 10_000_000, 0, 2, all(r));
		check((ready.professionFund() == fee) && AiBrain.planTrip(ready).crafts().contains(r.id()), "78 in C, 10 000 000, everything for " + name(r.product()) + " gathered: crafted though the fee is not saved yet");
		check(AiCraftChain.readyCost(ready, AiCraft.wish(ready, null)) >= 0, "and it is the goal ready to be crafted");
	}

	// ---------------------------------------------------------------- 5. the goals

	static AiCraft.Target t(int item, String slot, int blockers, long value, int rate, boolean hard)
	{
		final List<Integer> lack = new ArrayList<>();
		for (int i = 0; i < blockers; i++)
		{
			lack.add(i);
		}
		return new AiCraft.Target(item, item, new AiData.Recipe(item, item, 1, "r", B, rate, 0, new int[0][], List.of(), 0), slot, Map.of(), Map.of(), lack, value, 0, "item " + item, hard);
	}

	static boolean first(AiCraft.Target a, AiCraft.Target b, AiCraft.Crowd crowd)
	{
		return AiCraft.better(a, b, crowd) && !AiCraft.better(b, a, crowd);
	}

	static void order() throws Exception
	{
		System.out.println("O the order of the goals");
		final AiCraft.Crowd none = AiCraft.Crowd.NONE;
		final AiCraft.Target ring = t(1, "finger", 0, 100, 60, false);
		final AiCraft.Target chest = t(2, "chest", 0, 5_000, 60, false);
		final AiCraft.Target weapon = t(3, "weapon", 0, 90_000, 60, false);
		check(first(weapon, chest, none) && first(chest, ring, none) && first(weapon, ring, none), "the weapon before the armor before the jewels, whatever they cost");
		check(first(ring, t(4, "weapon", 0, 1, 60, true), none) && first(t(5, "finger", 3, 100, 60, false), t(4, "weapon", 0, 1, 60, true), none), "a hard one is the last");
		check(first(ring, t(6, "weapon", 1, 1, 60, false), none), "fewer items without a source before the slot");
		check(first(ring, weapon, crowd(3, 20)) && first(weapon, ring, crowd(1, 20, 3, 20)), "a crowded piece after a free one; both crowded alike - the slot");
		check(first(ring, weapon, crowd(1, 12, 3, 18)) && first(weapon, ring, crowd(1, 12, 3, 17)), "both crowded: the lower step of the crowd first (" + AiCraft.CROWD_STEP + " bots a step), the slot within a step");
		check(first(ring, weapon, new AiCraft.Crowd(Map.of(1, 19, 3, 23), 20)), "1 000 bots, a crowd from 20: 19 bots before 23, though the step is the same");
		check(first(t(6, "weapon", 2, 1, 60, false), ring, crowd(1, 20)), "the crowd before the items without a source");
		check(first(ring, t(4, "weapon", 0, 1, 60, true), crowd(1, 500)), "a hard one is the last, whatever the crowd");
		check(first(t(7, "chest", 0, 100, 60, false), t(8, "feet", 0, 200, 60, false), none) && first(t(7, "chest", 0, 100, 100, false), t(8, "feet", 0, 100, 60, false), none), "the same class of slot: the cheaper, then the higher rate");
		final AiCraft.Target far = t(9, "weapon", 2, 1, 60, false);
		check(AiCraft.rival(chest, List.of(ring, chest, far), Set.of(), crowd(2, 500)) == null, "the goal stays: not for a less important slot, not for a weapon with more items without a source, not for the crowd");
		check(AiCraft.rival(ring, List.of(ring, chest, far), Set.of(), none) == chest, "a new piece of a more important slot takes the goal away");
		check(AiCraft.rival(ring, List.of(ring, chest, weapon), Set.of(), none) == weapon, "of several - the best one");
		check(AiCraft.rival(ring, List.of(ring, chest, far), Set.of(2), none) == null, "the one left to the others when the goal was chosen does not");
		check(AiCraft.rival(ring, List.of(ring, chest, weapon), Set.of(2), none) == weapon, "a newer one does");
		check(AiCraft.rival(ring, List.of(ring, t(10, "weapon", 0, 1, 60, true)), Set.of(), none) == null, "a hard one does not");

		System.out.println("G 300 bots of a role choose one after another");
		market(true);
		crowdOf("WARRIOR", 65, 300);
		final Map<String, Integer> goals = sticky();
		check(pieces(goals) >= 6, "WARRIOR 65: 6 pieces or more (" + pieces(goals) + ")");
		check(top(goals) <= 0.35, "WARRIOR 65: 35% of the bots or less on one piece, six are open to them (" + percent(top(goals)) + ")");
		check(share(goals, 0) >= 0.15, "WARRIOR 65: 15% or more build a weapon (" + percent(share(goals, 0)) + ")");
		check(share(goals, 2) == 0, "WARRIOR 65 in C, the weapon behind: nobody builds a jewel whose craft would wait (" + percent(share(goals, 2)) + ")");
		final AiBrain.Snapshot behind = snap("WARRIOR", 65, C, C, 1_000_000);
		final List<AiCraft.Target> every = AiCraft.candidates(behind, "Jeweller");
		final List<AiCraft.Target> jewels = every.stream().filter(x -> AiCraft.slotClass(x.slot()) == 2).toList();
		check(!jewels.isEmpty() && AiCraft.open(every, behind).stream().noneMatch(jewels::contains) && AiCraft.open(jewels, behind).equals(jewels), "the jewels are left out while the weapon is behind, kept when nothing else is left");
		final AiBrain.Snapshot armed = snap("WARRIOR", 55, C, C, 1_000_000);
		check(AiCraft.open(every, armed).equals(every), "the weapon not behind: every piece may be the goal");
		crowdOf("NUKER", 55, 300);
		goals.clear();
		check(round() > 400, "433 bots of every role: a goal for nearly all of them (" + goals.size() + ")");
		print("433 bots of 60-79, every role, in C", goals);
		check(top(goals) <= 0.08, "433 bots: 8% or less on one piece (" + percent(top(goals)) + ")");
		check(share(goals, 0) >= 0.30, "433 bots: 30% or more build a weapon (" + percent(share(goals, 0)) + ")");
		check(share(goals, 2) <= 0.20, "433 bots: 20% or less build a jewel (" + percent(share(goals, 2)) + ")");
		int changes = 0;
		for (int i = 0; i < 20; i++)
		{
			final Map<String, Integer> before = new HashMap<>(goals);
			round();
			changes += (int) before.entrySet().stream().filter(e -> !e.getValue().equals(goals.get(e.getKey()))).count();
		}
		check(changes == 0, "433 bots asked 20 times more with the same bag: no goal changes (" + changes + " of " + (20 * 433) + ")");
		final Map<String, Integer> before = new HashMap<>(goals);
		market(false);
		final int[] moved = new int[20];
		for (int i = 0; i < moved.length; i++)
		{
			final Map<String, Integer> last = new HashMap<>(goals);
			market((i % 2) == 1);
			round();
			moved[i] = (int) last.entrySet().stream().filter(e -> !e.getValue().equals(goals.get(e.getKey()))).count();
		}
		System.out.println("     the Market empty / full in turns, goals changed each round: " + Arrays.toString(moved));
		check(Arrays.stream(moved).skip(4).sum() == 0, "a Market that comes and goes does not swing the goals (changed at first: " + Arrays.stream(moved).limit(4).sum() + ")");
		check(before.entrySet().stream().allMatch(e -> AiCraft.slotClass(AiData.getGear(goals.get(e.getKey())).slot()) <= AiCraft.slotClass(AiData.getGear(e.getValue()).slot())), "and a changed goal is never of a less important slot");

		market(false);
		goals.clear();
		for (int i = 0; i < 300; i++)
		{
			AiCraft.wish(snap("WARRIOR", 65, C, C, 1_000_000), "Alone" + i);
		}
		print("the same 300 x WARRIOR 65 with nothing on the Market (for the report)", goals);

		System.out.println("H no goal but hard ones");
		goals.clear();
		// 55, the armor, the shield and the jewels of B worn, the weapon C: what is left of the plan is the B sword (no quest gives its recipe).
		final AiBrain.Snapshot left = worn(snap("TANK", 55, C, C, 1_000_000), wear(profile("TANK"), 55, C, B));
		final String normal = named(false);
		final String path = named(true);
		final List<AiCraft.Target> found = AiCraft.candidates(left, normal);
		System.out.println("     a tank of 55 in B with a C sword: " + found.stream().map(x -> x.name() + (x.hard() ? " HARD" : "")).toList());
		check(!found.isEmpty() && found.stream().allMatch(AiCraft.Target::hard), "every piece left is hard");
		final AiBrain.Wish wish = AiCraft.wish(left, normal);
		check((wish.item() == 0) && wish.targets().isEmpty() && wish.missing().isEmpty() && !goals.containsKey(normal), normal + ": no goal");
		check(AiCraft.wish(left, path).item() > 0, path + " (B path): keeps the hard weapon as the last goal");
		check(AiCraftChain.readyCost(left, wish) == -1, "no goal: nothing is ready to be crafted");

		System.out.println("F the goals of the bots that are gone");
		goals.clear();
		goals.put("Gone", 1);
		AiCraft.forget(System.currentTimeMillis() + AiCraft.GOAL_TTL_MS + 3_600_000L);
		check(!goals.containsKey("Gone"), "a goal nobody asked for is dropped");
		AiCraft.wish(snap("NUKER", 55, C, C, 1_000_000), "Alive");
		AiCraft.forget(System.currentTimeMillis() + (2 * AiCraft.GOAL_TTL_MS) + 7_200_000L);
		check(!goals.containsKey("Alive"), "and one asked for long ago");
	}

	/** {item, how many other bots build it, ...}. */
	static AiCraft.Crowd crowd(int... v)
	{
		final Map<Integer, Integer> m = new HashMap<>();
		for (int i = 0; i < v.length; i += 2)
		{
			m.put(v[i], v[i + 1]);
		}
		return new AiCraft.Crowd(m, AiCraft.CROWD_MIN);
	}

	/** The 433 bots ask for their goals once. @return how many have one */
	static int round()
	{
		int n = 0;
		for (int i = 0; i < 433; i++)
		{
			n += AiCraft.wish(snap(ROLES[i % ROLES.length], 60 + (i % 20), C, C, 1_000_000), "Mix" + i).item() > 0 ? 1 : 0;
		}
		return n;
	}

	static long pieces(Map<String, Integer> goals)
	{
		return goals.values().stream().distinct().count();
	}

	/** The share of the bots on the most wanted piece. */
	static double top(Map<String, Integer> goals)
	{
		final Map<Integer, Integer> items = new HashMap<>();
		goals.values().forEach(id -> items.merge(id, 1, Integer::sum));
		return items.values().stream().mapToInt(x -> x).max().orElse(0) / (double) Math.max(1, goals.size());
	}

	static double share(Map<String, Integer> goals, int slotClass)
	{
		return goals.values().stream().filter(id -> AiCraft.slotClass(AiData.getGear(id).slot()) == slotClass).count() / (double) Math.max(1, goals.size());
	}

	static String percent(double v)
	{
		return String.format(Locale.ROOT, "%.1f%%", v * 100);
	}

	static String named(boolean path)
	{
		for (int i = 0;; i++)
		{
			if (AiCraft.throughB("Bot" + i) == path)
			{
				return "Bot" + i;
			}
		}
	}

	/** The distribution of the goals: the shares of the slot classes and the ten most wanted pieces. */
	static void print(String who, Map<String, Integer> goals)
	{
		final Map<Integer, Integer> items = new HashMap<>();
		final int[] classes = new int[3];
		goals.values().forEach(id ->
		{
			items.merge(id, 1, Integer::sum);
			classes[AiCraft.slotClass(AiData.getGear(id).slot())]++;
		});
		System.out.println("     " + who + ": " + goals.size() + " goals, " + items.size() + " pieces; weapon " + pct(classes[0], goals.size()) + ", armor " + pct(classes[1], goals.size()) + ", jewels " + pct(classes[2], goals.size()));
		items.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(10).forEach(e -> System.out.println("       " + e.getValue() + "  " + name(e.getKey()) + " " + AiData.getGear(e.getKey()).slot()));
	}

	static String pct(int n, int all)
	{
		return n + " (" + Math.round((n * 100.0) / Math.max(1, all)) + "%)";
	}

	static void crowdOf(String role, int level, int bots) throws Exception
	{
		final Map<String, Integer> goals = sticky();
		goals.clear();
		for (AiCraft.Target x : AiCraft.candidates(snap(role, level, C, C, 1_000_000), role))
		{
			System.out.println("     candidate " + x.slot() + " " + x.name() + " " + x.recipe().rate() + "%: no source " + x.blockers().size() + " [" + AiCraftChain.names(x.blockers()) + "], value " + (x.missingValue() + x.fee()) + (x.hard() ? ", HARD" : ""));
		}
		for (int i = 0; i < bots; i++)
		{
			AiCraft.wish(snap(role, level, C, C, 1_000_000), role + i);
		}
		print(bots + " x " + role + " " + level + " in C", goals);
		check(goals.size() == bots, role + " " + level + ": every bot has a goal");
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			AiData.loadKb();
			AiKb.load();
			AiGearDeal.gmLive = id -> -1; // No core multisells here: the KB gmPrice.
			setShop(true);
			recipes();
			trips();
			spending();
			marketDeals();
			profession();
			order();
			wiring(java.nio.file.Path.of(args[0]));
			System.out.println(bad == 0 ? "MONEY ORDER TEST ALL OK (" + ok + ")" : "MONEY ORDER TEST FAILED " + bad + " of " + (ok + bad));
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("MONEY ORDER TEST FAILED: " + t);
		}
		System.exit(code);
	}
}
