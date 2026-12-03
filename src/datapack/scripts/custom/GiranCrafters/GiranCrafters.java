/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Crafters on the Giran square (NPC 50110-50121, data: data/aibots/kb/crafting.json generated from Recipes.xml by
 * kb/tools/gen_economy.py). They perform any datapack recipe for a fee: the customer brings ALL ingredients exactly as in
 * Recipes.xml (B/A/S gear recipes list the recipe item itself, so the recipe is needed and used up), the success rate is
 * the recipe's rate, on failure the materials are lost (like dwarven crafting). The Supply Crafter also crystallizes items.
 * The craft itself is AiSocial.craft - the same code the AI bots use.
 */
package custom.GiranCrafters;

import java.util.List;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.aibots.AiData;
import org.l2jmobius.gameserver.aibots.AiSocial;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.mechanics.script.Script;
import org.l2jmobius.gameserver.network.serverpackets.PlaySound;

public class GiranCrafters extends Script
{
	private static final Logger LOGGER = Logger.getLogger(GiranCrafters.class.getName());

	/** Centre of the Giran square (between the Dusk priestess and the Dawn priest). */
	private static final int SQUARE_X = 82480;
	private static final int SQUARE_Y = 148600;
	private static final int SQUARE_Z = -3470;
	private static final int SUPPLY_CRAFTER = 50111;
	private static final int PER_PAGE = 14;

	private GiranCrafters()
	{
		final List<AiData.Crafter> crafters = AiData.getCrafters();
		if (crafters.isEmpty())
		{
			LOGGER.warning(getClass().getSimpleName() + ": data/aibots/kb/crafting.json not loaded - no crafters (run setup\\10).");
			return;
		}
		for (AiData.Crafter c : crafters)
		{
			addStartNpc(c.npcId());
			addTalkId(c.npcId());
			addFirstTalkId(c.npcId());
		}
		spawnCrafters(crafters);
	}

	/** Ring around the square centre, each NPC facing the centre; spots are checked against geodata. */
	private void spawnCrafters(List<AiData.Crafter> crafters)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		int spawned = 0;
		final int n = crafters.size();
		for (int i = 0; i < n; i++)
		{
			int[] spot = null;
			SEARCH: for (int radius : new int[]
			{
				420,
				360,
				480,
				300,
				540
			})
			{
				for (int shift : new int[]
				{
					0,
					8,
					-8,
					15,
					-15
				})
				{
					final double a = Math.toRadians(((360.0 * i) / n) + shift);
					final int x = SQUARE_X + (int) Math.round(Math.cos(a) * radius);
					final int y = SQUARE_Y + (int) Math.round(Math.sin(a) * radius);
					final int z = geo.hasGeo(x, y) ? geo.getHeight(x, y, SQUARE_Z) : SQUARE_Z;
					if ((Math.abs(z - SQUARE_Z) <= 60) && (!geo.hasGeo(x, y) || geo.canMoveToTarget(SQUARE_X, SQUARE_Y, SQUARE_Z, x, y, z, 0)))
					{
						spot = new int[]
						{
							x,
							y,
							z,
							(int) ((((Math.atan2(SQUARE_Y - y, SQUARE_X - x) * 65536) / (2 * Math.PI)) + 65536) % 65536)
						};
						break SEARCH;
					}
				}
			}
			if (spot == null)
			{
				LOGGER.warning(getClass().getSimpleName() + ": no free spot on the Giran square for " + crafters.get(i).title());
				continue;
			}
			addSpawn(crafters.get(i).npcId(), spot[0], spot[1], spot[2], spot[3], false, 0);
			spawned++;
		}
		LOGGER.info(getClass().getSimpleName() + ": spawned " + spawned + " crafters on the Giran square.");
	}

	@Override
	public String onFirstTalk(Npc npc, Player player)
	{
		return mainPage(npc);
	}

	@Override
	public String onEvent(String event, Npc npc, Player player)
	{
		if ((npc == null) || (player == null))
		{
			return null;
		}
		final AiData.Crafter crafter = AiData.getCrafter(npc.getId());
		if (crafter == null)
		{
			return null;
		}
		final String[] args = event.trim().split(" ");
		try
		{
			switch (args[0])
			{
				case "page":
				{
					return listPage(crafter, Integer.parseInt(args[1]), args.length > 2 ? Integer.parseInt(args[2]) : 0);
				}
				case "item":
				{
					return itemPage(crafter, player, Integer.parseInt(args[1]), null);
				}
				case "craft":
				{
					final int id = Integer.parseInt(args[1]);
					if (!owns(crafter, id))
					{
						return mainPage(npc);
					}
					final AiSocial.CraftResult result = AiSocial.craft(player, AiData.getRecipe(id), npc);
					if (result.success())
					{
						player.sendPacket(new PlaySound("ItemSound.quest_itemget"));
					}
					player.sendMessage(result.message());
					return itemPage(crafter, player, id, result.message());
				}
				case "cryst":
				{
					return crystallizePage(npc, player, null);
				}
				case "crystdo":
				{
					if (npc.getId() != SUPPLY_CRAFTER)
					{
						return mainPage(npc);
					}
					final AiSocial.CraftResult result = AiSocial.crystallize(player, Integer.parseInt(args[1]), npc);
					player.sendMessage(result.message());
					return crystallizePage(npc, player, result.message());
				}
				default:
				{
					return mainPage(npc);
				}
			}
		}
		catch (RuntimeException e)
		{
			return mainPage(npc);
		}
	}

	private static boolean owns(AiData.Crafter crafter, int recipeId)
	{
		for (List<Integer> page : crafter.pages())
		{
			if (page.contains(recipeId))
			{
				return true;
			}
		}
		return false;
	}

	private static String mainPage(Npc npc)
	{
		final AiData.Crafter c = AiData.getCrafter(npc.getId());
		if (c == null)
		{
			return null;
		}
		final StringBuilder sb = new StringBuilder();
		sb.append("Bring me <font color=\"LEVEL\">all materials</font> of a recipe and pay the fee - I craft it for you.<br1>");
		sb.append("The chance is the recipe's own; on failure the materials are lost.<br1>");
		if (!c.category().equals("res") && !c.category().equals("cons") && (c.category().endsWith("B") || c.category().endsWith("A") || c.category().endsWith("S")))
		{
			sb.append("<font color=\"FF9966\">B, A and S recipes need the recipe itself - it is used up.</font><br1>");
		}
		sb.append("<br>");
		for (int i = 0; i < c.pageTitles().size(); i++)
		{
			final String pageLabel = c.pageTitles().get(i) + " (" + c.pages().get(i).size() + ")";
			sb.append("<button value=\"").append(pageLabel).append("\" action=\"bypass -h Script GiranCrafters page ").append(i).append("\"").append(face(pageLabel)).append("><br1>");
		}
		if (c.npcId() == SUPPLY_CRAFTER)
		{
			sb.append("<br><button value=\"Crystallize my items\" action=\"bypass -h Script GiranCrafters cryst\"").append(face("Crystallize my items")).append("><br1>");
			sb.append("<font color=\"808080\">Graded shots: Soul/Spirit Ore (grocers) + crystals (crystallize D+ gear here).</font>");
		}
		return page(c, sb.toString());
	}

	private static String listPage(AiData.Crafter c, int pageIndex, int offset)
	{
		final List<Integer> ids = c.pages().get(pageIndex);
		final StringBuilder sb = new StringBuilder();
		sb.append("<font color=\"LEVEL\">").append(c.pageTitles().get(pageIndex)).append("</font><br>");
		final int end = Math.min(ids.size(), offset + PER_PAGE);
		for (int i = offset; i < end; i++)
		{
			final AiData.Recipe r = AiData.getRecipe(ids.get(i));
			if (r == null)
			{
				continue;
			}
			sb.append("<a action=\"bypass -h Script GiranCrafters item ").append(r.id()).append("\">").append(r.name()).append(r.count() > 1 ? " x" + r.count() : "").append("</a>");
			sb.append(" <font color=\"808080\">").append(r.rate()).append("%, ").append(adena(r.fee())).append("</font><br1>");
		}
		sb.append("<br>");
		if (offset > 0)
		{
			sb.append("<a action=\"bypass -h Script GiranCrafters page ").append(pageIndex).append(' ').append(Math.max(0, offset - PER_PAGE)).append("\">&lt;&lt; Prev</a> ");
		}
		if (end < ids.size())
		{
			sb.append("<a action=\"bypass -h Script GiranCrafters page ").append(pageIndex).append(' ').append(end).append("\">Next &gt;&gt;</a> ");
		}
		sb.append("<br><a action=\"bypass -h Script GiranCrafters main\">Back</a>");
		return page(c, sb.toString());
	}

	private static String itemPage(AiData.Crafter c, Player player, int recipeId, String message)
	{
		final AiData.Recipe r = AiData.getRecipe(recipeId);
		if ((r == null) || !owns(c, recipeId))
		{
			return null;
		}
		final StringBuilder sb = new StringBuilder();
		if (message != null)
		{
			sb.append("<font color=\"00FF00\">").append(message).append("</font><br><br>");
		}
		sb.append("<font color=\"LEVEL\">").append(r.name()).append(r.count() > 1 ? " x" + r.count() : "").append("</font><br1>");
		sb.append("Success chance: ").append(r.rate()).append("%<br1>Fee: ").append(adena(r.fee())).append(" adena<br><br>Materials (have / need):<br1>");
		boolean ok = true;
		for (int i = 0; i < r.ingredients().length; i++)
		{
			final int need = r.ingredients()[i][1];
			final int have = player.getInventory().getInventoryItemCount(r.ingredients()[i][0], -1, false);
			ok &= have >= need;
			sb.append("<font color=\"").append(have >= need ? "00FF00" : "FF6666").append("\">").append(r.ingredientNames().get(i)).append(": ").append(have).append(" / ").append(need).append("</font><br1>");
		}
		ok &= player.getAdena() >= r.fee();
		sb.append("<br>");
		if (ok)
		{
			sb.append("<button value=\"Craft\" action=\"bypass -h Script GiranCrafters craft ").append(r.id()).append("\"").append(face("Craft")).append("><br>");
		}
		else
		{
			sb.append("<font color=\"FF6666\">Not enough materials or adena.</font><br>");
		}
		sb.append("<a action=\"bypass -h Script GiranCrafters main\">Back</a>");
		return page(c, sb.toString());
	}

	private static String crystallizePage(Npc npc, Player player, String message)
	{
		final AiData.Crafter c = AiData.getCrafter(npc.getId());
		if ((c == null) || (npc.getId() != SUPPLY_CRAFTER))
		{
			return null;
		}
		final StringBuilder sb = new StringBuilder();
		if (message != null)
		{
			sb.append("<font color=\"00FF00\">").append(message).append("</font><br><br>");
		}
		sb.append("Crystallize (D grade and higher, not equipped). The item is destroyed.<br><br>");
		int shown = 0;
		for (Item item : player.getInventory().getItems())
		{
			if (!AiSocial.canCrystallize(item))
			{
				continue;
			}
			sb.append("<a action=\"bypass -h Script GiranCrafters crystdo ").append(item.getObjectId()).append("\">").append(item.getTemplate().getName()).append(item.getEnchantLevel() > 0 ? " +" + item.getEnchantLevel() : "").append("</a>");
			sb.append(" <font color=\"808080\">").append(item.getCrystalCount()).append(" crystals, fee ").append(adena(AiSocial.crystallizeFee(item))).append("</font><br1>");
			if (++shown >= 18)
			{
				break;
			}
		}
		if (shown == 0)
		{
			sb.append("You have nothing to crystallize.<br>");
		}
		sb.append("<br><a action=\"bypass -h Script GiranCrafters main\">Back</a>");
		return page(c, sb.toString());
	}

	/**
	 * Core 30.11b: a button in the size its texture is drawn in (the client never stretches it) - by the length of the label.
	 * The sizes are measured in the client's L2UI_CH3.utx; the same rule as AiPanel.face of the bot module.
	 */
	private static String face(String label)
	{
		final int letters = label == null ? 0 : label.trim().length();
		if (letters <= 3)
		{
			return " width=49 height=23 back=\"L2UI_ch3.smallbutton1_over\" fore=\"L2UI_ch3.smallbutton1\"";
		}
		if (letters <= 10)
		{
			return " width=66 height=21 back=\"L2UI_ch3.smallbutton2_over\" fore=\"L2UI_ch3.smallbutton2\"";
		}
		if (letters <= 15)
		{
			return " width=96 height=23 back=\"L2UI_ch3.bigbutton_over\" fore=\"L2UI_ch3.bigbutton\"";
		}
		return " width=136 height=23 back=\"L2UI_ch3.bigbutton3_over\" fore=\"L2UI_ch3.bigbutton3\"";
	}

	private static String adena(int value)
	{
		return String.format("%,d", value);
	}

	private static String page(AiData.Crafter c, String body)
	{
		return "<html><title>" + c.title() + "</title><body><center><font color=\"LEVEL\">" + c.name() + " - " + c.title() + "</font></center><br>" + body + "</body></html>";
	}

	public static void main(String[] args)
	{
		new GiranCrafters();
	}
}
