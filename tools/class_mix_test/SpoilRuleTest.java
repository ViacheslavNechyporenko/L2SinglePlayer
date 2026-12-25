package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ADR-0108 harness (owner quiz 24.12): Spoil and Sweeper only for the dwarves (life.ini SpoilDwarvesOnly). Checks the pure decision
 * {@link AiSpoilRule#decide} in all 16 cases and, by the text of the sources, that the rule is applied where the core or the module teaches a
 * player, that the world base is not written, that the round over the players is a light one; with spoiled copies that must fail. The skills
 * of a live player are checked in the game only.
 * <p>
 * Run: {@code tools\class_mix_test\run.ps1}. Argument: the folder with the module sources.
 */
public class SpoilRuleTest
{
	private static int _ok;
	private static int _bad;

	private static void check(boolean c, String what)
	{
		if (c)
		{
			_ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			_bad++;
			System.out.println("  FAIL " + what);
		}
	}

	public static void main(String[] args)
	{
		try
		{
			decision();
			wiring(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			_bad++;
		}
		if (_bad == 0)
		{
			System.out.println("SPOIL RULE TEST ALL OK (" + _ok + ")");
			System.exit(0);
		}
		System.out.println("SPOIL RULE TEST FAILED: " + _bad + " of " + (_ok + _bad));
		System.exit(1);
	}

	// ---------------------------------------------------------------- the decision

	private static void is(boolean rule, boolean dwarf, boolean spoil, boolean sweeper, AiSpoilRule.Act want)
	{
		final AiSpoilRule.Act got = AiSpoilRule.decide(rule, dwarf, spoil, sweeper);
		check(got == want, "rule " + (rule ? "on" : "off") + ", " + (dwarf ? "dwarf" : "no dwarf") + ", knows " + (spoil ? "Spoil " : "") + (sweeper ? "Sweeper" : "") + (spoil || sweeper ? "" : "neither") + ": " + got + ", expected " + want);
	}

	private static void decision()
	{
		// The rule on: only who is no dwarf loses what he has.
		is(true, false, true, true, AiSpoilRule.Act.REMOVE);
		is(true, false, true, false, AiSpoilRule.Act.REMOVE);
		is(true, false, false, true, AiSpoilRule.Act.REMOVE);
		is(true, false, false, false, AiSpoilRule.Act.NONE);
		is(true, true, true, true, AiSpoilRule.Act.NONE);
		is(true, true, true, false, AiSpoilRule.Act.NONE);
		is(true, true, false, true, AiSpoilRule.Act.NONE);
		is(true, true, false, false, AiSpoilRule.Act.NONE);
		// The rule off: everybody has both, a missing one comes back.
		for (boolean dwarf : new boolean[]
		{
			false,
			true
		})
		{
			is(false, dwarf, true, true, AiSpoilRule.Act.NONE);
			is(false, dwarf, true, false, AiSpoilRule.Act.RESTORE);
			is(false, dwarf, false, true, AiSpoilRule.Act.RESTORE);
			is(false, dwarf, false, false, AiSpoilRule.Act.RESTORE);
		}
		check((AiSpoilRule.SPOIL == 254) && (AiSpoilRule.SWEEPER == 42) && (AiSpoilRule.SPOIL == AiFarm.SPOIL_SKILL), "the ids: Spoil 254 (as AiFarm), Sweeper 42 (setup 10, rule C1)");
		check((AiSpoilRule.PERIOD_MS >= 30_000) && (AiSpoilRule.PERIOD_MS <= 60_000), "a round every 30..60 s (" + AiSpoilRule.PERIOD_MS + " ms)");
		check(!AiSpoilRule.canSpoil(null), "canSpoil(null) - no");
		AiSpoilRule.apply(null);
		check(true, "apply(null) does nothing and does not throw");
		check(AiSpoilRule.dwarvesOnly(), "the default of life.ini SpoilDwarvesOnly is true");
	}

	// ---------------------------------------------------------------- the wiring by the text of the sources

	private static String read(Path src, String file) throws Exception
	{
		return new String(Files.readAllBytes(src.resolve(file)), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** @return the body of the method that starts with {@code signature} up to the first line "\t}" after it, or "" */
	private static String method(String src, String signature)
	{
		final int start = src.indexOf(signature);
		final int end = start < 0 ? -1 : src.indexOf("\n\t}\n", start);
		return end < 0 ? "" : src.substring(start, end);
	}

	private static int count(String text, String regex)
	{
		final Matcher m = Pattern.compile(regex).matcher(text);
		int n = 0;
		while (m.find())
		{
			n++;
		}
		return n;
	}

	/** @return the names of the rules these sources break */
	private static List<String> fails(String rule, String mgr, String reflex)
	{
		final List<String> f = new ArrayList<>();
		if ((count(rule, "\\.removeSkill\\(") != 1) || !rule.contains("player.removeSkill(skill, false)"))
		{
			f.add("base");
		}
		if (!rule.contains("Race.DWARF") || !rule.contains("player.isOnline()"))
		{
			f.add("who");
		}
		if (!method(rule, "private static void round()").contains("World.getPlayers()") || rule.contains("getVisibleObjects("))
		{
			f.add("round");
		}
		final String setting = method(rule, "static synchronized void settingRead()");
		if (!setting.contains("ThreadPool.scheduleAtFixedRate(AiSpoilRule::sweep,") || !setting.contains("ThreadPool.execute(AiSpoilRule::sweep)") || setting.contains("apply(") || setting.contains("round("))
		{
			f.add("setting");
		}
		if (!rule.contains("BUSY.compareAndSet(false, true)"))
		{
			f.add("one round");
		}
		if (count(rule, "AiLife\\.spoilDwarvesOnly\\(\\)") != 1)
		{
			f.add("one reader");
		}
		if (!method(mgr, "private static void spoilRuleSoon(Player player)").contains("ThreadPool.schedule(() -> AiSpoilRule.apply(player), SPOIL_RULE_DELAY_MS);") || !mgr.contains("SPOIL_RULE_DELAY_MS = 1000;"))
		{
			f.add("delay");
		}
		final String init = method(mgr, "public synchronized void init()");
		if (!init.contains("event -> spoilRuleSoon(event.getPlayer());") || !init.contains("EventType.ON_PLAYER_LOGIN, onLogin, this)"))
		{
			f.add("login");
		}
		final String level = method(mgr, "private void onPlayerLevelChanged(OnPlayerLevelChanged event)");
		final int soon = level.indexOf("spoilRuleSoon(player);");
		if ((soon < 0) || (level.indexOf("isBot(player)") < soon))
		{
			f.add("level");
		}
		for (String signature : List.of("void professionCheck()", "boolean grantProfession()", "void onLevelUp()"))
		{
			final String body = method(reflex, "\t" + signature);
			final int learned = body.indexOf("player.giveAvailableSkills(");
			final int applied = body.indexOf("AiSpoilRule.apply(player);");
			final int auto = body.indexOf("refreshAutoSkills(player);");
			if ((learned < 0) || (applied < learned) || (auto < applied))
			{
				f.add("teach");
			}
		}
		return f;
	}

	private static void wiring(Path src) throws Exception
	{
		final String rule = read(src, "AiSpoilRule.java");
		final String mgr = read(src, "AiBotManager.java");
		final String reflex = read(src, "AiReflex.java");
		final List<String> f = fails(rule, mgr, reflex);
		check(f.isEmpty(), "the wiring: the memory only, the dwarves, a light round, the thread pool, a login, a level, the three places of AiReflex before the auto skills" + (f.isEmpty() ? "" : " - broken: " + f));
		check(read(src, "AiTrip.java").contains("AiBrain.wishZones(wish, AiSpoilRule.canSpoil(me))"), "AiTrip: the zones of the wish know whether the bot can spoil");
		spoil("the world base is written", fails(rule.replace("player.removeSkill(skill, false)", "player.removeSkill(skill)"), mgr, reflex), "base");
		spoil("every object of the world is walked", fails(rule.replace("World.getPlayers()", "World.getVisibleObjects()"), mgr, reflex), "round");
		spoil("the work under the lock of AiLife", fails(rule.replace("ThreadPool.execute(AiSpoilRule::sweep);", "round();"), mgr, reflex), "setting");
		spoil("no listener of the login", fails(rule, mgr.replace("event -> spoilRuleSoon(event.getPlayer());", "event -> { };"), reflex), "login");
		spoil("the level of a live player forgotten", fails(rule, mgr.replace("\t\tspoilRuleSoon(player); //", "\t\t//"), reflex), "level");
		spoil("AiReflex teaches without the rule", fails(rule, mgr, reflex.replace("AiSpoilRule.apply(player);", "")), "teach");
	}

	private static void spoil(String what, List<String> fails, String want)
	{
		check(fails.contains(want), "spoiled copy (" + what + ") is caught by the rule '" + want + "' " + fails);
	}
}
