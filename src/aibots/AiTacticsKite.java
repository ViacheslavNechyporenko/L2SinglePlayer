/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11c (user 19.11 quiz, "кайт наше всё"): ranged bots keep the distance by their reach and their speed against the enemy's, step
 * back after every cast / shot, Dash away from a melee one that is as fast; melee bots cut the distance and, against an archer / mage
 * they cannot catch, wait behind cover (a wall, a tree) and rush out when he comes round it.
 * Body file (CLAUDE.md 2.3): geodata, movement.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.aibots.AiTactics.Kind;
import org.l2jmobius.gameserver.aibots.AiTactics.Role;
import org.l2jmobius.gameserver.aibots.AiTactics.Step;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.type.WeaponType;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.mechanics.skill.Skill;

/**
 * Distance (ARCHITECTURE 18zh).
 * <ul>
 * <li><b>Reach</b>: an archer's bow range, a caster's nuke range (900 by default); the enemy's - its bow, its spells (casters 900), a
 * melee one's weapon + its step.</li>
 * <li><b>Out-range</b> (user: "лучник против мага может кайтить так, что маг не дотянется"): own reach longer - keep beyond the enemy's,
 * inside own, hit only from there.</li>
 * <li><b>Faster</b> than the melee enemy: hit at the edge of own reach, step back at once to a safe distance (at least half the reach,
 * a bit more), again. <b>Slower</b>: fight in place (control him), but keep away from the other, slower ones.</li>
 * <li><b>Dash</b> (archers, daggers' bow): a melee enemy as fast as the bot closing in - Dash and run off.</li>
 * <li><b>Cover</b> (melee vs a kiter it cannot catch): a point within 500 the enemy cannot see; wait there up to 8 s, rush out when he
 * comes within 350 or sees it again.</li>
 * </ul>
 */
final class AiTacticsKite
{
	static final int CASTER_REACH = 900;
	static final int MELEE_REACH = 150;
	private static final long STEP_GAP_MS = 700;
	private static final long COVER_MAX_MS = 8000;

	/** Bot name -> {cover x, y, z, since}. */
	private static final Map<String, long[]> COVER = new ConcurrentHashMap<>();

	private AiTacticsKite()
	{
	}

	/** How far the bot hits from: an archer - its bow range; a caster - the cast range of its nukes (900). */
	static int reach(Player me, Role role)
	{
		if ((role == Role.ARCHER) || (me.getAttackType() == WeaponType.BOW))
		{
			return Math.max(500, me.getPhysicalAttackRange());
		}
		if ((role == Role.WARRIOR) || (role == Role.TANK) || (role == Role.DAGGER))
		{
			return MELEE_REACH;
		}
		int best = 0;
		for (int id : AiTactics.profile(me).list("nuke"))
		{
			final Skill s = me.getKnownSkill(id);
			if ((s != null) && (s.getCastRange() > best))
			{
				best = s.getCastRange();
			}
		}
		return best > 0 ? best : CASTER_REACH;
	}

	/** How far the enemy hits from. */
	static int reach(Creature enemy)
	{
		if (enemy instanceof Player p)
		{
			if (p.getAttackType() == WeaponType.BOW)
			{
				return Math.max(500, p.getPhysicalAttackRange());
			}
			final Role r = AiTactics.role(p);
			return (r == Role.NUKER) || (r == Role.HEALER) || (r == Role.BUFFER) || (r == Role.SUMMONER) || p.isMageClass() ? CASTER_REACH : MELEE_REACH;
		}
		if (enemy instanceof Monster m)
		{
			return Math.max(MELEE_REACH, m.getTemplate().getBaseAttackRange() + 50);
		}
		return MELEE_REACH;
	}

	/** The distance a ranged bot keeps from this enemy (0 - none: stand and fight). */
	static int keep(Player me, Role role, Creature enemy)
	{
		final int mine = reach(me, role);
		final int theirs = reach(enemy);
		if (mine > (theirs + 150))
		{
			return Math.min(mine - 60, Math.max(theirs + 200, (int) (mine * 0.6))); // Out-range him; at least a bit more than half own reach.
		}
		return 0;
	}

	/**
	 * The ranged bot's move now, before its cast: back off when the enemy (or another melee one on it) is inside the kept distance and the
	 * bot can outrun it (or has Dash), else nothing - it fights where it stands.
	 */
	static Step kite(AiBot bot, Player me, Role role, Creature enemy, java.util.function.Predicate<Skill> ok)
	{
		if (me.isMovementDisabled() || me.isCastingNow() || AiTacticsOdds.asleep(enemy))
		{
			return null;
		}
		final boolean frail = AiFrail.is(me) && me.isInParty(); // ADR-0117 (owner 25.12): in a party it only kites and waits for its fighters.
		if (!frail && !AiTactics.hasRanged(me))
		{
			return null; // ADR-0056: nothing to hit with from a distance (an Orc Mystic before its first attack spell) - stand and fight by hand.
		}
		final AiTactics.State st = AiTactics.state(bot);
		final long now = System.currentTimeMillis();
		if ((now - st.lastKite) < STEP_GAP_MS)
		{
			return null;
		}
		final int keep = keep(me, role, enemy);
		final double d = me.calculateDistance2D(enemy);
		final double mySpeed = me.getMoveSpeed();
		// The melee ones coming at the bot: the slower ones are always kited; the enemy fought is kited only when the bot outruns it.
		Creature threat = null;
		double threatD = Double.MAX_VALUE;
		for (Creature c : World.getVisibleObjectsInRange(me, Creature.class, 700))
		{
			if (c.isDead() || !AiTactics.melee(c) || AiTactics.held(c) || AiTacticsOdds.asleep(c) || !(AiBot.onMe(c, me) || (c.getTarget() == me)))
			{
				continue;
			}
			final double cd = me.calculateDistance2D(c);
			final boolean outrun = c.getMoveSpeed() < (mySpeed * 0.98);
			if ((outrun || (c == enemy)) && (cd < threatD))
			{
				threat = c;
				threatD = cd;
			}
		}
		final boolean meleeEnemy = AiTactics.melee(enemy) && !AiTactics.held(enemy);
		if ((threat == null) && meleeEnemy && (keep > 0) && (d < keep))
		{
			threat = enemy;
			threatD = d;
		}
		if (threat == null)
		{
			return null;
		}
		final int safe = Math.max(keep, MELEE_REACH + 200);
		if (threatD >= safe)
		{
			return null;
		}
		final boolean faster = frail || (threat.getMoveSpeed() < (mySpeed * 0.98)); // ADR-0117: a vulnerable support in a party kites whatever the speed.
		if (!faster)
		{
			// As fast or faster: Dash (an archer, a dagger with a bow) and run; without it - fight here (control is the caller's).
			final Skill dash = AiTacticsPlan.pick(bot, me, AiTactics.profile(me).list("gap"), null, ok);
			if ((dash != null) && !me.isAffectedBySkill(dash.getId()) && (threatD < 300))
			{
				st.lastKite = now;
				return Step.cast(dash, me, "рывок прочь от " + threat.getName() + " - " + dash.getName());
			}
			if (!me.isAffectedBySkill(4) && !me.isAffectedBySkill(230) && (threat != enemy))
			{
				return null;
			}
			if (threat.getMoveSpeed() > (mySpeed * 1.05))
			{
				return null; // Cannot outrun it: stand and fight.
			}
		}
		final int step = (int) Math.max(220, Math.min(650, (safe - threatD) + 120));
		if (AiTactics.moveTo(me, AiTactics.away(me, threat, step)))
		{
			st.lastKite = now;
			return new Step(Kind.MOVED, null, null, "кайт: держит " + safe + " от " + threat.getName() + " (" + (int) threatD + ")");
		}
		return null;
	}

	/** Out-ranging: the enemy is beyond the kept distance but outside own reach - come closer just to the edge. */
	static Step edge(Player me, Role role, Creature enemy)
	{
		final int mine = reach(me, role);
		final double d = me.calculateDistance2D(enemy);
		if ((keep(me, role, enemy) <= 0) || (d <= (mine - 40)) || me.isCastingNow() || me.isMovementDisabled())
		{
			return null;
		}
		final double k = (d - (mine - 80)) / Math.max(1, d);
		final int x = (int) (me.getX() + ((enemy.getX() - me.getX()) * k));
		final int y = (int) (me.getY() + ((enemy.getY() - me.getY()) * k));
		final int z = GeoEngine.getInstance().getHeight(x, y, me.getZ());
		if (AiTactics.moveTo(me, new Location(x, y, z)))
		{
			return new Step(Kind.MOVED, null, null, "к краю своей дальности (" + mine + ")");
		}
		return null;
	}

	// ---------------------------------------------------------------- melee vs a kiter: cover

	/**
	 * A melee bot that cannot catch an archer / mage: hides from his sight (a point within 500 the enemy cannot see) and waits for him to
	 * come round; {@code null} - no cover or time to rush out.
	 */
	static Step cover(AiBot bot, Player me, Creature enemy, double d)
	{
		if (AiSiege.busy(bot))
		{
			COVER.remove(bot.getName());
			return null; // Core 27.11d (user quiz 27.11 "no sight - do not wait"): in a siege it goes for him or for another.
		}
		final String key = bot.getName();
		final long now = System.currentTimeMillis();
		final long[] c = COVER.get(key);
		if (c != null)
		{
			final boolean seen = GeoEngine.getInstance().canSeeTarget(enemy, me);
			if (((now - c[3]) > COVER_MAX_MS) || (d < 350) || (seen && (me.calculateDistance2D(new Location((int) c[0], (int) c[1], (int) c[2])) < 80)))
			{
				COVER.remove(key);
				return null; // Rush out.
			}
			if (!me.isMoving() && (me.calculateDistance2D(new Location((int) c[0], (int) c[1], (int) c[2])) > 80))
			{
				AiTactics.moveTo(me, new Location((int) c[0], (int) c[1], (int) c[2]));
			}
			return new Step(Kind.MOVED, null, null, "за укрытием ждёт " + enemy.getName());
		}
		if ((d < 400) || (reach(enemy) <= MELEE_REACH) || (enemy.getMoveSpeed() < me.getMoveSpeed()))
		{
			return null;
		}
		final Location spot = hidden(me, enemy);
		if ((spot == null) || !AiTactics.moveTo(me, spot))
		{
			return null;
		}
		COVER.put(key, new long[]
		{
			spot.getX(),
			spot.getY(),
			spot.getZ(),
			now
		});
		return new Step(Kind.MOVED, null, null, "прячется от " + enemy.getName() + " за укрытие");
	}

	/** A walkable point 150-450 away the enemy cannot see (line of sight blocked by a wall, a tree, a rock). */
	static Location hidden(Player me, Creature enemy)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		Location best = null;
		double bestD = Double.MAX_VALUE;
		for (int r : new int[]
		{
			150,
			300,
			450
		})
		{
			for (int a = 0; a < 360; a += 30)
			{
				final int x = (int) (me.getX() + (Math.cos(Math.toRadians(a)) * r));
				final int y = (int) (me.getY() + (Math.sin(Math.toRadians(a)) * r));
				final int z = geo.getHeight(x, y, me.getZ());
				if ((Math.abs(z - me.getZ()) > 150) || !AiMove.edgeSafe(me.getX(), me.getY(), x, y) || !geo.canMoveToTarget(me.getX(), me.getY(), me.getZ(), x, y, z, me.getInstanceId()))
				{
					continue;
				}
				final Location loc = new Location(x, y, z);
				if (geo.canSeeTarget(enemy, loc))
				{
					continue;
				}
				final double toEnemy = Math.hypot(x - enemy.getX(), y - enemy.getY());
				if (toEnemy < bestD)
				{
					best = loc;
					bestD = toEnemy;
				}
			}
			if (best != null)
			{
				return best;
			}
		}
		return null;
	}

	static void forget(AiBot bot)
	{
		COVER.remove(bot.getName());
	}
}
