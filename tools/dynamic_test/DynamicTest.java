package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;

/**
 * Owner quiz 14.12 evening harness: {@code //aibot dynamic <total> <max per batch> <hours> <min step minutes> [now]} - new bots over time
 * by a plan that survives a restart. Checks the pure plan {@link AiDynamic} on its own clock: the batch sizes and their sum, the gaps of
 * at least one step, everything inside the window, the same plan from the same seed, the refusal with the hours needed, the path of
 * dissolving batches, the catch-up after a downtime, the round of the 31 callings going on between batches and after a "restart" (a new
 * plan from the file; since ADR-0108 the round only decides between equal shares - the shares are checked by tools\class_mix_test), the file (write / read / broken / other format), stop; and by the source text of AiBotManager: the case, the
 * usage, the help line, the tick and the load at the start (with spoiled copies that must fail). No game, no database, no KB.
 * <p>
 * Run: {@code tools\dynamic_test\run.ps1} (compiles the module with JDK 27 against server\libs). Argument: the project folder.
 */
public class DynamicTest
{
	static int ok;
	static int bad;

	static final long T0 = 1_800_000_000_000L; // a real-looking epoch value
	static final int ROSTER = 31; // AiCareer.ROSTER.length (checked by the source text below)
	static final ZoneId UTC = ZoneOffset.UTC;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("FAIL " + what);
		}
	}

	public static void main(String[] args)
	{
		try
		{
			run(Path.of(args.length > 0 ? args[0] : "."));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			bad++;
		}
		if (bad == 0)
		{
			System.out.println("DYNAMIC TEST ALL OK (" + ok + ")");
			System.exit(0);
		}
		System.out.println("DYNAMIC TEST FAILED: " + bad + " of " + (ok + bad));
		System.exit(1);
	}

	static void run(Path project) throws Exception
	{
		args();
		example();
		determinism();
		sweep();
		refusal();
		enlarge();
		taking();
		restart();
		catchUp();
		file();
		texts();
		wiring(project);
	}

	// ---------------------------------------------------------------- helpers

	/** @return null if the plan keeps its invariants (sizes, sum, sorted, gaps >= step, inside [from, to]), else what is wrong */
	static String invalid(AiDynamic p, long from, long to)
	{
		int sum = p.created;
		long prev = Long.MIN_VALUE;
		for (AiDynamic.Batch b : p.batches)
		{
			if ((b.size < 1) || (b.size > p.maxBatch))
			{
				return "batch of " + b.size;
			}
			sum += b.size;
			if ((b.due < from) || (b.due > to))
			{
				return "batch at " + b.due + " outside [" + from + ", " + to + "]";
			}
			if ((prev != Long.MIN_VALUE) && ((b.due - prev) < p.stepMs()))
			{
				return "gap " + (b.due - prev) + " ms < step " + p.stepMs();
			}
			prev = b.due;
		}
		if (sum != p.total)
		{
			return "sum " + sum + " != total " + p.total;
		}
		return null;
	}

	static String text(AiDynamic p)
	{
		return AiLlm.toJsonText(p.toJson());
	}

	static AiDynamic plan(int total, int maxBatch, int hours, int stepMin, int now, long seed)
	{
		return AiDynamic.build(total, maxBatch, hours, stepMin, now, T0, 0, new Random(seed)).plan();
	}

	// ---------------------------------------------------------------- the numbers of the command

	static void args()
	{
		check(AiDynamic.checkArgs(400, 12, 48, 15, 62) == null, "400 12 48 15 62 is in range");
		check(AiDynamic.checkArgs(1, 1, 1, 1, 0) == null, "1 1 1 1 0 is in range");
		check(AiDynamic.checkArgs(2000, 100, 720, 1440, 2000) == null, "the upper limits are in range");
		check(AiDynamic.checkArgs(0, 12, 48, 15, 0) != null, "total 0 refused");
		check(AiDynamic.checkArgs(2001, 12, 48, 15, 0) != null, "total 2001 refused");
		check(AiDynamic.checkArgs(400, 0, 48, 15, 0) != null, "max batch 0 refused");
		check(AiDynamic.checkArgs(400, 101, 48, 15, 0) != null, "max batch 101 refused");
		check(AiDynamic.checkArgs(400, 12, 0, 15, 0) != null, "hours 0 refused");
		check(AiDynamic.checkArgs(400, 12, 721, 15, 0) != null, "hours 721 refused");
		check(AiDynamic.checkArgs(400, 12, 48, 0, 0) != null, "step 0 refused");
		check(AiDynamic.checkArgs(400, 12, 48, 1441, 0) != null, "step 1441 refused");
		check(AiDynamic.checkArgs(400, 12, 48, 15, -1) != null, "now -1 refused");
		check(AiDynamic.checkArgs(400, 12, 48, 15, 2001) != null, "now 2001 refused");
		final AiDynamic.Build b = AiDynamic.build(0, 12, 48, 15, 0, T0, 0, new Random(1));
		check((b.plan() == null) && (b.refusal() != null) && (b.minHours() == 0), "build refuses numbers out of range (minHours 0)");
	}

	// ---------------------------------------------------------------- the owner's example

	static void example()
	{
		final AiDynamic p = plan(400, 12, 48, 15, 62, 1);
		check(p != null, "400 12 48 15 62 makes a plan");
		check(p.all() == 462, "now is on top of the total: 462 in all (" + p.all() + ")");
		check((p.nowLeft == 62) && (p.created == 0) && (p.nextRoster == 0) && (p.lastBatchMs == 0), "a new plan: 62 of now left, nothing created, roster from 0");
		final String why = invalid(p, T0, T0 + (48 * AiDynamic.HOUR_MS));
		check(why == null, "example: sizes 1-12, sum 400, gaps >= 15 min, all within 48 h" + (why == null ? "" : " - " + why));
		check(p.batches.size() >= 34, "example: at least ceil(400 / 12) = 34 batches (" + p.batches.size() + ")");
		check(p.batches.size() <= AiDynamic.mostBatches(48, 15), "example: not more batches than fit (" + p.batches.size() + " <= " + AiDynamic.mostBatches(48, 15) + ")");
		boolean notAllFull = false;
		for (AiDynamic.Batch b : p.batches)
		{
			notAllFull |= b.size < 12;
		}
		check(notAllFull, "example: the sizes are random, not all 12");
		check(!p.batches.get(0).started, "a new batch is not started");
	}

	static void determinism()
	{
		final String a = text(plan(400, 12, 48, 15, 62, 7));
		final String b = text(plan(400, 12, 48, 15, 62, 7));
		final String c = text(plan(400, 12, 48, 15, 62, 8));
		check(a.equals(b), "the same seed makes the same plan");
		check(!a.equals(c), "another seed makes another plan");
	}

	static void sweep()
	{
		final Random r = new Random(42);
		int plans = 0;
		int refusals = 0;
		String first = null;
		for (int i = 0; i < 400; i++)
		{
			final int total = 1 + r.nextInt(AiDynamic.MAX_TOTAL);
			final int maxBatch = 1 + r.nextInt(r.nextBoolean() ? 12 : AiDynamic.MAX_BATCH);
			final int hours = 1 + r.nextInt(r.nextBoolean() ? 48 : AiDynamic.MAX_HOURS);
			final int step = 1 + r.nextInt(r.nextBoolean() ? 60 : AiDynamic.MAX_STEP_MIN);
			final AiDynamic.Build b = AiDynamic.build(total, maxBatch, hours, step, 0, T0, 0, new Random(i));
			if (b.plan() == null)
			{
				refusals++;
				final boolean right = (AiDynamic.fewestBatches(total, maxBatch) > AiDynamic.mostBatches(hours, step)) && (b.minHours() > hours);
				final boolean fits = (b.minHours() > AiDynamic.MAX_HOURS) || (AiDynamic.build(total, maxBatch, b.minHours(), step, 0, T0, 0, new Random(i)).plan() != null);
				final boolean tight = (b.minHours() <= 1) || (AiDynamic.build(total, maxBatch, b.minHours() - 1, step, 0, T0, 0, new Random(i)).plan() == null);
				if ((first == null) && !(right && fits && tight))
				{
					first = total + " " + maxBatch + " " + hours + " " + step + ": refusal minHours " + b.minHours();
				}
				continue;
			}
			plans++;
			final String why = invalid(b.plan(), T0, T0 + (hours * AiDynamic.HOUR_MS));
			if ((first == null) && (why != null))
			{
				first = total + " " + maxBatch + " " + hours + " " + step + ": " + why;
			}
		}
		check(first == null, "400 random commands: every plan keeps the invariants, every refusal is right and its minHours is the least that fits" + (first == null ? "" : " - " + first));
		check((plans > 50) && (refusals > 20), "the sweep met both plans and refusals (" + plans + " / " + refusals + ")");
	}

	static void refusal()
	{
		final AiDynamic.Build b = AiDynamic.build(400, 12, 1, 15, 0, T0, 0, new Random(1));
		check(b.plan() == null, "400 in batches of 12 do not fit 1 h with a 15 min step");
		check(b.minHours() == 9, "...they need 9 h: 34 batches, 33 gaps of 15 min = 495 min (" + b.minHours() + ")");
		check((b.refusal() != null) && b.refusal().contains("9 hours"), "...and the refusal says so: " + b.refusal());
		check(AiDynamic.build(400, 12, 8, 15, 0, T0, 0, new Random(1)).plan() == null, "8 h is refused");
		final AiDynamic p = AiDynamic.build(400, 12, 9, 15, 0, T0, 0, new Random(1)).plan();
		check((p != null) && (p.batches.size() <= 37) && (invalid(p, T0, T0 + (9 * AiDynamic.HOUR_MS)) == null), "9 h fits: at most 37 batches, the invariants hold");
		final AiDynamic.Build one = AiDynamic.build(15, 10, 1, 120, 0, T0, 0, new Random(1));
		check((one.plan() == null) && (one.minHours() == 2), "15 in batches of 10 with a 2 h step need 2 h (" + one.minHours() + ")");
		final AiDynamic single = plan(5, 10, 1, 120, 0, 1);
		check((single != null) && (single.batches.size() == 1) && (single.batches.get(0).size == 5) && (invalid(single, T0, T0 + AiDynamic.HOUR_MS) == null), "a step longer than the window: one batch of 5 inside the hour");
	}

	static void enlarge()
	{
		List<Integer> sizes = null;
		Random r = null;
		for (int seed = 0; seed < 100; seed++)
		{
			r = new Random(seed);
			sizes = AiDynamic.sizes(100, 10, r);
			if (sizes.size() > 13)
			{
				break;
			}
		}
		final int before = sizes.size();
		check(before > 13, "random sizes of 100 by 1-10 need more than 13 batches (" + before + ")");
		final int dissolved = AiDynamic.enlarge(sizes, 13, 10, r);
		int sum = 0;
		int max = 0;
		for (int s : sizes)
		{
			sum += s;
			max = Math.max(max, s);
		}
		check((dissolved == (before - 13)) && (sizes.size() == 13), "enlarge dissolves batches down to 13 (" + dissolved + " dissolved, " + sizes.size() + " left)");
		check((sum == 100) && (max <= 10), "enlarge keeps the sum 100 and no batch above 10 (sum " + sum + ", max " + max + ")");
		final AiDynamic p = plan(100, 10, 2, 10, 0, 3);
		check((p != null) && (p.batches.size() <= 13) && (invalid(p, T0, T0 + (2 * AiDynamic.HOUR_MS)) == null), "100 by 10 in 2 h with a 10 min step: at most 13 batches, invariants hold");
		final AiDynamic full = plan(120, 12, 3, 20, 0, 5);
		boolean allFull = full.batches.size() == 10;
		for (int i = 0; i < full.batches.size(); i++)
		{
			allFull &= (full.batches.get(i).size == 12) && (full.batches.get(i).due == (T0 + (i * 20 * AiDynamic.MINUTE_MS)));
		}
		check(allFull, "an exact fit (120 by 12, 3 h, 20 min): 10 full batches exactly 20 min apart from the start");
	}

	// ---------------------------------------------------------------- taking bots

	static void taking()
	{
		final AiDynamic p = plan(10, 3, 1, 10, 3, 5);
		check((p.takeOne(T0 - 1, ROSTER) == 0) && (p.takeOne(T0 - 1, ROSTER) == 1) && (p.takeOne(T0 - 1, ROSTER) == 2), "the bots of now come first, whatever the time: roster 0, 1, 2");
		check((p.takeOne(T0 - 1, ROSTER) == -1) && !p.hasWork(T0 - 1), "then nothing before the first batch is due");
		final AiDynamic.Batch first = p.batches.get(0);
		final long due = first.due;
		final int size = first.size;
		final List<Integer> got = new ArrayList<>();
		for (int i = 0; i < size; i++)
		{
			got.add(p.takeOne(due, ROSTER));
		}
		boolean seq = true;
		for (int i = 0; i < size; i++)
		{
			seq &= got.get(i) == (3 + i);
		}
		check(seq, "the first batch goes on with the round: " + got);
		check(p.lastBatchMs == due, "the start of the batch is remembered");
		check((p.takeOne(due, ROSTER) == -1) && (p.created == size), "after the batch nothing until the next one is due");
		// The whole plan on its clock: every index of the round, in order, no bot lost.
		final AiDynamic q = plan(40, 4, 3, 10, 5, 9);
		final List<Integer> all = new ArrayList<>();
		long clock = T0 - 1;
		for (int guard = 0; (guard < 10_000) && !q.done(); guard++)
		{
			final int i = q.takeOne(clock, ROSTER);
			if (i >= 0)
			{
				all.add(i);
			}
			else
			{
				clock += AiDynamic.MINUTE_MS;
			}
		}
		boolean round = all.size() == 45;
		for (int i = 0; round && (i < all.size()); i++)
		{
			round = all.get(i) == (i % ROSTER);
		}
		check(round, "40 + 5 bots: 45 indexes 0..30, 0..13 in order (" + all.size() + ")");
		check(q.done() && (q.takeOne(clock + AiDynamic.HOUR_MS, ROSTER) == -1) && (q.createdAll() == 45), "a done plan gives nothing more");
	}

	// ---------------------------------------------------------------- restart

	static void restart() throws Exception
	{
		final Path dir = Files.createDirectories(Path.of("restart"));
		final Path file = dir.resolve("dynamic.json");
		final AiDynamic p = plan(400, 12, 48, 15, 62, 11);
		int taken = 0;
		while (p.nowLeft > 0)
		{
			p.takeOne(T0, ROSTER);
			taken++;
		}
		final int twoBatches = p.total - totalLeftAfter(p, 2);
		while (p.created < twoBatches)
		{
			p.takeOne(p.batches.get(0).due, ROSTER);
			taken++;
		}
		check(p.save(file), "the plan is written");
		check(!Files.exists(dir.resolve("dynamic.json.tmp")), "no temporary file is left");
		final long nextDue = p.batches.get(0).due;
		final AiDynamic q = AiDynamic.load(file, nextDue - 1);
		check(q != null, "a new plan from the file (a restart)");
		check(text(p).equals(text(q)), "no downtime: the plan read is the plan written");
		check(q.nextRoster == (taken % ROSTER), "the round goes on after the restart (" + q.nextRoster + " = " + taken + " mod 31)");
		check(q.takeOne(nextDue, ROSTER) == (taken % ROSTER), "the next bot after the restart takes the next calling");
		check((twoBatches > 0) && (q.created == (twoBatches + 1)) && (q.nowLeft == 0), "the now bots and two batches (" + twoBatches + " bots) before the restart, one bot after it");
		// A restart in the middle of a batch: the rest goes on at once, not one step later.
		AiDynamic m = plan(60, 6, 6, 15, 0, 13);
		while (m.batches.get(0).size < 3)
		{
			m.takeOne(m.batches.get(0).due, ROSTER);
			if (m.batches.isEmpty())
			{
				break;
			}
		}
		final long mid = m.batches.get(0).due;
		m.takeOne(mid, ROSTER);
		m.takeOne(mid, ROSTER);
		final int left = m.batches.get(0).size;
		final int index = m.nextRoster;
		check(m.batches.get(0).started && m.save(file), "a batch is half done when the server stops");
		final long back = mid + (30 * AiDynamic.MINUTE_MS);
		m = AiDynamic.load(file, back);
		check((m != null) && m.batches.get(0).started && (m.batches.get(0).size == left) && m.hasWork(back), "after the restart the started batch goes on at once (" + left + " left)");
		check((m.takeOne(back, ROSTER) == index), "...with the next calling of the round");
		check((m.batches.size() < 2) || ((m.batches.get(1).due - mid) >= m.stepMs()), "the batch after it stays one step after the start of the started one");
	}

	/** @return bots left after the first {@code n} batches */
	static int totalLeftAfter(AiDynamic p, int n)
	{
		int left = 0;
		for (int i = n; i < p.batches.size(); i++)
		{
			left += p.batches.get(i).size;
		}
		return left;
	}

	// ---------------------------------------------------------------- catch-up

	static void catchUp()
	{
		final AiDynamic p = plan(400, 12, 48, 15, 0, 17);
		final long downUntil = T0 + (24 * AiDynamic.HOUR_MS);
		int overdue = 0;
		for (AiDynamic.Batch b : p.batches)
		{
			overdue += b.due < downUntil ? 1 : 0;
		}
		final long oldEnd = p.endMs();
		final boolean changed = p.catchUp(downUntil);
		check(changed && (overdue > 3), "a downtime of 24 h: " + overdue + " batches were due - their times change");
		boolean steps = true;
		for (int i = 0; i < overdue; i++)
		{
			steps &= p.batches.get(i).due == (downUntil + (i * p.stepMs()));
		}
		check(steps, "the overdue batches come now, now + 15 min, now + 30 min ... (not all at once)");
		final String why = invalid(p, downUntil, Long.MAX_VALUE);
		check(why == null, "after the catch-up: sum 400, gaps >= 15 min, nothing before now" + (why == null ? "" : " - " + why));
		check(p.endMs() >= oldEnd, "the plan ends not earlier than before");
		final List<String> lines = p.statusLines(downUntil, UTC);
		final boolean late = p.endMs() > p.plannedEnd();
		check(!late || lines.get(lines.size() - 1).contains("past it"), "the status tells when the plan runs past its planned end: " + lines.get(lines.size() - 1));
		check(!p.catchUp(downUntil), "a second catch-up at the same time changes nothing");
		// A downtime of 47 h: the caught-up batches run past the planned end, and the status says by how much.
		final AiDynamic longDown = plan(400, 12, 48, 15, 0, 17);
		final long back = T0 + (47 * AiDynamic.HOUR_MS);
		longDown.catchUp(back);
		final List<String> longLines = longDown.statusLines(back, UTC);
		check((longDown.endMs() > longDown.plannedEnd()) && longLines.get(3).contains("past it") && (invalid(longDown, back, Long.MAX_VALUE) == null), "a downtime of 47 h: the plan runs past its end and the status says so: " + longLines.get(3));
		// One step after the start of the last batch, even if "now" is earlier.
		final AiDynamic s = new AiDynamic(5, 5, 1, 15, 0, T0);
		s.batches.add(new AiDynamic.Batch(T0 + (5 * AiDynamic.MINUTE_MS), 5, false));
		s.lastBatchMs = T0;
		s.catchUp(T0 + (10 * AiDynamic.MINUTE_MS));
		check(s.batches.get(0).due == (T0 + (15 * AiDynamic.MINUTE_MS)), "an overdue batch waits one step after the start of the last batch");
		final AiDynamic fresh = plan(100, 10, 24, 15, 0, 19);
		final String before = text(fresh);
		check(!fresh.catchUp(T0) && before.equals(text(fresh)), "no downtime: the catch-up changes nothing");
	}

	// ---------------------------------------------------------------- the file

	static void file() throws Exception
	{
		final Path dir = Files.createDirectories(Path.of("file"));
		final Path file = dir.resolve("dynamic.json");
		final Path badFile = dir.resolve("dynamic.json.bad");
		check(AiDynamic.load(file, T0) == null, "no file - no plan");
		check(!Files.exists(badFile), "no file - no .bad");
		final AiDynamic p = plan(50, 5, 10, 20, 7, 23);
		p.takeOne(T0, ROSTER);
		check(p.save(file), "the plan is written");
		final Object root = AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8));
		check(AiData.getInt(root, "format") == 1, "the file has \"format\": 1");
		check((AiData.getInt(root, "total") == 50) && (AiData.getInt(root, "maxBatch") == 5) && (AiData.getInt(root, "hours") == 10) && (AiData.getInt(root, "stepMin") == 20) && (AiData.getInt(root, "now") == 7), "the file keeps the command");
		check(((long) AiData.getDouble(root, "startMs")) == T0, "the file keeps the start time exactly");
		check((AiData.getInt(root, "nowLeft") == 6) && (AiData.getInt(root, "nextRoster") == 1) && (AiData.getInt(root, "created") == 0), "the file keeps nowLeft, created and the roster index");
		check(AiData.getList(root, "batches").size() == p.batches.size(), "the file keeps every batch left");
		final AiDynamic q = AiDynamic.load(file, T0);
		check((q != null) && text(p).equals(text(q)), "read back as written");
		// Broken files: a warning, no plan, the file renamed to .bad.
		broken(file, badFile, "this is not json", "not JSON");
		broken(file, badFile, text(p).replace("\"format\":1", "\"format\":2"), "format 2");
		broken(file, badFile, text(p).replace("\"total\":50", "\"total\":51"), "batches + created not the total");
		broken(file, badFile, text(p).replace("\"maxBatch\":5", "\"maxBatch\":0"), "max batch out of range");
		final AiDynamic two = plan(50, 5, 10, 20, 0, 23);
		two.batches.get(1).started = true;
		broken(file, badFile, text(two), "a started batch that is not the first");
		// Stop: the file is removed.
		check(p.save(file) && AiDynamic.remove(file) && !Files.exists(file), "stop removes the file");
		check(AiDynamic.remove(file), "removing a missing file is fine");
		check(p.stopText().contains("1 of 57") && p.stopText().contains("56 will not be"), "the stop line counts created and not created: " + p.stopText());
	}

	static void broken(Path file, Path badFile, String content, String what) throws Exception
	{
		Files.deleteIfExists(badFile);
		Files.writeString(file, content, StandardCharsets.UTF_8);
		final AiDynamic p = AiDynamic.load(file, T0);
		check((p == null) && !Files.exists(file) && Files.exists(badFile) && Files.readString(badFile, StandardCharsets.UTF_8).equals(content), "broken file (" + what + "): no plan, kept as dynamic.json.bad, not overwritten");
	}

	// ---------------------------------------------------------------- texts

	static void texts()
	{
		final AiDynamic p = plan(400, 12, 48, 15, 62, 29);
		for (int i = 0; i < 70; i++)
		{
			p.takeOne(p.batches.get(0).due, ROSTER);
		}
		final List<String> lines = p.statusLines(T0, UTC);
		boolean ascii = true;
		for (String line : lines)
		{
			for (char c : line.toCharArray())
			{
				ascii &= c < 128;
			}
		}
		final List<String> all = new ArrayList<>(lines);
		all.add(p.startText(UTC));
		all.add(p.stopText());
		all.add(p.summary());
		for (String line : all)
		{
			for (char c : line.toCharArray())
			{
				ascii &= c < 128;
			}
			System.out.println("     " + line);
		}
		check(ascii, "status, start, stop and log lines are English ASCII (no Cyrillic in the GM chat)");
		check(lines.get(0).contains("70 of 462") && lines.get(0).contains("now 62/62") && lines.get(0).contains("batches 8/400"), "the status counts created of all: " + lines.get(0));
		check(lines.size() == 4 && lines.get(2).startsWith("Next: "), "the status tells the next batch");
		check(AiDynamic.span(90 * AiDynamic.MINUTE_MS).equals("1 h 30 min") && AiDynamic.span(AiDynamic.MINUTE_MS).equals("1 min"), "spans read as h / min");
		check(AiDynamic.time(T0, UTC).equals("2027-01-15 08:00"), "times read as yyyy-MM-dd HH:mm (" + AiDynamic.time(T0, UTC) + ")");
	}

	// ---------------------------------------------------------------- the wiring by the source text

	static String read(Path project, String file) throws Exception
	{
		return new String(Files.readAllBytes(project.resolve("src").resolve("aibots").resolve(file)), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** @return the body of the method that starts with {@code signature} up to the first line "\t}" after it, or "" */
	static String method(String src, String signature)
	{
		final int start = src.indexOf(signature);
		if (start < 0)
		{
			return "";
		}
		final int end = src.indexOf("\n\t}\n", start);
		return end < 0 ? "" : src.substring(start, end);
	}

	/** @return the names of the wiring checks that fail on these sources */
	static List<String> wiringFails(String mgr, String dyn, String career)
	{
		final List<String> fails = new ArrayList<>();
		if (!mgr.contains("case \"dynamic\":"))
		{
			fails.add("case");
		}
		if (!mgr.contains("\"Usage: //aibot dynamic <total> <max per batch> <hours> <min step minutes> [now]\""))
		{
			fails.add("usage");
		}
		if (!Pattern.compile("gm\\.sendMessage\\(\"//aibot - [^\"]*dynamic <total> <max per batch> <hours> <min step minutes> \\[now\\] \\| dynamic status \\| dynamic stop\"\\);").matcher(mgr).find())
		{
			fails.add("help");
		}
		if (!mgr.contains("\t * //aibot dynamic &lt;total&gt;"))
		{
			fails.add("list");
		}
		final String init = method(mgr, "public synchronized void init()");
		if (!init.contains("\t\tdynamicLoad();"))
		{
			fails.add("load");
		}
		if (!Pattern.compile("ThreadPool\\.scheduleAtFixedRate\\(\\(\\) ->\\s*\\{\\s*try\\s*\\{\\s*dynamicTick\\(\\);[^}]*\\}\\s*catch \\(Exception e\\)\\s*\\{[^}]*\\}\\s*\\}, \\d[\\d_]*, DYNAMIC_TICK_MS\\);").matcher(init).find())
		{
			fails.add("tick");
		}
		if (!Pattern.compile("DYNAMIC_TICK_MS = (30|40|45|50|60)_000;").matcher(mgr).find() || !mgr.contains("DYNAMIC_GAP_MS = 2000;"))
		{
			fails.add("periods");
		}
		if (!method(mgr, "private void dynamicLoad()").contains("AiDynamic.load(AiDynamic.FILE, System.currentTimeMillis())"))
		{
			fails.add("loadFile");
		}
		final String step = method(mgr, "private void dynamicStep(AiDynamic plan)");
		if (!step.contains("plan.takeOne(System.currentTimeMillis(), AiCareer.ROSTER.length)") || !step.contains("newBotByMix(index);") || step.contains("newBotOf(") || !step.contains("plan.save(AiDynamic.FILE);") || !step.contains("AiDynamic.remove(AiDynamic.FILE);") || !step.contains("DYNAMIC_GAP_MS"))
		{
			fails.add("step");
		}
		// ADR-0108 (owner quiz 24.12): the calling is by the shares of life.ini Mix*, the round of the plan only decides between equal ones.
		if (!method(mgr, "private void newBotByMix(int index)").contains("newBotOf(AiClassMix.next(callings(), AiClassMix.shares(AiLife.classMix()), index), 0, null);"))
		{
			fails.add("mix");
		}
		final String cmd = method(mgr, "private boolean dynamicCommand(List<String> words, Player gm)");
		if (!cmd.contains("stop it first") || !cmd.contains("first.equals(\"status\")") || !cmd.contains("first.equals(\"stop\")") || !cmd.contains("AiDynamic.checkArgs(") || !cmd.contains("AiDynamic.remove(AiDynamic.FILE);"))
		{
			fails.add("command");
		}
		if (!dyn.contains("static final Path FILE = Path.of(\"data\", \"aibots\", \"dynamic.json\");") || !dyn.contains("static final int FORMAT = 1;"))
		{
			fails.add("file");
		}
		final String noPackage = dyn.replace("package org.l2jmobius.gameserver.aibots;", "");
		if (noPackage.contains("org.l2jmobius.") || (noPackage.split("System\\.currentTimeMillis\\(\\)", -1).length != 2))
		{
			fails.add("pure");
		}
		final java.util.regex.Matcher roster = Pattern.compile("static final int\\[\\] ROSTER =\\s*\\{([^}]*)\\}").matcher(career);
		if (!roster.find() || (roster.group(1).replaceAll("//[^\\n]*", "").split(",").length != ROSTER))
		{
			fails.add("roster31");
		}
		return fails;
	}

	static void wiring(Path project) throws Exception
	{
		final String mgr = read(project, "AiBotManager.java");
		final String dyn = read(project, "AiDynamic.java");
		final String career = read(project, "AiCareer.java");
		final List<String> fails = wiringFails(mgr, dyn, career);
		check(fails.isEmpty(), "the wiring by the source text: case, usage, help line, command list, load and tick in init, step, the calling by the shares, command, file, purity, roster of 31" + (fails.isEmpty() ? "" : " - failed: " + fails));
		spoiled("init without dynamicLoad", wiringFails(mgr.replaceFirst("\n\t\tdynamicLoad\\(\\);[^\n]*", ""), dyn, career), "load");
		spoiled("the case renamed", wiringFails(mgr.replace("case \"dynamic\":", "case \"dynamik\":"), dyn, career), "case");
		spoiled("the tick calls another method", wiringFails(mgr.replace("dynamicTick(); // Owner", "greetTick(); // Owner"), dyn, career), "tick");
		spoiled("AiDynamic imports the core", wiringFails(mgr, dyn.replace("import java.nio.charset.StandardCharsets;", "import org.l2jmobius.commons.threads.ThreadPool;\nimport java.nio.charset.StandardCharsets;"), career), "pure");
		spoiled("the step takes the calling by the round again (before ADR-0108)", wiringFails(mgr.replace("newBotByMix(index);", "newBotOf(AiCareer.ROSTER[index], 0, null);"), dyn, career), "step");
		spoiled("the bot of the step forgets the round of the plan", wiringFails(mgr.replace("AiClassMix.shares(AiLife.classMix()), index), 0, null);", "AiClassMix.shares(AiLife.classMix()), 0), 0, null);"), dyn, career), "mix");
		spoiled("the help line lost dynamic", wiringFails(mgr.replace("| dynamic status | dynamic stop\");", "\");"), dyn, career), "help");
	}

	static void spoiled(String what, List<String> fails, String want)
	{
		check(fails.contains(want), "spoiled copy (" + what + ") is caught by the check '" + want + "' " + fails);
	}
}
