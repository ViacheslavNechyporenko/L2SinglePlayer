package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.logging.Logger;

/**
 * Companions (ADR-0037, section 4): the state file {@code data\aibots\companion.json}, {@code "format": 2} - the flag {@code cloud} and an
 * array of records, one per companion ({@value AiCompanion#NAME} always; at most {@value AiCompanion#MAX_OTHERS} ordinary bots besides her).
 * <ul>
 * <li>format 1 (one record at the root) is read as the record of {@value AiCompanion#NAME}; before the first write of format 2 over it the
 * old file is copied once to {@code companion.json.v1-<time>};</li>
 * <li>a newer format, or a file that cannot be read (busy, a folder): the defaults in memory, the file is not written until the server
 * stops; a broken file: moved aside to {@code companion.json.bad-<time>}, the defaults;</li>
 * <li>every change: read, change and write under one lock; the write goes to a temp file and is moved over the old one.</li>
 * </ul>
 * Besides the file - the register of the orders a power relayed (memory only, ADR-0038: moved here from the facade by the size limit) and
 * a pure helper of the service (the capital letter; the same reason).
 * Logic only: JDK and {@link AiData} (the JSON reader). Only {@link AiCompanion} and {@link AiCompanionService} use this class.
 */
final class AiCompanionState
{
	private static final Logger LOGGER = Logger.getLogger(AiCompanionState.class.getName());

	static final int FORMAT = 2;
	static final String FILE_NAME = "companion.json";
	/** Tries of the move of the written file over the old one, and the pause between two, ms (the file held by another process for a moment). */
	private static final int MOVE_TRIES = 5;
	private static final long MOVE_PAUSE_MS = 60;
	/** The folder of the state file; a harness points it to a temp folder (then {@link #forgetLoaded()}). */
	static volatile Path dir = Path.of("data", "aibots");

	/**
	 * One companion; {@code owner} is "" without an owner, the waiting spot counts only with {@code waiting} (the key {@code "wait"} of the
	 * file; a record component cannot be named {@code wait} - {@code Object.wait()}).
	 */
	record Entry(String name, boolean serving, String owner, boolean waiting, int waitX, int waitY, int waitZ, long changed)
	{
	}

	/** The whole file: the cloud flag and the records ({@value AiCompanion#NAME} first). */
	record Data(boolean cloud, List<Entry> companions)
	{
	}

	/** What {@link #take} did. */
	enum Take
	{
		OK,
		/** {@value AiCompanion#MAX_OTHERS} ordinary companions serve already. */
		FULL
	}

	private static final Object LOCK = new Object();
	private static volatile Data _data;
	/** The file has a newer format or could not be read: kept as it is until the server stops. */
	private static volatile boolean _frozen;
	/** The file read was format 1: it is copied aside before the first write of format 2. */
	private static volatile boolean _v1;

	private AiCompanionState()
	{
	}

	// ---------------------------------------------------------------- the defaults and the text

	/** {@value AiCompanion#NAME} by default: serving, no owner, waiting on the square of Giran. */
	static Entry claudeDefault()
	{
		return new Entry(AiCompanion.NAME, true, "", true, AiTrip.SQUARE_X, AiTrip.SQUARE_Y, AiTrip.SQUARE_Z, 0);
	}

	static Data defaults()
	{
		return new Data(false, List.of(claudeDefault()));
	}

	/** @throws IllegalArgumentException on a text that is not a JSON object */
	static Data parse(String json)
	{
		return fromRoot(root(json));
	}

	private static Object root(String json)
	{
		final Object root;
		try
		{
			root = AiData.parseJson(json == null ? "" : json);
		}
		catch (RuntimeException e)
		{
			throw new IllegalArgumentException(e.getMessage(), e);
		}
		if (!(root instanceof Map))
		{
			throw new IllegalArgumentException("not a JSON object");
		}
		return root;
	}

	/** Format 2 - the array; format 1 (or no format) - the root is the record of {@value AiCompanion#NAME}. */
	private static Data fromRoot(Object root)
	{
		if (AiData.getInt(root, "format") < FORMAT)
		{
			return new Data(false, List.of(entry(root, AiCompanion.NAME)));
		}
		final List<Entry> out = new ArrayList<>();
		Entry claude = null;
		int others = 0;
		for (Object o : AiData.getList(root, "companions"))
		{
			final String name = o instanceof Map ? AiData.getString(o, "name", "").trim() : "";
			if (name.isEmpty())
			{
				LOGGER.warning("AiCompanion: a record without a name in " + FILE_NAME + " - skipped");
				continue;
			}
			if (AiCompanion.is(name) ? claude != null : out.stream().anyMatch(e -> e.name().equalsIgnoreCase(name)))
			{
				LOGGER.warning("AiCompanion: the record of " + name + " twice in " + FILE_NAME + " - the second one skipped");
				continue;
			}
			final Entry e = entry(o, name);
			if (AiCompanion.is(name))
			{
				claude = e;
				continue;
			}
			if (!e.serving() || e.owner().isEmpty())
			{
				LOGGER.warning("AiCompanion: the record of " + name + " in " + FILE_NAME + " serves nobody - skipped (an ordinary bot)");
				continue;
			}
			if (others >= AiCompanion.MAX_OTHERS)
			{
				LOGGER.warning("AiCompanion: more than " + AiCompanion.MAX_OTHERS + " companions besides " + AiCompanion.NAME + " in " + FILE_NAME + " - " + name + " dropped");
				continue;
			}
			others++;
			out.add(e);
		}
		out.add(0, claude != null ? claude : claudeDefault());
		return new Data(AiData.getBoolean(root, "cloud", false), List.copyOf(out));
	}

	/** One record; a missing key - the default of {@value AiCompanion#NAME} for her, of a serving ordinary bot for the others. */
	private static Entry entry(Object o, String name)
	{
		final boolean claude = AiCompanion.is(name);
		final Entry d = claude ? claudeDefault() : new Entry(name, true, "", false, 0, 0, 0, 0);
		return new Entry(claude ? AiCompanion.NAME : name, AiData.getBoolean(o, "serving", d.serving()), AiData.getString(o, "owner", ""), AiData.getBoolean(o, "wait", d.waiting()), AiData.get(o, "waitX") == null ? d.waitX() : AiData.getInt(o, "waitX"), AiData.get(o, "waitY") == null ? d.waitY() : AiData.getInt(o, "waitY"), AiData.get(o, "waitZ") == null ? d.waitZ() : AiData.getInt(o, "waitZ"), (long) AiData.getDouble(o, "changed"));
	}

	static String toJson(Data data)
	{
		final StringBuilder sb = new StringBuilder("{\"format\": ").append(FORMAT).append(", \"cloud\": ").append(data.cloud()).append(", \"companions\": [");
		for (int i = 0; i < data.companions().size(); i++)
		{
			final Entry e = data.companions().get(i);
			sb.append(i == 0 ? "" : ", ").append("{\"name\": ").append(quote(e.name())).append(", \"serving\": ").append(e.serving()).append(", \"owner\": ").append(quote(e.owner())).append(", \"wait\": ").append(e.waiting()).append(", \"waitX\": ").append(e.waitX()).append(", \"waitY\": ").append(e.waitY()).append(", \"waitZ\": ").append(e.waitZ()).append(", \"changed\": ").append(e.changed()).append('}');
		}
		return sb.append("]}").toString();
	}

	/** A JSON string (control characters dropped: a player name never has them). */
	private static String quote(String text)
	{
		return "\"" + (text == null ? "" : text).replaceAll("[\\x00-\\x1f]", "").replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
	}

	// ---------------------------------------------------------------- reading

	/** The state, read from the file at the first use. */
	static Data data()
	{
		final Data d = _data;
		return d != null ? d : loaded();
	}

	private static Data loaded()
	{
		synchronized (LOCK)
		{
			_data = _data != null ? _data : load();
			return _data;
		}
	}

	/** @return the record of that name (any case), {@code null} without one; {@value AiCompanion#NAME} always has one */
	static Entry entry(String name)
	{
		if (name == null)
		{
			return null;
		}
		for (Entry e : data().companions())
		{
			if (e.name().equalsIgnoreCase(name))
			{
				return e;
			}
		}
		return null;
	}

	static List<Entry> entries()
	{
		return data().companions();
	}

	static boolean cloud()
	{
		return data().cloud();
	}

	/** Harness: drops what was read, the next {@link #data()} reads the file again (as after a restart). */
	static void forgetLoaded()
	{
		synchronized (LOCK)
		{
			_data = null;
			_frozen = false;
			_v1 = false;
		}
	}

	private static Data load()
	{
		_v1 = false;
		final Path file = dir.resolve(FILE_NAME);
		if (!Files.exists(file))
		{
			return defaults();
		}
		final String text;
		try
		{
			text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8); // Bad bytes become signs: a broken file, not a read error.
		}
		catch (IOException e)
		{
			_frozen = true; // Busy or not a file: not broken - never moved aside nor overwritten until the server stops.
			LOGGER.warning("AiCompanion: cannot read " + file + " (" + e + ") - the defaults in memory, the file is not written until the server stops");
			return defaults();
		}
		final Object root;
		try
		{
			root = root(text);
		}
		catch (RuntimeException e)
		{
			final Path bad = file.resolveSibling(FILE_NAME + ".bad-" + System.currentTimeMillis());
			try
			{
				Files.move(file, bad, StandardCopyOption.REPLACE_EXISTING);
			}
			catch (IOException moveFailed)
			{
				LOGGER.warning("AiCompanion: cannot move the broken " + file + " aside: " + moveFailed);
			}
			LOGGER.warning("AiCompanion: broken " + file + " (" + e.getMessage() + ") - moved to " + bad.getFileName() + ", " + AiCompanion.NAME + " starts serving in Giran");
			return defaults();
		}
		final int format = AiData.getInt(root, "format");
		if (format > FORMAT)
		{
			_frozen = true;
			LOGGER.warning("AiCompanion: " + file + " has format " + format + " (this build knows " + FORMAT + ") - the defaults in memory, the file is not written until the server stops");
			return defaults();
		}
		_v1 = format < FORMAT;
		return fromRoot(root);
	}

	// ---------------------------------------------------------------- writing

	private static void save(Data data)
	{
		if (_frozen)
		{
			return;
		}
		final Path file = dir.resolve(FILE_NAME);
		final Path tmp = file.resolveSibling(FILE_NAME + ".tmp");
		try
		{
			Files.createDirectories(file.getParent());
			if (_v1 && Files.exists(file))
			{
				// Format 2 over format 1: the old file is kept once (an older build reads it back by hand).
				Files.copy(file, file.resolveSibling(FILE_NAME + ".v1-" + System.currentTimeMillis()), StandardCopyOption.REPLACE_EXISTING);
			}
			_v1 = false;
			Files.writeString(tmp, toJson(data), StandardCharsets.UTF_8);
			replace(tmp, file);
		}
		catch (IOException e)
		{
			LOGGER.warning("AiCompanion: cannot write " + file + " (" + e + ") - the change lives in memory");
		}
	}

	/**
	 * The new file over the old one, with a few tries (ADR-0089): on Windows a file written a moment ago may be held by another process
	 * (an antivirus scan) - the move fails with "access denied" then, and the record of a wipe would be lost at the next restart.
	 */
	private static void replace(Path tmp, Path file) throws IOException
	{
		for (int tries = 1;; tries++)
		{
			try
			{
				try
				{
					Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
				}
				catch (AtomicMoveNotSupportedException e)
				{
					Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
				}
				return;
			}
			catch (AccessDeniedException e)
			{
				if (tries >= MOVE_TRIES)
				{
					throw e;
				}
				try
				{
					Thread.sleep(MOVE_PAUSE_MS);
				}
				catch (InterruptedException stop)
				{
					Thread.currentThread().interrupt();
					throw e;
				}
			}
		}
	}

	/** Every write: read, change and write under one lock (the tick and the chat threads). */
	private static Data update(UnaryOperator<Data> change)
	{
		synchronized (LOCK)
		{
			final Data d = change.apply(data());
			_data = d;
			save(d);
			return d;
		}
	}

	private static Entry stamped(Entry e)
	{
		return new Entry(e.name(), e.serving(), e.owner() == null ? "" : e.owner(), e.waiting(), e.waitX(), e.waitY(), e.waitZ(), System.currentTimeMillis());
	}

	/** The record of {@code name} changed ({@code changed} is set here). @return the new record, {@code null} without one (nothing written) */
	static Entry change(String name, UnaryOperator<Entry> change)
	{
		synchronized (LOCK)
		{
			if (entry(name) == null)
			{
				return null;
			}
			final Entry[] out = new Entry[1];
			update(d -> new Data(d.cloud(), d.companions().stream().map(e -> e.name().equalsIgnoreCase(name) ? (out[0] = stamped(change.apply(e))) : e).toList()));
			return out[0];
		}
	}

	/**
	 * {@code name} serves {@code owner} from now on: the record is changed, or a new one is added for an ordinary bot while fewer than
	 * {@value AiCompanion#MAX_OTHERS} serve. Records of bots no longer known ({@code alive} false) do not count and are dropped.
	 */
	static Take take(String name, String owner, Predicate<String> alive)
	{
		synchronized (LOCK)
		{
			final Entry old = entry(name);
			if (old != null)
			{
				change(name, e -> new Entry(e.name(), true, owner, e.waiting(), e.waitX(), e.waitY(), e.waitZ(), 0));
				return Take.OK;
			}
			final List<Entry> kept = new ArrayList<>();
			for (Entry e : data().companions())
			{
				if (AiCompanion.is(e.name()) || alive.test(e.name()))
				{
					kept.add(e);
				}
				else
				{
					LOGGER.info("AiCompanion: " + e.name() + " is not a known bot any more - its record dropped");
				}
			}
			if ((kept.size() - 1) >= AiCompanion.MAX_OTHERS)
			{
				return Take.FULL;
			}
			kept.add(stamped(new Entry(name, true, owner, false, 0, 0, 0, 0)));
			update(d -> new Data(d.cloud(), List.copyOf(kept)));
			return Take.OK;
		}
	}

	/**
	 * Released: the record of an ordinary bot is deleted; {@value AiCompanion#NAME} keeps hers - no owner, waiting on the square of Giran
	 * again (ADR-0089, owner quiz 20.12: between two services she stands there, she does not live as an ordinary bot).
	 */
	static void release(String name)
	{
		synchronized (LOCK)
		{
			final Entry was = entry(name);
			if ((was != null) && (was.owner() != null) && !was.owner().isEmpty())
			{
				AiTemper.forget(name, was.owner()); // ADR-0038: the temper lives for one service only.
			}
			if (AiCompanion.is(name))
			{
				change(name, e -> claudeDefault());
				return;
			}
			if (entry(name) != null)
			{
				update(d -> new Data(d.cloud(), d.companions().stream().filter(e -> !e.name().equalsIgnoreCase(name)).toList()));
			}
		}
	}

	/** ADR-0089: {@value AiCompanion#NAME} of an older file lived free (not serving) - parked on the square. @return {@code true} = changed */
	static boolean park()
	{
		synchronized (LOCK)
		{
			final Entry e = entry(AiCompanion.NAME);
			return (e != null) && !e.serving() && (change(AiCompanion.NAME, old -> claudeDefault()) != null);
		}
	}

	/** ADR-0089, the wipe: every bot is gone - only the record of {@value AiCompanion#NAME} stays, as at the first start (the cloud flag is kept). */
	static void wiped()
	{
		update(d -> new Data(d.cloud(), List.of(stamped(claudeDefault()))));
	}

	/** The harness only (the old flag of the files before 21.12, read by AiCompanion.cloudBefore). */
	static void setCloud(boolean on)
	{
		update(d -> new Data(on, d.companions()));
	}

	// ---------------------------------------------------------------- orders relayed by a power (ADR-0037: they open no powers; memory only)

	/** A relayed text opens no powers to the bot that hears it this long, ms. */
	static final long RELAY_MS = 5 * 60_000L;
	/** "bot\ntext" (lower case, trimmed) -> when relayed. Memory only: never written to the state file. */
	private static final Map<String, Long> RELAYED = new ConcurrentHashMap<>();

	/** The power {@code order}: {@code text} is whispered to {@code botName} in its owner's name now. */
	static void relay(String botName, String text)
	{
		relayMark(RELAYED, botName, text, System.currentTimeMillis());
	}

	/** {@code text} heard by {@code botName} is an order a power relayed less than {@value #RELAY_MS} ms ago. */
	static boolean relayed(String botName, String text)
	{
		return relayedRule(RELAYED, botName, text, System.currentTimeMillis());
	}

	/** Harness: the marks forgotten, as after a restart. */
	static void forgetRelayed()
	{
		RELAYED.clear();
	}

	/** Marks the relay at {@code now}; the marks older than {@value #RELAY_MS} ms go. */
	static void relayMark(Map<String, Long> marks, String botName, String text, long now)
	{
		marks.values().removeIf(at -> (now - at) > RELAY_MS);
		marks.put(relayKey(botName, text), now);
	}

	/** The rule (pure): {@code text} (trimmed, any case) was relayed to {@code botName} (any case) at most {@value #RELAY_MS} ms before {@code now}. */
	static boolean relayedRule(Map<String, Long> marks, String botName, String text, long now)
	{
		final Long at = marks.get(relayKey(botName, text));
		return (at != null) && ((now - at) <= RELAY_MS);
	}

	private static String relayKey(String botName, String text)
	{
		return (botName == null ? "" : botName.toLowerCase(Locale.ROOT)) + '\n' + (text == null ? "" : text.trim().toLowerCase(Locale.ROOT));
	}

	// ---------------------------------------------------------------- pure helpers of the service (ADR-0038: moved here by the size limit)

	/** The first letter in upper case (a phrase of the code said as a line). */
	static String capital(String s)
	{
		return (s == null) || s.isEmpty() ? "" : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
	}
}
