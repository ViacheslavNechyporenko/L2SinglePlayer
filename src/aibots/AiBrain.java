/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Decisions without side effects: which profession to take, gear scores, the town trip (supplies, gear, crafts). Zones and
 * ways live in AiRoutes (R1). No Mobius core API here.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stage 2 brain (deterministic, cheap - runs every few seconds for every bot):
 * <ul>
 * <li>town trip: money for the road first (AiRoutes.travelReserve), then potions, SoE and shots for {@value #SUPPLY_HOURS} hours;</li>
 * <li>profession choice: stable per bot (from its name), so the server gets a mix of all classes.</li>
 * </ul>
 * Later (stage 2+): utility scores with needs (consumables, adena, quests, party), learning from kill speed and deaths.
 */
public final class AiBrain
{
	/**
	 * Class Manager fees - defaults (server rule, also used by the Class Manager NPC script custom/LiveServer). Core 07.11b (user
	 * 07.11): the 3rd profession is sold too; players and bots pay different prices; the fees in force come from life.ini
	 * (ProfessionFee1..3 - players, BotProfessionFee1..3 - bots, {@link AiLife}), read by {@link #professionFee(int, boolean)}.
	 */
	public static final int PROFESSION_FEE_1 = 50_000;
	public static final int PROFESSION_FEE_2 = 500_000;
	public static final int PROFESSION_FEE_3 = 1_000_000_000;
	public static final int BOT_PROFESSION_FEE_1 = 50_000;
	public static final int BOT_PROFESSION_FEE_2 = 100_000;
	public static final int BOT_PROFESSION_FEE_3 = 5_000_000;
	
	/** Warehouse fee per deposited item (AiSocial.deposit, like SendWareHouseDepositList). */
	private static final int WAREHOUSE_FEE = 30;
	/** Percent of the free adena (after potions, SoE, the road and the fee reserve) a trip may spend on shots / arrows. */
	private static final int SHOT_SHARE = 70;
	/** Core 06.11: potions bought before the shots (the rest up to 20 after them). */
	private static final int MIN_POTIONS = 6;
	/** Shots / arrows are bought for this many hours of hunting (R1): no more 587 soulshots for a level-11 orc. */
	private static final int SUPPLY_HOURS = 2;
	/** Shots used per hour of hunting: a fighter fires one per hit, a mage one per cast. */
	private static final int SOULSHOTS_PER_HOUR = 300;
	private static final int SPIRITSHOTS_PER_HOUR = 150;
	private static final int ARROWS_PER_HOUR = 400; // Core 26.11b: arrows are free (ARROW_STOCK) - kept for the record of the old plan.
	/**
	 * Core 15.11 (user 15.11: "soulshots and blessed spiritshots of every grade free for the bots in the GM shop, the player cannot buy
	 * them there; the bots take at least 10 000 and go for more at about 300"): a bot tops its weapon-grade shots up to this...
	 */
	public static final int SHOT_STOCK = 10_000;
	/** ...and goes to town for them below this. */
	public static final int SHOT_REFILL_AT = 300;
	/**
	 * Core 15.11b (user 15.11: "the bots buy Soul Ore and Spirit Ore 500 each; when they run out they do not fly to town for them -
	 * they top them up on the next important trip; 1 adena for the bots, the old price for the players"): the stock of an ore that
	 * only the bot's buffs burn (Greater Might / Shield, Clarity, chants, Mana Regeneration, prophecies)...
	 */
	public static final int ORE_STOCK = 500;
	/**
	 * ...and of an ore its fight skills burn (user: "Spellsinger and others have important attack skills on these resources - they must
	 * buy more, a couple of thousand"): Aura Flash (Sorcerer / Spellsinger / Spellhowler), Major Heal / Major Group Heal and Turn Undead
	 * (Bishop / Elder), Banish Undead / Seraph (Paladin / Dark Avenger / Shillien Knight - Soul Ore), Erase, Betray.
	 */
	public static final int COMBAT_ORE_STOCK = 2_000;
	/** Ore is topped up on a trip when less than this share (%) of the stock is left - never a reason for a trip of its own. */
	public static final int ORE_REFILL_PCT = 90;
	/** What one ore costs a bot at any merchant that sells it (players pay the merchant's price). */
	public static final int BOT_ORE_PRICE = 1;
	/** Percent of the free adena (after the road reserve) put into the warehouse on every town trip for future crafts (user rule). */
	public static final int SAVE_SHARE = 40;
	/** Smaller savings are not worth the warehouse fee. */
	private static final int MIN_SAVE = 200;
	
	private AiBrain()
	{
	}
	
	/**
	 * Server rule: the 1st, 2nd and (Core 07.11b) 3rd profession are sold by the Class Manager; the bots' price.
	 * @param tier current class tier ({@code PlayerClass.level()}: 0 base, 1 first, 2 second, 3 third)
	 * @return adena fee for the next profession, or -1 if there is none
	 */
	public static int professionFee(int tier)
	{
		return professionFee(tier, true);
	}

	/**
	 * @param tier current class tier (0 base, 1 first, 2 second; the 3rd profession is the last)
	 * @param bot {@code true} - the bots' price, {@code false} - a player's at the Class Manager
	 * @return adena fee for the next profession, or -1 if there is none
	 */
	public static int professionFee(int tier, boolean bot)
	{
		return AiLife.professionFee(tier, bot);
	}
	
	/** @return character level needed for the next profession of this tier */
	public static int professionLevel(int tier)
	{
		return tier == 0 ? 20 : tier == 1 ? 40 : 76;
	}

	/**
	 * N1: adena the bot keeps for its next profession: the Class Manager fee from {@code 3} levels before the 1st profession and
	 * {@code 2} before the 2nd (and after it is due); 0 when the tier is not sold or is far away.
	 */
	public static int professionFund(int tier, int level)
	{
		final int fee = professionFee(tier);
		if (fee <= 0)
		{
			return 0;
		}
		return level >= (professionLevel(tier) - (tier == 0 ? 3 : 2)) ? fee : 0;
	}

	/**
	 * Core 07.11 (07.11 night: 1 636 trips "saving for the profession", Lv 40-48 bots with No grade weapons died ~6 times an hour -
	 * cause GEAR in 75% of the deaths): the 1st profession (cheap, the skills) is saved for first; the 2nd one only once the
	 * weapon is of the level's grade - the weapon is the damage, the income and the life; then the fee.
	 * @param weaponGrade grade of the weapon worn (0 = No grade)
	 */
	public static int professionFund(int tier, int level, int weaponGrade)
	{
		// Core 03.12 (user quiz 03.12: "the money for the profession first, from the warehouse too"): the fee is saved for whatever the weapon
		// (was: the 2nd only with a weapon of the level's grade, the 3rd with an A one).
		return professionFund(tier, level);
	}
	
	/**
	 * Picks one of the possible next professions; the same bot always picks the same branch.
	 * @param options ids of the possible next classes
	 * @param botName used as a stable seed
	 * @return chosen class id, or -1 if there are no options
	 */
	public static int chooseNextClass(List<Integer> options, String botName)
	{
		if (options.isEmpty())
		{
			return -1;
		}
		// R4: the calling (AiCareer) decides the branch.
		final AiBot bot = AiBotManager.getInstance().getBot(botName);
		if (bot != null)
		{
			final int preferred = bot.getCareer().preferredNextClass(options);
			if (preferred >= 0)
			{
				return preferred;
			}
		}
		final List<Integer> sorted = options.stream().sorted().toList();
		return sorted.get(Math.floorMod(botName.toLowerCase().hashCode() * 31, sorted.size()));
	}

	// ---------------------------------------------------------------- equipment and supplies (stage: economy v1)
	
	/** What a class wants to wear: preferred weapon kinds (best first), body armor type, shield. */
	public record Profile(List<String> weapons, String armor, boolean shield, boolean mage, String role)
	{
		public Profile(List<String> weapons, String armor, boolean shield, boolean mage)
		{
			this(weapons, armor, shield, mage, "");
		}
	}
	
	private static final Map<Integer, Profile> PROFILES = new HashMap<>();
	static
	{
		final Profile mage = new Profile(List.of("MAGIC"), "MAGIC", false, true);
		for (int id : new int[]
		{
			10, 11, 12, 13, 14, 15, 16, 17, 25, 26, 27, 28, 29, 30, 38, 39, 40, 41, 42, 43, 49, 50, 51, 52
		})
		{
			PROFILES.put(id, mage);
		}
		final Profile light1h = new Profile(List.of("SWORD1H", "BLUNT1H"), "LIGHT", false, false);
		PROFILES.put(0, light1h);
		PROFILES.put(18, light1h);
		PROFILES.put(31, light1h);
		PROFILES.put(1, new Profile(List.of("SWORD2H", "BLUNT2H", "POLE"), "HEAVY", false, false));
		PROFILES.put(2, new Profile(List.of("DUAL", "SWORD2H"), "HEAVY", false, false));
		PROFILES.put(3, new Profile(List.of("POLE", "SWORD2H"), "HEAVY", false, false));
		final Profile tank = new Profile(List.of("SWORD1H", "BLUNT1H"), "HEAVY", true, false);
		for (int id : new int[]
		{
			4, 5, 6, 19, 20, 21, 32, 33
		})
		{
			PROFILES.put(id, tank);
		}
		PROFILES.put(34, new Profile(List.of("DUAL", "SWORD1H"), "HEAVY", false, false));
		final Profile dagger = new Profile(List.of("DAGGER"), "LIGHT", false, false);
		for (int id : new int[]
		{
			7, 8, 22, 23, 35, 36
		})
		{
			PROFILES.put(id, dagger);
		}
		final Profile archer = new Profile(List.of("BOW"), "LIGHT", false, false);
		PROFILES.put(9, archer);
		PROFILES.put(24, archer);
		PROFILES.put(37, archer);
		PROFILES.put(44, new Profile(List.of("BLUNT1H", "SWORD1H"), "HEAVY", false, false));
		PROFILES.put(45, new Profile(List.of("BLUNT2H", "SWORD2H"), "HEAVY", false, false));
		PROFILES.put(46, new Profile(List.of("BLUNT2H", "SWORD2H"), "HEAVY", false, false));
		PROFILES.put(47, new Profile(List.of("FIST"), "LIGHT", false, false));
		PROFILES.put(48, new Profile(List.of("FIST"), "LIGHT", false, false));
		PROFILES.put(53, new Profile(List.of("BLUNT1H", "SWORD1H"), "HEAVY", false, false));
		PROFILES.put(54, new Profile(List.of("BLUNT1H", "SWORD1H", "DAGGER"), "LIGHT", false, false));
		PROFILES.put(55, new Profile(List.of("BLUNT1H", "SWORD1H", "DAGGER"), "LIGHT", false, false));
		PROFILES.put(56, new Profile(List.of("BLUNT1H", "SWORD1H"), "HEAVY", true, false));
		PROFILES.put(57, new Profile(List.of("BLUNT1H", "SWORD1H"), "HEAVY", true, false));
	}
	
	/**
	 * @param classChain class id and its parents (3rd class first), e.g. [Duelist, Gladiator, Warrior, Human Fighter]
	 * @return the profile of the first class in the chain that has one
	 */
	public static Profile profile(List<Integer> classChain)
	{
		// Core 07.11: the class gear plan (kb\class_gear.json) - the role of the profession (or of the calling, AiSocial puts the
		// target class first while the bot has no 2nd profession) decides weapon kinds, armor type and the sets.
		for (int id : classChain)
		{
			final AiData.RoleSpec spec = AiData.roleSpec(AiData.roleOfClass(id));
			if (spec != null)
			{
				return new Profile(spec.weapons(), spec.armor(), spec.shield(), spec.mage(), spec.name());
			}
		}
		for (int id : classChain)
		{
			final Profile p = PROFILES.get(id);
			if (p != null)
			{
				return p;
			}
		}
		return new Profile(List.of("SWORD1H", "BLUNT1H"), "LIGHT", false, false);
	}
	
	/** Highest equipment grade worth wearing at this level (Interlude grade penalty starts below these levels). */
	public static int gradeForLevel(int level)
	{
		return level < 20 ? 0 : level < 40 ? 1 : level < 52 ? 2 : level < 61 ? 3 : level < 76 ? 4 : 5;
	}
	
	/**
	 * Core 06.11 (user: "a mage is better off in a No grade Devotion set with +15% casting speed than in D grade without it"): parts
	 * of armor sets whose bonus has Casting Spd (kb\armor_sets.json: Devotion NG, Clan Oath D, Karmian C, Avadon B...) are worth
	 * more to a mage than any price difference within the grade - below one grade step, so a higher grade still wins.
	 * Core 07.11: only the fallback of an old KB without kb\class_gear.json ({@link #planSet}).
	 */
	private static volatile Set<Integer> _castSetParts;

	private static Set<Integer> castSetParts()
	{
		Set<Integer> parts = _castSetParts;
		if (parts == null)
		{
			final Set<Integer> found = new HashSet<>();
			final Object root = AiData.readKb("armor_sets.json");
			for (Object set : AiData.getList(root, "sets"))
			{
				if (AiData.getString(set, "bonus", "").contains("Casting Spd"))
				{
					for (Object part : AiData.getList(set, "parts"))
					{
						found.add(AiData.getInt(part, "id"));
					}
				}
			}
			_castSetParts = parts = Set.copyOf(found);
		}
		return parts;
	}

	/** Core 07.11: bonus of a part of the role's 1st / 2nd preferred set of the item's grade (kb\class_gear.json). */
	private static final long PLAN_SET_BONUS_1 = 500_000_000L;
	private static final long PLAN_SET_BONUS_2 = 300_000_000L;
	/** Core 07.11: a weapon kind further down the role's list is worth less than any stat difference within the grade. */
	private static final long KIND_STEP = 50_000_000L;
	/** Core 07.11: base of a weapon's value within its grade, so the kind step and the caster penalty never reach the grade below. */
	private static final long WEAPON_BASE = 600_000_000L;

	/** @return 1 / 2 if the item is a part of the role's 1st / 2nd preferred set of its grade, 0 otherwise */
	public static int planSet(Profile p, AiData.Gear g)
	{
		final AiData.GearPlan plan = (p == null) || p.role().isEmpty() || (g == null) ? null : AiData.gearPlan(p.role(), g.grade());
		if (plan == null)
		{
			return (p != null) && p.mage() && (g != null) && castSetParts().contains(g.id()) ? 1 : 0;
		}
		return plan.set1().contains(g.id()) ? 1 : plan.set2().contains(g.id()) ? 2 : 0;
	}

	/**
	 * Core 26.11b: the plan set (1 / 2, 0 = neither) of a piece by its worn score - {@link #score} adds the set bonus inside the grade
	 * (a weapon, a jewel, a piece out of the plan: 0).
	 */
	public static int wornSet(long score)
	{
		final long rem = score % 1_000_000_000L;
		return rem >= PLAN_SET_BONUS_1 ? 1 : rem >= PLAN_SET_BONUS_2 ? 2 : 0;
	}

	/** Equipment value: grade first, then the class plan (kind, set), then stats, then price; 0 = not usable (wrong kind/type/grade, sealed). */
	public static long score(AiData.Gear g, Profile p, int level)
	{
		if ((g == null) || g.sealed() || (g.grade() > gradeForLevel(level)))
		{
			return 0;
		}
		final long base = rawScore(g, p);
		if ((base <= 0) || g.slot().equals("weapon"))
		{
			return base;
		}
		final int set = planSet(p, g);
		return base + (set == 1 ? PLAN_SET_BONUS_1 : set == 2 ? PLAN_SET_BONUS_2 : 0);
	}

	/** Core 14.11: score bonus of a weapon with a special ability over the same weapon without it. */
	private static final long SA_BONUS = 20_000L;

	private static long rawScore(AiData.Gear g, Profile p)
	{
		final int[] st = AiData.gearStats(g.id());
		final long grade = g.grade() * 1_000_000_000L;
		switch (g.slot())
		{
			case "weapon":
			{
				final int pref = p.weapons().indexOf(g.kind());
				if (pref < 0)
				{
					return 0;
				}
				// Core 07.11: judged by the role's stat (P.Atk for fighters, M.Atk for casters), not by the price (07.11 night: mages
				// bought Priest Swords and fighters "the dearest" item of the grade).
				final int stat = p.mage() ? st[1] : st[0];
				// Core 14.11: a special ability is worth ~20 points of the stat - the SA version beats the same weapon without it.
				final long value = grade + WEAPON_BASE + (stat * 1_000L) + (g.price() / 1_000) - (pref * KIND_STEP) + (AiData.bestowOf(g.id()) != null ? SA_BONUS : 0);
				if (!p.mage() && (st[1] > st[0]) && (st[0] > 0))
				{
					return Math.max(1, value - 300_000_000L); // A caster's weapon for a fighter.
				}
				return Math.max(1, value);
			}
			case "chest":
			case "legs":
			{
				if (!g.atype().isEmpty() && !g.atype().equals(p.armor()))
				{
					return 0;
				}
				return grade + (st[2] * 1_000L) + (g.price() / 1_000) + 1;
			}
			case "shield":
			{
				if (!p.shield())
				{
					return 0;
				}
				return grade + (st[2] * 1_000L) + (g.price() / 1_000) + 1;
			}
			case "neck":
			case "ear":
			case "finger":
			{
				return grade + (st[3] * 1_000L) + (g.price() / 1_000) + 1;
			}
			default:
			{
				if (!g.atype().isEmpty() && !g.atype().equals("NONE") && !g.atype().equals(p.armor()))
				{
					return Math.max(1, (grade + (st[2] * 1_000L) + (g.price() / 1_000)) - 400_000_000L); // Other type: worse, still wearable.
				}
				return grade + (st[2] * 1_000L) + (g.price() / 1_000) + 1;
			}
		}
	}
	
	/** Paperdoll slots the bot fills and their gear.json slot names. */
	public static final String[] SLOTS =
	{
		"weapon",
		"chest",
		"legs",
		"head",
		"gloves",
		"feet",
		"shield",
		"neck",
		"ear",
		"ear",
		"finger",
		"finger"
	};
	
	/**
	 * A trip to town decided by {@link #planTrip}.
	 * @param saveAdena adena put into the warehouse on this trip ({@value #SAVE_SHARE}% of the free adena) - the gear fund (R4-fix2b)
	 * @param fromBank adena taken out of the warehouse for GM shop gear on this trip (R4-fix2b)
	 * @param supplyFromBank Core 08.11: adena taken out of the warehouse BEFORE the shop for shots, potions and escape scrolls the bag
	 *            cannot pay (08.11: Olena had 373 000 in the warehouse and 188 in the bag - she went to town for 1-2 soulshots every
	 *            1.5 minutes)
	 */
	/**
	 * @param smith Core 14.11: a blacksmith job (unseal a crafted piece, a special ability) - AiCraft.smithJobs
	 * @param botMarket Core 14.11: buy missing goal items from another bot in town (AiMarket)
	 */
	public record TripPlan(Map<Integer, Integer> supplies, List<Integer> gmGear, List<Integer> crafts, boolean giran, int sellJunk, boolean warehouse, boolean market, String reason, int saveAdena, int fromBank, int supplyFromBank, boolean smith, boolean botMarket)
	{
		public static final TripPlan NONE = new TripPlan(Map.of(), List.of(), List.of(), false, 0, false, false, "", 0, 0, 0, false, false);

		public TripPlan(Map<Integer, Integer> supplies, List<Integer> gmGear, List<Integer> crafts, boolean giran, int sellJunk, boolean warehouse, boolean market, String reason, int saveAdena, int fromBank, int supplyFromBank)
		{
			this(supplies, gmGear, crafts, giran, sellJunk, warehouse, market, reason, saveAdena, fromBank, supplyFromBank, false, false);
		}

		public boolean isEmpty()
		{
			return supplies.isEmpty() && gmGear.isEmpty() && crafts.isEmpty() && (sellJunk == 0) && !warehouse && !market && !giran && !smith && !botMarket;
		}
		
		public TripPlan withoutJunk()
		{
			return new TripPlan(supplies, gmGear, crafts, giran, 0, warehouse, market, reason, saveAdena, fromBank, supplyFromBank, smith, botMarket);
		}

		/** R4-fix2: the GM shop list planned again after the junk was sold (30.10: Ulion sold a Gladius for 27 050 and bought a cap). */
		public TripPlan withGear(List<Integer> gear, int bank, int save)
		{
			return new TripPlan(supplies, gear, crafts, giran, sellJunk, warehouse, market, reason, save, bank, supplyFromBank, smith, botMarket);
		}

		/**
		 * Core 14.11: the goal can be crafted now ({@code craftReady} - to Giran), a blacksmith job ({@code smith} - to Giran: gems,
		 * GM shop, blacksmith in one town), a bot sells missing goal items ({@code botMarket}).
		 */
		public TripPlan withCraft(boolean craftReady, boolean smithJob, boolean botDeal, String why)
		{
			final boolean g = giran || craftReady || smithJob;
			return new TripPlan(supplies, gmGear, crafts, g, sellJunk, warehouse || craftReady, market, (reason + (why.isEmpty() ? "" : " " + why)).trim(), saveAdena, fromBank, supplyFromBank, smithJob, botDeal);
		}

		/** Core 28.11b: the warehouse holds a better piece than the one worn (a burnt one, an empty slot) - the trip takes it out. */
		public TripPlan withWarehouse(String why)
		{
			return new TripPlan(supplies, gmGear, crafts, giran, sellJunk, true, market, (reason + (why.isEmpty() ? "" : " " + why)).trim(), saveAdena, fromBank, supplyFromBank, smith, botMarket);
		}
	}
	
	/**
	 * What the planner knows about the bot (filled by AiSocial.snapshot from the live character).
	 * @param bag item id -> count of NOT equipped items in the inventory
	 * @param wh item id -> count in the private warehouse
	 * @param worn slot index of {@link #SLOTS} -> score of the equipped item (0 = empty)
	 * @param junk unequipped items to sell to NPCs
	 * @param toStore stacks in the bag that belong to the warehouse (resources, parts, recipes, trade goods)
	 * @param tradeables top parts/recipes/gear (bag + warehouse) to sell in a private store
	 * @param full inventory over 80% of slots or weight
	 * @param minutesSinceMarket minutes since the last private store session
	 * @param travelReserve adena kept for the gatekeeper to the next hunting zone (AiRoutes.travelReserve)
	 * @param deathPenalty death penalty level (R4-fix2: removed with Scroll: Recovery from the grocer)
	 * @param professionFund N1: the Class Manager fee of a profession due within a few levels ({@link #professionFund}), 0 = none
	 * @param oreStock Core 15.11b: ore item ({@link #SOUL_ORE} / {@link #SPIRIT_ORE}) -> the stock the bot keeps of it ({@link #ORE_STOCK}
	 *            or {@link #COMBAT_ORE_STOCK}, AiSocial.oreStock); empty when no skill of the bot burns ore
	 */
	public record Snapshot(int level, Profile profile, int adena, Map<Integer, Integer> bag, Map<Integer, Integer> wh, long[] worn, int weaponGrade, boolean bow, int junk, int toStore, int tradeables, boolean full, long minutesSinceMarket, int travelReserve, int deathPenalty, int professionFund, Map<Integer, Integer> oreStock)
	{
		/** The snapshot without the Core 15.11 facts (harnesses): no skill burns ore. */
		public Snapshot(int level, Profile profile, int adena, Map<Integer, Integer> bag, Map<Integer, Integer> wh, long[] worn, int weaponGrade, boolean bow, int junk, int toStore, int tradeables, boolean full, long minutesSinceMarket, int travelReserve, int deathPenalty, int professionFund)
		{
			this(level, profile, adena, bag, wh, worn, weaponGrade, bow, junk, toStore, tradeables, full, minutesSinceMarket, travelReserve, deathPenalty, professionFund, Map.of());
		}

		/** Core 08.11: the same bag taken as not full (a town trip could not lighten it - AiTrip waits before trying again). */
		public Snapshot withoutFull()
		{
			return new Snapshot(level, profile, adena, bag, wh, worn, weaponGrade, bow, junk, toStore, tradeables, false, minutesSinceMarket, travelReserve, deathPenalty, professionFund, oreStock);
		}

		/** Core 15.11: adena in the warehouse. */
		public int bank()
		{
			return wh.getOrDefault(57, 0);
		}

		public int have(int itemId)
		{
			return bag.getOrDefault(itemId, 0) + wh.getOrDefault(itemId, 0);
		}
	}
	
	/** Potion, shots and arrows a bot keeps; bought when below half. */
	public static final int SOE = 736;
	/** R4-fix2: buff potions sold by every grocer (datapack buylists): run speed, attack speed (fighters), casting speed (casters). */
	public static final int HASTE_POTION = 734;
	public static final int ALACRITY_POTION = 735;
	public static final int MAGIC_HASTE_POTION = 6035;
	/** Buff potions are bought only with this much adena left after potions, SoE and shots. */
	private static final int BUFF_POTION_BUDGET = 15_000;
	/**
	 * R4-fix2: Scroll: Recovery (No Grade .. S) - removes one level of the death penalty (skill 2286, effect Recovery); the level
	 * ranges of its levels: 1-19, 20-39, 40-51, 52-60, 61-75, 76+ (stats/skills/02200-02299.xml). Core 15.11 (buylists checked): No
	 * Grade / D - 17 traders and grocers, C / B - 12 (Dion, Giran, Oren, Gludin, Gludio, Hunters, Aden, Heine, Goddard, Rune,
	 * Schuttgart), A - 7 (Dion, Giran, Aden, Goddard, Rune, Schuttgart, Dinn), S - 4 (Dion, Aden, Goddard, Dinn): the trip goes to the
	 * nearest town that sells the grade (AiTrip RECOVERY).
	 */
	public static final int[] RECOVERY_SCROLLS =
	{
		8594,
		8595,
		8596,
		8597,
		8598,
		8599
	};

	public static int recoveryFor(int level)
	{
		return RECOVERY_SCROLLS[level < 20 ? 0 : level < 40 ? 1 : level < 52 ? 2 : level < 61 ? 3 : level < 76 ? 4 : 5];
	}
	private static final int[] SOULSHOTS =
	{
		1835,
		1463,
		1464,
		1465,
		1466,
		1467
	};
	private static final int[] SPIRITSHOTS =
	{
		2509,
		2510,
		2511,
		2512,
		2513,
		2514
	};
	private static final int[] ARROWS =
	{
		17,
		1341,
		1342,
		1343,
		1344,
		1345
	};
	/** Core 15.11: blessed spiritshots No grade .. S - the mages' shot now (free for bots in the GM shop, like the soulshots). */
	private static final int[] BLESSED_SPIRITSHOTS =
	{
		3947,
		3948,
		3949,
		3950,
		3951,
		3952
	};
	public static final int SOUL_ORE = 1785;
	public static final int SPIRIT_ORE = 3031;
	/** Core 15.11: the GM shop NPC - bots take their shots there for free. */
	public static final int GM_SHOP_NPC = 50100;

	/**
	 * Core 27.11f (user 27.11: "two mages fighting with their fists for half an hour"; quiz round 7): Mana Potion (skill 10001: +100 MP at
	 * once, reuse 0.5 s) - every bot buys it in the GM shop at {@value #MANA_PRICE} (was 20 000 and for the Bishops only), drinks it only
	 * in a fight with players, in a siege and at a raid boss (AiRaid.drinkMana), never on a hunt.
	 */
	public static final int MANA_POTION = 728;
	public static final int MANA_PRICE = 3_000;
	/** Every trip tops the potions up to this many, paying at most {@value #MANA_SHARE_PCT} % of the trip's free cash (never the bank). */
	public static final int MANA_STOCK = 20;
	public static final int MANA_SHARE_PCT = 10;
	/** Before a real siege (not the GM's test): a caster tops up to {@value #MANA_SIEGE_CASTER}, a fighter to {@value #MANA_SIEGE_FIGHTER} - bag money only. */
	public static final int MANA_SIEGE_CASTER = 500;
	public static final int MANA_SIEGE_FIGHTER = 200;
	/** A potion when MP falls below this share (%). */
	public static final int MANA_DRINK_PCT = 20;
	/** The one-time gift to every bot on the server (AiRevive.manaGift). */
	public static final int MANA_GIFT = 500;

	/** Core 27.11f: what a bot pays the GM shop for an item sold there to bots for adena (the Mana Potion), else -1. */
	public static int gmBotPrice(int itemId)
	{
		return isGmFree(itemId) ? 0 : itemId == MANA_POTION ? MANA_PRICE : -1;
	}

	/** Core 27.11f: an item a bot gets in the GM shop - free (shots, GHP, CP potions...) or for adena (the Mana Potion). */
	public static boolean isGmShopItem(int itemId)
	{
		return gmBotPrice(itemId) >= 0;
	}

	/** Core 27.11f: the bot's mana potions before a real siege - casters {@value #MANA_SIEGE_CASTER}, fighters {@value #MANA_SIEGE_FIGHTER}. */
	public static int manaSiegeStock(Profile p)
	{
		return (p != null) && p.mage() ? MANA_SIEGE_CASTER : MANA_SIEGE_FIGHTER;
	}

	/** Core 15.11b: Soul Ore / Spirit Ore. */
	public static boolean isOre(int itemId)
	{
		return (itemId == SOUL_ORE) || (itemId == SPIRIT_ORE);
	}

	/**
	 * Core 15.11b (user: "1 adena for the bots, the old price for the players"): what a bot pays a merchant for one item - the ore costs
	 * {@value #BOT_ORE_PRICE}, everything else the merchant's price.
	 */
	public static int botPrice(int itemId, int merchantPrice)
	{
		return isOre(itemId) ? BOT_ORE_PRICE : merchantPrice;
	}

	/** Core 15.11: the name of a supply item (supplies.json), or "item N". */
	static String itemName(int itemId)
	{
		if (itemId == MANA_POTION)
		{
			return "Mana Potion"; // Core 27.11f: a GM shop item, not in supplies.json.
		}
		final AiData.Supply sup = AiData.getSupply(itemId);
		return sup == null ? "item " + itemId : sup.name();
	}

	/** Core 15.11: soulshots / blessed spiritshots of any grade - free for bots in the GM shop. */
	public static boolean isFreeShot(int itemId)
	{
		if (AiPet.isPetShot(itemId))
		{
			return true; // Core 15.11e (user): Beast Soulshot / Spiritshot - free for bots in the GM shop too.
		}
		for (int i = 0; i < SOULSHOTS.length; i++)
		{
			if ((SOULSHOTS[i] == itemId) || (BLESSED_SPIRITSHOTS[i] == itemId))
			{
				return true;
			}
		}
		return false;
	}

	/** Core 15.11: the grade (0 = No grade .. 5 = S) of a soulshot / blessed spiritshot, -1 if not one. */
	public static int shotGrade(int itemId)
	{
		for (int i = 0; i < SOULSHOTS.length; i++)
		{
			if ((SOULSHOTS[i] == itemId) || (BLESSED_SPIRITSHOTS[i] == itemId))
			{
				return i;
			}
		}
		return -1;
	}

	/** Core 15.11: the soulshot (mage = false) or blessed spiritshot (mage = true) of a grade. */
	public static int shotOf(boolean mage, int grade)
	{
		return (mage ? BLESSED_SPIRITSHOTS : SOULSHOTS)[Math.max(0, Math.min(5, grade))];
	}
	/** Items that always stay in the bag (used while hunting). */
	private static final java.util.Set<Integer> BAG_SUPPLIES = new java.util.HashSet<>(List.of(SOE, 1060, 1061, 1539, 1835, 1463, 1464, 1465, 1466, 1467, 2509, 2510, 2511, 2512, 2513, 2514, 3947, 3948, 3949, 3950, 3951, 3952, 17, 1341, 1342, 1343, 1344, 1345, SOUL_ORE, SPIRIT_ORE, 57, HASTE_POTION, ALACRITY_POTION, MAGIC_HASTE_POTION, 8594, 8595, 8596, 8597, 8598, 8599, AiPet.BEAST_SOULSHOT, AiPet.BEAST_SPIRITSHOT, AiPet.BLESSED_BEAST_SPIRITSHOT, AiRevive.RES_SCROLL, AiRevive.BLESSED_RES_SCROLL, AiSignsRules.ANCIENT_ADENA, AiSignsRules.BLANK_SCROLL, 6360, 6361, 6362, 5901, 5591, 5592, MANA_POTION)); // Core 19.11c: CP potions too. // Core 19.11b: the Seven Signs goods stay in the bag. // Core 27.11f: the mana potions.
	private static final int MARKET_EVERY_MINUTES = 45;

	/** Core 28.11b: an item of the bag supplies (potions, shots, arrows, scrolls of escape, ore...) - AiBag keeps the ones of the bot's grade. */
	static boolean isBagSupply(int itemId)
	{
		return BAG_SUPPLIES.contains(itemId) || (itemId == GEMSTONE_C) || (itemId == AiRaid.STRATEGY_GUIDE);
	}
	
	/** @return the shot item id for the weapon grade (spiritshots for mages) */
	public static int shotFor(Profile p, int weaponGrade)
	{
		// Core 15.11 (user): the mages fire blessed spiritshots - free for bots in the GM shop like the soulshots.
		return shotOf(p.mage(), weaponGrade);
	}

	/** Core 15.11: plain spiritshots of the grade (old stock in the bag still counts and is used up). */
	public static int plainSpiritshotFor(int weaponGrade)
	{
		return SPIRITSHOTS[Math.max(0, Math.min(5, weaponGrade))];
	}

	/** Core 06.11: beginner shots from the newbie quests (5789 / 5790) - No grade, usable like the shop ones, not sold. */
	public static final int BEGINNER_SOULSHOT = 5789;
	public static final int BEGINNER_SPIRITSHOT = 5790;

	/** The beginner shot of the profile (only for a No grade weapon). */
	public static int beginnerShotFor(Profile p)
	{
		return p.mage() ? BEGINNER_SPIRITSHOT : BEGINNER_SOULSHOT;
	}

	/**
	 * Core 06.11: shots in the bag for the weapon - the shop ones plus, for a No grade weapon, the beginner ones (a bot with 3000
	 * beginner spiritshots went on buying shop spiritshots: only item 2509 was counted).
	 */
	public static int shotsHeld(Map<Integer, Integer> bag, Profile p, int weaponGrade)
	{
		return bag.getOrDefault(shotFor(p, weaponGrade), 0) + (weaponGrade == 0 ? bag.getOrDefault(beginnerShotFor(p), 0) : 0);
	}
	
	public static int arrowFor(int weaponGrade)
	{
		return ARROWS[Math.max(0, Math.min(5, weaponGrade))];
	}
	
	/** Core 17.11 (user): Greater Healing Potion - free for the bots in the GM shop (2 000 for players), from {@value #GHP_LEVEL}. */
	public static final int GHP = 1539;
	public static final int GHP_LEVEL = 40;
	/** Core 17.11 (user quiz): every trip tops the stock up to this many; below {@value #GHP_URGENT} the trip is urgent. */
	public static final int GHP_STOCK = 1000;
	public static final int GHP_URGENT = 50;
	/** Core 19.11c (user 19.11 quiz): Greater CP Potion (200 CP) - free for the bots in the GM shop like the GHP, drunk in PvP. */
	public static final int CP_POTION = 5592;
	/** CP Potion (50 CP) - drunk when there is no greater one (bought by players / looted). */
	public static final int CP_POTION_SMALL = 5591;
	/** Every trip from {@value #GHP_LEVEL} tops the CP potions up to this many (not urgent: PvP is rare). */
	public static final int CP_STOCK = 200;

	/** HP potion for the level: Lesser Healing below 20, Healing below {@value #GHP_LEVEL}, Greater Healing from it (GM shop, free for bots). */
	public static int potionFor(int level)
	{
		return level < 20 ? 1060 : level < GHP_LEVEL ? 1061 : GHP;
	}

	/** Core 17.11: what a bot takes free in the GM shop - its shots (rule C9) and, from {@value #GHP_LEVEL}, Greater Healing Potions. */
	/** Core 18.11d (user quiz 18.11 #2): Gemstone C for the siege headquarters - free for bots in the bot shop, never sold to anyone. */
	public static final int GEMSTONE_C = 2131;

	public static boolean isGmFree(int itemId)
	{
		return (itemId == GHP) || (itemId == CP_POTION) || (itemId == GEMSTONE_C) || isFreeShot(itemId) || isFreeArrow(itemId);
	}

	/**
	 * Core 26.11b (user 26.11, the craft lab: "for the test the GM shop gives arrows of every grade free, like the shots; later arrows,
	 * shots and the rest are crafted"): Silver / Mithril Arrows are sold only in Dion and Goddard, Shining Arrows by nobody - a B+ archer
	 * walked to the Giran shops for arrows again and again with 0 of them. Arrows of every grade - free for bots in the GM shop
	 * (temporary: STATUS "Следующая сессия" - supplies crafted).
	 */
	public static boolean isFreeArrow(int itemId)
	{
		for (int a : ARROWS)
		{
			if (a == itemId)
			{
				return true;
			}
		}
		return false;
	}

	/** Core 26.11b: the free arrows are topped up to this many (below half - into the plan; a trip below {@value #NEED_SHOTS_PCT} %). */
	public static final int ARROW_STOCK = 3_000;

	/** Core 17.11: the Greater Healing Potions the bot carries (0 below {@value #GHP_LEVEL} - it does not use them yet). */
	static int ghpHeld(Snapshot s)
	{
		return s.level() < GHP_LEVEL ? Integer.MAX_VALUE : s.bag().getOrDefault(GHP, 0);
	}
	
	// ---------------------------------------------------------------- what to do with each item
	
	/** KEEP = bag, STORE = warehouse, TRADE = warehouse and private store, SELL = NPC shop (or crystals). */
	public enum Use
	{
		KEEP,
		STORE,
		TRADE,
		SELL
	}
	
	/**
	 * @param itemId item
	 * @param betterThanWorn the bot would wear it (equipment only)
	 * @param wish items the bot collects for its own craft target
	 */
	public static Use use(int itemId, boolean betterThanWorn, java.util.Set<Integer> wish)
	{
		if (BAG_SUPPLIES.contains(itemId) || (itemId == GEMSTONE_C) || (itemId == AiRaid.STRATEGY_GUIDE))
		{
			return Use.KEEP; // Core 18.11d: the gemstones of the headquarters and the Strategy Guide are never sold.
		}
		if (wish.contains(itemId))
		{
			return Use.STORE;
		}
		final AiData.Good good = AiData.getGood(itemId);
		if (good != null)
		{
			switch (good.cls())
			{
				case "part":
				case "recipe":
				{
					// Core 14.11: parts / recipes of B+ gear are the bot market's stock (AiMarket: another bot's goal may need them) -
					// to the warehouse, not to a merchant for a tenth of their worth.
					// Core 16.11 (user: "a lot not sold - the bot must not sell the resources to a shop; the pieces and recipes of the top sets
					// and weapons neither, above all from A grade up"): no part or recipe goes to a merchant - the warehouse and the market
					// (AiBazaarBot lists it again); only the cheapest ones (below B, not top) when the warehouse is full (AiSocial.sortBag).
					return good.top() ? Use.TRADE : Use.STORE;
				}
				default:
				{
					return Use.STORE; // Resources, crystals, gems.
				}
			}
		}
		final AiData.Gear gear = AiData.getGear(itemId);
		if (gear != null)
		{
			if (betterThanWorn || ((gear.coupon() > 0) && (gear.temp() > 0)))
			{
				return Use.KEEP; // Core 07.11d: Shadow spares cannot be sold or traded - kept (the COUPON step holds at most 2).
			}
			if (gear.coupon() > 0)
			{
				// Core 08.11 (08.11: Halys, Kalard, Kirra, Vlays went to town 65-75 times in 3.75 h each - "bag full" by weight, nothing to
				// store or sell): Miss Queen's weapons the bot no longer wears cannot be sold - they go to the warehouse.
				return Use.STORE;
			}
			if (keptGear(gear))
			{
				return Use.TRADE; // The market at a premium (AiBazaarBot.list), the warehouse between lots - never a merchant.
			}
			return Use.SELL;
		}
		return Use.KEEP; // Quest items and anything unknown.
	}

	/** Core 16.11: gear of this grade and up (A, S) is never sold to a merchant (AiData.GRADES: NONE 0, D 1, C 2, B 3, A 4, S 5). */
	public static final int NO_MERCHANT_GRADE = 4;
	/** Core 16.11b: weapons, jewelry and pieces of the top sets from this grade (C) up are never sold to a merchant nor at the usual price. */
	public static final int KEPT_GEAR_GRADE = 2;

	/**
	 * Gear a bot never sells to a merchant and never lists at the usual (fair, NPC-like) price - only at a premium; unsold, it waits in
	 * the warehouse (user 16.11 07:21: "pieces of the top sets, jewelry and weapons even from C grade must not be sold by bots to a shop
	 * or at the usual price; not sold - no matter"): A / S; C+ weapons, jewelry and top-set pieces; B+ sealed. The rest (No grade, D,
	 * C / B armor outside the top sets) - the market at its fair price, then the merchant (Core 15.11g).
	 */
	public static boolean keptGear(AiData.Gear gear)
	{
		if (gear.grade() >= NO_MERCHANT_GRADE)
		{
			return true;
		}
		if (gear.grade() < KEPT_GEAR_GRADE)
		{
			return false;
		}
		return "weapon".equals(gear.slot()) || isJewel(gear.slot()) || AiData.isTopGear(gear.id()) || AiData.isTopSetPiece(gear.id()) || ((gear.grade() >= 3) && gear.sealed());
	}

	/** Core 16.11b: a ring, an earring or a necklace (gear.json slot). */
	public static boolean isJewel(String slot)
	{
		return "finger".equals(slot) || "ear".equals(slot) || "neck".equals(slot);
	}

	/**
	 * Core 16.11: a part / recipe a merchant may get when the warehouse has no free slot for it - not top, every product below B
	 * (resource recipes, No grade - C gear). Materials, crystals, gems and ore never: they are the crafters' stock.
	 */
	public static boolean cheapGood(int itemId)
	{
		final AiData.Good good = AiData.getGood(itemId);
		if ((good == null) || good.top() || !("part".equals(good.cls()) || "recipe".equals(good.cls())))
		{
			return false;
		}
		for (int product : good.products())
		{
			final AiData.Gear g = AiData.getGear(product);
			if ((g != null) && (g.grade() >= AiCraft.MIN_GRADE))
			{
				return false;
			}
		}
		return true;
	}
	
	/** Asking price in the bot's private store. */
	public static int askPrice(int itemId)
	{
		final AiData.Good good = AiData.getGood(itemId);
		if (good != null)
		{
			return Math.max(100, (int) (good.value() * 1.2));
		}
		final AiData.Gear gear = AiData.getGear(itemId);
		return gear == null ? 1000 : (int) (gear.price() * (gear.sealed() ? 0.8 : 0.9));
	}
	
	/** Highest price the bot pays for an item it needs (others' stores). */
	public static int maxBuyPrice(int itemId)
	{
		final AiData.Good good = AiData.getGood(itemId);
		final int value = good != null ? good.value() : AiData.getGear(itemId) != null ? AiData.getGear(itemId).price() : 0;
		return (int) Math.min(Integer.MAX_VALUE, value * 1.6);
	}
	
	// ---------------------------------------------------------------- craft goals (top B-S gear)
	
	/**
	 * The bot's craft goal and what is still missing (item id -> count). Core 14.11 (AiCraft): {@code recipe} - the recipe of the goal
	 * (0 = none), {@code item} - the piece worn in the end, {@code keep} - every ingredient of the goal (kept, never sold); Core 26.11b:
	 * {@code stock} - the recipes and key parts of the next grade the bot hoards before it may wear it (S from Lv 70; the quests, the
	 * Market), all of the next grade's ingredients are in {@code keep} too.
	 */
	public record Wish(Map<Integer, Integer> missing, List<String> targets, int recipe, int item, java.util.Set<Integer> keep, Map<Integer, Integer> stock)
	{
		public Wish(Map<Integer, Integer> missing, List<String> targets)
		{
			this(missing, targets, 0, 0, java.util.Set.of(), Map.of());
		}

		/** Core 26.11b: a goal without the next grade's stock (AiCraft.stock - from Lv 70 the S recipes and parts the bot hoards). */
		public Wish(Map<Integer, Integer> missing, List<String> targets, int recipe, int item, java.util.Set<Integer> keep)
		{
			this(missing, targets, recipe, item, keep, Map.of());
		}

		public java.util.Set<Integer> items()
		{
			if (keep.isEmpty())
			{
				return missing.keySet();
			}
			final java.util.Set<Integer> all = new java.util.HashSet<>(keep);
			all.addAll(missing.keySet());
			return all;
		}
	}
	
	/**
	 * Picks up to two craft targets (weapon, then body armor; top B-S items of the grade the bot may wear that beat what it
	 * wears) and the recipe variant with the least missing value. Everything it still lacks - recipe, parts, materials,
	 * crystals, gems - is the wish list: kept, bought in stores, asked for in the trade chat, farmed.
	 */
	public static Wish wishlist(Snapshot s)
	{
		return wishlist(s, null);
	}

	/**
	 * Core 14.11: the craft goal of the role's plan (AiCraft - the set and the weapon of the profession, one piece at a time, the
	 * one with sources first); an old KB without the plan falls back to the top weapon + body of the grade.
	 * @param bot the bot's name - keeps its goal between checks ({@code null}: none)
	 */
	public static Wish wishlist(Snapshot s, String bot)
	{
		if ((s.profile() != null) && !s.profile().role().isEmpty() && (AiData.gearPlan(s.profile().role(), MIN_CRAFT_GRADE) != null))
		{
			return AiCraft.wish(s, bot);
		}
		return topWishlist(s);
	}

	private static final int MIN_CRAFT_GRADE = AiCraft.MIN_GRADE;

	private static Wish topWishlist(Snapshot s)
	{
		final Map<Integer, Integer> missing = new LinkedHashMap<>();
		final List<String> targets = new ArrayList<>();
		final int grade = gradeForLevel(s.level());
		if (grade < 3)
		{
			return new Wish(missing, targets);
		}
		for (String slot : new String[]
		{
			"weapon",
			"chest"
		})
		{
			final int slotIndex = worstSlot(slot, s.worn());
			AiData.Recipe bestRecipe = null;
			long bestValue = Long.MAX_VALUE;
			String bestName = null;
			for (AiData.Gear g : AiData.getAllGear())
			{
				if (!g.slot().equals(slot) || (g.grade() != grade) || !AiData.isTopGear(g.id()) || (score(g, s.profile(), s.level()) <= s.worn()[slotIndex]) || (s.have(g.id()) > 0))
				{
					continue;
				}
				for (int recipeId : g.recipes())
				{
					final AiData.Recipe r = AiData.getRecipe(recipeId);
					if (r == null)
					{
						continue;
					}
					long missingValue = 0;
					for (int[] ing : r.ingredients())
					{
						final int lack = Math.max(0, ing[1] - s.have(ing[0]));
						final AiData.Good good = AiData.getGood(ing[0]);
						missingValue += (long) lack * (good == null ? 1000 : Math.max(1, good.value()));
					}
					if (missingValue < bestValue)
					{
						bestValue = missingValue;
						bestRecipe = r;
						bestName = g.name();
					}
				}
			}
			if (bestRecipe != null)
			{
				targets.add(bestName + " (" + bestRecipe.rate() + "%)");
				for (int[] ing : bestRecipe.ingredients())
				{
					final int lack = ing[1] - s.have(ing[0]);
					if (lack > 0)
					{
						missing.merge(ing[0], lack, Integer::sum);
					}
				}
			}
		}
		return new Wish(missing, targets);
	}
	
	/** Zones where the wished items drop or are spoiled (bonus in AiRoutes.chooseZone). */
	public static java.util.Set<Integer> wishZones(Wish wish)
	{
		final java.util.Set<Integer> zones = new java.util.HashSet<>();
		for (int itemId : wish.missing().keySet()) // Core 14.11: what the goal lacks, not what it keeps.
		{
			final AiData.Good good = AiData.getGood(itemId);
			if ((good != null) && !good.cls().equals("crystal") && !good.cls().equals("gem"))
			{
				for (int[] z : good.zones())
				{
					zones.add(z[0]);
				}
			}
		}
		return zones;
	}
	
	// ---------------------------------------------------------------- the trip
	
	/**
	 * Decides whether a trip to town is worth it now and what to do there: supplies, GM shop gear, crafts (materials from the
	 * bag and the warehouse), selling junk, storing valuables, a market session in Giran.
	 */
	/** Core 08.11: hours of Shadow weapons the bag holds (spares and their coupons) that cover the weapon slot. */
	static final int SHADOW_COVER_HOURS = 3;

	/**
	 * Core 08.11: hours of wear of the Shadow weapons in the bag - spare Shadow weapons and the exchange coupons for them - of grade
	 * {@code minGrade} or higher.
	 */
	static int shadowHours(Map<Integer, Integer> bag, int minGrade)
	{
		int minutes = 0;
		for (Map.Entry<Integer, Integer> e : bag.entrySet())
		{
			final AiData.Gear g = AiData.getGear(e.getKey());
			if ((g != null) && (g.temp() > 0) && "weapon".equals(g.slot()) && (g.grade() >= minGrade))
			{
				minutes += e.getValue() * g.temp();
				continue;
			}
			final AiData.Coupon c = AiData.getCoupon(e.getKey());
			if (c == null)
			{
				continue;
			}
			for (int product : c.products())
			{
				final AiData.Gear pg = AiData.getGear(product);
				if ((pg != null) && (pg.temp() > 0) && "weapon".equals(pg.slot()) && (pg.grade() >= minGrade))
				{
					minutes += e.getValue() * pg.temp();
					break;
				}
			}
		}
		return minutes / 60;
	}

	public static TripPlan planTrip(Snapshot s)
	{
		return planTrip(s, SAVE_SHARE);
	}

	/**
	 * @param saveShare share (%) of the free adena saved for crafts on this trip - from the career strategy (AiCareer.saveShare, R4)
	 */
	public static TripPlan planTrip(Snapshot s, int saveShare)
	{
		final Profile p = s.profile();
		final Map<Integer, Integer> buy = new LinkedHashMap<>();
		// 0. Money for the road first (R1): the gatekeeper to the next hunting zone is never spent on supplies.
		final int cash0 = Math.max(0, s.adena() - s.travelReserve());
		// Core 08.11: the essentials (first potions, shots, arrows, escape scrolls) may be paid from the warehouse too - the bank is
		// the gear fund, but a player does not hunt without shots while 300 000 lie in the warehouse. The planner works with the cash
		// plus the bank for them; what the bag cannot pay is taken out before the shop (TripPlan.supplyFromBank).
		final int bank0 = s.wh().getOrDefault(57, 0);
		int budget = cash0 + bank0;
		final StringBuilder why = new StringBuilder();
		final Map<Integer, Integer> counts = new HashMap<>(s.bag());
		s.wh().forEach((k, v) -> counts.merge(k, v, Integer::sum));
		// 1. Supplies (only what NPC shops sell; graded shots are crafted in Giran from ore + crystals).
		// Core 06.11 (10 of 15 mages bought no spiritshot in 32 min; Pervin and Seror went to town for spiritshots and came back
		// with an earring and a ring): a few potions to survive, then the shots - they are the damage - then the rest of the potions.
		final boolean ghp = s.level() >= GHP_LEVEL;
		if (ghp)
		{
			// Core 17.11 (user quiz): Greater Healing Potions are free for the bots in the GM shop - every trip tops them up to GHP_STOCK.
			final int have = s.bag().getOrDefault(GHP, 0);
			if (have < GHP_STOCK)
			{
				buy.put(GHP, GHP_STOCK - have);
				why.append(' ').append(itemName(GHP)).append(" x").append(GHP_STOCK - have).append(" (GM shop, free)");
			}
			final int cp = s.bag().getOrDefault(CP_POTION, 0); // Core 19.11c: CP potions for PvP, free in the GM shop.
			if (cp < CP_STOCK)
			{
				buy.put(CP_POTION, CP_STOCK - cp);
				why.append(' ').append(itemName(CP_POTION)).append(" x").append(CP_STOCK - cp).append(" (GM shop, free)");
			}
		}
		else
		{
			budget = want(buy, s.bag(), potionFor(s.level()), MIN_POTIONS, budget, why);
		}
		// Shots and arrows: enough for SUPPLY_HOURS of hunting, at most SHOT_SHARE of what is left after the fee reserve
		// (warehouse fees): 29.10 log - Ignos spent 3017 of 3022 adena on 431 soulshots, then could not pay the warehouse.
		final int feeReserve = WAREHOUSE_FEE * (s.toStore() + 2);
		final int shotBudget = (Math.max(0, budget - feeReserve) * SHOT_SHARE) / 100;
		int left = shotBudget;
		final int shot = shotFor(p, s.weaponGrade());
		// Core 15.11 (user): soulshots / blessed spiritshots are free for bots in the GM shop - the stock is topped up to
		// SHOT_STOCK whenever it is below half of it (beginner shots of a No grade weapon count). No money is planned for them.
		final int shotsHave = shotsHeld(s.bag(), p, s.weaponGrade());
		if (shotsHave < (SHOT_STOCK / 2))
		{
			buy.put(shot, SHOT_STOCK - shotsHave);
			why.append(' ').append(itemName(shot)).append(" x").append(SHOT_STOCK - shotsHave).append(" (GM shop, free)");
		}
		if (s.bow())
		{
			// Core 26.11b (user): arrows of every grade free for bots in the GM shop, like the shots - no money planned.
			final int arrow = arrowFor(s.weaponGrade());
			final int arrowsHave = s.bag().getOrDefault(arrow, 0);
			if (arrowsHave < (ARROW_STOCK / 2))
			{
				buy.put(arrow, ARROW_STOCK - arrowsHave);
				why.append(' ').append(itemName(arrow)).append(" x").append(ARROW_STOCK - arrowsHave).append(" (GM shop, free)");
			}
		}
		budget -= shotBudget - left;
		final Map<Integer, Integer> afterFirst = new HashMap<>(s.bag());
		buy.forEach((k, v) -> afterFirst.merge(k, v, Integer::sum));
		if (!ghp)
		{
			budget = want(buy, afterFirst, potionFor(s.level()), 20, budget, why, true);
		}
		budget = want(buy, s.bag(), SOE, 4, budget, why); // R4-fix2: 4 (bought below 2) - the escape scroll saves lives now (AiHunt.panic).
		if (s.level() >= 20)
		{
			budget = want(buy, s.bag(), AiRevive.RES_SCROLL, 5, budget, why); // Core 19.11 (user 19.11): resurrection scrolls with them.
		}
		// Core 15.11 (user 15.11: "buy Scroll: Recovery of your level and take the death penalty off"; 15.11 night: 1 050 deaths, the
		// penalty at a death was 7-10 on average - P. Atk x0.41-0.47, P. Def x0.53-0.59, 410 trips "штраф смерти" bought 10 scrolls in
		// all: at most 3 a trip from a sixth of the bag money, a B / A scroll costs 28 000 / 48 000): the whole penalty is an essential
		// now - one scroll per level, from the bag and the bank, up to 80% of what is left after potions, shots and escape scrolls.
		final int recoveryId = recoveryFor(s.level());
		final AiData.Supply recovery = AiData.getSupply(recoveryId);
		final int scrolls = s.deathPenalty() - s.bag().getOrDefault(recoveryId, 0);
		if ((scrolls > 0) && (recovery != null) && !recovery.sellers().isEmpty())
		{
			final int n = Math.min(scrolls, ((budget * 4) / 5) / Math.max(1, recovery.price()));
			if (n > 0)
			{
				buy.put(recoveryId, n);
				budget -= n * recovery.price();
				why.append(' ').append(recovery.name()).append(" x").append(n).append(" (death penalty ").append(s.deathPenalty()).append(')');
			}
		}
		// Core 08.11: the essentials are planned; what the bag could not pay comes out of the bank, the rest of the bank stays the gear fund.
		final int essentials = (cash0 + bank0) - budget;
		final int supplyFromBank = Math.max(0, Math.min(bank0, essentials - cash0));
		budget = Math.max(0, cash0 - essentials);
		if (supplyFromBank > 0)
		{
			why.append(" (").append(supplyFromBank).append(" from the bank for supplies)");
		}
		// Core 27.11f (user quiz 27.11, round 7: "20 as a rule; they economise, do not spend much on them"): mana potions of the GM shop
		// (MANA_PRICE for bots) topped up to MANA_STOCK on any trip - at most MANA_SHARE_PCT % of this trip's free cash, never the bank;
		// they never start a trip (tripNeed does not look at them).
		final int manaHave = s.bag().getOrDefault(MANA_POTION, 0);
		if (manaHave < MANA_STOCK)
		{
			final int mana = (int) Math.min(MANA_STOCK - manaHave, (((long) budget * MANA_SHARE_PCT) / 100) / MANA_PRICE);
			if (mana > 0)
			{
				buy.put(MANA_POTION, mana);
				budget -= mana * MANA_PRICE;
				why.append(' ').append(itemName(MANA_POTION)).append(" x").append(mana).append(" (GM shop, ").append(MANA_PRICE).append(" for bots)");
			}
		}
		// 0b. Savings for future crafts (user rule): SAVE_SHARE% of the free adena goes to the warehouse on every trip,
		// supplies and gear are bought from the rest. Before this rule shots took up to 70% and nothing was ever saved.
		// R4-fix2: no weapon or no body armor - gear first, the bank waits (30.10: bots ran naked while 40% went to the warehouse).
		// N1: saving for a profession - the money stays in the bag (the Class Manager takes it from there), nothing goes to the bank.
		// Core 08.11: after the essentials (was before them - the bag kept too little for shots and buffs); money taken out of the bank
		// for supplies on this trip is not put back. The bag keeps the buff money of the level (AiBuffs.walletFor).
		final int saving = (s.worn()[0] == 0) || (s.worn()[1] == 0) || (s.professionFund() > 0) || (supplyFromBank > 0) ? 0 : saveShare;
		final int save = (Math.max(0, budget - AiBuffs.walletFor(s.level())) * Math.max(0, Math.min(90, saving))) / 100;
		final int saveAdena = save >= MIN_SAVE ? save : 0;
		budget -= saveAdena;
		if (s.travelReserve() > 0)
		{
			why.append(" (").append(s.travelReserve()).append(" kept for the road)");
		}
		// Core 15.11b (user 15.11: "Soul Ore and Spirit Ore 500 each, 1 adena for the bots; when they run out - no trip, top them up on
		// the next important one"; "Spellsinger and others have attack skills on them - a couple of thousand"): every ore a skill of the
		// bot burns is topped up to its stock on any trip once less than ORE_REFILL_PCT of it is left. It never starts a trip (tripNeed
		// does not look at it); a bot without ore skips the skills that need it (AiBuffs.hasReagents in the buffs and in the fight).
		for (Map.Entry<Integer, Integer> e : new java.util.TreeMap<>(s.oreStock()).entrySet())
		{
			final int have = s.bag().getOrDefault(e.getKey(), 0);
			final AiData.Supply ore = AiData.getSupply(e.getKey());
			if ((ore == null) || ore.sellers().isEmpty() || ((have * 100) >= (e.getValue() * ORE_REFILL_PCT)))
			{
				continue;
			}
			// Core 16.11 (user): a summoner's crystals are free for the bots - the whole stock, no budget.
			final int price = AiPet.isPetCrystal(e.getKey()) ? 0 : BOT_ORE_PRICE;
			final int n = price == 0 ? e.getValue() - have : Math.min(e.getValue() - have, budget / price);
			if (n > 0)
			{
				buy.put(e.getKey(), n);
				budget -= n * price;
				why.append(' ').append(ore.name()).append(" x").append(n).append(" (").append(price == 0 ? "GM shop, free for bots" : price + " adena for bots").append(", stock ").append(e.getValue()).append(')');
			}
		}
		// Core 15.11e (user): the pet's shots - free for bots in the GM shop like their own (stock AiPet.stock, topped up below half).
		for (Map.Entry<Integer, Integer> e : new java.util.TreeMap<>(s.oreStock()).entrySet())
		{
			final int have = s.bag().getOrDefault(e.getKey(), 0);
			if (AiPet.isPetShot(e.getKey()) && (have < (e.getValue() / 2)))
			{
				buy.put(e.getKey(), e.getValue() - have);
				why.append(' ').append(e.getKey() == AiPet.BEAST_SOULSHOT ? "Beast Soulshot" : "Blessed Beast Spiritshot").append(" x").append(e.getValue() - have).append(" (GM shop, free)");
			}
		}

		// 2. Gear: crafts first (bag + warehouse), then the GM shop.
		// R4-fix2b (user): the bank is the gear fund - the bot dresses as it levels (No grade, then D, C... of its class; the GM shop
		// sells up to C at half price, B and up come from crafts and the market, R5). Fund = the free adena of this trip (the share it
		// would save included) + the adena in the warehouse.
		final int bank = bank0 - supplyFromBank;
		final int cash = budget + saveAdena;
		final int fund = cash + bank;
		final int reserve = Math.min(budget / 5, 200_000);
		final List<Integer> gm = new ArrayList<>();
		final List<Integer> crafts = pickCrafts(s.level(), p, counts, s.worn(), budget - reserve, why);
		for (int id : crafts)
		{
			budget -= AiData.getRecipe(id).fee();
		}
		final long[] planned = s.worn().clone();
		for (int id : crafts)
		{
			final AiData.Gear g = AiData.getGear(AiData.getRecipe(id).product());
			if (g != null)
			{
				final int slot = worstSlot(g.slot(), planned);
				if (slot >= 0)
				{
					planned[slot] = score(g, p, s.level());
				}
			}
		}
		final Map<String, List<AiData.Gear>> bySlot = new HashMap<>();
		for (AiData.Gear g : AiData.getAllGear())
		{
			if (g.gmShop() && (score(g, p, s.level()) > 0) && (counts.getOrDefault(g.id(), 0) == 0))
			{
				bySlot.computeIfAbsent(g.slot(), k -> new ArrayList<>()).add(g);
			}
		}
		int gearCost = 0;
		// N1 (31.10: 15 of 19 bots had no profession - everything went on gear): the profession fee due soon is not gear money.
		final int gearFund = Math.max(0, budget + saveAdena + bank - reserve - s.professionFund()); // Crafts fees already left the budget.
		// Core 06.11 (user: "for a mage the weapon always comes before armor"): the weapon may take the whole fund; a mage whose next
		// weapon is not affordable yet saves for it - no armor for slots already covered, only cheap things (< 1/20 of the weapon).
		int savingFor = 0;
		// Core 08.11 (08.11: at 55-66 every bot wore D armor and a Shadow C weapon from the class-change coupons, while it saved
		// 300 000+ "for" a lasting C weapon of ~2 000 000; 458 of 679 deaths at 45+ came from monsters 5+ levels below): while Shadow
		// weapons of the grade the GM shop could sell cover the weapon slot for hours, the armor comes first - no saving for a
		// weapon, and a lasting weapon may take a third of the fund at most.
		final int shopGrade = Math.min(gradeForLevel(s.level()), 2);
		final int shadowHours = shadowHours(s.bag(), shopGrade);
		final boolean shadowCovered = shadowHours >= SHADOW_COVER_HOURS;
		if (shadowCovered)
		{
			why.append(" (weapon: Shadow ~").append(shadowHours).append(" h - armor first)");
		}
		for (int slotIndex = 0; slotIndex < SLOTS.length; slotIndex++)
		{
			final String slot = SLOTS[slotIndex];
			final List<AiData.Gear> candidates = bySlot.getOrDefault(slot, new ArrayList<>());
			candidates.sort((x, y) -> Long.compare(score(y, p, s.level()), score(x, p, s.level())));
			final int share = slot.equals("weapon") ? (shadowCovered ? 3 : 1) : (slot.equals("chest") || slot.equals("legs")) ? 4 : 10;
			final int slotBudget = Math.max(0, Math.min(gearFund - gearCost, gearFund / share));
			AiData.Gear wanted = null;
			boolean bought = false;
			for (AiData.Gear g : candidates)
			{
				final long sc = score(g, p, s.level());
				if (sc <= planned[slotIndex])
				{
					break;
				}
				if ((g.full() && !slot.equals("chest")) || gm.contains(g.id()))
				{
					continue;
				}
				// A mage's casting-speed set part may take the rest of the fund (06.11: Leather Helmet of the Devotion set was over the
				// 1/10 head share, a Wooden Helmet was bought instead).
				final boolean castPart = planSet(p, g) == 1; // Core 07.11: the class plan's set (was: a mage's casting-speed set).
				if (g.gmPrice() > (castPart ? Math.max(0, gearFund - gearCost) : slotBudget))
				{
					if (wanted == null)
					{
						wanted = g; // The best upgrade (sorted best first) that the money does not reach yet.
					}
					continue;
				}
				if ((savingFor > 0) && (planned[slotIndex] > 0) && (g.gmPrice() > (savingFor / 20)))
				{
					continue; // Saving for the weapon: this slot is covered already.
				}
				if ((wanted != null) && (planSet(p, wanted) == 1) && (planned[slotIndex] > 0) && (wanted.gmPrice() <= (gearFund * 3L)))
				{
					if (!why.toString().contains("saving for " + wanted.name()))
					{
						why.append(" (saving for ").append(wanted.name()).append(')');
					}
					break; // Saving for the set part: the slot is covered, no lesser piece in between.
				}
				bought = true;
				gm.add(g.id());
				gearCost += g.gmPrice();
				planned[slotIndex] = sc;
				if (g.full())
				{
					planned[2] = sc;
				}
				why.append(" buy ").append(g.name());
				break;
			}
			if (slot.equals("weapon") && !bought && (wanted != null) && (wanted.gmPrice() <= (gearFund * 4L)) && !shadowCovered)
			{
				savingFor = wanted.gmPrice();
				why.append(" (saving for ").append(wanted.name()).append(' ').append(wanted.gmPrice()).append(')');
			}
		}
		// Pay for the gear: this trip's money first (the planned saving goes to gear instead), then the warehouse.
		int saveLeft = saveAdena;
		int fromBank = 0;
		if (gearCost > 0)
		{
			final int fromCash = Math.min(gearCost, budget + saveLeft);
			final int overBudget = Math.max(0, fromCash - budget);
			saveLeft -= overBudget;
			budget -= fromCash - overBudget;
			fromBank = gearCost - fromCash;
			if (fromBank > 0)
			{
				saveLeft = 0; // Money comes out of the bank on this trip - nothing goes in.
				why.append(" (").append(fromBank).append(" from the bank)");
			}
		}
		// N1: the profession fee - what the bag lacks of it comes out of the bank on this trip (AiReflex buys it within a minute).
		if (s.professionFund() > 0)
		{
			final int cashLeft = s.travelReserve() + budget; // What stays in the bag after supplies and gear paid in cash.
			final int needed = s.professionFund() - cashLeft;
			if ((needed > 0) && (bank - fromBank >= needed))
			{
				fromBank += needed;
				saveLeft = 0;
				why.append(" (").append(needed).append(" from the bank for the profession)");
			}
			else if (needed > 0)
			{
				why.append(" (saving for the profession: ").append(cashLeft + bank - fromBank).append("/").append(s.professionFund()).append(")");
			}
			budget = Math.max(0, budget - s.professionFund()); // Not spent on buff potions below.
		}
		// A weapon of a higher grade bought now needs its shots right away (sold in the GM shop up to C).
		int newWeaponGrade = s.weaponGrade();
		for (int id : gm)
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g != null) && g.slot().equals("weapon"))
			{
				newWeaponGrade = Math.max(newWeaponGrade, g.grade());
			}
		}
		if (newWeaponGrade > s.weaponGrade())
		{
			// Core 15.11: the shots of the new grade - free in the GM shop, the full stock.
			final int newShot = shotFor(p, newWeaponGrade);
			final int newHave = s.bag().getOrDefault(newShot, 0);
			if (newHave < (SHOT_STOCK / 2))
			{
				buy.put(newShot, SHOT_STOCK - newHave);
				why.append(' ').append(itemName(newShot)).append(" x").append(SHOT_STOCK - newHave).append(" (GM shop, free)");
			}
		}
		// R4-fix2: buff potions last - only from money left after supplies and gear.
		if ((s.level() >= 10) && (budget >= BUFF_POTION_BUDGET))
		{
			budget = want(buy, s.bag(), HASTE_POTION, 4, budget - (BUFF_POTION_BUDGET / 2), why) + (BUFF_POTION_BUDGET / 2);
			budget = want(buy, s.bag(), p.mage() ? MAGIC_HASTE_POTION : ALACRITY_POTION, 4, budget - (BUFF_POTION_BUDGET / 2), why) + (BUFF_POTION_BUDGET / 2);
		}
		final Wish wish = wishlist(s);
		final int resCrafts = resourceCrafts(wish.missing(), counts, Math.max(0, budget / 4)).size();
		if (resCrafts >= 5)
		{
			why.append(" craft ").append(resCrafts).append(" resources for ").append(wish.targets());
		}
		final boolean market = false; // Core 15.11e: no private store in Giran any more - the surplus is listed on the Market (AiBazaarBot).
		if (market)
		{
			why.append(" market (").append(s.tradeables()).append(" goods)");
		}
		final boolean warehouse = (s.toStore() >= 8) || s.full() || !crafts.isEmpty() || market || (resCrafts >= 5);
		if (s.full())
		{
			why.append(" bag full");
		}
		final boolean giran = !crafts.isEmpty() || market || (resCrafts >= 5);
		final boolean anything = !buy.isEmpty() || !gm.isEmpty() || giran || warehouse;
		final int sell = (anything || (s.junk() >= 5)) ? s.junk() : 0;
		final int saved = saveLeft >= MIN_SAVE ? saveLeft : 0;
		if (saved > 0)
		{
			why.append(" (").append(saved).append(" to the bank for gear)");
		}
		return new TripPlan(buy, gm, crafts, giran, sell, warehouse || (sell > 0 && s.toStore() > 0), market, why.toString().trim(), saved, fromBank, supplyFromBank);
	}
	
	/** R4-fix P3: below this many HP potions the bot needs town (and may go before the hourly limit when it has none left). */
	public static final int NEED_POTIONS = 5;
	/** R4-fix P3: shots / arrows below this share (%) of the 2-hour supply - town is needed. */
	public static final int NEED_SHOTS_PCT = 15;

	/**
	 * R4-fix P3: does the bot NEED town? Only for supplies running out or a full bag (the 30.10 log: trips for "Soulshot x3",
	 * "Lesser Healing Potion x2", "buy Magic Ring"); gear, crafts, the bank and the market are done on the way, when the bot is
	 * in town anyway. A trip that cannot buy anything (no money, nothing to sell) is not needed either.
	 * @return the reason in words, or {@code null} (no trip)
	 */
	public static String tripNeed(Snapshot s)
	{
		if (s.full())
		{
			return "сумка полная";
		}
		final Profile p = s.profile();
		final int free = Math.max(0, s.adena() - s.travelReserve());
		final boolean canSell = s.junk() > 0;
		final int potion = potionFor(s.level());
		if (potion == GHP)
		{
			// Core 17.11 (user quiz): free in the GM shop - below GHP_URGENT the bot goes now, money or not.
			final int ghp = ghpHeld(s);
			if (ghp < GHP_URGENT)
			{
				return "больших банок осталось " + ghp;
			}
		}
		else
		{
			final int potions = s.bag().getOrDefault(1060, 0) + s.bag().getOrDefault(1061, 0);
			final AiData.Supply potionSupply = AiData.getSupply(potion);
			if ((potions < NEED_POTIONS) && (potionSupply != null) && ((free >= (potionSupply.price() * NEED_POTIONS)) || canSell))
			{
				return "банок осталось " + potions;
			}
		}
		// Core 15.11 (user): shots are free in the GM shop - below SHOT_REFILL_AT the bot goes for a new SHOT_STOCK, money or not.
		final int shots = shotsHeld(s.bag(), p, s.weaponGrade());
		if (shots < SHOT_REFILL_AT)
		{
			return (p.mage() ? "благословенных зарядов духа" : "зарядов души") + " осталось " + shots;
		}
		if (s.bow())
		{
			final int arrow = arrowFor(s.weaponGrade());
			final int arrows = s.bag().getOrDefault(arrow, 0);
			if (arrows < ((ARROW_STOCK * NEED_SHOTS_PCT) / 100)) // Core 26.11b: free in the GM shop - no money needed.
			{
				return "стрел осталось " + arrows;
			}
		}
		// Core 15.11e (user): the pet is a summoner's weapon - its shots (free) and the summon crystals (1 adena) start a trip when low.
		for (Map.Entry<Integer, Integer> e : s.oreStock().entrySet())
		{
			final int have = s.bag().getOrDefault(e.getKey(), 0);
			if (AiPet.isPetShot(e.getKey()) && (have < SHOT_REFILL_AT))
			{
				return "заряды пета: " + (e.getKey() == AiPet.BEAST_SOULSHOT ? "Beast Soulshot" : "Blessed Beast Spiritshot") + " осталось " + have;
			}
			if (AiPet.isPetCrystal(e.getKey()) && (have < AiPet.CRYSTAL_REFILL_AT)) // Core 16.11: free - no adena needed.
			{
				return "кристаллы на призыв осталось " + have;
			}
		}
		// R4-fix2: the death penalty - a Scroll: Recovery of the level's grade. Core 15.11 (user): any level of it, paid from the bag and
		// the bank (15.11 night: the bag alone paid a B scroll almost never - 10 scrolls read in 5.6 h by 50 bots).
		if (recoveryAffordable(s) > 0)
		{
			return "штраф смерти " + s.deathPenalty() + " ур.";
		}
		return null;
	}

	/**
	 * R4-fix2: gear worth a trip on its own - a GM shop item of the plan that fills an EMPTY slot, or a weapon at least twice the
	 * price of the worn one (30.10: bots ran without armor and with the starting weapon for the whole run).
	 * @return the reason in words, or {@code null}
	 */
	public static String gearNeed(Snapshot s, TripPlan plan)
	{
		for (int id : plan.gmGear())
		{
			final AiData.Gear g = AiData.getGear(id);
			if (g == null)
			{
				continue;
			}
			final int slot = worstSlot(g.slot(), s.worn());
			if (slot < 0)
			{
				continue;
			}
			final long worn = s.worn()[slot];
			if (worn == 0)
			{
				return "нечего надеть на " + g.slot() + " - купить " + g.name();
			}
			if (g.slot().equals("weapon") && ((score(g, s.profile(), s.level()) / 1_000_000_000L) == (worn / 1_000_000_000L)) && (g.price() >= (2 * (worn % 1_000_000_000L))))
			{
				return "оружие слабое - купить " + g.name();
			}
			if ((score(g, s.profile(), s.level()) / 1_000_000_000L) > (worn / 1_000_000_000L))
			{
				return "пора переодеться в " + AiData.GRADES.get(g.grade()) + "-грейд - купить " + g.name(); // R4-fix2b: dress as it levels.
			}
		}
		return null;
	}

	/** R4-fix P3: a need so urgent that the hourly limit of own trips does not apply (no potions at all, no shots at all). */
	public static boolean tripUrgent(Snapshot s)
	{
		// R4-fix2b (user): no potions / shots is urgent only after the bot DIED without them (AiCoach -> AiHunt.diedWithoutSupplies,
		// checked by AiTrip) - a well-dressed bot copes without them; here only a full bag and a heavy death penalty.
		// Core 15.11: a penalty of 2+ is urgent (level 2 = P. Atk x0.81, P. Def x0.83 - the next deaths come faster), and so are no
		// shots at all (they are free).
		final boolean heavyPenalty = (s.deathPenalty() >= 2) && (recoveryAffordable(s) > 0);
		final boolean noShots = shotsHeld(s.bag(), s.profile(), s.weaponGrade()) < 50;
		final boolean noGhp = ghpHeld(s) < GHP_URGENT; // Core 17.11 (user quiz): below 50 Greater Healing Potions - now.
		return s.full() || heavyPenalty || noShots || noGhp || petSuppliesLow(s);
	}

	/**
	 * Core 16.11 (user; the 16.11 run: 6 summoners without a pet for 30-45 min - "crystals 0" waited for the 30 min gap between own
	 * trips): the summon crystals below {@link AiPet#CRYSTAL_REFILL_AT} or the pet's shots below {@link #SHOT_REFILL_AT} - the pet is a
	 * summoner's weapon, both are free in the GM shop, the trip goes now.
	 */
	public static boolean petSuppliesLow(Snapshot s)
	{
		for (Map.Entry<Integer, Integer> e : s.oreStock().entrySet())
		{
			final int have = s.bag().getOrDefault(e.getKey(), 0);
			if ((AiPet.isPetCrystal(e.getKey()) && (have < AiPet.CRYSTAL_REFILL_AT)) || (AiPet.isPetShot(e.getKey()) && (have < SHOT_REFILL_AT)))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Core 15.11: Scroll: Recovery the bot still needs (penalty level - scrolls of its grade in the bag) and can pay from the bag and
	 * the bank after the road money; 0 = none needed or none affordable.
	 */
	public static int recoveryAffordable(Snapshot s)
	{
		final int id = recoveryFor(s.level());
		final AiData.Supply recovery = AiData.getSupply(id);
		final int need = s.deathPenalty() - s.bag().getOrDefault(id, 0);
		if ((need <= 0) || (recovery == null) || recovery.sellers().isEmpty())
		{
			return 0;
		}
		final long money = Math.max(0, s.adena() - s.travelReserve()) + (long) s.bank();
		return (int) Math.min(need, money / Math.max(1, recovery.price()));
	}

	/** Crafts possible right now with bag + warehouse (best item per slot, fee within the budget). */
	public static List<Integer> pickCrafts(int level, Profile p, Map<Integer, Integer> counts, long[] worn, int budget, StringBuilder why)
	{
		final List<Integer> crafts = new ArrayList<>();
		final long[] planned = worn.clone();
		final List<AiData.Gear> candidates = new ArrayList<>();
		for (AiData.Gear g : AiData.getAllGear())
		{
			if (!g.recipes().isEmpty() && (score(g, p, level) > 0) && (counts.getOrDefault(g.id(), 0) == 0))
			{
				candidates.add(g);
			}
		}
		candidates.sort((x, y) -> Long.compare(score(y, p, level), score(x, p, level)));
		final Map<Integer, Integer> left = new HashMap<>(counts);
		for (AiData.Gear g : candidates)
		{
			final int slot = worstSlot(g.slot(), planned);
			final long sc = score(g, p, level);
			if ((slot < 0) || (sc <= planned[slot]))
			{
				continue;
			}
			for (int recipeId : g.recipes())
			{
				final AiData.Recipe r = AiData.getRecipe(recipeId);
				if ((r != null) && hasAll(r, left) && (AiSocial.botCraftFee(r.fee()) <= budget)) // Core 14.11: the bots' share of the fee.
				{
					crafts.add(recipeId);
					budget -= AiSocial.botCraftFee(r.fee());
					for (int[] ing : r.ingredients())
					{
						left.merge(ing[0], -ing[1], Integer::sum);
					}
					planned[slot] = sc;
					if (why != null)
					{
						why.append(" craft ").append(g.name());
					}
					break;
				}
			}
		}
		return crafts;
	}
	
	/**
	 * Intermediate resources for the wish list (Mithril Alloy, Compound Braid, Crafted Leather...) that the Resource Crafter
	 * can make from what the bot has. @return recipe ids, one entry per craft, in order
	 */
	public static List<Integer> resourceCrafts(Map<Integer, Integer> missing, Map<Integer, Integer> counts, int budget)
	{
		final List<Integer> crafts = new ArrayList<>();
		final Map<Integer, Integer> left = new HashMap<>(counts);
		final int[] money =
		{
			budget
		};
		for (Map.Entry<Integer, Integer> e : missing.entrySet())
		{
			if (resourceRecipe(e.getKey()) == null)
			{
				continue;
			}
			int got = 0;
			while ((got < e.getValue()) && (crafts.size() < 80))
			{
				final List<Integer> trial = new ArrayList<>();
				final Map<Integer, Integer> trialLeft = new HashMap<>(left);
				final int[] trialMoney =
				{
					money[0]
				};
				final AiData.Recipe r = resourceRecipe(e.getKey());
				if (!makeOnce(r, trialLeft, trial, trialMoney, 0))
				{
					break;
				}
				crafts.addAll(trial);
				left.clear();
				left.putAll(trialLeft);
				money[0] = trialMoney[0];
				got += r.count();
			}
		}
		return crafts;
	}
	
	/** One craft of r, first crafting its missing resource ingredients (up to 3 levels deep). */
	private static boolean makeOnce(AiData.Recipe r, Map<Integer, Integer> left, List<Integer> crafts, int[] money, int depth)
	{
		if ((depth > 3) || (AiSocial.botCraftFee(r.fee()) > money[0]))
		{
			return false;
		}
		for (int[] ing : r.ingredients())
		{
			while (left.getOrDefault(ing[0], 0) < ing[1])
			{
				final AiData.Recipe sub = resourceRecipe(ing[0]);
				if ((sub == null) || !makeOnce(sub, left, crafts, money, depth + 1))
				{
					return false;
				}
			}
			left.merge(ing[0], -ing[1], Integer::sum);
		}
		money[0] -= AiSocial.botCraftFee(r.fee());
		crafts.add(r.id());
		left.merge(r.product(), r.count(), Integer::sum);
		return true;
	}
	
	/** Resource Crafter recipe that makes this material, or {@code null}. */
	public static AiData.Recipe resourceRecipe(int itemId)
	{
		final AiData.Crafter c = AiData.getCrafter(50110);
		if (c != null)
		{
			for (List<Integer> page : c.pages())
			{
				for (int id : page)
				{
					final AiData.Recipe r = AiData.getRecipe(id);
					if ((r != null) && (r.product() == itemId))
					{
						return r;
					}
				}
			}
		}
		return null;
	}
	
	/** Supply Crafter recipe producing this shot, or {@code null}. */
	public static AiData.Recipe shotRecipe(int shot)
	{
		final AiData.Crafter c = AiData.getCrafter(50111);
		if (c != null)
		{
			for (List<Integer> page : c.pages())
			{
				for (int id : page)
				{
					final AiData.Recipe r = AiData.getRecipe(id);
					if ((r != null) && (r.product() == shot))
					{
						return r;
					}
				}
			}
		}
		return null;
	}
	
	/** Core 06.11: {@code add} = top up an item already on the list (potions bought in two rounds: a few first, the rest after the shots). */
	private static int want(Map<Integer, Integer> buy, Map<Integer, Integer> counts, int itemId, int keep, int budget, StringBuilder why, boolean add)
	{
		final AiData.Supply s = AiData.getSupply(itemId);
		if (!add || (s == null) || s.sellers().isEmpty() || (counts.getOrDefault(itemId, 0) >= keep))
		{
			return add ? budget : want(buy, counts, itemId, keep, budget, why);
		}
		final int n = Math.min(keep - counts.getOrDefault(itemId, 0), budget / Math.max(1, s.price()));
		if (n <= 0)
		{
			return budget;
		}
		buy.merge(itemId, n, Integer::sum);
		why.append(' ').append(s.name()).append(" +").append(n);
		return budget - (n * s.price());
	}

	private static int want(Map<Integer, Integer> buy, Map<Integer, Integer> counts, int itemId, int keep, int budget, StringBuilder why)
	{
		final AiData.Supply s = AiData.getSupply(itemId);
		if ((s == null) || s.sellers().isEmpty() || (counts.getOrDefault(itemId, 0) >= (keep / 2)))
		{
			return budget;
		}
		final int n = Math.min(keep - counts.getOrDefault(itemId, 0), budget / Math.max(1, s.price()));
		if (n <= 0)
		{
			return budget;
		}
		buy.put(itemId, n);
		why.append(' ').append(s.name()).append(" x").append(n);
		return budget - (n * s.price());
	}

	private static boolean hasAll(AiData.Recipe r, Map<Integer, Integer> counts)
	{
		for (int[] ing : r.ingredients())
		{
			if (counts.getOrDefault(ing[0], 0) < ing[1])
			{
				return false;
			}
		}
		return true;
	}
	
	private static String slotGroup(String slot)
	{
		return slot;
	}
	
	/** @return index in {@link #SLOTS} of this gear slot with the lowest score (for rings/earrings: the worse one) */
	public static int worstSlot(String slot, long[] scores)
	{
		int best = -1;
		for (int i = 0; i < SLOTS.length; i++)
		{
			if (SLOTS[i].equals(slot) && ((best < 0) || (scores[i] < scores[best])))
			{
				best = i;
			}
		}
		return best;
	}
}
