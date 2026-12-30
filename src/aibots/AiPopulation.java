/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-2015 (owner quizzes 29.12): the bots ordered from the launcher. Setup step 39 writes the order (population_order.json), this class
 * takes it, waits for the first live player and then hands it to the plan of //aibot dynamic; its own state is population.json.
 * Logic only: no Mobius core API; the world is behind SOURCE.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The order of bots from the launcher.
 * <ul>
 * <li>Two files, one writer each: {@code population_order.json} - setup step 39 only (never changed or removed here),
 * {@code population.json} - this class only, and only when something in it changed. The bots themselves come by {@link AiDynamic}.</li>
 * <li>An order is taken once: its id becomes {@code seen}, also when it is refused. The same id is never taken again - not after a restart,
 * a wipe or a copy of the world put back.</li>
 * <li>An order names the bots of the world in all: the ones that are there already ({@link Order#there}) are not ordered again, and no order
 * takes a bot away. An order for no more than are there is refused (owner quiz 30.12: more bots at any time).</li>
 * <li>A taken order waits ({@code waiting}) until a live player is in the world, but only in a world without bots; the launcher may replace or
 * cancel it till then. Over a plan of an order it takes the place of that plan: the plan is stopped, the missing bots come by a new one.
 * {@code "bots": 0} stops the plan. A plan a GM began is never touched.</li>
 * <li>No second plan: the plan begins only from a {@code waiting} that is on the disk, its file comes first, {@code waiting} goes after it.
 * Broken off in between, the plan is known by its numbers ({@link #settle}).</li>
 * <li>A file that is there but cannot be read now is no broken file: until population.json was read once nothing is taken, begun or written
 * ({@link #recall}). A stop counts only when the file of the plan is gone too, else the order is looked at again on the next tick - also
 * when no plan runs, but the file of one lies there ({@link #lying}): the next start would begin it. A GM may begin a plan of his own at any
 * moment: a stop names the start of the plan it means, and is compared and carried out under the lock of the plan ({@link #stopPlan}).</li>
 * <li>Until {@link #ready} the bots of the world are not all back: nothing is counted and no plan begins, but a stop works.</li>
 * </ul>
 * The lock of this class comes before the lock of the plan in AiBotManager, never after it. {@link #load}, {@link #ready}, {@link #tick}
 * and {@link #onLogin} never throw.
 */
final class AiPopulation
{
	private static final Logger LOGGER = Logger.getLogger(AiPopulation.class.getName());

	static final Path ORDER = Path.of("data", "aibots", "population_order.json");
	static final Path FILE = Path.of("data", "aibots", "population.json");
	static final int FORMAT = 1;

	// The bounds of an order: the same numbers are in setup\39_population.ps1 and in the launcher.
	static final int MAX_BOTS = 500; // bots in all
	static final int MAX_FIRST = 50; // bots at once
	static final int MAX_WAVE = 20; // bots per wave
	static final int MAX_PAUSE = 60; // minutes between two waves

	// Why an order is refused: the launcher translates these words.
	static final String WHY_FORMAT = "format";
	static final String WHY_NUMBERS = "numbers";
	static final String WHY_BOTS = "bots"; // so many are there already ("late" of the first version is never said any more)
	static final String WHY_GM = "gm";

	private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,40}");
	private static final Pattern OURS = Pattern.compile("\"ours\":\\{\"id\":\"([A-Za-z0-9_-]{1,40})\",\"startMs\":(\\d{1,15})[,}]"); // as state() writes it
	private static final long WARN_MS = 60_000; // ms: the same trouble is told at most once in this time
	static final long STOP_AGAIN_MS = 60_000; // ms: from a stop that failed to its next try (each one is a warning of AiDynamic)

	/** Milliseconds that only grow; behind a seam for tools\population_test. */
	static volatile LongSupplier CLOCK = () -> System.nanoTime() / 1_000_000;

	/** The running plan of {@link AiDynamic}: how far it is, and the numbers it was made of. */
	record Plan(long startMs, int created, int all, long endMs, int total, int wave, int pause, int now)
	{
		static Plan of(AiDynamic plan)
		{
			return new Plan(plan.startMs, plan.createdAll(), plan.all(), plan.endMs(), plan.total, plan.maxBatch, plan.stepMin, plan.now);
		}
	}

	/** A begun plan: its start (ms), -1 - the numbers do not fit; {@code written} - its file is on the disk. */
	record Begun(long startMs, boolean written)
	{
	}

	/** What came of a stop: the plan is gone; its file cannot be removed or read now, nothing was done; it was not the plan meant, nothing was done. */
	enum Stop
	{
		DONE,
		KEPT,
		OTHER
	}

	/** The world and the plan. */
	interface Source
	{
		/** @return the live players in the world now */
		int live();

		/** @return the bots of the world and the ones on their way to it, without those of the labs and without the companion */
		int bots();

		/** @return the running plan, {@code null} - none */
		Plan plan();

		/** Makes the plan, writes its file and starts it. @return {@code null} - another plan is running */
		Begun start(int total, int wave, int windowMin, int pause, int now, String by);

		/** Stops the plan with this start, running or lying in its file ({@link #stopPlan}). */
		Stop stop(long startMs, String by);
	}

	/** Behind a seam: tools\population_test has no world. */
	static volatile Source SOURCE = new Source()
	{
		@Override
		public int live()
		{
			return AiConsoleWorld.SOURCE.players(); // The body itself is called only from AiConsoleWorld.
		}

		@Override
		public int bots()
		{
			return AiBotManager.getInstance().population();
		}

		@Override
		public Plan plan()
		{
			return AiBotManager.getInstance().dynamicProgress();
		}

		@Override
		public Begun start(int total, int wave, int windowMin, int pause, int now, String by)
		{
			final AiBotManager.DynamicStart start = AiBotManager.getInstance().dynamicStart(total, wave, windowMin, pause, now, by);
			if (start == null)
			{
				return null;
			}
			final AiDynamic plan = start.build().plan();
			if (plan == null)
			{
				LOGGER.warning("AiPopulation: the plan was refused: " + start.build().refusal());
				return new Begun(-1, false);
			}
			AiBotManager.getInstance().dynamicTick(); // The first bots at once.
			return new Begun(plan.startMs, start.written());
		}

		@Override
		public Stop stop(long startMs, String by)
		{
			return AiBotManager.getInstance().dynamicStop(startMs, by);
		}
	};

	/**
	 * An order; {@code bots} - in the world in all, 0 - no new bots: a cancel or a stop (the other numbers are 0 then); {@code there} - the bots
	 * of the world when its plan begins.
	 */
	record Order(String id, int bots, int first, int wave, int pause, int there)
	{
		/** The same order for a world with {@code count} bots; at least one is to come. */
		Order over(int count)
		{
			return new Order(id, bots, first, wave, pause, Math.min(count, bots - 1));
		}

		/** The bots at once: at least one is left for the waves. */
		int now()
		{
			return Math.min(first, bots - there - 1);
		}

		/** The bots of the waves. */
		int rest()
		{
			return bots - there - now();
		}

		boolean madeOf(Plan plan)
		{
			return (plan.total() == rest()) && (plan.wave() == wave) && (plan.pause() == pause) && (plan.now() == now());
		}
	}

	/** A refused order; {@code id} "" - it could not be read. */
	private record Refused(String id, String why)
	{
	}

	/**
	 * The plan begun by an order; kept after its end too. {@code unwritten} - dynamic.json does not have it: a restart ends it and never begins
	 * it anew. That is told while the plan runs so and after the restart that ended it - till the file is written, a stop or the next plan.
	 * {@code there} - {@link Order#there}: the plan itself counts only the bots it brings.
	 */
	private record Ours(String id, long startMs, boolean unwritten, int there)
	{
		/** The same plan with nothing to tell. */
		Ours quiet()
		{
			return unwritten ? new Ours(id, startMs, false, there) : this;
		}
	}

	// The state (guarded by the lock of the class).
	private static boolean _ready; // the bots of the world are back
	private static boolean _recalled; // population.json was read, or there is none
	private static String _seen; // the id of the last order taken or refused, null - none yet
	private static Order _waiting;
	private static Refused _refused;
	private static Ours _ours;
	private static boolean _runs; // the plan of _ours was seen running since the start of the server
	private static Long _stopFailed; // CLOCK: the last stop that failed, null - none
	private static int _bots; // as last counted; until ready() - as the file says
	private static String _judged; // the text of the order file that needs no second look
	private static String _written; // the text of population.json on the disk, null - no file
	private static long _warned; // ms: the last warning

	private AiPopulation()
	{
	}

	// ---------------------------------------------------------------- the calls of AiBotManager

	/** At the start of the server, after the plan is loaded and before its first tick: a stop ordered while the world slept. */
	static synchronized void load()
	{
		_ready = false;
		_recalled = false;
		_seen = null;
		_waiting = null;
		_refused = null;
		_ours = null;
		_runs = false;
		_stopFailed = null;
		_bots = 0;
		_judged = null;
		_written = null;
		_warned = 0;
		step(false);
	}

	/** At the end of the start: the bots of the world are back, from now on they are counted. */
	static synchronized void ready()
	{
		_ready = true;
		step(false);
	}

	/** Every 5 s. */
	static synchronized void tick()
	{
		step(false);
	}

	/** Somebody has entered the world. */
	static synchronized void onLogin(boolean bot)
	{
		if (!bot)
		{
			step(true);
		}
	}

	// ---------------------------------------------------------------- the numbers

	/** @return the waves {@code rest} bots take: a wave is 1..{@code wave} bots, (wave + 1) / 2 on the average */
	static int waves(int rest, int wave)
	{
		return ((2 * rest) + wave) / (wave + 1);
	}

	/** @return minutes from the first wave to the last one; the launcher counts the same (tools\population_test\waves_table.txt) */
	static int minutes(int rest, int wave, int pause)
	{
		return (waves(rest, wave) - 1) * pause;
	}

	// ---------------------------------------------------------------- one step

	/** @param arrived a live player has just entered */
	private static void step(boolean arrived)
	{
		try
		{
			if (!_recalled)
			{
				recall();
			}
			if (_ready)
			{
				_bots = SOURCE.bots();
			}
			settle(SOURCE.plan());
			if (look(SOURCE.plan()))
			{
				begin(arrived);
			}
			write();
		}
		catch (Exception | LinkageError e)
		{
			warn("AiPopulation: the order of bots waits for the next tick", e);
		}
	}

	/** The state of the last run. @throws IOException a file is there but cannot be read now: nothing is known yet, again on the next tick */
	private static void recall() throws IOException
	{
		final String text = text(FILE);
		if (text != null)
		{
			try
			{
				read(text);
			}
			catch (RuntimeException e)
			{
				// Which order was taken last is not known: the one on the disk is never taken a second time, the player orders again. A stop is
				// no such order: it brings no bots.
				final Object order = json(text(ORDER));
				_waiting = null;
				_refused = null;
				_ours = known(text, order);
				_seen = whole(order, "bots", 0, 0) == 0 ? null : AiData.getString(order, "id", null);
				LOGGER.warning("AiPopulation: " + FILE.toAbsolutePath() + " is not a state of format " + FORMAT + " (" + e.getMessage() + ") - begun anew" + (_seen == null ? "." : ", the order " + _seen + " is not taken."));
			}
		}
		_recalled = true;
	}

	/**
	 * Which plan an order began, beside a broken state: the start of the plan, if the text has it yet (no plan of a GM is ever written there),
	 * else the numbers of the order that lies there, if the running plan is made of them - as {@link #settle} knows it (in a world that had no
	 * bots: how many there were is not known here).
	 * @return {@code null} - not known: a plan that runs is taken for one of a GM
	 */
	private static Ours known(String text, Object root)
	{
		final Matcher start = OURS.matcher(text);
		if (start.find())
		{
			return new Ours(start.group(1), Long.parseLong(start.group(2)), false, 0);
		}
		final String id = AiData.getString(root, "id", "");
		final Order order = ID.matcher(id).matches() ? order(root, id) : null;
		final Plan plan = SOURCE.plan();
		return (order != null) && (order.bots() > 0) && (plan != null) && order.madeOf(plan) ? new Ours(id, plan.startMs(), false, 0) : null;
	}

	/** A plan or all its bots are here already while an order still waits: it is over. */
	private static void settle(Plan plan)
	{
		if ((_ours != null) && _ours.unwritten())
		{
			final boolean runs = (plan != null) && mine(plan);
			if ((!runs && (_runs || (plan != null))) || planWritten(_ours.startMs()))
			{
				_ours = _ours.quiet(); // Through or stopped without a restart, another plan runs, or written: AiDynamic writes it again after every bot.
			}
			_runs = runs;
		}
		if (_waiting == null)
		{
			return;
		}
		if (plan != null)
		{
			if (_waiting.madeOf(plan))
			{
				own(_waiting, plan.startMs(), planWritten(plan.startMs())); // Its own plan: the state was not written after the start.
			}
			else
			{
				_refused = new Refused(_waiting.id(), WHY_GM);
			}
			_waiting = null;
		}
		else if (_ready && (_bots >= _waiting.bots()))
		{
			_refused = new Refused(_waiting.id(), WHY_BOTS);
			_waiting = null;
		}
	}

	private static void own(Order order, long startMs, boolean written)
	{
		_ours = new Ours(order.id(), startMs, !written, order.there());
		_runs = true;
	}

	/** Looks for a new order and takes or refuses it. @return {@code false} - the plan could not be stopped for it: nothing begins till its next try */
	private static boolean look(Plan plan)
	{
		final String text = orderText();
		if ((text == null) || text.equals(_judged))
		{
			return true;
		}
		final Object root = json(text);
		final String id = AiData.getString(root, "id", "");
		if (!ID.matcher(id).matches())
		{
			refuse("", WHY_FORMAT);
		}
		else if (!id.equals(_seen))
		{
			final Order order = whole(root, "format", FORMAT, FORMAT) < 0 ? null : order(root, id);
			if (order == null)
			{
				refuse(id, whole(root, "format", FORMAT, FORMAT) < 0 ? WHY_FORMAT : WHY_NUMBERS);
			}
			else if (order.bots() == 0)
			{
				if (!cancel(id, plan))
				{
					return false; // Not stopped: the order is not seen yet, again on the next tick.
				}
			}
			else if ((plan != null) && !mine(plan))
			{
				refuse(id, WHY_GM);
			}
			else if (!_ready)
			{
				return true; // The bots are not counted yet: looked at again by ready().
			}
			else if (order.bots() <= _bots)
			{
				refuse(id, WHY_BOTS); // A plan that runs goes on.
			}
			else
			{
				if (plan != null)
				{
					if (!stopped(plan, id))
					{
						return false;
					}
					_ours = _ours.quiet();
					_bots = SOURCE.bots(); // The plan may have brought one more since this step began.
				}
				_waiting = order.over(_bots);
				accept(id, order.bots() + " bots in all, " + _bots + " are there; " + _waiting.now() + " at once, then waves of 1-" + order.wave() + " about " + order.pause() + " min apart" + (_bots > 0 ? "" : " - they come with the first live player"));
			}
		}
		_judged = text;
		return true;
	}

	/** @param plan the running plan, {@code null} - none. @return {@code false} - the plan could not be stopped now */
	private static boolean cancel(String id, Plan plan)
	{
		final Plan there;
		try
		{
			there = plan != null ? plan : lying();
		}
		catch (IOException e)
		{
			warn("AiPopulation: " + AiDynamic.FILE.toAbsolutePath() + " cannot be read now - the stop " + id + " waits", e);
			return false;
		}
		final boolean ours = (there != null) && ours(there);
		if (ours && !stopped(there, id))
		{
			return false;
		}
		if (_waiting != null)
		{
			_waiting = null;
			accept(id, "the waiting order is cancelled");
		}
		else if (there == null)
		{
			accept(id, "no new bots; nothing was waiting");
		}
		else if (ours)
		{
			accept(id, "the plan is stopped, " + there.created() + " of " + there.all() + " bots created");
		}
		else
		{
			refuse(id, WHY_GM);
		}
		_ours = _ours == null ? null : _ours.quiet();
		return true;
	}

	/** Stops the plan of an order for the order {@code id}. @return {@code false} - not now: that order is looked at again on the next tick */
	private static boolean stopped(Plan plan, String id)
	{
		if ((_stopFailed != null) && ((CLOCK.getAsLong() - _stopFailed) < STOP_AGAIN_MS))
		{
			return false;
		}
		final Stop stop = SOURCE.stop(plan.startMs(), "the order " + id);
		_stopFailed = stop == Stop.KEPT ? CLOCK.getAsLong() : null;
		return stop == Stop.DONE; // OTHER: a GM or the end of the plan came between, the next tick sees what is there now.
	}

	/**
	 * The stop itself. AiBotManager calls it under the lock of the plan, so it has no lock and touches no state of this class.
	 * @param plan the running plan, {@code null} - none: then the plan in dynamic.json is meant
	 * @param startMs the start of the plan to stop
	 */
	static Stop stopPlan(AiDynamic plan, long startMs)
	{
		final Plan lies;
		try
		{
			lies = lying();
		}
		catch (IOException e)
		{
			LOGGER.warning("AiPopulation: " + AiDynamic.FILE.toAbsolutePath() + " cannot be read now (" + e.getMessage() + ") - the plan is not stopped yet.");
			return Stop.KEPT;
		}
		if ((plan != null ? plan.startMs : lies != null ? lies.startMs() : -1) != startMs)
		{
			return Stop.OTHER;
		}
		if ((lies != null) && (lies.startMs() != startMs))
		{
			return Stop.DONE; // The running plan was never written: an older one of a GM lies there and stays.
		}
		return AiDynamic.remove(AiDynamic.FILE) ? Stop.DONE : Stop.KEPT;
	}

	/**
	 * The plan in dynamic.json while none runs: the file was busy at the start, or could not be removed at the end of the plan. The next start
	 * would begin it, if it can be read then.
	 * @return {@code null} - no file, or one AiDynamic takes for broken: no bots come of it. @throws IOException it cannot be read now
	 */
	private static Plan lying() throws IOException
	{
		final String text = text(AiDynamic.FILE);
		try
		{
			return text == null ? null : Plan.of(AiDynamic.fromJson(AiData.parseJson(text)));
		}
		catch (RuntimeException e)
		{
			return null;
		}
	}

	private static void accept(String id, String what)
	{
		_seen = id;
		_refused = null;
		LOGGER.info("AiPopulation: the order " + id + " - " + what + ".");
	}

	private static void refuse(String id, String why)
	{
		_seen = id.isEmpty() ? _seen : id;
		_refused = new Refused(id, why);
		LOGGER.warning("AiPopulation: the order " + (id.isEmpty() ? "in " + ORDER : id) + " is refused (" + why + ").");
	}

	/** Starts the plan of the waiting order, if it is time: with a live player, over bots at once (all of them there - {@link #settle} ends it). */
	private static void begin(boolean arrived) throws IOException
	{
		if ((_waiting == null) || !_ready || (_bots >= _waiting.bots()) || (SOURCE.plan() != null) || ((_bots == 0) && !arrived && (SOURCE.live() <= 0)) || !write())
		{
			return;
		}
		final Plan lies = lying(); // Cannot be read now: step() tells it, the order waits.
		if ((lies != null) && !ours(lies))
		{
			refuse(_waiting.id(), WHY_GM); // The file was busy at the start: the next start goes on with it.
			_waiting = null;
			return;
		}
		final Order order = _waiting.over(_bots);
		if (!order.equals(_waiting))
		{
			_waiting = order; // Bots came or went while it waited: the plan is known by these numbers, so they come first to the disk.
			if (!write())
			{
				return;
			}
		}
		final Begun begun = SOURCE.start(order.rest(), order.wave(), minutes(order.rest(), order.wave(), order.pause()), order.pause(), order.now(), "the order " + order.id());
		if (begun == null)
		{
			return; // A GM was first: settle() tells it.
		}
		_waiting = null;
		if (begun.startMs() > 0)
		{
			own(order, begun.startMs(), begun.written());
		}
		else
		{
			_refused = new Refused(order.id(), WHY_NUMBERS);
		}
	}

	private static boolean mine(Plan plan)
	{
		return (_ours != null) && (_ours.startMs() == plan.startMs());
	}

	/** @return {@code true} if an order began this plan, the waiting one too ({@link #settle}) */
	private static boolean ours(Plan plan)
	{
		return mine(plan) || ((_waiting != null) && _waiting.madeOf(plan));
	}

	// ---------------------------------------------------------------- the files

	/** @return the text of a file, {@code null} - there is none; bytes that are no text fail later, as the content. @throws IOException it cannot be read now */
	private static String text(Path file) throws IOException
	{
		try
		{
			return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
		}
		catch (NoSuchFileException e)
		{
			return null;
		}
	}

	/** @return {@code true} if dynamic.json has the plan with this start */
	private static boolean planWritten(long startMs)
	{
		try
		{
			return AiData.getDouble(json(text(AiDynamic.FILE)), "startMs") == startMs;
		}
		catch (IOException e)
		{
			return false; // Asked again on the next tick.
		}
	}

	/** @return the text of the order file, {@code null} - there is none or it cannot be read now */
	private static String orderText()
	{
		try
		{
			return text(ORDER);
		}
		catch (Exception e)
		{
			warn("AiPopulation: " + ORDER.toAbsolutePath() + " cannot be read now", e);
			return null;
		}
	}

	/** @return the parsed text, {@code null} - it is no JSON */
	private static Object json(String text)
	{
		try
		{
			return text == null ? null : AiData.parseJson(text);
		}
		catch (RuntimeException e)
		{
			return null;
		}
	}

	/** @return the order of a JSON object with these numbers, {@code null} - a number is missing, not whole or out of range */
	private static Order order(Object root, String id)
	{
		final int bots = whole(root, "bots", 0, MAX_BOTS);
		if (bots <= 0)
		{
			return bots < 0 ? null : new Order(id, 0, 0, 0, 0, 0);
		}
		final int first = whole(root, "first", 0, MAX_FIRST);
		final int wave = whole(root, "wave", 1, MAX_WAVE);
		final int pause = whole(root, "pause", 1, MAX_PAUSE);
		return (first < 0) || (wave < 0) || (pause < 0) ? null : new Order(id, bots, first, wave, pause, 0);
	}

	/** @return the whole number {@code key} within the bounds, -1 - it is not one */
	private static int whole(Object root, String key, int min, int max)
	{
		return (AiData.get(root, key) instanceof Double d) && (d >= min) && (d <= max) && (d == Math.rint(d)) ? d.intValue() : -1;
	}

	/** Reads population.json. @throws IllegalArgumentException if it is not a state of this format */
	private static void read(String text)
	{
		final Object root = AiData.parseJson(text);
		if (whole(root, "format", FORMAT, FORMAT) < 0)
		{
			throw new IllegalArgumentException("format " + AiData.get(root, "format"));
		}
		_seen = AiData.getString(root, "seen", null);
		_bots = Math.max(0, AiData.getInt(root, "bots"));
		final Object waiting = AiData.get(root, "waiting");
		if (waiting != null)
		{
			final Order order = order(waiting, AiData.getString(waiting, "id", ""));
			if ((order == null) || (order.bots() == 0))
			{
				throw new IllegalArgumentException("the waiting order");
			}
			_waiting = order.over(Math.max(0, AiData.getInt(waiting, "there")));
		}
		final Object refused = AiData.get(root, "refused");
		_refused = refused == null ? null : new Refused(AiData.getString(refused, "id", ""), AiData.getString(refused, "why", WHY_FORMAT));
		final Object ours = AiData.get(root, "ours");
		_ours = ours == null ? null : new Ours(AiData.getString(ours, "id", ""), (long) AiData.getDouble(ours, "startMs"), AiData.getBoolean(ours, "unwritten", false), Math.max(0, AiData.getInt(ours, "there")));
		_written = text;
	}

	/** @return the state as the launcher reads it */
	private static String state()
	{
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("format", FORMAT);
		root.put("started", ManagementFactory.getRuntimeMXBean().getStartTime());
		root.put("adds", true); // This module takes orders over bots: the launcher offers more of them only then.
		root.put("seen", _seen);
		Map<String, Object> waiting = null;
		if (_waiting != null)
		{
			waiting = new LinkedHashMap<>();
			waiting.put("id", _waiting.id());
			waiting.put("bots", _waiting.bots());
			waiting.put("first", _waiting.first());
			waiting.put("wave", _waiting.wave());
			waiting.put("pause", _waiting.pause());
			waiting.put("minutes", minutes(_waiting.rest(), _waiting.wave(), _waiting.pause()));
			if (_waiting.there() > 0)
			{
				waiting.put("there", _waiting.there());
			}
		}
		root.put("waiting", waiting);
		Map<String, Object> refused = null;
		if (_refused != null)
		{
			refused = new LinkedHashMap<>();
			refused.put("id", _refused.id());
			refused.put("why", _refused.why());
		}
		root.put("refused", refused);
		root.put("bots", _bots);
		final Plan running = SOURCE.plan();
		Map<String, Object> plan = null;
		if (running != null)
		{
			plan = new LinkedHashMap<>();
			plan.put("by", mine(running) ? "order" : "gm");
			plan.put("created", running.created());
			plan.put("all", running.all());
			plan.put("end", running.endMs());
		}
		root.put("plan", plan);
		Map<String, Object> ours = null;
		if (_ours != null)
		{
			ours = new LinkedHashMap<>();
			ours.put("id", _ours.id());
			ours.put("startMs", _ours.startMs());
			if (_ours.there() > 0)
			{
				ours.put("there", _ours.there());
			}
			if (_ours.unwritten())
			{
				ours.put("unwritten", true);
			}
		}
		root.put("ours", ours);
		return AiLlm.toJsonText(root);
	}

	/**
	 * Writes population.json if it is not on the disk as it should be. Without a file nothing is written until {@link #ready}: no file tells
	 * the launcher that the bots of this world were never counted.
	 * @return {@code true} if the disk has the state
	 */
	private static boolean write()
	{
		final boolean there = Files.exists(FILE);
		if (!there && !_ready)
		{
			return false;
		}
		final String text = state();
		if (there && text.equals(_written))
		{
			return true;
		}
		try
		{
			final Path tmp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
			Files.createDirectories(FILE.getParent());
			Files.writeString(tmp, text, StandardCharsets.UTF_8);
			Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			_written = text;
			return true;
		}
		catch (Exception e)
		{
			warn("AiPopulation: cannot write " + FILE.toAbsolutePath(), e);
			return false;
		}
	}

	private static void warn(String what, Throwable e)
	{
		final long now = System.currentTimeMillis();
		if ((now - _warned) >= WARN_MS)
		{
			_warned = now;
			LOGGER.log(Level.WARNING, what, e);
		}
	}
}
