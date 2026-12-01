package org.l2jmobius.gameserver.aibots;

/**
 * Core 01.12 harness: the Seven Signs guide's window (AiSigns.windowStep) - a bot clicks the guide, waits for the window on the next ticks
 * like a player, and only then presses the dungeon's button; a second click if the window did not come, then gives the stop up.
 * No game, no database, no KB: only the pure decision and the Stop record.
 * <p>
 * Build the module (or unpack GameServer.jar) and run: {@code javac -cp <module classes>;L2J_Mobius/build/bin SignsWindowTest.java},
 * {@code java -cp .;<module classes>;L2J_Mobius/build/bin org.l2jmobius.gameserver.aibots.SignsWindowTest}.
 */
public class SignsWindowTest
{
	static int ok;
	static int bad;

	/** Any moment far from 0 (0 means "not clicked yet"). */
	static final long T0 = 1_000_000_000L;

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

	static AiSigns.WindowStep step(long after, long clickedAt, int clicks, boolean windowHere)
	{
		return AiSigns.windowStep(T0 + after, clickedAt, clicks, windowHere);
	}

	public static void main(String[] args)
	{
		// ---- not clicked yet: click, and a window from before our click is not trusted.
		check(step(0, 0, 0, false) == AiSigns.WindowStep.CLICK, "a new stop (not clicked, no window) - click");
		check(step(0, 0, 0, true) == AiSigns.WindowStep.CLICK, "not clicked, an old window is open - click anyway (an old window is not the answer)");

		// ---- clicked, no window yet, within the wait: wait for the next tick (the window comes async).
		check(step(0, T0, 1, false) == AiSigns.WindowStep.WAIT, "clicked 0 ms ago, no window - wait (not press the button at once)");
		check(step(3000, T0, 1, false) == AiSigns.WindowStep.WAIT, "clicked 3000 ms ago (one tick), no window - wait");
		check(step(6000, T0, 1, false) == AiSigns.WindowStep.WAIT, "clicked exactly 6000 ms ago, no window - still wait");

		// ---- the window came: act, even after the wait.
		check(step(1, T0, 1, true) == AiSigns.WindowStep.ACT, "the window came 1 ms after the click - act");
		check(step(3000, T0, 1, true) == AiSigns.WindowStep.ACT, "the window came by the next tick (3000 ms) - act");
		check(step(7000, T0, 1, true) == AiSigns.WindowStep.ACT, "the window is here after the wait (7000 ms) - act");
		check(step(7000, T0, 2, true) == AiSigns.WindowStep.ACT, "the window answered the second click - act");

		// ---- the wait ran out without a window: one more click, then give up.
		check(step(6001, T0, 1, false) == AiSigns.WindowStep.CLICK, "6001 ms, no window, one click so far - click again (the first may be lost)");
		check(step(6001, T0, 2, false) == AiSigns.WindowStep.FAIL, "6001 ms, no window, two clicks - give the stop up");
		check(step(3000, T0, 2, false) == AiSigns.WindowStep.WAIT, "the second click is waited for too");

		// ---- the numbers of the quiz (01.12).
		check(AiSigns.WINDOW_WAIT_MS == 6000L, "the window is waited for 6000 ms");
		check(AiSigns.WINDOW_CLICKS == 2, "at most 2 clicks on one NPC");

		// ---- the Stop record: the old three-argument form (priests, manor, Mammon) needs no window, the guide's does.
		final AiSigns.Stop direct = new AiSigns.Stop("Priest", n -> true, (p, n) -> null);
		check(!direct.window(), "new Stop(name, pred, act) - no window needed");
		final AiSigns.Stop guide = new AiSigns.Stop("Necropolis Guide", n -> true, (p, n) -> null, true);
		check(guide.window(), "new Stop(name, pred, act, true) - waits for the window");

		System.out.println((bad == 0 ? "ALL OK, " : "FAILED " + bad + " of ") + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
