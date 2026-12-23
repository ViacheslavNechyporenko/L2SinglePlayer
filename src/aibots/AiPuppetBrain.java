/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Animated NPCs (ADR-0037, section 9; the second note of the architect, item 2; ADR-0038, section 5): the brain of a puppet for the time of
 * its service - two heirs of the core's AI and their thought (follow / stand / hit / guard / hit all around / help the owner), put on the
 * NPC and taken off. Body file: core calls allowed. Called only by the family (AiPuppet*.java; the other files of the module name only
 * AiPuppet).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.ai.AttackableAI;
import org.l2jmobius.gameserver.ai.CreatureAI;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.GrandBoss;
import org.l2jmobius.gameserver.entity.actor.instance.Guard;
import org.l2jmobius.gameserver.entity.actor.instance.RaidBoss;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.entity.spawns.Spawn;

/**
 * The first inheritance from a core class in the module (no hook):
 * <ul>
 * <li>{@link MobBrain} (every {@code Attackable}: monsters, town guards, raid bosses) extends {@code AttackableAI} - the core casts the AI
 * of an Attackable to it ({@code Attackable#reduceHate}); {@link FolkBrain} (the other NPCs) extends {@code CreatureAI};</li>
 * <li>the native thought (looking for targets, going home, the teleport to the spawn) is never called: the brain carries out the order of
 * the register ({@link AiPuppet.Puppet}) - hit the target of the order, else the foe that hit it, else a stranger monster by the order
 * (all around, near the guarded spot) or by the help of the owner (one that fights his side, else one he fights), else stand on the spot
 * or follow the owner;</li>
 * <li>in a fight a puppet casts the skills of its template by {@link AiPuppetSkills} (one target or itself), else it hits by hand; the
 * owner's "hit with a skill" comes first (no roll, no pause), a mass strike of his word on its way makes it stand (ADR-0039).</li>
 * </ul>
 * tools\puppet_test checks by the core's text that every override is declared in the parents with the same signature.
 */
final class AiPuppetBrain
{
	private static final Logger LOGGER = Logger.getLogger(AiPuppetBrain.class.getName());

	/** What the shared thought needs from a brain: the protected moves of the core's AI. */
	private interface Hands
	{
		/** {@code CreatureAI#maybeMoveToPawn}: {@code true} = still on the way. */
		boolean reach(Creature target, int range);

		/** The intention and the attack target the core sees. */
		void mark(Intention intention, Creature target);
	}

	private AiPuppetBrain()
	{
	}

	/** The brain of an {@code Attackable} on service. */
	private static final class MobBrain extends AttackableAI implements Hands
	{
		private final AiPuppet.Puppet _puppet;
		private final AtomicBoolean _thinking = new AtomicBoolean();

		MobBrain(Attackable npc, AiPuppet.Puppet puppet)
		{
			super(npc);
			_puppet = puppet;
		}

		@Override
		public void notifyActionThink()
		{
			thinkOnce(_thinking, _puppet);
		}

		/** The core's idle would detach this brain (AttackableAI#setIntentionIdle): only the move and the fight stop. */
		@Override
		public synchronized void setIntentionIdle()
		{
			stopFollow();
			clientStopMoving(null);
			clientStopAutoAttack();
			setAttackTarget(null);
			_intention = Intention.ACTIVE;
		}

		@Override
		public void notifyActionAttacked(WorldObject attacker)
		{
			struck(_puppet, attacker, true);
		}

		@Override
		public void notifyActionAggression(WorldObject target, int aggro)
		{
			struck(_puppet, target, false);
		}

		@Override
		public boolean reach(Creature target, int range)
		{
			return maybeMoveToPawn(target, range);
		}

		@Override
		public void mark(Intention intention, Creature target)
		{
			_intention = intention;
			setAttackTarget(target);
		}
	}

	/** The brain of any other NPC on service (its native CreatureAI does not think at all: the watch makes it think). */
	private static final class FolkBrain extends CreatureAI implements Hands
	{
		private final AiPuppet.Puppet _puppet;
		private final AtomicBoolean _thinking = new AtomicBoolean();

		FolkBrain(Npc npc, AiPuppet.Puppet puppet)
		{
			super(npc);
			_puppet = puppet;
		}

		@Override
		public void notifyActionThink()
		{
			thinkOnce(_thinking, _puppet);
		}

		@Override
		public void notifyActionAttacked(WorldObject attacker)
		{
			struck(_puppet, attacker, true);
		}

		@Override
		public void notifyActionAggression(WorldObject target, int aggro)
		{
			struck(_puppet, target, false);
		}

		@Override
		public boolean reach(Creature target, int range)
		{
			return maybeMoveToPawn(target, range);
		}

		@Override
		public void mark(Intention intention, Creature target)
		{
			_intention = intention;
			setAttackTarget(target);
		}
	}

	/** The kind of the NPC (its persona and its lines; an Attackable gets a {@link MobBrain}). */
	static AiPuppetTalk.Kind kindOf(Npc npc)
	{
		if (npc instanceof RaidBoss)
		{
			return AiPuppetTalk.Kind.RAID;
		}
		if (npc instanceof Guard)
		{
			return AiPuppetTalk.Kind.GUARD;
		}
		return (npc instanceof Attackable) ? AiPuppetTalk.Kind.MOB : AiPuppetTalk.Kind.MERCHANT;
	}

	/** A new brain for the puppet (not put on the NPC yet). */
	static CreatureAI create(AiPuppet.Puppet p)
	{
		return (p.npc instanceof Attackable mob) ? new MobBrain(mob, p) : new FolkBrain(p.npc, p);
	}

	/** The brain on the NPC, its own flags off, the brain in the core's thought manager (an Attackable). */
	static void install(AiPuppet.Puppet p)
	{
		final Npc npc = p.npc;
		npc.setAI(p.brain);
		npc.setRandomWalking(false);
		if (npc instanceof Attackable mob)
		{
			mob.setCanReturnToSpawnPoint(false);
			mob.clearAggroList();
		}
		p.brain.setIntentionActive(); // AttackableAI#setIntentionActive -> startAITask: the mob joins AttackableThinkTaskManager.
	}

	/**
	 * The native AI and the flags of before back; {@code home} - a live NPC with a spawn of its own (not summoned) goes back to it. A failed
	 * stop of the brain's task is only logged: the flags, the native AI and the way home do not depend on it (the record is already out of
	 * the register - nothing else would give them back). Should even the native AI fail to come back, the brain left on the NPC does nothing
	 * ({@link #think}: only a registered puppet thinks).
	 */
	static void remove(AiPuppet.Puppet p, boolean home)
	{
		final Npc npc = p.npc;
		final CreatureAI brain = p.brain;
		try
		{
			if (brain != null)
			{
				brain.stopAITask();
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiPuppet: stopping the brain of " + npc.getName() + " failed", e);
		}
		finally
		{
			npc.setRandomWalking(p.randomWalk);
			if (npc instanceof Attackable mob)
			{
				mob.setCanReturnToSpawnPoint(p.canReturn);
				mob.clearAggroList();
			}
			try
			{
				npc.setAI(null); // The next getAI() makes the native one (Creature#getAI -> initAI); setAI stops an AttackableAI's task again.
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiPuppet: the native AI of " + npc.getName() + " could not be given back", e);
			}
		}
		npc.setWalking();
		final Spawn spawn = npc.getSpawn();
		if (home && !p.summoned && (spawn != null) && !npc.isDead() && npc.isSpawned())
		{
			final int heading = (spawn.getHeading() >= 0) ? spawn.getHeading() : p.heading;
			npc.teleToLocation(new Location(spawn.getX(), spawn.getY(), spawn.getZ(), heading, npc.getInstanceId()));
			npc.setHeading(heading);
		}
	}

	/** One thought at a time per brain (the core's manager, the watch and the core's events all call it). */
	private static void thinkOnce(AtomicBoolean thinking, AiPuppet.Puppet p)
	{
		if (!thinking.compareAndSet(false, true))
		{
			return;
		}
		try
		{
			think(p);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiPuppet: the thought of " + p.npc.getName() + " failed", e);
		}
		finally
		{
			thinking.set(false);
		}
	}

	/**
	 * The thought: the target of the order, else the foe that hit it, else a stranger monster the order or the help finds; no target - stand on
	 * the spot (standing, guarding) or follow the owner.
	 */
	private static void think(AiPuppet.Puppet p)
	{
		final Npc npc = p.npc;
		final CreatureAI ai = p.brain;
		final Player owner = World.getPlayer(p.owner);
		if ((ai == null) || (owner == null) || !p.owner.equalsIgnoreCase(AiPuppet.ownerOf(npc.getObjectId())) || npc.isDead() || !npc.isSpawned() || npc.isTeleporting())
		{
			return;
		}
		if (System.currentTimeMillis() < p.massUntil)
		{
			return; // A mass strike of the owner's word is on its way (AiPuppetSkills.castMass): it stands until the skill lands.
		}
		final Creature foe = p.foe;
		if ((foe != null) && (foe.isDead() || !foe.isSpawned() || (npc.calculateDistance3D(foe) > AiPuppetTalk.FOE_RANGE)))
		{
			p.foe = null;
		}
		else if (foe != null)
		{
			final AiPuppetTalk.Side side = side(p, foe, owner);
			if (side != AiPuppetTalk.Side.STRANGER)
			{
				p.foe = null; // Joined the owner's party, took his service, or a live player: not a foe any more.
				AiPuppet.dbg(p, foe.getName() + " is " + side + " now - not answered");
			}
		}
		Creature target = (p.order == AiPuppetTalk.Order.ATTACK) ? p.target : null;
		if ((p.order == AiPuppetTalk.Order.ATTACK) && ((target == null) || target.isDead() || !target.isSpawned()))
		{
			p.set(AiPuppetTalk.Order.FOLLOW, null, null);
			target = null;
			AiPuppet.dbg(p, "the target is down - following again");
		}
		target = (target == null) ? p.foe : target;
		target = (target == null) ? seek(p, owner) : target;
		if (realEpic(target))
		{
			// The last lock: whatever path brought a real epic boss here, it is neither hit nor cast at.
			AiPuppet.dbg(p, target.getName() + " is a real epic boss - never a target");
			forget(p, target);
			target = null;
		}
		if ((target != null) && !stranger(p, target))
		{
			// The lock of the side (ADR-0039): a target that became the owner's side (or is a live player) after the order is not hit by hand
			// either (the casts check it themselves).
			AiPuppet.dbg(p, target.getName() + " is not a stranger now - not hit");
			forget(p, target);
			target = null;
		}
		final Hands hands = (Hands) ai;
		if (target != null)
		{
			p.fighting = true;
			hands.mark(Intention.ATTACK, target);
			if (npc.isCastingNow())
			{
				return;
			}
			final int ordered = AiPuppetSkills.castOrdered(p, target); // The owner's "hit with a skill": no roll, no pause; far - walk to the cast range.
			if ((ordered == AiPuppetSkills.ORDER_CAST) || ((ordered > 0) && hands.reach(target, ordered)))
			{
				return;
			}
			if (AiPuppetSkills.tryCast(p, target))
			{
				return;
			}
			if (!hands.reach(target, npc.getPhysicalAttackRange()))
			{
				ai.clientStopMoving(null);
				npc.doAttack(target);
			}
			return;
		}
		if (p.fighting)
		{
			p.fighting = false;
			ai.stopFollow();
			ai.clientStopAutoAttack();
		}
		hands.mark(Intention.ACTIVE, null);
		final Location spot = p.stay;
		if (npc.isMovementDisabled())
		{
			return;
		}
		if ((p.order == AiPuppetTalk.Order.STAY) || (p.order == AiPuppetTalk.Order.GUARD))
		{
			if ((spot != null) && !npc.isMoving() && (npc.calculateDistance3D(spot) > AiPuppetTalk.STAY_SLACK))
			{
				ai.moveTo(spot);
			}
		}
		else if (npc.calculateDistance3D(owner) > AiPuppetTalk.FOLLOW_NEAR)
		{
			ai.moveToPawn(owner, AiPuppetTalk.FOLLOW_OFFSET);
		}
	}

	/** A target that may not be hit is dropped: the foe, the order to hit it (following again), the kept target of the order. */
	private static void forget(AiPuppet.Puppet p, Creature target)
	{
		if (p.foe == target)
		{
			p.foe = null;
		}
		if (p.order == AiPuppetTalk.Order.ATTACK)
		{
			p.set(AiPuppetTalk.Order.FOLLOW, null, null);
		}
		else if (p.target == target)
		{
			p.target = null;
		}
	}

	/**
	 * A target the order or the help finds: all around - the kept one, else the nearest stranger monster (none - following again);
	 * guarding - the kept one while near the spot, else a stranger monster that came near it; else, helping - a monster that fights the
	 * owner's side, else the one he fights himself.
	 */
	private static Creature seek(AiPuppet.Puppet p, Player owner)
	{
		final Npc npc = p.npc;
		switch (p.order)
		{
			case ALL:
			{
				final Creature kept = p.target;
				if (foe(p, kept, owner) && (npc.calculateDistance3D(kept) <= AiPuppetTalk.ALL_RANGE))
				{
					return kept;
				}
				final Creature next = pick(p, owner, null, AiPuppetTalk.ALL_RANGE, false);
				if (next == null)
				{
					p.set(AiPuppetTalk.Order.FOLLOW, null, null);
					AiPuppet.dbg(p, "nobody left around - following again");
				}
				else
				{
					p.target = next;
					AiPuppet.dbg(p, "all around: " + next.getName());
				}
				return next;
			}
			case GUARD:
			{
				final Location spot = p.stay;
				final Creature kept = p.target;
				if ((spot == null) || (foe(p, kept, owner) && (kept.calculateDistance3D(spot) <= AiPuppetTalk.GUARD_CHASE)))
				{
					return (spot == null) ? null : kept;
				}
				final Creature next = pick(p, owner, spot, AiPuppetTalk.GUARD_RADIUS, false);
				p.target = next;
				if (next != null)
				{
					AiPuppet.dbg(p, "guarding: " + next.getName() + " came near");
				}
				return next;
			}
			case ATTACK:
			{
				return null;
			}
			default:
			{
				return (p.assist && canFight(npc)) ? pick(p, owner, null, AiPuppetTalk.ASSIST_RANGE, true) : null;
			}
		}
	}

	/**
	 * The monster around by the pure rules of {@link AiPuppetActs}: {@code help} - {@link AiPuppetActs#assist}, else the nearest foe.
	 * @param spot the distances from it ({@code null} - from the puppet)
	 */
	static Creature pick(AiPuppet.Puppet p, Player owner, Location spot, int range, boolean help)
	{
		final Npc npc = p.npc;
		final int radius = (spot == null) ? range : (int) npc.calculateDistance3D(spot) + range;
		final List<Creature> found = World.getVisibleObjectsInRange(npc, Creature.class, radius);
		final List<AiPuppetActs.Near> near = new ArrayList<>(found.size());
		for (Creature c : found)
		{
			near.add(facts(p, owner, c, (spot == null) ? npc.calculateDistance3D(c) : c.calculateDistance3D(spot), help));
		}
		final int at = help ? AiPuppetActs.assist(near, range) : AiPuppetActs.nearest(near, range);
		if ((at >= 0) && help)
		{
			AiPuppet.dbg(p, "helping " + p.owner + ": " + found.get(at).getName() + (near.get(at).hitsOwnSide() ? " fights his side" : " - he fights it"));
		}
		return (at < 0) ? null : found.get(at);
	}

	/** The facts of a creature near the puppet: a monster (not a puppet of anybody), a stranger, whom it fights, does the owner fight it. */
	private static AiPuppetActs.Near facts(AiPuppet.Puppet p, Player owner, Creature c, double distance, boolean help)
	{
		final boolean monster = c.isMonster() && !realEpic(c) && (AiPuppet.ownerOf(c.getObjectId()) == null);
		if (!monster)
		{
			return new AiPuppetActs.Near(distance, false, false, false, false, false);
		}
		final boolean stranger = side(p, c, owner) == AiPuppetTalk.Side.STRANGER;
		final boolean alive = !c.isDead() && c.isSpawned();
		boolean hitsOwn = false;
		boolean ownerHits = false;
		if (help && stranger && alive)
		{
			final Creature victim = AiBot.victimOf(c);
			hitsOwn = (victim != null) && ((victim == p.npc) || (side(p, victim, owner) == AiPuppetTalk.Side.OWN));
			ownerHits = ownerAttacks(owner, c);
		}
		return new AiPuppetActs.Near(distance, stranger, alive, true, hitsOwn, ownerHits);
	}

	/** The owner fights the creature himself: it is his target and he is in its hate list, or his AI attacks it. */
	static boolean ownerAttacks(Player owner, Creature c)
	{
		if ((owner == null) || (owner.getTarget() != c))
		{
			return false;
		}
		return ((c instanceof Attackable mob) && mob.isInAggroList(owner)) || (AiBot.victimOf(owner) == c);
	}

	/** A live stranger monster (not a puppet of anybody): a target to keep for the order. */
	private static boolean foe(AiPuppet.Puppet p, Creature c, Player owner)
	{
		return (c != null) && !c.isDead() && c.isSpawned() && c.isMonster() && !realEpic(c) && (AiPuppet.ownerOf(c.getObjectId()) == null) && (side(p, c, owner) == AiPuppetTalk.Side.STRANGER);
	}

	/**
	 * A real epic boss (the core's {@code GrandBoss}, a {@code Monster}): never a target of a puppet on any path (CLAUDE.md 2.3: no power
	 * touches it). Its doubles (50200-50209) are plain {@code Monster}s - they may be hit.
	 */
	static boolean realEpic(Creature c)
	{
		return c instanceof GrandBoss;
	}

	/** An NPC that can fight on its own: a monster or a guard, or a town NPC whose template has an attack (ADR-0038: the help). */
	static boolean canFight(Npc npc)
	{
		return (npc instanceof Attackable) || (npc.getTemplate().getBasePAtk() > 0);
	}

	/**
	 * A hit (or aggression) against a puppet: the owner's side and a live player (with his summon) are never answered
	 * ({@link AiPuppetTalk#side}); a stranger's hit is - as a mob answers; aggression - only of a non-playable.
	 */
	private static void struck(AiPuppet.Puppet p, WorldObject by, boolean hit)
	{
		final Creature c = (by == null) ? null : by.asCreature();
		if ((c == null) || (c == p.npc) || c.isDead() || (!hit && c.isPlayable()) || (p.foe != null) || realEpic(c))
		{
			return; // A real epic boss that touched a puppet (a mass hit) is not answered.
		}
		final AiPuppetTalk.Side side = side(p, c, World.getPlayer(p.owner));
		if (side != AiPuppetTalk.Side.STRANGER)
		{
			return;
		}
		p.foe = c;
		AiPuppet.dbg(p, (hit ? "hit by " : "aggression of ") + c.getName() + " - answering");
	}

	/** Neither the owner's side nor a live player (with his summon): a creature the puppet may hit or cast at. */
	static boolean stranger(AiPuppet.Puppet p, Creature c)
	{
		// ADR-0097: the very target the owner's director named for a scene (AiPuppet.Puppet#scene) is hit whoever it is; a real epic boss is locked apart.
		return ((c != null) && (c == p.scene)) || (side(p, c, World.getPlayer(p.owner)) == AiPuppetTalk.Side.STRANGER);
	}

	/** The owner's side: him, his companions on service, the members of his party, the summons of them all, his other puppets. */
	static boolean ownerSide(AiPuppet.Puppet p, Creature c)
	{
		return side(p, c, World.getPlayer(p.owner)) == AiPuppetTalk.Side.OWN;
	}

	/** Where the creature stands to the puppet's owner ({@code owner} - him in the world, {@code null} offline: no party known). */
	private static AiPuppetTalk.Side side(AiPuppet.Puppet p, Creature c, Player owner)
	{
		return AiPuppetTalk.side(p.owner, striker(c, owner));
	}

	/** The facts of a creature for {@link AiPuppetTalk#side}: of a summon - of its master. */
	private static AiPuppetTalk.Striker striker(Creature c, Player owner)
	{
		if (!c.isPlayable())
		{
			return new AiPuppetTalk.Striker(false, null, false, null, false, AiPuppet.ownerOf(c.getObjectId()));
		}
		final Player person = c.isPlayer() ? c.asPlayer() : (c.isSummon() ? c.asSummon().getOwner() : null);
		if (person == null)
		{
			return new AiPuppetTalk.Striker(true, null, false, null, false, null);
		}
		final String name = person.getName();
		final boolean bot = AiBotManager.getInstance().isBot(person);
		final String serves = (bot && AiCompanion.serving(name)) ? AiCompanion.owner(name) : null;
		final Party party = (owner == null) ? null : owner.getParty();
		final boolean inParty = (party != null) && party.getMembers().contains(person);
		return new AiPuppetTalk.Striker(true, name, bot, serves, inParty, null);
	}
}
