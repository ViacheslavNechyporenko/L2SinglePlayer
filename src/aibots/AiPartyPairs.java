/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0108 (owner quiz 24.12, round 3: "a party of bots splits into pairs - a tank or a melee one with a mage or an archer, every pair its own
 * monster near the leader; done - they help the next pair with a tough one, else take a new one"): who is in a pair with whom, when the
 * party splits, which monster a pair hits, and the board the members read it from.
 * Logic file (CLAUDE.md 2.3): no core calls and no core classes - AiHunt (the body) gathers the facts, looks for the monsters and is the only
 * writer; the clock comes from the caller (the harness runs its own).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.IntToDoubleFunction;

/**
 * The hunt tick of the leader bot makes the pairs ({@link #pairs}), asks whether to split ({@link #splits}), plans ({@link #plan}) and publishes
 * a {@link Board}; the other members only read it ({@link #mobOf}, {@link #assigned}). A board nobody has renewed for {@value #STALE_MS} ms (the
 * leader sits, loots, is dead) does not exist for the readers: the party hits the leader's target as without the pairs. A healer and a buffer
 * are in no pair - they stay with the leader.
 */
final class AiPartyPairs
{
	/** From this many fighters (no healers and buffers) a party splits. */
	static final int SPLIT_FIGHTERS = 4;
	/** Game units: a pair's own monster is looked for this close to the leader. */
	static final int PAIR_RANGE = 900;
	/** Game units: a member farther from the leader is in no pair; a monster farther away is not hit by a pair. */
	static final int LEASH = 1500;
	/** A monster fought this long (ms) ... */
	static final long TOUGH_MS = 15_000;
	/** ... and still with more than this share of its HP (0..1) is a tough one: a free pair helps with it. */
	static final double TOUGH_HP = 0.30;
	/** A board not renewed this long (ms; the hunt tick is 3 s) is none. */
	static final long STALE_MS = 10_000;
	/** The leader looks for a monster for a pair at most this often (ms). */
	static final long SEARCH_GAP_MS = 2_000;

	enum Role
	{
		MELEE,
		RANGED,
		SUPPORT
	}

	/** A living bot of the party near the leader (object id). */
	record Member(int id, Role role, boolean leader)
	{
	}

	/** What the members read: when it was made (ms), member -> its monster, monster -> since when it is hit (ms); the leader's own one is in too. */
	record Board(long at, Map<Integer, Integer> mobOf, Map<Integer, Long> since)
	{
		Board
		{
			mobOf = Map.copyOf(mobOf);
			since = Map.copyOf(since);
		}
	}

	/** The pairs (the first one - the leader's), the monster of each (0 - none: it hits the leader's one), since when, the pair that needs a new one (-1 - none). */
	record Plan(List<List<Integer>> pairs, List<Integer> mobs, Map<Integer, Long> since, int needs)
	{
		/** The pair that needs a new monster gets it. */
		Plan with(int mob, long now)
		{
			if ((needs < 0) || (mob == 0))
			{
				return this;
			}
			final List<Integer> given = new ArrayList<>(mobs);
			given.set(needs, mob);
			final Map<Integer, Long> clocks = new HashMap<>(since);
			clocks.putIfAbsent(mob, now);
			return new Plan(pairs, given, clocks, -1);
		}

		Board board(long now)
		{
			final Map<Integer, Integer> of = new HashMap<>();
			for (int k = 0; k < pairs.size(); k++)
			{
				if (mobs.get(k) != 0)
				{
					for (int member : pairs.get(k))
					{
						of.put(member, mobs.get(k));
					}
				}
			}
			return new Board(now, of, since);
		}
	}

	/** Object id of the leader -> his board. */
	private static final Map<Integer, Board> BOARDS = new ConcurrentHashMap<>();

	private AiPartyPairs()
	{
	}

	/** life.ini PartyPairs: the parties of bots split into pairs. */
	static boolean on()
	{
		return AiLife.partyPairs();
	}

	// ---------------------------------------------------------------- the pairs

	/**
	 * The pairs of the party, the leader's first (the leader a healer / buffer - the first pair is the one that hits his monster): a melee one with
	 * a ranged one, both by the id; what is left of one kind - two by two, the last one alone joins the last pair.
	 * @return the object ids of every pair, empty - fewer than {@value #SPLIT_FIGHTERS} fighters
	 */
	static List<List<Integer>> pairs(List<Member> members)
	{
		final TreeSet<Integer> melee = new TreeSet<>();
		final TreeSet<Integer> ranged = new TreeSet<>();
		Member leader = null;
		for (Member m : members)
		{
			if (m.role() == Role.SUPPORT)
			{
				continue;
			}
			if (m.leader())
			{
				leader = m;
				continue;
			}
			(m.role() == Role.MELEE ? melee : ranged).add(m.id());
		}
		if ((melee.size() + ranged.size() + (leader == null ? 0 : 1)) < SPLIT_FIGHTERS)
		{
			return List.of();
		}
		final List<List<Integer>> out = new ArrayList<>();
		if (leader != null)
		{
			final TreeSet<Integer> same = leader.role() == Role.MELEE ? melee : ranged;
			final TreeSet<Integer> other = leader.role() == Role.MELEE ? ranged : melee;
			out.add(new ArrayList<>(List.of(leader.id(), (other.isEmpty() ? same : other).pollFirst())));
		}
		while (!melee.isEmpty() && !ranged.isEmpty())
		{
			out.add(new ArrayList<>(List.of(melee.pollFirst(), ranged.pollFirst())));
		}
		final TreeSet<Integer> left = melee.isEmpty() ? ranged : melee;
		while (left.size() >= 2)
		{
			out.add(new ArrayList<>(List.of(left.pollFirst(), left.pollFirst())));
		}
		if (!left.isEmpty())
		{
			out.get(out.size() - 1).add(left.pollFirst());
		}
		return out;
	}

	/**
	 * Why the party hits one target together, "" - it splits.
	 * @param pressedByOthers a monster that is nobody's on the board hits the party
	 */
	static String whyNot(int fighters, boolean livePlayer, boolean dungeon, boolean raid, boolean pressedByOthers)
	{
		return livePlayer ? "a living player in the party" : dungeon ? "a Seven Signs dungeon" : raid ? "a raid" : fighters < SPLIT_FIGHTERS ? "fewer than " + SPLIT_FIGHTERS + " fighters near" : pressedByOthers ? "monsters press the party" : "";
	}

	static boolean splits(int fighters, boolean livePlayer, boolean dungeon, boolean raid, boolean pressedByOthers)
	{
		return whyNot(fighters, livePlayer, dungeon, raid, pressedByOthers).isEmpty();
	}

	/** @param hp the share of its HP left, 0..1 */
	static boolean tough(long since, long now, double hp)
	{
		return ((now - since) >= TOUGH_MS) && (hp > TOUGH_HP);
	}

	// ---------------------------------------------------------------- the plan

	/**
	 * The monsters of the pairs now: the leader's pair - the leader's target; another pair - the one it had while that lives. A free pair helps
	 * with the tough monster hit the longest, else it needs a new one - one pair a plan, the rest hit the leader's monster meanwhile. The
	 * leader's own pair never "needs": he looks for his monster himself.
	 * @param pairs {@link #pairs}, not empty
	 * @param leaderMob the leader's target, 0 - none
	 * @param old the board before, {@code null} - none
	 * @param alive the monster of the id lives and may still be hit
	 * @param hp the share of its HP left, 0..1
	 */
	static Plan plan(List<List<Integer>> pairs, int leaderMob, Board old, IntPredicate alive, IntToDoubleFunction hp, long now)
	{
		final List<Integer> mobs = new ArrayList<>(pairs.size());
		final Map<Integer, Long> since = new HashMap<>();
		for (int k = 0; k < pairs.size(); k++)
		{
			final int mob = k == 0 ? ((leaderMob != 0) && alive.test(leaderMob) ? leaderMob : 0) : kept(pairs.get(k), old, alive);
			mobs.add(mob);
			if (mob != 0)
			{
				since.put(mob, old == null ? now : old.since().getOrDefault(mob, now));
			}
		}
		int needs = -1;
		for (int k = 0; k < pairs.size(); k++)
		{
			if (mobs.get(k) != 0)
			{
				continue;
			}
			final int tough = oldestTough(since, hp, now);
			if (tough != 0)
			{
				mobs.set(k, tough);
			}
			else if ((k > 0) && (needs < 0))
			{
				needs = k;
			}
		}
		return new Plan(pairs, mobs, since, needs);
	}

	private static int kept(List<Integer> pair, Board old, IntPredicate alive)
	{
		if (old != null)
		{
			for (int member : pair)
			{
				final int mob = old.mobOf().getOrDefault(member, 0);
				if ((mob != 0) && alive.test(mob))
				{
					return mob;
				}
			}
		}
		return 0;
	}

	private static int oldestTough(Map<Integer, Long> since, IntToDoubleFunction hp, long now)
	{
		int best = 0;
		for (Map.Entry<Integer, Long> e : since.entrySet())
		{
			if (!tough(e.getValue(), now, hp.applyAsDouble(e.getKey())))
			{
				continue;
			}
			// The same clock - the smaller id, so that the answer does not depend on the order of the map.
			if ((best == 0) || (e.getValue() < since.get(best)) || (e.getValue().equals(since.get(best)) && (e.getKey() < best)))
			{
				best = e.getKey();
			}
		}
		return best;
	}

	/** The pairs and their monsters in words (the debug line). */
	static String text(Plan plan, IntFunction<String> member, IntFunction<String> mob)
	{
		final StringBuilder sb = new StringBuilder();
		for (int k = 0; k < plan.pairs().size(); k++)
		{
			sb.append(k == 0 ? "" : "; ");
			String sep = "";
			for (int id : plan.pairs().get(k))
			{
				sb.append(sep).append(member.apply(id));
				sep = " + ";
			}
			final int id = plan.mobs().get(k);
			sb.append(" -> ").append(id == 0 ? (k == 0 ? "no monster yet" : "the leader's monster") : mob.apply(id));
		}
		return sb.toString();
	}

	// ---------------------------------------------------------------- the board

	/** The leader's new board; the boards nobody renews are swept out. */
	static void publish(int leaderId, Board board)
	{
		BOARDS.values().removeIf(b -> (board.at() - b.at()) >= STALE_MS);
		BOARDS.put(leaderId, board);
	}

	static void clear(int leaderId)
	{
		BOARDS.remove(leaderId);
	}

	/** The leader's board, {@code null} - none or not renewed for {@value #STALE_MS} ms. */
	static Board board(int leaderId, long now)
	{
		final Board b = BOARDS.get(leaderId);
		return (b == null) || ((now - b.at()) >= STALE_MS) ? null : b;
	}

	/** The monster of the member's pair, 0 - none (it hits the leader's one). */
	static int mobOf(int leaderId, int memberId, long now)
	{
		final Board b = board(leaderId, now);
		return b == null ? 0 : b.mobOf().getOrDefault(memberId, 0);
	}

	/** Some pair of the party (the leader's too) is on the monster. */
	static boolean assigned(int leaderId, int mobId, long now)
	{
		final Board b = board(leaderId, now);
		return (b != null) && b.since().containsKey(mobId);
	}

	/** The pairs of the party have a monster to hit. */
	static boolean busy(int leaderId, long now)
	{
		final Board b = board(leaderId, now);
		return (b != null) && !b.since().isEmpty();
	}

	/** The number of the boards kept (the harness: nothing leaks). */
	static int boards()
	{
		return BOARDS.size();
	}
}
