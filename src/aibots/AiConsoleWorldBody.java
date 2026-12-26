/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0134 (owner quiz 26.12): the shutdown countdown of the core for AiConsoleWorld (the only caller). A body file: the core API is
 * allowed here; the only place of the module that starts or cancels a shutdown of the core. When it may be called is decided by
 * AiConsoleWorld under its lock, not here.
 */
package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.Shutdown;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * Reads the private static countdown fields of {@link Shutdown} by reflection (looked up once); not found - one warning and the "blind"
 * countdown for good: the page then refuses to act instead of guessing by timers.
 * <p>
 * The core remembers only its last countdown thread; an earlier one may still sleep its last second after a double start and a cancel. So
 * the living countdown threads are looked for among the threads of the JVM ({@link #live}); {@code Shutdown.getInstance()} is not one of
 * them - it is the thread the JVM runs when it goes out ({@link #leaving}).
 * </p>
 */
final class AiConsoleWorldBody
{
	private static final Logger LOGGER = Logger.getLogger(AiConsoleWorldBody.class.getName());

	/** The countdown fields of the core and the values of its modes. */
	private record Core(Field counter, Field finished, Field seconds, Field mode, int restart, int abort)
	{
	}

	private static Core _core;
	/** Why there is no {@link #_core}, for the player (Russian). */
	private static String _blind;
	private static boolean _looked;

	/** The countdown thread started by {@link #begin}. */
	private static volatile Thread _mine;

	private AiConsoleWorldBody()
	{
	}

	/** @return the fields, or {@code null} - not found ({@link #_blind} says why) */
	private static synchronized Core core()
	{
		if (!_looked)
		{
			_looked = true;
			try
			{
				final Core core = new Core(field("_counterInstance"), field("_countdownFinished"), field("_secondsShut"), field("_shutdownMode"), field("GM_RESTART").getInt(null), field("ABORT").getInt(null));
				read(core); // The types fit too.
				_core = core;
			}
			catch (Exception | LinkageError e)
			{
				_blind = "не читаются поля отсчёта в Shutdown ядра (" + e.getClass().getSimpleName() + ")";
				LOGGER.warning("AiConsoleWorldBody: the countdown fields of the core's Shutdown cannot be read (" + e + ") - the world cannot be stopped or restarted from the page.");
			}
		}
		return _core;
	}

	private static synchronized String blind()
	{
		return _blind;
	}

	private static Field field(String name) throws NoSuchFieldException
	{
		final Field f = Shutdown.class.getDeclaredField(name);
		f.setAccessible(true);
		return f;
	}

	/** @return the countdown as the core has it now */
	static AiConsoleWorld.Countdown countdown()
	{
		final Core core = core();
		if (core == null)
		{
			return AiConsoleWorld.Countdown.blind(blind());
		}
		try
		{
			return read(core);
		}
		catch (IllegalAccessException e)
		{
			throw new IllegalStateException(e); // It was read once: cannot happen.
		}
	}

	private static AiConsoleWorld.Countdown read(Core core) throws IllegalAccessException
	{
		final Thread mine = _mine;
		// Before the threads: a thread that has set it is still there to be found, unless its saving broke off.
		final boolean finished = core.finished().getBoolean(null);
		final List<Thread> live = live((Thread) core.counter().get(null));
		if (live.isEmpty())
		{
			return finished ? AiConsoleWorld.Countdown.BROKEN : AiConsoleWorld.Countdown.NONE;
		}
		final int mode = core.mode().getInt(null);
		final int left = Math.max(0, core.seconds().getInt(null));
		return new AiConsoleWorld.Countdown(null, true, (live.size() == 1) && (live.get(0) == mine), mode == core.abort() ? AiConsoleWorld.Mode.ABORT : mode == core.restart() ? AiConsoleWorld.Mode.RESTART : AiConsoleWorld.Mode.STOP, left, finished);
	}

	/**
	 * Every countdown thread of the core that has not ended.
	 * @param counter the last one the core remembers ({@code null} - none): made but not started yet, it counts as living too
	 */
	private static List<Thread> live(Thread counter)
	{
		ThreadGroup root = Thread.currentThread().getThreadGroup();
		while (root.getParent() != null)
		{
			root = root.getParent();
		}
		Thread[] all = new Thread[root.activeCount() + 64];
		int n = root.enumerate(all, true);
		while (n == all.length) // Full: some may have been left out.
		{
			all = new Thread[all.length * 2];
			n = root.enumerate(all, true);
		}
		final Thread hook = Shutdown.getInstance();
		final List<Thread> out = new ArrayList<>(2);
		for (int i = 0; i < n; i++)
		{
			if ((all[i] instanceof Shutdown) && (all[i] != hook) && (all[i] != counter) && all[i].isAlive())
			{
				out.add(all[i]);
			}
		}
		if ((counter != null) && (counter != hook) && (counter.getState() != Thread.State.TERMINATED))
		{
			out.add(counter);
		}
		return out;
	}

	/** @return {@code true} while the core's own shutdown hook works: the JVM goes out */
	static boolean leaving()
	{
		return Shutdown.getInstance().isAlive();
	}

	/** @return the last countdown thread of the core, {@code null} - there was none yet */
	private static Thread counter()
	{
		final Core core = core();
		try
		{
			return core == null ? null : (Thread) core.counter().get(null);
		}
		catch (IllegalAccessException e)
		{
			throw new IllegalStateException(e); // It was read once: cannot happen.
		}
	}

	static void begin(int seconds, boolean restart)
	{
		Shutdown.getInstance().startShutdown(null, seconds, restart);
		_mine = counter();
	}

	static void abort()
	{
		Shutdown.getInstance().abort(null);
	}

	/** Waits for the end of every countdown thread living now, not longer than {@code ms} together. */
	static void awaitEnd(long ms)
	{
		final long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms);
		try
		{
			for (Thread thread : live(counter()))
			{
				final long rest = TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime());
				if (rest <= 0) // join(0) would wait for ever.
				{
					return;
				}
				thread.join(rest);
			}
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
		}
	}

	/** @return the live players in the world: in the game with a client and not a bot */
	static int players()
	{
		final AiBotManager manager = AiBotManager.getInstance();
		int n = 0;
		for (Player p : World.getPlayers())
		{
			if (p.isOnline() && !p.isInOfflineMode() && !manager.isBot(p))
			{
				n++;
			}
		}
		return n;
	}
}
