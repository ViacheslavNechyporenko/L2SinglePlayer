package org.l2jmobius.gameserver.aibots;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.l2jmobius.gameserver.aibots.AiRoutes.Closure;
import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;

/**
 * User quiz 25.12: a monster 8+ levels above the bot is no price of a road but a wall. The pure rules (AiMove, AiPath, AiHunt), a path round a
 * circle on the real geodata, the road graph on a small made-up one (AiRoutes), a bot's own closures on their own clock, the real way of a
 * bot of 42 from Giran to monsters of 33-35, the wiring by the text of the sources and spoiled copies. Arguments: the folder of the module's
 * sources, the geodata folder, an empty folder for the datapack root. The working folder has data\aibots\kb.
 */
public class DeadlyRoadTest
{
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

	public static void main(String[] args) throws Exception
	{
		try
		{
			numbers();
			circles();
			roads();
			party();
			closures();
			packs();
			graph();
			landing();
			geodata(Path.of(args[1]), new File(args[2]));
			world();
			wiring(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			check(false, "an exception: " + t);
		}
		System.out.println(bad == 0 ? "DEADLY ROAD TEST ALL OK (" + ok + ")" : "DEADLY ROAD TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- who is deadly

	private static void numbers()
	{
		System.out.println("--- who is deadly");
		check((AiMove.DEADLY_ABOVE == 8) && (AiMove.DEADLY_MARGIN == 400) && (AiRoutes.DANGER_AVOID == AiMove.DEADLY_ABOVE), "8 levels above, aggro range + 400, one number for the walk and the road graph");
		check(AiMove.deadly(50, 42) && AiMove.deadly(59, 42), "a bot of 42: monsters of 50 and 59 are deadly");
		check(!AiMove.deadly(49, 42) && !AiMove.deadly(42, 42) && !AiMove.deadly(30, 42), "a bot of 42: 49, 42 and 30 are not (their price as before)");
		check((AiMove.deadlyRadius(1000) == 1400) && (AiMove.deadlyRadius(300) == 700) && (AiMove.deadlyRadius(0) == 400), "the circle: 1000 -> 1400, 300 -> 700");
		check(AiMove.fightGoal("идёт к мобу Drake") && AiMove.fightGoal("бродит по месту охоты") && !AiMove.fightGoal("идёт на охоту: NPC Gatekeeper") && !AiMove.fightGoal("идёт за игроком Vasya") && !AiMove.fightGoal(null), "the circle over the goal is lifted for a monster and the hunting place only");
	}

	// ---------------------------------------------------------------- into a circle and out of it

	/** A deadly circle: {x, y, radius, weight x 10, id, level, z}. */
	private static int[] circle(int x, int y, int r, int z)
	{
		return new int[]
		{
			x,
			y,
			r,
			60,
			1,
			59,
			z
		};
	}

	private static void circles()
	{
		System.out.println("--- into a circle and out of it");
		final int[] c = circle(0, 0, 1000, 0);
		check(AiPath.enters(c, -3000, 0, 0, 3000, 0, 0), "straight through - no");
		check(AiPath.enters(c, -3000, 900, 0, 3000, 900, 0), "over the rim (900 from the monster) - no");
		check(!AiPath.enters(c, -3000, 1000, 0, 3000, 1000, 0) && !AiPath.enters(c, -3000, 1500, 0, 3000, 1500, 0), "along the rim and farther - yes");
		check(!AiPath.enters(c, 500, 0, 0, 1500, 0, 0), "the start inside, away from the monster - yes (only the way out)");
		check(AiPath.enters(c, 500, 0, 0, 300, 0, 0) && AiPath.enters(c, 500, 0, 0, -1500, 0, 0), "the start inside, nearer to the monster or past it - no");
		check(!AiPath.enters(c, -3000, 0, 2000, 3000, 0, 2000), "2000 above the monster (a ridge, another floor) - yes");
		check(AiPath.enters(c, -3000, 0, 600, 3000, 0, 600), "600 above it - no");
		final int[] far = circle(9000, 0, 1000, 0);
		check((AiPath.entered(List.of(far, c), -3000, 0, 0, 3000, 0, 0) == c) && (AiPath.entered(List.of(far), -3000, 0, 0, 3000, 0, 0) == null) && (AiPath.entered(List.of(), 0, 0, 0, 1, 1, 0) == null), "the circle entered of several is named; none - null");
		final List<int[]> kept = AiMove.kept(List.of(c));
		check((kept.get(0)[2] == 750) && (c[2] == 1000), "a way already laid round is kept until the monster comes 250 nearer, the circle itself is not changed");
	}

	private static void roads()
	{
		System.out.println("--- the road ahead");
		final List<int[]> pts = new ArrayList<>();
		for (int x = 1000; x <= 9000; x += 1000)
		{
			pts.add(new int[]
			{
				x,
				0,
				0
			});
		}
		final int[] at = {0, 0, 0};
		final List<int[]> one = List.of(circle(4500, 0, 1200, 0));
		final int[] hit = AiMove.deadlyAhead(pts, 0, at, one, 10000);
		check((hit != null) && (hit[0] == 0) && (hit[1] == 4), "the circle over the road at 4000-5000 is seen, the last stretch into it named: " + (hit == null ? "none" : hit[0] + "," + hit[1]));
		check(AiMove.deadlyAhead(pts, 0, at, one, 1500) == null, "beyond the look ahead - not yet");
		check(AiMove.deadlyAhead(pts, 6, new int[]{6500, 0, 0}, one, 10000) == null, "passed - not any more");
		check(AiMove.deadlyJoin(pts, 5, 0, 0, one, 13500, false) == 5, "back onto the road at the first point out of every circle");
		check(AiMove.deadlyJoin(pts, 2, 0, 0, one, 13500, false) == 2, "a point before the circle is out of it too");
		check(AiMove.deadlyJoin(pts, 5, 0, 0, one, 13500, true) == 8, "with the wide search - the farthest one");
		check(AiMove.deadlyJoin(pts, 3, 0, 0, one, 5000, false) == -1, "nothing out of the circles within reach - none");
	}

	private static void party()
	{
		System.out.println("--- a party member and the leader's monster");
		check(AiHunt.tooStrong(50, 42, true, false, false, false), "a member of 42 leaves the leader's monster of 50 alone");
		check(!AiHunt.tooStrong(49, 42, true, false, false, false), "a monster of 49 it takes");
		check(!AiHunt.tooStrong(59, 42, true, true, false, false), "a monster on the member itself is fought");
		check(!AiHunt.tooStrong(59, 42, true, false, true, false) && !AiHunt.tooStrong(59, 42, true, false, false, true), "a raid and a Seven Signs dungeon - everybody fights");
		check(!AiHunt.tooStrong(59, 42, false, false, false, false), "the leader and a bot alone pick by their own rules");
	}

	// ---------------------------------------------------------------- a bot's own closures

	private static void closures()
	{
		System.out.println("--- the closures of one bot");
		final long t = 1_000_000;
		check((AiRoutes.SHUT_MS == 1_800_000) && (AiRoutes.SHUT_MAX == 12), "30 minutes, 12 places at most");
		List<Closure> list = AiRoutes.withClosure(List.of(), new Closure(0, 0, 0, 1400, t + 100), t);
		list = AiRoutes.withClosure(list, new Closure(9000, 0, 0, 1400, t + 200), t);
		check(list.size() == 2, "two places");
		check(AiRoutes.withClosure(list, new Closure(100, 0, 0, 1400, t + 300), t).size() == 2, "the same monster a step aside replaces its place");
		check(AiRoutes.withClosure(list, new Closure(5000, 0, 0, 1400, t + 300), t + 150).size() == 2, "a place whose time is over is gone");
		for (int i = 0; i < 20; i++)
		{
			list = AiRoutes.withClosure(list, new Closure(20000 + (i * 5000), 0, 0, 1400, t + 500), t);
		}
		check((list.size() == AiRoutes.SHUT_MAX) && (list.get(list.size() - 1).x() == 115000), "the oldest go first");
		AiRoutes.shut("Bot", 5000, 0, 0, 700, t);
		final AiRoutes.Shut mine = AiRoutes.shutOf("bOT", t + 1);
		check((mine != null) && (mine.places.get(0).r() == AiRoutes.SHUT_RADIUS), "kept by the name in any case, at least " + AiRoutes.SHUT_RADIUS + " wide");
		check((AiRoutes.shutOf("Other", t + 1) == null) && (AiRoutes.shutOf(null, t) == null), "nobody else's way changes");
		check(mine.on(0, 0, 0, 10000, 0, 0) && !mine.on(0, 3000, 0, 10000, 3000, 0) && !mine.on(5500, 0, 0, 9000, 0, 0), "a walk into the place is shut, past it and out of it - not");
		check((AiRoutes.shutOf("Bot", (t + AiRoutes.SHUT_MS) - 1) != null) && (AiRoutes.shutOf("Bot", t + AiRoutes.SHUT_MS) == null), "open again after 30 minutes");
	}

	// ---------------------------------------------------------------- packs

	private static int[] territory(int x, int y, int z, int r, int level, int monsters, int aggro)
	{
		return new int[]
		{
			x,
			y,
			z,
			r,
			level,
			monsters,
			aggro
		};
	}

	private static void packs()
	{
		System.out.println("--- where nobody passes between the monsters");
		// The lair of Antharas in kb\npcs.json: 3 Cave Maidens (59) and 3 Blood Queens (60) spread over 2 353.
		final List<int[]> lair = List.of(territory(0, 0, 0, 2353, 59, 3, 1000), territory(0, 0, 0, 2353, 60, 3, 1000));
		check(AiRoutes.packLevel(lair, 1500, 0, 0, false) == 59, "6 monsters that see 1000 around, spread over 2353 - a wall of 59: " + AiRoutes.packLevel(lair, 1500, 0, 0, false));
		check(AiRoutes.packLevel(lair, 3000, 0, 0, false) == 0, "beside the territory - open");
		check(AiRoutes.packLevel(lair, 3472, 0, 0, true) == 59, "a teleport 1100 beside it lands in their sight");
		check(AiRoutes.packLevel(lair, 3800, 0, 0, true) == 0, "farther than that - it does not");
		check(AiRoutes.packLevel(lair, 1500, 0, 2000, false) == 0, "on the ridge 2000 above - open");
		check(AiRoutes.packLevel(List.of(territory(0, 0, 0, 0, 59, 1, 1000)), 0, 0, 0, false) == 0, "one monster is walked round, no wall");
		check(AiRoutes.packLevel(List.of(territory(0, 0, 0, 3000, 59, 4, 300)), 0, 0, 0, false) == 0, "4 short-sighted monsters over 3000 leave a way between them");
		check(AiRoutes.packLevel(List.of(territory(0, 0, 0, 1000, 70, 1, 300), territory(0, 0, 0, 1000, 50, 5, 1000)), 0, 0, 0, false) == 50, "one stronger monster does not name the pack - the level the wall stands from");
	}

	// ---------------------------------------------------------------- the road graph

	/**
	 * A (0) - M (12000) - C (24000) - E (36000) along y = 0 (12 000 a road), and a way round A - D (12000, 20000) - E when {@code round};
	 * a hunting spot (zone 7) beside the middle of A - M at (6000, 500) without a road.
	 */
	private static void load(boolean round)
	{
		final StringBuilder sb = new StringBuilder("{\"nodes\":[[0,\"town\",0,0,0,0,\"A\"],[1,\"grid\",12000,0,0,-1,\"M\"],[2,\"grid\",24000,0,0,-1,\"C\"],[3,\"grid\",36000,0,0,-1,\"E\"],[4,\"grid\",12000,20000,0,-1,\"D\"],[5,\"spot\",6000,500,0,7,\"S\"]],\"edges\":[");
		sb.append(road(0, 1, 12000, "[0,0,0],[6000,0,0],[12000,0,0]", "[12000,0,0],[6000,0,0],[0,0,0]")).append(',');
		sb.append(road(1, 2, 12000, "[12000,0,0],[18000,0,0],[24000,0,0]", "[24000,0,0],[18000,0,0],[12000,0,0]")).append(',');
		sb.append(road(2, 3, 12000, "[24000,0,0],[30000,0,0],[36000,0,0]", "[36000,0,0],[30000,0,0],[24000,0,0]"));
		if (round)
		{
			sb.append(',').append(road(0, 4, 32000, "[0,0,0],[0,20000,0],[12000,20000,0]", "[12000,20000,0],[0,20000,0],[0,0,0]"));
			sb.append(',').append(road(4, 3, 44000, "[12000,20000,0],[36000,20000,0],[36000,0,0]", "[36000,0,0],[36000,20000,0],[12000,20000,0]"));
		}
		AiRoutes.setPacks(List.of());
		AiRoutes.load(AiData.parseJson(sb.append("]}").toString()));
	}

	private static String road(int a, int b, int len, String pts, String back)
	{
		return "{\"a\":" + a + ",\"b\":" + b + ",\"len\":" + len + ",\"pts\":[" + pts + "],\"back\":[" + back + "]}";
	}

	private static String route(int level, int tx, int ty)
	{
		final AiRoutes.Route r = AiRoutes.plan(0, 0, 0, tx, ty, 0, Set.of(), level);
		return r == null ? "none" : r.pts().stream().anyMatch(p -> p[1] == 20000) ? "round" : "straight";
	}

	private static void graph()
	{
		System.out.println("--- the road graph");
		load(true);
		AiRoutes.setDanger(Map.of(7, 62));
		final double[] weak = AiRoutes.field(0, 0, 0, 42).dist;
		final double[] strong = AiRoutes.field(0, 0, 0, 56).dist;
		final double[] any = AiRoutes.field(0, 0, 0).dist;
		check((any[1] == 12000) && (any[3] == 36000), "without a level the roads cost their length");
		check((strong[1] > 12000) && (strong[1] < 40000), "a bot of 56: monsters of 62 make the stretch dearer, as before (" + (int) strong[1] + ")");
		check((weak[1] == 100000) && (weak[3] == 76000), "a bot of 42: the road past them does not exist - M is reached from behind (" + (weak[1] == Double.MAX_VALUE ? "none" : "" + (int) weak[1]) + ")");
		check(route(56, 36000, 0).equals("straight") && route(42, 36000, 0).equals("round"), "the plan to E: 56 goes past them, 42 goes round");
		load(false);
		AiRoutes.setDanger(Map.of(7, 62));
		final AiRoutes.Field f = AiRoutes.field(0, 0, 0, 42);
		check(f.dist[1] == Double.MAX_VALUE && f.dist[3] == Double.MAX_VALUE, "no way round - closed, not dear");
		check(f.cost(36000, 100, 0) == Double.MAX_VALUE, "a goal two roads behind them has no way");
		final double last = f.cost(12000, 100, 0);
		check((last > 20000) && (last < Double.MAX_VALUE), "a goal at the end of the very road they stand on: over that road, at the old price (" + (int) last + ")");
		check(f.cost(3000, 1000, 0) < 3500, "a goal near the start itself - straight, as before");
		check(route(42, 36000, 0).equals("none") && !route(42, 12000, 100).equals("none"), "the plan answers the same");
		// The packs close the same way, without a hunting spot at the road.
		AiRoutes.setDanger(Map.of());
		check(AiRoutes.field(0, 0, 0, 42).dist[3] == 36000, "no danger known - open");
		AiRoutes.setPacks(List.of(territory(18000, 1500, 0, 2400, 59, 6, 1000)));
		check((AiRoutes.field(0, 0, 0, 42).dist[1] == 12000) && (AiRoutes.field(0, 0, 0, 42).dist[2] == Double.MAX_VALUE), "a pack beside the second road closes that road");
		check(AiRoutes.field(0, 0, 0, 56).dist[3] == 36000, "it has no price for a bot it is not deadly for");
		check((AiRoutes.dangerLevel(18000, 1000, 0) == 59) && AiRoutes.deadlyPlace(18000, 1000, 0, AiRoutes.band(42)) && !AiRoutes.deadlyPlace(18000, 1000, 0, AiRoutes.band(56)), "the place among them is deadly for 42 and not for 56");
		// A bot's own closure on the same roads.
		load(true);
		AiRoutes.setDanger(Map.of());
		final long now = System.currentTimeMillis();
		AiRoutes.shut("Walker", 18000, 0, 0, 1400, now);
		check((AiRoutes.field(0, 0, 0, 42, "Walker").dist[3] == 76000) && (AiRoutes.field(0, 0, 0, 42, "Somebody").dist[3] == 36000), "the closure sends this bot round and nobody else");
		final AiRoutes.Route own = AiRoutes.plan(0, 0, 0, 36000, 0, 0, Set.of(), 42, false, AiRoutes.shutOf("Walker", now));
		check((own != null) && own.pts().stream().anyMatch(p -> p[1] == 20000), "its next plan is another one - no loop of the same plan");
		AiRoutes.shut("Walker", 0, 10000, 0, 1400, now);
		check(AiRoutes.field(0, 0, 0, 42, "Walker").dist[3] == Double.MAX_VALUE, "both ways shut - no way, the caller puts the goal off");
	}

	private static void landing()
	{
		System.out.println("--- a teleport into a pack");
		load(false);
		AiRoutes.setDanger(Map.of());
		AiRoutes.setPacks(List.of(territory(12000, 3500, 0, 2400, 59, 6, 1000)));
		final AiRoutes.Field weak = AiRoutes.landingField(12000, 0, 0, AiRoutes.band(42));
		check(weak.landing && (weak.nodes(0) == null), "a bot of 42 set down in their sight walks on nowhere");
		check((weak.cost(12000, 3000, 0) < Double.MAX_VALUE) && (weak.cost(0, 0, 0, AiRoutes.dangerLevel(0, 0, 0)) == Double.MAX_VALUE), "only to a goal among them; the town is no transit from there");
		check(!AiRoutes.landingField(12000, 0, 0, AiRoutes.band(56)).landing && !AiRoutes.landingField(24000, 0, 0, AiRoutes.band(42)).landing, "a stronger bot, a landing elsewhere - as before");
		AiRoutes.setPacks(List.of());
	}

	// ---------------------------------------------------------------- the real geodata

	private static AiPath.Ticket search(int[] a, int[] b, List<int[]> deadly) throws Exception
	{
		final AiPath.Ticket t = AiPath.request(a[0], a[1], a[2], b[0], b[1], b[2], 60, 0, List.of(), List.of(), deadly, "deadly road test");
		final long end = System.currentTimeMillis() + 30_000;
		while ((t != null) && !t.done && (System.currentTimeMillis() < end))
		{
			Thread.sleep(10);
		}
		return t;
	}

	private static boolean clean(int[] from, AiPath.Ticket t, int[] c)
	{
		if ((t == null) || (t.pts == null) || t.pts.isEmpty())
		{
			return false;
		}
		int[] a = from;
		for (int[] p : t.pts)
		{
			if (AiPath.enters(c, a[0], a[1], a[2], p[0], p[1], p[2]))
			{
				return false;
			}
			a = p;
		}
		return true;
	}

	private static void geodata(Path geoDir, File emptyDp) throws Exception
	{
		System.out.println("--- a path round a circle on the real geodata");
		GeoEngineConfig.GEODATA_PATH = geoDir;
		GeoEngineConfig.PATHFINDING = 2;
		GeoEngineConfig.PATHFIND_BUFFERS = "100x6;128x6;192x6;256x4;320x4;384x4;500x2";
		ServerConfig.DATAPACK_ROOT = emptyDp;
		final GeoEngine geo = GeoEngine.getInstance();
		final int minX = (22 - 20) << 15;
		final int minY = (22 - 18) << 15;
		check(geo.hasGeo(minX + 16384, minY + 16384), "region 22_22 is there: " + geoDir);
		final Random rnd = new Random(25);
		int[] mid = null;
		for (int i = 0; (i < 200_000) && (mid == null); i++)
		{
			final int x = minX + 3000 + rnd.nextInt(26000);
			final int y = minY + 3000 + rnd.nextInt(26000);
			final int z = geo.getHeight(x, y, 0);
			boolean open = true;
			for (int k = 0; open && (k < 16); k++)
			{
				final double way = (k * Math.PI) / 8;
				final int tx = x + (int) (2200 * Math.cos(way));
				final int ty = y + (int) (2200 * Math.sin(way));
				open = (Math.abs(geo.getHeight(tx, ty, z) - z) < 300) && geo.canMoveToTarget(x, y, z, tx, ty, geo.getHeight(tx, ty, z), 0);
			}
			mid = open ? new int[]{x, y, z} : null;
		}
		check(mid != null, "open ground 2200 around" + (mid == null ? "" : " at " + mid[0] + "," + mid[1] + "," + mid[2]));
		if (mid == null)
		{
			return;
		}
		final int[] west = {mid[0] - 2000, mid[1], geo.getHeight(mid[0] - 2000, mid[1], mid[2])};
		final int[] east = {mid[0] + 2000, mid[1], geo.getHeight(mid[0] + 2000, mid[1], mid[2])};
		final int[] c = circle(mid[0], mid[1], 700, mid[2]);
		final AiPath.Ticket straight = search(west, east, List.of());
		check((straight != null) && (straight.pts != null) && !clean(west, straight, c), "nobody there - straight over the place");
		final AiPath.Ticket round = search(west, east, List.of(c));
		check(clean(west, round, c), "a deadly circle of 700 - round it, not a hop inside (" + (round == null || round.pts == null ? "no path" : round.pts.size() + " points") + ")");
		final AiPath.Ticket into = search(west, mid, List.of(c));
		check((into != null) && into.done && ((into.pts == null) || into.pts.isEmpty()) && into.why.contains("deadly"), "a goal in the circle - no path: " + (into == null ? "-" : into.why));
		final int[] inside = {mid[0] - 300, mid[1], geo.getHeight(mid[0] - 300, mid[1], mid[2])};
		final AiPath.Ticket out = search(inside, east, List.of(c));
		check(clean(inside, out, c), "the start in the circle - a way out, not over the monster");
		final AiPath.Ticket ring = search(west, east, List.of(circle(west[0], west[1] + 40, 60, west[2]), circle(east[0], east[1], 500, east[2])));
		check((ring != null) && ring.done && ((ring.pts == null) || ring.pts.isEmpty()), "the goal covered by a circle - no path either");
	}

	// ---------------------------------------------------------------- the real roads

	private static void world()
	{
		System.out.println("--- the real roads (kb\\*.json)");
		AiData.loadKb();
		AiKb.load();
		final int band = AiRoutes.band(42);
		AiJourney.Dest lair = null;
		AiJourney.Teleporter giran = null; // The gatekeeper who sells it.
		for (AiJourney.Teleporter t : AiJourney.teleporters())
		{
			for (AiJourney.Dest d : t.dests())
			{
				if (d.label().equals("Antharas' Lair"))
				{
					lair = d;
					giran = t;
				}
			}
		}
		check(lair != null, "the teleport to Antharas' Lair is known: " + lair);
		if (lair == null)
		{
			return;
		}
		final AiRoutes.Field set = AiJourney.arrivalField(lair, band);
		boolean transit = false;
		for (int i = 0; i < AiData.getTowns().size(); i++)
		{
			transit |= set.townCost(i) < Double.MAX_VALUE;
		}
		check(!transit, "no town is reached on foot from that landing");
		check(AiJourney.arrivalField(lair, band).landing, "for a bot of 42 it lands among deadly monsters");
		check(!AiJourney.arrivalField(lair, AiRoutes.band(57)).landing, "for a bot of 57 it is a teleport like others");
		int through = 0;
		int none = 0;
		int fit = 0;
		final AiJourney.Reach r = AiJourney.reach(AiRoutes.field(giran.x(), giran.y(), giran.z(), 42), 300_000, null);
		for (AiData.Zone z : AiData.getZones())
		{
			if ((z.lvlMax() > 49) || (z.lvlMedian() < 30) || (AiData.dungeonOf(z.id()) != null))
			{
				continue;
			}
			fit++;
			final AiJourney.Plan p = AiJourney.toZone(r, z);
			none += p.exists() ? 0 : 1;
			if (p.exists() && p.describe().contains("Antharas"))
			{
				boolean among = false; // The one goal such a teleport is for.
				for (int[] s : z.spots())
				{
					among |= AiRoutes.deadlyPlace(s[0], s[1], s[2], band);
				}
				through += among ? 0 : 1;
				System.out.println("       by the lair: #" + z.id() + " " + z.name() + (among ? " (among them)" : ""));
			}
		}
		check((fit > 80) && (through == 0), "a bot of 42 from " + giran.name() + ": none of " + fit + " places with monsters of 30-49 outside the lair by the teleport of Antharas' Lair (" + through + ")");
		check(none <= (fit / 12), "and they stay in reach: " + none + " of " + fit + " without a way");
		// Quest #341: a quiet NPC, monsters of 34 on the only road to him.
		final AiQuestPlan.Plan q = AiQuestPlan.all().stream().filter(p -> p.id() == 341).findFirst().orElse(null);
		check((q != null) && AiJourney.toPoint(AiJourney.reach(AiRoutes.field(giran.x(), giran.y(), giran.z(), 22), 300_000, null), q.startXyz()[0], q.startXyz()[1], q.startXyz()[2]).exists(), "the start of quest #341 behind monsters of 34 is still planned for a bot of 22 - by the last road");
	}

	// ---------------------------------------------------------------- the wiring

	private static final List<String[]> RULES = new ArrayList<>();

	/** file, the method (its declaration, "" - the whole file), what stands in it, the rule */
	private static void rule(String file, String method, String what, String name)
	{
		RULES.add(new String[]
		{
			file,
			method,
			what,
			name
		});
	}

	private static String body(String src, String method)
	{
		if (method.isEmpty())
		{
			return src;
		}
		final int at = src.indexOf(method);
		final int end = at < 0 ? -1 : src.indexOf("\n\t}\n", at);
		return end < 0 ? "" : src.substring(at, end);
	}

	private static List<String> broken(Map<String, String> src)
	{
		final List<String> out = new ArrayList<>();
		for (String[] r : RULES)
		{
			if (!body(src.get(r[0]), r[1]).contains(r[2]))
			{
				out.add(r[3]);
			}
		}
		return out;
	}

	private static void wiring(Path dir) throws Exception
	{
		System.out.println("--- the wiring by the text");
		rule("AiMove.java", "private Result go(int x, int y, int z, int arrive, String why, Npc npc)", "final Result deadly = deadlyStep(player, now);", "every walk looks for deadly monsters");
		rule("AiMove.java", "private Result deadlyBlocked(", "AiRoutes.shut(_bot.getName(), camp[0], camp[1], camp[6], camp[2], now);", "a dead end is remembered by the bot itself");
		rule("AiMove.java", "private Result deadlyBlocked(", "return Result.BLOCKED;", "no way round - BLOCKED");
		rule("AiMove.java", "private Result deadlyBlocked(", "if (_learnedRoad)", "a learned road is looked over too");
		rule("AiMove.java", "private boolean requestGeo(Player player, int join, String reason, boolean forDanger)", "danger, deadlies(player), _bot.getName());", "the search gets the circles as walls");
		rule("AiMove.java", "private void applyGeo(", "_deadlyFailed = _deadlyCamp;", "no path round them - not walked on");
		rule("AiMove.java", "private void planRoad(", "AiRoutes.shutOf(_bot.getName(), System.currentTimeMillis())", "the road is planned without the bot's closures");
		rule("AiMove.java", "private boolean deadlyPass(", "AiRaid.busy(_bot) || player.isIn7sDungeon()", "a raid and a Seven Signs dungeon walk on");
		rule("AiJourney.java", "public static Plan toPoint(", "AiRoutes.ON_THE_LAST_ROAD", "a quiet goal by the last road");
		rule("AiRoutes.java", "private static double edgeCost(Edge e, int band, boolean last)", "if (!last)\n\t\t\t{\n\t\t\t\treturn Double.POSITIVE_INFINITY;", "a pack closes the road");
		rule("AiRoutes.java", "static void setPacks(", "markPacks();\n\t\tcostsChanged();", "the stamp grows after the packs are set");
		rule("AiRoutes.java", "static void setDanger(", "markPacks();\n\t\tcostsChanged();", "a new graph gets its packs again");
		rule("AiKb.java", "static synchronized void load()", "AiRoutes.setPacks(packs);", "the packs come from the KB");
		rule("AiHunt.java", "private void travel(", "blockedByDeadly()", "the walk to the hunt plans another way");
		rule("AiHunt.java", "private void deadlyWay(", "blockedZone(player, zone, \"deadly monsters on \" + _deadlyTries + \" ways in a row\", false);", "no shared ban of the zone");
		rule("AiHunt.java", "static Creature assistPick(", "return tooStrong(me, led) ? null : led;", "assistPick: the leader's monster");
		rule("AiHunt.java", "static Monster pairMob(", "!tooStrong(me, m)", "pairMob: the pair's monster");
		rule("AiHunt.java", "List<Monster> pressing(", "tooStrong(me, m)", "pressing: monsters on the mates");
		rule("AiBot.java", "", "!AiHunt.tooStrong(player, target) && target.isMonster()", "findThreat: the leader's monster");
		rule("AiErrand.java", "", ".anotherWay(x, y)", "an errand plans another way");
		rule("AiQuest.java", "", "&& deadly && AiQuestMates.covers(plan)", "a quest of the second profession waits, it is not dropped");
		rule("AiHunt.java", "private void engage(", "_walledOff.add(", "engage: the place behind the deadly ones is remembered");
		rule("AiHunt.java", "private Monster findTarget(", "!walledOff(_walledOff,", "findTarget: no monster of such a place");
		final List<long[]> walled = List.of(new long[]
		{
			0,
			0,
			-4264,
			1000
		});
		check(AiHunt.walledOff(walled, 0, 0, -4264, 999) && AiHunt.walledOff(walled, 1000, 0, -4000, 999), "the monster and its neighbour within 1000 - not chosen");
		check(!AiHunt.walledOff(walled, 1001, 0, -4264, 999), "farther - chosen");
		check(!AiHunt.walledOff(walled, 0, 0, -3600, 999), "another floor - chosen");
		check(!AiHunt.walledOff(walled, 0, 0, -4264, 1000) && !AiHunt.walledOff(List.of(), 0, 0, 0, 0), "the time is over, no places - chosen");
		check(AiHunt.WALLED_MS == 300_000, "5 minutes");
		final Map<String, String> src = new LinkedHashMap<>();
		for (String[] r : RULES)
		{
			if (!src.containsKey(r[0]))
			{
				src.put(r[0], Files.readString(dir.resolve(r[0])).replace("\r\n", "\n"));
			}
		}
		final List<String> broken = broken(src);
		check(broken.isEmpty(), RULES.size() + " rules of the wiring hold" + (broken.isEmpty() ? "" : " - BROKEN: " + broken));
		for (String[] r : RULES)
		{
			final Map<String, String> copy = new HashMap<>(src);
			final String was = body(src.get(r[0]), r[1]);
			copy.put(r[0], src.get(r[0]).replace(was, was.replace(r[2], "/* spoiled */")));
			check(broken(copy).contains(r[3]), "spoiled " + r[0] + " - caught: " + r[3]);
		}
		check(!body(src.get("AiHunt.java"), "private void deadlyWay(").contains("AiLearned.ban") && !body(src.get("AiMove.java"), "private Result deadlyBlocked(").contains("AiLearned"), "nothing is closed to other bots");
	}
}
