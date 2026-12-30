/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0143 (owner quiz 25.12): the owner's side of the dungeon lab - the live GM: the showcase mode (monsters do not see him), a room
 * where he stands, "take me there", his marks, Claude's lines to him.
 * Body file: core calls are allowed here (the GM's invulnerability flag, the world around him, a teleport of the GM).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.SpawnTable;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.entity.spawns.Spawn;

/** The family of {@link AiDungeonLab} (ARCHITECTURE 18zzzzg): called only by the family; it gives nothing to anybody and moves only the GM. */
final class AiDungeonLabOwner
{
	private AiDungeonLabOwner()
	{
	}

	// ---------------------------------------------------------------- the showcase mode, the rooms

	/** A live GM by name, or the only one in the game. */
	static Player gm(String name)
	{
		for (Player pl : World.getPlayers())
		{
			if ((pl != null) && pl.isOnline() && pl.isGM() && !AiBotManager.getInstance().isBot(pl) && ((name == null) || name.isEmpty() || pl.getName().equalsIgnoreCase(name)))
			{
				return pl;
			}
		}
		return null;
	}

	/**
	 * The showcase mode (owner 25.12: "so that the monsters do not see us - only to show the catacombs"): the GM is invulnerable - the
	 * core's monsters do not take an invulnerable GM for a target; every group stops and stands. Off - he is as before.
	 */
	static String showcase(String gmName, boolean on)
	{
		final Player gm = gm(on ? gmName : AiDungeonLab._showcase.isEmpty() ? gmName : AiDungeonLab._showcase);
		if (gm == null)
		{
			AiDungeonLab._showcase = on ? AiDungeonLab._showcase : "";
			return "no GM in the game";
		}
		if (on)
		{
			for (AiDungeonLabState.Group g : AiDungeonLabState.groups())
			{
				if (AiDungeonLab.started(g.id))
				{
					AiDungeonLab.stop(g.id);
				}
			}
			gm.setInvul(true);
			AiDungeonLab._showcase = gm.getName();
			AiSocial.labLine(gm, AiDungeonLab.CLAUDE, "Режим показа включён: монстры вас не видят, группы лаборатории стоят. Комната: кнопка на странице или строка в чат: =room название | что тут и как себя вести.");
		}
		else
		{
			gm.setInvul(false);
			AiDungeonLab._showcase = "";
			AiSocial.labLine(gm, AiDungeonLab.CLAUDE, "Режим показа выключен.");
		}
		AiDungeonLabLog.add("SYS", gm.getName(), "showcase mode " + (on ? "ON (the GM is invulnerable, monsters do not see him)" : "OFF"), gm.getX(), gm.getY(), gm.getZ());
		return null;
	}

	/** What stands around a point of the world as the GM sees it: "Lith Guard Lv 35 x4 aggr, ...". */
	static String mobsAround(Player gm, int radius)
	{
		final Map<String, Integer> seen = new TreeMap<>();
		for (Monster m : World.getVisibleObjectsInRange(gm, Monster.class, radius, m -> !m.isAlikeDead()))
		{
			seen.merge(m.getName() + " Lv " + m.getLevel() + (m.isAggressive() ? " aggr" : "") + (m.isRaid() ? " RAID" : ""), 1, Integer::sum);
		}
		final StringBuilder sb = new StringBuilder();
		seen.forEach((k, v) -> sb.append(sb.length() == 0 ? "" : ", ").append(k).append(" x").append(v));
		return sb.toString();
	}

	/** {@link #fillMobs}: a room reaches this far up and down from its point (the floors of a dungeon lie further apart). */
	private static final int ROOM_HEIGHT = 400;

	/**
	 * ADR-1001 (owner 28.12: "the spawns are written in the core, why is the level of 38 rooms of 39 empty"): the monsters of
	 * every room that has none written - from the core's own spawn table, in the words of {@link #mobsAround} ("Lith Scout Lv 21
	 * x2, Hallowed Seer Lv 22 aggr x2"). A spawn of a territory has no point of its own: the place of the monster it made last
	 * is taken. What the owner saw himself (a room with monsters written) is never replaced.
	 * @return how many rooms were filled
	 */
	static int fillMobs()
	{
		final List<AiDungeonLabState.Room> empty = new ArrayList<>();
		for (AiDungeonLabState.Room r : AiDungeonLabState.rooms())
		{
			if (r.mobs().isBlank())
			{
				empty.add(r);
			}
		}
		if (empty.isEmpty())
		{
			return 0;
		}
		// A room the datapack draws takes exactly the monsters of its territory; the others - what the spawn table holds around.
		int drawn = 0;
		AiDungeonLabState.batch(true);
		for (int i = empty.size() - 1; i >= 0; i--)
		{
			final AiDungeonLabState.Room r = empty.get(i);
			final AiDungeonPlan.Area area = AiDungeonPlan.at(r.dungeon(), r.x(), r.y(), r.z());
			final String mobs = area == null ? "" : mobsOf(area);
			if (!mobs.isEmpty() && !AiDungeonLabState.putRoom(r.id(), "", "", 0, 0, 0, 0, null, mobs).startsWith("!"))
			{
				empty.remove(i);
				drawn++;
			}
		}
		AiDungeonLabState.batch(false);
		final List<Map<String, Integer>> seen = new ArrayList<>();
		for (int i = 0; i < empty.size(); i++)
		{
			seen.add(new TreeMap<>());
		}
		for (Set<Spawn> spawns : SpawnTable.getInstance().getSpawnTable().values())
		{
			for (Spawn s : spawns)
			{
				final NpcTemplate t = s.getTemplate();
				if ((t == null) || !(t.isType("Monster") || t.isType("RaidBoss")))
				{
					continue;
				}
				int x = s.getX();
				int y = s.getY();
				int z = s.getZ();
				if (s.isTerritoryBased())
				{
					final Npc last = s.getLastSpawn();
					if (last == null)
					{
						continue;
					}
					x = last.getX();
					y = last.getY();
					z = last.getZ();
				}
				for (int i = 0; i < empty.size(); i++)
				{
					final AiDungeonLabState.Room r = empty.get(i);
					if ((Math.abs(z - r.z()) <= ROOM_HEIGHT) && (Math.hypot(x - r.x(), y - r.y()) <= r.radius()))
					{
						seen.get(i).merge(t.getName() + " Lv " + t.getLevel() + (t.isAggressive() ? " aggr" : "") + (t.isType("RaidBoss") ? " RAID" : ""), Math.max(1, s.getAmount()), Integer::sum);
					}
				}
			}
		}
		int filled = 0;
		AiDungeonLabState.batch(true);
		for (int i = 0; i < empty.size(); i++)
		{
			final StringBuilder sb = new StringBuilder();
			seen.get(i).forEach((k, v) -> sb.append(sb.length() == 0 ? "" : ", ").append(k).append(" x").append(v));
			if ((sb.length() > 0) && !AiDungeonLabState.putRoom(empty.get(i).id(), "", "", 0, 0, 0, 0, null, sb.toString()).startsWith("!"))
			{
				filled++;
			}
		}
		AiDungeonLabState.batch(false);
		if ((filled + drawn) > 0)
		{
			AiDungeonLabLog.add("SYS", "lab", "ROOMS: the monsters of " + (filled + drawn) + " rooms are written from the core's spawns (" + (empty.size() - filled) + " rooms have no spawn inside)");
		}
		return filled + drawn;
	}

	/**
	 * ADR-1001 (owner 28.12: "why not every catacomb and every necropolis ... it could be done in one go"): the rooms of the
	 * dungeons as the datapack draws them ({@link AiDungeonPlan}) - every spawn territory becomes a room (the middle of its
	 * outline, a radius to its farthest corner, the dungeon's name), unless a room already stands inside it. The monsters are
	 * then written by {@link #fillMobs}. Nothing the owner made is changed.
	 * @param only one dungeon's name, or empty - all the 14
	 * @return the number of new rooms, or "!" + the reason
	 */
	static String roomsFromSpawns(String only)
	{
		return roomsFromSpawns(only, false);
	}

	/**
	 * @param memory the review of 29.12 (third look; ADR-0143 "the lab does nothing by itself"): the live walk asks for the rooms
	 *            of its dungeon - they are made in memory only (AiDungeonLabState.memoryOnly), the lab's file and page do not get them
	 */
	static String roomsFromSpawns(String only, boolean memory)
	{
		AiDungeonLabState.memoryOnly(memory);
		try
		{
			return roomsMade(only);
		}
		finally
		{
			AiDungeonLabState.memoryOnly(false);
		}
	}

	private static String roomsMade(String only)
	{
		final List<AiDungeonLabState.Room> before = AiDungeonLabState.rooms();
		int made = 0;
		int areas = 0;
		String why = null;
		AiDungeonLabState.batch(true);
		try
		{
			SEARCH: for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
			{
				if ((only != null) && !only.isBlank() && !only.equals(d.name()))
				{
					continue;
				}
				int number = 0;
				for (AiDungeonPlan.Area area : AiDungeonPlan.areas(d.name()))
				{
					areas++;
					number++;
					final int[] outline = area.outline();
					boolean known = false;
					for (AiDungeonLabState.Room r : before)
					{
						known |= (r.z() >= (area.minZ() - ROOM_HEIGHT)) && (r.z() <= (area.maxZ() + ROOM_HEIGHT)) && AiDungeonPlan.inside(outline, r.x(), r.y());
					}
					if (known)
					{
						continue;
					}
					final String id = AiDungeonLabState.putRoom("", d.name(), AiDungeonLabTactic.roomName(d.name(), number), area.x(), area.y(), area.z(), AiDungeonLabTactic.roomRadius(area.reach()), "from the core's spawn territory " + area.name(), null);
					if (id.startsWith("!"))
					{
						why = id;
						break SEARCH;
					}
					made++;
				}
			}
		}
		finally
		{
			AiDungeonLabState.batch(false);
		}
		if (areas == 0)
		{
			return "!no spawn files of the dungeons (" + AiDungeonPlan.DIR + ")";
		}
		fillMobs();
		AiDungeonLabLog.add("SYS", "lab", "ROOMS: " + made + " new rooms from the core's spawn territories" + ((only == null) || only.isBlank() ? " (all the dungeons)" : " (" + only + ")") + (why == null ? "" : "; stopped: " + why.substring(1)));
		return why != null ? why : String.valueOf(made);
	}

	/** The monsters of a room the datapack draws: "Lith Scout Lv 21 x2, Hallowed Seer Lv 22 aggr x2"; empty - the core knows none of them. */
	static String mobsOf(AiDungeonPlan.Area area)
	{
		final Map<String, Integer> seen = new TreeMap<>();
		for (int[] npc : area.npcs())
		{
			final NpcTemplate t = NpcData.getInstance().getTemplate(npc[0]);
			if (t != null)
			{
				seen.merge(t.getName() + " Lv " + t.getLevel() + (t.isAggressive() ? " aggr" : "") + (t.isType("RaidBoss") ? " RAID" : ""), npc[1], Integer::sum);
			}
		}
		final StringBuilder sb = new StringBuilder();
		seen.forEach((k, v) -> sb.append(sb.length() == 0 ? "" : ", ").append(k).append(" x").append(v));
		return sb.toString();
	}

	/** A room where the GM stands: the point, the radius, his words, the monsters around. @return the id, or "!" + the reason */
	static String roomHere(String gmName, String name, int radius, String note, String dungeon)
	{
		final Player gm = gm(gmName);
		if (gm == null)
		{
			return "!no GM in the game";
		}
		final int r = radius <= 0 ? 700 : radius;
		final String place = (dungeon == null) || dungeon.isBlank() ? nearestDungeon(gm.getX(), gm.getY(), gm.getZ()) : dungeon;
		final String id = AiDungeonLabState.putRoom("", place, (name == null) || name.isBlank() ? "room" : name, gm.getX(), gm.getY(), gm.getZ(), r, note == null ? "" : note, mobsAround(gm, r));
		if (!id.startsWith("!"))
		{
			AiDungeonLabLog.add("MARK", gm.getName(), "ROOM " + id + " (" + name + ", r" + r + "): " + (note == null ? "" : note) + " | monsters: " + AiDungeonLabState.room(id).mobs(), gm.getX(), gm.getY(), gm.getZ());
			AiSocial.labLine(gm, AiDungeonLab.CLAUDE, "Комната " + id + " записана.");
		}
		return id;
	}

	/** The dungeon whose inner point is the nearest (within 25 000 and on the same deep floor), "" - none. */
	static String nearestDungeon(int x, int y, int z)
	{
		String best = "";
		double bestD = 25_000;
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			final double dist = Math.hypot(d.x() - x, d.y() - y);
			if ((dist < bestD) && (Math.abs(d.z() - z) < 3_000))
			{
				bestD = dist;
				best = d.name();
			}
		}
		return best;
	}

	/** The GM goes to a point (a room, a group's start, a bot) - the page's "take me there". */
	static String bring(String gmName, int x, int y, int z)
	{
		final Player gm = gm(gmName);
		if (gm == null)
		{
			return "no GM in the game";
		}
		final Location loc = new Location(x, y, z + 20);
		ThreadPool.execute(() -> gm.teleToLocation(loc));
		return null;
	}

	/** The GM's place and target: the page's "here" buttons and the owner's marks. */
	static int[] placeOf(String gmName)
	{
		final Player gm = gm(gmName);
		return gm == null ? null : new int[]
		{
			gm.getX(),
			gm.getY(),
			gm.getZ()
		};
	}

	// ---------------------------------------------------------------- the owner's marks, Claude's lines

	/** The owner's mark: his words, his place and target, and what every lab bot near him does at this moment (forced fact lines). */
	static void mark(Player gm, String text)
	{
		final Creature target = gm.getTarget() instanceof Creature c ? c : null;
		AiDungeonLabLog.add("MARK", gm.getName(), text + (target == null ? "" : " | his target: " + target.getName() + (target instanceof Monster m ? " Lv " + m.getLevel() : "")), gm.getX(), gm.getY(), gm.getZ());
		for (AiDungeonLabState.Spec s : AiDungeonLabState.bots())
		{
			final AiBot bot = AiDungeonLab.botOf(s.name());
			if ((bot != null) && (bot.getPlayer().calculateDistance2D(gm) < 4_000))
			{
				AiDungeonLab.fact(bot, bot.getPlayer(), true);
			}
		}
	}

	/** Claude's line into the game: a whisper to the GM under the name "Claude". */
	static String say(String gmName, String text)
	{
		final Player gm = gm(gmName);
		AiDungeonLabLog.add("CLAUDE", AiDungeonLab.CLAUDE, text);
		if (gm == null)
		{
			return "no GM in the game - the line is only on the page";
		}
		AiSocial.labLine(gm, AiDungeonLab.CLAUDE, text);
		return null;
	}

	/** The pulse keeps the showcase: a teleport or a GM command takes the flag off; a GM who left the game is forgotten. */
	static void keep()
	{
		final String shown = AiDungeonLab._showcase;
		if (shown.isEmpty())
		{
			return;
		}
		final Player gm = gm(shown);
		if (gm == null)
		{
			AiDungeonLab._showcase = ""; // He left the game: the core does not keep the flag of a character that is gone.
		}
		else if (!gm.isInvul())
		{
			gm.setInvul(true); // A teleport or a GM command took it off.
		}
	}
}
