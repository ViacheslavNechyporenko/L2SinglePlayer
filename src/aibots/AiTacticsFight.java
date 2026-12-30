/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11 (user 18-19.11 quiz): combat v2 - the fight tick (positioning, the skill by the role, the party's focus) and the hunting tick.
 * Body file (CLAUDE.md 2.3): core calls allowed - skills, movement (geodata), servitors. Profiles and helpers - AiTactics.
 */
package org.l2jmobius.gameserver.aibots;

import static org.l2jmobius.gameserver.aibots.AiTactics.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.entity.actor.enums.creature.Position;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;

/**
 * Combat v2, the fight (ARCHITECTURE 18zf): {@link #fight} for AiCombat's fight tick, {@link #focus} (party focus, peel for the healer),
 * {@link #pveTick} for AiReflex while the autoplay hunts.
 */
final class AiTacticsFight
{
	/** Party (leader object id) -> {target object id, until}. */
	private static final Map<Integer, long[]> FOCUS = new ConcurrentHashMap<>();

	private AiTacticsFight()
	{
	}

	/**
	 * One decision of a fight with {@code enemy} (player or monster). Core 19.11c (user 19.11 quiz, the guides): every skill passes the
	 * core's landing / hit odds and the tries of the fight (AiTacticsOdds); a sleeping player is not hit; the class's save first; the
	 * party's focus; retreat by the odds and the character; healers / buffers by AiTacticsSupport (the Overlord dives); ranged ones keep
	 * the distance by reach and speed (AiTacticsKite); melee close in, wait behind cover from a kiter; the guide's openers by the enemy's
	 * kind (AiTacticsPlan), then the role's skills. {@code ok0} is AiCombat's check (refusals, own reuse gaps, conditions).
	 */
	static Step fight(AiBot bot, Player me, Creature enemy, Predicate<Skill> ok0, boolean group)
	{
		final Profile pr = profile(me);
		final Role role = role(me);
		final RoleInfo ri = info(role);
		final State st = state(bot);
		final long now = System.currentTimeMillis();
		final double d = me.calculateDistance2D(enemy);
		final Predicate<Skill> ok = s -> ((ok0 == null) || ok0.test(s)) && AiTacticsOdds.allowed(bot, me, enemy, s);
		toggles(bot, me, true);
		// 0. The enemy sleeps (Trance / Sleep): nobody hits it (user 19.11) - the next enemy, or debuffs that do no damage, or wait.
		if (AiTacticsOdds.asleep(enemy) && !(enemy instanceof Monster))
		{
			final Creature other = awake(me, enemy, group);
			if (other != null)
			{
				return new Step(Kind.SWITCH, null, other, enemy.getName() + " спит - бьёт " + other.getName());
			}
			if (me.isAttackingNow() && (me.getTarget() == enemy))
			{
				me.abortAttack();
			}
			final Summon pet = me.getSummon();
			if ((pet != null) && !pet.isDead() && (pet.getTarget() == enemy))
			{
				pet.setFollowStatus(true);
			}
			final Skill quiet = quietDebuff(bot, me, pr, enemy, ok, d);
			if (quiet != null)
			{
				return Step.cast(quiet, enemy, "цель спит - дебаф без урона: " + quiet.getName());
			}
			return new Step(Kind.MOVED, null, null, enemy.getName() + " спит - не будит");
		}
		petAttack(bot, me, enemy);
		// 1. The class's own save (Ultimate Defense / Evasion, Celestial Shield, Guts, Lionheart...).
		final Step save = AiTacticsPlan.emergency(bot, me, enemy, ok);
		if (save != null)
		{
			return save;
		}
		// 1b. Core 27.11i (user quiz 27.11, round 9): a destroyer coming - slowed / rooted / put to sleep first, the ranged keep away from him.
		if (enemy instanceof Player ep)
		{
			final Step heavy = destroyerControl(bot, me, ep, ok0, role, ri, st, now);
			if (heavy != null)
			{
				return heavy;
			}
		}
		if (group && (enemy instanceof Player))
		{
			final Creature f = focus(bot, me, enemy);
			if ((f != null) && (f != enemy))
			{
				return new Step(Kind.SWITCH, null, f, "фокус пати: " + f.getName());
			}
		}
		// 2. Losing clearly (the odds, its HP, its character; healers early, the stubborn never) - retreat.
		if ((enemy instanceof Player) && AiTacticsOdds.shouldRetreat(bot, me, enemy))
		{
			return new Step(Kind.RETREAT, null, enemy, "проигрывает (силы " + String.format("%.1f", AiTacticsOdds.ratio(me, enemy)) + ":1, HP " + me.getCurrentHpPercent() + "%) - отступает");
		}
		// 3. Healers and buffers (the Overlord dives into a crowd first).
		final Step dive = AiTacticsSupport.dive(bot, me, enemy, ok, group);
		if (dive != null)
		{
			return dive;
		}
		final Step sup = AiTacticsSupport.support(bot, me, enemy, ok, group);
		if (sup != null)
		{
			return sup;
		}
		// Core 27.11j (user quiz 27.11, round 10: "the Prophet, the Elders do not hit in a siege - buffs, debuffs, heals only"): nothing of
		// that to do now - it keeps its place behind the melee (the party rebuff runs between, AiCombat).
		if (AiSiege.busy(bot) && (enemy instanceof Player) && PURE_SUPPORT.contains(me.getPlayerClass().getId()))
		{
			if (me.getAI().getIntention() == org.l2jmobius.gameserver.ai.Intention.ATTACK)
			{
				me.abortAttack();
				me.getAI().setIntentionActive(); // An old forced attack stops.
			}
			return new Step(Kind.MOVED, null, null, "");
		}
		final boolean meleeEnemy = melee(enemy);
		final boolean coming = AiBot.onMe(enemy, me) || (enemy.getTarget() == me);
		if (ri.kite())
		{
			// 4. In the face: the fast point-blank skill (Aura Flare / Aura Flash) - "hammer it".
			if ((d <= CLOSE_RANGE) && (role != Role.ARCHER))
			{
				final Skill close = first(me, pr, "close", enemy, ok);
				if (close != null)
				{
					return Step.cast(close, enemy, "в упор - " + close.getName());
				}
				final Skill flash = closeAura(me, pr, enemy);
				if ((flash != null) && ok.test(flash))
				{
					return Step.cast(flash, enemy, "в упор - " + flash.getName());
				}
			}
			// 5. A melee one coming: slow / root / stun it (the openers first - Frost Bolt, Slow, Stunning Shot...).
			if (meleeEnemy && coming && (d < 700) && !held(enemy) && ((now - st.controlled.getOrDefault(enemy.getObjectId(), 0L)) > 8000))
			{
				for (String key : new String[]
				{
					"slow",
					"root",
					"stun"
				})
				{
					final Skill c = first(me, pr, key, enemy, ok);
					if ((c != null) && !has(enemy, c) && ((c.getCastRange() <= 0) || (d <= (c.getCastRange() + 100))))
					{
						st.controlled.put(enemy.getObjectId(), now);
						return Step.cast(c, enemy, "держит дистанцию - " + c.getName());
					}
				}
			}
			// 6. Kite by reach and speed (user 19.11): back off after every cast / shot, Dash from a melee one as fast.
			final Step kite = AiTacticsKite.kite(bot, me, role, enemy, ok);
			if (kite != null)
			{
				return kite;
			}
			// 6b. Core 27.11j (user quiz 27.11, round 10: "max range, sight, apart"): a group fight / a siege - the ranged position.
			final Step pos = AiTacticsPos.place(bot, me, role, enemy, group);
			if (pos != null)
			{
				return pos;
			}
			if (meleeEnemy && (d <= ri.near()) && !held(enemy) && (role == Role.NUKER))
			{
				final Skill fear = first(me, pr, "fear", enemy, ok);
				if ((fear != null) && !has(enemy, fear))
				{
					return Step.cast(fear, enemy, "не отойти - " + fear.getName());
				}
			}
			final Step edge = AiTacticsKite.edge(me, role, enemy);
			if (edge != null)
			{
				return edge;
			}
		}
		else
		{
			// Melee: close in - Dash / Sprint, a slow or a stun from range; cover from a kiter; no chase longer than CHASE_MS.
			if (d > 250)
			{
				if (st.chaseTarget != enemy.getObjectId())
				{
					st.chaseTarget = enemy.getObjectId();
					st.chaseSince = now;
				}
				if (((now - st.chaseSince) > 3000) && (enemy instanceof Player))
				{
					final Step cover = AiTacticsKite.cover(bot, me, enemy, d);
					if (cover != null)
					{
						return cover;
					}
				}
				if ((now - st.chaseSince) > CHASE_MS)
				{
					final Creature near = nearestEnemy(me, enemy, group);
					st.chaseSince = now;
					if (near != null)
					{
						return new Step(Kind.SWITCH, null, near, "не догнать - бьёт ближнего: " + near.getName());
					}
					return new Step(Kind.GIVE_UP, null, null, "не догнал");
				}
				final Skill gap = first(me, pr, "gap", null, ok0);
				if ((gap != null) && (d > 400) && !me.isAffectedBySkill(gap.getId()))
				{
					return Step.cast(gap, me, "рывок к врагу - " + gap.getName());
				}
				for (String key : new String[]
				{
					"slow",
					"stun",
					"root"
				})
				{
					final Skill c = first(me, pr, key, enemy, ok);
					if ((c != null) && (c.getCastRange() > 200) && (d <= (c.getCastRange() + 50)) && !has(enemy, c))
					{
						return Step.cast(c, enemy, "догоняет - " + c.getName());
					}
				}
			}
			else
			{
				st.chaseSince = now;
				st.chaseTarget = enemy.getObjectId();
			}
			// Daggers: lose its target (Trick / Switch / Veil / Bluff), Backstab from behind, the blows from the front.
			if (role == Role.DAGGER)
			{
				final Step dagger = dagger(bot, me, pr, enemy, ok, d);
				if (dagger != null)
				{
					return dagger;
				}
			}
			for (int id : pr.list("charge"))
			{
				final Skill s = me.getKnownSkill(id);
				if ((s != null) && !me.isSkillDisabled(s) && (me.getCharges() < 2) && (Rnd.get(2) == 0))
				{
					return Step.cast(s, me, "копит заряды");
				}
			}
		}
		// 7. The guide's sequence against this kind of enemy (AiTacticsPlan), then the role's skills.
		final Step open = AiTacticsPlan.opener(bot, me, enemy, ok, d);
		if (open != null)
		{
			return open;
		}
		return skill(bot, me, pr, role, enemy, ok, d);
	}

	/** Another enemy of the same side that is awake (the focus order), for a sleeping one. */
	private static Creature awake(Player me, Creature sleeping, boolean group)
	{
		Player best = null;
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, 1100))
		{
			if (p.isDead() || (p == sleeping) || AiTacticsOdds.asleep(p) || p.isInsideZone(ZoneId.PEACE) || !((sleeping instanceof Player sp) && sameSide(p, sp)) || AiTacticsOdds.ally(me, p) || barred(me, p))
			{
				continue;
			}
			if ((best == null) || (killOrder(me, p) < killOrder(me, best)) || ((killOrder(me, p) == killOrder(me, best)) && (me.calculateDistance2D(p) < me.calculateDistance2D(best))))
			{
				best = p;
			}
		}
		if (best != null)
		{
			return best;
		}
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, 900))
		{
			if (!p.isDead() && (p != sleeping) && !AiTacticsOdds.asleep(p) && !barred(me, p) && (AiBot.victimOf(p) instanceof Player v) && ((v == me) || AiTacticsOdds.ally(me, v)))
			{
				return p; // Someone else of theirs hits our side.
			}
		}
		return null;
	}

	/** A debuff that does no damage (weaken, the openers, control that is not sleep) for a sleeping enemy. */
	private static Skill quietDebuff(AiBot bot, Player me, Profile pr, Creature enemy, Predicate<Skill> ok, double d)
	{
		final List<int[]> lists = List.of(pr.list("weaken"), AiTacticsPlan.plan(me).openers(AiTacticsPlan.kind(enemy)), AiTacticsPlan.plan(me).control, pr.list("vortex"));
		for (int[] ids : lists)
		{
			final Skill s = AiTacticsPlan.pick(bot, me, ids, enemy, x -> ok.test(x) && !AiTacticsOdds.harms(x) && !AiTacticsOdds.sleepKind(x) && x.isDebuff() && !has(enemy, x) && ((x.getCastRange() <= 0) || (d <= (x.getCastRange() + 100))));
			if (s != null)
			{
				return s;
			}
		}
		return null;
	}

	/**
	 * PvE (user 19.11): two and more monsters on the bot (or on the party's healer) - the one that is not its target is put to sleep /
	 * rooted by the class plan's "addControl" (1-3 tries by the odds) and not touched until the first one dies.
	 */
	private static boolean addControl(AiBot bot, Player me, State st, long now)
	{
		final int[] ids = AiTacticsPlan.plan(me).addControl;
		if ((ids.length == 0) || ((now - st.lastAdd) < 4000))
		{
			return false;
		}
		Monster add = null;
		int on = 0;
		for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 900))
		{
			if (m.isAlikeDead() || m.isRaid() || !(AiBot.onMe(m, me) || ((AiBot.victimOf(m) instanceof Player v) && (v != me) && v.isInParty() && (v.getParty() == me.getParty()) && AiGroup.isHealer(v))))
			{
				continue;
			}
			on++;
			if ((m != me.getTarget()) && !held(m) && !AiTacticsOdds.asleep(m) && ((add == null) || (me.calculateDistance2D(m) > me.calculateDistance2D(add))))
			{
				add = m;
			}
		}
		if ((on < 2) || (add == null))
		{
			return false;
		}
		final Monster target = add;
		final double d = me.calculateDistance2D(target);
		final Skill s = AiTacticsPlan.pick(bot, me, ids, target, x -> !has(target, x) && ((x.getCastRange() <= 0) || (d <= (x.getCastRange() + 100))));
		if (s == null)
		{
			return false;
		}
		st.lastAdd = now;
		AiTacticsOdds.noteTry(bot, target, s);
		final org.l2jmobius.gameserver.entity.WorldObject keep = me.getTarget();
		me.setTarget(target);
		me.useMagic(s, false, false);
		if ((keep != null) && (keep != target))
		{
			me.setTarget(keep);
		}
		AiDebugLog.log(bot.getName(), "COMBAT", "адд " + target.getName() + " - " + s.getName() + " (" + on + " мобов)");
		return true;
	}

	/** Core 27.11j: Prophet, Hierophant, Elven Elder, Eva's Saint, Shillien Elder, Shillien Saint - no hits in a siege. */
	private static final java.util.Set<Integer> PURE_SUPPORT = java.util.Set.of(17, 98, 30, 105, 43, 112);

	/** Core 27.11i: a destroyer within this distance is debuffed first; the ranged step away from one within {@value #DESTROYER_KITE}. */
	private static final int DESTROYER_CONTROL = 600;
	private static final int DESTROYER_KITE = 350;
	private static final long DESTROYER_GAP_MS = 1500;

	/**
	 * Core 27.11i (user 27.11 18:51 + quiz round 9: "the destroyers - Slow and the other debuffs always first, never let them close, step
	 * back and hit from range where possible"): the nearest destroyer of the enemy's side within {@value #DESTROYER_CONTROL} (the enemy
	 * himself too) without the bot's control / weakening debuff gets it (Slow, Root, Sleep, Hamstring... - the class plan's "control" and
	 * the profile's "weaken", by the core's odds); a ranged one then steps away from a destroyer within {@value #DESTROYER_KITE} that is
	 * not held (its own kiting does it for the current enemy).
	 */
	private static Step destroyerControl(AiBot bot, Player me, Player enemy, Predicate<Skill> ok0, Role role, RoleInfo ri, State st, long now)
	{
		if (role == Role.HEALER)
		{
			return null; // Healers heal (and step away from a melee in their face - AiTacticsSupport).
		}
		Player dest = null;
		double dd = DESTROYER_CONTROL;
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, DESTROYER_CONTROL))
		{
			if (p.isDead() || !destroyer(p) || !((p == enemy) || sameSide(p, enemy)) || mine(me, p) || AiTacticsOdds.asleep(p) || p.isInsideZone(ZoneId.PEACE))
			{
				continue;
			}
			final double d = me.calculateDistance2D(p);
			if (d < dd)
			{
				dd = d;
				dest = p;
			}
		}
		if (dest == null)
		{
			return null;
		}
		final Player target = dest;
		final double d = dd;
		if (!held(target) && ((now - st.lastAdd) > DESTROYER_GAP_MS))
		{
			final Predicate<Skill> okD = x -> ((ok0 == null) || ok0.test(x)) && AiTacticsOdds.allowed(bot, me, target, x) && !has(target, x) && !(AiTacticsOdds.control(x) && held(target)) && ((x.getCastRange() <= 0) || (d <= (x.getCastRange() + 100)));
			Skill c = AiTacticsPlan.pick(bot, me, AiTacticsPlan.plan(me).control, target, okD);
			if (c == null)
			{
				c = AiTacticsPlan.pick(bot, me, profile(me).list("weaken"), target, okD);
			}
			if (c != null)
			{
				st.lastAdd = now;
				return Step.cast(c, target, "дестр " + target.getName() + " близко - сначала " + c.getName());
			}
		}
		if (ri.kite() && (dd < DESTROYER_KITE) && !held(target) && (target != enemy) && ((now - st.lastKite) > DESTROYER_GAP_MS) && !me.isMovementDisabled())
		{
			final org.l2jmobius.gameserver.entity.Location away = away(me, target, 350);
			if ((away != null) && moveTo(me, away))
			{
				st.lastKite = now;
				return new Step(Kind.MOVED, null, null, "отходит от дестра " + target.getName() + " и бьёт с дистанции");
			}
		}
		return null;
	}

	/** The fast damage aura in the face (Aura Flash - also makes the enemy lose its target). */
	private static Skill closeAura(Player me, Profile pr, Creature enemy)
	{
		for (int id : pr.list("aoe"))
		{
			final Skill s = ready(me, pr, id);
			if ((s != null) && (s.getTargetType() == TargetType.AURA) && (s.getHitTime() <= 1500) && s.hasEffectType(EffectType.MAGICAL_ATTACK) && (me.calculateDistance2D(enemy) <= Math.max(150, s.getAffectRange())))
			{
				return s;
			}
		}
		return null;
	}

	private static Step dagger(AiBot bot, Player me, Profile pr, Creature enemy, Predicate<Skill> ok, double d)
	{
		final State st = state(bot);
		final long now = System.currentTimeMillis();
		final boolean back = Position.getPosition(me, enemy) == Position.BACK;
		final Skill stab = first(me, pr, "behind", null, null); // Ready (its "from behind" condition is checked when it is cast).
		if ((stab != null) && back && (d <= 120) && ((ok == null) || ok.test(stab)))
		{
			return Step.cast(stab, enemy, "удар в спину - " + stab.getName());
		}
		// Core 19.11c (guides): it looks at the dagger - make it lose its target (Trick / Switch / Veil / Bluff), then the back.
		if (!back && (d <= 150) && (enemy.getTarget() == me) && !enemy.isStunned())
		{
			final Skill lose = AiTacticsPlan.pick(bot, me, AiTacticsPlan.plan(me).detarget, enemy, ok);
			if (lose != null)
			{
				return Step.cast(lose, enemy, "сбивает таргет - " + lose.getName());
			}
		}
		final Skill bluff = first(me, pr, "bluff", enemy, ok);
		if ((bluff != null) && (d <= 120) && !back && !enemy.isStunned())
		{
			return Step.cast(bluff, enemy, "обманный - " + bluff.getName());
		}
		// The enemy fights someone else or is stunned: walk behind it for the Backstab.
		if ((stab != null) && !back && (d <= 300) && (enemy.isStunned() || !AiBot.onMe(enemy, me)) && ((now - st.lastBehind) > 2500))
		{
			if (moveTo(me, behind(me, enemy)))
			{
				st.lastBehind = now;
				return new Step(Kind.MOVED, null, null, "заходит в спину");
			}
		}
		return null;
	}

	/** The skill of the role: weaken, vortex, cancel, dots, nukes - the strong ones only. */
	private static Step skill(AiBot bot, Player me, Profile pr, Role role, Creature enemy, Predicate<Skill> ok, double d)
	{
		final State st = state(bot);
		final long now = System.currentTimeMillis();
		final boolean player = enemy instanceof Player;
		final boolean petAlive = (me.getSummon() != null) && !me.getSummon().isDead();
		// Weaken first (Surrender to the element of the nukes, Curse Weakness / Gloom, seals), once a while on one enemy.
		if (((now - st.weakened.getOrDefault(enemy.getObjectId(), 0L)) > 20_000) && (role != Role.WARRIOR) && (role != Role.TANK))
		{
			final Skill w = first(me, pr, "weaken", enemy, ok);
			if ((w != null) && !has(enemy, w) && (Rnd.get(3) > 0))
			{
				st.weakened.put(enemy.getObjectId(), now);
				return Step.cast(w, enemy, "ослабляет - " + w.getName());
			}
		}
		if (player)
		{
			// Cancel a well buffed player (Cancellation, Touch of Death), at most every 2 min.
			if (((now - st.cancelAt) > 120_000) && (enemy.getEffectList().getBuffCount() >= 8))
			{
				final Skill c = first(me, pr, "cancel", enemy, ok);
				if (c != null)
				{
					st.cancelAt = now;
					return Step.cast(c, enemy, "снимает бафы - " + c.getName());
				}
			}
			final Skill v = first(me, pr, "vortex", enemy, ok);
			if ((v != null) && !has(enemy, v))
			{
				return Step.cast(v, enemy, v.getName());
			}
			if (role == Role.TANK)
			{
				final Skill t = first(me, pr, "taunt", enemy, ok);
				if ((t != null) && (enemy.getTarget() != me) && (t.getTargetType() == TargetType.ONE))
				{
					return Step.cast(t, enemy, "на себя - " + t.getName());
				}
			}
		}
		if ((role == Role.SUMMONER) && petAlive && !pr.ownNukes)
		{
			// The pet fights; the summoner only debuffs (sleep / slow a melee one on itself).
			if (AiBot.onMe(enemy, me) && melee(enemy))
			{
				for (String key : new String[]
				{
					"slow",
					"sleep"
				})
				{
					final Skill c = first(me, pr, key, enemy, ok);
					if ((c != null) && !has(enemy, c))
					{
						return Step.cast(c, enemy, "пет бьёт, хозяин - " + c.getName());
					}
				}
			}
			return new Step(Kind.MOVED, null, null, "пет бьёт");
		}
		final Skill dot = first(me, pr, "dot", enemy, ok);
		if ((dot != null) && !has(enemy, dot) && (Rnd.get(4) == 0))
		{
			return Step.cast(dot, enemy, dot.getName());
		}
		for (String key : new String[]
		{
			"burst",
			"nuke",
			"stun",
			"slow"
		})
		{
			if ("burst".equals(key) && (!player || (enemy.getCurrentHp() < (enemy.getMaxHp() * 0.3))))
			{
				continue;
			}
			final Skill s = first(me, pr, key, enemy, ok);
			if ((s != null) && (!"stun".equals(key) || !enemy.isStunned()) && (!"slow".equals(key) || s.isDamage()))
			{
				return Step.cast(s, enemy, s.getName());
			}
		}
		if (!hasProfile(me))
		{
			Skill best = null; // No profile: the strongest single target damage skill that is not weak.
			for (Skill s : me.getAllSkills())
			{
				if (s.isActive() && !s.isToggle() && s.isDamage() && (s.getTargetType() == TargetType.ONE) && !me.isSkillDisabled(s) && (s.getMpConsume() <= me.getCurrentMp()) && fitsWeapon(me, s) && !weak(me, pr, s) && ((ok == null) || ok.test(s)) && ((best == null) || (s.getPower() > best.getPower())))
				{
					best = s;
				}
			}
			if (best != null)
			{
				return Step.cast(best, enemy, best.getName());
			}
		}
		return Step.NONE;
	}

	/** The nearest live enemy of the same side as {@code enemy} (its party / clan), for a melee bot that gave up a chase. */
	private static Creature nearestEnemy(Player me, Creature enemy, boolean group)
	{
		if (!group || !(enemy instanceof Player e))
		{
			return null;
		}
		Creature best = null;
		double bestD = 300;
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, 600))
		{
			if ((p != e) && !p.isDead() && sameSide(p, e) && !barred(me, p) && (me.calculateDistance2D(p) < bestD))
			{
				best = p;
				bestD = me.calculateDistance2D(p);
			}
		}
		return best;
	}

	private static boolean sameSide(Player a, Player b)
	{
		return (a.isInParty() && (a.getParty() == b.getParty())) || ((a.getClanId() > 0) && (a.getClanId() == b.getClanId())) || ((a.getAllyId() > 0) && (a.getAllyId() == b.getAllyId()));
	}

	/**
	 * Core 26.11c (user quiz 26.11 "свои"; the lab 26.11: Lb75ShillienElde took Hawkeye, Necromancer and Tyrant of its own clan for the
	 * enemy's side - the enemy shared a party with them - and the Tyrant killed it): its own side (party, clan, alliance) and a drainer of
	 * a Destroyer are never the focus, whoever they stand with.
	 */
	private static boolean mine(Player me, Player p)
	{
		return AiCombat.own(me, p) || AiLimits.isDrainer(p);
	}

	/**
	 * ADR-0142 (user quiz 26.12): nobody a fight may switch to - its own side, or a white player (a kill gives karma, AiCombat.white). The
	 * party's focus kept sending a Destroyer back to a white healer, the white rule ended his whole fight every time.
	 */
	static boolean barred(Player me, Player p)
	{
		return mine(me, p) || AiCombat.white(me, p);
	}

	/**
	 * ADR-0142: {@code foe} turned white - the nearest one who still fights: of his side (party, clan, alliance) and hitting ours, or
	 * hitting this bot himself. {@code null} - nobody, the fight is over.
	 */
	static Player nextFighting(Player me, Player foe)
	{
		Player best = null;
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, 1100))
		{
			if ((p == foe) || p.isDead() || barred(me, p) || AiCursed.truce(me, p) || p.isInsideZone(ZoneId.PEACE) || AiTacticsOdds.asleep(p) || !(AiBot.victimOf(p) instanceof Player v))
			{
				continue;
			}
			if (stillFights(v == me, sameSide(p, foe), AiCombat.own(me, v)) && ((best == null) || (me.calculateDistance2D(p) < me.calculateDistance2D(best))))
			{
				best = p;
			}
		}
		return best;
	}

	/** ADR-0142 (pure): an enemy worth going on with - he hits me, or he is of the white one's side and hits one of ours. */
	static boolean stillFights(boolean hitsMe, boolean hisSide, boolean hitsOurs)
	{
		return hitsMe || (hisSide && hitsOurs);
	}

	/**
	 * Group PvP focus (quiz): a tank / melee peels the enemy that goes for its party's healer; the damage dealers of a party hit one target
	 * of the enemy side - lowest priority (healer 0, mage 1, archer / dagger 2, buffer 3, warrior 4, tank 5), then the lowest HP; the
	 * party keeps it {@value AiTactics#FOCUS_MS} ms.
	 */
	static Creature focus(AiBot bot, Player me, Creature enemy)
	{
		if (!(enemy instanceof Player e) || !me.isInParty())
		{
			return enemy;
		}
		final Role mine = role(me);
		final int key = me.getParty().getLeaderObjectId();
		final long now = System.currentTimeMillis();
		if (mine != Role.HEALER)
		{
			// Core 27.11i (user quiz 27.11, round 9: "when they hit the healer - focus that one hard"): whoever hits a healer of ours (the
			// party's, the clan's, the alliance's) is the whole party's focus - every damage dealer, not only the tanks and warriors.
			for (Player p : World.getVisibleObjectsInRange(me, Player.class, 900))
			{
				if (!p.isDead() && sameSide(p, e) && !barred(me, p) && !AiTacticsOdds.asleep(p) && (AiBot.victimOf(p) instanceof Player v) && !v.isDead() && ((v.getParty() == me.getParty()) || AiCombat.own(me, v)) && (role(v) == Role.HEALER))
				{
					FOCUS.put(key, new long[]
					{
						p.getObjectId(),
						now + FOCUS_MS
					});
					return p; // Peel: it hits our healer.
				}
			}
		}
		final long[] f = FOCUS.get(key);
		if ((f != null) && (f[1] > now))
		{
			final Player t = World.getPlayer((int) f[0]);
			if ((t != null) && !t.isDead() && !barred(me, t) && !AiTacticsOdds.asleep(t) && (me.calculateDistance2D(t) < 1200) && (sameSide(t, e) || (t == e)) && !better(me, e, killOrder(me, t)))
			{
				return t;
			}
		}
		Player best = AiTacticsOdds.asleep(e) || barred(me, e) ? null : e; // A white one of its own choice (the first hit) stays when nobody else fights.
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, 1100))
		{
			if (p.isDead() || !(sameSide(p, e) || (p == e)) || barred(me, p) || p.isInsideZone(ZoneId.PEACE) || AiTacticsOdds.asleep(p))
			{
				continue;
			}
			if (best == null)
			{
				best = p;
				continue;
			}
			final int a = killOrder(me, p);
			final int b = killOrder(me, best);
			if ((a < b) || ((a == b) && ((p.getCurrentHp() / p.getMaxHp()) < (best.getCurrentHp() / best.getMaxHp()))))
			{
				best = p;
			}
		}
		if (best == null)
		{
			return enemy;
		}
		FOCUS.put(key, new long[]
		{
			best.getObjectId(),
			now + FOCUS_MS
		});
		return best;
	}

	/** Core 19.11c: a more important enemy came into sight (the Bishop got up after a resurrection) - drop the kept focus at once. */
	private static boolean better(Player me, Player e, int kept)
	{
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, 1100))
		{
			if (!p.isDead() && !AiTacticsOdds.asleep(p) && (sameSide(p, e) || (p == e)) && !barred(me, p) && !p.isInsideZone(ZoneId.PEACE) && (killOrder(me, p) < kept))
			{
				return true;
			}
		}
		return false;
	}

	/** AiCombat.endFight: toggles off, the chase forgotten. */
	static void fightOver(AiBot bot, Player me)
	{
		if (me != null)
		{
			toggles(bot, me, false);
		}
		final State st = state(bot);
		st.chaseSince = 0;
		st.chaseTarget = 0;
		st.controlled.clear();
		st.weakened.clear();
		st.diveSince = 0;
		AiTacticsOdds.forget(bot);
		AiTacticsPlan.forget(bot);
		AiTacticsKite.forget(bot);
	}

	// ---------------------------------------------------------------- hunting (AiReflex, every 300 ms while the autoplay hunts)

	/**
	 * PvE (quiz: kiting in PvE too): a ranged bot steps back from a monster on it (a mage hammers the point-blank skill instead when it is
	 * ready, slows the one coming first); a dagger in a party walks behind a monster that fights someone else and stabs; a healer / buffer
	 * of a party stays out of the melee; a summoner's pet skills follow the pet.
	 * Core 19.11c: a second monster that joined is put to sleep / rooted and left alone (the class plan's "addControl", never Trance); the
	 * step back by reach and speed (AiTacticsKite).
	 * ADR-0132: first the blow / the finishing over-hit (AiHuntSkills.strike), then the step, last the filler nuke.
	 * @return {@code true} if it acted (the spoil reflex waits)
	 */
	static boolean pveTick(AiBot bot, Player me)
	{
		if ((me == null) || me.isDead() || me.isCastingNow() || (me.getQueuedSkill() != null))
		{
			return false;
		}
		if (AiSocial.handsLocked(me))
		{
			return false; // ADR-0055: the holder of a cursed weapon hits by hand - no step back from a monster, no skills (the core refuses them).
		}
		return AiHuntSkills.strike(bot, me) || (!me.isMovementDisabled() && pveStep(bot, me)) || AiHuntSkills.fill(bot, me);
	}

	private static boolean pveStep(AiBot bot, Player me)
	{
		final State st = state(bot);
		final long now = System.currentTimeMillis();
		final Profile pr = profile(me);
		final Role role = role(me);
		final RoleInfo ri = info(role);
		if (pr.list("fightToggles").length > 0)
		{
			toggles(bot, me, me.isInCombat()); // Necromancer: Transfer Pain in a fight.
		}
		if ((role == Role.SUMMONER) && ((now - st.autoRefresh) > 15_000))
		{
			st.autoRefresh = now; // The pet came / changed: its skills into the rotation.
			final List<Integer> auto = me.getAutoUseSettings().getAutoSkills();
			final List<Integer> want = autoSkills(me);
			if (!auto.equals(want))
			{
				auto.clear();
				auto.addAll(want);
				me.getAutoUseSettings().resetSkillOrder();
			}
		}
		Monster on = null;
		double onD = Double.MAX_VALUE;
		for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 700))
		{
			if (!m.isAlikeDead() && AiBot.onMe(m, me))
			{
				final double d = me.calculateDistance2D(m);
				if (d < onD)
				{
					on = m;
					onD = d;
				}
			}
		}
		if ((on != null) && addControl(bot, me, st, now))
		{
			return true;
		}
		final Summon shield = on == null ? null : shieldPet(me);
		if (shield != null)
		{
			// ADR-0056 (owner quiz 12.12 "the pet first"): the monster turned to the owner - the pet is sent at it, the owner steps behind
			// the pet and goes on casting from there; no kiting circles that drag the monster away from the pet.
			petAttack(bot, me, on);
			if (melee(on) && !held(on) && ((now - st.petShieldAt) > 3000))
			{
				final double[] spot = behindPet(me.getX(), me.getY(), shield.getX(), shield.getY(), on.getX(), on.getY());
				if ((spot != null) && moveTo(me, new org.l2jmobius.gameserver.entity.Location((int) spot[0], (int) spot[1], shield.getZ())))
				{
					st.petShieldAt = now;
					return true;
				}
			}
			return false;
		}
		if ((on != null) && ri.kite())
		{
			if ((onD <= CLOSE_RANGE) && (role != Role.ARCHER))
			{
				Skill close = first(me, pr, "close", on, null);
				if (close == null)
				{
					close = closeAura(me, pr, on);
				}
				if (close != null)
				{
					me.setTarget(on);
					me.useMagic(close, false, false);
					return true;
				}
			}
			if (melee(on) && (onD > 200) && (onD < 650) && !held(on) && ((now - st.controlled.getOrDefault(on.getObjectId(), 0L)) > 10_000))
			{
				final Skill slow = first(me, pr, "slow", on, null);
				if ((slow != null) && !has(on, slow) && AiHuntSkills.worthSlow(me, on))
				{
					st.controlled.put(on.getObjectId(), now);
					me.setTarget(on);
					me.useMagic(slow, false, false);
					return true;
				}
			}
			// ADR-0124: a mystic with nothing to cast at this monster hits it by hand - it does not step away from it; a vulnerable support in a party kites all the same (ADR-0117, owner of the copy 25.12).
			if (melee(on) && !held(on) && (!AiGroup.isMystic(me) || AiMana.armed(me, on) || (AiFrail.is(me) && me.isInParty())) && (!me.isInParty() || (guardian(me, 900) != null) || (role == Role.ARCHER) || AiFrail.is(me)))
			{
				final Step kite = AiTacticsKite.kite(bot, me, role, on, null);
				if (kite != null)
				{
					if ((kite.kind() == Kind.CAST) && (kite.skill() != null))
					{
						me.useMagic(kite.skill(), false, false);
					}
					return true;
				}
			}
			return false;
		}
		if (!me.isInParty())
		{
			return false;
		}
		// Party: a healer / buffer keeps out of the melee of the others.
		if (((role == Role.HEALER) || (role == Role.BUFFER)) && ((now - st.lastKite) > 3000))
		{
			for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 280))
			{
				if (!m.isAlikeDead() && (AiBot.victimOf(m) instanceof Player v) && (v != me) && (v.getParty() == me.getParty()) && melee(m))
				{
					if (moveTo(me, away(me, m, 300)))
					{
						st.lastKite = now;
						return true;
					}
					break;
				}
			}
		}
		// Party: a dagger stabs from behind a monster the others hold.
		if ((role == Role.DAGGER) && (me.getTarget() instanceof Monster mob) && !mob.isAlikeDead() && !AiBot.onMe(mob, me) && (AiBot.victimOf(mob) != null) && (mob.getCurrentHp() > (mob.getMaxHp() * 0.25)))
		{
			final Skill stab = first(me, pr, "behind", null, null);
			if (stab == null)
			{
				return false;
			}
			final double d = me.calculateDistance2D(mob);
			if ((Position.getPosition(me, mob) == Position.BACK) && (d <= 120))
			{
				me.useMagic(stab, false, false);
				return true;
			}
			if ((d <= 350) && ((now - st.lastBehind) > 2500) && moveTo(me, behind(me, mob)))
			{
				st.lastBehind = now;
				return true;
			}
		}
		return false;
	}
}
