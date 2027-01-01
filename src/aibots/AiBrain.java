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
 * <li>town trip: money for the road first (AiRoutes.travelReserve), then the consumables by AiSupply (Core 05.12: hours of the bot's own use, paid), SoE;</li>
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
	 * Core 05.12 (user quiz 05.12: no bot discounts): the bots pay the 1st and 2nd like the players; the 3rd - 50 000 000 (the players'
	 * 1 000 000 000 means "by the Saga quests", which the bots cannot do yet - STATUS).
	 * Core 07.12b (user quiz 07.12): the 2nd and the 3rd profession cost half for everyone - 250 000 and 500 000 000 for the players,
	 * 250 000 and 25 000 000 for the bots (the same numbers as AiLife.DEFAULT_CONFIG and step 10).
	 */
	public static final int PROFESSION_FEE_1 = 50_000;
	public static final int PROFESSION_FEE_2 = 250_000;
	public static final int PROFESSION_FEE_3 = 500_000_000;
	public static final int BOT_PROFESSION_FEE_1 = 50_000;
	public static final int BOT_PROFESSION_FEE_2 = 250_000;
	public static final int BOT_PROFESSION_FEE_3 = 25_000_000;
	
	/** Warehouse fee per deposited item (AiSocial.deposit, like SendWareHouseDepositList). */
	private static final int WAREHOUSE_FEE = 30;
	/**
	 * Core 05.12 (user quiz 05.12): the consumables - shots, arrows, the pet's supplies, ore, Cursed Bone, Energy Stone, HP / CP potions -
	 * are planned by {@link AiSupply} (hours of the bot's own measured use, all paid at the reference price). Gone: the free GM shop
	 * shots / arrows / potions / crystals of Core 15.11 - 26.11b and the ore at 1 adena of Core 15.11b (SHOT_STOCK 10 000, ARROW_STOCK
	 * 3 000, GHP_STOCK 1 000, CP_STOCK 200, ORE_STOCK 500 / 2 000, AiPet CRYSTAL_STOCK 2 000).
	 */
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

	/**
	 * ADR-1001 (owner 28.12): the switch of the Class Manager (life.ini ClassManager) - {@code false}: nobody buys a profession, neither
	 * a live player at NPC 50101 nor a bot; it is earned by the class quests only. The prices stay as they are.
	 */
	public static boolean classManagerOpen()
	{
		return AiLife.classManager();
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
		if ((fee <= 0) || !classManagerOpen()) // ADR-1001: nothing to save for while professions are not sold.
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
	 * ADR-0074 (owner quiz 16.12: "for the 3rd profession the bot saves only when its weapon and armor are C or better and there is nothing left to
	 * put the money into"; 16.12: 102 bots of 74+ bought no gear at all - the fee of 25 000 000 took the whole gear fund): the 3rd profession is
	 * not saved for while a slot of the set (the weapon, the armor, the shield of a shield role) is worn below C - a town sells them all up to
	 * C, so a weapon still to buy there counts too. The 1st and the 2nd profession as before (quiz 03.12).
	 * @param setGrade the lowest grade worn over the set (AiCraftGrade.setGrade)
	 */
	public static int professionFund(int tier, int level, int weaponGrade, int setGrade)
	{
		return (tier == 2) && (setGrade < (AiCraft.GRADE_B - 1)) ? 0 : professionFund(tier, level, weaponGrade);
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
	
	/**
	 * What a class wants to wear: preferred weapon kinds (best first), body armor type, shield. Core 08.12: {@code outfit} - the bot's
	 * choice of the class table (AiSocial.profile; {@code null} - a live player, an old KB: the role's plans as before).
	 */
	public record Profile(List<String> weapons, String armor, boolean shield, boolean mage, String role, AiOutfitFit.Choice outfit)
	{
		public Profile(List<String> weapons, String armor, boolean shield, boolean mage)
		{
			this(weapons, armor, shield, mage, "", null);
		}

		public Profile(List<String> weapons, String armor, boolean shield, boolean mage, String role)
		{
			this(weapons, armor, shield, mage, role, null);
		}

		public Profile withOutfit(AiOutfitFit.Choice choice)
		{
			return new Profile(weapons, armor, shield, mage, role, choice);
		}

		/** Core 08.12: the plan of a grade - the bot's choice, else the role's; {@code null} - none. */
		public AiData.GearPlan plan(int grade)
		{
			return outfit != null ? outfit.plan(grade) : role.isEmpty() ? null : AiData.gearPlan(role, grade);
		}

		/** Core 08.12: the body armor type of a grade - of the variant the bot picked, else the role's. */
		public String armorFor(int grade)
		{
			final String t = outfit == null ? null : outfit.armorType(grade);
			return (t == null) || t.isEmpty() ? armor : t;
		}

		/** Core 08.12: the slot is held by the full set the bot wears (only its part goes there). */
		public boolean locked(String slot)
		{
			return (outfit != null) && outfit.target().isLocked(slot);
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
		final int set = g == null ? 0 : planSetOf(p, g, g.grade());
		return (set == 0) && (g != null) ? planSetOf(p, g, planGrade(p, g, Integer.MAX_VALUE)) : set;
	}

	/** ADR-0077: {@link #planSet(Profile, AiData.Gear)} at a level - by the grade the piece counts as there ({@link #planGrade}). */
	public static int planSet(Profile p, AiData.Gear g, int level)
	{
		return g == null ? 0 : planSetOf(p, g, planGrade(p, g, level));
	}

	/** The armor slots {@link #planGrade} is about. */
	private static final Set<String> BODY_SLOTS = Set.of("chest", "legs", "head", "gloves", "feet");

	/**
	 * ADR-0077 (owner quiz 16.12: "Devotion for the battle mages until C"): the grade a piece counts as - a No grade armor piece the D row of the
	 * bot's plan names is a D piece from the level of D on; everything else - its own grade.
	 */
	static int planGrade(Profile p, AiData.Gear g, int level)
	{
		if ((p == null) || (g.grade() != 0) || !BODY_SLOTS.contains(g.slot()) || (gradeForLevel(level) < 1))
		{
			return g.grade();
		}
		final AiData.GearPlan d = p.plan(1);
		return (d != null) && (d.set1().contains(g.id()) || d.set2().contains(g.id())) ? 1 : 0;
	}

	private static int planSetOf(Profile p, AiData.Gear g, int grade)
	{
		final AiData.GearPlan plan = (p == null) || (p.role().isEmpty() && (p.outfit() == null)) ? null : p.plan(grade);
		if (plan == null)
		{
			return (p != null) && p.mage() && castSetParts().contains(g.id()) ? 1 : 0;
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

	/**
	 * Core 08.12 (owner quiz 08.12: "a set is not broken"): a piece worth getting for its slot - not a loose piece for a slot the worn
	 * full set holds (a part of the plan's set 1 / 2 is: the new set is gathered in the bag and put on whole) - and not a second one
	 * when the bag already holds a part for that slot (of the worn set or of a plan set: set 1 and set 2 are never gathered together).
	 */
	public static boolean slotOpen(Profile p, AiData.Gear g)
	{
		if ((p == null) || (g == null) || !p.locked(g.slot()))
		{
			return true;
		}
		if (planSet(p, g) <= 0)
		{
			return false;
		}
		final Integer setPart = p.outfit().target().locked().get(g.slot());
		for (int id : p.outfit().bag())
		{
			final AiData.Gear b = AiData.getGear(id);
			if ((b != null) && b.slot().equals(g.slot()) && (((setPart != null) && (setPart == id)) || (planSet(p, b) > 0)))
			{
				return false;
			}
		}
		return true;
	}

	/** Equipment value: grade first, then the class plan (kind, set), then stats, then price; 0 = not usable (wrong kind/type/grade, sealed). */
	public static long score(AiData.Gear g, Profile p, int level)
	{
		if ((g == null) || g.sealed() || (g.grade() > gradeForLevel(level)))
		{
			return 0;
		}
		final int counted = planGrade(p, g, level); // ADR-0077.
		final long base = rawScore(g, p, counted);
		if ((base <= 0) || g.slot().equals("weapon"))
		{
			return base;
		}
		final int set = planSetOf(p, g, counted);
		return base + (set == 1 ? PLAN_SET_BONUS_1 : set == 2 ? PLAN_SET_BONUS_2 : 0);
	}

	/** Core 14.11: score bonus of a weapon with a special ability over the same weapon without it. */
	private static final long SA_BONUS = 20_000L;
	/**
	 * Core 06.12c (owner quiz 06.12): an epic jewel (AiGearGift.EPIC) over any jewel of its grade - below {@link #PLAN_SET_BONUS_2}, so
	 * {@link #wornSet} never takes a jewel for a part of a set, and below a grade step, so a higher grade still wins.
	 */
	static final long EPIC_BONUS = 200_000_000L;

	/** @param counted the grade the piece counts as ({@link #planGrade}) */
	private static long rawScore(AiData.Gear g, Profile p, int counted)
	{
		final int[] st = AiData.gearStats(g.id());
		final long grade = counted * 1_000_000_000L;
		switch (g.slot())
		{
			case "weapon":
			{
				// Core 08.12 (owner quiz 08.12): a weapon of the class table's list of its grade over any other (any kind, no caster penalty).
				final AiData.Bestow sa = AiData.bestowOf(g.id());
				final long listed = p.outfit() == null ? -1 : p.outfit().weaponBonus(g.grade(), sa != null ? sa.weapon() : g.id(), sa != null ? sa.sa() : null);
				if (listed >= 0)
				{
					return grade + listed + ((p.mage() ? st[1] : st[0]) * 1_000L) + (g.price() / 1_000) + (sa != null ? SA_BONUS : 0);
				}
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
				// Core 08.12: the armor type of the variant the bot picked for the grade; a typed piece of another type is no use.
				final String type = p.armorFor(counted);
				if ((!g.atype().isEmpty() && !g.atype().equals(type)) || ((p.outfit() != null) && p.outfit().foreign(g.id(), type)))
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
				// Core 06.12c (owner quiz 06.12: "an epic is a dream - swap the Tateossian for it"): an epic beats any jewel of its grade.
				// Core 08.12: with the class table - the group order of "jewels_common", the epics by "epic_order".
				final boolean epic = AiGearGift.EPIC.contains(g.id());
				return grade + (st[3] * 1_000L) + (g.price() / 1_000) + 1 + (p.outfit() != null ? AiOutfitFit.jewelBonus(g.id(), g.grade(), epic, EPIC_BONUS) : epic ? EPIC_BONUS : 0);
			}
			default:
			{
				final String type = p.armorFor(counted);
				if ((p.outfit() != null) && p.outfit().foreign(g.id(), type))
				{
					return 0; // Core 08.12: a piece of one armor type (kb "piece_type") never goes with another.
				}
				if (!g.atype().isEmpty() && !g.atype().equals("NONE") && !g.atype().equals(type))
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
	 * @param luxury ADR-0076 (owner quiz 16.12): the piece of {@code gmGear} exchanged for crystals in the Luxury Shop of Giran (item id), 0 - none
	 */
	public record TripPlan(Map<Integer, Integer> supplies, List<Integer> gmGear, List<Integer> crafts, boolean giran, int sellJunk, boolean warehouse, boolean market, String reason, int saveAdena, int fromBank, int supplyFromBank, boolean smith, boolean botMarket, int luxury)
	{
		public static final TripPlan NONE = new TripPlan(Map.of(), List.of(), List.of(), false, 0, false, false, "", 0, 0, 0, false, false);

		public TripPlan(Map<Integer, Integer> supplies, List<Integer> gmGear, List<Integer> crafts, boolean giran, int sellJunk, boolean warehouse, boolean market, String reason, int saveAdena, int fromBank, int supplyFromBank)
		{
			this(supplies, gmGear, crafts, giran, sellJunk, warehouse, market, reason, saveAdena, fromBank, supplyFromBank, false, false, 0);
		}

		/** The plan without the Luxury Shop. */
		public TripPlan(Map<Integer, Integer> supplies, List<Integer> gmGear, List<Integer> crafts, boolean giran, int sellJunk, boolean warehouse, boolean market, String reason, int saveAdena, int fromBank, int supplyFromBank, boolean smith, boolean botMarket)
		{
			this(supplies, gmGear, crafts, giran, sellJunk, warehouse, market, reason, saveAdena, fromBank, supplyFromBank, smith, botMarket, 0);
		}

		/** The trip goes to Giran - ADR-0076: for the Luxury Shop too. */
		@Override
		public boolean giran()
		{
			return giran || (luxury != 0);
		}

		/** ADR-0076: the gear bought for adena in a town (the steps GM_SHOP and GEAR_SHOP) - {@link #gmGear} without the piece of the Luxury Shop. */
		public List<Integer> townGear()
		{
			return luxury == 0 ? gmGear : gmGear.stream().filter(id -> id != luxury).toList();
		}

		public boolean isEmpty()
		{
			return supplies.isEmpty() && gmGear.isEmpty() && crafts.isEmpty() && (sellJunk == 0) && !warehouse && !market && !giran && !smith && !botMarket;
		}
		
		public TripPlan withoutJunk()
		{
			return new TripPlan(supplies, gmGear, crafts, giran, 0, warehouse, market, reason, saveAdena, fromBank, supplyFromBank, smith, botMarket, luxury);
		}

		/** R4-fix2: the GM shop list planned again after the junk was sold (30.10: Ulion sold a Gladius for 27 050 and bought a cap). */
		public TripPlan withGear(List<Integer> gear, int bank, int save, int luxuryPiece)
		{
			return new TripPlan(supplies, gear, crafts, giran, sellJunk, warehouse, market, reason, save, bank, supplyFromBank, smith, botMarket, luxuryPiece);
		}

		/**
		 * Core 14.11: the goal can be crafted now ({@code craftReady} - to Giran), a blacksmith job ({@code smith} - to Giran: gems,
		 * GM shop, blacksmith in one town), a bot sells missing goal items ({@code botMarket}). ADR-0076 (review 16.12): a trip that crafts
		 * the goal takes no piece of the Luxury Shop - the crystals are the craft's; the piece waits for the next trip.
		 */
		public TripPlan withCraft(boolean craftReady, boolean smithJob, boolean botDeal, String why)
		{
			final boolean g = giran || craftReady || smithJob;
			return new TripPlan(supplies, craftReady ? townGear() : gmGear, crafts, g, sellJunk, warehouse || craftReady, market, (reason + (why.isEmpty() ? "" : " " + why)).trim(), saveAdena, fromBank, supplyFromBank, smithJob, botDeal, craftReady ? 0 : luxury);
		}

		/** ADR-0087: the same trip, through Giran (the clan leader's level item at the Luxury trader while the GM shop is closed). */
		public TripPlan toGiran(String why)
		{
			return giran ? this : new TripPlan(supplies, gmGear, crafts, true, sellJunk, warehouse, market, (reason + (why.isEmpty() ? "" : " " + why)).trim(), saveAdena, fromBank, supplyFromBank, smith, botMarket, luxury);
		}

		/** Core 28.11b: the warehouse holds a better piece than the one worn (a burnt one, an empty slot) - the trip takes it out. */
		public TripPlan withWarehouse(String why)
		{
			return new TripPlan(supplies, gmGear, crafts, giran, sellJunk, true, market, (reason + (why.isEmpty() ? "" : " " + why)).trim(), saveAdena, fromBank, supplyFromBank, smith, botMarket, luxury);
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
	 * @param reagents Core 05.12: what the bot's skills and pet burn (ore, Cursed Bone, Energy Stone, crystals, the pet's shots) -> its
	 *            group and use per hour before the meter knows it (AiSocial.reagents); empty when nothing
	 * @param profByQuest A2 (owner quiz 14.12 evening): the bot earns the profession due by the class quests (AiQuest.prefersQuest) - the
	 *            weapon of the level's grade is bought before the saving for the fee (AiGearDeal.weaponFirst)
	 * @param spares A3 (owner quiz 14.12 evening): the item ids of the worn pieces whose enchant spare is nowhere (AiEnchantSpare.sparesToGet) -
	 *            bought after the gear on the money left (AiGearDeal.pickBuys) or a craft goal (AiCraft); empty when none
	 * @param luxuryOff ADR-0076: the Luxury Shop failed this bot lately (AiGearDeal.luxuryOff) - no way for a piece now
	 * @param craftCrystals ADR-0076: the D / C crystals of the bot's craft plan (AiMultisell.craftCrystals) - they pay for no armor / jewel of that shop
	 * The bag and the warehouse hold no gear the bot cannot put on (A2: AiSocial.countsAsGear).
	 */
	public record Snapshot(int level, Profile profile, int adena, Map<Integer, Integer> bag, Map<Integer, Integer> wh, long[] worn, int weaponGrade, boolean bow, int junk, int toStore, int tradeables, boolean full, long minutesSinceMarket, int travelReserve, int deathPenalty, int professionFund, Map<Integer, AiSupply.Use> reagents, boolean profByQuest, List<Integer> spares, boolean luxuryOff, Map<Integer, Integer> craftCrystals)
	{
		/** The snapshot of a bot without a craft plan (harnesses). */
		public Snapshot(int level, Profile profile, int adena, Map<Integer, Integer> bag, Map<Integer, Integer> wh, long[] worn, int weaponGrade, boolean bow, int junk, int toStore, int tradeables, boolean full, long minutesSinceMarket, int travelReserve, int deathPenalty, int professionFund, Map<Integer, AiSupply.Use> reagents, boolean profByQuest, List<Integer> spares, boolean luxuryOff)
		{
			this(level, profile, adena, bag, wh, worn, weaponGrade, bow, junk, toStore, tradeables, full, minutesSinceMarket, travelReserve, deathPenalty, professionFund, reagents, profByQuest, spares, luxuryOff, Map.of());
		}

		/** The snapshot of a bot the Luxury Shop is open for. */
		public Snapshot(int level, Profile profile, int adena, Map<Integer, Integer> bag, Map<Integer, Integer> wh, long[] worn, int weaponGrade, boolean bow, int junk, int toStore, int tradeables, boolean full, long minutesSinceMarket, int travelReserve, int deathPenalty, int professionFund, Map<Integer, AiSupply.Use> reagents, boolean profByQuest, List<Integer> spares)
		{
			this(level, profile, adena, bag, wh, worn, weaponGrade, bow, junk, toStore, tradeables, full, minutesSinceMarket, travelReserve, deathPenalty, professionFund, reagents, profByQuest, spares, false);
		}

		/** The snapshot without the skills' reagents (harnesses). */
		public Snapshot(int level, Profile profile, int adena, Map<Integer, Integer> bag, Map<Integer, Integer> wh, long[] worn, int weaponGrade, boolean bow, int junk, int toStore, int tradeables, boolean full, long minutesSinceMarket, int travelReserve, int deathPenalty, int professionFund)
		{
			this(level, profile, adena, bag, wh, worn, weaponGrade, bow, junk, toStore, tradeables, full, minutesSinceMarket, travelReserve, deathPenalty, professionFund, Map.of());
		}

		/** The snapshot of Core 05.12 (the reagents; the profession bought, no spare wanted). */
		public Snapshot(int level, Profile profile, int adena, Map<Integer, Integer> bag, Map<Integer, Integer> wh, long[] worn, int weaponGrade, boolean bow, int junk, int toStore, int tradeables, boolean full, long minutesSinceMarket, int travelReserve, int deathPenalty, int professionFund, Map<Integer, AiSupply.Use> reagents)
		{
			this(level, profile, adena, bag, wh, worn, weaponGrade, bow, junk, toStore, tradeables, full, minutesSinceMarket, travelReserve, deathPenalty, professionFund, reagents, false, List.of());
		}

		/** Core 08.11: the same bag taken as not full (a town trip could not lighten it - AiTrip waits before trying again). */
		public Snapshot withoutFull()
		{
			return new Snapshot(level, profile, adena, bag, wh, worn, weaponGrade, bow, junk, toStore, tradeables, false, minutesSinceMarket, travelReserve, deathPenalty, professionFund, reagents, profByQuest, spares, luxuryOff, craftCrystals);
		}

		/** ADR-0076: the same bot without the Luxury Shop (its crystals go into one piece a trip - AiGearDeal.pickBuys). */
		Snapshot withoutLuxury()
		{
			return new Snapshot(level, profile, adena, bag, wh, worn, weaponGrade, bow, junk, toStore, tradeables, full, minutesSinceMarket, travelReserve, deathPenalty, professionFund, reagents, profByQuest, spares, true, craftCrystals);
		}

		/** ADR-0076: the same bot without these pieces of its bag (the crystals of the shot kit - AiShotKit.bagCrystals). */
		Snapshot without(Map<Integer, Integer> spent)
		{
			final Map<Integer, Integer> left = new HashMap<>(bag);
			spent.forEach((id, n) -> left.computeIfPresent(id, (k, v) -> v > n ? v - n : null));
			return new Snapshot(level, profile, adena, left, wh, worn, weaponGrade, bow, junk, toStore, tradeables, full, minutesSinceMarket, travelReserve, deathPenalty, professionFund, reagents, profByQuest, spares, luxuryOff, craftCrystals);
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
	/** Core 15.11: blessed spiritshots No grade .. S - the mages' shot (Core 05.12: bought like everything else). */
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
	/** The GM shop NPC (Core 05.12: it sells the consumables to the bots and the players alike, at the reference price). */
	public static final int GM_SHOP_NPC = 50100;

	/**
	 * Core 27.11f (user 27.11: "two mages fighting with their fists for half an hour"; quiz round 7): Mana Potion (skill 10001: +100 MP at
	 * once, reuse 0.5 s) - sold in the GM shop at {@value #MANA_PRICE} (was 20 000 and for the Bishops only), drunk in a fight with
	 * players, in a siege and at a raid boss (AiRaid.drinkMana). Core 07.12b (user quiz 07.12): a mystic buys them as a line of the
	 * consumables (AiSupply.catalogue) and on a hunt drinks one only in a fight it cannot leave at AiMana.REST_AT of MP (AiHunt.manaFight).
	 */
	public static final int MANA_POTION = 728;
	public static final int MANA_PRICE = 3_000;
	/** Before a real siege (not the GM's test): a caster tops up to {@value #MANA_SIEGE_CASTER}, a fighter to {@value #MANA_SIEGE_FIGHTER} - bag money only. */
	public static final int MANA_SIEGE_CASTER = 500;
	public static final int MANA_SIEGE_FIGHTER = 200;
	/** A potion when MP falls below this share (%). */
	public static final int MANA_DRINK_PCT = 20;
	/** The one-time gift to every bot on the server (AiRevive.manaGift). */
	public static final int MANA_GIFT = 500;

	/**
	 * Core 05.12 (user quiz 05.12, round 3: "one price for everybody"): the consumables of the GM shop - shots and arrows of every grade,
	 * the pet's shots, the crystals D - S, Soul / Spirit Ore, Cursed Bone, Energy Stone, Einhasad's Holy Water, Phoenix Blood, the
	 * Summoning Crystal, Greater Healing / CP Potion, the Mana Potion, Gemstone C - sold to bots and players at the reference price
	 * (AiSupply.price; the Mana Potion - {@value #MANA_PRICE}). The same list is on its pages "Shots / Arrows" and "Ore / Potions"
	 * (kb/tools/gen_gmshop.py GM_CONSUMABLES).
	 */
	private static final Set<Integer> GM_CONSUMABLES = Set.of(1835, 1463, 1464, 1465, 1466, 1467, 2509, 2510, 2511, 2512, 2513, 2514, 3947, 3948, 3949, 3950, 3951, 3952, 17, 1341, 1342, 1343, 1344, 1345, 6645, 6646, 6647, 1458, 1459, 1460, 1461, 1462, 1785, 3031, 2508, 5589, 8874, 8873, 8615, 1539, 5592, 728, 2131);

	/** Core 05.12: what one piece costs in the GM shop (bots and players) - the reference price, the Mana Potion {@value #MANA_PRICE}; -1 - not sold there (G1a: or the shop is closed). */
	public static int gmBotPrice(int itemId)
	{
		return !isGmShopItem(itemId) ? -1 : AiGmStock.custom() ? (int) Math.min(Integer.MAX_VALUE, AiGmShop.botPrice(itemId)) : AiSupply.price(itemId);
	}

	/** Core 05.12: a consumable the GM shop sells (to everybody, for adena); G1a (owner 14.12): none while life.ini GmShop is false. */
	public static boolean isGmShopItem(int itemId)
	{
		if (AiGmStock.custom())
		{
			return AiGmShop.botPrice(itemId) >= 0; // ADR-1002: the owner's stock (page "GM shop") is the truth once it is saved.
		}
		return AiGmShop.open() && GM_CONSUMABLES.contains(itemId);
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
	 * What a bot pays a merchant for one item: the merchant's price. Core 05.12 (user quiz 05.12: no discounts): the ore costs the bots
	 * what it costs the players (Core 15.11b sold it to them at 1 adena).
	 */
	public static int botPrice(int itemId, int merchantPrice)
	{
		return merchantPrice;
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

	/** Soulshots / blessed spiritshots of any grade and the pet's shots (Core 05.12: was isFreeShot - nothing is free any more). */
	public static boolean isShot(int itemId)
	{
		if (AiPet.isPetShot(itemId))
		{
			return true;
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

	/** Core 15.11: the grade (0 = No grade .. 5 = S) of a soulshot / blessed spiritshot (ADR-1011: a plain spiritshot too), -1 if not one. */
	public static int shotGrade(int itemId)
	{
		for (int i = 0; i < SOULSHOTS.length; i++)
		{
			if ((SOULSHOTS[i] == itemId) || (BLESSED_SPIRITSHOTS[i] == itemId) || (SPIRITSHOTS[i] == itemId))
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
	private static final java.util.Set<Integer> BAG_SUPPLIES = new java.util.HashSet<>(List.of(SOE, 1060, 1061, 1539, 1835, 1463, 1464, 1465, 1466, 1467, 2509, 2510, 2511, 2512, 2513, 2514, 3947, 3948, 3949, 3950, 3951, 3952, 17, 1341, 1342, 1343, 1344, 1345, SOUL_ORE, SPIRIT_ORE, 57, HASTE_POTION, ALACRITY_POTION, MAGIC_HASTE_POTION, 8594, 8595, 8596, 8597, 8598, 8599, AiPet.BEAST_SOULSHOT, AiPet.BEAST_SPIRITSHOT, AiPet.BLESSED_BEAST_SPIRITSHOT, AiRevive.RES_SCROLL, AiRevive.BLESSED_RES_SCROLL, AiSignsRules.ANCIENT_ADENA, AiSignsRules.BLANK_SCROLL, 6360, 6361, 6362, 5901, 5591, 5592, MANA_POTION, 2508, 5589, 8874, 8873, 8615)); // Core 19.11c: CP potions too. Core 05.12: Cursed Bone, Energy Stone, Holy Water, Phoenix Blood, Summoning Crystal. // Core 19.11b: the Seven Signs goods stay in the bag. // Core 27.11f: the mana potions.
	private static final int MARKET_EVERY_MINUTES = 45;

	/** Core 28.11b: an item of the bag supplies (potions, shots, arrows, scrolls of escape, ore...) - AiBag keeps the ones of the bot's grade. */
	static boolean isBagSupply(int itemId)
	{
		return BAG_SUPPLIES.contains(itemId) || (itemId == GEMSTONE_C) || (itemId == AiRaid.STRATEGY_GUIDE);
	}
	
	/** @return the shot item id for the weapon grade (spiritshots for mages) */
	public static int shotFor(Profile p, int weaponGrade)
	{
		// Core 15.11 (user): the mages fire blessed spiritshots.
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
	
	/** Core 17.11 (user): Greater Healing Potion from {@value #GHP_LEVEL} (Core 05.12: paid like everything else, AiSupply). */
	public static final int GHP = 1539;
	public static final int GHP_LEVEL = 40;
	/** Core 19.11c (user 19.11 quiz): Greater CP Potion (200 CP), drunk in PvP (Core 05.12: paid, AiSupply group CP). */
	public static final int CP_POTION = 5592;
	/** CP Potion (50 CP) - drunk when there is no greater one (bought by players / looted). */
	public static final int CP_POTION_SMALL = 5591;

	/** HP potion for the level: Lesser Healing below 20, Healing below {@value #GHP_LEVEL}, Greater Healing from it (GM shop). */
	public static int potionFor(int level)
	{
		return level < 20 ? 1060 : level < GHP_LEVEL ? 1061 : GHP;
	}

	/** Core 18.11d (user quiz 18.11 #2): Gemstone C for the siege headquarters (Core 05.12: bought in the GM shop, AiSiege). */
	public static final int GEMSTONE_C = 2131;

	/** An arrow of any grade (Core 05.12: was isFreeArrow). */
	public static boolean isArrow(int itemId)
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
	 * ADR-0086 (owner report 19.12, "the red ones take their weapon off"): a weapon the core takes off at the first PK and never lets
	 * wear again - the two coupon sets of the datapack (Apprentice Adventurer's, Traveler's: "If one's PK count is 1 or more, it cannot be
	 * used", Player.checkItemRestriction). In the KB these are the weapons bought for a coupon that do not expire (a Shadow weapon expires
	 * and has no such condition); tools\pvp_karma_test compares the list with the datapack.
	 */
	static boolean pkLimited(AiData.Gear gear)
	{
		return (gear != null) && "weapon".equals(gear.slot()) && (gear.coupon() > 0) && (gear.temp() == 0);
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
					// ADR-0078 (owner quiz 17.12, the run of 17.12: 4 033 No grade / D recipes on the Market, none bought): a recipe of No grade
					// gear, and a D / No grade one nobody needs (no bot's goal, no BUY lot) - the merchant (AiMarket.toMerchant); top, C+ as before; a shot recipe only after its time on the Market (AiMarket.toMerchant with the owner, AiSocial.sortBag).
					if (AiMarket.toMerchant(itemId, wish))
					{
						return Use.SELL;
					}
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
	 * Core 16.11: a part / recipe a merchant may get when the warehouse has no free slot for it - not top, every product below D
	 * (resource recipes, No grade gear; G1b, owner 14.12: the D / C parts and recipes are the bots' craft goals now, never merchant's junk).
	 * Materials, crystals, gems and ore never: they are the crafters' stock. ADR-0078 (owner quiz 17.12): a recipe nobody needs goes to the
	 * merchant anyway ({@link #use} - AiMarket.toMerchant); this rule is left for what stays in the warehouse - the recipes of C+ non-gear
	 * products, the No grade resources somebody needs - and for the parts; the shot recipes not by this rule (owner 17.12: dear recipes) - only after their time on the
	 * Market, unsold and with no demand (AiMarket.toMerchant with the owner).
	 */
	public static boolean cheapGood(int itemId)
	{
		final AiData.Good good = AiData.getGood(itemId);
		if ((good == null) || good.top() || !("part".equals(good.cls()) || "recipe".equals(good.cls())))
		{
			return false;
		}
		final AiMarket.RecipeFate fate = AiMarket.recipeFate(itemId);
		if ((fate == AiMarket.RecipeFate.SHOTS) || (fate == AiMarket.RecipeFate.UNKNOWN)) // UNKNOWN: the KB (AiKb) not loaded yet - the shot packages are known by name only (review 17.12).
		{
			return false; // ADR-0078 (owner 17.12: "the soulshot and spiritshot recipes are dear in the usual game"): not for a full warehouse - only after its time on the Market (AiMarket.toMerchant with the owner).
		}
		for (int product : good.products())
		{
			final AiData.Gear g = AiData.getGear(product);
			if ((g != null) && (g.grade() >= AiCraft.CRAFT_FROM))
			{
				return false;
			}
		}
		return true;
	}
	
	/** Asking price in the bot's private store (the bot's greed unknown - the middle greed 0.5 for the GM shop cap). */
	public static int askPrice(int itemId)
	{
		return askPrice(itemId, 0.5);
	}

	/**
	 * Asking price in the bot's private store. Owner report 11.12 (quiz 11.12): an item the GM shop sells - under the live GM shop price
	 * by the bot's {@code greed} (AiBazaar.gmCapped: 75 % at greed 0 .. 95 % at greed 1); a lower price stays.
	 */
	public static int askPrice(int itemId, double greed)
	{
		return (int) AiBazaar.gmCapped(itemId, 0, storePrice(itemId), greed);
	}

	/** The private store's price rule before the GM shop cap (goods: value x 1.2, at least 100; gear: 80 % sealed / 90 %; unknown 1 000). */
	public static int storePrice(int itemId)
	{
		final AiData.Good good = AiData.getGood(itemId);
		if (good != null)
		{
			return Math.max(100, (int) (good.value() * 1.2));
		}
		final AiData.Gear gear = AiData.getGear(itemId);
		return gear == null ? 1000 : (int) (gear.price() * (gear.sealed() ? 0.8 : 0.9));
	}

	/**
	 * Highest price the bot pays for an item it needs (others' stores). Owner report 11.12 (quiz 11.12), assumption of the lead: an item the
	 * GM shop sells - under the live GM shop price (the cap at greed 1, 95 %; the cap of +0 also for an enchanted piece).
	 */
	public static int maxBuyPrice(int itemId)
	{
		final AiData.Good good = AiData.getGood(itemId);
		final int value = good != null ? good.value() : AiData.getGear(itemId) != null ? AiData.getGear(itemId).price() : 0;
		return (int) AiBazaar.gmCapped(itemId, 0, Math.min(Integer.MAX_VALUE, (long) (value * 1.6)), 1.0);
	}
	
	// ---------------------------------------------------------------- craft goals (top B-S gear)
	
	/**
	 * The bot's craft goal and what is still missing (item id -> count). Core 14.11 (AiCraft): {@code recipe} - the recipe of the goal
	 * (0 = none), {@code item} - the piece worn in the end, {@code keep} - every ingredient of the goal (kept, never sold); Core 26.11b:
	 * {@code stock} - the recipes and key parts of the next grade the bot hoards before it may wear it (S from Lv 70; the quests, the
	 * Market), all of the next grade's ingredients are in {@code keep} too. Core 06.12c (owner quiz 06.12, AiCraftChain): {@code missing} - the
	 * goal's leaves of the Resource Crafter chain; {@code make} - the intermediates the Resource Crafter makes, the goal's first, then the
	 * plan's; {@code plan} - item -> count the whole plan (the goal, the other pieces of the set, the weapon, the jewels) takes from the stocks:
	 * kept by count, only the surplus over it is sold.
	 */
	public record Wish(Map<Integer, Integer> missing, List<String> targets, int recipe, int item, java.util.Set<Integer> keep, Map<Integer, Integer> stock, Map<Integer, Integer> make, Map<Integer, Integer> plan)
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

		/** Core 06.12c: a goal without the chain (no intermediates to make, no plan kept by count). */
		public Wish(Map<Integer, Integer> missing, List<String> targets, int recipe, int item, java.util.Set<Integer> keep, Map<Integer, Integer> stock)
		{
			this(missing, targets, recipe, item, keep, stock, Map.of(), Map.of());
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
		return wishlist(s, bot, -1);
	}

	/**
	 * Core 06.12c (owner quiz 06.12: "the jewels by the means"): the craft goal with the bot's income.
	 * @param income adena per hour the bot earns (AiSupply.Rates.income; below 0 - not known yet)
	 */
	public static Wish wishlist(Snapshot s, String bot, double income)
	{
		if ((s.profile() != null) && !s.profile().role().isEmpty() && (s.profile().plan(AiCraft.CRAFT_FROM) != null))
		{
			return AiCraft.wish(s, bot, income);
		}
		return topWishlist(s);
	}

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
	
	/**
	 * Zones where the wished items drop or are spoiled (bonus in AiRoutes.chooseZone).
	 * @param canSpoil ADR-0108 (owner quiz 24.12): the bot knows Spoil - without it a zone where the item is only spoiled is no place for it
	 */
	public static java.util.Set<Integer> wishZones(Wish wish, boolean canSpoil)
	{
		final java.util.Set<Integer> zones = new java.util.HashSet<>();
		for (int itemId : wish.missing().keySet()) // Core 14.11: what the goal lacks, not what it keeps.
		{
			final AiData.Good good = AiData.getGood(itemId);
			if ((good != null) && !good.cls().equals("crystal") && !good.cls().equals("gem"))
			{
				for (int[] z : good.zones())
				{
					if (canSpoil || !onlySpoiled(itemId, z[0]))
					{
						zones.add(z[0]);
					}
				}
			}
		}
		return zones;
	}

	/** ADR-0108: every monster the KB names for the item in this zone gives it to Spoil only (no monster named there - not known, {@code false}). */
	private static boolean onlySpoiled(int itemId, int zoneId)
	{
		boolean spoiled = false;
		for (AiData.FarmMob m : AiData.getFarmMobs(itemId))
		{
			if (m.zoneId() == zoneId)
			{
				if (!m.spoil())
				{
					return false;
				}
				spoiled = true;
			}
		}
		return spoiled;
	}
	
	// ---------------------------------------------------------------- the trip
	
	/**
	 * Decides whether a trip to town is worth it now and what to do there: supplies, GM shop gear, crafts (materials from the
	 * bag and the warehouse), selling junk, storing valuables, a market session in Giran.
	 */
	/** ADR-0107: a Shadow weapon with fewer minutes of wear left is no spare - a fresh one is taken for a coupon before the bot leaves the town. */
	static final int SHADOW_FRESH_MIN = 20;

	/** ADR-0107: a bot that stays in a peace zone this long takes its Shadow weapon off (a run through the town does not), ms. */
	static final long SHADOW_REST_MS = 20_000L;

	/**
	 * ADR-0107 (pure): the item a coupon should buy - the best of the role ({@link #score}: the kind of the role, the grade of the level) that
	 * beats the LASTING item of its slot ({@code lasting}: AiSocial.lastingScores), 0 - the coupon is of no use now. The one rule "is the coupon
	 * needed": the bag keeps it, the warehouse gives it back, the trip trades it. How many the bot holds already is asked apart.
	 * @param pkKills with a PK the core lets nobody wear the PK-limited pieces ({@link #pkLimited})
	 */
	static int couponProduct(Profile profile, int level, int pkKills, AiData.Coupon c, long[] lasting)
	{
		if ((c == null) || (profile == null))
		{
			return 0;
		}
		int best = 0;
		long bestScore = 0;
		for (int id : c.products())
		{
			final AiData.Gear g = AiData.getGear(id);
			final long sc = slotOpen(profile, g) && ((pkKills <= 0) || !pkLimited(g)) ? score(g, profile, level) : 0; // Core 08.12: not into a slot of the worn set.
			if (sc > bestScore)
			{
				bestScore = sc;
				best = id;
			}
		}
		if (best == 0)
		{
			return 0;
		}
		final int slot = worstSlot(AiData.getGear(best).slot(), lasting);
		return (slot >= 0) && (bestScore > lasting[slot]) ? best : 0;
	}

	/** ADR-0107: the Shadow weapons a bot leaves a town with - the one it wears out and a whole spare. */
	static final int SHADOW_SPARES = 2;

	/**
	 * ADR-0107 (owner of this copy 24.12), pure: is it time to trade a coupon. In a town the bot always has a whole spare beside the weapon it
	 * wears out ({@link #SHADOW_SPARES} with {@link #SHADOW_FRESH_MIN} minutes or more: the worn one below that - two new ones). Outside it does
	 * not run for a spare: only when no weapon with that many minutes is left at all. The coupon's grade is above the lasting weapon's.
	 * @param fresh the Shadow weapons of the coupon's grade or higher with enough minutes left
	 */
	static boolean couponDue(boolean town, int fresh, int productGrade, int lastingGrade)
	{
		return (fresh < (town ? SHADOW_SPARES : 1)) && (productGrade > lastingGrade);
	}

	/** ADR-0107 (owner of this copy 24.12), pure: which Shadow weapon is worn out first - the higher grade, then the one begun (fewer minutes left). */
	static boolean shadowFirst(int grade, int mana, int otherGrade, int otherMana)
	{
		return grade != otherGrade ? grade > otherGrade : mana < otherMana;
	}

	/**
	 * ADR-0107 (owner of this copy 24.12: "standing in a town or running over the market - take the Shadow weapon off, do not waste its mana"),
	 * pure: 1 - put it on, -1 - take it off, 0 - as it is. The core burns a minute of wear only while the weapon is worn.
	 * @param worn a Shadow weapon is in the hand; {@code peaceMs} - how long the bot is in the peace zone
	 */
	static int shadowStep(boolean worn, boolean peace, long peaceMs, boolean fighting)
	{
		if (peace && !fighting)
		{
			return worn && (peaceMs >= SHADOW_REST_MS) ? -1 : 0;
		}
		return worn ? 0 : 1;
	}

	/**
	 * Core 08.11: hours of Shadow weapons the bag holds (spares and their coupons) that cover the weapon slot - the armor first then. ADR-0107
	 * (owner of this copy 24.12: "3 hours is little"): by the experience rate ({@link #shadowCoverFor}), set by AiBotManager.
	 */
	private static volatile int _shadowCoverHours = 6;

	static int shadowCoverHours()
	{
		return _shadowCoverHours;
	}

	static void setXpRate(double rateXp)
	{
		_shadowCoverHours = shadowCoverFor(rateXp);
	}

	/** ADR-0107, pure: x10 and more - 6 hours, x5 to below x10 - 12, below x5 - 24. */
	static int shadowCoverFor(double rateXp)
	{
		return rateXp >= 10 ? 6 : rateXp >= 5 ? 12 : 24;
	}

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
		return planTrip(s, SAVE_SHARE, AiSupply.Rates.NONE);
	}

	/** Without the bot's meter (harnesses): the consumables by their default use. */
	public static TripPlan planTrip(Snapshot s, int saveShare)
	{
		return planTrip(s, saveShare, AiSupply.Rates.NONE);
	}

	/**
	 * @param saveShare share (%) of the free adena saved for crafts on this trip - from the career strategy (AiCareer.saveShare, R4)
	 * @param rates Core 05.12: the bot's measured use of its consumables and its income (AiSupply.Meter)
	 */
	public static TripPlan planTrip(Snapshot s, int saveShare, AiSupply.Rates rates)
	{
		return planTrip(s, saveShare, rates, false);
	}

	/**
	 * @param weaponUnsold ADR-0074 (review 16.12): nobody in reach sold the bot its weapon lately (AiTripGear.weaponUnsold) - its price is not kept from
	 *            the consumables meanwhile
	 */
	public static TripPlan planTrip(Snapshot s, int saveShare, AiSupply.Rates rates, boolean weaponUnsold)
	{
		final Profile p = s.profile();
		final Map<Integer, Integer> buy = new LinkedHashMap<>();
		// 0. Money for the road first (R1): the gatekeeper to the next hunting zone is never spent on supplies.
		final int cash0 = Math.max(0, s.adena() - s.travelReserve());
		// Core 08.11: the essentials may be paid from the warehouse too - Core 05.12: only the first hour of HP potions, shots / arrows
		// and the pet's supplies (AiSupply.BANK_HOURS); what the bag cannot pay is taken out before the shop (TripPlan.supplyFromBank).
		final int bank0 = s.wh().getOrDefault(57, 0);
		// ADR-0074 (owner quiz 16.12: "enough for a weapon of its grade - it goes to town at once and buys"): the price of that weapon is kept from
		// the consumables and the scrolls, they are paid from the rest (0 - no weapon is bought now).
		final long money = (long) cash0 + bank0;
		final int hold = weaponUnsold ? 0 : (int) Math.min(Math.min(money, Integer.MAX_VALUE), AiGearDeal.weaponHold(s));
		final int supplyCash = (int) Math.min(cash0, money - hold);
		final int supplyBank = (int) Math.min(bank0, money - hold - supplyCash);
		final int supplyMoney = (int) Math.min(Integer.MAX_VALUE, money - hold);
		int budget = supplyMoney;
		final StringBuilder why = new StringBuilder();
		final Map<Integer, Integer> counts = new HashMap<>(s.bag());
		s.wh().forEach((k, v) -> counts.merge(k, v, Integer::sum));
		// 1. Core 05.12 (user quiz 05.12): the consumables - HP / CP potions, the weapon's shots, the bow's arrows, the pet's supplies, the
		// reagents of the skills - in hours of the bot's own use, every one paid at its price, at most SupplySharePercent % of the bag
		// beyond the first hour (AiSupply.plan). Was: Core 06.11 - 27.11b free shots / arrows / potions / crystals and 1-adena ore.
		final AiSupply.Plan supplies = AiSupply.plan(s, rates, supplyCash, supplyBank, false);
		supplies.buy().forEach((k, v) -> buy.merge(k, v, Integer::sum));
		budget -= (int) Math.min(Integer.MAX_VALUE, supplies.cost());
		if (!supplies.why().isEmpty())
		{
			why.append(' ').append(supplies.why());
		}
		budget = AiShotKit.plan(s, rates, buy, budget, why); // S (owner quiz 14.12): the GM shop closed - the shots nobody sells by a kit, at its cost.
		budget = want(buy, s.bag(), SOE, 4, budget, why); // R4-fix2: 4 (bought below 2) - the escape scroll saves lives now (AiHunt.panic).
		// ADR-0112 + ADR-0117 (user of the copy 25.12: "the Devotion set first - with it the mage earns the adena for the scrolls sooner"):
		// while the first set of a mage is due, the scrolls wait for the trip after it.
		if ((s.level() >= AiGroup.MIN_LEVEL) && AiFirstSet.due(s).isEmpty())
		{
			// ADR-0117 (owner 25.12: "everyone always has resurrection scrolls; fewer than 20 - topped up to 20 on a town trip"); was 5,
			// bought below 3, from level 20 (Core 19.11). The count is looked at only here, on a trip - it starts none (tripNeed).
			// At most half of the money left: the scroll costs as much as six escape scrolls, and the penalty scrolls come next.
			// ADR-1011 (owner quiz 01.01.2027: "saves on the scrolls"): a bot not dressed yet carries AiThrift.RES_CARRY of them.
			final int part = budget / 2;
			budget = (budget - part) + want(buy, s.bag(), AiRevive.RES_SCROLL, (AiThrift.on(s) ? AiThrift.RES_CARRY : AiRevive.RES_CARRY) - s.bag().getOrDefault(AiRevive.BLESSED_RES_SCROLL, 0), part, why, true);
		}
		// Core 15.11 (user 15.11: "buy Scroll: Recovery of your level and take the death penalty off"; 15.11 night: 1 050 deaths, the
		// penalty at a death was 7-10 on average - P. Atk x0.41-0.47, P. Def x0.53-0.59, 410 trips "штраф смерти" bought 10 scrolls in
		// all: at most 3 a trip from a sixth of the bag money, a B / A scroll costs 28 000 / 48 000): the whole penalty is an essential
		// now - one scroll per level, from the bag and the bank, up to 80% of what is left after potions, shots and escape scrolls.
		final int recoveryId = recoveryFor(s.level());
		final AiData.Supply recovery = AiData.getSupply(recoveryId);
		final int scrolls = s.deathPenalty() - s.bag().getOrDefault(recoveryId, 0);
		if ((scrolls > 0) && buyable(recovery))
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
		final int essentials = supplyMoney - budget;
		final int supplyFromBank = Math.max(0, Math.min(bank0, essentials - cash0));
		budget = Math.max(0, cash0 - essentials);
		if (supplyFromBank > 0)
		{
			why.append(" (").append(supplyFromBank).append(" from the bank for supplies)");
		}
		// Core 07.12b (user quiz 07.12): the mana potions are a line of the consumables (AiSupply.catalogue, the mystics, along the way
		// only) - the old top-up to 20 of every class here (Core 27.11f) is gone: two buyers in one trip.
		// 0b. Savings for future crafts (user rule): SAVE_SHARE% of the free adena goes to the warehouse on every trip,
		// supplies and gear are bought from the rest. Before this rule shots took up to 70% and nothing was ever saved.
		// R4-fix2: no weapon or no body armor - gear first, the bank waits (30.10: bots ran naked while 40% went to the warehouse).
		// N1: saving for a profession - the money stays in the bag (the Class Manager takes it from there), nothing goes to the bank.
		// Core 08.11: after the essentials (was before them - the bag kept too little for shots and buffs); money taken out of the bank
		// for supplies on this trip is not put back. The bag keeps the buff money of the level (AiBuffs.walletFor).
		final int saving = (s.worn()[0] == 0) || (s.worn()[1] == 0) || (s.professionFund() > 0) || (supplyFromBank > 0) || (hold > 0) ? 0 : saveShare; // ADR-0074: the weapon is bought now - its shots from what is left.
		final int save = (Math.max(0, budget - AiBuffs.walletFor(s.level())) * Math.max(0, Math.min(90, saving))) / 100;
		final int saveAdena = save >= MIN_SAVE ? save : 0;
		budget -= saveAdena;
		if (s.travelReserve() > 0)
		{
			why.append(" (").append(s.travelReserve()).append(" kept for the road)");
		}

		// 2. Gear: crafts first (bag + warehouse), then the GM shop or a merchant (G1b: TripPlan.gmGear - the gear bought in town, AiTripGear).
		// R4-fix2b (user): the bank is the gear fund - the bot dresses as it levels (No grade, then D, C... of its class; the GM shop
		// sells up to C at half price, B and up come from crafts and the market, R5). Fund = the free adena of this trip (the share it
		// would save included) + the adena in the warehouse.
		final int bank = bank0 - supplyFromBank;
		final int cash = budget + saveAdena;
		final int fund = cash + bank;
		final int reserve = Math.min(budget / 5, 200_000);
		// ADR-0074 (owner quiz 16.12: "the weapon first"): the crafts leave the money kept for the weapon; the jewels wait for it.
		final int craftBudget = hold > 0 ? Math.min(budget - reserve, fund - hold) : budget - reserve;
		final List<Integer> crafts = pickCrafts(s.level(), p, counts, s.worn(), craftBudget, why, (id, fee) -> !AiGearDeal.jewelWaits(s, id, fee));
		for (int id : crafts)
		{
			budget -= AiData.getRecipe(id).fee();
		}
		final long[] planned = s.worn().clone();
		if (p.outfit() != null)
		{
			// Core 08.12: a set part gathered in the bag. A2: s.bag() holds no gear the bot cannot put on (AiSocial.countsAsGear).
			AiOutfitFit.raiseByBag(planned, s.bag().keySet(), id -> score(AiData.getGear(id), p, s.level()), id -> AiData.getGear(id) == null ? null : AiData.getGear(id).slot());
		}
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
		// ADR-0076 (second pass, "leave the craft as it is"): a trip with a craft takes no piece of the Luxury Shop - its crystals may be the craft's; the
		// crystals of the shot kit pay for none either. A weapon of that shop alone waits for the next trip then: its price stays out of the gear money,
		// the crystals go into no other piece.
		final Snapshot afterKit = s.without(AiShotKit.bagCrystals(s, rates, buy));
		final Snapshot gearOf = crafts.isEmpty() && (AiGearDeal.weaponToBuy(afterKit) || !AiGearDeal.weaponToBuy(s)) ? afterKit : s.withoutLuxury();
		final int waits = (hold > 0) && !AiGearDeal.weaponToBuy(gearOf) ? hold : 0;
		// N1 (31.10: 15 of 19 bots had no profession - everything went on gear): the profession fee due soon is not gear money.
		final int gearFund = Math.max(0, budget + saveAdena + bank - reserve - s.professionFund() - waits); // Crafts fees already left the budget.
		// A2 (owner quiz 14.12 evening): the profession earned by the class quests - the weapon of the level's grade before the saving for it.
		final int weaponFund = AiGearDeal.weaponFirst(s) ? Math.max(0, budget + saveAdena + bank - reserve - waits) : gearFund;
		// G1b (owner 14.12): the GM shop, a merchant, the Market or a craft goal - one way a piece and a slot (AiGearDeal; the rules of the
		// slot shares, the mage's set part and the saving for a weapon moved there as they were).
		final AiGearDeal.Buys buys = AiGearDeal.pickBuys(gearOf, counts, planned, gearFund, weaponFund, (long) budget + saveAdena + bank, why);
		final List<Integer> gm = buys.ids();
		final int gearCost = buys.cost();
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
		// A weapon of a higher grade bought now needs its shots right away - Core 05.12: one hour of them at the GM shop's price, from what
		// the bag keeps after the gear (the full stock comes with the next trip, the meter knows the new grade by then).
		int newWeaponGrade = s.weaponGrade();
		for (int id : gm)
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g != null) && g.slot().equals("weapon"))
			{
				newWeaponGrade = Math.max(newWeaponGrade, g.grade());
			}
		}
		if ((newWeaponGrade > s.weaponGrade()) && (p != null))
		{
			final int newShot = shotFor(p, newWeaponGrade);
			final int perHour = AiSupply.nice(p.mage() ? AiSupply.SPIRITSHOTS_PER_HOUR : AiSupply.SOULSHOTS_PER_HOUR);
			final int n = Math.min(Math.max(0, perHour - s.bag().getOrDefault(newShot, 0)), budget / Math.max(1, AiSupply.price(newShot)));
			if (n > 0)
			{
				buy.merge(newShot, n, Integer::sum);
				budget -= n * AiSupply.price(newShot);
				why.append(' ').append(itemName(newShot)).append(" x").append(n).append(" (the new weapon's grade)");
			}
		}
		// R4-fix2: buff potions last - only from money left after supplies and gear. ADR-1011: not while the bot is not dressed (AiThrift).
		if ((s.level() >= 10) && (budget >= BUFF_POTION_BUDGET) && !AiThrift.on(s))
		{
			budget = want(buy, s.bag(), HASTE_POTION, 4, budget - (BUFF_POTION_BUDGET / 2), why) + (BUFF_POTION_BUDGET / 2);
			budget = want(buy, s.bag(), p.mage() ? MAGIC_HASTE_POTION : ALACRITY_POTION, 4, budget - (BUFF_POTION_BUDGET / 2), why) + (BUFF_POTION_BUDGET / 2);
		}
		final Wish wish = wishlist(s);
		final int resCrafts = AiCraftChain.make(wish.make(), counts, Math.max(0, budget / 4)).crafts().size(); // Core 06.12c: the plan's intermediates.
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
		final boolean giran = !crafts.isEmpty() || market || (resCrafts >= 5) || (AiShotKit.planned(s, rates, buy) != null); // S: the kit at the Supply Crafter of Giran.
		final boolean anything = !buy.isEmpty() || !gm.isEmpty() || giran || warehouse;
		final int sell = (anything || (s.junk() >= 5)) ? s.junk() : 0;
		final int saved = saveLeft >= MIN_SAVE ? saveLeft : 0;
		if (saved > 0)
		{
			why.append(" (").append(saved).append(" to the bank for gear)");
		}
		return new TripPlan(buy, gm, crafts, giran, sell, warehouse || (sell > 0 && s.toStore() > 0), market, why.toString().trim(), saved, fromBank, supplyFromBank, false, false, buys.luxury());
	}
	
	/**
	 * R4-fix P3: does the bot NEED town? Only for supplies running out or a full bag (the 30.10 log: trips for "Soulshot x3",
	 * "Lesser Healing Potion x2", "buy Magic Ring"); gear, crafts, the bank and the market are done on the way, when the bot is
	 * in town anyway. A trip that cannot buy anything (no money, nothing to sell) is not needed either.
	 * @return the reason in words, or {@code null} (no trip)
	 */
	public static String tripNeed(Snapshot s)
	{
		return tripNeed(s, AiSupply.Rates.NONE);
	}

	/**
	 * Core 05.12 (user quiz 05.12): the consumables by AiSupply - a trip of its own when the weapon's shots / the arrows, the HP potions,
	 * the pet's supplies or the reagents of an attack skill fall below an eighth of the stock (at least 10 minutes of the bot's own use)
	 * and the money buys at least 10 minutes of them; the CP potions and the buffs' ore only along the way.
	 */
	public static String tripNeed(Snapshot s, AiSupply.Rates rates)
	{
		if (s.full())
		{
			return "сумка полная";
		}
		final int free = Math.max(0, s.adena() - s.travelReserve());
		final String supplies = AiSupply.need(s, AiShotKit.tripRates(s, rates), free, s.bank()); // S: a kit not one craft of which is paid starts no trip.
		if (supplies != null)
		{
			return supplies;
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
		final List<Integer> firstSet = AiFirstSet.due(s); // ADR-0112: the Devotion set of a mage is worth a trip.
		if (!firstSet.isEmpty() && plan.gmGear().containsAll(firstSet))
		{
			return "магу нужен первый сет - купить " + itemName(firstSet.get(0));
		}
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
				return "пора переодеться в " + AiData.GRADES.get(planGrade(s.profile(), g, s.level())) + "-грейд - купить " + g.name(); // R4-fix2b: dress as it levels.
			}
		}
		return null;
	}

	/** R4-fix P3: a need so urgent that the hourly limit of own trips does not apply. */
	public static boolean tripUrgent(Snapshot s)
	{
		return tripUrgent(s, AiSupply.Rates.NONE);
	}

	/**
	 * R4-fix2b (user): no potions / shots is urgent only after the bot DIED without them (AiCoach -> AiHunt.diedWithoutSupplies, checked by
	 * AiTrip); here a full bag, a heavy death penalty (2+: P. Atk x0.81, P. Def x0.83 - the next deaths come faster) and, Core 05.12,
	 * less than 10 minutes of a consumable that may start a trip (shots / arrows, HP potions, the pet's supplies, attack reagents).
	 */
	public static boolean tripUrgent(Snapshot s, AiSupply.Rates rates)
	{
		final boolean heavyPenalty = (s.deathPenalty() >= 2) && (recoveryAffordable(s) > 0);
		return s.full() || heavyPenalty || AiSupply.urgent(s, AiShotKit.tripRates(s, rates), Math.max(0, s.adena() - s.travelReserve()), s.bank()); // S: as tripNeed.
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
		if ((need <= 0) || !buyable(recovery))
		{
			return 0;
		}
		final long money = Math.max(0, s.adena() - s.travelReserve()) + (long) s.bank();
		return (int) Math.min(need, money / Math.max(1, recovery.price()));
	}

	/** Crafts possible right now with bag + warehouse (best item per slot, fee within the budget). */
	public static List<Integer> pickCrafts(int level, Profile p, Map<Integer, Integer> counts, long[] worn, int budget, StringBuilder why)
	{
		return pickCrafts(level, p, counts, worn, budget, why, (id, fee) -> true);
	}

	/**
	 * The same, only the pieces {@code allowed} (item id, the bot's fee) - ADR-0074 (owner quiz 16.12): the jewels wait while the weapon is behind
	 * (AiGearDeal.jewelWaits).
	 */
	public static List<Integer> pickCrafts(int level, Profile p, Map<Integer, Integer> counts, long[] worn, int budget, StringBuilder why, java.util.function.BiPredicate<Integer, Integer> allowed)
	{
		final List<Integer> crafts = new ArrayList<>();
		final long[] planned = worn.clone();
		final List<AiData.Gear> candidates = new ArrayList<>();
		for (AiData.Gear g : AiData.getAllGear())
		{
			if (!g.recipes().isEmpty() && (score(g, p, level) > 0) && (counts.getOrDefault(g.id(), 0) == 0) && slotOpen(p, g))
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
				if ((r != null) && hasAll(r, left) && (AiSocial.botCraftFee(r.fee()) <= budget) && allowed.test(g.id(), AiSocial.botCraftFee(r.fee()))) // Core 14.11: the bots' share of the fee.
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
	
	/**
	 * T1 (owner 14.12): a supply a trip can buy now - a merchant or the open GM shop sells it (AiGmShop.sellers), or the Luxury Shop while
	 * the GM shop is closed (AiTraders.counterPrice); what only the closed GM shop sold is not planned.
	 */
	private static boolean buyable(AiData.Supply s)
	{
		return (s != null) && (!AiGmShop.sellers(s.itemId(), s.sellers()).isEmpty() || (!AiGmShop.open() && (AiTraders.counterPrice(s.itemId()) > 0)));
	}

	/** Core 06.11: {@code add} = top up an item already on the list (potions bought in two rounds: a few first, the rest after the shots). */
	private static int want(Map<Integer, Integer> buy, Map<Integer, Integer> counts, int itemId, int keep, int budget, StringBuilder why, boolean add)
	{
		final AiData.Supply s = AiData.getSupply(itemId);
		if (!add || !buyable(s) || (counts.getOrDefault(itemId, 0) >= keep))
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
		if (!buyable(s) || (counts.getOrDefault(itemId, 0) >= (keep / 2)))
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
