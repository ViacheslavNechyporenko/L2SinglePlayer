/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * G1b (owner 14.12: "the D and C grade must craft too"): the phase of the bot's craft goal - which grade it crafts now for the armor, the
 * weapon and the jewels, the set it builds in that grade, the B path. Moved out of AiCraft (Core 26.11b - 26.11c) when the goals went down
 * to D: AiCraft stays the facade of the family (AiCraft / AiCraftGrade) - outside it AiCraft.* is called.
 * Logic (CLAUDE.md 2.3): no Mobius core API - AiBrain.Snapshot, the KB (AiData), AiSignsTrade.sealedOf.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The grade of the goal (Core 26.11b - 26.11c, G1b): one grade above what is worn, never above the grade of the level (D 20, C 40, B 52,
 * A 61, S 76); the goals start at {@link AiCraft#CRAFT_FROM} (D) for a bot of the D / C levels and at {@link AiCraft#GRADE_B} from 52 (as
 * before G1b: a bot of the B+ levels never aims at a D / C piece); the B path and the skip over B ({@link #armorTarget}).
 * ADR-0084 (owner 19.12): D and C are planned {@value #AHEAD_LEVELS} levels before they open ({@link #planGrade}: D from 10, C from 30 - once
 * every slot has the grade below); from {@value #D_STOP_LEVEL} no D piece is a goal ({@link #floorAt}).
 */
final class AiCraftGrade
{
	/** Core 26.11c: the armor slots of the set (the shield of a shield role) - everything but the weapon. */
	private static final String[] ARMOR =
	{
		"chest",
		"legs",
		"head",
		"gloves",
		"feet",
		"shield"
	};
	/** A grade (AiData.GRADES: NONE 0, D 1, C 2, B 3, A 4, S 5). */
	static final int GRADE_A = 4;
	/**
	 * Core 26.11c (user quiz 26.11: "10 % of the bots must craft through B without fail, so that B is on the market - the top B weapons
	 * too"): this share of the bots ({@link #throughB}) keeps the strict order C -> B -> A -> S, the whole set grade by grade.
	 */
	static final int THROUGH_B_PERCENT = 10;
	/** C grade (AiData.GRADES). */
	static final int GRADE_C = 2;
	/**
	 * ADR-0084 (owner 19.12: "most bots get the set and the weapon of the next grade before they reach its level"; B1 of 14.12: "the D goal from
	 * level 10"): this many levels before D or C opens the craft goals of a bot are of that grade already - it keeps the parts and recipes, buys
	 * on the Market, asks the elders, crafts the piece and holds it for the day it may wear it. B, A and S open at their own level as before
	 * (owner 19.12: "B, A and S may be the exception"; the S stock from AiCraft.STOCK_LEVEL is their early start).
	 */
	static final int AHEAD_LEVELS = 10;
	/** Core 15.11g: within this many levels of the next grade (B and up) its pieces are bought on the Market ({@link #nearNext}). */
	static final int NEAR_LEVELS = 3;
	/**
	 * ADR-0084 (owner 19.12: "an unfinished D set is not dropped at 40, but nobody walks in D after 45"): from this level no D piece is a craft
	 * goal ({@link #floorAt} - C) and a slot that holds D or better takes no other D piece ({@link #dStopped}).
	 */
	static final int D_STOP_LEVEL = 45;

	private AiCraftGrade()
	{
	}

	/**
	 * G1b: the lowest grade a goal of a bot of this level grade starts at - {@link AiCraft#CRAFT_FROM} (D) for the D / C levels (20-51),
	 * {@link AiCraft#GRADE_B} for the B+ levels (52+: the rule before G1b, the GM shop and the merchants sell up to C).
	 */
	static int floorFor(int levelGrade)
	{
		return levelGrade >= AiCraft.GRADE_B ? AiCraft.GRADE_B : AiCraft.CRAFT_FROM;
	}

	/** ADR-0084: {@link #floorFor} by the level - D below {@link #D_STOP_LEVEL}, C from it, B from the B levels. */
	static int floorAt(int level)
	{
		final int floor = floorFor(AiBrain.gradeForLevel(level));
		return (floor < GRADE_C) && (level >= D_STOP_LEVEL) ? GRADE_C : floor;
	}

	/** ADR-0084: the grade the goals of a bot are planned for - the grade of its level, or D / C within {@link #AHEAD_LEVELS} before it opens. */
	static int planGrade(int level)
	{
		final int now = AiBrain.gradeForLevel(level);
		final int soon = AiBrain.gradeForLevel(level + AHEAD_LEVELS);
		return (soon > now) && (soon <= GRADE_C) ? soon : now;
	}

	/** ADR-0084: the level a piece of the plan is valued at (AiBrain.score gives 0 above the level's grade) - the bot's own, or the one {@link #planGrade} opens at. */
	static int planLevel(int level)
	{
		return planGrade(level) > AiBrain.gradeForLevel(level) ? level + AHEAD_LEVELS : level;
	}

	/** ADR-0084: the bot gets the pieces of its next grade already - D / C within {@link #AHEAD_LEVELS}, B and up within {@link #NEAR_LEVELS}. */
	static boolean nearNext(int level)
	{
		final int now = AiBrain.gradeForLevel(level);
		return (planGrade(level) > now) || (AiBrain.gradeForLevel(level + NEAR_LEVELS) > now);
	}

	/**
	 * ADR-0084 (pure): a piece of this grade is not bought for a slot any more - the bot is of {@link #D_STOP_LEVEL} or above, the piece is
	 * below C and the slot holds D or better (a No grade or an empty slot still takes a D piece: better than nothing).
	 * @param wornScore the score of the piece worn in the slot (AiBrain.score, 0 - empty)
	 */
	static boolean dStopped(int level, int pieceGrade, long wornScore)
	{
		return (level >= D_STOP_LEVEL) && (pieceGrade < GRADE_C) && ((wornScore / 1_000_000_000L) >= AiCraft.CRAFT_FROM);
	}

	/**
	 * ADR-0084 (pure): a C goal of a bot of {@link #D_STOP_LEVEL} or above over a slot still below D - the goal skips D only because D is no
	 * goal any more; such a goal does not close its slot for a purchase (AiGearDeal.craftSlots): the D piece in between is still bought.
	 * @param wornScore the score of the piece worn in the slot (AiBrain.score, 0 - empty)
	 */
	static boolean overNoGrade(int level, int goalGrade, long wornScore)
	{
		return (level >= D_STOP_LEVEL) && (goalGrade == GRADE_C) && ((wornScore / 1_000_000_000L) < AiCraft.CRAFT_FROM);
	}

	/**
	 * ADR-0113 (pure; the participant's user 25.12: bots of 22-44 in starter shirts with 100 000+ adena): below {@link #D_STOP_LEVEL} a D goal
	 * over an armor slot (the shield too) that is empty or holds a No grade piece does not close it for a purchase - the bot wears what it can
	 * pay for while it gathers the D piece. The weapon and the jewels are not of this rule.
	 * @param wornScore the score of the piece worn in the slot (AiBrain.score, 0 - empty)
	 */
	static boolean armorMeanwhile(int level, int goalGrade, String slot, long wornScore)
	{
		return (level < D_STOP_LEVEL) && (goalGrade == AiCraft.CRAFT_FROM) && List.of(ARMOR).contains(slot) && ((wornScore / 1_000_000_000L) < AiCraft.CRAFT_FROM);
	}

	/**
	 * ADR-0084 (pure): the bot holds as many pieces of this slot and grade for its class as the slot has places (ear / finger - 2, the others -
	 * 1), in the bag and the warehouse - a piece it grows into is bought ahead once a place, not every one on sale (the window is
	 * {@value #AHEAD_LEVELS} levels for D / C now; was 3 for every grade, with no such check).
	 * @param bag item id -> count, the bag without the worn pieces
	 * @param bank item id -> count, the warehouse
	 */
	static boolean aheadHeld(AiBrain.Profile p, Map<Integer, Integer> bag, Map<Integer, Integer> bank, AiData.Gear g)
	{
		int places = 0;
		for (String slot : AiBrain.SLOTS)
		{
			places += slot.equals(g.slot()) ? 1 : 0;
		}
		int held = 0;
		for (Map<Integer, Integer> counts : List.of(bag, bank))
		{
			for (Map.Entry<Integer, Integer> e : counts.entrySet())
			{
				final AiData.Gear other = AiData.getGear(e.getKey());
				if ((other != null) && (e.getValue() > 0) && other.slot().equals(g.slot()) && (other.grade() == g.grade()) && (AiBrain.score(other, p, 99) > 0))
				{
					held += e.getValue();
				}
			}
		}
		return held >= Math.max(1, places);
	}

	/** The lowest grade worn over the slots (an empty slot 0); the shield only for a shield role. */
	private static int wornGrade(AiBrain.Snapshot s, String[] slots)
	{
		return wornGrade(s.profile(), s.worn(), slots);
	}

	private static int wornGrade(AiBrain.Profile p, long[] worn, String[] slots)
	{
		int min = Integer.MAX_VALUE;
		for (String slot : slots)
		{
			if (slot.equals("shield") && ((p == null) || !p.shield()))
			{
				continue;
			}
			final int si = AiBrain.worstSlot(slot, worn);
			if (si >= 0)
			{
				min = Math.min(min, (int) (worn[si] / 1_000_000_000L));
			}
		}
		return min == Integer.MAX_VALUE ? 0 : min;
	}

	/**
	 * Core 26.11b: the grade of the bot's set - the lowest grade worn over the set slots (weapon, chest, legs, head, gloves, feet, and the
	 * shield of a shield role); an empty slot is 0.
	 */
	static int setGrade(AiBrain.Snapshot s)
	{
		return wornGrade(s, AiCraft.SLOTS);
	}

	/** ADR-0074: the same by the profile and the worn scores alone (AiSocial.snapshot - before the snapshot is built). */
	static int setGrade(AiBrain.Profile p, long[] worn)
	{
		return wornGrade(p, worn, AiCraft.SLOTS);
	}

	/**
	 * Core 26.11c: the grade of the armor worn. ADR-0084 (owner quiz 19.12: "the D set is gathered - only the slots of the set"): the highest
	 * grade whose set of the bot's table is complete - every armor slot the chosen set of that row names ({@link #setSlots}) is worn at that
	 * grade or above, and so are the sets of the grades below it. A slot the set does not name (the gloves and boots beside Brigandine)
	 * holds nothing up - it is bought on the way. Was: the lowest grade over every armor slot (a bot in a full D set without D gloves had no
	 * C goal). No row of the table for a grade - every armor slot, as before.
	 */
	static int armorGrade(AiBrain.Snapshot s)
	{
		int grade = 0;
		for (int g = AiCraft.CRAFT_FROM; g <= AiCraft.GRADE_S; g++)
		{
			if (wornGrade(s, setSlots(s, g)) < g)
			{
				break;
			}
			grade = g;
		}
		return grade;
	}

	/**
	 * ADR-0084: the armor slots the bot's set of a grade names - those the chosen set of the row has a piece for (a full armor covers the
	 * legs), and the shield when the row has shields (a role without a shield skips it - {@link #wornGrade}). No row - every armor slot.
	 */
	static String[] setSlots(AiBrain.Snapshot s, int grade)
	{
		final AiBrain.Profile p = s.profile();
		final AiData.GearPlan plan = (p == null) || p.role().isEmpty() ? null : p.plan(grade);
		if (plan == null)
		{
			return ARMOR;
		}
		final int set = chosenSet(plan, s, grade);
		final List<String> out = new ArrayList<>();
		for (String slot : ARMOR)
		{
			if (slot.equals("shield") ? !plan.shields().isEmpty() : (!setPieces(plan, set, slot).isEmpty() || (slot.equals("legs") && fullChest(plan, set))))
			{
				out.add(slot);
			}
		}
		return out.isEmpty() ? ARMOR : out.toArray(new String[0]);
	}

	/** Core 26.11c: the grade of the weapon worn (0 - none). */
	static int weaponGrade(AiBrain.Snapshot s)
	{
		return wornGrade(s, new String[]
		{
			"weapon"
		});
	}

	/**
	 * Core 26.11b (user 26.11: "finish the set, not just the piece you started, and run in it until you craft the grade above"): the
	 * grade the bot crafts now - one above its set grade (every slot of the set reaches a grade before any slot goes higher), from
	 * {@link #floorFor} of its level, never above the grade of its level. 0 below D (G1b; was: below B). Core 26.11c: the rule of the B-path
	 * bots ({@link #throughB}); the others go by {@link #armorTarget} / {@link #weaponTarget}.
	 */
	static int craftGrade(AiBrain.Snapshot s)
	{
		final int plan = planGrade(s.level()); // ADR-0084: D / C a few levels before the grade opens; never D from D_STOP_LEVEL.
		if (plan < AiCraft.CRAFT_FROM)
		{
			return 0;
		}
		// ADR-0084 (owner quiz 19.12): the set by the slots of the table's set (armorGrade) and the weapon - not every armor slot.
		return Math.max(floorAt(s.level()), Math.min(plan, Math.min(weaponGrade(s), armorGrade(s)) + 1));
	}

	/** Core 26.11c: one of the {@value #THROUGH_B_PERCENT} % of the bots that craft strictly grade by grade (a fixed draw by the name). */
	static boolean throughB(String bot)
	{
		return (bot != null) && (Math.floorMod(bot.toLowerCase(Locale.ROOT).hashCode(), 100) < THROUGH_B_PERCENT);
	}

	/** Core 26.11c: a B armor piece worn, or a piece of the B plan (its Sealed piece too) held - the B set was begun. */
	static boolean holdsB(AiBrain.Snapshot s)
	{
		final AiBrain.Profile p = s.profile();
		for (String slot : ARMOR)
		{
			if (slot.equals("shield") && ((p == null) || !p.shield()))
			{
				continue;
			}
			final int si = AiBrain.worstSlot(slot, s.worn());
			if ((si >= 0) && ((s.worn()[si] / 1_000_000_000L) == AiCraft.GRADE_B))
			{
				return true;
			}
		}
		final AiData.GearPlan plan = (p == null) || p.role().isEmpty() ? null : p.plan(AiCraft.GRADE_B);
		if (plan == null)
		{
			return false;
		}
		final List<Integer> pieces = new ArrayList<>(plan.set1());
		pieces.addAll(plan.set2());
		if (p.shield())
		{
			pieces.addAll(plan.shields());
		}
		for (int id : pieces)
		{
			final AiData.Gear sealed = sealedOf(id);
			if ((s.have(id) > 0) || ((sealed != null) && (s.have(sealed.id()) > 0)))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Core 26.11c (user quiz 26.11: "17 bots of 76-79 still in C craft B"): the grade of the armor the bot crafts now. One above the armor
	 * worn, from {@link #floorFor} of its level, never above the level's grade - and a bot two grades behind its level skips: in C with some
	 * B pieces it finishes the B set; with no B piece at all it starts the A set at once (A is a step nobody skips: never C -> S). The B-path
	 * bots ({@link #throughB}): {@link #craftGrade}. 0 below D.
	 */
	static int armorTarget(AiBrain.Snapshot s, String bot)
	{
		final int levelGrade = AiBrain.gradeForLevel(s.level());
		final int plan = planGrade(s.level()); // ADR-0084.
		if (plan < AiCraft.CRAFT_FROM)
		{
			return 0;
		}
		if (throughB(bot))
		{
			return craftGrade(s);
		}
		final int a = armorGrade(s);
		if ((a < AiCraft.GRADE_B) && (levelGrade >= GRADE_A) && !holdsB(s))
		{
			return GRADE_A;
		}
		return Math.max(floorAt(s.level()), Math.min(plan, a + 1));
	}

	/**
	 * Core 26.11c (user quiz 26.11: "the weapon looks at A or S already; A is a must, S at once is too dear"): the grade of the weapon the
	 * bot crafts now - below A: A as soon as its level allows A (else one above the weapon worn, from {@link #floorFor} of its level); from
	 * A: the next grade only with the armor (the S weapon when the A set is done and the bot crafts S armor). The B-path bots:
	 * {@link #craftGrade} (the top B weapon on the market). 0 below D.
	 */
	static int weaponTarget(AiBrain.Snapshot s, String bot)
	{
		final int levelGrade = AiBrain.gradeForLevel(s.level());
		final int plan = planGrade(s.level()); // ADR-0084.
		if (plan < AiCraft.CRAFT_FROM)
		{
			return 0;
		}
		if (throughB(bot))
		{
			return craftGrade(s);
		}
		final int w = weaponGrade(s);
		if (w < GRADE_A)
		{
			return levelGrade >= GRADE_A ? GRADE_A : Math.max(floorAt(s.level()), Math.min(plan, w + 1));
		}
		return armorTarget(s, bot) >= AiCraft.GRADE_S ? Math.min(levelGrade, w + 1) : w;
	}

	/**
	 * ADR-0074 (owner quiz 16.12: "the weapon first"): the best grade of a weapon the bot can really get - up to C the one a town sells
	 * (AiGearDeal.townWeaponPrice), else a craftable weapon of its plan whose recipe is not hard (AiCraft.hard). Of the crafted grades above
	 * C only A is a must: S comes with the S armor ({@link #weaponTarget}, owner quiz 26.11), B is no step a bot of 52-60 has to make ("55
	 * in C lives as before") - 40-60: C, 61+: A where the plan has such a weapon (a Gladiator's duals have no recipe - C). 0 below D.
	 */
	static int weaponReach(AiBrain.Snapshot s)
	{
		final AiBrain.Profile p = s.profile();
		for (int grade = p == null ? 0 : Math.min(GRADE_A, AiBrain.gradeForLevel(s.level())); grade >= AiCraft.CRAFT_FROM; grade--)
		{
			if (grade == AiCraft.GRADE_B)
			{
				continue;
			}
			if (((grade < AiCraft.GRADE_B) && (AiGearDeal.townWeaponPrice(p, grade) >= 0)) || !openRecipes(s, grade).isEmpty())
			{
				return grade;
			}
		}
		return 0;
	}

	/** ADR-0074: the recipes of the plan's weapons of a grade that are not hard - those of the first pass (they drop) if any, else by every source. */
	static List<AiData.Recipe> openRecipes(AiBrain.Snapshot s, int grade)
	{
		final AiBrain.Profile p = s.profile();
		final AiData.GearPlan plan = (p == null) || p.role().isEmpty() ? null : p.plan(grade);
		final List<AiData.Recipe> drops = new ArrayList<>();
		final List<AiData.Recipe> rare = new ArrayList<>();
		final List<AiData.Gear> rareOf = new ArrayList<>();
		for (int id : plan == null ? List.<Integer> of() : plan.weapons())
		{
			final AiData.Gear g = AiData.getGear(id);
			for (int rid : g == null ? List.<Integer> of() : g.recipes())
			{
				final AiData.Recipe r = AiData.getRecipe(rid);
				if (r == null)
				{
					continue;
				}
				if (!AiCraft.dropsRarely(r))
				{
					drops.add(r);
					continue;
				}
				rare.add(r);
				rareOf.add(g);
			}
		}
		if (drops.isEmpty())
		{
			for (int i = 0; i < rare.size(); i++)
			{
				if (!AiCraft.hard(rareOf.get(i), rare.get(i), s))
				{
					drops.add(rare.get(i));
				}
			}
		}
		return drops;
	}

	/** Core 26.11c: the grades in words - "B" or "B, weapon A". */
	static String gradeWords(int armor, int weapon)
	{
		return armor == weapon ? AiCraft.gradeName(armor) : AiCraft.gradeName(armor) + ", weapon " + AiCraft.gradeName(weapon);
	}

	/** Core 06.12c: the grades in words with the jewels - "B, weapon A, jewels A" (no jewels word when they are of the armor's grade or none). */
	static String gradeWords(int armor, int weapon, int jewels)
	{
		return gradeWords(armor, weapon) + ((jewels >= AiCraft.CRAFT_FROM) && (jewels != armor) ? ", jewels " + AiCraft.gradeName(jewels) : "");
	}

	/** Core 26.11c: why the grades are what they are (the journal): the B path, a skip over B, finishing B with an A weapon. */
	static String gradeReason(AiBrain.Snapshot s, String bot)
	{
		if (throughB(bot))
		{
			return "B path (" + THROUGH_B_PERCENT + "% of the bots): grade by grade, the whole set";
		}
		final int levelGrade = AiBrain.gradeForLevel(s.level());
		final int a = armorGrade(s);
		if ((a < AiCraft.GRADE_B) && (levelGrade >= GRADE_A))
		{
			return holdsB(s) ? "behind: Lv " + s.level() + " in " + AiCraft.gradeName(a) + " with B pieces - the B set is finished, the weapon is A" : "behind: Lv " + s.level() + " in " + AiCraft.gradeName(a) + ", no B piece - A at once";
		}
		return "";
	}

	/**
	 * Core 26.11b (user: "the bot aims at the full set"): the plan set the bot builds in this grade - 1 (the guide's set, first in
	 * kb\class_gear.json) unless more pieces of set 2 are worn or held already (a piece bought on the Market); a tie keeps set 1.
	 */
	static int chosenSet(AiData.GearPlan plan, AiBrain.Snapshot s, int grade)
	{
		if ((plan == null) || plan.set2().isEmpty() || ((s.profile() != null) && (s.profile().outfit() != null) && (s.profile().outfit().pick(grade) != null)))
		{
			return 1; // Core 08.12: set 1 is the bot's own choice of the class table (the parts it held when it chose are in it).
		}
		int one = 0;
		int two = 0;
		for (int i = 0; i < s.worn().length; i++)
		{
			if ((s.worn()[i] / 1_000_000_000L) == grade)
			{
				final int set = AiBrain.wornSet(s.worn()[i]);
				one += set == 1 ? 1 : 0;
				two += set == 2 ? 1 : 0;
			}
		}
		for (int id : plan.set1())
		{
			one += s.have(id) > 0 ? 1 : 0;
		}
		for (int id : plan.set2())
		{
			two += s.have(id) > 0 ? 1 : 0;
		}
		return two > one ? 2 : 1;
	}

	static String setName(AiData.GearPlan plan, int set)
	{
		return plan == null ? "" : set == 2 ? plan.set2Name() : plan.set1Name();
	}

	/** Core 26.11b: the set's body armor is a full one (no legs piece to make). */
	static boolean fullChest(AiData.GearPlan plan, int set)
	{
		for (int id : setPieces(plan, set, "chest"))
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g != null) && g.full())
			{
				return true;
			}
		}
		return false;
	}

	/** The pieces of one plan set for a gear.json slot (the set's own order). */
	static List<Integer> setPieces(AiData.GearPlan plan, int set, String slot)
	{
		final List<Integer> ids = new ArrayList<>();
		for (int id : set == 2 ? plan.set2() : plan.set1())
		{
			final AiData.Gear gear = AiData.getGear(id);
			if ((gear != null) && gear.slot().equals(slot))
			{
				ids.add(id);
			}
		}
		return ids;
	}

	/**
	 * Core 26.11b: the Sealed piece a blacksmith unseals into this item - B gloves / boots at a town blacksmith (AiData.unsealTo, multisell
	 * 1002), A / S armor and A / S jewels at the Blacksmith of Mammon for Ancient Adena (AiSignsTrade: 311262506 / 311262504 / 311262507;
	 * Core 06.12c - the S jewels, Tateossian, 311262505).
	 * {@code null} = none (before 26.11b only the B list was known - no A / S armor goal ever came up).
	 */
	static AiData.Gear sealedOf(int id)
	{
		final AiData.Unseal u = AiData.unsealTo(id);
		final int sealed = u != null ? u.sealed() : AiSignsTrade.sealedOf(id);
		return sealed > 0 ? AiData.getGear(sealed) : null;
	}

	/** A piece someone can craft: its own recipe, or the recipe of its Sealed piece (a blacksmith unseals it). */
	static boolean craftable(int id)
	{
		final AiData.Gear gear = AiData.getGear(id);
		if (gear == null)
		{
			return false;
		}
		if (!gear.recipes().isEmpty())
		{
			return true;
		}
		final AiData.Gear sealed = sealedOf(id);
		return (sealed != null) && !sealed.recipes().isEmpty();
	}
}
