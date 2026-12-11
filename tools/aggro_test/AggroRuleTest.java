/*
 * L2_Bot_Build - Core 08.12: harness for the aggression rule of the datapack overlay (src\datapack\scripts\handlers\skill\effects).
 * 1) AggroRule.allowed - the truth table of the owner quiz 08.12;
 * 2) the stock GetAgro / TargetMe / TargetMeProbability of the core tree are the ones the overlay was made from (SHA-256 over LF text);
 * 3) the overlay files keep the stock license header and call AggroRule; none of the four names the bots' module.
 * Run by tools\aggro_test\run.ps1 (argument: the project root). Prints "ALL OK, N" or "FAIL" with the list; exit code 1 on a failure.
 */
package handlers.skill.effects;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class AggroRuleTest
{
	private static final String[] FACTS =
	{
		"duel",
		"olympiad",
		"peace",
		"party",
		"channel",
		"arena",
		"clan",
		"ally",
		"siegeFriend",
		"siegeZone",
		"mutualWar",
		"flagged"
	};

	// Stock files of core commit a4c31517 (L2J_Mobius_CT_0_Interlude), SHA-256 of the text with LF line ends.
	private static final String[][] STOCK =
	{
		{
			"GetAgro.java",
			"09e369706fffaaa82d25a4e7b30a8c48b6e118810354431d0072acbad7b9da01"
		},
		{
			"TargetMe.java",
			"477ce384772405d2f64965964c90cc7f7fd784d332b747803dbd993f5c054ce7"
		},
		{
			"TargetMeProbability.java",
			"dc1bcc8a82541b787a40b95b39f33a04d57ff59a9b36f0f26f355cbe86950bc9"
		}
	};

	private static final String[] OVERLAY =
	{
		"AggroRule.java",
		"GetAgro.java",
		"TargetMe.java",
		"TargetMeProbability.java"
	};

	private static int _checks = 0;
	private static final List<String> FAILS = new ArrayList<>();

	public static void main(String[] args) throws Exception
	{
		if (args.length < 1)
		{
			System.out.println("FAIL: usage AggroRuleTest <project root>");
			System.exit(2);
		}
		final Path root = Paths.get(args[0]);

		truthTable();
		versionGuard(root.resolve(Paths.get("L2J_Mobius", "L2J_Mobius_CT_0_Interlude", "dist", "game", "data", "scripts", "handlers", "skill", "effects")));
		overlayText(root.resolve(Paths.get("src", "datapack", "scripts", "handlers", "skill", "effects")), root.resolve(Paths.get("L2J_Mobius", "L2J_Mobius_CT_0_Interlude", "dist", "game", "data", "scripts", "handlers", "skill", "effects")));

		if (FAILS.isEmpty() && (_checks > 0))
		{
			System.out.println("ALL OK, " + _checks);
			System.exit(0);
		}
		System.out.println("FAIL: " + FAILS.size() + " of " + _checks);
		for (String f : FAILS)
		{
			System.out.println("  - " + f);
		}
		System.exit(1);
	}

	private static void truthTable()
	{
		// Owner quiz 08.12.
		rule("white stranger", false);
		rule("flagged stranger", true, "flagged");
		rule("red stranger (karma counts as flagged)", true, "flagged");
		rule("mutual clan war, target white", true, "mutualWar");
		rule("one-sided clan war, target white", false);
		rule("party member with a flag", false, "party", "flagged");
		rule("command channel member with a flag", false, "channel", "flagged");
		rule("clan mate with a flag", false, "clan", "flagged");
		rule("alliance member with a flag", false, "ally", "flagged");
		rule("duel with a clan mate", true, "duel", "clan");
		rule("duel with a party member in a peace zone", true, "duel", "party", "peace");
		rule("same Olympiad game", true, "olympiad");
		rule("same Olympiad game, clan mate", true, "olympiad", "clan", "ally");
		rule("arena, white stranger", true, "arena");
		rule("arena, party member", false, "arena", "party");
		rule("arena, command channel member", false, "arena", "channel");
		rule("arena, clan mate", false, "arena", "clan");
		rule("arena, ally", false, "arena", "ally");
		rule("siege zone, enemy, white", true, "siegeZone");
		rule("siege zone, siege friend", false, "siegeZone", "siegeFriend");
		rule("siege zone, siege friend with a flag", false, "siegeZone", "siegeFriend", "flagged");
		rule("siege zone, clan mate", false, "siegeZone", "clan");
		rule("siege zone, alliance member", false, "siegeZone", "ally");
		rule("siege zone, party member", false, "siegeZone", "party");
		rule("peace zone, flagged", false, "peace", "flagged");
		rule("peace zone, mutual war", false, "peace", "mutualWar");
		rule("peace zone, arena flag set too", false, "peace", "arena");
		rule("mutual war, party member", false, "mutualWar", "party");
		rule("flagged and mutual war", true, "flagged", "mutualWar");

		// Not a player on either side: no rule (monsters, NPC casters).
		check("pulls(null, null) - no player caster", AggroRule.pulls(null, null));
	}

	private static void rule(String name, boolean expected, String... facts)
	{
		final Set<String> on = new HashSet<>(Arrays.asList(facts));
		for (String f : facts)
		{
			if (!Arrays.asList(FACTS).contains(f))
			{
				FAILS.add(name + ": unknown fact " + f);
				_checks++;
				return;
			}
		}
		final boolean got = AggroRule.allowed(on.contains("duel"), on.contains("olympiad"), on.contains("peace"), on.contains("party"), on.contains("channel"), on.contains("arena"), on.contains("clan"), on.contains("ally"), on.contains("siegeFriend"), on.contains("siegeZone"), on.contains("mutualWar"), on.contains("flagged"));
		check(name + " -> expected " + (expected ? "pull" : "no pull") + ", got " + (got ? "pull" : "no pull"), got == expected);
	}

	private static void versionGuard(Path stockDir) throws Exception
	{
		final MessageDigest sha = MessageDigest.getInstance("SHA-256");
		for (String[] s : STOCK)
		{
			final Path file = stockDir.resolve(s[0]);
			if (!Files.isRegularFile(file))
			{
				check("stock " + s[0] + " exists at " + file, false);
				continue;
			}
			final byte[] lf = lf(file).getBytes(StandardCharsets.UTF_8);
			final StringBuilder hex = new StringBuilder();
			for (byte b : sha.digest(lf))
			{
				hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
			}
			check("stock " + s[0] + " unchanged (sha256 " + hex + ")", hex.toString().equals(s[1]));
		}
	}

	private static void overlayText(Path overlayDir, Path stockDir) throws Exception
	{
		for (String name : OVERLAY)
		{
			final Path file = overlayDir.resolve(name);
			if (!Files.isRegularFile(file))
			{
				check("overlay " + name + " exists", false);
				continue;
			}
			final String text = lf(file);
			check("overlay " + name + " does not name the bots' module", !text.toLowerCase(Locale.ROOT).contains("aibots"));
			check("overlay " + name + " is in package handlers.skill.effects", text.contains("\npackage handlers.skill.effects;\n"));
			if (!name.equals("AggroRule.java"))
			{
				check("overlay " + name + " calls AggroRule.pulls", text.contains("AggroRule.pulls(effector, "));
				final Path stock = stockDir.resolve(name);
				if (Files.isRegularFile(stock))
				{
					final String stockText = lf(stock);
					final int cut = stockText.indexOf("\npackage ");
					check("overlay " + name + " keeps the stock license header", (cut > 0) && text.startsWith(stockText.substring(0, cut + 1)));
				}
			}
		}
	}

	private static String lf(Path file) throws Exception
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n").replace("\r", "\n");
	}

	private static void check(String name, boolean ok)
	{
		_checks++;
		if (!ok)
		{
			FAILS.add(name);
		}
	}
}
