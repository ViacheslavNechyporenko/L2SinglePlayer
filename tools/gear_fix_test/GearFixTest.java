package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Gear fixes of iteration A (owner quiz 14.12 evening), without the game.
 * <ol>
 * <li>A3, the enchant ladder on records (AiEnchantLadder): the limits (weapon +16, armor and jewels +10), up to +3 at once, above only with a
 * copy as high, one by one (+3/+3 -> one +4 -> the other +4 ...), the lowest first and the worn one on a tie, the weapon first; after a burn
 * the worn piece wants a spare; a jewel is enchanted like armor; the spare kept; the higher copy worn.</li>
 * <li>A2, "gear the bot cannot put on is not counted": what the planner would do with the unwearable staff in its bag (AiOutfitFit.raiseByBag
 * covers the weapon slot) and without it (the snapshot of AiSocial filters it out).</li>
 * <li>A2, the weapon of the level's grade before the saving for a profession earned by quests (AiGearDeal.weaponFirst, AiBrain.planTrip) on
 * the real KB; A3, the spare in the trip's purchases (after the gear, on the money left) and as a craft goal with the GM shop closed.</li>
 * <li>The wiring by the text of the sources, and spoiled copies of it that the checks must catch.</li>
 * </ol>
 */
public class GearFixTest
{
	static int ok;
	static int bad;
	static final int D = 1;
	static final int C = 2;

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

	// ---------------------------------------------------------------- 1. the ladder

	static AiEnchantLadder.Copy w(int id, int e, boolean worn)
	{
		return new AiEnchantLadder.Copy(id, e, worn, AiEnchantLadder.Kind.WEAPON);
	}

	static AiEnchantLadder.Copy a(int id, int e, boolean worn)
	{
		return new AiEnchantLadder.Copy(id, e, worn, AiEnchantLadder.Kind.ARMOR);
	}

	static AiEnchantLadder.Copy j(int id, int e, boolean worn)
	{
		return new AiEnchantLadder.Copy(id, e, worn, AiEnchantLadder.Kind.JEWEL);
	}

	static List<Integer> every(List<AiEnchantLadder.Copy> all)
	{
		final List<Integer> out = new ArrayList<>();
		for (int i = 0; i < all.size(); i++)
		{
			out.add(i);
		}
		return out;
	}

	/** Reads scrolls that always succeed until the ladder stops; returns the order of "index:enchant after" steps. */
	static List<String> climb(List<AiEnchantLadder.Copy> start, int maxSteps)
	{
		final List<AiEnchantLadder.Copy> all = new ArrayList<>(start);
		final List<String> steps = new ArrayList<>();
		for (int n = 0; n < maxSteps; n++)
		{
			final int i = AiEnchantLadder.pick(all, every(all));
			if (i < 0)
			{
				break;
			}
			final AiEnchantLadder.Copy c = all.get(i);
			all.set(i, new AiEnchantLadder.Copy(c.itemId(), c.enchant() + 1, c.worn(), c.kind()));
			steps.add(i + ":" + (c.enchant() + 1));
		}
		start.clear();
		start.addAll(all);
		return steps;
	}

	static void ladder()
	{
		System.out.println("L the enchant ladder (AiEnchantLadder)");
		check((AiEnchantLadder.max(AiEnchantLadder.Kind.WEAPON) == 16) && (AiEnchantLadder.max(AiEnchantLadder.Kind.ARMOR) == 10) && (AiEnchantLadder.max(AiEnchantLadder.Kind.JEWEL) == 10), "the limits: weapon +16, armor +10, jewel +10");
		check(AiEnchantLadder.SAFE == 3, "+3 at once");
		check(AiEnchant.MAX_ENCHANT == 16, "AiEnchant.MAX_ENCHANT is the highest limit (16)");
		// Up to +3 at once, alone.
		for (int e = 0; e < 3; e++)
		{
			check(AiEnchantLadder.may(List.of(w(1, e, true)), 0), "a lone worn weapon +" + e + " is enchanted at once");
			check(AiEnchantLadder.may(List.of(a(2, e, true)), 0), "a lone worn armor +" + e + " is enchanted at once");
		}
		check(!AiEnchantLadder.may(List.of(w(1, 3, true)), 0), "a lone worn weapon +3: no scroll (no copy as high)");
		check(!AiEnchantLadder.may(List.of(a(2, 3, true)), 0), "a lone worn armor +3: no scroll");
		check(!AiEnchantLadder.may(List.of(w(1, 3, true), w(9, 5, false)), 0), "a copy of ANOTHER item id does not open +4");
		check(!AiEnchantLadder.may(List.of(w(1, 4, true), w(1, 3, false)), 0), "a copy lower (+3) does not open +5 for the worn +4");
		check(AiEnchantLadder.may(List.of(w(1, 4, true), w(1, 3, false)), 1), "the lower copy +3 may go to +4 (the worn +4 is as high)");
		check(AiEnchantLadder.may(List.of(w(1, 3, true), w(1, 5, false)), 0), "a copy higher (+5) opens the worn +3");
		// One by one: +3/+3 -> one +4 -> the other +4 -> one +5 ...
		final List<AiEnchantLadder.Copy> pair = new ArrayList<>(List.of(w(1, 3, true), w(1, 3, false)));
		final List<String> steps = climb(pair, 100);
		check(steps.size() >= 4 && steps.subList(0, 4).equals(List.of("0:4", "1:4", "0:5", "1:5")), "+3/+3: the worn one +4, the spare +4, the worn +5, the spare +5 (" + steps.subList(0, Math.min(6, steps.size())) + ")");
		check((pair.get(0).enchant() == 16) && (pair.get(1).enchant() == 16) && (steps.size() == 26), "the weapon pair climbs to +16 / +16 and stops (" + steps.size() + " scrolls)");
		boolean apart = true;
		final int[] e = { 3, 3 };
		for (String s : steps)
		{
			final String[] x = s.split(":");
			e[Integer.parseInt(x[0])] = Integer.parseInt(x[1]);
			apart &= Math.abs(e[0] - e[1]) <= 1;
		}
		check(apart, "on the way the two copies are never two levels apart");
		final List<AiEnchantLadder.Copy> armorPair = new ArrayList<>(List.of(a(2, 0, true), a(2, 0, false)));
		climb(armorPair, 100);
		check((armorPair.get(0).enchant() == 10) && (armorPair.get(1).enchant() == 10), "an armor pair from +0 climbs to +10 / +10, not more");
		final List<AiEnchantLadder.Copy> jewelPair = new ArrayList<>(List.of(j(3, 0, true), j(3, 0, true)));
		climb(jewelPair, 100);
		check((jewelPair.get(0).enchant() == 10) && (jewelPair.get(1).enchant() == 10), "two worn earrings of one id are each other's copy: +10 / +10 (a jewel like armor)");
		final List<AiEnchantLadder.Copy> lone = new ArrayList<>(List.of(a(2, 0, true)));
		climb(lone, 100);
		check(lone.get(0).enchant() == 3, "a lone piece stops at +3 (" + lone.get(0).enchant() + ")");
		// Who first.
		check(AiEnchantLadder.pick(List.of(a(2, 0, true), w(1, 2, true)), List.of(0, 1)) == 1, "the weapon first (as before)");
		check(AiEnchantLadder.pick(List.of(a(2, 2, true), a(5, 0, true)), List.of(0, 1)) == 1, "then the lowest enchant");
		check(AiEnchantLadder.pick(List.of(w(1, 5, false), w(1, 5, true)), List.of(0, 1)) == 1, "a tie of the copies: the worn one");
		check(AiEnchantLadder.pick(List.of(w(1, 6, true), w(1, 5, false)), List.of(0, 1)) == 1, "the lower copy first (the spare +5 under the worn +6)");
		check(AiEnchantLadder.pick(List.of(w(1, 3, true), w(1, 3, false)), List.of(1)) == 1, "only the copy the scroll fits is picked");
		check(AiEnchantLadder.pick(List.of(w(1, 3, true)), List.of()) == -1, "no copy the scroll fits: none");
		check(AiEnchantLadder.pick(List.of(w(1, 16, true), w(1, 16, false), a(2, 10, true)), List.of(0, 1, 2)) == -1, "all at their limits: none");
		// After a burn: the spare.
		final List<AiEnchantLadder.Copy> burnt = List.of(w(1, 4, true));
		check(AiEnchantLadder.wantsSpare(burnt, 0, true, false), "the pair burnt to one +4: the worn piece wants a spare");
		check(!AiEnchantLadder.wantsSpare(burnt, 0, true, true), "a copy in the warehouse: no new spare (the trip takes it)");
		check(!AiEnchantLadder.wantsSpare(burnt, 0, false, false), "no scroll of the bag fits it: no spare wanted");
		check(!AiEnchantLadder.wantsSpare(List.of(w(1, 2, true)), 0, true, false), "+2: no spare yet (everything to +3 first)");
		check(AiEnchantLadder.wantsSpare(List.of(w(1, 3, true)), 0, true, false), "+3: the spare is a goal");
		check(!AiEnchantLadder.wantsSpare(List.of(a(2, 10, true)), 0, true, false), "armor at +10 (its limit): no spare");
		check(AiEnchantLadder.wantsSpare(List.of(w(1, 10, true)), 0, true, false), "a weapon at +10 (below +16): the spare is wanted");
		check(!AiEnchantLadder.wantsSpare(List.of(w(1, 4, true), w(1, 0, false)), 0, true, false), "a copy in the bag (any enchant): no spare wanted");
		check(!AiEnchantLadder.wantsSpare(List.of(w(1, 4, false)), 0, true, false), "a bag piece never wants a spare");
		check(!AiEnchantLadder.wantsSpare(List.of(j(3, 4, true), j(3, 4, true)), 0, true, false), "two worn earrings of one id: no spare");
		// The spare kept.
		check(AiEnchantLadder.spare(List.of(w(1, 2, false), w(1, 5, false), w(7, 9, false)), 1, true) == 1, "the spare kept: the highest enchanted unworn copy of the id");
		check(AiEnchantLadder.spare(List.of(w(1, 5, false), w(1, 5, false)), 1, true) == 0, "a tie: the first (the bag before the warehouse)");
		check(AiEnchantLadder.spare(List.of(w(7, 9, false)), 1, true) == -1, "no copy of the id: no spare");
		check(AiEnchantLadder.spare(List.of(w(1, 5, false)), 1, false) == -1, "the id not worn: no spare kept");
		// The higher one is worn.
		check(AiEnchantLadder.wearInstead(w(1, 5, false), w(1, 4, true)), "the bag copy +5 goes on instead of the worn +4");
		check(!AiEnchantLadder.wearInstead(w(1, 4, false), w(1, 4, true)), "the same enchant: no change");
		check(!AiEnchantLadder.wearInstead(w(2, 9, false), w(1, 4, true)), "another item id: no change");
	}

	// ---------------------------------------------------------------- 2-3. the real KB

	static AiBrain.Profile mage()
	{
		return new AiBrain.Profile(List.of("MAGIC"), "MAGIC", false, true, "NUKER");
	}

	static void setShop(boolean open) throws Exception
	{
		final Field f = AiLife.class.getDeclaredField("_gmShop");
		f.setAccessible(true);
		f.setBoolean(null, open);
	}

	static List<Integer> kit(String role, int grade, boolean jewels)
	{
		final AiData.GearPlan plan = AiData.gearPlan(role, grade);
		final List<Integer> out = new ArrayList<>();
		if (plan == null)
		{
			return out;
		}
		out.addAll(plan.set1());
		if (!plan.weapons().isEmpty())
		{
			out.add(plan.weapons().get(0));
		}
		if (jewels)
		{
			out.addAll(plan.jewels());
		}
		return out;
	}

	/** Worn scores of the pieces; the empty places but the shield worn at {@code grade} (a bot "in D" is in D all over). */
	static long[] wear(AiBrain.Profile p, int level, List<Integer> ids, int grade)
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
		for (int i = 1; i < worn.length; i++)
		{
			if ((worn[i] == 0) && (i != 6))
			{
				worn[i] = (grade * 1_000_000_000L) + 1;
			}
		}
		return worn;
	}

	static AiBrain.Snapshot snap(AiBrain.Profile p, int level, long[] worn, int weaponGrade, int adena, Map<Integer, Integer> bag, int fund, boolean byQuest, List<Integer> spares)
	{
		return new AiBrain.Snapshot(level, p, adena, bag, new HashMap<>(), worn, weaponGrade, false, 0, 0, 0, false, 0, 0, 0, fund, Map.of(), byQuest, spares);
	}

	static String name(int id)
	{
		final AiData.Gear g = AiData.getGear(id);
		return (g != null ? g.name() : "?") + " " + id;
	}

	static void unwearable()
	{
		System.out.println("U gear the bot cannot put on is not counted (A2)");
		final AiData.Gear staff = AiData.getGear(7825);
		check((staff != null) && staff.name().equals("Traveler's Staff") && (staff.grade() == D) && staff.slot().equals("weapon"), "the KB: Traveler's Staff 7825 is a D weapon");
		final AiBrain.Profile sorc = AiBrain.profile(List.of(12, 11, 10));
		final Map<String, String> career = new HashMap<>();
		final AiOutfitFit.Choice choice = AiOutfitFit.Choice.of(12, false, sorc.role(), sorc.armor(), "GearFixSorc", 0.5, 30, AiOutfitFit.Have.of(List.of(), Map.of()), career::get, career::put);
		final AiBrain.Profile p = sorc.withOutfit(choice);
		final long staffScore = AiBrain.score(staff, p, 30);
		check(staffScore > 1_000_000_000L, "Lv 30 mage: the staff would be a D weapon to it (score " + staffScore + ")");
		final long[] counted = new long[AiBrain.SLOTS.length];
		counted[0] = 1; // A No grade weapon worn.
		final long[] filtered = counted.clone();
		AiOutfitFit.raiseByBag(counted, List.of(7825), id -> AiBrain.score(AiData.getGear(id), p, 30), id -> AiData.getGear(id) == null ? null : AiData.getGear(id).slot());
		AiOutfitFit.raiseByBag(filtered, List.of(), id -> AiBrain.score(AiData.getGear(id), p, 30), id -> AiData.getGear(id) == null ? null : AiData.getGear(id).slot());
		check(counted[0] == staffScore, "the bug: counted in the bag, the unwearable staff covers the weapon slot of the trip plan");
		check(filtered[0] == 1, "the fix: the planner's bag without it - the weapon slot stays No grade, the trip may buy a weapon");
	}

	static void weaponFirst() throws Exception
	{
		System.out.println("W the weapon of the level's grade before the saving for a profession earned by quests (A2)");
		final AiBrain.Profile m = mage();
		final long[] worn = wear(m, 43, kit("NUKER", D, true), D);
		final AiData.GearPlan ng = AiData.gearPlan("NUKER", 0);
		worn[0] = Math.max(1, AiBrain.score(AiData.getGear(ng.weapons().get(0)), m, 43)); // A No grade weapon worn.
		check(AiBrain.gradeForLevel(43) == C, "Lv 43: the level's grade is C");
		final int fund = 40_000_000;
		final int adena = 40_000_000;
		final AiBrain.Snapshot quests = snap(m, 43, worn, 0, adena, new HashMap<>(), fund, true, List.of());
		final AiBrain.Snapshot buys = snap(m, 43, worn, 0, adena, new HashMap<>(), fund, false, List.of());
		final AiBrain.Snapshot cWeapon = snap(m, 43, worn, C, adena, new HashMap<>(), fund, true, List.of());
		final AiBrain.Snapshot noFund = snap(m, 43, worn, 0, adena, new HashMap<>(), 0, true, List.of());
		check(AiGearDeal.weaponFirst(quests), "weaponFirst: the profession by quests, a fund, a No grade weapon at 43 - yes");
		check(!AiGearDeal.weaponFirst(buys), "weaponFirst: the profession bought - no (the saving first, as before)");
		check(!AiGearDeal.weaponFirst(cWeapon), "weaponFirst: a C weapon worn at 43 - no");
		check(!AiGearDeal.weaponFirst(noFund), "weaponFirst: no fund - no");
		setShop(true);
		final AiBrain.TripPlan withQuests = AiBrain.planTrip(quests);
		final AiBrain.TripPlan withBuy = AiBrain.planTrip(buys);
		System.out.println("     by quests: " + withQuests.gmGear().stream().map(GearFixTest::name).toList() + " (" + withQuests.reason() + ")");
		System.out.println("     bought:    " + withBuy.gmGear().stream().map(GearFixTest::name).toList() + " (" + withBuy.reason() + ")");
		System.out.println("     craft slots: " + AiGearDeal.craftSlots(quests));
		final boolean weaponCraft = AiGearDeal.craftSlots(quests).contains("weapon");
		check(!weaponCraft, "the C weapon of the plan is bought in town here (no craft goal in the weapon slot)");
		boolean cBought = false;
		boolean armorQ = false;
		for (int id : withQuests.gmGear())
		{
			final AiData.Gear g = AiData.getGear(id);
			cBought |= g.slot().equals("weapon") && (g.grade() == C);
			armorQ |= !g.slot().equals("weapon");
		}
		boolean anyB = false;
		for (int id : withBuy.gmGear())
		{
			anyB = true;
		}
		check(cBought, "the profession by quests: the trip buys a C weapon though the saving takes all the money");
		check(!armorQ, "the profession by quests: no armor - the armor waits for the saving as before");
		check(!anyB, "the profession bought: nothing - the saving first, as before");
		check(withQuests.reason().contains("weapon before the saving"), "the trip's reason says why");
	}

	static void spares() throws Exception
	{
		System.out.println("S the enchant spare in the trip and as a craft goal (A3)");
		final AiBrain.Profile m = mage();
		final List<Integer> dKit = kit("NUKER", D, true);
		final long[] worn = wear(m, 30, dKit, D);
		setShop(true);
		final AiBrain.Snapshot plain = snap(m, 30, worn, D, 10_000_000, new HashMap<>(), 0, false, List.of());
		final AiBrain.TripPlan before = AiBrain.planTrip(plain);
		final java.util.Set<String> boughtSlots = new java.util.HashSet<>();
		for (int id : before.gmGear())
		{
			boughtSlots.add(AiData.getGear(id).slot());
		}
		int spare = -1;
		for (int id : dKit)
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g != null) && !boughtSlots.contains(g.slot()) && !AiGearDeal.craftSlots(plain).contains(g.slot()) && AiGearDeal.deal(g, plain, null).inTown())
			{
				spare = id;
				break;
			}
		}
		check(spare > 0, "a worn D piece of the kit the GM shop / a merchant sells: " + (spare > 0 ? name(spare) : "none"));
		if (spare > 0)
		{
			final AiBrain.TripPlan with = AiBrain.planTrip(snap(m, 30, worn, D, 10_000_000, new HashMap<>(), 0, false, List.of(spare)));
			System.out.println("     with the spare: " + with.gmGear().stream().map(GearFixTest::name).toList() + " (" + with.reason() + ")");
			check(with.gmGear().contains(spare) && !before.gmGear().contains(spare), "the spare is bought on the trip (not without it)");
			check(with.reason().contains("запасная для заточки"), "the trip's reason names the spare in Russian");
			check(with.gmGear().indexOf(spare) == (with.gmGear().size() - 1), "the spare comes after the gear");
			final Map<Integer, Integer> bag = new HashMap<>();
			bag.put(spare, 1);
			check(!AiBrain.planTrip(snap(m, 30, worn, D, 10_000_000, bag, 0, false, List.of(spare))).gmGear().contains(spare), "a copy already held: not bought again");
			final long price = AiGearDeal.deal(AiData.getGear(spare), plain, null).price();
			final AiBrain.TripPlan poor = AiBrain.planTrip(snap(m, 30, worn, D, (int) Math.max(0, price / 2), new HashMap<>(), 0, false, List.of(spare)));
			check(!poor.gmGear().contains(spare), "only on the money left: half its price - not bought (" + price + ")");
			final AiBrain.TripPlan saving = AiBrain.planTrip(snap(m, 30, worn, D, 10_000_000, new HashMap<>(), 10_000_000, false, List.of(spare)));
			check(!saving.gmGear().contains(spare), "the profession saving takes the money: no spare (the free money only)");
		}
		// The GM shop closed: a D piece whose way is a craft - the spare is a craft goal; its slot stays open for purchases.
		// ADR-0084 (owner 19.12): from Lv 30 the C pieces are the goals of the plan already - the bot "in D with no goal of its plan" is of Lv 29.
		setShop(false);
		final AiBrain.Snapshot closed = snap(m, 29, worn, D, 10_000_000, new HashMap<>(), 0, false, List.of());
		int crafted = -1;
		for (int id : dKit)
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g != null) && (AiGearDeal.deal(g, closed, null).way() == AiGearDeal.Way.CRAFT))
			{
				crafted = id;
				break;
			}
		}
		check(crafted > 0, "a worn D piece the bot crafts with the shop closed: " + (crafted > 0 ? name(crafted) : "none"));
		check(AiCraft.candidates(closed, null).isEmpty(), "the bot in D at 29 has no craft goal of its plan");
		if (crafted > 0)
		{
			final AiBrain.Snapshot want = snap(m, 29, worn, D, 10_000_000, new HashMap<>(), 0, false, List.of(crafted));
			final List<AiCraft.Target> goals = AiCraft.candidates(want, null);
			System.out.println("     spare goals: " + goals.stream().map(t -> name(t.item())).toList());
			check((goals.size() == 1) && (goals.get(0).item() == crafted), "the spare is the craft goal");
			check(!AiGearDeal.craftSlots(want).contains(AiData.getGear(crafted).slot()), "the spare's craft goal does not close its slot for a purchase");
			// ADR-0084: at 30 the C pieces of the plan come first - the spare of a D piece is crafted only when the plan has no goal.
			final List<AiCraft.Target> at30 = AiCraft.candidates(snap(m, 30, worn, D, 10_000_000, new HashMap<>(), 0, false, List.of(crafted)), null);
			System.out.println("     goals at 30 with the same spare: " + at30.stream().map(t -> name(t.item())).toList());
			final int spareId = crafted;
			check(!at30.isEmpty() && at30.stream().noneMatch(t -> t.item() == spareId) && at30.stream().allMatch(t -> AiBrain.isJewel(t.slot()) || (AiData.getGear(t.item()).grade() == C)), "ADR-0084: at 30 the goals are the C pieces of the plan, the D spare is not crafted before them");
		}
		setShop(true);
	}

	// ---------------------------------------------------------------- 4. the text of the sources

	static Map<String, String> sources(Path root) throws Exception
	{
		final Map<String, String> out = new LinkedHashMap<>();
		try (Stream<Path> files = Files.list(root.resolve("src").resolve("aibots")))
		{
			for (Path f : files.filter(p -> p.getFileName().toString().endsWith(".java")).sorted().toList())
			{
				out.put(f.getFileName().toString(), Files.readString(f, StandardCharsets.UTF_8).replace("\r\n", "\n"));
			}
		}
		return out;
	}

	static String body(String text, String signature)
	{
		final int at = text == null ? -1 : text.indexOf(signature);
		if (at < 0)
		{
			return "";
		}
		final int open = text.indexOf('{', at);
		int depth = 0;
		for (int i = open; (open >= 0) && (i < text.length()); i++)
		{
			final char c = text.charAt(i);
			if (c == '{')
			{
				depth++;
			}
			else if ((c == '}') && (--depth == 0))
			{
				return text.substring(open, i + 1);
			}
		}
		return "";
	}

	static int count(String text, String what)
	{
		int n = 0;
		for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + 1))
		{
			n++;
		}
		return n;
	}

	static String code(String text)
	{
		return text.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "");
	}

	/** Rule -> "" (kept) or what is wrong. */
	static Map<String, String> textRules(Map<String, String> src)
	{
		final Map<String, String> r = new LinkedHashMap<>();
		final String social = src.getOrDefault("AiSocial.java", "");
		final String snapshot = body(social, "public static AiBrain.Snapshot snapshot(Player player, long minutesSinceMarket, java.util.Set<Integer> wish)");
		r.put("A2 snapshot: the bag and the warehouse through plannerCounts", (count(snapshot, "plannerCounts(player, ") == 2) && !snapshot.contains("bagCounts(player)") && !snapshot.contains("warehouseCounts(player)") ? "" : "not so");
		r.put("A2 plannerCounts asks countsAsGear", body(social, "private static Map<Integer, Integer> plannerCounts(").contains("countsAsGear(player, item)") ? "" : "not so");
		final String counts = body(social, "public static boolean countsAsGear(Player player, Item item)");
		r.put("A2 countsAsGear: worn, not gear, or wearable", counts.contains("item.isEquipped()") && counts.contains("AiData.getGear(item.getId()) == null") && counts.contains("wearable(player, item)") ? "" : "not so");
		r.put("A2 warehouseGear does not take what does not count", body(social, "public static List<Item> warehouseGear(Player player, AiBrain.Profile profile)").contains("!countsAsGear(player, it)") ? "" : "not so");
		final String sort = body(social, "private static Map<AiBrain.Use, List<Item>> sortBag(Player player, AiBrain.Profile profile, java.util.Set<Integer> wish, List<Item> heldOut, List<Item> stuckOut)");
		r.put("A2 sortBag stores the unwearable kept piece", sort.contains("better && !countsAsGear(player, item) ? AiBrain.Use.STORE") ? "" : "not so");
		r.put("A2 lastingScores counts no unwearable spare", body(social, "public static long[] lastingScores(").contains("!countsAsGear(player, item)") ? "" : "not so");
		r.put("A2 the outfit choice by the same rule", body(social, "public static AiBrain.Profile profile(Player player)").contains("countsAsGear(player, it)") ? "" : "not so");
		r.put("A2 one rule: wearable( only in countsAsGear and equipBest", count(code(social), "wearable(player, ") == 2 ? "" : count(code(social), "wearable(player, ") + " calls");
		r.put("A2 snapshot asks the quest decision", snapshot.contains("bot.getQuest().profByQuestNow()") && snapshot.contains("bot.getQuest().proofStart(player)") ? "" : "not so");
		final String brain = src.getOrDefault("AiBrain.java", "");
		final String plan = body(brain, "public static TripPlan planTrip(Snapshot s, int saveShare, AiSupply.Rates rates, boolean weaponUnsold)");
		r.put("A2 planTrip: the weapon fund by AiGearDeal.weaponFirst", plan.contains("AiGearDeal.weaponFirst(s) ? Math.max(0, budget + saveAdena + bank - reserve - waits) : gearFund") && plan.contains("AiGearDeal.pickBuys(gearOf, counts, planned, gearFund, weaponFund, (long) budget + saveAdena + bank, why)") ? "" : "not so");
		final String deal = src.getOrDefault("AiGearDeal.java", "");
		final String buys = body(deal, "static Buys pickBuys(");
		r.put("A2 pickBuys: the level's grade on the weapon fund", buys.contains("(g.grade() == levelGrade) ? levelBudget : slotBudget") ? "" : "not so");
		r.put("A2 weaponFirst: quests, fund, weapon below the level's grade", body(deal, "static boolean weaponFirst(AiBrain.Snapshot s)").contains("s.profByQuest() && (s.professionFund() > 0) && (s.weaponGrade() < AiBrain.gradeForLevel(s.level()))") ? "" : "not so");
		final int spareLoop = buys.indexOf("for (int id : s.spares())");
		r.put("A3 pickBuys: the spares after the slots, on the money left", (spareLoop > buys.indexOf("for (int slotIndex = 0;")) && buys.substring(Math.max(0, spareLoop)).contains("Math.max(0, gearFund - gearCost)") ? "" : "not so");
		r.put("A3 craftSlots: a spare goal does not close its slot", body(deal, "static Set<String> craftSlots(AiBrain.Snapshot s)").contains("!s.spares().contains(t.item())") ? "" : "not so");
		r.put("A3 AiCraft: the spare goal only without a goal of the plan", body(src.getOrDefault("AiCraft.java", ""), "private static List<Target> candidatesAt(").contains("out.stream().allMatch(Target::hard) ? s.spares() : List.<Integer> of()") ? "" : "not so");
		r.put("A3 snapshot: the spares of AiEnchant", snapshot.contains("AiEnchantSpare.sparesToGet(player)") ? "" : "not so");
		r.put("A3 sortBag keeps the spare", sort.contains("AiEnchantSpare.spareObjects(player)") && sort.contains("better |= spares.contains(item.getObjectId())") ? "" : "not so");
		r.put("A3 takeUseful takes the spare out of the warehouse", body(social, "public static List<String> takeUseful(Player player, Npc keeper)").contains("AiEnchantSpare.sparesInWarehouse(player)") ? "" : "not so");
		r.put("A3 AiTrip plans the warehouse for the spare", src.getOrDefault("AiTrip.java", "").contains("final List<Item> spareWh = AiEnchantSpare.sparesInWarehouse(me);") ? "" : "not so");
		final String bazaar = src.getOrDefault("AiBazaarBot.java", "");
		r.put("A3 AiBazaarBot.list does not list the spare", body(bazaar, "private void list(Player p, AiBrain.Wish wish)").contains("spares.contains(it.getObjectId())") ? "" : "not so");
		final String buyGear = body(bazaar, "private boolean buyGear(Player p)");
		r.put("A3 AiBazaarBot.buyGear buys a spare after the upgrades", buyGear.contains("final boolean spare = (upgrade <= 0) && spares.contains(l.itemId);") && buyGear.contains("final long gain = spare ? 1 : upgrade;") ? "" : "not so");
		// Review 14.12: the spare on the Market only on the money left after the saving for the profession (the trip plan: gearFund).
		r.put("A3 AiBazaarBot.buyGear: the spare not on the saving for the profession", buyGear.contains("budget - (p.isSubClassActive() ? 0 : AiBrain.professionFund(p.getPlayerClass().level(), p.getLevel(), AiSocial.weaponGrade(p), AiCraftGrade.setGrade(prof, worn)))") && buyGear.contains("if (spare && (price > spareBudget))") ? "" : "not so");
		// Review 14.12: the clan's gifts and loans of spare gear do not take the enchant spare. ADR-0088: the rule lives in AiClanStock.gear.
		r.put("A3 AiClanStock.gear keeps the spare", body(src.getOrDefault("AiClanStock.java", ""), "private static void gear(AiBot bot, Player me, AiClan.State s, Clan clan, Npc keeper, Roll roll, List<String> done)").contains("item.isEquipped() || spares.contains(item.getObjectId()) ? null : AiData.getGear(item.getId())") ? "" : "not so");
		final String enchant = src.getOrDefault("AiEnchant.java", "");
		final String target = body(enchant, "static Item target(Player p, EnchantScroll t)");
		r.put("A3 AiEnchant.target by the ladder, a worn piece asks mayChange", target.contains("AiEnchantLadder.pick(") && target.contains("(it.isEquipped() && !AiSocial.mayChange(p, it))") ? "" : "not so");
		final String wear = body(src.getOrDefault("AiEnchantSpare.java", ""), "static boolean wearHigher(Player p, AiEnchant enchant)");
		final int ask = wear.indexOf("!AiSocial.mayChange(p, w) || !AiSocial.mayChange(p, best)");
		r.put("A3 wearHigher asks mayChange of both before it puts on", (ask > 0) && (ask < wear.indexOf("equipItem(best)")) && (ask < wear.indexOf("unEquipItemInSlotAndRecord(")) ? "" : "not so");
		r.put("A3 a success on a bag copy puts on the higher one", body(enchant, "private void enchant(Player p, Item scroll, EnchantScroll t, Item item)").contains("AiEnchantSpare.wearHigher(p, this);") ? "" : "not so");
		final String ladder = src.getOrDefault("AiEnchantLadder.java", "");
		final Matcher imp = Pattern.compile("(?m)^import\\s+(?!java\\.)\\S+").matcher(ladder);
		r.put("A3 AiEnchantLadder imports no core (JDK only)", ladder.isEmpty() ? "no file" : imp.find() ? "imports " + imp.group() : "");
		r.put("A3 AiEnchantLadder names no core class", Pattern.compile("\\b(World|ThreadPool|Npc|Player|Item|ItemTemplate|EnchantScroll|Inventory|Creature)\\b").matcher(code(ladder)).find() ? "a core class is named" : "");
		r.put("A3 the limits 16 / 10 and +3", ladder.contains("static final int MAX_WEAPON = 16;") && ladder.contains("static final int MAX_ARMOR = 10;") && ladder.contains("static final int SAFE = 3;") ? "" : "not so");
		return r;
	}

	static void spoil(Map<String, String> src, String file, String from, String to, String rule)
	{
		final String text = src.getOrDefault(file, "");
		if (!text.contains(from))
		{
			check(false, "spoil " + file + ": the text to spoil is in the file (" + from + ")");
			return;
		}
		final Map<String, String> copy = new HashMap<>(src);
		copy.put(file, text.replace(from, to));
		final String caught = textRules(copy).entrySet().stream().filter(e -> e.getKey().startsWith(rule) && !e.getValue().isEmpty()).map(Map.Entry::getKey).findFirst().orElse(null);
		check(caught != null, "spoil " + file + " (" + to.trim() + ") is caught by: " + rule);
	}

	static void text(Path root) throws Exception
	{
		System.out.println("T the text of the sources");
		final Map<String, String> src = sources(root);
		check(src.size() > 100, "the sources read (" + src.size() + " files)");
		for (Map.Entry<String, String> e : textRules(src).entrySet())
		{
			check(e.getValue().isEmpty(), "text: " + e.getKey() + (e.getValue().isEmpty() ? "" : " - " + e.getValue()));
		}
		System.out.println("P spoiled copies");
		spoil(src, "AiSocial.java", "plannerCounts(player, player.getInventory().getItems())", "bagCounts(player)", "A2 snapshot");
		spoil(src, "AiSocial.java", "|| !countsAsGear(player, it)) // A2", ") // A2", "A2 warehouseGear");
		spoil(src, "AiSocial.java", "better && !countsAsGear(player, item) ? AiBrain.Use.STORE", "false ? AiBrain.Use.STORE", "A2 sortBag");
		// ADR-0088: the line also leaves out a piece the bot carries to a live player of its clan (AiClanBring).
		spoil(src, "AiSocial.java", "\t\treturn item.isEquipped() || (AiData.getGear(item.getId()) == null) || (!AiClanBring.carried(item.getObjectId()) && wearable(player, item));", "\t\treturn true;", "A2 countsAsGear");
		spoil(src, "AiSocial.java", "if (countsAsGear(player, it)) // A2", "if (it.isEquipped() || wearable(player, it)) // A2", "A2 one rule");
		spoil(src, "AiBrain.java", "AiGearDeal.weaponFirst(s) ? Math.max(0, budget + saveAdena + bank - reserve - waits) : gearFund", "gearFund", "A2 planTrip");
		spoil(src, "AiGearDeal.java", "(g.grade() == levelGrade) ? levelBudget : slotBudget", "slotBudget", "A2 pickBuys");
		spoil(src, "AiGearDeal.java", "!s.spares().contains(t.item())", "true", "A3 craftSlots");
		spoil(src, "AiSocial.java", "better |= spares.contains(item.getObjectId());", "", "A3 sortBag keeps");
		spoil(src, "AiBazaarBot.java", " || spares.contains(it.getObjectId()))", ")", "A3 AiBazaarBot.list");
		spoil(src, "AiBazaarBot.java", "if (spare && (price > spareBudget))", "if (false)", "A3 AiBazaarBot.buyGear: the spare not");
		spoil(src, "AiClanStock.java", "item.isEquipped() || spares.contains(item.getObjectId()) ? null", "item.isEquipped() ? null", "A3 AiClanStock.gear");
		spoil(src, "AiEnchantSpare.java", "|| !AiSocial.mayChange(p, w) || !AiSocial.mayChange(p, best))", ")", "A3 wearHigher");
		spoil(src, "AiEnchant.java", "(it.isEquipped() && !AiSocial.mayChange(p, it))", "false", "A3 AiEnchant.target");
		spoil(src, "AiEnchantLadder.java", "import java.util.List;", "import java.util.List;\nimport org.l2jmobius.gameserver.entity.actor.Player;", "A3 AiEnchantLadder imports");
		spoil(src, "AiEnchantLadder.java", "static final int MAX_ARMOR = 10;", "static final int MAX_ARMOR = 6;", "A3 the limits");
	}

	/** Owner quiz 18.12: the profession quests start at the level of the proof quests (KB), the 2nd at 35, never later than before. */
	static void proofStart()
	{
		int second = 0;
		int first = 0;
		for (AiQuestPlan.Change c : AiQuestPlan.changes())
		{
			if (c.quests().isEmpty())
			{
				continue;
			}
			final int start = AiQuest.proofStart(c, c.from());
			check(start <= (c.level() - AiQuest.PROF_QUEST_BEFORE), "proofStart " + c.from() + " -> " + c.to() + " not later than before: " + start);
			if (c.tier() == 2)
			{
				second++;
				check(start == 35, "proofStart of the 2nd " + c.from() + " -> " + c.to() + " is 35: " + start);
			}
			else if (c.tier() == 1)
			{
				first++;
				check((start >= 15) && (start <= 19), "proofStart of the 1st " + c.from() + " -> " + c.to() + " within 15..19: " + start);
			}
		}
		check(second >= 25, "2nd profession changes with proof quests in the KB: " + second);
		check(first >= 15, "1st profession changes with proof quests in the KB: " + first);
	}

	public static void main(String[] args) throws Exception
	{
		int code = 1;
		try
		{
			final Path root = Path.of(args.length > 0 ? args[0] : "..\\..\\..\\..");
			ladder();
			AiData.loadKb();
			AiKb.load();
			AiGearDeal.gmLive = id -> -1; // No core multisells here: the KB gmPrice.
			proofStart();
			unwearable();
			weaponFirst();
			spares();
			text(root);
			System.out.println(bad == 0 ? "GEAR FIX TEST ALL OK (" + ok + ")" : "GEAR FIX TEST FAILED (" + bad + " of " + (ok + bad) + ")");
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("GEAR FIX TEST FAILED: " + t);
		}
		System.exit(code);
	}
}
