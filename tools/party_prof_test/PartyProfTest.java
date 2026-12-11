package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Core 03.12 harness (user quiz 03.12): parties up to the full 9, a raid squad of 9, the old feud of elves and dark elves (a party refused
 * ~1 time in 6, the rest in words), the profession first (the quest from the profession level -1, the fee at +5, saved for whatever the
 * weapon, the hunting level 5 lower while it is late). No game, no database, no KB: only the static rules.
 * <p>
 * Build the module and run: {@code javac -d <out> -cp <module classes>;L2J_Mobius\build\bin tools\party_prof_test\PartyProfTest.java},
 * {@code java -cp <out>;<the same> org.l2jmobius.gameserver.aibots.PartyProfTest}.
 */
public class PartyProfTest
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

	/** {@code n} members of different professions (class ids 1..n), all of level 40, fighters. */
	static List<int[]> members(int n)
	{
		final List<int[]> list = new ArrayList<>();
		for (int i = 1; i <= n; i++)
		{
			list.add(new int[]
			{
				i,
				40,
				0
			});
		}
		return list;
	}

	public static void main(String[] args)
	{
		System.out.println("== parties up to 9");
		check(AiGroup.MAX_MEMBERS == 9, "MAX_MEMBERS = 9 (was 5)");
		check(AiGroup.MAX_WITH_SUPPORT == 9, "MAX_WITH_SUPPORT = 9 (the game's party limit)");
		check(AiGroup.fitFacts(50, 40, false, members(4)) == null, "a 5th member fits (the old limit)");
		check(AiGroup.fitFacts(50, 40, false, members(8)) == null, "a 9th member fits");
		check("группа полная".equals(AiGroup.fitFacts(50, 40, false, members(9))), "a 10th - the party is full");
		check(AiGroup.fitFacts(3, 40, false, members(8)) != null, "the same profession twice - still no");
		System.out.println("== the old feud");
		check(AiChronicle.feud("ELF", "DARK_ELF") && AiChronicle.feud("DARK_ELF", "ELF"), "elf and dark elf - either way");
		check(!AiChronicle.feud("ELF", "ELF") && !AiChronicle.feud("DARK_ELF", "DARK_ELF"), "the same race - no feud");
		check(!AiChronicle.feud("HUMAN", "DARK_ELF") && !AiChronicle.feud("ORC", "ELF") && !AiChronicle.feud("DWARF", "HUMAN"), "the other races - no refusal for the race");
		check(Math.abs(AiChronicle.FEUD_REFUSAL - (1.0 / 6)) < 1e-9, "FEUD_REFUSAL = 1/6");
		final Random rnd = new Random(3);
		int refused = 0;
		final int n = 60_000;
		for (int i = 0; i < n; i++)
		{
			refused += rnd.nextDouble() < AiChronicle.FEUD_REFUSAL ? 1 : 0;
		}
		final double share = (double) refused / n;
		check(Math.abs(share - (1.0 / 6)) < 0.01, String.format("60 000 invitations elf <-> dark elf: %.1f %% refused for the race (~16.7)", share * 100));
		check(AiChronicle.FEUD_RULE.contains("раз из шести") && AiChronicle.FEUD_RULE.contains("в словах"), "the chat persona: the feud in words, a refusal ~1 of 6");
		System.out.println("== the profession first");
		check(AiQuest.PROF_QUEST_BEFORE == 1, "the profession quest from the profession level -1 (19 / 39 / 75)");
		check(AiHunt.PROF_LATE_LEVELS == 5, "a late profession - the hunting level 5 lower");
		for (int tier = 0; tier <= 2; tier++)
		{
			final int fee = AiBrain.professionFee(tier);
			final int at = AiBrain.professionLevel(tier);
			check((fee <= 0) || (AiBrain.professionFund(tier, at, 0) == fee), "tier " + tier + ": the fee " + fee + " is saved for at Lv " + at + " with a No grade weapon (was: only with the level's grade)");
			check(AiBrain.professionFund(tier, at - 10, 0) == 0, "tier " + tier + ": nothing saved 10 levels before");
		}
		System.out.println();
		System.out.println(bad == 0 ? "ALL OK, " + ok : "FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
