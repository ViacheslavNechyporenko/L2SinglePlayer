/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Animated NPCs, the incarnations of the epic bosses (ADR-0038, sections 2-5): "Valar Morghulis" with an epic boss targeted makes its
 * double appear by the owner - an NPC of the overlay (a Monster with the epic's look, no drop, no experience, no minions), one spawn, never
 * respawned; the real boss and its scripts are not touched. The map "epic -> double" is kb\epic_doubles.json. Body file: core calls
 * allowed (the templates, the spawn, the geodata, the removal).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.entity.spawns.Spawn;
import org.l2jmobius.gameserver.geoengine.GeoEngine;

/**
 * {@code kb\epic_doubles.json} ({@code "format": 1}): {@code doubles} - {@code double} (the id of the overlay NPC), {@code epic} (the id of
 * the real boss), {@code also} (the ids of its namesakes - the same double), {@code name}, {@code level}. No file, a broken one, or no
 * template of the double on the server (the overlay of setup step 10 not installed) - the incarnation is refused with
 * {@link AiPuppetTalk#WHY_NO_DOUBLES}. The double is a puppet of the kind {@link AiPuppetTalk.Kind#EPIC}: at any end of its service it is
 * removed from the world (AiPuppet#drop), it never "goes home".
 */
final class AiPuppetEpic
{
	private static final Logger LOGGER = Logger.getLogger(AiPuppetEpic.class.getName());

	static final String FILE = "epic_doubles.json";
	/** The format this code reads. */
	static final int FORMAT = 1;
	/** The double appears this far from the owner beyond the two collision radii, game units. */
	static final int GAP = 40;

	/** What came of a spawn: the double, else the reason (Russian). */
	record Made(Npc npc, String why)
	{
	}

	/** A root word this short (normalised) or shorter matches a whole word only ("кор" is not "корова" / "король"). */
	static final int WHOLE_WORD_MAX = 3;

	/** One record of the map by its names: the epic and its namesakes (the boss first), the English name and the root variants (normalised words). */
	record Named(List<Integer> ids, String name, List<List<String>> roots)
	{
	}

	/** Any epic id (the boss and its namesakes) -> the double's id; {@code null} - not read yet. */
	private static volatile Map<Integer, Integer> _doubles;
	/** The records by their names (the same read of the file as {@link #_doubles}); {@code null} - not read yet. */
	private static volatile List<Named> _names;

	private AiPuppetEpic()
	{
	}

	/** Reads (again) {@code data\aibots\kb\epic_doubles.json}: the doubles and the names from one read. */
	static synchronized void load()
	{
		final Object root = AiData.readKb(FILE);
		_doubles = parse(root);
		_names = names(_doubles.isEmpty() ? null : root);
		LOGGER.info("AiPuppetEpic: " + _doubles.size() + " epic ids with a double.");
	}

	/**
	 * The map of a parsed file: any epic id -> the double's id; a broken file, another format, a record without ids - left out (empty map).
	 * An id that repeats keeps its first double.
	 */
	static Map<Integer, Integer> parse(Object root)
	{
		final Map<Integer, Integer> out = new HashMap<>();
		if ((root == null) || !(AiData.get(root, "format") instanceof Double) || (AiData.getInt(root, "format") != FORMAT))
		{
			if (root != null)
			{
				LOGGER.warning("AiPuppetEpic: " + FILE + " has format " + AiData.get(root, "format") + ", this code reads " + FORMAT + " - no doubles.");
			}
			return Map.of();
		}
		for (Object d : AiData.getList(root, "doubles"))
		{
			final int twin = AiData.getInt(d, "double");
			final int epic = AiData.getInt(d, "epic");
			if ((twin <= 0) || (epic <= 0))
			{
				continue;
			}
			out.putIfAbsent(epic, twin);
			for (Object also : AiData.getList(d, "also"))
			{
				if ((also instanceof Double id) && (id.intValue() > 0))
				{
					out.putIfAbsent(id.intValue(), twin);
				}
			}
		}
		return Map.copyOf(out);
	}

	private static Map<Integer, Integer> doubles()
	{
		Map<Integer, Integer> map = _doubles;
		if (map == null)
		{
			load();
			map = _doubles;
		}
		return map;
	}

	/** The id of the double of this epic (or of its namesake), 0 - none. */
	static int doubleOf(int npcId)
	{
		final Integer twin = doubles().get(npcId);
		return (twin == null) ? 0 : twin;
	}

	/** The records of a parsed file by their names ({@code ru} - the root variants, normalised by {@link AiKb#norm}); a record without ids - left out. */
	static List<Named> names(Object root)
	{
		final List<Named> out = new ArrayList<>();
		for (Object d : AiData.getList(root, "doubles"))
		{
			final List<Integer> ids = new ArrayList<>();
			final int epic = AiData.getInt(d, "epic");
			if ((AiData.getInt(d, "double") <= 0) || (epic <= 0))
			{
				continue;
			}
			ids.add(epic);
			for (Object also : AiData.getList(d, "also"))
			{
				if ((also instanceof Double id) && (id.intValue() > 0) && !ids.contains(id.intValue()))
				{
					ids.add(id.intValue());
				}
			}
			final List<List<String>> roots = new ArrayList<>();
			for (Object v : AiData.getList(d, "ru"))
			{
				final String norm = (v instanceof String s) ? AiKb.norm(s) : "";
				if (!norm.isEmpty())
				{
					roots.add(List.of(norm.split(" ")));
				}
			}
			out.add(new Named(List.copyOf(ids), AiKb.norm(AiData.getString(d, "name", "")), List.copyOf(roots)));
		}
		return List.copyOf(out);
	}

	/**
	 * The epic ids (the bosses and their namesakes, in the file's order) the text names: the exact English name of a record, or a root
	 * variant of its {@code ru} - every root word starts a word of the text, a root of {@value #WHOLE_WORD_MAX} letters or fewer is a whole
	 * word (both normalised by {@link AiKb#norm}: Cyrillic -> Latin). None - an empty list.
	 */
	static List<Integer> named(String text)
	{
		final String q = AiKb.norm(text);
		final List<Integer> out = new ArrayList<>();
		if (q.isEmpty())
		{
			return out;
		}
		List<Named> names = _names;
		if (names == null)
		{
			load();
			names = _names;
		}
		final List<String> words = List.of(q.split(" "));
		for (Named n : names)
		{
			if (q.equals(n.name()) || n.roots().stream().anyMatch(v -> fits(v, words)))
			{
				n.ids().stream().filter(id -> !out.contains(id)).forEach(out::add);
			}
		}
		return out;
	}

	/** Every root word of the variant starts a word of the line; a root of {@value #WHOLE_WORD_MAX} letters or fewer is the whole word. */
	static boolean fits(List<String> variant, List<String> words)
	{
		if (variant.isEmpty())
		{
			return false;
		}
		for (String root : variant)
		{
			if (words.stream().noneMatch(w -> (root.length() <= WHOLE_WORD_MAX) ? w.equals(root) : w.startsWith(root)))
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * The double of the epic by the owner: one spawn, never respawned, at a point by the owner the geodata lets it stand on (the line from
	 * the owner checked to the wall, as AttackableAI checks its steps).
	 */
	static Made spawn(Player owner, int epicNpcId)
	{
		final Map<Integer, Integer> map = doubles();
		if (map.isEmpty())
		{
			return new Made(null, AiPuppetTalk.WHY_NO_DOUBLES);
		}
		final int twin = doubleOf(epicNpcId);
		if (twin == 0)
		{
			return new Made(null, AiPuppetTalk.WHY_NO_DOUBLE);
		}
		final NpcTemplate template = NpcData.getInstance().getTemplate(twin);
		if (template == null)
		{
			LOGGER.warning("AiPuppetEpic: no NPC " + twin + " on the server (the overlay of setup step 10).");
			return new Made(null, AiPuppetTalk.WHY_NO_DOUBLES);
		}
		final double angle = Rnd.get(360) * (Math.PI / 180);
		final int away = owner.getTemplate().getCollisionRadius() + template.getCollisionRadius() + GAP;
		final int x = owner.getX() + (int) (Math.cos(angle) * away);
		final int y = owner.getY() + (int) (Math.sin(angle) * away);
		final Location at = GeoEngine.getInstance().getValidLocation(owner.getX(), owner.getY(), owner.getZ(), x, y, owner.getZ(), owner.getInstanceId());
		try
		{
			final Spawn spawn = new Spawn(template);
			spawn.setXYZ(at.getX(), at.getY(), AiMove.groundZ(at.getX(), at.getY(), owner.getZ()));
			spawn.setAmount(1);
			spawn.setHeading(owner.getHeading());
			spawn.setInstanceId(owner.getInstanceId());
			spawn.init();
			spawn.stopRespawn();
			final Npc npc = spawn.getLastSpawn();
			if ((npc != null) && npc.isSpawned())
			{
				return new Made(npc, null);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiPuppetEpic: cannot spawn the double " + twin + " of " + epicNpcId, e);
		}
		return new Made(null, AiPuppetTalk.WHY_FAILED);
	}

	/** The double leaves the world: no respawn, removed; a dead one is left to the core's decay (its spawn never respawns it). */
	static void vanish(Npc npc)
	{
		try
		{
			final Spawn spawn = npc.getSpawn();
			if (spawn != null)
			{
				spawn.stopRespawn();
			}
			if (!npc.isDead())
			{
				npc.deleteMe();
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiPuppetEpic: cannot remove " + npc.getName(), e);
		}
	}
}
