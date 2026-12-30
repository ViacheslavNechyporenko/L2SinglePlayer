/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0059 (plan 12.12e, iteration 2, owner quiz 13.12): the quest lab's matrix - the queue, batches of 10, the 40 minute clock, the verdicts
 * and their codes, the cast of a test character, data\aibots\questlab.json and the report. Logic: no Mobius core call here - the clock is a
 * parameter, the body (AiQuestLab) does what the actions say and reports back; the class data come through AiQuestLab's helpers.
 * The facade of its family: the cast lives in AiQuestLabCast, the file and the texts in AiQuestLabFile - outside the family only
 * AiQuestLabRun.* is called.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.logging.Logger;

/**
 * ADR-0059: the quest lab's run.
 * <ul>
 * <li><b>Queue and batch</b>: the quests wait in a queue; at most {@value #BATCH} are active at once, one test bot each ({@link #due} gives
 * the body a CREATE action, the body answers {@link #created}).</li>
 * <li><b>Verdicts</b>: the bot's quest events (AiQuestLog's sink, {@link #on}): DONE - PASS; DROPPED / REFUSED - FAIL with the event's code
 * (a refusal without a code - {@code NPC_REFUSED}); {@value #LIMIT_MIN} minutes (a quest asked for by its number - the plan's estimate x {@value #LIMIT_BY_PLAN}, {@link #limitMs}) - FAIL {@code TIMEOUT} with the last step and the bot's place
 * ({@link #observe}); an exception while creating - FAIL {@code EXCEPTION}; no cast - FAIL {@code CAST}; a quest not in the plan - SKIP
 * {@code NOT_IN_PLAN}; {@code end} by the GM - SKIP {@code GM}. Deaths are counted, they are no failure. A finished bot gets a REMOVE action until
 * the body says {@link #removed}; a failed removal ({@link #removeFailed}) is tried again every {@value #REMOVE_RETRY_MS} ms.</li>
 * <li><b>File</b> {@code data\aibots\questlab.json}: {@code {"format":1,"run":{"id","started","mode","batch","limitMin"},"queue":[...],
 * "active":[{"bot","quest","since","cond","condSince"}],"remove":["<bot>",...],"results":{"<id>":{"verdict","code","cond","step","x","y","z",
 * "minutes","bot","classId","level","deaths","t"}}}}, written (a temp file moved over) on every change of a quest's status and of the bots to
 * remove. After a restart the active quests go back to the front of the queue and their bots join the bots to remove ({@code remove}; a file
 * without the key - none), which stay lab bots until their removal is confirmed. A broken file is moved to {@code questlab.json.bad-<time>} and
 * the lab starts empty; a newer format - the lab lives in memory and the file is not touched (a WARNING). The results live until {@link #clear}
 * (refused while a bot is still to remove).</li>
 * </ul>
 * Locks: everything under the class monitor (short; the file is small). {@link #knows} reads a volatile snapshot without the lock (it is asked
 * by AiCraftLab.isLab on hot paths).
 */
final class AiQuestLabRun
{
	private static final Logger LOGGER = Logger.getLogger(AiQuestLabRun.class.getName());

	static final int FORMAT = 1;
	/** Quests active at once (owner quiz 13.12). */
	static final int BATCH = 10;
	/** Minutes a quest may take before FAIL TIMEOUT (owner quiz 13.12). */
	static final int LIMIT_MIN = 40;
	static final long LIMIT_MS = LIMIT_MIN * 60_000L;
	/**
	 * ADR-0145 (owner quiz 27.12; quest lab 27.12: 16 of 18 quests ended with TIMEOUT at minute 40, the plan's estimates were 55 - 276
	 * minutes): a quest asked for by its number may take the plan's estimate x this, never less than {@value #LIMIT_MIN} minutes. The
	 * matrix ({@code all}) keeps {@value #LIMIT_MIN} minutes for every quest.
	 */
	static final double LIMIT_BY_PLAN = 1.5;
	/** A CREATE the body never answered is a FAIL EXCEPTION after this long (ms). */
	static final long CREATE_LOST_MS = 10 * 60_000L;
	/** A removal that failed is tried again after this long (ms), per bot; one journal line per failed try. */
	static final long REMOVE_RETRY_MS = 5 * 60_000L;
	/** The highest level of a test character (AiQuestLabCast reads it). */
	static final int MAX_LEVEL = 80;

	static final String PASS = "PASS";
	static final String FAIL = "FAIL";
	static final String SKIP = "SKIP";
	// The lab's own codes besides AiQuestLog.CODES (ADR-0059).
	static final String CODE_CAST = "CAST";
	static final String CODE_NOT_IN_PLAN = "NOT_IN_PLAN";
	static final String CODE_EXCEPTION = "EXCEPTION";

	/** The state file; a harness points it to a temp folder (then {@link #forgetLoaded()}). */
	static volatile Path file = Path.of("data", "aibots", "questlab.json");
	/** The text journal. */
	static volatile Path logFile = Path.of("log", "aibots", "questlab.log");

	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

	/** The test character of a quest. */
	record Cast(String race, int baseClassId, int classId, int level)
	{
	}

	/** What the body does: create the bot of a quest, or remove a bot. */
	record Action(boolean create, int quest, String bot, Cast cast)
	{
	}

	/** The verdict of one quest. */
	record Result(int quest, String name, String verdict, String code, int cond, String step, int x, int y, int z, int minutes, String bot, int classId, int level, int deaths, long t)
	{
	}

	/**
	 * The matrix as AiQuestLabFile sees it (the file, the page, the texts); built and read under this class's monitor (the active entries are
	 * the matrix's own objects, read while the monitor is held).
	 */
	record View(long runId, long started, String mode, boolean running, List<Integer> queue, List<Active> active, List<String> remove, List<Result> results)
	{
	}

	/** One active quest and its bot. */
	static final class Active
	{
		final String bot;
		final int quest;
		final int classId;
		final int level;
		long since;
		boolean created;
		int cond;
		long condSince;
		int x;
		int y;
		int z;
		int deaths;
		boolean dead;
		/** ADR-0146: what the bot was at when the body last looked (AiQuest.labNote) - for the log line of a FAIL, not kept in the file. */
		String doing = "";

		Active(String bot, int quest, int classId, int level, long since)
		{
			this.bot = bot;
			this.quest = quest;
			this.classId = classId;
			this.level = level;
			this.since = since;
			condSince = since;
		}
	}

	private static long _runId;
	private static long _started;
	private static String _mode = "one";
	private static final ArrayDeque<Integer> QUEUE = new ArrayDeque<>();
	private static final Map<Integer, Active> ACTIVE = new LinkedHashMap<>();
	private static final Map<Integer, Result> RESULTS = new TreeMap<>();
	private static final Set<String> REMOVE = new LinkedHashSet<>();
	/** The last time a removal of the bot was handed to the body (memory only: after a restart the first try is at once). */
	private static final Map<String, Long> REMOVE_TRIED = new HashMap<>();
	/** The failed removals of the bot so far (memory only). */
	private static final Map<String, Integer> REMOVE_FAILS = new HashMap<>();
	private static final ConcurrentLinkedQueue<String> LINES = new ConcurrentLinkedQueue<>();
	private static volatile Set<String> _known = Set.of();
	private static volatile boolean _loaded;
	private static boolean _frozen;

	private AiQuestLabRun()
	{
	}

	// ---------------------------------------------------------------- the cast (AiQuestLabCast)

	/** The test character of the plan's quest, or {@code null} (FAIL CAST; {@link #castWhy} says why). */
	static Cast casting(AiQuestPlan.Plan p)
	{
		return AiQuestLabCast.casting(p);
	}

	/** Why the plan has no cast ("" - it has one). */
	static String castWhy(AiQuestPlan.Plan p)
	{
		return AiQuestLabCast.castWhy(p);
	}

	/** The tier a level is played at: below 20 base, 20-39 1st, 40-75 2nd, 76+ 3rd profession. */
	static int tierFor(int level)
	{
		return AiQuestLabCast.tierFor(level);
	}

	/** The test bot's name: "Ql" + quest id + the class word (16 letters and digits at most). */
	static String nameFor(int quest, int classId)
	{
		return AiQuestLabCast.nameFor(quest, classId);
	}

	// ---------------------------------------------------------------- the time a quest may take

	/**
	 * @param minutes the plan's estimate of the quest
	 * @param matrix the run is {@code all}
	 * @return the time before FAIL TIMEOUT, ms
	 */
	static long limitMs(double minutes, boolean matrix)
	{
		return matrix ? LIMIT_MS : Math.max(LIMIT_MS, (long) (minutes * LIMIT_BY_PLAN * 60_000L));
	}

	/** The limit of a quest in the run going on now. */
	static synchronized long limitMs(int quest)
	{
		final AiQuestPlan.Plan p = AiQuestPlan.get(quest);
		return limitMs(p == null ? 0 : p.minutes(), "all".equals(_mode));
	}

	// ---------------------------------------------------------------- the GM

	/**
	 * Starts a run, or adds quests to the running one ({@code all} only when nothing runs).
	 * @param ids the quests in their order
	 */
	static synchronized String start(List<Integer> ids, boolean all, long now)
	{
		ensureLoaded();
		final boolean running = runningNow();
		if (all && running)
		{
			return "The quest lab runs (" + QUEUE.size() + " queued, " + ACTIVE.size() + " active): //aibot questlab stop | end first.";
		}
		if (!running)
		{
			_runId = now;
			_started = now;
			_mode = all ? "all" : "one";
			QUEUE.clear();
		}
		int added = 0;
		int skipped = 0;
		for (int id : ids)
		{
			if (ACTIVE.containsKey(id) || QUEUE.contains(id))
			{
				continue;
			}
			if (AiQuestPlan.get(id) == null)
			{
				finish(new Result(id, "", SKIP, CODE_NOT_IN_PLAN, 0, "", 0, 0, 0, 0, "", -1, 0, 0, now), null);
				skipped++;
				continue;
			}
			QUEUE.addLast(id);
			added++;
		}
		save();
		line("START " + _mode + ": " + added + " quest(s) queued" + (skipped > 0 ? ", " + skipped + " not in the plan (SKIP)" : ""));
		return "Quest lab: " + added + " quest(s) queued" + (skipped > 0 ? ", " + skipped + " not in the plan (SKIP NOT_IN_PLAN)" : "") + "; " + BATCH + " at once, " + (all || "all".equals(_mode) ? LIMIT_MIN + " min each." : "the plan's estimate x " + LIMIT_BY_PLAN + " each (" + LIMIT_MIN + " min at least).");
	}

	/** The queue is emptied; the active quests play on. */
	static synchronized String stop()
	{
		ensureLoaded();
		final int n = QUEUE.size();
		QUEUE.clear();
		save();
		line("STOP: " + n + " queued quest(s) dropped, " + ACTIVE.size() + " active play on");
		return "Quest lab: the queue is empty (" + n + " dropped); " + ACTIVE.size() + " active quest(s) play on.";
	}

	/** Everything stops now: the queue is emptied, the active quests end as SKIP GM; @return the bots to remove now */
	static synchronized List<String> endAll(long now)
	{
		ensureLoaded();
		QUEUE.clear();
		final List<String> bots = new ArrayList<>(REMOVE);
		for (Active a : new ArrayList<>(ACTIVE.values()))
		{
			finish(result(a, SKIP, AiQuestLog.CODE_GM, now), a);
			if (!bots.contains(a.bot))
			{
				bots.add(a.bot);
			}
		}
		save();
		line("END by the GM: " + bots.size() + " bot(s) to remove");
		return bots;
	}

	/** The results are erased - only when nothing runs and no lab bot is left to remove (its name stays known until its removal is confirmed). */
	static synchronized String clear()
	{
		ensureLoaded();
		if (runningNow())
		{
			return "The quest lab runs - //aibot questlab stop and wait, or //aibot questlab end, then clear.";
		}
		if (!REMOVE.isEmpty())
		{
			return "Quest lab: " + REMOVE.size() + " lab bot(s) are still to be removed - run end first.";
		}
		final int n = RESULTS.size();
		RESULTS.clear();
		_runId = 0;
		_started = 0;
		_mode = "one";
		reknow();
		save();
		line("CLEAR: " + n + " result(s) erased");
		return "Quest lab: " + n + " result(s) erased.";
	}

	static synchronized boolean running()
	{
		ensureLoaded();
		return runningNow();
	}

	private static boolean runningNow()
	{
		return !QUEUE.isEmpty() || !ACTIVE.isEmpty();
	}

	// ---------------------------------------------------------------- the tick (the body)

	/** The body's look at an active bot: its place and whether it is dead (a death counts on the change alive -> dead). */
	static synchronized void observe(String bot, int x, int y, int z, boolean dead, long now)
	{
		final Active a = activeOf(bot);
		if (a == null)
		{
			return;
		}
		a.x = x;
		a.y = y;
		a.z = z;
		if (dead && !a.dead)
		{
			a.deaths++;
			line(a.bot + " #" + a.quest + " DIED (" + a.deaths + ") at " + x + "," + y + "," + z);
		}
		a.dead = dead;
	}

	/** ADR-0146: the body's note of what an active bot is at (its action, stage, item counters) - printed with a FAIL. */
	static synchronized void doing(String bot, String note)
	{
		final Active a = activeOf(bot);
		if ((a != null) && (note != null))
		{
			a.doing = note;
		}
	}

	/**
	 * What the body does now: the timeouts first (their bots to remove), then new bots for the free places, then the bots still to remove
	 * (a bot at once, then again {@value #REMOVE_RETRY_MS} ms after its last try).
	 */
	static synchronized List<Action> due(long now)
	{
		ensureLoaded();
		final List<Action> out = new ArrayList<>();
		boolean changed = false;
		for (Active a : new ArrayList<>(ACTIVE.values()))
		{
			if (a.created && ((now - a.since) >= limitMs(a.quest)) && !AiAgentQuests.holds(a.quest))
			{
				finish(result(a, FAIL, AiQuestLog.CODE_TIMEOUT, now), a);
				changed = true;
			}
			else if (!a.created && ((now - a.since) >= CREATE_LOST_MS))
			{
				finish(result(a, FAIL, CODE_EXCEPTION, now), a);
				line(a.bot + " #" + a.quest + " was never reported created");
				changed = true;
			}
		}
		while ((ACTIVE.size() < BATCH) && !QUEUE.isEmpty())
		{
			changed = true;
			final int id = QUEUE.pollFirst();
			final AiQuestPlan.Plan plan = AiQuestPlan.get(id);
			if (plan == null)
			{
				finish(new Result(id, "", SKIP, CODE_NOT_IN_PLAN, 0, "", 0, 0, 0, 0, "", -1, 0, 0, now), null);
				continue;
			}
			final Cast cast = casting(plan);
			if (cast == null)
			{
				final String why = castWhy(plan);
				finish(new Result(id, plan.name(), FAIL, CODE_CAST, 0, why, 0, 0, 0, 0, "", -1, 0, 0, now), null);
				continue;
			}
			final String bot = nameFor(id, cast.classId());
			if (removing(bot))
			{
				QUEUE.addFirst(id); // The same quest again: its old bot (the same name) is deleted first.
				break;
			}
			final Active a = new Active(bot, id, cast.classId(), cast.level(), now);
			ACTIVE.put(id, a);
			reknow();
			out.add(new Action(true, id, a.bot, cast));
			line("CREATE " + a.bot + " for #" + id + " " + plan.name() + ": " + cast.race() + " class " + cast.classId() + " Lv " + cast.level());
		}
		for (String bot : REMOVE)
		{
			final Long tried = REMOVE_TRIED.get(bot);
			if ((tried == null) || ((now - tried) >= REMOVE_RETRY_MS))
			{
				REMOVE_TRIED.put(bot, now);
				out.add(new Action(false, 0, bot, null));
			}
		}
		if (changed)
		{
			save(); // Only a change of a quest's status is written (ADR-0059).
		}
		return out;
	}

	/** The body created the bot of a quest and forced the quest on it ({@code error == null}), or failed (FAIL EXCEPTION). */
	static synchronized void created(int quest, String bot, String error, long now)
	{
		final Active a = ACTIVE.get(quest);
		if ((a == null) || !a.bot.equalsIgnoreCase(bot))
		{
			return;
		}
		if (error != null)
		{
			line(bot + " #" + quest + " not created: " + error);
			finish(result(a, FAIL, CODE_EXCEPTION, now), a);
			save();
			return;
		}
		a.created = true;
		a.since = now;
		a.condSince = now;
		line(bot + " #" + quest + " created, the quest forced");
		save();
	}

	/** The quest still waits for this bot to be created (not ended by the GM, not lost meanwhile). */
	static synchronized boolean awaits(int quest, String bot)
	{
		final Active a = ACTIVE.get(quest);
		return (a != null) && !a.created && a.bot.equalsIgnoreCase(bot);
	}

	/** The body removed the bot (or it was gone already). */
	static synchronized void removed(String bot)
	{
		REMOVE_TRIED.remove(bot);
		REMOVE_FAILS.remove(bot);
		if (REMOVE.remove(bot))
		{
			reknow();
			save(); // The list of the bots to remove lives in the file (a leftover stays a lab bot after a restart).
			line("REMOVED " + bot);
		}
	}

	/** The body could not remove the bot: it stays to remove (and known), the next try {@value #REMOVE_RETRY_MS} ms later; one journal line. */
	static synchronized void removeFailed(String bot, long now)
	{
		if ((bot == null) || !REMOVE.contains(bot))
		{
			return;
		}
		REMOVE_TRIED.put(bot, now);
		final int fails = REMOVE_FAILS.merge(bot, 1, Integer::sum);
		line("REMOVE FAILED " + bot + ": try " + fails + ", the next in " + (REMOVE_RETRY_MS / 60_000L) + " min");
	}

	/** A bot of the lab to remove (a leftover found by the body after a restart). */
	static synchronized void toRemove(String bot)
	{
		ensureLoaded();
		if ((bot != null) && REMOVE.add(bot))
		{
			reknow();
			save();
		}
	}

	/** The bots of the active quests (created or not). */
	static synchronized List<String> activeBots()
	{
		ensureLoaded();
		final List<String> out = new ArrayList<>();
		for (Active a : ACTIVE.values())
		{
			out.add(a.bot);
		}
		return out;
	}

	/** The bots named in the results (their characters may be left after a failed removal). */
	static synchronized List<String> resultBots()
	{
		ensureLoaded();
		final List<String> out = new ArrayList<>();
		for (Result r : RESULTS.values())
		{
			if (!r.bot().isEmpty())
			{
				out.add(r.bot());
			}
		}
		return out;
	}

	/** A name this lab made (active, in a result or still to remove); no lock - a snapshot. */
	static boolean knows(String name)
	{
		if (!_loaded)
		{
			synchronized (AiQuestLabRun.class)
			{
				ensureLoaded();
			}
		}
		return (name != null) && _known.contains(name.toLowerCase());
	}

	// ---------------------------------------------------------------- the events (AiQuestLog's sink)

	/** One quest event of a lab bot: the verdicts DONE / DROPPED / REFUSED, the step of TAKEN / COND; other quests' events are ignored. */
	static synchronized void on(AiQuestLog.Event e)
	{
		final Active a = e == null ? null : activeOf(e.bot());
		if ((a == null) || (e.quest() != a.quest))
		{
			return;
		}
		if ((e.x() != 0) || (e.y() != 0))
		{
			a.x = e.x();
			a.y = e.y();
			a.z = e.z();
		}
		if (AiAgentQuests.holds(a.quest) && ((e.ev() == AiQuestLog.Ev.DONE) || (e.ev() == AiQuestLog.Ev.DROPPED) || (e.ev() == AiQuestLog.Ev.REFUSED)))
		{
			// ADR-0095: the agent works with this character - a drop is not the end, and after the end it still writes its guide (verdict below).
			line(a.bot + " #" + a.quest + " " + e.ev() + " (the agent goes on) " + e.why());
			if (e.ev() == AiQuestLog.Ev.DONE)
			{
				a.cond = Math.max(a.cond, e.cond());
				AiAgentQuests.done(a.quest);
			}
			return;
		}
		switch (e.ev())
		{
			case TAKEN, COND ->
			{
				if (e.cond() != a.cond)
				{
					a.cond = e.cond();
					a.condSince = e.t();
					line(a.bot + " #" + a.quest + " " + e.ev() + " cond " + e.cond() + " " + stepOf(a.quest, e.cond()));
					save();
				}
			}
			case DONE ->
			{
				a.cond = Math.max(a.cond, e.cond());
				finish(result(a, PASS, "", e.t()), a);
				save();
			}
			case DROPPED ->
			{
				a.cond = e.cond();
				finish(result(a, FAIL, e.code().isEmpty() ? AiQuestLog.CODE_OTHER : e.code(), e.t()), a);
				line(a.bot + " #" + a.quest + " why: " + e.why());
				save();
			}
			case REFUSED ->
			{
				a.cond = e.cond();
				finish(result(a, FAIL, e.code().isEmpty() ? AiQuestLog.CODE_NPC_REFUSED : e.code(), e.t()), a);
				line(a.bot + " #" + a.quest + " why: " + e.why());
				save();
			}
			default ->
			{
				line(a.bot + " #" + a.quest + " " + e.ev() + (e.code().isEmpty() ? "" : " [" + e.code() + "]") + " " + e.why());
			}
		}
	}

	/** ADR-0095: the test character of the quest once it is in the world, else {@code null}. */
	static synchronized String botOf(int quest)
	{
		final Active a = ACTIVE.get(quest);
		return (a != null) && a.created ? a.bot : null;
	}

	/** ADR-0095: the agent has ended with the quest - the verdict, the character is deleted. */
	static synchronized void verdict(int quest, boolean pass, String why)
	{
		QUEUE.remove(Integer.valueOf(quest));
		final Active a = ACTIVE.get(quest);
		if (a != null)
		{
			finish(result(a, pass ? PASS : FAIL, pass ? "" : AiQuestLog.CODE_OTHER, System.currentTimeMillis()), a);
			line(a.bot + " #" + quest + " the agent: " + why);
		}
		save();
	}

	// ---------------------------------------------------------------- inside

	private static boolean removing(String bot)
	{
		for (String b : REMOVE)
		{
			if (b.equalsIgnoreCase(bot))
			{
				return true;
			}
		}
		return false;
	}

	private static Active activeOf(String bot)
	{
		if (bot == null)
		{
			return null;
		}
		for (Active a : ACTIVE.values())
		{
			if (a.bot.equalsIgnoreCase(bot))
			{
				return a;
			}
		}
		return null;
	}

	private static String stepOf(int quest, int cond)
	{
		final AiQuestPlan.Plan p = AiQuestPlan.get(quest);
		final AiQuestPlan.Step s = p == null ? null : p.step(cond);
		return s == null ? "" : s.title();
	}

	/** The plan's name of a quest ("" - not in the plan); AiQuestLabFile reads it too. */
	static String nameOf(int quest)
	{
		final AiQuestPlan.Plan p = AiQuestPlan.get(quest);
		return p == null ? "" : p.name();
	}

	private static Result result(Active a, String verdict, String code, long now)
	{
		final int minutes = a.created ? (int) Math.max(0, (now - a.since) / 60_000L) : 0;
		return new Result(a.quest, nameOf(a.quest), verdict, code, a.cond, stepOf(a.quest, a.cond), a.x, a.y, a.z, minutes, a.bot, a.classId, a.level, a.deaths, now);
	}

	/** Under the lock: the verdict stays, the active quest ends and its bot is to be removed. */
	private static void finish(Result r, Active a)
	{
		RESULTS.put(r.quest(), r);
		if (a != null)
		{
			ACTIVE.remove(a.quest);
			REMOVE.add(a.bot);
		}
		reknow();
		line(r.verdict() + (r.code().isEmpty() ? "" : " " + r.code()) + " #" + r.quest() + " " + r.name() + (r.bot().isEmpty() ? "" : " - " + r.bot() + " class " + r.classId() + " Lv " + r.level()) + ", cond " + r.cond() + (r.step().isEmpty() ? "" : " (" + r.step() + ")") + ", " + r.minutes() + " min, deaths " + r.deaths() + (r.x() != 0 || r.y() != 0 ? ", at " + r.x() + "," + r.y() + "," + r.z() : "") + (FAIL.equals(r.verdict()) && (a != null) && !a.doing.isEmpty() ? ", was at: " + a.doing : ""));
	}

	private static void reknow()
	{
		final Set<String> s = new HashSet<>();
		for (Active a : ACTIVE.values())
		{
			s.add(a.bot.toLowerCase());
		}
		for (Result r : RESULTS.values())
		{
			if (!r.bot().isEmpty())
			{
				s.add(r.bot().toLowerCase());
			}
		}
		for (String b : REMOVE)
		{
			s.add(b.toLowerCase());
		}
		_known = Collections.unmodifiableSet(s);
	}

	// ---------------------------------------------------------------- questlab.json

	private static void ensureLoaded()
	{
		if (!_loaded)
		{
			load();
		}
	}

	/** Harness: drops the state in memory (as after a restart); the next use reads the file again. */
	static synchronized void forgetLoaded()
	{
		_loaded = false;
		_frozen = false;
		QUEUE.clear();
		ACTIVE.clear();
		RESULTS.clear();
		REMOVE.clear();
		REMOVE_TRIED.clear();
		REMOVE_FAILS.clear();
		_runId = 0;
		_started = 0;
		_mode = "one";
		_known = Set.of();
	}

	/** Reads the file: the results, the queue; the active quests go back to the front of the queue and their bots are to be removed. */
	static synchronized void load()
	{
		_loaded = true;
		_frozen = false;
		QUEUE.clear();
		ACTIVE.clear();
		RESULTS.clear();
		REMOVE.clear();
		REMOVE_TRIED.clear();
		REMOVE_FAILS.clear();
		_runId = 0;
		_started = 0;
		_mode = "one";
		try
		{
			final AiQuestLabFile.Loaded l = AiQuestLabFile.read(file);
			_runId = l.runId();
			_started = l.started();
			_mode = l.mode();
			QUEUE.addAll(l.queue());
			REMOVE.addAll(l.remove());
			RESULTS.putAll(l.results());
			_frozen = l.frozen();
			if (l.moved())
			{
				line("RESTART: " + REMOVE.size() + " bot(s) to remove (the active quests' and the leftovers), the active quests back in the queue (" + QUEUE.size() + " queued)");
				save();
			}
		}
		finally
		{
			reknow();
		}
	}

	/** Under the lock: the whole file, {@code format} first (AiQuestLabFile.write). */
	private static void save()
	{
		if (_frozen)
		{
			return;
		}
		AiQuestLabFile.write(file, view());
	}

	/** Under the lock: the matrix as the file and the texts see it (the lists are copies, the active entries are read under this lock). */
	private static View view()
	{
		return new View(_runId, _started, _mode, runningNow(), new ArrayList<>(QUEUE), new ArrayList<>(ACTIVE.values()), new ArrayList<>(REMOVE), new ArrayList<>(RESULTS.values()));
	}

	// ---------------------------------------------------------------- the page, the GM, the journal

	/** {@code /api/questlab}. */
	static String json()
	{
		return json(System.currentTimeMillis());
	}

	static synchronized String json(long now)
	{
		ensureLoaded();
		return AiQuestLabFile.page(view(), now);
	}

	/** {@code //aibot questlab status}: the run, the active bots, the codes (English - the client has no Cyrillic). */
	static synchronized List<String> status(long now)
	{
		ensureLoaded();
		return AiQuestLabFile.status(view(), now);
	}

	/** The text report: the totals, the codes, one line per FAIL. */
	static synchronized List<String> report(long now)
	{
		ensureLoaded();
		return AiQuestLabFile.report(view(), now);
	}

	/** All quests of the plan, the lowest level first (then by id). */
	static List<Integer> allQuests(Collection<AiQuestPlan.Plan> plans)
	{
		final List<AiQuestPlan.Plan> list = new ArrayList<>(plans);
		list.sort((a, b) -> a.min() != b.min() ? Integer.compare(a.min(), b.min()) : Integer.compare(a.id(), b.id()));
		final List<Integer> out = new ArrayList<>();
		for (AiQuestPlan.Plan p : list)
		{
			out.add(p.id());
		}
		return out;
	}

	/** One line of the text journal (written by {@link #flushLog}). */
	static void line(String text)
	{
		LINES.add(LocalDateTime.now().format(STAMP) + " " + text);
	}

	/** The waiting lines into questlab.log (outside the callers' locks). */
	static void flushLog()
	{
		if (LINES.isEmpty())
		{
			return;
		}
		final StringBuilder sb = new StringBuilder();
		String l;
		while ((l = LINES.poll()) != null)
		{
			sb.append(l).append("\r\n");
		}
		final Path f = logFile;
		try
		{
			Files.createDirectories(f.getParent());
			Files.writeString(f, sb.toString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		catch (IOException e)
		{
			LOGGER.warning("AiQuestLabRun: cannot write " + f.toAbsolutePath() + ": " + e.getMessage());
		}
	}
}
