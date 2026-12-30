/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0143 (owner quiz 25.12): the doors of the dungeon lab - the paths of its page (and of Claude, who reads the timeline and leads
 * the bots over the same paths from the developer's machine), and the bridge "game chat - Claude".
 * Logic file: no core calls (the GM's name and words come as plain values; the hands are AiDungeonLab's).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The paths (ARCHITECTURE 18zzzzg; family {@link AiDungeonLab}). GET only shows: {@value #STATE}, {@value #META}, {@value #LOG},
 * {@value #INBOX}; everything else changes something and is POST only (AiMap lets a POST in only with its header, from 127.0.0.1).
 * <p>
 * The chat bridge: a line of a live GM that starts with "-" is his word to Claude (kind OWNER of the timeline), with "=" - a mark
 * "look at this moment" (kind MARK: his place, his target, a forced fact line of every lab bot near him); "=room name | words" writes
 * down the room he stands in. Such a line is not heard by the bots. Claude reads {@value #INBOX} and answers with {@value #SAY}.
 * Nothing of this starts a group: only the buttons and {@value #START} do.
 */
final class AiDungeonLabApi
{
	static final String PREFIX = "/api/dlab/";
	static final String STATE = "/api/dlab/state";
	static final String META = "/api/dlab/meta";
	static final String LOG = "/api/dlab/log";
	static final String INBOX = "/api/dlab/inbox";
	static final String CREATE = "/api/dlab/create";
	static final String REMOVE = "/api/dlab/remove";
	static final String GIVE = "/api/dlab/give";
	static final String REGROUP = "/api/dlab/regroup";
	static final String GROUP = "/api/dlab/group";
	static final String START = "/api/dlab/start";
	static final String STOP = "/api/dlab/stop";
	static final String RESET = "/api/dlab/reset";
	static final String SHOWCASE = "/api/dlab/showcase";
	static final String ROOM = "/api/dlab/room";
	static final String ROOM_DELETE = "/api/dlab/room/delete";
	static final String BRING = "/api/dlab/bring";
	static final String COMMAND = "/api/dlab/command";
	static final String SAY = "/api/dlab/say";
	static final String MARK = "/api/dlab/mark";
	static final String OWNER = "/api/dlab/owner";
	static final String INSTRUCTION = "/api/dlab/instruction";
	static final String INSTRUCTION_SETTLE = "/api/dlab/instruction/settle";
	/** The paths that only show. */
	static final Set<String> READS = Set.of(STATE, META, LOG, INBOX);
	/** The paths that change something: POST only. */
	static final Set<String> WRITES = Set.of(CREATE, REMOVE, GIVE, REGROUP, GROUP, START, STOP, RESET, SHOWCASE, ROOM, ROOM_DELETE, BRING, COMMAND, SAY, MARK, OWNER, INSTRUCTION, INSTRUCTION_SETTLE);
	/** The longest text of one line (a mark, a word, a note, a command). */
	static final int TEXT_MAX = 2_000;
	/** The most bots one press of "create" makes. */
	static final int CREATE_MAX = 9;

	/** ADR-0144: the answer of every changing path of both labs while life.ini DebugLabs is false. */
	static final String LABS_OFF = "the debug labs are switched off (settings page, the tab of the server: DebugLabs)";

	static final char TO_CLAUDE = '-';
	static final char MARK_SIGN = '=';

	private AiDungeonLabApi()
	{
	}

	// ---------------------------------------------------------------- the chat bridge

	/** What a GM's chat line is for the lab. */
	enum Word
	{
		/** Not the lab's: the line goes on to the bots. */
		NONE,
		/** "-text": his word to Claude. */
		OWNER,
		/** "=text": a mark. */
		MARK,
		/** "=room name | words": the room he stands in. */
		ROOM
	}

	/**
	 * Pure: the kind of a GM's line. The sign must be followed by a letter, a digit or a space and something to say - "=)" and "-_-"
	 * stay ordinary chat.
	 */
	static Word word(String text)
	{
		if ((text == null) || (text.length() < 2))
		{
			return Word.NONE;
		}
		final char sign = text.charAt(0);
		final char next = text.charAt(1);
		if (((sign != TO_CLAUDE) && (sign != MARK_SIGN)) || !(Character.isLetterOrDigit(next) || (next == ' ')) || text.substring(1).isBlank())
		{
			return Word.NONE;
		}
		if (sign == TO_CLAUDE)
		{
			return Word.OWNER;
		}
		final String rest = text.substring(1).trim().toLowerCase(Locale.ROOT);
		return rest.equals("room") || rest.startsWith("room ") || rest.equals("комната") || rest.startsWith("комната ") || rest.equals("komnata") || rest.startsWith("komnata ") ? Word.ROOM : Word.MARK;
	}

	/** Pure: "=room Hall 1 | four guards, pull one by one" -> {"Hall 1", "four guards, pull one by one"}. */
	static String[] roomWords(String text)
	{
		String rest = text.substring(1).trim();
		final int space = rest.indexOf(' ');
		rest = space < 0 ? "" : rest.substring(space + 1).trim();
		final int bar = rest.indexOf('|');
		return new String[]
		{
			(bar < 0 ? rest : rest.substring(0, bar)).trim(),
			bar < 0 ? "" : rest.substring(bar + 1).trim()
		};
	}

	/**
	 * AiBotManager.heard: a chat line of a live GM.
	 * @param isGm the sender is a live GM
	 * @param gm his name
	 * @param x his place (the timeline entry)
	 * @return the line was the lab's - the bots do not hear it
	 */
	static boolean heard(boolean isGm, String gm, String text, int x, int y, int z, Runnable asMark)
	{
		if (!isGm || !AiLife.debugLabs())
		{
			return false; // ADR-0144: with the labs off the signs are plain chat.
		}
		final String line = text == null ? "" : text.trim();
		switch (word(line))
		{
			case OWNER ->
			{
				AiDungeonLabLog.add("OWNER", gm, cut(line.substring(1).trim()), x, y, z);
				return true;
			}
			case MARK ->
			{
				asMark.run();
				return true;
			}
			case ROOM ->
			{
				final String[] w = roomWords(line);
				AiDungeonLabOwner.roomHere(gm, w[0], 0, w[1], "");
				return true;
			}
			default ->
			{
				return false;
			}
		}
	}

	static String cut(String s)
	{
		final String v = s == null ? "" : s.trim();
		return v.length() > TEXT_MAX ? v.substring(0, TEXT_MAX) : v;
	}

	// ---------------------------------------------------------------- the paths

	static String error(String why)
	{
		return "{\"ok\":false,\"error\":" + AiLlm.jsonString(why) + "}";
	}

	private static String ok(String why)
	{
		return why == null ? "{\"ok\":true}" : error(why);
	}

	private static int num(Object body, String key, int def)
	{
		return (body instanceof Map<?, ?> m) && (m.get(key) instanceof Number n) ? n.intValue() : def;
	}

	private static long numQ(Map<String, String> q, String key, long def)
	{
		try
		{
			return (q == null) || (q.get(key) == null) ? def : Long.parseLong(q.get(key).trim());
		}
		catch (NumberFormatException e)
		{
			return def;
		}
	}

	private static String str(Object body, String key)
	{
		return (body instanceof Map<?, ?> m) && (m.get(key) instanceof String s) ? s.trim() : "";
	}

	/** {"57": 1000} -> id -> count; a wrong key or value is an error ({@code null}). */
	static Map<Integer, Integer> supplies(Object raw)
	{
		final Map<Integer, Integer> out = new TreeMap<>();
		if (raw == null)
		{
			return out;
		}
		if (!(raw instanceof Map<?, ?> m))
		{
			return null;
		}
		for (Map.Entry<?, ?> e : m.entrySet())
		{
			try
			{
				final int id = Integer.parseInt(String.valueOf(e.getKey()).trim());
				if (!(e.getValue() instanceof Number n) || (id <= 0) || (n.intValue() <= 0))
				{
					return null;
				}
				out.put(id, n.intValue());
			}
			catch (NumberFormatException bad)
			{
				return null;
			}
		}
		return out;
	}

	/** Who an order is for: a bot's name, "group:N" or "all" -> the names. */
	static List<String> targets(String to)
	{
		final List<String> out = new ArrayList<>();
		final String t = to == null ? "" : to.trim();
		if (t.equalsIgnoreCase("all"))
		{
			AiDungeonLabState.bots().forEach(s -> out.add(s.name()));
		}
		else if (t.toLowerCase(Locale.ROOT).startsWith("group:"))
		{
			try
			{
				AiDungeonLabState.members(Integer.parseInt(t.substring(6).trim())).forEach(s -> out.add(s.name()));
			}
			catch (NumberFormatException e)
			{
				// No such group: nobody.
			}
		}
		else
		{
			final AiDungeonLabState.Spec s = AiDungeonLabState.bot(t);
			if (s != null)
			{
				out.add(s.name());
			}
		}
		return out;
	}

	/**
	 * One request.
	 * @return the JSON answer, or {@code null} for a path that is not the lab's
	 */
	static String handle(String path, boolean post, Map<String, String> q, Object body)
	{
		if ((path == null) || !path.startsWith(PREFIX))
		{
			return null;
		}
		if (!READS.contains(path) && !WRITES.contains(path))
		{
			return null;
		}
		if (WRITES.contains(path) && !post)
		{
			return error("POST only");
		}
		if (WRITES.contains(path) && !AiLife.debugLabs())
		{
			return error(LABS_OFF); // ADR-0144: life.ini DebugLabs = false - the pages only show.
		}
		if (WRITES.contains(path) && !(body instanceof Map<?, ?>))
		{
			return error("the body is not a JSON object");
		}
		try
		{
			return switch (path)
			{
				case STATE -> AiDungeonLab.stateJson();
				case META -> AiDungeonLab.metaJson();
				case LOG -> log(q, null);
				case INBOX -> log(q, AiDungeonLabLog.INBOX);
				case CREATE -> create(body);
				case REMOVE -> remove(body);
				case GIVE -> give(body);
				case REGROUP -> ok(regroup(body));
				case GROUP -> group(body);
				case START -> each(body, AiDungeonLab::start);
				case STOP -> each(body, AiDungeonLab::stop);
				case RESET -> each(body, AiDungeonLab::reset);
				case SHOWCASE -> ok(AiDungeonLabOwner.showcase(str(body, "gm"), Boolean.TRUE.equals(((Map<?, ?>) body).get("on"))));
				case ROOM -> room(body);
				case ROOM_DELETE -> AiDungeonLabState.dropRoom(str(body, "id")) ? ok(null) : error("no such room");
				case BRING -> ok(AiDungeonLabOwner.bring(str(body, "gm"), num(body, "x", 0), num(body, "y", 0), num(body, "z", 0)));
				case COMMAND -> command(body);
				case SAY -> say(body);
				case MARK -> mark(body, "MARK");
				case OWNER -> mark(body, "OWNER");
				case INSTRUCTION -> instruction(body);
				case INSTRUCTION_SETTLE -> AiDungeonLabState.settle(num(body, "id", 0), Boolean.TRUE.equals(((Map<?, ?>) body).get("confirm"))) ? ok(null) : error("no such instruction");
				default -> null;
			};
		}
		catch (RuntimeException e)
		{
			AiDungeonLabLog.add("SYS", "", path + " failed: " + e);
			return error("server error (" + e + ")");
		}
	}

	private static String log(Map<String, String> q, Set<String> only)
	{
		final Set<String> kinds = only != null ? only : AiDungeonLabLog.kinds(q == null ? null : q.get("kinds"));
		final String who = q == null ? null : q.get("who");
		final int max = (int) numQ(q, "max", AiDungeonLabLog.PAGE);
		final long since = numQ(q, "since", -1);
		return AiDungeonLabLog.json(since < 0 ? AiDungeonLabLog.tail((int) numQ(q, "tail", 300), kinds, who) : AiDungeonLabLog.since(since, kinds, who, max));
	}

	private static String create(Object body)
	{
		final Map<Integer, Integer> supplies = supplies(((Map<?, ?>) body).get("supplies"));
		if (supplies == null)
		{
			return error("supplies must be {\"item id\": count}");
		}
		final int count = Math.max(1, Math.min(CREATE_MAX, num(body, "count", 1)));
		final StringBuilder names = new StringBuilder("[");
		for (int i = 0; i < count; i++)
		{
			final String name = AiDungeonLab.create(num(body, "classId", -1), num(body, "level", 1), num(body, "grade", -1), num(body, "enchant", 0), num(body, "group", 1), supplies);
			if (name.startsWith("!"))
			{
				return i == 0 ? error(name.substring(1)) : "{\"ok\":true,\"names\":" + names + "],\"error\":" + AiLlm.jsonString(name.substring(1)) + "}";
			}
			names.append(i == 0 ? "" : ",").append(AiLlm.jsonString(name));
		}
		return "{\"ok\":true,\"names\":" + names + "]}";
	}

	private static String remove(Object body)
	{
		final List<String> names = targets(Boolean.TRUE.equals(((Map<?, ?>) body).get("all")) ? "all" : num(body, "group", 0) > 0 ? "group:" + num(body, "group", 0) : str(body, "name"));
		if (names.isEmpty())
		{
			return error("nobody to remove");
		}
		for (String name : names)
		{
			final String why = AiDungeonLab.remove(name);
			if (why != null)
			{
				return error(name + ": " + why);
			}
		}
		return "{\"ok\":true,\"removed\":" + names.size() + "}";
	}

	private static String give(Object body)
	{
		final Map<Integer, Integer> supplies = supplies(((Map<?, ?>) body).get("supplies"));
		if ((supplies == null) || supplies.isEmpty())
		{
			return error("supplies must be {\"item id\": count}");
		}
		final List<String> names = targets(str(body, "to"));
		if (names.isEmpty())
		{
			return error("nobody to give to");
		}
		for (String name : names)
		{
			final String why = AiDungeonLab.give(name, supplies);
			if (why != null)
			{
				return error(name + ": " + why);
			}
		}
		return ok(null);
	}

	private static String regroup(Object body)
	{
		final String why = AiDungeonLabState.regroup(str(body, "name"), num(body, "group", 0));
		if (why == null)
		{
			AiDungeonLabLog.add("SYS", str(body, "name"), "moved to group " + num(body, "group", 0) + " (the party changes at the next reset)");
		}
		return why;
	}

	/** A change of a group: the dungeon, the start ("gm" - where the GM stands, "dungeon" - the dungeon's own point, [x, y, z]), the behaviour, the rooms, the numbers, the puller. */
	private static String group(Object body)
	{
		final Map<?, ?> m = (Map<?, ?>) body;
		final int id = num(body, "id", 0);
		String dungeon = m.containsKey("dungeon") ? str(body, "dungeon") : null;
		int[] start = null;
		final Object rawStart = m.get("start");
		if ("gm".equals(rawStart))
		{
			start = AiDungeonLabOwner.placeOf(str(body, "gm"));
			if (start == null)
			{
				return error("no GM in the game");
			}
			if (dungeon == null)
			{
				dungeon = AiDungeonLabOwner.nearestDungeon(start[0], start[1], start[2]);
			}
		}
		else if ("dungeon".equals(rawStart))
		{
			final AiSignsRules.Dungeon d = AiDungeonLab.dungeon(dungeon == null ? "" : dungeon);
			if (d == null)
			{
				return error("choose a dungeon first");
			}
			start = new int[]
			{
				d.x(),
				d.y(),
				d.z()
			};
		}
		else if ((rawStart instanceof List<?> l) && (l.size() >= 3) && (l.get(0) instanceof Number x) && (l.get(1) instanceof Number y) && (l.get(2) instanceof Number z))
		{
			start = new int[]
			{
				x.intValue(),
				y.intValue(),
				z.intValue()
			};
		}
		else if (rawStart != null)
		{
			return error("start must be \"gm\", \"dungeon\" or [x, y, z]");
		}
		AiDungeonLabState.Mode mode = null;
		if (m.containsKey("mode"))
		{
			try
			{
				mode = AiDungeonLabState.Mode.valueOf(str(body, "mode").toUpperCase(Locale.ROOT));
			}
			catch (IllegalArgumentException e)
			{
				return error("no behaviour " + str(body, "mode"));
			}
		}
		List<String> rooms = null;
		if (m.get("rooms") instanceof List<?> l)
		{
			rooms = new ArrayList<>();
			for (Object o : l)
			{
				rooms.add(String.valueOf(o));
			}
		}
		Map<String, Integer> params = null;
		if (m.get("params") instanceof Map<?, ?> pm)
		{
			params = new TreeMap<>();
			for (Map.Entry<?, ?> e : pm.entrySet())
			{
				if (!(e.getValue() instanceof Number n))
				{
					return error("parameter " + e.getKey() + " must be a number");
				}
				params.put(String.valueOf(e.getKey()), n.intValue());
			}
		}
		final String why = AiDungeonLabState.setGroup(id, dungeon, start, mode, rooms, params, m.containsKey("puller") ? str(body, "puller") : null);
		if (why == null)
		{
			final AiDungeonLabState.Group g = AiDungeonLabState.group(id);
			AiDungeonLabLog.add("SYS", "group " + id, "set: " + AiDungeonLabState.groupJson(g));
		}
		return ok(why);
	}

	/** {"group": N} - one group, 0 or none - every group that has bots. */
	private static String each(Object body, java.util.function.IntFunction<String> what)
	{
		final int one = num(body, "group", 0);
		if (one > 0)
		{
			return ok(what.apply(one));
		}
		String first = null;
		for (AiDungeonLabState.Group g : AiDungeonLabState.groups())
		{
			if (!AiDungeonLabState.members(g.id).isEmpty())
			{
				final String why = what.apply(g.id);
				first = (first == null) && (why != null) ? "group " + g.id + ": " + why : first;
			}
		}
		return ok(first);
	}

	private static String room(Object body)
	{
		final Map<?, ?> m = (Map<?, ?>) body;
		if (m.containsKey("camp"))
		{
			return camp(body, m.get("camp"));
		}
		if (Boolean.TRUE.equals(m.get("spawns")))
		{
			// ADR-1001 (owner 28.12): {"spawns": true} - the rooms of every dungeon from the core's spawn territories, {"dungeon": name} - of one.
			final String made = AiDungeonLabOwner.roomsFromSpawns(str(body, "dungeon"));
			return made.startsWith("!") ? error(made.substring(1)) : "{\"ok\":true,\"made\":" + made + "}";
		}
		final String id;
		if (Boolean.TRUE.equals(m.get("here")) && str(body, "id").isEmpty())
		{
			id = AiDungeonLabOwner.roomHere(str(body, "gm"), str(body, "name"), num(body, "radius", 0), cut(str(body, "note")), str(body, "dungeon"));
		}
		else
		{
			int x = num(body, "x", 0);
			int y = num(body, "y", 0);
			int z = num(body, "z", 0);
			if (Boolean.TRUE.equals(m.get("here")))
			{
				final int[] at = AiDungeonLabOwner.placeOf(str(body, "gm"));
				if (at == null)
				{
					return error("no GM in the game");
				}
				x = at[0];
				y = at[1];
				z = at[2];
			}
			id = AiDungeonLabState.putRoom(str(body, "id"), str(body, "dungeon"), str(body, "name"), x, y, z, num(body, "radius", 0), m.containsKey("note") ? cut(str(body, "note")) : null, null);
			if (!id.startsWith("!"))
			{
				AiDungeonLabOwner.fillMobs(); // ADR-1001: a room given by its point takes its monsters from the core's spawns.
			}
		}
		return id.startsWith("!") ? error(id.substring(1)) : "{\"ok\":true,\"id\":" + AiLlm.jsonString(id) + "}";
	}

	/**
	 * ADR-1001 (quiz 28.12: "the owner's mark of a room comes before the point the group finds"): the pull point of a room -
	 * {"id": room, "camp": "here", "gm": name} where the GM stands, {"camp": [x, y, z]} a point, {"camp": "none"} takes it away.
	 */
	private static String camp(Object body, Object camp)
	{
		final String id = str(body, "id");
		int[] at = null;
		if ("here".equals(camp))
		{
			at = AiDungeonLabOwner.placeOf(str(body, "gm"));
			if (at == null)
			{
				return error("no GM in the game");
			}
		}
		else if ((camp instanceof List<?> l) && (l.size() >= 3) && (l.get(0) instanceof Number x) && (l.get(1) instanceof Number y) && (l.get(2) instanceof Number z))
		{
			at = new int[]
			{
				x.intValue(),
				y.intValue(),
				z.intValue()
			};
		}
		else if (!"none".equals(camp))
		{
			return error("camp: \"here\", [x, y, z] or \"none\"");
		}
		final String why = AiDungeonLabState.setCamp(id, at);
		return why != null ? error(why) : "{\"ok\":true,\"id\":" + AiLlm.jsonString(id) + "}";
	}

	private static String command(Object body)
	{
		final List<String> cmds = new ArrayList<>();
		if (((Map<?, ?>) body).get("cmds") instanceof List<?> l)
		{
			for (Object o : l)
			{
				final String c = cut(String.valueOf(o));
				if (!c.isEmpty())
				{
					cmds.add(c);
				}
			}
		}
		final List<String> names = targets(str(body, "to"));
		if (names.isEmpty())
		{
			return error("nobody to command: to = a bot's name, \"group:N\" or \"all\"");
		}
		final String by = str(body, "by").isEmpty() ? AiDungeonLab.CLAUDE : str(body, "by");
		final StringBuilder refused = new StringBuilder();
		for (String name : names)
		{
			final String why = AiDungeonLabDrive.order(name, cmds, by);
			if (why != null)
			{
				refused.append(refused.length() == 0 ? "" : "; ").append(why);
			}
		}
		return refused.length() == 0 ? "{\"ok\":true,\"bots\":" + names.size() + ",\"last\":" + AiDungeonLabLog.last() + "}" : error(refused.toString());
	}

	private static String say(Object body)
	{
		final String text = cut(str(body, "text"));
		if (text.isEmpty())
		{
			return error("text is empty");
		}
		final String why = AiDungeonLabOwner.say(str(body, "gm"), text);
		return "{\"ok\":true" + (why == null ? "" : ",\"note\":" + AiLlm.jsonString(why)) + "}";
	}

	/** The owner's mark or word from the page (the same kinds as from the chat). */
	private static String mark(Object body, String kind)
	{
		final String text = cut(str(body, "text"));
		if (text.isEmpty())
		{
			return error("text is empty");
		}
		final int[] at = AiDungeonLabOwner.placeOf(str(body, "gm"));
		final long seq = AiDungeonLabLog.add(kind, "page", text, at == null ? 0 : at[0], at == null ? 0 : at[1], at == null ? 0 : at[2]);
		return "{\"ok\":true,\"seq\":" + seq + "}";
	}

	private static String instruction(Object body)
	{
		final String text = cut(str(body, "text"));
		if (text.isEmpty())
		{
			return error("text is empty");
		}
		final int id = AiDungeonLabState.draft(text);
		AiDungeonLabLog.add("CLAUDE", AiDungeonLab.CLAUDE, "instruction #" + id + " written down, waits for the owner's word: " + text);
		return "{\"ok\":true,\"id\":" + id + "}";
	}
}
