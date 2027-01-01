package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * ADR-0076 harness (owner quiz 16.12: "the Luxury Shop - yes, and buy the missing crystals", the craft as it was). On the real kb\*.json (copies in
 * data\aibots\kb of the run folder), without the game: the catalogue of the exchanges, the price for a bot by the crystals it holds, the rule of
 * the ways, the trips of a fighter of 45 with and without crystals, one piece a trip, the GM shop closed, a bot the shop failed, the crystals
 * kept from the Market, the wiring by the text. Second pass: the crystals of the craft plan and of the shot kit pay for no piece, a slot leaves the
 * craft only for a piece its trip buys. The spoiled copies of the sources are compiled and run by run.ps1: each must fail here.
 */
public class LuxuryTest
{
	static int ok;
	static int bad;
	static final int CRYSTAL_D = 1458;
	static final int CRYSTAL_C = 1459;
	static final int STORMBRINGER = 72;
	static final int SAMURAI_LONGSWORD = 135;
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

	static void eq(Object got, Object want, String what)
	{
		check(want.equals(got), what + " = " + want + (want.equals(got) ? "" : " (got " + got + ")"));
	}

	// ---------------------------------------------------------------- the snapshots

	static AiBrain.Profile profile(String role)
	{
		return switch (role)
		{
			case "TANK" -> new AiBrain.Profile(List.of("SWORD1H", "BLUNT1H"), "HEAVY", true, false, role);
			case "DUELIST" -> new AiBrain.Profile(List.of("DUAL", "SWORD2H", "SWORD1H"), "HEAVY", false, false, role);
			case "WARRIOR" -> new AiBrain.Profile(List.of("SWORD2H", "BLUNT2H", "POLE"), "HEAVY", false, false, role);
			default -> new AiBrain.Profile(List.of("MAGIC"), "MAGIC", false, true, role);
		};
	}

	/** The plan's first weapon of {@code weapon}, its set 1 of {@code armor}; the places left empty are filled with the best of that grade. */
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
				worn[i] = (armor * 1_000_000_000L) + 999_000_000L;
			}
		}
		return worn;
	}

	/** A bot of {@code level} with its weapon / armor grade, adena, crystals in the bag and in the warehouse; {@code off} - the Luxury Shop failed it. */
	static AiBrain.Snapshot snap(String role, int level, int weapon, int armor, int adena, int[] bag, int[] wh, Map<Integer, AiSupply.Use> reagents, boolean off)
	{
		final AiBrain.Profile p = profile(role);
		return new AiBrain.Snapshot(level, p, adena, crystals(bag), crystals(wh), wear(p, level, weapon, armor), weapon, false, 0, 0, 0, false, 0, 0, 0, 0, reagents, false, List.of(), off);
	}

	/** The same bot with the crystals of its craft plan. */
	static AiBrain.Snapshot planned(AiBrain.Snapshot s, Map<Integer, Integer> craft)
	{
		return new AiBrain.Snapshot(s.level(), s.profile(), s.adena(), s.bag(), s.wh(), s.worn(), s.weaponGrade(), s.bow(), 0, 0, 0, false, 0, 0, 0, s.professionFund(), s.reagents(), false, s.spares(), s.luxuryOff(), craft);
	}

	static AiBrain.Snapshot bot45(int adena, int d, int c)
	{
		return snap("DUELIST", 45, D, D, adena, new int[]
		{
			d,
			c
		}, new int[2], Map.of(), false);
	}

	static Map<Integer, Integer> crystals(int[] dc)
	{
		final Map<Integer, Integer> out = new HashMap<>();
		if (dc[0] > 0)
		{
			out.put(CRYSTAL_D, dc[0]);
		}
		if (dc[1] > 0)
		{
			out.put(CRYSTAL_C, dc[1]);
		}
		return out;
	}

	/**
	 * AiData reads the jewels and the sets of the role plans through Set.copyOf - their order is another one in every JVM; here the best first, as
	 * GearPlan says (the live bots go by the class table, which keeps its order).
	 */
	@SuppressWarnings("unchecked")
	static void fixOrder() throws Exception
	{
		final Field f = AiData.class.getDeclaredField("_plans");
		f.setAccessible(true);
		final java.util.Comparator<Integer> best = java.util.Comparator.comparingInt((Integer id) -> AiData.getGear(id) == null ? 0 : -AiData.getGear(id).price()).thenComparing(java.util.Comparator.naturalOrder());
		final Map<String, Map<Integer, AiData.GearPlan>> out = new HashMap<>();
		((Map<String, Map<Integer, AiData.GearPlan>>) f.get(null)).forEach((role, byGrade) ->
		{
			final Map<Integer, AiData.GearPlan> fixed = new HashMap<>();
			byGrade.forEach((grade, p) -> fixed.put(grade, new AiData.GearPlan(p.weapons(), new java.util.LinkedHashSet<>(p.set1().stream().sorted(best).toList()), p.set1Name(), new java.util.LinkedHashSet<>(p.set2().stream().sorted(best).toList()), p.set2Name(), p.jewels().stream().sorted(best).toList(), p.shields())));
			out.put(role, fixed);
		});
		f.set(null, out);
	}

	static void setShop(boolean open) throws Exception
	{
		final Field f = AiLife.class.getDeclaredField("_gmShop");
		f.setAccessible(true);
		f.setBoolean(null, open);
	}

	static AiData.Gear weaponOf(AiBrain.TripPlan plan)
	{
		return plan.gmGear().stream().map(AiData::getGear).filter(g -> g.slot().equals("weapon")).findFirst().orElse(null);
	}

	static AiBrain.TripPlan plan(String who, AiBrain.Snapshot s)
	{
		final AiBrain.TripPlan plan = AiBrain.planTrip(s);
		System.out.println("     " + who + ": " + plan.gmGear().stream().map(id -> AiData.getGear(id).name()).toList() + ", luxury " + plan.luxury() + " [" + plan.reason() + "]");
		return plan;
	}

	/** The plan is the one of a bot without the Luxury Shop (the behaviour before ADR-0076). */
	static void asBefore(String who, AiBrain.Snapshot s)
	{
		final AiBrain.TripPlan now = plan(who, s);
		final AiBrain.TripPlan before = AiBrain.planTrip(s.withoutLuxury());
		check((now.luxury() == 0) && now.gmGear().equals(before.gmGear()) && now.reason().equals(before.reason()) && (now.fromBank() == before.fromBank()) && (now.giran() == before.giran()), who + ": the plan without the Luxury Shop, word for word (luxury " + now.luxury() + ", gear " + now.gmGear() + " / " + before.gmGear() + ", bank " + now.fromBank() + " / " + before.fromBank() + ", giran " + now.giran() + " / " + before.giran() + ", reason [" + now.reason() + "] / [" + before.reason() + "])");
		check((AiGearDeal.townWeaponGrade(s) == AiGearDeal.townWeaponGrade(s.withoutLuxury())) && (AiGearDeal.weaponCost(s) == AiGearDeal.weaponCost(s.withoutLuxury())), who + ": the weapon it saves for is the same");
	}

	// ---------------------------------------------------------------- the checks

	static void catalogue()
	{
		System.out.println("K the catalogue of the exchanges (kb\\shops.json)");
		check(AiKb.luxuryGoods().stream().allMatch(g -> AiData.getGear(g.itemId()) != null), "every exchange of the catalogue is gear of the KB");
		final List<AiKb.LuxuryGood> goods = AiKb.luxuryGoods().stream().filter(g -> AiData.getGear(g.itemId()) != null).toList();
		eq(goods.stream().filter(g -> (g.listId() == 300974001) && (g.npcId() == 30097)).count(), 15L, "the weapons of Galladucci (30097)");
		eq(goods.stream().filter(g -> (g.listId() == 300984001) && (g.npcId() == 30098)).count(), 23L, "the armor and the jewels of Alexandria (30098)");
		eq(goods.size(), 38, "nothing else (no crystals of souls)");
		check(AiKb.luxury(4636) == null, "a Soul Crystal of list 300984002 (4636) is no gear of the Luxury Shop");
		check(goods.stream().allMatch(g -> AiData.getGear(g.itemId()).grade() == C), "every piece is of C grade");
		check(goods.stream().allMatch(g -> g.pay().keySet().stream().allMatch(id -> (id == CRYSTAL_D) || (id == CRYSTAL_C))), "paid with D and C crystals alone");
		check(goods.stream().allMatch(g -> AiKb.spawnTotal(g.npcId()) > 0), "both NPCs stand in the world");
		eq(AiKb.luxury(STORMBRINGER).pay(), Map.of(CRYSTAL_C, 573, CRYSTAL_D, 2865), "Stormbringer");
		eq(AiData.getGear(SAMURAI_LONGSWORD).name(), "Samurai Longsword", "item 135");
		check(AiKb.luxury(SAMURAI_LONGSWORD) == null, "Samurai Longsword is not in the Luxury Shop");
		check(goods.stream().noneMatch(g -> AiData.getGear(g.itemId()).price() > 4_300_000), "no top C weapon there (above 4 300 000)");
	}

	static void prices()
	{
		System.out.println("P the price of Stormbringer for a bot (the GM shop open: 650 / 3 000 a crystal)");
		eq(AiMultisell.luxuryPrice(STORMBRINGER, bot45(0, 0, 0)), 3_581_250L, "no crystals");
		eq(AiMultisell.luxuryPrice(STORMBRINGER, bot45(0, 2865, 0)), 1_719_000L, "2 865 D of its own");
		eq(AiMultisell.luxuryPrice(STORMBRINGER, bot45(0, 2865, 573)), 0L, "all the crystals its own");
		eq(AiMultisell.luxuryPrice(STORMBRINGER, bot45(0, 9000, 9000)), 0L, "more than enough");
		eq(AiMultisell.luxuryPrice(STORMBRINGER, snap("DUELIST", 45, D, D, 0, new int[]{1000, 500}, new int[]{1865, 73}, Map.of(), false)), 0L, "the bag and the warehouse together");
		final Map<Integer, AiSupply.Use> pet = Map.of(CRYSTAL_D, new AiSupply.Use(AiSupply.Group.PET, 85), CRYSTAL_C, new AiSupply.Use(AiSupply.Group.PET, 40.1));
		eq(AiMultisell.luxuryReserve(CRYSTAL_D, pet), 340, "a summoner keeps 4 hours of D crystals");
		eq(AiMultisell.luxuryReserve(CRYSTAL_C, pet), 161, "... of C crystals, rounded up");
		eq(AiMultisell.luxuryPrice(STORMBRINGER, snap("NUKER", 45, D, D, 0, new int[]{2865, 573}, new int[2], pet, false)), (340 * 650L) + (161 * 3000L), "the stock of the pet is bought again");
		eq(AiMultisell.luxuryPrice(STORMBRINGER, snap("NUKER", 45, D, D, 0, new int[]{100, 100}, new int[2], pet, false)), 3_581_250L, "less than the pet's stock: nothing of its own, not below 0");
		eq(AiMultisell.luxuryMissing(AiKb.luxury(STORMBRINGER), id -> id == CRYSTAL_D ? 2000 : 600, Map.of()), Map.of(CRYSTAL_D, 865), "the missing crystals with 2 000 D and 600 C");
		eq(AiMultisell.luxuryPrice(STORMBRINGER, snap("DUELIST", 45, D, D, 0, new int[]{2865, 573}, new int[2], Map.of(), true)), AiGearDeal.NO_PRICE, "a bot the shop failed: no price");
		eq(AiMultisell.luxuryPrice(SAMURAI_LONGSWORD, bot45(0, 99_999, 99_999)), AiGearDeal.NO_PRICE, "Samurai Longsword: no price at any crystals");
	}

	static AiGearDeal.Deal decide(long gm, long merchant, long luxury, long market, long craft, long money)
	{
		return AiGearDeal.decide(new AiGearDeal.Prices(gm, merchant, market, craft, luxury), money);
	}

	static void rule()
	{
		System.out.println("R the rule of the ways");
		eq(decide(100, 100, 100, 100, -1, 100).way(), AiGearDeal.Way.BUY_GM, "a tie: the GM shop first");
		eq(decide(-1, 100, 100, 100, -1, 100).way(), AiGearDeal.Way.BUY_MERCHANT, "a tie: then a merchant");
		eq(decide(-1, -1, 100, 100, -1, 100).way(), AiGearDeal.Way.BUY_LUXURY, "a tie: then the Luxury Shop, the Market last");
		eq(decide(100, 100, 99, 100, -1, 100), new AiGearDeal.Deal(AiGearDeal.Way.BUY_LUXURY, 99), "the cheapest: the Luxury Shop");
		eq(decide(100, -1, 0, -1, 50, 0), new AiGearDeal.Deal(AiGearDeal.Way.BUY_LUXURY, 0), "0 is a price: all the crystals its own, no adena");
		eq(decide(-1, -1, 100, -1, 50, 100).way(), AiGearDeal.Way.CRAFT, "dearer than the craft: the craft, as before");
		eq(decide(-1, -1, 100, -1, 50, 10).way(), AiGearDeal.Way.CRAFT, "no money: the craft");
		eq(decide(-1, -1, 100, -1, -1, 99), AiGearDeal.Deal.NONE, "the Luxury Shop alone, no money: nobody saves for it");
		eq(decide(-1, -1, 100, 120, -1, 99), new AiGearDeal.Deal(AiGearDeal.Way.BUY_MARKET, 120), "... the Market is saved for as before");
		eq(decide(200, -1, 100, -1, -1, 99), new AiGearDeal.Deal(AiGearDeal.Way.BUY_LUXURY, 100), "a shop sells it dearer: the cheaper Luxury Shop is saved for");
		eq(new AiGearDeal.Prices(1, 2, 3, 4).luxury(), AiGearDeal.NO_PRICE, "four prices: no Luxury Shop");
		check(new AiGearDeal.Deal(AiGearDeal.Way.BUY_LUXURY, 1).inTown() && new AiGearDeal.Deal(AiGearDeal.Way.BUY_LUXURY, 1).buys(), "a purchase in a town");
	}

	static void trips()
	{
		System.out.println("T the trips of a fighter of 45 in D, the GM shop open");
		final AiBrain.Snapshot some = bot45(1_900_000, 2865, 0);
		final AiBrain.TripPlan lux = plan("2 865 D, 1 900 000", some);
		check((weaponOf(lux) != null) && (lux.luxury() == weaponOf(lux).id()), "2 865 D, 1 900 000: the weapon in the Luxury Shop");
		eq(lux.luxury() == 0 ? -1L : AiMultisell.luxuryPrice(lux.luxury(), some), 1_719_000L, "... for");
		check(lux.giran(), "... the trip goes to Giran");
		check(lux.reason().contains(" in the Luxury Shop"), "... the reason names the Luxury Shop");
		check(!lux.townGear().contains(lux.luxury()), "... the steps of the GM shop and the merchants do not buy it");
		eq(AiGearDeal.weaponHold(some), 1_719_000L, "... the money kept for it");
		check(AiGearDeal.weaponTripDue(some, lux.gmGear(), AiGearDeal.WEAPON_TRIP_MS), "... the trip starts at once");
		final int full = AiBrain.planTrip(bot45(1_900_000, 2865, 573)).luxury();
		check((full != 0) && (AiMultisell.luxuryPrice(full, bot45(0, 2865, 573)) == 0), "all the crystals its own: the Luxury Shop for 0 adena");
		asBefore("no crystals, 1 900 000", bot45(1_900_000, 0, 0));
		final AiBrain.Snapshot rich = bot45(8_000_000, 0, 0);
		asBefore("no crystals, 8 000 000", rich);
		check(weaponOf(AiBrain.planTrip(rich)).grade() == C, "no crystals, the money is there: a C weapon of the GM shop");
		final AiBrain.TripPlan off = AiBrain.planTrip(snap("DUELIST", 45, D, D, 8_000_000, new int[]{2865, 573}, new int[2], Map.of(), true));
		check((off.luxury() == 0) && !off.giran() && (weaponOf(off).grade() == C), "a bot the shop failed: the GM shop, as before");

		System.out.println("O one piece a trip");
		final AiBrain.Snapshot s = snap("NUKER", 45, C, D, 20_000_000, new int[]
		{
			2865,
			573
		}, new int[2], Map.of(), false);
		final AiGearDeal.Buys buys = AiGearDeal.pickBuys(s, new HashMap<>(s.bag()), s.worn().clone(), 20_000_000, 20_000_000, 20_000_000, new StringBuilder());
		check((buys.luxury() != 0) && (buys.ids().size() > 2), "the weapon of C in hand: a piece of armor in the Luxury Shop and more gear: " + buys.ids() + ", luxury " + buys.luxury());
		eq((long) buys.cost(), buys.ids().stream().filter(id -> id != buys.luxury()).mapToLong(id -> AiGearDeal.townPrice(AiData.getGear(id))).sum(), "the crystals pay once - the rest costs the shops' adena");
		final AiBrain.Snapshot spare = new AiBrain.Snapshot(45, s.profile(), 20_000_000, s.bag(), Map.of(), wear(s.profile(), 45, C, C), C, false, 0, 0, 0, false, 0, 0, 0, 0, Map.of(), false, List.of(STORMBRINGER, 2429), false);
		final AiGearDeal.Buys spares = AiGearDeal.pickBuys(spare, new HashMap<>(spare.bag()), filled(), 20_000_000, 20_000_000, 20_000_000, new StringBuilder());
		eq(spares.ids(), List.of(STORMBRINGER, 2429), "two enchant spares of the Luxury Shop's goods");
		check((spares.luxury() == STORMBRINGER) && (spares.cost() == AiGearDeal.townPrice(AiData.getGear(2429))), "... the first for the crystals, the second for adena");
		final AiBrain.Snapshot poor = bot45(300_000, 2865, 100);
		final AiBrain.TripPlan saves = plan("2 865 D + 100 C, 300 000", poor);
		check((AiMultisell.luxuryPrice(2429, poor) == 0) && (saves.luxury() == 0), "it saves for the weapon of the Luxury Shop: its crystals go into no boots");
		check(saves.reason().contains("saving for a C weapon 1419000"), "... the saving: 1 419 000");
		final AiBrain.Snapshot mid = bot45(0, 2865, 573);
		final AiGearDeal.Buys armor = AiGearDeal.pickBuys(mid, new HashMap<>(mid.bag()), mid.worn().clone(), 1_900_000, 1_900_000, 1_900_000, new StringBuilder());
		check((armor.luxury() != 0) && AiData.getGear(armor.luxury()).slot().equals("weapon"), "the crystals of the weapon go into the weapon: " + armor.ids());
		check((AiMultisell.luxuryPrice(2429, mid) == 0) && (AiGearDeal.prices(AiData.getGear(2429), mid, null).luxury() == AiGearDeal.NO_PRICE), "... the boots are free for these crystals and have no price meanwhile");
	}

	// ---------------------------------------------------------------- the second pass: the craft as it was

	static final int CHAIN_SHIRT = 354;

	/** The plan's C pieces of the Luxury Shop for a bot of this role with a C weapon and D armor, the dearest first. */
	static AiKb.LuxuryGood armorOf(AiBrain.Profile p)
	{
		return AiKb.luxuryGoods().stream().filter(g -> !AiData.getGear(g.itemId()).slot().equals("weapon") && AiGearDeal.inPlan(p, AiData.getGear(g.itemId()))).max(java.util.Comparator.comparingInt(g -> g.pay().get(CRYSTAL_D))).orElseThrow();
	}

	static void craftPlan()
	{
		System.out.println("G the crystals of the craft plan");
		eq(AiMultisell.craftCrystals(Map.of(CRYSTAL_D, 5, 57, 9, 1460, 3)), Map.of(CRYSTAL_D, 5), "of the plan's items only the D and C crystals");
		final AiBrain.Profile p = profile("NUKER");
		final AiKb.LuxuryGood good = armorOf(p);
		final int[] exact =
		{
			good.pay().get(CRYSTAL_D),
			good.pay().get(CRYSTAL_C)
		};
		final AiBrain.Snapshot free = snap("NUKER", 55, C, D, 5_000_000, exact, new int[2], Map.of(), false);
		check(plan("55 with the crystals of " + AiData.getGear(good.itemId()).name(), free).luxury() != 0, "55, no craft plan: a piece in the Luxury Shop");
		eq(plan("the same, the crystals are its B goal's", planned(free, good.pay())).luxury(), 0, "55, the crystals are exactly its craft goal's: no Luxury Shop");

		final AiBrain.Snapshot s = bot45(0, 4000, 800);
		final AiBrain.Snapshot held = planned(s, Map.of(CRYSTAL_D, 3500));
		eq(AiMultisell.luxuryPrice(CHAIN_SHIRT, s), 0L, "45 with 4 000 D, 800 C: Chain Mail Shirt");
		eq(AiMultisell.luxuryPrice(CHAIN_SHIRT, held), 135 * 650L, "... 3 500 D in its craft plan: dearer by the crystals it must buy");
		eq(AiMultisell.luxuryPrice(STORMBRINGER, held), 0L, "... the weapon is not (the weapon first)");

		// A craft ready now: a C piece of the plan with everything in the bag.
		final AiData.Recipe ready = java.util.stream.Stream.concat(p.plan(C).set1().stream(), p.plan(C).set2().stream()).filter(id -> id != good.itemId()).map(AiData::getGear).filter(g -> !g.recipes().isEmpty() && !g.slot().equals(AiData.getGear(good.itemId()).slot())).map(g -> AiData.getRecipe(g.recipes().get(0))).findFirst().orElseThrow();
		final AiBrain.Snapshot craft = withCraft(snap("NUKER", 45, C, D, 10_000_000, exact, new int[2], Map.of(), false), ready);
		final AiBrain.TripPlan trip = plan("a craft ready", craft);
		check(!trip.crafts().isEmpty() && (trip.luxury() == 0), "a trip with a craft (" + ready.name() + "): no piece of the Luxury Shop");
	}

	static AiBrain.Snapshot withCraft(AiBrain.Snapshot s, AiData.Recipe r)
	{
		final Map<Integer, Integer> bag = new HashMap<>(s.bag());
		for (int[] ing : r.ingredients())
		{
			bag.merge(ing[0], ing[1], Integer::sum);
		}
		return new AiBrain.Snapshot(s.level(), s.profile(), s.adena(), bag, s.wh(), s.worn(), s.weaponGrade(), s.bow(), 0, 0, 0, false, 0, 0, 0, 0, s.reagents(), false, List.of(), s.luxuryOff());
	}

	static void kept()
	{
		System.out.println("H what the step leaves: the pet, the shot kit, the craft plan");
		final Map<Integer, AiSupply.Use> pet = Map.of(CRYSTAL_D, new AiSupply.Use(AiSupply.Group.PET, 85));
		final Map<Integer, Integer> craft = Map.of(CRYSTAL_D, 1000, CRYSTAL_C, 50);
		final Map<Integer, Integer> kit = Map.of(CRYSTAL_D, 60);
		final AiKb.LuxuryGood shirt = AiKb.luxury(CHAIN_SHIRT); // 635 D + 127 C
		final Map<Integer, Integer> all = AiMultisell.crystalsKept(shirt, pet, craft, kit);
		eq(all, Map.of(CRYSTAL_D, 340 + 1000 + 60, CRYSTAL_C, 50), "an armor piece: all three");
		eq(AiMultisell.crystalsKept(AiKb.luxury(STORMBRINGER), pet, craft, kit), Map.of(CRYSTAL_D, 340 + 60, CRYSTAL_C, 0), "a weapon: the pet and the kit");
		final Map<Integer, Integer> bagKept = AiMultisell.crystalsKept(shirt, pet, Map.of(), kit);
		boolean enough = true;
		boolean rest = true;
		boolean noMore = true;
		for (int bag : new int[]{0, 60, 300, 900, 5000})
		{
			for (int wh : new int[]{0, 100, 700, 1500, 9000})
			{
				final Map<Integer, Integer> lack = AiMultisell.luxuryMissing(shirt, id -> bag + wh, all);
				final Map<Integer, Integer> take = AiMultisell.luxuryTake(shirt, id -> bag, id -> wh, bagKept, lack);
				for (int id : shirt.pay().keySet())
				{
					final int n = take.getOrDefault(id, 0);
					final int inBag = bag + n + lack.getOrDefault(id, 0);
					enough &= (inBag >= shirt.pay().get(id)) && (n <= wh);
					rest &= ((inBag - shirt.pay().get(id)) + (wh - n)) >= Math.min(bag + wh, all.get(id));
					noMore &= (n == 0) || (inBag <= (shirt.pay().get(id) + bagKept.get(id)));
				}
			}
		}
		check(enough, "25 bags and warehouses: the bag pays the price after the purchase");
		check(rest, "... what is kept is left after the exchange (or all there was)");
		check(noMore, "... nothing more comes out of the warehouse than the price, the pet's stock and the kit");
		eq(AiMultisell.luxuryTake(shirt, id -> 0, id -> 2000, bagKept, Map.of()), Map.of(CRYSTAL_D, 1035, CRYSTAL_C, 127), "the pet's stock and the kit come along, the craft plan's crystals stay");
		final AiData.Recipe shots = AiBrain.shotRecipe(AiBrain.shotFor(profile("DUELIST"), D));
		final AiShotKit.Kit k = AiShotKit.kit(shots, 2700, Map.of(), 10);
		final int per = java.util.Arrays.stream(shots.ingredients()).filter(i -> i[0] == CRYSTAL_D).mapToInt(i -> i[1]).sum();
		eq(k.crystals(), Map.of(CRYSTAL_D, (k.crafts() * per) - 10), "the kit of 2 700 shots: the crystals of its crafts less those of the junk");
	}

	/** The slots a purchase covers. */
	static Set<String> slotsOf(AiBrain.TripPlan plan)
	{
		final Set<String> out = new HashSet<>();
		for (int id : plan.gmGear())
		{
			out.add(AiData.getGear(id).slot());
			if (AiData.getGear(id).full())
			{
				out.add("legs");
			}
		}
		return out;
	}

	static int left;
	static int cases;

	/** A slot that is crafted without the Luxury Shop and is not with it must be bought by the trip, unless the crystals went into another piece of it. */
	static void slots(boolean open) throws Exception
	{
		System.out.println("S a slot leaves the craft only for a purchase, the GM shop " + (open ? "open" : "closed"));
		setShop(open);
		try
		{
			left = 0;
			cases = 0;
			final List<String> lost = new ArrayList<>();
			for (String role : List.of("DUELIST", "TANK", "NUKER"))
			{
				for (int level : new int[]{25, 45, 50, 55})
				{
					for (int weapon : new int[]{D, C})
					{
						for (int adena : new int[]{60_000, 400_000, 700_000, 1_800_000, 3_000_000, 9_000_000})
						{
							for (int[] dc : new int[][]{{0, 0}, {300, 0}, {300, 60}, {640, 40}, {1000, 100}, {2865, 100}, {2865, 573}})
							{
								if ((level == 25) && (weapon == C))
								{
									continue;
								}
								final AiBrain.Snapshot s = snap(role, level, level == 25 ? 0 : weapon, level == 25 ? 0 : D, adena, dc, new int[2], Map.of(), false);
								cases++;
								final Set<String> gone = new HashSet<>(AiGearDeal.craftSlots(s.withoutLuxury()));
								gone.removeAll(AiGearDeal.craftSlots(s));
								if (gone.isEmpty())
								{
									continue;
								}
								left += gone.size();
								final AiBrain.TripPlan trip = AiBrain.planTrip(s);
								gone.removeAll(slotsOf(trip));
								// The shot kit of the same trip took crystals: what they alone made cheap waits too.
								final AiBrain.Snapshot rest = s.without(AiShotKit.bagCrystals(s, AiSupply.Rates.NONE, trip.supplies()));
								gone.removeAll(AiGearDeal.craftSlots(rest));
								if (AiGearDeal.weaponPrice(rest, C) > AiGearDeal.weaponPrice(s, C))
								{
									gone.remove("weapon");
								}
								if (!gone.isEmpty() && (trip.luxury() == 0))
								{
									lost.add(role + " " + level + " weapon " + weapon + " adena " + adena + " D/C " + dc[0] + "/" + dc[1] + ": " + gone + " bought " + trip.gmGear());
								}
							}
						}
					}
				}
			}
			lost.stream().limit(12).forEach(l -> System.out.println("     " + l));
			System.out.println("     " + cases + " bots, " + left + " slots left the craft");
			check(lost.isEmpty(), "no slot is left without a craft and a purchase (" + lost.size() + " of " + cases + " bots)");
			check(open || (left > 0), "(some slots do leave the craft for the Luxury Shop)");
		}
		finally
		{
			setShop(true);
		}
	}

	/** Every slot worn with the best of C: only the spares are left to buy. */
	static long[] filled()
	{
		final long[] worn = new long[AiBrain.SLOTS.length];
		java.util.Arrays.fill(worn, (C * 1_000_000_000L) + 999_999_999L);
		return worn;
	}

	static void closed() throws Exception
	{
		System.out.println("C the GM shop closed");
		setShop(false);
		try
		{
			eq(AiMultisell.luxuryPrice(STORMBRINGER, bot45(0, 0, 0)), AiGearDeal.NO_PRICE, "nobody sells crystals (no traders.json yet): no price");
			eq(AiMultisell.luxuryPrice(STORMBRINGER, bot45(0, 2865, 573)), 0L, "... all its own: 0 all the same");
			final AiBrain.Snapshot mage = snap("NUKER", 45, D, D, 700_000, new int[]{2865, 573}, new int[2], Map.of(), false);
			final AiBrain.TripPlan later = plan("a mage, the shot kit takes crystals of the weapon and nobody sells them", mage);
			check(AiGearDeal.weaponNow(mage) && !AiShotKit.bagCrystals(mage, AiSupply.Rates.NONE, later.supplies()).isEmpty(), "(the weapon was free before the kit)");
			eq(later.luxury(), 0, "... the rest of the crystals waits for the weapon, no armor for them");
			AiTraders.load(10);
			final long price = (573L * AiTraders.price(CRYSTAL_C)) + (2865L * AiTraders.price(CRYSTAL_D));
			eq(AiMultisell.luxuryPrice(STORMBRINGER, bot45(0, 0, 0)), price, "no crystals: by the Luxury Shop's prices");
			check(price == 5_371_875, "... the crystals at the reference price x 1.5, no rate in it - ADR-1011 (" + price + ")");
			final AiBrain.TripPlan full = plan("the full set of crystals, 500 000", bot45(500_000, 2865, 573));
			check((full.luxury() != 0) && (AiData.getGear(full.luxury()).slot().equals("weapon")) && full.giran(), "the full set of crystals: the weapon in the Luxury Shop");
			eq(AiGearDeal.townWeaponGrade(bot45(500_000, 2865, 573)), C, "... a C weapon counts as sold in a town");
			asBefore("no crystals, 500 000", bot45(500_000, 0, 0));
			// ADR-1011: the crystals without the rate mark-up - the money buys them, the Luxury Shop sells the gear for them.
			final AiBrain.TripPlan rich = plan("no crystals, 8 000 000", bot45(8_000_000, 0, 0));
			check((rich.luxury() != 0) && AiData.getGear(rich.luxury()).slot().equals("weapon") && rich.giran(), "no crystals, 8 000 000: the weapon in the Luxury Shop, its crystals bought there");
			final AiBrain.TripPlan some = plan("1 000 D, 2 000 000", bot45(2_000_000, 1000, 0));
			check((some.luxury() != 0) && !AiData.getGear(some.luxury()).slot().equals("weapon"), "1 000 D, 2 000 000: the weapon is out of reach, a piece of armor in the Luxury Shop");
			final AiBrain.TripPlan poor = plan("the full set of crystals, 60 000", bot45(60_000, 2865, 573));
			check(poor.supplies().containsKey(AiBrain.shotFor(profile("DUELIST"), D)) && !poor.reason().contains("from the bank"), "the crystals of the shot kit do not pay for the weapon; nothing is planned from an empty bank");
			final AiBrain.Snapshot broke = bot45(60_000, 2865, 573);
			final AiGearDeal.Buys none = AiGearDeal.pickBuys(broke.without(Map.of(CRYSTAL_D, 9)), new HashMap<>(broke.bag()), broke.worn().clone(), 100, 100, 100, new StringBuilder());
			eq(none.luxury(), 0, "9 crystals short and 100 adena left of the trip: no weapon is planned on credit");
			eq(AiGearDeal.pickBuys(broke, new HashMap<>(broke.bag()), broke.worn().clone(), 100, 100, 100, new StringBuilder()).luxury() != 0, true, "... the full set of crystals: bought for 0");
			final AiData.Recipe ready = profile("DUELIST").plan(C).set1().stream().map(AiData::getGear).filter(g -> !g.recipes().isEmpty()).map(g -> AiData.getRecipe(g.recipes().get(0))).findFirst().orElseThrow();
			final long need = AiGearDeal.weaponPrice(withCraft(snap("DUELIST", 45, D, 0, 0, new int[]{2865, 400}, new int[2], Map.of(), false), ready), C);
			// From 600 000 (29.12): at +500 000 the craft fee and the trip supplies leave less than the weapon price, so the bot rightly buys the weapon now.
			for (int more = 600_000; more <= 900_000; more += 100_000)
			{
				final AiBrain.Snapshot bare = withCraft(snap("DUELIST", 45, D, 0, (int) need + more, new int[]{2865, 400}, new int[2], Map.of(), false), ready);
				final AiBrain.TripPlan waits = AiBrain.planTrip(bare);
				final long spent = waits.gmGear().stream().mapToLong(id -> AiGearDeal.townPrice(AiData.getGear(id))).sum() + waits.crafts().stream().mapToLong(id -> AiData.getRecipe(id).fee()).sum();
				check(!waits.crafts().isEmpty() && (waits.luxury() == 0) && ((bare.adena() - spent) >= need), "a craft first, " + more + " above the price of the weapon (" + need + "): it is left for the next trip (gear and fees " + spent + "; crafts " + waits.crafts() + ", luxury " + waits.luxury() + ", gm gear " + waits.gmGear() + ", left " + (bare.adena() - spent) + ", why: " + waits.reason() + ")");
			}
			eq(AiGearDeal.weaponPrice(bot45(0, 0, 0), C), price, "(the price is known, the bot does not save for it)");
			check(plan("a mage", snap("NUKER", 45, D, D, 8_000_000, new int[2], new int[2], Map.of(), false)).reason().contains(" in the Luxury Shop"), "a mage with 8 000 000 and no crystals: the Luxury Shop, the crystals bought there (ADR-1011)");
		}
		finally
		{
			setShop(true);
		}
	}

	static void failed()
	{
		System.out.println("F a failed step");
		check(!AiGearDeal.luxuryOff("Kael"), "nothing failed yet");
		AiGearDeal.luxuryFailed("Kael", "no road to Giran");
		check(AiGearDeal.luxuryOff("Kael"), "the shop is out for this bot");
		check(!AiGearDeal.luxuryOff("Nari"), "... and for no other");
		eq(AiGearDeal.LUXURY_OFF_MS, 7_200_000L, "... for 2 hours (ms)");
	}

	/** The expected crystals: the cheapest exchange of the plan for the first slot after the weapon that has one. */
	static Map<Integer, Integer> firstArmor(AiBrain.Profile p)
	{
		final AiData.GearPlan plan = p.plan(C);
		final TreeSet<Integer> ids = new TreeSet<>(plan.set1());
		ids.addAll(plan.set2());
		ids.addAll(plan.jewels());
		for (String slot : AiBrain.SLOTS)
		{
			final Map<Integer, Integer> pay = ids.stream().filter(id -> (AiKb.luxury(id) != null) && !slot.equals("weapon") && AiData.getGear(id).slot().equals(slot)).map(id -> AiKb.luxury(id).pay()).min(java.util.Comparator.comparingInt(m -> m.get(CRYSTAL_D))).orElse(null);
			if (pay != null)
			{
				return pay;
			}
		}
		return Map.of();
	}

	static void keep()
	{
		System.out.println("M the crystals kept from the Market");
		final Map<Integer, Integer> weapon = Map.of(CRYSTAL_C, 573, CRYSTAL_D, 2865);
		for (String role : List.of("DUELIST", "WARRIOR", "TANK", "NUKER"))
		{
			final AiBrain.Profile p = profile(role);
			eq(AiGearDeal.luxuryKeep(p, 19, wear(p, 19, 0, 0)), Map.of(), role + " 19: nothing");
			eq(AiGearDeal.luxuryKeep(p, 30, wear(p, 30, D, D)), weapon, role + " 30 in D: the cheapest C weapon");
			eq(AiGearDeal.luxuryKeep(p, 45, wear(p, 45, D, D)), weapon, role + " 45 in D: the same");
			eq(AiGearDeal.luxuryKeep(p, 60, wear(p, 60, D, D)), Map.of(), role + " 60: nothing (B)");
			eq(AiGearDeal.luxuryKeep(p, 45, wear(p, 45, C, D)), firstArmor(p), role + " 45 with a C weapon: the next piece of the plan");
			eq(AiGearDeal.luxuryKeep(p, 45, wear(p, 45, C, C)), Map.of(), role + " 45 in C: nothing");
		}
		check(!firstArmor(profile("NUKER")).isEmpty(), "(a mage's plan has armor of the Luxury Shop)");
	}

	static void plans()
	{
		System.out.println("N the plan of a trip");
		final AiBrain.TripPlan p = new AiBrain.TripPlan(Map.of(), List.of(STORMBRINGER, 60), List.of(), false, 3, false, false, "x", 5, 7, 9, false, false, STORMBRINGER);
		check(p.giran() && p.townGear().equals(List.of(60)), "the piece of the Luxury Shop: to Giran, the rest in the shops");
		check((p.withoutJunk().luxury() == STORMBRINGER) && (p.withWarehouse("w").luxury() == STORMBRINGER) && (p.withCraft(false, true, false, "c").luxury() == STORMBRINGER), "the other steps of the plan keep it");
		final AiBrain.TripPlan goal = p.withCraft(true, false, false, "c");
		check((goal.luxury() == 0) && goal.giran() && goal.gmGear().equals(List.of(60)) && goal.townGear().equals(List.of(60)), "the craft goal is ready: the trip crafts it, the piece of the Luxury Shop waits");
		final AiBrain.TripPlan again = p.withGear(List.of(60), 1, 2, 0);
		check((again.luxury() == 0) && !again.giran() && again.townGear().equals(List.of(60)), "planned again without it: no trip to Giran for it");
		check((new AiBrain.TripPlan(Map.of(), List.of(), List.of(), false, 0, false, false, "", 0, 0, 0).luxury() == 0) && AiBrain.TripPlan.NONE.isEmpty() && !AiBrain.TripPlan.NONE.giran(), "the plans of before: no Luxury Shop");
		final AiBrain.Snapshot off = snap("DUELIST", 45, D, D, 0, new int[2], new int[2], Map.of(), true);
		check(off.withoutFull().luxuryOff() && !bot45(0, 0, 0).withoutFull().luxuryOff() && bot45(0, 0, 0).withoutLuxury().luxuryOff(), "the snapshot keeps luxuryOff");
		check(AiGearDeal.deal(AiData.getGear(SAMURAI_LONGSWORD), bot45(50_000_000, 99_999, 99_999), null).way() != AiGearDeal.Way.BUY_LUXURY, "Samurai Longsword: never the Luxury Shop");
	}

	/** The folder of the spoiled copy ({@code null} - none): its file is read instead of the source. */
	static Path spoiled;

	static String text(Path src, String name) throws Exception
	{
		final Path copy = spoiled == null ? null : spoiled.resolve(name + ".java");
		return Files.readString((copy != null) && Files.exists(copy) ? copy : src.resolve(name + ".java"));
	}

	static void wiring(Path src) throws Exception
	{
		System.out.println("W the wiring by the text");
		final String trip = text(src, "AiTrip");
		final String steps = trip.substring(trip.indexOf("private enum TripStep"), trip.indexOf("DONE", trip.indexOf("private enum TripStep")));
		int at = -1;
		boolean order = true;
		for (String step : List.of("\tBANK_OUT,", "\tGM_SHOP,", "\tGEAR_SHOP,", "\tTRAVEL,", "\tLUXURY,", "\tMARKET_BUY,", "\tWAREHOUSE_OUT,", "\tCRAFT_BUY,", "\tCRYSTALLIZE,", "\tCRAFT,", "\tEQUIP,"))
		{
			order &= steps.indexOf(step) > at;
			at = steps.indexOf(step);
		}
		check(order, "AiTrip: LUXURY right after TRAVEL, before the steps that spend crystals, EQUIP after it");
		check(trip.split("luxuryMissed\\(\"", -1).length == 4, "AiTrip: the blocked walk, no road and the timeout refuse the Luxury Shop");
		final String[][] rules =
		{
			{"AiTrip", "case LUXURY -> _trip.luxury() != 0;", "the step only with a piece"},
			{"AiTrip", "case GM_SHOP -> AiGmShop.open() && !_trip.townGear().isEmpty();", "GM_SHOP without the piece"},
			{"AiTrip", "case GEAR_SHOP -> _gear.left(_trip.townGear());", "GEAR_SHOP without the piece"},
			{"AiTrip", "_gear.step(me, _tripStep == TripStep.GM_SHOP, _trip.townGear())", "the purchases without the piece"},
			{"AiTrip", "_gear.luxuryStep(me, _trip.luxury())", "the step is AiTripGear's"},
			{"AiTrip", "_trip.withGear(fresh.gmGear(), fresh.fromBank(), fresh.saveAdena(), fresh.luxury())", "the plan made again takes its piece"},
			{"AiTripGear", "(id != plan.luxury())", "the pause of the merchants does not hold the piece"},
			{"AiTripGear", "AiMultisell.luxuryExchange(me, desk, good)", "the exchange through AiMultisell"},
			{"AiTripGear", "AiTraders.buy(me, seller, id, n)", "the closed GM shop: the crystals only by AiTraders.buy"},
			{"AiTripGear", "AiSupplyShare.buyOnMarket(_bot, me, e.getKey(), e.getValue(), AiTraders.counterPrice(e.getKey()), AiTrip.spendable(me))", "the Market below the counter's price"},
			{"AiTripGear", "(cost + kitFee) > AiTrip.spendable(me)", "the fee of the shot kit is not spent on crystals"},
			{"AiTripGear", "AiMultisell.crystalsKept(good, reagents, AiMultisell.craftCrystals(_bot.getGoals().getWish().plan()), kitCrystals)", "the step leaves the craft plan, the kit and the pet's stock by the one rule"},
			{"AiTripGear", "final AiShotKit.Kit kit = _trip.kit();", "the kit of this trip"},
			{"AiSocial", "AiMultisell.craftCrystals(bot.getGoals().getWish().plan())", "the snapshot has the crystals of the craft plan"},
			{"AiMarket", "luxuryKept(p).forEach((id, n) -> out.computeIfPresent(id, (k, v) -> v > n ? v - n : null));", "surplusOf keeps the crystals, at most what it has"},
			{"AiBazaarBot", "wish.plan().getOrDefault(itemId, 0) - luxury) >= count", "a barter does not take them either"},
			{"AiSocial", "AiEnchantSpare.sparesToGet(player), AiGearDeal.luxuryOff(player.getName())", "the snapshot knows of a failed step"},
			{"AiBrain", "reserve - s.professionFund() - waits)", "the price of a weapon of the next trip is no gear money"},
			{"AiBrain", "saved, fromBank, supplyFromBank, false, false, buys.luxury());", "planTrip gives the piece to the trip"},
		};
		for (String[] r : rules)
		{
			check(text(src, r[0]).contains(r[1]), r[0] + ": " + r[2]);
		}
		check(text(src, "AiBazaarBot").split("AiMarket\\.surplusOf\\(_bot\\)", -1).length == 4, "AiBazaarBot: the orders, the lots and the swaps take the surplus of AiMarket");
		final String step = text(src, "AiTripGear");
		check(!step.contains("import org.l2jmobius.gameserver.mechanics") && !java.util.regex.Pattern.compile("addItem\\(|reduceAdena\\(|transferItem\\(|destroyItem|useEquippableItem|equipItem").matcher(step).find(), "AiTripGear: no core call of its own, nothing is put on");
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			AiData.loadKb();
			check(AiKb.luxuryGoods().isEmpty() && (AiMultisell.luxuryPrice(STORMBRINGER, bot45(0, 2865, 573)) == AiGearDeal.NO_PRICE), "the KB of the items not loaded yet: no Luxury Shop");
			AiKb.load();
			fixOrder();
			AiGearDeal.gmLive = id -> -1; // No core multisells here: the KB gmPrice.
			setShop(true);
			spoiled = args.length > 1 ? Path.of(args[1]) : null;
			catalogue();
			prices();
			rule();
			trips();
			craftPlan();
			kept();
			slots(true);
			closed();
			slots(false);
			failed();
			keep();
			plans();
			wiring(Path.of(args[0]));
		}
		catch (Throwable e)
		{
			e.printStackTrace();
			bad++;
			System.out.println("  FAIL exception: " + e);
		}
		System.out.println("checks: " + ok + " ok, " + bad + " failed");
		System.out.flush();
		Runtime.getRuntime().halt(bad == 0 ? 0 : 1);
	}
}
