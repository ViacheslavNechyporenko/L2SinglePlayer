package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 11.12 (ADR-0050) harness: the deadlock of 11.12 - two bots, each inside AiGoals.tick under the monitor of its OWN goals, asked the
 * other bot's AiGoals.hasStep() (AiSignsDungeon.prepStep -> AiBuffs.shopNow -> freeToSell) and waited for each other's monitor.
 * Checks that the reads called for ANOTHER bot take no monitor: the cross of two monitors (both orders, many rounds, join with a
 * timeout), the reads under a foreign monitor, the meaning of hasStep / stepPlayer, the modifiers by reflection, and that a reader
 * never sees "no step" while setPlan replaces the plan.
 * <p>
 * No game, no database, no KB, no datapack: {@code new AiBot(name)} (no Player) and its AiGoals. Built and run by run.ps1.
 */
public class GoalsLockTest
{
	static int ok;
	static int bad;

	static final int ROUNDS = 1000;
	static final long JOIN_MS = 10_000;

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

	/** One read of another bot's goals (the reads of the deadlock path and the cross-bot reads of the module). */
	@FunctionalInterface
	interface Read
	{
		void on(AiGoals other);
	}

	/**
	 * Two threads, each holding the monitor of its own goals, meet at a barrier (both monitors are taken) and then read the other
	 * bot's goals - {@value #ROUNDS} rounds. With a synchronized read this deadlocks on the first round.
	 * @return true if both threads finished all rounds within {@value #JOIN_MS} ms without an error
	 */
	static boolean cross(AiGoals a, AiGoals b, Read read, String what)
	{
		final CyclicBarrier barrier = new CyclicBarrier(2);
		final AtomicReference<Throwable> error = new AtomicReference<>();
		final AtomicInteger done = new AtomicInteger();
		final Thread t1 = new Thread(() -> rounds(a, b, read, barrier, error, done), "cross-A-" + what);
		final Thread t2 = new Thread(() -> rounds(b, a, read, barrier, error, done), "cross-B-" + what);
		t1.setDaemon(true); // A deadlocked pair must not keep the JVM alive.
		t2.setDaemon(true);
		t1.start();
		t2.start();
		try
		{
			t1.join(JOIN_MS);
			t2.join(Math.max(1, JOIN_MS - 1));
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
		}
		final boolean finished = !t1.isAlive() && !t2.isAlive();
		if (!finished)
		{
			System.out.println("     " + what + ": threads still alive after " + JOIN_MS + " ms - " + t1.getState() + " / " + t2.getState() + ", rounds done " + done.get());
		}
		if (error.get() != null)
		{
			System.out.println("     " + what + ": " + error.get());
		}
		return finished && (error.get() == null) && (done.get() == (2 * ROUNDS));
	}

	private static void rounds(AiGoals own, AiGoals other, Read read, CyclicBarrier barrier, AtomicReference<Throwable> error, AtomicInteger done)
	{
		try
		{
			for (int i = 0; i < ROUNDS; i++)
			{
				synchronized (own) // As AiGoals.tick: the caller holds its own goals monitor.
				{
					barrier.await(JOIN_MS, TimeUnit.MILLISECONDS); // Both monitors are held now.
					read.on(other);
				}
				done.incrementAndGet();
			}
		}
		catch (Throwable e)
		{
			error.compareAndSet(null, e);
		}
	}

	/** A read of {@code goals} from another thread while this thread holds the monitor of {@code goals} itself - must not block. */
	static boolean underForeignMonitor(AiGoals goals, Read read, String what)
	{
		final AtomicReference<Throwable> error = new AtomicReference<>();
		final Thread reader = new Thread(() ->
		{
			try
			{
				read.on(goals);
			}
			catch (Throwable e)
			{
				error.set(e);
			}
		}, "foreign-" + what);
		reader.setDaemon(true);
		final boolean blocked;
		synchronized (goals) // The owner bot is inside its tick.
		{
			reader.start();
			try
			{
				reader.join(JOIN_MS);
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
			}
			blocked = reader.isAlive(); // Judged while the monitor is still held: once released, a blocked reader would finish.
		}
		if (blocked)
		{
			System.out.println("     " + what + ": reader blocked on the owner's monitor for " + JOIN_MS + " ms");
		}
		return !blocked && (error.get() == null);
	}

	static Field field(String name) throws ReflectiveOperationException
	{
		final Field f = AiGoals.class.getDeclaredField(name);
		f.setAccessible(true);
		return f;
	}

	static boolean notSynchronized(String method, Class<?>... args) throws ReflectiveOperationException
	{
		final Method m = AiGoals.class.getDeclaredMethod(method, args);
		return !Modifier.isSynchronized(m.getModifiers());
	}

	static boolean isVolatile(String name) throws ReflectiveOperationException
	{
		return Modifier.isVolatile(field(name).getModifiers());
	}

	static AiGoals.Step step(AiGoals.Action action, String player)
	{
		return new AiGoals.Step(action, player);
	}

	/** Fresh goals of a new bot with one queued step (a bot with a step - the case of the deadlock path). */
	static AiGoals pair(int n)
	{
		final AiGoals goals = new AiBot("LockTest" + n).getGoals();
		goals.setPlan(List.of(step(AiGoals.Action.GO_TOWN, "Asker" + n)));
		return goals;
	}

	@SuppressWarnings("unchecked")
	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			final AiGoals a = new AiBot("LockTestA").getGoals();
			final AiGoals b = new AiBot("LockTestB").getGoals();

			// ---- modifiers: the reads called for ANOTHER bot take no monitor; their fields are safe to read without it.
			check(notSynchronized("hasStep"), "hasStep() is not synchronized");
			check(notSynchronized("stepPlayer"), "stepPlayer() is not synchronized");
			check(notSynchronized("getMode"), "getMode() is not synchronized (read for another bot: AiBuffs.freeToSell, AiMarket.free, AiRescue, AiBot)");
			check(notSynchronized("getModePlayer"), "getModePlayer() is not synchronized (read for another bot: AiBot)");
			check(notSynchronized("isOnTrip"), "isOnTrip() is not synchronized (read for another bot: AiBuffs.freeToSell, AiMarket.free)");
			check(isVolatile("_current"), "_current is volatile");
			check(isVolatile("_mode"), "_mode is volatile");
			check(isVolatile("_modePlayer"), "_modePlayer is volatile");
			final Field planField = field("_plan");
			check(Modifier.isFinal(planField.getModifiers()), "_plan is final");
			check(planField.get(a) instanceof ConcurrentLinkedDeque, "_plan is a ConcurrentLinkedDeque");

			// ---- meaning: empty, a step queued, the current step first, cleared.
			check(!a.hasStep(), "hasStep(): empty goals - false");
			check(a.stepPlayer() == null, "stepPlayer(): empty goals - null");
			a.setPlan(List.of(step(AiGoals.Action.GO_TOWN, "Alice")));
			check(a.hasStep(), "hasStep(): a step queued by setPlan - true");
			check("Alice".equals(a.stepPlayer()), "stepPlayer(): the queued step's player - Alice");
			a.setPlan(List.of(step(AiGoals.Action.GO_HOME, "Bob"), step(AiGoals.Action.GO_TOWN, "Carol")));
			check("Bob".equals(a.stepPlayer()), "stepPlayer(): a new plan replaces the old one - its first step's player (Bob)");
			final Deque<AiGoals.Step> plan = (Deque<AiGoals.Step>) planField.get(a);
			check(plan.size() == 2, "setPlan: the old queue is gone, the new one holds 2 steps (got " + plan.size() + ")");
			final Field currentField = field("_current");
			currentField.set(a, step(AiGoals.Action.COME, "Dave"));
			check("Dave".equals(a.stepPlayer()), "stepPlayer(): the running step goes before the queue (Dave)");
			plan.clear();
			check(a.hasStep(), "hasStep(): a running step with an empty queue - true");
			currentField.set(a, null);
			check(!a.hasStep(), "hasStep(): queue and running step cleared - false");
			check(a.stepPlayer() == null, "stepPlayer(): cleared - null");
			a.setPlan(List.of(step(AiGoals.Action.NONE, "Eve")));
			check(!a.hasStep(), "setPlan of only NONE keeps the goals empty - false");
			a.setPlan(List.of(step(AiGoals.Action.GO_TOWN, "P1"), step(AiGoals.Action.GO_HOME, "P2"), step(AiGoals.Action.UNSTUCK, "P3"), step(AiGoals.Action.PICKUP, "P4"), step(AiGoals.Action.STAND, "P5"), step(AiGoals.Action.LEAVE_PARTY, "P6"), step(AiGoals.Action.RESTOCK, "P7")));
			check(plan.size() == AiGoals.MAX_STEPS, "setPlan keeps at most MAX_STEPS steps (got " + plan.size() + ")");
			check("P1".equals(a.stepPlayer()), "setPlan of 7 steps - the first is P1");
			plan.clear();

			// ---- the cross of 11.12: A holds its monitor and reads B, B holds its monitor and reads A. A fresh pair for each check:
			// a deadlocked pair would keep its monitors and spoil the next checks.
			check(cross(pair(1), pair(2), AiGoals::hasStep, "hasStep"), "cross: hasStep() of each other under own monitors, " + ROUNDS + " rounds - no deadlock");
			check(cross(pair(3), pair(4), AiGoals::stepPlayer, "stepPlayer"), "cross: stepPlayer() of each other under own monitors, " + ROUNDS + " rounds - no deadlock");
			check(cross(pair(5), pair(6), g -> g.getMode(), "getMode"), "cross: getMode() of each other - no deadlock");
			check(cross(pair(7), pair(8), g -> g.getModePlayer(), "getModePlayer"), "cross: getModePlayer() of each other - no deadlock");
			check(cross(pair(9), pair(10), g -> g.isOnTrip(), "isOnTrip"), "cross: isOnTrip() of each other - no deadlock");
			check(cross(pair(11), pair(12), g ->
			{
				// The whole freeToSell / AiMarket.free set at once, as the deadlock path reads it.
				if (!g.hasStep() && (g.getMode() == AiGoals.Mode.HUNT) && !g.isOnTrip())
				{
					g.stepPlayer();
				}
			}, "freeToSell set"), "cross: the freeToSell set (hasStep, getMode, isOnTrip, stepPlayer) - no deadlock");

			// ---- each read under the owner's monitor held by another thread (the owner is inside its tick).
			check(underForeignMonitor(pair(13), AiGoals::hasStep, "hasStep"), "hasStep() while the owner holds its monitor - does not block");
			check(underForeignMonitor(pair(14), AiGoals::stepPlayer, "stepPlayer"), "stepPlayer() while the owner holds its monitor - does not block");
			check(underForeignMonitor(pair(15), g -> g.getMode(), "getMode"), "getMode() while the owner holds its monitor - does not block");
			check(underForeignMonitor(pair(16), g -> g.getModePlayer(), "getModePlayer"), "getModePlayer() while the owner holds its monitor - does not block");
			check(underForeignMonitor(pair(17), g -> g.isOnTrip(), "isOnTrip"), "isOnTrip() while the owner holds its monitor - does not block");

			// ---- a plan replaced again and again: a lock-free reader never sees "no step" (the new steps go in before the old go out).
			final AtomicInteger seenEmpty = new AtomicInteger();
			final AtomicInteger seenNullPlayer = new AtomicInteger();
			final AtomicReference<Throwable> readError = new AtomicReference<>();
			final AtomicReference<Throwable> writeError = new AtomicReference<>();
			final java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
			b.setPlan(List.of(step(AiGoals.Action.GO_TOWN, "W0")));
			final Thread writer = new Thread(() ->
			{
				try
				{
					for (int i = 0; i < 20_000; i++)
					{
						b.setPlan(List.of(step(AiGoals.Action.GO_TOWN, "W" + i), step(AiGoals.Action.GO_HOME, "X" + i)));
					}
				}
				catch (Throwable e)
				{
					writeError.set(e);
				}
				finally
				{
					stop.set(true);
				}
			}, "plan-writer");
			final Thread reader = new Thread(() ->
			{
				try
				{
					while (!stop.get())
					{
						if (!b.hasStep())
						{
							seenEmpty.incrementAndGet();
						}
						if (b.stepPlayer() == null)
						{
							seenNullPlayer.incrementAndGet();
						}
					}
				}
				catch (Throwable e)
				{
					readError.set(e);
				}
			}, "plan-reader");
			writer.setDaemon(true);
			reader.setDaemon(true);
			reader.start();
			writer.start();
			writer.join(JOIN_MS * 3);
			stop.set(true);
			reader.join(JOIN_MS);
			check(!writer.isAlive() && !reader.isAlive(), "replace race: writer (20 000 setPlan) and reader finished");
			check((writeError.get() == null) && (readError.get() == null), "replace race: no exception (" + writeError.get() + " / " + readError.get() + ")");
			check(seenEmpty.get() == 0, "replace race: hasStep() never false while a plan is replaced (seen " + seenEmpty.get() + ")");
			check(seenNullPlayer.get() == 0, "replace race: stepPlayer() never null while a plan is replaced (seen " + seenNullPlayer.get() + ")");
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			bad++;
		}
		if (bad == 0)
		{
			System.out.println("GOALS LOCK TEST ALL OK, " + ok);
		}
		else
		{
			System.out.println("GOALS LOCK TEST FAILED: " + bad + " of " + (ok + bad));
			code = 1;
		}
		System.exit(code);
	}
}
