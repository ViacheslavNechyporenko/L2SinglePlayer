/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1001 (owner 28.12: "I want to see every catacomb ... open our map, choose a catacomb or a necropolis and see its inside,
 * the whole inner map: where the monsters stand and of which level"; quiz 28.12: "the real plan by the geodata"): the inside of
 * the 14 dungeons for the route map editor - the rooms of AiDungeonPlan with their monsters, and the floor plan drawn from the
 * geodata at the dungeon's height. Part of the bot body: reads the GeoEngine and the NPC templates. Shows only, changes nothing.
 */
package org.l2jmobius.gameserver.aibots;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.imageio.ImageIO;

import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.geodata.Cell;

/**
 * The paths {@code /api/dungeons} (the list with the rooms) and {@code /api/dungeon/plan?name=} (a PNG) of {@link AiMap}
 * (ARCHITECTURE 18zzzzg).
 */
final class AiMapDungeons
{
	/** The plan reaches this far around the rooms (the corridors between and around them). */
	static final int MARGIN = 800;
	/** A floor counts as the dungeon's when it lies this far below its lowest room or above its highest one, at the most. */
	private static final int BAND = 300;
	/** The plan is never wider or higher than this many pixels: a pixel is one geodata cell (16), or two, four ... */
	private static final int MAX_PIXELS = 2200;
	private static final int FLOOR_LOW = 0xFF6F6553;
	private static final int FLOOR_HIGH = 0xFFCDBE9C;
	private static final int WALL = 0xFF3A342B;
	private static final int ROCK = 0xF00E1116;
	private static final int NO_GEO = 0xF0202020;

	private static final Map<String, byte[]> PLANS = new ConcurrentHashMap<>();

	private AiMapDungeons()
	{
	}

	/** The box of the plan in the world: {minX, minY, maxX, maxY}, or {@code null}. */
	static int[] frame(String dungeon)
	{
		final int[] box = AiDungeonPlan.box(dungeon);
		return box == null ? null : new int[]
		{
			box[0] - MARGIN,
			box[1] - MARGIN,
			box[2] + MARGIN,
			box[3] + MARGIN
		};
	}

	/** World units in one pixel of the plan: 16 (a geodata cell) while the picture stays inside {@link #MAX_PIXELS}. */
	static int unitsPerPixel(int[] frame)
	{
		int u = 16;
		while ((((frame[2] - frame[0]) / u) > MAX_PIXELS) || (((frame[3] - frame[1]) / u) > MAX_PIXELS))
		{
			u *= 2;
		}
		return u;
	}

	/** The 14 dungeons: the levels, the way in, the frame of the plan, the rooms (outline, heights, monsters). */
	static String json()
	{
		final StringBuilder sb = new StringBuilder("{\"period\":").append(AiLlm.jsonString(AiSignsRules.periodLine())).append(",\"dungeons\":[");
		int n = 0;
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			final List<AiDungeonPlan.Area> areas = AiDungeonPlan.areas(d.name());
			final int[] frame = frame(d.name());
			sb.append(n++ == 0 ? "" : ",").append("{\"name\":").append(AiLlm.jsonString(d.name())).append(",\"necro\":").append(d.necro()).append(",\"min\":").append(d.minLevel()).append(",\"max\":").append(d.maxLevel()).append(",\"x\":").append(d.x()).append(",\"y\":").append(d.y()).append(",\"z\":").append(d.z()).append(",\"inside\":").append(AiSignsRules.inside(d)).append(",\"seats\":").append(AiDungeonPlan.seats(areas.size()));
			if (frame != null)
			{
				sb.append(",\"frame\":[").append(frame[0]).append(',').append(frame[1]).append(',').append(frame[2]).append(',').append(frame[3]).append(']');
			}
			sb.append(",\"rooms\":[");
			for (int i = 0; i < areas.size(); i++)
			{
				final AiDungeonPlan.Area a = areas.get(i);
				sb.append(i == 0 ? "" : ",").append("{\"n\":").append(i + 1).append(",\"name\":").append(AiLlm.jsonString(a.name())).append(",\"x\":").append(a.x()).append(",\"y\":").append(a.y()).append(",\"z\":").append(a.z()).append(",\"o\":[");
				final int[] o = a.outline();
				for (int k = 0; k < o.length; k++)
				{
					sb.append(k == 0 ? "" : ",").append(o[k]);
				}
				sb.append("],\"mobs\":[");
				int m = 0;
				for (int[] npc : a.npcs())
				{
					final NpcTemplate t = NpcData.getInstance().getTemplate(npc[0]);
					if (t != null)
					{
						sb.append(m++ == 0 ? "" : ",").append("{\"id\":").append(npc[0]).append(",\"name\":").append(AiLlm.jsonString(t.getName())).append(",\"level\":").append(t.getLevel()).append(",\"aggr\":").append(t.isAggressive()).append(",\"count\":").append(npc[1]).append('}');
					}
				}
				sb.append("]}");
			}
			// ADR-1001 (owner 28.12): the lab's rooms of the dungeon with their pull points - the one a group found, or the owner's fixed one.
			sb.append("],\"lab\":[");
			int k = 0;
			for (AiDungeonLabState.Room r : AiDungeonLabState.rooms())
			{
				if (!d.name().equals(r.dungeon()))
				{
					continue;
				}
				final int[] fixed = AiDungeonLabState.camp(r.id());
				final int[] camp = fixed != null ? fixed : AiDungeonLabState.found(r.id());
				sb.append(k++ == 0 ? "" : ",").append("{\"id\":").append(AiLlm.jsonString(r.id())).append(",\"name\":").append(AiLlm.jsonString(r.name())).append(",\"x\":").append(r.x()).append(",\"y\":").append(r.y()).append(",\"z\":").append(r.z()).append(",\"fixed\":").append(fixed != null);
				if (camp != null)
				{
					sb.append(",\"camp\":[").append(camp[0]).append(',').append(camp[1]).append(',').append(camp[2]).append(']');
				}
				sb.append('}');
			}
			sb.append("]}");
		}
		return sb.append("]}").toString();
	}

	/** The floor plan of a dungeon as a PNG (drawn once, then kept), or {@code null} - no such dungeon. */
	static byte[] plan(String dungeon)
	{
		if ((dungeon == null) || (frame(dungeon) == null))
		{
			return null;
		}
		return PLANS.computeIfAbsent(dungeon, AiMapDungeons::draw);
	}

	private static byte[] draw(String dungeon)
	{
		final int[] frame = frame(dungeon);
		final int[] box = AiDungeonPlan.box(dungeon);
		final int u = unitsPerPixel(frame);
		final int w = Math.max(1, (frame[2] - frame[0]) / u);
		final int h = Math.max(1, (frame[3] - frame[1]) / u);
		final int low = box[4] - BAND;
		final int high = box[5] + BAND;
		final int hint = (box[4] + box[5]) / 2;
		final GeoEngine geo = GeoEngine.getInstance();
		final BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		for (int j = 0; j < h; j++)
		{
			final int wy = frame[1] + (j * u) + (u / 2);
			for (int i = 0; i < w; i++)
			{
				final int wx = frame[0] + (i * u) + (u / 2);
				final int gx = GeoEngine.getGeoX(wx);
				final int gy = GeoEngine.getGeoY(wy);
				int argb;
				if (!geo.hasGeoPos(gx, gy))
				{
					argb = NO_GEO;
				}
				else
				{
					final int z = geo.getNearestZ(gx, gy, hint);
					if ((z < low) || (z > high))
					{
						argb = ROCK; // No floor at the dungeon's height here: rock, or the ground far above.
					}
					else if (!geo.checkNearestNswe(gx, gy, z, Cell.NSWE_ALL))
					{
						argb = WALL; // A floor one cannot leave to every side: the foot of a wall, a pillar, a step.
					}
					else
					{
						argb = mix(FLOOR_LOW, FLOOR_HIGH, (z - low) / (double) Math.max(1, high - low));
					}
				}
				img.setRGB(i, j, argb);
			}
		}
		try (ByteArrayOutputStream out = new ByteArrayOutputStream(256 * 1024))
		{
			ImageIO.write(img, "png", out);
			return out.toByteArray();
		}
		catch (IOException e)
		{
			return new byte[0];
		}
	}

	private static int mix(int a, int b, double t)
	{
		final double s = Math.max(0, Math.min(1, t));
		final int r = (int) ((((a >> 16) & 0xFF) * (1 - s)) + (((b >> 16) & 0xFF) * s));
		final int g = (int) ((((a >> 8) & 0xFF) * (1 - s)) + (((b >> 8) & 0xFF) * s));
		final int bl = (int) (((a & 0xFF) * (1 - s)) + ((b & 0xFF) * s));
		return 0xFF000000 | (r << 16) | (g << 8) | bl;
	}
}
