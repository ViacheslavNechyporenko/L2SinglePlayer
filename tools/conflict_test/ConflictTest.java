package org.l2jmobius.gameserver.aibots;

/**
 * Core 30.11 harness: the worth of a conflict (AiConflict) - the ledger of one side on its own clock, who is free of the limits,
 * the upper hand in a clan war. No game, no database, no KB: only AiConflict.Track and the static rules.
 * <p>
 * Build the module (or unpack GameServer.jar) and run: {@code javac -cp <module classes> ConflictTest.java},
 * {@code java -cp <module classes>;. org.l2jmobius.gameserver.aibots.ConflictTest}.
 */
public class ConflictTest
{
	static int ok;
	static int bad;

	static final long MIN = 60_000L;
	/** Any moment far from 0 (0 means "no conflict" in the track). */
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

	public static void main(String[] args)
	{
		// ---- who is free of the limits: Lv 70+ AND an A / S weapon.
		check(!AiConflict.free(69, 5), "Lv 69 with an S weapon is limited");
		check(!AiConflict.free(70, 3), "Lv 70 with a B weapon is limited");
		check(AiConflict.free(70, 4), "Lv 70 with an A weapon is free");
		check(AiConflict.free(78, 5), "Lv 78 with an S weapon is free");
		check(!AiConflict.free(61, 4), "Lv 61 with the gift A weapon (Core 27.11j) is limited");
		check(!AiConflict.free(80, 0), "Lv 80 without a weapon is limited");

		// ---- deaths: 2 from one side within 30 minutes.
		AiConflict.Track t = new AiConflict.Track();
		check(!t.tired(T0), "an empty track is not tired");
		t.death(T0);
		check(t.deaths(T0) == 1, "one death counted");
		check(!t.tired(T0 + MIN), "one death - goes on");
		t.death(T0 + (5 * MIN));
		check(t.tired(T0 + (5 * MIN)), "the second death within 30 min - not worth going on");

		// ---- the length: 20 minutes of a conflict, deaths or not.
		t = new AiConflict.Track();
		t.contact(T0);
		check(!t.tired(T0 + (19 * MIN)), "19 minutes of a conflict without deaths - goes on");
		check(t.tired(T0 + (21 * MIN)), "21 minutes of a conflict - too long");

		// ---- quiet for more than 30 minutes: the old conflict is over, the next one has its own clock and count.
		t = new AiConflict.Track();
		t.death(T0);
		check(!t.tired(T0 + (31 * MIN)), "31 quiet minutes - the conflict is forgotten");
		t.death(T0 + (40 * MIN));
		check(t.deaths(T0 + (40 * MIN)) == 1, "a new conflict after the quiet starts its count from one");
		check(!t.tired(T0 + (40 * MIN)), "the first death of the new conflict - goes on");

		// ---- deaths 31 minutes apart with contacts in between: only one of them is inside the window, but the conflict is too long.
		t = new AiConflict.Track();
		t.death(T0);
		t.contact(T0 + (15 * MIN));
		t.death(T0 + (31 * MIN));
		check(t.deaths(T0 + (31 * MIN)) == 1, "the first death left the 30 minute window");
		check(t.tired(T0 + (31 * MIN)), "but the conflict lasts 31 minutes - too long");

		// ---- the truce: 60 minutes, the conflict is closed.
		t = new AiConflict.Track();
		t.death(T0);
		t.death(T0 + MIN);
		t.truce(T0 + MIN);
		check(t.inTruce(T0 + (2 * MIN)), "in truce right after giving way");
		check(t.inTruce(T0 + (60 * MIN)), "in truce at the 59th minute");
		check(!t.inTruce(T0 + (61 * MIN) + 1), "the truce is over after 60 minutes");
		check(!t.tired(T0 + (2 * MIN)), "the closed conflict is not tired any more");
		check(t.deaths(T0 + (2 * MIN)) == 0, "the truce clears the count");
		check(!t.stale(T0 + (30 * MIN)), "a track in truce is kept");
		check(t.stale(T0 + (200 * MIN)), "long after the truce the track may be dropped");

		// ---- the upper hand in a clan war (ours = the bot + its mates around).
		check(!AiConflict.superior(1, 1, 0), "1 on 1, the same level - no upper hand");
		check(AiConflict.superior(2, 1, 0), "2 on 1 - the upper hand");
		check(!AiConflict.superior(2, 2, -10), "2 on 2 - no upper hand whatever the level");
		check(AiConflict.superior(1, 1, -5), "1 on 1, the enemy 5 levels below - the upper hand");
		check(!AiConflict.superior(1, 1, -4), "1 on 1, the enemy 4 levels below - not yet");
		check(!AiConflict.superior(1, 3, -20), "1 on 3 - never");
		check(AiConflict.superior(4, 3, 6), "4 on 3 - the upper hand by numbers (the level gap is AiClanWar's own check)");

		// ---- the numbers of the quiz (30.11).
		check(AiConflict.DEATHS == 2, "2 deaths");
		check(AiConflict.DEATHS_WINDOW_MS == (30 * MIN), "within 30 minutes");
		check(AiConflict.MAX_CONFLICT_MS == (20 * MIN), "or 20 minutes of a conflict");
		check(AiConflict.AWAY_MS == (60 * MIN), "away for an hour");
		check(AiConflict.WAR_ENGAGE_GAP_MS == (15 * MIN), "a war enemy on sight once in 15 minutes");
		check(AiConflict.SQUAD_GAP_MS == (60 * MIN), "a revenge squad of a weak clan once an hour");
		check((AiConflict.FREE_LEVEL == 70) && (AiConflict.FREE_WEAPON_GRADE == 4), "free from Lv 70 with an A weapon");

		System.out.println((bad == 0 ? "ALL OK, " : "FAILED " + bad + " of ") + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
