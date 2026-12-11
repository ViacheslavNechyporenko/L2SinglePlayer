package org.l2jmobius.gameserver.aibots;

/**
 * Owner report 11.12 (quiz 11.12) harness: "sweep until the result" - the pure decision of one sweep step (AiReflex.sweepStep) on numbers.
 * The quiz rules: the bot walks to the corpse and orders Sweeper again until the corpse is swept or gone; monsters on the bot do not stop
 * the sweep, except below 40% HP with a monster on it (fight back first, the corpse stays in the queue); no order while another cast is on;
 * no entry lives longer than the hard ceiling; an unreachable corpse is dropped within a few seconds. No game, no database, no KB.
 * <p>
 * Run: {@code tools\sweep_test\run.ps1} (compiles the module with JDK 27 against server\libs).
 */
public class SweepTest
{
	static int ok;
	static int bad;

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

	/** Facts of a healthy bot next to a fresh spoiled corpse, in range, nothing cast; each case changes a field. */
	static final class F
	{
		boolean botDead;
		boolean corpseGone;
		boolean sweepActive = true;
		boolean corpseOld;
		long ageMs = 1000;
		double distance = 30;
		double reach = 56; // Sweeper cast range 20 + two collision radii.
		boolean lowRoom;
		boolean mpShort;
		int orders;
		long sinceOrderMs = Long.MAX_VALUE;
		boolean busy;
		double hpRatio = 1.0;
		boolean underAttack;
		boolean canAct = true;
		boolean rooted;
		boolean castBusy;
		long walkMs;
		long stallMs;

		AiReflex.SweepFacts facts()
		{
			return new AiReflex.SweepFacts(botDead, corpseGone, sweepActive, corpseOld, ageMs, distance, reach, lowRoom, mpShort, orders, sinceOrderMs, busy, hpRatio, underAttack, canAct, rooted, castBusy, walkMs, stallMs);
		}

		AiReflex.SweepStep step()
		{
			return AiReflex.sweepStep(facts()).step();
		}
	}

	static AiReflex.SweepStep step(java.util.function.Consumer<F> change)
	{
		final F f = new F();
		change.accept(f);
		return f.step();
	}

	public static void main(String[] args)
	{
		try
		{
			run();
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			bad++;
		}
		if (bad == 0)
		{
			System.out.println("SWEEP TEST ALL OK, " + ok);
			System.exit(0);
		}
		System.out.println("SWEEP TEST FAILED: " + bad + " of " + (ok + bad));
		System.exit(1);
	}

	static void run()
	{
		// ---- the constants of the quiz.
		check(AiReflex.SWEEP_FIGHT_HP == 0.4, "the fight-back threshold is 40% HP (quiz 11.12)");
		check(AiReflex.SWEEP_MAX_MS <= 20_000, "the hard ceiling of an entry is at most 20 s");
		check(AiReflex.SWEEP_ORDER_MS > AiReflex.SWEEP_STEP_MS, "orders are not given every step");
		check((AiReflex.SWEEP_STALL_MS + AiReflex.SWEEP_STEP_MS) <= 5000, "an unreachable corpse holds the bot a few seconds at most");

		// ---- the base case: in range, nothing on - the order.
		check(new F().step() == AiReflex.SweepStep.ORDER, "a spoiled corpse in range, nothing cast - ORDER");
		check(step(f -> f.distance = f.reach) == AiReflex.SweepStep.ORDER, "exactly at the reach - ORDER");
		check(step(f -> f.distance = 400) == AiReflex.SweepStep.WALK, "out of range - WALK (the bot walks itself)");

		// ---- the corpse not fit: out of the queue.
		check(step(f -> f.botDead = true) == AiReflex.SweepStep.DROP, "the bot is dead - DROP");
		check(step(f -> f.corpseGone = true) == AiReflex.SweepStep.DROP, "the corpse is gone - DROP");
		check(step(f -> f.corpseOld = true) == AiReflex.SweepStep.DROP, "the corpse is too old - DROP");
		check(step(f -> f.distance = AiReflex.SWEEP_MAX_RANGE + 1) == AiReflex.SweepStep.DROP, "farther than the max range - DROP");
		check(step(f -> f.distance = AiReflex.SWEEP_MAX_RANGE) == AiReflex.SweepStep.WALK, "at the max range - still walked to");
		check(step(f -> f.lowRoom = true) == AiReflex.SweepStep.DROP, "low on bag room - DROP (as the spoil)");
		check(step(f -> f.mpShort = true) == AiReflex.SweepStep.DROP, "no MP for Sweeper - DROP");
		check(step(f -> f.ageMs = AiReflex.SWEEP_MAX_MS + 1) == AiReflex.SweepStep.DROP, "over the hard ceiling - DROP");
		check(step(f ->
		{
			f.ageMs = AiReflex.SWEEP_MAX_MS + 1;
			f.busy = true;
		}) == AiReflex.SweepStep.DROP, "a postponed corpse over the ceiling - DROP (no entry lives longer)");
		check(step(f ->
		{
			f.corpseGone = true;
			f.busy = true;
		}) == AiReflex.SweepStep.DROP, "a corpse gone while fighting - DROP, not LATER");

		// ---- swept / nothing to sweep (the spoil is counted after the death event).
		check(step(f ->
		{
			f.sweepActive = false;
			f.ageMs = AiReflex.SWEEP_GRACE_MS - 1;
		}) == AiReflex.SweepStep.WAIT, "no spoil yet right after the death - WAIT (rewards not counted)");
		check(step(f ->
		{
			f.sweepActive = false;
			f.ageMs = AiReflex.SWEEP_GRACE_MS + 1;
		}) == AiReflex.SweepStep.DROP, "no spoil after the grace, no order - DROP (empty / swept by a mate)");
		check(step(f ->
		{
			f.sweepActive = false;
			f.orders = 2;
			f.sinceOrderMs = 600;
		}) == AiReflex.SweepStep.DONE, "the spoil is gone after our orders - DONE");

		// ---- the orders: repeated with a pause, a limit.
		check(step(f ->
		{
			f.orders = 1;
			f.sinceOrderMs = AiReflex.SWEEP_ORDER_MS - 1;
		}) == AiReflex.SweepStep.WAIT, "in the order pause - WAIT");
		check(step(f ->
		{
			f.orders = 1;
			f.sinceOrderMs = AiReflex.SWEEP_ORDER_MS;
		}) == AiReflex.SweepStep.ORDER, "the pause is over, the corpse not swept - ORDER again");
		check(step(f ->
		{
			f.orders = AiReflex.SWEEP_MAX_ORDERS;
			f.sinceOrderMs = AiReflex.SWEEP_ORDER_MS - 1;
		}) == AiReflex.SweepStep.WAIT, "the last order is still in its pause - WAIT");
		check(step(f ->
		{
			f.orders = AiReflex.SWEEP_MAX_ORDERS;
			f.sinceOrderMs = AiReflex.SWEEP_ORDER_MS;
		}) == AiReflex.SweepStep.DROP, "all orders spent without a sweep - DROP");

		// ---- quiz 11.12 point 2: monsters on the bot.
		check(step(f ->
		{
			f.underAttack = true;
			f.hpRatio = 0.9;
		}) == AiReflex.SweepStep.ORDER, "a monster on the bot at 90% HP - the sweep at once (ORDER)");
		check(step(f ->
		{
			f.underAttack = true;
			f.hpRatio = 0.4;
		}) == AiReflex.SweepStep.ORDER, "a monster on the bot at exactly 40% HP - the sweep at once");
		check(step(f ->
		{
			f.underAttack = true;
			f.hpRatio = 0.39;
		}) == AiReflex.SweepStep.LATER, "a monster on the bot below 40% HP - LATER (fights back first)");
		check(step(f ->
		{
			f.underAttack = false;
			f.hpRatio = 0.2;
		}) == AiReflex.SweepStep.ORDER, "low HP but nothing on the bot - the sweep");
		check(step(f ->
		{
			f.underAttack = true;
			f.hpRatio = 0.9;
			f.distance = 600;
		}) == AiReflex.SweepStep.WALK, "a monster on the bot at 90% HP, corpse away - walks to it");
		check(step(f -> f.busy = true) == AiReflex.SweepStep.LATER, "fleeing / an AiCombat fight - LATER");

		// ---- what the bot cannot do now: wait, keep the corpse.
		check(step(f -> f.canAct = false) == AiReflex.SweepStep.WAIT, "stunned / asleep / paralysed - WAIT");
		check(step(f -> f.castBusy = true) == AiReflex.SweepStep.WAIT, "another cast on / a skill queued - WAIT, no Sweeper into the queue");
		check(step(f ->
		{
			f.castBusy = true;
			f.distance = 600;
		}) == AiReflex.SweepStep.WAIT, "a cast on out of range - WAIT, no walk that breaks the cast");
		check(step(f ->
		{
			f.rooted = true;
			f.distance = 600;
		}) == AiReflex.SweepStep.WAIT, "rooted out of range - WAIT");
		check(step(f -> f.rooted = true) == AiReflex.SweepStep.ORDER, "rooted in range - ORDER (no walk needed)");

		// ---- an unreachable corpse.
		check(step(f ->
		{
			f.distance = 600;
			f.walkMs = AiReflex.SWEEP_WALK_MS + 1;
		}) == AiReflex.SweepStep.DROP, "walked over the walk budget - DROP");
		check(step(f ->
		{
			f.distance = 600;
			f.stallMs = AiReflex.SWEEP_STALL_MS + 1;
		}) == AiReflex.SweepStep.DROP, "no progress while walking - DROP (no way)");
		check(step(f ->
		{
			f.distance = 600;
			f.stallMs = AiReflex.SWEEP_STALL_MS;
		}) == AiReflex.SweepStep.WALK, "progress stalled not long yet - WALK");

		// ---- reasons are given for every drop (the debug line "SWEEP dropped: <reason>").
		final F dropped = new F();
		dropped.lowRoom = true;
		final String reason = AiReflex.sweepStep(dropped.facts()).reason();
		check((reason != null) && !reason.isEmpty(), "a DROP carries a reason (" + reason + ")");

		// ---- timeline: the corpse does not get swept at the first orders - ordered again until it is (quiz point 1).
		simulateUntilSwept();
		// ---- timeline: a corpse behind a wall - dropped within a few seconds of walking.
		simulateUnreachable();
		// ---- timeline: below 40% HP with a monster on the bot, the sweep waits; the bot heals - the corpse is swept.
		simulateFightFirst();
	}

	/** Steps of 300 ms: the first two casts do not sweep (another bot's cast queued, a miss), the third does. */
	static void simulateUntilSwept()
	{
		final F f = new F();
		f.distance = 300;
		long t = 0;
		long lastOrder = -1;
		long castEnd = -1;
		boolean pauseKept = true;
		AiReflex.SweepStep s = null;
		for (int i = 0; i < 60; i++)
		{
			f.ageMs = 1000 + t;
			f.castBusy = t < castEnd;
			f.sinceOrderMs = f.orders == 0 ? Long.MAX_VALUE : t - lastOrder;
			s = f.step();
			if ((s == AiReflex.SweepStep.DONE) || (s == AiReflex.SweepStep.DROP))
			{
				break;
			}
			if (s == AiReflex.SweepStep.WALK)
			{
				f.distance = Math.max(0, f.distance - 50); // 50 units a step.
			}
			else if (s == AiReflex.SweepStep.ORDER)
			{
				if ((lastOrder >= 0) && ((t - lastOrder) < AiReflex.SWEEP_ORDER_MS))
				{
					pauseKept = false;
				}
				f.orders++;
				lastOrder = t;
				castEnd = t + 500; // Sweeper hit time.
				if (f.orders == 3)
				{
					f.sweepActive = false; // The third cast sweeps.
				}
			}
			t += AiReflex.SWEEP_STEP_MS;
		}
		check(s == AiReflex.SweepStep.DONE, "timeline: walked, ordered again, swept - DONE (" + s + ")");
		check(f.orders == 3, "timeline: swept after 3 orders (" + f.orders + ")");
		check(pauseKept, "timeline: the order pause was kept between orders");
		check(t < AiReflex.SWEEP_MAX_MS, "timeline: done within the ceiling (" + t + " ms)");
	}

	/** Steps of 300 ms walking without getting closer. */
	static void simulateUnreachable()
	{
		final F f = new F();
		f.distance = 500;
		long t = 0;
		AiReflex.SweepStep s = null;
		while (t < AiReflex.SWEEP_MAX_MS)
		{
			f.ageMs = 1000 + t;
			f.walkMs = t;
			f.stallMs = t; // Never closer.
			s = f.step();
			if (s != AiReflex.SweepStep.WALK)
			{
				break;
			}
			t += AiReflex.SWEEP_STEP_MS;
		}
		check(s == AiReflex.SweepStep.DROP, "unreachable: dropped (" + s + ")");
		check(t <= (AiReflex.SWEEP_STALL_MS + AiReflex.SWEEP_STEP_MS), "unreachable: dropped after " + t + " ms of walking");
	}

	/** Below 40% HP with a monster on the bot: LATER while it lasts, the sweep after the monster died. */
	static void simulateFightFirst()
	{
		final F f = new F();
		f.underAttack = true;
		f.hpRatio = 0.3;
		final AiReflex.SweepStep during = f.step();
		f.underAttack = false; // The monster died; HP still low.
		final AiReflex.SweepStep after = f.step();
		check((during == AiReflex.SweepStep.LATER) && (after == AiReflex.SweepStep.ORDER), "fight first: LATER under the monster, ORDER after it (" + during + " -> " + after + ")");
	}
}
