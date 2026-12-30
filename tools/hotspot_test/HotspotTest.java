package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * ADR-0059 (owner quiz 13.12): learned routes without a cap and the hot spots of walking.
 * <ul>
 * <li>AiLearned: 1 000 different routes all kept (and in the file after a reload), the replacement "same end and start", potential junk
 * by its three reasons (SHORT, ON_GRAPH, WALL - a teleport jump over a wall is not a walk through it) and a useful route that is not
 * junk, the counters, the bulk delete (one write, an unknown key skipped), the deferred write on the harness's clock (at most every
 * 30 s, flush as at the shutdown, an editor deletion at once), wayTo skipping a route through a wall.</li>
 * <li>AiHotspots: counting by cell, one case per bot and cell in 60 s, different bots, the write at most every 60 s, the file round
 * trip, dismissal, the limit and who is pushed out, a file of format 2 left alone, a broken file renamed, no case in a sick world.</li>
 * <li>The jitter detector on synthetic tracks: a zigzag on the spot (a case), straight walking, a zigzag that gets closer to the goal,
 * standing, a wide zigzag, turns spread beyond the window, 3 / 4 turns, steps below 16; and sample() feeding a hot spot.</li>
 * </ul>
 * Runs in its own working folder (run.ps1: tools\hotspot_test\build\work): learned_routes.json goes to data\aibots there, hotspots.json
 * to hs\. No game, no database, no KB, no geodata. The last line: "HOTSPOT TEST ALL OK (N)" or "HOTSPOT TEST FAILED (...)".
 */
public final class HotspotTest
{
	private static int _ok;
	private static int _bad;
	private static long _now = 1_000_000_000L;
	private static final Path ROUTES = Path.of("data", "aibots", "learned_routes.json");
	private static final Path HS_DIR = Path.of("hs");
	private static final Path HS_FILE = HS_DIR.resolve("hotspots.json");
	/** Three road nodes; one edge joins 0 and 1 (both ways), node 2 is alone. */
	private static final String GRAPH = "{\"nodes\":[[0,\"road\",0,0,0,0,\"A\"],[1,\"road\",3000,0,0,0,\"B\"],[2,\"road\",3000,3000,0,0,\"C\"]],\"edges\":[{\"a\":0,\"b\":1,\"len\":3000,\"pts\":[[0,0,0],[3000,0,0]],\"back\":[[3000,0,0],[0,0,0]]}]}";

	private static void check(boolean cond, String what)
	{
		if (cond)
		{
			_ok++;
		}
		else
		{
			_bad++;
			System.out.println("FAILED: " + what);
		}
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			Logger.getLogger(AiLearned.class.getName()).setLevel(Level.WARNING);
			AiLearned._writer = false;
			AiLearned._clock = () -> _now;
			AiHotspots._writer = false;
			AiHotspots._clock = () -> _now;
			AiHotspots._file = HS_FILE;
			Files.deleteIfExists(ROUTES);
			AiRoutes.load(AiData.parseJson(GRAPH));
			AiLearned.load();
			noCap();
			replace();
			junk();
			remove();
			deferred();
			spots();
			limit();
			files();
			detector();
			sampled();
			sick();
			System.out.println(_bad == 0 ? "HOTSPOT TEST ALL OK (" + _ok + ")" : "HOTSPOT TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("HOTSPOT TEST FAILED: " + e);
		}
		System.out.flush();
		System.exit(code);
	}

	// ---------------------------------------------------------------- helpers

	/** n + 1 points from (x0, y0) to (x1, y1), z 0. */
	private static List<int[]> line(int x0, int y0, int x1, int y1, int n)
	{
		final List<int[]> out = new ArrayList<>();
		for (int i = 0; i <= n; i++)
		{
			out.add(new int[]
			{
				x0 + (((x1 - x0) * i) / n),
				y0 + (((y1 - y0) * i) / n),
				0
			});
		}
		return out;
	}

	private static AiLearned.Route add(String to, List<int[]> trail)
	{
		final int[] end = trail.get(trail.size() - 1);
		return AiLearned.addRoute(to, 0, end[0], end[1], end[2], trail, "Tester", "bot");
	}

	private static AiLearned.Route route(List<int[]> pts)
	{
		final int[] end = pts.get(pts.size() - 1);
		return new AiLearned.Route("t", 0, end[0], end[1], end[2], "Tester", "bot", _now, pts);
	}

	private static int routesInFile() throws Exception
	{
		return Files.exists(ROUTES) ? AiData.getList(AiData.parseJson(Files.readString(ROUTES, StandardCharsets.UTF_8)), "routes").size() : -1;
	}

	private static boolean has(int x, int y)
	{
		for (AiLearned.Route r : AiLearned.routes())
		{
			if ((r.x() == x) && (r.y() == y))
			{
				return true;
			}
		}
		return false;
	}

	private static Object hsJson()
	{
		return AiData.parseJson(AiHotspots.json());
	}

	private static int total()
	{
		return AiData.getInt(hsJson(), "total");
	}

	private static Object spot(String id)
	{
		for (Object o : AiData.getList(hsJson(), "spots"))
		{
			if (id.equals(AiData.getString(o, "id", "")))
			{
				return o;
			}
		}
		return null;
	}

	private static void freshSpots() throws Exception
	{
		Files.createDirectories(HS_DIR);
		try (Stream<Path> list = Files.list(HS_DIR))
		{
			for (Path p : list.toList())
			{
				Files.delete(p);
			}
		}
		AiHotspots.load();
	}

	/** A track {t, x, y, z}: the xs one per {@code stepMs} ms from t = 0, y fixed. */
	private static List<long[]> track(long stepMs, int y, int... xs)
	{
		final List<long[]> out = new ArrayList<>();
		for (int i = 0; i < xs.length; i++)
		{
			out.add(new long[]
			{
				i * stepMs,
				xs[i],
				y,
				0
			});
		}
		return out;
	}

	// ---------------------------------------------------------------- learned routes

	private static void noCap() throws Exception
	{
		final int before = AiLearned.routeCount();
		final int writes = AiLearned.routeWrites();
		for (int i = 0; i < 1000; i++)
		{
			check(add("Far " + i, line(100_000 + (i * 1000), 200_000, 100_000 + (i * 1000), 202_000, 8)) != null, "route " + i + " is saved");
		}
		check(AiLearned.routeCount() == (before + 1000), "1 000 different routes are all kept (no cap): " + AiLearned.routeCount());
		check((AiLearned.routeWrites() - writes) == 1, "1 000 routes within 30 s - one write (the first), got " + (AiLearned.routeWrites() - writes));
		AiLearned.flush();
		check(routesInFile() == (before + 1000), "after flush the file holds all 1 000: " + routesInFile());
		AiLearned.load();
		check(AiLearned.routeCount() == (before + 1000), "after a reload all 1 000 are back: " + AiLearned.routeCount());
		for (AiLearned.Route r : AiLearned.routes())
		{
			if (r.to().startsWith("Far ") && AiLearned.junk(r))
			{
				check(false, "a 2 000 long route away from the roads is not junk: " + r.to() + " " + AiLearned.junkWhy(r));
				break;
			}
		}
	}

	private static void replace()
	{
		final int before = AiLearned.routeCount();
		add("R1", line(48_000, 50_000, 50_000, 50_000, 8));
		check(AiLearned.routeCount() == (before + 1), "R1 added");
		add("R2", line(48_200, 50_000, 50_100, 50_000, 8));
		check(AiLearned.routeCount() == (before + 1), "R2 (end within 350, start within 1 500) replaces R1");
		check(has(50_100, 50_000) && !has(50_000, 50_000), "the newer route stays, the older one is gone");
		add("R3", line(50_000, 47_000, 50_000, 50_050, 12));
		check(AiLearned.routeCount() == (before + 2), "R3 (same end, start far) is a second route");
	}

	private static void junk()
	{
		check("SHORT".equals(AiLearned.junkWhy(route(line(60_000, 0, 60_600, 0, 2)))), "3 points - SHORT");
		check("SHORT".equals(AiLearned.junkWhy(route(line(60_000, 0, 60_700, 0, 5)))), "6 points but 700 long - SHORT");
		check("".equals(AiLearned.junkWhy(route(line(60_000, 0, 60_800, 0, 4)))), "5 points, 800 long - not SHORT");
		check("ON_GRAPH".equals(AiLearned.junkWhy(route(line(100, 50, 2900, -50, 6)))), "both ends within 300 of the two nodes of one edge - ON_GRAPH");
		check("ON_GRAPH".equals(AiLearned.junkWhy(route(line(2900, 0, 100, 0, 6)))), "the edge's other way - ON_GRAPH");
		check("".equals(AiLearned.junkWhy(route(line(3050, 100, 3050, 2900, 6)))), "nodes 1 and 2 have no edge - not ON_GRAPH");
		check("".equals(AiLearned.junkWhy(route(line(0, 400, 3000, 400, 6)))), "ends 400 from the nodes - not ON_GRAPH");
		final AiLearned.Route useful = route(line(20_000, 20_000, 20_000, 23_000, 12));
		check(!AiLearned.junk(useful) && "".equals(AiLearned.junkWhy(useful)), "a useful route is not junk");
		// The wall of the user (AiWalls, its own package of the same wave).
		final AiLearned.Route through = route(line(10_000, 0, 10_000, 3000, 6));
		final List<int[]> jump = new ArrayList<>(line(10_500, -3000, 10_500, -1000, 4));
		jump.addAll(line(10_500, 4000, 10_500, 6000, 4));
		final AiLearned.Route jumped = route(jump);
		check("".equals(AiLearned.junkWhy(through)), "no wall - the route is not junk");
		// ADR-0126: a trail that ends above its goal (the basement of the Ivory Tower) is no way to it.
		check(!AiLearned.endsAbove(through), "a trail on the floor of the goal is a way");
		check(AiLearned.endsAbove(new AiLearned.Route("t", 0, 500, 0, -5260, "b", "bot", 0, List.of(new int[] { 0, 0, -3700 }, new int[] { 100, 0, -3760 }, new int[] { 500, 0, -5260 }))), "the last leg is a drop of 1 500 - no way");
		check(AiLearned.endsAbove(new AiLearned.Route("t", 0, 500, 0, -5260, "b", "bot", 0, List.of(new int[] { 0, 0, -3700 }, new int[] { 490, 0, -3760 }))), "ends above the goal - no way");
		check(!AiLearned.endsAbove(new AiLearned.Route("t", 0, 3000, 0, -5260, "b", "bot", 0, List.of(new int[] { 0, 0, -3700 }, new int[] { 3000, 0, -5260 }))), "a long slope down - a way");
		final AiLearned.Route walled = add("Walled", line(10_000, 0, 10_000, 3000, 6));
		check(AiLearned.wayTo(10_000, 0, 10_000, 3000) != null, "no wall - wayTo takes the learned route");
		AiWalls.set(List.of(new AiRoutes.RouteEdit("w1", "wall", new int[][]
		{
			{
				9000,
				1500,
				0
			},
			{
				11_000,
				1500,
				0
			}
		}, false, "", "")));
		check(AiWalls.any(), "AiWalls took the wall");
		check("WALL".equals(AiLearned.junkWhy(through)), "a walk through the wall - WALL, got " + AiLearned.junkWhy(through));
		check("".equals(AiLearned.junkWhy(jumped)), "a teleport jump over the wall is not a walk through it");
		check(AiLearned.wayTo(10_000, 0, 10_000, 3000) == null, "wayTo skips the route through the wall");
		check(!AiLearned.hasRouteTo(10_000, 3000), "hasRouteTo: a route through the wall is no way");
		check(AiLearned.entryTo(10_000, 3000) == null, "entryTo: a route through the wall is no way");
		check(AiLearned.taughtBy(10_000, 3000) == null, "taughtBy: a route through the wall is no way");
		check(AiLearned.routes().contains(walled), "the route through the wall is kept");
		final Map<String, Integer> counts = AiLearned.junkCounts();
		check(counts.get("WALL") >= 1, "junkCounts sees the wall route: " + counts);
		AiWalls.set(List.of());
		check(!AiWalls.any() && (AiLearned.wayTo(10_000, 0, 10_000, 3000) != null), "the wall removed - wayTo takes it again");
		check(AiLearned.hasRouteTo(10_000, 3000) && (AiLearned.entryTo(10_000, 3000) != null) && "Tester".equals(AiLearned.taughtBy(10_000, 3000)), "the wall removed - hasRouteTo / entryTo / taughtBy see the route");
		final Map<String, Integer> c0 = AiLearned.junkCounts();
		check(c0.get("total") == AiLearned.routeCount(), "junkCounts total = routes");
		check(c0.get("junk") == (c0.get("SHORT") + c0.get("ON_GRAPH") + c0.get("WALL")), "junk = SHORT + ON_GRAPH + WALL");
		add("Short", line(70_000, 0, 70_600, 0, 2));
		add("OnGraph", line(100, 50, 2900, -50, 6));
		final Map<String, Integer> c1 = AiLearned.junkCounts();
		check((c1.get("SHORT") == (c0.get("SHORT") + 1)) && (c1.get("ON_GRAPH") == (c0.get("ON_GRAPH") + 1)) && (c1.get("junk") == (c0.get("junk") + 2)), "junkCounts: one SHORT and one ON_GRAPH more: " + c0 + " -> " + c1);
	}

	private static void remove() throws Exception
	{
		final List<AiLearned.Route> all = AiLearned.routes();
		final int before = all.size();
		final List<String> keys = new ArrayList<>(Arrays.asList(AiLearned.key(all.get(0)), AiLearned.key(all.get(1)), "1:2:3"));
		check(AiLearned.key(all.get(0)).equals(all.get(0).time() + ":" + all.get(0).x() + ":" + all.get(0).y()), "key is time:x:y");
		final int writes = AiLearned.routeWrites();
		check(AiLearned.removeRoutes(keys) == 2, "two of three keys deleted, the unknown one skipped");
		check((AiLearned.routeWrites() - writes) == 1, "bulk delete - one write");
		check(AiLearned.routeCount() == (before - 2), "two routes fewer");
		check(routesInFile() == AiLearned.routeCount(), "the file has the routes left");
		check(AiLearned.removeRoutes(List.of("nope")) == 0, "nothing known - nothing deleted");
		check(AiLearned.routeWrites() == (writes + 1), "nothing deleted - no write");
	}

	private static void deferred() throws Exception
	{
		AiLearned.flush();
		_now += 100_000;
		final int w0 = AiLearned.routeWrites();
		final int inFile = routesInFile();
		add("DA", line(300_000, 0, 300_000, 2000, 8));
		check(AiLearned.routeWrites() == (w0 + 1), "a route after 30 s of quiet is written at once");
		check(routesInFile() == (inFile + 1), "the file has it");
		_now += 1000;
		add("DB", line(301_000, 0, 301_000, 2000, 8));
		check((AiLearned.routeWrites() == (w0 + 1)) && (routesInFile() == (inFile + 1)), "the next one within 30 s waits");
		_now += 20_000;
		AiLearned.tick(_now);
		check(routesInFile() == (inFile + 1), "21 s after the write - still waits");
		_now += 10_000;
		AiLearned.tick(_now);
		check((AiLearned.routeWrites() == (w0 + 2)) && (routesInFile() == (inFile + 2)), "31 s after the write - written");
		AiLearned.tick(_now + 60_000);
		check(AiLearned.routeWrites() == (w0 + 2), "nothing changed - no write");
		_now += 1000;
		add("DC", line(302_000, 0, 302_000, 2000, 8));
		check(routesInFile() == (inFile + 2), "DC waits");
		AiLearned.flush();
		check(routesInFile() == (inFile + 3), "flush (the shutdown hook) writes what waits");
		_now += 1000;
		add("DD", line(303_000, 0, 303_000, 2000, 8));
		AiLearned.Route dd = null;
		for (AiLearned.Route r : AiLearned.routes())
		{
			if ("DD".equals(r.to()))
			{
				dd = r;
			}
		}
		check((dd != null) && AiLearned.removeRoute(dd), "the editor deletes one route");
		check(routesInFile() == (inFile + 3), "an editor deletion is written at once (DD added and deleted)");
		// The writer on (the server): the bot's thread only raises the flag. A writer thread that never runs - no race.
		saver(AiLearned.class, new Thread(() ->
		{
		}));
		AiLearned._writer = true;
		_now += 100_000;
		final int w1 = AiLearned.routeWrites();
		final int f1 = routesInFile();
		add("DE", line(304_000, 0, 304_000, 2000, 8));
		check((AiLearned.routeWrites() == w1) && (routesInFile() == f1), "writer on: the bot's thread does not write (though the write is due)");
		AiLearned.tick(_now);
		check((AiLearned.routeWrites() == (w1 + 1)) && (routesInFile() == (f1 + 1)), "writer on: the writer's tick writes");
		AiLearned._writer = false;
		saver(AiLearned.class, null);
		// A failed write keeps the flag up (learned_routes.json is a folder for a moment).
		final Path block = ROUTES.resolve("block");
		Files.deleteIfExists(ROUTES);
		Files.createDirectories(block);
		_now += 100_000;
		final int w2 = AiLearned.routeWrites();
		add("DF", line(305_000, 0, 305_000, 2000, 8));
		check(AiLearned.routeWrites() == w2, "the write failed - not counted");
		Files.delete(block);
		Files.delete(ROUTES);
		_now += 10_000;
		AiLearned.tick(_now);
		check(!Files.exists(ROUTES), "after a failure the next try waits the usual 30 s");
		_now += 21_000;
		AiLearned.tick(_now);
		check((AiLearned.routeWrites() == (w2 + 1)) && (routesInFile() == AiLearned.routeCount()), "after a failure the flag stays up - the next try writes every route");
	}

	/** Sets the writer thread field of AiLearned / AiHotspots (a thread that never runs = the writer is there, no race). */
	private static void saver(Class<?> owner, Thread thread) throws Exception
	{
		final java.lang.reflect.Field field = owner.getDeclaredField("_saver");
		field.setAccessible(true);
		field.set(null, thread);
	}

	// ---------------------------------------------------------------- hot spots

	private static void spots() throws Exception
	{
		freshSpots();
		final long t0 = _now;
		final int w0 = AiHotspots.writes();
		AiHotspots.note("Alpha", AiHotspots.Why.BOUNCES, 1000, 1000, -3000, "Gatekeeper");
		check(total() == 1, "a first case makes a spot");
		check(AiHotspots.writes() == (w0 + 1), "the first case is written at once (no write for 60 s before)");
		_now += 10_000;
		AiHotspots.note("Alpha", AiHotspots.Why.FROZEN, 1010, 1010, -3000, "");
		final String id = (1000 >> 8) + ":" + (1000 >> 8) + ":" + (-3000 >> 8);
		check(AiData.getInt(spot(id), "count") == 1, "the same bot in the same cell within 60 s - no new case");
		AiHotspots.note("Beta", AiHotspots.Why.CAUGHT, 1020, 1020, -3000, "");
		check((AiData.getInt(spot(id), "count") == 2) && (AiData.getInt(spot(id), "bots") == 2), "another bot - a case, 2 bots");
		check(AiHotspots.writes() == (w0 + 1), "within 60 s - no write");
		_now += 51_000;
		AiHotspots.note("Alpha", AiHotspots.Why.REPEATED, 1015, 1000, -3000, ""); // 1015 >> 8 == 3: still the cell of the first case (1024 is the border).
		final Object s = spot(id);
		check((AiData.getInt(s, "count") == 3) && (AiData.getInt(s, "bots") == 2), "the same bot after 60 s - a case, still 2 bots");
		check(AiHotspots.writes() == (w0 + 2), "61 s after the write - written");
		final Object why = AiData.get(s, "why");
		check((AiData.getInt(why, "BOUNCES") == 1) && (AiData.getInt(why, "CAUGHT") == 1) && (AiData.getInt(why, "REPEATED") == 1) && (AiData.get(why, "FROZEN") == null), "cases by reason: " + AiHotspots.json());
		check((AiData.getInt(s, "x") == 1000) && (AiData.getInt(s, "y") == 1000) && (AiData.getInt(s, "z") == -3000), "the spot keeps the place of its first case");
		check(((long) AiData.getDouble(s, "first") == t0) && ((long) AiData.getDouble(s, "last") == _now), "first and last time");
		check("Gatekeeper".equals(AiData.getString(s, "goal", "")), "an empty goal does not wipe the last one");
		AiHotspots.note("Alpha", AiHotspots.Why.BOUNCES, 1300, 1000, -3000, "Smith");
		check(total() == 2, "the next cell is another spot");
		// The file round trip.
		AiHotspots.flush();
		final String text = Files.readString(HS_FILE, StandardCharsets.UTF_8);
		check(text.startsWith("{\"format\":1,"), "format first: " + text.substring(0, Math.min(40, text.length())));
		final String before = AiHotspots.json();
		AiHotspots.load();
		check(before.equals(AiHotspots.json()), "the spots come back from the file as they were");
		// Dismissal.
		final String other = (1300 >> 8) + ":" + (1000 >> 8) + ":" + (-3000 >> 8);
		final int w1 = AiHotspots.writes();
		final Object done = AiData.parseJson(AiHotspots.dismiss(Map.of("id", other)));
		check((AiData.getInt(done, "removed") == 1) && (total() == 1) && (spot(other) == null), "dismiss takes the spot off: " + done);
		check((AiHotspots.writes() == (w1 + 1)) && (AiData.getList(AiData.parseJson(Files.readString(HS_FILE, StandardCharsets.UTF_8)), "spots").size() == 1), "a dismissal is written at once");
		final Object none = AiData.parseJson(AiHotspots.dismiss(Map.of("id", "9:9:9")));
		check((AiData.getInt(none, "removed") == 0) && (AiData.getList(none, "missing").size() == 1), "an unknown id is missing");
		// The writer on (the server): the bot's thread (AiMove) only raises the flag. A writer thread that never runs - no race.
		saver(AiHotspots.class, new Thread(() ->
		{
		}));
		AiHotspots._writer = true;
		_now += 120_000;
		final int w2 = AiHotspots.writes();
		AiHotspots.note("Zeta", AiHotspots.Why.BOUNCES, 9000, 9000, 0, "");
		check((total() == 2) && (AiHotspots.writes() == w2), "writer on: the bot's thread does not write (though the write is due)");
		AiHotspots.tick(_now);
		check(AiHotspots.writes() == (w2 + 1), "writer on: the writer's tick writes");
		AiHotspots._writer = false;
		saver(AiHotspots.class, null);
		// A failed write keeps the flag up (the file is a folder for a moment).
		final Path blocked = HS_DIR.resolve("blocked");
		Files.createDirectories(blocked.resolve("x"));
		AiHotspots._file = blocked;
		_now += 120_000;
		final int w3 = AiHotspots.writes();
		AiHotspots.note("Eta", AiHotspots.Why.BOUNCES, 11_000, 11_000, 0, "");
		check(AiHotspots.writes() == w3, "the write failed - not counted");
		AiHotspots._file = HS_FILE;
		Files.delete(blocked.resolve("x"));
		Files.delete(blocked);
		AiHotspots.tick(_now + 30_000);
		check(AiHotspots.writes() == w3, "after a failure the next try waits the usual 60 s");
		AiHotspots.tick(_now + 61_000);
		final String eta = (11_000 >> 8) + ":" + (11_000 >> 8) + ":0";
		boolean saved = false;
		for (Object o : AiData.getList(AiData.parseJson(Files.readString(HS_FILE, StandardCharsets.UTF_8)), "spots"))
		{
			saved |= eta.equals(AiData.getString(o, "id", ""));
		}
		check((AiHotspots.writes() == (w3 + 1)) && saved, "after a failure the flag stays up - the next try writes the spot");
	}

	private static void limit() throws Exception
	{
		freshSpots();
		final int max = AiHotspots.MAX_SPOTS;
		AiHotspots.note("A", AiHotspots.Why.BOUNCES, 10, 50_000, 0, "");
		AiHotspots.note("B", AiHotspots.Why.BOUNCES, 10, 50_000, 0, "");
		for (int i = 1; i < max; i++)
		{
			_now++;
			AiHotspots.note("A", AiHotspots.Why.BOUNCES, (i * 256) + 10, 50_000, 0, "");
		}
		check(total() == max, "the spots fill up to " + max);
		_now++;
		AiHotspots.note("A", AiHotspots.Why.BOUNCES, (max * 256) + 10, 50_000, 0, "");
		final int cy = 50_000 >> 8;
		check(total() == max, "a new spot over the limit keeps " + max);
		check((spot("0:" + cy + ":0") != null) && (spot("1:" + cy + ":0") == null) && (spot(max + ":" + cy + ":0") != null), "the oldest spot with one case went, the older one with two cases stayed");
		freshSpots();
		for (int i = 0; i < max; i++)
		{
			_now++;
			AiHotspots.note("A", AiHotspots.Why.BOUNCES, (i * 256) + 10, 60_000, 0, "");
			AiHotspots.note("B", AiHotspots.Why.BOUNCES, (i * 256) + 10, 60_000, 0, "");
		}
		_now++;
		AiHotspots.note("A", AiHotspots.Why.BOUNCES, (max * 256) + 10, 60_000, 0, "");
		final int cy2 = 60_000 >> 8;
		check((total() == max) && (spot("0:" + cy2 + ":0") == null) && (spot("1:" + cy2 + ":0") != null) && (spot(max + ":" + cy2 + ":0") != null), "no spot with one case - the oldest one went");
	}

	private static void files() throws Exception
	{
		freshSpots();
		final String newer = "{\"format\":2,\"spots\":[{\"id\":\"1:1:1\",\"x\":300,\"y\":300,\"z\":300,\"count\":5}]}";
		Files.writeString(HS_FILE, newer, StandardCharsets.UTF_8);
		AiHotspots.load();
		check(total() == 0, "format 2 - not read");
		AiHotspots.note("Alpha", AiHotspots.Why.BOUNCES, 5000, 5000, 0, "");
		check(total() == 1, "format 2 - the spots live in memory");
		AiHotspots.flush();
		_now += 120_000;
		AiHotspots.tick(_now);
		check(newer.equals(Files.readString(HS_FILE, StandardCharsets.UTF_8)), "format 2 - the file is never touched");
		Files.writeString(HS_FILE, "{broken", StandardCharsets.UTF_8);
		AiHotspots.load();
		final Path bad = HS_DIR.resolve("hotspots.json.bad-" + _now);
		check(!Files.exists(HS_FILE) && Files.exists(bad), "a broken file is renamed .bad-<time>");
		check(total() == 0, "a broken file - the spots start empty");
		AiHotspots.note("Alpha", AiHotspots.Why.BOUNCES, 5000, 5000, 0, "");
		AiHotspots.flush();
		check(Files.exists(HS_FILE) && "{broken".equals(Files.readString(bad, StandardCharsets.UTF_8)), "a new file is written, the broken one kept");
	}

	// ---------------------------------------------------------------- jitter

	private static void detector()
	{
		check(AiHotspots.jitter(track(1000, 0, 0, 60, 0, 60, 0, 60, 0, 60), 5000, 0), "a zigzag on the spot - a case");
		check(!AiHotspots.jitter(track(1000, 0, 0, 100, 200, 300, 400, 500, 600, 700), 5000, 0), "straight walking - none");
		check(!AiHotspots.jitter(track(1000, 0, 0, 60, 20, 80, 40, 100, 60, 120, 80, 140), 5000, 0), "a zigzag that gets 140 closer to the goal - none");
		check(!AiHotspots.jitter(track(1000, 0, 100, 103, 100, 98, 100, 105, 100, 100), 5000, 0), "standing (moves below 16) - none");
		check(AiHotspots.jitter(track(1000, 0, 0, 60, 0, 60, 0, 60, 0, 60), 30, 5000), "a narrow zigzag across the way to the goal - a case");
		check(!AiHotspots.jitter(track(1000, 0, 0, 400, 0, 400, 0, 400, 0, 400), 200, 5000), "a wide zigzag (radius 200) - none");
		check(!AiHotspots.jitter(track(3000, 0, 0, 60, 0, 60, 0, 60), 5000, 0), "turns spread beyond 10 s - none");
		check(!AiHotspots.jitter(track(1000, 0, 0, 60, 0, 60, 0), 5000, 0), "3 turns - none");
		check(AiHotspots.jitter(track(1000, 0, 0, 60, 0, 60, 0, 60), 5000, 0), "4 turns - a case");
		check(!AiHotspots.jitter(track(1000, 0, 0, 10, 0, 10, 0, 10, 0, 10), 5000, 0), "steps of 10 - not steps");
		check(!AiHotspots.jitter(track(1000, 0, 0, 60), 5000, 0), "two places - none");
	}

	private static void sampled() throws Exception
	{
		freshSpots();
		final long t0 = _now + 1_000_000;
		for (int i = 0; i < 12; i++)
		{
			AiHotspots.sample("Delta", 20_000 + ((i % 2) * 60), 20_000, 0, 30_000, 20_000, t0 + (i * 1000L), "Goal");
		}
		final String id = (20_000 >> 8) + ":" + (20_000 >> 8) + ":0";
		final Object s = spot(id);
		check((s != null) && (AiData.getInt(AiData.get(s, "why"), "JITTER") == 1), "sample: a zigzag makes one JITTER case (the second within 60 s is the same case): " + AiHotspots.json());
		check((s != null) && "Goal".equals(AiData.getString(s, "goal", "")), "the JITTER case keeps the goal");
		for (int i = 0; i < 12; i++)
		{
			AiHotspots.sample("Echo", 40_000 + (i * 100), 20_000, 0, 50_000, 20_000, t0 + (i * 1000L), "Goal");
		}
		check(total() == 1, "sample: straight walking makes no case");
		for (int i = 0; i < 12; i++)
		{
			AiHotspots.sample("Delta", 20_000 + ((i % 2) * 60), 20_000, 0, 30_000, 20_000, t0 + 61_000 + (i * 1000L), "Goal");
		}
		check(AiData.getInt(AiData.get(spot(id), "why"), "JITTER") == 2, "the same bot after 60 s - a second case (the window started empty after the first)");
	}

	private static void sick() throws Exception
	{
		freshSpots();
		for (int i = 0; i < 10; i++)
		{
			AiWorldHealth.frozen("frozen" + i, _now);
		}
		check(AiWorldHealth.sick(), "10 frozen bots - the world is sick");
		AiHotspots.note("Gamma", AiHotspots.Why.FROZEN, 7000, 7000, 0, "");
		for (int i = 0; i < 8; i++)
		{
			AiHotspots.sample("Gamma", 9000 + ((i % 2) * 60), 9000, 0, 15_000, 9000, _now + (i * 1000L), "");
		}
		check(total() == 0, "a sick world - no case");
		AiWorldHealth.check(_now + 400_000);
		check(!AiWorldHealth.sick(), "the frozen window passed - healthy");
		AiHotspots.note("Gamma", AiHotspots.Why.FROZEN, 7000, 7000, 0, "");
		check(total() == 1, "a healthy world - a case");
	}
}
