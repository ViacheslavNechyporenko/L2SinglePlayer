/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0114 (user 25.12: "the AI must take the data of such parties, look at their kill rate with the same gear and weapons, who is more
 * productive an hour"): what a party and a lone bot make an hour.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Every bot counts its own hunt in segments: one make-up of the party, one place kind, {@value #MIN_MS}-{@value #MAX_MS} ms of real hunting (no
 * town, no raid, no fight with players - {@link AiGroup} says so). A finished segment is one line of {@code data\aibots\party_stats.jsonl}
 * ({@code "format": 1}); the bot's thread only puts it into a queue, a daemon thread and the shutdown hook write. Once an hour the debug log gets
 * the table {@code PARTYMIX} of the make-ups since the start. Decisions of the bots are not changed by it (the corrections are the next step).
 * Offline: {@code python tools\party_mix_test\report.py} compares the same gear, level and monsters.
 * Logic file: no Mobius core API.
 */
final class AiPartyStats
{
	private static final Logger LOGGER = Logger.getLogger(AiPartyStats.class.getName());

	static final int FORMAT = 1;
	/** A shorter hunt says nothing. */
	static final long MIN_MS = 600_000;
	/** A segment is closed and a new one starts. */
	static final long MAX_MS = 3_600_000;
	static final long TABLE_MS = 3_600_000;
	/** The file above this size becomes .1 (the older .1 goes). */
	static final long MAX_BYTES = 100L * 1024 * 1024;

	/** The older part (next to the file). */
	static final Path OLD = Path.of("data", "aibots", "party_stats.jsonl.1");
	/** The file (the harness points it into its own folder). */
	static volatile Path _file = Path.of("data", "aibots", "party_stats.jsonl");
	/** The background writer may start (the harness switches it off and calls {@link #flush}). */
	static volatile boolean _writer = true;

	/** The conditions of a segment, taken at its start. */
	record Terms(String mix, int size, int cls, int level, int weapon, int enchant, int armor, int buffs, double rate)
	{
	}

	/** The segment of one bot; only its own ticks touch it. */
	static final class Segment
	{
		private Terms _terms;
		private long _start;
		private long _last;
		private long _hunt;
		private long _rest;
		private long _exp;
		private int _kills;
		private int _deaths;
		private int _mobLevels;
		private final int[] _hp = new int[5];

		/** A minute-by-tick step. @param terms null - not hunting now: time does not count; @param expGained since the last step, a loss is 0 */
		synchronized void step(String bot, Terms terms, boolean resting, long expGained, long now)
		{
			final long dt = _last == 0 ? 0 : Math.min(15_000, now - _last);
			_last = now;
			if (terms == null)
			{
				return;
			}
			if ((_terms != null) && (!_terms.mix().equals(terms.mix()) || (_terms.weapon() != terms.weapon()) || (_terms.armor() != terms.armor()) || (_hunt >= MAX_MS)))
			{
				close(bot, now);
			}
			if (_terms == null)
			{
				_terms = terms;
				_start = now;
				return;
			}
			_hunt += dt;
			_rest += resting ? dt : 0;
			_exp += Math.max(0, expGained);
		}

		/** @param hpLevel the level of the monster's skill "HP Increase" (4408): 10 - x2, 11 - x3, 12 - x4 */
		synchronized void kill(int mobLevel, int hpLevel)
		{
			if (_terms != null)
			{
				_kills++;
				_mobLevels += mobLevel;
				_hp[hpIndex(hpLevel)]++;
			}
		}

		synchronized void death()
		{
			_deaths += _terms != null ? 1 : 0;
		}

		/** Ends the segment; long enough - a line. */
		synchronized void close(String bot, long now)
		{
			final Terms t = _terms;
			if ((t != null) && (_hunt >= MIN_MS))
			{
				final Map<String, Object> m = new LinkedHashMap<>();
				m.put("format", (double) FORMAT);
				m.put("at", (double) now);
				m.put("from", (double) _start);
				m.put("bot", bot);
				m.put("mix", t.mix());
				m.put("size", (double) t.size());
				m.put("cls", (double) t.cls());
				m.put("lvl", (double) t.level());
				m.put("weapon", (double) t.weapon());
				m.put("enchant", (double) t.enchant());
				m.put("armor", (double) t.armor());
				m.put("buffs", (double) t.buffs());
				m.put("rate", t.rate());
				m.put("huntMs", (double) _hunt);
				m.put("restMs", (double) _rest);
				m.put("exp", (double) _exp);
				m.put("kills", (double) _kills);
				m.put("deaths", (double) _deaths);
				m.put("mobLvl", _kills == 0 ? 0.0 : Math.round((_mobLevels * 10.0) / _kills) / 10.0);
				m.put("hp", (double) commonHp(_hp));
				queue(AiLlm.toJsonText(m), t.mix() + (commonHp(_hp) > 1 ? " x" + commonHp(_hp) : ""), _hunt, _rest, _exp, _kills, _deaths, now);
			}
			_terms = null;
			_hunt = 0;
			_rest = 0;
			_exp = 0;
			_kills = 0;
			_deaths = 0;
			_mobLevels = 0;
			java.util.Arrays.fill(_hp, 0);
		}
	}

	private static final class Sum
	{
		int segments;
		double hours;
		double rest;
		double exp;
		int kills;
		int deaths;
	}

	private static final List<String> QUEUE = new ArrayList<>();
	private static final Map<String, Sum> SUMS = new HashMap<>();
	private static final Object WRITE = new Object();
	private static long _tableAt;
	private static Thread _saver;
	private static long _warned;

	/** The segments of the bots in the world: the shutdown closes them. */
	private static final Map<String, Segment> OPEN = new ConcurrentHashMap<>();

	private AiPartyStats()
	{
	}

	/** The segment of a bot (a new object of the same bot replaces the old one). */
	static Segment open(String bot)
	{
		final Segment s = new Segment();
		OPEN.put(bot, s);
		return s;
	}

	/** The server stops: the running segments are closed and written. */
	static void closeAll()
	{
		final long now = System.currentTimeMillis();
		OPEN.forEach((bot, s) -> s.close(bot, now));
		flush();
	}

	/** Pure: 1-4 by the level of the skill 4408 (dist\game\data\stats\skills\04400-04499.xml: 10 - x2, 11 - x3, 12 - x4, more - 4). */
	static int hpIndex(int level)
	{
		return level < 10 ? 1 : Math.min(4, level - 8);
	}

	/** Pure: the kind of monsters killed most. */
	static int commonHp(int[] counts)
	{
		int best = 1;
		for (int i = 2; i < counts.length; i++)
		{
			best = counts[i] > counts[best] ? i : best;
		}
		return best;
	}

	private static void queue(String line, String key, long hunt, long rest, long exp, int kills, int deaths, long now)
	{
		String table = null;
		synchronized (AiPartyStats.class)
		{
			QUEUE.add(line);
			final Sum s = SUMS.computeIfAbsent(key, k -> new Sum());
			s.segments++;
			s.hours += hunt / 3_600_000.0;
			s.rest += rest / 3_600_000.0;
			s.exp += exp;
			s.kills += kills;
			s.deaths += deaths;
			if (_tableAt == 0)
			{
				_tableAt = now;
			}
			else if ((now - _tableAt) >= TABLE_MS)
			{
				_tableAt = now;
				table = table();
			}
			if (_writer && (_saver == null))
			{
				startWriter();
			}
		}
		if (table != null)
		{
			AiDebugLog.log("-", "PARTYMIX", table);
		}
	}

	/** The make-ups since the start, the most hours first: hours, exp / kills / deaths an hour of one bot, share of rest. */
	static synchronized String table()
	{
		final StringBuilder sb = new StringBuilder("a bot an hour by the make-up (levels and gear differ - report.py compares alike):");
		SUMS.entrySet().stream().filter(e -> e.getValue().hours > 0).sorted((a, b) -> Double.compare(b.getValue().hours, a.getValue().hours)).limit(20).forEach(e ->
		{
			final Sum s = e.getValue();
			sb.append(String.format(Locale.ROOT, " | %s: %.1f h, exp %.0f, kills %.0f, deaths %.2f, rest %.0f%%", e.getKey(), s.hours, s.exp / s.hours, s.kills / s.hours, s.deaths / s.hours, (100 * s.rest) / s.hours));
		});
		return sb.toString();
	}

	/** Writes the queue (the writer thread, the shutdown hook, the harness); a failure keeps the lines for the next time. */
	static void flush()
	{
		synchronized (WRITE)
		{
			final List<String> lines;
			synchronized (AiPartyStats.class)
			{
				if (QUEUE.isEmpty())
				{
					return;
				}
				lines = new ArrayList<>(QUEUE);
				QUEUE.clear();
			}
			final Path file = _file;
			try
			{
				Files.createDirectories(file.toAbsolutePath().getParent());
				if (Files.exists(file) && (Files.size(file) > MAX_BYTES))
				{
					Files.move(file, file.resolveSibling(OLD.getFileName()), StandardCopyOption.REPLACE_EXISTING);
				}
				Files.writeString(file, String.join("\n", lines) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			}
			catch (Exception e)
			{
				synchronized (AiPartyStats.class)
				{
					if (QUEUE.size() < 20_000)
					{
						QUEUE.addAll(0, lines);
					}
				}
				final long now = System.currentTimeMillis();
				if ((now - _warned) >= 60_000)
				{
					_warned = now;
					LOGGER.warning("AiPartyStats: cannot write " + file.toAbsolutePath() + ": " + e.getMessage());
				}
			}
		}
	}

	private static void startWriter()
	{
		Runtime.getRuntime().addShutdownHook(new Thread(AiPartyStats::closeAll, "AiPartyStats-shutdown"));
		_saver = new Thread(() ->
		{
			while (true)
			{
				try
				{
					Thread.sleep(30_000);
					flush();
				}
				catch (InterruptedException e)
				{
					return;
				}
				catch (Throwable e)
				{
					LOGGER.warning("AiPartyStats: deferred write failed: " + e);
				}
			}
		}, "AiPartyStats-writer");
		_saver.setDaemon(true);
		_saver.start();
	}
}
