/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 07.12 (user quiz 07.12): disputed traps and dead ends - written while the world was sick (AiWorldHealth), kept apart for the user.
 * No Mobius core API here: the module's data classes only.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Core 07.12 (user quiz 07.12): a trap or a dead end noted while {@link AiWorldHealth#sick} is <b>disputed</b>. It goes to
 * {@code data\aibots\route_disputed.json} (a file of its own: older builds on main / stage neither read nor write it; the formats of
 * learned_routes.json and route_problems.json stay as they are). The bots never use a disputed record; the map editor (AiMap, U4) shows
 * them, and the user confirms them (they become real - {@link AiLearned#confirmTrap}, {@link AiLearned#confirmProblem}) or deletes them.
 * <p>
 * File: {@code {"comment", "next", "dropped", "traps":[{id, x, y, z, time (s), bot, why, n}], "problems":[{id, why, n, last, + every field
 * of a route_problems.json record}]}}. {@code id} comes from the counter {@code next}, common to both kinds and never reused. A repeat
 * (a trap within {@value AiRoutes#TRAP_RADIUS} and {@value AiLearned#TRAP_DZ} in height; a dead end whose target is within
 * {@value AiLearned#END_NEAR}) raises {@code n} and {@code last}. Beyond {@value #MAX_TRAPS} traps / {@value #MAX_PROBLEMS} dead ends a new
 * one is not written and {@code dropped} grows. Written to disk at most every {@value AiWorldHealth#CHECK_MS} ms (AiWorldHealth's thread)
 * and at once after the JVM shutdown hook ran. A broken file is kept as {@code route_disputed.json.bad} and the lists start empty.
 * <p>
 * Locks: the data (the class) - short, the bots' ticks take it; the disk write ({@link #WRITE}) - the snapshot and the write under one
 * lock, so an older snapshot never lands last. Order: WRITE, then the data; the data lock never waits for WRITE.
 */
final class AiDisputed
{
	private static final Logger LOGGER = Logger.getLogger(AiDisputed.class.getName());
	private static final Path FILE = Path.of("data", "aibots", "route_disputed.json");
	private static final Path BAD_FILE = Path.of("data", "aibots", "route_disputed.json.bad");
	/** The disk write lock (see the class comment). */
	private static final Object WRITE = new Object();
	/** Most disputed traps kept (records). */
	static final int MAX_TRAPS = 300;
	/** Most disputed dead ends kept (records). */
	static final int MAX_PROBLEMS = 200;

	private static final List<Map<String, Object>> TRAPS = new ArrayList<>();
	private static final List<Map<String, Object>> PROBLEMS = new ArrayList<>();
	private static long _next = 1;
	private static long _dropped;
	private static boolean _changed;
	private static boolean _loaded;

	private AiDisputed()
	{
	}

	// ---------------------------------------------------------------- load / save

	static synchronized void load()
	{
		TRAPS.clear();
		PROBLEMS.clear();
		_next = 1;
		_dropped = 0;
		_changed = false;
		try
		{
			if (Files.exists(FILE))
			{
				final Object json = AiData.parseJson(Files.readString(FILE, StandardCharsets.UTF_8));
				_next = Math.max(1, (long) AiData.getDouble(json, "next"));
				_dropped = (long) AiData.getDouble(json, "dropped");
				read(json, "traps", TRAPS);
				read(json, "problems", PROBLEMS);
			}
		}
		catch (Exception e)
		{
			// A broken file: kept aside, the lists start empty (the next write would silently replace it otherwise).
			TRAPS.clear();
			PROBLEMS.clear();
			_next = 1;
			_dropped = 0;
			try
			{
				Files.copy(FILE, BAD_FILE, StandardCopyOption.REPLACE_EXISTING);
				LOGGER.warning("AiDisputed: cannot read " + FILE.toAbsolutePath() + " (" + e.getMessage() + ") - kept as " + BAD_FILE.getFileName() + ", the disputed lists start empty.");
			}
			catch (Exception copy)
			{
				LOGGER.log(Level.WARNING, "AiDisputed: cannot read " + FILE.toAbsolutePath() + " (" + e.getMessage() + ") and cannot keep it as " + BAD_FILE.getFileName() + ": " + copy.getMessage());
			}
		}
		_loaded = true;
		LOGGER.info("AiDisputed: " + TRAPS.size() + " disputed trap(s), " + PROBLEMS.size() + " disputed dead end(s), " + _dropped + " dropped.");
	}

	private static void read(Object json, String key, List<Map<String, Object>> into)
	{
		for (Object o : AiData.getList(json, key))
		{
			if (o instanceof Map<?, ?> m)
			{
				final Map<String, Object> copy = new LinkedHashMap<>();
				m.forEach((k, v) -> copy.put(String.valueOf(k), v));
				into.add(copy);
				_next = Math.max(_next, (long) AiData.getDouble(copy, "id") + 1); // A hand-edited file never makes an id come back.
			}
		}
	}

	private static void ensureLoaded()
	{
		if (!_loaded)
		{
			load();
		}
	}

	/** Writes the file if something changed since the last write (AiWorldHealth's thread, the map editor, the shutdown hook). */
	static void flush()
	{
		synchronized (WRITE)
		{
			final String text;
			synchronized (AiDisputed.class)
			{
				if (!_changed)
				{
					return;
				}
				_changed = false;
				final Map<String, Object> root = new LinkedHashMap<>();
				root.put("comment", "Disputed traps and dead ends of the AI bots (Core 07.12): written while the world was sick (a deadlock, many bots frozen at once, the shutdown). The bots do not use them; confirm or delete them in the map editor. id - from next, never reused; n - how many times; dropped - not written (the list was full).");
				root.put("next", (double) _next);
				root.put("dropped", (double) _dropped);
				root.put("traps", copies(TRAPS));
				root.put("problems", copies(PROBLEMS));
				text = AiLlm.toJsonText(root);
			}
			try
			{
				Files.createDirectories(FILE.getParent());
				AiChronicle.writeAtomic(FILE, text);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiDisputed: cannot write " + FILE.toAbsolutePath() + ": " + e.getMessage());
			}
		}
	}

	/** Copies of the records (under the data lock): a repeat changes n and last of a record in place. */
	private static List<Object> copies(List<Map<String, Object>> list)
	{
		final List<Object> out = new ArrayList<>(list.size());
		for (Map<String, Object> m : list)
		{
			out.add(new LinkedHashMap<>(m));
		}
		return out;
	}

	private static void changed()
	{
		_changed = true;
	}

	/** After the JVM shutdown hook ran the daemon thread may not get another turn: write at once (outside the data lock). */
	private static void flushIfExiting()
	{
		if (AiWorldHealth.exiting())
		{
			flush();
		}
	}

	private static String nowText()
	{
		return java.time.LocalDateTime.now().withNano(0).toString();
	}

	// ---------------------------------------------------------------- new records (AiLearned)

	/** A trap noted in a sick world (AiLearned.addTrap; a real trap here was already checked). */
	static void trap(int x, int y, int z, String bot, String why)
	{
		boolean repeat = false;
		synchronized (AiDisputed.class)
		{
			ensureLoaded();
			final int nowSec = (int) (System.currentTimeMillis() / 1000);
			for (Map<String, Object> t : TRAPS)
			{
				if ((Math.hypot(AiData.getInt(t, "x") - x, AiData.getInt(t, "y") - y) <= AiRoutes.TRAP_RADIUS) && (Math.abs(AiData.getInt(t, "z") - z) <= AiLearned.TRAP_DZ))
				{
					t.put("n", AiData.getDouble(t, "n") + 1);
					t.put("last", (double) nowSec);
					changed();
					repeat = true;
					break;
				}
			}
			if (!repeat && (TRAPS.size() >= MAX_TRAPS))
			{
				_dropped++;
				changed();
				repeat = true;
			}
			if (!repeat)
			{
				final Map<String, Object> m = new LinkedHashMap<>();
				m.put("id", (double) _next++);
				m.put("x", (double) x);
				m.put("y", (double) y);
				m.put("z", (double) z);
				m.put("time", (double) nowSec);
				m.put("bot", bot);
				m.put("why", why);
				m.put("n", 1.0);
				m.put("last", (double) nowSec);
				TRAPS.add(m);
				changed();
			}
		}
		flushIfExiting();
		if (repeat)
		{
			return;
		}
		LOGGER.info("AiDisputed: trap at " + x + "," + y + "," + z + " (" + bot + ") is disputed - " + why + " (route_disputed.json).");
	}

	/** A dead-end record of AiLearned.reportProblem noted in a sick world. */
	static void problem(Map<String, Object> record, String why)
	{
		boolean done = false;
		synchronized (AiDisputed.class)
		{
			ensureLoaded();
			final int x = AiData.getInt(record, "x");
			final int y = AiData.getInt(record, "y");
			for (Map<String, Object> p : PROBLEMS)
			{
				if (Math.hypot(AiData.getInt(p, "x") - x, AiData.getInt(p, "y") - y) <= AiLearned.END_NEAR)
				{
					p.put("n", AiData.getDouble(p, "n") + 1);
					p.put("last", nowText());
					changed();
					done = true;
					break;
				}
			}
			if (!done && (PROBLEMS.size() >= MAX_PROBLEMS))
			{
				_dropped++;
				changed();
				done = true;
			}
			if (!done)
			{
				final Map<String, Object> m = new LinkedHashMap<>();
				m.put("id", (double) _next++);
				m.put("why", why);
				m.put("n", 1.0);
				m.put("last", String.valueOf(record.getOrDefault("time", nowText())));
				record.forEach((k, v) ->
				{
					if (!m.containsKey(k))
					{
						m.put(k, v);
					}
				});
				PROBLEMS.add(m);
				changed();
			}
		}
		flushIfExiting();
	}

	static synchronized int trapCount()
	{
		ensureLoaded();
		return TRAPS.size();
	}

	static synchronized int problemCount()
	{
		ensureLoaded();
		return PROBLEMS.size();
	}

	static int count()
	{
		return trapCount() + problemCount();
	}

	// ---------------------------------------------------------------- the map's API (AiMap)

	/** {"sick":{"now","why","since"},"dropped","traps":[...],"problems":[...]}. */
	static String json()
	{
		final List<Object> traps;
		final List<Object> problems;
		final long dropped;
		synchronized (AiDisputed.class)
		{
			ensureLoaded();
			traps = copies(TRAPS); // Copies: a bot's repeat changes n / last of a record while the page is written.
			problems = copies(PROBLEMS);
			dropped = _dropped;
		}
		final Map<String, Object> sick = new LinkedHashMap<>();
		sick.put("now", AiWorldHealth.sick());
		sick.put("why", AiWorldHealth.why());
		sick.put("since", AiWorldHealth.since());
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("sick", sick);
		root.put("dropped", dropped);
		root.put("traps", traps);
		root.put("problems", problems);
		return AiBehavior.toJson(root);
	}

	/** Takes the records with these ids out of the lists; the ids not found go to {@code missing}. */
	private static List<Map<String, Object>> take(Object body, List<Object> missing)
	{
		final List<Map<String, Object>> out = new ArrayList<>();
		synchronized (AiDisputed.class)
		{
			ensureLoaded();
			for (Object o : AiData.getList(body, "ids"))
			{
				if (!(o instanceof Number num))
				{
					missing.add(o);
					continue;
				}
				final long id = num.longValue();
				Map<String, Object> found = null;
				for (List<Map<String, Object>> list : List.of(TRAPS, PROBLEMS))
				{
					for (Map<String, Object> m : list)
					{
						if ((long) AiData.getDouble(m, "id") == id)
						{
							found = m;
							break;
						}
					}
					if ((found != null) && list.remove(found))
					{
						break;
					}
				}
				if (found == null)
				{
					missing.add((double) id);
				}
				else
				{
					out.add(found);
				}
			}
			if (!out.isEmpty())
			{
				changed();
			}
		}
		return out;
	}

	/** {"ids":[...]}: the records become real (AiLearned). @return {"ok":true,"confirmed":N,"skipped":K,"missing":[...]} */
	static String confirm(Object body)
	{
		final List<Object> missing = new ArrayList<>();
		int confirmed = 0;
		int skipped = 0;
		for (Map<String, Object> m : take(body, missing))
		{
			final boolean real = m.containsKey("target") ? AiLearned.confirmProblem(m) : AiLearned.confirmTrap(AiData.getInt(m, "x"), AiData.getInt(m, "y"), AiData.getInt(m, "z"), AiData.getInt(m, "time"), AiData.getString(m, "bot", "?"));
			if (real)
			{
				confirmed++;
			}
			else
			{
				skipped++; // Already among the real ones.
			}
		}
		flush();
		LOGGER.info("AiDisputed: " + confirmed + " confirmed in the map editor, " + skipped + " already real, " + missing.size() + " missing.");
		return "{\"ok\":true,\"confirmed\":" + confirmed + ",\"skipped\":" + skipped + ",\"missing\":" + AiBehavior.toJson(missing) + "}";
	}

	/** {"ids":[...]}: the records are deleted. @return {"ok":true,"deleted":N,"missing":[...]} */
	static String delete(Object body)
	{
		final List<Object> missing = new ArrayList<>();
		final int deleted = take(body, missing).size();
		flush();
		LOGGER.info("AiDisputed: " + deleted + " deleted in the map editor, " + missing.size() + " missing.");
		return "{\"ok\":true,\"deleted\":" + deleted + ",\"missing\":" + AiBehavior.toJson(missing) + "}";
	}

	/**
	 * A real trap deleted in the map editor: {x, y, z} or {"traps":[[x, y, z], ...]}. The road graph is built again (AiData.reloadRoutes)
	 * so the edges over the trap are no longer avoided. @return {"ok":true,"deleted":N,"missing":[[x, y, z]...]}
	 */
	static String deleteTraps(Object body)
	{
		final List<int[]> asked = new ArrayList<>();
		for (Object o : AiData.getList(body, "traps"))
		{
			if ((o instanceof List<?> l) && (l.size() >= 3) && (l.get(0) instanceof Number a) && (l.get(1) instanceof Number b) && (l.get(2) instanceof Number c))
			{
				asked.add(new int[] { a.intValue(), b.intValue(), c.intValue() });
			}
		}
		if (asked.isEmpty() && (AiData.get(body, "x") instanceof Number))
		{
			asked.add(new int[] { AiData.getInt(body, "x"), AiData.getInt(body, "y"), AiData.getInt(body, "z") });
		}
		int deleted = 0;
		final List<Object> missing = new ArrayList<>();
		for (int[] t : asked)
		{
			if (AiLearned.removeTrap(t[0], t[1], t[2]))
			{
				deleted++;
			}
			else
			{
				missing.add(List.of((double) t[0], (double) t[1], (double) t[2]));
			}
		}
		if (deleted > 0)
		{
			AiData.reloadRoutes();
		}
		return "{\"ok\":true,\"deleted\":" + deleted + ",\"missing\":" + AiBehavior.toJson(missing) + "}";
	}
}
