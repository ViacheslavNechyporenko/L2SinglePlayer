/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0128 (user quiz 25.12): the rules of the fast hunt - what a bot does the moment its monster is dead: the next monster or the drop, who of
 * a party picks up what, how a hand steers to an item. Pure functions and records: the JDK only. AiLoot applies them.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.List;
import java.util.Set;
import java.util.function.ToDoubleFunction;

/**
 * ADR-0128 (user 25.12: "a fast player, almost no pauses, but a human and not a machine that runs straight at the adena"):
 * <ul>
 * <li>{@link #killFirst}: a mage alone kills the next monster in reach first, up to {@value #MAX_CORPSES} corpses, then collects all of it;</li>
 * <li>{@link #mine}: in a party the healer / recharger collects, the others only what lies at their feet; every herb goes to who needs it;</li>
 * <li>{@link #reactionMs}, {@link #aim}, {@link #turnAt}: the hand - a short reaction, a run beside the item, the click on it on the way.</li>
 * </ul>
 */
final class AiLootRules
{
	/** User 25.12: a mage alone leaves at most this many corpses behind it before it collects. */
	static final int MAX_CORPSES = 3;
	/** User 25.12: "the next monster within the cast range + 30 %". */
	static final double REACH = 1.3;
	/** Game units (user 25.12): a damage dealer of a party with a collector picks up only what lies this close. */
	static final int AT_FEET = 100;
	/** Game units: nobody walks farther than this for a herb of a party. */
	static final int HERB_RANGE = 600;
	/** User 25.12 ("a support's mana is full"): from this share of MP a support leaves the mana herbs. */
	static final double SUPPORT_FULL_MP = 0.9;
	/** User 25.12: below this share of MP a mage takes a mana herb the supports do not need. */
	static final double MAGE_LOW_MP = 0.5;
	/** Below this share of HP a member takes a life herb. */
	static final double WOUNDED_HP = 0.9;
	/** Below this share of HP of any mate the healer heals and does not collect. */
	static final double MATE_LOW_HP = 0.7;

	/** What a herb does. NONE - not a herb. */
	enum Herb
	{
		NONE,
		HP,
		MP,
		/** Herb of Recovery: both. */
		BOTH,
		FIGHTER,
		MAGIC,
		SPEED
	}

	/** Ids: data/stats/items 08100-08199, 08600-08699, 08900-08999 of the datapack (the names carry "Herb of ..."). */
	private static final Set<Integer> HP_HERBS = Set.of(8154, 8600, 8601, 8602, 8952);
	private static final Set<Integer> MP_HERBS = Set.of(8155, 8603, 8604, 8605, 8953);
	private static final Set<Integer> FIGHTER_HERBS = Set.of(8156, 8606, 8608, 8610, 8612);
	private static final Set<Integer> MAGIC_HERBS = Set.of(8157, 8607, 8609, 8613);
	private static final int SPEED_HERB = 8611;
	private static final int RECOVERY_HERB = 8614;

	private AiLootRules()
	{
	}

	static Herb herb(int itemId)
	{
		return HP_HERBS.contains(itemId) ? Herb.HP : MP_HERBS.contains(itemId) ? Herb.MP : FIGHTER_HERBS.contains(itemId) ? Herb.FIGHTER : MAGIC_HERBS.contains(itemId) ? Herb.MAGIC : itemId == SPEED_HERB ? Herb.SPEED : itemId == RECOVERY_HERB ? Herb.BOTH : Herb.NONE;
	}

	/**
	 * User 25.12: a mage alone goes on with the next monster before the drop of the last ones.
	 * @param corpses the corpses not collected yet, the last one included
	 * @param next how far the nearest free monster is, a negative number - none
	 * @param castRange the range of its spells
	 * @param stranger somebody else is near (he would take the drop)
	 * @param tired low on MP or HP
	 */
	static boolean killFirst(boolean mage, int corpses, double next, int castRange, boolean stranger, boolean tired)
	{
		return mage && !stranger && !tired && (corpses < MAX_CORPSES) && (next >= 0) && (next <= (castRange * REACH));
	}

	/**
	 * A member of the party as the item sees it.
	 * @param support a healer / recharger (AiLoot.support)
	 * @param mage hits with spells
	 * @param bot a bot, not a living player
	 * @param free may go for it now: alive, not sitting, not casting, no monster of its own
	 * @param hp share of HP, 0..1
	 * @param mp share of MP, 0..1
	 * @param dist game units to the item
	 */
	record Mate(int id, boolean support, boolean mage, boolean bot, boolean free, double hp, double mp, double dist)
	{
	}

	/**
	 * User 25.12: does the member {@code me} pick this up?
	 * @param shared the core gives the items by turn / at random whoever picks them up; {@code false} - "finders keepers": everybody the nearest
	 */
	static boolean mine(Herb herb, int me, List<Mate> mates, boolean shared)
	{
		final Mate self = mates.stream().filter(m -> m.id() == me).findFirst().orElse(null);
		if (self == null)
		{
			return true; // No party.
		}
		if (herb != Herb.NONE)
		{
			return herbTaker(herb, mates) == me;
		}
		if (shared)
		{
			final int collector = least(mates, m -> m.support() && m.bot() && m.free(), Mate::dist);
			if (collector != 0)
			{
				return (collector == me) || (!self.support() && self.free() && (self.dist() <= AT_FEET));
			}
		}
		return least(mates, m -> m.bot() && m.free(), Mate::dist) == me;
	}

	/** Who takes the herb, 0 - nobody now (it stays for the one who will need it). */
	static int herbTaker(Herb herb, List<Mate> all)
	{
		final List<Mate> near = all.stream().filter(m -> m.dist() <= HERB_RANGE).toList();
		switch (herb)
		{
			case MP:
			{
				return manaTaker(near);
			}
			case BOTH:
			{
				final int mana = manaTaker(near);
				return mana != 0 ? mana : lifeTaker(near);
			}
			case HP:
			{
				return lifeTaker(near);
			}
			case FIGHTER:
			{
				return least(near, m -> !m.support() && !m.mage() && m.free(), Mate::dist);
			}
			case MAGIC:
			{
				return least(near, m -> !m.support() && m.mage() && m.free(), Mate::dist);
			}
			default:
			{
				return least(near, m -> !m.support() && m.free(), Mate::dist);
			}
		}
	}

	/** The support with the least mana; all of them full - the mage with the least mana below half; a party without a support - who has the least. */
	private static int manaTaker(List<Mate> near)
	{
		final int support = least(near, m -> m.support() && (m.mp() < SUPPORT_FULL_MP), Mate::mp);
		if (support != 0)
		{
			return support;
		}
		if (near.stream().anyMatch(Mate::support))
		{
			return least(near, m -> !m.support() && m.mage() && (m.mp() < MAGE_LOW_MP), Mate::mp);
		}
		final int mage = least(near, m -> m.mage() && (m.mp() < SUPPORT_FULL_MP), Mate::mp);
		return mage != 0 ? mage : least(near, m -> m.mp() < SUPPORT_FULL_MP, Mate::mp);
	}

	/** User 25.12: "not the healers" - the most wounded of the others. */
	private static int lifeTaker(List<Mate> near)
	{
		return least(near, m -> !m.support() && (m.hp() < WOUNDED_HP), Mate::hp);
	}

	/** The id of the fitting member with the least {@code by} (equal ones - the lower id: every bot gets the same answer), 0 - none fits. */
	private static int least(List<Mate> mates, java.util.function.Predicate<Mate> fits, ToDoubleFunction<Mate> by)
	{
		Mate best = null;
		for (Mate m : mates)
		{
			if (fits.test(m))
			{
				final int c = best == null ? -1 : Double.compare(by.applyAsDouble(m), by.applyAsDouble(best));
				if ((c < 0) || ((c == 0) && (m.id() < best.id())))
				{
					best = m;
				}
			}
		}
		return best == null ? 0 : best.id();
	}

	// ---------------------------------------------------------------- the hand

	/** Game units: an item closer than this is clicked at once, without the run beside it. */
	static final int DIRECT = 150;
	/** One run in this many goes a little past the item. */
	static final int MISS_ONE_IN = 17;

	/** The style of the bot: 0 - clicks exactly, 1 - sweeping. The same for the bot always. */
	static double sweep(String bot)
	{
		return Math.floorMod(bot.toLowerCase(java.util.Locale.ROOT).hashCode() * 31, 101) / 100.0;
	}

	/** The pause between two actions, ms: 100-300, one in twelve up to 600. {@code r}, {@code r2} - random numbers 0..1. */
	static long reactionMs(double r, double r2)
	{
		return Math.round(100 + (200 * r) + (r2 < (1 / 12.0) ? 300 * r : 0));
	}

	/**
	 * Where the bot runs first: beside the item (40-120 to a side by its style), a little short or - a miss - past it.
	 * @param side {@code true} - to the left
	 * @return {x, y}; {@code null} - so close that it clicks the item itself
	 */
	static int[] aim(int fromX, int fromY, int itemX, int itemY, double sweep, double r, boolean side, boolean miss)
	{
		final double dx = itemX - fromX;
		final double dy = itemY - fromY;
		final double d = Math.hypot(dx, dy);
		if (d < DIRECT)
		{
			return null;
		}
		final double across = (40 + (80 * ((sweep + r) / 2))) * (side ? 1 : -1);
		final double along = miss ? 60 + (60 * r) : -40 * r;
		return new int[]
		{
			(int) Math.round((itemX + ((dx / d) * along)) - ((dy / d) * across)),
			(int) Math.round(itemY + ((dy / d) * along) + ((dx / d) * across))
		};
	}

	/** Game units of the way left when the bot turns to the item: 100-250, never more than 60 % of the way; a miss - at the end of its run. */
	static double turnAt(double way, double r, boolean miss)
	{
		return miss ? 0 : Math.min(100 + (150 * r), way * 0.6);
	}

	/** How long a run of {@code way} takes, ms. */
	static long runMs(double way, double speed)
	{
		return Math.round((Math.max(0, way) * 1000) / Math.max(30, speed));
	}
}
