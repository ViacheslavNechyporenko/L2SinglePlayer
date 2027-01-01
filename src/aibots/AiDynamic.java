/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * //aibot dynamic: new bots come into the world gradually by a plan that survives a restart (owner quiz 14.12 evening).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.logging.Logger;

/**
 * The plan of {@code //aibot dynamic <total> <max per batch> <hours> <min step minutes> [now]} (owner quiz 14.12 evening): {@code now} bots
 * at once (one every 2 s, on top of the total), then {@code total} bots in random batches of 1 to {@code max per batch} at random times
 * within {@code hours}, the batches at least {@code step} minutes apart. Example {@code 400 12 48 15 62}: 62 bots now, 400 more in batches
 * of 1-12 over 48 hours, 462 in all.
 * <ul>
 * <li>The counter goes round {@link AiCareer#ROSTER} and is never reset - not between the batches, not by a restart (it is in the file);
 * the bots of "now" take from the same counter. ADR-0108 (owner quiz 24.12): the calling itself is chosen by the shares of life.ini Mix*
 * (AiBotManager.newBotByMix), the counter only decides between equal ones.</li>
 * <li>The plan lives in {@code data/aibots/dynamic.json} ({@code "format": 1}) and goes on after a restart. Batches whose time passed
 * while the server was down are caught up one step apart ("now, now + step, ..."), the later ones are shifted to keep the step - the
 * plan may end after its planned end (the status says so).</li>
 * <li>A broken file or one of another format: a warning, no plan, and the file is renamed to {@code dynamic.json.bad} (an older
 * {@code .bad} is replaced) - a new {@code //aibot dynamic} never overwrites it silently, and the GM can look into it.</li>
 * </ul>
 * Logic only: no core call, no system clock in the plan (the time is a parameter). AiBotManager runs it ({@code dynamicTick},
 * {@code dynamicStep}); the harness {@code tools\dynamic_test} checks it.
 */
final class AiDynamic
{
	private static final Logger LOGGER = Logger.getLogger(AiDynamic.class.getName());

	/** The plan file (a running plan only; removed when the plan is done or stopped). */
	static final Path FILE = Path.of("data", "aibots", "dynamic.json");
	static final int FORMAT = 1;

	static final int MAX_TOTAL = 2000; // bots
	static final int MAX_BATCH = 100; // bots per batch
	static final int MAX_HOURS = 720; // hours (30 days)
	static final int MAX_STEP_MIN = 1440; // minutes (one day)
	static final int MAX_NOW = 2000; // bots at once

	static final long MINUTE_MS = 60_000L;
	static final long HOUR_MS = 3_600_000L;

	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
	private static volatile long _warned; // the last write failure warning (at most one a minute)

	/** One batch of the plan. */
	static final class Batch
	{
		long due; // ms: when it starts
		int size; // bots of it not created yet
		boolean started; // its first bot is created - after a restart the rest goes on at once

		Batch(long due, int size, boolean started)
		{
			this.due = due;
			this.size = size;
			this.started = started;
		}
	}

	/** The result of {@link #build}: a plan, or a refusal with the hours the command would need (0 - the numbers are out of range). */
	record Build(AiDynamic plan, String refusal, int minHours)
	{
	}

	// The command.
	final int total;
	final int maxBatch;
	final int hours;
	final int stepMin;
	final int now;
	final long startMs;
	// The state.
	final List<Batch> batches = new ArrayList<>(); // ascending by due
	int created; // bots of the batches created
	int nowLeft; // bots of "now" not created yet
	int nextRoster; // the next index of AiCareer.ROSTER (never reset)
	long lastBatchMs; // ms: when the last batch started (0 - none yet)

	AiDynamic(int total, int maxBatch, int hours, int stepMin, int now, long startMs)
	{
		this.total = total;
		this.maxBatch = maxBatch;
		this.hours = hours;
		this.stepMin = stepMin;
		this.now = now;
		this.startMs = startMs;
	}

	long stepMs()
	{
		return stepMin * MINUTE_MS;
	}

	// ---------------------------------------------------------------- building the plan

	/** @return {@code null} if the numbers of the command are in range, else what is wrong (English, for the GM) */
	static String checkArgs(int total, int maxBatch, int hours, int stepMin, int now)
	{
		if ((total < 1) || (total > MAX_TOTAL))
		{
			return "total must be 1-" + MAX_TOTAL + " (got " + total + ")";
		}
		if ((maxBatch < 1) || (maxBatch > MAX_BATCH))
		{
			return "max per batch must be 1-" + MAX_BATCH + " (got " + maxBatch + ")";
		}
		if ((hours < 1) || (hours > MAX_HOURS))
		{
			return "hours must be 1-" + MAX_HOURS + " (got " + hours + ")";
		}
		if ((stepMin < 1) || (stepMin > MAX_STEP_MIN))
		{
			return "min step must be 1-" + MAX_STEP_MIN + " minutes (got " + stepMin + ")";
		}
		if ((now < 0) || (now > MAX_NOW))
		{
			return "now must be 0-" + MAX_NOW + " (got " + now + ")";
		}
		return null;
	}

	/** @return the fewest batches {@code total} bots take with at most {@code maxBatch} per batch */
	static int fewestBatches(int total, int maxBatch)
	{
		return (total + maxBatch - 1) / maxBatch;
	}

	/** @return the most batches that fit into {@code hours} with at least {@code stepMin} minutes between two of them */
	static int mostBatches(int hours, int stepMin)
	{
		return (int) ((hours * HOUR_MS) / (stepMin * MINUTE_MS)) + 1;
	}

	/** @return the fewest whole hours (at least 1) that fit the fewest batches of {@code total} bots {@code stepMin} minutes apart */
	static int minHours(int total, int maxBatch, int stepMin)
	{
		final long minutes = (long) (fewestBatches(total, maxBatch) - 1) * stepMin;
		return (int) Math.max(1, (minutes + 59) / 60);
	}

	/**
	 * A new plan. Batch sizes are random 1..maxBatch summing to {@code total}; if they need more step-wide gaps than the window holds,
	 * batches are dissolved into the others (never above maxBatch) until they fit; if even all-full batches do not fit - a refusal with
	 * the hours needed. Times: k sorted uniform points in a window of {@code hours - (k - 1) * step}, the i-th plus {@code i * step}.
	 * @param roster the first index of AiCareer.ROSTER (0 for a new plan)
	 */
	static Build build(int total, int maxBatch, int hours, int stepMin, int now, long startMs, int roster, Random random)
	{
		final String wrong = checkArgs(total, maxBatch, hours, stepMin, now);
		if (wrong != null)
		{
			return new Build(null, wrong, 0);
		}
		return within(total, maxBatch, hours * 60, stepMin, now, startMs, roster, random);
	}

	/**
	 * ADR-2015 (owner quiz 29.12): {@link #build} with the window in minutes - the order of the launcher ({@link AiPopulation}) takes less
	 * than an hour or an odd number of minutes. In the plan and its file the hours are rounded up (at least 1): they are only told.
	 * @param windowMin minutes from the first batch to the last one; 0 - one batch at once
	 */
	static Build within(int total, int maxBatch, int windowMin, int stepMin, int now, long startMs, int roster, Random random)
	{
		if ((windowMin < 0) || (windowMin > (MAX_HOURS * 60)))
		{
			return new Build(null, "window must be 0-" + (MAX_HOURS * 60) + " minutes (got " + windowMin + ")", 0);
		}
		final int hours = Math.max(1, (windowMin + 59) / 60);
		final String wrong = checkArgs(total, maxBatch, hours, stepMin, now);
		if (wrong != null)
		{
			return new Build(null, wrong, 0);
		}
		final int fewest = fewestBatches(total, maxBatch);
		final int most = (windowMin / stepMin) + 1; // As mostBatches, in minutes.
		if (fewest > most)
		{
			final int need = minHours(total, maxBatch, stepMin);
			return new Build(null, total + " bots in batches of at most " + maxBatch + " take at least " + fewest + " batches " + stepMin + " min apart - that needs at least " + need + " hours (got " + hours + ")", need);
		}
		final List<Integer> sizes = sizes(total, maxBatch, random);
		enlarge(sizes, most, maxBatch, random);
		Collections.shuffle(sizes, random);
		final long[] times = times(sizes.size(), startMs, windowMin * MINUTE_MS, stepMin * MINUTE_MS, random);
		final AiDynamic plan = new AiDynamic(total, maxBatch, hours, stepMin, now, startMs);
		for (int i = 0; i < times.length; i++)
		{
			plan.batches.add(new Batch(times[i], sizes.get(i), false));
		}
		plan.nowLeft = now;
		plan.nextRoster = Math.max(0, roster);
		return new Build(plan, null, 0);
	}

	/** @return random batch sizes 1..maxBatch summing to {@code total} (the last one is what is left) */
	static List<Integer> sizes(int total, int maxBatch, Random random)
	{
		final List<Integer> sizes = new ArrayList<>();
		int left = total;
		while (left > 0)
		{
			final int size = Math.min(left, 1 + random.nextInt(maxBatch));
			sizes.add(size);
			left -= size;
		}
		return sizes;
	}

	/**
	 * Dissolves the smallest batch into the others (one bot at a time into a random batch with room, never above maxBatch) while there
	 * are more than {@code most} batches. Needs {@code most >= fewestBatches}: then the others always have room.
	 * @return how many batches were dissolved
	 */
	static int enlarge(List<Integer> sizes, int most, int maxBatch, Random random)
	{
		int dissolved = 0;
		while (sizes.size() > most)
		{
			int smallest = 0;
			for (int i = 1; i < sizes.size(); i++)
			{
				if (sizes.get(i) < sizes.get(smallest))
				{
					smallest = i;
				}
			}
			final int bots = sizes.remove(smallest);
			for (int b = 0; b < bots; b++)
			{
				int i = random.nextInt(sizes.size());
				while (sizes.get(i) >= maxBatch)
				{
					i = (i + 1) % sizes.size();
				}
				sizes.set(i, sizes.get(i) + 1);
			}
			dissolved++;
		}
		return dissolved;
	}

	/** @return {@code count} ascending times in [start, start + window], at least {@code stepMs} apart (needs (count - 1) * step <= window) */
	static long[] times(int count, long startMs, long windowMs, long stepMs, Random random)
	{
		final long free = windowMs - ((count - 1) * stepMs);
		final long[] times = new long[count];
		for (int i = 0; i < count; i++)
		{
			times[i] = Math.min(free, (long) (random.nextDouble() * (free + 1)));
		}
		Arrays.sort(times);
		for (int i = 0; i < count; i++)
		{
			times[i] = startMs + times[i] + (i * stepMs);
		}
		return times;
	}

	// ---------------------------------------------------------------- running the plan

	/**
	 * Catching up after a downtime (and before every run): the batch in work goes on now; a batch whose time passed moves to
	 * "now" (or one step after the start of the last batch, if that is later), each next one at least one step after the one before.
	 * @return {@code true} if a time changed
	 */
	boolean catchUp(long nowMs)
	{
		boolean changed = false;
		long floor = Math.max(nowMs, lastBatchMs > 0 ? lastBatchMs + stepMs() : nowMs);
		for (Batch b : batches)
		{
			if (b.started)
			{
				if (b.due > nowMs)
				{
					b.due = nowMs;
					changed = true;
				}
				continue;
			}
			if (b.due < floor)
			{
				b.due = floor;
				changed = true;
			}
			floor = b.due + stepMs();
		}
		return changed;
	}

	/** @return {@code true} if a bot is to be created now (a bot of "now" is left, or the first batch is due) */
	boolean hasWork(long nowMs)
	{
		return (nowLeft > 0) || (!batches.isEmpty() && (batches.get(0).due <= nowMs));
	}

	/**
	 * Takes the next bot to create: a bot of "now" first, then a bot of the first batch if it is due. Advances the roster counter.
	 * @return the index of AiCareer.ROSTER for the bot, or -1 if nothing is to be created now
	 */
	int takeOne(long nowMs, int rosterSize)
	{
		if (nowLeft > 0)
		{
			nowLeft--;
			return nextIndex(rosterSize);
		}
		if (batches.isEmpty() || (batches.get(0).due > nowMs))
		{
			return -1;
		}
		final Batch b = batches.get(0);
		if (!b.started)
		{
			b.started = true;
			lastBatchMs = nowMs;
		}
		b.size--;
		created++;
		if (b.size <= 0)
		{
			batches.remove(0);
		}
		return nextIndex(rosterSize);
	}

	private int nextIndex(int rosterSize)
	{
		final int index = Math.floorMod(nextRoster, rosterSize);
		nextRoster = (index + 1) % rosterSize;
		return index;
	}

	/** @return {@code true} if every bot of the plan is taken */
	boolean done()
	{
		return (nowLeft <= 0) && batches.isEmpty();
	}

	/** @return bots created so far (now and batches) */
	int createdAll()
	{
		return (now - nowLeft) + created;
	}

	/** @return bots of the plan in all (now + total) */
	int all()
	{
		return now + total;
	}

	/** @return ms: the planned end of the batches (start + hours) */
	long plannedEnd()
	{
		return startMs + (hours * HOUR_MS);
	}

	/** @return ms: the start of the last batch as the plan stands (the last one started if none is left) */
	long endMs()
	{
		return batches.isEmpty() ? lastBatchMs : batches.get(batches.size() - 1).due;
	}

	// ---------------------------------------------------------------- texts (English: no Cyrillic in the NA client's GM chat)

	/** @return one line for the server log */
	String summary()
	{
		return createdAll() + " of " + all() + " bot(s) created (now " + (now - nowLeft) + "/" + now + ", batches " + created + "/" + total + "), " + batches.size() + " batch(es) left, roster index " + nextRoster;
	}

	/** @return the lines of {@code //aibot dynamic status} */
	List<String> statusLines(long nowMs, ZoneId zone)
	{
		final List<String> lines = new ArrayList<>();
		lines.add("Dynamic plan: " + createdAll() + " of " + all() + " bots created (now " + (now - nowLeft) + "/" + now + ", batches " + created + "/" + total + ").");
		lines.add("Plan: " + total + " bots in batches of 1-" + maxBatch + " over " + hours + " h, at least " + stepMin + " min apart, started " + time(startMs, zone) + ".");
		if (batches.isEmpty())
		{
			lines.add("No batch left" + (nowLeft > 0 ? ", " + nowLeft + " bot(s) of now still to come (one every 2 s)." : "."));
			return lines;
		}
		int left = 0;
		for (Batch b : batches)
		{
			left += b.size;
		}
		final Batch next = batches.get(0);
		lines.add("Next: " + next.size + " bot(s) " + (next.due <= nowMs ? "now" : "in " + span(next.due - nowMs)) + " (" + time(next.due, zone) + "); " + batches.size() + " batch(es) left, " + left + " bot(s)" + (nowLeft > 0 ? "; first " + nowLeft + " bot(s) of now" : "") + ".");
		final long end = endMs();
		final long planned = plannedEnd();
		lines.add("Last batch " + time(end, zone) + ", planned end " + time(planned, zone) + (end > planned ? " - " + span(end - planned) + " past it (caught up after a downtime)." : "."));
		return lines;
	}

	/** @return the GM's line after {@code //aibot dynamic stop} */
	String stopText()
	{
		return "Dynamic plan stopped: " + createdAll() + " of " + all() + " bot(s) created, " + (all() - createdAll()) + " will not be; the plan file is removed.";
	}

	/** @return the GM's line after a new plan is made */
	String startText(ZoneId zone)
	{
		final String first = batches.isEmpty() ? "" : "; first batch " + time(batches.get(0).due, zone);
		return "Dynamic plan: " + now + " bot(s) now (one every 2 s), then " + total + " in " + batches.size() + " batch(es) of 1-" + maxBatch + " over " + hours + " h, at least " + stepMin + " min apart" + first + ". //aibot dynamic status | stop";
	}

	static String time(long ms, ZoneId zone)
	{
		return TIME.format(Instant.ofEpochMilli(ms).atZone(zone));
	}

	static String span(long ms)
	{
		final long minutes = (ms + MINUTE_MS - 1) / MINUTE_MS;
		return minutes >= 60 ? (minutes / 60) + " h " + (minutes % 60) + " min" : minutes + " min";
	}

	// ---------------------------------------------------------------- the file

	/** @return the JSON root of the plan file */
	Map<String, Object> toJson()
	{
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("format", (double) FORMAT);
		root.put("comment", "//aibot dynamic (owner quiz 14.12 evening): the running plan of new bots - the command, its start, the batches left (due ms, size, started), created / nowLeft, the next index of the 31 callings. Written by the server; removed when the plan is done or stopped.");
		root.put("total", (double) total);
		root.put("maxBatch", (double) maxBatch);
		root.put("hours", (double) hours);
		root.put("stepMin", (double) stepMin);
		root.put("now", (double) now);
		root.put("startMs", (double) startMs);
		root.put("created", (double) created);
		root.put("nowLeft", (double) nowLeft);
		root.put("nextRoster", (double) nextRoster);
		root.put("lastBatchMs", (double) lastBatchMs);
		final List<Object> list = new ArrayList<>();
		for (Batch b : batches)
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("due", (double) b.due);
			m.put("size", (double) b.size);
			m.put("started", b.started);
			list.add(m);
		}
		root.put("batches", list);
		return root;
	}

	/**
	 * A plan from the JSON root of the file.
	 * @throws IllegalArgumentException if it is not a plan of format 1 or does not add up
	 */
	static AiDynamic fromJson(Object root)
	{
		if (!(root instanceof Map<?, ?>))
		{
			throw new IllegalArgumentException("not a JSON object");
		}
		final Object format = AiData.get(root, "format");
		if (!(format instanceof Double d) || (d.doubleValue() != FORMAT))
		{
			throw new IllegalArgumentException("format " + format + ", this build reads only " + FORMAT);
		}
		final AiDynamic plan = new AiDynamic((int) whole(root, "total"), (int) whole(root, "maxBatch"), (int) whole(root, "hours"), (int) whole(root, "stepMin"), (int) whole(root, "now"), whole(root, "startMs"));
		final String wrong = checkArgs(plan.total, plan.maxBatch, plan.hours, plan.stepMin, plan.now);
		if (wrong != null)
		{
			throw new IllegalArgumentException(wrong);
		}
		plan.created = (int) whole(root, "created");
		plan.nowLeft = (int) whole(root, "nowLeft");
		plan.nextRoster = (int) whole(root, "nextRoster");
		plan.lastBatchMs = whole(root, "lastBatchMs");
		if ((plan.startMs <= 0) || (plan.created < 0) || (plan.created > plan.total) || (plan.nowLeft < 0) || (plan.nowLeft > plan.now) || (plan.nextRoster < 0) || (plan.lastBatchMs < 0))
		{
			throw new IllegalArgumentException("a counter out of range");
		}
		if (!(AiData.get(root, "batches") instanceof List<?> list))
		{
			throw new IllegalArgumentException("no batches list");
		}
		int left = 0;
		for (Object o : list)
		{
			final int size = (int) whole(o, "size");
			if ((size < 1) || (size > plan.maxBatch))
			{
				throw new IllegalArgumentException("a batch of " + size + " bots");
			}
			plan.batches.add(new Batch(whole(o, "due"), size, AiData.getBoolean(o, "started", false)));
			left += size;
		}
		if ((left + plan.created) != plan.total)
		{
			throw new IllegalArgumentException("batches left " + left + " + created " + plan.created + " is not the total " + plan.total);
		}
		plan.batches.sort(Comparator.comparingLong(b -> b.due));
		for (int i = 1; i < plan.batches.size(); i++)
		{
			if (plan.batches.get(i).started)
			{
				throw new IllegalArgumentException("a started batch is not the first one");
			}
		}
		return plan;
	}

	/** @return the whole number {@code key} of a JSON object @throws IllegalArgumentException if it is missing or not whole */
	private static long whole(Object o, String key)
	{
		if (!(AiData.get(o, key) instanceof Double d) || (d.doubleValue() != Math.rint(d.doubleValue())) || Double.isInfinite(d.doubleValue()))
		{
			throw new IllegalArgumentException("no whole number '" + key + "'");
		}
		return d.longValue();
	}

	/** @return the name a broken plan file is kept under */
	static Path badFile(Path file)
	{
		return file.resolveSibling(file.getFileName() + ".bad");
	}

	/**
	 * The plan of the file, caught up to {@code nowMs}; {@code null} if there is no file or it is broken / of another format (then a
	 * warning, and the file is renamed to {@link #badFile} - a new plan never overwrites it silently).
	 */
	static AiDynamic load(Path file, long nowMs)
	{
		if (!Files.exists(file))
		{
			return null;
		}
		final AiDynamic plan;
		try
		{
			plan = fromJson(AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8)));
		}
		catch (Exception e)
		{
			final Path bad = badFile(file);
			String kept;
			try
			{
				Files.move(file, bad, StandardCopyOption.REPLACE_EXISTING);
				kept = "renamed to " + bad.getFileName();
			}
			catch (Exception m)
			{
				kept = "could not be renamed (" + m.getMessage() + ") - it stays";
			}
			LOGGER.warning("AiDynamic: " + file.toAbsolutePath() + " is not a dynamic plan of format " + FORMAT + " (" + e.getMessage() + ") - no plan; the file " + kept + ".");
			return null;
		}
		plan.catchUp(nowMs);
		return plan;
	}

	/** Writes the plan through a temporary file; a failure is logged at most once a minute. @return {@code true} if written */
	boolean save(Path file)
	{
		try
		{
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, AiLlm.toJsonText(toJson()), StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			return true;
		}
		catch (Exception e)
		{
			final long time = System.currentTimeMillis();
			if ((time - _warned) >= MINUTE_MS)
			{
				_warned = time;
				LOGGER.warning("AiDynamic: cannot write " + file.toAbsolutePath() + ": " + e.getMessage());
			}
			return false;
		}
	}

	/** Removes the plan file (done or stopped). @return {@code true} if there is no file afterwards */
	static boolean remove(Path file)
	{
		try
		{
			Files.deleteIfExists(file);
			return true;
		}
		catch (Exception e)
		{
			LOGGER.warning("AiDynamic: cannot remove " + file.toAbsolutePath() + ": " + e.getMessage());
			return false;
		}
	}
}
