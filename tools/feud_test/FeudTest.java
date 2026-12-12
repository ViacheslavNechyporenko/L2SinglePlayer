package org.l2jmobius.gameserver.aibots;

/**
 * Core 04.12 harness (user quiz 04.12): the pure rules of the 04.12 fixes - the rounds and the end of a fight over a place (AiFeud, AiFeudMuster), the
 * cursed weapons (AiCursed), the red names at the guards and the forced karma reset (AiKarma), the hand-back of a friend's things and the
 * check of the death place (AiPkDrop), the flee point and "kill first or run" before a Scroll of Escape (AiHunt). No game, no database,
 * no KB.
 * <p>
 * Run: {@code javac -d <out> -cp <module classes>;<core classes> FeudTest.java}, {@code java -cp <out>;<module classes>;<core classes>
 * org.l2jmobius.gameserver.aibots.FeudTest}.
 */
public class FeudTest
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
		// ---- the numbers of the quiz (rounds 3-4).
		check(AiFeud.ROUND_MS == (5 * MIN), "a round - 5 min at most");
		check(AiFeud.NO_WINNER_MS == (10 * MIN), "10 min without a round's winner - a draw");
		check(AiFeud.FEUD_MS == (20 * MIN), "the whole feud - 20 min");
		check((AiFeud.FREE_MIN_MS == (20 * MIN)) && (AiFeud.FREE_MAX_MS == (60 * MIN)), "Lv 70+ with A / S - 20-60 min");
		check(AiFeud.LOST_IN_A_ROW == 2, "2 rounds lost in a row - the side leaves");
		check(AiFeudMuster.GATHER_MS == (5 * MIN), "the gathering waits 5 min at most");
		check(AiConflict.AWAY_MS == (60 * MIN), "the losers leave for an hour");

		// ---- a round: nobody standing, or more deaths at the time limit; equal - a draw that does not count.
		check(AiFeud.roundLoser(0, 3, 1, 0, false) == 1, "side a has nobody at the place - a lost the round");
		check(AiFeud.roundLoser(2, 0, 0, 2, false) == 2, "side b has nobody at the place - b lost it");
		check(AiFeud.roundLoser(2, 2, 3, 0, false) == AiFeud.NONE, "both stand, time not up - goes on whatever the deaths");
		check(AiFeud.roundLoser(2, 2, 2, 1, true) == 1, "time up - more deaths lost (a)");
		check(AiFeud.roundLoser(2, 2, 0, 1, true) == 2, "time up - more deaths lost (b)");
		check(AiFeud.roundLoser(2, 2, 1, 1, true) == AiFeud.DRAW, "time up, equal deaths - a draw");
		check(AiFeud.roundLoser(0, 0, 1, 1, false) == AiFeud.GONE, "nobody of either side at the place, equal deaths - the round waits");
		check(AiFeud.roundLoser(0, 0, 2, 1, false) == 1, "nobody at the place, a lost more - a lost it");

		// ---- the lost rounds in a row; a draw does not count.
		int[] st = AiFeud.streakAfter(0, 0, 1);
		check((st[0] == 1) && (st[1] == 1), "the first lost round of a - 1 in a row");
		st = AiFeud.streakAfter(st[0], st[1], 1);
		check((st[0] == 1) && (st[1] == AiFeud.LOST_IN_A_ROW), "a lost again - 2 in a row, a leaves");
		st = AiFeud.streakAfter(1, 1, 2);
		check((st[0] == 2) && (st[1] == 1), "a lost, then b - the count starts again for b");

		// ---- the draw and the length of the feud.
		final long t0 = 1_000_000_000L;
		check(!AiFeud.drawOver(t0, t0 + (9 * MIN)), "9 min of fighting without a winner - not yet");
		check(AiFeud.drawOver(t0, t0 + (10 * MIN)), "10 min - a draw");
		check(!AiFeud.drawOver(0, t0 + (60 * MIN)), "between rounds (0) - never");
		check(AiFeud.feudMs(false, 0.9) == (20 * MIN), "not both strong - 20 min whatever the roll");
		check(AiFeud.feudMs(true, 0) == (20 * MIN), "both strong, roll 0 - 20 min");
		check(AiFeud.feudMs(true, 0.5) == (40 * MIN), "both strong, roll 0.5 - 40 min");
		check(AiFeud.feudMs(true, 1.0) == (60 * MIN), "both strong, roll 1 - 60 min");

		// ---- who leaves after a draw / the time limit: more losses, equal - the one that came.
		check(AiFeud.leaver(3, 1, 2) == 1, "a lost 3, b 1 - a leaves");
		check(AiFeud.leaver(1, 4, 1) == 2, "b lost more - b leaves");
		check(AiFeud.leaver(2, 2, 2) == 2, "equal - the newcomer b leaves");
		check(AiFeud.leaver(2, 2, 1) == 1, "equal - the newcomer a leaves");

		// ---- the fallen: alone against one not stronger, else the party and the clan.
		check(AiFeudMuster.revengeAlone(1, 40, 40), "one enemy of its level - alone");
		check(AiFeudMuster.revengeAlone(1, 40, 42), "one enemy 2 levels above - alone (not weaker)");
		check(!AiFeudMuster.revengeAlone(1, 40, 43), "one enemy 3 levels above - calls its people");
		check(!AiFeudMuster.revengeAlone(2, 50, 30), "a group - calls its people whatever the levels");
		check(AiFeudMuster.clanHelpers(3, 2) == 2, "3 enemies, 2 of the party - 2 clanmates (one more than them)");
		check(AiFeudMuster.clanHelpers(1, 3) == 0, "1 enemy, 3 of the party - no clanmates");
		check(AiFeudMuster.clanHelpers(9, 1) == AiFeudMuster.CLAN_HELP_MAX, "9 enemies alone - at most " + AiFeudMuster.CLAN_HELP_MAX + " clanmates");

		// ---- the gathering: all here or 5 min, buffs 20-90 s, then off together.
		check(AiFeudMuster.nextPhase(AiFeudMuster.Phase.GATHER, false, 4 * MIN, false, 0) == AiFeudMuster.Phase.GATHER, "gathering, not all here, 4 min - waits");
		check(AiFeudMuster.nextPhase(AiFeudMuster.Phase.GATHER, true, 30_000, false, 0) == AiFeudMuster.Phase.BUFF, "all here - the buffs");
		check(AiFeudMuster.nextPhase(AiFeudMuster.Phase.GATHER, false, 5 * MIN, false, 0) == AiFeudMuster.Phase.BUFF, "5 min - the buffs with those who came");
		check(AiFeudMuster.nextPhase(AiFeudMuster.Phase.BUFF, true, 0, false, 10_000) == AiFeudMuster.Phase.BUFF, "buffs 10 s - the party buffer still casts");
		check(AiFeudMuster.nextPhase(AiFeudMuster.Phase.BUFF, true, 0, false, 20_000) == AiFeudMuster.Phase.GO, "buffs 20 s, no deal - off");
		check(AiFeudMuster.nextPhase(AiFeudMuster.Phase.BUFF, true, 0, true, 60_000) == AiFeudMuster.Phase.BUFF, "a buff deal runs - waits");
		check(AiFeudMuster.nextPhase(AiFeudMuster.Phase.BUFF, true, 0, true, 90_000) == AiFeudMuster.Phase.GO, "90 s - off even with a deal running");

		// ---- the cursed weapons (round 1).
		check(AiCursed.HOLDER_RANGE == 3000, "the holder attacks everyone within 3000");
		check(AiCursed.waveSize(0) == 0, "nobody fits - no hunters");
		check(AiCursed.waveSize(1) == 1, "one fits - it goes");
		check(AiCursed.waveSize(8) == 2, "8 fit - a quarter, 2");
		check(AiCursed.waveSize(10) == 3, "10 fit - a quarter rounded up, 3");
		check(AiCursed.strongEnough(55, 60), "Lv 55 for a holder of 60 - strong enough (5 below)");
		check(!AiCursed.strongEnough(54, 60), "Lv 54 for a holder of 60 - too weak");
		check(AiCursed.huntMs(0) == (15 * MIN), "a hunt of 15 min at least");
		check(AiCursed.huntMs(0.999999) <= (30 * MIN), "a hunt of 30 min at most");
		check(AiCursed.wish(1, 1, 1) == 1.0, "brave, aggressive, greedy - wants it most");
		check(AiCursed.wish(0, 0, 0) == 0.0, "none of it - does not want");
		check(AiCursed.waveDue(0, t0, false), "no wave yet - one now");
		check(!AiCursed.waveDue(t0, t0 + (30 * MIN), false), "30 min after a wave, the same holder - not yet");
		check(AiCursed.waveDue(t0, t0 + (45 * MIN), false), "45 min - the next wave");
		check(AiCursed.waveDue(t0, t0 + (15 * MIN), true), "a new holder - a wave after 15 min");

		// ---- the cursed weapons, owner 10.12: level 21+ only (the core's PlayableAI rule).
		check(AiCursed.MIN_LEVEL == 21, "the lowest level for the sword and the hunt - 21");
		check(!AiCursed.strongEnough(20, 15), "Lv 20 does not hunt even a holder of 15");
		check(AiCursed.strongEnough(21, 15), "Lv 21 hunts a holder of 15");
		check(AiCursed.strongEnough(21, 26), "Lv 21 hunts a holder of 26 (5 below)");
		check(!AiCursed.strongEnough(21, 27), "Lv 21 does not hunt a holder of 27 (6 below)");
		check(!AiCursed.mayPickup(20), "Lv 20 leaves the sword on the ground");
		check(AiCursed.mayPickup(21), "Lv 21 picks the sword up");
		check(!AiCursed.mayPickup(1), "Lv 1 leaves the sword on the ground");

		// ---- the cursed weapons, owner 10.12: the holder in a peace zone.
		check(AiCursed.PEACE_COWARD_MS == (5 * MIN), "5 min in a peace zone - a coward");
		check((AiCursed.TAUNT_MIN_MS == 30_000L) && (AiCursed.TAUNT_MAX_MS == 80_000L), "a taunt every 30-80 s");
		check((AiCursed.SPOT_MIN_MS == 8_000L) && (AiCursed.SPOT_MAX_MS == 15_000L), "a new spot every 8-15 s");
		check((AiCursed.SPOT_MIN_RANGE == 150) && (AiCursed.SPOT_MAX_RANGE == 400), "a spot 150-400 from the holder");
		check((AiCursed.tauntGapMs(0) == 30_000L) && (AiCursed.tauntGapMs(0.999999) <= 80_000L) && (AiCursed.tauntGapMs(0.999999) >= 79_000L), "taunt gap: roll 0 - 30 s, roll ~1 - 80 s");
		check((AiCursed.spotGapMs(0) == 8_000L) && (AiCursed.spotGapMs(1) == 15_000L), "spot gap: 8 s - 15 s");
		check((AiCursed.spotRange(0) == 150) && (AiCursed.spotRange(1) == 400), "spot range: 150 - 400");
		check(Math.abs(AiCursed.spotAngle("Orard", 0.5) - AiCursed.spotAngle("Orard", 0.5)) < 1e-9, "the same name and roll - the same angle");
		check(Math.abs(AiCursed.spotAngle("Orard", 1) - AiCursed.spotAngle("Orard", 0)) <= Math.toRadians(2 * AiCursed.SPOT_JITTER_DEG) + 1e-9, "the jitter keeps the angle within its sector");
		int sectors = 0;
		final java.util.Set<Integer> seen = new java.util.HashSet<>();
		for (String n : new String[]
		{
			"Orard",
			"Lirien",
			"Gortag",
			"Thalia",
			"Brannok",
			"Sefira"
		})
		{
			if (seen.add((int) Math.toDegrees(AiCursed.spotAngle(n, 0.5)) / 30))
			{
				sectors++;
			}
		}
		check(sectors >= 3, "six hunters stand in " + sectors + " different 30-degree sectors - around the holder, not in a line");
		check(AiCursed.TAUNTS.length >= 20, "taunts: " + AiCursed.TAUNTS.length + " (at least 20)");
		check(AiCursed.FAREWELLS.length >= 5, "farewells: " + AiCursed.FAREWELLS.length + " (at least 5)");
		check(new java.util.HashSet<>(java.util.Arrays.asList(AiCursed.TAUNTS)).size() == AiCursed.TAUNTS.length, "all taunts differ");
		check(new java.util.HashSet<>(java.util.Arrays.asList(AiCursed.FAREWELLS)).size() == AiCursed.FAREWELLS.length, "all farewells differ");
		boolean named = true;
		for (int i = 0; i < AiCursed.TAUNTS.length; i++)
		{
			named &= AiCursed.line(AiCursed.TAUNTS, i, "Zorg").contains("Zorg") && !AiCursed.line(AiCursed.TAUNTS, i, "Zorg").contains("%");
		}
		for (int i = 0; i < AiCursed.FAREWELLS.length; i++)
		{
			named &= AiCursed.line(AiCursed.FAREWELLS, i, "Zorg").contains("Zorg") && !AiCursed.line(AiCursed.FAREWELLS, i, "Zorg").contains("%");
		}
		check(named, "every taunt and farewell names the holder");
		boolean noRepeat = true;
		boolean inPool = true;
		final java.util.Set<Integer> used = new java.util.HashSet<>();
		int last = -1;
		final java.util.Random rnd = new java.util.Random(1012);
		for (int i = 0; i < 2000; i++)
		{
			final int next = AiCursed.pickLine(AiCursed.TAUNTS.length, last, rnd.nextDouble());
			noRepeat &= next != last;
			inPool &= (next >= 0) && (next < AiCursed.TAUNTS.length);
			used.add(next);
			last = next;
		}
		check(noRepeat, "2000 taunts in a row - never the same twice in a row");
		check(inPool && (used.size() == AiCursed.TAUNTS.length), "every taunt is used, none outside the pool (" + used.size() + ")");
		check((AiCursed.pickLine(20, 19, 0.999999) == 18) && (AiCursed.pickLine(20, 0, 0) == 1), "the edges of the roll skip the last line");
		check(!AiCursed.cowardDue(0, t0), "not in a peace zone - no coward");
		check(!AiCursed.cowardDue(t0, t0 + (4 * MIN) + 59_000L), "4:59 in a peace zone - still taunted");
		check(AiCursed.cowardDue(t0, t0 + (5 * MIN)), "5 min in a peace zone - a coward");
		check(!AiCursed.waveDue(t0, t0 + (50 * MIN), false, true, true), "left as a coward, still in the zone - no wave even after the gap");
		check(AiCursed.waveDue(t0, t0 + MIN, false, true, false), "left as a coward, stepped out - a wave at once");
		check(!AiCursed.waveDue(t0, t0 + MIN, false, false, false), "not a coward - the usual gap");
		check(AiCursed.waveDue(t0, t0 + (45 * MIN), false, false, true), "not a coward - the usual 45 min");

		// ---- the red names (round 2).
		check(!AiKarma.washReachable(false, 100, 100), "no wash zone found - no way");
		check(!AiKarma.washReachable(true, Double.MAX_VALUE, 5000), "a zone without a road (an island) - no way");
		check(!AiKarma.washReachable(true, 30_000, 25_000), "a zone 25 000 away - too far");
		check(AiKarma.washReachable(true, 9000, 8000), "a zone 8 000 away with a road - washes there");
		check(!AiKarma.guardsDue(0, t0), "there is a way - no guards");
		check(!AiKarma.guardsDue(t0, t0 + (4 * MIN)), "4 min without a way - not yet");
		check(AiKarma.guardsDue(t0, t0 + (5 * MIN)), "5 min without a way - to the town guards");
		check(!AiKarma.resetDue(t0, t0 + (29 * MIN), false), "red 29 min - not yet");
		check(AiKarma.resetDue(t0, t0 + (30 * MIN), false), "red 30 min - the karma is reset by force");
		check(!AiKarma.resetDue(t0, t0 + (300 * MIN), true), "the holder of a cursed weapon - never");
		check(!AiKarma.resetDue(0, t0, false), "not red - nothing to reset");

		// ---- the friend's things and the death place.
		check(AiPkDrop.stillOwed(t0, t0 + (20 * MIN), false), "a bot owner - tried 20 min");
		check(!AiPkDrop.stillOwed(t0, t0 + (21 * MIN), false), "after 20 min the finder keeps it");
		check(AiPkDrop.stillOwed(t0, t0 + (59 * MIN), true), "a live player - tried an hour");
		check(AiPkDrop.placeChecked(300), "300 from the death place - checked");
		check(!AiPkDrop.placeChecked(500), "500 from it - not yet");

		// ---- before a Scroll of Escape / unstuck with monsters on the bot (extras).
		check(AiHunt.killFirst(1, 0.5, 0.9, 0), "one monster, the bot at 50 % - kills it first");
		check(AiHunt.killFirst(1, 0.2, 0.1, 0), "one monster weaker than the bot (10 % vs 20 %) - kills it");
		check(!AiHunt.killFirst(1, 0.2, 0.8, 0), "one monster, the bot at 20 % and the monster at 80 % - runs");
		check(!AiHunt.killFirst(1, 0.9, 0.9, 6), "one monster 6 levels above - runs");
		check(AiHunt.killFirst(2, 0.7, 0.4, 0), "two, the bot at 70 %, the weakest at 40 % - fights");
		check(!AiHunt.killFirst(2, 0.5, 0.4, 0), "two, the bot at 50 % - runs");
		check(!AiHunt.killFirst(3, 1.0, 0.1, 0), "three - runs");
		check(AiHunt.newFleePoint(false, 0, false, 0), "no flee point - a new one");
		check(!AiHunt.newFleePoint(true, 800, false, 1000), "the walk to it is still planned (1 s) - the same point");
		check(AiHunt.newFleePoint(true, 800, false, AiHunt.FLEE_PATH_WAIT_MS), "no movement for 3 s - a new point");
		check(!AiHunt.newFleePoint(true, 800, true, 10_000), "moving to it - the same point");
		check(AiHunt.newFleePoint(true, 150, true, 10_000), "reached it - a new one");

		System.out.println((bad == 0 ? "ALL OK, " : "FAILED " + bad + " of ") + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
