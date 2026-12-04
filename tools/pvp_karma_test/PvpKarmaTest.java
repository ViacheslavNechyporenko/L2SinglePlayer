package org.l2jmobius.gameserver.aibots;

/**
 * Core 03.12 harness (user quiz 03.12): the pure rules of the PvP chains, the red names and the death drop - who helps (losing), whom a
 * kill gives karma (white), the wash level and zone, the spare supplies, the hand-back of a friend's thing, the 30 minutes on the ground,
 * the numbers of the quiz. No game, no database, no KB.
 * <p>
 * Run: {@code javac -cp <module classes>;<core classes> PvpKarmaTest.java}, {@code java -cp <module classes>;<core classes>;.
 * org.l2jmobius.gameserver.aibots.PvpKarmaTest}.
 */
public class PvpKarmaTest
{
	static int ok;
	static int bad;

	static final long MIN = 60_000L;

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

	public static void main(String[] args)
	{
		// ---- who helps: only while the ally is losing (HP below 50 % or more enemies than its own).
		check(!AiCombat.losing(90, 1, 1), "1 on 1 at 90 % HP - holds its own, nobody comes");
		check(!AiCombat.losing(50, 1, 1), "1 on 1 at 50 % HP - still holds");
		check(AiCombat.losing(49, 1, 1), "1 on 1 at 49 % HP - losing, the party / clan comes");
		check(AiCombat.losing(100, 2, 1), "2 on 1 at full HP - losing (outnumbered)");
		check(!AiCombat.losing(100, 2, 2), "2 on 2 - even, nobody comes");
		check(AiCombat.losing(100, 3, 2), "3 on 2 - losing");
		check(AiCombat.LOSING_HP_PCT == 50, "the HP mark is 50 %");

		// ---- white: a kill gives karma - no flag, no karma, no war both ways, no PvP / siege zone.
		check(AiCombat.white(0, 0, false, false), "no flag, no karma - white");
		check(!AiCombat.white(0, 1, false, false), "flagged (purple) - not white");
		check(!AiCombat.white(120, 0, false, false), "a red name - not white");
		check(!AiCombat.white(0, 0, true, false), "a war both ways - not white (a PvP kill)");
		check(!AiCombat.white(0, 0, false, true), "a PvP / siege zone - not white");
		check(AiCombat.WHITE_GRACE_MS == 8_000, "a white target answers the first hit within 8 s");
		check(AiCombat.WHITE_LOW_HP_PCT == 25, "a white target below 25 % is not hit any more");
		check(AiCombat.WHITE_LEFT_MS == (30 * MIN), "no second first hit on a silent white target for 30 min");

		// ---- red names: one hunt in 30 minutes.
		check(AiCombat.RED_HUNT_GAP_MS == (30 * MIN), "one hunt on a red name per bot in 30 min");

		// ---- the length of a fight (quiz 03.12: 5 min and 1 death, a conflict 10 min).
		check(AiFeud.ROUND_MS == (5 * MIN), "a round of a fight over a place - 5 min at most (Core 04.12: rounds, AiFeud - FeudTest)");
		check(AiConflict.DEATHS == 1, "one death from a side - it gives way");
		check(AiConflict.MAX_CONFLICT_MS == (10 * MIN), "a conflict - 10 min at most");

		// ---- the wash level: the working level, never below the level -6, at most +2; supplies out - at most the level -4, not below -7.
		check(AiKarma.washLevel(70, 70, false) == 70, "Lv 70, work 70 - washes at 70");
		check(AiKarma.washLevel(70, 58, false) == 64, "Lv 70, work 58 (gear behind) - washes at 64, not 58 (grey-ish)");
		check(AiKarma.washLevel(70, 74, false) == 72, "Lv 70, work 74 - at most 72");
		check(AiKarma.washLevel(70, 70, true) == 66, "supplies out - 66 (the level -4)");
		check(AiKarma.washLevel(70, 58, true) == 64, "supplies out, work 58 - 64 (not below the level -6 of the normal wash)");
		check(AiKarma.washLevel(5, 1, false) == 1, "Lv 5 - never below 1");

		// ---- the wash zone: as AiRoutes.fits for the wash level, never grey (median 10+ below the level).
		check(AiKarma.washZone(70, 66, 70, 70), "median 70, min 66 for Lv 70 / wash 70 - fits");
		check(!AiKarma.washZone(58, 55, 70, 70), "median 58 for Lv 70 - too low for wash 70");
		check(AiKarma.washZone(62, 58, 70, 64), "median 62 for Lv 70 / wash 64 - fits");
		check(!AiKarma.washZone(60, 58, 70, 62), "median 60 for Lv 70 - grey (10 below), never");
		check(AiKarma.washZone(61, 58, 70, 62), "median 61 for Lv 70 - 9 below, still gives exp");
		check(!AiKarma.washZone(75, 70, 70, 70), "median 75 for wash 70 - too strong");
		check(!AiKarma.washZone(70, 75, 70, 70), "the weakest monster 75 for wash 70 - too strong");

		// ---- the spare supplies of a donor.
		check(AiKarma.spare(1000, true) == 500, "uses it itself - gives half");
		check(AiKarma.spare(1000, false) == 1000, "does not use it - gives all");
		check(AiKarma.spare(1, true) == 0, "one of its own - keeps it");

		// ---- a friend's thing: honor against greed, the party / clan, affinity.
		check(AiPkDrop.returns(0.5, 0.5, 30, true), "even character, a clanmate, affinity 30 - gives it back");
		check(!AiPkDrop.returns(0.3, 0.8, 30, false), "greedy, a friend of another clan - keeps it");
		check(AiPkDrop.returns(0.8, 0.2, 0, false), "honest, a friend - gives it back");
		check(!AiPkDrop.returns(0.2, 0.6, 25, true), "greedy clanmate, small affinity - keeps it");
		check(AiPkDrop.returns(0.2, 0.6, 100, true), "greedy clanmate but a close friend (affinity 100) - gives it back");

		// ---- 30 minutes on the ground.
		final long t0 = 1_000_000_000L;
		check(!AiPkDrop.expired(t0, t0 + (29 * MIN)), "29 min on the ground - still there");
		check(AiPkDrop.expired(t0, t0 + (31 * MIN)), "31 min on the ground - removed");
		check(AiPkDrop.KEEP_MS == (30 * MIN), "the drop of a player's death lies 30 min");

		System.out.println((bad == 0 ? "ALL OK, " : "FAILED " + bad + " of ") + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
