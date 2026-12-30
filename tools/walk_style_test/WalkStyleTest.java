package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * ADR-0108 harness (owner quiz 24.12: "the spread on the roads", "stops and short clicks in the towns", "a different pace in the field"): the
 * gait of a bot (AiWalkStyle) on numbers - the same answer for the same seeds, the limits and the smoothness of its line, two bots and two
 * trips apart, the habits, the timetable of the stops on its own clock and the time lost to them, the dashes, the side of an NPC, the switch
 * life.ini HumanWalk; the wiring in AiMove by the text of its source; and spoiled rules / copies of the source that the checks must catch. No
 * game, no database, no geodata. Argument: the folder of the module's sources. The last line: "WALK STYLE TEST ALL OK (N)".
 */
public class WalkStyleTest
{
	private static final int BOTS = 400;
	private static final int FIRST_ID = 268_400_000;
	/** Units of road looked at for every line, and the step along it. */
	private static final int ROAD = 12_000;
	private static final int STEP = 20;

	static int ok;
	static int bad;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("  FAIL " + what);
		}
	}

	public static void main(String[] args)
	{
		try
		{
			seeds();
			line();
			turns();
			habits();
			stops();
			dashes();
			approach();
			theSwitch();
			wiring(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			check(false, "an exception: " + t);
		}
		System.out.println(bad == 0 ? "WALK STYLE TEST ALL OK (" + ok + ")" : "WALK STYLE TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	static long bot(int i)
	{
		return AiWalkStyle.walker(FIRST_ID + i);
	}

	static long trip(int n)
	{
		return AiWalkStyle.trip(83_400 + (n * 13), 148_600, 1_700_000_000_000L + (n * 61_000L));
	}

	// ---------------------------------------------------------------- the seeds

	private static void seeds()
	{
		System.out.println("--- the seeds");
		check(AiWalkStyle.walker(FIRST_ID) == AiWalkStyle.walker(FIRST_ID), "one object id - one seed");
		check(AiWalkStyle.walker(FIRST_ID) != AiWalkStyle.walker(FIRST_ID + 1), "two neighbouring object ids - two seeds");
		check(AiWalkStyle.trip(1000, -2000, 5000) == AiWalkStyle.trip(1000, -2000, 5000), "one goal at one time - one trip");
		check(AiWalkStyle.trip(1000, -2000, 5000) != AiWalkStyle.trip(1000, -2000, 5001), "the same goal later - another trip");
		check(AiWalkStyle.trip(1000, -2000, 5000) != AiWalkStyle.trip(-2000, 1000, 5000), "another goal - another trip");
		boolean same = true;
		for (int i = 0; i < 50; i++)
		{
			final long w = bot(i);
			final long t = trip(i);
			same &= AiWalkStyle.habit(w).equals(AiWalkStyle.habit(w));
			same &= AiWalkStyle.across(w, t, 777) == AiWalkStyle.across(w, t, 777);
			same &= AiWalkStyle.along(w, t, 3, 500, 500) == AiWalkStyle.along(w, t, 3, 500, 500);
			same &= AiWalkStyle.stopAfter(w, t, 2, true) == AiWalkStyle.stopAfter(w, t, 2, true);
			same &= AiWalkStyle.stopMs(w, t, 2, true) == AiWalkStyle.stopMs(w, t, 2, true);
			same &= AiWalkStyle.dashes(w, t, 1, 2000) == AiWalkStyle.dashes(w, t, 1, 2000);
			same &= AiWalkStyle.approachTurn(w, t) == AiWalkStyle.approachTurn(w, t);
		}
		check(same, "the same seeds - the same answers (nothing twitches between two ticks)");
	}

	// ---------------------------------------------------------------- the line along the road

	interface Line
	{
		double at(long walker, long trip, double walked);
	}

	/** No line leaves the limit. */
	static boolean limited(Line l)
	{
		for (int i = 0; i < BOTS; i++)
		{
			for (int d = 0; d < ROAD; d += STEP * 5)
			{
				if (Math.abs(l.at(bot(i), trip(i), d)) > AiWalkStyle.LANE_MAX)
				{
					return false;
				}
			}
		}
		return true;
	}

	/** The line never jumps to the side between two points near each other. */
	static boolean smooth(Line l)
	{
		for (int i = 0; i < BOTS; i++)
		{
			for (int d = 0; d < ROAD; d += STEP)
			{
				if (Math.abs(l.at(bot(i), trip(i), d + STEP) - l.at(bot(i), trip(i), d)) > ((AiWalkStyle.SLOPE_MAX * STEP) + 1e-6))
				{
					return false;
				}
			}
		}
		return true;
	}

	/** The share of the pairs whose lines lie {@code gap} apart somewhere on the road. */
	static double apart(Line l, boolean twoBots, double gap)
	{
		int far = 0;
		for (int i = 0; i < BOTS; i++)
		{
			final long w2 = twoBots ? bot(i + 1) : bot(i);
			final long t2 = twoBots ? trip(i) : trip(i + 1);
			double most = 0;
			for (int d = 0; d < ROAD; d += STEP * 5)
			{
				most = Math.max(most, Math.abs(l.at(bot(i), trip(i), d) - l.at(w2, t2, d)));
			}
			far += most >= gap ? 1 : 0;
		}
		return far / (double) BOTS;
	}

	/** The share of the places on the road where two bots of one trip run {@code gap} or more apart. */
	static double beside(Line l, double gap)
	{
		int far = 0;
		int all = 0;
		for (int i = 0; i < BOTS; i++)
		{
			for (int d = 0; d < ROAD; d += STEP * 25)
			{
				all++;
				far += Math.abs(l.at(bot(i), trip(i), d) - l.at(bot(i + 1), trip(i), d)) >= gap ? 1 : 0;
			}
		}
		return far / (double) all;
	}

	private static void line()
	{
		System.out.println("--- the line along the road");
		final Line own = AiWalkStyle::across;
		check((AiWalkStyle.LANE_MAX > 260) && (AiWalkStyle.LANE_MAX >= 320) && (AiWalkStyle.LANE_MAX <= 360), "the limit is wider than the fixed lanes (" + AiWalkStyle.LANE_MAX + " > 260)");
		check(limited(own), "no line of " + BOTS + " bots leaves +-" + AiWalkStyle.LANE_MAX);
		double most = 0;
		boolean left = false;
		boolean right = false;
		for (int i = 0; i < BOTS; i++)
		{
			for (int d = 0; d < ROAD; d += STEP * 5)
			{
				final double v = own.at(bot(i), trip(i), d);
				most = Math.max(most, Math.abs(v));
				left |= v > 150;
				right |= v < -150;
			}
		}
		check(most > 260, "the widest line goes farther than the old +-260 (" + (int) most + ")");
		check(left && right, "both sides of the road are walked");
		check(smooth(own), "no line drifts faster than " + AiWalkStyle.SLOPE_MAX + " across per unit of road");
		final double bots = apart(own, true, 60);
		check(bots >= 0.95, "two bots on one road - two lines, 60+ apart somewhere (" + (int) (bots * 100) + " % of the pairs)");
		final double near = beside(own, 60);
		check(near >= 0.6, "two bots side by side on the road - 60+ apart in most places (" + (int) (near * 100) + " %)");
		final double trips = apart(own, false, 60);
		check(trips >= 0.9, "one bot on two trips - two lines (" + (int) (trips * 100) + " %)");
		int wander = 0;
		for (int i = 0; i < BOTS; i++)
		{
			double min = Double.MAX_VALUE;
			double max = -Double.MAX_VALUE;
			for (int d = 0; d < ROAD; d += STEP * 5)
			{
				final double v = own.at(bot(i), trip(i), d);
				min = Math.min(min, v);
				max = Math.max(max, v);
			}
			wander += (max - min) >= 40 ? 1 : 0;
		}
		check(wander == BOTS, "every line wanders along the road, none runs by a ruler (" + wander + " of " + BOTS + ")");

		// Spoiled rules.
		check(!limited((w, t, d) -> own.at(w, t, d) * 1.6), "spoil caught: a line 1.6 times wider leaves the limit");
		check(!smooth((w, t, d) -> own.at(w, t + (long) d, d)), "spoil caught: a line drawn anew at every step jumps");
		check(apart((w, t, d) -> own.at(w, 7, d), false, 60) < 0.9, "spoil caught: a line that forgets the trip is the same on every walk");
		check(apart((w, t, d) -> own.at(5, t, d), true, 60) < 0.95, "spoil caught: a line that forgets the bot is a train");
	}

	private static void turns()
	{
		System.out.println("--- the turns");
		boolean within = true;
		boolean ordered = true;
		int moved = 0;
		int differ = 0;
		for (int i = 0; i < BOTS; i++)
		{
			for (int k = 1; k < 10; k++)
			{
				final double leg = 60 + (k * 100);
				final double a = AiWalkStyle.along(bot(i), trip(i), k, leg, leg + 40);
				within &= Math.abs(a) <= Math.min(AiWalkStyle.TURN_MAX, leg * AiWalkStyle.TURN_SHARE);
				ordered &= (AiWalkStyle.along(bot(i), trip(i), k + 1, leg, leg) - AiWalkStyle.along(bot(i), trip(i), k, leg, leg)) > -leg;
				moved += Math.abs(a) >= 10 ? 1 : 0;
				differ += Math.abs(a - AiWalkStyle.along(bot(i + 1), trip(i), k, leg, leg + 40)) >= 5 ? 1 : 0;
			}
		}
		check(within, "a turn moves at most " + AiWalkStyle.TURN_MAX + " and a quarter of the shorter leg");
		check(ordered, "two turns in a row never change places");
		check(moved > (BOTS * 9 * 0.6), "most turns are moved (" + moved + " of " + (BOTS * 9) + ")");
		check(differ > (BOTS * 9 * 0.7), "two bots turn on two spots (" + differ + " of " + (BOTS * 9) + ")");
		check(AiWalkStyle.along(bot(1), trip(1), 1, 300, AiWalkStyle.TURN_LEG_MAX + 1) == 0, "a leg over " + AiWalkStyle.TURN_LEG_MAX + " - the turn stays (no order over 3 000)");
	}

	// ---------------------------------------------------------------- the habits

	private static void habits()
	{
		System.out.println("--- the habits");
		final int[] town = new int[AiWalkStyle.Town.values().length];
		final int[] field = new int[AiWalkStyle.Field.values().length];
		boolean range = true;
		final java.util.Set<Integer> looks = new java.util.TreeSet<>();
		final int n = 4000;
		for (int i = 0; i < n; i++)
		{
			final AiWalkStyle.Habit h = AiWalkStyle.habit(bot(i));
			town[h.town().ordinal()]++;
			field[h.field().ordinal()]++;
			looks.add(h.lookahead());
			range &= (h.width() >= AiWalkStyle.WIDTH_MIN) && (h.width() <= 1) && (h.lookahead() >= AiWalkStyle.CUT_LOOKAHEAD_MIN) && (h.lookahead() <= AiWalkStyle.CUT_LOOKAHEAD_MAX) && (h.maxSkipped() >= AiWalkStyle.CUT_SKIPPED_MIN) && (h.maxSkipped() <= AiWalkStyle.CUT_SKIPPED_MAX);
		}
		check(range, "width, look ahead and the skipped part of " + n + " bots are inside their limits");
		check(looks.size() == ((AiWalkStyle.CUT_LOOKAHEAD_MAX - AiWalkStyle.CUT_LOOKAHEAD_MIN) + 1), "every boldness of the corner cut is met " + looks);
		check((AiWalkStyle.CUT_LOOKAHEAD_MIN <= AiMove.CUT_LOOKAHEAD) && (AiWalkStyle.CUT_LOOKAHEAD_MAX >= AiMove.CUT_LOOKAHEAD) && (AiWalkStyle.CUT_SKIPPED_MIN <= AiMove.CUT_MAX_SKIPPED) && (AiWalkStyle.CUT_SKIPPED_MAX >= AiMove.CUT_MAX_SKIPPED), "the corner cuts lie around the fixed ones (" + AiMove.CUT_LOOKAHEAD + ", " + AiMove.CUT_MAX_SKIPPED + ")");
		share("in the field never stops", field[AiWalkStyle.Field.NONE.ordinal()], n, 0.35);
		share("in the field stops rarely", field[AiWalkStyle.Field.RARE.ordinal()], n, 0.45);
		share("in the field stops often", field[AiWalkStyle.Field.OFTEN.ordinal()], n, 0.20);
		share("in a town walks through", town[AiWalkStyle.Town.STEADY.ordinal()], n, 0.25);
		share("in a town as usual", town[AiWalkStyle.Town.USUAL.ordinal()], n, 0.50);
		share("in a town is fidgety", town[AiWalkStyle.Town.FIDGETY.ordinal()], n, 0.25);
	}

	private static void share(String what, int count, int of, double wanted)
	{
		check(Math.abs((count / (double) of) - wanted) <= 0.04, what + ": " + ((100 * count) / of) + " % of the bots (" + (int) Math.round(wanted * 100) + ")");
	}

	// ---------------------------------------------------------------- the stops

	interface Due
	{
		boolean is(double walked, long sinceMs, int after, boolean town);
	}

	/** One bot walks {@code units} at {@code speed}, asked every 0.6 s as AiMove asks: {walk before the stop, ms since the last one, its length}. */
	static List<double[]> walk(long w, long t, boolean town, int units, int speed, Due due)
	{
		final List<double[]> out = new ArrayList<>();
		double walked = 0;
		double all = 0;
		long now = 100_000_000L;
		long last = 0;
		int n = 0;
		while (all < units)
		{
			now += 600;
			walked += speed * 0.6;
			all += speed * 0.6;
			if (due.is(walked, now - last, AiWalkStyle.stopAfter(w, t, n, town), town))
			{
				final int ms = AiWalkStyle.stopMs(w, t, n, town);
				out.add(new double[]
				{
					walked,
					now - last,
					ms
				});
				n++;
				walked = 0;
				now += ms;
				last = now;
			}
		}
		return out;
	}

	/** Every stop keeps its distance and its time from the one before. */
	static boolean spaced(boolean town, int speed, Due due)
	{
		for (int i = 0; i < BOTS; i++)
		{
			for (double[] s : walk(bot(i), trip(i), town, 120_000, speed, due))
			{
				if ((s[0] < (town ? AiWalkStyle.TOWN_STOP_GAP : AiWalkStyle.FIELD_STOP_GAP)) || (s[1] < (town ? AiWalkStyle.TOWN_STOP_GAP_MS : AiWalkStyle.FIELD_STOP_GAP_MS)))
				{
					return false;
				}
			}
		}
		return true;
	}

	private static void stops()
	{
		System.out.println("--- the stops");
		check((AiWalkStyle.TOWN_STOP_GAP >= 400) && (AiWalkStyle.FIELD_STOP_GAP >= 3000), "the quiz: at most one stop per 400 units in a town, per 3 000 in the field");
		final Due own = AiWalkStyle::stopDue;
		boolean length = true;
		boolean plan = true;
		final List<Integer> lengths = new ArrayList<>();
		for (int i = 0; i < BOTS; i++)
		{
			for (int n = 0; n < 20; n++)
			{
				final int town = AiWalkStyle.stopMs(bot(i), trip(i), n, true);
				final int field = AiWalkStyle.stopMs(bot(i), trip(i), n, false);
				length &= (town >= 1000) && (town <= 4000) && (field >= 1000) && (field <= 3000);
				lengths.add(town);
				plan &= (AiWalkStyle.stopAfter(bot(i), trip(i), n, true) >= AiWalkStyle.TOWN_STOP_GAP) && (AiWalkStyle.stopAfter(bot(i), trip(i), n, false) >= AiWalkStyle.FIELD_STOP_GAP);
			}
		}
		lengths.sort(null);
		check(length, "a stop lasts 1-4 s in a town, 1-3 s in the field");
		check((lengths.get(lengths.size() / 10) < 1500) && (lengths.get((lengths.size() * 9) / 10) > 3000), "the stops are of every length (10 % under " + lengths.get(lengths.size() / 10) + " ms, 10 % over " + lengths.get((lengths.size() * 9) / 10) + " ms)");
		check(plan, "the timetable never asks for two stops too near each other");
		check(spaced(true, 150, own) && spaced(true, 300, own), "in a town the stops keep " + AiWalkStyle.TOWN_STOP_GAP + " units and " + AiWalkStyle.TOWN_STOP_GAP_MS + " ms");
		check(spaced(false, 150, own) && spaced(false, 300, own), "in the field the stops keep " + AiWalkStyle.FIELD_STOP_GAP + " units and " + AiWalkStyle.FIELD_STOP_GAP_MS + " ms");
		check(!spaced(true, 300, (w, s, a, t) -> w >= 100), "spoil caught: a rule that stops every 100 units");
		check(!spaced(false, 300, (w, s, a, t) -> w >= 3000), "spoil caught: a rule that forgets the time between two stops");

		// The time lost in the field, by habit.
		final double[] lost = new double[AiWalkStyle.Field.values().length];
		final double[] time = new double[lost.length];
		int silent = 0;
		boolean noneStands = true;
		boolean everyTown = true;
		for (int i = 0; i < BOTS; i++)
		{
			final int k = AiWalkStyle.habit(bot(i)).field().ordinal();
			final List<double[]> s = walk(bot(i), trip(i), false, 200_000, AiWalkStyle.RUN_SPEED, own);
			double ms = 0;
			for (double[] one : s)
			{
				ms += one[2];
			}
			lost[k] += ms;
			time[k] += ((200_000.0 / AiWalkStyle.RUN_SPEED) * 1000) + ms;
			silent += s.isEmpty() ? 1 : 0;
			noneStands &= (k != AiWalkStyle.Field.NONE.ordinal()) || s.isEmpty();
			everyTown &= !walk(bot(i), trip(i), true, 20_000, AiWalkStyle.RUN_SPEED, own).isEmpty();
		}
		check(noneStands, "a bot of the habit NONE never stops in the field");
		check((silent >= (BOTS * 0.25)) && (silent <= (BOTS * 0.45)), "about a third of the bots walk the field without a stop (" + silent + " of " + BOTS + ")");
		check(everyTown, "in the towns everybody stops sooner or later (20 000 units)");
		for (AiWalkStyle.Field f : AiWalkStyle.Field.values())
		{
			final double loss = lost[f.ordinal()] / time[f.ordinal()];
			check(loss <= AiWalkStyle.FIELD_LOSS_MAX, "in the field the habit " + f + " loses " + (Math.round(loss * 1000) / 10.0) + " % of the time (3 % at most)");
		}
		final double all = (lost[0] + lost[1] + lost[2]) / (time[0] + time[1] + time[2]);
		check((all > 0.002) && (all <= AiWalkStyle.FIELD_LOSS_MAX), "in the field all the bots together lose " + (Math.round(all * 1000) / 10.0) + " %");
		check(!AiWalkStyle.stopDue(1e9, Long.MAX_VALUE, Integer.MAX_VALUE, false), "no timetable (MAX_VALUE) - no stop however far it walked");
	}

	// ---------------------------------------------------------------- the dashes and the side of an NPC

	private static void dashes()
	{
		System.out.println("--- the dashes");
		boolean range = true;
		boolean side = true;
		boolean part = true;
		final int[] count = new int[4];
		int left = 0;
		int all = 0;
		for (int i = 0; i < BOTS; i++)
		{
			for (int leg = 1; leg <= 5; leg++)
			{
				range &= AiWalkStyle.dashes(bot(i), trip(i), leg, AiWalkStyle.DASH_MIN_LEG - 1) == 1;
				range &= AiWalkStyle.dashes(bot(i), trip(i), leg, AiWalkStyle.DASH_THREE_LEG - 1) <= 2;
				final int d = AiWalkStyle.dashes(bot(i), trip(i), leg, 2400);
				range &= (d >= 1) && (d <= 3);
				count[Math.max(0, Math.min(3, d))]++;
				for (int rest = 1; rest <= 2; rest++)
				{
					final double s = AiWalkStyle.dashSide(bot(i), trip(i), leg, rest);
					side &= (Math.abs(s) >= AiWalkStyle.DASH_SIDE_MIN) && (Math.abs(s) <= AiWalkStyle.DASH_SIDE_MAX);
					left += s > 0 ? 1 : 0;
					all++;
					final double p = AiWalkStyle.dashPart(bot(i), trip(i), leg, rest);
					part &= (p > 0.25) && (p < 0.6);
				}
			}
		}
		check(range, "a leg under " + AiWalkStyle.DASH_MIN_LEG + " - in one go, under " + AiWalkStyle.DASH_THREE_LEG + " - at most two, longer - at most three");
		check((count[1] > (BOTS * 5 * 0.35)) && (count[2] > (BOTS * 5 * 0.15)) && (count[3] > (BOTS * 5 * 0.1)), "long legs: " + count[1] + " in one go, " + count[2] + " in two, " + count[3] + " in three");
		check((AiWalkStyle.DASH_SIDE_MIN == 60) && (AiWalkStyle.DASH_SIDE_MAX == 120) && side, "a dash ends 60-120 to the side");
		check((left > (all * 0.4)) && (left < (all * 0.6)), "to both sides alike (" + left + " of " + all + ")");
		check(part, "a dash is a fair part of the way left");
	}

	private static void approach()
	{
		System.out.println("--- the side of an NPC");
		check(!AiWalkStyle.approaches(99) && AiWalkStyle.approaches(100) && AiWalkStyle.approaches(170) && AiWalkStyle.approaches(250) && !AiWalkStyle.approaches(251), "a talk (arrive 100-250) - from the own side; an exact goal, a place on the map - as before");
		boolean inside = true;
		boolean turn = true;
		int apart = 0;
		int visits = 0;
		for (int i = 0; i < BOTS; i++)
		{
			for (int arrive : new int[] { 100, 110, 120, 170, 250 })
			{
				final int d = AiWalkStyle.approachDistance(bot(i), trip(i), arrive);
				inside &= (d >= AiWalkStyle.APPROACH_NEAR) && (d <= AiWalkStyle.APPROACH_FAR) && (d <= (arrive - AiWalkStyle.APPROACH_INSIDE));
			}
			final double a = AiWalkStyle.approachTurn(bot(i), trip(i));
			turn &= Math.abs(a) <= Math.toRadians(AiWalkStyle.APPROACH_TURN);
			apart += spot(bot(i), trip(i), bot(i + 1), trip(i)) >= 30 ? 1 : 0;
			visits += spot(bot(i), trip(i), bot(i), trip(i + 1)) >= 30 ? 1 : 0;
		}
		check(inside, "the bot stops " + AiWalkStyle.APPROACH_NEAR + "-" + AiWalkStyle.APPROACH_FAR + " from the NPC and inside the arrive distance (the goal is reached)");
		check(turn, "up to " + AiWalkStyle.APPROACH_TURN + " degrees to either side of its way");
		check(apart >= (BOTS * 0.7), "two bots at one NPC stand 30+ apart (" + apart + " of " + BOTS + " pairs)");
		check(visits >= (BOTS * 0.7), "one bot on two visits - two spots (" + visits + " of " + BOTS + ")");
	}

	/** How far apart two visits (arrive 170) end around one NPC. */
	private static double spot(long w1, long t1, long w2, long t2)
	{
		final double a = AiWalkStyle.approachTurn(w1, t1);
		final double b = AiWalkStyle.approachTurn(w2, t2);
		final int r = AiWalkStyle.approachDistance(w1, t1, 170);
		final int s = AiWalkStyle.approachDistance(w2, t2, 170);
		return Math.hypot((Math.cos(a) * r) - (Math.cos(b) * s), (Math.sin(a) * r) - (Math.sin(b) * s));
	}

	// ---------------------------------------------------------------- the switch

	private static void theSwitch() throws Exception
	{
		System.out.println("--- life.ini HumanWalk");
		check(AiLife.HUMAN_WALK_DEFAULT && AiWalkStyle.on(), "on by default");
		final Field f = AiLife.class.getDeclaredField("_humanWalk");
		f.setAccessible(true);
		f.setBoolean(null, false);
		check(!AiWalkStyle.on(), "HumanWalk = false - AiWalkStyle.on() is false");
		f.setBoolean(null, true);
		check(AiWalkStyle.on(), "and back");
	}

	// ---------------------------------------------------------------- the wiring by the text

	/** The text of the method that begins with {@code signature}, "" - none. */
	static String body(String src, String signature)
	{
		final int at = src.indexOf(signature);
		final int end = at < 0 ? -1 : src.indexOf("\n\t}\n", at);
		return end < 0 ? "" : src.substring(at, end);
	}

	static boolean before(String text, String first, String second)
	{
		final int a = text.indexOf(first);
		final int b = text.indexOf(second);
		return (a >= 0) && (b >= 0) && (a < b);
	}

	/** @return the names of the sentinels that fail on this text of AiMove.java (empty - all hold) */
	static List<String> sentinels(String src)
	{
		final List<String> out = new ArrayList<>();
		final String go = body(src, "private Result go(int x, int y, int z, int arrive, String why, Npc npc)");
		if (!before(go, "if (stands(player, now, dist))", "if (frozen(player, now))") || !before(go, "if (atGoal(dist, arrive, z - player.getZ()))", "if (stands(player, now, dist))"))
		{
			out.add("go: a stop is looked at after the arrival and before every watchdog");
		}
		final String stands = body(src, "private boolean stands(Player player, long now, double dist)");
		for (String s : new String[] { "_lastProgress += stood;", "_anchorSince += stood;", "_stillSince = now;", "_frozenSince = now;", "_frozenLastCall = now;" })
		{
			if (!stands.contains(s))
			{
				out.add("stands: the watchdog is moved on - " + s);
			}
		}
		if (!stands.contains("!unhurried(player, now)") || !stands.contains("&& unhurried(player, now))"))
		{
			out.add("stands: only a bot in no hurry stops, and a stop ends when it is in a hurry");
		}
		if (!before(stands, "if (!AiWalkStyle.on())", "player.stopMove(null);"))
		{
			out.add("stands: the switch is asked before a stop");
		}
		final String calm = body(src, "private boolean unhurried(Player player, long now)");
		for (String s : new String[] { "_liveGoal", "stepsAsideAt(_arrive)", "player.isInCombat()", "AiWalkStyle.AFTER_FIGHT_MS", "player.getKarma() > 0", "player.getPvpFlag() != 0", "party.getLeader() != player", "AiGoals.Mode.ASSIST", "getHunt().sweeping()", "_bot.isEscaping()", "AiMeet.of(_bot)", "AiRaid.busy(_bot)", "AiSiege.busy(_bot)", "AiRival.feudOf(player)" })
		{
			if (!calm.contains(s))
			{
				out.add("unhurried asks " + s);
			}
		}
		if (calm.contains("AiCompanion"))
		{
			out.add("unhurried: no word about the companion by name");
		}
		if (!body(src, "private int[] dash(Player player, int x, int y, int z)").contains("ZoneId.PEACE") || !body(src, "private int[] dash(Player player, int x, int y, int z)").contains("!AiWalkStyle.on()"))
		{
			out.add("dash: only in a town and by the switch");
		}
		if (!body(src, "private Hop besideGoal(Player player, double dist)").contains("!AiWalkStyle.on()"))
		{
			out.add("besideGoal: by the switch");
		}
		if (!src.contains("_styled = _laneOn && AiWalkStyle.on() && stepsAsideAt(_arrive);"))
		{
			out.add("setRoad: the own line only where lanes are walked, by the switch, not to an exact goal");
		}
		final String lane = body(src, "private int[] lanePoint(Player player, int i)");
		if (!lane.contains("((i + 1) >= pts.size()) || (i == _keepIdx) ? pts.get(i) : ownPoint(") || !lane.contains("laneShift(prev, roadPrev, pts.get(i), pts.get(i + 1), _laneSlot, player.getInstanceId())"))
		{
			out.add("lanePoint: the end and the anchor stay, the fixed lane is kept for HumanWalk = false");
		}
		return out;
	}

	private static void wiring(Path srcDir) throws Exception
	{
		System.out.println("--- the wiring in AiMove");
		final String src = Files.readString(srcDir.resolve("AiMove.java"), StandardCharsets.UTF_8).replace("\r\n", "\n");
		final List<String> failed = sentinels(src);
		check(failed.isEmpty(), "AiMove.java: " + (failed.isEmpty() ? "every sentinel holds" : failed));
		spoil(src, "\t\t\t_lastProgress += stood;\n", "", "a stop counts as no progress");
		spoil(src, "\t\t\t_frozenSince = now;\n\t\t\t_frozenLastCall = now;\n\t\t\tif ((now < _pauseUntil)", "\t\t\tif ((now < _pauseUntil)", "a stop counts as frozen");
		spoil(src, "_liveGoal || !stepsAsideAt(_arrive) || player.isInCombat()", "!stepsAsideAt(_arrive) || player.isInCombat()", "a bot stops on its way after a player");
		spoil(src, "_bot.getHunt().sweeping()", "false", "a stop over the sweep");
		spoil(src, "_styled = _laneOn && AiWalkStyle.on() && stepsAsideAt(_arrive);", "_styled = _laneOn;", "the switch does not bring the lanes back");
		spoil(src, " || (i == _keepIdx)", "", "the anchor of a goal road is moved");

		final String style = Files.readString(srcDir.resolve("AiWalkStyle.java"), StandardCharsets.UTF_8).replace("\r\n", "\n");
		check(!style.contains("import org.l2jmobius") && !style.contains("GeoEngine."), "AiWalkStyle.java: no core, no geodata");
		final String code = style.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\n]*", "");
		check((code.split("AiLife\\.", -1).length - 1) == 1, "AiWalkStyle.java: life.ini is read in one place (on)");
	}

	private static void spoil(String src, String from, String to, String what)
	{
		check(src.contains(from), "spoil applies (" + what + ")");
		check(!sentinels(src.replace(from, to)).isEmpty(), "spoil caught: " + what);
	}
}
