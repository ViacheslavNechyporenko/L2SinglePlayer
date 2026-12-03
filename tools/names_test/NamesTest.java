package org.l2jmobius.gameserver.aibots;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Core 30.11c harness: the bots' names by people and sex (AiNames). No game, no database: only the generator.
 * <p>
 * {@code javac -d <out> -cp <module classes> tools\names_test\NamesTest.java}, then
 * {@code java -cp <out>;<module classes> org.l2jmobius.gameserver.aibots.NamesTest}.
 */
public class NamesTest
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

	/** {@code draws} draws: the distinct names; counts the draws refused (null) into {@code refused[0]}. */
	static Set<String> draw(String race, boolean female, int middles, int draws, int[] refused)
	{
		final Set<String> names = new HashSet<>();
		for (int i = 0; i < draws; i++)
		{
			final String name = AiNames.make(race, female, middles);
			if (name == null)
			{
				refused[0]++;
			}
			else
			{
				names.add(name);
			}
		}
		return names;
	}

	public static void main(String[] args)
	{
		final String[] races =
		{
			"HUMAN",
			"ELF",
			"DARK_ELF",
			"ORC",
			"DWARF"
		};
		final Map<String, Set<String>> shortNames = new HashMap<>();
		final Set<String> all = new HashSet<>();
		int total = 0;
		for (String race : races)
		{
			for (boolean female : new boolean[]
			{
				false,
				true
			})
			{
				final String who = race + (female ? " women" : " men");
				final int[] refused = new int[1];
				final Set<String> names = draw(race, female, 0, 20_000, refused);
				shortNames.put(who, names);
				boolean shape = true;
				String wrong = "";
				for (String n : names)
				{
					// The rule of AiBot.isValidName (a letter, then 2 - 15 letters or digits) and of this task: letters only, one capital.
					if (!n.matches("[A-Z][a-z]{2,15}"))
					{
						shape = false;
						wrong = n;
					}
				}
				check(shape, who + ": every short name is 3-16 letters, one capital, no digit" + (shape ? "" : " - " + wrong));
				check(names.size() >= 350, who + ": " + names.size() + " distinct short names of " + AiNames.SHORT + " possible (at least 350)");
				check(refused[0] < 8_000, who + ": " + refused[0] + " of 20000 draws refused as unreadable (under 40 %)");
				final int[] refusedLong = new int[1];
				final Set<String> longer = draw(race, female, 1, 60_000, refusedLong);
				check(longer.size() >= 3_000, who + ": " + longer.size() + " distinct names with a middle syllable (at least 3000)");
				boolean longShape = true;
				for (String n : longer)
				{
					longShape &= n.matches("[A-Z][a-z]{2,15}");
				}
				check(longShape, who + ": names with a middle syllable keep the shape");
				final Set<String> longest = draw(race, female, 2, 20_000, new int[1]);
				boolean longestShape = !longest.isEmpty();
				for (String n : longest)
				{
					longestShape &= n.matches("[A-Z][a-z]{2,15}");
				}
				check(longestShape, who + ": names with two middle syllables keep the shape (" + longest.size() + " distinct)");
				total += names.size() + longer.size();
				all.addAll(names);
				all.addAll(longer);
			}
		}
		check(total >= 40_000, "all peoples and sexes: " + total + " names without a digit (the old generator had 600)");

		// Men and women of one people do not share short names; peoples share few.
		for (String race : races)
		{
			final Set<String> both = new HashSet<>(shortNames.get(race + " men"));
			both.retainAll(shortNames.get(race + " women"));
			check(both.isEmpty(), race + ": no short name is both a man's and a woman's" + (both.isEmpty() ? "" : " - " + both.iterator().next()));
		}
		final Set<String> orcElf = new HashSet<>(shortNames.get("ORC men"));
		orcElf.retainAll(shortNames.get("ELF men"));
		check(orcElf.isEmpty(), "orc men and elf men share no short name" + (orcElf.isEmpty() ? "" : " - " + orcElf.iterator().next()));

		// The people by the base class id (AiBot.BASE_CLASS_IDS: 0, 10, 18, 25, 31, 38, 44, 49, 53).
		check("HUMAN".equals(AiNames.raceOf(0)) && "HUMAN".equals(AiNames.raceOf(10)), "base classes 0 and 10 - humans");
		check("ELF".equals(AiNames.raceOf(18)) && "ELF".equals(AiNames.raceOf(25)), "base classes 18 and 25 - elves");
		check("DARK_ELF".equals(AiNames.raceOf(31)) && "DARK_ELF".equals(AiNames.raceOf(38)), "base classes 31 and 38 - dark elves");
		check("ORC".equals(AiNames.raceOf(44)) && "ORC".equals(AiNames.raceOf(49)), "base classes 44 and 49 - orcs");
		check("DWARF".equals(AiNames.raceOf(53)), "base class 53 - dwarves");

		// The sex goes with the name once; a name not drawn here keeps the caller's own choice.
		AiNames.reserve("Sylwen", true);
		check(AiNames.sexOf("sylwen", false), "a reserved woman's name gives a woman (any letter case)");
		check(!AiNames.sexOf("Sylwen", false), "the reservation is used once");
		check(AiNames.sexOf("GmTyped", true) && !AiNames.sexOf("GmTyped", false), "a name not drawn here - the caller's own choice");
		check(!AiNames.sexOf(null, false), "no name - the caller's own choice");

		// An unknown people falls back to the human table instead of failing.
		check(!draw("KAMAEL", false, 0, 2_000, new int[1]).isEmpty(), "an unknown people still gets names");

		System.out.println("samples: " + sample("HUMAN", false) + ", " + sample("HUMAN", true) + ", " + sample("ELF", false) + ", " + sample("ELF", true) + ", " + sample("DARK_ELF", false) + ", " + sample("DARK_ELF", true) + ", " + sample("ORC", false) + ", " + sample("ORC", true) + ", " + sample("DWARF", false) + ", " + sample("DWARF", true));
		System.out.println((bad == 0 ? "ALL OK, " : "FAILED " + bad + " of ") + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	static String sample(String race, boolean female)
	{
		for (int i = 0; i < 100; i++)
		{
			final String n = AiNames.make(race, female, 0);
			if (n != null)
			{
				return n;
			}
		}
		return "?";
	}
}
