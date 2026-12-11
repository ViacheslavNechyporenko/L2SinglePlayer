/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Harness (owner request 11.12, ADR-0052): //aibot add <profession> [count] - what the GM typed -> the 2nd profession
 * (AiCareer.rosterClass): id, name without regard to case / spaces / underscores, short names, the start of a name.
 * No game, no database, no KB, no datapack: the module classes and the core's PlayerClass enum.
 */
package org.l2jmobius.gameserver.aibots;

public final class AddCmdTest
{
	private static int _checks;
	private static int _failed;

	private static void check(String what, boolean ok)
	{
		_checks++;
		if (!ok)
		{
			_failed++;
			System.out.println("FAIL: " + what);
		}
	}

	private static void is(String typed, int expected)
	{
		final int got = AiCareer.rosterClass(typed);
		check("rosterClass(\"" + typed + "\") = " + got + ", expected " + expected, got == expected);
	}

	public static void main(String[] args)
	{
		try
		{
			// Ids: only the 31 2nd professions.
			is("9", 9);
			is("2", 2);
			is("57", 57);
			is("1", -1); // Warrior - a 1st profession.
			is("0", -1); // Human Fighter - a base class.
			is("88", -1); // Duelist - a 3rd profession.
			is("999", -1);
			// Names: case, spaces, underscores.
			is("hawkeye", 9);
			is("Hawkeye", 9);
			is("HAWKEYE", 9);
			is("silver ranger", 24);
			is("SILVER_RANGER", 24);
			is("SilverRanger", 24);
			is("treasure hunter", 8);
			is("bounty_hunter", 55);
			is("elder", 30);
			is("elven elder", 30);
			is("shillien elder", 43);
			// Short names of the players.
			is("ee", 30);
			is("se", 43);
			is("bd", 34);
			is("sws", 21);
			is("he", 9);
			is("pp", 17);
			is("bp", 16);
			is("th", 8);
			is("ws", 57);
			is("bh", 55);
			is("ol", 51);
			is("wc", 52);
			// The start of a name: three letters or more, one profession only.
			is("glad", 2);
			is("necr", 13);
			is("destr", 46);
			is("tyr", 48);
			is("pal", 5);
			is("war", -1); // Warlord, Warlock, Warcryer, Warsmith.
			is("phantom", -1); // Phantom Ranger, Phantom Summoner.
			is("phantomr", 37);
			is("phantom s", 41);
			is("sp", -1); // Too short for a start.
			is("spell", -1); // Spellsinger, Spellhowler.
			is("spells", 27);
			// Nothing and nonsense.
			is("", -1);
			is(null, -1);
			is("   ", -1);
			is("dragon", -1);
			is("warrior", -1);
			is("fighter", -1);
			// Every profession of the roster is found by its own name and by its id, and grows from a base class.
			for (int id : AiCareer.ROSTER)
			{
				final String name = AiCareer.rosterName(id);
				check("name of " + id + " is a word: " + name, (name != null) && name.matches("[A-Z_]+"));
				is(name, id);
				is(String.valueOf(id), id);
				check("base of " + id + " is a base class", AiCareer.baseOf(id) >= 0);
			}
			final String text = AiCareer.rosterText();
			check("rosterText lists " + AiCareer.ROSTER.length + " professions: " + text, text.split(", ").length == AiCareer.ROSTER.length);
			check("rosterText starts with the lowest id", text.startsWith("2 GLADIATOR"));
			check("rosterText has the id before the name", text.contains("9 HAWKEYE") && text.contains("57 WARSMITH"));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("ADD CMD TEST FAILED: " + t);
			System.exit(1);
		}
		if (_failed > 0)
		{
			System.out.println("ADD CMD TEST FAILED: " + _failed + " of " + _checks);
			System.exit(1);
		}
		System.out.println("ADD CMD TEST ALL OK, " + _checks);
		System.exit(0);
	}
}
