/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0143 (owner quiz 25.12): the dungeon lab - test characters for the catacombs and necropolises, made and led only by the buttons
 * of its page (nothing starts by itself): one bot or a group, level, gear and supplies, the place, "everybody back to the start",
 * the showcase mode of the GM, the facts of the timeline.
 * Body file: core calls are allowed here - this is a test tool, its gifts go only to its own bots (names "Dl...").
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.geoengine.GeoEngine;

/**
 * The lab's hands (ARCHITECTURE 18zzzzg). The family: {@link AiDungeonLabState} (the record), {@link AiDungeonLabLog} (the timeline),
 * {@link AiDungeonLabDrive} (what a started group does), {@link AiDungeonLabApi} (the page, Claude's control, the chat bridge);
 * outside the family only {@code AiDungeonLab.*} is called.
 * <p>
 * Rules. A lab bot is cut off from the living world like the bots of the other labs ({@link AiCraftLab#isLab}); it never lives a bot's
 * own life (trips, quests, market, clan) - {@link #tick} holds it; a dead one lies until the owner's "to the start"; its gifts
 * (level, class, gear, supplies) are a test tool's and go to names of the lab only.
 */
final class AiDungeonLab
{
	private static final Logger LOGGER = Logger.getLogger(AiDungeonLab.class.getName());
	static final long TICK_MS = 500;
	/** The supplies of a new bot: the kit of the quest lab (HP potions 50, scrolls 2, shots 1 000, arrows 2 000) taken so many times. */
	static final int KIT_TIMES = 5;
	/** Mana potions of every lab bot (first raid run 27.12: both healers stood at 3 % MP). */
	static final int KIT_MANA = 60;
	/** A fact line of a bot not more often than this while only its numbers drift (ms); a change of target, cast, death - at once. */
	static final long FACT_QUIET_MS = 2_000;
	/** Monsters "on" a bot are looked for this far. */
	static final int ON_ME_RANGE = 1_800;
	/** The name Claude's lines bear in the game chat. */
	static final String CLAUDE = "Claude";

	/** What the lab remembers about a bot in the world (memory only). */
	static final class Live
	{
		volatile AiAgentRun run;
		String fact = "";
		long factAt;
		int factX;
		int factY;
		volatile boolean deadSaid;
		volatile String note = "";
	}

	private static final Map<String, Live> LIVE = new ConcurrentHashMap<>();
	/** The groups the owner started (memory only: after a restart everybody stands). */
	private static final Set<Integer> STARTED = ConcurrentHashMap.newKeySet();
	private static volatile ScheduledFuture<?> _task;
	/** The GM in the showcase mode (monsters do not see him), "" - none. */
	static volatile String _showcase = "";

	private AiDungeonLab()
	{
	}

	// ---------------------------------------------------------------- the facade

	/** A bot of the dungeon lab (a name the lab gave). */
	static boolean is(String name)
	{
		return AiDungeonLabState.is(name);
	}

	/** Server start: the record, the tick. Nothing acts: every group stands until its button. */
	static void init()
	{
		AiDungeonLabState.load();
		AiLateWrite.start(); // The review of 29.12: the state files changed from a bot's tick are written by a background thread.
		if (_task == null)
		{
			_task = ThreadPool.scheduleAtFixedRate(AiDungeonLab::pulse, 5_000, TICK_MS);
		}
		AiDungeonLabLog.add("SYS", "", "the dungeon lab is up: " + AiDungeonLabState.bots().size() + " bot(s), " + AiDungeonLabState.rooms().size() + " room(s); every group stands");
	}

	/** AiDebugLog: a debug line of a lab bot - what it meant to do. The state line of every tick is not kept (the facts cover it). */
	static void intent(String who, String category, String message)
	{
		if (!"STATE".equals(category))
		{
			AiDungeonLabLog.add("INTENT", who, category + ": " + message);
		}
	}

	/** AiBot.tick: a lab bot never lives the life of the world's bots. */
	static boolean tick(AiBot bot, Player me)
	{
		if (!is(bot.getName()))
		{
			return false;
		}
		try
		{
			AiDungeonLabDrive.botTick(bot, me);
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiDungeonLab: tick of " + bot.getName(), e);
			AiDungeonLabLog.add("SYS", bot.getName(), "tick exception " + e);
		}
		return true;
	}

	/** AiBot.onDeath: a lab bot lies where it fell until the owner's "to the start" (a party mate's resurrection is accepted). */
	static boolean onDeath(AiBot bot, String killer)
	{
		if (!is(bot.getName()))
		{
			return false;
		}
		final Player p = bot.getPlayer();
		bot.getHunt().labDeath();
		final Live live = live(bot.getName());
		final AiAgentRun run = live.run;
		if (run != null)
		{
			synchronized (run)
			{
				run.leave();
			}
		}
		live.deadSaid = true;
		AiDungeonLabLog.add("FACT", bot.getName(), "DIED, killed by " + killer + "; on it: " + onIt(p) + "; lies until the owner's reset", p == null ? 0 : p.getX(), p == null ? 0 : p.getY(), p == null ? 0 : p.getZ());
		return true;
	}

	static Live live(String name)
	{
		return LIVE.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> new Live());
	}

	static boolean started(int group)
	{
		return AiLife.debugLabs() && STARTED.contains(group); // ADR-0144: with life.ini DebugLabs = false every group stands.
	}

	static String showcase()
	{
		return _showcase;
	}

	static AiBot botOf(String name)
	{
		final AiBot bot = AiBotManager.getInstance().getBot(name);
		return (bot != null) && bot.isSpawned() && (bot.getPlayer() != null) ? bot : null;
	}

	// ---------------------------------------------------------------- create, delete

	/** The classes a lab bot may be: every profession of the core's list (1st - 3rd), by id. */
	static List<PlayerClass> classes()
	{
		final List<PlayerClass> out = new ArrayList<>();
		for (PlayerClass pc : PlayerClass.values())
		{
			if ((pc.level() >= 1) && (pc.level() <= 3) && (AiCareer.baseOf(pc.getId()) >= 0))
			{
				out.add(pc);
			}
		}
		return out;
	}

	/**
	 * A new bot by the page's form. The record is made at once (the name is the answer), the character - by the server's own thread.
	 * @param grade the grade of its gear, 0 No grade .. 5 S, -1 - the grade of its level
	 * @param supplies extra items, id -> count (on top of the potions, scrolls, shots and arrows)
	 * @return the name, or "!" + the reason
	 */
	static String create(int classId, int level, int grade, int enchant, int group, Map<Integer, Integer> supplies)
	{
		final PlayerClass pc = PlayerClass.getPlayerClass(classId);
		if ((pc == null) || (pc.level() < 1) || (AiCareer.baseOf(classId) < 0))
		{
			return "!no such profession: " + classId;
		}
		for (Map.Entry<Integer, Integer> e : supplies.entrySet())
		{
			if (ItemData.getInstance().getTemplate(e.getKey()) == null)
			{
				return "!no item " + e.getKey();
			}
			if ((e.getValue() < 1) || (e.getValue() > 1_000_000))
			{
				return "!count of item " + e.getKey() + " must be 1..1000000";
			}
		}
		final StringBuilder why = new StringBuilder();
		final AiDungeonLabState.Spec spec = AiDungeonLabState.add(classId, pc.name(), level, grade, enchant, group, supplies, why);
		if (spec == null)
		{
			return "!" + why;
		}
		ThreadPool.execute(() -> make(spec));
		return spec.name();
	}

	private static void make(AiDungeonLabState.Spec spec)
	{
		final String name = spec.name();
		try
		{
			if (CharInfoTable.getInstance().getIdByName(name) > 0)
			{
				AiDungeonLabLog.add("SYS", name, "NOT created: the name is taken by another character");
				AiDungeonLabState.retire(name);
				AiDungeonLabState.deleted(name);
				return;
			}
			final AiDungeonLabState.Group g = AiDungeonLabState.group(spec.group());
			final Location where = startOf(g, 0);
			final String result = AiBotManager.getInstance().spawnBot(name, AiCareer.baseOf(spec.classId()), where, spec.classId());
			final AiBot bot = AiBotManager.getInstance().getBot(name);
			final Player p = bot == null ? null : bot.getPlayer();
			if (p == null)
			{
				AiDungeonLabLog.add("SYS", name, "NOT created: " + result);
				AiDungeonLabState.retire(name);
				AiDungeonLabState.deleted(name);
				return;
			}
			p.setPlayerClass(spec.classId());
			p.setBaseClass(spec.classId());
			final long need = ExperienceData.getInstance().getExpForLevel(spec.level()) - p.getExp();
			if (need > 0)
			{
				p.addExpAndSp(need, 0);
			}
			p.giveAvailableSkills(false, true, true);
			p.rewardSkills();
			final int kitLines = dress(bot, p, spec);
			if (where != null)
			{
				bot.placeAt(where);
				p.setIn7sDungeon((g != null) && !g.dungeon.isEmpty());
			}
			p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
			p.setCurrentCp(p.getMaxCp());
			p.storeMe();
			p.broadcastUserInfo();
			AiDungeonLabLog.add("SYS", name, "created: " + p.getPlayerClass() + " Lv " + p.getLevel() + ", " + kitLines + " kit line(s)" + (spec.enchant() > 0 ? " +" + spec.enchant() : "") + ", group " + spec.group(), p.getX(), p.getY(), p.getZ());
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiDungeonLab: cannot create " + name, e);
			AiDungeonLabLog.add("SYS", name, "NOT created: " + e);
		}
	}

	/** The gear of the grade (or of the level), enchanted, the default supplies and the owner's extra ones; the best is put on. */
	private static int dress(AiBot bot, Player p, AiDungeonLabState.Spec spec)
	{
		final AiBrain.Profile profile = AiSocial.profile(p);
		final List<int[]> kit = spec.grade() < 0 ? AiQuestLab.kitFor(profile, p.getLevel()) : AiQuestLab.kitFor(profile, p.getLevel(), spec.grade());
		final Map<Integer, Integer> items = new LinkedHashMap<>();
		for (int[] line : kit)
		{
			final AiData.Gear gear = AiData.getGear(line[0]);
			final int count = gear != null ? line[1] : line[1] * KIT_TIMES; // Potions, scrolls, shots, arrows: a long evening of tries.
			items.merge(line[0], count, Math::max);
		}
		// First raid run 27.12 (owner: "why did they go without resurrection scrolls?"): every lab bot carries them and mana potions.
		items.merge(AiRevive.RES_SCROLL, AiRevive.RES_CARRY, Math::max);
		items.merge(AiBrain.MANA_POTION, KIT_MANA, Math::max);
		spec.supplies().forEach((id, count) -> items.merge(id, count, Integer::sum));
		for (Map.Entry<Integer, Integer> e : items.entrySet())
		{
			p.addItem(ItemProcessType.REWARD, e.getKey(), e.getValue(), p, false);
		}
		if (spec.enchant() > 0)
		{
			for (Item item : p.getInventory().getItems())
			{
				if ((item.isWeapon() || item.isArmor()) && !item.isEquipped() && (AiData.getGear(item.getId()) != null))
				{
					item.setEnchantLevel(spec.enchant());
					item.updateDatabase();
				}
			}
		}
		bot.equipBestNow();
		return items.size();
	}

	/** More supplies to a bot that exists (the page): item id -> count. */
	static String give(String name, Map<Integer, Integer> supplies)
	{
		final AiBot bot = is(name) ? botOf(name) : null;
		if (bot == null)
		{
			return "no such lab bot in the world";
		}
		for (Map.Entry<Integer, Integer> e : supplies.entrySet())
		{
			if ((ItemData.getInstance().getTemplate(e.getKey()) == null) || (e.getValue() < 1) || (e.getValue() > 1_000_000))
			{
				return "bad item or count: " + e.getKey() + " x" + e.getValue();
			}
		}
		final Player p = bot.getPlayer();
		ThreadPool.execute(() ->
		{
			supplies.forEach((id, count) -> p.addItem(ItemProcessType.REWARD, id, count, p, false));
			bot.equipBestNow();
			AiDungeonLabLog.add("SYS", name, "given: " + supplies);
		});
		return null;
	}

	/** The bot is deleted for good (the character, its memory). Only a name of the lab passes - the deletion cannot be undone. */
	static String remove(String name)
	{
		if (!is(name))
		{
			return "not a bot of the dungeon lab";
		}
		final AiDungeonLabState.Spec spec = AiDungeonLabState.bot(name);
		final String real = spec != null ? spec.name() : name;
		AiDungeonLabState.retire(real);
		ThreadPool.execute(() -> removeNow(real));
		return null;
	}

	private static boolean removeNow(String name)
	{
		if (!is(name))
		{
			return false;
		}
		final long since = System.currentTimeMillis();
		try
		{
			LIVE.remove(name.toLowerCase(Locale.ROOT));
			final AiBotManager manager = AiBotManager.getInstance();
			final AiBot alive = manager.getBot(name);
			if ((alive != null) && (alive.getPlayer() != null) && alive.getPlayer().isInParty())
			{
				AiSocial.leaveParty(alive.getPlayer());
			}
			if ((alive == null) && (CharInfoTable.getInstance().getIdByName(name) > 0))
			{
				manager.spawnBot(name, -1, null);
			}
			if (manager.getBot(name) != null)
			{
				AiDungeonLabLog.add("SYS", name, manager.deleteBot(name, "dungeon lab"));
			}
			final boolean gone = CharInfoTable.getInstance().getIdByName(name) <= 0;
			AiQuestLab.forgetMemory(name, since);
			if (gone)
			{
				AiDungeonLabState.deleted(name);
			}
			return gone;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiDungeonLab: cannot delete " + name, e);
			AiDungeonLabLog.add("SYS", name, "NOT deleted: " + e);
			return false;
		}
	}

	// ---------------------------------------------------------------- place, start, stop, reset

	/**
	 * The start point of a group for its n-th member, {@code null} - no start is set. ADR-1001 (owner 26.12, confirmed 27.12: "to
	 * the start puts everybody into one point - put them as a fan"): the first stands on the point, the others around it
	 * ({@link AiDungeonLabTactic#fan}); a place the point has no straight walk to (a wall of a corridor) is the point itself.
	 */
	static Location startOf(AiDungeonLabState.Group g, int n)
	{
		if ((g == null) || ((g.start[0] == 0) && (g.start[1] == 0)))
		{
			return null;
		}
		final int[] d = AiDungeonLabTactic.fan(n);
		final int x = g.start[0] + d[0];
		final int y = g.start[1] + d[1];
		final GeoEngine geo = GeoEngine.getInstance();
		final boolean free = (n == 0) || !geo.hasGeo(x, y) || geo.canMoveToTarget(g.start[0], g.start[1], g.start[2], x, y, g.start[2], 0);
		return free ? new Location(x, y, g.start[2]) : new Location(g.start[0], g.start[1], g.start[2]);
	}

	/** A dungeon by its name, {@code null} - none. */
	static AiSignsRules.Dungeon dungeon(String name)
	{
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			if (d.name().equalsIgnoreCase(name))
			{
				return d;
			}
		}
		return null;
	}

	/** The owner's "start": the group acts by its behaviour from now on. */
	static String start(int group)
	{
		final AiDungeonLabState.Group g = AiDungeonLabState.group(group);
		if (g == null)
		{
			return "no group " + group;
		}
		if (!_showcase.isEmpty())
		{
			return "the showcase mode is on - switch it off first";
		}
		if (((g.mode == AiDungeonLabState.Mode.SWEEP) || (g.mode == AiDungeonLabState.Mode.TRAIN)) && g.rooms.size() < 2)
		{
			return g.mode + " needs at least two rooms of the group (the first is its place, the others - where it goes)";
		}
		if ((g.mode == AiDungeonLabState.Mode.TRAIN) && g.puller.isEmpty())
		{
			return "TRAIN needs a puller";
		}
		if ((g.mode == AiDungeonLabState.Mode.AUTO) && g.rooms.isEmpty())
		{
			return "AUTO needs the rooms of the group, in the order it walks them";
		}
		AiDungeonLabState.progress(group, 0, 0, "", 0);
		AiDungeonLabOwner.fillMobs(); // ADR-1001: a room without its monsters written takes them from the core's spawns - the level rule reads them.
		AiDungeonLabDrive.opens(group); // ADR-1001: what the group remembers of its walk (the puller, the pull point, the mana of a pull) begins anew.
		STARTED.add(group);
		AiDungeonLabLog.add("SYS", "group " + group, "START: " + g.mode + ", rooms " + g.rooms + (g.mode == AiDungeonLabState.Mode.TRAIN ? ", puller " + g.puller : ""));
		return null;
	}

	/** The owner's "stop": everybody of the group stands where it is (hits back only). */
	static String stop(int group)
	{
		STARTED.remove(group);
		RAID_FIGHT.remove(group);
		RAID_BUFF.remove(group);
		for (AiDungeonLabState.Spec s : AiDungeonLabState.members(group))
		{
			calm(s.name());
		}
		AiDungeonLabLog.add("SYS", "group " + group, "STOP: everybody stands");
		return null;
	}

	private static void calm(String name)
	{
		final Live live = live(name);
		final AiAgentRun run = live.run;
		if (run != null)
		{
			synchronized (run)
			{
				run.order(List.of());
			}
		}
		final AiBot bot = botOf(name);
		if (bot != null)
		{
			bot.getHunt().labRoomOff();
			bot.stopHunting();
			bot.getMove().reset();
		}
	}

	/**
	 * The owner's "everybody to the start": the group stops, the dead rise, everybody is full and stands at the start point in one
	 * party. Without a start point everybody rises where it is.
	 */
	static String reset(int group)
	{
		final AiDungeonLabState.Group g = AiDungeonLabState.group(group);
		if (g == null)
		{
			return "no group " + group;
		}
		STARTED.remove(group);
		RAID_FIGHT.remove(group);
		RAID_BUFF.remove(group);
		AiDungeonLabState.progress(group, 0, 0, "", 0);
		ThreadPool.execute(() -> resetNow(g));
		return null;
	}

	private static void resetNow(AiDungeonLabState.Group g)
	{
		try
		{
			final List<AiBot> bots = new ArrayList<>();
			int n = 0;
			for (AiDungeonLabState.Spec s : AiDungeonLabState.members(g.id))
			{
				calm(s.name());
				final AiBot bot = botOf(s.name());
				if (bot == null)
				{
					continue;
				}
				final Player p = bot.getPlayer();
				bot.getCombat().abandon("dungeon lab: to the start");
				bot.getHunt().labDeath();
				if (p.isDead())
				{
					p.doRevive();
				}
				p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
				p.setCurrentCp(p.getMaxCp());
				final Location where = startOf(g, n++);
				if (where != null)
				{
					bot.placeAt(where);
					p.setIn7sDungeon(!g.dungeon.isEmpty());
				}
				live(s.name()).deadSaid = false;
				bots.add(bot);
			}
			party(g, bots);
			AiDungeonLabLog.add("SYS", "group " + g.id, "RESET: " + bots.size() + " bot(s) alive, full" + (startOf(g, 0) == null ? ", where they were (no start point)" : ", at the start " + g.start[0] + "," + g.start[1] + "," + g.start[2]), g.start[0], g.start[1], g.start[2]);
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiDungeonLab: reset of group " + g.id, e);
			AiDungeonLabLog.add("SYS", "group " + g.id, "RESET failed: " + e);
		}
	}

	/** One party of the group: its leader is the first bot that is not the puller of a train (the others follow the leader). */
	private static void party(AiDungeonLabState.Group g, List<AiBot> bots)
	{
		if (bots.size() < 2)
		{
			return;
		}
		AiBot leader = null;
		for (AiBot b : bots)
		{
			if (!b.getName().equalsIgnoreCase(g.puller))
			{
				leader = b;
				break;
			}
		}
		if (leader == null)
		{
			leader = bots.get(0);
		}
		final Player lp = leader.getPlayer();
		if (lp.isInParty() && !lp.getParty().isLeader(lp))
		{
			AiSocial.leaveParty(lp);
		}
		final long now = System.currentTimeMillis();
		for (AiBot b : bots)
		{
			final Player p = b.getPlayer();
			if (b == leader)
			{
				continue;
			}
			if (p.isInParty() && (p.getParty() != lp.getParty()))
			{
				AiSocial.leaveParty(p);
			}
			if (!p.isInParty())
			{
				final String refused = AiSocial.acceptPartyInvite(p, lp);
				if (refused != null)
				{
					AiDungeonLabLog.add("SYS", b.getName(), "not in the party: " + refused);
					continue;
				}
			}
			b.getGroup().startContract(p, now);
		}
		leader.getGroup().startContract(lp, now);
	}

	// ---------------------------------------------------------------- the raid lab's side (AiRaidLab)

	/** A live GM by name, or the only one in the game ({@code null} - none). */
	static Player gm(String name)
	{
		return AiDungeonLabOwner.gm(name);
	}

	/** A line of the raid lab in the one timeline of both labs (kind RAID). */
	static long note(String who, String text, int x, int y, int z)
	{
		return AiDungeonLabLog.add("RAID", who, text, x, y, z);
	}

	/** The experience of every lab bot in the world now (the raid lab tells the gain of a fight). */
	static Map<String, Long> expNow()
	{
		final Map<String, Long> out = new LinkedHashMap<>();
		for (AiDungeonLabState.Spec s : AiDungeonLabState.bots())
		{
			final AiBot bot = botOf(s.name());
			if (bot != null)
			{
				out.put(s.name(), bot.getPlayer().getExp());
			}
		}
		return out;
	}

	/**
	 * The raid lab's "squad to me": the group's start is where the GM stands, no dungeon, it acts only by commands (MANUAL), then
	 * the usual "everybody to the start" - alive, full, one party.
	 * @return {@code null}, or why not
	 */
	/** ADR-0144: the raid boss a started group fights by itself (the owner's "В бой"); in memory only - after a restart everybody stands. */
	private static final Map<Integer, Npc> RAID_FIGHT = new ConcurrentHashMap<>();

	/** ADR-0144 (owner 27.12: "forbid them the mana potions in this fight"): the groups whose bots drink no mana potion; in memory only. */
	private static final Set<Integer> NO_MANA = ConcurrentHashMap.newKeySet();

	/** The owner's switch: the bots of the group drink mana potions ({@code allowed}) or not. */
	static String manaPotions(int group, boolean allowed)
	{
		if (AiDungeonLabState.group(group) == null)
		{
			return "no group " + group;
		}
		if (allowed ? NO_MANA.remove(group) : NO_MANA.add(group))
		{
			AiDungeonLabLog.add("SYS", "group " + group, "mana potions: " + (allowed ? "allowed" : "FORBIDDEN (the owner's switch; until it is switched back or the server restarts)"));
		}
		return null;
	}

	/** @return this group's bots drink no mana potion now */
	static boolean noManaGroup(int group)
	{
		return NO_MANA.contains(group);
	}

	/** @return a lab bot of a group with the mana potions forbidden (AiRaid.drinkMana); anybody else - {@code false} */
	static boolean noMana(String name)
	{
		if (NO_MANA.isEmpty() || !is(name))
		{
			return false;
		}
		final AiDungeonLabState.Spec spec = AiDungeonLabState.bot(name);
		return (spec != null) && NO_MANA.contains(spec.group());
	}

	/**
	 * ADR-0144 (owner 27.12: "somebody fell - raise him at once: the mages and whoever is free, not the melee"): a lab's bot of a group
	 * in its ordered raid fight that is not a melee fighter - it resurrects in the fight, a monster on it or not (AiRevive.resTick).
	 */
	static boolean raidReviver(Player me)
	{
		if (RAID_FIGHT.isEmpty() || (me == null) || !is(me.getName()))
		{
			return false;
		}
		final AiDungeonLabState.Spec spec = AiDungeonLabState.bot(me.getName());
		if ((spec == null) || !RAID_FIGHT.containsKey(spec.group()))
		{
			return false;
		}
		return !front(me) && (AiTactics.role(me) != AiTactics.Role.DAGGER);
	}

	/** @return the front line of a raid squad: a tank or a warrior - the ones the boss must be on before the others hit (owner 27.12) */
	static boolean front(Player p)
	{
		final AiTactics.Role role = AiTactics.role(p);
		return (role == AiTactics.Role.TANK) || (role == AiTactics.Role.WARRIOR);
	}

	/** ADR-0144 (owner 27.12): the squad buffs itself before the fight at most this long - then it fights with what it has, and says so. */
	static final long RAID_BUFF_MS = 180_000;
	/** Group -> the end of its buffing before the ordered fight; no entry - the buffing is over (or there is no fight). */
	private static final Map<Integer, Long> RAID_BUFF = new ConcurrentHashMap<>();

	/** @return the group still buffs itself before its ordered fight */
	static boolean raidBuffing(int group)
	{
		return RAID_BUFF.containsKey(group);
	}

	/** @return the time of the buffing is out */
	static boolean raidBuffLate(int group)
	{
		final Long until = RAID_BUFF.get(group);
		return (until != null) && (System.currentTimeMillis() > until);
	}

	/** The buffing before the fight is over, once: {@code missing} - what did not land ({@code null} - everybody has everything). */
	static void raidBuffed(int group, String missing)
	{
		if (RAID_BUFF.remove(group) != null)
		{
			AiDungeonLabLog.add("RAID", "group " + group, missing == null ? "BUFFS COMPLETE: everybody has every buff of the squad - the fight starts" : "BUFFS NOT COMPLETE: " + missing + " - the fight starts without it");
		}
	}

	/** ADR-0144: the boss of the group's fight is dead or gone - the fight is over, once: everybody stands, one line of the timeline. */
	static void raidOver(int group, Npc boss)
	{
		if (RAID_FIGHT.remove(group, boss))
		{
			RAID_BUFF.remove(group);
			STARTED.remove(group);
			AiDungeonLabLog.add("RAID", "group " + group, "FIGHT OVER: " + boss.getName() + (boss.isDead() ? " is dead" : " is gone") + " - everybody stands", boss.getX(), boss.getY(), boss.getZ());
		}
	}

	/** @return the boss the group fights by itself now, {@code null} - none (it stands or does what its behaviour says) */
	static Npc raidFight(int group)
	{
		return RAID_FIGHT.get(group);
	}

	/** ADR-0144: the owner's "В бой" - the group is started and fights this boss with the raid's own order of targets. @return {@code null}, or why not */
	static String raidFight(int group, Npc boss)
	{
		if (AiDungeonLabState.members(group).isEmpty())
		{
			return "group " + group + " has no bots";
		}
		final String why = start(group);
		if (why != null)
		{
			return why;
		}
		RAID_BUFF.put(group, System.currentTimeMillis() + RAID_BUFF_MS);
		AiDungeonLabDrive.raidOpens(group);
		RAID_FIGHT.put(group, boss);
		AiDungeonLabLog.add("RAID", "group " + group, "FIGHT ORDERED: " + boss.getName() + " Lv " + boss.getLevel() + " - first every buff on everybody (a buff on reuse is waited for), then the tank on the boss, the damage on its guards first, the support heals and resurrects", boss.getX(), boss.getY(), boss.getZ());
		return null;
	}

	static String raidPlace(int group, String gmName)
	{
		final int[] at = AiDungeonLabOwner.placeOf(gmName);
		if (at == null)
		{
			return "no GM in the game";
		}
		if (AiDungeonLabState.members(group).isEmpty())
		{
			return "group " + group + " has no bots";
		}
		final String why = AiDungeonLabState.setGroup(group, "", at, AiDungeonLabState.Mode.MANUAL, null, null, null);
		return why != null ? why : reset(group);
	}

	// ---------------------------------------------------------------- the owner's side (AiDungeonLabOwner)

	/** The owner's mark from the game chat (the bridge of {@code AiBotManager.heard}). */
	static void mark(Player gm, String text)
	{
		AiDungeonLabOwner.mark(gm, text);
	}

	// ---------------------------------------------------------------- the pulse: facts, commands, groups

	private static void pulse()
	{
		try
		{
			final long now = System.currentTimeMillis();
			for (AiDungeonLabState.Spec s : AiDungeonLabState.bots())
			{
				final AiBot bot = botOf(s.name());
				if (bot == null)
				{
					continue;
				}
				final Player p = bot.getPlayer();
				final Live live = live(s.name());
				if (p.isDead())
				{
					if (p.isReviveRequested())
					{
						p.reviveAnswer(1); // A bot has no window to press: a party mate's resurrection is taken.
					}
				}
				else if (live.deadSaid)
				{
					live.deadSaid = false;
					AiDungeonLabLog.add("FACT", s.name(), "ALIVE again", p.getX(), p.getY(), p.getZ());
				}
				fact(bot, p, false);
				AiDungeonLabDrive.pump(bot, p, live);
			}
			for (AiDungeonLabState.Group g : AiDungeonLabState.groups())
			{
				if (STARTED.contains(g.id))
				{
					AiDungeonLabDrive.groupTick(g, now);
				}
			}
			AiDungeonLabOwner.keep();
			for (String name : AiDungeonLabState.toDelete())
			{
				if ((now % 60_000) < TICK_MS)
				{
					removeNow(name); // A deletion that failed is tried again once a minute.
				}
			}
			AiDungeonLabLog.flush();
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiDungeonLab: pulse", e);
		}
	}

	/** The monsters that fight the player now: "3: Lith Guard x2, Lith Scout". */
	static String onIt(Player p)
	{
		if (p == null)
		{
			return "-";
		}
		final Map<String, Integer> seen = new TreeMap<>();
		int count = 0;
		for (Monster m : World.getVisibleObjectsInRange(p, Monster.class, ON_ME_RANGE, m -> AiBot.onMe(m, p)))
		{
			seen.merge(m.getName(), 1, Integer::sum);
			count++;
		}
		if (count == 0)
		{
			return "0";
		}
		final StringBuilder sb = new StringBuilder().append(count).append(": ");
		int n = 0;
		for (Map.Entry<String, Integer> e : seen.entrySet())
		{
			sb.append(n++ == 0 ? "" : ", ").append(e.getKey()).append(e.getValue() > 1 ? " x" + e.getValue() : "");
		}
		return sb.toString();
	}

	static int percent(double now, double max)
	{
		return max <= 0 ? 0 : (int) Math.round((now * 100) / max);
	}

	/**
	 * What the world shows about a bot, not its own words: HP, MP, the target and its HP, casting, sitting, the core's autoplay, the
	 * monsters on it, the party. Written when the picture changes (a number alone - not more often than {@value #FACT_QUIET_MS} ms).
	 */
	static void fact(AiBot bot, Player p, boolean forced)
	{
		final Live live = live(bot.getName());
		final Creature target = p.getTarget() instanceof Creature c ? c : null;
		final String targetText = target == null ? "-" : target.getName() + (target instanceof Monster m ? " Lv " + m.getLevel() : "") + (target.isDead() ? " (dead)" : " " + percent(target.getCurrentHp(), target.getMaxHp()) + "%");
		final String on = onIt(p);
		final String shape = (p.isDead() ? "DEAD " : "") + (p.isCastingNow() ? "casting " : "") + (p.isSitting() ? "sitting " : "") + (p.isMoving() ? "moving " : "") + (p.isAutoPlaying() ? "autoplay " : "") + (p.isInCombat() ? "combat " : "");
		final String key = (target == null ? 0 : target.getObjectId()) + "|" + (target != null && target.isDead()) + "|" + shape + "|" + on + "|" + (p.isInParty() ? p.getParty().getMemberCount() : 1);
		final int hp = percent(p.getCurrentHp(), p.getMaxHp());
		final int mp = percent(p.getCurrentMp(), p.getMaxMp());
		final String numbers = (hp / 5) + "|" + (mp / 10) + "|" + (target == null ? 0 : percent(target.getCurrentHp(), target.getMaxHp()) / 10);
		final long now = System.currentTimeMillis();
		final boolean moved = Math.hypot(p.getX() - live.factX, p.getY() - live.factY) > 400;
		final String full = key + "#" + numbers;
		synchronized (live)
		{
			final boolean keyChanged = !live.fact.startsWith(key + "#");
			if (!forced && !keyChanged && ((full.equals(live.fact) && !moved) || ((now - live.factAt) < FACT_QUIET_MS)))
			{
				return;
			}
			live.fact = full;
			live.factAt = now;
			live.factX = p.getX();
			live.factY = p.getY();
		}
		AiDungeonLabLog.add("FACT", bot.getName(), "HP " + hp + "% MP " + mp + "% | target " + targetText + " | " + (shape.isEmpty() ? "stands " : shape) + "| on it " + on + (p.isInParty() ? " | party " + p.getParty().getMemberCount() : ""), p.getX(), p.getY(), p.getZ());
	}

	// ---------------------------------------------------------------- the state for the page

	private static String q(String s)
	{
		return AiLlm.jsonString(s == null ? "" : s);
	}

	/** {@code /api/dlab/state}: everything the page shows (and Claude reads). */
	static String stateJson()
	{
		final StringBuilder sb = new StringBuilder("{\"last\":").append(AiDungeonLabLog.last()).append(",\"showcase\":").append(q(_showcase));
		final Player gm = AiDungeonLabOwner.gm("");
		sb.append(",\"gm\":").append(gm == null ? "null" : "{\"name\":" + q(gm.getName()) + ",\"x\":" + gm.getX() + ",\"y\":" + gm.getY() + ",\"z\":" + gm.getZ() + ",\"dungeon\":" + q(AiDungeonLabOwner.nearestDungeon(gm.getX(), gm.getY(), gm.getZ())) + "}");
		sb.append(",\"bots\":[");
		int n = 0;
		for (AiDungeonLabState.Spec s : AiDungeonLabState.bots())
		{
			final AiBot bot = botOf(s.name());
			final Player p = bot == null ? null : bot.getPlayer();
			final PlayerClass pc = PlayerClass.getPlayerClass(s.classId());
			sb.append(n++ == 0 ? "" : ",").append("{\"name\":").append(q(s.name())).append(",\"classId\":").append(s.classId()).append(",\"class\":").append(q(pc == null ? "?" : pc.name())).append(",\"level\":").append(p == null ? s.level() : p.getLevel()).append(",\"grade\":").append(s.grade()).append(",\"enchant\":").append(s.enchant()).append(",\"group\":").append(s.group()).append(",\"online\":").append(p != null);
			if (p != null)
			{
				final Creature target = p.getTarget() instanceof Creature c ? c : null;
				final Live live = live(s.name());
				final AiAgentRun run = live.run;
				sb.append(",\"dead\":").append(p.isDead()).append(",\"hp\":").append(percent(p.getCurrentHp(), p.getMaxHp())).append(",\"mp\":").append(percent(p.getCurrentMp(), p.getMaxMp())).append(",\"x\":").append(p.getX()).append(",\"y\":").append(p.getY()).append(",\"z\":").append(p.getZ()).append(",\"target\":").append(q(target == null ? "" : target.getName())).append(",\"onIt\":").append(q(onIt(p))).append(",\"party\":").append(p.isInParty() ? p.getParty().getMemberCount() : 0).append(",\"leader\":").append(p.isInParty() && p.getParty().isLeader(p)).append(",\"doing\":").append(q(run == null ? "" : run.doing())).append(",\"note\":").append(q(live.note));
			}
			sb.append('}');
		}
		sb.append("],\"groups\":[");
		n = 0;
		for (AiDungeonLabState.Group g : AiDungeonLabState.groups())
		{
			final String json = AiDungeonLabState.groupJson(g);
			sb.append(n++ == 0 ? "" : ",").append(json, 0, json.length() - 1).append(",\"started\":").append(STARTED.contains(g.id)).append('}');
		}
		sb.append("],\"rooms\":").append(roomsArray()).append(",\"instructions\":[");
		n = 0;
		for (AiDungeonLabState.Instruction i : AiDungeonLabState.instructions())
		{
			sb.append(n++ == 0 ? "" : ",").append("{\"id\":").append(i.id()).append(",\"text\":").append(q(i.text())).append(",\"confirmed\":").append(i.confirmed()).append(",\"at\":").append(i.at()).append('}');
		}
		return sb.append("]}").toString();
	}

	private static String roomsArray()
	{
		final String json = AiDungeonLabState.roomsJson();
		return json.substring(json.indexOf('['), json.length() - 1);
	}

	/** {@code /api/dlab/meta}: what does not change while the server runs - the professions, the dungeons, the numbers of a behaviour. */
	static String metaJson()
	{
		final StringBuilder sb = new StringBuilder("{\"classes\":[");
		int n = 0;
		for (PlayerClass pc : classes())
		{
			sb.append(n++ == 0 ? "" : ",").append("{\"id\":").append(pc.getId()).append(",\"name\":").append(q(pc.name())).append(",\"tier\":").append(pc.level()).append(",\"race\":").append(q(pc.getRace().name())).append(",\"mage\":").append(pc.isMage()).append('}');
		}
		sb.append("],\"dungeons\":[");
		n = 0;
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			sb.append(n++ == 0 ? "" : ",").append("{\"name\":").append(q(d.name())).append(",\"necro\":").append(d.necro()).append(",\"x\":").append(d.x()).append(",\"y\":").append(d.y()).append(",\"z\":").append(d.z()).append(",\"min\":").append(d.minLevel()).append(",\"max\":").append(d.maxLevel()).append('}');
		}
		sb.append("],\"params\":{");
		n = 0;
		for (Map.Entry<String, int[]> e : AiDungeonLabState.PARAMS.entrySet())
		{
			sb.append(n++ == 0 ? "" : ",").append('"').append(e.getKey()).append("\":[").append(e.getValue()[0]).append(',').append(e.getValue()[1]).append(',').append(e.getValue()[2]).append(']');
		}
		sb.append("},\"modes\":[");
		n = 0;
		for (AiDungeonLabState.Mode m : AiDungeonLabState.Mode.values())
		{
			sb.append(n++ == 0 ? "" : ",").append('"').append(m).append('"');
		}
		return sb.append("],\"limits\":{\"bots\":").append(AiDungeonLabState.MAX_BOTS).append(",\"groups\":").append(AiDungeonLabState.MAX_GROUPS).append(",\"groupSize\":").append(AiDungeonLabState.GROUP_SIZE).append("}}").toString();
	}
}
