/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0143 (owner quiz 25.12): what a bot of the dungeon lab does - stands, obeys commands given by hand (Claude or the owner), hunts a
 * room, clears room after room, pulls a train to its group.
 * Body file: core calls are allowed here (the world around a bot, its fight).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;

/**
 * The driver (ARCHITECTURE 18zzzzg; family {@link AiDungeonLab}). The fight itself is the bot's usual one (AiHunt: the search, the
 * assist, the rest, the core's autoplay with the class rotation) - the lab only says where: a room and its leash
 * ({@link AiHunt#labRoom}), and walks the bot between the rooms itself (by the geodata, never by the roads of the world).
 * <ul>
 * <li>{@code HOLD}, {@code MANUAL}, a group that is not started: the bot stands; hit - it fights the ones that hit it, nothing else.</li>
 * <li>A command given by hand ({@link #order}) comes before the behaviour of the group while it runs.</li>
 * <li>{@code ROOM}: the first room of the group. {@code SWEEP}: the room is idle for {@code emptySec} - the next one.</li>
 * <li>{@code TRAIN}: the puller walks to the next room without fighting until {@code trainSize} monsters are on it (or its HP is
 * below {@code pullerHp}, or {@code trainSec} passed, or it reached the room), runs back to the first room, where the group waits
 * and takes only what comes inside its leash; after the fight - a rest, then again. The rest (ADR-1001): only the puller's HP is
 * waited for ({@code waitHp}); mana - by {@link AiDungeonLabTactic#waitsMana}.</li>
 * <li>{@code AUTO} (ADR-1001): the group chooses by its size. Up to three: a pull as in {@code TRAIN}, but the puller is chosen
 * by the code, the pull point is found for every room and the whole group moves to the next room together. More: the rooms are
 * cleared where the group stands, as in {@code SWEEP}. Either way only the rooms of the group's level, forward along the list;
 * no room left - the walk is written down ({@link AiDungeonLabState#report}) and the group stands.</li>
 * </ul>
 * Every change of a group's phase is a line of the timeline with its numbers.
 */
final class AiDungeonLabDrive
{
	/** A room is "reached" this close to its point when walking to it. */
	static final int ARRIVE = 150;
	/** Farther than this from the room's point the usual hunt would travel by the roads - the lab fights back and walks itself. */
	static final int HUNT_REACH = 2_300;
	/** Farther than this from its room a bot is not in the dungeon any more (it read a scroll): it stands, no walk across the world. */
	static final int OUT_OF_PLACE = 15_000;
	/** A train: the puller stands in the pulled room this long before it turns back with whatever it has (ms). */
	static final long PULL_STAND_MS = 3_000;
	/** A train: the fight is over when nothing was on anybody for this long (ms). */
	static final long FIGHT_QUIET_MS = 3_000;
	/** The most commands of one order. */
	static final int ORDER_MAX = 20;
	/** A raid fight: a member farther than this from the boss walks up to it first; it stops this close. */
	static final int RAID_REACH = 900;
	static final int RAID_STOP = 700;
	/** A raid fight: farther than this from the boss the member is not in the fight (it stands). */
	static final int RAID_FAR = 6_000;
	/** AUTO: nobody came to the edge of the next room in this long - the walk is over, the timeline says why (ms). */
	static final long MOVE_MAX_MS = 180_000;
	/** AUTO: the pull point is found - the others are waited for at it this long, then the pulls begin (ms). */
	static final long GATHER_MS = 60_000;

	private AiDungeonLabDrive()
	{
	}

	// ---------------------------------------------------------------- commands by hand

	/**
	 * Commands to one bot (AiAgentRun's language: go, attack, skill, use, say, look...), instead of what it was doing by hand.
	 * @param by who gives them ("Claude", the GM's name)
	 * @return {@code null}, or why not
	 */
	static String order(String name, List<String> cmds, String by)
	{
		if (!AiDungeonLab.is(name))
		{
			return name + " is not a bot of the dungeon lab";
		}
		final AiBot bot = AiDungeonLab.botOf(name);
		if (bot == null)
		{
			return name + " is not in the world";
		}
		if (cmds.size() > ORDER_MAX)
		{
			return "at most " + ORDER_MAX + " commands at once";
		}
		final AiDungeonLab.Live live = AiDungeonLab.live(name);
		AiAgentRun run = live.run;
		if ((run == null) || (run.bot != bot))
		{
			live.run = run = new AiAgentRun(bot, by, "", 0, AiAgentRun.Right.LAB);
		}
		synchronized (run)
		{
			run.order(new ArrayList<>(cmds));
		}
		AiDungeonLabLog.add("CMD", bot.getName(), by + " orders: " + (cmds.isEmpty() ? "(drop everything)" : String.join("; ", cmds)), bot.getPlayer().getX(), bot.getPlayer().getY(), bot.getPlayer().getZ());
		return null;
	}

	/** The lab's pulse: the commands given by hand go on, their outcomes go to the timeline. */
	static void pump(AiBot bot, Player p, AiDungeonLab.Live live)
	{
		final AiAgentRun run = live.run;
		if (run == null)
		{
			return;
		}
		final List<String> done;
		synchronized (run)
		{
			if (!run.idle())
			{
				run.pump();
			}
			done = run.take();
		}
		for (String line : done)
		{
			AiDungeonLabLog.add("CMD", bot.getName(), "done: " + line, p.getX(), p.getY(), p.getZ());
		}
	}

	private static boolean byHand(AiDungeonLab.Live live)
	{
		final AiAgentRun run = live.run;
		if (run == null)
		{
			return false;
		}
		synchronized (run)
		{
			return !run.idle() && run.holds();
		}
	}

	// ---------------------------------------------------------------- the bot's tick

	/** AiBot.tick of a lab bot (every 3 s): nothing but the lab leads it. */
	static void botTick(AiBot bot, Player me)
	{
		final AiDungeonLabState.Spec spec = AiDungeonLabState.bot(bot.getName());
		if ((spec == null) || me.isDead())
		{
			return;
		}
		final AiDungeonLab.Live live = AiDungeonLab.live(bot.getName());
		if (byHand(live))
		{
			return;
		}
		final AiDungeonLabState.Group g = AiDungeonLabState.group(spec.group());
		final Npc raid = (g != null) && AiDungeonLab.started(g.id) ? AiDungeonLab.raidFight(g.id) : null;
		if (raid != null)
		{
			raid(bot, me, live, g.id, raid); // ADR-0144: the owner's "В бой" comes before the behaviour of the group.
			return;
		}
		if ((g == null) || !AiDungeonLab.started(g.id) || (g.mode == AiDungeonLabState.Mode.HOLD) || (g.mode == AiDungeonLabState.Mode.MANUAL))
		{
			stand(bot, me, live);
			return;
		}
		bot.getHunt().labStay(g.param("flee") == 0);
		switch (g.mode)
		{
			case ROOM -> room(bot, me, live, g, roomOf(g, 0), false);
			case SWEEP -> room(bot, me, live, g, roomOf(g, g.roomAt), false);
			case TRAIN -> train(bot, me, live, g);
			case AUTO -> auto(bot, me, live, g);
			default -> stand(bot, me, live);
		}
	}

	/** The n-th room of the group's list; without rooms - its start point as a room. */
	static AiDungeonLabState.Room roomOf(AiDungeonLabState.Group g, int n)
	{
		if (g.liveRooms != null)
		{
			return g.liveRooms.isEmpty() ? null : g.liveRooms.get(Math.max(0, Math.min(g.liveRooms.size() - 1, n)));
		}
		if (g.rooms.isEmpty())
		{
			return (g.start[0] == 0) && (g.start[1] == 0) ? null : new AiDungeonLabState.Room("start", g.dungeon, "start of group " + g.id, g.start[0], g.start[1], g.start[2], 700, "", "");
		}
		return AiDungeonLabState.room(g.rooms.get(Math.max(0, Math.min(g.rooms.size() - 1, n))));
	}

	static int leashOf(AiDungeonLabState.Group g, AiDungeonLabState.Room r)
	{
		if (g.param("radius") > 0)
		{
			return g.param("radius");
		}
		final int[] shape = shape(r);
		if (shape == null)
		{
			return r.radius();
		}
		// ADR-1001 (owner 28.12: "the bot must see the whole room, its size"): the leash reaches the farthest corner of the room.
		double far = r.radius();
		for (int i = 0; i < shape.length; i += 2)
		{
			far = Math.max(far, Math.hypot(shape[i] - r.x(), shape[i + 1] - r.y()));
		}
		return (int) Math.ceil(far);
	}

	private static final Map<String, int[]> SHAPES = new ConcurrentHashMap<>();
	private static final int[] NO_SHAPE = new int[0];

	/**
	 * ADR-1001 (owner 28.12: "the whole room must be covered by the zone, not a circle around a point"): the outline of the room
	 * as the datapack draws it - the spawn territory the room's point stands in ({@link AiDungeonPlan}); {@code null} - none.
	 */
	static int[] shape(AiDungeonLabState.Room r)
	{
		final int[] shape = SHAPES.computeIfAbsent(r.id() + '@' + r.x() + ',' + r.y() + ',' + r.z(), k ->
		{
			final AiDungeonPlan.Area area = AiDungeonPlan.at(r.dungeon(), r.x(), r.y(), r.z());
			return area == null ? NO_SHAPE : area.outline();
		});
		return shape.length == 0 ? null : shape;
	}

	/** Does the room hold the point: inside its outline (a little over the border counts), or - a room without one - within {@code range} of its point. */
	static boolean holds(AiDungeonLabState.Room r, int range, int x, int y)
	{
		final int[] shape = shape(r);
		return shape != null ? AiDungeonPlan.near(shape, x, y, AiDungeonPlan.EDGE) : Math.hypot(x - r.x(), y - r.y()) <= range;
	}

	/**
	 * Owner 29.12 ("it pulled through several rooms into a far corridor"): is the point within {@code gap} of the room's true edge -
	 * its outline; the circle around its point reached the next rooms. A room without an outline: its circle, as before.
	 */
	private static boolean atEdge(AiDungeonLabState.Group g, AiDungeonLabState.Room r, int x, int y, int gap)
	{
		final int[] shape = shape(r);
		return shape != null ? AiDungeonPlan.near(shape, x, y, gap) : Math.hypot(x - r.x(), y - r.y()) <= (leashOf(g, r) + gap);
	}

	/** The room's name in the record of the pull points: a room of the world carries the lab's room that stands in it (AiSignsWalk). */
	private static String campKey(AiDungeonLabState.Group g, AiDungeonLabState.Room r)
	{
		return (g.liveRooms == null) || r.note().isEmpty() ? r.id() : r.note();
	}

	private static void note(AiBot bot, AiDungeonLab.Live live, String note)
	{
		if (!note.equals(live.note))
		{
			live.note = note;
			final Player p = bot.getPlayer();
			if (!AiDungeonLab.is(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "SIGNS", "WALK " + note); // ADR-1005: a bot of the world - its own debug log, not the lab's timeline.
				return;
			}
			AiDungeonLabLog.add("SYS", bot.getName(), note, p.getX(), p.getY(), p.getZ());
		}
	}

	/** Stands; hit - fights those that hit it and nothing else (the leash of one unit lets no other monster in); never runs away. */
	private static void stand(AiBot bot, Player me, AiDungeonLab.Live live)
	{
		final AiHunt hunt = bot.getHunt();
		hunt.labStay(true);
		if (bot.isUnderAttack())
		{
			hunt.labRoom("stands", me.getX(), me.getY(), me.getZ(), 1, false);
			bot.fightBack();
			note(bot, live, "stands; hit - fights back");
			return;
		}
		if (me.isAutoPlaying())
		{
			bot.stopHunting();
		}
		note(bot, live, "stands");
	}

	/**
	 * ADR-0144 (first raid run 27.12: by commands alone nobody healed, nobody resurrected, the damage spread): the group fights the
	 * boss itself. No fight of its own is written here - the target is the raid's (AiRaid.labTarget), the fight is AiCombat's: its
	 * decision heals, buffs, resurrects and uses the class's skills. The lab only walks a far member up and keeps the target.
	 */
	private static void raid(AiBot bot, Player me, AiDungeonLab.Live live, int group, Npc boss)
	{
		if (boss.isDead() || !boss.isSpawned())
		{
			AiDungeonLab.raidOver(group, boss);
			stand(bot, me, live);
			return;
		}
		final double d = me.calculateDistance3D(boss);
		if (d > RAID_FAR)
		{
			stand(bot, me, live);
			note(bot, live, "raid: " + (int) d + " away from " + boss.getName() + " - stands");
			return;
		}
		bot.getHunt().labStay(true);
		final AiCombat combat = bot.getCombat();
		if (combat.isFleeing())
		{
			return;
		}
		if (AiDungeonLab.raidBuffing(group))
		{
			// Owner 27.12: "everybody must have every buff; a buff on reuse is waited for, not skipped" - the fight starts after it.
			if (combat.isFighting() || bot.isUnderAttack())
			{
				AiDungeonLab.raidBuffed(group, "the squad was attacked before the buffs were complete");
			}
			else
			{
				final AiBuffs.Cast mine = AiBuffs.nextPartyBuff(me, false);
				if (mine != null)
				{
					combat.castBuff(me, mine.target(), mine.skill());
				}
				final String owed = owed(group);
				if ((owed != null) && !AiDungeonLab.raidBuffLate(group))
				{
					note(bot, live, "raid: buffs before the fight - " + owed);
					return;
				}
				AiDungeonLab.raidBuffed(group, owed);
			}
		}
		// Owner 27.12: "a mage's hit landed before the warriors took the boss - wait until the tank or the destroyer holds it".
		if (!AiDungeonLab.front(me) && !combat.isFighting() && !bot.isUnderAttack() && frontWaited(group, boss))
		{
			note(bot, live, "raid: waits for the front line to take " + boss.getName());
			return;
		}
		// The front line opens on the boss itself: it must be on them before anybody touches its guards.
		final Creature target = AiDungeonLab.front(me) && !(AiBot.victimOf(boss) instanceof Player) ? boss : AiRaid.labTarget(me, boss);
		if (!combat.isFighting() && (d > RAID_REACH))
		{
			bot.go(boss.getX(), boss.getY(), boss.getZ(), RAID_STOP, "лаборатория рейдов: подходит к " + boss.getName());
			note(bot, live, "raid: walks up to " + boss.getName());
			return;
		}
		// A healer or a buffer keeps its own targets (its allies) while it fights "at" the boss - only its fight is started.
		if (!combat.isFighting() || (!AiGroup.isSupport(me) && (me.getTarget() != target)))
		{
			combat.engage(target, "лаборатория рейдов: бьёт " + target.getName());
		}
		note(bot, live, "raid: on " + target.getName() + (target == boss ? "" : " (a guard of " + boss.getName() + ")"));
	}

	/** The others wait for the front line at most this long - then they fight anyway (the timeline says so). */
	static final long RAID_FRONT_MS = 20_000;
	/** Group -> since when its back line waits for the front line; set at the first wait of a fight, dropped by a new "В бой". */
	private static final java.util.Map<Integer, Long> RAID_OPEN = new java.util.concurrent.ConcurrentHashMap<>();

	/** A new ordered fight of the group: the wait for the front line starts anew. */
	static void raidOpens(int group)
	{
		RAID_OPEN.remove(group);
	}

	/**
	 * @return the back line still waits: a front fighter of the group is alive near, the boss is on none of them yet, the time is not
	 *         out; a boss that is already on somebody else is not waited for (the fight is on)
	 */
	private static boolean frontWaited(int group, Npc boss)
	{
		final Creature victim = AiBot.victimOf(boss);
		if (victim != null)
		{
			return false; // On the front line - go; on somebody else - too late to wait.
		}
		boolean front = false;
		for (AiDungeonLabState.Spec s : AiDungeonLabState.members(group))
		{
			final AiBot other = AiDungeonLab.botOf(s.name());
			final Player p = other == null ? null : other.getPlayer();
			front |= (p != null) && !p.isDead() && AiDungeonLab.front(p) && (p.calculateDistance3D(boss) <= RAID_FAR);
		}
		if (!front)
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final Long since = RAID_OPEN.putIfAbsent(group, now);
		if ((since != null) && ((now - since) > RAID_FRONT_MS))
		{
			if (RAID_OPEN.replace(group, since, Long.MIN_VALUE / 2))
			{
				AiDungeonLabLog.add("RAID", "group " + group, "the front line did not take " + boss.getName() + " in " + (RAID_FRONT_MS / 1000) + " s - everybody fights");
			}
			return false;
		}
		return true;
	}

	/** @return the first buff a bot of the group still owes a party member near it ("Shield on X (from Y)"), {@code null} - none */
	private static String owed(int group)
	{
		for (AiDungeonLabState.Spec s : AiDungeonLabState.members(group))
		{
			final AiBot other = AiDungeonLab.botOf(s.name());
			final Player p = other == null ? null : other.getPlayer();
			final AiBuffs.Cast c = AiBuffs.owedPartyBuff(p);
			if (c != null)
			{
				return c.skill().getName() + " on " + c.target().getName() + " (from " + p.getName() + ")";
			}
		}
		return null;
	}

	/** Hunts a room: walks to it when far and free, fights inside its leash. */
	private static void room(AiBot bot, Player me, AiDungeonLab.Live live, AiDungeonLabState.Group g, AiDungeonLabState.Room r, boolean strict)
	{
		if (r == null)
		{
			stand(bot, me, live);
			note(bot, live, "no room and no start point of the group - stands");
			return;
		}
		final int leash = leashOf(g, r);
		final double d = Math.hypot(me.getX() - r.x(), me.getY() - r.y());
		final boolean pressed = bot.isUnderAttack();
		if (d > OUT_OF_PLACE)
		{
			stand(bot, me, live);
			note(bot, live, "is " + (int) d + " away from the room " + r.id() + " (escaped to a town?) - stands until the owner's reset");
			return;
		}
		Player front = null;
		if (me.isInParty() && AiGroup.isMystic(me) && !pulls(g)) // A train: the back line holds the camp.
		{
			// Instruction 2 (owner 26.12, confirmed "да 2"): with a melee fighter in the party the mages and the healer take no new monster
			// themselves - a leash of 0 leaves them only the monsters that already fight the party (the fighter struck first).
			for (Player mate : me.getParty().getMembers())
			{
				if ((mate != me) && !mate.isDead() && !AiGroup.isMystic(mate) && mine(g, mate) && (me.calculateDistance2D(mate) <= 3000))
				{
					front = mate;
					break;
				}
			}
		}
		AiDungeonLabState.Room use = r;
		if ((front == null) && sweeps(g) && (d > Math.max(leash, 300)) && !pressed)
		{
			final boolean auto = g.mode == AiDungeonLabState.Mode.AUTO;
			final List<AiBot> group = auto ? alive(g) : List.of();
			// Owner 26.12 ("missed a room again"): a room of the group's list passed on the way is cleared before the walk goes on.
			for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 900))
			{
				if (m.isAlikeDead() || m.isRaid() || (Math.abs(m.getZ() - me.getZ()) > 300))
				{
					continue;
				}
				for (String id : g.rooms)
				{
					final AiDungeonLabState.Room o = roomBy(g, id);
					// ADR-1001: a group that walks by its level does not stop at a room on the way that is not of its level.
					if ((o != null) && !o.id().equals(r.id()) && holds(o, o.radius(), m.getX(), m.getY()) && (!auto || AiDungeonLabTactic.fits(level(group), AiDungeonLabTactic.roomLevel(o.mobs()), group.size())))
					{
						use = o;
						break;
					}
				}
				if (use != r)
				{
					break;
				}
			}
		}
		bot.getHunt().labRoom(use.name(), use.x(), use.y(), use.z(), use == r ? leash : leashOf(g, use), strict);
		if (front != null)
		{
			bot.getHunt().labRoom(use.name(), use.x(), use.y(), use.z(), 0, strict);
		}
		else if (g.param("radius") <= 0)
		{
			bot.getHunt().labShape(shape(use)); // ADR-1001: the room by its outline - every monster of it, none of the next one.
		}
		if (!pressed && !strict && me.isInParty())
		{
			// Owner 26.12 ("the mages have just left the dwarf"): nobody walks on while a party member near has monsters on it.
			for (Player mate : me.getParty().getMembers())
			{
				if ((mate != me) && !mate.isDead() && (me.calculateDistance2D(mate) <= 3000) && (onIt(mate) > 0))
				{
					note(bot, live, "helps " + mate.getName() + " with monsters on it");
					bot.huntTick();
					return;
				}
			}
		}
		if (front != null)
		{
			// Instruction 2: the back line goes where the fighter goes - to the next room, to a room on the way - and fights what is on the party.
			if (!pressed && (me.calculateDistance2D(front) > 350))
			{
				walk(bot, me, live, front.getX(), front.getY(), front.getZ(), "behind " + front.getName());
				return;
			}
			note(bot, live, "behind " + front.getName() + ": only the monsters on the party");
			bot.huntTick();
			return;
		}
		if (use != r)
		{
			note(bot, live, "clears the room " + use.id() + " on the way to " + r.id());
			bot.huntTick();
			return;
		}
		if ((d > Math.max(leash, 300)) && !pressed)
		{
			// Owner 26.12 ("the dwarf left the loot and ran"): the drop lying near is picked up before the walk to the next room.
			if (!AiBag.lowRoom(me) && !me.isSitting())
			{
				for (org.l2jmobius.gameserver.entity.item.instance.Item i : World.getVisibleObjectsInRange(me, org.l2jmobius.gameserver.entity.item.instance.Item.class, 500))
				{
					if (i.isSpawned() && AiPkDrop.free(i, me) && AiCursed.mayLoot(me, i) && org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance().canMoveToTarget(me.getX(), me.getY(), me.getZ(), i.getX(), i.getY(), i.getZ(), me.getInstanceId()))
					{
						if (me.calculateDistance2D(i) > 20)
						{
							me.getAI().setIntentionMoveTo(i);
						}
						else
						{
							me.doPickupItem(i);
						}
						note(bot, live, "picks the drop up before the walk to the room " + r.id());
						return;
					}
				}
			}
			walk(bot, me, live, r.x(), r.y(), r.z(), "to the room " + r.id());
			return;
		}
		if (d > HUNT_REACH)
		{
			bot.fightBack(); // Far from the room with monsters on it: these first, the walk after them.
			note(bot, live, "far from the room " + r.id() + " with monsters on it - fights them first");
			return;
		}
		note(bot, live, "hunts the room " + r.id() + " (leash " + leash + ")");
		bot.huntTick();
	}

	private static void walk(AiBot bot, Player me, AiDungeonLab.Live live, int x, int y, int z, String what)
	{
		if (me.isAutoPlaying())
		{
			bot.stopHunting();
		}
		final AiMove.Result res = bot.getMove().go(x, y, z, ARRIVE, "dungeon lab: " + what);
		note(bot, live, res == AiMove.Result.BLOCKED ? "NO WAY " + what + " from here" : "walks " + what);
	}

	/** A train: the puller walks out and back without fighting; everybody else (and the puller between the pulls) holds the first room. */
	private static void train(AiBot bot, Player me, AiDungeonLab.Live live, AiDungeonLabState.Group g)
	{
		final AiDungeonLabState.Room camp = campRoom(g);
		final boolean puller = bot.getName().equalsIgnoreCase(pullerName(g));
		final Walk w = walkOf(g.id);
		// Owner 29.12 ("a summoner must not pull with its own hands: the pet takes the monster and brings it to the pull point, the
		// summoner stands back"): the puller is a summoner with a live pet - it holds the pull point, the pet goes for the room.
		final Summon pet = me.getSummon();
		final AiDungeonLabState.Room petRoom = puller && (pet != null) && !pet.isDead() && (AiTactics.role(me) == AiTactics.Role.SUMMONER) ? roomOf(g, g.roomAt) : null;
		if ((petRoom != null) && ("PULL".equals(g.phase) || "BACK".equals(g.phase)) && (camp != null))
		{
			bot.getHunt().labRoom(camp.name(), camp.x(), camp.y(), camp.z(), campLeash(g, camp), true);
			if (me.isAutoPlaying())
			{
				bot.stopHunting();
			}
			if ("PULL".equals(g.phase) && (onIt(me) == 0))
			{
				// The review of 29.12 (second look): the pet's monster is chosen as any puller's - the one the fewest would come with,
				// by the pet's own way to it, never somebody else's.
				final Monster take = choose(bot, g, w, petRoom, me, pet, false);
				if ((take != null) && ((pet.getTarget() != take) || !pet.isInCombat()))
				{
					pet.setTarget(take);
					pet.getAI().setIntentionAttack(take);
				}
				// The review of 29.12: the owner is not at the pull point yet - it walks to it while the pet goes, never after the pet.
				if (Math.hypot(me.getX() - camp.x(), me.getY() - camp.y()) > 150)
				{
					walk(bot, me, live, camp.x(), camp.y(), camp.z(), "to the pull point, the pet goes for the room " + petRoom.id());
					return;
				}
				note(bot, live, take == null ? "no monster of the room " + petRoom.id() + " for the pet to take" : "sends its pet for a monster of the room " + petRoom.id());
				return;
			}
			if (me.calculateDistance2D(pet) > 300)
			{
				pet.followOwner(); // The pet brings what is on it to the owner at the pull point.
			}
			if (Math.hypot(me.getX() - camp.x(), me.getY() - camp.y()) > 150)
			{
				walk(bot, me, live, camp.x(), camp.y(), camp.z(), "back to the pull point, the pet brings the train");
			}
			else
			{
				note(bot, live, "holds the pull point, the pet brings the train");
			}
			return;
		}
		if ((petRoom != null) && "FIGHT".equals(g.phase) && (onIt(me) > 0) && (me.calculateDistance2D(pet) > 500))
		{
			pet.followOwner(); // Still out with the train: the fight is at the pull point.
		}
		if (puller && ("PULL".equals(g.phase) || "BACK".equals(g.phase)) && (camp != null))
		{
			final AiDungeonLabState.Room to = "PULL".equals(g.phase) ? roomOf(g, g.roomAt) : camp;
			// Owner 29.12 ("mages, supports and summoners do not take a monster by the weapon at all"): a caster pulls by a spell from
			// its range; without a spell for a monster of the room it does not pull.
			final boolean caster = pullsFromAfar(me);
			if (to != null)
			{
				boolean near = false;
				Monster far = null;
				Skill spell = null;
				if ("PULL".equals(g.phase))
				{
					// Owner 26.12 ("it takes the centre and the left side only"): the puller goes to a live monster of the room, not to the
					// room's centre - a monster in a far corner is not within a hit's reach of the centre.
					// Owner 29.12 ("carefully: so that its group and the aggressive ones do not come with it; no clean one - the lightest"):
					// with nothing on it yet the puller takes the free monster the fewest would come with, the nearest of equals, and keeps
					// to that choice; with one on it already - the nearest of the room that is free or the group's own.
					final boolean first = onIt(me) == 0;
					if (first)
					{
						far = choose(bot, g, w, to, me, me, caster);
					}
					else
					{
						double best = Double.MAX_VALUE;
						for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 3000))
						{
							if (takeable(g, to, me, m) && (me.calculateDistance2D(m) < best))
							{
								best = me.calculateDistance2D(m);
								far = m;
							}
						}
					}
					spell = caster && (far != null) ? pullSpell(me, far, false) : null;
					if (caster && (spell == null))
					{
						bot.getHunt().labRoom(camp.name(), camp.x(), camp.y(), camp.z(), campLeash(g, camp), true);
						if (Math.hypot(me.getX() - camp.x(), me.getY() - camp.y()) > 150)
						{
							walk(bot, me, live, camp.x(), camp.y(), camp.z(), "back to the pull point: no spell to pull with");
						}
						else
						{
							note(bot, live, "has no spell to pull " + (far == null ? "a monster of the room " + to.id() : far.getName()) + " with and does not pull by hand - holds the pull point");
						}
						return;
					}
					// A monster behind a wall is near by the ruler only: the hit is ordered when the straight way to it is free, until then the
					// puller walks by the path (the order to attack walks straight and stood at the wall). A spell needs the monster in sight.
					final double way = far == null ? Double.MAX_VALUE : me.calculateDistance2D(far);
					near = (far != null) && (spell != null ? (way <= (spell.getCastRange() - 20)) && GeoEngine.getInstance().canSeeTarget(me, far) : (way <= 600) && GeoEngine.getInstance().canMoveToTarget(me.getX(), me.getY(), me.getZ(), far.getX(), far.getY(), far.getZ(), me.getInstanceId()));
				}
				if (!near && (far != null))
				{
					bot.getHunt().labRoom(camp.name(), camp.x(), camp.y(), camp.z(), campLeash(g, camp), true);
					walk(bot, me, live, far.getX(), far.getY(), far.getZ(), "to the monster of the room " + to.id() + " it takes");
					return;
				}
				if (near)
				{
					// Owner 26.12 ("it ran back with nothing on it"): a monster that does not attack by itself is taken by a hit - inside the
					// pulled room the puller picks one as a hunter does; the group's tick turns it back as soon as enough are on it.
					bot.getHunt().labRoom(to.name(), to.x(), to.y(), to.z(), leashOf(g, to), true);
					final int on = onIt(me);
					if (on > 0)
					{
						// Owner 26.12 ("two or three on it, no more"): with one on it and fewer than trainSize the puller hits one more monster that
						// stands near and is not on it yet; nobody near - it turns back with what it has, it does not fight in the room.
						// Owner 29.12 ("two with care: not to bring many with them"): one more is taken only when it and those that would
						// come with it still fit the pull. The review of 29.12 (second look): a free monster of this room only.
						Monster more = null;
						Skill moreSpell = null;
						double best = caster ? 1500 : 500;
						for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, (int) best))
						{
							if (!takeable(g, to, me, m) || (AiBot.victimOf(m) != null) || (me.calculateDistance2D(m) >= best))
							{
								continue;
							}
							final Skill s = caster ? pullSpell(me, m, false) : null;
							final int span = s != null ? s.getCastRange() - 20 : 500;
							if ((caster && (s == null)) || (me.calculateDistance2D(m) > span) || !(s != null ? GeoEngine.getInstance().canSeeTarget(me, m) : GeoEngine.getInstance().canMoveToTarget(me.getX(), me.getY(), me.getZ(), m.getX(), m.getY(), m.getZ(), me.getInstanceId())) || ((on + 1 + AiPull.joiners(me, m, s != null ? span : AiPull.reach(me))) > packOf(g)))
							{
								continue;
							}
							best = me.calculateDistance2D(m);
							more = m;
							moreSpell = s;
						}
						if ((more == null) || (on >= packOf(g)))
						{
							phase(g, g.roomAt, "BACK", System.currentTimeMillis(), on + " on it, " + (more == null ? "no other monster to take with care" : "enough"), me);
							walk(bot, me, live, camp.x(), camp.y(), camp.z(), "back to the group with the train");
							return;
						}
						if (hit(bot, me, more, moreSpell))
						{
							note(bot, live, "takes one more monster of the room " + to.id() + " (" + on + " on it)");
						}
						return;
					}
					// The first hit is the puller's own order, not the hunt's choice: the hunt has its reasons to pass a monster by (somebody's
					// claim, its level, its place) and the puller then stood before it for the whole trainSec.
					if (hit(bot, me, far, spell))
					{
						w.fails = 0;
						note(bot, live, "takes a monster of the room " + to.id() + (spell != null ? " by the spell " + spell.getName() : " by a hit"));
					}
					else if ((spell != null) && !me.isCastingNow() && (++w.fails >= PULL_FAILS))
					{
						// The review of 29.12 (second look): the core refused the cast again and again - this monster is not tried for this room any more.
						w.skip.add(far.getObjectId());
						w.pick = 0;
						w.fails = 0;
						note(bot, live, "the spell " + spell.getName() + " is refused on " + far.getName() + " - another monster");
					}
					return;
				}
				bot.getHunt().labRoom(camp.name(), camp.x(), camp.y(), camp.z(), campLeash(g, camp), true);
				walk(bot, me, live, to.x(), to.y(), to.z(), "PULL".equals(g.phase) ? "to pull the room " + to.id() : "back to the group with the train");
				return;
			}
		}
		if (!puller && "FIGHT".equals(g.phase) && (camp != null) && me.isInParty() && !bot.isUnderAttack())
		{
			// Owner 26.12 ("the cleric stood and did not help"): a corridor has corners - the back line took a target and dropped it, the
			// monster was out of its sight. It walks up to the party member that has monsters on it and fights from beside it.
			for (Player mate : me.getParty().getMembers())
			{
				if ((mate != me) && !mate.isDead() && (onIt(mate) > 0) && (me.calculateDistance2D(mate) > 250) && (me.calculateDistance2D(mate) <= 3000))
				{
					bot.getHunt().labRoom(camp.name(), camp.x(), camp.y(), camp.z(), campLeash(g, camp), false);
					// Owner 26.12 ("they stand inside each other, I cannot pick one"): it stops 150 short of the mate, on its own side.
					final double far = me.calculateDistance2D(mate);
					walk(bot, me, live, mate.getX() + (int) (((me.getX() - mate.getX()) * 150) / far), mate.getY() + (int) (((me.getY() - mate.getY()) * 150) / far), mate.getZ(), "up to " + mate.getName() + " who fights");
					return;
				}
			}
		}
		room(bot, me, live, g, camp, !"FIGHT".equals(g.phase)); // The fight at the camp: whatever came on the party, a caster that stopped short too.
	}

	/** The review of 29.12 (second look): a cast refused this many times in a row - the monster is left for this room. */
	private static final int PULL_FAILS = 3;

	/** The one a monster fights is this bot, its pet, a member of its party or a member's pet. */
	private static boolean ours(Player me, Creature victim)
	{
		final Player p = victim instanceof Player v ? v : victim instanceof Summon s ? s.getOwner() : null;
		return (p != null) && ((p == me) || (me.isInParty() && (p.getParty() == me.getParty())));
	}

	/**
	 * The review of 29.12 (second look): may the group take this monster of the room - alive, no raid, of this floor, inside the
	 * room, free or already on the group (never somebody else's), and for a group of the world not too strong for it by the
	 * textbook (a mage alone - by its own, stricter number).
	 */
	private static boolean takeable(AiDungeonLabState.Group g, AiDungeonLabState.Room room, Player me, Monster m)
	{
		if (m.isAlikeDead() || m.isRaid() || (Math.abs(m.getZ() - me.getZ()) >= 300) || !holds(room, leashOf(g, room) + 200, m.getX(), m.getY()))
		{
			return false;
		}
		final Creature victim = AiBot.victimOf(m);
		return victim != null ? ours(me, victim) : (g.liveRooms == null) || !AiPull.tooStrong(me, m);
	}

	/** Is there a monster in the room the puller may take at all (for a caster - one it has a spell for, whatever its mana now)? */
	private static boolean anyTakeable(AiDungeonLabState.Group g, AiDungeonLabState.Room room, Player puller)
	{
		final boolean caster = pullsFromAfar(puller) && !((AiTactics.role(puller) == AiTactics.Role.SUMMONER) && (puller.getSummon() != null) && !puller.getSummon().isDead());
		final java.util.Set<Integer> skip = walkOf(g.id).skip; // The review of 29.12 (third look): the spell was refused on these - they are not "something to take".
		for (Monster m : World.getVisibleObjectsInRange(puller, Monster.class, 3000))
		{
			if (takeable(g, room, puller, m) && (!caster || (AiBot.victimOf(m) != null) || (!skip.contains(m.getObjectId()) && (pullSpell(puller, m, true) != null))))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Owner 29.12: the free monster of the room the puller takes first - the one the fewest would come with ({@link AiPull#joiners},
	 * by the way of {@code from}: the puller itself or its pet), the nearest of equals. The choice is kept ({@code w.pick}) while
	 * that monster stays free and takeable. {@code null} - none.
	 * @param spells only a monster the puller has a spell for
	 */
	private static Monster choose(AiBot bot, AiDungeonLabState.Group g, Walk w, AiDungeonLabState.Room room, Player me, Creature from, boolean spells)
	{
		Monster best = null;
		Monster kept = null;
		boolean bestReady = false;
		boolean keptReady = false;
		int least = Integer.MAX_VALUE;
		double near = Double.MAX_VALUE;
		for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 3000))
		{
			if (!takeable(g, room, me, m) || (AiBot.victimOf(m) != null) || w.skip.contains(m.getObjectId()))
			{
				continue;
			}
			final Skill s = spells ? pullSpell(me, m, true) : null;
			if (spells && (s == null))
			{
				continue;
			}
			// The review of 29.12 (third look): the choice is by "has a spell for it at all", the hit is by the spell ready now - a
			// monster a spell is ready for this moment goes before one whose spell is still cooling down.
			final boolean ready = !spells || (pullSpell(me, m, false) != null);
			if (m.getObjectId() == w.pick)
			{
				kept = m;
				keptReady = ready;
			}
			final int with = AiPull.joiners(from, m, s != null ? Math.max(0, s.getCastRange() - 60) : from == me ? AiPull.reach(me) : 0);
			final double d = from.calculateDistance2D(m);
			if ((ready && !bestReady) || ((ready == bestReady) && ((with < least) || ((with == least) && (d < near)))))
			{
				least = with;
				near = d;
				best = m;
				bestReady = ready;
			}
		}
		if ((kept != null) && (keptReady || !bestReady))
		{
			return kept;
		}
		if (best != null)
		{
			w.pick = best.getObjectId();
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "SIGNS", "CAREFUL pulls " + best.getName() + "#" + best.getObjectId() + " of the room " + room.id() + (from == me ? "" : " by the pet") + ": " + least + " would come with it");
			}
		}
		return best;
	}

	/** Owner 29.12: a mage, a support, a summoner - it never takes a monster by its weapon (its pet goes, or its spell flies). */
	private static boolean pullsFromAfar(Player p)
	{
		final AiTactics.Role role = AiTactics.role(p);
		return (role == AiTactics.Role.NUKER) || (role == AiTactics.Role.SUMMONER) || (role == AiTactics.Role.HEALER) || (role == AiTactics.Role.BUFFER);
	}

	/** A spell shorter than this is no way to pull from afar. */
	private static final int PULL_SPELL_RANGE = 400;

	/**
	 * Owner 29.12: the spell a caster takes this monster with - one it knows, on one enemy, from {@value #PULL_SPELL_RANGE} or
	 * farther; a spell that deals damage before one that only harms, the cheapest of them. The review of 29.12 (second look,
	 * ADR-0124): a spell for this very monster - its race (Disrupt Undead is for the undead only) and the skill's own conditions.
	 * @param anyMana do not ask whether it can be cast this moment (the mana, the reuse) - "has it a spell for it at all"
	 * @return {@code null} - it has none
	 */
	private static Skill pullSpell(Player me, Monster m, boolean anyMana)
	{
		Skill best = null;
		for (Skill s : me.getAllSkills())
		{
			if ((s == null) || !s.isActive() || s.isToggle() || (s.getTargetType() != TargetType.ONE) || !(s.isDamage() || s.isDebuff()) || (s.getCastRange() < PULL_SPELL_RANGE) || !AiBuffs.hasReagents(me, s) || !AiTactics.fitsWeapon(me, s) || !AiTactics.fitsRace(s, m))
			{
				continue;
			}
			if (!anyMana && (me.isSkillDisabled(s) || ((s.getMpConsume() + s.getMpInitialConsume()) > me.getCurrentMp()) || !s.checkCondition(me, m, false)))
			{
				continue;
			}
			if ((best == null) || (s.isDamage() && !best.isDamage()) || ((s.isDamage() == best.isDamage()) && ((s.getMpConsume() + s.getMpInitialConsume()) < (best.getMpConsume() + best.getMpInitialConsume()))))
			{
				best = s;
			}
		}
		return best;
	}

	/**
	 * The puller takes the monster: a fighter by a hit, a caster by its spell (never by hand).
	 * @return {@code false} - the core refused the cast
	 */
	private static boolean hit(AiBot bot, Player me, Monster m, Skill spell)
	{
		if (me.isAutoPlaying())
		{
			bot.stopHunting();
		}
		if (spell == null)
		{
			if (me.getTarget() != m)
			{
				bot.attack(m);
			}
			else
			{
				me.getAI().setIntentionAttack(m);
			}
			return true;
		}
		if (me.isCastingNow())
		{
			return true;
		}
		if (me.isSitting())
		{
			me.standUp();
		}
		me.setTarget(m);
		return me.useMagic(spell, false, false);
	}

	// ---------------------------------------------------------------- ADR-1001: the walk by the group itself (AUTO)

	/** What a started group remembers of its walk; in memory only, a new "start" begins it anew. */
	private static final class Walk
	{
		boolean opened;
		boolean corridor;
		volatile String puller = "";
		/** The pull point of the room the group works now {x, y, z}; {@code null} - not found yet, the group walks up to the room. */
		volatile int[] camp;
		long campAt;
		/** Owner 29.12: the monster the puller chose for this pull (its object id) - the choice is kept, not made anew every tick. */
		volatile int pick;
		/** The review of 29.12 (second look): the monsters of this room the puller's spell was refused on; the refusals in a row. */
		final java.util.Set<Integer> skip = ConcurrentHashMap.newKeySet();
		volatile int fails;
		/** How many were alive when the puller and the way of the walk were chosen last: a change of it makes them chosen anew. */
		volatile String members = "";
		volatile String pulls = "";
		/** The review of 29.12 (third look): when the group turned to its room - a live group does not stand in one for ever. */
		volatile long roomSince;
		/** Owner 29.12: a bot alone with a polearm takes the room - it gathers it and fights from a corner. */
		volatile boolean pole;
		volatile boolean cornering;
		volatile int[] corner;
		volatile String cornerRoom = "";
		/** Owner 29.12: the last moment somebody of the group fought on the way to the room - that time is not the way's. */
		long busyAt;
		/** Owner 29.12: the rooms of the world the group has left behind - the next one is the nearest of the others. */
		final java.util.Set<String> done = ConcurrentHashMap.newKeySet();
		final long since = System.currentTimeMillis();
		int cleared;
		String lastRoom = "";
		int levelAtStart;
		/** Whom the rest waits for - said on the timeline once. */
		String waits = "";
		/** Mana percent of every member when the pull began; what the last pull cost it. */
		final Map<String, Integer> mpAtPull = new ConcurrentHashMap<>();
		final Map<String, Integer> spent = new ConcurrentHashMap<>();
	}

	private static final Map<Integer, Walk> WALKS = new ConcurrentHashMap<>();

	/** The owner's "start" (AiDungeonLab.start): the group's walk begins anew. */
	static void opens(int group)
	{
		WALKS.put(group, new Walk());
	}

	private static Walk walkOf(int group)
	{
		return WALKS.computeIfAbsent(group, k -> new Walk());
	}

	/** The group pulls monsters to a point: a train, or AUTO with up to three. */
	private static boolean pulls(AiDungeonLabState.Group g)
	{
		return (g.mode == AiDungeonLabState.Mode.TRAIN) || ((g.mode == AiDungeonLabState.Mode.AUTO) && walkOf(g.id).corridor);
	}

	/** The group clears its rooms where it stands: a sweep, or AUTO with more than three. */
	private static boolean sweeps(AiDungeonLabState.Group g)
	{
		return (g.mode == AiDungeonLabState.Mode.SWEEP) || ((g.mode == AiDungeonLabState.Mode.AUTO) && !walkOf(g.id).corridor);
	}

	private static String pullerName(AiDungeonLabState.Group g)
	{
		return g.mode == AiDungeonLabState.Mode.AUTO ? walkOf(g.id).puller : g.puller;
	}

	/** Where the group fights what was pulled: the first room of a train; in AUTO - the pull point of the room it works. */
	private static AiDungeonLabState.Room campRoom(AiDungeonLabState.Group g)
	{
		if (g.mode != AiDungeonLabState.Mode.AUTO)
		{
			return roomOf(g, 0);
		}
		final int[] c = walkOf(g.id).camp;
		return c == null ? null : new AiDungeonLabState.Room("camp", g.dungeon, "pull point", c[0], c[1], c[2], AiDungeonLabTactic.CAMP_RADIUS, "", "");
	}

	private static int campLeash(AiDungeonLabState.Group g, AiDungeonLabState.Room camp)
	{
		return g.mode == AiDungeonLabState.Mode.AUTO ? camp.radius() : leashOf(g, camp);
	}

	/** How many monsters one pull takes: the group's number of a train; in AUTO - by the members alive (instruction 4). */
	private static int packOf(AiDungeonLabState.Group g)
	{
		return g.mode == AiDungeonLabState.Mode.AUTO ? AiDungeonLabTactic.packSize(alive(g).size()) : g.param("trainSize");
	}

	private static int level(List<AiBot> bots)
	{
		long sum = 0;
		for (AiBot b : bots)
		{
			sum += b.getPlayer().getLevel();
		}
		return bots.isEmpty() ? 0 : (int) Math.round((double) sum / bots.size());
	}

	/** The levels of the group's rooms in the order of its list, 0 - no level is written to the room. */
	private static int[] levels(AiDungeonLabState.Group g)
	{
		final int[] out = new int[g.rooms.size()];
		for (int i = 0; i < out.length; i++)
		{
			final AiDungeonLabState.Room r = roomBy(g, g.rooms.get(i));
			out[i] = r == null ? 0 : AiDungeonLabTactic.roomLevel(r.mobs());
		}
		return out;
	}

	private static String levelText(int level)
	{
		return level > 0 ? " (monsters of level " + level + ")" : " (its level is not written)";
	}

	/** A live monster stands within {@code range} of the room's point. */
	private static boolean live(Player from, AiDungeonLabState.Room r, int range)
	{
		for (Monster m : World.getVisibleObjectsInRange(from, Monster.class, 5000))
		{
			if (!m.isAlikeDead() && !m.isRaid() && (Math.abs(m.getZ() - r.z()) < 400) && holds(r, range, m.getX(), m.getY()))
			{
				return true;
			}
		}
		return false;
	}

	/** AUTO, a bot's tick. */
	private static void auto(AiBot bot, Player me, AiDungeonLab.Live live, AiDungeonLabState.Group g)
	{
		final Walk w = walkOf(g.id);
		if (!w.opened || "DONE".equals(g.phase))
		{
			stand(bot, me, live);
			return;
		}
		if (!w.corridor)
		{
			if (w.pole && (g.liveRooms != null) && pole(bot, me, live, g, w, roomOf(g, g.roomAt)))
			{
				return;
			}
			room(bot, me, live, g, roomOf(g, g.roomAt), false);
			return;
		}
		if ("MOVE".equals(g.phase))
		{
			move(bot, me, live, g, w);
			return;
		}
		train(bot, me, live, g);
	}

	/** Owner 29.12: the bot with the polearm gathers up to this many, and stops gathering below this HP (percent). */
	static final int POLE_PACK = 8;
	static final int POLE_HP = 50;

	/**
	 * Owner 29.12 ("the one with the polearm gathers the pack of the whole room, runs into any corner, presses into it and turns,
	 * to hit the whole pack with the polearm's sweep at once and not to let them surround it"): a bot of the world alone with a
	 * polearm inside its room. It takes the free monsters of the room one after another until the room is on it (or {@value #POLE_PACK}
	 * are, or its HP is below {@value #POLE_HP}%), then runs to a corner the geodata shows and fights there what is on it.
	 * @return {@code false} - nothing to gather and nothing on it: the usual step of the room (the walk to it, the loot, the end of it)
	 */
	private static boolean pole(AiBot bot, Player me, AiDungeonLab.Live live, AiDungeonLabState.Group g, Walk w, AiDungeonLabState.Room r)
	{
		if ((r == null) || (Math.hypot(me.getX() - r.x(), me.getY() - r.y()) > (leashOf(g, r) + 600)))
		{
			return false;
		}
		final int on = onIt(me);
		Monster next = null;
		double best = Double.MAX_VALUE;
		for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 3000))
		{
			if (takeable(g, r, me, m) && (AiBot.victimOf(m) == null) && (me.calculateDistance2D(m) < best))
			{
				best = me.calculateDistance2D(m);
				next = m;
			}
		}
		final boolean reach = (next != null) && (best <= 600) && GeoEngine.getInstance().canMoveToTarget(me.getX(), me.getY(), me.getZ(), next.getX(), next.getY(), next.getZ(), me.getInstanceId());
		if (on == 0)
		{
			w.cornering = false;
			if (next == null)
			{
				return false;
			}
			// The review of 29.12 (third look): before a new gathering - the same rest as before a pull (the textbook's puller HP).
			final int hp = AiDungeonLab.percent(me.getCurrentHp(), me.getMaxHp());
			if (hp < AiDungeonLabTactic.pullerHp())
			{
				if (me.isAutoPlaying())
				{
					bot.stopHunting();
				}
				note(bot, live, "rests before it gathers the room " + r.id() + ": HP " + hp + "% of " + AiDungeonLabTactic.pullerHp() + "%");
				return true;
			}
		}
		else if (!w.cornering && ((next == null) || !reach || (on >= POLE_PACK) || (AiDungeonLab.percent(me.getCurrentHp(), me.getMaxHp()) < POLE_HP))) // Third look: the next one is out of reach and some are on it - it fights them, it does not walk on.
		{
			w.cornering = true;
			if ((w.corner == null) || !r.id().equals(w.cornerRoom))
			{
				w.corner = corner(me);
				w.cornerRoom = r.id();
			}
		}
		bot.getHunt().labRoom(r.name(), me.getX(), me.getY(), me.getZ(), 1, false);
		if (!w.cornering)
		{
			if (!reach)
			{
				walk(bot, me, live, next.getX(), next.getY(), next.getZ(), "to gather the room " + r.id() + " (" + on + " on it)");
				return true;
			}
			hit(bot, me, next, null);
			note(bot, live, "gathers the room " + r.id() + ": takes one more (" + on + " on it)");
			return true;
		}
		final int[] c = w.corner;
		if ((c != null) && (Math.hypot(me.getX() - c[0], me.getY() - c[1]) > 50))
		{
			if (me.isAutoPlaying())
			{
				bot.stopHunting();
			}
			final AiMove.Result res = bot.getMove().go(c[0], c[1], c[2], 30, "dungeon lab: into the corner with " + on + " on it");
			if (res != AiMove.Result.BLOCKED)
			{
				note(bot, live, "runs into the corner with " + on + " on it");
				return true;
			}
			w.corner = null; // No way there: it fights where it stands.
		}
		bot.fightBack();
		note(bot, live, (c == null ? "no corner found - fights where it stands: " : "in the corner: ") + on + " on it");
		return true;
	}

	/**
	 * A corner near the bot by the geodata: where a wall is met in a direction and another one along it, the place with the fewest
	 * open directions around; {@code null} - no wall within reach.
	 */
	private static int[] corner(Player me)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		int[] best = null;
		int bestOpen = 9;
		double bestFar = Double.MAX_VALUE;
		for (int a = 0; a < 16; a++)
		{
			final double dir = (a * Math.PI) / 8;
			final Location wall = geo.getValidLocation(me.getX(), me.getY(), me.getZ(), me.getX() + (int) (Math.cos(dir) * 1200), me.getY() + (int) (Math.sin(dir) * 1200), me.getZ(), me.getInstanceId());
			if (Math.hypot(wall.getX() - me.getX(), wall.getY() - me.getY()) > 1100)
			{
				continue; // No wall this way.
			}
			for (int side = -1; side <= 1; side++)
			{
				// The place at the wall itself, and where the wall ends to the left and to the right of it.
				final double along = dir + ((side * Math.PI) / 2);
				final Location at = side == 0 ? wall : geo.getValidLocation(wall.getX(), wall.getY(), wall.getZ(), wall.getX() + (int) (Math.cos(along) * 700), wall.getY() + (int) (Math.sin(along) * 700), wall.getZ(), me.getInstanceId());
				int open = 0;
				for (int b = 0; b < 8; b++)
				{
					final double look = (b * Math.PI) / 4;
					open += geo.canMoveToTarget(at.getX(), at.getY(), at.getZ(), at.getX() + (int) (Math.cos(look) * 150), at.getY() + (int) (Math.sin(look) * 150), at.getZ(), me.getInstanceId()) ? 1 : 0;
				}
				final double far = Math.hypot(at.getX() - me.getX(), at.getY() - me.getY());
				if ((open > 0) && ((open < bestOpen) || ((open == bestOpen) && (far < bestFar))))
				{
					bestOpen = open;
					bestFar = far;
					best = new int[]
					{
						at.getX(),
						at.getY(),
						at.getZ()
					};
				}
			}
		}
		return best;
	}

	/**
	 * Owner 26.12: "the room is empty - the whole group goes to the next one together". Everybody walks towards the room and stops
	 * {@link AiDungeonLabTactic#CAMP_GAP} before its edge, on the way it came by - there is the pull point (quiz 28.12); the owner's
	 * own mark of the room comes first. Monsters on the way are fought, nobody is left behind with them.
	 */
	private static void move(AiBot bot, Player me, AiDungeonLab.Live live, AiDungeonLabState.Group g, Walk w)
	{
		final AiDungeonLabState.Room to = roomOf(g, g.roomAt);
		if (to == null)
		{
			stand(bot, me, live);
			return;
		}
		if (bot.isUnderAttack())
		{
			bot.getHunt().labRoom("on the way", me.getX(), me.getY(), me.getZ(), 1, false);
			bot.fightBack();
			note(bot, live, "on the way to the room " + to.id() + ": fights what is on it");
			return;
		}
		if (me.isInParty())
		{
			for (Player mate : me.getParty().getMembers())
			{
				if ((mate != me) && !mate.isDead() && (me.calculateDistance2D(mate) <= 3000) && (onIt(mate) > 0))
				{
					bot.getHunt().labRoom("on the way", mate.getX(), mate.getY(), mate.getZ(), 0, false);
					bot.huntTick();
					note(bot, live, "on the way to the room " + to.id() + ": helps " + mate.getName() + " with monsters on it");
					return;
				}
			}
		}
		if (me.isAutoPlaying())
		{
			bot.stopHunting();
		}
		final int[] camp = w.camp;
		if (camp == null)
		{
			if (atEdge(g, to, me.getX(), me.getY(), AiDungeonLabTactic.CAMP_GAP))
			{
				note(bot, live, "stands " + AiDungeonLabTactic.CAMP_GAP + " before the edge of the room " + to.id());
				return;
			}
			final AiMove.Result res = bot.getMove().go(to.x(), to.y(), to.z(), shape(to) != null ? ARRIVE : leashOf(g, to) + AiDungeonLabTactic.CAMP_GAP, "dungeon lab: to the room " + to.id() + " with the group");
			note(bot, live, res == AiMove.Result.BLOCKED ? "NO WAY to the room " + to.id() + " from here" : "walks to the room " + to.id() + " with the group");
			return;
		}
		final int[] at = spot(g, bot.getName(), camp, me);
		if (Math.hypot(me.getX() - at[0], me.getY() - at[1]) > 60)
		{
			final AiMove.Result res = bot.getMove().go(at[0], at[1], camp[2], 40, "dungeon lab: to the pull point of the room " + to.id());
			note(bot, live, res == AiMove.Result.BLOCKED ? "NO WAY to the pull point of the room " + to.id() + " from here" : "walks to the pull point of the room " + to.id());
			return;
		}
		note(bot, live, "at the pull point of the room " + to.id());
	}

	/** A member's own place at the pull point - nobody inside another (owner 26.12); a place behind a wall is the point itself. */
	private static int[] spot(AiDungeonLabState.Group g, String name, int[] camp, Player me)
	{
		int n = 0;
		for (String member : names(g))
		{
			if (member.equalsIgnoreCase(name))
			{
				break;
			}
			n++;
		}
		final int[] d = AiDungeonLabTactic.fan(n);
		final int x = camp[0] + (d[0] / 2);
		final int y = camp[1] + (d[1] / 2);
		return org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance().canMoveToTarget(camp[0], camp[1], camp[2], x, y, camp[2], me.getInstanceId()) ? new int[]
		{
			x,
			y
		} : new int[]
		{
			camp[0],
			camp[1]
		};
	}

	/** AUTO, the group's tick. */
	private static void autoTick(AiDungeonLabState.Group g, List<AiBot> bots, long now)
	{
		final Walk w = walkOf(g.id);
		if ("DONE".equals(g.phase))
		{
			return;
		}
		final Player first = bots.get(0).getPlayer();
		if (!w.opened)
		{
			w.opened = true;
			way(g, w, bots);
			w.levelAtStart = level(bots);
			final int[] levels = levels(g);
			say(g, "AUTO: " + bots.size() + " alive, level " + w.levelAtStart + " - " + (w.corridor ? "pulls " + AiDungeonLabTactic.packSize(bots.size()) + " at a time to a point before the room" : "clears the rooms where it stands") + (g.liveRooms != null ? "; the nearest room first, none above level " : "; rooms of level " + (w.levelAtStart - AiDungeonLabTactic.LEVEL_BELOW) + "..") + (w.levelAtStart + (w.corridor ? AiDungeonLabTactic.LEVEL_ABOVE : AiDungeonLabTactic.LEVEL_ABOVE_BIG)), first.getX(), first.getY(), first.getZ());
			final int at = next(g, bots, levels, 0, w.levelAtStart);
			if (at < 0)
			{
				finish(g, w, bots, AiDungeonLabTactic.end(levels, 0, w.levelAtStart, bots.size()), now);
				return;
			}
			enter(g, w, at, levels[at], now, first);
			return;
		}
		if (!w.corridor)
		{
			sweep(g, bots, now);
			return;
		}
		if (!"MOVE".equals(g.phase))
		{
			trainTick(g, bots, now);
			return;
		}
		final AiDungeonLabState.Room to = roomOf(g, g.roomAt);
		if (to == null)
		{
			return;
		}
		if (w.camp == null)
		{
			if (!idle(bots))
			{
				w.busyAt = now;
			}
			// The review of 29.12 ("the group is stuck between two rooms next to each other"): the pull point of the room the group goes
			// to is looked for first; another room on the way is taken only while nobody stands at the edge of this one - else a bot at
			// the edges of two rooms turned the group from one to the other every second and nothing was pulled.
			for (AiBot b : bots)
			{
				final Player p = b.getPlayer();
				if (atEdge(g, to, p.getX(), p.getY(), AiDungeonLabTactic.CAMP_GAP + 60))
				{
					w.camp = new int[]
					{
						p.getX(),
						p.getY(),
						p.getZ()
					};
					w.campAt = now;
					AiDungeonLabState.setFound(campKey(g, to), w.camp); // ADR-1001: shown on the map; the owner may move it and fix it there.
					final int[] stop = w.camp;
					order(() -> b.getMove().go(stop[0], stop[1], stop[2], 40, "dungeon lab: to the pull point of the room " + to.id())); // It stops here, not a tick later inside the room.
					say(g, "AUTO: the pull point of the room " + to.id() + " - where " + b.getName() + " came within " + AiDungeonLabTactic.CAMP_GAP + " of its edge", p.getX(), p.getY(), p.getZ());
					break;
				}
			}
			if ((w.camp == null) && (g.liveRooms != null) && nearerRoom(g, w, bots, now))
			{
				return;
			}
			if ((w.camp == null) && ((now - Math.max(g.phaseSince, w.busyAt)) > MOVE_MAX_MS) && idle(bots))
			{
				say(g, "AUTO: nobody came to the room " + to.id() + " in " + (MOVE_MAX_MS / 1000) + " s", first.getX(), first.getY(), first.getZ());
				final int[] levels = levels(g);
				final int after = g.liveRooms == null ? -1 : next(g, bots, levels, g.roomAt + 1, level(bots));
				if (after < 0)
				{
					finish(g, w, bots, null, now);
				}
				else
				{
					enter(g, w, after, levels[after], now, first); // ADR-1005: a room of the world with no way to it is passed by, the walk goes on.
				}
			}
			return;
		}
		boolean all = true;
		for (AiBot b : bots)
		{
			all &= Math.hypot(b.getPlayer().getX() - w.camp[0], b.getPlayer().getY() - w.camp[1]) <= AiDungeonLabTactic.CAMP_RADIUS;
		}
		if ((all || ((now - w.campAt) > GATHER_MS)) && idle(bots))
		{
			phase(g, g.roomAt, "REST", now, (all ? "the group is" : "not everybody came in " + (GATHER_MS / 1000) + " s - those who came are") + " at the pull point of the room " + to.id(), first);
		}
	}

	/**
	 * How the group walks: pulls to a point before the room (a small group) or clears the rooms where it stands. Owner 29.12: a bot
	 * of the world alone with a polearm, dressed by the grade and buffed, does not pull one by one - it takes the room. Only a bot
	 * of the world: in the lab the way is the owner's number on the page.
	 */
	/** The review of 29.12 (third look): who is in the group now, by name - one left and another came is a change too. */
	private static String crew(List<AiBot> bots)
	{
		final List<String> names = new ArrayList<>();
		for (AiBot b : bots)
		{
			names.add(b.getName().toLowerCase(java.util.Locale.ROOT));
		}
		java.util.Collections.sort(names);
		return String.join(",", names);
	}

	private static void way(AiDungeonLabState.Group g, Walk w, List<AiBot> bots)
	{
		w.members = crew(bots);
		w.pole = (g.liveRooms != null) && (bots.size() == 1) && AiPull.pole(bots.get(0).getPlayer());
		w.corridor = AiDungeonLabTactic.corridor(bots.size()) && !w.pole;
	}

	/** AUTO: the group turns to the room {@code at} of its list. */
	private static void enter(AiDungeonLabState.Group g, Walk w, int at, int level, long now, Player where)
	{
		final AiDungeonLabState.Room r = roomOf(g, at);
		// The review of 29.12 (second look): between two rooms is the safe moment - the way of the walk follows who is in the group now
		// (a second bot joined the one with the polearm; a member left).
		final List<AiBot> now0 = alive(g);
		if (!now0.isEmpty() && !crew(now0).equals(w.members))
		{
			final boolean was = w.corridor;
			way(g, w, now0);
			if (was != w.corridor)
			{
				say(g, "AUTO: " + now0.size() + " alive now - " + (w.corridor ? "pulls to a point before the room" : "clears the rooms where it stands"));
			}
		}
		w.skip.clear();
		w.fails = 0;
		w.cornering = false;
		w.roomSince = now;
		final int[] mark = (r == null) || !w.corridor ? null : AiDungeonLabState.camp(campKey(g, r));
		w.camp = mark;
		w.busyAt = 0;
		w.campAt = mark == null ? 0 : now;
		progress(g, at, 0, w.corridor ? "MOVE" : "", now);
		say(g, "AUTO: to the room " + (r == null ? "?" : r.id()) + levelText(level) + (!w.corridor ? "" : mark != null ? ", the owner's pull point" : ", the pull point - " + AiDungeonLabTactic.CAMP_GAP + " before its edge on the way"), where.getX(), where.getY(), where.getZ());
	}

	/**
	 * Quiz 28.12 ("a test group writes its progress down and saves it"): no room is left - the walk is written to the group's record
	 * and to the timeline, the group stands as after the owner's "stop".
	 * @param end {@code null} - the way to the next room was not found
	 */
	private static void finish(AiDungeonLabState.Group g, Walk w, List<AiBot> bots, AiDungeonLabTactic.End end, long now)
	{
		final String why = end == null ? "no way to the next room" : switch (end)
		{
			case PATH -> "the last room of its level is cleared";
			case OUTGREW -> "the group outgrew this dungeon - every room is more than " + AiDungeonLabTactic.levelBelow() + " levels below it";
			case STRONG -> "the rooms left are too strong for it";
			case NO_ROOMS -> "the group has no rooms";
		};
		final String text = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(new java.util.Date(now)) + " AUTO is over: " + why + ". " + (g.dungeon.isEmpty() ? "" : g.dungeon + ": ") + "rooms cleared " + w.cleared + " of " + g.rooms.size() + (w.lastRoom.isEmpty() ? "" : ", the last " + w.lastRoom) + "; " + ((now - w.since) / 60_000) + " min; " + bots.size() + " alive; level " + w.levelAtStart + " -> " + level(bots) + "; " + (w.corridor ? "pulled to a point" : "cleared where it stood") + ".";
		AiDungeonLabState.report(g.id, text);
		progress(g, g.roomAt, 0, "DONE", now);
		say(g, text);
		if (g.liveRooms == null)
		{
			AiDungeonLab.stop(g.id);
		}
	}

	// ---------------------------------------------------------------- ADR-1005: a group of the world's bots (AiSignsWalk)

	/** The names of the group's members: of the lab - by its record, of the world - as AiSignsWalk wrote them this tick. */
	private static List<String> names(AiDungeonLabState.Group g)
	{
		if (g.liveNames != null)
		{
			return g.liveNames;
		}
		final List<String> out = new ArrayList<>();
		for (AiDungeonLabState.Spec s : AiDungeonLabState.members(g.id))
		{
			out.add(s.name());
		}
		return out;
	}

	private static boolean mine(AiDungeonLabState.Group g, Player mate)
	{
		return g.liveNames == null ? AiDungeonLab.is(mate.getName()) : names(g).stream().anyMatch(mate.getName()::equalsIgnoreCase);
	}

	private static AiDungeonLabState.Room roomBy(AiDungeonLabState.Group g, String id)
	{
		if (g.liveRooms == null)
		{
			return AiDungeonLabState.room(id);
		}
		final int at = g.rooms.indexOf(id);
		return (at < 0) || (at >= g.liveRooms.size()) ? null : g.liveRooms.get(at);
	}

	/** The group's place in its walk: of the lab - in the lab's record, of the world - in the group itself. */
	private static void progress(AiDungeonLabState.Group g, int roomAt, long emptySince, String phase, long phaseSince)
	{
		if (g.liveRooms == null)
		{
			AiDungeonLabState.progress(g.id, roomAt, emptySince, phase, phaseSince);
			return;
		}
		g.roomAt = roomAt;
		g.emptySince = emptySince;
		g.phase = phase == null ? "" : phase;
		g.phaseSince = phaseSince;
	}

	private static void say(AiDungeonLabState.Group g, String text)
	{
		say(g, text, 0, 0, 0);
	}

	/** A line of the group: of the lab - on its timeline, of the world - in the debug log of every member. */
	private static void say(AiDungeonLabState.Group g, String text, int x, int y, int z)
	{
		if (g.liveNames == null)
		{
			AiDungeonLabLog.add("SYS", "group " + g.id, text, x, y, z);
			return;
		}
		for (String member : g.liveNames)
		{
			if (AiDebugLog.on(member))
			{
				AiDebugLog.log(member, "SIGNS", "WALK " + text);
			}
		}
	}

	/** Do players that are not of the group stand in the room (seen from {@code from}): the room is taken. */
	private static boolean taken(AiDungeonLabState.Group g, AiDungeonLabState.Room r, Player from)
	{
		for (Player other : World.getVisibleObjectsInRange(from, Player.class, 5000))
		{
			if (!other.isDead() && !other.isGM() && !mine(g, other) && (Math.abs(other.getZ() - r.z()) < 400) && holds(r, leashOf(g, r), other.getX(), other.getY()))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The next room of the group's level from {@code from} on. The lab: the first that fits. The world (owner 28.12: "a room is
	 * taken - they try another one before they argue for it; every room is taken - then they may fight for one"): the first that
	 * fits and is free of strangers; none free - the first that fits.
	 * @return the index in the group's list, -1 - no room of its level is left
	 */
	private static int next(AiDungeonLabState.Group g, List<AiBot> bots, int[] levels, int from, int level)
	{
		final int first = AiDungeonLabTactic.nextFit(levels, from, level, bots.size());
		if (g.liveRooms == null)
		{
			return first;
		}
		if ((from > g.roomAt) && (g.roomAt >= 0) && (g.roomAt < g.rooms.size()))
		{
			walkOf(g.id).done.add(g.rooms.get(g.roomAt)); // The room it stands at is left behind.
		}
		return liveNext(g, bots, levels, level, false);
	}

	/**
	 * Owner 29.12 ("room after room on the way, one by one ... they died walking through the rooms to a far one"): a group of the
	 * world takes the nearest room it has not left behind, whatever is below its level; only a room too strong for it is passed.
	 * A room free of strangers comes first.
	 * @param freeOnly only a room no stranger stands in
	 * @return the index in the group's list, -1 - none
	 */
	private static int liveNext(AiDungeonLabState.Group g, List<AiBot> bots, int[] levels, int level, boolean freeOnly)
	{
		final Walk w = walkOf(g.id);
		final Player p = bots.get(0).getPlayer();
		final int top = level + AiDungeonLabTactic.levelAbove(bots.size());
		int best = -1;
		int bestFree = -1;
		double far = Double.MAX_VALUE;
		double farFree = Double.MAX_VALUE;
		for (int i = 0; i < g.rooms.size(); i++)
		{
			final AiDungeonLabState.Room r = roomOf(g, i);
			if ((r == null) || w.done.contains(r.id()) || ((levels[i] > 0) && (levels[i] > top)))
			{
				continue;
			}
			final double d = Math.hypot(p.getX() - r.x(), p.getY() - r.y());
			if (d < far)
			{
				far = d;
				best = i;
			}
			if ((d < farFree) && !taken(g, r, p))
			{
				farFree = d;
				bestFree = i;
			}
		}
		return freeOnly || (bestFree >= 0) ? bestFree : best;
	}

	/**
	 * Owner 29.12: on its way to a room the group came to the edge of another one it has not left behind, with live monsters of
	 * its level - that room is taken first, nobody walks through it.
	 */
	private static boolean nearerRoom(AiDungeonLabState.Group g, Walk w, List<AiBot> bots, long now)
	{
		final int[] levels = levels(g);
		final int top = level(bots) + AiDungeonLabTactic.levelAbove(bots.size());
		for (AiBot b : bots)
		{
			final Player p = b.getPlayer();
			for (int i = 0; i < g.rooms.size(); i++)
			{
				final AiDungeonLabState.Room r = i == g.roomAt ? null : roomOf(g, i);
				if ((r == null) || w.done.contains(r.id()) || ((levels[i] > 0) && (levels[i] > top)) || !atEdge(g, r, p.getX(), p.getY(), AiDungeonLabTactic.CAMP_GAP + 60) || !live(p, r, leashOf(g, r) + 200) || taken(g, r, p)) // The review of 29.12 (second look): not a room strangers stand in.
				{
					continue;
				}
				say(g, "AUTO: the room " + r.id() + " is on the way - it is taken first", p.getX(), p.getY(), p.getZ());
				enter(g, w, i, levels[i], now, p);
				return true;
			}
		}
		return false;
	}

	/** AiSignsWalk: one step of a member of a group of the world. */
	/**
	 * The review of 29.12 (third look), the blocker: under the lock of a live group (AiSignsWalk) the driver only decides. An order to
	 * a bot of the group other than the one whose thread runs (stop the hunt, walk) may take that bot's own locks (AiHunt.stopHunting
	 * writes the debug line through AiGoals.describe), while that bot's goals tick, holding them, waits for the group's lock - two
	 * threads stand for ever. So such an order is kept here and given after the lock is left - and by a thread of the pool, which
	 * holds no lock at all (the thread of the walk came here from its own bot's goals tick and still holds that bot's goals). The
	 * lab has no such lock: there {@link #order} runs at once. The order of the locks of the walk: a bot's goals - the group; a
	 * thread that holds the group takes nobody's goals.
	 */
	private static final ThreadLocal<List<Runnable>> HELD = new ThreadLocal<>();
	/** Who gives the kept orders: the server's thread pool (the harness puts its own). */
	static volatile java.util.concurrent.Executor _orders = r -> org.l2jmobius.commons.threads.ThreadPool.execute(r);

	/** AiSignsWalk, before the group's lock: the orders to the other bots are kept from here on. */
	static void ordersHold()
	{
		HELD.set(new ArrayList<>());
	}

	/** AiSignsWalk, after the group's lock: the kept orders, in their order. */
	static void ordersGo()
	{
		final List<Runnable> held = HELD.get();
		HELD.remove();
		if ((held == null) || held.isEmpty())
		{
			return;
		}
		_orders.execute(() ->
		{
			for (Runnable r : held)
			{
				try
				{
					r.run();
				}
				catch (RuntimeException e)
				{
					java.util.logging.Logger.getLogger(AiDungeonLabDrive.class.getName()).log(java.util.logging.Level.WARNING, "AiDungeonLabDrive: an order kept for after the lock failed", e);
				}
			}
		});
	}

	/** An order of the group's pulse to a bot that may be another thread's: at once in the lab, after the lock for a live group. */
	static void order(Runnable r)
	{
		final List<Runnable> held = HELD.get();
		if (held == null)
		{
			r.run();
		}
		else
		{
			held.add(r);
		}
	}

	/** How many orders wait for the lock to be left (the harness). */
	static int ordersHeld()
	{
		final List<Runnable> held = HELD.get();
		return held == null ? -1 : held.size();
	}

	static void liveBot(AiBot bot, Player me, AiDungeonLabState.Group g)
	{
		auto(bot, me, AiDungeonLab.live(bot.getName()), g);
	}

	/** AiSignsWalk: the pulse of a group of the world (the phases of its walk). */
	static void liveGroup(AiDungeonLabState.Group g, long now)
	{
		final List<AiBot> bots = alive(g);
		if (!bots.isEmpty())
		{
			autoTick(g, bots, now);
		}
	}

	/**
	 * AiSignsWalk (AiRival: strangers took the group's monster): the group leaves its room to them when a free room of its level is
	 * ahead - no quarrel.
	 * @return {@code true} - the group goes on to a free room
	 */
	static boolean liveGivesWay(AiDungeonLabState.Group g, long now)
	{
		final List<AiBot> bots = alive(g);
		final Walk w = WALKS.get(g.id);
		if (bots.isEmpty() || (w == null) || !w.opened || "DONE".equals(g.phase) || "PULL".equals(g.phase) || "BACK".equals(g.phase) || "FIGHT".equals(g.phase))
		{
			return false; // A pull is on its way: the monsters on the group come first.
		}
		final int[] levels = levels(g);
		final String here = g.rooms.get(g.roomAt);
		final boolean added = w.done.add(here);
		final int to = liveNext(g, bots, levels, level(bots), true);
		if (to < 0)
		{
			if (added)
			{
				w.done.remove(here);
			}
			return false;
		}
		final AiDungeonLabState.Room left = roomOf(g, g.roomAt);
		say(g, "AUTO: strangers took the room " + (left == null ? "?" : left.id()) + " - a free room is ahead, no quarrel");
		enter(g, w, to, levels[to], now, bots.get(0).getPlayer());
		return true;
	}

	/** AiSignsWalk: the group is gone - its walk is forgotten. */
	static void liveCloses(int group)
	{
		WALKS.remove(group);
	}

	// ---------------------------------------------------------------- the group's tick (the lab's pulse)

	private static List<AiBot> alive(AiDungeonLabState.Group g)
	{
		final List<AiBot> out = new ArrayList<>();
		for (String member : names(g))
		{
			final AiBot bot = AiDungeonLab.botOf(member);
			if ((bot != null) && !bot.getPlayer().isDead())
			{
				out.add(bot);
			}
		}
		return out;
	}

	private static int onIt(Player p)
	{
		final Creature pet = p.getSummon(); // Owner 29.12: a monster on its pet is on it - the pet pulls for a summoner.
		return World.getVisibleObjectsInRange(p, Monster.class, AiDungeonLab.ON_ME_RANGE, m -> AiBot.onMe(m, p) || ((pet != null) && (AiBot.victimOf(m) == pet))).size();
	}

	/** Nobody of them has a monster on it and nobody holds a live monster in its target. */
	private static boolean idle(List<AiBot> bots)
	{
		for (AiBot b : bots)
		{
			final Player p = b.getPlayer();
			if ((onIt(p) > 0) || ((p.getTarget() instanceof Monster m) && !m.isAlikeDead() && p.isInCombat()))
			{
				return false;
			}
		}
		return true;
	}

	/** A started group, every {@value AiDungeonLab#TICK_MS} ms: when to go to the next room, the phases of a train. */
	static void groupTick(AiDungeonLabState.Group g, long now)
	{
		final List<AiBot> bots = alive(g);
		if (bots.isEmpty())
		{
			return;
		}
		if (g.mode == AiDungeonLabState.Mode.SWEEP)
		{
			sweep(g, bots, now);
		}
		else if (g.mode == AiDungeonLabState.Mode.TRAIN)
		{
			trainTick(g, bots, now);
		}
		else if (g.mode == AiDungeonLabState.Mode.AUTO)
		{
			autoTick(g, bots, now);
		}
	}

	/** The review of 29.12 (third look): a live group that clears a room where it stands leaves it after this long, done or not. */
	static final long ROOM_MAX_MS = 15 * 60_000L;

	private static void sweep(AiDungeonLabState.Group g, List<AiBot> bots, long now)
	{
		final boolean auto = g.mode == AiDungeonLabState.Mode.AUTO;
		final AiDungeonLabState.Room r = roomOf(g, g.roomAt);
		if ((r == null) || (!auto && (g.rooms.size() < 2)))
		{
			return;
		}
		final int leash = leashOf(g, r);
		boolean there = false;
		for (AiBot b : bots)
		{
			there |= Math.hypot(b.getPlayer().getX() - r.x(), b.getPlayer().getY() - r.y()) <= (leash + 300);
		}
		// Owner 26.12 ("ran past a whole room of monsters"): a room is done only when no live monster stands inside its leash.
		if (there)
		{
			for (Monster m : World.getVisibleObjectsInRange(bots.get(0).getPlayer(), Monster.class, 5000))
			{
				// The review of 29.12 (third look): a live group counts only what it may take - a stranger's monster or one too strong
				// for it by the textbook is nobody's to wait for (the lab counts every monster, as before).
				if (!m.isAlikeDead() && !m.isRaid() && (Math.abs(m.getZ() - r.z()) < 400) && holds(r, leash, m.getX(), m.getY()) && ((g.liveRooms == null) || takeable(g, r, bots.get(0).getPlayer(), m)))
				{
					there = false;
					break;
				}
			}
		}
		final Walk walk = walkOf(g.id);
		final boolean late = auto && (g.liveRooms != null) && (walk.roomSince > 0) && ((now - walk.roomSince) >= ROOM_MAX_MS) && idle(bots);
		if (late)
		{
			say(g, "AUTO: " + (ROOM_MAX_MS / 60_000) + " min in the room " + r.id() + " and it is not done - the next room", r.x(), r.y(), r.z());
		}
		else if (!there || !idle(bots))
		{
			if (g.emptySince != 0)
			{
				progress(g, g.roomAt, 0, g.phase, g.phaseSince);
			}
			return;
		}
		if (!late && (g.emptySince == 0))
		{
			progress(g, g.roomAt, now, g.phase, g.phaseSince);
			return;
		}
		if (auto && (late || ((now - g.emptySince) >= (g.param("emptySec") * 1000L))))
		{
			// ADR-1001 (owner 26.12): forward only, to the end of the dungeon, and only the rooms of the group's level.
			final Walk w = walkOf(g.id);
			w.cleared++;
			w.lastRoom = r.id();
			final int[] levels = levels(g);
			final int next = next(g, bots, levels, g.roomAt + 1, level(bots));
			if (next < 0)
			{
				finish(g, w, bots, AiDungeonLabTactic.end(levels, g.roomAt + 1, level(bots), bots.size()), now);
				return;
			}
			say(g, "AUTO: the room " + r.id() + " is " + (late ? "left" : "idle for " + g.param("emptySec") + " s") + " - to the room " + g.rooms.get(next) + levelText(levels[next]), r.x(), r.y(), r.z());
			enter(g, w, next, levels[next], now, bots.get(0).getPlayer()); // The review of 29.12 (third look): the same door as the pull's walk - who is in the group now decides the way.
			return;
		}
		if ((now - g.emptySince) >= (g.param("emptySec") * 1000L))
		{
			final int next = (g.roomAt + 1) % g.rooms.size();
			progress(g, next, 0, g.phase, g.phaseSince);
			say(g, "SWEEP: the room " + r.id() + " is idle for " + g.param("emptySec") + " s - to the room " + g.rooms.get(next), r.x(), r.y(), r.z());
		}
	}

	private static void phase(AiDungeonLabState.Group g, int roomAt, String phase, long now, String why, Player at)
	{
		progress(g, roomAt, 0, phase, now);
		say(g, (g.mode == AiDungeonLabState.Mode.AUTO ? "AUTO: " : "TRAIN: ") + (g.phase.isEmpty() ? "-" : g.phase) + " -> " + phase + ": " + why, at == null ? 0 : at.getX(), at == null ? 0 : at.getY(), at == null ? 0 : at.getZ());
	}

	private static void trainTick(AiDungeonLabState.Group g, List<AiBot> bots, long now)
	{
		final boolean auto = g.mode == AiDungeonLabState.Mode.AUTO;
		final Walk w = walkOf(g.id);
		final AiDungeonLabState.Room camp = campRoom(g);
		if ((camp == null) || (!auto && (g.rooms.size() < 2)))
		{
			return;
		}
		AiBot puller = null;
		for (AiBot b : bots)
		{
			if (b.getName().equalsIgnoreCase(pullerName(g)))
			{
				puller = b;
			}
		}
		// The review of 29.12 (second look): the group changed while it rests (a fighter joined a mage) - the puller is chosen anew.
		final boolean changed = auto && (puller != null) && "REST".equals(g.phase) && !crew(bots).equals(w.pulls);
		if (auto && ((puller == null) || changed))
		{
			// Instruction 4: the melee fighter pulls; no fighter, or the bot is alone - it pulls itself. The code chooses, not the page.
			final String old = changed ? "" : w.puller;
			w.pulls = crew(bots);
			final List<String> roles = new ArrayList<>();
			int leader = -1;
			for (AiBot b : bots)
			{
				final Player p = b.getPlayer();
				leader = p.isInParty() && p.getParty().isLeader(p) ? roles.size() : leader;
				roles.add(AiTactics.role(p).name());
			}
			final int pick = AiDungeonLabTactic.puller(roles, leader);
			final boolean same = (puller != null) && puller.getName().equals(bots.get(pick).getName());
			puller = bots.get(pick);
			w.puller = puller.getName();
			if (!same)
			{
				say(g, "AUTO: " + w.puller + " (" + roles.get(pick) + ") pulls" + (old.isEmpty() ? "" : " - " + old + " is dead or gone") + "; a pull takes " + AiDungeonLabTactic.packSize(bots.size()) + " with " + bots.size() + " alive");
			}
			if ("PULL".equals(g.phase) || "BACK".equals(g.phase))
			{
				phase(g, g.roomAt, "REST", now, "the puller " + old + " is down - the group rests at its point", null);
				return;
			}
		}
		if (puller == null)
		{
			if (!"DOWN".equals(g.phase))
			{
				phase(g, g.roomAt, "DOWN", now, "the puller " + g.puller + " is dead or gone - the group holds its room", null);
			}
			return;
		}
		final Player pp = puller.getPlayer();
		if (g.liveRooms == null)
		{
			AiSocial.setLeader(pp.getParty(), pp); // The puller leads the party: a member's hunt follows and assists the leader, a puller goes first.
		}
		final int on = onIt(pp);
		final int hp = AiDungeonLab.percent(pp.getCurrentHp(), pp.getMaxHp());
		switch (g.phase)
		{
			case "", "DOWN" -> phase(g, g.roomAt, "REST", now, "the group gathers at the room " + camp.id(), pp);
			case "REST" ->
			{
				// ADR-1001 (owner 27.12, confirmed): the HP is waited for only on the puller - the healer heals it between the pulls.
				final int hpNeed = auto ? AiDungeonLabTactic.pullerHp() : g.param("waitHp");
				String waits = hp < hpNeed ? puller.getName() + " (the puller) HP " + hp + "% of " + hpNeed + "%" : null;
				int fighters = 0;
				for (AiBot b : bots)
				{
					fighters += AiGroup.isMystic(b.getPlayer()) ? 0 : 1;
				}
				for (AiBot b : bots)
				{
					// Quiz 28.12: fighters for half of the group - only the healer's mana; else what the last pull cost, and a spare.
					final Player p = b.getPlayer();
					final int m = AiDungeonLab.percent(p.getCurrentMp(), p.getMaxMp());
					final int need = AiDungeonLabTactic.manaNeed(w.spent.getOrDefault(b.getName(), -1), g.param("waitMp"));
					if ((waits == null) && AiDungeonLabTactic.waitsMana(fighters, bots.size(), AiGroup.isMystic(p), AiGroup.isHealer(p), m, need))
					{
						waits = b.getName() + " MP " + m + "% of " + ((fighters * 2) >= bots.size() ? AiDungeonLabTactic.healerMp() : need) + "%";
					}
				}
				if (waits != null)
				{
					final String who = waits.substring(0, waits.indexOf(' '));
					if (!who.equals(w.waits))
					{
						w.waits = who;
						say(g, "REST: waits for " + waits, pp.getX(), pp.getY(), pp.getZ());
					}
					return;
				}
				w.waits = "";
				if (!idle(bots) || (Math.hypot(pp.getX() - camp.x(), pp.getY() - camp.y()) > (campLeash(g, camp) + 300)))
				{
					return;
				}
				if (auto)
				{
					final AiDungeonLabState.Room room = roomOf(g, g.roomAt);
					// The review of 29.12 (second look): a room of the world with nothing the puller may take (every monster is somebody
					// else's, too strong for the group, or one its spell does not work on) is left as an empty one.
					final boolean none = (room != null) && (g.liveRooms != null) && live(pp, room, leashOf(g, room) + 200) && !anyTakeable(g, room, pp);
					if (none)
					{
						say(g, "AUTO: nothing in the room " + room.id() + " for " + puller.getName() + " to take - the next room", pp.getX(), pp.getY(), pp.getZ());
					}
					if ((room == null) || none || !live(pp, room, leashOf(g, room) + 200))
					{
						// Owner 26.12: the room is empty - the whole group goes to the next one and sets its pull point there.
						w.cleared += none ? 0 : 1;
						w.lastRoom = room == null ? "" : room.id();
						final int[] levels = levels(g);
						final int next = next(g, bots, levels, g.roomAt + 1, level(bots));
						if (next < 0)
						{
							finish(g, w, bots, AiDungeonLabTactic.end(levels, g.roomAt + 1, level(bots), bots.size()), now);
						}
						else
						{
							enter(g, w, next, levels[next], now, pp);
						}
						return;
					}
				}
				for (AiBot b : bots)
				{
					w.mpAtPull.put(b.getName(), AiDungeonLab.percent(b.getPlayer().getCurrentMp(), b.getPlayer().getMaxMp()));
				}
				final int next = auto ? g.roomAt : g.roomAt <= 0 ? 1 : (g.roomAt % (g.rooms.size() - 1)) + 1;
				final AiDungeonLabState.Room to = roomOf(g, next);
				w.pick = 0;
				phase(g, next, "PULL", now, "everybody is ready - " + puller.getName() + " goes for the room " + (to == null ? "?" : to.id()), pp);
				// The review of 29.12 ("the summoner walks into the room with its pet"): a puller that does not go for the monster itself
				// (its pet goes, or its spell flies from where it stands) gets no order to walk into the room.
				if ((to != null) && !pullsFromAfar(pp))
				{
					final AiBot goes = puller;
					order(() ->
					{
						goes.stopHunting();
						goes.getMove().go(to.x(), to.y(), to.z(), ARRIVE, "dungeon lab: to pull the room " + to.id());
					});
				}
			}
			case "PULL" ->
			{
				final AiDungeonLabState.Room to = roomOf(g, g.roomAt);
				boolean arrived = (to != null) && (Math.hypot(pp.getX() - to.x(), pp.getY() - to.y()) <= (ARRIVE + 100));
				if (arrived)
				{
					// A live monster of the room is still there: the puller is on its way to it - "stood in the room" is not yet true.
					for (Monster m : World.getVisibleObjectsInRange(pp, Monster.class, 3000))
					{
						if (!m.isAlikeDead() && !m.isRaid() && (Math.abs(m.getZ() - pp.getZ()) < 300) && holds(to, leashOf(g, to) + 200, m.getX(), m.getY()))
						{
							arrived = false;
							break;
						}
					}
				}
				if (arrived && (g.emptySince == 0))
				{
					progress(g, g.roomAt, now, g.phase, g.phaseSince); // The clock of standing in the pulled room.
				}
				final int pack = packOf(g);
				final String why = on >= pack ? on + " monsters on it (a pull takes " + pack + ")" : hp < g.param("pullerHp") ? "its HP " + hp + "% is below pullerHp " + g.param("pullerHp") + "%, " + on + " on it" : (now - g.phaseSince) > (g.param("trainSec") * 1000L) ? "trainSec " + g.param("trainSec") + " s passed, " + on + " on it" : arrived && (g.emptySince != 0) && ((now - g.emptySince) >= PULL_STAND_MS) ? "stood in the room, " + on + " on it" : null;
				if (why != null)
				{
					phase(g, g.roomAt, "BACK", now, why, pp);
					final AiBot back = puller;
					order(() ->
					{
						back.stopHunting();
						back.getMove().go(camp.x(), camp.y(), camp.z(), ARRIVE, "dungeon lab: back to the group with the train");
					});
				}
			}
			case "BACK" ->
			{
				if (Math.hypot(pp.getX() - camp.x(), pp.getY() - camp.y()) <= 250)
				{
					phase(g, g.roomAt, "FIGHT", now, puller.getName() + " is back with " + on + " on it", pp);
				}
			}
			case "FIGHT" ->
			{
				if (!idle(bots))
				{
					if (g.emptySince != 0)
					{
						progress(g, g.roomAt, 0, g.phase, g.phaseSince);
					}
				}
				else if (g.emptySince == 0)
				{
					progress(g, g.roomAt, now, g.phase, g.phaseSince);
				}
				else if ((now - g.emptySince) >= FIGHT_QUIET_MS)
				{
					for (AiBot b : bots)
					{
						final Integer before = w.mpAtPull.get(b.getName());
						if (before != null)
						{
							w.spent.put(b.getName(), Math.max(0, before - AiDungeonLab.percent(b.getPlayer().getCurrentMp(), b.getPlayer().getMaxMp())));
						}
					}
					phase(g, g.roomAt, "REST", now, "the train is dead", pp);
				}
			}
			default -> phase(g, g.roomAt, "REST", now, "unknown phase " + g.phase, pp);
		}
	}
}
