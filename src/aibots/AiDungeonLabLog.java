/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0143 (owner quiz 25.12: "a full log of every lab bot in the browser in real time ... but do not trust the log alone"): the
 * timeline of the dungeon lab - what a bot meant (its debug lines), what the world showed (facts sampled by the lab), the owner's marks
 * and words, the commands and their outcomes - on one clock.
 * Logic file: no core calls (JDK only).
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The timeline (ARCHITECTURE 18zzzzg). One entry is one line: a growing number, the time, the kind, who, the text, the place. Kinds:
 * <ul>
 * <li>{@code INTENT} - a debug line of a lab bot (AiDebugLog): what it decided and why;</li>
 * <li>{@code FACT} - what the lab itself saw in the world, not from the bot's words (AiDungeonLab.sample): place, HP, target, cast,
 * monsters on it - written when it changes;</li>
 * <li>{@code MARK} - the owner's mark from the game ("=text"): his place and target at that moment;</li>
 * <li>{@code OWNER} - the owner's line to Claude from the game ("-text") or from the page; {@code CLAUDE} - the answer;</li>
 * <li>{@code CMD} - a command given to a bot by hand and its outcome; {@code SYS} - the lab's own events (created, reset, died).</li>
 * </ul>
 * The last {@value #KEEP} entries stay in memory (the page and Claude read them by number); every entry also goes to
 * {@code log\aibots\dungeon_lab.log}, written by the lab's tick, never by a bot's thread.
 */
final class AiDungeonLabLog
{
	static final int KEEP = 30_000;
	/** The most entries of one answer. */
	static final int PAGE = 2_000;
	static final Set<String> KINDS = Set.of("INTENT", "FACT", "MARK", "OWNER", "CLAUDE", "CMD", "SYS", "RAID"); // RAID - the raid lab's lines (AiDungeonLab.note).
	/** The kinds Claude waits for ({@code /api/dlab/inbox}). */
	static final Set<String> INBOX = Set.of("MARK", "OWNER");
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
	static volatile Path file = Path.of("log", "aibots", "dungeon_lab.log");

	record Entry(long seq, long at, String kind, String who, String text, int x, int y, int z)
	{
		String line()
		{
			return LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.systemDefault()).format(TIME) + " " + pad(kind, 6) + " " + pad(who, 16) + " | " + text + ((x == 0) && (y == 0) ? "" : " @" + x + "," + y + "," + z);
		}

		String json()
		{
			return "{\"seq\":" + seq + ",\"at\":" + at + ",\"kind\":\"" + kind + "\",\"who\":" + AiLlm.jsonString(who) + ",\"text\":" + AiLlm.jsonString(text) + ",\"x\":" + x + ",\"y\":" + y + ",\"z\":" + z + "}";
		}
	}

	private static final ArrayDeque<Entry> ENTRIES = new ArrayDeque<>();
	private static final ArrayDeque<Entry> UNWRITTEN = new ArrayDeque<>();
	private static long _seq;

	private AiDungeonLabLog()
	{
	}

	private static String pad(String s, int n)
	{
		final String v = s == null ? "" : s;
		return v.length() >= n ? v : v + " ".repeat(n - v.length());
	}

	/** One entry without a place. */
	static long add(String kind, String who, String text)
	{
		return add(kind, who, text, 0, 0, 0);
	}

	/** One entry. An unknown kind is written as SYS. */
	static synchronized long add(String kind, String who, String text, int x, int y, int z)
	{
		final Entry e = new Entry(++_seq, System.currentTimeMillis(), KINDS.contains(kind) ? kind : "SYS", who == null ? "" : who, text == null ? "" : text.replace('\n', ' ').replace('\r', ' '), x, y, z);
		ENTRIES.addLast(e);
		while (ENTRIES.size() > KEEP)
		{
			ENTRIES.pollFirst();
		}
		UNWRITTEN.addLast(e);
		while (UNWRITTEN.size() > KEEP)
		{
			UNWRITTEN.pollFirst(); // The disk does not take them: the memory stays the truth.
		}
		return e.seq();
	}

	static synchronized long last()
	{
		return _seq;
	}

	/**
	 * The entries after a number.
	 * @param since the last number the reader has (0 - from the oldest kept)
	 * @param kinds only these kinds ({@code null} or empty - all)
	 * @param who only this bot, case ignored ({@code null} or empty - all)
	 * @param max at most so many, the oldest first (1..{@value #PAGE})
	 */
	static synchronized List<Entry> since(long since, Set<String> kinds, String who, int max)
	{
		final List<Entry> out = new ArrayList<>();
		final int limit = Math.max(1, Math.min(PAGE, max));
		final String name = (who == null) || who.isBlank() ? null : who.toLowerCase(Locale.ROOT);
		for (Entry e : ENTRIES)
		{
			if ((e.seq() > since) && ((kinds == null) || kinds.isEmpty() || kinds.contains(e.kind())) && ((name == null) || e.who().toLowerCase(Locale.ROOT).equals(name)))
			{
				out.add(e);
				if (out.size() >= limit)
				{
					break;
				}
			}
		}
		return out;
	}

	/** The last entries, the oldest first. */
	static synchronized List<Entry> tail(int count, Set<String> kinds, String who)
	{
		final ArrayDeque<Entry> out = new ArrayDeque<>();
		final int limit = Math.max(1, Math.min(PAGE, count));
		final String name = (who == null) || who.isBlank() ? null : who.toLowerCase(Locale.ROOT);
		final java.util.Iterator<Entry> it = ENTRIES.descendingIterator();
		while (it.hasNext() && (out.size() < limit))
		{
			final Entry e = it.next();
			if (((kinds == null) || kinds.isEmpty() || kinds.contains(e.kind())) && ((name == null) || e.who().toLowerCase(Locale.ROOT).equals(name)))
			{
				out.addFirst(e);
			}
		}
		return new ArrayList<>(out);
	}

	/** {@code {"last": n, "entries": [...]}}. */
	static String json(List<Entry> entries)
	{
		final StringBuilder sb = new StringBuilder("{\"last\":").append(last()).append(",\"entries\":[");
		for (int i = 0; i < entries.size(); i++)
		{
			sb.append(i == 0 ? "" : ",").append(entries.get(i).json());
		}
		return sb.append("]}").toString();
	}

	/** Pure: the kinds of a query word ("FACT,MARK"), unknown ones dropped. */
	static Set<String> kinds(String word)
	{
		final Set<String> out = new java.util.LinkedHashSet<>();
		if (word != null)
		{
			for (String k : word.toUpperCase(Locale.ROOT).split(","))
			{
				if (KINDS.contains(k.trim()))
				{
					out.add(k.trim());
				}
			}
		}
		return out;
	}

	/** The lab's tick: what is not on the disk yet goes there. A failure keeps the lines for the next try. */
	static void flush()
	{
		final List<Entry> batch;
		synchronized (AiDungeonLabLog.class)
		{
			if (UNWRITTEN.isEmpty())
			{
				return;
			}
			batch = new ArrayList<>(UNWRITTEN);
		}
		final StringBuilder sb = new StringBuilder();
		for (Entry e : batch)
		{
			sb.append(e.line()).append(System.lineSeparator());
		}
		try
		{
			final Path f = file;
			if (f.getParent() != null)
			{
				Files.createDirectories(f.getParent());
			}
			Files.writeString(f, sb.toString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		catch (IOException e)
		{
			return;
		}
		synchronized (AiDungeonLabLog.class)
		{
			final long done = batch.get(batch.size() - 1).seq();
			while (!UNWRITTEN.isEmpty() && (UNWRITTEN.peekFirst().seq() <= done))
			{
				UNWRITTEN.pollFirst();
			}
		}
	}

	/** The harness: a clean timeline. */
	static synchronized void reset()
	{
		ENTRIES.clear();
		UNWRITTEN.clear();
		_seq = 0;
	}
}
