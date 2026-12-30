package org.l2jmobius.gameserver.aibots;

import java.lang.management.ManagementFactory;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import com.sun.nio.file.ExtendedOpenOption;

/**
 * ADR-2015 (owner quizzes 29.12): the bots ordered from the launcher - {@link AiPopulation} on a made-up world with the real
 * {@link AiDynamic}, and the wiring in AiBotManager by the text of the sources.
 * <p>
 * Run: {@code tools\population_test\run.ps1}. Arguments: the folder of the sources, waves_table.txt, {@code check}, {@code table} or
 * {@code states} (only what a spoiled AiPopulation breaks). The working folder is empty: data\aibots is made there.
 */
public class PopulationTest
{
	static int bad;
	static final long T0 = 1_800_000_000_000L;
	static final Path DIR = Path.of("data", "aibots");
	static long ticks; // the clock of AiPopulation, ms
	static int notRemoved; // the warnings of AiDynamic "cannot remove"
	static final long STARTED = ManagementFactory.getRuntimeMXBean().getStartTime();

	static void check(boolean c, String what)
	{
		bad += c ? 0 : 1;
		System.out.println((c ? "  ok   " : "  FAIL ") + what);
	}

	/** The world of the test: the plan is the real one, with its real file. */
	static final class World implements AiPopulation.Source
	{
		int live;
		int bots;
		AiDynamic plan;
		long clock = T0;
		int starts;
		int stops;
		String breaks = ""; // where start() breaks off: "before" the plan, "after" it
		String lastStart = "";
		boolean counted;
		Runnable between; // what happens after AiPopulation looked at the plan and before the stop takes the lock

		@Override
		public int live()
		{
			return live;
		}

		@Override
		public int bots()
		{
			counted = true;
			return bots;
		}

		@Override
		public AiPopulation.Plan plan()
		{
			return plan == null ? null : AiPopulation.Plan.of(plan);
		}

		@Override
		public AiPopulation.Begun start(int total, int wave, int windowMin, int pause, int now, String by)
		{
			if (breaks.equals("before"))
			{
				throw new IllegalStateException("broken off before the plan");
			}
			if (plan != null)
			{
				return null;
			}
			lastStart = total + " " + wave + " " + windowMin + " " + pause + " " + now;
			final AiDynamic.Build build = AiDynamic.within(total, wave, windowMin, pause, now, clock, 0, new Random(7));
			if (build.plan() == null)
			{
				return new AiPopulation.Begun(-1, false);
			}
			plan = build.plan();
			final boolean written = plan.save(AiDynamic.FILE);
			starts++;
			if (breaks.equals("after"))
			{
				throw new IllegalStateException("broken off after the plan");
			}
			return new AiPopulation.Begun(plan.startMs, written);
		}

		@Override
		public AiPopulation.Stop stop(long startMs, String by)
		{
			if (between != null)
			{
				between.run();
				between = null;
			}
			final AiPopulation.Stop stop = AiPopulation.stopPlan(plan, startMs); // As AiBotManager.dynamicStop.
			if (stop == AiPopulation.Stop.DONE)
			{
				plan = null;
				stops++;
			}
			return stop;
		}

		/** //aibot dynamic stop of a GM. */
		void gmStop()
		{
			plan = null;
			AiDynamic.remove(AiDynamic.FILE);
		}

		/** A GM's plan. */
		void gm()
		{
			plan = AiDynamic.build(40, 5, 3, 10, 2, clock + 5, 0, new Random(3)).plan();
			plan.save(AiDynamic.FILE);
		}

		/** The bots due by the clock come. */
		void create()
		{
			while ((plan != null) && (plan.takeOne(clock, 31) >= 0))
			{
				bots++;
				if (plan.done())
				{
					plan = null;
					AiDynamic.remove(AiDynamic.FILE);
				}
			}
		}

		void boot()
		{
			plan = AiDynamic.load(AiDynamic.FILE, clock);
			AiPopulation.load();
		}

		void restart()
		{
			boot();
			AiPopulation.ready();
		}
	}

	static World world;
	static final java.util.logging.Logger LOG = java.util.logging.Logger.getLogger(AiDynamic.class.getName());

	static void clear() throws Exception
	{
		if (Files.exists(DIR))
		{
			try (var files = Files.list(DIR))
			{
				for (Path f : files.toList())
				{
					Files.delete(f);
				}
			}
		}
		Files.createDirectories(DIR);
	}

	/** An empty folder, a new world, the server started. */
	static World fresh() throws Exception
	{
		clear();
		world = new World();
		AiPopulation.SOURCE = world;
		world.restart();
		return world;
	}

	static void raw(String text) throws Exception
	{
		Files.writeString(AiPopulation.ORDER, text, StandardCharsets.UTF_8);
	}

	static void order(String id, Object bots, Object first, Object wave, Object pause) throws Exception
	{
		raw("{\"format\": 1, \"id\": \"" + id + "\", \"bots\": " + bots + ", \"first\": " + first + ", \"wave\": " + wave + ", \"pause\": " + pause + "}");
	}

	static void order(String id) throws Exception
	{
		order(id, 60, 15, 4, 7);
	}

	static void cancel(String id) throws Exception
	{
		order(id, 0, 0, 0, 0);
	}

	static String text() throws Exception
	{
		return Files.exists(AiPopulation.FILE) ? Files.readString(AiPopulation.FILE, StandardCharsets.UTF_8) : "";
	}

	static Object state() throws Exception
	{
		return AiData.parseJson(text());
	}

	/** @return the state in short: seen / id of waiting / id:why of refused / by of the plan / id of ours */
	static String brief() throws Exception
	{
		final Object s = state();
		final Object r = AiData.get(s, "refused");
		return AiData.getString(s, "seen", "-") + "/" + AiData.getString(AiData.get(s, "waiting"), "id", "-") + "/" + (r == null ? "-" : AiData.getString(r, "id", "?") + ":" + AiData.getString(r, "why", "?")) + "/" + AiData.getString(AiData.get(s, "plan"), "by", "-") + "/" + AiData.getString(AiData.get(s, "ours"), "id", "-");
	}

	static void is(String want, String what) throws Exception
	{
		final String got = brief();
		check(want.equals(got), what + " [" + got + "]" + (want.equals(got) ? "" : " expected " + want));
	}

	public static void main(String[] args)
	{
		try
		{
			final Path table = Path.of(args[1]);
			if (args[2].equals("table"))
			{
				Files.writeString(table, table().replace("\n", "\r\n"), StandardCharsets.US_ASCII);
				System.out.println("written: " + table);
				System.exit(0);
			}
			AiPopulation.CLOCK = () -> ticks;
			LOG.addHandler(new java.util.logging.Handler()
			{
				@Override
				public void publish(java.util.logging.LogRecord line)
				{
					notRemoved += line.getMessage().contains("cannot remove") ? 1 : 0;
				}

				@Override
				public void flush()
				{
				}

				@Override
				public void close()
				{
				}
			});
			letters();
			states();
			numbers();
			broken();
			live();
			breaks();
			stops();
			busy();
			again();
			lying();
			between();
			gmLies();
			known();
			unwritten();
			if (args[2].equals("states"))
			{
				System.exit(bad == 0 ? 0 : 1);
			}
			tableCheck(table);
			paces();
			downtime();
			wiring(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			check(false, "the harness ran to the end: " + t);
		}
		System.exit(bad == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- population.json

	static void letters() throws Exception
	{
		System.out.println("--- population.json letter by letter");
		clear();
		world = new World();
		AiPopulation.SOURCE = world;
		world.boot();
		AiPopulation.tick();
		check(!Files.exists(AiPopulation.FILE) && !world.counted, "before ready() of a first start: no file, the bots are not counted");
		AiPopulation.ready();
		final String head = "{\"format\":1,\"started\":" + STARTED + ",\"adds\":true,";
		check(text().equals(head + "\"seen\":null,\"waiting\":null,\"refused\":null,\"bots\":0,\"plan\":null,\"ours\":null}"), "an empty world: " + text());
		order("20261229T101500Z-4f2a");
		AiPopulation.tick();
		check(text().equals(head + "\"seen\":\"20261229T101500Z-4f2a\",\"waiting\":{\"id\":\"20261229T101500Z-4f2a\",\"bots\":60,\"first\":15,\"wave\":4,\"pause\":7,\"minutes\":119},\"refused\":null,\"bots\":0,\"plan\":null,\"ours\":null}"), "a taken order: " + text());
		AiPopulation.onLogin(false);
		check(text().equals(head + "\"seen\":\"20261229T101500Z-4f2a\",\"waiting\":null,\"refused\":null,\"bots\":0,\"plan\":{\"by\":\"order\",\"created\":0,\"all\":60,\"end\":" + world.plan.endMs() + "},\"ours\":{\"id\":\"20261229T101500Z-4f2a\",\"startMs\":" + T0 + "}}"), "a begun plan: " + text());
		world.create();
		order("few-1", 15, 15, 4, 7);
		AiPopulation.tick();
		check(text().contains("\"refused\":{\"id\":\"few-1\",\"why\":\"bots\"}") && text().contains("\"by\":\"order\"") && (world.bots >= 15), "a refused order: " + text());
		final FileTime old = FileTime.fromMillis(1_000_000_000_000L);
		Files.setLastModifiedTime(AiPopulation.FILE, old);
		for (int i = 0; i < 20; i++)
		{
			AiPopulation.tick();
		}
		check(Files.getLastModifiedTime(AiPopulation.FILE).equals(old), "20 ticks without a change: the file is not written");
		world.clock += AiDynamic.HOUR_MS;
		world.create();
		AiPopulation.tick();
		check(!Files.getLastModifiedTime(AiPopulation.FILE).equals(old) && text().contains("\"bots\":" + world.bots + ",") && text().contains("\"created\":" + world.bots + ","), "bots came: written again, " + world.bots + " bots");
		Files.delete(AiPopulation.FILE);
		AiPopulation.tick();
		check(Files.exists(AiPopulation.FILE), "the file is gone: written again");
		check(!Files.exists(DIR.resolve("population.json.tmp")), "no .tmp is left");
		final byte[] orderBytes = Files.readAllBytes(AiPopulation.ORDER);
		world.restart();
		check(java.util.Arrays.equals(orderBytes, Files.readAllBytes(AiPopulation.ORDER)), "the order file is never changed");
		fresh();
		world.bots = 20;
		order("more-1");
		world.breaks = "before";
		AiPopulation.tick();
		check(text().contains("\"waiting\":{\"id\":\"more-1\",\"bots\":60,\"first\":15,\"wave\":4,\"pause\":7,\"minutes\":63,\"there\":20},"), "an order over 20 bots, not begun yet: " + text());
		world.breaks = "";
		AiPopulation.tick();
		check(text().equals(head + "\"seen\":\"more-1\",\"waiting\":null,\"refused\":null,\"bots\":20,\"plan\":{\"by\":\"order\",\"created\":0,\"all\":40,\"end\":" + world.plan.endMs() + "},\"ours\":{\"id\":\"more-1\",\"startMs\":" + T0 + ",\"there\":20}}"), "...begun: " + text());
	}

	/** @return the bots that were there when the plan of an order began, as told */
	static int there() throws Exception
	{
		return AiData.getInt(AiData.get(state(), "ours"), "there");
	}

	// ---------------------------------------------------------------- every order in every state

	static void states() throws Exception
	{
		System.out.println("--- an order and a cancel in every state of the world");
		fresh();
		order("a");
		AiPopulation.tick();
		is("a/a/-/-/-", "empty world, an order: it waits");
		check(world.starts == 0, "...and nothing begins without a live player");
		order("b", 30, 5, 2, 15);
		AiPopulation.tick();
		is("b/b/-/-/-", "waiting, a new order: it replaces the old one");
		check(AiData.getInt(AiData.get(state(), "waiting"), "minutes") == 240, "...with its own numbers (240 min)");
		cancel("c");
		AiPopulation.tick();
		is("c/-/-/-/-", "waiting, a cancel: nothing waits");
		world.live = 1;
		AiPopulation.tick();
		check(world.starts == 0, "...and a live player begins nothing");

		fresh();
		cancel("c");
		AiPopulation.tick();
		is("c/-/-/-/-", "empty world, a cancel: only seen");

		for (int more : new int[]
		{
			0,
			1
		})
		{
			fresh();
			world.bots = 60 + more;
			order("a");
			AiPopulation.tick();
			is("a/-/a:bots/-/-", world.bots + " bots in the world, an order for 60: refused - bots");
			cancel("c");
			AiPopulation.tick();
			is("c/-/-/-/-", "...a cancel: only seen, the refusal is gone");
			check(world.starts == 0, "...nothing begins");
		}
		fresh();
		world.bots = 3;
		order("a");
		AiPopulation.tick();
		is("a/-/-/order/a", "3 bots in the world, an order for 60: the missing ones come at once, without a live player");
		check(world.lastStart.equals("42 4 112 7 15") && (there() == 3), "...57 of them: rest, wave, window, pause, now: " + world.lastStart);
		world.clock += 1000L * AiDynamic.HOUR_MS;
		world.create();
		check((world.plan == null) && (world.bots == 60), "...60 in all then: " + world.bots);
		order("b", 61, 50, 4, 7);
		AiPopulation.tick();
		check(world.lastStart.equals("1 4 0 7 0"), "...one more: a wave of one bot: " + world.lastStart);
		cancel("c");
		AiPopulation.tick();
		is("c/-/-/-/b", "...a cancel stops it");

		fresh();
		world.gm();
		order("a");
		AiPopulation.tick();
		is("a/-/a:gm/gm/-", "a GM's plan, an order: refused - gm");
		cancel("c");
		AiPopulation.tick();
		is("c/-/c:gm/gm/-", "a GM's plan, a cancel: refused - gm");
		check((world.plan != null) && (world.stops == 0) && Files.exists(AiDynamic.FILE), "...and the plan of the GM goes on");

		fresh();
		world.live = 1;
		order("a");
		AiPopulation.tick();
		is("a/-/-/order/a", "a live player is in the world already: an order begins on the tick");
		check(world.lastStart.equals("45 4 119 7 15"), "...rest, wave, window, pause, now: " + world.lastStart);
		world.create();
		final int had = world.bots;
		order("few", had, 15, 4, 7);
		AiPopulation.tick();
		is("few/-/few:bots/order/a", "our plan, an order for the " + had + " bots that are there: refused - bots");
		check((world.stops == 0) && (world.plan != null), "...the plan goes on");
		world.live = 0;
		order("b", 100, 10, 6, 5);
		AiPopulation.tick();
		is("b/-/-/order/b", "our plan, an order for 100: it takes the place of the plan, without a live player too");
		check((world.stops == 1) && (world.starts == 2) && (world.plan.all() == (100 - had)) && (world.plan.now == 10) && (there() == had) && (lies() == world.plan.startMs), "...a plan of the missing " + world.plan.all() + ", its file on the disk");
		world.clock += 1000L * AiDynamic.HOUR_MS;
		world.create();
		check((world.plan == null) && (world.bots == 100), "...100 in all then: " + world.bots);
		order("b2", 130, 10, 6, 5);
		AiPopulation.tick();
		cancel("c");
		AiPopulation.tick();
		is("c/-/-/-/b2", "our plan, a cancel: stopped");
		check((world.stops == 2) && !Files.exists(AiDynamic.FILE), "...and dynamic.json is gone");
		world.gm();
		cancel("d");
		AiPopulation.tick();
		is("d/-/d:gm/gm/b2", "after our plan a GM's one: a cancel is refused - gm");
		order("e", 500, 10, 6, 5);
		AiPopulation.tick();
		is("e/-/e:gm/gm/b2", "...more bots too");
		check((world.stops == 2) && (world.starts == 3), "...his plan goes on");

		// The same id is never taken again.
		fresh();
		world.live = 1;
		order("a");
		AiPopulation.tick();
		world.create();
		world.gmStop();
		world.bots = 0; // a wipe
		AiPopulation.tick();
		check((world.starts == 1) && (world.plan == null), "after a wipe the same id begins nothing");
		order("a", 10, 1, 1, 1);
		AiPopulation.tick();
		world.restart();
		check((world.starts == 1) && (world.plan == null), "...nor with other numbers, nor after a restart");
		order("a2");
		AiPopulation.tick();
		check(world.starts == 2, "...a new id does");

		fresh();
		world.bots = 60;
		order("a");
		AiPopulation.tick();
		world.bots = 0;
		world.live = 1;
		AiPopulation.tick();
		world.restart();
		is("a/-/a:bots/-/-", "a refused order is not taken later, when the world is empty");
		check(world.starts == 0, "...nothing begins");

		// A GM or his bots come while an order waits.
		fresh();
		order("a");
		AiPopulation.tick();
		world.bots = 60;
		AiPopulation.tick();
		is("a/-/a:bots/-/-", "all its bots come while an order waits: it is over - bots");
		fresh();
		order("a");
		AiPopulation.tick();
		world.bots = 1;
		AiPopulation.tick();
		is("a/-/-/order/a", "a bot comes while an order waits: the missing ones begin");
		check((world.plan.all() == 59) && (there() == 1), "...59 of them");
		fresh();
		order("a");
		AiPopulation.tick();
		world.gm();
		AiPopulation.tick();
		is("a/-/a:gm/gm/-", "a GM's plan while an order waits: it is over - gm");
	}

	// ---------------------------------------------------------------- the numbers

	static void numbers() throws Exception
	{
		System.out.println("--- the bounds of the numbers");
		final Object[][] rows =
		{
			// bots, first, wave, pause, taken
			{1, 0, 1, 1, true},
			{500, 50, 20, 60, true},
			{500, 0, 1, 60, true},
			{0, -1, 0, 0, true},
			{0, "\"x\"", 99, 99, true},
			{-1, 15, 4, 7, false},
			{501, 15, 4, 7, false},
			{60, -1, 4, 7, false},
			{60, 51, 4, 7, false},
			{60, 15, 0, 7, false},
			{60, 15, -1, 7, false},
			{60, 15, 21, 7, false},
			{60, 15, 4, 0, false},
			{60, 15, 4, -1, false},
			{60, 15, 4, 61, false},
			{"\"60\"", 15, 4, 7, false},
			{"null", 15, 4, 7, false},
			{60.5, 15, 4, 7, false},
			{60, "true", 4, 7, false},
			{60, 15, "[]", 7, false},
			{60, 15, 4, 7.5, false},
			{"1e99", 15, 4, 7, false},
		};
		for (Object[] r : rows)
		{
			fresh();
			world.live = (boolean) r[4] ? 1 : 0; // Without a player: the order itself is refused, not its plan.
			order("n", r[0], r[1], r[2], r[3]);
			AiPopulation.tick();
			final String what = "bots " + r[0] + ", first " + r[1] + ", wave " + r[2] + ", pause " + r[3];
			if (!(boolean) r[4])
			{
				is("n/-/n:numbers/-/-", what + ": refused - numbers");
			}
			else if (r[0].equals(0))
			{
				is("n/-/-/-/-", what + ": a cancel, the other numbers are not read");
			}
			else
			{
				is("n/-/-/order/n", what + ": taken and begun");
				check((world.plan.all() == (int) r[0]) && (world.plan.now == Math.min((int) r[1], (int) r[0] - 1)), "...a plan of " + world.plan.all() + " bots, " + world.plan.now + " at once");
			}
		}
		fresh();
		raw("{\"format\": 1, \"id\": \"n\", \"bots\": 60, \"first\": 15, \"wave\": 4}");
		AiPopulation.tick();
		is("n/-/n:numbers/-/-", "no pause at all: refused - numbers");
		final AiPopulation.Order one = new AiPopulation.Order("n", 10, 50, 4, 7, 0);
		check((one.now() == 9) && (one.rest() == 1) && (AiPopulation.minutes(1, 4, 7) == 0), "first above the bots: all but one at once, one wave of one bot, 0 minutes");
		final AiPopulation.Order over = one.over(7);
		check((over.now() == 2) && (over.rest() == 1) && (over.bots() == 10) && one.over(9).equals(one.over(12)) && (one.over(12).rest() == 1) && (one.over(12).now() == 0), "...over 7 bots: 2 at once, one later; over 9 and more: one bot");
	}

	// ---------------------------------------------------------------- files that are no order and no state

	static void broken() throws Exception
	{
		System.out.println("--- broken files");
		final String[][] orders =
		{
			{"", "-/-/:format/-/-"},
			{"{\"format\": 1, \"id\": \"a\", ", "-/-/:format/-/-"},
			{"[1]", "-/-/:format/-/-"},
			{"{\"format\": 1, \"bots\": 0}", "-/-/:format/-/-"},
			{"{\"format\": 1, \"id\": \"a b\", \"bots\": 0}", "-/-/:format/-/-"},
			{"{\"format\": 1, \"id\": \"" + "x".repeat(41) + "\", \"bots\": 0}", "-/-/:format/-/-"},
			{"{\"format\": 1, \"id\": 5, \"bots\": 0}", "-/-/:format/-/-"},
			{"{\"format\": 2, \"id\": \"a\", \"bots\": 0}", "a/-/a:format/-/-"},
			{"{\"id\": \"a\", \"bots\": 0}", "a/-/a:format/-/-"},
			{"{\"format\": \"1\", \"id\": \"a\", \"bots\": 0}", "a/-/a:format/-/-"},
		};
		for (String[] o : orders)
		{
			fresh();
			raw(o[0]);
			AiPopulation.tick();
			is(o[1], "the order '" + (o[0].length() > 50 ? o[0].substring(0, 50) + "..." : o[0]) + "': refused - format");
			final FileTime old = FileTime.fromMillis(1_000_000_000_000L);
			Files.setLastModifiedTime(AiPopulation.FILE, old);
			AiPopulation.tick();
			check(Files.getLastModifiedTime(AiPopulation.FILE).equals(old), "...once");
		}
		fresh();
		raw("{\"format\": 1, \"id\": \"" + "x".repeat(40) + "\", \"bots\": 0}");
		AiPopulation.tick();
		is("x".repeat(40) + "/-/-/-/-", "an id of 40 signs is taken");
		// An order a broken one does not touch.
		fresh();
		order("a");
		AiPopulation.tick();
		raw("{");
		AiPopulation.tick();
		is("a/a/:format/-/-", "a broken order over a waiting one: the waiting one stays");
		order("b", 0, 0, 0, 0);
		AiPopulation.tick();
		is("b/-/-/-/-", "...and the next good one is taken");
		// Cannot be read now: again on the next tick.
		fresh();
		Files.createDirectory(AiPopulation.ORDER);
		AiPopulation.tick();
		is("-/-/-/-/-", "the order cannot be read: no refusal");
		Files.delete(AiPopulation.ORDER);
		order("a");
		AiPopulation.tick();
		is("a/a/-/-/-", "...taken on a later tick");
		// A state of its own that is broken: the order on the disk may have been carried out already.
		for (String s : new String[]
		{
			"{\"format\":1,\"seen\":",
			"",
			"{\"format\":2,\"seen\":\"z\"}",
			"{\"format\":1,\"seen\":\"z\",\"waiting\":{\"id\":\"z\",\"bots\":0}}"
		})
		{
			fresh();
			world.live = 1;
			order("a");
			Files.writeString(AiPopulation.FILE, s);
			world.restart();
			AiPopulation.tick();
			is("a/-/-/-/-", "population.json is '" + s + "': begun anew, the order on the disk is not taken");
			check(world.starts == 0, "...nothing begins");
		}
	}

	// ---------------------------------------------------------------- only with a live player

	static void live() throws Exception
	{
		System.out.println("--- only with a live player");
		fresh();
		order("a");
		for (int i = 0; i < 100; i++)
		{
			AiPopulation.tick();
			AiPopulation.onLogin(true);
		}
		check(world.starts == 0, "100 ticks and 100 logins of bots: nothing begins");
		AiPopulation.onLogin(false);
		check((world.starts == 1) && (world.live == 0), "the login of a live player begins the plan at once");
		AiPopulation.onLogin(false);
		AiPopulation.tick();
		check(world.starts == 1, "...the second player begins no second one");
		fresh();
		AiPopulation.tick();
		order("a");
		AiPopulation.onLogin(false);
		check(world.starts == 1, "an order written just before the login is taken by the login itself");
		// Before ready().
		fresh();
		order("a");
		AiPopulation.tick();
		world.bots = 0;
		world.live = 1;
		world.counted = false;
		world.boot();
		AiPopulation.tick();
		AiPopulation.onLogin(false);
		check((world.starts == 0) && !world.counted, "before ready(): no plan, no count, though a player is here");
		order("b");
		AiPopulation.tick();
		is("a/a/-/-/-", "...a new order waits for ready()");
		AiPopulation.ready();
		is("b/-/-/order/b", "ready(): the new order is taken and begun");
	}

	// ---------------------------------------------------------------- broken off between the plan and the state

	static void breaks() throws Exception
	{
		System.out.println("--- broken off between \"the plan is written\" and \"waiting is gone\"");
		// 1. The start throws before the plan.
		fresh();
		order("a");
		AiPopulation.tick();
		world.live = 1;
		world.breaks = "before";
		AiPopulation.tick();
		is("a/a/-/-/-", "the start breaks before the plan: the order waits on");
		world.breaks = "";
		AiPopulation.tick();
		check(world.starts == 1, "...the next tick begins it, once");
		// 2. The start throws after the plan.
		fresh();
		order("a");
		AiPopulation.tick();
		world.live = 1;
		world.breaks = "after";
		AiPopulation.tick();
		AiPopulation.tick();
		is("a/-/-/order/a", "the start breaks after the plan: the plan is known as ours");
		check(world.starts == 1, "...no second plan");
		// 3. The server is killed after dynamic.json, before population.json: the old state on the disk.
		for (int created : new int[]
		{
			0,
			1
		})
		{
			fresh();
			order("a");
			AiPopulation.tick();
			final String before = text();
			AiPopulation.onLogin(false);
			if (created > 0)
			{
				world.create();
				world.plan.save(AiDynamic.FILE);
			}
			Files.writeString(AiPopulation.FILE, before);
			world.live = 1;
			world.boot();
			is("a/-/-/order/a", "killed between the two files, " + world.bots + " bots there: at the start waiting is gone, the plan is ours");
			AiPopulation.ready();
			AiPopulation.tick();
			AiPopulation.onLogin(false);
			check(world.starts == 1, "...no second plan");
			cancel("c");
			AiPopulation.tick();
			is("c/-/-/-/a", "...and it can be stopped");
		}
		// 3a. The same over bots: the plan is known by the number that was there.
		fresh();
		world.bots = 20;
		order("a");
		world.breaks = "before";
		AiPopulation.tick();
		final String more = text();
		world.breaks = "";
		AiPopulation.tick();
		world.create();
		world.plan.save(AiDynamic.FILE);
		Files.writeString(AiPopulation.FILE, more);
		world.boot();
		is("a/-/-/order/a", "killed between the two files over 20 bots: the plan is ours");
		check(there() == 20, "...and the 20 are known");
		AiPopulation.ready();
		AiPopulation.tick();
		check((world.starts == 1) && (world.bots > 20), "...no second plan, " + world.bots + " bots");
		world.restart();
		check((there() == 20) && brief().equals("a/-/-/order/a"), "...one more restart: still known [" + brief() + "]");
		// 3b. A bot came while the order waited: the disk knows of it before the plan.
		fresh();
		order("a");
		AiPopulation.tick();
		world.bots = 1;
		world.breaks = "after";
		AiPopulation.tick();
		AiPopulation.tick();
		is("a/-/-/order/a", "a bot came, then the start breaks after the plan: ours");
		check((world.starts == 1) && (there() == 1), "...no second plan");
		// 4. Killed so, and the player cancels while the world sleeps.
		fresh();
		order("a");
		AiPopulation.tick();
		final String before = text();
		AiPopulation.onLogin(false);
		Files.writeString(AiPopulation.FILE, before);
		cancel("c");
		world.boot();
		check((world.plan == null) && !Files.exists(AiDynamic.FILE), "killed between the two files and cancelled asleep: the plan is stopped in load()");
		// 5. population.json cannot be written.
		fresh();
		order("a");
		Files.delete(AiPopulation.FILE);
		Files.createDirectories(AiPopulation.FILE.resolve("x"));
		world.live = 1;
		AiPopulation.tick();
		check(world.starts == 0, "population.json cannot be written: no plan begins");
		Files.delete(AiPopulation.FILE.resolve("x"));
		Files.delete(AiPopulation.FILE);
		AiPopulation.tick();
		check(world.starts == 1, "...it begins when it can");
		// 6. The state after the start was never written, the plan is through.
		fresh();
		order("a");
		AiPopulation.tick();
		final String stale = text();
		AiPopulation.onLogin(false);
		world.clock += 1000L * AiDynamic.HOUR_MS;
		world.create();
		check((world.plan == null) && (world.bots == 60), "the plan is through: 60 bots");
		Files.writeString(AiPopulation.FILE, stale);
		world.live = 1;
		world.restart();
		AiPopulation.tick();
		check(world.starts == 1, "...with the stale state of a waiting order on the disk no second plan begins");
		// 7. A GM was first in the same moment.
		fresh();
		order("a");
		AiPopulation.tick();
		final World gm = world;
		AiPopulation.SOURCE = new AiPopulation.Source()
		{
			int asked;

			@Override
			public int live()
			{
				return 1;
			}

			@Override
			public int bots()
			{
				return 0;
			}

			@Override
			public AiPopulation.Plan plan()
			{
				return asked == 0 ? null : gm.plan();
			}

			@Override
			public AiPopulation.Begun start(int total, int wave, int windowMin, int pause, int now, String by)
			{
				asked++;
				gm.gm();
				return null;
			}

			@Override
			public AiPopulation.Stop stop(long startMs, String by)
			{
				gm.stops++;
				return AiPopulation.Stop.DONE;
			}
		};
		AiPopulation.tick();
		AiPopulation.tick();
		is("a/-/a:gm/gm/-", "a GM's plan came first in the same moment: refused - gm");
	}

	// ---------------------------------------------------------------- the stop

	static void stops() throws Exception
	{
		System.out.println("--- the stop of a living and of a sleeping world");
		fresh();
		order("a");
		AiPopulation.onLogin(false);
		world.create();
		final int came = world.bots;
		cancel("c");
		AiPopulation.tick();
		check((world.plan == null) && (world.stops == 1) && (world.bots == came) && (came >= 15), "living: stopped after " + came + " bots, they stay");
		order("d");
		AiPopulation.tick();
		is("d/-/-/order/d", "...the same order again: the missing ones come after all");
		check((world.plan.all() == (60 - came)) && (there() == came), "..." + world.plan.all() + " of them");
		world.clock += 1000L * AiDynamic.HOUR_MS;
		world.create();
		check((world.plan == null) && (world.bots == 60), "...60 in all then: " + world.bots);

		fresh();
		order("a");
		AiPopulation.onLogin(false);
		world.create();
		world.plan.save(AiDynamic.FILE);
		cancel("c");
		world.counted = false;
		world.boot();
		is("c/-/-/-/a", "asleep: stopped in load()");
		check((world.stops == 1) && (world.plan == null) && !Files.exists(AiDynamic.FILE) && !world.counted, "...before ready(), before any tick of the plan");
		check(AiData.getInt(state(), "bots") == 0, "...the bots are told as the file had them until ready()");
		AiPopulation.ready();
		check(AiData.getInt(state(), "bots") == world.bots, "...then counted: " + world.bots);

		fresh();
		world.gm();
		cancel("c");
		world.restart();
		is("c/-/c:gm/gm/-", "asleep, a GM's plan: refused - gm");
		check((world.stops == 0) && (world.plan != null), "...it goes on");

		fresh();
		order("a");
		AiPopulation.tick();
		cancel("c");
		world.restart();
		world.live = 1;
		AiPopulation.tick();
		check(world.starts == 0, "asleep, a waiting order is cancelled: nothing begins");

		fresh();
		order("a");
		AiPopulation.onLogin(false);
		world.restart();
		is("a/-/-/order/a", "a restart in the middle: the plan goes on and is still ours");
	}

	// ---------------------------------------------------------------- a file that is busy

	/** Another program has the file open and lets nobody read ({@code read}) or remove it. */
	static FileChannel hold(Path file, boolean read) throws Exception
	{
		return FileChannel.open(file, java.util.Set.<OpenOption> of(StandardOpenOption.READ, read ? ExtendedOpenOption.NOSHARE_READ : ExtendedOpenOption.NOSHARE_DELETE));
	}

	static void busy() throws Exception
	{
		System.out.println("--- population.json cannot be read at the start: nothing is lost");
		fresh();
		order("a");
		AiPopulation.tick();
		String before = text();
		world.live = 1;
		try (FileChannel busy = hold(AiPopulation.FILE, true))
		{
			world.restart();
			AiPopulation.tick();
			AiPopulation.onLogin(false);
			check((world.starts == 0) && !Files.exists(DIR.resolve("population.json.tmp")), "an order waits, the state is busy: nothing begins, nothing is written");
		}
		check(text().equals(before), "...the file is as it was");
		AiPopulation.tick();
		is("a/-/-/order/a", "...read on the next tick: the waiting order begins");
		check(world.starts == 1, "...once");

		fresh();
		order("a");
		AiPopulation.onLogin(false);
		cancel("c");
		before = text();
		try (FileChannel busy = hold(AiPopulation.FILE, true))
		{
			world.restart();
			check((world.plan != null) && (world.stops == 0), "a stop ordered asleep, the state is busy: the plan is not stopped yet");
		}
		check(text().equals(before), "...the stop is not marked as seen");
		AiPopulation.tick();
		is("c/-/-/-/a", "...the next tick stops it");
		check((world.stops == 1) && !Files.exists(AiDynamic.FILE), "...with its file");

		fresh();
		order("a");
		AiPopulation.onLogin(false);
		world.live = 1;
		order("b");
		try (FileChannel busy = hold(AiPopulation.FILE, true))
		{
			world.restart();
		}
		AiPopulation.tick();
		is("b/-/-/order/b", "our plan, the state is busy: afterwards it is still ours, the new order takes its place then");
		check((world.stops == 1) && (world.starts == 2), "...once");

		System.out.println("--- a broken population.json");
		fresh();
		world.gm();
		cancel("c");
		Files.writeString(AiPopulation.FILE, "{");
		world.restart();
		is("c/-/c:gm/gm/-", "a stop beside it is looked at, not marked as seen: refused - gm");
		fresh();
		cancel("c");
		Files.writeString(AiPopulation.FILE, "{");
		world.restart();
		is("c/-/-/-/-", "...with no plan it is taken");
		fresh();
		world.live = 1;
		order("a");
		Files.writeString(AiPopulation.FILE, "{");
		try (FileChannel busy = hold(AiPopulation.ORDER, true))
		{
			world.restart();
			AiPopulation.tick();
			check(text().equals("{"), "...and the order file is busy: not begun anew yet");
		}
		AiPopulation.tick();
		is("a/-/-/-/-", "...then the order on the disk is known and not taken");
		check(world.starts == 0, "...nothing begins");
		fresh();
		Files.write(AiPopulation.FILE, new byte[]
		{
			(byte) 0xFF,
			(byte) 0xFE,
			0
		});
		world.restart();
		is("-/-/-/-/-", "bytes that are no text are a broken file, not a busy one: begun anew");

		System.out.println("--- dynamic.json cannot be removed: the plan is not stopped");
		fresh();
		order("a");
		AiPopulation.onLogin(false);
		cancel("c");
		try (FileChannel busy = hold(AiDynamic.FILE, false))
		{
			AiPopulation.tick();
			AiPopulation.tick();
			is("a/-/-/order/a", "the stop is not seen, the plan goes on");
			check((world.plan != null) && (world.stops == 0) && Files.exists(AiDynamic.FILE), "...and its file is there");
		}
		ticks += AiPopulation.STOP_AGAIN_MS;
		AiPopulation.tick();
		is("c/-/-/-/a", "...stopped on a later tick");
		check((world.stops == 1) && !Files.exists(AiDynamic.FILE), "...once, with its file");
		world.restart();
		check(world.plan == null, "...and a restart does not bring it back");
		fresh();
		order("a");
		AiPopulation.onLogin(false);
		cancel("c");
		try (FileChannel busy = hold(AiDynamic.FILE, false))
		{
			AiPopulation.tick();
		}
		world.boot();
		is("c/-/-/-/a", "the server went down before the second try: stopped in load()");
		check((world.plan == null) && !Files.exists(AiDynamic.FILE), "...with its file");
		fresh();
		order("a");
		AiPopulation.onLogin(false);
		world.live = 1;
		order("b", 100, 10, 6, 5);
		try (FileChannel busy = hold(AiDynamic.FILE, false))
		{
			AiPopulation.tick();
			AiPopulation.tick();
			is("a/-/-/order/a", "more bots, the plan cannot be stopped: the order is not seen, the old plan goes on");
			check((world.starts == 1) && (world.plan.all() == 60), "...the same one");
		}
		ticks += AiPopulation.STOP_AGAIN_MS;
		AiPopulation.tick();
		is("b/-/-/order/b", "...the new one a minute later");
		check((world.stops == 1) && (world.starts == 2) && (world.plan.all() == 100), "...with its own numbers");
		fresh();
		order("a");
		AiPopulation.onLogin(false);
		world.create();
		world.plan.save(AiDynamic.FILE);
		order("b", 100, 10, 6, 5);
		world.boot();
		is("a/-/-/order/a", "more bots ordered asleep: before ready() the old plan goes on");
		AiPopulation.ready();
		is("b/-/-/order/b", "...then the new one takes its place");
		check(world.live == 0, "...without a live player: bots are there");
		check(world.plan.all() == (100 - world.bots), "...over the " + world.bots + " bots that are there");
		fresh();
		order("a");
		AiPopulation.onLogin(false);
		order("b", 100, 10, 6, 5);
		AiPopulation.tick();
		is("b/b/-/-/a", "no bot of the old plan came yet and the player is gone: the new order waits for a live player");
		AiPopulation.onLogin(false);
		is("b/-/-/order/b", "...and begins with him");
	}

	/** Nobody can read, rename or remove the file: AiDynamic.load takes it for broken and it stays. */
	static FileChannel holdAll(Path file) throws Exception
	{
		return FileChannel.open(file, java.util.Set.<OpenOption> of(StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_READ, ExtendedOpenOption.NOSHARE_WRITE, ExtendedOpenOption.NOSHARE_DELETE));
	}

	static void again() throws Exception
	{
		System.out.println("--- a stop that fails is tried again once a minute");
		fresh();
		order("a");
		AiPopulation.onLogin(false);
		cancel("c");
		notRemoved = 0;
		try (FileChannel busy = hold(AiDynamic.FILE, false))
		{
			AiPopulation.tick();
			check(notRemoved == 1, "the first try at once");
			for (int i = 0; i < 11; i++)
			{
				ticks += 5000;
				AiPopulation.tick();
			}
			AiPopulation.onLogin(false);
			check(notRemoved == 1, "55 s of ticks and a login: no second one, one warning");
			ticks += 5000;
			AiPopulation.tick();
			check(notRemoved == 2, "60 s: the second one");
		}
		ticks += AiPopulation.STOP_AGAIN_MS - 1;
		AiPopulation.tick();
		is("a/-/-/order/a", "the file is free, the minute is not over: not yet");
		ticks++;
		AiPopulation.tick();
		is("c/-/-/-/a", "...now it is stopped");
	}

	/** Our plan or the one of a GM lies in dynamic.json, a stop {@code c} is ordered asleep, the file is busy at the start. */
	static void asleep(boolean gm) throws Exception
	{
		fresh();
		if (gm)
		{
			world.gm();
		}
		else
		{
			order("a");
			AiPopulation.onLogin(false);
			world.create();
			world.plan.save(AiDynamic.FILE);
		}
		cancel("c");
	}

	static void lying() throws Exception
	{
		System.out.println("--- dynamic.json is busy at the start: no plan runs, but the file is there");
		asleep(false);
		try (FileChannel busy = holdAll(AiDynamic.FILE))
		{
			world.restart();
			AiPopulation.tick();
			check((world.plan == null) && Files.exists(AiDynamic.FILE), "AiDynamic has no plan, the file stays");
			is("a/-/-/-/a", "the stop is not seen");
		}
		AiPopulation.tick();
		is("c/-/-/-/a", "the file is free: seen");
		check(!Files.exists(AiDynamic.FILE), "...and the plan of the order is gone");
		world.restart();
		check(world.plan == null, "...a restart brings nothing back");

		asleep(false);
		try (FileChannel busy = holdAll(AiDynamic.FILE))
		{
			world.restart();
		}
		notRemoved = 0;
		try (FileChannel busy = hold(AiDynamic.FILE, false))
		{
			AiPopulation.tick();
			ticks += 5000;
			AiPopulation.tick();
			is("a/-/-/-/a", "it can be read, not removed: the stop is not seen");
			check(notRemoved == 1, "...tried once a minute too");
		}
		ticks += AiPopulation.STOP_AGAIN_MS;
		AiPopulation.tick();
		check(brief().equals("c/-/-/-/a") && !Files.exists(AiDynamic.FILE), "...a minute later it is gone and seen");

		asleep(true);
		try (FileChannel busy = holdAll(AiDynamic.FILE))
		{
			world.restart();
		}
		AiPopulation.tick();
		is("c/-/c:gm/-/-", "a plan of a GM lies there: refused - gm");
		check(Files.exists(AiDynamic.FILE), "...the file stays");
		world.restart();
		check(world.plan != null, "...and the next start goes on with it");

		fresh();
		Files.writeString(AiDynamic.FILE, "{");
		cancel("c");
		AiPopulation.tick();
		is("c/-/-/-/-", "a broken dynamic.json is no plan: seen");
		check(Files.exists(AiDynamic.FILE), "...AiDynamic puts it aside at the next start, not this class");

		// An order that still waits on the disk while its plan lies in the file.
		fresh();
		order("a");
		AiPopulation.tick();
		final String before = text();
		AiPopulation.onLogin(false);
		Files.writeString(AiPopulation.FILE, before);
		cancel("c");
		try (FileChannel busy = holdAll(AiDynamic.FILE))
		{
			world.live = 1;
			world.restart();
			AiPopulation.tick();
			AiPopulation.onLogin(false);
			check((world.starts == 1) && (world.plan == null), "a cancel that cannot be carried out yet: the waiting order does not begin");
		}
		try (FileChannel busy = hold(AiDynamic.FILE, false))
		{
			AiPopulation.tick();
			AiPopulation.onLogin(false);
			check((world.starts == 1) && (world.plan == null), "...nor when the file can be read, but not removed");
		}
		ticks += AiPopulation.STOP_AGAIN_MS;
		AiPopulation.tick();
		check(brief().equals("c/-/-/-/-") && !Files.exists(AiDynamic.FILE) && (world.starts == 1), "...then it is cancelled, its plan is gone [" + brief() + "]");

		fresh();
		world.gm();
		world.plan = null;
		order("a");
		AiPopulation.tick();
		cancel("c");
		AiPopulation.tick();
		is("c/-/-/-/-", "an order waits beside a lying plan of a GM: cancelled");
		check(Files.exists(AiDynamic.FILE), "...the plan of the GM stays");
	}

	/** The start of the plan in dynamic.json, 0 - no file. */
	static long lies() throws Exception
	{
		return Files.exists(AiDynamic.FILE) ? (long) AiData.getDouble(AiData.parseJson(Files.readString(AiDynamic.FILE)), "startMs") : 0;
	}

	static void between() throws Exception
	{
		System.out.println("--- a GM comes between the look and the stop");
		fresh();
		order("a");
		AiPopulation.onLogin(false);
		cancel("c");
		world.between = () ->
		{
			world.gmStop();
			world.gm();
		};
		AiPopulation.tick();
		check((world.stops == 0) && (world.plan != null) && (world.plan.startMs == (T0 + 5)) && (lies() == (T0 + 5)), "he stopped our plan and began his: his plan and its file are not touched");
		is("a/-/-/gm/a", "...the stop is not seen yet");
		AiPopulation.tick();
		is("c/-/c:gm/gm/a", "...judged anew at the very next tick: refused - gm");
		check((world.stops == 0) && (lies() == (T0 + 5)), "...his plan goes on");

		fresh();
		order("a");
		AiPopulation.onLogin(false);
		order("b", 100, 10, 6, 5);
		world.between = () ->
		{
			world.gmStop();
			world.gm();
		};
		AiPopulation.tick();
		is("a/-/-/gm/a", "the same with an order for more bots: his plan is not touched, the order is not seen yet");
		AiPopulation.tick();
		check(brief().equals("b/-/b:gm/gm/a") && (world.stops == 0) && (world.starts == 1), "...then refused - gm [" + brief() + "]");

		fresh();
		order("a");
		AiPopulation.onLogin(false);
		world.create();
		final int had = world.bots;
		order("b", 100, 10, 6, 5);
		world.between = () -> world.bots++;
		AiPopulation.tick();
		check((there() == (had + 1)) && (world.plan.all() == (100 - had - 1)), "one more bot came just before the stop: it is counted, " + world.plan.all() + " are missing");
		order("d", had + 2, 10, 6, 5);
		world.between = () -> world.bots++;
		AiPopulation.tick();
		check((world.plan == null) && (world.starts == 2), "...the last one that was missing: nothing begins");
		AiPopulation.tick();
		is("d/-/d:bots/-/b", "...the order is over - bots");

		asleep(false);
		try (FileChannel busy = holdAll(AiDynamic.FILE))
		{
			world.restart();
		}
		world.between = () -> world.gm();
		AiPopulation.tick();
		check((world.stops == 0) && (world.plan != null) && (lies() == (T0 + 5)), "our plan lay in the file, he began his: his new file is not removed");
		AiPopulation.tick();
		is("c/-/c:gm/gm/a", "...then refused - gm");

		fresh();
		order("a");
		AiPopulation.onLogin(false);
		cancel("c");
		world.between = () -> world.gmStop();
		AiPopulation.tick();
		is("a/-/-/-/a", "our plan ended by itself: nothing was stopped, not seen yet");
		AiPopulation.tick();
		check(brief().equals("c/-/-/-/a") && (world.stops == 0), "...seen at the very next tick [" + brief() + "]");

		fresh();
		order("a");
		AiPopulation.onLogin(false);
		cancel("c");
		try (FileChannel busy = hold(AiDynamic.FILE, true))
		{
			AiPopulation.tick();
			check((world.plan != null) && (world.stops == 0) && brief().equals("a/-/-/order/a"), "the file of the running plan cannot be read: not stopped, not seen");
		}
		ticks += AiPopulation.STOP_AGAIN_MS;
		AiPopulation.tick();
		is("c/-/-/-/a", "...stopped a minute later");
	}

	static void gmLies() throws Exception
	{
		System.out.println("--- a plan of a GM lies in dynamic.json (busy at the start) while an order waits");
		fresh();
		world.gm();
		order("a");
		try (FileChannel busy = holdAll(AiDynamic.FILE))
		{
			world.restart();
			AiPopulation.tick();
			is("a/a/-/-/-", "no plan runs: the order waits");
			world.live = 1;
			AiPopulation.onLogin(false);
			AiPopulation.tick();
			check((world.starts == 0) && brief().equals("a/a/-/-/-"), "a player comes, the file cannot be read: nothing begins, the order waits on [" + brief() + "]");
		}
		AiPopulation.tick();
		is("a/-/a:gm/-/-", "the file is free: refused - gm");
		check((world.starts == 0) && (lies() == (T0 + 5)), "...the file is not written over");
		world.restart();
		is("a/-/a:gm/gm/-", "...the next start goes on with his plan");

		// The plan of the order itself lies there: begun, broken off, no bot came.
		fresh();
		order("a");
		AiPopulation.tick();
		final String before = text();
		AiPopulation.onLogin(false);
		Files.writeString(AiPopulation.FILE, before);
		try (FileChannel busy = holdAll(AiDynamic.FILE))
		{
			world.restart();
		}
		world.clock += 1000;
		world.live = 1;
		AiPopulation.tick();
		check((world.starts == 2) && (lies() == (T0 + 1000)) && brief().equals("a/-/-/order/a"), "the plan of the waiting order itself lies there: it begins anew over it [" + brief() + "]");

		// The file of the running plan was never written, an older plan of a GM lies there.
		beginUnwritten();
		Files.delete(DIR.resolve("dynamic.json.tmp"));
		AiDynamic.build(40, 5, 3, 10, 2, T0 - 1000, 0, new Random(3)).plan().save(AiDynamic.FILE);
		cancel("c");
		AiPopulation.tick();
		check((world.plan == null) && (world.stops == 1) && brief().equals("c/-/-/-/a") && !told(), "our plan is not on the disk: stopped [" + brief() + "]");
		check(lies() == (T0 - 1000), "...the older plan of a GM in the file stays");
	}

	/** Our plan runs, then the state is {@code broken} and the server starts anew. @param stop a stop is ordered asleep */
	static void breakState(String broken, boolean stop) throws Exception
	{
		if (stop)
		{
			cancel("c");
		}
		Files.writeString(AiPopulation.FILE, broken);
		world.restart();
	}

	static void known() throws Exception
	{
		System.out.println("--- a broken population.json beside a plan of an order");
		fresh();
		order("a");
		AiPopulation.onLogin(false);
		breakState(text().replace("\"format\":1,", "\"format\":2,"), true);
		is("c/-/-/-/a", "the text has the start of the plan yet: the stop works");
		check((world.stops == 1) && !Files.exists(AiDynamic.FILE), "...with the file");

		fresh();
		order("a");
		AiPopulation.onLogin(false);
		breakState(text().replace("\"format\":1,", "\"format\":2,").replace("\"startMs\":" + T0, "\"startMs\":" + (T0 - 1)), true);
		is("c/-/c:gm/gm/a", "the text has the start of another plan: refused - gm");
		check((world.stops == 0) && (world.plan != null), "...the plan goes on");

		fresh();
		order("a");
		AiPopulation.onLogin(false);
		final String whole = text();
		breakState(whole.substring(0, whole.indexOf("\"startMs\":") + 14), true);
		is("c/-/c:gm/gm/-", "the start is cut off: not known, an honest refusal");

		fresh();
		order("a");
		AiPopulation.onLogin(false);
		breakState("", false);
		is("a/-/-/order/a", "no stop yet, the order still lies there and the plan has its numbers: ours");
		cancel("c");
		AiPopulation.tick();
		check(brief().equals("c/-/-/-/a") && (world.stops == 1), "...a later stop works [" + brief() + "]");

		fresh();
		order("a");
		AiPopulation.onLogin(false);
		order("b", 60, 15, 4, 8);
		breakState("", false);
		is("b/-/-/gm/-", "other numbers lie there: not known");

		fresh();
		order("a");
		AiPopulation.onLogin(false);
		world.gmStop();
		world.clock += 1;
		world.gm();
		breakState("", false);
		is("a/-/-/gm/-", "a plan of a GM beside the old order: his");
		cancel("c");
		AiPopulation.tick();
		check((world.plan != null) && brief().equals("c/-/c:gm/gm/-"), "...a stop does not touch it");
	}

	// ---------------------------------------------------------------- the plan is not on the disk

	static boolean told() throws Exception
	{
		return AiData.getBoolean(AiData.get(state(), "ours"), "unwritten", false);
	}

	/** An order begun while dynamic.json cannot be written. @return population.json before the start */
	static String beginUnwritten() throws Exception
	{
		fresh();
		order("a");
		AiPopulation.tick();
		final String waits = text();
		Files.createDirectory(DIR.resolve("dynamic.json.tmp"));
		AiPopulation.onLogin(false);
		return waits;
	}

	static void unwritten() throws Exception
	{
		System.out.println("--- dynamic.json cannot be written at the start");
		beginUnwritten();
		is("a/-/-/order/a", "the plan goes on all the same");
		check(told() && text().endsWith("\"ours\":{\"id\":\"a\",\"startMs\":" + T0 + ",\"unwritten\":true}}") && !Files.exists(AiDynamic.FILE), "...and it is told: " + text());
		world.live = 1;
		world.restart();
		AiPopulation.tick();
		AiPopulation.onLogin(false);
		is("a/-/-/-/a", "a restart before any bot: the plan is lost");
		check((world.starts == 1) && (world.plan == null) && told(), "...no second one begins, and it is told still");

		beginUnwritten();
		world.create();
		check(world.bots > 0, world.bots + " bots came");
		world.live = 1;
		world.restart();
		AiPopulation.tick();
		check((world.starts == 1) && (world.plan == null) && told(), "a restart after the first bots: no second plan");
		order("b");
		AiPopulation.tick();
		is("b/-/-/order/b", "...the player orders again: the missing ones come");
		check((world.starts == 2) && (world.plan.all() == (60 - world.bots)), "..." + world.plan.all() + " of them");

		beginUnwritten();
		world.breaks = "before";
		order("b", 100, 10, 6, 5);
		AiPopulation.tick();
		check(brief().equals("b/b/-/-/a") && !told(), "stopped for an order of more bots: told no more [" + brief() + "]");

		beginUnwritten();
		AiPopulation.tick();
		check(told(), "the file is still not there: told on");
		Files.delete(DIR.resolve("dynamic.json.tmp"));
		world.create();
		world.plan.save(AiDynamic.FILE); // As AiBotManager.dynamicStep after a bot.
		AiPopulation.tick();
		check(!told() && !text().contains("unwritten"), "written later with a bot: told no more");
		world.restart();
		is("a/-/-/order/a", "...a restart goes on with it");
		check(world.starts == 1, "...the same plan");

		beginUnwritten();
		cancel("c");
		AiPopulation.tick();
		is("c/-/-/-/a", "a plan without a file can be stopped");
		check(!told(), "...and is told no more");

		beginUnwritten();
		world.live = 1;
		world.restart();
		cancel("c");
		AiPopulation.tick();
		check(brief().equals("c/-/-/-/a") && !told(), "lost by a restart, then a stop: told no more [" + brief() + "]");

		beginUnwritten();
		world.clock += 1000L * AiDynamic.HOUR_MS;
		world.create();
		AiPopulation.tick();
		check((world.plan == null) && (world.bots == 60) && !told(), "all its bots came without a restart: told no more");

		beginUnwritten();
		AiPopulation.tick();
		world.gmStop();
		AiPopulation.tick();
		check(!told(), "a GM stopped it: told no more");

		beginUnwritten();
		Files.delete(DIR.resolve("dynamic.json.tmp"));
		world.restart();
		AiPopulation.tick();
		check(told(), "lost by a restart: told");
		world.clock += 5000;
		world.gm();
		AiPopulation.tick();
		check(!told(), "...a plan of a GM runs: told no more");

		// Both files fail: the disk knows only that the order waits.
		final String waits = beginUnwritten();
		world.create();
		Files.writeString(AiPopulation.FILE, waits);
		world.live = 1;
		world.restart();
		AiPopulation.tick();
		is("a/-/-/order/a", "neither file was written, bots came, a restart: the order is carried out to its end");
		check((world.starts == 2) && (world.plan.all() == (60 - world.bots)) && (there() == world.bots), "...only the missing " + world.plan.all());
		final String again = beginUnwritten();
		Files.writeString(AiPopulation.FILE, again);
		world.live = 1;
		world.restart();
		AiPopulation.tick();
		check((world.starts == 2) && (world.bots == 0) && (world.plan.created == 0), "neither file was written and no bot came: the order is still to be carried out, it begins");

		// An older dynamic.json that could not be replaced is no plan of this order.
		fresh();
		Files.writeString(AiDynamic.FILE, "{\"format\":1,\"startMs\":" + (T0 - 1000) + "}");
		order("a");
		AiPopulation.tick();
		Files.createDirectory(DIR.resolve("dynamic.json.tmp"));
		AiPopulation.onLogin(false);
		AiPopulation.tick();
		check(told() && Files.exists(AiDynamic.FILE), "an old dynamic.json lies there: the plan is still told as not written");
	}

	// ---------------------------------------------------------------- the waves

	static String table()
	{
		final StringBuilder sb = new StringBuilder();
		for (int rest = 1; rest <= AiPopulation.MAX_BOTS; rest++)
		{
			for (int wave = 1; wave <= 20; wave++)
			{
				sb.append(rest).append(' ').append(wave).append(' ').append(AiPopulation.waves(rest, wave)).append('\n');
			}
		}
		return sb.toString();
	}

	static void tableCheck(Path table) throws Exception
	{
		System.out.println("--- waves_table.txt");
		final String have = Files.exists(table) ? Files.readString(table, StandardCharsets.US_ASCII).replace("\r\n", "\n") : "(no file - run.ps1 -Table)";
		check(have.equals(table()), "waves_table.txt is what AiPopulation.waves counts (" + have.lines().count() + " lines)");
		// The formula itself, not by its own code: the ceiling of 2 * rest / (wave + 1).
		int wrong = 0;
		int lines = 0;
		for (String line : have.lines().toList())
		{
			final String[] n = line.split(" ");
			lines++;
			wrong += Integer.parseInt(n[2]) == (int) Math.ceil((2.0 * Integer.parseInt(n[0])) / (Integer.parseInt(n[1]) + 1)) ? 0 : 1;
		}
		check((lines == 10000) && (wrong == 0), "10000 lines, each is ceil(2 * rest / (wave + 1))");
		final int[][] paces =
		{
			// bots, first, wave, pause, minutes - the paces of the launcher
			{30, 15, 3, 15, 105},
			{30, 5, 2, 15, 240},
			{60, 30, 8, 4, 24},
			{60, 15, 4, 7, 119},
			{60, 5, 3, 9, 243},
			{100, 30, 12, 3, 30},
			{100, 15, 6, 5, 120},
			{100, 5, 3, 5, 235},
			{150, 30, 20, 3, 33},
			{150, 15, 8, 4, 116},
			{150, 5, 4, 4, 228},
			{200, 30, 20, 2, 32},
			{200, 15, 8, 3, 123},
			{200, 5, 4, 3, 231},
			{300, 30, 20, 2, 50},
			{300, 15, 12, 3, 129},
			{300, 5, 4, 2, 234},
			{500, 50, 20, 2, 84},
			{500, 15, 20, 3, 138},
			{500, 5, 10, 3, 267}
		};
		for (int[] p : paces)
		{
			final AiPopulation.Order o = new AiPopulation.Order("p", p[0], p[1], p[2], p[3], 0);
			check(AiPopulation.minutes(o.rest(), p[2], p[3]) == p[4], p[0] + " bots, " + p[1] + " / " + p[2] + " / " + p[3] + ": " + AiPopulation.minutes(o.rest(), p[2], p[3]) + " min (the decision: " + p[4] + ")");
		}
	}

	static void paces()
	{
		System.out.println("--- the real AiDynamic.within on every pace");
		int plans = 0;
		int refused = 0;
		int wrongSum = 0;
		int wrongShape = 0;
		int tooClose = 0;
		int outside = 0;
		final StringBuilder means = new StringBuilder();
		boolean meansOk = true;
		for (int bots : new int[]
		{
			30,
			60,
			100,
			150,
			200,
			300,
			500
		})
		{
			double sum = 0;
			long gaps = 0;
			for (int first = 0; first <= 50; first++)
			{
				for (int wave = 1; wave <= 20; wave++)
				{
					for (int pause = 1; pause <= 60; pause++)
					{
						final AiPopulation.Order o = new AiPopulation.Order("p", bots, first, wave, pause, 0);
						final int window = AiPopulation.minutes(o.rest(), wave, pause);
						final AiDynamic.Build build = AiDynamic.within(o.rest(), wave, window, pause, o.now(), T0, 0, new Random((((first * 100L) + wave) * 100) + pause + bots));
						plans++;
						final AiDynamic plan = build.plan();
						if (plan == null)
						{
							refused++;
							continue;
						}
						int all = plan.nowLeft;
						long last = 0;
						for (AiDynamic.Batch b : plan.batches)
						{
							all += b.size;
							wrongShape += (b.size < 1) || (b.size > wave) ? 1 : 0;
							outside += (b.due < T0) || (b.due > (T0 + (window * AiDynamic.MINUTE_MS))) ? 1 : 0;
							if (last > 0)
							{
								tooClose += (b.due - last) < plan.stepMs() ? 1 : 0;
								sum += (double) (b.due - last) / plan.stepMs();
								gaps++;
							}
							last = b.due;
						}
						wrongSum += all == bots ? 0 : 1;
					}
				}
			}
			final double mean = sum / gaps;
			meansOk &= (mean >= 1.0) && (mean <= 1.2);
			means.append(String.format(java.util.Locale.ROOT, " %d: %.3f", bots, mean));
		}
		check(refused == 0, plans + " plans (30 / 60 / 100 / 150 / 200 / 300 / 500 bots x first 0-50 x wave 1-20 x pause 1-60): refused " + refused);
		check(wrongSum == 0, "the bots add up exactly in every plan");
		check(wrongShape == 0, "every wave is 1 to the size asked");
		check((tooClose == 0) && (outside == 0), "no two waves closer than the pause, none outside the window");
		check(meansOk, "the mean pause is 1.0-1.2 of the one asked for:" + means);

		// build with hours is within with minutes, the same draws.
		int differ = 0;
		int compared = 0;
		for (int seed = 0; seed < 400; seed++)
		{
			final Random pick = new Random(seed);
			final int total = 1 + pick.nextInt(400);
			final int batch = 1 + pick.nextInt(20);
			final int hours = 1 + pick.nextInt(72);
			final int step = 1 + pick.nextInt(90);
			final AiDynamic.Build a = AiDynamic.build(total, batch, hours, step, 3, T0, 5, new Random(seed));
			final AiDynamic.Build b = old(total, batch, hours, step, 3, T0, 5, new Random(seed));
			compared++;
			final String ja = a.plan() == null ? a.refusal() + a.minHours() : AiLlm.toJsonText(a.plan().toJson());
			final String jb = b.plan() == null ? b.refusal() + b.minHours() : AiLlm.toJsonText(b.plan().toJson());
			differ += ja.equals(jb) ? 0 : 1;
		}
		check(differ == 0, compared + " plans of the GM's command: the same as before ADR-2015, draw by draw (other: " + differ + ")");
		check((AiDynamic.build(5, 5, 0, 1, 0, T0, 0, new Random(1)).plan() == null) && (AiDynamic.build(5, 5, 721, 1, 0, T0, 0, new Random(1)).plan() == null), "0 and 721 hours are refused as before");
		check((AiDynamic.within(5, 5, -1, 1, 0, T0, 0, new Random(1)).plan() == null) && (AiDynamic.within(5, 5, (720 * 60) + 1, 1, 0, T0, 0, new Random(1)).plan() == null), "a window below 0 or above 720 hours is refused");
		final int[][] hours =
		{
			{0, 1},
			{1, 1},
			{60, 1},
			{61, 2},
			{119, 2},
			{240, 4}
		};
		for (int[] h : hours)
		{
			final AiDynamic plan = AiDynamic.within(1, 1, h[0], 1, 0, T0, 0, new Random(1)).plan();
			check(plan.hours == h[1], "a window of " + h[0] + " min is " + plan.hours + " h in the file");
		}
	}

	/** AiDynamic.build as it was before ADR-2015 (its own parts are the module's). */
	static AiDynamic.Build old(int total, int maxBatch, int hours, int stepMin, int now, long startMs, int roster, Random random)
	{
		final int fewest = AiDynamic.fewestBatches(total, maxBatch);
		final int most = AiDynamic.mostBatches(hours, stepMin);
		if (fewest > most)
		{
			final int need = AiDynamic.minHours(total, maxBatch, stepMin);
			return new AiDynamic.Build(null, total + " bots in batches of at most " + maxBatch + " take at least " + fewest + " batches " + stepMin + " min apart - that needs at least " + need + " hours (got " + hours + ")", need);
		}
		final List<Integer> sizes = AiDynamic.sizes(total, maxBatch, random);
		AiDynamic.enlarge(sizes, most, maxBatch, random);
		java.util.Collections.shuffle(sizes, random);
		final long[] times = AiDynamic.times(sizes.size(), startMs, hours * AiDynamic.HOUR_MS, stepMin * AiDynamic.MINUTE_MS, random);
		final AiDynamic plan = new AiDynamic(total, maxBatch, hours, stepMin, now, startMs);
		for (int i = 0; i < times.length; i++)
		{
			plan.batches.add(new AiDynamic.Batch(times[i], sizes.get(i), false));
		}
		plan.nowLeft = now;
		plan.nextRoster = Math.max(0, roster);
		return new AiDynamic.Build(plan, null, 0);
	}

	// ---------------------------------------------------------------- a downtime

	static void downtime() throws Exception
	{
		System.out.println("--- the server is down for 10 hours in the middle");
		fresh();
		order("a", 60, 15, 4, 7);
		AiPopulation.onLogin(false);
		world.clock += 1000;
		world.create();
		world.plan.save(AiDynamic.FILE);
		final int before = world.bots;
		world.clock += 10 * AiDynamic.HOUR_MS;
		world.restart();
		is("a/-/-/order/a", "after it the plan goes on (" + before + " bots before)");
		int most = 0;
		int seven = 0;
		final List<Integer> waves = new ArrayList<>();
		for (int m = 0; (m < 600) && (world.plan != null); m++)
		{
			final int had = world.bots;
			world.create();
			final int came = world.bots - had;
			if (came > 0)
			{
				waves.add(came);
				most = Math.max(most, came);
				seven += (waves.size() > 1) && (m < 7) ? 1 : 0;
			}
			world.clock += AiDynamic.MINUTE_MS;
			if (world.plan != null)
			{
				world.plan.catchUp(world.clock);
			}
		}
		check((world.bots == 60) && (world.plan == null), "all 60 bots came");
		check((most <= 4) && (seven == 0) && (waves.size() >= 8), "no crowd: " + waves.size() + " waves of at most " + most + ", none within the pause of the one before");
	}

	// ---------------------------------------------------------------- the wiring by the text of the sources

	static String read(Path src, String file) throws Exception
	{
		return Files.readString(src.resolve(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** @return the body of the method that starts with {@code signature}, or "" */
	static String method(String src, String signature)
	{
		final int start = src.indexOf(signature);
		final int end = start < 0 ? -1 : src.indexOf("\n\t}\n", start);
		return end < 0 ? "" : src.substring(start, end);
	}

	static boolean inOrder(String text, String... parts)
	{
		int at = -1;
		for (String part : parts)
		{
			at = text.indexOf(part, at + 1);
			if (at < 0)
			{
				return false;
			}
		}
		return true;
	}

	static List<String> fails(String mgr, String pop, String dyn)
	{
		final List<String> fails = new ArrayList<>();
		final String init = method(mgr, "public synchronized void init()");
		if (!inOrder(init, "\t\tdynamicLoad();", "\n\t\tAiPopulation.load();", "dynamicTick();"))
		{
			fails.add("load");
		}
		if (!inOrder(init, "getOrCreateEntry(name).spawn();", "ensureCompanion();", "\n\t\tAiPopulation.ready();"))
		{
			fails.add("ready");
		}
		if (!java.util.regex.Pattern.compile("try\\s*\\{\\s*AiPopulation\\.tick\\(\\);[^\\n]*\\n\\s*greetTick\\(\\);[^}]*\\}\\s*catch \\(Exception e\\)\\s*\\{[^}]*\\}\\s*\\}, 30_000, 5_000\\);").matcher(init).find())
		{
			fails.add("tick");
		}
		if (!inOrder(init, "event -> AiPopulation.onLogin(isBot(event.getPlayer()));", "EventType.ON_PLAYER_LOGIN, onArrival, this)"))
		{
			fails.add("login");
		}
		final String start = method(mgr, "DynamicStart dynamicStart(int total, int maxBatch, int windowMin, int stepMin, int now, String by)");
		if (!inOrder(start, "synchronized (_dynamicLock)", "if (_dynamic != null)", "return null;", "AiDynamic.within(total, maxBatch, windowMin, stepMin, now, System.currentTimeMillis(), 0,", "_dynamic = build.plan();", "return new DynamicStart(build, (_dynamic != null) && _dynamic.save(AiDynamic.FILE));"))
		{
			fails.add("start");
		}
		if (!inOrder(method(mgr, "AiPopulation.Stop dynamicStop(long startMs, String by)"), "synchronized (_dynamicLock)", "stop = AiPopulation.stopPlan(_dynamic, startMs);", "if (stop == AiPopulation.Stop.DONE)", "_dynamic = null;", "_dynamicBusy = false;", "return stop;") || !pop.contains("\tstatic Stop stopPlan(AiDynamic plan, long startMs)") || !pop.contains("\tprivate static Plan lying()") || java.util.regex.Pattern.compile("\\b_[a-z]").matcher(method(pop, "static Stop stopPlan(") + method(pop, "private static Plan lying()")).find())
		{
			fails.add("stop");
		}
		if (!inOrder(method(mgr, "AiPopulation.Plan dynamicProgress()"), "synchronized (_dynamicLock)", "AiPopulation.Plan.of(_dynamic)"))
		{
			fails.add("progress");
		}
		if (!method(mgr, "private boolean dynamicCommand(").contains("dynamicStart(n[0], n[1], n[2] * 60, n[3], n[4], gm.getName())") || !inOrder(method(mgr, "private boolean dynamicCommand("), "if (!start.written())", "could not be written (see the server log)"))
		{
			fails.add("gm");
		}
		// The lock of AiPopulation first, the lock of the plan second: nothing under the second one may ask AiPopulation
		// (Plan.of and stopPlan have no lock and touch no state: "stop").
		for (String m : new String[]
		{
			"private void dynamicLoad()",
			"void dynamicTick()",
			"private void dynamicStep(",
			"private boolean dynamicCommand(",
			"DynamicStart dynamicStart(",
			"AiPopulation.Stop dynamicStop(",
			"int population()", // the lock of the class mix: under it nothing asks AiPopulation either
			"private void newBotByMix(",
			"private void newBotOf(",
			"private void coming(",
			"private int[] callings()"
		})
		{
			if (method(mgr, m).isEmpty() || method(mgr, m).replace("AiPopulation.Stop", "").replace("AiPopulation.stopPlan(", "").contains("AiPopulation."))
			{
				fails.add("lock");
			}
		}
		if (pop.contains("import org.l2jmobius") || pop.replace("package org.l2jmobius.gameserver.aibots;", "").contains("org.l2jmobius."))
		{
			fails.add("pure");
		}
		if (!inOrder(pop, "public int bots()", "return AiBotManager.getInstance().population();", "public Plan plan()") || !inOrder(method(mgr, "\tint population()"), "synchronized (_mixLock)", "int n = java.util.Arrays.stream(_coming).sum();", "if (mixed(bot) && !AiCompanion.is(bot.getName()))", "return n;") || !method(mgr, "private boolean mixed(AiBot bot)").contains("return !AiCraftLab.isLab(name) && !AiQuestLab.is(name) && !_comingNames.contains(name.toLowerCase());"))
		{
			fails.add("count");
		}
		if (!inOrder(pop, "dynamicStart(total, wave, windowMin, pause, now, by)", ".dynamicTick();"))
		{
			fails.add("first");
		}
		if (!pop.contains("return AiBotManager.getInstance().dynamicStop(startMs, by);") || !pop.contains("return new Begun(plan.startMs, start.written());"))
		{
			fails.add("results");
		}
		if (java.util.regex.Pattern.compile("(delete\\w*|write\\w*|move)\\(ORDER").matcher(pop).find())
		{
			fails.add("order");
		}
		if (!method(dyn, "static Build build(").contains("return within(total, maxBatch, hours * 60, stepMin, now, startMs, roster, random);"))
		{
			fails.add("within");
		}
		return fails;
	}

	static void spoiled(String what, String want, String mgr, String pop, String dyn, String was, String now)
	{
		final int in = (mgr.contains(was) ? 1 : 0) + (pop.contains(was) ? 1 : 0) + (dyn.contains(was) ? 1 : 0);
		final List<String> f = fails(mgr.replace(was, now), pop.replace(was, now), dyn.replace(was, now));
		check((in > 0) && f.contains(want), "spoiled (" + what + ") is caught by '" + want + "' " + f);
	}

	static void wiring(Path src) throws Exception
	{
		System.out.println("--- the wiring by the text of the sources");
		final String mgr = read(src, "AiBotManager.java");
		final String pop = read(src, "AiPopulation.java");
		final String dyn = read(src, "AiDynamic.java");
		final List<String> f = fails(mgr, pop, dyn);
		check(f.isEmpty(), "the four calls of AiBotManager, the plan's three methods, the GM's command, the locks, no core in AiPopulation" + (f.isEmpty() ? "" : " - failed: " + f));
		spoiled("no load", "load", mgr, pop, dyn, "\n\t\tAiPopulation.load();", "\n\t\t//");
		spoiled("load before the plan", "load", mgr, pop, dyn, "\n\t\tdynamicLoad();", "\n\t\tAiPopulation.load();\n\t\tnothing();\n\t\t//");
		spoiled("no ready", "ready", mgr, pop, dyn, "\n\t\tAiPopulation.ready();", "\n\t\t//");
		spoiled("no tick", "tick", mgr, pop, dyn, "AiPopulation.tick(); // ADR", "// ADR");
		spoiled("every login counts", "login", mgr, pop, dyn, "AiPopulation.onLogin(isBot(event.getPlayer()))", "AiPopulation.onLogin(false)");
		spoiled("a second plan", "start", mgr, pop, dyn, "\t\t\tif (_dynamic != null)\n\t\t\t{\n\t\t\t\treturn null;\n\t\t\t}\n\t\t\tfinal AiDynamic.Build", "\t\t\tfinal AiDynamic.Build");
		spoiled("the plan is not written", "start", mgr, pop, dyn, "(_dynamic != null) && _dynamic.save(AiDynamic.FILE)", "true");
		spoiled("a stop that failed drops the plan", "stop", mgr, pop, dyn, "if (stop == AiPopulation.Stop.DONE)", "if (true)");
		spoiled("the stop is compared before the lock", "stop", mgr, pop, dyn, "\t\tsynchronized (_dynamicLock)\n\t\t{\n\t\t\tfinal AiPopulation.Stop stop = AiPopulation.stopPlan(_dynamic, startMs);", "\t\tfinal AiPopulation.Stop stop = AiPopulation.stopPlan(_dynamic, startMs);\n\t\tsynchronized (_dynamicLock)\n\t\t{");
		spoiled("the stop takes the lock of AiPopulation", "stop", mgr, pop, dyn, "static Stop stopPlan(", "static synchronized Stop stopPlan(");
		spoiled("the stop asks the order under the lock of the plan", "lock", mgr, pop, dyn, "\t\t\treturn stop;\n", "\t\t\tAiPopulation.tick();\n\t\t\treturn stop;\n");
		spoiled("the GM is told by the file that is there", "gm", mgr, pop, dyn, "if (!start.written())", "if (!Files.exists(AiDynamic.FILE))");
		spoiled("the failed stop is dropped", "results", mgr, pop, dyn, "return AiBotManager.getInstance().dynamicStop(startMs, by);", "AiBotManager.getInstance().dynamicStop(startMs, by);\n\t\t\treturn Stop.DONE;");
		spoiled("the failed save is dropped", "results", mgr, pop, dyn, "start.written());", "true);");
		spoiled("the companion counts", "count", mgr, pop, dyn, " && !AiCompanion.is(bot.getName())", "");
		spoiled("the bots on their way do not count", "count", mgr, pop, dyn, "int n = java.util.Arrays.stream(_coming).sum();", "int n = 0;");
		spoiled("a bot being created counts twice", "count", mgr, pop, dyn, " && !_comingNames.contains(name.toLowerCase())", "");
		spoiled("the count asks the order", "lock", mgr, pop, dyn, "\t\t\tint n = java.util.Arrays.stream(_coming).sum();", "\t\t\tAiPopulation.tick();\n\t\t\tint n = java.util.Arrays.stream(_coming).sum();");
		spoiled("a core import", "pure", mgr, pop, dyn, "import java.lang.management.ManagementFactory;", "import org.l2jmobius.gameserver.model.World;");
		spoiled("the order is removed", "order", mgr, pop, dyn, "\t\t_judged = text;", "\t\tFiles.deleteIfExists(ORDER);");
		spoiled("the window of the GM in hours", "gm", mgr, pop, dyn, "n[2] * 60", "n[2]");
		spoiled("the plan asks the order under its lock", "lock", mgr, pop, dyn, "\t\tnewBotByMix(index);", "\t\tAiPopulation.tick();");
		spoiled("hours for minutes", "within", mgr, pop, dyn, "hours * 60, stepMin", "hours, stepMin");
	}
}
