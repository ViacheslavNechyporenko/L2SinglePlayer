/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * E10, step 2, part 2 and step 4: how the bots use a goal road, checked without the game on a synthetic road graph - the cost through
 * the anchor is the cost to the node plus the road's length (no OFFROAD), the blind exit is not taken while the goal has a road, the
 * cost and the plan without a road / with life.ini GoalRoads = false are the ones of the code before; the plan ends with the road's
 * points at the goal; the journey exits; the gathering point of a raid is one point; the walking costs kept by AiRoutes are dropped when
 * the roads change; the wiring of AiRoutes / AiJourney / AiQuest / AiHunt / AiRaid by the text of src\aibots, with corruptions of
 * copies that the checks must catch. Run from an empty folder (writes data\aibots\life.ini and the test files there); the project root
 * is the only argument.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

public final class GoalRoadsPlanTest
{
	private static int _checks;
	private static final List<String> FAILED = new ArrayList<>();

	/** The start of the bot: next to TownA. */
	static final int[] S = { -100, 0, 0 };
	/** The goal with a goal road: 3000 from ArrA (the blind exit), its road from Far (20000, 0, 0) is a detour of 9000. */
	static final int[] G = { 13000, 0, 0 };
	/** A goal without a road, 2000 beside G. */
	static final int[] G3 = { 13000, -2000, 0 };
	static final int[][] ROAD = { { 20000, 0, 0 }, { 20000, 3000, 0 }, { 16000, 3000, 0 }, { 13100, 300, 0 } };
	static final int ROAD_LEN = 9000;

	private GoalRoadsPlanTest()
	{
	}

	private static void check(boolean ok, String what)
	{
		_checks++;
		if (!ok)
		{
			FAILED.add(what);
			System.out.println("  FAIL: " + what);
		}
	}

	public static void main(String[] args)
	{
		try
		{
			final Path root = Paths.get(args[0]);
			Files.createDirectories(Path.of("data", "aibots", "kb"));
			AiGoalRoadsPierce._threads = false; // No piercing thread, no writer: the harness owns the clock.
			AiGoalRoadsFile._writer = false;
			AiGoalRoadsFile._foundFile = Path.of("found_written.json");
			AiRoutes.load(AiData.parseJson(GRAPH));
			AiGoalRoads.load(Path.of("none_kb.json"), Path.of("none_found.json"));
			behaviour();
			caches();
			wiring(root);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			check(false, "no exception: " + t);
		}
		if (FAILED.isEmpty() && (_checks > 0))
		{
			System.out.println("GOAL ROADS PLAN TEST ALL OK (" + _checks + ")");
			System.exit(0);
		}
		System.out.println("GOAL ROADS PLAN TEST FAILED (" + FAILED.size() + " of " + _checks + ")");
		System.exit(1);
	}

	/** A goal whose only road starts at Island - a node no edge reaches: the blind rule (part 3A). */
	static final int[] G4 = { 13000, 2000, 0 };

	/** TownA (0, 0, 0) - ArrA (10000, 0, 0) - Far (20000, 0, 0), both ways; Island (50000, 0, 0) without an edge. */
	static final String GRAPH = "{\"nodes\":[[0,\"town\",0,0,0,0,\"TownA\"],[1,\"arrival\",10000,0,0,0,\"ArrA\"],[2,\"spot\",20000,0,0,7,\"Far\"],[3,\"spot\",50000,0,0,8,\"Island\"]],\"edges\":[" //
		+ "{\"a\":0,\"b\":1,\"len\":10000,\"pts\":[[0,0,0],[5000,0,0],[10000,0,0]],\"back\":[[10000,0,0],[5000,0,0],[0,0,0]]}," //
		+ "{\"a\":1,\"b\":2,\"len\":10000,\"pts\":[[10000,0,0],[15000,0,0],[20000,0,0]],\"back\":[[20000,0,0],[15000,0,0],[10000,0,0]]}]}";

	private static String pts(int[][] p)
	{
		final StringBuilder sb = new StringBuilder("[");
		for (int i = 0; i < p.length; i++)
		{
			sb.append(i > 0 ? "," : "").append(Arrays.toString(p[i]).replace(" ", ""));
		}
		return sb.append(']').toString();
	}

	private static Path roadsFile() throws Exception
	{
		final String g = "{\"id\":1,\"key\":\"npc:30001@13000,0,0\",\"kind\":\"npc\",\"ref\":30001,\"name\":\"Goal\",\"to\":[13000,0,0],\"from\":{\"kind\":\"node\",\"name\":\"Far\",\"xyz\":[20000,0,0]},\"len\":" + ROAD_LEN + ",\"pts\":" + pts(ROAD) + "}";
		final String b = "{\"id\":2,\"key\":\"rb:25001\",\"kind\":\"rb\",\"ref\":25001,\"name\":\"Boss\",\"to\":[30000,0,0],\"from\":{\"kind\":\"node\",\"name\":\"Far\",\"xyz\":[20000,0,0]},\"len\":9900,\"pts\":[[20000,0,0],[25000,0,0],[29900,0,0]]}";
		final String i = "{\"id\":3,\"key\":\"npc:30004@13000,2000,0\",\"kind\":\"npc\",\"ref\":30004,\"name\":\"Cut off\",\"to\":[13000,2000,0],\"from\":{\"kind\":\"node\",\"name\":\"Island\",\"xyz\":[50000,0,0]},\"len\":37100,\"pts\":[[50000,0,0],[30000,2000,0],[13050,2000,0]]}";
		final Path f = Path.of("goal_roads.json");
		Files.writeString(f, "{\"format\":1,\"roads\":[" + g + "," + b + "," + i + "],\"none\":[]}", StandardCharsets.UTF_8);
		return f;
	}

	private static void loadRoads() throws Exception
	{
		AiGoalRoads.load(roadsFile(), Path.of("none_found.json"));
	}

	private static void loadNone()
	{
		AiGoalRoads.load(Path.of("none_kb.json"), Path.of("none_found.json"));
	}

	private static boolean samePts(List<int[]> a, List<int[]> b)
	{
		if (a.size() != b.size())
		{
			return false;
		}
		for (int i = 0; i < a.size(); i++)
		{
			if (!Arrays.equals(a.get(i), b.get(i)))
			{
				return false;
			}
		}
		return true;
	}

	private static String text(AiRoutes.Route r)
	{
		if (r == null)
		{
			return "null";
		}
		final StringBuilder sb = new StringBuilder(r.entry() + " -> " + r.exit() + " " + (int) r.length() + ":");
		for (int[] p : r.pts())
		{
			sb.append(' ').append(Arrays.toString(p));
		}
		return sb.toString();
	}

	// ---------------------------------------------------------------- behaviour

	static void behaviour() throws Exception
	{
		// Before: no goal roads - the blind exit rule.
		final AiRoutes.Field f0 = AiRoutes.field(S[0], S[1], S[2]);
		final double blindG = f0.dist[1] + (Math.hypot(10000 - G[0], 0 - G[1]) * AiRoutes.OFFROAD);
		final double costG0 = f0.cost(G[0], G[1], G[2]);
		final double costG30 = f0.cost(G3[0], G3[1], G3[2]);
		check(costG0 == blindG, "no road: the cost to G is the blind exit at ArrA (" + costG0 + " = " + blindG + ")");
		final AiRoutes.Route plan0 = AiRoutes.plan(S[0], S[1], S[2], G[0], G[1], G[2], Set.of(), 0);
		check((plan0 != null) && plan0.exit().equals("ArrA") && Arrays.equals(plan0.pts().get(plan0.pts().size() - 1), new int[] { 10000, 0, 0 }) && (plan0.length() == blindG), "no road: the plan leaves the graph at ArrA: " + text(plan0));
		final double[][] ex0 = AiJourney.exits(G[0], G[1], G[2]);
		final AiRoutes.Route plan30 = AiRoutes.plan(S[0], S[1], S[2], G3[0], G3[1], G3[2], Set.of(), 0);
		check((ex0.length == 1) && (ex0[0][0] == 1) && (ex0[0][1] == (3000 * AiRoutes.OFFROAD)), "no road: the journey exits of G - ArrA at 3000 x OFFROAD");

		// With the goal road.
		loadRoads();
		final AiRoutes.Field f = AiRoutes.field(S[0], S[1], S[2]);
		final double viaRoad = f.dist[2] + ROAD_LEN;
		final double costG = f.cost(G[0], G[1], G[2]);
		check(costG == viaRoad, "road: the cost to G is the cost to the anchor Far + the road's 9000, no factor (" + costG + " = " + viaRoad + ")");
		check(costG > blindG, "road: the blind exit (cheaper, " + blindG + ") is not taken while the goal has a road");
		check(f.cost(G[0] + 100, G[1] + 100, G[2]) == viaRoad, "road: a point 141 from G is the same goal");
		check(f.cost(G[0], G[1], G[2] + 201) != viaRoad, "road: 201 above G is not the goal - the blind rule");
		check(f.cost(G3[0], G3[1], G3[2]) == costG30, "road loaded: a goal without a road costs exactly as before (" + costG30 + ")");
		final double[][] ex = AiJourney.exits(G[0], G[1], G[2]);
		check((ex.length == 1) && (ex[0][0] == 2) && (ex[0][1] == ROAD_LEN), "road: the journey exits of G - only Far with 9000");
		final double[][] ex3 = AiJourney.exits(G3[0], G3[1], G3[2]);
		check((ex3.length == 1) && (ex3[0][0] == 1) && (ex3[0][1] == (Math.hypot(10000 - G3[0], 0 - G3[1]) * AiRoutes.OFFROAD)), "road loaded: the journey exits of a goal without a road as before (ArrA, blind)");
		final AiRoutes.Route plan = AiRoutes.plan(S[0], S[1], S[2], G[0], G[1], G[2], Set.of(), 0);
		check(plan != null, "road: there is a plan");
		if (plan != null)
		{
			final List<int[]> want = new ArrayList<>(List.of(new int[] { 0, 0, 0 }, new int[] { 5000, 0, 0 }, new int[] { 10000, 0, 0 }, new int[] { 15000, 0, 0 }, new int[] { 20000, 0, 0 }));
			for (int i = 1; i < ROAD.length; i++)
			{
				want.add(ROAD[i]);
			}
			check(samePts(plan.pts(), want), "road: the plan is the graph to Far, then the road's points (its first one = Far, not repeated): " + text(plan));
			check(Arrays.equals(plan.pts().get(plan.pts().size() - 1), ROAD[ROAD.length - 1]) && (Math.hypot(G[0] - 13100, G[1] - 300) < 400), "road: the last point is the road's end at the goal");
			check(plan.length() == viaRoad, "road: the plan's length = cost to Far + 9000");
			check(plan.exit().contains("goal road npc:30001@13000,0,0") && plan.entry().equals("TownA"), "road: the plan is named TownA -> Far + goal road");
			plan.pts().get(plan.pts().size() - 1)[0] = -1;
			final AiRoutes.Route again = AiRoutes.plan(S[0], S[1], S[2], G[0], G[1], G[2], Set.of(), 0);
			check((again != null) && (again.pts().get(again.pts().size() - 1)[0] == 13100), "road: a plan's points are the caller's - the road is not changed");
		}
		final AiRoutes.Route near = AiRoutes.plan(20100, 0, 0, G[0], G[1], G[2], Set.of(), 0);
		check((near != null) && (near.pts().size() == ROAD.length) && Arrays.equals(near.pts().get(0), ROAD[0]) && (near.length() == ((100 * AiRoutes.OFFROAD) + ROAD_LEN)), "road: a bot at the anchor gets the anchor + the road (no 'walk straight'): " + text(near));
		final AiRoutes.Route plan3 = AiRoutes.plan(S[0], S[1], S[2], G3[0], G3[1], G3[2], Set.of(), 0);
		check((plan3 != null) && (plan30 != null) && samePts(plan3.pts(), plan30.pts()) && (plan3.length() == plan30.length()) && plan3.exit().equals(plan30.exit()), "road loaded: the plan to a goal without a road is the same as before");
		check(AiGoalRoads.hasAny(new int[][] { { 1, 1, 1, 5 }, { 13000, 0, 0, 5 } }) && !AiGoalRoads.hasAny(new int[][] { { 1, 1, 1, 5 } }) && !AiGoalRoads.hasAny(null), "hasAny: a zone with a spot at G yes, another no");

		// Part 3A: the goal has a road, but no anchor of it is reached (Island; a banned town node) - the blind rule, not MAX / null.
		final double blindG4 = f.dist[1] + (Math.hypot(10000 - G4[0], 0 - G4[1]) * AiRoutes.OFFROAD);
		check(AiGoalRoads.has(G4[0], G4[1], G4[2]), "3A: G4 has a goal road (from Island)");
		check(f.cost(G4[0], G4[1], G4[2]) == blindG4, "3A: Field#cost to G4 - no anchor reached, the blind exit at ArrA (" + f.cost(G4[0], G4[1], G4[2]) + " = " + blindG4 + ")");
		check(AiGoalRoads.exitCost(f.dist, G4[0], G4[1], G4[2]) == AiGoalRoads.NO_ROAD, "3A: exitCost says NO_ROAD when no anchor is reached");
		final AiRoutes.Route plan4 = AiRoutes.plan(S[0], S[1], S[2], G4[0], G4[1], G4[2], Set.of(), 0);
		check((plan4 != null) && plan4.exit().equals("ArrA") && (plan4.length() == blindG4), "3A: the plan to G4 leaves the graph at ArrA (blind): " + text(plan4));
		final double[][] ex4 = AiJourney.exits(G4[0], G4[1], G4[2]);
		check((ex4.length == 1) && (ex4[0][0] == 3) && !AiGoalRoads.reached(ex4, f.dist) && AiGoalRoads.reached(ex, f.dist), "3A: reached() - Island no, Far yes");
		final AiJourney.Reach reach = new AiJourney.Reach(f, List.of(new AiJourney.Arrival(f, 0, 0, List.of(), 0)));
		check(AiJourney.toPoint(reach, G4[0], G4[1], G4[2]).cost() == blindG4, "3A: the journey to G4 falls back to the blind exits (" + AiJourney.toPoint(reach, G4[0], G4[1], G4[2]).cost() + ")");
		check(AiJourney.toPoint(reach, G[0], G[1], G[2]).cost() == viaRoad, "3A: the journey to G still goes along its road (" + AiJourney.toPoint(reach, G[0], G[1], G[2]).cost() + ")");
		final List<AiGoalRoads.Exit> gEx = AiGoalRoads.exits(G[0], G[1], G[2]);
		check((AiGoalRoads.bestExit(gEx, f.dist, Set.of()) != null) && (AiGoalRoads.bestExit(gEx, f.dist, Set.of(2)) == null), "3A: an anchor among the banned nodes (a town for a red name) - no road exit, the plan goes blind");

		// Raid gathering point: one point.
		final int[] r1 = AiGoalRoads.rally(25001);
		final int[] r2 = AiGoalRoads.rally(25001);
		check((r1 != null) && Arrays.equals(r1, r2) && Arrays.equals(r1, new int[] { 28700, 0, 0 }), "rally: the same point for two raids, 1200 before the road's end: " + Arrays.toString(r1));
		check(AiGoalRoads.rally(25002) == null, "rally: no road of the boss - no answer (AiRaid keeps its circle)");

		// life.ini GoalRoads = false: as before, bit for bit.
		check(AiLife.setValue("GoalRoads", "false"), "GoalRoads = false written");
		final AiRoutes.Field off = AiRoutes.field(S[0], S[1], S[2]);
		check(off.cost(G[0], G[1], G[2]) == costG0, "off: the cost to G is the blind one again (" + off.cost(G[0], G[1], G[2]) + ")");
		final AiRoutes.Route planOff = AiRoutes.plan(S[0], S[1], S[2], G[0], G[1], G[2], Set.of(), 0);
		check((planOff != null) && samePts(planOff.pts(), plan0.pts()) && (planOff.length() == plan0.length()) && planOff.exit().equals(plan0.exit()), "off: the plan is the one without roads: " + text(planOff));
		final double[][] exOff = AiJourney.exits(G[0], G[1], G[2]);
		check((exOff.length == ex0.length) && Arrays.equals(exOff[0], ex0[0]), "off: the journey exits are the blind ones");
		check(AiGoalRoads.rally(25001) == null, "off: no gathering point from a road");
		check(AiLife.setValue("GoalRoads", "true"), "GoalRoads = true written");
		check(AiRoutes.field(S[0], S[1], S[2]).cost(G[0], G[1], G[2]) == viaRoad, "on again: the road's cost");

		// The files gone: as before.
		loadNone();
		final AiRoutes.Route planNone = AiRoutes.plan(S[0], S[1], S[2], G[0], G[1], G[2], Set.of(), 0);
		check((planNone != null) && samePts(planNone.pts(), plan0.pts()) && (planNone.length() == plan0.length()), "no file again: the plan as before");
		check(AiRoutes.field(S[0], S[1], S[2]).cost(G[0], G[1], G[2]) == costG0, "no file again: the cost as before");
	}

	/** The walking fields kept by AiRoutes: dropped when the goal roads change, kept when nothing changed. */
	static void caches() throws Exception
	{
		loadNone();
		final int[] at = { 500, 0, 0 };
		AiRoutes.field(at[0], at[1], at[2]);
		AiRoutes.field(at[0], at[1], at[2]); // The second request keeps it.
		final int built = AiRoutes.fieldsBuilt();
		AiRoutes.field(at[0], at[1], at[2]);
		check(AiRoutes.fieldsBuilt() == built, "cache: the field comes from the cache");
		loadNone();
		AiRoutes.field(at[0], at[1], at[2]);
		check(AiRoutes.fieldsBuilt() == built, "cache: a load without goal roads drops nothing (the costs are the same as before)");
		loadRoads();
		AiRoutes.field(at[0], at[1], at[2]);
		check(AiRoutes.fieldsBuilt() == (built + 1), "cache: goal roads loaded - the kept field is built again");
		AiGoalRoads.reanchor();
		AiRoutes.field(at[0], at[1], at[2]);
		check(AiRoutes.fieldsBuilt() == (built + 2), "cache: reanchor with goal roads - built again");
		AiRoutes.field(at[0], at[1], at[2]);
		check(AiRoutes.fieldsBuilt() == (built + 2), "cache: and kept again");
		check(AiLife.setValue("GoalRoads", "false"), "(GoalRoads = false)");
		AiRoutes.field(at[0], at[1], at[2]).cost(G[0], G[1], G[2]); // The first cost after the switch sees it.
		AiRoutes.field(at[0], at[1], at[2]);
		check(AiRoutes.fieldsBuilt() == (built + 3), "cache: GoalRoads switched off - built again");
		check(AiLife.setValue("GoalRoads", "true"), "(GoalRoads = true)");
		AiRoutes.field(at[0], at[1], at[2]).cost(G[0], G[1], G[2]);
		AiRoutes.field(at[0], at[1], at[2]);
		check(AiRoutes.fieldsBuilt() == (built + 4), "cache: switched on - built again");
		loadNone();
		AiRoutes.field(at[0], at[1], at[2]);
		check(AiRoutes.fieldsBuilt() == (built + 5), "cache: the goal roads gone - built again");
	}

	// ---------------------------------------------------------------- wiring by the text, and corruptions

	private static String src(Path root, String file) throws Exception
	{
		return Files.readString(root.resolve("src").resolve("aibots").resolve(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** The text from a header to the next "\n\t}\n" (a method of a top class) or, with {@code inner}, "\n\t\t}\n" (of a nested class). */
	private static String method(String text, String header, boolean inner)
	{
		final int at = text.indexOf(header);
		if (at < 0)
		{
			return "";
		}
		final int end = text.indexOf(inner ? "\n\t\t}\n" : "\n\t}\n", at);
		return end < 0 ? text.substring(at) : text.substring(at, end);
	}

	private static int at(String text, String what)
	{
		return text.indexOf(what);
	}

	/** AiRoutes: Field#cost asks the goal roads before the blind rule; plan takes their exit, appends the road; the reset of the costs. */
	static boolean routesWired(String routes)
	{
		final String cost = method(routes, "double cost(int tx, int ty, int tz, int danger)", true); // User quiz 25.12: with the monsters around the goal.
		final String plan = method(routes, "static Route plan(int x, int y, int z, int gx, int gy, int gz, Set<Integer> skip, int level, boolean avoidTowns, Shut shut)", false);
		final String reset = method(routes, "static void goalRoadsChanged()", false);
		final boolean costOk = (at(cost, "shut == null ? AiGoalRoads.exitCost(dist, tx, ty, tz) : shut.exitCost(dist, tx, ty, tz)") > 0) && (at(cost, "AiGoalRoads.exitCost(") < at(cost, "ENTRY_RADIUS")) && cost.contains("if (road != AiGoalRoads.NO_ROAD)");
		final boolean planOk = (at(plan, "AiGoalRoads.bestExit(shut == null ? AiGoalRoads.exits(gx, gy, gz) : shut.exits(gx, gy, gz), dist, banned)") > 0) && plan.contains("(n == null) || (road != null) || (dist[n.id()]") && plan.contains("if (edges.isEmpty() && (road == null))") && plan.contains("AiGoalRoads.appendTo(pts, road);") && plan.contains("new PriorityQueue<>");
		return costOk && planOk && reset.contains("costsChanged();");
	}

	/** AiJourney: exits asks the goal roads first; toPoint takes the road table and falls back to the blind exits per field when no anchor is reached. */
	static boolean journeyWired(String journey)
	{
		final String exits = method(journey, "static double[][] exits(int x, int y, int z)", false);
		final String to = method(journey, "private static Plan toPoint(Reach r, int x, int y, int z, int danger)", false);
		final String walk = method(journey, "private static double walkTo(AiRoutes.Field f, int danger, double[][] road, double[][][] blind, int x, int y, int z)", false);
		final boolean exitsOk = (at(exits, "AiGoalRoads.exitTable(x, y, z)") > 0) && exits.contains("return road != null ? road : blindExits(x, y, z);");
		final boolean toOk = (at(to, "AiGoalRoads.exitTable(x, y, z)") > 0) && to.contains("walkTo(a.field(), danger, road, blind, x, y, z)") && walk.contains("double[][] exits = road;") && walk.contains("if ((exits == null) || !AiGoalRoads.reached(exits, dist))") && walk.contains("blind[0] = blindExits(x, y, z);");
		final String blind = method(journey, "private static double[][] blindExits(int x, int y, int z)", false);
		return exitsOk && toOk && blind.contains("AiRoutes.ENTRY_RADIUS") && !blind.contains("AiGoalRoads");
	}

	/** AiGoalRoads.exitCost: no anchor reached - NO_ROAD (the blind rule), not MAX. */
	static boolean fallbackWired(String goal)
	{
		return method(goal, "static double exitCost(double[] dist, int x, int y, int z)", false).contains("return best == Double.MAX_VALUE ? NO_ROAD : best;");
	}

	/** AiQuest: no learned-way start and no ban for every bot for an NPC with a road; the "not spawned" ban untouched. */
	static boolean questWired(String quest)
	{
		final boolean entry = quest.contains("final int[] entry = AiGoalRoads.has(xyz[0], xyz[1], xyz[2]) ? null : AiLearned.entryTo(xyz[0], xyz[1]);");
		final int ban = quest.indexOf("AiLearned.ban(\"npc:\" + npcId, \"NPC \" + npcId + \" (quest \" + plan.name() + \")\", ");
		final int guard = quest.lastIndexOf("!AiGoalRoads.has(xyz[0], xyz[1], xyz[2])", ban);
		final int spawn = quest.indexOf("AiLearned.ban(\"npc:\" + npcId, \"NPC \" + npcId + \" (quest \" + plan.name() + \") is not spawned\"");
		final String beforeSpawn = spawn < 0 ? "" : quest.substring(Math.max(0, spawn - 400), spawn);
		return entry && (ban > 0) && (guard > 0) && ((ban - guard) < 200) && (spawn > 0) && !beforeSpawn.contains("AiGoalRoads");
	}

	static boolean huntWired(String hunt)
	{
		final int ban = hunt.indexOf("AiLearned.ban(\"zone:\" + zone.id()");
		final int guard = hunt.lastIndexOf("if (tried && !walksOnly(player) && !AiGoalRoads.hasAny(zone.spots()))", ban);
		return (ban > 0) && (guard > 0) && ((ban - guard) < 200);
	}

	static boolean raidWired(String raid)
	{
		final String rally = method(raid, "private static int[] rally(Npc boss)", false);
		final int road = at(rally, "AiGoalRoads.rally(boss.getId())");
		return (road > 0) && (road < at(rally, "RND.nextDouble()")) && rally.contains("road[2] = AiMove.groundZ(road[0], road[1], road[2]);");
	}

	static boolean resetWired(String goal)
	{
		return method(goal, "private static void costsChanged(Snap old, Snap now)", false).contains("AiRoutes.goalRoadsChanged();") && method(goal, "static synchronized void load(Path kbFile, Path foundFile)", false).contains("costsChanged(old, s);") && method(goal, "static synchronized void reanchor()", false).contains("costsChanged(old, s);");
	}

	static void wiring(Path root) throws Exception
	{
		final String routes = src(root, "AiRoutes.java");
		final String journey = src(root, "AiJourney.java");
		final String quest = src(root, "AiQuest.java");
		final String hunt = src(root, "AiHunt.java");
		final String raid = src(root, "AiRaid.java");
		final String goal = src(root, "AiGoalRoads.java");
		check(routesWired(routes), "wiring: AiRoutes - Field#cost asks AiGoalRoads.exitCost before the blind rule, plan takes bestExit and appends the road, goalRoadsChanged resets the costs");
		check(journeyWired(journey), "wiring: AiJourney.exits asks AiGoalRoads.exitTable first");
		check(questWired(quest), "wiring: AiQuest - no learned-way start and no ban for an NPC with a road; the 'not spawned' ban untouched");
		check(huntWired(hunt), "wiring: AiHunt - no zone ban for every bot when a spot of the zone has a road");
		check(raidWired(raid), "wiring: AiRaid.rally asks AiGoalRoads.rally first and puts the point on the ground");
		check(resetWired(goal), "wiring: AiGoalRoads.load / reanchor reset the walking costs through AiRoutes.goalRoadsChanged");
		check(fallbackWired(goal), "wiring: AiGoalRoads.exitCost falls back to NO_ROAD when no anchor is reached");
		check(count(routes, "AiGoalRoads.exits(") == 2, "wiring: AiRoutes asks AiGoalRoads.exits only in plan and for the roads a bot's closures leave open (Field#cost goes through exitCost)");
		check(goal.split("\n").length < 800, "AiGoalRoads below 800 lines (" + goal.split("\n").length + ")");
		// Corruptions of copies: every one must be caught.
		check(!routesWired(routes.replace("final double road = shut == null ? AiGoalRoads.exitCost(dist, tx, ty, tz) : shut.exitCost(dist, tx, ty, tz);", "final double road = AiGoalRoads.NO_ROAD;")), "corruption caught: Field#cost without the goal roads");
		check(!routesWired(routes.replace("AiGoalRoads.appendTo(pts, road);", "")), "corruption caught: the plan does not append the road");
		check(!routesWired(routes.replace("(n == null) || (road != null) || (dist[n.id()]", "(n == null) || (dist[n.id()]")), "corruption caught: the blind exit still taken next to the goal road");
		check(!routesWired(routes.replace("(n == null) || (road != null) || (dist[n.id()]", "(n == null) || !AiGoalRoads.exits(gx, gy, gz).isEmpty() || (dist[n.id()]")), "corruption caught: no blind exit when the road's anchor is not reached (3A)");
		check(!journeyWired(journey.replace("AiGoalRoads.exitTable(x, y, z)", "null")), "corruption caught: AiJourney.exits without the goal roads");
		check(!journeyWired(journey.replace("if ((exits == null) || !AiGoalRoads.reached(exits, dist))", "if (exits == null)")), "corruption caught: the journey keeps an unreached road table (3A)");
		check(!fallbackWired(goal.replace("return best == Double.MAX_VALUE ? NO_ROAD : best;", "return best;")), "corruption caught: exitCost gives MAX for an unreached anchor (3A)");
		check(!questWired(quest.replace(" && !AiGoalRoads.has(xyz[0], xyz[1], xyz[2]))", ")")), "corruption caught: the quest bans an NPC with a road for every bot");
		check(!raidWired(raid.replace("AiGoalRoads.rally(boss.getId())", "null")), "corruption caught: the raid ignores the boss's road");
		check(!resetWired(goal.replace("\t\t\tAiRoutes.goalRoadsChanged();\n\t\t}\n\t}", "\t\t}\n\t}")), "corruption caught: a load of goal roads keeps the old costs");
	}

	private static int count(String text, String what)
	{
		int n = 0;
		for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + what.length()))
		{
			n++;
		}
		return n;
	}
}
