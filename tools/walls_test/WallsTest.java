package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

/**
 * ADR-0059 (owner quiz 13.12, answer 5): the walls of the map editor and the new road edits.
 * <ul>
 * <li>AiWalls: crossing, touching, parallel and collinear moves, the height window (a bridge above the wall is not closed), polylines,
 * the cells of the index on the 512 border, negative world coordinates, a wall across the map, the stamp, "no walls - false"; the index
 * against single-wall snapshots on random walls.</li>
 * <li>AiRouteEdits on synthetic graphs: a moved node (its edges, their lengths, shared point arrays untouched), town / arrival not
 * moved, a road closed in one direction keeps the other, a wall cuts both directions.</li>
 * <li>AiRoutes.load + applyEdits as a whole on a small synthetic graph with a route_edits.json written into the working folder: the
 * result lines of every new type, the edges left, walls after the other edits (a drawn road is cut too), and a wall that crosses
 * nothing leaves the graph as it was.</li>
 * <li>The wiring by the text of src\aibots: AiPath (cell, chain, last hop, cache), AiMove (one straight-walk helper, the hot spots),
 * AiRoutes (two passes, no new costsChanged); each wiring check also has to catch a corrupted copy of the text.</li>
 * </ul>
 * No game, no database, no KB, no geodata. Run from an empty working folder (it writes data\aibots\route_edits.json there).
 * The last line: "WALLS TEST ALL OK (N)" or "WALLS TEST FAILED (...)".
 */
public final class WallsTest
{
	private static int _ok;
	private static int _bad;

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
			empty();
			geometry();
			heights();
			polylines();
			cells();
			randomIndex();
			moveNode();
			oneWay();
			cutWalls();
			applyWhole();
			wiring();
			System.out.println(_bad == 0 ? "WALLS TEST ALL OK (" + _ok + ")" : "WALLS TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("WALLS TEST FAILED: " + e);
		}
		System.out.flush();
		System.exit(code);
	}

	// ---------------------------------------------------------------- AiWalls

	private static AiRoutes.RouteEdit wall(String id, int[]... pts)
	{
		return new AiRoutes.RouteEdit(id, "wall", pts, false, "", "");
	}

	private static void walls(AiRoutes.RouteEdit... edits)
	{
		AiWalls.set(Arrays.asList(edits));
	}

	private static void empty()
	{
		final int s0 = AiWalls.stamp();
		AiWalls.set(List.of());
		check(AiWalls.stamp() == (s0 + 1), "stamp: an empty snapshot is a new snapshot (" + s0 + " -> " + AiWalls.stamp() + ")");
		check(!AiWalls.any(), "no walls: any() is false");
		check(!AiWalls.near(0, 0, 0, 1000) && !AiWalls.crosses(-100, 0, 0, 100, 0, 0) && !AiWalls.crossesLine(new int[][] { { -100, 0, 0 }, { 100, 0, 0 } }) && !AiWalls.crossesLine(List.of(new int[] { -100, 0, 0 }, new int[] { 100, 0, 0 })), "no walls: near / crosses / crossesLine are false");
		AiWalls.set(null);
		check(!AiWalls.any() && (AiWalls.stamp() == (s0 + 2)), "set(null): no walls, a new stamp");
		walls(new AiRoutes.RouteEdit("r", "road", new int[][] { { 0, -100, 0 }, { 0, 100, 0 } }, false, "", ""), new AiRoutes.RouteEdit("b", "block", new int[][] { { 0, -100, 0 }, { 0, 100, 0 } }, false, "", ""));
		check(!AiWalls.any() && !AiWalls.crosses(-50, 0, 0, 50, 0, 0), "edits of other types are no walls");
		walls(wall("one", new int[] { 5, 5, 0 }));
		check(!AiWalls.any(), "a wall of one point is no wall");
		walls(wall("same", new int[] { 5, 5, 0 }, new int[] { 5, 5, 300 }));
		check(!AiWalls.any() && (AiWalls.segmentsOf("same") == 0), "two points at one x, y make no segment");
		walls(wall("noz", new int[] { 0, -100 }, new int[] { 0, 100 }));
		check(!AiWalls.any(), "points without z are dropped");
		walls(wall("a", new int[] { 0, -100, 0 }, new int[] { 0, 100, 0 }));
		check(AiWalls.any() && (AiWalls.segmentsOf("a") == 1) && (AiWalls.segmentsOf("b") == 0), "one segment: any(), segmentsOf");
		final int s1 = AiWalls.stamp();
		walls(wall("a", new int[] { 0, -100, 0 }, new int[] { 0, 100, 0 }));
		check(AiWalls.stamp() == (s1 + 1), "stamp: the same walls again are a new snapshot");
	}

	private static void geometry()
	{
		walls(wall("a", new int[] { 0, -100, 0 }, new int[] { 0, 100, 0 }));
		check(AiWalls.crosses(-50, 0, 0, 50, 0, 0), "a move across the wall crosses it");
		check(AiWalls.crosses(50, 0, 0, -50, 0, 0), "the move back crosses it too");
		check(!AiWalls.crosses(-50, 200, 0, 50, 200, 0), "past the wall's end: no crossing");
		check(!AiWalls.crosses(-50, 0, 0, -10, 0, 0), "a move short of the wall: no crossing");
		check(AiWalls.crosses(-50, 100, 0, 50, 100, 0), "a move through the wall's end point crosses (touching counts)");
		check(AiWalls.crosses(-50, 0, 0, 0, 0, 0), "a move that ends on the wall crosses");
		check(AiWalls.crosses(0, 0, 0, 50, 0, 0), "a move that starts on the wall crosses");
		check(AiWalls.crosses(-50, -150, 0, 50, -50, 0), "a slanted move across the wall crosses");
		check(AiWalls.crosses(0, -300, 0, 0, 0, 0), "a move along the wall's line into it crosses (overlap)");
		check(AiWalls.crosses(0, -300, 0, 0, 300, 0), "a move along the wall's line over all of it crosses");
		check(AiWalls.crosses(0, 100, 0, 0, 300, 0), "a move along the line from the wall's end crosses (one common point)");
		check(!AiWalls.crosses(0, 150, 0, 0, 300, 0), "on the wall's line without an overlap: no crossing");
		check(!AiWalls.crosses(10, -300, 0, 10, 300, 0), "parallel beside the wall: no crossing");
		check(!AiWalls.crosses(0, 0, 0, 0, 0, 0), "a move of no length crosses nothing (even on the wall)");
		check(AiWalls.near(20, 0, 0, 24) && AiWalls.near(23, 0, 0, 24), "near: 20 and 23 from the wall are nearer than 24");
		check(!AiWalls.near(24, 0, 0, 24), "near: exactly 24 is not nearer than 24 (strict)");
		check(AiWalls.near(0, 120, 0, 24) && !AiWalls.near(0, 125, 0, 24), "near: beyond the end the distance is to the end point (20 yes, 25 no)");
		check(!AiWalls.near(20, 0, 0, 0) && !AiWalls.near(0, 0, 0, -5), "near: clearance 0 or less - nothing is near");
		check(!AiWalls.crossesLine(new int[][] { { -50, 0, 0 } }) && !AiWalls.crossesLine(new int[0][]) && !AiWalls.crossesLine((int[][]) null) && !AiWalls.crossesLine((List<int[]>) null), "crossesLine: one point, no points, null - false");
		check(AiWalls.crossesLine(new int[][] { { -50, -500, 0 }, { -50, 0, 0 }, { 50, 0, 0 } }) && "a".equals(AiWalls.crossedBy(new int[][] { { -50, 0, 0 }, { 50, 0, 0 } })), "crossesLine: the second pair crosses; crossedBy names the wall");
		check(!AiWalls.crossesLine(new int[][] { { -50, 0 }, { 50, 0 } }), "crossesLine: a pair without z is skipped");
	}

	private static void heights()
	{
		walls(wall("a", new int[] { 0, -100, 0 }, new int[] { 0, 100, 0 }));
		check(AiWalls.crosses(-50, 0, AiWalls.ABOVE, 50, 0, AiWalls.ABOVE) && !AiWalls.crosses(-50, 0, AiWalls.ABOVE + 1, 50, 0, AiWalls.ABOVE + 1), "window: " + AiWalls.ABOVE + " above the wall is stopped, one more is not");
		check(AiWalls.crosses(-50, 0, -AiWalls.BELOW, 50, 0, -AiWalls.BELOW) && !AiWalls.crosses(-50, 0, -AiWalls.BELOW - 1, 50, 0, -AiWalls.BELOW - 1), "window: " + AiWalls.BELOW + " below the wall is stopped, one more is not");
		check(!AiWalls.crosses(-50, 0, 500, 50, 0, 500), "a bridge 500 above the wall is not closed");
		check(!AiWalls.crosses(-50, 0, -1000, 50, 0, -1000), "a cave 1000 below the wall is not closed");
		check(!AiWalls.crosses(-50, 0, 0, 50, 0, 1000), "a sloped move: 500 at the crossing - not closed");
		check(AiWalls.crosses(-50, 0, 0, 50, 0, 400), "a sloped move: 200 at the crossing - closed");
		check(AiWalls.near(20, 0, AiWalls.ABOVE, 24) && !AiWalls.near(20, 0, AiWalls.ABOVE + 1, 24) && !AiWalls.near(20, 0, -AiWalls.BELOW - 1, 24), "near: the same window");
		walls(wall("s", new int[] { 0, -100, 0 }, new int[] { 0, 100, 400 }));
		check(AiWalls.crosses(-50, 50, 300, 50, 50, 300) && !AiWalls.crosses(-50, 50, 0, 50, 50, 0), "a sloped wall: 300 high at y = 50 - a move at 300 is stopped, at 0 it is not");
		check(AiWalls.near(10, 50, 300, 24) && !AiWalls.near(10, 50, 0, 24), "near a sloped wall: the height at the nearest point");
		check(AiWalls.crosses(0, -300, 0, 0, 0, 0) && !AiWalls.crosses(0, -300, 1000, 0, 0, 1000), "collinear on a sloped wall: the window on the overlap");
	}

	private static void polylines()
	{
		walls(wall("p", new int[] { 0, 0, 0 }, new int[] { 1000, 0, 0 }, new int[] { 1000, 1000, 0 }));
		check(AiWalls.segmentsOf("p") == 2, "a polyline of 3 points is 2 segments");
		check(AiWalls.crosses(500, -50, 0, 500, 50, 0), "polyline: the first segment stops");
		check(AiWalls.crosses(950, 500, 0, 1050, 500, 0), "polyline: the second segment stops");
		check(!AiWalls.crosses(500, 500, 0, 600, 600, 0), "polyline: inside the corner nothing is crossed");
		check(AiWalls.crosses(900, -100, 0, 1100, 100, 0), "polyline: a move through the corner point crosses");
		check(AiWalls.crossesLine(List.of(new int[] { 400, 400, 0 }, new int[] { 950, 500, 0 }, new int[] { 1050, 500, 0 })), "crossesLine(List): the last pair crosses");
		walls(wall("x", new int[] { 0, -100, 0 }, new int[] { 0, 100, 0 }), wall("y", new int[] { 5000, -100, 0 }, new int[] { 5000, 100, 0 }));
		check("y".equals(AiWalls.crossedBy(new int[][] { { 4950, 0, 0 }, { 5050, 0, 0 } })) && "x".equals(AiWalls.crossedBy(new int[][] { { -50, 0, 0 }, { 50, 0, 0 } })), "two walls: crossedBy names the one crossed");
	}

	private static void cells()
	{
		walls(wall("c", new int[] { 512, -100, 0 }, new int[] { 512, 100, 0 }));
		check(AiWalls.crosses(511, 0, 0, 513, 0, 0), "cell border: a wall on x = 512 stops a move from cell 0 to cell 1");
		check(!AiWalls.crosses(500, 0, 0, 511, 0, 0), "cell border: a move inside cell 0 short of it does not cross");
		check(AiWalls.crosses(400, 0, 0, 512, 0, 0), "cell border: a move from cell 0 ending on the wall (cell 1) crosses");
		check(AiWalls.near(511, 0, 0, 24) && AiWalls.near(489, 0, 0, 24) && !AiWalls.near(488, 0, 0, 24), "cell border: near from cell 0 finds the wall in cell 1 (23 yes, 24 no)");
		check(AiWalls.near(535, 0, 0, 24) && !AiWalls.near(536, 0, 0, 24), "cell border: near from cell 1");
		walls(wall("n", new int[] { -1000, -600, -3000 }, new int[] { -1000, -400, -3000 }));
		check(AiWalls.crosses(-1100, -500, -3000, -900, -500, -3000), "negative coordinates: crossing");
		check(!AiWalls.crosses(-1100, -500, 0, -900, -500, 0), "negative coordinates: the height window");
		check(AiWalls.near(-990, -500, -3000, 24) && AiWalls.near(-1010, -500, -3000, 24) && !AiWalls.near(-1030, -500, -3000, 24), "negative coordinates: near on both sides");
		check(AiWalls.crosses(-1100, -600, -3000, -900, -600, -3000) && !AiWalls.crosses(-1100, -601, -3000, -900, -601, -3000), "negative coordinates: the end point at y = -600 counts, y = -601 does not");
		walls(wall("c0", new int[] { -1, -100, 0 }, new int[] { -1, 100, 0 }));
		check(AiWalls.crosses(-2, 0, 0, 0, 0, 0) && AiWalls.near(10, 0, 0, 24) && AiWalls.near(-20, 0, 0, 24), "cell -1 / cell 0 border at x = -1");
		walls(wall("wide", new int[] { -300000, -300000, 0 }, new int[] { 300000, 300000, 0 })); // A box of ~1172 x 1172 cells > WIDE_CELLS.
		check(AiWalls.crosses(0, -10, 0, 0, 10, 0) && AiWalls.crosses(250000, 249990, 0, 250000, 250010, 0) && AiWalls.near(100000, 100005, 0, 24), "a wall across the map (outside the index) still stops");
		check(!AiWalls.crosses(0, 10, 0, 0, 30, 0) && !AiWalls.near(100000, 100040, 0, 24), "a wall across the map: beside it - free");
		walls(wall("a", new int[] { 0, -100, 0 }, new int[] { 0, 100, 0 }));
		check(AiWalls.crosses(-100000, -100000, 0, 100000, 100000, 0), "a long move over few walls (no cell walk) crosses");
		check(!AiWalls.crosses(-100000, -99000, 0, 100000, 101000, 0), "a long move over few walls beside them does not");
	}

	/** The index of many walls against one snapshot per wall (where most moves take the "every segment" way). */
	private static void randomIndex()
	{
		final Random rnd = new Random(59);
		final List<AiRoutes.RouteEdit> all = new ArrayList<>();
		for (int i = 0; i < 40; i++)
		{
			final int x = rnd.nextInt(-5000, 5000);
			final int y = rnd.nextInt(-5000, 5000);
			final int z = rnd.nextInt(-300, 300);
			final int n = 2 + rnd.nextInt(3);
			final int[][] pts = new int[n][];
			int px = x;
			int py = y;
			for (int k = 0; k < n; k++)
			{
				pts[k] = new int[] { px, py, z + rnd.nextInt(-100, 100) };
				px += rnd.nextInt(-1500, 1500);
				py += rnd.nextInt(-1500, 1500);
			}
			all.add(wall("w" + i, pts));
		}
		final int cases = 3000;
		final int[][] moves = new int[cases][];
		for (int i = 0; i < cases; i++)
		{
			final int x = rnd.nextInt(-6000, 6000);
			final int y = rnd.nextInt(-6000, 6000);
			moves[i] = new int[] { x, y, rnd.nextInt(-400, 400), x + rnd.nextInt(-1500, 1500), y + rnd.nextInt(-1500, 1500), rnd.nextInt(-400, 400) };
		}
		final boolean[] crossAll = new boolean[cases];
		final boolean[] nearAll = new boolean[cases];
		AiWalls.set(all);
		for (int i = 0; i < cases; i++)
		{
			final int[] m = moves[i];
			crossAll[i] = AiWalls.crosses(m[0], m[1], m[2], m[3], m[4], m[5]);
			nearAll[i] = AiWalls.near(m[0], m[1], m[2], 300);
		}
		final boolean[] crossOne = new boolean[cases];
		final boolean[] nearOne = new boolean[cases];
		for (AiRoutes.RouteEdit w : all)
		{
			AiWalls.set(List.of(w));
			for (int i = 0; i < cases; i++)
			{
				final int[] m = moves[i];
				crossOne[i] |= AiWalls.crosses(m[0], m[1], m[2], m[3], m[4], m[5]);
				nearOne[i] |= AiWalls.near(m[0], m[1], m[2], 300);
			}
		}
		int crossDiff = 0;
		int nearDiff = 0;
		int crossHits = 0;
		int nearHits = 0;
		for (int i = 0; i < cases; i++)
		{
			crossDiff += crossAll[i] != crossOne[i] ? 1 : 0;
			nearDiff += nearAll[i] != nearOne[i] ? 1 : 0;
			crossHits += crossAll[i] ? 1 : 0;
			nearHits += nearAll[i] ? 1 : 0;
		}
		check(crossDiff == 0, "index: 40 walls answer crosses() as the 40 single-wall snapshots (" + crossDiff + " of " + cases + " differ, " + crossHits + " crossings)");
		check(nearDiff == 0, "index: 40 walls answer near() as the 40 single-wall snapshots (" + nearDiff + " of " + cases + " differ, " + nearHits + " near)");
		check((crossHits > 50) && (crossHits < (cases - 50)) && (nearHits > 50), "index: the random cases have both answers (" + crossHits + " crossings, " + nearHits + " near)");
	}

	// ---------------------------------------------------------------- AiRouteEdits

	private record Synth(List<AiRoutes.Node> nodes, List<List<AiRoutes.Edge>> out)
	{
	}

	/** 0 spot (0,0) - 1 spot (1000,0) - 2 spot (1000,1000); 3 town (3000,0), 4 arrival (5000,0) - edges both ways. */
	private static Synth synth()
	{
		final List<AiRoutes.Node> nodes = new ArrayList<>();
		nodes.add(new AiRoutes.Node(0, "spot", 0, 0, 0, 7, "A"));
		nodes.add(new AiRoutes.Node(1, "spot", 1000, 0, 0, 7, "B"));
		nodes.add(new AiRoutes.Node(2, "spot", 1000, 1000, 0, 7, "C"));
		nodes.add(new AiRoutes.Node(3, "town", 3000, 0, 0, 0, "30080.xml"));
		nodes.add(new AiRoutes.Node(4, "arrival", 5000, 0, 0, 1, "R"));
		nodes.add(null);
		final List<List<AiRoutes.Edge>> out = new ArrayList<>();
		for (int i = 0; i < nodes.size(); i++)
		{
			out.add(new ArrayList<>());
		}
		int id = 0;
		id = both(out, 0, 1, 1000, new int[][] { { 0, 0, 0 }, { 500, 0, 0 }, { 1000, 0, 0 } }, id);
		id = both(out, 1, 2, 1000, new int[][] { { 1000, 0, 0 }, { 1000, 1000, 0 } }, id);
		id = both(out, 1, 3, 2000, new int[][] { { 1000, 0, 0 }, { 3000, 0, 0 } }, id);
		both(out, 3, 4, 2000, new int[][] { { 3000, 0, 0 }, { 5000, 0, 0 } }, id);
		return new Synth(nodes, out);
	}

	private static int both(List<List<AiRoutes.Edge>> out, int a, int b, int len, int[][] pts, int id)
	{
		final int[][] back = new int[pts.length][];
		for (int i = 0; i < pts.length; i++)
		{
			back[i] = pts[pts.length - 1 - i];
		}
		out.get(a).add(new AiRoutes.Edge(a, b, len, pts, id));
		out.get(b).add(new AiRoutes.Edge(b, a, len, back, id + 1));
		return id + 2;
	}

	private static AiRoutes.Edge edge(List<List<AiRoutes.Edge>> out, int from, int to)
	{
		for (AiRoutes.Edge e : out.get(from))
		{
			if (e.to() == to)
			{
				return e;
			}
		}
		return null;
	}

	private static int count(List<List<AiRoutes.Edge>> out)
	{
		int n = 0;
		for (List<AiRoutes.Edge> l : out)
		{
			n += l.size();
		}
		return n;
	}

	private static void moveNode()
	{
		Synth g = synth();
		final int[] shared = edge(g.out(), 0, 1).pts()[2];
		final int id01 = edge(g.out(), 0, 1).id();
		final String moved = AiRouteEdits.move(g.nodes(), g.out(), new int[] { 1010, 10, 50 }, new int[] { 1000, 300, 0 });
		check(moved.equals("moved node 1 (B) by 300 to 1000,300,0, 6 edge end(s) changed"), "move: result line - 3 roads both ways (" + moved + ")");
		final AiRoutes.Node b = g.nodes().get(1);
		check((b.x() == 1000) && (b.y() == 300) && (b.z() == 0) && b.kind().equals("spot") && (b.ref() == 7) && b.name().equals("B") && (b.id() == 1), "move: the node record is replaced (place new, kind / ref / name / id kept)");
		final AiRoutes.Edge e01 = edge(g.out(), 0, 1);
		final AiRoutes.Edge e10 = edge(g.out(), 1, 0);
		final AiRoutes.Edge e12 = edge(g.out(), 1, 2);
		final AiRoutes.Edge e21 = edge(g.out(), 2, 1);
		check(Arrays.equals(e01.pts()[2], new int[] { 1000, 300, 0 }) && Arrays.equals(e10.pts()[0], new int[] { 1000, 300, 0 }), "move: the end point of the incoming and the start of the outgoing edge");
		check(Arrays.equals(e12.pts()[0], new int[] { 1000, 300, 0 }) && Arrays.equals(e21.pts()[1], new int[] { 1000, 300, 0 }), "move: the other road of the node too");
		check(Arrays.equals(e01.pts()[1], new int[] { 500, 0, 0 }) && Arrays.equals(e01.pts()[0], new int[] { 0, 0, 0 }), "move: the other points of the edge stay");
		final long len01 = Math.round(1000 + (Math.hypot(500, 300) - 500));
		final long len12 = Math.round(1000 + (700 - 1000));
		check((e01.len() == len01) && (e10.len() == len01), "move: the length changes by the end segment (" + e01.len() + " / " + e10.len() + ", expected " + len01 + ")");
		check((e12.len() == len12) && (e21.len() == len12), "move: the shorter road (" + e12.len() + ", expected " + len12 + ")");
		check((e01.id() == id01) && (count(g.out()) == 8), "move: the edge ids and the number of edges are kept");
		check(Arrays.equals(shared, new int[] { 1000, 0, 0 }), "move: the old point arrays (shared with other edges) are not changed in place");
		check(edge(g.out(), 1, 3).pts()[0][1] == 300, "move: the road to the town starts at the new place");
		check(Arrays.equals(edge(g.out(), 3, 4).pts()[0], new int[] { 3000, 0, 0 }) && (edge(g.out(), 3, 4).len() == 2000), "move: edges of other nodes are not touched");

		g = synth();
		final String town = AiRouteEdits.move(g.nodes(), g.out(), new int[] { 3000, 0, 0 }, new int[] { 3200, 0, 0 });
		check(town.equals("skipped: node 3 is a town gatekeeper - it does not move") && (g.nodes().get(3).x() == 3000) && (edge(g.out(), 1, 3).pts()[1][0] == 3000), "move: a town gatekeeper does not move (" + town + ")");
		final String arrival = AiRouteEdits.move(g.nodes(), g.out(), new int[] { 5000, 0, 0 }, new int[] { 5200, 0, 0 });
		check(arrival.equals("skipped: node 4 is a teleport arrival - it does not move") && (g.nodes().get(4).x() == 5000), "move: a teleport arrival does not move (" + arrival + ")");
		final String none = AiRouteEdits.move(g.nodes(), g.out(), new int[] { 9000, 9000, 0 }, new int[] { 9100, 9000, 0 });
		check(none.equals("skipped: no road node within " + AiRoutes.MATCH + " of 9000,9000,0"), "move: no node there (" + none + ")");
		final String high = AiRouteEdits.move(g.nodes(), g.out(), new int[] { 1000, 0, AiRoutes.SNAP_DZ + 1 }, new int[] { 1000, 300, 0 });
		check(high.startsWith("skipped: no road node") && (g.nodes().get(1).y() == 0), "move: a node " + (AiRoutes.SNAP_DZ + 1) + " lower is not matched");
		final String far = AiRouteEdits.move(g.nodes(), g.out(), new int[] { 1000, AiRoutes.MATCH + 1, 0 }, new int[] { 1000, 600, 0 });
		check(far.startsWith("skipped: no road node"), "move: a node " + (AiRoutes.MATCH + 1) + " away is not matched");
		final String noz = AiRouteEdits.move(g.nodes(), g.out(), new int[] { 1000, 0 }, new int[] { 1000, 300, 0 });
		check(noz.startsWith("skipped:"), "move: a point without height is skipped");
		g.nodes().add(new AiRoutes.Node(6, "edit", 1000, 250, 0, -1, "E"));
		g.out().add(new ArrayList<>());
		final String nearest = AiRouteEdits.move(g.nodes(), g.out(), new int[] { 1000, 200, 0 }, new int[] { 1100, 200, 0 });
		check(nearest.startsWith("moved node 6 (E)") && (g.nodes().get(1).x() == 1000), "move: of two nodes in range the nearer one moves (" + nearest + ")");
	}

	private static void oneWay()
	{
		final Synth g = synth();
		final int removed = AiRouteEdits.blockOneWay(g.nodes(), g.out(), new int[] { 0, 0, 0 }, new int[] { 1000, 0, 0 });
		check((removed == 1) && (edge(g.out(), 0, 1) == null) && (edge(g.out(), 1, 0) != null), "one way: 0 -> 1 closed, 1 -> 0 kept");
		check(count(g.out()) == 7, "one way: one directed edge less");
		final int back = AiRouteEdits.blockOneWay(g.nodes(), g.out(), new int[] { 1010, 0, 0 }, new int[] { 0, 20, 0 });
		check((back == 1) && (edge(g.out(), 1, 0) == null), "one way: then 1 -> 0 by its own edit (ends matched within " + AiRoutes.MATCH + ")");
		check(AiRouteEdits.blockOneWay(g.nodes(), g.out(), new int[] { 0, 0, 0 }, new int[] { 1000, 0, 0 }) == 0, "one way: nothing left to close - 0");
		check(AiRouteEdits.blockOneWay(g.nodes(), g.out(), new int[] { 1000, 0, 0 }, new int[] { 1000, 1000, AiRoutes.SNAP_DZ + 1 }) == 0, "one way: an end too high is not matched");
	}

	private static void cutWalls()
	{
		AiWalls.set(List.of());
		Synth g = synth();
		check((AiRouteEdits.cutByWalls(g.out(), new HashMap<>()) == 0) && (count(g.out()) == 8), "cut: no walls - nothing removed");
		walls(wall("w", new int[] { 900, 500, 0 }, new int[] { 1100, 500, 0 }));
		final Map<String, String> res = new HashMap<>();
		final int cut = AiRouteEdits.cutByWalls(g.out(), res);
		check((cut == 2) && (edge(g.out(), 1, 2) == null) && (edge(g.out(), 2, 1) == null), "cut: a wall across 1 - 2 removes both directions");
		check("2".equals(res.get("w")) && (res.size() == 1), "cut: the wall's count is 2 (" + res + ")");
		check((edge(g.out(), 0, 1) != null) && (count(g.out()) == 6), "cut: the other edges stay");
		g = synth();
		walls(wall("hi", new int[] { 900, 500, 1000 }, new int[] { 1100, 500, 1000 }), wall("v", new int[] { 2000, -50, 0 }, new int[] { 2000, 50, 0 }), wall("v2", new int[] { 4000, -50, 0 }, new int[] { 4000, 50, 0 }));
		final Map<String, String> two = new HashMap<>();
		check(AiRouteEdits.cutByWalls(g.out(), two) == 4, "cut: two walls on two roads - 4 edges; the wall 1000 above 1 - 2 cuts nothing");
		check("2".equals(two.get("v")) && "2".equals(two.get("v2")) && !two.containsKey("hi") && (edge(g.out(), 1, 2) != null), "cut: counted per wall (" + two + ")");
		g = synth();
		walls(wall("w", new int[] { 900, 500, 0 }, new int[] { 1100, 500, 0 }));
		check(AiRouteEdits.cutByWalls(g.out(), null) == 2, "cut: no result map - still cut");
		g = synth();
		walls(wall("touch", new int[] { 1000, 1000, 0 }, new int[] { 1200, 1200, 0 }));
		check((AiRouteEdits.cutByWalls(g.out(), new HashMap<>()) == 2) && (edge(g.out(), 1, 2) == null), "cut: a wall starting at a node cuts its road (touching counts)");
	}

	// ---------------------------------------------------------------- AiRoutes.load + applyEdits

	/** A spot 0 A (0,0), 1 B (2000,0), 3 C (2000,2000), 5 D (4000,2000); town 2 T (0,2000); arrival 4 R (4000,0); 6 two-way roads. */
	private static final String GRAPH = "{\"nodes\":[[0,\"spot\",0,0,0,1,\"A\"],[1,\"spot\",2000,0,0,1,\"B\"],[2,\"town\",0,2000,0,0,\"T\"],[3,\"spot\",2000,2000,0,1,\"C\"],[4,\"arrival\",4000,0,0,1,\"R\"],[5,\"spot\",4000,2000,0,1,\"D\"]],\"edges\":[" //
		+ road(0, 1, 2000, "[0,0,0],[1000,0,0],[2000,0,0]", "[2000,0,0],[1000,0,0],[0,0,0]") + "," //
		+ road(0, 2, 2000, "[0,0,0],[0,2000,0]", "[0,2000,0],[0,0,0]") + "," //
		+ road(1, 3, 2000, "[2000,0,0],[2000,2000,0]", "[2000,2000,0],[2000,0,0]") + "," //
		+ road(1, 4, 2000, "[2000,0,0],[4000,0,0]", "[4000,0,0],[2000,0,0]") + "," //
		+ road(3, 5, 2000, "[2000,2000,0],[4000,2000,0]", "[4000,2000,0],[2000,2000,0]") + "," //
		+ road(4, 5, 2000, "[4000,0,0],[4000,2000,0]", "[4000,2000,0],[4000,0,0]") + "],\"zones\":{}}";

	private static String road(int a, int b, int len, String pts, String back)
	{
		return "{\"a\":" + a + ",\"b\":" + b + ",\"len\":" + len + ",\"pts\":[" + pts + "],\"back\":[" + back + "]}";
	}

	private static AiRoutes.RouteEdit edit(String id, String type, boolean oneway, int[]... pts)
	{
		return new AiRoutes.RouteEdit(id, type, pts, oneway, "", "2026-12-13");
	}

	private static Set<String> edgeSet()
	{
		final Set<String> set = new TreeSet<>();
		for (AiRoutes.Edge e : AiRoutes.allEdges())
		{
			set.add(e.from() + ">" + e.to());
		}
		return set;
	}

	private static String graphPrint()
	{
		final StringBuilder sb = new StringBuilder();
		for (AiRoutes.Node n : AiRoutes.nodes())
		{
			sb.append(n).append('\n');
		}
		for (AiRoutes.Edge e : AiRoutes.allEdges())
		{
			sb.append(e.from()).append('>').append(e.to()).append(' ').append(e.len()).append(' ').append(e.id()).append(' ').append(Arrays.deepToString(e.pts())).append('\n');
		}
		return sb.toString();
	}

	private static void load(List<AiRoutes.RouteEdit> edits) throws IOException
	{
		if (edits == null)
		{
			Files.deleteIfExists(AiRoutes.EDITS_FILE);
		}
		else
		{
			AiRoutes.writeEdits(edits);
		}
		AiRoutes.load(AiData.parseJson(GRAPH));
	}

	private static void applyWhole() throws IOException
	{
		load(null);
		final String plain = graphPrint();
		check(edgeSet().size() == 12, "load: the synthetic graph without edits has 12 directed edges (" + edgeSet() + ")");
		check(!AiWalls.any(), "load without edits: an empty wall snapshot");

		final int before = AiWalls.stamp();
		load(List.of(edit("w2", "wall", false, new int[] { -500, 1000, 1000 }, new int[] { 500, 1000, 1000 }), edit("w4", "wall", false, new int[] { 9000, 9000, 0 }, new int[] { 9500, 9000, 0 })));
		check(AiWalls.any() && (AiWalls.stamp() > before), "load: walls set at the load, a new stamp");
		check(graphPrint().equals(plain), "load: walls that cross no road (one 1000 above it) leave nodes, edges, lengths, ids and points as they were");
		check(AiRoutes.editResult("w2").equals("wall of 1 segment(s), closed 0 directed edge(s)"), "result of a wall that closes nothing (" + AiRoutes.editResult("w2") + ")");

		final List<AiRoutes.RouteEdit> edits = new ArrayList<>();
		edits.add(edit("w1", "wall", false, new int[] { 3000, -500, 0 }, new int[] { 3000, 500, 0 })); // First in the file, applied last.
		edits.add(edit("m1", "move", false, new int[] { 2000, 2000, 0 }, new int[] { 2100, 2300, 0 }));
		edits.add(edit("m2", "move", false, new int[] { 0, 2000, 0 }, new int[] { 100, 2100, 0 }));
		edits.add(edit("m3", "move", false, new int[] { 4000, 0, 0 }, new int[] { 4100, 0, 0 }));
		edits.add(edit("m4", "move", false, new int[] { 9000, 9000, 0 }, new int[] { 9100, 9000, 0 }));
		edits.add(edit("o1", "block", true, new int[] { 0, 0, 0 }, new int[] { 2000, 0, 0 }));
		edits.add(edit("b2", "block", false, new int[] { 4000, 0, 0 }, new int[] { 4000, 2000, 0 }));
		edits.add(edit("r1", "road", false, new int[] { 0, 0, 0 }, new int[] { 1500, -800, 0 }, new int[] { 4000, 0, 0 }));
		edits.add(edit("w2", "wall", false, new int[] { -500, 1000, 1000 }, new int[] { 500, 1000, 1000 }));
		edits.add(edit("w3", "wall", false, new int[] { 5000, 5000, 0 }, new int[] { 5000, 5000, 0 }));
		edits.add(edit("w0", "wall", false, new int[] { 5000, 5000, 0 }));
		edits.add(edit("u1", "foo", false, new int[] { 0, 0, 0 }, new int[] { 2000, 0, 0 }));
		load(edits);
		check(AiRoutes.editResult("m1").equals("moved node 3 (C) by 316 to 2100,2300,0, 4 edge end(s) changed"), "result: move (" + AiRoutes.editResult("m1") + ")");
		check(AiRoutes.editResult("m2").equals("skipped: node 2 is a town gatekeeper - it does not move"), "result: move of a town (" + AiRoutes.editResult("m2") + ")");
		check(AiRoutes.editResult("m3").equals("skipped: node 4 is a teleport arrival - it does not move"), "result: move of an arrival (" + AiRoutes.editResult("m3") + ")");
		check(AiRoutes.editResult("m4").equals("skipped: no road node within 300 of 9000,9000,0"), "result: move of nothing (" + AiRoutes.editResult("m4") + ")");
		check(AiRoutes.editResult("o1").equals("closed 1 directed edge(s), one way"), "result: one-way block (" + AiRoutes.editResult("o1") + ")");
		check(AiRoutes.editResult("b2").equals("closed 2 directed edge(s)"), "result: the old block closes both ways (" + AiRoutes.editResult("b2") + ")");
		check(AiRoutes.editResult("r1").startsWith("joined node 0 (A) and node 4 (R), length "), "result: the old road (" + AiRoutes.editResult("r1") + ")");
		check(AiRoutes.editResult("w1").equals("wall of 1 segment(s), closed 4 directed edge(s)"), "result: the wall closes the road B - R and the drawn road A - R, both ways (" + AiRoutes.editResult("w1") + ")");
		check(AiRoutes.editResult("w2").equals("wall of 1 segment(s), closed 0 directed edge(s)"), "result: the wall above the road A - T (" + AiRoutes.editResult("w2") + ")");
		check(AiRoutes.editResult("w3").equals("skipped: the wall has no length"), "result: a wall of two equal points (" + AiRoutes.editResult("w3") + ")");
		check(AiRoutes.editResult("w0").equals("skipped: fewer than 2 points"), "result: a wall of one point (" + AiRoutes.editResult("w0") + ")");
		check(AiRoutes.editResult("u1").equals("skipped: unknown type foo"), "result: an unknown type stays skipped (" + AiRoutes.editResult("u1") + ")");
		final Set<String> left = edgeSet();
		final Set<String> expected = new TreeSet<>(List.of("1>0", "0>2", "2>0", "1>3", "3>1", "3>5", "5>3"));
		check(left.equals(expected), "edges left: " + left + ", expected " + expected);
		final AiRoutes.Node c = AiRoutes.nodes()[3];
		check((c.x() == 2100) && (c.y() == 2300) && (AiRoutes.nodes()[2].x() == 0) && (AiRoutes.nodes()[4].x() == 4000), "nodes: C moved, the town and the arrival not");
		for (AiRoutes.Edge e : AiRoutes.allEdges())
		{
			if (e.from() == 3)
			{
				check(Arrays.equals(e.pts()[0], new int[] { 2100, 2300, 0 }), "edge " + e.from() + ">" + e.to() + " starts at the moved C");
			}
			if (e.to() == 3)
			{
				check(Arrays.equals(e.pts()[e.pts().length - 1], new int[] { 2100, 2300, 0 }), "edge " + e.from() + ">" + e.to() + " ends at the moved C");
			}
		}
		check(AiWalls.any() && (AiWalls.segmentsOf("w1") == 1) && (AiWalls.segmentsOf("w0") == 0), "walls after the load: w1 is in the snapshot, the skipped w0 is not");
		check(AiWalls.crosses(2900, 0, 0, 3100, 0, 0), "walls after the load: AiPath / AiMove see the wall");

		final int stamp = AiWalls.stamp();
		load(List.of());
		check(!AiWalls.any() && (AiWalls.stamp() > stamp), "load with an empty edit list: the walls are gone, a new stamp");
		check(graphPrint().equals(plain), "load with an empty edit list: the graph is the plain one again");
		load(null);
		check(graphPrint().equals(plain) && !AiWalls.any(), "load without the file: the plain graph, no walls");
	}

	// ---------------------------------------------------------------- the wiring by the text of src\aibots

	private interface Rule
	{
		boolean holds(String text);
	}

	/** The rule holds on the source and is broken by the corruption (the old text replaced by the new one). */
	private static void wired(String text, String file, Rule rule, String what, String from, String to)
	{
		check(rule.holds(text), file + ": " + what);
		if (from != null)
		{
			final boolean found = text.contains(from);
			check(found, file + ": the corruption's text is there (" + what + ")");
			check(!found || !rule.holds(text.replace(from, to)), file + ": a corrupted copy is caught (" + what + ")");
		}
	}

	/** Code lines (not comment lines) containing {@code what}. */
	private static List<String> codeLines(String text, String what)
	{
		final List<String> list = new ArrayList<>();
		for (String line : text.split("\n"))
		{
			final String t = line.trim();
			if (t.startsWith("*") || t.startsWith("//") || t.startsWith("/*"))
			{
				continue;
			}
			if (line.contains(what))
			{
				list.add(t);
			}
		}
		return list;
	}

	private static int occurrences(String text, String what)
	{
		int n = 0;
		for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + what.length()))
		{
			n++;
		}
		return n;
	}

	/** The body of the method that starts at {@code signature} (brace matching), or "" when there is none. */
	private static String body(String text, String signature)
	{
		final int at = text.indexOf(signature);
		if (at < 0)
		{
			return "";
		}
		final int open = text.indexOf('{', at);
		int depth = 0;
		for (int i = open; i < text.length(); i++)
		{
			final char ch = text.charAt(i);
			if (ch == '{')
			{
				depth++;
			}
			else if (ch == '}')
			{
				depth--;
				if (depth == 0)
				{
					return text.substring(open, i + 1);
				}
			}
		}
		return "";
	}

	private static void wiring() throws Exception
	{
		final Path root = projectRoot();
		check(root != null, "the project root is found (src\\aibots\\AiWalls.java upwards)");
		if (root == null)
		{
			return;
		}
		final String path = read(root.resolve("src").resolve("aibots").resolve("AiPath.java"));
		final String move = read(root.resolve("src").resolve("aibots").resolve("AiMove.java"));
		final String routes = read(root.resolve("src").resolve("aibots").resolve("AiRoutes.java"));

		// AiPath: the four places.
		wired(path, "AiPath", t -> body(t, "private boolean blocked(int wx, int wy, int z)").contains("return _walls && AiWalls.near(wx, wy, z, WALL_CLEARANCE);") && t.contains("private static final int WALL_CLEARANCE = 24;"), "blocked: a cell nearer than 24 to a wall is closed", "AiWalls.near(wx, wy, z, WALL_CLEARANCE)", "false");
		wired(path, "AiPath", t -> t.contains("if (blocked(wx, wy, nz) && ((Math.abs(nx - _sgx) > 2) || (Math.abs(ny - _sgy) > 2)))"), "the 2 cells around the start stay open", "(Math.abs(nx - _sgx) > 2) || (Math.abs(ny - _sgy) > 2)", "true");
		wired(path, "AiPath", t -> t.contains("_geo.canMoveToTarget(cur[0], cur[1], cur[2], c[0], c[1], c[2], instanceId) && (!_walls || !AiWalls.crosses(cur[0], cur[1], cur[2], c[0], c[1], c[2]))"), "chain: a hop across a wall is not taken", " && (!_walls || !AiWalls.crosses(cur[0], cur[1], cur[2], c[0], c[1], c[2]))", "");
		wired(path, "AiPath", t -> t.contains("_geo.canMoveToTarget(last[0], last[1], last[2], t.tx, t.ty, gz, t.instanceId) && (!_walls || !AiWalls.crosses(last[0], last[1], last[2], t.tx, t.ty, gz))"), "the last hop to the goal is not taken across a wall", " && (!_walls || !AiWalls.crosses(last[0], last[1], last[2], t.tx, t.ty, gz))", "");
		wired(path, "AiPath", t -> body(t, "private static boolean valid(List<int[]> pts, int x, int y, int z, int instanceId)").contains("&& (!AiWalls.any() || !AiWalls.crosses(x, y, z, p[0], p[1], p[2]))"), "the cache: the first hop across a wall is not valid", "!AiWalls.crosses(x, y, z, p[0], p[1], p[2])", "true");
		// E10 (ADR-0062): the record also keeps "no path within the budget" - both kinds carry the wall stamp of their search.
		wired(path, "AiPath", t -> t.contains("&& (c.walls() == AiWalls.stamp()))") && t.contains("new Cached(pts, System.currentTimeMillis(), walls, false, 0)") && t.contains("new Cached(null, System.currentTimeMillis(), walls, true, search.doorStamp)"), "the cache: a path of another wall stamp is not served", " && (c.walls() == AiWalls.stamp())", "");
		wired(path, "AiPath", t -> (t.indexOf("final int walls = AiWalls.stamp();") >= 0) && (t.indexOf("final int walls = AiWalls.stamp();") < t.indexOf("final List<int[]> pts = search.find(t);")), "the cache: the stamp is taken before the search", null, null);
		wired(path, "AiPath", t -> t.contains("_walls = AiWalls.any();"), "the walls are read once per search (any())", "_walls = AiWalls.any();", "_walls = true;");
		final List<String> pathMoves = codeLines(path, "canMoveToTarget(");
		int guarded = 0;
		for (String l : pathMoves)
		{
			guarded += l.contains("AiWalls.crosses(") ? 1 : 0;
		}
		check((pathMoves.size() == 3) && (guarded == 3), "AiPath: all " + pathMoves.size() + " move checks (chain, last hop, cache) also ask the walls (" + guarded + ")");

		// AiMove: one helper, every straight walk through it, the hot spots.
		final String helper = body(move, "static boolean walkStraight(GeoEngine geo, int x, int y, int z, int tx, int ty, int tz, int instanceId)");
		wired(move, "AiMove", t -> body(t, "static boolean walkStraight(GeoEngine geo, int x, int y, int z, int tx, int ty, int tz, int instanceId)").contains("return geo.canMoveToTarget(x, y, z, tx, ty, tz, instanceId) && (!AiWalls.any() || !AiWalls.crosses(x, y, z, tx, ty, tz));"), "walkStraight: the core's check and no wall", "!AiWalls.crosses(x, y, z, tx, ty, tz)", "true");
		check(!helper.isEmpty(), "AiMove: walkStraight is there");
		final List<String> moveChecks = codeLines(move, "canMoveToTarget(");
		check((moveChecks.size() == 1) && moveChecks.get(0).contains("AiWalls.crosses("), "AiMove: canMoveToTarget is called only inside walkStraight (" + moveChecks + ")");
		final int calls = occurrences(move, "walkStraight(") - 1;
		check(calls >= 8, "AiMove: the straight walks go through walkStraight (" + calls + " calls: frozen step, learned road point, reach, lane x2, corner cut, fan, side step)");
		wired(move, "AiMove", t -> t.contains("if (AiPath.doorBetween(px, py, pz, node.getX(), node.getY(), node.getZ(), instanceId) || (walls && AiWalls.crosses(px, py, pz, node.getX(), node.getY(), node.getZ())))"), "reach: the core's path is refused through a wall, next to the door check", " || (walls && AiWalls.crosses(px, py, pz, node.getX(), node.getY(), node.getZ()))", "");
		wired(move, "AiMove", t -> body(t, "static String reach(int x, int y, int z, int tx, int ty, int tz, int instanceId)").contains("if (walkStraight(geo, x, y, z, tx, ty, tz, instanceId))"), "reach: \"direct\" only through walkStraight", "if (walkStraight(geo, x, y, z, tx, ty, tz, instanceId))", "if (geo.canMoveToTarget(x, y, z, tx, ty, tz, instanceId))");
		for (String why : new String[] { "BOUNCES", "FROZEN", "REPEATED", "CAUGHT" })
		{
			final String call = "AiHotspots.note(_bot.getName(), AiHotspots.Why." + why + ", player.getX(), player.getY(), player.getZ(), ";
			check(occurrences(move, call) == 1, "AiMove: one hot spot note " + why);
			final int at = move.indexOf(call);
			final int log = move.indexOf(": " + why);
			check((at > 0) && (log > 0) && (at > log) && ((at - log) < 800), "AiMove: the " + why + " note stands right after its log line");
		}
		check(occurrences(move, "AiHotspots.sample(") == 1, "AiMove: one sampler call");
		wired(move, "AiMove", t -> t.contains("if (!_pumping && !player.isInCombat())\n\t\t{\n\t\t\tAiHotspots.sample(_bot.getName(), player.getX(), player.getY(), player.getZ(), x, y, now, why);"), "the sampler: once per caller's tick, not in combat", "!_pumping && !player.isInCombat()", "true");
		wired(move, "AiMove", t -> t.contains("_pumping = true;") && t.contains("_pumping = false;"), "pump marks its go()", "_pumping = true;", "");

		// AiRoutes: two passes, walls last, no new costsChanged.
		final String apply = body(routes, "private static int applyEdits(List<Node> nodes, List<List<Edge>> out, int edgeId)");
		wired(routes, "AiRoutes", t ->
		{
			final String b = body(t, "private static int applyEdits(List<Node> nodes, List<List<Edge>> out, int edgeId)");
			final int set = b.indexOf("AiWalls.set(walls);");
			final int cut = b.indexOf("AiRouteEdits.cutByWalls(out, cut);");
			final int loopEnd = b.indexOf("skipped: unknown type");
			return (set > loopEnd) && (loopEnd > 0) && (cut > set);
		}, "applyEdits: the walls after every other edit, then the cut", "AiWalls.set(walls);", "");
		check(!apply.contains("costsChanged"), "applyEdits: no costsChanged of its own (load calls it at the end)");
		check(apply.contains("AiRouteEdits.move(nodes, out, p[0], p[p.length - 1])") && apply.contains("e.type().equals(\"block\") && e.oneway()") && apply.contains("AiRouteEdits.blockOneWay(nodes, out, p[0], p[p.length - 1])"), "applyEdits: the move and the one-way block branches");
		check(apply.contains("case \"block\":") && apply.contains("removed > 0 ? \"closed \" + removed + \" directed edge(s)\" : \"no road between these ends any more\""), "applyEdits: the old block branch is kept");
		wired(routes, "AiRoutes", t -> body(t, "static void load(Object root)").contains("AiWalls.set(List.of());"), "load without the graph: an empty wall snapshot too", "AiWalls.set(List.of());", "");
		check(body(routes, "static void load(Object root)").trim().endsWith("costsChanged();\n\t}"), "AiRoutes.load: costsChanged stays the last statement (after the walls cut the edges)");
	}

	/** The project root: upwards from the harness classes, then from the working folder; {@code null} = not found. */
	private static Path projectRoot()
	{
		final List<Path> starts = new ArrayList<>();
		try
		{
			starts.add(Paths.get(WallsTest.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
		}
		catch (Exception e)
		{
			System.out.println("note: the harness classes have no file location (" + e + "), the working folder is tried");
		}
		starts.add(Paths.get(System.getProperty("user.dir")));
		for (Path start : starts)
		{
			for (Path p = start.toAbsolutePath(); p != null; p = p.getParent())
			{
				if (Files.isRegularFile(p.resolve("src").resolve("aibots").resolve("AiWalls.java")))
				{
					return p;
				}
			}
		}
		return null;
	}

	/** A source as text with "\n" line ends whatever the file has. */
	private static String read(Path file) throws IOException
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n');
	}
}
