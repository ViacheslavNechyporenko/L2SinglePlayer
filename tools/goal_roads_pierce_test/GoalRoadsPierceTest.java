/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * E10, step 5: the server pierces a road to a goal the bots do not reach - checked without the game on a synthetic road graph with the
 * search replaced (AiGoalRoadsPierce._search): the goal keys, merged requests, the anchors of the offline tool (hubs, nodes of the main
 * component, the fallback), the pause x3 after every search, found -> proved, three different bots -> failed (one bot three times - not),
 * the next anchor after a failure, the counters of a KB road and its switch off, the found file (write, restart, a failed write keeps the
 * flag, a KB road hides a found one, a failed road is kept but not used), lab bots, a sick world, life.ini GoalRoads = false, the walking
 * costs dropped at most once a minute, the hop rule; the wiring of AiMove / AiGoalRoadsPierce / AiGoalRoadsFile by the text of src\aibots
 * with corruptions of copies that the checks must catch. Run from an empty folder; the project root is the only argument.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.regex.Pattern;

public final class GoalRoadsPierceTest
{
	private static int _checks;
	private static final List<String> FAILED = new ArrayList<>();
	private static final List<String> LOGS = new ArrayList<>();
	private static final List<Logger> HELD = new ArrayList<>();

	/** The harness clock, ms. */
	private static long _now = 1_000_000_000L;
	private static volatile boolean _sickNow;
	private static final List<Long> SLEPT = new ArrayList<>();
	/** The searches made: "x,y -> gx,gy". */
	private static final List<String> SEARCHES = new ArrayList<>();
	/** Anchor "x,y" -> verdict other than OK for the goal "gx,gy" (key "x,y>gx,gy"). */
	private static final Map<String, String> VERDICT = new HashMap<>();
	private static final long SEARCH_MS = 7;
	/** Becomes sick during the n-th next search (0 - never). */
	private static int _sickAfter;

	/** TownA (0, 0) - ArrA (10000, 0) - Mid (15000, 2000) - Far (20000, 0); Island (50000, 0) without an edge. */
	static final String GRAPH = "{\"nodes\":[[0,\"town\",0,0,0,0,\"TownA\"],[1,\"arrival\",10000,0,0,0,\"ArrA\"],[2,\"spot\",15000,2000,0,7,\"Mid\"],[3,\"spot\",20000,0,0,8,\"Far\"],[4,\"spot\",50000,0,0,9,\"Island\"]],\"edges\":[" //
		+ "{\"a\":0,\"b\":1,\"len\":10000,\"pts\":[[0,0,0],[10000,0,0]],\"back\":[[10000,0,0],[0,0,0]]}," //
		+ "{\"a\":1,\"b\":2,\"len\":5385,\"pts\":[[10000,0,0],[15000,2000,0]],\"back\":[[15000,2000,0],[10000,0,0]]}," //
		+ "{\"a\":2,\"b\":3,\"len\":5385,\"pts\":[[15000,2000,0],[20000,0,0]],\"back\":[[20000,0,0],[15000,2000,0]]}]}";

	/** The goal of the most checks: an NPC 7211 from ArrA, 15232 from TownA, 4123 from Mid. */
	static final int[] X = { 14000, 6000, 0 };

	private GoalRoadsPierceTest()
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
			listen();
			Files.createDirectories(Path.of("data", "aibots", "kb"));
			seams();
			AiRoutes.load(AiData.parseJson(GRAPH));
			AiGoalRoads.load(Path.of("none_kb.json"), Path.of("found.json"));
			hopRule();
			anchors();
			requests();
			pierceAndPause();
			costsOnceAMinute();
			provedAndFailed();
			kbCounters();
			fileRoundTrip();
			labSickOff();
			wiring(root);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			check(false, "no exception: " + t);
		}
		if (FAILED.isEmpty() && (_checks > 0))
		{
			System.out.println("GOAL ROADS PIERCE TEST ALL OK (" + _checks + ")");
			System.exit(0);
		}
		System.out.println("GOAL ROADS PIERCE TEST FAILED (" + FAILED.size() + " of " + _checks + ")");
		System.exit(1);
	}

	// ---------------------------------------------------------------- set-up

	private static void listen()
	{
		final Handler h = new Handler()
		{
			@Override
			public void publish(LogRecord r)
			{
				synchronized (LOGS)
				{
					LOGS.add(r.getMessage());
				}
			}

			@Override
			public void flush()
			{
			}

			@Override
			public void close()
			{
			}
		};
		for (Class<?> c : new Class<?>[] { AiGoalRoads.class, AiGoalRoadsFile.class, AiGoalRoadsPierce.class })
		{
			final Logger logger = Logger.getLogger(c.getName());
			logger.addHandler(h);
			HELD.add(logger);
		}
	}

	private static int logged(String what)
	{
		synchronized (LOGS)
		{
			int n = 0;
			for (String s : LOGS)
			{
				n += (s != null) && s.contains(what) ? 1 : 0;
			}
			return n;
		}
	}

	private static void seams()
	{
		AiGoalRoadsPierce._threads = false;
		AiGoalRoadsFile._writer = false;
		AiGoalRoadsFile._foundFile = Path.of("found.json");
		AiGoalRoadsFile._clock = () -> _now;
		AiGoalRoadsPierce._clock = () -> _now;
		AiGoalRoadsPierce._sick = () -> _sickNow;
		AiGoalRoadsPierce._lab = name -> name.startsWith("Ql");
		AiGoalRoadsPierce._sleep = ms -> SLEPT.add(ms);
		AiGoalRoadsPierce._hop = (a, b) -> true;
		AiGoalRoadsPierce._search = (fx, fy, fz, gx, gy, gz) ->
		{
			SEARCHES.add(fx + "," + fy + " -> " + gx + "," + gy);
			if ((_sickAfter > 0) && (--_sickAfter == 0))
			{
				_sickNow = true;
			}
			final String v = VERDICT.get(fx + "," + fy + ">" + gx + "," + gy);
			if (v != null)
			{
				return new AiGoalRoadsPierce.Attempt(null, v, SEARCH_MS);
			}
			final List<int[]> pts = new ArrayList<>();
			pts.add(new int[] { fx, fy, fz });
			pts.add(new int[] { (fx + gx) / 2, ((fy + gy) / 2) + 300, (fz + gz) / 2 });
			pts.add(new int[] { gx + 50, gy, gz });
			return new AiGoalRoadsPierce.Attempt(pts, "OK", SEARCH_MS);
		};
	}

	/** A walk along the road (every point, one step beside it) - the bot went along it. */
	private static List<int[]> along(AiGoalRoads.Road r)
	{
		final List<int[]> t = new ArrayList<>();
		for (int[] p : r.pts())
		{
			t.add(new int[] { p[0] + 30, p[1], p[2] });
		}
		return t;
	}

	private static AiGoalRoadsPierce.Found foundOf(String key)
	{
		for (AiGoalRoadsPierce.Found f : AiGoalRoadsPierce.found())
		{
			if (f.road.key().equals(key))
			{
				return f;
			}
		}
		return null;
	}

	private static int foundCount(String key, String state)
	{
		int n = 0;
		for (AiGoalRoadsPierce.Found f : AiGoalRoadsPierce.found())
		{
			n += f.road.key().equals(key) && ((state == null) || state.equals(f.state)) ? 1 : 0;
		}
		return n;
	}

	/** Pierces whatever is queued now (one step per request), the clock moved 1 s per step. */
	private static void drain()
	{
		for (int i = 0; (i < 20) && AiGoalRoadsPierce.step(_now); i++)
		{
			_now += 1000;
		}
	}

	// ---------------------------------------------------------------- the hop rule and the anchors

	static void hopRule()
	{
		final List<int[]> ok = List.of(new int[] { 0, 0, 0 }, new int[] { 2000, 0, 0 }, new int[] { 4000, 0, 0 });
		check(AiGoalRoadsPierce.fault(ok, 4100, 0, 0) == null, "hop rule: hops of 2000, the end 100 from the goal - a road");
		check("HOP".equals(AiGoalRoadsPierce.fault(List.of(new int[] { 0, 0, 0 }, new int[] { AiMove.HOP + 1, 0, 0 }), AiMove.HOP + 1, 0, 0)), "hop rule: a hop longer than AiMove.HOP (" + AiMove.HOP + ") - HOP");
		check("END".equals(AiGoalRoadsPierce.fault(ok, 4200, 0, 0)), "hop rule: the end 200 from the goal - END");
		check("END".equals(AiGoalRoadsPierce.fault(ok, 4000, 0, 250)), "hop rule: the end 250 below the goal - END");
		AiGoalRoadsPierce._hop = (a, b) -> a[0] != 2000;
		check("HOP".equals(AiGoalRoadsPierce.fault(ok, 4000, 0, 0)), "hop rule: a hop the walking rule does not pass - HOP");
		AiGoalRoadsPierce._hop = (a, b) -> true;
		final List<int[]> w = AiGoalRoadsPierce.walk(new int[] { 1, 2, 3 }, List.of(new int[] { 1, 2, 3 }, new int[] { 5, 5, 5 }, new int[] { 5, 5, 5 }));
		check((w.size() == 2) && (w.get(1)[0] == 5), "walk: the anchor first, repeats dropped (" + w.size() + " points)");
	}

	static void anchors()
	{
		final List<AiGoalRoadsPierce.Cand> c = AiGoalRoadsPierce.candidates(X[0], X[1]);
		final List<String> got = new ArrayList<>();
		for (AiGoalRoadsPierce.Cand a : c)
		{
			got.add(a.group() + ":" + a.name());
		}
		check(got.equals(List.of("hub:ArrA", "hub:TownA", "node:Mid")), "anchors: two hubs nearest first, then the nodes of the main component within 8000 (hubs not twice): " + got);
		final List<String> far = new ArrayList<>();
		for (AiGoalRoadsPierce.Cand a : AiGoalRoadsPierce.candidates(50500, 500))
		{
			far.add(a.group() + ":" + a.name());
		}
		check(far.equals(List.of("nodefar:Far", "nodefar:Mid")), "anchors: nothing near but Island (not the main component) - the fallback within 40000: " + far);
		check(AiGoalRoadsPierce.candidates(500000, 500000).isEmpty(), "anchors: nothing within 40000 - none");
	}

	// ---------------------------------------------------------------- requests

	static void requests()
	{
		check("npc:30001@14000,6000,0".equals(AiGoalRoadsPierce.key(30001, "zone:5#2", 14000, 6000, 0)), "key: an NPC - npc:<id>@x,y,z");
		check("zone:5#2".equals(AiGoalRoadsPierce.key(0, "zone:5#2", 1, 2, 3)), "key: a spot of a zone - its place key");
		check("xyz:1,2,3".equals(AiGoalRoadsPierce.key(0, null, 1, 2, 3)), "key: else xyz:x,y,z");
		check(AiGoalRoads.request(X[0], X[1], X[2], 30001, "Goal", null, "Ann", "given up", null, true), "request: a goal without a road is queued");
		check(!AiGoalRoads.request(X[0], X[1], X[2], 30001, "Goal", null, "Bob", "REPEATED", null, true), "request: the same goal from another bot is merged");
		check(!AiGoalRoads.request(X[0], X[1], X[2], 30001, "Goal", null, "Ann", "out of budget", null, false), "request: and again from the first bot");
		check(AiGoalRoadsPierce.queued().equals(List.of("npc:30001@14000,6000,0")), "request: one entry in the queue: " + AiGoalRoadsPierce.queued());
		check(!AiGoalRoads.request(30000, 30000, 0, 0, "", null, "QlTest01", "given up", null, true) && (AiGoalRoadsPierce.queued().size() == 1), "request: a lab bot queues nothing");
	}

	static void pierceAndPause()
	{
		VERDICT.put("0,0>14000,6000", "BUDGET"); // TownA does not reach X within the budget.
		SLEPT.clear();
		SEARCHES.clear();
		final int before = logged("GOAL ROAD found");
		check(AiGoalRoadsPierce.step(_now), "pierce: the step takes the goal");
		check(SEARCHES.size() == 3, "pierce: one search from each of the 3 anchors: " + SEARCHES);
		check(SLEPT.equals(List.of(3 * SEARCH_MS, 3 * SEARCH_MS, 3 * SEARCH_MS)), "pause: after every search 3 x its time: " + SLEPT);
		final List<AiGoalRoadsPierce.Found> f = AiGoalRoadsPierce.found();
		check((f.size() == 2) && (foundCount("npc:30001@14000,6000,0", "found") == 2), "pierce: the hub ArrA and the node Mid give roads, TownA (out of budget) none: " + f.size());
		check(AiGoalRoads.has(X[0], X[1], X[2]) && (AiGoalRoads.roads(X[0], X[1], X[2]).size() == 2), "found: the roads are used at once (the snapshot of every bot)");
		check(!AiGoalRoads.exits(X[0], X[1], X[2]).isEmpty(), "found: the roads are ways out of the graph (anchored)");
		check(logged("GOAL ROAD found") == (before + 2), "log: one GOAL ROAD found line per road");
		check("Ann".equals(f.get(0).by) && (f.get(0).time == _now) && "npc".equals(f.get(0).road.kind()) && (f.get(0).road.ref() == 30001), "found: by the bot that asked, at the time, kind npc, ref 30001");
		check(AiGoalRoadsPierce.queued().isEmpty() && !AiGoalRoadsPierce.step(_now), "pierce: the queue is empty, the step idles");
		check(!AiGoalRoads.request(X[0], X[1], X[2], 30001, "Goal", null, "Cid", "given up", null, false), "request: a goal with a road is not queued again");
		// A goal no anchor reaches: tried, not again for 6 h.
		final int[] y = { 12000, -5000, 0 };
		for (AiGoalRoadsPierce.Cand c : AiGoalRoadsPierce.candidates(y[0], y[1]))
		{
			VERDICT.put(c.x() + "," + c.y() + ">" + y[0] + "," + y[1], "ISLAND");
		}
		check(AiGoalRoads.request(y[0], y[1], y[2], 0, "", null, "Ann", "given up", null, true), "no way: queued");
		drain();
		check(foundCount("xyz:12000,-5000,0", null) == 0, "no way: nothing found");
		check(!AiGoalRoads.request(y[0], y[1], y[2], 0, "", null, "Ann", "given up", null, true), "no way: not queued again at once");
		_now += AiGoalRoadsPierce.RETRY_MS;
		check(AiGoalRoads.request(y[0], y[1], y[2], 0, "", null, "Ann", "given up", null, true), "no way: queued again after " + (AiGoalRoadsPierce.RETRY_MS / 3_600_000) + " h");
		drain();
		// The world gets sick during a pierce: nothing is changed.
		final int[] s = { 16000, 5000, 0 };
		check(AiGoalRoads.request(s[0], s[1], s[2], 0, "", null, "Ann", "given up", null, true), "sick mid-pierce: queued");
		_sickAfter = 1;
		AiGoalRoadsPierce.step(_now);
		check(_sickNow && (foundCount("xyz:16000,5000,0", null) == 0), "sick mid-pierce: no road taken in");
		_sickNow = false;
		check(AiGoalRoads.request(s[0], s[1], s[2], 0, "", null, "Ann", "given up", null, true), "sick mid-pierce: the goal was not marked as tried - queued again");
		drain();
		check(foundCount("xyz:16000,5000,0", "found") > 0, "sick mid-pierce: pierced when well again");
	}

	/** The walking costs are dropped by the daemon at most once a minute. */
	static void costsOnceAMinute()
	{
		drain();
		AiGoalRoadsPierce.step(_now); // The pending drop of the pierces above.
		final int[] at = { 500, 0, 0 };
		AiRoutes.field(at[0], at[1], at[2]);
		AiRoutes.field(at[0], at[1], at[2]); // The second request keeps it.
		final int built = AiRoutes.fieldsBuilt();
		AiRoutes.field(at[0], at[1], at[2]);
		check(AiRoutes.fieldsBuilt() == built, "costs: the field is kept");
		final long t0 = _now;
		AiGoalRoads.request(17000, 7000, 0, 0, "", null, "Ann", "given up", null, true);
		AiGoalRoadsPierce.step(_now); // Pierced: the drop waits for the minute since the last one.
		check(AiGoalRoadsPierce.costsPending(), "costs: a found road - a drop pending");
		AiGoalRoadsPierce.step(_now + 1);
		AiRoutes.field(at[0], at[1], at[2]);
		final boolean droppedAtOnce = AiRoutes.fieldsBuilt() != built;
		_now = t0 + 30_000;
		AiGoalRoadsPierce.step(_now);
		AiRoutes.field(at[0], at[1], at[2]);
		final boolean droppedAt30 = AiRoutes.fieldsBuilt() != built;
		check(!droppedAtOnce && !droppedAt30 && AiGoalRoadsPierce.costsPending(), "costs: not dropped again within the minute");
		_now = t0 + AiGoalRoadsPierce.RESET_MS + 1;
		AiGoalRoadsPierce.step(_now);
		AiRoutes.field(at[0], at[1], at[2]);
		check((AiRoutes.fieldsBuilt() == (built + 1)) && !AiGoalRoadsPierce.costsPending(), "costs: dropped once after the minute");
		_now += 1000;
	}

	// ---------------------------------------------------------------- proved, failed

	static void provedAndFailed()
	{
		final String kx = "npc:30001@14000,6000,0";
		final AiGoalRoads.Road road = AiGoalRoads.roads(X[0], X[1], X[2]).get(0);
		AiGoalRoads.arrived(X[0], X[1], X[2], List.of(new int[] { X[0], X[1], X[2] }), "Ann");
		check(foundOf(kx).walked == 0, "arrived: a walk of one point (standing at the goal) counts nothing");
		AiGoalRoads.arrived(X[0], X[1], X[2], along(road), "QlTest01");
		check((foundOf(kx).walked == 0) && foundCount(kx, "found") == 2, "arrived: a lab bot changes nothing");
		_sickNow = true;
		AiGoalRoads.arrived(X[0], X[1], X[2], along(road), "Ann");
		_sickNow = false;
		check(foundCount(kx, "proved") == 0, "arrived: in a sick world nothing changes");
		final int proved = logged("GOAL ROAD proved");
		AiGoalRoads.arrived(X[0], X[1], X[2], along(road), "Ann");
		AiGoalRoadsPierce.Found pr = null;
		for (AiGoalRoadsPierce.Found f : AiGoalRoadsPierce.found())
		{
			pr = (f.road.pts() == road.pts()) ? f : pr;
		}
		check((pr != null) && "proved".equals(pr.state) && (pr.walked == 1), "arrived along the road: proved, walked 1");
		check(logged("GOAL ROAD proved") == (proved + 1), "log: one GOAL ROAD proved line");
		AiGoalRoads.arrived(X[0], X[1], X[2], along(road), "Bob");
		check((pr.walked == 2) && (logged("GOAL ROAD proved") == (proved + 1)), "arrived again: walked 2, no second proved line");
		AiGoalRoadsPierce.step(_now);
		check(AiGoalRoads.has(X[0], X[1], X[2]) && (AiGoalRoads.roads(X[0], X[1], X[2]).size() == 2), "proved: still used");

		// A goal with one road: one bot three times - not failed; three different bots - failed, the next anchor is tried.
		final int[] z = { 9000, 7000, 0 }; // ArrA 7071, TownA 11402, Mid 7810.
		VERDICT.put("0,0>9000,7000", "BUDGET");
		VERDICT.put("15000,2000>9000,7000", "ISLAND");
		AiGoalRoads.request(z[0], z[1], z[2], 30002, "Zed", null, "Ann", "given up", null, true);
		drain();
		final String kz = "npc:30002@9000,7000,0";
		check(foundCount(kz, "found") == 1, "one road to Z (from ArrA)");
		final AiGoalRoads.Road rz = AiGoalRoads.roads(z[0], z[1], z[2]).get(0);
		final List<int[]> half = along(rz).subList(0, 2);
		for (int i = 0; i < 3; i++)
		{
			AiGoalRoads.request(z[0], z[1], z[2], 30002, "Zed", null, "Ann", "given up", half, true);
		}
		check((foundOf(kz).failed == 1) && "found".equals(foundOf(kz).state), "one bot three times: counted once, not failed");
		AiGoalRoads.request(z[0], z[1], z[2], 30002, "Zed", null, "Bob", "given up", List.of(new int[] { -9000, -9000, 0 }, new int[] { -9100, -9000, 0 }), true);
		check(foundOf(kz).failed == 1, "a bot whose walk was never on the road is not counted");
		AiGoalRoads.request(z[0], z[1], z[2], 30002, "Zed", null, "QlTest01", "given up", half, true);
		check(foundOf(kz).failed == 1, "a lab bot is not counted");
		AiGoalRoads.request(z[0], z[1], z[2], 30002, "Zed", null, "Bob", "REPEATED", half, true);
		final int failedLines = logged("GOAL ROAD failed");
		AiGoalRoads.request(z[0], z[1], z[2], 30002, "Zed", null, "Cid", "given up", half, true);
		check("failed".equals(foundOf(kz).state) && (foundOf(kz).failedBy.size() == 3), "three different bots, nobody arrived: failed");
		check(logged("GOAL ROAD failed") == (failedLines + 1), "log: one GOAL ROAD failed line");
		check(AiGoalRoadsPierce.queued().contains(kz), "failed: the goal is queued again for the next anchor");
		SEARCHES.clear();
		VERDICT.remove("15000,2000>9000,7000"); // Mid reaches Z now.
		drain();
		check(!AiGoalRoads.roads(z[0], z[1], z[2]).isEmpty() && (AiGoalRoads.roads(z[0], z[1], z[2]).get(0).pts() != rz.pts()), "failed: not used; a road from another anchor is");
		check(!SEARCHES.contains("10000,0 -> 9000,7000"), "failed: its anchor ArrA is not searched again: " + SEARCHES);
		check((foundCount(kz, "failed") == 1) && (foundCount(kz, "found") == 1), "failed: kept in the store next to the new one");
		// A proved road is not failed by bots that do not get through.
		for (String b : List.of("Dan", "Eve", "Fay"))
		{
			AiGoalRoads.request(X[0], X[1], X[2], 30001, "Goal", null, b, "given up", along(road).subList(0, 2), true);
		}
		check("proved".equals(pr.state), "a proved road (walked > 0) is not failed by three bots");
	}

	/** The counters of a KB road; failed - switched off (one log line), the goal pierced, a found road used. */
	static void kbCounters() throws Exception
	{
		final String kk = "npc:30003@11000,-7000,0";
		Files.writeString(Path.of("kb_roads.json"), "{\"format\":1,\"roads\":[{\"id\":5,\"key\":\"" + kk + "\",\"kind\":\"npc\",\"ref\":30003,\"name\":\"Kay\",\"to\":[11000,-7000,0],\"from\":{\"kind\":\"node\",\"name\":\"ArrA\",\"xyz\":[10000,0,0]},\"len\":7100,\"pts\":[[10000,0,0],[10500,-3500,0],[11000,-6950,0]]}]}", StandardCharsets.UTF_8);
		AiGoalRoadsFile.flush();
		AiGoalRoads.load(Path.of("kb_roads.json"), Path.of("found.json"));
		final int[] k = { 11000, -7000, 0 };
		check(AiGoalRoads.has(k[0], k[1], k[2]) && (foundCount("npc:30001@14000,6000,0", "proved") == 1), "kb: the road is used; the found file came back with the load");
		final AiGoalRoads.Road kr = AiGoalRoads.roads(k[0], k[1], k[2]).get(0);
		AiGoalRoads.arrived(k[0], k[1], k[2], along(kr), "Ann");
		check((AiGoalRoadsPierce.stat(kk) != null) && (AiGoalRoadsPierce.stat(kk).walked == 1), "kb: an arrival along it counts in stats");
		// A second KB-like goal that nobody arrives at: three bots switch it off.
		Files.writeString(Path.of("kb_roads.json"), "{\"format\":1,\"roads\":[{\"id\":5,\"key\":\"" + kk + "\",\"kind\":\"npc\",\"ref\":30003,\"name\":\"Kay\",\"to\":[11000,-7000,0],\"from\":{\"kind\":\"node\",\"name\":\"ArrA\",\"xyz\":[10000,0,0]},\"len\":7100,\"pts\":[[10000,0,0],[10500,-3500,0],[11000,-6950,0]]}," //
			+ "{\"id\":6,\"key\":\"zone:7#0\",\"kind\":\"zone\",\"ref\":7,\"name\":\"Pit\",\"to\":[5000,-6000,0],\"from\":{\"kind\":\"node\",\"name\":\"TownA\",\"xyz\":[0,0,0]},\"len\":7810,\"pts\":[[0,0,0],[2500,-3000,0],[4950,-6000,0]]}," //
			+ "{\"id\":7,\"key\":\"npc:30001@14000,6000,0\",\"kind\":\"npc\",\"ref\":30001,\"name\":\"Goal\",\"to\":[14000,6000,0],\"from\":{\"kind\":\"node\",\"name\":\"Far\",\"xyz\":[20000,0,0]},\"len\":8500,\"pts\":[[20000,0,0],[17000,3000,0],[14050,6000,0]]}]}", StandardCharsets.UTF_8);
		AiGoalRoadsFile.flush();
		AiGoalRoads.load(Path.of("kb_roads.json"), Path.of("found.json"));
		final List<AiGoalRoads.Road> xr = AiGoalRoads.roads(X[0], X[1], X[2]);
		check((xr.size() == 1) && "kb".equals(xr.get(0).state()), "kb: a KB road hides the found roads of its key");
		final int[] p = { 5000, -6000, 0 };
		final AiGoalRoads.Road pit = AiGoalRoads.roads(p[0], p[1], p[2]).get(0);
		final List<int[]> on = along(pit).subList(0, 2);
		final int off = logged("switched off");
		for (String b : List.of("Ann", "Bob", "Cid"))
		{
			AiGoalRoads.request(p[0], p[1], p[2], 0, "", "zone:7#0", b, "given up", on, true);
		}
		check(AiGoalRoadsPierce.stat("zone:7#0").off && (AiGoalRoadsPierce.stat("zone:7#0").failedBy.size() == 3), "kb: three different bots, nobody arrived - the key switched off in stats");
		check(logged("switched off") == (off + 1), "kb: one log line for the developer");
		check(AiGoalRoadsPierce.queued().contains("zone:7#0"), "kb: the goal is queued for piercing");
		AiGoalRoadsPierce.step(_now);
		_now += 1000;
		check(foundCount("zone:7#0", "found") > 0, "kb off: a found road of the key");
		final List<AiGoalRoads.Road> pr = AiGoalRoads.roads(p[0], p[1], p[2]);
		check(!pr.isEmpty() && !"kb".equals(pr.get(0).state()), "kb off: the KB road is not used, the found one is (not hidden by the off key)");
		boolean fromTown = false;
		for (AiGoalRoadsPierce.Found f : AiGoalRoadsPierce.found())
		{
			fromTown |= f.road.key().equals("zone:7#0") && (f.road.from()[0] == 0) && (f.road.from()[1] == 0);
		}
		check(!fromTown, "kb off: its anchor TownA is not searched for the goal again");
	}

	// ---------------------------------------------------------------- the file

	static void fileRoundTrip() throws Exception
	{
		_now += AiGoalRoadsFile.WRITE_MS;
		AiGoalRoadsFile.tick(_now);
		check(!AiGoalRoadsFile.dirty() && Files.exists(Path.of("found.json")), "file: written by the tick");
		final String text = Files.readString(Path.of("found.json"), StandardCharsets.UTF_8);
		check(text.contains("\"format\"") && text.contains("\"proved\"") && text.contains("\"failed\"") && text.contains("\"failedBy\"") && text.contains("\"zone:7#0\"") && text.contains("\"off\""), "file: states, failedBy and the stats of the KB keys are in it");
		final List<AiGoalRoadsPierce.Found> before = AiGoalRoadsPierce.found();
		AiGoalRoads.load(Path.of("kb_roads.json"), Path.of("found.json")); // A restart.
		final List<AiGoalRoadsPierce.Found> after = AiGoalRoadsPierce.found();
		boolean same = before.size() == after.size();
		for (int i = 0; same && (i < before.size()); i++)
		{
			final AiGoalRoadsPierce.Found a = before.get(i);
			final AiGoalRoadsPierce.Found b = after.get(i);
			same = a.road.key().equals(b.road.key()) && a.state.equals(b.state) && (a.walked == b.walked) && (a.failed == b.failed) && a.failedBy.equals(b.failedBy) && a.by.equals(b.by) && (a.time == b.time) && (a.road.pts().length == b.road.pts().length);
		}
		check(same, "file: after a restart the same records, states and counters (" + after.size() + ")");
		check(AiGoalRoadsPierce.stat("zone:7#0").off && (AiGoalRoadsPierce.stat("npc:30003@11000,-7000,0").walked == 1), "file: the stats came back");
		final String kz = "npc:30002@9000,7000,0";
		boolean failedUsed = false;
		for (AiGoalRoads.Road r : AiGoalRoads.roads(9000, 7000, 0))
		{
			failedUsed |= "failed".equals(r.state());
		}
		check((foundCount(kz, "failed") == 1) && !failedUsed, "file: a failed road is kept, not used");
		// A failed write keeps the flag.
		Files.writeString(Path.of("blocker"), "a file, not a folder", StandardCharsets.UTF_8);
		AiGoalRoadsFile._foundFile = Path.of("blocker", "found.json");
		final int writes = AiGoalRoadsFile.writes();
		_now += AiGoalRoadsFile.WRITE_MS;
		AiGoalRoads.arrived(X[0], X[1], X[2], along(AiGoalRoads.roads(X[0], X[1], X[2]).get(0)), "Gus");
		check(AiGoalRoadsFile.dirty() && (AiGoalRoadsFile.writes() == writes), "file: a failed write keeps the flag");
		AiGoalRoadsFile._foundFile = Path.of("found.json");
		AiGoalRoadsFile.tick(_now + 1);
		check(AiGoalRoadsFile.dirty(), "file: not written again before " + (AiGoalRoadsFile.WRITE_MS / 1000) + " s");
		_now += AiGoalRoadsFile.WRITE_MS;
		AiGoalRoadsFile.tick(_now);
		check(!AiGoalRoadsFile.dirty() && (AiGoalRoadsFile.writes() == (writes + 1)), "file: written later, the flag dropped");
		check(AiGoalRoadsPierce.stat("npc:30001@14000,6000,0").walked == 1, "file: the arrival of the failed write is in the KB stats");
	}

	// ---------------------------------------------------------------- lab, sick, off

	static void labSickOff()
	{
		final int[] w = { 6000, 6000, 0 };
		_sickNow = true;
		check(!AiGoalRoads.request(w[0], w[1], w[2], 0, "", null, "Ann", "given up", null, true) && AiGoalRoadsPierce.queued().isEmpty(), "sick: no request taken");
		_sickNow = false;
		check(AiGoalRoads.request(w[0], w[1], w[2], 0, "", null, "Ann", "given up", null, true), "well: queued");
		_sickNow = true;
		check(!AiGoalRoadsPierce.step(_now) && (AiGoalRoadsPierce.queued().size() == 1), "sick: the daemon takes no goal");
		final String kz = "npc:30002@9000,7000,0";
		final AiGoalRoads.Road rz = AiGoalRoads.roads(9000, 7000, 0).get(0);
		final int failed = foundOf2(rz).failed;
		AiGoalRoads.request(9000, 7000, 0, 30002, "Zed", null, "Hal", "given up", along(rz).subList(0, 2), true);
		check(foundOf2(rz).failed == failed, "sick: a bot that did not get through is not counted (" + kz + ")");
		_sickNow = false;
		check(AiLife.setValue("GoalRoads", "false"), "(GoalRoads = false)");
		check(!AiGoalRoads.request(7000, 7000, 0, 0, "", null, "Ann", "given up", null, true), "off: no request");
		check(!AiGoalRoadsPierce.step(_now) && (AiGoalRoadsPierce.queued().size() == 1), "off: the daemon takes no goal");
		check(!AiGoalRoads.has(X[0], X[1], X[2]), "off: no road used");
		check(AiLife.setValue("GoalRoads", "true"), "(GoalRoads = true)");
		check(AiGoalRoadsPierce.step(_now) && AiGoalRoadsPierce.queued().isEmpty(), "on again: the waiting goal is pierced");
	}

	private static AiGoalRoadsPierce.Found foundOf2(AiGoalRoads.Road r)
	{
		for (AiGoalRoadsPierce.Found f : AiGoalRoadsPierce.found())
		{
			if (f.road.pts() == r.pts())
			{
				return f;
			}
		}
		throw new IllegalStateException("no record of " + r.key());
	}

	// ---------------------------------------------------------------- wiring by the text, and corruptions

	private static String src(Path root, String file) throws Exception
	{
		return Files.readString(root.resolve("src").resolve("aibots").resolve(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	private static String method(String text, String header)
	{
		final int at = text.indexOf(header);
		if (at < 0)
		{
			return "";
		}
		final int end = text.indexOf("\n\t}\n", at);
		return end < 0 ? text.substring(at) : text.substring(at, end);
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

	/** AiMove: three requests (givenUp, REPEATED before givenUp, out of budget) and the arrival. */
	static boolean moveWired(String move)
	{
		final String given = method(move, "private void givenUp(Player player)");
		final String repeated = method(move, "private boolean repeatedStuck(Player player, long now)");
		final String arrived = method(move, "private void arrived(Player player, Effort effort, long now)");
		final int geo = move.indexOf("_geoGoalFailed = true; // No way on the geodata within the search");
		final String afterGeo = geo < 0 ? "" : move.substring(geo, Math.min(move.length(), geo + 500));
		final boolean three = count(move, "AiGoalRoads.request(") == 3;
		final boolean g = given.contains("AiGoalRoads.request(_gx, _gy, _gz, _npcId, _npcName, null, _bot.getName(), \"given up: \"") && given.contains(", true);");
		final int r = repeated.indexOf("AiGoalRoads.request(_gx, _gy, _gz, _npcId, _npcName, null, _bot.getName(), \"REPEATED: \"");
		final boolean rep = (r > 0) && (r < repeated.indexOf("givenUp(player);"));
		final boolean budget = afterGeo.contains("if (t.budget && t.deadly.isEmpty())") && afterGeo.contains("\"out of budget: \" + _why, null, false);");
		return three && g && rep && budget && arrived.contains("AiGoalRoads.arrived(_gx, _gy, _gz, effort.trail, _bot.getName());");
	}

	/** AiGoalRoadsPierce: logic only; the search as the offline tool; the pause; the daemon of low priority; lab and sick checked. */
	static boolean pierceWired(String pierce)
	{
		final boolean logic = !Pattern.compile("org\\.l2jmobius\\.(?!gameserver\\.aibots\\b)").matcher(pierce).find();
		final boolean search = pierce.contains("AiPath.searchNow(fx, fy, sz, gx, gy, gz, ARRIVE, LIMIT, Set.of())") && pierce.contains("static final int LIMIT = 4_000_000;") && pierce.contains("\"direct\".equals(AiMove.reach(") && pierce.contains("> AiMove.HOP");
		final boolean pause = pierce.contains("_sleep.accept(Math.max(0, a.ms()) * PAUSE_FACTOR);") && pierce.contains("static final int PAUSE_FACTOR = 3;");
		final boolean daemon = pierce.contains("_daemon.setDaemon(true);") && pierce.contains("_daemon.setPriority(Thread.MIN_PRIORITY);");
		final String queue = method(pierce, "static boolean queue(Req r)");
		final boolean guard = queue.contains("_lab.test(r.bot()) || _sick.getAsBoolean()") && method(pierce, "static boolean step(long now)").contains("if (_sick.getAsBoolean() || !AiGoalRoads.on())");
		final boolean reset = method(pierce, "static boolean step(long now)").contains("(now - _lastReset) >= RESET_MS") && pierce.contains("static final long RESET_MS = 60_000;");
		final boolean fail = pierce.contains("static final int FAIL_BOTS = 3;") && pierce.contains("(f.failed >= FAIL_BOTS) && (f.walked == 0)") && pierce.contains("!f.failedBy.add(bot)");
		return logic && search && pause && daemon && guard && reset && fail;
	}

	/** AiGoalRoadsFile: the deferred write - flag, daemon, shutdown hook, a failed write keeps the flag. */
	static boolean fileWired(String file)
	{
		final String flush = method(file, "static void flush()");
		return file.contains("Runtime.getRuntime().addShutdownHook(") && file.contains("_saver.setDaemon(true);") && flush.contains("_dirty = true;") && flush.indexOf("_dirty = false;") < flush.indexOf("_dirty = true;");
	}

	static void wiring(Path root) throws Exception
	{
		final String move = src(root, "AiMove.java");
		final String pierce = src(root, "AiGoalRoadsPierce.java");
		final String file = src(root, "AiGoalRoadsFile.java");
		final String goal = src(root, "AiGoalRoads.java");
		final String manager = src(root, "AiBotManager.java");
		check(moveWired(move), "wiring: AiMove - three AiGoalRoads.request (givenUp, REPEATED before givenUp, out of budget) and AiGoalRoads.arrived");
		check(pierceWired(pierce), "wiring: AiGoalRoadsPierce - no core, searchNow with 4 000 000 cells, the hop rule, pause x3, a low-priority daemon, lab / sick guards, drop once a minute, 3 bots");
		check(fileWired(file), "wiring: AiGoalRoadsFile - deferred write with a daemon and a shutdown hook, a failed write keeps the flag");
		check(!manager.contains("AiGoalRoads"), "wiring: AiBotManager does not start the goal-road threads (lazy start in the family)");
		check(method(goal, "static synchronized void load(Path kbFile, Path foundFile)").contains("AiGoalRoadsPierce.start();"), "wiring: AiGoalRoads.load starts the daemon lazily");
		check(pierce.split("\n").length < 800 && goal.split("\n").length < 800 && file.split("\n").length < 800, "AiGoalRoads / AiGoalRoadsFile / AiGoalRoadsPierce below 800 lines (" + goal.split("\n").length + " / " + file.split("\n").length + " / " + pierce.split("\n").length + ")");
		// Corruptions of copies: every one must be caught.
		check(!moveWired(move.replace("\t\tAiGoalRoads.request(_gx, _gy, _gz, _npcId, _npcName, null, _bot.getName(), \"REPEATED: \"", "\t\t// (")), "corruption caught: REPEATED without a request");
		check(!moveWired(move.replace("AiGoalRoads.arrived(_gx, _gy, _gz, effort.trail, _bot.getName());", "")), "corruption caught: an arrival not counted");
		check(!moveWired(move.replace("if (t.budget && t.deadly.isEmpty())", "if (false)")), "corruption caught: out of budget without a request");
		check(!pierceWired(pierce.replace("_sleep.accept(Math.max(0, a.ms()) * PAUSE_FACTOR);", "_sleep.accept(Math.max(0, a.ms()));")), "corruption caught: no pause x3");
		check(!pierceWired(pierce.replace("_daemon.setPriority(Thread.MIN_PRIORITY);", "")), "corruption caught: the daemon of normal priority");
		check(!pierceWired(pierce.replace("_lab.test(r.bot()) || _sick.getAsBoolean()", "_sick.getAsBoolean()")), "corruption caught: a lab bot queues a goal");
		check(!pierceWired(pierce.replace("(f.failed >= FAIL_BOTS) && (f.walked == 0)", "(f.failed >= FAIL_BOTS)")), "corruption caught: a proved road failed");
		check(!pierceWired(pierce.replace("import java.util.Set;", "import java.util.Set;\nimport org.l2jmobius.gameserver.model.World;")), "corruption caught: a core import in AiGoalRoadsPierce");
		check(!fileWired(file.replace("\t\t\t\t_dirty = true;\n", "")), "corruption caught: a failed write drops the flag");
	}
}
