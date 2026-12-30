package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;

/**
 * Offline reachability verifier on the real geodata and KB.
 * Phase 1 - quests: every quest plan is walked as a chain (start NPC, then each step in order). Near pairs (up to AiMove.GEO_GOAL) are
 * searched by AiPath, a failed search is checked against the road graph (does the graph save it); far pairs - the road graph only
 * (AiRoutes.bestWay). A hunt / kill step is reached at any of its spots (up to 4, nearest first), like the bot does.
 * Phase 2 - hunting zones, the way a bot chooses a zone (AiRoutes.chooseZone): a journey from at least one town within the walking limit
 * of a bot (AiRoutes.MAX_WAY); then the road density (a node within AiRoutes.NEAR_WALK of a spot) and the last mile node - nearest spot by AiPath.
 * 11.12 (owner quiz 11.12c): a zone whose best way ends with an NPC entrance (AiJourney Kind.ENTER, a Seven Signs dungeon guide) is
 * VIA_ENTRANCE (not a fail, counted as "viaEntrance"); its last mile is searched by AiPath from the spot inside of the entrance to the
 * nearest zone spot (ZONE_LAST_MILE if none).
 * Phase 3 - the bots' history (data\aibots): dead ends (route_problems.json) - is there a way now (AiPath, then the road graph); traps
 * (learned_routes.json "traps") - the bare geodata around the point (AiPath gets no traps, but the road graph does: AiRoutes.load marks the
 * edges over AiLearned.traps); learned routes - every walked segment of the trail straight by the geodata (GeoEngine.canMoveToTarget); a
 * segment that fails is searched again by AiPath between its ends (the trail is recorded sparsely and the core's walk goes around small
 * obstacles: a way found is a detour, not a break - only no way is BROKEN), in rounds until every route is past its segments; then the last
 * mile to the target. The disputed records (route_disputed.json) are reviewed the same way and never pruned (only the map editor clears them).
 * Writes a JSON report (args[1]), the history review next to it (history_review.json) and a console summary; the last line
 * "REACH DONE pairs=N ok=N fail=N viaEntrance=N history=N/N". With "--prune" (args[2]) the stale history records are removed from route_problems.json and
 * learned_routes.json (backup first in data\aibots\backup_reach) - refused (exit code 2) while the game server is running.
 * Run from server\game (AiData.loadKb reads data/aibots/kb and the road edits from there). args[0] - the geodata folder.
 */
public class ReachTest
{
	/** Straight distance at which a point counts as reached without any search. */
	private static final int SAME_PLACE = 150;
	/** AiMove.GEO_GOAL: up to this distance the bot searches the geodata itself. */
	private static final int GEO_GOAL = AiMove.GEO_GOAL;
	/** AiRoutes.NEAR_WALK: farther than this from the graph a bot does not walk off-road. */
	private static final int NEAR_WALK = AiRoutes.NEAR_WALK;
	/** AiRoutes.MAX_WAY (AiRoutes.java, private): a way costing more is farther than a bot agrees to go. */
	private static final double MAX_WAY = 60000;
	/** Arrive distance of the AiPath searches. */
	private static final int ARRIVE = 100;
	/** Spots of a hunt / kill step tried at most. */
	private static final int MAX_SPOTS = 4;
	/** AiPath tickets in flight at once. */
	private static final int IN_FLIGHT = 8;
	/** One ticket gives up after this long (ms). */
	private static final long TICKET_TIMEOUT = 30_000;
	/** Fails written to the JSON report. */
	private static final int JSON_FAILS = 800;
	/** Over-60k ways written to the JSON report (information, not fails). */
	private static final int JSON_FAR = 200;
	/** Id of the temporary zone of a step: negative like the module's own temporary zones (AiHunt), never a real zone's id. */
	private static final int STEP_ZONE_ID = -1;

	static final String OK = "OK";
	static final String GEO_FAIL_GRAPH_SAVES = "GEO_FAIL_GRAPH_SAVES";
	static final String GEO_FAIL_NO_WAY = "GEO_FAIL_NO_WAY";
	static final String GEO_TIMEOUT = "GEO_TIMEOUT";
	/** AiPath.request answered null for a pair within its span: no geodata at one of the ends. */
	static final String GEO_NO_DATA = "GEO_NO_DATA";
	static final String NO_GRAPH_WAY = "NO_GRAPH_WAY";
	static final String WAY_OVER_60K = "WAY_OVER_60K";
	static final String ZONE_NO_GRAPH_WAY = "ZONE_NO_GRAPH_WAY";
	static final String ZONE_NO_NODE = "ZONE_NO_NODE";
	static final String ZONE_LAST_MILE = "ZONE_LAST_MILE";
	/** 11.12 (owner quiz 11.12c): the zone's best way ends with an NPC entrance (AiJourney Kind.ENTER) - entered, not walked; not a fail. */
	static final String VIA_ENTRANCE = "VIA_ENTRANCE";
	/** TOTALS key of the {@link #VIA_ENTRANCE} zones. */
	private static final String VIA_KEY = "viaEntrance";
	/** An exception thrown by the module code for this pair (the harness goes on). */
	static final String ERROR = "ERROR";

	/** Phase 3: a dead end whose goal AiPath reaches now. */
	static final String STALE = "STALE";
	/** Phase 3: a dead end with no straight walk, but a road graph way (near: within MAX_WAY; far: any). */
	static final String STALE_ROAD = "STALE_ROAD";
	/** Phase 3: the record stands (no way / the trap is shut in by the geodata). */
	static final String REAL = "REAL";
	/** Phase 3: a trap the geodata lets out in at least {@value #TRAP_OPEN} of {@value #TRAP_DIRECTIONS} directions. */
	static final String ESCAPABLE = "ESCAPABLE";
	/** Phase 3: a learned route with a walked segment the geodata does not let through - neither straight nor by an AiPath search. */
	static final String BROKEN = "BROKEN";
	/** Phase 3: a learned route whose last point does not lead to its target. */
	static final String BROKEN_LAST_MILE = "BROKEN_LAST_MILE";
	/** Phase 3: a record that could not be checked (malformed, no geodata, no answer); never pruned. */
	static final String UNCHECKED = "UNCHECKED";
	/** Phase 3 AiPath answers. */
	static final String FOUND = "FOUND";
	static final String NOT_FOUND = "NOT_FOUND";

	private static final Path PROBLEMS_FILE = Path.of("data", "aibots", "route_problems.json");
	private static final Path ROUTES_FILE = Path.of("data", "aibots", "learned_routes.json");
	private static final Path DISPUTED_FILE = Path.of("data", "aibots", "route_disputed.json");
	private static final Path BACKUP_DIR = Path.of("data", "aibots", "backup_reach");
	/**
	 * The game port: server\game\config\Server.ini "GameserverPort = 7777" (11.12). A literal - the config folder is not read here; with another
	 * port in the config the running-server check does not see the server.
	 */
	private static final int GAME_PORT = 7777;
	/** Connect timeout of the running-server check (ms). */
	private static final int PORT_TIMEOUT = 1000;
	/** A trap is tried this far out (game units) in every direction. */
	private static final int TRAP_STEP = 600;
	private static final int TRAP_DIRECTIONS = 8;
	/** Open directions from which a trap is escapable. */
	private static final int TRAP_OPEN = 6;
	/** AiLearned.JUMP (private): a trail gap longer than this is a teleport, not walked - not checked by the geodata. */
	private static final int TELEPORT_JUMP = 1500;
	/** Examples printed per verdict. */
	private static final int EXAMPLES = 10;
	private static final double DAY_MS = 86_400_000.0;

	/** Phase 3: one AiPath search of a pair (a dead end, the last mile of a route), answered by {@link #runProbes}. */
	static final class Probe
	{
		final int[] from;
		final int[] to;
		AiPath.Ticket ticket;
		long started;
		/** FOUND, NOT_FOUND, GEO_NO_DATA, GEO_TIMEOUT or ERROR; {@code null} until answered. */
		String result;
		String why = "";

		Probe(int[] from, int[] to)
		{
			this.from = from;
			this.to = to;
		}
	}

	/** Phase 3: one reviewed record of the bots' history (a dead end, a trap or a learned route). */
	static final class Rec
	{
		/** "learned" (route_problems.json / learned_routes.json) or "disputed" (route_disputed.json). */
		final String source;
		final int index;
		/** The parsed element of the file (pruned by identity). */
		final Object raw;
		/** Dead end - the goal; trap - the point; route - the target. */
		int[] at;
		/** Dead end - where the bot walked from. */
		int[] from;
		double d = -1;
		double ageDays = -1;
		String verdict;
		String why = "";
		double cost = -1;
		/** Trap: open directions. */
		int open = -1;
		/** Route: points, walked segments checked, teleport jumps skipped, the first broken segment (-1 none), the last mile. */
		int points;
		int checked;
		int jumps;
		int brokenAt = -1;
		int lastMile = -1;
		/** Route: segments the straight check fails but AiPath walks around (a detour, not a break). */
		int detours;
		/** Route: the segment whose AiPath search is {@link #probe} (-1 - the probe, if any, is the last mile). */
		int segAt = -1;
		/** Route: the trail points (with at least 2 points; {@code null} - not a route or too short). */
		List<int[]> trail;
		Probe probe;

		Rec(String source, int index, Object raw)
		{
			this.source = source;
			this.index = index;
			this.raw = raw;
		}
	}

	/** A history file as read: its text ({@code null} - missing) and the parsed root ({@code null} - missing or unreadable). */
	record Source(Path file, String text, Object root)
	{
	}

	/** One checked pair: a quest leg (QUEST, may have several target spots) or a zone check (ZONE). */
	static final class Check
	{
		final String kind;
		final int id;
		final String name;
		final int cond;
		final String title;
		final int[] from;
		/** Targets in the order tried (a talk step and a zone - one). */
		final List<int[]> targets;
		/** The quest chain this leg belongs to, {@code null} for a zone. */
		final Walk walk;
		int[] to;
		double d;
		int index;
		final List<String> tries = new ArrayList<>();
		final List<String> whys = new ArrayList<>();
		AiPath.Ticket ticket;
		long started;
		String reason = OK;
		String why = "";
		double cost = -1;
		/** Zone checks: the distance of the nearest road node (ZONE_NO_NODE / last mile). */
		int nodeDist = -1;
		/** ZONE_NO_GRAPH_WAY: the gatekeeper id of the best town, -1 if none. */
		int townGk = -1;

		Check(String kind, int id, String name, int cond, String title, int[] from, List<int[]> targets, Walk walk)
		{
			this.kind = kind;
			this.id = id;
			this.name = name == null ? "" : name;
			this.cond = cond;
			this.title = title == null ? "" : title;
			this.from = from;
			this.targets = targets;
			this.walk = walk;
			aim(0);
		}

		void aim(int i)
		{
			to = targets.get(i);
			d = Math.hypot(to[0] - from[0], to[1] - from[1]);
		}

		boolean zone()
		{
			return "ZONE".equals(kind);
		}

		String region()
		{
			return ((to[0] >> 15) + 20) + "_" + ((to[1] >> 15) + 18);
		}

		String label()
		{
			return zone() ? "zone " + id + " " + name : "quest " + id + " " + name + " c" + cond;
		}

		String who()
		{
			return zone() ? "reach z" + id : "reach q" + id + " c" + cond;
		}
	}

	/** A quest plan walked step by step: the next leg starts where the last one was reached. */
	static final class Walk
	{
		final AiQuestPlan.Plan plan;
		int step;
		int[] prev;

		Walk(AiQuestPlan.Plan plan)
		{
			this.plan = plan;
			prev = point(plan.startXyz());
		}
	}

	/** Checks handed to the AiPath runner one at a time; {@code null} - none ready now. */
	interface Feed
	{
		Check next();

		void finished(Check c, int[] reached);
	}

	private static final Map<String, Integer> TOTALS = new LinkedHashMap<>();
	private static final List<Check> FAILS = new ArrayList<>();
	private static final List<Check> FAR = new ArrayList<>();
	private static final List<Rec> PROBLEMS = new ArrayList<>();
	private static final List<Rec> TRAPS = new ArrayList<>();
	private static final List<Rec> ROUTES = new ArrayList<>();
	private static final List<Rec> D_PROBLEMS = new ArrayList<>();
	private static final List<Rec> D_TRAPS = new ArrayList<>();
	private static Source _problemsSrc;
	private static Source _routesSrc;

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
			System.out.println("REACH FAILED: " + e);
		}
		finally
		{
			System.out.flush();
			System.exit(code);
		}
	}

	private static int run(String[] args) throws Exception
	{
		if (args.length < 2)
		{
			System.out.println("usage: ReachTest <geodata folder> <report.json> [--prune]");
			return 1;
		}
		boolean prune = false;
		for (int i = 2; i < args.length; i++)
		{
			if ("--prune".equals(args[i]))
			{
				prune = true;
			}
			else
			{
				System.out.println("unknown argument: " + args[i]);
				return 1;
			}
		}
		if (prune && serverRunning())
		{
			refuseRunning();
			return 2; // Before any work: the history files are not touched.
		}
		final long begin = System.currentTimeMillis();
		for (String key : List.of("pairs", "ok", "questPairs", "zoneWayChecks", "zoneMileChecks", "quests", "zones", "towns", "skippedSteps", "spotRetries", GEO_FAIL_GRAPH_SAVES, GEO_FAIL_NO_WAY, GEO_TIMEOUT, GEO_NO_DATA, NO_GRAPH_WAY, WAY_OVER_60K, ZONE_NO_GRAPH_WAY, ZONE_NO_NODE, ZONE_LAST_MILE, VIA_KEY, ERROR))
		{
			TOTALS.put(key, 0);
		}

		GeoEngineConfig.GEODATA_PATH = Path.of(args[0]);
		GeoEngineConfig.PATHFINDING = 2;
		GeoEngineConfig.PATHFIND_BUFFERS = "100x6;128x6;192x6;256x4;320x4;384x4;500x2";
		ServerConfig.DATAPACK_ROOT = Files.createTempDirectory("dp").toFile();
		ServerConfig.DATAPACK_ROOT.deleteOnExit(); // empty: no doors, nothing is written into it
		GeoEngine.getInstance();
		System.out.println("geodata loaded in " + seconds(begin) + " s");

		AiData.loadKb();
		final List<AiData.Zone> zones = AiData.getZones();
		final List<AiData.Town> towns = AiData.getTowns();
		final AiRoutes.Node[] nodes = AiRoutes.nodes();
		System.out.println("kb: quest plans " + AiQuestPlan.all().size() + ", zones " + zones.size() + ", towns " + towns.size() + ", road nodes " + nodes.length);

		// Phase 1: quests.
		final Deque<Walk> ready = new ArrayDeque<>();
		for (AiQuestPlan.Plan plan : AiQuestPlan.all())
		{
			add("quests");
			ready.add(new Walk(plan));
		}
		runGeo(new Feed()
		{
			@Override
			public Check next()
			{
				while (!ready.isEmpty())
				{
					final Check c = nextLeg(ready.peekFirst());
					if (c != null)
					{
						ready.pollFirst();
						return c;
					}
					ready.pollFirst(); // The plan has no more steps.
				}
				return null;
			}

			@Override
			public void finished(Check c, int[] reached)
			{
				c.walk.prev = reached;
				ready.addLast(c.walk);
			}
		});
		System.out.println("quest checks done in " + seconds(begin) + " s");

		// Phase 2a: a journey from a town to every zone (AiRoutes.chooseZone: AiJourney.reach once per start, bestWay(reach, zone) per zone).
		if (towns.isEmpty())
		{
			throw new IllegalStateException("no towns in the KB (travel.json): the zones cannot be checked");
		}
		final List<AiJourney.Reach> reaches = new ArrayList<>(towns.size());
		for (AiData.Town t : towns)
		{
			add("towns");
			reaches.add(AiJourney.reach(AiRoutes.field(t.x(), t.y(), t.z()), AiJourney.budget(Integer.MAX_VALUE), null));
		}
		System.out.println("town fields done in " + seconds(begin) + " s");
		final Map<Integer, int[]> viaEntrance = new LinkedHashMap<>();
		for (AiData.Zone zone : zones)
		{
			add("zones");
			add("zoneWayChecks");
			add("pairs");
			final int[] centre =
			{
				zone.x(),
				zone.y(),
				zone.z()
			};
			double bestCost = Double.MAX_VALUE;
			int bestTown = -1;
			AiJourney.Plan bestPlan = null;
			String error = null;
			for (int i = 0; i < towns.size(); i++)
			{
				try
				{
					final AiRoutes.Way way = AiRoutes.bestWay(reaches.get(i), zone);
					if (way.plan().exists() && (way.plan().cost() < bestCost))
					{
						bestCost = way.plan().cost();
						bestTown = i;
						bestPlan = way.plan();
					}
				}
				catch (RuntimeException e)
				{
					error = String.valueOf(e);
				}
			}
			final AiJourney.Leg last = (bestPlan == null) || bestPlan.legs().isEmpty() ? null : bestPlan.legs().get(bestPlan.legs().size() - 1);
			if ((bestTown >= 0) && (bestCost <= MAX_WAY) && (last != null) && (last.kind() == AiJourney.Kind.ENTER))
			{
				add(VIA_KEY); // 11.12: entered at an NPC - the last mile from the spot inside (phase 2b).
				viaEntrance.put(zone.id(), new int[]
				{
					last.dest().x(),
					last.dest().y(),
					last.dest().z()
				});
				continue;
			}
			if ((bestTown >= 0) && (bestCost <= MAX_WAY))
			{
				add("ok");
				continue;
			}
			final AiData.Town from = towns.get(bestTown >= 0 ? bestTown : 0);
			final Check c = new Check("ZONE", zone.id(), zone.name(), -1, "", new int[]
			{
				from.x(),
				from.y(),
				from.z()
			}, List.of(centre), null);
			final String dungeon = AiData.dungeonOf(zone.id());
			if (bestTown >= 0)
			{
				c.cost = bestCost;
				c.townGk = from.gk();
				c.why = "best town gk " + from.gk() + ", cost " + (long) bestCost + " > " + (long) MAX_WAY;
			}
			else
			{
				c.why = "no way from any of " + towns.size() + " towns" + (error == null ? "" : "; " + error);
			}
			if (dungeon != null)
			{
				c.why = c.why + "; seven signs dungeon " + dungeon + " (entered through its guide)";
			}
			fail(c, ((error != null) && (bestTown < 0)) ? ERROR : ZONE_NO_GRAPH_WAY);
		}
		System.out.println("zone ways done in " + seconds(begin) + " s");

		// Phase 2b: road density and the last mile to the nearest spot (the centre may be in a rock or water).
		final List<Check> lastMile = new ArrayList<>();
		for (AiData.Zone zone : zones)
		{
			add("zoneMileChecks");
			add("pairs");
			final List<int[]> goals = new ArrayList<>();
			if (zone.spots() != null)
			{
				for (int[] s : zone.spots())
				{
					final int[] p = point(s);
					if (p != null)
					{
						goals.add(p);
					}
				}
			}
			if (goals.isEmpty())
			{
				goals.add(new int[]
				{
					zone.x(),
					zone.y(),
					zone.z()
				});
			}
			final int[] drop = viaEntrance.get(zone.id());
			if (drop != null)
			{
				// 11.12 (owner quiz 11.12c): VIA_ENTRANCE - from the spot inside of the entrance to the nearest zone spot, no road node needed.
				int[] spot = goals.get(0);
				for (int[] g : goals)
				{
					if (Math.hypot(g[0] - drop[0], g[1] - drop[1]) < Math.hypot(spot[0] - drop[0], spot[1] - drop[1]))
					{
						spot = g;
					}
				}
				final Check c = new Check("ZONE", zone.id(), zone.name(), -1, "", drop, List.of(spot), null);
				c.why = "from the entrance's spot inside " + xyz(drop);
				if (c.d > SAME_PLACE)
				{
					lastMile.add(c);
				}
				else
				{
					add("ok");
				}
				continue;
			}
			AiRoutes.Node near = null;
			int[] goal = goals.get(0);
			double nearDist = Double.MAX_VALUE;
			for (int[] g : goals)
			{
				for (AiRoutes.Node n : nodes)
				{
					if (n == null)
					{
						continue;
					}
					final double dist = Math.hypot(n.x() - g[0], n.y() - g[1]);
					if (dist < nearDist)
					{
						nearDist = dist;
						near = n;
						goal = g;
					}
				}
			}
			if (near == null)
			{
				final Check c = new Check("ZONE", zone.id(), zone.name(), -1, "", goal, List.of(goal), null);
				c.why = "no road nodes at all";
				fail(c, ZONE_NO_NODE);
				continue;
			}
			final Check c = new Check("ZONE", zone.id(), zone.name(), -1, "", new int[]
			{
				near.x(),
				near.y(),
				near.z()
			}, List.of(goal), null);
			c.nodeDist = (int) c.d;
			if (c.d > NEAR_WALK)
			{
				c.why = "nearest node " + near.id() + " " + near.kind() + (near.name() == null ? "" : " " + near.name());
				fail(c, ZONE_NO_NODE);
			}
			else if (c.d > SAME_PLACE)
			{
				lastMile.add(c);
			}
			else
			{
				add("ok");
			}
		}
		final Deque<Check> miles = new ArrayDeque<>(lastMile);
		runGeo(new Feed()
		{
			@Override
			public Check next()
			{
				return miles.pollFirst();
			}

			@Override
			public void finished(Check c, int[] reached)
			{
			}
		});
		System.out.println("zone last miles done in " + seconds(begin) + " s");

		final int pairs = TOTALS.get("pairs");
		final int ok = TOTALS.get("ok");
		writeJson(Path.of(args[1]), args[0]);
		printSummary();
		System.out.println("report: " + args[1]);

		// Phase 3: the bots' history.
		reviewHistory();
		System.out.println("history review done in " + seconds(begin) + " s");
		final Path history = Path.of(args[1]).toAbsolutePath().resolveSibling("history_review.json");
		writeHistory(history);
		printHistory();
		System.out.println("history report: " + history);
		int code = pairs > 0 ? 0 : 1;
		if (prune)
		{
			final int pruned = prune();
			if (pruned != 0)
			{
				code = pruned;
			}
		}
		final int all = PROBLEMS.size() + TRAPS.size() + ROUTES.size();
		System.out.println("REACH DONE pairs=" + pairs + " ok=" + ok + " fail=" + FAILS.size() + " viaEntrance=" + TOTALS.get(VIA_KEY) + " history=" + all + "/" + (stale(PROBLEMS, "problems").size() + stale(TRAPS, "traps").size() + stale(ROUTES, "routes").size()));
		return code;
	}

	// ---------------------------------------------------------------- phase 3: the bots' history

	/** Reads the history files and gives every record a verdict (AiPath searches - all at once, {@value #IN_FLIGHT} in flight). */
	private static void reviewHistory() throws InterruptedException
	{
		final long nowMs = System.currentTimeMillis();
		_problemsSrc = readSource(PROBLEMS_FILE);
		_routesSrc = readSource(ROUTES_FILE);
		final Source disputed = readSource(DISPUTED_FILE);
		final List<Probe> probes = new ArrayList<>();
		readProblems("learned", AiData.getList(_problemsSrc.root(), "problems"), PROBLEMS, probes, nowMs);
		readProblems("disputed", AiData.getList(disputed.root(), "problems"), D_PROBLEMS, probes, nowMs);
		final List<?> traps = AiData.getList(_routesSrc.root(), "traps");
		for (int i = 0; i < traps.size(); i++)
		{
			// AiLearned.load: [x, y, z, unix seconds]; at least x, y, z.
			final Object o = traps.get(i);
			final Rec r = new Rec("learned", i, o);
			TRAPS.add(r);
			r.at = xyzList(o);
			if ((o instanceof List<?> l) && (l.size() > 3) && (l.get(3) instanceof Number n))
			{
				r.ageDays = ageOfSeconds(n.doubleValue(), nowMs);
			}
			checkTrap(r);
		}
		final List<?> dTraps = AiData.getList(disputed.root(), "traps");
		for (int i = 0; i < dTraps.size(); i++)
		{
			// AiDisputed: {id, x, y, z, time (unix seconds), bot, why, n, last}.
			final Object o = dTraps.get(i);
			final Rec r = new Rec("disputed", i, o);
			D_TRAPS.add(r);
			r.at = xyzKeys(o);
			r.ageDays = ageOfSeconds(AiData.getDouble(o, "time"), nowMs);
			checkTrap(r);
		}
		final List<?> routes = AiData.getList(_routesSrc.root(), "routes");
		for (int i = 0; i < routes.size(); i++)
		{
			final Object o = routes.get(i);
			final Rec r = new Rec("learned", i, o);
			ROUTES.add(r);
			r.ageDays = ageOfMillis(AiData.getDouble(o, "time"), nowMs); // AiLearned.addRoute: System.currentTimeMillis().
			checkRoute(r, probes);
		}
		System.out.println("history: dead ends " + PROBLEMS.size() + ", traps " + TRAPS.size() + ", learned routes " + ROUTES.size() + "; disputed dead ends " + D_PROBLEMS.size() + ", disputed traps " + D_TRAPS.size() + "; AiPath searches " + probes.size());
		runProbes(probes);
		for (Rec r : PROBLEMS)
		{
			decideProblem(r);
		}
		for (Rec r : D_PROBLEMS)
		{
			decideProblem(r);
		}
		settleSegments(ROUTES);
		for (Rec r : ROUTES)
		{
			decideLastMile(r);
			noteDetours(r);
		}
	}

	private static Source readSource(Path file)
	{
		if (!Files.exists(file))
		{
			System.out.println("history: " + file + " - no file");
			return new Source(file, null, null);
		}
		String text = null;
		try
		{
			text = Files.readString(file, StandardCharsets.UTF_8);
			return new Source(file, text, AiData.parseJson(text));
		}
		catch (Exception e)
		{
			System.out.println("history: cannot read " + file + " - " + e + " (its records are not reviewed and not pruned)");
			return new Source(file, text, null);
		}
	}

	/** Dead ends (AiLearned.reportProblem: x, y, z - the goal, from [x, y, z], time - local date-time text); the near ones get an AiPath search. */
	private static void readProblems(String source, List<?> list, List<Rec> out, List<Probe> probes, long nowMs)
	{
		for (int i = 0; i < list.size(); i++)
		{
			final Object o = list.get(i);
			final Rec r = new Rec(source, i, o);
			out.add(r);
			r.at = xyzKeys(o);
			r.from = xyzList(AiData.get(o, "from"));
			r.ageDays = ageOfText(AiData.getString(o, "time", ""), nowMs);
			if ((r.at == null) || (r.from == null))
			{
				r.verdict = UNCHECKED;
				r.why = "no goal (x, y, z) or no from point";
				continue;
			}
			r.d = Math.hypot(r.at[0] - r.from[0], r.at[1] - r.from[1]);
			if (r.d <= AiPath.MAX_SPAN)
			{
				r.probe = new Probe(r.from, r.at);
				probes.add(r.probe);
			}
		}
	}

	/** A dead end after its search: a way now - STALE; else the road graph (near: within MAX_WAY, far: any way) - STALE_ROAD; else REAL. */
	private static void decideProblem(Rec r)
	{
		if (r.verdict != null)
		{
			return; // Malformed: UNCHECKED already.
		}
		final String geo;
		if (r.probe != null)
		{
			if (FOUND.equals(r.probe.result))
			{
				r.verdict = STALE;
				r.why = "AiPath finds a way" + (r.probe.why.isEmpty() ? "" : " (" + r.probe.why + ")");
				return;
			}
			geo = "AiPath " + r.probe.result + (r.probe.why.isEmpty() ? "" : " (" + r.probe.why + ")") + "; ";
		}
		else
		{
			geo = "farther than " + AiPath.MAX_SPAN + " - the road graph only; ";
		}
		final double cost;
		try
		{
			cost = graphCost(r.from, r.at);
		}
		catch (RuntimeException e)
		{
			r.verdict = UNCHECKED;
			r.why = geo + "graph: " + e;
			return;
		}
		if (cost < Double.MAX_VALUE)
		{
			r.cost = cost;
		}
		final boolean road = r.probe == null ? cost < Double.MAX_VALUE : cost <= MAX_WAY;
		r.verdict = road ? STALE_ROAD : REAL;
		r.why = geo + (cost < Double.MAX_VALUE ? "road graph cost " + (long) cost : "no road graph way");
	}

	/**
	 * A trap by the bare geodata (not AiPath, not the road graph): straight walks of {@value #TRAP_STEP} in {@value #TRAP_DIRECTIONS}
	 * directions; {@value #TRAP_OPEN} or more open - ESCAPABLE, else REAL. No geodata at the point - UNCHECKED.
	 */
	private static void checkTrap(Rec r)
	{
		if (r.at == null)
		{
			r.verdict = UNCHECKED;
			r.why = "no point (x, y, z)";
			return;
		}
		final GeoEngine geo = GeoEngine.getInstance();
		final int x = r.at[0];
		final int y = r.at[1];
		final int z = r.at[2];
		if (!geo.hasGeo(x, y))
		{
			r.verdict = UNCHECKED;
			r.why = "no geodata at the point";
			return;
		}
		int open = 0;
		final StringBuilder shut = new StringBuilder();
		for (int k = 0; k < TRAP_DIRECTIONS; k++)
		{
			final double angle = (2 * Math.PI * k) / TRAP_DIRECTIONS;
			final int tx = x + (int) Math.round(TRAP_STEP * Math.cos(angle));
			final int ty = y + (int) Math.round(TRAP_STEP * Math.sin(angle));
			final int tz = geo.hasGeo(tx, ty) ? geo.getHeight(tx, ty, z) : z;
			if (geo.canMoveToTarget(x, y, z, tx, ty, tz, 0))
			{
				open++;
			}
			else
			{
				shut.append(shut.length() == 0 ? "" : ",").append(k * (360 / TRAP_DIRECTIONS));
			}
		}
		r.open = open;
		r.verdict = open >= TRAP_OPEN ? ESCAPABLE : REAL;
		r.why = open + " of " + TRAP_DIRECTIONS + " directions open" + (shut.length() == 0 ? "" : ", shut at " + shut + " deg");
	}

	/**
	 * A learned route: every walked segment of the trail straight by GeoEngine.canMoveToTarget (gaps over {@value #TELEPORT_JUMP} are
	 * teleports - skipped); a segment that fails is not a break yet - it gets an AiPath search between its ends (the trail is recorded
	 * sparsely, the core's walk goes around small obstacles: a way found is a detour), answered by {@link #runProbes} and settled by
	 * {@link #settleSegments}. Past the segments, the last point farther than {@value #SAME_PLACE} from the target - an AiPath search (up to
	 * AiPath.MAX_SPAN, farther - not checked).
	 */
	private static void checkRoute(Rec r, List<Probe> probes)
	{
		final List<int[]> pts = new ArrayList<>();
		for (Object p : AiData.getList(r.raw, "pts"))
		{
			final int[] xyz = xyzList(p);
			if (xyz != null)
			{
				pts.add(xyz);
			}
		}
		r.points = pts.size();
		r.at = xyzKeys(r.raw);
		if (pts.size() < 2)
		{
			r.verdict = UNCHECKED;
			r.why = "fewer than 2 points (AiLearned.load drops it)";
			return;
		}
		r.trail = pts;
		scanSegments(r, 0, probes);
	}

	/**
	 * Walks the trail segments of a route from segment {@code start} straight by the geodata. The first segment that fails - an AiPath search
	 * of it into {@code probes} ({@link Rec#segAt}, no verdict yet); all segments walkable - the last mile ({@link #checkLastMile}).
	 */
	private static void scanSegments(Rec r, int start, List<Probe> probes)
	{
		final List<int[]> pts = r.trail;
		final GeoEngine geo = GeoEngine.getInstance();
		for (int i = start; i < (pts.size() - 1); i++)
		{
			final int[] a = pts.get(i);
			final int[] b = pts.get(i + 1);
			if (Math.hypot(b[0] - a[0], b[1] - a[1]) > TELEPORT_JUMP)
			{
				r.jumps++;
				continue;
			}
			r.checked++;
			if (!geo.canMoveToTarget(a[0], a[1], a[2], b[0], b[1], b[2], 0))
			{
				r.segAt = i;
				r.probe = new Probe(a, b);
				probes.add(r.probe);
				return;
			}
		}
		r.segAt = -1;
		r.probe = null;
		checkLastMile(r, probes);
	}

	/**
	 * Rounds over the routes whose segment search is answered: a way - a detour, the scan goes on from the next segment (its next failing
	 * segment - a search of the next round); no way - BROKEN; no answer / no geodata - UNCHECKED. Every round either moves a route's
	 * {@link Rec#segAt} forward or gives it a verdict, so the rounds end.
	 */
	private static void settleSegments(List<Rec> routes) throws InterruptedException
	{
		int round = 0;
		while (true)
		{
			final List<Probe> probes = new ArrayList<>();
			boolean any = false;
			for (Rec r : routes)
			{
				if ((r.verdict != null) || (r.segAt < 0))
				{
					continue;
				}
				any = true;
				decideSegment(r, probes);
			}
			if (!any)
			{
				return;
			}
			round++;
			if (!probes.isEmpty())
			{
				System.out.println("history: route segments round " + round + " - AiPath searches " + probes.size());
				runProbes(probes);
			}
		}
	}

	/** A route segment after its AiPath search: a way - a detour and the scan goes on; none - BROKEN; no answer / no geodata - UNCHECKED. */
	private static void decideSegment(Rec r, List<Probe> probes)
	{
		final int i = r.segAt;
		final Probe p = r.probe;
		if (FOUND.equals(p.result))
		{
			r.detours++;
			scanSegments(r, i + 1, probes);
			return;
		}
		final String seg = "segment " + i + " " + xyz(p.from) + " -> " + xyz(p.to);
		final String answer = p.result + (p.why.isEmpty() ? "" : " (" + p.why + ")");
		r.segAt = -1;
		if (NOT_FOUND.equals(p.result))
		{
			r.brokenAt = i;
			r.verdict = BROKEN;
			r.why = seg + " is not walkable (no AiPath way either: " + answer + ")";
		}
		else
		{
			r.verdict = UNCHECKED;
			r.why = seg + " is not walkable straight, AiPath " + answer;
		}
	}

	/** A route past its segments: no target / at the target / too far - OK at once; else an AiPath search of the last mile into {@code probes}. */
	private static void checkLastMile(Rec r, List<Probe> probes)
	{
		final List<int[]> pts = r.trail;
		if (r.at == null)
		{
			r.verdict = OK;
			r.why = "no target (x, y, z): the last mile is not checked";
			return;
		}
		final int[] last = pts.get(pts.size() - 1);
		r.lastMile = (int) Math.hypot(r.at[0] - last[0], r.at[1] - last[1]);
		if (r.lastMile <= SAME_PLACE)
		{
			r.verdict = OK;
			return;
		}
		if (r.lastMile > AiPath.MAX_SPAN)
		{
			r.verdict = OK;
			r.why = "last mile " + r.lastMile + " farther than " + AiPath.MAX_SPAN + " - not checked";
			return;
		}
		r.probe = new Probe(last, r.at);
		probes.add(r.probe);
	}

	/** A route with a last-mile search: a way - OK, none - BROKEN_LAST_MILE, no answer / no geodata - UNCHECKED. */
	private static void decideLastMile(Rec r)
	{
		if (r.verdict != null)
		{
			return;
		}
		final String why = "last mile " + r.lastMile + ": AiPath " + r.probe.result + (r.probe.why.isEmpty() ? "" : " (" + r.probe.why + ")");
		if (FOUND.equals(r.probe.result))
		{
			r.verdict = OK;
		}
		else if (NOT_FOUND.equals(r.probe.result))
		{
			r.verdict = BROKEN_LAST_MILE;
		}
		else
		{
			r.verdict = UNCHECKED;
		}
		r.why = why;
	}

	/** An OK route with detours: the number goes into its why. */
	private static void noteDetours(Rec r)
	{
		if (!OK.equals(r.verdict) || (r.detours == 0))
		{
			return;
		}
		final String note = r.detours + " segment" + (r.detours == 1 ? " needs" : "s need") + " a detour";
		r.why = r.why.isEmpty() ? note : r.why + " (" + note + ")";
	}

	/** AiPath searches of the probes, at most {@value #IN_FLIGHT} in flight, each up to {@value #TICKET_TIMEOUT} ms. */
	private static void runProbes(List<Probe> probes) throws InterruptedException
	{
		final Deque<Probe> waiting = new ArrayDeque<>(probes);
		final List<Probe> flying = new ArrayList<>();
		int done = 0;
		long lastNote = System.currentTimeMillis();
		while (!waiting.isEmpty() || !flying.isEmpty())
		{
			while ((flying.size() < IN_FLIGHT) && !waiting.isEmpty())
			{
				final Probe p = waiting.pollFirst();
				try
				{
					p.ticket = AiPath.request(p.from[0], p.from[1], p.from[2], p.to[0], p.to[1], p.to[2], ARRIVE, 0, List.of(), "reach history");
				}
				catch (RuntimeException e)
				{
					p.result = ERROR;
					p.why = String.valueOf(e);
					done++;
					continue;
				}
				if (p.ticket == null)
				{
					p.result = GEO_NO_DATA;
					p.why = "AiPath.request: no geodata at an end";
					done++;
					continue;
				}
				p.started = System.currentTimeMillis();
				flying.add(p);
			}
			for (int i = flying.size() - 1; i >= 0; i--)
			{
				final Probe p = flying.get(i);
				final AiPath.Ticket t = p.ticket;
				if (t.done)
				{
					p.why = t.why == null ? "" : t.why;
					// Not answered is not "no way": a dropped ticket ("stale"), a failed search ("error ...") and a search that used up its
					// cell budget (Search.find stops at expanded > MAX_EXPAND) are GEO_TIMEOUT - UNCHECKED, never pruned.
					final boolean budget = (t.pts == null) && (t.expanded > AiPath.MAX_EXPAND);
					if (budget)
					{
						p.why = (p.why.isEmpty() ? "" : p.why + "; ") + "search budget of " + AiPath.MAX_EXPAND + " cells used up";
					}
					p.result = t.pts != null ? FOUND : ((p.why.startsWith("stale") || p.why.startsWith("error") || budget) ? GEO_TIMEOUT : NOT_FOUND);
				}
				else if ((System.currentTimeMillis() - p.started) > TICKET_TIMEOUT)
				{
					p.result = GEO_TIMEOUT;
					p.why = "no answer in " + (TICKET_TIMEOUT / 1000) + " s";
				}
				else
				{
					continue;
				}
				p.ticket = null;
				flying.remove(i);
				done++;
			}
			if ((System.currentTimeMillis() - lastNote) > 30_000)
			{
				lastNote = System.currentTimeMillis();
				System.out.println("  history searches done: " + done + ", in flight " + flying.size());
			}
			Thread.sleep(10);
		}
	}

	/** The records -Prune removes: dead ends STALE / STALE_ROAD, traps ESCAPABLE, routes BROKEN / BROKEN_LAST_MILE. */
	private static List<Rec> stale(List<Rec> recs, String kind)
	{
		final List<Rec> out = new ArrayList<>();
		for (Rec r : recs)
		{
			final boolean drop = switch (kind)
			{
				case "problems" -> STALE.equals(r.verdict) || STALE_ROAD.equals(r.verdict);
				case "traps" -> ESCAPABLE.equals(r.verdict);
				default -> BROKEN.equals(r.verdict) || BROKEN_LAST_MILE.equals(r.verdict);
			};
			if (drop)
			{
				out.add(r);
			}
		}
		return out;
	}

	/** @return {@code true} if something listens on 127.0.0.1:{@value #GAME_PORT} (the game server is running) */
	private static boolean serverRunning()
	{
		try (Socket s = new Socket())
		{
			s.connect(new InetSocketAddress("127.0.0.1", GAME_PORT), PORT_TIMEOUT);
			return true;
		}
		catch (IOException e)
		{
			return false;
		}
	}

	private static void refuseRunning()
	{
		System.out.println("PRUNE REFUSED: сервер запущен (порт " + GAME_PORT + " на 127.0.0.1 слушается). Чистка истории ботов - только при выключенном сервере: остановите сервер и запустите снова. Файлы не тронуты.");
	}

	/**
	 * --prune: the stale records out of route_problems.json and learned_routes.json, written the way AiLearned writes them (the parsed root
	 * with its comment and keys, only the lists filtered; AiLlm.toJsonText + AiChronicle.writeAtomic). Backup first; route_disputed.json is
	 * never touched. @return 0 - done, 2 - refused (the server is running, a file changed during the review), 1 - failed
	 */
	@SuppressWarnings("unchecked")
	private static int prune() throws IOException
	{
		System.out.println("=== prune");
		if (serverRunning())
		{
			refuseRunning();
			return 2;
		}
		for (Source s : List.of(_problemsSrc, _routesSrc))
		{
			final String now = Files.exists(s.file()) ? Files.readString(s.file(), StandardCharsets.UTF_8) : null;
			if (!Objects.equals(now, s.text()))
			{
				System.out.println("PRUNE REFUSED: файл " + s.file() + " изменился во время проверки. Файлы не тронуты.");
				return 2;
			}
		}
		final List<Rec> dropProblems = stale(PROBLEMS, "problems");
		final List<Rec> dropTraps = stale(TRAPS, "traps");
		final List<Rec> dropRoutes = stale(ROUTES, "routes");
		final boolean writeProblems = !dropProblems.isEmpty() && (_problemsSrc.root() instanceof Map);
		final boolean writeRoutes = (!dropTraps.isEmpty() || !dropRoutes.isEmpty()) && (_routesSrc.root() instanceof Map);
		if (!writeProblems && !writeRoutes)
		{
			System.out.println("PRUNE: nothing stale - no file written");
			return 0;
		}
		final Path backup = BACKUP_DIR.resolve(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")));
		try
		{
			Files.createDirectories(backup);
			for (Source s : List.of(_problemsSrc, _routesSrc))
			{
				if (Files.exists(s.file()))
				{
					Files.copy(s.file(), backup.resolve(s.file().getFileName()), StandardCopyOption.COPY_ATTRIBUTES);
				}
			}
		}
		catch (IOException e)
		{
			System.out.println("PRUNE FAILED: no backup in " + backup.toAbsolutePath() + " - " + e + "; no file written");
			return 1;
		}
		System.out.println("PRUNE: backup " + backup.toAbsolutePath());
		int code = 0;
		if (writeProblems)
		{
			final Map<String, Object> root = (Map<String, Object>) _problemsSrc.root();
			final List<Object> kept = keep(AiData.getList(root, "problems"), dropProblems);
			root.put("problems", kept);
			code |= writeChecked(_problemsSrc.file(), root, Map.of("problems", kept.size()));
		}
		if (writeRoutes)
		{
			final Map<String, Object> root = (Map<String, Object>) _routesSrc.root();
			final Map<String, Integer> sizes = new LinkedHashMap<>();
			if (!dropRoutes.isEmpty())
			{
				final List<Object> kept = keep(AiData.getList(root, "routes"), dropRoutes);
				root.put("routes", kept);
				sizes.put("routes", kept.size());
			}
			if (!dropTraps.isEmpty())
			{
				final List<Object> kept = keep(AiData.getList(root, "traps"), dropTraps);
				root.put("traps", kept);
				sizes.put("traps", kept.size());
			}
			code |= writeChecked(_routesSrc.file(), root, sizes);
		}
		System.out.println("PRUNE: dead ends removed " + (writeProblems ? dropProblems.size() : 0) + ", left " + (PROBLEMS.size() - (writeProblems ? dropProblems.size() : 0)));
		System.out.println("PRUNE: traps removed " + (writeRoutes ? dropTraps.size() : 0) + ", left " + (TRAPS.size() - (writeRoutes ? dropTraps.size() : 0)) + " (the seed trap of AiLearned comes back at the next load)");
		System.out.println("PRUNE: learned routes removed " + (writeRoutes ? dropRoutes.size() : 0) + ", left " + (ROUTES.size() - (writeRoutes ? dropRoutes.size() : 0)));
		System.out.println("PRUNE: " + DISPUTED_FILE + " not touched (the map editor clears it)");
		if (code != 0)
		{
			System.out.println("PRUNE FAILED: see above; the files as they were - " + backup.toAbsolutePath());
			return 1;
		}
		return 0;
	}

	/** The list without the dropped records (by identity: the same parsed elements). */
	private static List<Object> keep(List<?> list, List<Rec> drop)
	{
		final Set<Object> gone = Collections.newSetFromMap(new IdentityHashMap<>());
		for (Rec r : drop)
		{
			gone.add(r.raw);
		}
		final List<Object> out = new ArrayList<>();
		for (Object o : list)
		{
			if (!gone.contains(o))
			{
				out.add(o);
			}
		}
		return out;
	}

	/** Writes as AiLearned does and reads it back: every list must have the expected size. @return 0 ok, 1 failed */
	private static int writeChecked(Path file, Map<String, Object> root, Map<String, Integer> sizes)
	{
		AiChronicle.writeAtomic(file, AiLlm.toJsonText(root));
		try
		{
			final Object back = AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8));
			for (Map.Entry<String, Integer> e : sizes.entrySet())
			{
				if (AiData.getList(back, e.getKey()).size() != e.getValue())
				{
					System.out.println("PRUNE FAILED: " + file + " \"" + e.getKey() + "\" has " + AiData.getList(back, e.getKey()).size() + " after the write, expected " + e.getValue());
					return 1;
				}
			}
			if (!Objects.equals(AiData.get(back, "comment"), root.get("comment")))
			{
				System.out.println("PRUNE FAILED: " + file + " lost its comment after the write");
				return 1;
			}
		}
		catch (Exception e)
		{
			System.out.println("PRUNE FAILED: " + file + " cannot be read back - " + e);
			return 1;
		}
		System.out.println("PRUNE: written " + file + " " + sizes);
		return 0;
	}

	/** [x, y, z] of a JSON list of at least 3 numbers, else {@code null}. */
	private static int[] xyzList(Object o)
	{
		if ((o instanceof List<?> l) && (l.size() >= 3) && (l.get(0) instanceof Number a) && (l.get(1) instanceof Number b) && (l.get(2) instanceof Number c))
		{
			return new int[]
			{
				a.intValue(),
				b.intValue(),
				c.intValue()
			};
		}
		return null;
	}

	/** [x, y, z] of a JSON object with numbers under "x", "y", "z", else {@code null}. */
	private static int[] xyzKeys(Object o)
	{
		if ((AiData.get(o, "x") instanceof Number a) && (AiData.get(o, "y") instanceof Number b) && (AiData.get(o, "z") instanceof Number c))
		{
			return new int[]
			{
				a.intValue(),
				b.intValue(),
				c.intValue()
			};
		}
		return null;
	}

	private static double ageOfMillis(double ms, long nowMs)
	{
		return ms > 0 ? (nowMs - ms) / DAY_MS : -1;
	}

	private static double ageOfSeconds(double s, long nowMs)
	{
		return s > 0 ? (nowMs - (s * 1000)) / DAY_MS : -1;
	}

	/** Age of a local date-time text (AiLearned.reportProblem: LocalDateTime.now().withNano(0).toString()); -1 if unreadable. */
	private static double ageOfText(String text, long nowMs)
	{
		try
		{
			return (nowMs - LocalDateTime.parse(text).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()) / DAY_MS;
		}
		catch (RuntimeException e)
		{
			return -1;
		}
	}

	private static String days(double d)
	{
		return d < 0 ? "?" : String.format(Locale.ROOT, "%.1f", d);
	}

	private static String regionOf(int[] p)
	{
		return p == null ? "?" : ((p[0] >> 15) + 20) + "_" + ((p[1] >> 15) + 18);
	}

	private static Map<String, Integer> verdicts(List<Rec> recs)
	{
		final Map<String, Integer> out = new LinkedHashMap<>();
		for (Rec r : recs)
		{
			out.merge(r.verdict, 1, Integer::sum);
		}
		return out;
	}

	/** One console line of a record. */
	private static String line(Rec r, String kind)
	{
		final String where = r.at == null ? "?" : xyz(r.at);
		final String text = switch (kind)
		{
			case "problems" -> AiData.getString(r.raw, "bot", "?") + " -> " + AiData.getString(r.raw, "target", "?") + " at " + where + (r.from == null ? "" : " from " + xyz(r.from) + " d=" + (int) r.d);
			case "traps" -> "trap at " + where;
			default -> "route to " + AiData.getString(r.raw, "to", "?") + " (" + AiData.getString(r.raw, "how", "?") + " by " + AiData.getString(r.raw, "by", "?") + ") target " + where + ", " + r.points + " pts";
		};
		return "#" + r.index + " " + text + " region " + regionOf(r.at) + " age " + days(r.ageDays) + " d" + (r.why.isEmpty() ? "" : " (" + r.why + ")");
	}

	private static void printHistory()
	{
		System.out.println("=== history (phase 3)");
		printKind("dead ends (route_problems.json)", PROBLEMS, "problems");
		printKind("traps (learned_routes.json)", TRAPS, "traps");
		printKind("learned routes (learned_routes.json)", ROUTES, "routes");
		printKind("disputed dead ends (route_disputed.json, never pruned)", D_PROBLEMS, "problems");
		printKind("disputed traps (route_disputed.json, never pruned)", D_TRAPS, "traps");
	}

	private static void printKind(String title, List<Rec> recs, String kind)
	{
		System.out.println("  " + title + ": " + recs.size() + " " + verdicts(recs));
		final Map<String, Integer> shown = new LinkedHashMap<>();
		for (Rec r : recs)
		{
			if (OK.equals(r.verdict) || (shown.merge(r.verdict, 1, Integer::sum) > EXAMPLES))
			{
				continue;
			}
			System.out.println("    " + r.verdict + " " + line(r, kind));
		}
	}

	private static void writeHistory(Path out) throws IOException
	{
		final StringBuilder sb = new StringBuilder(1 << 20);
		sb.append("{\"built\":").append(str(OffsetDateTime.now().toString()));
		sb.append(",\"totals\":{\"problems\":");
		totalsJson(sb, PROBLEMS);
		sb.append(",\"traps\":");
		totalsJson(sb, TRAPS);
		sb.append(",\"routes\":");
		totalsJson(sb, ROUTES);
		sb.append(",\"disputedProblems\":");
		totalsJson(sb, D_PROBLEMS);
		sb.append(",\"disputedTraps\":");
		totalsJson(sb, D_TRAPS);
		sb.append(",\"history\":").append(PROBLEMS.size() + TRAPS.size() + ROUTES.size());
		sb.append(",\"stale\":").append(stale(PROBLEMS, "problems").size() + stale(TRAPS, "traps").size() + stale(ROUTES, "routes").size());
		sb.append("},\"problems\":");
		recsJson(sb, PROBLEMS, "problems");
		sb.append(",\"traps\":");
		recsJson(sb, TRAPS, "traps");
		sb.append(",\"routes\":");
		recsJson(sb, ROUTES, "routes");
		sb.append(",\"disputed\":{\"problems\":");
		recsJson(sb, D_PROBLEMS, "problems");
		sb.append(",\"traps\":");
		recsJson(sb, D_TRAPS, "traps");
		sb.append("}}\n");
		final Path dir = out.toAbsolutePath().getParent();
		if (dir != null)
		{
			Files.createDirectories(dir);
		}
		Files.writeString(out, sb.toString(), StandardCharsets.UTF_8);
	}

	private static void totalsJson(StringBuilder sb, List<Rec> recs)
	{
		sb.append("{\"all\":").append(recs.size());
		for (Map.Entry<String, Integer> e : verdicts(recs).entrySet())
		{
			sb.append(',').append(str(e.getKey())).append(':').append(e.getValue());
		}
		sb.append('}');
	}

	private static void recsJson(StringBuilder sb, List<Rec> recs, String kind)
	{
		sb.append('[');
		for (int i = 0; i < recs.size(); i++)
		{
			sb.append(i == 0 ? "\n" : ",\n");
			final Rec r = recs.get(i);
			sb.append("{\"index\":").append(r.index);
			sb.append(",\"source\":").append(str(r.source));
			sb.append(",\"verdict\":").append(str(r.verdict));
			sb.append(",\"why\":").append(str(r.why));
			sb.append(",\"ageDays\":").append(Math.round(r.ageDays * 10) / 10.0);
			if (r.at != null)
			{
				sb.append(",\"at\":{\"x\":").append(r.at[0]).append(",\"y\":").append(r.at[1]).append(",\"z\":").append(r.at[2]).append('}');
			}
			sb.append(",\"region\":").append(str(regionOf(r.at)));
			switch (kind)
			{
				case "problems":
				{
					sb.append(",\"time\":").append(str(AiData.getString(r.raw, "time", "")));
					sb.append(",\"bot\":").append(str(AiData.getString(r.raw, "bot", "")));
					sb.append(",\"target\":").append(str(AiData.getString(r.raw, "target", "")));
					if (r.from != null)
					{
						sb.append(",\"from\":{\"x\":").append(r.from[0]).append(",\"y\":").append(r.from[1]).append(",\"z\":").append(r.from[2]).append('}');
						sb.append(",\"d\":").append((int) r.d);
					}
					if (r.probe != null)
					{
						sb.append(",\"aiPath\":").append(str(String.valueOf(r.probe.result)));
					}
					if (r.cost >= 0)
					{
						sb.append(",\"cost\":").append((long) r.cost);
					}
					break;
				}
				case "traps":
				{
					sb.append(",\"open\":").append(r.open);
					break;
				}
				default:
				{
					sb.append(",\"to\":").append(str(AiData.getString(r.raw, "to", "")));
					sb.append(",\"npc\":").append(AiData.getInt(r.raw, "npc"));
					sb.append(",\"by\":").append(str(AiData.getString(r.raw, "by", "")));
					sb.append(",\"how\":").append(str(AiData.getString(r.raw, "how", "")));
					sb.append(",\"points\":").append(r.points);
					sb.append(",\"checked\":").append(r.checked);
					sb.append(",\"jumps\":").append(r.jumps);
					sb.append(",\"detours\":").append(r.detours);
					sb.append(",\"brokenAt\":").append(r.brokenAt);
					sb.append(",\"lastMile\":").append(r.lastMile);
					break;
				}
			}
			sb.append('}');
		}
		sb.append(']');
	}

	private static long seconds(long since)
	{
		return (System.currentTimeMillis() - since) / 1000;
	}

	/** The next leg of a quest walk ({@code null} - no more steps); steps without a point are skipped. */
	private static Check nextLeg(Walk w)
	{
		final List<AiQuestPlan.Step> steps = w.plan.steps();
		while (w.step < steps.size())
		{
			final AiQuestPlan.Step step = steps.get(w.step++);
			final List<int[]> points = stepPoints(step);
			if (points.isEmpty())
			{
				add("skippedSteps");
				continue;
			}
			if (w.prev == null)
			{
				w.prev = points.get(0); // The chain starts here (no start point).
				continue;
			}
			final int[] a = w.prev;
			final List<int[]> targets = new ArrayList<>(points);
			targets.sort(Comparator.comparingDouble(p -> Math.hypot(p[0] - a[0], p[1] - a[1])));
			add("pairs");
			add("questPairs");
			return new Check("QUEST", w.plan.id(), w.plan.name(), step.cond(), step.title(), a, List.copyOf(targets.subList(0, Math.min(MAX_SPOTS, targets.size()))), w);
		}
		return null;
	}

	/** The points of a quest step: talk - the NPC, hunt / kill - its spots (first = spots[0]); empty - no point (skipped). */
	private static List<int[]> stepPoints(AiQuestPlan.Step step)
	{
		final List<int[]> out = new ArrayList<>();
		final String kind = step.kind();
		if ("talk".equals(kind))
		{
			final int[] p = point(step.xyz());
			if (p != null)
			{
				out.add(p);
			}
		}
		else if (("hunt".equals(kind) || "kill".equals(kind) || "meet".equals(kind)) && (step.spots() != null))
		{
			for (int[] s : step.spots())
			{
				final int[] p = point(s);
				if (p != null)
				{
					out.add(p);
				}
			}
		}
		return out;
	}

	private static int[] point(int[] xyz)
	{
		return (xyz == null) || (xyz.length < 3) ? null : new int[]
		{
			xyz[0],
			xyz[1],
			xyz[2]
		};
	}

	private static AiData.Zone stepZone(int[] b)
	{
		return new AiData.Zone(STEP_ZONE_ID, "step", b[0], b[1], b[2], 100, 1, 80, 40, 0, 0, "", new int[][]
		{
			{
				b[0],
				b[1],
				b[2]
			}
		});
	}

	/** Cost of the cheapest journey from a to the point b on the road graph (Double.MAX_VALUE - none). */
	private static double graphCost(int[] a, int[] b)
	{
		final AiRoutes.Way way = AiRoutes.bestWay(AiRoutes.field(a[0], a[1], a[2]), stepZone(b), Integer.MAX_VALUE);
		return way.plan().exists() ? way.plan().cost() : Double.MAX_VALUE;
	}

	/** One target of a check failed: the next one is tried. */
	private static void missed(Check c, String reason, String why)
	{
		c.tries.add(reason);
		c.whys.add(why == null ? "" : why);
		c.index++;
	}

	/**
	 * Tries the targets of a check from {@code c.index}: same place - reached; quest pair farther than GEO_GOAL - the road graph;
	 * otherwise an AiPath ticket.
	 * @return {@code true} if a ticket is in flight; {@code false} if the check is decided ({@link #decide} was called)
	 */
	private static boolean attempt(Check c)
	{
		while (c.index < c.targets.size())
		{
			c.aim(c.index);
			if (c.d <= SAME_PLACE)
			{
				decide(c, true, OK);
				return false;
			}
			if (!c.zone() && (c.d > GEO_GOAL))
			{
				final double cost;
				try
				{
					cost = graphCost(c.from, c.to);
				}
				catch (RuntimeException e)
				{
					missed(c, ERROR, String.valueOf(e));
					continue;
				}
				if (cost == Double.MAX_VALUE)
				{
					missed(c, NO_GRAPH_WAY, "");
					continue;
				}
				c.cost = cost;
				decide(c, true, cost > MAX_WAY ? WAY_OVER_60K : OK);
				return false;
			}
			final AiPath.Ticket t;
			try
			{
				t = AiPath.request(c.from[0], c.from[1], c.from[2], c.to[0], c.to[1], c.to[2], ARRIVE, 0, List.of(), c.who());
			}
			catch (RuntimeException e)
			{
				missed(c, ERROR, String.valueOf(e));
				continue;
			}
			if (t == null)
			{
				missed(c, GEO_NO_DATA, "AiPath.request: no geodata at an end");
				continue;
			}
			c.ticket = t;
			c.started = System.currentTimeMillis();
			return true;
		}
		decide(c, false, null);
		return false;
	}

	/** A ticket answered: reached, or the miss is classified and the next target tried. */
	private static boolean settle(Check c, AiPath.Ticket t)
	{
		final String why = t.why == null ? "" : t.why;
		if (t.pts != null)
		{
			decide(c, true, OK);
			return false;
		}
		if (why.startsWith("stale"))
		{
			missed(c, GEO_TIMEOUT, why);
		}
		else if (c.zone())
		{
			missed(c, ZONE_LAST_MILE, why);
		}
		else
		{
			double cost;
			try
			{
				cost = graphCost(c.from, c.to);
			}
			catch (RuntimeException e)
			{
				missed(c, ERROR, why + "; graph: " + e);
				return attempt(c);
			}
			if ((c.cost < 0) && (cost < Double.MAX_VALUE))
			{
				c.cost = cost;
			}
			missed(c, cost < Double.MAX_VALUE ? GEO_FAIL_GRAPH_SAVES : GEO_FAIL_NO_WAY, why);
		}
		return attempt(c);
	}

	/** The end of a check: reached (one of its targets) or failed (all tried targets missed; the reason of the first, nearest one). */
	private static void decide(Check c, boolean reached, String reason)
	{
		c.ticket = null;
		if ((c.targets.size() > 1) && (c.index > 0))
		{
			add("spotRetries"); // The first (nearest) spot missed, the others were tried.
		}
		if (reached)
		{
			add("ok");
			if (WAY_OVER_60K.equals(reason))
			{
				c.reason = WAY_OVER_60K;
				add(WAY_OVER_60K);
				FAR.add(c);
			}
			return;
		}
		c.aim(0);
		c.why = String.join(" | ", c.whys);
		fail(c, c.tries.get(0));
	}

	/** Where the next leg of the walk starts: the reached target, or the step's first point when all failed. */
	private static int[] reachedPoint(Check c)
	{
		if (c.index < c.targets.size())
		{
			return c.targets.get(c.index);
		}
		final List<AiQuestPlan.Step> steps = c.walk.plan.steps();
		final List<int[]> points = stepPoints(steps.get(c.walk.step - 1));
		return points.get(0);
	}

	/** AiPath searches, at most {@value #IN_FLIGHT} in flight, each up to {@value #TICKET_TIMEOUT} ms. */
	private static void runGeo(Feed feed) throws InterruptedException
	{
		final List<Check> flying = new ArrayList<>();
		int done = 0;
		long lastNote = System.currentTimeMillis();
		while (true)
		{
			while (flying.size() < IN_FLIGHT)
			{
				final Check c = feed.next();
				if (c == null)
				{
					break;
				}
				if (attempt(c))
				{
					flying.add(c);
				}
				else
				{
					done++;
					feed.finished(c, c.walk == null ? null : reachedPoint(c));
				}
			}
			if (flying.isEmpty())
			{
				return; // Nothing in flight and nothing ready: every walk is finished.
			}
			for (int i = flying.size() - 1; i >= 0; i--)
			{
				final Check c = flying.get(i);
				final AiPath.Ticket t = c.ticket;
				final boolean still;
				if (t.done)
				{
					still = settle(c, t);
				}
				else if ((System.currentTimeMillis() - c.started) > TICKET_TIMEOUT)
				{
					missed(c, GEO_TIMEOUT, "no answer in " + (TICKET_TIMEOUT / 1000) + " s");
					still = attempt(c);
				}
				else
				{
					continue;
				}
				if (!still)
				{
					flying.remove(i);
					done++;
					feed.finished(c, c.walk == null ? null : reachedPoint(c));
				}
			}
			if ((System.currentTimeMillis() - lastNote) > 30_000)
			{
				lastNote = System.currentTimeMillis();
				System.out.println("  checks done: " + done + ", in flight " + flying.size());
			}
			Thread.sleep(10);
		}
	}

	private static void fail(Check c, String reason)
	{
		c.reason = reason;
		add(reason);
		FAILS.add(c);
	}

	private static void add(String key)
	{
		TOTALS.merge(key, 1, Integer::sum);
	}

	private static void printSummary()
	{
		System.out.println("=== totals");
		for (Map.Entry<String, Integer> e : TOTALS.entrySet())
		{
			System.out.println("  " + e.getKey() + " = " + e.getValue());
		}
		final Map<String, List<Check>> byRegion = new LinkedHashMap<>();
		for (Check c : FAILS)
		{
			byRegion.computeIfAbsent(c.region(), k -> new ArrayList<>()).add(c);
		}
		final List<Map.Entry<String, List<Check>>> regions = new ArrayList<>(byRegion.entrySet());
		regions.sort((a, b) -> Integer.compare(b.getValue().size(), a.getValue().size()));
		System.out.println("=== top regions by fails (region - count - example)");
		for (int i = 0; (i < regions.size()) && (i < 15); i++)
		{
			final Check first = regions.get(i).getValue().get(0);
			System.out.println("  " + regions.get(i).getKey() + " - " + regions.get(i).getValue().size() + " - " + first.label() + ": " + first.reason);
		}
		System.out.println("=== first fails");
		for (int i = 0; (i < FAILS.size()) && (i < 30); i++)
		{
			final Check c = FAILS.get(i);
			System.out.println("  " + c.reason + " " + c.label() + (c.title.isEmpty() ? "" : " [" + c.title + "]") + " " + xyz(c.from) + " -> " + xyz(c.to) + " d=" + (int) c.d + (c.tries.size() > 1 ? " tried " + c.tries.size() + " spots" : "") + " region " + c.region() + (c.why.isEmpty() ? "" : " (" + c.why + ")"));
		}
	}

	private static String xyz(int[] p)
	{
		return p[0] + "," + p[1] + "," + p[2];
	}

	private static void writeJson(Path out, String geodata) throws Exception
	{
		final StringBuilder sb = new StringBuilder(1 << 20);
		sb.append("{\"built\":").append(str(OffsetDateTime.now().toString()));
		sb.append(",\"geodata\":").append(str(geodata));
		sb.append(",\"totals\":{");
		boolean first = true;
		for (Map.Entry<String, Integer> e : TOTALS.entrySet())
		{
			sb.append(first ? "" : ",").append(str(e.getKey())).append(':').append(e.getValue());
			first = false;
		}
		sb.append(",\"fail\":").append(FAILS.size());
		sb.append("},\"fails\":[");
		for (int i = 0; (i < FAILS.size()) && (i < JSON_FAILS); i++)
		{
			sb.append(i == 0 ? "\n" : ",\n");
			entry(sb, FAILS.get(i));
		}
		sb.append("],\"over60k\":[");
		for (int i = 0; (i < FAR.size()) && (i < JSON_FAR); i++)
		{
			sb.append(i == 0 ? "\n" : ",\n");
			entry(sb, FAR.get(i));
		}
		sb.append("]}\n");
		final Path dir = out.toAbsolutePath().getParent();
		if (dir != null)
		{
			Files.createDirectories(dir);
		}
		Files.writeString(out, sb.toString(), StandardCharsets.UTF_8);
	}

	private static void entry(StringBuilder sb, Check c)
	{
		sb.append("{\"kind\":").append(str(c.kind));
		sb.append(",\"id\":").append(c.id);
		sb.append(",\"name\":").append(str(c.name));
		if (!c.zone())
		{
			sb.append(",\"cond\":").append(c.cond);
			sb.append(",\"title\":").append(str(c.title));
			sb.append(",\"tried\":").append(Math.max(1, c.tries.size()));
			if (!c.tries.isEmpty())
			{
				sb.append(",\"tries\":").append(str(String.join(",", c.tries)));
			}
		}
		if (c.nodeDist >= 0)
		{
			sb.append(",\"nodeDist\":").append(c.nodeDist);
		}
		if (c.townGk >= 0)
		{
			sb.append(",\"townGk\":").append(c.townGk);
		}
		sb.append(",\"from\":{\"x\":").append(c.from[0]).append(",\"y\":").append(c.from[1]).append(",\"z\":").append(c.from[2]).append('}');
		sb.append(",\"to\":{\"x\":").append(c.to[0]).append(",\"y\":").append(c.to[1]).append(",\"z\":").append(c.to[2]).append('}');
		sb.append(",\"d\":").append((int) c.d);
		sb.append(",\"reason\":").append(str(c.reason));
		sb.append(",\"why\":").append(str(c.why));
		if ((c.cost >= 0) && (c.cost < Double.MAX_VALUE))
		{
			sb.append(",\"cost\":").append((long) c.cost);
		}
		sb.append(",\"region\":").append(str(c.region()));
		sb.append('}');
	}

	private static String str(String s)
	{
		final StringBuilder sb = new StringBuilder(s.length() + 2);
		sb.append('"');
		for (int i = 0; i < s.length(); i++)
		{
			final char ch = s.charAt(i);
			switch (ch)
			{
				case '"':
					sb.append("\\\"");
					break;
				case '\\':
					sb.append("\\\\");
					break;
				case '\n':
					sb.append("\\n");
					break;
				case '\r':
					sb.append("\\r");
					break;
				case '\t':
					sb.append("\\t");
					break;
				default:
					if (ch < 0x20)
					{
						sb.append(String.format("\\u%04x", (int) ch));
					}
					else
					{
						sb.append(ch);
					}
			}
		}
		return sb.append('"').toString();
	}
}
