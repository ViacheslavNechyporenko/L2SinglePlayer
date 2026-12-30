/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1004, the review of 28.12 (owner's quiz 28.12: "keep the schemes with us"): the saved schemes of the players of the NPC buffer
 * live in a file of the module, not in the core's table of schemes.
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
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The core's table (SchemeBufferTable) throws out of a scheme, when it reads it from the database, every buff that is not in the
 * core's own list of buffs (SchemeBufferSkills.xml) - and the buffer of the module sells buffs the list does not have (the hot
 * springs, Noblesse, the Victories of Pa'agrio, the hero buffs): after a restart a player's scheme came back without them. The core
 * also writes its table only when the server goes down. Here a scheme keeps whatever ids the player put into it and the file is
 * written at every change.
 * <p>
 * The file - {@code data/aibots/buffer_schemes.json}: {@code {"format":1,"players":{"<object id>":{"<name>":[ids]}}}}. It names
 * characters of the database (setup step 23: the ledger).
 * <p>
 * Logic file (CLAUDE.md 2.3): JDK only. The window and the cast are in the body file of the buffer.
 */
final class AiBufferSchemes
{
	private static final Logger LOGGER = Logger.getLogger(AiBufferSchemes.class.getName());
	static final Path FILE = Path.of("data", "aibots", "buffer_schemes.json");

	private static volatile Path _file = FILE;
	/** The object id of a player - the name of a scheme - the ids of its buffs, in the order they were added. */
	private static final Map<Integer, Map<String, List<Integer>>> PLAYERS = new TreeMap<>();
	private static boolean _loaded;

	private AiBufferSchemes()
	{
	}

	/** The harness: another file, read anew. */
	static synchronized void use(Path file)
	{
		_file = file;
		_loaded = false;
		PLAYERS.clear();
	}

	/** Has this player any record here (an empty one too)? Without one the body brings its old schemes over from the core once. */
	static synchronized boolean knows(int playerId)
	{
		load();
		return PLAYERS.containsKey(playerId);
	}

	/** The schemes of a player: name - ids (copies; never {@code null}). */
	static synchronized Map<String, List<Integer>> schemes(int playerId)
	{
		load();
		final Map<String, List<Integer>> out = new LinkedHashMap<>();
		final Map<String, List<Integer>> own = PLAYERS.get(playerId);
		if (own != null)
		{
			own.forEach((name, ids) -> out.put(name, List.copyOf(ids)));
		}
		return out;
	}

	/** The buffs of one scheme (a copy; empty - no such scheme or nothing in it). */
	static synchronized List<Integer> scheme(int playerId, String name)
	{
		load();
		final Map<String, List<Integer>> own = PLAYERS.get(playerId);
		final List<Integer> ids = own == null ? null : own.get(name);
		return ids == null ? List.of() : List.copyOf(ids);
	}

	/** A scheme is made or replaced. */
	static synchronized void set(int playerId, String name, List<Integer> ids)
	{
		load();
		PLAYERS.computeIfAbsent(playerId, k -> new LinkedHashMap<>()).put(name, new ArrayList<>(ids));
		save();
	}

	/** A player's record with no scheme: it is known here from now on (nothing is brought over from the core again). */
	static synchronized void touch(int playerId)
	{
		load();
		if (!PLAYERS.containsKey(playerId))
		{
			PLAYERS.put(playerId, new LinkedHashMap<>());
			save();
		}
	}

	/** @return was the buff added (the scheme exists and did not have it) */
	static synchronized boolean add(int playerId, String name, int skillId)
	{
		load();
		final Map<String, List<Integer>> own = PLAYERS.get(playerId);
		final List<Integer> ids = own == null ? null : own.get(name);
		if ((ids == null) || ids.contains(skillId))
		{
			return false;
		}
		ids.add(skillId);
		save();
		return true;
	}

	/** @return was the buff taken out */
	static synchronized boolean remove(int playerId, String name, int skillId)
	{
		load();
		final Map<String, List<Integer>> own = PLAYERS.get(playerId);
		final List<Integer> ids = own == null ? null : own.get(name);
		if ((ids == null) || !ids.remove(Integer.valueOf(skillId)))
		{
			return false;
		}
		save();
		return true;
	}

	/** @return was the scheme deleted */
	static synchronized boolean delete(int playerId, String name)
	{
		load();
		final Map<String, List<Integer>> own = PLAYERS.get(playerId);
		if ((own == null) || (own.remove(name) == null))
		{
			return false;
		}
		save();
		return true;
	}

	// ---------------------------------------------------------------- the file

	static synchronized String json()
	{
		final StringBuilder sb = new StringBuilder("{\"format\":1,\"players\":{");
		boolean firstPlayer = true;
		for (Map.Entry<Integer, Map<String, List<Integer>>> p : PLAYERS.entrySet())
		{
			sb.append(firstPlayer ? "" : ",").append("\n\"").append(p.getKey()).append("\":{");
			firstPlayer = false;
			boolean first = true;
			for (Map.Entry<String, List<Integer>> s : p.getValue().entrySet())
			{
				sb.append(first ? "" : ",").append('"').append(s.getKey().replace("\\", "\\\\").replace("\"", "\\\"")).append("\":[");
				first = false;
				for (int i = 0; i < s.getValue().size(); i++)
				{
					sb.append(i == 0 ? "" : ",").append(s.getValue().get(i));
				}
				sb.append(']');
			}
			sb.append('}');
		}
		return sb.append("\n}}\n").toString();
	}

	private static void save()
	{
		final Path file = _file;
		try
		{
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, json(), StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiBufferSchemes: " + file + " was not written - the schemes live in memory until the next change", e);
		}
	}

	private static void load()
	{
		if (_loaded)
		{
			return;
		}
		_loaded = true;
		final Path file = _file;
		if (!Files.exists(file))
		{
			return;
		}
		try
		{
			final Object root = AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8));
			if (!(root instanceof Map<?, ?> m) || !(m.get("players") instanceof Map<?, ?> players))
			{
				LOGGER.warning("AiBufferSchemes: " + file + " is not a file of schemes - the schemes start empty.");
				AiLateWrite.aside(file); // The review of 29.12 (third look): the unread file goes aside as .bad - the next write does not wipe what a hand may still mend.
				return;
			}
			for (Map.Entry<?, ?> p : players.entrySet())
			{
				final int id;
				try
				{
					id = Integer.parseInt(String.valueOf(p.getKey()));
				}
				catch (NumberFormatException e)
				{
					continue;
				}
				final Map<String, List<Integer>> own = new LinkedHashMap<>();
				if (p.getValue() instanceof Map<?, ?> schemes)
				{
					for (Map.Entry<?, ?> s : schemes.entrySet())
					{
						final List<Integer> ids = new ArrayList<>();
						if (s.getValue() instanceof List<?> list)
						{
							for (Object o : list)
							{
								if ((o instanceof Number n) && !ids.contains(n.intValue()))
								{
									ids.add(n.intValue());
								}
							}
						}
						own.put(String.valueOf(s.getKey()), ids);
					}
				}
				PLAYERS.put(id, own);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBufferSchemes: " + file + " was not read - the schemes start empty", e);
			PLAYERS.clear();
			AiLateWrite.aside(file); // The review of 29.12 (third look): the unread file goes aside as .bad - the next write does not wipe what a hand may still mend.
		}
	}
}
