package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;

/** ADR-0142 harness: a white foe is no target in the middle of a fight, the fight goes on with the one who still hits. No game, no database. */
public class WhiteFocusTest
{
	static int ok;
	static int bad;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
		}
		else
		{
			bad++;
		}
		System.out.println((c ? "ok   " : "FAIL ") + what);
	}

	/** The body of the method that starts with {@code head}, up to its closing brace. */
	static String body(String src, String head)
	{
		final int a = src.indexOf(head);
		final int b = a < 0 ? -1 : src.indexOf("\n\t}\n", a);
		return b < 0 ? "" : src.substring(a, b);
	}

	static boolean switches(String src)
	{
		for (String head : new String[]
		{
			"static Creature focus(",
			"private static boolean better(",
			"private static Creature awake(",
			"private static Creature nearestEnemy("
		})
		{
			final String m = body(src, head);
			if (!m.contains("barred(me, ") || m.contains(" mine(me, ") || m.contains("!mine(me, "))
			{
				return false;
			}
		}
		return body(src, "static boolean barred(").contains("mine(me, p) || AiCombat.white(me, p)");
	}

	static boolean goesOn(String src)
	{
		final String m = body(src, "private boolean whiteStop(");
		final int next = m.indexOf("goOnWith(me, foe, next, why)");
		return (next > 0) && (next < m.indexOf("endFight(")) && !body(src, "private synchronized boolean goOnWith(").contains("endFight(") && body(src, "private synchronized boolean goOnWith(").contains("_foeAnswered = false;");
	}

	static void spoiled(boolean stillGreen, String src, String spoiledSrc, String what)
	{
		check(!src.equals(spoiledSrc) && !stillGreen, "caught when spoiled: " + what);
	}

	public static void main(String[] args) throws Exception
	{
		check(AiTacticsFight.stillFights(true, false, false), "he hits me - the fight goes on, whoever he is");
		check(AiTacticsFight.stillFights(false, true, true), "the white one's mate hits ours - goes on");
		check(!AiTacticsFight.stillFights(false, true, false), "the white one's mate hits nobody of ours - over");
		check(!AiTacticsFight.stillFights(false, false, true), "a stranger hits our clanmate - not this fight");
		check(AiCombat.white(0, 0, false, false) && !AiCombat.white(0, 1, false, false), "white - no flag; a flagged one is a target");

		final Path dir = Path.of(args[0]);
		final String fight = Files.readString(dir.resolve("AiTacticsFight.java")).replace("\r\n", "\n");
		final String combat = Files.readString(dir.resolve("AiCombat.java")).replace("\r\n", "\n");
		final String pos = Files.readString(dir.resolve("AiTacticsPos.java")).replace("\r\n", "\n");
		check(switches(fight), "focus, better, awake, nearestEnemy skip a white player");
		check(goesOn(combat), "whiteStop looks for the next one before it ends the fight");
		check(body(pos, "Player visibleOther(").contains("AiTacticsFight.barred(me, o)"), "visibleOther skips a white player");
		final String next = body(fight, "static Player nextFighting(");
		check(next.contains("barred(me, p)") && next.contains("AiCursed.truce(me, p)") && next.contains("ZoneId.PEACE"), "nextFighting: no white, no truce, no peace zone");

		String s = fight.replace("!t.isDead() && !barred(me, t)", "!t.isDead() && !mine(me, t)");
		spoiled(switches(s), fight, s, "the kept focus without the white check");
		s = fight.replace("mine(me, p) || AiCombat.white(me, p)", "mine(me, p)");
		spoiled(switches(s), fight, s, "barred without white");
		s = combat.replace("goOnWith(me, foe, next, why)", "false");
		spoiled(goesOn(s), combat, s, "whiteStop ends the whole fight");
		System.out.println(bad == 0 ? "WHITE FOCUS TEST ALL OK (" + ok + ")" : "WHITE FOCUS TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
