package org.l2jmobius.gameserver.aibots;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;

/**
 * 11.12 harness (owner quiz 11.12, "human walking"): the pure rules of AiMove on the real geodata, no game, no database, no KB.
 * <ul>
 * <li>corner cuts ({@code AiMove.cutAhead}): a zigzag on open ground is walked straight to the farthest point; a point behind a wall is not
 * skipped; the skipped part is never longer than {@code CUT_MAX_SKIPPED};</li>
 * <li>lanes ({@code AiMove.laneSlot / laneShift / lanes}): the slots -2..+2 give five different lines across the way, the end point is kept,
 * a lane point behind a wall is dropped (the road point itself);</li>
 * <li>ADR-0108 (owner quiz 24.12): the own line ({@code AiMove.styleShift}) on open ground and at a wall, the corner cut by a habit (the
 * numbers of the gait itself - tools\walk_style_test);</li>
 * <li>the fan behind a party leader ({@code AiMove.FAN / fanOffset / fanCourse / fanPoint / fanRepoint / fanWalk}): behind him, 200+ apart,
 * within the ASSIST leash, the hysteresis; a slot behind a wall - a spot walked to straight from him;</li>
 * <li>the step aside ({@code AiMove.sideStep}): another player on the spot - a spot 100-200 away, walked to straight, 80+ from everyone;
 * nobody near - no step; a wall on the way out - another way; an exact goal - no step; MOVING while the step goes on
 * ({@code AiMove.stepsAsideAt / crowdStepState});</li>
 * <li>11.12 review sentinels on the source text: the learned route is dropped for the goal and forgotten on a new one (AiMove), the assist
 * of the leader reads the core's AltPartyRange and still repeats the core's AutoPlayTaskManager lines, a member farther than NEAR_LEADER
 * catches up, the party is read once (AiHunt).</li>
 * </ul>
 * The test places (open ground, a wall with a way round it) are found by the harness itself in one geodata region by the geodata checks the
 * rules use (no coordinates from memory). Arguments: the geodata folder, an empty folder for the datapack root (no doors, no fences), the
 * region ("22_22"), the project root (the sources read by the sentinels; default - the current folder). The last line: "WALK TEST ALL OK
 * (N)" or "WALK TEST FAILED (bad of N)".
 */
public class WalkTest
{
	static int ok;
	static int bad;
	static GeoEngine geo;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("FAIL " + what);
		}
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			code = run(args);
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("WALK TEST FAILED: " + e);
		}
		finally
		{
			System.out.flush();
			System.exit(code);
		}
	}

	static int run(String[] args)
	{
		if (args.length < 3)
		{
			System.out.println("usage: WalkTest <geodata folder> <empty datapack folder> <region X_Y>");
			return 1;
		}
		GeoEngineConfig.GEODATA_PATH = Path.of(args[0]);
		GeoEngineConfig.PATHFINDING = 2;
		GeoEngineConfig.PATHFIND_BUFFERS = "100x6;128x6;192x6;256x4;320x4;384x4;500x2";
		ServerConfig.DATAPACK_ROOT = new File(args[1]);
		geo = GeoEngine.getInstance();
		final String[] rxy = args[2].split("_");
		// Region file X_Y covers x from (X - 20) << 15, y from (Y - 18) << 15, 32 768 each (CLAUDE.md, "GeoSim").
		final int minX = (Integer.parseInt(rxy[0]) - 20) << 15;
		final int minY = (Integer.parseInt(rxy[1]) - 18) << 15;
		final int maxX = minX + 32768;
		final int maxY = minY + 32768;
		check(geo.hasGeo(minX + 16384, minY + 16384), "region " + args[2] + " has geodata");

		pureNumbers();
		reviewRules();
		sourceSentinels(Path.of(args.length > 3 ? args[3] : "."));
		final int[] open = openField(minX, maxX, minY, maxY);
		check(open != null, "open ground found in the region" + (open == null ? "" : " at " + open[0] + "," + open[1] + "," + open[2]));
		if (open != null)
		{
			openGround(open);
		}
		final int[][] wall = wallWithWayRound(minX, maxX, minY, maxY);
		check(wall != null, "a wall with a way round it found" + (wall == null ? "" : " at " + wall[0][0] + "," + wall[0][1]));
		if (wall != null)
		{
			cutAtWall(wall);
		}
		final int[][] laneWall = laneByWall(minX, maxX, minY, maxY);
		check(laneWall != null, "a road point with a wall on one side found" + (laneWall == null ? "" : " at " + laneWall[1][0] + "," + laneWall[1][1]));
		if (laneWall != null)
		{
			laneAtWall(laneWall);
		}
		final int[] fanWall = fanByWall(minX, maxX, minY, maxY);
		check(fanWall != null, "a leader with his fan place 0 behind a wall found" + (fanWall == null ? "" : " at " + fanWall[0] + "," + fanWall[1]));
		if (fanWall != null)
		{
			fanAtWall(fanWall);
		}
		final int[] stepWall = stepByWall(minX, maxX, minY, maxY);
		check(stepWall != null, "a spot with a wall right behind found" + (stepWall == null ? "" : " at " + stepWall[0] + "," + stepWall[1]));
		if (stepWall != null)
		{
			stepAtWall(stepWall);
		}
		System.out.println(bad == 0 ? "WALK TEST ALL OK (" + ok + ")" : "WALK TEST FAILED (" + bad + " of " + (ok + bad) + ")");
		return bad == 0 ? 0 : 1;
	}

	// ---------------------------------------------------------------- numbers and pure geometry

	static void pureNumbers()
	{
		check((AiMove.CUT_LOOKAHEAD >= 1) && (AiMove.CUT_LOOKAHEAD <= 3), "corner cut looks 1-3 points ahead (" + AiMove.CUT_LOOKAHEAD + ")");
		check(AiMove.CUT_MAX_SKIPPED <= 1200, "a corner cut skips at most 1 200 (" + AiMove.CUT_MAX_SKIPPED + ")");
		check((AiMove.LANE_STEP >= 120) && (AiMove.LANE_STEP <= 150), "one lane slot 120-150 to the side (" + AiMove.LANE_STEP + ")");
		final boolean[] seen = new boolean[5];
		boolean inRange = true;
		for (int id = 268_400_000; id < 268_400_100; id++)
		{
			final int s = AiMove.laneSlot(id);
			inRange &= (s >= -2) && (s <= 2);
			if ((s >= -2) && (s <= 2))
			{
				seen[s + 2] = true;
			}
		}
		check(inRange, "lane slots of 100 object ids are all -2..+2");
		check(seen[0] && seen[1] && seen[2] && seen[3] && seen[4], "100 object ids use all five lane slots");
		check((AiMove.laneSlot(268_400_000) != AiMove.laneSlot(268_400_001)), "two neighbouring object ids - two lanes");

		// The fan: behind, apart, within the leash, the first two to the sides.
		final double course = 0; // The leader looks along +x: behind him is -x.
		int minApart = Integer.MAX_VALUE;
		int maxFar = 0;
		int minNear = Integer.MAX_VALUE;
		boolean behind = true;
		for (int i = 0; i < AiMove.FAN.length; i++)
		{
			final int[] a = AiMove.fanOffset(i, course);
			final int r = (int) Math.round(Math.hypot(a[0], a[1]));
			maxFar = Math.max(maxFar, r);
			minNear = Math.min(minNear, r);
			behind &= a[0] <= 1;
			for (int j = i + 1; j < AiMove.FAN.length; j++)
			{
				final int[] b = AiMove.fanOffset(j, course);
				minApart = Math.min(minApart, (int) Math.round(Math.hypot(a[0] - b[0], a[1] - b[1])));
			}
		}
		check(AiMove.FAN.length >= 8, "the fan has a place for each of 8 members of a full party (" + AiMove.FAN.length + ")");
		check(behind, "no fan place is ahead of the leader");
		check(minApart >= 200, "the fan places are 200+ apart (" + minApart + ")");
		check(minNear >= 200, "no fan place nearer than 200 to the leader (" + minNear + ")");
		check(maxFar <= 400, "no fan place farther than 400 from the leader (" + maxFar + ")");
		check((AiMove.FAN_KEEP + AiMove.FAN_ARRIVE) < 500, "a member at its spot stays within AiGoals' ASSIST leash 500 (" + (AiMove.FAN_KEEP + AiMove.FAN_ARRIVE) + ")");
		check(maxFar < AiMove.FAN_KEEP, "a fresh fan spot is never 'too far' at once (no repoint loop)");
		for (int i = 0; i < 2; i++)
		{
			final int[] a = AiMove.fanOffset(i, course);
			final int r = (int) Math.round(Math.hypot(a[0], a[1]));
			check((Math.abs(a[1]) >= 150) && (Math.abs(a[1]) <= 250) && (r >= 200) && (r <= 400), "fan place " + (i + 1) + ": " + Math.abs(a[1]) + " to the side, " + r + " from the leader");
		}
		check(Integer.signum(AiMove.fanOffset(0, course)[1]) == -Integer.signum(AiMove.fanOffset(1, course)[1]), "fan places 1 and 2 are on the two sides");
		final int[] north = AiMove.fanOffset(0, Math.PI / 2); // Looking along +y: behind is -y.
		check(north[1] < 0, "the fan turns with the leader (looking along +y, place 1 is at -y)");
		check(Math.abs(AiMove.fanCourse(16384, 0, 0) - (Math.PI / 2)) < 1e-9, "no move - the fan is laid along his heading (16 384 = +y)");
		check(Math.abs(AiMove.fanCourse(16384, 300, 0)) < 1e-9, "he walked 300 along +x - the fan is laid along his way, not his heading");
		check(Math.abs(AiMove.fanCourse(0, 0, 150) - 0) < 1e-9, "he moved 150 (< " + AiMove.FAN_REPOINT + ") - his heading still");

		// The hysteresis: no new order for a small drift.
		check(AiMove.fanRepoint(false, 0, 0), "no spot yet - a spot is taken");
		check(!AiMove.fanRepoint(true, 150, 300), "the leader moved 150 - the spot stays");
		check(AiMove.fanRepoint(true, 250, 300), "the leader moved 250 - a new spot");
		check(AiMove.fanRepoint(true, 50, 460), "the spot is 460 from the leader - a new spot");
		check(!AiMove.fanWalk(240, AiMove.FAN_ARRIVE, 300), "240 off the spot (arrive 50 + slack 200) - stands");
		check(AiMove.fanWalk(260, AiMove.FAN_ARRIVE, 300), "260 off the spot - walks");
		check(AiMove.fanWalk(100, AiMove.FAN_ARRIVE, 460), "460 from the leader - walks whatever the spot");
		check(!AiMove.fanWalk(400, AiMove.FAN_NEAR, 400), "near-him spot (arrive 250): 400 off - stands");

		// The step aside, no geodata needed for "nobody near".
		check(AiMove.sideStep(0, 0, 0, List.of(new int[] { 300, 0, 0 }), 7, 0) == null, "nobody within 80 - no step aside");
		check(AiMove.sideStep(0, 0, 0, List.of(), 7, 0) == null, "nobody at all - no step aside");
		check((AiMove.CROWD_RADIUS == 80) && (AiMove.CROWD_STEPS.length > 0), "crowd radius 80");
		boolean stepsOk = true;
		for (int len : AiMove.CROWD_STEPS)
		{
			stepsOk &= (len >= 100) && (len <= 200);
		}
		check(stepsOk, "the steps aside are 100-200 long");
		check(AiMove.CROWD_KEEP >= 200, "after a step aside the same goal counts as reached from 200+ (no walk back into the crowd)");
	}

	// ---------------------------------------------------------------- 11.12 review: the rules without a Player

	static void reviewRules()
	{
		// The step aside only at an inexact goal.
		check(AiMove.CROWD_EXACT_ARRIVE == 100, "an exact goal is one with arrive under 100 (" + AiMove.CROWD_EXACT_ARRIVE + ")");
		check(!AiMove.stepsAsideAt(0) && !AiMove.stepsAsideAt(50) && !AiMove.stepsAsideAt(99), "arrive 0 / 50 / 99 (an item, a siege post) - no step aside");
		check(!AiMove.stepsAsideAt(AiMove.FAN_ARRIVE), "a fan spot (arrive " + AiMove.FAN_ARRIVE + ") - no step aside");
		check(AiMove.stepsAsideAt(100) && AiMove.stepsAsideAt(150) && AiMove.stepsAsideAt(250), "arrive 100 / 150 / 250 - a step aside may come");
		// User quiz 25.12: up to an NPC to act on him (a teleport, an entrance, a buff) - straight into the crowd and gone, no step aside.
		check(AiMove.mayStepAside(false, false, 170), "a walk to a place, arrive 170 - a step aside may come");
		check(!AiMove.mayStepAside(false, true, 170), "a walk whose caller acts on the NPC there (goAct), arrive 170 - no step aside");
		check(!AiMove.mayStepAside(true, false, 170), "a walk to an NPC (goNpc) - no step aside");
		check(!AiMove.mayStepAside(false, false, AiMove.FAN_ARRIVE), "an exact goal - no step aside");
		// Owner 28.12 (screenshot: the bots stand one in another at the NPCs): a walk to an NPC ends on the bot's own place around it.
		final int npcPlaces = AiMove.ownPlaces(AiMove.NPC_SPOT_MIN, AiMove.NPC_SPOT_MAX);
		check(npcPlaces >= 12, "around an NPC there are " + npcPlaces + " own places");
		double nearest = Double.MAX_VALUE;
		boolean inRing = true;
		for (int i = 0; i < npcPlaces; i++)
		{
			final int[] a = AiMove.ownOffset(i, AiMove.NPC_SPOT_MIN, AiMove.NPC_SPOT_MAX);
			final double r = Math.hypot(a[0], a[1]);
			inRing &= (r >= (AiMove.NPC_SPOT_MIN - 1)) && (r <= (AiMove.NPC_SPOT_MAX + 1));
			for (int j = 0; j < i; j++)
			{
				final int[] b = AiMove.ownOffset(j, AiMove.NPC_SPOT_MIN, AiMove.NPC_SPOT_MAX);
				nearest = Math.min(nearest, Math.hypot(a[0] - b[0], a[1] - b[1]));
			}
		}
		check(inRing, "every own place lies between " + AiMove.NPC_SPOT_MIN + " and " + AiMove.NPC_SPOT_MAX + " from the NPC");
		check(nearest >= 20, "no two own places at an NPC are closer than 20 (the nearest two: " + Math.round(nearest) + ")");
		check((AiMove.NPC_SPOT_MAX + AiMove.OWN_ARRIVE) < 150, "a bot on its own place is within the talk distance of every caller (150)");
		check((AiMove.ownPlaces(AiMove.NPC_SPOT_MIN, AiMove.CROWD_EXACT_ARRIVE - AiMove.OWN_ARRIVE - 5) >= 6) && (Math.hypot(AiMove.ownOffset(5, AiMove.NPC_SPOT_MIN, 60)[0], AiMove.ownOffset(5, AiMove.NPC_SPOT_MIN, 60)[1]) <= 61), "the shortest walk that takes a place (arrive " + AiMove.CROWD_EXACT_ARRIVE + ") still has six places, all inside its arrive");
		check(java.util.Arrays.equals(AiMove.ownOffset(npcPlaces + 3, AiMove.NPC_SPOT_MIN, AiMove.NPC_SPOT_MAX), AiMove.ownOffset(3, AiMove.NPC_SPOT_MIN, AiMove.NPC_SPOT_MAX)), "more bots than places - again from the first");
		final int waitPlaces = AiMove.ownPlaces(AiSignsCrew.WAIT_SPOT_MIN, AiSignsCrew.GUIDE_NEAR - AiSignsCrew.WAIT_SPOT_MIN);
		double waitNearest = Double.MAX_VALUE;
		for (int i = 0; i < waitPlaces; i++)
		{
			final int[] a = AiMove.ownOffset(i, AiSignsCrew.WAIT_SPOT_MIN, AiSignsCrew.GUIDE_NEAR - AiSignsCrew.WAIT_SPOT_MIN);
			for (int j = 0; j < i; j++)
			{
				final int[] b = AiMove.ownOffset(j, AiSignsCrew.WAIT_SPOT_MIN, AiSignsCrew.GUIDE_NEAR - AiSignsCrew.WAIT_SPOT_MIN);
				waitNearest = Math.min(waitNearest, Math.hypot(a[0] - b[0], a[1] - b[1]));
			}
		}
		check((waitPlaces >= 100) && (waitNearest >= 20), "a crew waits at the guide on " + waitPlaces + " own places, the nearest two " + Math.round(waitNearest) + " apart");
		check((AiSignsCrew.WAIT_SPOT_NEAR > AiMove.OWN_ARRIVE) && ((AiSignsCrew.GUIDE_NEAR - AiSignsCrew.WAIT_SPOT_MIN) < AiSignsCrew.GUIDE_NEAR), "a waiting member arrives inside the range it is held in, within the guide's range");
		check(AiJourney.closer(AiMove.Result.ARRIVED, AiJourney.INTERACT + 1) && AiJourney.closer(AiMove.Result.ARRIVED, 420), "arrived, but farther than " + AiJourney.INTERACT + " from the teleporter - right up to him, not MOVING on the spot");
		check(!AiJourney.closer(AiMove.Result.ARRIVED, AiJourney.INTERACT) && !AiJourney.closer(AiMove.Result.MOVING, 420) && !AiJourney.closer(AiMove.Result.BLOCKED, 420), "near him, still walking or blocked - the walk's own answer");
		check((AiJourney.INTERACT_CLOSE + 50) < AiJourney.INTERACT, "the closer walk ends well within the talk distance (" + AiJourney.INTERACT_CLOSE + " < " + AiJourney.INTERACT + ")");
		// The step aside is MOVING until it ends.
		check(AiMove.crowdStepState(true, 120, 500) == AiMove.Result.MOVING, "the step goes on (moving, 0.5 s) - MOVING, not ARRIVED");
		check(AiMove.crowdStepState(true, 10, 500) == AiMove.Result.MOVING, "moving near the step's spot - still MOVING");
		check(AiMove.crowdStepState(false, 5, 1500) == AiMove.Result.ARRIVED, "the step ended at its spot - ARRIVED");
		check(AiMove.crowdStepState(false, AiMove.CROWD_KEEP, 1500) == AiMove.Result.ARRIVED, "stands " + AiMove.CROWD_KEEP + " from the step's spot - ARRIVED");
		check(AiMove.crowdStepState(false, AiMove.CROWD_KEEP + 1, 1500) == null, "stands " + (AiMove.CROWD_KEEP + 1) + " from the step's spot (pushed off) - the goal is walked to as usual");
		check(AiMove.crowdStepState(true, 100, AiMove.CROWD_STEP_MS) == AiMove.Result.ARRIVED, "still moving after " + AiMove.CROWD_STEP_MS + " ms near the spot - the step is over, ARRIVED");
		check(AiMove.crowdStepState(true, 600, AiMove.CROWD_STEP_MS + 1000) == null, "moving elsewhere after the step's time - not ARRIVED");
		check((AiMove.CROWD_STEP_MS >= 2000) && (AiMove.CROWD_STEP_MS <= 6000), "a step of 100-200 counts as going on 2-6 s (" + AiMove.CROWD_STEP_MS + " ms)");
		// The catch-up behind a far leader.
		check(AiHunt.CATCH_UP_ARRIVE < AiGroup.NEAR_LEADER, "the catch-up ends inside NEAR_LEADER (" + AiHunt.CATCH_UP_ARRIVE + " < " + AiGroup.NEAR_LEADER + ") - the fan takes over first");
		check(AiHunt.CATCH_UP_ARRIVE > AiMove.FAN_KEEP, "the catch-up does not walk into the fan's own range (" + AiHunt.CATCH_UP_ARRIVE + " > " + AiMove.FAN_KEEP + ")");
		// The assist range is the core's config, read every time.
		final int was = PlayerConfig.ALT_PARTY_RANGE;
		PlayerConfig.ALT_PARTY_RANGE = 1500;
		final int a1 = AiHunt.assistRange();
		PlayerConfig.ALT_PARTY_RANGE = 1000;
		final int a2 = AiHunt.assistRange();
		PlayerConfig.ALT_PARTY_RANGE = was;
		check((a1 == 3000) && (a2 == 2000), "the assist range is AltPartyRange x 2 of the core's config (1500 -> " + a1 + ", 1000 -> " + a2 + ")");
		check(a1 > AiGroup.NEAR_LEADER, "with the default AltPartyRange the assist reaches past NEAR_LEADER - the catch-up covers the gap");
	}

	// ---------------------------------------------------------------- 11.12 review: sentinels on the source text

	static String text(Path file)
	{
		try
		{
			return Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
		}
		catch (Exception e)
		{
			return null;
		}
	}

	/** The body of a method declared at one tab (its signature start .. the first "\n\t}\n" after it), {@code null} - no such method. */
	static String body(String src, String signature)
	{
		return block(src, signature, "\n\t}\n");
	}

	/** The text from {@code start} to the first {@code closer} after it, {@code null} - none. */
	static String block(String src, String start, String closer)
	{
		if (src == null)
		{
			return null;
		}
		final int at = src.indexOf(start);
		if (at < 0)
		{
			return null;
		}
		final int end = src.indexOf(closer, at);
		return end < 0 ? null : src.substring(at, end);
	}

	static boolean has(String s, String what)
	{
		return (s != null) && s.contains(what);
	}

	static String squeeze(String s)
	{
		return s == null ? null : s.replaceAll("\\s+", " ");
	}

	static void spoiled(String what, List<String> broken)
	{
		check(!broken.isEmpty(), "spoiled (" + what + ") - caught: " + broken);
	}

	/** User quiz 25.12: what is broken in the walk up to a teleporter / an entrance guide (empty - nothing). */
	static List<String> actWalks(String moveSrc, String journeySrc)
	{
		final List<String> out = new ArrayList<>();
		if (!has(body(moveSrc, "synchronized Result goAct("), "return walk(x, y, z, arrive, why, true);") || !has(body(moveSrc, "private Result walk("), "_acts = acts;"))
		{
			out.add("AiMove.goAct");
		}
		final String reset = body(moveSrc, "synchronized void reset()");
		if (!has(reset, "_crowdGoal = null;") || !has(reset, "_crowdTo = null;") || !has(reset, "_acts = false;"))
		{
			out.add("AiMove.reset forgets the step aside");
		}
		final String up = body(journeySrc, "private static AiMove.Result walkUp(");
		if (!has(up, ".goAct(x, y, z, INTERACT - 30, why)") || !has(up, ".goAct(x, y, z, INTERACT_CLOSE, why)") || !has(up, "return closer(r, ") || has(up, ".go("))
		{
			out.add("AiJourney.walkUp");
		}
		final int legs = journeySrc == null ? 0 : journeySrc.split("walkUp\\(bot, me, gx, gy, gz, ", -1).length - 1;
		if (legs != 2)
		{
			out.add("AiJourney: the teleport and the entrance legs walk by walkUp (" + legs + " of 2)");
		}
		return out;
	}

	static void sourceSentinels(Path root)
	{
		final Path move = root.resolve("src").resolve("aibots").resolve("AiMove.java");
		final Path hunt = root.resolve("src").resolve("aibots").resolve("AiHunt.java");
		final Path core = root.resolve(Path.of("L2J_Mobius", "L2J_Mobius_CT_0_Interlude", "java", "org", "l2jmobius", "gameserver", "taskmanagers", "AutoPlayTaskManager.java"));
		final String moveSrc = text(move);
		final String huntSrc = text(hunt);
		final String coreSrc = squeeze(text(core));
		check(moveSrc != null, "source read: " + move);
		check(huntSrc != null, "source read: " + hunt);
		check(coreSrc != null, "source read: " + core);

		// AiMove: the learned route that did not lead blocks AiPath no more.
		final String newGoal = block(moveSrc, "if (!_hasGoal || (Math.hypot(x - _gx, y - _gy) > SAME_GOAL))\n\t\t{", "\n\t\t}\n"); // The new-goal block of go().
		check(has(newGoal, "_learnedFailed = false;"), "AiMove.go: a new goal forgets the failed learned route (_learnedFailed = false)");
		check(has(body(moveSrc, "synchronized void reset()"), "_learnedFailed = false;"), "AiMove.reset: forgets the failed learned route");
		final String drop = body(moveSrc, "private void dropLearned(Player player, String why)");
		check(has(drop, "_learnedFailed = true;"), "AiMove.dropLearned: the learned route is not taken again for this goal");
		check(has(drop, "_routeTried = false;"), "AiMove.dropLearned: _routeTried = false - AiPath / the road graph next (not stuck on the learned line)");
		check(has(moveSrc, "if (!_routeTried && !_learnedFailed && (dist > 600) && !AiGoalRoads.has(x, y, z))"), "AiMove.go: the learned route is looked up only while it has not failed for this goal (E10, ADR-0062: and never for a goal with a verified road)");
		// AiMove: the step aside.
		final String goNpcSrc = body(moveSrc, "Result goNpc(Npc npc, int arrive, String why)");
		check(has(goNpcSrc, "ownSpot(npc.getX(), npc.getY(), npc.getZ(), npcPlace(npc), NPC_SPOT_MIN, Math.min(NPC_SPOT_MAX, arrive - OWN_ARRIVE - 5), walker.getInstanceId())") && has(goNpcSrc, "stepsAsideAt(arrive)"), "AiMove.goNpc: the bot's own place around the NPC, not at an exact walk (owner 28.12)");
		final String crowd = body(moveSrc, "private boolean crowdStep(Player player, int x, int y, int arrive)");
		check(has(crowd, "if (!mayStepAside(_npc != null, _acts, arrive) ||"), "AiMove.crowdStep: no step aside at an exact goal, at an NPC, on a walk to act on one (user quiz 25.12)");
		final Path journey = root.resolve("src").resolve("aibots").resolve("AiJourney.java");
		final String journeySrc = text(journey);
		check(journeySrc != null, "source read: " + journey);
		final List<String> broken = actWalks(moveSrc, journeySrc);
		check(broken.isEmpty(), "a walk to an NPC to act on him makes no step aside" + (broken.isEmpty() ? "" : " - BROKEN: " + broken));
		if ((moveSrc != null) && (journeySrc != null))
		{
			spoiled("the walk to a teleporter is an ordinary one again", actWalks(moveSrc, journeySrc.replace(".goAct(x, y, z, INTERACT - 30, why)", ".go(x, y, z, INTERACT - 30, why)")));
			spoiled("the teleport leg walks past walkUp", actWalks(moveSrc, journeySrc.replaceFirst("walkUp\\(bot, me, gx", "bot.getMove().go(bot, me, gx")));
			spoiled("no closer walk after ARRIVED out of reach", actWalks(moveSrc, journeySrc.replace("return closer(r, ", "return false && closer(r, ")));
			spoiled("goAct is go", actWalks(moveSrc.replace("return walk(x, y, z, arrive, why, true);", "return walk(x, y, z, arrive, why, false);"), journeySrc));
			spoiled("reset keeps the step aside", actWalks(moveSrc.replace("\t\t_crowdGoal = null; // User quiz 25.12", "\t\t// User quiz 25.12"), journeySrc));
		}
		check(has(moveSrc, "if (crowdStep(player, x, y, arrive))\n\t\t\t{\n\t\t\t\treturn Result.MOVING;"), "AiMove.go: a step ordered - MOVING, not ARRIVED");
		// Owner 28.12: an arrived walk stops where it arrived - the order given before led every bot on to the goal's very point.
		check(AiMove.stopsAtArrival(false, 90) && AiMove.stopsAtArrival(false, 300) && AiMove.stopsAtArrival(false, AiMove.STOP_ARRIVE), "an arrived walk stops on the spot: to a seller (90), to a rally (300)");
		check(!AiMove.stopsAtArrival(false, AiMove.OWN_ARRIVE) && !AiMove.stopsAtArrival(false, 40) && !AiMove.stopsAtArrival(true, 300), "an exact goal (an own place, an item) is walked to its end; a walk to act on an NPC too");
		check(has(moveSrc, "arrived(player, effort, now);\n\t\t\t_status = \"\";\n\t\t\tsettle(player, arrive);\n\t\t\tif (crowdStep(player, x, y, arrive))"), "AiMove.go: at the arrival the bot stops first, then looks whether to step aside");
		check(has(moveSrc, "if (stopsAtArrival(_acts, arrive) && (player != null) && player.isMoving() && !player.isInCombat() && !player.isMovementDisabled())\n\t\t{\n\t\t\tplayer.stopMove(null);"), "AiMove.settle: only a moving bot out of a fight is stopped");
		check(has(moveSrc, "ownSpot(target.getX(), target.getY(), target.getZ(), Math.floorMod(me.getObjectId(), ownPlaces(NPC_SPOT_MIN, max)), NPC_SPOT_MIN, max, me.getInstanceId())"), "AiMove.goBeside: the bot's own place beside the player it deals with");
		final int dealMax = AiBuffs.TRADE_DISTANCE - 10 - AiMove.OWN_ARRIVE - 5;
		check((dealMax > AiMove.NPC_SPOT_MIN) && ((dealMax + AiMove.OWN_ARRIVE) <= AiBuffs.TRADE_DISTANCE) && (AiMove.ownPlaces(AiMove.NPC_SPOT_MIN, dealMax) >= 6), "a customer on its own place is within the trade distance of the seller (" + AiMove.ownPlaces(AiMove.NPC_SPOT_MIN, dealMax) + " places)");
		final String buffsSrc = text(root.resolve("src").resolve("aibots").resolve("AiBuffs.java"));
		check(!has(buffsSrc, "_bot.go(p.getX(), p.getY(), p.getZ(), TRADE_DISTANCE - 30") && (buffsSrc.split("goBeside\\(p, TRADE_DISTANCE - 10, ", -1).length == 4), "AiBuffs: the three walks to a deal go beside the other one, not into him");
		final String dutySrc = text(root.resolve("src").resolve("aibots").resolve("AiClanDuty.java"));
		check(has(dutySrc, "WALKS.remove(k);\n\t\t\tbot.getMove().settle(me, arrive);"), "AiClanDuty.travel: arrived - the bot stops (it called no walk any more and ran on to the point)");
		// The rally of a raid: a place of its own for every member.
		final java.util.List<String> raidNames = java.util.List.of("Yazzar", "Rylzha", "Bora", "Kelvin", "Ilaith", "Shyzha", "Steihild");
		final java.util.Set<String> raidSpots = new java.util.HashSet<>();
		double raidNearest = Double.MAX_VALUE;
		final java.util.List<int[]> raidPts = new java.util.ArrayList<>();
		for (String n : raidNames)
		{
			final int[] o = AiMove.ownOffset(AiRaidGather.placeOf(raidNames, n), AiRaidGather.SPOT_MIN, AiRaidGather.SPOT_MAX);
			raidSpots.add(o[0] + "," + o[1]);
			for (int[] q : raidPts)
			{
				raidNearest = Math.min(raidNearest, Math.hypot(o[0] - q[0], o[1] - q[1]));
			}
			raidPts.add(o);
			check((Math.hypot(o[0], o[1]) >= (AiRaidGather.SPOT_MIN - 1)) && (Math.hypot(o[0], o[1]) <= (AiRaidGather.SPOT_MAX + 1)), "rally: the place of " + n + " is in the ring");
		}
		check((raidSpots.size() == raidNames.size()) && (raidNearest >= 20), "rally: seven members - seven places, the nearest two " + Math.round(raidNearest) + " apart");
		check((AiRaidGather.placeOf(raidNames, "bora") == 2) && (AiRaidGather.placeOf(raidNames, "Stranger") >= raidNames.size()), "rally: the place by the turn in the raid's list; a stranger - past the list");
		check(((AiRaidGather.SPOT_MAX + AiMove.OWN_ARRIVE) < AiRaidGather.AT_RALLY) && (AiMove.ownPlaces(AiRaidGather.SPOT_MIN, AiRaidGather.SPOT_MAX) >= 60), "rally: a member on its place counts as come to the rally; places for a full raid (" + AiMove.ownPlaces(AiRaidGather.SPOT_MIN, AiRaidGather.SPOT_MAX) + ")");
		final String raidSrc = text(root.resolve("src").resolve("aibots").resolve("AiRaid.java"));
		check(has(raidSrc, "AiMove.ownSpot(r.x, r.y, r.z, AiRaidGather.placeOf(r.roles.keySet(), bot.getName()), AiRaidGather.SPOT_MIN, AiRaidGather.SPOT_MAX, me.getInstanceId())") && has(raidSrc, "t = AiClanDuty.travel(bot, me, r.x, r.y, r.z, 300, "), "AiRaid: the gathering walks to the own place, to the point itself when there is none");
		check(has(moveSrc, "crowdStepState(player.isMoving()"), "AiMove.go: the step aside is judged next tick (crowdStepState)");

		// AiHunt: the assist as the core's, the core's config, the catch-up, the party read once.
		final String range = body(huntSrc, "static int assistRange()");
		check(has(range, "PlayerConfig.ALT_PARTY_RANGE * 2"), "AiHunt.assistRange: PlayerConfig.ALT_PARTY_RANGE * 2 (the core's config, not a copy)");
		final String pick = body(huntSrc, "static Creature assistPick(Player me, Creature core)");
		check(pick != null, "AiHunt.assistPick exists");
		check(has(pick, "assistRange()") && !has(pick, "3000"), "AiHunt.assistPick: the range from assistRange(), no bare 3000");
		// ADR-0089 (owner report and quiz 20.12: a bot struck whoever the live leader merely selected): the core's own rule below is no
		// longer repeated - a monster of a live leader only with the assist mode on, a player never by the autoplay (AiAssist.strike decides).
		check(has(pick, "final Creature led = AiAssist.monster(me, leader);") && has(pick, "return tooStrong(me, led) ? null : led;") && !has(pick, "isPlayable()"), "AiHunt.assistPick: the leader's target only through AiAssist.monster (no playable handed to the autoplay)");
		check(has(pick, "(leader == null) || (leader == me) || leader.isDead()"), "AiHunt.assistPick: no leader / itself / a dead leader - the core's choice");
		final String follow = body(huntSrc, "boolean followLeader(Player me, Player leader)");
		check(has(follow, "> AiGroup.NEAR_LEADER") && has(follow, "return catchUp(leader);"), "AiHunt.followLeader: farther than NEAR_LEADER - catches up (no dead zone up to the assist range)");
		final String catchUp = body(huntSrc, "private boolean catchUp(Player leader)");
		check(has(catchUp, "_bot.go(") && has(catchUp, "\"идёт за игроком \" + leader.getName()"), "AiHunt.catchUp: AiMove's walk with the fan's words (one owner for AiIntent)");
		boolean once = true;
		for (String b : new String[] { pick, follow, body(huntSrc, "private static int fanSlot(") })
		{
			once &= (b != null) && !b.contains(".getParty().") && !b.contains("isInParty()");
		}
		check(once, "AiHunt.assistPick / followLeader / fanSlot: the party read once into a local (no getParty() chain, no isInParty() check)");
		check(!has(huntSrc, "followLeader(player, player.getParty().getLeader())"), "AiHunt hunt tick: the leader from the party read once");

		// The core's assist that assistPick repeats (AutoPlayTaskManager) - a new core with other lines lights this up.
		check(has(coreSrc, "final Player leader = party == null ? null : party.getLeader();"), "core AutoPlayTaskManager: the leader from the party");
		check(has(coreSrc, "(party != null) && (leader != null) && (leader != player) && !leader.isDead()"), "core AutoPlayTaskManager: assist only with a live leader other than itself");
		check(has(coreSrc, "if (leader.calculateDistance3D(player) < (PlayerConfig.ALT_PARTY_RANGE * 2"), "core AutoPlayTaskManager: the assist range AltPartyRange x 2 (AiHunt.assistRange)");
		check(has(coreSrc, "(leaderTarget != null) && (leaderTarget.isAttackable() || (leaderTarget.isPlayable() && !party.containsPlayer(leaderTarget.asPlayer())))"), "core AutoPlayTaskManager: the leader's target - attackable, or a playable not of the party (AiHunt.assistPick)");
	}

	// ---------------------------------------------------------------- open ground

	static int[] pt(int x, int y, int zNear)
	{
		return new int[]
		{
			x,
			y,
			geo.getHeight(x, y, zNear)
		};
	}

	static boolean walk(int[] a, int[] b)
	{
		return geo.hasGeo(a[0], a[1]) && geo.hasGeo(b[0], b[1]) && geo.canMoveToTarget(a[0], a[1], a[2], b[0], b[1], b[2], 0);
	}

	/** Open ground (heights within 80) with straight walks from the centre to every point of a 1 800 x 1 800 grid (step 150) and between its neighbours. */
	static int[] openField(int minX, int maxX, int minY, int maxY)
	{
		for (int cx = minX + 3000; cx < (maxX - 3000); cx += 500)
		{
			for (int cy = minY + 3000; cy < (maxY - 3000); cy += 500)
			{
				if (!geo.hasGeo(cx, cy))
				{
					continue;
				}
				final int[] c = pt(cx, cy, geo.getHeight(cx, cy, 0));
				final int n = 13;
				final int[][][] grid = new int[n][n][];
				boolean good = true;
				for (int i = 0; good && (i < n); i++)
				{
					for (int j = 0; good && (j < n); j++)
					{
						final int[] q = pt(cx - 900 + (150 * i), cy - 900 + (150 * j), c[2]);
						grid[i][j] = q;
						good = (Math.abs(q[2] - c[2]) <= 80) && walk(c, q) && walk(q, c) && ((i == 0) || (walk(grid[i - 1][j], q) && walk(q, grid[i - 1][j]))) && ((j == 0) || (walk(grid[i][j - 1], q) && walk(q, grid[i][j - 1])));
					}
				}
				if (good)
				{
					return c;
				}
			}
		}
		return null;
	}

	static void openGround(int[] c)
	{
		final int cx = c[0];
		final int cy = c[1];
		final int z = c[2];
		// A zigzag: the bot at -600, the points 100 off the line every 200 - all skipped to the farthest one (skipped ~1 070).
		final int[] bot = pt(cx - 600, cy, z);
		final List<int[]> zig = List.of(pt(cx - 400, cy + 100, z), pt(cx - 200, cy - 100, z), pt(cx, cy + 100, z), pt(cx + 200, cy - 100, z));
		check(AiMove.cutAhead(bot[0], bot[1], bot[2], zig, 0) == 3, "open ground, a zigzag of 4 points - straight to the 4th (3 skipped)");
		// Long legs: 500 apart - only one skipped (the second would make the skipped part 1 500).
		final List<int[]> longLegs = List.of(pt(cx - 100, cy + 100, z), pt(cx + 400, cy - 100, z), pt(cx + 900, cy + 100, z));
		check(AiMove.cutAhead(bot[0], bot[1], bot[2], longLegs, 0) == 1, "open ground, legs of 500 - one point skipped, not a big arc");
		check(AiMove.cutAhead(bot[0], bot[1], bot[2], List.of(pt(cx - 400, cy, z)), 0) == 0, "one point ahead - nothing to skip");
		final List<int[]> far = List.of(pt(cx + 700, cy, z), pt(cx + 900, cy + 100, z));
		check(AiMove.cutAhead(bot[0], bot[1], bot[2], far, 0) == 0, "the next point 1 300 away - the cut would skip 1 520: none");

		// Lanes: a straight road along +x of 5 points, 300 apart.
		final List<int[]> road = new ArrayList<>();
		for (int i = 0; i < 5; i++)
		{
			road.add(pt(cx - 600 + (300 * i), cy, z));
		}
		final int[] start = pt(cx - 900, cy, z);
		final List<List<int[]>> lines = new ArrayList<>();
		for (int slot = -2; slot <= 2; slot++)
		{
			final List<int[]> lane = AiMove.lanes(road, start, slot, 0);
			lines.add(lane);
			boolean offsets = true;
			for (int i = 0; i < 4; i++)
			{
				final int[] q = lane.get(i);
				offsets &= (q[0] == road.get(i)[0]) && (q[1] == (road.get(i)[1] + (slot * AiMove.LANE_STEP)));
			}
			check(offsets, "lane " + slot + ": every inner point " + (slot * AiMove.LANE_STEP) + " across the way (left of +x = +y)");
			check(lane.get(4) == road.get(4), "lane " + slot + ": the end of the road is not moved");
		}
		boolean apart = true;
		for (int a = 0; a < lines.size(); a++)
		{
			for (int b = a + 1; b < lines.size(); b++)
			{
				apart &= Math.abs(lines.get(a).get(2)[1] - lines.get(b).get(2)[1]) >= AiMove.LANE_STEP;
			}
		}
		check(apart, "five lane slots - five lines " + AiMove.LANE_STEP + "+ apart on one road");
		check(AiMove.laneShift(road.get(0), road.get(0), road.get(1), road.get(2), 0, 0) == road.get(1), "lane slot 0 - the road line itself");
		check(AiMove.laneShift(road.get(0), road.get(0), road.get(1), null, 2, 0) == road.get(1), "no next point (the end) - never moved");

		// ADR-0108 (owner quiz 24.12): the own line - any shift across and along, both sides, by the same geodata rule.
		for (int[] s : new int[][] { { 320, 0 }, { -320, 0 }, { 210, 70 }, { -145, -60 } })
		{
			ownShift(road.get(1), road.get(1), road.get(2), road.get(3), s[0], s[1], "open ground");
		}
		check(AiMove.styleShift(road.get(1), road.get(1), road.get(2), null, 300, 0, 0) == road.get(2), "own line: no next point (the end) - never moved");
		check(AiMove.styleShift(road.get(1), road.get(1), road.get(2), road.get(3), 0, 0, 0) == road.get(2), "own line: no shift - the road point itself");
		// ADR-0108: the habit of the corner cut.
		check(AiMove.cutAhead(bot[0], bot[1], bot[2], zig, AiMove.CUT_LOOKAHEAD, AiMove.CUT_MAX_SKIPPED, 0) == AiMove.cutAhead(bot[0], bot[1], bot[2], zig, 0), "a corner cut with the fixed numbers is the old one");
		check(AiMove.cutAhead(bot[0], bot[1], bot[2], zig, 2, 1200, 0) == (walk(bot, zig.get(2)) ? 2 : walk(bot, zig.get(1)) ? 1 : 0), "a timid bot looks two points ahead - skips at most two");
		check(AiMove.cutAhead(bot[0], bot[1], bot[2], zig, 3, 500, 0) == 0, "the skipped part would be 506 of 500 allowed - no cut");

		// The fan on open ground: exactly the places, arrive 50.
		boolean exact = true;
		for (int s = 0; s < AiMove.FAN.length; s++)
		{
			final int[] f = AiMove.fanPoint(cx, cy, z, 0.7, s, 0);
			final int[] d = AiMove.fanOffset(s, 0.7);
			exact &= (f[0] == (cx + d[0])) && (f[1] == (cy + d[1])) && (f[3] == AiMove.FAN_ARRIVE);
		}
		check(exact, "open ground - every member gets its own fan place (arrive " + AiMove.FAN_ARRIVE + ")");

		// The step aside: another on the very spot, another 40 east.
		final int[] me = c;
		final int[] same = AiMove.sideStep(me[0], me[1], me[2], List.of(new int[] { me[0], me[1], me[2] }), 268_400_003, 0);
		check((same != null) && (Math.hypot(same[0] - me[0], same[1] - me[1]) >= 80) && walk(me, same), "another on the very spot - a step to a spot 80+ away, walked to straight");
		final double len = same == null ? 0 : Math.hypot(same[0] - me[0], same[1] - me[1]);
		check((len >= 99) && (len <= 201), "the step is 100-200 long (" + (int) len + ")");
		final int[] other = AiMove.sideStep(me[0], me[1], me[2], List.of(new int[] { me[0], me[1], me[2] }), 268_400_004, 0);
		check((same != null) && (other != null) && ((same[0] != other[0]) || (same[1] != other[1])), "two bots on one spot step different ways (by the object id)");
		final int[] east = AiMove.sideStep(me[0], me[1], me[2], List.of(new int[] { me[0] + 40, me[1], me[2] }), 1, 0);
		check((east != null) && (east[0] < me[0]) && (Math.hypot(east[0] - (me[0] + 40), east[1] - me[1]) >= 80), "another 40 east - the step goes west, 80+ from him");
		final List<int[]> ring = List.of(new int[] { me[0] + 50, me[1], me[2] }, new int[] { me[0] - 150, me[1], me[2] });
		final int[] two = AiMove.sideStep(me[0], me[1], me[2], ring, 1, 0);
		boolean clear = two != null;
		for (int[] o : ring)
		{
			clear &= (two != null) && (Math.hypot(two[0] - o[0], two[1] - o[1]) >= 80);
		}
		check(clear, "one 50 east, one 150 west - the spot is 80+ from both");
	}

	// ---------------------------------------------------------------- a wall with a way round it: the corner is not cut

	static final int[][] DIRS =
	{
		{
			1,
			0
		},
		{
			0,
			1
		},
		{
			-1,
			0
		},
		{
			0,
			-1
		}
	};

	/** {A, C, B}: A and B 400 apart on one height, no straight walk A -> B, straight A -> C -> B round it (C 500 to the side). */
	static int[][] wallWithWayRound(int minX, int maxX, int minY, int maxY)
	{
		for (int x = minX + 2000; x < (maxX - 2000); x += 96)
		{
			for (int y = minY + 2000; y < (maxY - 2000); y += 96)
			{
				if (!geo.hasGeo(x, y))
				{
					continue;
				}
				final int[] a = pt(x, y, geo.getHeight(x, y, 0));
				for (int[] d : DIRS)
				{
					final int[] b = pt(x + (d[0] * 400), y + (d[1] * 400), a[2]);
					if ((Math.abs(b[2] - a[2]) > 30) || walk(a, b))
					{
						continue;
					}
					for (int side : new int[] { 1, -1 })
					{
						final int[] c = pt(x + (d[0] * 200) - (d[1] * 500 * side), y + (d[1] * 200) + (d[0] * 500 * side), a[2]);
						if ((Math.abs(c[2] - a[2]) <= 30) && walk(a, c) && walk(c, b))
						{
							return new int[][]
							{
								a,
								c,
								b
							};
						}
					}
				}
			}
		}
		return null;
	}

	static void cutAtWall(int[][] w)
	{
		final int[] a = w[0];
		final int[] c = w[1];
		final int[] b = w[2];
		final double skipped = Math.hypot(c[0] - a[0], c[1] - a[1]) + Math.hypot(b[0] - c[0], b[1] - c[1]);
		check(skipped <= AiMove.CUT_MAX_SKIPPED, "the way round the wall is short enough to be cut (" + (int) skipped + ") - only the geodata decides");
		check(AiMove.cutAhead(a[0], a[1], a[2], List.of(c, b), 0) == 0, "a wall between the bot and the point after next - the corner point is not skipped");
	}

	// ---------------------------------------------------------------- a road point by a wall: the lane is dropped on the wall side

	/** {prev, p, next, wall side sign}: a straight road prev -> p -> next (400 legs); slot +2 across it blocked, slot -2 open. */
	static int[][] laneByWall(int minX, int maxX, int minY, int maxY)
	{
		final int off = 2 * AiMove.LANE_STEP;
		for (int x = minX + 2000; x < (maxX - 2000); x += 64)
		{
			for (int y = minY + 2000; y < (maxY - 2000); y += 64)
			{
				if (!geo.hasGeo(x, y))
				{
					continue;
				}
				final int[] p = pt(x, y, geo.getHeight(x, y, 0));
				for (int[] d : DIRS)
				{
					final int[] prev = pt(x - (d[0] * 400), y - (d[1] * 400), p[2]);
					final int[] next = pt(x + (d[0] * 400), y + (d[1] * 400), p[2]);
					if ((Math.abs(prev[2] - p[2]) > 30) || (Math.abs(next[2] - p[2]) > 30) || !walk(prev, p) || !walk(p, next))
					{
						continue;
					}
					// Left of the way prev -> next is (-dy, dx): slot +2 goes there.
					final int[] left = pt(x - (d[1] * off), y + (d[0] * off), p[2]);
					final int[] right = pt(x + (d[1] * off), y - (d[0] * off), p[2]);
					final boolean leftOpen = (Math.abs(left[2] - p[2]) <= AiMove.LANE_DZ) && walk(prev, left) && walk(left, next);
					final boolean rightOpen = (Math.abs(right[2] - p[2]) <= AiMove.LANE_DZ) && walk(prev, right) && walk(right, next);
					if (!leftOpen && rightOpen && geo.hasGeo(left[0], left[1]) && (Math.abs(left[2] - p[2]) <= 30))
					{
						return new int[][]
						{
							prev,
							p,
							next
						};
					}
				}
			}
		}
		return null;
	}

	/**
	 * ADR-0108: {@code AiMove.styleShift} against the rule told again here: the full shift walked to and from straight; the way to it closed
	 * (or a ledge) - half of it by the same rule; the way on from it closed - the road point itself.
	 */
	static int[] ownShift(int[] prev, int[] roadPrev, int[] p, int[] next, int across, int along, String where)
	{
		final double dx = next[0] - roadPrev[0];
		final double dy = next[1] - roadPrev[1];
		final double len = Math.hypot(dx, dy);
		int[] want = p;
		String part = "the road point itself";
		for (int half = 1; half <= 2; half++)
		{
			final int[] q = pt(p[0] + (int) Math.round(((-dy * across) + (dx * along)) / len / half), p[1] + (int) Math.round(((dx * across) + (dy * along)) / len / half), p[2]);
			if ((Math.abs(q[2] - p[2]) <= AiMove.LANE_DZ) && walk(prev, q))
			{
				if (walk(q, next))
				{
					want = q;
					part = half == 1 ? "the full shift" : "half of the shift";
				}
				break;
			}
		}
		final int[] got = AiMove.styleShift(prev, roadPrev, p, next, across, along, 0);
		check((got[0] == want[0]) && (got[1] == want[1]) && (got[2] == want[2]) && ((want != p) || (got == p)), "own line, " + where + ", " + across + " across " + along + " along: " + part);
		return got;
	}

	static void laneAtWall(int[][] w)
	{
		// ADR-0108: the own line at the same wall - never behind it, walked to and from straight.
		final int[] own = ownShift(w[0], w[0], w[1], w[2], 2 * AiMove.LANE_STEP, 0, "the wall side");
		check((own == w[1]) || (walk(w[0], own) && walk(own, w[2]) && (Math.hypot(own[0] - w[1][0], own[1] - w[1][1]) < (2 * AiMove.LANE_STEP))), "own line at a wall - nearer to the road or on it, walked straight");
		ownShift(w[0], w[0], w[1], w[2], -2 * AiMove.LANE_STEP, 0, "the open side");
		final int[] prev = w[0];
		final int[] p = w[1];
		final int[] next = w[2];
		final int[] wallSide = AiMove.laneShift(prev, prev, p, next, 2, 0);
		check(wallSide == p, "lane +2 would go behind the wall - the road point itself is kept");
		final int[] openSide = AiMove.laneShift(prev, prev, p, next, -2, 0);
		check((openSide != p) && (Math.round(Math.hypot(openSide[0] - p[0], openSide[1] - p[1])) == (2 * AiMove.LANE_STEP)) && walk(prev, openSide) && walk(openSide, next), "lane -2 on the open side - moved " + (2 * AiMove.LANE_STEP) + ", walked to and from straight");
	}

	// ---------------------------------------------------------------- the fan by a wall

	/** {x, y, z, course x 1000}: a leader whose fan place 0 cannot be walked to straight from him. */
	static int[] fanByWall(int minX, int maxX, int minY, int maxY)
	{
		for (int x = minX + 2000; x < (maxX - 2000); x += 128)
		{
			for (int y = minY + 2000; y < (maxY - 2000); y += 128)
			{
				if (!geo.hasGeo(x, y))
				{
					continue;
				}
				final int z = geo.getHeight(x, y, 0);
				for (int k = 0; k < 8; k++)
				{
					final double course = (k * Math.PI) / 4;
					final int[] d = AiMove.fanOffset(0, course);
					final int[] s = pt(x + d[0], y + d[1], z);
					if (geo.hasGeo(s[0], s[1]) && (Math.abs(s[2] - z) <= 30) && !walk(new int[] { x, y, z }, s))
					{
						return new int[]
						{
							x,
							y,
							z,
							(int) Math.round(course * 1000)
						};
					}
				}
			}
		}
		return null;
	}

	static void fanAtWall(int[] l)
	{
		final double course = l[3] / 1000.0;
		final int[] leader = { l[0], l[1], l[2] };
		final int[] f = AiMove.fanPoint(l[0], l[1], l[2], course, 0, 0);
		final int[] d = AiMove.fanOffset(0, course);
		check((f[0] != (l[0] + d[0])) || (f[1] != (l[1] + d[1])), "fan place 1 behind a wall - not taken");
		check((f[3] == AiMove.FAN_NEAR) ? ((f[0] == l[0]) && (f[1] == l[1])) : walk(leader, f), "the spot taken instead is walked to straight from the leader (or his own spot, arrive " + AiMove.FAN_NEAR + ")");
	}

	// ---------------------------------------------------------------- the step aside by a wall

	/** {x, y, z, away dx, away dy}: a spot with a wall 150 along "away" (no straight walk there), open the other way. */
	static int[] stepByWall(int minX, int maxX, int minY, int maxY)
	{
		for (int x = minX + 2000; x < (maxX - 2000); x += 64)
		{
			for (int y = minY + 2000; y < (maxY - 2000); y += 64)
			{
				if (!geo.hasGeo(x, y))
				{
					continue;
				}
				final int[] p = pt(x, y, geo.getHeight(x, y, 0));
				for (int[] d : DIRS)
				{
					final int[] block = pt(x + (d[0] * 100), y + (d[1] * 100), p[2]);
					final int[] back = pt(x - (d[0] * 150), y - (d[1] * 150), p[2]);
					if ((Math.abs(block[2] - p[2]) <= 30) && !walk(p, block) && (Math.abs(back[2] - p[2]) <= 30) && walk(p, back))
					{
						return new int[]
						{
							x,
							y,
							p[2],
							d[0],
							d[1]
						};
					}
				}
			}
		}
		return null;
	}

	static void stepAtWall(int[] s)
	{
		final int[] me = { s[0], s[1], s[2] };
		// The other one stands 40 on the open side: "away" from him points into the wall.
		final int[] other = { s[0] - (s[3] * 40), s[1] - (s[4] * 40), s[2] };
		final int[] to = AiMove.sideStep(me[0], me[1], me[2], List.of(other), 1, 0);
		check(to != null, "a wall on the way out - a step aside still found");
		if (to != null)
		{
			check(walk(me, to), "the step aside by the wall is walked to straight");
			check(Math.hypot(to[0] - other[0], to[1] - other[1]) >= 80, "the step aside by the wall ends 80+ from the other one");
			final double dot = ((to[0] - me[0]) * s[3]) + ((to[1] - me[1]) * s[4]);
			final double len = Math.hypot(to[0] - me[0], to[1] - me[1]);
			check((dot / len) < 0.99, "the step does not go straight away from the other one - into the wall");
		}
	}
}
