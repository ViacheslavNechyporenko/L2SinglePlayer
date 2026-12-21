/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Quest work rules (ADR-0056, owner quiz 12.12): why a quest step is given up and what the bot does instead. Logic only, no core
 * calls: numbers and ids come from AiQuest (the engine), AiQuestPlan and AiKb (data).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntUnaryOperator;

/**
 * ADR-0056 (run 12.12: 261 quests given up, 205 of them "closed for every bot" although other bots passed the same step):
 * <ul>
 * <li>progress - a step is stuck only when no quest item came for the whole step timeout ({@link #signature});</li>
 * <li>passes - a step some bot passed lately is not a plan problem ({@link #notePassed}, {@link #passedLately}); ADR-0058 (owner
 * quiz 13.12): no quest is closed for everybody any more, a step several bots timed out at and nobody passed is one log line for the
 * developer, the word TROUBLE ({@link #noteStuck}, {@link #troubleSignal});</li>
 * <li>crowd - a hunt with more bots than its monsters can feed is skipped for another quest, under its own word CROWDED
 * ({@link #noteHunting}, {@link #crowded});</li>
 * <li>drops - which monster gave which quest item is learned from the kills, a hunt of several items goes on at the monsters of the
 * items still missing ({@link #learn}, {@link #useful});</li>
 * <li>probe - a step where every NPC was asked and nothing changed: the monsters of the quest script are hunted one kind after another
 * ({@link Probe}), the NPCs are asked again after the monsters gave something.</li>
 * </ul>
 */
final class AiQuestWork
{
	/** A pass of the step by any bot within this time says the step works (it silences the TROUBLE log line), ms. */
	static final long PASS_WINDOW_MS = 6 * 60 * 60_000L;
	/** ADR-0058 (owner quiz 13.12): this many different bots stuck at one step within {@link #TROUBLE_WINDOW_MS} = the TROUBLE log line. */
	static final int TROUBLE_BOTS = 3;
	/** ADR-0058: the window the stuck bots are counted in, and the least time between two TROUBLE lines of one quest, ms. */
	static final long TROUBLE_WINDOW_MS = 6 * 60 * 60_000L;
	/** A bot seen at the quest's monsters within this time counts into the crowd, ms. */
	static final long CROWD_SEEN_MS = 3 * 60_000L;
	/** Owner quiz 12.12: more bots at the quest's monsters than monsters x this = crowded. */
	static final int CROWD_PER_MOB = 2;
	/** A hunt of this few monsters still takes this many bots (a single quest monster is not "crowded" by two bots). */
	static final int CROWD_MIN_BOTS = 4;
	/** ADR-0086 (owner quiz 19.12): a bot hunts without waiting with this many of the quest's monsters to itself ({@link #loadFactor}). */
	static final int LOAD_MOBS_PER_BOT = 3;
	/** ADR-0086: the load makes a quest look at most this many times longer (a place past it is closed by {@link #crowded}). */
	static final double LOAD_MAX = 6.0;
	/** ADR-0086 (owner quiz 19.12): below this level a quest without beginner shots is taken only around the bot's own starting village. */
	static final int HOME_QUEST_BELOW = 10;
	/** ADR-0086: "around the village" - the start NPC within this distance of the village (Talking Island is ~37 000 across, the Elven and the Dark Elven villages are 48 000 apart). */
	static final int HOME_QUEST_RANGE = 30_000;
	/** Probe: kills of one monster kind with no quest item before the next kind is tried (a 20 % drop misses 12 times in 7 % of cases). */
	static final int PROBE_KILLS = 12;
	/** Probe: kills of a monster kind that keeps giving items before the NPCs are asked anyway. */
	static final int PROBE_KILLS_MAX = 40;
	/** Probe: no kill of the monster kind for this long - the next kind, ms. */
	static final long PROBE_IDLE_MS = 12 * 60_000L;
	/** A kill explains a new quest item for this long, ms. */
	static final long DROP_AFTER_KILL_MS = 6_000L;
	/** Spots of a monster set: at most this many, this far apart. */
	static final int SPOTS_MAX = 6;
	static final int SPOTS_GAP = 1200;

	private static final Map<Long, Long> PASSED = new ConcurrentHashMap<>();
	/** ADR-0058: quest step -> stuck bot -> when (the developer's signal only). */
	private static final Map<Long, Map<String, Long>> STUCK = new ConcurrentHashMap<>();
	/** ADR-0058: quest id -> when its last TROUBLE line was written. */
	private static final Map<Integer, Long> TROUBLE_AT = new ConcurrentHashMap<>();
	private static final Map<Integer, Map<String, Long>> HUNTING = new ConcurrentHashMap<>();
	/** Quest item -> monsters whose kill gave it (learned on this server run, every bot's kills). */
	private static final Map<Integer, Set<Integer>> DROPS = new ConcurrentHashMap<>();

	private AiQuestWork()
	{
	}

	// ---------------------------------------------------------------- progress

	/** The counts of the quest's items as one number: it changes when any of them changes. */
	static long signature(Iterable<Integer> items, IntUnaryOperator count)
	{
		long sig = 17;
		for (int id : items)
		{
			sig = (sig * 1_000_003L) + (id * 31L) + count.applyAsInt(id);
		}
		return sig;
	}

	/**
	 * @param idleMs since the step began or the last quest item came
	 * @param questMs since the quest was taken
	 * @param stepLimit the step timeout
	 * @param questLimit the quest timeout
	 * @return the step is stuck: nothing came for the step timeout, or the quest is too long and nothing came lately
	 */
	static boolean timedOut(long idleMs, long questMs, long stepLimit, long questLimit)
	{
		return (idleMs > stepLimit) || ((questMs > questLimit) && (idleMs > (stepLimit / 2)));
	}

	// ---------------------------------------------------------------- pause after deaths (AiCoach)
	
	/** Owner quiz 12.12: a quest waits after deaths at most this long, ms... */
	static final long PAUSE_MAX_MS = 30 * 60_000L;
	/** ...or until the bot is this many levels above the level it had at the first death, whichever comes first. */
	static final int PAUSE_MAX_LEVELS = 2;
	
	static long pauseUntil(long asked, long began)
	{
		return Math.min(asked, began + PAUSE_MAX_MS);
	}
	
	static int pauseLevel(int asked, int beganLevel)
	{
		return Math.min(asked, beganLevel + PAUSE_MAX_LEVELS);
	}
	
	// ---------------------------------------------------------------- passes

	private static long key(int questId, int cond)
	{
		return (((long) questId) << 16) | (cond & 0xFFFF);
	}

	/** A bot went on from this cond of the quest. */
	static void notePassed(int questId, int cond, long now)
	{
		PASSED.put(key(questId, cond), now);
	}

	/** Some bot passed this cond within {@value #PASS_WINDOW_MS} ms: the step works, a stuck bot is that bot's trouble. */
	static boolean passedLately(int questId, int cond, long now)
	{
		final Long at = PASSED.get(key(questId, cond));
		return (at != null) && ((now - at) <= PASS_WINDOW_MS);
	}

	// ---------------------------------------------------------------- trouble signal (ADR-0058, owner quiz 13.12)

	/**
	 * ADR-0058 (owner quiz 13.12): whether the developer gets the TROUBLE log line of a quest step. Nothing of any bot's behavior
	 * depends on the answer.
	 * @param stuckBots different bots stuck at the step within {@value #TROUBLE_WINDOW_MS} ms, this one counted
	 * @param passed some bot passed the step lately ({@link #passedLately}) - the step works
	 * @param lastSignalAt when the quest's last TROUBLE line was written, {@code null} = never
	 * @param now the clock
	 * @return write the line
	 */
	static boolean troubleSignal(int stuckBots, boolean passed, Long lastSignalAt, long now)
	{
		return (stuckBots >= TROUBLE_BOTS) && !passed && ((lastSignalAt == null) || ((now - lastSignalAt) > TROUBLE_WINDOW_MS));
	}

	/**
	 * ADR-0058: a bot is stuck at the step (counted for the developer's signal only).
	 * @return the names of the stuck bots when the TROUBLE line is to be written now (once a window per quest), else {@code null}
	 */
	static synchronized Set<String> noteStuck(int questId, int cond, String bot, long now)
	{
		final Map<String, Long> bots = STUCK.computeIfAbsent(key(questId, cond), k -> new ConcurrentHashMap<>());
		bots.values().removeIf(t -> (now - t) > TROUBLE_WINDOW_MS);
		bots.put(bot, now);
		if (!troubleSignal(bots.size(), passedLately(questId, cond, now), TROUBLE_AT.get(questId), now))
		{
			return null;
		}
		TROUBLE_AT.put(questId, now);
		return new TreeSet<>(bots.keySet());
	}

	// ---------------------------------------------------------------- crowd

	/** The bot is hunting the quest's monsters now. */
	static void noteHunting(int questId, String bot, long now)
	{
		HUNTING.computeIfAbsent(questId, k -> new ConcurrentHashMap<>()).put(bot, now);
	}

	/** The bot left the quest (done, given up, set aside). */
	static void leftHunting(int questId, String bot)
	{
		final Map<String, Long> bots = HUNTING.get(questId);
		if (bots != null)
		{
			bots.remove(bot);
		}
	}

	/** Bots at the quest's monsters now, {@code self} not counted. */
	static int huntingNow(int questId, String self, long now)
	{
		final Map<String, Long> bots = HUNTING.get(questId);
		if (bots == null)
		{
			return 0;
		}
		int n = 0;
		for (Map.Entry<String, Long> e : bots.entrySet())
		{
			if (!e.getKey().equals(self) && ((now - e.getValue()) <= CROWD_SEEN_MS))
			{
				n++;
			}
		}
		return n;
	}

	/** Owner quiz 12.12: {@code bots} already hunt {@code monsters} monsters of the quest - one more would only queue. */
	static boolean crowded(int bots, int monsters)
	{
		return (monsters > 0) && (bots >= Math.max(CROWD_MIN_BOTS, monsters * CROWD_PER_MOB));
	}

	/**
	 * ADR-0086 (owner quiz 19.12, "the price of a quest by its load"; the run of 19.12: 89 of 101 bots took Bring Wolf Pelts, 20-87
	 * minutes instead of the plan's 30, {@link #crowded} never said a word): how many times longer the hunt of the quest takes with
	 * {@code bots} other bots at its {@code monsters} monsters. A bot hunts at full speed with {@value #LOAD_MOBS_PER_BOT} monsters to
	 * itself; one more bot than the monsters feed makes everybody wait. 1 - room for everybody; never above {@value #LOAD_MAX}.
	 */
	static double loadFactor(int bots, int monsters)
	{
		if (monsters <= 0)
		{
			return 1.0;
		}
		final double room = Math.max(1.0, monsters / (double) LOAD_MOBS_PER_BOT);
		return Math.max(1.0, Math.min(LOAD_MAX, (Math.max(0, bots) + 1) / room));
	}

	/**
	 * ADR-0086 (owner quiz 19.12, "small quests at the own village"): a quest the bot has not started is left out when the bot is
	 * below level {@value #HOME_QUEST_BELOW}, the quest gives no beginner shots and its start NPC stands farther than
	 * {@value #HOME_QUEST_RANGE} from the bot's own starting village ({@code village} - null when the village is not known: no rule).
	 */
	static boolean awayFromHome(int level, boolean shots, boolean started, int[] village, int[] start)
	{
		if ((level >= HOME_QUEST_BELOW) || shots || started || (village == null) || (village.length < 2) || (start == null) || (start.length < 2))
		{
			return false;
		}
		return Math.hypot(village[0] - start[0], village[1] - start[1]) > HOME_QUEST_RANGE;
	}

	// ---------------------------------------------------------------- drops

	/** The kill of {@code mob} gave the quest item. */
	static void learn(int item, int mob)
	{
		DROPS.computeIfAbsent(item, k -> ConcurrentHashMap.newKeySet()).add(mob);
	}

	static Set<Integer> droppers(int item)
	{
		final Set<Integer> mobs = DROPS.get(item);
		return mobs == null ? Set.of() : mobs;
	}

	/**
	 * Run 12.12, quest 162: ten bones came from the skeletons, the three skulls come only from other monsters, the plan names all six
	 * for both items and its spots stand at the skeletons - 0 bots of 75 passed. The monsters still worth a kill: all of the step but
	 * those known to give only items the bot already has in full.
	 * @param mobs the monsters of the step
	 * @param needs the items of the step
	 * @param have item id -> count in the bag
	 * @param drops item id -> monsters known to give it
	 * @return the monsters to hunt; {@code mobs} itself when nothing is to be left out (or everything would be)
	 */
	static Set<Integer> useful(Set<Integer> mobs, List<AiQuestPlan.Need> needs, IntUnaryOperator have, Map<Integer, Set<Integer>> drops)
	{
		final Set<Integer> out = new LinkedHashSet<>();
		for (int mob : mobs)
		{
			boolean known = false;
			boolean wanted = false;
			for (AiQuestPlan.Need n : needs)
			{
				final Set<Integer> from = drops.get(n.id());
				if ((from != null) && from.contains(mob))
				{
					known = true;
					wanted |= have.applyAsInt(n.id()) < n.count();
				}
			}
			if (!known || wanted)
			{
				out.add(mob);
			}
		}
		return out.isEmpty() || (out.size() == mobs.size()) ? mobs : out;
	}

	static Set<Integer> useful(Set<Integer> mobs, List<AiQuestPlan.Need> needs, IntUnaryOperator have)
	{
		return useful(mobs, needs, have, DROPS);
	}

	/**
	 * Spots for a monster set: its spawn points {x, y, z, count}, the nearest to {@code anchor} first, at most {@value #SPOTS_MAX}, not
	 * closer than {@value #SPOTS_GAP} to each other - and at least one of every monster kind that has a spawn (run 12.12: six spots
	 * of quest 162, none at the monsters of the second item).
	 * @param spawnsByMob spawn points of every monster kind
	 * @param anchor {x, y} to count the distance from, or {@code null} (the first point found)
	 * @return the spots, empty when no kind has a spawn
	 */
	static int[][] spots(List<int[][]> spawnsByMob, int[] anchor)
	{
		final List<int[]> out = new ArrayList<>();
		final List<List<int[]>> sorted = new ArrayList<>();
		for (int[][] spawns : spawnsByMob)
		{
			final List<int[]> list = new ArrayList<>(List.of(spawns));
			if (anchor != null)
			{
				list.sort((a, b) -> Double.compare(Math.hypot(a[0] - anchor[0], a[1] - anchor[1]), Math.hypot(b[0] - anchor[0], b[1] - anchor[1])));
			}
			sorted.add(list);
		}
		// Round robin over the kinds: every kind gets its nearest free point before any kind gets a second one.
		boolean added = true;
		for (int round = 0; added && (out.size() < SPOTS_MAX); round++)
		{
			added = false;
			for (List<int[]> list : sorted)
			{
				int taken = 0;
				for (int[] p : list)
				{
					if (out.size() >= SPOTS_MAX)
					{
						break;
					}
					boolean free = true;
					boolean mine = false;
					for (int[] o : out)
					{
						if (o == p)
						{
							mine = true;
							break;
						}
						if (Math.hypot(o[0] - p[0], o[1] - p[1]) <= SPOTS_GAP)
						{
							free = false;
							break;
						}
					}
					if (mine)
					{
						taken++;
						continue;
					}
					if (!free)
					{
						continue;
					}
					if (taken == round)
					{
						out.add(p);
						added = true;
					}
					break;
				}
			}
		}
		return out.toArray(new int[0][]);
	}

	// ---------------------------------------------------------------- probe

	/** What the probe says this tick. */
	enum ProbeStep
	{
		/** Go on hunting the monster kind. */
		HUNT,
		/** The kind gave quest items and stopped (or gave enough): ask the quest's NPCs again. */
		ASK,
		/** The kind gave nothing: the next one. */
		NEXT
	}

	/**
	 * Run 12.12 (quests 170, 405, 412, 402, 159, 408: the script wants a kill while the cond stays the same, the journal step is a talk -
	 * the bot asked every NPC once and gave up): the monsters of the quest script, one kind at a time, judged by the quest items.
	 * One bot's state; every number comes from the caller.
	 */
	static final class Probe
	{
		private final Set<Integer> _tried = new HashSet<>();
		private int _mob;
		private int _startKills;
		private int _baseKills;
		private int _lastKills;
		private long _lastKillAt;
		private long _sig;
		private boolean _got;

		/** The monster kind hunted now, 0 = none. */
		int mob()
		{
			return _mob;
		}

		boolean tried(int mob)
		{
			return _tried.contains(mob);
		}

		/**
		 * The NPCs were all asked: starts the next kind.
		 * @param mobs the quest's monster kinds that can be hunted, the order to try them in
		 * @param sig the quest items now ({@link AiQuestWork#signature})
		 * @param kills kills of a kind by this bot so far
		 * @param now the clock
		 * @return the kind to hunt, 0 = every kind was tried since the items last changed
		 */
		int begin(List<Integer> mobs, long sig, IntUnaryOperator kills, long now)
		{
			if (sig != _sig)
			{
				_tried.clear(); // Something changed since the kinds were tried (an NPC took or gave an item): all of them again.
				_sig = sig;
			}
			for (int mob : mobs)
			{
				if (!_tried.contains(mob))
				{
					_mob = mob;
					_startKills = _baseKills = _lastKills = kills.applyAsInt(mob);
					_lastKillAt = now;
					_got = false;
					return mob;
				}
			}
			_mob = 0;
			return 0;
		}

		/**
		 * @param sig the quest items now
		 * @param kills kills of the hunted kind by this bot so far
		 * @param blocked the hunt cannot reach the kind / it is deadly
		 * @param now the clock
		 * @return what to do
		 */
		ProbeStep tick(long sig, int kills, boolean blocked, long now)
		{
			if (kills != _lastKills)
			{
				_lastKills = kills;
				_lastKillAt = now;
			}
			if (sig != _sig)
			{
				_sig = sig;
				_got = true;
				_baseKills = kills;
			}
			final boolean dry = (kills - _baseKills) >= PROBE_KILLS;
			final boolean enough = _got && ((kills - _startKills) >= PROBE_KILLS_MAX);
			final boolean idle = (now - _lastKillAt) > PROBE_IDLE_MS;
			if (!blocked && !dry && !enough && !idle)
			{
				return ProbeStep.HUNT;
			}
			_tried.add(_mob);
			_mob = 0;
			return _got ? ProbeStep.ASK : ProbeStep.NEXT;
		}

		/** The cond changed / the quest ended. */
		void reset()
		{
			_tried.clear();
			_mob = 0;
			_sig = 0;
			_got = false;
		}
	}
}
