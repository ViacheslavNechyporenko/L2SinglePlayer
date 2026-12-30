/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1001 (owner 28.12: "the spawns are written in the core ... every catacomb and every necropolis in one go ... the bot must
 * see the whole room, its size"): the plan of the 14 dungeons - the rooms as the datapack itself draws them (the spawn
 * territories of data/spawns/Catacombs: the outline, the heights, which monsters and how many).
 * Logic file: only the JDK - no core, no world. Read once from the server's own files; the map, the lab and the hunt ask it.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The rooms of the Seven Signs dungeons (ARCHITECTURE 18zzzzg): one {@link Area} per spawn territory.
 */
public final class AiDungeonPlan
{
	/** The server's own spawn files of the dungeons (the working folder of the game server is server\game). */
	static final Path DIR = Path.of("data", "spawns", "Catacombs");
	/** A monster this far outside the outline still counts as the room's (monsters walk a little out of their territory). */
	static final int EDGE = 150;
	/**
	 * Owner 28.12 ("everybody of the level may go there, but not all of them at once - nobody would hunt above"): a dungeon
	 * takes this many bots per room it has (a room feeds one small party); a full one is not offered, the bot hunts above.
	 */
	static final int SEATS_PER_ROOM = 2;

	/**
	 * A room: the territory's name in the datapack, the outline (xs[i], ys[i]), the heights, the monsters ({id, count}).
	 */
	public record Area(String name, int[] xs, int[] ys, int minZ, int maxZ, int[][] npcs)
	{
		/** The middle of the outline's corners. */
		public int x()
		{
			long sum = 0;
			for (int v : xs)
			{
				sum += v;
			}
			return (int) (sum / xs.length);
		}

		public int y()
		{
			long sum = 0;
			for (int v : ys)
			{
				sum += v;
			}
			return (int) (sum / ys.length);
		}

		public int z()
		{
			return (minZ + maxZ) / 2;
		}

		/** How far the farthest corner lies from the middle. */
		public int reach()
		{
			final int cx = x();
			final int cy = y();
			double far = 0;
			for (int i = 0; i < xs.length; i++)
			{
				far = Math.max(far, Math.hypot(xs[i] - cx, ys[i] - cy));
			}
			return (int) Math.ceil(far);
		}

		/** The outline as one row: x0, y0, x1, y1, ... */
		public int[] outline()
		{
			final int[] flat = new int[xs.length * 2];
			for (int i = 0; i < xs.length; i++)
			{
				flat[i * 2] = xs[i];
				flat[(i * 2) + 1] = ys[i];
			}
			return flat;
		}

		public int monsters()
		{
			int sum = 0;
			for (int[] n : npcs)
			{
				sum += n[1];
			}
			return sum;
		}
	}

	private static final Pattern SPAWN = Pattern.compile("<spawn\\b[^>]*?zone=\"([^\"]*)\"[^>]*>(.*?)</spawn>", Pattern.DOTALL);
	private static final Pattern TERRITORY = Pattern.compile("<territory\\b[^>]*?minZ=\"(-?\\d+)\"[^>]*?maxZ=\"(-?\\d+)\"");
	private static final Pattern NODE = Pattern.compile("<node\\b[^>]*?x=\"(-?\\d+)\"[^>]*?y=\"(-?\\d+)\"");
	private static final Pattern NPC = Pattern.compile("<npc\\b[^>]*?id=\"(\\d+)\"[^>]*?count=\"(\\d+)\"");

	private static volatile Map<String, List<Area>> _plan;

	private AiDungeonPlan()
	{
	}

	/** The rooms of one spawn file's text, in the order of the territory names. */
	static List<Area> parse(String xml)
	{
		final List<Area> out = new ArrayList<>();
		final Matcher spawn = SPAWN.matcher(xml);
		while (spawn.find())
		{
			final String body = spawn.group(2);
			final Matcher territory = TERRITORY.matcher(body);
			if (!territory.find())
			{
				continue;
			}
			final List<int[]> nodes = new ArrayList<>();
			final Matcher node = NODE.matcher(body);
			while (node.find())
			{
				nodes.add(new int[]
				{
					Integer.parseInt(node.group(1)),
					Integer.parseInt(node.group(2))
				});
			}
			final List<int[]> npcs = new ArrayList<>();
			final Matcher npc = NPC.matcher(body);
			while (npc.find())
			{
				npcs.add(new int[]
				{
					Integer.parseInt(npc.group(1)),
					Integer.parseInt(npc.group(2))
				});
			}
			if ((nodes.size() < 3) || npcs.isEmpty())
			{
				continue;
			}
			final int[] xs = new int[nodes.size()];
			final int[] ys = new int[nodes.size()];
			for (int i = 0; i < xs.length; i++)
			{
				xs[i] = nodes.get(i)[0];
				ys[i] = nodes.get(i)[1];
			}
			final int a = Integer.parseInt(territory.group(1));
			final int b = Integer.parseInt(territory.group(2));
			out.add(new Area(spawn.group(1), xs, ys, Math.min(a, b), Math.max(a, b), npcs.toArray(new int[0][])));
		}
		out.sort(Comparator.comparing(Area::name));
		return out;
	}

	/** The plan of a folder of spawn files: the dungeon's name ({@link AiSignsRules#DUNGEONS}) -> its rooms. A file that is no dungeon is skipped. */
	static Map<String, List<Area>> read(Path dir)
	{
		final Map<String, List<Area>> out = new LinkedHashMap<>();
		final Map<String, List<Area>> byFile = new LinkedHashMap<>();
		try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.xml"))
		{
			for (Path file : files)
			{
				final String name = file.getFileName().toString();
				byFile.put(name.substring(0, name.length() - 4), parse(Files.readString(file, StandardCharsets.UTF_8)));
			}
		}
		catch (IOException | RuntimeException e)
		{
			return out; // No files - no plan: the callers show nothing and the hunt keeps its circles.
		}
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			for (Map.Entry<String, List<Area>> e : byFile.entrySet())
			{
				if (e.getKey().equalsIgnoreCase(d.spawnFile()) && !e.getValue().isEmpty())
				{
					out.put(d.name(), List.copyOf(e.getValue()));
				}
			}
		}
		return out;
	}

	/** The plan of the server's own files, read once. */
	static Map<String, List<Area>> plan()
	{
		Map<String, List<Area>> plan = _plan;
		if (plan == null)
		{
			synchronized (AiDungeonPlan.class)
			{
				plan = _plan;
				if (plan == null)
				{
					plan = read(DIR);
					_plan = plan;
				}
			}
		}
		return plan;
	}

	/** How many bots a dungeon of so many rooms takes. */
	static int seats(int rooms)
	{
		return rooms * SEATS_PER_ROOM;
	}

	/** Is the dungeon full: as many bots inside as it has seats? A dungeon without a plan (no rooms known) is never full. */
	static boolean full(int inside, int rooms)
	{
		return (rooms > 0) && (inside >= seats(rooms));
	}

	/** Does the point stand in a room of any dungeon (a step over the border counts)? */
	public static boolean room(int x, int y, int z)
	{
		for (List<Area> areas : plan().values())
		{
			for (Area a : areas)
			{
				if ((z >= (a.minZ() - 200)) && (z <= (a.maxZ() + 200)) && (Math.abs(x - a.x()) <= (a.reach() + EDGE)) && (Math.abs(y - a.y()) <= (a.reach() + EDGE)) && near(a.outline(), x, y, EDGE))
				{
					return true;
				}
			}
		}
		return false;
	}

	/** The rooms of a dungeon by its name, empty - no such dungeon or no files. */
	public static List<Area> areas(String dungeon)
	{
		final List<Area> areas = plan().get(dungeon);
		return areas == null ? List.of() : areas;
	}

	/** The room a point stands in (the heights count, {@link #EDGE} does not), or {@code null}. */
	public static Area at(String dungeon, int x, int y, int z)
	{
		for (Area a : areas(dungeon))
		{
			if ((z >= (a.minZ() - 200)) && (z <= (a.maxZ() + 200)) && inside(a.outline(), x, y))
			{
				return a;
			}
		}
		return null;
	}

	/** Is the point inside the outline (x0, y0, x1, y1, ...)? The even-odd rule. */
	public static boolean inside(int[] outline, int x, int y)
	{
		if ((outline == null) || (outline.length < 6))
		{
			return false;
		}
		boolean in = false;
		final int n = outline.length / 2;
		for (int i = 0, j = n - 1; i < n; j = i++)
		{
			final long xi = outline[i * 2];
			final long yi = outline[(i * 2) + 1];
			final long xj = outline[j * 2];
			final long yj = outline[(j * 2) + 1];
			if (((yi > y) != (yj > y)) && (x < ((((xj - xi) * (double) (y - yi)) / (yj - yi)) + xi)))
			{
				in = !in;
			}
		}
		return in;
	}

	/** Is the point inside the outline or within {@code edge} of its border? */
	public static boolean near(int[] outline, int x, int y, int edge)
	{
		if (inside(outline, x, y))
		{
			return true;
		}
		if ((outline == null) || (outline.length < 6))
		{
			return false;
		}
		final int n = outline.length / 2;
		for (int i = 0, j = n - 1; i < n; j = i++)
		{
			if (toSegment(x, y, outline[j * 2], outline[(j * 2) + 1], outline[i * 2], outline[(i * 2) + 1]) <= edge)
			{
				return true;
			}
		}
		return false;
	}

	private static double toSegment(double px, double py, double ax, double ay, double bx, double by)
	{
		final double dx = bx - ax;
		final double dy = by - ay;
		final double len = (dx * dx) + (dy * dy);
		final double t = len == 0 ? 0 : Math.max(0, Math.min(1, (((px - ax) * dx) + ((py - ay) * dy)) / len));
		return Math.hypot(px - (ax + (t * dx)), py - (ay + (t * dy)));
	}

	/** The box of a dungeon's rooms: {minX, minY, maxX, maxY, minZ, maxZ}, or {@code null}. */
	public static int[] box(String dungeon)
	{
		final List<Area> areas = areas(dungeon);
		if (areas.isEmpty())
		{
			return null;
		}
		final int[] box =
		{
			Integer.MAX_VALUE,
			Integer.MAX_VALUE,
			Integer.MIN_VALUE,
			Integer.MIN_VALUE,
			Integer.MAX_VALUE,
			Integer.MIN_VALUE
		};
		for (Area a : areas)
		{
			for (int i = 0; i < a.xs().length; i++)
			{
				box[0] = Math.min(box[0], a.xs()[i]);
				box[1] = Math.min(box[1], a.ys()[i]);
				box[2] = Math.max(box[2], a.xs()[i]);
				box[3] = Math.max(box[3], a.ys()[i]);
			}
			box[4] = Math.min(box[4], a.minZ());
			box[5] = Math.max(box[5], a.maxZ());
		}
		return box;
	}
}
