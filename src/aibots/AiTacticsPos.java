/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 27.11j (user 27.11 20:00 with two screenshots + quiz round 10, "max range, sight, apart"): in a group PvP fight and in a siege the
 * archers, mages and summoners stand at 85-95 % of their reach from the target, where the geodata lets them see it (they look round a
 * wall instead of standing behind it), apart from each other and from their own melee crowd, with no enemy melee near; a target seen from
 * nowhere - another one they can see, by the kill order.
 * Body file (CLAUDE.md 2.3): geodata, movement.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.aibots.AiTactics.Kind;
import org.l2jmobius.gameserver.aibots.AiTactics.Role;
import org.l2jmobius.gameserver.aibots.AiTactics.Step;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.data.xml.DoorData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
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
			if ((o == target) || o.isDead() || !enemy(me, o, target, siege) || AiTacticsFight.barred(me, o) || AiTacticsOdds.asleep(o) || !sees(me.getX(), me.getY(), me.getZ(), o, me.getInstanceId()))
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
		HUNT.remove(name.toLowerCase());
	}

	// ---------------------------------------------------------------- ADR-0055: the hunt - not in a heap

	/** Game units (2D): another player this close to a hunting bot that stands is "in" it. */
	static final int HEAP = 30;
	/** Game units: a place is free with no other player within this of it. */
	static final int HEAP_ROOM = 55;
	/** Game units: the places of the bots round one monster are this far apart (the chord of the arc). */
	static final int HEAP_CHORD = 70;
	/** Game units: the smallest radius of the arc (a bot standing "inside" its monster). */
	static final int HEAP_MIN_RADIUS = 40;
	/** Game units: height difference above which two players are on different floors (not a heap). */
	static final int HEAP_DZ = 80;
	/** Game units: the players whose places count when a free place is searched. */
	static final int HEAP_SEE = 250;
	/** Game units: a bot running to a monster farther than this, with a senior player at its side, takes a way of its own. */
	static final int APPROACH_FROM = 250;
	/** Game units (2D): another player this close to a running bot runs "in" it. */
	static final int APPROACH_HEAP = 45;
	/** Game units from the monster: where the own way of a melee / a ranged bot ends. */
	static final int APPROACH_MELEE = 60;
	static final int APPROACH_RANGED = 400;
	/** Places tried round the monster, the bot's own first. */
	static final int HEAP_TRIES = 6;
	private static final long HEAP_CHECK_MS = 1200;
	private static final long HEAP_STEP_MS = 2500;
	/** Bot name -> {next check (ms), object id of the monster it took its own way to}. */
	private static final Map<String, long[]> HUNT = new ConcurrentHashMap<>();

	/**
	 * Who gives way (pure): how many players of the heap are senior to this bot - a live player always, a bot with a smaller object id.
	 * 0 - the bot keeps its place, the others step. The ranks of a heap are all different, so each bot gets a place of its own.
	 */
	static int heapRank(int myId, int[] ids, boolean[] live)
	{
		int rank = 0;
		for (int i = 0; i < ids.length; i++)
		{
			if (live[i] || (ids[i] < myId))
			{
				rank++;
			}
		}
		return rank;
	}

	/** The places round the target by rank (pure): 1, 2, 3, 4... -> +1, -1, +2, -2... steps of the arc; 0 -> 0 (its own place). */
	static int arcSlot(int rank)
	{
		return ((rank + 1) / 2) * ((rank % 2) == 1 ? 1 : -1);
	}

	/** The angle between two neighbour places (pure): {@value #HEAP_CHORD} apart on the circle of {@code radius} (at least {@value #HEAP_MIN_RADIUS}). */
	static double arcStep(double radius)
	{
		return 2 * Math.asin(Math.min(1.0, HEAP_CHORD / (2 * Math.max(HEAP_MIN_RADIUS, radius))));
	}

	/**
	 * A place round the target (pure): on the circle of {@code radius} round (tx, ty), {@code slot} steps of {@link #arcStep} from the
	 * direction target -> (px, py). The two sides meet at the far side of the circle: the left one (+) goes up to it, the right one (-)
	 * stops half a step short of it, so no two places are nearer than the chord.
	 * @return {x, y}; {@code null} - the circle has no such place (a small circle holds four: its own, +1, -1, +2)
	 */
	static int[] arcSpot(int tx, int ty, int px, int py, double radius, int slot)
	{
		final double r = Math.max(HEAP_MIN_RADIUS, radius);
		final double step = arcStep(r);
		final double turn = step * slot;
		if (Math.abs(turn) > ((slot >= 0 ? Math.PI : Math.PI - (step / 2)) + 1e-9))
		{
			return null;
		}
		final double a = Math.atan2(py - ty, px - tx) + turn;
		return new int[]
		{
			tx + (int) Math.round(Math.cos(a) * r),
			ty + (int) Math.round(Math.sin(a) * r)
		};
	}

	/** A free place (pure): no other player within {@value #HEAP_ROOM} of (x, y). {@code others} - {x, y, ...}. */
	static boolean roomAt(int x, int y, List<int[]> others)
	{
		for (int[] o : others)
		{
			if (Math.hypot(o[0] - x, o[1] - y) < HEAP_ROOM)
			{
				return false;
			}
		}
		return true;
	}

	/** Where the own way to a monster ends (pure): a melee bot at {@value #APPROACH_MELEE}, a ranged one at {@value #APPROACH_RANGED}, never farther than it is now less 60. */
	static double approachRadius(boolean ranged, double distance)
	{
		return Math.max(HEAP_MIN_RADIUS, Math.min(ranged ? APPROACH_RANGED : APPROACH_MELEE, distance - 60));
	}

	/**
	 * ADR-0055 (owner report 12.12 with a screenshot: "outside a party they stick together and stand inside each other"; quiz 12.12:
	 * "only a step aside; and the approach to the monster by different ways - they run to it inside each other too"). A hunting bot
	 * outside a party, every {@value #HEAP_CHECK_MS} ms (AiBot.pump):
	 * <ul>
	 * <li>it stands and a senior player ({@link #heapRank}) is within {@value #HEAP} of it: fighting a monster - a step to its own place
	 * round the monster at the same distance ({@link #arcSpot}, free by {@link #roomAt}, a straight walk on its floor); otherwise the
	 * step aside of the walk (AiMove.sideStep, 100-200);</li>
	 * <li>it runs to a monster farther than {@value #APPROACH_FROM} with a senior player within {@value #APPROACH_HEAP}: once per
	 * monster it runs to its own place round it ({@link #approachRadius}) - the core's autoplay attacks from there.</li>
	 * </ul>
	 * The choice of the target is the core's as before (H17); nothing is done while casting, sitting, in a party, in a siege.
	 * @return {@code true} - a step was ordered
	 */
	static boolean huntSpread(AiBot bot, Player me)
	{
		if ((me == null) || !me.isAutoPlaying() || me.isInParty() || me.isDead() || me.isAlikeDead() || me.isCastingNow() || me.isSitting() || me.isMovementDisabled() || me.isTeleporting() || AiSiege.busy(bot))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final long[] st = HUNT.computeIfAbsent(bot.getName().toLowerCase(), k -> new long[2]);
		if (now < st[0])
		{
			return false;
		}
		st[0] = now + HEAP_CHECK_MS;
		final boolean moving = me.isMoving();
		final Monster mob = (me.getTarget() instanceof Monster m) && !m.isAlikeDead() ? m : null;
		final Intention intention = me.getAI().getIntention();
		final boolean onIt = (mob != null) && ((intention == Intention.ATTACK) || (intention == Intention.CAST) || me.isAttackingNow());
		if (moving && (!onIt || (st[1] == mob.getObjectId()) || (me.calculateDistance2D(mob) <= APPROACH_FROM)))
		{
			return false; // A walk of another kind (loot, a goal), its own way taken already, or the monster is close.
		}
		final int reach = moving ? APPROACH_HEAP : HEAP;
		final List<int[]> others = new ArrayList<>();
		final List<Integer> ids = new ArrayList<>();
		final List<Boolean> live = new ArrayList<>();
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, HEAP_SEE))
		{
			if ((o == me) || o.isDead() || (Math.abs(o.getZ() - me.getZ()) > HEAP_DZ))
			{
				continue;
			}
			others.add(new int[]
			{
				o.getX(),
				o.getY()
			});
			if (me.calculateDistance2D(o) <= reach)
			{
				ids.add(o.getObjectId());
				live.add(!AiBotManager.getInstance().isBot(o));
			}
		}
		final int[] idArray = new int[ids.size()];
		final boolean[] liveArray = new boolean[ids.size()];
		for (int i = 0; i < idArray.length; i++)
		{
			idArray[i] = ids.get(i);
			liveArray[i] = live.get(i);
		}
		final int rank = heapRank(me.getObjectId(), idArray, liveArray);
		if (rank == 0)
		{
			return false; // Nobody in it, or it is the senior of the heap - the others step.
		}
		final GeoEngine geo = GeoEngine.getInstance();
		int[] to = null;
		String what;
		if (onIt)
		{
			final double d = me.calculateDistance2D(mob);
			final double radius = moving ? approachRadius(ranged(AiTactics.role(me)) && !AiSocial.handsLocked(me), d) : d;
			for (int r = rank; (r < (rank + HEAP_TRIES)) && (to == null); r++)
			{
				final int[] spot = arcSpot(mob.getX(), mob.getY(), me.getX(), me.getY(), radius, arcSlot(r));
				if (spot == null)
				{
					break;
				}
				if (!roomAt(spot[0], spot[1], others) || !geo.hasGeo(spot[0], spot[1]))
				{
					continue;
				}
				final int z = geo.getHeight(spot[0], spot[1], me.getZ());
				if ((Math.abs(z - me.getZ()) <= (moving ? 200 : 60)) && geo.canMoveToTarget(me.getX(), me.getY(), me.getZ(), spot[0], spot[1], z, me.getInstanceId()))
				{
					to = new int[]
					{
						spot[0],
						spot[1],
						z
					};
				}
			}
			what = moving ? "its own way to " + mob.getName() : "a place of its own at " + mob.getName();
			if (moving)
			{
				st[1] = mob.getObjectId(); // Once per monster, found or not.
			}
		}
		else
		{
			to = AiMove.sideStep(me.getX(), me.getY(), me.getZ(), others, me.getObjectId(), me.getInstanceId());
			what = "a step aside";
		}
		if (to == null)
		{
			return false;
		}
		st[0] = now + HEAP_STEP_MS;
		me.getAI().setIntentionMoveTo(new Location(to[0], to[1], to[2]));
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "HUNT", "not in a heap: " + what + " (" + rank + " senior player(s) within " + reach + ") -> " + to[0] + "," + to[1] + "," + to[2]);
		}
		return true;
	}
}
