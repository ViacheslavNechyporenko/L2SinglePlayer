/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Detailed debug log of the bots (separate file, switchable). No Mobius core API here: callers pass ready strings.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Debug journal of everything the bots do: state every tick, movement (requested point, geodata result, stuck detection),
 * zones, combat, kills, deaths, teleports, level-ups, town trips step by step, NPC shops, warehouse, craft, private stores,
 * chat in/out, full LLM prompts and answers, party.
 * <ul>
 * <li>File: {@code server\game\log\aibots\debug.log}; the previous run is rotated to {@code debug.1.log}... (size limit per file,
 * limited number of files).</li>
 * <li>Settings: {@code server\game\data\aibots\debug.ini} (created with defaults on first start). In game:
 * {@code //aibot debug on|off|status|reload|bots <names|*>|cats <names|*>} (on/off/bots/cats are saved to the ini).</li>
 * <li>Cost when OFF: every call site checks {@link #on(String)} first (one volatile read), no strings are built,
 * the writer thread sleeps and the file is closed.</li>
 * <li>Cost when ON: lines go through a bounded queue ({@value #QUEUE_LIMIT} lines, ~4 MB max) to one writer thread;
 * if the disk cannot keep up, lines are dropped and the drop count is written, the game thread never waits.</li>
 * </ul>
 * Categories: SYS STATE MOVE STUCK IDLE ZONE HUNT COMBAT KILL DEATH TELEPORT LEVEL EQUIP MODE PLAN TRIP NPC SHOP WH CRAFT MARKET
 * CHAT LLM PARTY QUEST CLOUD VOICE PUPPET POWER WITNESS RAID (P5, ADR-0059: the whole story of a clan raid - AiRaid).
 */
public final class AiDebugLog
{
	private static final Logger LOGGER = Logger.getLogger(AiDebugLog.class.getName());
	private static final Path CONFIG = Path.of("data", "aibots", "debug.ini");
	private static final Path DIR = Path.of("log", "aibots");
	private static final String BASE = "debug";
	private static final int QUEUE_LIMIT = 20_000;
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
	private static final String DEFAULT_CONFIG = String.join("\r\n", //
		"# AI bots DEBUG log -> server\\game\\log\\aibots\\debug.log (previous runs: debug.1.log, debug.2.log ...)", //
		"# Switch off: Enabled = False here (then //aibot debug reload or restart), or in game: //aibot debug off", //
		"# Switch on : Enabled = True,  or in game: //aibot debug on", //
		"Enabled = True", //
		"# Bots to log: * = all, or names separated by commas (Darek, Silion). Players' NPC crafting is logged under their own name.", //
		"Bots = *", //
		"# Categories: * = all, or a list: SYS,STATE,MOVE,STUCK,IDLE,ZONE,HUNT,COMBAT,KILL,DEATH,TELEPORT,LEVEL,EQUIP,MODE,PLAN,", //
		"#             TRIP,NPC,SHOP,WH,CRAFT,MARKET,CHAT,LLM,PARTY,QUEST,CLOUD,VOICE,PUPPET,POWER,WITNESS", //
		"Categories = *", //
		"# STATE line (position, HP, mode, target...) every N bot ticks (1 tick = 3 s). Changes and STUCK are logged always.", //
		"StateEvery = 1", //
		"# Full LLM prompts (system + user) and raw answers. Large, but this is what shows why a bot talks nonsense.", //
		"LogPrompts = True", //
		"# Size of one file in MB and how many files to keep (debug.log + debug.1.log ...).", //
		"MaxFileMb = 50", //
		"MaxFiles = 40", // Core 07.12 (user quiz 07.12): a night of 200 bots - up to ~2 GB; was 10 (67 minutes of the run of 07.12).
		"");

	private static volatile boolean _enabled = false;
	private static volatile Set<String> _bots = Set.of(); // lower-case; empty = all
	private static volatile Set<String> _categories = Set.of(); // upper-case; empty = all
	private static volatile int _stateEvery = 1;
	private static volatile boolean _prompts = true;
	private static volatile long _maxBytes = 50L * 1024 * 1024;
	private static volatile int _maxFiles = 40;

	private static final LinkedBlockingQueue<String> QUEUE = new LinkedBlockingQueue<>(QUEUE_LIMIT);
	private static final AtomicLong DROPPED = new AtomicLong();
	private static final AtomicLong WRITTEN = new AtomicLong();
	private static Thread _writerThread;
	private static BufferedWriter _out;
	private static long _size;
	private static boolean _rotatedOnStart = false;

	private AiDebugLog()
	{
	}

	/** Called once from AiBotManager.init(): reads (or creates) the ini and starts the writer if enabled. */
	public static synchronized void init()
	{
		reload();
		if (_writerThread == null)
		{
			_writerThread = new Thread(AiDebugLog::writerLoop, "AiDebugLog");
			_writerThread.setDaemon(true);
			_writerThread.setPriority(Thread.MIN_PRIORITY);
			_writerThread.start();
		}
		LOGGER.info("AiDebugLog: debug log is " + (_enabled ? "ON -> " + DIR.resolve(BASE + ".log").toAbsolutePath() : "OFF") + " (" + CONFIG + ", //aibot debug on|off).");
		if (_enabled)
		{
			log("-", "SYS", "debug log started: " + status());
		}
	}

	/** @return {@code true} if the debug log is switched on (cheap: one volatile read) */
	public static boolean on()
	{
		return _enabled;
	}

	/** @return {@code true} if lines about this bot (or player) are written */
	public static boolean on(String who)
	{
		if (AiDungeonLabState.is(who))
		{
			return true; // ADR-0143: a dungeon lab bot always explains itself (to the lab's timeline).
		}
		if (!_enabled)
		{
			return false;
		}
		final Set<String> bots = _bots;
		return bots.isEmpty() || (who == null) || "-".equals(who) || bots.contains(who.toLowerCase(Locale.ROOT));
	}

	public static boolean prompts()
	{
		return _prompts;
	}

	public static int stateEvery()
	{
		return _stateEvery;
	}

	/**
	 * Queues one line. Call only after {@link #on(String)} returned {@code true}, so that nothing is built when the log is off.
	 * @param who bot (or player) name, "-" for system lines
	 * @param category one of the categories in the class comment
	 * @param message the text
	 */
	public static void log(String who, String category, String message)
	{
		if (AiDungeonLabState.is(who))
		{
			AiDungeonLab.intent(who, category, message); // ADR-0143: every line of a dungeon lab bot goes to the lab's timeline, the debug log on or off.
		}
		if (!_enabled || !on(who))
		{
			return;
		}
		final Set<String> cats = _categories;
		if (!cats.isEmpty() && !cats.contains(category))
		{
			return;
		}
		final String line = LocalDateTime.now().format(TIME) + " " + pad(category, 8) + " " + pad(who == null ? "-" : who, 16) + " | " + message;
		if (!QUEUE.offer(line))
		{
			DROPPED.incrementAndGet();
		}
	}

	/** One-line description of the current settings. */
	public static String status()
	{
		return "Debug log " + (_enabled ? "ON" : "OFF") + ", bots " + (_bots.isEmpty() ? "*" : String.join(",", _bots)) + ", categories " + (_categories.isEmpty() ? "*" : String.join(",", _categories)) + ", state every " + _stateEvery + " tick(s), prompts " + (_prompts ? "on" : "off") + ", " + (_maxBytes / (1024 * 1024)) + " MB x " + _maxFiles + " files, written " + WRITTEN.get() + " lines, dropped " + DROPPED.get() + ", queue " + QUEUE.size() + ". File: " + DIR.resolve(BASE + ".log").toAbsolutePath();
	}

	/** Re-reads {@code data/aibots/debug.ini} (creates it with defaults if missing). */
	public static synchronized void reload()
	{
		try
		{
			if (!Files.exists(CONFIG))
			{
				Files.createDirectories(CONFIG.getParent());
				Files.writeString(CONFIG, DEFAULT_CONFIG, StandardCharsets.UTF_8);
				LOGGER.info("AiDebugLog: created " + CONFIG.toAbsolutePath() + " with defaults (Enabled = True).");
			}
			for (String raw : Files.readAllLines(CONFIG, StandardCharsets.UTF_8))
			{
				final String line = raw.trim();
				final int eq = line.indexOf('=');
				if (line.isEmpty() || line.startsWith("#") || (eq <= 0))
				{
					continue;
				}
				final String key = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
				final String value = line.substring(eq + 1).trim();
				switch (key)
				{
					case "enabled" -> _enabled = Boolean.parseBoolean(value);
					case "bots" -> _bots = parseSet(value, false);
					case "categories" -> _categories = parseSet(value, true);
					case "stateevery" -> _stateEvery = Math.max(1, parseInt(value, 1));
					case "logprompts" -> _prompts = Boolean.parseBoolean(value);
					case "maxfilemb" -> _maxBytes = Math.max(1, parseInt(value, 50)) * 1024L * 1024L;
					case "maxfiles" -> _maxFiles = Math.max(1, parseInt(value, 40));
					default ->
					{
					}
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiDebugLog: cannot read " + CONFIG.toAbsolutePath() + ": " + e.getMessage());
		}
	}

	/** Switches the log on/off now and saves it to the ini. */
	public static synchronized void setEnabled(boolean enabled)
	{
		_enabled = enabled;
		saveKey("Enabled", enabled ? "True" : "False");
		if (enabled)
		{
			log("-", "SYS", "debug log switched ON: " + status());
		}
	}

	/** @param value "*" or comma separated bot names; saved to the ini */
	public static synchronized void setBots(String value)
	{
		_bots = parseSet(value, false);
		saveKey("Bots", _bots.isEmpty() ? "*" : String.join(", ", _bots));
	}

	/** @param value "*" or comma separated categories; saved to the ini */
	public static synchronized void setCategories(String value)
	{
		_categories = parseSet(value, true);
		saveKey("Categories", _categories.isEmpty() ? "*" : String.join(",", _categories));
	}

	private static void saveKey(String key, String value)
	{
		try
		{
			if (!Files.exists(CONFIG))
			{
				Files.createDirectories(CONFIG.getParent());
				Files.writeString(CONFIG, DEFAULT_CONFIG, StandardCharsets.UTF_8);
			}
			final List<String> lines = new ArrayList<>(Files.readAllLines(CONFIG, StandardCharsets.UTF_8));
			boolean found = false;
			for (int i = 0; i < lines.size(); i++)
			{
				final String l = lines.get(i).trim();
				final int eq = l.indexOf('=');
				if (!l.startsWith("#") && (eq > 0) && l.substring(0, eq).trim().equalsIgnoreCase(key))
				{
					lines.set(i, key + " = " + value);
					found = true;
				}
			}
			if (!found)
			{
				lines.add(key + " = " + value);
			}
			Files.write(CONFIG, lines, StandardCharsets.UTF_8);
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiDebugLog: cannot write " + CONFIG.toAbsolutePath() + ": " + e.getMessage());
		}
	}

	private static Set<String> parseSet(String value, boolean upper)
	{
		final Set<String> set = new HashSet<>();
		if ((value == null) || value.isBlank() || value.trim().equals("*"))
		{
			return Set.of();
		}
		for (String part : value.split("[,;\\s]+"))
		{
			if (!part.isBlank() && !part.equals("*"))
			{
				set.add(upper ? part.trim().toUpperCase(Locale.ROOT) : part.trim().toLowerCase(Locale.ROOT));
			}
		}
		return Set.copyOf(set);
	}

	private static int parseInt(String value, int fallback)
	{
		try
		{
			return Integer.parseInt(value.trim());
		}
		catch (NumberFormatException e)
		{
			return fallback;
		}
	}

	private static String pad(String s, int width)
	{
		if (s.length() >= width)
		{
			return s;
		}
		final StringBuilder sb = new StringBuilder(width).append(s);
		while (sb.length() < width)
		{
			sb.append(' ');
		}
		return sb.toString();
	}

	// ---------------------------------------------------------------- writer thread

	private static void writerLoop()
	{
		while (true)
		{
			try
			{
				final String line = QUEUE.poll(1, TimeUnit.SECONDS);
				if (line == null)
				{
					// Idle: flush; when the log is off and everything is written, close the file.
					if (_out != null)
					{
						_out.flush();
						if (!_enabled)
						{
							_out.close();
							_out = null;
						}
					}
					continue;
				}
				if (_out == null)
				{
					open();
				}
				final long dropped = DROPPED.getAndSet(0);
				if (dropped > 0)
				{
					write("!!! " + dropped + " debug line(s) dropped (queue full - disk too slow or too many bots logged)");
				}
				write(line);
				if (_size > _maxBytes)
				{
					_out.close();
					_out = null;
					rotate();
				}
			}
			catch (InterruptedException e)
			{
				return;
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiDebugLog: write failed: " + e.getMessage());
				try
				{
					if (_out != null)
					{
						_out.close();
					}
				}
				catch (IOException ignored)
				{
					// Closing a broken file.
				}
				_out = null;
				try
				{
					Thread.sleep(5000);
				}
				catch (InterruptedException ie)
				{
					return;
				}
			}
		}
	}

	private static void write(String line) throws IOException
	{
		_out.write(line);
		_out.write("\r\n");
		_size += line.length() + 2L; // Close enough (Cyrillic is 2 bytes in UTF-8, the limit is soft).
		WRITTEN.incrementAndGet();
	}

	private static void open() throws IOException
	{
		Files.createDirectories(DIR);
		final Path file = DIR.resolve(BASE + ".log");
		if (!_rotatedOnStart)
		{
			_rotatedOnStart = true; // Every server run starts a fresh debug.log.
			if (Files.exists(file) && (Files.size(file) > 0))
			{
				rotate();
			}
		}
		_out = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		_size = Files.size(file);
	}

	/** debug.log -> debug.1.log -> debug.2.log ...; the oldest beyond MaxFiles is deleted. */
	private static void rotate() throws IOException
	{
		final int keep = _maxFiles;
		Files.deleteIfExists(DIR.resolve(BASE + "." + (keep - 1) + ".log"));
		for (int i = keep - 2; i >= 1; i--)
		{
			final Path from = DIR.resolve(BASE + "." + i + ".log");
			if (Files.exists(from))
			{
				Files.move(from, DIR.resolve(BASE + "." + (i + 1) + ".log"), StandardCopyOption.REPLACE_EXISTING);
			}
		}
		final Path current = DIR.resolve(BASE + ".log");
		if (Files.exists(current))
		{
			if (keep > 1)
			{
				Files.move(current, DIR.resolve(BASE + ".1.log"), StandardCopyOption.REPLACE_EXISTING);
			}
			else
			{
				Files.delete(current);
			}
		}
	}
}
