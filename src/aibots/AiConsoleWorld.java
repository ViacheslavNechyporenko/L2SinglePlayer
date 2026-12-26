/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0134 (owner quiz 26.12): the paths POST /api/ai/world/stop, /restart and /cancel - the world put to sleep, restarted, the countdown
 * cancelled from the launcher - and the part "world" of the state. Logic only: no Mobius core API; the shutdown of the core is behind
 * AiConsoleWorldBody (the body). Called only from AiConsole (the POST check is there).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The countdown of the core (30 s with a live player in the world, 1 s without) started and cancelled by a page or the launcher.
 * <p>
 * The one rule everything here serves: <b>while the core's countdown thread lives, the core is never asked to start another one.</b> The
 * countdown fields of the core are static: a second start during a running countdown leaves two threads on one counter - the second one
 * calls the exit of the JVM while the first is still saving the world; a start right after a cancel gives the old thread its mode back.
 * So the three actions go one at a time under {@link #LOCK}, and a start after a cancel waits for the end of the old thread. "Done" is said
 * only after the countdown was read again: the core tells nobody that it did not start or did not cancel.
 * </p>
 * <ul>
 * <li>every answer: {@code {"ok": true / false, "error": null / "<words>", "world": <state>}} (HTTP 200) - the state comes with a refusal
 * too: the launcher decides by it, not by the words; the state itself fails - {@code "world": null};</li>
 * <li>state: {@code {"stop", "why", "home", "phase", "kind", "by", "left", "players"}} - see {@link #state()}.</li>
 * </ul>
 */
final class AiConsoleWorld
{
	private static final Logger LOGGER = Logger.getLogger(AiConsoleWorld.class.getName());

	/** The countdown with a live player in the world, seconds (owner quiz 26.12). */
	static final int SECONDS_PLAYERS = 30;
	/** The countdown without live players, seconds (0 is not used: the core announces it to everybody). */
	static final int SECONDS_EMPTY = 1;
	/** A cancel with fewer seconds left is refused: the world may be saving before the core sees it. */
	static final int LEFT_MIN = 2;
	/** How long a request waits for the end of a cancelled countdown thread, ms (the core looks at the cancel once a second). */
	static final long WAIT_MS = 3000;

	static final String ERR_BLIND = "остановка отсюда недоступна: модуль не нашёл отсчёт ядра — остановите мир из окна сервера";
	static final String ERR_EXITING = "мир уже выключается";
	static final String ERR_STOP_GOES = "уже идёт остановка мира — сначала отмените её";
	static final String ERR_RESTART_GOES = "уже идёт перезапуск мира — сначала отмените его";
	static final String ERR_FOREIGN = "мир уже останавливают из окна сервера или командой ГМа";
	static final String ERR_CANCELLING = "прошлая отмена ещё не закончилась — повторите через несколько секунд";
	static final String ERR_LATE = "поздно: мир уже сохраняется";
	static final String ERR_BROKEN = "мир остановился наполовину: сохранение оборвалось — закройте окно сервера";
	static final String ERR_NOT_STARTED = "ядро не начало отсчёт — подробности в логе сервера";
	static final String ERR_BUSY = "другое действие с миром ещё выполняется — повторите через несколько секунд";

	/** What a countdown thread of the core is doing. */
	enum Mode
	{
		/** Counts down to a stop. */
		STOP,
		/** Counts down to a restart. */
		RESTART,
		/** Cancelled, the thread has not ended yet. */
		ABORT
	}

	/**
	 * The countdown of the core at one moment.
	 * @param blind why the core's countdown cannot be read, in Russian (then nothing else counts), {@code null} - it can
	 * @param alive a countdown thread has not ended (there may be two after a double start)
	 * @param ours it is the only one and was started by {@link Source#begin}
	 * @param mode {@code null} without a live thread
	 * @param left seconds left, 0 or more
	 * @param finished the core is through with counting and began to save the world; without a live thread and with the JVM staying the
	 *            saving broke off: the players are out, the thread pools are stopped, the core counts down no more
	 */
	record Countdown(String blind, boolean alive, boolean ours, Mode mode, int left, boolean finished)
	{
		/** No countdown. */
		static final Countdown NONE = new Countdown(null, false, false, null, 0, false);
		/** The countdown is over and its thread is gone (or it was the core's shutdown hook that saves: {@link Source#exiting}). */
		static final Countdown BROKEN = new Countdown(null, false, false, null, 0, true);

		static Countdown blind(String why)
		{
			return new Countdown(why, false, false, null, 0, false);
		}

		boolean cancelled()
		{
			return alive && (mode == Mode.ABORT) && !finished;
		}
	}

	/** The core and the JVM. */
	interface Source
	{
		/** Only reads. */
		Countdown countdown();

		/** @return the live players in the world now (no bots, no shops without a client) */
		int players();

		/** @return the working folder of the server */
		String home();

		/** @return {@code true} once the JVM is going out; asked after {@link #countdown()} - the core's hook sets "finished" too */
		boolean exiting();

		/** Asks the core to start the countdown; the outcome - {@link #countdown()}. Never called while {@link Countdown#alive()}. */
		void begin(int seconds, boolean restart);

		/** Asks the core to cancel the running countdown; the outcome - {@link #countdown()}. */
		void abort();

		/** Waits for the end of the countdown threads, not longer than {@code ms} together; the outcome - {@link #countdown()}. */
		void awaitEnd(long ms);
	}

	/** The body behind a seam: tools\console_test has no world and must never stop anything. */
	static volatile Source SOURCE = new Source()
	{
		@Override
		public Countdown countdown()
		{
			return AiConsoleWorldBody.countdown();
		}

		@Override
		public int players()
		{
			return AiConsoleWorldBody.players();
		}

		@Override
		public String home()
		{
			return Path.of("").toAbsolutePath().toString();
		}

		@Override
		public boolean exiting()
		{
			return AiWorldHealth.exiting() || AiConsoleWorldBody.leaving(); // Two hooks of the JVM, in any order.
		}

		@Override
		public void begin(int seconds, boolean restart)
		{
			AiConsoleWorldBody.begin(seconds, restart);
		}

		@Override
		public void abort()
		{
			AiConsoleWorldBody.abort();
		}

		@Override
		public void awaitEnd(long ms)
		{
			AiConsoleWorldBody.awaitEnd(ms);
		}
	};

	/**
	 * One action at a time: what it saw of the countdown still holds when it calls the core. Only tried, never waited for: an action may hold
	 * it for {@link #WAIT_MS}, and the web server has three threads for everybody. The state never takes it.
	 */
	private static final ReentrantLock LOCK = new ReentrantLock();

	private AiConsoleWorld()
	{
	}

	// ---------------------------------------------------------------- the state

	/**
	 * The part "world" of GET /api/ai/state and of every answer; {@code null} - not known. Only reads, takes no lock.
	 * <ul>
	 * <li>stop - the three paths can act; false - "why" says in Russian what of the core was not found;</li>
	 * <li>home - the working folder of the server (the launcher tells its own world by it);</li>
	 * <li>phase - "up", "countdown", "saving", "cancelling", "broken" (the saving broke off: no countdown thread, the JVM stays - only the
	 * server window can be closed), {@code null} - not known (stop false);</li>
	 * <li>kind - "stop" / "restart" of a running countdown; by - "console" (started here) or "other" (the server window, a GM, the
	 * schedule, the JVM going out); left - seconds; players - the live players now.</li>
	 * </ul>
	 * The JVM going out while a countdown still has seconds left (the server window closed) is not the end of that countdown: saving, stop,
	 * by other, 0 - a restart asked here will not happen.
	 */
	static Object state()
	{
		try
		{
			final Countdown c = SOURCE.countdown();
			final boolean known = c.blind() == null;
			final boolean exiting = SOURCE.exiting();
			// A cancelled countdown or one with seconds left is not what takes a leaving JVM down.
			final boolean counts = known && c.alive() && !(exiting && (c.cancelled() || (c.left() > 0)));
			String phase = null;
			String kind = null;
			String by = null;
			if (counts)
			{
				phase = c.cancelled() ? "cancelling" : c.finished() || (c.left() <= 0) ? "saving" : "countdown";
				kind = c.cancelled() ? null : c.mode() == Mode.RESTART ? "restart" : "stop";
				by = c.ours() ? "console" : "other";
			}
			else if (known)
			{
				phase = exiting ? "saving" : c.finished() ? "broken" : "up";
				kind = exiting ? "stop" : null;
				by = exiting ? "other" : null;
			}
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("stop", known);
			m.put("why", c.blind());
			m.put("home", SOURCE.home());
			m.put("phase", phase);
			m.put("kind", kind);
			m.put("by", by);
			m.put("left", counts ? Math.max(0, c.left()) : 0);
			m.put("players", SOURCE.players());
			return m;
		}
		catch (RuntimeException | LinkageError e)
		{
			LOGGER.log(Level.WARNING, "AiConsoleWorld: the state of the world is not known", e);
			return null;
		}
	}

	// ---------------------------------------------------------------- the actions

	/** One request of POST /api/ai/world/stop (the body is not read: the seconds are chosen here only). @return the JSON answer */
	static String stop()
	{
		return act("the stop", () -> tryStart(false));
	}

	/** One request of POST /api/ai/world/restart (the body is not read either). @return the JSON answer */
	static String restart()
	{
		return act("the restart", () -> tryStart(true));
	}

	/** One request of POST /api/ai/world/cancel: only a countdown started here is cancelled. @return the JSON answer */
	static String cancel()
	{
		return act("the cancel", AiConsoleWorld::tryCancel);
	}

	/** One action under {@link #LOCK}; another one is at work - refused at once, the core is not asked. */
	private static String act(String what, Supplier<String> action)
	{
		if (!LOCK.tryLock())
		{
			return answer(ERR_BUSY);
		}
		try
		{
			String why;
			try
			{
				why = action.get();
			}
			catch (RuntimeException | LinkageError e)
			{
				why = failed(what, e);
			}
			return answer(why);
		}
		finally
		{
			LOCK.unlock();
		}
	}

	/** @return null - the countdown runs (started now or by an earlier same request), else why not */
	private static String tryStart(boolean restart)
	{
		for (boolean waited = false;; waited = true)
		{
			final Countdown c = SOURCE.countdown();
			if (c.blind() != null)
			{
				return ERR_BLIND;
			}
			if (SOURCE.exiting())
			{
				return ERR_EXITING;
			}
			if (!c.alive())
			{
				if (c.finished())
				{
					return ERR_BROKEN; // A new thread of the core would end at once.
				}
				break;
			}
			if (!c.cancelled())
			{
				return running(c, restart);
			}
			if (waited)
			{
				return ERR_CANCELLING;
			}
			SOURCE.awaitEnd(WAIT_MS);
		}
		final int players = SOURCE.players();
		final int seconds = players > 0 ? SECONDS_PLAYERS : SECONDS_EMPTY;
		SOURCE.begin(seconds, restart);
		// A countdown of ours that is over already (a pause of the JVM longer than its seconds) has begun as well.
		final Countdown now = SOURCE.countdown();
		if ((now.blind() != null) || !now.alive() || !now.ours())
		{
			LOGGER.warning("AiConsoleWorld: the core did not begin the " + (restart ? "restart" : "stop") + " of the world asked from the page (" + now + ").");
			return (now.blind() == null) && now.alive() ? ERR_FOREIGN : ERR_NOT_STARTED; // Alive and not ours: somebody else started one in the same moment.
		}
		LOGGER.info("AiConsoleWorld: world " + (restart ? "restart" : "stop") + " asked from the page: " + seconds + " s, " + players + " live player(s).");
		return null;
	}

	/** A start while a countdown runs: the same one of ours again is fine, anything else is refused. */
	private static String running(Countdown c, boolean restart)
	{
		if (!c.ours())
		{
			return ERR_FOREIGN;
		}
		final boolean restarting = c.mode() == Mode.RESTART;
		if (restarting == restart)
		{
			return null;
		}
		return restarting ? ERR_RESTART_GOES : ERR_STOP_GOES;
	}

	/** @return null - no countdown of ours goes on, else why not */
	private static String tryCancel()
	{
		final Countdown c = SOURCE.countdown();
		if (c.blind() != null)
		{
			return ERR_BLIND;
		}
		if (c.alive() && !c.ours())
		{
			return ERR_FOREIGN;
		}
		if (SOURCE.exiting())
		{
			return ERR_LATE;
		}
		if (!c.alive())
		{
			// Nothing to cancel: a cancel without a countdown would still be announced to the players by the core.
			return c.finished() ? ERR_BROKEN : null;
		}
		final boolean again = c.cancelled();
		if (!again)
		{
			if (c.finished() || (c.left() < LEFT_MIN))
			{
				return ERR_LATE;
			}
			SOURCE.abort();
		}
		SOURCE.awaitEnd(WAIT_MS);
		// The core refuses a late cancel only in its log.
		final Countdown now = SOURCE.countdown();
		if (now.alive() && !now.ours())
		{
			return ERR_FOREIGN; // Somebody else started a countdown during the wait.
		}
		if (now.finished() || (now.alive() && !now.cancelled()) || SOURCE.exiting())
		{
			return ERR_LATE;
		}
		if (!again)
		{
			LOGGER.info("AiConsoleWorld: world " + (c.mode() == Mode.RESTART ? "restart" : "stop") + " cancelled from the page, " + c.left() + " s were left.");
		}
		return null;
	}

	/** The text of the exception goes to the log only. */
	private static String failed(String what, Throwable e)
	{
		LOGGER.log(Level.WARNING, "AiConsoleWorld: " + what + " of the world failed", e);
		return "ошибка сервера (" + e.getClass().getSimpleName() + "), подробности — в логе сервера";
	}

	/** @param why null - done */
	private static String answer(String why)
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", why == null);
		m.put("error", why);
		m.put("world", state());
		return AiConsole.json(m);
	}
}
