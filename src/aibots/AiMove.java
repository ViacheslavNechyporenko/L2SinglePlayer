/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Bot navigation: walking to a point around obstacles (geodata pathfinding), progress watchdog, "stuck" reports.
 * Part of the bot body: like AiBot and AiSocial it may call the Mobius core (geodata only).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.network.serverpackets.ValidateLocation;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Guard;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.pathfinding.GeoLocation;
import org.l2jmobius.gameserver.geoengine.pathfinding.PathFinding;

/**
 * How a bot walks, like a player clicking on the ground:
 * <ol>
 * <li>Long ways are cut into hops of up to {@value #HOP} (the core pathfinding buffer covers ~3500 units).</li>
 * <li>Each hop target is checked before walking: a free straight line, or a path around walls found by the core
 * {@code PathFinding} (the same search {@code Creature.moveToLocation} does). The hop target is given to the core
 * <b>as is</b> (not clipped at the first wall), so the core walks the found path through doors and arches.</li>
 * <li>If the straight direction is blocked, side directions are tried (detours, up to 150 degrees off), shorter hops too;
 * recently used hop points are avoided, so the bot does not run back and forth.</li>
 * <li>Watchdog: no progress towards the goal for {@value #STALL_MS} ms = one failure (a new detour is chosen);
 * after {@value #MAX_FAILURES} failures the goal is reported {@link Result#BLOCKED} - the caller picks another goal.</li>
 * <li>Roads (R1): a goal farther than {@code AiRoutes.NEAR_WALK} is walked along the road graph (kb\routes.json): the bot walks
 * to the nearest road node with the hop planner above, then from point to point of the road (each point is a checked straight
 * walk, the next one is ordered before the bot stops), then to the goal. Progress is measured along the road. A road node the
 * bot cannot reach is skipped and the road planned again; stuck twice on the road = the rest is walked with the hop planner.</li>
 * </ol>
 * <li>R4-fix (U2, P1, U3): a learned route ({@link AiLearned}) that ends at the goal is walked first. Stuck = another way at once:
 * standing {@value #STALL_MS} ms is a failure; near the goal no progress for {@value #NEAR_LOST_MS} ms is a failure too, and each
 * failure there tries another approach point (a wider ring around the goal, another side), the second one walks back along the own
 * trail first, and for an NPC the core's own "talk to" walk (like a player's click) is tried. A goal reached after failures teaches
 * its trail to every bot; a goal not reached in 10 minutes is reported (route_problems.json); an NPC given up is banned for all.</li>
 * </ol>
 * Callers call {@link #go} on every tick for as long as they want the destination; the same goal keeps its watchdog.
 */
final class AiMove
{
	enum Result
	{
		/** Walking (or about to walk) towards the goal. */
		MOVING,
		/** Within the arrive distance. */
		ARRIVED,
		/** No way found / no progress for too long: choose something else. */
		BLOCKED
	}

	static final int HOP = 2500; // Core: a player order longer than 3000 skips the geodata path search.
	private static final int[] DETOURS =
	{
		0,
		25,
		-25,
		50,
		-50,
		75,
		-75,
		105,
		-105,
		135,
		-135,
		165,
		-165
	};
	private static final int PROGRESS_STEP = 120; // Getting this much closer to the goal counts as progress.
	private static final long STALL_MS = 4_000; // Wants to walk but stands (moved < STALL_MOVE) this long = stuck at an obstacle (R4-fix: was 8 s).
	private static final int STALL_MOVE = 150;
	private static final long LOST_MS = 90_000; // Walks but gets no closer this long = no way (a detour may lose ground for a while).
	static final int MAX_FAILURES = 5;
	static final int SAME_GOAL = 400; // A goal moved less than this is the same goal (a walking player, a monster).
	private static final int TABU_RADIUS = 450;
	private static final int TABU_SIZE = 24;
	private static final long RESUME_GAP_MS = 4500; // No go() call for longer than this = the walk was paused.
	static final int DETOUR_LOSS = 1500; // After a failure a hop may lead up to this much further from the goal (around a lake, out of a dead end).
	/** R4-fix U2: within this of the goal, no progress for {@value #NEAR_LOST_MS} ms is a failure (another approach), not 90 s of circling. */
	private static final int NEAR_GOAL = 1500;
	private static final long NEAR_LOST_MS = 25_000;
	/** Trail sampling (own walk, players): a point every this many units. */
	private static final int TRAIL_STEP = 120;
	/** ADR-0120: the core moves nobody for 2.5 s after "stand up"; a bot that does not get up for this long is stuck by the usual rules. */
	private static final long RISE_MS = 3000;
	private static final long RISE_MAX_MS = 15_000;
	/** A goal this long without arriving is a dead end for the user (U3). */
	private static final long PROBLEM_MS = AiLearned.PROBLEM_MINUTES * 60_000L;
	/** Efforts towards goals not wanted for this long are forgotten. */
	private static final long EFFORT_FORGET_MS = 4 * 60_000L;
	/** Players' walked trails (passive route learning, "show me" routes): kept this long. */
	private static final long PLAYER_TRAIL_MS = 12 * 60_000L;
	private static final Map<Integer, Deque<long[]>> PLAYER_TRAILS = new ConcurrentHashMap<>();

	private final AiBot _bot;
	private int _gx;
	private int _gy;
	private int _gz;
	private boolean _hasGoal;
	private String _why = "-";
	private long _goalSince;
	private double _best;
	private long _lastProgress;
	private int _stillX;
	private int _stillY;
	private long _stillSince;
	private long _riseUntil; // ADR-0120: getting up before the walk.
	private long _riseSince;
	private long _lastCall;
	private int _failures;
	private int _side = 1;
	private final Deque<int[]> _tabu = new ArrayDeque<>();
	private volatile String _status = "";
	private AiRoutes.Route _route;
	private int _routeIdx;
	private double[] _routeLeft; // Road length from point i to the end of the road.
	private boolean _routeTried;
	private int _routeFailures;
	private final java.util.Set<Integer> _skipNodes = new java.util.HashSet<>();
	/** Core 03.12: the last "a red name does not go to town" line. */
	private long _redTownLog;
	/**
	 * Core 04.12 (user quiz 04.12): a red name on its way to the town guards to die (AiHunt.guardTick) - the town is not refused, the guards
	 * are no circles to walk round, its road may go through the town.
	 */
	private volatile boolean _redTownOk;

	/** Core 04.12: see {@link #_redTownOk}. */
	void setRedTownOk(boolean ok)
	{
		_redTownOk = ok;
	}
	private int _npcId; // The goal is this NPC (goNpc): the core's "talk to" walk is tried, a give-up bans it for every bot.
	private Npc _npc;
	/** Owner 28.12: the NPC (object id) this bot last took a place at, and the number of that place ({@link #npcPlace}). */
	private int _placeNpc;
	private int _place;
	private String _npcName = "";
	private long _interactAt;
	private boolean _learnedRoad; // The road being walked is a learned route.
	/** 11.12 (walk quiz): the learned route of this goal did not lead (stuck, pulled off, a segment not walkable, ended short) - not taken again. */
	private boolean _learnedFailed;
	/** 11.12: the bot's own lane points of the road being walked (null - not worked out yet), its lane slot, lanes and corner cuts on. */
	private int[][] _lane;
	private int _laneSlot;
	private boolean _laneOn;
	/** ADR-0108 (owner quiz 24.12): the road is walked by the bot's own gait (AiWalkStyle) instead of the fixed lane slot. */
	private boolean _styled;
	/** ADR-0108: the road point a goal road begins at (its anchor) - it is not moved; -1 - none on this road. */
	private int _keepIdx = -1;
	/** ADR-0108: the seed of the bot (0 - not asked yet), of the trip (0 - none), the goal of the trip and when it was wanted last. */
	private long _walker;
	private long _trip;
	private int _tripX;
	private int _tripY;
	private long _tripAt;
	/** ADR-0108: the goal is another player or a creature that moves (a leader, an owner, a partner, a monster) - no stops and no dashes on the way. */
	private boolean _liveGoal;
	/** ADR-0108: the last go() in a fight. */
	private long _fightAt;
	/** ADR-0108: the bot stands until then (0 - it does not), and up to when the watchdogs have been moved on over the stand. */
	private long _pauseUntil;
	private long _pauseSeen;
	/** ADR-0108: the walk since the last stop (game units), where it was counted last, the number of the next stop, the end of the last one. */
	private double _walked;
	private int _walkX;
	private int _walkY;
	private int _stopNo;
	private long _stoppedAt;
	private boolean _walkInTown;
	/** ADR-0108: the leg walked in dashes - its end, its number in the trip, the dashes left after the next one. */
	private int _dashX;
	private int _dashY;
	private int _dashNo;
	private int _dashLeft;
	/** ADR-0108: {x, y, z, goal x, goal y} where the bot stops beside the NPC it goes to; the goal itself in x, y - as before; {@code null} - not chosen yet. */
	private int[] _spot;
	/** 11.12: the geodata path being walked keeps out of no aggressive monster (its points may be moved to a lane and cut). */
	private boolean _geoClear;
	/** 11.12: {x, y} of the goal the bot stepped aside at (another player on its spot) - the same goal counts as reached from there. */
	private int[] _crowdGoal;
	/** 11.12 (review): {x, y, z} of the step aside ordered at {@link #_crowdGoal} ({@code null} - no spot was found, no step), when ordered. */
	private int[] _crowdTo;
	private long _crowdAt;
	/** User quiz 25.12: the caller walks up to an NPC to act on him ({@link #goAct}, {@link #goNpc}) - no step aside at him. */
	private boolean _acts;
	/**
	 * ADR-0146 (quest lab 27.12, Q211: the bot stood on the cliff 600 above Gorr - at his spot by the map, "arrived" by the floor gap of 800):
	 * the caller wants the level of the goal itself ({@link #goLevel}) - the walk is not over more than {@value #LEVEL_GAP} above or below it.
	 */
	private boolean _level;
	static final int LEVEL_GAP = 300;
	private int[] _retreat; // R4-fix U2: walking back along the own trail before another try.
	private long _retreatUntil;
	// R4-fix3: the walk is continued between the 3 s ticks (pump), and a bot bouncing in one place is noticed.
	private int _arrive = 100;
	/** Third look: the walk now leads to the bot's own place by an NPC; the NPC (object id) where such a walk was refused. */
	private boolean _ownGoal;
	private int _noOwnNpc;
	private long _lastCallerCall; // Last go() by a caller (not by the pump): the pump only continues a walk somebody still wants.
	private int _anchorX;
	private int _anchorY;
	private long _anchorSince;
	/** R4-fix3: the pump continues a walk only this long after the caller's last go() (a bit more than one tick). */
	private static final long PUMP_WINDOW_MS = 3600;
	/** R4-fix3: walking but staying within this radius for {@value #BOUNCE_MS} ms without progress = bouncing (30.10: Jorka 2 min between two points). */
	private static final int BOUNCE_RADIUS = 650;
	private static final long BOUNCE_MS = 30_000;
	// Core 06.11b: exact geodata paths (AiPath) instead of guessing with hops and detours.
	/** A goal this close (straight) is walked by an exact geodata path when it cannot be walked straight. */
	static final int GEO_GOAL = 9000;
	/** Geodata searches per goal (the first one, then after failures with the stuck points avoided). */
	private static final int GEO_MAX_SEARCHES = 4;
	/** A search not answered in this time is given up (the hop planner walks meanwhile); one already running - {@link AiPath#worthWaiting}. */
	private static final long GEO_WAIT_MS = 6000;
	/** Frozen: the walk is wanted, the bot is not busy, but it does not move at all for this long (06.11: 7 bots in clan hall doors). */
	private static final long FROZEN_MS = 10_000;
	private static final int FROZEN_MOVE = 25;
	private AiPath.Ticket _geoTicket;
	private int _geoJoin = -1; // >= 0: the searched path joins the road being walked at this point; -1: it goes to the goal
	private AiRoutes.Route _geoJoinRoad;
	private int _geoSearches;
	private boolean _geoGoalFailed;
	private boolean _geoRoad; // The road being walked is a geodata path.
	private final List<int[]> _geoAvoid = new ArrayList<>();
	private int _frozenX;
	private int _frozenY;
	private long _frozenSince;
	private long _lastFrozenAt;
	private int _frozenCount;
	private long _frozenLastCall;
	/**
	 * Core 07.11c: stuck at one place this many times within {@value #REPEAT_STUCK_MS} ms - whatever the goal, across teleports and
	 * re-plans - the way through there is closed: the goal is BLOCKED at once and the caller picks another spot / zone / way. 07.11:
	 * Ulka on the ledge above the Hidden Veins (117 752, -182 568) and Kalek on the Orc Town plateau edge were stuck at the same point
	 * dozens of times; each /unstuck started the 5-failure count from zero.
	 * E10 (run 14.12: 1 692 REPEATED lines - three 4 s stalls in a row at one goal gave a walk up in ~10 s): what is counted are
	 * separate stuck episodes ({@link #stuckEpisodes}) - stalls in a row at the same goal and place are one episode until the bot walks
	 * farther than {@value #REPEAT_STUCK_RADIUS} away or takes another goal; one episode holds at most {@value #MAX_FAILURES} stalls.
	 */
	static final int REPEAT_STUCK = 3;
	static final int REPEAT_STUCK_RADIUS = 500;
	static final long REPEAT_STUCK_MS = 20 * 60_000L;
	/** E10: an entry of {@link #_stuckPlaces}: [x, y, time of the first stall, goal x, goal y, open 1 / 0, stalls in the episode]. */
	static final int STUCK_OPEN = 5;
	static final int STUCK_STALLS = 6;
	/** E10: at most this many entries are kept in {@link #_stuckPlaces}. */
	static final int STUCK_KEEP = 40;
	/**
	 * Core 08.11 (08.11 05:32-07:23: Torra stood 2 hours at 142 552, 26 056 on the Aden road to Vanor Silenos - "REPEATED ... BLOCKED"
	 * every 6 s, 3 364 times by 8 bots): the BLOCKED answer of {@link #pump} reached nobody, and a bot that cannot leave the spot at all
	 * gave up goal after goal. Two REPEATED within this time at one place = the bot is caught there: trap noted, escape to town.
	 */
	private static final long TRAPPED_REPEAT_MS = 120_000L;
	private static final int WATCH_TRAP_RADIUS = 300;
	private long _lastRepeatAt;
	private int _lastRepeatX;
	private int _lastRepeatY;
	/** Core 08.11: BLOCKED answered to {@link #pump} - handed to the caller's next go() for the same goal. */
	private boolean _pumpBlocked;
	private int _pumpBlockedX;
	private int _pumpBlockedY;
	/** ADR-0059: go() runs for {@link #pump} (between the caller's ticks) - the hot spot sampler takes one position per caller's tick only. */
	private boolean _pumping;
	/** The recent stuck episodes of this bot (any goal), oldest first - the entry layout at {@link #STUCK_OPEN}. */
	private final Deque<long[]> _stuckPlaces = new ArrayDeque<>();
	/** E10: [x, y, z] of the last move order of this walk (the current hop), {@code null} before the first one - the STUCK lines check it. */
	private int[] _hop;
	/** E10: the search {@link #dangerAhead} started (a way round aggressive monsters) and the monster it goes round. */
	private AiPath.Ticket _geoDangerFor;
	private int _geoDangerCamp;
	/** Set by {@link #frozen} when the freeze was the {@value #REPEAT_STUCK}th stuck at one place: go() answers BLOCKED. */
	private boolean _frozenBlocked;
	/** The effort of the goal being walked (set by go(); the repeated stuck reports the place for the route editor). */
	private Effort _curEffort;

	/** Everything spent on one goal across retries (BLOCKED and asked again): for learning the way and the dead-end report. */
	private static final class Effort
	{
		final long since = System.currentTimeMillis();
		final int[] from;
		final List<int[]> trail = new ArrayList<>();
		final List<int[]> stuck = new ArrayList<>();
		long lastSeen = System.currentTimeMillis();
		int failures;
		boolean reported;

		Effort(int[] from)
		{
			this.from = from;
		}
	}

	private final Map<Long, Effort> _efforts = new java.util.HashMap<>();
	/** Within this of the next road point the bot is ordered to the point after it (no stop at each point). */
	static final int ROAD_ADVANCE = 350;
	/** ADR-0109: the bot stands on a road point within this (a geodata cell is 16). */
	static final int ROAD_EXACT = 20;
	private static final int ROAD_MAX_FAILURES = 2;

	AiMove(AiBot bot)
	{
		_bot = bot;
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String category, String message)
	{
		AiDebugLog.log(_bot.getName(), category, message);
	}

	/** The goal {x, y} of the walk a caller asked for within the last {@code ms} (a fight may have paused it), {@code null} - none. */
	synchronized int[] walkGoal(long ms)
	{
		return _hasGoal && ((System.currentTimeMillis() - _lastCall) <= ms) ? new int[]
		{
			_gx,
			_gy
		} : null;
	}

	/** Forget the current goal (new activity). */
	synchronized void reset()
	{
		_hasGoal = false;
		_failures = 0;
		_tabu.clear();
		_thresholdTries = 0;
		_status = "";
		dropRoad();
		_skipNodes.clear();
		_retreat = null;
		_learnedFailed = false;
		_pauseUntil = 0; // ADR-0108.
		_crowdGoal = null; // User quiz 25.12: the step aside belongs to the forgotten goal.
		_crowdTo = null;
		_crowdAt = 0;
		_acts = false;
		_level = false;
		dropGeo();
	}

	private void dropGeo()
	{
		AiPath.cancel(_geoTicket); // ADR-0136: nobody waits for it - the workers do not search it.
		_geoTicket = null;
		_geoJoin = -1;
		_geoJoinRoad = null;
		_geoDangerFor = null;
		_geoSearches = 0;
		_geoGoalFailed = false;
		_geoAvoid.clear();
		_dangerKnown.clear();
		_dangerReplans = 0;
		_dangerReplanAt = 0;
		_dangerCache = null;
		_deadlyCache = null; // User quiz 25.12: the deadly circles and the ways round them belong to the goal.
		_deadlyReplans = 0;
		_deadlyRound = false;
		_deadlySearch = false;
		_deadlyWide = false;
		_deadlyRoad = false;
		_deadlyCamp = null;
		_deadlyFailed = null;
		_deadlyHop = null;
	}

	/**
	 * Walks to an NPC (R4-fix): like {@link #go}, plus the final approach "like a player's click" (the core's talk-to walk) when
	 * the hop planner fails near him; giving him up bans him for every bot for {@value AiLearned#BAN_HOURS} h; arriving after failures
	 * teaches the way to every bot.
	 */
	synchronized Result goNpc(Npc npc, int arrive, String why)
	{
		if (npc == null)
		{
			return Result.BLOCKED;
		}
		final boolean newGoal = !_hasGoal || (Math.hypot(npc.getX() - _gx, npc.getY() - _gy) > SAME_GOAL);
		_lastCallerCall = System.currentTimeMillis();
		_acts = true;
		if (_pumpBlocked && _deadlyBlocked && (Math.hypot(npc.getX() - _pumpBlockedX, npc.getY() - _pumpBlockedY) <= SAME_GOAL))
		{
			_pumpBlocked = false;
			return Result.BLOCKED; // User quiz 25.12: the pump found the way shut by deadly monsters - the caller must learn it.
		}
		_deadlyBlocked = false;
		// Owner 28.12: a walk up to an NPC ends on the bot's own place around it, not on the one spot of everybody (the step aside is
		// not made at an NPC - user quiz 25.12); the place is never farther from the NPC than the caller's arrive. An exact walk (arrive under CROWD_EXACT_ARRIVE) and an NPC with no free place: as before.
		final Player walker = _bot.getPlayer();
		int[] own = (walker != null) && stepsAsideAt(arrive) && (_noOwnNpc != npc.getObjectId()) ? ownSpot(npc.getX(), npc.getY(), npc.getZ(), npcPlace(npc), NPC_SPOT_MIN, Math.min(NPC_SPOT_MAX, arrive - OWN_ARRIVE - 5), walker.getInstanceId()) : null;
		// The review of 29.12 (third look; owner: "check from the bot, no shared ban"): ownSpot looks from the NPC - behind a counter
		// its place may be on the NPC's side. Near the NPC the bot looks itself: no straight walk from where it stands to the place -
		// to the NPC as before; and a walk to the place that failed once is not tried again at this NPC.
		if ((own != null) && ((_ownGoal && (_failures > 0)) || ((walker.calculateDistance3D(npc) <= OWN_LOOK) && !walkStraight(GeoEngine.getInstance(), walker.getX(), walker.getY(), walker.getZ(), own[0], own[1], own[2], walker.getInstanceId()))))
		{
			if (dbg())
			{
				dbg("MOVE", why + ": the own place at " + npc.getName() + " is not walked to from here (" + (_failures > 0 ? "the walk failed" : "no straight walk") + ") - to the NPC itself, as before");
			}
			_noOwnNpc = npc.getObjectId();
			own = null;
		}
		_ownGoal = own != null;
		Result result = own == null ? go(npc.getX(), npc.getY(), npc.getZ(), arrive, why, npc) : go(own[0], own[1], own[2], OWN_ARRIVE, why, npc);
		if ((own != null) && (result == Result.BLOCKED))
		{
			_noOwnNpc = npc.getObjectId();
			_ownGoal = false;
			result = go(npc.getX(), npc.getY(), npc.getZ(), arrive, why, npc);
		}
		if (newGoal && (result == Result.MOVING))
		{
			_npc = npc;
		}
		return result;
	}
	
	private void dropRoad()
	{
		_route = null;
		_routeTried = false;
		_routeFailures = 0;
		_geoRoad = false;
	}
	
	/**
	 * U4 (map editor): what the walk looks like now - the goal, the road being walked (its points and the next one) and the recent
	 * stuck points of this bot (any goal, {@link #REPEAT_STUCK_MS}).
	 * @param goal [x, y, z] or {@code null} without a goal
	 */
	/** U4 (map editor): what the bot walks now; roadKind "road" (the graph), "geo" (an AiPath geodata path), "learned", "" (none). */
	record MapState(int[] goal, String why, List<int[]> road, int roadIdx, String roadName, String roadKind, List<int[]> stuck)
	{
	}

	synchronized MapState mapState()
	{
		final AiRoutes.Route r = _route;
		final List<int[]> stuck = new ArrayList<>();
		for (long[] p : _stuckPlaces)
		{
			stuck.add(new int[] { (int) p[0], (int) p[1] });
		}
		final String kind = r == null ? "" : _learnedRoad ? "learned" : _geoRoad ? "geo" : "road";
		return new MapState(_hasGoal ? new int[] { _gx, _gy, _gz } : null, _hasGoal ? _why : "", r == null ? List.of() : List.copyOf(r.pts()), _routeIdx, r == null ? "" : r.entry() + " -> " + r.exit(), kind, stuck);
	}

	/** "" or the road being walked ("road Orc Town gk -> Zone #3, point 4/17") for the debug state line. */
	synchronized String roadText()
	{
		final AiRoutes.Route r = _route;
		return r == null ? "" : "road " + r.entry() + " -> " + r.exit() + ", point " + (_routeIdx + 1) + "/" + r.pts().size();
	}

	/** "", or a short Russian description of a blocked way for the chat persona ("не могу пройти к ... уже 40 с"). */
	String stuckText()
	{
		return _status;
	}

	/** Seconds the current goal has been followed without reaching it. */
	synchronized long goalSeconds()
	{
		return _hasGoal ? (System.currentTimeMillis() - _goalSince) / 1000 : 0;
	}

	/**
	 * Walks towards (x, y, z); call every tick while the goal is wanted.
	 * @param arrive distance at which the goal counts as reached
	 * @param why goal description (debug log, chat persona)
	 * @return {@link Result#ARRIVED}, {@link Result#MOVING}, or {@link Result#BLOCKED} when the goal cannot be reached
	 */
	synchronized Result go(int x, int y, int z, int arrive, String why)
	{
		_level = false;
		return walk(x, y, z, arrive, why, false);
	}

	/** ADR-0146: like {@link #go}, but the bot has arrived only on the level of the goal (a ledge above a monster's place is not its place). */
	synchronized Result goLevel(int x, int y, int z, int arrive, String why)
	{
		_level = true;
		return walk(x, y, z, arrive, why, false);
	}

	/** Pure (ADR-0146): the goal of a walk to a level lies on another one. */
	static boolean otherLevel(boolean level, int dz)
	{
		return level && (Math.abs(dz) > LEVEL_GAP);
	}

	/**
	 * User quiz 25.12 (196 of 203 stands beside a gatekeeper: the bot stepped out of the crowd past the talk distance, the walk said ARRIVED
	 * from there, and the caller walked it back for ever): the walk up to an NPC whose service the caller takes the moment it is near - a
	 * teleport, an entrance, a buff. Like {@link #go}, but the bot never steps aside there: it runs into the crowd and is gone.
	 */
	synchronized Result goAct(int x, int y, int z, int arrive, String why)
	{
		return walk(x, y, z, arrive, why, true);
	}

	private Result walk(int x, int y, int z, int arrive, String why, boolean acts)
	{
		_lastCallerCall = System.currentTimeMillis();
		_acts = acts;
		if (_pumpBlocked)
		{
			_pumpBlocked = false;
			if (Math.hypot(x - _pumpBlockedX, y - _pumpBlockedY) <= SAME_GOAL)
			{
				return Result.BLOCKED; // Core 08.11: the pump found the goal blocked between two calls of the caller.
			}
		}
		_deadlyBlocked = false;
		return go(x, y, z, arrive, why, null);
	}

	/** ADR-0129 (user quiz 25.12): the hunt walks to a monster it has chosen and the autoplay has none - it stood at every hop until the next tick. */
	private boolean toMob(Player player)
	{
		final String why = _why;
		return AiLoot.on() && (player.getTarget() == null) && (why != null) && why.startsWith(AiHunt.TO_MOB) && !_bot.getHunt().looting().leads();
	}

	/**
	 * R4-fix3: called every ~0.6 s by AiBot. The callers order the walk once per 3 s tick, so a bot that reached its hop or road
	 * point early stood until the next tick (stop-go). If the bot stands, is not busy and somebody still wants this goal, the next
	 * hop / road point is ordered now.
	 */
	synchronized void pump(Player player) // ADR-0129: with the autoplay on - only the walk to a chosen monster (toMob).
	{
		if (!_hasGoal || ((System.currentTimeMillis() - _lastCallerCall) > PUMP_WINDOW_MS) || (player == null) || player.isDead() || player.isTeleporting())
		{
			return;
		}
		if (player.isMoving() || player.isSitting() || player.isCastingNow() || player.isAttackingNow() || (player.isAutoPlaying() && !toMob(player)) || player.isMovementDisabled())
		{
			return;
		}
		final org.l2jmobius.gameserver.ai.Intention intention = player.getAI().getIntention();
		if ((intention != org.l2jmobius.gameserver.ai.Intention.IDLE) && (intention != org.l2jmobius.gameserver.ai.Intention.ACTIVE) && (intention != org.l2jmobius.gameserver.ai.Intention.MOVE_TO))
		{
			return; // Attacking, picking up, talking: the caller decides.
		}
		final int gx = _gx;
		final int gy = _gy;
		_pumping = true;
		final Result pumped;
		try
		{
			pumped = go(_gx, _gy, _gz, _arrive, _why, _npc);
		}
		finally
		{
			_pumping = false;
		}
		if (pumped == Result.BLOCKED)
		{
			_pumpBlocked = true; // Core 08.11: the caller learns it at its next go() (was: lost - the caller walked the same way again).
			_pumpBlockedX = gx;
			_pumpBlockedY = gy;
		}
	}

	/**
	 * ADR-0120 (run 25.12: Sigdor sat 40 min under the walk orders of its festival team, six bots of a dungeon party 545 lines "MOVEMENT
	 * DISABLED"): the core does not move a sitting player, so whoever sends the bot somewhere gets it up first.
	 */
	static boolean rises(boolean sits, boolean rising, long waited)
	{
		return (sits || rising) && (waited <= RISE_MAX_MS);
	}

	private boolean getsUp(Player player, long now)
	{
		final boolean sits = player.isSitting() && !player.isInStoreMode();
		final boolean rising = now < _riseUntil;
		if (!sits && !rising)
		{
			_riseSince = 0;
			return false;
		}
		if (_riseSince == 0)
		{
			_riseSince = now;
		}
		if (!rises(sits, rising, now - _riseSince))
		{
			return false;
		}
		if (sits)
		{
			_bot.stand();
			_riseUntil = now + RISE_MS;
		}
		return true;
	}

	private Result go(int x, int y, int z, int arrive, String why, Npc npc)
	{
		final Player player = _bot.getPlayer();
		if ((player == null) || player.isDead())
		{
			return Result.BLOCKED;
		}
		final long now = System.currentTimeMillis();
		if ((player.getKarma() > 0) && !_redTownOk && AiKarma.inTown(x, y) && !AiKarma.inTown(player.getX(), player.getY()))
		{
			// Core 03.12 (user quiz 03.12): a red name does not walk into a town - the guards kill it there and the gatekeepers, merchants and
			// the warehouse refuse it. Whoever asked gets BLOCKED and chooses something else.
			if (dbg() && ((now - _redTownLog) > 60_000))
			{
				_redTownLog = now;
				dbg("MOVE", why + ": the goal " + x + "," + y + " is in a town - a red name (karma " + player.getKarma() + ") does not go there");
			}
			return Result.BLOCKED;
		}
		if (AiClosedPlace.leaveFor(_bot, player, x, y, z, why))
		{
			return Result.MOVING; // ADR-0091: no walk leads out of a Seven Signs dungeon - the bot leaves it first, the caller plans again from town.
		}
		if (!_hasGoal || (Math.hypot(x - _gx, y - _gy) > SAME_GOAL))
		{
			_npc = npc;
			_npcId = npc == null ? 0 : npc.getId();
			_npcName = npc == null ? "" : npc.getName() + " (" + npc.getId() + ")";
			_interactAt = 0;
			_retreat = null;
			_learnedRoad = false;
			_learnedFailed = false;
			if ((_crowdGoal != null) && (Math.hypot(x - _crowdGoal[0], y - _crowdGoal[1]) > SAME_GOAL))
			{
				_crowdGoal = null; // 11.12: another goal - a step aside may come again there.
				_crowdTo = null;
			}
			_hasGoal = true;
			_goalSince = now;
			_best = Double.MAX_VALUE;
			_lastProgress = now;
			_stillX = player.getX();
			_stillY = player.getY();
			_stillSince = now;
			_failures = 0;
			_tabu.clear();
			_status = "";
			dropRoad();
			_skipNodes.clear();
			dropGeo();
			_anchorX = player.getX();
			_anchorY = player.getY();
			_anchorSince = now;
			_hop = null;
			final String[] oscillation = _bot.getIntent().newGoal(why, player.getX(), player.getY()); // Where the bot stands, not the goal.
			if (oscillation != null)
			{
				_hasGoal = false;
				_bot.onOscillation(oscillation);
				return Result.MOVING; // Not BLOCKED: the goal is not unreachable, the caller just must not keep it (re-plan / cooldown).
			}
			// ADR-0108 (owner quiz 24.12): a new walk - no stand of the old one, the own side of the goal and the dashes chosen anew.
			_pauseUntil = 0;
			_walkX = player.getX();
			_walkY = player.getY();
			_dashLeft = 0;
			_spot = null;
			_liveGoal = AiWalkStyle.on() && (npc == null) && playerAt(player, x, y);
			_gx = x;
			_gy = y;
		}
		else if ((now - _lastCall) > RESUME_GAP_MS)
		{
			// The caller paused the walk (a fight on the way, a chat command): the watchdog does not count the pause.
			_lastProgress += now - _lastCall;
			_stillX = player.getX();
			_stillY = player.getY();
			_stillSince = now;
			_anchorX = player.getX();
			_anchorY = player.getY();
			_anchorSince = now;
			_pauseUntil = 0; // ADR-0108: the caller was away longer than any stand - the watchdog has just been moved on.
			_walkX = player.getX();
			_walkY = player.getY();
		}
		_lastCall = now;
		_liveGoal |= (npc == null) && ((x != _gx) || (y != _gy)); // ADR-0108: the goal itself moves - the bot follows somebody.
		noteTrip(player, x, y, now);
		_arrive = arrive;
		_gx = x;
		_gy = y;
		_gz = z;
		_why = why;
		stuckWalked(_stuckPlaces, player.getX(), player.getY()); // E10: walked away from the last stuck place - its episode is over.
		final Effort effort = effort(player, x, y, now);
		_curEffort = effort;
		final double dist = Math.hypot(x - player.getX(), y - player.getY());
		final int[] step = (npc == null) && !_acts && (_crowdTo != null) && (_crowdGoal != null) && (Math.hypot(x - _crowdGoal[0], y - _crowdGoal[1]) <= SAME_GOAL) ? _crowdTo : null;
		if ((step != null) && (dist <= (arrive + CROWD_KEEP)))
		{
			// 11.12 (review): the step aside at this goal - MOVING while it goes on (the caller must not sit / open a shop / cast over it),
			// ARRIVED once it ended near its spot; pushed off it - the goal is walked to as usual.
			final Result state = crowdStepState(player.isMoving(), Math.hypot(step[0] - player.getX(), step[1] - player.getY()), now - _crowdAt);
			if (state != null)
			{
				_status = "";
				if (state == Result.ARRIVED)
				{
					_hasGoal = false;
				}
				return state;
			}
		}
		if (otherLevel(_level, z - player.getZ()))
		{
			// ADR-0146: near by the map, on another level - the geodata path below leads down / up to the goal.
		}
		else if (atGoal(dist, arrive, z - player.getZ()))
		{
			if (dbg() && ((now - _goalSince) > 3000))
			{
				dbg("MOVE", why + ": ARRIVED after " + ((now - _goalSince) / 1000) + " s at " + AiBot.pos(player));
			}
			arrived(player, effort, now);
			_status = "";
			settle(player, arrive);
			if (crowdStep(player, x, y, arrive))
			{
				return Result.MOVING; // 11.12 (review): ARRIVED when the step aside ended (the goal is kept meanwhile).
			}
			_hasGoal = false;
			return Result.ARRIVED;
		}
		if (getsUp(player, now))
		{
			_stillSince = now; // Getting up is not being stuck.
			_lastProgress = now;
			return Result.MOVING;
		}
		if (!effort.reported && ((now - effort.since) > PROBLEM_MS) && !why.startsWith("бродит")) // N1: a wander point is not a dead end (31.10: 151 of 200 reports).
		{
			effort.reported = true; // U3: the user sees where the bot could not get.
			AiLearned.reportProblem(_bot.getName(), _npcName.isEmpty() ? why : _npcName + " - " + why, x, y, z, effort.from, effort.trail, effort.stuck, now - effort.since);
			_bot.event("blocked", "уже " + AiLearned.PROBLEM_MINUTES + " минут не могу дойти (" + why + ") - записал это место как тупик");
		}
		if (stands(player, now, dist))
		{
			return Result.MOVING; // ADR-0108 (owner quiz 24.12): a short stop on the way - the caller waits as for a walk.
		}
		if (_geoTicket != null)
		{
			if (!_geoTicket.done)
			{
				if (AiPath.worthWaiting(now, _geoTicket.created, _geoTicket.started, GEO_WAIT_MS))
				{
					_frozenSince = now; // Waiting for the path is not being stuck.
					_stillSince = now;
					return Result.MOVING; // The path comes in a moment (5-500 ms).
				}
				if (dbg())
				{
					dbg("MOVE", why + ": geodata search not answered in " + (GEO_WAIT_MS / 1000) + " s - walking the old way meanwhile");
				}
				AiPath.cancel(_geoTicket); // ADR-0136: it asks again soon - the old request must not be searched too.
				_geoTicket = null;
				_deadlySearch = false;
			}
			else
			{
				applyGeo(player, now);
			}
		}
		if (frozen(player, now))
		{
			if (_frozenBlocked)
			{
				_frozenBlocked = false;
				return Result.BLOCKED;
			}
			return Result.MOVING;
		}
		if (!_routeTried && !_learnedFailed && (dist > 600) && !AiGoalRoads.has(x, y, z)) // E10: a goal with a verified road is walked by AiRoutes.plan, not by a learned trail.
		{
			// R4-fix P1: a way some player showed / some bot found ends here - walk it first. 11.12 (walk quiz): only until it fails
			// this goal once (dropLearned) - then the geodata path / the road graph as for any goal, not the same crooked line again.
			final List<int[]> learned = AiLearned.wayTo(player.getX(), player.getY(), x, y);
			if (learned != null)
			{
				_routeTried = true;
				_learnedRoad = true;
				setRoad(player, new AiRoutes.Route(learned, 0, "learned route", "goal"), "LEARNED ROUTE");
			}
		}
		if (!_routeTried && !_geoGoalFailed && (_geoTicket == null) && (dist <= GEO_GOAL))
		{
			// Core 06.11b: not straight - the exact geodata path (around houses, down the plateau, past closed doors) instead of hops.
			// 06.11 22:09: a straight way through a camp of aggressive monsters is not straight either.
			final boolean straight = "direct".equals(reach(player.getX(), player.getY(), player.getZ(), x, y, z, player.getInstanceId()));
			final List<int[]> threats = straight ? threats(player) : List.of();
			final int[] camp = threats.isEmpty() ? null : crossing(threats, player.getX(), player.getY(), x, y);
			if ((!straight || (camp != null)) && requestGeo(player, -1, straight ? "aggressive monsters on the straight way" : "new goal, no straight way"))
			{
				return Result.MOVING;
			}
		}
		if (!_routeTried && !AiRoutes.offroad(player.getX(), player.getY(), player.getZ(), x, y, z, AiRoutes.NEAR_WALK))
		{
			planRoad(player);
		}
		final Result deadly = deadlyStep(player, now);
		if (deadly != null)
		{
			return deadly; // User quiz 25.12: monsters far above the bot ahead - round them or not at all.
		}
		if ((_retreat != null) && retreatStep(player, now))
		{
			return Result.MOVING;
		}
		if ((avoidsAggro() || (player.getKarma() > 0)) && dangerAhead(player, now))
		{
			return Result.MOVING;
		}
		if (!_pumping && !player.isInCombat())
		{
			AiHotspots.sample(_bot.getName(), player.getX(), player.getY(), player.getZ(), x, y, now, why); // ADR-0059: the turn-back detector (a hint only).
		}
		final double left = remaining(player, dist);
		if (left < (_best - PROGRESS_STEP))
		{
			_best = left;
			_lastProgress = now;
			_status = "";
		}
		else if (((now - _lastProgress) > LOST_MS) && _learnedRoad)
		{
			dropLearned(player, "no closer for " + (LOST_MS / 1000) + " s on the learned route");
			_lastProgress = now;
			return Result.MOVING;
		}
		else if (((now - _lastProgress) > LOST_MS) && geoRecover(player, "no closer for " + (LOST_MS / 1000) + " s"))
		{
			_lastProgress = now;
			return Result.MOVING;
		}
		else if ((now - _lastProgress) > LOST_MS)
		{
			_status = "не могу найти дорогу (" + why + "), хожу кругами уже " + ((now - _goalSince) / 1000) + " с";
			if (dbg())
			{
				dbg("STUCK", why + ": BLOCKED - no closer than " + (int) _best + " for " + (LOST_MS / 1000) + " s (now " + (int) left + " at " + AiBot.pos(player) + (_route != null ? ", " + roadText() : "") + ")");
			}
			dropRoad();
			_hasGoal = false;
			givenUp(player);
			return Result.BLOCKED;
		}
		else if ((dist <= NEAR_GOAL) && ((now - _lastProgress) > NEAR_LOST_MS))
		{
			// R4-fix U2: near the goal and circling (30.10: Gallint behind a wall, 1.5 min at 300-400) - another approach now.
			_lastProgress = now;
			_failures++;
			effort.failures++;
			_side = -_side;
			addTabu(player.getX(), player.getY());
			effort.stuck.add(point(player));
			_status = "не могу подойти к цели (" + why + "), ищу другой проход";
			if (dbg())
			{
				dbg("STUCK", why + ": near the goal (" + (int) dist + ") without progress for " + (NEAR_LOST_MS / 1000) + " s at " + AiBot.pos(player) + " - another approach, failure " + _failures + "/" + MAX_FAILURES);
			}
			if (geoRecover(player, "near the goal without progress"))
			{
				return Result.MOVING;
			}
			if (_failures >= MAX_FAILURES)
			{
				_hasGoal = false;
				givenUp(player);
				return Result.BLOCKED;
			}
			if (alternative(player, now))
			{
				return Result.MOVING;
			}
		}
		if (Math.hypot(player.getX() - _anchorX, player.getY() - _anchorY) > BOUNCE_RADIUS)
		{
			_anchorX = player.getX();
			_anchorY = player.getY();
			_anchorSince = now;
		}
		else if (((now - _anchorSince) > BOUNCE_MS) && ((now - _lastProgress) > BOUNCE_MS) && (dist > NEAR_GOAL))
		{
			// R4-fix3: walks, but back and forth in one place (two hops that undo each other, a road node under a cliff) - a failure,
			// like standing: the road entry is skipped / another detour, instead of 90 s of bouncing.
			_anchorSince = now;
			_failures++;
			effort.failures++;
			effort.stuck.add(point(player));
			_side = -_side;
			addTabu(player.getX(), player.getY());
			_status = "не могу пройти к цели (" + why + "), топчусь на месте";
			if (dbg())
			{
				dbg("STUCK", why + ": BOUNCES within " + BOUNCE_RADIUS + " of " + _anchorX + "," + _anchorY + " for " + (BOUNCE_MS / 1000) + " s without progress, distance " + (int) dist + ", failure " + _failures + "/" + MAX_FAILURES + (_route != null ? ", " + roadText() : "") + hopCheck(player));
			}
			AiHotspots.note(_bot.getName(), AiHotspots.Why.BOUNCES, player.getX(), player.getY(), player.getZ(), why); // ADR-0059: a hint on the map.
			if (repeatedStuck(player, now))
			{
				return Result.BLOCKED;
			}
			if (geoRecover(player, "bounces in one place"))
			{
				return Result.MOVING;
			}
			if (_route != null)
			{
				roadStuck(player);
			}
			if (_failures >= MAX_FAILURES)
			{
				_hasGoal = false;
				givenUp(player);
				return Result.BLOCKED;
			}
		}
		// ADR-1012 (a player's world 01.01: 2 964 of 7 193 stalls of six hours were bots in the middle of a cast - the buffs and the cubic
		// after a teleport; on a landing, where everybody stands on one point, two of them made a "trap"): a cast holds the bot, no obstacle does.
		if ((Math.hypot(player.getX() - _stillX, player.getY() - _stillY) >= STALL_MOVE) || player.isCastingNow())
		{
			_stillX = player.getX();
			_stillY = player.getY();
			_stillSince = now;
		}
		else if ((now - _stillSince) > STALL_MS)
		{
			_failures++;
			effort.failures++;
			effort.stuck.add(point(player));
			_stillSince = now;
			_side = -_side;
			addTabu(player.getX(), player.getY());
			_status = "не могу пройти к цели (" + why + "), упираюсь в препятствие уже " + ((now - _goalSince) / 1000) + " с";
			if (dbg())
			{
				dbg("STUCK", why + ": stands at " + AiBot.pos(player) + " for " + (STALL_MS / 1000) + " s, distance " + (int) dist + ", failure " + _failures + "/" + MAX_FAILURES + (player.isMovementDisabled() ? ", MOVEMENT DISABLED" : "") + (_route != null ? ", " + roadText() : "") + hopCheck(player));
			}
			if ((dist > NEAR_GOAL) && !player.isMovementDisabled() && repeatedStuck(player, now))
			{
				return Result.BLOCKED;
			}
			if (geoRecover(player, "stands at an obstacle"))
			{
				player.getAI().setIntentionActive();
				return Result.MOVING;
			}
			if (_route != null)
			{
				roadStuck(player);
			}
			if (_failures >= MAX_FAILURES)
			{
				if (dbg())
				{
					dbg("STUCK", why + ": BLOCKED - giving up this goal after " + ((now - _goalSince) / 1000) + " s");
				}
				_hasGoal = false;
				givenUp(player);
				return Result.BLOCKED;
			}
			player.getAI().setIntentionActive(); // Stop pushing into the wall; plan a detour below.
			if ((dist <= NEAR_GOAL) && alternative(player, now))
			{
				return Result.MOVING;
			}
		}
		else if (player.isMoving() && ((_route == null) || !nearRoadPoint(player)))
		{
			return Result.MOVING;
		}
		if ((_route != null) && roadStep(player))
		{
			return Result.MOVING;
		}
		if (step(player, dist))
		{
			return Result.MOVING;
		}
		if (geoRecover(player, "no hop found"))
		{
			return Result.MOVING;
		}
		if (_failures >= MAX_FAILURES)
		{
			givenUp(player);
			return Result.BLOCKED;
		}
		return Result.MOVING;
	}

	// ---------------------------------------------------------------- Core 06.11b: geodata paths, frozen bots

	/**
	 * Asks AiPath for the exact way: to the goal ({@code join} -1) or to road point {@code join} of the road being walked (the rest
	 * of the road is appended when the path comes).
	 * @return {@code true} if a search was started (or answered from the cache)
	 */
	private boolean requestGeo(Player player, int join, String reason)
	{
		return requestGeo(player, join, reason, false);
	}

	/**
	 * @param forDanger a search to go round aggressive monsters ahead (its own budget {@value #DANGER_MAX_REPLANS}, not the
	 *            {@value #GEO_MAX_SEARCHES} searches after failures)
	 */
	private boolean requestGeo(Player player, int join, String reason, boolean forDanger)
	{
		if ((!forDanger && (_geoSearches >= GEO_MAX_SEARCHES)) || (_geoTicket != null))
		{
			return false;
		}
		int tx = _gx;
		int ty = _gy;
		int tz = _gz;
		int arrive = Math.max(60, Math.min(_arrive, 300));
		if ((join >= 0) && (_route != null) && (join < _route.pts().size()))
		{
			final int[] p = _route.pts().get(join);
			tx = p[0];
			ty = p[1];
			tz = p[2];
			arrive = 100;
		}
		else
		{
			join = -1;
		}
		final List<int[]> danger = threats(player);
		final AiPath.Ticket t = AiPath.request(player.getX(), player.getY(), player.getZ(), tx, ty, tz, arrive, player.getInstanceId(), _geoAvoid, danger, deadlies(player), _bot.getName());
		if (t == null)
		{
			return false;
		}
		if (!forDanger)
		{
			_geoSearches++;
		}
		_geoTicket = t;
		_geoJoin = join;
		_geoJoinRoad = join >= 0 ? _route : null;
		_geoDangerFor = forDanger ? t : null;
		if (dbg())
		{
			dbg("MOVE", _why + ": geodata search #" + _geoSearches + " (" + reason + ") from " + AiBot.pos(player) + " to " + (join >= 0 ? "road point " + (join + 1) + "/" + _route.pts().size() : "the goal") + " " + tx + "," + ty + "," + tz + " (straight " + (int) Math.hypot(tx - player.getX(), ty - player.getY()) + ")" + (_geoAvoid.isEmpty() ? "" : ", avoiding " + _geoAvoid.size() + " stuck point(s)") + (danger.isEmpty() ? "" : ", keeping out of " + danger.size() + " aggressive monster(s)") + (t.deadly.isEmpty() ? "" : ", never near " + t.deadly.size() + " deadly one(s)"));
		}
		if (t.done)
		{
			applyGeo(player, System.currentTimeMillis()); // Cached.
			// 06.11 22:06 (Peros, 4 min on one spot): a cached path was only planned - the caller returned and the next call (a hunt that
			// reset the walk) planned it again; with the autoplay on, the pump never ordered the first point. Walk it now.
			if ((_route != null) && !_stepping)
			{
				_stepping = true;
				try
				{
					roadStep(player);
				}
				finally
				{
					_stepping = false;
				}
			}
		}
		return true;
	}

	/** {@link #requestGeo} is ordering the first point of a cached path (roadStep may ask for a path again: no recursion). */
	private boolean _stepping;

	/** The search answered: walk the path like a road (or the old ways if there is none). */
	private void applyGeo(Player player, long now)
	{
		final AiPath.Ticket t = _geoTicket;
		final int join = _geoJoin;
		final AiRoutes.Route road = _geoJoinRoad;
		_geoTicket = null;
		_geoJoin = -1;
		_geoJoinRoad = null;
		final boolean forDeadly = _deadlySearch;
		_deadlySearch = false;
		final boolean forDanger = !forDeadly && (t != null) && (t == _geoDangerFor);
		_geoDangerFor = null;
		if (t == null)
		{
			return;
		}
		if (dbg())
		{
			dbg("MOVE", _why + ": geodata path " + (join >= 0 ? "to road point " + (join + 1) : "to the goal") + ": " + t.describe());
		}
		if ((t.pts == null) || t.pts.isEmpty())
		{
			if (forDeadly)
			{
				// User quiz 25.12: no way round deadly monsters - the bot does not walk on; one more search past the nearest road point, then BLOCKED.
				if (_deadlyWide || (join < 0))
				{
					_deadlyFailed = _deadlyCamp;
				}
				_deadlyWide = true;
				return;
			}
			if (forDanger)
			{
				// E10: no way round the aggressive monsters within the search - the walk keeps its road / way and fights what comes;
				// this monster is not searched round again on this goal (was: a new search every 5 s, the bot stopped for each).
				_dangerKnown.add(_geoDangerCamp);
				if (dbg())
				{
					dbg("MOVE", _why + ": no way round the aggressive monsters - keeps " + (_route != null ? roadText() : "the way to the goal") + " and walks on");
				}
			}
			if ((join < 0) && t.avoid.isEmpty())
			{
				_geoGoalFailed = true; // No way on the geodata within the search: roads and hops as before (they may find a long way round).
				if (t.budget && t.deadly.isEmpty())
				{
					AiGoalRoads.request(_gx, _gy, _gz, _npcId, _npcName, null, _bot.getName(), "out of budget: " + _why, null, false); // E10: no road - the server pierces one.
				}
			}
			return;
		}
		final List<int[]> pts = new ArrayList<>(t.pts);
		String exit = "goal";
		if ((join >= 0) && (road != null))
		{
			if ((join + 1) < road.pts().size())
			{
				pts.addAll(road.pts().subList(join + 1, road.pts().size()));
			}
			exit = road.exit();
		}
		_routeTried = true;
		_learnedRoad = false;
		_routeFailures = 0;
		_geoClear = ((t.danger == null) || t.danger.isEmpty()) && t.deadly.isEmpty(); // 11.12: a path round aggressive monsters is walked exactly (no lane, no corner cut).
		setRoad(player, new AiRoutes.Route(pts, t.length(), "geodata", exit), "GEO PATH");
		_deadlyRound = !t.deadly.isEmpty();
		_deadlyWide = false;
		acceptCrossed(player, t.danger, pts);
		_stillSince = now;
		_lastProgress = now;
		_anchorSince = now;
		_status = "";
	}

	/**
	 * After a failure (standing at an obstacle, bouncing, no hop, no progress): a new geodata path from here, the point in front of
	 * the bot avoided. Far goals: to a road point up to ~5000 ahead.
	 * @return {@code true} if a search was started
	 */
	private boolean geoRecover(Player player, String reason)
	{
		if ((_geoSearches >= GEO_MAX_SEARCHES) || (_geoTicket != null) || _learnedRoad)
		{
			return false;
		}
		// The obstacle: a little in front of the bot, towards what it was walking to.
		final int[] aim = (_route != null) && (_routeIdx < _route.pts().size()) ? _route.pts().get(_routeIdx) : new int[]
		{
			_gx,
			_gy,
			_gz
		};
		final double d = Math.hypot(aim[0] - player.getX(), aim[1] - player.getY());
		if (d > 80)
		{
			_geoAvoid.add(new int[]
			{
				player.getX() + (int) (((aim[0] - player.getX()) * 64) / d),
				player.getY() + (int) (((aim[1] - player.getY()) * 64) / d),
				player.getZ()
			});
		}
		if (Math.hypot(_gx - player.getX(), _gy - player.getY()) <= GEO_GOAL)
		{
			return requestGeo(player, -1, reason);
		}
		if ((_route != null) && !_geoRoad)
		{
			final List<int[]> pts = _route.pts();
			int join = Math.min(_routeIdx + 1, pts.size() - 1);
			for (int k = _routeIdx; k < pts.size(); k++)
			{
				if (Math.hypot(pts.get(k)[0] - player.getX(), pts.get(k)[1] - player.getY()) <= 5000)
				{
					join = k;
				}
			}
			return requestGeo(player, join, reason);
		}
		// No road (a hole in the road graph): the exact way to the goal itself while it is within the search span.
		return requestGeo(player, -1, reason);
	}

	// ---------------------------------------------------------------- 06.11: going round aggressive monsters

	/** Monsters are scanned this far around the bot. */
	private static final int DANGER_SCAN = 3500;
	/** Kept this much farther than a monster's aggro range. */
	private static final int DANGER_MARGIN = 150;
	/** At most one "monsters ahead" search per this time, at most {@value #DANGER_MAX_REPLANS} per goal. */
	private static final long DANGER_REPLAN_MS = 5000;
	private static final int DANGER_MAX_REPLANS = 6;
	/** A way round comes back to a road point at least this much farther from the camp than its aggro circle. */
	static final int DANGER_JOIN_CLEAR = 300;
	/** The scan is reused this long (several calls per tick). */
	private static final long DANGER_CACHE_MS = 1500;
	private List<int[]> _dangerCache;
	private long _dangerAt;
	/** Monsters the current path already goes through (no way round): no more searches for them on this goal. */
	private final java.util.Set<Integer> _dangerKnown = new java.util.HashSet<>();
	private long _dangerReplanAt;
	private int _dangerReplans;

	/**
	 * 06.11 22:09 (Iska ran straight through a skeleton camp to Peros, collected them and died): aggressive monsters are walked
	 * round on every walk except the ones whose goal is a fight (to a monster, wandering on the hunting spot).
	 */
	private boolean avoidsAggro()
	{
		final String w = _why;
		return (w != null) && !w.startsWith("идёт к мобу") && !w.startsWith("бродит по месту охоты");
	}

	/**
	 * Core 03.12: the circles this walk keeps out of - aggressive monsters ({@link #dangers}) on a walk that avoids them, and for a red name
	 * the guards on every walk (the run 01.12-02.12: 123 red names killed by guards, Eastan of Aden 74 - the guards were no danger at all).
	 */
	private List<int[]> threats(Player player)
	{
		if (avoidsAggro())
		{
			return dangers(player);
		}
		return (player.getKarma() > 0) && !_redTownOk ? guards(player) : List.of();
	}

	/** Core 03.12: a guard's circle for a red name - at least this radius, plus the margin; the weight far above a monster's. */
	private static final int GUARD_RADIUS = 800;
	private static final int GUARD_MARGIN = 300;
	private static final int GUARD_WEIGHT = 100;

	/** Core 03.12: the guards (NPC type Guard - by type, not by name) around a red name: {x, y, radius, weight x 10, objectId}. */
	private static List<int[]> guards(Player player)
	{
		final List<int[]> list = new ArrayList<>();
		if (player.getKarma() <= 0)
		{
			return list;
		}
		for (Guard g : World.getVisibleObjectsInRange(player, Guard.class, DANGER_SCAN, g -> !g.isAlikeDead()))
		{
			list.add(new int[]
			{
				g.getX(),
				g.getY(),
				Math.max(GUARD_RADIUS, g.getAggroRange()) + GUARD_MARGIN,
				GUARD_WEIGHT,
				g.getObjectId()
			});
		}
		return list;
	}

	/**
	 * Aggressive monsters around the bot that would aggro it: {x, y, aggro range + margin, weight x 10, objectId}. Not the ones
	 * fighting somebody (busy) or the bot (fought, not avoided); a monster 10+ levels lower weighs little, 3+ levels higher double. User
	 * quiz 25.12: a {@link #deadly} one is no price at all - it is in {@link #deadlies}; here only when the bot must go there anyway
	 * ({@link #deadlyPass}, the goal of the fight itself).
	 */
	private List<int[]> dangers(Player player)
	{
		final long now = System.currentTimeMillis();
		final List<int[]> cached = _dangerCache;
		if ((cached != null) && ((now - _dangerAt) < DANGER_CACHE_MS))
		{
			return cached;
		}
		final List<int[]> list = new ArrayList<>();
		final List<int[]> strong = new ArrayList<>();
		final int level = player.getLevel();
		final boolean pass = deadlyPass(player);
		final boolean fight = fightGoal(_why);
		for (Monster m : World.getVisibleObjectsInRange(player, Monster.class, DANGER_SCAN, m -> !m.isAlikeDead() && m.isAggressive() && (m.getAggroRange() > 0)))
		{
			if (AiBot.victimOf(m) != null)
			{
				continue;
			}
			final int diff = m.getLevel() - level;
			if (!pass && deadly(m.getLevel(), level) && !(fight && (Math.hypot(m.getX() - _gx, m.getY() - _gy) <= deadlyRadius(m.getAggroRange()))))
			{
				strong.add(new int[]
				{
					m.getX(),
					m.getY(),
					deadlyRadius(m.getAggroRange()),
					DEADLY_WEIGHT,
					m.getObjectId(),
					m.getLevel(),
					m.getZ()
				});
				continue;
			}
			list.add(new int[]
			{
				m.getX(),
				m.getY(),
				m.getAggroRange() + DANGER_MARGIN,
				diff <= -10 ? 3 : deadly(m.getLevel(), level) ? DEADLY_WEIGHT : diff >= 3 ? 20 : 10,
				m.getObjectId()
			});
		}
		if (!_redTownOk)
		{
			list.addAll(guards(player)); // Core 03.12: a red name walks round the guards too (Core 04.12: not on its way to them).
		}
		_dangerCache = list;
		_deadlyCache = strong;
		_dangerAt = now;
		return list;
	}

	// ---------------------------------------------------------------- user quiz 25.12: monsters far above the bot are no way through

	/** An aggressive monster this many levels above the bot (or more) is deadly: its circle is walked round or not passed at all. */
	static final int DEADLY_ABOVE = 8;
	/** Game units: the circle of a deadly monster is its aggro range and this. */
	static final int DEADLY_MARGIN = 400;
	/** Game units: a way already laid round is kept until a monster (they wander) comes this much nearer to it than the circle. */
	private static final int DEADLY_KEEP = 250;
	/** The weight x 10 of a deadly monster where the bot must go in all the same (a raid, behind its party). */
	private static final int DEADLY_WEIGHT = 60;
	/** Searches round deadly monsters until the bot has walked {@value #DEADLY_REPLAN_WALK} on; after that the way is shut. */
	private static final int DEADLY_REPLANS = 8;
	private static final int DEADLY_REPLAN_WALK = 3000;
	/** Game units: a party member this near is followed wherever it goes - the party fights there together. */
	private static final int DEADLY_MATE = 2000;
	/** The deadly circles around: {x, y, radius, weight x 10, objectId, level, z} ({@link AiPath#enters}), filled with {@link #_dangerCache}. */
	private List<int[]> _deadlyCache;
	/** The road being walked was laid round the deadly circles of its time. */
	private boolean _deadlyRound;
	/** The search under way is one round deadly monsters. */
	private boolean _deadlySearch;
	/** The nearest point past them had no way round - the farthest one in the span is asked. */
	private boolean _deadlyWide;
	/** Every road to the goal leads among monsters deadly for the bot. */
	private boolean _deadlyRoad;
	/** The monster the search goes round; the one nothing goes round; the one the next order would walk into. */
	private int[] _deadlyCamp;
	private int[] _deadlyFailed;
	private int[] _deadlyHop;
	private int _deadlyReplans;
	private int _deadlyX;
	private int _deadlyY;
	private long _deadlyCaughtAt;
	/** The last BLOCKED was because of deadly monsters ({@link #blockedByDeadly}). */
	private volatile boolean _deadlyBlocked;

	/** The rule (pure): a monster of this level is deadly for a bot of that level. */
	static boolean deadly(int monster, int bot)
	{
		return (monster - bot) >= DEADLY_ABOVE;
	}

	/** The rule (pure): nobody weaker comes nearer than this to a deadly monster with this aggro range. */
	static int deadlyRadius(int aggro)
	{
		return aggro + DEADLY_MARGIN;
	}

	/** The rule (pure): the walk ends in a fight with what stands there - a monster, the bot's hunting place (an NPC on the way to it - no). */
	static boolean fightGoal(String why)
	{
		return (why != null) && (why.startsWith("идёт к мобу") || why.startsWith("бродит по месту охоты") || why.startsWith("идёт к середине места охоты") || (why.startsWith("идёт на охоту: ") && !why.startsWith("идёт на охоту: NPC ") && !why.startsWith("идёт на охоту: начало выученной")));
	}

	/**
	 * The last walk was BLOCKED because deadly monsters shut the way (not the ground): the same goal may be reached another way - the caller
	 * plans again, the bot's own closure ({@link AiRoutes#shut}) keeps the plan off this one.
	 */
	boolean blockedByDeadly()
	{
		return _deadlyBlocked;
	}

	/** The callers without an own count plan another way to the same goal this many times within {@link AiRoutes#SHUT_MS}. */
	static final int DEADLY_WAYS = 3;
	private int _wayX;
	private int _wayY;
	private long _waySince;
	private int _ways;

	/**
	 * After BLOCKED / a failed leg on the way to x, y: @return {@code true} - deadly monsters shut that way, plan another one (at most
	 * {@value #DEADLY_WAYS} times a goal); {@code false} - the goal is out of reach, as before.
	 */
	synchronized boolean anotherWay(int x, int y)
	{
		if (!_deadlyBlocked)
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		if ((Math.hypot(x - _wayX, y - _wayY) > SAME_GOAL) || ((now - _waySince) > AiRoutes.SHUT_MS))
		{
			_wayX = x;
			_wayY = y;
			_waySince = now;
			_ways = 0;
		}
		return ++_ways <= DEADLY_WAYS;
	}

	/** The bot goes where deadly monsters are all the same: a raid, a Seven Signs dungeon (its corridors have no way round), behind a party member beside it. */
	private boolean deadlyPass(Player player)
	{
		if (AiRaid.busy(_bot) || player.isIn7sDungeon())
		{
			return true;
		}
		final org.l2jmobius.gameserver.entity.groups.Party party = player.getParty();
		if (party == null)
		{
			return false;
		}
		for (Player mate : party.getMembers())
		{
			if ((mate != player) && (Math.hypot(mate.getX() - _gx, mate.getY() - _gy) <= SAME_GOAL) && (Math.hypot(mate.getX() - player.getX(), mate.getY() - player.getY()) <= DEADLY_MATE))
			{
				return true;
			}
		}
		return false;
	}

	/** The deadly circles around the bot now. */
	private List<int[]> deadlies(Player player)
	{
		dangers(player);
		final List<int[]> list = _deadlyCache;
		return list == null ? List.of() : list;
	}

	/** The circles a way laid round them is checked against: {@link #DEADLY_KEEP} smaller. */
	static List<int[]> kept(List<int[]> circles)
	{
		final List<int[]> out = new ArrayList<>(circles.size());
		for (int[] c : circles)
		{
			final int[] k = c.clone();
			k[2] -= DEADLY_KEEP;
			out.add(k);
		}
		return out;
	}

	/** An order straight to x, y, z would lead into a deadly circle: it is not given, the next call looks for a way round. */
	private boolean deadlyOrder(Player player, int x, int y, int z)
	{
		final List<int[]> circles = deadlies(player);
		if (circles.isEmpty())
		{
			return false;
		}
		final int[] c = AiPath.entered(kept(circles), player.getX(), player.getY(), player.getZ(), x, y, z);
		if (c == null)
		{
			return false;
		}
		_deadlyHop = c;
		return true;
	}

	/**
	 * User quiz 25.12 (350 deaths of bots of 39-44 among monsters of 57-60 on their way past; "go round carefully, do not run through"):
	 * the way ahead on any road - a learned one too - is looked over for deadly circles. One on it - a path round it to the first road
	 * point past all of them, or to the goal; none - BLOCKED: the bot stops, remembers the place for itself ({@link AiRoutes#shut}) and the
	 * caller plans another way.
	 * @return {@code null} - the way is clear; MOVING - a way round is searched; BLOCKED - only through them
	 */
	private Result deadlyStep(Player player, long now)
	{
		if (_deadlyRoad)
		{
			return deadlyBlocked(player, null, now);
		}
		if (_deadlyFailed != null)
		{
			return deadlyBlocked(player, _deadlyFailed, now);
		}
		if (_geoTicket != null)
		{
			return null;
		}
		final List<int[]> circles = deadlies(player);
		int[] camp = _deadlyHop;
		_deadlyHop = null;
		if (circles.isEmpty())
		{
			return null;
		}
		final boolean onRoad = (_route != null) && (_routeIdx < _route.pts().size());
		final List<int[]> watched = _deadlyRound ? kept(circles) : circles;
		int last = _routeIdx;
		if (onRoad)
		{
			final int[] at = deadlyAhead(_route.pts(), _routeIdx, point(player), watched, DANGER_SCAN);
			if (at != null)
			{
				camp = camp == null ? watched.get(at[0]) : camp;
				last = at[1];
			}
		}
		else if (camp == null)
		{
			if (player.isMoving())
			{
				camp = AiPath.entered(watched, player.getX(), player.getY(), player.getZ(), player.getXdestination(), player.getYdestination(), player.getZdestination());
			}
			else if (Math.hypot(_gx - player.getX(), _gy - player.getY()) <= GEO_GOAL)
			{
				camp = AiPath.entered(watched, player.getX(), player.getY(), player.getZ(), _gx, _gy, _gz);
			}
		}
		if (camp == null)
		{
			return null;
		}
		if (Math.hypot(player.getX() - _deadlyX, player.getY() - _deadlyY) > DEADLY_REPLAN_WALK)
		{
			_deadlyX = player.getX();
			_deadlyY = player.getY();
			_deadlyReplans = 0;
		}
		final int span = AiPath.MAX_SPAN - 500;
		final boolean near = Math.hypot(_gx - player.getX(), _gy - player.getY()) <= span;
		final int join = onRoad && !(_deadlyWide && near) ? deadlyJoin(_route.pts(), last, player.getX(), player.getY(), circles, span, _deadlyWide) : -1;
		if ((++_deadlyReplans > DEADLY_REPLANS) || ((join < 0) && !near))
		{
			return deadlyBlocked(player, camp, now);
		}
		if (dbg())
		{
			dbg("MOVE", _why + ": deadly monsters ahead (Lv " + camp[5] + ", +" + (camp[5] - player.getLevel()) + ") at " + camp[0] + "," + camp[1] + " (circle " + camp[2] + ", " + (int) Math.hypot(camp[0] - player.getX(), camp[1] - player.getY()) + " away) - looking for a way round to " + (join >= 0 ? "road point " + (join + 1) : "the goal"));
		}
		_dangerReplanAt = now; // The mild look ahead waits for this answer.
		_deadlyCamp = camp;
		_deadlySearch = true; // Before the request: an answer known at once is applied inside it.
		if (!requestGeo(player, join, "deadly monsters ahead", true))
		{
			_deadlySearch = false;
			return deadlyBlocked(player, camp, now);
		}
		if ((_geoTicket != null) && (Math.hypot(camp[0] - player.getX(), camp[1] - player.getY()) < (camp[2] + 500)))
		{
			player.getAI().setIntentionActive(); // Not a step nearer while the way round is searched.
		}
		return Result.MOVING;
	}

	/**
	 * Pure (harness): the deadly circles on the road from {@code from} on, {@code scan} of the way ahead: {index of the first circle, the point
	 * the last stretch into one leads to}, {@code null} - none.
	 */
	static int[] deadlyAhead(List<int[]> pts, int from, int[] at, List<int[]> circles, int scan)
	{
		int first = -1;
		int last = -1;
		int[] a = at;
		double way = 0;
		for (int k = Math.max(0, from); (k < pts.size()) && (way <= scan); k++)
		{
			final int[] b = pts.get(k);
			for (int i = 0; i < circles.size(); i++)
			{
				if (AiPath.enters(circles.get(i), a[0], a[1], a[2], b[0], b[1], b[2]))
				{
					first = first < 0 ? i : first;
					last = k;
					break;
				}
			}
			way += Math.hypot(b[0] - a[0], b[1] - a[1]);
			a = b;
		}
		return first < 0 ? null : new int[]
		{
			first,
			last
		};
	}

	/**
	 * Pure (harness): the road point a way round deadly circles comes back to - from {@code from} on, within {@code span} of the bot, out of
	 * every circle: the first one, or with {@code far} the last one.
	 * @return the index, -1 - none
	 */
	static int deadlyJoin(List<int[]> pts, int from, int px, int py, List<int[]> circles, int span, boolean far)
	{
		int found = -1;
		for (int k = Math.max(0, from); k < pts.size(); k++)
		{
			final int[] p = pts.get(k);
			boolean clear = Math.hypot(p[0] - px, p[1] - py) <= span;
			for (int i = 0; clear && (i < circles.size()); i++)
			{
				final int[] c = circles.get(i);
				clear = (Math.abs(p[2] - c[6]) > AiPath.DEADLY_HEIGHT) || (Math.hypot(p[0] - c[0], p[1] - c[1]) > c[2]);
			}
			if (clear)
			{
				found = k;
				if (!far)
				{
					break;
				}
			}
		}
		return found;
	}

	/** Only through deadly monsters. @param camp the one nothing goes round, {@code null} - every road to the goal leads among them */
	private Result deadlyBlocked(Player player, int[] camp, long now)
	{
		if (camp != null)
		{
			AiRoutes.shut(_bot.getName(), camp[0], camp[1], camp[6], camp[2], now);
			if (_learnedRoad)
			{
				if (dbg())
				{
					dbg("MOVE", _why + ": deadly monsters (Lv " + camp[5] + ", +" + (camp[5] - player.getLevel()) + ") on the learned route, no way round - the road graph instead");
				}
				player.getAI().setIntentionActive();
				dropRoad();
				dropGeo();
				_learnedRoad = false;
				_learnedFailed = true;
				return Result.MOVING;
			}
		}
		if (dbg())
		{
			dbg("MOVE", _why + ": deadly monsters ahead (" + (camp == null ? "every road leads among monsters " + DEADLY_ABOVE + "+ levels above" : "Lv " + camp[5] + ", +" + (camp[5] - player.getLevel()) + ", at " + camp[0] + "," + camp[1]) + ") - no way round, not walking through: BLOCKED at " + AiBot.pos(player) + (camp == null ? "" : ", the place is shut for this bot for " + (AiRoutes.SHUT_MS / 60_000) + " min"));
		}
		_status = "дальше (" + _why + ") стоят мобы намного сильнее меня - напролом не иду, ищу другую дорогу";
		player.getAI().setIntentionActive();
		_hasGoal = false;
		dropRoad();
		dropGeo();
		_deadlyBlocked = true;
		if ((camp != null) && (Math.hypot(camp[0] - player.getX(), camp[1] - player.getY()) < camp[2]) && !player.isInCombat() && !player.isInsideZone(org.l2jmobius.gameserver.entity.zone.ZoneId.PEACE) && !AiSiege.busy(_bot))
		{
			// It stands among them already (a teleport, a chase, they came): a second dead end here - out by scroll, not one goal after another.
			if ((now - _deadlyCaughtAt) < TRAPPED_REPEAT_MS)
			{
				_deadlyCaughtAt = 0;
				_bot.escapeTrap("among deadly monsters at " + AiBot.pos(player));
			}
			else
			{
				_deadlyCaughtAt = now;
			}
		}
		return Result.BLOCKED;
	}

	/**
	 * The first danger circle a straight walk from a to b goes through - not one the current path accepted, not one around the goal
	 * itself (a camp the bot walks into on purpose).
	 */
	private int[] crossing(List<int[]> dangers, int ax, int ay, int bx, int by)
	{
		int[] first = null;
		double firstD = Double.MAX_VALUE;
		for (int[] d : dangers)
		{
			if (_dangerKnown.contains(d[4]) || (Math.hypot(d[0] - _gx, d[1] - _gy) <= d[2]))
			{
				continue;
			}
			if (segmentDistance(d[0], d[1], ax, ay, bx, by) < d[2])
			{
				final double from = Math.hypot(d[0] - ax, d[1] - ay);
				if (from < firstD)
				{
					first = d;
					firstD = from;
				}
			}
		}
		return first;
	}

	private static double segmentDistance(double px, double py, double ax, double ay, double bx, double by)
	{
		final double dx = bx - ax;
		final double dy = by - ay;
		final double len2 = (dx * dx) + (dy * dy);
		final double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, (((px - ax) * dx) + ((py - ay) * dy)) / len2));
		return Math.hypot(px - (ax + (t * dx)), py - (ay + (t * dy)));
	}

	/** A new path still goes through these circles (no way round within the search): they are not searched round again. */
	private void acceptCrossed(Player player, List<int[]> danger, List<int[]> pts)
	{
		if ((danger == null) || danger.isEmpty() || pts.isEmpty())
		{
			return;
		}
		int ax = player.getX();
		int ay = player.getY();
		for (int[] p : pts)
		{
			for (int[] d : danger)
			{
				if ((d.length > 4) && (segmentDistance(d[0], d[1], ax, ay, p[0], p[1]) < d[2]))
				{
					_dangerKnown.add(d[4]);
				}
			}
			ax = p[0];
			ay = p[1];
		}
	}

	/**
	 * Before walking on: does the way to the next point (and the one after it) lead through a camp of aggressive monsters? Then a
	 * geodata path round it - to the goal when it is in the search span, else to a road point past the camp.
	 * @return {@code true} if a search was started (the bot waits for it, a moment)
	 */
	private boolean dangerAhead(Player player, long now)
	{
		if ((_geoTicket != null) || (_dangerReplans >= DANGER_MAX_REPLANS) || ((now - _dangerReplanAt) < DANGER_REPLAN_MS) || _learnedRoad)
		{
			return false;
		}
		final List<int[]> dangers = threats(player);
		if (dangers.isEmpty())
		{
			return false;
		}
		final int[] next;
		final boolean onRoad = (_route != null) && (_routeIdx < _route.pts().size());
		if (onRoad)
		{
			next = _route.pts().get(_routeIdx);
		}
		else if (player.isMoving())
		{
			next = new int[]
			{
				player.getXdestination(),
				player.getYdestination(),
				player.getZdestination()
			};
		}
		else
		{
			next = new int[]
			{
				_gx,
				_gy,
				_gz
			};
		}
		int[] camp = crossing(dangers, player.getX(), player.getY(), next[0], next[1]);
		int segment = _routeIdx;
		if ((camp == null) && onRoad && ((_routeIdx + 1) < _route.pts().size()))
		{
			final int[] after = _route.pts().get(_routeIdx + 1);
			camp = crossing(dangers, next[0], next[1], after[0], after[1]);
			segment = _routeIdx + 1;
		}
		if (camp == null)
		{
			return false;
		}
		_dangerReplanAt = now;
		_dangerReplans++;
		// The first road point past the camp, within the search span - never one behind the point the bot walks to.
		final int ahead = onRoad ? detourJoin(_route.pts(), segment, player.getX(), player.getY(), camp[0], camp[1], camp[2] + DANGER_JOIN_CLEAR, AiPath.MAX_SPAN - 500) : -1;
		int join = -1;
		if (onRoad && !_geoRoad && (ahead >= 0))
		{
			join = ahead; // E10: on a road the way round comes back onto the road ahead (not a new way to the goal instead of the road).
		}
		else if (Math.hypot(_gx - player.getX(), _gy - player.getY()) > (AiPath.MAX_SPAN - 500))
		{
			// A far goal: to the first road point past the camp, within the search span.
			if (ahead < 0)
			{
				_dangerKnown.add(camp[4]); // No point to go round to: walk on (the bot fights what comes).
				return false;
			}
			join = ahead;
		}
		if (dbg())
		{
			dbg("MOVE", _why + ": aggressive monsters ahead at " + camp[0] + "," + camp[1] + " (aggro " + camp[2] + ", " + (int) Math.hypot(camp[0] - player.getX(), camp[1] - player.getY()) + " away) - looking for a way round to " + (join >= 0 ? "road point " + (join + 1) : "the goal"));
		}
		_geoDangerCamp = camp[4]; // Before the request: a cached answer is applied inside it.
		if (!requestGeo(player, join, "aggressive monsters ahead", true))
		{
			_dangerKnown.add(camp[4]);
			return false;
		}
		if ((_geoTicket != null) && (Math.hypot(camp[0] - player.getX(), camp[1] - player.getY()) < (camp[2] + 500)))
		{
			player.getAI().setIntentionActive(); // Do not walk into its range while the way round is searched (a moment).
		}
		return true;
	}

	/**
	 * E10: the road point a way round a camp of aggressive monsters comes back to - the first point from index {@code from} (the point
	 * the bot walks to or the one after it; never a point behind it) within {@code span} of the bot at px, py and farther than
	 * {@code clear} from the camp at cx, cy. No core.
	 * @return the index, or -1 if there is none
	 */
	static int detourJoin(List<int[]> pts, int from, int px, int py, int cx, int cy, int clear, int span)
	{
		for (int k = Math.max(0, from); k < pts.size(); k++)
		{
			final int[] p = pts.get(k);
			if ((Math.hypot(p[0] - px, p[1] - py) <= span) && (Math.hypot(p[0] - cx, p[1] - cy) > clear))
			{
				return k;
			}
		}
		return -1;
	}

	/**
	 * The walk is wanted, the bot is free, but it has not moved {@value #FROZEN_MOVE} in {@value #FROZEN_MS} ms: the core refuses
	 * every move from here (06.11: Peros 57 min, Ulvin 85 min on the line of a closed clan hall door - any walk from a door line
	 * crosses the door). A door here, or the second time within 90 s: /unstuck; else a step aside and a new plan.
	 * @return {@code true} if it acted
	 */
	private boolean frozen(Player player, long now)
	{
		if (((now - _frozenLastCall) > RESUME_GAP_MS) || (Math.hypot(player.getX() - _frozenX, player.getY() - _frozenY) > FROZEN_MOVE) || player.isMovementDisabled() || player.isSitting() || player.isCastingNow() || player.isAttackingNow() || player.isInCombat() || _bot.isEscaping())
		{
			_frozenX = player.getX();
			_frozenY = player.getY();
			_frozenSince = now;
			_frozenLastCall = now;
			return false;
		}
		_frozenLastCall = now;
		if ((now - _frozenSince) < FROZEN_MS)
		{
			return false;
		}
		_frozenSince = now;
		_frozenCount = (now - _lastFrozenAt) < 90_000 ? _frozenCount + 1 : 1;
		_lastFrozenAt = now;
		AiWorldHealth.frozen(_bot.getName(), now); // Core 07.12 (user quiz 07.12): many bots frozen at once = a sick world.
		final org.l2jmobius.gameserver.entity.actor.instance.Door door = AiPath.closedDoorNear(player.getX(), player.getY(), player.getZ(), 80, player.getInstanceId());
		if (dbg())
		{
			dbg("STUCK", _why + ": FROZEN - wants to walk but has not moved " + FROZEN_MOVE + " in " + (FROZEN_MS / 1000) + " s at " + AiBot.pos(player) + " (moving " + player.isMoving() + ", intention " + player.getAI().getIntention() + (door != null ? ", in the closed door " + door.getName() + " " + door.getId() : "") + ", time " + _frozenCount + ")" + hopCheck(player));
		}
		AiHotspots.note(_bot.getName(), AiHotspots.Why.FROZEN, player.getX(), player.getY(), player.getZ(), _why); // ADR-0059: a hint on the map.
		if ((door == null) && (Math.hypot(_gx - player.getX(), _gy - player.getY()) > NEAR_GOAL) && repeatedStuck(player, now))
		{
			_frozenBlocked = true; // Core 07.11c: the 3rd time at this place - the goal is given up, not another /unstuck.
			return true;
		}
		if ((door != null) || (_frozenCount >= 2))
		{
			_status = door != null ? "застрял в закрытой двери, читаю /unstuck" : "не могу сдвинуться с места, читаю /unstuck";
			_bot.event("blocked", door != null ? "застрял в закрытой двери (клан-холл) - /unstuck" : "не могу сдвинуться с места - /unstuck");
			reset();
			_bot.unstuck("frozen " + (door != null ? "in the closed door " + door.getName() : "twice in 90 s") + " (" + _why + ")");
			return true;
		}
		// A step aside (the core's move data is dropped first), then the way is planned again from there.
		player.stopMove(null);
		player.getAI().setIntentionActive();
		final GeoEngine geo = GeoEngine.getInstance();
		final int start = (int) (now % 8);
		for (int k = 0; k < 8; k++)
		{
			final double a = (Math.PI / 4) * ((start + k) % 8);
			for (int len : new int[] { 250, 150 })
			{
				final int tx = player.getX() + (int) (Math.cos(a) * len);
				final int ty = player.getY() + (int) (Math.sin(a) * len);
				final int tz = geo.hasGeo(tx, ty) ? geo.getHeight(tx, ty, player.getZ()) : player.getZ();
				if (walkStraight(geo, player.getX(), player.getY(), player.getZ(), tx, ty, tz, player.getInstanceId()))
				{
					dropRoad();
					_geoSearches = 0;
					_geoGoalFailed = false;
					order(player, tx, ty, tz, "a step aside after freezing");
					return true;
				}
			}
		}
		reset();
		_bot.unstuck("frozen, no step aside possible (" + _why + ")");
		return true;
	}

	/**
	 * Core 07.11c: notes a stuck point (standing, bouncing, frozen) and gives the goal up when the bot has been stuck within
	 * {@value #REPEAT_STUCK_RADIUS} of here {@value #REPEAT_STUCK} times in {@value #REPEAT_STUCK_MS} ms, whatever it walked to: the
	 * caller marks the spot / zone / quest place unreachable from here and picks another (instead of /unstuck and the same ledge again).
	 * @return {@code true} if the goal was given up (the caller returns {@link Result#BLOCKED})
	 */
	private boolean repeatedStuck(Player player, long now)
	{
		final int times = stuckEpisodes(_stuckPlaces, player.getX(), player.getY(), _gx, _gy, now);
		if (times == 0)
		{
			return false; // E10: the same stuck episode goes on (same goal, same place) - not another event; MAX_FAILURES still ends the goal.
		}
		if (times < REPEAT_STUCK)
		{
			return false;
		}
		_status = "застрял" + _bot.getPersona().g("", "а") + " на одном и том же месте " + times + " раза - этой дорогой не пройти, ищу другую цель";
		if (dbg())
		{
			dbg("STUCK", _why + ": REPEATED - stuck within " + REPEAT_STUCK_RADIUS + " of " + AiBot.pos(player) + " " + times + " times in " + (REPEAT_STUCK_MS / 60_000) + " min (other goals, after teleports) - the way is closed here, BLOCKED");
		}
		AiHotspots.note(_bot.getName(), AiHotspots.Why.REPEATED, player.getX(), player.getY(), player.getZ(), _why); // ADR-0059: a hint on the map.
		_bot.event("blocked", "уже " + times + " раза застреваю на одном и том же месте (" + _why + ") - туда этой дорогой не пройти, выбираю другое");
		final boolean caught = ((now - _lastRepeatAt) < TRAPPED_REPEAT_MS) && (Math.hypot(player.getX() - _lastRepeatX, player.getY() - _lastRepeatY) <= WATCH_TRAP_RADIUS);
		_lastRepeatAt = now;
		_lastRepeatX = player.getX();
		_lastRepeatY = player.getY();
		// Core 27.11i (the test of 27.11 18:33: Oros, the attacking leader, was "caught" in the crowd at the broken gate, saved a trap there
		// for every bot and went to town by /unstuck): on a siege duty a crowd, a root or a stun is no pit - the siege's code walks on.
		if (caught && !player.isInsideZone(org.l2jmobius.gameserver.entity.zone.ZoneId.PEACE) && !AiSiege.busy(_bot))
		{
			// Core 08.11: the bot does not get away from here whatever it walks to - caught (a pit, a ledge): the place is a trap for
			// every bot (AiRoutes avoids the roads through it) and this one escapes to town.
			final boolean noted = AiLearned.addTrap(player.getX(), player.getY(), player.getZ(), _bot.getName());
			if (dbg())
			{
				dbg("STUCK", _why + ": CAUGHT at " + AiBot.pos(player) + " - every goal blocked here within " + (TRAPPED_REPEAT_MS / 1000) + " s" + (noted ? ", TRAP saved" : "") + " - escapes to town");
			}
			AiHotspots.note(_bot.getName(), AiHotspots.Why.CAUGHT, player.getX(), player.getY(), player.getZ(), _why); // ADR-0059: a hint on the map.
			_bot.event("blocked", "не могу сдвинуться с места у " + player.getX() + "," + player.getY() + " - запомнил" + _bot.getPersona().g("", "а") + " эту яму, ухожу в город");
			_stuckPlaces.clear();
			_bot.escapeTrap("caught at " + AiBot.pos(player) + " (" + _why + ")");
		}
		final Effort effort = _curEffort;
		if ((effort != null) && !effort.reported && !_why.startsWith("бродит"))
		{
			effort.reported = true; // U3: the place goes to route_problems.json at once (the route editor), not after the usual minutes.
			AiLearned.reportProblem(_bot.getName(), _npcName.isEmpty() ? _why : _npcName + " - " + _why, _gx, _gy, _gz, effort.from, effort.trail, effort.stuck, now - effort.since);
		}
		AiGoalRoads.request(_gx, _gy, _gz, _npcId, _npcName, null, _bot.getName(), "REPEATED: " + _why, effort == null ? null : effort.trail, true); // E10: no road - the server pierces one.
		givenUp(player);
		reset();
		return true;
	}

	/**
	 * E10: notes one stuck of the bot at x, y walking to gx, gy at {@code now} in {@code places} (entries at {@link #STUCK_OPEN}, oldest
	 * first). A stuck within {@value #REPEAT_STUCK_RADIUS} of the open last episode at the same goal (moved less than {@value #SAME_GOAL})
	 * goes on that episode while it holds fewer than {@value #MAX_FAILURES} stalls; else a new episode is opened. Entries older than
	 * {@value #REPEAT_STUCK_MS} ms are dropped first, at most {@value #STUCK_KEEP} are kept. No core, no clock.
	 * @return 0 if the stuck went on the last episode (not another event), else the number of episodes within
	 *         {@value #REPEAT_STUCK_RADIUS} of x, y in the window, the new one included
	 */
	static int stuckEpisodes(Deque<long[]> places, int x, int y, int gx, int gy, long now)
	{
		while (!places.isEmpty() && ((now - places.peekFirst()[2]) > REPEAT_STUCK_MS))
		{
			places.pollFirst();
		}
		final long[] last = places.peekLast();
		if ((last != null) && (last[STUCK_OPEN] == 1) && (last[STUCK_STALLS] < MAX_FAILURES) && (Math.hypot(last[3] - gx, last[4] - gy) <= SAME_GOAL) && (Math.hypot(last[0] - x, last[1] - y) <= REPEAT_STUCK_RADIUS))
		{
			last[STUCK_STALLS]++;
			return 0;
		}
		int times = 1;
		for (long[] p : places)
		{
			if (Math.hypot(p[0] - x, p[1] - y) <= REPEAT_STUCK_RADIUS)
			{
				times++;
			}
		}
		if (last != null)
		{
			last[STUCK_OPEN] = 0;
		}
		places.addLast(new long[]
		{
			x,
			y,
			now,
			gx,
			gy,
			1,
			1
		});
		while (places.size() > STUCK_KEEP)
		{
			places.pollFirst();
		}
		return times;
	}

	/** E10: the bot stands at x, y - the open last episode of {@code places} is over once it is farther than {@value #REPEAT_STUCK_RADIUS} from its place. */
	static void stuckWalked(Deque<long[]> places, int x, int y)
	{
		final long[] last = places.peekLast();
		if ((last != null) && (last[STUCK_OPEN] == 1) && (Math.hypot(last[0] - x, last[1] - y) > REPEAT_STUCK_RADIUS))
		{
			last[STUCK_OPEN] = 0;
		}
	}

	/** E10: notes the point just ordered as the current hop of this walk (for {@link #hopCheck}). */
	private void noteHop(int x, int y, int z)
	{
		_hop = new int[]
		{
			x,
			y,
			z
		};
	}

	/**
	 * E10: the tail of a STUCK line - can the bot walk to its current hop from where it stands ({@link #reach}: direct / a core path /
	 * no path / no geodata), and does a wall of the map editor cross the straight line. Called under {@code dbg()} only (a path search).
	 */
	private String hopCheck(Player player)
	{
		final int[] hop = _hop;
		if (hop == null)
		{
			return hopText(null, player.getX(), player.getY(), null, false);
		}
		final String way = reach(player.getX(), player.getY(), player.getZ(), hop[0], hop[1], hop[2], player.getInstanceId());
		final boolean wall = AiWalls.any() && AiWalls.crosses(player.getX(), player.getY(), player.getZ(), hop[0], hop[1], hop[2]);
		return hopText(hop, player.getX(), player.getY(), way, wall);
	}

	/**
	 * E10: the text {@link #hopCheck} appends: ", hop x,y,z (len N): direct" / "path K nodes" / "NO PATH" / "no geodata", plus
	 * ", through a wall"; ", hop none" before the first order of the walk. No core.
	 */
	static String hopText(int[] hop, int px, int py, String way, boolean wall)
	{
		if (hop == null)
		{
			return ", hop none";
		}
		return ", hop " + hop[0] + "," + hop[1] + "," + hop[2] + " (len " + (int) Math.hypot(hop[0] - px, hop[1] - py) + "): " + (way == null ? "NO PATH" : way) + (wall ? ", through a wall" : "");
	}

	// ---------------------------------------------------------------- R4-fix: efforts, alternatives, learning

	private static int[] point(Player player)
	{
		return new int[]
		{
			player.getX(),
			player.getY(),
			player.getZ()
		};
	}

	private static long key(int x, int y)
	{
		return (((long) Math.floorDiv(x, SAME_GOAL)) << 32) ^ (Math.floorDiv(y, SAME_GOAL) & 0xffffffffL);
	}

	/** The effort for this goal (kept across BLOCKED and retries), with the own trail sampled. */
	private Effort effort(Player player, int x, int y, long now)
	{
		_efforts.values().removeIf(e -> (now - e.lastSeen) > EFFORT_FORGET_MS);
		final Effort e = _efforts.computeIfAbsent(key(x, y), k -> new Effort(point(player)));
		e.lastSeen = now;
		final int[] last = e.trail.isEmpty() ? null : e.trail.get(e.trail.size() - 1);
		if ((last == null) || (Math.hypot(last[0] - player.getX(), last[1] - player.getY()) >= TRAIL_STEP))
		{
			e.trail.add(point(player));
			if (e.trail.size() > 1500)
			{
				e.trail.remove(0);
			}
		}
		return e;
	}

	/** Arrived: a way found after failures (or to a reported dead end) is taught to every bot (U2). */
	private void arrived(Player player, Effort effort, long now)
	{
		AiGoalRoads.arrived(_gx, _gy, _gz, effort.trail, _bot.getName()); // E10: an arrival along a goal road proves it.
		_efforts.remove(key(_gx, _gy));
		// Only ways worth teaching: to an NPC after 2+ failures or one that was banned, or to a reported dead end - not every fence on a long walk.
		final boolean hard = ((_npcId > 0) && ((effort.failures >= 2) || AiLearned.isNpcBanned(_npcId))) || effort.reported || AiLearned.isProblem(_gx, _gy);
		if (_learnedRoad || !hard)
		{
			return;
		}
		final List<int[]> trail = new ArrayList<>(effort.trail);
		trail.add(point(player));
		final AiLearned.Route route = AiLearned.addRoute(_npcName.isEmpty() ? _why : _npcName, _npcId, _gx, _gy, _gz, trail, _bot.getName(), "bot");
		if (route != null)
		{
			_bot.event("route", "сам нашёл дорогу (" + _why + ") после " + effort.failures + " неудач - запомнил её для всех");
			if (dbg())
			{
				dbg("MOVE", _why + ": way FOUND after " + effort.failures + " failure(s), " + ((now - effort.since) / 1000) + " s - learned route of " + route.pts().size() + " points");
			}
		}
	}

	/** Gave the goal up: an NPC is avoided by every bot for a while (P2). */
	private void givenUp(Player player)
	{
		_retreat = null;
		final Effort effort = _curEffort;
		AiGoalRoads.request(_gx, _gy, _gz, _npcId, _npcName, null, _bot.getName(), "given up: " + _why, effort == null ? null : effort.trail, true); // E10: no road - the server pierces one.
		if ((_npcId > 0) && !_ownGoal && !AiGoalRoads.has(_gx, _gy, _gz)) // E10: no ban for every bot at a goal with a verified road. Third look: nor when the goal was the bot's own place by the NPC - the NPC itself was not tried.
		{
			AiLearned.ban("npc:" + _npcId, "NPC " + _npcName, _bot.getName(), _gx, _gy);
		}
	}

	/**
	 * Another try after a failure near the goal: the 2nd failure walks back ~600 along the own trail first; for an NPC the core's
	 * "talk to" walk (a player's click: path to the NPC, then the dialog) is tried once; else the next hop uses a wider approach ring.
	 * @return {@code true} if a move was ordered
	 */
	private boolean alternative(Player player, long now)
	{
		final Npc npc = _npc;
		if ((npc != null) && npc.isSpawned() && (_interactAt == 0) && (_failures >= 1))
		{
			_interactAt = now;
			if (dbg())
			{
				dbg("MOVE", _why + ": final approach like a player's click - core \"talk to\" " + npc.getName() + " from " + AiBot.pos(player));
			}
			player.getAI().setIntentionInteract(npc);
			return true;
		}
		if (_failures == 2)
		{
			final Effort e = _efforts.get(key(_gx, _gy));
			if (e != null)
			{
				for (int i = e.trail.size() - 1; i >= 0; i--)
				{
					final int[] p = e.trail.get(i);
					final double d = Math.hypot(p[0] - player.getX(), p[1] - player.getY());
					if ((d >= 500) && (d <= 1200) && (reach(player.getX(), player.getY(), player.getZ(), p[0], p[1], p[2], player.getInstanceId()) != null))
					{
						_retreat = p;
						_retreatUntil = now + 12_000;
						if (dbg())
						{
							dbg("MOVE", _why + ": walks BACK along its trail to " + p[0] + "," + p[1] + "," + p[2] + " (" + (int) d + ") to try another way");
						}
						order(player, p[0], p[1], p[2], "back along the trail");
						return true;
					}
				}
			}
		}
		return false;
	}

	/** @return {@code true} while walking back (the retreat point not reached, its time not over) */
	private boolean retreatStep(Player player, long now)
	{
		final int[] p = _retreat;
		if ((Math.hypot(p[0] - player.getX(), p[1] - player.getY()) <= 150) || (now > _retreatUntil))
		{
			_retreat = null;
			_best = Double.MAX_VALUE; // Measure progress afresh from here.
			_lastProgress = now;
			_stillSince = now;
			return false;
		}
		if (!player.isMoving())
		{
			order(player, p[0], p[1], p[2], "back along the trail");
		}
		return true;
	}

	// ---------------------------------------------------------------- players' trails (passive learning, "show me the way")

	/**
	 * Every second (AiBotManager): samples where real players walk. A player who walks up to an NPC that bots could not reach
	 * (banned / dead end) and targets him teaches his last ~90 s of walk to every bot.
	 */
	static void samplePlayers()
	{
		final long now = System.currentTimeMillis();
		final AiBotManager manager = AiBotManager.getInstance();
		final java.util.Set<Integer> online = new java.util.HashSet<>();
		for (Player p : World.getPlayers())
		{
			if ((p == null) || !p.isOnline() || manager.isBot(p))
			{
				continue;
			}
			online.add(p.getObjectId());
			final Deque<long[]> trail = PLAYER_TRAILS.computeIfAbsent(p.getObjectId(), k -> new ArrayDeque<>());
			synchronized (trail)
			{
				final long[] last = trail.peekLast();
				if ((last == null) || (Math.hypot(last[1] - p.getX(), last[2] - p.getY()) >= TRAIL_STEP) || ((last != null) && (Math.abs(last[3] - p.getZ()) > 200)))
				{
					trail.addLast(new long[]
					{
						now,
						p.getX(),
						p.getY(),
						p.getZ()
					});
				}
				while (!trail.isEmpty() && ((now - trail.peekFirst()[0]) > PLAYER_TRAIL_MS))
				{
					trail.removeFirst();
				}
			}
			if ((p.getTarget() instanceof Npc npc) && !npc.isMonster() && (p.calculateDistance2D(npc) <= 200) && (AiLearned.isNpcBanned(npc.getId()) || AiLearned.isProblem(npc.getX(), npc.getY())) && !AiLearned.hasRouteTo(npc.getX(), npc.getY()))
			{
				final List<int[]> walked = playerTrail(p, now - 90_000);
				if (AiLearned.addRoute(npc.getName() + " (" + npc.getId() + ")", npc.getId(), npc.getX(), npc.getY(), npc.getZ(), walked, p.getName(), "player") != null)
				{
					AiDebugLog.log("-", "MOVE", "player " + p.getName() + " walked to " + npc.getName() + " (" + npc.getId() + "), which bots could not reach - his last 90 s of walk learned as a route");
				}
			}
		}
		PLAYER_TRAILS.keySet().removeIf(id -> !online.contains(id));
	}

	/** The player's walked points since {@code since} (ms), oldest first, plus where he stands now. */
	static List<int[]> playerTrail(Player player, long since)
	{
		final List<int[]> out = new ArrayList<>();
		final Deque<long[]> trail = PLAYER_TRAILS.get(player.getObjectId());
		if (trail != null)
		{
			synchronized (trail)
			{
				for (long[] t : trail)
				{
					if (t[0] >= since)
					{
						out.add(new int[]
						{
							(int) t[1],
							(int) t[2],
							(int) t[3]
						});
					}
				}
			}
		}
		out.add(point(player));
		return out;
	}
	
	// ---------------------------------------------------------------- roads (R1)
	
	private void planRoad(Player player)
	{
		_routeTried = true;
		_learnedRoad = false;
		final AiRoutes.Route route = AiRoutes.plan(player.getX(), player.getY(), player.getZ(), _gx, _gy, _gz, _skipNodes, player.getLevel(), (player.getKarma() > 0) && !_redTownOk, AiRoutes.shutOf(_bot.getName(), System.currentTimeMillis())); // Core 03.12: a red name's road skips the towns (Core 04.12: not on its way to the guards).
		if (route == null)
		{
			_route = null;
			final AiRoutes.Route through = deadlyRoad(player);
			if (through != null)
			{
				setRoad(player, through, "ROAD OUT");
				return;
			}
			if (_deadlyRoad)
			{
				return; // User quiz 25.12: not by hops either - deadlyStep answers BLOCKED.
			}
			if (dbg())
			{
				dbg("MOVE", _why + ": no road from " + AiBot.pos(player) + " to " + _gx + "," + _gy + "," + _gz + " (skipped nodes " + _skipNodes + ") - hop planner");
			}
			return;
		}
		setRoad(player, route, "ROAD");
	}

	/**
	 * User quiz 25.12: no road for the bot's level. There is one for a stronger bot - then monsters far above it shut it: walked only by a
	 * bot that must go there ({@link #deadlyPass}) or stands among such monsters already and has to get out (the circles still count);
	 * else {@link #_deadlyRoad}.
	 */
	private AiRoutes.Route deadlyRoad(Player player)
	{
		final boolean pass = deadlyPass(player);
		final boolean avoidTowns = (player.getKarma() > 0) && !_redTownOk;
		final AiRoutes.Shut shut = pass ? null : AiRoutes.shutOf(_bot.getName(), System.currentTimeMillis());
		final AiRoutes.Route route = AiRoutes.plan(player.getX(), player.getY(), player.getZ(), _gx, _gy, _gz, _skipNodes, 0, avoidTowns, shut);
		if ((route != null) && (pass || AiRoutes.deadlyPlace(player.getX(), player.getY(), player.getZ(), AiRoutes.band(player.getLevel()))))
		{
			return route;
		}
		_deadlyRoad = (route != null) || ((shut != null) && (AiRoutes.plan(player.getX(), player.getY(), player.getZ(), _gx, _gy, _gz, _skipNodes, 0, avoidTowns) != null));
		return null;
	}

	private void setRoad(Player player, AiRoutes.Route route, String kind)
	{
		_route = route;
		_deadlyRound = false; // A way round deadly circles says so after this (applyGeo).
		_geoRoad = "GEO PATH".equals(kind);
		_routeIdx = 0;
		final List<int[]> pts = _route.pts();
		_routeLeft = new double[pts.size()];
		for (int i = pts.size() - 2; i >= 0; i--)
		{
			_routeLeft[i] = _routeLeft[i + 1] + Math.hypot(pts.get(i + 1)[0] - pts.get(i)[0], pts.get(i + 1)[1] - pts.get(i)[1]);
		}
		_best = Double.MAX_VALUE;
		_lane = new int[pts.size()][];
		_laneSlot = laneSlot(player.getObjectId());
		_laneOn = !_geoRoad || _geoClear; // 11.12 (walk quiz): own lane and corner cuts - not on a way round aggressive monsters.
		_styled = _laneOn && AiWalkStyle.on() && stepsAsideAt(_arrive); // ADR-0108 (owner quiz 24.12): the own gait; to an exact goal - the lane as before.
		_keepIdx = _styled && !_geoRoad ? anchorPoint(pts) : -1;
		_routeIdx = entryPoint(player, pts);
		if (dbg())
		{
			dbg("MOVE", _why + ": " + kind + " " + _route.entry() + " -> " + _route.exit() + ", " + pts.size() + " points, length " + (int) _routeLeft[0] + " (straight " + (int) Math.hypot(_gx - player.getX(), _gy - player.getY()) + ")" + (_routeIdx > 0 ? ", joins at point " + (_routeIdx + 1) + " (way left " + (int) (Math.hypot(pts.get(_routeIdx)[0] - player.getX(), pts.get(_routeIdx)[1] - player.getY()) + _routeLeft[_routeIdx]) + ")" : ""));
		}
	}

	/**
	 * Core 06.11 (Torard / Pervin on the Elven bridge): a road was always walked from its first point, even when the bot already
	 * stood in its middle - 2 400 back to the start node, then the same way forward again. The bot joins the road at the point
	 * with the least way left to the goal (straight to the point + the road after it) among the points it can walk to directly
	 * (within one hop, geodata path exists); the first point stays the fallback.
	 */
	private int entryPoint(Player player, List<int[]> pts)
	{
		int best = 0;
		double bestWay = Math.hypot(pts.get(0)[0] - player.getX(), pts.get(0)[1] - player.getY()) + _routeLeft[0];
		for (int i = 1; i < pts.size(); i++)
		{
			final int[] p = pts.get(i);
			final double d = Math.hypot(p[0] - player.getX(), p[1] - player.getY());
			final double way = d + _routeLeft[i];
			if ((d <= HOP) && (way < (bestWay - ROAD_ADVANCE)) && (AiPath.entered(deadlies(player), player.getX(), player.getY(), player.getZ(), p[0], p[1], p[2]) == null) && (reach(player.getX(), player.getY(), player.getZ(), p[0], p[1], p[2], player.getInstanceId()) != null))
			{
				best = i;
				bestWay = way;
			}
		}
		return best;
	}
	
	/**
	 * Pure (ADR-0126, run of 25.12: 24 of 25 bots stood on the ground 1 500 above the monsters of the Ivory Tower basement - near the goal by
	 * the map, "arrived"): the walk is over only on the floor of the goal, the same gap as "in the hunting place" ({@link AiHunt#atSpot}).
	 */
	static boolean atGoal(double dist, int arrive, int dz)
	{
		return (dist <= arrive) && (Math.abs(dz) <= AiData.Zone.FLOOR_GAP);
	}

	/** Way left to the goal: along the road (next point + rest of the road + exit to goal), else straight. */
	private double remaining(Player player, double dist)
	{
		final AiRoutes.Route r = _route;
		if ((r == null) || (_routeIdx >= r.pts().size()))
		{
			return dist;
		}
		final int[] p = r.pts().get(_routeIdx);
		final int[] last = r.pts().get(r.pts().size() - 1);
		return Math.hypot(p[0] - player.getX(), p[1] - player.getY()) + _routeLeft[_routeIdx] + Math.hypot(_gx - last[0], _gy - last[1]);
	}
	
	private boolean nearRoadPoint(Player player)
	{
		final int i = Math.min(_routeIdx, _route.pts().size() - 1);
		final int[] p = (_lane != null) && (i < _lane.length) && (_lane[i] != null) ? _lane[i] : _route.pts().get(i);
		return Math.hypot(p[0] - player.getX(), p[1] - player.getY()) <= ROAD_ADVANCE;
	}

	/**
	 * 11.12 (walk quiz): road point {@code i} on the bot's own lane ({@link #laneShift} from the previous lane point, worked out once per
	 * road); the last point, lane slot 0 and a way round aggressive monsters - the point itself.
	 */
	private int[] lanePoint(Player player, int i)
	{
		final List<int[]> pts = _route.pts();
		if ((_lane == null) || (i >= _lane.length))
		{
			return pts.get(i);
		}
		if (_lane[i] == null)
		{
			final int[] roadPrev = i == 0 ? point(player) : pts.get(i - 1);
			final int[] prev = (i > 0) && (_lane[i - 1] != null) ? _lane[i - 1] : roadPrev;
			if (_styled)
			{
				_lane[i] = ((i + 1) >= pts.size()) || (i == _keepIdx) ? pts.get(i) : ownPoint(prev, roadPrev, i, player.getInstanceId()); // ADR-0108.
				return _lane[i];
			}
			_lane[i] = !_laneOn || ((i + 1) >= pts.size()) ? pts.get(i) : laneShift(prev, roadPrev, pts.get(i), pts.get(i + 1), _laneSlot, player.getInstanceId());
		}
		return _lane[i];
	}

	/**
	 * ADR-0109 (run 24.12, the mountain road Tanor Canyon - Execution Grounds: "NO PATH" 60-180 units before the point): may a road point
	 * nearer than {@link #ROAD_ADVANCE} count as passed? Not while the next one is no straight walk from here and this one still is - the
	 * hop to the next point is checked from the point itself, so the bot walks onto it first.
	 * @param p the road point the bot walks to; @param next the one after it, {@code null} - the end of the road
	 * @param walking the bot is walking to the point by an order already given
	 */
	static boolean passes(int x, int y, int z, int[] p, int[] next, boolean walking, int instanceId)
	{
		if ((next == null) || (Math.hypot(p[0] - x, p[1] - y) <= ROAD_EXACT))
		{
			return true;
		}
		final GeoEngine geo = GeoEngine.getInstance();
		return walkStraight(geo, x, y, z, next[0], next[1], next[2], instanceId) || (!walking && !walkStraight(geo, x, y, z, p[0], p[1], p[2], instanceId));
	}

	/** User quiz 25.12: a way round deadly monsters turns here - the next point may not be walked to before this one is reached. */
	private boolean cornerNeeded(Player player, int i)
	{
		final List<int[]> pts = _route.pts();
		if (!_deadlyRound || ((i + 1) >= pts.size()) || (Math.hypot(pts.get(i)[0] - player.getX(), pts.get(i)[1] - player.getY()) <= ROAD_EXACT))
		{
			return false;
		}
		final int[] next = pts.get(i + 1);
		return AiPath.entered(kept(deadlies(player)), player.getX(), player.getY(), player.getZ(), next[0], next[1], next[2]) != null;
	}

	/** ADR-0109: the last order leads the moving bot to this very point. */
	private boolean walksTo(Player player, int[] p)
	{
		final int[] hop = _hop;
		return player.isMoving() && (hop != null) && (hop[0] == p[0]) && (hop[1] == p[1]);
	}

	/**
	 * Orders the next road point. @return {@code false} when the road is done (the hop planner walks the rest to the goal)
	 */
	private boolean roadStep(Player player)
	{
		final List<int[]> pts = _route.pts();
		while ((_routeIdx < pts.size()) && (Math.hypot(lanePoint(player, _routeIdx)[0] - player.getX(), lanePoint(player, _routeIdx)[1] - player.getY()) <= ROAD_ADVANCE) && passes(player.getX(), player.getY(), player.getZ(), lanePoint(player, _routeIdx), (_routeIdx + 1) < pts.size() ? lanePoint(player, _routeIdx + 1) : null, walksTo(player, lanePoint(player, _routeIdx)), player.getInstanceId()) && !cornerNeeded(player, _routeIdx))
		{
			_routeIdx++;
		}
		if ((_routeIdx < pts.size()) && (Math.hypot(lanePoint(player, _routeIdx)[0] - player.getX(), lanePoint(player, _routeIdx)[1] - player.getY()) <= ROAD_ADVANCE) && walksTo(player, lanePoint(player, _routeIdx)))
		{
			return true; // ADR-0109: on its way onto the point - the order was checked where it was given, a new one from beside the line may fail.
		}
		if (_routeIdx >= pts.size())
		{
			if (dbg())
			{
				dbg("MOVE", _why + ": road done at " + AiBot.pos(player) + " (" + _route.exit() + "), " + (int) Math.hypot(_gx - player.getX(), _gy - player.getY()) + " to the goal");
			}
			_route = null; // _routeTried stays: no new road for this goal.
			if (_learnedRoad)
			{
				// 11.12 (walk quiz): the learned route is walked to its end - the rest as for any goal (a geodata path if not straight).
				_learnedRoad = false;
				_learnedFailed = true;
				_routeTried = false;
			}
			return false;
		}
		final int[] p = pts.get(_routeIdx);
		final double d = Math.hypot(p[0] - player.getX(), p[1] - player.getY());
		if ((_routeIdx == 0) && !_geoRoad && ((d > HOP) || !"direct".equals(reach(player.getX(), player.getY(), player.getZ(), p[0], p[1], p[2], player.getInstanceId()))) && requestGeo(player, 0, "to the road"))
		{
			return true; // Core 06.11b: the exact way onto the road (06.11: 1 492 "cannot get onto the road").
		}
		if ((_routeIdx == 0) && ((d > HOP) || (reach(player.getX(), player.getY(), player.getZ(), p[0], p[1], p[2], player.getInstanceId()) == null)))
		{
			// Off-road to the first road node: the hop planner walks there (detours), the road goes on from it.
			final Hop hop = planHop(player.getX(), player.getY(), player.getZ(), p[0], p[1], p[2], _failures, _side, _tabu, player.getInstanceId());
			if (hop.way() == null)
			{
				roadStuck(player);
				return _route != null;
			}
			order(player, hop.x(), hop.y(), hop.z(), "to road node " + _route.entry() + " (" + hop.way() + ")");
			return true;
		}
		if ((_routeIdx > 0) && (d > (HOP + 500)) && _geoRoad)
		{
			// Pulled off a geodata path (a fight on the way): a new search from here next tick.
			if (dbg())
			{
				dbg("MOVE", _why + ": off the geodata path at " + AiBot.pos(player) + " (" + (int) d + " to " + roadText() + ") - searching again");
			}
			_route = null;
			_geoRoad = false;
			_routeTried = false;
			_geoGoalFailed = false;
			return false;
		}
		if ((_routeIdx > 0) && (d > (HOP + 500)) && _learnedRoad)
		{
			dropLearned(player, "pulled off the learned route (" + (int) d + " to the next point)"); // 11.12 (walk quiz).
			return false;
		}
		if ((_routeIdx > 0) && (d > (HOP + 500)))
		{
			// Pulled off the road (a fight on the way): plan the road again from here.
			if (dbg())
			{
				dbg("MOVE", _why + ": off the road at " + AiBot.pos(player) + " (" + (int) d + " to " + roadText() + ") - planning again");
			}
			if (++_routeFailures > ROAD_MAX_FAILURES)
			{
				_route = null;
				return false;
			}
			planRoad(player);
			return _route != null;
		}
		// 11.12 (walk quiz): the bot's own lane, and a corner cut - up to CUT_LOOKAHEAD points ahead walked to straight.
		int[] target = lanePoint(player, _routeIdx);
		if (_laneOn)
		{
			// ADR-0108 (owner quiz 24.12): how boldly the corner is cut is the bot's habit.
			final AiWalkStyle.Habit habit = _styled ? AiWalkStyle.habit(_walker) : null;
			final int lookahead = habit != null ? habit.lookahead() : CUT_LOOKAHEAD;
			final List<int[]> ahead = new ArrayList<>(lookahead + 1);
			for (int k = _routeIdx; (k < pts.size()) && (k <= (_routeIdx + lookahead)); k++)
			{
				ahead.add(lanePoint(player, k));
			}
			final int skip = cutAhead(player.getX(), player.getY(), player.getZ(), ahead, lookahead, habit != null ? habit.maxSkipped() : CUT_MAX_SKIPPED, player.getInstanceId());
			if (skip > 0)
			{
				if (dbg())
				{
					dbg("MOVE", _why + ": corner cut - road point " + (_routeIdx + skip + 1) + "/" + pts.size() + " straight, " + skip + " point(s) skipped");
				}
				_routeIdx += skip;
				target = ahead.get(skip);
			}
		}
		if (_learnedRoad && !walkStraight(GeoEngine.getInstance(), player.getX(), player.getY(), player.getZ(), target[0], target[1], target[2], player.getInstanceId()) && (Math.hypot(target[0] - player.getX(), target[1] - player.getY()) <= HOP) && (reach(player.getX(), player.getY(), player.getZ(), target[0], target[1], target[2], player.getInstanceId()) == null))
		{
			dropLearned(player, "no way to point " + (_routeIdx + 1) + "/" + pts.size() + " of the learned route"); // 11.12 (walk quiz).
			return false;
		}
		final int[] dash = dash(player, target[0], target[1], target[2]); // ADR-0108 (owner quiz 24.12): in a town a long leg may be walked in short clicks.
		if (dash != null)
		{
			order(player, dash[0], dash[1], dash[2], "a short dash to road point " + (_routeIdx + 1) + "/" + pts.size());
			return true;
		}
		order(player, target[0], target[1], target[2], "road point " + (_routeIdx + 1) + "/" + pts.size() + (target == pts.get(_routeIdx) ? "" : _styled ? ", own line" : ", lane " + _laneSlot));
		return true;
	}

	/**
	 * 11.12 (walk quiz: "the learned route blocks AiPath" - every bot repeated one crooked line): a learned route that did not lead (stuck,
	 * pulled off, a point with no way to it, no closer for {@value #LOST_MS} ms) is dropped for this goal ({@link #_learnedFailed}) and the
	 * goal is walked as any other: a geodata path from here now if one can be searched, else the next go() asks AiPath / the road graph.
	 */
	private void dropLearned(Player player, String why)
	{
		if (dbg())
		{
			dbg("STUCK", _why + ": " + why + " (" + roadText() + ") - the geodata path / the road graph instead");
		}
		_learnedRoad = false;
		_learnedFailed = true;
		_route = null;
		_routeFailures = 0;
		if (!geoRecover(player, why))
		{
			_routeTried = false;
		}
	}
	
	private void order(Player player, int x, int y, int z, String what)
	{
		if (deadlyOrder(player, x, y, z))
		{
			return; // User quiz 25.12: the next go() looks for a way round (deadlyStep).
		}
		if (dbg())
		{
			dbg("MOVE", _why + ": from " + AiBot.pos(player) + " -> " + x + "," + y + "," + z + " (" + what + ", len " + (int) Math.hypot(x - player.getX(), y - player.getY()) + ")");
		}
		_bot.setLastMove(_why + " -> " + x + "," + y + "," + z);
		noteHop(x, y, z);
		player.getAI().setIntentionMoveTo(new Location(x, y, z));
	}
	
	/** Stuck while on a road: an unreachable entry node is skipped and the road planned again; twice stuck on it = hop planner. */
	private void roadStuck(Player player)
	{
		if (_geoRoad)
		{
			if (dbg())
			{
				dbg("STUCK", _why + ": stuck on the geodata path (" + roadText() + ") - searching again from here");
			}
			_route = null;
			_geoRoad = false;
			if (!geoRecover(player, "stuck on the geodata path"))
			{
				_routeTried = false; // Roads / hops as before.
			}
			return;
		}
		if (_learnedRoad)
		{
			dropLearned(player, "stuck on the learned route"); // 11.12 (walk quiz): was the road graph only - never AiPath.
			return;
		}
		if ((_routeIdx == 0) && requestGeo(player, 0, "cannot get onto the road"))
		{
			return;
		}
		if (_routeIdx == 0)
		{
			final int entry = AiRoutes.entryNode(_route);
			if (entry >= 0)
			{
				_skipNodes.add(entry);
			}
			if (dbg())
			{
				dbg("STUCK", _why + ": cannot get onto the road at " + _route.entry() + " from " + AiBot.pos(player) + " - planning without it");
			}
			planRoad(player);
			return;
		}
		if (++_routeFailures >= ROAD_MAX_FAILURES)
		{
			if (dbg())
			{
				dbg("STUCK", _why + ": stuck on the road (" + roadText() + ") " + _routeFailures + " times - hop planner for the rest");
			}
			_route = null;
		}
	}

	/** One planned hop: target point, angle off the straight direction, how it is reachable; {@code tried} counts checked points. */
	record Hop(int x, int y, int z, int angle, String way, int tried)
	{
	}
	
	/** ADR-0056: tries to reach the cell at a threshold before the place is called a dead end. */
	private static final int THRESHOLD_TRIES = 10;
	/** ADR-0056: the bot stands "on" the threshold's inner cell within this. */
	private static final int THRESHOLD_AT = 24;
	private int _thresholdTries;

	/**
	 * ADR-0056 (owner 12.12: "there is an arch - they walked in, why can they not walk out?"): no way from a small closed place whose
	 * threshold the geodata lets through from outside only ({@link AiPath#threshold}) - the bot walks to the cell at the threshold
	 * and is set one cell over it, as the core sets a player by his client's position (ValidatePosition); then it walks on.
	 * @return {@code true} if the bot is on its way over a threshold this tick
	 */
	private boolean crossThreshold(Player player)
	{
		if (_thresholdTries >= THRESHOLD_TRIES)
		{
			return false;
		}
		final AiPath.Threshold t = AiPath.threshold(player.getX(), player.getY(), player.getZ(), _gx, _gy);
		if (t == null)
		{
			return false;
		}
		_thresholdTries++;
		if (Math.hypot(t.inX() - player.getX(), t.inY() - player.getY()) > THRESHOLD_AT)
		{
			noteHop(t.inX(), t.inY(), t.inZ());
			player.getAI().setIntentionMoveTo(new Location(t.inX(), t.inY(), t.inZ()));
			return true;
		}
		if (dbg())
		{
			dbg("MOVE", _why + ": THRESHOLD - the geodata lets in and not out here (a closed place of " + t.cells() + " cells): steps from " + AiBot.pos(player) + " over it to " + t.outX() + "," + t.outY() + "," + t.outZ());
		}
		player.setSyncedXYZ(t.outX(), t.outY(), t.outZ());
		player.broadcastPacket(new ValidateLocation(player));
		_thresholdTries = 0;
		_failures = 0;
		return true;
	}

	/** Chooses and starts one hop. @return {@code false} if no hop could be found this tick (counts as a failure) */
	private boolean step(Player player, double dist)
	{
		final Hop beside = besideGoal(player, dist); // ADR-0108 (owner quiz 24.12): the bot's own side of the NPC.
		final Hop plan = beside != null ? beside : planHop(player.getX(), player.getY(), player.getZ(), _gx, _gy, _gz, _failures, _side, _tabu, player.getInstanceId());
		final int[] dash = (plan.way() != null) && plan.way().startsWith("direct") ? dash(player, plan.x(), plan.y(), plan.z()) : null;
		final Hop hop = dash == null ? plan : new Hop(dash[0], dash[1], dash[2], plan.angle(), plan.way() + ", a short dash", plan.tried());
		if ((hop.way() != null) && deadlyOrder(player, hop.x(), hop.y(), hop.z()))
		{
			return true; // User quiz 25.12: the next go() looks for a way round (deadlyStep).
		}
		if (hop.way() != null)
		{
			if (dbg())
			{
				dbg("MOVE", _why + ": from " + AiBot.pos(player) + " to goal " + _gx + "," + _gy + "," + _gz + " (dist " + (int) dist + ") -> hop " + hop.x() + "," + hop.y() + "," + hop.z() + " (len " + (int) Math.hypot(hop.x() - player.getX(), hop.y() - player.getY()) + ", angle " + hop.angle() + ", " + hop.way() + ")" + (_failures > 0 ? ", detour after " + _failures + " failure(s)" : ""));
			}
			_bot.setLastMove(_why + " -> " + hop.x() + "," + hop.y() + "," + hop.z());
			addTabu(hop.x(), hop.y()); // Visited: later detours do not lead back here.
			noteHop(hop.x(), hop.y(), hop.z());
			player.getAI().setIntentionMoveTo(new Location(hop.x(), hop.y(), hop.z()));
			return true;
		}
		if (crossThreshold(player))
		{
			return true;
		}
		_failures++;
		_side = -_side;
		_status = "не могу найти дорогу (" + _why + "), кругом препятствия";
		if (dbg())
		{
			dbg("STUCK", _why + ": NO WAY from " + AiBot.pos(player) + " towards " + _gx + "," + _gy + "," + _gz + " (" + hop.tried() + " hop(s) tried), failure " + _failures + "/" + MAX_FAILURES);
		}
		return false;
	}
	
	/**
	 * Hop planner (no side effects): the straight direction first, then detours, longest hop first.
	 * @param failures failures so far for this goal (wide detours and losing a little ground are allowed after one)
	 * @param side preferred detour side (+1 / -1), flipped after each failure
	 * @param tabu points to stay away from (where the bot got stuck before)
	 * @return the hop, with {@code way == null} if nothing reachable was found
	 */
	static Hop planHop(int px, int py, int pz, int gx, int gy, int gz, int failures, int side, Iterable<int[]> tabu, int instanceId)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		final double dist = Math.hypot(gx - px, gy - py);
		final double base = Math.atan2(gy - py, gx - px);
		int tried = 0;
		if (dist <= HOP)
		{
			// Near: the goal itself, then points around it (an NPC often stands on a cell the path cannot end on).
			// R4-fix U2: every failure widens the ring and starts on another side (another entrance of the building).
			final int maxRing = Math.min(700, 160 + (150 * failures));
			for (int r = (failures >= 2 ? 80 : 0); r <= maxRing; r += 80)
			{
				for (int k = 0; k < (r == 0 ? 1 : 8); k++)
				{
					final double a = base + Math.PI + ((Math.PI / 4) * (k + (failures * 3))); // Start with the side facing the bot, then rotate.
					final int tx = gx + (int) (Math.cos(a) * r);
					final int ty = gy + (int) (Math.sin(a) * r);
					final int tz = geo.hasGeo(tx, ty) ? geo.getHeight(tx, ty, gz) : gz;
					tried++;
					final String way = reach(px, py, pz, tx, ty, tz, instanceId);
					if (way != null)
					{
						return new Hop(tx, ty, tz, 0, way + (r > 0 ? ", " + r + " off the goal" : ""), tried);
					}
				}
			}
		}
		final int[] lengths = dist > HOP ? new int[]
		{
			HOP,
			1800,
			1200,
			700,
			350
		} : new int[]
		{
			Math.min((int) dist, 1200),
			Math.min((int) dist, 600),
			Math.min((int) dist, 300)
		};
		final boolean far = dist > 1500;
		for (int i = 0; i < DETOURS.length; i++)
		{
			final int offset = DETOURS[i] * (failures > 0 ? side : 1);
			if ((Math.abs(offset) > 75) && (failures == 0) && !far)
			{
				break; // Short ways: a wide detour only after the first failure.
			}
			for (int len : lengths)
			{
				if (len < 150)
				{
					continue;
				}
				final double a = base + Math.toRadians(offset);
				final int tx = px + (int) (Math.cos(a) * len);
				final int ty = py + (int) (Math.sin(a) * len);
				if (Math.hypot(gx - tx, gy - ty) > (dist + (failures > 0 ? DETOUR_LOSS : (Math.abs(offset) > 75 ? 200 : -50))))
				{
					continue; // Not getting closer (wide detours may lose a little ground).
				}
				if (far && isTabu(tabu, tx, ty))
				{
					continue;
				}
				final int tz = geo.hasGeo(tx, ty) ? geo.getHeight(tx, ty, pz) : pz;
				tried++;
				final String way = reach(px, py, pz, tx, ty, tz, instanceId);
				if (way != null)
				{
					return new Hop(tx, ty, tz, offset, way, tried);
				}
			}
		}
		return new Hop(px, py, pz, 0, null, tried);
	}
	
	/** ADR-0117 (owner quiz 25.12): no step away / flee point closer to the edge of the world than this. */
	static final int EDGE_STEP = 2000;
	/** ADR-0117: a bot closer to the edge than this (or beyond it) is taken to the nearest town (AiBot). */
	static final int EDGE_RESCUE = 1500;

	/** ADR-0117 (pure): how far (x, y) is from the edge of the world, negative - beyond it. */
	static int edgeDistance(int x, int y)
	{
		return Math.min(Math.min(x - World.WORLD_X_MIN, World.WORLD_X_MAX - x), Math.min(y - World.WORLD_Y_MIN, World.WORLD_Y_MAX - y));
	}

	/**
	 * ADR-0117 (pure): may a step from one point to another be taken - the end is {@value #EDGE_STEP} clear of the edge, or (a bot already
	 * in that strip) no closer to the edge than the start. The flat tiles at the edge are walkable for the geodata (25.12: Ulanor stepped
	 * back to X -131076 and the core threw on every move of his, 43 881 errors).
	 */
	static boolean edgeSafe(int fromX, int fromY, int toX, int toY)
	{
		final int to = edgeDistance(toX, toY);
		return (to >= EDGE_STEP) || (to >= edgeDistance(fromX, fromY));
	}

	/** @return "direct" / "path N nodes" if the point can be walked to, else {@code null} */
	/** Core 06.11 (AiRescue scouting): the walkable height at x, y nearest to {@code z} (z itself without geodata). */
	static int groundZ(int x, int y, int z)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		return geo.hasGeo(x, y) ? geo.getHeight(x, y, z) : z;
	}

	static String reach(int x, int y, int z, int tx, int ty, int tz, int instanceId)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(x, y) || !geo.hasGeo(tx, ty))
		{
			return "no geodata";
		}
		if (walkStraight(geo, x, y, z, tx, ty, tz, instanceId))
		{
			return "direct";
		}
		final List<GeoLocation> path = PathFinding.getInstance().findPath(x, y, z, tx, ty, tz, instanceId, true);
		if ((path == null) || (path.size() < 2))
		{
			return null;
		}
		// Core 06.11b: the core's path search does not know doors; a path through a closed door ends on the door line (frozen).
		// ADR-0059: nor the walls of the map editor.
		final boolean walls = AiWalls.any();
		int px = x;
		int py = y;
		int pz = z;
		for (GeoLocation node : path)
		{
			if (AiPath.doorBetween(px, py, pz, node.getX(), node.getY(), node.getZ(), instanceId) || (walls && AiWalls.crosses(px, py, pz, node.getX(), node.getY(), node.getZ())))
			{
				return null;
			}
			px = node.getX();
			py = node.getY();
			pz = node.getZ();
		}
		return "path " + path.size() + " nodes";
	}

	/**
	 * ADR-0059: straight by the geodata ({@code GeoEngine#canMoveToTarget}) and not through a wall of the map editor ({@link AiWalls}).
	 * Every decision of this file to walk straight to a point asks this, not the core's check alone; without walls - the core's answer.
	 */
	static boolean walkStraight(GeoEngine geo, int x, int y, int z, int tx, int ty, int tz, int instanceId)
	{
		return geo.canMoveToTarget(x, y, z, tx, ty, tz, instanceId) && (!AiWalls.any() || !AiWalls.crosses(x, y, z, tx, ty, tz));
	}

	/**
	 * One-shot check for short orders (walk to a monster, a wander point).
	 * @return {@code true} if the bot can walk from where it stands to the point
	 */
	boolean canReach(int tx, int ty, int tz)
	{
		final Player player = _bot.getPlayer();
		return (player != null) && (reach(player.getX(), player.getY(), player.getZ(), tx, ty, tz, player.getInstanceId()) != null);
	}

	// ---------------------------------------------------------------- 11.12 (walk quiz): corners, lanes, the fan behind a leader, a step aside

	/** Up to this many road points ahead are checked for a straight walk (the points between are skipped). */
	static final int CUT_LOOKAHEAD = 3;
	/** Game units: the part a corner cut skips (bot -> next point -> ... -> the point walked to) at most this long - no big arcs are cut. */
	static final int CUT_MAX_SKIPPED = 1200;
	/** Lane slots of the bots: -2..+2 by the object id, 0 - the road line itself. */
	static final int LANE_SLOTS = 5;
	/** Game units: one lane slot to the side of the road, across the way. */
	static final int LANE_STEP = 130;
	/** Game units: a lane point on the ground higher / lower than the road point by more than this is not taken (a ledge, a bridge). */
	static final int LANE_DZ = 100;
	/**
	 * The fan behind a party leader: {degrees off straight behind his course, game units from him} per member slot (the party's members
	 * in their order, the leader left out). All 200+ from each other and from him, none farther than 400 (within FAN_KEEP), none ahead of him;
	 * the first two 240 away and 218 to the side.
	 */
	static final int[][] FAN =
	{
		{
			65,
			240
		},
		{
			-65,
			240
		},
		{
			35,
			400
		},
		{
			-35,
			400
		},
		{
			0,
			200
		},
		{
			0,
			400
		},
		{
			90,
			400
		},
		{
			-90,
			400
		}
	};
	/** Game units: the leader went this far from where the member's spot was taken - a new spot (his course from that move). */
	static final int FAN_REPOINT = 200;
	/** Game units: the member walks to its spot when farther than its arrive distance plus this (no new walk for a small drift). */
	static final int FAN_SLACK = 200;
	/** Game units: at its spot within this. */
	static final int FAN_ARRIVE = 50;
	/**
	 * Game units: a spot farther than this from the leader is taken again, a member farther than this from him walks - so a member at its spot
	 * is always within AiGoals' ASSIST leash (500) and the ASSIST walk "to the player himself" never starts.
	 */
	static final int FAN_KEEP = 440;
	/** Game units: no straight walk from the leader to the slot (a wall, a ledge) - near him within this instead. */
	static final int FAN_NEAR = 250;
	/** Game units: a fan spot higher / lower than the leader by more than this is not taken. */
	static final int FAN_DZ = 150;
	/** Game units: another player this close to a bot that stopped - it steps aside once. */
	static final int CROWD_RADIUS = 80;
	/** Game units: the step aside, the lengths in the order tried (100-200). */
	static final int[] CROWD_STEPS =
	{
		150,
		100,
		200
	};
	/**
	 * Game units: after a step aside the same goal counts as reached within its arrive distance plus this (no walk back into the crowd) and
	 * with the bot within this of the step's spot.
	 */
	static final int CROWD_KEEP = 250;
	/**
	 * Game units: a goal with an arrive distance under this is an exact one (an item to pick up, a siege post, a fan spot) - no step aside
	 * there: the goal must end on the spot, not 100-200 off it.
	 */
	static final int CROWD_EXACT_ARRIVE = 100;
	/** Milliseconds: the step aside (100-200 long) counts as going on at most this long while the bot moves - then judged by where it stands. */
	static final long CROWD_STEP_MS = 4000;

	/** 11.12: the lane slot of a bot, -2..+2 from its object id (the same on every walk). */
	static int laneSlot(int objectId)
	{
		return Math.floorMod(objectId, LANE_SLOTS) - (LANE_SLOTS / 2);
	}

	/**
	 * 11.12 (walk quiz: "two bots on one road walk two lines"): road point {@code p} moved {@code slot} x {@value #LANE_STEP} across the road
	 * way {@code roadPrev -> next} (+ to the left of it), on the ground there. Kept only if the geodata lets the bot walk straight from
	 * {@code prev} to it and from it to {@code next} (the road's own next point stays reachable); else {@code p} itself. No {@code next} - the
	 * end of the road, never moved.
	 * @param prev {x, y, z} the bot comes from (the previous lane point)
	 * @param roadPrev the previous point of the road itself (the way's direction)
	 * @return {x, y, z}, {@code p} itself when not moved
	 */
	static int[] laneShift(int[] prev, int[] roadPrev, int[] p, int[] next, int slot, int instanceId)
	{
		if ((slot == 0) || (prev == null) || (roadPrev == null) || (next == null))
		{
			return p;
		}
		final double dx = next[0] - roadPrev[0];
		final double dy = next[1] - roadPrev[1];
		final double len = Math.hypot(dx, dy);
		if (len < 1)
		{
			return p;
		}
		final int x = p[0] + (int) Math.round((-dy / len) * slot * LANE_STEP);
		final int y = p[1] + (int) Math.round((dx / len) * slot * LANE_STEP);
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(x, y) || !geo.hasGeo(prev[0], prev[1]) || !geo.hasGeo(next[0], next[1]))
		{
			return p;
		}
		final int z = geo.getHeight(x, y, p[2]);
		if ((Math.abs(z - p[2]) > LANE_DZ) || !walkStraight(geo, prev[0], prev[1], prev[2], x, y, z, instanceId) || !walkStraight(geo, x, y, z, next[0], next[1], next[2], instanceId))
		{
			return p;
		}
		return new int[]
		{
			x,
			y,
			z
		};
	}

	/** 11.12: a whole polyline on lane {@code slot} from {@code start} ({@link #laneShift} point by point, the last point kept). */
	static List<int[]> lanes(List<int[]> pts, int[] start, int slot, int instanceId)
	{
		final List<int[]> out = new ArrayList<>(pts.size());
		int[] prev = start;
		for (int i = 0; i < pts.size(); i++)
		{
			final int[] q = (i + 1) < pts.size() ? laneShift(prev, i == 0 ? start : pts.get(i - 1), pts.get(i), pts.get(i + 1), slot, instanceId) : pts.get(i);
			out.add(q);
			prev = q;
		}
		return out;
	}

	/**
	 * 11.12 (walk quiz: "cut the corners"): how many of the next road points the bot standing at px, py, pz skips - the farthest of
	 * {@code ahead[1..CUT_LOOKAHEAD]} it walks to straight (geodata) while the skipped part (bot -> ahead[0] -> ... -> that point) is at most
	 * {@value #CUT_MAX_SKIPPED} long.
	 * @param ahead the next road points, {@code ahead[0]} - the one the bot walks to now
	 * @return 0 (no cut) .. {@value #CUT_LOOKAHEAD}
	 */
	static int cutAhead(int px, int py, int pz, List<int[]> ahead, int instanceId)
	{
		return cutAhead(px, py, pz, ahead, CUT_LOOKAHEAD, CUT_MAX_SKIPPED, instanceId);
	}

	/**
	 * ADR-0108 (owner quiz 24.12): {@link #cutAhead(int, int, int, List, int)} with the bot's own habit ({@link AiWalkStyle.Habit}).
	 * @param lookahead road points checked ahead at most
	 * @param maxSkipped game units: the skipped part is at most this long
	 */
	static int cutAhead(int px, int py, int pz, List<int[]> ahead, int lookahead, int maxSkipped, int instanceId)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		if ((ahead.size() < 2) || !geo.hasGeo(px, py))
		{
			return 0;
		}
		final int last = Math.min(lookahead, ahead.size() - 1);
		final double[] skipped = new double[last + 1];
		skipped[0] = Math.hypot(ahead.get(0)[0] - px, ahead.get(0)[1] - py);
		for (int k = 1; k <= last; k++)
		{
			skipped[k] = skipped[k - 1] + Math.hypot(ahead.get(k)[0] - ahead.get(k - 1)[0], ahead.get(k)[1] - ahead.get(k - 1)[1]);
		}
		for (int k = last; k >= 1; k--)
		{
			final int[] q = ahead.get(k);
			if ((skipped[k] <= maxSkipped) && geo.hasGeo(q[0], q[1]) && walkStraight(geo, px, py, pz, q[0], q[1], q[2], instanceId))
			{
				return k;
			}
		}
		return 0;
	}

	/** Owner 28.12: the own places around an NPC - this far from it (the talk distance of every caller is 150+), reached within {@value #OWN_ARRIVE}. */
	static final int NPC_SPOT_MIN = 45;
	static final int NPC_SPOT_MAX = 90;
	/** Game units: a bot has reached its own place within this. */
	static final int OWN_ARRIVE = 35;
	/** The review of 29.12 (third look): from this near the bot itself looks whether it walks straight to its own place by an NPC. */
	static final int OWN_LOOK = 600;
	/** Owner 28.12: a walk with an arrive distance from this on stops where it arrived ({@link #settle}). */
	static final int STOP_ARRIVE = 60;
	/** Game units: the own places of one ring lie about this far from each other. */
	static final int OWN_GAP = 30;
	/** How many other places of the ring are tried when the bot's own one is behind a wall. */
	static final int OWN_TRIES = 6;
	/** Owner 28.12: the next place number at every NPC (by its object id): the bots that come one after another get different places. */
	private static final Map<Integer, java.util.concurrent.atomic.AtomicInteger> NPC_PLACES = new ConcurrentHashMap<>();

	/** @return how many own places the ring between {@code min} and {@code max} holds ({@value #OWN_GAP} apart), at least 6 */
	static int ownPlaces(int min, int max)
	{
		return Math.max(6, (int) ((Math.PI * (((double) max * max) - ((double) min * min))) / (OWN_GAP * OWN_GAP)));
	}

	/**
	 * Owner 28.12 (report with a screenshot: "they stand one in another, texture in texture - at the NPCs, at the catacomb teleports"):
	 * {dx, dy} of place number {@code place} around a point many bots walk to. The places fill the ring between {@code min} and
	 * {@code max} evenly (the angle goes by the golden angle, the distance by the root - a sunflower), about {@value #OWN_GAP} apart;
	 * more numbers than places - again from the first. Pure arithmetic: no bot looks at the others, nothing is counted on a tick.
	 */
	static int[] ownOffset(int place, int min, int max)
	{
		final int count = ownPlaces(min, max);
		final int n = Math.floorMod(place, count);
		final double r = Math.sqrt(((double) min * min) + (((((double) max * max) - ((double) min * min)) * (n + 0.5)) / count));
		final double a = n * 2.399963229728653;
		return new int[]
		{
			(int) Math.round(Math.cos(a) * r),
			(int) Math.round(Math.sin(a) * r)
		};
	}

	/**
	 * Owner 28.12: place number {@code place} around the point cx, cy, cz ({@link #ownOffset}), walked to straight from that point
	 * (not behind a wall, a counter, a ledge); it is not - the next {@value #OWN_TRIES} numbers; none - {@code null} (the caller walks
	 * to the point itself, as before). One or a few geodata lines.
	 * @return {x, y, z}, or {@code null}
	 */
	static int[] ownSpot(int cx, int cy, int cz, int place, int min, int max, int instanceId)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(cx, cy))
		{
			return null;
		}
		for (int t = 0; t <= OWN_TRIES; t++)
		{
			final int[] d = ownOffset(place + t, min, max);
			final int x = cx + d[0];
			final int y = cy + d[1];
			if (!geo.hasGeo(x, y))
			{
				continue;
			}
			final int z = geo.getHeight(x, y, cz);
			if ((Math.abs(z - cz) <= FAN_DZ) && walkStraight(geo, cx, cy, cz, x, y, z, instanceId))
			{
				return new int[]
				{
					x,
					y,
					z
				};
			}
		}
		return null;
	}

	/**
	 * Owner 28.12 ("they stand one inside another"): a walk that has arrived ends where the bot is. The order given before leads on to
	 * the goal's very point, and every bot that came to the same goal (a buff seller, a rally point, a leader) ended on that one point;
	 * the step aside ({@link #crowdStep}) never came, for the bot was still moving. Not at an exact goal, not on a walk to act on an NPC,
	 * not in a fight. One call, no search.
	 */
	synchronized void settle(Player player, int arrive)
	{
		if (stopsAtArrival(_acts, arrive) && (player != null) && player.isMoving() && !player.isInCombat() && !player.isMovementDisabled())
		{
			player.stopMove(null);
		}
	}

	/** Owner 28.12: an arrived walk stops on the spot - not a walk to act on an NPC, not to an exact goal (under {@value #STOP_ARRIVE}: an item, a fan spot, an own place). */
	static boolean stopsAtArrival(boolean acts, int arrive)
	{
		return !acts && (arrive >= STOP_ARRIVE);
	}

	/**
	 * Owner 28.12: the walk to a standing player the bot deals with (a buff seller, a customer) - to the bot's own place beside him
	 * ({@link #ownSpot}, the number by the bot's id), within {@code reach} of him; no such place - to him, as before.
	 */
	synchronized Result goBeside(Player target, int reach, String why)
	{
		final Player me = _bot.getPlayer();
		final int max = reach - OWN_ARRIVE - 5;
		final int[] own = (me == null) || (max <= NPC_SPOT_MIN) ? null : ownSpot(target.getX(), target.getY(), target.getZ(), Math.floorMod(me.getObjectId(), ownPlaces(NPC_SPOT_MIN, max)), NPC_SPOT_MIN, max, me.getInstanceId());
		return own == null ? go(target.getX(), target.getY(), target.getZ(), Math.min(reach, 90), why) : go(own[0], own[1], own[2], OWN_ARRIVE, why);
	}

	/** Owner 28.12: the place number of this bot at this NPC - a new one only when the bot turns to another NPC. */
	private int npcPlace(Npc npc)
	{
		if (_placeNpc != npc.getObjectId())
		{
			_placeNpc = npc.getObjectId();
			_place = NPC_PLACES.computeIfAbsent(npc.getObjectId(), k -> new java.util.concurrent.atomic.AtomicInteger()).getAndIncrement();
		}
		return _place;
	}

	/** 11.12: {dx, dy} of fan place {@code slot} for a leader looking along {@code course} (radians, as atan2); more members than places - again from the first. */
	static int[] fanOffset(int slot, double course)
	{
		final int[] f = FAN[Math.floorMod(slot, FAN.length)];
		final double a = course + Math.PI + Math.toRadians(f[0]);
		return new int[]
		{
			(int) Math.round(Math.cos(a) * f[1]),
			(int) Math.round(Math.sin(a) * f[1])
		};
	}

	/**
	 * 11.12: the course the fan is laid along - the leader went {@code dx, dy} ({@value #FAN_REPOINT}+) since the last spot: that way; else
	 * where he faces ({@code heading}, core units 0..65535).
	 * @return radians, as atan2
	 */
	static double fanCourse(int heading, int dx, int dy)
	{
		if (Math.hypot(dx, dy) >= FAN_REPOINT)
		{
			return Math.atan2(dy, dx);
		}
		return ((heading & 0xFFFF) * 2 * Math.PI) / 65536.0;
	}

	/**
	 * 11.12 (walk quiz: "the party in a fan, not in each other"): the spot of member {@code slot} behind a leader at lx, ly, lz: its fan
	 * place; not walked to straight from him (a wall, a ledge) - the same side nearer, then the other side; none - near him.
	 * @return {x, y, z, arrive}
	 */
	static int[] fanPoint(int lx, int ly, int lz, double course, int slot, int instanceId)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		final int[] f = FAN[Math.floorMod(slot, FAN.length)];
		final int[][] tries =
		{
			{
				f[0],
				f[1]
			},
			{
				f[0],
				(f[1] * 3) / 5
			},
			{
				-f[0],
				f[1]
			}
		};
		for (int[] t : tries)
		{
			final double a = course + Math.PI + Math.toRadians(t[0]);
			final int x = lx + (int) Math.round(Math.cos(a) * t[1]);
			final int y = ly + (int) Math.round(Math.sin(a) * t[1]);
			if (!geo.hasGeo(x, y) || !geo.hasGeo(lx, ly))
			{
				continue;
			}
			final int z = geo.getHeight(x, y, lz);
			if ((Math.abs(z - lz) <= FAN_DZ) && walkStraight(geo, lx, ly, lz, x, y, z, instanceId))
			{
				return new int[]
				{
					x,
					y,
					z,
					FAN_ARRIVE
				};
			}
		}
		return new int[]
		{
			lx,
			ly,
			lz,
			FAN_NEAR
		};
	}

	/** 11.12: a new fan spot - none yet, the leader went {@value #FAN_REPOINT}+ from where it was taken, or it is {@value #FAN_KEEP}+ from him. */
	static boolean fanRepoint(boolean has, double leaderMoved, double spotToLeader)
	{
		return !has || (leaderMoved >= FAN_REPOINT) || (spotToLeader > FAN_KEEP);
	}

	/**
	 * 11.12: the member walks to its spot - farther than its arrive distance plus {@value #FAN_SLACK} from it, or {@value #FAN_KEEP}+ from the
	 * leader; at the spot it stands until then (no new order for a small drift - no twitching).
	 */
	static boolean fanWalk(double toSpot, int arrive, double toLeader)
	{
		return (toSpot > (arrive + FAN_SLACK)) || (toLeader > FAN_KEEP);
	}

	/**
	 * 11.12 (walk quiz: "not standing in each other"): where a bot at px, py, pz steps when another player stands within
	 * {@value #CROWD_RADIUS}: away from the nearest one (straight away first, then turning both ways by 45 degrees), {@link #CROWD_STEPS} long,
	 * to a spot walked to straight and {@value #CROWD_RADIUS}+ from everyone.
	 * @param others {x, y, ...} of the other players near
	 * @param seed the bot's object id: the way out when the other one stands on the very same spot
	 * @return {x, y, z}, or {@code null} - nobody too close, or no spot
	 */
	static int[] sideStep(int px, int py, int pz, List<int[]> others, int seed, int instanceId)
	{
		int[] nearest = null;
		double best = CROWD_RADIUS;
		for (int[] o : others)
		{
			final double d = Math.hypot(o[0] - px, o[1] - py);
			if (d < best)
			{
				best = d;
				nearest = o;
			}
		}
		if (nearest == null)
		{
			return null;
		}
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(px, py))
		{
			return null;
		}
		final double away = best < 1 ? (Math.floorMod(seed, 8) * Math.PI) / 4 : Math.atan2(py - nearest[1], px - nearest[0]);
		for (int turn : new int[] { 0, 45, -45, 90, -90, 135, -135, 180 })
		{
			final double a = away + Math.toRadians(turn);
			for (int len : CROWD_STEPS)
			{
				final int x = px + (int) Math.round(Math.cos(a) * len);
				final int y = py + (int) Math.round(Math.sin(a) * len);
				if (!geo.hasGeo(x, y))
				{
					continue;
				}
				final int z = geo.getHeight(x, y, pz);
				if (!walkStraight(geo, px, py, pz, x, y, z, instanceId))
				{
					continue;
				}
				boolean free = true;
				for (int[] o : others)
				{
					if (Math.hypot(o[0] - x, o[1] - y) < CROWD_RADIUS)
					{
						free = false;
						break;
					}
				}
				if (free)
				{
					return new int[]
					{
						x,
						y,
						z
					};
				}
			}
		}
		return null;
	}

	/**
	 * 11.12: the bot stopped at its goal and another player stands within {@value #CROWD_RADIUS} - one step aside ({@link #sideStep}), once
	 * per goal ({@link #_crowdGoal}: the same goal then counts as reached near the step's spot, {@link #crowdStepState}). Not at an NPC (the
	 * talk distance), not at an exact goal ({@link #stepsAsideAt}), not in a fight, not while moving, casting or sitting.
	 * @return {@code true} - a step was ordered (the goal is MOVING until it ends)
	 */
	private boolean crowdStep(Player player, int x, int y, int arrive)
	{
		if (!mayStepAside(_npc != null, _acts, arrive) || player.isMoving() || player.isInCombat() || player.isAttackingNow() || player.isCastingNow() || player.isSitting() || player.isMovementDisabled())
		{
			return false;
		}
		if ((_crowdGoal != null) && (Math.hypot(x - _crowdGoal[0], y - _crowdGoal[1]) <= SAME_GOAL))
		{
			return false;
		}
		final List<int[]> others = new ArrayList<>();
		for (Player o : World.getVisibleObjectsInRange(player, Player.class, CROWD_RADIUS))
		{
			if (o != player)
			{
				others.add(point(o));
			}
		}
		if (others.isEmpty())
		{
			return false;
		}
		_crowdGoal = new int[]
		{
			x,
			y
		};
		final int[] to = sideStep(player.getX(), player.getY(), player.getZ(), others, player.getObjectId(), player.getInstanceId());
		_crowdTo = to;
		if (to == null)
		{
			return false;
		}
		_crowdAt = System.currentTimeMillis();
		order(player, to[0], to[1], to[2], "a step aside - " + others.size() + " player(s) on this spot");
		return true;
	}

	/**
	 * 11.12 (review): a goal reached within less than {@value #CROWD_EXACT_ARRIVE} (an item to pick up, a siege post, a fan spot) is an exact
	 * one - no step aside there (it would end the goal off the very spot).
	 */
	static boolean stepsAsideAt(int arrive)
	{
		return arrive >= CROWD_EXACT_ARRIVE;
	}

	/**
	 * User quiz 25.12: may the bot step out of a crowd at its goal - not at an NPC, not on a walk whose caller acts on the NPC there
	 * ({@link #goAct}), not at an exact goal.
	 */
	static boolean mayStepAside(boolean atNpc, boolean acts, int arrive)
	{
		return !atNpc && !acts && stepsAsideAt(arrive);
	}

	/**
	 * 11.12 (review): the step aside at the goal, one tick later.
	 * @param moving the bot is moving
	 * @param toStep how far the bot is from the step's spot
	 * @param sinceMs since the step was ordered
	 * @return {@link Result#MOVING} - it goes on (moving, under {@value #CROWD_STEP_MS} ms); {@link Result#ARRIVED} - it ended within
	 *         {@value #CROWD_KEEP} of its spot (the goal is reached); {@code null} - the bot is off the spot (pushed, walked elsewhere): the goal is
	 *         walked to as usual
	 */
	static Result crowdStepState(boolean moving, double toStep, long sinceMs)
	{
		if (moving && (sinceMs < CROWD_STEP_MS))
		{
			return Result.MOVING;
		}
		return toStep <= CROWD_KEEP ? Result.ARRIVED : null;
	}

	// ---------------------------------------------------------------- ADR-0108 (owner quiz 24.12): the own gait (the rules - AiWalkStyle)

	/** Game units: a goal this close to where another player stands is that player (one geodata cell). */
	private static final int LIVE_GOAL_NEAR = 16;
	/** Milliseconds: the same goal wanted again within this is the same trip (a fight on the way, a chat command). */
	private static final long TRIP_KEEP_MS = 60_000;
	/** Game units: a longer way between two calls is a teleport, not a walk. */
	private static final int WALK_JUMP = 2500;
	/** Game units: no stop this close to the arrive distance of the goal. */
	private static final int STOP_GOAL_CLEAR = 200;
	/** Game units: in the field the bot stops only on a road with this much of the way left. */
	private static final int FIELD_STOP_LEFT = 1500;
	/** Game units: and only this much farther from an aggressive monster than its circle. */
	private static final int FIELD_STOP_CLEAR = 300;
	/** Milliseconds: no stop while the walk has had no progress for this long (it looks for its way). */
	private static final long STOP_PROGRESS_MS = 8000;
	/** Game units: a spot beside an NPC higher / lower than him by more than this is not taken. */
	private static final int APPROACH_DZ = 50;

	/** ADR-0108: another player stands at x, y - the walk goes to him (asked once per goal). */
	private static boolean playerAt(Player me, int x, int y)
	{
		for (Player p : World.getPlayers())
		{
			if ((p != null) && (p != me) && (Math.abs(p.getX() - x) <= LIVE_GOAL_NEAR) && (Math.abs(p.getY() - y) <= LIVE_GOAL_NEAR))
			{
				return true;
			}
		}
		return false;
	}

	/** ADR-0108: the seeds of the bot and of this trip (kept while the goal is the same), the last fight. */
	private void noteTrip(Player player, int x, int y, long now)
	{
		if (_walker == 0)
		{
			_walker = AiWalkStyle.walker(player.getObjectId());
		}
		if ((_trip == 0) || (Math.hypot(x - _tripX, y - _tripY) > SAME_GOAL) || ((now - _tripAt) > TRIP_KEEP_MS))
		{
			_trip = AiWalkStyle.trip(x, y, now);
			_stopNo = 0;
			_dashNo = 0;
		}
		_tripX = x;
		_tripY = y;
		_tripAt = now;
		if (player.isInCombat())
		{
			_fightAt = now;
		}
	}

	/** ADR-0108: the index of the road point where the goal road of this goal begins (its anchor), -1 - no such point. */
	private int anchorPoint(List<int[]> pts)
	{
		final List<AiGoalRoads.Road> roads = AiGoalRoads.roads(_gx, _gy, _gz);
		if (roads.isEmpty())
		{
			return -1;
		}
		for (int i = pts.size() - 1; i >= 0; i--)
		{
			final int[] p = pts.get(i);
			for (AiGoalRoads.Road r : roads)
			{
				if ((r.from()[0] == p[0]) && (r.from()[1] == p[1]))
				{
					return i;
				}
			}
		}
		return -1;
	}

	/** ADR-0108: road point {@code i} (never the last one) on the bot's own line - to the side of the road and along it ({@link #styleShift}). */
	private int[] ownPoint(int[] prev, int[] roadPrev, int i, int instanceId)
	{
		final List<int[]> pts = _route.pts();
		final int[] p = pts.get(i);
		final int[] next = pts.get(i + 1);
		final double across = AiWalkStyle.across(_walker, _trip, _routeLeft[0] - _routeLeft[i]);
		final double along = AiWalkStyle.along(_walker, _trip, i, Math.hypot(p[0] - roadPrev[0], p[1] - roadPrev[1]), Math.hypot(next[0] - p[0], next[1] - p[1]));
		return styleShift(prev, roadPrev, p, next, across, along, instanceId);
	}

	/**
	 * ADR-0108 (owner quiz 24.12: "the spread on the roads"): road point {@code p} moved {@code across} the way {@code roadPrev -> next} (+ to
	 * the left of it) and {@code along} it (+ forward), on the ground there. Checked like {@link #laneShift}: straight from {@code prev} to it
	 * and from it to {@code next}, the height within {@value #LANE_DZ}. Not walked to - half of the shift, then {@code p} itself; at most 3
	 * geodata walks per point (the lane has 2): when the way on from the full shift is closed, half of it is not tried.
	 * @return {x, y, z}, {@code p} itself when not moved
	 */
	static int[] styleShift(int[] prev, int[] roadPrev, int[] p, int[] next, double across, double along, int instanceId)
	{
		if ((prev == null) || (roadPrev == null) || (next == null))
		{
			return p;
		}
		final double dx = next[0] - roadPrev[0];
		final double dy = next[1] - roadPrev[1];
		final double len = Math.hypot(dx, dy);
		final GeoEngine geo = GeoEngine.getInstance();
		if ((len < 1) || !geo.hasGeo(prev[0], prev[1]) || !geo.hasGeo(next[0], next[1]))
		{
			return p;
		}
		for (int part = 1; part <= 2; part++)
		{
			final int x = p[0] + (int) Math.round(((-dy * across) + (dx * along)) / len / part);
			final int y = p[1] + (int) Math.round(((dx * across) + (dy * along)) / len / part);
			if ((x == p[0]) && (y == p[1]))
			{
				return p;
			}
			if (!geo.hasGeo(x, y))
			{
				continue;
			}
			final int z = geo.getHeight(x, y, p[2]);
			if ((Math.abs(z - p[2]) > LANE_DZ) || !walkStraight(geo, prev[0], prev[1], prev[2], x, y, z, instanceId))
			{
				continue;
			}
			return walkStraight(geo, x, y, z, next[0], next[1], next[2], instanceId) ? new int[]
			{
				x,
				y,
				z
			} : p;
		}
		return p;
	}

	/**
	 * ADR-0108 (owner quiz 24.12: "in a fight there are no stops"): the bot walks on its own business and is in no hurry - no fight now or in the
	 * last {@link AiWalkStyle#AFTER_FIGHT_MS} ms, no red name and no flag, nobody followed (another player or a moving creature as the goal,
	 * ASSIST, a party led by somebody else), no exact goal, no sweep, escape, raid, siege, feud, clan duty, festival, meeting, buff deal or pull.
	 */
	private boolean unhurried(Player player, long now)
	{
		if (AiDungeonLab.is(player.getName()) || _liveGoal || !stepsAsideAt(_arrive) || player.isInCombat() || ((now - _fightAt) < AiWalkStyle.AFTER_FIGHT_MS) || (player.getKarma() > 0) || (player.getPvpFlag() != 0))
		{
			return false;
		}
		if (player.isCastingNow() || player.isAttackingNow() || player.isAutoPlaying() || player.isSitting() || player.isMovementDisabled() || player.isInsideZone(org.l2jmobius.gameserver.entity.zone.ZoneId.WATER) || player.isInOlympiadMode() || player.isOnEvent())
		{
			return false;
		}
		final org.l2jmobius.gameserver.entity.groups.Party party = player.getParty(); // Once: the party may break up meanwhile (another thread).
		if (((party != null) && (party.getLeader() != player)) || (_bot.getGoals().getMode() == AiGoals.Mode.ASSIST))
		{
			return false;
		}
		if (_bot.isEscaping() || _bot.getHunt().isFleeing() || _bot.getHunt().sweeping() || _bot.getHunt().looting().leads() || _bot.getCombat().isFighting() || _bot.getCombat().isFleeing() || _bot.getBuffs().isDealing())
		{
			return false;
		}
		return (AiMeet.of(_bot) == null) && (AiRival.feudOf(player) == null) && !AiRaid.busy(_bot) && !AiSiege.busy(_bot) && !AiClanDuty.busy(_bot) && !AiFestival.busy(_bot) && !AiPull.active(_bot);
	}

	/**
	 * ADR-0108 (owner quiz 24.12: "a man may stand for a second"): a short stop on the way, by the timetable of the bot's habit
	 * ({@link AiWalkStyle#stopAfter}) - in a town, or on a road in the field with nobody dangerous near. While it lasts the watchdogs (stall,
	 * frozen, bounce, no progress) are moved on: a stand of its own will is not being stuck.
	 * @return {@code true} - the bot stands now, nothing is ordered
	 */
	private boolean stands(Player player, long now, double dist)
	{
		final double step = Math.hypot(player.getX() - _walkX, player.getY() - _walkY);
		_walkX = player.getX();
		_walkY = player.getY();
		if (_pauseUntil > 0)
		{
			final long stood = Math.max(0, now - _pauseSeen);
			_pauseSeen = now;
			_lastProgress += stood;
			_anchorSince += stood;
			_stillX = player.getX();
			_stillY = player.getY();
			_stillSince = now;
			_frozenX = player.getX();
			_frozenY = player.getY();
			_frozenSince = now;
			_frozenLastCall = now;
			if ((now < _pauseUntil) && AiWalkStyle.on() && !player.isMoving() && unhurried(player, now))
			{
				return true;
			}
			_pauseUntil = 0; // Over, or something came up: the walk goes on with this very call.
			_stoppedAt = now;
			return false;
		}
		if (!AiWalkStyle.on())
		{
			return false;
		}
		final boolean town = player.isInsideZone(org.l2jmobius.gameserver.entity.zone.ZoneId.PEACE);
		if ((town != _walkInTown) || (step > WALK_JUMP))
		{
			_walkInTown = town; // The count starts anew: not everybody stops on the very border of the town.
			_walked = 0;
			_stopNo++;
			return false;
		}
		_walked += step;
		if (!player.isMoving() || (_failures > 0) || (_geoTicket != null) || (_retreat != null) || (dist < (_arrive + STOP_GOAL_CLEAR)) || ((now - _lastProgress) > STOP_PROGRESS_MS))
		{
			return false;
		}
		if (!AiWalkStyle.stopDue(_walked, now - _stoppedAt, AiWalkStyle.stopAfter(_walker, _trip, _stopNo, town), town) || !unhurried(player, now) || (!town && !quietRoad(player, dist)))
		{
			return false;
		}
		final int ms = AiWalkStyle.stopMs(_walker, _trip, _stopNo, town);
		if (dbg())
		{
			dbg("MOVE", _why + ": stands for " + ms + " ms at " + AiBot.pos(player) + (town ? " (in a town" : " (on the road") + ", " + (int) _walked + " walked since the last stop)");
		}
		_stopNo++;
		_walked = 0;
		_pauseSeen = now;
		_pauseUntil = now + ms;
		player.stopMove(null);
		player.getAI().setIntentionActive();
		return true;
	}

	/** ADR-0108: a place in the field to stop at - on a road with a long way left, no walk to a fight, no aggressive monster near, nobody after the bot. */
	private boolean quietRoad(Player player, double dist)
	{
		if ((_route == null) || !avoidsAggro() || (remaining(player, dist) < FIELD_STOP_LEFT))
		{
			return false;
		}
		for (int[] d : threats(player))
		{
			if (Math.hypot(d[0] - player.getX(), d[1] - player.getY()) < (d[2] + FIELD_STOP_CLEAR))
			{
				return false;
			}
		}
		for (int[] d : deadlies(player))
		{
			if (Math.hypot(d[0] - player.getX(), d[1] - player.getY()) < (d[2] + FIELD_STOP_CLEAR))
			{
				return false;
			}
		}
		return !_bot.isUnderAttack();
	}

	/**
	 * ADR-0108 (owner quiz 24.12: "short clicks instead of one straight line"): in a town a long straight leg to x, y, z may be walked in 2-3
	 * dashes, each ending a little to the side ({@link AiWalkStyle#dashes}). The leg is known by its end: ordered again from the end of a dash, it goes on.
	 * @return {x, y, z} of the next dash, walked to and from straight; {@code null} - the leg is walked in one go
	 */
	private int[] dash(Player player, int x, int y, int z)
	{
		if (!AiWalkStyle.on() || (_failures > 0) || !player.isInsideZone(org.l2jmobius.gameserver.entity.zone.ZoneId.PEACE))
		{
			return null;
		}
		final double dx = x - player.getX();
		final double dy = y - player.getY();
		final double len = Math.hypot(dx, dy);
		if ((x != _dashX) || (y != _dashY))
		{
			_dashX = x;
			_dashY = y;
			_dashNo++;
			_dashLeft = AiWalkStyle.dashes(_walker, _trip, _dashNo, len) - 1;
		}
		if ((_dashLeft <= 0) || (len < AiWalkStyle.DASH_MIN_REST) || !unhurried(player, System.currentTimeMillis()))
		{
			return null;
		}
		final double part = AiWalkStyle.dashPart(_walker, _trip, _dashNo, _dashLeft);
		final double side = AiWalkStyle.dashSide(_walker, _trip, _dashNo, _dashLeft);
		_dashLeft--;
		final int mx = player.getX() + (int) Math.round((dx * part) - ((dy / len) * side));
		final int my = player.getY() + (int) Math.round((dy * part) + ((dx / len) * side));
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(mx, my) || !geo.hasGeo(x, y))
		{
			return null;
		}
		final int level = player.getZ() + (int) Math.round((z - player.getZ()) * part);
		final int mz = geo.getHeight(mx, my, level);
		if ((Math.abs(mz - level) > LANE_DZ) || !walkStraight(geo, player.getX(), player.getY(), player.getZ(), mx, my, mz, player.getInstanceId()) || !walkStraight(geo, mx, my, mz, x, y, z, player.getInstanceId()))
		{
			return null;
		}
		return new int[]
		{
			mx,
			my,
			mz
		};
	}

	/**
	 * ADR-0108 (owner quiz 24.12: "comes up to an NPC from different sides, not to one point"): the last hop to an NPC ends on the bot's own
	 * side of him ({@link AiWalkStyle#approachTurn}), inside the arrive distance and with a straight walk from there to him. An NPC is a goal given by
	 * {@link #goNpc}, or in a town any goal with a talk's arrive distance that is no player (gatekeepers are walked to by {@link #go}). Chosen once per
	 * goal; no such spot, no way to it or a failure - the goal itself as before.
	 * @return the hop, or {@code null} - planned as before
	 */
	private Hop besideGoal(Player player, double dist)
	{
		if (!AiWalkStyle.on() || (_failures > 0) || (dist > HOP) || !AiWalkStyle.approaches(_arrive))
		{
			return null;
		}
		if ((_npc == null) && (_liveGoal || !player.isInsideZone(org.l2jmobius.gameserver.entity.zone.ZoneId.PEACE)))
		{
			return null;
		}
		if ((_spot == null) || (_spot[3] != _gx) || (_spot[4] != _gy))
		{
			_spot = goalSide(player);
		}
		if ((_spot[0] == _gx) && (_spot[1] == _gy))
		{
			return null;
		}
		final String way = reach(player.getX(), player.getY(), player.getZ(), _spot[0], _spot[1], _spot[2], player.getInstanceId());
		if (way == null)
		{
			_spot = noSide();
			return null;
		}
		return new Hop(_spot[0], _spot[1], _spot[2], 0, way + ", the own side of the goal", 1);
	}

	/** ADR-0108: the spot of {@link #besideGoal} for the goal, {@link #noSide} when it is not walked straight from there to him. */
	private int[] goalSide(Player player)
	{
		final double a = Math.atan2(player.getY() - _gy, player.getX() - _gx) + AiWalkStyle.approachTurn(_walker, _trip);
		final int far = AiWalkStyle.approachDistance(_walker, _trip, _arrive);
		final int x = _gx + (int) Math.round(Math.cos(a) * far);
		final int y = _gy + (int) Math.round(Math.sin(a) * far);
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(x, y) || !geo.hasGeo(_gx, _gy))
		{
			return noSide();
		}
		final int z = geo.getHeight(x, y, _gz);
		if ((Math.abs(z - _gz) > APPROACH_DZ) || !walkStraight(geo, x, y, z, _gx, _gy, _gz, player.getInstanceId()))
		{
			return noSide();
		}
		return new int[]
		{
			x,
			y,
			z,
			_gx,
			_gy
		};
	}

	/** ADR-0108: "the goal itself" in {@link #_spot}: this goal is walked to as before. */
	private int[] noSide()
	{
		return new int[]
		{
			_gx,
			_gy,
			_gz,
			_gx,
			_gy
		};
	}

	private void addTabu(int x, int y)
	{
		_tabu.addLast(new int[]
		{
			x,
			y
		});
		while (_tabu.size() > TABU_SIZE)
		{
			_tabu.removeFirst();
		}
	}
	
	private static boolean isTabu(Iterable<int[]> tabu, int x, int y)
	{
		for (int[] p : tabu)
		{
			if (Math.hypot(p[0] - x, p[1] - y) < TABU_RADIUS)
			{
				return true;
			}
		}
		return false;
	}
}
