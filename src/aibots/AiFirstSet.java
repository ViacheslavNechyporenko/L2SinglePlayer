/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0112 (the user of a participant 25.12: "all the healers, buffers and mages must wear the Devotion set before a D set, whatever way
 * the D set comes"): the first armor set of the mages. 25.12: a Cleric of Lv 33 with 390 000 adena walked in the starting tunic - the craft
 * goal of the Mithril set closed the chest and the legs for every purchase.
 * Logic (CLAUDE.md 2.3): no Mobius core API - the profile, the worn scores, the KB (AiData).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;

/**
 * The first set of a mage role (healer, buffer, nuker, summoner) - the No grade set of the role in kb\class_gear.json (Tunic / Stockings of
 * Devotion and Leather Helmet: casting speed +15 %). While it is {@link #due}, its slots wait for no craft and take no other piece, the set is
 * bought before the other gear (AiGearDeal.pickBuys, AiBazaarBot.gearGain) and is worth a trip (AiBrain.gearNeed). The craft goal stays.
 */
final class AiFirstSet
{
	/** The levels of the rule: from D (before it the bot dresses as it can) to the end of the D goals (AiCraftGrade.D_STOP_LEVEL). */
	static final int FROM_LEVEL = 20;

	private AiFirstSet()
	{
	}

	/** @return the item ids of the role's first set; empty - not a mage, or a profile without a role */
	static Set<Integer> parts(AiBrain.Profile p)
	{
		final AiData.GearPlan plan = (p == null) || !p.mage() || p.role().isEmpty() ? null : AiData.gearPlan(p.role(), 0);
		return plan == null ? Set.of() : plan.set1();
	}

	/**
	 * The parts the bot still has to buy; empty - the rule is silent: another role or level, the set is held, a whole D set or a C body piece is
	 * worn already, or no town sells a missing part (the bot does not wait for what it cannot get).
	 * @param worn the worn scores (AiBrain.SLOTS)
	 * @param stored the item is in the bag or the warehouse (the worn ones are known by the profile and the scores)
	 */
	static List<Integer> due(AiBrain.Profile p, int level, long[] worn, IntPredicate stored)
	{
		if ((level < FROM_LEVEL) || (level >= AiCraftGrade.D_STOP_LEVEL) || parts(p).isEmpty() || dressed(p, worn))
		{
			return List.of();
		}
		final List<Integer> out = new ArrayList<>();
		for (int id : parts(p))
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g == null) || stored.test(id) || ((p.outfit() != null) && p.outfit().owned().contains(id)) || (worn[AiBrain.worstSlot(g.slot(), worn)] == AiBrain.score(g, p, level)))
			{
				continue;
			}
			if (AiGearDeal.townPrice(g) < 0)
			{
				return List.of();
			}
			out.add(id);
		}
		return out;
	}

	static List<Integer> due(AiBrain.Snapshot s)
	{
		return due(s.profile(), s.level(), s.worn(), id -> s.have(id) > 0);
	}

	/** A whole set of D or above is worn, or a body piece of C or above. */
	private static boolean dressed(AiBrain.Profile p, long[] worn)
	{
		for (String slot : List.of("chest", "legs"))
		{
			if ((worn[AiBrain.worstSlot(slot, worn)] / 1_000_000_000L) >= AiCraftGrade.GRADE_C)
			{
				return true;
			}
		}
		final AiOutfitFit.SetDef set = p.outfit() == null ? null : AiOutfit.sets().get(p.outfit().target().setId());
		return (set != null) && (set.grade() >= AiCraft.CRAFT_FROM);
	}

	/** The gear.json slots of the first set. */
	static Set<String> slots(AiBrain.Profile p)
	{
		final Set<String> out = new HashSet<>();
		for (int id : parts(p))
		{
			final AiData.Gear g = AiData.getGear(id);
			if (g != null)
			{
				out.add(g.slot());
			}
		}
		return out;
	}

	/** @return {@code true} if the piece is not bought yet: its slot is kept for a part of the first set that is {@link #due} */
	static boolean waits(AiBrain.Profile p, List<Integer> due, AiData.Gear g)
	{
		return !due.isEmpty() && !parts(p).contains(g.id()) && slots(p).contains(g.slot());
	}
}
