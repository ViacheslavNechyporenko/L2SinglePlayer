/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Roads and ways (R1): the road graph kb\routes.json (generated from the server geodata by kb\tools\kb_routes.py + RouteGen),
 * walking costs over it, gatekeeper ways, hunting zone choice, town nodes. No Mobius core API here.
 */
package org.l2jmobius.gameserver.aibots;

import java.lang.ref.SoftReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.aibots.AiData.Zone;

/**
 * How a player gets somewhere, as data:
 * <ul>
 * <li><b>Road graph</b>: nodes = town gatekeepers, gatekeeper teleport arrivals, hunting spots of every zone (real spawn
 * points, towns excluded); edges = chains of hops (each &le; 2000, checked with the geodata move check), found offline by an
 * unlimited A* over the geodata. The game's own path search stops at ~3500 units, so without the graph a bot on the Orc Town
 * plateau never found the ramp down to the monsters below.</li>
 * <li><b>Walking cost</b> from a point: Dijkstra over the graph from the nodes near the point ({@link Field}); a place with no
 * road to it and farther than {@value #NEAR_WALK} is not walkable.</li>
 * <li><b>Ways to a zone</b> ({@link #bestWay}): R5-W - the journey planner {@link AiJourney} (walking, chains of teleports of
 * every teleporter in the world, a Scroll of Escape), the fees within the bot's adena.</li>
 * <li><b>Zone choice</b> ({@link #chooseZone}) and the <b>travel reserve</b> ({@link #travelReserve}): the adena a bot keeps for
 * the gatekeeper to its next hunting zone before it spends anything on supplies.</li>
 * </ul>
 */
public final class AiRoutes
{
	private static final Logger LOGGER = Logger.getLogger(AiRoutes.class.getName());
	/** Nodes within this distance of a point are its ways into the graph (walked with the local planner, AiMove). */
	static final int ENTRY_RADIUS = 5000;
	/** Points closer than this are walked straight (the core path search reaches ~3500). */
	static final int NEAR_WALK = 3500;
	/** Walking off-road costs this much more than the straight distance (detours around obstacles). */
	static final double OFFROAD = 1.3;
	/**
	 * R4-fix2: no road node passes the slope check from here (the underground Dark Elf village at z -4400, a spot below a cliff):
	 * the nodes within this radius are entered anyway at {@value #RELAXED_OFFROAD} per unit - AiMove's geodata pathfinding walks
	 * the real way there (30.10: Silok, Perka, Ignus found "no hunting zone" for 40 minutes and stood in town with 0 kills).
	 */
	static final int RELAXED_ENTRY_RADIUS = 8000;
	static final double RELAXED_OFFROAD = 2.5;
	/** Adena kept after paying a gatekeeper (a few potions / shots). */
	public static final int TRAVEL_RESERVE = AiJourney.RESERVE;
	/** Zones whose way costs more than this are not considered. */
	private static final int MAX_WAY = 60000;
	private static final double DISTANCE_WEIGHT = 1.0 / 8000; // 8000 units of way ~ 1 level of mismatch.
	/**
	 * Core 07.11b: with free teleports between towns (user 07.11) every zone of the world is a short, cheap journey away - all bots
	 * of one level would pick the same zone. Like players who look for a free spot: from the {@value #CROWD_FREE}th other bot on
	 * (party mates not counted) a zone counts {@value #CROWD_LEVELS} levels of mismatch worse per bot.
	 */
	static final int CROWD_FREE = 2;
	static final double CROWD_LEVELS = 0.75;
	/**
	 * Owner 10.12 (quiz 10.12: "the bots level too slowly"): the typical monster level of the best zone is this many levels above the
	 * (working) level of the bot - {@link #chooseZone} aims at it and {@link #fits} keeps a zone around it (was 1).
	 */
	static final int ZONE_LEVEL_ABOVE = 2;
	/** A bot this close to a spot of its zone is "in the zone" (hunts, does not travel). */
	public static final int IN_SPOT = 1800;
	/** Off-road legs (to the first road node, from the last one) climb at most this much per unit of distance (no cliffs). */
	private static final double OFFROAD_SLOPE = 0.25;
	private static final int OFFROAD_MIN_DZ = 300;
	/**
	 * ADR-1012 (a player's world 01.01: 195 bots flew Aden -> Coliseum 2 824 times in a day - 8 200 along the edge Coliseum -> the Satyr
	 * Elders, 26 597 long, its first node was out of {@link #ENTRY_RADIUS}, the way on was "back to the start of the edge" and the flight
	 * from Aden was cheaper; owner quiz 01.01: "the edge is entered from its middle"): a bot within this distance of a stretch of a long
	 * road edge walks the rest of that edge - {@link #joinsAt}.
	 */
	static final int EDGE_JOIN = 800;
	/** ADR-1012: only edges longer than this are joined mid-way - both nodes of a shorter one are within {@link #ENTRY_RADIUS} of its points. */
	static final int EDGE_JOIN_MIN = ENTRY_RADIUS;
	/** ADR-1012: the stretches are kept by the cell of their middle; a stretch is at most 2 000 long, so the cells around hold every one in reach. */
	private static final int JOIN_CELL = 2048;
	private static final int JOIN_PIECE = 2000;

	record Node(int id, String kind, int x, int y, int z, int ref, String name)
	{
	}

	/** Directed edge: pts = hops from node {@code from} to node {@code to}; {@code id} indexes the per-edge danger. */
	record Edge(int from, int to, int len, int[][] pts, int id)
	{
	}

	private record Graph(Node[] nodes, List<List<Edge>> out, Map<Integer, int[]> zoneNodes, Map<Integer, int[][]> zoneSpots, int[] townNode)
	{
	}

	private static volatile Graph _graph = new Graph(new Node[0], List.of(), Map.of(), Map.of(), new int[0]);
	/** Dijkstra from a single node (towns, arrivals), cached until the KB is reloaded. */
	private static final Map<Integer, double[]> NODE_FIELDS = new ConcurrentHashMap<>();
	/**
	 * ADR-0054 (profile of 12.12: half of the game server's CPU was the Dijkstra of {@link #bandField}): the stamp of the walking costs.
	 * It grows whenever they change - a KB reload, a road edit, a new trap, the danger of the roads ({@link #costsChanged}). What the
	 * caches below hold counts only with the stamp and the graph it was computed for, so a result computed across a change is never
	 * served. A reader takes the stamp BEFORE the graph: the graph is replaced before the stamp grows.
	 */
	private static final AtomicInteger COSTS_STAMP = new AtomicInteger();

	/**
	 * ADR-0054: the graph as plain arrays for the search - the edges of node u are the positions [head[u], head[u + 1]), in the order
	 * of {@code out().get(u)}; {@code to} - where the edge at a position leads. A graph is never changed after {@link #load}.
	 */
	private record Flat(Graph graph, int[] head, int[] to)
	{
	}

	private static volatile Flat _flat = new Flat(null, new int[1], new int[0]);

	/** ADR-0054: the cost of every edge for one level band, by its position in {@link Flat}. */
	private record EdgeCosts(int stamp, Flat flat, double[] at)
	{
	}

	/** One slot per band: -1 (no danger costs) .. MAX_BAND. */
	private static final AtomicReferenceArray<EdgeCosts> EDGE_COSTS = new AtomicReferenceArray<>(AiRoutes.MAX_BAND + 2);

	private record FieldKey(int x, int y, int z, int band)
	{
	}

	private record CachedField(int stamp, Graph graph, Field field)
	{
	}

	/**
	 * ADR-0054: walking fields of the places asked more than once - a town (the travel reserve of every bot's snapshot), the arrival of
	 * a Scroll of Escape, a bot that stands. The field is a pure function of (x, y, z, band) and the walking costs, so the cached one
	 * is the same array the search would build again. A place asked for the first time is only remembered ({@link #FIELD_SEEN}): a
	 * walking bot asks from a new point every tick and would push the towns out. {@value #FIELD_CACHE} fields of ~175 KB each at most.
	 */
	static final int FIELD_CACHE = 256;
	static final int FIELD_SEEN_KEYS = 16384;
	private static final Map<FieldKey, CachedField> FIELDS = Collections.synchronizedMap(lru(FIELD_CACHE));
	private static final Map<FieldKey, Boolean> FIELD_SEEN = Collections.synchronizedMap(lru(FIELD_SEEN_KEYS));
	/** ADR-0054: fields served from the cache / computed, since the start (the harness and //aibot list read them). */
	private static final AtomicInteger FIELD_HITS = new AtomicInteger();
	private static final AtomicInteger FIELD_BUILT = new AtomicInteger();

	private static <K, V> Map<K, V> lru(int max)
	{
		return new LinkedHashMap<>(64, 0.75f, true)
		{
			private static final long serialVersionUID = 1L;

			@Override
			protected boolean removeEldestEntry(Map.Entry<K, V> eldest)
			{
				return size() > max;
			}
		};
	}

	/**
	 * N1: road edges that pass a trap (a pit / geodata hole a bot could not get out of, AiLearned.traps). They cost
	 * {@value #TRAP_EXTRA} more, and the stretch next to the trap {@value #TRAP_FACTOR} times its length: used only when no other road is near.
	 * 31.10: the Gludio lizardmen road runs over a pit at -18808,120152 - Ulion and Alex fell in and stood there 7 and 12 hours.
	 * ADR-0146 (owner quiz 28.12: "only the stretch at the trap"; quest lab 27.12, Q218 - "no way" to and from Thalia): the whole edge
	 * used to cost {@value #TRAP_FACTOR} times its length - a trap of radius {@value #TRAP_RADIUS} made an edge of 30 000 cost 630 000, over
	 * the limit of any journey, so the only road of a place was "no road" (874 edges of 137 023 on the owner's world).
	 * Edge -> the length of its stretch next to the traps.
	 */
	private static final Map<Edge, Integer> TRAPPED = new ConcurrentHashMap<>();
	static final int TRAP_RADIUS = 450;
	private static final int TRAP_DZ = 400;
	private static final double TRAP_FACTOR = 20;
	private static final double TRAP_EXTRA = 30_000;
	/**
	 * Core 07.11b (danger-aware walking, like a player who does not run through strong aggressive monsters): every stretch (hop)
	 * of a road edge knows the level of the aggressive monsters next to it ({@link #setDanger}; the hunting spots of zones with
	 * aggressive monsters within {@value #DANGER_RADIUS}). For a bot of level L such a stretch costs more where they are stronger
	 * than L: up to {@value #DANGER_SAFE} levels above - nothing, below {@value #DANGER_AVOID} - {@value #DANGER_STEP} of its
	 * length more per level. User quiz 25.12 (350 deaths of bots of 39-44 on the road through monsters of 57-60; "just take the lowered
	 * weight away"): from {@value #DANGER_AVOID} levels above on the stretch is not dear, it is closed - an edge with one is walked by
	 * nobody on the way somewhere else. Only a goal that lies among such monsters itself is reached over one last edge like that, at
	 * {@value #DANGER_AVOID_FACTOR} times the length of the stretch ({@link #lastStretch}).
	 * The journey planner then flies to the arrival that does not lead through them (Dion -> Plains of Dion or Bee Hive -> Floran,
	 * by the bot's level). Only the stretches next to the monsters cost more, not the whole road.
	 */
	static final int DANGER_RADIUS = 1000;
	static final int DANGER_SAFE = 3;
	static final int DANGER_AVOID = 8;
	/** User quiz 25.12: monsters farther above or below than this are on another floor (a dungeon under the road) - no danger there. */
	static final int DANGER_HEIGHT = 700;
	private static final double DANGER_STEP = 0.6;
	private static final double DANGER_AVOID_FACTOR = 8;
	/** Levels are grouped by {@value #BAND_LEVELS} for the cached fields (a band is costed for its middle level). */
	static final int BAND_LEVELS = 5;
	static final int MAX_BAND = 17;
	/** Per edge (index = Edge.id): [level, length, level, length...] of its stretches next to aggressive monsters; null = none. */
	private static volatile int[][] _danger = new int[0][];
	/** User quiz 25.12: the hunting spots of the zones with aggressive monsters {x, y, level, z} by cells ({@link #setDanger}). */
	private static volatile Map<Long, List<int[]>> _dangerGrid = Map.of();
	/** User quiz 25.12: {@link #dangerLevel} at every road node, by its id. */
	private static volatile int[] _nodeDanger = new int[0];
	private static volatile int _dangerEdges;

	/**
	 * User quiz 25.12: where aggressive monsters stand so thick that nobody passes between them ({@link #setPacks}). The spots of the hunting
	 * zones do not tell it: the monsters of Antharas' Lair are spread over 2 353 around their spot, and the road from the teleport ran 1 900
	 * from it - "no danger" - through Cave Maidens of 59.
	 */
	private record Packs(Graph graph, int[] edges, int[] nodes, Map<Long, List<int[]>> grid)
	{
	}

	/**
	 * The circles of aggression ({@link AiMove#deadlyRadius}) that cover a point on average, from which on the monsters there leave no way
	 * between them. A field of circles thrown at random closes up at about 1.1; fewer are walked around by the bot itself (AiMove).
	 */
	static final double PACK_COVER = 1.2;
	/** The side of the grid cell the spawn territories are listed by, and the steps the cover is counted at. */
	private static final int PACK_CELL = 1000;
	private static final int PACK_STEP = 200;
	/** The spawn territories with aggressive monsters {x, y, z, radius, level, monsters, aggro range} (AiKb.load), kept for {@link AiData#reloadRoutes}. */
	private static volatile List<int[]> _territories = List.of();
	private static volatile Packs _packs = new Packs(null, new int[0], new int[0], Map.of());

	private AiRoutes()
	{
	}

	/** Called by AiData.loadKb with the parsed kb\routes.json ({@code null} if missing: straight-line ways as before R1). */
	static void load(Object root)
	{
		costsChanged();
		if (root == null)
		{
			AiWalls.set(List.of()); // ADR-0059: no graph - no edits applied, no walls either.
			_graph = new Graph(new Node[0], List.of(), Map.of(), Map.of(), new int[0]);
			costsChanged();
			return;
		}
		final List<?> rawNodes = AiData.getList(root, "nodes");
		final Node[] nodes = new Node[rawNodes.size()];
		final Map<Integer, List<Integer>> zoneNodes = new HashMap<>();
		int maxTown = -1;
		for (Object o : rawNodes)
		{
			final List<?> n = (List<?>) o;
			final Node node = new Node(num(n.get(0)), String.valueOf(n.get(1)), num(n.get(2)), num(n.get(3)), num(n.get(4)), num(n.get(5)), String.valueOf(n.get(6)));
			nodes[node.id()] = node;
			if (node.kind().equals("spot"))
			{
				zoneNodes.computeIfAbsent(node.ref(), k -> new ArrayList<>()).add(node.id());
			}
			else if (node.kind().equals("town"))
			{
				maxTown = Math.max(maxTown, node.ref());
			}
		}
		final int[] townNode = new int[maxTown + 1];
		Arrays.fill(townNode, -1);
		for (Node node : nodes)
		{
			if ((node != null) && node.kind().equals("town"))
			{
				townNode[node.ref()] = node.id();
			}
		}
		final List<List<Edge>> out = new ArrayList<>(nodes.length);
		for (int i = 0; i < nodes.length; i++)
		{
			out.add(new ArrayList<>(2));
		}
		int edgeId = 0;
		for (Object e : AiData.getList(root, "edges"))
		{
			final int a = AiData.getInt(e, "a");
			final int b = AiData.getInt(e, "b");
			final int len = AiData.getInt(e, "len");
			out.get(a).add(new Edge(a, b, len, points(AiData.getList(e, "pts")), edgeId++));
			if (!AiData.getBoolean(e, "oneway", false))
			{
				out.get(b).add(new Edge(b, a, len, points(AiData.getList(e, "back")), edgeId++));
			}
		}
		final Map<Integer, int[][]> spots = new HashMap<>();
		if (AiData.get(root, "zones") instanceof Map<?, ?> map)
		{
			for (Map.Entry<?, ?> entry : map.entrySet())
			{
				spots.put(Integer.parseInt(String.valueOf(entry.getKey())), points((List<?>) entry.getValue()));
			}
		}
		// U4 (map editor): the user's road edits on top of the generated graph (data\aibots\route_edits.json).
		final List<Node> nodeList = new ArrayList<>(Arrays.asList(nodes));
		_firstEditEdge = edgeId;
		_firstEditNode = nodes.length;
		edgeId = applyEdits(nodeList, out, edgeId);
		final Node[] all = nodeList.toArray(new Node[0]);
		final Map<Integer, int[]> zn = new HashMap<>();
		zoneNodes.forEach((k, v) -> zn.put(k, v.stream().mapToInt(Integer::intValue).toArray()));
		_graph = new Graph(all, out, Collections.unmodifiableMap(zn), Collections.unmodifiableMap(spots), townNode);
		_danger = new int[edgeId][]; // AiData.loadKb sets the danger after the hunting zones (setDanger).
		TRAPPED.clear();
		int landings = 0;
		for (int[] t : AiLearned.traps())
		{
			if (landingAt(t[0], t[1], t[2]) != null)
			{
				landings++; // ADR-1012: a trap noted where a teleport lands closes nothing (the worlds that saved one before the fix).
				continue;
			}
			markEdges(t[0], t[1], t[2]);
		}
		if (landings > 0)
		{
			LOGGER.info("AiRoutes: " + landings + " trap(s) lie where a teleport lands or a gatekeeper stands - not used (ADR-1012).");
		}
		// ADR-0054: always, after the graph, the danger table and the traps are in place - what a search built meanwhile on the old
		// graph or a half-loaded one carries the old stamp and is dropped.
		costsChanged();
	}

	/**
	 * ADR-0054: the walking costs changed (the graph, a trap, the danger of the roads) - a new stamp first, then the cached fields
	 * are dropped. Call it AFTER the change is in place.
	 */
	static void costsChanged()
	{
		COSTS_STAMP.incrementAndGet();
		NODE_FIELDS.clear();
		FIELDS.clear();
		AiJourney.clearCaches();
	}

	/**
	 * ADR-0054: the towns of the KB were replaced (AiData.loadKb reads travel.json after the roads). A cached field keeps its costs
	 * to the towns ({@link Field#townCost}), so the fields counted on the old list are dropped.
	 */
	static void townsChanged()
	{
		costsChanged();
	}

	/**
	 * E10: the goal roads were read again or anchored in a new graph (AiGoalRoads.load / reanchor), or life.ini GoalRoads was switched -
	 * the exits of their goals changed, so the costs counted with the old ones (a field's town costs, the journeys) are dropped.
	 */
	static void goalRoadsChanged()
	{
		costsChanged();
	}

	/** ADR-0054: "fields: N built, M from the cache (K kept)" for //aibot list and the harness. */
	static String fieldStats()
	{
		return "walking fields: " + FIELD_BUILT.get() + " built, " + FIELD_HITS.get() + " from the cache (" + FIELDS.size() + " kept)";
	}

	static int fieldsBuilt()
	{
		return FIELD_BUILT.get();
	}

	static int fieldHits()
	{
		return FIELD_HITS.get();
	}

	// ---------------------------------------------------------------- U4: road edits of the map editor (AiMap)

	/** The user's road edits, applied on top of kb\routes.json at every load (AiData.loadKb / reloadRoutes). */
	static final java.nio.file.Path EDITS_FILE = java.nio.file.Path.of("data", "aibots", "route_edits.json");
	/** A road end this close (2D) to a road node (and within {@value #SNAP_DZ} in height) joins that node; farther - a new node. */
	static final int SNAP = 600;
	static final int SNAP_DZ = 400;
	/** A generated edge matches a "block" / "reshape" edit when both its ends are this close to the edit's ends (any direction). */
	static final int MATCH = 300;

	/**
	 * One edit of the map editor (U4).
	 * <ul>
	 * <li>{@code road}: a road drawn on the map, {@code pts} [x, y, z] in walking order; its ends join the nearest road node within
	 * {@value #SNAP} or become new nodes ("edit"); both directions unless {@code oneway} (a drop down a ledge).</li>
	 * <li>{@code block}: the road between the nodes at {@code pts[0]} and {@code pts[1]} is closed (both directions; matched by the
	 * ends, so the edit survives a regenerated graph).</li>
	 * <li>{@code reshape}: the road between the nodes at the first and the last point of {@code pts} is replaced by {@code pts}.</li>
	 * <li>ADR-0059 ({@link AiRouteEdits}): {@code move} - the node at {@code pts[0]} moves to {@code pts[last]} (not a town gatekeeper or a
	 * teleport arrival); {@code block} with {@code oneway} - only the direction {@code pts[0] -> pts[last]} is closed; {@code wall} - a
	 * polyline on top of the geodata ({@link AiWalls}): applied after all other edits, it removes every edge crossing it.</li>
	 * </ul>
	 */
	record RouteEdit(String id, String type, int[][] pts, boolean oneway, String note, String time)
	{
	}

	private static volatile List<RouteEdit> _edits = List.of();
	/** Edges / nodes with an id from these on were made by the edits (the map draws them in their own colour). */
	private static volatile int _firstEditEdge = Integer.MAX_VALUE;
	private static volatile int _firstEditNode = Integer.MAX_VALUE;

	static boolean isEditEdge(Edge e)
	{
		return e.id() >= _firstEditEdge;
	}

	static boolean isEditNode(int id)
	{
		return id >= _firstEditNode;
	}
	/** Edit id -> what applying it did ("joined 1203 and 5021", "no road between ..."), for the map editor. */
	private static final Map<String, String> EDIT_RESULT = new ConcurrentHashMap<>();

	static List<RouteEdit> edits()
	{
		return _edits;
	}

	static String editResult(String id)
	{
		return EDIT_RESULT.getOrDefault(id, "");
	}

	/** Reads route_edits.json ({@code []} if there is none). */
	static synchronized List<RouteEdit> readEdits()
	{
		final List<RouteEdit> list = new ArrayList<>();
		try
		{
			if (java.nio.file.Files.exists(EDITS_FILE))
			{
				final Object root = AiData.parseJson(java.nio.file.Files.readString(EDITS_FILE, java.nio.charset.StandardCharsets.UTF_8));
				for (Object e : AiData.getList(root, "edits"))
				{
					list.add(new RouteEdit(AiData.getString(e, "id", ""), AiData.getString(e, "type", ""), points(AiData.getList(e, "pts")), AiData.getBoolean(e, "oneway", false), AiData.getString(e, "note", ""), AiData.getString(e, "time", "")));
				}
			}
		}
		catch (Exception ex)
		{
			java.util.logging.Logger.getLogger(AiRoutes.class.getName()).warning("AiRoutes: cannot read " + EDITS_FILE.toAbsolutePath() + ": " + ex.getMessage());
		}
		_edits = Collections.unmodifiableList(list);
		return _edits;
	}

	/** Writes the edits (the map editor saves; the next load applies them). */
	static synchronized void writeEdits(List<RouteEdit> edits) throws java.io.IOException
	{
		final StringBuilder sb = new StringBuilder("{\"edits\":[\n");
		for (int i = 0; i < edits.size(); i++)
		{
			final RouteEdit e = edits.get(i);
			sb.append(i > 0 ? ",\n" : "").append("{\"id\":").append(AiLlm.jsonString(e.id())).append(",\"type\":").append(AiLlm.jsonString(e.type())).append(",\"oneway\":").append(e.oneway()).append(",\"note\":").append(AiLlm.jsonString(e.note())).append(",\"time\":").append(AiLlm.jsonString(e.time())).append(",\"pts\":[");
			for (int k = 0; k < e.pts().length; k++)
			{
				final int[] p = e.pts()[k];
				sb.append(k > 0 ? "," : "").append('[').append(p[0]).append(',').append(p[1]).append(',').append(p.length > 2 ? p[2] : 0).append(']');
			}
			sb.append("]}");
		}
		sb.append("\n]}\n");
		java.nio.file.Files.createDirectories(EDITS_FILE.getParent());
		final java.nio.file.Path tmp = EDITS_FILE.resolveSibling("route_edits.json.tmp");
		java.nio.file.Files.writeString(tmp, sb.toString(), java.nio.charset.StandardCharsets.UTF_8);
		java.nio.file.Files.move(tmp, EDITS_FILE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		_edits = List.copyOf(edits);
	}

	/**
	 * Applies the edits of route_edits.json to the freshly loaded graph. ADR-0059: two passes - every edit but the walls in the file's
	 * order, then the walls ({@link AiWalls#set} - always, an empty snapshot without walls) cut the edges crossing them.
	 * @return the next free edge id
	 */
	private static int applyEdits(List<Node> nodes, List<List<Edge>> out, int edgeId)
	{
		EDIT_RESULT.clear();
		int next = edgeId;
		final List<RouteEdit> walls = new ArrayList<>();
		for (RouteEdit e : readEdits())
		{
			final int[][] p = e.pts();
			if ((p.length < 2) || (p[0].length < 3) || (p[p.length - 1].length < 3))
			{
				EDIT_RESULT.put(e.id(), "skipped: fewer than 2 points");
				continue;
			}
			if (e.type().equals("wall"))
			{
				walls.add(e); // The second pass, below.
				continue;
			}
			if (e.type().equals("move"))
			{
				EDIT_RESULT.put(e.id(), AiRouteEdits.move(nodes, out, p[0], p[p.length - 1]));
				continue;
			}
			if (e.type().equals("block") && e.oneway())
			{
				final int removed = AiRouteEdits.blockOneWay(nodes, out, p[0], p[p.length - 1]);
				EDIT_RESULT.put(e.id(), removed > 0 ? "closed " + removed + " directed edge(s), one way" : "no road from the first end to the last any more");
				continue;
			}
			switch (e.type())
			{
				case "block":
				{
					final int removed = removeEdges(nodes, out, p[0], p[p.length - 1]);
					EDIT_RESULT.put(e.id(), removed > 0 ? "closed " + removed + " directed edge(s)" : "no road between these ends any more");
					break;
				}
				case "reshape":
				case "road":
				{
					String removedText = "";
					if (e.type().equals("reshape"))
					{
						final int removed = removeEdges(nodes, out, p[0], p[p.length - 1]);
						removedText = removed > 0 ? ", replaced " + removed + " directed edge(s)" : ", the old road was not found";
					}
					final int a = snapOrAdd(nodes, out, p[0], e.note());
					final int b = snapOrAdd(nodes, out, p[p.length - 1], e.note());
					if (a == b)
					{
						EDIT_RESULT.put(e.id(), "skipped: both ends join node " + a);
						break;
					}
					final int[][] fwd = new int[p.length][];
					final Node na = nodes.get(a);
					final Node nb = nodes.get(b);
					fwd[0] = new int[] { na.x(), na.y(), na.z() };
					for (int i = 1; i < (p.length - 1); i++)
					{
						fwd[i] = new int[] { p[i][0], p[i][1], p[i][2] };
					}
					fwd[p.length - 1] = new int[] { nb.x(), nb.y(), nb.z() };
					int len = 0;
					for (int i = 1; i < fwd.length; i++)
					{
						len += (int) Math.hypot(fwd[i][0] - fwd[i - 1][0], fwd[i][1] - fwd[i - 1][1]);
					}
					out.get(a).add(new Edge(a, b, len, fwd, next++));
					if (!e.oneway())
					{
						final int[][] back = new int[fwd.length][];
						for (int i = 0; i < fwd.length; i++)
						{
							back[i] = fwd[fwd.length - 1 - i];
						}
						out.get(b).add(new Edge(b, a, len, back, next++));
					}
					EDIT_RESULT.put(e.id(), "joined node " + a + " (" + editName(na) + ") and node " + b + " (" + editName(nb) + "), length " + len + (e.oneway() ? ", one way" : "") + removedText);
					break;
				}
				default:
				{
					EDIT_RESULT.put(e.id(), "skipped: unknown type " + e.type());
				}
			}
		}
		AiWalls.set(walls);
		final Map<String, String> cut = new HashMap<>();
		AiRouteEdits.cutByWalls(out, cut);
		for (RouteEdit e : walls)
		{
			final int segments = AiWalls.segmentsOf(e.id());
			EDIT_RESULT.put(e.id(), segments == 0 ? "skipped: the wall has no length" : "wall of " + segments + " segment(s), closed " + cut.getOrDefault(e.id(), "0") + " directed edge(s)");
		}
		return next;
	}

	/** A node for the edit results: a town node is named by its town (its own name is the gatekeeper's file, "30256.xml"). */
	private static String editName(Node n)
	{
		return n.kind().equals("town") ? AiKb.townName(n.ref()) + " gatekeeper" : n.name();
	}

		/** The road node within {@value #SNAP} of the point, or a new node "edit" there. @return its id */
	private static int snapOrAdd(List<Node> nodes, List<List<Edge>> out, int[] p, String note)
	{
		int best = -1;
		double bestD = SNAP;
		for (Node n : nodes)
		{
			if ((n == null) || (Math.abs(n.z() - p[2]) > SNAP_DZ))
			{
				continue;
			}
			final double d = Math.hypot(n.x() - p[0], n.y() - p[1]);
			if (d <= bestD)
			{
				bestD = d;
				best = n.id();
			}
		}
		if (best >= 0)
		{
			return best;
		}
		final int id = nodes.size();
		nodes.add(new Node(id, "edit", p[0], p[1], p[2], -1, note == null || note.isEmpty() ? "edit" : note));
		out.add(new ArrayList<>(2));
		return id;
	}

	/** Removes the edges whose two ends are within {@value #MATCH} of {@code a} and {@code b} (either direction). @return removed */
	private static int removeEdges(List<Node> nodes, List<List<Edge>> out, int[] a, int[] b)
	{
		int removed = 0;
		for (List<Edge> list : out)
		{
			final int before = list.size();
			list.removeIf(e ->
			{
				final Node f = nodes.get(e.from());
				final Node t = nodes.get(e.to());
				return (f != null) && (t != null) && ((near(f, a) && near(t, b)) || (near(f, b) && near(t, a)));
			});
			removed += before - list.size();
		}
		return removed;
	}

	/** A node matches an edit's point: within {@value #MATCH} in plan and {@value #SNAP_DZ} in height (AiRouteEdits matches the same way). */
	static boolean near(Node n, int[] p)
	{
		return (Math.hypot(n.x() - p[0], n.y() - p[1]) <= MATCH) && ((p.length < 3) || (Math.abs(n.z() - p[2]) <= SNAP_DZ));
	}

	/** Every directed edge of the graph (for the map editor: one direction per pair is drawn). */
	static List<Edge> allEdges()
	{
		final List<Edge> list = new ArrayList<>();
		for (List<Edge> l : _graph.out())
		{
			list.addAll(l);
		}
		return list;
	}

	/** @return {@code true} if the edge passes a known trap (N1) */
	static boolean isTrapped(Edge e)
	{
		return TRAPPED.containsKey(e);
	}

	/** Pure (ADR-0146): the walking cost of an edge of length {@code len} with {@code near} of it next to a trap. */
	static double trapCost(int len, int near)
	{
		return len + (Math.min(len, Math.max(0, near)) * (TRAP_FACTOR - 1)) + TRAP_EXTRA;
	}

	/** Pure (ADR-0146): the length of the hops of {@code pts} with an end within {@value #TRAP_RADIUS} of the trap (x, y, z); 0 - the edge passes it by. */
	static int trapStretch(int[][] pts, int x, int y, int z)
	{
		double near = 0;
		boolean any = false;
		for (int i = 0; i < pts.length; i++)
		{
			final int[] p = pts[i];
			if ((p.length < 3) || (Math.hypot(p[0] - x, p[1] - y) > TRAP_RADIUS) || (Math.abs(p[2] - z) > TRAP_DZ))
			{
				continue;
			}
			any = true;
			if (i > 0)
			{
				near += Math.hypot(p[0] - pts[i - 1][0], p[1] - pts[i - 1][1]);
			}
			if ((i + 1) < pts.length)
			{
				near += Math.hypot(pts[i + 1][0] - p[0], pts[i + 1][1] - p[1]);
			}
		}
		return any ? (int) Math.max(1, Math.round(near)) : 0;
	}

	/** The [level, length, ...] stretches next to aggressive monsters of an edge (Core 07.11b), or {@code null}. */
	static int[] dangerOf(Edge e)
	{
		final int[][] d = _danger;
		return e.id() < d.length ? d[e.id()] : null;
	}

	/** Edges with a point within {@value #TRAP_RADIUS} of (x, y, z) are marked trapped. @return number of newly marked edges */
	private static int markEdges(int x, int y, int z)
	{
		int marked = 0;
		for (List<Edge> list : _graph.out())
		{
			for (Edge e : list)
			{
				final int near = trapStretch(e.pts(), x, y, z);
				if ((near > 0) && (TRAPPED.merge(e, near, Integer::sum) == near))
				{
					marked++; // Newly marked (a second trap on the edge only adds its stretch).
				}
			}
		}
		return marked;
	}

	/**
	 * ADR-1012 (a player's world 01.01: 20 of the traps of a week lay where a teleport lands - Enchanted Valley, Dragon Valley, Tanor Canyon,
	 * Antharas' Lair...; every road from such a landing cost {@value #TRAP_EXTRA} more for every bot): everybody lands on the same point, so a
	 * bot that stood there twice proves no pit. A trap is not noted and not used within {@value #TRAP_RADIUS} of an arrival or a town node.
	 * @return the name of the landing or of the gatekeeper's town node, {@code null} - none is there
	 */
	static String landingAt(int x, int y, int z)
	{
		for (Node n : _graph.nodes())
		{
			if ((n != null) && (n.kind().equals("arrival") || n.kind().equals("town")) && (Math.abs(n.z() - z) <= TRAP_DZ) && (Math.hypot(n.x() - x, n.y() - y) <= TRAP_RADIUS))
			{
				return n.name().isEmpty() ? n.kind() : n.name();
			}
		}
		return null;
	}

	/**
	 * N1: a bot could not get out of (x, y, z) for a long time (AiBot watchdog): the road edges over it are avoided from now on
	 * (the cached walking fields are dropped). The trap itself is saved by AiLearned.
	 * @return number of road edges that pass the trap
	 */
	static int trapAdded(int x, int y, int z)
	{
		final int marked = markEdges(x, y, z);
		if (marked > 0)
		{
			costsChanged();
		}
		return marked;
	}

	/** ADR-0054: the plain arrays of the graph ({@link Flat}), made once per graph. */
	private static Flat flat(Graph g)
	{
		Flat f = _flat;
		if (f.graph() != g)
		{
			final List<List<Edge>> out = g.out();
			final int[] head = new int[out.size() + 1];
			int n = 0;
			for (int u = 0; u < out.size(); u++)
			{
				head[u] = n;
				n += out.get(u).size();
			}
			head[out.size()] = n;
			final int[] to = new int[n];
			int k = 0;
			for (List<Edge> list : out)
			{
				for (Edge e : list)
				{
					to[k++] = e.to();
				}
			}
			f = new Flat(g, head, to);
			_flat = f;
		}
		return f;
	}

	/**
	 * ADR-0054: {@link #edgeCost} of every edge for the band, computed once per stamp of the costs. The search asked it per relaxed
	 * edge - a lookup in the traps (a hash of the whole edge record) and the sum of its danger stretches, 7-8 % of the server's CPU.
	 * @return the costs by position ({@link Flat}), or {@code null} for a band out of range - then the search asks {@link #edgeCost}
	 *         as before
	 */
	private static EdgeCosts edgeCosts(Graph g, int band)
	{
		final int slot = band + 1;
		if ((slot < 0) || (slot >= EDGE_COSTS.length()))
		{
			return null;
		}
		final int stamp = COSTS_STAMP.get();
		EdgeCosts c = EDGE_COSTS.get(slot);
		if ((c == null) || (c.stamp() != stamp) || (c.flat().graph() != g))
		{
			final Flat f = flat(g);
			final double[] at = new double[f.to().length];
			int k = 0;
			for (List<Edge> list : g.out())
			{
				for (Edge e : list)
				{
					at[k++] = edgeCost(e, band);
				}
			}
			c = new EdgeCosts(stamp, f, at);
			// Kept only while nothing changed during the count: a table counted across a change must not outlive it.
			if ((COSTS_STAMP.get() == stamp) && (_graph == g))
			{
				EDGE_COSTS.set(slot, c);
			}
		}
		return c;
	}

	/** The walking cost of an edge for a band; infinite - closed (user quiz 25.12: aggressive monsters {@value #DANGER_AVOID}+ levels above). */
	private static double edgeCost(Edge e, int band)
	{
		return edgeCost(e, band, false);
	}

	/** @param last the last edge to a goal among the strong monsters: a stretch next to them is dear, not closed */
	private static double edgeCost(Edge e, int band, boolean last)
	{
		final Integer trap = TRAPPED.isEmpty() ? null : TRAPPED.get(e);
		double c = trap == null ? e.len() : trapCost(e.len(), trap);
		final int[][] danger = _danger;
		final int[] d = (band < 0) || (e.id() >= danger.length) ? null : danger[e.id()];
		if (d != null)
		{
			final int level = bandLevel(band);
			for (int i = 0; i < d.length; i += 2)
			{
				final int over = d[i] - level;
				if (deadly(d[i], band))
				{
					if (!last)
					{
						return Double.POSITIVE_INFINITY;
					}
					c += d[i + 1] * (DANGER_AVOID_FACTOR - 1);
				}
				else if (over > DANGER_SAFE)
				{
					c += d[i + 1] * DANGER_STEP * (over - DANGER_SAFE);
				}
			}
		}
		final Packs packs = _packs;
		if ((band >= 0) && (e.id() < packs.edges().length) && (packs.graph() == _graph) && deadly(packs.edges()[e.id()], band))
		{
			if (!last)
			{
				return Double.POSITIVE_INFINITY;
			}
			c = Math.max(c, e.len() * DANGER_AVOID_FACTOR);
		}
		return c;
	}

	/** User quiz 25.12: aggressive monsters of this level are {@value #DANGER_AVOID}+ above the band - no way leads past them (0 - none there). */
	static boolean deadly(int monsterLevel, int band)
	{
		return (band >= 0) && (monsterLevel > 0) && ((monsterLevel - bandLevel(band)) >= DANGER_AVOID);
	}

	/** The level of the aggressive monsters around a place (the same rules as along the roads, {@link #setDanger}, {@link #setPacks}); 0 - none. */
	static int dangerLevel(int x, int y, int z)
	{
		return Math.max(dangerAt(_dangerGrid, x, y, z), packAt(_packs.grid(), x, y, z));
	}

	/**
	 * User quiz 25.12: instead of {@link #dangerLevel} of a goal no open road leads to - it is quiet itself (the start
	 * of quest #341), the monsters stand on the last road to it: that one edge may be walked, like to a goal among them.
	 */
	static final int ON_THE_LAST_ROAD = Integer.MAX_VALUE;

	/** User quiz 25.12: the place lies among monsters {@link #deadly} for the band. */
	static boolean deadlyPlace(int x, int y, int z, int band)
	{
		return (band >= 0) && deadly(dangerLevel(x, y, z), band);
	}

	/** @return the level band of a bot (-1 = no danger costs: level unknown) */
	static int band(int level)
	{
		return level <= 0 ? -1 : Math.min(MAX_BAND, level / BAND_LEVELS);
	}

	/** The level a band is costed for (its middle). */
	static int bandLevel(int band)
	{
		return (band * BAND_LEVELS) + (BAND_LEVELS / 2);
	}

	/**
	 * Core 07.11b: the level of the aggressive monsters along every road edge, from the hunting zones (AiData.loadKb, after
	 * hunting_zones.json). A stretch (hop) of an edge is as dangerous as the strongest zone with a spot within
	 * {@value #DANGER_RADIUS} of its ends or middle. The cached walking fields are dropped.
	 * @param zoneAggro zone id -> level of its aggressive monsters (0 / missing = none)
	 */
	static void setDanger(Map<Integer, Integer> zoneAggro)
	{
		final Graph g = _graph;
		final int[][] danger = new int[_danger.length][];
		final Map<Long, List<int[]>> grid = new HashMap<>(); // Cells of DANGER_RADIUS: spots [x, y, level].
		for (Node n : g.nodes())
		{
			if ((n == null) || !n.kind().equals("spot"))
			{
				continue;
			}
			final int lvl = zoneAggro.getOrDefault(n.ref(), 0);
			if (lvl > 0)
			{
				grid.computeIfAbsent(cell(n.x(), n.y()), k -> new ArrayList<>()).add(new int[]
				{
					n.x(),
					n.y(),
					lvl,
					n.z()
				});
			}
		}
		int marked = 0;
		if (!grid.isEmpty())
		{
			for (List<Edge> list : g.out())
			{
				for (Edge e : list)
				{
					final int[][] pts = e.pts();
					final Map<Integer, Integer> stretches = new HashMap<>(); // level -> length
					for (int i = 1; i < pts.length; i++)
					{
						final int[] a = pts[i - 1];
						final int[] b = pts[i];
						final int lvl = Math.max(Math.max(dangerAt(grid, a[0], a[1], heightOf(a)), dangerAt(grid, b[0], b[1], heightOf(b))), dangerAt(grid, (a[0] + b[0]) / 2, (a[1] + b[1]) / 2, a.length < 3 ? ANY_HEIGHT : b.length < 3 ? ANY_HEIGHT : (a[2] + b[2]) / 2));
						if (lvl > 0)
						{
							stretches.merge(lvl, (int) Math.hypot(b[0] - a[0], b[1] - a[1]), Integer::sum);
						}
					}
					if (!stretches.isEmpty() && (e.id() < danger.length))
					{
						final int[] d = new int[stretches.size() * 2];
						int k = 0;
						for (Map.Entry<Integer, Integer> st : stretches.entrySet())
						{
							d[k++] = st.getKey();
							d[k++] = st.getValue();
						}
						danger[e.id()] = d;
						marked++;
					}
				}
			}
		}
		final int[] atNodes = new int[g.nodes().length];
		for (Node n : g.nodes())
		{
			if (n != null)
			{
				atNodes[n.id()] = dangerAt(grid, n.x(), n.y(), n.z());
			}
		}
		_dangerGrid = grid;
		_nodeDanger = atNodes;
		_danger = danger;
		_dangerEdges = marked;
		markPacks();
		costsChanged();
	}

	/**
	 * User quiz 25.12: the spawn territories of the aggressive monsters (AiKb.load, a thread of its own after the start). They only close
	 * roads to bots {@value #DANGER_AVOID}+ levels below ({@link #edgeCost}); the price of the others is that of {@link #setDanger}.
	 * @param territories {x, y, z, radius (0 - one point), level, monsters, aggro range}
	 */
	static void setPacks(List<int[]> territories)
	{
		_territories = List.copyOf(territories);
		markPacks();
		costsChanged();
	}

	/** The level of the packs at every road node and along every road edge of the graph ({@link #packAt} at the ends and the middle of every hop). */
	private static synchronized void markPacks()
	{
		final Graph g = _graph;
		final Map<Long, List<int[]>> grid = new HashMap<>();
		for (int[] t : _territories)
		{
			final int reach = packReach(t) + AiMove.deadlyRadius(t[6]);
			for (int cx = Math.floorDiv(t[0] - reach, PACK_CELL); cx <= Math.floorDiv(t[0] + reach, PACK_CELL); cx++)
			{
				for (int cy = Math.floorDiv(t[1] - reach, PACK_CELL); cy <= Math.floorDiv(t[1] + reach, PACK_CELL); cy++)
				{
					grid.computeIfAbsent(packCell(cx, cy), k -> new ArrayList<>()).add(t);
				}
			}
		}
		int last = -1;
		for (List<Edge> list : g.out())
		{
			for (Edge e : list)
			{
				last = Math.max(last, e.id());
			}
		}
		final int[] edges = new int[grid.isEmpty() ? 0 : last + 1];
		final int[] nodes = new int[g.nodes().length];
		if (!grid.isEmpty())
		{
			for (Node n : g.nodes())
			{
				if (n != null)
				{
					nodes[n.id()] = packAt(grid, n.x(), n.y(), n.z());
				}
			}
			final Map<Long, Integer> known = new HashMap<>(); // The roads there and back, and many roads of one valley, share their points.
			for (List<Edge> list : g.out())
			{
				for (Edge e : list)
				{
					// The nodes themselves too: a spot of a cave may be joined to the roads on the ridge 3 000 above it.
					int worst = Math.max(nodes[e.from()], nodes[e.to()]);
					final int[][] pts = e.pts();
					for (int i = 0; i < pts.length; i++)
					{
						final int[] b = pts[i];
						worst = Math.max(worst, packAt(known, grid, b[0], b[1], heightOf(b)));
						if (i > 0)
						{
							final int[] a = pts[i - 1];
							worst = Math.max(worst, packAt(known, grid, (a[0] + b[0]) / 2, (a[1] + b[1]) / 2, (a.length < 3) || (b.length < 3) ? ANY_HEIGHT : (a[2] + b[2]) / 2));
						}
					}
					edges[e.id()] = worst;
				}
			}
		}
		_packs = new Packs(g, edges, nodes, grid);
	}

	/**
	 * User quiz 25.12: the straight off-road walk to the first road node leads through a pack {@link #deadly} for the band (from the
	 * teleport of Antharas' Lair the nodes 5 000 away lay behind it). A bot that stands in a pack already walks out of it.
	 */
	private static boolean packBetween(int x, int y, int z, Node to, int band)
	{
		final Map<Long, List<int[]>> grid = band < 0 ? Map.of() : _packs.grid();
		if (grid.isEmpty() || deadly(packAt(grid, x, y, z), band))
		{
			return false;
		}
		final int steps = 1 + (int) (Math.hypot(to.x() - x, to.y() - y) / PACK_CELL);
		for (int i = 1; i <= steps; i++)
		{
			final double at = (double) i / steps;
			if (deadly(packAt(grid, (int) (x + ((to.x() - x) * at)), (int) (y + ((to.y() - y) * at)), (int) (z + ((to.z() - z) * at))), band))
			{
				return true;
			}
		}
		return false;
	}

	private static long packCell(int cx, int cy)
	{
		return (((long) cx) << 32) ^ (cy & 0xffffffffL);
	}

	/** How far from the middle of a territory its monsters see a bot. */
	private static int packReach(int[] t)
	{
		return Math.max(t[3], AiMove.deadlyRadius(t[6]));
	}

	private static int packAt(Map<Long, Integer> known, Map<Long, List<int[]>> grid, int x, int y, int z)
	{
		if (z == ANY_HEIGHT)
		{
			return packAt(grid, x, y, z);
		}
		final long key = ((x / PACK_STEP) & 0x1fffffL) | (((y / PACK_STEP) & 0x1fffffL) << 21) | (((z / PACK_STEP) & 0x1fffffL) << 42);
		final Integer was = known.get(key);
		if (was != null)
		{
			return was;
		}
		final int level = packAt(grid, x, y, z);
		known.put(key, level);
		return level;
	}

	private static int packAt(Map<Long, List<int[]>> grid, int x, int y, int z)
	{
		return packAt(grid, x, y, z, false);
	}

	private static int packAt(Map<Long, List<int[]>> grid, int x, int y, int z, boolean rim)
	{
		final List<int[]> near = grid.isEmpty() ? null : grid.get(packCell(Math.floorDiv(x, PACK_CELL), Math.floorDiv(y, PACK_CELL)));
		return near == null ? 0 : packLevel(near, x, y, z, rim);
	}

	/**
	 * @return the level of the pack at a point: the strongest monsters whose circles of aggression alone cover it {@value #PACK_COVER} times
	 *         on average (a territory spreads its monsters evenly); 0 - they leave a way between them
	 * @param rim also the ground beside a territory that its outermost monsters see - where nobody should be set down by a teleport
	 */
	static int packLevel(List<int[]> territories, int x, int y, int z, boolean rim)
	{
		List<double[]> cover = null; // level, circles over the point
		for (int[] t : territories)
		{
			if (((z != ANY_HEIGHT) && (Math.abs((long) t[2] - z) > DANGER_HEIGHT)) || (Math.hypot(t[0] - x, t[1] - y) > (packReach(t) + (rim ? AiMove.deadlyRadius(t[6]) : 0))))
			{
				continue;
			}
			final double share = (double) AiMove.deadlyRadius(t[6]) / packReach(t);
			if (cover == null)
			{
				cover = new ArrayList<>();
			}
			cover.add(new double[]
			{
				t[4],
				t[5] * share * share
			});
		}
		if (cover == null)
		{
			return 0;
		}
		cover.sort((a, b) -> Double.compare(b[0], a[0]));
		double sum = 0;
		for (double[] c : cover)
		{
			sum += c[1];
			if (sum >= PACK_COVER)
			{
				return (int) c[0];
			}
		}
		return 0;
	}

	/** {@link #dangerLevel} at a road node. */
	private static int nodeDanger(int id)
	{
		final int[] danger = _nodeDanger;
		final Packs packs = _packs;
		return Math.max(id < danger.length ? danger[id] : 0, (id < packs.nodes().length) && (packs.graph() == _graph) ? packs.nodes()[id] : 0);
	}

	private static long cell(int x, int y)
	{
		return (((long) Math.floorDiv(x, DANGER_RADIUS)) << 32) ^ (Math.floorDiv(y, DANGER_RADIUS) & 0xffffffffL);
	}

	private static final int ANY_HEIGHT = Integer.MIN_VALUE;

	private static int heightOf(int[] p)
	{
		return p.length < 3 ? ANY_HEIGHT : p[2];
	}

	private static int dangerAt(Map<Long, List<int[]>> grid, int x, int y, int z)
	{
		if (grid.isEmpty())
		{
			return 0;
		}
		int worst = 0;
		final int cx = Math.floorDiv(x, DANGER_RADIUS);
		final int cy = Math.floorDiv(y, DANGER_RADIUS);
		for (int dx = -1; dx <= 1; dx++)
		{
			for (int dy = -1; dy <= 1; dy++)
			{
				final List<int[]> spots = grid.get((((long) (cx + dx)) << 32) ^ ((cy + dy) & 0xffffffffL));
				if (spots == null)
				{
					continue;
				}
				for (int[] s : spots)
				{
					if ((s[2] > worst) && ((z == ANY_HEIGHT) || (Math.abs((long) s[3] - z) <= DANGER_HEIGHT)) && (Math.hypot(s[0] - x, s[1] - y) <= DANGER_RADIUS))
					{
						worst = s[2];
					}
				}
			}
		}
		return worst;
	}

	/** @return the level of the aggressive monsters along the road from node a to node b (0 = none / no such edge) */
	static int edgeDanger(int a, int b)
	{
		final Graph g = _graph;
		if ((a < 0) || (a >= g.out().size()))
		{
			return 0;
		}
		final int[][] danger = _danger;
		for (Edge e : g.out().get(a))
		{
			if ((e.to() == b) && (e.id() < danger.length) && (danger[e.id()] != null))
			{
				int worst = 0;
				for (int i = 0; i < danger[e.id()].length; i += 2)
				{
					worst = Math.max(worst, danger[e.id()][i]);
				}
				return worst;
			}
		}
		return 0;
	}

	private static int num(Object o)
	{
		return o instanceof Double d ? d.intValue() : 0;
	}

	private static int[][] points(List<?> list)
	{
		final int[][] pts = new int[list.size()][];
		for (int i = 0; i < pts.length; i++)
		{
			final List<?> p = (List<?>) list.get(i);
			pts[i] = new int[p.size()];
			for (int k = 0; k < p.size(); k++)
			{
				pts[i][k] = num(p.get(k));
			}
		}
		return pts;
	}

	/** The edges that leave a node (read only; the map, the harness of ADR-1012). */
	static List<Edge> edgesFrom(int node)
	{
		final List<List<Edge>> out = _graph.out();
		return (node < 0) || (node >= out.size()) ? List.of() : Collections.unmodifiableList(out.get(node));
	}

	/** Road nodes (index = id; may contain {@code null}), for AiJourney. */
	static Node[] nodes()
	{
		return _graph.nodes();
	}

	/** @return number of road nodes / directed edges (log line) */
	static String describe()
	{
		final Graph g = _graph;
		int edges = 0;
		for (List<Edge> list : g.out())
		{
			edges += list.size();
		}
		return g.nodes().length + " road nodes, " + edges + " directed road edges (" + _dangerEdges + " next to aggressive monsters), spots for " + g.zoneSpots().size() + " zones";
	}

	/** User quiz 25.12: not a hunting zone of the KB but one place (of a quest) - it has no road nodes of its own. */
	static boolean placeOnly(Zone zone)
	{
		final int[] ids = _graph.zoneNodes().get(zone.id());
		return (ids == null) || (ids.length == 0);
	}

	/** Hunting spots of a zone: [x, y, z, monsters], biggest first; empty if the routes KB is missing. */
	static int[][] spots(int zoneId)
	{
		final int[][] s = _graph.zoneSpots().get(zoneId);
		return s == null ? new int[0][] : s;
	}

	// ---------------------------------------------------------------- walking costs

	/**
	 * @return {@code true} if (x, y, z) -> (tx, ty, tz) may be walked off-road: within {@code maxDistance} and not up or down a
	 *         cliff (29.10 log: Orc Town plateau at -100, its monsters 4600 away at -1900 - only the road down the ramp leads there)
	 */
	static boolean offroad(int x, int y, int z, int tx, int ty, int tz, double maxDistance)
	{
		// ADR-0054: the far points (nearly all of the 21 000 road nodes) are refused by whole-number arithmetic before the slow hypot.
		// Farther than maxDistance + 1 in exact squares is farther than maxDistance for hypot too (its rounding is far below 1).
		final long dx = (long) tx - x;
		final long dy = (long) ty - y;
		final double reach = maxDistance + 1;
		if (((dx * dx) + (dy * dy)) > (reach * reach))
		{
			return false;
		}
		final double d = Math.hypot(tx - x, ty - y);
		return (d <= maxDistance) && (Math.abs(tz - z) <= Math.max(OFFROAD_MIN_DZ, d * OFFROAD_SLOPE)) && (closedFloor(x, y, z) == closedFloor(tx, ty, tz));
	}

	/**
	 * ADR-0120 (run 25.12: bots in the basement of the Ivory Tower planned "walk 5 551" to monsters outside and turned about the hall): the
	 * floors no walk leads into or out of, by the geodata - only the tower's teleporters do. Its lobby (z -3 674) is open: a road node.
	 * @return 1 - the basement, 2-4 - the guild floors, 0 - anywhere else
	 */
	static int closedFloor(int x, int y, int z)
	{
		if ((Math.abs(x - 85300) > 1100) || (Math.abs(y - 16200) > 1100) || (z < -4500) || (z > -1400))
		{
			return 0;
		}
		return z < -4000 ? 1 : z < -3000 ? 0 : z < -2550 ? 2 : z < -2030 ? 3 : 4;
	}
	
	/** Walking costs from one point to every road node (Dijkstra), plus the point itself for short straight ways. */
	static final class Field
	{
		final int x;
		final int y;
		final int z;
		/** Read only: ADR-0054 - one field serves many bots from the cache. */
		final double[] dist;
		/** Level band the walking was costed for ({@link AiRoutes#band}; -1 = no danger costs). */
		final int band;
		/** User quiz 25.12: the closures of the bot the field was counted for ({@link Shut}), {@code null} - the field of everybody. */
		final Shut shut;
		/**
		 * User quiz 25.12: where a teleport lands among monsters {@link AiRoutes#deadly} for the band - nobody walks on from there to another
		 * place; {@link #dist} has only the road nodes around, for a goal among the same monsters.
		 */
		final boolean landing;
		private volatile double[] _towns;
		/** Counted again when the memory was needed: twice the size of the field, asked for few goals. */
		private volatile SoftReference<double[]> _last = new SoftReference<>(null);

		Field(int x, int y, int z, double[] dist)
		{
			this(x, y, z, dist, -1);
		}

		Field(int x, int y, int z, double[] dist, int band)
		{
			this(x, y, z, dist, band, null, false);
		}

		Field(int x, int y, int z, double[] dist, int band, Shut shut, boolean landing)
		{
			this.shut = shut;
			this.landing = landing;
			this.x = x;
			this.y = y;
			this.z = z;
			this.dist = dist;
			this.band = band;
		}
		
		/** @return {@code true} - the point is near enough to be walked to without a road, and nothing the bot must not walk into is between */
		boolean straightTo(int tx, int ty, int tz)
		{
			return offroad(x, y, z, tx, ty, tz, NEAR_WALK) && ((shut == null) || !shut.on(x, y, z, tx, ty, tz)) && (!landing || deadlyPlace(tx, ty, tz, band));
		}

		/**
		 * User quiz 25.12: the walking costs to the road nodes for a goal whose surroundings have aggressive monsters of {@code danger}
		 * ({@link AiRoutes#dangerLevel}): {@link #dist}; for a goal among monsters {@link AiRoutes#deadly} for the band - with one last edge past
		 * them.
		 * @return {@code null} - no way on foot: the bot would have to walk out of a place a teleport must not take it to, or there is no graph
		 */
		double[] nodes(int danger)
		{
			if (dist == null)
			{
				return null;
			}
			if (!deadly(danger, band))
			{
				return landing ? null : dist;
			}
			double[] last = _last.get();
			if (last == null)
			{
				last = lastStretch(_graph, dist, band, shut, null);
				_last = new SoftReference<>(last);
			}
			return last;
		}

		/** @return walking cost to the gatekeeper of town {@code t} (computed once per field) */
		double townCost(int t)
		{
			if (_towns == null)
			{
				final List<AiData.Town> towns = AiData.getTowns();
				final int[] townNode = _graph.townNode();
				final double[] c = new double[towns.size()];
				for (int i = 0; i < c.length; i++)
				{
					final AiData.Town town = towns.get(i);
					c[i] = cost(town.x(), town.y(), town.z(), dangerLevel(town.x(), town.y(), town.z())); // On the way to somewhere else.
					if ((i < townNode.length) && (townNode[i] >= 0) && (dist != null) && !landing)
					{
						c[i] = Math.min(c[i], dist[townNode[i]]);
					}
				}
				_towns = c;
			}
			return t < _towns.length ? _towns[t] : Double.MAX_VALUE;
		}

		/**
		 * @return walking cost to (tx, ty, tz): straight when near, else over the road (exit node near the target); MAX if no way.
		 *         Core 07.11c: a target that no road node reaches without a cliff check (an NPC on a hill, in a house, in a cave mouth) is
		 *         left from the nodes within {@value AiRoutes#RELAXED_ENTRY_RADIUS} at {@value AiRoutes#RELAXED_OFFROAD} per unit - the same
		 *         rule as the start of a field and AiJourney.exits (07.11 run: Klaus Blackbird in Oren, Woodrow at Giran Harbor were
		 *         "no teleport chain at all" for the quest place, though the point plan found Gludio -> Oren; 16 quests given up).
		 */
		double cost(int tx, int ty, int tz)
		{
			final double open = cost(tx, ty, tz, dangerLevel(tx, ty, tz));
			return (open < Double.MAX_VALUE) || (band < 0) ? open : cost(tx, ty, tz, ON_THE_LAST_ROAD);
		}

		/** @param danger the monsters around the goal ({@link AiRoutes#dangerLevel}) or {@link AiRoutes#ON_THE_LAST_ROAD} */
		double cost(int tx, int ty, int tz, int danger)
		{
			if (straightTo(tx, ty, tz))
			{
				return Math.hypot(tx - x, ty - y);
			}
			double best = Double.MAX_VALUE;
			final double[] dist = nodes(danger); // User quiz 25.12: a goal among monsters far above the bot - over one last edge.
			if (dist != null)
			{
				// E10: a goal with a goal road is left only along it (the anchor node + the road's length, no OFFROAD factor).
				final double road = shut == null ? AiGoalRoads.exitCost(dist, tx, ty, tz) : shut.exitCost(dist, tx, ty, tz);
				if (road != AiGoalRoads.NO_ROAD)
				{
					return road;
				}
				final Node[] nodes = _graph.nodes();
				boolean exit = false;
				for (int i = 0; i < nodes.length; i++)
				{
					if ((nodes[i] == null) || !offroad(nodes[i].x(), nodes[i].y(), nodes[i].z(), tx, ty, tz, ENTRY_RADIUS))
					{
						continue;
					}
					exit = true;
					if ((dist[i] < Double.MAX_VALUE) && ((shut == null) || !shut.on(nodes[i].x(), nodes[i].y(), nodes[i].z(), tx, ty, tz)))
					{
						best = Math.min(best, dist[i] + (Math.hypot(nodes[i].x() - tx, nodes[i].y() - ty) * OFFROAD));
					}
				}
				if (!exit && (closedFloor(tx, ty, tz) == 0))
				{
					for (int i = 0; i < nodes.length; i++)
					{
						if ((nodes[i] == null) || (dist[i] == Double.MAX_VALUE) || ((shut != null) && shut.on(nodes[i].x(), nodes[i].y(), nodes[i].z(), tx, ty, tz)))
						{
							continue;
						}
						final double d = Math.hypot(nodes[i].x() - tx, nodes[i].y() - ty);
						if (d <= RELAXED_ENTRY_RADIUS)
						{
							best = Math.min(best, dist[i] + (d * RELAXED_OFFROAD));
						}
					}
				}
			}
			return best;
		}

		/** @return walking cost to the nearest spot of the zone (its center if the zone has no spots) */
		double zoneCost(Zone zone)
		{
			final int[] ids = _graph.zoneNodes().get(zone.id());
			double best = Double.MAX_VALUE;
			if ((ids != null) && (dist != null))
			{
				for (int id : ids)
				{
					double d = landing ? Double.MAX_VALUE : dist[id];
					if (d == Double.MAX_VALUE)
					{
						final int danger = nodeDanger(id);
						if (deadly(danger, band))
						{
							d = nodes(danger)[id]; // User quiz 25.12: the zone itself lies among monsters far above the bot.
						}
					}
					best = Math.min(best, d);
				}
			}
			for (int[] s : zone.spots())
			{
				if (straightTo(s[0], s[1], s[2]))
				{
					best = Math.min(best, Math.hypot(s[0] - x, s[1] - y));
				}
			}
			return ((ids == null) || (ids.length == 0)) ? Math.min(best, cost(zone.x(), zone.y(), zone.z(), dangerLevel(zone.x(), zone.y(), zone.z()))) : best;
		}

		/** User quiz 25.12: to a place no open road leads to ({@link AiRoutes#ON_THE_LAST_ROAD}). */
		double lastCost(Zone place)
		{
			return cost(place.x(), place.y(), place.z(), ON_THE_LAST_ROAD);
		}

		/** @return the spot of the zone with the cheapest walk, or {@code null} if none is walkable */
		int[] bestSpot(Zone zone)
		{
			int[] best = null;
			double bestCost = Double.MAX_VALUE;
			for (int[] s : zone.spots())
			{
				final double c = cost(s[0], s[1], s[2]);
				if (c < bestCost)
				{
					bestCost = c;
					best = s;
				}
			}
			return best;
		}
	}

	/** Walking field from (x, y, z) without danger costs (the level is not known): see {@link #field(int, int, int, int)}. */
	static Field field(int x, int y, int z)
	{
		return bandField(x, y, z, -1);
	}

	/**
	 * Walking field from (x, y, z) for a bot of {@code level}: the road nodes within {@value #ENTRY_RADIUS} (no cliff between) are
	 * entered off-road; roads next to aggressive monsters much stronger than the level cost more (Core 07.11b).
	 */
	static Field field(int x, int y, int z, int level)
	{
		return bandField(x, y, z, band(level));
	}

	/** User quiz 25.12: the same for this bot - without the stretches its own closures shut ({@link #shut}). */
	static Field field(int x, int y, int z, int level, String bot)
	{
		final Shut shut = shutOf(bot, System.currentTimeMillis());
		return shut == null ? field(x, y, z, level) : personalField(x, y, z, band(level), shut);
	}

	/**
	 * User quiz 25.12: the walking field from where a teleport lands - a landing among monsters {@link #deadly} for the band, or in their
	 * sight (Antharas' Lair: 1 100 from the nearest Cave Maidens), leads nowhere but to a goal among them ({@link Field#landing}): the
	 * teleport is no transit.
	 */
	static Field landingField(int x, int y, int z, int band)
	{
		return deadlyPlace(x, y, z, band) || deadly(packAt(_packs.grid(), x, y, z, true), band) ? buildField(_graph, x, y, z, band, null, true) : bandField(x, y, z, band);
	}

	static Field bandField(int x, int y, int z, int band)
	{
		final int stamp = COSTS_STAMP.get(); // ADR-0054: before the graph (see COSTS_STAMP).
		final Graph g = _graph;
		final Node[] nodes = g.nodes();
		if (nodes.length == 0)
		{
			return new Field(x, y, z, null, band);
		}
		final FieldKey key = new FieldKey(x, y, z, band);
		final CachedField kept = FIELDS.get(key);
		if ((kept != null) && (kept.stamp() == stamp) && (kept.graph() == g))
		{
			FIELD_HITS.incrementAndGet();
			return kept.field();
		}
		final Field field = buildField(g, x, y, z, band, null, false);
		FIELD_BUILT.incrementAndGet();
		// Kept from the second request of the place on, and only if nothing changed while it was built.
		if ((FIELD_SEEN.put(key, Boolean.TRUE) != null) && (COSTS_STAMP.get() == stamp) && (_graph == g))
		{
			FIELDS.put(key, new CachedField(stamp, g, field));
		}
		return field;
	}

	/**
	 * ADR-1012: where a bot joins a long edge mid-way.
	 * @param edge the edge, @param seg the stretch {@code pts[seg] -> pts[seg + 1]} the bot stands at, (x, y, z) - the point of that stretch
	 *            nearest to the bot, @param cost the walk to that point and the share of the edge's cost that is left from there,
	 * @param whole the cost of the whole edge
	 */
	record Join(Edge edge, int seg, int x, int y, int z, double cost, double whole)
	{
		/** The first node of the edge is an entry already and the whole edge from it costs no more - the usual road from the node. */
		boolean fromNode(double[] dist)
		{
			return (dist[edge.from()] < Double.MAX_VALUE) && ((dist[edge.from()] + whole) <= cost);
		}

		/** The points to walk: the point of the join, then the rest of the edge. */
		List<int[]> walk()
		{
			final List<int[]> out = new ArrayList<>();
			out.add(new int[]
			{
				x,
				y,
				z
			});
			for (int i = seg + 1; i < edge.pts().length; i++)
			{
				final int[] p = edge.pts()[i];
				if ((out.size() > 1) || (p[0] != x) || (p[1] != y))
				{
					out.add(p);
				}
			}
			return out;
		}
	}

	/** ADR-1012: the stretches of the long edges of a graph. @param flat the position of each edge ({@link Flat}); @param grid cell -> [edge, stretch]... */
	private record Joins(Graph graph, Edge[] edges, int[] flat, Map<Long, int[]> grid)
	{
	}

	private static volatile Joins _joins = new Joins(null, new Edge[0], new int[0], Map.of());

	/** ADR-1012: the long edges of the graph by the cells of their stretches, made once per graph (about 2.5 MB for the 16 500 long edges of the KB). */
	private static Joins joins(Graph g)
	{
		Joins j = _joins;
		if (j.graph() != g)
		{
			final List<Edge> edges = new ArrayList<>();
			final List<Integer> flat = new ArrayList<>();
			final Map<Long, List<int[]>> cells = new HashMap<>();
			int k = 0;
			for (List<Edge> list : g.out())
			{
				for (Edge e : list)
				{
					if ((e.len() > EDGE_JOIN_MIN) && (e.pts().length > 2))
					{
						final int idx = edges.size();
						edges.add(e);
						flat.add(k);
						for (int i = 0; (i + 1) < e.pts().length; i++)
						{
							final int[] a = e.pts()[i];
							final int[] b = e.pts()[i + 1];
							// A stretch longer than the usual 2 000 (a road drawn by hand) is kept by the middle of each of its pieces.
							final int pieces = Math.max(1, (int) Math.ceil(Math.hypot(b[0] - a[0], b[1] - a[1]) / JOIN_PIECE));
							long last = Long.MIN_VALUE;
							for (int n = 0; n < pieces; n++)
							{
								final double at = (n + 0.5) / pieces;
								final long cell = packCell(Math.floorDiv((int) (a[0] + ((b[0] - a[0]) * at)), JOIN_CELL), Math.floorDiv((int) (a[1] + ((b[1] - a[1]) * at)), JOIN_CELL));
								if (cell != last)
								{
									cells.computeIfAbsent(cell, c -> new ArrayList<>()).add(new int[]
									{
										idx,
										i
									});
									last = cell;
								}
							}
						}
					}
					k++;
				}
			}
			final Map<Long, int[]> grid = new HashMap<>(cells.size() * 2);
			for (Map.Entry<Long, List<int[]>> c : cells.entrySet())
			{
				final int[] packed = new int[c.getValue().size() * 2];
				int n = 0;
				for (int[] s : c.getValue())
				{
					packed[n++] = s[0];
					packed[n++] = s[1];
				}
				grid.put(c.getKey(), packed);
			}
			j = new Joins(g, edges.toArray(new Edge[0]), flat.stream().mapToInt(Integer::intValue).toArray(), grid);
			if (_graph == g)
			{
				_joins = j;
			}
		}
		return j;
	}

	/** Pure (ADR-1012): the point of the stretch a -> b nearest to (x, y): [share of the stretch walked up to it 0..1, its x, its y, its distance]. */
	static double[] nearestOn(int[] a, int[] b, int x, int y)
	{
		final double dx = b[0] - a[0];
		final double dy = b[1] - a[1];
		final double len2 = (dx * dx) + (dy * dy);
		final double t = len2 <= 0 ? 0 : Math.max(0, Math.min(1, (((x - a[0]) * dx) + ((y - a[1]) * dy)) / len2));
		final double px = a[0] + (dx * t);
		final double py = a[1] + (dy * t);
		return new double[]
		{
			t,
			px,
			py,
			Math.hypot(px - x, py - y)
		};
	}

	/** Pure (ADR-1012): the length of the edge's points from the point (px, py) of its stretch {@code seg} to its end. */
	static double lengthLeft(int[][] pts, int seg, double px, double py)
	{
		double left = Math.hypot(pts[seg + 1][0] - px, pts[seg + 1][1] - py);
		for (int n = seg + 1; (n + 1) < pts.length; n++)
		{
			left += Math.hypot(pts[n + 1][0] - pts[n][0], pts[n + 1][1] - pts[n][1]);
		}
		return left;
	}

	/** ADR-1012: the long edges the point (x, y, z) stands on, for the graph in use. */
	static List<Join> joinsAt(int x, int y, int z, int band, Shut shut)
	{
		return joinsAt(_graph, x, y, z, band, shut);
	}

	/**
	 * ADR-1012: the long edges a bot at (x, y, z) stands on - within {@value #EDGE_JOIN} of one of their stretches, no cliff between
	 * ({@link #offroad}), the edge open for the band, the rest of it not leading into a closure of the bot's own. One join per edge, the cheapest; the cost is the walk to
	 * the stretch ({@value #OFFROAD} per unit) plus the share of the edge's cost ({@link #edgeCost}: a trap, the danger) left from there.
	 */
	private static List<Join> joinsAt(Graph g, int x, int y, int z, int band, Shut shut)
	{
		final Joins j = joins(g);
		if (j.grid().isEmpty())
		{
			return List.of();
		}
		final EdgeCosts costs = edgeCosts(g, band);
		Map<Integer, Join> best = null;
		final int cx = Math.floorDiv(x, JOIN_CELL);
		final int cy = Math.floorDiv(y, JOIN_CELL);
		for (int ox = -1; ox <= 1; ox++)
		{
			for (int oy = -1; oy <= 1; oy++)
			{
				final int[] cell = j.grid().get(packCell(cx + ox, cy + oy));
				if (cell == null)
				{
					continue;
				}
				for (int i = 0; i < cell.length; i += 2)
				{
					final Edge e = j.edges()[cell[i]];
					final int seg = cell[i + 1];
					final int[] a = e.pts()[seg];
					final int[] b = e.pts()[seg + 1];
					final double[] p = nearestOn(a, b, x, y);
					if (p[3] > EDGE_JOIN)
					{
						continue;
					}
					final int px = (int) Math.round(p[1]);
					final int py = (int) Math.round(p[2]);
					final int pz = (a.length < 3) || (b.length < 3) ? z : (int) Math.round(a[2] + ((b[2] - a[2]) * p[0]));
					final int k = j.flat()[cell[i]];
					if (!offroad(x, y, z, px, py, pz, EDGE_JOIN))
					{
						continue;
					}
					final double whole = costs != null ? costs.at()[k] : edgeCost(e, band);
					if (Double.isInfinite(whole) || (whole == Double.MAX_VALUE))
					{
						continue; // Closed for the band (aggressive monsters far above it).
					}
					final double cost = (p[3] * OFFROAD) + (whole * Math.min(1.0, lengthLeft(e.pts(), seg, p[1], p[2]) / Math.max(1, e.len())));
					final Join old = best == null ? null : best.get(cell[i]);
					if ((old != null) && (old.cost() <= cost))
					{
						continue;
					}
					final Join join = new Join(e, seg, px, py, pz, cost, whole);
					// The edge as a whole may be shut by a closure behind the bot: what counts is the step onto it and what is left of it.
					if ((shut != null) && (shut.on(x, y, z, px, py, pz) || shut.on(join.walk().toArray(new int[0][]))))
					{
						continue;
					}
					if (best == null)
					{
						best = new HashMap<>();
					}
					best.put(cell[i], join);
				}
			}
		}
		return best == null ? List.of() : new ArrayList<>(best.values());
	}

	/** The Dijkstra of {@link #bandField}: from the road nodes near the point over the whole graph. */
	private static Field buildField(Graph g, int x, int y, int z, int band, Shut shut, boolean landing)
	{
		final Node[] nodes = g.nodes();
		if (nodes.length == 0)
		{
			return new Field(x, y, z, null, band, shut, landing);
		}
		final double[] dist = new double[nodes.length];
		Arrays.fill(dist, Double.MAX_VALUE);
		final PriorityQueue<double[]> pq = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
		for (Node n : nodes)
		{
			if ((n == null) || !offroad(x, y, z, n.x(), n.y(), n.z(), ENTRY_RADIUS) || ((shut != null) && shut.on(x, y, z, n.x(), n.y(), n.z())) || (!landing && packBetween(x, y, z, n, band)))
			{
				continue;
			}
			{
				dist[n.id()] = Math.hypot(n.x() - x, n.y() - y) * OFFROAD;
				pq.add(new double[]
				{
					dist[n.id()],
					n.id()
				});
			}
		}
		// ADR-0146 (quest lab 27.12, Q218: Thalia stands 9 386 from the nearest road node - a goal road leads to her and nothing led away,
		// "no way" from her on a world without the owner's road edits): a start at the goal of a goal road leaves along it, back to its anchor.
		for (AiGoalRoads.Exit e : shut == null ? AiGoalRoads.starts(x, y, z) : shut.exits(x, y, z))
		{
			if (e.len() < dist[e.node()])
			{
				dist[e.node()] = e.len();
				pq.add(new double[]
				{
					e.len(),
					e.node()
				});
			}
		}
		// ADR-1012: a bot on a long edge walks the rest of it - without this its only way on was back to the first node of the edge.
		for (Join j : landing ? List.<Join> of() : joinsAt(g, x, y, z, band, shut))
		{
			final int to = j.edge().to();
			if ((j.cost() < dist[to]) && !j.fromNode(dist))
			{
				dist[to] = j.cost();
				pq.add(new double[]
				{
					j.cost(),
					to
				});
			}
		}
		if (pq.isEmpty() && (closedFloor(x, y, z) == 0))
		{
			relaxedEntries(nodes, x, y, shut == null ? null : shut.beyond(nodes, x, y, z), dist, pq);
		}
		if (!landing)
		{
			dijkstra(g, dist, pq, null, band, Set.of(), shut == null ? null : shut.edges(g));
		}
		return new Field(x, y, z, dist, band, shut, landing);
	}

	/** R4-fix2: entry nodes without the slope check (see {@link #RELAXED_ENTRY_RADIUS}). */
	private static void relaxedEntries(Node[] nodes, int x, int y, Set<Integer> skip, double[] dist, PriorityQueue<double[]> pq)
	{
		for (Node n : nodes)
		{
			if ((n == null) || ((skip != null) && skip.contains(n.id())))
			{
				continue;
			}
			final double d = Math.hypot(n.x() - x, n.y() - y);
			if (d <= RELAXED_ENTRY_RADIUS)
			{
				dist[n.id()] = d * RELAXED_OFFROAD;
				pq.add(new double[]
				{
					dist[n.id()],
					n.id()
				});
			}
		}
	}

	/** Walking field from a road node (cached per level band). */
	static Field nodeField(int nodeId, int band)
	{
		final Graph g = _graph;
		final double[] dist = NODE_FIELDS.computeIfAbsent((nodeId * (MAX_BAND + 2)) + band + 1, key ->
		{
			final int id = nodeId;
			final double[] d = new double[g.nodes().length];
			Arrays.fill(d, Double.MAX_VALUE);
			d[id] = 0;
			final PriorityQueue<double[]> pq = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
			pq.add(new double[]
			{
				0,
				id
			});
			dijkstra(g, d, pq, null, band);
			return d;
		});
		final Node n = g.nodes()[nodeId];
		return new Field(n.x(), n.y(), n.z(), dist, band);
	}

	private static void dijkstra(Graph g, double[] dist, PriorityQueue<double[]> pq, Edge[] via, int band)
	{
		dijkstra(g, dist, pq, via, band, Set.of(), null);
	}

	/**
	 * ADR-0054: the search itself. The costs come from the band's table ({@link #edgeCosts}) and an empty set of banned nodes is not
	 * looked up (the probe of Set.of() alone was 13-14 % of the server's CPU). A field (no {@code via}, nothing banned) is searched
	 * over plain arrays ({@link #searchFlat}); a road plan keeps the queue of before, so equal costs are settled in the same order
	 * and the road is the same one.
	 * @param banned Core 03.12: nodes not entered (a red name's towns)
	 * @param skip user quiz 25.12: the edges the bot's own closures shut, by position ({@link Flat}); {@code null} - none
	 */
	private static void dijkstra(Graph g, double[] dist, PriorityQueue<double[]> pq, Edge[] via, int band, Set<Integer> banned, BitSet skip)
	{
		final EdgeCosts costs = edgeCosts(g, band);
		final boolean bans = !banned.isEmpty();
		if ((costs != null) && (via == null) && !bans)
		{
			searchFlat(costs, dist, pq, skip);
			return;
		}
		final int[] head = costs != null ? costs.flat().head() : skip != null ? flat(g).head() : null;
		final double[] at = costs != null ? costs.at() : null;
		while (!pq.isEmpty())
		{
			final double[] cur = pq.poll();
			final int u = (int) cur[1];
			if (cur[0] > dist[u])
			{
				continue;
			}
			final List<Edge> list = g.out().get(u);
			for (int j = 0; j < list.size(); j++)
			{
				final Edge e = list.get(j);
				if ((bans && banned.contains(e.to())) || ((skip != null) && skip.get(head[u] + j)))
				{
					continue;
				}
				final double c = dist[u] + (at != null ? at[head[u] + j] : edgeCost(e, band));
				if (c < dist[e.to()])
				{
					dist[e.to()] = c;
					if (via != null)
					{
						via[e.to()] = e;
					}
					pq.add(new double[]
					{
						c,
						e.to()
					});
				}
			}
		}
	}

	/**
	 * ADR-0054: Dijkstra over the plain arrays of the graph with a heap of numbers - no object per queue entry, no list or record
	 * read per edge. The distances are the same numbers as from {@link #dijkstra}: every sum is the same {@code dist[u] + cost}, and
	 * the least cost of a node does not depend on the order equal costs are settled in.
	 */
	private static void searchFlat(EdgeCosts costs, double[] dist, PriorityQueue<double[]> starts, BitSet skip)
	{
		final int[] head = costs.flat().head();
		final int[] to = costs.flat().to();
		final double[] at = costs.at();
		final Heap heap = new Heap(Math.max(64, starts.size() * 2));
		for (double[] s : starts)
		{
			heap.add(s[0], (int) s[1]);
		}
		starts.clear();
		while (heap.size() > 0)
		{
			final double key = heap.key();
			final int u = heap.node();
			heap.poll();
			if (key > dist[u])
			{
				continue;
			}
			final double du = dist[u];
			for (int k = head[u], end = head[u + 1]; k < end; k++)
			{
				final double c = du + at[k];
				final int v = to[k];
				if ((c < dist[v]) && ((skip == null) || !skip.get(k)))
				{
					dist[v] = c;
					heap.add(c, v);
				}
			}
		}
	}

	/** ADR-0054: a binary heap of (cost, node), the cheapest first. */
	private static final class Heap
	{
		private double[] _keys;
		private int[] _nodes;
		private int _size;

		Heap(int capacity)
		{
			_keys = new double[capacity];
			_nodes = new int[capacity];
		}

		int size()
		{
			return _size;
		}

		/** The cost of the cheapest entry. */
		double key()
		{
			return _keys[0];
		}

		/** The node of the cheapest entry. */
		int node()
		{
			return _nodes[0];
		}

		void add(double key, int node)
		{
			if (_size == _keys.length)
			{
				_keys = Arrays.copyOf(_keys, _size * 2);
				_nodes = Arrays.copyOf(_nodes, _size * 2);
			}
			int i = _size++;
			while (i > 0)
			{
				final int parent = (i - 1) >>> 1;
				if (_keys[parent] <= key)
				{
					break;
				}
				_keys[i] = _keys[parent];
				_nodes[i] = _nodes[parent];
				i = parent;
			}
			_keys[i] = key;
			_nodes[i] = node;
		}

		/** Removes the cheapest entry. */
		void poll()
		{
			final double key = _keys[--_size];
			final int node = _nodes[_size];
			if (_size == 0)
			{
				return;
			}
			int i = 0;
			final int half = _size >>> 1;
			while (i < half)
			{
				int child = (i << 1) + 1;
				final int right = child + 1;
				if ((right < _size) && (_keys[right] < _keys[child]))
				{
					child = right;
				}
				if (key <= _keys[child])
				{
					break;
				}
				_keys[i] = _keys[child];
				_nodes[i] = _nodes[child];
				i = child;
			}
			_keys[i] = key;
			_nodes[i] = node;
		}
	}

	// ---------------------------------------------------------------- user quiz 25.12: monsters far above the bot are no way through

	/**
	 * The costs {@code dist} with one more edge: past monsters {@link #deadly} for the band to a goal that lies among them, at the price of
	 * before ({@value #DANGER_AVOID_FACTOR} times the stretch). {@code dist} itself is not touched.
	 * @param via the edge each node was reached by (a road plan; changed), {@code null} - only the costs
	 */
	private static double[] lastStretch(Graph g, double[] dist, int band, Shut shut, Edge[] via)
	{
		final EdgeCosts costs = edgeCosts(g, band);
		if ((costs == null) || (band < 0) || (g.nodes().length != dist.length))
		{
			return dist;
		}
		final BitSet skip = shut == null ? null : shut.edges(g);
		final double[] out = dist.clone();
		int k = 0;
		for (List<Edge> list : g.out())
		{
			for (Edge e : list)
			{
				final int at = k++;
				if ((costs.at()[at] != Double.POSITIVE_INFINITY) || (dist[e.from()] == Double.MAX_VALUE) || ((skip != null) && skip.get(at)))
				{
					continue;
				}
				final double c = dist[e.from()] + edgeCost(e, band, true);
				if (c < out[e.to()])
				{
					out[e.to()] = c;
					if (via != null)
					{
						via[e.to()] = e;
					}
				}
			}
		}
		return out;
	}

	/** Game units: a closure of a bot is at least this wide around the monster - the camp it stands in. */
	static final int SHUT_RADIUS = 1000;
	/** Milliseconds: a closure lasts this long. */
	static final long SHUT_MS = 30 * 60_000L;
	/** Closures kept per bot, the oldest go first. */
	static final int SHUT_MAX = 12;
	/** Walking fields around the closures kept, all bots together. */
	private static final int SHUT_FIELDS = 128;

	/** A place one bot found no way round: the monster's x, y, z, the radius, until when. */
	record Closure(int x, int y, int z, int r, long until)
	{
		int[] circle()
		{
			return new int[]
			{
				x,
				y,
				r,
				0,
				0,
				0,
				z
			};
		}
	}

	/** The closures of one bot at one moment (never changed; another set - another object) and the road edges they shut. */
	static final class Shut
	{
		final List<Closure> places;
		private final List<int[]> _circles = new ArrayList<>();
		private volatile Graph _of;
		private volatile BitSet _edges;

		Shut(List<Closure> places)
		{
			this.places = List.copyOf(places);
			for (Closure c : places)
			{
				_circles.add(c.circle());
			}
		}

		/** A straight walk from a to b leads into one of the places (out of it - never, {@link AiPath#enters}). */
		boolean on(int ax, int ay, int az, int bx, int by, int bz)
		{
			for (int[] c : _circles)
			{
				if (AiPath.enters(c, ax, ay, az, bx, by, bz))
				{
					return true;
				}
			}
			return false;
		}

		/** The walk along the points leads into one of the places. */
		boolean on(int[][] pts)
		{
			for (int i = 1; i < pts.length; i++)
			{
				final int[] a = pts[i - 1];
				final int[] b = pts[i];
				if (on(a[0], a[1], a.length < 3 ? 0 : a[2], b[0], b[1], b.length < 3 ? 0 : b[2]))
				{
					return true;
				}
			}
			return false;
		}

		/** The positions ({@link Flat}) of the edges of the graph that lead into one of the places. */
		BitSet edges(Graph g)
		{
			BitSet set = _edges;
			if ((set == null) || (_of != g))
			{
				set = new BitSet();
				int k = 0;
				for (List<Edge> list : g.out())
				{
					for (Edge e : list)
					{
						if (on(e.pts()))
						{
							set.set(k);
						}
						k++;
					}
				}
				_edges = set;
				_of = g;
			}
			return set;
		}

		/** The road nodes a straight walk from here to leads into one of the places. */
		Set<Integer> beyond(Node[] nodes, int x, int y, int z)
		{
			final Set<Integer> out = new java.util.HashSet<>();
			for (Node n : nodes)
			{
				if ((n != null) && (Math.hypot(n.x() - x, n.y() - y) <= RELAXED_ENTRY_RADIUS) && on(x, y, z, n.x(), n.y(), n.z()))
				{
					out.add(n.id());
				}
			}
			return out;
		}

		/** The goal roads to (x, y, z) that do not lead into one of the places. */
		List<AiGoalRoads.Exit> exits(int x, int y, int z)
		{
			final List<AiGoalRoads.Exit> out = new ArrayList<>(AiGoalRoads.exits(x, y, z));
			out.removeIf(e -> on(e.road().pts()));
			return out;
		}

		/** {@link AiGoalRoads#exitCost} over {@link #exits} only. */
		double exitCost(double[] dist, int x, int y, int z)
		{
			final AiGoalRoads.Exit e = AiGoalRoads.bestExit(exits(x, y, z), dist, Set.of());
			return e == null ? AiGoalRoads.NO_ROAD : dist[e.node()] + e.len();
		}
	}

	/** Bot name (lower case) -> its closures. Memory only: nobody else's way changes and a restart forgets them. */
	private static final Map<String, Shut> SHUT = new ConcurrentHashMap<>();

	private record ShutKey(Shut shut, FieldKey key)
	{
	}

	private static final Map<ShutKey, CachedField> SHUT_WALKS = Collections.synchronizedMap(lru(SHUT_FIELDS));

	/**
	 * User quiz 25.12: this bot found no way round monsters far above it at (x, y, z) - for {@value #SHUT_MS} ms its roads do not lead past them
	 * (its own memory: nothing is closed to anybody else).
	 */
	static void shut(String bot, int x, int y, int z, int radius, long now)
	{
		if ((bot != null) && !bot.isEmpty())
		{
			SHUT.compute(bot.toLowerCase(), (k, old) -> new Shut(withClosure(old == null ? List.of() : old.places, new Closure(x, y, z, Math.max(SHUT_RADIUS, radius), now + SHUT_MS), now)));
		}
	}

	/** Pure (harness): the closures still running plus a new one - it takes the place of one around the same monster. */
	static List<Closure> withClosure(List<Closure> old, Closure add, long now)
	{
		final List<Closure> out = new ArrayList<>();
		for (Closure c : old)
		{
			if ((c.until() > now) && (Math.hypot(c.x() - add.x(), c.y() - add.y()) > (SHUT_RADIUS / 4)))
			{
				out.add(c);
			}
		}
		out.add(add);
		while (out.size() > SHUT_MAX)
		{
			out.remove(0);
		}
		return out;
	}

	/** The closures of the bot running at {@code now}, {@code null} - none. */
	static Shut shutOf(String bot, long now)
	{
		final Shut kept = bot == null ? null : SHUT.get(bot.toLowerCase());
		if (kept == null)
		{
			return null;
		}
		final List<Closure> running = new ArrayList<>(kept.places);
		running.removeIf(c -> c.until() <= now);
		if (running.size() == kept.places.size())
		{
			return kept;
		}
		final Shut left = running.isEmpty() ? null : new Shut(running);
		if (left == null)
		{
			SHUT.remove(bot.toLowerCase(), kept);
		}
		else
		{
			SHUT.replace(bot.toLowerCase(), kept, left);
		}
		return left;
	}

	/** The walking field from (x, y, z) without what the closures shut. */
	static Field personalField(int x, int y, int z, int band, Shut shut)
	{
		final int stamp = COSTS_STAMP.get();
		final Graph g = _graph;
		final ShutKey key = new ShutKey(shut, new FieldKey(x, y, z, band));
		final CachedField kept = SHUT_WALKS.get(key);
		if ((kept != null) && (kept.stamp() == stamp) && (kept.graph() == g))
		{
			return kept.field();
		}
		final Field field = buildField(g, x, y, z, band, shut, false);
		if ((COSTS_STAMP.get() == stamp) && (_graph == g))
		{
			SHUT_WALKS.put(key, new CachedField(stamp, g, field));
		}
		return field;
	}

	/** Road node nearest to (x, y) within {@code radius}, or -1. */
	static int nodeNear(int x, int y, int radius)
	{
		int best = -1;
		double bestD = radius;
		for (Node n : _graph.nodes())
		{
			if (n == null)
			{
				continue;
			}
			final double d = Math.hypot(n.x() - x, n.y() - y);
			if (d <= bestD)
			{
				bestD = d;
				best = n.id();
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- road plan for AiMove

	/**
	 * A road from near the bot to near the goal.
	 * @param pts points to walk in order: the entry node, then the hops of each edge (each next point is a straight walk)
	 * @param entry name of the first node, @param exit name of the last node
	 * @param join ADR-1012: the road begins in the middle of a long edge ({@link #joinsAt}) - the node that edge leads to, else -1
	 */
	record Route(List<int[]> pts, double length, String entry, String exit, int join)
	{
		Route(List<int[]> pts, double length, String entry, String exit)
		{
			this(pts, length, entry, exit, -1);
		}
	}

	/**
	 * @param skip road nodes not to enter at (the bot could not walk to them)
	 * @param level the bot's level: roads next to much stronger aggressive monsters are avoided when there is another (0 = no)
	 * @return the cheapest road from (x, y) to (gx, gy), or {@code null} if there is none or walking straight is as good
	 */
	static Route plan(int x, int y, int z, int gx, int gy, int gz, Set<Integer> skip, int level)
	{
		return plan(x, y, z, gx, gy, gz, skip, level, false);
	}

	/** Core 03.12: the town road nodes of the graph (within AiKarma.TOWN_RADIUS of a town point), for the graph they were counted on. */
	private static volatile Graph _townNodesOf;
	private static volatile Set<Integer> _townNodes = Set.of();

	/** Core 03.12: road nodes a red name never passes - the ones in towns (the guards). */
	static Set<Integer> townNodes()
	{
		final Graph g = _graph;
		if ((_townNodesOf != g) || (_townNodes.isEmpty() && !AiData.getTowns().isEmpty()))
		{
			final Set<Integer> set = new java.util.HashSet<>();
			for (Node n : g.nodes())
			{
				if ((n != null) && AiKarma.inTown(n.x(), n.y()))
				{
					set.add(n.id());
				}
			}
			_townNodes = set;
			_townNodesOf = g;
		}
		return _townNodes;
	}

	/** @param avoidTowns Core 03.12: a red name - no road node in a town is entered, left or passed ({@link #townNodes}) */
	static Route plan(int x, int y, int z, int gx, int gy, int gz, Set<Integer> skip, int level, boolean avoidTowns)
	{
		return plan(x, y, z, gx, gy, gz, skip, level, avoidTowns, null);
	}

	/** @param shut user quiz 25.12: the bot's own closures ({@link #shutOf}), {@code null} - none */
	static Route plan(int x, int y, int z, int gx, int gy, int gz, Set<Integer> skip, int level, boolean avoidTowns, Shut shut)
	{
		final int band = band(level);
		final Graph g = _graph;
		final Node[] nodes = g.nodes();
		final Set<Integer> banned = avoidTowns ? townNodes() : Set.of();
		if ((nodes.length == 0) || offroad(x, y, z, gx, gy, gz, NEAR_WALK) || (closedFloor(x, y, z) != 0) || (closedFloor(gx, gy, gz) != 0))
		{
			return null;
		}
		double[] dist = new double[nodes.length];
		Arrays.fill(dist, Double.MAX_VALUE);
		final Edge[] via = new Edge[nodes.length];
		final PriorityQueue<double[]> pq = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
		for (Node n : nodes)
		{
			if ((n == null) || skip.contains(n.id()) || banned.contains(n.id()) || !offroad(x, y, z, n.x(), n.y(), n.z(), ENTRY_RADIUS) || ((shut != null) && shut.on(x, y, z, n.x(), n.y(), n.z())) || packBetween(x, y, z, n, band))
			{
				continue;
			}
			final double d = Math.hypot(n.x() - x, n.y() - y);
			{
				dist[n.id()] = d * OFFROAD;
				pq.add(new double[]
				{
					dist[n.id()],
					n.id()
				});
			}
		}
		// ADR-0146: a start at the goal of a goal road - the road itself, walked back to its anchor node (its points go first, below).
		final Map<Integer, AiGoalRoads.Exit> leave = new HashMap<>();
		for (AiGoalRoads.Exit e : shut == null ? AiGoalRoads.starts(x, y, z) : shut.exits(x, y, z))
		{
			if (!skip.contains(e.node()) && !banned.contains(e.node()) && (e.len() < dist[e.node()]))
			{
				dist[e.node()] = e.len();
				leave.put(e.node(), e);
				pq.add(new double[]
				{
					e.len(),
					e.node()
				});
			}
		}
		// ADR-1012: the rest of a long edge the bot stands on (a node in skip - the bot could not get onto that edge here).
		final Map<Integer, Join> joined = new HashMap<>();
		for (Join j : joinsAt(g, x, y, z, band, shut))
		{
			final int to = j.edge().to();
			if (!skip.contains(to) && !banned.contains(to) && (j.cost() < dist[to]) && !j.fromNode(dist))
			{
				dist[to] = j.cost();
				leave.remove(to);
				joined.put(to, j);
				pq.add(new double[]
				{
					j.cost(),
					to
				});
			}
		}
		if (pq.isEmpty())
		{
			final Set<Integer> notIn = new java.util.HashSet<>(skip);
			notIn.addAll(banned);
			if (shut != null)
			{
				notIn.addAll(shut.beyond(nodes, x, y, z));
			}
			relaxedEntries(nodes, x, y, notIn, dist, pq);
		}
		dijkstra(g, dist, pq, via, band, banned, shut == null ? null : shut.edges(g));
		// User quiz 25.12: a goal among monsters far above the bot is reached over one last edge past them; the road up to it never is.
		Edge[] lastVia = via;
		if (deadlyPlace(gx, gy, gz, band) || !exits(nodes, dist, gx, gy, gz))
		{
			lastVia = via.clone();
			dist = lastStretch(g, dist, band, shut, lastVia);
		}
		int exit = -1;
		double best = Double.MAX_VALUE;
		// E10: a goal with a goal road is left only along it - the anchor node, the road's length (no OFFROAD), its points appended below;
		// no anchor reached (a town for a red name, a node behind a trap) - the blind exit rule, as before.
		final AiGoalRoads.Exit road = AiGoalRoads.bestExit(shut == null ? AiGoalRoads.exits(gx, gy, gz) : shut.exits(gx, gy, gz), dist, banned);
		if (road != null)
		{
			exit = road.node();
			best = dist[exit] + road.len();
		}
		for (Node n : nodes)
		{
			if ((n == null) || (road != null) || (dist[n.id()] == Double.MAX_VALUE) || banned.contains(n.id()))
			{
				continue;
			}
			final double d = Math.hypot(n.x() - gx, n.y() - gy);
			if (offroad(n.x(), n.y(), n.z(), gx, gy, gz, ENTRY_RADIUS) && ((dist[n.id()] + (d * OFFROAD)) < best) && ((shut == null) || !shut.on(n.x(), n.y(), n.z(), gx, gy, gz)))
			{
				best = dist[n.id()] + (d * OFFROAD);
				exit = n.id();
			}
		}
		if (exit < 0)
		{
			return null;
		}
		final List<Edge> edges = new ArrayList<>();
		int cur = exit;
		if (lastVia[cur] != via[cur])
		{
			edges.add(lastVia[cur]);
			cur = lastVia[cur].from();
		}
		while (via[cur] != null)
		{
			edges.add(0, via[cur]);
			cur = via[cur].from();
		}
		final AiGoalRoads.Exit back = leave.get(cur);
		final Join join = joined.get(cur); // ADR-1012: the road begins in the middle of this edge; cur is the node it leads to.
		if (edges.isEmpty() && (road == null))
		{
			if ((back == null) && (join == null))
			{
				return null; // Entry = exit: the goal is near one node, walking straight is as good.
			}
		}
		final List<int[]> pts = new ArrayList<>();
		final Node entry = join == null ? nodes[cur] : nodes[join.edge().from()];
		if (back != null)
		{
			final List<int[]> way = AiGoalRoads.walkPoints(back.road()); // Anchor -> goal: walked from its end, the anchor itself is the entry below.
			for (int i = way.size() - 1; i > 0; i--)
			{
				pts.add(way.get(i));
			}
		}
		if (join != null)
		{
			pts.addAll(join.walk());
		}
		else
		{
			pts.add(new int[]
			{
				entry.x(),
				entry.y(),
				entry.z()
			});
		}
		for (Edge e : edges)
		{
			for (int i = 1; i < e.pts().length; i++)
			{
				pts.add(e.pts()[i]);
			}
		}
		if (road != null)
		{
			AiGoalRoads.appendTo(pts, road); // E10: one road to the goal itself.
			return new Route(pts, best, entry.name(), AiGoalRoads.exitName(nodes[exit].name(), road), join == null ? -1 : cur);
		}
		return new Route(pts, best, entry.name(), nodes[exit].name(), join == null ? -1 : cur);
	}

	/** An open road leads to a node the goal is walked to from. */
	private static boolean exits(Node[] nodes, double[] dist, int gx, int gy, int gz)
	{
		for (Node n : nodes)
		{
			if ((n != null) && (dist[n.id()] < Double.MAX_VALUE) && offroad(n.x(), n.y(), n.z(), gx, gy, gz, ENTRY_RADIUS))
			{
				return true;
			}
		}
		return false;
	}

	/** @return the id of the entry node of a planned route (the first point), or -1 */
	static int entryNode(Route route)
	{
		if (route.join() >= 0)
		{
			return route.join(); // ADR-1012: a road that begins in the middle of an edge - the node that edge leads to (no join into it again).
		}
		final int[] p = route.pts().get(0);
		return nodeNear(p[0], p[1], 1);
	}

	// ---------------------------------------------------------------- ways and zones

	/** A zone fits while its typical monster level is not far below or above the bot's level. */
	public static boolean fits(Zone zone, int level)
	{
		return fits(zone.lvlMedian(), zone.lvlMin(), level);
	}

	/**
	 * Pure (harness): the median of a zone within [level - 2, level + 3] and its weakest monster at most level + 3. Owner 10.12 (quiz
	 * 10.12): the window moved one level up with the aim ({@link #ZONE_LEVEL_ABOVE}); was [level - 3, level + 2].
	 */
	static boolean fits(int lvlMedian, int lvlMin, int level)
	{
		return (lvlMedian >= ((level + ZONE_LEVEL_ABOVE) - 4)) && (lvlMedian <= (level + ZONE_LEVEL_ABOVE + 1)) && (lvlMin <= (level + 3));
	}

	/** Pure (harness): how many levels the median of a zone is off the aim {@code level + }{@value #ZONE_LEVEL_ABOVE} (chooseZone). */
	static double levelMismatch(int lvlMedian, int level)
	{
		return Math.abs(lvlMedian - (level + ZONE_LEVEL_ABOVE));
	}

	/**
	 * How to get to a zone (R5-W, ARCHITECTURE 17c): the cheapest journey of {@link AiJourney} - walking, or any chain of walks,
	 * teleports (town gatekeepers, gatekeepers outside towns, dungeon teleporters) and a Scroll of Escape, the fees within the
	 * adena the bot may spend. Before R5-W: one teleport of a town gatekeeper within 10 000 of walking only.
	 * @param cost equivalent walking distance (MAX if there is no way); @param plan the journey (legs empty = walk)
	 */
	public record Way(double cost, AiJourney.Plan plan)
	{
		public boolean byGatekeeper()
		{
			return (plan != null) && !plan.walkOnly();
		}

		/** Total fee of the journey. */
		public int fee()
		{
			return plan == null ? 0 : plan.fee();
		}

		/** Where the first teleport flies ("" for walking / SoE). */
		public String firstName()
		{
			final AiJourney.Leg leg = plan == null ? null : plan.first();
			return (leg == null) || (leg.dest() == null) ? "" : leg.dest().label();
		}

		public String describe()
		{
			return plan == null ? "" : plan.describe();
		}
	}

	public static Way bestWay(Field from, Zone zone, long adena)
	{
		return bestWay(from, zone, adena, null);
	}

	/** @param soe where the bot's Scroll of Escape would take it (AiBot.escapeArrival), {@code null} = no SoE */
	public static Way bestWay(Field from, Zone zone, long adena, int[] soe)
	{
		final AiJourney.Plan plan = AiJourney.toZone(AiJourney.reach(from, AiJourney.budget(adena), soe), zone);
		return new Way(plan.cost(), plan);
	}

	/** Same, for many zones from one start (chooseZone): the reach is computed once. */
	static Way bestWay(AiJourney.Reach reach, Zone zone)
	{
		final AiJourney.Plan plan = AiJourney.toZone(reach, zone);
		return new Way(plan.cost(), plan);
	}

	/**
	 * @param preferred zones where the bot's wished items drop (2 levels of mismatch worth of bonus)
	 * @param excluded zones not to choose (could not walk there, died there, empty)
	 * @param adena the bot's adena: zones count the cheapest way there ({@link #bestWay})
	 * @return the best zone for the level from (x, y), or {@code null} if no zone has a way
	 */
	public static Zone chooseZone(int level, int x, int y, int z, Set<Integer> preferred, Set<Integer> excluded, long adena)
	{
		return chooseZone(level, x, y, z, preferred, excluded, adena, Map.of());
	}

	/** @param crowd zone id -> other bots hunting there now (Core 07.11b, {@link #CROWD_LEVELS}) */
	public static Zone chooseZone(int level, int x, int y, int z, Set<Integer> preferred, Set<Integer> excluded, long adena, Map<Integer, Integer> crowd)
	{
		return chooseZone(level, x, y, z, preferred, excluded, adena, crowd, 0);
	}

	/**
	 * @param aggroLevels Core 17.11 (user quiz): a party without a healer - a zone full of aggressive monsters counts this many levels of
	 *            mismatch worse (aggroShare 1.0 = all of them)
	 */
	public static Zone chooseZone(int level, int x, int y, int z, Set<Integer> preferred, Set<Integer> excluded, long adena, Map<Integer, Integer> crowd, double aggroLevels)
	{
		return chooseZone(level, x, y, z, preferred, excluded, adena, crowd, aggroLevels, 0);
	}

	/**
	 * @param minMedian ADR-0075 (owner quiz 16.12): zones whose typical monster (the median) is below this level are not chosen at all
	 *            (AiHunt.zoneFloor: their monsters give no exp); 0 - no floor
	 */
	public static Zone chooseZone(int level, int x, int y, int z, Set<Integer> preferred, Set<Integer> excluded, long adena, Map<Integer, Integer> crowd, double aggroLevels, int minMedian)
	{
		return chooseZone(level, x, y, z, preferred, excluded, adena, crowd, aggroLevels, minMedian, AiPopular.Call.NONE);
	}

	/**
	 * @param call ADR-0109 (user 24.12): the popular places and the fat zones ({@link AiPopular#call}); a zone that pulls is counted without
	 *            the crowd penalty and only while it calls the level ({@link AiPopular#calls}); below 0 - a full place, levels added
	 */
	static Zone chooseZone(int level, int x, int y, int z, Set<Integer> preferred, Set<Integer> excluded, long adena, Map<Integer, Integer> crowd, double aggroLevels, int minMedian, AiPopular.Call call)
	{
		return chooseZone(level, x, y, z, preferred, excluded, adena, crowd, aggroLevels, minMedian, minMedian, call);
	}

	/**
	 * @param listMedian user of the copy 25.12 ("as we planned in our own changes"): the floor for a zone of the lists - a popular place, a fat zone,
	 *            a place of x2-x4 monsters the hunter wants; a party goes there by the floor of a lone bot, not by the one of ADR-0108
	 */
	static Zone chooseZone(int level, int x, int y, int z, Set<Integer> preferred, Set<Integer> excluded, long adena, Map<Integer, Integer> crowd, double aggroLevels, int minMedian, int listMedian, AiPopular.Call call)
	{
		final Field from = field(x, y, z, level);
		final AiJourney.Reach reach = AiJourney.reach(from, AiJourney.budget(adena), null);
		Zone best = null;
		double bestScore = Double.MAX_VALUE;
		for (Zone zone : AiData.getZones())
		{
			if (excluded.contains(zone.id()) || (zone.lvlMin() > (level + 4)) || ((zone.lvlMedian() < minMedian) && ((zone.lvlMedian() < listMedian) || !(AiPopular.listed(zone.id()) || ((call.who() != null) && (AiFatMobs.want(call.who(), zone.id(), level) != null))))) || (AiData.dungeonOf(zone.id()) != null))
			{
				continue; // Avoided, or too dangerous; ADR-0075 (owner quiz 16.12): or below the floor; Core 19.11b: a Seven Signs dungeon is entered only through its guide (AiSigns).
			}
			// Prefer monsters above the bot's level (better exp; Owner 10.12 - two levels, was one), avoid far mismatches; cheap check before the ways.
			final Double place = call.pull().get(zone.id());
			final Double pulled = (place != null) && ((place < 0) || AiPopular.calls(zone, level)) ? place : null; // A full place pushes everybody away, one with room calls only its level.
			final AiFatMobs.Want fat = (call.who() == null) || ((pulled != null) && (pulled < 0)) || !AiFatMobs.free(call.who(), zone.id(), crowd.getOrDefault(zone.id(), 0)) ? null : AiFatMobs.want(call.who(), zone.id(), level); // ADR-0116: melee fighters look for x2-x4 monsters, a few levels lower too; a full place is not liked.
			final double crowded = pulled != null ? -pulled : Math.max(0, crowd.getOrDefault(zone.id(), 0) - (fat == null ? CROWD_FREE : AiFatMobs.room(fat)) + 1) * CROWD_LEVELS;
			final double byLevel = fat == null ? levelMismatch(zone.lvlMedian(), level) + call.taste().getOrDefault(zone.id(), 0.0) : AiFatMobs.mismatch(fat, call.who(), level, zone.aggroShare());
			final double levelMismatch = byLevel + crowded + (zone.aggroShare() * aggroLevels);
			if (levelMismatch >= bestScore)
			{
				continue;
			}
			final double way = bestWay(reach, zone).cost();
			if (way > MAX_WAY)
			{
				continue;
			}
			double score = levelMismatch + (way * DISTANCE_WEIGHT) - (preferred.contains(zone.id()) ? 2 : 0);
			if (level < 20)
			{
				score += zone.aggroShare() * 3; // Newbies avoid aggressive areas.
			}
			if (score < bestScore)
			{
				bestScore = score;
				best = zone;
			}
		}
		return best;
	}

	/**
	 * R4-fix P3: no zone fits the level (30.10 log: Jorka Lv 11 stood 18 min on an empty "fallback" spot). The nearest zone whose
	 * monsters are below the bot's level - an easier hunt is better than none. Walking only (the bot may have no adena).
	 * @return the zone, or {@code null} (no zone at all can be walked to)
	 */
	public static Zone easierZone(int level, int x, int y, int z, Set<Integer> excluded)
	{
		return easierZone(level, x, y, z, excluded, false);
	}

	/**
	 * @param anyDistance N1: from a town (the last resort before an empty spot) a long walk is better than standing - no limit
	 *            (31.10: Rusos Lv 24 in Aden with 169 adena found no zone within 180 000 and stood 10 h)
	 */
	public static Zone easierZone(int level, int x, int y, int z, Set<Integer> excluded, boolean anyDistance)
	{
		return easierZone(level, x, y, z, excluded, anyDistance, 0);
	}

	/** @param minMedian ADR-0075 (owner quiz 16.12): the floor of the zone's median as in {@link #chooseZone}; 0 - no floor */
	public static Zone easierZone(int level, int x, int y, int z, Set<Integer> excluded, boolean anyDistance, int minMedian)
	{
		return easierZone(level, x, y, z, excluded, anyDistance, minMedian, true);
	}

	/** @param teleports ADR-0109: {@code false} - no gatekeeper takes the bot now, not even the free ones between towns */
	static Zone easierZone(int level, int x, int y, int z, Set<Integer> excluded, boolean anyDistance, int minMedian, boolean teleports)
	{
		final Field from = field(x, y, z, level);
		final AiJourney.Reach walking = AiJourney.reach(from, AiJourney.budget(teleports ? 0 : AiJourney.NO_TELEPORT), null);
		Zone best = null;
		double bestCost = anyDistance ? (Double.MAX_VALUE / 4) : (MAX_WAY * 3.0);
		for (Zone zone : AiData.getZones())
		{
			if (excluded.contains(zone.id()) || (zone.lvlMin() > level) || (zone.lvlMedian() > level) || (zone.lvlMedian() < minMedian) || (zone.spots().length == 0) || (AiData.dungeonOf(zone.id()) != null))
			{
				continue;
			}
			// Not far below the level either: grey monsters give nothing (-8 levels at most).
			final double cost = bestWay(walking, zone).cost() + (Math.max(0, level - 8 - zone.lvlMax()) * 4000.0);
			if (cost < bestCost)
			{
				bestCost = cost;
				best = zone;
			}
		}
		return best;
	}

	/**
	 * Adena a bot keeps for the road before it buys supplies (R1, "money for the road first"): the gatekeeper fee of the way the
	 * bot would take with its adena from the town it shops in (nearest to (x, y)) to the best zone for its level, plus
	 * {@value #TRAVEL_RESERVE}. 29.10 log: Jorka spent 6712 of 6715 adena on soulshots in Orc Town and then could not pay 960 for
	 * the teleport down to its monsters.
	 */
	public static int travelReserve(int level, int x, int y, long adena)
	{
		final int t = nearestTownAnyDistance(x, y);
		if (t < 0)
		{
			return TRAVEL_RESERVE;
		}
		// ADR-0091 (profiles 20.12 and 21.12: 5-10 % of the server's CPU): a pure function of the town, the level, the adena and the walking
		// costs. Above RESERVE_RICH no chain of gatekeepers is out of the budget - one answer for every such bot of the level.
		final int stamp = COSTS_STAMP.get();
		final ReserveKey key = new ReserveKey(t, level, Math.min(adena, RESERVE_RICH));
		final Reserve known = RESERVES.get(key);
		if ((known != null) && (known.stamp() == stamp))
		{
			return known.adena();
		}
		final int reserve = countReserve(t, level, key.adena());
		RESERVES.put(key, new Reserve(stamp, reserve));
		return reserve;
	}

	/** ADR-0091: every fee of a gatekeeper is at most a few thousands (kb\teleports.json), a journey has a handful of them. */
	static final long RESERVE_RICH = 200_000;
	private static final int RESERVE_CACHE = 4096;

	private record ReserveKey(int town, int level, long adena)
	{
	}

	private record Reserve(int stamp, int adena)
	{
	}

	private static final Map<ReserveKey, Reserve> RESERVES = Collections.synchronizedMap(lru(RESERVE_CACHE));

	static int countReserve(int t, int level, long adena)
	{
		final AiData.Town town = AiData.getTowns().get(t);
		final Zone zone = chooseZone(level, town.x(), town.y(), town.z(), Set.of(), Set.of(), adena);
		if (zone == null)
		{
			return TRAVEL_RESERVE;
		}
		final Way way = bestWay(field(town.x(), town.y(), town.z(), level), zone, adena);
		return way.fee() + TRAVEL_RESERVE;
	}

	// ---------------------------------------------------------------- towns (kb\travel.json)

	/**
	 * Cheapest gatekeeper route between town nodes (Dijkstra over kb\travel.json).
	 * @return hops to take in order (empty if already there), or {@code null} if unreachable
	 */
	public static List<AiData.Hop> route(int from, int to)
	{
		final List<AiData.Town> towns = AiData.getTowns();
		if ((from < 0) || (to < 0) || (from >= towns.size()) || (to >= towns.size()))
		{
			return null;
		}
		final long[] cost = new long[towns.size()];
		final AiData.Hop[] via = new AiData.Hop[towns.size()];
		final int[] prev = new int[towns.size()];
		Arrays.fill(cost, Long.MAX_VALUE);
		cost[from] = 0;
		final PriorityQueue<long[]> pq = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));
		pq.add(new long[]
		{
			0,
			from
		});
		while (!pq.isEmpty())
		{
			final long[] cur = pq.poll();
			final int u = (int) cur[1];
			if (cur[0] > cost[u])
			{
				continue;
			}
			for (AiData.Hop h : towns.get(u).hops())
			{
				if ((h.to() >= 0) && ((cost[u] + h.fee()) < cost[h.to()]))
				{
					cost[h.to()] = cost[u] + h.fee();
					via[h.to()] = h;
					prev[h.to()] = u;
					pq.add(new long[]
					{
						cost[h.to()],
						h.to()
					});
				}
			}
		}
		if (cost[to] == Long.MAX_VALUE)
		{
			return null;
		}
		final List<AiData.Hop> path = new ArrayList<>();
		for (int v = to; v != from; v = prev[v])
		{
			path.add(0, via[v]);
		}
		return path;
	}

	/** @return index of the town gatekeeper node nearest to (x, y), or -1 if none within 6000 */
	public static int nearestTown(int x, int y)
	{
		final List<AiData.Town> towns = AiData.getTowns();
		int best = -1;
		double bestD = 6000;
		for (int i = 0; i < towns.size(); i++)
		{
			final double d = Math.hypot(towns.get(i).x() - x, towns.get(i).y() - y);
			if (d < bestD)
			{
				bestD = d;
				best = i;
			}
		}
		return best;
	}

	/** @return index of the town gatekeeper node nearest to (x, y) at any distance, or -1 if no towns are known */
	public static int nearestTownAnyDistance(int x, int y)
	{
		final List<AiData.Town> towns = AiData.getTowns();
		int best = -1;
		double bestD = Double.MAX_VALUE;
		for (int i = 0; i < towns.size(); i++)
		{
			final double d = Math.hypot(towns.get(i).x() - x, towns.get(i).y() - y);
			if (d < bestD)
			{
				bestD = d;
				best = i;
			}
		}
		return best;
	}

	/**
	 * R4-fix3: a place name players know for (x, y), for honest words in chat («медведи Kasha Bear (Immortal Plateau)»): the
	 * gatekeeper destination nearest to it (within 15 000), else "near &lt;town&gt;", else "".
	 */
	public static String areaName(int x, int y)
	{
		AiData.Hop best = null;
		double bestD = 15_000;
		for (AiData.Town town : AiData.getTowns())
		{
			for (AiData.Hop hop : town.hops())
			{
				final double d = Math.hypot(hop.x() - x, hop.y() - y);
				if (d < bestD)
				{
					bestD = d;
					best = hop;
				}
			}
		}
		if (best != null)
		{
			return best.name();
		}
		final int town = nearestTownAnyDistance(x, y);
		return town < 0 ? "" : "недалеко от " + AiKb.townName(town);
	}

	/** Town node of Giran's gatekeeper Clarissa (crafters stand on the Giran square). */
	public static int giranTown()
	{
		final List<AiData.Town> towns = AiData.getTowns();
		for (int i = 0; i < towns.size(); i++)
		{
			if (towns.get(i).gk() == 30080)
			{
				return i;
			}
		}
		return -1;
	}
}
