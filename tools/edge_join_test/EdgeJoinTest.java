package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * ADR-1012 (a player's world 01.01: bots of 50+ flew Aden -> Coliseum and walked back to Aden, again and again). Three rules without the
 * game: a bot on a long road edge walks the rest of it (AiRoutes.joinsAt - the pure numbers, a small made-up graph, the real kb\routes.json
 * with the very place of the log), no trap where a teleport lands (AiRoutes.landingAt, AiLearned.addTrap, the traps a world saved before),
 * a cast is no stall (the text of AiMove). Arguments: the folder of the module's sources. The working folder has data\aibots\kb.
 */
public class EdgeJoinTest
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
			graph();
			traps();
			world();
			wiring(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			check(false, "an exception: " + t);
		}
		System.out.println(bad == 0 ? "EDGE JOIN TEST ALL OK (" + ok + ")" : "EDGE JOIN TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- the pure numbers

	private static int[] p(int x, int y)
	{
		return new int[]
		{
			x,
			y,
			0
		};
	}

	private static void numbers()
	{
		System.out.println("--- the nearest point of a stretch, the length left");
		check((AiRoutes.EDGE_JOIN == 800) && (AiRoutes.EDGE_JOIN_MIN == AiRoutes.ENTRY_RADIUS), "800 beside a stretch; only edges longer than the entry radius");
		double[] n = AiRoutes.nearestOn(p(0, 0), p(2000, 0), 500, 300);
		check((n[0] == 0.25) && (n[1] == 500) && (n[2] == 0) && (n[3] == 300), "beside the stretch: a quarter of it walked, 300 away");
		n = AiRoutes.nearestOn(p(0, 0), p(2000, 0), -400, 300);
		check((n[0] == 0) && (n[3] == 500), "behind its start - the start itself, 500 away");
		n = AiRoutes.nearestOn(p(0, 0), p(2000, 0), 2300, 400);
		check((n[0] == 1) && (n[3] == 500), "beyond its end - the end itself");
		n = AiRoutes.nearestOn(p(700, 700), p(700, 700), 700, 1000);
		check((n[0] == 0) && (n[3] == 300), "a stretch of no length - its point");
		final int[][] pts =
		{
			p(0, 0),
			p(2000, 0),
			p(2000, 1000),
			p(5000, 1000)
		};
		check(AiRoutes.lengthLeft(pts, 0, 500, 0) == 5500, "from the first stretch: 1500 + 1000 + 3000");
		check(AiRoutes.lengthLeft(pts, 2, 4000, 1000) == 1000, "from the last one: what is left of it");
	}

	// ---------------------------------------------------------------- a small graph

	private static String pts(int fromX, int toX, int y)
	{
		final StringBuilder sb = new StringBuilder();
		final int step = toX > fromX ? 2000 : -2000;
		for (int x = fromX; x != toX; x += step)
		{
			sb.append('[').append(x).append(',').append(y).append(",0],");
		}
		return sb.append('[').append(toX).append(',').append(y).append(",0]").toString();
	}

	/**
	 * A (0, 0) a landing - S (30000, 0) a hunting spot of zone 7, one road of 30 000 both ways; A - T (0, 20000) a town, a road of 20 000;
	 * A - N (4000, -6000) a short road of 4 000 both ways... and W (60000, 0) - X (90000, 0), one way only.
	 */
	private static void load()
	{
		final StringBuilder sb = new StringBuilder("{\"nodes\":[[0,\"arrival\",0,0,0,-1,\"Landing\"],[1,\"spot\",30000,0,0,7,\"Spot #0\"],[2,\"town\",0,20000,0,0,\"Town\"],[3,\"grid\",4000,-6000,0,-1,\"\"],[4,\"grid\",0,-6000,0,-1,\"\"],[5,\"grid\",60000,0,0,-1,\"W\"],[6,\"grid\",90000,0,0,-1,\"X\"]],\"edges\":[");
		sb.append("{\"a\":0,\"b\":1,\"len\":30000,\"pts\":[").append(pts(0, 30000, 0)).append("],\"back\":[").append(pts(30000, 0, 0)).append("]},");
		sb.append("{\"a\":0,\"b\":2,\"len\":20000,\"pts\":[[0,0,0],[0,2000,0],[0,4000,0],[0,6000,0],[0,8000,0],[0,10000,0],[0,12000,0],[0,14000,0],[0,16000,0],[0,18000,0],[0,20000,0]],\"back\":[[0,20000,0],[0,18000,0],[0,16000,0],[0,14000,0],[0,12000,0],[0,10000,0],[0,8000,0],[0,6000,0],[0,4000,0],[0,2000,0],[0,0,0]]},");
		sb.append("{\"a\":4,\"b\":3,\"len\":4000,\"pts\":[[0,-6000,0],[2000,-6000,0],[4000,-6000,0]],\"back\":[[4000,-6000,0],[2000,-6000,0],[0,-6000,0]]},");
		sb.append("{\"a\":0,\"b\":4,\"len\":6000,\"pts\":[[0,0,0],[0,-2000,0],[0,-4000,0],[0,-6000,0]],\"back\":[[0,-6000,0],[0,-4000,0],[0,-2000,0],[0,0,0]]},");
		sb.append("{\"a\":5,\"b\":6,\"len\":30000,\"oneway\":true,\"pts\":[").append(pts(60000, 90000, 0)).append("]}");
		AiRoutes.setPacks(List.of());
		AiRoutes.load(AiData.parseJson(sb.append("]}").toString()));
	}

	private static AiRoutes.Join to(List<AiRoutes.Join> joins, int node)
	{
		for (AiRoutes.Join j : joins)
		{
			if (j.edge().to() == node)
			{
				return j;
			}
		}
		return null;
	}

	private static void graph()
	{
		System.out.println("--- a bot on a long edge (a made-up graph)");
		load();
		final List<AiRoutes.Join> mid = AiRoutes.joinsAt(12000, 200, 0, -1, null);
		final AiRoutes.Join on = to(mid, 1);
		final AiRoutes.Join home = to(mid, 0);
		check((on != null) && (on.x() == 12000) && (on.y() == 0) && (Math.abs(on.cost() - ((200 * AiRoutes.OFFROAD) + 18000)) < 1), "12 000 along the road to the spot, 200 beside it: the 18 000 left and the step onto the road" + (on == null ? "" : " - " + (int) on.cost()));
		check((home != null) && (Math.abs(home.cost() - ((200 * AiRoutes.OFFROAD) + 12000)) < 1), "and the 12 000 back along the other direction of it");
		check(mid.size() == 2, "one join per edge: " + mid.size());
		final AiRoutes.Field f = AiRoutes.field(12000, 200, 0);
		check(Math.abs(f.dist[1] - ((200 * AiRoutes.OFFROAD) + 18000)) < 1, "the walking field knows it: " + (int) f.dist[1]);
		check(f.dist[2] == ((200 * AiRoutes.OFFROAD) + 12000 + 20000), "the town - back to the landing and on from there: " + (int) f.dist[2]);
		final AiRoutes.Route r = AiRoutes.plan(12000, 200, 0, 30000, 0, 0, Set.of(), 0);
		check((r != null) && (r.pts().get(0)[0] == 12000) && (r.pts().get(0)[1] == 0) && (r.pts().get(r.pts().size() - 1)[0] == 30000) && (r.pts().size() == 10), "the road begins where the bot stands and ends at the spot" + (r == null ? "" : " - " + r.pts().size() + " points"));
		check((r != null) && (r.join() == 1) && r.entry().equals("Landing") && (AiRoutes.entryNode(r) == 1), "it is named by its edge; its entry for \"could not get onto it\" is the node the edge leads to");
		check((r != null) && (Math.abs(r.length() - ((200 * AiRoutes.OFFROAD) + 18000)) < 1), "its length is what is left");
		final AiRoutes.Route other = AiRoutes.plan(12000, 200, 0, 30000, 0, 0, Set.of(1), 0);
		check((other == null) || (other.join() != 1), "that node skipped - no join onto the edge again");
		check(to(AiRoutes.joinsAt(12000, 801, 0, -1, null), 1) == null, "801 beside the road - not on it");
		check(to(AiRoutes.joinsAt(12000, 200, 2000, -1, null), 1) == null, "on a ridge 2 000 above the road - not on it");
		check(AiRoutes.joinsAt(2000, -6100, 0, -1, null).isEmpty(), "a road of 4 000 is not joined: its nodes are in reach");
		final List<AiRoutes.Join> one = AiRoutes.joinsAt(75000, 100, 0, -1, null);
		check((one.size() == 1) && (to(one, 6) != null), "a one-way road is joined only the way it is walked");
		check(AiRoutes.plan(0, 0, 0, 30000, 0, 0, Set.of(), 0).join() < 0, "from the landing itself - the usual road from its node");
		final long now = System.currentTimeMillis();
		AiRoutes.shut("joiner", 20000, 0, 0, 1000, now);
		check(to(AiRoutes.joinsAt(12000, 200, 0, -1, AiRoutes.shutOf("joiner", now)), 1) == null, "an edge the bot's own closure shuts is not joined");
		check(to(AiRoutes.joinsAt(12000, 200, 0, -1, AiRoutes.shutOf("joiner", now)), 0) != null, "the way back, away from the closure, is");
		check((to(AiRoutes.joinsAt(24000, 200, 0, -1, AiRoutes.shutOf("joiner", now)), 1) != null) && (to(AiRoutes.joinsAt(24000, 200, 0, -1, AiRoutes.shutOf("joiner", now)), 0) == null), "beyond the closure - on to the spot, not back through it");
		check(AiRoutes.landingField(12000, 200, 0, -1).dist[1] == f.dist[1], "a landing with no pack around is a field like others");
	}

	// ---------------------------------------------------------------- no trap where a teleport lands

	private static void traps() throws Exception
	{
		System.out.println("--- no trap where a teleport lands");
		load();
		check("Landing".equals(AiRoutes.landingAt(300, 300, 100)) && "Town".equals(AiRoutes.landingAt(0, 20400, -300)), "within 450 and 400 in height of an arrival and of a town node");
		check((AiRoutes.landingAt(451, 0, 0) == null) && (AiRoutes.landingAt(0, 0, 401) == null), "451 away or 401 above - no landing");
		check((AiRoutes.landingAt(30000, 0, 0) == null) && (AiRoutes.landingAt(4000, -6000, 0) == null), "a hunting spot and a mesh node are no landing");
		Files.createDirectories(Path.of("data", "aibots"));
		Files.writeString(Path.of("data", "aibots", "learned_routes.json"), "{\"routes\":[],\"traps\":[[50,60,0,1798800000],[16000,100,0,1798800000]]}", StandardCharsets.UTF_8);
		AiLearned.load();
		load();
		final AiRoutes.Field far = AiRoutes.field(0, 19000, 0);
		check(far.dist[0] == 19000, "a trap a world saved on the landing closes none of its roads: " + (int) far.dist[0]);
		final AiRoutes.Field from = AiRoutes.field(0, 0, 0);
		check(from.dist[1] > (30000 + 30000), "a trap in the middle of a road still does: " + (int) from.dist[1]);
		check(!AiLearned.addTrap(100, -100, 0, "Lander"), "a bot caught on the landing notes no trap");
		check(!AiLearned.hasTrap(100, -100, 300 + 400), "and none is kept");
		check(AiLearned.addTrap(0, 10000, 0, "Walker") && AiLearned.hasTrap(0, 10000, 0), "a bot caught on a road does");
		check(AiRoutes.field(0, 19000, 0).dist[0] > (20000 + 30000), "and its road is avoided from then on");
		Files.deleteIfExists(Path.of("data", "aibots", "learned_routes.json"));
		AiLearned.load();
	}

	// ---------------------------------------------------------------- the real roads

	private static void world()
	{
		System.out.println("--- the real roads (kb\\*.json)");
		AiData.loadKb();
		AiKb.load();
		final AiData.Zone satyrs = AiData.getZone(591);
		check((satyrs != null) && satyrs.name().startsWith("Satyr Elder"), "zone 591 - the Satyr Elders of the log: " + (satyrs == null ? null : satyrs.name()));
		if (satyrs == null)
		{
			return;
		}
		check("Enchanted Valley, Southern Region".equals(AiRoutes.landingAt(124850, 61938, -3976)) && "Antharas' Lair".equals(AiRoutes.landingAt(131584, 114504, -3707)), "the traps of that world at 124850,61938 and 131584,114504 lie on landings");
		check(AiRoutes.landingAt(141514, 39568, -3784) == null, "the one at 141514,39568 lies on a road");
		// The place of the log: Ereril, 56, turned back to Aden at 138241,45945,-3479 - 8 236 along the road Coliseum -> the Satyr Elders.
		final AiRoutes.Field there = AiRoutes.field(138241, 45945, -3479, 56);
		final double walk = there.zoneCost(satyrs);
		check(walk < 20000, "from 138241,45945 the Satyr Elders are " + (int) walk + " on foot (78 058 before)");
		final AiRoutes.Way way = AiRoutes.bestWay(there, satyrs, 900_000);
		check(!way.byGatekeeper(), "the way from there is the walk, not Aden and the Coliseum again: " + way.describe());
		final AiRoutes.Route road = AiRoutes.plan(138241, 45945, -3479, 123888, 45857, -3648, Set.of(), 56);
		check((road != null) && (road.join() >= 0) && (Math.hypot(road.pts().get(0)[0] - 138241, road.pts().get(0)[1] - 45945) <= AiRoutes.EDGE_JOIN) && (road.length() < 20000), "the road goes on from under the bot's feet" + (road == null ? "" : ": " + road.entry() + " -> " + road.exit() + ", " + road.pts().size() + " points, " + (int) road.length()));
		// The whole road of the log, every 500: the way on is never a flight back.
		final int[][] line =
		{
			{146440, 46728, -3432}, {144456, 46520, -3432}, {143528, 46536, -3424}, {141960, 45880, -3448}, {139976, 45864, -3584}, {137976, 45864, -3480}, {135976, 45864, -3496}
		};
		int flights = 0;
		int steps = 0;
		double worst = 0;
		double before = Double.MAX_VALUE;
		boolean grows = false;
		for (int i = 0; (i + 1) < line.length; i++)
		{
			final double len = Math.hypot(line[i + 1][0] - line[i][0], line[i + 1][1] - line[i][1]);
			for (double at = 0; at < len; at += 500)
			{
				final int x = (int) (line[i][0] + (((line[i + 1][0] - line[i][0]) * at) / len));
				final int y = (int) (line[i][1] + (((line[i + 1][1] - line[i][1]) * at) / len));
				final int z = (int) (line[i][2] + (((line[i + 1][2] - line[i][2]) * at) / len));
				final AiRoutes.Field f = AiRoutes.field(x, y, z, 56);
				final AiRoutes.Way w = AiRoutes.bestWay(f, satyrs, 900_000);
				steps++;
				flights += w.byGatekeeper() ? 1 : 0;
				worst = Math.max(worst, w.cost());
				grows |= w.cost() > (before + 1);
				before = w.cost();
			}
		}
		check(flights == 0, "along the first 10 500 of that road, every 500 (" + steps + " places): no flight anywhere - " + flights);
		check(!grows && (worst <= 26700), "and the way left only shortens, from " + (int) worst);
		// Every long road from a landing to a hunting spot, from its middle: the rest of it, not more.
		int long1 = 0;
		int dear = 0;
		String sample = "";
		for (AiRoutes.Node n : AiRoutes.nodes())
		{
			if ((n == null) || !n.kind().equals("arrival"))
			{
				continue;
			}
			for (AiRoutes.Edge e : AiRoutes.edgesFrom(n.id()))
			{
				if ((e.len() <= 10000) || (e.pts().length < 5))
				{
					continue;
				}
				final int[] m = e.pts()[e.pts().length / 2];
				final double left = AiRoutes.lengthLeft(e.pts(), e.pts().length / 2, m[0], m[1]);
				final AiRoutes.Field f = AiRoutes.field(m[0], m[1], m[2]);
				long1++;
				if (f.dist[e.to()] > (left + 1))
				{
					dear++;
					sample = n.name() + " -> node " + e.to() + ": " + (int) f.dist[e.to()] + " for " + (int) left + " left";
				}
			}
		}
		check((long1 > 1000) && (dear == 0), long1 + " roads of 10 000+ from a landing: from the middle of each its end costs no more than what is left" + (dear == 0 ? "" : " - " + dear + " dearer, " + sample));
		// The price of the rule: a field is built many times a second.
		final List<int[]> places = new ArrayList<>();
		for (AiRoutes.Node n : AiRoutes.nodes())
		{
			if ((n != null) && ((n.id() % 7) == 0))
			{
				places.add(new int[]
				{
					n.x() + 137,
					n.y() - 91,
					n.z()
				});
			}
		}
		final int band = AiRoutes.band(56);
		AiRoutes.field(0, 0, 0, 56);
		AiRoutes.joinsAt(0, 0, 0, band, null);
		long t = System.nanoTime();
		int joins = 0;
		for (int[] at : places)
		{
			joins += AiRoutes.joinsAt(at[0], at[1], at[2], band, null).size();
		}
		final double joinMs = (System.nanoTime() - t) / 1e6 / places.size();
		t = System.nanoTime();
		for (int[] at : places)
		{
			AiRoutes.field(at[0], at[1], at[2] + 1, 56);
		}
		final double fieldMs = (System.nanoTime() - t) / 1e6 / places.size();
		System.out.println("  " + places.size() + " places: the joins " + String.format("%.4f", joinMs) + " ms a place (" + joins + " found), a whole field " + String.format("%.3f", fieldMs) + " ms");
		check(joinMs < (fieldMs * 0.25), "the joins take under a quarter of a field's time: " + String.format("%.1f", (100 * joinMs) / fieldMs) + " %");
	}

	// ---------------------------------------------------------------- the wiring by the text

	private static void wiring(Path dir) throws Exception
	{
		System.out.println("--- the wiring by the text");
		final String move = Files.readString(dir.resolve("AiMove.java")).replace("\r\n", "\n");
		final String learned = Files.readString(dir.resolve("AiLearned.java")).replace("\r\n", "\n");
		final String routes = Files.readString(dir.resolve("AiRoutes.java")).replace("\r\n", "\n");
		check(move.contains(">= STALL_MOVE) || player.isCastingNow())\n\t\t{\n\t\t\t_stillX = player.getX();"), "AiMove: a bot in the middle of a cast does not stall");
		final int add = learned.indexOf("static boolean addTrap(");
		final int sick = learned.indexOf("AiWorldHealth.sick()", add);
		final int land = learned.indexOf("AiRoutes.landingAt(x, y, z)", add);
		check((add > 0) && (land > add) && (land < sick), "AiLearned.addTrap: the landing is asked first, before the sick world");
		check(routes.contains("if (landingAt(t[0], t[1], t[2]) != null)\n\t\t\t{\n\t\t\t\tlandings++;"), "AiRoutes.load: a saved trap on a landing marks no edge");
		final int build = routes.indexOf("private static Field buildField(");
		final int plan = routes.indexOf("static Route plan(int x, int y, int z, int gx, int gy, int gz, Set<Integer> skip, int level, boolean avoidTowns, Shut shut)");
		check((build > 0) && (routes.indexOf("joinsAt(g, x, y, z, band, shut)", build) < routes.indexOf("relaxedEntries(nodes, x, y, shut", build)), "AiRoutes.buildField: the joins before the entries without the slope check");
		check((plan > 0) && (routes.indexOf("joinsAt(g, x, y, z, band, shut)", plan) > plan) && (routes.indexOf("joined.put(to, j);", plan) > plan), "AiRoutes.plan: the road is planned with the joins");
	}
}
