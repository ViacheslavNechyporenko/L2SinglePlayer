package org.l2jmobius.gameserver.aibots;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.l2jmobius.gameserver.aibots.AiData.Town;
import org.l2jmobius.gameserver.aibots.AiData.Zone;
import org.l2jmobius.gameserver.aibots.AiRoutes.Edge;
import org.l2jmobius.gameserver.aibots.AiRoutes.Node;

/**
 * ADR-0054 (CPU hot spots, owner quiz 12.12 "only exact fixes"): the walking fields of AiRoutes after the change are the same numbers,
 * bit for bit, as the search before it - on the real road graph (kb\routes.json with the live road edits and traps).
 * <ul>
 * <li>{@code REF_*} below is the search as it was before ADR-0054 (copied from the source of commit 74f6044): the old offroad, the old
 * entry loop, the old Dijkstra that asks edgeCost per edge and looks every node up in the (empty) set of banned nodes.</li>
 * <li>The new code is called through its real entries: AiRoutes.bandField / nodeField / plan / offroad.</li>
 * </ul>
 * Also: the cache (second request admission, the limit, the stamp after a trap / a reload of the roads / of the KB, readers against a
 * writer), the cells of the NPC index of AiSocial, the story turn of AiLife, the launcher of the models (by text).
 * Run from a folder with data\aibots\kb (run.ps1 makes it). Argument: the project root. Last line: "PERF TEST ALL OK, N" or
 * "PERF TEST FAILED: ...".
 */
public final class PerfTest
{
	private static int _checks;
	private static final List<String> FAILED = new ArrayList<>();

	private static MethodHandle EDGE_COST;
	/** User quiz 25.12: the cost of an edge closed by monsters far above the band, as the last one to a goal among them. */
	private static MethodHandle LAST_COST;
	private static Method EDGE_COSTS;
	private static Method COSTS_AT;
	private static Field GRAPH;
	private static Method GRAPH_OUT;
	private static Map<?, ?> FIELDS;
	private static double SLOPE;
	private static int MIN_DZ;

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
		int code = 1;
		try
		{
			run(Path.of(args.length > 0 ? args[0] : "."));
			if (FAILED.isEmpty())
			{
				System.out.println("PERF TEST ALL OK, " + _checks);
				code = 0;
			}
			else
			{
				System.out.println("PERF TEST FAILED: " + FAILED.size() + " of " + _checks + " - " + FAILED.get(0));
			}
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("PERF TEST FAILED: " + t);
		}
		System.exit(code);
	}

	private static void run(Path project) throws Throwable
	{
		final MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(AiRoutes.class, MethodHandles.lookup());
		EDGE_COST = lookup.findStatic(AiRoutes.class, "edgeCost", MethodType.methodType(double.class, Edge.class, int.class));
		LAST_COST = lookup.findStatic(AiRoutes.class, "edgeCost", MethodType.methodType(double.class, Edge.class, int.class, boolean.class));
		final Class<?> graphClass = Class.forName(AiRoutes.class.getName() + "$Graph");
		EDGE_COSTS = AiRoutes.class.getDeclaredMethod("edgeCosts", graphClass, int.class);
		EDGE_COSTS.setAccessible(true);
		COSTS_AT = Class.forName(AiRoutes.class.getName() + "$EdgeCosts").getDeclaredMethod("at");
		COSTS_AT.setAccessible(true);
		GRAPH = AiRoutes.class.getDeclaredField("_graph");
		GRAPH.setAccessible(true);
		GRAPH_OUT = graphClass.getDeclaredMethod("out");
		GRAPH_OUT.setAccessible(true);
		final Field fields = AiRoutes.class.getDeclaredField("FIELDS");
		fields.setAccessible(true);
		FIELDS = (Map<?, ?>) fields.get(null);
		final Field slope = AiRoutes.class.getDeclaredField("OFFROAD_SLOPE");
		slope.setAccessible(true);
		SLOPE = slope.getDouble(null);
		final Field minDz = AiRoutes.class.getDeclaredField("OFFROAD_MIN_DZ");
		minDz.setAccessible(true);
		MIN_DZ = minDz.getInt(null);

		AiData.loadKb();
		final Node[] nodes = AiRoutes.nodes();
		final List<Edge> edges = AiRoutes.allEdges();
		final List<Town> towns = AiData.getTowns();
		final List<Zone> zones = AiData.getZones();
		int trapped = 0;
		for (Edge e : edges)
		{
			trapped += AiRoutes.isTrapped(e) ? 1 : 0;
		}
		System.out.println("graph: " + nodes.length + " nodes, " + edges.size() + " edges (" + trapped + " over a trap), " + towns.size() + " towns, " + zones.size() + " zones");
		check(nodes.length > 20000, "the real road graph is loaded: " + nodes.length + " nodes");
		check(edges.size() > 60000, "the real road graph is loaded: " + edges.size() + " edges");
		check(towns.size() >= 10, "the towns are loaded: " + towns.size());
		check(zones.size() >= 100, "the hunting zones are loaded: " + zones.size());

		offroad();
		edgeCosts("after the load");
		final List<int[]> places = places(nodes, towns, zones);
		fields(places, towns, zones);
		nodeFields(nodes);
		plans(places);
		invalidation(towns, edges);
		admission(towns);
		staleEntries(towns);
		readersAndWriter(towns);
		timing(places);
		npcCells();
		storyTurn();
		launcher(project);
	}

	// ---------------------------------------------------------------- the search before ADR-0054

	private static boolean refOffroad(int x, int y, int z, int tx, int ty, int tz, double maxDistance)
	{
		final double d = Math.hypot(tx - x, ty - y);
		return (d <= maxDistance) && (Math.abs(tz - z) <= Math.max(MIN_DZ, d * SLOPE));
	}

	@SuppressWarnings("unchecked")
	private static List<List<Edge>> out() throws Exception
	{
		return (List<List<Edge>>) GRAPH_OUT.invoke(GRAPH.get(null));
	}

	private static void refRelaxedEntries(Node[] nodes, int x, int y, Set<Integer> skip, double[] dist, PriorityQueue<double[]> pq)
	{
		for (Node n : nodes)
		{
			if ((n == null) || ((skip != null) && skip.contains(n.id())))
			{
				continue;
			}
			final double d = Math.hypot(n.x() - x, n.y() - y);
			if (d <= AiRoutes.RELAXED_ENTRY_RADIUS)
			{
				dist[n.id()] = d * AiRoutes.RELAXED_OFFROAD;
				pq.add(new double[]
				{
					dist[n.id()],
					n.id()
				});
			}
		}
	}

	private static void refDijkstra(List<List<Edge>> out, double[] dist, PriorityQueue<double[]> pq, Edge[] via, int band, Set<Integer> banned) throws Throwable
	{
		while (!pq.isEmpty())
		{
			final double[] cur = pq.poll();
			final int u = (int) cur[1];
			if (cur[0] > dist[u])
			{
				continue;
			}
			for (Edge e : out.get(u))
			{
				if (banned.contains(e.to()))
				{
					continue;
				}
				final double c = dist[u] + (double) EDGE_COST.invokeExact(e, band);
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

	private static double[] refField(int x, int y, int z, int band) throws Throwable
	{
		final Node[] nodes = AiRoutes.nodes();
		final double[] dist = new double[nodes.length];
		Arrays.fill(dist, Double.MAX_VALUE);
		final PriorityQueue<double[]> pq = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
		for (Node n : nodes)
		{
			if ((n == null) || !refOffroad(x, y, z, n.x(), n.y(), n.z(), AiRoutes.ENTRY_RADIUS))
			{
				continue;
			}
			dist[n.id()] = Math.hypot(n.x() - x, n.y() - y) * AiRoutes.OFFROAD;
			pq.add(new double[]
			{
				dist[n.id()],
				n.id()
			});
		}
		// ADR-1012 (owner quiz 01.01: "the reference learns the joins"): the long edges the point stands on are entries too - the same
		// ones the module takes (AiRoutes.joinsAt; they are checked by tools\edge_join_test), so the search itself is still compared bit for bit.
		for (AiRoutes.Join j : AiRoutes.joinsAt(x, y, z, band, null))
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
		if (pq.isEmpty())
		{
			refRelaxedEntries(nodes, x, y, null, dist, pq);
		}
		refDijkstra(out(), dist, pq, null, band, Set.of());
		return dist;
	}

	private static double[] refNodeField(int nodeId, int band) throws Throwable
	{
		final double[] d = new double[AiRoutes.nodes().length];
		Arrays.fill(d, Double.MAX_VALUE);
		d[nodeId] = 0;
		final PriorityQueue<double[]> pq = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
		pq.add(new double[]
		{
			0,
			nodeId
		});
		refDijkstra(out(), d, pq, null, band, Set.of());
		return d;
	}

	/** AiRoutes.plan as it was: [length bits, entry name, exit name, points] or null. */
	private static Object[] refPlan(int x, int y, int z, int gx, int gy, int gz, Set<Integer> skip, int level, boolean avoidTowns) throws Throwable
	{
		final int band = AiRoutes.band(level);
		final Node[] nodes = AiRoutes.nodes();
		final Set<Integer> banned = avoidTowns ? AiRoutes.townNodes() : Set.of();
		if ((nodes.length == 0) || refOffroad(x, y, z, gx, gy, gz, AiRoutes.NEAR_WALK))
		{
			return null;
		}
		final double[] dist = new double[nodes.length];
		Arrays.fill(dist, Double.MAX_VALUE);
		final Edge[] via = new Edge[nodes.length];
		final PriorityQueue<double[]> pq = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
		for (Node n : nodes)
		{
			if ((n == null) || skip.contains(n.id()) || banned.contains(n.id()) || !refOffroad(x, y, z, n.x(), n.y(), n.z(), AiRoutes.ENTRY_RADIUS))
			{
				continue;
			}
			final double d = Math.hypot(n.x() - x, n.y() - y);
			dist[n.id()] = d * AiRoutes.OFFROAD;
			pq.add(new double[]
			{
				dist[n.id()],
				n.id()
			});
		}
		final java.util.Map<Integer, AiRoutes.Join> joined = new java.util.HashMap<>(); // ADR-1012: as in refField.
		for (AiRoutes.Join j : AiRoutes.joinsAt(x, y, z, band, null))
		{
			final int to = j.edge().to();
			if (!skip.contains(to) && !banned.contains(to) && (j.cost() < dist[to]) && !j.fromNode(dist))
			{
				dist[to] = j.cost();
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
			final Set<Integer> notIn = new HashSet<>(skip);
			notIn.addAll(banned);
			refRelaxedEntries(nodes, x, y, notIn, dist, pq);
		}
		refDijkstra(out(), dist, pq, via, band, banned);
		// User quiz 25.12: one closed edge more, for a goal among monsters far above the band or behind them.
		boolean open = false;
		for (Node n : nodes)
		{
			open |= (n != null) && (dist[n.id()] < Double.MAX_VALUE) && refOffroad(n.x(), n.y(), n.z(), gx, gy, gz, AiRoutes.ENTRY_RADIUS);
		}
		final Edge[] last = new Edge[nodes.length];
		if ((band >= 0) && (!open || AiRoutes.deadlyPlace(gx, gy, gz, band)))
		{
			final double[] upTo = dist.clone();
			for (List<Edge> list : out())
			{
				for (Edge e : list)
				{
					if ((upTo[e.from()] < Double.MAX_VALUE) && (((double) EDGE_COST.invokeExact(e, band)) == Double.POSITIVE_INFINITY))
					{
						final double c = upTo[e.from()] + (double) LAST_COST.invokeExact(e, band, true);
						if (c < dist[e.to()])
						{
							dist[e.to()] = c;
							last[e.to()] = e;
						}
					}
				}
			}
		}
		int exit = -1;
		double best = Double.MAX_VALUE;
		for (Node n : nodes)
		{
			if ((n == null) || (dist[n.id()] == Double.MAX_VALUE) || banned.contains(n.id()))
			{
				continue;
			}
			final double d = Math.hypot(n.x() - gx, n.y() - gy);
			if (refOffroad(n.x(), n.y(), n.z(), gx, gy, gz, AiRoutes.ENTRY_RADIUS) && ((dist[n.id()] + (d * AiRoutes.OFFROAD)) < best))
			{
				best = dist[n.id()] + (d * AiRoutes.OFFROAD);
				exit = n.id();
			}
		}
		if (exit < 0)
		{
			return null;
		}
		final List<Edge> edges = new ArrayList<>();
		int cur = exit;
		if (last[cur] != null)
		{
			edges.add(last[cur]);
			cur = last[cur].from();
		}
		while (via[cur] != null)
		{
			edges.add(0, via[cur]);
			cur = via[cur].from();
		}
		final AiRoutes.Join join = joined.get(cur);
		if (edges.isEmpty() && (join == null))
		{
			return null;
		}
		final List<int[]> pts = new ArrayList<>();
		final Node entry = join == null ? nodes[cur] : nodes[join.edge().from()];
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
		return new Object[]
		{
			Double.doubleToRawLongBits(best),
			entry.name(),
			nodes[exit].name(),
			pts
		};
	}

	private static boolean same(double[] a, double[] b)
	{
		if ((a == null) || (b == null) || (a.length != b.length))
		{
			return false;
		}
		for (int i = 0; i < a.length; i++)
		{
			if (Double.doubleToRawLongBits(a[i]) != Double.doubleToRawLongBits(b[i]))
			{
				return false;
			}
		}
		return true;
	}

	private static boolean same(double a, double b)
	{
		return Double.doubleToRawLongBits(a) == Double.doubleToRawLongBits(b);
	}

	// ---------------------------------------------------------------- 1. offroad

	private static void offroad()
	{
		final Random rnd = new Random(54);
		final double[] reaches =
		{
			0,
			1,
			100,
			1500,
			AiRoutes.NEAR_WALK,
			AiRoutes.ENTRY_RADIUS,
			AiRoutes.RELAXED_ENTRY_RADIUS,
			14000.5
		};
		int differ = 0;
		int accepted = 0;
		final int random = 3_000_000;
		for (int i = 0; i < random; i++)
		{
			final int x = rnd.nextInt(-330000, 330001);
			final int y = rnd.nextInt(-330000, 330001);
			final int z = rnd.nextInt(-16000, 16001);
			final double max = reaches[rnd.nextInt(reaches.length)];
			// A third near the reach, a third anywhere in the world, a third inside.
			final int span = switch (i % 3)
			{
				case 0 -> (int) max + 4;
				case 1 -> 330000;
				default -> (int) (max / 2) + 1;
			};
			final int tx = (i % 3) == 1 ? rnd.nextInt(-330000, 330001) : x + rnd.nextInt(-span, span + 1);
			final int ty = (i % 3) == 1 ? rnd.nextInt(-330000, 330001) : y + rnd.nextInt(-span, span + 1);
			final int tz = z + rnd.nextInt(-3000, 3001);
			final boolean ref = refOffroad(x, y, z, tx, ty, tz, max);
			accepted += ref ? 1 : 0;
			if (ref != AiRoutes.offroad(x, y, z, tx, ty, tz, max))
			{
				differ++;
			}
		}
		check(differ == 0, "offroad: the same answer as before on " + random + " random points (" + differ + " differ)");
		check((accepted > (random / 20)) && (accepted < (random - (random / 20))), "offroad: the random points cover both answers (" + accepted + " inside)");
		// The edge of the reach: every whole (dx, dy) whose distance is within 3 of the reach and of the reach + 1.
		int edge = 0;
		differ = 0;
		for (double max : reaches)
		{
			for (double ring : new double[]
			{
				max,
				max + 1
			})
			{
				for (int dx = 0; dx <= (ring + 3); dx++)
				{
					final double rest = (ring * ring) - ((double) dx * dx);
					final int at = rest <= 0 ? 0 : (int) Math.sqrt(rest);
					for (int dy = Math.max(0, at - 3); dy <= (at + 3); dy++)
					{
						for (int sign = 0; sign < 4; sign++)
						{
							final int tx = 100000 + ((sign & 1) == 0 ? dx : -dx);
							final int ty = -200000 + ((sign & 2) == 0 ? dy : -dy);
							for (int dz : new int[]
							{
								0,
								MIN_DZ,
								MIN_DZ + 1,
								(int) (ring * SLOPE),
								(int) (ring * SLOPE) + 2
							})
							{
								edge++;
								if (refOffroad(100000, -200000, 50, tx, ty, 50 + dz, max) != AiRoutes.offroad(100000, -200000, 50, tx, ty, 50 + dz, max))
								{
									differ++;
								}
							}
						}
					}
				}
			}
		}
		check(differ == 0, "offroad: the same answer at the edge of the reach, " + edge + " points (" + differ + " differ)");
	}

	// ---------------------------------------------------------------- 2. the table of the edge costs

	/** The table of the band: the cost of every edge by its position - the edges of the nodes one after another, as out() lists them. */
	private static double[] costsAt(Object graph, int band) throws Exception
	{
		final Object costs = EDGE_COSTS.invoke(null, graph, band);
		return costs == null ? null : (double[]) COSTS_AT.invoke(costs);
	}

	private static void edgeCosts(String when) throws Throwable
	{
		final List<Edge> edges = AiRoutes.allEdges(); // In the order of the positions: node after node.
		final Object graph = GRAPH.get(null);
		int dearer = 0;
		for (int band = -1; band <= AiRoutes.MAX_BAND; band++)
		{
			final double[] table = costsAt(graph, band);
			int differ = (table == null) || (table.length != edges.size()) ? -1 : 0;
			if (differ == 0)
			{
				for (int k = 0; k < table.length; k++)
				{
					final Edge e = edges.get(k);
					final double c = (double) EDGE_COST.invokeExact(e, band);
					if (!same(table[k], c))
					{
						differ++;
					}
					dearer += c != e.len() ? 1 : 0;
				}
			}
			check(differ == 0, "edge costs " + when + ", band " + band + ": the table is edgeCost for every one of " + edges.size() + " edges (" + differ + " differ)");
		}
		check(dearer > 0, "edge costs " + when + ": the danger / trap costs are in play (" + dearer + " edge-bands cost more than their length)");
		check(costsAt(graph, AiRoutes.MAX_BAND + 1) == null, "edge costs: a band out of range has no table (the search asks edgeCost)");
		check(costsAt(graph, -2) == null, "edge costs: band -2 has no table");
		// The positions follow out(): node after node, each node's edges in their order (allEdges lists them the same way).
		int order = 0;
		int k = 0;
		for (List<Edge> list : out())
		{
			for (Edge e : list)
			{
				order += edges.get(k++) == e ? 0 : 1;
			}
		}
		check((order == 0) && (k == edges.size()), "edge costs: the positions are the edges of the nodes one after another (" + order + " out of place)");
	}

	// ---------------------------------------------------------------- 3. the fields

	/** [x, y, z, band] */
	private static List<int[]> places(Node[] nodes, List<Town> towns, List<Zone> zones)
	{
		final Random rnd = new Random(12);
		final List<int[]> places = new ArrayList<>();
		final int[] townBands =
		{
			-1,
			AiRoutes.band(20),
			AiRoutes.band(61),
			AiRoutes.MAX_BAND
		};
		for (int i = 0; i < towns.size(); i++)
		{
			final Town t = towns.get(i);
			places.add(new int[]
			{
				t.x(),
				t.y(),
				t.z(),
				townBands[i % townBands.length]
			});
		}
		for (int i = 0; i < 40; i++)
		{
			final Zone zone = zones.get((i * 7) % zones.size());
			places.add(new int[]
			{
				zone.x(),
				zone.y(),
				zone.z(),
				AiRoutes.band(Math.max(1, zone.lvlMedian()))
			});
		}
		for (int i = 0; i < 40; i++)
		{
			Node n = null;
			while (n == null)
			{
				n = nodes[rnd.nextInt(nodes.length)];
			}
			places.add(new int[]
			{
				n.x() + rnd.nextInt(-3000, 3001),
				n.y() + rnd.nextInt(-3000, 3001),
				n.z() + rnd.nextInt(-200, 201),
				rnd.nextInt(-1, AiRoutes.MAX_BAND + 1)
			});
		}
		// Far from every road (the relaxed entries, or no entry at all) and a point high above the ground (the slope check refuses).
		places.add(new int[]
		{
			-320000,
			-250000,
			0,
			3
		});
		places.add(new int[]
		{
			300000,
			250000,
			-3000,
			-1
		});
		final Town first = towns.get(0);
		places.add(new int[]
		{
			first.x() + 6500,
			first.y() - 6500,
			first.z(),
			5
		});
		places.add(new int[]
		{
			first.x(),
			first.y(),
			first.z() + 9000,
			5
		});
		return places;
	}

	private static void fields(List<int[]> places, List<Town> towns, List<Zone> zones) throws Throwable
	{
		int reached = 0;
		int relaxedOrNone = 0;
		for (int[] p : places)
		{
			final String at = "(" + p[0] + ", " + p[1] + ", " + p[2] + ") band " + p[3];
			final int built = AiRoutes.fieldsBuilt();
			final int hits = AiRoutes.fieldHits();
			final double[] ref = refField(p[0], p[1], p[2], p[3]);
			final AiRoutes.Field first = AiRoutes.bandField(p[0], p[1], p[2], p[3]);
			final AiRoutes.Field second = AiRoutes.bandField(p[0], p[1], p[2], p[3]);
			final AiRoutes.Field third = AiRoutes.bandField(p[0], p[1], p[2], p[3]);
			check(same(ref, first.dist) && same(ref, second.dist) && same(ref, third.dist), "field " + at + ": the same " + ref.length + " numbers as the old search, bit for bit (first, second, cached)");
			check(((AiRoutes.fieldsBuilt() - built) == 2) && ((AiRoutes.fieldHits() - hits) == 1) && (third == second) && (first != second), "field " + at + ": counted twice, then served from the cache (built " + (AiRoutes.fieldsBuilt() - built) + ", hits " + (AiRoutes.fieldHits() - hits) + ")");
			// What the callers read from a field: the costs to the towns, to places, to zones - cached field against a fresh one.
			final AiRoutes.Field fresh = new AiRoutes.Field(p[0], p[1], p[2], ref, p[3]);
			boolean costs = (third.x == p[0]) && (third.y == p[1]) && (third.z == p[2]) && (third.band == p[3]);
			for (int t = 0; t < towns.size(); t++)
			{
				costs &= same(third.townCost(t), fresh.townCost(t));
				costs &= same(third.cost(towns.get(t).x(), towns.get(t).y(), towns.get(t).z()), fresh.cost(towns.get(t).x(), towns.get(t).y(), towns.get(t).z()));
			}
			for (int i = 0; i < 12; i++)
			{
				final Zone zone = zones.get((i * 31) % zones.size());
				costs &= same(third.zoneCost(zone), fresh.zoneCost(zone));
				costs &= Arrays.equals(third.bestSpot(zone), fresh.bestSpot(zone));
			}
			costs &= same(third.townCost(towns.size() + 5), Double.MAX_VALUE);
			check(costs, "field " + at + ": the costs to the towns, places and zones are the same from the cached field");
			int finite = 0;
			for (double d : ref)
			{
				finite += d < Double.MAX_VALUE ? 1 : 0;
			}
			reached += finite > 1000 ? 1 : 0;
			relaxedOrNone += finite == 0 ? 1 : 0;
		}
		// Not all of them: some zones lie in dungeons entered through an NPC, cut off from the roads of the surface.
		check(reached >= ((places.size() * 3) / 4), "fields: the places reach the graph (" + reached + " of " + places.size() + " reach more than 1000 nodes)");
		check(relaxedOrNone >= 1, "fields: a place with no road at all is among them (" + relaxedOrNone + ")");
		System.out.println("fields: " + places.size() + " places compared with the old search");
	}

	private static void nodeFields(Node[] nodes) throws Throwable
	{
		// A band the table does not cover: the search asks edgeCost per edge, as before.
		final Node any = nodes[nodes.length / 3] != null ? nodes[nodes.length / 3] : nodes[0];
		final int wide = AiRoutes.MAX_BAND + 3;
		check(same(refField(any.x() + 10, any.y(), any.z(), wide), AiRoutes.bandField(any.x() + 10, any.y(), any.z(), wide).dist), "field of band " + wide + " (no table): the same as the old search");
		final Random rnd = new Random(7);
		for (int i = 0; i < 16; i++)
		{
			Node n = null;
			while (n == null)
			{
				n = nodes[rnd.nextInt(nodes.length)];
			}
			final int band = rnd.nextInt(-1, AiRoutes.MAX_BAND + 1);
			final double[] ref = refNodeField(n.id(), band);
			check(same(ref, AiRoutes.nodeField(n.id(), band).dist) && same(ref, AiRoutes.nodeField(n.id(), band).dist), "field of node " + n.id() + ", band " + band + ": the same as the old search");
		}
	}

	// ---------------------------------------------------------------- 4. the road plans (with the banned town nodes)

	private static void plans(List<int[]> places) throws Throwable
	{
		final Random rnd = new Random(3);
		int found = 0;
		int banned = 0;
		for (int i = 0; i < 40; i++)
		{
			final int[] a = places.get(rnd.nextInt(places.size() - 4));
			final int[] b = places.get(rnd.nextInt(places.size() - 4));
			final boolean avoidTowns = (i % 2) == 1;
			final int level = 1 + rnd.nextInt(80);
			final Set<Integer> skip = new HashSet<>();
			if ((i % 5) == 0)
			{
				skip.add(AiRoutes.nodeNear(a[0], a[1], AiRoutes.ENTRY_RADIUS));
			}
			final Object[] ref = refPlan(a[0], a[1], a[2], b[0], b[1], b[2], skip, level, avoidTowns);
			final AiRoutes.Route route = AiRoutes.plan(a[0], a[1], a[2], b[0], b[1], b[2], skip, level, avoidTowns);
			boolean ok = (ref == null) == (route == null);
			if (ok && (ref != null))
			{
				@SuppressWarnings("unchecked")
				final List<int[]> pts = (List<int[]>) ref[3];
				ok = ((long) ref[0] == Double.doubleToRawLongBits(route.length())) && ref[1].equals(route.entry()) && ref[2].equals(route.exit()) && (pts.size() == route.pts().size());
				for (int k = 0; ok && (k < pts.size()); k++)
				{
					ok = Arrays.equals(pts.get(k), route.pts().get(k));
				}
				found++;
				banned += avoidTowns ? 1 : 0;
			}
			check(ok, "plan " + i + " (level " + level + (avoidTowns ? ", no towns" : "") + "): the same road as the old search" + (route == null ? " (none)" : ", " + route.pts().size() + " points"));
		}
		check(found >= 10, "plans: roads were found (" + found + " of 40, " + banned + " of them around the towns)");
		check(!AiRoutes.townNodes().isEmpty(), "plans: the town nodes a red name avoids are known (" + AiRoutes.townNodes().size() + ")");
	}

	// ---------------------------------------------------------------- 5. the stamp: a trap, the roads again, the KB again

	private static void invalidation(List<Town> towns, List<Edge> edges) throws Throwable
	{
		final Town town = towns.get(1);
		final int band = AiRoutes.band(40);
		AiRoutes.bandField(town.x(), town.y(), town.z(), band);
		AiRoutes.bandField(town.x(), town.y(), town.z(), band);
		final AiRoutes.Field before = AiRoutes.bandField(town.x(), town.y(), town.z(), band);
		int hits = AiRoutes.fieldHits();
		check(AiRoutes.bandField(town.x(), town.y(), town.z(), band) == before, "stamp: the town's field is served from the cache before the change");
		hits = AiRoutes.fieldHits();
		// A trap on a road that leaves the town: the first edge from a node within the entry radius, not trapped yet.
		int[] trap = null;
		for (Edge e : edges)
		{
			final Node from = AiRoutes.nodes()[e.from()];
			if ((Math.hypot(from.x() - town.x(), from.y() - town.y()) < 2500) && !AiRoutes.isTrapped(e) && (e.pts().length >= 2) && (e.pts()[e.pts().length / 2].length >= 3) && (before.dist[e.to()] > before.dist[e.from()]))
			{
				trap = e.pts()[e.pts().length / 2];
				break;
			}
		}
		check(trap != null, "stamp: a road out of the town to put a trap on is found");
		if (trap == null)
		{
			return;
		}
		final int marked = AiRoutes.trapAdded(trap[0], trap[1], trap[2]);
		check(marked > 0, "stamp: the trap marks road edges (" + marked + ")");
		int built = AiRoutes.fieldsBuilt();
		final AiRoutes.Field after = AiRoutes.bandField(town.x(), town.y(), town.z(), band);
		check((AiRoutes.fieldHits() == hits) && ((AiRoutes.fieldsBuilt() - built) == 1) && (after != before), "stamp: after the trap the field is counted again, not served from the cache");
		check(same(refField(town.x(), town.y(), town.z(), band), after.dist), "stamp: the field after the trap is the old search on the new costs");
		check(!same(before.dist, after.dist), "stamp: the trap changed the field (the cached one would have been wrong)");
		edgeCosts("after the trap");
		AiRoutes.bandField(town.x(), town.y(), town.z(), band);
		hits = AiRoutes.fieldHits();
		check((AiRoutes.bandField(town.x(), town.y(), town.z(), band).dist == AiRoutes.bandField(town.x(), town.y(), town.z(), band).dist) && ((AiRoutes.fieldHits() - hits) == 2), "stamp: the new field is cached again");
		// The same trap again marks nothing new - nothing is dropped.
		hits = AiRoutes.fieldHits();
		check((AiRoutes.trapAdded(trap[0], trap[1], trap[2]) == 0) && (AiRoutes.bandField(town.x(), town.y(), town.z(), band) != null) && ((AiRoutes.fieldHits() - hits) == 1), "stamp: a trap that marks nothing new keeps the cache");

		// The roads again (the map editor's button): a new graph, the traps of the file only.
		final Object oldGraph = GRAPH.get(null);
		AiData.reloadRoutes();
		check(GRAPH.get(null) != oldGraph, "stamp: the reload of the roads makes a new graph");
		built = AiRoutes.fieldsBuilt();
		hits = AiRoutes.fieldHits();
		final AiRoutes.Field reloaded = AiRoutes.bandField(town.x(), town.y(), town.z(), band);
		check((AiRoutes.fieldHits() == hits) && ((AiRoutes.fieldsBuilt() - built) == 1), "stamp: after the reload of the roads the field is counted again");
		check(same(refField(town.x(), town.y(), town.z(), band), reloaded.dist), "stamp: the field after the reload is the old search on the new graph");
		check(same(before.dist, reloaded.dist), "stamp: the reload took the test trap away - the field is the first one again, bit for bit");
		edgeCosts("after the reload of the roads");

		// The whole KB again (//aibot reload): the towns are read after the roads.
		AiRoutes.bandField(town.x(), town.y(), town.z(), band);
		final AiRoutes.Field kept = AiRoutes.bandField(town.x(), town.y(), town.z(), band);
		final double townCost = kept.townCost(0);
		AiData.loadKb();
		built = AiRoutes.fieldsBuilt();
		hits = AiRoutes.fieldHits();
		final AiRoutes.Field again = AiRoutes.bandField(town.x(), town.y(), town.z(), band);
		check((AiRoutes.fieldHits() == hits) && ((AiRoutes.fieldsBuilt() - built) == 1) && (again != kept), "stamp: after the reload of the KB the field is counted again");
		check(same(before.dist, again.dist) && same(townCost, again.townCost(0)), "stamp: the field after the reload of the KB is the same numbers");
		// The towns of the KB replaced: the fields counted before are dropped (they keep their costs to the towns).
		AiRoutes.bandField(town.x(), town.y(), town.z(), band);
		AiRoutes.bandField(town.x(), town.y(), town.z(), band);
		hits = AiRoutes.fieldHits();
		AiRoutes.townsChanged();
		AiRoutes.bandField(town.x(), town.y(), town.z(), band);
		check(AiRoutes.fieldHits() == hits, "stamp: new towns drop the cached fields");
	}

	// ---------------------------------------------------------------- 6. who gets into the cache, and how many

	private static void admission(List<Town> towns) throws Throwable
	{
		final Town town = towns.get(2);
		AiRoutes.bandField(town.x(), town.y(), town.z(), 6);
		AiRoutes.bandField(town.x(), town.y(), town.z(), 6);
		final AiRoutes.Field kept = AiRoutes.bandField(town.x(), town.y(), town.z(), 6);
		final int size = FIELDS.size();
		// A bot that walks asks from a new point every tick: none of them is kept, the town stays.
		final int walk = AiRoutes.FIELD_CACHE + 44;
		for (int i = 0; i < walk; i++)
		{
			AiRoutes.bandField(town.x() + 40 + (i * 37), town.y() - (i * 11), town.z(), 6);
		}
		check(FIELDS.size() == size, "cache: " + walk + " places asked once are not kept (" + size + " -> " + FIELDS.size() + ")");
		check(AiRoutes.bandField(town.x(), town.y(), town.z(), 6) == kept, "cache: the town is still served after them");
		// The same point with another height or band is another field.
		final int hits = AiRoutes.fieldHits();
		final AiRoutes.Field higher = AiRoutes.bandField(town.x(), town.y(), town.z() + 1, 6);
		final AiRoutes.Field otherBand = AiRoutes.bandField(town.x(), town.y(), town.z(), 7);
		check((higher != kept) && (otherBand != kept) && (AiRoutes.fieldHits() == hits) && (otherBand.band == 7) && (higher.z == (town.z() + 1)), "cache: another height or level band is another field");
		// Asked a second time they are kept, the oldest ones leave: never more than the limit.
		for (int i = 0; i < walk; i++)
		{
			AiRoutes.bandField(town.x() + 40 + (i * 37), town.y() - (i * 11), town.z(), 6);
		}
		check(FIELDS.size() == AiRoutes.FIELD_CACHE, "cache: never more than " + AiRoutes.FIELD_CACHE + " fields (" + FIELDS.size() + ")");
		final int last = walk - 1;
		final int hitsNow = AiRoutes.fieldHits();
		final AiRoutes.Field lastField = AiRoutes.bandField(town.x() + 40 + (last * 37), town.y() - (last * 11), town.z(), 6);
		check(((AiRoutes.fieldHits() - hitsNow) == 1) && same(refField(town.x() + 40 + (last * 37), town.y() - (last * 11), town.z(), 6), lastField.dist), "cache: the latest place is served, and it is the old search's field");
		check(AiRoutes.fieldStats().contains(" built, ") && AiRoutes.fieldStats().contains("(" + FIELDS.size() + " kept)"), "cache: the meter line reads \"" + AiRoutes.fieldStats() + "\"");
	}

	// ---------------------------------------------------------------- 6b. an entry that outlived a change is not served

	/**
	 * The race the stamp is for: a search checks "nothing changed" and stores its field, and between the two a writer changes the
	 * costs and empties the cache - the field of the old costs lands in the emptied cache. It must never be served. The window is a
	 * few instructions wide, so the entry is put there by hand: under an older stamp, then under another graph.
	 */
	@SuppressWarnings("unchecked")
	private static void staleEntries(List<Town> towns) throws Throwable
	{
		final java.lang.reflect.Constructor<?> keyOf = Class.forName(AiRoutes.class.getName() + "$FieldKey").getDeclaredConstructors()[0];
		keyOf.setAccessible(true);
		final java.lang.reflect.Constructor<?> cachedOf = Class.forName(AiRoutes.class.getName() + "$CachedField").getDeclaredConstructors()[0];
		cachedOf.setAccessible(true);
		final java.lang.reflect.Constructor<?> graphOf = Class.forName(AiRoutes.class.getName() + "$Graph").getDeclaredConstructors()[0];
		graphOf.setAccessible(true);
		final Field stampField = AiRoutes.class.getDeclaredField("COSTS_STAMP");
		stampField.setAccessible(true);
		final int stamp = ((AtomicInteger) stampField.get(null)).get();
		final Object graph = GRAPH.get(null);
		final Town town = towns.get(3);
		final int x = town.x() + 7;
		final int band = 9;
		final double[] ref = refField(x, town.y(), town.z(), band);
		final AiRoutes.Field wrong = new AiRoutes.Field(x, town.y(), town.z(), new double[AiRoutes.nodes().length], band); // All zeros.
		final Object key = keyOf.newInstance(x, town.y(), town.z(), band);
		final Map<Object, Object> cache = (Map<Object, Object>) FIELDS;

		cache.put(key, cachedOf.newInstance(stamp, graph, wrong));
		check(AiRoutes.bandField(x, town.y(), town.z(), band) == wrong, "stale: the control - an entry of the current stamp and graph is served");

		cache.put(key, cachedOf.newInstance(stamp - 1, graph, wrong));
		AiRoutes.Field got = AiRoutes.bandField(x, town.y(), town.z(), band);
		check((got != wrong) && same(ref, got.dist), "stale: an entry kept under an older stamp is not served - the field is counted");

		final Object otherGraph = graphOf.newInstance(new Node[0], List.of(), Map.of(), Map.of(), new int[0]);
		cache.put(key, cachedOf.newInstance(stamp, otherGraph, wrong));
		got = AiRoutes.bandField(x, town.y(), town.z(), band);
		check((got != wrong) && same(ref, got.dist), "stale: an entry of another graph is not served - the field is counted");

		// The counted field replaces the stale entry (the place was asked before): the next request is the right field from the cache.
		got = AiRoutes.bandField(x, town.y(), town.z(), band);
		final int hits = AiRoutes.fieldHits();
		check((AiRoutes.bandField(x, town.y(), town.z(), band) == got) && ((AiRoutes.fieldHits() - hits) == 1) && same(ref, got.dist), "stale: the stale entry is replaced by the counted field");
	}

	// ---------------------------------------------------------------- 7. readers against a writer

	private static void readersAndWriter(List<Town> towns) throws Throwable
	{
		final int keys = Math.min(8, towns.size());
		final AtomicBoolean stop = new AtomicBoolean();
		final AtomicReference<Throwable> error = new AtomicReference<>();
		final AtomicInteger asked = new AtomicInteger();
		final List<Thread> readers = new ArrayList<>();
		for (int r = 0; r < 6; r++)
		{
			final int seed = r;
			final Thread t = new Thread(() ->
			{
				final Random rnd = new Random(seed);
				try
				{
					while (!stop.get())
					{
						final Town town = towns.get(rnd.nextInt(keys));
						final AiRoutes.Field f = AiRoutes.bandField(town.x(), town.y(), town.z(), 8);
						f.townCost(0);
						asked.incrementAndGet();
					}
				}
				catch (Throwable e)
				{
					error.compareAndSet(null, e);
				}
			}, "perf-reader-" + r);
			t.setDaemon(true);
			t.start();
			readers.add(t);
		}
		// The writer: traps one after another on the roads near the towns, the roads reloaded twice in between.
		final List<Edge> edges = AiRoutes.allEdges();
		final Random rnd = new Random(99);
		int changes = 0;
		for (int round = 0; round < 14; round++)
		{
			if ((round == 5) || (round == 10))
			{
				AiData.reloadRoutes();
				changes++;
			}
			else
			{
				final List<Edge> now = round == 0 ? edges : AiRoutes.allEdges();
				final Edge e = now.get(rnd.nextInt(now.size()));
				final int[] p = e.pts()[e.pts().length / 2];
				if ((p.length >= 3) && (AiRoutes.trapAdded(p[0], p[1], p[2]) > 0))
				{
					changes++;
				}
			}
			Thread.sleep(120);
		}
		// The last change is a trap right at the first town, so the final costs differ from every earlier state there.
		final Town first = towns.get(0);
		for (Edge e : AiRoutes.allEdges())
		{
			final Node from = AiRoutes.nodes()[e.from()];
			if ((Math.hypot(from.x() - first.x(), from.y() - first.y()) < 2500) && !AiRoutes.isTrapped(e) && (e.pts()[e.pts().length / 2].length >= 3))
			{
				final int[] p = e.pts()[e.pts().length / 2];
				changes += AiRoutes.trapAdded(p[0], p[1], p[2]) > 0 ? 1 : 0;
				break;
			}
		}
		Thread.sleep(300);
		stop.set(true);
		for (Thread t : readers)
		{
			t.join(20000);
		}
		check(error.get() == null, "readers and a writer: no reader failed (" + error.get() + ")");
		check((changes >= 8) && (asked.get() > 200), "readers and a writer: " + changes + " changes of the costs under " + asked.get() + " requests of 6 threads");
		int wrong = 0;
		for (int k = 0; k < keys; k++)
		{
			final Town town = towns.get(k);
			final double[] ref = refField(town.x(), town.y(), town.z(), 8);
			for (int i = 0; i < 3; i++)
			{
				if (!same(ref, AiRoutes.bandField(town.x(), town.y(), town.z(), 8).dist))
				{
					wrong++;
				}
			}
		}
		check(wrong == 0, "readers and a writer: after the last change every field is the old search on the final costs (" + wrong + " stale)");
		edgeCosts("after the readers and the writer");
		AiData.reloadRoutes(); // The test traps go away.
	}

	// ---------------------------------------------------------------- 8. how long it takes

	private static void timing(List<int[]> places) throws Throwable
	{
		final int n = Math.min(60, places.size() - 4);
		// Warm-up of both, then the measure; the new search from places asked for the first time (shifted by one unit: nothing cached).
		for (int i = 0; i < n; i++)
		{
			final int[] p = places.get(i);
			refField(p[0] + 1, p[1], p[2], p[3]);
			AiRoutes.bandField(p[0] + 2, p[1], p[2], p[3]);
		}
		long t = System.nanoTime();
		for (int i = 0; i < n; i++)
		{
			final int[] p = places.get(i);
			refField(p[0] + 3, p[1], p[2], p[3]);
		}
		final double oldMs = (System.nanoTime() - t) / 1e6 / n;
		t = System.nanoTime();
		for (int i = 0; i < n; i++)
		{
			final int[] p = places.get(i);
			AiRoutes.bandField(p[0] + 4, p[1], p[2], p[3]);
		}
		final double newMs = (System.nanoTime() - t) / 1e6 / n;
		for (int i = 0; i < n; i++)
		{
			final int[] p = places.get(i);
			AiRoutes.bandField(p[0], p[1], p[2], p[3]);
			AiRoutes.bandField(p[0], p[1], p[2], p[3]);
		}
		final int hits = AiRoutes.fieldHits();
		t = System.nanoTime();
		for (int round = 0; round < 100; round++)
		{
			for (int i = 0; i < n; i++)
			{
				final int[] p = places.get(i);
				AiRoutes.bandField(p[0], p[1], p[2], p[3]);
			}
		}
		final double cachedMs = (System.nanoTime() - t) / 1e6 / (n * 100);
		System.out.println(String.format(java.util.Locale.ROOT, "timing: old search %.2f ms a field, new search %.2f ms (x%.1f), from the cache %.4f ms (x%.0f)", oldMs, newMs, oldMs / newMs, cachedMs, oldMs / cachedMs));
		check((AiRoutes.fieldHits() - hits) == (n * 100), "timing: every repeated request came from the cache (" + (AiRoutes.fieldHits() - hits) + " of " + (n * 100) + ")");
		check(newMs <= (oldMs * 1.15), String.format(java.util.Locale.ROOT, "timing: the new search is not slower than the old one (%.2f ms against %.2f ms)", newMs, oldMs));
		check(cachedMs <= (oldMs / 20), String.format(java.util.Locale.ROOT, "timing: a cached field costs less than 1/20 of a search (%.4f ms against %.2f ms)", cachedMs, oldMs));
	}

	// ---------------------------------------------------------------- 9. the cells of the NPC index (AiSocial)

	private static void npcCells()
	{
		final int side = 1 << AiSocial.NPC_CELL_SHIFT;
		check((AiSocial.npcCellOf(0) == 0) && (AiSocial.npcCellOf(side - 1) == 0) && (AiSocial.npcCellOf(side) == 1), "NPC cells: 0.." + (side - 1) + " is cell 0, " + side + " is cell 1");
		check((AiSocial.npcCellOf(-1) == -1) && (AiSocial.npcCellOf(-side) == -1) && (AiSocial.npcCellOf(-side - 1) == -2), "NPC cells: the negative coordinates go down, not to zero");
		final Set<Long> keys = new HashSet<>();
		for (int cx = -120; cx <= 120; cx++)
		{
			for (int cy = -120; cy <= 120; cy++)
			{
				keys.add(AiSocial.npcCell(cx, cy));
			}
		}
		check(keys.size() == (241 * 241), "NPC cells: every cell of the world has its own key (" + keys.size() + ")");
		check(AiSocial.npcCell(-1, 0) != AiSocial.npcCell(0, -1), "NPC cells: (-1, 0) and (0, -1) are different cells");
		// The search walks the cells [cellOf(x - reach) .. cellOf(x + reach)]: an NPC within the range (and one that walked NPC_DRIFT
		// since it was counted) is always in one of them.
		final Random rnd = new Random(5);
		int outside = 0;
		final int samples = 2_000_000;
		for (int i = 0; i < samples; i++)
		{
			final int x = rnd.nextInt(-330000, 330001);
			final int y = rnd.nextInt(-330000, 330001);
			final int range = rnd.nextInt(0, 20001);
			final double angle = rnd.nextDouble() * Math.PI * 2;
			final double away = rnd.nextDouble() * range;
			final int nx = x + (int) Math.round(Math.cos(angle) * away); // Where the NPC is now, within the range.
			final int ny = y + (int) Math.round(Math.sin(angle) * away);
			final double drift = rnd.nextDouble() * AiSocial.NPC_DRIFT;
			final double driftAngle = rnd.nextDouble() * Math.PI * 2;
			final int ix = nx + (int) (Math.cos(driftAngle) * drift); // Where the index counted it.
			final int iy = ny + (int) (Math.sin(driftAngle) * drift);
			final int reach = Math.max(0, range) + AiSocial.NPC_DRIFT;
			final int cx = AiSocial.npcCellOf(ix);
			final int cy = AiSocial.npcCellOf(iy);
			if ((cx < AiSocial.npcCellOf(x - reach)) || (cx > AiSocial.npcCellOf(x + reach)) || (cy < AiSocial.npcCellOf(y - reach)) || (cy > AiSocial.npcCellOf(y + reach)))
			{
				outside++;
			}
		}
		check(outside == 0, "NPC cells: an NPC within the range is in the searched cells, " + samples + " random cases (" + outside + " missed)");
		check(AiSocial.NPC_INDEX_MS == 3000, "NPC index: rebuilt every 3 s at most (owner quiz 12.12: found up to 3 s later)");
		// A monster runs 300 a second at the very most; two rebuilds apart is 6 s.
		check(AiSocial.NPC_DRIFT >= ((2 * AiSocial.NPC_INDEX_MS * 300) / 1000), "NPC index: the search looks " + AiSocial.NPC_DRIFT + " wider - more than a run of 6 s");
		check(AiSocial.npcIndexStats().startsWith("NPC index: "), "NPC index: the meter line reads \"" + AiSocial.npcIndexStats() + "\"");
	}

	// ---------------------------------------------------------------- 10. the story turn (AiLife)

	private static void storyTurn()
	{
		int never = 0;
		int turns = 0;
		int wrong = 0;
		for (int tick = 1; tick <= 240; tick++) // An hour of 15-second ticks.
		{
			never += AiLife.storyTurn(tick, false) ? 1 : 0;
			final boolean turn = AiLife.storyTurn(tick, true);
			turns += turn ? 1 : 0;
			wrong += turn != ((tick % AiLife.STORY_TURN) == 0) ? 1 : 0;
		}
		check(never == 0, "story turn: no story waits - every tick is the decisions'");
		check((wrong == 0) && (turns == (240 / AiLife.STORY_TURN)), "story turn: a story waits - every " + AiLife.STORY_TURN + "th tick is its (" + turns + " an hour)");
		check(AiLife.STORY_TURN >= 3, "story turn: the decisions keep at least two ticks of three");
		check(turns >= 21, "story turn: more turns an hour (" + turns + ") than the 8B wrote stories (21 an hour on 10-12.12)");
		check(AiLife.PERF_EVERY == 20, "the PERF line of the debug log every 5 minutes");
	}

	// ---------------------------------------------------------------- 11. the launcher of the models (by text)

	private static void launcher(Path project) throws Exception
	{
		final Path bat = project.resolve("llm").resolve("start_llm.bat");
		check(Files.exists(bat), "launcher: llm\\start_llm.bat is there (" + bat.toAbsolutePath() + ")");
		if (!Files.exists(bat))
		{
			return;
		}
		final byte[] bytes = Files.readAllBytes(bat);
		boolean ascii = true;
		for (byte b : bytes)
		{
			ascii &= (b >= 9) && (b < 127);
		}
		check(ascii, "launcher: ASCII only");
		final String text = new String(bytes, StandardCharsets.US_ASCII).replace("\r\n", "\n");
		final String marker = "if exist \"%~dp0use_8b.txt\" if exist \"%~dp0models\\Qwen3-8B-Q4_K_M.gguf\" set HAS8=1";
		check(text.contains("\n" + marker + "\n"), "launcher: the 8B starts only with llm\\use_8b.txt AND its model file");
		check(!text.contains("\nif exist \"%~dp0models\\Qwen3-8B-Q4_K_M.gguf\" set HAS8=1"), "launcher: the model file alone no longer starts the 8B");
		check(text.indexOf("set HAS8=0") < text.indexOf(marker), "launcher: off unless the marker says otherwise");
		check(text.contains("set START8=%HAS8%") && text.contains("if \"%START8%\"=="), "launcher: the 8B window opens by START8 only");
		check(!Files.exists(project.resolve("llm").resolve("use_8b.txt")), "launcher: this project has no llm\\use_8b.txt - the 8B stays off at the next start");
		// No brackets in an echo inside a block (the batch parser ends the block at the bracket).
		boolean brackets = false;
		int depth = 0;
		for (String line : text.split("\n"))
		{
			final String s = line.trim();
			if (s.toLowerCase(java.util.Locale.ROOT).startsWith("echo") && (depth > 0) && (s.contains("(") || s.contains(")")))
			{
				brackets = true;
			}
			if (!s.toLowerCase(java.util.Locale.ROOT).startsWith("rem") && !s.toLowerCase(java.util.Locale.ROOT).startsWith("echo"))
			{
				depth += s.endsWith("(") ? 1 : 0;
				depth -= s.startsWith(")") ? 1 : 0;
			}
		}
		check(!brackets, "launcher: no bracket in an echo inside a block");
		final Path step = project.resolve("setup").resolve("11_llm_8b.ps1");
		final String stepText = Files.exists(step) ? Files.readString(step, StandardCharsets.UTF_8) : "";
		check(stepText.contains("use_8b.txt") && !stepText.contains("it picks the 8B model"), "step 11 tells about llm\\use_8b.txt and no longer says the launcher picks the 8B");
	}
}
