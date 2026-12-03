/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 30.11c (bug report 29.11 item 9, user quiz 30.11): names of the bots by their people and sex. Data and logic only - no core
 * calls; whether a name is free is checked by AiBotManager.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

/**
 * A name is a start and an ending of the bot's people (humans, elves, dark elves, orcs, dwarves), the ending by its sex; when the
 * short names are taken, one or two middle syllables go in between ("Aldren" - "Aldaren") - never a digit (the old generator had
 * 600 names for everybody and added two digits, then "Bot1234"). {@value #STARTS} starts x {@value #ENDS} endings give
 * {@value #SHORT} short names for one people and sex, x {@value #MIDDLES} with a middle syllable.
 * <p>
 * The sex is chosen with the name, before the character exists: {@link #reserve} keeps it until {@link #sexOf} is asked by
 * AiBot.createCharacter.
 */
final class AiNames
{
	static final int STARTS = 40;
	static final int ENDS = 14;
	static final int MIDDLES = 12;
	static final int SHORT = STARTS * ENDS;

	/** Per people: starts, middles, endings of men, endings of women. */
	private record Table(String[] starts, String[] middles, String[] men, String[] women)
	{
	}

	private static final Table HUMAN = new Table(new String[]
	{
		"Al", "Bran", "Ced", "Dor", "Ed", "Gar", "Hal", "Ian", "Jar", "Kel", "Lor", "Mar", "Nor", "Os", "Per", "Rad", "Sig", "Tor", "Ul", "Val", "Wil", "Ber", "Cor", "Dar", "Fen", "Gal", "Hen", "Rol", "Ste", "Tre", "Ald", "Bor", "Cas", "Dun", "Erm", "Fal", "Gre", "Har", "Lud", "Ray"
	}, new String[]
	{
		"a", "e", "i", "o", "an", "ar", "el", "en", "or", "ad", "im", "ul"
	}, new String[]
	{
		"ric", "mund", "win", "den", "gar", "ard", "bert", "ren", "ton", "vin", "dor", "mar", "rik", "old"
	}, new String[]
	{
		"a", "ia", "ena", "ina", "lyn", "ana", "ela", "ira", "ora", "eth", "ys", "anne", "ild", "isa"
	});
	private static final Table ELF = new Table(new String[]
	{
		"Ael", "Cael", "Ela", "Fae", "Gala", "Ith", "Lae", "Lin", "Mel", "Nae", "Syl", "Tha", "Vae", "Aer", "Elu", "Fin", "Ari", "Eri", "Ila", "Lor", "Nim", "Sae", "Tae", "Ula", "Ysa", "Ama", "Cel", "Ere", "Ole", "Rua", "Sha", "Thi", "Lia", "Mae", "Ane", "Eil", "Fen", "Gil", "Hal", "Ion"
	}, new String[]
	{
		"a", "e", "i", "an", "el", "en", "ir", "il", "la", "na", "ri", "th"
	}, new String[]
	{
		"dor", "ion", "las", "rin", "thir", "nor", "ril", "dir", "vyr", "lan", "mir", "ros", "thas", "dil"
	}, new String[]
	{
		"wen", "iel", "eth", "anna", "riel", "lia", "nis", "ara", "wyn", "sha", "ala", "ria", "ith", "ndra"
	});
	private static final Table DARK_ELF = new Table(new String[]
	{
		"Zha", "Vel", "Nyx", "Dra", "Mal", "Xil", "Ryl", "Sor", "Tza", "Vor", "Zar", "Kae", "Nal", "Ilz", "Qua", "Rhy", "Shy", "Tal", "Ulv", "Vex", "Yaz", "Bel", "Dhu", "Ghe", "Jar", "Kyr", "Lil", "Myr", "Nez", "Phe", "Sab", "Tor", "Urd", "Vyr", "Zil", "Alv", "Dre", "Elk", "Mer", "Nym"
	}, new String[]
	{
		"a", "e", "i", "y", "ar", "il", "yr", "ae", "en", "iz", "ra", "za"
	}, new String[]
	{
		"ril", "zen", "rak", "dar", "nyr", "vax", "lor", "ryn", "zar", "tor", "mir", "drin", "kas", "vyr"
	}, new String[]
	{
		"ra", "yra", "ith", "ara", "nia", "zra", "lyth", "ess", "ynn", "ira", "lis", "zha", "vra", "ene"
	});
	private static final Table ORC = new Table(new String[]
	{
		"Gro", "Ur", "Kar", "Zug", "Mog", "Dra", "Tok", "Var", "Gar", "Rak", "Bor", "Thr", "Kru", "Naz", "Gor", "Hak", "Mur", "Og", "Rag", "Sha", "Tur", "Ug", "Vok", "Zar", "Bru", "Dur", "Gha", "Kor", "Lug", "Maz", "Nar", "Rok", "Skar", "Tar", "Urg", "Vra", "Yar", "Zog", "Bak", "Dro"
	}, new String[]
	{
		"a", "o", "u", "ak", "ar", "og", "uk", "ur", "ag", "ok", "az", "um"
	}, new String[]
	{
		"kar", "gash", "mok", "rok", "dak", "gul", "tar", "zag", "nak", "bash", "grim", "thak", "rug", "kul"
	}, new String[]
	{
		"zha", "ka", "ra", "sha", "ga", "na", "rka", "ula", "asha", "gra", "tha", "za", "mka", "una"
	});
	private static final Table DWARF = new Table(new String[]
	{
		"Dor", "Bal", "Thor", "Gim", "Bro", "Dur", "Kor", "Nor", "Brun", "Fal", "Gar", "Har", "Kil", "Mor", "Odr", "Rur", "Tor", "Bof", "Dag", "Gro", "Hul", "Kaz", "Lod", "Mag", "Nal", "Rag", "Sig", "Thr", "Ulf", "Vor", "Bar", "Dun", "Fro", "Gol", "Hod", "Bim", "Dwa", "Gund", "Krag", "Stei"
	}, new String[]
	{
		"a", "i", "o", "u", "in", "ar", "ur", "ol", "im", "un", "al", "ri"
	}, new String[]
	{
		"bin", "rin", "lin", "din", "gar", "mund", "nar", "dur", "grim", "li", "ni", "rik", "bor", "vald"
	}, new String[]
	{
		"da", "ra", "na", "lda", "runa", "dis", "bera", "hild", "la", "ga", "rda", "gret", "sa", "tha"
	});

	/** What does not read as a name: the same letter three times, three vowels or four consonants in a row. */
	private static final Pattern UGLY = Pattern.compile("(.)\\1\\1|[aeiouy]{3}|[^aeiouy]{4}");
	/** Lower-case name -> the sex chosen with it, until the character is created. */
	private static final Map<String, Boolean> RESERVED = new ConcurrentHashMap<>();

	private AiNames()
	{
	}

	/** The people of a base class (0 / 10 human, 18 / 25 elf, 31 / 38 dark elf, 44 / 49 orc, 53 dwarf - AiBot.BASE_CLASS_IDS). */
	static String raceOf(int baseClassId)
	{
		return baseClassId >= 53 ? "DWARF" : baseClassId >= 44 ? "ORC" : baseClassId >= 31 ? "DARK_ELF" : baseClassId >= 18 ? "ELF" : "HUMAN";
	}

	private static Table table(String race)
	{
		return switch (race == null ? "" : race)
		{
			case "ELF" -> ELF;
			case "DARK_ELF" -> DARK_ELF;
			case "ORC" -> ORC;
			case "DWARF" -> DWARF;
			default -> HUMAN;
		};
	}

	/**
	 * A name of the people and the sex: start + {@code middles} middle syllables (0 - 2) + ending. Letters only, 3 - 16 of them, the
	 * first one capital.
	 * @return the name, or {@code null} when this draw does not read as a name (the caller draws again)
	 */
	static String make(String race, boolean female, int middles)
	{
		final Table t = table(race);
		final ThreadLocalRandom rnd = ThreadLocalRandom.current();
		final StringBuilder sb = new StringBuilder(t.starts()[rnd.nextInt(t.starts().length)]);
		for (int i = 0; i < middles; i++)
		{
			sb.append(t.middles()[rnd.nextInt(t.middles().length)]);
		}
		final String[] ends = female ? t.women() : t.men();
		sb.append(ends[rnd.nextInt(ends.length)]);
		final String low = sb.toString().toLowerCase(Locale.ROOT);
		if ((low.length() < 3) || (low.length() > 16) || UGLY.matcher(low).find())
		{
			return null;
		}
		return Character.toUpperCase(low.charAt(0)) + low.substring(1);
	}

	/** The sex goes with the name: kept until the character of that name is created. */
	static void reserve(String name, boolean female)
	{
		if (RESERVED.size() > 2000)
		{
			RESERVED.clear(); // Names drawn and never used (a failed creation) do not pile up for ever.
		}
		RESERVED.put(name.toLowerCase(Locale.ROOT), female);
	}

	/** The sex chosen with the name, or {@code otherwise} for a name that was not drawn here (a GM's own "//aibot spawn Name"). */
	static boolean sexOf(String name, boolean otherwise)
	{
		final Boolean female = name == null ? null : RESERVED.remove(name.toLowerCase(Locale.ROOT));
		return female == null ? otherwise : female;
	}
}
