/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Raid lab (owner quiz 27.12): a tool to debug a raid fight by hand - a test copy of any raid boss next to the GM (drop and
 * experience as the real one gives, no respawn), a real boss raised at once after its death, the squad brought to the GM, the fight
 * facts of the bosses in the lab's timeline. The test characters are the dungeon lab's (one place gives items out).
 * Body file: core calls are allowed here (spawns, the raid boss manager, the world around the GM).
 */
package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.npc.RaidBossStatus;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.actor.instance.RaidBoss;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.entity.spawns.Spawn;
import org.l2jmobius.gameserver.managers.RaidBossSpawnManager;
import org.l2jmobius.gameserver.util.StatSet;

/**
 * The raid lab's hands; a family with a facade - outside it only {@code AiRaidLab.*} is called (the page comes through
 * {@link AiRaidLabApi#handle}). Nothing acts by itself: a boss appears and a squad moves only by a button of the page.
 * <p>
 * A test boss is a spawn of the boss's own template without a respawn. The core writes the death of any {@code RaidBoss} into the
 * record of the real boss of that id ({@code RaidBoss#doDie} -> {@code RaidBossSpawnManager#updateStatus}): the lab remembers the
 * record before the test boss appears and puts it back when the test boss dies ({@link #repair}).
 */
final class AiRaidLab
{
	private static final Logger LOGGER = Logger.getLogger(AiRaidLab.class.getName());
	/** A test boss appears this far in front of the GM. */
	static final int SPAWN_AHEAD = 400;
	/** Raid bosses are looked for this far around the GM. */
	static final int NEAR = 5_000;
	/** At most so many test bosses at once. */
	static final int MAX_TESTS = 5;
	static final long PULSE_MS = 1_000;
	/** A fact line of a boss when its HP moved this many percent (a new target, a death - at once). */
	static final int HP_STEP = 5;

	/** A test boss of the lab and the real boss's record as it was before it. */
	static final class Test
	{
		final Npc npc;
		final int bossId;
		final String name;
		/** The real boss of this id was alive when the test one appeared. */
		final RaidBoss realAlive;
		final long realRespawn;
		final boolean realScheduled;
		final boolean defined;
		volatile boolean deadSeen;

		Test(Npc npc, int bossId, String name, RaidBoss realAlive, long realRespawn, boolean realScheduled, boolean defined)
		{
			this.npc = npc;
			this.bossId = bossId;
			this.name = name;
			this.realAlive = realAlive;
			this.realRespawn = realRespawn;
			this.realScheduled = realScheduled;
			this.defined = defined;
		}
	}

	/** What the pulse said about a boss last. */
	private static final class Seen
	{
		int hp = -1;
		String target = "";
		boolean dead;
		/** The experience of every lab bot when the fight began: the gain is told at the boss's death. */
		Map<String, Long> exp;
	}

	private static final Map<Integer, Test> TESTS = new ConcurrentHashMap<>();
	private static final Map<Integer, Seen> SEEN = new ConcurrentHashMap<>();

	private AiRaidLab()
	{
	}

	/** Server start: the record, the pulse. Nothing acts. */
	static void init()
	{
		AiRaidLabState.load();
		ThreadPool.scheduleAtFixedRate(AiRaidLab::pulse, 5_000, PULSE_MS);
	}

	// ---------------------------------------------------------------- pure rules (the harness)

	/** Pure: the point {@code ahead} in front of somebody who looks by the core's heading (0..65535, 0 - east). */
	static int[] ahead(int x, int y, int heading, int ahead)
	{
		final double a = ((heading & 0xFFFF) / 65536.0) * 2 * Math.PI;
		return new int[]
		{
			x + (int) Math.round(Math.cos(a) * ahead),
			y + (int) Math.round(Math.sin(a) * ahead)
		};
	}

	/** Pure: is a new fact line due - the first, a death, another target, HP moved by {@link #HP_STEP}. */
	static boolean factDue(int lastHp, String lastTarget, boolean lastDead, int hp, String target, boolean dead)
	{
		return (lastHp < 0) || (dead != lastDead) || !target.equals(lastTarget) || (Math.abs(hp - lastHp) >= HP_STEP);
	}

	/** Pure: the template is a raid boss the lab may copy (an epic keeps its state in its script - never). */
	static String copyRefusal(boolean exists, boolean raidBoss, boolean grandBoss)
	{
		return !exists ? "no such NPC" : grandBoss ? "an epic boss is never copied (its script keeps the state in the base)" : !raidBoss ? "not a raid boss" : null;
	}

	// ---------------------------------------------------------------- the real boss's record

	@SuppressWarnings("unchecked")
	private static Map<Integer, ScheduledFuture<?>> schedules()
	{
		try
		{
			final Field f = RaidBossSpawnManager.class.getDeclaredField("_schedules");
			f.setAccessible(true);
			return (Map<Integer, ScheduledFuture<?>>) f.get(null);
		}
		catch (ReflectiveOperationException | RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiRaidLab: the respawn schedules of the core are not readable", e);
			return null;
		}
	}

	/** The test boss died: the core wrote its death into the real boss's record - the record goes back to what it was. */
	private static void repair(Test t)
	{
		if (!t.defined)
		{
			return;
		}
		final RaidBossSpawnManager mgr = RaidBossSpawnManager.getInstance();
		final Map<Integer, ScheduledFuture<?>> schedules = schedules();
		if (!t.realScheduled && (schedules != null))
		{
			final ScheduledFuture<?> made = schedules.remove(t.bossId);
			if (made != null)
			{
				made.cancel(false);
			}
		}
		final StatSet info = mgr.getStoredInfo().get(t.bossId);
		if (info != null)
		{
			info.set("respawnTime", t.realRespawn);
			if ((t.realAlive != null) && !t.realAlive.isDead())
			{
				info.set("currentHP", t.realAlive.getCurrentHp());
				info.set("currentMP", t.realAlive.getCurrentMp());
			}
		}
		if ((t.realAlive != null) && !t.realAlive.isDead())
		{
			t.realAlive.setRaidStatus(RaidBossStatus.ALIVE);
		}
		AiDungeonLab.note("raid", "the record of the real " + t.name + " is put back (" + (t.realAlive != null ? "alive" : t.realScheduled ? "waits for its respawn as before" : "as before") + ")", 0, 0, 0);
	}

	// ---------------------------------------------------------------- bosses

	/** A test copy of a raid boss in front of the GM. @return the key (object id) as a string, or "!" + the reason */
	static String spawnTest(int bossId, String gmName)
	{
		final Player gm = AiDungeonLab.gm(gmName);
		if (gm == null)
		{
			return "!no GM in the game";
		}
		final NpcTemplate template = NpcData.getInstance().getTemplate(bossId);
		final String refusal = copyRefusal(template != null, (template != null) && template.isType("RaidBoss"), (template != null) && template.isType(AiPowersCheck.GRAND_BOSS));
		if (refusal != null)
		{
			return "!" + refusal;
		}
		TESTS.values().removeIf(t -> !t.npc.isSpawned());
		if (TESTS.size() >= MAX_TESTS)
		{
			return "!at most " + MAX_TESTS + " test bosses at once - remove one";
		}
		for (Test t : TESTS.values())
		{
			if ((t.bossId == bossId) && !t.npc.isDead())
			{
				return "!a test " + t.name + " stands already - remove it first";
			}
		}
		final RaidBossSpawnManager mgr = RaidBossSpawnManager.getInstance();
		final boolean defined = mgr.isDefined(bossId);
		final RaidBoss real = defined ? mgr.getBosses().get(bossId) : null;
		final StatSet info = defined ? mgr.getStoredInfo().get(bossId) : null;
		final Map<Integer, ScheduledFuture<?>> schedules = defined ? schedules() : null;
		if (defined && (schedules == null))
		{
			return "!the core's respawn schedules are not readable - a test copy would spoil the real boss's record";
		}
		final int[] at = ahead(gm.getX(), gm.getY(), gm.getHeading(), SPAWN_AHEAD);
		try
		{
			final Spawn spawn = new Spawn(template);
			spawn.setXYZ(at[0], at[1], AiMove.groundZ(at[0], at[1], gm.getZ()));
			spawn.setAmount(1);
			spawn.setHeading(gm.getHeading());
			spawn.setInstanceId(gm.getInstanceId());
			spawn.init();
			spawn.stopRespawn();
			final Npc npc = spawn.getLastSpawn();
			if ((npc == null) || !npc.isSpawned())
			{
				return "!" + template.getName() + " did not appear";
			}
			final Test t = new Test(npc, bossId, template.getName(), (real != null) && !real.isDead() ? real : null, info == null ? 0 : info.getLong("respawnTime", 0), (schedules != null) && schedules.containsKey(bossId), defined);
			TESTS.put(npc.getObjectId(), t);
			AiDungeonLab.note("raid", "TEST BOSS " + template.getName() + " Lv " + template.getLevel() + " stands (no respawn; drop and experience as the real one)", npc.getX(), npc.getY(), npc.getZ());
			return String.valueOf(npc.getObjectId());
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiRaidLab: cannot spawn " + template.getName(), e);
			return "!" + template.getName() + " cannot be spawned (" + e + ")";
		}
	}

	/** A test boss (and its minions) leaves the world; key 0 - every test boss. @return how many left */
	static int removeTest(int key)
	{
		int removed = 0;
		for (Map.Entry<Integer, Test> e : TESTS.entrySet())
		{
			if ((key != 0) && (e.getKey() != key))
			{
				continue;
			}
			final Test t = e.getValue();
			if (t.npc.isDead() && !t.deadSeen)
			{
				t.deadSeen = true;
				repair(t);
			}
			final Spawn spawn = t.npc.getSpawn();
			if (spawn != null)
			{
				spawn.stopRespawn();
			}
			t.npc.deleteMe(); // Monster#deleteMe takes its minions along.
			TESTS.remove(e.getKey());
			SEEN.remove(e.getKey());
			AiDungeonLab.note("raid", "test boss " + t.name + " removed", 0, 0, 0);
			removed++;
		}
		return removed;
	}

	/** A dead real boss stands again now (its respawn timer is dropped). @return {@code null}, or why not */
	static String revive(int bossId)
	{
		final RaidBossSpawnManager mgr = RaidBossSpawnManager.getInstance();
		final Spawn spawn = mgr.getSpawns().get(bossId);
		if (spawn == null)
		{
			return "not a real raid boss of the world: " + bossId;
		}
		final RaidBoss now = mgr.getBosses().get(bossId);
		if ((now != null) && !now.isDead() && now.isSpawned())
		{
			return now.getName() + " is alive";
		}
		final Map<Integer, ScheduledFuture<?>> schedules = schedules();
		if (schedules == null)
		{
			return "the core's respawn schedules are not readable";
		}
		final ScheduledFuture<?> waiting = schedules.remove(bossId);
		if (waiting != null)
		{
			waiting.cancel(false);
		}
		try
		{
			if (!(spawn.doSpawn() instanceof RaidBoss boss))
			{
				return "the boss did not appear";
			}
			boss.setRaidStatus(RaidBossStatus.ALIVE);
			final StatSet info = new StatSet();
			info.set("currentHP", boss.getCurrentHp());
			info.set("currentMP", boss.getCurrentMp());
			info.set("respawnTime", 0);
			mgr.getStoredInfo().put(bossId, info);
			mgr.getBosses().put(bossId, boss);
			AiDungeonLab.note("raid", "REAL BOSS " + boss.getName() + " raised at once", boss.getX(), boss.getY(), boss.getZ());
			return null;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiRaidLab: cannot raise the boss " + bossId, e);
			return "the boss cannot be raised (" + e + ")";
		}
	}

	/** The GM goes to the place of a real boss. @return {@code null}, or why not */
	static String gotoBoss(int bossId, String gmName)
	{
		final Player gm = AiDungeonLab.gm(gmName);
		if (gm == null)
		{
			return "no GM in the game";
		}
		final RaidBossSpawnManager mgr = RaidBossSpawnManager.getInstance();
		final RaidBoss alive = mgr.getBosses().get(bossId);
		final Spawn spawn = mgr.getSpawns().get(bossId);
		if ((spawn == null) && (alive == null))
		{
			return "not a real raid boss of the world: " + bossId;
		}
		final boolean there = (alive != null) && !alive.isDead() && alive.isSpawned();
		final Location loc = there ? new Location(alive.getX(), alive.getY(), alive.getZ() + 20) : new Location(spawn.getX(), spawn.getY(), spawn.getZ() + 20);
		ThreadPool.execute(() -> gm.teleToLocation(loc));
		return null;
	}

	/** The squad comes to the GM: alive, full, one party, stands (it acts only by commands). @return {@code null}, or why not */
	static String squadHere(int group, String gmName)
	{
		return AiDungeonLab.raidPlace(group, gmName);
	}

	/**
	 * The owner's "В бой": the squad fights a raid boss near the GM by itself - the one in the GM's target, else the nearest alive.
	 * Only a raid boss (the lab leads no squad to an epic). @return {@code null}, or why not
	 */
	static String squadFight(int group, String gmName)
	{
		final Player gm = AiDungeonLab.gm(gmName);
		if (gm == null)
		{
			return "no GM in the game";
		}
		Monster boss = null;
		for (Monster m : near(gm))
		{
			if ((m instanceof RaidBoss) && !m.isDead() && ((boss == null) || (gm.getTarget() == m)))
			{
				boss = m;
			}
		}
		if (boss == null)
		{
			return "no live raid boss within " + NEAR + " of the GM";
		}
		return AiDungeonLab.raidFight(group, boss);
	}

	/** The owner's switch: the squad drinks mana potions or not (only its test bots; in memory). */
	static String squadMana(int group, boolean allowed)
	{
		return AiDungeonLab.manaPotions(group, allowed);
	}

	/** The owner's "Стоп": the squad stands where it is (hits back only). */
	static String squadStop(int group)
	{
		return AiDungeonLab.stop(group);
	}

	// ---------------------------------------------------------------- the pulse: the fight facts

	private static String targetOf(Creature boss)
	{
		final Creature victim = AiBot.victimOf(boss);
		return victim == null ? "" : victim.getName();
	}

	private static int minionsOf(Monster boss)
	{
		if (!boss.hasMinions())
		{
			return 0;
		}
		int alive = 0;
		for (Monster m : boss.getMinionList().getSpawnedMinions())
		{
			if ((m != null) && !m.isDead())
			{
				alive++;
			}
		}
		return alive;
	}

	/** The raid bosses around the GM (the test ones too), the nearest first. */
	private static List<Monster> near(Player gm)
	{
		final List<Monster> out = new ArrayList<>(World.getVisibleObjectsInRange(gm, Monster.class, NEAR, m -> m.isRaid() && !m.isRaidMinion()));
		out.sort(Comparator.comparingDouble(m -> m.calculateDistance2D(gm)));
		return out;
	}

	private static void pulse()
	{
		try
		{
			final List<Monster> watched = new ArrayList<>();
			for (Test t : TESTS.values())
			{
				if (t.npc.isDead() && !t.deadSeen)
				{
					t.deadSeen = true;
					repair(t);
				}
				if (t.npc.isSpawned() && (t.npc instanceof Monster m))
				{
					watched.add(m);
				}
			}
			TESTS.values().removeIf(t -> !t.npc.isSpawned());
			final Player gm = AiDungeonLab.gm("");
			if (gm != null)
			{
				for (Monster m : near(gm))
				{
					if (!watched.contains(m))
					{
						watched.add(m);
					}
				}
			}
			final List<Integer> ids = new ArrayList<>();
			for (Monster boss : watched)
			{
				ids.add(boss.getObjectId());
				facts(boss);
			}
			SEEN.keySet().retainAll(ids);
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiRaidLab: pulse", e);
		}
	}

	private static void facts(Monster boss)
	{
		final Seen seen = SEEN.computeIfAbsent(boss.getObjectId(), k -> new Seen());
		final boolean dead = boss.isDead();
		final int hp = dead ? 0 : AiDungeonLab.percent(boss.getCurrentHp(), boss.getMaxHp());
		final String target = dead ? "" : targetOf(boss);
		final boolean fighting = !dead && ((hp < 100) || !target.isEmpty());
		if (fighting && (seen.exp == null))
		{
			seen.exp = AiDungeonLab.expNow();
			AiDungeonLab.note(boss.getName(), "FIGHT begins: " + boss.getName() + " Lv " + boss.getLevel() + (TESTS.containsKey(boss.getObjectId()) ? " (test)" : " (real)") + ", minions " + minionsOf(boss), boss.getX(), boss.getY(), boss.getZ());
		}
		if ((seen.exp == null) && !dead)
		{
			return; // Nobody touched it: no lines.
		}
		if (!factDue(seen.hp, seen.target, seen.dead, hp, target, dead))
		{
			return;
		}
		if (dead && !seen.dead)
		{
			final StringBuilder gain = new StringBuilder();
			final Map<String, Long> after = AiDungeonLab.expNow();
			if (seen.exp != null)
			{
				for (Map.Entry<String, Long> e : after.entrySet())
				{
					final Long before = seen.exp.get(e.getKey());
					if (before != null)
					{
						gain.append(gain.length() == 0 ? "" : ", ").append(e.getKey()).append(" +").append(e.getValue() - before);
					}
				}
			}
			AiDungeonLab.note(boss.getName(), "BOSS DEAD: " + boss.getName() + "; experience: " + (gain.length() == 0 ? "nobody of the lab" : gain), boss.getX(), boss.getY(), boss.getZ());
			seen.exp = null;
		}
		else if (!dead)
		{
			AiDungeonLab.note(boss.getName(), "boss HP " + hp + "% MP " + AiDungeonLab.percent(boss.getCurrentMp(), boss.getMaxMp()) + "%, on " + (target.isEmpty() ? "nobody" : target) + ", minions " + minionsOf(boss), boss.getX(), boss.getY(), boss.getZ());
		}
		seen.hp = hp;
		seen.target = target;
		seen.dead = dead;
	}

	// ---------------------------------------------------------------- JSON

	private static String q(String s)
	{
		return AiLlm.jsonString(s == null ? "" : s);
	}

	private static StringBuilder bossJson(StringBuilder sb, Monster m, boolean test)
	{
		final boolean dead = m.isDead();
		return sb.append("{\"key\":").append(m.getObjectId()).append(",\"objectId\":").append(m.getObjectId()).append(",\"id\":").append(m.getId()).append(",\"name\":").append(q(m.getName())).append(",\"level\":").append(m.getLevel()).append(",\"alive\":").append(!dead).append(",\"hp\":").append(dead ? 0 : AiDungeonLab.percent(m.getCurrentHp(), m.getMaxHp())).append(",\"mp\":").append(dead ? 0 : AiDungeonLab.percent(m.getCurrentMp(), m.getMaxMp())).append(",\"x\":").append(m.getX()).append(",\"y\":").append(m.getY()).append(",\"z\":").append(m.getZ()).append(",\"target\":").append(q(dead ? "" : targetOf(m))).append(",\"minions\":").append(minionsOf(m)).append(",\"test\":").append(test).append('}');
	}

	/** {@code /api/rlab/state}: the GM, the test bosses, the bosses around him, the plans and the rules. */
	static String stateJson()
	{
		final Player gm = AiDungeonLab.gm("");
		final StringBuilder sb = new StringBuilder("{\"ok\":true,\"gm\":");
		if (gm == null)
		{
			sb.append("null");
		}
		else
		{
			sb.append("{\"name\":").append(q(gm.getName())).append(",\"x\":").append(gm.getX()).append(",\"y\":").append(gm.getY()).append(",\"z\":").append(gm.getZ()).append(",\"target\":").append(q(gm.getTarget() == null ? "" : gm.getTarget().getName())).append('}');
		}
		sb.append(",\"tests\":[");
		int n = 0;
		for (Test t : TESTS.values())
		{
			if (t.npc.isSpawned() && (t.npc instanceof Monster m))
			{
				bossJson(sb.append(n++ == 0 ? "" : ","), m, true);
			}
		}
		sb.append("],\"near\":[");
		n = 0;
		if (gm != null)
		{
			for (Monster m : near(gm))
			{
				bossJson(sb.append(n++ == 0 ? "" : ","), m, TESTS.containsKey(m.getObjectId()));
			}
		}
		return sb.append("],\"plans\":").append(AiRaidLabState.plansJson()).append(",\"rules\":").append(AiRaidLabState.rulesJson()).append(",\"writeError\":").append(q(AiRaidLabState.writeError)).append('}').toString();
	}

	/** {@code /api/rlab/meta}: every real raid boss of the world (the list to choose from), by level. */
	static String metaJson()
	{
		final RaidBossSpawnManager mgr = RaidBossSpawnManager.getInstance();
		final List<Spawn> spawns = new ArrayList<>(mgr.getSpawns().values());
		spawns.sort(Comparator.comparingInt((Spawn s) -> s.getTemplate().getLevel()).thenComparing(s -> s.getTemplate().getName()));
		final StringBuilder sb = new StringBuilder("{\"ok\":true,\"bosses\":[");
		int n = 0;
		for (Spawn s : spawns)
		{
			final NpcTemplate t = s.getTemplate();
			final RaidBoss now = mgr.getBosses().get(t.getId());
			final String status = now == null ? "DEAD" : now.isDead() ? "DEAD" : "ALIVE";
			sb.append(n++ == 0 ? "" : ",").append("{\"id\":").append(t.getId()).append(",\"name\":").append(q(t.getName())).append(",\"level\":").append(t.getLevel()).append(",\"x\":").append(s.getX()).append(",\"y\":").append(s.getY()).append(",\"z\":").append(s.getZ()).append(",\"status\":\"").append(status).append("\"}");
		}
		return sb.append("]}").toString();
	}
}
