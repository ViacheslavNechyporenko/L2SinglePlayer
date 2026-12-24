/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0059 (plan 12.12e, iteration 2): the journal of the live bots' quests - events, counters per quest, data\aibots\quest_log.json,
 * the JSON of the map editor's "Quests" page and the sink of the quest lab. No Mobius core API here: JDK and the module's JSON helpers.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * ADR-0059: what happened to the quests of the live bots.
 * <ul>
 * <li><b>Events</b> ({@link #note}) - AiQuest reports: taken at the NPC, a new cond, done, dropped (with a reason code), a problem (the rescue
 * ladder), refused by the start NPC, a timeout. The last {@value #MAX_EVENTS} events are kept (a ring); the counters per quest
 * (taken / done / dropped / refused) and the last failure ({@code lastFail}: a drop or a refusal) - forever.</li>
 * <li><b>The quest lab</b> ({@link #labSink}) - the events of a bot the sink owns go only to the sink: never to the journal nor the counters.</li>
 * <li><b>File</b> {@code data\aibots\quest_log.json}: {@code {"format":1,"saved":ms,"quests":{"<id>":{"name","taken","done","dropped","refused",
 * "lastFail":{"bot","cond","code","why","x","y","z","t"}}},"events":[{"t","bot","q","ev","cond","code","why","x","y","z"}]}}. Read at the first
 * use; written when something changed - at most once every {@value #WRITE_EVERY_MS} ms (from the thread that noted the event), at
 * {@link #flush} and by an own JVM shutdown hook; a temp file moved over the old one. A broken file is moved aside to
 * {@code quest_log.json.bad-<time>} and the journal starts empty; a newer format (or a file that cannot be read) - the journal lives in memory
 * and the file is not touched until the server stops (a WARNING in the java log).</li>
 * </ul>
 * Locks: the data - the class monitor, short; the disk write ({@link #WRITE}) - the snapshot and the write under one lock (an older snapshot
 * never lands last). Order: WRITE, then the data.
 */
final class AiQuestLog
{
	private static final Logger LOGGER = Logger.getLogger(AiQuestLog.class.getName());

	static final int FORMAT = 1;
	static final String FILE_NAME = "quest_log.json";
	/** The folder of the journal file; a harness points it to a temp folder (then {@link #forgetLoaded()}). */
	static volatile Path dir = Path.of("data", "aibots");
	/** Events kept in the ring (the newest win). */
	static final int MAX_EVENTS = 2_000;
	/** The file is written at most this often by the noting threads (ms). */
	static final long WRITE_EVERY_MS = 60_000;
	/** Events of one bot in {@link #botLines}. */
	static final int BOT_LINES = 12;
	/** Events in {@link #json} without a {@code limit}. */
	static final int JSON_EVENTS = 200;

	// The reason codes of a quest given up (closed list, ADR-0059).
	static final String CODE_TIMEOUT = "TIMEOUT";
	static final String CODE_NPC_REFUSED = "NPC_REFUSED";
	static final String CODE_NO_PATH = "NO_PATH";
	static final String CODE_STUCK_STEP = "STUCK_STEP";
	static final String CODE_NO_MONEY = "NO_MONEY";
	static final String CODE_PREREQ = "PREREQ";
	static final String CODE_DIED = "DIED";
	static final String CODE_CROWDED = "CROWDED";
	static final String CODE_GM = "GM";
	static final String CODE_OTHER = "OTHER";
	static final List<String> CODES = List.of(CODE_TIMEOUT, CODE_NPC_REFUSED, CODE_NO_PATH, CODE_STUCK_STEP, CODE_NO_MONEY, CODE_PREREQ, CODE_DIED, CODE_CROWDED, CODE_GM, CODE_OTHER);

	enum Ev
	{
		TAKEN,
		COND,
		DONE,
		DROPPED,
		PROBLEM,
		REFUSED,
		TIMEOUT
	}

	record Event(long t, String bot, int quest, String name, Ev ev, int cond, String code, String why, int x, int y, int z)
	{
	}

	/** The quest lab: the bots it owns, and where their events go instead of the journal. */
	interface Sink
	{
		boolean owns(String bot);

		void on(Event e);
	}

	/** Counters of one quest. */
	private static final class Counts
	{
		String name = "";
		long taken;
		long done;
		long dropped;
		long refused;
		/** The last drop / refusal in the file's form, or {@code null}. */
		Map<String, Object> lastFail;
	}

	private static final Object WRITE = new Object();
	private static final Map<Integer, Counts> QUESTS = new TreeMap<>();
	private static final ArrayDeque<Event> EVENTS = new ArrayDeque<>();
	private static volatile Sink _sink;
	private static boolean _loaded;
	private static boolean _dirty;
	/** A newer format or a file that cannot be read: the journal lives in memory, the file is never written until the server stops. */
	private static boolean _frozen;
	private static long _lastWrite;
	private static long _saved;
	private static boolean _hooked;

	private AiQuestLog()
	{
	}

	// ---------------------------------------------------------------- events

	/** The quest lab's sink ({@code null} - none): the events of the bots it owns go there only. */
	static void labSink(Sink s)
	{
		_sink = s;
	}

	/** An event of a quest (AiQuest); {@code code} - one of {@link #CODES} for a drop / refusal / problem / timeout, "" otherwise. */
	static void note(String bot, int quest, String name, Ev ev, int cond, String code, String why, int x, int y, int z)
	{
		if ((bot == null) || (ev == null))
		{
			return;
		}
		note(new Event(System.currentTimeMillis(), bot, quest, name == null ? "" : name, ev, cond, code == null ? "" : code, why == null ? "" : why, x, y, z));
	}

	/** The event with its own time (the harness sets the clock this way). */
	static void note(Event e)
	{
		final Sink sink = _sink;
		if ((sink != null) && sink.owns(e.bot()))
		{
			try
			{
				sink.on(e);
			}
			catch (RuntimeException ex)
			{
				LOGGER.log(Level.WARNING, "AiQuestLog: the quest lab's sink failed on " + e, ex);
			}
			return;
		}
		final boolean write;
		synchronized (AiQuestLog.class)
		{
			ensureLoaded();
			add(e);
			_dirty = true;
			write = !_frozen && ((e.t() - _lastWrite) >= WRITE_EVERY_MS);
		}
		if (write)
		{
			flush();
		}
	}

	/** Under the class monitor: counters, the last failure and the ring. */
	private static void add(Event e)
	{
		final Counts c = QUESTS.computeIfAbsent(e.quest(), k -> new Counts());
		if (!e.name().isEmpty())
		{
			c.name = e.name();
		}
		switch (e.ev())
		{
			case TAKEN ->
			{
				c.taken++;
			}
			case DONE ->
			{
				c.done++;
			}
			case DROPPED ->
			{
				c.dropped++;
				c.lastFail = failOf(e);
			}
			case REFUSED ->
			{
				c.refused++;
				c.lastFail = failOf(e);
			}
			default ->
			{
				// COND, PROBLEM, TIMEOUT: in the ring only.
			}
		}
		EVENTS.addLast(e);
		while (EVENTS.size() > MAX_EVENTS)
		{
			EVENTS.removeFirst();
		}
	}

	private static Map<String, Object> failOf(Event e)
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("bot", e.bot());
		m.put("cond", e.cond());
		m.put("code", e.code());
		m.put("why", e.why());
		m.put("x", e.x());
		m.put("y", e.y());
		m.put("z", e.z());
		m.put("t", e.t());
		return m;
	}

	private static Map<String, Object> eventOf(Event e, boolean withName)
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("t", e.t());
		m.put("bot", e.bot());
		m.put("q", e.quest());
		if (withName)
		{
			m.put("name", e.name());
		}
		m.put("ev", e.ev().name());
		m.put("cond", e.cond());
		m.put("code", e.code());
		m.put("why", e.why());
		m.put("x", e.x());
		m.put("y", e.y());
		m.put("z", e.z());
		return m;
	}

	// ---------------------------------------------------------------- reading the file

	private static void ensureLoaded()
	{
		if (_loaded)
		{
			return;
		}
		_loaded = true;
		load();
		if (!_hooked)
		{
			_hooked = true;
			Runtime.getRuntime().addShutdownHook(new Thread(AiQuestLog::flush, "AiQuestLog-flush"));
		}
	}

	/** Harness: drops what was read (unsaved events too), the next use reads the file again (as after a restart). */
	static void forgetLoaded()
	{
		synchronized (WRITE)
		{
			synchronized (AiQuestLog.class)
			{
				_loaded = false;
				_dirty = false;
				_frozen = false;
				QUESTS.clear();
				EVENTS.clear();
			}
		}
	}

	/** Under the class monitor. */
	private static void load()
	{
		QUESTS.clear();
		EVENTS.clear();
		_dirty = false;
		_frozen = false;
		_saved = 0;
		_lastWrite = System.currentTimeMillis();
		final Path file = dir.resolve(FILE_NAME);
		if (!Files.exists(file))
		{
			return;
		}
		final String text;
		try
		{
			text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8); // Bad bytes become signs: a broken file, not a read error.
		}
		catch (IOException e)
		{
			_frozen = true; // Busy or not a file: not broken - never moved aside nor overwritten until the server stops.
			LOGGER.warning("AiQuestLog: cannot read " + file.toAbsolutePath() + " (" + e + ") - the quest journal lives in memory, the file is not written until the server stops.");
			return;
		}
		final Object root;
		try
		{
			root = AiData.parseJson(text);
			if (!(root instanceof Map))
			{
				throw new IllegalArgumentException("not a JSON object");
			}
		}
		catch (RuntimeException e)
		{
			moveAside(file, e);
			return;
		}
		final int format = AiData.getInt(root, "format");
		if (format > FORMAT)
		{
			_frozen = true;
			LOGGER.warning("AiQuestLog: " + file.toAbsolutePath() + " has format " + format + " (this build knows " + FORMAT + ") - the quest journal lives in memory, the file is not touched until the server stops.");
			return;
		}
		try
		{
			read(root);
		}
		catch (RuntimeException e)
		{
			QUESTS.clear();
			EVENTS.clear();
			moveAside(file, e);
		}
	}

	private static void moveAside(Path file, Exception why)
	{
		final Path bad = file.resolveSibling(FILE_NAME + ".bad-" + System.currentTimeMillis());
		try
		{
			Files.move(file, bad, StandardCopyOption.REPLACE_EXISTING);
			LOGGER.warning("AiQuestLog: broken " + file.toAbsolutePath() + " (" + why.getMessage() + ") - moved to " + bad.getFileName() + ", the quest journal starts empty.");
		}
		catch (IOException e)
		{
			_frozen = true; // Not moved aside: never overwritten either.
			LOGGER.warning("AiQuestLog: broken " + file.toAbsolutePath() + " (" + why.getMessage() + ") and cannot move it aside (" + e + ") - the quest journal lives in memory.");
		}
	}

	private static void read(Object root)
	{
		_saved = (long) AiData.getDouble(root, "saved");
		if (AiData.get(root, "quests") instanceof Map<?, ?> quests)
		{
			for (Map.Entry<?, ?> entry : quests.entrySet())
			{
				final int id;
				try
				{
					id = Integer.parseInt(String.valueOf(entry.getKey()).trim());
				}
				catch (NumberFormatException e)
				{
					continue; // A hand-written key that is no quest id.
				}
				final Object q = entry.getValue();
				final Counts c = new Counts();
				c.name = AiData.getString(q, "name", "");
				c.taken = (long) AiData.getDouble(q, "taken");
				c.done = (long) AiData.getDouble(q, "done");
				c.dropped = (long) AiData.getDouble(q, "dropped");
				c.refused = (long) AiData.getDouble(q, "refused");
				if (AiData.get(q, "lastFail") instanceof Map<?, ?> fail)
				{
					final Object f = fail;
					c.lastFail = failOf(new Event((long) AiData.getDouble(f, "t"), AiData.getString(f, "bot", ""), id, c.name, Ev.DROPPED, AiData.getInt(f, "cond"), AiData.getString(f, "code", ""), AiData.getString(f, "why", ""), AiData.getInt(f, "x"), AiData.getInt(f, "y"), AiData.getInt(f, "z")));
				}
				QUESTS.put(id, c);
			}
		}
		for (Object o : AiData.getList(root, "events"))
		{
			final Ev ev = evOf(AiData.getString(o, "ev", ""));
			final String bot = AiData.getString(o, "bot", "");
			if ((ev == null) || bot.isEmpty())
			{
				continue; // An event of an unknown kind (a later build) or without a bot: skipped.
			}
			final int q = AiData.getInt(o, "q");
			final Counts c = QUESTS.get(q);
			EVENTS.addLast(new Event((long) AiData.getDouble(o, "t"), bot, q, c == null ? "" : c.name, ev, AiData.getInt(o, "cond"), AiData.getString(o, "code", ""), AiData.getString(o, "why", ""), AiData.getInt(o, "x"), AiData.getInt(o, "y"), AiData.getInt(o, "z")));
			while (EVENTS.size() > MAX_EVENTS)
			{
				EVENTS.removeFirst();
			}
		}
	}

	private static Ev evOf(String name)
	{
		for (Ev ev : Ev.values())
		{
			if (ev.name().equals(name))
			{
				return ev;
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- writing the file

	/** Writes the file if something changed since the last write (the noting thread once a minute, the shutdown hook, the server stop). */
	static void flush()
	{
		synchronized (WRITE)
		{
			final String text;
			final Path file;
			synchronized (AiQuestLog.class)
			{
				if (!_loaded || !_dirty || _frozen)
				{
					return;
				}
				_dirty = false;
				_lastWrite = System.currentTimeMillis();
				_saved = _lastWrite;
				text = AiLlm.toJsonText(snapshot());
				file = dir.resolve(FILE_NAME);
			}
			AiChronicle.writeAtomic(file, text);
		}
	}

	/** Under the class monitor: the whole file, {@code format} first. */
	private static Map<String, Object> snapshot()
	{
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("format", FORMAT);
		root.put("saved", _saved);
		final Map<String, Object> quests = new LinkedHashMap<>();
		for (Map.Entry<Integer, Counts> e : QUESTS.entrySet())
		{
			quests.put(String.valueOf(e.getKey()), countsOf(e.getValue(), false, e.getKey()));
		}
		root.put("quests", quests);
		final List<Object> events = new ArrayList<>(EVENTS.size());
		for (Event e : EVENTS)
		{
			events.add(eventOf(e, false));
		}
		root.put("events", events);
		return root;
	}

	private static Map<String, Object> countsOf(Counts c, boolean withId, int id)
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		if (withId)
		{
			m.put("id", id);
		}
		m.put("name", c.name);
		m.put("taken", c.taken);
		m.put("done", c.done);
		m.put("dropped", c.dropped);
		m.put("refused", c.refused);
		if (c.lastFail != null)
		{
			m.put("lastFail", new LinkedHashMap<>(c.lastFail));
		}
		return m;
	}

	// ---------------------------------------------------------------- the editor page and the GM

	/**
	 * {@code /api/quests}: the summary per quest (id, name, counters, lastFail) and the events, the newest first. Filters: {@code quest}
	 * (an id - the summary and the events of that quest only), {@code bot} (a name, any case - the events of that bot), {@code limit}
	 * (events, 1..{@value #MAX_EVENTS}, default {@value #JSON_EVENTS}).
	 */
	static String json(Map<String, String> q)
	{
		final Map<String, String> query = q == null ? Map.of() : q;
		final int quest = number(query.get("quest"), 0);
		final String bot = query.get("bot") == null ? "" : query.get("bot").trim();
		final int limit = Math.max(1, Math.min(MAX_EVENTS, number(query.get("limit"), JSON_EVENTS)));
		final Map<String, Object> root = new LinkedHashMap<>();
		synchronized (AiQuestLog.class)
		{
			ensureLoaded();
			root.put("format", FORMAT);
			root.put("saved", _saved);
			root.put("memoryOnly", _frozen);
			root.put("kept", EVENTS.size());
			final List<Object> quests = new ArrayList<>();
			for (Map.Entry<Integer, Counts> e : QUESTS.entrySet())
			{
				if ((quest == 0) || (e.getKey() == quest))
				{
					quests.add(countsOf(e.getValue(), true, e.getKey()));
				}
			}
			root.put("quests", quests);
			final List<Object> events = new ArrayList<>();
			for (Iterator<Event> it = EVENTS.descendingIterator(); it.hasNext() && (events.size() < limit);)
			{
				final Event e = it.next();
				if (((quest == 0) || (e.quest() == quest)) && (bot.isEmpty() || e.bot().equalsIgnoreCase(bot)))
				{
					events.add(eventOf(e, true));
				}
			}
			root.put("events", events);
		}
		return AiLlm.toJsonText(root);
	}

	/** {@code //aibot quest <bot> status}: the last {@value #BOT_LINES} journal events of the bot, the newest first (English: the client has no Cyrillic). */
	static List<String> botLines(String bot)
	{
		final List<String> out = new ArrayList<>();
		if ((bot == null) || bot.isBlank())
		{
			return out;
		}
		final DateTimeFormatter time = DateTimeFormatter.ofPattern("dd.MM HH:mm");
		synchronized (AiQuestLog.class)
		{
			ensureLoaded();
			for (Iterator<Event> it = EVENTS.descendingIterator(); it.hasNext() && (out.size() < BOT_LINES);)
			{
				final Event e = it.next();
				if (e.bot().equalsIgnoreCase(bot.trim()))
				{
					out.add(time.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(e.t()), ZoneId.systemDefault())) + " " + e.ev() + " #" + e.quest() + (e.name().isEmpty() ? "" : " " + e.name()) + ", cond " + e.cond() + (e.code().isEmpty() ? "" : ", " + e.code()) + (e.why().isEmpty() ? "" : ": " + e.why()) + " (" + e.x() + ", " + e.y() + ", " + e.z() + ")");
				}
			}
		}
		if (out.isEmpty())
		{
			out.add("no quest events of " + bot.trim() + " in the journal");
		}
		return out;
	}

	/** ADR-0095: quest -> [taken, done, dropped] of the live bots. */
	static synchronized Map<Integer, long[]> counts()
	{
		ensureLoaded();
		final Map<Integer, long[]> out = new TreeMap<>();
		QUESTS.forEach((id, c) -> out.put(id, new long[]
		{
			c.taken,
			c.done,
			c.dropped
		}));
		return out;
	}

	/** ADR-0095: the last troubles of the live bots with the quest, one line each, for the agent. */
	static synchronized String failures(int quest, int most)
	{
		ensureLoaded();
		final StringBuilder sb = new StringBuilder();
		final Counts c = QUESTS.get(quest);
		if (c != null)
		{
			sb.append("взяли ").append(c.taken).append(", сдали ").append(c.done).append(", бросили ").append(c.dropped).append(", NPC отказал ").append(c.refused).append('\n');
		}
		int n = 0;
		for (java.util.Iterator<Event> it = EVENTS.descendingIterator(); it.hasNext() && (n < most);)
		{
			final Event e = it.next();
			if ((e.quest() == quest) && (e.ev() != Ev.TAKEN) && (e.ev() != Ev.COND) && (e.ev() != Ev.DONE))
			{
				n++;
				sb.append("- шаг ").append(e.cond()).append(' ').append(e.ev()).append(' ').append(e.code()).append(": ").append(e.why()).append(" (").append(e.x()).append(',').append(e.y()).append(',').append(e.z()).append(")\n");
			}
		}
		return sb.length() == 0 ? "записей нет" : sb.toString();
	}

	private static int number(String text, int otherwise)
	{
		if ((text == null) || text.isBlank())
		{
			return otherwise;
		}
		try
		{
			return Integer.parseInt(text.trim());
		}
		catch (NumberFormatException e)
		{
			return otherwise;
		}
	}
}
