package org.l2jmobius.gameserver.aibots;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Core 02.12 harness: the effect watch of a bot (AiBuffs.stripped / newMobDebuffs) - buffs stripped at once by a monster's Cancel and new
 * debuffs from monsters. No game, no database, no KB: only AiBuffs.Fx snapshots.
 * <p>
 * Build the module and run: {@code javac -cp <module classes>;L2J_Mobius\build\bin EffectWatchTest.java},
 * {@code java -cp <out>;<module classes>;L2J_Mobius\build\bin org.l2jmobius.gameserver.aibots.EffectWatchTest}.
 */
public class EffectWatchTest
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

	/** A good buff from a player. */
	static AiBuffs.Fx buff(int id, int left, String abnormal)
	{
		return new AiBuffs.Fx(id, "Buff" + id, 1, left, false, false, abnormal, "Buffer", false);
	}

	static AiBuffs.Fx toggle(int id, int left)
	{
		return new AiBuffs.Fx(id, "Toggle" + id, 1, left, true, false, "", "", false);
	}

	static AiBuffs.Fx debuff(int id, int left, boolean fromMonster)
	{
		return new AiBuffs.Fx(id, "Debuff" + id, 3, left, false, true, "", fromMonster ? "Mob" : "Player", fromMonster);
	}

	static Map<Integer, AiBuffs.Fx> snap(AiBuffs.Fx... list)
	{
		final Map<Integer, AiBuffs.Fx> m = new LinkedHashMap<>();
		for (AiBuffs.Fx f : list)
		{
			m.put(f.id(), f);
		}
		return m;
	}

	static boolean ids(List<AiBuffs.Fx> list, int... want)
	{
		if (list.size() != want.length)
		{
			return false;
		}
		for (int i = 0; i < want.length; i++)
		{
			if (list.get(i).id() != want[i])
			{
				return false;
			}
		}
		return true;
	}

	public static void main(String[] args)
	{
		// ---- constants of the quiz.
		check(AiBuffs.STRIP_MIN == 2, "STRIP_MIN is 2 buffs at once");
		check(AiBuffs.STRIP_MIN_LEFT_S == 30, "STRIP_MIN_LEFT_S is 30 s");
		check(AiBuffs.STRIP_NEAR_RANGE == 900, "STRIP_NEAR_RANGE is 900");
		check(AiBuffs.STRIP_NEAR_MAX == 3, "STRIP_NEAR_MAX is 3");

		// ---- (a) 5 buffs -> 0: all 5, in the order of the old snapshot.
		final Map<Integer, AiBuffs.Fx> five = snap(buff(1204, 1100, "speed_up"), buff(1068, 1000, "pa_up"), buff(1040, 900, "pd_up"), buff(1035, 800, "mental_shield"), buff(1045, 700, "max_hp_up"));
		List<AiBuffs.Fx> lost = AiBuffs.stripped(five, snap(), 3);
		check(ids(lost, 1204, 1068, 1040, 1035, 1045), "5 buffs -> 0: all 5 stripped, in order");
		check(lost.size() >= AiBuffs.STRIP_MIN, "5 stripped reach the threshold");

		// ---- (b) ran out by itself or not.
		check(AiBuffs.stripped(snap(buff(1, 20, "")), snap(), 3).isEmpty(), "20 s left, 3 s elapsed - ran out by itself");
		check(ids(AiBuffs.stripped(snap(buff(1, 100, "")), snap(), 3), 1), "100 s left, 3 s elapsed - stripped");
		check(AiBuffs.stripped(snap(buff(1, 33, "")), snap(), 3).isEmpty(), "33 s left, 3 s elapsed - exactly 30 left, counts as ran out");
		check(ids(AiBuffs.stripped(snap(buff(1, 34, "")), snap(), 3), 1), "34 s left, 3 s elapsed - 31 left, stripped");
		check(AiBuffs.stripped(snap(buff(1, 100, "")), snap(), 80).isEmpty(), "100 s left, 80 s elapsed (a long pause) - ran out by itself");

		// ---- (c) toggles have no time.
		check(ids(AiBuffs.stripped(snap(toggle(7, 0)), snap(), 3), 7), "toggle with 0 s left - stripped");
		check(ids(AiBuffs.stripped(snap(toggle(8, -1)), snap(), 3), 8), "toggle with -1 s left - stripped");

		// ---- (d) replaced by another id of the same abnormal slot.
		check(AiBuffs.stripped(snap(buff(1, 600, "pa_up")), snap(buff(2, 1200, "pa_up")), 3).isEmpty(), "same abnormal, other id - replaced, not stripped");
		check(ids(AiBuffs.stripped(snap(buff(1, 600, "")), snap(buff(2, 1200, "")), 3), 1), "empty abnormal, other id - stripped");
		check(ids(AiBuffs.stripped(snap(buff(1, 600, "pa_up")), snap(buff(2, 1200, "pd_up")), 3), 1), "other abnormal - stripped");
		check(ids(AiBuffs.stripped(snap(buff(1, 600, "pa_up")), snap(new AiBuffs.Fx(2, "Bad", 1, 30, false, true, "pa_up", "Mob", true)), 3), 1), "same abnormal but the newcomer is negative - stripped");

		// ---- (e) negative effects are not buffs.
		check(AiBuffs.stripped(snap(debuff(4001, 600, true)), snap(), 3).isEmpty(), "a debuff gone - not counted");
		check(ids(AiBuffs.stripped(snap(debuff(4001, 600, true), buff(1, 600, "")), snap(), 3), 1), "a debuff and a buff gone - only the buff");

		// ---- (f) a self-buff came back within the tick (same id in now).
		check(AiBuffs.stripped(snap(buff(1, 600, "")), snap(buff(1, 1200, "")), 3).isEmpty(), "same id in the new snapshot - not stripped");
		check(ids(AiBuffs.stripped(snap(buff(1, 600, ""), buff(2, 600, ""), buff(3, 600, "")), snap(buff(1, 1200, ""), buff(3, 1200, "")), 3), 2), "two came back, one gone - only it");

		// ---- (g) one stripped: stripped returns 1, the threshold is in watchEffects.
		lost = AiBuffs.stripped(snap(buff(1, 600, ""), buff(2, 600, "")), snap(buff(2, 600, "")), 3);
		check(ids(lost, 1), "one stripped - stripped returns 1");
		check(lost.size() < AiBuffs.STRIP_MIN, "one stripped is below the threshold");

		// ---- (h) new debuffs from monsters.
		check(ids(AiBuffs.newMobDebuffs(snap(), snap(debuff(4100, 30, true))), 4100), "a new debuff from a monster - reported");
		check(AiBuffs.newMobDebuffs(snap(), snap(debuff(4100, 30, false))).isEmpty(), "a new debuff from a player - not reported");
		check(AiBuffs.newMobDebuffs(snap(debuff(4100, 30, true)), snap(debuff(4100, 27, true))).isEmpty(), "a debuff that was and stayed - not reported");
		check(AiBuffs.newMobDebuffs(snap(), snap(buff(1, 600, ""))).isEmpty(), "a new good effect - not a debuff");
		check(ids(AiBuffs.newMobDebuffs(snap(debuff(4100, 30, true)), snap(debuff(4100, 27, true), debuff(4101, 15, true), debuff(4102, 15, false))), 4101), "of three: one stayed, one new from a monster, one new from a player - only 4101");

		System.out.println();
		if (bad == 0)
		{
			System.out.println("ALL OK, " + ok);
			System.exit(0);
		}
		System.out.println("FAILED " + bad + " of " + (ok + bad));
		System.exit(1);
	}
}
