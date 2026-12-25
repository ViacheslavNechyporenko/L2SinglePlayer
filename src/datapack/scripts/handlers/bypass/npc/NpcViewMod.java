/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
/*
 * L2_Bot_Build (ADR-0108): a copy of the stock file of the pinned core with the HTML rebuilt by the project's rules for the Interlude
 * client (CLAUDE.md, 4b): tables at most 2 levels deep, no empty cells, no table backgrounds, buttons in the native size of their texture.
 * Only the HTML builders differ: the commands, the choice of the drops and the rate calculations are the stock ones.
 * On a change of the core merge this file by hand; the guard is tools\npc_view_test (the SHA-256 of the stock file, the untouched blocks).
 */
package handlers.bypass.npc;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.StringTokenizer;
import java.util.concurrent.TimeUnit;

import org.l2jmobius.commons.util.StringUtil;
import org.l2jmobius.gameserver.cache.HtmCache;
import org.l2jmobius.gameserver.config.NpcConfig;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.config.custom.PremiumSystemConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.handler.IBypassHandler;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.npc.DropType;
import org.l2jmobius.gameserver.entity.actor.holders.npc.DropGroupHolder;
import org.l2jmobius.gameserver.entity.actor.holders.npc.DropHolder;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.entity.spawns.Spawn;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import org.l2jmobius.gameserver.util.HtmlUtil;

/**
 * @author NosBit, Mobius
 */
public class NpcViewMod implements IBypassHandler
{
	private static final String[] COMMANDS =
	{
		"NpcViewMod"
	};

	private static final int DROP_LIST_ITEMS_PER_PAGE = 10;

	/** Interlude limit of a whole page, characters. */
	static final int PAGE_LIMIT = 8192;
	/** What a page holds besides its list and its page buttons (the .htm itself, names, list buttons, the "Too many" line), characters. */
	static final int PAGE_RESERVE = 1400;
	/** Page buttons in one row: 5 cells of 50 in a window of 280. */
	static final int PAGES_PER_ROW = 5;

	@Override
	public boolean onCommand(String command, Player player, Creature bypassOrigin)
	{
		final StringTokenizer st = new StringTokenizer(command);
		st.nextToken();

		if (!st.hasMoreTokens())
		{
			LOGGER.warning("Bypass[NpcViewMod] used without enough parameters.");
			return false;
		}

		final String actualCommand = st.nextToken();
		switch (actualCommand.toLowerCase())
		{
			case "view":
			{
				final WorldObject target;
				if (st.hasMoreElements())
				{
					try
					{
						target = World.findObject(Integer.parseInt(st.nextToken()));
					}
					catch (NumberFormatException e)
					{
						return false;
					}
				}
				else
				{
					target = player.getTarget();
				}

				final Npc npc = target instanceof Npc ? target.asNpc() : null;
				if (npc == null)
				{
					return false;
				}

				sendNpcView(player, npc);
				break;
			}
			case "droplist":
			{
				if (st.countTokens() < 2)
				{
					LOGGER.warning("Bypass[NpcViewMod] used without enough parameters.");
					return false;
				}

				final String dropListTypeString = st.nextToken();
				try
				{
					final DropType dropListType = Enum.valueOf(DropType.class, dropListTypeString);
					final WorldObject target = World.findObject(Integer.parseInt(st.nextToken()));
					final Npc npc = target instanceof Npc ? target.asNpc() : null;
					if (npc == null)
					{
						return false;
					}

					final int page = st.hasMoreElements() ? Integer.parseInt(st.nextToken()) : 0;
					sendNpcDropList(player, npc, dropListType, page);
				}
				catch (NumberFormatException e)
				{
					return false;
				}
				catch (IllegalArgumentException e)
				{
					LOGGER.warning("Bypass[NpcViewMod] unknown drop list scope: " + dropListTypeString);
					return false;
				}
				break;
			}
			case "skills":
			{
				final WorldObject target;
				if (st.hasMoreElements())
				{
					try
					{
						target = World.findObject(Integer.parseInt(st.nextToken()));
					}
					catch (NumberFormatException e)
					{
						return false;
					}
				}
				else
				{
					target = player.getTarget();
				}

				final Npc npc = target instanceof Npc ? target.asNpc() : null;
				if (npc == null)
				{
					return false;
				}

				sendNpcSkillView(player, npc);
				break;
			}
			case "aggrolist":
			{
				final WorldObject target;
				if (st.hasMoreElements())
				{
					try
					{
						target = World.findObject(Integer.parseInt(st.nextToken()));
					}
					catch (NumberFormatException e)
					{
						return false;
					}
				}
				else
				{
					target = player.getTarget();
				}

				final Npc npc = target instanceof Npc ? target.asNpc() : null;
				if (npc == null)
				{
					return false;
				}

				sendAggroListView(player, npc);
				break;
			}
		}

		return true;
	}

	@Override
	public String[] getCommandList()
	{
		return COMMANDS;
	}

	public static void sendNpcView(Player player, Npc npc)
	{
		final NpcHtmlMessage html = new NpcHtmlMessage();
		html.setFile(player, "data/html/mods/NpcView/Info.htm");
		html.replace("%name%", npc.getName());
		html.replace("%hpGauge%", gauge((long) npc.getCurrentHp(), npc.getMaxHp()));
		html.replace("%mpGauge%", gauge((long) npc.getCurrentMp(), npc.getMaxMp()));

		final Spawn npcSpawn = npc.getSpawn();
		if ((npcSpawn == null) || (npcSpawn.getRespawnMinDelay() == 0))
		{
			html.replace("%respawn%", "None");
		}
		else
		{
			long minRespawnDelay = (long) (npcSpawn.getRespawnMinDelay() * NpcConfig.RAID_MIN_RESPAWN_MULTIPLIER);
			long maxRespawnDelay = (long) (npcSpawn.getRespawnMaxDelay() * NpcConfig.RAID_MAX_RESPAWN_MULTIPLIER);
			TimeUnit timeUnit = TimeUnit.MILLISECONDS;

			long min = Long.MAX_VALUE;
			for (TimeUnit tu : TimeUnit.values())
			{
				final long minTimeFromMillis = tu.convert(npcSpawn.getRespawnMinDelay(), TimeUnit.MILLISECONDS);
				final long maxTimeFromMillis = tu.convert(npcSpawn.getRespawnMaxDelay(), TimeUnit.MILLISECONDS);
				if ((TimeUnit.MILLISECONDS.convert(minTimeFromMillis, tu) == npcSpawn.getRespawnMinDelay()) && (TimeUnit.MILLISECONDS.convert(maxTimeFromMillis, tu) == npcSpawn.getRespawnMaxDelay()) && (min > minTimeFromMillis))
				{
					min = minTimeFromMillis;
					timeUnit = tu;
				}
			}

			minRespawnDelay = timeUnit.convert(minRespawnDelay, TimeUnit.MILLISECONDS);
			maxRespawnDelay = timeUnit.convert(maxRespawnDelay, TimeUnit.MILLISECONDS);

			final String timeUnitName = timeUnit.name().charAt(0) + timeUnit.name().toLowerCase().substring(1);
			if (npcSpawn.hasRespawnRandom())
			{
				html.replace("%respawn%", minRespawnDelay + "-" + maxRespawnDelay + " " + timeUnitName);
			}
			else
			{
				html.replace("%respawn%", minRespawnDelay + " " + timeUnitName);
			}
		}

		html.replace("%atktype%", StringUtil.capitalizeFirst(npc.getAttackType().name().toLowerCase()));
		html.replace("%atkrange%", npc.getStat().getPhysicalAttackRange());
		html.replace("%patk%", (int) npc.getPAtk(player));
		html.replace("%pdef%", (int) npc.getPDef(player));
		html.replace("%matk%", (int) npc.getMAtk(player, null));
		html.replace("%mdef%", (int) npc.getMDef(player, null));
		html.replace("%atkspd%", npc.getPAtkSpd());
		html.replace("%castspd%", npc.getMAtkSpd());
		html.replace("%critrate%", npc.getStat().getCriticalHit(player, null));
		html.replace("%evasion%", npc.getEvasionRate(player));
		html.replace("%accuracy%", npc.getStat().getAccuracy());
		html.replace("%speed%", (int) npc.getStat().getMoveSpeed());
		html.replace("%dropListButtons%", getDropListButtons(npc));
		player.sendPacket(html);
	}

	private void sendNpcSkillView(Player player, Npc npc)
	{
		final NpcHtmlMessage html = new NpcHtmlMessage();
		html.setFile(player, "data/html/mods/NpcView/Skills.htm");

		final List<String> rows = new ArrayList<>();
		npc.getSkills().values().forEach(s -> rows.add(skillRow(s.getIcon(), s.getName(), s.getId(), s.getLevel())));

		html.replace("%skills%", listBody(rows, listRoom(0), "skills"));
		html.replace("%npc_name%", npc.getName());
		html.replace("%npcId%", npc.getId());
		player.sendPacket(html);
	}

	private void sendAggroListView(Player player, Npc npc)
	{
		final NpcHtmlMessage html = new NpcHtmlMessage();
		html.setFile(player, "data/html/mods/NpcView/AggroList.htm");

		final List<String> rows = new ArrayList<>();
		if (npc.isAttackable())
		{
			npc.asAttackable().getAggroList().values().forEach(a -> rows.add(aggroRow(a.getAttacker() != null ? a.getAttacker().getName() : "NULL", a.getHate(), a.getDamage())));
		}

		html.replace("%aggrolist%", listBody(rows, listRoom(0), "attackers"));
		html.replace("%npc_name%", npc.getName());
		html.replace("%npcId%", npc.getId());
		html.replace("%objid%", npc.getObjectId());
		player.sendPacket(html);
	}

	private static String getDropListButtons(Npc npc)
	{
		final List<DropGroupHolder> dropListGroups = npc.getTemplate().getDropGroups();
		final List<DropHolder> dropListDeath = npc.getTemplate().getDropList();
		final List<DropHolder> dropListSpoil = npc.getTemplate().getSpoilList();
		return listButtons(npc.getObjectId(), (dropListGroups != null) || (dropListDeath != null), dropListSpoil != null);
	}

	private void sendNpcDropList(Player player, Npc npc, DropType dropType, int pageValue)
	{
		// L2_Bot_Build (ADR-0108): the GM's window has the buttons Drop and Spoil on every NPC. With nothing to spoil the stock threw here (a
		// list made of null), with nothing to drop it showed no window at all - both get the page with an empty list.
		if (dropType == DropType.SPOIL ? npc.getTemplate().getSpoilList() == null : (npc.getTemplate().getDropList() == null) && (npc.getTemplate().getDropGroups() == null))
		{
			sendEmptyDropList(player, npc);
			return;
		}

		List<DropHolder> dropList = null;
		if (dropType == DropType.SPOIL)
		{
			dropList = new ArrayList<>(npc.getTemplate().getSpoilList());
		}
		else
		{
			final List<DropHolder> drops = npc.getTemplate().getDropList();
			if (drops != null)
			{
				dropList = new ArrayList<>(drops);
			}

			final List<DropGroupHolder> dropGroups = npc.getTemplate().getDropGroups();
			if (dropGroups != null)
			{
				if (dropList == null)
				{
					dropList = new ArrayList<>();
				}

				for (DropGroupHolder dropGroup : dropGroups)
				{
					final double chance = dropGroup.getChance() / 100;
					for (DropHolder dropHolder : dropGroup.getDropList())
					{
						dropList.add(new DropHolder(dropHolder.getDropType(), dropHolder.getItemId(), dropHolder.getMin(), dropHolder.getMax(), dropHolder.getChance() * chance));
					}
				}
			}
		}

		if (dropList == null)
		{
			return;
		}

		Collections.sort(dropList, (d1, d2) -> Integer.valueOf(d1.getItemId()).compareTo(Integer.valueOf(d2.getItemId())));

		int pages = dropList.size() / DROP_LIST_ITEMS_PER_PAGE;
		if ((DROP_LIST_ITEMS_PER_PAGE * pages) < dropList.size())
		{
			pages++;
		}

		final String pageButtons = pageButtons(String.valueOf(dropType), npc.getObjectId(), pages);

		int page = pageValue;
		if (page >= pages)
		{
			page = pages - 1;
		}

		final int start = page > 0 ? page * DROP_LIST_ITEMS_PER_PAGE : 0;
		int end = (page * DROP_LIST_ITEMS_PER_PAGE) + DROP_LIST_ITEMS_PER_PAGE;
		if (end > dropList.size())
		{
			end = dropList.size();
		}

		final double dropAmountAdenaEffectBonus = player.getStat().getBonusDropAdenaMultiplier();
		final double dropAmountEffectBonus = player.getStat().getBonusDropAmountMultiplier();
		final double dropRateEffectBonus = player.getStat().getBonusDropRateMultiplier();
		final double spoilRateEffectBonus = player.getStat().getBonusSpoilRateMultiplier();
		final List<String> rows = new ArrayList<>();
		for (int i = start; i < end; i++)
		{
			final DropHolder dropItem = dropList.get(i);
			final ItemTemplate item = ItemData.getInstance().getTemplate(dropItem.getItemId());

			// real time server rate calculations
			double rateChance = 1;
			double rateAmount = 1;
			if (dropType == DropType.SPOIL)
			{
				rateChance = RatesConfig.RATE_SPOIL_DROP_CHANCE_MULTIPLIER;
				rateAmount = RatesConfig.RATE_SPOIL_DROP_AMOUNT_MULTIPLIER;

				// also check premium rates if available
				if (PremiumSystemConfig.PREMIUM_SYSTEM_ENABLED && player.hasPremiumStatus())
				{
					rateChance *= PremiumSystemConfig.PREMIUM_RATE_SPOIL_CHANCE;
					rateAmount *= PremiumSystemConfig.PREMIUM_RATE_SPOIL_AMOUNT;
				}

				// bonus spoil rate effect
				rateChance *= spoilRateEffectBonus;
			}
			else
			{
				if (RatesConfig.RATE_DROP_CHANCE_BY_ID.get(dropItem.getItemId()) != null)
				{
					rateChance *= RatesConfig.RATE_DROP_CHANCE_BY_ID.get(dropItem.getItemId());
					if ((dropItem.getItemId() == Inventory.ADENA_ID) && (rateChance > 100))
					{
						rateChance = 100;
					}
				}
				else if (item.hasExImmediateEffect())
				{
					rateChance *= RatesConfig.RATE_HERB_DROP_CHANCE_MULTIPLIER;
				}
				else if (npc.isRaid())
				{
					rateChance *= RatesConfig.RATE_RAID_DROP_CHANCE_MULTIPLIER;
				}
				else
				{
					rateChance *= RatesConfig.RATE_DEATH_DROP_CHANCE_MULTIPLIER;
				}

				if (RatesConfig.RATE_DROP_AMOUNT_BY_ID.get(dropItem.getItemId()) != null)
				{
					rateAmount *= RatesConfig.RATE_DROP_AMOUNT_BY_ID.get(dropItem.getItemId());
				}
				else if (item.hasExImmediateEffect())
				{
					rateAmount *= RatesConfig.RATE_HERB_DROP_AMOUNT_MULTIPLIER;
				}
				else if (npc.isRaid())
				{
					rateAmount *= RatesConfig.RATE_RAID_DROP_AMOUNT_MULTIPLIER;
				}
				else
				{
					rateAmount *= RatesConfig.RATE_DEATH_DROP_AMOUNT_MULTIPLIER;
				}

				// also check premium rates if available
				if (PremiumSystemConfig.PREMIUM_SYSTEM_ENABLED && player.hasPremiumStatus())
				{
					if (PremiumSystemConfig.PREMIUM_RATE_DROP_CHANCE_BY_ID.get(dropItem.getItemId()) != null)
					{
						rateChance *= PremiumSystemConfig.PREMIUM_RATE_DROP_CHANCE_BY_ID.get(dropItem.getItemId());
					}
					else if (item.hasExImmediateEffect())
					{
						// TODO: Premium herb chance? :)
					}
					else if (npc.isRaid())
					{
						// TODO: Premium raid chance? :)
					}
					else
					{
						rateChance *= PremiumSystemConfig.PREMIUM_RATE_DROP_CHANCE;
					}

					if (PremiumSystemConfig.PREMIUM_RATE_DROP_AMOUNT_BY_ID.get(dropItem.getItemId()) != null)
					{
						rateAmount *= PremiumSystemConfig.PREMIUM_RATE_DROP_AMOUNT_BY_ID.get(dropItem.getItemId());
					}
					else if (item.hasExImmediateEffect())
					{
						// TODO: Premium herb amount? :)
					}
					else if (npc.isRaid())
					{
						// TODO: Premium raid amount? :)
					}
					else
					{
						rateAmount *= PremiumSystemConfig.PREMIUM_RATE_DROP_AMOUNT;
					}
				}

				// bonus drop amount effect
				rateAmount *= dropAmountEffectBonus;
				if (item.getId() == Inventory.ADENA_ID)
				{
					rateAmount *= dropAmountAdenaEffectBonus;
				}

				// bonus drop rate effect
				rateChance *= dropRateEffectBonus;
			}

			// Do not display zero chance drops.
			if (rateChance == 0d)
			{
				continue;
			}

			final long min = (long) (dropItem.getMin() * rateAmount);
			final long max = (long) (dropItem.getMax() * rateAmount);
			rows.add(itemRow(item.getIcon(), item.getName(), amount(min, max), chance(Math.min(dropItem.getChance() * rateChance, 100))));
		}

		String html = HtmCache.getInstance().getHtm(player, "data/html/mods/NpcView/DropList.htm");
		if (html == null)
		{
			LOGGER.warning(NpcViewMod.class.getSimpleName() + ": The html file data/html/mods/NpcView/DropList.htm could not be found.");
			return;
		}

		html = html.replace("%name%", npc.getName());
		html = html.replace("%dropListButtons%", getDropListButtons(npc));
		html = html.replace("%pages%", pageButtons);
		html = html.replace("%items%", listBody(rows, listRoom(pageButtons.length()), "drops"));
		HtmlUtil.sendHtml(player, html);
	}

	/** L2_Bot_Build (ADR-0108): the page of the list for an NPC that has nothing of the kind asked for. */
	private static void sendEmptyDropList(Player player, Npc npc)
	{
		String html = HtmCache.getInstance().getHtm(player, "data/html/mods/NpcView/DropList.htm");
		if (html == null)
		{
			LOGGER.warning(NpcViewMod.class.getSimpleName() + ": The html file data/html/mods/NpcView/DropList.htm could not be found.");
			return;
		}

		html = html.replace("%name%", npc.getName());
		html = html.replace("%dropListButtons%", getDropListButtons(npc));
		html = html.replace("%pages%", "");
		html = html.replace("%items%", listBody(new ArrayList<>(), listRoom(0), "drops"));
		HtmlUtil.sendHtml(player, html);
	}

	// The HTML builders: plain values in, a piece of the page out (tools\npc_view_test checks each of them without the game).

	/** The size and the texture of a button by its label: the client draws a texture in its own size and never stretches it. */
	static String face(String label)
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

	static String button(String label, String bypass)
	{
		return "<button value=\"" + label + "\" action=\"bypass NpcViewMod " + bypass + "\"" + face(label) + ">";
	}

	/** A text for a table cell: never empty (an empty cell crashes the client), never a tag. */
	static String text(String value)
	{
		return (value == null) || value.isBlank() ? "&nbsp;" : value.replace("<", "&lt;").replace(">", "&gt;");
	}

	static String icon(String name)
	{
		return "<img src=\"" + ((name == null) || name.isBlank() ? "icon.NOIMAGE" : name) + "\" width=32 height=32>";
	}

	static String line()
	{
		return "<img src=\"L2UI.SquareGray\" width=280 height=1>";
	}

	/** HP or MP as numbers. */
	static String gauge(long current, long max)
	{
		return current + " / " + max;
	}

	static String amount(long min, long max)
	{
		final DecimalFormat format = new DecimalFormat("#,###", DecimalFormatSymbols.getInstance(Locale.US));
		return min == max ? format.format(min) : format.format(min) + " - " + format.format(max);
	}

	static String chance(double percent)
	{
		return new DecimalFormat("0.00##", DecimalFormatSymbols.getInstance(Locale.US)).format(percent) + "%";
	}

	/** "Show Drop" and "Show Spoil", only those the NPC has. */
	static String listButtons(int objectId, boolean drop, boolean spoil)
	{
		if (!drop && !spoil)
		{
			return "";
		}

		final int width = drop && spoil ? 140 : 280;
		final StringBuilder sb = new StringBuilder();
		sb.append("<table width=280 cellpadding=0 cellspacing=0><tr>");
		if (drop)
		{
			sb.append("<td width=").append(width).append(" align=center>").append(button("Show Drop", "dropList DROP " + objectId)).append("</td>");
		}

		if (spoil)
		{
			sb.append("<td width=").append(width).append(" align=center>").append(button("Show Spoil", "dropList SPOIL " + objectId)).append("</td>");
		}

		sb.append("</tr></table>");
		return sb.toString();
	}

	/** The page buttons of a list, nothing for a single page. */
	static String pageButtons(String type, int objectId, int pages)
	{
		if (pages <= 1)
		{
			return "";
		}

		final int cells = ((pages + PAGES_PER_ROW) - 1) / PAGES_PER_ROW * PAGES_PER_ROW;
		final StringBuilder sb = new StringBuilder();
		sb.append("<table width=250 cellpadding=0 cellspacing=0>");
		for (int i = 0; i < cells; i++)
		{
			if ((i % PAGES_PER_ROW) == 0)
			{
				sb.append("<tr>");
			}

			sb.append("<td width=50>").append(i < pages ? button(String.valueOf(i + 1), "dropList " + type + " " + objectId + " " + i) : "&nbsp;").append("</td>");
			if ((i % PAGES_PER_ROW) == (PAGES_PER_ROW - 1))
			{
				sb.append("</tr>");
			}
		}

		sb.append("</table>");
		return sb.toString();
	}

	/** One item of the drop or spoil list: icon, name, amount and chance. */
	static String itemRow(String icon, String name, String amount, String chance)
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("<table width=280 cellpadding=0 cellspacing=0><tr>");
		sb.append("<td width=36 height=36>").append(icon(icon)).append("</td>");
		sb.append("<td width=114><font color=\"CD9000\">").append(text(name)).append("</font></td>");
		sb.append("<td width=130><font color=\"LEVEL\">Amount:</font> ").append(amount);
		sb.append("<br1><font color=\"LEVEL\">Chance:</font> ").append(chance).append("</td>");
		sb.append("</tr></table>").append(line());
		return sb.toString();
	}

	/** One skill of the NPC, under the head of Skills.htm. */
	static String skillRow(String icon, String name, int id, int level)
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("<table width=280 cellpadding=0 cellspacing=0><tr>");
		sb.append("<td width=36 height=36>").append(icon(icon)).append("</td>");
		sb.append("<td width=144><font color=\"LEVEL\">").append(text(name)).append("</font></td>");
		sb.append("<td width=55 align=center>").append(id).append("</td>");
		sb.append("<td width=45 align=center>").append(level).append("</td>");
		sb.append("</tr></table>").append(line());
		return sb.toString();
	}

	/** One attacker of the NPC, under the head of AggroList.htm. */
	static String aggroRow(String name, long hate, long damage)
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("<table width=280 cellpadding=0 cellspacing=0><tr>");
		sb.append("<td width=130>").append(text(name)).append("</td>");
		sb.append("<td width=75 align=center>").append(hate).append("</td>");
		sb.append("<td width=75 align=center>").append(damage).append("</td>");
		sb.append("</tr></table>").append(line());
		return sb.toString();
	}

	/** The characters left for the rows of a list on a page with that many characters of page buttons. */
	static int listRoom(int pageButtonsLength)
	{
		return PAGE_LIMIT - PAGE_RESERVE - pageButtonsLength;
	}

	/** The rows one after another; only whole rows, up to the room left on the page. */
	static String listBody(List<String> rows, int room, String what)
	{
		if (rows.isEmpty())
		{
			return "<br><center>No " + what + " to show.</center>";
		}

		final StringBuilder sb = new StringBuilder();
		for (String row : rows)
		{
			if ((sb.length() + row.length()) >= room)
			{
				sb.append("<br><center>Too many ").append(what).append("! Could not display them all!</center>");
				break;
			}

			sb.append(row);
		}

		return sb.toString();
	}
}
