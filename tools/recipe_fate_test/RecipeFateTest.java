package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * ADR-0078 harness (owner quiz 17.12: "the recipes nobody needs - to a merchant; the shots, C and above, top - as before; the warehouse too - on
 * the way"). On the real kb\*.json (copies in data\aibots\kb of the run folder), without the game: the kinds of every recipe of trade.json with
 * their numbers, "nobody needs it" (the bot's own goal, a BUY lot of the Market, another bot's goal - its stock and plan too, a lab bot not
 * counted, the cache and its 60 s), AiBrain.use / AiBag.unloadTo for every kind, a recipe of the bot's own live lot, and the wiring by the text
 * of the sources (the bag, the junk with the wish, the Market's surplus, the warehouse of the trip only on its own visits, no new step).
 * The spoiled copies of the sources are compiled and run by run.ps1: each must fail here.
 */
public class RecipeFateTest
{
	static int ok;
	static int bad;
	/** The clock of AiMarket (ms) - far from 0, like the real one. */
	static final long[] NOW =
	{
		1_000_000_000_000L
	};
	static final Map<String, AiBrain.Wish> WORLD = new HashMap<>();
	static final List<AiBazaar.Lot> MARKET = new ArrayList<>();
	/** The records "stood" AiMarket sees (AiBazaar.stoodKey); the real store of AiBazaar is checked on its own. */
	static final Set<Long> STOODS = new java.util.HashSet<>();
	static final long CACHE_MS = 60_000;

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

	// ---------------------------------------------------------------- the world of the test

	/** The demand cache is counted again on the next call. */
	static void fresh()
	{
		NOW[0] += CACHE_MS + 1;
	}

	static void clear()
	{
		WORLD.clear();
		MARKET.clear();
		STOODS.clear();
		fresh();
	}

	static AiBrain.Wish keep(int... ids)
	{
		final Set<Integer> keep = new java.util.HashSet<>();
		for (int id : ids)
		{
			keep.add(id);
		}
		return new AiBrain.Wish(Map.of(), List.of(), 0, 0, Set.copyOf(keep), Map.of(), Map.of(), Map.of());
	}

	static AiBrain.Wish missing(int id)
	{
		return new AiBrain.Wish(Map.of(id, 1), List.of(), 0, 0, Set.of(), Map.of(), Map.of(), Map.of());
	}

	static AiBrain.Wish stock(int id)
	{
		return new AiBrain.Wish(Map.of(), List.of(), 0, 0, Set.of(), Map.of(id, 1), Map.of(), Map.of());
	}

	static AiBrain.Wish plan(int id)
	{
		return new AiBrain.Wish(Map.of(), List.of(), 0, 0, Set.of(), Map.of(), Map.of(), Map.of(id, 1));
	}

	static int lotIds = 1;

	/** The dear items of the map's tab (AiBag.keepIds): set in memory, the file is not read again (its 10 s check put far ahead). */
	static void dear(Integer... ids) throws Exception
	{
		final Field keep = AiBag.class.getDeclaredField("_keep");
		keep.setAccessible(true);
		keep.set(null, Set.of(ids));
		final Field checked = AiBag.class.getDeclaredField("_keepChecked");
		checked.setAccessible(true);
		checked.set(null, Long.MAX_VALUE / 2);
	}

	static AiBazaar.Lot lot(AiBazaar.Kind kind, int owner, long expires, int... items)
	{
		return lot(kind, owner, false, expires, items);
	}

	static AiBazaar.Lot lot(AiBazaar.Kind kind, int owner, boolean bot, long expires, int... items)
	{
		final AiBazaar.Lot l = new AiBazaar.Lot(lotIds++, kind, owner, "owner" + owner, bot, true, NOW[0], expires);
		for (int id : items)
		{
			l.lines.add(new AiBazaar.Line(id, 1, 0, 0, 0));
		}
		return l;
	}

	@SuppressWarnings("unchecked")
	static Map<Integer, AiData.Good> goods() throws Exception
	{
		final Field f = AiData.class.getDeclaredField("_goods");
		f.setAccessible(true);
		return (Map<Integer, AiData.Good>) f.get(null);
	}

	static void putGood(AiData.Good g) throws Exception
	{
		final Field f = AiData.class.getDeclaredField("_goods");
		f.setAccessible(true);
		final Map<Integer, AiData.Good> copy = new HashMap<>(goods());
		copy.put(g.id(), g);
		f.set(null, java.util.Collections.unmodifiableMap(copy));
	}

	/** The recipes of trade.json by id. */
	static TreeMap<Integer, AiData.Good> recipes() throws Exception
	{
		final TreeMap<Integer, AiData.Good> out = new TreeMap<>();
		for (AiData.Good g : goods().values())
		{
			if ("recipe".equals(g.cls()))
			{
				out.put(g.id(), g);
			}
		}
		return out;
	}

	static int maxGrade(AiData.Good r)
	{
		int max = -1;
		for (int p : r.products())
		{
			final AiData.Gear g = AiData.getGear(p);
			final AiKb.Item i = AiKb.getItem(p);
			max = Math.max(max, g != null ? g.grade() : i != null ? AiData.grade(i.grade()) : -1);
		}
		return max;
	}

	static boolean shotProduct(AiData.Good r)
	{
		for (int p : r.products())
		{
			final AiKb.Item i = AiKb.getItem(p);
			if ((i != null) && AiMarket.shotName(i.name()))
			{
				return true;
			}
		}
		return false;
	}

	/** The kind of the products of a recipe in words: "gear" or the items.json sub. */
	static String kind(AiData.Good r)
	{
		final int p = r.products().get(0);
		if (AiData.getGear(p) != null)
		{
			return "gear";
		}
		final AiKb.Item i = AiKb.getItem(p);
		return (i == null) || i.sub().isEmpty() ? "?" : i.sub();
	}

	// ---------------------------------------------------------------- the samples (found in the KB, not by memory)

	static int lowGear;
	static int lowMaterial;
	static int shots;
	static int shots2;
	static int high;
	static int top;

	/** Before AiKb.load: the first D gear recipe and the first No grade material recipe of trade.json. */
	static void samplesBeforeItems() throws Exception
	{
		for (AiData.Good r : recipes().values())
		{
			if (r.top() || (r.products().size() != 1))
			{
				continue;
			}
			final int p = r.products().get(0);
			final AiData.Gear g = AiData.getGear(p);
			final AiData.Good pg = AiData.getGood(p);
			if ((lowGear == 0) && (g != null) && (g.grade() == 1))
			{
				lowGear = r.id();
			}
			if ((lowMaterial == 0) && (g == null) && (pg != null) && "material".equals(pg.cls()) && !AiBrain.isShot(p) && !AiMarket.shotName(pg.name()))
			{
				lowMaterial = r.id();
			}
		}
		check((lowGear > 0) && (lowMaterial > 0), "the KB has a D gear recipe (" + lowGear + ") and a material recipe (" + lowMaterial + ")");
	}

	static void beforeItems()
	{
		System.out.println("U the items of the KB not loaded yet (AiKb)");
		eq(AiMarket.recipeFate(lowGear), AiMarket.RecipeFate.LOW, "a D gear recipe is LOW by gear.json alone");
		eq(AiMarket.recipeFate(lowMaterial), AiMarket.RecipeFate.UNKNOWN, "a material recipe without items.json - UNKNOWN");
		check(!AiMarket.toMerchant(lowMaterial, Set.of()), "an UNKNOWN recipe never goes to the merchant");
		eq(AiBrain.use(lowMaterial, false, Set.of()), AiBrain.Use.STORE, "an UNKNOWN recipe - the warehouse, as before");
		check(AiMarket.toMerchant(lowGear, Set.of()), "a D gear recipe nobody needs - the merchant even now");
	}

	// ---------------------------------------------------------------- 1. the kinds on the real KB

	static void kinds() throws Exception
	{
		System.out.println("K the kinds of the recipes of kb\\trade.json");
		final Map<AiMarket.RecipeFate, Integer> n = new EnumMap<>(AiMarket.RecipeFate.class);
		final Map<String, Integer> low = new TreeMap<>();
		final Map<String, Integer> highKinds = new TreeMap<>();
		int all = 0;
		int tops = 0;
		int plainShots = 0;
		int packages = 0;
		boolean lowOk = true;
		boolean highOk = true;
		boolean shotsOk = true;
		for (AiData.Good r : recipes().values())
		{
			all++;
			tops += r.top() ? 1 : 0;
			final AiMarket.RecipeFate f = AiMarket.recipeFate(r.id());
			n.merge(f, 1, Integer::sum);
			switch (f)
			{
				case LOW:
				{
					final int g = maxGrade(r);
					lowOk &= (g >= 0) && (g <= 1) && !shotProduct(r);
					low.merge(kind(r) + " " + AiData.GRADES.get(Math.max(0, g)), 1, Integer::sum);
					break;
				}
				case HIGH:
				{
					highOk &= maxGrade(r) >= AiMarket.RECIPE_KEPT_GRADE;
					highKinds.merge(kind(r), 1, Integer::sum);
					high = high == 0 ? r.id() : high;
					break;
				}
				case SHOTS:
				{
					shotsOk &= shotProduct(r);
					final AiKb.Item i = AiKb.getItem(r.products().get(0));
					if ((i != null) && i.name().toLowerCase().contains("package"))
					{
						packages++;
					}
					else
					{
						plainShots++;
					}
					shots = shots == 0 ? r.id() : shots;
					shots2 = (shots2 == 0) && (r.id() != shots) ? r.id() : shots2;
					break;
				}
				case TOP:
				{
					top = top == 0 ? r.id() : top;
					break;
				}
				default:
				{
					break;
				}
			}
		}
		System.out.println("     recipes " + all + ": " + n);
		System.out.println("     LOW by product: " + low);
		System.out.println("     HIGH by product: " + highKinds);
		System.out.println("     SHOTS: plain " + plainShots + ", compressed packages " + packages);
		eq(n.values().stream().mapToInt(Integer::intValue).sum(), all, "every recipe has a kind");
		eq(n.getOrDefault(AiMarket.RecipeFate.TOP, 0), tops, "TOP = the top recipes of trade.json");
		eq(n.getOrDefault(AiMarket.RecipeFate.SHOTS, 0), 45, "SHOTS: the soulshots, spiritshots, blessed spiritshots and their packages");
		eq(plainShots + "/" + packages, "15/30", "SHOTS: 15 plain (5 grades x 3) and 30 packages (compressed and greater compressed)");
		eq(n.getOrDefault(AiMarket.RecipeFate.NONE_GEAR, 0), 0, "NONE_GEAR: no recipe of No grade gear in the KB");
		eq(low.getOrDefault("gear D", 0), 102, "LOW: the D gear recipes");
		eq(n.getOrDefault(AiMarket.RecipeFate.HIGH, 0), 237, "HIGH: the recipes of C and above (gear 221, elixirs 12, arrows 4)");
		eq(n.getOrDefault(AiMarket.RecipeFate.LOW, 0), 155, "LOW: D gear 102, No grade materials 31, potions 14, elixirs 6, arrows 2");
		eq(n.getOrDefault(AiMarket.RecipeFate.UNKNOWN, 0), 0, "UNKNOWN: none once the items are loaded");
		check(lowOk, "LOW: every product No grade or D, none of them a shot");
		check(highOk, "HIGH: every one has a product of C or above");
		check(shotsOk, "SHOTS: every one has a soulshot / spiritshot product");
		check(low.keySet().stream().noneMatch(k -> k.endsWith(" C") || k.endsWith(" B") || k.endsWith(" A") || k.endsWith(" S")), "LOW: no C+ product");
		check((shots > 0) && (high > 0) && (top > 0), "the samples: shots " + shots + ", C+ " + high + ", top " + top);
	}

	// ---------------------------------------------------------------- 2. "nobody needs it"

	static void nobody() throws Exception
	{
		System.out.println("N nobody needs it");
		clear();
		check(AiMarket.toMerchant(lowGear, Set.of()), "a D gear recipe nobody needs - the merchant");
		check(AiMarket.toMerchant(lowMaterial, Set.of()), "a material recipe nobody needs - the merchant");
		check(!AiMarket.toMerchant(shots, Set.of()), "a shot recipe - never");
		check(!AiMarket.toMerchant(high, Set.of()), "a C+ recipe - never");
		check(!AiMarket.toMerchant(top, Set.of()), "a top recipe - never");
		check(!AiMarket.toMerchant(lowGear, Set.of(lowGear)), "a) the bot's own goal - kept");
		// b) a BUY lot of the Market.
		MARKET.add(lot(AiBazaar.Kind.BUY, 900, NOW[0] + 3_600_000L, lowGear));
		fresh();
		check(!AiMarket.toMerchant(lowGear, Set.of()), "b) a live BUY lot (a live player or a bot, an ask too) - kept");
		check(AiMarket.toMerchant(lowMaterial, Set.of()), "b) the BUY lot of another item does not keep this one");
		MARKET.clear();
		MARKET.add(lot(AiBazaar.Kind.BUY, 900, NOW[0] - 1, lowGear));
		fresh();
		check(AiMarket.toMerchant(lowGear, Set.of()), "b) an expired BUY lot is no demand");
		MARKET.clear();
		MARKET.add(lot(AiBazaar.Kind.SELL, 900, NOW[0] + 3_600_000L, lowGear));
		fresh();
		check(AiMarket.toMerchant(lowGear, Set.of()), "b) somebody's SELL lot is no demand");
		// b) a BUY lot of a lab bot (by the owner's name) is no demand - the same predicate as for the goals.
		final AiBazaar.Lot labBuy = lot(AiBazaar.Kind.BUY, 902, NOW[0] + 3_600_000L, lowGear);
		check(!AiMarket.demandOf(Map.of(), List.of(labBuy), name -> name.equals(labBuy.owner), NOW[0]).contains(lowGear), "b) a BUY lot of a lab bot is no demand");
		check(AiMarket.demandOf(Map.of(), List.of(labBuy), name -> false, NOW[0]).contains(lowGear), "b) the same BUY lot of a bot of the world is");
		// A dear recipe (keep_items, AiBag.expensive) never goes to a merchant.
		dear(lowGear);
		check(!AiMarket.toMerchant(lowGear, Set.of()), "a dear recipe (keep_items) - never the merchant");
		eq(AiBrain.use(lowGear, false, Set.of()), AiBrain.Use.STORE, "a dear recipe - the warehouse (not in and out of it)");
		dear();
		check(AiMarket.toMerchant(lowGear, Set.of()), "the same recipe not dear - the merchant again");
		// c) another bot's craft goal.
		clear();
		WORLD.put("Bob", keep(lowGear));
		fresh();
		check(!AiMarket.toMerchant(lowGear, Set.of()), "c) another bot's goal (keep) - kept");
		WORLD.put("Bob", missing(lowGear));
		fresh();
		check(!AiMarket.toMerchant(lowGear, Set.of()), "c) another bot's goal (missing) - kept");
		WORLD.put("Bob", stock(lowGear));
		fresh();
		check(!AiMarket.toMerchant(lowGear, Set.of()), "c) another bot's stock of the next grade - kept");
		WORLD.put("Bob", plan(lowGear));
		fresh();
		check(!AiMarket.toMerchant(lowGear, Set.of()), "c) another bot's plan of the other places - kept");
		check(AiMarket.toMerchant(lowMaterial, Set.of()), "c) another bot's goal keeps only its own items");
		// The lab: by the predicate of demandOf, and the live predicate is AiCraftLab.isLab (the text below).
		final Map<String, AiBrain.Wish> labWorld = Map.of("LabBot", keep(lowGear));
		check(!AiMarket.demandOf(labWorld, List.of(), name -> name.equals("LabBot"), NOW[0]).contains(lowGear), "c) a lab bot's goal is not counted");
		check(AiMarket.demandOf(labWorld, List.of(), name -> false, NOW[0]).contains(lowGear), "c) the same goal of a bot of the world is counted");
		check(!AiCraftLab.isLab("Bob"), "c) a bot of the world is no lab bot (no lab running)");
		check(AiMarket.demandOf(Map.of("Bob", keep(lowGear, 57)), List.of(), name -> false, NOW[0]).equals(Set.of(lowGear)), "the demand holds the recipes only");
	}

	/** The cache of the demand: the same order of time as the surplus, an immutable set swapped whole. */
	static void cache() throws Exception
	{
		System.out.println("C the cache of the demand");
		clear();
		WORLD.put("Bob", keep(lowGear));
		check(!AiMarket.toMerchant(lowGear, Set.of()), "the goal is seen at the first count");
		WORLD.clear();
		NOW[0] += 59_000;
		check(!AiMarket.toMerchant(lowGear, Set.of()), "59 s later the cache still holds the old goal");
		NOW[0] += 2_000;
		check(AiMarket.toMerchant(lowGear, Set.of()), "61 s later it is counted again - nobody needs it");
		MARKET.add(lot(AiBazaar.Kind.BUY, 901, NOW[0] + 3_600_000L, lowGear));
		check(AiMarket.toMerchant(lowGear, Set.of()), "a BUY lot posted inside the cache's minute waits for the next count");
		fresh();
		check(!AiMarket.toMerchant(lowGear, Set.of()), "the next count sees the BUY lot");
		final Set<Integer> d = AiMarket.demand();
		boolean immutable;
		try
		{
			d.add(1);
			immutable = false;
		}
		catch (UnsupportedOperationException e)
		{
			immutable = true;
		}
		check(immutable, "the cached demand is an immutable set (read by other threads)");
		final Field at = AiMarket.class.getDeclaredField("_demand");
		check(Modifier.isVolatile(at.getModifiers()) && Modifier.isVolatile(AiMarket.class.getDeclaredField("_demandAt").getModifiers()), "the cache fields are volatile");
		final Field life = AiMarket.class.getDeclaredField("SURPLUS_MS");
		life.setAccessible(true);
		eq(life.get(null), CACHE_MS, "the cache lives as long as the surplus");
	}

	/** No grade gear: always the merchant (no such recipe in the KB - a made-up one with a real No grade piece). */
	static void noneGear() throws Exception
	{
		System.out.println("G a recipe of No grade gear and the mixed products");
		int none = 0;
		int dGear = 0;
		int cGear = 0;
		final List<AiData.Gear> all = new ArrayList<>(AiData.getAllGear());
		all.sort(java.util.Comparator.comparingInt(AiData.Gear::id));
		for (AiData.Gear g : all)
		{
			none = (none == 0) && (g.grade() == 0) ? g.id() : none;
			dGear = (dGear == 0) && (g.grade() == 1) ? g.id() : dGear;
			cGear = (cGear == 0) && (g.grade() == 2) ? g.id() : cGear;
		}
		final int free = goods().keySet().stream().mapToInt(Integer::intValue).max().orElse(0) + 1000;
		putGood(new AiData.Good(free, "Recipe: test No grade", "recipe", 100, false, List.of(none), List.of()));
		putGood(new AiData.Good(free + 1, "Recipe: test D and C", "recipe", 100, false, List.of(dGear, cGear), List.of()));
		putGood(new AiData.Good(free + 2, "Recipe: test No grade and D", "recipe", 100, false, List.of(none, dGear), List.of()));
		putGood(new AiData.Good(free + 3, "Recipe: test unknown", "recipe", 100, false, List.of(free + 50), List.of()));
		putGood(new AiData.Good(free + 4, "Recipe: test no products", "recipe", 100, false, List.of(), List.of()));
		eq(AiMarket.recipeFate(free), AiMarket.RecipeFate.NONE_GEAR, "only No grade gear - NONE_GEAR");
		eq(AiMarket.recipeFate(free + 1), AiMarket.RecipeFate.HIGH, "D and C gear - the highest grade decides: HIGH");
		eq(AiMarket.recipeFate(free + 2), AiMarket.RecipeFate.LOW, "No grade and D gear - LOW");
		eq(AiMarket.recipeFate(free + 3), AiMarket.RecipeFate.UNKNOWN, "a product the KB does not know - UNKNOWN");
		eq(AiMarket.recipeFate(free + 4), AiMarket.RecipeFate.UNKNOWN, "no product - UNKNOWN");
		check(AiMarket.recipeFate(57) == null, "adena is no recipe");
		clear();
		WORLD.put("Bob", keep(free, free + 2));
		fresh();
		check(AiMarket.toMerchant(free, Set.of()), "No grade gear - the merchant even when another bot wants it");
		check(!AiMarket.toMerchant(free + 2, Set.of()), "a LOW one another bot wants - kept");
		check(!AiMarket.toMerchant(free, Set.of(free)), "No grade gear of the bot's own goal - kept (never in and out of the warehouse)");
		eq(AiBrain.use(free, false, Set.of()), AiBrain.Use.SELL, "AiBrain.use: No grade gear recipe - SELL");
		clear();
	}

	// ---------------------------------------------------------------- 3. the bag

	static void bag()
	{
		System.out.println("B the bag: AiBrain.use and AiBag.unloadTo by kind");
		clear();
		eq(AiBrain.use(top, false, Set.of()), AiBrain.Use.TRADE, "TOP - TRADE, as before");
		eq(AiBrain.use(shots, false, Set.of()), AiBrain.Use.STORE, "SHOTS - STORE, as before");
		eq(AiBrain.use(high, false, Set.of()), AiBrain.Use.STORE, "C+ - STORE, as before");
		eq(AiBrain.use(lowGear, false, Set.of()), AiBrain.Use.SELL, "D gear nobody needs - SELL");
		eq(AiBrain.use(lowMaterial, false, Set.of()), AiBrain.Use.SELL, "a resource recipe nobody needs - SELL");
		eq(AiBrain.use(lowGear, false, Set.of(lowGear)), AiBrain.Use.STORE, "D gear of the bot's own goal - STORE");
		WORLD.put("Bob", keep(lowGear));
		fresh();
		eq(AiBrain.use(lowGear, false, Set.of()), AiBrain.Use.STORE, "D gear another bot needs - STORE (its surplus, the Market)");
		clear();
		// AiBag.unloadTo with the flags sortBag gives a recipe (sellable, depositable).
		eq(AiBag.unloadTo(AiBrain.Use.SELL, true, true, true, false, AiBag.npcWhenFull(lowGear, Set.of())), AiBrain.Use.SELL, "unloadTo: a SELL recipe - the merchant, the warehouse has room");
		eq(AiBag.unloadTo(AiBrain.Use.SELL, true, true, false, true, AiBag.npcWhenFull(lowGear, Set.of())), AiBrain.Use.SELL, "unloadTo: a SELL recipe - the merchant, the warehouse full");
		eq(AiBag.unloadTo(AiBrain.Use.STORE, true, true, true, false, AiBag.npcWhenFull(shots, Set.of())), AiBrain.Use.STORE, "unloadTo: a shot recipe - the warehouse");
		eq(AiBag.unloadTo(AiBrain.Use.STORE, true, true, false, true, AiBag.npcWhenFull(shots, Set.of())), AiBrain.Use.KEEP, "unloadTo: a shot recipe, the warehouse full - stays, never the merchant (owner 17.12)");
		check(!AiBrain.cheapGood(shots), "cheapGood: a shot recipe is never cheap (owner 17.12: dear recipes)");
		eq(AiBag.unloadTo(AiBrain.Use.STORE, true, true, false, true, AiBag.npcWhenFull(high, Set.of())), AiBrain.cheapGood(high) ? AiBrain.Use.SELL : AiBrain.Use.KEEP, "unloadTo: a C+ recipe, the warehouse full - as before (AiBrain.cheapGood)");
		eq(AiBag.unloadTo(AiBrain.Use.TRADE, true, true, false, true, AiBag.npcWhenFull(top, Set.of())), AiBrain.Use.TRADE, "unloadTo: a top recipe never goes to a merchant");
		check(!AiBag.npcWhenFull(lowGear, Set.of(lowGear)), "npcWhenFull: a recipe of the bot's goal - never the merchant");
		eq(AiBag.unloadTo(AiBrain.Use.STORE, true, true, false, true, false), AiBrain.Use.KEEP, "unloadTo: a recipe held for its own lot, the warehouse full - stays, never the merchant (sortBag: !lotHeld)");
	}

	/** A recipe of a live SELL lot of the bot itself waits for its lot. */
	static void ownLot()
	{
		System.out.println("L a recipe of the bot's own live lot");
		clear();
		MARKET.add(lot(AiBazaar.Kind.SELL, 7, NOW[0] + 3_600_000L, lowGear));
		check(AiMarket.inOwnLot(7, lowGear), "the owner's live SELL lot holds it");
		check(!AiMarket.inOwnLot(8, lowGear), "another owner's lot does not");
		check(!AiMarket.inOwnLot(7, lowMaterial), "an item of no lot");
		MARKET.clear();
		MARKET.add(lot(AiBazaar.Kind.SELL, 7, NOW[0] - 1, lowGear));
		check(!AiMarket.inOwnLot(7, lowGear), "the lot is over - the rule again");
		MARKET.clear();
		MARKET.add(lot(AiBazaar.Kind.BUY, 7, NOW[0] + 3_600_000L, lowGear));
		check(!AiMarket.inOwnLot(7, lowGear), "a BUY lot holds nothing of the owner's");
		MARKET.clear();
		MARKET.add(lot(AiBazaar.Kind.SELL, 7, NOW[0] + 3_600_000L, 57));
		check(!AiMarket.inOwnLot(7, 57), "only recipes are held this way");
		MARKET.clear();
	}

	// ---------------------------------------------------------------- 3b. the shot recipes that stood a term (owner 17.12: "a record in the Market's file")

	/** AiBazaar.stoodItems: which lines of which lot are recorded when the lot is swept. */
	static void stoodPick()
	{
		System.out.println("S which lots and lines stood their term (AiBazaar.stoodItems)");
		final long now = NOW[0];
		final java.util.function.Predicate<String> lab = name -> name.equals("owner66");
		final AiBazaar.Lot base = lot(AiBazaar.Kind.SELL, 7, true, now - 1, shots);
		eq(AiBazaar.stoodItems(base, now, lab), List.of(shots), "an expired public SELL lot of a bot - its shot recipe stood");
		eq(AiBazaar.stoodItems(lot(AiBazaar.Kind.SELL, 7, true, now + 3_600_000L, shots), now, lab), List.of(), "a live lot - nothing yet");
		eq(AiBazaar.stoodItems(lot(AiBazaar.Kind.SELL, 7, true, now, shots), now, lab), List.of(), "a lot at its very expiry - not yet past it");
		eq(AiBazaar.stoodItems(lot(AiBazaar.Kind.SELL, 7, false, now - 1, shots), now, lab), List.of(), "a lot of a live player - not recorded");
		eq(AiBazaar.stoodItems(lot(AiBazaar.Kind.BUY, 7, true, now - 1, shots), now, lab), List.of(), "a BUY lot - not recorded");
		final AiBazaar.Lot reserved = lot(AiBazaar.Kind.SELL, 7, true, now - 1, shots);
		reserved.reservedFor = "Somebody";
		reserved.reservedUntil = now - 1;
		eq(AiBazaar.stoodItems(reserved, now, lab), List.of(), "a private lot (15 min for one player) - not recorded");
		eq(AiBazaar.stoodItems(lot(AiBazaar.Kind.SELL, 66, true, now - 1, shots), now, lab), List.of(), "a lot of a lab bot - not recorded");
		eq(AiBazaar.stoodItems(lot(AiBazaar.Kind.SELL, 7, true, now - 1, lowGear, lowMaterial), now, lab), List.of(), "LOW recipes - not recorded (their rule has no term)");
		eq(AiBazaar.stoodItems(lot(AiBazaar.Kind.SELL, 7, true, now - 1, high, top), now, lab), List.of(), "C+ and top recipes - not recorded");
		eq(AiBazaar.stoodItems(lot(AiBazaar.Kind.SELL, 7, true, now - 1, lowGear, shots, high, shots2, shots), now, lab), List.of(shots, shots2), "a mixed lot - only its shot recipes, each once");
		final AiBazaar.Lot soldOut = lot(AiBazaar.Kind.SELL, 7, true, now - 1, shots, shots2);
		soldOut.lines.get(0).count = 0;
		eq(AiBazaar.stoodItems(soldOut, now, lab), List.of(shots2), "a line sold to the last piece - did not stand");
		final AiBazaar.Lot part = new AiBazaar.Lot(lotIds++, AiBazaar.Kind.SELL, 7, "owner7", true, true, now - AiBazaar.LOT_LIFE_MS, now - 1);
		part.lines.add(new AiBazaar.Line(shots, 3, 0, 0, 0)); // 10 posted, 7 sold: the term is not longer for it.
		eq(AiBazaar.stoodItems(part, now, lab), List.of(shots), "a part sold - the rest stood (the term is not lengthened)");
		eq(AiBazaar.stoodItems(lot(AiBazaar.Kind.SELL, 7, true, now - 1, 57), now, lab), List.of(), "adena and other items - not recorded");
	}

	/** AiBazaar's store of the records: the key, the cap, a repeat, forget, the file. */
	@SuppressWarnings("unchecked")
	static void stoodStore() throws Exception
	{
		System.out.println("R the records \"stood\": cap, repeat, forget, market.json");
		eq(AiBazaar.STOOD_MAX, 2000, "the cap of the records");
		final long k = AiBazaar.stoodKey(268_480_000, shots);
		check(((int) (k >>> 32) == 268_480_000) && ((int) k == shots), "the key keeps the character and the recipe apart");
		check(AiBazaar.stoodKey(7, shots) != AiBazaar.stoodKey(8, shots) && AiBazaar.stoodKey(7, shots) != AiBazaar.stoodKey(7, shots2), "one record per character and recipe");
		final Map<Long, Long> map = new java.util.concurrent.ConcurrentHashMap<>();
		AiBazaar.noteStood(map, 5, shots, 10);
		AiBazaar.noteStood(map, 5, shots, 20);
		check((map.size() == 1) && (map.get(AiBazaar.stoodKey(5, shots)) == 20L), "a repeat renews the time, no second record");
		map.clear();
		for (int i = 0; i < AiBazaar.STOOD_MAX; i++)
		{
			AiBazaar.noteStood(map, 1000 + i, shots, 1_000L + i);
		}
		eq(map.size(), AiBazaar.STOOD_MAX, "the store fills to the cap");
		AiBazaar.noteStood(map, 9999, shots, 900_000L);
		check((map.size() == AiBazaar.STOOD_MAX) && !map.containsKey(AiBazaar.stoodKey(1000, shots)) && map.containsKey(AiBazaar.stoodKey(1001, shots)) && map.containsKey(AiBazaar.stoodKey(9999, shots)), "past the cap the oldest record goes, the new one stays");
		AiBazaar.noteStood(map, 1001, shots, 950_000L);
		AiBazaar.noteStood(map, 10_000, shots, 960_000L);
		check((map.size() == AiBazaar.STOOD_MAX) && map.containsKey(AiBazaar.stoodKey(1001, shots)) && !map.containsKey(AiBazaar.stoodKey(1002, shots)), "a renewed record is young again - the next oldest goes");
		map.clear();
		AiBazaar.noteStood(map, 5, shots, 1);
		AiBazaar.noteStood(map, 5, shots2, 2);
		AiBazaar.noteStood(map, 6, shots, 3);
		AiBazaar.forgetStood(map, Set.of(5));
		check((map.size() == 1) && map.containsKey(AiBazaar.stoodKey(6, shots)), "forget: the records of the wiped characters go, the others stay");
		// The file: the records out and in again by the module's own JSON (AiLlm.toJsonText, AiData.parseJson).
		map.clear();
		AiBazaar.noteStood(map, 268_480_000, shots, 1_234_567_890_123L);
		AiBazaar.noteStood(map, 7, shots2, 42L);
		final Map<String, Object> root = new java.util.LinkedHashMap<>();
		root.put("hist", List.of());
		root.put("stood", AiBazaar.stoodJson(map));
		final String json = AiLlm.toJsonText(root);
		final Map<Long, Long> back = new java.util.concurrent.ConcurrentHashMap<>();
		AiBazaar.readStood(back, AiData.parseJson(json));
		eq(back, map, "market.json: the records out and in again (key \"stood\")");
		final Map<Long, Long> old = new java.util.concurrent.ConcurrentHashMap<>();
		AiBazaar.readStood(old, AiData.parseJson("{\"next\": 5, \"lots\": [], \"hist\": []}"));
		check(old.isEmpty(), "an old market.json without the key - no record, no error");
		AiBazaar.readStood(old, AiData.parseJson("{\"stood\": [{\"c\": 5, \"i\": 0, \"t\": 1}]}"));
		check(old.isEmpty(), "a record without a recipe id is not read");
		// The live store: AiBazaar.stood reads it.
		final Field f = AiBazaar.class.getDeclaredField("STOOD");
		f.setAccessible(true);
		final Map<Long, Long> live = (Map<Long, Long>) f.get(null);
		check(live instanceof java.util.concurrent.ConcurrentHashMap, "the live store is a concurrent map (read without the lock)");
		live.clear();
		AiBazaar.noteStood(live, 7, shots, NOW[0]);
		check(AiBazaar.stood(7, shots) && !AiBazaar.stood(8, shots) && !AiBazaar.stood(7, shots2), "AiBazaar.stood: this owner and this recipe only");
		check(!Modifier.isSynchronized(AiBazaar.class.getDeclaredMethod("stood", int.class, int.class).getModifiers()), "AiBazaar.stood is not synchronized");
		live.clear();
	}

	/** AiMarket.toMerchant with the owner: the shot recipe after its term. */
	static void stoodMerchant() throws Exception
	{
		System.out.println("M a shot recipe after its term - AiMarket.toMerchant with the owner");
		clear();
		check(!AiMarket.toMerchant(7, shots, Set.of()), "no record - kept");
		STOODS.add(AiBazaar.stoodKey(7, shots));
		check(AiMarket.toMerchant(7, shots, Set.of()), "stood its term, nobody needs it - the merchant");
		check(!AiMarket.toMerchant(shots, Set.of()), "without the owner - never");
		check(!AiMarket.toMerchant(8, shots, Set.of()), "another owner's record - kept");
		check(!AiMarket.toMerchant(7, shots2, Set.of()), "the owner's other shot recipe without a record - kept");
		check(!AiMarket.toMerchant(7, shots, Set.of(shots)), "of the bot's own goals (wish) - kept");
		dear(shots);
		check(!AiMarket.toMerchant(7, shots, Set.of()), "a dear one (keep_items) - kept");
		dear();
		MARKET.add(lot(AiBazaar.Kind.BUY, 900, NOW[0] + 3_600_000L, shots));
		fresh();
		check(!AiMarket.toMerchant(7, shots, Set.of()), "a live BUY lot wants it - kept");
		MARKET.clear();
		WORLD.put("Bob", keep(shots));
		fresh();
		check(!AiMarket.toMerchant(7, shots, Set.of()), "another bot's craft goal needs it - kept");
		WORLD.clear();
		fresh();
		check(AiMarket.toMerchant(7, shots, Set.of()), "the need gone - the merchant again");
		// The surplus of the Market asks the same (surplusOf: !toMerchant(owner, item, keep)): no lot again while nobody needs it, a need back - surplus.
		check(AiMarket.toMerchant(7, shots, Set.of()), "surplusOf: a shot recipe that stood is not posted nor topped up again");
		MARKET.add(lot(AiBazaar.Kind.BUY, 900, NOW[0] + 3_600_000L, shots));
		fresh();
		check(!AiMarket.toMerchant(7, shots, Set.of()), "surplusOf: a need back (a BUY lot) - it is surplus again");
		clear();
		// The other kinds are not changed by a record.
		STOODS.add(AiBazaar.stoodKey(7, high));
		STOODS.add(AiBazaar.stoodKey(7, top));
		STOODS.add(AiBazaar.stoodKey(7, lowGear));
		check(!AiMarket.toMerchant(7, high, Set.of()) && !AiMarket.toMerchant(7, top, Set.of()), "C+ and top - never, a record or not");
		WORLD.put("Bob", keep(lowGear));
		fresh();
		check(!AiMarket.toMerchant(7, lowGear, Set.of()), "LOW - its own rule: needed, kept");
		WORLD.clear();
		fresh();
		check(AiMarket.toMerchant(7, lowGear, Set.of()) && AiMarket.toMerchant(7, lowMaterial, Set.of()), "LOW - its own rule: nobody needs it, the merchant (no record needed)");
		eq(AiBrain.use(shots, false, Set.of()), AiBrain.Use.STORE, "AiBrain.use (no owner): a shot recipe - STORE; sortBag turns it with the owner");
		check(!AiBrain.cheapGood(shots), "AiBrain.cheapGood: a shot recipe is never cheap for a full warehouse");
		clear();
	}

	/** The wiring of the records by the text of AiBazaar, AiSocial, AiTrip. */
	static void stoodWiring(Path src) throws Exception
	{
		System.out.println("X the records \"stood\" by the text");
		final String bazaar = text(src, "AiBazaar");
		final String social = text(src, "AiSocial");
		final String market = text(src, "AiMarket");
		final String sweep = block(bazaar, "\tstatic void sweep()\n", "\n\t}\n");
		final int lock = sweep.indexOf("synchronized (LOCK)");
		final int pick = sweep.indexOf("stoodItems(l, now, AiCraftLab::labSide)");
		final int note = sweep.indexOf("noteStood(STOOD, l.ownerId, itemId, l.expires);");
		final int remove = sweep.indexOf("LOTS.values().removeIf(l -> (l.expires < now)");
		check((lock >= 0) && (pick > lock) && (note > pick) && (remove > note), "AiBazaar.sweep: the record under LOCK, before the expired lots go");
		check(sweep.contains("!stood.isEmpty() && !ownerChanged(l)"), "AiBazaar.sweep: an owner id given to another character - no record");
		final String clean = block(sweep, "for (Long key : new ArrayList<>(STOOD.keySet()))", "changed |= LOTS");
		check(clean.contains("World.getPlayer((int) (key >>> 32))") && clean.contains("(p != null) && (countFree(p, key.intValue()) == 0)") && clean.contains("STOOD.remove(key);"), "AiBazaar.sweep: a record goes when its owner, in the world, holds the recipe no more");
		eq(count(sweep, "save();"), 1, "AiBazaar.sweep: the records go with the same save");
		eq(count(bazaar, "LOTS.values().removeIf(l -> (l.expires < now)"), 1, "AiBazaar: the expired lots go in sweep only (no other path past the record)");
		eq(count(bazaar, "noteStood(STOOD"), 1, "AiBazaar: the records are written in sweep only");
		final String forget = block(bazaar, "static int forget(Collection<Integer> charIds, Collection<String> names)", "\n\t}\n");
		check(forget.contains("forgetStood(STOOD, ids);") && (forget.indexOf("forgetStood(STOOD, ids);") < forget.indexOf("save();")), "AiBazaar.forget: the records of the wiped characters go before the save");
		final String save = block(bazaar, "\tstatic void save()\n", "\n\t}\n");
		check(save.contains("root.put(\"stood\", stoodJson(STOOD));") && (save.indexOf("root.put(\"hist\", hist);") < save.indexOf("root.put(\"stood\"")) && (save.indexOf("root.put(\"stood\"") < save.indexOf("writeAtomic")), "AiBazaar.save: the key \"stood\" after \"hist\"");
		check(block(bazaar, "private static void load()", "\n\t}\n").contains("readStood(STOOD, root);"), "AiBazaar.load: the records are read");
		final String stood = block(bazaar, "static boolean stood(int charId, int itemId)", "\n\t}\n");
		check(!stood.isEmpty() && !stood.contains("synchronized") && !stood.contains("LOCK") && !stood.contains("init()"), "AiBazaar.stood: no lock");
		check(bazaar.contains("AiMarket.recipeFate(x.itemId) == AiMarket.RecipeFate.SHOTS") && !bazaar.contains("AiMarket.demand") && !bazaar.contains("AiMarket.toMerchant") && !bazaar.contains("AiMarket.needs"), "AiBazaar asks AiMarket only the pure recipeFate (no demand under its lock)");
		check(market.contains("static volatile BiPredicate<Integer, Integer> stood = AiBazaar::stood;"), "AiMarket.stood: the live records by default");
		final String sort = block(social, "private static Map<AiBrain.Use, List<Item>> sortBag(", "\n\t}\n");
		final int turn = sort.indexOf("use = (use == AiBrain.Use.STORE) && AiMarket.toMerchant(player.getObjectId(), item.getId(), wish) ? AiBrain.Use.SELL : use;");
		check((turn > 0) && (turn < sort.indexOf("final boolean lotHeld")), "AiSocial.sortBag: STORE -> SELL with the owner, before a live own lot holds it back");
	}

	// ---------------------------------------------------------------- 4. the wiring by the text

	/** The folder of the spoiled copy ({@code null} - none): its file is read instead of the source. */
	static Path spoiled;

	static String text(Path src, String name) throws Exception
	{
		final Path copy = spoiled == null ? null : spoiled.resolve(name + ".java");
		return Files.readString((copy != null) && Files.exists(copy) ? copy : src.resolve(name + ".java")).replace("\r\n", "\n");
	}

	/** The block of a method or a case from {@code from} to the first {@code to} after it ("" - not found). */
	static String block(String text, String from, String to)
	{
		final int a = text.indexOf(from);
		final int b = a < 0 ? -1 : text.indexOf(to, a + from.length());
		return (a < 0) || (b < 0) ? "" : text.substring(a, b);
	}

	static int count(String text, String what)
	{
		return text.split(java.util.regex.Pattern.quote(what), -1).length - 1;
	}

	static void wiring(Path src) throws Exception
	{
		System.out.println("W the wiring by the text");
		final String brain = text(src, "AiBrain");
		final String social = text(src, "AiSocial");
		final String trip = text(src, "AiTrip");
		final String market = text(src, "AiMarket");
		// AiBrain: the rule in use(); the trip is not started by the junk.
		check(block(brain, "public static Use use(int itemId, boolean betterThanWorn", "\n\t}\n").contains("if (AiMarket.toMerchant(itemId, wish))"), "AiBrain.use asks AiMarket.toMerchant with the wish");
		check(block(brain, "public static boolean cheapGood(int itemId)", "\n\t}\n").contains("(fate == AiMarket.RecipeFate.UNKNOWN)"), "AiBrain.cheapGood: a recipe of an unknown fate (AiKb not loaded yet) is never cheap (review 17.12)");
		check(brain.contains("final int sell = (anything || (s.junk() >= 5)) ? s.junk() : 0;"), "AiBrain.planTrip: the junk only rides along (5 stacks or another reason)");
		check(!block(brain, "public static String tripNeed(Snapshot s, AiSupply.Rates rates)", "\n\t}\n").contains("junk") && !block(brain, "public static boolean tripUrgent(Snapshot s, AiSupply.Rates rates)", "\n\t}\n").contains("junk"), "AiBrain.tripNeed / tripUrgent: the junk starts no trip");
		// AiSocial: the junk with the wish, the bag's own lot.
		check(social.contains("public static List<Item> junk(Player player, AiBrain.Profile profile, java.util.Set<Integer> wish)") && social.contains("return sortBag(player, profile, wish).get(AiBrain.Use.SELL);"), "AiSocial.junk takes the wish and sorts the bag with it");
		eq(count(social, "List<Item> junk("), 1, "AiSocial: one junk, no overload with an empty wish");
		check(social.contains("final boolean lotHeld = (use == AiBrain.Use.SELL) && AiMarket.inOwnLot(player.getObjectId(), item.getId());") && social.contains("use = lotHeld ? AiBrain.Use.STORE : use;"), "AiSocial.sortBag: a recipe of the bot's live lot waits for it");
		check(social.contains("!inLot && AiBag.npcWhenFull(item.getId(), wish)"), "AiSocial.sortBag: a held recipe never goes to the merchant for a full warehouse");
		check(social.contains("final boolean inLot = lotHeld || ((AiMarket.recipeFate(item.getId()) != null) && AiMarket.inOwnLot(player.getObjectId(), item.getId()));"), "AiSocial.sortBag: a recipe of a live own lot that stays STORE is held from the merchant too (review 17.12)");
		check(block(social, "public static int withdraw(Player player, int itemId, int count, Npc keeper, boolean spendNow)", "\n\t}\n").contains("AiBag.roomToTake(player, itemId, n, spendNow)"), "AiSocial.withdraw takes only what the bag has room for");
		// AiTrip: the junk of the trip with the wish.
		// ADR-0101: CRYSTALLIZE breaks only AiCrystal.candidates - the same sortBag with the trip's wish; SHOP keeps the junk call.
		eq(count(trip, "AiSocial.junk("), 1, "AiTrip: one junk call (SHOP)");
		eq(count(trip, "AiSocial.junk(me, AiSocial.profile(me), _wish.items())"), 1, "AiTrip: SHOP's junk with the trip's wish");
		eq(count(trip, "AiCrystal.candidates(me, _wish.items())"), 2, "AiTrip: CRYSTALLIZE takes AiCrystal.candidates with the trip's wish (ADR-0101)");
		check(trip.contains("AiSocial.junkCrystals(me, AiShotKit.crystalOf(shots), _wish.items())"), "AiTrip: the crystals of the junk with the same wish");
		// AiTrip: no new step. ADR-0087: CLAN_LUXURY and CLAN_GIRAN (the clan level item and the clan level in Giran) visit no warehouse.
		// ADR-0088: CLAN_GEAR (the piece the clan's treasury pays for, at a merchant) visits no warehouse either.
		final String steps = block(trip, "private enum TripStep", "\n\t}\n");
		final List<String> names = new ArrayList<>();
		for (String line : steps.split("\n"))
		{
			final String t = line.trim();
			if (t.matches("[A-Z_]+,?(\\s*//.*)?"))
			{
				names.add(t.replaceAll("[,\\s].*$", "").replace(",", ""));
			}
		}
		eq(names, List.of("ESCAPE", "CLAN_WH", "CLAN_GEAR", "CLAN_SHOP", "CLAN_MASTER", "SUPPLY_BANK", "SHOP", "RECOVERY", "BANK_OUT", "GM_SHOP", "GEAR_SHOP", "TRAVEL", "LUXURY", "CLAN_LUXURY", "CLAN_GIRAN", "MARKET_BUY", "BOT_MARKET", "WAREHOUSE_OUT", "CRAFT_BUY", "CRYSTALLIZE", "CRAFT", "SMITH", "MARKET_SELL", "WAREHOUSE_IN", "COUPON", "EQUIP", "DONE"), "AiTrip.TripStep: no new step");
		// AiTrip: the warehouse on the way - only at the keepers of the visits BEFORE the SHOP step (after SHOP nobody buys them on this trip,
		// and a bag filled near its limit would start a trip of its own).
		eq(count(trip, "recipesOut(me, keeper);"), 2, "AiTrip: recipesOut at two warehouse visits, both before SHOP");
		final String[][] visits =
		{
			{"case SUPPLY_BANK:", "case BANK_OUT:", "SUPPLY_BANK"},
			{"if (!_roomTried)", "if (!walkTo(me, target))", "the room before SHOP"},
		};
		for (String[] v : visits)
		{
			final String b = block(trip, v[0], v[1]);
			check(b.contains("recipesOut(me, keeper);") && b.contains("find(me, Npc::isWarehouse)") && (b.indexOf("walkTo(me, keeper)") < b.indexOf("recipesOut(me, keeper);")), "AiTrip " + v[2] + ": recipesOut at the keeper it walked to");
		}
		final String[][] after =
		{
			{"case BANK_OUT:", "case GM_SHOP:", "BANK_OUT"},
			{"case WAREHOUSE_IN:", "case COUPON:", "WAREHOUSE_IN"},
			{"private void warehouseOutStep(Player me)", "\n\t}\n", "WAREHOUSE_OUT"},
			{"if (!_goalOut)", "_goalOut = true;", "CRAFT_BUY"},
		};
		for (String[] v : after)
		{
			final String b = block(trip, v[0], v[1]);
			check(!b.isEmpty() && !b.contains("recipesOut("), "AiTrip " + v[2] + ": no recipesOut after the SHOP step");
		}
		final String room = block(trip, "if (!_roomTried)", "if (!walkTo(me, target))");
		check(room.indexOf("AiSocial.makeRoom(me, keeper, need") < room.indexOf("recipesOut(me, keeper);") && room.contains("if (target instanceof Merchant)"), "AiTrip SHOP: after the room is made, only before a merchant who buys the junk");
		final String in = block(trip, "case WAREHOUSE_IN:", "case COUPON:");
		check(in.contains("AiSocial.deposit(me, store, keeper)") && in.contains("new ArrayList<>(bag.get(AiBrain.Use.STORE))") && in.contains("store.addAll(bag.get(AiBrain.Use.TRADE))") && !in.contains("Use.SELL"), "AiTrip WAREHOUSE_IN: only STORE / TRADE go in - the recipes for the merchant are not put back");
		final String out = block(trip, "private void recipesOut(Player me, Npc keeper)", "\n\t}\n");
		check(out.contains("final Set<Integer> needs = AiMarket.needs(_wish);") && out.contains("AiMarket.toMerchant(me.getObjectId(), it.getId(), needs)") && out.contains("!AiMarket.inOwnLot(me.getObjectId(), it.getId())"), "AiTrip.recipesOut: the one rule against the bot's whole need (items, stock, plan), not the recipes of its live lots");
		final String shopJunk = block(trip, "final Set<Integer> needs = AiMarket.needs(_wish);\n\t\t\tfor (Item item : AiSocial.junk(", "AiSocial.sellToNpc(me, item, target)");
		check(shopJunk.contains("if ((AiMarket.recipeFate(item.getId()) != null) && needs.contains(item.getId()))") && shopJunk.contains("continue;"), "AiTrip SHOP: a recipe of the bot's own plan or stock is not sold (AiMarket.needs)");
		check(out.contains("AiSocial.withdraw(me, it.getId(), it.getCount(), keeper)") && !out.contains("keeper, true)"), "AiTrip.recipesOut: through AiSocial.withdraw, as many as the bag takes (not 'spent at once')");
		check(!out.contains("nextStep") && !out.contains("_tripStep") && !out.contains("transferItem") && !out.contains("setPlan") && !out.contains("_forced") && !out.contains("find("), "AiTrip.recipesOut: no step, no visit, no trip, no core call of its own");
		// AiMarket: the surplus, the lab, the lock-free goals, no core call.
		final String surplus = block(market, "static Map<Integer, Integer> surplusOf(AiBot bot)", "\n\t}\n");
		eq(count(surplus, "!toMerchant(p.getObjectId(), it.getId(), keep)"), 2, "AiMarket.surplusOf: no recipe for the merchant (with the owner - a shot recipe that stood its term too) - of the bag and of the warehouse");
		eq(count(surplus, "toMerchant("), 2, "AiMarket.surplusOf: no call of the rule without the owner");
		final String demandBody = block(market, "static Set<Integer> demand()", "\n\t}\n");
		check(demandBody.contains("AiCraftLab::isLab, now); // Not of the labs' bots (the quest lab too - AiCraftLab.isLab)."), "AiMarket.demand: the lab bots are not counted (AiCraftLab.isLab)");
		check(block(text(src, "AiCraftLab"), "static boolean isLab(String name)", "\n\t}\n").contains("AiQuestLab.is(name)"), "AiCraftLab.isLab: the quest lab's bots too");
		check(block(market, "static Set<Integer> demandOf(", "\n\t}\n").contains("(l.kind == AiBazaar.Kind.BUY) && (l.expires >= now) && !lab.test(l.owner)"), "AiMarket.demandOf: a BUY lot of a lab bot is no demand (the owner's name)");
		check(block(market, "static boolean toMerchant(int itemId, Set<Integer> wish)", "\n\t}\n").indexOf("if (AiBag.expensive(itemId))") > 0, "AiMarket.toMerchant: a dear item first - never the merchant");
		final String live = block(market, "private static Map<String, AiBrain.Wish> liveGoals()", "\n\t}\n");
		check(live.contains("b.isSpawned() && (b.getPlayer() != null)") && live.contains("b.getGoals().getWish()"), "AiMarket.liveGoals: the spawned bots, their wish");
		check(!market.contains("transferItem") && !market.contains("World.") && !market.contains("addItem(") && !market.contains("destroyItem"), "AiMarket: no core call of its own");
		// ADR-0050: the goals of another bot are read without a lock.
		check(!Modifier.isSynchronized(AiGoals.class.getDeclaredMethod("getWish").getModifiers()) && !Modifier.isSynchronized(AiTrip.class.getDeclaredMethod("getWish").getModifiers()) && Modifier.isVolatile(AiTrip.class.getDeclaredField("_wish").getModifiers()), "AiGoals.getWish / AiTrip.getWish take no lock, AiTrip._wish is volatile (ADR-0050)");
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			spoiled = args.length > 1 ? Path.of(args[1]) : null;
			AiMarket.clock = () -> NOW[0];
			AiMarket.goals = () -> new HashMap<>(WORLD);
			AiMarket.lots = () -> new ArrayList<>(MARKET);
			AiMarket.stood = (c, i) -> STOODS.contains(AiBazaar.stoodKey(c, i));
			AiData.loadKb();
			samplesBeforeItems();
			beforeItems();
			AiKb.load();
			kinds();
			nobody();
			cache();
			noneGear();
			bag();
			ownLot();
			stoodPick();
			stoodStore();
			stoodMerchant();
			wiring(Path.of(args[0]));
			stoodWiring(Path.of(args[0]));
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
