/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Bot hunting: zone by level, the way there (road / gatekeeper), hunting spots, monsters of a fitting level, autoplay.
 * Spoil / sweep, newbie buffs and level-ups are reflexes in AiReflex.
 * Part of the bot body (core calls allowed, like AiBot / AiMove / AiSocial).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.custom.AutoPlayConfig;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.holders.player.AutoPlaySettingsHolder;
import org.l2jmobius.gameserver.entity.actor.holders.player.AutoUseSettingsHolder;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.taskmanagers.AutoPlayTaskManager;
import org.l2jmobius.gameserver.taskmanagers.AutoUseTaskManager;

/**
 * HUNT mode of one bot (called by AiGoals every tick):
 * <ol>
 * <li>keep a hunting zone that fits the level (AiRoutes + kb/hunting_zones.json + kb/routes.json), or the spot set by
 * "hunt here"; zones the bot could not walk to are avoided for {@value #BAD_ZONE_MS} ms;</li>
 * <li>"in the zone" = near one of its spots (where its monsters really spawn, R1), not inside its circle;</li>
 * <li>outside: the cheapest way (AiRoutes.bestWay) - walk the road to the best spot, or walk to a gatekeeper and pay his
 * teleport; level 8-25 bots first take the Newbie Guide's buffs in their village; fight back only if attacked on the way;</li>
 * <li>inside: the bot picks monsters of a fitting level itself ({@value #GREY_LEVELS} levels below to
 * {@value #SEEK_MAX_LEVEL_ABOVE} above, those with a spoil list first; lower ones only when they attack), the built-in
 * autoplay fights and loots; an empty spot sends the bot to the next spot of the zone;</li>
 * <li>spoil like a spoiler (AiReflex, started and stopped with the autoplay): Spoil first on a new target; the sweep queue
 * of spoiled corpses (owner report 11.12) runs with or without the autoplay.</li>
 * </ol>
 */
final class AiHunt
{
	private static final Logger LOGGER = Logger.getLogger(AiHunt.class.getName());
	private static final int TARGET_MODE_MONSTERS = 1; // AutoPlayTaskManager.isTargetModeValid: 1 = monsters (not raids).
	/** AutoPlayTaskManager.isMageCaster(): a player WITHOUT auto action 2 is treated as a mage and never melee-attacks. */
	private static final int AUTO_ATTACK_ACTION = 2;
	private static final int SEEK_IDLE_TICKS = 2; // ~6 s without a target -> go look for monsters.
	private static final int SEEK_RANGE = 4000;
	/** R4-fix2: was 4 - 30.10 log: Ulion Lv20 with a no-grade weapon died 13 times to Lv22-23 quest monsters. */
	private static final int SEEK_MAX_LEVEL_ABOVE = 2;
	/** Monsters this many levels below the bot give almost no exp: not chosen as targets (unless they attack). */
	private static final int GREY_LEVELS = 5;
	private static final int ENGAGE_RANGE = 900;
	private static final long BAD_ZONE_MS = 15 * 60_000;
	/**
	 * ADR-0075 (owner quiz 16.12; the run 16.12: 58 % of the kills 11+ levels below the bot - the core gives no exp for them): the median of
	 * a zone chosen by level is at most this many levels below the bot (a party: below its senior member).
	 */
	static final int ZONE_BELOW_MAX = 8;
	/** ADR-0075 (owner quiz 16.12): the working level at most this many levels below - the window of AiRoutes.fits starts 2 below it. */
	static final int WORK_BELOW_MAX = ZONE_BELOW_MAX - 2;
	/** ADR-0108 (owner quiz 24.12: "by the strength of the pack"): the working level of a party at most this many levels below its senior member ... */
	static final int PARTY_BELOW_MAX = 3;
	/** ... and at most this many above him. */
	static final int PARTY_ABOVE_MAX = 4;
	/** ADR-0108: the median of a party's zone at most this many levels below the senior member (AiRoutes.fits starts 2 below the working level). */
	static final int PARTY_ZONE_BELOW_MAX = PARTY_BELOW_MAX + 2;
	/** ADR-0108: a party with a healer takes a monster this many levels harder (the size of the party is in its strength already). */
	static final int PARTY_HEALER_ABOVE = 1;
	/** ADR-0075 (owner quiz 16.12): a zone that does not fit while nothing has changed is chosen again only after this long, ms. */
	static final long ZONE_KEEP_MS = 10 * 60_000L;
	/** ADR-0075 (owner quiz 16.12): this long of hunting in a zone by level without any exp, ms - the zone is given up. */
	static final long NO_EXP_MS = 8 * 60_000L;
	/** ADR-0075 (owner quiz 16.12): a zone without exp is not chosen for this long, ms. */
	static final long NO_EXP_AVOID_MS = 2 * 60 * 60_000L;
	/** ADR-0075 (owner quiz 16.12): a longer gap between two hunting ticks (a rest, a trip, the road, a death) is not hunting time, ms. */
	static final long NO_EXP_GAP_MS = 10_000;
	/** Next to the gatekeeper (talk distance) and how far to look for him around his town node. */
	/** After a failed gatekeeper attempt (no way to him, could not pay) the bot walks for this long. */
	private static final long NO_GK_MS = 10 * 60_000;
	/** The core can report one death twice (seen in debug.log): deaths closer than this count once. */
	private static final long SAME_DEATH_MS = 3000;
	/** A spoilable monster counts as this much closer when choosing targets. */
	private static final int SPOIL_TARGET_BONUS = 400;
	/** R3: a monster the current quest needs counts this much closer, and may be this many levels higher than usual. */
	private static final int QUEST_TARGET_BONUS = 2500;
	private static final int QUEST_LEVEL_ABOVE = 1;
	/** 14.12 (owner quiz 14.12, AiFarm): a monster of the farm session counts this much closer (less than a quest monster). */
	private static final int FARM_TARGET_BONUS = 1500;
	/**
	 * Inside a zone but no monster to hunt for this long = the zone is empty for this bot (all far below a cliff, behind
	 * town walls...): it is avoided like an unreachable one. 29.10 log: Valar / Serra stood 11 min in Orc Town, "inside"
	 * the 6553-radius zone #21 whose monsters were unreachable.
	 */
	private static final long EMPTY_ZONE_MS = 90_000;
	/** Ticks the core reports "moving" while the bot stands still before the move order is dropped (Zarard: 14 min). */
	private static final int FROZEN_TICKS = 3;
	// Core 07.12b (user quiz 07.12): the field rest of the mystics for MP - AiMana (REST_AT 0.15, stand at a random 0.50-0.70); was
	// REST_BELOW_MP 0.25 / REST_UNTIL_MP 0.7 here (R4-fix2: 0.12 before that).
	/** R4-fix P3: rest like a player - before the road and after a revive up to 80% HP (MP for casters), in the field below 40% HP. */
	private static final double ROAD_REST_UNTIL = 0.8;
	private static final double FIELD_REST_BELOW_HP = 0.55; // R4-fix2: was 0.4 - the next monster at 40% HP killed the bot.
	/** The lesson "rest more" (AiPersona lever "rest") raises both thresholds. */
	private static final double LESSON_REST_UNTIL = 0.9;
	private static final double LESSON_FIELD_REST_BELOW_HP = 0.7;
	/** Core 17.11 (user quiz): a party without a healer - aggressive zones count this many levels worse, above this share re-chosen. */
	private static final double NO_HEALER_AGGRO_LEVELS = 6;
	private static final double NO_HEALER_MAX_AGGRO = 0.5;
	private final Set<Integer> _noHealerZoneTried = java.util.concurrent.ConcurrentHashMap.newKeySet();
	/** Core 17.11: a bot leader waits for its members within this range (a resting member sits next to it). */
	private static final int PARTY_WAIT_RANGE = 1500;
	/** Core 17.11: a leader waiting for its party gives up after this long (a member that does not regen - bugged, poisoned). */
	private static final long PARTY_WAIT_MS = 3 * 60_000L;
	/** R4-fix P3: a monster with this many others around it (within {@value #CROWD_RANGE}) counts as {@value #CROWD_PENALTY} farther. */
	private static final int CROWD_RANGE = 350;
	private static final int CROWD_PENALTY = 900;
	/** R4-fix P3: loot of own kills and on the road within this range is picked up (the autoplay only takes 200). */
	private static final int LOOT_RANGE = 500;
	/** Owner 12.12 (quiz 12.12): a kill farther than this from the bot (the autoplay's own pick-up range) opens the far-loot window. */
	private static final int FAR_LOOT_FROM = 200;
	/** Owner 12.12 (quiz 12.12): the far-loot window - the autoplay takes no new target while the bot collects the drop of a far kill. */
	private static final long FAR_LOOT_MS = 15_000;
	/** R4-fix (lesson "do not go there"): the zone is avoided this long. */
	private static final long LESSON_AVOID_MS = 3 * 60 * 60_000L;
	/**
	 * R4-fix2 (30.10 second run: 119 deaths of 19 bots in 40 min): a bot about to die runs away like a player - below
	 * {@value #PANIC_HP} of HP with a monster on it, or below {@value #PANIC_HP_PACK} with {@value #PANIC_PACK}+ monsters on it.
	 */
	private static final double PANIC_HP = 0.3;
	private static final double PANIC_HP_PACK = 0.5; // Ulion: 42% with two monsters on him, dead 3 s later (one hunt tick).
	private static final int PANIC_PACK = 2;
	/** R4-fix2b (user): run first, until the monsters give up ({@value #FLEE_MS} ms at most), then Scroll of Escape or /unstuck. */
	private static final long FLEE_MS = 15_000;
	private static final int FLEE_DISTANCE = 1800;
	/** Still chased and this low - no more running: escape at once. */
	private static final double FLEE_CRITICAL_HP = 0.12;
	/** Monsters that target the bot this close count as chasing / attacking it (a pack running after it on the road). */
	static final int CHASE_RANGE = 1200;
	/** R4-fix2: deaths (and escapes) of the bot anywhere within this window (for "часто умираю" in the chat state). */
	private static final long CAREFUL_WINDOW_MS = 20 * 60_000;
	/** R4-fix2b: AiCoach marks: died without potions/shots, undergeared - for this long a town trip about it is urgent. */
	private static final long SUPPLY_DEATH_MS = 30 * 60_000;
	/** R4-fix2b: pull one at a time - no monster with another aggressive one this close (unless it already fights the bot). */
	private static final int PULL_ONE_RANGE = 600;
	/** R4-fix2: a quest place farther than this, with no affordable gatekeeper, is not walked to (Belvin swam 90 000 under the elven town). */
	private static final int FAR_QUEST_WALK = 25_000;

	private final AiBot _bot;
	private final AiReflex _reflex;
	private volatile AiData.Zone _zone; // Chosen by AiBrain for the current level.
	private volatile AiData.Zone _manualZone; // Set by "hunt here" / recall / no reachable zone.
	/** Core 17.11c: revenge - the place of the lost fight is the hunting place until then (0: none). */
	private volatile long _revengeUntil;
	/** Owner 12.12: the corpse of a far ranged kill whose drop the bot walks to pick up ({@code null}: none). */
	private volatile int[] _lootSpot;
	/** Owner 12.12: the far-loot window closes at this time ({@link #FAR_LOOT_MS}). */
	private volatile long _lootUntil;
	private volatile boolean _manualByPlayer; // The manual spot was asked for by a player (kept even when empty, the bot says so).
	private long _lastPrey; // Last time a fitting monster was seen / fought in the current zone.
	private boolean _emptyReported;
	private int _frozenTicks;
	private int _frozenX;
	private int _frozenY;
	private boolean _resting;
	private boolean _roadRest; // The current rest is the one before the road (up to 80% HP/MP).
	private final Map<Integer, Long> _badZones = new ConcurrentHashMap<>();
	private int _blockedZones;
	private int _idleTicks;
	private int[] _spot; // Spot of the current zone the bot walks to / hunts at.
	private final Set<Integer> _failedSpots = new HashSet<>(); // Spot indexes of the current zone: unreachable or empty.
	/** ADR-0120: nothing near and no way to wander - the bot walks on to the middle of this spot of {@link #_toSpotZone}. */
	private int[] _toSpot;
	private AiData.Zone _toSpotZone;
	private static final int SPOT_CENTER = 300;

	private boolean _inZone;
	/** ADR-0075 (owner quiz 16.12): the working level, the zone floor and the time of the last choice of {@link #_zone}. */
	private int _chosenWork;
	private int _chosenFloor;
	private long _chosenAt;
	/** ADR-0116: when melee fighters in a zone of x1 monsters last looked for a place with x2-x4 ones. */
	private long _fatAskedAt;
	/** User 25.12: the last choice made because a party for a popular place was gathered. */
	private long _gatheredAt;
	/** ADR-0075 (owner quiz 16.12): the hunting time without exp in the zone by level. */
	private final NoExp _noExp = new NoExp();
	// R3 quests (AiQuest): a hunting place of quest monsters, or only a place to travel to (an NPC far away).
	private volatile AiData.Zone _questZone;
	private volatile Set<Integer> _questMobs = Set.of();
	private volatile boolean _questTravelOnly;
	private volatile boolean _questBlocked; // The quest place cannot be reached / has nothing to hunt.
	// 14.12 (owner quiz 14.12): the farm session of AiFarm - its place and monsters, set directly like the quest place (not a zone bonus).
	private volatile AiData.Zone _farmZone;
	private volatile Set<Integer> _farmMobs = Set.of();
	/** 14.12: the last search for a farm monster instead of the autoplay's other target (at most every {@value #BETTER_RETRY_MS} ms). */
	private long _farmTriedAt;
	private long _lastDeath;
	private long _noGkUntil;
	/** R5-W: the journey line in the debug log at most every 30 s. */
	private long _journeyLogged;
	/** R4-fix2: times of the recent deaths and panic escapes (any place). */
	private final java.util.ArrayDeque<Long> _recentDeaths = new java.util.ArrayDeque<>();
	/** R4-fix2: AiCoach gave the quest place up after repeated deaths - the quest engine drops the quest. */
	private volatile boolean _questDeadly;
	/** R4-fix2b: running away from monsters (until then), the point it runs to. */
	private volatile long _fleeUntil;
	private long _questWaitLogged;
	private int[] _fleeTo;
	/** R4-fix2b: fixes set by AiCoach after an analysed death (until these times). */
	private volatile long _pullOneUntil;
	private volatile long _levelCapUntil;
	private volatile long _retreatUntil;
	private volatile long _supplyDeathAt;
	private volatile long _gearDeathAt;
	/** R4-fix2: why the quest place is blocked (for the quest engine's words and the bot's "need help"). */
	private volatile String _questBlockReason = "";
	/** R4-fix3: the gatekeeper fee that would take the bot to the blocked quest place (0 = none / unknown). */
	private volatile int _questBlockFee;
	/** R4-fix3: the quest place was not found once - the bot tries again from the nearest town (until then) before asking for help. */
	private volatile long _viaTownUntil;
	private int _questRetries;
	private boolean _viaTownUnstuck;
	private static final long VIA_TOWN_MS = 8 * 60_000L;
	/**
	 * N1 (31.10 night log: 9 of 19 bots ended the night on an empty "fallback" spot): no zone has a way from where the bot stands
	 * (a hole in the road graph - the south of Gludio, west Giran, outside Gludin) - it walks to the nearest town (Scroll of Escape
	 * if far, /unstuck if there is no way) and chooses again from there, where the roads are. Until then, or 0.
	 */
	private volatile long _townReplanUntil;
	private boolean _townReplanUnstuck;
	/** Core 07.12b: this re-plan has already taken the bot away by a Scroll of Escape / unstuck - no second one, the rest is on foot. */
	private boolean _townReplanEscaped;
	/** Core 07.12b: where the re-plan's escape was started, {x, y}; null - not started yet. */
	private int[] _townReplanFrom;
	private String _townReplanWhy = "";
	private static final long TOWN_REPLAN_MS = 10 * 60_000L;
	/** N1: a fallback spot (not a player's "hunt here") is kept at most this long, then the bot re-plans from town. */
	private long _fallbackSince;
	private static final long FALLBACK_MAX_MS = 8 * 60_000L;
	/** N1: within this of a town's gatekeeper the bot is "in town" (the zone choice from here sees the roads). */
	private static final int TOWN_NEAR = 2500;

	AiHunt(AiBot bot)
	{
		_bot = bot;
		_reflex = new AiReflex(bot);
		_loot = new AiLoot(bot);
	}

	/** ADR-0129 (user quiz 25.12): the drop and the next monster without waiting for a tick. */
	private final AiLoot _loot;
	/** The zone of the last hunt tick ({@link #seekNow}). */
	private volatile AiData.Zone _huntZone;
	/** The words of the walk to a chosen monster (AiMove.pump leads this one with the autoplay on). */
	static final String TO_MOB = "идёт к мобу ";

	AiLoot looting()
	{
		return _loot;
	}

	/**
	 * ADR-0129: the nearest monster the bot may take now, as the core's autoplay chooses it, with the bot's own refusals; the geodata only for
	 * the two nearest. {@code null} - none (the wider search is {@link #seekNow}).
	 */
	Monster nearestFree(Player me, int range)
	{
		final AiData.Zone zone = _huntZone;
		final Set<Integer> questMobs = (zone != null) && (zone == _questZone) ? _questMobs : Set.of();
		final Set<Integer> farmMobs = (zone != null) && (zone == _farmZone) ? _farmMobs : Set.of();
		final boolean any = me.isInParty() || (questMobs.isEmpty() && farmMobs.isEmpty()); // Alone on a quest / a farm: its monsters, not the nearest.
		Monster blocked = null; // Behind a wall: the next nearest one.
		for (int i = 0; i < 2; i++)
		{
			final Monster not = blocked;
			final Monster m = World.getNearestVisibleObjectInRange(me, Monster.class, range, o -> (o != not) && (any || questMobs.contains(o.getId()) || farmMobs.contains(o.getId())) && !o.isAlikeDead() && !o.isRaid() && !o.isRaidMinion() && o.isTargetable() && (Math.abs(o.getZ() - me.getZ()) < 800) && !_pickIgnore.containsKey(o.getObjectId()) && ((AiBot.victimOf(o) == null) || AiBot.onMe(o, me)) && o.isAutoAttackable(me) && !o.isInsideZone(ZoneId.PEACE) && !tooStrong(me, o) && !killedMe(me, o) && (pickAccess(o, me) == AiHuntPick.Access.OPEN));
			if (m == null)
			{
				return null;
			}
			final GeoEngine geo = GeoEngine.getInstance();
			if (geo.canSeeTarget(me, m) && geo.canMoveToTarget(me.getX(), me.getY(), me.getZ(), m.getX(), m.getY(), m.getZ(), me.getInstanceId()))
			{
				return m;
			}
			blocked = m;
		}
		return null;
	}

	/**
	 * ADR-0129: the target at once instead of at the autoplay's next check - through the same choice ({@link #autoPlayTarget}), so the rules of
	 * the party, the pairs, the pet and the claims stay the only ones.
	 * @return {@code true} - the bot has a live target now
	 */
	boolean give(Player me, Monster m)
	{
		if (me.isDead() || me.isSitting() || !me.isAutoPlaying())
		{
			return false;
		}
		final Creature chosen = autoPlayTarget(me, m);
		if ((chosen == null) || chosen.isAlikeDead() || !chosen.isMonster())
		{
			return false;
		}
		if (me.getTarget() != chosen)
		{
			me.setTarget(chosen);
			if (me.getAutoUseSettings().getAutoActions().contains(2) && !me.isDisabled())
			{
				me.getAI().setIntentionAttack(chosen); // The hand (action 2); a mystic without it casts by the core's auto use.
			}
		}
		return true;
	}

	/** ADR-0129: the drop is done - the next monster: the nearest free one, else the hunt's own search at once. */
	void takeNext(Player me)
	{
		if (!AiLoot.on() || me.isDead() || me.isSitting() || !me.isAutoPlaying() || ((me.getTarget() instanceof Creature c) && !c.isAlikeDead()))
		{
			return;
		}
		if (!me.isInParty() && partyTired(me))
		{
			_bot.getGoals().seekSoon(); // The rest first, before the autoplay takes the next one.
			return;
		}
		final org.l2jmobius.gameserver.entity.groups.Party party = me.getParty(); // Once: the party may break up meanwhile.
		if (give(me, (party != null) && (party.getLeader() != me) ? null : nearestFree(me, AutoPlayConfig.AUTO_PLAY_LONG_RANGE)))
		{
			return;
		}
		if (party == null)
		{
			_bot.getGoals().seekSoon();
		}
	}

	/** ADR-0129: the search of {@link #hunt} without waiting for its tick; under the monitor of the goals (AiGoals.seekSoon). */
	void seekNow(Player me)
	{
		final long now = System.currentTimeMillis();
		if (((now - _huntAt) > HUNT_FRESH_MS) || ((now < _seekAfter) && !partyTired(me)) || !humanPick(me) || (_pick != null) || (me.getTarget() != null) || _reflex.sweeping() || _loot.leads() || me.isSitting() || _bot.isUnderAttack())
		{
			return;
		}
		if (partyTired(me))
		{
			rest(me, false);
			return;
		}
		_seekNow = false;
		_pickHolder = null;
		final Monster monster = findTarget(me, _huntZone, SEEK_RANGE);
		if (_pickHolder != null)
		{
			_pickHolder = null;
			_seekNow = true;
			return; // Somebody else's monster: whether to quarrel over it is decided in one place, the hunt tick (ADR-0108).
		}
		_seekAfter = monster == null ? now + SEEK_RETRY_MS : 0;
		if (monster != null)
		{
			_lastPrey = now;
			engage(me, monster);
		}
	}

	/** ADR-0129: the walk ordered by {@link #engage} still goes to this monster. */
	boolean walksTo(Monster m)
	{
		final Pick pick = _pick;
		return (_engageId == m.getObjectId()) && ((pick == null) || (pick.mob() == m));
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String category, String message)
	{
		AiDebugLog.log(_bot.getName(), category, message);
	}

	AiData.Zone currentZone()
	{
		return _manualZone != null ? _manualZone : _questZone != null ? _questZone : _farmZone != null ? _farmZone : _zone;
	}

	/** ADR-0109: no gatekeeper takes the bot now: a red name (AltKarmaPlayerCanUseGK = False) or a teleporter it failed to use lately. */
	private boolean walksOnly(Player player)
	{
		return (player.getKarma() > 0) || (System.currentTimeMillis() < _noGkUntil);
	}

	/** ADR-0109: the adena the ways of the hunt are counted with; {@link AiJourney#NO_TELEPORT} - walking only. */
	private long travelAdena(Player player)
	{
		return walksOnly(player) ? AiJourney.NO_TELEPORT : player.getAdena();
	}

	/**
	 * ADR-0109 (user 24.12): the popular places and the fat zones for this bot (with its party, when it leads one) - {@link AiPopular#call}. The
	 * other bots are counted by where their party's leader hunts: a member follows him whatever zone of its own it keeps.
	 */
	private AiPopular.Call popular(Player player)
	{
		return AiPopular.any() ? AiPopular.call(heads(player), hunter(player), currentId()) : AiPopular.Call.NONE;
	}

	/** User 25.12 (Cruma Tower): the place this bot (with its party) gathers a party for, {@code null} - none ({@link AiPopular#gather}). */
	AiPopular.Place gatherPlace(Player player)
	{
		final int level = workLevel(player);
		return AiPopular.gathersAt(level) ? AiPopular.gather(heads(player), hunter(player), currentId(), level) : null;
	}

	private int currentId()
	{
		final AiData.Zone now = currentZone();
		return now == null ? 0 : now.id();
	}

	/** The bot with its party: how many and how many fighters. */
	private static AiPopular.Hunter hunter(Player player)
	{
		final List<Player> with = player.getParty() == null ? List.of(player) : new ArrayList<>(player.getParty().getMembers()); // A copy: a member may leave meanwhile.
		int fighters = 0;
		int blades = 0;
		int shooters = 0;
		for (Player m : with)
		{
			final boolean mystic = AiGroup.isMystic(m);
			fighters += mystic ? 0 : 1;
			blades += !mystic && !AiSocial.hasBow(m) ? 1 : 0;
			shooters += mystic ? (AiPartyMix.unit(m).kind() == AiPartyMix.Kind.NUKER ? 1 : 0) : AiSocial.hasBow(m) ? 1 : 0;
		}
		return new AiPopular.Hunter(Math.max(1, with.size()), fighters, blades, shooters);
	}

	/**
	 * ADR-0116 (user 25.12): the x2-x4 monster near the bot instead of the nearest x1 one the autoplay picked - for melee fighters (alone or the
	 * leader of their party; the members hit his target). Not while the bot looks for monsters of a quest or of a farm session, nor with a red name.
	 */
	private Creature fatFirst(Player me, Creature picked)
	{
		if (!(picked instanceof Monster near) || AiFatMobs.fat(near.getId()) || engaged(me, near) || (me.getKarma() > 0) || (me.isInParty() && (me.getParty().getLeader() != me)) || (_questZone != null) || (_farmZone != null) || !hunter(me).melee())
		{
			return picked;
		}
		final int work = workLevel(me);
		final double nearest = me.calculateDistance2D(near);
		final List<Monster> fat = new ArrayList<>(World.getVisibleObjectsInRange(me, Monster.class, AiFatMobs.TARGET_RANGE, m -> AiFatMobs.fat(m.getId()) && AiFatMobs.wanted(m.getLevel(), work) && !m.isAlikeDead() && !m.isRaid() && !m.isInsideZone(ZoneId.PEACE) && m.isAutoAttackable(me) && freeOrMine(m, me) && AiFatMobs.instead(me.calculateDistance2D(m), nearest)));
		fat.sort(Comparator.comparingDouble(me::calculateDistance2D));
		int checked = 0;
		for (Monster m : fat)
		{
			if (checked++ >= 5)
			{
				break;
			}
			if (GeoEngine.getInstance().canSeeTarget(me, m) && _bot.getMove().canReach(m.getX(), m.getY(), m.getZ()) && (me.isInParty() || (World.getVisibleObjectsInRange(m, Monster.class, CROWD_RANGE, o -> !o.isAlikeDead() && o.isAggressive()).size() < 2)))
			{
				if (dbg())
				{
					dbg("HUNT", "FAT FIRST: " + AiBot.describeObject(me, m) + " instead of " + AiBot.describeObject(me, near));
				}
				return m;
			}
		}
		return picked;
	}

	/** Zone id -> other bots (not its party's) whose party's leader hunts there. */
	private Map<Integer, Integer> heads(Player player)
	{
		final org.l2jmobius.gameserver.entity.groups.Party mine = player.getParty();
		final Map<Integer, Integer> heads = new java.util.HashMap<>();
		final java.util.Collection<AiBot> bots = AiBotManager.getInstance().getBots();
		AiPopular.population(bots.size()); // User 25.12: the numbers of the places follow it; all the bots, not only those in the world - they enter for minutes after a start.
		for (AiBot other : bots)
		{
			final Player op = other == _bot ? null : other.getPlayer();
			final org.l2jmobius.gameserver.entity.groups.Party party = op == null ? null : op.getParty();
			if ((op == null) || ((party != null) && (party == mine)))
			{
				continue;
			}
			final Player leader = party == null ? op : party.getLeader();
			final AiBot leads = (leader == null) || (leader == op) ? other : AiBotManager.getInstance().getBot(leader.getName());
			final AiData.Zone z = leads == null ? null : leads.getHunt().currentZone();
			if (z != null)
			{
				heads.merge(z.id(), 1, Integer::sum);
			}
		}
		return heads;
	}

	/** Core 07.11b: zone id -> other bots hunting there now (party mates hunt together and are not counted), for AiRoutes.chooseZone. */
	private Map<Integer, Integer> crowd(Player player)
	{
		final Map<Integer, Integer> crowd = new java.util.HashMap<>();
		for (AiBot other : AiBotManager.getInstance().getBots())
		{
			final Player op = other == _bot ? null : other.getPlayer();
			if ((op == null) || (player.isInParty() && (op.getParty() == player.getParty())))
			{
				continue;
			}
			final AiData.Zone z = other.getHunt().currentZone();
			if (z != null)
			{
				crowd.merge(z.id(), 1, Integer::sum);
			}
		}
		return crowd;
	}

	/**
	 * R3: the quest engine's place. {@code mobs} = monsters to prefer (quest items / kills); {@code travelOnly} = just get there
	 * (gatekeeper or road, like to a hunting zone) - the engine walks the last steps to its NPC itself. A player's "hunt here"
	 * stays first. {@code null} clears it.
	 */
	void setQuestTarget(AiData.Zone zone, Set<Integer> mobs, boolean travelOnly)
	{
		final AiData.Zone old = _questZone;
		if ((zone == null) && (old == null))
		{
			// N1 (31.10 night log): the quest engine clears the place about once a minute even when there is none. That reset the
			// hunt's spot, failed spots and "in zone" every minute, so an empty fallback spot never timed out (Belvin, Perka: 15 h)
			// and a bot in a pit never gave its zone up (Ulion, Alex: the same 2 spots tried 1 200 times). Nothing to clear here.
			_questMobs = Set.of();
			_questTravelOnly = false;
			return;
		}
		// R4-fix3: the quest engine makes a new Zone object every tick - the same place (id) keeps its spots, failures and retries.
		if ((zone == null) || (old == null) || (zone.id() != old.id()))
		{
			_spot = null;
			_failedSpots.clear();
			_inZone = false;
			_questBlocked = false;
			_questDeadly = false;
			_questBlockReason = "";
			_questBlockFee = 0;
			_questRetries = 0;
			_viaTownUntil = 0;
			if (dbg())
			{
				dbg("QUEST", zone == null ? "quest place cleared" : "quest place " + zone.name() + " (" + zone.spots().length + " spot(s), " + (travelOnly ? "travel only" : "hunt " + mobs) + ")");
			}
		}
		_questZone = zone;
		_questMobs = mobs == null ? Set.of() : mobs;
		_questTravelOnly = travelOnly;
	}

	/**
	 * 14.12 (owner quiz 14.12): the place of AiFarm's session - set directly like the quest place ({@code null} clears it). A new place (by
	 * id) starts its spots anew; no session before and after - nothing is reset.
	 */
	private void setFarmTarget(AiData.Zone zone, Set<Integer> mobs)
	{
		final AiData.Zone old = _farmZone;
		if ((zone == null) && (old == null))
		{
			return;
		}
		if ((zone == null) || (old == null) || (zone.id() != old.id()))
		{
			_spot = null;
			_failedSpots.clear();
			_inZone = false;
		}
		_farmZone = zone;
		_farmMobs = mobs == null ? Set.of() : mobs;
	}

	/**
	 * 14.12 (owner quiz 14.12): asks AiFarm for this tick's farm session (AiFarm starts, keeps and ends it) and sets its place. Free for a
	 * session: no party, no quest place, no manual / dungeon / revenge place, no karma, not a serving companion, not a lab bot.
	 * @return the farm place, or {@code null}
	 */
	private AiData.Zone farmZone(Player player)
	{
		final String name = _bot.getName();
		final AiFarmPack.Place pack = AiFarmPack.place(player, excludedZones()); // ADR-1008: the leader of a pack for an item hunts at its place.
		if (pack != null)
		{
			setFarmTarget(pack.zone(), pack.mobs());
			return _farmZone;
		}
		// ADR-1006 (owner quiz 30.12: a request - "alone or with its own party"): the leader of a party of the bots that holds a request runs
		// its session with the party (the members follow the leader's place); everybody else - no session in a party.
		final boolean ledOrder = player.isInParty() && _bot.getGroup().leadsHunt() && (AiGroup.humanIn(player.getParty()) == null) && AiFarmAsk.holdsOrder(name);
		final boolean inParty = player.isInParty() && !ledOrder;
		final String blocker = farmBlocker(player, name, inParty);
		final long now = System.currentTimeMillis();
		final AiFarm.Target target = AiFarm.tick(new AiFarm.Facts(_bot, player.getLevel(), blocker.isEmpty(), inParty, _reflex.sweeping(), () -> workLevel(player), () -> capLevel(player.getLevel(), new int[0], false) + levelAbove(player) + _bot.getGroup().levelBonus(), () -> AiSpoilRule.canSpoil(player), player.getX(), player.getY(), player.getZ(), travelAdena(player), this::excludedZones, id -> player.getInventory().getInventoryItemCount(id, -1), now, blocker), ledOrder);
		setFarmTarget(target == null ? null : target.zone(), target == null ? null : target.mobs());
		return _farmZone;
	}

	/** The first condition that prevents the bot from starting or continuing a farm session. */
	private String farmBlocker(Player player, String name, boolean inParty)
	{
		if (inParty)
		{
			return "party";
		}
		if (_questZone != null)
		{
			return "quest_zone";
		}
		if (_manualZone != null)
		{
			return "manual_zone";
		}
		if (_dungeonUntil != 0)
		{
			return "dungeon";
		}
		if (_revengeUntil != 0)
		{
			return "revenge";
		}
		if (player.getKarma() != 0)
		{
			return "karma";
		}
		if (AiCompanion.serving(_bot))
		{
			return "serving_companion";
		}
		if (AiCraftLab.isLab(name))
		{
			return "craft_lab";
		}
		return AiQuestLab.is(name) ? "quest_lab" : "";
	}

	/** Extra context on the kill line for monsters at least eleven levels below the bot. */
	String lowLevelKillContext(int npcId)
	{
		final AiData.Zone manual = _manualZone;
		if (manual != null)
		{
			return ", lowLevelContext=manual_zone, zoneId=" + manual.id();
		}
		final AiData.Zone quest = _questZone;
		if (quest != null)
		{
			final boolean questTarget = _questMobs.contains(npcId);
			final String context = _questBlocked ? "quest_wait" : (_questTravelOnly ? "quest_travel" : (questTarget ? "quest_target" : "quest_other_mob"));
			final String activeQuest = _bot.getQuest().panelText();
			return ", lowLevelContext=" + context + ", questTarget=" + questTarget + ", questPlace=" + quest.id() + ", questStep=" + quest.name() + (activeQuest.isEmpty() ? "" : ", activeQuest=" + activeQuest);
		}
		final AiData.Zone farm = _farmZone;
		if (farm != null)
		{
			return ", lowLevelContext=" + (_farmMobs.contains(npcId) ? "farm_target" : "farm_other_mob") + ", farmZone=" + farm.id();
		}
		return ", lowLevelContext=ordinary";
	}

	/** The zones the hunt avoids now: failed lately (bad) and banned for every bot (R4-fix P2) - the zone choice and the farm check. */
	private Set<Integer> excludedZones()
	{
		final Set<Integer> excluded = new HashSet<>();
		final long now = System.currentTimeMillis();
		_badZones.entrySet().removeIf(e -> e.getValue() < now);
		excluded.addAll(_badZones.keySet());
		excluded.addAll(AiLearned.bannedZones()); // R4-fix P2: zones another bot could not reach.
		return excluded;
	}

	/** @return {@code true} if the quest place could not be reached or had nothing to hunt (the engine gives the step up) */
	boolean isQuestBlocked()
	{
		return _questBlocked;
	}

	/** R4-fix2: @return {@code true} if AiCoach gave the quest place up after repeated deaths (the quest engine drops the quest) */
	boolean isQuestDeadly()
	{
		return _questDeadly;
	}

	/** R4-fix2: why the quest place is blocked, in words ("" = unknown). */
	String questBlockReason()
	{
		return _questBlockReason;
	}

	/** R4-fix3: gatekeeper fee to the blocked quest place (0 = no teleport there / not about money). */
	int questBlockFee()
	{
		return _questBlockFee;
	}

	/** R4-fix2: deaths and panic escapes within the last {@value #CAREFUL_WINDOW_MS} ms. */
	synchronized int recentDeaths()
	{
		final long now = System.currentTimeMillis();
		while (!_recentDeaths.isEmpty() && ((now - _recentDeaths.peekFirst()) > CAREFUL_WINDOW_MS))
		{
			_recentDeaths.pollFirst();
		}
		return _recentDeaths.size();
	}

	/** R4-fix2b: AiCoach sent the bot to weaker monsters for a while (to level up / earn for gear) - zones 2 levels lower. */
	boolean isRetreating()
	{
		return System.currentTimeMillis() < _retreatUntil;
	}

	/** R4-fix2b: AiCoach fixes. */
	void pullOne(long until)
	{
		_pullOneUntil = Math.max(_pullOneUntil, until);
	}

	void levelCap(long until)
	{
		_levelCapUntil = Math.max(_levelCapUntil, until);
	}

	void retreat(long until)
	{
		_retreatUntil = Math.max(_retreatUntil, until);
		_zone = null; // Choose again with the lower level.
		_inZone = false;
	}

	void markSupplyDeath()
	{
		_supplyDeathAt = System.currentTimeMillis();
	}

	void markGearDeath()
	{
		_gearDeathAt = System.currentTimeMillis();
	}

	/** R4-fix2b (user): potions / shots are urgent only when the bot died without them lately - a well-dressed bot copes without. */
	boolean diedWithoutSupplies()
	{
		return (System.currentTimeMillis() - _supplyDeathAt) < SUPPLY_DEATH_MS;
	}

	/** R4-fix2b: died undergeared lately - a gear trip is urgent. */
	boolean diedUndergeared()
	{
		return (System.currentTimeMillis() - _gearDeathAt) < SUPPLY_DEATH_MS;
	}

	/** R4-fix2b: AiCoach gives a hunting place up for a while (a quest place: the quest is dropped and help asked for). */
	void avoidPlace(int zoneId, long until, String reason)
	{
		final AiData.Zone quest = _questZone;
		if ((quest != null) && (quest.id() == zoneId))
		{
			_questDeadly = true;
			_questBlockReason = reason;
			_inZone = false;
			return;
		}
		_badZones.put(zoneId, until);
		if ((_zone != null) && (_zone.id() == zoneId))
		{
			_zone = null;
			_inZone = false;
		}
	}

	/** @return {@code true} if the bot stands at the quest place (within a spot's range) */
	boolean atQuestPlace(Player player)
	{
		final AiData.Zone zone = _questZone;
		return (zone != null) && zone.near(player.getX(), player.getY(), player.getZ(), AiRoutes.IN_SPOT);
	}

	boolean isInZone()
	{
		return _inZone;
	}

	/** Hunting zone will be chosen again (e.g. the craft wish list changed). */
	void forgetZone()
	{
		_zone = null;
	}

	/**
	 * Called by AiBot when the bot died (and by {@link #panic} when it runs away). R4-fix2b: the facts of the failure go to AiCoach
	 * (the bot's own analysis, like a player thinking "why did I die"): potions and shots left, how many monsters, how much
	 * stronger, missing gear, death penalty. AiCoach decides: fix the cause and try again; still failing - weaker monsters for a
	 * while (level up, earn for gear); failing again - the place (a quest) is given up and help is asked for.
	 */
	void onDeath(Player player, String killer, int killerLevel, boolean escaped)
	{
		final long now = System.currentTimeMillis();
		dropPick(""); // ADR-0108: dead or running away - the claimed monster is free for the others.
		if (!escaped)
		{
			// Core 07.11 (07.11: Elos revived in Heine and at once read /unstuck "PANIC: monsters gave up" - the run from before the
			// death was still on): dead is the end of the run.
			_fleeUntil = 0;
			_fleeTo = null;
		}
		if (AiDungeonLab.is(_bot.getName()))
		{
			return; // ADR-0143: a death or an escape in the dungeon lab is the owner's to judge - no coach, no measures, no search for a party.
		}
		if ((player == null) || ((now - _lastDeath) < SAME_DEATH_MS))
		{
			return;
		}
		_lastDeath = now;
		synchronized (this)
		{
			_recentDeaths.addLast(now);
		}
		AiFarm.onDeath(_bot.getName()); // 14.12: a death or an escape ends the farm session (the place turned dangerous).
		if ((killer == null) || (org.l2jmobius.gameserver.entity.World.getPlayer(killer) == null))
		{
			_bot.getGroup().onFailure(escaped); // Phase 2: 2 deaths / escapes in half an hour -> look for a party (PvP deaths do not count).
		}
		else if (!escaped)
		{
			// Core 30.11 (user quiz 30.11; bug report 29.11 item 5): killed by a player - not a failure of the place. No "weaker
			// monsters", no level cap, no death analysis by the model: whether the place is left is decided by AiConflict alone.
			if (dbg())
			{
				dbg("DEATH", "killed by the player " + killer + " - not a failure of the place (no coach report)");
			}
			return;
		}
		final AiData.Zone zone = currentZone();
		final boolean inPlace = (zone != null) && !((zone == _manualZone) && _manualByPlayer) && !((zone == _questZone) && _questTravelOnly) && zone.near(player.getX(), player.getY(), AiRoutes.IN_SPOT + 1000);
		final AiBrain.Profile profile = AiSocial.profile(player);
		final int shot = AiBrain.shotFor(profile, AiSocial.weaponGrade(player));
		final int potions = (int) (player.getInventory().getInventoryItemCount(1060, -1) + player.getInventory().getInventoryItemCount(1061, -1) + player.getInventory().getInventoryItemCount(1539, -1));
		final int shots = (int) (player.getInventory().getInventoryItemCount(shot, -1) + (profile.mage() ? player.getInventory().getInventoryItemCount(AiBrain.plainSpiritshotFor(AiSocial.weaponGrade(player)), -1) : 0)); // ADR-1011: a thrifty mystic's plain ones.
		final boolean noWeapon = player.getInventory().getPaperdollItem(org.l2jmobius.gameserver.entity.itemcontainer.Inventory.PAPERDOLL_RHAND) == null;
		final boolean noChest = player.getInventory().getPaperdollItem(org.l2jmobius.gameserver.entity.itemcontainer.Inventory.PAPERDOLL_CHEST) == null;
		final boolean weaponLow = AiSocial.weaponGrade(player) < AiBrain.gradeForLevel(player.getLevel());
		final int chasers = chasers(player);
		// N1 (31.10: Jorka died ~135 times "on the road" to one Schuttgart zone through Lv 35-40 bandits, every death was "failure #1"):
		// a death on the way counts for the place the bot was heading to - the ladder climbs and the destination is given up.
		final boolean heading = !inPlace && (zone != null) && (zone.id() != -1) && !((zone == _manualZone) && _manualByPlayer);
		final String place = inPlace ? zone.name() : heading ? "по дороге к " + zone.name() + " (у " + AiBot.pos(player) + ")" : "в дороге у " + AiBot.pos(player);
		final int placeId = inPlace || heading ? zone.id() : Integer.MIN_VALUE;
		final AiCoach.Report report = new AiCoach.Report(now, escaped, place, placeId, (inPlace || heading) && (zone == _questZone), player.getLevel(), killer, killerLevel, Math.max(1, chasers), potions, shots, noWeapon, noChest, weaponLow, player.getDeathPenaltyBuffLevel(), player.getAdena(), (int) player.getMaxHp());
		_bot.getCoach().onFailure(report);
	}

	/** Monsters that target the bot within {@value #CHASE_RANGE} (attacking or running after it). */
	static int chasers(Player player)
	{
		return World.getVisibleObjectsInRange(player, Monster.class, CHASE_RANGE, m -> AiBot.onMe(m, player)).size();
	}

	/** User 25.12 (AiDeathMemory): the NPC id of the monster that has just killed the bot - by its name and level, those on the bot first; 0 - none. */
	static int killerNpc(Player player, String killer, int killerLevel)
	{
		return player == null ? 0 : World.getVisibleObjectsInRange(player, Monster.class, CHASE_RANGE * 2, m -> (m.getLevel() == killerLevel) && m.getName().equals(killer)).stream().min(Comparator.comparingDouble(m -> player.calculateDistance2D(m) + (AiBot.onMe(m, player) ? 0 : CHASE_RANGE * 2))).map(Monster::getId).orElse(0);
	}

	/**
	 * User 25.12 (AiAfterRes): the live aggressive monsters around {x, y, radius of their aggression with a margin}, those it has outgrown
	 * by 10 levels aside. {@code close} - only the ones the bot cannot sit next to.
	 */
	static double[][] dangersNear(Player player, boolean close)
	{
		return World.getVisibleObjectsInRange(player, Monster.class, CHASE_RANGE * 2, m -> !m.isAlikeDead() && m.isAggressive() && (m.getLevel() > (player.getLevel() - 10)) && (!close || (player.calculateDistance3D(m) <= Math.max(600, m.getAggroRange() + 100)))).stream().map(m -> new double[]
		{
			m.getX(),
			m.getY(),
			Math.max(600, m.getAggroRange() + 100)
		}).toArray(double[][]::new);
	}

	/** User 25.12 (AiAfterRes): the road rest after a resurrection - HP, a caster's MP too. @return {@code true} while it sits */
	boolean restAfterRes(Player player)
	{
		return rest(player, true, AiMana.mysticOnMana(player));
	}

	/** User 25.12 (AiDeathMemory): the monster is one of the quest the bot hunts for now. */
	boolean huntsForQuest(int mob)
	{
		return (_questZone != null) && _questMobs.contains(mob);
	}

	/** R4-fix2b: running away right now (AiBot keeps calling {@link #panic} until it is over). */
	boolean isFleeing()
	{
		return _fleeUntil > 0;
	}

	/**
	 * R4-fix2 / R4-fix2b (user: "сначала убежать от монстров, чтобы отстали, потом SoE, а если нет SoE - /unstuck"): a bot about to
	 * die stops fighting and runs away from the monsters (a reachable point {@value #FLEE_DISTANCE} away from them); when they give
	 * up (nobody targets it), or after {@value #FLEE_MS} ms, or below {@value #FLEE_CRITICAL_HP} of HP it reads a Scroll of Escape,
	 * without one - /unstuck to the nearest town. Counts as a failure for AiCoach.
	 * @return {@code true} while the bot runs / escapes (nothing else this tick)
	 */
	/** 06.11 (AiBot, a fight with a monster under AiCombat): would {@link #panic} run away now? */
	boolean panicDue(Player player)
	{
		if (_labStay)
		{
			return false; // ADR-0143: the dungeon lab told this bot to stand its ground.
		}
		if (_guardRun)
		{
			return false; // Core 04.12: on its way to die at the guards - no running away.
		}
		if (_fleeUntil > 0)
		{
			return true;
		}
		final int attackers = chasers(player);
		final double hp = player.getCurrentHp() / Math.max(1, player.getMaxHp());
		return losing(player, attackers, hp);
	}

	/** The bot runs away now: the usual thresholds; ADR-0117 - a vulnerable support alone leaves earlier ({@link AiFrail#losing}). */
	private static boolean losing(Player player, int attackers, double hp)
	{
		if (AiFrail.alone(player))
		{
			return AiFrail.losing(attackers, hp) || AiFrail.leavesAtOnce(AiFrail.abandoned(player), attackers, player.getKarma());
		}
		return (attackers > 0) && ((hp < PANIC_HP) || ((attackers >= PANIC_PACK) && (hp < PANIC_HP_PACK)));
	}

	boolean panic(Player player)
	{
		if (_labStay)
		{
			return false; // ADR-0143: the dungeon lab told this bot to stand its ground.
		}
		if (_guardRun)
		{
			return false; // Core 04.12: on its way to die at the guards - no running away.
		}
		if (_fleeUntil > 0)
		{
			return flee(player);
		}
		final int attackers = chasers(player);
		if (attackers == 0)
		{
			return false;
		}
		final double hp = player.getCurrentHp() / Math.max(1, player.getMaxHp());
		if (!losing(player, attackers, hp))
		{
			return false;
		}
		final WorldObject target = player.getTarget();
		if (AiFrail.alone(player) && (player.getKarma() <= 0)) // A red name is not sent to town (Core 16.11) - it runs as before.
		{
			// User 25.12: a vulnerable support alone neither runs in circles nor starts with its scroll - it roots the monsters, steps away,
			// gets out of combat and relogs (AiFrail through AiBot.leaveFight and leaveFight below), and decides about the scroll after that.
			if (_bot.isEscaping())
			{
				return true;
			}
			final boolean abandoned = AiFrail.abandoned(player);
			final String who = abandoned ? "a support with no fighter of its party near" : "a support alone";
			final String why = "PANIC: " + who + ", " + attackers + " monster(s) on it, HP " + (int) (hp * 100) + "%";
			if (!_bot.leaveFight(why))
			{
				return false; // Dead, teleporting.
			}
			if (AiFrail.losing(attackers, hp))
			{
				onDeath(player, target == null ? "?" : target.getName(), target instanceof Creature c ? c.getLevel() : 0, true);
			}
			else
			{
				dropPick(""); // ADR-0133: it left at once, not beaten - no failure of the place for AiCoach.
			}
			_bot.stand();
			if (dbg())
			{
				dbg("HUNT", "PANIC at " + AiBot.pos(player) + ": " + who + ", HP " + (int) player.getCurrentHp() + "/" + player.getMaxHp() + ", " + attackers + " monster(s) on me - roots them, steps away and relogs, or runs from their spawn");
			}
			_bot.event("escape", (abandoned ? "бойцов группы рядом нет (" : "один не справляюсь (") + attackers + " мобов на мне, HP " + (int) (hp * 100) + "%) - ухожу");
			return true;
		}
		onDeath(player, target == null ? "?" : target.getName(), target instanceof Creature c ? c.getLevel() : 0, true);
		stopHunting();
		player.setTarget(null);
		_bot.stand();
		_fleeUntil = System.currentTimeMillis() + FLEE_MS;
		_fleeTo = null;
		if (dbg())
		{
			dbg("HUNT", "PANIC at " + AiBot.pos(player) + ": HP " + (int) player.getCurrentHp() + "/" + player.getMaxHp() + ", " + attackers + " monster(s) on me - RUNS AWAY first");
		}
		_bot.event("escape", "чуть не погиб (" + attackers + " мобов на мне, HP " + (int) (hp * 100) + "%) - убегаю");
		return flee(player);
	}

	private boolean flee(Player player)
	{
		final long now = System.currentTimeMillis();
		if (player.isInsideZone(org.l2jmobius.gameserver.entity.zone.ZoneId.PEACE))
		{
			_fleeUntil = 0; // Core 07.11: in town (revived, ran in) - safe, no SoE / unstuck needed.
			_fleeTo = null;
			return false;
		}
		final int chasers = chasers(player);
		final double hp = player.getCurrentHp() / Math.max(1, player.getMaxHp());
		// Core 06.11b: SoE now takes 10 s of standing - while monsters still chase the bot it keeps running (up to 3 x FLEE_MS),
		// the scroll is read once they gave up (or there is nowhere to run).
		final boolean keepRunning = (chasers > 0) && ((now - (_fleeUntil - FLEE_MS)) < (3 * FLEE_MS));
		if (keepRunning && runFrom(player, chasers, hp, "убегает от мобов"))
		{
			return true;
		}
		_fleeUntil = 0;
		_fleeTo = null;
		if ((chasers == 0) && (player.getKarma() > 0))
		{
			// Core 16.11 (16.11 run: Dimeth with karma 494 - "monsters gave up" -> /unstuck -> a chaotic point outside the town -> no zone ->
			// /unstuck, 130 times): a red name is not thrown out of its hunting place when the monsters gave up - it rests here.
			if (dbg())
			{
				dbg("HUNT", "FLEE over (monsters gave up), karma " + player.getKarma() + " - rests here, no SoE / unstuck with a red name");
			}
			return false;
		}
		// Core 04.12 (user quiz 04.12): still chased - AiBot.startEscape does not read under the monsters: it kills the one it can, or runs on
		// until they give up, and reads then.
		final String why = chasers == 0 ? "monsters gave up" : hp < FLEE_CRITICAL_HP ? "HP " + (int) (hp * 100) + "%, still chased" : "still chased after " + (FLEE_MS / 1000) + " s";
		final boolean soe = _bot.useEscapeScroll("PANIC: " + why);
		if (!soe)
		{
			_bot.teleportToTown("PANIC: " + why + ", no Scroll of Escape - /unstuck");
			_bot.event("escape", "убежал(а) и ушёл в город через /unstuck (SoE не было)");
		}
		if (dbg())
		{
			dbg("HUNT", "ESCAPE after running (" + why + ") - " + (soe ? "Scroll of Escape" : "/unstuck (no SoE)"));
		}
		return true;
	}

	/** Core 04.12: how long a flee point waits for the walk to start before the bot runs straight by the core. */
	static final long FLEE_PATH_WAIT_MS = 3000;
	/** Core 04.12: the straight run's distances, tried from the longest. */
	private static final int[] STRAIGHT_RUN =
	{
		900,
		600,
		350
	};
	private long _fleeSetAt;
	private boolean _fleeStraight;

	/**
	 * Core 04.12 (pure, harness): the flee point is chosen again - none yet, reached, or the bot has not started moving {@value
	 * #FLEE_PATH_WAIT_MS} ms after it was set (the walk to it could not be planned). Was: a new point and a reset of the walk on every
	 * tick the bot did not move - the walk planning ("geodata search #1, keeping out of 9 monsters") never finished and 306 of 837
	 * panics of the 04.12 run stood on the spot until death.
	 */
	static boolean newFleePoint(boolean hasPoint, double toPoint, boolean moving, long sinceSet)
	{
		return !hasPoint || (toPoint < 200) || (!moving && (sinceSet >= FLEE_PATH_WAIT_MS));
	}

	/**
	 * Core 04.12: one tick of running away from the monsters on the bot (the panic and AiBot's "clear the monsters before reading").
	 * The flee point stays while its walk is planned; no movement {@value #FLEE_PATH_WAIT_MS} ms after it was set - a straight run by the
	 * core to a point the geodata lets it reach in one line; that stuck too - a new point.
	 * @return {@code false} if there is nowhere to run
	 */
	boolean runFrom(Player player, int chasers, double hp, String why)
	{
		final long now = System.currentTimeMillis();
		final double toPoint = _fleeTo == null ? 0 : Math.hypot(_fleeTo[0] - player.getX(), _fleeTo[1] - player.getY());
		if (newFleePoint(_fleeTo != null, toPoint, player.isMoving(), now - _fleeSetAt))
		{
			final boolean stuck = (_fleeTo != null) && (toPoint >= 200) && !_fleeStraight;
			final int[] straight = stuck ? straightPoint(player) : null;
			_bot.getMove().reset();
			_fleeSetAt = now;
			if (straight != null)
			{
				_fleeTo = straight;
				_fleeStraight = true;
				player.getAI().setIntentionMoveTo(new Location(straight[0], straight[1], straight[2]));
			}
			else
			{
				_fleeTo = AiFrail.alone(player) ? frailPoint(player) : fleePoint(player);
				_fleeStraight = false;
			}
			if (dbg())
			{
				dbg("HUNT", "FLEE from " + chasers + " monster(s), HP " + (int) (hp * 100) + "% -> " + (_fleeTo == null ? "nowhere to run" : (_fleeStraight ? "STRAIGHT " : "") + _fleeTo[0] + "," + _fleeTo[1] + "," + _fleeTo[2]));
			}
		}
		if (_fleeTo == null)
		{
			return false;
		}
		if (_fleeStraight)
		{
			if (!player.isMoving())
			{
				player.getAI().setIntentionMoveTo(new Location(_fleeTo[0], _fleeTo[1], _fleeTo[2]));
			}
			return true;
		}
		_bot.getMove().go(_fleeTo[0], _fleeTo[1], _fleeTo[2], 100, why);
		return true;
	}

	/** ADR-0117: a vulnerable support alone runs away from the spawn of its monsters, past the aggressive ones; no such way - the usual point. */
	private int[] frailPoint(Player player)
	{
		final int[] point = AiFrail.runPoint(player);
		return point != null ? point : fleePoint(player);
	}

	/** Core 04.12: a point away from the monsters the geodata lets the bot run to in one straight line ({@link #STRAIGHT_RUN}), or {@code null}. */
	private int[] straightPoint(Player player)
	{
		double cx = 0;
		double cy = 0;
		int n = 0;
		for (Monster m : World.getVisibleObjectsInRange(player, Monster.class, CHASE_RANGE, m -> AiBot.onMe(m, player)))
		{
			cx += m.getX();
			cy += m.getY();
			n++;
		}
		final double away = n == 0 ? Rnd.get(360) * (Math.PI / 180) : Math.atan2(player.getY() - (cy / n), player.getX() - (cx / n));
		final GeoEngine geo = GeoEngine.getInstance();
		for (int dist : STRAIGHT_RUN)
		{
			for (int turn : new int[]
			{
				0,
				35,
				-35,
				70,
				-70,
				110,
				-110
			})
			{
				final double a = away + (turn * (Math.PI / 180));
				final int x = player.getX() + (int) (Math.cos(a) * dist);
				final int y = player.getY() + (int) (Math.sin(a) * dist);
				final int z = geo.getHeight(x, y, player.getZ());
				if (AiMove.edgeSafe(player.getX(), player.getY(), x, y) && geo.canMoveToTarget(player.getX(), player.getY(), player.getZ(), x, y, z, player.getInstanceId()))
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
	 * Core 04.12 (pure, harness; user quiz 04.12 "by the odds"): before a Scroll of Escape / an /unstuck with monsters on the bot - fight
	 * them first when it can (one monster not 6+ levels above, the bot at 35 %+ or the monster weaker than it; two - the bot at 60 %+ and
	 * the weakest at half), otherwise run until they give up. Nothing is read with a monster on the bot.
	 */
	static boolean killFirst(int chasers, double myHp, double weakestHp, int levelAbove)
	{
		if ((chasers <= 0) || (levelAbove >= 6))
		{
			return false;
		}
		if (chasers == 1)
		{
			return (myHp >= 0.35) || (weakestHp <= myHp);
		}
		return (chasers == 2) && (myHp >= 0.6) && (weakestHp <= 0.5);
	}

	/**
	 * Core 04.12: one tick of clearing the monsters off the bot before it reads (AiBot.escapeTick): kills the one it can ({@link #killFirst}),
	 * else runs ({@link #runFrom}); after {@code runOutMs} of running it fights whatever is on it.
	 * @return the number of monsters still on the bot (0 - it may read now)
	 */
	int clearChasers(Player player, boolean runOut, long ranMs)
	{
		if (AiFrail.alone(player))
		{
			return leaveFight(player, ranMs);
		}
		final List<Monster> on = World.getVisibleObjectsInRange(player, Monster.class, CHASE_RANGE, m -> AiBot.onMe(m, player));
		if (on.isEmpty())
		{
			if (_fleeTo != null)
			{
				_fleeTo = null;
				_bot.getMove().reset();
			}
			return 0;
		}
		final double hp = player.getCurrentHp() / Math.max(1, player.getMaxHp());
		double weakest = 1;
		int above = 0;
		for (Monster m : on)
		{
			weakest = Math.min(weakest, m.getCurrentHp() / Math.max(1, m.getMaxHp()));
			above = Math.max(above, m.getLevel() - player.getLevel());
		}
		if (runOut || killFirst(on.size(), hp, weakest, above))
		{
			_fleeTo = null;
			setHunting(true);
			focusAttacker(player);
			return on.size();
		}
		if (!runFrom(player, on.size(), hp, "отрывается от мобов, прежде чем читать"))
		{
			setHunting(true);
			focusAttacker(player); // Nowhere to run - fights.
		}
		else
		{
			setHunting(false);
		}
		return on.size();
	}

	/**
	 * ADR-0117, user 25.12: one tick of a vulnerable support alone leaving the monsters on it ({@link AiFrail#step}) - it never turns to
	 * fight them and does not read under them; the end of it is the relog.
	 * @return the monsters on it, at least 1 - nothing is read now
	 */
	private int leaveFight(Player player, long ranMs)
	{
		final List<Monster> on = AiFrail.chasers(player);
		final AiFrail.Flight flight = _bot.flight(player);
		setHunting(false);
		switch (AiFrail.step(_bot, player, flight, on, ranMs))
		{
			case ROOT -> _fleeTo = null; // After the cast - a new point from where the monsters are then.
			case RUN -> runFrom(player, on.size(), player.getCurrentHp() / Math.max(1, player.getMaxHp()), "саппорт уходит от мобов");
			case AWAY -> runFrom(player, on.size(), player.getCurrentHp() / Math.max(1, player.getMaxHp()), "саппорт отходит от удержанных мобов");
			case WAIT ->
			{
				_fleeTo = null;
				_bot.halt();
			}
			case RELOG ->
			{
				_fleeTo = null;
				_bot.relog("a support alone, " + (flight.calm ? "out of combat, " : "") + on.size() + " monster(s) on it for " + (ranMs / 1000) + " s", flight);
			}
		}
		return Math.max(1, on.size());
	}

	/** A reachable point {@value #FLEE_DISTANCE} away from the monsters chasing the bot (straight away first, then to the sides). */
	private int[] fleePoint(Player player)
	{
		double cx = 0;
		double cy = 0;
		int n = 0;
		for (Monster m : World.getVisibleObjectsInRange(player, Monster.class, CHASE_RANGE, m -> AiBot.onMe(m, player)))
		{
			cx += m.getX();
			cy += m.getY();
			n++;
		}
		double away = n == 0 ? Rnd.get(360) * (Math.PI / 180) : Math.atan2(player.getY() - (cy / n), player.getX() - (cx / n));
		for (int turn : new int[]
		{
			0,
			30,
			-30,
			60,
			-60,
			90,
			-90
		})
		{
			final double a = away + (turn * (Math.PI / 180));
			final int x = player.getX() + (int) (Math.cos(a) * FLEE_DISTANCE);
			final int y = player.getY() + (int) (Math.sin(a) * FLEE_DISTANCE);
			final int z = GeoEngine.getInstance().getHeight(x, y, player.getZ());
			if (AiMove.edgeSafe(player.getX(), player.getY(), x, y) && _bot.getMove().canReach(x, y, z))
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
	 * R4-fix2: a monster that attacks the bot (or runs after it) is fought first (30.10: bots let a monster hit them while the autoplay
	 * took another one, or walked off to a quest monster - then 2-3 monsters killed them; on the road a monster that aggroed while the bot
	 * ran past was ignored and the bot collected a train). Core 28.11: a monster on its pet too. Core 04.12b (user 04.12: "bots hold a
	 * pack on them and walk on to hit the next one - finish everyone who hits them, party mates included"; quiz 04.12b): every monster that
	 * presses the bot ({@link #pressing}: on it, its pet, a party mate near, a mate's pet) - the choice {@link #pressTarget}.
	 * @return {@code true} if the target was changed to one of them
	 */
	boolean focusAttacker(Player player)
	{
		return focusPress(player, unshared(player, pressing(player)));
	}

	/** Core 04.12b: {@link #focusAttacker} on a list already made. */
	private boolean focusPress(Player player, List<Monster> press)
	{
		if (press.isEmpty() || _reflex.sweeping())
		{
			return false; // Owner report 11.12 (quiz 11.12): the sweep first - the monsters on the bot wait (below 40% HP the sweep waits instead, AiReflex).
		}
		final WorldObject was = player.getTarget();
		final Monster best = pressTarget(player, press, was);
		if (best == null)
		{
			return false;
		}
		if (was == best)
		{
			petsAt(player, best); // Core 28.11: the pet fights it too.
			return false; // Already fighting one of them.
		}
		player.setTarget(best);
		petsAt(player, best); // Core 28.11
		_bot.getMove().reset(); // Stop running on: turn round and fight it here, before more monsters join.
		if (dbg())
		{
			dbg("COMBAT", "fights the attacker first: " + AiBot.describeObject(player, best) + " on " + AiBot.victimName(best) + " (was " + (was == null ? "none" : AiBot.describeObject(player, was)) + "; " + press.size() + " on me / the party)");
		}
		return true;
	}

	// ---------------------------------------------------------------- Core 04.12b: the monsters on us first

	/** Core 04.12b: a monster within this of the bot that fights it, its pet, a party mate or a mate's pet presses the bot. */
	static final int PRESS_RANGE = 1500;
	/** Core 04.12b: a party mate (or his pet) within this of the bot counts - the monsters on him press the bot too. */
	static final int PRESS_MATE_RANGE = 1500;
	/** Core 04.12b (user quiz 04.12b): the same pressing target this long with its HP not lower than when it was taken - out of reach ... */
	static final long PRESS_STUCK_MS = 30_000;
	/** ... so it is not counted this long (an archer on a rock, a monster behind a wall; the bot fights the others, then hunts on). */
	static final long PRESS_IGNORE_MS = 120_000;
	/** Core 04.12b: whom a pressing monster fights - the order of a party member's own choice. */
	static final int TIER_ME = 0;
	static final int TIER_MY_PET = 1;
	static final int TIER_SUPPORT = 2;
	static final int TIER_MATE = 3;
	static final int TIER_MATE_PET = 4;

	/** Core 04.12b: the monsters ignored as out of reach (object id -> until), the target kept and how it went. */
	private final Map<Integer, Long> _pressIgnore = new ConcurrentHashMap<>();
	private volatile int _pressFocusId;
	private volatile long _pressFocusSince;
	private volatile double _pressFocusHp;
	private volatile long _pressLogged;

	/** Core 04.12b: one pressing monster as the choice sees it (pure, harness): object id, HP share 0..1, tier, distance to the bot. */
	record Press(int id, double hp, int tier, double dist)
	{
	}

	/**
	 * Core 04.12b (user quiz 04.12b, pure): which pressing monster the bot fights. A party member: the leader's target when it is one of
	 * them (the party hits one together), else the one it fights already, else by tier (on itself, its pet, a healer / mage, the others,
	 * their pets) and the lowest HP share. The leader and a solo bot: the one it fights already, else the lowest HP share. Ties - the nearest.
	 * @return the object id, or -1 if {@code press} is empty
	 */
	static int choosePress(List<Press> press, int keepId, int leaderTargetId, boolean member)
	{
		if (press.isEmpty())
		{
			return -1;
		}
		if (member && (leaderTargetId > 0))
		{
			for (Press p : press)
			{
				if (p.id() == leaderTargetId)
				{
					return leaderTargetId;
				}
			}
		}
		if (keepId > 0)
		{
			for (Press p : press)
			{
				if (p.id() == keepId)
				{
					return keepId;
				}
			}
		}
		Press best = null;
		for (Press p : press)
		{
			if ((best == null) || pressBefore(p, best, member))
			{
				best = p;
			}
		}
		return best.id();
	}

	/** Core 04.12b (pure): {@code a} goes before {@code b} - a member by tier first; then the lower HP share; then the nearer. */
	private static boolean pressBefore(Press a, Press b, boolean member)
	{
		if (member && (a.tier() != b.tier()))
		{
			return a.tier() < b.tier();
		}
		if (Math.abs(a.hp() - b.hp()) > 0.001)
		{
			return a.hp() < b.hp();
		}
		return a.dist() < b.dist();
	}

	/** Core 04.12b (pure): no progress - the same target kept {@value #PRESS_STUCK_MS} ms and its HP not lower than when it was taken. */
	static boolean pressStuck(long since, long now, double hpAtStart, double hpNow)
	{
		return (since > 0) && ((now - since) >= PRESS_STUCK_MS) && (hpNow >= hpAtStart);
	}

	/**
	 * Core 04.12b: whom {@code victim} is for {@code me}: {@link #TIER_ME} .. {@link #TIER_MATE_PET}, or -1 - not its side, a mate farther
	 * than {@value #PRESS_MATE_RANGE}, or {@code ownOnly} (a healer / buffer of a bot party - user quiz 04.12b: it hits only what hits it).
	 */
	static int pressTier(Player me, Creature victim, boolean ownOnly)
	{
		if ((me == null) || (victim == null) || victim.isDead())
		{
			return -1;
		}
		if (victim == me)
		{
			return TIER_ME;
		}
		final org.l2jmobius.gameserver.entity.actor.Summon own = me.getSummon();
		if ((own != null) && (victim == own))
		{
			return TIER_MY_PET;
		}
		if (ownOnly || !me.isInParty())
		{
			return -1;
		}
		final org.l2jmobius.gameserver.entity.groups.Party party = me.getParty();
		if (victim instanceof Player p)
		{
			if (!party.containsPlayer(p) || (me.calculateDistance2D(p) > PRESS_MATE_RANGE))
			{
				return -1;
			}
			return AiGroup.isSupport(p) || AiGroup.isMystic(p) ? TIER_SUPPORT : TIER_MATE;
		}
		if ((victim instanceof org.l2jmobius.gameserver.entity.actor.Summon s) && (s.getOwner() != null) && party.containsPlayer(s.getOwner()) && (me.calculateDistance2D(s) <= PRESS_MATE_RANGE))
		{
			return TIER_MATE_PET;
		}
		return -1;
	}

	/**
	 * Core 04.12b (user 04.12, quiz 04.12b): the live monsters within {@value #PRESS_RANGE} that fight the bot, its pet, a party mate near
	 * it or a mate's pet - while any is left the bot takes no new monster and walks to none. Not counted: raid bosses and their minions (the
	 * raid logic), monsters in a peace zone, the ones it may not attack, the ones ignored as out of reach. A healer / buffer of a bot party -
	 * only those on itself and its pet.
	 */
	List<Monster> pressing(Player me)
	{
		final List<Monster> list = new ArrayList<>();
		if ((me == null) || me.isDead())
		{
			return list;
		}
		final boolean ownOnly = _bot.getGroup().supportOnly();
		final long now = System.currentTimeMillis();
		if (!_pressIgnore.isEmpty())
		{
			_pressIgnore.values().removeIf(until -> until < now);
		}
		for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, PRESS_RANGE))
		{
			if (m.isAlikeDead() || m.isRaid() || m.isRaidMinion() || !m.isTargetable() || m.isInsideZone(ZoneId.PEACE) || _pressIgnore.containsKey(m.getObjectId()) || (pressTier(me, AiBot.victimOf(m), ownOnly) < 0) || !m.isAutoAttackable(me) || AiQuestMates.handsOff(me, m) || tooStrong(me, m)) // ADR-0122: a quest monster of a mate is his.
			{
				continue;
			}
			list.add(m);
		}
		return list;
	}

	/**
	 * User quiz 25.12 (pure): a party member leaves the monster of its leader, of its pair or on a mate alone when it is {@link AiMove#deadly} for
	 * the member itself - unless it is on the member (or its pet) already. A raid and a Seven Signs dungeon are fought by everybody.
	 */
	static boolean tooStrong(int monster, int own, boolean member, boolean onMe, boolean raid, boolean dungeon)
	{
		return member && !onMe && !raid && !dungeon && AiMove.deadly(monster, own);
	}

	/** {@link #tooStrong(int, int, boolean, boolean, boolean, boolean)} for this bot and this creature - every reader of a party's target asks it. */
	static boolean tooStrong(Player me, Creature mob)
	{
		if ((me == null) || !(mob instanceof Monster m) || !AiMove.deadly(m.getLevel(), me.getLevel()))
		{
			return false;
		}
		final org.l2jmobius.gameserver.entity.groups.Party party = me.getParty(); // Once: the party may break up meanwhile.
		final AiBot bot = AiBotManager.getInstance().getBot(me.getName());
		return tooStrong(m.getLevel(), me.getLevel(), (party != null) && (party.getLeader() != me), pressTier(me, AiBot.victimOf(m), true) >= 0, m.isRaid() || m.isRaidMinion() || ((bot != null) && AiRaid.busy(bot)), me.isIn7sDungeon());
	}

	/**
	 * User 25.12: the monster killed this bot here twice and nothing has changed since ({@link AiDeathMemory#blocks}) - the choice of a target
	 * asks it. Not for a follower (its leader chooses), a monster on the bot or its pet, a raid.
	 */
	private boolean killedMe(Player me, Monster m)
	{
		final AiDeathMemory deaths = _bot.getDeaths();
		if (_labRoom || !deaths.refusesAny() || m.isRaid() || m.isRaidMinion() || (pressTier(me, AiBot.victimOf(m), true) >= 0))
		{
			return false;
		}
		final org.l2jmobius.gameserver.entity.groups.Party party = me.getParty(); // Once: the party may break up meanwhile.
		final AiData.Zone quest = _questZone;
		return ((party == null) || (party.getLeader() == me)) && deaths.refuses(me, m.getId(), m.getX(), m.getY(), (quest != null) && _questMobs.contains(m.getId()) && AiQuestMates.covers(AiCoach.questOf(quest.id())));
	}

	/** Core 04.12b: a monster presses the bot or its party ({@link #pressing}). */
	boolean pressed(Player me)
	{
		return !pressing(me).isEmpty();
	}

	/**
	 * Core 04.12b: the pressing monster the bot fights now ({@link #choosePress}; the leader - its party's leader). A target kept
	 * {@value #PRESS_STUCK_MS} ms that lost no HP is out of reach: not counted for {@value #PRESS_IGNORE_MS} ms, the next one is taken.
	 * @param keep what the bot fights now (kept if it is one of them)
	 * @return the monster, or {@code null} if none presses
	 */
	Monster pressTarget(Player me, List<Monster> press, WorldObject keep)
	{
		final Player leader = me.isInParty() ? me.getParty().getLeader() : null;
		final boolean member = (leader != null) && (leader != me);
		final Monster ofPair = member ? pairMob(me, leader) : null; // ADR-0108 (round 3): the monster of its pair instead of the leader's target.
		final WorldObject leaderTarget = ofPair != null ? ofPair : member ? leader.getTarget() : null;
		final boolean ownOnly = _bot.getGroup().supportOnly();
		final long now = System.currentTimeMillis();
		final List<Monster> left = new ArrayList<>(press);
		while (!left.isEmpty())
		{
			final List<Press> view = new ArrayList<>(left.size());
			for (Monster m : left)
			{
				view.add(new Press(m.getObjectId(), m.getCurrentHp() / Math.max(1, m.getMaxHp()), Math.max(0, pressTier(me, AiBot.victimOf(m), ownOnly)), me.calculateDistance2D(m)));
			}
			final int id = choosePress(view, keep == null ? -1 : keep.getObjectId(), leaderTarget == null ? -1 : leaderTarget.getObjectId(), member);
			Monster pick = null;
			for (Monster m : left)
			{
				if (m.getObjectId() == id)
				{
					pick = m;
					break;
				}
			}
			if (pick == null)
			{
				return null;
			}
			if (pick.getObjectId() != _pressFocusId)
			{
				_pressFocusId = pick.getObjectId();
				_pressFocusSince = now;
				_pressFocusHp = pick.getCurrentHp();
				return pick;
			}
			if (!pressStuck(_pressFocusSince, now, _pressFocusHp, pick.getCurrentHp()))
			{
				return pick;
			}
			_pressIgnore.put(pick.getObjectId(), now + PRESS_IGNORE_MS);
			_pressFocusId = 0;
			_pressFocusSince = 0;
			if (dbg())
			{
				dbg("COMBAT", "PRESS: " + AiBot.describeObject(me, pick) + " on " + AiBot.victimName(pick) + " lost no HP in " + (PRESS_STUCK_MS / 1000) + " s (out of reach?) - not counted for " + (PRESS_IGNORE_MS / 60_000) + " min");
			}
			left.remove(pick);
		}
		return null;
	}

	/**
	 * Core 04.12b, core hook H17 (AutoPlayTaskManager, the autoplay's new target - every 700 ms the core takes the nearest monster, a party
	 * member the leader's target; the bot's own tick is every 3 s, so after a kill the core walked to the next monster with the pack still
	 * on the bot - user 04.12): while monsters press the bot or its party, one of them ({@link #pressTarget}). A player picked (PvP) and
	 * the holder of a cursed weapon keep the core's choice.
	 * 11.12 (walk quiz: the core's AssistLeader off, the module follows): a party member takes its leader's target instead of the core's
	 * nearest monster ({@link #assistPick}).
	 * @return the target the autoplay takes
	 */
	/** ADR-0056 (owner quiz 12.12): a mystic waits this long for its pet to take a new monster before the first spell, ms. */
	static final long PET_FIRST_MS = 4000;
	private int _petFirstId;
	private long _petFirstSince;

	/** ADR-0056: the owner still waits - the monster has not turned to anybody / lost HP and the wait is not over. */
	static boolean petFirstWait(long heldMs, boolean engaged)
	{
		return !engaged && (heldMs < PET_FIRST_MS);
	}

	/**
	 * ADR-0056 (owner quiz 12.12 "the pet first"; run 12.12, Yaznyr: the first spell took every monster on the wizard, the servitor came
	 * after): a mystic with a live fighting pet sends the pet at the new monster and takes it as its own target only when the monster
	 * fights already or {@value #PET_FIRST_MS} ms passed. No pet / a dead one - the core's choice at once.
	 */
	private Creature petFirst(Player me, Creature picked)
	{
		if (!(picked instanceof Monster) || (AiTactics.shieldPet(me) == null))
		{
			return picked;
		}
		Monster mob = (Monster) picked;
		// The monster the pet was sent at stays the one (the core offers the nearest every 700 ms).
		if ((_petFirstId != 0) && (_petFirstId != mob.getObjectId()) && (me.getSummon().getTarget() instanceof Monster sent) && (sent.getObjectId() == _petFirstId) && !sent.isAlikeDead())
		{
			mob = sent;
		}
		final long now = System.currentTimeMillis();
		if (_petFirstId != mob.getObjectId())
		{
			_petFirstId = mob.getObjectId();
			_petFirstSince = now;
			if (dbg())
			{
				dbg("COMBAT", "PET FIRST: sends the pet at " + AiBot.describeObject(me, mob) + ", the first spell after it turns to the pet or " + (PET_FIRST_MS / 1000) + " s");
			}
		}
		final boolean engaged = (AiBot.victimOf(mob) != null) || (mob.getCurrentHp() < mob.getMaxHp());
		if (!petFirstWait(now - _petFirstSince, engaged))
		{
			return mob;
		}
		AiTactics.petAttack(_bot, me, mob);
		return null;
	}

	/**
	 * ADR-0108 (owner quiz 24.12: "every bot near runs at the same monster"): a bot hunting a zone alone gets its own claimed monster, or the
	 * core's nearest one if it is free (claimed at once) - else none: {@link #hunt} looks for a free one on its next tick ({@link #ownPick}).
	 */
	Creature autoPlayTarget(Player me, Creature core)
	{
		if ((me == null) || me.isDead() || me.isCursedWeaponEquipped())
		{
			return core;
		}
		if (_reflex.sweeping())
		{
			return null; // Owner report 11.12 (quiz 11.12): no new target while the bot sweeps a spoiled corpse (the core walked to the next monster).
		}
		final Creature chosen = AiQuestMates.ownTargets(me) ? core : assistPick(me, core); // ADR-0122: in a quest pack everybody takes his own.
		Creature picked = AiQuestMates.handsOff(me, chosen) ? null : chosen;
		if ((picked != null) && !picked.isMonster())
		{
			return picked;
		}
		if (_loot.leads() && me.isInParty() && AiLoot.support(me) && !_bot.isUnderAttack())
		{
			return null; // ADR-0129 (user quiz 25.12): the healer / recharger collects for the party - the fighters hold the monsters.
		}
		final List<Monster> press = unshared(me, pressing(me)); // ADR-0108 (round 3): the monsters of the pairs press nobody else.
		if (press.isEmpty())
		{
			if (_loot.leads() || lootWaiting())
			{
				return null; // Owner 12.12 (quiz 12.12): the drop of a far ranged kill first - no new target while the bot collects it (farLoot).
			}
			if ((picked instanceof Monster km) && killedMe(me, km))
			{
				picked = null; // User 25.12: it killed the bot here twice - the hunt tick looks for another one.
				_seekNow = true;
			}
			if (((System.currentTimeMillis() - _huntAt) < HUNT_FRESH_MS) && humanPick(me))
			{
				picked = ownPick(me, picked); // ADR-0108 (owner quiz 24.12): only while the bot hunts its zone alone; O(1), no search.
			}
			if ((picked instanceof Monster om) && otherPair(me, om))
			{
				return null; // ADR-0108 (round 3): another pair's monster - the leader's hunt tick looks for his own one.
			}
			if ((picked instanceof Monster pm) && AiPull.crewCrowded(_bot, me, pm))
			{
				return null; // ADR-0101: the leader of a party under the ground waits rather than take the crowd of a room (findTarget takes 1-2).
			}
			return petFirst(me, fatFirst(me, picked));
		}
		final Monster best = pressTarget(me, press, me.getTarget());
		if ((best == null) || (best == picked))
		{
			return picked;
		}
		final long now = System.currentTimeMillis();
		if (dbg() && ((now - _pressLogged) > 5000))
		{
			_pressLogged = now;
			dbg("COMBAT", "PRESS: the autoplay picked " + (picked == null ? "none" : AiBot.describeObject(me, picked)) + " - takes " + AiBot.describeObject(me, best) + " on " + AiBot.victimName(best) + " (" + press.size() + " on me / the party)");
		}
		return best;
	}

	// ---------------------------------------------------------------- 11.12 (walk quiz): the party follows its leader - the module, not the core

	/**
	 * Game units: a party member assists its leader within this (3D) - the core's AssistLeader range, read from the core's config as the
	 * core reads it (AutoPlayTaskManager "leader.calculateDistance3D(player) < (PlayerConfig.ALT_PARTY_RANGE * 2)", PlayerConfig
	 * AltPartyRange, default 1500).
	 */
	static int assistRange()
	{
		return PlayerConfig.ALT_PARTY_RANGE * 2;
	}

	/**
	 * 11.12 (walk quiz: AssistLeader = False, the module's follow replaces the core's): the autoplay's target of a party member as the core's
	 * assist picked it - its leader's target while within {@link #assistRange} of him, else none (no monster of its own: the fan follow
	 * walks it, {@link #followLeader}); the leader itself, no party, a dead leader - the core's choice.<br>
	 * ADR-0089 (owner report and quiz 20.12: "I only selected a character and Haldir fell on him - a clanmate of his"): the target of a
	 * LIVE leader is taken only with the assist mode on (his words, {@code AiAssist}), and a player in the leader's target is never
	 * handed to the autoplay at all - {@code AiAssist.strike} decides about him (own side refused, a stranger by the verdict) and
	 * starts the fight through {@code AiCombat.engage}; one event for both is the exception.
	 */
	static Creature assistPick(Player me, Creature core)
	{
		final org.l2jmobius.gameserver.entity.groups.Party party = me.getParty(); // Once: the party may break up meanwhile (another thread).
		final Player leader = party == null ? null : party.getLeader();
		// ADR-0090 (owner quiz 20.12, round 2): a live member's word turned the assist on - his monster first, for the leader bot too.
		final Player giver = party == null ? null : AiAssist.giver(me);
		if ((giver != null) && !giver.isDead() && (giver.calculateDistance3D(me) < assistRange()))
		{
			final Creature byWord = AiAssist.monster(me, giver);
			if ((byWord != null) && !tooStrong(me, byWord))
			{
				return byWord;
			}
		}
		if ((leader == null) || (leader == me) || leader.isDead())
		{
			return core;
		}
		if (leader.calculateDistance3D(me) >= assistRange())
		{
			return null;
		}
		final Monster ofPair = pairMob(me, leader);
		if (ofPair != null)
		{
			return ofPair; // ADR-0108 (owner quiz 24.12, round 3): the monster of its pair before the leader's.
		}
		final Creature led = AiAssist.monster(me, leader);
		return tooStrong(me, led) ? null : led;
	}

	/** {x, y, z, arrive} of the member's fan spot behind its leader, {@code null} - none yet. */
	private int[] _fanSpot;
	/** Where the leader stood when the spot was taken. */
	private int _fanAx;
	private int _fanAy;
	/** Walking to the spot (until ARRIVED / BLOCKED): the hysteresis of {@link AiMove#fanWalk}. */
	private boolean _fanWalking;

	/**
	 * 11.12 (walk quiz: "the party in a fan behind the leader, not in each other"; the core's AssistLeader off): a party member out of a fight
	 * keeps its place of the fan behind the leader ({@link AiMove#fanPoint}: its slot = its number among the members, the leader left out) -
	 * a new spot only when the leader went {@value AiMove#FAN_REPOINT}+ ({@link AiMove#fanRepoint}), a walk only when it is
	 * {@value AiMove#FAN_SLACK}+ off it ({@link AiMove#fanWalk}): no order every tick. The walk is AiMove's, with AiGoals' words "идёт за
	 * игроком" (one owner of the walk for AiIntent). In a fight - its own, the leader's or a monster on the party - and while resting,
	 * pulling, casting or sitting the follow stays out ({@code false}): AiGoals / AiTactics / the autoplay drive the bot.
	 * 11.12 (review): farther than {@value AiGroup#NEAR_LEADER} from him (the leader ran on, the member was left behind) - out of a fight it
	 * catches up ({@link #catchUp}; was: the follow stopped there while the assist works to {@link #assistRange} - a member stood still with
	 * a leader without a target); the fan spot is taken again within {@value AiGroup#NEAR_LEADER}.
	 * @return {@code true} while walking to its spot or catching up (the caller does nothing else this tick)
	 */
	boolean followLeader(Player me, Player leader)
	{
		final org.l2jmobius.gameserver.entity.groups.Party party = me == null ? null : me.getParty(); // Once: the party may break up meanwhile.
		if ((party == null) || (leader == null) || (leader == me) || me.isDead() || leader.isDead() || (me.getInstanceId() != leader.getInstanceId()))
		{
			dropFan();
			return false;
		}
		if (_loot.leads())
		{
			_fanWalking = false;
			return true; // ADR-0129: collects the drop - its place behind the leader after it.
		}
		final boolean far = me.calculateDistance3D(leader) > AiGroup.NEAR_LEADER;
		if (far)
		{
			dropFan(); // The fan spot is taken afresh once within NEAR_LEADER again.
		}
		if (me.isInCombat() || leader.isInCombat() || me.isSitting() || me.isCastingNow() || me.isAttackingNow() || me.isMovementDisabled() || (me.getAI().getIntention() == Intention.ATTACK) || (me.getAI().getIntention() == Intention.CAST) || _bot.getGoals().isAssistResting() || AiPull.active(_bot) || (pairMob(me, leader) != null) || (_bot.findThreat(leader) != null) || !pressing(me).isEmpty())
		{
			_fanWalking = false; // A fight / a rest: the follow starts afresh after it.
			return false;
		}
		if (far)
		{
			return catchUp(leader);
		}
		final int lx = leader.getX();
		final int ly = leader.getY();
		final int lz = leader.getZ();
		int[] spot = _fanSpot;
		final int dx = lx - _fanAx;
		final int dy = ly - _fanAy;
		if (AiMove.fanRepoint(spot != null, spot == null ? 0 : Math.hypot(dx, dy), spot == null ? 0 : Math.hypot(spot[0] - lx, spot[1] - ly)))
		{
			final int slot = fanSlot(party, me, leader);
			final double course = AiMove.fanCourse(leader.getHeading(), spot == null ? 0 : dx, spot == null ? 0 : dy);
			spot = AiMove.fanPoint(lx, ly, lz, course, slot, leader.getInstanceId());
			_fanSpot = spot;
			_fanAx = lx;
			_fanAy = ly;
			if (dbg())
			{
				dbg("MOVE", "FAN behind " + leader.getName() + ": place " + (slot + 1) + (spot[3] == AiMove.FAN_ARRIVE ? " at " + spot[0] + "," + spot[1] : " - no straight way there, near him") + ", " + (int) Math.hypot(me.getX() - spot[0], me.getY() - spot[1]) + " away");
			}
		}
		final double toSpot = Math.hypot(me.getX() - spot[0], me.getY() - spot[1]);
		if (!_fanWalking && AiMove.fanWalk(toSpot, spot[3], me.calculateDistance2D(leader)))
		{
			_fanWalking = true;
		}
		if (!_fanWalking)
		{
			return false;
		}
		final AiMove.Result r = _bot.go(spot[0], spot[1], spot[2], spot[3], "идёт за игроком " + leader.getName());
		if (r == AiMove.Result.MOVING)
		{
			return true;
		}
		_fanWalking = false;
		if (r == AiMove.Result.BLOCKED)
		{
			_fanSpot = null; // Taken afresh next time (the leader may stand elsewhere by then).
		}
		return false;
	}

	/**
	 * Game units (2D, AiMove's arrive): the catch-up walk to a leader farther than {@value AiGroup#NEAR_LEADER} ends within this of him - well
	 * inside NEAR_LEADER (3D), so the fan follow takes the member over first; ARRIVED here only with him a floor above / below.
	 */
	static final int CATCH_UP_ARRIVE = AiGroup.NEAR_LEADER / 2;

	/**
	 * 11.12 (review): the member walks to its leader with no upper limit on the distance (AiMove plans the way: AiPath, the road graph - as
	 * the core's FOLLOW went), with the fan's words "идёт за игроком" (one owner of the walk for AiIntent).
	 * @return {@code true} while walking (BLOCKED included - tried again next tick, as the core's FOLLOW), {@code false} - arrived
	 */
	private boolean catchUp(Player leader)
	{
		final AiMove.Result r = _bot.go(leader.getX(), leader.getY(), leader.getZ(), CATCH_UP_ARRIVE, "идёт за игроком " + leader.getName());
		if (dbg() && (r != AiMove.Result.MOVING))
		{
			dbg("MOVE", "FAN: catching up with " + leader.getName() + " - " + r);
		}
		return r != AiMove.Result.ARRIVED;
	}

	/** 11.12: the follow is off (no party, no leader, far away): the next one starts with a new spot. */
	private void dropFan()
	{
		_fanSpot = null;
		_fanWalking = false;
	}

	/** 11.12: the member's number in the party, the leader left out (the party's own order - stable while nobody joins or leaves). */
	private static int fanSlot(org.l2jmobius.gameserver.entity.groups.Party party, Player me, Player leader)
	{
		int slot = 0;
		for (Player m : party.getMembers())
		{
			if (m == me)
			{
				return slot;
			}
			if (m != leader)
			{
				slot++;
			}
		}
		return slot;
	}

	/** Core 04.12: the pets watched for attackers this close to the bot. */
	private static final int PET_GUARD_RANGE = 1500;
	private long _petDefenceLogged;

	/**
	 * Core 04.12 (user quiz 04.12: "a monster aggroed on the pet and hits it, the whole group stands and watches, the pet runs away - the pet,
	 * the master and the group fight back, a monster, a bot or a player"): a player hitting this bot's pet - AiCombat.petAttackedBy (the
	 * PvP rules); a monster hitting its pet or the pet of a party mate near - the bot targets it, its own pet is sent at it; the party leader
	 * targets it too, so the members' autoplay (assist the leader) hits it. Was (Core 28.11): only the solo hunt looked at the pet.
	 * @return {@code true} if a monster on a pet became the target this tick (no other target logic)
	 */
	private boolean defendPets(Player player)
	{
		final org.l2jmobius.gameserver.entity.actor.Summon own = player.getSummon();
		final List<org.l2jmobius.gameserver.entity.actor.Summon> pets = new ArrayList<>();
		if ((own != null) && !own.isDead())
		{
			pets.add(own);
		}
		// Core 07.12b (review 07.12): a mystic out of mana (AiMana.lowOnMana) does not defend a party mate's pet - the same rule as
		// AiMana.mustFight (a mate's pet is no reason to stand); its own pet - yes.
		if (player.isInParty() && !AiMana.lowOnMana(player))
		{
			for (Player m : player.getParty().getMembers())
			{
				final org.l2jmobius.gameserver.entity.actor.Summon s = m == player ? null : m.getSummon();
				if ((s != null) && !s.isDead() && (player.calculateDistance2D(s) < PET_GUARD_RANGE))
				{
					pets.add(s);
				}
			}
		}
		if (pets.isEmpty())
		{
			return false;
		}
		Monster best = null;
		org.l2jmobius.gameserver.entity.actor.Summon bestPet = null;
		for (org.l2jmobius.gameserver.entity.actor.Summon s : pets)
		{
			for (Monster m : World.getVisibleObjectsInRange(s, Monster.class, CHASE_RANGE, m -> AiBot.victimOf(m) == s))
			{
				if (!otherPair(player, m) && ((best == null) || ((m.getCurrentHp() / Math.max(1, m.getMaxHp())) < (best.getCurrentHp() / Math.max(1, best.getMaxHp()))))) // ADR-0108 (round 3): a pair is on it already.
				{
					best = m;
					bestPet = s;
				}
			}
		}
		if (best == null)
		{
			return false;
		}
		if ((player.getTarget() instanceof Monster cur) && AiBot.onMe(cur, player) && (cur != best))
		{
			return false; // A monster on the bot itself is fought first (focusAttacker); the pet's one next.
		}
		if (player.getTarget() != best)
		{
			player.setTarget(best);
			final long now = System.currentTimeMillis();
			if (dbg() && ((now - _petDefenceLogged) > 10_000))
			{
				_petDefenceLogged = now;
				dbg("COMBAT", "PET DEFENCE: " + AiBot.describeObject(player, best) + " hits " + (bestPet == own ? "my pet" : "the pet of " + bestPet.getOwner().getName()) + " " + bestPet.getName() + " (HP " + (int) ((100 * bestPet.getCurrentHp()) / Math.max(1, bestPet.getMaxHp())) + "%) - fights it");
			}
		}
		petsAt(player, best);
		setHunting(true);
		return true;
	}

	/**
	 * Core 04.12 (AiBot.tick, every mode): a player (or his pet) hitting this bot's pet - taken as an attack on the bot
	 * (AiCombat.petAttackedBy: fight back or run, the help call, the white rules).
	 */
	void watchPetAttackers(Player player)
	{
		final org.l2jmobius.gameserver.entity.actor.Summon own = player.getSummon();
		if ((own == null) || own.isDead() || player.isDead())
		{
			return;
		}
		for (Player p : World.getVisibleObjectsInRange(own, Player.class, PET_GUARD_RANGE, p -> (p != player) && !p.isDead() && hitsPet(p, own)))
		{
			_bot.getCombat().petAttackedBy(p);
			return;
		}
	}

	/** Core 04.12 (AiBot.findThreat, a party member in ASSIST): a monster hitting the pet of the bot or of its party, nearest; or {@code null}. */
	static Monster petThreat(Player player, int range)
	{
		return World.getNearestVisibleObjectInRange(player, Monster.class, range, m -> (AiBot.victimOf(m) instanceof org.l2jmobius.gameserver.entity.actor.Summon s) && !s.isDead() && ((s.getOwner() == player) || (player.isInParty() && (s.getOwner() != null) && player.getParty().containsPlayer(s.getOwner()))));
	}

	/** Core 04.12: {@code p} (or his pet) attacks {@code pet} right now. */
	private static boolean hitsPet(Player p, Creature pet)
	{
		if ((p.getTarget() == pet) && (p.isAttackingNow() || p.isCastingNow()))
		{
			return true;
		}
		final org.l2jmobius.gameserver.entity.actor.Summon s = p.getSummon();
		return (s != null) && !s.isDead() && (s.getTarget() == pet) && s.isAttackingNow();
	}

	/**
	 * Core 28.11 (user: "a monster hits them and they do not kill it, above all those with pets"): the summoner has no auto attack (the pet
	 * fights) and the core's autoplay sends the pet only at a target it picked itself - so the pet and the servitors are sent at the monster
	 * that fights the bot, unless they already fight it.
	 */
	private static void petsAt(Player player, Monster m)
	{
		if ((m == null) || m.isDead())
		{
			return;
		}
		final org.l2jmobius.gameserver.entity.actor.Summon s = player.getSummon(); // Interlude: one pet or servitor.
		if ((s == null) || s.isDead() || ((s.getTarget() == m) && s.isInCombat()))
		{
			return;
		}
		s.setTarget(m);
		s.getAI().setIntentionAttack(m);
	}

	/**
	 * Respectful hunting: a monster that fights nobody, fights this bot, or fights a party mate of it. 06.11 22:09 (Iska): a melee
	 * monster never sets its own target - who it fights is its AI's attack target ({@link AiBot#victimOf}).
	 */
	private boolean freeOrMine(Monster m, Player player)
	{
		if (humanPick(player))
		{
			// ADR-0108 (owner quiz 24.12): free - nobody fights it, nobody has hurt it and no other bot is on its way to it.
			final AiHuntPick.Held held = held(m, player);
			return (held == AiHuntPick.Held.FREE) || (held == AiHuntPick.Held.MINE);
		}
		final Creature victim = AiBot.victimOf(m);
		return (victim == null) || (victim == player) || (player.isInParty() && (victim instanceof Player tp) && player.getParty().containsPlayer(tp));
	}

	/** ADR-0116: a wanted x2-x4 monster of a melee fighter - not swapped for an x1 one of a higher level. */
	private boolean wantsFat(Player player, Monster m)
	{
		return AiFatMobs.fat(m.getId()) && hunter(player).melee() && AiFatMobs.wanted(m.getLevel(), workLevel(player));
	}

	// ---------------------------------------------------------------- ADR-0108 (owner quiz 24.12, round 3): the pairs of a bot party (rules - AiPartyPairs)

	/** The PAIRS line of the debug log at most this often, ms. */
	private static final long PAIR_LOG_MS = 5_000;
	/** The monsters {@link #findTarget} leaves out: those of the other pairs, for the search of a pair's one the leader's too (the hunt tick only). */
	private Set<Integer> _pairSkip = Set.of();
	private long _pairSearchAt;
	private long _pairLogAt;
	private String _pairWhy = "";

	/**
	 * The monster of the bot's pair (the board of its bot leader), {@code null} - none: no pairs, the pair hits the leader's one, dead, too far, or
	 * {@code leader} does not lead the bot's party. O(1). The four readers: {@code AiBot.findThreat}, {@link #assistPick}, {@link #pressTarget},
	 * {@code AiGoals.idleHunt}.
	 */
	static Monster pairMob(Player me, Player leader)
	{
		final org.l2jmobius.gameserver.entity.groups.Party party = (me == null) || !AiPartyPairs.on() ? null : me.getParty(); // Once: the party may break up meanwhile.
		if ((party == null) || (leader == null) || (leader == me) || (party.getLeader() != leader) || !AiBotManager.getInstance().isBot(leader))
		{
			return null;
		}
		final int id = AiPartyPairs.mobOf(leader.getObjectId(), me.getObjectId(), System.currentTimeMillis());
		return (id != 0) && (World.findObject(id) instanceof Monster m) && !m.isAlikeDead() && (me.calculateDistance3D(m) <= AiPartyPairs.LEASH) && !tooStrong(me, m) ? m : null;
	}

	/** ADR-0056: a mystic with a live fighting pet takes a new monster only from the autoplay's socket ({@link #petFirst}). */
	static boolean petLeads(Player me, Monster m)
	{
		return !engaged(me, m) && (AiTactics.shieldPet(me) != null);
	}

	/** The monster is another pair's: not the bot's own target, not its pair's one and not the leader's. */
	static boolean otherPair(Player me, Monster m)
	{
		final org.l2jmobius.gameserver.entity.groups.Party party = AiPartyPairs.on() ? me.getParty() : null;
		final Player leader = party == null ? null : party.getLeader();
		final long now = System.currentTimeMillis();
		return (leader != null) && (m != me.getTarget()) && (m != leader.getTarget()) && AiPartyPairs.assigned(leader.getObjectId(), m.getObjectId(), now) && (AiPartyPairs.mobOf(leader.getObjectId(), me.getObjectId(), now) != m.getObjectId());
	}

	/**
	 * {@code press} without the monsters the pairs are on already - for the leader of the pairs and a member that has its pair's monster. A
	 * member whose pair waits for a new one hits the leader's monster meanwhile: only the ones of the other pairs are taken out for it.
	 */
	List<Monster> unshared(Player me, List<Monster> press)
	{
		final org.l2jmobius.gameserver.entity.groups.Party party = press.isEmpty() || !AiPartyPairs.on() ? null : me.getParty();
		final Player leader = party == null ? null : party.getLeader();
		if (leader == null)
		{
			return press;
		}
		if ((leader != me) && (pairMob(me, leader) == null))
		{
			press.removeIf(m -> otherPair(me, m)); // Without a board (no pairs, one target for all) nothing is taken out.
			return press;
		}
		final long now = System.currentTimeMillis();
		final WorldObject led = leader.getTarget(); // Taken since his last tick - not on the board yet. His own one stays in his own list.
		press.removeIf(m -> m == led ? leader != me : AiPartyPairs.assigned(leader.getObjectId(), m.getObjectId(), now));
		return press;
	}

	/** The monster of a pair may still be hit: alive, near the leader, and somebody does hit it (else it is out of reach - left out for a while). */
	private boolean pairHolds(Player player, int id, AiPartyPairs.Board old, long now)
	{
		if (!(World.findObject(id) instanceof Monster m) || m.isAlikeDead() || (player.calculateDistance3D(m) > AiPartyPairs.LEASH))
		{
			return false;
		}
		if ((m != player.getTarget()) && (old != null) && pressStuck(old.since().getOrDefault(id, now), now, m.getMaxHp(), m.getCurrentHp()))
		{
			_pickIgnore.put(id, now + PRESS_IGNORE_MS);
			return false;
		}
		return true;
	}

	/**
	 * The hunt tick of a bot leader: the pairs, their monsters (one search for a new one at most) and the board the members read. The leader is
	 * the only writer. Monsters the pairs are not on press the party ({@code press} minus the board and his own target) - all hit one, as before.
	 * @return {@code true} - the party is split
	 */
	private boolean pairTick(Player player, AiData.Zone zone, List<Monster> press)
	{
		_pairSkip = Set.of();
		if (!AiPartyPairs.on())
		{
			return false;
		}
		final int me = player.getObjectId();
		final org.l2jmobius.gameserver.entity.groups.Party party = player.getParty(); // Once: the party may break up meanwhile.
		if ((party == null) || !_bot.getGroup().leadsHunt() || _bot.getQuest().isPartyQuest() || AiQuestMates.ownTargets(player)) // ADR-0122: in a quest pack the item goes to the one who kills - no pairs.
		{
			AiPartyPairs.clear(me);
			return false;
		}
		final long now = System.currentTimeMillis();
		final WorldObject target = player.getTarget();
		final List<AiPartyPairs.Member> members = new ArrayList<>();
		final Map<Integer, String> names = new java.util.HashMap<>();
		int fighters = 0;
		for (Player p : party.getMembers())
		{
			if (!p.isDead() && AiBotManager.getInstance().isBot(p) && (player.calculateDistance3D(p) <= AiPartyPairs.LEASH))
			{
				final AiPartyPairs.Role role = AiGroup.isSupport(p) ? AiPartyPairs.Role.SUPPORT : AiTactics.hasRanged(p) ? AiPartyPairs.Role.RANGED : AiPartyPairs.Role.MELEE;
				members.add(new AiPartyPairs.Member(p.getObjectId(), role, p == player));
				names.put(p.getObjectId(), p.getName());
				fighters += role == AiPartyPairs.Role.SUPPORT ? 0 : 1;
			}
		}
		final boolean loose = press.stream().anyMatch(m -> (m != target) && !AiPartyPairs.assigned(me, m.getObjectId(), now));
		final String why = AiPartyPairs.whyNot(fighters, AiGroup.humanIn(party) != null, _dungeonUntil > 0, AiRaid.busy(_bot), loose);
		final boolean log = ((now - _pairLogAt) >= PAIR_LOG_MS) && dbg();
		if (!why.isEmpty())
		{
			AiPartyPairs.clear(me);
			if (log && !why.equals(_pairWhy))
			{
				_pairLogAt = now;
				_pairWhy = why;
				dbg("COMBAT", "PAIRS: one target for all - " + why);
			}
			return false;
		}
		_pickIgnore.values().removeIf(until -> until < now);
		final AiPartyPairs.Board old = AiPartyPairs.board(me, now);
		AiPartyPairs.Plan plan = AiPartyPairs.plan(AiPartyPairs.pairs(members), target instanceof Monster t ? t.getObjectId() : 0, old, id -> pairHolds(player, id, old, now), id -> World.findObject(id) instanceof Monster m ? m.getCurrentHp() / Math.max(1, m.getMaxHp()) : 0, now);
		if ((plan.needs() >= 0) && ((now - _pairSearchAt) >= AiPartyPairs.SEARCH_GAP_MS))
		{
			_pairSearchAt = now;
			_pairSkip = new HashSet<>(plan.since().keySet());
			_pairSkip.addAll(_pickIgnore.keySet());
			final Monster found = findTarget(player, zone, AiPartyPairs.PAIR_RANGE);
			plan = plan.with(found == null ? 0 : found.getObjectId(), now);
		}
		AiPartyPairs.publish(me, plan.board(now));
		for (int id : plan.since().keySet())
		{
			AiHuntPick.claim(id, _bot.getName(), now); // The bots hunting alone see them taken.
		}
		_pairSkip = new HashSet<>(plan.since().keySet());
		_pairSkip.remove(plan.mobs().get(0)); // The leader's own search leaves out the other pairs' ones (freeOrMine takes a monster on a mate for his own).
		_pairSkip.addAll(_pickIgnore.keySet()); // ... and the ones a pair could not reach (pairHolds): he would stand at the same one.
		if (log)
		{
			_pairLogAt = now;
			_pairWhy = "";
			dbg("COMBAT", "PAIRS: " + AiPartyPairs.text(plan, names::get, id -> World.findObject(id) instanceof Monster m ? m.getName() + "#" + id : "#" + id));
		}
		return true;
	}

	// ---------------------------------------------------------------- ADR-0108 (owner quiz 24.12): the choice of a monster "like a human" (rules - AiHuntPick)

	/** ADR-0108: the autoplay is given the bot's own choice only this long after a hunt tick inside its zone, ms (not on the road, not in other modes). */
	private static final long HUNT_FRESH_MS = 10_000;
	/** ADR-0108: what the bot hits with (AiTactics.hasRanged goes over its skills) is asked for again after this long, ms. */
	private static final long RANGED_MS = 30_000;

	/** ADR-0108: the monster the bot has chosen and how the choice goes. */
	private record Pick(Monster mob, AiHuntPick.Hold hold)
	{
	}

	/** ADR-0108: the kept choice, {@code null} - none (written by the hunt tick and by the autoplay's thread, always as a whole). */
	private volatile Pick _pick;
	/** ADR-0108: the habit out of the bot's character, read once. */
	private volatile AiHuntPick.Habit _habit;
	private volatile boolean _ranged;
	private long _rangedAt;
	/** ADR-0108: the last hunt tick inside the zone. */
	private volatile long _huntAt;
	/** ADR-0108: the autoplay found nothing free near the bot - the next hunt tick looks for a monster at once. */
	private volatile boolean _seekNow;
	/** ADR-0108: a search that found nothing to take is not hurried again for this long, ms (the load; the bot wanders to another spot meanwhile). */
	private static final long SEEK_RETRY_MS = 10_000;
	private long _seekAfter;
	/** ADR-0108: the monsters given up (no way, no progress): object id -> until. */
	private final Map<Integer, Long> _pickIgnore = new ConcurrentHashMap<>();
	private volatile long _pickLogged;

	/**
	 * ADR-0108: the bot chooses its monster by {@link AiHuntPick} - only hunting alone: not in a party, not a red name, not in a Seven Signs
	 * dungeon, not the holder of a cursed weapon (their choice is as before).
	 */
	private boolean humanPick(Player player)
	{
		return AiHuntPick.on() && !player.isInParty() && (player.getKarma() <= 0) && (_dungeonUntil == 0) && !player.isCursedWeaponEquipped();
	}

	private AiHuntPick.Habit habit()
	{
		AiHuntPick.Habit habit = _habit;
		if (habit == null)
		{
			_habit = habit = AiHuntPick.habit(_bot.getName(), _bot.getPersona().traits());
		}
		return habit;
	}

	/** ADR-0108: a hunt tick - the character and the way the bot hits are ready for the autoplay's thread. */
	private void preparePick(Player player)
	{
		final long now = System.currentTimeMillis();
		habit();
		if ((now - _rangedAt) >= RANGED_MS)
		{
			_rangedAt = now;
			_ranged = AiTactics.hasRanged(player);
		}
		if (!_pickIgnore.isEmpty())
		{
			_pickIgnore.values().removeIf(until -> until < now);
		}
		_huntAt = now;
	}

	/** ADR-0108: whose the monster is for this bot (O(1): its victim, the claims, the look-up of a bot). */
	private AiHuntPick.Held held(Monster m, Player me)
	{
		final boolean fights = fights(m);
		final Player other = holderOf(m, fights);
		if (other != null)
		{
			return other == me ? AiHuntPick.Held.MINE : heldBy(me, other, fights);
		}
		if (fights)
		{
			return AiHuntPick.Held.CLOSED;
		}
		final Pick pick = _pick;
		// Hurt and on nobody: somebody hits it from afar (the bot's own choice - the bot itself).
		return (m.getCurrentHp() >= m.getMaxHp()) || ((pick != null) && (pick.mob() == m)) ? AiHuntPick.Held.FREE : AiHuntPick.Held.CLOSED;
	}

	/** ADR-0108: the monster fights somebody alive. */
	private static boolean fights(Monster m)
	{
		final Creature victim = AiBot.victimOf(m);
		return (victim != null) && !victim.isDead();
	}

	/**
	 * ADR-0108: who holds the monster - the one it {@code fights} (the owner of a servitor), else the other bot that runs to it by its claim;
	 * {@code null} - nobody. O(1).
	 */
	private Player holderOf(Monster m, boolean fights)
	{
		if (fights)
		{
			final Creature victim = AiBot.victimOf(m);
			return victim instanceof Player p ? p : victim instanceof org.l2jmobius.gameserver.entity.actor.Summon s ? s.getOwner() : null;
		}
		final String holder = AiHuntPick.holder(m.getObjectId(), _bot.getName(), System.currentTimeMillis());
		final AiBot runner = holder == null ? null : AiBotManager.getInstance().getBot(holder);
		return runner == null ? null : runner.getPlayer();
	}

	/**
	 * ADR-0108: {@code other} fights the monster ({@code fights}) or runs to it. A lab bot's one is never taken. Owner quiz 24.12, round 3: a
	 * living player's side ({@link #livingSide}) is a holder of its own kind - {@code PLAYER}, for the brazen only; of the bot's own side - never.
	 */
	private AiHuntPick.Held heldBy(Player me, Player other, boolean fights)
	{
		if (AiCraftLab.isLab(other.getName()) || AiQuestLab.is(other.getName()) || AiCraftLab.isLab(_bot.getName()) || AiQuestLab.is(_bot.getName()))
		{
			return AiHuntPick.Held.CLOSED;
		}
		if (AiCombat.own(me, other))
		{
			return fights && !livingSide(other) ? AiHuntPick.Held.MATE : AiHuntPick.Held.CLOSED;
		}
		if (!AiRival.dividesPlace(me.getLevel(), other.getLevel()) || !AiRival.quarrelHere(me.isInsideZone(ZoneId.PEACE), other.isInsideZone(ZoneId.PEACE)))
		{
			return AiHuntPick.Held.CLOSED;
		}
		return livingSide(other) ? AiHuntPick.Held.PLAYER : AiHuntPick.Held.BOT;
	}

	/** ADR-0108 (review 24.12): a living player, a bot of a living player's party or his serving companion. */
	private static boolean livingSide(Player other)
	{
		return !AiBotManager.getInstance().isBot(other) || withLivingPlayer(other) || AiCompanion.serving(other.getName());
	}

	private AiHuntPick.Access pickAccess(Monster m, Player player)
	{
		return AiHuntPick.access(held(m, player), habit(), m.getCurrentHp() / Math.max(1, m.getMaxHp()), player.calculateDistance2D(m), _ranged, m.getObjectId());
	}

	/** ADR-0108 (owner quiz 24.12, round 3): the holder of the monster {@link #choosePick} has just chosen (somebody else's), {@code null} - nobody's. */
	private Player _pickHolder;

	/**
	 * ADR-0108 (owner quiz 24.12, round 3: "the brazen one now and then strikes not the monster but the lone upstart who took it"): the draw and
	 * the start of the fight over the place ({@code AiRival.upstart} - all its guards).
	 * @return {@code true} - the fight has started, the monster is not taken this tick
	 */
	private boolean strikesUpstart(Player player)
	{
		final Player holder = _pickHolder;
		_pickHolder = null;
		return (holder != null) && AiHuntPick.strikes(habit(), !holder.isInParty(), player.getLevel(), holder.getLevel(), Rnd.nextDouble()) && _bot.getRival().upstart(player, holder);
	}

	/** ADR-0108: the bot takes the monster: its claim, so that nobody else runs to it. The same one again keeps its clock. */
	private void takePick(Player player, Monster m)
	{
		final Pick old = _pick;
		if ((old != null) && (old.mob() == m))
		{
			return;
		}
		final boolean last = pickAccess(m, player) == AiHuntPick.Access.LAST;
		dropPick("");
		final long now = System.currentTimeMillis();
		AiHuntPick.claim(m.getObjectId(), _bot.getName(), now); // Refused (a stranger's claim, taken by a brazen one): the other's stays.
		_pick = new Pick(m, new AiHuntPick.Hold(last, player.calculateDistance2D(m), now));
	}

	/** ADR-0108: the choice and its claim end. */
	private void dropPick(String why)
	{
		final Pick pick = _pick;
		if (pick == null)
		{
			return;
		}
		_pick = null;
		AiHuntPick.release(pick.mob().getObjectId(), _bot.getName());
		if (!why.isEmpty())
		{
			dbgPick("lets " + pick.mob().getName() + " go: " + why);
		}
	}

	/** ADR-0108: no way to the monster or no progress - not a candidate for {@link AiHuntPick#IGNORE_MS}. */
	private void giveUpPick(Player player, Monster m, String why)
	{
		_pickIgnore.put(m.getObjectId(), System.currentTimeMillis() + AiHuntPick.IGNORE_MS);
		dropPick(why);
		_seekNow = true;
		letGo(player, m);
	}

	/** ADR-0108: the bot stops running to the monster (its attack order goes on without the target otherwise). */
	private static void letGo(Player player, Monster m)
	{
		if (player.getTarget() != m)
		{
			return;
		}
		player.setTarget(null);
		if (player.getAI().getIntention() == Intention.ATTACK)
		{
			player.getAI().setIntentionActive();
		}
	}

	/** ADR-0108: the choice the bot keeps, {@code null} - none (over, dead, another one was faster). O(1). */
	private Pick keptPick(Player player, long now)
	{
		final Pick pick = _pick;
		if (pick == null)
		{
			return null;
		}
		final Monster m = pick.mob();
		if (m.isAlikeDead() || !m.isSpawned() || (m.getInstanceId() != player.getInstanceId()))
		{
			dropPick("");
			return null;
		}
		if (pick.hold().over(now))
		{
			dropPick("not on the way to it any more");
			return null;
		}
		if (pick.hold().lost(pickAccess(m, player)))
		{
			dropPick("somebody else has it (" + AiBot.victimName(m) + ")");
			_seekNow = true;
			letGo(player, m);
			return null;
		}
		return pick;
	}

	/**
	 * ADR-0108: the autoplay's new target of a bot hunting alone. Its choice, if it has one: the core's own one or seen close and within the
	 * core's reach - to a far one the hunt tick walks ({@link #followPick}), so none. No choice: the core's nearest, if it may be taken.
	 */
	private Creature ownPick(Player me, Creature picked)
	{
		final Pick pick = keptPick(me, System.currentTimeMillis());
		if (pick != null)
		{
			return (pick.mob() == picked) || (pick.hold().isSeen() && (me.calculateDistance2D(pick.mob()) <= AutoPlayConfig.AUTO_PLAY_LONG_RANGE)) ? pick.mob() : null;
		}
		if (!(picked instanceof Monster m))
		{
			_seekNow = true;
			return picked;
		}
		if (_pickIgnore.containsKey(m.getObjectId()) || (pickAccess(m, me) != AiHuntPick.Access.OPEN))
		{
			_seekNow = true;
			dbgPick("the nearest one, " + m.getName() + " at " + (int) me.calculateDistance2D(m) + ", is taken (" + held(m, me) + ") - looks for a free one");
			return null;
		}
		takePick(me, m);
		final Pick taken = _pick;
		if (taken != null)
		{
			taken.hold().see(); // The core has checked the line to it.
		}
		_seekNow = false;
		return m;
	}

	/**
	 * ADR-0108: a hunt tick with a kept choice: renews it while the bot runs to the monster or hits it, walks to it when the bot has no
	 * target, gives it up without progress. Yields to the sweep and to any other fight.
	 * @return {@code true} if this leads the bot this tick
	 */
	private boolean followPick(Player player, WorldObject target)
	{
		if (_pick == null)
		{
			return false;
		}
		if (!humanPick(player))
		{
			dropPick("");
			return false;
		}
		final long now = System.currentTimeMillis();
		final Pick pick = keptPick(player, now);
		if ((pick == null) || _reflex.sweeping())
		{
			return false;
		}
		final Monster m = pick.mob();
		if ((target != null) && (target != m))
		{
			return false; // Fights another one: the claim runs out by itself.
		}
		if (held(m, player) == AiHuntPick.Held.MINE)
		{
			pick.hold().mine();
		}
		if (pick.hold().stalled(player.calculateDistance2D(m), (target == m) && engaged(player, m), now))
		{
			giveUpPick(player, m, "no progress for " + (AiHuntPick.STALL_MS / 1000) + " s");
			return false;
		}
		pick.hold().renew(now);
		AiHuntPick.claim(m.getObjectId(), _bot.getName(), now);
		if (target == m)
		{
			return false;
		}
		_lastPrey = now;
		_idleTicks = 0;
		engage(player, m);
		return true;
	}

	/** ADR-0108: one of the best reachable monsters of {@code found} by the bot's own eye and habit ({@link AiHuntPick#choose}). */
	private Monster choosePick(Player player, List<Monster> found, ToDoubleFunction<Monster> extra, Predicate<Monster> high)
	{
		final AiHuntPick.Habit habit = habit();
		final Map<Integer, Monster> byId = new java.util.HashMap<>();
		final List<AiHuntPick.Mob> mobs = new ArrayList<>(found.size());
		for (Monster m : found)
		{
			final int id = m.getObjectId();
			final AiHuntPick.Held held = held(m, player);
			final double dist = player.calculateDistance2D(m);
			final AiHuntPick.Access access = AiHuntPick.access(held, habit, m.getCurrentHp() / Math.max(1, m.getMaxHp()), dist, _ranged, id);
			if (access != AiHuntPick.Access.NO)
			{
				byId.put(id, m);
				mobs.add(new AiHuntPick.Mob(id, AiHuntPick.weight(dist, extra.applyAsDouble(m) - (held == AiHuntPick.Held.MATE ? AiHuntPick.HELP_BONUS : 0), habit.seed(), id), high.test(m), access));
			}
		}
		final AiHuntPick.Mob best = AiHuntPick.choose(mobs, id ->
		{
			final Monster m = byId.get(id);
			return _bot.getMove().canReach(m.getX(), m.getY(), m.getZ());
		}, Rnd.nextDouble());
		final Monster pick = best == null ? null : byId.get(best.id());
		_pickHolder = null;
		if (pick != null)
		{
			final AiHuntPick.Held held = held(pick, player);
			if ((held == AiHuntPick.Held.BOT) || (held == AiHuntPick.Held.PLAYER))
			{
				_pickHolder = holderOf(pick, fights(pick)); // Round 3: only remembered - the hunt tick decides (strikesUpstart).
			}
			dbgPick("chooses " + AiBot.describeObject(player, pick) + " of " + mobs.size() + " (" + held + (habit.brazen() ? ", brazen" : "") + (habit.helper() ? ", helper" : "") + ")");
		}
		else
		{
			dbgPick("nothing to take of " + mobs.size() + " within " + AiHuntPick.range());
		}
		return pick;
	}

	/** ADR-0108: the monsters of {@code near} within {@code range} of {@code m} that pass {@code who} (from the list of the one search, no new one). */
	private static int around(List<Monster> near, Monster m, int range, Predicate<Monster> who)
	{
		int count = 0;
		for (Monster o : near)
		{
			if ((o != m) && (o.calculateDistance3D(m) <= range) && who.test(o))
			{
				count++;
			}
		}
		return count;
	}

	/** ADR-0108: the PICK line, at most every {@link AiHuntPick#LOG_GAP_MS}. */
	private void dbgPick(String text)
	{
		final long now = System.currentTimeMillis();
		if (((now - _pickLogged) >= AiHuntPick.LOG_GAP_MS) && dbg())
		{
			_pickLogged = now;
			dbg("COMBAT", "PICK: " + text);
		}
	}

	/** R4-fix2: a monster the bot already hit (HP below max) or that fights it is finished, never dropped for another one. */
	private static boolean engaged(Player player, Monster m)
	{
		return AiBot.onMe(m, player) || (m.getCurrentHp() < m.getMaxHp());
	}

	/**
	 * R4-fix2: how many levels above itself the bot looks for monsters: {@value #SEEK_MAX_LEVEL_ABOVE}, but 0 while it is weak -
	 * a weapon below its grade, death penalty 2+, a caster without attack spells (an orc mystic below level 7 punches; ADR-0124: a healer with a spell for the undead only), or after
	 * AiCoach found "too strong" / sent it to weaker monsters. Potions do not count (user: a well-dressed bot copes without).
	 */
	private int levelAbove(Player player)
	{
		final long now = System.currentTimeMillis();
		final boolean weakWeapon = AiSocial.weaponGrade(player) < AiBrain.gradeForLevel(player.getLevel());
		final boolean noSpells = AiSocial.profile(player).mage() && !AiMana.armed(player, null) && !((AiTactics.role(player) == AiTactics.Role.SUMMONER) && player.hasServitor());
		return weakWeapon || (now < _levelCapUntil) || isRetreating() || (player.getDeathPenaltyBuffLevel() >= 2) || noSpells ? 0 : SEEK_MAX_LEVEL_ABOVE;
	}

	/**
	 * A spot of radius 1500 around the bot for its level.
	 * @param byPlayer {@code true} for a player's "hunt here", {@code false} when no zone is reachable (fallback)
	 */
	void setSpotHere(Player player, boolean byPlayer)
	{
		final int level = player.getLevel();
		_manualZone = new AiData.Zone(-1, "место рядом с " + AiBot.pos(player), player.getX(), player.getY(), player.getZ(), 1500, Math.max(1, level - 5), level + 5, level, 0, 0, "", null);
		_manualByPlayer = byPlayer;
		_fallbackSince = System.currentTimeMillis();
		if (byPlayer)
		{
			_townReplanUntil = 0; // A player's "hunt here" wins over the re-plan.
		}
		_inZone = true;
		_spot = _manualZone.spots()[0];
		_lastPrey = System.currentTimeMillis();
		_emptyReported = false;
		if (dbg())
		{
			dbg("ZONE", "manual hunting spot set here (" + (byPlayer ? "asked by a player" : "fallback") + "): " + AiBot.pos(player) + " r1500 lvl " + Math.max(1, level - 5) + "-" + (level + 5));
		}
	}

	// ---------------------------------------------------------------- autoplay on / off

	/**
	 * Enables the built-in autoplay + auto use: attack monsters (not raids) in short range, use known damage skills,
	 * pick up drops, do not steal other players' mobs. In a party the autoplay takes the leader's target (11.12: the module's
	 * {@link #assistPick} through core hook H17 - the core's AssistLeader is off) and the member follows him ({@link #followLeader}).
	 */
	void startHunting()
	{
		final Player player = _bot.getPlayer();
		if ((player == null) || player.isDead())
		{
			return;
		}
		final AutoPlaySettingsHolder settings = player.getAutoPlaySettings();
		settings.setNextTargetMode(TARGET_MODE_MONSTERS);
		settings.setPickup(!_loot.minds(player)); // ADR-0129: the fast hunt collects itself.
		settings.setShortRange(false); // Core 28.11 (user: "they run a few metres and hit a couple of monsters, the spot is full"): the long search range.
		settings.setRespectfulHunting(true);

		final AutoUseSettingsHolder use = player.getAutoUseSettings();
		AiReflex.refreshAutoSkills(player);
		syncHand(player); // Core 07.12b: was "the summoner with a pet - no hand" (Core 19.11); now every mystic (AiMana.hand).
		AiReflex.refreshAutoBuffs(player); // Core 06.11b: also drops heals put into auto buffs by older builds.

		if (AiSiege.busy(_bot))
		{
			// Core 27.11d (user quiz 27.11 "the core's autoplay off in a siege"; the test 27.11: 710 starts in 14 min, it pulled the targets):
			// the siege picks the targets - only the auto buffs, potions and shots work (the core uses the auto attack skills only while
			// autoplaying). Only the bots on siege duty (AiSiege.assign: the registered clans' fighters); the duty ends with the siege -
			// the next setHunting(true) of the bot's mode starts the autoplay again.
			AutoUseTaskManager.getInstance().startAutoUseTask(player);
			return;
		}
		AutoPlayTaskManager.getInstance().startAutoPlay(player);
		AutoUseTaskManager.getInstance().startAutoUseTask(player);
		_reflex.start();
		if (dbg())
		{
			dbg("HUNT", "autoplay START at " + AiBot.pos(player) + ": auto skills " + AiBot.skillNames(player, use.getAutoSkills()) + ", auto buffs " + AiBot.skillNames(player, use.getAutoBuffs()) + ", actions " + use.getAutoActions() + ", soulshots " + player.getAutoSoulShot());
		}
	}

	void stopHunting()
	{
		final Player player = _bot.getPlayer();
		if (player != null)
		{
			if (dbg() && player.isAutoPlaying())
			{
				dbg("HUNT", "autoplay STOP at " + AiBot.pos(player) + " (mode " + _bot.getGoals().describe() + _bot.getGoals().debugTrip() + ")");
			}
			AutoPlayTaskManager.getInstance().stopAutoPlay(player);
			AutoUseTaskManager.getInstance().stopAutoUseTask(player);
		}
		dropPick(""); // ADR-0108: another mode, a trip, a rest - the claimed monster is free for the others.
		_reflex.stop();
	}

	/**
	 * ADR-0055 (owner quiz 12.12): the autoplay is never started while the bot reads a Scroll of Escape / casts /unstuck - whoever asks
	 * (a mode applied again, a goal, a late task). Stopping it is always allowed; the clearing of monsters before a reading
	 * (AiBot#isEscaping without the reading) fights on.
	 */
	static boolean mayStart(boolean hunting, boolean readingEscape)
	{
		return !(hunting && readingEscape);
	}

	void setHunting(boolean hunting)
	{
		final Player player = _bot.getPlayer();
		if (player == null)
		{
			return;
		}
		if (hunting && _bot.inFlight())
		{
			return; // User 25.12: a vulnerable support leaving its monsters - no autoplay, whoever asks (a mode applied again after a fight).
		}
		if (!mayStart(hunting, _bot.isReadingEscape()))
		{
			// ADR-0055 (log 12.12, Torina: /unstuck started 13:06:42.8, the mode applied again 0.6 s later - AiCombat.endFight re-applies it
			// 1.5 s after a fight - and the autoplay ran the bot to the monsters while it "read"; the reading broke, the trip gave up).
			if (dbg())
			{
				dbg("HUNT", "autoplay NOT started: the bot reads " + _bot.escapeText());
			}
			return;
		}
		if (hunting && !player.isAutoPlaying())
		{
			startHunting();
		}
		else if (!hunting && player.isAutoPlaying())
		{
			stopHunting();
		}
		if (hunting && !player.isDead())
		{
			manaFight(player); // Core 07.12b: every fighting tick - the ladder of a mystic low on mana and the hand gate.
		}
	}

	// ---------------------------------------------------------------- Core 07.12b: the mana of the mystics (AiMana)

	/** Core 07.12b: may the bot hit monsters by hand now (AiMana.hand; read by AiBot.attack). */
	boolean handAllowed(Player player)
	{
		return _bot.getMana().hand(player, AiMana.armed(player));
	}

	/** An aggressive monster of about its level (within 10) within 500 - nobody sits in its face (the field rest). */
	private static boolean aggroNear(Player player)
	{
		return World.getNearestVisibleObjectInRange(player, Monster.class, 500, m -> !m.isAlikeDead() && m.isAggressive() && (Math.abs(m.getLevel() - player.getLevel()) < 10)) != null;
	}

	/**
	 * Core 07.12b (review 07.12): the field rest is allowed here and now - no "rest does not heal" pause, not under the limits, not in a
	 * siege, no aggressive monster close (the same refusals as {@link #rest}). False: "must sit but may not" - AiMana.step drinks / hits.
	 */
	private boolean canSit(Player player)
	{
		return (System.currentTimeMillis() >= _noRestUntil) && !AiLimits.underLimits(player) && !player.isInsideZone(ZoneId.SIEGE) && !aggroNear(player);
	}

	/**
	 * Core 07.12b (user quiz 07.12): the auto attack action of the autoplay follows AiMana.hand - without it the core treats the bot as
	 * a caster (AutoPlayTaskManager.isMageCaster: it walks into range and never hits). The collection is live, the next autoplay tick
	 * sees it. A gate just closed drops a melee attack on a monster in progress (casts are another intention).
	 */
	void syncHand(Player player)
	{
		final java.util.Collection<Integer> actions = player.getAutoUseSettings().getAutoActions();
		if (handAllowed(player))
		{
			if (!actions.contains(AUTO_ATTACK_ACTION))
			{
				actions.add(AUTO_ATTACK_ACTION);
			}
			return;
		}
		actions.remove(Integer.valueOf(AUTO_ATTACK_ACTION));
		if (player.isAutoPlaying() && (player.getAI().getIntention() == Intention.ATTACK) && (player.getAI().getAttackTarget() instanceof Monster))
		{
			player.getAI().setIntentionActive();
		}
	}

	/**
	 * Core 07.12b (user quiz 07.12): must the bot fight - AiMana.mustFight over the monsters pressing it and its party ({@link #pressing}).
	 * Only for the rest of mana / fatigue (AiHunt.rest, AiGoals.assistRest, AiPull start); the PRESS choice of a target keeps {@link #pressed}.
	 */
	boolean mustFight(Player me)
	{
		final List<Monster> press = pressing(me);
		if (press.isEmpty())
		{
			return false;
		}
		final List<AiMana.Hit> hits = new ArrayList<>(press.size());
		for (Monster m : press)
		{
			hits.add(AiMana.hit(me, m));
		}
		return AiMana.mustFight(hits);
	}

	/**
	 * Core 07.12b: the ladder step of the bot now (AiMana.step); HUNT at once for a fighter or a mystic not out of mana (AiMana.out: MP above
	 * AiMana.REST_AT and enough for one of its attack skills - review 07.12). {@code canSit} - {@link #canSit}.
	 */
	AiMana.Step manaStep(Player player)
	{
		final boolean mystic = AiMana.mysticOnMana(player); // ADR-0055: not while it holds a cursed weapon - it fights by hand, the mana means nothing.
		final double mp = AiMana.share(player.getCurrentMp(), player.getMaxMp());
		final int cost = AiMana.cheapestCast(player);
		final boolean armed = cost >= 0;
		final boolean canCast = armed && (player.getCurrentMp() >= cost);
		if (!AiMana.out(mystic, mp, armed, canCast))
		{
			return AiMana.Step.HUNT;
		}
		final boolean target = (player.getTarget() instanceof Creature c) && !c.isAlikeDead() && c.isMonster();
		final boolean petAlive = (AiTactics.role(player) == AiTactics.Role.SUMMONER) && player.hasServitor() && (player.getSummon() != null) && !player.getSummon().isDead();
		final long potions = player.getInventory().getInventoryItemCount(AiBrain.MANA_POTION, -1);
		return AiMana.step(true, mp, armed, canCast, target, mustFight(player), canSit(player), petAlive, potions, _bot.getMana().potionsUsed());
	}

	/**
	 * Core 07.12b (user quiz 07.12): a fighting tick of a mystic low on mana - a mana potion while it must fight and has no MP for a skill
	 * (at most AiMana.POTIONS_PER_FIGHT a fight; AiRaid.drinkMana), the hand as the last resort; then the hand gate of the autoplay.
	 */
	private void manaFight(Player player)
	{
		final AiMana mana = _bot.getMana();
		final AiMana.Step step = manaStep(player);
		// Core 07.12b (review 07.12): the fight's potions end with the fight - nothing it must fight and the core's combat stance gone.
		final boolean fightOver = (mana.potionsUsed() > 0) && !player.isInCombat() && !mustFight(player);
		final AiMana.Step was = mana.update(step, fightOver);
		if ((step == AiMana.Step.POTION) && AiRaid.drinkMana(player))
		{
			mana.drank();
			if (was != AiMana.Step.POTION)
			{
				_bot.event("rest", "мана кончилась, а сесть нельзя - пью банку маны (" + mana.potionsUsed() + " из " + AiMana.POTIONS_PER_FIGHT + " на бой)");
			}
		}
		else if ((step == AiMana.Step.HAND) && (was != AiMana.Step.HAND))
		{
			_bot.event("rest", "мана кончилась, банок нет - добиваю рукой, потом сяду");
		}
		if (dbg() && (step != was) && (step != AiMana.Step.HUNT))
		{
			dbg("HUNT", "MANA " + step + " (MP " + (int) player.getCurrentMp() + "/" + player.getMaxMp() + ", potions drunk " + mana.potionsUsed() + ")");
		}
		syncHand(player);
	}

	// ---------------------------------------------------------------- HUNT tick

	void tick()
	{
		try
		{
			final Player player = _bot.getPlayer();
			if ((player == null) || player.isDead() || player.isTeleporting())
			{
				return;
			}
			final String karmaRevive = _karmaRevive;
			if (karmaRevive != null)
			{
				_karmaRevive = null;
				if (player.getKarma() > 0)
				{
					karmaHunt(player, karmaRevive); // Core 01.12b: out of the guards' circle to monsters first, the town after the karma.
				}
			}
			if (guardTick(player))
			{
				return; // Core 04.12: a red name with no way to wash it off walks to the town guards to die (each death - a quarter of the karma).
			}
			if ((!player.isInParty() || _bot.getGroup().mayFlee()) && panic(player))
			{
				return; // R4-fix2: escaped to town with a Scroll of Escape.
			}
			if (defendPets(player))
			{
				if (_inZone && AiPartyPairs.on() && player.isInParty())
				{
					pairTick(player, currentZone(), pressing(player)); // ADR-0108 (round 3): the pet holds the leader's monster - the other pairs keep theirs.
				}
				return; // Core 04.12: a monster on its pet or a party mate's pet - fought first (the party assists the leader's target).
			}
			if (!_manualByPlayer && _bot.getGroup().waitsForParty(player))
			{
				waitForParty(player); // ADR-0114: a Shillien Elder never hunts alone.
				return;
			}
			// Autoplay's party assist leaves the AI in FOLLOW; after leaving the party the bot would follow forever.
			if (!player.isInParty() && (player.getAI().getIntention() == Intention.FOLLOW))
			{
				player.getAI().setIntentionActive();
			}
			// In a party the autoplay assists the leader; no own zone logic (R4-fix U7: unless the party helps with the bot's quest).
			// Phase 2: the leader of a party the bots made hunts with its own zone logic (the members assist it, AiGroup).
			final org.l2jmobius.gameserver.entity.groups.Party huntParty = player.getParty(); // Once: the party may break up meanwhile (another thread).
			if ((huntParty != null) && !_bot.getQuest().isPartyQuest() && !_bot.getGroup().leadsHunt())
			{
				if (dbg() && !player.isAutoPlaying())
				{
					dbg("HUNT", "in a party: autoplay assists the leader " + AiBot.describeObject(player, huntParty.getLeader()));
				}
				// Core 07.12b (user quiz 07.12): a mystic out of mana in somebody's party (a living player's too) sits and regenerates like on
				// its own hunt - without this it stood with a target and neither cast nor hit (no hand for the mystics). A monster it must
				// fight keeps it up (rest() refuses and stands it up), the rest of the time it sits until AiMana's stand threshold.
				if (AiGroup.isMystic(player) && (_resting || lowOnMana(player)) && rest(player, false))
				{
					_idleTicks = 0;
					return;
				}
				setHunting(true);
				_idleTicks = 0;
				if (followLeader(player, huntParty.getLeader()))
				{
					return; // 11.12 (walk quiz): out of a fight - its place of the fan behind the leader (the core's AssistLeader is off).
				}
				focusAttacker(player); // Core 04.12b: the monsters on it and its mates first (the leader's target if it is one of them).
				return;
			}

			if (_townReplanUntil > 0)
			{
				townReplan(player);
				return; // N1: on the way to town to choose a zone from there.
			}
			final AiData.Zone zone = chooseZone(player);
			if ((zone == null) && (_townReplanUntil > 0))
			{
				return; // N1: chooseZone just sent the bot to town.
			}
			if ((zone != null) && (zone == _dungeonZone) && (_dungeonUntil > 0) && dungeonWalk(player, zone))
			{
				return; // Core 01.12b: to the next spot of the dungeon by the geodata, not by the roads (travel).
			}
			if ((zone != null) && !atSpot(zone, zone == _dungeonZone ? Set.of() : _failedSpots, player.getX(), player.getY(), player.getZ(), _inZone ? AiRoutes.IN_SPOT + 600 : AiRoutes.IN_SPOT))
			{
				travel(player, zone);
				return;
			}
			if ((zone != null) && (zone == _questZone) && _questTravelOnly)
			{
				setHunting(_bot.isUnderAttack());
				return; // Arrived: the quest engine walks to its NPC.
			}
			if (!_inZone && (zone != null))
			{
				if (dbg())
				{
					dbg("ZONE", "inside zone #" + zone.id() + " " + zone.name() + " at " + AiBot.pos(player) + " - hunting");
				}
				_bot.event("zone", "пришёл на место охоты: " + zone.name());
				_lastPrey = System.currentTimeMillis();
				_emptyReported = false;
			}
			_inZone = true;
			_blockedZones = 0;
			hunt(player, zone);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBot: hunt tick failed for " + _bot.getName(), e);
			if (dbg())
			{
				dbg("SYS", "HUNT TICK EXCEPTION " + e);
			}
		}
	}

	/**
	 * Core 07.11 (07.11 night: Lv 40-48 bots with No grade weapons hunted Lv 43-47 monsters and died ~6 times an hour, AiCoach cause
	 * GEAR in 2 800 of 3 700 failures): levels the bot hunts below its own because its gear is behind its level - 5 per grade of the
	 * weapon below the level's grade, 2 per grade of the body armor; at most 12. A new grade (20, 40, 52, 61, 76) counts from 3
	 * levels later - the gear is bought on the next trip.
	 */
	static int gearLag(Player player)
	{
		final int expected = AiBrain.gradeForLevel(Math.max(1, player.getLevel() - 3)); // 3 levels of grace after a new grade opens.
		final int weapon = AiSocial.weaponGrade(player);
		final org.l2jmobius.gameserver.entity.item.instance.Item chest = player.getInventory().getPaperdollItem(org.l2jmobius.gameserver.entity.itemcontainer.Inventory.PAPERDOLL_CHEST);
		final AiData.Gear cg = chest == null ? null : AiData.getGear(chest.getId());
		// ADR-0077 (owner quiz 16.12): the No grade robe the D row of the bot's plan names (Devotion) counts as D.
		final int armor = cg == null ? 0 : (cg.grade() == 0) && (expected >= 1) ? AiBrain.planGrade(AiSocial.profile(player), cg, player.getLevel()) : cg.grade();
		return Math.min(12, (Math.max(0, expected - weapon) * 5) + (Math.max(0, expected - armor) * 2));
	}

	/** Spot nearest to the bot (where it hunts now); a spot it has found empty or unreachable only when no other is left. */
	static int[] nearestSpot(AiData.Zone zone, Set<Integer> failed, int x, int y)
	{
		int[] best = null;
		int[] any = zone.spots()[0];
		for (int i = 0; i < zone.spots().length; i++)
		{
			final int[] s = zone.spots()[i];
			final double d = Math.hypot(s[0] - x, s[1] - y);
			if (d < Math.hypot(any[0] - x, any[1] - y))
			{
				any = s;
			}
			if (!failed.contains(i) && ((best == null) || (d < Math.hypot(best[0] - x, best[1] - y))))
			{
				best = s;
			}
		}
		return best != null ? best : any;
	}

	/**
	 * ADR-0120 (run 25.12, Breka's Stronghold: 13 488 "no monster" lines - a bot below the cliff called its spot empty and was "inside the
	 * zone" again on the next tick by the same spot): the bot has arrived only at a spot it has not found empty. Nothing failed - the zone's
	 * own rule.
	 */
	static boolean atSpot(AiData.Zone zone, Set<Integer> failed, int x, int y, int z, int range)
	{
		if (failed.isEmpty())
		{
			return zone.near(x, y, z, range);
		}
		for (int i = 0; i < zone.spots().length; i++)
		{
			final int[] s = zone.spots()[i];
			if (!failed.contains(i) && (Math.hypot(s[0] - x, s[1] - y) <= range) && ((s.length < 3) || (Math.abs(s[2] - z) <= AiData.Zone.FLOOR_GAP)))
			{
				return true;
			}
		}
		return false;
	}

	/** ADR-0120: is there a middle of the spot to walk on to (the dungeon has its own walk). */
	static boolean walksOn(boolean dungeon, boolean failed, double dist)
	{
		return !dungeon && !failed && (dist > SPOT_CENTER);
	}

	/**
	 * ADR-0146 (quest lab 27.12, Q211: a bot stood 600 above Gorr, 80 from his spot by the map, and called the place empty): the way left to
	 * the middle of a spot - by the map, and a spot on another level ({@link AiMove#LEVEL_GAP}) is never "the middle" however near.
	 */
	static double toMiddle(int[] spot, int x, int y, int z)
	{
		final double flat = Math.hypot(spot[0] - x, spot[1] - y);
		return (spot.length >= 3) && AiMove.otherLevel(true, spot[2] - z) ? Math.max(flat, SPOT_CENTER + Math.abs(spot[2] - z)) : flat;
	}

	/** @return {@code true} while the bot walks to the middle of its spot by the geodata path (nothing else this tick) */
	private boolean walkToSpot(Player player, AiData.Zone zone)
	{
		final int[] spot = _toSpot;
		if (spot == null)
		{
			return false;
		}
		if ((zone != _toSpotZone) || !walksOn(zone == _dungeonZone, _failedSpots.contains(spotIndex(zone, spot)), toMiddle(spot, player.getX(), player.getY(), player.getZ())))
		{
			_toSpot = null;
			return false;
		}
		final AiMove.Result r = _bot.getMove().goLevel(spot[0], spot[1], spot[2], SPOT_CENTER - 50, "идёт к середине места охоты");
		if (r == AiMove.Result.MOVING)
		{
			_lastPrey = System.currentTimeMillis();
			return true;
		}
		_toSpot = null;
		if (r == AiMove.Result.BLOCKED)
		{
			_lastPrey = 0; // No way there: the spot is empty for this bot at once.
		}
		return false;
	}
	
	private static int spotIndex(AiData.Zone zone, int[] spot)
	{
		for (int i = 0; i < zone.spots().length; i++)
		{
			if (zone.spots()[i] == spot)
			{
				return i;
			}
		}
		return -1;
	}

	/** Core 19.11b: a Seven Signs dungeon outing - its zone is kept until this time (AiSignsDungeon takes the bot out). */
	private volatile long _dungeonUntil;
	/** Core 01.12b: the zone of the outing (the same object as {@link #_manualZone} while it runs), {@code null} - no outing. */
	private volatile AiData.Zone _dungeonZone;
	/** Core 01.12b: spot indexes of the dungeon zone empty or unreachable for this bot (own set: the quest engine clears the other). */
	private final Set<Integer> _dungeonFailed = ConcurrentHashMap.newKeySet();
	/** Core 01.12b: walking to the next spot of the dungeon zone (a spot was empty). */
	private boolean _dungeonWalk;
	/** Core 01.12b: every spot of the dungeon zone was empty or unreachable - AiSignsDungeon ends the outing ("empty everywhere"). */
	private volatile boolean _dungeonEmpty;
	/** Core 01.12b: spots of the dungeon zone this close to an empty place count as seen empty too (their monsters were in sight). */
	private static final int DUNGEON_SEEN = 1500;
	/** Core 01.12b: a dungeon spot is reached this close (the same as a zone spot in {@link #travel}). */
	private static final int DUNGEON_ARRIVE = 600;

	/**
	 * Core 19.11b (user 19.11: "one of their spots"): the bot was sent inside a necropolis / catacomb by its guide - it hunts that zone
	 * until {@code until}; AiSignsDungeon takes it out (SoE, else /unstuck, in a quiet moment).
	 */
	void dungeonAt(AiData.Zone zone, long until)
	{
		_manualZone = zone;
		_manualByPlayer = false;
		_dungeonZone = zone;
		_dungeonFailed.clear();
		_dungeonWalk = false;
		_dungeonEmpty = false;
		_dungeonUntil = until;
		AiCrewMemory.entered(_bot.getName(), (_bot.getPlayer() != null) && _bot.getPlayer().isInParty(), System.currentTimeMillis()); // Third look: a crew's run is counted from the entrance.
		_townReplanUntil = 0;
		_badZones.remove(zone.id());
		_zone = null;
		_inZone = false;
		_spot = null;
		_lastPrey = System.currentTimeMillis();
		_bot.getMove().reset();
		if (dbg())
		{
			dbg("ZONE", "SEVEN SIGNS DUNGEON: hunts " + zone.name() + " (#" + zone.id() + ", lvl " + zone.lvlMin() + "-" + zone.lvlMax() + ", " + zone.spots().length + " spots) for " + ((until - System.currentTimeMillis()) / 60_000) + " min");
		}
	}

	// ---------------------------------------------------------------- ADR-0143: the room of the dungeon lab

	private volatile boolean _labRoom;
	private volatile boolean _labStay;
	private volatile boolean _labStrict;
	private volatile int _labX;
	private volatile int _labY;
	private volatile int _labZ;
	private volatile int _labLeash;
	/** ADR-1001: the outline of the lab's room (x0, y0, x1, y1, ...), {@code null} - the room is the leash around its point. */
	private volatile int[] _labShape;

	/**
	 * ADR-0143 (owner quiz 25.12): the dungeon lab gives its bot a room - a point and a leash. The bot hunts there with its usual fight
	 * (the same search, press, pairs, rest), takes no monster farther than the leash from the point unless it already fights the bot or
	 * its party, and never leaves the place by itself: an empty room is waited out (the lab moves it on).
	 * @param strict a monster outside the leash is taken only when it fights the bot itself (a train: the group waits at its place)
	 */
	void labRoom(String name, int x, int y, int z, int leash, boolean strict)
	{
		_labStrict = strict;
		_labLeash = leash;
		_labShape = null; // The lab names the outline after the room, every time (labShape).
		if (_labRoom && (_labX == x) && (_labY == y) && (_labZ == z) && (_manualZone != null))
		{
			return;
		}
		_labX = x;
		_labY = y;
		_labZ = z;
		_labRoom = true;
		_manualZone = new AiData.Zone(-1, name, x, y, z, leash, 1, 99, 1, 0, 0, "", null);
		_manualByPlayer = true;
		_fallbackSince = System.currentTimeMillis();
		_townReplanUntil = 0;
		_zone = null;
		_inZone = true; // The lab itself walks the bot to the room (AiDungeonLab.drive) - no travel by the roads under the ground.
		_spot = _manualZone.spots()[0];
		_lastPrey = System.currentTimeMillis();
		_emptyReported = false;
		if (dbg())
		{
			dbg("ZONE", "DUNGEON LAB: the room " + name + " at " + x + "," + y + "," + z + ", leash " + leash + (strict ? ", the party's monsters outside it are not taken" : ""));
		}
	}

	/**
	 * ADR-1001 (owner 28.12: "the whole room must be covered by the zone ... the bot must see the whole room"): the room given by
	 * {@link #labRoom} has an outline - a monster is the room's when it stands inside it (or a step over its border).
	 */
	void labShape(int[] outline)
	{
		_labShape = outline;
	}

	/** ADR-0143: a bot of the dungeon lab does not run away and reads no scroll when about to die (the owner's switch; on - while it stands). */
	void labStay(boolean stay)
	{
		_labStay = stay;
	}

	/** ADR-0143: a bot of the dungeon lab keeps to its room - the autoplay does not lead it to a monster outside the leash. */
	Creature labAutoPlay(Player me, Creature core)
	{
		final Creature picked = autoPlayTarget(me, core);
		return _labRoom && (picked instanceof Monster m) && !labOk(me, m) ? null : picked;
	}

	/** ADR-0143: the lab takes its room back (hold, reset, deletion). */
	void labRoomOff()
	{
		if (!_labRoom)
		{
			return;
		}
		_labRoom = false;
		_manualZone = null;
		_manualByPlayer = false;
		_zone = null;
		_inZone = false;
		_spot = null;
		_fleeUntil = 0;
		_fleeTo = null;
		dropPick("");
	}

	/** ADR-0143: a lab bot died or was put back to the start - the run and the claimed monster are dropped; no coach, no measures. */
	void labDeath()
	{
		_fleeUntil = 0;
		_fleeTo = null;
		dropPick("");
	}

	/** ADR-0143 (first run 26.12): why a lab bot sees no monster to take - the first rule each live one near fails; a debug line only. */
	private void labWhy(Player player, AiData.Zone zone, int reach, boolean human)
	{
		// ADR-0143: why a lab bot sees no monster to take - the first rule each one near fails.
		final StringBuilder why = new StringBuilder();
		for (Monster m : World.getVisibleObjectsInRange(player, Monster.class, reach))
		{
			if (m.isAlikeDead())
			{
				continue;
			}
			why.append(why.length() == 0 ? "" : "; ").append(m.getName()).append(' ').append((int) player.calculateDistance2D(m)).append(": ").append(!labOk(player, m) ? "out of the room" : _pairSkip.contains(m.getObjectId()) ? "other pair" : m.isInsideZone(ZoneId.PEACE) ? "peace" : !m.isAutoAttackable(player) ? "not attackable" : ((zone != null) && !zone.near(m.getX(), m.getY(), AiRoutes.IN_SPOT + 400)) ? "out of the zone spot" : (human && _pickIgnore.containsKey(m.getObjectId()) && !AiBot.onMe(m, player)) ? "ignored" : !freeOrMine(m, player) ? "held by another" : "ok?");
		}
		dbg("HUNT", "LAB: nothing to take within " + reach + " - " + (why.length() == 0 ? "no live monster" : why));
	}

	/** ADR-0143: a monster the lab bot may take - inside the leash of its room, or one that fights it or its party already. */
	private boolean labOk(Player me, Monster m)
	{
		final long dx = m.getX() - _labX;
		final long dy = m.getY() - _labY;
		final long leash = _labLeash;
		final int[] shape = _labShape;
		if (shape != null ? AiDungeonPlan.near(shape, m.getX(), m.getY(), AiDungeonPlan.EDGE) : ((dx * dx) + (dy * dy)) <= (leash * leash))
		{
			return true;
		}
		final Creature victim = AiBot.victimOf(m);
		return (victim == me) || ((victim != null) && (victim == me.getSummon())) || (!_labStrict && (victim instanceof Player v) && me.isInParty() && (v.getParty() == me.getParty()));
	}

	/**
	 * ADR-1001 (owner 28.12: "they do not see a part of the room or its monsters ... the bot must see the whole room"): on a
	 * dungeon outing a monster inside a room of the dungeon's plan is the zone's even when it stands farther from every spot
	 * than a spot reaches - the room is taken by its outline.
	 */
	private boolean dungeonRoom(AiData.Zone zone, Monster m)
	{
		return (zone == _dungeonZone) && (_dungeonUntil > 0) && AiDungeonPlan.room(m.getX(), m.getY(), m.getZ());
	}

	/** Core 19.11b: the end of a dungeon outing (the zones by level again). */
	void leaveDungeon()
	{
		AiSignsWalk.left(_bot); // Owner 29.12: a party made inside the dungeon ends with the outing.
		_labRoom = false; // ADR-1005: the room the walk of the outing (AiSignsWalk) led it to.
		_manualByPlayer = false; // The review of 29.12 (second look): the walk's rooms set it (labRoom) - the next hunt is the bot's own again.
		_labShape = null;
		_labStrict = false;
		_labStay = false;
		_dungeonUntil = 0;
		_dungeonZone = null;
		_dungeonFailed.clear();
		_dungeonWalk = false;
		_dungeonEmpty = false;
		_manualZone = null;
		_zone = null;
		_inZone = false;
		_spot = null;
	}

	/** Core 19.11b: {@code 0}, or when the dungeon outing ends. */
	long dungeonUntil()
	{
		return _dungeonUntil;
	}

	/** Owner 29.12: the bot stays inside with its party longer than its own time (AiSignsWalk.stays). */
	void dungeonStay(long until)
	{
		if (_dungeonUntil > 0)
		{
			_dungeonUntil = Math.max(_dungeonUntil, until);
		}
	}

	/** ADR-1005 (AiSignsWalk): no room of the group's level is left - the outing ends "empty". */
	void dungeonCleared()
	{
		_dungeonEmpty = true;
	}

	/** Core 01.12b: every spot of the outing's zone was empty or unreachable for this bot (AiSignsDungeon: "empty everywhere"). */
	boolean dungeonEmpty()
	{
		return _dungeonEmpty;
	}

	/**
	 * Core 01.12b (user quiz 01.12): a Seven Signs dungeon has no roads (no journey planner under the ground) - the bot walks to the next
	 * spot of its zone by the geodata (AiMove: the geodata path for a goal within {@value AiMove#GEO_GOAL}), fighting back on the way; a
	 * spot it cannot reach counts as empty; no spot left - it waits for AiSignsDungeon to end the outing ("empty everywhere").
	 * @return {@code true} while the bot walks to a spot of the dungeon (nothing else this tick)
	 */
	private boolean dungeonWalk(Player player, AiData.Zone zone)
	{
		if (!_dungeonWalk && zone.near(player.getX(), player.getY(), player.getZ(), _inZone ? AiRoutes.IN_SPOT + 600 : AiRoutes.IN_SPOT))
		{
			return false; // At a spot: the hunt.
		}
		_inZone = false;
		if (_bot.isUnderAttack() || pressed(player)) // Core 04.12b: a monster on a party mate too.
		{
			setHunting(true); // Fight back, like on the way to a zone.
			focusAttacker(player);
			return true;
		}
		if (player.isInCombat() && (player.getTarget() != null) && player.isAutoPlaying())
		{
			return true; // Finish the fight, then walk on.
		}
		setHunting(false);
		if (loot(player) || rest(player, true))
		{
			return true;
		}
		int[] spot = _spot;
		if ((spot == null) || _dungeonFailed.contains(spotIndex(zone, spot)))
		{
			final int next = nextDungeonSpot(zone.spots(), _dungeonFailed, player.getX(), player.getY());
			if (next < 0)
			{
				_dungeonWalk = false;
				dungeonAllEmpty(player, zone);
				return true; // Stands (fights back above) until AiSignsDungeon takes it out.
			}
			_spot = spot = zone.spots()[next];
			_dungeonWalk = true;
			if (dbg())
			{
				dbg("ZONE", "SEVEN SIGNS DUNGEON: walks to spot #" + next + " " + spot[0] + "," + spot[1] + "," + spot[2] + " by the geodata (" + (int) Math.hypot(spot[0] - player.getX(), spot[1] - player.getY()) + " straight), " + (zone.spots().length - _dungeonFailed.size()) + " of " + zone.spots().length + " spots left");
			}
		}
		final AiMove.Result result = _bot.getMove().go(spot[0], spot[1], spot[2], DUNGEON_ARRIVE, "идёт к другому месту подземелья: " + zone.name());
		if (result == AiMove.Result.ARRIVED)
		{
			_dungeonWalk = false;
			_lastPrey = System.currentTimeMillis();
			if (dbg())
			{
				dbg("ZONE", "SEVEN SIGNS DUNGEON: at spot " + spot[0] + "," + spot[1] + "," + spot[2] + " - hunting");
			}
			return false;
		}
		if (result == AiMove.Result.BLOCKED)
		{
			_dungeonFailed.add(spotIndex(zone, spot));
			_spot = null;
			if (dbg())
			{
				dbg("ZONE", "SEVEN SIGNS DUNGEON: spot " + spot[0] + "," + spot[1] + "," + spot[2] + " UNREACHABLE from " + AiBot.pos(player) + " - " + (zone.spots().length - _dungeonFailed.size()) + " spot(s) left");
			}
		}
		return true;
	}

	/** Core 01.12b: no spot of the dungeon zone is left - said once; AiSignsDungeon ends the outing. */
	private void dungeonAllEmpty(Player player, AiData.Zone zone)
	{
		if (!_dungeonEmpty)
		{
			_dungeonEmpty = true;
			if (dbg())
			{
				dbg("ZONE", "SEVEN SIGNS DUNGEON: all " + zone.spots().length + " spots of " + zone.name() + " EMPTY or unreachable (at " + AiBot.pos(player) + ") - the outing ends");
			}
		}
	}

	/** Core 01.12b: the index of the spot nearest to (x, y) that is not in {@code failed}; {@code -1} - every spot failed. */
	static int nextDungeonSpot(int[][] spots, Set<Integer> failed, int x, int y)
	{
		int best = -1;
		double bestDistance = Double.MAX_VALUE;
		for (int i = 0; i < spots.length; i++)
		{
			final double d = Math.hypot(spots[i][0] - x, spots[i][1] - y);
			if (!failed.contains(i) && (d < bestDistance))
			{
				bestDistance = d;
				best = i;
			}
		}
		return best;
	}

	/**
	 * Core 01.12b: the place at (x, y) was empty - every spot not failed yet within {@code range} is marked failed (seen empty), at least the
	 * nearest one not failed yet. @return how many spots were marked now
	 */
	static int markEmptyAround(int[][] spots, Set<Integer> failed, int x, int y, int range)
	{
		int marked = 0;
		for (int i = 0; i < spots.length; i++)
		{
			if (!failed.contains(i) && (Math.hypot(spots[i][0] - x, spots[i][1] - y) <= range))
			{
				failed.add(i);
				marked++;
			}
		}
		if (marked == 0)
		{
			final int nearest = nextDungeonSpot(spots, failed, x, y);
			if (nearest >= 0)
			{
				failed.add(nearest);
				marked++;
			}
		}
		return marked;
	}

	/**
	 * Core 17.11c (user quiz): back to the place of a lost fight over it until {@code until} - its zone, or a spot zone there - the
	 * winners are attacked on sight there (AiRival).
	 */
	void revengeAt(AiData.Zone zone, int x, int y, int z, long until)
	{
		final Player player = _bot.getPlayer();
		final int level = player == null ? 1 : player.getLevel();
		_manualZone = zone != null ? zone : new AiData.Zone(-1, "место проигранного боя", x, y, z, 1500, Math.max(1, level - 5), level + 5, level, 0, 0, "", null);
		_revengeUntil = until;
		_badZones.remove(_manualZone.id());
		_inZone = false;
		_spot = null;
		if (dbg())
		{
			dbg("ZONE", "REVENGE: back to " + _manualZone.name() + " for " + ((until - System.currentTimeMillis()) / 60_000) + " min");
		}
	}

	/** Core 30.11 (user quiz 30.11): the revenge is called off before its time (AiConflict) - zones by level again. */
	void endRevenge()
	{
		if (_revengeUntil > 0)
		{
			_revengeUntil = 0;
			_manualZone = null;
			_inZone = false;
			_spot = null;
			if (dbg())
			{
				dbg("ZONE", "REVENGE called off - zones by level again");
			}
		}
	}

	/**
	 * Core 01.12b (user quiz 01.12: "a dungeon by the working level of the hunt"): the level the bot hunts at - its level with the career
	 * risk, minus the gear behind the level, a caster without potions and spiritshots, the AiCoach retreat / level cap. {@link #chooseZone}
	 * and the Seven Signs dungeon choice (AiSignsDungeon) take their zones by it.
	 * ADR-0108 (owner quiz 24.12: "by the strength of the pack"; before - the senior member's level minus the gear lag of the WORST one: a
	 * party of 7 at 26-31 stood on monsters 23-27): a party leader takes the average level of the members with a bonus for their number, minus
	 * the average gear lag ({@link #partyWork}). A solo bot - its own level, as before. The personal penalties are kept.
	 * ADR-0075 (owner quiz 16.12): all the penalties together take at most {@value #WORK_BELOW_MAX} levels off ({@link #boundedWork}).
	 */
	int workLevel(Player player)
	{
		final int career = _bot.getCareer().levelBias(); // R4: career risk SAFE -2 / BOLD +2.
		int penalty = 0; // The gear lag (Core 07.11: gear behind the level - weaker monsters, cause GEAR in 75% of the deaths) goes apart.
		if (AiSocial.profile(player).mage() && (player.getInventory().getItemByItemId(1060) == null) && (player.getInventory().getItemByItemId(1061) == null) && (player.getInventory().getItemByItemId(AiBrain.GHP) == null) && player.getAutoSoulShot().isEmpty())
		{
			penalty += 2; // R4-fix P3: a caster without potions and spiritshots hunts 2 levels lower (30.10: Oleok, 4 deaths).
		}
		if (AiQuest.professionLate(player))
		{
			penalty += PROF_LATE_LEVELS; // Core 03.12 (user quiz 03.12): no profession yet - the old skills, weaker monsters.
		}
		if (isRetreating())
		{
			penalty += 2; // R4-fix2b: AiCoach - weaker monsters for a while (level up, earn for gear).
		}
		else if (System.currentTimeMillis() < _levelCapUntil)
		{
			penalty += 1; // R4-fix2b: AiCoach - the monsters were too strong.
		}
		final org.l2jmobius.gameserver.entity.groups.Party party = player.getParty(); // Once: the party may break up meanwhile (another thread).
		if ((party != null) && _bot.getGroup().leadsHunt())
		{
			final List<Player> members = new ArrayList<>(party.getMembers()); // A copy: a member may leave meanwhile.
			final int[] levels = new int[members.size()];
			final int[] lags = new int[members.size()];
			for (int i = 0; i < levels.length; i++)
			{
				final Player m = members.get(i);
				levels[i] = m.getLevel();
				lags[i] = gearLag(m);
			}
			return partyWork(levels, lags, career, penalty); // ADR-0108 (owner quiz 24.12): the strength of the pack.
		}
		final int base = player.getLevel();
		final int lag = gearLag(player);
		return boundedWork(base, career, lag, penalty);
	}

	/**
	 * ADR-0108 (owner quiz 24.12): the level a bot measures its targets by ({@link #notBelow}, {@link #triesBetter}): the leader of a party the
	 * bots made - the working level of the party (its zone is chosen by it), else the bot's own level.
	 */
	private int aimLevel(Player player)
	{
		return player.isInParty() && _bot.getGroup().leadsHunt() ? workLevel(player) : player.getLevel();
	}

	/**
	 * ADR-0075 (owner quiz 16.12; pure, harness): the working level - the base with the career risk, minus the gear lag and the other
	 * penalties, but never more than {@value #WORK_BELOW_MAX} below the base (they used to add up to 23 levels), at least 1.
	 */
	static int boundedWork(int base, int career, int lag, int penalty)
	{
		return Math.max(Math.max(1, base - WORK_BELOW_MAX), (base + career) - Math.max(0, lag) - Math.max(0, penalty));
	}

	/** ADR-0075 (owner quiz 16.12; pure, harness): the lowest median of a zone by level for a bot / a party of this base level, at least 1. */
	static int zoneFloor(int base)
	{
		return Math.max(1, base - ZONE_BELOW_MAX);
	}

	/** ADR-0108 (owner quiz 24.12; pure, harness): {@link #zoneFloor} of a party the bots made - by its senior member's level, at least 1. */
	static int partyZoneFloor(int top)
	{
		return Math.max(1, top - PARTY_ZONE_BELOW_MAX);
	}

	/**
	 * ADR-0075 (owner quiz 16.12): the level {@link #zoneFloor} counts from - the bot's own, for the leader of a party the bots made its
	 * senior member's ({@link #partyBase} without the career risk: the exp of a kill goes by the senior).
	 */
	private int levelBase(Player player)
	{
		final org.l2jmobius.gameserver.entity.groups.Party party = player.getParty(); // Once: the party may break up meanwhile (another thread).
		if ((party == null) || !_bot.getGroup().leadsHunt())
		{
			return player.getLevel();
		}
		final List<Player> members = new ArrayList<>(party.getMembers());
		final int[] levels = new int[members.size()];
		for (int i = 0; i < levels.length; i++)
		{
			levels[i] = members.get(i).getLevel();
		}
		return partyBase(levels, 0);
	}

	/**
	 * ADR-0075 (owner quiz 16.12; pure, harness): is the zone by level chosen now (the run 16.12: 37 726 of 42 536 choices took the same zone
	 * again, every tick). At once - no zone, a bad one, the aggressive-zone rule, or the floor has risen above it (the bot grew; a zone taken
	 * without the floor waits, {@code floorChanged} false). A zone that only does not fit - when the working level has changed since the
	 * last choice or {@link #ZONE_KEEP_MS} have passed.
	 */
	static boolean choosesZone(boolean none, boolean bad, boolean aggro, boolean belowFloor, boolean floorChanged, boolean fits, boolean workChanged, long sinceChoice)
	{
		if (none || bad || aggro || (belowFloor && floorChanged))
		{
			return true;
		}
		return (!fits || belowFloor) && (workChanged || (sinceChoice >= ZONE_KEEP_MS));
	}

	/**
	 * ADR-0075 (owner quiz 16.12; pure, harness): the hunting time in one zone without any exp. Ticks farther apart than
	 * {@link #NO_EXP_GAP_MS} (a rest, a trip, the road, a death between them) do not count; any exp or another zone - from zero again.
	 */
	static final class NoExp
	{
		private int _zoneId = Integer.MIN_VALUE;
		private long _exp;
		private long _last;
		private long _spent;

		/** A hunting tick inside the zone. @return {@code true} once {@link #NO_EXP_MS} of hunting gave no exp (then from zero again) */
		boolean tick(int zoneId, long exp, long now)
		{
			final long gap = now - _last;
			if ((zoneId != _zoneId) || (exp > _exp))
			{
				_spent = 0;
			}
			else if ((gap > 0) && (gap <= NO_EXP_GAP_MS))
			{
				_spent += gap;
			}
			_zoneId = zoneId;
			_exp = exp; // Less after a death: the next gain still counts.
			_last = now;
			if (_spent < NO_EXP_MS)
			{
				return false;
			}
			_spent = 0;
			return true;
		}
	}

	/**
	 * ADR-0075 (owner quiz 16.12: "a zone with no exp for 8 minutes is not chosen for 2 hours"): a hunting tick (inside the zone, the autoplay
	 * on). Only the zone chosen by level - not a quest / manual / farm / dungeon / revenge place, not for a red name, not in a party with a
	 * living player, not when the exp is full (the top level).
	 * @return {@code true} if the zone was given up now (the next tick chooses another one)
	 */
	private boolean noExpHere(Player player, AiData.Zone zone)
	{
		// The same object may be the revenge / farm place too, so those are asked directly; a blocked quest place leaves the zone by level.
		if ((zone == null) || (zone != _zone) || (_manualZone != null) || (_farmZone != null) || (zone == _questZone) || (player.getKarma() > 0) || !player.isAutoPlaying() || withLivingPlayer(player))
		{
			return false;
		}
		final ExperienceData table = ExperienceData.getInstance();
		if (player.getExp() >= (table.getExpForLevel(table.getMaxLevel()) - 1))
		{
			return false; // Full: the core adds nothing any more.
		}
		final long now = System.currentTimeMillis();
		if (!_noExp.tick(zone.id(), player.getExp(), now))
		{
			return false;
		}
		_badZones.put(zone.id(), now + NO_EXP_AVOID_MS);
		_zone = null;
		_spot = null;
		_failedSpots.clear();
		_inZone = false;
		_bot.getMove().reset();
		_bot.event("zone", (NO_EXP_MS / 60_000) + " минут охоты в " + zone.name() + " не дали опыта - ищу другое место");
		if (dbg())
		{
			dbg("ZONE", "zone #" + zone.id() + " " + zone.name() + " lvl " + zone.lvlMin() + "-" + zone.lvlMax() + " (median " + zone.lvlMedian() + ") NO EXP for " + (NO_EXP_MS / 60_000) + " min of hunting (Lv " + player.getLevel() + ", work " + workLevel(player) + ") - avoided for " + (NO_EXP_AVOID_MS / 60_000) + " min");
		}
		return true;
	}

	/** ADR-0075 (owner quiz 16.12): a member of the bot's party is a living player. */
	static boolean withLivingPlayer(Player player)
	{
		final org.l2jmobius.gameserver.entity.groups.Party party = player.getParty();
		if (party == null)
		{
			return false;
		}
		for (Player m : party.getMembers())
		{
			if ((m != player) && !AiBotManager.getInstance().isBot(m))
			{
				return true;
			}
		}
		return false;
	}

	/** Owner 10.12 (pure, harness): the level of a party's senior member with the career risk, at least 1. ADR-0108: the bounds count from it. */
	static int partyBase(int[] levels, int careerBias)
	{
		int top = 1;
		for (int level : levels)
		{
			top = Math.max(top, level);
		}
		return Math.max(1, top + careerBias);
	}

	/** ADR-0108 (owner quiz 24.12; pure, harness): the average of the members' levels / gear lags to the nearest whole one, 0 for none. */
	static int partyAverage(int[] values)
	{
		long sum = 0;
		for (int value : values)
		{
			sum += value;
		}
		return values.length == 0 ? 0 : (int) Math.round((double) sum / values.length);
	}

	/** ADR-0108 (owner quiz 24.12; pure, harness): a bigger party takes harder monsters - 3-4 members +2, 5-6 +3, 7 and more +4, 1-2 none. */
	static int partySizeBonus(int members)
	{
		return members >= 7 ? 4 : members >= 5 ? 3 : members >= 3 ? 2 : 0;
	}

	/**
	 * ADR-0108 (owner quiz 24.12: "by the strength of the pack"; pure, harness): the working level of a party - the average level with the
	 * {@link #partySizeBonus} and the leader's career risk, minus the average gear lag (not the worst member's) and the leader's personal
	 * penalties; from {@value #PARTY_BELOW_MAX} below the senior member to {@value #PARTY_ABOVE_MAX} above him, at least 1.
	 */
	static int partyWork(int[] levels, int[] gearLags, int career, int penalty)
	{
		final int top = partyBase(levels, 0);
		final int work = (partyAverage(levels) + partySizeBonus(levels.length) + career) - Math.max(0, partyAverage(gearLags)) - Math.max(0, penalty);
		return Math.max(1, Math.max(top - PARTY_BELOW_MAX, Math.min(top + PARTY_ABOVE_MAX, work)));
	}

	/** User 25.12 (Cruma Tower): the party gathered for a place is big enough and hunts elsewhere - it goes there; asked once per {@link #ZONE_KEEP_MS}. */
	private boolean gathered(Player player, AiData.Zone zone)
	{
		final AiPopular.Place place = _bot.getGroup().gathering();
		if ((place == null) || (zone == null) || !player.isInParty() || (player.getParty().getMemberCount() < place.min()) || place.zones().contains(zone.id()) || ((System.currentTimeMillis() - _gatheredAt) < ZONE_KEEP_MS))
		{
			return false;
		}
		_gatheredAt = System.currentTimeMillis();
		if (dbg())
		{
			dbg("ZONE", "a party of " + player.getParty().getMemberCount() + " is gathered for " + place.name() + " - choosing a zone");
		}
		return true;
	}

	/** Manual spot first (dropped when outgrown), else a zone for the level that the bot has not failed to reach lately. */
	private AiData.Zone chooseZone(Player player)
	{
		final int level = player.getLevel();
		if ((_revengeUntil > 0) && (System.currentTimeMillis() > _revengeUntil))
		{
			_revengeUntil = 0;
			_manualZone = null; // Core 17.11c: the revenge is over - zones by level again.
		}
		final AiData.Zone farm = farmZone(player); // 14.12: every tick - AiFarm keeps, ends (busy, party, away...) or starts its session.
		AiData.Zone zone = _manualZone;
		if ((zone != null) && (zone != _dungeonZone) && (level > (zone.lvlMax() + 3))) // Core 01.12b: an outgrown dungeon - AiSignsDungeon ends the outing ("outgrew").
		{
			_manualZone = zone = null; // Outgrew the place it was told to hunt at.
			if (dbg())
			{
				dbg("ZONE", "outgrew the manual hunting spot (Lv " + level + ") - choosing a zone by level");
			}
		}
		if ((zone != null) && !_manualByPlayer && (_revengeUntil == 0) && (_dungeonUntil == 0) && (player.getKarma() == 0) && ((System.currentTimeMillis() - _fallbackSince) > FALLBACK_MAX_MS)) // Core 16.11: a red name keeps a spot with monsters (empty - emptyZone). Core 19.11b: a dungeon outing keeps its zone (AiSignsDungeon ends it).
		{
			_manualZone = zone = null; // N1: a fallback spot is a stopgap, not a home.
			if (!nearTown(player))
			{
				startTownReplan(player, "fallback spot kept " + (FALLBACK_MAX_MS / 60_000) + " min");
				return null;
			}
		}
		if (zone != null)
		{
			return zone;
		}
		if (_questZone != null)
		{
			if (!_questBlocked)
			{
				return _questZone;
			}
			// Core 07.11 (07.11 night: Isus stood 10 h in Dion, "quest place TOO FAR to walk and no affordable journey (10 700
			// adena needed, have 385)" every 3 s): a quest place the bot cannot reach waits - the bot hunts and earns meanwhile;
			// with the teleport money in the bag the quest place is tried again.
			if ((_questBlockFee > 0) && (player.getAdena() >= (_questBlockFee + 1000L)))
			{
				_questBlocked = false;
				_questBlockReason = "";
				if (dbg())
				{
					dbg("QUEST", "quest place " + _questZone.name() + ": has " + player.getAdena() + " adena now (teleports " + _questBlockFee + ") - tries again");
				}
				return _questZone;
			}
			if (dbg() && ((System.currentTimeMillis() - _questWaitLogged) > 300_000))
			{
				_questWaitLogged = System.currentTimeMillis();
				dbg("QUEST", "quest place " + _questZone.name() + " blocked (" + _questBlockReason + ") - hunts for money / level meanwhile, adena " + player.getAdena() + (_questBlockFee > 0 ? "/" + _questBlockFee : ""));
			}
		}
		if (farm != null)
		{
			return farm; // 14.12 (owner quiz 14.12): the farm session's place directly, ahead of the zone by level (the wish zones stay a bonus there).
		}
		zone = _zone;
		final int biased = workLevel(player);
		// Core 17.11 (user quiz; 17.11 12:56 Devil's Isle - three casters, no healer, wiped): a party without a healer keeps out of
		// zones full of aggressive monsters - its leader re-chooses when the zone is mostly aggressive.
		final double aggroLevels = _bot.getGroup().leadsHunt() && !AiGroup.hasHealer(player.getParty()) ? NO_HEALER_AGGRO_LEVELS : 0;
		if ((aggroLevels == 0) && !_noHealerZoneTried.isEmpty())
		{
			_noHealerZoneTried.clear(); // A healer came (or the party is over): next time the zones are judged again.
		}
		final int floor = player.isInParty() && _bot.getGroup().leadsHunt() ? partyZoneFloor(levelBase(player)) : zoneFloor(levelBase(player)); // ADR-0075 (owner quiz 16.12): no zone whose monsters give no exp. ADR-0108 (owner quiz 24.12): a party - higher.
		final AiPopular.Hunter who = hunter(player);
		final boolean fat = (zone != null) && (AiFatMobs.want(who, zone.id(), biased) != null); // ADR-0116: a place of x2-x4 monsters is kept by its own levels.
		// User of the copy 25.12 ("as we planned in our own changes"): a popular place, a fat zone and a place of x2-x4 monsters keep the floor of a lone bot for a party too.
		final int listFloor = zoneFloor(levelBase(player));
		final boolean below = (zone != null) && (zone.lvlMedian() < floor) && ((zone.lvlMedian() < listFloor) || !(fat || AiPopular.listed(zone.id())));
		final boolean looksForFat = (zone != null) && !fat && who.melee() && ((System.currentTimeMillis() - _fatAskedAt) >= ZONE_KEEP_MS);
		final boolean aggro = (zone != null) && (aggroLevels > 0) && (zone.aggroShare() > NO_HEALER_MAX_AGGRO) && !_noHealerZoneTried.contains(zone.id());
		final boolean chooses = choosesZone(zone == null, (zone != null) && isBad(zone.id()), aggro, below, floor != _chosenFloor, (zone != null) && (fat || AiRoutes.fits(zone, biased)), biased != _chosenWork, System.currentTimeMillis() - _chosenAt) || gathered(player, zone);
		if (chooses || looksForFat)
		{
			_fatAskedAt = System.currentTimeMillis();
			if ((zone != null) && (aggroLevels > 0))
			{
				_noHealerZoneTried.add(zone.id()); // Asked once per zone: when no other zone fits, the party stays.
			}
			final Set<Integer> excluded = excludedZones(); // Failed lately, banned for every bot (R4-fix P2).
			final AiData.Zone chosen = AiRoutes.chooseZone(biased, player.getX(), player.getY(), player.getZ(), _bot.getGoals().getWishZones(), excluded, travelAdena(player), crowd(player), aggroLevels, floor, listFloor, popular(player)); // Core 16.11: a red name walks (AltKarmaPlayerCanUseGK = False).
			if (!chooses && ((chosen == null) || (AiFatMobs.want(who, chosen.id(), biased) == null)))
			{
				return zone; // ADR-0116: no room at the x2-x4 monsters yet - stays where it is, asks again later.
			}
			if ((chosen != null) && (chosen != zone))
			{
				LOGGER.info("AiBot: " + _bot.getName() + " (Lv " + level + ") heads to hunting zone #" + chosen.id() + " " + chosen.name() + " (lvl " + chosen.lvlMin() + "-" + chosen.lvlMax() + ").");
			}
			if (dbg() && ((chosen == null) || (chosen != zone)))
			{
				dbg("ZONE", chosen == null ? "NO hunting zone fits Lv " + level + " (floor " + floor + ", KB zones " + AiData.getZones().size() + ", avoided " + excluded + ") - hunting around " + AiBot.pos(player) : "chose zone #" + chosen.id() + " " + chosen.name() + " lvl " + chosen.lvlMin() + "-" + chosen.lvlMax() + " center " + chosen.x() + "," + chosen.y() + "," + chosen.z() + " r" + chosen.radius() + ", " + chosen.spots().length + " spot(s), nearest spot " + (int) chosen.spotDistance(player.getX(), player.getY()) + " away, previous " + (zone == null ? "none" : "#" + zone.id() + " " + zone.name()) + ", wish zones " + _bot.getGoals().getWishZones() + ", avoided " + excluded);
			}
			AiData.Zone picked = chosen;
			final boolean inTown = nearTown(player);
			if (picked == null)
			{
				// R4-fix P3: an easier zone with monsters instead of an empty spot around the bot (N1: from town at any distance).
				// ADR-0075 (owner quiz 16.12): with the floor first; nothing - without it (an easy hunt is better than standing).
				picked = AiRoutes.easierZone(biased, player.getX(), player.getY(), player.getZ(), excluded, inTown, floor, !walksOnly(player));
				final boolean lifted = picked == null;
				if (lifted)
				{
					picked = AiRoutes.easierZone(biased, player.getX(), player.getY(), player.getZ(), excluded, inTown, 0, !walksOnly(player));
				}
				if (dbg() && ((picked == null) || (picked != zone)))
				{
					dbg("ZONE", picked == null ? "no easier zone either at " + AiBot.pos(player) + (inTown ? " (in town)" : " - re-plans from the nearest town") : "no zone fits - EASIER zone" + (lifted ? " (FLOOR " + floor + " LIFTED)" : "") + " #" + picked.id() + " " + picked.name() + " lvl " + picked.lvlMin() + "-" + picked.lvlMax() + ", nearest spot " + (int) picked.spotDistance(player.getX(), player.getY()) + " away");
				}
			}
			if ((picked == null) && !inTown)
			{
				// N1: no way from here to any zone is a hole in the road graph, not a reason to stand here for the night.
				_zone = null;
				_spot = null;
				_failedSpots.clear();
				startTownReplan(player, "no zone has a way from here");
				return null;
			}
			_chosenWork = biased;
			_chosenFloor = floor;
			_chosenAt = System.currentTimeMillis();
			if ((picked != null) && (picked == zone))
			{
				// ADR-0075 (owner quiz 16.12): the same zone again - the place in it, the spot and the spots tried are kept.
				if (dbg())
				{
					dbg("ZONE", "keeps zone #" + zone.id() + " (median " + zone.lvlMedian() + ", work " + biased + ", floor " + floor + ")");
				}
				return zone;
			}
			_zone = zone = picked;
			_inZone = false;
			_spot = null;
			_failedSpots.clear();
			if (zone == null)
			{
				setSpotHere(player, false);
				return _manualZone;
			}
		}
		return zone;
	}

	private boolean isBad(int zoneId)
	{
		final Long until = _badZones.get(zoneId);
		return (until != null) && (until > System.currentTimeMillis());
	}

	/**
	 * On the way to the zone: fights back if attacked; Newbie Guide buffs first (village, level 8-25); then the cheapest way
	 * (AiRoutes.bestWay): a gatekeeper teleport, or walking the road to the zone's best spot. An unreachable spot is skipped,
	 * a zone with no reachable spot is avoided and another one chosen.
	 */
	private void travel(Player player, AiData.Zone zone)
	{
		if (dbg() && _inZone)
		{
			dbg("ZONE", "left zone #" + zone.id() + " " + zone.name() + " at " + AiBot.pos(player));
		}
		_inZone = false;
		if (_bot.isUnderAttack() || pressed(player)) // Core 04.12b: a monster on a party mate too.
		{
			if (dbg() && !player.isAutoPlaying())
			{
				dbg("HUNT", "attacked on the way to zone #" + zone.id() + " - fighting back (autoplay on)");
			}
			setHunting(true); // Fight back.
			focusAttacker(player); // R4-fix2: the one that attacks, not the nearest one.
			return;
		}
		if (player.isInCombat() && (player.getTarget() != null) && player.isAutoPlaying())
		{
			return; // Finish the fight, then walk on.
		}
		setHunting(false);
		if (loot(player) || rest(player, true))
		{
			return; // R4-fix P3: own loot first, then rest to 80% before the road (30.10: Kalion walked into werewolves with 200/364 HP).
		}
		if (_reflex.newbieBuffs(player))
		{
			return;
		}
		if ((zone == _questZone) && (System.currentTimeMillis() < _viaTownUntil) && viaTown(player))
		{
			return; // R4-fix3: second try at the quest place - from the town (other roads, maybe a gatekeeper).
		}
		final AiRoutes.Field field = AiRoutes.field(player.getX(), player.getY(), player.getZ(), player.getLevel(), _bot.getName()); // User quiz 25.12: without what is shut for this bot.
		if ((zone != _manualZone) && (System.currentTimeMillis() >= _noGkUntil))
		{
			final AiRoutes.Way way = AiRoutes.bestWay(field, zone, travelAdena(player), _bot.escapeArrival()); // Core 16.11: no gatekeeper for a red name.
			if (way.byGatekeeper())
			{
				journeyTravel(player, zone, way);
				return;
			}
			final AiRoutes.Way rich = (zone == _questZone) && (Math.hypot(zone.x() - player.getX(), zone.y() - player.getY()) > FAR_QUEST_WALK) ? AiRoutes.bestWay(field, zone, Integer.MAX_VALUE) : null;
			// Core 07.11c: only when a teleport would help and the bot cannot pay it - or there is no way at all. With no teleport
			// anywhere near the quest place a long walk is the way a player takes too (07.11: the Mother Tree for Fruit of the Mothertree).
			if ((rich != null) && (rich.byGatekeeper() || !way.plan().exists()))
			{
				// R4-fix2: too far to walk and no money for the gatekeeper - earn it first (or ask for it) instead of a 90 000 walk.
				_questBlocked = true;
				_questBlockFee = rich.byGatekeeper() ? rich.fee() : 0;
				_questBlockReason = rich.byGatekeeper() ? "далеко идти пешком, а на телепорты нужно " + rich.fee() + " адены (" + rich.describe() + ")" : "слишком далеко, а ни телепорта, ни дороги туда нет";
				if (dbg())
				{
					dbg("QUEST", "quest place " + zone.name() + " TOO FAR to walk (" + (int) Math.hypot(zone.x() - player.getX(), zone.y() - player.getY()) + ") and no affordable journey (" + (rich.byGatekeeper() ? rich.fee() + " adena needed, have " + player.getAdena() + ": " + rich.describe() : "no teleport chain at all") + ")");
				}
				return;
			}
		}
		if ((_spot == null) || _failedSpots.contains(spotIndex(zone, _spot)))
		{
			_spot = null;
			double best = Double.MAX_VALUE;
			for (int i = 0; i < zone.spots().length; i++)
			{
				final int[] s = zone.spots()[i];
				final double c = field.cost(s[0], s[1], s[2]);
				if (!_failedSpots.contains(i) && (c < best))
				{
					best = c;
					_spot = s;
				}
			}
			if (_spot == null)
			{
				if (deadlyLately(zone))
				{
					blockedZone(player, zone, "deadly monsters on every way to the zone from here", false); // User quiz 25.12: shut for this bot only.
				}
				else
				{
					blockedZone(player, zone, "no spot of the zone has a way from here", !_failedSpots.isEmpty());
				}
				return;
			}
			if (dbg())
			{
				dbg("ZONE", "zone #" + zone.id() + ": walks to spot " + _spot[0] + "," + _spot[1] + "," + _spot[2] + " (" + _spot[3] + " monsters, way " + (best == Double.MAX_VALUE ? "unknown" : (int) best) + ", straight " + (int) Math.hypot(_spot[0] - player.getX(), _spot[1] - player.getY()) + ")");
			}
		}
		final int[] spot = _spot; // Core 15.11: 152 NPE "this._spot is null" - another call cleared it between the check and here.
		if (spot == null)
		{
			return;
		}
		final AiMove.Result result = _bot.getMove().go(spot[0], spot[1], spot[2], 600, "идёт на охоту: " + zone.name());
		if (result != AiMove.Result.BLOCKED)
		{
			return;
		}
		if (_bot.getMove().blockedByDeadly())
		{
			deadlyWay(player, zone);
			return;
		}
		final int index = spotIndex(zone, spot);
		_failedSpots.add(index);
		if (dbg())
		{
			dbg("ZONE", "zone #" + zone.id() + " spot " + spot[0] + "," + spot[1] + "," + spot[2] + " UNREACHABLE from " + AiBot.pos(player) + " - " + (zone.spots().length - _failedSpots.size()) + " other spot(s) left");
		}
		_spot = null;
		if (_failedSpots.size() >= zone.spots().length)
		{
			blockedZone(player, zone, "not found the way to any of its " + zone.spots().length + " spot(s)", true);
		}
	}
	
	/** User quiz 25.12: another way to the same zone is planned this many times after deadly monsters shut one, then the zone is put off. */
	private static final int DEADLY_TRIES = 3;
	private AiData.Zone _deadlyZone;
	private int _deadlyTries;
	private long _deadlySince;

	/** User quiz 25.12: deadly monsters shut a way of this bot to this zone within {@link AiRoutes#SHUT_MS}. */
	private boolean deadlyLately(AiData.Zone zone)
	{
		final AiData.Zone z = _deadlyZone;
		return (z != null) && (z.id() == zone.id()) && (z.x() == zone.x()) && (z.y() == zone.y()) && ((System.currentTimeMillis() - _deadlySince) < AiRoutes.SHUT_MS);
	}

	/** User quiz 25.12: the quest place could not be reached because of deadly monsters - no hole in the roads and no fault of the quest. */
	boolean isQuestBlockedByDeadly()
	{
		final AiData.Zone quest = _questZone;
		return _questBlocked && (quest != null) && deadlyLately(quest);
	}

	/**
	 * User quiz 25.12: the walk to the zone (or to the teleporter on the way) ended before deadly monsters. The place is shut for this bot
	 * now, so the next tick plans another way - another teleport, a walk from another town; {@value #DEADLY_TRIES} of them shut - the zone is
	 * put off by this bot only ({@link #blockedZone}).
	 */
	private void deadlyWay(Player player, AiData.Zone zone)
	{
		if (!deadlyLately(zone))
		{
			_deadlyZone = zone;
			_deadlySince = System.currentTimeMillis();
			_deadlyTries = 0;
		}
		_spot = null;
		if (++_deadlyTries <= DEADLY_TRIES)
		{
			if (dbg())
			{
				dbg("ZONE", "zone #" + zone.id() + " " + zone.name() + ": deadly monsters shut the way at " + AiBot.pos(player) + " - another way is planned (" + _deadlyTries + "/" + DEADLY_TRIES + ")");
			}
			return;
		}
		blockedZone(player, zone, "deadly monsters on " + _deadlyTries + " ways in a row", false);
	}

	/** R4-fix3: walk (SoE if far) to the nearest town's gatekeeper; there the quest place is tried again. */
	private boolean viaTown(Player player)
	{
		final int t = AiRoutes.nearestTownAnyDistance(player.getX(), player.getY());
		if (t < 0)
		{
			_viaTownUntil = 0;
			return false;
		}
		final AiData.Town town = AiData.getTowns().get(t);
		final double d = Math.hypot(town.x() - player.getX(), town.y() - player.getY());
		if (d <= 900)
		{
			_viaTownUntil = 0;
			_bot.getMove().reset();
			if (dbg())
			{
				dbg("QUEST", "in " + AiKb.townName(t) + " - trying the quest place again from here");
			}
			return false;
		}
		if ((d > 8000) && _bot.hasEscapeScroll() && _bot.escapeLandsInTown()) // ADR-0055: not where the scroll returns to this same ground.
		{
			_bot.useEscapeScroll("second try at the quest place from town");
			return true;
		}
		if (_bot.getMove().go(town.x(), town.y(), town.z(), 700, "идёт в " + AiKb.townName(t) + ", чтобы зайти к месту квеста с другой стороны") == AiMove.Result.BLOCKED)
		{
			// No way to the quest place and none to town either: the bot is in a pocket (30.10: Jorka 15 min in one hollow) -
			// /unstuck, as the rule "no way to town" allows (ARCHITECTURE 13b); the quest place is tried from the town.
			if (_viaTownUnstuck)
			{
				_viaTownUntil = 0;
				return false;
			}
			_viaTownUnstuck = true;
			_bot.teleportToTown("no way to the quest place nor to town - unstuck");
			_bot.event("teleport", "застрял" + _bot.getPersona().g("", "а") + " - ни к месту квеста, ни в город дороги нет; /unstuck в город");
			return true;
		}
		return true;
	}

	/** N1: within {@value #TOWN_NEAR} of the nearest town's gatekeeper (or in a peace zone). */
	private static boolean nearTown(Player player)
	{
		if (player.isInsideZone(ZoneId.PEACE))
		{
			return true;
		}
		final int t = AiRoutes.nearestTownAnyDistance(player.getX(), player.getY());
		if (t < 0)
		{
			return false;
		}
		final AiData.Town town = AiData.getTowns().get(t);
		return Math.hypot(town.x() - player.getX(), town.y() - player.getY()) <= TOWN_NEAR;
	}

	/** ADR-0114 (user 25.12): waits for a party in the nearest town (the buffs are sold there, AiBuffs); fights only what attacks it. */
	private void waitForParty(Player player)
	{
		if (_townReplanUntil > 0)
		{
			townReplan(player);
			return;
		}
		if (_bot.isUnderAttack())
		{
			setHunting(true);
			focusAttacker(player);
			return;
		}
		setHunting(false);
		_idleTicks = 0;
		if (!player.isInsideZone(ZoneId.PEACE) && !loot(player) && !rest(player, true))
		{
			startTownReplan(player, WAIT_PARTY);
		}
	}

	private static final String WAIT_PARTY = "жду пати - одна не качаюсь";

	/** N1: go to the nearest town and choose the zone again from there (see {@link #_townReplanUntil}). */
	private void startTownReplan(Player player, String why)
	{
		if (_dungeonUntil > 0)
		{
			// Core 01.12b (user quiz 01.12): no re-plan from a Seven Signs dungeon - its zone is kept, AiSignsDungeon ends the outing.
			if (dbg())
			{
				dbg("ZONE", "TOWN REPLAN (" + why + ") NOT started - a Seven Signs dungeon outing keeps its zone");
			}
			return;
		}
		if (player.getKarma() > 0)
		{
			karmaHunt(player, why); // Core 16.11: no town for a red name - it washes the karma on monsters near it.
			return;
		}
		if (_townReplanUntil > 0)
		{
			return;
		}
		_townReplanUntil = System.currentTimeMillis() + TOWN_REPLAN_MS;
		_townReplanUnstuck = false;
		_townReplanEscaped = false;
		_townReplanFrom = null;
		_townReplanWhy = why;
		_manualZone = null;
		_zone = null;
		_spot = null;
		_inZone = false;
		_failedSpots.clear();
		_bot.getMove().reset();
		_bot.event("road", WAIT_PARTY.equals(why) ? "иду в город искать магов в пати" : "отсюда не вижу дороги ни к одному месту охоты - иду в ближайший город, оттуда выберу заново");
		if (dbg())
		{
			dbg("ZONE", "TOWN REPLAN (" + why + ") from " + AiBot.pos(player) + " - to the nearest town, the zone is chosen again there");
		}
	}

	/** Core 04.12: since when the red name has no way to wash its karma ({@link #karmaHunt}); 0 - it has one. */
	private volatile long _noWashSince;
	/** Core 04.12: walking to the town guards to die (user quiz 04.12). */
	private volatile boolean _guardRun;
	private long _guardLogged;
	/** Core 04.12: the guards are looked for this close (around the bot, then around the town point it walks to). */
	private static final int GUARD_SEARCH = 3000;

	/** Core 04.12: walking to the town guards to die (AiPkDrop: its way to its things may go into the town then). */
	boolean guardRun()
	{
		return _guardRun;
	}

	/** Core 04.12 (AiBot.karmaClock): the karma is gone - the guard run and the "no way" clock end. */
	void karmaCleared()
	{
		_noWashSince = 0;
		if (_guardRun)
		{
			_guardRun = false;
			_bot.getMove().setRedTownOk(false);
			_bot.getMove().reset();
		}
	}

	/**
	 * Core 04.12 (user quiz 04.12: "if it cannot get to monsters of its level to wash - it gets itself killed by the town guards, walks up
	 * and hits them while red"): no way to a wash zone for {@link AiKarma#GUARD_AFTER_MS} - the nearest town, the nearest guard there,
	 * attacked; no running away (panic off), the town and the guards are no obstacle (AiMove.setRedTownOk). Each death takes a quarter of
	 * the karma off (the core), the drop is checked by AiPkDrop. Never the holder of a cursed weapon.
	 * @return {@code true} while it drives the bot
	 */
	private boolean guardTick(Player player)
	{
		final long now = System.currentTimeMillis();
		if ((player.getKarma() <= 0) || player.isCursedWeaponEquipped() || AiSiege.busy(_bot))
		{
			if (_guardRun || (_noWashSince > 0))
			{
				karmaCleared();
			}
			return false;
		}
		if (!_guardRun && !AiKarma.guardsDue(_noWashSince, now))
		{
			return false;
		}
		if (!_guardRun)
		{
			_guardRun = true;
			_bot.getMove().setRedTownOk(true);
			_bot.getMove().reset();
			stopHunting();
			_bot.event("karma", "карму здесь не отмыть - некуда дойти до мобов своего уровня; иду к страже города, пусть убьют (каждая смерть снимает четверть кармы)");
			if (dbg())
			{
				dbg("ZONE", "GUARD RUN: karma " + player.getKarma() + ", no way to wash for " + ((now - _noWashSince) / 1000) + " s - to the nearest town guard");
			}
		}
		Creature guard = null;
		double best = Double.MAX_VALUE;
		for (org.l2jmobius.gameserver.entity.actor.instance.Guard g : World.getVisibleObjectsInRange(player, org.l2jmobius.gameserver.entity.actor.instance.Guard.class, GUARD_SEARCH, g -> !g.isAlikeDead()))
		{
			final double d = player.calculateDistance2D(g);
			if (d < best)
			{
				best = d;
				guard = g;
			}
		}
		if (guard != null)
		{
			if ((best > 600) || !GeoEngine.getInstance().canSeeTarget(player, guard))
			{
				final AiMove.Result r = _bot.getMove().go(guard.getX(), guard.getY(), guard.getZ(), 150, "идёт к страже " + guard.getName() + ", чтобы погибнуть (красное имя)");
				if (r != AiMove.Result.BLOCKED)
				{
					return true;
				}
			}
			if (player.getTarget() != guard)
			{
				player.setTarget(guard);
			}
			if (!player.isAttackingNow() && !player.isCastingNow())
			{
				player.getAI().setIntentionAttack(guard);
			}
			if (dbg() && ((now - _guardLogged) > 30_000))
			{
				_guardLogged = now;
				dbg("ZONE", "GUARD RUN: attacks " + AiBot.describeObject(player, guard) + ", karma " + player.getKarma() + ", HP " + player.getCurrentHpPercent() + "%");
			}
			return true;
		}
		final int t = AiRoutes.nearestTownAnyDistance(player.getX(), player.getY());
		if (t < 0)
		{
			return false;
		}
		final AiData.Town town = AiData.getTowns().get(t);
		final AiMove.Result r = _bot.getMove().go(town.x(), town.y(), town.z(), 500, "идёт в " + AiKb.townName(t) + " к страже (красное имя, карму не отмыть)");
		if ((r == AiMove.Result.BLOCKED) && dbg() && ((now - _guardLogged) > 30_000))
		{
			_guardLogged = now;
			dbg("ZONE", "GUARD RUN: no way to " + AiKb.townName(t) + " either - waits for the karma to be reset (" + (AiKarma.KARMA_RESET_MS / 60_000) + " min after it came)");
		}
		return r != AiMove.Result.BLOCKED;
	}

	/** Core 16.11: monster spots tried for washing the karma (x/1000, y/1000 key -> when) - the next call takes another one. */
	private final Map<Long, Long> _karmaTried = new ConcurrentHashMap<>();
	private long _karmaLogged;
	/** Core 03.12: the profession due and not taken - the working level this many levels lower. */
	static final int PROF_LATE_LEVELS = 5;
	/** Core 16.11: a red name looks for monsters this far at most (straight). */
	private static final int KARMA_RADIUS = 25_000;
	/** Core 03.12: no zone of the wash level within KARMA_RADIUS - this far then (walking, the towns round). */
	private static final int KARMA_RADIUS_FAR = 60_000;
	/** Core 16.11: a karma spot is not taken again for this long (empty, unreachable). */
	private static final long KARMA_RETRY_MS = 20 * 60_000L;

	/**
	 * Core 16.11 (user: "fix the karma loop, let it wash off"; 16.11 run: Dimeth killed Wilan, karma 535 - 130 /unstuck in a row for an
	 * hour: gatekeepers refuse a red name (AltKarmaPlayerCanUseGK = False), an SoE / /unstuck throws it to a chaotic point outside the
	 * town, from there "no zone has a way" - town re-plan - /unstuck again). No town and no teleport while the karma lasts: the nearest
	 * monster spot of the bot's level (no stronger than +1) it has not tried in the last {@value #KARMA_RETRY_MS} ms - walked to (roads or
	 * geodata), hunted there as a fallback spot; none - the monsters right here. Every kill washes karma (the core).
	 */
	private void karmaHunt(Player player, String why)
	{
		final long now = System.currentTimeMillis();
		_karmaTried.values().removeIf(t -> (now - t) > KARMA_RETRY_MS);
		final int level = player.getLevel();
		final AiRoutes.Field field = AiRoutes.field(player.getX(), player.getY(), player.getZ(), level, _bot.getName());
		final int t = AiRoutes.nearestTownAnyDistance(player.getX(), player.getY());
		final AiData.Town town = t < 0 ? null : AiData.getTowns().get(t);
		// Core 03.12 (user quiz 03.12: "monsters of its working level"; the run 01.12: a Lv 70 washed on 55-62 monsters for hours - the core
		// takes karma off by the exp of the kill): the zone by the hunt's working level, never grey; potions / shots running out - a bit
		// weaker until they are brought (AiKarma). Was: any zone with monsters up to the level -8 nearest.
		final boolean low = AiKarma.lowSupplies(AiSocial.snapshot(player, 0, java.util.Set.of()));
		final int wash = AiKarma.washLevel(level, workLevel(player), low);
		int[] best = null;
		String bestName = "";
		double bestCost = Double.MAX_VALUE;
		boolean bestAway = false;
		for (int pass = 0; (pass < 2) && (best == null); pass++)
		{
			final int radius = pass == 0 ? KARMA_RADIUS : KARMA_RADIUS_FAR;
			for (AiData.Zone z : AiData.getZones())
			{
				if (isBad(z.id()) || !AiKarma.washZone(z.lvlMedian(), z.lvlMin(), level, wash))
				{
					continue;
				}
				for (int[] s : z.spots())
				{
					final double straight = Math.hypot(s[0] - player.getX(), s[1] - player.getY());
					if ((straight > radius) || _karmaTried.containsKey(karmaKey(s)) || AiKarma.inTown(s[0], s[1]))
					{
						continue;
					}
					final double walk = field.cost(s[0], s[1], s[2]);
					// Core 01.12b (user quiz 01.12, bug #1: Patrol / Kosmos killed the red names again and again by the town): a spot the straight
					// way to which does not come nearer the town's guards counts first.
					final boolean away = (town == null) || awayFromTown(player.getX(), player.getY(), s[0], s[1], town.x(), town.y(), KARMA_TOWN_CLEAR);
					final double cost = (walk < Double.MAX_VALUE ? walk : straight * 2) + (away ? 0 : KARMA_TOWN_PENALTY); // No road from a chaotic point: the geodata path tries.
					if (cost < bestCost)
					{
						bestCost = cost;
						best = s;
						bestName = z.name();
						bestAway = away;
					}
				}
			}
		}
		// Core 04.12 (user quiz 04.12): no zone / no road to it / farther than AiKarma.WASH_FAR / the walk to the last one failed (the watchdog,
		// drowning, "no zone has a way") - the "no way" clock runs; AiKarma.GUARD_AFTER_MS of it - the guards (guardTick).
		final boolean failedWalk = why.startsWith("watchdog") || why.startsWith("drowning") || why.startsWith("no zone") || why.startsWith("oscillation") || why.startsWith("trapped");
		final boolean reachable = !failedWalk && AiKarma.washReachable(best != null, best == null ? Double.MAX_VALUE : field.cost(best[0], best[1], best[2]), best == null ? Double.MAX_VALUE : Math.hypot(best[0] - player.getX(), best[1] - player.getY()));
		if (reachable)
		{
			_noWashSince = 0;
		}
		else if (_noWashSince == 0)
		{
			_noWashSince = now;
		}
		_townReplanUntil = 0;
		_zone = null;
		_failedSpots.clear();
		_bot.getMove().reset();
		if (best == null)
		{
			setSpotHere(player, false);
		}
		else
		{
			_karmaTried.put(karmaKey(best), now);
			_manualZone = new AiData.Zone(-1, "мобы для отмывания кармы (" + bestName + ")", best[0], best[1], best[2], 1500, Math.max(1, wash - 3), wash + 3, wash, 0, 0, "", new int[][]
			{
				best
			});
			_manualByPlayer = false;
			_fallbackSince = now;
			_inZone = false;
			_spot = best;
			_lastPrey = now;
			_emptyReported = false;
		}
		if ((now - _karmaLogged) > 60_000)
		{
			_karmaLogged = now;
			_bot.event("karma", "с красным именем в город и к телепортистам нельзя - отмываю карму на мобах " + (best == null ? "здесь" : "у " + bestName));
		}
		if (dbg())
		{
			dbg("ZONE", "KARMA " + player.getKarma() + " (" + why + "): wash level " + wash + " (Lv " + level + ", work " + workLevel(player) + (low ? ", potions / shots run out" : "") + "), no town, gatekeeper or SoE with a red name - " + (best == null ? "hunts around " + AiBot.pos(player) : "walks to " + bestName + " at " + best[0] + "," + best[1] + "," + best[2] + " (" + (int) Math.hypot(best[0] - player.getX(), best[1] - player.getY()) + " away" + (town == null ? "" : bestAway ? ", away from " + AiKb.townName(t) : ", PAST " + AiKb.townName(t) + " - no spot away from it") + ")") + (reachable ? "" : " - NO WAY to wash for " + ((now - _noWashSince) / 1000) + " s (the guards after " + (AiKarma.GUARD_AFTER_MS / 60_000) + " min)"));
		}
	}

	/** Core 01.12b: a red name's way to monsters keeps off the town's guards - this close to the town point at most counts as inside. */
	private static final int KARMA_TOWN_CLEAR = 4000;
	/** Core 01.12b: a karma spot whose way comes nearer the town costs this much more (taken only when no other is near). */
	private static final double KARMA_TOWN_PENALTY = 1_000_000;

	/**
	 * Core 01.12b (pure): the straight way from the bot (bx, by) to a spot (sx, sy) comes no nearer the town point (tx, ty) than the bot is
	 * now, or than {@code clear} - the guards' circle is not crossed (a red name walks round the town or away from it).
	 */
	static boolean awayFromTown(int bx, int by, int sx, int sy, int tx, int ty, int clear)
	{
		final double dx = sx - bx;
		final double dy = sy - by;
		final double len2 = (dx * dx) + (dy * dy);
		final double k = len2 == 0 ? 0 : Math.max(0, Math.min(1, (((tx - bx) * dx) + ((ty - by) * dy)) / len2));
		final double nearest = Math.hypot((bx + (k * dx)) - tx, (by + (k * dy)) - ty);
		return nearest >= (Math.min(Math.hypot(bx - tx, by - ty), clear) - 1);
	}

	/**
	 * Core 01.12b (user quiz 01.12, bug #1): revived with karma (AiBot.reviveAt; the core puts a red name at a chaotic point by the town) -
	 * the next hunt tick sends it to monsters away from the town to wash the karma off, before anything else.
	 */
	void revivedWithKarma(String why)
	{
		_karmaRevive = why;
	}

	private volatile String _karmaRevive;

	private static long karmaKey(int[] s)
	{
		return ((long) (s[0] / 1000) << 32) ^ ((s[1] / 1000) & 0xffffffffL);
	}

	/**
	 * Called by the watchdog (AiBot, N1) when the bot made no progress for a long time: everything the hunt has decided about
	 * where to go is dropped (the bot's own fallback spot, the zone, failed spots), the zone is chosen again from the nearest town.
	 * A player's "hunt here" and a quest place stay (the quest engine has its own give-up).
	 */
	void replan(String why)
	{
		final Player player = _bot.getPlayer();
		if (player == null)
		{
			return;
		}
		if (((_manualZone != null) && _manualByPlayer) || (_dungeonUntil > 0))
		{
			return; // Core 01.12b: a dungeon outing keeps its zone until AiSignsDungeon ends it (an escape to town ends it at once).
		}
		_blockedZones = 0;
		if (nearTown(player))
		{
			_manualZone = null;
			_zone = null;
			_spot = null;
			_inZone = false;
			_failedSpots.clear();
			_bot.getMove().reset();
			if (dbg())
			{
				dbg("ZONE", "REPLAN in town (" + why + ") - the zone is chosen again");
			}
			return;
		}
		startTownReplan(player, why);
	}

	/** @return {@code true} while the bot is on its way to town to choose a zone there (N1) */
	boolean isTownReplan()
	{
		return _townReplanUntil > 0;
	}

	/** N1: one tick of the walk to town (fights back, loots, rests first; SoE if far; /unstuck once if there is no way). */
	private void townReplan(Player player)
	{
		if (player.getKarma() > 0)
		{
			final String why = _townReplanWhy;
			_townReplanUntil = 0;
			karmaHunt(player, why); // Core 16.11: became a red name on the way to town.
			return;
		}
		if (_bot.isUnderAttack() || pressed(player)) // Core 04.12b: a monster on a party mate too.
		{
			setHunting(true);
			focusAttacker(player);
			return;
		}
		if (player.isInCombat() && (player.getTarget() != null) && player.isAutoPlaying())
		{
			return;
		}
		setHunting(false);
		if (loot(player) || rest(player, true))
		{
			return;
		}
		final int t = AiRoutes.nearestTownAnyDistance(player.getX(), player.getY());
		if (t < 0)
		{
			_townReplanUntil = 0;
			return;
		}
		final AiData.Town town = AiData.getTowns().get(t);
		final double d = Math.hypot(town.x() - player.getX(), town.y() - player.getY());
		// Core 07.12b (players' report, the log of 04.12: 685 repeats): a Scroll of Escape / unstuck lands 3 000-5 000 from the gatekeeper
		// (Dion, Aden) - inside the town, but "not there" by the distance alone, so the scroll was read again and again for 10 minutes.
		// The town's peace zone is the town.
		if ((d <= 900) || player.isInsideZone(ZoneId.PEACE))
		{
			_townReplanUntil = 0;
			_bot.getMove().reset();
			if (dbg())
			{
				dbg("ZONE", "TOWN REPLAN: in " + AiKb.townName(t) + " (" + _townReplanWhy + ") - choosing a zone from here");
			}
			return;
		}
		if (System.currentTimeMillis() > _townReplanUntil)
		{
			_townReplanUntil = 0;
			_bot.teleportToTown("N1: " + (TOWN_REPLAN_MS / 60_000) + " min without reaching town (" + _townReplanWhy + ") - unstuck");
			_bot.event("teleport", "так и не " + _bot.getPersona().g("дошёл", "дошла") + " до города - /unstuck");
			return;
		}
		// ADR-0055 (owner report 12.12: new bots cast /unstuck inside the gremlin ground again and again; quiz 12.12: "by where it lands,
		// every location"): the escape is read only where it lands in a town (AiBot.escapeLandsInTown) - on a starter ground it returns to
		// this same ground, "moved 2 500" never came true and the cast was repeated for the whole re-plan. There the bot walks out first.
		if ((d > 2500) && !_townReplanEscaped && _bot.escapeLandsInTown())
		{
			// Core 06.11b (user): to town by SoE (10 s), without one by /unstuck (20 s) - not on foot.
			// Core 07.12b: once per re-plan (a broken cast counts once the bot has moved 2 500) - after it the bot walks.
			if (_townReplanFrom == null)
			{
				_townReplanFrom = new int[]
				{
					player.getX(),
					player.getY()
				};
			}
			else if (Math.hypot(_townReplanFrom[0] - player.getX(), _townReplanFrom[1] - player.getY()) > 2500)
			{
				_townReplanEscaped = true;
				return;
			}
			if (!_bot.useEscapeScroll("N1: re-plan the hunt from town (" + _townReplanWhy + ")"))
			{
				_bot.teleportToTown("N1: re-plan the hunt from town (" + _townReplanWhy + "), no Scroll of Escape - /unstuck");
			}
			return;
		}
		if (_bot.getMove().go(town.x(), town.y(), town.z(), 700, "идёт в " + AiKb.townName(t) + ", чтобы выбрать место охоты оттуда") == AiMove.Result.BLOCKED)
		{
			if (_townReplanUnstuck)
			{
				_townReplanUntil = 0;
				return;
			}
			_townReplanUnstuck = true;
			_bot.teleportToTown("N1: no zone and no way to town (" + _townReplanWhy + ") - unstuck");
			_bot.event("teleport", "застрял" + _bot.getPersona().g("", "а") + " - ни к месту охоты, ни в город дороги нет; /unstuck в город");
		}
	}

	/**
	 * @param tried the bot walked to a spot and was blocked. ADR-0109 (run 24.12: 190 of 197 bans came from "no way from here" - bots on
	 *            Talking Island whose gatekeeper had failed; 150 of 802 zones were closed to everybody): a zone with no way from where this
	 *            bot stands is avoided by this bot only.
	 */
	private void blockedZone(Player player, AiData.Zone zone, String why, boolean tried)
	{
		if ((zone == _questZone) && (_questRetries < 1))
		{
			// R4-fix3 (user: "пусть пробуют подольше сами"): the first time the quest monsters are not found, the bot tries again
			// from the nearest town (another road, maybe a gatekeeper) before it asks players for help.
			_questRetries++;
			_viaTownUnstuck = false;
			_failedSpots.clear();
			_spot = null;
			_viaTownUntil = System.currentTimeMillis() + VIA_TOWN_MS;
			_bot.event("road", "не нашёл дорогу к " + zone.name() + " - попробую зайти с другой стороны, через город");
			if (dbg())
			{
				dbg("QUEST", "quest place " + zone.name() + " not reached from " + AiBot.pos(player) + " (" + why + ") - SECOND TRY from the nearest town");
			}
			return;
		}
		if (zone == _questZone)
		{
			_questBlocked = true;
			final AiRoutes.Way rich = AiRoutes.bestWay(AiRoutes.field(player.getX(), player.getY(), player.getZ(), player.getLevel(), _bot.getName()), zone, Integer.MAX_VALUE);
			_questBlockFee = rich.byGatekeeper() ? rich.fee() : 0;
			_questBlockReason = rich.byGatekeeper() && (rich.fee() > Math.max(0, player.getAdena() - 300)) ? "не нашёл дорогу пешком, а на телепорты нужно " + rich.fee() + " адены (" + rich.describe() + ")" : "не нашёл туда дорогу";
			_failedSpots.clear();
			_spot = null;
			if (dbg())
			{
				dbg("QUEST", "quest place " + zone.name() + " UNREACHABLE from " + AiBot.pos(player) + " (" + why + ")");
			}
			return;
		}
		if (zone == _manualZone)
		{
			_manualZone = null;
			_failedSpots.clear();
			return;
		}
		_badZones.put(zone.id(), System.currentTimeMillis() + BAD_ZONE_MS);
		if (tried && !walksOnly(player) && !AiGoalRoads.hasAny(zone.spots())) // ADR-0109: a road walked and failed. E10: no ban for every bot of a zone with a goal road to a spot.
		{
			AiLearned.ban("zone:" + zone.id(), "zone #" + zone.id() + " " + zone.name(), _bot.getName(), zone.x(), zone.y()); // R4-fix P2: for every bot.
		} // Core 16.11: a red name failed only because the gatekeepers refuse it - not a hole in the roads for everybody.
		_blockedZones++;
		_zone = null;
		_spot = null;
		_failedSpots.clear();
		LOGGER.info("AiBot: " + _bot.getName() + " cannot walk to zone #" + zone.id() + " " + zone.name() + " - choosing another one.");
		_bot.event("blocked", "не смог дойти до места охоты " + zone.name() + " (не нашёл дорогу)");
		if (dbg())
		{
			dbg("ZONE", "zone #" + zone.id() + " " + zone.name() + " UNREACHABLE from " + AiBot.pos(player) + " (" + why + ") - avoided for " + (BAD_ZONE_MS / 60000) + " min, blocked zones in a row " + _blockedZones);
		}
		if (_blockedZones >= 3)
		{
			_blockedZones = 0;
			if (!nearTown(player))
			{
				// N1: 3 zones in a row out of reach is the place, not the zones (31.10: Ulion and Alex in a pit on the Gludio road).
				startTownReplan(player, "3 zones in a row unreachable");
				return;
			}
			if (dbg())
			{
				dbg("ZONE", "3 zones in a row unreachable from town - hunting around the current spot for a while");
			}
			setSpotHere(player, false);
		}
	}
	
	/**
	 * R5-W: faster than walking (AiRoutes.bestWay = AiJourney): the first leg of the journey - walk to the teleporter (any of the
	 * world, not only the town gatekeepers) and pay him, or read the Scroll of Escape; the next tick plans again from the new
	 * place. A failed leg (no way to the teleporter, he is not there, the fee) - walking for {@value #NO_GK_MS} ms.
	 */
	private void journeyTravel(Player player, AiData.Zone zone, AiRoutes.Way way)
	{
		if (dbg() && (System.currentTimeMillis() >= _journeyLogged))
		{
			_journeyLogged = System.currentTimeMillis() + 30_000;
			dbg("ZONE", "journey to zone #" + zone.id() + " " + zone.name() + " from " + AiBot.pos(player) + " (adena " + player.getAdena() + "): " + way.describe() + ", cost " + (int) way.cost());
		}
		switch (AiJourney.advance(_bot, player, way.plan(), "охота: " + zone.name()))
		{
			case TELEPORTED:
			{
				_spot = null;
				LOGGER.info("AiBot: " + _bot.getName() + " travels to " + zone.name() + " - " + way.describe() + ".");
				break;
			}
			case FAILED:
			{
				if (_bot.getMove().blockedByDeadly())
				{
					deadlyWay(player, zone); // User quiz 25.12: not the teleporter's fault - this walk to him is shut, another way is planned.
					break;
				}
				_noGkUntil = System.currentTimeMillis() + NO_GK_MS;
				_bot.event("blocked", AiJourney.lastFailure(_bot) + " - иду " + (zone == _questZone ? "к месту квеста" : "на охоту") + " пешком");
				if (dbg())
				{
					dbg("ZONE", "journey leg FAILED (" + AiJourney.lastFailure(_bot) + ") - walking to zone #" + zone.id() + " for " + (NO_GK_MS / 60_000) + " min");
				}
				break;
			}
			default:
			{
				break;
			}
		}
	}

	// ---------------------------------------------------------------- ADR-0131: the queue for the only monster of a quest (AiQuestQueue)

	private AiQuestQueue.Line _queue;
	/** The last tick in the queue. */
	private volatile long _queueAt;
	private int _queueLogged = -1;
	/** The first one of the queue has the monster in sight since, 0 - no monster. */
	private long _queueMobSince;
	private int _queueStuck;

	/** The bot stands in the queue: the quest's timers, the watchdog and the step out of a heap leave it alone. */
	boolean inQueue()
	{
		return (System.currentTimeMillis() - _queueAt) <= AiQuestQueue.ACTIVE_MS;
	}

	/** @return the bot's place in the queue (0 - its turn), -1 - no queue here */
	private int queuePlace(Player player, AiData.Zone zone)
	{
		final AiQuestQueue.Line line = (zone == null) || (zone != _questZone) || AiQuestLab.is(_bot.getName()) ? null : AiQuestQueue.of(_questMobs);
		if (_queue != line)
		{
			if (_queue != null)
			{
				_queue.leave(player.getName());
			}
			_queue = line;
			_queueLogged = -1;
			_queueMobSince = 0;
			_queueStuck = 0;
		}
		if (line == null)
		{
			_queueAt = 0;
			return -1;
		}
		final long now = System.currentTimeMillis();
		_queueAt = now;
		final int place = line.touch(player.getName(), now);
		if (place != _queueLogged)
		{
			if (_queueLogged < 0)
			{
				_bot.event("quest", "у моба квеста очередь - стою в ней, моя очередь " + (place + 1) + "-я");
			}
			_queueLogged = place;
			if (dbg())
			{
				dbg("QUEST", "QUEUE " + zone.name() + ": place " + (place + 1) + " of " + line.active(now).size());
			}
		}
		return place;
	}

	/** Out of the queue: the monster is not there, or the bot cannot get to it. */
	private void leaveQueue(Player player)
	{
		if (_queue != null)
		{
			_queue.leave(player.getName());
		}
		_queue = null;
		_queueAt = 0;
	}

	/** @return {@code true} - this tick is done; {@code false} - the usual hunt goes on */
	private boolean queue(Player player, AiData.Zone zone, int place)
	{
		final long now = System.currentTimeMillis();
		if ((player.getTarget() instanceof Monster held) && AiQuestMates.handsOff(player, held))
		{
			letGo(player, held);
		}
		final List<Monster> press = pressing(player);
		if (!press.isEmpty())
		{
			setHunting(true);
			focusPress(player, press);
			return true;
		}
		final Monster mob = World.getNearestVisibleObjectInRange(player, Monster.class, SEEK_RANGE, m -> !m.isAlikeDead() && _questMobs.contains(m.getId()));
		if (mob != null)
		{
			_queue.sawMob(now);
			if (killedMe(player, mob))
			{
				leaveQueue(player);
				return false; // It killed this bot twice: the usual rule sets the quest aside.
			}
			final Creature victim = AiBot.victimOf(mob);
			final Player fought = victim == null ? null : victim.asPlayer();
			if ((place == 0) && ((fought == null) || AiBotManager.getInstance().isBot(fought))) // A living player's monster is his.
			{
				if (_queueMobSince == 0)
				{
					_queueMobSince = now;
				}
				if ((now - _queueMobSince) > AiQuestQueue.STUCK_MS)
				{
					_queueMobSince = 0;
					if (dbg())
					{
						dbg("QUEST", "QUEUE " + zone.name() + ": does not get to " + mob.getName() + " - to the end of the queue");
					}
					if (++_queueStuck > 1)
					{
						leaveQueue(player);
						emptyZone(player, zone);
						return true;
					}
					_queue.toEnd(player.getName(), now);
					return true;
				}
				setHunting(true);
				if (player.getTarget() != mob)
				{
					engage(player, mob);
				}
				return true;
			}
		}
		_queueMobSince = 0;
		if (_queue.noMob(now))
		{
			leaveQueue(player);
			emptyZone(player, zone);
			return true;
		}
		_lastPrey = now; // Waits for the respawn: the place is not empty.
		_idleTicks = 0;
		if (loot(player))
		{
			return true;
		}
		setHunting(false); // The monsters around are not its prey now; one that attacks it is fought above.
		final int[] spot = nearestSpot(zone, Set.of(), player.getX(), player.getY());
		final int[] slot = AiQuestQueue.slot(_queue, spot, place, new AiQuestQueue.Ground()
		{
			@Override
			public int z(int x, int y, int z)
			{
				return AiMove.groundZ(x, y, z);
			}

			@Override
			public boolean walks(int x, int y, int z, int tx, int ty, int tz)
			{
				return AiMove.walkStraight(GeoEngine.getInstance(), x, y, z, tx, ty, tz, 0);
			}
		});
		if ((slot != null) && (Math.hypot(slot[0] - player.getX(), slot[1] - player.getY()) > 25))
		{
			_bot.getMove().goAct(slot[0], slot[1], slot[2], 20, "становится в очередь к мобу квеста");
		}
		return true;
	}

	/** Inside the zone: keep a fitting target, let the autoplay fight; walk to monsters / wander inside the zone when idle. */
	private void hunt(Player player, AiData.Zone zone)
	{
		if (unfreeze(player))
		{
			return;
		}
		_huntZone = zone;
		if (_loot.leads())
		{
			_huntAt = System.currentTimeMillis();
			_lastPrey = _huntAt;
			_idleTicks = 0;
			return; // ADR-0129 (user quiz 25.12): the drop goes by its own timer (AiLoot).
		}
		if (farLoot(player))
		{
			_idleTicks = 0;
			return; // Owner 12.12 (quiz 12.12): the drop of a far ranged kill before resting - a mage sits for MP and the drop rots.
		}
		final int place = queuePlace(player, zone);
		if (rest(player, false))
		{
			return;
		}
		if ((place >= 0) && queue(player, zone, place))
		{
			return; // ADR-0131: waits for its turn at the only monster of the quest.
		}
		setHunting(true);
		if (noExpHere(player, zone))
		{
			return; // ADR-0075 (owner quiz 16.12): no exp here - another zone from the next tick.
		}
		final boolean human = humanPick(player); // ADR-0108 (owner quiz 24.12): hunts alone - chooses its monster itself.
		if (human)
		{
			preparePick(player);
		}
		if ((player.getTarget() != null) || player.isInCombat())
		{
			_lastPrey = System.currentTimeMillis();
		}
		else if ((System.currentTimeMillis() - _lastPrey) > EMPTY_ZONE_MS)
		{
			emptyZone(player, zone);
			return;
		}
		final int level = aimLevel(player); // ADR-0108 (owner quiz 24.12): the leader of a party measures by the party's working level.
		final WorldObject target = player.getTarget();
		final Set<Integer> questMobs = zone == _questZone ? _questMobs : Set.of();
		final Set<Integer> farmMobs = (zone != null) && (zone == _farmZone) ? _farmMobs : Set.of(); // 14.12: AiFarm's session.
		final List<Monster> press = pressing(player);
		final boolean paired = pairTick(player, zone, press); // ADR-0108 (owner quiz 24.12, round 3): then only the monsters of the pairs press the party.
		if (!paired && !press.isEmpty())
		{
			// R4-fix P3 / R4-fix2: the monsters on the bot first, no new target. Core 04.12b (user 04.12, quiz 04.12b): on its pet and its
			// party mates too - no new monster, no walk to one, no wander, until every one of them is dead (or out of reach, pressTarget).
			focusPress(player, press);
			_idleTicks = 0;
			final long now = System.currentTimeMillis();
			if (dbg() && ((now - _pressLogged) > 10_000))
			{
				_pressLogged = now;
				dbg("HUNT", "PRESS: " + press.size() + " monster(s) on me / the party - no new target until they are dead (fights " + AiBot.describeObject(player, player.getTarget()) + ")");
			}
			return;
		}
		if ((target instanceof Monster m) && !m.isAlikeDead() && !engaged(player, m) && !questMobs.contains(m.getId()) && !farmMobs.contains(m.getId()) && !wantsFat(player, m) && triesBetter(m.getLevel(), level, _betterTriedAt, System.currentTimeMillis()))
		{
			// Autoplay picked the nearest monster, a much weaker one: take a better one if there is any. Owner 10.12 (quiz 10.12): a monster
			// below the bot's level too - for one not below it within the choice's range (the press of Core 04.12b is handled above); that
			// search at most once per BETTER_RETRY_MS (a grey one - every tick, as before).
			if (m.getLevel() >= (level - GREY_LEVELS))
			{
				_betterTriedAt = System.currentTimeMillis();
			}
			// ADR-0108 (review 24.12): from a grey one the bot alone looks as far as its own search goes; for a somewhat higher monster - near, as
			// before (no wide search whose find is thrown away).
			final Monster better = findTarget(player, zone, human && (m.getLevel() < (level - GREY_LEVELS)) ? SEEK_RANGE : ENGAGE_RANGE * 2);
			if ((better != null) && dropsForBetter(m.getLevel(), better.getLevel(), level))
			{
				if (dbg())
				{
					dbg("HUNT", "drops weak target " + AiBot.describeObject(player, m) + " for " + AiBot.describeObject(player, better));
				}
				engage(player, better);
				return;
			}
		}
		if (!questMobs.isEmpty() && (target instanceof Monster m) && !m.isAlikeDead() && !questMobs.contains(m.getId()) && !engaged(player, m))
		{
			// The autoplay took the nearest monster; the quest needs other ones.
			final Monster better = findTarget(player, zone, ENGAGE_RANGE * 2);
			if ((better != null) && questMobs.contains(better.getId()))
			{
				if (dbg())
				{
					dbg("QUEST", "drops " + AiBot.describeObject(player, m) + " for the quest monster " + AiBot.describeObject(player, better));
				}
				engage(player, better);
				return;
			}
		}
		if (!farmMobs.isEmpty() && !_reflex.sweeping() && (target instanceof Monster m) && !m.isAlikeDead() && !farmMobs.contains(m.getId()) && !engaged(player, m) && ((System.currentTimeMillis() - _farmTriedAt) >= BETTER_RETRY_MS))
		{
			// 14.12 (owner quiz 14.12): the autoplay took another monster; the farm session wants its own ones (searched at most every BETTER_RETRY_MS).
			_farmTriedAt = System.currentTimeMillis();
			final Monster better = findTarget(player, zone, ENGAGE_RANGE * 2);
			if ((better != null) && farmMobs.contains(better.getId()))
			{
				if (dbg())
				{
					dbg("FARM", "drops " + AiBot.describeObject(player, m) + " for the farm monster " + AiBot.describeObject(player, better));
				}
				engage(player, better);
				return;
			}
		}
		if (followPick(player, player.getTarget()))
		{
			return; // ADR-0108 (owner quiz 24.12): on the way to the monster it has chosen.
		}
		// ADR-0108: the autoplay found nothing free near the bot - looks farther at once, not after the combat stance and the idle ticks.
		// Round 3: so does the leader of the pairs - he is in the combat stance as long as any pair fights.
		final boolean seek = ((human && _seekNow && (_pick == null)) || (paired && !player.isMoving()) || (_labRoom && !player.isMoving())) && (target == null) && (System.currentTimeMillis() >= _seekAfter) && !_reflex.sweeping();
		if (!seek && (_toSpot != null) && (target == null) && !staysInStance(player) && walkToSpot(player, zone))
		{
			_idleTicks = 0;
			return;
		}
		if (!seek && ((target != null) || player.isMoving() || staysInStance(player))) // ADR-0115: the combat stance alone does not hold the hunt.
		{
			_idleTicks = 0;
			return;
		}
		if (loot(player))
		{
			return; // R4-fix P3: own drops beyond the autoplay's 200.
		}
		if (!seek && (++_idleTicks < SEEK_IDLE_TICKS))
		{
			return;
		}
		_idleTicks = 0;
		_seekNow = false;
		_pickHolder = null;
		// ADR-0108 (owner quiz 24.12, round 3): the leader's own pair without a monster helps another one with a tough monster first (AiPartyPairs.plan).
		final Monster help = paired && (World.findObject(AiPartyPairs.mobOf(player.getObjectId(), player.getObjectId(), System.currentTimeMillis())) instanceof Monster tough) && !tough.isAlikeDead() ? tough : null;
		final Monster monster = help != null ? help : findTarget(player, zone, SEEK_RANGE);
		_seekAfter = monster == null ? System.currentTimeMillis() + SEEK_RETRY_MS : 0; // ADR-0108: nothing to take - lets the walk below go on.
		if (monster != null)
		{
			_lastPrey = System.currentTimeMillis();
			if (strikesUpstart(player))
			{
				return; // ADR-0108 (owner quiz 24.12, round 3): the one who took the monster, not the monster - the only place that decides it.
			}
			engage(player, monster);
			return;
		}
		if (paired && AiPartyPairs.busy(player.getObjectId(), System.currentTimeMillis()))
		{
			_lastPrey = System.currentTimeMillis();
			return; // ADR-0108 (round 3): the other pairs still fight here - their leader does not wander off.
		}
		// Nobody to hunt nearby: walk to a random reachable point around a spot of the zone (mostly the one the bot is at).
		final int[] here = zone == null ? null : nearestSpot(zone, _failedSpots, player.getX(), player.getY());
		for (int i = 0; i < 5; i++)
		{
			final int[] around = (zone == null) || (Rnd.get(3) > 0) ? here : zone.spots()[Rnd.get(zone.spots().length)];
			final int x = around == null ? player.getX() + Rnd.get(-1500, 1500) : around[0] + Rnd.get(-700, 700);
			final int y = around == null ? player.getY() + Rnd.get(-1500, 1500) : around[1] + Rnd.get(-700, 700);
			// ADR-0146: a point around a spot lies on the level of the spot - from a ledge above it nothing is "reachable", the bot walks down.
			final int z = GeoEngine.getInstance().getHeight(x, y, (around == null) || (around.length < 3) ? player.getZ() : around[2]);
			if ((Math.hypot(x - player.getX(), y - player.getY()) > 300) && _bot.getMove().canReach(x, y, z))
			{
				_bot.getMove().reset();
				_bot.getMove().go(x, y, z, 150, "бродит по месту охоты в поисках мобов");
				return;
			}
		}
		if ((here != null) && walksOn(zone == _dungeonZone, _failedSpots.contains(spotIndex(zone, here)), toMiddle(here, player.getX(), player.getY(), player.getZ())))
		{
			_toSpot = here;
			_toSpotZone = zone;
		}
		if (dbg())
		{
			dbg("HUNT", "no monster within " + SEEK_RANGE + " and no reachable wander point around " + AiBot.pos(player) + (_toSpot != null ? " - on to the spot " + _toSpot[0] + "," + _toSpot[1] + "," + _toSpot[2] : ""));
		}
	}

	/**
	 * ADR-0115 (user quiz 25.12): the core keeps the combat stance for 15 s after the last hit, and the hunt looked for no monster beyond the
	 * autoplay's 1400 until its end - a healthy bot stood by the corpse for 15-18 s. The stance alone no longer holds it ({@link #hunt} has
	 * already dealt with the monsters on the bot and its party); a tired one still waits it out, because it may sit only after it.
	 */
	private boolean staysInStance(Player player)
	{
		return player.isInCombat() && holdsStance(player.isAttackingNow() || player.isCastingNow() || _bot.isUnderAttack(), _reflex.sweeping(), waitsToRest(player));
	}

	/** ADR-0115 (pure, harness): in the combat stance with no target - the bot stays while it fights, sweeps a corpse or is about to rest. */
	static boolean holdsStance(boolean fighting, boolean sweeping, boolean waitsToRest)
	{
		return fighting || sweeping || waitsToRest;
	}

	/** ADR-0115: the field rest would start but for the combat stance (the thresholds of {@link #rest}). */
	private boolean waitsToRest(Player player)
	{
		if ((System.currentTimeMillis() < _noRestUntil) || AiLimits.underLimits(player))
		{
			return false;
		}
		final double below = "1".equals(_bot.getPersona().career("lever.rest", "")) ? LESSON_FIELD_REST_BELOW_HP : FIELD_REST_BELOW_HP;
		return ((player.getCurrentHp() / Math.max(1, player.getMaxHp())) < below) || AiMana.lowOnMana(player) || (tiredMember(player) != null);
	}

	/**
	 * No monster for {@value #EMPTY_ZONE_MS} ms inside the zone. A zone by level is avoided like an unreachable one and another
	 * is chosen; a fallback spot is dropped (the zone choice runs again); a player's "hunt here" spot stays, but the bot says
	 * once in its journal that there is nothing to hunt (the model can tell the player).
	 */
	private void emptyZone(Player player, AiData.Zone zone)
	{
		_lastPrey = System.currentTimeMillis();
		_toSpot = null;
		if (zone == null)
		{
			return;
		}
		if ((zone == _dungeonZone) && (_dungeonUntil > 0))
		{
			// Core 01.12b (user quiz 01.12; 01.12 run: 279 outings dropped as a "fallback spot" after 90 s, then "no zone has a way from
			// here"): the dungeon zone is kept until its time - the spots in sight are empty, the bot walks to the next one.
			final int marked = markEmptyAround(zone.spots(), _dungeonFailed, player.getX(), player.getY(), DUNGEON_SEEN);
			_spot = null;
			_inZone = false;
			_bot.getMove().reset();
			if (nextDungeonSpot(zone.spots(), _dungeonFailed, player.getX(), player.getY()) < 0)
			{
				dungeonAllEmpty(player, zone);
				return;
			}
			_dungeonWalk = true;
			_bot.event("zone", "здесь в подземелье пусто - иду к другому месту: " + zone.name());
			if (dbg())
			{
				dbg("ZONE", "SEVEN SIGNS DUNGEON: " + marked + " spot(s) around " + AiBot.pos(player) + " EMPTY for " + (EMPTY_ZONE_MS / 1000) + " s - next spot, " + (zone.spots().length - _dungeonFailed.size()) + " of " + zone.spots().length + " left");
			}
			return;
		}
		if ((zone == _questZone) && ((_failedSpots.size() + 1) >= zone.spots().length) && _bot.getDeaths().refusedLately(_questMobs))
		{
			// User 25.12: its monsters are there - the bot itself does not take them for now; the quest waits and is not given up.
			_bot.getQuest().pause(System.currentTimeMillis() + AiDeathMemory.QUEST_PAUSE_MS, player.getLevel() + 1);
			_failedSpots.clear();
			_inZone = false;
			return;
		}
		if ((zone == _questZone) && ((_failedSpots.size() + 1) >= zone.spots().length))
		{
			_questBlocked = true; // Every spot of the quest monsters was empty for this bot.
			_questBlockReason = "не нашёл там нужных мобов";
			_failedSpots.clear();
			_inZone = false;
			if (dbg())
			{
				dbg("QUEST", "quest place " + zone.name() + " EMPTY (no quest monster for " + (EMPTY_ZONE_MS / 1000) + " s at every spot)");
			}
			return;
		}
		if ((zone == _manualZone) && _manualByPlayer)
		{
			if (!_emptyReported)
			{
				_emptyReported = true;
				_bot.event("zone", "на месте, где попросили охотиться, нет подходящих мобов уже " + (EMPTY_ZONE_MS / 1000) + " с");
				if (dbg())
				{
					dbg("ZONE", "manual spot (asked by a player) EMPTY for " + (EMPTY_ZONE_MS / 1000) + " s at " + AiBot.pos(player) + " - stays, journal says so");
				}
			}
			return;
		}
		if (zone == _manualZone)
		{
			_manualZone = null;
			if (dbg())
			{
				dbg("ZONE", "fallback spot EMPTY for " + (EMPTY_ZONE_MS / 1000) + " s at " + AiBot.pos(player) + " - dropped, choosing a zone again");
			}
		}
		else if ((_failedSpots.size() + 1) < zone.spots().length)
		{
			// Another spot of the same zone first (the monsters here are taken / below a cliff).
			final int[] here = nearestSpot(zone, _failedSpots, player.getX(), player.getY());
			_failedSpots.add(spotIndex(zone, here));
			_spot = null;
			_bot.event("zone", "на этом месте охоты пусто - иду к другой стоянке мобов в " + zone.name());
			if (dbg())
			{
				dbg("ZONE", "zone #" + zone.id() + " spot " + here[0] + "," + here[1] + " EMPTY for this bot (" + (EMPTY_ZONE_MS / 1000) + " s) - next spot, " + (zone.spots().length - _failedSpots.size()) + " left");
			}
		}
		else
		{
			_badZones.put(zone.id(), System.currentTimeMillis() + BAD_ZONE_MS);
			_zone = null;
			_spot = null;
			_failedSpots.clear();
			_blockedZones++;
			LOGGER.info("AiBot: " + _bot.getName() + " finds no monsters it can reach in zone #" + zone.id() + " " + zone.name() + " - choosing another one.");
			_bot.event("zone", "на месте охоты " + zone.name() + " не нашёл мобов, до которых можно дойти - ищу другое место");
			if (dbg())
			{
				dbg("ZONE", "zone #" + zone.id() + " " + zone.name() + " EMPTY for this bot (no reachable monster for " + (EMPTY_ZONE_MS / 1000) + " s at " + AiBot.pos(player) + ") - avoided for " + (BAD_ZONE_MS / 60000) + " min, blocked zones in a row " + _blockedZones);
			}
		}
		_inZone = false;
		_bot.getMove().reset();
	}

	/**
	 * The core sometimes keeps a bot "moving" to the point it stands on (no MOVE_TO end): autoplay and the hunt logic then
	 * wait forever. After {@value #FROZEN_TICKS} ticks without moving the order is dropped (intention ACTIVE).
	 * @return {@code true} if the bot was unfrozen this tick
	 */
	private boolean unfreeze(Player player)
	{
		if (!player.isMoving() || player.isCastingNow() || player.isAttackingNow())
		{
			_frozenTicks = 0;
			return false;
		}
		if ((Math.abs(player.getX() - _frozenX) > 30) || (Math.abs(player.getY() - _frozenY) > 30))
		{
			_frozenX = player.getX();
			_frozenY = player.getY();
			_frozenTicks = 0;
			return false;
		}
		if (++_frozenTicks < FROZEN_TICKS)
		{
			return false;
		}
		_frozenTicks = 0;
		AiWorldHealth.frozen(_bot.getName(), System.currentTimeMillis()); // Core 07.12 (user quiz 07.12): many bots frozen at once = a sick world.
		if (dbg())
		{
			dbg("STUCK", "FROZEN: core says moving to " + player.getXdestination() + "," + player.getYdestination() + "," + player.getZdestination() + " but the bot stands at " + AiBot.pos(player) + " for " + FROZEN_TICKS + " ticks - order dropped");
		}
		player.getAI().setIntentionActive();
		player.setTarget(null);
		_bot.getMove().reset();
		return true;
	}

	/**
	 * Rest like a player (R4-fix P3): sit down when nothing attacks the bot and stand up when rested.
	 * <ul>
	 * <li>Before the road ({@code road}): below {@value #ROAD_REST_UNTIL} of HP (casters: also of MP) - up to it. A revived bot
	 * walks out of town through this too.</li>
	 * <li>In the field: below {@value #FIELD_REST_BELOW_HP} of HP, or a mystic at {@value AiMana#REST_AT} of MP or below, with no
	 * monster it must fight (AiMana.mustFight) and no aggressive one close - up to {@value #ROAD_REST_UNTIL} of HP / the rest's random
	 * {@value AiMana#STAND_MIN}-{@value AiMana#STAND_MAX} of MP (Core 07.12b, user quiz 07.12).</li>
	 * <li>The lesson "rest more" (AiPersona lever "rest") raises the thresholds.</li>
	 * </ul>
	 * @return {@code true} while resting
	 */
	/** R4-fix3: a rest that does not heal (30.10: Kirok sat 25 min in the water of the elven village, HP going down) ends. */
	private long _restStartedAt;
	private double _restStartHp;
	private long _noRestUntil;
	private static final long REST_CHECK_MS = 45_000;
	private static final long NO_REST_MS = 3 * 60_000L;

	private boolean rest(Player player, boolean road)
	{
		return rest(player, road, false);
	}

	/**
	 * User 25.12 (AiPkDrop: "it must be fit before it goes for its things"): the preparation of {@link #travel} for a walk another file leads -
	 * the road rest (HP and, for every class, MP up to {@value #ROAD_REST_UNTIL}), then the Newbie Guide's buffs (never with a red name).
	 * @return {@code true} while it holds the bot; {@code false} - prepared, or the rest is not possible here and now
	 */
	boolean prepareRoad(Player player)
	{
		return rest(player, true, true) || ((player.getKarma() <= 0) && _reflex.newbieBuffs(player));
	}

	/** @param mana the road rest counts the MP of a fighter too ({@link #prepareRoad}) */
	private boolean rest(Player player, boolean road, boolean mana)
	{
		// ADR-0055 (owner report 12.12): the holder of a cursed weapon fights by hand - it rests for its HP only, never for the mana.
		final boolean caster = !player.isCursedWeaponEquipped() && (mana || AiSocial.profile(player).mage()); // The road rest.
		final boolean mystic = AiMana.mysticOnMana(player); // Core 07.12b: the field rest for MP (AiMana).
		final boolean lesson = "1".equals(_bot.getPersona().career("lever.rest", ""));
		final double until = lesson ? LESSON_REST_UNTIL : ROAD_REST_UNTIL;
		final double hp = player.getCurrentHp() / Math.max(1, player.getMaxHp());
		final double mp = player.getCurrentMp() / Math.max(1, player.getMaxMp());
		if (!road && AiPull.active(_bot) && AiPull.tick(_bot, player))
		{
			return true; // Core 18.11e: the leader brings / kills the monsters it pulled to the sitters.
		}
		if (_resting)
		{
			final Player waitsFor = (System.currentTimeMillis() - _restStartedAt) < PARTY_WAIT_MS ? tiredMember(player) : null;
			// Core 07.12b (review 07.12): the field rest of a mystic ends at its stand threshold AND with MP for one of its attack skills.
			final boolean manaOk = _roadRest ? (!caster || (mp >= until)) : AiMana.manaRested(player);
			final boolean rested = (hp >= until) && manaOk && (waitsFor == null);
			if (!_roadRest && (waitsFor != null) && AiPull.fit(player) && !_bot.isUnderAttack() && AiPull.tick(_bot, player))
			{
				_resting = false; // Core 18.11e (user quiz): only waiting for a member and fit - pulls to the camp instead of sitting.
				return true;
			}
			// Core 04.12b: a monster on a party mate - up and fight. Core 07.12b (user quiz 07.12): the field rest - only a monster it must
			// fight (AiMana.mustFight: on it, its pet, an unheld mystic, a fighter low and alone); a fighter with its own monster is no reason.
			if (rested || _bot.isUnderAttack() || (_roadRest ? pressed(player) : mustFight(player)))
			{
				_resting = false;
				_bot.stand();
				if (dbg())
				{
					dbg("HUNT", "rest over" + (rested ? "" : " (ATTACKED)") + " (HP " + (int) player.getCurrentHp() + "/" + player.getMaxHp() + ", MP " + (int) player.getCurrentMp() + "/" + player.getMaxMp() + ")");
				}
				return false;
			}
			final long now = System.currentTimeMillis();
			if (((now - _restStartedAt) > REST_CHECK_MS) && (player.getCurrentHp() <= (_restStartHp + (player.getMaxHp() * 0.02))) && (hp < until))
			{
				_resting = false;
				_noRestUntil = now + NO_REST_MS;
				_bot.stand();
				_bot.event("rest", "сижу, а здоровье не прибавляется (" + (int) player.getCurrentHp() + "/" + player.getMaxHp() + ") - что-то не так с этим местом, иду дальше");
				if (dbg())
				{
					dbg("HUNT", "rest DOES NOT HEAL (HP " + (int) _restStartHp + " -> " + (int) player.getCurrentHp() + " in " + ((now - _restStartedAt) / 1000) + " s at " + AiBot.pos(player) + ") - no rest for " + (NO_REST_MS / 60_000) + " min, walks on");
				}
				return false;
			}
			if (!player.isSitting())
			{
				_bot.sit();
			}
			_lastPrey = now;
			return true;
		}
		if (System.currentTimeMillis() < _noRestUntil)
		{
			return false;
		}
		if (!road && AiLimits.underLimits(player))
		{
			return false; // Core 26.11c: under the limits on purpose (Frenzy / Guts / Zealot on) - fights, does not sit.
		}
		// Core 07.12b (user quiz 07.12): a mystic at AiMana.REST_AT of MP that may sit (AiMana.Step.SIT: no monster it must fight, no MP to
		// finish its own one that somebody else holds) leaves its target and sits even right after a fight (the combat stance).
		final boolean manaSit = !road && (manaStep(player) == AiMana.Step.SIT);
		if (!manaSit && (player.getTarget() instanceof Creature c) && !c.isAlikeDead() && c.isMonster())
		{
			return false;
		}
		// Core 04.12b: not while a monster is on a party mate (the leader sat to wait for the one being beaten). Core 07.12b (user quiz
		// 07.12): the field rest - only while a monster it must fight is there (AiMana.mustFight); the road rest - as before.
		if ((!manaSit && player.isInCombat()) || _bot.isUnderAttack() || player.isInsideZone(ZoneId.SIEGE) || (road ? pressed(player) : mustFight(player)))
		{
			return false;
		}
		final boolean tired;
		final String why;
		if (road)
		{
			tired = (hp < until) || (caster && (mp < until));
			why = "перед дорогой отдыхаю (HP " + (int) (hp * 100) + "%" + (caster ? ", MP " + (int) (mp * 100) + "%" : "") + ")";
		}
		else
		{
			final double below = lesson ? LESSON_FIELD_REST_BELOW_HP : FIELD_REST_BELOW_HP;
			final boolean lowMp = AiMana.lowOnMana(player); // Core 07.12b (review 07.12): out of mana - also no MP for any attack skill.
			final Player member = tiredMember(player);
			if ((member != null) && (hp >= below) && !lowMp && AiPull.fit(player) && AiPull.tick(_bot, player))
			{
				return true; // Core 18.11e (user quiz): a member sits - the fit leader pulls 1-2 monsters to the camp instead of waiting.
			}
			tired = (hp < below) || lowMp || (member != null);
			why = hp < below ? "мало здоровья - сел отдохнуть" : lowMp ? "кончилась мана - сел отдохнуть" : member != null ? "жду " + member.getName() + " - пусть отдохнёт, без него дальше не тяну" : "";
		}
		if (!tired || aggroNear(player))
		{
			return false; // Rested enough, or an aggressive monster stands close: fight / walk on instead of sitting in its face (Core 07.12b: a mystic out of mana - AiMana.step drinks / hits, canSit).
		}
		_resting = true;
		_restStartedAt = System.currentTimeMillis();
		_restStartHp = player.getCurrentHp();
		_roadRest = road;
		if (manaSit && (player.getTarget() != null))
		{
			player.setTarget(null); // Core 07.12b: its monster is held by the party - the autoplay must not walk back to it.
		}
		_bot.getMana().sitDown(); // Core 07.12b: the stand threshold of this rest (AiMana.STAND_MIN-STAND_MAX).
		setHunting(false);
		_bot.getMove().reset();
		_bot.sit();
		_bot.event("rest", why);
		if (dbg())
		{
			dbg("HUNT", (road ? "ROAD REST" : "FIELD REST") + " at " + AiBot.pos(player) + ": HP " + (int) player.getCurrentHp() + "/" + player.getMaxHp() + ", MP " + (int) player.getCurrentMp() + "/" + player.getMaxMp() + " - sits until " + (int) (until * 100) + "%" + (!road && mystic ? " HP, " + (int) (_bot.getMana().standAt() * 100) + "% MP" : "") + (lesson ? " (lesson: rest more)" : ""));
		}
		return true;
	}

	/** Core 17.11: a mystic low on MP (the same test for a hunting bot and an ASSIST member, AiGoals). Core 07.12b: AiMana.lowOnMana. */
	static boolean lowOnMana(Player p)
	{
		return AiMana.lowOnMana(p);
	}

	/** Core 17.11: low on HP, or a mystic low on MP - time to sit down (field thresholds). */
	static boolean partyTired(Player p)
	{
		return !p.isDead() && (((p.getCurrentHp() / Math.max(1, p.getMaxHp())) < FIELD_REST_BELOW_HP) || lowOnMana(p));
	}

	/** Core 17.11: rested enough to go on (80% HP; Core 07.12b: a mystic at its rest's stand threshold, AiMana.manaRested). */
	static boolean partyRested(Player p)
	{
		return p.isDead() || (((p.getCurrentHp() / Math.max(1, p.getMaxHp())) >= ROAD_REST_UNTIL) && AiMana.manaRested(p));
	}

	/**
	 * Core 17.11 (17.11 12:56, Devil's Isle: Corix led two casters at 1-9% MP into the next pack, all three died): the bot leader of a
	 * managed party waits while a member near it is tired (low HP, a caster low on MP) or still sits resting.
	 * @return the member it waits for, or {@code null}
	 */
	private Player tiredMember(Player player)
	{
		if (!_bot.getGroup().leadsHunt())
		{
			return null;
		}
		for (Player m : player.getParty().getMembers())
		{
			if ((m == player) || m.isDead() || (player.calculateDistance3D(m) > PARTY_WAIT_RANGE) || AiLimits.underLimits(m) || AiLimits.beingDrained(m))
			{
				continue; // Core 26.11c: a Destroyer under the limits is low on purpose - nobody waits for it.
			}
			final AiBot b = AiBotManager.getInstance().getBot(m.getName());
			final boolean resting = (b != null) && b.getGoals().isAssistResting();
			if (resting ? !partyRested(m) : partyTired(m))
			{
				return m;
			}
		}
		return null;
	}

	/**
	 * R4-fix P3: picks up drops lying around (own kills beyond the autoplay's 200, and on the road - 30.10 log: herbs and coal left
	 * behind on the way to a quest). Only free items or the bot's own, reachable in a straight line, while nothing attacks it.
	 * @return {@code true} if the bot walks to / picks up an item this tick
	 */
	private boolean loot(Player player)
	{
		if (_loot.leads())
		{
			return true; // ADR-0129: collects by its own timer.
		}
		// Core 03.12 (user quiz 03.12): fewer than AiBag.RESERVE free slots - no pick-up (the autoplay's neither); the trip unloads the bag.
		final boolean low = AiBag.lowRoom(player);
		final boolean off = low || _loot.minds(player) || AiCursed.swordNear(player); // ADR-0056: a cursed sword near a bot below the level - the autoplay picks nothing up.
		if (player.getAutoPlaySettings().doPickup() == off)
		{
			player.getAutoPlaySettings().setPickup(!off);
		}
		if (low || _bot.isUnderAttack() || !player.isInventoryUnder90(false) || player.isSitting())
		{
			return false;
		}
		// Core 03.12 (bug report 29.11 item 3): free items by owner and drop protection (AiPkDrop.free) - a player's death drop too.
		final Item item = World.getFirstVisibleObjectInRange(player, Item.class, LOOT_RANGE, i -> i.isSpawned() && AiPkDrop.free(i, player) && AiCursed.mayLoot(player, i) && (!AiLoot.on() || AiLoot.takes(player, i)) && GeoEngine.getInstance().canMoveToTarget(player.getX(), player.getY(), player.getZ(), i.getX(), i.getY(), i.getZ(), player.getInstanceId()));
		if (item == null)
		{
			return false;
		}
		if (player.calculateDistance2D(item) > 20)
		{
			if (!player.isMoving())
			{
				player.getAI().setIntentionMoveTo(item);
			}
			return true;
		}
		if (dbg())
		{
			dbg("HUNT", "LOOT picks up " + item.getName() + " x" + item.getCount() + " at " + AiBot.pos(player));
		}
		final AiPkDrop.Drop drop = AiPkDrop.of(item);
		player.doPickupItem(item);
		if ((drop != null) && !item.isSpawned())
		{
			AiPkDrop.onPicked(_bot, player, drop); // Core 03.12: a player's death drop - its own, a friend's (give back?), a stranger's.
		}
		return true;
	}

	/**
	 * Owner 12.12 (quiz 12.12): ranged classes killed from 600-900 and the drop stayed on the ground - the autoplay only picks up within
	 * 200 and takes the next target at once, so {@link #loot} never got a turn. A kill farther than {@value #FAR_LOOT_FROM} opens a
	 * window of {@value #FAR_LOOT_MS} ms: the autoplay gets no new target ({@link #autoPlayTarget}) and the bot walks to the corpse and
	 * picks its drop up ({@link #farLoot}). Solo bots and the bot leading the hunt of its party only (quiz 12.12): a plain party member
	 * keeps assisting - whoever stands by the corpse picks the drop up.
	 */
	private void noteFarKill(Attackable mob)
	{
		final Player player = _bot.getPlayer();
		if ((player == null) || player.isDead() || (mob == null) || (player.calculateDistance2D(mob) <= FAR_LOOT_FROM))
		{
			return;
		}
		if ((player.getParty() != null) && !_bot.getGroup().leadsHunt())
		{
			return;
		}
		if (_loot.minds(player))
		{
			return; // ADR-0129: AiLoot has the corpse already.
		}
		if (AiBag.lowRoom(player) || !player.isInventoryUnder90(false))
		{
			return; // loot() picks nothing up anyway - no point pausing the autoplay.
		}
		_lootSpot = new int[]
		{
			mob.getX(),
			mob.getY(),
			mob.getZ()
		};
		_lootUntil = System.currentTimeMillis() + FAR_LOOT_MS;
		if (dbg())
		{
			dbg("HUNT", "FAR LOOT: killed " + mob.getName() + " at " + (int) player.calculateDistance2D(mob) + " - walks for the drop before the next target");
		}
	}

	/** The far-loot window is open ({@link #noteFarKill}): the autoplay takes no new target while the bot collects its drop. */
	private boolean lootWaiting()
	{
		if (_lootSpot == null)
		{
			return false;
		}
		if (System.currentTimeMillis() > _lootUntil)
		{
			_lootSpot = null;
			return false;
		}
		return true;
	}

	/**
	 * Walks to the corpse of a far ranged kill and picks its drop up ({@link #noteFarKill}). Yields to the sweep queue (Core 11.12c),
	 * to monsters pressing the bot / its party and to a fight at hand; a bot already sitting stays sitting (the window just expires).
	 * @return {@code true} if this leads the bot this tick
	 */
	private boolean farLoot(Player player)
	{
		final int[] spot = _lootSpot;
		if ((spot == null) || _reflex.sweeping() || player.isSitting())
		{
			return false;
		}
		if (System.currentTimeMillis() > _lootUntil)
		{
			_lootSpot = null;
			return false;
		}
		if (_bot.isUnderAttack() || !pressing(player).isEmpty())
		{
			return false; // Fight first; the window stays (a new far kill refreshes it).
		}
		if ((player.getTarget() instanceof Creature c) && c.isMonster() && !c.isAlikeDead())
		{
			return false; // Finish the fight at hand first.
		}
		if (loot(player))
		{
			return true;
		}
		if (player.calculateDistance2D(spot[0], spot[1], spot[2]) > (LOOT_RANGE / 2))
		{
			// The drop lies beyond loot()'s sight (a bow kill from 900): walk towards the corpse first.
			if (!player.isMoving())
			{
				player.getAI().setIntentionMoveTo(new Location(spot[0], spot[1], spot[2]));
			}
			return true;
		}
		_lootSpot = null; // At the corpse and nothing free left to pick up.
		return false;
	}

	/** R4-fix: a player's lesson "do not go there" - the zone the bot hunts in / walks to is avoided for 3 hours. */
	String avoidCurrentZone(String who)
	{
		final AiData.Zone zone = _zone;
		if ((zone == null) || (zone == _manualZone) || (zone.id() < 0))
		{
			return null;
		}
		_badZones.put(zone.id(), System.currentTimeMillis() + LESSON_AVOID_MS);
		_zone = null;
		_inZone = false;
		_spot = null;
		_failedSpots.clear();
		if (dbg())
		{
			dbg("ZONE", "zone #" + zone.id() + " " + zone.name() + " AVOIDED for " + (LESSON_AVOID_MS / 60_000) + " min - lesson from " + who);
		}
		return zone.name();
	}

	/** Targets a monster close by (autoplay attacks it), or walks to a far one around obstacles. */
	private void engage(Player player, Monster monster)
	{
		final boolean human = humanPick(player);
		if (human)
		{
			takePick(player, monster); // ADR-0108 (owner quiz 24.12): claimed - the other bots choose another one.
		}
		final double d = player.calculateDistance2D(monster);
		if ((d <= ENGAGE_RANGE) && GeoEngine.getInstance().canSeeTarget(player, monster))
		{
			final Pick pick = _pick;
			if (human && (pick != null) && (pick.mob() == monster))
			{
				pick.hold().see(); // The autoplay may be given it from now on.
				if (!engaged(player, monster) && (AiTactics.shieldPet(player) != null))
				{
					return; // ADR-0056 (review 24.12): a mystic with a live pet takes a new monster only from the autoplay's socket - the pet first (petFirst).
				}
			}
			player.setTarget(monster);
			if (dbg())
			{
				dbg("HUNT", "targets " + AiBot.describeObject(player, monster));
			}
			return;
		}
		// 06.11 22:06-22:10 (Peros stood 4 min): a reset on every tick made each call a "new goal" - the cached path was planned and
		// never walked (the autoplay keeps the pump off). The same monster keeps its walk.
		if (monster.getObjectId() != _engageId)
		{
			_engageId = monster.getObjectId();
			_bot.getMove().reset();
		}
		if (human && (player.getTarget() instanceof Monster old) && (old != monster))
		{
			letGo(player, old); // ADR-0108: the autoplay would run to the dropped one (not hit yet - the callers check).
		}
		if (_bot.getMove().go(monster.getX(), monster.getY(), monster.getZ(), 300, TO_MOB + monster.getName()) == AiMove.Result.BLOCKED)
		{
			if (_bot.getMove().blockedByDeadly())
			{
				// ADR-0126 (run of 25.12: Ularin chose one Satyr after another behind the same deadly monsters, 9 times in 3 min): the place, not the one monster.
				final long now = System.currentTimeMillis();
				_walledOff.removeIf(w -> w[3] <= now);
				_walledOff.add(new long[]
				{
					monster.getX(),
					monster.getY(),
					monster.getZ(),
					now + WALLED_MS
				});
				if (dbg())
				{
					dbg("HUNT", "WALLED OFF: " + monster.getName() + " at " + monster.getX() + "," + monster.getY() + "," + monster.getZ() + " - no monster within " + WALLED_RANGE + " of it for " + (WALLED_MS / 60_000) + " min");
				}
			}
			if (human)
			{
				giveUpPick(player, monster, "no way to it");
			}
			return;
		}
		_loot.approach(monster); // ADR-0129: the path and the first sight of it without waiting for the next tick.
	}

	/** ADR-0126: a monster behind deadly ones with no way round - its neighbours this near are behind them too (ms, game units, height). */
	static final long WALLED_MS = 5 * 60_000L;
	static final int WALLED_RANGE = 1000;
	static final int WALLED_HEIGHT = 400;
	/** The bot's own such places {x, y, z, until}: no choice of a target there, unless the monster is on the bot. */
	private final Queue<long[]> _walledOff = new ConcurrentLinkedQueue<>();

	/** Pure: the point is at one of the places {x, y, z, until} that still count. */
	static boolean walledOff(Iterable<long[]> places, int x, int y, int z, long now)
	{
		for (long[] w : places)
		{
			if ((now < w[3]) && (Math.hypot(w[0] - x, w[1] - y) <= WALLED_RANGE) && (Math.abs(w[2] - z) <= WALLED_HEIGHT))
			{
				return true;
			}
		}
		return false;
	}

	/** The monster {@link #engage} walks to (a new one resets the walk). */
	private int _engageId;

	/**
	 * Nearest live monster of a fitting level near a spot of the zone that the bot can walk to (checks the 5 nearest);
	 * monsters with a spoil list count {@value #SPOIL_TARGET_BONUS} closer (a spoiler's choice). Owner 10.12: the ones not below the bot's
	 * level first ({@link #higherFirst}; the 5 nearest of them, then the 5 nearest lower ones).
	 * ADR-0108 (owner quiz 24.12): a bot hunting alone keeps the choice it has made, looks as far as life.ini HuntSearchRange and chooses among
	 * the free ones by its own eye ({@link #choosePick}); one search of the world per call, the crowds are counted out of it.
	 */
	private Monster findTarget(Player player, AiData.Zone zone, int range)
	{
		final boolean human = humanPick(player);
		final Pick kept = human ? keptPick(player, System.currentTimeMillis()) : null;
		if ((kept != null) && (kept.mob() != player.getTarget()))
		{
			return kept.mob(); // ADR-0108: on the way to it already - no new search.
		}
		// The bot's own search (idle, the nearest one is taken, a grey target) goes as far as life.ini HuntSearchRange; "a better one near" stays near.
		final int reach = human && (range >= SEEK_RANGE) ? AiHuntPick.range() : range;
		final boolean spoils = AiSpoilRule.canSpoil(player); // ADR-0108: a spoil list draws only who can spoil (and keeps the skill).
		final int fatWork = hunter(player).melee() ? workLevel(player) : 0; // ADR-0116: 0 - no liking for x2-x4 monsters.
		final Predicate<Monster> fat = m -> (fatWork > 0) && AiFatMobs.fat(m.getId()) && AiFatMobs.wanted(m.getLevel(), fatWork);
		final int level = player.getLevel();
		final int minLevel = _bot.getGroup().minMobLevel(level, GREY_LEVELS); // Phase 2: a party does not grind grey mobs.
		final boolean leadsParty = _bot.getGroup().leadsHunt() && player.isInParty();
		final int[] partyLevels = leadsParty ? new ArrayList<>(player.getParty().getMembers()).stream().mapToInt(Player::getLevel).toArray() : new int[0];
		// R4-fix2: 0 above while weak; a party takes harder ones. ADR-0108 (owner quiz 24.12): a party leader counts from the party's strength - its zone
		// is chosen by it; the size is in it already, so only the healer comes on top (AiGroup.levelBonus counts the size once more).
		final int maxLevel = capLevel(level, partyLevels, leadsParty) + levelAbove(player) + (!leadsParty ? _bot.getGroup().levelBonus() : AiGroup.hasHealer(player.getParty()) ? PARTY_HEALER_ABOVE : 0);
		final int aim = aimLevel(player);
		final Set<Integer> questMobs = (zone != null) && (zone == _questZone) ? _questMobs : Set.of();
		final Set<Integer> farmMobs = (zone != null) && (zone == _farmZone) ? _farmMobs : Set.of(); // 14.12: grey ones too, like the quest monsters.
		final long searched = System.currentTimeMillis();
		final List<Monster> aggressive = new ArrayList<>(); // ADR-0108: the possible neighbours, collected by the same search.
		final List<Monster> found = new ArrayList<>(World.getVisibleObjectsInRange(player, Monster.class, reach, m ->
		{
			if (human && !m.isAlikeDead() && m.isAggressive())
			{
				aggressive.add(m);
			}
			return !m.isAlikeDead() && !m.isRaid() && (!_labRoom || labOk(player, m)) && !_pairSkip.contains(m.getObjectId()) && (_labRoom || (m.getLevel() <= (questMobs.contains(m.getId()) ? maxLevel + QUEST_LEVEL_ABOVE : maxLevel))) && (_labRoom || (m.getLevel() >= minLevel) || fat.test(m) || AiBot.onMe(m, player) || questMobs.contains(m.getId()) || farmMobs.contains(m.getId())) && !m.isInsideZone(ZoneId.PEACE) && m.isAutoAttackable(player) && !AiQuestMates.handsOff(player, m) && !killedMe(player, m) && (_labRoom || !walledOff(_walledOff, m.getX(), m.getY(), m.getZ(), searched) || AiBot.onMe(m, player)) && ((zone == null) || zone.near(m.getX(), m.getY(), AiRoutes.IN_SPOT + 400) || dungeonRoom(zone, m)) && (!human || !_pickIgnore.containsKey(m.getObjectId()) || AiBot.onMe(m, player)) && (freeOrMine(m, player) || (human && (pickAccess(m, player) != AiHuntPick.Access.NO)));
		}));
		if (_labRoom && found.isEmpty() && dbg())
		{
			labWhy(player, zone, reach, human);
		}
		// R4-fix P3: one at a time - a monster standing in a pack counts farther (30.10: deaths to packs of werewolves).
		final Map<Monster, Integer> crowd = new java.util.HashMap<>();
		for (Monster m : found)
		{
			crowd.put(m, human ? around(aggressive, m, CROWD_RANGE, o -> true) : World.getVisibleObjectsInRange(m, Monster.class, CROWD_RANGE, o -> !o.isAlikeDead() && o.isAggressive()).size());
		}
		if (!_labRoom && (System.currentTimeMillis() < _pullOneUntil)) // ADR-0143: in a lab room the owner decides what is fought - no level and crowd rules.
		{
			// R4-fix2b: AiCoach found "several monsters at once" - only monsters with no aggressive neighbour that could join.
			found.removeIf(m -> !AiBot.onMe(m, player) && ((human ? around(aggressive, m, PULL_ONE_RANGE, o -> !AiBot.onMe(o, player)) : World.getVisibleObjectsInRange(m, Monster.class, PULL_ONE_RANGE, o -> !o.isAlikeDead() && o.isAggressive() && !AiBot.onMe(o, player)).size()) > 0));
		}
		if ((_dungeonUntil > 0) && (leadsParty || !player.isInParty()))
		{
			AiPull.lightest(_bot, player, found); // Owner 29.12: no monster that comes alone - the lightest one is let through the rule.
			found.removeIf(m -> AiPull.crewCrowded(_bot, player, m)); AiPull.looked(); // ADR-0101 (owner 23.12): a party under the ground takes 1-2, never the crowd of a room; ADR-1005: the lab's pack, level and rest, a bot alone too.
		}
		// The wishes of the bot and the crowd around the monster, on top of the distance.
		final ToDoubleFunction<Monster> extra = m -> (crowd.getOrDefault(m, 0) >= 2 ? CROWD_PENALTY : 0) - (spoils && AiData.isSpoilable(m.getId()) ? SPOIL_TARGET_BONUS : 0) - (questMobs.contains(m.getId()) ? QUEST_TARGET_BONUS : 0) - (farmMobs.contains(m.getId()) ? FARM_TARGET_BONUS : 0) - (fat.test(m) ? AiFatMobs.TARGET_BONUS : 0); // ADR-0116: the x2-x4 monsters of a melee fighter.
		// Owner 10.12 (quiz 10.12): the monsters not below the bot's level first (in the same order, the 5 nearest of them checked), a lower
		// one (the 5 nearest) only when none of them can be reached; a quest monster and one that fights the bot count with the first.
		final Predicate<Monster> high = m -> notBelow(m.getLevel(), aim) || fat.test(m) || questMobs.contains(m.getId()) || farmMobs.contains(m.getId()) || AiBot.onMe(m, player);
		if (human)
		{
			return choosePick(player, found, extra, high);
		}
		found.sort(Comparator.comparingDouble(m -> player.calculateDistance2D(m) + extra.applyAsDouble(m)));
		final List<Monster> ordered = higherFirst(found, high);
		int highChecked = 0;
		int lowChecked = 0;
		for (Monster m : ordered)
		{
			if (high.test(m) ? (highChecked++ >= 5) : (lowChecked++ >= 5))
			{
				continue;
			}
			if (_bot.getMove().canReach(m.getX(), m.getY(), m.getZ()))
			{
				return m;
			}
		}
		return null;
	}

	/**
	 * Owner 10.12 (pure, harness): the autoplay's target of {@code targetLevel} (not hit yet) is dropped for {@code betterLevel} (the choice of
	 * {@link #findTarget}): a grey one ({@value #GREY_LEVELS}+ below) for any, as before; one below the bot's level only for one not below it.
	 */
	static boolean dropsForBetter(int targetLevel, int betterLevel, int level)
	{
		if (targetLevel < (level - GREY_LEVELS))
		{
			return true;
		}
		return !notBelow(targetLevel, level) && notBelow(betterLevel, level);
	}

	/** Owner 10.12: a target below the bot's level (not grey) is swapped for a better one at most this often (ms) - the search costs. */
	static final long BETTER_RETRY_MS = 10_000;
	/** Owner 10.12: when the bot last searched for a better target than a lower (not grey) one, 0 - never. */
	private long _betterTriedAt;

	/**
	 * Owner 10.12 (pure, harness): the hunt tick looks for a better target than the autoplay's one of {@code targetLevel}: a grey one
	 * ({@value #GREY_LEVELS}+ below) every tick, as before; one below the bot's {@code level} only {@value #BETTER_RETRY_MS} ms after the
	 * last search ({@code lastTry}, 0 - never) - found or not; one not below the level - never.
	 */
	static boolean triesBetter(int targetLevel, int level, long lastTry, long now)
	{
		if (targetLevel < (level - GREY_LEVELS))
		{
			return true;
		}
		if (notBelow(targetLevel, level))
		{
			return false;
		}
		return (lastTry == 0) || ((now - lastTry) >= BETTER_RETRY_MS);
	}

	/**
	 * Owner 10.12 (pure, harness; reviewer 10.12): the level the cap of the candidates counts from - a bot leading a party's hunt: ADR-0108
	 * (owner quiz 24.12) the strength of the party (the zone is chosen by it, {@link #partyWork} without penalties), else its own level.
	 */
	static int capLevel(int ownLevel, int[] partyLevels, boolean leadsParty)
	{
		return leadsParty && (partyLevels.length > 0) ? partyWork(partyLevels, new int[0], 0, 0) : ownLevel;
	}

	/** Owner 10.12 (pure, harness): a monster of {@code mobLevel} is not below the bot's {@code level} - preferred as a target. */
	static boolean notBelow(int mobLevel, int level)
	{
		return mobLevel >= level;
	}

	/**
	 * Owner 10.12 (pure, harness; quiz 10.12: "inside the zone the targets not below the bot's level"): the candidates in their order,
	 * the {@code high} ones first, the others after them; the order inside each part is kept.
	 */
	static <T> List<T> higherFirst(List<T> sorted, Predicate<T> high)
	{
		final List<T> out = new ArrayList<>(sorted.size());
		for (T t : sorted)
		{
			if (high.test(t))
			{
				out.add(t);
			}
		}
		for (T t : sorted)
		{
			if (!high.test(t))
			{
				out.add(t);
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- reflexes (AiReflex)
	
	/** A monster this bot killed: the kill journal and counters ({@link AiReflex#onKill}). */
	void onKill(Attackable mob)
	{
		final Pick pick = _pick;
		if ((pick != null) && (pick.mob() == mob))
		{
			dropPick(""); // ADR-0108: done - the next choice is a new one.
		}
		_reflex.onKill(mob);
		noteFarKill(mob); // Owner 12.12: a ranged kill - walk for the drop beyond the autoplay's 200 before the next target.
	}

	/** Owner report 11.12 (quiz 11.12): a monster this bot spoiled died, whoever killed it - into the sweep queue ({@link AiReflex#onSpoiledCorpse}). */
	void onSpoiledCorpse(Attackable mob, String killer)
	{
		_reflex.onSpoiledCorpse(mob, killer);
	}

	/**
	 * Owner report 11.12 (quiz 11.12): a spoiled corpse is being swept right now ({@link AiReflex#sweeping}) - nothing else leads the bot away or
	 * changes its target meanwhile (AiBot tick and pump, the autoplay's new target, the monsters pressing it).
	 */
	boolean sweeping()
	{
		return _reflex.sweeping();
	}
	
	/** A new kill counter starts after anything else happened (the journal line "killed N" counts one hunt). */
	void resetKills()
	{
		_reflex.resetKills();
	}
	
	/** Level reached: skills, paid profession, auto skills ({@link AiReflex#onLevelUp}). */
	void onLevelUp()
	{
		_reflex.onLevelUp();
	}

	/** N1: a due profession is bought as soon as the adena is there (AiBot slow tick). */
	void professionCheck()
	{
		_reflex.professionCheck();
	}
}
