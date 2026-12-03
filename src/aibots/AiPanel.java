/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * In-game GM window for the bots (Core 06.11b, user): the list with teleports and places, and for each bot - inventory (wear,
 * take off, add, delete), quests and steps, buffs and debuffs, AI skills (run, forget, record a new one with the model).
 * 06.11 (user: "small, crooked, buttons without text, a yes/no popup after every click; I expected a big window with buttons like the
 * admin panel"): the window is the Community Board (the big Alt+B window), every label is English (the NA client has no Cyrillic
 * glyphs - the bots' own Russian texts are shown transliterated, as in chat), buttons are the admin panel's.
 * Core 07.11f (user: "the Alt+B panel is too small, a lot of it is outside the window; the bot inventory crashes the game"): every
 * page is laid out for the board's real width - 620 px for the client's own board (633 px HTML area), 950 px for the big board of
 * setup\13_board_window (987 px) - life.ini PanelWidth and the Narrow / Wide button; tables nest two levels at most, no cell is empty
 * (the Interlude client crashed in NCHtmlTable::Align on the empty 3rd-level slot table of the inventory) and a too long page is cut
 * after a whole row with its tables closed.
 * Part of the bot body: it calls the core (Community Board HTML, inventory, effects, quest states) - for GMs only (//aibot panel).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.handler.CommunityBoardHandler;
import org.l2jmobius.gameserver.handler.IParseBoardHandler;
import org.l2jmobius.gameserver.mechanics.script.Quest;
import org.l2jmobius.gameserver.mechanics.script.QuestState;
import org.l2jmobius.gameserver.mechanics.skill.BuffInfo;
import org.l2jmobius.gameserver.mechanics.skill.enums.SkillFinishType;
import org.l2jmobius.gameserver.network.serverpackets.ShowBoard;
import org.l2jmobius.gameserver.util.HtmlUtil;

/**
 * {@code //aibot panel} - the Community Board (the big Alt+B window) with tabs; every button / link is
 * {@code bypass admin_aibot panel <tab> <bot> [args]} (GM access only, as every admin command; {@code admin_aibot} is listed in
 * AdminCommands.xml without confirmDlg, so no "Are you sure" popup - setup\10_server_rules step 9).
 * <ul>
 * <li><b>Bots</b>: name, level, class, HP, where, what it does; [Info] [Go to] [Summon].</li>
 * <li><b>Bot</b>: the card - state, quest step, help it waits for, meeting, group, buffs, PvP, the way it walks; [Go to] [Summon]
 * (to the GM, the hunting home stays) [Come] [Stop] [Own business].</li>
 * <li><b>Inventory</b>: worn items on a paper doll and the bag as a grid of item icons, like the client's Alt+V; a click wears / takes
 * off / uses, shows info or deletes (the mode bar); "add": item id or exact name and count. After a GM change the bot does not change
 * its gear by itself for 30 minutes.</li>
 * <li><b>Quests</b>: quest states (cond), the quest the engine works on, the help it needs.</li>
 * <li><b>Effects</b>: buffs and debuffs with the time left; [Remove].</li>
 * <li><b>AI skills</b>: learned skills (all bots know them) - [Run] (the GM leads), [Forget]; the running one [Stop]; "New AI skill":
 * the GM's words go to the model, which writes a program of player actions (AiBehavior).</li>
 * <li><b>Groups / deals / meetings</b>: the LFG board, the parties the bots made, buff deals, bot meetings (AiMeet).</li>
 * </ul>
 * The Community Board takes up to 3 x 4090 characters; a longer page is cut after a whole row ({@value #MAX_HTML}).
 * <p>
 * HTML rules of the Interlude client (Core 07.11f, the inventory crash): at most two levels of nested tables, no empty
 * {@code <td></td>} and no table without a row ({@code &nbsp;} instead), icon buttons as in the datapack's own board pages
 * ({@code value=" "}, the icon in its own cell, the text in the row below). {@code harness/panel/PanelHtmlTest} checks them.
 */
final class AiPanel
{
	private static final int BOTS_PER_PAGE = 15;
	private static final int MAX_HTML = 12000;
	/** Core 07.11f: the panel width for the client's own board (HTML area 633 px, minus the scroll bar). */
	static final int NARROW = 620;
	/** Core 07.11f: the panel width for the big board of setup\13_board_window (HTML area 987 px, minus the scroll bar). */
	static final int WIDE = 950;
	/** Wider than this - the wide layout (more columns, the class column, one more bag column...). */
	private static final int WIDE_FROM = 700;
	/**
	 * Core 30.11b (user 30.11, screenshots of the GM shop and the panel): the client draws a button's texture in its own size and never
	 * stretches it - a button declared wider keeps its 66 px frame, the label runs out of it and the next tile shows at the right
	 * edge. The drawn sizes are measured in client\\systextures\\L2UI_CH3.utx (alpha of mip 0): smallbutton1 49 x 23, smallbutton2
	 * 66 x 21, bigbutton 96 x 23, bigbutton3 136 x 23. The texture is picked by the length of the label (about 5.6 px a letter) and
	 * the button is declared in the texture's own size.
	 * @return the width, height, back and fore attributes of the button
	 */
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

	/** Core 30.11b: a 1 px line across the page - what splits the blocks now that no table has a bgcolor (as on the Market). */
	static void line(StringBuilder sb, int w)
	{
		sb.append("<img src=\"L2UI.SquareGray\" width=").append(w).append(" height=1>");
	}

	/** Core 07.11f: an empty paper doll slot - a dark square of the client's own HTML textures (l2ui.HTML.SquareGray, 8x8, alpha 204). */
	private static final String EMPTY_SLOT = "<img src=\"L2UI.SquareGray\" width=32 height=32>";
	private static final String[] SLOT_NAMES =
	{
		"Underwear",
		"Earring L",
		"Earring R",
		"Necklace",
		"Ring L",
		"Ring R",
		"Helmet",
		"Weapon",
		"Shield",
		"Gloves",
		"Chest",
		"Legs",
		"Boots",
		"Cloak",
		"Face",
		"Hair",
		"Hair 2"
	};
	/** The paper doll laid out like the client's Alt+V: 5 rows of 3 slots. */
	private static final int[][] DOLL =
	{
		{
			Inventory.PAPERDOLL_REAR,
			Inventory.PAPERDOLL_NECK,
			Inventory.PAPERDOLL_LEAR
		},
		{
			Inventory.PAPERDOLL_RFINGER,
			Inventory.PAPERDOLL_HEAD,
			Inventory.PAPERDOLL_LFINGER
		},
		{
			Inventory.PAPERDOLL_RHAND,
			Inventory.PAPERDOLL_CHEST,
			Inventory.PAPERDOLL_LHAND
		},
		{
			Inventory.PAPERDOLL_GLOVES,
			Inventory.PAPERDOLL_LEGS,
			Inventory.PAPERDOLL_FEET
		},
		{
			Inventory.PAPERDOLL_HAIR,
			Inventory.PAPERDOLL_FACE,
			Inventory.PAPERDOLL_UNDER
		}
	};
	/** Core 07.11f: rows of the bag grid per page (columns: 8 narrow, 10 wide - see {@link #bagColumns(int)}). */
	static final int BAG_ROWS = 3;
	/** Width of a paper doll cell and of the doll (3 cells). */
	static final int DOLL_CELL = 72;
	/** GM -> the last answer of "New AI skill" (shown in the skills tab until the next one). */
	private static final Map<Integer, String> COMPOSED = new ConcurrentHashMap<>();
	/** Core 07.11: GM -> what a click in the inventory does ("use" / "info" / "del"). */
	private static final Map<Integer, String> INV_MODE = new ConcurrentHashMap<>();
	/** Core 07.11f: GM -> the panel width chosen with the Narrow / Wide button (else life.ini PanelWidth). */
	private static final Map<Integer, Integer> WIDTH = new ConcurrentHashMap<>();
	/**
	 * Core 07.11f: GM -> the inventory page on the board: the bot, the page and the object ids of its bag cells. The icon buttons carry
	 * only the cell number ({@code ic 7}, {@code iw 5}) - an icon button with the bot's name and a 10-digit object id is ~40 characters
	 * longer, and 30 of them did not fit the 12 000 characters of the board.
	 */
	private static final Map<Integer, InvView> VIEW = new ConcurrentHashMap<>();

	private record InvView(String bot, int page, int[] bag)
	{
	}

	/** Core 07.11f: one inventory cell - the item icon (null = an empty slot), the text under it and the click command (null = none). */
	record Cell(String icon, String label, String cmd)
	{
	}

	private AiPanel()
	{
	}

	private static final java.util.logging.Logger LOGGER = java.util.logging.Logger.getLogger(AiPanel.class.getName());
	private static volatile boolean _boardInstalled;

	/**
	 * Core 07.11 (user: "the aibot panel tab is missing in Alt+B itself - add it there"): the client's Alt+B tab bar is fixed, so
	 * the panel becomes the GM's Home page - Alt+B (and the Home tab) opens the bots for a GM, {@code _bbsaibot <tab> [bot]} opens
	 * any of its tabs, the "Server home" button shows the usual home page ({@code _bbstop}). Players see Alt+B as before. The core's
	 * Home board handler is wrapped (removed and registered again inside this one) - no core edit. Retried until the datapack
	 * handlers are loaded.
	 */
	static synchronized void installBoard()
	{
		if (_boardInstalled)
		{
			return;
		}
		final CommunityBoardHandler handlers = CommunityBoardHandler.getInstance();
		final IParseBoardHandler home = handlers.getHandler("_bbshome");
		if (home == null)
		{
			ThreadPool.schedule(AiPanel::installBoard, 30_000); // The datapack handlers are not loaded yet.
			return;
		}
		if (home instanceof Board)
		{
			_boardInstalled = true;
			return;
		}
		handlers.removeHandler(home);
		handlers.registerHandler(new Board(home));
		_boardInstalled = true;
		LOGGER.info("AiPanel: the GM panel is the GMs' Alt+B home page (_bbshome, _bbsaibot); players keep the usual one. Width " + AiLife.panelWidth() + " px (life.ini PanelWidth).");
	}

	/** The Home board of the core with the GM panel in front of it. */
	private static final class Board implements IParseBoardHandler
	{
		private final IParseBoardHandler _home;
		private final String[] _commands;

		Board(IParseBoardHandler home)
		{
			_home = home;
			final List<String> list = new ArrayList<>(java.util.Arrays.asList(home.getCommandList()));
			list.add("_bbsaibot");
			list.add("_bbsmarket"); // Core 15.11e: the Market (players and GMs).
			list.add("_bbsclans"); // Core 18.11c: top PvP / PK, clans, castles (players and GMs).
			_commands = list.toArray(new String[0]);
		}

		@Override
		public boolean onCommand(String command, Player player)
		{
			// Core 15.11e (user: "a Market button on the home page"): the Market for everybody; a player's Home opens it (the "Server home"
			// button there shows the usual page - _bbstop).
			if (command.startsWith("_bbsmarket"))
			{
				AiBazaarBoard.command(player, command.substring(10));
				return true;
			}
			if (command.startsWith("_bbsclans"))
			{
				AiClanBoard.player(player, command.substring(9));
				return true;
			}
			if (!player.isGM() && command.equals("_bbshome"))
			{
				AiBazaarBoard.command(player, "");
				return true;
			}
			if (player.isGM() && (command.equals("_bbshome") || command.startsWith("_bbsaibot")))
			{
				final String rest = command.startsWith("_bbsaibot") ? command.substring(9).trim() : "";
				final String tab = rest.isEmpty() ? "bots" : rest.split("\\s+")[0].toLowerCase(Locale.ROOT);
				// Only the views go this way; every action stays an admin bypass (the access level is checked there).
				command(player, "admin_aibot panel " + (java.util.Set.of("bots", "groups", "bot", "inv", "quests", "fx", "skills", "bio", "clans").contains(tab) ? rest : "bots"));
				return true;
			}
			return _home.onCommand(command, player);
		}

		@Override
		public String[] getCommandList()
		{
			return _commands;
		}
	}

	/** Entry from //aibot panel ...; {@code command} is the whole admin command line. */
	static void command(Player gm, String command)
	{
		final String[] w = command.trim().split("\\s+");
		// w[0] = admin_aibot, w[1] = panel
		final String tab = w.length > 2 ? w[2].toLowerCase(Locale.ROOT) : "bots";
		final String botName = w.length > 3 ? w[3] : "";
		final String rest = restAfter(command, 4);
		final AiBot bot = botName.isEmpty() ? null : AiBotManager.getInstance().getBot(botName);
		try
		{
			switch (tab)
			{
				case "bots" -> bots(gm, parseInt(botName, 0));
				case "groups" -> groups(gm);
				case "bot" -> card(gm, bot, "");
				case "tp" ->
				{
					if ((bot != null) && bot.isSpawned())
					{
						gm.teleToLocation(bot.getPlayer());
					}
					card(gm, bot, bot == null ? "" : "You are next to " + bot.getName() + ".");
				}
				case "clans" -> AiClanBoard.admin(gm, restAfter(command, 3)); // Core 18.11c: the clans tab.
				case "siege" -> AiSiegeDebug.admin(gm, restAfter(command, 3)); // Core 18.11e: the siege debugger.
				case "craftlab" -> AiCraftLab.page(gm, restAfter(command, 3)); // Core 26.11b: the craft lab.
				case "summon" -> card(gm, bot, bot == null ? "" : bot.summonTo(gm));
				case "call" -> card(gm, bot, callBot(gm, bot));
				case "stand" -> card(gm, bot, standBot(gm, bot));
				case "hunt" -> card(gm, bot, huntBot(bot));
				case "size" ->
				{
					// Core 07.11f: Narrow / Wide - "size <tab> [bot] [args]" switches and shows the same tab again.
					WIDTH.put(gm.getObjectId(), width(gm) > WIDE_FROM ? NARROW : wideWidth());
					final String back = restAfter(command, 3);
					command(gm, "admin_aibot panel " + (back.isEmpty() || back.toLowerCase(Locale.ROOT).startsWith("size") ? "bots" : back));
				}
				case "inv" -> inventory(gm, bot, parseInt(rest, 0), "");
				case "imode" ->
				{
					INV_MODE.put(gm.getObjectId(), rest.trim().isEmpty() ? "use" : rest.trim().toLowerCase(Locale.ROOT));
					inventory(gm, bot, viewPage(gm, bot), "");
				}
				case "ic" ->
				{
					// Core 07.11f: a click on bag cell k of the inventory page on the board.
					final InvView view = VIEW.get(gm.getObjectId());
					final AiBot viewBot = view == null ? null : AiBotManager.getInstance().getBot(view.bot());
					final int k = parseInt(botName, -1);
					final int objectId = (view != null) && (k >= 0) && (k < view.bag().length) ? view.bag()[k] : 0;
					inventory(gm, viewBot, view == null ? 0 : view.page(), bagClick(gm, viewBot, objectId));
				}
				case "iw" ->
				{
					// Core 07.11f: a click on a paper doll slot of the inventory page on the board.
					final InvView view = VIEW.get(gm.getObjectId());
					final AiBot viewBot = view == null ? null : AiBotManager.getInstance().getBot(view.bot());
					inventory(gm, viewBot, view == null ? 0 : view.page(), wornClick(gm, viewBot, parseInt(botName, -1)));
				}
				case "iclick" -> inventory(gm, bot, viewPage(gm, bot), bagClick(gm, bot, parseInt(rest, 0)));
				case "iclickw" -> inventory(gm, bot, viewPage(gm, bot), wornClick(gm, bot, parseInt(rest, -1)));
				case "equip" -> inventory(gm, bot, viewPage(gm, bot), equip(gm, bot, parseInt(rest, 0)));
				case "unequip" -> inventory(gm, bot, viewPage(gm, bot), unequip(gm, bot, parseInt(rest, -1)));
				case "use" -> inventory(gm, bot, viewPage(gm, bot), use(bot, parseInt(rest, 0)));
				case "del" -> inventory(gm, bot, viewPage(gm, bot), delete(gm, bot, parseInt(rest, 0)));
				case "add" -> inventory(gm, bot, viewPage(gm, bot), add(gm, bot, rest));
				case "quests" -> quests(gm, bot);
				case "bio" -> bio(gm, bot);
				case "fx" -> effects(gm, bot, "");
				case "unfx" -> effects(gm, bot, removeEffect(bot, parseInt(rest, 0)));
				case "skills" -> skills(gm, bot, "");
				case "run" -> skills(gm, bot, runSkill(gm, bot, rest));
				case "stop" -> skills(gm, bot, stopSkill(bot));
				case "forget" -> skills(gm, bot, AiSkills.forget(rest) ? "Skill \"" + rest + "\" forgotten by every bot." : "No skill \"" + rest + "\".");
				case "newskill" -> skills(gm, bot, compose(gm, bot, rest));
				case "close" -> gm.sendPacket(new ShowBoard());
				case "map" ->
				{
					// U4: the editor is a web page - opened in the browser of this computer (the game cannot show it).
					final String url = AiMap.openInBrowser();
					gm.sendMessage(url.isEmpty() ? "The map editor is off (life.ini MapPort = 0, or the port is busy - see the server log)." : "Map editor: opening " + url + " in the browser of this computer (Alt+Tab out of the game). No window? Type the address into any browser.");
					bots(gm, 0);
				}
				default -> bots(gm, 0);
			}
		}
		catch (Exception e)
		{
			gm.sendMessage("AI panel: " + e);
		}
	}

	// ---------------------------------------------------------------- width

	/** Core 07.11f: the panel width of this GM - the Narrow / Wide button, else life.ini PanelWidth. */
	static int width(Player gm)
	{
		final Integer w = WIDTH.get(gm.getObjectId());
		return w != null ? w : AiLife.panelWidth();
	}

	/** The wide width: life.ini PanelWidth when it is a wide one, else {@link #WIDE}. */
	private static int wideWidth()
	{
		final int w = AiLife.panelWidth();
		return w > WIDE_FROM ? w : WIDE;
	}

	private static boolean wide(int w)
	{
		return w > WIDE_FROM;
	}

	/** The page of the inventory the GM looks at (the same bot), else the first one. */
	private static int viewPage(Player gm, AiBot bot)
	{
		final InvView view = VIEW.get(gm.getObjectId());
		return (view != null) && (bot != null) && view.bot().equalsIgnoreCase(bot.getName()) ? view.page() : 0;
	}

	// ---------------------------------------------------------------- tabs

	private static void bots(Player gm, int page)
	{
		final int w = width(gm);
		final boolean wide = wide(w);
		final List<AiBot> all = new ArrayList<>(AiBotManager.getInstance().getBots());
		all.removeIf(b -> !b.isSpawned());
		all.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
		final int pages = Math.max(1, (all.size() + BOTS_PER_PAGE - 1) / BOTS_PER_PAGE);
		final int p = Math.max(0, Math.min(page, pages - 1));
		final StringBuilder sb = head(w, "Bots", null, "bots");
		sb.append("<table width=").append(w).append("><tr><td>Bots online: <font color=LEVEL>").append(all.size()).append("</font> &nbsp; <font color=808080>").append(esc(cut(t(AiPath.stats()), wide ? 120 : 70))).append("</font></td></tr></table><br1>");
		// Columns: name, level, [class], HP, where, doing, actions - the class only on the wide board.
		final int cName = 105;
		final int cLv = 30;
		final int cClass = wide ? 120 : 0;
		final int cHp = 45;
		final int cWhere = wide ? 185 : 125;
		final int cAct = 100;
		final int cDoing = w - cName - cLv - cClass - cHp - cWhere - cAct;
		sb.append("<table width=").append(w).append("><tr>");
		sb.append("<td width=").append(cName).append("><font color=LEVEL>Name</font></td><td width=").append(cLv).append("><font color=LEVEL>Lv</font></td>");
		if (wide)
		{
			sb.append("<td width=").append(cClass).append("><font color=LEVEL>Class</font></td>");
		}
		sb.append("<td width=").append(cHp).append("><font color=LEVEL>HP</font></td><td width=").append(cWhere).append("><font color=LEVEL>Where</font></td>");
		sb.append("<td width=").append(cDoing).append("><font color=LEVEL>Doing</font></td><td width=").append(cAct).append("><font color=LEVEL>Actions</font></td></tr></table>");
		sb.append("<table width=").append(w).append(">");
		int rows = 0;
		for (int i = p * BOTS_PER_PAGE; i < Math.min(all.size(), (p + 1) * BOTS_PER_PAGE); i++)
		{
			final AiBot b = all.get(i);
			final Player bp = b.getPlayer();
			if (bp == null)
			{
				continue;
			}
			if (sb.length() > (MAX_HTML - 1200))
			{
				sb.append("<tr><td><font color=808080>... (page is full)</font></td></tr>");
				rows++;
				break;
			}
			sb.append("<tr><td width=").append(cName).append(" height=20>").append(link(b.getName(), "bot " + b.getName())).append("</td>");
			sb.append("<td width=").append(cLv).append(">").append(bp.getLevel()).append("</td>");
			if (wide)
			{
				sb.append("<td width=").append(cClass).append("><font color=A0A0A0>").append(esc(cut(shortClass(bp), 18))).append("</font></td>");
			}
			sb.append("<td width=").append(cHp).append(">").append(bp.isDead() ? "<font color=FF5050>dead</font>" : hpColor(bp.getCurrentHpPercent())).append("</td>");
			sb.append("<td width=").append(cWhere).append("><font color=A0A0A0>").append(esc(cut(t(AiRoutes.areaName(bp.getX(), bp.getY())), wide ? 30 : 20))).append("</font></td>");
			sb.append("<td width=").append(cDoing).append("><font color=808080>").append(esc(cut(t(doing(b)), Math.max(20, cDoing / 6)))).append("</font></td>");
			sb.append("<td width=").append(cAct).append(">").append(link("Go", "tp " + b.getName())).append(" &nbsp;").append(link("Summon", "summon " + b.getName())).append("</td></tr>");
			rows++;
		}
		if (rows == 0)
		{
			sb.append("<tr><td><font color=808080>no bots in the game</font></td></tr>");
		}
		sb.append("</table>");
		pager(sb, w, p, pages, "bots ");
		send(gm, sb);
	}

	private static void card(Player gm, AiBot bot, String note)
	{
		if (!online(gm, bot))
		{
			return;
		}
		final int w = width(gm);
		final Player bp = bot.getPlayer();
		final StringBuilder sb = head(w, bot.getName(), bot.getName(), "bot");
		note(sb, w, note);
		final int right = wide(w) ? 250 : 200;
		final int left = w - right - 10;
		final int value = left - 110;
		final int chars = value / 5; // ~5 px a character of the board font
		sb.append("<table width=").append(w).append("><tr><td width=").append(left).append(" valign=top>");
		sb.append("<table width=").append(left).append(">");
		row(sb, value, "Level / class", "<font color=LEVEL>" + bp.getLevel() + "</font> " + esc(shortClass(bp)) + (bp.isDead() ? " <font color=FF5050>DEAD</font>" : ""));
		row(sb, value, "HP / MP", (int) bp.getCurrentHp() + " / " + bp.getMaxHp() + " &nbsp; " + (int) bp.getCurrentMp() + " / " + bp.getMaxMp());
		row(sb, value, "Adena", String.format("%,d", bp.getAdena()));
		row(sb, value, "Where", esc(t(AiRoutes.areaName(bp.getX(), bp.getY()))) + " <font color=808080>(" + bp.getX() + ", " + bp.getY() + ", " + bp.getZ() + ")</font>");
		row(sb, value, "Doing", "<font color=B0B0B0>" + esc(cut(t(doing(bot)), chars * 3)) + "</font>");
		final String quest = bot.getQuest().panelText();
		if (!quest.isEmpty())
		{
			row(sb, value, "Quest", "<font color=B0B0B0>" + esc(cut(t(quest), chars * 3)) + "</font>");
		}
		final String help = bot.getQuest().panelHelp();
		if (!help.isEmpty())
		{
			row(sb, value, "Needs help", "<font color=FF9050>" + esc(cut(t(help), chars * 3)) + "</font>");
		}
		final String rescue = bot.getRescue().activity();
		if (rescue != null)
		{
			row(sb, value, "Quest rescue", "<font color=B0B0B0>" + esc(cut(t(rescue), chars * 3)) + "</font>");
		}
		final String meet = bot.getMeet().activity();
		if (meet != null)
		{
			row(sb, value, "Meeting", "<font color=LEVEL>" + esc(cut(t(meet), chars * 3)) + "</font>");
		}
		row(sb, value, "Group", "<font color=B0B0B0>" + esc(cut(t(bot.getGroup().panelLine()), chars * 3)) + "</font>");
		row(sb, value, "Buffs market", "<font color=B0B0B0>" + esc(cut(t(bot.getBuffs().panelLine()), chars * 3)) + "</font>");
		row(sb, value, "Market", "<font color=B0B0B0>" + esc(cut(t(bot.getBazaar().panelLine()), chars * 2)) + "</font>"); // Core 15.11e
		final String pet = bot.getPet().describe();
		if (!pet.isEmpty())
		{
			row(sb, value, "Pet", esc(pet)); // Core 15.11e
		}
		row(sb, value, "PvP", "<font color=B0B0B0>" + esc(cut(t(bot.getPvp().panelLine()), chars * 2)) + "</font>");
		final String road = bot.getMove().roadText();
		if (!road.isEmpty())
		{
			row(sb, value, "Path", "<font color=808080>" + esc(cut(t(road), chars * 2)) + "</font>");
		}
		final String stuck = bot.getMove().stuckText();
		if (!stuck.isEmpty())
		{
			row(sb, value, "Stuck", "<font color=FF5050>" + esc(cut(t(stuck), chars * 2)) + "</font>");
		}
		final String escape = bot.escapeText();
		if (!escape.isEmpty())
		{
			row(sb, value, "Escape", "<font color=LEVEL>" + esc(t(escape)) + "</font>");
		}
		sb.append("</table></td><td width=10>&nbsp;</td><td width=").append(right).append(" valign=top>");
		sb.append("<table width=").append(right).append("><tr><td align=center><font color=LEVEL>Actions</font></td></tr>");
		for (String[] a : new String[][]
		{
			{
				"Go to bot",
				"tp"
			},
			{
				"Summon to me",
				"summon"
			},
			{
				"Come to me",
				"call"
			},
			{
				"Stop here",
				"stand"
			},
			{
				"Own business",
				"hunt"
			},
			{
				"Refresh",
				"bot"
			}
		})
		{
			sb.append("<tr><td align=center>").append(btn(a[0], a[1] + " " + bot.getName(), right - 60)).append("</td></tr>");
		}
		sb.append("</table><br><font color=808080>Summon keeps its hunting home; //aibot recall makes the spot its new home.</font>");
		sb.append("</td></tr></table>");
		send(gm, sb);
	}

	/** Phase 2: the LFG board, the parties the bots made, the buff deals running; 06.11: meetings of bots. */
	private static void groups(Player gm)
	{
		final int w = width(gm);
		final StringBuilder sb = head(w, "Groups, deals, meetings", null, "groups");
		section(sb, w, "Looking for a group / parties of bots", AiGroup.panelBoard());
		section(sb, w, "Buff deals", AiBuffs.panelDeals());
		section(sb, w, "Meetings (hand-overs)", AiMeet.panelLines());
		send(gm, sb);
	}

	private static void section(StringBuilder sb, int w, String title, List<String> lines)
	{
		sb.append("<table width=").append(w).append("><tr><td><font color=LEVEL>").append(title).append(": ").append(lines.size()).append("</font></td></tr></table>");
		sb.append("<table width=").append(w).append(">");
		if (lines.isEmpty())
		{
			sb.append("<tr><td><font color=808080>none</font></td></tr>");
		}
		for (String line : lines)
		{
			if (sb.length() > (MAX_HTML - 1500))
			{
				sb.append("<tr><td><font color=808080>...</font></td></tr>");
				break;
			}
			sb.append("<tr><td><font color=B0B0B0>").append(esc(cut(t(line), w / 5))).append("</font></td></tr>");
		}
		sb.append("</table><br>");
	}

	/**
	 * Core 07.11 (user: "why such a silly inventory editor - make it like my own Alt+V: I see the bot's inventory and click the weapon
	 * to take it off, click an item in the bag to put it on, exactly like the client inventory"): the worn items on a paper doll and
	 * the bag as a grid of item icons (the client's own textures, {@code ItemTemplate#getIcon}). A click does what the mode says:
	 * Wear / use (default: a worn item comes off, a bag item is put on or used), Info (name, count, grade, stats), Delete.
	 * Core 07.11f: the page is built by {@link #inventoryPage} (no core objects - the harness builds the same page).
	 */
	private static void inventory(Player gm, AiBot bot, int page, String note)
	{
		if (!online(gm, bot))
		{
			return;
		}
		final int w = width(gm);
		final Player bp = bot.getPlayer();
		final String mode = INV_MODE.getOrDefault(gm.getObjectId(), "use");
		// Paper doll.
		final Cell[][] doll = new Cell[DOLL.length][];
		for (int r = 0; r < DOLL.length; r++)
		{
			doll[r] = new Cell[DOLL[r].length];
			for (int c = 0; c < DOLL[r].length; c++)
			{
				final int slot = DOLL[r][c];
				Item it = bp.getInventory().getPaperdollItem(slot);
				if ((slot == Inventory.PAPERDOLL_LHAND) && (it != null) && (it == bp.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND)))
				{
					it = null; // A two-handed weapon is shown once, in the weapon slot.
				}
				doll[r][c] = it == null ? new Cell(null, slotName(slot), null) : new Cell(icon(it), it.getEnchantLevel() > 0 ? "+" + it.getEnchantLevel() : "", "iw " + slot);
			}
		}
		// The bag (without adena): what can be worn first, then by name.
		final List<Item> bag = new ArrayList<>();
		for (Item it : bp.getInventory().getItems())
		{
			if (!it.isEquipped() && (it.getId() != 57))
			{
				bag.add(it);
			}
		}
		bag.sort((a, b) -> a.isEquipable() != b.isEquipable() ? (a.isEquipable() ? -1 : 1) : a.getName().compareToIgnoreCase(b.getName()));
		final int perPage = bagColumns(w) * BAG_ROWS;
		final int pages = Math.max(1, (bag.size() + perPage - 1) / perPage);
		final int p = Math.max(0, Math.min(page, pages - 1));
		final int first = p * perPage;
		final int last = Math.min(bag.size(), first + perPage);
		final List<Cell> cells = new ArrayList<>();
		final int[] ids = new int[last - first];
		for (int i = first; i < last; i++)
		{
			final Item it = bag.get(i);
			ids[i - first] = it.getObjectId();
			cells.add(new Cell(icon(it), it.getEnchantLevel() > 0 ? "+" + it.getEnchantLevel() : it.getCount() > 1 ? shortCount(it.getCount()) : "", "ic " + (i - first)));
		}
		VIEW.put(gm.getObjectId(), new InvView(bot.getName(), p, ids));
		final String stats = String.format("adena %,d, weight %d%%", bp.getAdena(), (bp.getCurrentLoad() * 100) / Math.max(1, bp.getMaxLoad()));
		send(gm, inventoryPage(w, bot.getName(), mode, note, stats, doll, cells, bag.size(), p, pages));
	}

	/**
	 * Core 07.11f: the whole inventory page - head, note, mode bar, the paper doll with the "add item" form, the bag grid and its pages.
	 * Plain data only, so the harness checks exactly this page (both widths, the longest icons and names).
	 */
	static StringBuilder inventoryPage(int w, String botName, String mode, String note, String stats, Cell[][] doll, List<Cell> bag, int stacks, int page, int pages)
	{
		final StringBuilder sb = head(w, botName + ": inventory", botName, "inv");
		note(sb, w, note);
		// Mode bar.
		sb.append("<table width=").append(w).append("><tr><td width=100><font color=LEVEL>Click does:</font></td>");
		for (String[] m : new String[][]
		{
			{
				"use",
				"Wear / use"
			},
			{
				"info",
				"Info"
			},
			{
				"del",
				"Delete"
			}
		})
		{
			sb.append("<td width=100>").append(m[0].equals(mode) ? "<font color=LEVEL>[" + m[1] + "]</font>" : link(m[1], "imode " + botName + " " + m[0])).append("</td>");
		}
		sb.append("<td width=").append(w - 400).append(" align=right><font color=808080>").append(esc(stats)).append("</font></td></tr></table><br1>");
		final int cols = bagColumns(w);
		final int cell = bagCell(w);
		final int bagW = cols * cell;
		final int dollW = DOLL_CELL * 3;
		sb.append("<table width=").append(dollW + 10 + bagW).append("><tr><td width=").append(dollW).append(" valign=top>");
		// Paper doll, laid out like the client's Alt+V: icon row + text row for every 3 slots.
		sb.append("<table width=").append(dollW).append("><tr><td align=center><font color=LEVEL>Worn</font></td></tr></table>");
		sb.append("<table width=").append(dollW).append(">");
		for (Cell[] row : doll)
		{
			sb.append("<tr>");
			for (Cell c : row)
			{
				sb.append("<td width=").append(DOLL_CELL).append(" align=center>").append(cellIcon(c)).append("</td>");
			}
			sb.append("</tr><tr>");
			for (Cell c : row)
			{
				sb.append("<td width=").append(DOLL_CELL).append(" align=center>").append(cellLabel(c)).append("</td>");
			}
			sb.append("</tr>");
		}
		sb.append("</table><br>");
		// Add an item (kept from 06.11b).
		sb.append("<table width=").append(dollW).append("><tr><td><font color=LEVEL>Add item</font> <font color=808080>id or name, count</font></td></tr></table>");
		sb.append("<table width=").append(dollW).append("><tr><td width=140><edit var=\"iid\" width=130 height=15></td><td width=").append(dollW - 140).append("><edit var=\"icnt\" width=50 height=15></td></tr></table>");
		sb.append(btn("Add", "add " + botName + " $icnt $iid", 80));
		sb.append("</td><td width=10>&nbsp;</td><td width=").append(bagW).append(" valign=top>");
		// The bag: a grid of icons, the count / enchant in the row under every icon row.
		sb.append("<table width=").append(bagW).append("><tr><td align=center><font color=LEVEL>Bag</font> <font color=808080>").append(stacks).append(" stacks").append(pages > 1 ? ", page " + (page + 1) + " / " + pages : "").append("</font></td></tr></table>");
		sb.append("<table width=").append(bagW).append(">");
		if (bag.isEmpty())
		{
			sb.append("<tr><td align=center height=40><font color=808080>The bag is empty.</font></td></tr>");
		}
		for (int i = 0; i < bag.size(); i += cols)
		{
			sb.append("<tr>");
			for (int c = 0; c < cols; c++)
			{
				sb.append("<td width=").append(cell).append(" align=center>").append((i + c) < bag.size() ? cellIcon(bag.get(i + c)) : "&nbsp;").append("</td>");
			}
			sb.append("</tr><tr>");
			for (int c = 0; c < cols; c++)
			{
				sb.append("<td width=").append(cell).append(" align=center>").append((i + c) < bag.size() ? cellLabel(bag.get(i + c)) : "&nbsp;").append("</td>");
			}
			sb.append("</tr>");
		}
		sb.append("</table>");
		if (pages > 1)
		{
			sb.append("<table width=").append(bagW).append("><tr>");
			sb.append("<td width=").append(bagW / 3).append(">").append(page > 0 ? btn("Prev", "inv " + botName + " " + (page - 1), 70) : "&nbsp;").append("</td>");
			sb.append("<td width=").append(bagW - ((bagW / 3) * 2)).append(" align=center>Page ").append(page + 1).append(" / ").append(pages).append("</td>");
			sb.append("<td width=").append(bagW / 3).append(" align=right>").append((page + 1) < pages ? btn("Next", "inv " + botName + " " + (page + 1), 70) : "&nbsp;").append("</td>");
			sb.append("</tr></table>");
		}
		sb.append("</td></tr></table>");
		return sb;
	}

	/** Core 07.11f: columns of the bag grid - 8 on the client's own board, 10 on the big one. */
	static int bagColumns(int w)
	{
		return wide(w) ? 10 : 8;
	}

	/** Core 07.11f: the width of a bag cell (an icon of 32 px and its count). */
	static int bagCell(int w)
	{
		return wide(w) ? 64 : 46;
	}

	/** The icon of a cell: a 32x32 button with the item's own texture, or the dark square of an empty slot. */
	private static String cellIcon(Cell c)
	{
		if ((c.icon() == null) || (c.cmd() == null))
		{
			return EMPTY_SLOT;
		}
		return "<button value=\" \" action=\"bypass admin_aibot panel " + c.cmd() + "\" width=32 height=32 back=\"" + c.icon() + "\" fore=\"" + c.icon() + "\">";
	}

	/** The text under a cell: the count / enchant of an item, the slot name of an empty slot, else a space (a cell is never empty). */
	private static String cellLabel(Cell c)
	{
		if ((c.label() == null) || c.label().isEmpty())
		{
			return "&nbsp;";
		}
		return c.icon() == null ? "<font color=606060>" + c.label() + "</font>" : c.label().startsWith("+") ? "<font color=LEVEL>" + c.label() + "</font>" : c.label();
	}

	/** The item's icon texture (the question mark of the client when the item has none). */
	private static String icon(Item it)
	{
		final String icon = it.getTemplate().getIcon();
		return (icon == null) || icon.isEmpty() ? "icon.NOIMAGE" : icon;
	}

	private static String shortCount(long n)
	{
		return n >= 1_000_000 ? (n / 1_000_000) + "kk" : n >= 10_000 ? (n / 1_000) + "k" : String.valueOf(n);
	}

	private static String slotName(int slot)
	{
		return slot < SLOT_NAMES.length ? SLOT_NAMES[slot] : "Slot " + slot;
	}

	/** A click on a bag item: put on / use, info or delete, by the GM's mode. */
	private static String bagClick(Player gm, AiBot bot, int objectId)
	{
		final Player bp = bot == null ? null : bot.getPlayer();
		final Item it = bp == null ? null : bp.getInventory().getItemByObjectId(objectId);
		if (it == null)
		{
			return "No such item.";
		}
		switch (INV_MODE.getOrDefault(gm.getObjectId(), "use"))
		{
			case "info":
			{
				return info(it);
			}
			case "del":
			{
				return delete(gm, bot, objectId);
			}
			default:
			{
				if (it.isEquipable())
				{
					return equip(gm, bot, objectId);
				}
				return it.getEtcItem() != null ? use(bot, objectId) : info(it);
			}
		}
	}

	/** A click on a worn item: take off, info or delete, by the GM's mode. */
	private static String wornClick(Player gm, AiBot bot, int slot)
	{
		final Player bp = bot == null ? null : bot.getPlayer();
		final Item it = (bp == null) || (slot < 0) || (slot >= Inventory.PAPERDOLL_TOTALSLOTS) ? null : bp.getInventory().getPaperdollItem(slot);
		if (it == null)
		{
			return "The slot is empty.";
		}
		switch (INV_MODE.getOrDefault(gm.getObjectId(), "use"))
		{
			case "info":
			{
				return info(it);
			}
			case "del":
			{
				return delete(gm, bot, it.getObjectId());
			}
			default:
			{
				return unequip(gm, bot, slot);
			}
		}
	}

	private static String info(Item it)
	{
		final AiData.Gear g = AiData.getGear(it.getId());
		final StringBuilder sb = new StringBuilder(itemText(it)).append(" (id ").append(it.getId()).append(")");
		if (g != null)
		{
			final int[] st = AiData.gearStats(it.getId());
			sb.append(", grade ").append(AiData.GRADES.get(Math.max(0, Math.min(5, g.grade())))).append(", ").append(g.slot()).append(g.kind().isEmpty() ? "" : " " + g.kind()).append(g.atype().isEmpty() ? "" : " " + g.atype());
			sb.append(st[0] > 0 ? ", P.Atk " + st[0] : "").append(st[1] > 0 ? ", M.Atk " + st[1] : "").append(st[2] > 0 ? ", P.Def " + st[2] : "").append(st[3] > 0 ? ", M.Def " + st[3] : "");
			sb.append(", price ").append(String.format("%,d", g.price()));
		}
		if (it.getTemplate().isForNpc())
		{
			sb.append(" - a pet's / NPC's item, bots never wear it");
		}
		return sb.toString();
	}

	private static void quests(Player gm, AiBot bot)
	{
		if (!online(gm, bot))
		{
			return;
		}
		final int w = width(gm);
		final Player bp = bot.getPlayer();
		final StringBuilder sb = head(w, bot.getName() + ": quests", bot.getName(), "quests");
		final int value = w - 110;
		sb.append("<table width=").append(w).append(">");
		final String now = bot.getQuest().panelText();
		row(sb, value, "Working on", now.isEmpty() ? "<font color=808080>no quest</font>" : "<font color=LEVEL>" + esc(cut(t(now), value / 2)) + "</font>");
		final String help = bot.getQuest().panelHelp();
		if (!help.isEmpty())
		{
			row(sb, value, "Needs help", "<font color=FF9050>" + esc(cut(t(help), value / 2)) + "</font>");
		}
		final String rescue = bot.getRescue().activity();
		if (rescue != null)
		{
			row(sb, value, "Quest rescue", esc(cut(t(rescue), value / 2)));
		}
		sb.append("</table><br>");
		final int cName = w - 60 - 140;
		sb.append("<table width=").append(w).append("><tr><td width=60><font color=LEVEL>#</font></td><td width=").append(cName).append("><font color=LEVEL>Quest taken</font></td><td width=140><font color=LEVEL>Step (cond)</font></td></tr></table>");
		sb.append("<table width=").append(w).append(">");
		int n = 0;
		for (Quest q : bp.getAllActiveQuests())
		{
			final QuestState qs = bp.getQuestState(q.getName());
			if (qs == null)
			{
				continue;
			}
			final AiQuestPlan.Plan plan = AiQuestPlan.get(q.getId());
			sb.append("<tr><td width=60><font color=808080>").append(q.getId()).append("</font></td><td width=").append(cName).append(">").append(esc(cut(t(plan != null ? plan.name() : q.getName()), cName / 6))).append("</td><td width=140>").append(qs.getCond()).append("</td></tr>");
			if (++n >= 30)
			{
				break;
			}
		}
		if (n == 0)
		{
			sb.append("<tr><td><font color=808080>none</font></td></tr>");
		}
		sb.append("</table>");
		send(gm, sb);
	}

	/**
	 * Core 18.11 (quiz 18.11: «для игроков не показывать, а для админа отдельной табой в Alt+B»): the dossier of the bot - every
	 * part of its past (the forgotten ones grey, with the level they come back at), its kin, the goal's lean, and what the bot knows
	 * about the GM himself (what he told it, what it told him).
	 */
	private static void bio(Player gm, AiBot bot)
	{
		if (!online(gm, bot))
		{
			return;
		}
		final int w = width(gm);
		final StringBuilder sb = head(w, bot.getName() + ": biography", bot.getName(), "bio");
		final AiPersona p = bot.getPersona();
		final AiDossier d = p.dossier();
		final int value = w - 130;
		sb.append("<table width=").append(w).append(">");
		if (d == null)
		{
			row(sb, value, "Dossier", "<font color=808080>none yet (assembled on the next login of the bot; kb\\bio_library.json " + (AiDossier.ready() ? "loaded" : "MISSING") + ")</font>");
			sb.append("</table>");
			send(gm, sb);
			return;
		}
		for (AiDossier.Section s : d.sections())
		{
			final String text = s.text.startsWith(s.title() + ":") ? s.text.substring(s.title().length() + 1).trim() : s.text;
			final String shown = s.recalled ? (s.fresh() ? "<font color=LEVEL>" : "<font color=FFFFFF>") + esc(t(text)) + "</font>" : "<font color=606060>(" + esc(t("не помнит до " + AiDossier.RECALL_LEVELS.getOrDefault(s.key, 0) + " ур.")) + ") " + esc(t(text)) + "</font>";
			row(sb, value, t(s.title()), shown);
		}
		final StringBuilder lean = new StringBuilder(t(d.goalLean()));
		for (String trait : new String[]
		{
			"aggression",
			"greed",
			"sociability",
			"bravery",
			"honor",
			"curiosity"
		})
		{
			final double v = d.shift(trait);
			if (v != 0)
			{
				lean.append(' ').append(trait).append(v > 0 ? " +" : " ").append(String.format(Locale.ROOT, "%.2f", v));
			}
		}
		row(sb, value, "Goal leans to", "<font color=A0A0A0>" + esc(lean.toString()) + "</font>");
		final AiPersona.Relation r = p.known(gm.getName());
		if (r != null)
		{
			final String facts;
			final String told;
			synchronized (r)
			{
				facts = String.join("; ", r.facts);
				told = String.join(", ", r.told);
			}
			row(sb, value, "Knows about you", facts.isEmpty() ? "<font color=808080>nothing yet</font>" : esc(t(facts)));
			row(sb, value, "Told you", told.isEmpty() ? "<font color=808080>nothing yet</font>" : esc(t(told)));
		}
		sb.append("</table><br><font color=808080>").append(esc(t("Жёлтым — вспомнил недавно (48 ч), серым — ещё не вспомнил. Игроки это окно не видят."))).append("</font>");
		send(gm, sb);
	}

	private static void effects(Player gm, AiBot bot, String note)
	{
		if (!online(gm, bot))
		{
			return;
		}
		final int w = width(gm);
		final Player bp = bot.getPlayer();
		final StringBuilder sb = head(w, bot.getName() + ": effects", bot.getName(), "fx");
		note(sb, w, note);
		final List<BuffInfo> buffs = new ArrayList<>();
		final List<BuffInfo> debuffs = new ArrayList<>();
		for (BuffInfo info : bp.getEffectList().getEffects())
		{
			if ((info == null) || (info.getSkill() == null) || info.getSkill().isPassive())
			{
				continue;
			}
			(info.getSkill().isDebuff() ? debuffs : buffs).add(info);
		}
		final int half = (w - 10) / 2;
		sb.append("<table width=").append(w).append("><tr><td width=").append(half).append(" valign=top>");
		effectList(sb, half, bot, "Buffs", buffs, "00FF00");
		sb.append("</td><td width=10>&nbsp;</td><td width=").append(half).append(" valign=top>");
		effectList(sb, half, bot, "Debuffs", debuffs, "FF5050");
		sb.append("</td></tr></table>");
		send(gm, sb);
	}

	private static void effectList(StringBuilder sb, int width, AiBot bot, String title, List<BuffInfo> list, String color)
	{
		final int cName = width - 75 - 70;
		sb.append("<table width=").append(width).append("><tr><td><font color=").append(color).append(">").append(title).append(": ").append(list.size()).append("</font></td></tr></table><table width=").append(width).append(">");
		int n = 0;
		for (BuffInfo info : list)
		{
			final int left = info.getTime();
			sb.append("<tr><td width=").append(cName).append(">").append(esc(cut(info.getSkill().getName(), cName / 7))).append(" <font color=808080>").append(info.getSkill().getLevel()).append("</font></td><td width=75>").append(left > 0 ? (left >= 60 ? (left / 60) + " min" : left + " s") : "&nbsp;").append("</td><td width=70>").append(link("Remove", "unfx " + bot.getName() + " " + info.getSkill().getId())).append("</td></tr>");
			if (++n >= 30)
			{
				break;
			}
		}
		if (n == 0)
		{
			sb.append("<tr><td><font color=808080>none</font></td></tr>");
		}
		sb.append("</table>");
	}

	private static void skills(Player gm, AiBot bot, String note)
	{
		if (!online(gm, bot))
		{
			return;
		}
		final int w = width(gm);
		final StringBuilder sb = head(w, bot.getName() + ": AI skills", bot.getName(), "skills");
		note(sb, w, note);
		final String composed = COMPOSED.get(gm.getObjectId());
		if ((composed != null) && !composed.equals(note))
		{
			sb.append("<table width=").append(w).append("><tr><td><font color=808080>Last new skill: ").append(esc(cut(t(composed), 400))).append("</font></td></tr></table><br1>");
		}
		final AiBehavior.Run run = bot.getGoals().behavior();
		if (run != null)
		{
			sb.append("<table width=").append(w).append("><tr><td width=").append(w - 120).append(">Running: <font color=LEVEL>").append(esc(cut(t(run.describe()), 200))).append("</font></td><td width=120>").append(btn("Stop", "stop " + bot.getName(), 90)).append("</td></tr></table><br>");
		}
		final int right = wide(w) ? 380 : 250;
		final int left = w - right - 10;
		final int cName = left - 160;
		sb.append("<table width=").append(w).append("><tr><td width=").append(left).append(" valign=top>");
		sb.append("<table width=").append(left).append("><tr><td><font color=LEVEL>Skills (every bot knows them)</font></td></tr></table><table width=").append(left).append(">");
		int n = 0;
		for (AiSkills.Learned l : AiSkills.all())
		{
			sb.append("<tr><td width=").append(cName).append(">").append(esc(cut(t(l.name()), cName / 7))).append(" <font color=707070>").append(l.program() != null ? "AI" : "steps").append("</font></td><td width=80>").append(link("Run", "run " + bot.getName() + " " + l.name())).append("</td><td width=80>").append(link("Forget", "forget " + bot.getName() + " " + l.name())).append("</td></tr>");
			if ((++n >= 22) || (sb.length() > (MAX_HTML - 2500)))
			{
				break;
			}
		}
		if (n == 0)
		{
			sb.append("<tr><td><font color=808080>none yet</font></td></tr>");
		}
		sb.append("</table></td><td width=10>&nbsp;</td><td width=").append(right).append(" valign=top>");
		sb.append("<table width=").append(right).append("><tr><td><font color=LEVEL>New AI skill</font></td></tr></table>");
		sb.append("<font color=A0A0A0>Describe in words what to do - the model writes a program of player actions.</font><br1>");
		sb.append("<multiedit var=\"skilltext\" width=").append(right - 10).append(" height=70><br1>");
		sb.append(btn("Record skill", "newskill " + bot.getName() + " $skilltext", 140));
		sb.append("<br><font color=808080>Example: \"Novyi navyk: sobrat pachku - bei mobov v radiuse 1000 ot menya, ne po assistu, i podvodi ih ko mne po odnomu\". Then in chat: \"sobery pachku\".</font>");
		sb.append("</td></tr></table>");
		send(gm, sb);
	}

	// ---------------------------------------------------------------- actions

	private static String callBot(Player gm, AiBot bot)
	{
		if ((bot == null) || !bot.isSpawned())
		{
			return "";
		}
		bot.getGoals().command(List.of(new AiGoals.Step(AiGoals.Action.COME, gm.getName())));
		return bot.getName() + " is coming to you.";
	}

	private static String standBot(Player gm, AiBot bot)
	{
		if ((bot == null) || !bot.isSpawned())
		{
			return "";
		}
		bot.getGoals().command(List.of(new AiGoals.Step(AiGoals.Action.STAY, gm.getName())));
		return bot.getName() + " stands.";
	}

	private static String huntBot(AiBot bot)
	{
		if ((bot == null) || !bot.isSpawned())
		{
			return "";
		}
		bot.getGoals().stopBehavior("ГМ отпустил");
		bot.getGoals().setMode(AiGoals.Mode.HUNT, null);
		return bot.getName() + " is back to its own business.";
	}

	private static String equip(Player gm, AiBot bot, int objectId)
	{
		final Player bp = bot == null ? null : bot.getPlayer();
		final Item it = bp == null ? null : bp.getInventory().getItemByObjectId(objectId);
		if ((it == null) || !it.isEquipable())
		{
			return "No such item.";
		}
		if (it.isEquipped())
		{
			return it.getName() + " is already worn.";
		}
		bp.useEquippableItem(it, true);
		bp.broadcastUserInfo();
		bot.manualGear();
		log(gm, bot, "equip " + it.getName() + " (" + objectId + ")");
		return it.isEquipped() ? "Equipped " + it.getName() + "." : "The game refused " + it.getName() + " (level, race, class?).";
	}

	private static String unequip(Player gm, AiBot bot, int slot)
	{
		final Player bp = bot == null ? null : bot.getPlayer();
		if ((bp == null) || (slot < 0) || (slot >= Inventory.PAPERDOLL_TOTALSLOTS))
		{
			return "No such slot.";
		}
		final Item it = bp.getInventory().getPaperdollItem(slot);
		if (it == null)
		{
			return "The slot is empty.";
		}
		bp.getInventory().unEquipItemInSlot(slot);
		bp.broadcastUserInfo();
		bot.manualGear();
		log(gm, bot, "unequip " + it.getName() + " (slot " + slot + ")");
		return "Took off " + it.getName() + ".";
	}

	private static String use(AiBot bot, int objectId)
	{
		final Player bp = bot == null ? null : bot.getPlayer();
		final Item it = bp == null ? null : bp.getInventory().getItemByObjectId(objectId);
		return it == null ? "No such item." : AiAct.useItem(bot, it.getName());
	}

	private static String delete(Player gm, AiBot bot, int objectId)
	{
		final Player bp = bot == null ? null : bot.getPlayer();
		final Item it = bp == null ? null : bp.getInventory().getItemByObjectId(objectId);
		if (it == null)
		{
			return "No such item.";
		}
		final String name = itemText(it);
		if (it.isEquipped())
		{
			bp.getInventory().unEquipItemInSlot(it.getLocationSlot());
		}
		final boolean ok = bp.destroyItem(ItemProcessType.NONE, objectId, it.getCount(), gm, false);
		bp.broadcastUserInfo();
		log(gm, bot, "delete " + name + (ok ? "" : " FAILED"));
		return ok ? "Deleted " + name + "." : "Could not delete " + name + ".";
	}

	/** "add <bot> <count> <id or name>" (the count first: the name may have spaces). */
	private static String add(Player gm, AiBot bot, String args)
	{
		final Player bp = bot == null ? null : bot.getPlayer();
		if (bp == null)
		{
			return "";
		}
		final String[] w = args.trim().split("\\s+", 2);
		int count = parseInt(w.length > 0 ? w[0] : "", 1);
		String what = w.length > 1 ? w[1].trim() : "";
		if (what.isEmpty() && (w.length > 0) && !w[0].matches("\\d+"))
		{
			what = args.trim(); // The count box was left empty.
			count = 1;
		}
		if (what.isEmpty())
		{
			return "Type an item id or name.";
		}
		int id = parseInt(what, 0);
		if (id <= 0)
		{
			final AiKb.Item known = AiKb.resolveItem(what);
			id = known == null ? 0 : known.id();
		}
		if ((id <= 0) || (ItemData.getInstance().getTemplate(id) == null))
		{
			return "No item \"" + what + "\" (an id or the exact name).";
		}
		count = Math.max(1, Math.min(count, 1_000_000));
		// Core 01.12c (bug report 01.12 #1): no slot for a new stack - the core would drop the item at the bot's feet (Player#addItem).
		if (!AiBag.roomFor(bp, id, count, 0, "GM panel, " + gm.getName()))
		{
			log(gm, bot, "add " + id + " x" + count + " REFUSED: the bag is full (" + AiBag.stacks(bp) + "/" + bp.getInventoryLimit() + ")");
			return "The bag is full (" + AiBag.stacks(bp) + "/" + bp.getInventoryLimit() + ") - not given.";
		}
		final Item it = bp.addItem(ItemProcessType.NONE, id, count, gm, false);
		log(gm, bot, "add " + id + " x" + count + (it == null ? " FAILED" : ""));
		return it == null ? "Could not add." : "Added " + it.getName() + " x" + count + ".";
	}

	private static String removeEffect(AiBot bot, int skillId)
	{
		final Player bp = bot == null ? null : bot.getPlayer();
		if ((bp == null) || (skillId <= 0))
		{
			return "";
		}
		bp.stopSkillEffects(SkillFinishType.REMOVED, skillId);
		return "Effect removed.";
	}

	private static String runSkill(Player gm, AiBot bot, String name)
	{
		if ((bot == null) || !bot.isSpawned())
		{
			return "";
		}
		final AiSkills.Learned l = AiSkills.findLearned(name);
		if (l == null)
		{
			return "No skill \"" + name + "\".";
		}
		bot.getGoals().command(List.of(new AiGoals.Step(AiGoals.Action.DO_SKILL, gm.getName(), 0, 0, l.name(), null)));
		return bot.getName() + " runs \"" + l.name() + "\" (you lead).";
	}

	private static String stopSkill(AiBot bot)
	{
		if (bot == null)
		{
			return "";
		}
		bot.getGoals().stopBehavior("остановлено в панели");
		return "Skill stopped.";
	}

	/**
	 * "New AI skill": the GM's words go to the model with the action vocabulary; the answer (a program) is checked, saved for every
	 * bot and shown in this tab. The bot's name is only the model queue's owner and the panel to come back to.
	 */
	private static String compose(Player gm, AiBot bot, String text)
	{
		return compose(gm, bot, text, null);
	}

	private static String compose(Player gm, AiBot bot, String text, java.util.function.Consumer<String> after)
	{
		String words = text == null ? "" : text.trim();
		words = words.replaceFirst("(?iu)^\\s*(новый\\s+(навык|скилл|скил)|nov(yi|yj|yy|ij|iy)\\s+(navyk|skill|skil)|new\\s+(ai\\s+)?skill)\\s*:?", "").trim();
		if (words.length() < 5)
		{
			return "Describe the skill in words (a few words at least).";
		}
		final AiLlm llm = AiBotManager.getInstance().llm();
		final String owner = bot == null ? gm.getName() : bot.getName();
		final String asked = words;
		final boolean ok = llm.requestPlayerJson(owner, "SKILL COMPOSE", AiBehavior.composeSystem(), AiBehavior.composeUser(words, gm.getName()), AiBehavior.schema(), 0.3, 700, json ->
		{
			String outcome;
			final AiBehavior.Program program = AiBehavior.parse(json);
			if (program == null)
			{
				outcome = "Модель не написала понятной программы для «" + asked + "» - попробуйте сказать проще (что найти, куда идти, что сделать).";
			}
			else
			{
				final List<String> keys = new ArrayList<>();
				for (Object k : AiData.getList(json, "keys"))
				{
					if (k instanceof String s && !s.isBlank())
					{
						keys.add(s.trim());
					}
				}
				final String name = AiData.getString(json, "name", "").trim();
				outcome = AiSkills.learnProgram(name.isEmpty() ? cut(asked, 30) : name, keys, program, AiData.getString(json, "explain", ""), gm.getName()) + " Шаги: " + program.describe() + (keys.isEmpty() ? "" : ". В чате: «" + String.join("», «", keys) + "».");
			}
			COMPOSED.put(gm.getObjectId(), outcome);
			if (after != null)
			{
				after.accept(outcome);
				return;
			}
			gm.sendMessage(cut(t(outcome), 300));
			if (gm.isOnline() && (bot != null))
			{
				skills(gm, bot, outcome);
			}
		});
		return ok ? "The model is writing the skill \"" + cut(words, 60) + "\"... the window refreshes by itself (5-30 s)." : "The model is busy - try later.";
	}

	/** Core 06.11b: "новый навык: ..." said to a bot in chat - the model writes the skill, the bot whispers the outcome. */
	static void composeFromChat(Player player, AiBot bot, String text)
	{
		final String started = compose(player, null, text, outcome ->
		{
			if ((bot.getPlayer() != null) && player.isOnline())
			{
				AiSocial.whisper(bot.getPlayer(), player, cut(outcome, 250));
			}
		});
		if ((bot.getPlayer() != null) && player.isOnline())
		{
			AiSocial.whisper(bot.getPlayer(), player, started.startsWith("The model is writing") ? "Понял, записываю навык - сейчас скажу, что получилось." : started.startsWith("The model is busy") ? "Модель сейчас занята - скажи ещё раз чуть позже." : "Опиши навык словами - хотя бы пару слов.");
		}
	}

	// ---------------------------------------------------------------- html helpers

	/**
	 * The page head: the title bar, the button row and for a bot the bot tabs. {@code active} is the tab shown (no button for it).
	 * Core 07.11f: the Narrow / Wide button is the first one - it stays visible when the panel is wider than the board; no nested tables.
	 */
	static StringBuilder head(int w, String title, String botName, String active)
	{
		final StringBuilder sb = new StringBuilder(MAX_HTML + 512);
		sb.append("<html><body><center><br>");
		sb.append("<table width=").append(w).append("><tr><td height=24>&nbsp;<font color=LEVEL>AI BOTS</font> <font color=A0A0A0>GM panel</font> &nbsp; <font color=FFFFFF>").append(esc(title)).append("</font></td></tr></table>");
		line(sb, w);
		final String refresh = botName == null ? active : active + " " + botName;
		sb.append("<table width=").append(w).append("><tr>");
		sb.append("<td width=80>").append(btn(wide(w) ? "Narrow" : "Wide", "size " + refresh, 75)).append("</td>");
		sb.append("<td width=80>").append(btn("Bots", "bots", 75)).append("</td>");
		sb.append("<td width=105>").append(btn("Groups/Deals", "groups", 100)).append("</td>");
		sb.append("<td width=80>").append(btn("Refresh", refresh, 75)).append("</td>");
		sb.append("<td width=55>").append(btn("Map", "map", 50)).append("</td>"); // U4: the route map editor in the browser
		sb.append("<td width=70>").append(btn("Clans", "clans", 66)).append("</td>"); // Core 18.11c
		sb.append("<td width=70>").append(btn("Siege", "siege", 66)).append("</td>"); // Core 18.11e: the siege debugger
		sb.append("<td width=55>").append(btn("Lab", "craftlab", 50)).append("</td>"); // Core 26.11b: the craft lab
		sb.append("<td width=100><button value=\"Server home\" action=\"bypass _bbstop\"").append(face("Server home")).append("></td>");
		sb.append("<td width=75><button value=\"Market\" action=\"bypass _bbsmarket\"").append(face("Market")).append("></td>"); // Core 15.11e
		sb.append("<td width=70>").append(btn("Close", "close", 65)).append("</td>");
		sb.append("<td width=").append(Math.max(10, w - 840)).append(">&nbsp;</td>");
		sb.append("</tr></table>");
		line(sb, w);
		if (botName != null)
		{
			sb.append("<table width=").append(w).append("><tr><td width=").append(w - (6 * 88)).append(">&nbsp;<font color=LEVEL>").append(botName).append("</font></td>");
			for (String[] tab : new String[][]
			{
				{
					"bot",
					"Card"
				},
				{
					"inv",
					"Inventory"
				},
				{
					"quests",
					"Quests"
				},
				{
					"fx",
					"Effects"
				},
				{
					"skills",
					"AI skills"
				},
				{
					"bio",
					"Biography"
				}
			})
			{
				sb.append("<td width=88 align=center>").append(tab[0].equals(active) ? "<font color=LEVEL>[" + tab[1] + "]</font>" : btn(tab[1], tab[0] + " " + botName, 84)).append("</td>");
			}
			sb.append("</tr></table>");
		}
		sb.append("<br1>");
		return sb;
	}

	private static void row(StringBuilder sb, int valueWidth, String label, String valueHtml)
	{
		sb.append("<tr><td width=110 valign=top><font color=808080>").append(label).append("</font></td><td width=").append(valueWidth).append(">").append(valueHtml.isEmpty() ? "&nbsp;" : valueHtml).append("</td></tr>");
	}

	private static void pager(StringBuilder sb, int w, int page, int pages, String cmdPrefix)
	{
		if (pages <= 1)
		{
			return;
		}
		sb.append("<br><table width=").append(w).append("><tr>");
		sb.append("<td width=").append((w - 100) / 2).append(" align=right>").append(page > 0 ? btn("Prev", cmdPrefix + (page - 1), 75) : "&nbsp;").append("</td>");
		sb.append("<td width=100 align=center>Page ").append(page + 1).append(" / ").append(pages).append("</td>");
		sb.append("<td width=").append((w - 100) / 2).append(">").append((page + 1) < pages ? btn("Next", cmdPrefix + (page + 1), 75) : "&nbsp;").append("</td>");
		sb.append("</tr></table>");
	}

	static void note(StringBuilder sb, int w, String note)
	{
		if ((note != null) && !note.isEmpty())
		{
			sb.append("<table width=").append(w).append("><tr><td><font color=00FF00>").append(esc(cut(t(note), 400))).append("</font></td></tr></table><br1>");
		}
	}

	private static String link(String text, String cmd)
	{
		return "<a action=\"bypass admin_aibot panel " + cmd + "\">" + text + "</a>";
	}

	private static String btn(String text, String cmd, int width)
	{
		return "<button value=\"" + text + "\" action=\"bypass admin_aibot panel " + cmd + "\"" + face(text) + ">";
	}

	private static String hpColor(int percent)
	{
		return "<font color=" + (percent >= 70 ? "00FF00" : percent >= 35 ? "FFFF00" : "FF5050") + ">" + percent + "%</font>";
	}

	/** Sends the page to the Community Board (3 x 4090 characters at most). */
	private static void send(Player gm, StringBuilder sb)
	{
		HtmlUtil.sendCBHtml(gm, finish(sb));
	}

	/**
	 * Core 07.11f: the page as it goes to the board - a page longer than {@value #MAX_HTML} characters is cut after its last whole
	 * table row before the limit and every table / row / cell still open is closed (the 06.11b cut in the middle of a tag left
	 * unclosed tables - a crash of the client's HTML layout).
	 */
	static String finish(StringBuilder sb)
	{
		String html = sb.toString();
		if (html.length() > MAX_HTML)
		{
			html = cutClosed(html, MAX_HTML - 400) + "<br><font color=808080>... (the page was too long and is cut)</font>";
		}
		return html + "</center></body></html>";
	}

	private static final Pattern TABLE_TAG = Pattern.compile("(?i)<(/?)(table|tr|td)\\b[^>]*>");

	/** The HTML cut after the last {@code </tr>} before {@code limit} with the open {@code td / tr / table} tags closed. */
	static String cutClosed(String html, int limit)
	{
		int end = html.lastIndexOf("</tr>", Math.max(0, limit - 5));
		end = end < 0 ? Math.max(0, html.lastIndexOf('>', limit) + 1) : end + 5;
		final String kept = html.substring(0, end);
		final Deque<String> open = new ArrayDeque<>();
		final Matcher m = TABLE_TAG.matcher(kept);
		while (m.find())
		{
			final String tag = m.group(2).toLowerCase(Locale.ROOT);
			if (m.group(1).isEmpty())
			{
				open.push(tag);
			}
			else
			{
				while (!open.isEmpty() && !open.pop().equals(tag))
				{
					// An unclosed inner tag is closed by its parent's end tag.
				}
			}
		}
		final StringBuilder sb = new StringBuilder(kept);
		while (!open.isEmpty())
		{
			final String tag = open.pop();
			if (tag.equals("td") && sb.toString().matches("(?s).*<td\\b[^>]*>\\s*$"))
			{
				sb.append("&nbsp;"); // Never an empty cell.
			}
			sb.append("</").append(tag).append('>');
		}
		return sb.toString();
	}

	private static boolean online(Player gm, AiBot bot)
	{
		if ((bot == null) || !bot.isSpawned() || (bot.getPlayer() == null))
		{
			gm.sendMessage("The bot is not in the game.");
			bots(gm, 0);
			return false;
		}
		return true;
	}

	private static void log(Player gm, AiBot bot, String what)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "EQUIP", "GM " + gm.getName() + " (panel): " + what);
		}
	}

	private static String doing(AiBot bot)
	{
		final String escape = bot.escapeText();
		if (!escape.isEmpty())
		{
			return escape;
		}
		final AiBehavior.Run run = bot.getGoals().behavior();
		if (run != null)
		{
			return "навык " + run.describe();
		}
		final String meet = bot.getMeet().activity();
		if (meet != null)
		{
			return meet;
		}
		return bot.getGoals().activityForPrompt();
	}

	private static String shortClass(Player p)
	{
		return p.getPlayerClass().name().toLowerCase(Locale.ROOT).replace('_', ' ');
	}

	private static String itemText(Item it)
	{
		return (it.getEnchantLevel() > 0 ? "+" + it.getEnchantLevel() + " " : "") + it.getName() + (it.getCount() > 1 ? " x" + it.getCount() : "");
	}

	/** The client's text: the bots' Russian transliterated (the NA client has no Cyrillic glyphs), as in chat. */
	private static String t(String s)
	{
		return (s == null) || !AiSocial.isTranslit() ? (s == null ? "" : s) : AiSocial.transliterate(s);
	}

	private static String esc(String s)
	{
		return s == null ? "" : s.replace("<", "&lt;").replace(">", "&gt;");
	}

	private static String cut(String s, int max)
	{
		return (s == null) || (s.length() <= max) ? (s == null ? "" : s) : s.substring(0, Math.max(1, max - 3)) + "...";
	}

	private static int parseInt(String s, int def)
	{
		try
		{
			return Integer.parseInt(s.trim().split("\\s+")[0]);
		}
		catch (Exception e)
		{
			return def;
		}
	}

	/** The text after the first {@code words} words of the command (names of skills and items have spaces). */
	private static String restAfter(String command, int words)
	{
		final String s = command.trim();
		int i = 0;
		int count = 0;
		while ((i < s.length()) && (count < words))
		{
			while ((i < s.length()) && !Character.isWhitespace(s.charAt(i)))
			{
				i++;
			}
			while ((i < s.length()) && Character.isWhitespace(s.charAt(i)))
			{
				i++;
			}
			count++;
		}
		return i >= s.length() ? "" : s.substring(i).trim();
	}
}
