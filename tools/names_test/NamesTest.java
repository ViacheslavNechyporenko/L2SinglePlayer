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

	/** ADR-0128: the real nicknames - the file, whom a nickname goes to, one nickname for one bot. */
	static void nicknames(java.nio.file.Path file)
	{
		final java.util.List<AiNames.Nick> all = AiNames.load(file);
		check(all.size() >= 1_800, all.size() + " real nicknames (two worlds of 770 bots, at least 1800)");
		final Set<Integer> bases = Set.of(0, 10, 18, 25, 31, 38, 44, 49, 53);
		final Set<String> low = new HashSet<>();
		String wrong = "";
		for (AiNames.Nick n : all)
		{
			final String l = n.name().toLowerCase();
			low.add(l);
			// A device name of Windows would break the memory file of the bot (<nick>.json).
			if (!AiBot.isValidName(n.name()) || l.matches("con|nul|aux|prn|com\\d|lpt\\d") || !bases.containsAll(n.bases()) || (n.tier() < 1) || (n.tier() > 3))
			{
				wrong += " " + n.name();
			}
		}
		check(wrong.isEmpty(), "every nickname is a character name and a file name, known classes and tiers" + wrong);
		check(low.size() == all.size(), "no nickname repeats in another letter case");
		// Words of the chat and of the game a player says to everybody: a bot must not take them for its name.
		String caught = "";
		for (String w : "привет пати баф бафы хил хилка спойл босс рейд клан помоги супер стой бей иди сюда спасибо шаман маг танк лук меч аден гиран руна фарм кач квест сервер игра друг люди давай ладно хорошо понял Claude Клод".split(" "))
		{
			for (AiNames.Nick n : all)
			{
				if (AiNameMatch.exact(w.toLowerCase(), n.name()) || AiNameMatch.close(w, n.name(), false))
				{
					caught += " " + w + "=" + n.name();
				}
			}
		}
		check(caught.isEmpty(), "no word of the chat sounds like a nickname" + caught);

		AiNames.useForTest(all);
		for (int base : bases)
		{
			final java.util.List<AiNames.Nick> order = AiNames.nicksFor(base);
			boolean sorted = order.size() == all.size();
			for (int i = 1; i < order.size(); i++)
			{
				sorted &= AiNames.rank(order.get(i - 1), base) <= AiNames.rank(order.get(i), base);
			}
			check(sorted && order.get(0).bases().contains(base) && (order.get(0).tier() == 1), "class " + base + ": every nickname once, first a hero of this class (" + order.get(0).name() + ")");
		}
		check(!AiNames.nicksFor(0).equals(AiNames.nicksFor(0)), "the order is drawn anew for every bot");
		// A world of 770 bots, nine classes in turn: nobody gets a nickname of another class.
		final Set<String> used = new HashSet<>();
		int foreign = 0;
		final Integer[] ids = bases.toArray(new Integer[0]);
		for (int i = 0; i < 770; i++)
		{
			final int base = ids[i % ids.length];
			for (AiNames.Nick n : AiNames.nicksFor(base))
			{
				if (used.add(n.name()))
				{
					foreign += AiNames.rank(n, base) > 20 ? 1 : 0;
					break;
				}
			}
		}
		check((used.size() == 770) && (foreign == 0), "770 bots: " + used.size() + " different nicknames, " + foreign + " of another class");
		check(AiNames.take("Testlady", true) && !AiNames.take("testlady", false) && AiNames.sexOf("Testlady", false), "a nickname is held by one bot until it is created");
		check(AiNames.load(file.resolveSibling("no_such_file.json")).isEmpty(), "no file - no nicknames, no failure");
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

		final java.nio.file.Path list = java.nio.file.Path.of(args[0], "kb", "nicknames.json");
		AiNames.useForTest(AiNames.load(list.resolveSibling("no_such_file.json")));
		check(AiNames.nicksFor(0).isEmpty() && (AiNames.make(AiNames.raceOf(0), true, 0) != null), "no list of names - no nicknames, a name of syllables");
		if (java.nio.file.Files.exists(list)) // the list is optional and is not a part of the project
		{
			nicknames(list);
		}

		// An unknown people falls back to the human table instead of failing.
		check(!draw("KAMAEL", false, 0, 2_000, new int[1]).isEmpty(), "an unknown people still gets names");

		System.out.println("samples: " + sample("HUMAN", false) + ", " + sample("HUMAN", true) + ", " + sample("ELF", false) + ", " + sample("ELF", true) + ", " + sample("DARK_ELF", false) + ", " + sample("DARK_ELF", true) + ", " + sample("ORC", false) + ", " + sample("ORC", true) + ", " + sample("DWARF", false) + ", " + sample("DWARF", true));
		System.out.println(bad == 0 ? "NAMES TEST ALL OK (" + ok + ")" : "NAMES TEST FAILED: " + bad + " of " + (ok + bad));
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
