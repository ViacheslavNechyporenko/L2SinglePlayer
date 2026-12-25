/*
 * Part of the L2 AI bots module. Logic only: no calls of the core besides getters of Player / Party / Monster; deeds go through AiHunt.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;

/**
 * ADR-0131 (user 26.12, run 25.12 23:57: Shyslassys of Trial of the Challenger is one for the world and respawns in 180 s, the bots left
 * after 90 s "no monsters here", 17 of them gave the quest up, 18 stood there at once and fought each other): the queue at a quest monster
 * that is only one or two for the world.
 * <ul>
 * <li>everybody waits for the respawn, however long the queue is; the quest's timers and the watchdog wait too ({@link AiHunt#inQueue});</li>
 * <li>the one who came first hits the monster, the others leave it alone ({@link #handsOff}); so does a bot that needs nothing of it;</li>
 * <li>they stand in a line, {@value #STEP} apart, away from the monster ({@link #slots}); no fights inside the queue ({@link #together}).</li>
 * </ul>
 */
final class AiQuestQueue
{
	/** A place with at most this many of the quest's monsters in the world has a queue. */
	static final int FEW = 2;
	/** One behind another at this distance (user 26.12). */
	static final int STEP = 50;
	/** The first one stands this far from the monster's spawn. */
	static final int FIRST = 150;
	/** The line stays within this distance of the spawn (inside the hunting place, AiRoutes.IN_SPOT). */
	static final int REACH = 1200;
	static final int MAX_SLOTS = 60;
	/** Seen here within this time - stands in the queue now (the hunt ticks every 3 s). */
	static final long ACTIVE_MS = 10_000;
	/** Away longer (a death, a trip) - the place in the queue is lost. */
	static final long AWAY_MS = 3 * 60_000L;
	/** Nobody has seen the monster alive for this long (the longest respawn of such a monster is 15 min) - it is not there. */
	static final long NO_MOB_MS = 35 * 60_000L;
	/** The first one has the monster in sight and does not get to it for this long - goes to the end of the queue. */
	static final long STUCK_MS = 3 * 60_000L;
	/** The monster on a bot whose turn it is not: it strikes back only below this part of its HP. */
	static final double STRIKE_BACK_HP = 0.4;

	/** The order of the queue, on the caller's clock. */
	static final class Line
	{
		private final Map<String, Long> _seen = new LinkedHashMap<>();
		private long _mobAt;

		/** The bot is here: keeps its place or takes the last one. @return its place among those who are here, 0 - its turn */
		synchronized int touch(String bot, long now)
		{
			_seen.values().removeIf(at -> (now - at) > AWAY_MS);
			if (_seen.isEmpty())
			{
				_mobAt = now; // A new queue: the clock of "no monster" starts.
			}
			_seen.put(bot, now); // An old key keeps its order.
			return active(now).indexOf(bot);
		}

		synchronized void leave(String bot)
		{
			_seen.remove(bot);
		}

		synchronized void toEnd(String bot, long now)
		{
			_seen.remove(bot);
			_seen.put(bot, now);
		}

		/** Those who stand here now, in their order. */
		synchronized List<String> active(long now)
		{
			final List<String> out = new ArrayList<>();
			for (Map.Entry<String, Long> e : _seen.entrySet())
			{
				if ((now - e.getValue()) <= ACTIVE_MS)
				{
					out.add(e.getKey());
				}
			}
			return out;
		}

		/** Whose turn it is, {@code null} - nobody is here. */
		synchronized String head(long now)
		{
			final List<String> here = active(now);
			return here.isEmpty() ? null : here.get(0);
		}

		synchronized void sawMob(long now)
		{
			_mobAt = now;
		}

		synchronized boolean noMob(long now)
		{
			return (now - _mobAt) > NO_MOB_MS;
		}

		// The places on the ground, found once.
		private volatile int[][] _slots;
	}

	/** The walk of the geodata: from a point one step on. */
	interface Ground
	{
		int z(int x, int y, int z);

		boolean walks(int x, int y, int z, int tx, int ty, int tz);
	}

	/** Monster id -> its queue (every monster of the step leads to the same one). A monster stays here for good: it is never just prey. */
	private static final Map<Integer, Line> LINES = new ConcurrentHashMap<>();

	private AiQuestQueue()
	{
	}

	/** Pure: {@code spawns} - how many monsters of the step the world has. */
	static boolean few(int spawns)
	{
		return (spawns > 0) && (spawns <= FEW);
	}

	/** The queue of these quest monsters, {@code null} - there are enough of them. */
	static Line of(Set<Integer> mobs)
	{
		if (mobs.isEmpty())
		{
			return null;
		}
		int first = Integer.MAX_VALUE;
		int spawns = 0;
		for (int id : mobs)
		{
			spawns += AiKb.spawnTotal(id);
			first = Math.min(first, id);
		}
		if (!few(spawns))
		{
			return null;
		}
		final Line line = LINES.computeIfAbsent(first, k -> new Line());
		for (int id : mobs)
		{
			LINES.putIfAbsent(id, line);
		}
		return line;
	}

	/**
	 * Pure: who leaves the monster alone.
	 * @param turn it is the turn of the bot or of its party
	 * @param queue somebody waits for the monster
	 * @param onMe the monster fights the bot
	 */
	static boolean leaves(boolean turn, boolean queue, boolean onMe, double hp)
	{
		return !turn && !(onMe && (!queue || (hp < STRIKE_BACK_HP)));
	}

	/** Asked by {@link AiQuestMates#handsOff}, so by every choice of a target: the monster belongs to the first one of its queue. */
	static boolean handsOff(Player me, Creature c)
	{
		final Line line = !(c instanceof Monster m) ? null : LINES.get(m.getId());
		if ((line == null) || (me == null))
		{
			return false;
		}
		final AiBotManager bots = AiBotManager.getInstance();
		if (!bots.isBot(me) || AiCraftLab.isLab(me.getName()) || AiQuestLab.is(me.getName()))
		{
			return false;
		}
		final String head = line.head(System.currentTimeMillis());
		boolean turn = me.getName().equals(head);
		if (me.isInParty())
		{
			for (Player o : new ArrayList<>(me.getParty().getMembers()))
			{
				if (!bots.isBot(o))
				{
					return false; // A living player's party helps him, whatever he hits.
				}
				turn |= o.getName().equals(head);
			}
		}
		final Creature victim = AiBot.victimOf((Monster) c);
		return leaves(turn, head != null, (victim != null) && (victim.asPlayer() == me), me.getCurrentHp() / Math.max(1, me.getMaxHp()));
	}

	/** Both stand in the same queue now: they do not fight, whatever called them to it (AiCursed.truce, AiRival). */
	static boolean together(Player a, Player b)
	{
		if ((a == null) || (b == null) || (a == b) || LINES.isEmpty())
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		for (Line line : Set.copyOf(LINES.values()))
		{
			final List<String> here = line.active(now);
			if (here.contains(a.getName()) && here.contains(b.getName()))
			{
				return true;
			}
		}
		return false;
	}

	/** The place on the ground of the {@code place}-th bot; more bots than places - the last ones share the end of the line. */
	static int[] slot(Line line, int[] spot, int place, Ground ground)
	{
		int[][] slots = line._slots;
		if (slots == null)
		{
			slots = slots(spot[0], spot[1], spot[2], ground);
			line._slots = slots;
		}
		return slots.length == 0 ? null : slots[Math.min(place, slots.length - 1)];
	}

	/** Pure (the ground given): the longest line of places {x, y, z} from the spawn, {@value #STEP} apart, bending where the ground does. */
	static int[][] slots(int x, int y, int z, Ground ground)
	{
		List<int[]> best = List.of();
		for (int h = 0; h < 360; h += 15)
		{
			final List<int[]> line = line(x, y, z, h, ground);
			if (line.size() > best.size())
			{
				best = line;
			}
			if (best.size() >= MAX_SLOTS)
			{
				break;
			}
		}
		return best.toArray(new int[0][]);
	}

	private static List<int[]> line(int x, int y, int z, double heading, Ground ground)
	{
		final List<int[]> out = new ArrayList<>();
		// From the spawn to the first place in steps too: the ground's height is followed.
		int[] at = {x, y, z};
		for (int d = 0; d < FIRST; d += STEP)
		{
			at = step(at, heading, ground);
			if (at == null)
			{
				return out;
			}
		}
		out.add(at);
		double h = heading;
		while (out.size() < MAX_SLOTS)
		{
			int[] next = null;
			for (int turn = 0; (turn <= 100) && (next == null); turn += 20)
			{
				for (int side = turn == 0 ? 1 : -1; side <= 1; side += 2)
				{
					final int[] p = step(at, h + (turn * side), ground);
					if ((p != null) && fits(p, x, y, out))
					{
						next = p;
						h += turn * side;
						break;
					}
				}
			}
			if (next == null)
			{
				break;
			}
			out.add(next);
			at = next;
		}
		return out;
	}

	private static int[] step(int[] from, double heading, Ground ground)
	{
		final int x = from[0] + (int) Math.round(Math.cos(Math.toRadians(heading)) * STEP);
		final int y = from[1] + (int) Math.round(Math.sin(Math.toRadians(heading)) * STEP);
		final int z = ground.z(x, y, from[2]);
		return ground.walks(from[0], from[1], from[2], x, y, z) && ground.walks(x, y, z, from[0], from[1], from[2]) ? new int[] {x, y, z} : null;
	}

	/** Not at the monster, not out of the place, not on another place of the line. */
	private static boolean fits(int[] p, int x, int y, List<int[]> line)
	{
		final double d = Math.hypot(p[0] - x, p[1] - y);
		if ((d < (FIRST - 5)) || (d > REACH))
		{
			return false;
		}
		for (int[] o : line)
		{
			if (Math.hypot(p[0] - o[0], p[1] - o[1]) < (STEP - 3))
			{
				return false;
			}
		}
		return true;
	}
}
