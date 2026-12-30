package org.l2jmobius.gameserver.geoengine.pathfinding;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;

/**
 * ADR-2020 (the memory of a player's server, 30.12): what the path search of the core keeps in memory, and what another
 * PathFindBuffers line would change. No game, no database: the real geodata and the hunting spots of kb\routes.json.<br>
 * The class sits in the package of the core's PathFinding: its constructor is protected, and the buffers of a thread are read from
 * its private ThreadLocal by reflection - the exact objects, not a guess by the size of the heap.
 */
public class PathBuffersTest
{
	/** GeoEngine.ini of the pinned core. */
	private static final String STOCK = "100x6;128x6;192x6;256x4;320x4;384x4;500x2";
	/** The lines compared with the stock one; the first is what ADR-2020 proposes. */
	private static final String[] OTHERS =
	{
		"128x6;500x2",
		"256x4;500x2",
		"500x2"
	};
	/** A cell of a buffer: seven int arrays, two byte arrays and one short array (NodeBuffer of the core). */
	private static final int CELL_BYTES = (7 * 4) + (2 * 1) + 2;
	private static final double MB = 1024.0 * 1024.0;

	private static int _ok;
	private static int _failed;

	private static void check(boolean fine, String what)
	{
		if (fine)
		{
			_ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			_failed++;
			System.out.println("  FAIL " + what);
		}
	}

	private static PathFinding finder(String sizes)
	{
		GeoEngineConfig.PATHFIND_BUFFERS = sizes;
		return new PathFinding();
	}

	/** The buffers the calling thread holds for this finder: the map size of each (0 - that class was never needed). */
	private static NodeBuffer[] held(PathFinding finder) throws Exception
	{
		final Field field = PathFinding.class.getDeclaredField("_tlBuffers");
		field.setAccessible(true);
		@SuppressWarnings("unchecked")
		final ThreadLocal<NodeBuffer[]> local = (ThreadLocal<NodeBuffer[]>) field.get(finder);
		return local.get();
	}

	private static long cells(NodeBuffer[] buffers)
	{
		long sum = 0;
		for (NodeBuffer buffer : buffers)
		{
			if (buffer != null)
			{
				sum += (long) buffer.getMapSize() * buffer.getMapSize();
			}
		}
		return sum;
	}

	private static int count(NodeBuffer[] buffers)
	{
		int sum = 0;
		for (NodeBuffer buffer : buffers)
		{
			sum += (buffer != null) ? 1 : 0;
		}
		return sum;
	}

	private static long cellsOf(String sizes)
	{
		long sum = 0;
		for (String part : sizes.split(";"))
		{
			final long size = Long.parseLong(part.split("x")[0]);
			sum += size * size;
		}
		return sum;
	}

	private static List<GeoLocation> find(PathFinding finder, int[] q)
	{
		return finder.findPath(q[0], q[1], q[2], q[3], q[4], q[5], 0, false);
	}

	private static boolean same(List<GeoLocation> a, List<GeoLocation> b)
	{
		if (a.size() != b.size())
		{
			return false;
		}
		for (int i = 0; i < a.size(); i++)
		{
			if ((a.get(i).getX() != b.get(i).getX()) || (a.get(i).getY() != b.get(i).getY()) || (a.get(i).getZ() != b.get(i).getZ()))
			{
				return false;
			}
		}
		return true;
	}

	private static long used() throws Exception
	{
		for (int i = 0; i < 4; i++)
		{
			System.gc();
			Thread.sleep(150);
		}
		final Runtime runtime = Runtime.getRuntime();
		return runtime.totalMemory() - runtime.freeMemory();
	}

	/** What threads of the server keep: every thread searches its share and then waits, so its buffers stay reachable. */
	private static final class Kept
	{
		/** All buffers of all threads, by identity. */
		final Set<NodeBuffer> buffers = Collections.newSetFromMap(Collections.synchronizedMap(new IdentityHashMap<>()));
		long cellsOfOne = -1;
		boolean alike = true;
		double measuredMb;
	}

	private static Kept keep(String sizes, List<int[]> searches, int threads) throws Exception
	{
		final PathFinding finder = finder(sizes);
		final Kept kept = new Kept();
		final long before = used();
		final CountDownLatch done = new CountDownLatch(threads);
		final CountDownLatch release = new CountDownLatch(1);
		final List<Thread> workers = new ArrayList<>();
		for (int t = 0; t < threads; t++)
		{
			final int first = t;
			final Thread worker = new Thread(() ->
			{
				try
				{
					for (int i = first; i < searches.size(); i += 7)
					{
						find(finder, searches.get(i));
					}
					final NodeBuffer[] mine = held(finder);
					for (NodeBuffer buffer : mine)
					{
						if (buffer != null)
						{
							kept.buffers.add(buffer);
						}
					}
					synchronized (kept)
					{
						final long cells = cells(mine);
						kept.alike &= (kept.cellsOfOne < 0) || (kept.cellsOfOne == cells);
						kept.cellsOfOne = cells;
					}
				}
				catch (Exception e)
				{
					kept.alike = false;
				}
				done.countDown();
				try
				{
					release.await();
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
				}
			}, "PathBuffersTest-" + t);
			workers.add(worker);
			worker.start();
		}
		done.await();
		kept.measuredMb = (used() - before) / MB / threads;
		release.countDown();
		for (Thread worker : workers)
		{
			worker.join();
		}
		return kept;
	}

	public static void main(String[] args) throws Exception
	{
		final int wanted = Integer.parseInt(args[3]);
		final int threads = Integer.parseInt(args[4]);
		GeoEngineConfig.GEODATA_PATH = Path.of(args[0]);
		GeoEngineConfig.PATHFINDING = 2;
		GeoEngineConfig.LOW_WEIGHT = 0.5f;
		GeoEngineConfig.MEDIUM_WEIGHT = 2;
		GeoEngineConfig.HIGH_WEIGHT = 3;
		GeoEngineConfig.ADVANCED_DIAGONAL_STRATEGY = false;
		GeoEngineConfig.AVOID_OBSTRUCTED_PATH_NODES = true;
		GeoEngineConfig.DIAGONAL_WEIGHT = 0.707f;
		GeoEngineConfig.MAX_POSTFILTER_PASSES = 3;
		GeoEngineConfig.PATHFIND_BUFFERS = STOCK;
		ServerConfig.DATAPACK_ROOT = new File(args[1]);
		final GeoEngine geo = GeoEngine.getInstance();

		// The hunting spots of the routes KB that lie in the loaded regions.
		final String kb = Files.readString(Path.of(args[2]), StandardCharsets.UTF_8);
		final int from = kb.lastIndexOf("\"zones\"");
		final List<int[]> spots = new ArrayList<>();
		final Matcher spot = Pattern.compile("\\[\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*,\\s*\\d+\\s*\\]").matcher(kb);
		spot.region(Math.max(from, 0), kb.length());
		while (spot.find())
		{
			final int x = Integer.parseInt(spot.group(1));
			final int y = Integer.parseInt(spot.group(2));
			if (geo.hasGeo(x, y))
			{
				spots.add(new int[]
				{
					x,
					y,
					Integer.parseInt(spot.group(3))
				});
			}
		}
		check((from > 0) && !spots.isEmpty(), "hunting spots of kb\\routes.json in the loaded regions: " + spots.size());
		if (spots.isEmpty())
		{
			System.exit(1);
		}

		// The searches: from a spot to a point 100..3300 away that the core cannot reach by a straight move - the only case it searches.
		final Random random = new Random(20261230);
		final List<int[]> searches = new ArrayList<>();
		int tried = 0;
		while ((searches.size() < wanted) && (tried++ < (wanted * 200)))
		{
			final int[] p = spots.get(random.nextInt(spots.size()));
			final double far = random.nextBoolean() ? 100 + random.nextInt(900) : 1000 + random.nextInt(2300);
			final double angle = random.nextDouble() * Math.PI * 2;
			final int tx = p[0] + (int) (Math.cos(angle) * far);
			final int ty = p[1] + (int) (Math.sin(angle) * far);
			if (!geo.hasGeo(tx, ty))
			{
				continue;
			}
			final int z = geo.getHeight(p[0], p[1], p[2]);
			final int tz = geo.getHeight(tx, ty, p[2]);
			if (geo.canMoveToTarget(p[0], p[1], z, tx, ty, tz, 0))
			{
				continue;
			}
			searches.add(new int[]
			{
				p[0],
				p[1],
				z,
				tx,
				ty,
				tz
			});
		}
		check(searches.size() == wanted, "searches behind an obstacle: " + searches.size() + " of " + wanted + " (" + tried + " points tried)");

		// 1. A thread allocates a buffer of a size class when it first needs it, and keeps it.
		final PathFinding lazy = finder(STOCK);
		int[] near = null;
		for (int[] q : searches)
		{
			if (Math.max(Math.abs(q[3] - q[0]), Math.abs(q[4] - q[1])) <= 256) // 64 + 2 * 16 cells = 96: the class of 100.
			{
				near = q;
				break;
			}
		}
		check(near != null, "there is a search of no more than 256 units");
		if (near != null)
		{
			check(count(held(lazy)) == 0, "before the first search a thread holds no buffer");
			find(lazy, near);
			final NodeBuffer[] mine = held(lazy);
			check((count(mine) == 1) && (cells(mine) == (100L * 100)), "a short search allocated one buffer, the smallest (100 x 100): " + count(mine) + " buffer(s), " + cells(mine) + " cells");
			final NodeBuffer first = mine[0];
			find(lazy, near);
			check(held(lazy)[0] == first, "the next search of the thread takes the same buffer");
		}

		// 2. Every thread has its own full set; the number after "x" is not read.
		final long stockCells = cellsOf(STOCK);
		final int classes = STOCK.split(";").length;
		final Kept stock = keep(STOCK, searches, threads);
		check(stock.alike && (stock.cellsOfOne == stockCells), "every thread ends with the full set: " + stock.cellsOfOne + " cells of " + stockCells + " (" + String.format("%.1f", (stockCells * CELL_BYTES) / MB) + " MB by the arrays)");
		check(stock.buffers.size() == (threads * classes), "the buffers are not shared: " + stock.buffers.size() + " objects for " + threads + " threads x " + classes + " classes");
		System.out.println(String.format("  info the heap grew by %.1f MB a thread with %d threads holding their buffers (by the arrays %.1f)", stock.measuredMb, threads, (stockCells * CELL_BYTES) / MB));
		final Kept one = keep("500x1", searches, threads);
		final Kept nine = keep("500x9", searches, threads);
		check((one.buffers.size() == threads) && (nine.buffers.size() == threads), "the number after x changes nothing: 500x1 - " + one.buffers.size() + " buffers, 500x9 - " + nine.buffers.size() + ", threads " + threads);

		// 3. Other lines: the same paths? how fast? how much memory?
		final List<List<GeoLocation>> base = new ArrayList<>();
		final PathFinding stockFinder = finder(STOCK);
		int found = 0;
		for (int[] q : searches)
		{
			final List<GeoLocation> path = find(stockFinder, q);
			base.add(path);
			found += (path != null) ? 1 : 0;
		}
		check(found > 0, "the stock line finds a path in " + found + " of " + searches.size() + " searches");
		System.out.println(String.format("  info %-44s %6.1f MB a thread  %7.1f us a search", STOCK, (stockCells * CELL_BYTES) / MB, micros(stockFinder, searches)));
		for (int o = 0; o < OTHERS.length; o++)
		{
			final PathFinding finder = finder(OTHERS[o]);
			int alike = 0;
			int other = 0;
			int gained = 0;
			int lost = 0;
			for (int i = 0; i < searches.size(); i++)
			{
				final List<GeoLocation> was = base.get(i);
				final List<GeoLocation> now = find(finder, searches.get(i));
				if ((was != null) && (now != null))
				{
					if (same(was, now))
					{
						alike++;
					}
					else
					{
						other++;
					}
				}
				else if (now != null)
				{
					gained++;
				}
				else if (was != null)
				{
					lost++;
				}
			}
			final Kept kept = keep(OTHERS[o], searches, threads);
			final String line = String.format("%-44s %6.1f MB a thread  %7.1f us a search; paths: same %d, other %d, new %d, lost %d", OTHERS[o], (kept.cellsOfOne * CELL_BYTES) / MB, micros(finder, searches), alike, other, gained, lost);
			if (o == 0)
			{
				check((other == 0) && (gained == 0) && (lost == 0) && (alike == found), "the proposed line gives the same paths: " + line);
				check(kept.alike && ((kept.cellsOfOne * 2) < stockCells), "the proposed line keeps less than half the memory: " + kept.cellsOfOne + " cells of " + stockCells);
			}
			else
			{
				System.out.println("  info " + line);
			}
		}
		System.out.println(_failed == 0 ? ("checks: " + _ok + " ok") : ("checks: " + _failed + " FAILED, " + _ok + " ok"));
		System.exit(_failed == 0 ? 0 : 1);
	}

	/** The best of two rounds, microseconds a search, one thread. */
	private static double micros(PathFinding finder, List<int[]> searches)
	{
		long best = Long.MAX_VALUE;
		for (int round = 0; round < 2; round++)
		{
			final long start = System.nanoTime();
			for (int[] q : searches)
			{
				find(finder, q);
			}
			best = Math.min(best, System.nanoTime() - start);
		}
		return best / 1000.0 / searches.size();
	}
}
