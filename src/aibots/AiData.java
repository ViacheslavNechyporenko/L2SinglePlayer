/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Data access for the bot module: a dependency-free JSON reader (server\libs has no JSON library) and the KB parts used
 * at runtime (kb\*.json, generated from the datapack by kb\tools, copied to server\game\data\aibots\kb by setup\09/10).
 * No Mobius core API here.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Minimal strict JSON parser: objects -> {@code LinkedHashMap<String,Object>}, arrays -> {@code ArrayList<Object>},
 * strings -> String, numbers -> Double, true/false -> Boolean, null -> null.
 */
public final class AiData
{
	private static final Logger LOGGER = Logger.getLogger(AiData.class.getName());
	/** KB folder on the running server (copied there by setup\09 from L2_Bot_Build\kb). */
	public static final Path KB_DIR = Path.of("data", "aibots", "kb");
	public static final List<String> GRADES = List.of("NONE", "D", "C", "B", "A", "S");
	
	/**
	 * Hunting zone from kb\hunting_zones.json (clusters of monster spawns; generated from the datapack).
	 * @param spots where its monsters really spawn, towns excluded (kb\routes.json, R1): [x, y, z, monsters], biggest first;
	 *            a zone without spots uses its center
	 */
	public record Zone(int id, String name, int x, int y, int z, int radius, int lvlMin, int lvlMax, int lvlMedian, double aggroShare, double expPerKill, String region, int[][] spots)
	{
		public Zone
		{
			if ((spots == null) || (spots.length == 0))
			{
				spots = new int[][]
				{
					{
						x,
						y,
						z,
						1
					}
				};
			}
		}
		
		/** @return distance from (px, py) to the nearest spot */
		public double spotDistance(int px, int py)
		{
			double best = Double.MAX_VALUE;
			for (int[] s : spots)
			{
				best = Math.min(best, Math.hypot(s[0] - px, s[1] - py));
			}
			return best;
		}
		
		/** @return {@code true} if (px, py) is within {@code range} of a spot (a monster of the zone, the bot "in" the zone) */
		public boolean near(int px, int py, int range)
		{
			return spotDistance(px, py) <= range;
		}
		
		/** A spot this far above / below is another floor of the world: the bot is not "at" it ({@link #near(int, int, int, int)}). */
		public static final int FLOOR_GAP = 800;
		
		/**
		 * ADR-0056 (owner report 12.12: three bots ran about a mountain for 37 minutes - the quest monster Kirunak stands 1 000 below
		 * them, the bots were "inside the zone" by x / y and found no monster): the bot has arrived only at a spot of its own floor.
		 * @return {@code true} if (px, py, pz) is within {@code range} of a spot not more than {@value #FLOOR_GAP} above or below
		 */
		public boolean near(int px, int py, int pz, int range)
		{
			for (int[] s : spots)
			{
				if ((Math.hypot(s[0] - px, s[1] - py) <= range) && ((s.length < 3) || (Math.abs(s[2] - pz) <= FLOOR_GAP)))
				{
					return true;
				}
			}
			return false;
		}
	}
	
	/**
	 * One Recipes.xml entry performed by the Giran crafters (kb\crafting.json). Ingredients as in the datapack, except that the D / C gear and
	 * B / A / S consume the recipe item (14.12, owner: kb\tools\gen_economy.py adds it to the D / C gear recipes; resources and supplies do not).
	 */
	public record Recipe(int id, int product, int count, String name, int grade, int rate, int recipeItem, int[][] ingredients, List<String> ingredientNames, int fee)
	{
	}
	
	/** Crafter NPC: id, name, title, category (res, cons, armD..armS, weapD..weapS) and pages of recipe ids. */
	public record Crafter(int npcId, String name, String title, String category, List<String> pageTitles, List<List<Integer>> pages)
	{
	}
	
	/** Equipment from kb\gear.json. slot: weapon/chest/legs/head/gloves/feet/shield/neck/ear/finger; kind: SWORD1H.., MAGIC; atype: HEAVY/LIGHT/MAGIC. */
	/**
	 * @param coupon Core 07.11d: the exchange coupon this item is bought for (Miss Queen's / Shadow weapons), 0 = a normal item
	 * @param temp Core 07.11d: minutes of wear of a Shadow item (it disappears then), 0 = for good
	 */
	public record Gear(int id, String name, int grade, String slot, boolean full, String kind, String atype, int price, boolean gmShop, List<Integer> recipes, boolean sealed, int coupon, int temp)
	{
		/**
		 * R4-fix2b (user): the GM shop sells No grade - C gear (multisells by kb\tools\gen_gmshop.py) - Core 05.12 (user quiz 05.12: "remove
		 * every discount of the GM shop"): at the reference price, for the bots and the players (was half of it).
		 */
		public static final double GM_PRICE_FACTOR = 1.0;

		/** Price in the GM shop (what the bot pays there); {@link #price} stays the value for scoring and selling. */
		public int gmPrice()
		{
			return grade <= 2 ? (int) (price * GM_PRICE_FACTOR) : price;
		}
	}
	
	/** Teleport of a town gatekeeper to another town node (index in towns, or -1 for a non-town spot). */
	public record Hop(String name, int x, int y, int z, int fee, int to)
	{
	}
	
	/** Town gatekeeper node of kb\travel.json. */
	public record Town(int gk, int x, int y, int z, List<Hop> hops)
	{
	}
	
	/** Consumable/material bought from NPC merchants (kb\supplies.json). */
	public record Supply(int itemId, String name, int price, List<Integer> sellers)
	{
	}
	
	/**
	 * Trade good from kb\trade.json: cls = material / part / recipe / crystal / gem / ore; top = needed for a top B-S item;
	 * products = gear it is used for (parts, recipes); zones = [zone id, drop+spoil weight] where it can be farmed.
	 */
	public record Good(int id, String name, String cls, int value, boolean top, List<Integer> products, List<int[]> zones)
	{
	}

	/**
	 * 14.12 (owner): a monster to farm a trade good from (kb\trade.json key "mobs", best yield first): the hunting zone, the npc, its level,
	 * drop or spoil, the expected items per 100 kills (percent, as kb\item_sources.json "eff") and how many of that npc the zone spawns.
	 */
	public record FarmMob(int zoneId, int npcId, int level, boolean spoil, double chance, int count)
	{
	}
	
	private static volatile List<Zone> _zones = List.of();
	private static volatile Map<Integer, Zone> _zoneById = Map.of();
	/** Monsters with a spoil list (hunting_zones.json mobs "spoil": true): a spoiler prefers them. */
	private static volatile java.util.Set<Integer> _spoilable = java.util.Set.of();
	private static volatile Map<Integer, Double> _zoneAdena = Map.of(); // Zone id -> adena earned per kill at server rates.
	private static volatile Map<Integer, Good> _goods = Map.of();
	/** 14.12: trade good id -> its farm monsters (kb\trade.json "mobs"); a good without the key is absent. */
	private static volatile Map<Integer, List<FarmMob>> _farmMobs = Map.of();
	private static volatile java.util.Set<Integer> _topGear = java.util.Set.of();
	/** Core 16.11c: market prices of an x25 server (kb/market_prices.json, gen_market_prices.py): item id -> {low, mid, high}. */
	private static volatile Map<Integer, long[]> _market = Map.of();
	/** Core 16.11b: armor pieces of the top sets of a grade gear.json does not mark (C) - see {@link #loadTopSets}. */
	private static volatile java.util.Set<Integer> _topSetPieces = java.util.Set.of();
	/** Core 16.11b: the dearest sets of each kind (heavy / light / robe) that count as the top sets of their grade. */
	static final int TOP_SETS_PER_KIND = 2;
	private static volatile Map<Integer, Recipe> _recipes = Map.of();
	private static volatile List<Crafter> _crafters = List.of();
	private static volatile Map<Integer, Gear> _gear = Map.of();
	/** Core 07.11: gear stats from gear.json (kb_class_gear.py): [P.Atk, M.Atk, P.Def, M.Def, attack speed]. */
	private static volatile Map<Integer, int[]> _gearStats = Map.of();
	/** Core 07.11: class gear plan (kb\class_gear.json): class id -> role, role -> spec, role -> grade -> plan. */
	private static volatile Map<Integer, String> _classRole = Map.of();
	private static volatile Map<String, RoleSpec> _roles = Map.of();
	private static volatile Map<String, Map<Integer, GearPlan>> _plans = Map.of();
	/** Names of pet / monster items an old gear.json may still list (the generator drops them since 07.11). */
	private static final java.util.regex.Pattern PET_GEAR = java.util.regex.Pattern.compile("^(Monster Only|For NPC)|Canine$|^Wolf's |^Hatchling's |Panzer Coat$");
	private static volatile List<Town> _towns = List.of();
	private static volatile Map<Integer, Supply> _supplies = Map.of();
	private static volatile boolean _loaded;
	
	/**
	 * Core 07.11b: how strong the aggressive monsters of a zone are, for the walking danger (AiRoutes.setDanger): the level that
	 * a fifth of them reach or exceed; 0 if the zone has fewer than {@value #AGGRO_MIN} aggressive ones.
	 */
	static int aggroLevel(List<int[]> aggressive, int total)
	{
		if (total < AGGRO_MIN)
		{
			return 0;
		}
		aggressive.sort((a, b) -> Integer.compare(b[0], a[0]));
		int seen = 0;
		for (int[] m : aggressive)
		{
			seen += m[1];
			if ((seen * 5) >= total)
			{
				return m[0];
			}
		}
		return 0;
	}

	private static final int AGGRO_MIN = 3;
	/** Zone id -> level of its aggressive monsters (Core 07.11b), kept for {@link #reloadRoutes}. */
	private static volatile Map<Integer, Integer> _zoneAggro = Map.of();

	/**
	 * U4 (map editor): the road graph again - kb\routes.json plus data\aibots\route_edits.json - and its danger, without the rest of
	 * the KB. The bots' cached walking fields and journeys are dropped by AiRoutes.load.
	 */
	public static synchronized void reloadRoutes()
	{
		AiRoutes.load(readKb("routes.json"));
		AiRoutes.setDanger(_zoneAggro);
		AiGoalRoads.reanchor(); // E10: the goal roads' anchors found again in the new graph (after its edits and walls).
	}

	/** Loads the KB parts used at runtime. Safe to call again (reload). */
	public static synchronized void loadKb()
	{
		_loaded = true;
		AiRoutes.load(readKb("routes.json"));
		AiGoalRoads.load(); // E10: kb\goal_roads.json + data\aibots\goal_roads_found.json, anchored to the graph just loaded.
		Object root = readKb("hunting_zones.json");
		if (root != null)
		{
			final List<Zone> zones = new ArrayList<>();
			final java.util.Set<Integer> spoilable = new java.util.HashSet<>();
			final Map<Integer, Double> zoneAdena = new HashMap<>();
			final Map<Integer, Integer> zoneAggro = new HashMap<>();
			final Map<Integer, Integer> zoneMobs = new HashMap<>(); // ADR-0109: for AiPopular, as the next one.
			final Map<Integer, Double> zoneAggroShare = new HashMap<>();
			final Map<Integer, String> dungeons = new HashMap<>();
			for (Object z : getList(root, "zones"))
			{
				final List<?> center = getList(z, "center");
				if (center.size() < 3)
				{
					continue;
				}
				// Server rates C5: adena x8; drop x~5 sold to NPC at half price ~ x1.5 of the KB value.
				zoneAdena.put(getInt(z, "id"), (getDouble(z, "adena_per_kill") * 8) + (getDouble(z, "drop_value_per_kill") * 1.5));
				zoneMobs.put(getInt(z, "id"), getInt(z, "mob_total"));
				zoneAggroShare.put(getInt(z, "id"), getDouble(z, "aggro_share"));
				for (Object src : getList(z, "src"))
				{
					// Core 19.11b: a zone inside a necropolis / catacomb of the Seven Signs (entered through the guides, AiSigns).
					final String file = String.valueOf(src);
					if (file.contains("spawns/Catacombs/"))
					{
						dungeons.put(getInt(z, "id"), file.substring(file.lastIndexOf('/') + 1).replace(".xml", ""));
					}
				}
				zones.add(new Zone(getInt(z, "id"), getString(z, "name", "?"), ((Double) center.get(0)).intValue(), ((Double) center.get(1)).intValue(), ((Double) center.get(2)).intValue(), getInt(z, "radius"), getInt(z, "lvl_min"), getInt(z, "lvl_max"), getInt(z, "lvl_median"), getDouble(z, "aggro_share"), getDouble(z, "exp_per_kill"), getString(z, "region", ""), AiRoutes.spots(getInt(z, "id"))));
					final List<int[]> aggressive = new ArrayList<>(); // [level, count]
					int aggressiveCount = 0;
					for (Object m : getList(z, "mobs"))
					{
						if (getBoolean(m, "spoil", false))
						{
							spoilable.add(getInt(m, "id"));
						}
						if (getBoolean(m, "aggro", false) && (getInt(m, "count") > 0))
						{
							aggressive.add(new int[]
							{
								getInt(m, "level"),
								getInt(m, "count")
							});
							aggressiveCount += getInt(m, "count");
						}
					}
					final int aggroLevel = aggroLevel(aggressive, aggressiveCount);
					if (aggroLevel > 0)
					{
						zoneAggro.put(getInt(z, "id"), aggroLevel);
					}
			}
			AiRoutes.setDanger(zoneAggro); // Core 07.11b: danger-aware walking (after routes.json, which is loaded first).
			_zoneAggro = Collections.unmodifiableMap(zoneAggro);
			_zones = Collections.unmodifiableList(zones);
			final Map<Integer, Zone> byId = new HashMap<>();
			for (Zone z : zones)
			{
				byId.put(z.id(), z);
			}
			_zoneById = Collections.unmodifiableMap(byId);
			_spoilable = Collections.unmodifiableSet(spoilable);
			_zoneAdena = Collections.unmodifiableMap(zoneAdena);
			_zoneDungeon = Collections.unmodifiableMap(dungeons);
			AiPopular.loadFat(readKb("fat_zones.json"), zoneAggroShare); // ADR-0109.
			AiFatMobs.load(readKb("fat_mobs.json"), root); // ADR-0116.
			AiPopular.load(Files.exists(KB_DIR.resolve("popular_places.json")) ? readKb("popular_places.json") : null, zoneMobs); // Owner 27.12: the list is optional - no file, no popular places and no warning.
		}
		AiQuestPlan.loadPlan(readKb("quest_plan.json")); // R3
		root = readKb("crafting.json");
		if (root != null)
		{
			final Map<Integer, Recipe> recipes = new HashMap<>();
			if (get(root, "recipes") instanceof Map<?, ?> map)
			{
				for (Map.Entry<?, ?> e : map.entrySet())
				{
					final Object r = e.getValue();
					final List<?> ing = getList(r, "ing");
					final int[][] ingredients = new int[ing.size()][];
					for (int i = 0; i < ing.size(); i++)
					{
						final List<?> pair = (List<?>) ing.get(i);
						ingredients[i] = new int[]
						{
							((Double) pair.get(0)).intValue(),
							((Double) pair.get(1)).intValue()
						};
					}
					final List<String> names = new ArrayList<>();
					for (Object n : getList(r, "ingNames"))
					{
						names.add(String.valueOf(n));
					}
					final int id = Integer.parseInt(String.valueOf(e.getKey()));
					recipes.put(id, new Recipe(id, getInt(r, "prod"), getInt(r, "cnt"), getString(r, "name", "?"), grade(getString(r, "grade", "NONE")), getInt(r, "rate"), getInt(r, "recipeItem"), ingredients, names, getInt(r, "fee")));
				}
			}
			final List<Crafter> crafters = new ArrayList<>();
			for (Object c : getList(root, "crafters"))
			{
				final List<String> titles = new ArrayList<>();
				final List<List<Integer>> pages = new ArrayList<>();
				for (Object page : getList(c, "pages"))
				{
					titles.add(getString(page, "title", "?"));
					final List<Integer> ids = new ArrayList<>();
					for (Object id : getList(page, "recipes"))
					{
						ids.add(((Double) id).intValue());
					}
					pages.add(ids);
				}
				crafters.add(new Crafter(getInt(c, "npc"), getString(c, "name", "?"), getString(c, "title", "?"), getString(c, "category", ""), titles, pages));
			}
			_recipes = Collections.unmodifiableMap(recipes);
			_crafters = Collections.unmodifiableList(crafters);
		}
		root = readKb("gear.json");
		if (root != null)
		{
			final Map<Integer, Gear> gear = new HashMap<>();
			final Map<Integer, int[]> stats = new HashMap<>();
			final java.util.Set<Integer> top = new java.util.HashSet<>();
			for (Object g : getList(root, "items"))
			{
				final List<Integer> rec = new ArrayList<>();
				for (Object r : getList(g, "craft"))
				{
					rec.add(((Double) r).intValue());
				}
				if (getBoolean(g, "top", false))
				{
					top.add(getInt(g, "id"));
				}
				if (getBoolean(g, "pet", false) || PET_GEAR.matcher(getString(g, "name", "")).find())
				{
					continue; // Core 07.11: pet weapons / armor ("Only for wolves...") and monster items are never a bot's gear.
				}
				gear.put(getInt(g, "id"), new Gear(getInt(g, "id"), getString(g, "name", "?"), grade(getString(g, "grade", "NONE")), getString(g, "slot", ""), getBoolean(g, "full", false), getString(g, "kind", ""), getString(g, "atype", ""), getInt(g, "price"), getBoolean(g, "gm", false), rec, getBoolean(g, "sealed", false), getInt(g, "coupon"), getInt(g, "temp")));
				stats.put(getInt(g, "id"), new int[]
				{
					getInt(g, "patk"),
					getInt(g, "matk"),
					getInt(g, "pdef"),
					getInt(g, "mdef"),
					getInt(g, "spd")
				});
			}
			_gear = Collections.unmodifiableMap(gear);
			_gearStats = Collections.unmodifiableMap(stats);
			_topGear = Collections.unmodifiableSet(top);
			loadTopSets(top);
		}
		loadClassGear();
		loadSmith(); // Core 14.11
		loadCraftQuests(); // Core 14.11
		root = readKb("travel.json");
		if (root != null)
		{
			final List<Town> towns = new ArrayList<>();
			for (Object t : getList(root, "towns"))
			{
				final List<Hop> hops = new ArrayList<>();
				for (Object h : getList(t, "edges"))
				{
					hops.add(new Hop(getString(h, "name", "?"), getInt(h, "x"), getInt(h, "y"), getInt(h, "z"), getInt(h, "fee"), getInt(h, "to")));
				}
				towns.add(new Town(getInt(t, "gk"), getInt(t, "x"), getInt(t, "y"), getInt(t, "z"), hops));
			}
			_towns = Collections.unmodifiableList(towns);
			AiRoutes.townsChanged(); // ADR-0054: a cached walking field keeps its costs to the towns.
		}
		AiJourney.load(readKb("teleports.json")); // R5-W: every teleporter a player may use (after the towns: the fallback uses them).
		loadRouteLinks(KB_DIR.resolve("route_links.json")); // 11.12 (owner quiz 11.12c): the NPC entrances over the built-in ones.
		AiSkills.load(); // R5-S: the action cards (kb\actions.json) and the learned skills.
		root = readKb("supplies.json");
		if ((root != null) && (get(root, "items") instanceof Map<?, ?> map))
		{
			final Map<Integer, Supply> supplies = new HashMap<>();
			for (Map.Entry<?, ?> e : map.entrySet())
			{
				final List<Integer> sellers = new ArrayList<>();
				for (Object s : getList(e.getValue(), "sellers"))
				{
					sellers.add(((Double) s).intValue());
				}
				final int id = Integer.parseInt(String.valueOf(e.getKey()));
				supplies.put(id, new Supply(id, getString(e.getValue(), "name", "?"), getInt(e.getValue(), "price"), sellers));
			}
			_supplies = Collections.unmodifiableMap(supplies);
		}
		root = readKb("trade.json");
		if ((root != null) && (get(root, "items") instanceof Map<?, ?> map))
		{
			final Map<Integer, Good> goods = new HashMap<>();
			final Map<Integer, List<FarmMob>> farmMobs = new HashMap<>();
			for (Map.Entry<?, ?> e : map.entrySet())
			{
				final Object g = e.getValue();
				final List<Integer> products = new ArrayList<>();
				for (Object pr : getList(g, "products"))
				{
					products.add(((Double) pr).intValue());
				}
				final List<int[]> zones = new ArrayList<>();
				for (Object z : getList(g, "zones"))
				{
					final List<?> pair = (List<?>) z;
					zones.add(new int[]
					{
						((Double) pair.get(0)).intValue(),
						(int) Math.round(((Double) pair.get(1)) * 100)
					});
				}
				final int id = Integer.parseInt(String.valueOf(e.getKey()));
				goods.put(id, new Good(id, getString(g, "name", "?"), getString(g, "cls", ""), getInt(g, "value"), getBoolean(g, "top", false), products, zones));
				final List<FarmMob> mobs = farmMobsOf(getList(g, "mobs"));
				if (!mobs.isEmpty())
				{
					farmMobs.put(id, mobs);
				}
			}
			_goods = Collections.unmodifiableMap(goods);
			_farmMobs = Collections.unmodifiableMap(farmMobs);
		}
		loadMarketPrices();
		AiTactics.load(); // Core 19.11: kb\class_combat.json - the combat profiles of the classes.
		AiSignsTrade.load(); // Core 19.11b: the Mammon / priest multisells (data/multisell).
		AiCrystal.load(); // ADR-0101, ADR-0103: the owner's list data\aibots\crystals.json (what the bots break by themselves).
		LOGGER.info("AiData: KB loaded - " + AiRoutes.describe() + ", " + _goods.size() + " trade goods, " + _zones.size() + " hunting zones, " + _recipes.size() + " recipes / " + _crafters.size() + " crafters, " + _gear.size() + " gear items, " + _towns.size() + " gatekeepers, " + _supplies.size() + " supplies.");
	}
	
	/**
	 * Core 07.11 (user: "mages buy magic gear, fighters fighter gear, by class and profession"): a role of kb\class_gear.json -
	 * weapon kinds (best first), the stat a weapon is judged by ("patk" / "matk"), body armor type, shield.
	 */
	public record RoleSpec(String name, List<String> weapons, String stat, String armor, boolean shield)
	{
		public boolean mage()
		{
			return "matk".equals(stat);
		}
	}

	/**
	 * The plan of a role for one grade: weapons (best first), the parts of the 1st and 2nd preferred armor set, jewels and shields
	 * (best first).
	 */
	public record GearPlan(List<Integer> weapons, java.util.Set<Integer> set1, String set1Name, java.util.Set<Integer> set2, String set2Name, List<Integer> jewels, List<Integer> shields)
	{
	}

	/** Core 07.11d: an exchange coupon (class_gear.json "coupons"): the NPCs whose multisell takes it and what it buys. */
	public record Coupon(int id, String name, java.util.Set<Integer> npcs, List<Integer> products)
	{
	}

	/**
	 * Core 07.11d: an NPC script that gives a coupon (class_gear.json "coupon_givers", from the datapack: Miss Queen) - the event to
	 * call, the coupon, the class tier and levels it is for, the quest variable that marks it as taken.
	 */
	public record CouponGiver(int npc, String script, String event, int coupon, int count, int tier, int min, int max, String var)
	{
	}

	private static volatile Map<Integer, Coupon> _coupons = Map.of();
	private static volatile List<CouponGiver> _couponGivers = List.of();
	/** class tier after the change (1, 2) -> [coupon id, count] the village masters give (class_gear.json "class_change_coupons"). */
	private static volatile Map<Integer, int[]> _classChangeCoupons = Map.of();

	public static Coupon getCoupon(int id)
	{
		return _coupons.get(id);
	}

	// ---------------------------------------------------------------- Core 14.11: blacksmith exchanges, soul crystals, resource quests

	/** A blacksmith's special ability: weapon + soul crystal + gemstones + adena -> {@code product} (kb\special_abilities.json bestow). */
	public record Bestow(int weapon, int crystal, int gem, int gems, int adena, int product, String sa, int grade, boolean mammon, java.util.Set<Integer> npcs)
	{
	}

	/** A crafted Sealed glove / boot -> the piece of one armor type at a town blacksmith, free (multisell 1002). */
	public record Unseal(int sealed, int to, String atype, String slot, java.util.Set<Integer> npcs)
	{
	}

	/** A soul crystal of the GM shop page (colour red / green / blue, stage 0 - 13, GM shop price). */
	public record Crystal(int id, String name, String color, int stage, int price)
	{
	}

	/** One reward of a resource quest: the dialog link, the item and count, the quest items it costs, adena, chance (random mode). */
	public record QuestOption(String event, int item, int count, int cost, int adena, double chance)
	{
	}

	/**
	 * A repeatable quest paying in crafting resources (kb\craft_quests.json): {@code need} of the quest item {@code collect} buy one
	 * reward; mode "choice" (one option per turn-in), "exchange" (any number while the items last), "random" (one random option).
	 */
	public record CraftQuest(int id, int collect, int need, String mode, List<QuestOption> options, int npc)
	{
	}

	/** ADR-1010: the chapters of one work - a full set of them buys one of the recipes (Q376, Q377). */
	public record BookSet(List<Integer> items, List<Integer> recipes)
	{
	}

	/**
	 * ADR-1010: what a resource quest needs besides the plan of the journal (kb\craft_quests.json).
	 * @param minutes of hunting for one reward, 0 - as the plan says
	 * @param takes the item the start NPC asks for, 0 - none
	 * @param keys items that open the next cond of the journal: with one of them in the bag the plan's step goes first
	 * @param shared the script gives the item to a random member of the party who has the quest
	 * @param zone the hunting zone of a pack, 0 - the quest is done alone
	 * @param items {item, count} of the hunt; empty - the plan has the hunt
	 * @param of item -> its monsters, when they differ
	 */
	public record RecipeQuest(int id, double minutes, int takes, java.util.Set<Integer> keys, boolean shared, int zone, List<BookSet> sets, List<int[]> items, Map<Integer, java.util.Set<Integer>> of, java.util.Set<Integer> mobs, int[][] spots, int mobMax)
	{
	}

	private static volatile Map<Integer, RecipeQuest> _recipeQuests = Map.of();

	/** ADR-1010: the hunt, the chapters and the pack's place of a resource quest, or {@code null}. */
	public static RecipeQuest getRecipeQuest(int questId)
	{
		ensureLoaded();
		return _recipeQuests.get(questId);
	}

	public static java.util.Collection<RecipeQuest> getRecipeQuests()
	{
		ensureLoaded();
		return _recipeQuests.values();
	}

	private static RecipeQuest recipeQuest(Object q)
	{
		final Object hunt = q instanceof Map<?, ?> m ? m.get("hunt") : null;
		final List<BookSet> sets = new ArrayList<>();
		for (Object s : getList(q, "sets"))
		{
			sets.add(new BookSet(List.copyOf(idList(getList(s, "items"))), List.copyOf(idList(getList(s, "recipes")))));
		}
		final List<int[]> items = new ArrayList<>();
		final Map<Integer, java.util.Set<Integer>> of = new HashMap<>();
		final List<int[]> spots = new ArrayList<>();
		if (hunt != null)
		{
			getList(hunt, "items").forEach(i -> items.add(idList((List<?>) i).stream().mapToInt(Integer::intValue).toArray()));
			getList(hunt, "spots").forEach(i -> spots.add(idList((List<?>) i).stream().mapToInt(Integer::intValue).toArray()));
			if (((Map<?, ?>) hunt).get("of") instanceof Map<?, ?> by)
			{
				by.forEach((k, v) -> of.put(Integer.valueOf(String.valueOf(k)), ids((List<?>) v)));
			}
		}
		final List<Integer> levels = hunt == null ? List.of() : idList(getList(hunt, "levels"));
		return new RecipeQuest(getInt(q, "id"), getDouble(q, "minutes"), getInt(q, "takes"), ids(getList(q, "keys")), getBoolean(q, "shared", false), getInt(q, "zone"), List.copyOf(sets), List.copyOf(items), Map.copyOf(of), hunt == null ? java.util.Set.of() : ids(getList(hunt, "mobs")), spots.toArray(new int[0][]), levels.size() < 2 ? 0 : levels.get(1));
	}

	private static volatile Map<Integer, List<Bestow>> _bestowByWeapon = Map.of();
	private static volatile Map<Integer, Bestow> _bestowByProduct = Map.of();
	private static volatile Map<Integer, Unseal> _unsealTo = Map.of();
	private static volatile Map<Integer, List<Unseal>> _unsealFrom = Map.of();
	private static volatile Map<Integer, Crystal> _crystals = Map.of();
	private static volatile Map<Integer, CraftQuest> _craftQuests = Map.of();
	/** Core 28.11b: the town blacksmiths (the NPCs of the special abilities of multisell 1005) - they also augment (common/augmentation_01.htm). */
	private static volatile java.util.Set<Integer> _townSmiths = java.util.Set.of();

	/** Core 28.11b: the town blacksmiths (augmentation), empty with an old KB. */
	public static java.util.Set<Integer> townSmiths()
	{
		return _townSmiths;
	}

	/** Core 14.11: the special abilities a blacksmith can put on this weapon (empty: none). */
	public static List<Bestow> bestowFor(int weaponId)
	{
		return _bestowByWeapon.getOrDefault(weaponId, List.of());
	}

	/** Core 14.11: the exchange that makes this weapon with a special ability, or {@code null}. */
	public static Bestow bestowOf(int productId)
	{
		return _bestowByProduct.get(productId);
	}

	/** Core 14.11: the exchange that makes this glove / boot of an armor type from a crafted Sealed one, or {@code null}. */
	public static Unseal unsealTo(int itemId)
	{
		return _unsealTo.get(itemId);
	}

	/** Core 14.11: the pieces of every armor type a Sealed glove / boot can become (empty: not a sealed piece). */
	public static List<Unseal> unsealFrom(int sealedId)
	{
		return _unsealFrom.getOrDefault(sealedId, List.of());
	}

	/** Core 14.11: the GM shop's soul crystal, or {@code null}. */
	public static Crystal getCrystal(int id)
	{
		return _crystals.get(id);
	}

	/** Core 14.11: resource quest by id, or {@code null}. */
	public static CraftQuest getCraftQuest(int questId)
	{
		return _craftQuests.get(questId);
	}

	public static java.util.Collection<CraftQuest> getCraftQuests()
	{
		return _craftQuests.values();
	}

	private static void loadSmith()
	{
		final Object root = readKb("special_abilities.json");
		if (root == null)
		{
			return; // Old KB: no special abilities, no unsealing.
		}
		final Map<Integer, List<Bestow>> byWeapon = new HashMap<>();
		final Map<Integer, Bestow> byProduct = new HashMap<>();
		final java.util.Set<Integer> smiths = new java.util.HashSet<>();
		for (Object b : getList(root, "bestow"))
		{
			final Bestow x = new Bestow(getInt(b, "weapon"), getInt(b, "crystal"), getInt(b, "gem"), getInt(b, "gems"), getInt(b, "adena"), getInt(b, "product"), getString(b, "sa", "?"), grade(getString(b, "grade", "NONE")), getBoolean(b, "mammon", false), ids(getList(b, "npcs")));
			byWeapon.computeIfAbsent(x.weapon(), k -> new ArrayList<>()).add(x);
			byProduct.put(x.product(), x);
			if (!x.mammon())
			{
				smiths.addAll(x.npcs());
			}
		}
		final Map<Integer, Unseal> to = new HashMap<>();
		final Map<Integer, List<Unseal>> from = new HashMap<>();
		for (Object u : getList(root, "unseal"))
		{
			final Unseal x = new Unseal(getInt(u, "sealed"), getInt(u, "to"), getString(u, "atype", ""), getString(u, "slot", ""), ids(getList(u, "npcs")));
			to.put(x.to(), x);
			from.computeIfAbsent(x.sealed(), k -> new ArrayList<>()).add(x);
		}
		final Map<Integer, Crystal> crystals = new HashMap<>();
		for (Object c : getList(root, "crystals"))
		{
			crystals.put(getInt(c, "id"), new Crystal(getInt(c, "id"), getString(c, "name", "?"), getString(c, "color", ""), getInt(c, "stage"), getInt(c, "price")));
		}
		_bestowByWeapon = Collections.unmodifiableMap(byWeapon);
		_bestowByProduct = Collections.unmodifiableMap(byProduct);
		_unsealTo = Collections.unmodifiableMap(to);
		_unsealFrom = Collections.unmodifiableMap(from);
		_crystals = Collections.unmodifiableMap(crystals);
		_townSmiths = java.util.Set.copyOf(smiths);
		LOGGER.info("AiData: blacksmith - " + byProduct.size() + " special abilities on " + byWeapon.size() + " weapons, " + to.size() + " unsealed pieces, " + crystals.size() + " soul crystals in the GM shop.");
	}

	private static void loadCraftQuests()
	{
		final Object root = readKb("craft_quests.json");
		if (root == null)
		{
			return;
		}
		final Map<Integer, CraftQuest> quests = new HashMap<>();
		final Map<Integer, RecipeQuest> hunts = new HashMap<>();
		for (Object q : getList(root, "quests"))
		{
			hunts.put(getInt(q, "id"), recipeQuest(q)); // ADR-1010.
			final List<QuestOption> options = new ArrayList<>();
			for (Object o : getList(q, "options"))
			{
				options.add(new QuestOption(getString(o, "event", ""), getInt(o, "item"), getInt(o, "count"), getInt(o, "cost"), getInt(o, "adena"), getDouble(o, "chance")));
			}
			quests.put(getInt(q, "id"), new CraftQuest(getInt(q, "id"), getInt(q, "collect"), getInt(q, "need"), getString(q, "mode", "choice"), List.copyOf(options), getInt(q, "npc")));
		}
		_craftQuests = Collections.unmodifiableMap(quests);
		_recipeQuests = Collections.unmodifiableMap(hunts);
		LOGGER.info("AiData: " + quests.size() + " resource quests " + quests.keySet() + ".");
	}

	public static java.util.Collection<Coupon> getCoupons()
	{
		return _coupons.values();
	}

	public static List<CouponGiver> getCouponGivers()
	{
		return _couponGivers;
	}

	/** @return [coupon id, count] given with the class change to {@code newTier} (1 = 1st profession, 2 = 2nd), or {@code null} */
	public static int[] classChangeCoupons(int newTier)
	{
		return _classChangeCoupons.get(newTier);
	}

	private static void loadCoupons(Object root)
	{
		final Map<Integer, Coupon> coupons = new HashMap<>();
		if (get(root, "coupons") instanceof Map<?, ?> cmap)
		{
			for (Map.Entry<?, ?> e : cmap.entrySet())
			{
				final int id = Integer.parseInt(String.valueOf(e.getKey()));
				coupons.put(id, new Coupon(id, getString(e.getValue(), "name", "?"), ids(getList(e.getValue(), "npcs")), List.copyOf(idList(getList(e.getValue(), "products")))));
			}
		}
		final Map<Integer, int[]> change = new HashMap<>();
		if (get(root, "class_change_coupons") instanceof Map<?, ?> chmap)
		{
			for (Map.Entry<?, ?> e : chmap.entrySet())
			{
				final List<Integer> v = idList((List<?>) e.getValue());
				if (v.size() >= 2)
				{
					change.put(Integer.parseInt(String.valueOf(e.getKey())), new int[]
					{
						v.get(0),
						v.get(1)
					});
				}
			}
		}
		final List<CouponGiver> givers = new ArrayList<>();
		for (Object g : getList(root, "coupon_givers"))
		{
			givers.add(new CouponGiver(getInt(g, "npc"), getString(g, "script", ""), getString(g, "event", ""), getInt(g, "coupon"), getInt(g, "count"), getInt(g, "tier"), getInt(g, "min"), getInt(g, "max"), getString(g, "var", "")));
		}
		_coupons = Collections.unmodifiableMap(coupons);
		_classChangeCoupons = Collections.unmodifiableMap(change);
		_couponGivers = List.copyOf(givers);
	}

	private static void loadClassGear()
	{
		final Object root = readKb("class_gear.json");
		if (root == null)
		{
			AiOutfit.reset(); // Core 08.12: no class table either.
			return; // Old KB: AiBrain falls back to its built-in profiles.
		}
		final Map<String, RoleSpec> roles = new HashMap<>();
		if (get(root, "roles") instanceof Map<?, ?> rmap)
		{
			for (Map.Entry<?, ?> e : rmap.entrySet())
			{
				final List<String> kinds = new ArrayList<>();
				for (Object k : getList(e.getValue(), "weapons"))
				{
					kinds.add(String.valueOf(k));
				}
				roles.put(String.valueOf(e.getKey()), new RoleSpec(String.valueOf(e.getKey()), List.copyOf(kinds), getString(e.getValue(), "stat", "patk"), getString(e.getValue(), "armor", ""), getBoolean(e.getValue(), "shield", false)));
			}
		}
		final Map<Integer, String> classes = new HashMap<>();
		if (get(root, "classes") instanceof Map<?, ?> cmap)
		{
			for (Map.Entry<?, ?> e : cmap.entrySet())
			{
				try
				{
					classes.put(Integer.parseInt(String.valueOf(e.getKey())), String.valueOf(e.getValue()));
				}
				catch (NumberFormatException ex)
				{
					// Not a class id.
				}
			}
		}
		final Map<String, Map<Integer, GearPlan>> plans = new HashMap<>();
		if (get(root, "plan") instanceof Map<?, ?> pmap)
		{
			for (Map.Entry<?, ?> e : pmap.entrySet())
			{
				final Map<Integer, GearPlan> byGrade = new HashMap<>();
				if (e.getValue() instanceof Map<?, ?> gmap)
				{
					for (Map.Entry<?, ?> ge : gmap.entrySet())
					{
						final int grade = grade(String.valueOf(ge.getKey()));
						final Object pl = ge.getValue();
						final List<?> sets = getList(pl, "sets");
						final java.util.Set<Integer> s1 = sets.size() > 0 ? ids(getList(sets.get(0), "parts")) : java.util.Set.of();
						final java.util.Set<Integer> s2 = sets.size() > 1 ? ids(getList(sets.get(1), "parts")) : java.util.Set.of();
						final List<Integer> jewels = new ArrayList<>();
						if (get(pl, "jewels") instanceof Map<?, ?> jm)
						{
							for (Object lst : jm.values())
							{
								jewels.addAll(ids((List<?>) lst));
							}
						}
						byGrade.put(grade, new GearPlan(List.copyOf(idList(getList(pl, "weapons"))), s1, sets.size() > 0 ? getString(sets.get(0), "name", "") : "", s2, sets.size() > 1 ? getString(sets.get(1), "name", "") : "", List.copyOf(jewels), List.copyOf(idList(getList(pl, "shields")))));
					}
				}
				plans.put(String.valueOf(e.getKey()), Collections.unmodifiableMap(byGrade));
			}
		}
		_roles = Collections.unmodifiableMap(roles);
		_classRole = Collections.unmodifiableMap(classes);
		_plans = Collections.unmodifiableMap(plans);
		loadCoupons(root);
		LOGGER.info("AiData: class gear plan - " + roles.size() + " roles, " + classes.size() + " classes, " + _coupons.size() + " coupons, " + _couponGivers.size() + " coupon givers.");
		AiOutfit.load(root); // Core 08.12: the class table of the same file (//aibot reload reads it again).
	}

	private static List<Integer> idList(List<?> list)
	{
		final List<Integer> out = new ArrayList<>();
		for (Object o : list)
		{
			if (o instanceof Double d)
			{
				out.add(d.intValue());
			}
		}
		return out;
	}

	private static java.util.Set<Integer> ids(List<?> list)
	{
		return java.util.Set.copyOf(idList(list));
	}

	/** @return [P.Atk, M.Atk, P.Def, M.Def, attack speed] of a gear item (zeros when the KB has no stats) */
	public static int[] gearStats(int itemId)
	{
		ensureLoaded();
		final int[] s = _gearStats.get(itemId);
		return s == null ? new int[5] : s;
	}

	/** @return the role (kb\class_gear.json) of a class id, or {@code null} */
	public static String roleOfClass(int classId)
	{
		ensureLoaded();
		return _classRole.get(classId);
	}

	public static RoleSpec roleSpec(String role)
	{
		ensureLoaded();
		return role == null ? null : _roles.get(role);
	}

	/** @return the plan of a role for a grade (0 = No grade .. 5 = S), or {@code null} */
	public static GearPlan gearPlan(String role, int grade)
	{
		ensureLoaded();
		final Map<Integer, GearPlan> byGrade = role == null ? null : _plans.get(role);
		return byGrade == null ? null : byGrade.get(grade);
	}

	static Object readKb(String fileName)
	{
		final Path file = KB_DIR.resolve(fileName);
		if (!Files.exists(file))
		{
			LOGGER.warning("AiData: " + file.toAbsolutePath() + " not found (run setup\\09 or 10).");
			return null;
		}
		try
		{
			return parseJson(Files.readString(file, StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiData: cannot load " + file, e);
			return null;
		}
	}
	
	/**
	 * 11.12 (owner quiz 11.12c): kb\route_links.json (hand-written, {@code "format": 1}) to AiJourney over its built-in entrances. No file -
	 * quietly the built-in ones only; unreadable / not JSON - one warning, the built-in ones only.
	 */
	static void loadRouteLinks(Path file)
	{
		if (!Files.exists(file))
		{
			AiJourney.loadLinks(null, file.toString());
			return;
		}
		Object root = null;
		try
		{
			root = parseJson(Files.readString(file, StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.warning("AiData: " + file.toAbsolutePath() + " is not readable JSON (" + e.getMessage() + ") - no entrances read from it.");
		}
		AiJourney.loadLinks(root, file.toString());
	}

	private static void ensureLoaded()
	{
		if (!_loaded)
		{
			loadKb(); // Datapack scripts may start before AiBotManager.init.
		}
	}
	
	/** @return 0 (no grade) .. 5 (S) */
	public static int grade(String name)
	{
		final int i = GRADES.indexOf(name);
		return i < 0 ? 0 : i;
	}
	
	/** Core 19.11b: zone id -> the datapack spawn file of its Seven Signs dungeon ("NecropolisOfWorship"). */
	private static volatile Map<Integer, String> _zoneDungeon = Map.of();

	/** Core 19.11b: the Seven Signs dungeon of a hunting zone (spawn file name), or {@code null}. */
	static String dungeonOf(int zoneId)
	{
		return _zoneDungeon.get(zoneId);
	}

	/** Core 19.11b: the hunting zones inside the necropolises / catacombs. */
	static java.util.Set<Integer> dungeonZones()
	{
		return _zoneDungeon.keySet();
	}

	public static List<Zone> getZones()
	{
		ensureLoaded();
		return _zones;
	}
	
	/** @return {@code true} if the monster has a spoil list (Sweeper gets something from it) */
	/** @return adena earned per kill in the zone at server rates (adena x8 + drop sold), 0 if unknown */
	public static double zoneAdenaPerKill(int zoneId)
	{
		return _zoneAdena.getOrDefault(zoneId, 0.0);
	}
	
	public static boolean isSpoilable(int npcId)
	{
		ensureLoaded();
		return _spoilable.contains(npcId);
	}
	
	public static Recipe getRecipe(int id)
	{
		ensureLoaded();
		return _recipes.get(id);
	}
	
	public static List<Crafter> getCrafters()
	{
		ensureLoaded();
		return _crafters;
	}
	
	public static Crafter getCrafter(int npcId)
	{
		for (Crafter c : getCrafters())
		{
			if (c.npcId() == npcId)
			{
				return c;
			}
		}
		return null;
	}
	
	public static Gear getGear(int itemId)
	{
		ensureLoaded();
		return _gear.get(itemId);
	}
	
	public static java.util.Collection<Gear> getAllGear()
	{
		ensureLoaded();
		return _gear.values();
	}
	
	public static List<Town> getTowns()
	{
		ensureLoaded();
		return _towns;
	}
	
	/** ADR-1011: the level of the aggressive monsters of a hunting zone ({@link #aggroLevel}), 0 - none or too few. */
	public static int zoneAggro(int zoneId)
	{
		ensureLoaded();
		return _zoneAggro.getOrDefault(zoneId, 0);
	}

	public static Zone getZone(int id)
	{
		ensureLoaded();
		return _zoneById.get(id);
	}
	
	public static Good getGood(int itemId)
	{
		ensureLoaded();
		return _goods.get(itemId);
	}

	/**
	 * 14.12 (owner): where a recipe / part / material drops or is spoiled - kb\trade.json "mobs", best yield (chance x count) first, at most 12.
	 * @return the farm monsters of the trade good, empty if it has none (or the KB has no "mobs" key)
	 */
	public static List<FarmMob> getFarmMobs(int itemId)
	{
		ensureLoaded();
		return _farmMobs.getOrDefault(itemId, List.of());
	}

	/** 14.12: the rows [zone, npc, level, "drop" | "spoil", eff, count] of a trade good's "mobs"; a malformed row is skipped. */
	private static List<FarmMob> farmMobsOf(List<?> rows)
	{
		final List<FarmMob> mobs = new ArrayList<>();
		for (Object row : rows)
		{
			if (!(row instanceof List<?> w) || (w.size() < 6) || !(w.get(0) instanceof Double zone) || !(w.get(1) instanceof Double npc) || !(w.get(2) instanceof Double level) || !(w.get(3) instanceof String how) || !(w.get(4) instanceof Double chance) || !(w.get(5) instanceof Double count))
			{
				continue;
			}
			if (!"drop".equals(how) && !"spoil".equals(how))
			{
				continue;
			}
			mobs.add(new FarmMob(zone.intValue(), npc.intValue(), level.intValue(), "spoil".equals(how), chance, count.intValue()));
		}
		return mobs.isEmpty() ? List.of() : Collections.unmodifiableList(mobs);
	}
	
	/** @return {@code true} if the item is one of the 2 best craftable items of its grade/slot/type (B-S) */
	public static boolean isTopGear(int itemId)
	{
		ensureLoaded();
		return _topGear.contains(itemId);
	}

	/**
	 * Core 16.11c (user 16.11 08:09: DC Robe 90-120kk, DC Gloves 70-110kk, Boots 15-20kk, Helmet 15-25kk, Arcana Mace 300-400kk / with SA ~750kk -
	 * "scale all the other prices from this"): the market price of C+ gear and of the parts / recipes of C+ gear, without enchant;
	 * {@code null} - not in the table (materials, No grade / D, quest items): the old prices stay.
	 * @return {low, mid, high} adena
	 */
	public static long[] getMarketPrice(int itemId)
	{
		ensureLoaded();
		return _market.get(itemId);
	}

	private static void loadMarketPrices()
	{
		final Object root = readKb("market_prices.json");
		if (!(get(root, "items") instanceof Map<?, ?> map))
		{
			LOGGER.warning("AiData: kb/market_prices.json missing - the market uses the reference prices (run kb\\tools\\gen_market_prices.py).");
			return;
		}
		final Map<Integer, long[]> out = new HashMap<>();
		for (Map.Entry<?, ?> e : map.entrySet())
		{
			final List<?> v = (List<?>) e.getValue();
			if (v.size() == 3)
			{
				out.put(Integer.parseInt(String.valueOf(e.getKey())), new long[]
				{
					((Double) v.get(0)).longValue(),
					((Double) v.get(1)).longValue(),
					((Double) v.get(2)).longValue()
				});
			}
		}
		_market = Collections.unmodifiableMap(out);
		LOGGER.info("AiData: market prices of " + out.size() + " items (kb/market_prices.json).");
	}

	/** Core 16.11b: a piece (armor, shield) of a top set of C grade ({@link #loadTopSets}) - never sold to a merchant (AiBrain.keptGear). */
	public static boolean isTopSetPiece(int itemId)
	{
		ensureLoaded();
		return _topSetPieces.contains(itemId);
	}

	/**
	 * Core 16.11b (user 16.11: "pieces of the top sets ... even from C grade"): gear.json marks top gear from B up. For a grade without a
	 * mark (C) the sets of armor_sets.json, completed by every armor piece of the grade whose name starts like the set ("Full Plate
	 * Helmet" -> "Full Plate ..."), are ranked by their pieces' reference price per kind (the set's kind; none - by the names: Tunic /
	 * Robe / Stockings - robe, Leather - light, else heavy); the {@value #TOP_SETS_PER_KIND} dearest of each kind are top. With the 16.11
	 * KB: heavy Full Plate, Composite; light Drake Leather, Theca Leather; robe Divine, Demon's.
	 */
	private static void loadTopSets(java.util.Set<Integer> markedTop)
	{
		final Object root = readKb("armor_sets.json");
		if ((root == null) || (_gear == null))
		{
			return;
		}
		final java.util.Set<Integer> markedGrades = new java.util.HashSet<>();
		for (int id : markedTop)
		{
			final Gear g = _gear.get(id);
			if (g != null)
			{
				markedGrades.add(g.grade());
			}
		}
		// grade -> kind -> prefix -> pieces
		final Map<Integer, Map<String, Map<String, java.util.Set<Integer>>>> sets = new HashMap<>();
		for (Object s : getList(root, "sets"))
		{
			final int grade = grade(getString(s, "grade", "NONE"));
			if ((grade < 2) || markedGrades.contains(grade))
			{
				continue; // No grade / D: sold as before; B+: gear.json "top".
			}
			final String name = getString(s, "name", "");
			final int cut = name.lastIndexOf(' ');
			final String prefix = cut > 0 ? name.substring(0, cut) : name;
			final java.util.Set<Integer> ids = new java.util.HashSet<>();
			for (String key : new String[] { "parts", "shield" })
			{
				for (Object part : getList(s, key))
				{
					ids.add(getInt(part, "id"));
				}
			}
			for (Gear g : _gear.values())
			{
				if ((g.grade() == grade) && !"weapon".equals(g.slot()) && !"finger".equals(g.slot()) && !"ear".equals(g.slot()) && !"neck".equals(g.slot()) && g.name().startsWith(prefix + " "))
				{
					ids.add(g.id());
				}
			}
			String kind = getString(s, "kind", "");
			if (kind.isEmpty() || "null".equals(kind))
			{
				final String all = ids.stream().map(i -> _gear.containsKey(i) ? _gear.get(i).name() : "").reduce("", (a, b) -> a + " " + b);
				kind = all.matches(".*\\b(Tunic|Robe|Stockings)\\b.*") ? "robe" : all.contains("Leather") ? "light" : "heavy";
			}
			sets.computeIfAbsent(grade, k -> new HashMap<>()).computeIfAbsent(kind, k -> new HashMap<>()).computeIfAbsent(prefix, k -> new java.util.HashSet<>()).addAll(ids);
		}
		final java.util.Set<Integer> out = new java.util.HashSet<>();
		final StringBuilder log = new StringBuilder();
		for (Map.Entry<Integer, Map<String, Map<String, java.util.Set<Integer>>>> byGrade : sets.entrySet())
		{
			for (Map.Entry<String, Map<String, java.util.Set<Integer>>> byKind : byGrade.getValue().entrySet())
			{
				final List<Map.Entry<String, java.util.Set<Integer>>> ranked = new ArrayList<>(byKind.getValue().entrySet());
				ranked.sort((a, b) -> Long.compare(setPrice(b.getValue()), setPrice(a.getValue())));
				for (int i = 0; i < Math.min(TOP_SETS_PER_KIND, ranked.size()); i++)
				{
					out.addAll(ranked.get(i).getValue());
					log.append(log.length() > 0 ? ", " : "").append(GRADES.get(byGrade.getKey())).append(' ').append(byKind.getKey()).append(' ').append(ranked.get(i).getKey());
				}
			}
		}
		out.removeIf(i -> !_gear.containsKey(i));
		_topSetPieces = Collections.unmodifiableSet(out);
		LOGGER.info("AiData: top sets without a gear.json mark (" + out.size() + " pieces): " + log + ".");
	}

	private static long setPrice(java.util.Set<Integer> ids)
	{
		long sum = 0;
		for (int id : ids)
		{
			final Gear g = _gear.get(id);
			sum += g == null ? 0 : g.price();
		}
		return sum;
	}
	
	public static Supply getSupply(int itemId)
	{
		ensureLoaded();
		return _supplies.get(itemId);
	}
	
	/** @return {@code true} if the NPC sells any supply (a grocer / weapon shop, not a manor or clan hall manager) */
	public static boolean isSupplySeller(int npcId)
	{
		ensureLoaded();
		for (Supply s : _supplies.values())
		{
			if (s.sellers().contains(npcId))
			{
				return true;
			}
		}
		return false;
	}
	
	public static int getInt(Object object, String key)
	{
		return get(object, key) instanceof Double d ? d.intValue() : 0;
	}
	
	public static double getDouble(Object object, String key)
	{
		return get(object, key) instanceof Double d ? d : 0;
	}
	
	private final String _s;
	private int _i;

	private AiData(String s)
	{
		_s = s;
	}

	/**
	 * @param json JSON text
	 * @return parsed value
	 * @throws IllegalArgumentException on malformed input
	 */
	public static Object parseJson(String json)
	{
		final AiData p = new AiData(json);
		p.ws();
		final Object value = p.value();
		p.ws();
		if (p._i != p._s.length())
		{
			throw p.error("trailing characters");
		}
		return value;
	}

	/** @return value of {@code key} in a parsed JSON object, or {@code null} */
	public static Object get(Object object, String key)
	{
		return object instanceof Map<?, ?> map ? map.get(key) : null;
	}

	public static String getString(Object object, String key, String def)
	{
		return get(object, key) instanceof String s ? s : def;
	}

	public static boolean getBoolean(Object object, String key, boolean def)
	{
		return get(object, key) instanceof Boolean b ? b : def;
	}

	public static List<?> getList(Object object, String key)
	{
		return get(object, key) instanceof List<?> list ? list : List.of();
	}

	private Object value()
	{
		if (_i >= _s.length())
		{
			throw error("unexpected end");
		}
		final char c = _s.charAt(_i);
		switch (c)
		{
			case '{':
				return object();
			case '[':
				return array();
			case '"':
				return string();
			case 't':
				expect("true");
				return Boolean.TRUE;
			case 'f':
				expect("false");
				return Boolean.FALSE;
			case 'n':
				expect("null");
				return null;
			default:
				if ((c == '-') || Character.isDigit(c))
				{
					return number();
				}
				throw error("unexpected '" + c + "'");
		}
	}

	private Map<String, Object> object()
	{
		final Map<String, Object> map = new LinkedHashMap<>();
		_i++; // {
		ws();
		if (peek('}'))
		{
			_i++;
			return map;
		}
		while (true)
		{
			ws();
			if (!peek('"'))
			{
				throw error("expected key");
			}
			final String key = string();
			ws();
			if (!peek(':'))
			{
				throw error("expected ':'");
			}
			_i++;
			ws();
			map.put(key, value());
			ws();
			if (peek(','))
			{
				_i++;
				continue;
			}
			if (peek('}'))
			{
				_i++;
				return map;
			}
			throw error("expected ',' or '}'");
		}
	}

	private List<Object> array()
	{
		final List<Object> list = new ArrayList<>();
		_i++; // [
		ws();
		if (peek(']'))
		{
			_i++;
			return list;
		}
		while (true)
		{
			ws();
			list.add(value());
			ws();
			if (peek(','))
			{
				_i++;
				continue;
			}
			if (peek(']'))
			{
				_i++;
				return list;
			}
			throw error("expected ',' or ']'");
		}
	}

	private String string()
	{
		_i++; // opening quote
		final StringBuilder sb = new StringBuilder();
		while (_i < _s.length())
		{
			final char c = _s.charAt(_i++);
			if (c == '"')
			{
				return sb.toString();
			}
			if (c != '\\')
			{
				sb.append(c);
				continue;
			}
			if (_i >= _s.length())
			{
				break;
			}
			final char e = _s.charAt(_i++);
			switch (e)
			{
				case 'n' -> sb.append('\n');
				case 'r' -> sb.append('\r');
				case 't' -> sb.append('\t');
				case 'b' -> sb.append('\b');
				case 'f' -> sb.append('\f');
				case 'u' ->
				{
					if ((_i + 4) > _s.length())
					{
						throw error("bad \\u escape");
					}
					sb.append((char) Integer.parseInt(_s.substring(_i, _i + 4), 16));
					_i += 4;
				}
				default -> sb.append(e);
			}
		}
		throw error("unterminated string");
	}

	private Double number()
	{
		final int start = _i;
		while ((_i < _s.length()) && ("+-.eE".indexOf(_s.charAt(_i)) >= 0 || Character.isDigit(_s.charAt(_i))))
		{
			_i++;
		}
		try
		{
			return Double.valueOf(_s.substring(start, _i));
		}
		catch (NumberFormatException e)
		{
			throw error("bad number");
		}
	}

	private void expect(String word)
	{
		if (!_s.startsWith(word, _i))
		{
			throw error("expected " + word);
		}
		_i += word.length();
	}

	private boolean peek(char c)
	{
		return (_i < _s.length()) && (_s.charAt(_i) == c);
	}

	private void ws()
	{
		while ((_i < _s.length()) && Character.isWhitespace(_s.charAt(_i)))
		{
			_i++;
		}
	}

	private IllegalArgumentException error(String message)
	{
		return new IllegalArgumentException("JSON: " + message + " at " + _i);
	}
}
