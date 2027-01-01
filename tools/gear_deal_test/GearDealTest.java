package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * G1b harness (owner 14.12: the D and C grade craft too; buy or craft by the prices; the GM shop on / off; the D sets of the merchants).
 * <ol>
 * <li>The rule on numbers: AiGearDeal.decide - every way, the GM shop open / closed, affordable or not, "no price" (-1) is not 0, ties.</li>
 * <li>On the real kb\*.json (copies in data\aibots\kb of the run folder): a fighter of Lv 25 in No grade and a mage of Lv 45 in D - with the
 * GM shop open the shop where it is not dearer than the craft, with it closed a merchant with a spawn for the D pieces it sells and a
 * craft for the rest and for every C piece; AiCraft.candidates gives D / C goals only where the deal is a craft; one way a slot in
 * AiBrain.planTrip; the B+ rules unchanged.</li>
 * <li>By the text of the sources: no MIN_GRADE, GRADE_B in holdsB / AiClanLife / AiBazaarBot, AiCraftGrade and AiGearDeal import no core,
 * the GM shop literal and gmShop() not in the new files, the purchase only through AiSocial.buyFromNpc; spoiled copies are caught.</li>
 * </ol>
 */
public class GearDealTest
{
	static int ok;
	static int bad;
	static final int D = 1;
	static final int C = 2;
	static final int B = 3;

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

	// ---------------------------------------------------------------- 1. the rule on numbers

	static AiGearDeal.Deal d(long gm, long merchant, long market, long craft, long money)
	{
		return AiGearDeal.decide(new AiGearDeal.Prices(gm, merchant, market, craft), money);
	}

	static boolean is(AiGearDeal.Deal deal, AiGearDeal.Way way, long price)
	{
		return (deal.way() == way) && (deal.price() == price);
	}

	static void numbers()
	{
		System.out.println("N the rule on numbers (AiGearDeal.decide)");
		check(is(d(100, 90, 80, 200, 1000), AiGearDeal.Way.BUY_MARKET, 80), "all ways open: the cheapest (the Market 80)");
		check(is(d(100, 90, -1, 200, 1000), AiGearDeal.Way.BUY_MERCHANT, 90), "a merchant cheaper than the GM shop: the merchant");
		check(is(d(100, 100, 100, 200, 1000), AiGearDeal.Way.BUY_GM, 100), "a tie: the GM shop first");
		check(is(d(-1, 100, 100, 200, 1000), AiGearDeal.Way.BUY_MERCHANT, 100), "a tie without the GM shop: the merchant before the Market");
		check(is(d(-1, 100, -1, 200, 1000), AiGearDeal.Way.BUY_MERCHANT, 100), "the GM shop closed: the merchant");
		check(is(d(-1, -1, -1, 50, 1000), AiGearDeal.Way.CRAFT, 50), "nobody sells it: the craft");
		check(is(d(300, -1, -1, 200, 1000), AiGearDeal.Way.CRAFT, 200), "the GM shop dearer than the craft: the craft");
		check(is(d(200, -1, -1, 200, 1000), AiGearDeal.Way.BUY_GM, 200), "the GM shop as dear as the craft: the GM shop");
		check(is(d(100, -1, -1, 200, 50), AiGearDeal.Way.CRAFT, 200), "the money does not reach the purchase: the craft");
		check(is(d(100, -1, -1, 200, 100), AiGearDeal.Way.BUY_GM, 100), "the money exactly the price: the purchase");
		check(is(d(100, -1, -1, -1, 50), AiGearDeal.Way.BUY_GM, 100), "not affordable and no craft: the purchase all the same (saving for it)");
		check(is(d(-1, -1, -1, -1, 1000), AiGearDeal.Way.NONE, AiGearDeal.NO_PRICE), "no way at all: NONE, price -1");
		check(is(d(0, -1, -1, 100, 0), AiGearDeal.Way.BUY_GM, 0), "0 is a price: a free GM shop line is bought with 0 adena");
		check(is(d(-1, 0, -1, 100, 0), AiGearDeal.Way.BUY_MERCHANT, 0), "0 is a price: a free merchant line");
		check(is(d(100, -1, -1, 0, 1000), AiGearDeal.Way.CRAFT, 0), "a craft of 0 (all held, no fee) beats a purchase of 100");
		check(is(d(-1, -1, -1, 0, 0), AiGearDeal.Way.CRAFT, 0), "a craft of 0 is a way (not \"no price\")");
		check(d(-1, -1, -1, -1, 0) != null && !d(-1, -1, -1, -1, 0).buys(), "NONE buys nothing");
		check(d(100, -1, -1, -1, 1000).inTown() && d(-1, 100, -1, -1, 1000).inTown() && !d(-1, -1, 100, -1, 1000).inTown(), "in town: the GM shop and a merchant, not the Market");
		check(d(-1, -1, 100, -1, 1000).buys() && !d(-1, -1, -1, 100, 1000).buys(), "buys: the Market yes, the craft no");
		check(is(d(-1, -1, 70, 60, 1000), AiGearDeal.Way.CRAFT, 60), "the Market dearer than the craft: the craft");
		check(AiGearDeal.means(new AiBrain.Snapshot(30, null, 1000, Map.of(), Map.of(57, 500), new long[AiBrain.SLOTS.length], 0, false, 0, 0, 0, false, 0, 300, 0, 0)) == 1200, "means: bag 1000 + bank 500 - road 300 = 1200");
		check(AiGearDeal.means(new AiBrain.Snapshot(30, null, 100, Map.of(), Map.of(), new long[AiBrain.SLOTS.length], 0, false, 0, 0, 0, false, 0, 300, 0, 0)) == 0, "means never below 0");
		// One way a piece: the deal is one value - never a purchase and a craft at once.
		int both = 0;
		for (long gm : new long[] { -1, 0, 100, 300 })
		{
			for (long craft : new long[] { -1, 0, 200 })
			{
				for (long money : new long[] { 0, 150, 1000 })
				{
					final AiGearDeal.Deal x = d(gm, -1, -1, craft, money);
					both += (x.buys() && (x.way() == AiGearDeal.Way.CRAFT)) ? 1 : 0;
				}
			}
		}
		check(both == 0, "one way a piece over 36 combinations");
	}

	// ---------------------------------------------------------------- 2. the real KB

	static AiBrain.Profile fighter()
	{
		return new AiBrain.Profile(List.of("SWORD2H", "BLUNT2H", "POLE"), "HEAVY", false, false, "WARRIOR");
	}

	static AiBrain.Profile mage()
	{
		return new AiBrain.Profile(List.of("MAGIC"), "MAGIC", false, true, "NUKER");
	}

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

	/** The set 1 armor, the first weapon and the jewels of a role's plan of a grade (none - an empty list). */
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

	static AiBrain.Snapshot snap(AiBrain.Profile p, int level, List<Integer> worn, int adena)
	{
		return new AiBrain.Snapshot(level, p, adena, new HashMap<>(), new HashMap<>(), wear(p, level, worn), 0, false, 0, 0, 0, false, 0, 0, 0, 0);
	}

	/** The same, and the armor places the plan's set 1 leaves empty (a mage's head / feet) worn at {@code grade} - a bot "in D" is in D all over. */
	static AiBrain.Snapshot snapIn(AiBrain.Profile p, int level, List<Integer> worn, int adena, int grade)
	{
		final long[] w = wear(p, level, worn);
		for (int i = 1; i <= 5; i++) // chest, legs, head, gloves, feet
		{
			if (w[i] == 0)
			{
				w[i] = (grade * 1_000_000_000L) + 1;
			}
		}
		return new AiBrain.Snapshot(level, p, adena, new HashMap<>(), new HashMap<>(), w, 0, false, 0, 0, 0, false, 0, 0, 0, 0);
	}

	/** The plan's pieces of a grade: the weapons, both sets, the shields, the jewels. */
	static List<Integer> planPieces(AiBrain.Profile p, int grade)
	{
		final AiData.GearPlan plan = p.plan(grade);
		final Set<Integer> out = new LinkedHashSet<>();
		if (plan != null)
		{
			out.addAll(plan.weapons());
			out.addAll(plan.set1());
			out.addAll(plan.set2());
			out.addAll(plan.shields());
			out.addAll(plan.jewels());
		}
		return new ArrayList<>(out);
	}

	static void setShop(boolean open) throws Exception
	{
		final Field f = AiLife.class.getDeclaredField("_gmShop");
		f.setAccessible(true);
		f.setBoolean(null, open);
	}

	static String name(int id)
	{
		final AiData.Gear g = AiData.getGear(id);
		return (g != null ? g.name() : "?") + " " + id;
	}

	static long min(long a, long b)
	{
		return a < 0 ? b : b < 0 ? a : Math.min(a, b);
	}

	/** The open-shop rule on one piece, by its own prices: the GM shop when it is the cheapest purchase, affordable and not dearer than the craft. */
	static Map<AiGearDeal.Way, Integer> openShop(String who, AiBrain.Profile p, AiBrain.Snapshot s, int grade)
	{
		final Map<AiGearDeal.Way, Integer> count = new LinkedHashMap<>();
		boolean rule = true;
		final StringBuilder wrong = new StringBuilder();
		for (int id : planPieces(p, grade))
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g == null) || (AiBrain.score(g, p, s.level()) <= 0))
			{
				continue;
			}
			final AiGearDeal.Prices pr = AiGearDeal.prices(g, s, null);
			final AiGearDeal.Deal deal = AiGearDeal.deal(g, s, null);
			count.merge(deal.way(), 1, Integer::sum);
			final long other = min(pr.merchant(), pr.market());
			final boolean gmBest = (pr.gm() >= 0) && ((other < 0) || (pr.gm() <= other));
			final boolean expectGm = gmBest && (pr.gm() <= AiGearDeal.means(s)) && ((pr.craft() < 0) || (pr.gm() <= pr.craft()));
			final boolean expectCraft = (pr.craft() >= 0) && gmBest && (pr.gm() > pr.craft());
			System.out.println("     " + who + " " + name(id) + ": gm " + pr.gm() + ", merchant " + pr.merchant() + ", market " + pr.market() + ", craft " + pr.craft() + " -> " + deal.way());
			if ((expectGm && (deal.way() != AiGearDeal.Way.BUY_GM)) || (expectCraft && (deal.way() != AiGearDeal.Way.CRAFT)))
			{
				rule = false;
				wrong.append(' ').append(name(id));
			}
		}
		check(rule, who + ", the GM shop open: BUY_GM where the shop is the cheapest and not dearer than the craft, CRAFT where the craft is cheaper" + wrong);
		return count;
	}

	/** The closed-shop rule on one piece: never the GM shop; D - a merchant with a spawn where he is not dearer than the craft; C - the craft. */
	static Map<AiGearDeal.Way, Integer> closedShop(String who, AiBrain.Profile p, AiBrain.Snapshot s, int grade)
	{
		final Map<AiGearDeal.Way, Integer> count = new LinkedHashMap<>();
		boolean rule = true;
		final StringBuilder wrong = new StringBuilder();
		for (int id : planPieces(p, grade))
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g == null) || (AiBrain.score(g, p, s.level()) <= 0))
			{
				continue;
			}
			final AiGearDeal.Prices pr = AiGearDeal.prices(g, s, null);
			final AiGearDeal.Deal deal = AiGearDeal.deal(g, s, null);
			count.merge(deal.way(), 1, Integer::sum);
			System.out.println("     " + who + " " + name(id) + ": gm " + pr.gm() + ", merchant " + pr.merchant() + ", craft " + pr.craft() + " -> " + deal.way());
			boolean fine = (pr.gm() < 0) && (deal.way() != AiGearDeal.Way.BUY_GM);
			if ((pr.merchant() >= 0) && (pr.merchant() <= AiGearDeal.means(s)) && ((pr.craft() < 0) || (pr.merchant() <= pr.craft())))
			{
				fine &= deal.way() == AiGearDeal.Way.BUY_MERCHANT;
			}
			else if ((pr.merchant() < 0) && (pr.craft() >= 0))
			{
				fine &= deal.way() == AiGearDeal.Way.CRAFT;
			}
			if (deal.way() == AiGearDeal.Way.BUY_MERCHANT)
			{
				boolean spawned = false;
				for (int npc : AiKb.sellersOf(id))
				{
					spawned |= (AiKb.spawnTotal(npc) > 0) && (AiKb.shopPrice(npc, id) >= 0) && (npc != AiGmShop.NPC_ID);
				}
				fine &= spawned;
			}
			if (!fine)
			{
				rule = false;
				wrong.append(' ').append(name(id));
			}
		}
		check(rule, who + ", the GM shop closed: no BUY_GM; a merchant with a spawn where he sells it not dearer than the craft; else the craft" + wrong);
		return count;
	}

	/** Every goal of AiCraft.candidates below B is a piece whose deal is a craft; returns the goals' slots. */
	static Set<String> goals(String who, AiBrain.Snapshot s, int expectGrade)
	{
		final List<AiCraft.Target> all = AiCraft.candidates(s, null);
		final Set<String> slots = new LinkedHashSet<>();
		boolean craftOnly = true;
		boolean grade = true;
		for (AiCraft.Target t : all)
		{
			final AiData.Gear g = AiData.getGear(t.item());
			slots.add(t.slot());
			System.out.println("     goal " + t.slot() + ": " + name(t.item()) + " (" + AiCraft.gradeName(g.grade()) + ", recipe " + t.recipe().id() + ")");
			craftOnly &= AiGearDeal.deal(g, s, null).way() == AiGearDeal.Way.CRAFT;
			grade &= (g.grade() == expectGrade) || AiBrain.isJewel(g.slot());
		}
		check(all.stream().allMatch(t -> AiData.getGear(t.item()).grade() < B), who + ": every goal is below B (D / C)");
		check(craftOnly, who + ": every goal is a piece AiGearDeal crafts (" + all.size() + " goals)");
		check(grade, who + ": the armor / weapon goals are " + AiCraft.gradeName(expectGrade));
		return slots;
	}

	/** One way a slot: the trip buys nothing in a slot with a craft goal below B, and buys only pieces whose deal is in town. */
	static void oneWay(String who, AiBrain.Snapshot s, boolean closed)
	{
		final AiBrain.TripPlan plan = AiBrain.planTrip(s);
		final Set<String> crafted = AiGearDeal.craftSlots(s);
		boolean apart = true;
		boolean inTown = true;
		boolean noGm = true;
		for (int id : plan.gmGear())
		{
			final AiData.Gear g = AiData.getGear(id);
			apart &= !crafted.contains(g.slot());
			inTown &= AiGearDeal.deal(g, s, null).inTown();
			noGm &= !closed || (AiGearDeal.gmPrice(g) < 0);
		}
		System.out.println("     " + who + ": trip gear " + plan.gmGear().stream().map(GearDealTest::name).toList() + ", craft slots " + crafted + " (" + plan.reason() + ")");
		check(apart, who + ": no trip purchase in a slot with a craft goal below B");
		check(inTown, who + ": every trip purchase has a deal in town (the GM shop / a merchant)");
		if (closed)
		{
			check(noGm, who + ": the GM shop closed - no trip purchase the GM shop alone sells");
		}
	}

	/** ADR-0113: below 45 a D goal leaves an empty / No grade armor slot open for a purchase; the weapon, the jewels and D worn - as before. */
	static void armorMeanwhile(AiBrain.Profile f, List<Integer> ng) throws Exception
	{
		System.out.println("A6 ADR-0113: a D goal does not close an armor slot in No grade below Lv 45");
		final long dWorn = 1_000_000_001L;
		boolean open = true;
		for (String slot : List.of("chest", "legs", "head", "gloves", "feet", "shield"))
		{
			open &= AiCraftGrade.armorMeanwhile(20, D, slot, 0) && AiCraftGrade.armorMeanwhile(44, D, slot, 500);
			open &= !AiCraftGrade.armorMeanwhile(45, D, slot, 0) && !AiCraftGrade.armorMeanwhile(33, D, slot, dWorn) && !AiCraftGrade.armorMeanwhile(33, C, slot, 0);
		}
		check(open, "every armor slot, empty or in No grade, below 45, a D goal only; not over D");
		check(List.of("weapon", "neck", "ear", "finger").stream().noneMatch(slot -> AiCraftGrade.armorMeanwhile(33, D, slot, 0)), "not the weapon, not the jewels");
		setShop(true);
		final List<Integer> starter = List.of(1146, 1147, 43, 51, 38); // The starter shirt and pants, Wooden Helmet, Bracer, Low Boots (the bot of the 25.12 log).
		for (int level : new int[] { 22, 31, 33, 44 })
		{
			// The supplies are in the bag (as that bot had them) - else they take the money first; 13 coupons: the Shadow weapon covers the hand.
			final Map<Integer, Integer> bag = new HashMap<>(Map.of(1835, 6000, 1463, 6000, 1464, 6000, 1061, 50, 1539, 50, 5592, 50, 736, 5, 737, 5, 8869, 13, 8870, 13));
			final AiBrain.Snapshot s = new AiBrain.Snapshot(level, f, 143_000, bag, new HashMap<>(), wear(f, level, starter), 0, false, 0, 0, 0, false, 0, 0, 0, 0);
			final Set<String> goals = new LinkedHashSet<>();
			AiCraft.candidates(s, null).forEach(t -> goals.add(t.slot()));
			final Set<String> closed = AiGearDeal.craftSlots(s);
			final AiBrain.TripPlan plan = AiBrain.planTrip(s);
			final List<AiData.Gear> bought = plan.gmGear().stream().map(AiData::getGear).toList();
			System.out.println("     Lv " + level + ", 143 000 adena: goals " + goals + ", closed " + closed + ", buys " + bought.stream().map(g -> g.name() + " " + g.price()).toList());
			// ADR-1011 (owner quiz 01.01.2027: "D is bought, crafted by occasion"): the shop sells the D chest - it is no craft goal any more.
			check(!goals.contains("chest") && closed.stream().allMatch(slot -> slot.equals("weapon") || AiBrain.isJewel(slot)), "Lv " + level + ": ADR-1011 the shop sells the D chest - no craft goal for it, no armor slot is closed");
			// ADR-1011 ("the body first + a piece meanwhile"): while the D body is saved for, nothing beside the body above 1/20 of its price.
			final long bodyPrice = AiData.getAllGear().stream().filter(g -> g.name().equals("Brigandine Tunic")).findFirst().map(AiData.Gear::gmPrice).orElse(0);
			check((bodyPrice > 143_000) && bought.stream().filter(g -> !AiGearDeal.body(g.slot()) && !g.slot().equals("weapon")).allMatch(g -> g.price() <= (bodyPrice / AiGearDeal.BODY_PART)), "Lv " + level + ": ADR-1011 the body first - no helmet or jewel above 1/20 of the Brigandine Tunic (" + bodyPrice + ")");
			check(bought.stream().anyMatch(g -> g.slot().equals("chest") || g.slot().equals("legs")), "Lv " + level + ": the trip buys a body piece over the starter one");
			check(bought.stream().filter(g -> g.slot().equals("chest") || g.slot().equals("legs")).allMatch(g -> g.price() <= (143_000 / 4)), "Lv " + level + ": the body piece within a quarter of the money, as before");
		}
	}

	static void realKb() throws Exception
	{
		AiData.loadKb();
		AiKb.load();
		AiGearDeal.gmLive = id -> -1; // No core multisells here: the KB gmPrice.
		final AiBrain.Profile f = fighter();
		final AiBrain.Profile m = mage();
		check(f.plan(D) != null && m.plan(C) != null, "the KB has the D plan of WARRIOR and the C plan of NUKER");
		final AiBrain.Snapshot f25 = snap(f, 25, kit("WARRIOR", 0, true), 5_000_000);
		final AiBrain.Snapshot m45 = snapIn(m, 45, kit("NUKER", D, true), 20_000_000, D);

		System.out.println("K1 the grade of the goal: D from Lv 20, C from 40, B from 52 as before");
		check(AiCraft.armorTarget(f25, null) == D && AiCraft.weaponTarget(f25, null) == D, "Lv 25 in No grade: armor D, weapon D");
		check(AiCraft.armorTarget(m45, null) == C && AiCraft.weaponTarget(m45, null) == C, "Lv 45 in D: armor C, weapon C (" + AiCraft.armorTarget(m45, null) + " / " + AiCraft.weaponTarget(m45, null) + ", worn " + java.util.Arrays.toString(m45.worn()) + ", kit " + kit("NUKER", D, true) + ")");
		check(AiCraft.armorTarget(snap(f, 9, List.of(), 0), null) == 0 && AiCraft.craftGrade(snap(f, 9, List.of(), 0)) == 0, "Lv 9: no goal (0; ADR-0084: D is planned from Lv 10)");
		final AiBrain.Snapshot m56 = snapIn(m, 56, kit("NUKER", D, false), 0, D);
		check(AiCraft.armorTarget(m56, null) == B && AiCraft.craftGrade(m56) == B, "Lv 56 in D: armor B, craft grade B (the floor of 52+ stays B)");
		check(AiCraft.jewelTarget(snap(m, 45, List.of(), 0), null, -1) == D, "Lv 45, no money: jewels D (the floor of the D / C levels)");
		final AiBrain.Snapshot m78 = snapIn(m, 78, kit("NUKER", 4, false), 0, 4);
		check(AiCraft.jewelTarget(m78, null, -1) == B, "Lv 78, no money: jewels B (as before) (" + AiCraft.jewelTarget(m78, null, -1) + ", S " + AiCraft.jewelSetCost(m78, 5) + ", A " + AiCraft.jewelSetCost(m78, 4) + ")");
		check(AiCraft.gradeWords(B, 4).equals("B, weapon A"), "the facade: AiCraft.gradeWords");

		System.out.println("K2 the GM shop open (the KB gmPrice)");
		setShop(true);
		final Map<AiGearDeal.Way, Integer> fOpen = openShop("fighter 25", f, f25, D);
		final Map<AiGearDeal.Way, Integer> mOpen = openShop("mage 45", m, m45, C);
		System.out.println("     fighter 25 D: " + fOpen + ", mage 45 C: " + mOpen);
		check(fOpen.getOrDefault(AiGearDeal.Way.BUY_GM, 0) > 0, "fighter 25: some D piece is bought in the GM shop");
		check(mOpen.getOrDefault(AiGearDeal.Way.BUY_GM, 0) > 0, "mage 45: some C piece is bought in the GM shop");
		goals("fighter 25 (shop open)", f25, D);
		goals("mage 45 (shop open)", m45, C);
		oneWay("fighter 25 (shop open)", f25, false);
		oneWay("mage 45 (shop open)", m45, false);
		final AiBrain.Snapshot poor = snap(f, 25, kit("WARRIOR", 0, true), 0);
		int poorBuy = 0;
		int poorSold = 0;
		for (int id : planPieces(f, D))
		{
			final AiData.Gear g = AiData.getGear(id);
			final AiGearDeal.Prices pr = g == null ? null : AiGearDeal.prices(g, poor, null);
			if ((pr != null) && (pr.craft() >= 0) && (min(pr.gm(), min(pr.merchant(), pr.market())) > 0))
			{
				poorSold++;
				poorBuy += AiGearDeal.deal(g, poor, null).buys() ? 1 : 0;
			}
		}
		// ADR-1011 (was: every such piece is a craft): a D piece somebody sells is a purchase whatever the money - the bot saves for it.
		check((poorSold > 0) && (poorBuy == poorSold), "ADR-1011 fighter 25 with 0 adena: every D piece with a recipe that somebody sells is still a purchase (" + poorBuy + " of " + poorSold + ")");

		System.out.println("K3 the GM shop closed");
		setShop(false);
		final Map<AiGearDeal.Way, Integer> fClosed = closedShop("fighter 25", f, f25, D);
		final Map<AiGearDeal.Way, Integer> mClosed = closedShop("mage 45", m, m45, C);
		System.out.println("     fighter 25 D: " + fClosed + ", mage 45 C: " + mClosed);
		check(fClosed.getOrDefault(AiGearDeal.Way.BUY_MERCHANT, 0) > 0, "fighter 25: some D piece is bought at a merchant");
		check(fClosed.getOrDefault(AiGearDeal.Way.CRAFT, 0) > 0, "fighter 25: some D piece is crafted");
		int cMerchant = 0;
		int cCraft = 0;
		int cRecipe = 0;
		for (int id : planPieces(m, C))
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g == null) || (g.grade() != C) || (AiBrain.score(g, m, 45) <= 0))
			{
				continue;
			}
			cMerchant += AiGearDeal.merchantPrice(id) >= 0 ? 1 : 0;
			cRecipe += g.recipes().isEmpty() ? 0 : 1;
			cCraft += AiGearDeal.deal(g, m45, null).way() == AiGearDeal.Way.CRAFT ? 1 : 0;
		}
		System.out.println("     mage 45 C pieces: with a recipe " + cRecipe + ", crafted " + cCraft + ", sold by a merchant " + cMerchant);
		check((cMerchant > 0) || (cCraft == cRecipe), "mage 45: no merchant sells a C piece of the plan - every one with a recipe is crafted");
		check(cCraft > 0, "mage 45: some C piece is crafted");
		final Set<String> fSlots = goals("fighter 25 (shop closed)", f25, D);
		final Set<String> mSlots = goals("mage 45 (shop closed)", m45, C);
		check(!fSlots.isEmpty(), "fighter 25 (shop closed): AiCraft.candidates gives D goals");
		check(!mSlots.isEmpty(), "mage 45 (shop closed): AiCraft.candidates gives C goals");
		oneWay("fighter 25 (shop closed)", f25, true);
		oneWay("mage 45 (shop closed)", m45, true);
		// The merchants without a spawn are no way.
		int unspawned = 0;
		boolean unspawnedNone = true;
		for (AiData.Gear g : AiData.getAllGear())
		{
			final Set<Integer> sellers = AiKb.sellersOf(g.id());
			sellers.remove(AiGmShop.NPC_ID);
			boolean listed = false;
			boolean anySpawned = false;
			for (int npc : sellers)
			{
				if (AiKb.shopPrice(npc, g.id()) >= 0)
				{
					listed = true;
					anySpawned |= AiKb.spawnTotal(npc) > 0;
				}
			}
			if (listed && !anySpawned)
			{
				unspawned++;
				unspawnedNone &= AiGearDeal.merchantPrice(g.id()) == AiGearDeal.NO_PRICE;
			}
		}
		System.out.println("     gear listed only by merchants without a spawn: " + unspawned);
		check(unspawnedNone, "a piece listed only by merchants without a spawn has no merchant price (" + unspawned + " pieces)");
		setShop(true);
	}

	// ---------------------------------------------------------------- 2b. ADR-0084: the goal a grade ahead, no D after 45

	static String levels(java.util.function.IntPredicate rule)
	{
		final StringBuilder out = new StringBuilder();
		int from = -1;
		for (int level = 1; level <= 81; level++)
		{
			final boolean on = (level <= 80) && rule.test(level);
			if (on && (from < 0))
			{
				from = level;
			}
			else if (!on && (from >= 0))
			{
				out.append(out.length() == 0 ? "" : ",").append(from).append('-').append(level - 1);
				from = -1;
			}
		}
		return out.toString();
	}

	/** A Sorcerer (the chain 12 - 11 - 10) with the choice of the owner's table (kb\class_gear.json), in these pieces - as tools\outfit_test\DevotionTest. */
	static AiBrain.Profile sorcerer(int level, List<Integer> worn)
	{
		final AiBrain.Profile base = AiBrain.profile(List.of(12, 11, 10));
		final Map<String, Integer> on = new HashMap<>();
		for (int id : worn)
		{
			on.put(AiData.getGear(id).slot(), id);
		}
		final Map<String, String> career = new HashMap<>();
		return base.withOutfit(AiOutfitFit.Choice.of(12, false, base.role(), base.armor(), "Devo12", 0.5, level, AiOutfitFit.Have.of(new ArrayList<>(worn), on), career::get, career::put));
	}

	/** The armor / weapon goals (no jewels) of a snapshot: their grades. */
	static Set<Integer> goalGrades(AiBrain.Snapshot s)
	{
		final Set<Integer> out = new java.util.TreeSet<>();
		for (AiCraft.Target t : AiCraft.candidates(s, null))
		{
			final AiData.Gear g = AiData.getGear(t.item());
			if (!AiBrain.isJewel(g.slot()))
			{
				out.add(g.grade());
			}
		}
		return out;
	}

	/** The lowest-scored piece of a grade the profile wears, a slot each of the body (chest, legs, head, gloves, feet) - no full armor. */
	static List<Integer> lowKit(AiBrain.Profile p, int grade, int level)
	{
		final List<Integer> out = new ArrayList<>();
		for (String slot : List.of("chest", "legs", "head", "gloves", "feet"))
		{
			AiData.Gear low = null;
			for (AiData.Gear g : AiData.getAllGear())
			{
				final long sc = AiBrain.score(g, p, level);
				if (g.slot().equals(slot) && (g.grade() == grade) && !g.full() && (sc > 0) && ((low == null) || (sc < AiBrain.score(low, p, level))))
				{
					low = g;
				}
			}
			if (low != null)
			{
				out.add(low.id());
			}
		}
		return out;
	}

	/** The trip's purchases below C that go to a slot which holds D or better already. */
	static List<String> dOverD(AiBrain.Snapshot s)
	{
		final List<String> out = new ArrayList<>();
		for (int id : AiBrain.planTrip(s).gmGear())
		{
			final AiData.Gear g = AiData.getGear(id);
			final int si = g == null ? -1 : AiBrain.worstSlot(g.slot(), s.worn());
			if ((si >= 0) && (g.grade() < C) && ((s.worn()[si] / 1_000_000_000L) >= D))
			{
				out.add(name(id));
			}
		}
		return out;
	}

	static void ahead() throws Exception
	{
		System.out.println("A1 ADR-0084 on numbers: the planned grade, the level of the plan, the floor, \"grows into it\", no D after 45");
		check(levels(l -> AiCraftGrade.planGrade(l) == 0).equals("1-9"), "no plan below Lv 10 (" + levels(l -> AiCraftGrade.planGrade(l) == 0) + ")");
		check(levels(l -> AiCraftGrade.planGrade(l) == D).equals("10-29"), "D is planned at Lv 10-29 (" + levels(l -> AiCraftGrade.planGrade(l) == D) + ")");
		check(levels(l -> AiCraftGrade.planGrade(l) == C).equals("30-51"), "C is planned at Lv 30-51 (" + levels(l -> AiCraftGrade.planGrade(l) == C) + ")");
		check(levels(l -> AiCraftGrade.planGrade(l) == B).equals("52-60") && levels(l -> AiCraftGrade.planGrade(l) == 4).equals("61-75") && levels(l -> AiCraftGrade.planGrade(l) == 5).equals("76-80"), "B, A and S open at their own level: 52, 61, 76");
		check(levels(l -> AiCraftGrade.planGrade(l) > AiBrain.gradeForLevel(l)).equals("10-19,30-39"), "ahead of the level only at Lv 10-19 and 30-39");
		check(levels(l -> AiCraftGrade.planLevel(l) != l).equals("10-19,30-39") && (AiCraftGrade.planLevel(10) == 20) && (AiCraftGrade.planLevel(19) == 29) && (AiCraftGrade.planLevel(30) == 40) && (AiCraftGrade.planLevel(39) == 49), "the level of the plan: +10 at Lv 10-19 and 30-39, the bot's own elsewhere");
		boolean valued = true;
		for (int level = 1; level <= 80; level++)
		{
			valued &= AiBrain.gradeForLevel(AiCraftGrade.planLevel(level)) == AiCraftGrade.planGrade(level);
		}
		check(valued, "at the level of the plan the planned grade is open (Lv 1-80)");
		check(levels(l -> AiCraftGrade.floorAt(l) == D).equals("1-44") && levels(l -> AiCraftGrade.floorAt(l) == C).equals("45-51") && levels(l -> AiCraftGrade.floorAt(l) == B).equals("52-80"), "the floor: D to Lv 44, C at 45-51, B from 52 (" + levels(l -> AiCraftGrade.floorAt(l) == C) + ")");
		check(levels(AiCraftGrade::nearNext).equals("10-19,30-39,49-51,58-60,73-75"), "\"grows into it\": D / C 10 levels ahead, B / A / S 3 (" + levels(AiCraftGrade::nearNext) + ")");
		check(AiCraft.nearNext(15) && !AiCraft.nearNext(25) && (AiCraft.planGrade(15) == D), "the facade: AiCraft.nearNext / planGrade");
		final long dWorn = (D * 1_000_000_000L) + 500;
		final long cWorn = (C * 1_000_000_000L) + 500;
		check(!AiCraftGrade.dStopped(44, D, dWorn) && AiCraftGrade.dStopped(45, D, dWorn) && AiCraftGrade.dStopped(51, D, dWorn), "no D over D: from Lv 45, not at 44");
		check(!AiCraftGrade.dStopped(45, D, 0) && !AiCraftGrade.dStopped(45, D, 500) && !AiCraftGrade.dStopped(60, D, 1), "an empty or a No grade slot still takes a D piece");
		check(!AiCraftGrade.dStopped(45, C, dWorn) && !AiCraftGrade.dStopped(45, B, dWorn), "a C / B piece is never stopped");
		check(AiCraftGrade.dStopped(45, 0, dWorn) && AiCraftGrade.dStopped(50, D, cWorn) && AiCraft.dStopped(45, D, dWorn), "No grade over D and D over C are stopped too; the facade");
		check(AiCraftGrade.overNoGrade(45, C, 0) && AiCraftGrade.overNoGrade(51, C, 500) && !AiCraftGrade.overNoGrade(44, C, 0) && !AiCraftGrade.overNoGrade(45, C, dWorn) && !AiCraftGrade.overNoGrade(45, D, 0) && !AiCraftGrade.overNoGrade(52, B, 0), "a C goal over a slot below D: from Lv 45 only, not over D, not a D or a B goal");

		System.out.println("A2 ADR-0084 on the real KB: the goals of a fighter (the GM shop closed)");
		setShop(false);
		final AiBrain.Profile f = fighter();
		final AiBrain.Profile m = mage();
		final List<Integer> ng = kit("WARRIOR", 0, true);
		final List<Integer> fullD = kit("WARRIOR", D, true);
		final List<Integer> halfD = new ArrayList<>(ng);
		halfD.removeIf(id -> List.of("chest", "legs").contains(AiData.getGear(id).slot()));
		for (int id : fullD)
		{
			if (List.of("chest", "legs").contains(AiData.getGear(id).slot()))
			{
				halfD.add(id);
			}
		}
		final AiBrain.Snapshot f9 = snap(f, 9, ng, 0);
		check(AiCraft.candidates(f9, null).isEmpty() && (AiCraft.weaponTarget(f9, null) == 0) && (AiCraft.jewelTarget(f9, null, -1) == 0), "Lv 9 in No grade: no goal at all");
		final AiBrain.Snapshot f12 = snap(f, 12, ng, 0);
		final Set<Integer> g12 = goalGrades(f12);
		System.out.println("     Lv 12 goals: " + AiCraft.candidates(f12, null).stream().map(t -> t.slot() + " " + name(t.item())).toList());
		check((AiCraft.armorTarget(f12, null) == D) && (AiCraft.weaponTarget(f12, null) == D) && (AiCraft.craftGrade(f12) == D) && (AiCraft.jewelTarget(f12, null, -1) == D), "Lv 12 in No grade: armor, weapon and jewels D");
		check(g12.equals(Set.of(D)), "Lv 12 in No grade: the goals are D pieces " + g12);
		// ADR-1011 (was: a D weapon and a D chest among the goals): a piece a merchant sells is bought - the goals are what nobody sells.
		check(AiCraft.candidates(f12, null).stream().anyMatch(t -> t.slot().equals("weapon")) && AiCraft.candidates(f12, null).stream().noneMatch(t -> AiGearDeal.deal(AiData.getGear(t.item()), f12, null).buys()), "Lv 12: a D weapon among the goals; ADR-1011 no goal is a piece somebody sells");
		final List<AiData.Gear> sold12 = planPieces(f, D).stream().map(AiData::getGear).filter(g -> (g != null) && AiGearDeal.body(g.slot()) && AiGearDeal.deal(g, f12, null).buys()).toList();
		System.out.println("     Lv 12 body pieces a merchant sells: " + sold12.stream().map(g -> g.name() + " " + AiGearDeal.deal(g, f12, null)).toList());
		check(!sold12.isEmpty() && AiCraft.candidates(f12, null).stream().noneMatch(t -> AiGearDeal.body(t.slot()) && sold12.stream().anyMatch(g -> g.id() == t.item())), "Lv 12: ADR-1011 the D body piece a merchant sells is bought (saved for) - no craft goal");
		check(AiGearDeal.craftSlots(f12).isEmpty(), "Lv 12: the D goals close no slot for a purchase (the bot still buys what it wears today) " + AiGearDeal.craftSlots(f12));
		final AiBrain.Wish w12 = AiBrain.wishlist(f12, null);
		check((w12 != null) && !w12.missing().isEmpty(), "Lv 12: the wish list holds the parts of a D piece (" + (w12 == null ? 0 : w12.missing().size()) + " items)");
		final AiBrain.Snapshot f20 = snap(f, 20, ng, 0);
		check(goalGrades(f20).equals(g12) && !AiGearDeal.craftSlots(f20).isEmpty(), "Lv 20 in No grade: the same D goals, now they close their slots " + AiGearDeal.craftSlots(f20));
		final AiBrain.Snapshot f32ng = snap(f, 32, ng, 0);
		check((AiCraft.armorTarget(f32ng, null) == D) && (AiCraft.weaponTarget(f32ng, null) == D), "Lv 32 in No grade: D first (one grade above the worn)");
		final AiBrain.Snapshot f29d = snapIn(f, 29, fullD, 0, D);
		check((AiCraft.armorTarget(f29d, null) == D) && goalGrades(f29d).stream().noneMatch(g -> g > D), "Lv 29 in D: no C goal yet " + goalGrades(f29d));
		// Owner quiz 19.12 ("the D set is gathered - only the slots of the set"): the gloves and boots beside Brigandine hold no C goal up.
		final AiBrain.Snapshot f32gap = snap(f, 32, fullD, 0);
		final List<String> named = List.of(AiCraftGrade.setSlots(f32gap, D));
		final List<String> beside = new ArrayList<>(List.of("chest", "legs", "head", "gloves", "feet"));
		beside.removeAll(named);
		System.out.println("     the D set of the fighter names " + named + ", beside it " + beside);
		check(named.equals(List.of("chest", "legs", "head")) && beside.equals(List.of("gloves", "feet")), "the D set of the fighter's table names the body and the helmet, not the gloves and the boots " + named);
		check((AiCraftGrade.armorGrade(f32gap) == D) && (AiCraft.armorTarget(f32gap, null) == C) && (AiCraft.weaponTarget(f32gap, null) == C) && (AiCraft.craftGrade(f32gap) == C), "Lv 32 in the D set, the slots beside it empty: the set is gathered - armor C, weapon C (was: the armor stayed D)");
		check(goalGrades(f32gap).equals(Set.of(C)), "Lv 32 in the D set, the slots beside it empty: the goals are C pieces " + goalGrades(f32gap));
		final List<Integer> noHelmet = new ArrayList<>(fullD);
		noHelmet.removeIf(id -> AiData.getGear(id).slot().equals("head"));
		final AiBrain.Snapshot f32open = snap(f, 32, noHelmet, 0);
		check((AiCraftGrade.armorGrade(f32open) == 0) && (AiCraft.armorTarget(f32open, null) == D) && goalGrades(f32open).contains(D), "Lv 32 in the D set without its helmet: a slot of the set is open - the armor stays D, a D piece is a goal");
		final AiBrain.Snapshot f29gap = snap(f, 29, fullD, 0);
		check((AiCraft.armorTarget(f29gap, null) == D) && goalGrades(f29gap).stream().noneMatch(g -> g > D), "Lv 29 in the D set: no C goal before 30 all the same");
		final List<Integer> fullC = kit("WARRIOR", C, true);
		final AiBrain.Snapshot f52gap = snap(f, 52, fullC, 0);
		System.out.println("     the C set of the fighter names " + List.of(AiCraftGrade.setSlots(f52gap, C)));
		check((AiCraftGrade.armorGrade(f52gap) == C) && (AiCraft.armorTarget(f52gap, null) == B), "Lv 52 in the C set (a full armor and a helmet), no gloves and boots: the set is gathered - armor B");
		final List<Integer> chestC = new ArrayList<>(fullD);
		chestC.removeIf(id -> List.of("chest", "legs").contains(AiData.getGear(id).slot()));
		fullC.stream().filter(id -> AiData.getGear(id).slot().equals("chest")).forEach(chestC::add);
		final AiBrain.Snapshot f52half = snap(f, 52, chestC, 0);
		check(AiCraftGrade.armorGrade(f52half) == D, "a C armor over the D helmet: the D set is gathered, the C one is not (" + AiCraftGrade.armorGrade(f52half) + ")");
		final AiBrain.Profile tank = new AiBrain.Profile(List.of("SWORD1H", "BLUNT1H"), "HEAVY", true, false, "TANK");
		final List<Integer> tankD = kit("TANK", D, true);
		final AiBrain.Snapshot t32 = snap(tank, 32, tankD, 0);
		check(List.of(AiCraftGrade.setSlots(t32, D)).contains("shield") && (AiCraftGrade.armorGrade(t32) == 0) && (AiCraft.armorTarget(t32, null) == D), "a tank Lv 32 in the D set without a shield: the shield is a slot of its set - the armor stays D");
		final List<Integer> tankShield = new ArrayList<>(tankD);
		tankShield.add(AiData.gearPlan("TANK", D).shields().get(0));
		final AiBrain.Snapshot t32s = snap(tank, 32, tankShield, 0);
		check((AiCraftGrade.armorGrade(t32s) == D) && (AiCraft.armorTarget(t32s, null) == C), "a tank Lv 32 in the D set with a D shield: armor C");
		check(!List.of(AiCraftGrade.setSlots(f32gap, D)).contains("shield"), "a fighter's row has no shield - the shield is no slot of its set");
		final AiBrain.Snapshot noRole = snap(new AiBrain.Profile(List.of("SWORD2H"), "HEAVY", false, false, ""), 32, fullD, 0);
		check(List.of(AiCraftGrade.setSlots(noRole, D)).equals(List.of("chest", "legs", "head", "gloves", "feet", "shield")), "no row of the table (no role): every armor slot, as before");
		final AiBrain.Snapshot f32d = snapIn(f, 32, fullD, 0, D);
		final Set<Integer> g32 = goalGrades(f32d);
		System.out.println("     Lv 32 in D goals: " + AiCraft.candidates(f32d, null).stream().map(t -> t.slot() + " " + name(t.item())).toList());
		check((AiCraft.armorTarget(f32d, null) == C) && (AiCraft.weaponTarget(f32d, null) == C), "Lv 32 in D: armor C, weapon C");
		check(g32.equals(Set.of(C)), "Lv 32 in D: the goals are C pieces " + g32);
		check(AiGearDeal.craftSlots(f32d).stream().noneMatch(slot -> !AiBrain.isJewel(slot)), "Lv 32 in D: the C goals close no armor / weapon slot " + AiGearDeal.craftSlots(f32d));
		final AiBrain.Snapshot f38h = snap(f, 38, halfD, 0);
		final AiBrain.Snapshot f42h = snap(f, 42, halfD, 0);
		final AiBrain.Snapshot f44h = snap(f, 44, halfD, 0);
		final AiBrain.Snapshot f45h = snap(f, 45, halfD, 0);
		check((AiCraft.armorTarget(f38h, null) == D) && (AiCraft.armorTarget(f42h, null) == D) && (AiCraft.armorTarget(f44h, null) == D), "half a D set at Lv 38, 42 and 44: the D set is finished (not dropped at 40)");
		check(goalGrades(f42h).contains(D), "Lv 42 with half a D set: D pieces among the goals " + goalGrades(f42h));
		check((AiCraft.armorTarget(f45h, null) == C) && (AiCraft.weaponTarget(f45h, null) == C) && (AiCraft.craftGrade(f45h) == C), "half a D set at Lv 45: armor and weapon C");
		check(!goalGrades(f45h).contains(D) && !goalGrades(f45h).isEmpty(), "Lv 45 with half a D set: no D goal, C goals " + goalGrades(f45h));
		final Set<String> closed45 = AiGearDeal.craftSlots(f45h);
		check(closed45.contains("chest") && !closed45.contains("weapon") && !closed45.contains("head"), "Lv 45 with half a D set: the C goal closes the chest (D worn), not the weapon and the helmet (No grade worn - the D piece in between is still bought) " + closed45);
		final AiBrain.Snapshot f45ng = snap(f, 45, ng, 0);
		check(goalGrades(f45ng).equals(Set.of(C)) && AiGearDeal.craftSlots(f45ng).stream().allMatch(AiBrain::isJewel), "Lv 45 in No grade: the goals are C pieces, they close no armor / weapon slot " + AiGearDeal.craftSlots(f45ng));
		final AiBrain.Snapshot f44ng = snap(f, 44, ng, 0);
		check(goalGrades(f44ng).equals(Set.of(D)) && AiGearDeal.craftSlots(f44ng).contains("weapon"), "Lv 44 in No grade: the goals are D pieces, the weapon goal closes its slot, as before " + AiGearDeal.craftSlots(f44ng));
		armorMeanwhile(f, ng);
		final AiBrain.Snapshot f50c = snapIn(f, 50, kit("WARRIOR", C, true), 0, C);
		check((AiCraft.armorTarget(f50c, null) == C) && (AiCraft.weaponTarget(f50c, null) == C) && goalGrades(f50c).stream().noneMatch(g -> g >= B), "Lv 50 in C: no B goal before 52 (B, A and S are not planned ahead) " + goalGrades(f50c));
		final AiBrain.Snapshot f52c = snapIn(f, 52, kit("WARRIOR", C, true), 0, C);
		check(AiCraft.armorTarget(f52c, null) == B, "Lv 52 in C: armor B (as before)");
		final AiBrain.Snapshot f60b = snapIn(f, 60, kit("WARRIOR", B, true), 0, B);
		check((AiCraft.armorTarget(f60b, null) == B) && (AiCraft.weaponTarget(f60b, null) == B), "Lv 60 in B: no A before 61 (as before)");

		System.out.println("A3 ADR-0084 on the real KB: a Sorcerer (ADR-0077: the No grade Devotion set is its D row)");
		final List<Integer> devotion = List.of(1101, 1104, 44); // Tunic and Stockings of Devotion, Leather Helmet (tools\outfit_test\DevotionTest).
		final List<String> body = List.of("chest", "legs", "head");
		final AiBrain.Profile s12 = sorcerer(12, devotion);
		check((AiBrain.score(AiData.getGear(1101), s12, 12) < 1_000_000_000L) && (AiBrain.score(AiData.getGear(1101), sorcerer(20, devotion), 20) >= 1_000_000_000L), "the Tunic of Devotion: a No grade piece at Lv 12, a D piece from 20 (ADR-0077)");
		final AiBrain.Snapshot m12 = snap(s12, 12, devotion, 0);
		final List<AiCraft.Target> m12goals = AiCraft.candidates(m12, null);
		System.out.println("     Sorcerer Lv 12 in Devotion goals: " + m12goals.stream().map(t -> t.slot() + " " + name(t.item())).toList());
		check((AiCraft.armorTarget(m12, null) == D) && m12goals.stream().noneMatch(t -> body.contains(t.slot())), "Sorcerer Lv 12 in Devotion: the plan is D, no goal for the body and the helmet (the other set is not crafted in its place)");
		// ADR-1011 (was: a D weapon is a goal): the weapon target stays D; the D weapons a merchant sells are bought, not crafted.
		check((AiCraft.weaponTarget(m12, null) == D) && m12goals.stream().noneMatch(t -> AiGearDeal.deal(AiData.getGear(t.item()), m12, null).buys()), "Sorcerer Lv 12: the weapon target is D; ADR-1011 no goal is a weapon somebody sells");
		final AiBrain.Snapshot m12bare = snap(sorcerer(12, List.of()), 12, List.of(), 0);
		check(AiCraft.candidates(m12bare, null).stream().noneMatch(t -> body.contains(t.slot())), "Sorcerer Lv 12 without armor: no goal for the body and the helmet either (Devotion is bought, not crafted)");
		final AiBrain.Profile s25 = sorcerer(25, devotion);
		check(AiCraft.candidates(snapIn(s25, 25, devotion, 0, D), null).stream().noneMatch(t -> body.contains(t.slot())), "Sorcerer Lv 25 in Devotion: no goal for the body and the helmet (as before)");
		final AiBrain.Profile s32 = sorcerer(32, devotion);
		final List<Integer> devotionStaff = List.of(1101, 1104, 44, 188); // With a Ghost Staff (D): the weapon goes one grade above the worn one too.
		final AiBrain.Snapshot m32 = snapIn(s32, 32, devotionStaff, 0, D);
		final List<AiCraft.Target> m32goals = AiCraft.candidates(m32, null);
		System.out.println("     Sorcerer Lv 32 in Devotion goals: " + m32goals.stream().map(t -> t.slot() + " " + name(t.item())).toList());
		check((AiCraft.armorTarget(m32, null) == C) && m32goals.stream().anyMatch(t -> t.item() == 439) && m32goals.stream().anyMatch(t -> t.item() == 471), "Sorcerer Lv 32 in Devotion (it counts as D): the Karmian Tunic and Stockings are goals already");
		check(goalGrades(m32).equals(Set.of(C)), "Sorcerer Lv 32 in Devotion: every armor / weapon goal is a C piece " + goalGrades(m32));
		final AiBrain.Snapshot m32gap = snap(s32, 32, devotionStaff, 0);
		System.out.println("     the D row of the Sorcerer names " + List.of(AiCraftGrade.setSlots(m32gap, D)));
		check((AiCraftGrade.armorGrade(m32gap) == D) && (AiCraft.armorTarget(m32gap, null) == C), "Sorcerer Lv 32 in Devotion, no gloves and boots (owner quiz 19.12: only the slots of the set): the Karmian goals already");
		final AiBrain.Snapshot m29 = snapIn(sorcerer(29, devotion), 29, devotion, 0, D);
		check(AiCraft.candidates(m29, null).stream().noneMatch(t -> body.contains(t.slot())), "Sorcerer Lv 29 in Devotion: no Karmian goal yet");
		check((AiCraft.armorTarget(snapIn(m, 32, kit("NUKER", D, true), 0, D), null) == C) && goalGrades(snapIn(m, 32, kit("NUKER", D, true), 0, D)).equals(Set.of(C)), "a mage of the role's table, Lv 32 in D: the goals are C pieces");

		System.out.println("A4 ADR-0084: one piece a place ahead (AiCraftGrade.aheadHeld)");
		final AiData.Gear dWeapon = AiData.getGear(f.plan(D).weapons().get(0));
		final AiData.Gear dWeapon2 = f.plan(D).weapons().stream().map(AiData::getGear).filter(g -> g.id() != dWeapon.id()).findFirst().orElse(dWeapon);
		final AiData.Gear dRing = f.plan(D).jewels().stream().map(AiData::getGear).filter(g -> g.slot().equals("finger")).findFirst().orElse(null);
		final AiData.Gear mWeapon = AiData.getGear(m.plan(D).weapons().get(0));
		check(!AiCraftGrade.aheadHeld(f, Map.of(), Map.of(), dWeapon), "nothing held: not held");
		check(AiCraftGrade.aheadHeld(f, Map.of(dWeapon2.id(), 1), Map.of(), dWeapon) && AiCraftGrade.aheadHeld(f, Map.of(), Map.of(dWeapon2.id(), 1), dWeapon), "a D weapon of the class in the bag or the warehouse: held (" + name(dWeapon2.id()) + " for " + name(dWeapon.id()) + ")");
		check(!AiCraftGrade.aheadHeld(f, Map.of(mWeapon.id(), 1), Map.of(), dWeapon) || (AiBrain.score(mWeapon, f, 99) > 0), "a D weapon the class does not wear is not held for it (" + name(mWeapon.id()) + ")");
		check(!AiCraftGrade.aheadHeld(f, Map.of(f.plan(C).weapons().get(0), 1), Map.of(), dWeapon), "a C weapon is not a D weapon held");
		check((dRing != null) && !AiCraftGrade.aheadHeld(f, Map.of(dRing.id(), 1), Map.of(), dRing) && AiCraftGrade.aheadHeld(f, Map.of(dRing.id(), 1), Map.of(dRing.id(), 1), dRing) && AiCraftGrade.aheadHeld(f, Map.of(dRing.id(), 2), Map.of(), dRing), "a ring has two places: one held - not yet, two - held");
		check(AiCraft.aheadHeld(f, Map.of(dWeapon.id(), 1), Map.of(), dWeapon), "the facade: AiCraft.aheadHeld");

		System.out.println("A5 ADR-0084: the trip buys no D into a slot with D from Lv 45 (the GM shop open)");
		setShop(true);
		final List<Integer> low = lowKit(f, D, 44);
		System.out.println("     the low D kit: " + low.stream().map(GearDealTest::name).toList());
		check(low.size() == 5, "a low D piece for every body slot (" + low.size() + ")");
		int before = 0;
		int after = 0;
		final StringBuilder seen = new StringBuilder();
		for (int adena : new int[] { 100_000, 300_000, 1_000_000, 3_000_000, 10_000_000, 50_000_000 })
		{
			final List<String> at44 = dOverD(snap(f, 44, low, adena));
			final List<String> at45 = dOverD(snap(f, 45, low, adena));
			final List<String> at51 = dOverD(snap(f, 51, low, adena));
			before += at44.size();
			after += at45.size() + at51.size();
			seen.append(' ').append(adena).append(": 44 ").append(at44).append(", 45 ").append(at45).append(", 51 ").append(at51).append(';');
		}
		System.out.println("    " + seen);
		check(before > 0, "Lv 44 in low D: the trip still buys a better D piece (" + before + " over six purses)");
		check(after == 0, "Lv 45 and 51 in low D: no piece below C into a slot with D (" + after + ")");
		final AiBrain.Snapshot bare45 = snap(f, 45, List.of(), 300_000);
		final List<Integer> bareBuys = AiBrain.planTrip(bare45).gmGear();
		System.out.println("     Lv 45 with nothing worn, 300 000: " + bareBuys.stream().map(GearDealTest::name).toList());
		check(dOverD(bare45).isEmpty(), "Lv 45 with nothing worn: nothing counts as D over D");
		setShop(true);
	}

	// ---------------------------------------------------------------- 3. the text of the sources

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

	/** Rule -> "" (kept) or what is wrong. */
	static Map<String, String> textRules(Map<String, String> src)
	{
		final Map<String, String> r = new LinkedHashMap<>();
		final Set<String> minIn = new java.util.TreeSet<>();
		for (Map.Entry<String, String> e : src.entrySet())
		{
			if (e.getValue().contains("MIN_GRADE"))
			{
				minIn.add(e.getKey());
			}
		}
		r.put("no MIN_GRADE in src\\aibots", minIn.isEmpty() ? "" : "in " + minIn);
		final String craft = src.getOrDefault("AiCraft.java", "");
		r.put("AiCraft: CRAFT_FROM = 1 and GRADE_B = 3", craft.contains("static final int CRAFT_FROM = 1;") && craft.contains("static final int GRADE_B = 3;") ? "" : "not so");
		final String grade = src.getOrDefault("AiCraftGrade.java", "");
		final String holds = body(grade, "static boolean holdsB(AiBrain.Snapshot s)");
		r.put("GRADE_B in holdsB (worn B, the B plan)", holds.contains("== AiCraft.GRADE_B)") && holds.contains("p.plan(AiCraft.GRADE_B)") ? "" : "not so");
		// ADR-0088: the clan's gear rule moved from AiClanLife into AiClanStock.gear (the common clan warehouse).
		r.put("GRADE_B in AiClanStock (gifts and loans below B)", src.getOrDefault("AiClanStock.java", "").contains("(g.grade() >= AiCraft.GRADE_B)") ? "" : "not so");
		r.put("GRADE_B in AiBazaarBot (the clan's first offer from B)", body(src.getOrDefault("AiBazaarBot.java", ""), "private boolean clanFirst(").contains("(g.grade() < AiCraft.GRADE_B)") ? "" : "not so");
		r.put("the skip over B by GRADE_B (armorTarget, gradeReason)", body(grade, "static int armorTarget(").contains("(a < AiCraft.GRADE_B) && (levelGrade >= GRADE_A)") && body(grade, "static String gradeReason(").contains("(a < AiCraft.GRADE_B) && (levelGrade >= GRADE_A)") ? "" : "not so");
		// ADR-0084: the gate is the planned grade (D from Lv 10, C from 30), not the grade of the level.
		r.put("the goal starts at CRAFT_FROM (craftGrade, armorTarget, weaponTarget, candidatesAt, jewelTarget)", body(grade, "static int craftGrade(").contains("plan < AiCraft.CRAFT_FROM") && body(grade, "static int armorTarget(").contains("plan < AiCraft.CRAFT_FROM") && body(grade, "static int weaponTarget(").contains("plan < AiCraft.CRAFT_FROM") && body(craft, "private static List<Target> candidatesAt(").contains("armor < CRAFT_FROM") && body(craft, "static int jewelTarget(").contains("top < CRAFT_FROM") ? "" : "not so");
		boolean planned = true;
		for (String sig : List.of("static int craftGrade(", "static int armorTarget(", "static int weaponTarget("))
		{
			planned &= body(grade, sig).contains("planGrade(s.level())") && body(grade, sig).contains("floorAt(s.level())");
		}
		r.put("ADR-0084: the grade of the goal by planGrade and floorAt (craftGrade, armorTarget, weaponTarget)", planned ? "" : "not so");
		r.put("ADR-0084: the set is gathered by the slots of the table's set (armorGrade, craftGrade)", body(grade, "static int armorGrade(").contains("wornGrade(s, setSlots(s, g)) < g") && body(grade, "static int craftGrade(").contains("Math.min(weaponGrade(s), armorGrade(s)) + 1") && body(grade, "static String[] setSlots(").contains("slot.equals(\"shield\") ? !plan.shields().isEmpty() : (!setPieces(plan, set, slot).isEmpty() || (slot.equals(\"legs\") && fullChest(plan, set)))") ? "" : "not so");
		r.put("ADR-0084: a piece planned ahead is valued at planLevel (AiCraft.addSlot, AiGearDeal.craftPieces)", body(craft, "private static void addSlot(").contains("AiBrain.score(gear, p, AiCraftGrade.planLevel(s.level())) <= worn") && body(src.getOrDefault("AiGearDeal.java", ""), "static List<Integer> craftPieces(").contains("AiBrain.score(g, s.profile(), AiCraftGrade.planLevel(s.level())) <= worn") ? "" : "not so");
		r.put("ADR-0084: a goal ahead of the level closes no slot for the purchase (AiGearDeal.craftSlots)", body(src.getOrDefault("AiGearDeal.java", ""), "static Set<String> craftSlots(").contains("(g.grade() <= AiBrain.gradeForLevel(s.level()))") ? "" : "not so");
		r.put("ADR-0084: a C goal over a slot below D closes no slot from Lv 45 (AiGearDeal.craftSlots)", body(src.getOrDefault("AiGearDeal.java", ""), "static Set<String> craftSlots(").contains("!AiBrain.isJewel(t.slot()) && AiCraftGrade.overNoGrade(s.level(), g.grade(), s.worn()[si])") && body(src.getOrDefault("AiGearDeal.java", ""), "static Set<String> craftSlots(").contains("&& !overNoGrade &&") ? "" : "not so");
		r.put("ADR-0113: a D goal closes no armor slot in No grade below Lv 45 (AiGearDeal.craftSlots)", body(src.getOrDefault("AiGearDeal.java", ""), "static Set<String> craftSlots(").contains("AiCraftGrade.armorMeanwhile(s.level(), g.grade(), t.slot(), s.worn()[si])") && body(src.getOrDefault("AiGearDeal.java", ""), "static Set<String> craftSlots(").contains("&& !meanwhile &&") ? "" : "not so");
		r.put("ADR-0084: no D into a slot with D from Lv 45 (AiGearDeal.pickBuys, AiBazaarBot.gearGain)", body(src.getOrDefault("AiGearDeal.java", ""), "static Buys pickBuys(").contains("AiCraftGrade.dStopped(s.level(), g.grade(), planned[slotIndex])") && body(src.getOrDefault("AiBazaarBot.java", ""), "static long gearGain(").contains("AiCraft.dStopped(p.getLevel(), g.grade(), worn[slot])") ? "" : "not so");
		final String bazaarBot = src.getOrDefault("AiBazaarBot.java", "");
		r.put("ADR-0084: the Market's \"grows into it\" by AiCraft.nearNext, one piece a place (AiBazaarBot)", (count(bazaarBot, "AiCraft.nearNext(") == 3) && !bazaarBot.contains("+ 3) > grade") && body(bazaarBot, "static long gearGain(").contains("!AiCraft.aheadHeld(prof, AiSocial.bagCounts(p), AiSocial.warehouseCounts(p), g)") ? "" : "not so");
		r.put("ADR-0084: ahead of the level a slot with a lower-grade piece of the plan is no goal (AiCraft.candidatesAt)", body(craft, "private static List<Target> candidatesAt(").contains("(armor > AiBrain.gradeForLevel(s.level())) && mine.stream().map(AiData::getGear).anyMatch(g -> (g != null) && (g.grade() < armor))") ? "" : "not so");
		final String cheap = body(src.getOrDefault("AiBrain.java", ""), "public static boolean cheapGood(int itemId)");
		r.put("AiBrain.cheapGood: a D / C part / recipe is not cheap (CRAFT_FROM)", cheap.contains("g.grade() >= AiCraft.CRAFT_FROM") ? "" : "not so");
		for (String file : List.of("AiCraftGrade.java", "AiGearDeal.java"))
		{
			final String text = src.getOrDefault(file, "");
			final Matcher imp = Pattern.compile("(?m)^import\\s+(?!java\\.)\\S+").matcher(text);
			r.put(file + " imports no core (JDK only)", text.isEmpty() ? "no file" : imp.find() ? "imports " + imp.group() : "");
			r.put(file + " names no core class", Pattern.compile("\\b(World|ThreadPool|Npc|Player|Spawn|NpcData|ItemData|Creature)\\b").matcher(text.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "")).find() ? "a core class is named" : "");
		}
		for (String file : List.of("AiCraftGrade.java", "AiGearDeal.java", "AiTripGear.java"))
		{
			final String text = src.getOrDefault(file, "");
			r.put(file + ": no GM shop literal, no gmShop() call", Pattern.compile("(?<![0-9])50100(?![0-9])|\\.gmShop\\(\\)").matcher(text).find() ? "found" : "");
		}
		final String gear = src.getOrDefault("AiTripGear.java", "");
		// ADR-0088: the fourth buyFromNpc is clanStep - the piece of the dressing queue, the clan's treasury pays the whole price at the counter.
		r.put("AiTripGear buys only through AiSocial.buyFromNpc (ADR-0076: the crystals of the Luxury Shop - also AiTraders.buy and the Market)", (count(gear, "AiSocial.buyFromNpc(") == 4) && (count(gear, "AiSocial.buyFromNpc(me, order.item(), 1, price, merchant, me.getClan(), price)") == 1) && (count(gear, "AiTraders.buy(") == 1) && (count(gear, "AiSupplyShare.buyOnMarket(") == 1) && !Pattern.compile("addItem\\(|reduceAdena\\(|transferItem\\(|destroyItem|giveItem|giveAdena").matcher(gear).find() ? "" : "another way to move items / adena");
		final String brain = src.getOrDefault("AiBrain.java", "");
		r.put("AiBrain.planTrip takes the gear of AiGearDeal.pickBuys", body(brain, "public static TripPlan planTrip(Snapshot s, int saveShare, AiSupply.Rates rates, boolean weaponUnsold)").contains("AiGearDeal.pickBuys(gearOf, counts, planned, gearFund, weaponFund, (long) budget + saveAdena + bank, why)") ? "" : "not so"); // A2 (14.12 evening): + the weapon fund
		r.put("AiCraft.candidatesAt filters every list through AiGearDeal.craftPieces", count(body(craft, "private static List<Target> candidatesAt("), "AiGearDeal.craftPieces(") == 4 ? "" : "not 4 calls");
		final String trip = src.getOrDefault("AiTrip.java", "");
		r.put("AiTrip: GM_SHOP and GEAR_SHOP by AiTripGear; the plan unpaused twice", trip.contains("_gear.step(me, _tripStep == TripStep.GM_SHOP, _trip.townGear())") && trip.contains("case GEAR_SHOP -> _gear.left(_trip.townGear());") && (count(trip, "_gear.unpaused(AiBrain.planTrip(") == 2) ? "" : "not so");
		boolean facade = true;
		for (String sig : List.of("static int craftGrade(AiBrain.Snapshot s)", "static int armorTarget(AiBrain.Snapshot s, String bot)", "static int weaponTarget(AiBrain.Snapshot s, String bot)", "static boolean holdsB(AiBrain.Snapshot s)", "static boolean throughB(String bot)", "static int setGrade(AiBrain.Snapshot s)", "static int chosenSet(AiData.GearPlan plan, AiBrain.Snapshot s, int grade)", "static AiData.Gear sealedOf(int id)"))
		{
			facade &= body(craft, sig).contains("return AiCraftGrade.");
		}
		r.put("AiCraft keeps the thin delegates of the phase", facade ? "" : "a delegate is missing");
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
		System.out.println("S spoiled copies");
		spoil(src, "AiClanStock.java", "(g.grade() >= AiCraft.GRADE_B)", "(g.grade() >= AiCraft.MIN_GRADE)", "no MIN_GRADE");
		spoil(src, "AiCraftGrade.java", "== AiCraft.GRADE_B)", "== AiCraft.CRAFT_FROM)", "GRADE_B in holdsB");
		spoil(src, "AiBazaarBot.java", "(g.grade() < AiCraft.GRADE_B)", "(g.grade() < AiCraft.CRAFT_FROM)", "GRADE_B in AiBazaarBot");
		spoil(src, "AiGearDeal.java", "import java.util.ArrayList;", "import java.util.ArrayList;\nimport org.l2jmobius.gameserver.entity.World;", "AiGearDeal.java imports no core");
		spoil(src, "AiCraftGrade.java", "final AiBrain.Profile p = s.profile();", "final AiBrain.Profile p = s.profile(); // World.getPlayer\n\t\tfinal Object w = Player.class;", "AiCraftGrade.java names no core class");
		spoil(src, "AiTripGear.java", "if (AiSocial.buyFromNpc(me, itemId, 1, price, target))", "if (me.addItem(null, itemId, 1, target, false) != null)", "AiTripGear buys only through AiSocial.buyFromNpc");
		spoil(src, "AiGearDeal.java", "(npcId == AiGmShop.NPC_ID)", "(npcId == 50100)", "AiGearDeal.java: no GM shop literal");
		spoil(src, "AiBrain.java", "g.grade() >= AiCraft.CRAFT_FROM", "g.grade() >= AiCraft.GRADE_B", "AiBrain.cheapGood");
		spoil(src, "AiCraft.java", "addSlot(out, s, p, slot, worn, AiGearDeal.craftPieces(s, bot, worn, plan.shields()));", "addSlot(out, s, p, slot, worn, plan.shields());", "AiCraft.candidatesAt filters");
		// ADR-0084.
		spoil(src, "AiCraftGrade.java", "return Math.max(floorAt(s.level()), Math.min(plan, a + 1));", "return Math.max(floorFor(levelGrade), Math.min(plan, a + 1));", "ADR-0084: the grade of the goal by planGrade and floorAt");
		spoil(src, "AiCraftGrade.java", "final int plan = planGrade(s.level()); // ADR-0084: D / C a few levels before the grade opens; never D from D_STOP_LEVEL.", "final int plan = AiBrain.gradeForLevel(s.level());", "ADR-0084: the grade of the goal by planGrade and floorAt");
		spoil(src, "AiCraft.java", "AiBrain.score(gear, p, AiCraftGrade.planLevel(s.level())) <= worn", "AiBrain.score(gear, p, s.level()) <= worn", "ADR-0084: a piece planned ahead is valued at planLevel");
		spoil(src, "AiGearDeal.java", "AiBrain.score(g, s.profile(), AiCraftGrade.planLevel(s.level())) <= worn", "AiBrain.score(g, s.profile(), s.level()) <= worn", "ADR-0084: a piece planned ahead is valued at planLevel");
		spoil(src, "AiGearDeal.java", " && (g.grade() <= AiBrain.gradeForLevel(s.level())) && !t.hard()", " && !t.hard()", "ADR-0084: a goal ahead of the level closes no slot");
		spoil(src, "AiGearDeal.java", "&& !overNoGrade &&", "&&", "ADR-0084: a C goal over a slot below D");
		spoil(src, "AiGearDeal.java", "&& !meanwhile &&", "&&", "ADR-0113: a D goal closes no armor slot");
		spoil(src, "AiGearDeal.java", "if (AiCraftGrade.dStopped(s.level(), g.grade(), planned[slotIndex]))", "if (false)", "ADR-0084: no D into a slot with D from Lv 45");
		spoil(src, "AiBazaarBot.java", "AiCraft.dStopped(p.getLevel(), g.grade(), worn[slot])", "AiCraft.dStopped(0, g.grade(), worn[slot])", "ADR-0084: no D into a slot with D from Lv 45");
		spoil(src, "AiBazaarBot.java", "final boolean nearNext = (me != null) && AiCraft.nearNext(me.getLevel());", "final boolean nearNext = (me != null) && (AiBrain.gradeForLevel(me.getLevel() + 3) > grade);", "ADR-0084: the Market's \"grows into it\"");
		spoil(src, "AiBazaarBot.java", " && !AiCraft.aheadHeld(prof, AiSocial.bagCounts(p), AiSocial.warehouseCounts(p), g))\n\t\t{\n\t\t\tgain = 1;", ")\n\t\t{\n\t\t\tgain = 1;", "ADR-0084: the Market's \"grows into it\"");
		spoil(src, "AiCraft.java", "(armor > AiBrain.gradeForLevel(s.level())) && mine.stream()", "(armor > 9) && mine.stream()", "ADR-0084: ahead of the level a slot with a lower-grade piece");
		spoil(src, "AiCraftGrade.java", "wornGrade(s, setSlots(s, g)) < g", "wornGrade(s, ARMOR) < g", "ADR-0084: the set is gathered by the slots of the table's set");
		spoil(src, "AiCraftGrade.java", "Math.min(weaponGrade(s), armorGrade(s)) + 1", "setGrade(s) + 1", "ADR-0084: the set is gathered by the slots of the table's set");
		spoil(src, "AiCraftGrade.java", "(slot.equals(\"legs\") && fullChest(plan, set))", "false", "ADR-0084: the set is gathered by the slots of the table's set");
	}

	public static void main(String[] args) throws Exception
	{
		int code = 1;
		try
		{
			final Path root = Path.of(args.length > 0 ? args[0] : "..\\..\\..\\..");
			numbers();
			realKb();
			ahead();
			text(root);
			System.out.println(bad == 0 ? "GEAR DEAL TEST ALL OK (" + ok + ")" : "GEAR DEAL TEST FAILED (" + bad + " of " + (ok + bad) + ")");
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("GEAR DEAL TEST FAILED: " + t);
		}
		System.exit(code);
	}
}
