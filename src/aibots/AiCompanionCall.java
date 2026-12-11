package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * Companion (09.12, owner quiz rounds 2-3): coming to the call - to the owner (a player) or back to a fixed spot (the waiting spot).
 * Close by she walks; far away, in a place she cannot walk to, or stuck - she jumps (ADR-0039, quiz 10.12: no search for a hidden spot):
 * to the owner - next to where he stands at the jump tick ({@link #nearSpot}: 100-200 from him, his back first, a straight walk from him);
 * to the waiting spot - right onto it. One object per call, held by {@link AiCompanion}. Logic only: getters of Player, the module
 * (AiBot.go / jumpTo, AiMove.reach / groundZ, AiSignsRules.inDungeon). ADR-0038: a failed call - home to the square when she has one;
 * carried to the owner - she stays with him.
 * <p>
 * Phases: CHECK -> WALK | JUMP -> RUN -> DONE / FAILED. JUMP looks at the distance again before jumping: close by now (carried by a GM,
 * a power) - WALK or DONE, no jump.
 */
final class AiCompanionCall
{
	static final int WALK_MAX = 2000;
	static final int DZ_MAX = 1000;
	static final int ARRIVE = 150;
	static final long STALL_MS = 20_000L;
	static final int MAX_CANDIDATES = 24;
	/** The spots next to the owner ({@link #nearSpot}): the rings in their order inside a direction, units; the directions of a ring. */
	static final int[] NEAR_RINGS = { 150, 200, 100 };
	static final int NEAR_DIRS = 8;
	/** A spot next to the owner: its ground at most this higher / lower than his feet, units. */
	static final int NEAR_DZ = 150;
	/** A step closer than this counts as progress (WALK / RUN). */
	private static final int PROGRESS = 50;
	/**
	 * Carried by somebody else ({@link #carriedRule}): faster than she can run, units per second (the run of a buffed fighter is below
	 * 250); standing idle at two looks this close in time, ms (a tick is 3 s, a teleport watch may skip one).
	 */
	static final int CARRY_SPEED = 300;
	static final long STILL_MS = 7_000L;
	/** Owner 10.12: the fan behind the owner by the number of companions - {degrees from straight behind, units} per place, the middle closer, 50+ apart. */
	private static final int[][][] FAN = { { { 0, 70 } }, { { -30, 80 }, { 30, 80 } }, { { 0, 60 }, { -40, 85 }, { 40, 85 } }, //
		{ { -25, 70 }, { 25, 70 }, { -65, 100 }, { 65, 100 } }, { { 0, 60 }, { -40, 85 }, { 40, 85 }, { -75, 100 }, { 75, 100 } } };
	/** Owner 10.12, units: a new point when she stands farther than this from hers or the owner went farther than {@link #OWNER_MOVED} from its anchor. */
	static final int OFF_POINT = 50;
	static final int OWNER_MOVED = 100;
	/** At her point within this, units. */
	static final int AT_POINT = 40;
	/** Farther than this from her point she runs even when the owner walks (catching up), units. */
	static final int CATCH_UP = 600;
	/** The follow not looked at for this long (a call, a wait, the buffer, an order) - she runs again, ms (the tick is 3 s). */
	static final long FOLLOW_GAP_MS = 4_500L;

	enum Phase
	{
		CHECK,
		WALK,
		JUMP,
		RUN,
		DONE,
		FAILED
	}

	/**
	 * Her own moves on their own clock: the jump limiter (more than {@value #MAX} jumps in {@value #WINDOW_MS} ms - no more; ADR-0039:
	 * only the forced jumps and the jumps back to the waiting spot count, {@link AiCompanionCall#limited}), the watch of being carried by
	 * somebody else ({@link #look}: her own jumps do not count) and the place not kept after a failed call ({@link #loose}).
	 */
	static final class Jumps
	{
		static final int MAX = 3;
		static final long WINDOW_MS = 5 * 60_000L;
		private final ArrayDeque<Long> _times = new ArrayDeque<>();
		// The last look: where she was, when, a jump of her own since then, standing idle then, dead then.
		private int _x;
		private int _y;
		private long _seenAt;
		private boolean _own;
		private boolean _still;
		private boolean _dead;
		private boolean _loose;

		synchronized boolean mayJump(long now)
		{
			while (!_times.isEmpty() && ((now - _times.peekFirst()) >= WINDOW_MS))
			{
				_times.pollFirst();
			}
			return _times.size() < MAX;
		}

		synchronized void jumped(long now)
		{
			_times.addLast(now);
			_own = true;
		}

		/** @param limited the jump counts ({@link AiCompanionCall#limited}); an unlimited one is always allowed */
		synchronized boolean mayJump(long now, boolean limited)
		{
			return !limited || mayJump(now);
		}

		/** A jump of the call: a limited one is counted, an unlimited one only kept from the next look. */
		synchronized void jumped(long now, boolean limited)
		{
			if (limited)
			{
				jumped(now);
			}
			else
			{
				moved();
			}
		}

		/** A jump of her own outside the limit (home to the square): the next look does not take it for somebody else's. */
		synchronized void moved()
		{
			_own = true;
		}

		/**
		 * One look per tick of the service. @param still she stands idle waiting now ({@link #carriedRule})
		 * @return how far somebody else carried her since the last look (a GM, a power), 0 = not carried
		 */
		synchronized int look(int x, int y, long now, boolean still, boolean dead)
		{
			final int moved = (int) Math.hypot(x - _x, y - _y);
			final boolean carried = (_seenAt > 0) && !dead && !_dead && carriedRule(moved, now - _seenAt, _own, _still && still);
			_x = x;
			_y = y;
			_seenAt = now;
			_own = false;
			_still = still;
			_dead = dead;
			return carried ? moved : 0;
		}

		/** A call FAILED. @param home she has a home to go to ({@value AiCompanion#NAME}); without one she waits where she stands, the place not kept @return {@code home} */
		synchronized boolean failed(boolean home)
		{
			_loose = !home;
			return home;
		}

		/** A new call or order: the waiting spot is kept again. */
		synchronized void kept()
		{
			_loose = false;
		}

		/** After a failed call of a companion without a home: the waiting spot moves with her (she is not led back to it). */
		synchronized boolean loose()
		{
			return _loose;
		}
	}

	/**
	 * The owner's absence on its own clock (held by {@link AiCompanion}, as {@link Jumps}): he left - home to the square once per absence;
	 * he is seen again - the next absence goes home again; back for {@code AiCompanion.GREET_AFTER_MS} ms - one whisper, none when he
	 * called her first ({@link #called}).
	 */
	static final class Absence
	{
		enum Act
		{
			NONE,
			HOME,
			GREET
		}

		private boolean _home;
		private boolean _missed;
		private long _backAt;

		/** One tick. @return HOME - go home now (then {@link #homed} when she is there), GREET - whisper to the owner */
		synchronized Act step(boolean hasOwner, boolean ownerOnline, long now)
		{
			if (hasOwner && !ownerOnline)
			{
				_missed = true;
				_backAt = 0;
				return _home ? Act.NONE : Act.HOME;
			}
			_home = false;
			if (!ownerOnline || !_missed)
			{
				return Act.NONE;
			}
			if (_backAt == 0)
			{
				_backAt = now;
				return Act.NONE;
			}
			if ((now - _backAt) < AiCompanion.GREET_AFTER_MS)
			{
				return Act.NONE;
			}
			_missed = false;
			return Act.GREET;
		}

		/** She is home for this absence of the owner. */
		synchronized void homed()
		{
			_home = true;
			_missed = true;
			_backAt = 0;
		}

		/** The owner called her (or a new owner / a release): no greeting due, the next absence goes home. */
		synchronized void called()
		{
			_home = false;
			_missed = false;
			_backAt = 0;
		}
	}

	/**
	 * Owner 10.12 (quiz: "a train on one line, the textures inside each other"): the follow, held by the service run - her point of the fan
	 * ({@link #slotOffset}), its anchor (where he stood, {@link #repoint}), the last look ({@link #runsAgain}). The tick - {@code AiCompanion.follow}.
	 */
	static final class Follow
	{
		/** {x, y, z, arrive} of her point, {@code null} - none yet. */
		private int[] _point;
		private int _ax;
		private int _ay;
		private volatile long _at;

		synchronized int[] point()
		{
			return _point;
		}

		/** @return {dx, dy} of the owner from the anchor of her point, {0, 0} without one */
		synchronized int[] shift(int x, int y)
		{
			return _point == null ? new int[] { 0, 0 } : new int[] { x - _ax, y - _ay };
		}

		synchronized void set(int[] point, int ax, int ay)
		{
			_point = point;
			_ax = ax;
			_ay = ay;
		}

		/** The follow was looked at now (the pace stays as it set). */
		void looked(long now)
		{
			_at = now;
		}

		long lookedAt()
		{
			return _at;
		}
	}

	private final String _player;
	private final int _px;
	private final int _py;
	private final int _pz;
	private final AiGoals.Mode _startMode;
	private final Jumps _jumps;
	private volatile boolean _forceJump;
	/** The coming JUMP is a forced one (stuck, blocked, no progress): it jumps even close by and counts in the limiter. */
	private boolean _forced;
	private Phase _phase = Phase.CHECK;
	private boolean _noJump;
	private String _noJumpWhy;
	private String _failLine;
	private boolean _cannotCome;
	private long _phaseAt = System.currentTimeMillis();
	private double _best = Double.MAX_VALUE;
	private long _progressAt;

	/** The ground height at a spot ({@code AiMove.groundZ}). */
	@FunctionalInterface
	interface Ground
	{
		int z(int x, int y, int z);
	}

	/** A straight walk from one spot to another ({@code "direct"} of {@code AiMove.reach}). */
	@FunctionalInterface
	interface Straight
	{
		boolean walks(int x, int y, int z, int tx, int ty, int tz);
	}

	/** @param player the owner to come to, or {@code null} for the spot {@code x, y, z} */
	AiCompanionCall(String player, int x, int y, int z, boolean forceJump, AiGoals.Mode startMode, Jumps jumps)
	{
		_player = player;
		_px = x;
		_py = y;
		_pz = z;
		_forceJump = forceJump;
		_startMode = startMode;
		_jumps = jumps;
		jumps.kept();
	}

	/** Stuck while coming: jump at the next chance. */
	void forceJump()
	{
		_forceJump = true;
	}

	/** FAILED: the line for the owner (the reason), or {@code null} before a failure. */
	String failLine()
	{
		return _failLine;
	}

	/** FAILED because she may not come at all ({@link #mayCome}): the line names the reason. */
	boolean cannotCome()
	{
		return _cannotCome;
	}

	// ---------------------------------------------------------------- pure rules

	/** @return why she cannot come to the owner (Russian, for the owner), or {@code null}; a zone without summons only forbids jumps ({@link #tick}) */
	static String mayCome(boolean olympiad, boolean jailed, boolean boat, boolean observer, boolean otherInstance)
	{
		return olympiad ? AiCompanion.WHY_OLYMPIAD : jailed ? AiCompanion.WHY_JAIL : boat ? AiCompanion.WHY_BOAT : observer ? AiCompanion.WHY_OBSERVER : otherInstance ? AiCompanion.WHY_INSTANCE : null;
	}

	/** Walk or jump; in a zone without jumps - only walk. */
	static Phase decide(double dist2d, int dz, boolean forceJump, boolean noJumpZone)
	{
		if (noJumpZone)
		{
			return Phase.WALK;
		}
		return (dist2d <= WALK_MAX) && (Math.abs(dz) <= DZ_MAX) && !forceJump ? Phase.WALK : Phase.JUMP;
	}

	/**
	 * The JUMP tick looks at the distance again right before the jump (the owner carried her, or came to her, meanwhile): next to the goal
	 * ({@value #ARRIVE}, height within {@value #NEAR_DZ}) - DONE; within the walk ({@link #decide}) and not forced - WALK; else JUMP (jump now).
	 */
	static Phase jumpStep(double dist2d, int dz, boolean forced)
	{
		if ((dist2d <= ARRIVE) && (Math.abs(dz) <= NEAR_DZ))
		{
			return Phase.DONE;
		}
		return decide(dist2d, dz, forced, false);
	}

	/**
	 * ADR-0039 (an assumption of the agent, not of the quiz): the limiter counts a forced jump and a jump back to the waiting spot; the jump
	 * of a call to the owner does not (an owner who teleports often would otherwise send her home with "the jumps are spent").
	 * @param player the owner called to, {@code null} - the waiting spot
	 */
	static boolean limited(String player, boolean forced)
	{
		return (player == null) || forced;
	}

	/**
	 * Why no jumps at a place ({@code whose}: "hers" / "the goal's"): a siege, a Seven Signs dungeon - the core's flag AND the place
	 * ({@link AiSignsRules#inDungeon}: a GM's teleport out of a dungeon leaves the flag on), a zone without summons.
	 * @return the reason for the log, {@code null} - jumps allowed there
	 */
	static String noJumpWhy(boolean siege, boolean dungeonFlag, int x, int y, int z, boolean noSummon, String whose)
	{
		final String why = siege ? "siege" : dungeonFlag && AiSignsRules.inDungeon(x, y, z) ? "7s dungeon" : noSummon ? "no summons" : null;
		return why == null ? null : why + ": " + whose;
	}

	/**
	 * Moved {@code moved} between two looks {@code dtMs} apart, not by a jump of her own: somebody else carried her (a GM, a power) when it
	 * is more than {@link AiCompanion#HOME_NEAR} and either faster than {@value #CARRY_SPEED} per second (a fight cannot do that) or she
	 * stood idle waiting at both looks, not fighting, within {@value #STILL_MS} ms.
	 */
	static boolean carriedRule(int moved, long dtMs, boolean own, boolean still)
	{
		if (own || (moved <= AiCompanion.HOME_NEAR))
		{
			return false;
		}
		return (still && (dtMs <= STILL_MS)) || (moved > ((CARRY_SPEED * Math.max(0, dtMs)) / 1000));
	}

	/** Carried while waiting next to the owner (in the game, within {@link AiCompanion#HEAR_RANGE}; {@code ownerDist} < 0 - not in the game): she stays with him. */
	static boolean staysRule(int carried, boolean waiting, double ownerDist)
	{
		return (carried > 0) && waiting && (ownerDist >= 0) && (ownerDist <= AiCompanion.HEAR_RANGE);
	}

	/**
	 * One look of the service tick ({@code idle}: waiting, no call, no buffer trip, no step, STAY / SIT): carried next to the owner by
	 * somebody else - she follows him, the waiting spot dropped; the place not kept after a failed call - the spot moves with her.
	 * @return {@code true} = she stays with the owner now (the caller drops the call and the buffer trip)
	 */
	static boolean stayWithOwner(Jumps jumps, AiBot bot, Player me, Player boss, boolean waiting, boolean idle, long now)
	{
		final int carried = jumps.look(me.getX(), me.getY(), now, idle && !me.isMoving() && !me.isInCombat(), me.isDead());
		if (!staysRule(carried, waiting, boss == null ? -1 : me.calculateDistance3D(boss)))
		{
			return false;
		}
		jumps.kept();
		AiCompanion.setWait(bot, false, 0, 0, 0);
		bot.getGoals().setMode(AiGoals.Mode.FOLLOW, boss.getName());
		AiCompanion.dbg(bot, "carried " + carried + " by somebody else next to " + boss.getName() + " - stays with him (FOLLOW), the waiting spot dropped");
		return true;
	}

	/** Away from the waiting spot after a failed call of a companion without a home: the spot is where she is now. @return {@code true} = not led back */
	static boolean keepsNoPlace(Jumps jumps, AiBot bot, Player me)
	{
		if (!jumps.loose())
		{
			return false;
		}
		AiCompanion.setWait(bot, true, me.getX(), me.getY(), me.getZ());
		AiCompanion.dbg(bot, "away from the waiting spot after a failed call - waits here, the place is not kept");
		return true;
	}

	/** To the square of Giran and wait there for the owner ({@value AiCompanion#NAME} only), a jump of her own. @return {@code false} = could not jump now, try again */
	static boolean home(AiBot bot, Player me, String owner, String why, Jumps jumps)
	{
		if ((Math.hypot(me.getX() - AiTrip.SQUARE_X, me.getY() - AiTrip.SQUARE_Y) > AiCompanion.HOME_NEAR) && !bot.jumpTo(new Location(AiTrip.SQUARE_X, AiTrip.SQUARE_Y, AiTrip.SQUARE_Z), "companion home: " + why))
		{
			return false;
		}
		jumps.moved();
		jumps.kept();
		bot.getGoals().setMode(AiGoals.Mode.STAY, owner);
		AiCompanion.setWait(bot, true, AiTrip.SQUARE_X, AiTrip.SQUARE_Y, AiTrip.SQUARE_Z);
		AiCompanion.dbg(bot, "home on the square of Giran (" + why + ")");
		return true;
	}

	/**
	 * Spots around {@code ox, oy}: the directions of a ring every 360 / {@code dirs} degrees, from the back of the one standing there
	 * ({@code heading} of the core: 0..65535, 0 = +x, growing towards +y, as {@code LocationUtil.calculateHeadingFrom}) and then both sides
	 * by turns; the rank of a direction first, the rings in their order inside the rank; at most {@value #MAX_CANDIDATES}.
	 * @return {x, y, ring, direction rank}
	 */
	static List<int[]> candidates(int ox, int oy, int heading, int[] rings, int dirs)
	{
		final List<int[]> out = new ArrayList<>();
		if ((rings == null) || (rings.length == 0) || (dirs <= 0))
		{
			return out;
		}
		final double back = ((heading & 0xFFFF) * ((2 * Math.PI) / 65536.0)) + Math.PI;
		final double step = (2 * Math.PI) / dirs;
		for (int rank = 0; (rank < dirs) && (out.size() < MAX_CANDIDATES); rank++)
		{
			// rank 0 - straight behind, 1 - one step one side, 2 - the other side, 3 - two steps one side...
			final int k = (rank + 1) / 2;
			final double angle = back + ((rank % 2) == 1 ? k * step : -k * step);
			for (int ring : rings)
			{
				if (out.size() >= MAX_CANDIDATES)
				{
					break;
				}
				out.add(new int[]
				{
					ox + (int) Math.round(Math.cos(angle) * ring),
					oy + (int) Math.round(Math.sin(angle) * ring),
					ring,
					rank
				});
			}
		}
		return out;
	}

	/** The spots next to the owner standing at {@code ox, oy} and facing {@code heading}: {@link #NEAR_RINGS} x {@value #NEAR_DIRS}, his back first. */
	static List<int[]> nearSpots(int ox, int oy, int heading)
	{
		return candidates(ox, oy, heading, NEAR_RINGS, NEAR_DIRS);
	}

	/**
	 * The spot to jump to next to the owner ({@code ox, oy, oz} - where he stands now): the first of {@link #nearSpots} whose ground is
	 * within {@value #NEAR_DZ} of his feet and walked to straight from him; none fits - his own spot.
	 * @return {x, y, z, ring, direction rank}; his own spot - ring 0, rank -1
	 */
	static int[] nearSpot(int ox, int oy, int oz, int heading, Ground ground, Straight straight)
	{
		for (int[] c : nearSpots(ox, oy, heading))
		{
			final int z = ground.z(c[0], c[1], oz);
			if ((Math.abs(z - oz) <= NEAR_DZ) && straight.walks(ox, oy, oz, c[0], c[1], z))
			{
				return new int[] { c[0], c[1], z, c[2], c[3] };
			}
		}
		return new int[] { ox, oy, oz, 0, -1 };
	}

	// ---------------------------------------------------------------- Owner 10.12: the fan behind the owner (pure rules)

	/** Her number among the owner's companions ({@code AiCompanion.companionsOf}, any case; the order of the state file - stable), 0 when absent. */
	static int slotIndex(List<String> names, String name)
	{
		return names == null ? 0 : Math.max(0, names.stream().map(n -> n.toLowerCase(Locale.ROOT)).toList().indexOf(String.valueOf(name).toLowerCase(Locale.ROOT)));
	}

	/** Place {@code index} of {@code total} in {@link #FAN}; more than the fan has - the next rows 60 further behind. @return {degrees, distance} */
	static int[] place(int index, int total)
	{
		final int[][] fan = FAN[Math.min(Math.max(total, 1), FAN.length) - 1];
		final int i = Math.max(0, index);
		final int[] p = fan[i % fan.length];
		return new int[] { p[0], p[1] + (60 * (i / fan.length)) };
	}

	/** The owner's {@code heading} (core units, as {@link #candidates}) turned by the angle of her place: her own "behind" for the fan and the jump. */
	static int slotHeading(int index, int total, int heading)
	{
		return (heading + (int) Math.round((place(index, total)[0] * 65536.0) / 360)) & 0xFFFF;
	}

	/** Her place behind the owner facing {@code heading}: {@link #place} on her own "behind" ({@link #slotHeading}). @return {dx, dy} from him */
	static int[] slotOffset(int index, int total, int heading)
	{
		final double back = (slotHeading(index, total, heading) * ((2 * Math.PI) / 65536.0)) + Math.PI;
		final int r = place(index, total)[1];
		return new int[] { (int) Math.round(Math.cos(back) * r), (int) Math.round(Math.sin(back) * r) };
	}

	/** The way the fan looks along: moving and gone {@code dx, dy} of at least {@value #OFF_POINT} since the anchor - his way; else his heading. */
	static int followHeading(int heading, boolean moving, int dx, int dy)
	{
		if (!moving || (Math.hypot(dx, dy) < OFF_POINT))
		{
			return heading & 0xFFFF;
		}
		return (int) Math.round((Math.atan2(dy, dx) * 65536.0) / (2 * Math.PI)) & 0xFFFF;
	}

	/**
	 * A new point only when needed (no new move order every tick - the old twitching "as with a ping"): none yet; the owner went farther than
	 * {@value #OWNER_MOVED} from its anchor; she stands (not on the way) farther than {@code off} from it. On the way, or at it while he stands - no.
	 */
	static boolean repoint(boolean has, double toPoint, int off, double ownerMoved, boolean moving)
	{
		return !has || (ownerMoved > OWNER_MOVED) || (!moving && (toPoint > off));
	}

	/** Runs like the owner; in a fight or farther than {@value #CATCH_UP} from her point - runs anyway. */
	static boolean runs(boolean ownerRuns, boolean fight, double toPoint)
	{
		return ownerRuns || fight || (toPoint > CATCH_UP);
	}

	/** The tick of the service: the follow not looked at for {@value #FOLLOW_GAP_MS} ms, or a fight - she runs again. */
	static boolean runsAgain(long sinceFollowMs, boolean fight)
	{
		return fight || (sinceFollowMs > FOLLOW_GAP_MS);
	}

	// ---------------------------------------------------------------- the run

	/** One tick of the bot. @return the phase after the tick (DONE / FAILED - over) */
	Phase tick(AiBot bot, Player me)
	{
		if ((_phase == Phase.DONE) || (_phase == Phase.FAILED))
		{
			return _phase;
		}
		final long now = System.currentTimeMillis();
		final String owner = AiCompanion.owner(bot);
		final Player viewer = owner == null ? null : bot.findPlayer(owner);
		final Player target = _player == null ? null : bot.findPlayer(_player);
		if ((_player != null) && (target == null))
		{
			return set(bot, Phase.FAILED, _player + " is not online");
		}
		final int tx = target != null ? target.getX() : _px;
		final int ty = target != null ? target.getY() : _py;
		final int tz = target != null ? target.getZ() : _pz;
		switch (_phase)
		{
			case CHECK:
			{
				if (me.isDead() || me.isInCombat())
				{
					return _phase; // Waits: dead (a res comes) or fighting (the fight blocks lead her).
				}
				if (bans(bot, me, viewer, target, tx, ty, tz) == Phase.FAILED)
				{
					return _phase;
				}
				final double dist = Math.hypot(tx - me.getX(), ty - me.getY());
				final Phase next = decide(dist, tz - me.getZ(), _forceJump, _noJump);
				final String forced = _forceJump ? ", jump forced" : "";
				if (next == Phase.JUMP)
				{
					_forced = _forceJump;
					_forceJump = false;
				}
				return set(bot, next, (int) dist + " away, dz " + (tz - me.getZ()) + forced + (_noJump ? ", no jumps here (" + _noJumpWhy + ")" : ""));
			}
			case WALK:
			case RUN:
			{
				final double dist = Math.hypot(tx - me.getX(), ty - me.getY());
				if (!_noJump && (_forceJump || (decide(dist, tz - me.getZ(), false, false) == Phase.JUMP)))
				{
					_forced = _forceJump;
					_forceJump = false;
					bot.halt();
					return set(bot, Phase.JUMP, (int) dist + " away, dz " + (tz - me.getZ()) + (_forced ? " - a jump (forced)" : " - a jump"));
				}
				bot.pace(true); // Owner 10.12: a call is run, never walked (she may have walked after a walking owner).
				final AiMove.Result r = bot.go(tx, ty, tz, ARRIVE, _player != null ? "иду на зов " + _player : "возвращаюсь на место");
				if (r == AiMove.Result.ARRIVED)
				{
					return done(bot, me, viewer);
				}
				if (dist < (_best - PROGRESS))
				{
					_best = dist;
					_progressAt = now;
				}
				if ((r == AiMove.Result.BLOCKED) || ((now - _progressAt) > STALL_MS))
				{
					final String why = r == AiMove.Result.BLOCKED ? "the way is BLOCKED" : "no progress for " + (STALL_MS / 1000) + " s";
					if (_noJump)
					{
						return fail(bot, me, viewer, AiCompanion.SAY_NO_WAY, why + ", no jumps here (" + _noJumpWhy + ")");
					}
					// Stuck on the way: a forced jump (it counts in the limiter, so a place she keeps getting stuck at ends in FAILED).
					_forced = true;
					_forceJump = false;
					bot.halt();
					return set(bot, Phase.JUMP, why + " (" + (int) dist + " away) - a jump (forced)");
				}
				return _phase;
			}
			case JUMP:
			{
				return jump(bot, me, viewer, target, tx, ty, tz, now);
			}
			default:
			{
				return _phase;
			}
		}
	}

	/**
	 * The bans, the same in CHECK and right before a jump (the owner may have walked into a dungeon, a siege, the Olympiad since):
	 * she may not come ({@link #mayCome}) - FAILED with the reason; a siege, a Seven Signs dungeon, a zone without summons (hers or the
	 * goal's, {@link #noJumpWhy}) - only on foot, no way - "нет дороги". Sets {@code _noJump} / {@code _noJumpWhy}.
	 * @return {@link #banStep}: FAILED (the call failed here), WALK (no jumps), {@code null} - jumps allowed
	 */
	private Phase bans(AiBot bot, Player me, Player viewer, Player target, int tx, int ty, int tz)
	{
		final String why = target == null ? null : mayCome(target.isInOlympiadMode(), target.isJailed(), target.isInBoat(), target.inObserverMode(), target.getInstanceId() != me.getInstanceId());
		final String mine = noJumpWhy(me.isInsideZone(ZoneId.SIEGE), me.isIn7sDungeon(), me.getX(), me.getY(), me.getZ(), me.isInsideZone(ZoneId.NO_SUMMON_FRIEND), "hers");
		_noJumpWhy = (mine != null) || (target == null) ? mine : noJumpWhy(target.isInsideZone(ZoneId.SIEGE), target.isIn7sDungeon(), tx, ty, tz, target.isInsideZone(ZoneId.NO_SUMMON_FRIEND), "the goal's");
		_noJump = _noJumpWhy != null;
		final Phase step = banStep(why, _noJumpWhy);
		if (step == Phase.FAILED)
		{
			_cannotCome = true;
			fail(bot, me, viewer, String.format(AiCompanion.SAY_CANNOT_COME, why), "cannot come: " + why);
		}
		return step;
	}

	/** @return FAILED - she may not come ({@code cannotCome}, first), WALK - no jumps ({@code noJumpWhy}), {@code null} - jumps allowed */
	static Phase banStep(String cannotCome, String noJumpWhy)
	{
		return cannotCome != null ? Phase.FAILED : noJumpWhy != null ? Phase.WALK : null;
	}

	/**
	 * The JUMP tick: the bans looked at again ({@link #bans}: may not come - FAILED, no jumps - WALK); the distance looked at again
	 * ({@link #jumpStep}: carried next to the goal - DONE, close by - WALK, no jump); to the owner - next to where he stands now
	 * ({@link #nearSpot}), to the waiting spot - right onto it; the limiter only for {@link #limited} jumps.
	 */
	private Phase jump(AiBot bot, Player me, Player viewer, Player target, int tx, int ty, int tz, long now)
	{
		if (_forceJump)
		{
			_forceJump = false;
			_forced = true; // Stuck again while waiting for the jump.
		}
		final Phase banned = bans(bot, me, viewer, target, tx, ty, tz);
		if (banned == Phase.FAILED)
		{
			return _phase;
		}
		if (banned == Phase.WALK)
		{
			_forced = false;
			return set(bot, Phase.WALK, "no jumps here: " + _noJumpWhy);
		}
		final double dist = Math.hypot(tx - me.getX(), ty - me.getY());
		final int dz = tz - me.getZ();
		final Phase step = jumpStep(dist, dz, _forced);
		if (step == Phase.DONE)
		{
			return done(bot, me, viewer);
		}
		if (step == Phase.WALK)
		{
			return set(bot, Phase.WALK, (int) dist + " away, dz " + dz + " - close by now, no jump");
		}
		final boolean limited = limited(_player, _forced);
		if (!_jumps.mayJump(now, limited))
		{
			return fail(bot, me, viewer, AiCompanion.SAY_JUMPS_SPENT, "more than " + Jumps.MAX + " jumps in " + (Jumps.WINDOW_MS / 60_000) + " min");
		}
		final int[] spot;
		final String how;
		if (target == null)
		{
			spot = new int[] { tx, ty, tz };
			how = "the waiting spot itself";
		}
		else
		{
			final int instanceId = target.getInstanceId();
			final List<String> fan = AiCompanion.companionsOf(_player); // Owner 10.12: each one from her own "behind" - jumping together, not onto one spot.
			final int heading = slotHeading(slotIndex(fan, bot.getName()), fan.size(), target.getHeading());
			spot = nearSpot(tx, ty, tz, heading, AiMove::groundZ, (x, y, z, sx, sy, sz) -> "direct".equals(AiMove.reach(x, y, z, sx, sy, sz, instanceId)));
			how = spot[4] < 0 ? "the owner's own spot (no spot of the rings walked to straight)" : "ring " + spot[3] + ", rank " + spot[4] + ", direct";
		}
		if (!bot.jumpTo(new Location(spot[0], spot[1], spot[2]), _player != null ? "companion: to " + _player : "companion: back to the spot"))
		{
			if ((now - _phaseAt) > STALL_MS)
			{
				return fail(bot, me, viewer, AiCompanion.SAY_NO_WAY, "could not jump for " + (STALL_MS / 1000) + " s");
			}
			return _phase; // Dead / teleporting / escaping now: again next tick.
		}
		_jumps.jumped(now, limited);
		_forced = false;
		if (target == null)
		{
			return done(bot, me, viewer);
		}
		return set(bot, Phase.RUN, "jumped to " + spot[0] + "," + spot[1] + "," + spot[2] + " (" + (int) Math.hypot(tx - spot[0], ty - spot[1]) + " from the goal): " + how + (limited ? ", counted" : ""));
	}

	private Phase done(AiBot bot, Player me, Player viewer)
	{
		final String owner = AiCompanion.owner(bot);
		if (_player != null)
		{
			bot.getGoals().setMode(_startMode == AiGoals.Mode.FOLLOW ? AiGoals.Mode.FOLLOW : AiGoals.Mode.ASSIST, _player);
			AiCompanion.setWait(bot, false, 0, 0, 0);
		}
		else
		{
			bot.getGoals().setMode(AiGoals.Mode.STAY, (owner != null) && (viewer != null) ? owner : null);
			AiCompanion.setWait(bot, true, _px, _py, _pz);
		}
		return set(bot, Phase.DONE, "at " + me.getX() + "," + me.getY() + "," + me.getZ());
	}

	/** FAILED: the line is said by the service ({@link #failLine}), with the way home when she has one. */
	private Phase fail(AiBot bot, Player me, Player viewer, String line, String why)
	{
		_failLine = line;
		bot.getGoals().setMode(AiGoals.Mode.STAY, viewer != null ? viewer.getName() : null);
		return set(bot, Phase.FAILED, why);
	}

	private Phase set(AiBot bot, Phase next, String why)
	{
		AiCompanion.dbg(bot, "call " + (_player != null ? "to " + _player : "to the spot " + _px + "," + _py + "," + _pz) + ": " + _phase + " -> " + next + " (" + why + ")");
		if (next != _phase)
		{
			_phaseAt = System.currentTimeMillis();
			_progressAt = _phaseAt;
			_best = Double.MAX_VALUE;
		}
		_phase = next;
		return next;
	}
}
