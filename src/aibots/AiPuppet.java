/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Animated NPCs, monsters and raid bosses (ADR-0037, section 9; the second note of the architect, item 2): in the mode of powers a live
 * player's "Valar Morghulis" with an NPC targeted makes it his puppet - it follows him, stands, hits his target, comes, says words, goes
 * home, and answers his lines through the local model; ADR-0038: the model picks an act too, the puppet helps in a fight with its skills,
 * an epic boss comes as its double. Body file: core calls allowed (the AI of the NPC, its flags, teleports). The facade of the family.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.CreatureAI;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Tower;
import org.l2jmobius.gameserver.entity.actor.instance.Artefact;
import org.l2jmobius.gameserver.entity.actor.instance.Chest;
import org.l2jmobius.gameserver.entity.actor.instance.Decoy;
import org.l2jmobius.gameserver.entity.actor.instance.Defender;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.entity.actor.instance.EffectPoint;
import org.l2jmobius.gameserver.entity.actor.instance.FeedableBeast;
import org.l2jmobius.gameserver.entity.actor.instance.Fence;
import org.l2jmobius.gameserver.entity.actor.instance.FestivalGuide;
import org.l2jmobius.gameserver.entity.actor.instance.FestivalMonster;
import org.l2jmobius.gameserver.entity.actor.instance.GrandBoss;
import org.l2jmobius.gameserver.entity.actor.instance.QuestGuard;
import org.l2jmobius.gameserver.entity.actor.instance.RaidBoss;
import org.l2jmobius.gameserver.entity.actor.instance.RiftInvader;
import org.l2jmobius.gameserver.entity.actor.instance.SiegeFlag;
import org.l2jmobius.gameserver.entity.actor.instance.StaticObject;
import org.l2jmobius.gameserver.entity.actor.instance.TamedBeast;
import org.l2jmobius.gameserver.entity.actor.instance.Trap;
import org.l2jmobius.gameserver.managers.WalkingManager;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * A puppet is not a bot: no bag, no professions, no supplies - a register in memory and a small brain of its own for the time of the
 * service ({@link AiPuppetBrain}: it carries out the order of the register - follow / stand / hit / guard / all around, and helps the
 * owner). The family is AiPuppet (the register, the watch, the facade), AiPuppetChat (the chat, the commands, the acts, the talk),
 * AiPuppetBrain, AiPuppetSkills, AiPuppetEpic (the doubles of the epic bosses), AiPuppetTalk and AiPuppetActs (words and rules); the
 * other files of the module call only AiPuppet:
 * <ul>
 * <li>a watch every {@value AiPuppetTalk#TICK_MS} ms while there are puppets: an AI set back by the core is set again, the dead and the
 * gone leave the register, a puppet left behind is teleported to its owner, the owner gone - it goes home;</li>
 * <li>the mode of powers off (or a restart) - every puppet goes home: the native AI, the flags of before, the spawn point;</li>
 * <li>an epic double never goes home: at any end of its service it leaves the world ({@link AiPuppetEpic#vanish}).</li>
 * </ul>
 * A puppet has a temper of {@link AiTemper} for the time of its service (an epic double - {@code AiTemper.epic()}): its lines of service,
 * of consent, of farewell, and the block of the prompt; forgotten when it leaves.
 * The words and the rules are {@link AiPuppetTalk}; tools\puppet_test checks them and the parents of the brains by the core's text.
 */
final class AiPuppet
{
	private static final Logger LOGGER = Logger.getLogger(AiPuppet.class.getName());

	/** What never becomes a puppet: the class of the target -> the reason (Door, StaticObject, Fence, Decoy are not NPCs in this core). */
	private static final List<Map.Entry<Class<?>, String>> REFUSED = List.of( //
		Map.entry(GrandBoss.class, AiPuppetTalk.WHY_EPIC), // Its place is kept in the base and read by the scripts at the start (ADR-0037 11.7).
		Map.entry(Defender.class, AiPuppetTalk.WHY_SIEGE), //
		Map.entry(Tower.class, AiPuppetTalk.WHY_SIEGE_THING), // ControlTower, FlameTower.
		Map.entry(Artefact.class, AiPuppetTalk.WHY_SIEGE_THING), //
		Map.entry(SiegeFlag.class, AiPuppetTalk.WHY_SIEGE_THING), //
		Map.entry(Trap.class, AiPuppetTalk.WHY_NOT_ALIVE), //
		Map.entry(EffectPoint.class, AiPuppetTalk.WHY_NOT_ALIVE), //
		Map.entry(TamedBeast.class, AiPuppetTalk.WHY_BEAST), //
		Map.entry(FeedableBeast.class, AiPuppetTalk.WHY_BEAST), //
		Map.entry(FestivalMonster.class, AiPuppetTalk.WHY_FESTIVAL), //
		Map.entry(FestivalGuide.class, AiPuppetTalk.WHY_FESTIVAL), //
		Map.entry(RiftInvader.class, AiPuppetTalk.WHY_RIFT), //
		Map.entry(QuestGuard.class, AiPuppetTalk.WHY_QUEST), //
		Map.entry(Chest.class, AiPuppetTalk.WHY_CHEST), //
		Map.entry(Door.class, AiPuppetTalk.WHY_DOOR), //
		Map.entry(StaticObject.class, AiPuppetTalk.WHY_NOT_ALIVE), //
		Map.entry(Fence.class, AiPuppetTalk.WHY_NOT_ALIVE), //
		Map.entry(Decoy.class, AiPuppetTalk.WHY_DECOY));

	/** The facts of one puppet (the register's record). */
	static final class Puppet
	{
		final Npc npc;
		final String owner;
		final AiPuppetTalk.Kind kind;
		final boolean raid;
		/** Summoned by a power: no home to go back to. */
		final boolean summoned;
		final boolean canReturn;
		final boolean randomWalk;
		final int heading;
		/** The double of an epic boss (ADR-0038): refuses a third of the orders, leaves the world when let go. */
		final boolean epic;
		/** Its temper for the time of the service ({@code null} - the ready lines of the kind). */
		final AiTemper.Temper temper;
		volatile CreatureAI brain;
		volatile AiPuppetTalk.Order order = AiPuppetTalk.Order.FOLLOW;
		volatile Creature target;
		volatile Location stay;
		/** ADR-0097: the target the owner's director named for a scene (AiPuppetScene) - hit whoever it is, but a real epic boss; a new order drops it. */
		volatile Creature scene;
		/** Who hit it (answered before the order goes on). */
		volatile Creature foe;
		volatile boolean fighting;
		/** Helps the owner in a fight by itself (on by default; "не лезь" / "помогай"). */
		volatile boolean assist = true;
		/** The time of its last cast, ms ({@link AiPuppetSkills}). */
		volatile long castAt;
		/** The owner's "hit with a skill" (ADR-0039): the time of the order, ms; 0 - none ({@link AiPuppetSkills#castOrdered}, {@value AiPuppetSkills#CAST_ORDER_MS} ms). */
		volatile long castOrderAt;
		/** The time its last mass strike began, ms ({@link AiPuppetSkills#castMass}). */
		volatile long massAt;
		/** A mass strike is on its way until this time, ms: the brain stands and waits ({@link AiPuppetSkills#castMass}). */
		volatile long massUntil;

		Puppet(Npc npc, String owner, boolean summoned, boolean epic)
		{
			this.npc = npc;
			this.owner = owner;
			this.epic = epic;
			this.kind = epic ? AiPuppetTalk.Kind.EPIC : AiPuppetBrain.kindOf(npc);
			this.temper = epic ? AiTemper.epic() : AiTemper.pick(who(npc), owner, temperKind(this.kind));
			this.raid = npc instanceof RaidBoss;
			this.summoned = summoned;
			this.canReturn = (npc instanceof Attackable mob) && mob.canReturnToSpawnPoint();
			this.randomWalk = npc.isRandomWalkingEnabled();
			this.heading = npc.getHeading();
		}

		void set(AiPuppetTalk.Order newOrder, Creature newTarget, Location spot)
		{
			foe = null;
			scene = null;
			castOrderAt = 0; // A new order drops "hit with a skill" (the skill order sets it after this).
			target = newTarget;
			stay = spot;
			order = newOrder;
		}
	}

	/** NPC object id -> the puppet. */
	private static final Map<Integer, Puppet> PUPPETS = new ConcurrentHashMap<>();
	/** Guards the register's changes and the watch task. */
	private static final Object LOCK = new Object();
	private static final AtomicBoolean LISTENING = new AtomicBoolean();
	private static ScheduledFuture<?> _watch;

	private AiPuppet()
	{
	}

	// ---------------------------------------------------------------- the register

	/**
	 * Takes the NPC into the service of a live player (the mode of powers on).
	 * @return {@code null} - taken, else the reason (Russian)
	 */
	static String take(Player owner, Npc npc)
	{
		return take(owner, npc, false);
	}

	/** Takes the NPC (an epic double: {@code epic}, no refusal by class - it is a monster of the overlay). */
	private static String take(Player owner, Npc npc, boolean epic)
	{
		if ((owner == null) || (npc == null))
		{
			return AiPuppetTalk.WHY_NO_TARGET;
		}
		if (AiBotManager.getInstance().isBot(owner))
		{
			return AiPuppetTalk.WHY_LIVE_ONLY;
		}
		if (!AiCompanion.powers())
		{
			return AiPuppetTalk.WHY_POWERS;
		}
		final String why = refusal(npc);
		if (why != null)
		{
			return why;
		}
		listen();
		final Puppet p;
		synchronized (LOCK)
		{
			final Puppet had = PUPPETS.get(npc.getObjectId());
			if (had != null)
			{
				return had.owner.equalsIgnoreCase(owner.getName()) ? AiPuppetTalk.WHY_YOURS : String.format(AiPuppetTalk.WHY_TAKEN, had.owner);
			}
			final String limit = limit(owner.getName(), npc instanceof RaidBoss, epic);
			if (limit != null)
			{
				return limit;
			}
			p = new Puppet(npc, owner.getName(), epic || AiPowersBody.spawned().contains(npc), epic);
			p.brain = AiPuppetBrain.create(p);
			PUPPETS.put(npc.getObjectId(), p);
			if (_watch == null)
			{
				_watch = ThreadPool.scheduleAtFixedRate(AiPuppet::watch, AiPuppetTalk.TICK_MS, AiPuppetTalk.TICK_MS);
			}
		}
		try
		{
			npc.abortAttack();
			npc.setTarget(null);
			npc.setRunning();
			AiPuppetBrain.install(p);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiPuppet: cannot animate " + npc.getName(), e);
			drop(p, false, "the brain could not be set");
			return AiPuppetTalk.WHY_FAILED;
		}
		dbg(p, "TAKEN " + npc.getName() + " (" + npc.getId() + ", " + p.kind + (p.summoned ? ", summoned" : "") + ") at " + npc.getX() + "," + npc.getY() + "," + npc.getZ());
		return null;
	}

	/** The limit of the owner for one more puppet ({@code null} - may take). */
	private static String limit(String owner, boolean raid, boolean epic)
	{
		final List<Puppet> his = mine(owner);
		return AiPuppetTalk.limit(his.size(), (int) his.stream().filter(q -> q.raid).count(), raid, (int) his.stream().filter(q -> q.epic).count(), epic);
	}

	/** Why the target cannot be a puppet, or {@code null} (a player or a bot - {@code null} too: not a thing of this class). */
	static String refusal(WorldObject target)
	{
		for (Map.Entry<Class<?>, String> refused : REFUSED)
		{
			if (refused.getKey().isInstance(target))
			{
				return refused.getValue();
			}
		}
		if (!(target instanceof Npc npc))
		{
			return null;
		}
		if (npc.isPlayable())
		{
			return AiPuppetTalk.WHY_NOT_ALIVE;
		}
		if (npc.isDead() || !npc.isSpawned() || npc.isDecayed())
		{
			return AiPuppetTalk.WHY_DEAD;
		}
		if (npc.isWalker() || WalkingManager.getInstance().isTargeted(npc))
		{
			return AiPuppetTalk.WHY_WALKER;
		}
		return npc.isRaidMinion() ? AiPuppetTalk.WHY_MINION : null;
	}

	/**
	 * Out of the register: the native AI and the flags back; {@code home} - a live NPC with a spawn of its own goes back to it; the temper
	 * forgotten; an epic double leaves the world.
	 */
	private static void drop(Puppet p, boolean home, String why)
	{
		final Npc npc = p.npc;
		synchronized (LOCK)
		{
			if (!PUPPETS.remove(npc.getObjectId(), p))
			{
				return;
			}
		}
		AiPuppetChat.forget(npc.getObjectId());
		if (!p.epic)
		{
			AiTemper.forget(who(npc), p.owner);
		}
		try
		{
			AiPuppetBrain.remove(p, home);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiPuppet: cannot let " + npc.getName() + " go", e);
		}
		if (p.epic)
		{
			AiPuppetEpic.vanish(npc);
		}
		dbg(p, "RELEASED " + npc.getName() + " (" + why + ")" + (p.epic ? " - the double left the world" : ((home && !p.summoned) ? " - home" : " - stays")));
	}

	/** Released by the owner's word: a farewell, then home. @return the farewell */
	static String letGo(Puppet p, String why)
	{
		return letGo(p, why, true);
	}

	/** Released: {@code bye} - a farewell first (its temper's, else of its kind; "" when not said), then home. @return the farewell */
	static String letGo(Puppet p, String why, boolean bye)
	{
		final String line = bye ? AiPuppetActs.line((p.temper == null) ? null : p.temper.bye(), AiPuppetTalk.byeLines(p.kind), Rnd.get(16)) : "";
		if (bye && !p.npc.isDead() && p.npc.isSpawned())
		{
			AiPuppetChat.speak(p.npc, line);
		}
		drop(p, true, why);
		return line;
	}

	/** The mode of powers is off: every puppet goes home. */
	private static void listen()
	{
		if (LISTENING.compareAndSet(false, true))
		{
			AiCompanion.onPowersOff(() ->
			{
				for (Puppet p : List.copyOf(PUPPETS.values()))
				{
					try
					{
						letGo(p, "the mode of powers is off");
					}
					catch (Exception e)
					{
						LOGGER.log(Level.WARNING, "AiPuppet: the release of " + p.npc.getName() + " failed", e);
					}
				}
			});
		}
	}

	// ---------------------------------------------------------------- the watch

	private static void watch()
	{
		if (PUPPETS.isEmpty())
		{
			synchronized (LOCK)
			{
				if (PUPPETS.isEmpty() && (_watch != null))
				{
					_watch.cancel(false);
					_watch = null;
				}
			}
			return;
		}
		for (Puppet p : List.copyOf(PUPPETS.values()))
		{
			try
			{
				watch(p);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiPuppet: the watch of " + p.npc.getName() + " failed", e);
			}
		}
	}

	private static void watch(Puppet p)
	{
		final Npc npc = p.npc;
		if (npc.isTeleporting())
		{
			return;
		}
		if (npc.isDead() || !npc.isSpawned() || npc.isDecayed())
		{
			drop(p, false, "dead or gone");
			return;
		}
		final Player owner = World.getPlayer(p.owner);
		if ((owner == null) || !owner.isOnline())
		{
			drop(p, true, "the owner left the game");
			return;
		}
		if (npc.getAI() != p.brain)
		{
			AiPuppetBrain.install(p);
			dbg(p, "the core set another AI - the brain is back");
		}
		final double distance = npc.calculateDistance3D(owner);
		switch (AiPuppetTalk.watch(p.order, distance, npc.isMovementDisabled()))
		{
			case RELEASE:
			{
				drop(p, true, "the owner went " + (int) distance + " away");
				return;
			}
			case TELEPORT:
			{
				p.foe = null;
				npc.teleToLocation(owner, AiPuppetTalk.TELEPORT_OFFSET);
				dbg(p, "left " + (int) distance + " behind - teleported to " + p.owner);
				return;
			}
			case FOLLOW_AGAIN:
			{
				p.set(AiPuppetTalk.Order.FOLLOW, null, null);
				break;
			}
			default:
			{
				break;
			}
		}
		p.brain.notifyActionThink();
	}

	// ---------------------------------------------------------------- the family

	/** The puppet of this NPC object id, or {@code null}. */
	static Puppet puppet(int objectId)
	{
		return PUPPETS.get(objectId);
	}

	/** The key of a puppet's temper: the NPC's name and object id (one NPC, one temper). */
	static String who(Npc npc)
	{
		return npc.getName() + "#" + npc.getObjectId();
	}

	/** The kind of the temper library (AiTemper.pick): a town NPC, a monster, a raid boss. */
	static String temperKind(AiPuppetTalk.Kind kind)
	{
		return switch (kind)
		{
			case MOB -> "mob";
			case RAID, EPIC -> "raid";
			default -> "npc";
		};
	}

	static List<Puppet> mine(String owner)
	{
		final List<Puppet> out = new ArrayList<>();
		for (Puppet p : PUPPETS.values())
		{
			if (p.owner.equalsIgnoreCase(owner))
			{
				out.add(p);
			}
		}
		return out;
	}

	private static List<String> names(List<Puppet> puppets)
	{
		return puppets.stream().map(p -> p.npc.getName()).toList();
	}

	/** His puppet by the name (any case, else by consonants), or {@code null}. */
	static Puppet byName(String owner, String npcName)
	{
		final List<Puppet> his = (owner == null) ? List.of() : mine(owner);
		final int at = AiPuppetTalk.named(names(his), npcName);
		return (at < 0) ? null : his.get(at);
	}

	// ---------------------------------------------------------------- for the neighbours (voice, powers, the page)

	/** Lets every puppet of the owner go home. @return how many */
	static int releaseAll(String ownerName)
	{
		final List<Puppet> his = (ownerName == null) ? List.of() : mine(ownerName);
		for (Puppet p : his)
		{
			letGo(p, "released by " + ownerName);
		}
		return his.size();
	}

	/** Lets the named puppet of the owner go home. @return {@code false} - no such puppet */
	static boolean release(String ownerName, String npcName)
	{
		final Puppet p = byName(ownerName, npcName);
		if (p != null)
		{
			letGo(p, "released by " + ownerName);
		}
		return p != null;
	}

	/** What came of an order: {@code done} - the puppet carried it out; {@code say} - Russian ("Gremlin: Иду за тобой." or the reason). */
	record Done(boolean done, String say)
	{
	}

	/** An order in the owner's name (the power "order"): his puppet by the name, or an NPC summoned for him (taken by it). */
	static Done order(Player owner, String npcName, String commandText)
	{
		return AiPuppetChat.order(owner, npcName, commandText);
	}

	/** The named puppet of the owner says the words. @return {@code false} - no such puppet or no words */
	static boolean say(String ownerName, String npcName, String text)
	{
		return AiPuppetChat.say(ownerName, npcName, text);
	}

	/**
	 * AiBotManager chat of live players (before the companions' phrases): see {@link AiPuppetChat#onChat}.
	 * @return {@code true} = handled
	 */
	/** ADR-0097: an actor of the director's scene ({@link AiPuppetScene#actor}). */
	static String actor(AiBot bot, AiAgentRun.Right right, String asker, String said, Player me, String name, String what, String arg)
	{
		return AiPuppetScene.actor(bot, right, asker, said, me, name, what, arg);
	}

	/** How many puppets one owner holds at once. */
	static int maxPerOwner()
	{
		return AiPuppetTalk.MAX_PER_OWNER;
	}

	static boolean onChat(Player sender, ChatType type, Player target, String text)
	{
		return AiPuppetChat.onChat(sender, type, target, text);
	}

	/** The line is addressed to a puppet of the sender or to an NPC summoned for him (no action; the voice input asks where to send it). */
	static boolean claims(Player sender, String text)
	{
		return AiPuppetChat.claims(sender, text);
	}

	// ---------------------------------------------------------------- the epic doubles (ADR-0038)

	/**
	 * The double of the epic boss appears by the owner and takes his service at once (the mode of powers on, a live player, one epic within
	 * his three); the real boss is not touched.
	 * @return {@code null} - done (the double said its line of service), else the reason (Russian)
	 */
	static String incarnate(Player owner, int epicNpcId)
	{
		if (owner == null)
		{
			return AiPuppetTalk.WHY_NO_TARGET;
		}
		if (AiBotManager.getInstance().isBot(owner))
		{
			return AiPuppetTalk.WHY_LIVE_ONLY;
		}
		if (!AiCompanion.powers())
		{
			return AiPuppetTalk.WHY_POWERS;
		}
		final String limit = limit(owner.getName(), false, true);
		if (limit != null)
		{
			return limit;
		}
		final AiPuppetEpic.Made made = AiPuppetEpic.spawn(owner, epicNpcId);
		if (made.npc() == null)
		{
			return made.why();
		}
		final String why = take(owner, made.npc(), true);
		final Puppet p = PUPPETS.get(made.npc().getObjectId());
		if ((why != null) || (p == null))
		{
			AiPuppetEpic.vanish(made.npc());
			return (why != null) ? why : AiPuppetTalk.WHY_FAILED;
		}
		AiPuppetChat.speak(p.npc, AiPuppetActs.line((p.temper == null) ? null : p.temper.serve(), AiPuppetTalk.serveLines(p.kind), Rnd.get(16)));
		dbg(p, "INCARNATED " + p.npc.getName() + " (" + p.npc.getId() + ") for the epic " + epicNpcId);
		return null;
	}

	/** The id of the double of this epic boss (or its namesake), 0 - none. */
	static int epicDouble(int npcId)
	{
		return AiPuppetEpic.doubleOf(npcId);
	}

	/**
	 * The epic ids of the doubles' map the text names - the exact English name or a Russian / transliterated root («Антарас»,
	 * «королеву муравьёв», «antaras»); a boss with its namesakes, in the file's order; none - an empty list. Whether each has a double:
	 * {@link #epicDouble}.
	 */
	static List<Integer> epicsByName(String text)
	{
		return AiPuppetEpic.named(text);
	}

	/** {@code //aibot reload}: reads the map of the epic doubles again (the doubles and their names; doubles in the world stay). */
	static void reloadDoubles()
	{
		AiPuppetEpic.load();
	}

	/** One puppet of an owner for the banter of the companions. */
	record Card(String name, String kind, String temper, int objectId)
	{
	}

	/** The puppets of the owner (alive, in the world): name, kind (lower case), the temper's name ("" - none), the NPC object id. */
	static List<Card> cards(String owner)
	{
		final List<Card> out = new ArrayList<>();
		for (Puppet p : (owner == null) ? List.<Puppet> of() : mine(owner))
		{
			if (!p.npc.isDead() && p.npc.isSpawned())
			{
				out.add(new Card(p.npc.getName(), p.kind.name().toLowerCase(Locale.ROOT), (p.temper == null) ? "" : p.temper.name(), p.npc.getObjectId()));
			}
		}
		return out;
	}

	/** {@code [{"name","id","owner","order","kind","temper"}]}: id - the NPC template id, temper - its name ("" - none). */
	static String statusJson()
	{
		final List<AiPuppetTalk.Row> rows = new ArrayList<>();
		for (Puppet p : PUPPETS.values())
		{
			rows.add(new AiPuppetTalk.Row(p.npc.getName(), p.npc.getId(), p.owner, p.order.name(), p.kind.name(), (p.temper == null) ? "" : p.temper.name()));
		}
		return AiPuppetTalk.statusJson(rows);
	}

	/** For the other files: a real epic boss - never a target (AiPuppetBrain#realEpic). */
	static boolean realEpic(Creature c)
	{
		return AiPuppetBrain.realEpic(c);
	}

	/** The owner of the puppet with this NPC object id, or {@code null} (AiPuppetBrain: "his other puppets"). */
	static String ownerOf(int objectId)
	{
		final Puppet p = PUPPETS.get(objectId);
		return (p == null) ? null : p.owner;
	}

	static void dbg(Puppet p, String text)
	{
		if (AiDebugLog.on(p.owner))
		{
			AiDebugLog.log(p.owner, "PUPPET", text);
		}
	}
}
