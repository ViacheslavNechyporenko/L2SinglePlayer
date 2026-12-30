/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1003 (owner 28.12): the last heal - on a hunt a mage with a heal and some mana saves a dying party member (or itself) when the
 * party has no healer, or the healer is out of mana.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.List;

/**
 * Owner 28.12 ("the mages can heal a little too... on a hunt they may save an ally from dying: no healer in the party, or it has no mana,
 * and the mage has a little - it heals when about 10 % is left; in PvP it is not needed"). The heal reflex of the bots (AiCombat.healAlly)
 * waits for the end of a cast, and a mage on a hunt casts all the time; this rule stops the mage's own cast for the heal.
 * <p>
 * Logic file (CLAUDE.md 2.3): JDK only. The cast - AiCombat.lastHeal.
 */
final class AiLastHeal
{
	/** A member this low is dying (the owner: "about 10 %"; a heal takes a second or two to cast - the agent's margin on top). */
	static final int HP_PCT = 15;
	/** A healer with less mana than this has none to heal with. */
	static final int HEALER_MP_PCT = 10;
	/** A healer farther than this does not reach the dying one in time: as good as none. */
	static final int HEALER_RANGE = 1200;

	/** A try older than this is forgotten (ms): the count below is of tries in a row. */
	static final long TRY_GAP_MS = 4_000;
	/** This many tries in a row that started no heal and raised no HP (the game refused the cast) - the mage gives up for a while. */
	static final int TRIES = 2;
	/** How long it goes on with its own after that (ms): it never stops its own attack over and over for a heal that does not go. */
	static final long BACK_OFF_MS = 10_000;
	/** A mate the mage does not see (a wall between them) stands this far: out of every reach. */
	static final int UNSEEN = Integer.MAX_VALUE;

	/** A party member or a clan mate near as the rule sees it: {@code dist} - from the mage ({@link #UNSEEN} - behind a wall). */
	record Mate(int hpPct, boolean dead, boolean healer, int mpPct, int dist)
	{
	}

	private AiLastHeal()
	{
	}

	/** Cheap first look of every tick: somebody alive is this low. */
	static boolean low(int hpPct, boolean dead)
	{
		return !dead && (hpPct <= HP_PCT);
	}

	/**
	 * The review of 28.12 ("the game refused the cast or the target is behind a wall - it stops its own attack again and again"): the
	 * failed tries in a row before the next one. A heal that is being cast, or the HP of the dying one going up, clears the count.
	 * @param fails the count so far
	 * @param healRuns the mage casts a heal now
	 * @param hpRose the dying one has more HP than at the last try
	 * @param sinceTry ms since the last try
	 */
	static int fails(int fails, boolean healRuns, boolean hpRose, long sinceTry)
	{
		return healRuns || hpRose || (sinceTry > TRY_GAP_MS) ? 0 : fails;
	}

	/** Enough failed tries in a row: no new try for {@link #BACK_OFF_MS}. */
	static boolean backsOff(int fails)
	{
		return fails >= TRIES;
	}

	/**
	 * Whom the mage saves now.
	 * @param healerClass the mage itself is a healer: its own reflex heals
	 * @param hasHeal it has a heal ready and the mana for it
	 * @param pvp it fights players (or runs from them)
	 * @param party the party with the mage itself (dist 0), or the mage alone; clan mates near after them (the review of 28.12)
	 * @param reach how far its heal goes
	 * @return the index in {@code party} of the lowest dying member within the reach, or -1
	 */
	static int pick(boolean healerClass, boolean hasHeal, boolean pvp, List<Mate> party, int reach)
	{
		if (healerClass || !hasHeal || pvp)
		{
			return -1;
		}
		int best = -1;
		for (int i = 0; i < party.size(); i++)
		{
			final Mate m = party.get(i);
			if (!m.dead() && m.healer() && (m.mpPct() >= HEALER_MP_PCT) && (m.dist() <= HEALER_RANGE))
			{
				return -1; // The healer is here and has mana: its work.
			}
			if (low(m.hpPct(), m.dead()) && (m.dist() <= reach) && ((best < 0) || (m.hpPct() < party.get(best).hpPct())))
			{
				best = i;
			}
		}
		return best;
	}
}
