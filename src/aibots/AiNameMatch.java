/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0089 (owner report and quiz 20.12): which bots a chat line names - by the exact name, by its sound, by one wrong letter.
 * No core calls: only the JDK.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * ADR-0089 (owner report 20.12: "the bots did not react to what I wrote, I addressed them by name" - «Берира, привет» for Berira and
 * "Haldr можно с вами" for Haldir went to nobody): which bots a chat line names. Only the JDK.<br>
 * A name spelled exactly wins. Without one: the same name by its sound (Cyrillic for Latin, w / v, x / ks, doubled letters), a Russian
 * case ending («Талару»), and - only where the caller allows it, among the few bots that hear the line - one wrong, missing, extra
 * or swapped letter in a name of {@value #TYPO_MIN}+ letters with the same first letter.
 */
final class AiNameMatch
{
	/** A name shorter than this (by its sound) is matched only whole: one wrong letter of a short name is another word. */
	static final int TYPO_MIN = 5;
	/** A word shorter than this (by its sound) names nobody by its sound alone («да», "ok"). */
	static final int SOUND_MIN = 4;
	/** The Russian case endings of a name in a line («Талару», «Халдиром», «Берире»), by their sound. */
	private static final String[] ENDINGS =
	{
		"om",
		"em",
		"oi",
		"ei",
		"a",
		"u",
		"e",
		"i",
		"o"
	};

	private AiNameMatch()
	{
	}

	/** The name stands in the line as a whole word, letter for letter ("Alex" is not inside "Alexander"). */
	static boolean exact(String lowerText, String name)
	{
		if ((lowerText == null) || (name == null) || name.isEmpty())
		{
			return false;
		}
		final String n = name.toLowerCase(Locale.ROOT);
		int i = lowerText.indexOf(n);
		while (i >= 0)
		{
			final boolean startOk = (i == 0) || !Character.isLetterOrDigit(lowerText.charAt(i - 1));
			final int end = i + n.length();
			final boolean endOk = (end >= lowerText.length()) || !Character.isLetterOrDigit(lowerText.charAt(end));
			if (startOk && endOk)
			{
				return true;
			}
			i = lowerText.indexOf(n, i + 1);
		}
		return false;
	}

	/**
	 * Those of {@code who} the line names: the ones spelled exactly, else the ones named by sound.
	 * @param typo one wrong letter counts too (only for a short list of hearers: among every bot of the server it would catch plain words)
	 */
	static <T> List<T> named(String text, Collection<T> who, Function<T, String> nameOf, boolean typo)
	{
		final List<T> out = new ArrayList<>();
		if ((text == null) || text.isBlank() || (who == null) || who.isEmpty())
		{
			return out;
		}
		final String lower = text.toLowerCase(Locale.ROOT);
		for (T t : who)
		{
			if (exact(lower, nameOf.apply(t)))
			{
				out.add(t);
			}
		}
		if (!out.isEmpty())
		{
			return out;
		}
		final List<String> words = words(text);
		for (T t : who)
		{
			final String name = nameOf.apply(t);
			for (String w : words)
			{
				if (close(w, name, typo))
				{
					out.add(t);
					break;
				}
			}
		}
		return out;
	}

	/** The line names {@code name}: exactly, or by sound (see {@link #close}). */
	static boolean mentions(String text, String name, boolean typo)
	{
		if ((text == null) || (name == null))
		{
			return false;
		}
		if (exact(text.toLowerCase(Locale.ROOT), name))
		{
			return true;
		}
		for (String w : words(text))
		{
			if (close(w, name, typo))
			{
				return true;
			}
		}
		return false;
	}

	/** The words of a line: runs of letters and digits. */
	static List<String> words(String text)
	{
		final List<String> out = new ArrayList<>();
		if (text == null)
		{
			return out;
		}
		for (String w : text.split("[^\\p{L}\\p{Nd}]+"))
		{
			if (!w.isEmpty())
			{
				out.add(w);
			}
		}
		return out;
	}

	/**
	 * One word of a line is the name by its sound: the same sound; a Cyrillic word with a case ending on the name's stem; with
	 * {@code typo} - one letter off in a name of {@value #TYPO_MIN}+ letters that starts with the same letter.
	 */
	static boolean close(String word, String name, boolean typo)
	{
		if ((word == null) || (name == null))
		{
			return false;
		}
		final String w = sound(word);
		final String n = sound(name);
		if ((w.length() < SOUND_MIN) || (n.length() < SOUND_MIN))
		{
			return false;
		}
		if (same(w, n, word))
		{
			return true;
		}
		// ADR-0090 (run 20.12: «Клод» was not Claude - "klod" against "klaude"): the name as it is said aloud - "au" is "o", the last "e" is mute.
		final String said = said(n);
		if (!said.equals(n) && (said.length() >= SOUND_MIN) && same(w, said, word))
		{
			return true;
		}
		return typo && (n.length() >= TYPO_MIN) && (w.charAt(0) == n.charAt(0)) && oneOff(w, n);
	}

	/** The word is the name by sound, or (a Cyrillic word) the name's stem with a Russian ending. */
	private static boolean same(String w, String n, String word)
	{
		if (w.equals(n))
		{
			return true;
		}
		if (cyrillic(word))
		{
			final String stem = stem(n);
			if (stem.length() >= (SOUND_MIN - 1))
			{
				for (String e : ENDINGS)
				{
					if (w.endsWith(e) && w.substring(0, w.length() - e.length()).equals(stem))
					{
						return true;
					}
				}
			}
		}
		return false;
	}

	/** A Latin name as it is said aloud: "au" - "o", a mute "e" after a consonant at the end dropped ("klaude" - "klod"). */
	static String said(String sound)
	{
		String s = sound.replace("au", "o");
		final int last = s.length() - 1;
		if ((last > 1) && (s.charAt(last) == 'e') && ("aeiou".indexOf(s.charAt(last - 1)) < 0))
		{
			s = s.substring(0, last);
		}
		return s;
	}

	/** The name without its last vowel (the stem the Russian endings are put on). */
	private static String stem(String sound)
	{
		final int last = sound.length() - 1;
		return (last > 0) && ("aeiou".indexOf(sound.charAt(last)) >= 0) ? sound.substring(0, last) : sound;
	}

	private static boolean cyrillic(String word)
	{
		for (int i = 0; i < word.length(); i++)
		{
			if (Character.UnicodeBlock.of(word.charAt(i)) == Character.UnicodeBlock.CYRILLIC)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * A word by its sound, in plain Latin letters: Cyrillic letter by letter, then w = v, y / j = i, x = ks, q / ck / c = k (c before
	 * e and i = s), ph = f, th = t, kh = h, no doubled letters.
	 */
	static String sound(String word)
	{
		if (word == null)
		{
			return "";
		}
		final String low = word.toLowerCase(Locale.ROOT);
		final StringBuilder latin = new StringBuilder();
		for (int i = 0; i < low.length(); i++)
		{
			final char c = low.charAt(i);
			switch (c)
			{
				case 'а' -> latin.append('a');
				case 'б' -> latin.append('b');
				case 'в' -> latin.append('v');
				case 'г' -> latin.append('g');
				case 'д' -> latin.append('d');
				case 'е', 'ё', 'э' -> latin.append('e');
				case 'ж' -> latin.append("zh");
				case 'з' -> latin.append('z');
				case 'и', 'й', 'ы' -> latin.append('i');
				case 'к' -> latin.append('k');
				case 'л' -> latin.append('l');
				case 'м' -> latin.append('m');
				case 'н' -> latin.append('n');
				case 'о' -> latin.append('o');
				case 'п' -> latin.append('p');
				case 'р' -> latin.append('r');
				case 'с' -> latin.append('s');
				case 'т' -> latin.append('t');
				case 'у' -> latin.append('u');
				case 'ф' -> latin.append('f');
				case 'х' -> latin.append('h');
				case 'ц' -> latin.append("ts");
				case 'ч' -> latin.append("ch");
				case 'ш', 'щ' -> latin.append("sh");
				case 'ъ', 'ь' ->
				{
					// No sound of its own.
				}
				case 'ю' -> latin.append("iu");
				case 'я' -> latin.append("ia");
				default ->
				{
					if (Character.isLetterOrDigit(c))
					{
						latin.append(c);
					}
				}
			}
		}
		final StringBuilder out = new StringBuilder();
		for (int i = 0; i < latin.length(); i++)
		{
			final char c = latin.charAt(i);
			final char next = (i + 1) < latin.length() ? latin.charAt(i + 1) : 0;
			String s;
			if ((c == 'p') && (next == 'h'))
			{
				s = "f";
				i++;
			}
			else if ((c == 't') && (next == 'h'))
			{
				s = "t";
				i++;
			}
			else if ((c == 'k') && (next == 'h'))
			{
				s = "h";
				i++;
			}
			else if ((c == 'c') && (next == 'k'))
			{
				s = "k";
				i++;
			}
			else if ((c == 'c') && (next == 'h'))
			{
				s = "ch";
				i++;
			}
			else if (c == 'c')
			{
				s = (next == 'e') || (next == 'i') || (next == 'y') ? "s" : "k";
			}
			else if (c == 'w')
			{
				s = "v";
			}
			else if ((c == 'y') || (c == 'j'))
			{
				s = "i";
			}
			else if (c == 'x')
			{
				s = "ks";
			}
			else if (c == 'q')
			{
				s = "k";
			}
			else
			{
				s = String.valueOf(c);
			}
			for (int k = 0; k < s.length(); k++)
			{
				final char ch = s.charAt(k);
				if ((out.length() == 0) || (out.charAt(out.length() - 1) != ch))
				{
					out.append(ch);
				}
			}
		}
		return out.toString();
	}

	/** The two differ by exactly one letter: wrong, missing, extra, or two neighbours swapped. */
	static boolean oneOff(String a, String b)
	{
		final int la = a.length();
		final int lb = b.length();
		if (Math.abs(la - lb) > 1)
		{
			return false;
		}
		int i = 0;
		while ((i < la) && (i < lb) && (a.charAt(i) == b.charAt(i)))
		{
			i++;
		}
		if ((i == la) && (i == lb))
		{
			return false; // The same word.
		}
		if (la == lb)
		{
			if (a.regionMatches(i + 1, b, i + 1, la - i - 1))
			{
				return true; // One wrong letter.
			}
			return ((i + 1) < la) && (a.charAt(i) == b.charAt(i + 1)) && (a.charAt(i + 1) == b.charAt(i)) && a.regionMatches(i + 2, b, i + 2, la - i - 2); // Two swapped.
		}
		final String longer = la > lb ? a : b;
		final String shorter = la > lb ? b : a;
		return longer.regionMatches(i + 1, shorter, i, shorter.length() - i); // One missing / extra letter.
	}
}
