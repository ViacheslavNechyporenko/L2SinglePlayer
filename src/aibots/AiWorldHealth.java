/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 07.12 (user quiz 07.12): is the world sick (a deadlock of the core's threads, many bots frozen at once, the server going down)?
 * No Mobius core API here: JDK management beans and the module's classes only.
 */
package org.l2jmobius.gameserver.aibots;

import java.lang.management.ManagementFactory;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Core 07.12 (user quiz 07.12; the night of 07.12: the core stood in a deadlock and the bots of the frozen world wrote 46 false traps and
 * thousands of false dead ends). The world is <b>sick</b> when
 * <ul>
 * <li>the JVM sees a deadlock of threads ({@code ThreadMXBean#findDeadlockedThreads}, checked every {@value #CHECK_MS} ms by an own
 * daemon thread - the core's thread pool may stand still in a deadlock) - latched until the JVM ends;</li>
 * <li>within the last {@value #FROZEN_WINDOW_MS} ms at least {@value #FROZEN_SHARE_PERCENT} % of the bots in the world and not fewer than
 * {@value #FROZEN_MIN_BOTS} different bots froze ({@link #frozen}: AiMove FROZEN, AiHunt unfreeze) - lifted when the window has fewer;</li>
 * <li>the server shuts down: the core counts down to a shutdown or a restart (a GM, the schedule, RestartOnDeadlock - the countdown
 * disconnects every character before System.exit; seen through the body's {@code coreStopping}, lifted when the countdown is
 * cancelled), or the JVM shutdown hook ran (latched).</li>
 * </ul>
 * While the world is sick, new traps and dead ends go to {@link AiDisputed} (data\aibots\route_disputed.json): the bots do not use them,
 * the user confirms or deletes them in the map editor. The same daemon thread writes AiDisputed to disk (at most every {@value #CHECK_MS}
 * ms). The bot's watchdog does not log a bot in again while the server shuts down ({@link #shuttingDown}).
 */
final class AiWorldHealth
{
	private static final Logger LOGGER = Logger.getLogger(AiWorldHealth.class.getName());
	/** Period of the deadlock check and of the disk write of AiDisputed, ms. */
	static final long CHECK_MS = 30_000;
	/** Frozen bots are counted within this window, ms (5 min). */
	static final long FROZEN_WINDOW_MS = 300_000;
	/** At least this many different frozen bots in the window make the world sick (bots). */
	static final int FROZEN_MIN_BOTS = 10;
	/** ...and at least this share of the bots in the world (percent, rounded up). */
	static final int FROZEN_SHARE_PERCENT = 20;

	/** Bot (lower-case name) -> the last time it froze, ms. One bot is counted once per window. */
	private static final Map<String, Long> FROZEN = new ConcurrentHashMap<>();
	private static volatile IntSupplier _botsInWorld = () -> 0;
	/** The core counts down to a shutdown / restart (AiBotManager.coreStopping); an exception counts as {@code false}. */
	private static volatile BooleanSupplier _coreStopping = () -> false;
	private static volatile boolean _deadlock;
	private static volatile boolean _shutdown;
	private static volatile boolean _frozenSick;
	private static volatile int _frozenCount;
	private static volatile int _frozenOf;
	/** When the world became sick, ms; 0 = healthy. */
	private static volatile long _since;
	/** The verdict of the last {@link #update} (the latches are set before it, so the change is seen here, not by {@link #sick}). */
	private static boolean _verdict;
	private static Thread _watch;
	private static boolean _hooked;

	private AiWorldHealth()
	{
	}

	/**
	 * Starts the daemon thread (deadlock check, AiDisputed write) and the shutdown hook, once; a second call (reload) only replaces the
	 * suppliers.
	 * @param botsInWorld the number of bots in the world now (spawned)
	 * @param coreStopping {@code true} while the core counts down to a shutdown or a restart
	 */
	static synchronized void start(IntSupplier botsInWorld, BooleanSupplier coreStopping)
	{
		if (botsInWorld != null)
		{
			_botsInWorld = botsInWorld;
		}
		if (coreStopping != null)
		{
			_coreStopping = coreStopping;
		}
		if (!_hooked)
		{
			_hooked = true;
			Runtime.getRuntime().addShutdownHook(new Thread(() ->
			{
				_shutdown = true;
				update(System.currentTimeMillis());
				AiDisputed.flush();
			}, "AiWorldHealth-shutdown"));
		}
		if (_watch == null)
		{
			_watch = new Thread(AiWorldHealth::watch, "AiWorldHealth");
			_watch.setDaemon(true);
			_watch.start();
		}
	}

	private static void watch()
	{
		while (true)
		{
			try
			{
				Thread.sleep(CHECK_MS);
			}
			catch (InterruptedException e)
			{
				return;
			}
			try
			{
				check(System.currentTimeMillis());
				AiDisputed.flush();
			}
			catch (Throwable e)
			{
				LOGGER.log(Level.WARNING, "AiWorldHealth: check failed: " + e);
			}
		}
	}

	/**
	 * One check on the given clock (the daemon thread every {@value #CHECK_MS} ms; the harness on its own clock): the JVM's deadlock
	 * detector and the frozen bots' window.
	 */
	static void check(long now)
	{
		if (!_deadlock)
		{
			final long[] ids = ManagementFactory.getThreadMXBean().findDeadlockedThreads();
			if ((ids != null) && (ids.length > 0))
			{
				_deadlock = true;
			}
		}
		update(now);
	}

	/**
	 * A bot froze: it wants to walk and the core does not move it (AiMove FROZEN), or the core keeps it "moving" on the spot (AiHunt
	 * unfreeze). The watchdog of AiBot and AiMove#repeatedStuck do not report - they use the verdict.
	 */
	static void frozen(String bot, long now)
	{
		if ((bot == null) || bot.isEmpty())
		{
			return;
		}
		FROZEN.put(bot.toLowerCase(), now);
		update(now);
	}

	/** @return {@code true} while new traps and dead ends are disputed (they go to route_disputed.json) */
	static boolean sick()
	{
		return _deadlock || _frozenSick || shuttingDown();
	}

	/** @return "deadlock", "shutdown", "frozen N/M" (N frozen of M bots in the world), or "" when healthy */
	static String why()
	{
		if (_deadlock)
		{
			return "deadlock";
		}
		if (shuttingDown())
		{
			return "shutdown";
		}
		return _frozenSick ? "frozen " + _frozenCount + "/" + _frozenOf : "";
	}

	/** @return when the world became sick, ms; 0 when healthy */
	static long since()
	{
		return sick() ? _since : 0;
	}

	/** @return {@code true} once the JVM shutdown hook ran (latched): AiDisputed writes every record at once */
	static boolean exiting()
	{
		return _shutdown;
	}

	/**
	 * @return {@code true} while the core counts down to a shutdown / restart (lifted when it is cancelled) or once the JVM shutdown hook
	 *         ran (latched): the bots are not logged in again, new traps and dead ends are disputed
	 */
	static boolean shuttingDown()
	{
		if (_shutdown)
		{
			return true;
		}
		try
		{
			return _coreStopping.getAsBoolean();
		}
		catch (Throwable e)
		{
			return false;
		}
	}

	/** Recounts the frozen window and logs a change of the verdict (one line each way). */
	private static synchronized void update(long now)
	{
		final boolean was = _verdict;
		for (Iterator<Map.Entry<String, Long>> it = FROZEN.entrySet().iterator(); it.hasNext();)
		{
			if (it.next().getValue() <= (now - FROZEN_WINDOW_MS))
			{
				it.remove();
			}
		}
		final int bots = Math.max(0, _botsInWorld.getAsInt());
		final int count = FROZEN.size();
		final int need = Math.max(FROZEN_MIN_BOTS, ((bots * FROZEN_SHARE_PERCENT) + 99) / 100);
		_frozenCount = count;
		_frozenOf = bots;
		_frozenSick = count >= need;
		final boolean is = sick();
		_verdict = is;
		if (is && !was)
		{
			_since = now;
			LOGGER.warning("AiWorldHealth: the world looks sick (" + why() + ") - new traps and dead ends go to route_disputed.json");
		}
		else if (!is && was)
		{
			_since = 0;
			LOGGER.info("AiWorldHealth: the world is healthy again (frozen " + count + "/" + bots + ") - traps and dead ends are real again.");
		}
	}
}
