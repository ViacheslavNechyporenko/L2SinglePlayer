/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Geodata path search without the core's length limit (Core 06.11b, user: "they must always find the way").
 * Part of the bot body: like AiMove it may call the Mobius core (geodata and closed doors only).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.xml.DoorData;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.geodata.Cell;

/**
 * Exact walking paths on the server geodata, from anywhere to anywhere within {@value #MAX_SPAN}.
 * <p>
 * Why (06.11 run, 50 bots x 2.8 h): the core's own path search ({@code PathFinding}, buffers up to 500 cells) stops at ~3500 units
 * and ignores closed doors, the road graph (kb\routes.json) has nodes only at gatekeepers and mob camps, and between them the
 * bots guessed with straight hops and +-165 degree detours. 1 492 "cannot get onto the road", 1 266 "NO WAY", 88 quests given up
 * "no way" - and 7 bots stood up to 85 min inside a closed clan hall door (the core's path went through it, the move check
 * then stopped the bot on the door line, from where no move is accepted any more).
 * <p>
 * How: the A* of the road generator (kb\tools\routegen\RouteGen.java, the same cells, layers and NSWE flags as the game) runs on
 * one background thread: a state is a geodata cell with its layer; N/E/S/W moves where the cell's NSWE flag allows, diagonals
 * when both sides allow; one cell may rise at most {@value #CLIMB} (the move check's limit) and drop at most {@value #MAX_DROP}
 * (jumping off a ledge, dearer than walking); cells next to walls are dearer (paths keep off the walls); cells on or next to a
 * <b>closed door</b> are walls. The cell path is cut into hops of up to {@value #HOP}, each accepted by the core's own
 * {@code GeoEngine#canMoveToTarget} (doors and fences included) - so the core walks every hop straight, without its own search.
 * Results are cached for {@value #CACHE_MS} ms by start and goal (128-unit buckets); E10: so is "no path within the budget" (with
 * the closed doors around the search). E10: {@link #searchNow} - the same search on the caller's thread, no span limit, its own budget.
 */
final class AiPath
{
	private static final Logger LOGGER = Logger.getLogger(AiPath.class.getName());

	/** A request for a goal farther than this (straight) is refused: roads and teleports are for long ways. */
	static final int MAX_SPAN = 14_000;
	/** Expanded cells per search (~ a 12000 x 12000 area of free search, ~0.5 s; directed searches reach much farther). */
	static final int MAX_EXPAND = 600_000;
	/** Longest hop of a found path (the core accepts straight orders up to 3000 without its own search). */
	static final int HOP = 1200;
	private static final int CLIMB = 40; // GeoEngine.HEIGHT_INCREASE_LIMIT
	private static final int CONTINUITY = 16; // GeoEngine.PATH_CONTINUITY_TOLERANCE
	private static final int MAX_DROP = 400;
	private static final double HEURISTIC = 1.25;
	/** A cell centre this close to a closed door is a wall (doors are 2-unit lines in a doorway). */
	private static final int DOOR_CLEARANCE = 30;
	/** A cell centre this close to an avoided point (where the bot got stuck) is a wall for this search. */
	private static final int AVOID_RADIUS = 40;
	/** ADR-0059: a cell centre closer than this to a wall of the map editor ({@link AiWalls}) is a wall. */
	private static final int WALL_CLEARANCE = 24;
	/**
	 * 06.11 22:09 (Iska ran through a camp of skeletons to Peros and died): circles of aggressive monsters (their aggro range) cost
	 * this many extra cells per cell walked inside them (x the danger weight of the monster) - a path goes round a camp when the way
	 * round is shorter than ~{@value #DANGER_COST} cells per cell inside, and still goes through when there is no other way.
	 */
	private static final float DANGER_COST = 3f;
	/** Danger map buckets (world units). */
	private static final int DANGER_BUCKET_SHIFT = 6;
	private static final long CACHE_MS = 10 * 60_000L;
	private static final int CACHE_SIZE = 600;
	private static final long STALE_MS = 20_000; // A request nobody waited for this long is dropped.
	/**
	 * ADR-0136: "no path within the budget" of a search round aggressive monsters is remembered this long: the monsters walk, but a bot
	 * asks the same way again within seconds, and each such search costs 0.6-0.7 s of the two workers.
	 */
	static final long DANGER_FAIL_MS = 60_000;
	/** ADR-0136: a search that is running is waited for this much longer - an answer given up on in its last second is work for nothing. */
	static final long SEARCH_WAIT_MS = 3000;

	/** One search; {@link #done} turns true when {@link #result} is set (null pts = no way within the budget). */
	static final class Ticket
	{
		final int x;
		final int y;
		final int z;
		final int tx;
		final int ty;
		final int tz;
		final int arrive;
		final int instanceId;
		final List<int[]> avoid;
		/** Circles to keep out of: {x, y, radius, weight x 10} (aggressive monsters), may be empty. */
		final List<int[]> danger;
		/** User quiz 25.12: circles no cell of the path may lie in ({@link AiPath#enters}: monsters far above the bot), may be empty. */
		final List<int[]> deadly;
		final String who;
		/** Core 26.11 (sieges): door ids this search walks through as if open (a planned breach), may be empty. */
		final java.util.Set<Integer> pass;
		/** Core 26.11: a planning search - the raw cell line (every 4th cell), no hops checked by the core (doors may be closed). */
		final boolean plan;
		final long created = System.currentTimeMillis();
		/** ADR-0136: when a worker took it, 0 - still in the queue. */
		volatile long started;
		/** ADR-0136: nobody waits for the answer any more ({@link AiPath#cancel}). */
		volatile boolean cancelled;
		volatile boolean done;
		volatile List<int[]> pts;
		volatile int expanded;
		volatile long ms;
		volatile String why = "";
		/** E10: no path because the search ran out of its budget of cells (not: the reachable cells ran out - no way at all). */
		volatile boolean budget;

		Ticket(int x, int y, int z, int tx, int ty, int tz, int arrive, int instanceId, List<int[]> avoid, List<int[]> danger, String who)
		{
			this(x, y, z, tx, ty, tz, arrive, instanceId, avoid, danger, List.of(), who, java.util.Set.of(), false);
		}

		Ticket(int x, int y, int z, int tx, int ty, int tz, int arrive, int instanceId, List<int[]> avoid, List<int[]> danger, List<int[]> deadly, String who, java.util.Set<Integer> pass, boolean plan)
		{
			this.pass = pass == null ? java.util.Set.of() : java.util.Set.copyOf(pass);
			this.plan = plan;
			this.x = x;
			this.y = y;
			this.z = z;
			this.tx = tx;
			this.ty = ty;
			this.tz = tz;
			this.arrive = arrive;
			this.instanceId = instanceId;
			this.avoid = avoid == null ? List.of() : List.copyOf(avoid);
			this.danger = danger == null ? List.of() : List.copyOf(danger);
			this.deadly = deadly == null ? List.of() : List.copyOf(deadly);
			this.who = who;
		}

		/** Path length (straight segments), 0 without a path. */
		double length()
		{
			final List<int[]> p = pts;
			if ((p == null) || p.isEmpty())
			{
				return 0;
			}
			double len = Math.hypot(p.get(0)[0] - x, p.get(0)[1] - y);
			for (int i = 1; i < p.size(); i++)
			{
				len += Math.hypot(p.get(i)[0] - p.get(i - 1)[0], p.get(i)[1] - p.get(i - 1)[1]);
			}
			return len;
		}

		String describe()
		{
			return (pts == null ? "NO PATH" : pts.size() + " hops, length " + (int) length()) + " (" + expanded + " cells, " + ms + " ms" + (why.isEmpty() ? "" : ", " + why) + ")";
		}
	}

	/**
	 * {@code walls} - the {@link AiWalls#stamp} the path was searched with: another one, and the path is not served.
	 * E10: {@code failed} - an answer "no path within the budget" ({@code pts} null), served only while the closed doors around the
	 * search ({@code doors}, {@link #doorStamp}) are the same as when it was searched - an opened / closed door means a new search.
	 */
	private record Cached(List<int[]> pts, long time, int walls, boolean failed, long doors)
	{
	}

	/**
	 * E10: a closed door given as data, for a search without the server's DoorData (the offline tool kb\tools\goalroads): its id, the 4
	 * outline nodes and its height range - a wall for the search like a closed door of the server ({@link #DOOR_CLEARANCE}).
	 */
	record DoorShape(int id, int[] nx, int[] ny, int zMin, int zMax)
	{
	}

	/**
	 * E10: no-go volumes given as data for a batch search ({@link #searchNow}; offline: deep water - a water cuboid of the datapack
	 * from its bottom up to its surface minus the wading depth). A box is {minX, minY, maxX, maxY, zFrom, zTo}; a point is inside when
	 * its x, y are in the box and zFrom &lt;= z &lt; zTo. Indexed by buckets; built once, then only read (by many threads).
	 */
	static final class NoGo
	{
		/** Bucket side 1 &lt;&lt; this (4096 world units). */
		private static final int SHIFT = 12;
		/** A walk is checked every this many units. */
		private static final int STEP = 16;
		private final Map<Long, int[][]> _cells = new java.util.HashMap<>();
		private final int _count;

		NoGo(List<int[]> boxes)
		{
			final Map<Long, List<int[]>> build = new java.util.HashMap<>();
			int count = 0;
			for (int[] b : boxes)
			{
				if ((b == null) || (b.length < 6) || (b[5] <= b[4]))
				{
					continue;
				}
				final int[] box =
				{
					Math.min(b[0], b[2]),
					Math.min(b[1], b[3]),
					Math.max(b[0], b[2]),
					Math.max(b[1], b[3]),
					b[4],
					b[5]
				};
				count++;
				for (int bx = box[0] >> SHIFT; bx <= (box[2] >> SHIFT); bx++)
				{
					for (int by = box[1] >> SHIFT; by <= (box[3] >> SHIFT); by++)
					{
						build.computeIfAbsent(bucket(bx, by), k -> new ArrayList<>(2)).add(box);
					}
				}
			}
			build.forEach((k, v) -> _cells.put(k, v.toArray(new int[0][])));
			_count = count;
		}

		private static long bucket(int bx, int by)
		{
			return ((long) bx << 32) | (by & 0xFFFFFFFFL);
		}

		boolean isEmpty()
		{
			return _count == 0;
		}

		/** Boxes kept (those with a height range). */
		int count()
		{
			return _count;
		}

		boolean inside(int x, int y, int z)
		{
			final int[][] list = _cells.get(bucket(x >> SHIFT, y >> SHIFT));
			if (list == null)
			{
				return false;
			}
			for (int[] b : list)
			{
				if ((x >= b[0]) && (x <= b[2]) && (y >= b[1]) && (y <= b[3]) && (z >= b[4]) && (z < b[5]))
				{
					return true;
				}
			}
			return false;
		}

		/** The first point of the straight walk x, y, z -> tx, ty, tz (every {@value #STEP} units, on the ground) inside a box, or {@code null}. */
		int[] on(int x, int y, int z, int tx, int ty, int tz)
		{
			if (_count == 0)
			{
				return null;
			}
			final GeoEngine geo = GeoEngine.getInstance();
			final double len = Math.hypot(tx - x, ty - y);
			final int n = Math.max(1, (int) (len / STEP));
			for (int k = 0; k <= n; k++)
			{
				final int px = x + (int) (((tx - x) * (long) k) / n);
				final int py = y + (int) (((ty - y) * (long) k) / n);
				final int pz = z + (int) (((tz - z) * (long) k) / n);
				final int gz = geo.hasGeo(px, py) ? geo.getHeight(px, py, pz) : pz;
				if (inside(px, py, gz))
				{
					return new int[]
					{
						px,
						py,
						gz
					};
				}
			}
			return null;
		}
	}

	/** E10: the search box of the closed doors - start..goal plus this on every side. */
	private static final int DOOR_MARGIN = 6000;
	/** E10: a hop passing a door shape's outline closer than this crosses the door (a door is a 2-unit line in a doorway). */
	private static final int SHAPE_CROSS = 4;
	/** E10: the batch searches ({@link #searchNow}) - one search per calling thread, never the workers' own. */
	private static final ThreadLocal<Search> BATCH = ThreadLocal.withInitial(Search::new);

	private static final LinkedBlockingDeque<Ticket> QUEUE = new LinkedBlockingDeque<>();
	private static final Map<String, Cached> CACHE = Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest)
		{
			return size() > CACHE_SIZE;
		}
	});
	private static final int WORKERS = 2;
	private static final Thread[] _workers = new Thread[WORKERS];
	private static final java.util.concurrent.atomic.AtomicLong _searches = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _found = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _totalMs = new java.util.concurrent.atomic.AtomicLong();
	/** ADR-0136: requests taken out of the queue unsearched - their bots gave up / got another goal. */
	private static final java.util.concurrent.atomic.AtomicLong _dropped = new java.util.concurrent.atomic.AtomicLong();
	/** ADR-0136: requests answered by a remembered failure round monsters. */
	private static final java.util.concurrent.atomic.AtomicLong _failsKept = new java.util.concurrent.atomic.AtomicLong();

	private AiPath()
	{
	}

	/**
	 * Asks for a path (answered on the worker thread, usually in 5-300 ms; a cached one at once).
	 * @param arrive the goal counts as reached this close (an NPC stands on a cell nobody can enter)
	 * @param avoid points to keep away from (where the bot got stuck), may be empty
	 * @return the ticket to poll, or {@code null} for a goal farther than {@value #MAX_SPAN} or without geodata
	 */
	static Ticket request(int x, int y, int z, int tx, int ty, int tz, int arrive, int instanceId, List<int[]> avoid, String who)
	{
		return request(x, y, z, tx, ty, tz, arrive, instanceId, avoid, List.of(), who);
	}

	/**
	 * Same, keeping out of {@code danger} circles where there is a way round ({x, y, radius, weight x 10}: aggressive monsters).
	 * Such paths are not cached (the monsters walk).
	 */
	static Ticket request(int x, int y, int z, int tx, int ty, int tz, int arrive, int instanceId, List<int[]> avoid, List<int[]> danger, String who)
	{
		return request(x, y, z, tx, ty, tz, arrive, instanceId, avoid, danger, List.of(), who);
	}

	/**
	 * Same, never through a {@code deadly} circle ({x, y, radius, weight x 10, id, level, z}: a monster far above the bot; user quiz
	 * 25.12: "they must go round carefully, not run through") - no price, a wall; a search that starts inside one may only leave it.
	 */
	static Ticket request(int x, int y, int z, int tx, int ty, int tz, int arrive, int instanceId, List<int[]> avoid, List<int[]> danger, List<int[]> deadly, String who)
	{
		if (Math.hypot(tx - x, ty - y) > MAX_SPAN)
		{
			return null;
		}
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(x, y) || !geo.hasGeo(tx, ty))
		{
			return null;
		}
		final Ticket t = new Ticket(x, y, z, tx, ty, tz, arrive, instanceId, avoid, danger, deadly, who, java.util.Set.of(), false);
		if (unreachable(t))
		{
			t.why = "the goal is among deadly monsters";
			t.done = true;
			return t;
		}
		if (t.avoid.isEmpty() && t.danger.isEmpty() && t.deadly.isEmpty())
		{
			final Cached c = CACHE.get(key(t));
			if ((c != null) && ((System.currentTimeMillis() - c.time()) < CACHE_MS) && (c.walls() == AiWalls.stamp()))
			{
				if (c.failed())
				{
					// E10: the same search ran out of its budget a moment ago (AiMove asks up to 4 times, ~0.85 s each) - not again
					// while the walls and the closed doors around it are the same.
					if (c.doors() == doorStamp(closedDoors(t.x, t.y, t.tx, t.ty, t.instanceId, t.pass)))
					{
						t.budget = true;
						t.why = "cached: no path within the budget";
						t.done = true;
						return t;
					}
				}
				else if (valid(c.pts(), x, y, z, instanceId))
				{
					t.pts = c.pts();
					t.why = "cached";
					t.done = true;
					return t;
				}
			}
		}
		if (dangerFailKept(t))
		{
			t.budget = true;
			t.why = "cached: no path within the budget round the monsters";
			t.done = true;
			_failsKept.incrementAndGet();
			return t;
		}
		ensureWorker();
		QUEUE.offerLast(t);
		return t;
	}

	/**
	 * ADR-0136: the asker does not wait for this answer any more (gave up, got another goal) - a request still in the queue is taken out
	 * and never searched. A search already running is finished: its answer may be cached for the next one.
	 */
	static void cancel(Ticket t)
	{
		if ((t == null) || t.done)
		{
			return;
		}
		t.cancelled = true;
		if (QUEUE.remove(t))
		{
			drop(t);
		}
	}

	private static void drop(Ticket t)
	{
		t.why = "dropped, nobody waits for it";
		t.done = true;
		_dropped.incrementAndGet();
	}

	/**
	 * ADR-0136: is the answer still worth waiting for: {@code waitMs} from the request, and a search that has begun -
	 * {@value #SEARCH_WAIT_MS} ms from its start whatever the age of the request.
	 */
	static boolean worthWaiting(long now, long created, long started, long waitMs)
	{
		return ((now - created) < waitMs) || ((started > 0) && ((now - started) < SEARCH_WAIT_MS));
	}

	/** ADR-0136: is a failure of this search (no path within the budget) remembered by {@link #dangerKey} - only one round monsters, no stuck points, no deadly circles (walls that walk). */
	private static boolean keepsDangerFail(Ticket t)
	{
		return !t.danger.isEmpty() && t.avoid.isEmpty() && t.deadly.isEmpty() && !t.plan && t.pass.isEmpty();
	}

	private static String dangerKey(Ticket t)
	{
		return key(t) + "/danger";
	}

	/** ADR-0136: the same way round monsters ran out of the budget less than {@value #DANGER_FAIL_MS} ms ago, the walls and the doors are the same. */
	private static boolean dangerFailKept(Ticket t)
	{
		if (!keepsDangerFail(t))
		{
			return false;
		}
		final Cached c = CACHE.get(dangerKey(t));
		return (c != null) && c.failed() && ((System.currentTimeMillis() - c.time()) < DANGER_FAIL_MS) && (c.walls() == AiWalls.stamp()) && (c.doors() == doorStamp(closedDoors(t.x, t.y, t.tx, t.ty, t.instanceId, t.pass)));
	}

	/**
	 * Core 26.11 (sieges): a planning search from a point to a point where the doors in {@code pass} count as open (broken). The answer
	 * is the cell line itself (every 4th cell, with z), not walking hops - it only tells which way leads through which doors. Not cached.
	 * @return the ticket to poll, or {@code null} for a goal farther than {@value #MAX_SPAN} or without geodata
	 */
	static Ticket requestPlan(int x, int y, int z, int tx, int ty, int tz, int arrive, java.util.Set<Integer> pass, String who)
	{
		return requestPlan(x, y, z, tx, ty, tz, arrive, pass, List.of(), who);
	}

	/** Same, keeping {@value #AVOID_RADIUS} off the {@code avoid} points (a gate that must count as shut even when it is broken). */
	static Ticket requestPlan(int x, int y, int z, int tx, int ty, int tz, int arrive, java.util.Set<Integer> pass, List<int[]> avoid, String who)
	{
		if (Math.hypot(tx - x, ty - y) > MAX_SPAN)
		{
			return null;
		}
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(x, y) || !geo.hasGeo(tx, ty))
		{
			return null;
		}
		final Ticket t = new Ticket(x, y, z, tx, ty, tz, arrive, 0, avoid, List.of(), List.of(), who, pass, true);
		ensureWorker();
		QUEUE.offerLast(t);
		return t;
	}

	/**
	 * E10: a batch search on the calling thread (the offline tool of the goal roads, a background thread of the server) - the same A*
	 * and hops as {@link #request}, but with no {@value #MAX_SPAN} limit, with its own budget of cells and its own search per thread
	 * (the workers and their cache are not touched; the answer is not cached). The server's closed doors are walls, but those in
	 * {@code pass}.
	 * @param limit cells the search may expand ({@value #MAX_EXPAND} is the live budget)
	 * @return the answered ticket ({@code pts} null - no path; {@link Ticket#budget} - the budget ran out), or {@code null} without
	 *         geodata at one of the ends
	 */
	static Ticket searchNow(int x, int y, int z, int tx, int ty, int tz, int arrive, int limit, java.util.Set<Integer> pass)
	{
		return searchNow(x, y, z, tx, ty, tz, arrive, limit, pass, List.of());
	}

	/**
	 * Same, with closed doors given as data ({@code shapes}: offline there is no DoorData) - walls for the cells and for the hops like
	 * the server's closed doors; a shape whose id is in {@code pass} counts as open.
	 */
	static Ticket searchNow(int x, int y, int z, int tx, int ty, int tz, int arrive, int limit, java.util.Set<Integer> pass, List<DoorShape> shapes)
	{
		return searchNow(x, y, z, tx, ty, tz, arrive, limit, pass, shapes, null);
	}

	/**
	 * Same, with no-go volumes given as data ({@code noGo}, {@code null} - none; offline: deep water) - a cell inside one is a wall, a
	 * hop crossing one is not taken.
	 */
	static Ticket searchNow(int x, int y, int z, int tx, int ty, int tz, int arrive, int limit, java.util.Set<Integer> pass, List<DoorShape> shapes, NoGo noGo)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(x, y) || !geo.hasGeo(tx, ty))
		{
			return null;
		}
		final Ticket t = new Ticket(x, y, z, tx, ty, tz, arrive, 0, List.of(), List.of(), List.of(), "batch", pass, false);
		final Search search = BATCH.get();
		search.limit = Math.max(1, limit);
		search._shapeList = shapes == null ? List.of() : shapes;
		search._noGo = (noGo == null) || noGo.isEmpty() ? null : noGo;
		final long start = System.currentTimeMillis();
		try
		{
			t.pts = search.find(t);
		}
		finally
		{
			search._shapeList = List.of();
			search._noGo = null;
		}
		t.ms = System.currentTimeMillis() - start;
		t.expanded = search.expanded;
		if ((t.pts == null) && search.budget)
		{
			t.budget = true;
			t.why = "out of budget";
		}
		t.done = true;
		return t;
	}

	/** E10: the server's closed doors of a search from x, y to tx, ty - in its box ({@value #DOOR_MARGIN} around), not in {@code pass}. */
	private static List<Door> closedDoors(int x, int y, int tx, int ty, int instanceId, java.util.Set<Integer> pass)
	{
		final int minX = Math.min(x, tx) - DOOR_MARGIN;
		final int maxX = Math.max(x, tx) + DOOR_MARGIN;
		final int minY = Math.min(y, ty) - DOOR_MARGIN;
		final int maxY = Math.max(y, ty) + DOOR_MARGIN;
		final List<Door> doors = new ArrayList<>();
		for (Door door : DoorData.getInstance().getDoors())
		{
			if (blocking(door, instanceId) && !pass.contains(door.getId()) && (door.getX(0) >= minX) && (door.getX(0) <= maxX) && (door.getY(0) >= minY) && (door.getY(0) <= maxY))
			{
				doors.add(door);
			}
		}
		return doors;
	}

	private static long doorStamp(List<Door> doors)
	{
		final int[] ids = new int[doors.size()];
		for (int i = 0; i < ids.length; i++)
		{
			ids[i] = doors.get(i).getId();
		}
		return doorStamp(ids);
	}

	/** E10: a stamp of a set of closed door ids - the same for the same set in any order, another one when a door opens or closes. */
	static long doorStamp(int[] ids)
	{
		long stamp = ids.length;
		for (int id : ids)
		{
			long m = (id + 0x9E3779B97F4A7C15L) * 0xBF58476D1CE4E5B9L;
			m ^= m >>> 31;
			stamp += m * 0x94D049BB133111EBL;
		}
		return stamp;
	}

	/** E10: a straight walk from x, y, z to tx, ty, tz crosses one of the door shapes (but those in {@code pass}). */
	static boolean crossesShape(List<DoorShape> shapes, java.util.Set<Integer> pass, int x, int y, int z, int tx, int ty, int tz)
	{
		for (int s = 0; s < shapes.size(); s++)
		{
			final DoorShape d = shapes.get(s);
			if (pass.contains(d.id()) || (Math.max(z, tz) < (d.zMin() - 64)) || (Math.min(z, tz) > (d.zMax() + 64)))
			{
				continue;
			}
			for (int i = 0; i < 4; i++)
			{
				final int j = (i + 1) % 4;
				if (segmentsDistance(x, y, tx, ty, d.nx()[i], d.ny()[i], d.nx()[j], d.ny()[j]) < SHAPE_CROSS)
				{
					return true;
				}
			}
		}
		return false;
	}

	/** Distance from a point to a door shape's outline (4 nodes). */
	private static double shapeDistance(DoorShape d, int x, int y)
	{
		double best = Double.MAX_VALUE;
		for (int i = 0; i < 4; i++)
		{
			final int j = (i + 1) % 4;
			best = Math.min(best, segmentDistance(x, y, d.nx()[i], d.ny()[i], d.nx()[j], d.ny()[j]));
		}
		return best;
	}

	/** Shortest distance between segments a-b and c-d (0 when they cross). */
	private static double segmentsDistance(double ax, double ay, double bx, double by, double cx, double cy, double dx, double dy)
	{
		final double d1 = cross(ax, ay, bx, by, cx, cy);
		final double d2 = cross(ax, ay, bx, by, dx, dy);
		final double d3 = cross(cx, cy, dx, dy, ax, ay);
		final double d4 = cross(cx, cy, dx, dy, bx, by);
		if ((((d1 > 0) && (d2 < 0)) || ((d1 < 0) && (d2 > 0))) && (((d3 > 0) && (d4 < 0)) || ((d3 < 0) && (d4 > 0))))
		{
			return 0;
		}
		return Math.min(Math.min(segmentDistance(ax, ay, cx, cy, dx, dy), segmentDistance(bx, by, cx, cy, dx, dy)), Math.min(segmentDistance(cx, cy, ax, ay, bx, by), segmentDistance(dx, dy, ax, ay, bx, by)));
	}

	private static double cross(double ax, double ay, double bx, double by, double px, double py)
	{
		return ((bx - ax) * (py - ay)) - ((by - ay) * (px - ax));
	}

	/** Searches made / found, average time - for the debug status. */
	static String stats()
	{
		final long n = _searches.get();
		return "geodata paths: " + n + " searches, " + _found.get() + " found, avg " + (n == 0 ? 0 : _totalMs.get() / n) + " ms, queue " + QUEUE.size() + ", cache " + CACHE.size() + ", dropped " + _dropped.get() + ", failures kept " + _failsKept.get();
	}

	private static String key(Ticket t)
	{
		return (t.x >> 7) + "," + (t.y >> 7) + "," + (t.z >> 6) + ">" + (t.tx >> 7) + "," + (t.ty >> 7) + "," + (t.tz >> 6) + "/" + (t.arrive >> 6) + "/" + t.instanceId;
	}

	/** A cached path still starts where the bot can walk straight to its first hop (another 128-bucket corner). */
	private static boolean valid(List<int[]> pts, int x, int y, int z, int instanceId)
	{
		if ((pts == null) || pts.isEmpty())
		{
			return false;
		}
		final int[] p = pts.get(0);
		return GeoEngine.getInstance().canMoveToTarget(x, y, z, p[0], p[1], p[2], instanceId) && (!AiWalls.any() || !AiWalls.crosses(x, y, z, p[0], p[1], p[2]));
	}

	private static synchronized void ensureWorker()
	{
		for (int i = 0; i < WORKERS; i++)
		{
			if ((_workers[i] == null) || !_workers[i].isAlive())
			{
				final Thread t = new Thread(AiPath::work, "AiPath-" + (i + 1));
				t.setDaemon(true);
				t.setPriority(Thread.NORM_PRIORITY - 1);
				_workers[i] = t;
				t.start();
			}
		}
	}

	private static void work()
	{
		final Search search = new Search();
		while (true)
		{
			Ticket t = null;
			try
			{
				t = QUEUE.takeFirst();
				if (t.cancelled)
				{
					drop(t); // ADR-0136: cancelled between the queue and the worker.
					continue;
				}
				if ((System.currentTimeMillis() - t.created) > STALE_MS)
				{
					t.why = "stale, dropped";
					t.done = true;
					continue;
				}
				final long start = System.currentTimeMillis();
				t.started = start;
				final int walls = AiWalls.stamp(); // ADR-0059: taken BEFORE the search - a path found across a change of walls is not served.
				final List<int[]> pts = search.find(t);
				t.ms = System.currentTimeMillis() - start;
				t.expanded = search.expanded;
				t.pts = pts;
				_searches.incrementAndGet();
				_totalMs.addAndGet(t.ms);
				final boolean cacheable = t.avoid.isEmpty() && t.danger.isEmpty() && t.deadly.isEmpty() && !t.plan && t.pass.isEmpty();
				if (pts != null)
				{
					_found.incrementAndGet();
					if (cacheable)
					{
						CACHE.put(key(t), new Cached(pts, System.currentTimeMillis(), walls, false, 0));
					}
				}
				else if (search.budget)
				{
					// E10: "no path within the budget" is remembered too (with the closed doors the search saw), not "no way at all".
					t.budget = true;
					t.why = "out of budget";
					if (cacheable)
					{
						CACHE.put(key(t), new Cached(null, System.currentTimeMillis(), walls, true, search.doorStamp));
					}
					else if (keepsDangerFail(t))
					{
						CACHE.put(dangerKey(t), new Cached(null, System.currentTimeMillis(), walls, true, search.doorStamp));
					}
				}
				t.done = true;
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				return;
			}
			catch (Throwable e)
			{
				LOGGER.log(Level.WARNING, "AiPath: search failed", e);
				if (t != null)
				{
					t.why = "error " + e;
					t.done = true;
				}
			}
		}
	}

	/** ADR-0056: a place whose cells, walked by the geodata from inside, are fewer than this is closed in (a shop corner, a room). */
	static final int POCKET_CELLS = 400;
	/** ADR-0056: the two cells of a threshold stand at the same height - not more than this apart. */
	static final int THRESHOLD_HEIGHT = 16;
	private static final int[] STEP_X =
	{
		0,
		1,
		0,
		-1
	};
	private static final int[] STEP_Y =
	{
		-1,
		0,
		1,
		0
	};
	private static final int[] STEP_NSWE =
	{
		Cell.NSWE_NORTH,
		Cell.NSWE_EAST,
		Cell.NSWE_SOUTH,
		Cell.NSWE_WEST
	};
	private static final int[] BACK_NSWE =
	{
		Cell.NSWE_SOUTH,
		Cell.NSWE_WEST,
		Cell.NSWE_NORTH,
		Cell.NSWE_EAST
	};

	/** A threshold: the cell inside to stand on, the cell outside to step to, the cells of the closed place. */
	record Threshold(int inX, int inY, int inZ, int outX, int outY, int outZ, int cells)
	{
	}

	/** Cells {geoX, geoY, z} walked from a cell by the geodata's own edges, at most {@code limit} + 1 of them. */
	private static List<int[]> flood(GeoEngine geo, int gx, int gy, int z, int limit)
	{
		final List<int[]> cells = new ArrayList<>();
		final java.util.HashSet<Long> seen = new java.util.HashSet<>();
		cells.add(new int[]
		{
			gx,
			gy,
			z
		});
		seen.add((((long) gx) << 32) | (gy & 0xFFFFFFFFL));
		for (int i = 0; (i < cells.size()) && (cells.size() <= limit); i++)
		{
			final int[] c = cells.get(i);
			for (int d = 0; d < 4; d++)
			{
				final int nx = c[0] + STEP_X[d];
				final int ny = c[1] + STEP_Y[d];
				if (geo.checkNearestNswe(c[0], c[1], c[2], STEP_NSWE[d]) && seen.add((((long) nx) << 32) | (ny & 0xFFFFFFFFL)))
				{
					cells.add(new int[]
					{
						nx,
						ny,
						geo.getNearestZ(nx, ny, c[2])
					});
				}
			}
		}
		return cells;
	}

	/**
	 * ADR-0056 (run 12.12, Gludio, the trader Harmony's shop; owner 12.12: "there is an arch, they walked in - why can they not walk
	 * out?"): the geodata of the shop's threshold is one-way - the cells outside allow the step in, the cells inside refuse the step
	 * out, at the same height. A player's client walks him over it (the core takes the client's position); a bot has no client and
	 * stood inside (8 bots, 245 "NO WAY", up to 28 min). The way out is the way in: a cell edge the geodata lets through from the
	 * other side, between two cells not more than {@value #THRESHOLD_HEIGHT} apart in height, with open ground behind it.
	 * @param x the bot
	 * @param y the bot
	 * @param z the bot
	 * @param tx where it goes (the threshold nearest to it is taken)
	 * @param ty where it goes
	 * @return the threshold, or {@code null}: the bot is not closed in (its place is wider than {@value #POCKET_CELLS} cells) or the
	 *         place has no such edge (a real pit)
	 */
	static Threshold threshold(int x, int y, int z, int tx, int ty)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(x, y))
		{
			return null;
		}
		final int gx = GeoEngine.getGeoX(x);
		final int gy = GeoEngine.getGeoY(y);
		final List<int[]> inside = flood(geo, gx, gy, geo.getNearestZ(gx, gy, z), POCKET_CELLS);
		if (inside.size() > POCKET_CELLS)
		{
			return null;
		}
		final java.util.HashSet<Long> mine = new java.util.HashSet<>();
		for (int[] c : inside)
		{
			mine.add((((long) c[0]) << 32) | (c[1] & 0xFFFFFFFFL));
		}
		Threshold best = null;
		double bestD = Double.MAX_VALUE;
		for (int[] c : inside)
		{
			for (int d = 0; d < 4; d++)
			{
				final int nx = c[0] + STEP_X[d];
				final int ny = c[1] + STEP_Y[d];
				if (mine.contains((((long) nx) << 32) | (ny & 0xFFFFFFFFL)))
				{
					continue;
				}
				final int nz = geo.getNearestZ(nx, ny, c[2]);
				if ((Math.abs(nz - c[2]) > THRESHOLD_HEIGHT) || !geo.checkNearestNswe(nx, ny, nz, BACK_NSWE[d]))
				{
					continue;
				}
				final int wx = GeoEngine.getWorldX(nx);
				final int wy = GeoEngine.getWorldY(ny);
				final double dist = Math.hypot(wx - tx, wy - ty);
				if ((dist < bestD) && (flood(geo, nx, ny, nz, POCKET_CELLS).size() > POCKET_CELLS))
				{
					bestD = dist;
					best = new Threshold(GeoEngine.getWorldX(c[0]), GeoEngine.getWorldY(c[1]), c[2], wx, wy, nz, inside.size());
				}
			}
		}
		return best;
	}

	/**
	 * Closed doors with collision around a point (for the "frozen in a doorway" check of AiMove).
	 * @return the nearest such door within {@code range}, or {@code null}
	 */
	static Door closedDoorNear(int x, int y, int z, int range, int instanceId)
	{
		Door best = null;
		double bestD = range;
		for (Door door : DoorData.getInstance().getDoors())
		{
			if (!blocking(door, instanceId) || (z < (door.getZMin() - 200)) || (z > (door.getZMax() + 200)))
			{
				continue;
			}
			final double d = doorDistance(door, x, y);
			if (d <= bestD)
			{
				bestD = d;
				best = door;
			}
		}
		return best;
	}

	/** @return {@code true} if a straight walk between the points crosses a closed door (the core's own check) */
	static boolean doorBetween(int x, int y, int z, int tx, int ty, int tz, int instanceId)
	{
		return DoorData.getInstance().checkIfDoorsBetween(x, y, z, tx, ty, tz, instanceId, false);
	}

	private static boolean blocking(Door door, int instanceId)
	{
		return (door != null) && (door.getInstanceId() == instanceId) && !door.isOpen() && !door.isDead() && door.checkCollision() && (door.getX(0) != 0);
	}

	/** Distance from a point to the door's outline (4 nodes). */
	static double doorDistance(Door door, int x, int y)
	{
		double best = Double.MAX_VALUE;
		for (int i = 0; i < 4; i++)
		{
			final int j = (i + 1) % 4;
			best = Math.min(best, segmentDistance(x, y, door.getX(i), door.getY(i), door.getX(j), door.getY(j)));
		}
		return best;
	}

	private static double segmentDistance(double px, double py, double ax, double ay, double bx, double by)
	{
		final double dx = bx - ax;
		final double dy = by - ay;
		final double len2 = (dx * dx) + (dy * dy);
		double t = len2 == 0 ? 0 : (((px - ax) * dx) + ((py - ay) * dy)) / len2;
		t = Math.max(0, Math.min(1, t));
		return Math.hypot(px - (ax + (t * dx)), py - (ay + (t * dy)));
	}

	/** A deadly circle counts for ground at most this far above or below its monster. */
	static final int DEADLY_HEIGHT = 700;

	/**
	 * User quiz 25.12: the straight walk a -> b goes into the circle of a deadly monster ({x, y, radius, weight x 10, id, level, z}).
	 * From outside - it touches the circle; from inside - it comes nearer to the monster than its start (only the way out is open).
	 */
	static boolean enters(int[] c, int ax, int ay, int az, int bx, int by, int bz)
	{
		if ((Math.max(az, bz) < (c[6] - DEADLY_HEIGHT)) || (Math.min(az, bz) > (c[6] + DEADLY_HEIGHT)))
		{
			return false;
		}
		final double near = Math.min(c[2], Math.hypot(ax - c[0], ay - c[1])) - 1;
		return segmentDistance(c[0], c[1], ax, ay, bx, by) < near;
	}

	/** The first of the deadly circles the walk a -> b goes into, or {@code null}. */
	static int[] entered(List<int[]> deadly, int ax, int ay, int az, int bx, int by, int bz)
	{
		for (int i = 0; i < deadly.size(); i++)
		{
			final int[] c = deadly.get(i);
			if (enters(c, ax, ay, az, bx, by, bz))
			{
				return c;
			}
		}
		return null;
	}

	/** The goal lies in a deadly circle deeper than its arrival distance, and the start is not in there: no search can find a way. */
	private static boolean unreachable(Ticket t)
	{
		for (int[] c : t.deadly)
		{
			final double goal = Math.hypot(t.tx - c[0], t.ty - c[1]);
			if ((Math.abs(t.tz - c[6]) < DEADLY_HEIGHT) && (goal < (Math.min(c[2], Math.hypot(t.x - c[0], t.y - c[1])) - Math.max(32, Math.min(200, t.arrive)))))
			{
				return true;
			}
		}
		return false;
	}

	/** One A* search (one instance per worker thread: big arrays reused). */
	private static final class Search
	{
		private final LongIntMap _index = new LongIntMap(1 << 20);
		private int[] _gx = new int[1 << 18];
		private int[] _gy = new int[1 << 18];
		private short[] _z = new short[1 << 18];
		private int[] _parent = new int[1 << 18];
		private float[] _g = new float[1 << 18];
		private boolean[] _closed = new boolean[1 << 18];
		private int _count;
		private final MinHeap _open = new MinHeap();
		int expanded;
		/** ADR-0056: cells this search may expand ({@link #MAX_EXPAND}; the pocket check asks for a few). */
		int limit = MAX_EXPAND;
		private GeoEngine _geo;
		private List<Door> _doors;
		private List<int[]> _avoid;
		/** User quiz 25.12: the circles this search never goes into ({@link AiPath#enters}). */
		private List<int[]> _deadly;
		/** Danger bucket -> extra cost per cell (empty: no danger in this search). */
		private final java.util.HashMap<Long, Float> _danger = new java.util.HashMap<>();
		private int _sgx;
		private int _sgy;
		/** ADR-0059: the map editor has walls ({@link AiWalls#any}, read once per search) - only then are they checked. */
		private boolean _walls;
		/** E10: the last search stopped on its {@link #limit} (not: every reachable cell expanded). */
		boolean budget;
		/** E10: {@link AiPath#doorStamp} of the server's closed doors the last search walked around. */
		long doorStamp;
		/** E10: door shapes given to a batch search ({@link AiPath#searchNow}), empty for the workers. */
		List<DoorShape> _shapeList = List.of();
		/** E10: those of {@link #_shapeList} in the search box, not in its pass. */
		private final List<DoorShape> _shapes = new ArrayList<>();
		/** E10: no-go volumes of a batch search ({@link AiPath#searchNow}), {@code null} for the workers. */
		NoGo _noGo;

		List<int[]> find(Ticket t)
		{
			_geo = GeoEngine.getInstance();
			_walls = AiWalls.any();
			expanded = 0;
			budget = false;
			_index.clear();
			_count = 0;
			_open.clear();
			_avoid = t.avoid;
			_deadly = t.deadly;
			buildDanger(t.danger);
			// Closed doors in the search box (start..goal + margin).
			_doors = closedDoors(t.x, t.y, t.tx, t.ty, t.instanceId, t.pass);
			doorStamp = doorStamp(_doors);
			_shapes.clear();
			for (DoorShape d : _shapeList)
			{
				if (!t.pass.contains(d.id()) && (d.nx()[0] >= (Math.min(t.x, t.tx) - DOOR_MARGIN)) && (d.nx()[0] <= (Math.max(t.x, t.tx) + DOOR_MARGIN)) && (d.ny()[0] >= (Math.min(t.y, t.ty) - DOOR_MARGIN)) && (d.ny()[0] <= (Math.max(t.y, t.ty) + DOOR_MARGIN)))
				{
					_shapes.add(d);
				}
			}
			final int sgx = GeoEngine.getGeoX(t.x);
			final int sgy = GeoEngine.getGeoY(t.y);
			_sgx = sgx;
			_sgy = sgy;
			final int sz = _geo.getNearestZ(sgx, sgy, t.z);
			final int tgx = GeoEngine.getGeoX(t.tx);
			final int tgy = GeoEngine.getGeoY(t.ty);
			// The goal's layer; an NPC spawned under a roof (06.11: Lector on Talking Island, geodata -3456, NPC -3717) is
			// approached on its own height, not on the roof above it.
			final int nearestToZ = _geo.getNearestZ(tgx, tgy, t.tz);
			final int tgz = Math.abs(nearestToZ - t.tz) > 64 ? t.tz : nearestToZ;
			// Any cell this close to the goal counts (in cells): an NPC often stands where nobody can step (06.11: Herbiel behind
			// his counter, the last cells to Keen Claws' NPC walkable only away from him).
			final int tol = Math.max(1, Math.min(10, (t.arrive - 20) / 16));
			final int tol2 = tol * tol;
			final int start = state(sgx, sgy, sz);
			_g[start] = 0;
			_open.push(start, h(sgx, sgy, tgx, tgy));
			int bestEnd = -1;
			while (!_open.isEmpty())
			{
				final int s = _open.pop();
				if (_closed[s])
				{
					continue;
				}
				_closed[s] = true;
				final int cx = _gx[s];
				final int cy = _gy[s];
				final int cz = _z[s];
				if (((((cx - tgx) * (cx - tgx)) + ((cy - tgy) * (cy - tgy))) <= tol2) && (Math.abs(cz - tgz) < 128))
				{
					bestEnd = s;
					break;
				}
				if (++expanded > limit)
				{
					budget = true;
					break;
				}
				final boolean n = _geo.checkNearestNswe(cx, cy, cz, Cell.NSWE_NORTH);
				final boolean e = _geo.checkNearestNswe(cx, cy, cz, Cell.NSWE_EAST);
				final boolean so = _geo.checkNearestNswe(cx, cy, cz, Cell.NSWE_SOUTH);
				final boolean w = _geo.checkNearestNswe(cx, cy, cz, Cell.NSWE_WEST);
				final int zN = n ? relax(s, cx, cy - 1, cz, 1, tgx, tgy) : Integer.MIN_VALUE;
				final int zE = e ? relax(s, cx + 1, cy, cz, 1, tgx, tgy) : Integer.MIN_VALUE;
				final int zS = so ? relax(s, cx, cy + 1, cz, 1, tgx, tgy) : Integer.MIN_VALUE;
				final int zW = w ? relax(s, cx - 1, cy, cz, 1, tgx, tgy) : Integer.MIN_VALUE;
				if ((zN != Integer.MIN_VALUE) && (zE != Integer.MIN_VALUE) && _geo.checkNearestNswe(cx + 1, cy, zE, Cell.NSWE_NORTH) && _geo.checkNearestNswe(cx, cy - 1, zN, Cell.NSWE_EAST))
				{
					relax(s, cx + 1, cy - 1, cz, 1.414f, tgx, tgy);
				}
				if ((zN != Integer.MIN_VALUE) && (zW != Integer.MIN_VALUE) && _geo.checkNearestNswe(cx - 1, cy, zW, Cell.NSWE_NORTH) && _geo.checkNearestNswe(cx, cy - 1, zN, Cell.NSWE_WEST))
				{
					relax(s, cx - 1, cy - 1, cz, 1.414f, tgx, tgy);
				}
				if ((zS != Integer.MIN_VALUE) && (zE != Integer.MIN_VALUE) && _geo.checkNearestNswe(cx + 1, cy, zE, Cell.NSWE_SOUTH) && _geo.checkNearestNswe(cx, cy + 1, zS, Cell.NSWE_EAST))
				{
					relax(s, cx + 1, cy + 1, cz, 1.414f, tgx, tgy);
				}
				if ((zS != Integer.MIN_VALUE) && (zW != Integer.MIN_VALUE) && _geo.checkNearestNswe(cx - 1, cy, zW, Cell.NSWE_SOUTH) && _geo.checkNearestNswe(cx, cy + 1, zS, Cell.NSWE_WEST))
				{
					relax(s, cx - 1, cy + 1, cz, 1.414f, tgx, tgy);
				}
			}
			if (bestEnd < 0)
			{
				return null;
			}
			final List<int[]> cells = path(bestEnd);
			if (t.plan)
			{
				final List<int[]> line = new ArrayList<>();
				for (int i = 0; i < cells.size(); i += 4)
				{
					line.add(cells.get(i));
				}
				if ((cells.size() % 4) != 1)
				{
					line.add(cells.get(cells.size() - 1));
				}
				return line;
			}
			final List<int[]> hops = chain(cells, t.instanceId);
			// The goal itself as the last point, when it can be walked to from the last hop (the cell centre is up to 8 units off).
			final int[] last = hops.isEmpty() ? new int[]
			{
				t.x,
				t.y,
				t.z
			} : hops.get(hops.size() - 1);
			final int gz = _geo.hasGeo(t.tx, t.ty) ? _geo.getHeight(t.tx, t.ty, t.tz) : t.tz;
			if (((last[0] != t.tx) || (last[1] != t.ty)) && (Math.hypot(t.tx - last[0], t.ty - last[1]) <= HOP) && _geo.canMoveToTarget(last[0], last[1], last[2], t.tx, t.ty, gz, t.instanceId) && (!_walls || !AiWalls.crosses(last[0], last[1], last[2], t.tx, t.ty, gz)) && (_shapes.isEmpty() || !crossesShape(_shapes, t.pass, last[0], last[1], last[2], t.tx, t.ty, gz)) && ((_noGo == null) || (_noGo.on(last[0], last[1], last[2], t.tx, t.ty, gz) == null)) && (entered(_deadly, last[0], last[1], last[2], t.tx, t.ty, gz) == null))
			{
				hops.add(new int[]
				{
					t.tx,
					t.ty,
					gz
				});
			}
			return hops;
		}

		private int state(int gx, int gy, int z)
		{
			final long key = ((long) gx << 40) | ((long) (gy & 0xFFFFF) << 20) | ((z + 0x80000) & 0xFFFFF);
			final int existing = _index.get(key);
			if (existing >= 0)
			{
				return existing;
			}
			if (_count == _gx.length)
			{
				final int n = _gx.length * 2;
				_gx = Arrays.copyOf(_gx, n);
				_gy = Arrays.copyOf(_gy, n);
				_z = Arrays.copyOf(_z, n);
				_parent = Arrays.copyOf(_parent, n);
				_g = Arrays.copyOf(_g, n);
				_closed = Arrays.copyOf(_closed, n);
			}
			final int s = _count++;
			_gx[s] = gx;
			_gy[s] = gy;
			_z[s] = (short) z;
			_parent[s] = -1;
			_g[s] = Float.MAX_VALUE;
			_closed[s] = false;
			_index.put(key, s);
			return s;
		}

		/** @return the neighbour's layer z, or MIN_VALUE when the step is refused */
		private int relax(int from, int nx, int ny, int cz, float step, int tgx, int tgy)
		{
			if (!_geo.hasGeoPos(nx, ny))
			{
				return Integer.MIN_VALUE;
			}
			int nz = _geo.getNearestZ(nx, ny, cz);
			if ((nz - cz) > CLIMB)
			{
				// The move check's single-cell layer seam: a neighbour with a layer near cz means the surface goes on.
				if (!seam(nx, ny, cz))
				{
					return Integer.MIN_VALUE;
				}
				nz = cz;
			}
			if ((cz - nz) > MAX_DROP)
			{
				return Integer.MIN_VALUE;
			}
			final int wx = GeoEngine.getWorldX(nx);
			final int wy = GeoEngine.getWorldY(ny);
			if (blocked(wx, wy, nz) && ((Math.abs(nx - _sgx) > 2) || (Math.abs(ny - _sgy) > 2)))
			{
				return Integer.MIN_VALUE;
			}
			if (!_deadly.isEmpty() && (entered(_deadly, GeoEngine.getWorldX(_gx[from]), GeoEngine.getWorldY(_gy[from]), cz, wx, wy, nz) != null))
			{
				return Integer.MIN_VALUE;
			}
			final int s = state(nx, ny, nz);
			if (_closed[s])
			{
				return nz;
			}
			float cost = step;
			if (!_danger.isEmpty())
			{
				cost += step * dangerAt(wx, wy);
			}
			if (!_geo.checkNearestNswe(nx, ny, nz, Cell.NSWE_ALL))
			{
				cost += 2; // Next to a wall / an edge.
			}
			if ((cz - nz) > CLIMB)
			{
				cost += (cz - nz) / 20f; // A jump down: only when walking around is much longer.
			}
			final float g = _g[from] + cost;
			if (g < _g[s])
			{
				_g[s] = g;
				_parent[s] = from;
				_open.push(s, g + h(nx, ny, tgx, tgy));
			}
			return nz;
		}

		private boolean seam(int gx, int gy, int z)
		{
			return near(gx + 1, gy, z) || near(gx - 1, gy, z) || near(gx, gy + 1, z) || near(gx, gy - 1, z);
		}

		private boolean near(int gx, int gy, int z)
		{
			return _geo.hasGeoPos(gx, gy) && (Math.abs(_geo.getNearestZ(gx, gy, z) - z) <= CONTINUITY);
		}

		/** A closed door, an avoided point or (ADR-0059) a wall of the map editor is here. */
		private boolean blocked(int wx, int wy, int z)
		{
			for (int i = 0; i < _doors.size(); i++)
			{
				final Door door = _doors.get(i);
				if ((z >= (door.getZMin() - 64)) && (z <= (door.getZMax() + 64)) && (Math.abs(door.getX(0) - wx) < 400) && (Math.abs(door.getY(0) - wy) < 400) && (doorDistance(door, wx, wy) < DOOR_CLEARANCE))
				{
					return true;
				}
			}
			for (int i = 0; i < _shapes.size(); i++)
			{
				final DoorShape d = _shapes.get(i);
				if ((z >= (d.zMin() - 64)) && (z <= (d.zMax() + 64)) && (Math.abs(d.nx()[0] - wx) < 400) && (Math.abs(d.ny()[0] - wy) < 400) && (shapeDistance(d, wx, wy) < DOOR_CLEARANCE))
				{
					return true;
				}
			}
			if ((_noGo != null) && _noGo.inside(wx, wy, z))
			{
				return true; // E10: a no-go volume of a batch search (offline: deep water).
			}
			for (int i = 0; i < _avoid.size(); i++)
			{
				final int[] p = _avoid.get(i);
				if ((Math.abs(p[0] - wx) < AVOID_RADIUS) && (Math.abs(p[1] - wy) < AVOID_RADIUS) && (Math.abs(p[2] - z) < 200))
				{
					return true;
				}
			}
			return _walls && AiWalls.near(wx, wy, z, WALL_CLEARANCE);
		}

		/** Danger circles -> buckets: each bucket keeps the highest weight of the circles covering its centre. */
		private void buildDanger(List<int[]> circles)
		{
			_danger.clear();
			final int b = 1 << DANGER_BUCKET_SHIFT;
			for (int[] c : circles)
			{
				final int r = c[2];
				final float weight = (c[3] / 10f) * DANGER_COST;
				for (int bx = (c[0] - r) >> DANGER_BUCKET_SHIFT; bx <= ((c[0] + r) >> DANGER_BUCKET_SHIFT); bx++)
				{
					for (int by = (c[1] - r) >> DANGER_BUCKET_SHIFT; by <= ((c[1] + r) >> DANGER_BUCKET_SHIFT); by++)
					{
						final int cx = (bx << DANGER_BUCKET_SHIFT) + (b / 2);
						final int cy = (by << DANGER_BUCKET_SHIFT) + (b / 2);
						if (Math.hypot(cx - c[0], cy - c[1]) <= r)
						{
							_danger.merge(dangerKey(bx, by), weight, Math::max);
						}
					}
				}
			}
		}

		private static long dangerKey(int bx, int by)
		{
			return ((long) bx << 32) | (by & 0xFFFFFFFFL);
		}

		/** Extra cost per cell at a world point (0 outside every danger circle). */
		private float dangerAt(int wx, int wy)
		{
			final Float w = _danger.get(dangerKey(wx >> DANGER_BUCKET_SHIFT, wy >> DANGER_BUCKET_SHIFT));
			return w == null ? 0 : w;
		}

		/** Danger along a straight line, sampled every 16 units (one cell). */
		private float lineDanger(int[] a, int[] b)
		{
			final double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
			final int n = Math.max(1, (int) (len / 16));
			float sum = 0;
			for (int k = 1; k <= n; k++)
			{
				sum += dangerAt(a[0] + (int) (((b[0] - a[0]) * (long) k) / n), a[1] + (int) (((b[1] - a[1]) * (long) k) / n));
			}
			return sum;
		}

		/** Danger of the cell path between two indexes (one sample per cell). */
		private float cellsDanger(List<int[]> cells, int from, int to)
		{
			float sum = 0;
			for (int k = from + 1; k <= to; k++)
			{
				sum += dangerAt(cells.get(k)[0], cells.get(k)[1]);
			}
			return sum;
		}

		private static float h(int x, int y, int tx, int ty)
		{
			final int dx = Math.abs(x - tx);
			final int dy = Math.abs(y - ty);
			return (float) (HEURISTIC * (Math.max(dx, dy) + (0.414 * Math.min(dx, dy))));
		}

		private List<int[]> path(int end)
		{
			final List<int[]> reversed = new ArrayList<>();
			for (int s = end; s >= 0; s = _parent[s])
			{
				reversed.add(new int[]
				{
					GeoEngine.getWorldX(_gx[s]),
					GeoEngine.getWorldY(_gy[s]),
					_z[s]
				});
			}
			Collections.reverse(reversed);
			return reversed;
		}

		/**
		 * Hops along the cell path: from the current point the farthest path cell (within {@value #HOP}) the core's move check
		 * accepts; a neighbour the check refuses (a layer seam, a drop) is kept as a tiny hop - the core walks it.
		 */
		private List<int[]> chain(List<int[]> cells, int instanceId)
		{
			final List<int[]> hops = new ArrayList<>();
			if (cells.size() < 2)
			{
				return hops;
			}
			int[] cur = cells.get(0);
			int i = 0;
			while (i < (cells.size() - 1))
			{
				int best = -1;
				for (int j = Math.min(cells.size() - 1, i + (HOP / 16) + 8); j > i; j--)
				{
					final int[] c = cells.get(j);
					if (Math.hypot(c[0] - cur[0], c[1] - cur[1]) > HOP)
					{
						continue;
					}
					if (!_danger.isEmpty() && (lineDanger(cur, c) > (cellsDanger(cells, i, j) + 0.5f)))
					{
						continue; // The straight hop would cut through a monster camp the cell path went round.
					}
					if (entered(_deadly, cur[0], cur[1], cur[2], c[0], c[1], c[2]) != null)
					{
						continue;
					}
					if (_geo.canMoveToTarget(cur[0], cur[1], cur[2], c[0], c[1], c[2], instanceId) && (!_walls || !AiWalls.crosses(cur[0], cur[1], cur[2], c[0], c[1], c[2])) && (_shapes.isEmpty() || !crossesShape(_shapes, java.util.Set.of(), cur[0], cur[1], cur[2], c[0], c[1], c[2])) && ((_noGo == null) || (_noGo.on(cur[0], cur[1], cur[2], c[0], c[1], c[2]) == null)))
					{
						best = j;
						break;
					}
				}
				if (best < 0)
				{
					best = i + 1;
				}
				cur = cells.get(best);
				hops.add(cur);
				i = best;
			}
			return hops;
		}
	}

	/** Open addressing long -> int map (no boxing; hundreds of thousands of states per search). */
	private static final class LongIntMap
	{
		private long[] _keys;
		private int[] _values;
		private int _size;
		private int _mask;

		LongIntMap(int capacity)
		{
			_keys = new long[capacity];
			_values = new int[capacity];
			_mask = capacity - 1;
			Arrays.fill(_values, -1);
		}

		void clear()
		{
			if (_size > 0)
			{
				Arrays.fill(_values, -1);
				_size = 0;
			}
		}

		int get(long key)
		{
			int i = mix(key) & _mask;
			while (_values[i] >= 0)
			{
				if (_keys[i] == key)
				{
					return _values[i];
				}
				i = (i + 1) & _mask;
			}
			return -1;
		}

		void put(long key, int value)
		{
			if ((_size * 2) > _keys.length)
			{
				grow();
			}
			int i = mix(key) & _mask;
			while (_values[i] >= 0)
			{
				if (_keys[i] == key)
				{
					_values[i] = value;
					return;
				}
				i = (i + 1) & _mask;
			}
			_keys[i] = key;
			_values[i] = value;
			_size++;
		}

		private void grow()
		{
			final long[] keys = _keys;
			final int[] values = _values;
			_keys = new long[keys.length * 2];
			_values = new int[keys.length * 2];
			Arrays.fill(_values, -1);
			_mask = _keys.length - 1;
			_size = 0;
			for (int i = 0; i < keys.length; i++)
			{
				if (values[i] >= 0)
				{
					put(keys[i], values[i]);
				}
			}
		}

		private static int mix(long key)
		{
			final long h = key * 0x9E3779B97F4A7C15L;
			return (int) (h ^ (h >>> 32));
		}
	}

	/** Binary min-heap of (state, priority) with lazy deletion. */
	private static final class MinHeap
	{
		private int[] _items = new int[1 << 16];
		private float[] _prio = new float[1 << 16];
		private int _size;

		void clear()
		{
			_size = 0;
		}

		boolean isEmpty()
		{
			return _size == 0;
		}

		void push(int item, float prio)
		{
			if (_size == _items.length)
			{
				_items = Arrays.copyOf(_items, _size * 2);
				_prio = Arrays.copyOf(_prio, _size * 2);
			}
			int i = _size++;
			while (i > 0)
			{
				final int p = (i - 1) >>> 1;
				if (_prio[p] <= prio)
				{
					break;
				}
				_items[i] = _items[p];
				_prio[i] = _prio[p];
				i = p;
			}
			_items[i] = item;
			_prio[i] = prio;
		}

		int pop()
		{
			final int top = _items[0];
			final int lastItem = _items[--_size];
			final float lastPrio = _prio[_size];
			int i = 0;
			final int half = _size >>> 1;
			while (i < half)
			{
				int c = (2 * i) + 1;
				if (((c + 1) < _size) && (_prio[c + 1] < _prio[c]))
				{
					c++;
				}
				if (lastPrio <= _prio[c])
				{
					break;
				}
				_items[i] = _items[c];
				_prio[i] = _prio[c];
				i = c;
			}
			_items[i] = lastItem;
			_prio[i] = lastPrio;
			return top;
		}
	}
}
