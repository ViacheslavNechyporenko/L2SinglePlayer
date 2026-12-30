/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * E10 (piercing a road to every goal): the goal roads - checked walking roads from a node of the road graph to a quest NPC, a quest
 * hunting spot or a raid boss (kb\goal_roads.json, written offline; data\aibots\goal_roads_found.json, written by the server).
 * Logic only: JDK and the methods of the module (AiRoutes, AiWalls, AiLife), no Mobius core API.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

/**
 * The goal roads, as one immutable snapshot:
 * <ul>
 * <li>A goal road is one-way, to its goal: {@code pts} [x, y, z] from the anchor ({@code from}, a road node or, kind "enter", the landing
 * point behind an NPC entrance) to within the generator's {@code arrive} of {@code to}; every hop was checked by the walking rule.</li>
 * <li>A goal matches a point within {@value #MATCH_XY} in plan and {@value #MATCH_Z} in height (two floors of a cave are two goals).</li>
 * <li>The anchor is kept as coordinates: {@link #load} and {@link #reanchor} (AiData, after every load of the road graph) turn it into
 * the road node within {@value #ANCHOR_NEAR} ({@link AiRoutes#nodeNear}) not more than {@value #ANCHOR_DZ} above or below - node ids
 * change when the graph is built again. A road with no such node is not a way out of the graph, still a way to walk.</li>
 * <li>A road with a hop through a wall of the map editor ({@link AiWalls#crosses}) is not used; it is checked again whenever
 * {@link AiWalls#stamp} changes, so it comes back when the wall is gone.</li>
 * <li>A road of kb\goal_roads.json hides every found road with the same key (unless its key is switched off in the stats); a found road
 * counts in the states "found" and "proved".</li>
 * <li>A goal whose roads start only at nodes not reached (a town for a red name, a node behind a trap) is left by the blind exit rule.</li>
 * <li>A goal the bots do not reach and that has no road is pierced by the server ({@link #request}, {@link AiGoalRoadsPierce}).</li>
 * <li>life.ini {@code GoalRoads = false} ({@link #on}) - no goal road is offered and no goal queued: the bots walk as before.</li>
 * </ul>
 * A family with this class as its facade - {@link AiGoalRoadsFile} (both files, the deferred write) and {@link AiGoalRoadsPierce} (the
 * found roads, their counters, the piercing thread); outside the three files only {@code AiGoalRoads.*} is called.
 */
final class AiGoalRoads
{
	private static final Logger LOGGER = Logger.getLogger(AiGoalRoads.class.getName());
	/** World units: a point this close in plan to the goal of a road ... */
	static final int MATCH_XY = 150;
	/** ... and this close in height is that goal. */
	static final int MATCH_Z = 200;
	/** World units: the anchor of a road joins the road node this close in plan ... */
	static final int ANCHOR_NEAR = 150;
	/** ... and not more than this above or below it. */
	static final int ANCHOR_DZ = 200;
	/** World units of road length: the gathering point of a raid lies this far before the end of the boss's road. */
	static final int RALLY_BACK = 1200;
	/** World units: the side of an index cell of the goals. */
	private static final int CELL = 512;
	/** The kind of the anchor "the landing point behind an NPC entrance": walked inside only, never a way out of the graph. */
	static final String FROM_ENTER = "enter";

	/**
	 * One goal road (arrays are read only: one road is handed to many bots).
	 * @param key the goal: {@code npc:<id>@x,y,z}, {@code spot:q<quest>/<cond>#<i>}, {@code rb:<id>}, {@code gb:<id>}, {@code zone:<id>#<i>}
	 * @param from the anchor coordinates [x, y, z]
	 * @param len the length of the road, world units (the file's value; computed from {@code pts} only when the file has none)
	 * @param state "kb" for a road of kb\goal_roads.json, else the state of the found road ("found", "proved")
	 */
	record Road(int id, String key, String kind, int ref, String name, int[] to, String fromKind, String fromName, int[] from, int len, int[][] pts, String state)
	{
	}

	/**
	 * A way out of the road graph to a goal: walk the road graph to {@code node}, then the goal road ({@code len} world units, no factor).
	 */
	record Exit(int node, int len, Road road)
	{
	}

	/**
	 * One snapshot: {@code roads} (KB first, in the files' order); {@code cells} - cell key -> indexes of the roads whose goal is in it;
	 * {@code byKey} - key -> indexes; {@code anchor} - the node of each road (-1 - none); {@code walled} - a hop crosses a wall of the
	 * snapshot {@code wallStamp}; {@code graph} - the node array of AiRoutes the anchors were found in.
	 */
	private record Snap(List<Road> roads, Map<Long, int[]> cells, Map<String, int[]> byKey, int[] anchor, boolean[] walled, int wallStamp, Object graph)
	{
	}

	private static final AtomicReference<Snap> SNAP = new AtomicReference<>(new Snap(List.of(), Map.of(), Map.of(), new int[0], new boolean[0], 0, null));
	/** The value of {@link #on} the walking costs were last computed with (the default of life.ini GoalRoads). */
	private static volatile boolean _lastOn = true;
	/** {@link #exitCost}: the goal has no goal road - the blind exit rule decides (a cost is never negative). */
	static final double NO_ROAD = -1;

	private AiGoalRoads()
	{
	}

	// ---------------------------------------------------------------- switch and load

	/** life.ini GoalRoads (true / false, default true): are the goal roads offered at all. */
	static boolean on()
	{
		return AiLife.goalRoads();
	}

	/** AiData.loadKb, after the road graph: both files read again, the anchors found. */
	static void load()
	{
		load(AiGoalRoadsFile.KB_FILE, AiGoalRoadsFile.FOUND_FILE);
	}

	/** The same from the given files (the harness). One log line. */
	static synchronized void load(Path kbFile, Path foundFile)
	{
		if (AiGoalRoadsFile.dirty())
		{
			AiGoalRoadsFile.flush(); // What the server found or counted since the last write is not lost by the reload.
		}
		final AiGoalRoadsFile.Read read = AiGoalRoadsFile.read(kbFile, foundFile);
		AiGoalRoadsPierce.reset(read);
		final Snap s = build(AiGoalRoadsPierce.usable());
		final Snap old = SNAP.getAndSet(s);
		costsChanged(old, s);
		LOGGER.info("AiGoalRoads: " + read.kbNote() + "; " + read.foundNote() + "; " + describe(s) + ".");
		AiGoalRoadsPierce.start();
	}

	/**
	 * The piercing thread changed the roads in use (a road found, proved, failed): the snapshot is built again at once; the walking
	 * costs are dropped by the thread itself, at most every {@link AiGoalRoadsPierce#RESET_MS} ms.
	 */
	static synchronized void rebuild()
	{
		SNAP.set(build(AiGoalRoadsPierce.usable()));
	}

	/** AiData.reloadRoutes: the road graph was loaded again - the anchors are found in the new one (the roads stay as read). */
	static synchronized void reanchor()
	{
		final Snap s = build(AiGoalRoadsPierce.usable());
		final Snap old = SNAP.getAndSet(s);
		costsChanged(old, s);
		if (!s.roads().isEmpty())
		{
			LOGGER.info("AiGoalRoads: the road graph was loaded again - " + describe(s) + ".");
		}
	}

	/**
	 * The exits of the goals changed: the walking costs AiRoutes keeps (fields, journeys) are dropped - only when there were or are
	 * goal roads at all (without them the costs are the same as before, and nothing is dropped).
	 */
	private static void costsChanged(Snap old, Snap now)
	{
		if (!old.roads().isEmpty() || !now.roads().isEmpty())
		{
			AiRoutes.goalRoadsChanged();
		}
	}

	private static String describe(Snap s)
	{
		int anchored = 0;
		int enter = 0;
		int walled = 0;
		for (int i = 0; i < s.roads().size(); i++)
		{
			if (FROM_ENTER.equals(s.roads().get(i).fromKind()))
			{
				enter++;
			}
			else if (s.anchor()[i] >= 0)
			{
				anchored++;
			}
			walled += s.walled()[i] ? 1 : 0;
		}
		final int lost = s.roads().size() - anchored - enter;
		return s.roads().size() + " road(s) to " + s.byKey().size() + " goal(s): " + anchored + " leave the road graph, " + enter + " behind an NPC entrance, " + lost + " without a road node at their start, " + walled + " through a wall";
	}

	/** The snapshot of these roads in the current road graph and walls. */
	private static Snap build(List<Road> roads)
	{
		final Map<Long, List<Integer>> cells = new HashMap<>();
		final Map<String, List<Integer>> keys = new HashMap<>();
		for (int i = 0; i < roads.size(); i++)
		{
			final Road r = roads.get(i);
			cells.computeIfAbsent(cell(Math.floorDiv(r.to()[0], CELL), Math.floorDiv(r.to()[1], CELL)), k -> new ArrayList<>(2)).add(i);
			keys.computeIfAbsent(r.key(), k -> new ArrayList<>(3)).add(i);
		}
		final AiRoutes.Node[] nodes = AiRoutes.nodes();
		final int[] anchor = new int[roads.size()];
		final Map<Long, Integer> near = new HashMap<>(); // Many roads start at one node (a town, an arrival): one search per place.
		for (int i = 0; i < roads.size(); i++)
		{
			final Road r = roads.get(i);
			anchor[i] = -1;
			if (FROM_ENTER.equals(r.fromKind()))
			{
				continue;
			}
			final int id = near.computeIfAbsent(cell(r.from()[0], r.from()[1]), k -> AiRoutes.nodeNear(r.from()[0], r.from()[1], ANCHOR_NEAR));
			if ((id >= 0) && (id < nodes.length) && (nodes[id] != null) && (Math.abs(nodes[id].z() - r.from()[2]) <= ANCHOR_DZ))
			{
				anchor[i] = id;
			}
		}
		final int stamp = AiWalls.stamp();
		return new Snap(Collections.unmodifiableList(new ArrayList<>(roads)), frozen(cells), frozen(keys), anchor, walled(roads), stamp, nodes);
	}

	private static <K> Map<K, int[]> frozen(Map<K, List<Integer>> map)
	{
		final Map<K, int[]> out = new HashMap<>(map.size() * 2);
		map.forEach((k, v) -> out.put(k, v.stream().mapToInt(Integer::intValue).toArray()));
		return Collections.unmodifiableMap(out);
	}

	/** For each road: does a hop of it cross a wall of the map editor now. */
	private static boolean[] walled(List<Road> roads)
	{
		final boolean[] out = new boolean[roads.size()];
		if (!AiWalls.any())
		{
			return out;
		}
		for (int i = 0; i < out.length; i++)
		{
			final int[][] p = roads.get(i).pts();
			for (int k = 1; k < p.length; k++)
			{
				if (AiWalls.crosses(p[k - 1][0], p[k - 1][1], p[k - 1][2], p[k][0], p[k][1], p[k][2]))
				{
					out[i] = true;
					break;
				}
			}
		}
		return out;
	}

	/** The snapshot, its wall flags checked again when the walls changed since (lock-free: a newer snapshot is never replaced by an older one). */
	private static Snap current()
	{
		while (true)
		{
			final Snap s = SNAP.get();
			final int stamp = AiWalls.stamp();
			if (s.wallStamp() == stamp)
			{
				return s;
			}
			final Snap fresh = new Snap(s.roads(), s.cells(), s.byKey(), s.anchor(), walled(s.roads()), stamp, s.graph());
			if (SNAP.compareAndSet(s, fresh))
			{
				return fresh;
			}
		}
	}

	private static long cell(int cx, int cy)
	{
		return ((long) cx << 32) | (cy & 0xFFFFFFFFL);
	}

	// ---------------------------------------------------------------- queries

	/** Indexes of the roads whose goal is (x, y, z): within {@value #MATCH_XY} in plan and {@value #MATCH_Z} in height. */
	private static List<Integer> matches(Snap s, int x, int y, int z)
	{
		if (s.roads().isEmpty())
		{
			return List.of(); // No goal roads: AiRoutes asks for every cost, the answer comes at once.
		}
		final List<Integer> out = new ArrayList<>(3);
		final int cx0 = Math.floorDiv(x - MATCH_XY, CELL);
		final int cx1 = Math.floorDiv(x + MATCH_XY, CELL);
		final int cy0 = Math.floorDiv(y - MATCH_XY, CELL);
		final int cy1 = Math.floorDiv(y + MATCH_XY, CELL);
		for (int cx = cx0; cx <= cx1; cx++)
		{
			for (int cy = cy0; cy <= cy1; cy++)
			{
				final int[] list = s.cells().get(cell(cx, cy));
				if (list == null)
				{
					continue;
				}
				for (int i : list)
				{
					final int[] to = s.roads().get(i).to();
					if ((Math.hypot(to[0] - x, to[1] - y) <= MATCH_XY) && (Math.abs(to[2] - z) <= MATCH_Z) && !s.walled()[i])
					{
						out.add(i);
					}
				}
			}
		}
		out.sort(null);
		return out;
	}

	/**
	 * ADR-0146 (quest lab 27.12, Q218: no road node within 9 386 of Thalia - her goal road led to her and nothing led away): the roads
	 * of the goal the bot stands at, to be walked back to their anchor nodes - the same roads as {@link #exits}, asked for a start.
	 */
	static List<Exit> starts(int x, int y, int z)
	{
		return exits(x, y, z);
	}

	/**
	 * The ways out of the road graph to the goal (x, y, z): for every usable road of the goal with an anchor node - the node, the
	 * length of the road (no factor) and the road. Empty - the goal has no goal road (or they are off): the blind exit rule as before.
	 */
	static List<Exit> exits(int x, int y, int z)
	{
		final boolean on = on();
		if (on != _lastOn)
		{
			// life.ini GoalRoads switched (//aibot reload, the settings page): the costs kept with the other value are dropped.
			_lastOn = on;
			if (!SNAP.get().roads().isEmpty())
			{
				AiRoutes.goalRoadsChanged();
			}
		}
		if (!on)
		{
			return List.of();
		}
		final Snap s = current();
		if (s.graph() != AiRoutes.nodes())
		{
			return List.of(); // The graph was loaded again and the anchors are not found in it yet (AiData calls reanchor next).
		}
		final List<Exit> out = new ArrayList<>(3);
		for (int i : matches(s, x, y, z))
		{
			if (s.anchor()[i] >= 0)
			{
				final Road r = s.roads().get(i);
				out.add(new Exit(s.anchor()[i], r.len(), r));
			}
		}
		return out;
	}

	/** Every usable road to the goal (x, y, z), anchored or not, NPC entrance roads too; shortest first. Empty - none (or off). */
	static List<Road> roads(int x, int y, int z)
	{
		if (!on())
		{
			return List.of();
		}
		final Snap s = current();
		final List<Road> out = new ArrayList<>(3);
		for (int i : matches(s, x, y, z))
		{
			out.add(s.roads().get(i));
		}
		out.sort((a, b) -> Integer.compare(a.len(), b.len()));
		return out;
	}

	/** @return {@code true} if the goal (x, y, z) has a usable goal road (and they are on) */
	static boolean has(int x, int y, int z)
	{
		return !roads(x, y, z).isEmpty();
	}

	/** @return {@code true} if one of the points [x, y, z, ...] (the spots of a hunting zone) has a usable goal road */
	static boolean hasAny(int[][] points)
	{
		if ((points == null) || !on())
		{
			return false;
		}
		for (int[] p : points)
		{
			if ((p != null) && (p.length >= 3) && has(p[0], p[1], p[2]))
			{
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- the bots' walks (AiMove; a bot's thread: memory only)

	/**
	 * A bot did not reach the goal (x, y, z): it gave it up ({@code gaveUp}: AiMove#givenUp, a REPEATED stuck) or its geodata search ran
	 * out of the budget. The goal without a goal road is queued for the piercing thread (key {@code npc:<id>@x,y,z} with an NPC,
	 * {@code place} - {@code zone:<id>#<i>} - when given, else {@code xyz:x,y,z}); a goal with roads counts the bot against every road
	 * its walk {@code trail} was on ({@value AiGoalRoadsPierce#FAIL_BOTS} different bots, no arrival - the road failed). Lab bots, the
	 * switch off and a sick world change nothing.
	 * @return {@code true} if the goal was newly queued
	 */
	static boolean request(int x, int y, int z, int npcId, String name, String place, String bot, String why, List<int[]> trail, boolean gaveUp)
	{
		if (!on())
		{
			return false;
		}
		final List<Road> roads = roads(x, y, z);
		if (!roads.isEmpty())
		{
			if (gaveUp)
			{
				AiGoalRoadsPierce.notThrough(roads, trail, bot);
			}
			return false;
		}
		return AiGoalRoadsPierce.queue(new AiGoalRoadsPierce.Req(AiGoalRoadsPierce.key(npcId, place, x, y, z), x, y, z, npcId, name == null ? "" : name, bot, why));
	}

	/** AiMove#arrived: a bot reached the goal (x, y, z) - every road of the goal its walk {@code trail} went along counts an arrival. */
	static void arrived(int x, int y, int z, List<int[]> trail, String bot)
	{
		final List<Road> roads = roads(x, y, z);
		if (!roads.isEmpty())
		{
			AiGoalRoadsPierce.arrived(roads, trail, bot);
		}
	}

	// ---------------------------------------------------------------- the three copies of the exit rule (AiRoutes, AiJourney)

	/**
	 * AiRoutes.Field#cost: the walking cost to the goal (x, y, z) over its goal roads - the cost to the anchor node in {@code dist} plus
	 * the road's length, no factor.
	 * @return {@link #NO_ROAD} if the goal has no goal road (or they are off), or no anchor of its roads is reached in {@code dist}
	 *         (a town for a red name, a node cut off by a trap): the blind exit rule, as before
	 */
	static double exitCost(double[] dist, int x, int y, int z)
	{
		final List<Exit> exits = exits(x, y, z);
		if (exits.isEmpty())
		{
			return NO_ROAD;
		}
		double best = Double.MAX_VALUE;
		for (Exit e : exits)
		{
			if ((e.node() < dist.length) && (dist[e.node()] < Double.MAX_VALUE))
			{
				best = Math.min(best, dist[e.node()] + e.len());
			}
		}
		return best == Double.MAX_VALUE ? NO_ROAD : best;
	}

	/**
	 * AiJourney: is a row [node id, cost] of {@link #exitTable} reached in the costs {@code dist}; none - the blind exit rule decides
	 * for this field, as before.
	 */
	static boolean reached(double[][] table, double[] dist)
	{
		for (double[] e : table)
		{
			final int node = (int) e[0];
			if ((node >= 0) && (node < dist.length) && (dist[node] < Double.MAX_VALUE))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * AiJourney.exits: the ways out of the graph to the goal (x, y, z) as [node id, cost] - the anchor node and the road's length.
	 * @return {@code null} if the goal has no goal road (or they are off): the blind exit rule, as before
	 */
	static double[][] exitTable(int x, int y, int z)
	{
		final List<Exit> exits = exits(x, y, z);
		if (exits.isEmpty())
		{
			return null;
		}
		final double[][] out = new double[exits.size()][];
		for (int i = 0; i < out.length; i++)
		{
			out[i] = new double[]
			{
				exits.get(i).node(),
				exits.get(i).len()
			};
		}
		return out;
	}

	/**
	 * AiRoutes.plan: the cheapest of the goal's exits for the costs {@code dist} (to the anchor node + the road's length), not through a
	 * {@code banned} node; the first of equal ones.
	 * @return {@code null} if none is reached
	 */
	static Exit bestExit(List<Exit> exits, double[] dist, Set<Integer> banned)
	{
		Exit best = null;
		double bestCost = Double.MAX_VALUE;
		for (Exit e : exits)
		{
			if ((e.node() >= dist.length) || (dist[e.node()] == Double.MAX_VALUE) || banned.contains(e.node()))
			{
				continue;
			}
			final double c = dist[e.node()] + e.len();
			if (c < bestCost)
			{
				bestCost = c;
				best = e;
			}
		}
		return best;
	}

	/**
	 * AiRoutes.plan: the points of the goal road appended to a planned road that ends at its anchor node - the bot walks one road to the
	 * goal. The road's first point (the anchor, within {@value #ANCHOR_NEAR} of the node) is left out when it is the node itself.
	 */
	static void appendTo(List<int[]> pts, Exit exit)
	{
		final List<int[]> road = walkPoints(exit.road());
		final int[] last = pts.isEmpty() ? null : pts.get(pts.size() - 1);
		final boolean same = (last != null) && (last.length >= 3) && (last[0] == road.get(0)[0]) && (last[1] == road.get(0)[1]) && (last[2] == road.get(0)[2]);
		pts.addAll(same ? road.subList(1, road.size()) : road);
	}

	/** The name of the last stretch of a planned road that ends along a goal road (the bot's log, the map editor). */
	static String exitName(String node, Exit exit)
	{
		return node + " + goal road " + exit.road().key();
	}

	/**
	 * The usable roads of a goal key ({@code rb:<id>}, {@code gb:<id>}, {@code npc:...}, {@code spot:...}, {@code zone:...}), in the
	 * files' order (a KB road hides the found ones of its key when the files are read). Empty - none (or off).
	 */
	static List<Road> byKey(String key)
	{
		if (!on() || (key == null))
		{
			return List.of();
		}
		final Snap s = current();
		final int[] list = s.byKey().get(key);
		if (list == null)
		{
			return List.of();
		}
		final List<Road> out = new ArrayList<>(list.length);
		for (int i : list)
		{
			if (!s.walled()[i])
			{
				out.add(s.roads().get(i));
			}
		}
		return out;
	}

	/** The points of a road to walk in order, as new arrays (the caller may change them). */
	static List<int[]> walkPoints(Road road)
	{
		final List<int[]> out = new ArrayList<>(road.pts().length);
		for (int[] p : road.pts())
		{
			out.add(p.clone());
		}
		return out;
	}

	/**
	 * The gathering point of a raid on a boss: on the shortest usable road of {@code rb:<bossId>} (else {@code gb:<bossId>}),
	 * {@value #RALLY_BACK} of road length before its end - the same point for every raid. A road shorter than that gives its start.
	 * The height is interpolated along the hop: the caller puts it on the ground.
	 * @return [x, y, z], or {@code null} - no road of the boss (or off): the caller keeps its own gathering point
	 */
	static int[] rally(int bossId)
	{
		List<Road> list = byKey("rb:" + bossId);
		if (list.isEmpty())
		{
			list = byKey("gb:" + bossId);
		}
		Road best = null;
		for (Road r : list)
		{
			if ((best == null) || (r.len() < best.len()))
			{
				best = r;
			}
		}
		return best == null ? null : pointBack(best.pts(), RALLY_BACK);
	}

	/** A point of a bot's walk [x, y, ...] within {@code near} of {@code p} in plan. */
	static boolean nearWalk(int[] p, List<int[]> walk, int near)
	{
		for (int[] t : walk)
		{
			if ((t != null) && (t.length >= 2) && (Math.hypot(t[0] - p[0], t[1] - p[1]) <= near))
			{
				return true;
			}
		}
		return false;
	}

	/** How many points of a road from index {@code from} on have a point of the walk within {@code near} (AiGoalRoadsPierce: arrived along it, was on it). */
	static int nearCount(int[][] pts, int from, List<int[]> walk, int near)
	{
		int n = 0;
		for (int i = from; i < pts.length; i++)
		{
			n += nearWalk(pts[i], walk, near) ? 1 : 0;
		}
		return n;
	}

	/** Length of a polyline in plan, world units (the measure of the road graph's edges). */
	static int length(int[][] pts)
	{
		double len = 0;
		for (int i = 1; i < pts.length; i++)
		{
			len += Math.hypot(pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1]);
		}
		return (int) Math.round(len);
	}

	/**
	 * The point {@code back} world units of length (in plan) before the end of a polyline; its start if the polyline is not longer.
	 * @return a new [x, y, z]
	 */
	static int[] pointBack(int[][] pts, int back)
	{
		double left = back;
		for (int i = pts.length - 1; i > 0; i--)
		{
			final int[] b = pts[i];
			final int[] a = pts[i - 1];
			final double seg = Math.hypot(b[0] - a[0], b[1] - a[1]);
			if ((seg > 0) && (seg >= left))
			{
				final double t = left / seg;
				return new int[]
				{
					(int) Math.round(b[0] + ((a[0] - b[0]) * t)),
					(int) Math.round(b[1] + ((a[1] - b[1]) * t)),
					(int) Math.round(b[2] + ((a[2] - b[2]) * t))
				};
			}
			left -= seg;
		}
		return pts[0].clone();
	}
}
