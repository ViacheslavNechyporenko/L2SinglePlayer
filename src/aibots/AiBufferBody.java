/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1004 (owner 28.12): the NPC buffer in the world - the body of AiBufferStock.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.SchemeBufferTable;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.spawns.Spawn;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.mechanics.skill.Skill;

/**
 * The NPC buffer of the server (owner quiz 28.12): the project's own NPC {@value #NPC_ID} (src\datapack\stats\npcs\custom\LiveServer.xml)
 * stands beside every GM shop place while life.ini {@code NpcBuffer} is on and gives what the page "Buffer" says ({@link AiBufferStock}).
 * Its window is made here ({@link #talk}, called by the script LiveServer): the price of the page is taken for every buff - a single one
 * and a full set - in the currency of the page (owner 28.12: "the price must work everywhere"). A bot in a town with the buffer walks to
 * it and takes, for the same price, the buffs of its profession that are "for the bots" ({@link #visitFor}, {@link #visitTick}).
 * A player keeps schemes of its own ({@link #schemes}): they live in the module's file (AiBufferSchemes - the review of 28.12:
 * the core's table drops from a scheme the buffs its own list does not have and is written only at the shutdown); the schemes a
 * player had in the core's table are brought over once. The window and the payment are ours.
 * life.ini {@code Buffs2Hours} - {@link #durations}.
 */
public final class AiBufferBody
{
	private static final Logger LOGGER = Logger.getLogger(AiBufferBody.class.getName());

	/** The buffer "Thiago" of src\datapack\stats\npcs\custom\LiveServer.xml; the script LiveServer hands its window to {@link #talk}. */
	public static final int NPC_ID = 50104;
	/** The buffer stands this far from the GM shop place. */
	static final int STEP = 70;
	/** No other NPC within this of the buffer. */
	static final int CLEAR = 40;
	/** A bot in a town sees the buffer from this far. */
	static final int REACH = 4000;
	/** A bot takes its buffs from this near; a player's click from farther is refused. */
	static final int TALK = 150;
	/** One visit of a bot: at most this long. */
	static final long VISIT_MS = 90_000;
	/** Owner 28.12 ("buffs of 2 hours"): seconds. */
	static final int LONG_SECONDS = 7200;

	/** One visit of a bot to the buffer. */
	static final class Visit
	{
		final long started = System.currentTimeMillis();
	}

	/** What a bot paid the buffer in adena: the name - {the hour, the adena paid in it, no new visit before this time}. */
	private static final Map<String, long[]> PAID = new java.util.concurrent.ConcurrentHashMap<>();

	private static long[] paid(Player p, long now)
	{
		final long hour = now / 3_600_000L;
		final long[] l = PAID.computeIfAbsent(p.getName(), k -> new long[]
		{
			hour,
			0,
			0
		});
		if (l[0] != hour)
		{
			l[0] = hour;
			l[1] = 0;
		}
		return l;
	}

	private static final List<Npc> OURS = new ArrayList<>();
	private static volatile Boolean _applied;
	private static volatile Boolean _hours;
	private static volatile boolean _noTemplate;
	private static volatile String _catalog;

	private AiBufferBody()
	{
	}

	static boolean open()
	{
		return AiLife.npcBuffer();
	}

	/** AiLife after every reading of life.ini (under its lock): the work in the world goes to the thread pool, only when needed. */
	static void settingRead()
	{
		if (_hours == null)
		{
			first(AiLife.buffs2Hours());
		}
		if ((_applied == null) || (_applied != open()) || (_hours == null) || (_hours != AiLife.buffs2Hours()))
		{
			// The review of 29.12 (second look): the setting is read when the task runs, not when it was queued - switched on and off
			// at once, the first task sees "off" and puts no NPC into the world.
			ThreadPool.execute(() -> sync(open(), AiLife.buffs2Hours()));
		}
	}

	/**
	 * The review of 29.12 (third look): the first reading of life.ini is the server's start (AiBotManager.init - AiLife.init), before a
	 * bot enters the world - the skills are loaded again here and now. From the thread pool the reload ran while the bots were
	 * entering: the core clears its skill tables first, a bot that enters at that moment "has no such skill" and the core's skill
	 * check takes the skill away from it for good. A switch of the key while the server runs still goes through the pool (sync).
	 */
	private static synchronized void first(boolean hours)
	{
		if (_hours != null)
		{
			return;
		}
		try
		{
			durations(hours);
			_hours = hours;
		}
		catch (RuntimeException | LinkageError e)
		{
			LOGGER.log(Level.WARNING, "AiBuffer: cannot bring the time of the buffs to life.ini Buffs2Hours at the start", e);
		}
	}

	private static synchronized void sync(boolean open, boolean hours)
	{
		try
		{
			if ((_hours == null) || (_hours != hours))
			{
				durations(hours);
				_hours = hours;
			}
			if ((_applied == null) || (_applied != open))
			{
				if (open && (NpcData.getInstance().getTemplate(NPC_ID) == null))
				{
					// Third look: setup step 10 has not copied the datapack yet - the buffer is not "put", the next reading of
					// life.ini tries again (the warning - once).
					if (!_noTemplate)
					{
						_noTemplate = true;
						LOGGER.warning("AiBuffer: no NPC template " + NPC_ID + " on the server - run setup step 10 (it copies src\\datapack) and restart; no NPC buffer until then.");
					}
					return;
				}
				_noTemplate = false;
				if (open)
				{
					LOGGER.info("AiBuffer: life.ini NpcBuffer = true - " + spawn() + " NPC buffer(s) put beside the GM shop places, " + AiBufferStock.sold(AiBufferStock.stock()).size() + " buff(s) given (" + (AiBufferStock.custom() ? "the owner's stock" : "the default set") + ").");
				}
				else
				{
					LOGGER.info("AiBuffer: life.ini NpcBuffer = false - " + despawn() + " NPC buffer(s) taken out of the world.");
				}
				_applied = open;
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiBuffer: cannot bring the NPC buffer to life.ini", e);
		}
	}

	// ---------------------------------------------------------------- the NPC

	private static int spawn()
	{
		final NpcTemplate template = NpcData.getInstance().getTemplate(NPC_ID);
		if (template == null)
		{
			LOGGER.warning("AiBuffer: no NPC template " + NPC_ID + " on the server (setup step 10 copies src\\datapack) - no NPC buffer.");
			return 0;
		}
		final GeoEngine geo = GeoEngine.getInstance();
		int made = 0;
		for (int[] place : AiGmShop.places())
		{
			for (int side = 0; side < 4; side++)
			{
				final int[] p = AiBufferStock.beside(place, side, STEP);
				final int z = geo.hasGeo(p[0], p[1]) ? geo.getHeight(p[0], p[1], p[2]) : p[2];
				if (geo.hasGeo(p[0], p[1]) && ((Math.abs(z - p[2]) > 100) || !geo.canMoveToTarget(place[0], place[1], place[2], p[0], p[1], z, 0)))
				{
					continue;
				}
				try
				{
					final Spawn spawn = new Spawn(template);
					spawn.setXYZ(p[0], p[1], z);
					spawn.setAmount(1);
					spawn.setHeading(p[3]);
					spawn.init();
					spawn.stopRespawn();
					final Npc npc = spawn.getLastSpawn();
					if ((npc == null) || !npc.isSpawned())
					{
						continue;
					}
					if (!World.getVisibleObjectsInRange(npc, Npc.class, CLEAR).isEmpty())
					{
						npc.deleteMe(); // Another NPC stands here: the next side.
						continue;
					}
					OURS.add(npc);
					made++;
					break;
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "AiBuffer: cannot put the NPC buffer at " + p[0] + "," + p[1], e);
				}
			}
		}
		return made;
	}

	private static int despawn()
	{
		int gone = 0;
		for (Npc npc : OURS)
		{
			if (npc.isSpawned())
			{
				if (npc.getSpawn() != null)
				{
					npc.getSpawn().stopRespawn();
				}
				npc.deleteMe();
				gone++;
			}
		}
		OURS.clear();
		return gone;
	}

	// ---------------------------------------------------------------- the buffs and the payment

	/** The level the NPC casts: the line's own, else the buffer's tier - never over the highest the server has; 0 - no such skill. */
	private static int levelOf(AiBufferStock.Stock stock, AiBufferStock.Line line)
	{
		return AiBufferStock.levelOf(stock, line, SkillData.getInstance().getMaxLevel(line.id()));
	}

	private static String currencyName(int itemId)
	{
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		return t == null ? "item " + itemId : t.getName();
	}

	/** How much of the currency the character has. */
	private static long has(Player p, int currency)
	{
		return currency == AiBufferStock.ADENA ? p.getAdena() : p.getInventory().getInventoryItemCount(currency, -1);
	}

	/** Takes the price in the currency of the page; nothing to pay - true. */
	private static boolean pay(Player p, Npc npc, long amount, int currency)
	{
		if (amount <= 0)
		{
			return true;
		}
		if ((amount > Integer.MAX_VALUE) || (has(p, currency) < amount))
		{
			return false;
		}
		return currency == AiBufferStock.ADENA ? p.reduceAdena(ItemProcessType.FEE, (int) amount, npc, true) : p.destroyItemByItemId(ItemProcessType.FEE, currency, (int) amount, npc, true);
	}

	/** Casts the buffs the character has paid for. @return how many were cast */
	private static int cast(Npc npc, Player p, AiBufferStock.Stock stock, List<AiBufferStock.Sold> set)
	{
		int n = 0;
		for (AiBufferStock.Sold s : set)
		{
			final int level = levelOf(stock, stock.line(s.id()));
			final Skill skill = level > 0 ? SkillData.getInstance().getSkill(s.id(), level) : null;
			if (skill != null)
			{
				skill.applyEffects(npc, p);
				n++;
			}
		}
		return n;
	}

	// ---------------------------------------------------------------- the NPC window (the script LiveServer)

	/**
	 * A click of a player on the buffer or in its window. {@code event}: empty or "main" - the first window; "cat &lt;id&gt;" - a
	 * category; "buff &lt;skill&gt;" - one buff; "set f" / "set m" - the full set of a fighter / a mage; "schemes", "new", "edit", "add",
	 * "del", "drop", "use" - the player's own schemes ({@link #schemes}). The price is taken before the cast.
	 * @return the HTML of the window
	 */
	public static String talk(Player player, Npc npc, String event)
	{
		if ((player == null) || (npc == null) || (npc.getId() != NPC_ID))
		{
			return null;
		}
		final AiBufferStock.Stock stock = AiBufferStock.stock();
		final String cur = currencyName(stock.currency());
		final String[] cmd = event == null ? new String[0] : event.trim().split("\\s+");
		if (!open())
		{
			return "<html><title>Buffer</title><body>The buffer is closed now.</body></html>";
		}
		if ((cmd.length >= 1) && SCHEME_WORDS.contains(cmd[0]))
		{
			return schemes(player, npc, stock, cur, cmd);
		}
		if ((cmd.length == 2) && cmd[0].equals("cat"))
		{
			final AiBufferStock.Category c = AiBufferStock.category(cmd[1]);
			return c == null ? AiBufferStock.mainWindow(stock, cur, null) : category(stock, c, cur, null);
		}
		if ((cmd.length == 2) && (cmd[0].equals("buff") || cmd[0].equals("set")))
		{
			if (player.isDead() || player.isInCombat() || (player.calculateDistance3D(npc) > (TALK * 2)))
			{
				return AiBufferStock.mainWindow(stock, cur, "Come closer, out of a fight.");
			}
			if (cmd[0].equals("set"))
			{
				final List<AiBufferStock.Sold> set = AiBufferStock.fullSet(stock, cmd[1].equals("m"));
				final long price = AiBufferStock.total(set);
				if (set.isEmpty() || !pay(player, npc, price, stock.currency()))
				{
					return AiBufferStock.mainWindow(stock, cur, set.isEmpty() ? null : "Not enough " + cur + ": the set costs " + AiBufferStock.money(price) + ".");
				}
				final int n = cast(npc, player, stock, set);
				return AiBufferStock.mainWindow(stock, cur, n + " buffs for " + AiBufferStock.money(price) + " " + cur + ".");
			}
			AiBufferStock.Sold sold = null;
			try
			{
				final int id = Integer.parseInt(cmd[1]);
				sold = AiBufferStock.sold(stock).stream().filter(x -> x.id() == id).findFirst().orElse(null);
			}
			catch (NumberFormatException e)
			{
				// A made-up bypass: no buff.
			}
			if (sold == null)
			{
				return AiBufferStock.mainWindow(stock, cur, null);
			}
			final AiBufferStock.Category c = AiBufferStock.categoryOf(sold.id());
			if (!pay(player, npc, sold.price(), stock.currency()))
			{
				return category(stock, c, cur, "Not enough " + cur + ": " + AiBufferStock.money(sold.price()) + ".");
			}
			cast(npc, player, stock, List.of(sold));
			return category(stock, c, cur, null);
		}
		return AiBufferStock.mainWindow(stock, cur, null);
	}

	private static final java.util.Set<String> SCHEME_WORDS = java.util.Set.of("schemes", "new", "edit", "add", "del", "drop", "use");

	/** The schemes of the player (AiBufferSchemes): name - skill ids. The first time - what it had in the core's table comes over. */
	private static Map<String, List<Integer>> schemesOf(Player player)
	{
		final int me = player.getObjectId();
		if (!AiBufferSchemes.knows(me))
		{
			final Map<String, List<Integer>> old = SchemeBufferTable.getInstance().getPlayerSchemes(me);
			if (old != null)
			{
				for (Map.Entry<String, List<Integer>> e : old.entrySet())
				{
					final String name = AiBufferStock.schemeName(e.getKey());
					if ((name != null) && (AiBufferSchemes.schemes(me).size() < AiBufferStock.SCHEMES_MAX))
					{
						AiBufferSchemes.set(me, name, e.getValue());
					}
				}
			}
			AiBufferSchemes.touch(me);
		}
		return AiBufferSchemes.schemes(me);
	}

	/**
	 * Owner 28.12 ("make the saved schemes of a player"): "schemes" - the list; "new &lt;name&gt;" - an empty scheme; "edit &lt;name&gt;
	 * &lt;category&gt;" - its window; "add" / "del &lt;name&gt; &lt;skill&gt; &lt;category&gt;" - a buff in or out; "drop &lt;name&gt;" -
	 * the scheme away; "use &lt;name&gt;" - the price of its buffs the buffer gives now is taken, then they are cast.
	 */
	private static String schemes(Player player, Npc npc, AiBufferStock.Stock stock, String cur, String[] cmd)
	{
		final int me = player.getObjectId();
		final String name = cmd.length >= 2 ? AiBufferStock.schemeName(cmd[1]) : null;
		final boolean known = (name != null) && schemesOf(player).containsKey(name);
		String note = null;
		switch (cmd[0])
		{
			case "new" ->
			{
				if ((name == null) || (cmd.length != 2))
				{
					note = "A name is letters and digits, up to " + AiBufferStock.SCHEME_NAME_MAX + ", no spaces.";
				}
				else if (known)
				{
					note = "You have a scheme " + name + " already.";
				}
				else if (schemesOf(player).size() >= AiBufferStock.SCHEMES_MAX)
				{
					note = "No more schemes: delete one first.";
				}
				else
				{
					AiBufferSchemes.set(me, name, List.of());
					return scheme(stock, name, List.of(), AiBufferStock.CATEGORIES.get(0), cur, null);
				}
			}
			case "edit", "add", "del" ->
			{
				if (known)
				{
					final AiBufferStock.Category last = AiBufferStock.category(cmd[cmd.length - 1]);
					final AiBufferStock.Category c = last == null ? AiBufferStock.CATEGORIES.get(0) : last;
					if (!cmd[0].equals("edit") && (cmd.length == 4))
					{
						try
						{
							final int id = Integer.parseInt(cmd[2]);
							if (cmd[0].equals("del"))
							{
								AiBufferSchemes.remove(me, name, id);
							}
							else if (AiBufferStock.fits(stock, AiBufferSchemes.scheme(me, name), id))
							{
								AiBufferSchemes.add(me, name, id);
							}
							else if (AiBufferSchemes.scheme(me, name).size() >= AiBufferStock.SLOTS)
							{
								note = "The scheme is full: " + AiBufferStock.SLOTS + " buffs.";
							}
						}
						catch (NumberFormatException e)
						{
							// A made-up bypass: nothing changes.
						}
					}
					return scheme(stock, name, AiBufferSchemes.scheme(me, name), c, cur, note);
				}
			}
			case "drop" ->
			{
				if (known)
				{
					AiBufferSchemes.delete(me, name);
					note = "Scheme " + name + " is deleted.";
				}
			}
			case "use" ->
			{
				if (known)
				{
					final List<AiBufferStock.Sold> set = AiBufferStock.schemeSet(stock, AiBufferSchemes.scheme(me, name));
					final long price = AiBufferStock.total(set);
					if (set.isEmpty())
					{
						note = "Scheme " + name + " has no buffs I give now.";
					}
					else if (player.isDead() || player.isInCombat() || (player.calculateDistance3D(npc) > (TALK * 2)))
					{
						note = "Come closer, out of a fight.";
					}
					else if (!pay(player, npc, price, stock.currency()))
					{
						note = "Not enough " + cur + ": the scheme costs " + AiBufferStock.money(price) + ".";
					}
					else
					{
						note = cast(npc, player, stock, set) + " buffs of " + name + " for " + AiBufferStock.money(price) + " " + cur + ".";
					}
				}
			}
			default ->
			{
				// "schemes": the list below.
			}
		}
		return AiBufferStock.schemesWindow(stock, schemesOf(player), cur, note);
	}

	private static String scheme(AiBufferStock.Stock stock, String name, List<Integer> ids, AiBufferStock.Category c, String cur, String note)
	{
		final Map<Integer, String> names = new HashMap<>();
		final Map<Integer, Integer> levels = new HashMap<>();
		fill(stock, c, names, levels);
		return AiBufferStock.schemeWindow(stock, name, ids, c, names, levels, cur, note);
	}

	private static String category(AiBufferStock.Stock stock, AiBufferStock.Category c, String cur, String note)
	{
		final Map<Integer, String> names = new HashMap<>();
		final Map<Integer, Integer> levels = new HashMap<>();
		fill(stock, c, names, levels);
		return AiBufferStock.categoryWindow(stock, c, names, levels, cur, note);
	}

	/** The names and the levels cast of the category's buffs the server has. */
	private static void fill(AiBufferStock.Stock stock, AiBufferStock.Category c, Map<Integer, String> names, Map<Integer, Integer> levels)
	{
		for (int id : c.skills())
		{
			final int level = levelOf(stock, stock.line(id));
			final Skill skill = level > 0 ? SkillData.getInstance().getSkill(id, level) : null;
			if (skill != null)
			{
				names.put(id, skill.getName());
				levels.put(id, level);
			}
		}
	}

	// ---------------------------------------------------------------- Buffs2Hours

	/**
	 * Owner 28.12 ("a switch: buffs of 2 hours - every buff, the dances, the songs, malaria, flu; off - as on the official server"): the
	 * core's own option (Player.ini EnableModifySkillDuration + SkillDurationList, set by setup step 10) is switched in memory; on - the
	 * buffs of the catalog the list lacks (but the hero ones) are added. A skill takes its time when it is loaded: the skills are loaded
	 * again and every player online gets the new ones.
	 */
	private static void durations(boolean hours)
	{
		boolean changed = PlayerConfig.ENABLE_MODIFY_SKILL_DURATION != hours;
		if (PlayerConfig.SKILL_DURATION_LIST == null)
		{
			PlayerConfig.SKILL_DURATION_LIST = new HashMap<>();
		}
		if (hours)
		{
			for (AiBufferStock.Category c : AiBufferStock.CATEGORIES)
			{
				for (int id : c.skills())
				{
					if (!"hero".equals(c.id()) && (PlayerConfig.SKILL_DURATION_LIST.putIfAbsent(id, LONG_SECONDS) == null))
					{
						changed = true;
					}
				}
			}
		}
		PlayerConfig.ENABLE_MODIFY_SKILL_DURATION = hours;
		if (!changed)
		{
			return;
		}
		SkillData.getInstance().reload();
		int players = 0;
		for (Player p : World.getPlayers())
		{
			try
			{
				for (Skill old : new ArrayList<>(p.getAllSkills()))
				{
					final Skill fresh = SkillData.getInstance().getSkill(old.getId(), old.getLevel());
					if ((fresh != null) && (fresh != old))
					{
						p.addSkill(fresh, false);
					}
				}
				players++;
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.FINE, "AiBuffer: skills of " + p.getName() + " not renewed", e);
			}
		}
		LOGGER.info("AiBuffer: life.ini Buffs2Hours = " + hours + " - the buffs last " + (hours ? "2 hours" : "as the skills say (20 minutes, dances and songs 2)") + "; the skills loaded again, " + players + " player(s) renewed.");
	}

	// ---------------------------------------------------------------- the page

	static String catalogJson()
	{
		String c = _catalog;
		if (c != null)
		{
			return c;
		}
		final Map<Integer, String> desc = new HashMap<>();
		final Object kb = AiData.readKb("skill_desc.json");
		if ((kb instanceof Map<?, ?> m) && (m.get("skills") instanceof List<?> list))
		{
			for (Object o : list)
			{
				final String d = AiData.getString(o, "desc_max", AiData.getString(o, "desc", null));
				if (d != null)
				{
					desc.put(AiData.getInt(o, "id"), d);
				}
			}
		}
		final StringBuilder sb = new StringBuilder("{\"buffs\":[");
		boolean first = true;
		for (AiBufferStock.Category cat : AiBufferStock.CATEGORIES)
		{
			for (int id : cat.skills())
			{
				final int max = SkillData.getInstance().getMaxLevel(id);
				final Skill s = max > 0 ? SkillData.getInstance().getSkill(id, max) : null;
				if (s == null)
				{
					continue;
				}
				sb.append(first ? "" : ",").append("{\"id\":").append(id).append(",\"n\":").append(AiGmStock.quote(s.getName())).append(",\"c\":\"").append(cat.id()).append("\",\"max\":").append(max).append(",\"i\":").append(AiGmStock.quote(AiBufferStock.icon(s.getIcon()))).append(",\"d\":").append(AiGmStock.quote(desc.getOrDefault(id, ""))).append('}');
				first = false;
			}
		}
		c = sb.append("]}").toString();
		_catalog = c;
		return c;
	}

	static String stateJson()
	{
		return stateJson("");
	}

	private static String stateJson(String extra)
	{
		final AiBufferStock.Stock stock = AiBufferStock.stock();
		final StringBuilder sb = new StringBuilder("{\"ok\":true,\"open\":").append(open()).append(",\"saved\":").append(AiBufferStock.custom()).append(",\"hours2\":").append(AiLife.buffs2Hours()).append(extra);
		sb.append(",\"cur\":").append(stock.currency()).append(",\"curName\":").append(AiGmStock.quote(currencyName(stock.currency())));
		sb.append(",\"tier\":").append(stock.tier()).append(",\"slots\":").append(AiBufferStock.SLOTS).append(",\"sets\":{\"1\":").append(stock.set(1)).append(",\"2\":").append(stock.set(2)).append(",\"max\":").append(stock.set(AiBufferStock.TIER_MAX)).append("},\"cats\":[");
		boolean first = true;
		for (AiBufferStock.Category c : AiBufferStock.CATEGORIES)
		{
			final AiBufferStock.Flag f = stock.flag(c.id());
			sb.append(first ? "" : ",").append("{\"id\":\"").append(c.id()).append("\",\"ru\":").append(AiGmStock.quote(c.ru())).append(",\"on\":").append(f.on()).append(",\"bots\":").append(f.bots()).append('}');
			first = false;
		}
		sb.append("],\"lines\":[");
		first = true;
		for (int id : AiBufferStock.skills())
		{
			sb.append(first ? "" : ",").append(AiBufferStock.lineJson(stock.line(id)));
			first = false;
		}
		return sb.append("]}").toString();
	}

	/** "Save" of the page: {tier, sets: {"1", "2", "max"}, cur, cats: {id: {on, bots}}, buffs: [{id, on, bots, price, level}]} - only what changed. */
	static synchronized String save(Object body)
	{
		if (!(body instanceof Map<?, ?> m))
		{
			return "{\"ok\":false,\"error\":\"не разобрал запрос\"}";
		}
		if ((m.get("cur") instanceof Number n) && (ItemData.getInstance().getTemplate(n.intValue()) == null))
		{
			return "{\"ok\":false,\"error\":\"на сервере нет предмета с id " + n.intValue() + " - валюта не изменена, ничего не сохранено\"}";
		}
		final List<Long> refused = new ArrayList<>();
		final AiBufferStock.Stock stock = AiBufferStock.saved(AiBufferStock.stock(), m.get("cats") instanceof Map<?, ?> cm ? cm : null, m.get("buffs") instanceof List<?> l ? l : null, m.get("tier"), m.get("sets"), m.get("cur"), refused);
		try
		{
			final Path file = AiBufferStock._file;
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, AiBufferStock.json(stock), StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiBuffer: cannot write " + AiBufferStock._file, e);
			return "{\"ok\":false,\"error\":\"не записал файл buffer.json\"}";
		}
		final List<Integer> before = botIds(AiBufferStock.stock());
		AiBufferStock.set(stock);
		AiShopNews.tell("NPC buffer", before, botIds(stock), id -> SkillData.getInstance().getSkill(id, 1) == null ? null : SkillData.getInstance().getSkill(id, 1).getName());
		return stateJson(",\"refused\":" + refused);
	}

	/** The buffs the NPC gives to the bots now. */
	private static List<Integer> botIds(AiBufferStock.Stock stock)
	{
		final List<Integer> out = new ArrayList<>();
		for (AiBufferStock.Sold s : AiBufferStock.sold(stock))
		{
			if (s.bots())
			{
				out.add(s.id());
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- a bot at the buffer

	/** The buffs of its profession the bot lacks that the buffer gives to bots: slot - the skill. */
	private static Map<AiBuffs.Slot, AiBufferStock.Sold> offer(Player p, AiBufferStock.Stock stock)
	{
		final Map<AiBuffs.Slot, AiBufferStock.Sold> out = new LinkedHashMap<>(); // The review of 29.12 (second look): the caller's one reading of the stock - its prices go with its currency.
		final AiBuffs.Profile pr = AiBuffs.profileOf(p);
		final boolean longBuffs = AiLife.buffs2Hours();
		final int room = AiBufferStock.room(Integer.MAX_VALUE, p.getStat().getMaxBuffCount(), p.getEffectList().getBuffCount() + p.getEffectList().getDanceCount());
		int fresh = 0;
		for (AiBuffs.Slot slot : pr.wants())
		{
			// The review of 28.12: no buff over the free places - it would push the oldest one out. The review of 29.12: a buff that is
			// on the bot and runs out is renewed in its own place - it needs no free one.
			if ((fresh >= room) && !AiBuffs.wornSlot(p, slot))
			{
				continue;
			}
			final AiBuffs.Buff b = slot.buff();
			// Owner 28.12: with the official times a bot does not run for the dances and songs of two minutes.
			if ((b == null) || (b.songOrDance() && !longBuffs) || (b.consent() && !AiBuffs.botConsents(p)) || !AiBuffs.allowed(pr, slot, p) || AiBuffs.hasSlot(p, slot))
			{
				continue;
			}
			for (int id : slot.ids)
			{
				final AiBufferStock.Sold s = AiBufferStock.forBot(stock, id);
				if ((s != null) && (SkillData.getInstance().getMaxLevel(id) > 0))
				{
					out.put(slot, s);
					fresh += AiBuffs.wornSlot(p, slot) ? 0 : 1;
					break;
				}
			}
		}
		return out;
	}

	/**
	 * The review of 29.12 ("the full set is bought past the rules"): the set as this bot takes it - by the same rules as one buff
	 * ({@link #offer}): no songs and dances of two minutes with the official times, no Berserker Spirit for a tank, nothing its
	 * profession does not take. The price is counted by what is left.
	 */
	private static List<AiBufferStock.Sold> setFor(Player p, List<AiBufferStock.Sold> set)
	{
		final AiBuffs.Profile pr = AiBuffs.profileOf(p);
		final boolean longBuffs = AiLife.buffs2Hours();
		final List<AiBufferStock.Sold> out = new ArrayList<>();
		for (AiBufferStock.Sold s : set)
		{
			AiBuffs.Slot slot = null;
			for (AiBuffs.Slot k : AiBuffs.Slot.values())
			{
				for (int id : k.ids)
				{
					slot = id == s.id() ? k : slot;
				}
			}
			final AiBuffs.Buff b = slot == null ? null : slot.buff();
			if ((b != null) && ((b.songOrDance() && !longBuffs) || (b.consent() && !AiBuffs.botConsents(p)) || !AiBuffs.allowed(pr, slot, p)))
			{
				continue;
			}
			out.add(s);
		}
		return out;
	}

	/**
	 * What a bot spends at the buffer now: in adena - the part of its buff budget its money and its greed allow
	 * (AiBufferStock.botAllowance; the rest it looks for at the players' shops); of another currency - what the guards leave it,
	 * one full set an hour at most (AiBufferStock.otherAllowance; the review of 29.12, third look).
	 */
	private static long purse(AiBot bot, Player p, int currency)
	{
		final long now = System.currentTimeMillis();
		if (currency != AiBufferStock.ADENA)
		{
			final AiBufferStock.Stock stock = AiBufferStock.stock();
			return AiBufferStock.left(AiBufferStock.otherAllowance(has(p, currency), kept(p, currency), stock.set(stock.tier())), paid(p, now)[1]);
		}
		final int roll = Math.floorMod((p.getObjectId() * 31) + (int) (now / 3_600_000L), 100);
		return AiBufferStock.left(AiBufferStock.botAllowance(p.getAdena(), AiBuffs.budget(p), AiBuffs.greedOf(bot), roll), paid(p, now)[1]); // One limit for the hour, not a new one at every visit.
	}

	/**
	 * Third look: how many pieces of the currency in the bot's bag are not its own to spend - a live player's order and the
	 * crystals owed to him (AiCrystal), the crystals kept for the Luxury Shop (AiMarket.luxuryKept), a thing of the clan
	 * (AiClanStock.heldForClan), the reserve of ancient adena (AiSignsMammon.AA_RESERVE).
	 */
	private static long kept(Player p, int currency)
	{
		long kept = AiCrystal.owes(p.getName(), currency) + AiMarket.luxuryKept(p).getOrDefault(currency, 0) + (currency == AiSignsRules.ANCIENT_ADENA ? AiSignsMammon.AA_RESERVE : 0);
		final java.util.Set<Integer> clan = AiClanStock.heldForClan(p);
		for (Item item : p.getInventory().getItems())
		{
			if ((item.getId() == currency) && (AiCrystal.held(item.getObjectId()) || clan.contains(item.getObjectId())))
			{
				kept += item.getCount();
			}
		}
		return kept;
	}

	private static Npc near(Player p)
	{
		return AiSocial.findNpc(p, REACH, n -> (n.getId() == NPC_ID) && n.isSpawned() && !n.isAlikeDead());
	}

	/** AiBuffs.shop: the buffer is on, stands in this town and has something for the bot it can pay - a visit begins. */
	static Visit visitFor(AiBot bot, Player p)
	{
		if (!open() || (p == null) || !p.isInsideZone(ZoneId.PEACE) || p.isInCombat() || (System.currentTimeMillis() < paid(p, System.currentTimeMillis())[2]) || (near(p) == null))
		{
			return null;
		}
		final AiBufferStock.Stock stock = AiBufferStock.stock();
		final long money = purse(bot, p, stock.currency());
		for (AiBufferStock.Sold s : offer(p, stock).values())
		{
			if (s.price() <= money)
			{
				return new Visit();
			}
		}
		return null;
	}

	/**
	 * One tick of a visit: walk up to the buffer, then take the buffs the purse pays, in the order of the profession.
	 * @return {@code true} - the visit goes on (the bot is held), {@code false} - over
	 */
	static boolean visitTick(AiBot bot, Player p, Visit visit)
	{
		if ((visit == null) || (p == null) || p.isDead() || !open())
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final Npc npc = near(p);
		if (npc == null)
		{
			return false;
		}
		if (p.calculateDistance3D(npc) > TALK)
		{
			if ((now - visit.started) > VISIT_MS)
			{
				// The review of 28.12: the buffer was not reached - no new try at once, again and again; the sellers meanwhile.
				paid(p, now)[2] = now + AiBufferStock.UNREACHED_MS;
				if (AiDebugLog.on(bot.getName()))
				{
					AiDebugLog.log(bot.getName(), "BUFFS", "NPC BUFFER not reached in " + (VISIT_MS / 1000) + " s - no new visit for " + (AiBufferStock.UNREACHED_MS / 60_000) + " min");
				}
				return false;
			}
			bot.getMove().goNpc(npc, TALK - 30, "идёт к баферу за бафами");
			return true;
		}
		final AiBufferStock.Stock stock = AiBufferStock.stock();
		long purse = purse(bot, p, stock.currency());
		long paid = 0;
		int taken = 0;
		// Owner 28.12: the whole set at once when most of it is missing; then (and otherwise) the buffs it still lacks, one by one.
		final List<AiBufferStock.Sold> set = setFor(p, AiBufferStock.botSet(stock, AiGroup.isMystic(p)));
		final long setPrice = AiBufferStock.total(set);
		if (AiBufferStock.takesSet(offer(p, stock).size(), p.getEffectList().getBuffCount() + p.getEffectList().getDanceCount(), set.size(), setPrice, purse) && pay(p, npc, setPrice, stock.currency()))
		{
			taken += cast(npc, p, stock, set);
			purse -= setPrice;
			paid += setPrice;
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "BUFFS", "NPC BUFFER the full set of " + set.size() + " for " + setPrice);
			}
		}
		for (AiBufferStock.Sold s : offer(p, stock).values())
		{
			if ((s.price() > purse) || !pay(p, npc, s.price(), stock.currency()))
			{
				continue;
			}
			taken += cast(npc, p, stock, List.of(s));
			purse -= s.price();
			paid += s.price();
		}
		if (paid > 0)
		{
			paid(p, now)[1] += paid; // Third look: the hour's limit counts whatever the currency is.
		}
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "BUFFS", "NPC BUFFER took " + taken + " buff(s) for " + paid + " (" + currencyName(stock.currency()) + "), " + purse + " left of this hour's limit");
		}
		if (taken > 0)
		{
			bot.getBuffs().boughtAtNpc(); // The review of 29.12: counted as a purchase - the outing is not put off as "no buffs got".
			bot.event("buffs", "взял" + bot.getPersona().g("", "а") + " у бафера бафов: " + taken + (paid > 0 ? ", за " + paid + " (" + currencyName(stock.currency()) + ")" : ", бесплатно"));
		}
		return false;
	}
}
