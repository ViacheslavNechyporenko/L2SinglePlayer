/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11e (user 18.11 quiz): pulls to the camp while part of a bot-led party sits restoring HP / MP.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * Core 18.11e - pulls to the camp (user 18.11: "part of the party sits for MP / HP, the warriors and mages with plenty of mana stand idle -
 * they could run, gather 1-2 monsters each, bring them a bit closer to the sitters and kill them, the leveling would be faster").
 * <ul>
 * <li><b>When</b>: a party led by a bot (a live player's party keeps "no fights of its own"), a member sits restoring HP / MP within
 * {@value #CAMP_RANGE} of the bot - the camp is where the sitters are.</li>
 * <li><b>Who</b> (quiz: "all fit fighters and mages"): not a healer / buffer, HP above {@value #FIT_HP}, MP above {@value #FIT_MP} - the bot
 * leader too (it does not sit waiting while fit).</li>
 * <li><b>How</b>: a monster within {@value #PULL_RADIUS} of the camp that nobody fights, of a fitting level, not taken by another puller;
 * the bot hits it; on it - a second one near (1-2 by aggression), then leads them to {@value #CAMP_NEAR} of the camp and kills them there,
 * then the next pull while somebody still sits.</li>
 * <li><b>A healer (or the only buffer) sits</b> (quiz: "yes, but 1 monster and carefully"): one monster, none with an aggressive one
 * within {@value #PACK_RANGE}, and no new pull below {@value #STOP_HP} of HP.</li>
 * </ul>
 */
final class AiPull
{
	static final double FIT_HP = 0.7;
	static final double FIT_MP = 0.5;
	static final double STOP_HP = 0.5;
	/** The sitters within this of the bot make the camp. */
	static final int CAMP_RANGE = 1200;
	/** The monsters pulled from at most this far from the camp (a leader farther than 1000 breaks the members' rest, AiGoals). */
	static final int PULL_RADIUS = 800;
	/** The monsters are killed within this of the camp. */
	static final int CAMP_NEAR = 300;
	/** The second monster within this of the puller. */
	static final int SECOND_RANGE = 500;
	/** Careful pulls: no aggressive monster within this of the one pulled. */
	static final int PACK_RANGE = 450;
	private static final long GO_MS = 25_000;
	private static final long BRING_MS = 12_000;
	private static final long KILL_MS = 60_000;

	private enum Phase
	{
		GO,
		BRING,
		KILL
	}

	private static final class State
	{
		Phase phase = Phase.GO;
		final List<Monster> mobs = new ArrayList<>();
		int want;
		boolean careful;
		long since = System.currentTimeMillis();
	}

	private static final Map<String, State> STATES = new ConcurrentHashMap<>();
	/** Monster object id -> the puller's name. */
	private static final Map<Integer, String> CLAIMS = new ConcurrentHashMap<>();

	private AiPull()
	{
	}

	/** @return {@code true} while the bot is in a pull (it has monsters to bring or kill) */
	static boolean active(AiBot bot)
	{
		return STATES.containsKey(bot.getName());
	}

	/** Fit to pull: alive, standing or able to, HP above {@value #FIT_HP}, MP above {@value #FIT_MP}, not a healer / buffer. */
	static boolean fit(Player me)
	{
		return (me != null) && !me.isDead() && !AiGroup.isHealer(me) && !AiGroup.isBuffer(me) && (me.getCurrentHp() > (me.getMaxHp() * FIT_HP)) && (me.getCurrentMp() > (me.getMaxMp() * FIT_MP));
	}

	/** The sitting party members near the bot (a bot-led managed party), or an empty list (Core 07.12b: a mystic sits up to its rest's AiMana.standAt). */
	private static List<Player> sitters(AiBot bot, Player me)
	{
		final List<Player> list = new ArrayList<>();
		if (!me.isInParty() || !bot.getGroup().isManaged() || !AiBotManager.getInstance().isBot(me.getParty().getLeader()))
		{
			return list;
		}
		for (Player m : me.getParty().getMembers())
		{
			if ((m != me) && !m.isDead() && m.isSitting() && !AiHunt.partyRested(m) && (me.calculateDistance3D(m) <= CAMP_RANGE))
			{
				list.add(m);
			}
		}
		return list;
	}

	/** A healer sits, or a buffer while no other buffer of the party stands. */
	private static boolean careful(Player me, List<Player> sitters)
	{
		for (Player s : sitters)
		{
			if (AiGroup.isHealer(s))
			{
				return true;
			}
			if (AiGroup.isBuffer(s))
			{
				boolean other = false;
				for (Player m : me.getParty().getMembers())
				{
					if ((m != s) && !m.isDead() && !m.isSitting() && AiGroup.isBuffer(m))
					{
						other = true;
					}
				}
				if (!other)
				{
					return true;
				}
			}
		}
		return false;
	}

	private static int[] center(List<Player> sitters)
	{
		long x = 0;
		long y = 0;
		long z = 0;
		for (Player s : sitters)
		{
			x += s.getX();
			y += s.getY();
			z += s.getZ();
		}
		final int n = Math.max(1, sitters.size());
		return new int[]
		{
			(int) (x / n),
			(int) (y / n),
			(int) (z / n)
		};
	}

	private static double dist(Creature c, int[] p)
	{
		return Math.hypot(c.getX() - p[0], c.getY() - p[1]);
	}

	/** A monster the bot may pull: alive, no raid, level -10..+3, nobody fights it, not claimed, not in a town. */
	private static boolean pullable(Monster m, Player me)
	{
		return !m.isAlikeDead() && !m.isRaid() && (m.getLevel() <= (me.getLevel() + 3)) && (m.getLevel() >= (me.getLevel() - 10)) && (Math.abs(m.getZ() - me.getZ()) < 400) && !m.isInsideZone(ZoneId.PEACE) && m.isAutoAttackable(me) && (AiBot.victimOf(m) == null) && !CLAIMS.containsKey(m.getObjectId());
	}

	private static boolean packNear(Monster m)
	{
		return World.getVisibleObjectsInRange(m, Monster.class, PACK_RANGE, o -> (o != m) && !o.isAlikeDead() && o.isAggressive()).size() > 0;
	}

	/**
	 * ADR-0101 (owner 23.12: "inside they pull 1-2, they never walk into the crowd of a room"): the leader of a party in a Seven Signs
	 * dungeon ({@code AiSignsCrew.careful}) does not take a monster with more free aggressive neighbours within {@code AiSignsCrew.CROWD_RANGE}
	 * than {@code AiSignsCrew.crowded} allows; a monster on the bot or on anybody already is never "a crowd" - it is fought anyway.
	 * AiHunt's target choice (findTarget, autoPlayTarget) asks it.
	 */
	static boolean crewCrowded(AiBot bot, Player me, Monster m)
	{
		if (!AiSignsCrew.careful(me.isInParty() && bot.getGroup().leadsHunt(), bot.getHunt().dungeonUntil() > 0) || AiBot.onMe(m, me) || (AiBot.victimOf(m) != null))
		{
			return false;
		}
		return AiSignsCrew.crowded(World.getVisibleObjectsInRange(m, Monster.class, AiSignsCrew.CROWD_RANGE, o -> (o != m) && !o.isAlikeDead() && o.isAggressive() && (AiBot.victimOf(o) == null)).size());
	}

	/**
	 * The pull tick: called by AiGoals (an ASSIST member) and AiHunt (the bot leader waiting for a member) before they would sit or stand
	 * idle. A pull in progress goes on (bring, kill); a new one starts only while somebody sits and the bot is fit.
	 * @return {@code true} if the bot pulls / fights a pulled monster this tick
	 */
	static boolean tick(AiBot bot, Player me)
	{
		if ((me == null) || me.isDead() || bot.isEscaping())
		{
			stop(bot);
			return false;
		}
		final List<Player> sitters = sitters(bot, me);
		State st = STATES.get(bot.getName());
		if (st != null)
		{
			st.mobs.removeIf(m -> {
				if (m.isAlikeDead() || !m.isSpawned())
				{
					CLAIMS.remove(m.getObjectId());
					return true;
				}
				return false;
			});
			if (st.mobs.isEmpty())
			{
				stop(bot);
				st = null;
			}
		}
		if (sitters.isEmpty())
		{
			if (st != null)
			{
				stop(bot); // Everyone is up - the party's own fight logic takes the rest.
			}
			return false;
		}
		final int[] camp = center(sitters);
		final long now = System.currentTimeMillis();
		if (st == null)
		{
			// Core 07.12b (user quiz 07.12): was "a monster on it or on any party mate" (Core 04.12b pressed) - the second pull never started
			// while the first monster was on a mate. Now: a monster on it, or one it must fight (AiMana.mustFight: its pet, an unheld mystic,
			// a fighter low and alone).
			if (!fit(me) || bot.isUnderAttack() || bot.getHunt().mustFight(me))
			{
				return false; // Tired, or a monster it must fight first (the party's own fight logic).
			}
			final boolean careful = careful(me, sitters);
			Monster best = null;
			double bestD = Double.MAX_VALUE;
			for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, PULL_RADIUS + CAMP_RANGE, m -> pullable(m, me)))
			{
				final double d = dist(m, camp);
				if ((d <= PULL_RADIUS) && (d < bestD) && (!careful || !packNear(m)))
				{
					best = m;
					bestD = d;
				}
			}
			if (best == null)
			{
				return false;
			}
			st = new State();
			st.careful = careful;
			st.want = careful ? 1 : (Rnd.nextDouble() < (0.3 + (bot.getPersona().traits().aggression() * 0.6)) ? 2 : 1);
			st.mobs.add(best);
			CLAIMS.put(best.getObjectId(), bot.getName());
			STATES.put(bot.getName(), st);
			if (me.isSitting())
			{
				bot.stand();
			}
			bot.event("pull", "пока " + sitters.get(0).getName() + (sitters.size() > 1 ? " и ещё " + (sitters.size() - 1) : "") + " сид" + (sitters.size() > 1 ? "ят" : "ит") + ", тяну к лагерю " + best.getName() + (st.want > 1 ? " (и ещё одного)" : "") + (careful ? " - осторожно, по одному" : ""));
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "PULL", "start: " + best.getName() + " Lv" + best.getLevel() + " " + (int) bestD + " from the camp " + camp[0] + "," + camp[1] + " (" + sitters.size() + " sitting), want " + st.want + (careful ? ", careful (healer/buffer sits)" : ""));
			}
		}
		switch (st.phase)
		{
			case GO:
			{
				final Monster last = st.mobs.get(st.mobs.size() - 1);
				if (AiBot.onMe(last, me))
				{
					final boolean low = me.getCurrentHp() < (me.getMaxHp() * STOP_HP);
					if ((st.mobs.size() < st.want) && !low)
					{
						final Monster second = World.getNearestVisibleObjectInRange(me, Monster.class, SECOND_RANGE, m -> pullable(m, me) && (dist(m, camp) <= (PULL_RADIUS + 300)));
						if (second != null)
						{
							st.mobs.add(second);
							CLAIMS.put(second.getObjectId(), bot.getName());
							st.since = now;
							bot.setHunting(true);
							bot.attack(second);
							return true;
						}
					}
					st.phase = Phase.BRING;
					st.since = now;
				}
				else if ((now - st.since) > GO_MS)
				{
					final boolean any = st.mobs.stream().anyMatch(m -> AiBot.onMe(m, me));
					if (!any)
					{
						stop(bot); // Could not reach it.
						return false;
					}
					st.phase = Phase.BRING;
					st.since = now;
				}
				else
				{
					bot.setHunting(true);
					bot.attack(last);
					return true;
				}
			}
			// fall through: the monsters are on the bot - lead them to the camp
			case BRING:
			{
				if (st.phase == Phase.BRING)
				{
					final boolean there = Math.hypot(me.getX() - camp[0], me.getY() - camp[1]) <= CAMP_NEAR;
					final boolean low = me.getCurrentHp() < (me.getMaxHp() * STOP_HP);
					if (!there && !low && ((now - st.since) < BRING_MS))
					{
						bot.setHunting(false);
						if (bot.go(camp[0], camp[1], camp[2], CAMP_NEAR - 80, "ведёт мобов к отдыхающим") != AiMove.Result.BLOCKED)
						{
							return true;
						}
					}
					st.phase = Phase.KILL;
					st.since = now;
				}
			}
			// fall through
			case KILL:
			{
				if ((now - st.since) > KILL_MS)
				{
					stop(bot);
					return false;
				}
				Monster target = null;
				double best = Double.MAX_VALUE;
				for (Monster m : st.mobs)
				{
					final double d = me.calculateDistance3D(m);
					if (d < best)
					{
						best = d;
						target = m;
					}
				}
				if (target == null)
				{
					stop(bot);
					return false;
				}
				bot.setHunting(true);
				bot.attack(target);
				return true;
			}
		}
		return false;
	}

	/** Ends the bot's pull: its monsters are free for others again. */
	static void stop(AiBot bot)
	{
		final State st = STATES.remove(bot.getName());
		if (st != null)
		{
			for (Monster m : st.mobs)
			{
				CLAIMS.remove(m.getObjectId(), bot.getName());
			}
		}
	}

	/** For the panel / STATE line: "" or what the pull is doing. */
	static String text(AiBot bot)
	{
		final State st = STATES.get(bot.getName());
		return st == null ? "" : "тянет мобов к отдыхающим (" + st.phase + ", " + st.mobs.size() + (st.careful ? ", осторожно" : "") + ")";
	}
}
