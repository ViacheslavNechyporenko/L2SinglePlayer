/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0116 (user 25.12: "is there a way to give the bots a priority on the x2-x4 monsters in general, when they are fighters and hold no bow",
 * "not to stand in groups on the x1 ones"): the liking of melee fighters for the monsters with x2 HP and more, wherever they are.
 * Logic file (CLAUDE.md 2.3): no Mobius core API - the numbers AiHunt gives and the KB (kb\fat_mobs.json, kb\hunting_zones.json).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

final class AiFatMobs
{
	private static final Logger LOGGER = Logger.getLogger(AiFatMobs.class.getName());

	/** Quiz 25.12: how many levels below the working level of the hunter a fat monster is still wanted. */
	static final int BELOW = 5;
	/** ... and above it, as the weakest monster of a usual zone ({@link AiRoutes#fits}). */
	static final int ABOVE = 3;
	/** A place is chosen for its fat monsters from this share of wanted ones (of all its monsters). */
	static final double SHARE = 0.3;
	/** Levels of mismatch taken off a place where every monster is a wanted fat one: more than a popular place of x1 monsters pulls ({@link AiPopular#PULL}). */
	static final double LIKE = 12;
	/** The mismatch of the wanted fat monsters counts so much of the usual one: a lower fat monster is better than an x1 of the own level. */
	static final double MISMATCH = 0.25;
	/** Wanted fat monsters for one bot: with more bots than that the place is crowded, the usual penalty begins. */
	static final int MOBS_A_BOT = 3;
	/** A lone fighter likes a place full of aggressive monsters less by this part. */
	static final double LONE_AGGRO = 0.5;
	/** Units a fat monster counts closer when a target is chosen. */
	static final int TARGET_BONUS = 1200;
	/** The fat target instead of the nearest one of the autoplay: at most so much farther than that one ... */
	static final int FARTHER = 900;
	/** ... and never farther than this (the long range of the autoplay). */
	static final int TARGET_RANGE = 1400;

	/** What a zone has for a hunter: wanted fat monsters, their share of all the monsters, their median level. */
	record Want(int count, double share, int median)
	{
	}

	/** Monster id -> times of the usual HP (2, 3, 4...). */
	private static volatile Map<Integer, Double> _times = Map.of();
	/** Zone id -> its fat monsters: [level, count], by level. */
	private static volatile Map<Integer, int[][]> _zones = Map.of();
	/** Zone id -> all its monsters. */
	private static volatile Map<Integer, Integer> _all = Map.of();

	private AiFatMobs()
	{
	}

	/** Reads kb\fat_mobs.json and finds them in the hunting zones; no file - nobody has the liking. */
	static void load(Object root, Object huntingZones)
	{
		final Map<Integer, Double> times = new HashMap<>();
		if ((root != null) && (AiData.get(root, "mobs") instanceof Map<?, ?> mobs))
		{
			for (Map.Entry<?, ?> e : mobs.entrySet())
			{
				times.put(Integer.parseInt(String.valueOf(e.getKey())), ((Number) e.getValue()).doubleValue());
			}
		}
		if (times.isEmpty())
		{
			LOGGER.warning("AiFatMobs: no kb\\fat_mobs.json - melee fighters do not look for x2-x4 monsters (kb\\tools\\kb_fat_zones.py).");
		}
		final Map<Integer, int[][]> zones = new HashMap<>();
		final Map<Integer, Integer> all = new HashMap<>();
		for (Object z : huntingZones == null ? List.of() : AiData.getList(huntingZones, "zones"))
		{
			final List<int[]> fat = new ArrayList<>();
			int total = 0;
			for (Object m : AiData.getList(z, "mobs"))
			{
				total += AiData.getInt(m, "count");
				if (times.containsKey(AiData.getInt(m, "id")))
				{
					fat.add(new int[]
					{
						AiData.getInt(m, "level"),
						AiData.getInt(m, "count")
					});
				}
			}
			if (!fat.isEmpty() && (total > 0))
			{
				fat.sort(Comparator.comparingInt(f -> f[0]));
				zones.put(AiData.getInt(z, "id"), fat.toArray(int[][]::new));
				all.put(AiData.getInt(z, "id"), total);
			}
		}
		_times = Map.copyOf(times);
		_all = Map.copyOf(all);
		_zones = Map.copyOf(zones);
	}

	/** A monster with x2 HP and more. */
	static boolean fat(int npcId)
	{
		return _times.containsKey(npcId);
	}

	/** Is a fat monster of this level wanted at the working level of the hunter. */
	static boolean wanted(int mobLevel, int work)
	{
		return (mobLevel >= (work - BELOW)) && (mobLevel <= (work + ABOVE));
	}

	/**
	 * What the zone has for these hunters at their working level; {@code null} - it is not chosen for its fat monsters: the hunters are not
	 * melee fighters, too few wanted ones, or a popular place there takes other parties (its size, only mystics).
	 */
	static Want want(AiPopular.Hunter who, int zone, int work)
	{
		final int[][] fat = who.melee() ? _zones.get(zone) : null;
		if (fat == null)
		{
			return null;
		}
		int count = 0;
		for (int[] f : fat)
		{
			count += wanted(f[0], work) ? f[1] : 0;
		}
		final double share = (double) count / _all.get(zone);
		if ((count == 0) || (share < SHARE))
		{
			return null;
		}
		final AiPopular.Place place = AiPopular.placeOf(zone);
		if ((place != null) && (place.sized() || place.mystics()) && !place.suits(who, zone))
		{
			return null;
		}
		int left = (count + 1) / 2;
		int median = 0;
		for (int[] f : fat)
		{
			if (wanted(f[0], work))
			{
				median = f[0];
				left -= f[1];
				if (left <= 0)
				{
					break;
				}
			}
		}
		return new Want(count, share, median);
	}

	/** Levels of mismatch of a place chosen for its fat monsters (below 0 - better than an x1 place of the very level). */
	static double mismatch(Want want, AiPopular.Hunter who, int work, double aggroShare)
	{
		return (AiRoutes.levelMismatch(want.median(), work) * MISMATCH) - (LIKE * want.share() * (who.size() == 1 ? 1 - (aggroShare * LONE_AGGRO) : 1));
	}

	/** Are there monsters enough in the zone for these hunters and the {@code others}: {@link AiPopular#MOBS_A_BOT} for each. */
	static boolean free(AiPopular.Hunter who, int zone, int others)
	{
		return ((others + who.size()) * AiPopular.MOBS_A_BOT) <= _all.getOrDefault(zone, 0);
	}

	/** Other bots the place takes before the crowd penalty. */
	static int room(Want want)
	{
		return Math.max(AiRoutes.CROWD_FREE, want.count() / MOBS_A_BOT);
	}

	/** Is a fat monster at {@code fatDistance} taken instead of the nearest one ({@code nearest}) of the autoplay. */
	static boolean instead(double fatDistance, double nearest)
	{
		return (fatDistance <= TARGET_RANGE) && (fatDistance <= (nearest + FARTHER));
	}
}
