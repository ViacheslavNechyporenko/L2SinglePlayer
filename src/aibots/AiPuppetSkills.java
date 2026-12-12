/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Animated NPCs, the skills (ADR-0038, sections 3 and 5): a puppet in a fight casts the skills of its template - a strike on its one
 * target, a heal or a buff on itself; mass and suicide skills never by itself. ADR-0039: by the owner's word - "hit with a skill" (the same
 * strike on one target, no roll, no pause) and "hit the area" (a mass strike only on the strangers the code gathers). Body file: core calls
 * allowed (the AI skill lists of the template, the checks of the cast as AttackableAI makes them, the line of sight, doCast, the packets of
 * a cast, Skill#activateSkill).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.enums.npc.AISkillScope;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;
import org.l2jmobius.gameserver.network.serverpackets.MagicSkillLaunched;
import org.l2jmobius.gameserver.network.serverpackets.MagicSkillUse;

/**
 * The native thought of a mob (AttackableAI#thinkAttack) picks its target from the hate list by itself and would break "never the
 * owner's side" (ADR-0038, section 3) - so the puppet's brain never calls it; this file picks a skill of the template's AI lists
 * ({@code NpcTemplate#getAISkills}) by itself:
 * <ul>
 * <li>a strike - the short and the long range lists (damage, debuffs, dispels, stuns, roots, mutes, damage over time) with the target
 * type {@code ONE} - on the target of the fight, which is a stranger (never the owner's side, never a live player);</li>
 * <li>a heal (the HP below {@value #HEAL_BELOW} %) or a buff not on it yet - the heal and the buff lists with the target type
 * {@code SELF} or {@code ONE} - on itself;</li>
 * <li>never a mass skill ({@code Skill#isAOE}), a suicide one, a toggle; the checks of the core (casting now, the MP, the reuse, muted),
 * the cast range, the line of sight; at most one cast in {@value #GAP_MS} ms and the core's own roll ({@code Npc#hasSkillChance}).</li>
 * </ul>
 * The owner's word (ADR-0039):
 * <ul>
 * <li>"hit with a skill" - {@link #castOrdered}: for {@value #CAST_ORDER_MS} ms the strike of the same lists on the ordered target (a
 * stranger, never a real epic), without the roll and the pause; far - the brain walks up to the cast range first;</li>
 * <li>"hit the area" - {@link #castMass}: an offensive mass skill of the same lists (a damage one first; never a suicide one or a toggle);
 * the core's cast by area is not used (from an NPC it hits players and bots, not monsters) - the code gathers the targets itself
 * ({@link #massHits}: a live stranger monster that is no puppet, or a stranger bot; never the owner's side, a live player, a real epic),
 * shows the cast ({@code MagicSkillUse}) and after the hit time lets the core apply the skill ({@code Skill#activateSkill}) on the targets
 * gathered again.</li>
 * </ul>
 * The choices are the pure {@link #choose}, {@link #chooseOrdered}, {@link #orderStep}, {@link #chooseMass}, {@link #massHits}
 * (tools\puppet_test).
 */
final class AiPuppetSkills
{
	private static final Logger LOGGER = Logger.getLogger(AiPuppetSkills.class.getName());

	/** The least time between two casts of one puppet (and between two mass strikes), ms. */
	static final long GAP_MS = 2500;
	/** A heal on itself only below this share of its HP, percent. */
	static final int HEAL_BELOW = 60;
	/** "Hit with a skill" of the owner waits this long for its cast, ms (ADR-0039). */
	static final long CAST_ORDER_MS = 10_000;
	/** The reach of a mass skill without its own affect range and cast range, game units (an assumption of the agent, ADR-0039). */
	static final int MASS_RADIUS = 200;
	/** {@link #castOrdered}: the cast began. */
	static final int ORDER_CAST = 0;
	/** {@link #castOrdered} / {@link #orderStep}: nothing by the order now - the usual thought goes on. A positive answer - walk to this range. */
	static final int ORDER_NONE = -1;

	/** What a skill is for. */
	enum Use
	{
		/** On itself, when hurt (the first choice). */
		HEAL,
		/** On itself, when it is not on it yet. */
		BUFF,
		/** On the target of the fight (the last choice). */
		STRIKE
	}

	/**
	 * The facts of one skill for {@link #choose}.
	 * @param single the target type ONE
	 * @param self the target type SELF
	 * @param aoe a mass skill (Skill#isAOE)
	 * @param suicide a suicide attack
	 * @param toggle a toggle
	 * @param mpCost the MP it takes
	 * @param castRange the cast range (below 1 - the reach of a hit)
	 * @param ready the core's checks: not casting another, not in reuse, not muted
	 * @param affected its effect is on the puppet already
	 */
	record Option(Use use, boolean single, boolean self, boolean aoe, boolean suicide, boolean toggle, int mpCost, int castRange, boolean ready, boolean affected)
	{
	}

	/**
	 * The facts of one mass skill of the strike lists for {@link #chooseMass}.
	 * @param aoe a mass skill (Skill#isAOE)
	 * @param damage it deals damage (Skill#isDamage)
	 * @param ready the core's checks: not in reuse, not muted
	 */
	record Mass(boolean aoe, boolean suicide, boolean toggle, boolean damage, boolean ready, int mpCost)
	{
	}

	/**
	 * The facts of one creature near a puppet for {@link #massHits}.
	 * @param alive not dead, in the world
	 * @param self the puppet itself
	 * @param realEpic a real epic boss (AiPuppetBrain#realEpic)
	 * @param stranger AiPuppetBrain#stranger: neither the owner's side nor a live player (with his summon)
	 * @param playable a player or a summon (a stranger one is a bot's)
	 * @param monster a monster (Creature#isMonster)
	 * @param puppet a puppet of anybody
	 * @param sees the puppet's line of sight to it
	 * @param distance from the puppet, game units
	 * @param summonedForOwner summoned by a power of a companion of the puppet's owner (his own wolves, not taken by a puppet yet)
	 * @param summonedForOther summoned by a power of a companion of another player
	 */
	record Hit(boolean alive, boolean self, boolean realEpic, boolean stranger, boolean playable, boolean monster, boolean puppet, boolean sees, double distance, boolean summonedForOwner, boolean summonedForOther)
	{
	}

	private AiPuppetSkills()
	{
	}

	// ---------------------------------------------------------------- the pure choices

	/**
	 * The skill to cast now, or -1: a heal first (hurt), then a buff (not on it), then a strike; among the fitting ones of the first kind - by
	 * the roll.
	 * @param mp the puppet's MP now
	 * @param hpPercent the puppet's HP, percent
	 * @param reach the distance to the target between the edges (the collision radii taken off), game units
	 * @param hitReach the reach of its hit (a strike with no cast range), game units
	 * @param sees the line of sight to the target
	 * @param roll any int
	 */
	static int choose(List<Option> options, double mp, double hpPercent, double reach, double hitReach, boolean sees, int roll)
	{
		for (Use want : Use.values())
		{
			final List<Integer> fit = new ArrayList<>();
			for (int i = 0; i < options.size(); i++)
			{
				final Option o = options.get(i);
				if ((o.use() == want) && fits(o, mp, hpPercent, reach, hitReach, sees))
				{
					fit.add(i);
				}
			}
			if (!fit.isEmpty())
			{
				return fit.get(Math.floorMod(roll, fit.size()));
			}
		}
		return -1;
	}

	private static boolean fits(Option o, double mp, double hpPercent, double reach, double hitReach, boolean sees)
	{
		if (o.aoe() || o.suicide() || o.toggle() || !o.ready() || (o.mpCost() >= mp))
		{
			return false;
		}
		return switch (o.use())
		{
			case HEAL -> (o.single() || o.self()) && (hpPercent < HEAL_BELOW);
			case BUFF -> (o.single() || o.self()) && !o.affected();
			default -> o.single() && sees && (reach <= ((o.castRange() < 1) ? hitReach : o.castRange()));
		};
	}

	/** A strike on one target: the strike lists, the target type ONE, never mass, suicide, toggle. */
	static boolean strikeKind(Option o)
	{
		return (o.use() == Use.STRIKE) && o.single() && !o.aoe() && !o.suicide() && !o.toggle();
	}

	/** The reach of a strike: its cast range, below 1 - the reach of the hit. */
	static int rangeOf(Option o, int hitReach)
	{
		return (o.castRange() < 1) ? hitReach : o.castRange();
	}

	/**
	 * The strike for the owner's "hit with a skill": a {@link #strikeKind} one, ready, the MP more than its cost; of them the longest reach
	 * (the least walk; the first of equal ones). No roll and no distance here - {@link #orderStep} decides the walk. -1 - none.
	 */
	static int chooseOrdered(List<Option> options, double mp, int hitReach)
	{
		int best = -1;
		for (int i = 0; i < options.size(); i++)
		{
			final Option o = options.get(i);
			if (strikeKind(o) && o.ready() && (o.mpCost() < mp) && ((best < 0) || (rangeOf(o, hitReach) > rangeOf(options.get(best), hitReach))))
			{
				best = i;
			}
		}
		return best;
	}

	/**
	 * The step of an ordered strike: in range and seen - {@link #ORDER_CAST}; farther than the cast range (unseen - than the reach of the hit)
	 * - walk to that range (a positive number); unseen within the reach of the hit - {@link #ORDER_NONE} (the hand).
	 */
	static int orderStep(double reach, int range, int hitReach, boolean sees)
	{
		if (sees && (reach <= range))
		{
			return ORDER_CAST;
		}
		final int want = sees ? range : Math.min(range, hitReach);
		return (reach > want) ? Math.max(1, want) : ORDER_NONE;
	}

	/** The order is alive: given (not 0) and younger than {@value #CAST_ORDER_MS} ms. */
	static boolean orderLive(long at, long now)
	{
		return (at > 0) && (now >= at) && ((now - at) < CAST_ORDER_MS);
	}

	/** A mass strike: Skill#isAOE, never a suicide one, never a toggle. */
	static boolean massKind(Mass m)
	{
		return m.aoe() && !m.suicide() && !m.toggle();
	}

	/** The mass strike to use: a ready {@link #massKind} one with the MP more than its cost - a damage one first, else any; -1 - none. */
	static int chooseMass(List<Mass> masses, double mp)
	{
		int any = -1;
		for (int i = 0; i < masses.size(); i++)
		{
			final Mass m = masses.get(i);
			if (!massKind(m) || !m.ready() || (m.mpCost() >= mp))
			{
				continue;
			}
			if (m.damage())
			{
				return i;
			}
			any = (any < 0) ? i : any;
		}
		return any;
	}

	/**
	 * The reach of a mass strike around the puppet: its affect range, else its cast range, else {@value #MASS_RADIUS}; plus the puppet's own
	 * collision radius (the distances are between the centres - a dragon would not reach past its own body).
	 */
	static int massRadius(int affectRange, int castRange, int collisionRadius)
	{
		final int base = (affectRange > 0) ? affectRange : ((castRange > 0) ? castRange : MASS_RADIUS);
		return base + Math.max(0, collisionRadius);
	}

	/**
	 * A mass strike hits it: alive, not the puppet, never a real epic, a stranger (never the owner's side or a live player), seen, within the
	 * radius; a stranger playable (a bot or its summon) or a monster that is nobody's puppet (a town NPC, a guard, another owner's puppet -
	 * never) and was summoned by no power (the owner's own summoned ones and another player's - never; the side does not know them: they
	 * are monsters of nobody).
	 */
	static boolean massHits(Hit h, double radius)
	{
		return h.alive() && !h.self() && !h.realEpic() && h.stranger() && h.sees() && (h.distance() <= radius) && !h.summonedForOwner() && !h.summonedForOther() && (h.playable() || (h.monster() && !h.puppet()));
	}

	// ---------------------------------------------------------------- the casts by itself

	/**
	 * Casts a skill of the template if one fits (the brain calls it in a fight, before the hit).
	 * @return {@code true} - a cast began (no hit this thought)
	 */
	static boolean tryCast(AiPuppet.Puppet p, Creature target)
	{
		final Npc npc = p.npc;
		final long now = System.currentTimeMillis();
		if ((target == null) || target.isDead() || npc.isCastingNow() || ((now - p.castAt) < GAP_MS) || !AiPuppetBrain.stranger(p, target) || !npc.hasSkillChance())
		{
			return false;
		}
		final NpcTemplate template = npc.getTemplate();
		final List<Skill> skills = new ArrayList<>();
		final List<Option> options = new ArrayList<>();
		add(npc, template.getAISkills(AISkillScope.HEAL), Use.HEAL, skills, options);
		add(npc, template.getAISkills(AISkillScope.BUFF), Use.BUFF, skills, options);
		add(npc, template.getAISkills(AISkillScope.SHORT_RANGE), Use.STRIKE, skills, options);
		add(npc, template.getAISkills(AISkillScope.LONG_RANGE), Use.STRIKE, skills, options);
		if (skills.isEmpty())
		{
			return false;
		}
		final double edges = template.getCollisionRadius() + target.getTemplate().getCollisionRadius();
		final double reach = Math.max(0, npc.calculateDistance3D(target) - edges);
		final double hpPercent = (npc.getMaxHp() > 0) ? ((npc.getCurrentHp() * 100) / npc.getMaxHp()) : 100;
		final int at = choose(options, npc.getCurrentMp(), hpPercent, reach, npc.getPhysicalAttackRange(), GeoEngine.getInstance().canSeeTarget(npc, target), Rnd.get(1000));
		if (at < 0)
		{
			return false;
		}
		final Skill skill = skills.get(at);
		p.castAt = now;
		p.brain.clientStopMoving(null);
		if (options.get(at).use() == Use.STRIKE)
		{
			npc.setTarget(target);
			npc.doCast(skill);
		}
		else
		{
			final WorldObject before = npc.getTarget();
			npc.setTarget(npc);
			npc.doCast(skill);
			npc.setTarget(before);
		}
		AiPuppet.dbg(p, "CAST " + skill.getName() + " (" + skill.getId() + ") " + options.get(at).use() + ((options.get(at).use() == Use.STRIKE) ? " on " + target.getName() : ""));
		return true;
	}

	/** The facts of the skills of one list (a skill already added from another list is skipped). */
	private static void add(Npc npc, List<Skill> list, Use use, List<Skill> skills, List<Option> options)
	{
		for (Skill skill : list)
		{
			if (skills.contains(skill))
			{
				continue;
			}
			final boolean ready = !(npc.isCastingNow() && !skill.isSimultaneousCast()) && usable(npc, skill);
			skills.add(skill);
			options.add(new Option(use, skill.getTargetType() == TargetType.ONE, skill.getTargetType() == TargetType.SELF, skill.isAOE(), skill.isSuicideAttack(), skill.isToggle(), skill.getMpConsume(), skill.getCastRange(), ready, npc.isAffectedBySkill(skill.getId())));
		}
	}

	/** Not in reuse and not muted (the core's checks of a cast). */
	private static boolean usable(Npc npc, Skill skill)
	{
		final boolean muted = !skill.isStatic() && ((skill.isMagic() && npc.isMuted()) || npc.isPhysicalMuted());
		return !npc.isSkillDisabled(skill) && !muted;
	}

	/** The short and the long range lists of the template (the strikes and the offensive mass skills), each skill once. */
	private static List<Skill> strikeLists(NpcTemplate template)
	{
		final List<Skill> out = new ArrayList<>(template.getAISkills(AISkillScope.SHORT_RANGE));
		for (Skill skill : template.getAISkills(AISkillScope.LONG_RANGE))
		{
			if (!out.contains(skill))
			{
				out.add(skill);
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- "hit with a skill" (the owner's word)

	/** The template has a strike on one target ({@link #strikeKind}; ready or not). */
	static boolean hasStrike(Npc npc)
	{
		final List<Skill> skills = new ArrayList<>();
		final List<Option> options = new ArrayList<>();
		add(npc, strikeLists(npc.getTemplate()), Use.STRIKE, skills, options);
		return options.stream().anyMatch(AiPuppetSkills::strikeKind);
	}

	/**
	 * The owner's "hit with a skill" while it is alive ({@value #CAST_ORDER_MS} ms): on the ordered target (still the target of the order, a
	 * stranger, never a real epic) the strike of {@link #chooseOrdered} - without the core's roll and the pause; too far or unseen - the walk.
	 * @return {@link #ORDER_CAST} - a cast began; a positive number - walk to this range first; {@link #ORDER_NONE} - the usual thought
	 */
	static int castOrdered(AiPuppet.Puppet p, Creature target)
	{
		final Npc npc = p.npc;
		final long now = System.currentTimeMillis();
		final long at = p.castOrderAt;
		if (!orderLive(at, now))
		{
			if (at > 0)
			{
				p.castOrderAt = 0;
				AiPuppet.dbg(p, "SKILL order expired - no cast in " + CAST_ORDER_MS + " ms");
			}
			return ORDER_NONE;
		}
		if ((target == null) || (target != p.target) || target.isDead() || npc.isCastingNow() || !AiPuppetBrain.stranger(p, target) || AiPuppetBrain.realEpic(target))
		{
			return ORDER_NONE;
		}
		final List<Skill> skills = new ArrayList<>();
		final List<Option> options = new ArrayList<>();
		add(npc, strikeLists(npc.getTemplate()), Use.STRIKE, skills, options);
		final int hitReach = npc.getPhysicalAttackRange();
		final int pick = chooseOrdered(options, npc.getCurrentMp(), hitReach);
		if (pick < 0)
		{
			return ORDER_NONE;
		}
		final Skill skill = skills.get(pick);
		final double edges = npc.getTemplate().getCollisionRadius() + target.getTemplate().getCollisionRadius();
		final double reach = Math.max(0, npc.calculateDistance3D(target) - edges);
		final int step = orderStep(reach, rangeOf(options.get(pick), hitReach), hitReach, GeoEngine.getInstance().canSeeTarget(npc, target));
		if (step != ORDER_CAST)
		{
			return step;
		}
		p.castAt = now;
		p.castOrderAt = 0;
		p.brain.clientStopMoving(null);
		npc.setTarget(target);
		npc.doCast(skill);
		AiPuppet.dbg(p, "SKILL " + skill.getName() + " (" + skill.getId() + ") on " + target.getName() + " - the order of " + p.owner);
		return ORDER_CAST;
	}

	// ---------------------------------------------------------------- "hit the area" (the owner's word)

	/** The facts of the mass skills of the strike lists (the skills in the same order into {@code skills}). */
	private static List<Mass> masses(Npc npc, List<Skill> skills)
	{
		final List<Mass> out = new ArrayList<>();
		for (Skill skill : strikeLists(npc.getTemplate()))
		{
			if (skill.isAOE())
			{
				skills.add(skill);
				out.add(new Mass(true, skill.isSuicideAttack(), skill.isToggle(), skill.isDamage(), usable(npc, skill), skill.getMpConsume()));
			}
		}
		return out;
	}

	/** The template has a mass strike ({@link #massKind}; ready or not). */
	static boolean hasMass(Npc npc)
	{
		return masses(npc, new ArrayList<>()).stream().anyMatch(AiPuppetSkills::massKind);
	}

	/**
	 * The owner's "hit the area": the mass skill of {@link #chooseMass} on the strangers around ({@link #massHits}); the cast is shown at once,
	 * the skill lands after its hit time on the targets gathered again. The reuse of the skill is the core's ({@code Creature#disableSkill});
	 * two mass strikes are at least {@value #GAP_MS} ms apart.
	 * @return {@code null} - the strike began, else the line said instead (no skill, not ready, nobody to hit)
	 */
	static String castMass(AiPuppet.Puppet p)
	{
		final Npc npc = p.npc;
		final long now = System.currentTimeMillis();
		final List<Skill> skills = new ArrayList<>();
		final List<Mass> list = masses(npc, skills);
		if (list.stream().noneMatch(AiPuppetSkills::massKind))
		{
			return AiPuppetTalk.SAY_NO_MASS;
		}
		final int pick = chooseMass(list, npc.getCurrentMp());
		if ((pick < 0) || npc.isDead() || !npc.isSpawned() || npc.isCastingNow() || (now < p.massUntil) || ((now - p.massAt) < GAP_MS))
		{
			return AiPuppetTalk.SAY_NOT_READY;
		}
		final Skill skill = skills.get(pick);
		final List<WorldObject> targets = massTargets(p, skill);
		if (targets.isEmpty())
		{
			AiPuppet.dbg(p, "MASS " + skill.getName() + " (" + skill.getId() + ") (0 targets) - not cast");
			return AiPuppetTalk.SAY_NOBODY;
		}
		final int hitTime = Math.max(0, skill.getHitTime());
		final int reuse = skill.getReuseDelay();
		p.massAt = now;
		p.castAt = now;
		p.massUntil = now + hitTime;
		p.brain.clientStopMoving(null);
		npc.reduceCurrentMp(skill.getMpConsume());
		if (reuse > 0)
		{
			npc.disableSkill(skill, reuse); // A delay of 0 or less would disable it for good (Creature#disableSkill).
		}
		npc.broadcastPacket(new MagicSkillUse(npc, npc, skill.getDisplayId(), skill.getDisplayLevel(), hitTime + Math.max(0, skill.getCoolTime()), reuse));
		ThreadPool.schedule(() -> strike(p, skill), hitTime);
		AiPuppet.dbg(p, "MASS " + skill.getName() + " (" + skill.getId() + ") begins: " + targets.size() + " targets in " + massRadius(skill.getAffectRange(), skill.getCastRange(), npc.getTemplate().getCollisionRadius()) + ", lands in " + hitTime + " ms");
		return null;
	}

	/** The mass skill lands: the puppet still on the same service and alive; the targets gathered again; the core applies the skill. */
	private static void strike(AiPuppet.Puppet p, Skill skill)
	{
		final Npc npc = p.npc;
		try
		{
			p.massUntil = 0;
			if ((AiPuppet.puppet(npc.getObjectId()) != p) || npc.isDead() || !npc.isSpawned() || (World.getPlayer(p.owner) == null))
			{
				AiPuppet.dbg(p, "MASS " + skill.getName() + " (" + skill.getId() + ") - not struck: dead, gone or out of the service");
				return;
			}
			final List<WorldObject> targets = massTargets(p, skill);
			if (targets.isEmpty())
			{
				AiPuppet.dbg(p, "MASS " + skill.getName() + " (" + skill.getId() + ") (0 targets) - nobody left");
				return;
			}
			npc.broadcastPacket(new MagicSkillLaunched(npc, skill.getDisplayId(), skill.getDisplayLevel(), targets));
			skill.activateSkill(npc, targets);
			AiPuppet.dbg(p, "MASS " + skill.getName() + " (" + skill.getId() + ") (" + targets.size() + " targets): " + String.join(", ", targets.stream().map(WorldObject::getName).toList()));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiPuppet: the mass strike of " + npc.getName() + " failed", e);
		}
	}

	/**
	 * The targets of a mass strike, the nearest first, at most the affect limit of the skill (0 - no limit): every creature within
	 * {@link #massRadius} that {@link #massHits} takes - the side and the real epic asked of the brain for each one, the NPCs summoned by a
	 * power (for this owner - by his companions, for anybody) known by AiPowersBody.
	 */
	private static List<WorldObject> massTargets(AiPuppet.Puppet p, Skill skill)
	{
		final Npc npc = p.npc;
		final int radius = massRadius(skill.getAffectRange(), skill.getCastRange(), npc.getTemplate().getCollisionRadius());
		final List<Creature> around = new ArrayList<>(World.getVisibleObjectsInRange(npc, Creature.class, radius));
		around.sort(Comparator.comparingDouble(npc::calculateDistance3D));
		final int limit = skill.getAffectLimit();
		final Set<Integer> ours = new HashSet<>();
		for (String companion : AiCompanion.companionsOf(p.owner))
		{
			for (Npc s : AiPowersBody.spawned(companion))
			{
				ours.add(s.getObjectId());
			}
		}
		final Set<Integer> summoned = new HashSet<>();
		for (Npc s : AiPowersBody.spawned())
		{
			summoned.add(s.getObjectId());
		}
		final List<WorldObject> out = new ArrayList<>();
		for (Creature c : around)
		{
			final boolean stranger = AiPuppetBrain.stranger(p, c);
			final boolean epic = AiPuppetBrain.realEpic(c);
			final boolean alive = !c.isDead() && c.isSpawned();
			final boolean sees = alive && stranger && !epic && GeoEngine.getInstance().canSeeTarget(npc, c);
			final boolean mine = ours.contains(c.getObjectId());
			final Hit hit = new Hit(alive, c == npc, epic, stranger, c.isPlayable(), c.isMonster(), AiPuppet.ownerOf(c.getObjectId()) != null, sees, npc.calculateDistance3D(c), mine, !mine && summoned.contains(c.getObjectId()));
			if (massHits(hit, radius))
			{
				out.add(c);
				if ((limit > 0) && (out.size() >= limit))
				{
					break;
				}
			}
		}
		return out;
	}
}
