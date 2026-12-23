package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * ADR-0090: the echo guard of a bot's memory and the plain line of an outcome (logic, JDK only).
 * <p>
 * Run 20.12: every note of the companion about her owner was one phrase the model kept repeating ("не ушёл в тени, как другие"):
 * each new memory was written from the notes before it, her replies repeated the phrase and the repeat guard cut them - she was
 * mute. And when the model gave nothing, the raw outcome went to the chat together with the word meant for the model
 * ("Valerie дал тебе трейдом: ... (подарок). Поблагодари его").
 */
final class AiEcho
{
	/** Words in a row said twice inside one line: the line loops. */
	static final int LOOP_RUN = 4;
	/** Words in a row shared by two notes: they say the same thing. */
	static final int ECHO_RUN = 5;
	/** First words of a sentence that is an instruction for the model, not a line for the chat. */
	private static final Set<String> ORDERS = Set.of("поблагодари", "скажи", "попроси", "ответь", "объясни", "извинись", "предложи", "спроси", "напиши", "сообщи");

	private AiEcho()
	{
	}

	/** The words of a line: lower case, letters and digits only. */
	static String[] words(String text)
	{
		final String t = text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} ]", " ").replaceAll("\\s+", " ").trim();
		return t.isEmpty() ? new String[0] : t.split(" ");
	}

	/** The line says the same {@value #LOOP_RUN} words in a row twice ("не ушёл в тени ... не ушёл в тени"). */
	static boolean loops(String text)
	{
		final String[] w = words(text);
		for (int i = 0; (i + (2 * LOOP_RUN)) <= w.length; i++)
		{
			for (int j = i + LOOP_RUN; (j + LOOP_RUN) <= w.length; j++)
			{
				if (same(w, i, w, j, LOOP_RUN))
				{
					return true;
				}
			}
		}
		return false;
	}

	/** Two notes say the same: equal words, or {@value #ECHO_RUN} words in a row shared. */
	static boolean echoes(String a, String b)
	{
		final String[] wa = words(a);
		final String[] wb = words(b);
		if ((wa.length == 0) || (wb.length == 0))
		{
			return false;
		}
		if (Arrays.equals(wa, wb))
		{
			return true;
		}
		final Set<String> runs = new HashSet<>();
		for (int i = 0; (i + ECHO_RUN) <= wa.length; i++)
		{
			runs.add(String.join(" ", Arrays.copyOfRange(wa, i, i + ECHO_RUN)));
		}
		for (int i = 0; (i + ECHO_RUN) <= wb.length; i++)
		{
			if (runs.contains(String.join(" ", Arrays.copyOfRange(wb, i, i + ECHO_RUN))))
			{
				return true;
			}
		}
		return false;
	}

	/** The note is worth keeping next to {@code kept}: it is not empty, does not loop and repeats none of them. */
	static boolean fresh(String note, Collection<String> kept)
	{
		if ((note == null) || note.isBlank() || loops(note))
		{
			return false;
		}
		for (String old : kept)
		{
			if (echoes(note, old))
			{
				return false;
			}
		}
		return true;
	}

	/** Notes read from a file (oldest first) without loops and repeats: of the notes that say the same the newest stays. */
	static List<String> distinct(Collection<String> notes)
	{
		final List<String> all = new ArrayList<>(notes);
		final List<String> out = new ArrayList<>();
		for (int i = all.size() - 1; i >= 0; i--)
		{
			if (fresh(all.get(i), out))
			{
				out.add(all.get(i));
			}
		}
		Collections.reverse(out);
		return out;
	}

	/**
	 * The outcome as a line for the chat when the model gave none: sentences that tell the model what to do ("Поблагодари его")
	 * are dropped, the first letter is a capital, the line ends with a full stop. Empty when nothing is left.
	 */
	static String plain(String outcome)
	{
		if ((outcome == null) || outcome.isBlank())
		{
			return "";
		}
		final StringBuilder sb = new StringBuilder();
		for (String part : outcome.trim().split("(?<=[.!?])\\s+"))
		{
			final String[] w = words(part);
			if ((w.length == 0) || ORDERS.contains(w[0]))
			{
				continue;
			}
			sb.append(sb.length() == 0 ? "" : " ").append(part.trim());
		}
		if (sb.length() == 0)
		{
			return "";
		}
		sb.setCharAt(0, Character.toUpperCase(sb.charAt(0)));
		final char last = sb.charAt(sb.length() - 1);
		return (last == '.') || (last == '!') || (last == '?') || (last == '…') ? sb.toString() : sb.append('.').toString();
	}

	private static boolean same(String[] a, int i, String[] b, int j, int n)
	{
		for (int k = 0; k < n; k++)
		{
			if (!a[i + k].equals(b[j + k]))
			{
				return false;
			}
		}
		return true;
	}
}
