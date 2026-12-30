/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0108 (owner quiz 24.12: "every bot near runs at the same monster"; "a free one, by chance out of the fitting ones, not always the
 * nearest"; "some may assist, the most brazen go on hitting even the one somebody else fights"; "it must not load the system with hundreds of
 * bots"): the choice of a monster by a bot hunting a zone alone.
 * ADR-0108 (owner quiz 24.12, round 3): an ordinary bot is now and then drawn to a monster another bot fights, the brazen one goes on hitting a
 * living player's one too and sometimes strikes the lone upstart who took it ({@link #strikes}; the fight itself - AiRival.upstart).
 * Logic file (CLAUDE.md 2.3): no core calls and no core classes - AiHunt (the body) builds the candidates and calls these rules; nobody else does.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

/**
 * Who a monster belongs to ({@link Held}), whether the bot may take it ({@link #access}), its weight ({@link #weight}), the choice among the
 * best reachable ones ({@link #choose}), the bot's habit out of its character ({@link #habit}), and the claims "I am running to this one"
 * ({@link #claim}): one map look-up per question, a claim lives {@value #CLAIM_MS} ms unless renewed. {@link Hold} - the kept choice of one bot.
 */
final class AiHuntPick
{
	/** A claim and a kept choice live this long unless renewed (ms; the hunt tick of 3 s renews them while the bot runs to the monster or hits it). */
	static final long CLAIM_MS = 25_000;
	/** The bot gets no closer to its choice and does not fight it for this long (ms) - the choice is given up. */
	static final long STALL_MS = 20_000;
	/** Game units: this much closer than ever counts as progress. */
	static final int STALL_STEP = 100;
	/** A longer gap between two hunt ticks (another fight, a rest) is no time without progress (ms). */
	static final long STALL_GAP_MS = 10_000;
	/** A monster given up (no way, no progress) is not a candidate of this bot for this long (ms). */
	static final long IGNORE_MS = 120_000;
	/** The debug line of the choice at most this often per bot (ms). */
	static final long LOG_GAP_MS = 5_000;
	/** The bot's own factor on the distance of a monster: the same bot and monster - always the same one. */
	static final double SPREAD_MIN = 0.75;
	static final double SPREAD_MAX = 1.25;
	/** The choice is made among at most this many reachable monsters ... */
	static final int CHOICE = 3;
	/** ... of one group, none of them this much (game units of weight) worse than the best. */
	static final int CHOICE_WINDOW = 500;
	/** The way is checked for at most this many monsters not below the bot's level and as many lower ones (as before ADR-0108). */
	static final int CHECKS = 5;
	/** The chance of the best, the second and the third reachable monster. */
	private static final double[] CHANCES =
	{
		0.60,
		0.25,
		0.15
	};
	/** The brazen ones (owner 24.12: "the most brazen", 10-15 % of the bots): this aggressive at least and this honest at most. */
	static final double BRAZEN_AGGRESSION = 0.58;
	static final double BRAZEN_HONOR = 0.40;
	/** The helpers (owner 24.12: "some may assist", about a third of the bots; round 3 - always, also with a monster almost dead): this sociable at least. */
	static final double HELPER_SOCIABILITY = 0.60;
	/** Game units: a monster on one of its own side counts this much closer for a helper. */
	static final int HELP_BONUS = 600;
	/** A melee bot does not run to a stranger's monster others finish first: its HP share below this and farther than {@value #LATE_RANGE} game units. */
	static final double LATE_HP = 0.40;
	static final int LATE_RANGE = 300;
	/** ADR-0108 (owner quiz 24.12, round 3): the share of the monsters of other bots an ordinary bot is drawn to like to free ones (0..1, fixed per pair). */
	static final double DRAWN_CHANCE = 0.25;
	/** Another draw than the one of {@link #spread}: a monster near by the bot's eye is no more tempting than a far one. */
	private static final long DRAWN_SALT = 0x5851F42D4C957F2DL;
	/** ADR-0108 (owner quiz 24.12, round 3): the chance (0..1) that a brazen bot strikes the lone upstart instead of the monster he holds. */
	static final double STRIKE_CHANCE = 0.15;

	/** Whose a monster is, for one bot. */
	enum Held
	{
		/** Nobody fights it, nobody is on the way to it. */
		FREE,
		/** It fights the bot or its pet. */
		MINE,
		/** It fights a bot of its own side (party, clan, alliance). */
		MATE,
		/** A bot of another side fights it or is on the way to it, and the two may dispute a place (AiRival.dividesPlace, quarrelHere). */
		BOT,
		/**
		 * ADR-0108 (owner quiz 24.12, round 3): a living player or his side - a bot of his party, his serving companion - fights it or is on the
		 * way to it; not of the bot's own side, the same rule of a dispute as for {@link #BOT}.
		 */
		PLAYER,
		/** Never taken: a lab bot's, hurt by somebody unseen, on a living player of the bot's own side, a mate's way, a newcomer's or somebody's in a peace zone. */
		CLOSED
	}

	/** May the bot take it: like any free one, only when no free one can be reached, or never. */
	enum Access
	{
		OPEN,
		LAST,
		NO
	}

	/** The habit of one bot (read once from its character): takes any stranger's monster, helps its own side, the seed of its choices. */
	record Habit(boolean brazen, boolean helper, long seed)
	{
	}

	/** One candidate as the choice sees it: object id, weight (less - better), not below the bot's level (or a quest / farm one), access. */
	record Mob(int id, double weight, boolean high, Access access)
	{
	}

	/** Somebody runs to a monster: the bot's name, until when (ms). */
	private record Claim(String owner, long until)
	{
	}

	/** Object id of a monster -> who runs to it. */
	private static final Map<Integer, Claim> CLAIMS = new ConcurrentHashMap<>();
	private static volatile long _nextSweep;

	/** The free ones first, the taken ones after them; not below the level first; the smaller weight; the id - for a stable order. */
	private static final Comparator<Mob> ORDER = Comparator.comparing(Mob::access).thenComparing(m -> m.high() ? 0 : 1).thenComparingDouble(Mob::weight).thenComparingInt(Mob::id);

	private AiHuntPick()
	{
	}

	// ---------------------------------------------------------------- the settings (the only readers of the two keys)

	/** life.ini HumanTargets: the rules of this file are on. */
	static boolean on()
	{
		return AiLife.humanTargets();
	}

	/** life.ini HuntSearchRange, game units: how far the bot looks for a monster. */
	static int range()
	{
		return AiLife.huntSearchRange();
	}

	// ---------------------------------------------------------------- the habit

	static Habit habit(String name, AiPersona.Traits t)
	{
		return new Habit((t.aggression() >= BRAZEN_AGGRESSION) && (t.honor() <= BRAZEN_HONOR), t.sociability() >= HELPER_SOCIABILITY, name.toLowerCase(Locale.ROOT).hashCode() * 7919L);
	}

	/** The bot's own factor on the distance of a monster, {@value #SPREAD_MIN}..{@value #SPREAD_MAX}: fixed for the pair, even over the pairs. */
	static double spread(long seed, int mobId)
	{
		return SPREAD_MIN + ((SPREAD_MAX - SPREAD_MIN) * fixed(seed, mobId));
	}

	/** The draw of the pair "bot - monster", 0..1: the same on every call, even over the pairs. */
	private static double fixed(long seed, int mobId)
	{
		long z = seed ^ (mobId * 0x9E3779B97F4A7C15L);
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		z ^= z >>> 31;
		return (z >>> 11) * 0x1.0p-53;
	}

	/**
	 * ADR-0108 (owner quiz 24.12, round 3: "an ordinary bot is now and then drawn to a taken one too"): this bot is drawn to this monster of
	 * another bot. Fixed for the pair - the autoplay's socket asks again every 700 ms and must get the same answer.
	 */
	static boolean drawn(long seed, int mobId)
	{
		return fixed(seed ^ DRAWN_SALT, mobId) < DRAWN_CHANCE;
	}

	/** The weight of a candidate: its distance by the bot's own eye, plus the bonuses (negative) and the crowd around it. */
	static double weight(double dist, double extra, long seed, int mobId)
	{
		return (dist * spread(seed, mobId)) + extra;
	}

	// ---------------------------------------------------------------- may it be taken

	/** A melee bot and a stranger's monster that others finish before it gets there. */
	static boolean late(double hp, double dist, boolean ranged)
	{
		return !ranged && (hp < LATE_HP) && (dist > LATE_RANGE);
	}

	/**
	 * ADR-0108 (owner quiz 24.12, round 3): a helper helps its own side whenever it can; another bot's monster - the brazen one and the one drawn
	 * to it ({@link #drawn}) like a free one, the others as the last resort; a living player's - the brazen one only.
	 * @param hp the monster's HP share 0..1; {@code ranged} - the bot hits from a distance (AiTactics.hasRanged)
	 */
	static Access access(Held held, Habit habit, double hp, double dist, boolean ranged, int mobId)
	{
		return switch (held)
		{
			case FREE, MINE -> Access.OPEN;
			case MATE -> habit.helper() ? Access.OPEN : Access.NO;
			case BOT -> late(hp, dist, ranged) ? Access.NO : habit.brazen() || drawn(habit.seed(), mobId) ? Access.OPEN : Access.LAST;
			case PLAYER -> habit.brazen() && !late(hp, dist, ranged) ? Access.OPEN : Access.NO;
			case CLOSED -> Access.NO;
		};
	}

	/**
	 * ADR-0108 (owner quiz 24.12, round 3: "the brazen one now and then strikes not the monster but the one who took it"): only a loner (in no
	 * party) and not stronger than the bot.
	 * @param roll 0..1
	 */
	static boolean strikes(Habit habit, boolean loner, int myLevel, int hisLevel, double roll)
	{
		return habit.brazen() && loner && (hisLevel <= myLevel) && (roll < STRIKE_CHANCE);
	}

	// ---------------------------------------------------------------- the choice

	/**
	 * One of the best reachable candidates: the groups in the order free / not below the level, free / lower, taken / not below, taken / lower;
	 * inside the first group with a reachable one - among up to {@value #CHOICE} of nearly the same weight, by {@code roll}.
	 * @param reach the way check (dear: asked for at most {@value #CHECKS} high and {@value #CHECKS} lower candidates)
	 * @param roll 0..1
	 * @return the candidate, or {@code null}
	 */
	static Mob choose(List<Mob> mobs, IntPredicate reach, double roll)
	{
		final List<Mob> sorted = new ArrayList<>(mobs);
		sorted.sort(ORDER);
		final List<Mob> best = new ArrayList<>(CHOICE);
		int highChecked = 0;
		int lowChecked = 0;
		for (Mob m : sorted)
		{
			if (m.access() == Access.NO)
			{
				continue;
			}
			if (!best.isEmpty())
			{
				final Mob first = best.get(0);
				if ((best.size() >= CHOICE) || (first.access() != m.access()) || (first.high() != m.high()) || ((m.weight() - first.weight()) > CHOICE_WINDOW))
				{
					break;
				}
			}
			if (m.high() ? (highChecked++ >= CHECKS) : (lowChecked++ >= CHECKS))
			{
				continue;
			}
			if (reach.test(m.id()))
			{
				best.add(m);
			}
		}
		return best.isEmpty() ? null : best.get(rank(best.size(), roll));
	}

	/** Which of {@code size} (1..{@value #CHOICE}) reachable candidates the roll 0..1 falls on. */
	static int rank(int size, double roll)
	{
		double sum = 0;
		for (int i = 0; i < size; i++)
		{
			sum += CHANCES[i];
		}
		double at = roll * sum;
		for (int i = 0; i < (size - 1); i++)
		{
			at -= CHANCES[i];
			if (at < 0)
			{
				return i;
			}
		}
		return size - 1;
	}

	// ---------------------------------------------------------------- the claims (the clock comes from the caller: the harness runs its own)

	/** The bot runs to the monster: its claim for {@value #CLAIM_MS} ms (its own one is renewed). @return {@code false} - another bot has a live one */
	static boolean claim(int mobId, String owner, long now)
	{
		if (now >= _nextSweep)
		{
			_nextSweep = now + CLAIM_MS;
			CLAIMS.values().removeIf(c -> c.until() <= now);
		}
		final Claim mine = new Claim(owner, now + CLAIM_MS);
		return CLAIMS.compute(mobId, (k, c) -> (c == null) || (c.until() <= now) || c.owner().equals(owner) ? mine : c) == mine;
	}

	/** @return the other bot that runs to the monster, or {@code null} (nobody, or {@code me}) */
	static String holder(int mobId, String me, long now)
	{
		final Claim c = CLAIMS.get(mobId);
		if (c == null)
		{
			return null;
		}
		if (c.until() <= now)
		{
			CLAIMS.remove(mobId, c);
			return null;
		}
		return c.owner().equals(me) ? null : c.owner();
	}

	/** The bot's own claim ends (dead, taken, given up); another bot's one stays. */
	static void release(int mobId, String owner)
	{
		CLAIMS.computeIfPresent(mobId, (k, c) -> c.owner().equals(owner) ? null : c);
	}

	/** The number of the claims kept (the harness: nothing leaks). */
	static int claims()
	{
		return CLAIMS.size();
	}

	/** The harness starts its clock anew. */
	static void forget()
	{
		CLAIMS.clear();
		_nextSweep = 0;
	}

	// ---------------------------------------------------------------- the kept choice

	/** The choice of one bot, kept until it is over, lost or stalled. Written by the hunt tick, read by the autoplay's thread too. */
	static final class Hold
	{
		/** Taken as the last resort ({@link Access#LAST}): somebody else on it is no reason to leave it. */
		private final boolean _taken;
		/** It fights the bot: finished whatever happens. */
		private volatile boolean _mine;
		/** The bot has seen it close in a straight line: the autoplay may be given it. */
		private volatile boolean _seen;
		private volatile long _until;
		private double _best;
		private long _bestAt;
		private long _stepAt;

		Hold(boolean taken, double dist, long now)
		{
			_taken = taken;
			_until = now + CLAIM_MS;
			_best = dist;
			_bestAt = now;
			_stepAt = now;
		}

		void mine()
		{
			_mine = true;
		}

		boolean isMine()
		{
			return _mine;
		}

		void see()
		{
			_seen = true;
		}

		boolean isSeen()
		{
			return _seen;
		}

		void renew(long now)
		{
			_until = now + CLAIM_MS;
		}

		boolean over(long now)
		{
			return now >= _until;
		}

		/** Another one has it now and the bot may not go on: never for one that fights the bot already. */
		boolean lost(Access now)
		{
			return !_mine && ((now == Access.NO) || ((now == Access.LAST) && !_taken));
		}

		/** A hunt tick on the way ({@code fights} - the bot hits it already). @return {@code true} - no progress for {@value #STALL_MS} ms */
		boolean stalled(double dist, boolean fights, long now)
		{
			final boolean paused = (now - _stepAt) > STALL_GAP_MS;
			_stepAt = now;
			if (fights || paused || (dist <= (_best - STALL_STEP)))
			{
				_best = Math.min(_best, dist);
				_bestAt = now;
				return false;
			}
			return (now - _bestAt) >= STALL_MS;
		}
	}
}
