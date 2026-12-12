/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 27.11j (user 27.11 20:00 with two screenshots + quiz round 10, "max range, sight, apart"): in a group PvP fight and in a siege the
 * archers, mages and summoners stand at 85-95 % of their reach from the target, where the geodata lets them see it (they look round a
 * wall instead of standing behind it), apart from each other and from their own melee crowd, with no enemy melee near; a target seen from
 * nowhere - another one they can see, by the kill order.
 * Body file (CLAUDE.md 2.3): geodata, movement.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.aibots.AiTactics.Kind;
import org.l2jmobius.gameserver.aibots.AiTactics.Role;
import org.l2jmobius.gameserver.aibots.AiTactics.Step;
import org.l2jmobius.gameserver.data.xml.DoorData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.mechanics.siege.Siege;

/**
 * Ranged positions (ARCHITECTURE 18zt). {@link #place} from the ranged branch of AiTacticsFight.fight, after the kite (a melee one at the
 * bot goes first): the bot's place is good - it stays; else a spot round the target is searched on three rings (90 / 80 / 70 % of the
 * reach), the side of its own group first (0, ±20 ... ±80 degrees): ground on the bot's floor, a straight walk from the bot, the target in
 * sight (no wall, no closed door), no enemy melee within {@value #ENEMY_MELEE}, no enemy within {@value #ENEMY_ANY}; nearer to the bot is
 * better, a spot within {@value #SPREAD} of another ranged ally's spot or by its own melee crowd costs more. The spot is kept
 * {@value #KEEP_MS} ms; a new search at most every {@value #SEARCH_GAP_MS} ms.
 */
final class AiTacticsPos
{
	static final double WANT = 0.9;
	static final double MIN_SHARE = 0.72;
	static final int ENEMY_MELEE = 500;
	static final int ENEMY_ANY = 300;
	static final int SPREAD = 150;
	static final int CROWD = 220;
	private static final long SEARCH_GAP_MS = 1500;
	private static final long KEEP_MS = 4000;
	private static final int[] ANGLES =
	{
		0,
		20,
		-20,
		40,
		-40,
		60,
		-60,
		80,
		-80
	};
	private static final double[] RINGS =
	{
		0.9,
		0.8,
		0.7
	};

	/** Bot name -> {x, y, z, until}: the spot it goes to / holds (the others keep {@value #SPREAD} off it). */
	private static final Map<String, long[]> SPOTS = new ConcurrentHashMap<>();
	private static final Map<String, Long> SEARCHED = new ConcurrentHashMap<>();

	private AiTacticsPos()
	{
	}

	/** The roles that take a ranged position. */
	static boolean ranged(Role role)
	{
		return (role == Role.ARCHER) || (role == Role.NUKER) || (role == Role.SUMMONER);
	}

	/** @return the move / the switch, {@code null} - the bot fights from where it stands */
	static Step place(AiBot bot, Player me, Role role, Creature enemy, boolean group)
	{
		if (!(enemy instanceof Player target) || !ranged(role) || me.isMovementDisabled() || me.isCastingNow() || !(group || AiSiege.busy(bot)))
		{
			return null;
		}
		final String key = bot.getName().toLowerCase();
		final long now = System.currentTimeMillis();
		final int reach = AiTacticsKite.reach(me, role);
		final Siege siege = AiSiege.siegeAt(me);
		final double d = me.calculateDistance2D(target);
		final boolean sees = sees(me.getX(), me.getY(), me.getZ(), target, me.getInstanceId());
		if (sees && (d <= (reach - 20)) && (d >= (reach * MIN_SHARE)) && safe(me, me.getX(), me.getY(), target, siege, key))
		{
			hold(key, me.getX(), me.getY(), me.getZ(), now);
			return null; // A good place: shoot / cast from here.
		}
		final long[] kept = SPOTS.get(key);
		if ((kept != null) && (kept[3] > now) && me.isMoving())
		{
			return new Step(Kind.MOVED, null, null, "");
		}
		final Long last = SEARCHED.get(key);
		if ((last != null) && ((now - last) < SEARCH_GAP_MS))
		{
			return null;
		}
		SEARCHED.put(key, now);
		final Location spot = search(me, target, reach, siege, key);
		if ((spot != null) && AiTactics.moveTo(me, spot))
		{
			hold(key, spot.getX(), spot.getY(), spot.getZ(), now + KEEP_MS);
			return new Step(Kind.MOVED, null, null, "позиция: " + (int) Math.hypot(spot.getX() - target.getX(), spot.getY() - target.getY()) + " от " + target.getName() + ", видит цель");
		}
		if (!sees)
		{
			// Seen from nowhere near: another enemy it can see, by the kill order.
			final Player other = visibleOther(me, target, reach, siege);
			if (other != null)
			{
				return new Step(Kind.SWITCH, null, other, target.getName() + " не видно - бьёт видимого " + other.getName());
			}
		}
		return null;
	}

	private static void hold(String key, int x, int y, int z, long until)
	{
		SPOTS.put(key, new long[]
		{
			x,
			y,
			z,
			until
		});
	}

	/** The target seen from a point (eye height), no closed door between. */
	static boolean sees(int x, int y, int z, Creature target, int instanceId)
	{
		return sees(x, y, z, target.getX(), target.getY(), target.getZ(), instanceId);
	}

	/** Companion (09.12): one point seen from another (eye height at both), no closed door between. */
	static boolean sees(int x, int y, int z, int tx, int ty, int tz, int instanceId)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		return geo.canSeeTarget(x, y, z + 40, tx, ty, tz + 40) && !DoorData.getInstance().checkIfDoorsBetween(x, y, z, tx, ty, tz, instanceId, false);
	}

	/** No enemy melee within {@value #ENEMY_MELEE} (not held), no enemy within {@value #ENEMY_ANY}. */
	private static boolean safe(Player me, int x, int y, Player target, Siege siege, String key)
	{
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, ENEMY_MELEE + 600))
		{
			if (o.isDead() || !enemy(me, o, target, siege))
			{
				continue;
			}
			final double dd = Math.hypot(o.getX() - x, o.getY() - y);
			if ((dd < ENEMY_ANY) || ((dd < ENEMY_MELEE) && AiTactics.melee(o) && !AiTactics.held(o)))
			{
				return false;
			}
		}
		return true;
	}

	private static Location search(Player me, Player target, int reach, Siege siege, String key)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		// The own side's anchor: the allies near (their middle), else the bot itself - the spots on that side of the target first.
		long ax = 0;
		long ay = 0;
		int n = 0;
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, 1200))
		{
			if (!o.isDead() && ally(me, o, siege))
			{
				ax += o.getX();
				ay += o.getY();
				n++;
			}
		}
		final double hx = n > 0 ? (double) ax / n : me.getX();
		final double hy = n > 0 ? (double) ay / n : me.getY();
		double base = Math.atan2(hy - target.getY(), hx - target.getX());
		if ((Math.abs(hx - target.getX()) < 1) && (Math.abs(hy - target.getY()) < 1))
		{
			base = Math.atan2(me.getY() - target.getY(), me.getX() - target.getX());
		}
		Location best = null;
		double bestScore = Double.MAX_VALUE;
		for (double ring : RINGS)
		{
			final double r = reach * ring;
			for (int deg : ANGLES)
			{
				final double a = base + Math.toRadians(deg);
				final int x = target.getX() + (int) (Math.cos(a) * r);
				final int y = target.getY() + (int) (Math.sin(a) * r);
				final int z = geo.getHeight(x, y, me.getZ() + 40);
				if (Math.abs(z - me.getZ()) > 250)
				{
					continue; // Another floor.
				}
				if (!safe(me, x, y, target, siege, key) || !geo.canMoveToTarget(me.getX(), me.getY(), me.getZ(), x, y, z, me.getInstanceId()) || !sees(x, y, z, target, me.getInstanceId()))
				{
					continue;
				}
				double score = Math.hypot(x - me.getX(), y - me.getY()) + (Math.abs(deg) * 2);
				score += crowd(me, x, y, siege, key);
				if (score < bestScore)
				{
					bestScore = score;
					best = new Location(x, y, z);
				}
			}
			if ((best != null) && (bestScore < 900))
			{
				break; // A fair spot on the outer ring: no need to come closer.
			}
		}
		return best;
	}

	/** The cost of standing at a point: another ranged ally's spot within {@value #SPREAD}, two or more of the own melee within {@value #CROWD}. */
	private static double crowd(Player me, int x, int y, Siege siege, String key)
	{
		double cost = 0;
		for (Map.Entry<String, long[]> e : SPOTS.entrySet())
		{
			final long[] s = e.getValue();
			if (!e.getKey().equals(key) && (s[3] > (System.currentTimeMillis() - 2000)) && (Math.hypot(s[0] - x, s[1] - y) < SPREAD))
			{
				cost += 600;
			}
		}
		int melee = 0;
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, 1500))
		{
			if ((o != me) && !o.isDead() && ally(me, o, siege) && (Math.hypot(o.getX() - x, o.getY() - y) < CROWD))
			{
				if (AiTactics.melee(o))
				{
					melee++;
				}
				else if (!SPOTS.containsKey(o.getName().toLowerCase()))
				{
					cost += 200; // A ranged ally standing there without a spot.
				}
			}
		}
		return cost + (melee >= 2 ? 400 : 0);
	}

	private static Player visibleOther(Player me, Player target, int reach, Siege siege)
	{
		Player best = null;
		double bs = Double.MAX_VALUE;
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, reach + 200))
		{
			if ((o == target) || o.isDead() || !enemy(me, o, target, siege) || AiTacticsOdds.asleep(o) || !sees(me.getX(), me.getY(), me.getZ(), o, me.getInstanceId()))
			{
				continue;
			}
			final double sc = (AiTactics.killOrder(me, o) * 400) + me.calculateDistance2D(o);
			if (sc < bs)
			{
				bs = sc;
				best = o;
			}
		}
		return best;
	}

	/** Of the target's side (its party, clan, alliance; in a siege - the other side), not the bot's own. */
	private static boolean enemy(Player me, Player o, Player target, Siege siege)
	{
		if ((o == me) || AiCombat.own(me, o) || AiLimits.isDrainer(o))
		{
			return false;
		}
		if (siege != null)
		{
			return AiSiegeWar.foe(me, siege, o);
		}
		return (o == target) || (o.isInParty() && (o.getParty() == target.getParty())) || ((o.getClanId() > 0) && (o.getClanId() == target.getClanId())) || ((o.getAllyId() > 0) && (o.getAllyId() == target.getAllyId()));
	}

	/** Of the bot's side: party, clan, alliance; in a siege - its side. */
	private static boolean ally(Player me, Player o, Siege siege)
	{
		if (AiCombat.own(me, o))
		{
			return true;
		}
		return (siege != null) && (me.getClan() != null) && (o.getClan() != null) && (AiSiegeWar.side(siege, me.getClan()) != 0) && (AiSiegeWar.side(siege, me.getClan()) == AiSiegeWar.side(siege, o.getClan()));
	}

	/** The siege is over / the bot gone: its spot forgotten. */
	static void forget(String name)
	{
		SPOTS.remove(name.toLowerCase());
		SEARCHED.remove(name.toLowerCase());
	}
}
