/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0117 (owner 25.12): the vulnerable supports - Cleric, Bishop, Cardinal, Prophet, Hierophant, Elven Oracle, Elven Elder, Eva's Saint,
 * Shillien Oracle, Shillien Elder, Shillien Saint. Alone and losing, such a bot does not fight: it stops the monster with a skill that is
 * likely to land and reads its scroll, or runs away from the monster's spawn (a monster gives up life.ini MobChaseRange from it) past
 * the aggressive monsters, and after 90 s of that leaves the game and comes back. In a party it kites and waits for its fighters, and
 * raises one when all of them are down.
 * Body file (CLAUDE.md 2.3): core calls allowed - World, the geodata, a monster's spawn and aggro, skills.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.entity.spawns.Spawn;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.mechanics.skill.Skill;

/**
 * The vulnerable supports (ADR-0117, ARCHITECTURE 18zzzv; owner quiz 25.12). The self-sufficient supports - Warlock, Elemental Summoner,
 * Blade Dancer, Sword Singer, Warcryer, Overlord and their first professions - are not here: they fight as before.
 * <ul>
 * <li><b>Alone, losing</b> ({@link #losing}: below half of its HP, below 70 % with two monsters on it) or wanting to read a scroll with
 * monsters on it - {@link #step}: every monster on it stopped (asleep, stunned, paralyzed; rooted and out of its reach) - it reads now;
 * a stopping skill that lands with {@value #STOP_LAND} %+ on a monster of this level - cast, running between the casts; no such skill -
 * it runs ({@link #runPoint}); {@value #RELOG_AFTER_MS} ms of that - it leaves the game, comes back and reads at once (AiBot.relog).</li>
 * <li><b>In a party</b>: it kites the monster on it whatever its speed (AiTacticsKite) and is healed as before; every fighter of the
 * party down ({@link #fightersDown}) - it raises one even with a monster on it (AiRevive.resTick).</li>
 * </ul>
 */
final class AiFrail
{
	/** Cleric, Bishop, Cardinal; Prophet, Hierophant; Elven Oracle, Elven Elder, Eva's Saint; Shillien Oracle, Shillien Elder, Shillien Saint. */
	static final Set<Integer> CLASSES = Set.of(15, 16, 97, 17, 98, 29, 30, 105, 42, 43, 112);
	/** Owner quiz 25.12 "when it loses": alone it leaves below this share of its HP, with {@value #PACK}+ monsters on it - below {@value #PANIC_HP_PACK}. */
	static final double PANIC_HP = 0.5;
	static final double PANIC_HP_PACK = 0.7;
	static final int PACK = 2;
	/** "A skill that lands with a high chance on a monster of this level": the expected chance in % (AiTacticsOdds.landChance). */
	static final double STOP_LAND = 50;
	/** Owner 25.12 "within 1-2 minutes": this long with monsters on it - the bot leaves the game and comes back. */
	static final long RELOG_AFTER_MS = 90_000;
	/** A rooted monster is left behind by its reach and this much more. */
	static final int SAFE_GAP = 150;
	/** How far the monsters on a running support are looked for (a monster that fell behind still comes), and the aggressive ones on its way. */
	static final int LOOK = 2500;
	/** One leg of the run; a shorter one when the long one has no straight way. */
	static final int[] RUN_STEPS =
	{
		1500,
		800
	};
	private static final int DIRECTIONS = 16;
	/** An aggressive monster's circle is its aggro range and this much more. */
	static final int AGGRO_MARGIN = 150;
	/** What a leg through the circle of an aggressive monster costs, game units of the way away from the spawn. */
	static final double AGGRO_COST = 3000;
	/** A party's fighter farther than this is no help. */
	static final int FIGHTER_NEAR = 2500;
	/** The lists of kb\class_combat.json that stop a monster, the surest first. */
	private static final String[] STOPS =
	{
		"sleep",
		"paralyze",
		"stun",
		"root",
		"fear"
	};

	private AiFrail()
	{
	}

	static boolean isClass(int classId)
	{
		return CLASSES.contains(classId);
	}

	static boolean is(Player p)
	{
		return (p != null) && isClass(p.getPlayerClass().getId());
	}

	/** A vulnerable support out of a party. */
	static boolean alone(Player p)
	{
		return is(p) && !p.isInParty();
	}

	/** Pure: a vulnerable support alone leaves the fight now. */
	static boolean losing(int attackers, double hp)
	{
		return (attackers > 0) && ((hp < PANIC_HP) || ((attackers >= PACK) && (hp < PANIC_HP_PACK)));
	}

	/** Pure: the monster cannot reach the bot while it reads - it cannot act at all, or cannot move and the bot is out of its reach. */
	static boolean stopped(boolean cannotAct, boolean cannotMove, double distance, int reach)
	{
		return cannotAct || (cannotMove && (distance > (reach + SAFE_GAP)));
	}

	/** What the bot does this tick. */
	enum Move
	{
		/** Every monster on it is stopped - it reads. */
		SAFE,
		/** A stopping skill is being cast. */
		CAST,
		RUN,
		/** It leaves the game and comes back. */
		RELOG
	}

	/** Pure: the order of the rule. */
	static Move decide(boolean allStopped, boolean casting, long ranMs)
	{
		return allStopped ? Move.SAFE : casting ? Move.CAST : ranMs >= RELOG_AFTER_MS ? Move.RELOG : Move.RUN;
	}

	/**
	 * One tick with monsters on a vulnerable support that is alone (AiHunt.clearChasers). A stopping skill found is cast here.
	 * @param on the monsters on it, not empty
	 * @param ranMs how long it has been getting rid of them
	 */
	static Move step(AiBot bot, Player me, List<Monster> on, long ranMs)
	{
		boolean all = true;
		Monster free = null;
		double freeD = Double.MAX_VALUE;
		for (Monster m : on)
		{
			final double d = me.calculateDistance2D(m);
			final boolean held = AiTactics.held(m);
			if (stopped(m.isSleeping() || m.isStunned() || m.isParalyzed(), held, d, AiTacticsKite.reach(m)))
			{
				continue;
			}
			all = false;
			if (!held && (d < freeD))
			{
				free = m;
				freeD = d;
			}
		}
		boolean casting = me.isCastingNow();
		if (!all && !casting && (free != null) && !me.isMovementDisabled())
		{
			final Skill s = stop(bot, me, free, freeD);
			if (s != null)
			{
				me.setTarget(free);
				me.useMagic(s, false, false);
				AiTacticsOdds.noteTry(bot, free, s);
				casting = true;
				AiDebugLog.log(bot.getName(), "COMBAT", "support alone: " + s.getName() + " on " + free.getName() + " (" + (int) AiTacticsOdds.landChance(me, free, s) + "%), " + on.size() + " monster(s) on it");
			}
		}
		return decide(all, casting, ranMs);
	}

	/** A ready skill that stops this monster with {@value #STOP_LAND} %+ (sleep, paralysis, stun, root, fear), or {@code null}. */
	static Skill stop(AiBot bot, Player me, Monster target, double distance)
	{
		final AiTactics.Profile pr = AiTactics.profile(me);
		for (String list : STOPS)
		{
			final Skill s = AiTacticsPlan.pick(bot, me, pr.list(list), target, x -> !AiTactics.has(target, x) && ((x.getCastRange() <= 0) || (distance <= (x.getCastRange() + 100))) && (AiTacticsOdds.landChance(me, target, x) >= STOP_LAND));
			if (s != null)
			{
				return s;
			}
		}
		return null;
	}

	/** The monsters on the bot within {@value #LOOK} (a running support looks farther back than AiHunt.CHASE_RANGE). */
	static List<Monster> chasers(Player me)
	{
		return World.getVisibleObjectsInRange(me, Monster.class, LOOK, m -> AiBot.onMe(m, me));
	}

	/**
	 * The next leg of the run: one of {@value #DIRECTIONS} directions, a straight walk by the geodata (the walls of the map editor too),
	 * not towards the edge of the world - the one that takes the bot farthest from the spawns of the monsters on it and from them, and
	 * not through the circle of an aggressive monster ({@link #choose}).
	 * @return {x, y, z}, or {@code null} - no straight way anywhere
	 */
	static int[] runPoint(Player me)
	{
		final List<Monster> on = chasers(me);
		final double[][] spawns = new double[on.size()][];
		final double[][] mobs = new double[on.size()][];
		for (int i = 0; i < on.size(); i++)
		{
			final Monster m = on.get(i);
			final Spawn spawn = m.getSpawn();
			mobs[i] = new double[]
			{
				m.getX(),
				m.getY()
			};
			spawns[i] = spawn == null ? mobs[i] : new double[]
			{
				spawn.getX(),
				spawn.getY()
			};
		}
		final List<double[]> circles = new ArrayList<>();
		for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, LOOK, m -> !m.isAlikeDead() && m.isAggressive() && (m.getAggroRange() > 0) && !AiBot.onMe(m, me)))
		{
			circles.add(new double[]
			{
				m.getX(),
				m.getY(),
				m.getAggroRange() + AGGRO_MARGIN
			});
		}
		final double[][] aggro = circles.toArray(new double[0][]);
		final GeoEngine geo = GeoEngine.getInstance();
		final boolean walls = AiWalls.any();
		final int x0 = me.getX();
		final int y0 = me.getY();
		final int z0 = me.getZ();
		for (int step : RUN_STEPS)
		{
			final double[][] cand = new double[DIRECTIONS][];
			final boolean[] ok = new boolean[DIRECTIONS];
			final int[] zs = new int[DIRECTIONS];
			for (int i = 0; i < DIRECTIONS; i++)
			{
				final double a = (2 * Math.PI * i) / DIRECTIONS;
				final int x = x0 + (int) (Math.cos(a) * step);
				final int y = y0 + (int) (Math.sin(a) * step);
				cand[i] = new double[]
				{
					x,
					y
				};
				if (!AiMove.edgeSafe(x0, y0, x, y) || !geo.hasGeo(x, y))
				{
					continue;
				}
				zs[i] = geo.getHeight(x, y, z0);
				ok[i] = geo.canMoveToTarget(x0, y0, z0, x, y, zs[i], me.getInstanceId()) && (!walls || !AiWalls.crosses(x0, y0, z0, x, y, zs[i]));
			}
			final int best = choose(x0, y0, cand, ok, spawns, mobs, aggro);
			if (best >= 0)
			{
				return new int[]
				{
					(int) cand[best][0],
					(int) cand[best][1],
					zs[best]
				};
			}
		}
		return null;
	}

	/**
	 * Pure: the best of the candidate points - the gain in the distance from the nearest spawn of a chaser, half the gain in the
	 * distance from the nearest chaser, minus {@value #AGGRO_COST} for every aggressive monster's circle the leg crosses.
	 * @param cand the points {x, y}
	 * @param ok which of them can be walked to
	 * @param spawns the spawns of the monsters on the bot {x, y}
	 * @param mobs those monsters {x, y}
	 * @param aggro the other aggressive monsters {x, y, radius}
	 * @return the index, -1 - none can be walked to
	 */
	static int choose(double x, double y, double[][] cand, boolean[] ok, double[][] spawns, double[][] mobs, double[][] aggro)
	{
		final double fromSpawn = nearest(x, y, spawns);
		final double fromMob = nearest(x, y, mobs);
		int best = -1;
		double bestScore = 0;
		for (int i = 0; i < cand.length; i++)
		{
			if (!ok[i])
			{
				continue;
			}
			double score = (nearest(cand[i][0], cand[i][1], spawns) - fromSpawn) + (0.5 * (nearest(cand[i][0], cand[i][1], mobs) - fromMob));
			for (double[] c : aggro)
			{
				if (toSegment(c[0], c[1], x, y, cand[i][0], cand[i][1]) < c[2])
				{
					score -= AGGRO_COST;
				}
			}
			if ((best < 0) || (score > bestScore))
			{
				best = i;
				bestScore = score;
			}
		}
		return best;
	}

	private static double nearest(double x, double y, double[][] points)
	{
		double best = Double.MAX_VALUE;
		for (double[] p : points)
		{
			best = Math.min(best, Math.hypot(p[0] - x, p[1] - y));
		}
		return points.length == 0 ? 0 : best;
	}

	/** Pure: the distance from a point to a segment. */
	static double toSegment(double px, double py, double ax, double ay, double bx, double by)
	{
		final double dx = bx - ax;
		final double dy = by - ay;
		final double len = (dx * dx) + (dy * dy);
		final double t = len <= 0 ? 0 : Math.max(0, Math.min(1, (((px - ax) * dx) + ((py - ay) * dy)) / len));
		return Math.hypot(px - (ax + (t * dx)), py - (ay + (t * dy)));
	}

	/**
	 * Owner 25.12 ("in a party, all the damage dealers dead - try to raise at least one"): the party has a dead fighter and no live one
	 * within {@value #FIGHTER_NEAR}. A fighter is any member that is not a vulnerable support.
	 */
	static boolean fightersDown(Player me)
	{
		final Party party = me.getParty();
		if (party == null)
		{
			return false;
		}
		final List<Boolean> dead = new ArrayList<>();
		for (Player p : party.getMembers())
		{
			if ((p != me) && !is(p) && (p.isDead() || (me.calculateDistance2D(p) <= FIGHTER_NEAR)))
			{
				dead.add(p.isDead());
			}
		}
		return fightersDown(dead);
	}

	/** Pure: the fighters of the party near the bot - {@code true} dead; at least one, and every one dead. */
	static boolean fightersDown(List<Boolean> dead)
	{
		return !dead.isEmpty() && !dead.contains(Boolean.FALSE);
	}
}
