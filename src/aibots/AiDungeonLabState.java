/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0143 (owner quiz 25.12): the state of the dungeon lab - its bots, their groups and behaviours, the rooms the owner showed, his
 * instructions. Two files: data\aibots\dungeon_lab.json (the lab's own record) and data\aibots\dungeon_rooms.json (the rooms and
 * what the owner said about them - his knowledge, kept apart).
 * Logic file: no core calls (JDK and the module's JSON helpers).
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * The lab's record (ARCHITECTURE 18zzzzg). Everything under one lock; the readers get copies or immutable records.
 * <ul>
 * <li><b>Bot</b> ({@link Spec}): the name ("Dl" + number + class word), class, level, the grade and enchant of its gear, extra
 * supplies, its group.</li>
 * <li><b>Group</b> ({@link Group}): the dungeon, the start point, the behaviour ({@link Mode}), the rooms it works, the numbers of
 * the behaviour ({@link #PARAMS}), the puller of a train.</li>
 * <li><b>Room</b> ({@link Room}): a point and a radius in a dungeon, the owner's words about it, the monsters seen there.</li>
 * <li><b>Instruction</b>: the owner's words Claude wrote down - a draft until he confirms it.</li>
 * </ul>
 * Nothing here starts by itself: a bot exists only after the page's button, a group acts only after "start".
 */
final class AiDungeonLabState
{
	static final String PREFIX = "Dl";
	/** "Dl" + number + the class word ("Dl3Bishop"); the bots' own names have no digit (AiNames). */
	private static final Pattern NAME = Pattern.compile("Dl[0-9]{1,3}[A-Z][A-Za-z]{0,11}");
	/** The most lab bots at once (owner 25.12: the craft lab once laid the server down). */
	static final int MAX_BOTS = 27;
	static final int MAX_GROUPS = 9;
	static final int MAX_ROOMS = 600; // ADR-1001: the 14 dungeons hold 429 spawn territories, and the owner's own rooms.
	/** {@link #putRoom} keeps the file for the end of a batch ({@code AiDungeonLabOwner.roomsFromSpawns}). */
	private static boolean _batch;
	/**
	 * The review of 29.12 (third look; the owner: "in memory, the file is not touched"): the rooms the live walk made of a dungeon's
	 * plan for itself (AiSignsWalk) - they are not the owner's: not written to the file, gone at a restart. A room the owner
	 * changes on the page becomes his.
	 */
	private static final java.util.Set<String> MEMORY = new java.util.HashSet<>();
	private static final ThreadLocal<Boolean> MEMORY_ONLY = ThreadLocal.withInitial(() -> Boolean.FALSE);

	/** {@link #putRoom} of this thread makes rooms of the memory only (AiDungeonLabOwner.roomsFromSpawns for the live walk). */
	static void memoryOnly(boolean on)
	{
		MEMORY_ONLY.set(on);
	}

	static synchronized boolean inMemoryOnly(String id)
	{
		return MEMORY.contains(id);
	}
	static final int GROUP_SIZE = 9;

	/** What a group does. */
	enum Mode
	{
		/** Stands where it is; hits back only. */
		HOLD,
		/** Hunts one room (the first of its list). */
		ROOM,
		/** Clears a room, then goes to the next of its list, round and round. */
		SWEEP,
		/** The puller gathers the monsters of the rooms and brings them to the group at the first room. */
		TRAIN,
		/** Only the commands Claude or the owner gives by hand. */
		MANUAL,
		/**
		 * ADR-1001: by the group itself - up to three pull a few monsters to a point before the room, more clear the room where they
		 * stand; the rooms of the group's level, forward along its list to the end (AiDungeonLabTactic).
		 */
		AUTO
	}

	/** The numbers of a behaviour: name -> {default, min, max}. All in game units, seconds, percent or pieces - see the page. */
	static final Map<String, int[]> PARAMS = params();

	private static Map<String, int[]> params()
	{
		final Map<String, int[]> m = new LinkedHashMap<>();
		m.put("radius", new int[]
		{
			0,
			0,
			3000
		}); // The leash of a room, game units; 0 - the room's own radius.
		m.put("emptySec", new int[]
		{
			20,
			3,
			600
		}); // SWEEP: a room without a live monster for so many seconds is cleared.
		m.put("trainSize", new int[]
		{
			6,
			1,
			40
		}); // TRAIN: so many monsters on the puller - it runs back.
		m.put("trainSec", new int[]
		{
			60,
			10,
			600
		}); // TRAIN: at most so many seconds of one pull.
		m.put("pullerHp", new int[]
		{
			50,
			5,
			95
		}); // TRAIN: the puller turns back below this HP, percent.
		m.put("waitHp", new int[]
		{
			70,
			0,
			100
		}); // TRAIN: no new pull while somebody of the group is below this HP, percent.
		m.put("waitMp", new int[]
		{
			40,
			0,
			100
		}); // TRAIN: ... or below this MP, percent.
		m.put("flee", new int[]
		{
			1,
			0,
			1
		}); // 1 - a bot about to die runs away and reads a scroll as the bots of the world do; 0 - it stands its ground.
		return m;
	}

	record Spec(String name, int classId, int level, int grade, int enchant, int group, Map<Integer, Integer> supplies)
	{
		Spec
		{
			supplies = supplies == null ? Map.of() : Map.copyOf(supplies);
		}
	}

	record Room(String id, String dungeon, String name, int x, int y, int z, int radius, String note, String mobs)
	{
	}

	record Instruction(int id, String text, boolean confirmed, long at)
	{
	}

	/** A group; mutable, read and changed only under the state's lock - the readers take {@link #copy}. */
	static final class Group
	{
		final int id;
		String dungeon = "";
		int[] start = new int[3];
		Mode mode = Mode.HOLD;
		final List<String> rooms = new ArrayList<>();
		final Map<String, Integer> params = new TreeMap<>();
		String puller = "";
		/** ADR-1001: how the last walk in {@link Mode#AUTO} ended (the rooms, the time, the levels); saved, shown on the page. */
		String report = "";
		/** Not saved: the room of the list it works now, since when its room is empty, the phase of a train. */
		int roomAt;
		long emptySince;
		String phase = "";
		long phaseSince;
		/**
		 * ADR-1005 (owner 28.12: "transfer how we walked there to the usual bots"): a group of the world's bots inside a Seven Signs
		 * dungeon (AiSignsWalk) - its rooms in the order it walks them and its members; never saved. {@code null} - a group of the lab.
		 */
		List<Room> liveRooms;
		List<String> liveNames;

		Group(int id)
		{
			this.id = id;
		}

		int param(String key)
		{
			final int[] range = PARAMS.get(key);
			final Integer v = params.get(key);
			return range == null ? 0 : v == null ? range[0] : v;
		}

		Group copy()
		{
			final Group g = new Group(id);
			g.dungeon = dungeon;
			g.start = start.clone();
			g.mode = mode;
			g.rooms.addAll(rooms);
			g.params.putAll(params);
			g.puller = puller;
			g.report = report;
			g.roomAt = roomAt;
			g.emptySince = emptySince;
			g.phase = phase;
			g.phaseSince = phaseSince;
			return g;
		}
	}

	private static final Map<String, Spec> BOTS = new LinkedHashMap<>();
	private static final Map<Integer, Group> GROUPS = new TreeMap<>();
	private static final Map<String, Room> ROOMS = new LinkedHashMap<>();
	/** ADR-1001: room id -> the pull point the owner marked for it {x, y, z}; a room without one gets its point from the walk. */
	private static final Map<String, int[]> CAMPS = new LinkedHashMap<>();
	/**
	 * ADR-1001 (owner 28.12: "let the points they make be shown ... they may move theirs, but the one I fixed they must not
	 * change"): the pull point a group found by itself last, room id -> {x, y, z}. Shown on the map; {@link #CAMPS} is the fixed one.
	 */
	private static final Map<String, int[]> FOUND = new LinkedHashMap<>();
	private static final List<Instruction> INSTRUCTIONS = new ArrayList<>();
	/** Names the lab gave: such a name stays the lab's until its character is deleted. */
	private static final Map<String, String> REMOVE = new LinkedHashMap<>();
	private static int _nextBot = 1;
	private static int _nextInstruction = 1;
	private static volatile java.util.Set<String> _names = java.util.Set.of();
	static volatile Path labFile = Path.of("data", "aibots", "dungeon_lab.json");
	static volatile Path roomsFile = Path.of("data", "aibots", "dungeon_rooms.json");

	private AiDungeonLabState()
	{
	}

	// ---------------------------------------------------------------- names

	/** Pure: the lab's name pattern. */
	static boolean labName(String name)
	{
		return (name != null) && (name.length() > 3) && (name.charAt(0) == 'D') && (name.charAt(1) == 'l') && NAME.matcher(name).matches();
	}

	/**
	 * A bot of the dungeon lab: a name the lab gave (alive or still to delete), case ignored - some callers keep names in lower case.
	 * No lock: asked from every thread, for every bot - the first two letters answer for almost all of them.
	 */
	static boolean is(String name)
	{
		return (name != null) && (name.length() > 3) && ((name.charAt(0) | 0x20) == 'd') && ((name.charAt(1) | 0x20) == 'l') && _names.contains(name.toLowerCase(Locale.ROOT));
	}

	private static void names()
	{
		final java.util.Set<String> all = new java.util.HashSet<>();
		BOTS.keySet().forEach(all::add);
		REMOVE.keySet().forEach(all::add);
		_names = java.util.Set.copyOf(all);
	}

	/** Pure: {@code GLADIATOR} -> "Gladiator", cut so that the whole name fits 16 signs. */
	static String nameOf(int number, String classWord)
	{
		final StringBuilder sb = new StringBuilder();
		for (String part : (classWord == null ? "Bot" : classWord).split("_"))
		{
			if (!part.isEmpty())
			{
				sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1).toLowerCase(Locale.ROOT));
			}
		}
		final String word = sb.toString().replaceAll("[^A-Za-z]", "");
		final String head = PREFIX + number;
		final String tail = word.isEmpty() ? "Bot" : word;
		return head + tail.substring(0, Math.min(tail.length(), Math.min(11, 16 - head.length())));
	}

	// ---------------------------------------------------------------- bots

	/**
	 * A new bot's record.
	 * @return the spec, or {@code null} with the reason in {@code why}
	 */
	static synchronized Spec add(int classId, String classWord, int level, int grade, int enchant, int group, Map<Integer, Integer> supplies, StringBuilder why)
	{
		if (BOTS.size() >= MAX_BOTS)
		{
			why.append("the lab holds ").append(MAX_BOTS).append(" bots at most");
			return null;
		}
		if ((level < 1) || (level > 80))
		{
			why.append("level 1..80");
			return null;
		}
		if ((group < 1) || (group > MAX_GROUPS))
		{
			why.append("group 1..").append(MAX_GROUPS);
			return null;
		}
		if (members(group).size() >= GROUP_SIZE)
		{
			why.append("group ").append(group).append(" is full (").append(GROUP_SIZE).append(')');
			return null;
		}
		String name;
		do
		{
			name = nameOf(_nextBot++, classWord);
			if (_nextBot > 999)
			{
				_nextBot = 1;
			}
		}
		while (BOTS.containsKey(name.toLowerCase(Locale.ROOT)) || REMOVE.containsKey(name.toLowerCase(Locale.ROOT)));
		final Spec spec = new Spec(name, classId, level, Math.max(-1, Math.min(5, grade)), Math.max(0, Math.min(16, enchant)), group, supplies);
		BOTS.put(name.toLowerCase(Locale.ROOT), spec);
		GROUPS.computeIfAbsent(group, Group::new);
		names();
		save();
		return spec;
	}

	static synchronized Spec bot(String name)
	{
		return name == null ? null : BOTS.get(name.toLowerCase(Locale.ROOT));
	}

	static synchronized List<Spec> bots()
	{
		return new ArrayList<>(BOTS.values());
	}

	static synchronized List<Spec> members(int group)
	{
		final List<Spec> out = new ArrayList<>();
		for (Spec s : BOTS.values())
		{
			if (s.group() == group)
			{
				out.add(s);
			}
		}
		return out;
	}

	/** The bot moves to another group. */
	static synchronized String regroup(String name, int group)
	{
		final Spec s = bot(name);
		if (s == null)
		{
			return "no such lab bot";
		}
		if ((group < 1) || (group > MAX_GROUPS))
		{
			return "group 1.." + MAX_GROUPS;
		}
		if ((s.group() != group) && (members(group).size() >= GROUP_SIZE))
		{
			return "group " + group + " is full";
		}
		BOTS.put(s.name().toLowerCase(Locale.ROOT), new Spec(s.name(), s.classId(), s.level(), s.grade(), s.enchant(), group, s.supplies()));
		GROUPS.computeIfAbsent(group, Group::new);
		save();
		return null;
	}

	/** The bot leaves the record; its name stays the lab's until {@link #deleted}. */
	static synchronized void retire(String name)
	{
		final Spec s = bot(name);
		if (s != null)
		{
			BOTS.remove(s.name().toLowerCase(Locale.ROOT));
			REMOVE.put(s.name().toLowerCase(Locale.ROOT), s.name());
			names();
			save();
		}
	}

	/** The character of a retired bot is gone for good. */
	static synchronized void deleted(String name)
	{
		if ((name != null) && (REMOVE.remove(name.toLowerCase(Locale.ROOT)) != null))
		{
			names();
			save();
		}
	}

	/** Retired bots whose characters still exist. */
	static synchronized List<String> toDelete()
	{
		return new ArrayList<>(REMOVE.values());
	}

	// ---------------------------------------------------------------- groups

	static synchronized Group group(int id)
	{
		final Group g = GROUPS.get(id);
		return g == null ? null : g.copy();
	}

	static synchronized List<Group> groups()
	{
		final List<Group> out = new ArrayList<>();
		GROUPS.values().forEach(g -> out.add(g.copy()));
		return out;
	}

	/** What a change of a group may touch; {@code null} fields stay. */
	static synchronized String setGroup(int id, String dungeon, int[] start, Mode mode, List<String> rooms, Map<String, Integer> params, String puller)
	{
		if ((id < 1) || (id > MAX_GROUPS))
		{
			return "group 1.." + MAX_GROUPS;
		}
		final Group g = GROUPS.computeIfAbsent(id, Group::new);
		if (rooms != null)
		{
			for (String r : rooms)
			{
				if (!ROOMS.containsKey(r))
				{
					return "no room " + r;
				}
			}
		}
		if (params != null)
		{
			for (Map.Entry<String, Integer> e : params.entrySet())
			{
				final int[] range = PARAMS.get(e.getKey());
				if (range == null)
				{
					return "no parameter " + e.getKey();
				}
				if ((e.getValue() < range[1]) || (e.getValue() > range[2]))
				{
					return e.getKey() + " must be " + range[1] + ".." + range[2];
				}
			}
		}
		if ((puller != null) && !puller.isEmpty() && ((bot(puller) == null) || (bot(puller).group() != id)))
		{
			return "the puller must be a bot of this group";
		}
		if (dungeon != null)
		{
			g.dungeon = dungeon;
		}
		if ((start != null) && (start.length >= 3))
		{
			g.start = start.clone();
		}
		if (rooms != null)
		{
			g.rooms.clear();
			g.rooms.addAll(rooms);
			g.roomAt = 0;
			g.emptySince = 0;
		}
		if (params != null)
		{
			g.params.putAll(params);
		}
		if (puller != null)
		{
			g.puller = puller;
		}
		if (mode != null)
		{
			g.mode = mode;
			g.roomAt = 0;
			g.emptySince = 0;
			g.phase = "";
			g.phaseSince = 0;
		}
		save();
		return null;
	}

	/** The driver's own notes of a group (not saved): the room it works, the empty clock, the phase. */
	static synchronized void progress(int id, int roomAt, long emptySince, String phase, long phaseSince)
	{
		final Group g = GROUPS.get(id);
		if (g != null)
		{
			g.roomAt = roomAt;
			g.emptySince = emptySince;
			g.phase = phase == null ? "" : phase;
			g.phaseSince = phaseSince;
		}
	}

	/** ADR-1001 (quiz 28.12: "the test group writes its progress down and saves it"): the result of a walk in AUTO. */
	static synchronized void report(int id, String text)
	{
		final Group g = GROUPS.get(id);
		if (g != null)
		{
			g.report = text == null ? "" : text;
			save();
		}
	}

	// ---------------------------------------------------------------- rooms

	static synchronized Room room(String id)
	{
		return id == null ? null : ROOMS.get(id);
	}

	/** @return the owner's pull point of the room {x, y, z}, {@code null} - none marked */
	static synchronized int[] camp(String id)
	{
		final int[] c = id == null ? null : CAMPS.get(id);
		return c == null ? null : c.clone();
	}

	/** @return the pull point a group found for the room by itself last {x, y, z}, {@code null} - none yet */
	static synchronized int[] found(String id)
	{
		final int[] c = id == null ? null : FOUND.get(id);
		return c == null ? null : c.clone();
	}

	/** A group found its pull point of a room (the newest one stays). */
	static synchronized void setFound(String id, int[] at)
	{
		if ((id != null) && ROOMS.containsKey(id) && (at != null) && (at.length >= 3))
		{
			FOUND.put(id, new int[]
			{
				at[0],
				at[1],
				at[2]
			});
			saveRooms();
		}
	}

	/**
	 * The owner's pull point of a room; {@code null} takes it away.
	 * @return {@code null}, or why not
	 */
	static synchronized String setCamp(String id, int[] at)
	{
		if ((id == null) || !ROOMS.containsKey(id))
		{
			return "no room " + id;
		}
		if (at == null)
		{
			CAMPS.remove(id);
		}
		else if ((at.length < 3) || ((at[0] == 0) && (at[1] == 0)))
		{
			return "the pull point needs x, y, z";
		}
		else
		{
			CAMPS.put(id, new int[]
			{
				at[0],
				at[1],
				at[2]
			});
		}
		saveRooms();
		return null;
	}

	static synchronized List<Room> rooms()
	{
		return new ArrayList<>(ROOMS.values());
	}

	/** Pure: a room id from a name ("Зал 1 у входа" -> "r_1" style is not guessed - letters, digits and "_" of the name, or "room"). */
	static String roomId(String name, java.util.Set<String> taken)
	{
		String base = (name == null ? "" : name).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
		if (base.isEmpty())
		{
			base = "room";
		}
		if (base.length() > 24)
		{
			base = base.substring(0, 24);
		}
		String id = base;
		for (int i = 2; taken.contains(id); i++)
		{
			id = base + "_" + i;
		}
		return id;
	}

	/** A new room or a changed one ({@code id} empty - new). @return the id, or "!" + the reason */
	static synchronized String putRoom(String id, String dungeon, String name, int x, int y, int z, int radius, String note, String mobs)
	{
		String key = id == null ? "" : id.trim();
		final Room old = key.isEmpty() ? null : ROOMS.get(key);
		if (!key.isEmpty() && (old == null))
		{
			return "!no room " + key;
		}
		if ((old == null) && (ROOMS.size() >= MAX_ROOMS))
		{
			return "!at most " + MAX_ROOMS + " rooms";
		}
		if (old == null)
		{
			key = roomId(name, ROOMS.keySet());
		}
		final int r = Math.max(150, Math.min(3000, radius <= 0 ? (old == null ? 700 : old.radius()) : radius));
		ROOMS.put(key, new Room(key, pick(dungeon, old == null ? "" : old.dungeon()), pick(name, old == null ? key : old.name()), (x == 0) && (y == 0) && (old != null) ? old.x() : x, (x == 0) && (y == 0) && (old != null) ? old.y() : y, (x == 0) && (y == 0) && (old != null) ? old.z() : z, r, note == null ? (old == null ? "" : old.note()) : note, mobs == null ? (old == null ? "" : old.mobs()) : mobs));
		if (MEMORY_ONLY.get())
		{
			if (old == null)
			{
				MEMORY.add(key);
			}
			return key;
		}
		MEMORY.remove(key);
		if (!_batch)
		{
			saveRooms();
		}
		return key;
	}

	/** Many rooms at once: the file is written once, when the batch ends. */
	static synchronized void batch(boolean on)
	{
		_batch = on;
		if (!on && !MEMORY_ONLY.get())
		{
			saveRooms();
		}
	}

	private static String pick(String fresh, String old)
	{
		return (fresh == null) || fresh.isBlank() ? old : fresh.trim();
	}

	static synchronized boolean dropRoom(String id)
	{
		if (ROOMS.remove(id) == null)
		{
			return false;
		}
		MEMORY.remove(id);
		CAMPS.remove(id);
		FOUND.remove(id);
		for (Group g : GROUPS.values())
		{
			g.rooms.remove(id);
			g.roomAt = 0;
		}
		saveRooms();
		save();
		return true;
	}

	// ---------------------------------------------------------------- instructions

	static synchronized List<Instruction> instructions()
	{
		return new ArrayList<>(INSTRUCTIONS);
	}

	/** Claude writes down what the owner said: a draft. */
	static synchronized int draft(String text)
	{
		final Instruction i = new Instruction(_nextInstruction++, text == null ? "" : text.trim(), false, System.currentTimeMillis());
		INSTRUCTIONS.add(i);
		save();
		return i.id();
	}

	/** The owner's word: the draft holds ({@code confirm}) or is thrown away. */
	static synchronized boolean settle(int id, boolean confirm)
	{
		for (int n = 0; n < INSTRUCTIONS.size(); n++)
		{
			final Instruction i = INSTRUCTIONS.get(n);
			if (i.id() == id)
			{
				if (confirm)
				{
					INSTRUCTIONS.set(n, new Instruction(i.id(), i.text(), true, System.currentTimeMillis()));
				}
				else
				{
					INSTRUCTIONS.remove(n);
				}
				save();
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- files

	private static void write(Path file, String json)
	{
		try
		{
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, json, StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException e)
		{
			AiDungeonLabLog.add("SYS", "", "cannot write " + file.getFileName() + ": " + e.getMessage());
		}
	}

	private static String q(String s)
	{
		return AiLlm.jsonString(s == null ? "" : s);
	}

	static synchronized String labJson()
	{
		final StringBuilder sb = new StringBuilder("{\"format\":1,\"nextBot\":").append(_nextBot).append(",\"nextInstruction\":").append(_nextInstruction).append(",\"bots\":[");
		int n = 0;
		for (Spec s : BOTS.values())
		{
			sb.append(n++ == 0 ? "" : ",").append("{\"name\":").append(q(s.name())).append(",\"classId\":").append(s.classId()).append(",\"level\":").append(s.level()).append(",\"grade\":").append(s.grade()).append(",\"enchant\":").append(s.enchant()).append(",\"group\":").append(s.group()).append(",\"supplies\":{");
			int k = 0;
			for (Map.Entry<Integer, Integer> e : new TreeMap<>(s.supplies()).entrySet())
			{
				sb.append(k++ == 0 ? "" : ",").append('"').append(e.getKey()).append("\":").append(e.getValue());
			}
			sb.append("}}");
		}
		sb.append("],\"remove\":[");
		n = 0;
		for (String name : REMOVE.values())
		{
			sb.append(n++ == 0 ? "" : ",").append(q(name));
		}
		sb.append("],\"groups\":[");
		n = 0;
		for (Group g : GROUPS.values())
		{
			sb.append(n++ == 0 ? "" : ",").append(groupJson(g));
		}
		sb.append("],\"instructions\":[");
		n = 0;
		for (Instruction i : INSTRUCTIONS)
		{
			sb.append(n++ == 0 ? "" : ",").append("{\"id\":").append(i.id()).append(",\"text\":").append(q(i.text())).append(",\"confirmed\":").append(i.confirmed()).append(",\"at\":").append(i.at()).append('}');
		}
		return sb.append("]}").toString();
	}

	static String groupJson(Group g)
	{
		final StringBuilder sb = new StringBuilder("{\"id\":").append(g.id).append(",\"dungeon\":").append(q(g.dungeon)).append(",\"start\":[").append(g.start[0]).append(',').append(g.start[1]).append(',').append(g.start[2]).append("],\"mode\":\"").append(g.mode).append("\",\"rooms\":[");
		for (int i = 0; i < g.rooms.size(); i++)
		{
			sb.append(i == 0 ? "" : ",").append(q(g.rooms.get(i)));
		}
		sb.append("],\"params\":{");
		int k = 0;
		for (String key : PARAMS.keySet())
		{
			sb.append(k++ == 0 ? "" : ",").append('"').append(key).append("\":").append(g.param(key));
		}
		return sb.append("},\"puller\":").append(q(g.puller)).append(",\"report\":").append(q(g.report)).append(",\"roomAt\":").append(g.roomAt).append(",\"phase\":").append(q(g.phase)).append('}').toString();
	}

	static synchronized String roomsJson()
	{
		final StringBuilder sb = new StringBuilder("{\"format\":1,\"rooms\":[");
		int n = 0;
		for (Room r : ROOMS.values())
		{
			if (MEMORY.contains(r.id()))
			{
				continue; // Third look: a room the live walk made for itself - not the owner's, not in the file nor on the page.
			}
			sb.append(n++ == 0 ? "" : ",").append("{\"id\":").append(q(r.id())).append(",\"dungeon\":").append(q(r.dungeon())).append(",\"name\":").append(q(r.name())).append(",\"x\":").append(r.x()).append(",\"y\":").append(r.y()).append(",\"z\":").append(r.z()).append(",\"radius\":").append(r.radius()).append(",\"note\":").append(q(r.note())).append(",\"mobs\":").append(q(r.mobs()));
			final int[] camp = CAMPS.get(r.id());
			if (camp != null)
			{
				sb.append(",\"camp\":[").append(camp[0]).append(',').append(camp[1]).append(',').append(camp[2]).append(']');
			}
			final int[] found = FOUND.get(r.id());
			if (found != null)
			{
				sb.append(",\"found\":[").append(found[0]).append(',').append(found[1]).append(',').append(found[2]).append(']');
			}
			sb.append('}');
		}
		return sb.append("]}").toString();
	}

	private static void save()
	{
		write(labFile, labJson());
	}

	/**
	 * The review of 29.12: the rooms file is changed by the groups of the world's bots from their ticks (a pull point found, the
	 * rooms of a dungeon made from its plan) - it is written by AiLateWrite's thread, not by the bot's.
	 */
	private static void saveRooms()
	{
		AiLateWrite.later(roomsFile, AiDungeonLabState::roomsJson);
	}

	private static int num(Object o, String key, int def)
	{
		return (o instanceof Map<?, ?> m) && (m.get(key) instanceof Number n) ? n.intValue() : def;
	}

	/** Server start (and the harness): both files; a broken or missing file is an empty record. Every group comes back in HOLD. */
	static synchronized void load()
	{
		BOTS.clear();
		GROUPS.clear();
		ROOMS.clear();
		MEMORY.clear();
		CAMPS.clear();
		FOUND.clear();
		INSTRUCTIONS.clear();
		REMOVE.clear();
		_nextBot = 1;
		_nextInstruction = 1;
		try
		{
			if (Files.exists(roomsFile))
			{
				final Object root = AiData.parseJson(Files.readString(roomsFile, StandardCharsets.UTF_8));
				final List<?> rooms = AiData.getList(root, "rooms");
				if (rooms == null)
				{
					throw new IllegalStateException("no list \"rooms\" in it");
				}
				for (Object o : rooms)
				{
					final String id = AiData.getString(o, "id", "");
					if (!id.isEmpty())
					{
						ROOMS.put(id, new Room(id, AiData.getString(o, "dungeon", ""), AiData.getString(o, "name", id), num(o, "x", 0), num(o, "y", 0), num(o, "z", 0), Math.max(150, num(o, "radius", 700)), AiData.getString(o, "note", ""), AiData.getString(o, "mobs", "")));
						final List<?> camp = AiData.getList(o, "camp");
						if ((camp != null) && (camp.size() >= 3) && (camp.get(0) instanceof Number cx) && (camp.get(1) instanceof Number cy) && (camp.get(2) instanceof Number cz))
						{
							CAMPS.put(id, new int[]
							{
								cx.intValue(),
								cy.intValue(),
								cz.intValue()
							});
						}
						final List<?> found = AiData.getList(o, "found");
						if ((found != null) && (found.size() >= 3) && (found.get(0) instanceof Number fx) && (found.get(1) instanceof Number fy) && (found.get(2) instanceof Number fz))
						{
							FOUND.put(id, new int[]
							{
								fx.intValue(),
								fy.intValue(),
								fz.intValue()
							});
						}
					}
				}
			}
		}
		catch (IOException | RuntimeException e)
		{
			AiDungeonLabLog.add("SYS", "", "dungeon_rooms.json is not read: " + e);
			AiLateWrite.aside(roomsFile); // The review of 29.12 (third look): the unread file goes aside as .bad - the next write does not wipe what a hand may still mend.
		}
		try
		{
			if (Files.exists(labFile))
			{
				final Object root = AiData.parseJson(Files.readString(labFile, StandardCharsets.UTF_8));
				_nextBot = Math.max(1, num(root, "nextBot", 1));
				_nextInstruction = Math.max(1, num(root, "nextInstruction", 1));
				final List<?> bots = AiData.getList(root, "bots");
				for (Object o : bots == null ? List.of() : bots)
				{
					final String name = AiData.getString(o, "name", "");
					if (!labName(name))
					{
						continue;
					}
					final Map<Integer, Integer> supplies = new TreeMap<>();
					if ((o instanceof Map<?, ?> m) && (m.get("supplies") instanceof Map<?, ?> sup))
					{
						for (Map.Entry<?, ?> e : sup.entrySet())
						{
							try
							{
								supplies.put(Integer.parseInt(String.valueOf(e.getKey())), ((Number) e.getValue()).intValue());
							}
							catch (RuntimeException bad)
							{
								// A line of the file that is not "id": count.
							}
						}
					}
					BOTS.put(name.toLowerCase(Locale.ROOT), new Spec(name, num(o, "classId", 0), num(o, "level", 1), num(o, "grade", -1), num(o, "enchant", 0), Math.max(1, Math.min(MAX_GROUPS, num(o, "group", 1))), supplies));
				}
				final List<?> remove = AiData.getList(root, "remove");
				for (Object o : remove == null ? List.of() : remove)
				{
					if ((o instanceof String s) && labName(s))
					{
						REMOVE.put(s.toLowerCase(Locale.ROOT), s);
					}
				}
				final List<?> groups = AiData.getList(root, "groups");
				for (Object o : groups == null ? List.of() : groups)
				{
					final int id = num(o, "id", 0);
					if ((id < 1) || (id > MAX_GROUPS))
					{
						continue;
					}
					final Group g = new Group(id);
					g.dungeon = AiData.getString(o, "dungeon", "");
					final List<?> start = AiData.getList(o, "start");
					if ((start != null) && (start.size() >= 3))
					{
						for (int i = 0; i < 3; i++)
						{
							g.start[i] = start.get(i) instanceof Number n ? n.intValue() : 0;
						}
					}
					final List<?> rooms = AiData.getList(o, "rooms");
					for (Object r : rooms == null ? List.of() : rooms)
					{
						if ((r instanceof String s) && ROOMS.containsKey(s))
						{
							g.rooms.add(s);
						}
					}
					if ((o instanceof Map<?, ?> m) && (m.get("params") instanceof Map<?, ?> pm))
					{
						for (Map.Entry<?, ?> e : pm.entrySet())
						{
							final int[] range = PARAMS.get(String.valueOf(e.getKey()));
							if ((range != null) && (e.getValue() instanceof Number v))
							{
								g.params.put(String.valueOf(e.getKey()), Math.max(range[1], Math.min(range[2], v.intValue())));
							}
						}
					}
					g.puller = AiData.getString(o, "puller", "");
					g.report = AiData.getString(o, "report", "");
					g.mode = Mode.HOLD; // After a restart nothing acts by itself.
					GROUPS.put(id, g);
				}
				final List<?> ins = AiData.getList(root, "instructions");
				for (Object o : ins == null ? List.of() : ins)
				{
					INSTRUCTIONS.add(new Instruction(num(o, "id", 0), AiData.getString(o, "text", ""), (o instanceof Map<?, ?> m) && Boolean.TRUE.equals(m.get("confirmed")), (o instanceof Map<?, ?> m2) && (m2.get("at") instanceof Number n) ? n.longValue() : 0));
				}
			}
		}
		catch (IOException | RuntimeException e)
		{
			AiDungeonLabLog.add("SYS", "", "dungeon_lab.json is not read: " + e);
		}
		for (Spec s : BOTS.values())
		{
			GROUPS.computeIfAbsent(s.group(), Group::new);
		}
		names();
	}
}
