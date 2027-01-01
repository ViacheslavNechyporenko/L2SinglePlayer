/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * This file is the bot "body": the only place (together with AiSocial) that talks to the Mobius core API.
 * Every core call used here is listed in docs/STATUS.md -> "Проверенные API".
 */
package org.l2jmobius.gameserver.aibots;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.xml.InitialEquipmentData;
import org.l2jmobius.gameserver.data.xml.InitialShortcutData;
import org.l2jmobius.gameserver.data.xml.MapRegionData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.entity.actor.enums.player.TeleportWhereType;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.holders.InitialEquipment;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.entity.zone.type.WaterZone;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.managers.ZoneManager;
import org.l2jmobius.gameserver.mechanics.script.Quest;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.holders.SkillLearn;
import org.l2jmobius.gameserver.network.Disconnection;

/**
 * One AI bot: a real {@link Player} living in the world without a network client.
 * <p>
 * Lifecycle follows the server's own "offline auto play" restore path ({@code OfflinePlayTable.restoreOfflinePlayers}):
 * {@code Player.load -> setOnlineStatus -> spawnMe -> setOfflinePlay(true) -> AutoPlayTaskManager.startAutoPlay}.
 * Character creation follows {@code CharacterCreate.initNewChar} (same items, skills and shortcuts as a human player gets).
 * <p>
 * Stage 1.1 behaviour: hunt monsters around a "home" point with the built-in autoplay, pick up drops,
 * after death revive in town and return home. Decisions (zones, quests, trade...) come later from AiBrain.
 */
public class AiBot
{
	private static final Logger LOGGER = Logger.getLogger(AiBot.class.getName());

	/** Accounts of bot characters. Such accounts have no row in the login "accounts" table, so nobody can log in as a bot. */
	public static final String ACCOUNT_PREFIX = "aibot_";
	/** Base classes of Interlude: Human Fighter/Mystic, Elf Fighter/Mystic, Dark Elf Fighter/Mystic, Orc Fighter/Mystic, Dwarf Fighter. */
	public static final int[] BASE_CLASS_IDS =
	{
		0,
		10,
		18,
		25,
		31,
		38,
		44,
		49,
		53
	};
	private static final Pattern NAME_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9]{2,15}$");
	private static final long REVIVE_DELAY_MS = 4000; // Must be < 10 s: OfflinePlayLogoutOnDeath logs an offline player out 10 s after death.
	private static final long RETURN_HOME_DELAY_MS = 20000;
	private static final long SEEK_PERIOD_MS = 3000;
	/** R4-fix2: the core's auto potion below this % of HP (Core 26.11c: lower for a Destroyer under the limits - AiLimits.potionPercent). */
	static final int AUTO_POTION_PCT = 60;
	private static final int THREAT_RANGE = 900;

	private final String _name;
	private volatile Player _player;
	private volatile Location _home;
	private volatile ScheduledFuture<?> _seekTask;
	/** R4-fix3: continues walks between ticks and keeps the look/speed the players' clients see up to date. */
	private volatile ScheduledFuture<?> _pumpTask;
	private static final long PUMP_PERIOD_MS = 600;
	/** R4-fix3: what the players' clients were last told about the bot (speed, run/walk, gear, karma/flag, title, effects). */
	private volatile String _lookSig = "";
	private volatile long _lookAt;
	private static final long LOOK_REFRESH_MS = 30_000;
	private final AiPersona _persona;
	private final AiCareer _career = new AiCareer(this);
	private final AiCombat _combat = new AiCombat(this);
	/** Phase 2: parties formed by the bots themselves (struggle, LFG board, contract). */
	private final AiGroup _group = new AiGroup(this);
	/** Core 05.12: the measured use of the consumables and the income of this bot (AiSupply). */
	private final AiSupply.Meter _supply = new AiSupply.Meter();
	/** Phase 2: the buff market (bot-bot and player deals). */
	private final AiBuffs _buffs = new AiBuffs(this);
	/** Core 15.11: shots sold to players (they are free for bots in the GM shop, not sold to players there). */
	private final AiShots _shots = new AiShots(this);
	/** Phase 2b: duels and PvP by flag with whoever it meets. */
	private final AiPvp _pvp = new AiPvp(this);
	/** Core 17.11c: fights over monsters / the hunting place (warning, the fight of both sides, revenge or another place). */
	private final AiRival _rival = new AiRival(this);
	private final AiGoals _goals = new AiGoals(this);
	private final AiIntent _intent = new AiIntent(this); // Core 06.11: one goal at a time (claims, oscillation).
	private final AiRescue _rescue = new AiRescue(this); // Core 06.11: a stuck quest is rescued, not dropped.
	/** 06.11 (Iska / Peros): two bots meeting to hand something over walk to each other, fight and help on the way. */
	private final AiMeet _meet = new AiMeet(this);
	/** Core 15.11e (user): the pet of a summoner - summoned, healed, buffed, fed shots (AiPet). */
	private final AiPet _pet = new AiPet(this);
	/** Core 07.12b (user quiz 07.12): a mystic's mana - the rest's stand threshold, the potions of a fight, the last resort (AiMana). */
	private final AiMana _mana = new AiMana();
	/** Core 15.11e (user): the bot on the Market - buys, sells, orders, the chat ads, bargains (AiBazaarBot). */
	private final AiBazaarBot _bazaar = new AiBazaarBot(this);
	/** Core 28.11b (user quiz 28.11): enchant scrolls on the worn gear up to +6, life stones into the weapon (AiEnchant). */
	private final AiEnchant _enchant = new AiEnchant(this);
	private final AiMove _move = new AiMove(this);
	private final AiHunt _hunt = new AiHunt(this);
	private final AiQuest _quest = new AiQuest(this);
	/** R4-fix2b: the bot's own analysis of its deaths and the fixes (AiCoach). */
	private final AiCoach _coach = new AiCoach(this);
	/** User 25.12: which monsters killed the bot and where (AiDeathMemory); what it does after a resurrection (AiAfterRes). */
	private final AiDeathMemory _deaths = new AiDeathMemory(this);
	private final AiAfterRes _afterRes = new AiAfterRes(this);
	// Core 06.11b (user): a Scroll of Escape is read for 10 s and /unstuck takes 20 s, like for a player - the bot stands meanwhile.
	static final long SOE_CAST_MS = 10_000;
	static final long UNSTUCK_CAST_MS = 20_000;
	private volatile long _escapeUntil;
	private volatile boolean _escapeScroll;
	private volatile String _escapeWhy = "";
	/** User 18.11 (quiz «по ситуации»): reading away from death (the panic run, drowning, low HP) - hits do not break it. */
	private volatile boolean _escapeFirm;
	/** Below this HP share a hit never breaks the reading: the bot reads to the end and is gone. */
	static final double ESCAPE_FIRM_HP = 0.35;
	/** Core 07.11c: no journey escape (SoE / /unstuck leg of AiJourney) this close to the town it would land in (~1 min of running). */
	static final int ESCAPE_MIN_DISTANCE = 8000;
	/** Core 07.11c: after a journey escape no other one for this long (the planner walks or takes a gatekeeper). */
	static final long ESCAPE_COOLDOWN_MS = 10 * 60_000L;
	private volatile long _journeyEscapeAt;
	/**
	 * ADR-0055 (owner report 12.12: "new bots cast /unstuck right inside the gremlin ground - it returns them to the same ground";
	 * quiz 12.12: "judge SoE / unstuck by where it lands - for every location"): the core picks the landing by the RespawnZone the
	 * player stands in (MapRegionData#getNearestTownRespawn: the zone wins over the map tile), and the starter grounds - Cedric's
	 * Training Hall, Einhovant's School of Magic, Mothertree Glade, the temples of Shilen and Paagrio, the Quarry - restart in
	 * themselves. Measured on the datapack and kb\travel.json (tools\hunt_fixes_test): a restart point of every town lies within 5 180
	 * of the module's town point, of every other restart region - 7 596 or farther.
	 */
	static final int LANDING_TOWN = 6400;
	/** ADR-0055: the last reading of SoE / /unstuck was broken by a fight (not finished) - AiTrip reads again. */
	private volatile boolean _escapeBroken;
	private final AiMemory _memory = new AiMemory(this);
	// Debug log state (AiDebugLog): used only while the debug log is on.
	private int _dbgTicks;
	private int _dbgLastX;
	private int _dbgLastY;
	private int _dbgStill;
	private int _dbgIdle;
	private String _dbgLastTarget = "";
	private String _dbgLastIntention = "";
	private boolean _dbgLastAuto;
	private volatile String _dbgLastMove = "-";
	/** R4-fix2: the bot's own last chat lines (any channel) - the model must not repeat them. */
	private final java.util.ArrayDeque<String> _recentSaid = new java.util.ArrayDeque<>();
	/** R4-fix2: slow checks (death penalty scrolls, asking for help) run every {@value #SLOW_TICKS} ticks. */
	private int _slowTick;
	private static final int SLOW_TICKS = 20;
	/**
	 * N1 progress watchdog (31.10 night log: 13 of 19 bots stood 7-15 hours in one place - a pit on a road, an empty fallback spot,
	 * a goal planned again every 6 s). A bot in its own HUNT mode that neither gains exp nor gets {@value #WATCH_MOVE} away from
	 * where it was for {@value #WATCH_REPLAN_MS} ms re-plans from the nearest town; still nothing after {@value #WATCH_ESCAPE_MS} ms -
	 * Scroll of Escape, else /unstuck, like a player; if it did not move at all, the place is saved as a trap for every bot.
	 */
	private static final int WATCH_MOVE = 4000;
	private static final long WATCH_REPLAN_MS = 8 * 60_000L;
	private static final long WATCH_ESCAPE_MS = 14 * 60_000L;
	/**
	 * Core 07.11 (07.11 night: 32 bots stood together 20-85 min - Kirek ASSIST(Elos) while Elos followed Kirek, Fenard and Dimix
	 * assisting each other, Orix / Perna, Serka / Coror): a party / an assist of a bot without exp this long is broken up.
	 * Core 08.11 (run 07.11-08.11: 296 bots left "the group stands 5 min without exp", 107 of those parties gave 3-5x the solo exp -
	 * a restock, a rebuff or the way to a new spot is not a deadlock): 10 min, counted only while the group is together (not while
	 * a member walks to the leader or waits for him - AiGroup has its own limits for that) and from the moment the bot joined.
	 */
	private static final long WATCH_GROUP_MS = 10 * 60_000L;

	/** ADR-0120: what the progress watchdog does now. */
	enum WatchStep
	{
		WAIT,
		LEAVE_GROUP,
		REPLAN,
		ESCAPE
	}

	/**
	 * ADR-0120 (run 25.12: six bots of a dissolved festival party stood in Gludio for 3 h 45 min, 141 bots lost ~31 h): the re-plan at
	 * {@value #WATCH_REPLAN_MS} ms took the first stage before a group's own {@value #WATCH_GROUP_MS} ms were over, and a group was never
	 * ended. A group is only ever left - its members re-plan nothing, their leader decides where they go; alone the bot re-plans, then escapes.
	 */
	static WatchStep watchStep(boolean inGroup, int stage, long elapsed)
	{
		if (inGroup)
		{
			return elapsed > WATCH_GROUP_MS ? WatchStep.LEAVE_GROUP : WatchStep.WAIT;
		}
		if ((stage == 0) && (elapsed > WATCH_REPLAN_MS))
		{
			return WatchStep.REPLAN;
		}
		return (stage == 1) && (elapsed > WATCH_ESCAPE_MS) ? WatchStep.ESCAPE : WatchStep.WAIT;
	}

	/**
	 * Core 07.11 (07.11 night: 349 deaths "killed by" the bot itself - the core's drowning, 1% of max HP a second after the breath
	 * gauge; Coror drowned 67 times in a row in Dion town): longest time in real water before the bot escapes to town.
	 */
	private static final long WATER_MAX_MS = 35_000;
	private long _waterSince;
	/** Moved less than this from the anchor in the whole window = could not walk out: a trap. */
	private static final int WATCH_TRAP_MOVE = 600;
	private int _wdX;
	private int _wdY;
	private int _wdZ;
	private long _wdSince;
	/** Core 08.11: the party the watchdog window belongs to (leader object id * 8 + members); a change starts a fresh window. */
	private long _wdParty;
	private long _wdExp;
	private int _wdStage;
	private double _wdAway;
	/** R4-fix2: own help requests in chat - at most one per {@value #HELP_ASK_MS} ms per bot, one per {@value #HELP_ASK_ANY_MS} ms on the server. */
	private long _lastHelpAsk;
	private String _lastHelpNeed;
	private static final long HELP_ASK_MS = 20 * 60_000;
	private static final long HELP_ASK_ANY_MS = 3 * 60_000;
	private static final java.util.concurrent.atomic.AtomicLong LAST_HELP_ASK_ANY = new java.util.concurrent.atomic.AtomicLong();

	AiBot(String name)
	{
		_name = name;
		_persona = AiPersona.load(name);
	}
	
	public AiGoals getGoals()
	{
		return _goals;
	}
	
	AiRescue getRescue()
	{
		return _rescue;
	}

	AiMeet getMeet()
	{
		return _meet;
	}

	AiIntent getIntent()
	{
		return _intent;
	}

	/**
	 * Core 06.11: AiIntent saw two walking goals take turns (Torard / Pervin on the Elven bridge). The weaker one already cools
	 * down there; a side errand (newbie buffs) needs nothing more. Two main goals (a quest place and a hunting zone, a town trip
	 * and the zone) mean the plan itself is wrong: the hunt re-plans now, not after the 8 min watchdog.
	 */
	void onOscillation(String[] pair)
	{
		event("blocked", "хожу туда-сюда между «" + pair[0] + "» и «" + pair[1] + "» - бросаю первое и делаю второе");
		if (pair[0].equals(AiIntent.NEWBIE) || pair[0].contains("помощнику новичков"))
		{
			return;
		}
		_move.reset();
		if (_intent.priorityOf(pair[1]) >= AiIntent.PRIO_QUEST)
		{
			// Core 06.11b: the quest (or the town trip) stays the main goal - the other one cools down (AiIntent), no hunt re-plan.
			if (dbg())
			{
				dbg("ZONE", "oscillation: \"" + pair[1] + "\" stays the goal, \"" + pair[0] + "\" cools down - no re-plan");
			}
			return;
		}
		_hunt.replan("oscillation between \"" + pair[0] + "\" and \"" + pair[1] + "\"");
	}

	AiMove getMove()
	{
		return _move;
	}
	
	AiHunt getHunt()
	{
		return _hunt;
	}
	
	/** Quests and earned professions (R3), see {@link AiQuest}. */
	AiCoach getCoach()
	{
		return _coach;
	}

	AiDeathMemory getDeaths()
	{
		return _deaths;
	}

	AiQuest getQuest()
	{
		return _quest;
	}
	
	/** Who the bot is: traits, biography, relations, memories (R4), see {@link AiPersona}. */
	AiPersona getPersona()
	{
		return _persona;
	}
	
	/** Calling, goals and strategy (R4), see {@link AiCareer}. */
	AiCareer getCareer()
	{
		return _career;
	}
	
	/** Core 05.12: the meter of the consumables (use per hour, income per hour), see {@link AiSupply}. */
	AiSupply.Meter getSupply()
	{
		return _supply;
	}

	/**
	 * Core 06.12 (user quiz 06.12): a window of the meter is read once it holds 30 min of fighting - here, every minute, for the hunters
	 * and the party members alike (the trip check runs neither in a party nor in a fight).
	 */
	private void supplyWindow(Player p)
	{
		if (!p.isDead() && _supply.due())
		{
			final AiBrain.Snapshot s = AiSocial.snapshot(p, 0, java.util.Set.of());
			_supply.observe(System.currentTimeMillis(), s.bag(), AiSupply.tracked(s), p.getAdena());
		}
	}

	/** Fights with players, healing allies, PK (R4), see {@link AiCombat}. */
	AiGroup getGroup()
	{
		return _group;
	}

	AiBuffs getBuffs()
	{
		return _buffs;
	}

	AiShots getShots()
	{
		return _shots;
	}

	AiPvp getPvp()
	{
		return _pvp;
	}

	AiRival getRival()
	{
		return _rival;
	}

	AiCombat getCombat()
	{
		return _combat;
	}

	AiPet getPet()
	{
		return _pet;
	}

	AiMana getMana()
	{
		return _mana;
	}

	AiBazaarBot getBazaar()
	{
		return _bazaar;
	}

	AiEnchant getEnchant()
	{
		return _enchant;
	}

	public String getName()
	{
		return _name;
	}

	public Player getPlayer()
	{
		return _player;
	}

	public Location getHome()
	{
		return _home;
	}

	public boolean isSpawned()
	{
		final Player player = _player;
		return (player != null) && player.isOnline();
	}

	/**
	 * @param name candidate character name
	 * @return {@code true} if the name has 3-16 latin letters/digits and starts with a letter
	 */
	public static boolean isValidName(String name)
	{
		return (name != null) && NAME_PATTERN.matcher(name).matches();
	}

	/**
	 * Creates a new bot character in the database, exactly like a human player would get it on character creation.
	 * @param name character name
	 * @param classId base class id, see {@link #BASE_CLASS_IDS}
	 * @return object id of the created character
	 * @throws IllegalArgumentException on invalid name, taken name or unknown class
	 */
	static int createCharacter(String name, int classId)
	{
		if (!isValidName(name))
		{
			throw new IllegalArgumentException("Invalid name '" + name + "': 3-16 latin letters/digits, starting with a letter.");
		}
		if (CharInfoTable.getInstance().doesCharNameExist(name))
		{
			throw new IllegalArgumentException("Name '" + name + "' is already taken.");
		}
		final PlayerTemplate template = PlayerTemplateData.getInstance().getTemplate(classId);
		if (template == null)
		{
			throw new IllegalArgumentException("Unknown class id " + classId + ".");
		}

		final boolean female = AiNames.sexOf(name, Rnd.get(2) == 1); // Core 30.11c: the sex drawn with the name (a woman's name - a woman).
		final PlayerAppearance appearance = new PlayerAppearance((byte) Rnd.get(3), (byte) Rnd.get(4), (byte) Rnd.get(female ? 7 : 5), female);
		final Player player = Player.create(template, ACCOUNT_PREFIX + name.toLowerCase(), name, appearance);
		if (player == null)
		{
			throw new IllegalStateException("Player.create failed for '" + name + "' (see server log).");
		}

		player.setCurrentHp(player.getMaxHp());
		player.setCurrentMp(player.getMaxMp());
		World.addObject(player);

		if (PlayerConfig.STARTING_ADENA > 0)
		{
			player.addAdena(ItemProcessType.REWARD, PlayerConfig.STARTING_ADENA, null, false);
		}

		final Location createLoc = template.getCreationPoint();
		player.setXYZInvisible(createLoc.getX(), createLoc.getY(), createLoc.getZ());
		player.setTitle("");

		final Collection<InitialEquipment> classEquipment = InitialEquipmentData.getInstance().getClassEquipment(player.getPlayerClass());
		if (classEquipment != null)
		{
			for (InitialEquipment equipment : classEquipment)
			{
				final Item item = player.getInventory().addItem(ItemProcessType.REWARD, equipment.getId(), equipment.getCount(), player, null);
				if ((item != null) && item.isEquipable() && equipment.isEquipped())
				{
					player.getInventory().equipItem(item);
				}
			}
		}

		for (SkillLearn skill : SkillTreeData.getInstance().getAvailableSkills(player, player.getPlayerClass(), false, true))
		{
			player.addSkill(SkillData.getInstance().getSkill(skill.getSkillId(), skill.getSkillLevel()), true);
		}

		InitialShortcutData.getInstance().registerAllShortcuts(player);

		final int objectId = player.getObjectId();
		player.setOnlineStatus(true, false);
		Disconnection.of(player).storeAndDelete();
		LOGGER.info("AiBot: created character " + name + " (class " + classId + ", objectId " + objectId + ").");
		return objectId;
	}

	/**
	 * Puts the bot character into the world without a client and starts hunting around its current position.
	 * @throws IllegalStateException if the character does not exist, is online, or is not a bot character
	 */
	synchronized void spawn()
	{
		if (isSpawned())
		{
			return;
		}
		final Player present = World.getPlayer(_name);
		if (present != null)
		{
			if ((present.getAccountName() != null) && present.getAccountName().startsWith(ACCOUNT_PREFIX) && present.isInStoreMode() && ((present.getClient() == null) || present.getClient().isDetached()))
			{
				// The core restored the bot as an offline trader (store open at the last shutdown): take it back.
				org.l2jmobius.gameserver.data.sql.OfflineTraderTable.getInstance().removeTrader(present.getObjectId());
				present.setPrivateStoreType(org.l2jmobius.gameserver.entity.actor.enums.player.PrivateStoreType.NONE);
				Disconnection.of(present).storeAndDelete();
				LOGGER.info("AiBot: " + _name + " was restored as an offline trader - taken back.");
			}
			else
			{
				throw new IllegalStateException(_name + " is already in the world (logged in by someone?).");
			}
		}

		final int objectId = CharInfoTable.getInstance().getIdByName(_name);
		if (objectId <= 0)
		{
			throw new IllegalStateException("Character " + _name + " does not exist.");
		}
		final String account = loadAccountName(objectId);
		if ((account == null) || !account.startsWith(ACCOUNT_PREFIX))
		{
			throw new IllegalStateException("Character " + _name + " belongs to account '" + account + "', not to a bot account - refusing to take it over.");
		}

		final Player player = Player.load(objectId);
		if (player == null)
		{
			throw new IllegalStateException("Player.load returned null for " + _name + ".");
		}

		try
		{
			player.setOnlineStatus(true, false);
			// ADR-0127: the core loads the quests only in the packet of an entering client (EnterWorld) - a bot came in without them after
			// every relog and restart, "finished" its profession quest at once and began it again from the first step.
			Quest.playerEnter(player);
			player.spawnMe(player.getX(), player.getY(), player.getZ());
			player.setOfflinePlay(true); // Makes AutoPlayTaskManager accept a player without a client.
			player.setOnlineStatus(true, true);
			player.restoreEffects();
			player.setRunning();
			player.broadcastUserInfo();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBot: failed to spawn " + _name, e);
			Disconnection.of(player).storeAndDelete();
			throw new IllegalStateException("Spawn failed for " + _name + ": " + e.getMessage(), e);
		}

		_player = player;
		linkClan(player);
		if (player.isDead() || (player.getCurrentHp() < 1))
		{
			// R4-fix3: saved dead (30.10: Silion came in with 0 HP and stood 30 min) - revived in the nearest town, like a player.
			player.doRevive();
			player.setCurrentHpMp(player.getMaxHp() * 0.7, player.getMaxMp() * 0.7);
			teleportToTownNow("logged in dead - revived in town");
		}
		if (_home == null)
		{
			_home = new Location(player.getX(), player.getY(), player.getZ());
		}
		_persona.init(player.getRace().name(), player.getAppearance().isFemale());
		_career.ensureCalling(player);
		ensureDossier(player);
		onLevelUp(); // Catch up skills/profession (e.g. after a restart).
		_combat.start(player);
		if (_comeBack == null)
		{
			_goals.setMode(AiGoals.Mode.HUNT, null);
		}
		// else: back from the relog of a vulnerable support - the mode and the plan are what they were, lookAround decides (user 25.12).
		_seekTask = ThreadPool.scheduleAtFixedRate(this::tick, SEEK_PERIOD_MS, SEEK_PERIOD_MS);
		_pumpTask = ThreadPool.scheduleAtFixedRate(this::pump, PUMP_PERIOD_MS + Rnd.get(200), PUMP_PERIOD_MS);
		AiRevive.manaGiftSpawned(this, player); // Core 27.11f: the one-time mana gift of a listed bot that comes in later.
		AiGearGift.spawned(this, player); // Core 27.11j: the one-time A / S gear gift of a listed bot that comes in later.
		if (_comeBack != null)
		{
			ThreadPool.schedule(this::lookAround, 1500); // The core has put the monsters around into its view by then.
		}
		LOGGER.info("AiBot: " + _name + " entered the world at " + player.getX() + ", " + player.getY() + ", " + player.getZ() + ".");
		if (dbg())
		{
			dbg("SYS", "spawned at " + pos(player) + ", Lv " + player.getLevel() + " " + player.getPlayerClass() + ", adena " + player.getAdena() + ", home " + _home.getX() + "," + _home.getY() + "," + _home.getZ() + ", traits " + _persona.traits() + ", calling " + _career.role() + " -> class " + _career.targetClass() + ", stance " + _career.stance());
		}
	}

	/**
	 * Core 15.11 (15.11 night: 10 bots that closed a private store stood "frozen" for up to 5 hours - Player#setPrivateStoreType(NONE)
	 * had deleted them from the world, the module kept ticking a dead object): a bot whose player object is no longer online is
	 * cleaned up and logs in again in 10 s, like a player after a disconnect.
	 */
	private synchronized void relogin(Player ghost)
	{
		if (_player != ghost)
		{
			return;
		}
		LOGGER.warning("AiBot: " + _name + " is no longer in the world (removed by the core) - logs in again.");
		if (dbg())
		{
			dbg("SYS", "NOT IN THE WORLD any more at " + pos(ghost) + " (store " + ghost.getPrivateStoreType() + ") - logs in again in 10 s");
		}
		final ScheduledFuture<?> task = _seekTask;
		if (task != null)
		{
			task.cancel(false);
			_seekTask = null;
		}
		final ScheduledFuture<?> pump = _pumpTask;
		if (pump != null)
		{
			pump.cancel(false);
			_pumpTask = null;
		}
		try
		{
			_buffs.cancel("вылетел из игры");
			AiMeet.cancel(this, "вылетел из игры");
			_group.onDespawn();
			_combat.stop(ghost);
			_persona.save();
			stopHunting();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBot: cleanup of " + _name + " failed", e);
		}
		_player = null;
		ThreadPool.schedule(() ->
		{
			try
			{
				spawn();
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiBot: " + _name + " could not log in again", e);
			}
		}, 10_000);
	}

	/** ADR-0117: out of the game for this long at {@link #relog}. */
	static final long RELOG_MS = 10_000;
	/** User 25.12: the leaving that ended in a {@link #relog} - the bot is out or back and has not looked around yet; it holds still ({@link #isEscaping}). */
	private volatile AiFrail.Flight _comeBack;
	/** User 25.12: the vulnerable support is leaving the monsters on it (AiFrail.step), while {@link #_clearing}. */
	private volatile AiFrail.Flight _flight;
	/** User 25.12: where the bot was beaten lately - {x, y, time}, guarded by itself (AiFrail.begin). */
	private final java.util.Deque<long[]> _flightPlaces = new java.util.ArrayDeque<>();
	private final Object _flightLock = new Object();

	/** User 25.12: a vulnerable support alone leaves its monsters, or is out / back after the relog - no autoplay, no answer to a hit breaks it. */
	boolean inFlight()
	{
		return (_comeBack != null) || (_clearing && AiFrail.alone(_player));
	}

	/** User 25.12: the leaving that goes on now (AiHunt.leaveFight); a bot that lost its party while it cleared the monsters begins one here. */
	AiFrail.Flight flight(Player p)
	{
		AiFrail.Flight f = _flight;
		if (f == null)
		{
			f = AiFrail.begin(p, _move.walkGoal(AiFrail.WALK_MS), _hunt.currentZone(), _flightPlaces);
			_flight = f;
		}
		return f;
	}

	/**
	 * User 25.12 ("root, step away, get out of combat, relog, come in and think again"): a vulnerable support alone begins to leave the
	 * monsters on it (AiHunt.panic); the ticks - {@link #clearTick}, the end - {@link #relog} and {@link #lookAround}.
	 * @return {@code false} if it cannot (dead, teleporting)
	 */
	boolean leaveFight(String why)
	{
		final Player p = _player;
		if ((p == null) || p.isDead() || p.isTeleporting())
		{
			return false;
		}
		if (!isEscaping())
		{
			clearFirst(p, hasEscapeScroll(), why, AiHunt.chasers(p));
		}
		return true;
	}

	/**
	 * ADR-0117 (owner 25.12: "cannot shake the monsters off in 1-2 minutes - relog, the monster lets go after it"), user 25.12: the bot
	 * leaves the game as at {@link #despawn}, comes back in {@value #RELOG_MS} ms where it stood and looks around ({@link #lookAround}).
	 * Asked only by AiHunt.leaveFight for a vulnerable support alone.
	 */
	void relog(String why, AiFrail.Flight flight)
	{
		final Player player = _player;
		if (player == null)
		{
			return;
		}
		LOGGER.info("AiBot: " + _name + " relogs (" + why + ").");
		if (dbg())
		{
			dbg("SYS", "RELOG at " + pos(player) + ": " + why + " - back in " + (RELOG_MS / 1000) + " s, then looks around");
		}
		event("escape", flight.calm ? "оторвал" + _persona.g("ся", "ась") + " от мобов и перезаш" + _persona.g("ёл", "ла") + " в игру" : "не смог" + _persona.g("", "ла") + " оторваться от мобов - перезаш" + _persona.g("ёл", "ла") + " в игру");
		_escapeUntil = 0;
		flight.party = player.isInParty();
		_comeBack = flight;
		_clearing = false;
		_flight = null;
		despawn();
		ThreadPool.schedule(() ->
		{
			try
			{
				spawn();
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiBot: " + _name + " could not log in again after a relog", e);
			}
		}, RELOG_MS);
	}

	/**
	 * User 25.12 ("not at once to town: maybe it is enough to go on where it was going, maybe the scroll is right"): back from the relog -
	 * {@link AiFrail#afterRelog} decides. It goes on - the mode, the plan and the trip are untouched, only the body state is applied again;
	 * else it reads. The bot was still under its monsters when it left (the time limit) - the reading is firm and starts at once, as before.
	 */
	private void lookAround()
	{
		final AiFrail.Flight f = _comeBack;
		_comeBack = null;
		final Player p = _player;
		if ((f == null) || (p == null) || p.isDead() || p.isTeleporting())
		{
			return;
		}
		final double hp = p.getCurrentHp() / Math.max(1, p.getMaxHp());
		final String why = p.isInsideZone(ZoneId.PEACE) ? null : AiFrail.afterRelog(hp, AiFrail.aggressiveNear(p), f.goal, f.again);
		if (dbg())
		{
			dbg("HUNT", "FRAIL after relog: " + (why == null ? "goes on (HP " + (int) (hp * 100) + "%, " + _goals.describe() + _goals.debugTrip() + ")" : "reads (" + why + ")"));
		}
		if (why == null)
		{
			_escapeBroken = true; // A town trip that wanted to read here asks again (AiTrip.readAgain).
			event("escape", "осмотрел" + _persona.g("ся", "ась") + " - спокойно, дальше по своим делам");
			if (f.party)
			{
				_goals.setMode(AiGoals.Mode.HUNT, null); // ADR-0133: the party went with the relog - its leader is not followed any more.
				return;
			}
			_goals.setMode(_goals.getMode(), _goals.getModePlayer());
			return;
		}
		_goals.setMode(AiGoals.Mode.HUNT, null);
		final String say = "PANIC: after a relog, " + why;
		final boolean reads = f.calm ? useEscapeScroll(say) : AiAct.canUseItems(p) && hasEscapeScroll() && beginReading(true, say);
		if (!reads)
		{
			teleportToTown(say + " - no Scroll of Escape, /unstuck");
		}
	}

	/** Saves the character and removes it from the world. */
	synchronized void despawn()
	{
		final Player player = _player;
		if (player == null)
		{
			return;
		}
		final ScheduledFuture<?> task = _seekTask;
		if (task != null)
		{
			task.cancel(false);
			_seekTask = null;
		}
		final ScheduledFuture<?> pump = _pumpTask;
		if (pump != null)
		{
			pump.cancel(false);
			_pumpTask = null;
		}
		_buffs.cancel("ушёл из игры");
		AiMeet.cancel(this, "ушёл из игры");
		_group.onDespawn();
		_combat.stop(player);
		_persona.save();
		stopHunting();
		AiSocial.closeStore(player);
		player.setOfflinePlay(false);
		if (dbg())
		{
			dbg("SYS", "despawn at " + pos(player) + ", Lv " + player.getLevel() + ", adena " + player.getAdena());
		}
		Disconnection.of(player).storeAndDelete();
		_player = null;
		LOGGER.info("AiBot: " + _name + " left the world.");
	}

	void startHunting()
	{
		_hunt.startHunting();
	}
	
	void stopHunting()
	{
		_hunt.stopHunting();
	}

	/**
	 * R4-fix3, every {@value #PUMP_PERIOD_MS} ms: (1) the players' clients get the bot's CharInfo again when its speed, gear or
	 * flags changed - the core never re-sends it for a player without a client ({@code Player#broadcastCharInfo} returns at
	 * {@code isOnlineInt() == 0}), so after Wind Walk / a potion / new boots the client drew the bot at the old speed and every new
	 * move order snapped it forward ("teleporting"); (2) a walk is continued as soon as the bot stops, not at the next 3 s tick.
	 */
	private void pump()
	{
		try
		{
			final Player p = _player;
			if ((p == null) || watchTeleport(p) || !p.isSpawned())
			{
				return;
			}
			if (edgeRescue(p))
			{
				return;
			}
			syncLook(p);
			AiReflex.potionOnFoot(this, p); // ADR-0121: before every return below - running away, clearing the monsters, reading, walking.
			if (isEscaping())
			{
				escapeTick(p);
				return;
			}
			if (p.isDead() || _combat.isFighting() || _combat.isFleeing() || _hunt.isFleeing())
			{
				return;
			}
			if (_hunt.sweeping())
			{
				return; // Owner report 11.12 (quiz 11.12): the sweep walks and casts - no deal, behaviour or walk of another goal meanwhile.
			}
			if (_buffs.pump(p))
			{
				_move.pump(p); // Phase 2: a buff deal (talk, walk, pay, casts) runs at the pump's pace.
				return;
			}
			if (AiApproach.pump(this, p))
			{
				_move.pump(p); // ADR-0123: the walk up to the one it answers.
				return;
			}
			if (_hunt.looting().leads())
			{
				return; // ADR-0129: collects the drop by its own timer.
			}
			_goals.behaviorPump(); // Core 06.11b: a behaviour skill reacts every 0.6 s.
			if (!_hunt.inQueue() && AiTacticsPos.huntSpread(this, p)) // ADR-0131: the queue keeps its line.
			{
				return; // ADR-0055 (owner quiz 12.12): a hunting bot outside a party steps out of a heap / runs to the monster by its own way.
			}
			_move.pump(p);
		}
		catch (Exception e)
		{
			if (dbg())
			{
				dbg("SYS", "pump exception " + e);
			}
		}
	}

	/** R4-fix3: CharInfo (+ relation: karma, PvP flag) to the players who see the bot, when what they see changed (and every 30 s). */
	private void syncLook(Player p)
	{
		final StringBuilder sig = new StringBuilder(96);
		sig.append((int) p.getStat().getMoveSpeed()).append(p.isRunning() ? 'R' : 'W').append(p.isSitting() ? 'S' : '-').append(p.getKarma()).append('/').append(p.getPvpFlag()).append('/').append(p.getAbnormalVisualEffects()).append('/').append(p.getTitle());
		// Core 26.11 (user quiz 26.11): the siege side (red / blue name), the clan, its crest and alliance - seen at once, not after 30 s.
		sig.append('/').append(p.getSiegeState()).append(p.getSiegeSide()).append('/').append(p.getClanId()).append(':').append(p.getClanCrestId()).append(':').append(p.getAllyId()).append(':').append(p.getAllyCrestId());
		for (int slot = 0; slot < Inventory.PAPERDOLL_TOTALSLOTS; slot++)
		{
			sig.append(',').append(p.getInventory().getPaperdollItemId(slot));
		}
		final String now = sig.toString();
		final long time = System.currentTimeMillis();
		if (now.equals(_lookSig) && (((time - _lookAt) < LOOK_REFRESH_MS) || p.isMoving()))
		{
			return; // The periodic refresh waits for a stop (CharInfo puts the bot where the server has it).
		}
		final boolean changed = !now.equals(_lookSig);
		_lookSig = now;
		_lookAt = time;
		final org.l2jmobius.gameserver.network.serverpackets.CharInfo info = new org.l2jmobius.gameserver.network.serverpackets.CharInfo(p, false);
		info.sendInBroadcast();
		final int[] sent = new int[1];
		World.forEachVisibleObject(p, Player.class, viewer ->
		{
			if (!p.isVisibleFor(viewer) || (viewer.isOnlineInt() == 0))
			{
				return; // Bots have no client.
			}
			viewer.sendPacket(info);
			if (p.isMoving())
			{
				viewer.sendPacket(new org.l2jmobius.gameserver.network.serverpackets.MoveToLocation(p)); // Keep running, at the new speed.
			}
			sent[0]++;
			final int relation = p.getRelation(viewer);
			final boolean attackable = p.isAutoAttackable(viewer);
			final org.l2jmobius.gameserver.cache.RelationCache old = p.getKnownRelations().get(viewer.getObjectId());
			if ((old == null) || (old.getRelation() != relation) || (old.isAutoAttackable() != attackable))
			{
				viewer.sendPacket(new org.l2jmobius.gameserver.network.serverpackets.RelationChanged(p, relation, attackable));
				p.getKnownRelations().put(viewer.getObjectId(), new org.l2jmobius.gameserver.cache.RelationCache(relation, attackable));
			}
		});
		if (changed && (sent[0] > 0) && dbg())
		{
			dbg("SYS", "look/speed changed (speed " + (int) p.getStat().getMoveSpeed() + (p.isRunning() ? " run" : " walk") + ") - CharInfo sent to " + sent[0] + " player(s)");
		}
	}

	/** Every {@value #SEEK_PERIOD_MS} ms: debug state line, then the behaviour ({@link AiGoals#tick}). */
	private void tick()
	{
		try
		{
			if (dbg())
			{
				debugTick();
			}
			final Player p = _player;
			if ((p != null) && !p.isOnline())
			{
				if (!AiWorldHealth.shuttingDown()) // Core 07.12 (user quiz 07.12): the shutdown takes every bot out - no login again (08:21, 49 false relogins).
				{
					relogin(p);
				}
				return; // Core 15.11: the core took the bot out of the world (a closed store) - it logs in again.
			}
			if ((p != null) && watchTeleport(p))
			{
				return; // Being moved by somebody else (a GM): the teleport is finished in a moment.
			}
			if (p != null)
			{
				karmaClock(p); // Core 04.12 (user quiz 04.12): the karma is reset by force 30 min after the bot got it.
				_hunt.watchPetAttackers(p); // Core 04.12 (user quiz 04.12): a player hitting its pet hits it.
				_career.watch(p);
				_group.sample(p);
				_buffs.watchEffects(p); // Core 02.12 (quiz 02.12): buffs stripped at once (a monster's Cancel), monsters' debuffs - debug only.
				_supply.tick(System.currentTimeMillis(), !p.isDead() && (p.isInCombat() || _combat.isFighting())); // Core 06.12: fight hours only.
				_supply.lavish((p.getPvpFlag() > 0) || AiRaid.busy(this) || AiSiege.busy(this) || AiSignsDungeon.busy(this)); // ADR-1011: no thrift there.
				_coach.tick(); // Owner quiz 14.12: a model analysis refused by a busy chat model waits here (retry 15 s, up to 10 min).
				_deaths.watch(p); // User 25.12: the clock of its memory of deaths, the gear that ends a refusal.
				shadowWatch(p, System.currentTimeMillis()); // ADR-0107: the Shadow weapon off in town, on outside.
				gearWatch(p, System.currentTimeMillis()); // ADR-0101: gear that came into the bag (a pickup, a trade) is tried on.
				if ((++_slowTick % SLOW_TICKS) == 0)
				{
					// Companion (09.12, owner quiz): on service no supply meter, no shout for help, no paid profession (her level and professions follow the owner).
					final boolean companion = AiCompanion.serving(this) || AiDungeonLab.is(_name); // ADR-0143: the dungeon lab's bot asks nobody for help either.
					if (!companion)
					{
						supplyWindow(p);
					}
					useRecoveryScrolls(); // R4-fix2: scrolls bought earlier / looted.
					if (!companion)
					{
						helpTick(p);
						_hunt.professionCheck(); // N1: not only at a level-up.
					}
				}
				// Companion (09.12, owner quiz): on service the slow business of the other bots (groups, deals, clan, market, enchant) does not take her.
				if (!p.isDead() && !isEscaping() && !AiCompanion.serving(this) && !AiDungeonLab.is(_name)) // ADR-0143: nor a bot of the dungeon lab.
				{
					if (!AiRaid.busy(this) && !AiSiege.busy(this) && !AiFestival.busy(this))
					{
						_group.slowTick(p); // Gated inside (15 s). Core 18.11c: not while a clan raid / siege holds the bot (19.11b: the festival).
					}
					_buffs.slowTick(p); // Gated inside (75 s).
					_pvp.slowTick(p); // Gated inside (30 s).
					_rival.tick(p); // Core 17.11c: the fight over the place waits for the monsters on the bot, then starts; revenge, the vote.
					AiClanLife.slowTick(this, p); // Core 18.11c: war enemies on the location, pressure, trials of a live player.
					_bazaar.tick(p); // Core 15.11e: the market, gated inside (~10 min, out of a fight).
					_enchant.tick(p); // Core 28.11b: one enchant scroll on a worn piece, gated inside (out of a fight, 6 s).
					AiSignsTrade.marketTick(this, p); // Core 19.11b: the surplus Ancient Adena on the Market, gated inside (10 min).
					AiCrystal.tick(this, p); // ADR-0101: a crystallizer's orders of live players and its own Low pieces, gated inside (20 s / 10 min).
					AiRecipeQuest.tick(this, p, System.currentTimeMillis()); // ADR-1010: opens the scrolls of a recipe quest, gated inside (3 s).
					AiDwarfWork.tick(this, p); // ADR-1009: a crafter makes a thing for sale out of its spare materials, gated inside (10 min).
				}
			}
			if ((p != null) && waterGuard(p))
			{
				return; // Core 07.11: drowning - escapes to town.
			}
			if (isEscaping())
			{
				escapeTick(p);
				return; // Reading SoE / /unstuck: the bot stands and waits for the teleport.
			}
			if ((p != null) && AiSignsDungeon.riftTick(this, p))
			{
				// Core 06.12 (owner quiz 06.12): out of the Dimensional Rift - TEMPORARY until the rift is implemented.
				// 11.12 (ADR-0049): keep this call even then - riftTick's first line watches the dungeon guests and loads the class.
				// Owner 10.12: above the fight - rift rooms respawn aggressive monsters, a bot fighting them never reached this.
				_wdSince = 0;
				return;
			}
			if ((p != null) && !_combat.isFleeing() && AiLimits.tick(this, p))
			{
				_wdSince = 0; // Core 26.11c: a Destroyer being drained under the limits / its drainer - holds still for it.
				return;
			}
			if (_combat.isFighting() || _combat.isFleeing())
			{
				AiClanLife.inFight(this, p); // Core 18.11c: the raid tank takes the boss back, the Destroyer's Frenzy, a Bishop's mana.
				// 06.11: a fight with a monster (helping a partner) still runs away when about to die, like the hunt does.
				if ((p != null) && !p.isDead() && AiFrail.onItsOwn(p) && _combat.isFightingMonster() && _hunt.panicDue(p))
				{
					_combat.abandon("about to die - runs away");
					_hunt.panic(p);
				}
				return; // AiCombat drives the body during a fight / escape.
			}
			if ((p != null) && !p.isDead() && _hunt.isFleeing())
			{
				_hunt.panic(p); // R4-fix2b: running away from monsters, then SoE / unstuck - whatever mode the bot is in.
				return;
			}
			if ((p != null) && !p.isDead() && !p.isInsideZone(ZoneId.PEACE) && AiFrail.abandoned(p) && _hunt.panic(p))
			{
				return; // ADR-0133: hit while its party is far away - it leaves at once, whatever mode it is in.
			}
			if ((p != null) && !p.isDead() && _hunt.sweeping())
			{
				// Owner report 11.12 (quiz 11.12): a spoiled corpse is swept before anything else leads the bot away (the follow of the leader,
				// a new spot, a quest walk, a clan duty) - a few seconds; the sweep queue lets go by itself (AiReflex).
				return;
			}
			if ((p != null) && AiAgent.tick(this, p))
			{
				_wdSince = 0; // ADR-0095: the cloud agent leads this character by its commands (its own pump) - nothing else does meanwhile.
				return;
			}
			if ((p != null) && AiDungeonLab.tick(this, p))
			{
				_wdSince = 0; // ADR-0143: a bot of the dungeon lab is led only by the lab (the owner's buttons, commands by hand, its group's behaviour).
				return;
			}
			if ((p != null) && AiCompanion.serving(this))
			{
				// Companion (09.12, owner quiz): on service the business of the other bots (clan, siege, festival, feud, meetings, deals, groups, the "no exp" watchdog) does not take her.
				if (!AiCompanion.tick(this, p))
				{
					_goals.tick();
				}
				_wdSince = 0;
				return;
			}
			if ((p != null) && !p.isDead() && p.isInDuel() && _pvp.tick(p))
			{
				// ADR-0056 (a player's report 12.12: "the bot offered a duel and did not fight in it" while its party gathered for a raid):
				// a duel that has started comes before the clan duties, the festival, the meetings - they returned from the tick first and
				// the duel step below was never reached.
				_wdSince = 0;
				return;
			}
			if ((p != null) && AiCursed.tick(this, p))
			{
				_wdSince = 0; // Core 04.12 (user quiz 04.12): the holder of a cursed weapon hunts players, the hunters go for him, the sword is picked up.
				return;
			}
			if ((p != null) && _afterRes.tick(p))
			{
				_wdSince = 0; // User 25.12: after a resurrection - away from the monsters, the rest, to town for what is missing.
				return;
			}
			if ((p != null) && AiClanLife.tick(this, p))
			{
				_wdSince = 0; // A clan duty (siege, raid, peace talks, war hunt, revenge, help, pressure) is progress of its own.
				return;
			}
			if ((p != null) && !p.isDead() && AiFestival.tick(this, p))
			{
				_wdSince = 0; // Core 19.11b: the Festival of Darkness (the Oracle, the arena) is progress of its own.
				return;
			}
			if ((p != null) && AiFeudMuster.tick(this, p))
			{
				_wdSince = 0; // Core 04.12 (user quiz 04.12): the fallen of a fight over a place gather their people, buff and go back.
				return;
			}
			if ((p != null) && !p.isDead() && _meet.tick(p))
			{
				_wdSince = 0; // N1 watchdog: a meeting is progress of its own - a fresh window afterwards.
				return; // 06.11: walking to / fighting next to / trading with another bot it agreed to meet.
			}
			if ((p != null) && !p.isDead() && AiPkDrop.tick(this, p))
			{
				_wdSince = 0; // Core 03.12: walking to things that fell out of it / a friend at a death, or bringing a live player his.
				return;
			}
			if ((p != null) && !p.isDead() && AiClanBring.tick(this, p))
			{
				_wdSince = 0; // ADR-0088: a chief brings the clan's piece to the live player whose turn it is in the dressing queue.
				return;
			}
			if ((p != null) && !p.isDead() && _pvp.tick(p))
			{
				return; // Phase 2b: a duel is being set up / starts (both stand for the countdown).
			}
			if ((p != null) && _buffs.tick(p))
			{
				return; // Phase 2: a buff deal holds the bot (the buyer's pump drives it).
			}
			if ((p != null) && !p.isDead() && AiApproach.tick(this, p))
			{
				return; // ADR-0123: comes up to the one it answers / waits for the one who answers it (the pump walks).
			}
			if ((p != null) && !p.isDead() && assistLoop(p))
			{
				return; // Core 07.11: two bots assisting / following each other - this one hunts again.
			}
			if ((p != null) && !p.isDead() && p.isInParty() && !p.getParty().isLeader(p) && (_hunt.dungeonUntil() > 0) && AiSignsWalk.tick(this, p))
			{
				_wdSince = 0; // ADR-1005: a member of a party inside a Seven Signs dungeon walks it with its group (the leader - from AiSignsDungeon.tick).
				return;
			}
			if ((p != null) && !p.isDead() && _group.tick(p))
			{
				if (progressWatch(p))
				{
					return; // Core 07.11: a party standing without exp is broken up by the watchdog too.
				}
				return; // Phase 2: travelling to / waiting for the party leader.
			}
			if ((p != null) && progressWatch(p))
			{
				return; // N1: the watchdog moved the bot (SoE / unstuck) this tick.
			}
			_goals.tick();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBot: tick failed for " + _name, e);
			if (dbg())
			{
				dbg("SYS", "TICK EXCEPTION " + e);
			}
		}
	}

	/** Core 04.12: since when the bot is red (0 - not red); the karma is reset by force {@link AiKarma#KARMA_RESET_MS} later. */
	private long _karmaSince;

	/**
	 * Core 04.12 (user quiz 04.12: "if a bot cannot wash the karma off in 30 minutes - reset it by force", counted from getting it): the
	 * holder of a cursed weapon is left alone (its karma is the weapon's).
	 */
	private void karmaClock(Player p)
	{
		if ((p.getKarma() <= 0) || p.isCursedWeaponEquipped())
		{
			if ((_karmaSince > 0) && (p.getKarma() <= 0))
			{
				_hunt.karmaCleared();
			}
			_karmaSince = 0;
			return;
		}
		final long now = System.currentTimeMillis();
		if (_karmaSince == 0)
		{
			_karmaSince = now;
			if (dbg())
			{
				dbg("ZONE", "KARMA CLOCK: red now (karma " + p.getKarma() + ") - reset by force in " + (AiKarma.KARMA_RESET_MS / 60_000) + " min if not washed off");
			}
			// ADR-0086 (owner quiz 19.12): the core has just taken a PK-limited (coupon) weapon off - the spare of the bag goes on now,
			// not at the next equip check (the run of 19.12: up to 10 minutes with bare hands, a weapon lying in the bag).
			if (p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND) == null)
			{
				equipBestNow();
			}
			return;
		}
		if (!AiKarma.resetDue(_karmaSince, now, false))
		{
			return;
		}
		final int was = p.getKarma();
		p.setKarma(0);
		_karmaSince = 0;
		_hunt.karmaCleared();
		event("karma", "прошло полчаса - карма спала сама (" + was + "), имя снова белое");
		LOGGER.info("AiBot: " + _name + " karma " + was + " reset by force " + (AiKarma.KARMA_RESET_MS / 60_000) + " min after it came (user quiz 04.12).");
		if (dbg())
		{
			dbg("ZONE", "KARMA RESET by force: " + was + " -> 0 after " + (AiKarma.KARMA_RESET_MS / 60_000) + " min");
		}
	}

	// ---------------------------------------------------------------- debug log helpers (AiDebugLog)

	private boolean dbg()
	{
		return AiDebugLog.on(_name);
	}

	private void dbg(String category, String message)
	{
		AiDebugLog.log(_name, category, message);
	}

	/** Last movement order (for the STUCK lines). */
	String debugLastMove()
	{
		return _dbgLastMove;
	}
	
	void setLastMove(String text)
	{
		_dbgLastMove = text;
	}

	static String pos(WorldObject o)
	{
		return o == null ? "-" : o.getX() + "," + o.getY() + "," + o.getZ();
	}

	/** "Name#objectId Lv x hp y% d=distance" of any object (target, NPC, player). */
	static String describeObject(Player me, WorldObject o)
	{
		if (o == null)
		{
			return "none";
		}
		final StringBuilder sb = new StringBuilder();
		sb.append(o.getName()).append('#').append(o.getObjectId());
		if (o instanceof Creature c)
		{
			sb.append(" Lv").append(c.getLevel()).append(" hp ").append((int) ((100 * c.getCurrentHp()) / Math.max(1, c.getMaxHp()))).append('%');
			if (c.isAlikeDead())
			{
				sb.append(" DEAD");
			}
			if (onMe(c, me))
			{
				sb.append(" targets-me");
			}
		}
		if (me != null)
		{
			sb.append(" d=").append((int) me.calculateDistance2D(o));
		}
		sb.append(" at ").append(pos(o));
		return sb.toString();
	}

	/** Skill ids -> "Name(id)" list for the debug log. */
	static String skillNames(Player player, Collection<Integer> ids)
	{
		final List<String> names = new ArrayList<>();
		for (int id : ids)
		{
			final Skill s = player.getKnownSkill(id);
			names.add((s != null ? s.getName() : "?") + "(" + id + ")");
		}
		return names.toString();
	}

	/** Core 07.11: in a party of bots only, or assisting / following a bot (not a real player's party or command). */
	private boolean botsOnly(Player p)
	{
		if (p.isInParty())
		{
			for (Player m : p.getParty().getMembers())
			{
				if ((m != p) && !AiBotManager.getInstance().isBot(m))
				{
					return false;
				}
			}
			return true;
		}
		final String other = _goals.getModePlayer();
		return (other != null) && (AiBotManager.getInstance().getBot(other) != null);
	}

	/**
	 * Core 07.11 (07.11 night: Kirek ASSIST(Elos) and Elos following Kirek stood 77 min on a bridge in Heine; Fenard ASSIST(Dimix) and
	 * Dimix ASSIST(Fenard) 60 min in Gludin): two bots assisting / following each other wait for each other forever. The party
	 * leader (or the better damage dealer outside a party) hunts again; the other keeps assisting it.
	 * @return {@code true} if this bot was the one switched back to its own hunt this tick
	 */
	private boolean assistLoop(Player p)
	{
		final AiGoals.Mode mode = _goals.getMode();
		if (((mode != AiGoals.Mode.ASSIST) && (mode != AiGoals.Mode.FOLLOW)) || _goals.hasStep())
		{
			return false;
		}
		final AiBot other = _goals.getModePlayer() == null ? null : AiBotManager.getInstance().getBot(_goals.getModePlayer());
		final Player op = other == null ? null : other.getPlayer();
		if ((op == null) || other.getGoals().hasStep())
		{
			return false;
		}
		final AiGoals.Mode theirs = other.getGoals().getMode();
		if (((theirs != AiGoals.Mode.ASSIST) && (theirs != AiGoals.Mode.FOLLOW)) || !_name.equalsIgnoreCase(String.valueOf(other.getGoals().getModePlayer())))
		{
			return false;
		}
		final boolean iLead = p.isInParty() && (p.getParty().getLeader() == p);
		final boolean theyLead = op.isInParty() && (op.getParty().getLeader() == op);
		final boolean me = iLead || (!theyLead && ((AiGroup.leadScore(p) > AiGroup.leadScore(op)) || ((AiGroup.leadScore(p) == AiGroup.leadScore(op)) && (_name.compareToIgnoreCase(other.getName()) < 0))));
		if (dbg())
		{
			dbg("MODE", "ASSIST LOOP: " + mode + "(" + other.getName() + ") while " + other.getName() + " is " + theirs + "(" + _name + ") - " + (me ? "this bot hunts again" : other.getName() + " hunts again"));
		}
		if (me)
		{
			_goals.setMode(AiGoals.Mode.HUNT, null);
			return true;
		}
		other.getGoals().setMode(AiGoals.Mode.HUNT, null);
		return false;
	}

	/**
	 * Core 07.11 (07.11 night: 349 deaths "killed by" the bot itself, 15 bots in loops for hours - Coror 67 times in Dion town):
	 * the core's drowning ({@code WaterTask}: 1% of max HP a second after the breath gauge). (1) The "in water" zone flag of a bot
	 * stayed on far from any water (the bot also moved "swimming", without the ground): no WaterZone at its position - the flag is
	 * cleared and the breath task stopped. (2) Really in water longer than {@value #WATER_MAX_MS} ms - SoE (or /unstuck) to town.
	 * @return {@code true} if the bot started an escape this tick
	 */
	private boolean waterGuard(Player p)
	{
		if (p.isDead() || p.isTeleporting())
		{
			_waterSince = 0;
			return false;
		}
		final boolean flagged = p.isInsideZone(ZoneId.WATER);
		final boolean real = ZoneManager.getInstance().getZone(p, WaterZone.class) != null;
		if (flagged && !real)
		{
			int n = 0;
			while (p.isInsideZone(ZoneId.WATER) && (n < 16))
			{
				p.setInsideZone(ZoneId.WATER, false);
				n++;
			}
			p.stopWaterTask();
			p.broadcastUserInfo();
			_waterSince = 0;
			if (dbg())
			{
				dbg("WATER", "the 'in water' flag was on at " + pos(p) + " with no water zone there - cleared (" + n + "), breath gauge stopped, HP " + (int) p.getCurrentHp() + "/" + p.getMaxHp());
			}
			return false;
		}
		if (!flagged && p.isInWater())
		{
			p.stopWaterTask(); // A breath task without the zone: nothing to drown in.
		}
		if (!real)
		{
			_waterSince = 0;
			return false;
		}
		final long now = System.currentTimeMillis();
		if (_waterSince == 0)
		{
			_waterSince = now;
			return false;
		}
		if (((now - _waterSince) < WATER_MAX_MS) || isEscaping())
		{
			return false;
		}
		final long inWater = now - _waterSince;
		_waterSince = 0;
		if (dbg())
		{
			dbg("WATER", "in water for " + (inWater / 1000) + " s at " + pos(p) + ", HP " + (int) p.getCurrentHp() + "/" + p.getMaxHp() + " - escapes before drowning");
		}
		// ADR-0056 (run 12.12: 53 escapes from water, 41 of them in the lake on the road to Thalia - the same bots walked the same road
		// into it again and again, quest 408 passed by nobody): the place is remembered as a trap, the roads over it are avoided.
		if (AiLearned.addTrap(p.getX(), p.getY(), p.getZ(), _name) && dbg())
		{
			dbg("WATER", "TRAP saved at " + pos(p) + " - the roads through this water are avoided by every bot");
		}
		_move.reset();
		_hunt.replan("drowning in water");
		event("danger", "чуть не утонул" + _persona.g("", "а") + " - выбрал" + _persona.g("ся", "ась") + " в город");
		if (!useEscapeScroll("drowning: in water too long"))
		{
			teleportToTown("drowning: in water too long, no Scroll of Escape - unstuck");
		}
		return true;
	}

	/**
	 * N1 progress watchdog (see {@link #WATCH_MOVE}). Progress = exp gained or {@value #WATCH_MOVE} away from the anchor (a death
	 * and a teleport count as moving: the death ladder is AiCoach's job). Not watched: player orders (STAY / FOLLOW / plan steps),
	 * a party, a private store, a fight, a raid / event / siege.
	 * @return {@code true} if the bot was teleported this tick
	 */
	private boolean progressWatch(Player p)
	{
		final long now = System.currentTimeMillis();
		// Core 07.11: a party of bots and an assist of a bot are watched too (not a real player's party / command).
		final boolean botLed = botsOnly(p);
		final boolean watched = !_group.waitsForParty(p) && !AiQuestMates.waits(this, p) && !_hunt.inQueue() && !p.isDead() && !p.isTeleporting() && !AiSiege.busy(this) && !_goals.hasStep() && !AiSocial.isSelling(p) && !_combat.isGroupBusy() && ((((_goals.getMode() == AiGoals.Mode.HUNT) && !p.isInParty()) || (botLed && ((_goals.getMode() == AiGoals.Mode.HUNT) || (_goals.getMode() == AiGoals.Mode.ASSIST) || (_goals.getMode() == AiGoals.Mode.FOLLOW)))));
		final long exp = p.getExp();
		final double away = Math.hypot(p.getX() - _wdX, p.getY() - _wdY);
		// Core 08.11 (08.11 06:52: Kaleth joined Seran and left the same millisecond - "stands 6 min without exp", the window of his
		// solo minutes): joining, leaving or a new member is a fresh start.
		final long party = p.isInParty() ? ((p.getParty().getLeaderObjectId() * 8L) + p.getParty().getMemberCount()) : 0;
		final boolean partyChanged = party != _wdParty;
		_wdParty = party;
		if (!watched || partyChanged || (_wdSince == 0) || (exp > _wdExp) || (away > WATCH_MOVE) || _group.isGathering())
		{
			_wdX = p.getX();
			_wdY = p.getY();
			_wdZ = p.getZ();
			_wdSince = now;
			_wdExp = exp;
			_wdStage = 0;
			_wdAway = 0;
			return false;
		}
		_wdExp = Math.min(_wdExp, exp); // A death costs exp: not progress, and the next gain still counts.
		_wdAway = Math.max(_wdAway, away);
		final long elapsed = now - _wdSince;
		final WatchStep step = watchStep(botLed && (p.isInParty() || (_goals.getMode() != AiGoals.Mode.HUNT)), _wdStage, elapsed);
		if (step == WatchStep.LEAVE_GROUP)
		{
			// Core 07.11: no exp for 5 min in a party of bots / assisting a bot - the group is broken (deadlock, a leader on a trip,
			// a leader standing in water...); this bot leaves it and hunts on its own.
			if (dbg())
			{
				dbg("STUCK", "WATCHDOG GROUP: no exp for " + (elapsed / 60_000) + " min, moved at most " + (int) _wdAway + " (mode " + _goals.describe() + (p.isInParty() ? ", party of " + p.getParty().getMemberCount() + " led by " + p.getParty().getLeader().getName() : "") + ", group: " + _group.panelLine() + ") - leaves the group, hunts on its own");
			}
			if (p.isInParty())
			{
				_group.leave("группа стоит на месте " + (elapsed / 60_000) + " мин без опыта", false);
			}
			_goals.setMode(AiGoals.Mode.HUNT, null);
			_move.reset();
			_wdSince = 0;
			event("blocked", "мы с группой " + (elapsed / 60_000) + " минут стояли без толку - пошёл" + _persona.g("", "ла") + " охотиться сам" + _persona.g("", "а"));
			return false;
		}
		if (step == WatchStep.REPLAN)
		{
			_wdStage = 1;
			if (dbg())
			{
				dbg("STUCK", "WATCHDOG 1: no exp and within " + (int) _wdAway + " of " + _wdX + "," + _wdY + "," + _wdZ + " for " + (elapsed / 60_000) + " min (mode " + _goals.describe() + _goals.debugTrip() + ", last order: " + _dbgLastMove + ") - the hunt re-plans from town");
			}
			_move.reset();
			_hunt.replan("watchdog: no progress for " + (elapsed / 60_000) + " min");
			// Core 07.11 (07.11 night: Isus stood 10 h in Dion - its quest needed a 10 700 teleport, it had 385 adena): the quest that
			// holds the bot waits 30 min; the hunt earns meanwhile.
			_quest.pause(now + (30 * 60_000L), p.getLevel() + 1);
			event("blocked", "уже " + (elapsed / 60_000) + " минут топчусь на одном месте без толку - начинаю заново из ближайшего города");
			return false;
		}
		if (step == WatchStep.ESCAPE)
		{
			_wdStage = 2;
			final boolean inTown = p.isInsideZone(ZoneId.PEACE);
			final boolean trap = !inTown && (_wdAway < WATCH_TRAP_MOVE);
			if (dbg())
			{
				dbg("STUCK", "WATCHDOG 2: still no progress after " + (elapsed / 60_000) + " min, moved at most " + (int) _wdAway + " from " + _wdX + "," + _wdY + "," + _wdZ + (trap ? " - TRAP saved" : "") + (inTown ? " - in town, re-plans again" : " - escapes to town"));
			}
			if (trap && AiLearned.addTrap(_wdX, _wdY, _wdZ, _name))
			{
				event("blocked", "застрял" + _persona.g("", "а") + " в яме у " + _wdX + "," + _wdY + " - запомнил" + _persona.g("", "а") + " это место, другие боты будут его обходить");
			}
			_move.reset();
			_hunt.replan("watchdog: no progress for " + (elapsed / 60_000) + " min");
			_wdSince = 0; // A fresh window after the escape.
			if (inTown && (_wdAway >= WATCH_TRAP_MOVE))
			{
				return false;
			}
			if (p.getKarma() > 0)
			{
				return false; // Core 16.11: a red name is not thrown to a chaotic point - the hunt's replan found it monsters near (AiHunt.karmaHunt).
			}
			if (inTown)
			{
				// Core 06.11b: in town, but not even 600 away in 14 min (06.11: Peros 57 min, Ulvin 85 min in clan hall doors).
				teleportToTown("N1 watchdog: no progress for " + (elapsed / 60_000) + " min, stands in town - unstuck");
				event("teleport", "застрял" + _persona.g("", "а") + " прямо в городе - /unstuck");
				return true;
			}
			if (!useEscapeScroll("N1 watchdog: no progress for " + (elapsed / 60_000) + " min"))
			{
				teleportToTown("N1 watchdog: no progress for " + (elapsed / 60_000) + " min, no Scroll of Escape - unstuck");
			}
			event("teleport", "вернул" + _persona.g("ся", "ась") + " в город: застрял" + _persona.g("", "а") + " и не мог" + _persona.g("", "ла") + " выбраться " + (elapsed / 60_000) + " минут");
			return true;
		}
		return false;
	}

	/**
	 * Debug log every tick: changes of target / AI intention / autoplay, STUCK (wants to move but does not move),
	 * IDLE (stands without a target), and a full STATE line every StateEvery ticks.
	 */
	private void debugTick()
	{
		final Player p = _player;
		if (p == null)
		{
			return;
		}
		final String intention = String.valueOf(p.getAI().getIntention());
		final WorldObject target = p.getTarget();
		final String targetKey = target == null ? "" : String.valueOf(target.getObjectId());
		if (!targetKey.equals(_dbgLastTarget))
		{
			dbg("COMBAT", "target -> " + describeObject(p, target));
			_dbgLastTarget = targetKey;
		}
		if (!intention.equals(_dbgLastIntention))
		{
			dbg("MODE", "AI intention " + (_dbgLastIntention.isEmpty() ? "-" : _dbgLastIntention) + " -> " + intention);
			_dbgLastIntention = intention;
		}
		final boolean auto = p.isAutoPlaying();
		if (auto != _dbgLastAuto)
		{
			dbg("HUNT", "autoplay is now " + (auto ? "ON" : "OFF"));
			_dbgLastAuto = auto;
		}

		final double moved = Math.hypot(p.getX() - _dbgLastX, p.getY() - _dbgLastY);
		final boolean wantsMove = p.isMoving() || "MOVE_TO".equals(intention) || "FOLLOW".equals(intention);
		if (wantsMove && (moved < 40) && !p.isDead() && !p.isTeleporting() && !p.isCastingNow() && !p.isAttackingNow())
		{
			_dbgStill++;
			if (_dbgStill >= 2)
			{
				dbg("STUCK", "wants to move (intention " + intention + ", moving=" + p.isMoving() + ") but moved " + (int) moved + " in the last tick, " + _dbgStill + " tick(s) in a row, at " + pos(p) + ", move destination " + p.getXdestination() + "," + p.getYdestination() + "," + p.getZdestination() + ", last order: " + _dbgLastMove + (p.isMovementDisabled() ? ", MOVEMENT DISABLED" : "") + (p.isRooted() ? ", ROOTED" : "") + (p.isImmobilized() ? ", IMMOBILIZED" : "") + ", load " + ((100 * p.getCurrentLoad()) / Math.max(1, p.getMaxLoad())) + "%");
			}
		}
		else
		{
			_dbgStill = 0;
		}
		final boolean idle = !p.isMoving() && (target == null) && !p.isInCombat() && !p.isSitting() && !p.isDead() && !p.isCastingNow() && !AiSocial.isSelling(p);
		_dbgIdle = idle ? _dbgIdle + 1 : 0;
		if ((_dbgIdle > 0) && ((_dbgIdle % 5) == 0))
		{
			dbg("IDLE", "stands idle " + (_dbgIdle * (SEEK_PERIOD_MS / 1000)) + " s at " + pos(p) + ", mode " + _goals.describe() + _goals.debugTrip() + ", intention " + intention + ", autoplay " + auto + ", last order: " + _dbgLastMove);
		}
		_dbgLastX = p.getX();
		_dbgLastY = p.getY();

		if ((++_dbgTicks % AiDebugLog.stateEvery()) == 0)
		{
			final AiData.Zone zone = _hunt.currentZone();
			final Location home = _home;
			dbg("STATE", "at " + pos(p) + " Lv" + p.getLevel() + " " + p.getPlayerClass() + " HP " + (int) p.getCurrentHp() + "/" + p.getMaxHp() + " MP " + (int) p.getCurrentMp() + "/" + p.getMaxMp() + " adena " + p.getAdena() + " exp " + p.getExp() + " load " + ((100 * p.getCurrentLoad()) / Math.max(1, p.getMaxLoad())) + "%" //
				+ " | mode " + _goals.describe() + _goals.debugTrip() + _intent.describe() + (isEscaping() ? " | " + escapeText() : "") + (AiPull.active(this) ? " | " + AiPull.text(this) : "") //
				+ " | zone " + (zone == null ? "none" : "#" + zone.id() + " " + zone.name() + " spot d=" + (int) zone.spotDistance(p.getX(), p.getY()) + "/" + zone.spots().length + " spots") + (home == null ? "" : " home d=" + (int) p.calculateDistance2D(home)) + (_move.roadText().isEmpty() ? "" : " | " + _move.roadText()) //
				+ " | AI " + intention + " target " + describeObject(p, target) //
				+ " | " + (p.isMoving() ? "moving->" + p.getXdestination() + "," + p.getYdestination() + "," + p.getZdestination() + " " : "") + (auto ? "auto " : "") + (p.isInCombat() ? "combat " : "") + (p.isCastingNow() ? "casting " : "") + (p.isAttackingNow() ? "attacking " : "") + (p.isSitting() ? "sitting " : "") + (p.isInParty() ? "party " : "") + (p.isInsideZone(ZoneId.PEACE) ? "peace " : "") + (AiSocial.isSelling(p) ? "store " : "") + (p.isMovementDisabled() ? "move-disabled " : ""));
		}
	}
	
	/** HUNT mode body (called by AiGoals.tick), see {@link AiHunt}. */
	void huntTick()
	{
		_hunt.tick();
	}
	
	/**
	 * Who a creature fights. 06.11 22:09 (Iska killed on the way to Peros while the errand ignored the attackers): a monster's own
	 * target ({@code getTarget()}) is set only for its skill casts - a melee monster that chases and hits a player keeps it empty, the
	 * victim is its AI's attack target. So: the AI's attack target while the AI attacks, else the creature's target.
	 * @return the creature it fights, or {@code null}
	 */
	static Creature victimOf(Creature c)
	{
		if ((c == null) || c.isAlikeDead())
		{
			return null;
		}
		if (c.hasAI() && (c.getAI().getIntention() == Intention.ATTACK))
		{
			final Creature attacked = c.getAI().getAttackTarget();
			if ((attacked != null) && !attacked.isDead())
			{
				return attacked;
			}
		}
		return c.getTarget() instanceof Creature t ? t : null;
	}

	/** @return {@code true} if the live creature fights (or chases) {@code player} */
	static boolean onMe(Creature c, Player player)
	{
		return (player != null) && (victimOf(c) == player);
	}

	/**
	 * 06.11 (Peros watched monsters kill Iska): the monster that fights {@code victim} nearest to it, within {@code range} of this
	 * bot, that this bot may attack; {@code null} if none.
	 */
	Monster attackerOf(Player victim, int range)
	{
		final Player me = _player;
		if ((me == null) || (victim == null) || victim.isDead() || (me.calculateDistance2D(victim) > (range + 900)))
		{
			return null;
		}
		Monster best = null;
		double bestD = Double.MAX_VALUE;
		for (Monster m : World.getVisibleObjectsInRange(victim, Monster.class, 900, m -> onMe(m, victim)))
		{
			if ((me.calculateDistance2D(m) > range) || m.isInsideZone(ZoneId.PEACE) || !m.isAutoAttackable(me))
			{
				continue;
			}
			final double d = victim.calculateDistance2D(m);
			if (d < bestD)
			{
				best = m;
				bestD = d;
			}
		}
		return best;
	}

	/** Name of whom the creature fights, "?" if nobody (debug lines). */
	static String victimName(Creature c)
	{
		final Creature v = victimOf(c);
		return v == null ? "?" : v.getName();
	}

	/** A monster attacks the bot or runs after it (R4-fix2b: within {@value AiHunt#CHASE_RANGE}, was 700 - a monster aggroed while the bot ran past was noticed only when it hit). */
	boolean isUnderAttack()
	{
		final Player player = _player;
		return (player != null) && (World.getNearestVisibleObjectInRange(player, Monster.class, AiHunt.CHASE_RANGE, m -> onMe(m, player)) != null);
	}
	
	/** Level reached (also called on spawn): skills, paid profession, auto skills - see {@link AiHunt#onLevelUp}. */
	void onLevelUp()
	{
		_hunt.onLevelUp();
		final Player player = _player;
		if (player != null)
		{
			_persona.recallByLevel(player.getLevel()); // Core 18.11: a part of the past comes back with the level.
		}
	}

	/**
	 * Core 18.11 (квиз 18.11 «я пишу основу», «каждому новому боту — красивая и не одинаковая биография»): the past of the bot
	 * (AiDossier) is assembled on its first entry since Core 18.11 - from the rarest pieces of kb\bio_library.json; sections below
	 * its level are remembered silently; ~12 % of new dossiers link the bot with a living bot of its race as kin.
	 */
	private void ensureDossier(Player player)
	{
		if ((_persona.dossier() != null) || !AiDossier.ready())
		{
			return;
		}
		final AiDossier d = AiDossier.create(_persona, _career.role().name(), player.getLevel());
		if (d == null)
		{
			return;
		}
		_persona.setDossier(d);
		final java.util.List<AiPersona> living = new java.util.ArrayList<>();
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			if (b != this)
			{
				living.add(b.getPersona());
			}
		}
		final AiPersona kin = AiDossier.linkKin(_persona, living, new java.util.Random());
		_persona.save();
		if (kin != null)
		{
			kin.save();
		}
		LOGGER.info("AiBot: " + _name + " - dossier assembled (home " + d.home() + ", " + d.forgotten().size() + " part(s) still forgotten" + (kin != null ? ", kin " + kin.getName() : "") + ").");
		if (dbg())
		{
			dbg("STORY", "DOSSIER: " + d.fullText().replace('\n', ' ').trim() + (kin != null ? " | KIN " + kin.getName() : ""));
		}
	}
	
	/**
	 * Core 26.11b (the craft lab, 26.11 20:40-20:51: 28 of 31 lab bots "hunted" the empty Giran square - relocate set a player's "hunt
	 * here" spot there, kept even when empty): moves the bot to the point, makes it the home point only - the hunt chooses a zone by level.
	 */
	void placeAt(Location location)
	{
		final Player player = _player;
		_home = new Location(location.getX(), location.getY(), location.getZ());
		if (player != null)
		{
			stopHunting();
			final String from = pos(player);
			teleport(player, _home);
			_hunt.forgetZone();
			if (dbg())
			{
				dbg("TELEPORT", "placed (craft lab): " + from + " -> " + pos(player) + ", the hunt chooses a zone by level");
			}
			ThreadPool.schedule(() -> _goals.setMode(AiGoals.Mode.HUNT, null), 2000);
		}
	}

	/** Moves the bot to the given point and makes it the new hunting home. */
	void relocate(Location location)
	{
		final Player player = _player;
		_home = new Location(location.getX(), location.getY(), location.getZ());
		if (player != null)
		{
			stopHunting();
			final String from = pos(player);
			teleport(player, _home);
			if (dbg())
			{
				dbg("TELEPORT", "relocate (GM recall / spawn spot): " + from + " -> " + pos(player) + ", new hunting home");
			}
			setHomeHere();
			ThreadPool.schedule(() -> _goals.setMode(AiGoals.Mode.HUNT, null), 2000);
		}
	}

	/**
	 * Called by AiBotManager when this bot died: revive in the nearest town (before the 10 s offline-play logout),
	 * rest there, then go back to the hunting home.
	 */
	void onDeath(String killer, int killerLevel)
	{
		if (dbg())
		{
			final Player p = _player;
			dbg("DEATH", "killed by " + killer + " at " + pos(p) + ", mode " + _goals.describe() + _goals.debugTrip() + ", adena " + (p == null ? 0 : p.getAdena()) + " - revive in town in " + REVIVE_DELAY_MS + " ms");
		}
		_afterRes.died();
		_deaths.note(_player, killer, AiHunt.killerNpc(_player, killer, killerLevel)); // User 25.12: before AiCoach - it counts by this memory.
		_hunt.onDeath(_player, killer, killerLevel, false); // R4-fix2b: the facts go to AiCoach.
		if (_hunt.dungeonUntil() > 0)
		{
			AiSignsDungeon.endOuting(this, _player, AiSignsDungeon.OutingEnd.DEATH, killer); // Core 01.12b: dead - the dungeon outing is over at once.
		}
		AiSignsDungeon.dropPrep(this, "death"); // Core 01.12b: no buffs bought for an outing any more.
		_career.onDeath();
		stopHunting();
		_move.reset();
		if (AiDungeonLab.onDeath(this, killer))
		{
			return; // ADR-0143: a bot of the dungeon lab lies where it fell until the owner's "everybody to the start".
		}
		// Core 19.11 (user 19.11 quiz): a reviver of the party / clan near, a raid or a siege - it lies and waits for a resurrection.
		if (AiRevive.awaitRes(this, _player))
		{
			event("death", "погиб (убил " + killer + "), лежит и ждёт воскрешения союзников");
			if (dbg())
			{
				dbg("DEATH", "waits for a resurrection up to " + (AiRevive.RES_WAIT_MS / 1000) + " s (reviver / live party member near / raid / siege)");
			}
			_deathAt = System.currentTimeMillis();
			ThreadPool.schedule(this::resWait, 3000);
			return;
		}
		event("death", "погиб (убил " + killer + "), очнулся в городе");
		ThreadPool.schedule(() -> reviveAt(TeleportWhereType.TOWN), REVIVE_DELAY_MS);
	}

	private volatile long _deathAt;

	/**
	 * Core 19.11: the wait for a resurrection - accepts the allies' Resurrection (a bot has no dialog to click), after 30 s in a siege
	 * revives at the flag (attacker) / the castle (defender), and goes to town when nobody can revive it any more or after
	 * {@value AiRevive#RES_WAIT_MS} ms.
	 */
	private void resWait()
	{
		final Player player = _player;
		if (player == null)
		{
			return;
		}
		if (player.isDead() && player.isReviveRequested())
		{
			player.reviveAnswer(1);
		}
		if (!player.isDead())
		{
			AiRevive.stillWaiting(this, player);
			event("res", "воскрешён союзниками");
			if (dbg())
			{
				dbg("DEATH", "resurrected by the allies at " + pos(player));
			}
			if (_afterRes.afterRes(player))
			{
				return; // User 25.12 (the run of 25.12: got up with 10 % HP and walked on): it looks at itself first (tick).
			}
			ThreadPool.schedule(() -> _goals.setMode(_goals.getMode(), _goals.getModePlayer()), 2000);
			return;
		}
		// Core 26.11 (user quiz 26.11 #9): in a siege - lie while a resurrection comes sooner than rising at the flag / in the castle and
		// walking back with a group (AiSiegeWar's time count); rise then, and wait for the group there.
		if (AiSiege.busy(this))
		{
			if (AiSiegeWar.getUp(this, player))
			{
				AiRevive.stillWaiting(this, null);
				reviveAt(AiSiege.reviveWhere(this));
				AiSiegeWar.onRisen(this);
				return;
			}
			ThreadPool.schedule(this::resWait, 3000);
			return;
		}
		if (!AiRevive.stillWaiting(this, player))
		{
			event("death", "никто не воскресил - в город");
			reviveAt(TeleportWhereType.TOWN);
			return;
		}
		AiRevive.handOver(this, player); // ADR-0117: nobody alive can resurrect - its scrolls go to a survivor that came to it.
		ThreadPool.schedule(this::resWait, 3000);
	}

	/**
	 * Core 26.11 (user quiz 26.11 #1): the bot takes its place in its clan as a player's EnterWorld does
	 * ({@code ClanMember#setPlayer}) - without it, after a server restart the clan saw the bot offline: no leader for the siege
	 * registration, no Seal of Ruler / Build Headquarters for a leader bot, no clan skills; with hook H10 the core counts it online.
	 */
	private static void linkClan(Player player)
	{
		final org.l2jmobius.gameserver.entity.clan.Clan clan = player.getClan();
		final org.l2jmobius.gameserver.entity.clan.ClanMember member = clan == null ? null : clan.getClanMember(player.getObjectId());
		if ((member != null) && (member.getPlayer() != player))
		{
			member.setPlayer(player);
		}
	}

	/** Revives the dead bot at a town / the siege flag / the castle and puts it back to work. */
	private void reviveAt(TeleportWhereType where)
	{
		{
			final Player player = _player;
			if ((player == null) || !player.isDead())
			{
				return;
			}
			final String from = pos(player);
			player.doRevive();
			player.setCurrentHpMp(player.getMaxHp(), player.getMaxMp());
			player.teleToLocation(where);
			finishTeleport(player);
			if (dbg())
			{
				dbg("TELEPORT", "revived and sent to town: " + from + " -> " + pos(player) + ", back to work in " + RETURN_HOME_DELAY_MS + " ms");
			}
			if ((player.getKarma() > 0) && (where == TeleportWhereType.TOWN))
			{
				// Core 01.12b (user quiz 01.12, bug #1: Wilos, Maran - revived by the town with karma, killed by its Patrol / Kosmos again and
				// again): no rest and no business in town - out of the guards' circle to monsters, the karma washed off first.
				_hunt.revivedWithKarma("revived with karma " + player.getKarma() + " at " + pos(player));
				if (dbg())
				{
					dbg("DEATH", "revived with karma " + player.getKarma() + " at " + pos(player) + " - no town business, to monsters away from the guards first");
				}
			}
			else if (!AiSiege.busy(this))
			{
				_goals.checkTripSoon(); // Already in town: restock / sell / upgrade before going back (Core 27.11e: not from a siege).
				if (where == TeleportWhereType.TOWN)
				{
					_afterRes.afterTown(player); // User 25.12: the consumables and the buffs before it goes back.
				}
			}
			ThreadPool.schedule(() ->
			{
				final Player p = _player;
				final Location home = _home;
				if ((p == null) || p.isDead())
				{
					return;
				}
				// HUNT: huntTick walks back to the zone from town, like a human after death.
				// Re-apply the current mode (HUNT hunts again, ASSIST/FOLLOW walk back to their player).
				if (dbg())
				{
					dbg("DEATH", "rested in town at " + pos(p) + ", resumes mode " + _goals.getMode() + (home == null ? "" : ", home " + home.getX() + "," + home.getY() + "," + home.getZ() + " d=" + (int) p.calculateDistance2D(home)));
				}
				ThreadPool.schedule(() -> _goals.setMode(_goals.getMode(), _goals.getModePlayer()), 2000);
			}, where == TeleportWhereType.TOWN ? RETURN_HOME_DELAY_MS : 3000);
		}
	}

	/**
	 * Teleports a client-less player. {@code Creature.teleToLocation} only decays the object and waits for the client's
	 * {@code Appearing} packet to call {@code onTeleported()} (it does so itself only for a DETACHED client, not for a null one).
	 * A bot has no client, so without this it would stay invisible ("offline") after every teleport.
	 */
	private static void teleport(Player player, Location location)
	{
		player.teleToLocation(location);
		finishTeleport(player);
	}
	
	private static void finishTeleport(Player player)
	{
		if (player.isTeleporting())
		{
			player.onTeleported();
		}
	}

	/**
	 * 06.11 22:10 (user: "I summoned Iska with the admin teleport - he did not appear; I can go to him, but I do not see him, he froze
	 * invisible"): a teleport made by somebody else - a GM's //recall, //teleport, the admin panel, a script - is the core's
	 * {@code teleToLocation} alone, which decays the bot and waits for its client's {@code Appearing}. Own teleports finish at once
	 * ({@link #finishTeleport}); one still pending after {@value #EXTERNAL_TELEPORT_MS} ms is somebody else's: finished here.
	 */
	private static final long EXTERNAL_TELEPORT_MS = 1200;
	private final Object _teleportLock = new Object();
	private long _teleportSeen;
	private int _lastX;
	private int _lastY;
	private int _lastZ;

	/** @return {@code true} while the bot is being teleported (nothing else runs); finishes a teleport made by somebody else */
	private boolean watchTeleport(Player p)
	{
		synchronized (_teleportLock)
		{
			if (!p.isTeleporting())
			{
				_teleportSeen = 0;
				if (p.isSpawned())
				{
					_lastX = p.getX();
					_lastY = p.getY();
					_lastZ = p.getZ();
				}
				return false;
			}
			final long now = System.currentTimeMillis();
			if (_teleportSeen == 0)
			{
				_teleportSeen = now;
				return true;
			}
			if ((now - _teleportSeen) < EXTERNAL_TELEPORT_MS)
			{
				return true;
			}
			_teleportSeen = 0;
			onExternalTeleport(p);
			return true;
		}
	}

	private void onExternalTeleport(Player p)
	{
		final String from = _lastX + "," + _lastY + "," + _lastZ;
		final int jump = (int) Math.hypot(p.getX() - _lastX, p.getY() - _lastY);
		finishTeleport(p);
		Player gm = null;
		for (Player o : World.getVisibleObjectsInRange(p, Player.class, 500))
		{
			if (o.isGM() && o.isOnline() && !AiBotManager.getInstance().isBot(o) && ((gm == null) || (p.calculateDistance2D(o) < p.calculateDistance2D(gm))))
			{
				gm = o;
			}
		}
		afterMovedBy(p, gm, from, jump);
	}

	/**
	 * GM panel [Summon]: the bot is teleported next to the GM - its hunting home stays (unlike //aibot recall) - and knows who did it.
	 * @return a short English result for the panel
	 */
	String summonTo(Player gm)
	{
		final Player p = _player;
		if ((p == null) || p.isDead() || (gm == null))
		{
			return _name + " is dead or offline.";
		}
		synchronized (_teleportLock)
		{
			final String from = pos(p);
			final int jump = (int) p.calculateDistance2D(gm);
			teleport(p, new Location(gm.getX(), gm.getY(), gm.getZ()));
			afterMovedBy(p, gm, from, jump);
		}
		return _name + " summoned (" + (p.isTeleporting() ? "STILL TELEPORTING" : "visible") + ").";
	}

	/** Companion (09.12): moves the bot to a point at once (the owner called from far away / the way is closed / it is stuck). Home and mode stay. */
	boolean jumpTo(Location where, String why)
	{
		final Player p = _player;
		if ((p == null) || (where == null) || p.isDead() || p.isTeleporting() || isEscaping())
		{
			return false;
		}
		final String from;
		final int jump;
		synchronized (_teleportLock)
		{
			from = pos(p);
			jump = (int) Math.hypot(where.getX() - p.getX(), where.getY() - p.getY());
			halt(); // The walk is dropped: AiMove plans afresh from the new point, its stuck counters start there.
			teleport(p, new Location(where.getX(), where.getY(), where.getZ()));
			// Own teleport, finished at once: watchTeleport must not take it for somebody else's.
			_teleportSeen = 0;
			_lastX = p.getX();
			_lastY = p.getY();
			_lastZ = p.getZ();
		}
		_wdSince = 0; // A fresh window of the progress watchdog from the new point.
		if (dbg())
		{
			dbg("TELEPORT", "jump (" + why + "): " + from + " -> " + pos(p) + " (" + jump + " away), home and mode kept" + (p.isTeleporting() ? " STILL TELEPORTING" : ""));
		}
		return true;
	}

	/** After somebody else moved the bot: its walk is planned again from here, it remembers it and thanks the GM. */
	private void afterMovedBy(Player p, Player gm, String from, int jump)
	{
		_move.reset();
		_hunt.setHunting(false);
		final String where = AiRoutes.areaName(p.getX(), p.getY());
		if (dbg())
		{
			dbg("TELEPORT", "moved by " + (gm != null ? "GM " + gm.getName() : "somebody else (not by itself)") + ": " + from + " -> " + pos(p) + " (" + jump + " away)" + (p.isTeleporting() ? " STILL TELEPORTING" : " - teleport finished for the client-less bot, visible again") + "; the walk is planned again from here");
		}
		event("teleport", gm != null ? "ГМ " + gm.getName() + " перенёс меня к себе (" + where + ")" : "меня перенесло в " + where + " - не сам" + _persona.g("", "а"));
		if (gm == null)
		{
			return;
		}
		final String line = Rnd.get(3) == 0 ? "Ого, " + gm.getName() + ", спасибо, что подкинул!" : Rnd.get(2) == 0 ? "Опа, я тут. Спасибо!" : "О, перенесло. Спасибо, " + gm.getName() + "!";
		ThreadPool.schedule(() ->
		{
			final Player me = _player;
			if ((me != null) && !me.isDead() && gm.isOnline() && (me.calculateDistance2D(gm) < 1500))
			{
				AiSocial.sayNear(me, line);
			}
		}, 1500 + Rnd.get(1500));
	}

	// ---------------------------------------------------------------- primitives used by AiGoals
	
	void setHunting(boolean hunting)
	{
		_hunt.setHunting(hunting);
	}
	
	Player findPlayer(String name)
	{
		final Player player = name == null ? null : World.getPlayer(name);
		return (player != null) && player.isOnline() ? player : null;
	}
	
	boolean isNear(Player other, int distance)
	{
		final Player player = _player;
		return (player != null) && (other != null) && (player.calculateDistance3D(other) <= distance);
	}
	
	boolean isMoving()
	{
		final Player player = _player;
		return (player != null) && player.isMoving();
	}
	
	/**
	 * Walks towards a point around obstacles ({@link AiMove}); call every tick while the goal is wanted.
	 * @param why goal in plain Russian (also shown to the chat persona while the bot is stuck)
	 */
	AiMove.Result go(int x, int y, int z, int arrive, String why)
	{
		return _move.go(x, y, z, arrive, why);
	}
	
	void clearTarget()
	{
		final Player player = _player;
		if (player != null)
		{
			if (dbg() && (player.getTarget() != null))
			{
				dbg("COMBAT", "target cleared (was " + describeObject(player, player.getTarget()) + ")");
			}
			player.setTarget(null);
		}
	}
	
	/**
	 * @param leader player the bot protects
	 * @return what the leader attacks, or a monster attacking the leader or the bot, or {@code null}
	 */
	Creature findThreat(Player leader)
	{
		final Player player = _player;
		if (player == null)
		{
			return null;
		}
		// ADR-0108 (owner quiz 24.12, round 3): the monster of its pair - before the peel and the leader's target: a monster on a mate of another
		// pair is that pair's; one that is nobody's (AiHunt.unshared) goes by the rules below. A mystic with a live pet gets a new one only from
		// the autoplay's socket (the pet first) - AiGoals.idleHunt keeps the hunt on for it.
		final Monster ofPair = AiHunt.pairMob(player, leader);
		if ((ofPair != null) && _hunt.unshared(player, _hunt.pressing(player)).isEmpty())
		{
			return AiHunt.petLeads(player, ofPair) ? null : ofPair;
		}
		// Phase 2b (user): a mob on a healer / mage of the party first - fighters pull it off (mages and supports do not).
		if (!AiGroup.isSupport(player) && !AiGroup.isMystic(player))
		{
			final Monster peel = AiCombat.peelTarget(player, THREAT_RANGE);
			if ((peel != null) && !AiHunt.otherPair(player, peel)) // ADR-0108 (round 3): another pair of the party is on it already.
			{
				return peel;
			}
		}
		// Core 04.12 (user quiz 04.12: "a monster hits the pet, the group stands and watches"): a monster on a pet of the party is a threat too.
		final Monster onPet = AiHunt.petThreat(player, THREAT_RANGE);
		if ((onPet != null) && !AiHunt.otherPair(player, onPet) && !AiHunt.tooStrong(player, onPet))
		{
			return onPet;
		}
		// Core 04.12b (user 04.12, quiz 04.12b): the monsters on the bot and its party mates before a new one of the leader - the leader's
		// target when it is one of them, else its own choice (AiHunt.pressTarget).
		final List<Monster> press = _hunt.pressing(player);
		press.removeIf(m -> AiHunt.otherPair(player, m)); // ADR-0108 (round 3): a pair that waits for a new monster hits the leader's one, not the other pairs'.
		if (!press.isEmpty())
		{
			final Monster m = _hunt.pressTarget(player, press, player.getTarget());
			if (m != null)
			{
				return m;
			}
		}
		// ADR-0089 (owner quiz 20.12): the monster a LIVE leader only holds in target is his business until he says «ассист» / «бей»
		// (AiAssist: the mode); a bot leader's target - as before.
		if ((AiAssist.monster(player, leader) instanceof Creature target) && !AiQuestMates.handsOff(player, target) && !AiHunt.tooStrong(player, target) && target.isMonster() && !target.isAlikeDead() && target.isAutoAttackable(player))
		{
			return target;
		}
		return World.getNearestVisibleObjectInRange(player, Monster.class, THREAT_RANGE, m -> (onMe(m, leader) && !AiQuestMates.handsOff(player, m) && !AiHunt.tooStrong(player, m)) || onMe(m, player));
	}

	/**
	 * Core 18.11 (18.11 run: party members stood idle 22 % of the time - the bot leader walked a quest road or stood stuck, ASSIST hit
	 * only threats): a free monster near the member and its bot leader (same floor, member's level -12 .. +3, no raid, not in a town,
	 * nobody else's) for an ASSIST member whose leader is calm, see AiGoals.idleHunt.
	 * @param leader the bot leader the member stays with
	 * @param leash how far from the leader the monster may be
	 * @return the nearest such monster, or {@code null}
	 */
	Monster idleTarget(Player leader, int leash)
	{
		final Player player = _player;
		if ((player == null) || (leader == null))
		{
			return null;
		}
		final int max = player.getLevel() + 3;
		final int min = player.getLevel() - 12;
		return World.getNearestVisibleObjectInRange(player, Monster.class, THREAT_RANGE, m -> !m.isAlikeDead() && !m.isRaid() && (m.getLevel() <= max) && (m.getLevel() >= min) && (Math.abs(m.getZ() - player.getZ()) < 400) && !m.isInsideZone(ZoneId.PEACE) && m.isAutoAttackable(player) && (m.calculateDistance3D(leader) <= leash) && freeFor(m, player) && !AiQuestMates.handsOff(player, m));
	}

	/** Core 18.11: nobody fights the monster, or the bot / its party member does. */
	private static boolean freeFor(Monster m, Player player)
	{
		final Creature victim = victimOf(m);
		return (victim == null) || (victim == player) || (player.isInParty() && (victim instanceof Player tp) && player.getParty().containsPlayer(tp));
	}
	
	void attack(Creature target)
	{
		final Player player = _player;
		if ((player == null) || (target == null))
		{
			return;
		}
		if (player.getTarget() != target)
		{
			if (dbg())
			{
				dbg("COMBAT", "attack " + describeObject(player, target) + " (mode " + _goals.describe() + ")");
			}
			player.setTarget(target);
			// Core 07.12b (user quiz 07.12): a mystic under the autoplay does not hit a monster by hand - the autoplay brings it in range and
			// the auto skills cast (AiHunt.handAllowed / AiMana.hand: the Olympiad and the last resort excepted). Without the autoplay (an
			// explicit order, AiAct) and against a player - as before.
			if (!player.isAutoPlaying() || !target.isMonster() || _hunt.handAllowed(player))
			{
				player.getAI().setIntentionAttack(target);
			}
		}
	}
	
	/**
	 * "Hunt here" (asked by a player): the current spot becomes the hunting place. The home point (spawn / return after
	 * relocation) is NOT changed: in the 29.10 log "hunt here" made GO_HOME lead to that spot instead of the bot's place.
	 */
	void setHomeHere()
	{
		final Player player = _player;
		if (player != null)
		{
			_hunt.setSpotHere(player, true);
		}
	}
	
	boolean isNearHome(int distance)
	{
		final Player player = _player;
		final Location home = _home;
		return (player != null) && (home != null) && (player.calculateDistance3D(home) <= distance);
	}
	
	/** GO_HOME: back to the current hunting place (zone or "hunt here" spot), or to the home point without one; see {@link #go}. */
	AiMove.Result walkHome()
	{
		final AiData.Zone zone = _hunt.currentZone();
		final Player me = _player;
		if ((zone != null) && (me != null))
		{
			int[] spot = zone.spots()[0];
			for (int[] s : zone.spots())
			{
				if (Math.hypot(s[0] - me.getX(), s[1] - me.getY()) < Math.hypot(spot[0] - me.getX(), spot[1] - me.getY()))
				{
					spot = s;
				}
			}
			return _move.go(spot[0], spot[1], spot[2], 600, "возвращается на место охоты: " + zone.name());
		}
		final Location home = _home;
		return home == null ? AiMove.Result.ARRIVED : _move.go(home.getX(), home.getY(), home.getZ(), 250, "возвращается на своё место");
	}
	
	void teleportToTown()
	{
		teleportToTown("unstuck");
	}

	/**
	 * /unstuck like a player: {@value #UNSTUCK_CAST_MS} ms of casting, then the teleport to the nearest town (Core 06.11b; it was
	 * instant). {@code why} only goes to the debug log.
	 */
	void teleportToTown(String why)
	{
		startEscape(false, why);
	}

	/**
	 * Core 27.11i (user 27.11 18:51 + quiz round 9: "after the siege everybody SoE to town and goes on with his business - hunting,
	 * quests"): the siege is over - the fight dropped, the hunt plans again; a live bot outside a town reads a Scroll of Escape (/unstuck
	 * without one); a dead one stops waiting for a resurrection and rises in town (resWait).
	 */
	void afterSiege(String why)
	{
		final Player p = _player;
		if (p == null)
		{
			return;
		}
		_combat.dropFight(why);
		_move.reset();
		_hunt.replan(why);
		AiRecipeQuest.forget(this);
		AiCrystalWork.forget(this);
		AiTacticsPos.forget(getName()); // Core 27.11j: its ranged spot.
		if (p.isDead())
		{
			AiRevive.stillWaiting(this, null); // The next resWait rises in town.
			return;
		}
		if (p.isInsideZone(ZoneId.PEACE) || p.isTeleporting() || isEscaping())
		{
			event("siege", "осада окончена - дальше по своим делам");
			return;
		}
		if (!useEscapeScroll(why))
		{
			teleportToTown(why + " - no Scroll of Escape, /unstuck");
		}
		event("siege", "осада окончена - в город и дальше по своим делам");
	}

	/** Core 06.11b: /unstuck asked by the movement (frozen in a door) - same as {@link #teleportToTown(String)}. */
	void unstuck(String why)
	{
		if (AiCompanion.unstuck(this, why))
		{
			return; // Companion (09.12, owner quiz): on service no SoE / unstuck - a jump to the owner or to the waiting spot.
		}
		startEscape(false, why);
	}

	/**
	 * Core 08.11: the bot cannot get away from where it stands whatever it walks to (AiMove: two REPEATED stucks at one place within
	 * 2 min) - Scroll of Escape, else /unstuck; the hunt plans again from town.
	 */
	void escapeTrap(String why)
	{
		if (AiCompanion.unstuck(this, why))
		{
			return; // Companion (09.12, owner quiz): on service no SoE / unstuck - a jump to the owner or to the waiting spot.
		}
		_hunt.replan("trapped: " + why);
		if (!useEscapeScroll("trapped: " + why))
		{
			teleportToTown("trapped: " + why + " - no Scroll of Escape, /unstuck");
		}
	}

	/** ADR-0055, the rule (pure): a landing point this far from the nearest town point of the module is a town. */
	static boolean landsInTown(double landingToTown)
	{
		return landingToTown <= LANDING_TOWN;
	}
	
	/**
	 * ADR-0055: a Scroll of Escape / /unstuck read here and now would put the bot into a town ({@link #LANDING_TOWN}). {@code false} -
	 * it lands on this same ground (a starter ground, the Colosseum, a festival oracle...): who wants a town walks towards it first and
	 * reads where the escape works ({@code AiTrip.escapeStep}, {@code AiHunt.townReplan}, {@code AiErrand.toTown}). The landing is the
	 * core's own choice (Creature#teleToLocation(TOWN) asks the same method). A red name is not judged: it is thrown outside any town.
	 */
	boolean escapeLandsInTown()
	{
		final Player p = _player;
		if ((p == null) || (p.getKarma() > 0))
		{
			return true;
		}
		final Location loc = MapRegionData.getInstance().getTeleToLocation(p, TeleportWhereType.TOWN);
		if (loc == null)
		{
			return true;
		}
		final int t = AiRoutes.nearestTownAnyDistance(loc.getX(), loc.getY());
		if (t < 0)
		{
			return true;
		}
		final AiData.Town town = AiData.getTowns().get(t);
		return landsInTown(Math.hypot(town.x() - loc.getX(), town.y() - loc.getY()));
	}
	
	/** ADR-0055: the last reading was broken by a fight and nothing was read since ({@code AiTrip.escapeStep} reads again). */
	boolean escapeBroken()
	{
		return _escapeBroken;
	}
	
	/**
	 * @return {@code true} while the bot reads SoE / casts /unstuck, or clears the monsters off itself (Core 04.12) / stands up (ADR-0119) to
	 *         read, or is back from a relog and has not looked around yet (user 25.12)
	 */
	boolean isEscaping()
	{
		return (_escapeUntil > 0) || _clearing || _rising || (_comeBack != null);
	}

	/** Core 04.12: {@code true} only while the bot really reads SoE / casts /unstuck (not while it clears the monsters off itself first). */
	boolean isReadingEscape()
	{
		return _escapeUntil > 0;
	}

	/** "" or what the bot is reading, for the STATE line and the chat persona. */
	String escapeText()
	{
		if (_rising)
		{
			return "встаёт, потом " + (_escapeScroll ? "Scroll of Escape" : "/unstuck");
		}
		if (inFlight())
		{
			return _comeBack != null ? "перезаходит в игру, чтобы мобы отстали" : "уходит от мобов";
		}
		if (_clearing)
		{
			return "сначала отбивается / отрывается от мобов, потом " + (_escapeScroll ? "Scroll of Escape" : "/unstuck");
		}
		final long until = _escapeUntil;
		return until <= 0 ? "" : (_escapeScroll ? "читает Scroll of Escape" : "читает /unstuck") + " (" + Math.max(0, (until - System.currentTimeMillis()) / 1000) + " с)";
	}

	/**
	 * Core 04.12 (user quiz 04.12 "by the odds": "a monster hits the bot, it reads /unstuck, runs two steps and reads again"): an escape
	 * asked with monsters on the bot - it first kills the one it can or runs until they give up ({@link AiHunt#clearChasers}), at most
	 * {@value #CLEAR_RUN_MS} ms of running (then it fights whatever is on it), and reads with nobody on it. Drowning reads at once.
	 */
	private volatile boolean _clearing;
	private volatile long _clearSince;
	static final long CLEAR_RUN_MS = 60_000;

	/**
	 * ADR-0119 (user report 25.12, "why is Edvin still in No grade"): an escape asked by a bot that sits. The core keeps a sitting player
	 * paralyzed (SitDownTask) until {@code StandUpTask}, 2.5 s after standing up - the escape was refused, the trip went on without a town
	 * and the journey failed. The bot stands up first and reads when it stands, {@value #RISE_MS} ms at most.
	 */
	private volatile boolean _rising;
	private volatile long _riseSince;
	static final long RISE_MS = 10_000;

	/** ADR-0119: what the bot that asked for an escape sitting does this tick. */
	enum Rise
	{
		STAND,
		READ,
		GIVE_UP
	}

	/** ADR-0119, the rule (pure): stands and may use items - reads; else stands up / waits, {@value #RISE_MS} ms at most. */
	static Rise riseStep(boolean sitting, boolean canUse, long waited)
	{
		if (!sitting && canUse)
		{
			return Rise.READ;
		}
		return waited > RISE_MS ? Rise.GIVE_UP : Rise.STAND;
	}

	/**
	 * Starts reading a Scroll of Escape ({@value #SOE_CAST_MS} ms) or /unstuck ({@value #UNSTUCK_CAST_MS} ms): the bot stops and
	 * stands, the players around see the cast; the teleport (and the scroll) at the end ({@link #escapeTick}).
	 * @return {@code false} if it cannot start (dead, teleporting, stunned / asleep / paralyzed, no scroll for SoE)
	 */
	private boolean startEscape(boolean scroll, String why)
	{
		final Player p = _player;
		if ((p == null) || p.isDead() || p.isTeleporting())
		{
			return false;
		}
		if (isEscaping())
		{
			return true;
		}
		if (scroll && !hasEscapeScroll())
		{
			return false;
		}
		if (p.isSitting() && !p.isInStoreMode())
		{
			_escapeScroll = scroll;
			_escapeWhy = why;
			_escapeBroken = false;
			_escapeFirm = why.startsWith("PANIC") || why.startsWith("drowning");
			_riseSince = System.currentTimeMillis();
			_rising = true;
			rise(p);
			if (dbg())
			{
				dbg("TELEPORT", "wants " + (scroll ? "a Scroll of Escape" : "/unstuck") + " (" + why + ") but sits - stands up first");
			}
			return true;
		}
		if (!AiAct.canUseItems(p))
		{
			return false; // Owner report 11.12: no scroll and no /unstuck while stunned / asleep / paralyzed - like a player; the next tick asks again.
		}
		final int on = why.startsWith("drowning") || p.isInsideZone(ZoneId.PEACE) ? 0 : AiHunt.chasers(p);
		if (on > 0)
		{
			clearFirst(p, scroll, why, on);
			return true;
		}
		return beginReading(scroll, why);
	}

	/** Core 04.12: the monsters first ({@link #clearTick}); a vulnerable support alone leaves them (user 25.12) - what it was doing is noted now. */
	private void clearFirst(Player p, boolean scroll, String why, int on)
	{
		final boolean frail = AiFrail.alone(p);
		_escapeScroll = scroll;
		_escapeWhy = why;
		_flight = null;
		if (frail)
		{
			flight(p);
		}
		_clearSince = System.currentTimeMillis();
		_clearing = true;
		if (frail)
		{
			_hunt.setHunting(false);
		}
		if (dbg())
		{
			dbg("TELEPORT", "wants " + (scroll ? "a Scroll of Escape" : "/unstuck") + " (" + why + ") but " + on + " monster(s) on it - " + (frail ? "roots them / runs off, gets out of combat, relogs, then decides" : "kills / runs off first, reads with nobody on it"));
		}
	}

	/** Core 04.12: the reading itself ({@link #startEscape} with nobody on the bot). */
	private boolean beginReading(boolean scroll, String why)
	{
		final Player p = _player;
		if ((p == null) || p.isDead() || p.isTeleporting())
		{
			return false;
		}
		final long ms = scroll ? SOE_CAST_MS : UNSTUCK_CAST_MS;
		_move.reset();
		_hunt.setHunting(false); // The autoplay would keep fighting while the bot reads.
		if (p.isSitting())
		{
			p.standUp();
		}
		p.stopMove(null);
		p.getAI().setIntentionActive();
		_escapeScroll = scroll;
		_escapeWhy = why;
		_escapeBroken = false;
		_escapeFirm = why.startsWith("PANIC") || why.startsWith("drowning") || (p.getCurrentHp() < (p.getMaxHp() * ESCAPE_FIRM_HP)) || AiFrail.alone(p); // ADR-0117: a vulnerable support alone never turns to fight.
		_escapeUntil = System.currentTimeMillis() + ms;
		p.broadcastPacket(new org.l2jmobius.gameserver.network.serverpackets.MagicSkillUse(p, p, scroll ? 2013 : 1050, 1, (int) ms, 0));
		if (dbg())
		{
			dbg("TELEPORT", "starts " + (scroll ? "reading a Scroll of Escape" : "/unstuck") + " (" + (ms / 1000) + " s) at " + pos(p) + ": " + why);
		}
		return true;
	}

	/**
	 * User 18.11 (quiz «по ситуации»): {@code true} if a hit must not break the reading - the bot runs from death (the panic run, drowning)
	 * or has less than {@value #ESCAPE_FIRM_HP} of its HP; otherwise it fights back and the reading is broken ({@link #breakEscape}).
	 */
	boolean escapeFirm()
	{
		final Player p = _player;
		return _escapeFirm || inFlight() || (p == null) || (p.getCurrentHp() < (p.getMaxHp() * ESCAPE_FIRM_HP));
	}

	/**
	 * User 18.11: the bot started to fight while reading SoE / /unstuck - the cast is broken like a player's (the client sees it stop),
	 * no teleport; after the fight the mode is applied again and the bot decides anew (it may read again).
	 */
	void breakEscape(String why)
	{
		final Player p = _player;
		if (!isEscaping())
		{
			return;
		}
		final boolean reading = _escapeUntil > 0;
		_escapeUntil = 0;
		_clearing = false; // Core 04.12: a fight of its own (AiCombat) takes over the clearing too.
		_rising = false;
		_escapeBroken = true; // ADR-0055: the town trip reads again (AiTrip.readAgain).
		if ((p != null) && reading)
		{
			p.broadcastPacket(new org.l2jmobius.gameserver.network.serverpackets.MagicSkillCanceled(p.getObjectId()));
		}
		event("teleport", "бросил" + _persona.g("", "а") + " читать " + (_escapeScroll ? "Scroll of Escape" : "/unstuck") + " - " + why);
		if (dbg())
		{
			dbg("TELEPORT", (_escapeScroll ? "Scroll of Escape" : "/unstuck") + " BROKEN (" + why + "), the escape was: " + _escapeWhy);
		}
	}

	/** While escaping: stand still; at the end - the scroll is used up and the bot is in town. */
	private void escapeTick(Player p)
	{
		if (_rising)
		{
			riseTick(p);
			return;
		}
		if (_clearing)
		{
			clearTick(p);
			return;
		}
		final long until = _escapeUntil;
		if (until <= 0)
		{
			return;
		}
		if ((p == null) || p.isDead())
		{
			_escapeUntil = 0;
			if (dbg())
			{
				dbg("TELEPORT", "escape cancelled: died while reading");
			}
			return;
		}
		if (p.isMoving())
		{
			p.stopMove(null);
		}
		if (System.currentTimeMillis() < until)
		{
			return;
		}
		_escapeUntil = 0;
		final String why = _escapeWhy;
		if (_escapeScroll)
		{
			if (!p.destroyItemByItemId(ItemProcessType.NONE, AiBrain.SOE, 1, p, false))
			{
				teleportToTownNow(why + " - the scroll is gone, /unstuck instead");
				return;
			}
			teleportToTownNow(why + ", Scroll of Escape used");
			event("teleport", "прочитал Scroll of Escape и перенёсся в город");
			return;
		}
		teleportToTownNow(why + " (/unstuck)");
		event("teleport", "/unstuck - перенёсся в ближайший город");
	}

	/** ADR-0119: stands up as a player - not while stunned / asleep / out of control; the core does nothing while it still sits it down or stands it up. */
	private static void rise(Player p)
	{
		if (!p.isStunned() && !p.isSleeping() && !p.isControlBlocked())
		{
			p.standUp();
		}
	}

	/** ADR-0119: one tick of standing up before the reading ({@link #startEscape}); standing, it asks for the escape again. */
	private void riseTick(Player p)
	{
		if ((p == null) || p.isDead() || p.isTeleporting())
		{
			_rising = false;
			return;
		}
		switch (riseStep(p.isSitting(), AiAct.canUseItems(p), System.currentTimeMillis() - _riseSince))
		{
			case READ:
			{
				final boolean scroll = _escapeScroll && hasEscapeScroll();
				_rising = false;
				startEscape(scroll, _escapeWhy);
				break;
			}
			case GIVE_UP:
			{
				_rising = false;
				_escapeBroken = true; // The town trip asks again (AiTrip.readAgain).
				if (dbg())
				{
					dbg("TELEPORT", "did not get up within " + (RISE_MS / 1000) + " s - the escape is dropped (" + _escapeWhy + ")");
				}
				break;
			}
			case STAND:
			{
				rise(p);
				break;
			}
		}
	}

	/** Core 04.12: one tick of clearing the monsters off the bot before the reading ({@link #startEscape}). */
	private void clearTick(Player p)
	{
		if ((p == null) || p.isDead() || p.isTeleporting())
		{
			_clearing = false;
			return;
		}
		final long now = System.currentTimeMillis();
		final boolean runOut = (now - _clearSince) > CLEAR_RUN_MS;
		if (AiFrail.alone(p))
		{
			synchronized (_flightLock) // The pump and the 3 s tick both come here: one cast, one relog.
			{
				if (_clearing && (_player == p))
				{
					_hunt.clearChasers(p, runOut, now - _clearSince);
				}
			}
			return; // User 25.12: it does not read here - the leaving ends in a relog.
		}
		if ((_flight != null) && p.isInParty())
		{
			// ADR-0133: a fighter of the party is near again - the support stays with it, neither relogs nor reads.
			_flight = null;
			_clearing = false;
			_escapeBroken = true;
			_move.reset();
			if (dbg())
			{
				dbg("HUNT", "FRAIL stays: the party is near again after " + ((now - _clearSince) / 1000) + " s");
			}
			_goals.setMode(_goals.getMode(), _goals.getModePlayer());
			return;
		}
		_flight = null;
		final int left = _hunt.clearChasers(p, runOut, now - _clearSince);
		if (left > 0)
		{
			return;
		}
		_clearing = false;
		_hunt.setHunting(false);
		final boolean scroll = _escapeScroll && hasEscapeScroll();
		if (dbg())
		{
			dbg("TELEPORT", "nobody on it after " + ((now - _clearSince) / 1000) + " s - reads " + (scroll ? "a Scroll of Escape" : "/unstuck") + " now (" + _escapeWhy + ")");
		}
		beginReading(scroll, _escapeWhy + (scroll || !_escapeScroll ? "" : " - the scroll is gone, /unstuck"));
	}

	/**
	 * ADR-0117 (owner quiz 25.12 "both locks"): a bot at the edge of the world or beyond it goes to the nearest town at once. Beyond the
	 * edge the core throws on every change of position, a teleport too (no zone region there): the position is put back inside directly
	 * first, by the Location, then everything is the usual way. A dead one is only put back - its revive teleports it.
	 */
	private boolean edgeRescue(Player p)
	{
		final int x = p.getX();
		final int y = p.getY();
		final int left = AiMove.edgeDistance(x, y);
		if ((left >= AiMove.EDGE_RESCUE) || p.isTeleporting())
		{
			return false;
		}
		if (left < 0)
		{
			p.getLocation().setXYZ(Math.max(World.WORLD_X_MIN + 100, Math.min(World.WORLD_X_MAX - 100, x)), Math.max(World.WORLD_Y_MIN + 100, Math.min(World.WORLD_Y_MAX - 100, y)), p.getZ());
		}
		if (p.isDead())
		{
			return false;
		}
		_escapeUntil = 0;
		_clearing = false;
		_hunt.setHunting(false);
		halt();
		if (dbg())
		{
			dbg("STUCK", "at the edge of the world " + x + "," + y + " (" + left + " to it) - to the nearest town");
		}
		event("teleport", "забрёл на край мира и вернулся в город");
		teleportToTownNow("at the edge of the world");
		return true;
	}

	/** Instant teleport to the nearest town (the end of SoE / /unstuck, a revive in town). */
	void teleportToTownNow(String why)
	{
		final Player player = _player;
		if ((player != null) && !player.isDead())
		{
			if (_hunt.dungeonUntil() > 0)
			{
				AiSignsDungeon.endOuting(this, player, AiSignsDungeon.endOf(why), why); // Core 01.12b: out of the dungeon by SoE / unstuck (panic, a trip) - over now.
			}
			AiSignsDungeon.dropPrep(this, "escape to town: " + why); // Core 01.12b: the town of the roll is left.
			final String from = pos(player);
			player.teleToLocation(TeleportWhereType.TOWN);
			finishTeleport(player);
			if (dbg())
			{
				dbg("TELEPORT", "to nearest town (" + why + "): " + from + " -> " + pos(player) + (player.isTeleporting() ? " STILL TELEPORTING" : ""));
			}
		}
	}
	
	/** R4-fix P1: stop walking / attacking at once ("стой"): the core's ACTIVE intention stops the movement. */
	void halt()
	{
		final Player player = _player;
		if ((player != null) && !player.isDead())
		{
			_move.reset();
			player.getAI().setIntentionActive();
		}
	}

	/**
	 * Owner 10.12 (companions follow the owner in a fan): run or walk, as a player's run / walk toggle - changed only when it differs (the
	 * core broadcasts ChangeMoveType and the UserInfo; {@link #syncLook} sends the CharInfo of the new speed at the next pump). The module
	 * walks only a companion following a walking owner (the pace rule of the companion call); every other bot runs (set at the spawn).
	 */
	void pace(boolean run)
	{
		final Player player = _player;
		if ((player == null) || (player.isRunning() == run))
		{
			return;
		}
		if (run)
		{
			player.setRunning();
		}
		else
		{
			player.setWalking();
		}
		if (dbg())
		{
			dbg("MOVE", "pace: " + (run ? "runs" : "walks") + " now");
		}
	}

	/** What stands at a place (R4-fix U5, a learned route's end): an NPC, else a monster, else just the point. */
	record Spot(String name, int npcId, int x, int y, int z)
	{
	}

	/** The NPC nearest to the player (within 600), else the nearest monster, else the player's point. */
	Spot spotNear(Player leader)
	{
		final Npc npc = World.getNearestVisibleObjectInRange(leader, Npc.class, 600, n -> !n.isMonster() && !n.isAlikeDead());
		if (npc != null)
		{
			return new Spot(npc.getName() + " (" + npc.getId() + ")", npc.getId(), npc.getX(), npc.getY(), npc.getZ());
		}
		final Monster mob = World.getNearestVisibleObjectInRange(leader, Monster.class, 600, m -> !m.isAlikeDead());
		if (mob != null)
		{
			return new Spot("моб " + mob.getName(), 0, mob.getX(), mob.getY(), mob.getZ());
		}
		return new Spot("место " + leader.getX() + "," + leader.getY(), 0, leader.getX(), leader.getY(), leader.getZ());
	}

	void sit()
	{
		final Player player = _player;
		if ((player != null) && !player.isSitting())
		{
			if (dbg())
			{
				dbg("MODE", "sits down at " + pos(player));
			}
			player.sitDown();
		}
	}
	
	/** Core 27.11e: drops a running town trip (a siege duty came). */
	void dropTrip(String why)
	{
		_goals.dropTrip(why);
	}

	void stand()
	{
		final Player player = _player;
		if ((player != null) && player.isSitting())
		{
			if (dbg())
			{
				dbg("MODE", "stands up at " + pos(player));
			}
			player.standUp();
		}
	}
	
	void leaveParty()
	{
		final Player player = _player;
		if ((player != null) && player.isInParty())
		{
			if (dbg())
			{
				dbg("PARTY", "leaves the party of " + describeObject(player, player.getParty().getLeader()));
			}
			player.leaveParty();
		}
	}
	
	// ---------------------------------------------------------------- economy body (town trips, spoil, supplies)

	/** R5-S: until then the bot does not change its gear by itself (a player's equip / unequip command). */
	private volatile long _manualGearUntil;

	/** R5-S: a player told the bot what to wear - no auto-equip for 30 minutes. */
	void manualGear()
	{
		_manualGearUntil = System.currentTimeMillis() + (30 * 60_000L);
	}

	/** ADR-0095: the quest step that wanted another weapon is over - its own things on again. */
	void gearAgain()
	{
		_manualGearUntil = 0;
		equipBestNow();
	}

	/** R5-S: an NPC button / item that teleported the bot (Siff, a scroll) - finish the teleport of a client-less player. */
	void finishTeleportIfNeeded()
	{
		final Player player = _player;
		if (player != null)
		{
			finishTeleport(player);
		}
	}

	/** ADR-0101: the bag's gear is looked at this often, ms (a pickup or a trade is tried on within it, out of a fight). */
	private static final long GEAR_WATCH_MS = 30_000L;
	private long _gearWatchNext;
	private long _gearSeen;

	/**
	 * ADR-0101 (owner report 23.12: the bots of 20-39 carry D jewels in the bag and run in No grade): the unequipped gear of the bag changed
	 * (autoloot, a trade, a purchase) - {@link #equipBestNow} once, out of a fight; before, only the trip check and a few steps put things on.
	 */
	private void gearWatch(Player p, long now)
	{
		if (now < _gearWatchNext)
		{
			return;
		}
		_gearWatchNext = now + GEAR_WATCH_MS;
		long sig = 0;
		for (Item item : p.getInventory().getItems())
		{
			if (!item.isEquipped() && (AiData.getGear(item.getId()) != null))
			{
				sig += (item.getObjectId() * 31L) ^ item.getId();
			}
		}
		if ((sig == _gearSeen) || p.isDead() || p.isInCombat() || _combat.isFighting() || isEscaping() || p.isProcessingTransaction() || p.isInStoreMode())
		{
			return; // Nothing new, or later (the signature is not taken until the bag is looked at out of a fight).
		}
		_gearSeen = sig;
		equipBestNow();
	}

	/** ADR-0107: since when the bot is in a peace zone (0 - it is not), a Shadow weapon waits to go on, the tries left to put it on. */
	private long _peaceSince;
	private boolean _shadowDue;
	private int _shadowTries;
	/** ADR-0107: the Shadow weapon worn at the last tick; the one the watch took off in town and what the hand (object id, 0 - empty) held since. */
	private Item _shadowWorn;
	private int _shadowRested;
	private int _restedHand;

	/**
	 * ADR-0107: spares the mana of the Shadow weapon - off after {@link AiBrain#SHADOW_REST_MS} in a peace zone (the lasting weapon goes on
	 * meanwhile), on again at once outside or when a fight starts in the town. Gear a player told the bot to wear is not touched; when his word
	 * was about another thing (a ring) the weapon taken off here goes back all the same. A worn out one (the core destroys it) is replaced at
	 * once, in a fight too - the lasting weapon of the bag or the spare: nobody is left with bare hands.
	 */
	private void shadowWatch(Player p, long now)
	{
		final boolean peace = p.isInsideZone(ZoneId.PEACE);
		_peaceSince = !peace ? 0 : _peaceSince == 0 ? now : _peaceSince;
		final boolean fighting = p.isInCombat();
		if (peace && !fighting)
		{
			_shadowDue = true;
			_shadowTries = 0;
		}
		final Item worn = p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		final Item before = _shadowWorn;
		_shadowWorn = AiSocial.shadowWeapon(worn) ? worn : (worn == null) && (before != null) && (before.getMana() <= 0) ? before : null;
		final int step = AiBrain.shadowStep(AiSocial.shadowWeapon(worn), peace, peace ? now - _peaceSince : 0, fighting);
		if (p.isDead() || p.isTeleporting() || isEscaping() || p.isProcessingTransaction() || p.isInStoreMode())
		{
			return;
		}
		if ((worn == null) && (_shadowWorn != null))
		{
			_shadowWorn = null; // Once: worn out in the hand.
			if (dbg())
			{
				dbg("EQUIP", "SHADOW worn out: " + before.getTemplate().getName() + "(" + before.getId() + ") - the next weapon of the bag");
			}
			gearAgain();
			return;
		}
		if (step == 0)
		{
			return;
		}
		if (now < _manualGearUntil)
		{
			final Item rested = (step > 0) && (_shadowRested != 0) && ((worn == null ? 0 : worn.getObjectId()) == _restedHand) ? p.getInventory().getItemByObjectId(_shadowRested) : null;
			if ((rested != null) && !rested.isEquipped() && AiSocial.mayChange(p, rested))
			{
				_shadowRested = 0; // One try: the word of the player was not about the weapon.
				p.useEquippableItem(rested, true);
				refreshSupplies(p);
			}
			return;
		}
		if (step < 0)
		{
			if (AiSocial.restShadow(p))
			{
				if (dbg())
				{
					dbg("EQUIP", "SHADOW off in town: " + worn.getTemplate().getName() + "(" + worn.getId() + "), " + worn.getMana() + " min left");
				}
				equipBestNow();
				final Item hand = p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
				_shadowRested = worn.getObjectId();
				_restedHand = hand == null ? 0 : hand.getObjectId();
			}
			return;
		}
		if (!_shadowDue)
		{
			return; // Looked at once per leaving of a town / start of a fight, not on every tick.
		}
		final Item shadow = AiSocial.shadowReady(p);
		if ((shadow == null) || (++_shadowTries > 5))
		{
			_shadowDue = false;
			return;
		}
		equipBestNow();
		if (dbg())
		{
			dbg("EQUIP", "SHADOW on (" + (peace ? "a fight in town" : "out of town") + "): " + shadow.getTemplate().getName() + "(" + shadow.getId() + "), " + shadow.getMana() + " min left" + (shadow.isEquipped() ? "" : " - NOT put on"));
		}
	}

	/** Puts on better gear from the bag and refreshes potion / shot auto use. */
	void equipBestNow()
	{
		final Player player = _player;
		if ((player == null) || player.isDead())
		{
			return;
		}
		// R5-S: a player told the bot what to wear (equip / unequip) - its own choice of gear waits, so it does not undo his.
		final int n = System.currentTimeMillis() < _manualGearUntil ? 0 : AiSocial.equipBest(player, AiSocial.profile(player));
		if (n > 0)
		{
			LOGGER.info("AiBot: " + _name + " put on " + n + " better item(s).");
		}
		refreshSupplies(player);
		if (dbg())
		{
			dbg("EQUIP", "equip check: " + n + " item(s) changed; potion item " + player.getAutoUseSettings().getAutoPotionItem() + ", soulshots " + player.getAutoSoulShot() + ", weapon grade " + AiSocial.weaponGrade(player) + ", bag " + player.getInventory().getSize() + " stacks, load " + ((100 * player.getCurrentLoad()) / Math.max(1, player.getMaxLoad())) + "%");
		}
	}

	/**
	 * Auto use of supplies, like a player's settings: HP potion below 50% HP (best potion in the bag) and soulshots/spiritshots
	 * of the weapon grade.
	 */
	static void refreshSupplies(Player player)
	{
		player.getAutoPlaySettings().setAutoPotionPercent(AiLimits.potionPercent(player, AUTO_POTION_PCT)); // R4-fix2: was 50 - Lesser Healing heals over time, 50% came too late.
		// R4-fix2: buff potions like a player's auto-use slots: the core drinks one whenever its effect is missing, out of town.
		final boolean mage = AiSocial.profile(player).mage();
		for (int potion : new int[]
		{
			AiBrain.HASTE_POTION,
			mage ? AiBrain.MAGIC_HASTE_POTION : AiBrain.ALACRITY_POTION
		})
		{
			final boolean have = player.getInventory().getItemByItemId(potion) != null;
			if (have && !player.getAutoUseSettings().getAutoSupplyItems().contains(potion))
			{
				player.getAutoUseSettings().getAutoSupplyItems().add(potion);
			}
		}
		// Core 17.11: Greater Healing Potion first (~750 HP over 15 s against ~360 of a Healing Potion) - it was never put on auto use.
		final int potion = AiReflex.hpPotion(id -> player.getInventory().getItemByItemId(id) != null); // ADR-0121: the same choice with the autoplay off.
		player.getAutoUseSettings().setAutoPotionItem(potion);
		final AiBrain.Profile profile = AiSocial.profile(player);
		final int grade = AiSocial.handGrade(player); // ADR-0107: the shots of the weapon in the hand.
		// Core 06.11: the beginner shots from the newbie quests first (a No grade weapon), the shop ones when they are gone.
		final int beginner = AiBrain.beginnerShotFor(profile);
		int shot = (grade == 0) && (player.getInventory().getItemByItemId(beginner) != null) ? beginner : AiBrain.shotFor(profile, grade);
		if (profile.mage() && (player.getInventory().getItemByItemId(AiBrain.plainSpiritshotFor(grade)) != null) && ((player.getInventory().getItemByItemId(shot) == null) || savesBlessed(player)))
		{
			// Core 15.11: the plain spiritshots are used up when there are no blessed ones. ADR-1011 (owner quiz 01.01.2027: "plain for the
			// blessed"): a mystic not dressed yet fires the plain ones first - the blessed wait for a raid, a siege, PvP, the catacombs.
			shot = AiBrain.plainSpiritshotFor(grade);
		}
		for (int old : new ArrayList<>(player.getAutoSoulShot()))
		{
			if (old != shot)
			{
				player.removeAutoSoulShot(old);
			}
		}
		if ((player.getInventory().getItemByItemId(shot) != null) && !AiLimits.draining(player)) // Core 26.11c: a drainer hits plain.
		{
			player.addAutoSoulShot(shot);
			player.rechargeShots(true, true);
		}
	}

	/** ADR-1011: the mystic is thrifty (AiThrift.on) and not where the thrift counts nothing (AiSupply.Meter.lavish) - its blessed spiritshots wait. */
	private static boolean savesBlessed(Player player)
	{
		final AiBot bot = AiClan.bot(player.getName());
		return (bot != null) && !bot.getSupply().lavish() && AiThrift.on(AiSocial.snapshot(player, 0, java.util.Set.of()));
	}

	/**
	 * R4-fix2: reads Scroll: Recovery from the bag (like a double click: the item's handler casts skill 2286, which takes one
	 * level of the death penalty off) while the penalty lasts, out of combat. Scrolls of another grade stay for later.
	 * @return scrolls read
	 */
	int useRecoveryScrolls()
	{
		final Player player = _player;
		if ((player == null) || player.isDead() || player.isInCombat() || (player.getDeathPenaltyBuffLevel() <= 0) || !AiAct.canUseItems(player))
		{
			return 0;
		}
		final Item scroll = player.getInventory().getItemByItemId(AiBrain.recoveryFor(player.getLevel()));
		if ((scroll == null) || (scroll.getEtcItem() == null))
		{
			return 0;
		}
		final IItemHandler handler = ItemHandler.getInstance().getHandler(scroll.getEtcItem());
		final int before = player.getDeathPenaltyBuffLevel();
		if ((handler == null) || !handler.onItemUse(player, scroll, false))
		{
			if (dbg())
			{
				dbg("EQUIP", "Scroll: Recovery NOT used (handler " + (handler == null ? "missing" : "refused") + "), death penalty " + before);
			}
			return 0;
		}
		if (dbg())
		{
			dbg("EQUIP", "read " + scroll.getTemplate().getName() + ": death penalty " + before + " -> " + player.getDeathPenaltyBuffLevel());
		}
		event("buff", "прочитал " + scroll.getTemplate().getName() + " - штраф смерти " + before + " -> " + player.getDeathPenaltyBuffLevel());
		return 1;
	}

	/** @return {@code true} if the bag has a Scroll of Escape */
	boolean hasEscapeScroll()
	{
		final Player player = _player;
		return (player != null) && (player.getInventory().getItemByItemId(AiBrain.SOE) != null);
	}
	
	/**
	 * R5-W (journey planner): where a Scroll of Escape or /unstuck would take the bot - the same core call the escape teleport
	 * uses ({@code MapRegionData#getTeleToLocation(TOWN)}; the region's restart point, one of several picked at random).
	 * Core 07.11b: without a scroll the planner may cast /unstuck ({@value #UNSTUCK_CAST_MS} ms) - a player in the Giran outskirts
	 * does that to get to the gatekeeper in town.
	 * <p>
	 * Core 07.11c (07.11 run, 50 bots x 2 h: 1 214 journey /unstuck + 316 SoE, 1 050 of them less than 5000 from the town they landed
	 * in; Kalek, Norok, Loror, Ulka - up to 92 casts each, stuck at Lv 12 for 1.5 h): the escape is not offered
	 * <ul>
	 * <li>within {@value #ESCAPE_MIN_DISTANCE} of the town (its restart point or its gatekeeper): the road graph is entered only within
	 * 5000 of a point, so from the town's edge the planner saw the way from the town as a few thousand cheaper than walking on - and
	 * the restart point is picked at random, so every tick gave it another chance. A player at the gate walks.</li>
	 * <li>for {@value #ESCAPE_COOLDOWN_MS} ms after a journey escape: the bot came back to the same edge and escaped again, forever
	 * (the stuck counter starts anew after a teleport). Emergencies (panic, a town trip, frozen, N1) do not ask this method.</li>
	 * </ul>
	 * @return [x, y, z, 1 = Scroll of Escape / 0 = /unstuck], or {@code null} if the bot is in a town already, is dead, is near a town
	 *         or escaped for a journey a moment ago
	 */
	int[] escapeArrival()
	{
		final Player player = _player;
		if ((player == null) || player.isDead() || player.isInsideZone(ZoneId.PEACE))
		{
			return null;
		}
		if (player.getKarma() > 0)
		{
			return null; // Core 16.11: a red name is thrown to a chaotic point outside the town, not into it - no SoE / unstuck leg.
		}
		if ((System.currentTimeMillis() - _journeyEscapeAt) < ESCAPE_COOLDOWN_MS)
		{
			return null;
		}
		final Location loc = MapRegionData.getInstance().getTeleToLocation(player, TeleportWhereType.TOWN);
		if ((loc == null) || (Math.hypot(loc.getX() - player.getX(), loc.getY() - player.getY()) < ESCAPE_MIN_DISTANCE))
		{
			return null;
		}
		final int t = AiRoutes.nearestTownAnyDistance(player.getX(), player.getY());
		if (t >= 0)
		{
			final AiData.Town town = AiData.getTowns().get(t);
			if (Math.hypot(town.x() - player.getX(), town.y() - player.getY()) < ESCAPE_MIN_DISTANCE)
			{
				return null;
			}
		}
		return new int[]
		{
			loc.getX(),
			loc.getY(),
			loc.getZ(),
			hasEscapeScroll() ? 1 : 0
		};
	}

	/** Core 07.11c: a journey leg just read a SoE / cast /unstuck - no other journey escape for {@value #ESCAPE_COOLDOWN_MS} ms. */
	void noteJourneyEscape()
	{
		_journeyEscapeAt = System.currentTimeMillis();
	}

	/**
	 * Core 07.11b: a journey leg (AiJourney Kind.UNSTUCK) - /unstuck to the nearest town like a player without a scroll.
	 * @return {@code true} if the cast started (the teleport {@value #UNSTUCK_CAST_MS} ms later)
	 */
	boolean castUnstuck(String why)
	{
		return startEscape(false, why);
	}

	/**
	 * Starts reading a Scroll of Escape ({@value #SOE_CAST_MS} ms, consumed at the end) - then the nearest town, like a player. Without a scroll nothing happens:
	 * the journey planner casts /unstuck instead when that is faster than walking ({@link #castUnstuck(String)}, Core 07.11b).
	 * @return {@code true} if the bot started reading (it teleports {@value #SOE_CAST_MS} ms later)
	 */
	boolean useEscapeScroll(String why)
	{
		final Player player = _player;
		if ((player == null) || player.isDead() || player.isTeleporting() || !hasEscapeScroll())
		{
			return false;
		}
		return startEscape(true, why); // Core 06.11b: 10 s of reading, the teleport at the end.
	}

	/** Gatekeeper teleport: pays the fee (like a player at the gatekeeper) and teleports. */
	boolean payAndTeleport(int fee, Location destination, WorldObject gatekeeper)
	{
		final Player player = _player;
		if ((player == null) || player.isDead() || (player.getAdena() < fee))
		{
			return false;
		}
		if ((fee > 0) && !player.reduceAdena(ItemProcessType.FEE, fee, gatekeeper, false))
		{
			return false;
		}
		final String from = pos(player);
		teleport(player, destination);
		if (dbg())
		{
			dbg("TELEPORT", "gatekeeper " + (gatekeeper == null ? "(none nearby)" : gatekeeper.getName()) + ", paid " + fee + ": " + from + " -> " + pos(player) + ", adena left " + player.getAdena());
		}
		return true;
	}

	/**
	 * R4-fix2: attacked outside the hunt (town trip, errand, on the road): a bot about to die reads its Scroll of Escape
	 * ({@link AiHunt#panic}), else it fights the monster that attacks it first ({@link AiHunt#focusAttacker}).
	 */
	void fightBack()
	{
		final Player player = _player;
		if ((player == null) || player.isDead())
		{
			return;
		}
		if (AiFrail.onItsOwn(player) && _hunt.panic(player))
		{
			return;
		}
		_hunt.setHunting(true);
		_hunt.focusAttacker(player);
	}

	/** A monster this bot killed (AiBotManager): the kill journal and counters - see {@link AiHunt#onKill}. */
	void onKill(Attackable mob)
	{
		_hunt.onKill(mob);
		_quest.onKill(mob.getId()); // ADR-0056: kills by monster kind - the quest engine's probe and the source of quest items.
		_group.onKill(mob);
		AiManor.onKill(this, _player, mob); // Core 19.11b: the Harvester on a monster it sowed; the seeds it buys are for these monsters.
	}

	/**
	 * Owner report 11.12 (quiz 11.12): a monster this bot spoiled died - killed by it, a party mate, a pet or a summon (AiBotManager); the
	 * corpse goes into the sweep queue ({@link AiHunt#onSpoiledCorpse}).
	 */
	void onSpoiledCorpse(Attackable mob, String killer)
	{
		_hunt.onSpoiledCorpse(mob, killer);
	}
	
	/** Hunting zone will be chosen again (e.g. the craft wish list changed). */
	void forgetZone()
	{
		_hunt.forgetZone();
	}
	
	// ---------------------------------------------------------------- journal and state for the chat persona (AiMemory)
	
	AiMemory getMemory()
	{
		return _memory;
	}
	
	/** Journal entry for the chat persona, see {@link AiMemory#event}. */
	void event(String kind, String text)
	{
		_memory.event(kind, text);
	}
	
	/** State for the LLM prompt, see {@link AiMemory#stateForPrompt}. */
	String stateForPrompt()
	{
		final String busy = _combat.busyText();
		final String asked = _quest.partyAsked();
		final String party = asked == null ? "" : "\nТы спросил " + asked + ", поможет ли он с твоим заданием (" + _quest.partyRequest() + "). Если он согласен — plan [quest_together]; если отказал — по характеру plan [leave_party] (уйти по своим делам) или [hunt_together] (покачаться с ним).";
		final List<String> needs = needs();
		final String help = "\nНужна помощь: " + (needs.isEmpty() ? "нет, справляешься сам." : String.join("; ", needs) + ".");
		final String guide = _quest.guideNeed();
		final String led = _goals.isBeingLed() ? "\nТебя ВЕДЁТ " + _goals.getModePlayer() + (guide == null ? "" : " к " + guide) + ": ты идёшь ЗА ним, дорогу знает он, а ты НЕ знаешь. Не говори «иди за мной»." : guide != null ? "\nДорогу к " + guide + " ты НЕ знаешь: не предлагай никого провести, проси, чтобы провели тебя («иди за мной, покажу»)." : "";
		final Player me = _player;
		final AiAct.Dialog dialog = AiAct.dialog(this);
		final String hands = me == null ? "" : "\nВ руках: " + AiAct.weaponText(me) + ".";
		final String group = _group.promptLine();
		final String buffs = _buffs.promptLine();
		final String pvp = _pvp.promptLine();
		// ADR-0089 (owner report 20.12: "Talara said I could join, nobody sent a party"): the raid it is in and the assist mode - facts
		// of the state, so that its words match what the code does.
		final String raid = AiRaid.promptLine(this);
		final String assist = AiAssist.promptLine(this);
		return _memory.stateForPrompt() + hands + (dialog == null ? "" : "\n" + dialog.forPrompt()) + (busy.isEmpty() ? "" : "\nЗанят: " + busy + " (в город сейчас не пойдёшь).") + party + help + led + (group.isEmpty() ? "" : "\n" + group) + (buffs.isEmpty() ? "" : "\n" + buffs) + (pvp.isEmpty() ? "" : "\n" + pvp) + raid + assist;
	}
	
	/** R4-fix3: what the bot says instead of a false "иди за мной / я знаю дорогу" while it needs or gets a guide. */
	String guideLine()
	{
		final String target = _quest.guideNeed();
		if (_goals.isBeingLed())
		{
			return "Веди, я " + _persona.g("пошёл", "пошла") + " за тобой" + (target == null ? "" : " - мне нужно к " + target) + ".";
		}
		return "Сам" + _persona.g("", "а") + " я дороги" + (target == null ? "" : " к " + target) + " не знаю - проведёшь? Скажи «иди за мной, покажу».";
	}

	/** R4-fix2: a line the bot said (the model sees the last ones and must not repeat them). */
	void noteSaid(String line)
	{
		if ((line == null) || line.isBlank())
		{
			return;
		}
		synchronized (_recentSaid)
		{
			_recentSaid.addLast(line);
			while (_recentSaid.size() > 6)
			{
				_recentSaid.pollFirst();
			}
		}
	}

	List<String> recentSaid()
	{
		synchronized (_recentSaid)
		{
			return new ArrayList<>(_recentSaid);
		}
	}

	/**
	 * R4-fix2: what help the bot needs right now, in words - for the chat prompt («Нужна помощь») and for its own requests in
	 * chat. Empty = it manages alone. Only facts the code knows: a quest given up (no way to the NPC, too far without money for
	 * the teleport, monsters too strong), deaths in a row, no potions and no money, missing gear, death penalty.
	 */
	List<String> needs()
	{
		final List<String> needs = new ArrayList<>();
		final Player p = _player;
		if (p == null)
		{
			return needs;
		}
		final String quest = _quest.helpNeed();
		if (quest != null)
		{
			needs.add(quest);
		}
		final int deaths = _hunt.recentDeaths();
		if (deaths >= 2)
		{
			needs.add("часто умираю (" + deaths + " раз за 20 мин) - нужна пати или подсказать место полегче");
		}
		final AiData.Supply potion = AiData.getSupply(AiBrain.potionFor(p.getLevel()));
		final boolean noPotions = (p.getInventory().getItemByItemId(1060) == null) && (p.getInventory().getItemByItemId(1061) == null) && (p.getInventory().getItemByItemId(AiBrain.GHP) == null);
		if (noPotions && (potion != null) && (potion.itemId() != AiBrain.GHP) && (p.getAdena() < (potion.price() * 10))) // Core 17.11: GHP is free for bots
		{
			needs.add("нет банок и денег на них: у меня " + p.getAdena() + " адены, 20 банок стоят " + (potion.price() * 20));
		}
		if (AiSocial.fightWeapon(p) == null)
		{
			needs.add("нет оружия");
		}
		if (p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_CHEST) == null)
		{
			needs.add("нет брони на тело");
		}
		final int dp = p.getDeathPenaltyBuffLevel();
		if (dp > 0)
		{
			final AiData.Supply scroll = AiData.getSupply(AiBrain.recoveryFor(p.getLevel()));
			needs.add("штраф смерти " + dp + " ур." + (scroll == null ? "" : " (свиток восстановления " + scroll.price() + " адены за уровень, у меня " + p.getAdena() + ")"));
		}
		return needs;
	}

	/**
	 * R4-fix2: a bot that is stuck asks real players for help in the shout chat, like a human («кто проводит до ...», «киньте
	 * адены на телепорт»): a given-up quest, deaths in a row, or no potions and no money. The model words it in character.
	 * Not in a party / fight, only with a real player online, at most once per {@value #HELP_ASK_MS} ms (a new need sooner).
	 */
	private void helpTick(Player p)
	{
		final long now = System.currentTimeMillis();
		if (p.isDead() || p.isInParty() || _combat.isFighting() || ((now - _lastHelpAsk) < (HELP_ASK_MS / 4)) || ((now - LAST_HELP_ASK_ANY.get()) < HELP_ASK_ANY_MS))
		{
			return;
		}
		String need = _quest.helpNeed();
		if ((need == null) && (_hunt.recentDeaths() >= 3))
		{
			need = "погиб " + _hunt.recentDeaths() + " раза за 20 минут - нужна пати или совет, где качаться";
		}
		if (need == null)
		{
			final AiData.Supply potion = AiData.getSupply(AiBrain.potionFor(p.getLevel()));
			if ((potion != null) && (potion.itemId() != AiBrain.GHP) && (p.getInventory().getItemByItemId(1060) == null) && (p.getInventory().getItemByItemId(1061) == null) && (p.getAdena() < (potion.price() * 5)))
			{
				need = "нет ни банок, ни денег на них (у меня " + p.getAdena() + " адены) - нужно хоть немного адены на банки";
			}
		}
		if ((need == null) || (need.equals(_lastHelpNeed) && ((now - _lastHelpAsk) < HELP_ASK_MS)) || !AiBotManager.getInstance().realPlayerOnline())
		{
			return;
		}
		_lastHelpAsk = now;
		_lastHelpNeed = need;
		LAST_HELP_ASK_ANY.set(now);
		if (dbg())
		{
			dbg("CHAT", "ASKS FOR HELP in shout: " + need);
		}
		AiBotManager.getInstance().askForHelp(this, need);
	}

	/** Name of the place for stories: the hunting zone the bot is in or the nearest one, or "" if none is near. */
	String placeName()
	{
		final Player player = _player;
		if (player == null)
		{
			return "";
		}
		if (player.isInsideZone(ZoneId.PEACE))
		{
			return "городских стен";
		}
		final AiData.Zone current = _hunt.currentZone();
		if ((current != null) && current.near(player.getX(), player.getY(), 3000))
		{
			return current.name();
		}
		AiData.Zone best = null;
		double bestD = 6000;
		for (AiData.Zone z : AiData.getZones())
		{
			final double d = Math.hypot(z.x() - player.getX(), z.y() - player.getY());
			if (d < bestD)
			{
				bestD = d;
				best = z;
			}
		}
		return best == null ? "" : best.name();
	}
	
	/** One status line for //aibot list. */
	String describe()
	{
		final Player player = _player;
		if (player == null)
		{
			return _name + ": offline";
		}
		return _name + ": Lv " + player.getLevel() + " " + player.getPlayerClass() + ", HP " + (int) player.getCurrentHp() + "/" + player.getMaxHp() + (player.isDead() ? " DEAD" : "") + ", at " + player.getX() + "," + player.getY() + "," + player.getZ() + (player.isTeleporting() ? ", TELEPORTING" : "") + ", " + _goals.describe() + (_goals.isOnTrip() ? ", TOWN TRIP" : "") + ", adena " + player.getAdena() + ", warehouse " + player.getWarehouse().getSize() + " stacks" + (AiSocial.isSelling(player) ? ", SELLING" : "") + (_goals.getWish().targets().isEmpty() ? "" : ", goal " + _goals.getWish().targets());
	}

	private static String loadAccountName(int objectId)
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT account_name FROM characters WHERE charId=?"))
		{
			ps.setInt(1, objectId);
			try (ResultSet rs = ps.executeQuery())
			{
				return rs.next() ? rs.getString(1) : null;
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBot: could not read account of character " + objectId, e);
			return null;
		}
	}
}
