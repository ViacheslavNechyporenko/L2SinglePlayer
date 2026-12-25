/*
 * L2_Bot_Build - ADR-0119 harness (user report 25.12: "why is Edvin still in No grade"): the escape of a sitting bot and the pause of a
 * piece nobody sold. The rules on numbers, the towns of the real knowledge base against the places of the log, the wiring by the text of
 * the sources and its spoils. No game, no database.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public class EscapeSitTest
{
	private static int _done;
	private static int _failed;

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			run(Path.of(args[0], "src", "aibots"));
			code = (_failed == 0) && (_done > 0) ? 0 : 1;
			System.out.println(code == 0 ? "ESCAPE SIT TEST ALL OK (" + _done + ")" : "ESCAPE SIT TEST FAILED: " + _failed + " of " + _done);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("ESCAPE SIT TEST FAILED: exception");
		}
		System.exit(code);
	}

	private static void check(boolean ok, String what)
	{
		_done++;
		if (!ok)
		{
			_failed++;
		}
		System.out.println((ok ? "ok   " : "FAIL ") + what);
	}

	private static void run(Path src) throws Exception
	{
		System.out.println("--- 1. standing up before the reading");
		check(AiBot.riseStep(true, false, 0) == AiBot.Rise.STAND, "sits (the core holds it paralyzed) - stands up");
		check(AiBot.riseStep(true, true, 0) == AiBot.Rise.STAND, "is only sitting down (not paralyzed yet) - stands up, does not read sitting");
		check(AiBot.riseStep(false, false, 2600) == AiBot.Rise.STAND, "stands but is stunned - waits, does not read");
		check(AiBot.riseStep(false, true, 2600) == AiBot.Rise.READ, "stands after 2.5 s - reads");
		check(AiBot.riseStep(false, true, AiBot.RISE_MS + 1) == AiBot.Rise.READ, "stands at last - reads even past the limit");
		check(AiBot.riseStep(true, false, AiBot.RISE_MS + 1) == AiBot.Rise.GIVE_UP, "never got up - gives up, no endless waiting");
		check(AiBot.riseStep(false, false, AiBot.RISE_MS + 1) == AiBot.Rise.GIVE_UP, "stunned for good - gives up");
		check(AiBot.RISE_MS >= (2 * 2500), "the limit holds sitting down and standing up of the core (2.5 s each)");

		System.out.println("--- 2. where 'nobody sells it here' counts (the places of the log 25.12)");
		AiData.loadKb();
		check(!AiData.getTowns().isEmpty(), "towns of the knowledge base: " + AiData.getTowns().size());
		final int[][] field =
		{
			{70290, 114646}, // Uggrim: flew out of Giran for potions.
			{-14046, 196997}, // Ianton.
			{44109, 149642}, // Aeldor.
			{88900, 179807}, // Perela.
			{-49490, 177855}, // Falina.
			{45331, 122879}, // Jarlis.
			{-22680, 191080}, // Dunold.
		};
		for (int[] f : field)
		{
			check(!AiTrip.inTown(f[0], f[1]), f[0] + "," + f[1] + " - a field, no pause");
		}
		check(AiTrip.inTown(82459, 149095) && AiTrip.inTown(80456, 148568), "Giran - a town");
		for (AiData.Town t : AiData.getTowns())
		{
			check(AiTrip.inTown(t.x(), t.y()), "the town point " + t.x() + "," + t.y());
		}

		System.out.println("--- 3. the wiring, and a spoil of every line");
		final Map<String, String[]> wires = new LinkedHashMap<>();
		wires.put("a sitting bot (not a seller) rises first", new String[] {"AiBot", "private boolean startEscape(boolean scroll, String why)", "if (p.isSitting() && !p.isInStoreMode())"});
		wires.put("stunned / asleep / paralyzed - still no reading (ADR-0052)", new String[] {"AiBot", "private boolean startEscape(boolean scroll, String why)", "if (!AiAct.canUseItems(p))"});
		wires.put("rising is an escape for everybody who waits", new String[] {"AiBot", "boolean isEscaping()", "|| _rising"});
		wires.put("the tick of rising", new String[] {"AiBot", "private void escapeTick(Player p)", "riseTick(p);"});
		wires.put("standing - the escape is asked again (monsters, the scroll)", new String[] {"AiBot", "private void riseTick(Player p)", "startEscape(scroll, _escapeWhy);"});
		wires.put("the rule is asked with the real state", new String[] {"AiBot", "private void riseTick(Player p)", "riseStep(p.isSitting(), AiAct.canUseItems(p), "});
		wires.put("gave up - the town trip asks again", new String[] {"AiBot", "private void riseTick(Player p)", "_escapeBroken = true;"});
		wires.put("a fight ends the rising too", new String[] {"AiBot", "void breakEscape(String why)", "_rising = false;"});
		wires.put("a stunned bot is not stood up", new String[] {"AiBot", "private static void rise(Player p)", "!p.isStunned() && !p.isSleeping() && !p.isControlBlocked()"});
		wires.put("the pause only in a town", new String[] {"AiTripGear", "private boolean merchantStep(Player me, List<Integer> gear)", "if (town)"});
		wires.put("the town by AiTrip.inTown", new String[] {"AiTripGear", "private boolean merchantStep(Player me, List<Integer> gear)", "final boolean town = AiTrip.inTown(me.getX(), me.getY());"});
		final Map<String, String> text = new LinkedHashMap<>();
		for (String f : new String[] {"AiBot", "AiTrip", "AiTripGear", "AiErrand"})
		{
			text.put(f, Files.readString(src.resolve(f + ".java")).replace("\r\n", "\n"));
		}
		wires.forEach((what, w) ->
		{
			check(method(text.get(w[0]), w[1]).contains(w[2]), w[0] + ": " + what);
			check(!method(text.get(w[0]).replace(w[2], ""), w[1]).contains(w[2]), "  spoiled - caught");
		});
		final String start = method(text.get("AiBot"), "private boolean startEscape(boolean scroll, String why)");
		check(before(start, "p.isSitting()", "AiAct.canUseItems(p)"), "AiBot.startEscape: sitting is asked before the paralysis the core gives a sitting player");
		check(before(start, "if (isEscaping())", "p.isSitting()"), "AiBot.startEscape: a running escape is not begun again");
		check(before(start, "!hasEscapeScroll()", "p.isSitting()"), "AiBot.startEscape: no scroll - /unstuck at once, not after standing up");
		final String step = method(text.get("AiTrip"), "private void escapeStep(Player me)");
		check(before(step, "_bot.useEscapeScroll(", "_escapeTried = true;") && before(step, "_bot.castUnstuck(", "_escapeTried = true;"), "AiTrip.escapeStep: a try is counted after a started reading");
		check(before(step, "return; // ADR-0119", "_escapeReads++;"), "AiTrip.escapeStep: nothing read - nothing counted");
		final String errand = text.get("AiErrand");
		check(before(errand, "if (_bot.useEscapeScroll(\"errand \"", "_escapeTried = true;") && errand.contains("if (_bot.castUnstuck(\"errand \""), "AiErrand: the same");
	}

	private static boolean before(String s, String a, String b)
	{
		final int i = s.indexOf(a);
		final int j = s.indexOf(b);
		return (i >= 0) && (j > i);
	}

	/** The text of a method: from its signature to the closing brace of its indent. */
	private static String method(String s, String signature)
	{
		final int from = s.indexOf("\t" + signature + "\n");
		if (from < 0)
		{
			return "";
		}
		final int to = s.indexOf("\n\t}\n", from);
		return to < 0 ? "" : s.substring(from, to);
	}
}
