/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0101 (owner quiz 23.12: "the healers of the guards first, then the most dangerous by damage - a mage or a guard; when the guards
 * respawn, turn from the raid boss to them at once, almost in the same second"; "standing with a target and no hit is fixed in any case"):
 * the order of a raid boss's guards for the damage dealers, the raid curse of a guard far below the member, the respawn watch and the
 * "target held, no hit" rule. Body (core reading only: templates, skills, the boss's minion list, getters; one ThreadPool task). Only AiRaid
 * calls it (firstTarget, the fight's watch); the respawn pulse answers AiRaid.guardsUp.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.NpcConfig;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.npc.AISkillScope;
import org.l2jmobius.gameserver.entity.actor.holders.npc.MinionHolder;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.mechanics.effects.AbstractEffect;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.skill.EffectScope;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;

/**
 * The guards of a raid boss, by their templates (cached by npc id - a template never changes):
 * <ol>
 * <li>{@link Kind#HEALER} - a heal of another (the template's HEAL list, or a Heal / HealPercent / HealOverTime skill not on itself only:
 * Pastu's Silhouette heals by Chant of Life, a heal over time the core puts in no HEAL list);</li>
 * <li>{@link Kind#CASTER} - a magic attack skill (MAGICAL_ATTACK, HP_DRAIN, DEATH_LINK) or a ranged attack (bow mobs);</li>
 * <li>{@link Kind#GUARD} - the rest.</li>
 * </ol>
 * The order for a damage dealer ({@link #order}): the healers first, then by the danger of the damage (a caster and a guard compared on one
 * scale, {@link #danger}), the weakest of equals first. A guard 9+ levels below the member is not his: the core petrifies him at the first
 * hit (the raid curse, Creature.java: "more than 8 levels lower"; run 22.12 - the 42s stood petrified at Pastu's 33 Shadows for 25 minutes).
 */
final class AiRaidGuards
{
	private static final Logger LOGGER = Logger.getLogger(AiRaidGuards.class.getName());

	enum Kind
	{
		HEALER,
		CASTER,
		GUARD
	}

	/** What a template is in a fight: its kind and the danger of its damage (per second, against a defence of 1). */
	record Look(Kind kind, double danger)
	{
	}

	/** One guard for the order: {@code ref} is what the caller gets back; {@code curses} - this member would be petrified hitting it. */
	record Guard<T>(T ref, Kind kind, double danger, double hp, boolean curses)
	{
	}

	/** An attack farther than this is ranged (a melee mob's range is 40; the core's own split of skills is 150, NpcData). */
	static final int RANGED = 150;
	/** The core's physical damage factor (70 * P.Atk / P.Def per hit) and its hits per second (P.Atk.Spd / 500). */
	static final double PHYS_FACTOR = 70;
	static final double PHYS_SPEED = 500;
	/** The core's magic damage factor (91 * power * sqrt(M.Atk) / M.Def per cast); the cast time scales by 333 / M.Atk.Spd. */
	static final double MAGIC_FACTOR = 91;
	static final double CAST_SPEED = 333;
	/** No cast is counted shorter than this (s): a skill without a hit time is not "infinitely fast". */
	static final double MIN_CAST_S = 0.5;
	/** The heal effects by name: HealOverTime has no EffectType in the core, so the names decide (as AiCombat.hasEffect). */
	static final Set<String> HEAL_EFFECTS = Set.of("Heal", "HealPercent", "HealOverTime");
	/** A minion of the list farther than this from its boss is not counted. */
	static final int GUARD_RANGE = 2000;

	/** "Target held, no hit" this long (ms, three looks of the 3 s tick) - the fight starts afresh. */
	static final long STUCK_MS = 6_000;
	/** One fresh start per bot at most this often (ms): a caster waiting for its cooldowns is not jerked every tick. */
	static final long REDO_GAP_MS = 20_000;
	/** One switch from a guard to another guard per bot at most this often (ms); from the boss and off a cursing guard - at once. */
	static final long SWITCH_GAP_MS = 6_000;
	/** The respawn pulse (ms) - the bot's fast tick (AiBot PUMP_PERIOD_MS); only the boss's minion list is read. */
	static final long PULSE_MS = 600;
	/** A raid fight not looked at for this long (ms) is out of the watch. */
	static final long WATCH_IDLE_MS = 15_000;

	private static final Map<Integer, Look> LOOKS = new ConcurrentHashMap<>();
	/** Bot name (lower case) -> {no hit since, last fresh start, last switch}. */
	private static final Map<String, long[]> STUCK = new ConcurrentHashMap<>();
	private static final Map<AiRaid.Raid, Watch> WATCH = new ConcurrentHashMap<>();
	private static volatile boolean _pulsing;

	private static final class Watch
	{
		volatile Npc boss;
		volatile long seen;
		/** The alive minions at the last pulse (the pulse thread only); {@code null} - not looked at yet. */
		Set<Integer> alive;
	}

	private AiRaidGuards()
	{
	}

	// ---------------------------------------------------------------- the pure rules (harness)

	/** The kind of a template by what it can do. */
	static Kind kind(boolean healsOthers, boolean magicAttack, boolean ranged)
	{
		if (healsOthers)
		{
			return Kind.HEALER;
		}
		return magicAttack || ranged ? Kind.CASTER : Kind.GUARD;
	}

	/** A heal skill of another: a heal effect, the target not the caster itself only. */
	static boolean healsOthers(String effectName, boolean selfOnly)
	{
		return !selfOnly && HEAL_EFFECTS.contains(effectName);
	}

	/** The physical damage per second (the core's 70 * P.Atk per hit, P.Atk.Spd / 500 hits a second). */
	static double physical(int pAtk, int pAtkSpd)
	{
		return PHYS_FACTOR * Math.max(0, pAtk) * (Math.max(0, pAtkSpd) / PHYS_SPEED);
	}

	/** The magic damage per second of one attack skill (91 * power * sqrt(M.Atk) a cast, the cast or the reuse - the longer). */
	static double magical(double power, int mAtk, int hitTimeMs, int reuseMs, int mAtkSpd)
	{
		final double cast = (hitTimeMs * CAST_SPEED) / Math.max(1, mAtkSpd);
		final double seconds = Math.max(MIN_CAST_S, Math.max(cast, reuseMs) / 1000.0);
		return (MAGIC_FACTOR * Math.max(0, power) * Math.sqrt(Math.max(0, mAtk))) / seconds;
	}

	/** The danger of a template: the stronger of its blows and its best magic attack. */
	static double danger(double physical, double bestMagical)
	{
		return Math.max(physical, bestMagical);
	}

	/** The core's raid curse by levels: the attacker more than {@link AiRaid#CURSE_GAP} levels above the raid monster. */
	static boolean curses(int memberLevel, int npcLevel)
	{
		return memberLevel > (npcLevel + AiRaid.CURSE_GAP);
	}

	/**
	 * ADR-0118 (run 25.12: 4 raids of 9 - a tank and the mages petrified by the guards, two healers silent for the whole fight): the level the
	 * raid curse is counted from is the lowest of the boss and its guards - a heal beside a guard 9 levels below is cursed too (Creature.java).
	 */
	static int curseLevel(int bossLevel, Collection<Integer> guardLevels)
	{
		int low = bossLevel;
		for (int l : guardLevels)
		{
			low = Math.min(low, l);
		}
		return low;
	}

	/** The order of the guards for one damage dealer: healers, then the danger (higher first), then the HP (lower first); cursing ones out. */
	static <T> List<T> order(Collection<Guard<T>> guards)
	{
		final List<Guard<T>> list = new ArrayList<>();
		for (Guard<T> g : guards)
		{
			if (!g.curses())
			{
				list.add(g);
			}
		}
		list.sort(Comparator.<Guard<T>> comparingInt(g -> g.kind() == Kind.HEALER ? 0 : 1).thenComparing(Comparator.<Guard<T>> comparingDouble(Guard::danger).reversed()).thenComparingDouble(Guard::hp));
		final List<T> refs = new ArrayList<>(list.size());
		for (Guard<T> g : list)
		{
			refs.add(g.ref());
		}
		return refs;
	}

	/** The guards alive now that were not alive at the last look (a respawn); nothing before the first look. */
	static Set<Integer> fresh(Set<Integer> before, Set<Integer> now)
	{
		final Set<Integer> out = new HashSet<>();
		if (before == null)
		{
			return out;
		}
		for (Integer id : now)
		{
			if (!before.contains(id))
			{
				out.add(id);
			}
		}
		return out;
	}

	/** One look at a fighting member: no hit now - idle intention, no cast, no blow, no step, not held (petrified, stunned, rooted). */
	static boolean noHit(boolean idleIntention, boolean casting, boolean attacking, boolean moving, boolean held)
	{
		return idleIntention && !casting && !attacking && !moving && !held;
	}

	/** Since when the member has had no hit ({@code 0} - it hits). */
	static long since(long since, boolean noHit, long now)
	{
		if (!noHit)
		{
			return 0;
		}
		return since > 0 ? since : now;
	}

	/** A fresh start is due: no hit for {@link #STUCK_MS}, the last fresh start {@link #REDO_GAP_MS} ago. */
	static boolean due(long since, long lastRedo, long now)
	{
		return (since > 0) && ((now - since) >= STUCK_MS) && ((now - lastRedo) >= REDO_GAP_MS);
	}

	/** The fighting member turns to the target of the order now: off the boss (a guard is back) and off a cursing guard at once, else gapped. */
	static boolean switchNow(boolean fromBoss, boolean cursed, long lastSwitch, long now)
	{
		return fromBoss || cursed || ((now - lastSwitch) >= SWITCH_GAP_MS);
	}

	// ---------------------------------------------------------------- the templates

	/** The kind and the danger of a template (cached by npc id). */
	static Look look(NpcTemplate t)
	{
		return LOOKS.computeIfAbsent(t.getId(), id -> lookOf(t));
	}

	private static Look lookOf(NpcTemplate t)
	{
		boolean heals = !t.getAISkills(AISkillScope.HEAL).isEmpty();
		boolean magic = false;
		double bestMagic = 0;
		for (Skill s : t.getSkills().values())
		{
			if (s.isPassive())
			{
				continue;
			}
			final boolean self = s.getTargetType() == TargetType.SELF;
			final List<AbstractEffect> effects = s.getEffects(EffectScope.GENERAL);
			if (effects != null)
			{
				for (AbstractEffect e : effects)
				{
					heals |= healsOthers(e.getClass().getSimpleName(), self);
				}
			}
			if (s.hasEffectType(EffectType.MAGICAL_ATTACK, EffectType.HP_DRAIN, EffectType.DEATH_LINK))
			{
				magic = true;
				bestMagic = Math.max(bestMagic, magical(s.getPower(), t.getBaseMAtk(), s.getHitTime(), s.getReuseDelay(), t.getBaseMAtkSpd()));
			}
		}
		final Kind kind = kind(heals, magic, t.getBaseAttackRange() > RANGED);
		return new Look(kind, danger(physical(t.getBasePAtk(), t.getBasePAtkSpd()), bestMagic));
	}

	/** ADR-1007: the boss of this id comes with guards (its template's minion list); an unknown id - no. */
	static boolean hasGuards(int bossId)
	{
		final NpcTemplate t = bossId <= 0 ? null : NpcData.getInstance().getTemplate(bossId);
		return (t != null) && !t.getParameters().getMinionList("Privates").isEmpty();
	}

	/** ADR-1007: the boss of this id hits with magic or from afar ({@link Kind#CASTER} by its template); an unknown id - no. */
	static boolean casts(int bossId)
	{
		final NpcTemplate t = bossId <= 0 ? null : NpcData.getInstance().getTemplate(bossId);
		return (t != null) && (look(t).kind() == Kind.CASTER);
	}

	// ---------------------------------------------------------------- the live guards

	/** This member would be petrified hitting {@code c} (the raid curse of the core; off by the server's DisableRaidCurse). */
	static boolean curses(Player me, Creature c)
	{
		return (c != null) && !NpcConfig.RAID_DISABLE_CURSE && c.isRaid() && c.giveRaidCurse() && curses(me.getLevel(), c.getLevel());
	}

	/** {@link #curseLevel(int, Collection)} of a living boss: the guards by its template - the dead ones respawn during the fight. */
	static int curseLevel(Npc boss)
	{
		final List<Integer> guards = new ArrayList<>();
		if (boss.giveRaidCurse())
		{
			for (MinionHolder h : boss.getTemplate().getParameters().getMinionList("Privates"))
			{
				final NpcTemplate t = NpcData.getInstance().getTemplate(h.getId());
				if (t != null)
				{
					guards.add((int) t.getLevel());
				}
			}
		}
		return curseLevel(boss.getLevel(), guards);
	}

	/** The boss's own minions alive now (its minion list; a boss without one is not given one). */
	static List<Monster> minions(Npc boss)
	{
		final List<Monster> out = new ArrayList<>();
		if ((boss instanceof Monster master) && master.hasMinions())
		{
			for (Monster m : master.getMinionList().getSpawnedMinions())
			{
				if ((m != null) && m.isSpawned() && !m.isDead() && (m.calculateDistance3D(boss) <= GUARD_RANGE))
				{
					out.add(m);
				}
			}
		}
		return out;
	}

	/** The first guard of the order for this member, {@code null} - none he may hit. */
	static Monster pick(Player me, Collection<Monster> guards)
	{
		final List<Guard<Monster>> list = new ArrayList<>(guards.size());
		for (Monster m : guards)
		{
			final Look l = look(m.getTemplate());
			list.add(new Guard<>(m, l.kind(), l.danger(), m.getCurrentHp(), curses(me, m)));
		}
		final List<Monster> ordered = order(list);
		return ordered.isEmpty() ? null : ordered.get(0);
	}

	// ---------------------------------------------------------------- the fight's watch (AiRaid.inFight)

	/**
	 * A fighting damage dealer of the raid is turned to {@code target} now (AiRaid.keepTarget asks when its target differs).
	 * @param fromBoss it hits the boss itself now
	 * @param cursed its current guard would petrify it
	 */
	static boolean turn(String bot, boolean fromBoss, boolean cursed, long now)
	{
		final long[] s = STUCK.computeIfAbsent(bot.toLowerCase(Locale.ROOT), k -> new long[3]);
		synchronized (s) // Review 23.12: the respawn pulse (a pool thread) and the bot's tick both turn it.
		{
			if (!switchNow(fromBoss, cursed, s[2], now))
			{
				return false;
			}
			s[0] = 0;
			s[2] = now;
			return true;
		}
	}

	/** One look at a fighting member with the right target: {@code true} - "target held, no hit" long enough, start the fight afresh. */
	static boolean stuck(String bot, Player me, long now)
	{
		final Intention intention = me.getAI().getIntention();
		final boolean sample = noHit((intention == Intention.IDLE) || (intention == Intention.ACTIVE), me.isCastingNow(), me.isAttackingNow(), me.isMoving(), me.isMovementDisabled());
		final long[] s = STUCK.computeIfAbsent(bot.toLowerCase(Locale.ROOT), k -> new long[3]);
		synchronized (s)
		{
			s[0] = since(s[0], sample, now);
			if (!due(s[0], s[1], now))
			{
				return false;
			}
			s[0] = 0;
			s[1] = now;
			return true;
		}
	}

	// ---------------------------------------------------------------- the respawn pulse

	/** The raid fights at {@code boss} (AiRaid.firstTarget): a guard back alive turns the damage dealers off the boss within one pulse. */
	static void watch(AiRaid.Raid r, Npc boss)
	{
		final Watch w = WATCH.computeIfAbsent(r, k -> new Watch());
		w.boss = boss;
		w.seen = System.currentTimeMillis();
		if (!_pulsing)
		{
			startPulse();
		}
	}

	private static synchronized void startPulse()
	{
		if (_pulsing)
		{
			return;
		}
		_pulsing = true;
		ThreadPool.scheduleAtFixedRate(AiRaidGuards::pulse, PULSE_MS, PULSE_MS);
	}

	private static void pulse()
	{
		if (WATCH.isEmpty())
		{
			return;
		}
		final long now = System.currentTimeMillis();
		for (Map.Entry<AiRaid.Raid, Watch> e : WATCH.entrySet())
		{
			try
			{
				final Watch w = e.getValue();
				final Npc boss = w.boss;
				if ((boss == null) || boss.isDead() || !boss.isSpawned() || ((now - w.seen) > WATCH_IDLE_MS))
				{
					WATCH.remove(e.getKey(), w);
					continue;
				}
				final Set<Integer> alive = new HashSet<>();
				for (Monster m : minions(boss))
				{
					alive.add(m.getObjectId());
				}
				final Set<Integer> back = fresh(w.alive, alive);
				w.alive = alive;
				if (!back.isEmpty())
				{
					AiRaid.guardsUp(e.getKey(), boss);
				}
			}
			catch (Exception ex)
			{
				LOGGER.warning("AiRaidGuards: the respawn pulse failed: " + ex);
			}
		}
	}
}
