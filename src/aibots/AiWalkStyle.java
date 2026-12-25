/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0108 (owner quiz 24.12): the gait of a bot - its own line along a road, its own turns, short stops, short dashes in a town, its own side
 * of an NPC. Pure functions of seeds (the bot, the trip, the road walked): the same question has the same answer on every tick.
 * No Mobius core API and no geodata here: the JDK only. AiMove applies the answers and checks them by the geodata.
 */
package org.l2jmobius.gameserver.aibots;

/**
 * ADR-0108 (owner report 24.12: "they run in trains one after another, not even in a party, as if they had one route for all ... along the very
 * same line, like robots"; the quiz of 24.12 took all three: the spread on the roads, stops and dashes in the towns, a different pace in the
 * field):
 * <ul>
 * <li>{@link #across} / {@link #along}: how far a road point is moved to the side of the road and along it - a base of the trip and a slow
 * wave over the length of the road, up to {@value #LANE_MAX};</li>
 * <li>{@link #habit}: what stays the same for one bot - how wide it strays, how boldly it cuts corners, how often it stops;</li>
 * <li>{@link #stopAfter} / {@link #stopMs} / {@link #stopDue}: the timetable of the short stops in a town and in the field;</li>
 * <li>{@link #dashes} / {@link #dashPart} / {@link #dashSide}: a long straight leg in a town walked in 2-3 short clicks;</li>
 * <li>{@link #approachTurn} / {@link #approachDistance}: where the bot stops around an NPC.</li>
 * </ul>
 * {@code walker} is the seed of the bot ({@link #walker}), {@code trip} - of one walk to one goal ({@link #trip}).
 */
final class AiWalkStyle
{
	// ---------------------------------------------------------------- the line along the road

	/** Game units: a road point is never moved farther than this across the road (the fixed lanes before ADR-0108: 260). */
	static final int LANE_MAX = 340;
	/** Game units: the largest base of a trip - the middle of the bot's line is this far to the side at most (the widest habit). */
	static final int BASE_MAX = 240;
	/** Game units: the largest swing of the wave around the base (the widest habit). */
	static final int WAVE_MAX = 100;
	/** Game units of road: one swing of the slow wave there and back, from .. to. */
	static final int WAVE_LENGTH_MIN = 2200;
	static final int WAVE_LENGTH_MAX = 4200;
	/** Units across per unit of road: the line never drifts to the side faster than this (no jumps between two points near each other). */
	static final double SLOPE_MAX = 0.35;
	/** Share (0..1): the narrowest habit strays this much of {@link #BASE_MAX} and {@link #WAVE_MAX}, the widest - all of it. */
	static final double WIDTH_MIN = 0.55;
	/** Game units: a turn is moved along the road by this at most ... */
	static final int TURN_MAX = 110;
	/** ... and by this share (0..1) of the shorter of the two legs at it (the order of the road points stays). */
	static final double TURN_SHARE = 0.25;
	/** Game units: a turn at a leg longer than this is not moved along (a move order of the core longer than 3 000 finds no path). */
	static final int TURN_LEG_MAX = 2000;
	/** Road points a corner cut looks ahead, the timid .. the bold habit (the fixed AiMove.CUT_LOOKAHEAD - 3). */
	static final int CUT_LOOKAHEAD_MIN = 2;
	static final int CUT_LOOKAHEAD_MAX = 4;
	/** Game units: the part of the road a corner cut may skip, the timid .. the bold habit (the fixed AiMove.CUT_MAX_SKIPPED - 1 200). */
	static final int CUT_SKIPPED_MIN = 900;
	static final int CUT_SKIPPED_MAX = 1500;

	// ---------------------------------------------------------------- the stops

	/** Milliseconds: a stop in a town, from .. to (short ones are more frequent). */
	static final int TOWN_STOP_MS_MIN = 1000;
	static final int TOWN_STOP_MS_MAX = 4000;
	/** Milliseconds: a stop in the field, from .. to (short ones are more frequent). */
	static final int FIELD_STOP_MS_MIN = 1000;
	static final int FIELD_STOP_MS_MAX = 3000;
	/** Game units walked: there are never two stops nearer than this to each other, in a town / in the field. */
	static final int TOWN_STOP_GAP = 400;
	static final int FIELD_STOP_GAP = 3000;
	/** Milliseconds: and never sooner than this one after another, in a town / in the field. */
	static final long TOWN_STOP_GAP_MS = 6_000;
	static final long FIELD_STOP_GAP_MS = 45_000;
	/** Game units a second: the running speed the time lost to stops is counted by (a buffed runner; a slower one loses less). */
	static final int RUN_SPEED = 180;
	/** Share (0..1) of the travel time: the stops in the field take no more than this from any bot on average. */
	static final double FIELD_LOSS_MAX = 0.03;
	/** Milliseconds: no stops and no dashes this long after a fight. */
	static final long AFTER_FIGHT_MS = 10_000;

	// ---------------------------------------------------------------- the dashes in a town

	/** Game units: a straight leg shorter than this is walked in one go. */
	static final int DASH_MIN_LEG = 700;
	/** Game units: a leg this long may be walked in three dashes, a shorter one - in two. */
	static final int DASH_THREE_LEG = 1200;
	/** Game units: the rest of a leg shorter than this is not split again. */
	static final int DASH_MIN_REST = 400;
	/** Game units: a dash ends this far to the side of the straight leg, from .. to. */
	static final int DASH_SIDE_MIN = 60;
	static final int DASH_SIDE_MAX = 120;

	// ---------------------------------------------------------------- the side of an NPC

	/** Degrees: the bot stops around an NPC up to this far to either side of the way it comes from. */
	static final int APPROACH_TURN = 110;
	/** Game units: how far from the NPC it stops, from .. to (the core talks within 150). */
	static final int APPROACH_NEAR = 50;
	static final int APPROACH_FAR = 100;
	/** Game units: ... and at least this much inside the arrive distance asked by the caller. */
	static final int APPROACH_INSIDE = 20;
	/** Game units: only a goal with an arrive distance of this .. that is approached from the side (a talk, not a place on the map). */
	static final int APPROACH_ARRIVE_MIN = 100;
	static final int APPROACH_ARRIVE_MAX = 250;

	// The salts of the seeds: every question draws its own number.
	private static final int SALT_WIDTH = 1;
	private static final int SALT_BOLD = 2;
	private static final int SALT_TOWN = 3;
	private static final int SALT_FIELD = 4;
	private static final int SALT_BASE = 5;
	private static final int SALT_SWING = 6;
	private static final int SALT_LENGTH = 7;
	private static final int SALT_PHASE = 8;
	private static final int SALT_PHASE_2 = 9;
	private static final int SALT_TURN = 10;
	private static final int SALT_STOP_AFTER = 11;
	private static final int SALT_STOP_MS = 12;
	private static final int SALT_DASH = 13;
	private static final int SALT_DASH_THREE = 14;
	private static final int SALT_DASH_PART = 15;
	private static final int SALT_DASH_SIDE = 16;
	private static final int SALT_DASH_SIGN = 17;
	private static final int SALT_APPROACH_TURN = 18;
	private static final int SALT_APPROACH_FAR = 19;

	/** How often a bot stops in the towns: the share of the bots, the walk between two stops, the share of the long legs walked in dashes. */
	enum Town
	{
		/** Every 4th bot: walks through, a stop now and then. */
		STEADY(2600, 5200, 0.25),
		/** Every 2nd bot. */
		USUAL(1300, 3000, 0.5),
		/** Every 4th bot: click, look, click again. */
		FIDGETY(700, 1600, 0.75);

		/** Game units walked between two stops, from .. to. */
		final int from;
		final int to;
		/** Share (0..1) of the long straight legs walked in dashes. */
		final double dashes;

		Town(int from, int to, double dashes)
		{
			this.from = from;
			this.to = to;
			this.dashes = dashes;
		}
	}

	/** How often a bot stops on its way through the field. */
	enum Field
	{
		/** 35 of 100 bots: never. */
		NONE(0, 0),
		/** 45 of 100 bots. */
		RARE(14_000, 26_000),
		/** 20 of 100 bots: "gets stuck in thought". */
		OFTEN(9000, 16_000);

		/** Game units walked between two stops, from .. to (0 - no stops). */
		final int from;
		final int to;

		Field(int from, int to)
		{
			this.from = from;
			this.to = to;
		}
	}

	/**
	 * What stays the same for one bot.
	 * @param width share (0..1) of the widest line it strays ({@link #WIDTH_MIN}..1)
	 * @param lookahead road points a corner cut looks ahead
	 * @param maxSkipped game units of road a corner cut may skip
	 */
	record Habit(double width, int lookahead, int maxSkipped, Town town, Field field)
	{
	}

	private AiWalkStyle()
	{
	}

	/** @return {@code true} - the bots walk by their own gait (life.ini HumanWalk); {@code false} - the fixed lanes and no stops, as before ADR-0108 */
	static boolean on()
	{
		return AiLife.humanWalk();
	}

	// ---------------------------------------------------------------- the seeds

	/** The seed of a bot by its object id: the same for as long as the character lives. */
	static long walker(int objectId)
	{
		return mix((objectId * 0x9E3779B97F4A7C15L) + 1);
	}

	/** The seed of one walk to the goal x, y begun at {@code now}: another walk to the same place is another trip. */
	static long trip(int x, int y, long now)
	{
		return mix(mix((((long) x) << 32) ^ (y & 0xffffffffL)) + now);
	}

	/** SplitMix64: close seeds give numbers that have nothing in common. */
	private static long mix(long seed)
	{
		long z = seed + 0x9E3779B97F4A7C15L;
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}

	/** @return 0 (included) .. 1 (not included) for the {@code n}-th question of the kind {@code salt} */
	private static double unit(long walker, long trip, int salt, long n)
	{
		return (mix(mix(mix(walker + salt) ^ trip) + n) >>> 11) * 0x1.0p-53;
	}

	private static double between(double from, double to, double unit)
	{
		return from + ((to - from) * unit);
	}

	// ---------------------------------------------------------------- the habit

	/** The habits of a bot: the same on every walk. */
	static Habit habit(long walker)
	{
		final double width = between(WIDTH_MIN, 1, unit(walker, 0, SALT_WIDTH, 0));
		final double bold = unit(walker, 0, SALT_BOLD, 0);
		final int lookahead = CUT_LOOKAHEAD_MIN + (int) (bold * ((CUT_LOOKAHEAD_MAX - CUT_LOOKAHEAD_MIN) + 1));
		final int maxSkipped = (int) Math.round(between(CUT_SKIPPED_MIN, CUT_SKIPPED_MAX, bold));
		final double t = unit(walker, 0, SALT_TOWN, 0);
		final double f = unit(walker, 0, SALT_FIELD, 0);
		return new Habit(width, lookahead, maxSkipped, t < 0.25 ? Town.STEADY : t < 0.75 ? Town.USUAL : Town.FIDGETY, f < 0.35 ? Field.NONE : f < 0.80 ? Field.RARE : Field.OFTEN);
	}

	// ---------------------------------------------------------------- the line along the road

	/**
	 * How far the bot's line lies to the side of the road after {@code walked} units of it: the base of the trip and a slow wave.
	 * @return game units, + to the left of the way, at most {@value #LANE_MAX} either way
	 */
	static double across(long walker, long trip, double walked)
	{
		final double width = habit(walker).width();
		final double base = between(-BASE_MAX, BASE_MAX, unit(walker, trip, SALT_BASE, 0)) * width;
		final double swing = between(WAVE_MAX * 0.5, WAVE_MAX, unit(walker, trip, SALT_SWING, 0)) * width;
		final double length = between(WAVE_LENGTH_MIN, WAVE_LENGTH_MAX, unit(walker, trip, SALT_LENGTH, 0));
		final double turn = (2 * Math.PI * walked) / length;
		final double wave = (0.8 * Math.sin(turn + (2 * Math.PI * unit(walker, trip, SALT_PHASE, 0)))) + (0.2 * Math.sin((turn / 0.6) + (2 * Math.PI * unit(walker, trip, SALT_PHASE_2, 0))));
		return Math.max(-LANE_MAX, Math.min(LANE_MAX, base + (swing * wave)));
	}

	/**
	 * How far the turn at road point {@code i} is moved along the way: not everybody turns on the same spot.
	 * @param before length of the leg that comes to the point, game units
	 * @param after length of the leg that leaves it, game units
	 * @return game units, + forward, at most {@value #TURN_MAX} and {@link #TURN_SHARE} of the shorter leg; 0 at a leg over {@value #TURN_LEG_MAX}
	 */
	static double along(long walker, long trip, int i, double before, double after)
	{
		if (Math.max(before, after) > TURN_LEG_MAX)
		{
			return 0;
		}
		final double most = Math.min(TURN_MAX, Math.min(before, after) * TURN_SHARE);
		return between(-most, most, unit(walker, trip, SALT_TURN, i));
	}

	// ---------------------------------------------------------------- the stops

	/**
	 * How far the bot walks before its {@code n}-th stop of the trip.
	 * @param town in a town (a peace zone), else in the field
	 * @return game units since the stop before; {@link Integer#MAX_VALUE} - this bot does not stop there
	 */
	static int stopAfter(long walker, long trip, int n, boolean town)
	{
		final Habit h = habit(walker);
		final double u = unit(walker, trip, SALT_STOP_AFTER, (n * 2L) + (town ? 1 : 0));
		if (town)
		{
			return (int) Math.round(between(h.town().from, h.town().to, u));
		}
		return h.field() == Field.NONE ? Integer.MAX_VALUE : (int) Math.round(between(h.field().from, h.field().to, u));
	}

	/** How long the {@code n}-th stop of the trip lasts, milliseconds (the short ones are more frequent). */
	static int stopMs(long walker, long trip, int n, boolean town)
	{
		final double u = Math.pow(unit(walker, trip, SALT_STOP_MS, (n * 2L) + (town ? 1 : 0)), 1.5);
		return (int) Math.round(town ? between(TOWN_STOP_MS_MIN, TOWN_STOP_MS_MAX, u) : between(FIELD_STOP_MS_MIN, FIELD_STOP_MS_MAX, u));
	}

	/**
	 * Is it time to stop?
	 * @param walked game units walked since the last stop
	 * @param sinceMs milliseconds since the end of the last stop
	 * @param after {@link #stopAfter}
	 */
	static boolean stopDue(double walked, long sinceMs, int after, boolean town)
	{
		return (after != Integer.MAX_VALUE) && (walked >= Math.max(after, town ? TOWN_STOP_GAP : FIELD_STOP_GAP)) && (sinceMs >= (town ? TOWN_STOP_GAP_MS : FIELD_STOP_GAP_MS));
	}

	// ---------------------------------------------------------------- the dashes in a town

	/** In how many short dashes the {@code leg}-th straight leg of the trip, {@code length} units long, is walked: 1 (in one go) .. 3. */
	static int dashes(long walker, long trip, int leg, double length)
	{
		if ((length < DASH_MIN_LEG) || (unit(walker, trip, SALT_DASH, leg) >= habit(walker).town().dashes))
		{
			return 1;
		}
		return (length >= DASH_THREE_LEG) && (unit(walker, trip, SALT_DASH_THREE, leg) < 0.4) ? 3 : 2;
	}

	/**
	 * Where the next dash ends: the share (0..1) of the way left, {@code left} more dashes come after it (1 or 2).
	 */
	static double dashPart(long walker, long trip, int leg, int left)
	{
		return between(0.85, 1.15, unit(walker, trip, SALT_DASH_PART, (leg * 4L) + left)) / (left + 1);
	}

	/** How far to the side of the straight leg the dash ends: {@value #DASH_SIDE_MIN}..{@value #DASH_SIDE_MAX} game units, + to the left. */
	static double dashSide(long walker, long trip, int leg, int left)
	{
		final long n = (leg * 4L) + left;
		final double side = between(DASH_SIDE_MIN, DASH_SIDE_MAX, unit(walker, trip, SALT_DASH_SIDE, n));
		return unit(walker, trip, SALT_DASH_SIGN, n) < 0.5 ? -side : side;
	}

	// ---------------------------------------------------------------- the side of an NPC

	/** Is a goal with this arrive distance (game units) approached from the bot's own side? */
	static boolean approaches(int arrive)
	{
		return (arrive >= APPROACH_ARRIVE_MIN) && (arrive <= APPROACH_ARRIVE_MAX);
	}

	/** Radians off the side the bot comes from: where around the NPC it stops on this visit, up to {@value #APPROACH_TURN} degrees either way. */
	static double approachTurn(long walker, long trip)
	{
		return Math.toRadians(between(-APPROACH_TURN, APPROACH_TURN, unit(walker, trip, SALT_APPROACH_TURN, 0)));
	}

	/** Game units from the NPC to where the bot stops: {@value #APPROACH_NEAR}..{@value #APPROACH_FAR}, always inside {@code arrive}. */
	static int approachDistance(long walker, long trip, int arrive)
	{
		return (int) Math.round(between(APPROACH_NEAR, Math.min(APPROACH_FAR, arrive - APPROACH_INSIDE), unit(walker, trip, SALT_APPROACH_FAR, 0)));
	}
}
