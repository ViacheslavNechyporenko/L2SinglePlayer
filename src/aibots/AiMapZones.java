/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * 11.12 (owner quiz 11.12b): world data for the route map editor - the named areas of the world and the town peace zones.
 * Part of the bot body: reads the live ZoneManager.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.zone.form.ZoneNPoly;
import org.l2jmobius.gameserver.entity.zone.type.PeaceZone;
import org.l2jmobius.gameserver.managers.ZoneManager;

/**
 * Map zones (11.12, owner quiz 11.12b): the data of two map layers, nothing else - no query parsing, no routing (those stay in {@link AiMap}).
 * <ul>
 * <li>{@link #regions()} - the named areas of the world (the names the client shows on entering them), {@code kb\zone_names.json} as it is.</li>
 * <li>{@link #peace()} - the town peace zone polygons from the live ZoneManager.</li>
 * </ul>
 * Both are built once and kept: the kb file does not change while the server runs, and the zones are static after the server start.
 */
final class AiMapZones
{
	private static final Logger LOGGER = Logger.getLogger(AiMapZones.class.getName());
	/** What the region layer gets without the kb file: the same shape, empty. */
	private static final String NO_REGIONS = "{\"_meta\":{},\"territories\":[],\"regions\":[],\"towns\":[]}";

	private static volatile String _regions;
	private static volatile String _peace;

	private AiMapZones()
	{
	}

	/**
	 * The named areas of the world: {@code kb\zone_names.json} (written by kb\tools\kb_zone_names.py from the client's zonename-e.dat), read once.
	 * Without the file the layer is empty and one warning is written.
	 * @return the file's JSON as it is, or an empty document of the same shape
	 */
	static String regions()
	{
		String json = _regions;
		if (json != null)
		{
			return json;
		}
		synchronized (AiMapZones.class)
		{
			if (_regions == null)
			{
				try
				{
					_regions = Files.readString(AiData.KB_DIR.resolve("zone_names.json"), StandardCharsets.UTF_8);
				}
				catch (Exception e)
				{
					LOGGER.warning("AiMapZones: kb/zone_names.json missing - the region layer is empty (run kb\\tools\\kb_zone_names.py).");
					_regions = NO_REGIONS;
				}
			}
			json = _regions;
		}
		return json;
	}

	/**
	 * The town peace zones: {@code [{"name":..., "z":[lowZ, highZ], "pts":[[x, y], ...]}, ...]} - every PeaceZone with a polygon form
	 * (ZoneNPoly); other forms are left out. Built once.
	 * @return the JSON array
	 */
	static String peace()
	{
		String json = _peace;
		if (json != null)
		{
			return json;
		}
		synchronized (AiMapZones.class)
		{
			if (_peace == null)
			{
				final StringBuilder sb = new StringBuilder("[");
				boolean first = true;
				for (PeaceZone zone : ZoneManager.getInstance().getAllZones(PeaceZone.class))
				{
					if (!(zone.getZone() instanceof ZoneNPoly poly))
					{
						continue;
					}
					final int[] xs = poly.getX();
					final int[] ys = poly.getY();
					final String name = zone.getName() == null ? "peace zone " + zone.getId() : zone.getName();
					sb.append(first ? "" : ",").append("{\"name\":").append(AiLlm.jsonString(name)).append(",\"z\":[").append(poly.getLowZ()).append(',').append(poly.getHighZ()).append("],\"pts\":[");
					for (int i = 0; i < Math.min(xs.length, ys.length); i++)
					{
						sb.append(i > 0 ? "," : "").append('[').append(xs[i]).append(',').append(ys[i]).append(']');
					}
					sb.append("]}");
					first = false;
				}
				_peace = sb.append(']').toString();
			}
			json = _peace;
		}
		return json;
	}
}
