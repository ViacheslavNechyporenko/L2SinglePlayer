package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * S (owner quiz 14.12) harness: the shots' kit while the GM shop is closed (AiShotKit) and the goal's crystals at the Luxury Shop
 * (AiCraftChain.leafPrice, AiTrip CRAFT_BUY). No game, no database, no datapack: the KB is a copy of kb\*.json in data\aibots\kb of the
 * run folder (run.ps1 puts it there); life.ini and traders.json are written in the run folder.
 * <ul>
 * <li>the 15 recipes of the shots D - S (Soulshot, Spiritshot, Blessed Spiritshot), found by name in kb\crafting.json: the crafts and the
 * shots over, the bag's and the junk's crystals taken off, the ore never from the junk, the fee, the price of one shot by craft (given
 * prices and the real counter / merchants), the crafts of a tick, the kit going on / ending;</li>
 * <li>the GM shop open - no kit (applies, planned, plan, tripRates, marketPrice, counterSells) and leafPrice as before; closed - the kit,
 * leafPrice of a crystal at the Luxury price and -1 for an item the counter does not sell;</li>
 * <li>AiBrain.planTrip / tripNeed of a fighter 45 with a C weapon: the shots by craft and the trip to Giran, a poor bot - no trip for them;</li>
 * <li>by the text of the sources: the inserts in AiTrip / AiBrain / AiCraftChain, AiShotKit imports and calls no core; then spoiled copies
 * of the sources that the rules must catch.</li>
 * </ul>
 * Run: {@code powershell -NoProfile -ExecutionPolicy Bypass -File tools\shot_kit_test\run.ps1}. The last line: "SHOT KIT TEST ALL OK (N)"
 * or "SHOT KIT TEST FAILED: N of M".
 */
public class ShotKitTest
{
	static int ok;
	static int bad;

	static final int SOUL_ORE = 1785;
	static final int SPIRIT_ORE = 3031;
	static final int CRYSTAL_D = 1458;
	static final int SOULSHOT_D = 1463;
	static final int SOULSHOT_C = 1464;
	static final int GHP = 1539;
	/** Shot names of kb\crafting.json: Soulshot / Spiritshot / Blessed Spiritshot of the grades D - S (not the packages, not No grade). */
	static final Pattern SHOT_NAME = Pattern.compile("(?i)^(soulshot|spiritshot|blessed spiritshot): ([dcbas])[ -]grade$");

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
			System.out.println("FAIL " + what);
		}
	}

	public static void main(String[] args)
	{
		try
		{
			final Path root = Path.of(args.length > 0 ? args[0] : "..\\..\\..\\..");
			AiData.loadKb();
			AiKb.load();
			check(AiKb.isReady(), "the KB copy is loaded (items.json)");
			shop(false);
			AiTraders.load(25);
			check(AiKb.sellersOf(SOULSHOT_D).contains(31756) && !AiShotKit.townMerchant(31756), "kb\\shops.json: the test server's helper 31756 (Mr. Cat) sells Soulshot D but stands in no town - no seller");
			check(!AiShotKit.townMerchant(AiBrain.GM_SHOP_NPC), "the GM shop is no town merchant (the counter prices it)");
			check(AiKb.sellersOf(SOUL_ORE).stream().filter(AiShotKit::townMerchant).count() >= 10, "Soul Ore: 10+ town merchants (" + AiKb.sellersOf(SOUL_ORE).stream().filter(AiShotKit::townMerchant).count() + ")");
			final List<AiData.Recipe> recipes = recipes();
			recipeChecks(recipes);
			openChecks(recipes);
			closedChecks(recipes);
			tripChecks();
			final Map<String, String> src = sources(root);
			textChecks(src);
			spoilChecks(src);
		}
		catch (Throwable t)
		{
			bad++;
			System.out.println("FAIL exception: " + t);
			t.printStackTrace(System.out);
		}
		System.out.println(bad == 0 ? "SHOT KIT TEST ALL OK (" + ok + ")" : "SHOT KIT TEST FAILED: " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	/** life.ini GmShop of the run folder; the "applied" state set first - no sync, no thread pool. */
	static void shop(boolean open)
	{
		AiGmShop.applied(open);
		AiLife.setValue("GmShop", open ? "true" : "false");
		if (AiGmShop.open() != open)
		{
			throw new IllegalStateException("GmShop could not be set to " + open);
		}
	}

	// ---------------------------------------------------------------- the recipes from kb\crafting.json

	static List<AiData.Recipe> recipes() throws Exception
	{
		final Object root = AiData.parseJson(Files.readString(Path.of("data", "aibots", "kb", "crafting.json"), StandardCharsets.UTF_8));
		final Object all = AiData.get(root, "recipes");
		final List<AiData.Recipe> out = new ArrayList<>();
		if (all instanceof Map<?, ?> m)
		{
			for (Map.Entry<?, ?> e : m.entrySet())
			{
				final String name = AiData.getString(e.getValue(), "name", "");
				if (SHOT_NAME.matcher(name).matches())
				{
					out.add(AiData.getRecipe(Integer.parseInt(String.valueOf(e.getKey()))));
				}
			}
		}
		out.removeIf(r -> r == null);
		out.sort((a, b) -> a.id() - b.id());
		check(out.size() == 15, "kb\\crafting.json: 15 recipes of the shots D - S by name (got " + out.size() + ": " + out.stream().map(r -> r.id() + " " + r.name()).toList() + ")");
		return out;
	}

	static int ore(AiData.Recipe r)
	{
		for (int[] ing : r.ingredients())
		{
			if ((ing[0] == SOUL_ORE) || (ing[0] == SPIRIT_ORE))
			{
				return ing[0];
			}
		}
		return -1;
	}

	static int amount(AiData.Recipe r, int item)
	{
		for (int[] ing : r.ingredients())
		{
			if (ing[0] == item)
			{
				return ing[1];
			}
		}
		return 0;
	}

	/** The cheapest town merchant of the KB (not the GM shop, a spawn within 6000 of a town's gatekeeper) - written again here from AiKb. */
	static int merchantPrice(int item)
	{
		int best = -1;
		for (int npc : AiKb.sellersOf(item))
		{
			boolean inTown = false;
			for (int[] s : AiKb.spawnsOf(npc))
			{
				for (AiData.Town t : AiData.getTowns())
				{
					inTown |= Math.hypot(t.x() - s[0], t.y() - s[1]) < 6000;
				}
			}
			final int p = (npc == AiBrain.GM_SHOP_NPC) || !inTown ? -1 : AiKb.shopPrice(npc, item);
			if ((p > 0) && ((best < 0) || (p < best)))
			{
				best = p;
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- the kit (pure)

	static void recipeChecks(List<AiData.Recipe> recipes)
	{
		System.out.println("--- the 15 recipes (closed GM shop, adena rate 25): id, name, crafts for 1350, over, price of a shot by craft");
		for (AiData.Recipe r : recipes)
		{
			final String n = r.name() + " (" + r.id() + ")";
			final int ore = ore(r);
			final int crystal = AiShotKit.crystalOf(r);
			final int oc = amount(r, ore);
			final int cc = amount(r, crystal);
			check((r.ingredients().length == 2) && (ore > 0) && (crystal >= 1458) && (crystal <= 1462) && (oc > 0) && (cc > 0), n + ": ore + a crystal D - S (" + oc + " x " + ore + ", " + cc + " x " + crystal + ")");
			check((r.grade() >= 1) && (r.grade() <= 5) && (crystal - 1457 == r.grade()), n + ": grade " + r.grade() + " = the crystal's grade");
			check((AiBrain.shotGrade(r.product()) < 0) || (AiBrain.shotRecipe(r.product()) != null && AiBrain.shotRecipe(r.product()).id() == r.id()), n + ": AiBrain.shotRecipe of the product is this recipe (the Supply Crafter's page)");
			final int count = r.count();
			for (int want : new int[]
			{
				0,
				1,
				count,
				count + 1,
				1350,
				(3 * count) - 1
			})
			{
				final int crafts = AiShotKit.crafts(want, count);
				final int expected = want <= 0 ? 0 : (want + count - 1) / count;
				final long over = ((long) crafts * count) - want;
				check((crafts == expected) && ((want <= 0) || ((over >= 0) && (over < count))), n + ": " + want + " shot(s) -> " + crafts + " craft(s), " + over + " over");
			}
			final AiShotKit.Kit empty = AiShotKit.kit(r, 1350, Map.of(), 0);
			final int crafts = AiShotKit.crafts(1350, count);
			check((empty.crafts() == crafts) && (empty.buy().getOrDefault(ore, 0) == (crafts * oc)) && (empty.buy().getOrDefault(crystal, 0) == (crafts * cc)) && empty.fromBag().isEmpty() && (empty.fromJunk() == 0), n + ": empty bag - buys " + (crafts * oc) + " ore and " + (crafts * cc) + " crystals");
			check(empty.fee() == (crafts * AiSocial.botCraftFee(r.fee())) && (AiSocial.botCraftFee(r.fee()) == r.fee()), n + ": the fee " + empty.fee() + " = crafts x the bots' share (100 %) of " + r.fee());
			final AiShotKit.Kit some = AiShotKit.kit(r, 1350, Map.of(ore, 10, crystal, 1), 3);
			final int crystalRest = (crafts * cc) - 1;
			final int junkUsed = Math.min(crystalRest, 3);
			check((some.buy().getOrDefault(ore, 0) == Math.max(0, (crafts * oc) - 10)) && (some.buy().getOrDefault(crystal, 0) == Math.max(0, crystalRest - 3)) && (some.fromJunk() == junkUsed) && (some.fromBag().getOrDefault(crystal, 0) == 1) && (some.fromBag().getOrDefault(ore, 0) == Math.min(10, crafts * oc)), n + ": the bag (10 ore, 1 crystal) and 3 junk crystals are taken off: buys " + some.buy());
			final AiShotKit.Kit rich = AiShotKit.kit(r, 1350, Map.of(crystal, 1), 1_000);
			check(!rich.buy().containsKey(crystal) && (rich.fromJunk() == ((crafts * cc) - 1)) && (rich.buy().getOrDefault(ore, 0) == (crafts * oc)), n + ": junk crystals enough - no crystal bought, the junk gives " + rich.fromJunk() + ", the ore is never from the junk");
			final AiShotKit.Kit full = AiShotKit.kit(r, count, Map.of(ore, 999_999, crystal, 999_999), 0);
			check(full.buy().isEmpty() && (full.crafts() == 1) && (full.cost(id -> 7) == full.fee()), n + ": everything in the bag - nothing bought, the kit costs only the fee");
			final IntUnaryOperator fixed = id -> id == crystal ? 1_000 : 100;
			final int unit = AiShotKit.unitCost(r, fixed);
			check(unit == (int) (((oc * 100L) + (cc * 1_000L) + r.fee() + count - 1) / count), n + ": a shot by craft at ore 100 / crystal 1 000 costs " + unit);
			check(AiShotKit.unitCost(r, id -> id == crystal ? -1 : 5) == -1, n + ": a crystal nobody sells - no price (-1)");
			check(empty.cost(id -> id == ore ? 0 : 1) == ((crafts * cc) + empty.fee()), n + ": the ore at 0 adena costs 0 (zero is a price)");
			// The real prices: the counter (the Luxury Shop at x25) for the crystal, the cheapest merchant for the ore.
			final int orePrice = merchantPrice(ore);
			check((orePrice > 0) && (AiShotKit.buyPrice(ore) == orePrice), n + ": the ore at its cheapest merchant " + orePrice + " (buyPrice " + AiShotKit.buyPrice(ore) + ")");
			check((AiTraders.price(crystal) > 0) && (AiShotKit.buyPrice(crystal) == AiTraders.price(crystal)), n + ": the crystal at the Luxury Shop " + AiTraders.price(crystal));
			final int real = AiShotKit.unitCost(r);
			final long realCraft = ((long) oc * orePrice) + ((long) cc * AiTraders.price(crystal)) + r.fee();
			check(real == (int) ((realCraft + count - 1) / count), n + ": a shot by craft now ~" + real + " adena");
			System.out.println("     " + r.id() + " " + r.name() + ": 1350 -> " + crafts + " crafts (" + ((crafts * count) - 1350) + " over), ore " + oc + " x " + orePrice + ", crystal " + cc + " x " + AiTraders.price(crystal) + ", fee " + r.fee() + " -> " + real + " a shot, the kit of 1350 " + empty.cost(AiShotKit::buyPrice) + " adena");
			// The ticks of CRYSTALLIZE.
			final AiShotKit.Kit big = AiShotKit.kit(r, 25 * count, Map.of(), 0);
			check(AiShotKit.craftsNow(null, r) == 3, n + ": no kit - 3 crafts a visit (as before S)");
			check(AiShotKit.craftsNow(big, r) == 10, n + ": a kit of 25 crafts - 10 a tick");
			check(AiShotKit.craftsNow(AiShotKit.kit(r, 4 * count, Map.of(), 0), r) == 4, n + ": a kit of 4 crafts - 4");
			final AiData.Recipe other = recipes.get(recipes.get(0).id() == r.id() ? 1 : 0);
			check(AiShotKit.craftsNow(big, other) == 3, n + ": the kit of another recipe - 3 (the weapon changed)");
			final AiShotKit.Kit after = AiShotKit.next(big, 10, true);
			check((after != null) && (after.crafts() == 15), n + ": 10 of 25 made, more can be made - 15 left");
			check(AiShotKit.next(big, 25, true) == null, n + ": all made - the kit is done");
			check(AiShotKit.next(big, 3, false) == null, n + ": the ingredients ran out - the kit ends (paused by AiShotKit.crafted)");
		}
	}

	// ---------------------------------------------------------------- the GM shop open: nothing changes

	static void openChecks(List<AiData.Recipe> recipes) throws Exception
	{
		shop(true);
		System.out.println("--- the GM shop open");
		for (AiData.Recipe r : recipes)
		{
			check(!AiShotKit.gate(true, r.grade(), false), r.name() + ": open - the gate is shut");
			check(!AiShotKit.applies(r, new HashMap<>(Map.of(r.product(), 1_000)), true, id -> false), r.name() + ": open - no kit in the SHOP step");
			check(AiShotKit.marketPrice(r.product()) == AiSupply.price(r.product()), r.name() + ": open - a Market lot up to the reference price, as before");
		}
		final AiData.Supply crystal = AiData.getSupply(CRYSTAL_D);
		check(!AiShotKit.counterSells(crystal) && (AiShotKit.goalPrice(crystal) == AiBrain.botPrice(CRYSTAL_D, crystal.price())) && AiShotKit.sellsAt(crystal, AiBrain.GM_SHOP_NPC) && !AiShotKit.sellsAt(crystal, AiTraders.LUXURY_NPC), "open - the goal's Crystal D at the GM shop, the reference price " + crystal.price() + " (CRAFT_BUY as before)");
		check(leafPrice(CRYSTAL_D) == AiBrain.botPrice(CRYSTAL_D, crystal.price()), "open - leafPrice(Crystal D) = " + crystal.price() + " (got " + leafPrice(CRYSTAL_D) + ")");
		// The review of 29.12 (second look): the owner's stock (page "GM shop") is the price and the permission of a goal's leaf too.
		check((AiShotKit.priceAt(crystal, AiBrain.GM_SHOP_NPC) == crystal.price()) && (AiShotKit.priceAt(crystal, AiTraders.LUXURY_NPC) == -1) && (AiShotKit.priceAt(null, AiBrain.GM_SHOP_NPC) == -1), "open, no stock saved - the leaf at the GM shop for the reference price; an NPC that does not sell it - no price");
		final int dear = crystal.price() + 350;
		AiGmStock.set(new AiGmStock.Stock(Map.of(), Map.of(CRYSTAL_D, new AiGmStock.Line(CRYSTAL_D, true, true, AiGmStock.ADENA, dear, "material", "all", "D", "Crystal D"))));
		check((AiShotKit.priceAt(crystal, AiBrain.GM_SHOP_NPC) == dear) && (AiShotKit.goalPrice(crystal) == dear) && AiShotKit.sellsAt(crystal, AiBrain.GM_SHOP_NPC), "review 29.12 (2): the owner set " + dear + " - a bot plans and pays " + dear + ", not the reference " + crystal.price());
		AiGmStock.set(new AiGmStock.Stock(Map.of(), Map.of(CRYSTAL_D, new AiGmStock.Line(CRYSTAL_D, true, true, AiGmStock.ADENA, 0, "material", "all", "D", "Crystal D"))));
		check((AiShotKit.priceAt(crystal, AiBrain.GM_SHOP_NPC) == 0) && (AiTraders.counterPrice(CRYSTAL_D) == 0), "review 29.12 (2): a price of 0 is an offer (given free)");
		AiGmStock.set(new AiGmStock.Stock(Map.of(), Map.of(CRYSTAL_D, new AiGmStock.Line(CRYSTAL_D, true, false, AiGmStock.ADENA, dear, "material", "all", "D", "Crystal D"))));
		check(!AiShotKit.sellsAt(crystal, AiBrain.GM_SHOP_NPC) && (AiShotKit.priceAt(crystal, AiBrain.GM_SHOP_NPC) == -1) && (AiTraders.counterPrice(CRYSTAL_D) == -1), "review 29.12 (2): \"players only\" switched on between the plan and the payment - no price, the purchase is refused; -1 is no offer");
		AiGmStock.set(null);
		final AiBrain.Snapshot s = fighter(2_000_000);
		final AiSupply.Rates none = AiSupply.Rates.NONE;
		final Map<Integer, Integer> buy = new HashMap<>(Map.of(SOULSHOT_C, 1_350));
		final StringBuilder why = new StringBuilder();
		check(AiShotKit.planned(s, none, buy) == null, "open - planned: no kit");
		check((AiShotKit.plan(s, none, buy, 123_456, why) == 123_456) && (buy.get(SOULSHOT_C) == 1_350) && (why.length() == 0), "open - plan leaves the budget, the line and the reason as they were");
		check(AiShotKit.tripRates(s, none) == none, "open - tripRates gives the same rates");
		final AiBrain.TripPlan t = AiBrain.planTrip(s, 0, none);
		check(t.supplies().getOrDefault(SOULSHOT_C, 0) > 0 && !t.giran() && !t.reason().contains("by craft"), "open - planTrip of a fighter 45 (C): Soulshot C x" + t.supplies().getOrDefault(SOULSHOT_C, 0) + " from the GM shop, no Giran (" + t.reason() + ")");
	}

	// ---------------------------------------------------------------- the GM shop closed

	static void closedChecks(List<AiData.Recipe> recipes) throws Exception
	{
		shop(false);
		System.out.println("--- the GM shop closed");
		for (AiData.Recipe r : recipes)
		{
			check(AiShotKit.gate(false, r.grade(), false), r.name() + ": closed, nobody sells it - the gate is open");
			check(AiShotKit.applies(r, new HashMap<>(Map.of(r.product(), 1_000)), true, id -> false), r.name() + ": closed - the SHOP step makes a kit");
			check(!AiShotKit.applies(r, new HashMap<>(Map.of(r.product(), 1_000)), false, id -> false), r.name() + ": a trip not to Giran - no kit (the line goes the old way)");
			check(!AiShotKit.applies(r, new HashMap<>(Map.of(r.product(), 1_000)), true, id -> id == r.product()), r.name() + ": sold here - no kit");
			check(!AiShotKit.applies(r, new HashMap<>(), true, id -> false), r.name() + ": not on the list - no kit");
			// A bot fires soulshots or blessed spiritshots (AiBrain.shotFor) - only their lines become kits; the plain spiritshots stay at the reference price.
			final boolean botShot = AiBrain.shotGrade(r.product()) >= 1;
			check(AiShotKit.marketPrice(r.product()) == (botShot ? Math.max(AiSupply.price(r.product()), AiShotKit.unitCost(r)) : AiSupply.price(r.product())), r.name() + ": a Market lot up to " + (botShot ? "the craft cost " : "the reference price (no bot's line) ") + AiShotKit.marketPrice(r.product()));
		}
		check(!AiShotKit.gate(false, 0, false), "closed - a No grade recipe: no kit");
		check(!AiShotKit.gate(false, 1, true), "closed - sold somewhere: no kit");
		final AiData.Supply crystal = AiData.getSupply(CRYSTAL_D);
		check(AiShotKit.counterSells(crystal) && (AiShotKit.goalPrice(crystal) == AiTraders.price(CRYSTAL_D)) && AiShotKit.sellsAt(crystal, AiTraders.LUXURY_NPC) && !AiShotKit.sellsAt(crystal, AiBrain.GM_SHOP_NPC), "closed - the goal's Crystal D at the Luxury Shop for " + AiTraders.price(CRYSTAL_D));
		check(leafPrice(CRYSTAL_D) == AiTraders.price(CRYSTAL_D) && (leafPrice(CRYSTAL_D) > 0), "closed - leafPrice(Crystal D) = the Luxury price " + AiTraders.price(CRYSTAL_D) + " (got " + leafPrice(CRYSTAL_D) + ")");
		for (int c = 1459; c <= 1462; c++)
		{
			check(leafPrice(c) == AiTraders.price(c), "closed - leafPrice(" + c + ") = the Luxury price " + AiTraders.price(c));
		}
		check(leafPrice(SOULSHOT_D) == -1, "closed - leafPrice(Soulshot D) = -1 (only the GM shop sold it, not in the Luxury list)");
		final AiData.Supply ore = AiData.getSupply(SOUL_ORE);
		check(leafPrice(SOUL_ORE) == AiBrain.botPrice(SOUL_ORE, ore.price()), "closed - leafPrice(Soul Ore) at the merchants' reference price, as before");
		check(!AiShotKit.counterSells(ore) && AiShotKit.sellsAt(ore, ore.sellers().get(0)), "closed - Soul Ore of a goal from its merchants, not the counter");
		check(!AiShotKit.counterSells(AiData.getSupply(SOULSHOT_D)), "closed - Soulshot D is no counter good of a goal (the Luxury Shop does not sell it)");
	}

	static int leafPrice(int item) throws Exception
	{
		final Method m = AiCraftChain.class.getDeclaredMethod("leafPrice", int.class);
		m.setAccessible(true);
		return (int) m.invoke(null, item);
	}

	// ---------------------------------------------------------------- planTrip / tripNeed of a fighter 45 with a C weapon

	static long[] worn()
	{
		final long[] w = new long[12];
		java.util.Arrays.fill(w, 9_000_000_000L);
		return w;
	}

	/** A Duelist of 45, a C weapon, no soulshots, Greater Healing Potions and CP potions enough, no warehouse. */
	static AiBrain.Snapshot fighter(int adena)
	{
		final AiBrain.Profile p = AiBrain.profile(List.of(88, 2, 1, 0));
		final Map<Integer, Integer> bag = new HashMap<>(Map.of(SOULSHOT_C, 0, GHP, 1_000, AiBrain.CP_POTION, 1_000, 736, 4, AiRevive.RES_SCROLL, 5));
		return new AiBrain.Snapshot(45, p, adena, bag, Map.of(), worn(), 2, false, 0, 0, 0, false, 0, 0, 0, 0);
	}

	static void tripChecks()
	{
		shop(false);
		System.out.println("--- a fighter 45 with a C weapon, the GM shop closed");
		final AiSupply.Rates none = AiSupply.Rates.NONE;
		final AiData.Recipe r = AiBrain.shotRecipe(SOULSHOT_C);
		check(r != null, "Soulshot C has a recipe of the Supply Crafter");
		final AiBrain.Snapshot rich = fighter(2_000_000);
		shop(true);
		final int openCount = AiBrain.planTrip(rich, 0, none).supplies().getOrDefault(SOULSHOT_C, 0);
		final String openNeed = AiBrain.tripNeed(rich, none);
		shop(false);
		final AiBrain.TripPlan t = AiBrain.planTrip(rich, 0, none);
		final int k = t.supplies().getOrDefault(SOULSHOT_C, 0);
		check((k > 0) && (k <= openCount) && t.giran() && t.reason().contains("by craft"), "closed - planTrip: Soulshot C x" + k + " (open " + openCount + ") by craft, the trip goes to Giran (" + t.reason() + ")");
		final AiShotKit.Kit kit = AiShotKit.kit(r, k, rich.bag(), 0);
		check(kit.cost(AiShotKit::buyPrice) <= (k * (long) AiSupply.price(SOULSHOT_C)) + ((2_000_000L * AiLife.supplySharePercent()) / 100), "closed - the kit costs no more than the line's price and the share of the bag");
		System.out.println("     example: " + k + " Soulshot C -> " + kit.crafts() + " crafts, buy " + kit.buy() + ", fee " + kit.fee() + ", " + kit.cost(AiShotKit::buyPrice) + " adena in all, ~" + AiShotKit.unitCost(r) + " a shot (" + AiSupply.price(SOULSHOT_C) + " in the GM shop)");
		final String need = AiBrain.tripNeed(rich, none);
		check((openNeed != null) && openNeed.contains(AiSupply.name(SOULSHOT_C)) && (need != null) && need.contains(AiSupply.name(SOULSHOT_C)), "closed - a rich fighter without soulshots needs a trip for them as with the shop open (" + need + ")");
		check(AiShotKit.tripRates(rich, none) == none, "closed - a rich fighter: the rates as they were");
		final AiBrain.Snapshot poor = fighter(5_000); // ADR-1011: the crystals of the Luxury Shop cost no rate mark-up - a craft is ~8 500, not over 20 000.
		final AiSupply.Rates poorRates = AiShotKit.tripRates(poor, none);
		check(poorRates.unsold().contains(SOULSHOT_C), "closed - 5 000 adena pay no craft of Soulshot C: the shots start no trip");
		shop(true);
		final String poorOpen = AiBrain.tripNeed(poor, none);
		shop(false);
		final String poorClosed = AiBrain.tripNeed(poor, none);
		check((poorOpen != null) && poorOpen.contains(AiSupply.name(SOULSHOT_C)) && ((poorClosed == null) || !poorClosed.contains(AiSupply.name(SOULSHOT_C))), "closed - a poor fighter: no trip for the shots (open: \"" + poorOpen + "\", closed: \"" + poorClosed + "\")");
		check(!AiBrain.tripUrgent(poor, none), "closed - a poor fighter: not urgent either");
		final AiBrain.TripPlan poorPlan = AiBrain.planTrip(poor, 0, none);
		check(!poorPlan.supplies().containsKey(SOULSHOT_C) && poorPlan.reason().contains("no money for one craft"), "closed - a poor fighter's plan drops the line (" + poorPlan.reason() + ")");
		final AiSupply.Rates paused = new AiSupply.Rates(Map.of(), -1, Set.of(SOULSHOT_C));
		final AiBrain.TripPlan pausedPlan = AiBrain.planTrip(rich, 0, paused);
		check(!pausedPlan.giran() && !pausedPlan.reason().contains("by craft"), "closed - the shots paused (not made lately): no kit, no Giran for them");
	}

	// ---------------------------------------------------------------- the text of the sources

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

	/** The body of the first method whose text starts with {@code signature} (balanced braces), or "". */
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

	static String code(String text)
	{
		return text.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
	}

	static int count(String text, String part)
	{
		int n = 0;
		for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
		{
			n++;
		}
		return n;
	}

	static Map<String, String> textRules(Map<String, String> src)
	{
		final Map<String, String> r = new LinkedHashMap<>();
		final String kit = src.getOrDefault("AiShotKit.java", "");
		final Matcher imp = Pattern.compile("(?m)^import\\s+(?!java\\.)(\\S+);").matcher(kit);
		r.put("AiShotKit imports nothing of the core", imp.find() ? "imports " + imp.group(1) : "");
		final Matcher call = Pattern.compile("\\b(World|ThreadPool|Npc|Player|WorldObject|Item|ItemData|ItemTemplate|RatesConfig|Rnd)\\s*\\.\\s*\\w+|\\.(getInventory|getWarehouse|reduceAdena|addItem|destroyItem|getTemplate)\\s*\\(").matcher(code(kit));
		r.put("AiShotKit calls no core", call.find() ? "calls " + call.group() : "");
		r.put("AiShotKit: no literal of the GM shop NPC (gm_shop_test)", Pattern.compile("(?<![0-9])50100(?![0-9])").matcher(kit).find() ? "found" : "");
		r.put("AiShotKit: the gate needs the GM shop closed", body(kit, "static boolean gate(").contains("return !gmShopOpen && (grade >= 1) && !soldSomewhere;") ? "" : "not so");
		boolean gated = true;
		for (String m : List.of("static boolean applies(", "static AiData.Recipe planned(", "static AiSupply.Rates tripRates(", "static int marketPrice("))
		{
			gated &= body(kit, m).contains("gate(AiGmShop.open(),");
		}
		r.put("AiShotKit: applies / planned / tripRates / marketPrice go through the gate with AiGmShop.open()", gated ? "" : "not so");
		r.put("AiShotKit: plan works only on a planned line", body(kit, "static int plan(").contains("final AiData.Recipe r = planned(s, rates, buy);") ? "" : "not so");
		r.put("AiShotKit: a counter leaf only with the GM shop closed", body(kit, "static boolean counterSells(").contains("!AiGmShop.open()") ? "" : "not so");
		r.put("AiShotKit: crafts without a kit stay 3, with one at most 10 a tick", body(kit, "static int craftsNow(").contains("return PLAIN_CRAFTS;") && body(kit, "static int craftsNow(").contains("Math.min(kit.crafts(), CRAFTS_PER_TICK)") ? "" : "not so");
		r.put("AiShotKit: an unfinished kit pauses the shots (AiSupply.Meter#unsold)", body(kit, "static Kit crafted(").contains("bot.getSupply().unsold(kit.shot(), System.currentTimeMillis() + AiSupply.UNSOLD_PAUSE_MS)") ? "" : "not so");

		final String trip = src.getOrDefault("AiTrip.java", "");
		final String shop = body(trip, "private void shopStep(Player me)");
		r.put("AiTrip SHOP: the shots become a kit after the Market, then the Market again", shop.contains("AiShotKit.applies(shots, _toBuy, _trip.giran(), id -> sellerOf(me, id) != null)") && shop.contains("_kit = AiShotKit.swap(_bot.getName(), _toBuy, shots, AiSocial.bagCounts(me),") && (count(code(shop), "marketSupplies(me);") == 2) && (shop.indexOf("marketSupplies(me);") < shop.indexOf("AiShotKit.applies(")) ? "" : "not so");
		r.put("AiTrip SHOP: the junk's crystals of the recipe's grade counted for the kit", shop.contains("AiSocial.junkCrystals(me, AiShotKit.crystalOf(shots), _wish.items())") && body(src.getOrDefault("AiSocial.java", ""), "public static int junkCrystals(Player player, int crystalId, java.util.Set<Integer> wish)").contains("canCrystallize(item) && (item.getTemplate().getCrystalItemId() == crystalId)") ? "" : "not so");
		r.put("AiTrip marketSupplies: the cap of a kit's shots", body(trip, "private void marketSupplies(Player me)").contains("here < 0 ? AiShotKit.marketPrice(e.getKey()) : here") ? "" : "not so");
		r.put("AiTrip CRYSTALLIZE: the crafts of the kit, the rest on the next tick", trip.contains("(made < AiShotKit.craftsNow(_kit, shots))") && trip.contains("_kit = AiShotKit.crafted(_bot, _kit, shots, made,") && !code(trip).contains("(i < 3)") ? "" : "not so");
		r.put("AiTrip DONE: a kit left undone is closed (paused)", trip.contains("_kit = AiShotKit.crafted(_bot, _kit, null, 0, false);") && trip.contains("_kit = null;") ? "" : "not so");
		final String craftBuy = body(trip, "private void craftBuyStep(Player me)");
		r.put("review 29.12 (2): AiTrip buys a supply only through AiShotKit.sellsAt / priceAt; a counter price of 0 finds the seller", !trip.contains("sup.sellers().contains(n.getId())") && !trip.contains("AiBrain.botPrice(b.getKey(), bs.price())") && !trip.contains("AiBrain.botPrice(e.getKey(), sup.price())") && trip.contains("final Npc gmShop = gm >= 0 ?") ? "" : "not so");
		r.put("AiTrip CRAFT_BUY: a Luxury leaf bought only by AiTraders.buy at the counter's price", craftBuy.contains("!AiShotKit.counterSells(sup)") && craftBuy.contains("AiShotKit.goalPrice(sup)") && craftBuy.contains("AiShotKit.sellsAt(sup, n.getId())") && craftBuy.contains("AiShotKit.sellsAt(bs, seller.getId())") && craftBuy.contains("AiTraders.luxuryAt(seller.getId()) ? AiTraders.buy(me, seller, b.getKey(), b.getValue()) == null : AiSocial.buyFromNpc(") ? "" : "not so");
		r.put("AiTrip: the Luxury goods bought only by AiTraders.buy (SHOP and CRAFT_BUY)", count(code(trip), "AiTraders.buy(") == 2 ? "" : count(code(trip), "AiTraders.buy(") + " calls");

		final String brain = src.getOrDefault("AiBrain.java", "");
		final String plan = body(brain, "public static TripPlan planTrip(Snapshot s, int saveShare, AiSupply.Rates rates, boolean weaponUnsold)");
		r.put("AiBrain.planTrip: the kit's cost in the budget, the trip to Giran", plan.contains("budget = AiShotKit.plan(s, rates, buy, budget, why);") && plan.contains("(AiShotKit.planned(s, rates, buy) != null)") && (plan.indexOf("AiShotKit.plan(") > plan.indexOf("AiSupply.plan(s, rates, cash0, bank0, false)")) ? "" : "not so");
		r.put("AiBrain.tripNeed / tripUrgent: a kit not paid starts no trip", body(brain, "public static String tripNeed(Snapshot s, AiSupply.Rates rates)").contains("AiShotKit.tripRates(s, rates)") && body(brain, "public static boolean tripUrgent(Snapshot s, AiSupply.Rates rates)").contains("AiShotKit.tripRates(s, rates)") ? "" : "not so");

		final String leaf = body(src.getOrDefault("AiCraftChain.java", ""), "private static int leafPrice(");
		r.put("AiCraftChain.leafPrice: the open sellers first, closed - the counter's price", leaf.contains("AiGmShop.sellers(itemId, sup.sellers())") && leaf.contains("!AiGmShop.open() ? AiTraders.counterPrice(itemId) : shop;") ? "" : "not so");
		return r;
	}

	static void textChecks(Map<String, String> src)
	{
		check(src.size() > 100, "the sources read (" + src.size() + " files)");
		final long lines = src.getOrDefault("AiShotKit.java", "").lines().count();
		check((lines > 0) && (lines <= 800), "AiShotKit.java is " + lines + " lines (limit ~800)");
		System.out.println("     AiTrip.java " + src.getOrDefault("AiTrip.java", "").lines().count() + " lines, AiBrain.java " + src.getOrDefault("AiBrain.java", "").lines().count() + ", AiCraftChain.java " + src.getOrDefault("AiCraftChain.java", "").lines().count());
		for (Map.Entry<String, String> e : textRules(src).entrySet())
		{
			check(e.getValue().isEmpty(), "text: " + e.getKey() + (e.getValue().isEmpty() ? "" : " - " + e.getValue()));
		}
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

	static void spoilChecks(Map<String, String> src)
	{
		spoil(src, "AiShotKit.java", "return !gmShopOpen && (grade >= 1) && !soldSomewhere;", "return (grade >= 1) && !soldSomewhere;", "AiShotKit: the gate needs the GM shop closed");
		spoil(src, "AiShotKit.java", "import java.util.Map;", "import java.util.Map;\nimport org.l2jmobius.gameserver.entity.actor.Player;", "AiShotKit imports nothing");
		spoil(src, "AiShotKit.java", "final int ref = AiSupply.price(itemId);", "final int ref = org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(itemId).getReferencePrice();", "AiShotKit calls no core");
		spoil(src, "AiShotKit.java", "if ((r == null) || !gate(AiGmShop.open(), r.grade(), merchantSells(itemId)", "if ((r == null) || !gate(false, r.grade(), merchantSells(itemId)", "AiShotKit: applies / planned / tripRates / marketPrice");
		spoil(src, "AiTrip.java", "_kit = AiShotKit.swap(", "_kit = null; AiShotKit.kit(", "AiTrip SHOP: the shots become a kit");
		spoil(src, "AiTrip.java", "(made < AiShotKit.craftsNow(_kit, shots))", "(made < 3)", "AiTrip CRYSTALLIZE");
		spoil(src, "AiTrip.java", "AiTraders.buy(me, seller, b.getKey(), b.getValue()) == null", "AiSocial.buyFromNpc(me, b.getKey(), b.getValue(), 1, seller)", "AiTrip CRAFT_BUY");
		spoil(src, "AiBrain.java", "AiSupply.need(s, AiShotKit.tripRates(s, rates), free, s.bank())", "AiSupply.need(s, rates, free, s.bank())", "AiBrain.tripNeed / tripUrgent");
		spoil(src, "AiBrain.java", "budget = AiShotKit.plan(s, rates, buy, budget, why);", "", "AiBrain.planTrip");
		spoil(src, "AiCraftChain.java", "!AiGmShop.open() ? AiTraders.counterPrice(itemId) : shop;", "!AiGmShop.open() ? -1 : shop;", "AiCraftChain.leafPrice");
	}
}
