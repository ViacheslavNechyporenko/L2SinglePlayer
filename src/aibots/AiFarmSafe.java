/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1011 (owner quiz 01.01.2027: "alone as on the ordinary hunt" / "one death - further with a group" / "count the neighbours and the crowd;
 * there are always other places - let them farm on fitting monsters in different locations, a loaded one - go to another" / "below 40 only
 * the spoilers and along the way"): where a lone bot may farm the leaves of its craft goal.
 * Logic (CLAUDE.md 2.3): no Mobius core API - the rows of the KB (AiData.FarmMob), the farm sessions of AiFarm.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/**
 * The safe farm (ADR-1011), over the verdict of AiFarm:
 * <ul>
 * <li>below {@value #YOUNG_BELOW} only a bot with Spoil goes for the farm ({@link #mayFarm}); the others get what falls along the way, buy
 * at the merchants and ask the spoilers (the verdict ASK - AiFarmAsk);</li>
 * <li>a place whose aggressive monsters are less than {@value #SOLO_MARGIN} levels below the bot is not for one ({@link #safeAlone}: Giggling
 * Wind 28 among the aggressive Singing Wind 29 killed the bots of 26-31) - the verdict WAIT calls a group (AiFarmPack.tooHard);</li>
 * <li>a place where the farmers already are as many as its monsters feed ({@link #room}) is left for another row of the item
 * ({@link #open}) - the bots part over the locations by themselves.</li>
 * </ul>
 * One death ends a lone session ({@link #SOLO_DEATHS}; AiFarm.DEATHS_MAX): the item rests two hours or goes on with a group.
 */
final class AiFarmSafe
{
	/** Below this level only a spoiler starts a farm session (D is bought; its parts - along the way). */
	static final int YOUNG_BELOW = 40;
	/** A lone bot farms only where it is this many levels above the aggressive monsters of the place. */
	static final int SOLO_MARGIN = 3;
	/** A farmer needs this many monsters of its item; a place feeds at least {@value #CROWD_MIN} farmers. */
	static final int CROWD_MOBS = 4;
	static final int CROWD_MIN = 3;
	/** Deaths that end the session of a lone bot. */
	static final int SOLO_DEATHS = 1;

	private AiFarmSafe()
	{
	}

	static boolean mayFarm(int level, boolean canSpoil)
	{
		return (level >= YOUNG_BELOW) || canSpoil;
	}

	/** @param aggroLevel the level of the place's aggressive monsters (AiData.zoneAggro), 0 - none */
	static boolean safeAlone(int aggroLevel, int level)
	{
		return (aggroLevel <= 0) || ((level - aggroLevel) >= SOLO_MARGIN);
	}

	/** The farmers a place feeds with {@code mobs} monsters of the item. */
	static int room(int mobs)
	{
		return Math.max(CROWD_MIN, mobs / CROWD_MOBS);
	}

	/**
	 * The fitting rows a lone bot may take now, in their order: the place is safe for one and not full.
	 * @param aggroOf zone id -> the level of its aggressive monsters
	 * @param farmersIn zone id -> the bots farming there now
	 */
	static List<AiData.FarmMob> open(List<AiData.FarmMob> fit, int level, IntUnaryOperator aggroOf, IntUnaryOperator farmersIn)
	{
		final Map<Integer, Integer> mobs = new HashMap<>();
		fit.forEach(m -> mobs.merge(m.zoneId(), m.count(), Integer::sum));
		final List<AiData.FarmMob> out = new ArrayList<>();
		for (AiData.FarmMob m : fit)
		{
			if (safeAlone(aggroOf.applyAsInt(m.zoneId()), level) && (farmersIn.applyAsInt(m.zoneId()) < room(mobs.get(m.zoneId()))))
			{
				out.add(m);
			}
		}
		return out;
	}

	/** The verdict of AiFarm for a lone bot: MOBS only where it may go alone; else ASK (too young, no Spoil) or WAIT (a group may take it). */
	static AiFarm.Judgement judged(AiFarm.Judgement j, int level, boolean canSpoil, IntUnaryOperator aggroOf, IntUnaryOperator farmersIn)
	{
		if (j.verdict() != AiFarm.Verdict.MOBS)
		{
			return j;
		}
		if (!mayFarm(level, canSpoil))
		{
			return new AiFarm.Judgement(AiFarm.Verdict.ASK, List.of(), "below Lv " + YOUNG_BELOW + " only a spoiler goes for the farm - along the way, the merchants, a request");
		}
		final List<AiData.FarmMob> open = open(j.fit(), level, aggroOf, farmersIn);
		return open.isEmpty() ? new AiFarm.Judgement(AiFarm.Verdict.WAIT, List.of(), "every place is full of farmers or has aggressive monsters too strong for one") : open.size() == j.fit().size() ? j : new AiFarm.Judgement(AiFarm.Verdict.MOBS, open, j.why() + "; " + (j.fit().size() - open.size()) + " row(s) left out - crowded / aggressive neighbours");
	}

	/** The bots with a live farm session in the zone (AiFarm.states). */
	static int farmersIn(int zoneId)
	{
		final long now = System.currentTimeMillis();
		int n = 0;
		for (AiFarm.State st : AiFarm.states())
		{
			final AiFarm.Session s = st.session;
			n += (s != null) && (s.zone.id() == zoneId) && AiFarm.holds(s, st.lastTick, now) ? 1 : 0;
		}
		return n;
	}
}
