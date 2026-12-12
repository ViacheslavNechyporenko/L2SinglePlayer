/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Companion (09.12, ADR-0037 section 6): the money side of the cloud lane - the usage file, the limits of tokens and dollars, the prices,
 * the pauses after errors, the last requests. No Mobius core API here (JDK, AiData, AiCloudSettings, AiCloudSchema only). Called only by
 * the AiCloud* family; from outside - through AiCloud.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/**
 * Usage {@code data\aibots\cloud_usage.json} ({@code "format": 1}): UTC hours of the last 24 hours - requests, tokens in and out, US
 * dollars. No file - zero; a broken file closes the lane until the UTC day changes or {@link #reset()} (the file goes aside as
 * {@code cloud_usage.json.bad}). Every request is written at once (atomic replace). "An hour" is the current UTC hour, "a day" - the last
 * 24 UTC hours. Cached input tokens are paid at the full input price (a margin).
 */
final class AiCloudUsage
{
	private static final Logger LOGGER = Logger.getLogger(AiCloudUsage.class.getName());
	static final Path USAGE = Path.of("data", "aibots", "cloud_usage.json");
	/** Built-in prices, US dollars per 1 million tokens in / out, by model id. */
	private static final Map<String, double[]> PRICES = Map.of( //
		"claude-haiku-5-5", new double[]
		{
			0.10,
			0.50
		}, //
		"claude-sonnet-5-5", new double[]
		{
			2,
			10
		}, //
		"claude-opus-5-5", new double[]
		{
			4,
			20
		});
	private static final int FAILS_TO_PAUSE = 3;
	private static final long FAIL_PAUSE_MS = 5 * 60_000L;
	private static final int RECENT_MAX = 20;
	private static final DateTimeFormatter HMS = DateTimeFormatter.ofPattern("HH:mm:ss");
	private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH");
	private static final Object LOCK = new Object();
	private static volatile LongSupplier _clock = System::currentTimeMillis;
	// Guarded by LOCK.
	private static long _pauseUntil;
	private static String _pauseWhy;
	private static int _fails;
	private static String _lastResult = "";
	private static final ArrayDeque<Recent> RECENT = new ArrayDeque<>();
	/** UTC hour since the epoch -> usage of that hour; {@code null} = not read yet. */
	private static TreeMap<Long, Usage> _usage;
	/** UTC day since the epoch the usage file was found broken in, -1 = fine. */
	private static long _brokenDay = -1;

	private static final class Usage
	{
		long requests;
		long in;
		long out;
		double usd;
	}

	private record Recent(long time, String model, long in, long out, long ms, String result)
	{
	}

	private AiCloudUsage()
	{
	}

	/** For the harness: a clock instead of the system one (milliseconds since the epoch). */
	static void setClock(LongSupplier clock)
	{
		_clock = clock;
	}

	static long now()
	{
		return _clock.getAsLong();
	}

	/** @return the time of the server's zone, HH:mm:ss */
	static String hms(long ms)
	{
		return HMS.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()));
	}

	private static long hour(long ms)
	{
		return Math.floorDiv(ms, 3_600_000L);
	}

	private static long day(long ms)
	{
		return Math.floorDiv(ms, 86_400_000L);
	}

	// ---------------------------------------------------------------- pauses and failures

	/** @return why the lane waits now (a pause, a broken usage file, a limit), or {@code null} */
	static String block()
	{
		synchronized (LOCK)
		{
			final long now = now();
			if (_pauseUntil > now)
			{
				return "пауза до " + hms(_pauseUntil) + " (" + _pauseWhy + ")";
			}
			load();
			if (_brokenDay >= 0)
			{
				if (day(now) == _brokenDay)
				{
					return "файл учёта " + USAGE + " битый — облако выключено до смены суток UTC или сброса учёта";
				}
				setBrokenAside();
			}
			final long hourTokens = tokens(hour(now), hour(now));
			if ((AiCloudSettings.tokensPerHour() > 0) && (hourTokens >= AiCloudSettings.tokensPerHour()))
			{
				return "лимит токенов за час: " + hourTokens + " из " + AiCloudSettings.tokensPerHour() + " (до конца часа UTC)";
			}
			final long dayTokens = tokens(hour(now) - 23, hour(now));
			if ((AiCloudSettings.tokensPerDay() > 0) && (dayTokens >= AiCloudSettings.tokensPerDay()))
			{
				return "лимит токенов за сутки: " + dayTokens + " из " + AiCloudSettings.tokensPerDay();
			}
			final double dayUsd = usd(hour(now) - 23, hour(now));
			if ((AiCloudSettings.usdPerDay() > 0) && (dayUsd >= AiCloudSettings.usdPerDay()))
			{
				return "лимит $ за сутки: " + String.format(Locale.ROOT, "%.4f из %.2f", dayUsd, AiCloudSettings.usdPerDay());
			}
		}
		return null;
	}

	static void pause(long ms, String why)
	{
		synchronized (LOCK)
		{
			_pauseUntil = now() + ms;
			_pauseWhy = why;
		}
		LOGGER.warning("AiCloud: the cloud lane pauses until " + hms(now() + ms) + " - " + why);
	}

	/** One more failure in a row; the third one pauses the lane for 5 minutes. */
	static void failure(String what)
	{
		final boolean pause;
		synchronized (LOCK)
		{
			_fails++;
			pause = _fails >= FAILS_TO_PAUSE;
			if (pause)
			{
				_fails = 0;
			}
		}
		if (pause)
		{
			pause(FAIL_PAUSE_MS, FAILS_TO_PAUSE + " сбоя подряд, последний — " + what);
		}
	}

	/** A good answer of the service: the failures in a row start from zero. */
	static void success()
	{
		synchronized (LOCK)
		{
			_fails = 0;
		}
	}

	static String lastResult()
	{
		synchronized (LOCK)
		{
			return _lastResult;
		}
	}

	// ---------------------------------------------------------------- prices and accounting

	/** @return [in, out] US dollars per 1 million tokens, [2] = 1 when known (life.ini or the table) */
	static double[] price(boolean strong)
	{
		final String model = strong ? AiCloudSettings.strongModel() : AiCloudSettings.model();
		final double[] table = PRICES.get(model.toLowerCase(Locale.ROOT));
		final double cfgIn = strong ? AiCloudSettings.strongPriceIn() : AiCloudSettings.priceIn();
		final double cfgOut = strong ? AiCloudSettings.strongPriceOut() : AiCloudSettings.priceOut();
		final double in = cfgIn > 0 ? cfgIn : table != null ? table[0] : 0;
		final double out = cfgOut > 0 ? cfgOut : table != null ? table[1] : 0;
		return new double[]
		{
			in,
			out,
			((cfgIn > 0) || (table != null)) && ((cfgOut > 0) || (table != null)) ? 1 : 0
		};
	}

	/** Writes one answer (all its HTTP requests) into the usage and the recent list. */
	static void account(String model, boolean strong, long in, long out, int requests, String result, long ms)
	{
		final double[] price = price(strong);
		final double cost = ((in * price[0]) + (out * price[1])) / 1_000_000d;
		synchronized (LOCK)
		{
			_lastResult = result;
			RECENT.addFirst(new Recent(now(), model, in, out, ms, result));
			while (RECENT.size() > RECENT_MAX)
			{
				RECENT.removeLast();
			}
			load();
			if (_brokenDay >= 0)
			{
				return; // The broken file is kept until the day changes or the reset.
			}
			final long hour = hour(now());
			final Usage u = _usage.computeIfAbsent(hour, h -> new Usage());
			u.requests += requests;
			u.in += in;
			u.out += out;
			u.usd += cost;
			_usage.headMap(hour - 23).clear();
			write();
		}
	}

	private static long tokens(long from, long to)
	{
		long sum = 0;
		for (Usage u : _usage.subMap(from, true, to, true).values())
		{
			sum += u.in + u.out;
		}
		return sum;
	}

	private static double usd(long from, long to)
	{
		double sum = 0;
		for (Usage u : _usage.subMap(from, true, to, true).values())
		{
			sum += u.usd;
		}
		return sum;
	}

	/** Fills the usage part of the status page: hour, day, usageBroken, pauseUntil, recent (no texts). */
	static void describe(Map<String, Object> m)
	{
		synchronized (LOCK)
		{
			load();
			final long hour = hour(now());
			m.put("hour", spent(hour, hour));
			m.put("day", spent(hour - 23, hour));
			m.put("usageBroken", _brokenDay >= 0);
			m.put("pauseUntil", _pauseUntil > now() ? hms(_pauseUntil) : null);
			final List<Object> recent = new ArrayList<>();
			for (Recent r : RECENT)
			{
				final Map<String, Object> rm = new LinkedHashMap<>();
				rm.put("time", hms(r.time));
				rm.put("model", r.model);
				rm.put("in", r.in);
				rm.put("out", r.out);
				rm.put("ms", r.ms);
				rm.put("result", r.result);
				recent.add(rm);
			}
			m.put("recent", recent);
		}
	}

	private static Map<String, Object> spent(long from, long to)
	{
		long requests = 0;
		long in = 0;
		long out = 0;
		for (Usage u : _usage.subMap(from, true, to, true).values())
		{
			requests += u.requests;
			in += u.in;
			out += u.out;
		}
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("requests", requests);
		m.put("in", in);
		m.put("out", out);
		m.put("usd", usd(from, to));
		return m;
	}

	// ---------------------------------------------------------------- the file

	/** Reads the usage file once (LOCK held). No file - zero; broken - {@link #_brokenDay}. */
	private static void load()
	{
		if (_usage != null)
		{
			return;
		}
		_usage = new TreeMap<>();
		if (!Files.exists(USAGE))
		{
			return;
		}
		try
		{
			final Object root = AiData.parseJson(Files.readString(USAGE, StandardCharsets.UTF_8));
			if (!(root instanceof Map) || (AiData.getDouble(root, "format") != 1) || !(AiData.get(root, "hours") instanceof List))
			{
				throw new IllegalArgumentException("not format 1");
			}
			for (Object h : AiData.getList(root, "hours"))
			{
				final Usage u = new Usage();
				u.requests = (long) AiData.getDouble(h, "requests");
				u.in = (long) AiData.getDouble(h, "in");
				u.out = (long) AiData.getDouble(h, "out");
				u.usd = AiData.getDouble(h, "usd");
				if ((u.requests < 0) || (u.in < 0) || (u.out < 0) || (u.usd < 0) || !(AiData.get(h, "usd") instanceof Double))
				{
					throw new IllegalArgumentException("bad numbers");
				}
				_usage.put(LocalDateTime.parse(AiData.getString(h, "hour", "") + ":00").toEpochSecond(ZoneOffset.UTC) / 3600, u);
			}
		}
		catch (Exception e)
		{
			_usage.clear();
			_brokenDay = day(now());
			LOGGER.warning("AiCloud: " + USAGE.toAbsolutePath() + " is broken (" + e.getMessage() + ") - the cloud is off until the UTC day changes or the usage is reset.");
		}
	}

	/** The broken file goes aside as cloud_usage.json.bad; the usage starts from zero (LOCK held). */
	private static void setBrokenAside()
	{
		try
		{
			if (Files.exists(USAGE))
			{
				Files.move(USAGE, USAGE.resolveSibling(USAGE.getFileName() + ".bad"), StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (IOException e)
		{
			LOGGER.warning("AiCloud: cannot move the broken " + USAGE + " aside: " + e.getMessage());
		}
		_brokenDay = -1;
		_usage = new TreeMap<>();
	}

	/** Re-reads the usage file (after it was changed from outside). */
	static void reload()
	{
		synchronized (LOCK)
		{
			_usage = null;
			_brokenDay = -1;
		}
	}

	/** The owner's reset: the usage starts from zero (a broken file is kept as cloud_usage.json.bad). */
	static void reset()
	{
		synchronized (LOCK)
		{
			load();
			if (_brokenDay >= 0)
			{
				setBrokenAside();
			}
			_usage = new TreeMap<>();
			try
			{
				Files.deleteIfExists(USAGE);
			}
			catch (IOException e)
			{
				LOGGER.warning("AiCloud: cannot delete " + USAGE + ": " + e.getMessage());
			}
		}
		LOGGER.info("AiCloud: the cloud usage was reset.");
	}

	/** Atomic write of the usage file (LOCK held). */
	private static void write()
	{
		final List<Object> hours = new ArrayList<>();
		for (Map.Entry<Long, Usage> e : _usage.entrySet())
		{
			final Map<String, Object> h = new LinkedHashMap<>();
			h.put("hour", HOUR.format(LocalDateTime.ofEpochSecond(e.getKey() * 3600, 0, ZoneOffset.UTC)));
			h.put("requests", e.getValue().requests);
			h.put("in", e.getValue().in);
			h.put("out", e.getValue().out);
			h.put("usd", e.getValue().usd);
			hours.add(h);
		}
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("format", 1);
		root.put("hours", hours);
		final Path tmp = USAGE.resolveSibling(USAGE.getFileName() + ".tmp");
		try
		{
			Files.createDirectories(USAGE.getParent());
			Files.writeString(tmp, AiCloudSchema.json(root), StandardCharsets.UTF_8);
			try
			{
				Files.move(tmp, USAGE, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			}
			catch (AtomicMoveNotSupportedException e)
			{
				Files.move(tmp, USAGE, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (IOException e)
		{
			LOGGER.warning("AiCloud: cannot write " + USAGE.toAbsolutePath() + ": " + e.getMessage());
		}
	}
}
