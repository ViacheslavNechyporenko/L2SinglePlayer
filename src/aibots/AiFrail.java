/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0117 (owner 25.12): the vulnerable supports - Cleric, Bishop, Cardinal, Prophet, Hierophant, Elven Oracle, Elven Elder, Eva's Saint,
 * Shillien Oracle, Shillien Elder, Shillien Saint. Alone and losing, such a bot does not fight (user 25.12): it roots every monster on
 * it, steps away from the rooted ones, waits for the end of the combat stance, leaves the game and comes back - and only then decides
 * whether it goes on with what it did or reads its scroll. Nothing to root with - it runs away from the monster's spawn (a monster gives
 * up life.ini MobChaseRange from it) past the aggressive monsters. 90 s of all that - it leaves the game anyway. In a party it kites and
 * waits for its fighters, and raises one when all of them are down.
 * Body file (CLAUDE.md 2.3): core calls allowed - World, the geodata, a monster's spawn and aggro, skills.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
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
 * monsters on it - {@link #step}, one tick of the leaving ({@link Flight}): a monster on it that is not held - a stopping skill that
 * lands with {@value #STOP_LAND} %+ (root first; never sleep), again as soon as it is ready, up to {@value #STOP_TRIES} casts at one
 * monster; no such skill now - it runs
 * ({@link #runPoint}); all of them held - it goes {@value #AWAY} away from them; there it stands until the core ends its combat stance
 * and nothing hurt it for {@value #CALM_MS} ms; then it leaves the game (AiBot.relog). {@value #RELOG_AFTER_MS} ms since the start - it
 * leaves the game at once.</li>
 * <li><b>Back in the game</b> ({@link #afterRelog}): half of its HP, no aggressive monster within {@value #LOOK_AROUND}, its goal not
 * where it was beaten - it goes on with what it did; else a Scroll of Escape / /unstuck.</li>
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
	/**
	 * The least expected chance in % a stopping skill is cast with (AiTacticsOdds.landChance). The server caps every debuff at 25 % (Player.ini
	 * MaxAbnormalStateSuccessRate, the Interlude default of Mobius): with the former 50 no root was ever cast (run of 25.12: 150 refusals, 0 casts).
	 */
	static final double STOP_LAND = 15;
	/** User 25.12 ("the cap stays 25 %, let it try the root several times"): casts at one monster in one leaving, it runs between them. */
	static final int STOP_TRIES = 5;
	/** User 25.12 ("they put the sleep on for 10 s"): a skill cast longer than this (ms, before the casting speed) stops nobody. */
	static final int STOP_CAST_MS = 3000;
	/** A stopping skill that did not begin (the core refused the cast) is not tried on that monster for this long. */
	static final long RETRY_MS = 3000;
	/** Owner 25.12 "within 1-2 minutes": this long since the start of the leaving - the bot leaves the game whatever is on it. */
	static final long RELOG_AFTER_MS = 90_000;
	/** User 25.12 "root, step away": this far from every held monster (farther when its aggro range is wider). */
	static final int AWAY = 900;
	/** User 25.12 "15 s since the last damage taken, poison too, or dealt": the core's stance does not count poison - the bot does. */
	static final long CALM_MS = 15_000;
	/** Back in the game: aggressive monsters are looked for this far around. */
	static final int LOOK_AROUND = 1200;
	/** Back in the game it goes on with this share of its HP. */
	static final double GO_ON_HP = 0.5;
	/** A goal this close to where the bot was beaten is the same place. */
	static final int SAME_PLACE = 1500;
	/** The places it was beaten at are remembered this long: beaten there again - it does not go on past the same monsters. */
	static final long PLACE_MS = 10 * 60_000L;
	/** The walk the bot was on before the fight still counts as its goal this long after its last step. */
	static final long WALK_MS = 120_000;
	/** "FRAIL no stop" is repeated in the log this often while the reason is the same. */
	private static final long WHY_LOG_MS = 10_000;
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
	/** The lists of kb\class_combat.json that stop a monster, in the order they are tried (user 25.12: root first, no sleep). */
	static final List<String> STOPS = List.of("root", "paralyze", "stun", "fear");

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

	/** A vulnerable support out of a party, or in one with no fighter near ({@link #abandoned}, ADR-0133). */
	static boolean alone(Player p)
	{
		return is(p) && (!p.isInParty() || abandoned(p));
	}

	/**
	 * ADR-0133 (user 26.12: Halren, a Bishop, ran from two orcs for three minutes and waited for fighters 200 000 away): a vulnerable
	 * support in a party that has no fighter within {@value #FIGHTER_NEAR}, a live or a dead one - nobody comes to help, nobody is to be
	 * raised. The relog takes the bot out of its party, so never in a party with a living player, a raid, a siege, the Festival, a dungeon
	 * of the Seven Signs.
	 */
	static boolean abandoned(Player p)
	{
		if (!is(p) || !p.isInParty() || !fighters(p, false).isEmpty() || p.isIn7sDungeon() || AiHunt.withLivingPlayer(p))
		{
			return false;
		}
		final AiBot bot = AiBotManager.getInstance().getBot(p.getName());
		return (bot != null) && !AiRaid.busy(bot) && !AiSiege.busy(bot) && !AiFestival.busy(bot);
	}

	/** Out of a party, or a vulnerable support {@link #abandoned} by it: it saves itself. */
	static boolean onItsOwn(Player p)
	{
		return !p.isInParty() || abandoned(p);
	}

	/** Pure (user 26.12: "leave at once"): a support abandoned by its party does not wait for its HP to fall; a red name - as before. */
	static boolean leavesAtOnce(boolean abandoned, int attackers, int karma)
	{
		return abandoned && (attackers > 0) && (karma <= 0);
	}

	/** Pure: a vulnerable support alone leaves the fight now. */
	static boolean losing(int attackers, double hp)
	{
		return (attackers > 0) && ((hp < PANIC_HP) || ((attackers >= PACK) && (hp < PANIC_HP_PACK)));
	}

	/** What the bot does this tick. */
	enum Move
	{
		/** A stopping skill is being cast. */
		ROOT,
		/** A monster is free and nothing stops it now. */
		RUN,
		/** Every monster on it is held - it goes away from them. */
		AWAY,
		/** Far from them - it stands until it is out of combat. */
		WAIT,
		/** It leaves the game and comes back. */
		RELOG
	}

	/**
	 * Pure: the order of the leaving. A cast is not cut by the time limit; a free monster comes before everything else.
	 * @param casting a cast is going on (the stopping skill begun this tick too)
	 * @param free how many of those on the bot are not held
	 * @param far every held one is {@link #awayFrom} away
	 * @param calm out of combat, see calm()
	 * @param ms since the start of the leaving
	 */
	static Move decide(boolean casting, int free, boolean far, boolean calm, long ms)
	{
		if (casting)
		{
			return Move.ROOT;
		}
		if (ms >= RELOG_AFTER_MS)
		{
			return Move.RELOG;
		}
		return free > 0 ? Move.RUN : !far ? Move.AWAY : calm ? Move.RELOG : Move.WAIT;
	}

	/** Pure: how far from a held monster the bot goes. */
	static int awayFrom(int aggroRange)
	{
		return Math.max(AWAY, aggroRange + AGGRO_MARGIN);
	}

	/** Pure: out of combat - the core has ended the stance (AttackStanceTaskManager, 15 s after the last hit) and nothing took its HP, poison too. */
	static boolean calm(boolean inCombat, long sinceHurt)
	{
		return !inCombat && (sinceHurt >= CALM_MS);
	}

	/**
	 * Pure: why a stopping skill the bot knows is not cast at a monster now, {@code null} - it is. The tries are counted by the leaving
	 * ({@link Flight#spent}), not by AiTacticsOdds (1-3 a fight).
	 */
	static String refusal(double chance, boolean mana, boolean cooldown, boolean on, boolean near, boolean sees)
	{
		return chance < STOP_LAND ? "chance " + (int) chance + "%" : !mana ? "mana" : cooldown ? "cooldown" : on ? "on it already" : !near ? "too far" : !sees ? "does not see it" : null;
	}

	/** Pure: a skill of this cast time (ms) stops a monster in time. */
	static boolean quick(int hitTime)
	{
		return hitTime <= STOP_CAST_MS;
	}

	/** One leaving of a fight: from the first tick to the look around after the relog. */
	static final class Flight
	{
		/** From where it was beaten to what the bot was going to ({@link #goalDistance}), -1 - not known. */
		final double goal;
		/** Beaten at the same place within {@value #PLACE_MS} ms. */
		final boolean again;
		/** ADR-0133: it was in a party when it left the game - the party is lost, the bot hunts by itself after the relog. */
		volatile boolean party;
		/** It left the game out of combat, not by the time limit. */
		volatile boolean calm;
		private Move _last;
		private String _why = "";
		private long _whyAt;
		private double _hp = Double.MAX_VALUE;
		private long _hurtAt;
		/** The stopping skill ordered last: the monster and the skill, 0 - none / its outcome is seen. */
		private int _castAt;
		private int _castSkill;
		/** Monster id - no stopping skill at it before. */
		private final Map<Integer, Long> _notBefore = new HashMap<>();
		/** Monster id - the stopping casts at it. */
		private final Map<Integer, Integer> _tries = new HashMap<>();

		Flight(double goal, boolean again)
		{
			this.goal = goal;
			this.again = again;
		}

		/** Pure: the HP of this tick. @return ms since the bot lost HP last (since the first tick, when it lost none) */
		long hurt(double hp, long now)
		{
			if (hp < _hp)
			{
				_hurtAt = now; // The first tick too.
			}
			_hp = hp;
			return now - _hurtAt;
		}

		/** Pure: a stopping cast at the monster ({@code 1}), or the one ordered never began ({@code -1}). @return the casts at it */
		int tried(int mob, int by)
		{
			return _tries.merge(mob, by, Integer::sum);
		}

		/** Pure: {@value #STOP_TRIES} casts at this monster - the bot only runs from it. */
		boolean spent(int mob)
		{
			return _tries.getOrDefault(mob, 0) >= STOP_TRIES;
		}

		/** @return {@code true} if the step is another one than in the tick before */
		boolean changed(Move move)
		{
			final boolean other = move != _last;
			_last = move;
			return other;
		}

		/** @return {@code true} if "no stop" is to be written: another reason, or the same one {@value #WHY_LOG_MS} ms later */
		boolean tells(String why, long now)
		{
			if (why.equals(_why) && ((now - _whyAt) < WHY_LOG_MS))
			{
				return false;
			}
			_why = why;
			_whyAt = now;
			return true;
		}
	}

	/**
	 * One tick of a vulnerable support alone that leaves the monsters on it (AiHunt.leaveFight). The stopping skill found is cast here.
	 * @param on the monsters on it (may be empty: they gave up)
	 * @param ranMs since the start
	 */
	static Move step(AiBot bot, Player me, Flight f, List<Monster> on, long ranMs)
	{
		final long now = System.currentTimeMillis();
		final long sinceHurt = f.hurt(me.getCurrentHp(), now);
		final List<Free> free = new ArrayList<>();
		boolean far = true;
		double nearest = Double.MAX_VALUE;
		for (Monster m : on)
		{
			final double d = me.calculateDistance2D(m);
			nearest = Math.min(nearest, d);
			if (!AiTactics.held(m))
			{
				free.add(new Free(m, d));
			}
			else if (d < awayFrom(m.isAggressive() ? m.getAggroRange() : 0))
			{
				far = false;
			}
		}
		boolean casting = me.isCastingNow();
		if (!casting && (f._castSkill > 0))
		{
			final Skill s = me.getKnownSkill(f._castSkill);
			f._castSkill = 0;
			if ((s != null) && !me.isSkillDisabled(s))
			{
				f.tried(f._castAt, -1);
				f._notBefore.put(f._castAt, now + RETRY_MS); // No reuse: the cast ordered in the tick before never began - runs meanwhile.
			}
		}
		if (!casting && !free.isEmpty() && (ranMs < RELOG_AFTER_MS))
		{
			free.sort(Comparator.comparingDouble(Free::distance)); // Measured once: the monsters move while the list is sorted.
			casting = stopOne(bot, me, f, free, on.size(), now);
		}
		final Move move = decide(casting, free.size() + foes(me).size(), far, calm(me.isInCombat(), sinceHurt), ranMs);
		if (f.changed(move))
		{
			switch (move)
			{
				case AWAY -> log(bot, "FRAIL steps away: " + on.size() + " monster(s) held, the nearest " + (int) nearest + " away");
				case WAIT -> log(bot, "FRAIL stands off at " + AiBot.pos(me) + ": " + (on.isEmpty() ? "nobody on it" : on.size() + " monster(s) held, the nearest " + (int) nearest + " away") + " - waits for the end of the combat stance");
				case RELOG ->
				{
					f.calm = ranMs < RELOG_AFTER_MS;
					log(bot, f.calm ? "FRAIL out of combat " + (ranMs / 1000) + " s after the start" : "FRAIL time is out: " + free.size() + " monster(s) free, " + (on.size() - free.size()) + " held after " + (ranMs / 1000) + " s");
				}
				default ->
				{
				}
			}
		}
		return move;
	}

	/** A monster on the bot that is not held, and how far it is. */
	private record Free(Monster mob, double distance)
	{
	}

	private static void log(AiBot bot, String message)
	{
		AiDebugLog.log(bot.getName(), "HUNT", message);
	}

	/** Casts a stopping skill at the nearest free monster it may be cast at. @return {@code true} if the cast began */
	private static boolean stopOne(AiBot bot, Player me, Flight f, List<Free> free, int on, long now)
	{
		if (!AiAct.canUseItems(me))
		{
			return false; // Stunned, asleep, paralyzed.
		}
		String why = null;
		for (Free x : free)
		{
			final Monster m = x.mob();
			final Stop stop = f.spent(m.getObjectId()) ? new Stop(null, 0, STOP_TRIES + " tries spent") : f._notBefore.getOrDefault(m.getObjectId(), 0L) > now ? new Stop(null, 0, "the cast did not begin") : stop(bot, me, m, x.distance());
			if (stop.skill() == null)
			{
				why = why == null ? stop.why() : why; // The nearest one's.
				continue;
			}
			final Skill s = stop.skill();
			me.setTarget(m);
			if (!me.useMagic(s, false, false))
			{
				f._notBefore.put(m.getObjectId(), now + RETRY_MS);
				why = why == null ? "the cast did not begin" : why;
				continue;
			}
			f._castAt = m.getObjectId();
			f._castSkill = s.getId();
			log(bot, "FRAIL root " + s.getName() + " on " + m.getName() + " (" + (int) stop.chance() + "%, try " + f.tried(m.getObjectId(), 1) + " of " + STOP_TRIES + "), " + free.size() + " of " + on + " monster(s) free");
			return true;
		}
		if ((why != null) && f.tells(why, now))
		{
			log(bot, "FRAIL no stop: " + why + " (" + free.get(0).mob().getName() + " Lv" + free.get(0).mob().getLevel() + " " + (int) free.get(0).distance() + " away, MP " + (int) me.getCurrentMp() + ")");
		}
		return false;
	}

	/** A stopping skill and its chance in %, or no skill and why. */
	private record Stop(Skill skill, double chance, String why)
	{
	}

	/** The skill that stops this monster now with {@value #STOP_LAND} %+ ({@link #STOPS}), or the reason of the first one the bot knows. */
	private static Stop stop(AiBot bot, Player me, Monster target, double distance)
	{
		final AiTactics.Profile pr = AiTactics.profile(me);
		String why = null;
		for (String list : STOPS)
		{
			for (int id : pr.list(list))
			{
				final Skill s = me.getKnownSkill(id);
				if ((s == null) || !s.isActive() || !quick(s.getHitTime()) || AiTacticsOdds.sleepKind(s))
				{
					continue;
				}
				final double chance = AiTacticsOdds.landChance(me, target, s);
				final boolean near = (s.getCastRange() <= 0) || (distance <= s.getCastRange()); // Farther - the core would walk the bot to the monster.
				String no = refusal(chance, me.getCurrentMp() >= (s.getMpConsume() + s.getMpInitialConsume()), me.isSkillDisabled(s), AiTactics.has(target, s), near, AiTacticsPos.sees(me.getX(), me.getY(), me.getZ(), target, me.getInstanceId()));
				if ((no == null) && ((AiTactics.ready(me, pr, id) == null) || !AiTacticsOdds.allowed(bot, me, target, s, false) || !s.checkCondition(me, target, false)))
				{
					no = "not on this monster";
				}
				if (no == null)
				{
					return new Stop(s, chance, null);
				}
				why = why == null ? s.getName() + " " + no : why;
			}
		}
		return new Stop(null, 0, why == null ? "no skill" : why);
	}

	// ---------------------------------------------------------------- back in the game

	/**
	 * Pure: from where the bot was beaten to what it was going to - the walk it was on, when that led away from there; else the nearest
	 * spot of its hunting zone; -1 - neither is known.
	 * @param walk {x, y} of the walk, {@code null} - none
	 * @param spots the spots of the hunting zone, {@code null} - no zone
	 */
	static double goalDistance(int x, int y, int[] walk, int[][] spots)
	{
		if ((walk != null) && (Math.hypot(walk[0] - x, walk[1] - y) > SAME_PLACE))
		{
			return Math.hypot(walk[0] - x, walk[1] - y);
		}
		double best = -1;
		if (spots != null)
		{
			for (int[] s : spots)
			{
				final double d = Math.hypot(s[0] - x, s[1] - y);
				best = (best < 0) || (d < best) ? d : best;
			}
		}
		return best;
	}

	/** Pure: one of the places {x, y, time} is within {@value #SAME_PLACE} of the point and not older than {@value #PLACE_MS} ms. */
	static boolean beatenHere(Iterable<long[]> places, int x, int y, long now)
	{
		for (long[] p : places)
		{
			if (((now - p[2]) < PLACE_MS) && (Math.hypot(p[0] - x, p[1] - y) <= SAME_PLACE))
			{
				return true;
			}
		}
		return false;
	}

	/** A leaving that begins here and now; the place is remembered ({@code places}: the last five). */
	static Flight begin(Player me, int[] walk, AiData.Zone zone, Deque<long[]> places)
	{
		final long now = System.currentTimeMillis();
		final int x = me.getX();
		final int y = me.getY();
		synchronized (places)
		{
			final Flight f = new Flight(goalDistance(x, y, walk, zone == null ? null : zone.spots()), beatenHere(places, x, y, now));
			places.addLast(new long[]
			{
				x,
				y,
				now
			});
			while (places.size() > 5)
			{
				places.pollFirst();
			}
			return f;
		}
	}

	/**
	 * Pure (user 25.12: "not at once to town - maybe it is enough to go on where it was going, maybe the scroll is right"): what the bot
	 * back from the relog does.
	 * @param hp its share of HP
	 * @param aggressive aggressive monsters within {@value #LOOK_AROUND}
	 * @param goal {@link Flight#goal}
	 * @param again {@link Flight#again}
	 * @return {@code null} - goes on with what it did; else why it reads a Scroll of Escape / /unstuck
	 */
	static String afterRelog(double hp, int aggressive, double goal, boolean again)
	{
		if (hp < GO_ON_HP)
		{
			return "HP " + (int) (hp * 100) + "%";
		}
		if (aggressive > 0)
		{
			return aggressive + " aggressive monster(s) near";
		}
		if (again)
		{
			return "beaten here twice in " + (PLACE_MS / 60_000) + " min";
		}
		return goal < 0 ? "its goal is not known" : goal <= SAME_PLACE ? "its goal is " + (int) goal + " from where it was beaten" : null;
	}

	/** The aggressive monsters within {@value #LOOK_AROUND} of the bot. */
	static int aggressiveNear(Player me)
	{
		return World.getVisibleObjectsInRange(me, Monster.class, LOOK_AROUND, m -> !m.isAlikeDead() && m.isAggressive() && (m.getAggroRange() > 0)).size();
	}

	/** The monsters on the bot within {@value #LOOK} (a running support looks farther back than AiHunt.CHASE_RANGE). */
	static List<Monster> chasers(Player me)
	{
		return World.getVisibleObjectsInRange(me, Monster.class, LOOK, m -> AiBot.onMe(m, me));
	}

	/**
	 * The players who fight the bot (flagged, red or a war enemy, not of its own side). The leaving is not broken by a
	 * hit (user 25.12), so it runs from them - it does not stand off waiting for the stance under their blows.
	 */
	private static List<Player> foes(Player me)
	{
		return World.getVisibleObjectsInRange(me, Player.class, AWAY, p -> (p != me) && ((p.getPvpFlag() > 0) || (p.getKarma() > 0) || AiClanCore.warFoes(me, p)) && AiBot.onMe(p, me) && !AiCombat.own(me, p));
	}

	/**
	 * The next leg of the run: one of {@value #DIRECTIONS} directions, a straight walk by the geodata (the walls of the map editor too),
	 * not towards the edge of the world - the one that takes the bot farthest from the spawns of the monsters on it and from them, and
	 * not through the circle of an aggressive monster ({@link #choose}). A leg that crosses no such circle and leads away is taken first,
	 * the long or the short one (user 25.12: "they run and gather a train"); none - the least bad.
	 * @return {x, y, z}, or {@code null} - no straight way anywhere
	 */
	static int[] runPoint(Player me)
	{
		final List<Creature> on = new ArrayList<>(chasers(me));
		on.addAll(foes(me));
		final double[][] spawns = new double[on.size()][];
		final double[][] mobs = new double[on.size()][];
		for (int i = 0; i < on.size(); i++)
		{
			final Creature m = on.get(i);
			final Spawn spawn = m instanceof Monster mob ? mob.getSpawn() : null;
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
		int[] worse = null;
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
			if (best < 0)
			{
				continue;
			}
			final int[] point =
			{
				(int) cand[best][0],
				(int) cand[best][1],
				zs[best]
			};
			if ((crossed(x0, y0, point[0], point[1], aggro) == 0) && (score(x0, y0, cand[best], spawns, mobs, aggro) > 0))
			{
				return point;
			}
			worse = worse == null ? point : worse;
		}
		return worse;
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
		int best = -1;
		double bestScore = 0;
		for (int i = 0; i < cand.length; i++)
		{
			if (!ok[i])
			{
				continue;
			}
			final double score = score(x, y, cand[i], spawns, mobs, aggro);
			if ((best < 0) || (score > bestScore))
			{
				best = i;
				bestScore = score;
			}
		}
		return best;
	}

	/** Pure: what a leg to the point is worth ({@link #choose}). */
	static double score(double x, double y, double[] to, double[][] spawns, double[][] mobs, double[][] aggro)
	{
		return (nearest(to[0], to[1], spawns) - nearest(x, y, spawns)) + (0.5 * (nearest(to[0], to[1], mobs) - nearest(x, y, mobs))) - (AGGRO_COST * crossed(x, y, to[0], to[1], aggro));
	}

	/** Pure: how many circles {x, y, radius} the leg crosses. */
	static int crossed(double x, double y, double toX, double toY, double[][] circles)
	{
		int n = 0;
		for (double[] c : circles)
		{
			if (toSegment(c[0], c[1], x, y, toX, toY) < c[2])
			{
				n++;
			}
		}
		return n;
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
		return fightersDown(fighters(me, true));
	}

	/** The fighters of the party within {@value #FIGHTER_NEAR} ({@code farDead} - the dead ones wherever they lie too): {@code true} - a dead one. */
	private static List<Boolean> fighters(Player me, boolean farDead)
	{
		final List<Boolean> dead = new ArrayList<>();
		final Party party = me.getParty();
		if (party == null)
		{
			return dead;
		}
		for (Player p : party.getMembers())
		{
			if ((p != me) && !is(p) && ((farDead && p.isDead()) || (me.calculateDistance2D(p) <= FIGHTER_NEAR)))
			{
				dead.add(p.isDead());
			}
		}
		return dead;
	}

	/** Pure: the fighters of the party near the bot - {@code true} dead; at least one, and every one dead. */
	static boolean fightersDown(List<Boolean> dead)
	{
		return !dead.isEmpty() && !dead.contains(Boolean.FALSE);
	}
}
