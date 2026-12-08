package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Core 07.12 harness (user quiz 07.12): is the world sick (AiWorldHealth) and the disputed traps / dead ends (AiDisputed, AiLearned).
 * No game, no database, no KB, no datapack: the module's classes and the core's jars on the class path only.
 * <ul>
 * <li>thresholds on its own clock: 9 frozen of 50 - healthy, 10 of 50 - sick, 10 of 60 - healthy, the 5 min window runs out, one bot twice
 * counts once;</li>
 * <li>the core's shutdown countdown (the supplier {@code coreStopping}): shutting down and sick with why "shutdown", healthy again when the
 * countdown is cancelled, an exception of the supplier counts as {@code false};</li>
 * <li>a real deadlock of two daemon threads on two monitors: {@code check()} latches the verdict;</li>
 * <li>AiDisputed in the working folder: repeats, the limits and {@code dropped}, ids never reused after the file is read again, confirm /
 * delete by list, missing ids; learned_routes.json and route_problems.json stay byte for byte while a disputed record is written; the bots
 * (AiLearned.traps, isProblem) do not see a disputed record and see it after confirm; 2 000 repeats of one trap while another thread
 * writes json() and the file - no exception; a broken route_disputed.json is kept as .bad, the ids start at 1 again.</li>
 * </ul>
 * Run from an EMPTY folder (it writes data\aibots\*.json there): {@code javac -proc:none -d <out> -cp <module classes>;<server\libs\*>
 * WorldHealthTest.java}, {@code java -cp <out>;<module classes>;<server\libs\*> org.l2jmobius.gameserver.aibots.WorldHealthTest}.
 */
public class WorldHealthTest
{
	static int ok;
	static int bad;
	static final long MIN = 60_000L;
	static final Path ROUTES = Path.of("data", "aibots", "learned_routes.json");
	static final Path PROBLEMS = Path.of("data", "aibots", "route_problems.json");
	static final Path DISPUTED = Path.of("data", "aibots", "route_disputed.json");

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("FAIL " + what);
		}
	}

	static boolean hasTrap(int x, int y)
	{
		for (int[] t : AiLearned.traps())
		{
			if ((t[0] == x) && (t[1] == y))
			{
				return true;
			}
		}
		return false;
	}

	static void problem(String bot, int x, int y)
	{
		AiLearned.reportProblem(bot, "Target " + x, x, y, -3000, new int[] { x - 2000, y, -3000 }, List.of(new int[] { x - 2000, y, -3000 }, new int[] { x - 1000, y, -3000 }), List.of(new int[] { x - 1000, y, -3000 }), 11 * MIN);
	}

	static Object state()
	{
		return AiData.parseJson(AiDisputed.json());
	}

	/** The id of the disputed record at (x, y), or -1. */
	static long idAt(int x, int y)
	{
		final Object s = state();
		for (String key : List.of("traps", "problems"))
		{
			for (Object o : AiData.getList(s, key))
			{
				if ((AiData.getInt(o, "x") == x) && (AiData.getInt(o, "y") == y))
				{
					return (long) AiData.getDouble(o, "id");
				}
			}
		}
		return -1;
	}

	static long maxId()
	{
		long max = 0;
		final Object s = state();
		for (String key : List.of("traps", "problems"))
		{
			for (Object o : AiData.getList(s, key))
			{
				max = Math.max(max, (long) AiData.getDouble(o, "id"));
			}
		}
		return max;
	}

	static Object body(long... ids)
	{
		final StringBuilder sb = new StringBuilder("{\"ids\":[");
		for (int i = 0; i < ids.length; i++)
		{
			sb.append(i > 0 ? "," : "").append(ids[i]);
		}
		return AiData.parseJson(sb.append("]}").toString());
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			run();
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			bad++;
		}
		System.out.println(bad == 0 ? "ALL OK, " + ok : "FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	static void run() throws Exception
	{
		if (Files.exists(Path.of("data", "aibots")))
		{
			throw new IllegalStateException("run from an empty folder: " + Path.of("data", "aibots").toAbsolutePath() + " exists");
		}
		// ---- thresholds on our own clock (the daemon thread's first check is 30 s away).
		final int[] bots = { 50 };
		final int[] stopping = { 0 }; // 0 = no countdown, 1 = the core counts down, 2 = the supplier throws
		AiWorldHealth.start(() -> bots[0], () ->
		{
			if (stopping[0] == 2)
			{
				throw new IllegalStateException("no Shutdown class");
			}
			return stopping[0] == 1;
		});
		final long t0 = System.currentTimeMillis();
		for (int i = 0; i < 9; i++)
		{
			AiWorldHealth.frozen("Bot" + i, t0);
		}
		AiWorldHealth.check(t0);
		check(!AiWorldHealth.sick(), "9 frozen of 50 - healthy");
		check(AiWorldHealth.why().isEmpty() && (AiWorldHealth.since() == 0), "healthy: no why, since 0");
		AiWorldHealth.frozen("Bot9", t0);
		check(AiWorldHealth.sick(), "10 frozen of 50 - sick");
		check("frozen 10/50".equals(AiWorldHealth.why()), "why = frozen 10/50 (" + AiWorldHealth.why() + ")");
		check(AiWorldHealth.since() == t0, "since = the moment it became sick");
		bots[0] = 60;
		AiWorldHealth.check(t0);
		check(!AiWorldHealth.sick(), "10 frozen of 60 - healthy (20 % = 12)");
		bots[0] = 50;
		AiWorldHealth.check(t0);
		check(AiWorldHealth.sick(), "back to 50 bots - sick again");
		AiWorldHealth.frozen("BOT9", t0 + MIN);
		AiWorldHealth.frozen("Bot9", t0 + (2 * MIN));
		check("frozen 10/50".equals(AiWorldHealth.why()), "one bot frozen three times counts once (" + AiWorldHealth.why() + ")");
		AiWorldHealth.check(t0 + (5 * MIN));
		check(!AiWorldHealth.sick(), "the 5 min window ran out for 9 of them - healthy");
		AiWorldHealth.check(t0 + (8 * MIN));
		check(!AiWorldHealth.sick() && !AiWorldHealth.shuttingDown(), "window empty - healthy, not shutting down");
		bots[0] = 10;
		for (int i = 0; i < 9; i++)
		{
			AiWorldHealth.frozen("Small" + i, t0 + (9 * MIN));
		}
		check(!AiWorldHealth.sick(), "9 of 10 bots - healthy (at least 10 different bots)");
		bots[0] = 50;
		AiWorldHealth.check(t0 + (20 * MIN));

		// ---- the core's shutdown countdown (review 07.12: disconnectAllCharacters runs before System.exit and the JVM hook).
		check(!AiWorldHealth.shuttingDown() && !AiWorldHealth.sick(), "no countdown - not shutting down, healthy");
		stopping[0] = 1;
		check(AiWorldHealth.shuttingDown(), "countdown - shutting down (the bots are not logged in again)");
		check(AiWorldHealth.sick() && "shutdown".equals(AiWorldHealth.why()), "countdown - sick, why = shutdown (" + AiWorldHealth.why() + ")");
		AiWorldHealth.check(t0 + (20 * MIN) + 1);
		check(AiWorldHealth.since() == (t0 + (20 * MIN) + 1), "countdown - since set by the next check");
		stopping[0] = 0;
		check(!AiWorldHealth.shuttingDown() && !AiWorldHealth.sick() && AiWorldHealth.why().isEmpty(), "countdown cancelled (ABORT) - healthy again");
		AiWorldHealth.check(t0 + (20 * MIN) + 2);
		check(AiWorldHealth.since() == 0, "countdown cancelled - since 0 after the check");
		stopping[0] = 2;
		check(!AiWorldHealth.shuttingDown() && !AiWorldHealth.sick(), "the supplier throws - counts as no countdown");
		AiWorldHealth.check(t0 + (20 * MIN) + 3);
		check(!AiWorldHealth.sick(), "the supplier throws - check() survives, healthy");
		stopping[0] = 0;

		// ---- the body's supplier on the real core class: Shutdown._shutdownMode by reflection (GM_SHUTDOWN 1, GM_RESTART 2, ABORT 3 - read
		// from Shutdown.java by AiBotManager itself; here the field is only set).
		final java.lang.reflect.Field mode = Class.forName("org.l2jmobius.gameserver.Shutdown").getDeclaredField("_shutdownMode");
		mode.setAccessible(true);
		final int before = mode.getInt(null);
		check(!AiBotManager.coreStopping(), "AiBotManager.coreStopping: no countdown (mode " + before + ") - false");
		for (String name : List.of("GM_SHUTDOWN", "GM_RESTART"))
		{
			final java.lang.reflect.Field c = Class.forName("org.l2jmobius.gameserver.Shutdown").getDeclaredField(name);
			c.setAccessible(true);
			mode.setInt(null, c.getInt(null));
			check(AiBotManager.coreStopping(), "AiBotManager.coreStopping: " + name + " countdown - true");
		}
		final java.lang.reflect.Field abort = Class.forName("org.l2jmobius.gameserver.Shutdown").getDeclaredField("ABORT");
		abort.setAccessible(true);
		mode.setInt(null, abort.getInt(null));
		check(!AiBotManager.coreStopping(), "AiBotManager.coreStopping: ABORT - false");
		mode.setInt(null, before);

		// ---- a healthy world: records are real at once (as before Core 07.12).
		check(AiLearned.addTrap(1000, 1000, 0, "Healthy"), "healthy world: a new trap is real");
		check(hasTrap(1000, 1000), "healthy world: the bots see the trap");
		problem("Healthy", 50_000, 50_000);
		check(AiLearned.isProblem(50_000, 50_000), "healthy world: the dead end is real");
		check(Files.exists(ROUTES) && Files.exists(PROBLEMS) && !Files.exists(DISPUTED), "healthy world: learned_routes / route_problems written, no route_disputed");
		check(AiDisputed.count() == 0, "healthy world: nothing disputed");

		// ---- a real deadlock: two daemon threads on two monitors.
		final Object a = new Object();
		final Object b = new Object();
		final CountDownLatch both = new CountDownLatch(2);
		final Thread ta = new Thread(() ->
		{
			synchronized (a)
			{
				both.countDown();
				await(both);
				synchronized (b)
				{
					System.out.println("never");
				}
			}
		}, "deadlock-a");
		final Thread tb = new Thread(() ->
		{
			synchronized (b)
			{
				both.countDown();
				await(both);
				synchronized (a)
				{
					System.out.println("never");
				}
			}
		}, "deadlock-b");
		ta.setDaemon(true);
		tb.setDaemon(true);
		check(!AiWorldHealth.sick(), "before the deadlock - healthy");
		ta.start();
		tb.start();
		for (int i = 0; (i < 100) && !AiWorldHealth.sick(); i++)
		{
			Thread.sleep(50);
			AiWorldHealth.check(t0 + (21 * MIN));
		}
		check(AiWorldHealth.sick() && "deadlock".equals(AiWorldHealth.why()), "a real deadlock - sick, why = deadlock");
		AiWorldHealth.check(t0 + (60 * MIN));
		check(AiWorldHealth.sick(), "the deadlock verdict is latched");

		// ---- a sick world: records are disputed, the real files do not change.
		final byte[] routesBefore = Files.readAllBytes(ROUTES);
		final byte[] problemsBefore = Files.readAllBytes(PROBLEMS);
		check(!AiLearned.addTrap(5000, 5000, 0, "Sick1"), "sick world: addTrap returns false (the bot does not say it remembered)");
		check(!hasTrap(5000, 5000), "sick world: the bots do not see the disputed trap");
		check(AiDisputed.trapCount() == 1, "sick world: one disputed trap");
		AiLearned.addTrap(5100, 5000, 100, "Sick2");
		check(AiDisputed.trapCount() == 1, "a trap within the radius is the same disputed trap");
		check(AiData.getInt(AiData.getList(state(), "traps").get(0), "n") == 2, "the repeat raises n to 2");
		AiLearned.addTrap(1100, 1000, 0, "Sick3");
		check(AiDisputed.trapCount() == 1, "a trap at a real trap is not disputed");
		problem("Sick1", 9000, 9000);
		check(!AiLearned.isProblem(9000, 9000), "sick world: the bots do not see the disputed dead end");
		problem("Sick2", 9100, 9000);
		check(AiDisputed.problemCount() == 1, "a dead end within " + AiLearned.END_NEAR + " is the same disputed dead end");
		final Object p0 = AiData.getList(state(), "problems").get(0);
		check((AiData.getInt(p0, "n") == 2) && AiData.getString(p0, "why", "").equals("deadlock") && AiData.getString(p0, "target", "").equals("Target 9000") && !AiData.getList(p0, "path").isEmpty() && (AiData.getString(p0, "last", null) != null), "the dead end keeps the record's fields, why, n, last");
		check(Arrays.equals(routesBefore, Files.readAllBytes(ROUTES)), "learned_routes.json unchanged byte for byte");
		check(Arrays.equals(problemsBefore, Files.readAllBytes(PROBLEMS)), "route_problems.json unchanged byte for byte");
		final Object sick = AiData.get(state(), "sick");
		check(AiData.getBoolean(sick, "now", false) && "deadlock".equals(AiData.getString(sick, "why", "")) && (AiData.getDouble(sick, "since") > 0), "json(): sick now, why, since (" + AiBehavior.toJson(sick) + ")");

		// ---- the limits: 300 traps, 200 dead ends, then dropped.
		for (int i = 1; i < AiDisputed.MAX_TRAPS; i++)
		{
			AiDisputed.trap(100_000 + (i * 1000), 0, 0, "Fill", "deadlock");
		}
		check(AiDisputed.trapCount() == 300, "300 disputed traps kept");
		AiDisputed.trap(-100_000, 0, 0, "Over", "deadlock");
		check((AiDisputed.trapCount() == 300) && (AiData.getInt(state(), "dropped") == 1), "the 301st trap is dropped, dropped = 1");
		for (int i = 1; i < AiDisputed.MAX_PROBLEMS; i++)
		{
			problem("Fill", 200_000 + (i * 1000), 0);
		}
		check(AiDisputed.problemCount() == 200, "200 disputed dead ends kept");
		problem("Over", -200_000, 0);
		check((AiDisputed.problemCount() == 200) && (AiData.getInt(state(), "dropped") == 2), "the 201st dead end is dropped, dropped = 2");

		// ---- ids: never reused after the file is read again.
		final long max = maxId();
		check(max == 500, "ids 1..500 from the common counter (" + max + ")");
		AiDisputed.flush();
		check(Files.exists(DISPUTED), "route_disputed.json written");
		String r = AiDisputed.delete(body(max, 99_999));
		check(AiData.getInt(AiData.parseJson(r), "deleted") == 1, "delete [max, 99999]: deleted 1");
		check(AiData.getList(AiData.parseJson(r), "missing").size() == 1, "delete [max, 99999]: missing [99999]");
		AiDisputed.load();
		check((AiDisputed.trapCount() == 300) && (AiDisputed.problemCount() == 199), "after reading the file: 300 traps, 199 dead ends");
		final long trapId = idAt(5000, 5000);
		final long probId = idAt(9000, 9000);
		AiDisputed.delete(body(idAt(100_000 + 1000, 0)));
		AiDisputed.trap(-300_000, 0, 0, "New", "deadlock");
		check(idAt(-300_000, 0) == (max + 1), "a new record after reading the file gets id " + (max + 1) + " (" + idAt(-300_000, 0) + "), the deleted " + max + " is not reused");
		AiDisputed.flush();
		AiDisputed.load();
		AiDisputed.trap(-400_000, 0, 0, "New", "deadlock"); // The list may be full again: then dropped.
		check((idAt(-400_000, 0) == -1) || (idAt(-400_000, 0) == (max + 2)), "the counter goes on after a second read");

		// ---- confirm: the records become real.
		r = AiDisputed.confirm(body(trapId, probId, 88_888));
		check(AiData.getInt(AiData.parseJson(r), "confirmed") == 2, "confirm [trap, dead end, 88888]: confirmed 2 (" + r + ")");
		check(AiData.getList(AiData.parseJson(r), "missing").size() == 1, "confirm: missing [88888]");
		check(hasTrap(5000, 5000), "after confirm the bots see the trap");
		check(AiLearned.isProblem(9000, 9000), "after confirm the bots see the dead end");
		check(!Arrays.equals(routesBefore, Files.readAllBytes(ROUTES)) && !Arrays.equals(problemsBefore, Files.readAllBytes(PROBLEMS)), "confirm writes learned_routes.json and route_problems.json");
		check((idAt(5000, 5000) == -1) && (idAt(9000, 9000) == -1), "confirmed records left the disputed list");
		boolean clean = true;
		for (Map<String, Object> p : AiLearned.problems())
		{
			if ((AiData.getInt(p, "x") == 9000) && (p.containsKey("id") || p.containsKey("why") || p.containsKey("n") || p.containsKey("last")))
			{
				clean = false;
			}
		}
		check(clean, "a confirmed dead end has no id / why / n / last");
		AiDisputed.trap(5050, 5000, 0, "Again", "deadlock");
		r = AiDisputed.confirm(body(idAt(5050, 5000)));
		check((AiData.getInt(AiData.parseJson(r), "confirmed") == 0) && (AiData.getInt(AiData.parseJson(r), "skipped") == 1), "confirm a trap already real: skipped 1 (" + r + ")");

		// ---- delete all (the page sends every id it shows).
		final List<Long> all = new ArrayList<>();
		final Object s = state();
		for (String key : List.of("traps", "problems"))
		{
			for (Object o : AiData.getList(s, key))
			{
				all.add((long) AiData.getDouble(o, "id"));
			}
		}
		r = AiDisputed.delete(body(all.stream().mapToLong(Long::longValue).toArray()));
		check((AiData.getInt(AiData.parseJson(r), "deleted") == all.size()) && (AiDisputed.count() == 0), "delete all " + all.size() + ": nothing disputed left");

		// ---- a real trap deleted in the map editor.
		check(AiLearned.removeTrap(1000, 1000, 0), "removeTrap of a real trap");
		check(!hasTrap(1000, 1000), "the bots no longer see the deleted trap");
		check(!AiLearned.removeTrap(1000, 1000, 0), "removeTrap again - nothing to remove");
		check(hasTrap(5000, 5000), "the other real trap stays");

		// ---- threads: 2 000 repeats of one trap while another thread writes json() and the file.
		final AtomicReference<Throwable> failed = new AtomicReference<>();
		final CountDownLatch gate = new CountDownLatch(1);
		final Thread writer = new Thread(() ->
		{
			try
			{
				gate.await(); // The reader is already writing json() / the file.
				for (int i = 0; i < 2000; i++)
				{
					AiDisputed.trap(777_000, 0, 0, "Race", "deadlock");
				}
			}
			catch (Throwable e)
			{
				failed.compareAndSet(null, e);
			}
		}, "race-trap");
		final int[] reads = { 0 };
		final Thread reader = new Thread(() ->
		{
			try
			{
				while (writer.isAlive() || (reads[0] < 50))
				{
					AiData.parseJson(AiDisputed.json());
					AiDisputed.flush();
					reads[0]++;
					gate.countDown();
				}
			}
			catch (Throwable e)
			{
				failed.compareAndSet(null, e);
			}
		}, "race-json");
		writer.start();
		reader.start();
		writer.join();
		reader.join();
		check(failed.get() == null, "2 000 trap() repeats with json() / flush() in parallel (" + reads[0] + " reads): no exception" + (failed.get() == null ? "" : " - " + failed.get()));
		final Object race = AiData.getList(state(), "traps").get(0);
		check((AiDisputed.trapCount() == 1) && (AiData.getInt(race, "n") == 2000), "one disputed trap, n = 2000 (" + AiData.getInt(race, "n") + ")");
		check(AiData.get(race, "last") != null, "a disputed trap has last from the start");

		// ---- a broken route_disputed.json: kept as .bad, the lists start empty, the ids from 1.
		final Path badFile = Path.of("data", "aibots", "route_disputed.json.bad");
		final String broken = "{\"next\":900,\"traps\":[{\"id\":899,";
		Files.writeString(DISPUTED, broken);
		Files.writeString(badFile, "an older .bad");
		AiDisputed.load();
		check(Files.exists(badFile) && Files.readString(badFile).equals(broken), "a broken file is kept as route_disputed.json.bad (the older .bad replaced)");
		check(AiDisputed.count() == 0, "a broken file - the lists start empty");
		AiDisputed.trap(888_000, 0, 0, "AfterBad", "deadlock");
		check(idAt(888_000, 0) == 1, "a broken file - the ids start at 1 (" + idAt(888_000, 0) + ")");
		AiDisputed.flush();
		final Object reread = AiData.parseJson(Files.readString(DISPUTED));
		check((AiData.getList(reread, "traps").size() == 1) && (AiData.getInt(reread, "next") == 2), "new records are written over the broken file (next 2)");
	}

	static void await(CountDownLatch latch)
	{
		try
		{
			latch.await();
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
		}
	}
}
