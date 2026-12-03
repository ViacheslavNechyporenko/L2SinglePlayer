package org.l2jmobius.gameserver.aibots;

/**
 * Core 01.12 harness: the Seven Signs guide's window (AiSigns.windowStep) - a bot clicks the guide, waits for the window on the next ticks
 * like a player, and only then presses the dungeon's button; a second click if the window did not come, then gives the stop up.
 * No game, no database, no KB: only the pure decision and the Stop record.
 * <p>
 * Core 01.12b: the dungeon by the working level (AiSignsDungeon.dungeonFit), the next spot of the dungeon zone / empty everywhere
 * (AiHunt.nextDungeonSpot, markEmptyAround), why an outing ends (AiSignsDungeon.outingEnd, endOf), the buffs before an outing
 * (AiSignsDungeon.prepStep), a red name's way to monsters off the town's guards (AiHunt.awayFromTown).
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

	/** The 01.12 rule before Core 01.12b (outingJob by the bare level): -1 or the distance (without the jitter). */
	static int oldFit(int level, int lvlMin, int lvlMax, int median)
	{
		return (lvlMin > (level + 3)) || (lvlMax < (level - 6)) ? -1 : Math.abs(median - (level + 1));
	}

	/**
	 * Core 01.12b: the dungeon by the working level (AiSignsDungeon.dungeonFit). Oleeth of the 01.12 run: Lv 57 with a D weapon (working level 55 -
	 * here 55, as the quiz says), zones of the Lv 50-60 dungeons.
	 */
	static void dungeonChoice()
	{
		final int level = 57;
		final int work = 55;
		// A zone it outgrows at once (Lv 44-53, the dungeon's top 51): the old rule took it, chooseZone / outingTick dropped it right after.
		check(oldFit(level, 44, 53, 50) >= 0, "old rule: Lv 57 takes the Lv 44-53 zone (outgrown at once inside)");
		check(AiSignsDungeon.dungeonFit(level, work, 44, Math.min(53, 51), 50) < 0, "Lv 57 / work 55: no zone it outgrows at once (top 51 + 3 < 57)");
		check(AiSignsDungeon.dungeonFit(level, work, 44, 54, 50) >= 0, "Lv 57 / work 55: a zone with the top 54 still fits (57 <= 54 + 3)");
		check(AiSignsDungeon.dungeonFit(level, work, 44, 53, 50) < 0, "Lv 57 / work 55: the top 53 does not (57 > 56)");
		// Too hard by the working level.
		check(AiSignsDungeon.dungeonFit(level, work, 59, 67, 63) < 0, "Lv 57 / work 55: monsters from Lv 59 - too hard (59 > 55 + 3)");
		check(AiSignsDungeon.dungeonFit(level, work, 58, 67, 62) >= 0, "Lv 57 / work 55: monsters from Lv 58 - still a candidate (58 <= 58)");
		check(oldFit(level, 59, 67, 63) >= 0, "old rule: Lv 57 took monsters from Lv 59-60 too");
		// The zone #608 of the run (Lv 53-60): fits, by the working level.
		check(AiSignsDungeon.dungeonFit(level, work, 53, 60, 57) == 1, "zone Lv 53-60 (median 57): fit |57 - 56| = 1");
		// Harder H (Lv 57-65, median 61) and easier E (Lv 50-58, median 54): the old rule took H, the new one E - with any jitter (0-2).
		final int h = AiSignsDungeon.dungeonFit(level, work, 57, 65, 61);
		final int e = AiSignsDungeon.dungeonFit(level, work, 50, 58, 54);
		check((h == 5) && (e == 2), "fits by the working level: harder H 5, easier E 2 (got " + h + ", " + e + ")");
		check((e + 2) < h, "E with the worst jitter (+2) still beats H - the easier zone is taken");
		check(oldFit(level, 57, 65, 61) < oldFit(level, 50, 58, 54), "old rule (bare level 57) preferred the harder H");
		// Working level = level (good gear): the same as the old rule for the zones it does not outgrow.
		check(AiSignsDungeon.dungeonFit(57, 57, 53, 60, 57) == oldFit(57, 53, 60, 57), "work = level: the same distance as before");
	}

	/** Core 01.12b: the next spot of the dungeon zone / empty everywhere (AiHunt.nextDungeonSpot, markEmptyAround). */
	static void dungeonSpots()
	{
		// The entrance [0] + 6 spots of the zone (the dungeon zones of the KB have 6).
		final int[][] spots =
		{
			{ 0, 0, -8000, 1 },
			{ 500, 0, -8000, 12 },
			{ 3000, 0, -8000, 10 },
			{ 6000, 0, -8000, 8 },
			{ 6000, 4000, -8000, 14 },
			{ 9000, 0, -8000, 24 },
			{ -4000, 0, -8000, 9 }
		};
		final java.util.Set<Integer> failed = new java.util.HashSet<>();
		check(AiHunt.nextDungeonSpot(spots, failed, 0, 0) == 0, "nothing failed - the spot the bot stands at (the entrance)");
		check(AiHunt.markEmptyAround(spots, failed, 0, 0, 1500) == 2, "empty at the entrance - it and the spot 500 away are seen empty (2)");
		check(AiHunt.nextDungeonSpot(spots, failed, 0, 0) == 2, "next: the nearest one left (3000 away), not the zone dropped");
		check(AiHunt.markEmptyAround(spots, failed, 3000, 0, 1500) == 1, "empty at spot 2 - only it is seen (the others 3000+ away)");
		check(AiHunt.nextDungeonSpot(spots, failed, 3000, 0) == 3, "next from spot 2: spot 3 (3000), not 4 (5000) or 6 (7000)");
		check(AiHunt.markEmptyAround(spots, failed, 20_000, 0, 1500) == 1, "no spot in sight - the nearest one left is marked");
		check(failed.contains(5), "... that is spot 5 (9000), the nearest to 20000");
		int walks = 0;
		while ((AiHunt.nextDungeonSpot(spots, failed, 0, 0) >= 0) && (walks < 10))
		{
			final int next = AiHunt.nextDungeonSpot(spots, failed, 0, 0);
			AiHunt.markEmptyAround(spots, failed, spots[next][0], spots[next][1], 1500);
			walks++;
		}
		check((walks == 3) && (failed.size() == spots.length), "the rest (3, 4, 6) walked one by one, then all 7 failed (walks " + walks + ")");
		check(AiHunt.nextDungeonSpot(spots, failed, 0, 0) == -1, "every spot failed - -1: empty everywhere (the outing ends)");
		final java.util.Set<Integer> six = new java.util.HashSet<>(java.util.List.of(0, 1, 2, 3, 4, 5));
		check(AiHunt.nextDungeonSpot(spots, six, 0, 0) == 6, "6 of 7 failed - the last one is next");
	}

	/** Core 01.12b: why the outing ends (AiSignsDungeon.outingEnd from inside, AiSignsDungeon.endOf for an escape to town). */
	static void outingEnds()
	{
		final long until = T0 + 3_600_000L;
		check(AiSignsDungeon.outingEnd(T0, until, 57, 60, true, false) == null, "inside, in time, Lv 57 of 60, open, spots left - stays");
		check(AiSignsDungeon.outingEnd(until + 1, until, 57, 60, true, false) == AiSignsDungeon.OutingEnd.TIME, "the time is over - TIME");
		check(AiSignsDungeon.outingEnd(until, until, 57, 60, true, false) == null, "exactly at the end - still stays");
		check(AiSignsDungeon.outingEnd(T0, until, 64, 60, true, false) == AiSignsDungeon.OutingEnd.OUTGREW, "Lv 64 in a Lv 60 dungeon - OUTGREW");
		check(AiSignsDungeon.outingEnd(T0, until, 63, 60, true, false) == null, "Lv 63 in a Lv 60 dungeon - stays (60 + 3)");
		check(AiSignsDungeon.outingEnd(T0, until, 57, 60, false, false) == AiSignsDungeon.OutingEnd.CLOSED, "closed for the side - CLOSED");
		check(AiSignsDungeon.outingEnd(T0, until, 57, 60, true, true) == AiSignsDungeon.OutingEnd.EMPTY, "every spot empty - EMPTY (out like at the time's end)");
		check(AiSignsDungeon.outingEnd(until + 1, until, 64, 60, true, true) == AiSignsDungeon.OutingEnd.OUTGREW, "outgrown and over - OUTGREW first");
		check(AiSignsDungeon.endOf("PANIC: still chased after 15 s, Scroll of Escape used") == AiSignsDungeon.OutingEnd.PANIC, "SoE of the panic run - PANIC");
		check(AiSignsDungeon.endOf("PANIC: HP 10%, still chased, no Scroll of Escape - /unstuck (/unstuck)") == AiSignsDungeon.OutingEnd.PANIC, "/unstuck of the panic run - PANIC");
		check(AiSignsDungeon.endOf("отступает от Lilim Priest, Scroll of Escape used") == AiSignsDungeon.OutingEnd.PANIC, "SoE away from a stronger enemy - PANIC");
		check(AiSignsDungeon.endOf("town trip ESCAPE step (town 30000 away), Scroll of Escape used") == AiSignsDungeon.OutingEnd.TRIP, "SoE of a town trip - TRIP");
		check(AiSignsDungeon.endOf("N1 watchdog: no progress for 14 min, Scroll of Escape used") == AiSignsDungeon.OutingEnd.OTHER, "the watchdog's SoE - OTHER");
		check(AiSignsDungeon.endOf(null) == AiSignsDungeon.OutingEnd.OTHER, "no reason - OTHER");
		check("empty everywhere".equals(AiSignsDungeon.OutingEnd.EMPTY.key) && "time is over".equals(AiSignsDungeon.OutingEnd.TIME.key), "debug words of the ends (OUTING END <key>)");
	}

	/** Core 01.12b (quiz round 3): the buffs before an outing (AiSignsDungeon.prepStep) on every branch; {@code shop} counts its calls. */
	static void prepSteps()
	{
		final int[] calls = new int[1];
		final java.util.function.BooleanSupplier starts = () -> ++calls[0] > 0;
		final java.util.function.BooleanSupplier none = () -> ++calls[0] < 0;
		final AiSignsDungeon.PrepStep wait = AiSignsDungeon.PrepStep.WAIT;
		final AiSignsDungeon.PrepStep go = AiSignsDungeon.PrepStep.GO;
		final AiSignsDungeon.PrepStep later = AiSignsDungeon.PrepStep.POSTPONE;
		calls[0] = 0;
		check((AiSignsDungeon.prepStep(true, false, 5, false, starts) == wait) && (calls[0] == 0), "a deal runs - wait, no new shopping");
		check(AiSignsDungeon.prepStep(false, false, 5, false, starts) == wait, "5 missing, a seller in town - a deal started now: wait");
		check(AiSignsDungeon.prepStep(false, false, 0, false, starts) == wait, "the set on it, a dancer / renewal in town - bought first: wait");
		check(AiSignsDungeon.prepStep(false, false, 0, false, none) == go, "the set on it, nobody adds anything - go to the guide");
		check(AiSignsDungeon.prepStep(false, false, 3, true, none) == go, "3 missing, bought a deal, nobody in town adds more - go");
		check(AiSignsDungeon.prepStep(false, false, 3, false, none) == later, "3 missing, nothing bought, nobody sells - postponed");
		calls[0] = 0;
		check((AiSignsDungeon.prepStep(false, true, 3, false, starts) == later) && (calls[0] == 0), "10 min up / left the town, nothing bought - postponed, no new deal");
		check(AiSignsDungeon.prepStep(false, true, 3, true, starts) == go, "time up after a purchase - go");
		calls[0] = 0;
		check((AiSignsDungeon.prepStep(true, true, 0, false, starts) == later) && (calls[0] == 0), "time up, a deal still running - postponed (the deal plays out, no guide's job beside it)");
		check(AiSignsDungeon.prepStep(true, true, 3, true, starts) == later, "time up, a deal still running, bought before - postponed too");
	}

	/** Core 01.12b (bug #1, the guards' loop): a red name's way to monsters keeps off the town (AiHunt.awayFromTown). */
	static void karmaWay()
	{
		// The town point at 0,0; the bot revived at a chaotic point 3000 east of it.
		check(AiHunt.awayFromTown(3000, 0, 9000, 0, 0, 0, 4000), "a spot further east - away from the town");
		check(AiHunt.awayFromTown(3000, 0, 3000, 8000, 0, 0, 4000), "a spot to the north, round the town - the way stays 3000 off");
		check(!AiHunt.awayFromTown(3000, 0, -9000, 0, 0, 0, 4000), "a spot on the far side - the way crosses the town (guards)");
		check(!AiHunt.awayFromTown(3000, 0, -2000, 6000, 0, 0, 4000), "a spot north-west - the way comes nearer the town than the bot");
		check(AiHunt.awayFromTown(10_000, 0, 6000, 0, 0, 0, 4000), "far from town (10000): a spot 6000 off still keeps the 4000 circle");
		check(!AiHunt.awayFromTown(10_000, 0, 3000, 0, 0, 0, 4000), "far from town: a spot inside the 4000 circle - not away");
		check(AiHunt.awayFromTown(3000, 0, 3000, 0, 0, 0, 4000), "the spot right here - away (no walk)");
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

		dungeonChoice();
		dungeonSpots();
		outingEnds();
		prepSteps();
		karmaWay();

		System.out.println((bad == 0 ? "ALL OK, " : "FAILED " + bad + " of ") + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
