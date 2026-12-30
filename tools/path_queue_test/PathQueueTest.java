package org.l2jmobius.gameserver.aibots;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;

/**
 * ADR-0136: the queue of the geodata paths does not jam. The rule of waiting on numbers; the real AiPath with its two workers on one
 * geodata region (cancelled requests are never searched, a failure round monsters is remembered); a jam on numbers, the old rules
 * against the new ones; the wiring of AiMove by the text of the sources with spoiled copies.
 * Arguments: the geodata folder, an empty datapack folder, the region, src\aibots.
 */
public class PathQueueTest
{
	/** The workers have a low priority: on a busy computer a search of 0.6 s takes several seconds - no check depends on the speed. */
	static final long WAIT = 50_000;
	static int ok;
	static int bad;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
		}
		else
		{
			bad++;
		}
		System.out.println((c ? "ok   " : "FAIL ") + what);
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			rule();
			jam();
			wiring(Path.of(args[3]));
			live(args);
			System.out.println(bad == 0 ? "PATH QUEUE TEST ALL OK (" + ok + ")" : "PATH QUEUE TEST FAILED (" + bad + " of " + (ok + bad) + ")");
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("PATH QUEUE TEST FAILED: " + e);
		}
		System.out.flush();
		System.exit(code);
	}

	static void rule()
	{
		check(AiPath.worthWaiting(5999, 0, 0, 6000), "a request in the queue is waited for up to 6 s");
		check(!AiPath.worthWaiting(6000, 0, 0, 6000), "and given up at 6 s");
		check(AiPath.worthWaiting(6500, 0, 5900, 6000), "a search that has begun is waited for past 6 s");
		check(!AiPath.worthWaiting(9000, 0, 5900, 6000), "but not for ever: 3 s from its start");
		check(AiPath.worthWaiting(4000, 0, 500, 6000), "a long search inside the first 6 s is waited for");
	}

	// ---------------------------------------------------------------- the jam on numbers

	private static class Req
	{
		double at;
		double started = -1;
		double cost;
		int bot;
		boolean cancelled;
	}

	/**
	 * 2 workers, a queue in order, bots that ask, give up at 6 s and ask again 1 s later (4 times a goal). A burst of 90 s, then the usual
	 * demand. Costs as in the log of 26.12: 15 of 100 searches are hopeless, 0.7 s each, the others 0.02 s.
	 * @return {useful answers in the last 5 minutes, searches nobody waited for in the last 5 minutes}
	 */
	static int[] run(boolean fixed, long seed)
	{
		final Random rnd = new Random(seed);
		final int bots = 770;
		final double step = 0.05;
		final ArrayDeque<Req> queue = new ArrayDeque<>();
		final Req[] work = new Req[2];
		final double[] ends = new double[2];
		final Req[] mine = new Req[bots];
		final double[] next = new double[bots];
		for (int i = 0; i < bots; i++)
		{
			next[i] = rnd.nextDouble() * 60;
		}
		int useful = 0;
		int wasted = 0;
		for (double now = 0; now < 900; now += step)
		{
			for (int w = 0; w < 2; w++)
			{
				if ((work[w] != null) && (now >= ends[w]))
				{
					final Req r = work[w];
					work[w] = null;
					final boolean waited = mine[r.bot] == r;
					if (now >= 600)
					{
						useful += waited ? 1 : 0;
						wasted += waited ? 0 : 1;
					}
					if (waited)
					{
						mine[r.bot] = null;
						next[r.bot] = now + (rnd.nextDouble() * 80); // a new way in 40 s on average
					}
				}
				while (work[w] == null)
				{
					final Req r = queue.pollFirst();
					if (r == null)
					{
						break;
					}
					if (r.cancelled || ((now - r.at) > 20))
					{
						continue;
					}
					r.started = now;
					work[w] = r;
					ends[w] = now + r.cost;
				}
			}
			for (int b = 0; b < bots; b++)
			{
				final Req r = mine[b];
				if (r != null)
				{
					final boolean waits = fixed ? AiPath.worthWaiting((long) (now * 1000), (long) (r.at * 1000), r.started < 0 ? 0 : (long) (r.started * 1000), 6000) : ((now - r.at) < 6);
					if (!waits)
					{
						r.cancelled = fixed;
						mine[b] = null;
						next[b] = now + 1;
					}
				}
				else if (now >= next[b])
				{
					final Req n = new Req();
					n.at = now;
					n.bot = b;
					n.cost = rnd.nextInt(100) < ((now > 120) && (now < 210) ? 40 : 11) ? 0.7 : 0.02;
					mine[b] = n;
					queue.addLast(n);
				}
			}
		}
		return new int[]
		{
			useful,
			wasted
		};
	}

	static void jam()
	{
		int oldUse = 0;
		int newUse = 0;
		int oldWaste = 0;
		int newWaste = 0;
		for (long seed = 1; seed <= 5; seed++)
		{
			final int[] o = run(false, seed);
			final int[] n = run(true, seed);
			oldUse += o[0];
			oldWaste += o[1];
			newUse += n[0];
			newWaste += n[1];
		}
		System.out.println("jam on numbers, 5 runs, the last 5 minutes after a burst: old - " + oldUse + " useful, " + oldWaste + " for nothing; new - " + newUse + " useful, " + newWaste + " for nothing");
		check(newUse > oldUse, "after a burst the new rules answer more bots");
		check((newWaste * 50) < newUse, "and the workers hardly search for nobody");
		check(oldWaste > newWaste, "the old rules did");
	}

	// ---------------------------------------------------------------- the real workers

	static void live(String[] args) throws Exception
	{
		GeoEngineConfig.GEODATA_PATH = Path.of(args[0]);
		GeoEngineConfig.PATHFINDING = 2;
		GeoEngineConfig.PATHFIND_BUFFERS = "100x6;128x6;192x6;256x4;320x4;384x4;500x2";
		ServerConfig.DATAPACK_ROOT = new File(args[1]);
		final GeoEngine geo = GeoEngine.getInstance();
		final String[] r = args[2].split("_");
		final int minX = (Integer.parseInt(r[0]) - 20) << 15;
		final int minY = (Integer.parseInt(r[1]) - 18) << 15;
		// A place from which 600 000 cells are reached: a goal in the air above it is a hopeless search.
		int[] from = null;
		for (int i = 0; (i < 60) && (from == null); i++)
		{
			final int x = minX + 6000 + ((i % 8) * 2800);
			final int y = minY + 6000 + ((i / 8) * 2800);
			final int z = geo.getHeight(x, y, 0);
			final AiPath.Ticket t = AiPath.request(x, y, z, x + 2000, y + 2000, z + 6000, 60, 0, List.of(), "probe");
			await(t, WAIT);
			if (t.done && t.budget)
			{
				from = new int[]
				{
					x,
					y,
					z
				};
			}
		}
		check(from != null, "a place with a hopeless search found");
		if (from == null)
		{
			return;
		}
		final int x = from[0];
		final int y = from[1];
		final int z = from[2];
		// 30 hopeless searches with stuck points (never cached): 2 run, the rest wait.
		final List<AiPath.Ticket> all = new ArrayList<>();
		for (int i = 0; i < 30; i++)
		{
			all.add(AiPath.request(x, y, z, x + 2000, y + 2000, z + 6000, 60, 0, List.<int[]> of(new int[]
			{
				x + 5000,
				y + 5000 + i,
				z
			}), "crowd"));
		}
		final long begin = System.currentTimeMillis();
		while ((all.get(0).started == 0) && ((System.currentTimeMillis() - begin) < WAIT))
		{
			Thread.sleep(1);
		}
		check(all.get(0).started > 0, "a ticket knows when its search began");
		check(all.get(29).started == 0, "a ticket in the queue has not begun");
		for (int i = 4; i < 30; i++)
		{
			AiPath.cancel(all.get(i));
		}
		check(all.subList(4, 30).stream().allMatch(t -> t.done && (t.pts == null) && !t.budget), "cancelled requests are answered at once, as no failure of the way");
		final AiPath.Ticket last = AiPath.request(x, y, z, x + 2000, y + 2000, z + 6000, 60, 0, List.<int[]> of(new int[]
		{
			x + 5000,
			y - 5000,
			z
		}), "after the crowd");
		await(last, WAIT);
		check(last.done && last.budget, "the next request is searched");
		check(all.subList(4, 30).stream().allMatch(t -> (t.started == 0) && (t.expanded == 0)), "26 cancelled requests were never searched");
		final long before = all.subList(0, 4).stream().mapToLong(t -> t.ms).sum();
		check((last.started - last.created) <= (before + 1000), "the next request waited only for the 4 not cancelled (" + (last.started - last.created) + " ms, their searches " + before + " ms)");
		AiPath.cancel(last);
		AiPath.cancel(null);
		check(!last.cancelled, "an answered ticket is not cancelled, null is no error");
		check(AiPath.stats().contains("dropped 26"), "the count: " + AiPath.stats());
		// The memory of a failure round monsters.
		final List<int[]> danger = List.<int[]> of(new int[]
		{
			x + 900,
			y + 900,
			300,
			10
		});
		final AiPath.Ticket d1 = AiPath.request(x, y, z, x + 2100, y + 2300, z + 6000, 60, 0, List.of(), danger, "danger 1");
		check(!d1.done, "the first way round monsters is searched");
		await(d1, WAIT);
		check(d1.budget && (d1.started > 0), "and runs out of the budget");
		final AiPath.Ticket d2 = AiPath.request(x, y, z, x + 2100, y + 2300, z + 6000, 60, 0, List.of(), List.<int[]> of(new int[]
		{
			x + 700,
			y + 950,
			300,
			10
		}), "danger 2");
		check(d2.done && d2.budget && (d2.started == 0), "the same way a moment later (the monsters moved) - answered from the memory");
		final AiPath.Ticket d3 = AiPath.request(x, y, z, x + 2100, y + 2300, z + 6000, 60, 0, List.of(), "no danger");
		check(!d3.done, "without monsters it is another search - the memory of the danger does not answer it");
		final AiPath.Ticket d4 = AiPath.request(x, y, z, x + 2100, y + 2300, z + 6000, 60, 0, danger, danger, "stuck point");
		check(!d4.done, "with stuck points - searched");
		AiPath.cancel(d4);
		final AiPath.Ticket d5 = AiPath.request(x, y, z, x + 3500, y + 2300, z + 6000, 60, 0, List.of(), danger, "another goal");
		check(!d5.done, "another goal - searched");
		AiPath.cancel(d5);
		check((AiPath.DANGER_FAIL_MS >= 30_000) && (AiPath.DANGER_FAIL_MS <= 120_000), "the memory is short: the monsters walk");
	}

	private static void await(AiPath.Ticket t, long ms) throws InterruptedException
	{
		final long begin = System.currentTimeMillis();
		while ((t != null) && !t.done && ((System.currentTimeMillis() - begin) < ms))
		{
			Thread.sleep(2);
		}
		if ((t != null) && t.done)
		{
			System.out.println("     " + t.who + " at " + t.x + "," + t.y + "," + t.z + ": " + t.describe());
		}
	}

	// ---------------------------------------------------------------- the wiring

	static boolean wired(String move)
	{
		final int drop = move.indexOf("private void dropGeo()");
		final int gave = move.indexOf("geodata search not answered in");
		final int waits = move.indexOf("if (AiPath.worthWaiting(now, _geoTicket.created, _geoTicket.started, GEO_WAIT_MS))");
		if ((drop < 0) || (gave < 0) || (waits < 0) || (waits > gave))
		{
			return false;
		}
		final int c1 = move.indexOf("AiPath.cancel(_geoTicket);", drop);
		final int n1 = move.indexOf("_geoTicket = null;", drop);
		final int c2 = move.indexOf("AiPath.cancel(_geoTicket);", gave);
		final int n2 = move.indexOf("_geoTicket = null;", gave);
		return (c1 > 0) && (c1 < n1) && (c2 > 0) && (c2 < n2);
	}

	static void wiring(Path src) throws Exception
	{
		final String move = Files.readString(src.resolve("AiMove.java"), StandardCharsets.UTF_8).replace("\r\n", "\n");
		check(wired(move), "AiMove: waits by the rule, cancels before it forgets a ticket - both places");
		check(!wired(move.replaceFirst("AiPath\\.cancel\\(_geoTicket\\);", "")), "spoiled: no cancel on a new goal - caught");
		final int at = move.lastIndexOf("AiPath.cancel(_geoTicket);");
		check(!wired(move.substring(0, at) + move.substring(at + 26)), "spoiled: no cancel when it gives up - caught");
		check(!wired(move.replace("AiPath.worthWaiting(now, _geoTicket.created, _geoTicket.started, GEO_WAIT_MS)", "(now - _geoTicket.created) < GEO_WAIT_MS")), "spoiled: the old wait - caught");
		int forgets = 0;
		for (int i = move.indexOf("_geoTicket = null;"); i >= 0; i = move.indexOf("_geoTicket = null;", i + 1))
		{
			forgets++;
		}
		check(forgets == 3, "a ticket is forgotten in 3 places (a new goal, gave up, answered): " + forgets);
		check(Files.readString(src.resolve("AiLife.java"), StandardCharsets.UTF_8).contains("AiSocial.npcIndexStats() + \"; \" + AiPath.stats()"), "the PERF line shows the path queue");
	}
}
