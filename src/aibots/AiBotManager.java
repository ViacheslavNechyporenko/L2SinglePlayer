/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Entry point of the bot system: registry, admin command //aibot, event listeners, restore after restart.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.StringTokenizer;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.handler.AdminCommandHandler;
import org.l2jmobius.gameserver.handler.IAdminCommandHandler;
import org.l2jmobius.gameserver.mechanics.events.Containers;
import org.l2jmobius.gameserver.mechanics.events.EventType;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureDeath;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.player.OnPlayerChat;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.player.OnPlayerLevelChanged;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.player.OnPlayerLogin;
import org.l2jmobius.gameserver.mechanics.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Bot registry and control.
 * <ul>
 * <li>Started from GameServer (one line marked {@code // AIBOTS-HOOK}) after offline traders/players are restored.</li>
 * <li>Keeps the list of bots that should be online in {@code data/aibots/active.txt} and brings them back after a restart.</li>
 * <li>Admin command {@code //aibot} (access: highest access level, i.e. "Master" 100).</li>
 * </ul>
 */
public class AiBotManager
{
	private static final Logger LOGGER = Logger.getLogger(AiBotManager.class.getName());
	private static final Path ACTIVE_FILE = Path.of("data", "aibots", "active.txt");

	static final int HEAR_RANGE = 1500; // General chat is heard around the speaker.
	private static final long CONVERSATION_TIMEOUT_MS = 180_000; // A conversation ends after 3 minutes of silence.
	private static final int MAX_BOT_CHAIN = 3; // Max bot-to-bot replies triggered by one player line.
	private static final int AMBIENT_RANGE = 700; // Bots this close may start talking on their own (AiLife).
	/** ADR-0123 (user 25.12: "who talks to whom is unclear"): a bot comes up to another one this close before it answers. */
	static final int TALK_RANGE = 100;
	private static final int TRANSCRIPT_LINES = 10;
	
	private final Map<String, AiBot> _bots = new ConcurrentHashMap<>(); // key: lower-case name
	private final Map<String, Conversation> _rooms = new ConcurrentHashMap<>();
	private final AiLlm _llm = new AiLlm();
	private volatile boolean _initialized = false;
	/**
	 * R4-fix2: one model request per bot for a player's lines at a time. Lines that come while it runs wait here and are answered
	 * together right after the bot's answer is in the transcript (30.10: three queued requests of Oleok saw the same transcript and
	 * all three answered the same sentence; Kalion's answers came 40-90 s late, one per line).
	 */
	private final Map<String, Pending> _pending = new ConcurrentHashMap<>();
	/** R4-fix3: the player who last spoke to the bot (any channel) and when - an unnamed line near the bot is for it. */
	private final Map<String, Object[]> _lastTalk = new ConcurrentHashMap<>();
	private static final long BOUND_MS = 180_000;
	/** R4-fix3: a player offers to lead the bot («провести тебя?», «пошли покажу», «давай отведу»). */
	private static final java.util.regex.Pattern GUIDE_OFFER = java.util.regex.Pattern.compile("(?iu)(провест|провож|провед|отвед|отвест|довед|довест|покаж|показать\\s+дорог|пошли|пойд[её]м|ид[её]м\\s+со\\s+мной|за\\s+мной|provest|provozh|proved|otved|otvest|doved|dovest|pokazh|pokazat|poshli|poid[eyo]m|poyd[eyo]m|za\\s+mn[oy]i|lead\\s+you|show\\s+you|follow\\s+me)");
	/** Core 06.11b: a player teaches a behaviour skill in chat ("новый навык: ...", "new skill: ..."). */
	private static final java.util.regex.Pattern NEW_SKILL = java.util.regex.Pattern.compile("(?iu)^\\s*(новый\\s+(навык|скилл|скил)|nov(yi|yj|yy|ij|iy)\\s+(navyk|skill|skil)|new\\s+(ai\\s+)?skill)");
	/** R4-fix3: the bot claims to know / show the way - false while it needs (or gets) a guide (30.10: Ulion "я могу провести"). */
	private static final java.util.regex.Pattern FALSE_GUIDE = java.util.regex.Pattern.compile("(?iu)(иди\\s+за\\s+мной|следуй\\s+за\\s+мной|за\\s+мной[,!.]|я\\s+знаю(,)?\\s+(как|дорогу|куда|где)|могу\\s+(тебя\\s+)?(провести|показать|проводить)|покажу\\s+(тебе\\s+)?дорогу|проведу\\s+тебя|провожу\\s+тебя)");
	/** R4-fix3: the player teaches («не ходи туда», «сначала отдохни», «в следующий раз...») - only then a lesson is stored. */
	private static final java.util.regex.Pattern TEACH = java.util.regex.Pattern.compile("(?iuU)(\\bне\\s+(ходи|лезь|иди|бей|трогай|делай|бегай|агрь|бери|надо|стоит|нужно)|\\bne\\s+(hodi|lez|idi|bei|trogai|delai|begai|beri|nado|stoit|nuzhno)|хватит|перестань|в\\s+следующий\\s+раз|запомни|сначала|лучше\\s+(иди|бей|отдохни|сядь|не)|отдыхай|отдохни|осторожн|смелее|hvatit|perestan|zapomni|snachala|v\\s+sleduyushchi|luchshe|otdyhai|otdohni|ostorozhn|smelee|don'?t|never|next\\s+time|be\\s+careful)");
	/** R4-fix3: ...and a place is meant («туда», «там», «это место») - only then «avoid_place». */
	private static final java.util.regex.Pattern PLACE = java.util.regex.Pattern.compile("(?iuU)(туда|там\\b|сюда|здесь|это\\s+место|эту\\s+зону|tuda|tam\\b|suda|syuda|zdes|eto\\s+mesto|there|this\\s+place)");
	private static final long PENDING_MAX_MS = 150_000;
	/** R4-fix2: a player offers help in chat («кому нужна помощь», «nado pomoch?», "need help?") - bots that need it answer. */
	private static final java.util.regex.Pattern HELP_OFFER = java.util.regex.Pattern.compile("(?iu)(кому[- ]?(то)?\\s+(нужн|надо)\\S*\\s+помо|нужна\\s+(ли\\s+)?помощь|надо\\s+(ли\\s+)?помоч|помочь\\s+кому|komu[- ]?(to)?\\s+(nuzhn|nado)\\S*\\s+pomo|nuzhna\\s+(li\\s+)?pomosch|nado\\s+(li\\s+)?pomo|pomoch\\s+komu|tebe\\s+nado\\s+pomo|need\\s+(any\\s+)?help|anyone\\s+need|who\\s+needs\\s+help)");
	private static final int HELP_OFFER_BOTS = 2;

	/** Player lines that came while the bot's model request ran (see {@link #_pending}). */
	private static final class Pending
	{
		final long started = System.currentTimeMillis();
		final List<String> lines = new ArrayList<>();
		String speaker;
		ChatType channel;
		String channelName;
		Conversation room;
		boolean mentioned;
		Player privateTo;
	}

	protected AiBotManager()
	{
	}

	/** Called once on server start. */
	public synchronized void init()
	{
		if (_initialized)
		{
			return;
		}
		_initialized = true;

		AiDebugLog.init();
		AiData.loadKb();
		plugAutoPlayTarget(); // Core 04.12c: the socket of core hook H17 - the bots' choice of the autoplay's new target.
		plugTradeRange(); // Core 10.12 (owner quiz 10.12): the socket of core hook H19 - the trade distance x2.
		plugCursedAura(); // Core 12.12 (owner quiz 12.12): the socket of core hook H20 - no aura of a cursed sword (life.ini CursedAura).
		// Core 19.11 (user 19.11: "the healer killed in focus lies and waits for the allies' resurrection"): an offline-play player (a bot) is
		// no longer logged out 10 s after death (Custom\OfflinePlay.ini OfflinePlayLogoutOnDeath - set here at run time, the ini stays).
		org.l2jmobius.gameserver.config.custom.OfflinePlayConfig.OFFLINE_PLAY_LOGOUT_ON_DEATH = false;
		AiWeb.init();
		AiLife.init(); // R4: life.ini, world canon and chronicle, background jobs (biographies, memories, chapters, strategy).
		AiPanel.installBoard(); // Core 07.11: the GM panel is the GM's Alt+B Home page.
		AiBazaar.init(); // Core 15.11e: the Market (lots, history, login messages).
		AiTraders.load(adenaRate()); // T1 (owner 14.12): the Luxury Shop goods (traders.json) and the adena rate their auto prices follow.
		farmLevelGap(); // F1 (owner 14.12): the level gap rule of drop and spoil for the targeted farm.
		AiBrain.setXpRate(org.l2jmobius.gameserver.config.RatesConfig.RATE_XP); // ADR-0107: how many hours of Shadow weapons cover the weapon slot.
		AiLearned.load(); // R4-fix: learned routes and dead-end reports.
		AiDisputed.load(); // Core 07.12 (user quiz 07.12): traps and dead ends noted in a sick world (route_disputed.json).
		AiWorldHealth.start(() -> (int) _bots.values().stream().filter(AiBot::isSpawned).count(), AiBotManager::coreStopping); // Core 07.12: deadlock / frozen bots / shutdown detector (own daemon thread).
		AiMap.start(AiLife.mapPort()); // U4: the route map editor at http://127.0.0.1:<MapPort>/ (life.ini; 0 = off).
		AiClan.init(); // Core 18.11c: clans, wars, alliances, raids, halls, sieges (clans.json).
		AiClanTrial.init(); // Core 10.12 (owner quiz 10.12): a live player's trial for a bot clan (war kills, the fight with the leader).
		AiFestival.init(); // Core 19.11b: the Festival of Darkness teams of the bots (the coordinator, every minute).
		AiManor.init(); // Core 19.11b: the manor of the castles without an owner, the lords' manor by character.
		AiCraftLab.init(); // Core 26.11b: a running craft lab goes on after a restart (craftlab.json).
		AiAgent.wake(); // ADR-0095: the cloud agent - quests nobody passes, raids, requests of the players.
		AiDungeonLab.init(); // ADR-0143: the dungeon lab (dungeon_lab.json, dungeon_rooms.json; every group stands until the owner's button).
		AiRaidLab.init(); // Raid lab (owner quiz 27.12): raid_lab.json, the pulse of boss facts; nothing acts until a button.
		AiQuestLab.init(); // ADR-0059: the quest lab (questlab.json: the active quests back in the queue, their bots deleted; the sink of AiQuestLog).
		AiSiegeSmith.init(); // Core 27.11 (user quiz 27.11): a Warsmith for every bot clan without one (3 min after the start).
		dynamicLoad(); // Owner quiz 14.12 evening: a running //aibot dynamic plan goes on after a restart (dynamic.json).
		AiPopulation.load(); // ADR-2015: the launcher's order of bots; a stop ordered while the world slept - before the plan's first tick.
		ThreadPool.scheduleAtFixedRate(() ->
		{
			try
			{
				dynamicTick(); // Owner quiz 14.12 evening: the due batches of the //aibot dynamic plan.
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiBotManager: dynamic plan tick failed", e);
			}
		}, 60_000, DYNAMIC_TICK_MS);
		ThreadPool.scheduleAtFixedRate(() ->
		{
			try
			{
				AiMove.samplePlayers(); // Players' trails: "show me the way" routes and passive learning.
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiBotManager: player trail sampling failed", e);
			}
		}, 5000, 1000);
		AiKb.loadAsync(); // ~20 MB of datapack JSON for the LLM tools; the server start does not wait for it.
		ThreadPool.scheduleAtFixedRate(() ->
		{
			try
			{
				AiPopulation.tick(); // ADR-2015: the launcher's order (population_order.json) and its state (never throws).
				greetTick(); // Core 18.11: a bot that knows a player greets him first after a long parting (by character).
				AiBanter.tick(); // ADR-0038: the banter of the companions (never throws).
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiBotManager: greeting tick failed", e);
			}
		}, 30_000, 5_000);
		AdminCommandHandler.getInstance().registerHandler(new AdminAiBot());

		final Consumer<OnCreatureDeath> onDeath = this::onCreatureDeath;
		Containers.Global().addListener(new ConsumerEventListener(Containers.Global(), EventType.ON_CREATURE_DEATH, onDeath, this));
		final Consumer<OnPlayerLevelChanged> onLevel = this::onPlayerLevelChanged;
		Containers.Global().addListener(new ConsumerEventListener(Containers.Global(), EventType.ON_PLAYER_LEVEL_CHANGED, onLevel, this));
		final Consumer<OnPlayerChat> onChat = this::onPlayerChat;
		Containers.Global().addListener(new ConsumerEventListener(Containers.Global(), EventType.ON_PLAYER_CHAT, onChat, this));
		final Consumer<OnPlayerLogin> onLogin = event -> spoilRuleSoon(event.getPlayer()); // ADR-0108 (owner quiz 24.12): Spoil only for the dwarves.
		Containers.Global().addListener(new ConsumerEventListener(Containers.Global(), EventType.ON_PLAYER_LOGIN, onLogin, this));
		final Consumer<OnPlayerLogin> onArrival = event -> AiPopulation.onLogin(isBot(event.getPlayer())); // ADR-2015: the ordered bots come with the first live player.
		Containers.Global().addListener(new ConsumerEventListener(Containers.Global(), EventType.ON_PLAYER_LOGIN, onArrival, this));

		int restored = 0;
		for (String name : readActiveList())
		{
			try
			{
				getOrCreateEntry(name).spawn();
				restored++;
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiBotManager: could not restore bot " + name + ": " + e.getMessage());
			}
		}
		AiRevive.manaGiftInit(getBots()); // Core 27.11f (user 27.11): 500 mana potions to every bot of the server, once.
		AiGearGift.init(getBots()); // Core 27.11j (user quiz 27.11, round 10): A / S gear, shots, arrows, CP potions to every bot 61+, once.
		try
		{
			ensureCompanion(); // Companion (09.12, owner quiz): she is in the world from the first start (a refused name - a WARNING inside).
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBotManager: the companion " + AiCompanion.NAME + " could not be brought into the world", e);
		}
		AiPopulation.ready(); // ADR-2015: the bots of the world are back - from here on they are counted.
		LOGGER.info("AiBotManager: initialized, restored " + restored + " bot(s).");
		if (AiDebugLog.on())
		{
			AiDebugLog.log("-", "SYS", "AiBotManager initialized, restored " + restored + " bot(s), KB zones " + AiData.getZones().size());
		}
	}

	/**
	 * Companion (09.12, owner quiz): her bot - the running one, or spawned now (created at the first start as an Elven Fighter on the Temple
	 * Knight branch, on the square of Giran). The calling is Temple Knight, not Eva's Templar: AiCareer.ROLE_BY_CLASS knows the 2nd
	 * professions only (20 - TANK, 99 would fall back to MELEE); the 3rd profession has one way from Temple Knight anyway.
	 */
	private static AiBot ensureCompanion()
	{
		return AiCompanionBody.ensure(AiCompanion.NAME, true, org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass.ELVEN_FIGHTER.getId(), org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass.TEMPLE_KNIGHT.getId(), new Location(AiTrip.SQUARE_X, AiTrip.SQUARE_Y, AiTrip.SQUARE_Z));
	}

	/** The LLM client (AiLife sends the background jobs through it). */
	AiLlm llm()
	{
		return _llm;
	}

	/** Owner report 11.12: the running bot whose player has this object id, {@code null} - none (a live player, a bot logged out). */
	private AiBot botByObjectId(int objectId)
	{
		if (objectId == 0)
		{
			return null;
		}
		for (AiBot bot : _bots.values())
		{
			final Player player = bot.getPlayer();
			if ((player != null) && (player.getObjectId() == objectId))
			{
				return bot;
			}
		}
		return null;
	}

	private void onCreatureDeath(OnCreatureDeath event)
	{
		final Creature target = event.getTarget();
		// R4: a player killed by a player - the bots involved remember it, the chronicle gets it.
		if ((target != null) && target.isPlayer() && (event.getAttacker() != null) && event.getAttacker().isPlayable())
		{
			final Player victim = target.asPlayer();
			final Player killer = event.getAttacker().asPlayer();
			// Core 10.12 (owner quiz 10.12): a death in the trial fight of a clan leader and a live player on the arena is the trial's
			// outcome only - no revenge, feud, conflict count, war count or war boast follows it.
			if ((killer != null) && (killer != victim) && !victim.isInDuel() && !victim.isOnEvent() && !AiClanTrial.arenaDeath(killer, victim))
			{
				if (isBot(killer))
				{
					_bots.get(killer.getName().toLowerCase()).getCombat().onKilledPlayer(victim);
					AiClanRecruit.onKill(_bots.get(killer.getName().toLowerCase()), victim); // Core 18.11c: revenge / help duties.
				}
				if (isBot(victim))
				{
					final boolean swordHunt = AiCursed.huntDeath(_bots.get(victim.getName().toLowerCase()), killer); // ADR-0111: two hunters of a cursed weapon.
					if (!swordHunt)
					{
						AiFeud.onBotKilled(_bots.get(victim.getName().toLowerCase()), killer); // Core 04.12: a death in the field - a feud of rounds.
					}
					_bots.get(victim.getName().toLowerCase()).getCombat().onKilledByPlayer(killer);
					if (!swordHunt)
					{
						AiClanRecruit.onMemberKilled(_bots.get(victim.getName().toLowerCase()), killer); // Core 18.11c: grievance, revenge.
						AiConflict.onKilled(_bots.get(victim.getName().toLowerCase()), killer); // Core 30.11: the count of the conflict - is it worth going on.
					}
				}
				AiClanWar.onWarKill(killer, victim); // Core 18.11c: the war count, boasts.
				AiClanTrial.onKill(killer, victim); // Core 10.12 (owner quiz 10.12): a live player's kill of a war enemy of a bot clan - his trial for it.
			}
		}
		if (((target instanceof org.l2jmobius.gameserver.entity.actor.instance.RaidBoss) || (target instanceof org.l2jmobius.gameserver.entity.actor.instance.GrandBoss)) && (event.getAttacker() != null) && event.getAttacker().isPlayable())
		{
			AiRaid.onBossDeath((org.l2jmobius.gameserver.entity.actor.Npc) target, event.getAttacker().asPlayer()); // Core 18.11c: clan reputation.
		}
		if ((target != null) && target.isAttackable() && (event.getAttacker() != null) && event.getAttacker().isPlayable() && (event.getAttacker().asPlayer() != null))
		{
			AiRival.onMobKilled(target.asAttackable(), event.getAttacker().asPlayer()); // Core 17.11c: a monster taken near a hunting bot.
			AiLoot.killed(target.asAttackable(), event.getAttacker().asPlayer()); // ADR-0129 (user quiz 25.12): its drop at once, whoever of the party killed it.
		}
		if ((target != null) && target.isAttackable() && target.asAttackable().isSpoiled())
		{
			// Owner report 11.12 (quiz 11.12): the bot that spoiled the monster sweeps it, whoever finished it - itself, a party mate, a pet
			// or a summon (was: only a kill by the bot itself; 38 of 133 spoiled kills "spoiled by someone else", pet kills not seen at all).
			final AiBot spoiler = botByObjectId(target.asAttackable().getSpoilerObjectId());
			if (spoiler != null)
			{
				spoiler.onSpoiledCorpse(target.asAttackable(), event.getAttacker() == null ? "?" : event.getAttacker().getName());
			}
		}
		if ((target != null) && target.isAttackable() && (event.getAttacker() != null) && event.getAttacker().isPlayer())
		{
			final AiBot killer = _bots.get(event.getAttacker().getName().toLowerCase());
			if ((killer != null) && (killer.getPlayer() == event.getAttacker()))
			{
				killer.onKill(target.asAttackable()); // The kill journal and counters (the sweep is the spoiler's, above).
			}
			return;
		}
		if ((target == null) || !target.isPlayer())
		{
			return;
		}
		AiRival.onPlayerKilled(target.asPlayer()); // Core 17.11c: a side of a fight over a place may have fallen (to anyone).
		AiPkDrop.onPlayerDeath(target.asPlayer(), event.getAttacker()); // Core 03.12: what fell out of him (a bot or a live player).
		AiPkDrop.karmaAtDeath(target.asPlayer()); // ADR-0086 (owner quiz 19.12): a death takes life.ini KarmaDeathLossPercent of the karma.
		final AiBot bot = _bots.get(target.getName().toLowerCase());
		if ((bot != null) && (bot.getPlayer() == target))
		{
			// ADR-0075 (run 16.12): the summon of a player killed it - the owner is the killer (was: the summon's name, "killed by a
			// monster" for AiHunt.onDeath - 703 deaths went to AiCoach, 132 needless retreats).
			final Creature attacker = event.getAttacker();
			final Creature killer = attacker == null ? null : killerOf(attacker, attacker.asPlayer(), target);
			bot.onDeath(killer == null ? "неизвестно кого" : killer.getName(), killer == null ? 0 : killer.getLevel());
		}
	}

	/**
	 * ADR-0075 (run 16.12): who is named as the killer of {@code victim} - the player behind the attacker (a summon, a pet, a trap), else the
	 * attacker itself: a monster, an NPC, a player, and the victim's own summon (the victim is never named as its own killer for it).
	 * @param owner {@code attacker.asPlayer()}: the attacker itself for a player, the owner for a summon, {@code null} for a monster
	 */
	static <T> T killerOf(T attacker, T owner, T victim)
	{
		return (owner == null) || (owner == victim) ? attacker : owner;
	}

	/** ms: the core gives the auto-get skills around the events of a login and a level (the order is not known) - the rule comes after them. */
	private static final long SPOIL_RULE_DELAY_MS = 1000;

	/** ADR-0108 (owner quiz 24.12): a login or a level, a bot or a live player - Spoil and Sweeper by the rule of {@link AiSpoilRule}. */
	private static void spoilRuleSoon(Player player)
	{
		if (player != null)
		{
			ThreadPool.schedule(() -> AiSpoilRule.apply(player), SPOIL_RULE_DELAY_MS);
		}
	}

	private void onPlayerLevelChanged(OnPlayerLevelChanged event)
	{
		final Player player = event.getPlayer();
		spoilRuleSoon(player); // ADR-0108: the core gave the auto-get skills of the new level to a bot and to a live player alike.
		if ((event.getNewLevel() > event.getOldLevel()) && isBot(player))
		{
			final AiBot bot = _bots.get(player.getName().toLowerCase());
			bot.event("level", "получил " + event.getNewLevel() + " уровень");
			ThreadPool.schedule(bot::onLevelUp, 1000);
		}
		else if ((event.getNewLevel() > event.getOldLevel()) && (player != null) && !isBot(player))
		{
			AiCompanion.onOwnerLevel(player, event.getNewLevel()); // Companion (09.12, owner quiz): her level follows the owner's.
		}
	}
	
	/** Core 30.11c: draws of a short name before a middle syllable goes in, of a one-middle name before a second one, and in all. */
	private static final int NAME_SHORT_DRAWS = 80;
	private static final int NAME_LONGER_DRAWS = 220;
	private static final int NAME_DRAWS = 320;
	
	/**
	 * ADR-0128 (user quiz 25.12): a free real nickname of a Lineage 2 player ({@link AiNames#nicksFor}): one of the class of
	 * {@code baseClassId} first; the sex - as the nickname says, else drawn here. Names of wiped bots come back only when no fresh
	 * nickname is left. The names of syllables (Core 30.11c: "Aldren", "Sylwen") are the last resort - no file or every nickname in use -
	 * so that a bot is still created.
	 * @return the name, or {@code null} when no free one was found - the bot is not created then
	 */
	static String randomName(int baseClassId)
	{
		final boolean female = Rnd.get(2) == 1;
		final List<AiNames.Nick> nicks = AiNames.nicksFor(baseClassId);
		for (boolean retiredToo : new boolean[]
		{
			false,
			true
		})
		{
			for (AiNames.Nick nick : nicks)
			{
				if (freeName(nick.name(), retiredToo) && AiNames.take(nick.name(), nick.female() == null ? female : nick.female()))
				{
					return nick.name();
				}
			}
		}
		final String race = AiNames.raceOf(baseClassId);
		if (!nicks.isEmpty())
		{
			LOGGER.warning("AiBotManager: none of " + nicks.size() + " real nicknames is free - a name of syllables for a " + race + ".");
		}
		for (int attempt = 0; attempt < NAME_DRAWS; attempt++)
		{
			final String name = AiNames.make(race, female, attempt < NAME_SHORT_DRAWS ? 0 : attempt < NAME_LONGER_DRAWS ? 1 : 2);
			if ((name != null) && freeName(name, false) && AiNames.take(name, female))
			{
				return name;
			}
		}
		LOGGER.warning("AiBotManager: no free name for a " + race + (female ? " woman" : " man") + " in " + NAME_DRAWS + " draws - the bot is not created.");
		return null;
	}

	/** Nobody has the name: not Claude's (09.12, owner quiz), no character, no stray memory file; a wiped bot's - only with {@code retiredToo}. */
	private static boolean freeName(String name, boolean retiredToo)
	{
		return AiBot.isValidName(name) && !AiCompanion.is(name) && (retiredToo || !retiredNames().contains(name.toLowerCase())) && !org.l2jmobius.gameserver.data.sql.CharInfoTable.getInstance().doesCharNameExist(name) && !Files.exists(AiPersona.DIR.resolve(name.toLowerCase() + ".json"));
	}
	
	/**
	 * Creates {@code perClass} new bots of every base class at their race's starting village (one every 2 s,
	 * so the server does not stutter) and lets them live on their own.
	 */
	public void populate(int perClass, Player gm)
	{
		final List<int[]> jobs = new ArrayList<>();
		for (int cls : AiBot.BASE_CLASS_IDS)
		{
			for (int i = 0; i < perClass; i++)
			{
				jobs.add(new int[]
				{
					cls
				});
			}
		}
		for (int i = 0; i < jobs.size(); i++)
		{
			final int cls = jobs.get(i)[0];
			ThreadPool.schedule(() ->
			{
				final String name = randomName(cls);
				final String result = name == null ? "No free name - the bot was not created (see the server log)." : spawnBot(name, cls, null);
				if (gm != null)
				{
					gm.sendMessage(result);
				}
			}, 2000L * i);
		}
	}
	
	/**
	 * N1b: creates {@code count} new Lv 1 bots, each with a calling from {@link AiCareer#ROSTER} (the 31 Interlude 2nd professions), of the
	 * base class that profession grows from, at that race's starting village, one every 2 s. The profession choice at 20 and 40 follows the
	 * calling. ADR-0108 (owner quiz 24.12; was a round robin): the callings by the shares of life.ini Mix* ({@link AiClassMix}) - the whole
	 * batch is planned at once, the bots of the world and the ones on their way count.
	 */
	public void roster(int count, Player gm)
	{
		synchronized (_mixLock)
		{
			final int[] targets = AiClassMix.plan(callings(), AiClassMix.shares(AiLife.classMix()), count, 0);
			for (int i = 0; i < targets.length; i++)
			{
				newBotOf(targets[i], 2000L * i, gm);
			}
		}
	}

	/** ADR-0108: one bot of the {@code //aibot dynamic} plan - the calling furthest below its share, equal ones from the plan's round. */
	private void newBotByMix(int index)
	{
		synchronized (_mixLock)
		{
			newBotOf(AiClassMix.next(callings(), AiClassMix.shares(AiLife.classMix()), index), 0, null);
		}
	}

	// ADR-0108: the bots ordered but not in the world yet - a batch is ordered at once, its bots come one every 2 s.
	private final Object _mixLock = new Object();
	private final int[] _coming = new int[AiCareer.ROSTER.length]; // by the index of AiCareer.ROSTER (guarded by _mixLock)
	private final java.util.Set<String> _comingNames = new java.util.HashSet<>(); // lower-case names being created now: counted in _coming, not in the world (guarded by _mixLock)

	/** ADR-0108: a bot with this calling is ordered ({@code by} 1) or its creation is over, done or refused ({@code by} -1). */
	private void coming(int target, String name, int by)
	{
		synchronized (_mixLock)
		{
			final int i = AiClassMix.indexOf(target);
			if (i >= 0)
			{
				_coming[i] = Math.max(0, _coming[i] + by);
			}
			if (name != null)
			{
				_comingNames.remove(name.toLowerCase());
			}
		}
	}

	/**
	 * ADR-0108: the bots by calling, in the order of {@link AiCareer#ROSTER}: the ones this manager knows (in the world or to be brought back
	 * to it; a bot sent away by {@code //aibot despawn} is not known) and the ones on their way. Not counted: the bots of the labs and the
	 * companion.
	 */
	private int[] callings()
	{
		synchronized (_mixLock)
		{
			final int[] counts = _coming.clone();
			for (AiBot bot : getBots())
			{
				final int i = mixed(bot) ? AiClassMix.indexOf(bot.getCareer().targetClass()) : -1;
				if (i >= 0)
				{
					counts[i]++;
				}
			}
			return counts;
		}
	}

	/** ADR-2015: @return the bots of {@link #callings} in all, a calling of any kind, without the companion */
	int population()
	{
		synchronized (_mixLock)
		{
			int n = java.util.Arrays.stream(_coming).sum();
			for (AiBot bot : getBots())
			{
				if (mixed(bot) && !AiCompanion.is(bot.getName()))
				{
					n++;
				}
			}
			return n;
		}
	}

	/** ADR-0108: does the bot count in the class mix (called under _mixLock)? */
	private boolean mixed(AiBot bot)
	{
		final String name = bot.getName();
		return !AiCraftLab.isLab(name) && !AiQuestLab.is(name) && !_comingNames.contains(name.toLowerCase()); // The companion counts as any bot (review 24.12: no cut-in by her name).
	}

	/** ADR-0108 (owner quiz 24.12): {@code //aibot mix} - the shares of life.ini Mix* and the bots of the world by groups. */
	private List<String> mixLines()
	{
		synchronized (_mixLock)
		{
			int coming = 0;
			for (int c : _coming)
			{
				coming += c;
			}
			int others = 0;
			for (AiBot bot : getBots())
			{
				if (mixed(bot) && (AiClassMix.indexOf(bot.getCareer().targetClass()) < 0))
				{
					others++;
				}
			}
			return AiClassMix.lines(AiLife.classMix(), callings(), coming, others);
		}
	}

	/**
	 * Owner request 11.12 ({@code //aibot add <profession> [count]}): {@code count} new Lv 1 bots with one calling - the 2nd profession
	 * {@code target} of {@link AiCareer#ROSTER} - of the base class it grows from, at that race's starting village, one every 2 s. Like
	 * {@link #roster}: no level and no profession is given, the bots grow into it themselves. The GM's word: the calling is not changed by the
	 * shares of ADR-0108, but these bots count in them.
	 */
	public void addOfClass(int target, int count, Player gm)
	{
		for (int i = 0; i < count; i++)
		{
			newBotOf(target, 2000L * i, gm);
		}
	}

	/** One new Lv 1 bot with the calling {@code target} after {@code delayMs} ({@link #roster}, {@link #addOfClass}, {@link #newBotByMix}). */
	private void newBotOf(int target, long delayMs, Player gm)
	{
		final int base = AiCareer.baseOf(target);
		coming(target, null, 1); // ADR-0108: on its way - counted until the creation is over, done or refused.
		final java.util.concurrent.ScheduledFuture<?> task = ThreadPool.schedule(() ->
		{
			String name = null;
			final String result;
			try
			{
				name = randomName(base);
				if (name != null)
				{
					synchronized (_mixLock)
					{
						_comingNames.add(name.toLowerCase());
					}
				}
				result = name == null ? "No free name - the bot was not created (see the server log)." : spawnBot(name, base, null, target);
			}
			finally
			{
				coming(target, name, -1);
			}
			LOGGER.info("AiBotManager: roster - " + result);
			if (gm != null)
			{
				gm.sendMessage(result);
			}
		}, delayMs);
		if (task == null)
		{
			coming(target, null, -1); // The pool refused (the server goes down).
		}
	}

	// ---------------------------------------------------------------- //aibot dynamic (owner quiz 14.12 evening)

	private static final String DYNAMIC_USAGE = "Usage: //aibot dynamic <total> <max per batch> <hours> <min step minutes> [now]";
	private static final long DYNAMIC_TICK_MS = 30_000; // ms: how often the due batches are looked for
	private static final long DYNAMIC_GAP_MS = 2000; // ms: between two new bots, as //aibot roster
	private final Object _dynamicLock = new Object();
	private AiDynamic _dynamic; // the running plan, or null (guarded by _dynamicLock)
	private boolean _dynamicBusy; // a chain of bot creations of the plan runs (guarded by _dynamicLock)

	/** Owner quiz 14.12 evening: the plan of dynamic.json at the start, caught up after the downtime. */
	private void dynamicLoad()
	{
		final AiDynamic plan = AiDynamic.load(AiDynamic.FILE, System.currentTimeMillis());
		if (plan == null)
		{
			return;
		}
		synchronized (_dynamicLock)
		{
			_dynamic = plan;
			plan.save(AiDynamic.FILE);
		}
		LOGGER.info("AiBotManager: dynamic plan goes on - " + plan.summary());
	}

	/** Owner quiz 14.12 evening: every {@value #DYNAMIC_TICK_MS} ms - starts the chain of bot creations if a batch is due. */
	void dynamicTick()
	{
		final AiDynamic plan;
		synchronized (_dynamicLock)
		{
			plan = _dynamic;
			if ((plan == null) || _dynamicBusy)
			{
				return;
			}
			final long now = System.currentTimeMillis();
			if (plan.catchUp(now))
			{
				plan.save(AiDynamic.FILE);
			}
			if (!plan.hasWork(now))
			{
				return;
			}
			_dynamicBusy = true;
		}
		dynamicStep(plan);
	}

	/**
	 * One bot of the plan, the file written, the next one in 2 s. ADR-0108 (owner quiz 24.12): its calling is by the shares of life.ini Mix*;
	 * the plan's never reset round of AiCareer.ROSTER only decides between equal ones (the format of dynamic.json is the same).
	 */
	private void dynamicStep(AiDynamic plan)
	{
		final int index;
		final boolean done;
		synchronized (_dynamicLock)
		{
			if (_dynamic != plan)
			{
				return; // stopped (stop clears the busy flag)
			}
			try
			{
				index = plan.takeOne(System.currentTimeMillis(), AiCareer.ROSTER.length);
				done = plan.done();
				if (done)
				{
					_dynamic = null;
					_dynamicBusy = false;
					AiDynamic.remove(AiDynamic.FILE);
					LOGGER.info("AiBotManager: dynamic plan done - " + plan.summary());
				}
				else if (index < 0)
				{
					_dynamicBusy = false;
					return; // the batch is over, the next one is not due yet
				}
				else
				{
					plan.save(AiDynamic.FILE);
				}
			}
			catch (RuntimeException e)
			{
				_dynamicBusy = false;
				throw e;
			}
		}
		if (index >= 0)
		{
			newBotByMix(index);
		}
		if (!done)
		{
			ThreadPool.schedule(() ->
			{
				try
				{
					dynamicStep(plan);
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "AiBotManager: dynamic plan step failed", e);
				}
			}, DYNAMIC_GAP_MS);
		}
	}

	/** ADR-2015: a new plan or its refusal; {@code written} - its file is on the disk. */
	record DynamicStart(AiDynamic.Build build, boolean written)
	{
	}

	/** ADR-2015: a new plan and its file; the caller starts it by {@link #dynamicTick}. @return {@code null} - a plan is running */
	DynamicStart dynamicStart(int total, int maxBatch, int windowMin, int stepMin, int now, String by)
	{
		synchronized (_dynamicLock)
		{
			if (_dynamic != null)
			{
				return null;
			}
			final AiDynamic.Build build = AiDynamic.within(total, maxBatch, windowMin, stepMin, now, System.currentTimeMillis(), 0, new java.util.Random());
			_dynamic = build.plan();
			if (_dynamic != null)
			{
				LOGGER.info("AiBotManager: dynamic plan started by " + by + " - " + total + " " + maxBatch + " " + _dynamic.hours + " " + stepMin + " " + now + ", " + _dynamic.batches.size() + " batch(es)");
			}
			return new DynamicStart(build, (_dynamic != null) && _dynamic.save(AiDynamic.FILE));
		}
	}

	/**
	 * ADR-2015: stops the plan that began at {@code startMs} - the running one, or the one lying in dynamic.json while none runs. Compared and
	 * carried out under the lock: a plan a GM began meanwhile is not touched. Without its file removed the plan goes on, else a restart would
	 * bring it back.
	 */
	AiPopulation.Stop dynamicStop(long startMs, String by)
	{
		synchronized (_dynamicLock)
		{
			final AiPopulation.Stop stop = AiPopulation.stopPlan(_dynamic, startMs);
			if (stop == AiPopulation.Stop.DONE)
			{
				LOGGER.info("AiBotManager: dynamic plan stopped by " + by + " - " + (_dynamic == null ? "it lay in the file" : _dynamic.summary()));
				_dynamic = null;
				_dynamicBusy = false;
			}
			return stop;
		}
	}

	/** ADR-2015: @return how far the running plan is, {@code null} - none is running */
	AiPopulation.Plan dynamicProgress()
	{
		synchronized (_dynamicLock)
		{
			return _dynamic == null ? null : AiPopulation.Plan.of(_dynamic);
		}
	}

	/** Owner quiz 14.12 evening: {@code //aibot dynamic <total> <max per batch> <hours> <min step minutes> [now] | status | stop}. */
	private boolean dynamicCommand(List<String> words, Player gm)
	{
		final String first = words.isEmpty() ? "" : words.get(0).toLowerCase();
		if (first.equals("status"))
		{
			synchronized (_dynamicLock)
			{
				if (_dynamic == null)
				{
					gm.sendMessage("No dynamic plan. " + DYNAMIC_USAGE);
					return true;
				}
				for (String line : _dynamic.statusLines(System.currentTimeMillis(), java.time.ZoneId.systemDefault()))
				{
					gm.sendMessage(line);
				}
			}
			return true;
		}
		if (first.equals("stop"))
		{
			synchronized (_dynamicLock)
			{
				if (_dynamic == null)
				{
					gm.sendMessage("No dynamic plan.");
					return true;
				}
				final AiDynamic plan = _dynamic;
				_dynamic = null;
				_dynamicBusy = false;
				AiDynamic.remove(AiDynamic.FILE);
				LOGGER.info("AiBotManager: dynamic plan stopped by " + gm.getName() + " - " + plan.summary());
				gm.sendMessage(plan.stopText());
			}
			return true;
		}
		if ((words.size() < 4) || (words.size() > 5))
		{
			gm.sendMessage(DYNAMIC_USAGE + " | status | stop - e.g. //aibot dynamic 400 12 48 15 62");
			return false;
		}
		final int[] n = new int[5];
		for (int i = 0; i < words.size(); i++)
		{
			try
			{
				n[i] = Integer.parseInt(words.get(i));
			}
			catch (NumberFormatException e)
			{
				gm.sendMessage("Not a number: '" + words.get(i) + "'. " + DYNAMIC_USAGE);
				return false;
			}
		}
		final String wrong = AiDynamic.checkArgs(n[0], n[1], n[2], n[3], n[4]);
		if (wrong != null)
		{
			gm.sendMessage("Wrong numbers: " + wrong + ". " + DYNAMIC_USAGE);
			return false;
		}
		synchronized (_dynamicLock)
		{
			final DynamicStart start = dynamicStart(n[0], n[1], n[2] * 60, n[3], n[4], gm.getName());
			if (start == null)
			{
				gm.sendMessage("A dynamic plan is running (//aibot dynamic status) - stop it first: //aibot dynamic stop");
				return false;
			}
			if (start.build().plan() == null)
			{
				gm.sendMessage("Does not fit: " + start.build().refusal() + ".");
				return false;
			}
			gm.sendMessage(start.build().plan().startText(java.time.ZoneId.systemDefault()));
			gm.sendMessage("Callings by the shares of life.ini Mix* (//aibot mix).");
			if (!start.written())
			{
				gm.sendMessage("The plan file " + AiDynamic.FILE + " could not be written (see the server log) - the plan runs, but a restart ends it.");
			}
		}
		dynamicTick(); // the bots of "now" start at once
		return true;
	}

	/** N1b: lower-case names of wiped bots (the chronicle and players remember them; given again only when no fresh nickname is left - ADR-0128). */
	private static final Path RETIRED_FILE = Path.of("data", "aibots", "retired.txt");
	private static volatile java.util.Set<String> _retired;

	private static java.util.Set<String> retiredNames()
	{
		java.util.Set<String> set = _retired;
		if (set == null)
		{
			set = ConcurrentHashMap.newKeySet();
			try
			{
				if (Files.exists(RETIRED_FILE))
				{
					for (String line : Files.readAllLines(RETIRED_FILE, StandardCharsets.UTF_8))
					{
						final String n = line.trim().toLowerCase();
						if (!n.isEmpty() && !n.startsWith("#"))
						{
							set.add(n);
						}
					}
				}
			}
			catch (IOException e)
			{
				LOGGER.log(Level.WARNING, "AiBotManager: cannot read " + RETIRED_FILE, e);
			}
			_retired = set;
		}
		return set;
	}

	/**
	 * N1b {@code //aibot wipe confirm}: a new generation from level 1 that keeps what was learned. Deleted: every character on an
	 * {@code aibot_} account (level, class, items, warehouse, quests, skills - the core's own character deletion) and the bots'
	 * personal memory (moved to {@code data/aibots/archive/<time>/memory}: biography, relations, memories, career, lessons); Core 15.11f -
	 * their Market lots, the private lots made for them and their market history ({@link AiBazaar#forget}).
	 * Kept: learned routes and traps ({@code learned_routes.json}), learned skills ({@code learned_skills.json}), dead-end
	 * reports, the world chronicle (the old bots become its legends), the KB and all settings. Wiped names go to
	 * {@code retired.txt} and are not given again.
	 * @return lines for the GM
	 */
	/**
	 * Core 03.12 (user quiz 03.12: "the siege Warsmiths only on the test sieges, and remove the old ones"): one bot leaves for good - out of its
	 * clan (AiClanCore.remove), out of the world and of active.txt, the character deleted (the core's own deletion), its Market lots
	 * forgotten, its memory to {@code data/aibots/archive/<time>/memory}. Only a bot of this manager ({@code aibot_} account).
	 * @return what happened (for the log / the GM)
	 */
	public synchronized String deleteBot(String name, String why)
	{
		if (AiCompanion.is(name))
		{
			return name + ": the companion - kept"; // Companion (09.12, owner quiz): never deleted alone (ADR-0089: only the wipe takes her, and brings her back).
		}
		final AiBot bot = _bots.get(name.toLowerCase());
		if (bot == null)
		{
			return name + ": not a bot of this server - kept";
		}
		final Player p = bot.getPlayer();
		final int objectId = p != null ? p.getObjectId() : org.l2jmobius.gameserver.data.sql.CharInfoTable.getInstance().getIdByName(name);
		for (org.l2jmobius.gameserver.entity.clan.Clan clan : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClans())
		{
			if ((clan.getClanMember(name) != null) && (clan.getClanMember(name).getObjectId() == clan.getLeaderId()))
			{
				return name + ": the leader of the clan " + clan.getName() + " - kept";
			}
		}
		for (org.l2jmobius.gameserver.entity.clan.Clan clan : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClans())
		{
			if (clan.getClanMember(name) != null)
			{
				AiClanCore.remove(clan, name, false);
			}
		}
		if (bot.isSpawned())
		{
			bot.despawn();
		}
		_bots.remove(name.toLowerCase());
		saveActiveList();
		if (objectId > 0)
		{
			final Player still = World.getPlayer(objectId);
			if (still != null)
			{
				org.l2jmobius.gameserver.network.Disconnection.of(still).storeAndDelete();
			}
			org.l2jmobius.gameserver.network.GameClient.deleteCharByObjId(objectId);
			AiBazaar.forget(java.util.Set.of(objectId), List.of(name));
		}
		try
		{
			final Path f = AiPersona.DIR.resolve(name.toLowerCase() + ".json");
			if (Files.exists(f))
			{
				final Path archive = Path.of("data", "aibots", "archive", java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmm")), "memory");
				Files.createDirectories(archive);
				Files.move(f, archive.resolve(f.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("AiBotManager: " + name + " - the memory file was not archived: " + e.getMessage());
		}
		LOGGER.info("AiBotManager: " + name + " deleted (" + why + ").");
		return name + " deleted (" + why + ")";
	}

	public synchronized List<String> wipe()
	{
		final List<String> out = new ArrayList<>();
		// 0. Core 16.11e: money the bots owe live players for buffs not given goes back now, from the bag (the player online); an offline
		// player hears at his login that it is lost (AiBuffs.botsGone). The players' debts to the bots go with the bots.
		final List<String> wiped = new ArrayList<>();
		// ADR-0089 (owner report and quiz 20.12; was "the wipe keeps her", 09.12): the wipe takes the companion too - her character, bag,
		// warehouse, lots and clan go as any bot's. Only her name is not retired and her memory file is not archived (she remembers the
		// world before); at the end she is born again at level 1 on the square of Giran, waiting for a call.
		AiCompanion.onWipe();
		for (AiBot bot : getBots())
		{
			wiped.add(bot.getName());
			final Player bp = bot.getPlayer();
			for (AiBuffs.Debt d : AiBuffs.debtsOfBot(bot.getName()))
			{
				if (!d.botOwes())
				{
					continue;
				}
				final Player to = World.getPlayer(d.player());
				final int paid = (bp == null) || (to == null) ? 0 : AiSocial.payOut(bp, to, Math.min(d.amount(), bp.getAdena()));
				if (paid > 0)
				{
					AiBuffs.settle(bot.getName(), d.player(), true, paid);
					to.sendMessage(bot.getName() + " returned " + paid + " adena of a buff deal before leaving the world.");
				}
				out.add("Debt " + bot.getName() + " -> " + d.player() + " " + d.amount() + " adena: " + (paid >= d.amount() ? "returned" : paid > 0 ? "returned " + paid + ", the rest is lost" : to == null ? "the player is offline - told at his login" : "the bot has no adena"));
			}
			out.addAll(AiCrystal.wipe(bot.getName(), bp)); // ADR-0101: the crystals a crystallizer owes a live player go into his bag.
		}
		// 1. Every bot leaves the world (saved first, so nothing is written after the delete).
		int despawned = 0;
		for (AiBot bot : getBots())
		{
			if (bot.isSpawned())
			{
				bot.despawn();
				despawned++;
			}
		}
		_bots.clear();
		saveActiveList();
		// 2. Every bot character in the database, also ones no longer in active.txt.
		final Map<Integer, String> chars = new java.util.LinkedHashMap<>();
		final Map<String, int[]> classLevel = new java.util.HashMap<>(); // N1c: lower-case name -> [class id, level]
		try (java.sql.Connection con = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
			java.sql.PreparedStatement ps = con.prepareStatement("SELECT charId, char_name, classid, level FROM characters WHERE account_name LIKE ?"))
		{
			ps.setString(1, AiBot.ACCOUNT_PREFIX.replace("_", "\\_") + "%");
			try (java.sql.ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					chars.put(rs.getInt("charId"), rs.getString("char_name"));
					classLevel.put(rs.getString("char_name").toLowerCase(), new int[]
					{
						rs.getInt("classid"),
						rs.getInt("level")
					});
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBotManager: wipe - cannot list bot characters", e);
			out.add("Wipe stopped: cannot read the characters table (" + e.getMessage() + "). Nothing deleted.");
			return out;
		}
		int deleted = 0;
		for (Map.Entry<Integer, String> c : chars.entrySet())
		{
			final Player still = World.getPlayer(c.getKey());
			if (still != null)
			{
				org.l2jmobius.gameserver.network.Disconnection.of(still).storeAndDelete(); // An old store trader etc.
			}
			try
			{
				org.l2jmobius.gameserver.network.GameClient.deleteCharByObjId(c.getKey());
				deleted++;
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiBotManager: wipe - cannot delete " + c.getValue(), e);
				out.add("Could not delete " + c.getValue() + ": " + e.getMessage());
			}
		}
		// 2a. Core 15.11f: their Market lots, the private lots made for them and their market history go (the ids may be given again).
		final int lots = AiBazaar.forget(chars.keySet(), chars.values());
		// 2b. Core 16.11e: what they still owe live players is told at the player's login; what players owe them is gone.
		wiped.addAll(chars.values());
		AiBuffs.botsGone(wiped);
		AiModels.wipe();
		AiRaidReview.wipe(); // ADR-0091: the clans are gone - their lessons about the bosses too.
		// 3. N1c: every wiped bot with a memory file becomes an ancestor (data/aibots/legacy.json) - new bots hear their stories.
		final List<AiLegacy.Ancestor> generation = new ArrayList<>();
		for (String n : chars.values())
		{
			if (AiCompanion.is(n))
			{
				continue; // ADR-0089: she comes back herself - not an ancestor.
			}
			final Path f = AiPersona.DIR.resolve(n.toLowerCase() + ".json");
			final int[] cl = classLevel.getOrDefault(n.toLowerCase(), new int[]
			{
				0,
				1
			});
			try
			{
				if (Files.exists(f))
				{
					final org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass pc = org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass.getPlayerClass(cl[0]);
					generation.add(AiLegacy.fromPersona(AiData.parseJson(Files.readString(f, StandardCharsets.UTF_8)), pc == null ? "?" : pc.name(), cl[1]));
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiBotManager: wipe - " + n + " could not become an ancestor: " + e.getMessage());
			}
		}
		if (!generation.isEmpty())
		{
			AiLegacy.addGeneration(generation);
		}
		// 4. Personal memory to the archive; names retired.
		final String stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmm"));
		final Path archive = Path.of("data", "aibots", "archive", stamp, "memory");
		int archived = 0;
		try
		{
			if (Files.isDirectory(AiPersona.DIR))
			{
				Files.createDirectories(archive);
				try (java.util.stream.Stream<Path> files = Files.list(AiPersona.DIR))
				{
					for (Path f : files.filter(f -> f.toString().endsWith(".json") && !f.getFileName().toString().equalsIgnoreCase(AiCompanion.NAME + ".json")).toList())
					{
						Files.move(f, archive.resolve(f.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
						archived++;
					}
				}
			}
			final java.util.Set<String> retired = retiredNames();
			final List<String> lines = new ArrayList<>();
			if (!Files.exists(RETIRED_FILE))
			{
				lines.add("# Names of wiped AI bots (//aibot wipe) - given to a new bot only when no fresh nickname is left. One per line.");
			}
			for (String n : chars.values())
			{
				if (!AiCompanion.is(n) && retired.add(n.toLowerCase())) // ADR-0089: her name is hers again in the new world.
				{
					lines.add(n);
				}
			}
			Files.write(RETIRED_FILE, lines, StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiBotManager: wipe - archive failed", e);
			out.add("Archive of the memory files failed: " + e.getMessage());
		}
		final String summary = "Wipe: " + despawned + " bot(s) left the world, " + deleted + "/" + chars.size() + " character(s) deleted, " + lots + " market lot(s) removed, " + archived + " memory file(s) -> " + archive.getParent() + ", " + generation.size() + " became ancestors (" + AiLegacy.size() + " in legacy.json); kept: " + AiLearned.routeCount() + " learned route(s), " + AiLearned.traps().size() + " trap(s), " + AiLearned.problemCount() + " dead-end report(s), learned skills, chronicle, KB.";
		LOGGER.info("AiBotManager: " + summary + " Names: " + chars.values());
		AiChronicle.note("-", "Ушло старое поколение искателей приключений: " + String.join(", ", chars.values().stream().filter(n -> !AiCompanion.is(n)).toList()) + ". Их дороги и уроки остались миру, а в деревнях просыпаются новые герои.", 4);
		out.add(summary);
		// ADR-0087 (owner quiz 19.12, round 5): the clans left without a single character go with their members - a clan of the world
		// before is not a clan to join (19.12: seven of them took the join requests of the new bots).
		final List<String> emptied = AiClanCore.dissolveEmpty(chars.keySet());
		if (!emptied.isEmpty())
		{
			out.add("Clans left without a character, dissolved: " + String.join(", ", emptied));
		}
		// ADR-0089 (owner quiz 20.12): the companion of the new world - level 1 on the square of Giran, her memory kept, waiting for a call.
		try
		{
			final AiBot companion = ensureCompanion();
			out.add(companion != null ? "Companion " + AiCompanion.NAME + ": born again (" + companion.describe() + "), waits on the square of Giran for a call; her memory is kept" : "Companion " + AiCompanion.NAME + " is not in the world - see the server log");
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBotManager: wipe - the companion " + AiCompanion.NAME + " could not be brought back", e);
			out.add("Companion " + AiCompanion.NAME + " could not be brought back: " + e.getMessage());
		}
		return out;
	}

	/** @return {@code true} if this player object is an online AI bot */
	/**
	 * R5-S, core hook H5 ({@code Player#sendPacket}): an NPC window sent to a client-less player. A bot reads it (AiAct): its text
	 * and buttons go to the model's state, {@code choose} presses a button.
	 */
	public void onHtml(Player player, org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage msg)
	{
		if (AiPowersBody.muted(player))
		{
			return; // ADR-0037: the window of a GM handler a power of hers runs - nobody reads it.
		}
		final AiBot bot = (player == null) ? null : getBot(player.getName());
		if ((bot != null) && (bot.getPlayer() == player))
		{
			AiAct.onHtml(bot, msg);
		}
	}

	/**
	 * Core 26.11b, core hook H12 (Quest.giveItems / giveItemRandomly): the quest item multiplier of this player on top of the server's
	 * QuestItemDropAmountMultiplier - x20 for a bot of the craft lab, 1 for everyone else.
	 */
	public static float questItemBonus(Player player)
	{
		return AiCraftLab.questItemBonus(player);
	}

	/**
	 * Core 04.12c (user quiz 05.12; colleague 04.12: the first H17 named this class, so after building dev and switching to main / stage -
	 * a module without the method - the core did not compile): core hook H17 is a socket - the field {@code AutoPlayTaskManager.AIBOTS_TARGET}
	 * (H17a) the autoplay calls when it is set (H17b). The module plugs {@link #autoPlayTarget} into it here, by reflection: a core without the
	 * hook (setup 09 not run yet) still runs - the bots then keep the core's choice.
	 * @return {@code true} if plugged in
	 */
	static boolean plugAutoPlayTarget()
	{
		try
		{
			final java.util.function.BiFunction<Player, Creature, Creature> target = AiBotManager::autoPlayTarget;
			org.l2jmobius.gameserver.taskmanagers.AutoPlayTaskManager.class.getField("AIBOTS_TARGET").set(null, target);
			LOGGER.info("AiBotManager: the autoplay target socket (core hook H17) is plugged in - a bot fights the monsters on it, its pet and its party first.");
			return true;
		}
		catch (NoSuchFieldException e)
		{
			LOGGER.warning("AiBotManager: the core has no hook H17 (AutoPlayTaskManager.AIBOTS_TARGET) - run setup 09; until then the autoplay of the bots takes the nearest monster.");
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBotManager: the autoplay target socket (core hook H17) could not be plugged in", e);
		}
		return false;
	}

	/** ADR-0114: the server's experience rate (AiPartyStats: hours of different rates are not compared). */
	static double xpRate()
	{
		return org.l2jmobius.gameserver.config.RatesConfig.RATE_XP;
	}

	/**
	 * T1 (owner 14.12): the adena rate of the server for the Luxury Shop auto prices (AiTraders) - the multiplier of item 57 in Rates.ini
	 * DropAmountMultiplierByItemId (core RatesConfig.RATE_DROP_AMOUNT_BY_ID, Map of Integer to Float); no record of 57 - the common
	 * DeathDropAmountMultiplier, as the core itself takes for adena then (NpcTemplate, the drop amount).
	 */
	private static double adenaRate()
	{
		final Map<Integer, Float> byId = org.l2jmobius.gameserver.config.RatesConfig.RATE_DROP_AMOUNT_BY_ID;
		final Float rate = byId == null ? null : byId.get(57);
		return rate == null ? org.l2jmobius.gameserver.config.RatesConfig.RATE_DEATH_DROP_AMOUNT_MULTIPLIER : rate.doubleValue();
	}

	/** F1 (owner 14.12): the core's level gap rule of drop and spoil (Rates.ini) for the targeted farm - AiFarm reads no core itself. */
	private static void farmLevelGap()
	{
		AiFarm.setLevelGap(org.l2jmobius.gameserver.config.RatesConfig.DROP_ITEM_MIN_LEVEL_DIFFERENCE, org.l2jmobius.gameserver.config.RatesConfig.DROP_ITEM_MAX_LEVEL_DIFFERENCE, org.l2jmobius.gameserver.config.RatesConfig.DROP_ITEM_MIN_LEVEL_GAP_CHANCE);
	}

	/**
	 * Core 10.12 (owner quiz 10.12: "the trade distance x2"): core hook H19 is a socket like H17 - the field
	 * {@code TradeRequest.AIBOTS_TRADE_RANGE} (H19a) that TradeRequest (H19b) and TradeDone (H19c) read when it is set. The module plugs
	 * {@link AiSocial#TRADE_RANGE} into it here, by reflection: a core without the hook (setup 09 not run yet) keeps its own 150.
	 * @return {@code true} if plugged in
	 */
	static boolean plugTradeRange()
	{
		try
		{
			final java.util.function.IntSupplier range = () -> AiSocial.TRADE_RANGE;
			Class.forName("org.l2jmobius.gameserver.network.clientpackets.TradeRequest").getField("AIBOTS_TRADE_RANGE").set(null, range);
			LOGGER.info("AiBotManager: the trade distance socket (core hook H19) is plugged in - a trade works within " + AiSocial.TRADE_RANGE + ".");
			return true;
		}
		catch (NoSuchFieldException e)
		{
			LOGGER.warning("AiBotManager: the core has no hook H19 (TradeRequest.AIBOTS_TRADE_RANGE) - run setup 09; until then a trade works within the core's 150.");
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBotManager: the trade distance socket (core hook H19) could not be plugged in - a trade works within the core's 150", e);
		}
		return false;
	}

	/**
	 * Core 12.12 (owner quiz 12.12; a client fell in FNCursedWeaponEffect::Init drawing the aura of a cursed sword): plugs
	 * {@link AiLife#cursedAuraLevel} into the socket of core hook H20 ({@code CursedWeaponsManager.AIBOTS_CURSED_AURA}) - CharInfo and
	 * UserInfo tell the clients the level it returns (0 - no aura). By reflection: a core without the hook leaves the core's level.
	 * @return {@code true} once the socket is plugged in
	 */
	static boolean plugCursedAura()
	{
		try
		{
			final java.util.function.IntUnaryOperator shown = AiLife::cursedAuraLevel;
			Class.forName("org.l2jmobius.gameserver.managers.CursedWeaponsManager").getField("AIBOTS_CURSED_AURA").set(null, shown);
			LOGGER.info("AiBotManager: the cursed weapon aura socket (core hook H20) is plugged in - life.ini CursedAura decides (false - no aura).");
			return true;
		}
		catch (NoSuchFieldException e)
		{
			LOGGER.warning("AiBotManager: the core has no hook H20 (CursedWeaponsManager.AIBOTS_CURSED_AURA) - run setup 09; until then the aura of a cursed sword is drawn as in the core (some clients crash on it).");
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBotManager: the cursed weapon aura socket (core hook H20) could not be plugged in - the aura is drawn as in the core", e);
		}
		return false;
	}

	/** Core 07.12: Shutdown._shutdownMode and its GM_SHUTDOWN / GM_RESTART values, read once ({@link #coreStopping}). */
	private static volatile java.lang.reflect.Field _shutdownMode;
	private static volatile int[] _stopModes;
	private static volatile boolean _shutdownLooked;

	/**
	 * Core 07.12 (review of 07.12): the core counts down to a shutdown or a restart (GM, scheduled, RestartOnDeadlock - Shutdown.run():
	 * the countdown, then disconnectAllCharacters, and only then System.exit and the JVM shutdown hooks). Reads the private
	 * {@code Shutdown._shutdownMode} by reflection; ABORT (a cancelled countdown) is {@code false} again. No such field - one warning,
	 * always {@code false}.
	 */
	static boolean coreStopping()
	{
		if (!_shutdownLooked)
		{
			synchronized (AiBotManager.class)
			{
				if (!_shutdownLooked)
				{
					try
					{
						final Class<?> c = org.l2jmobius.gameserver.Shutdown.class;
						final java.lang.reflect.Field gmShutdown = c.getDeclaredField("GM_SHUTDOWN");
						final java.lang.reflect.Field gmRestart = c.getDeclaredField("GM_RESTART");
						final java.lang.reflect.Field mode = c.getDeclaredField("_shutdownMode");
						gmShutdown.setAccessible(true);
						gmRestart.setAccessible(true);
						mode.setAccessible(true);
						_stopModes = new int[]
						{
							gmShutdown.getInt(null),
							gmRestart.getInt(null)
						};
						_shutdownMode = mode;
					}
					catch (Exception e)
					{
						LOGGER.warning("AiBotManager: cannot read Shutdown._shutdownMode / GM_SHUTDOWN / GM_RESTART (" + e + ") - a shutdown countdown is seen only by the JVM shutdown hook.");
					}
					_shutdownLooked = true;
				}
			}
		}
		final java.lang.reflect.Field mode = _shutdownMode;
		final int[] stop = _stopModes;
		if ((mode == null) || (stop == null))
		{
			return false;
		}
		try
		{
			final int now = mode.getInt(null);
			return (now == stop[0]) || (now == stop[1]);
		}
		catch (Exception e)
		{
			return false;
		}
	}

	/**
	 * Core 04.12b, through the socket of core hook H17 ({@link #plugAutoPlayTarget}; AutoPlayTaskManager, the autoplay's new target): a bot
	 * takes a monster that fights it, its pet or a party mate first (AiHunt.autoPlayTarget; user 04.12, quiz 04.12b); everyone else keeps the
	 * core's choice.
	 */
	public static Creature autoPlayTarget(Player player, Creature picked)
	{
		final AiBot bot = (player == null) ? null : getInstance().getBot(player.getName());
		if ((bot == null) || (bot.getPlayer() != player))
		{
			return picked;
		}
		try
		{
			return bot.getHunt().labAutoPlay(player, picked); // ADR-0143: autoPlayTarget, kept inside the room of a lab bot.
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBotManager: the autoplay target of " + player.getName() + " failed", e);
			return picked;
		}
	}

	public boolean isBot(Player player)
	{
		if (player == null)
		{
			return false;
		}
		final AiBot bot = _bots.get(player.getName().toLowerCase());
		return (bot != null) && (bot.getPlayer() == player);
	}
	
	/**
	 * Core hook from RequestJoinParty (marked AIBOTS-HOOK): a player invites a bot. The bot has no client to show the dialog,
	 * so it answers here. Stage 1: accepts invitations from players up to 10 levels apart, declines others.
	 * @return {@code true} if the invitation was handled here (the caller must stop)
	 */
	public boolean onPartyInvite(Player requestor, Player target)
	{
		if (!isBot(target))
		{
			return false;
		}
		final AiBot bot = _bots.get(target.getName().toLowerCase());
		if (AiQuestLab.is(target.getName()))
		{
			AiSocial.declinePartyInvite(requestor); // ADR-0059: a quest lab bot plays its quest alone - no party.
			return true;
		}
		if (AiDebugLog.on(target.getName()))
		{
			AiDebugLog.log(target.getName(), "PARTY", "party invite from " + requestor.getName() + " Lv" + requestor.getLevel() + " (my Lv " + target.getLevel() + ", in party " + target.isInParty() + ")");
		}
		ThreadPool.schedule(() ->
		{
			// Core 15.11 (15.11 02:53: Admin Lv 27 invited Kalus, Bladedancer 58, to get his dances - "level difference > 10"): a player
			// buying buffs from this bot is taken into a party at any level (chants, songs and dances need it); a bot already in a party
			// invites him into its own one instead (as its leader).
			// ADR-0089 (owner report and quiz 20.12: "Haldir took my invitation and was alone with me - I thought the squad was a party"):
			// a bot of a raid's squad joins no party of a live player - he is taken on a free seat of the raid (the squad's head invites him).
			if ((bot != null) && !isBot(requestor) && AiRaid.liveInvite(bot, requestor))
			{
				if (AiDebugLog.on(target.getName()))
				{
					AiDebugLog.log(target.getName(), "PARTY", "declined " + requestor.getName() + ": I am in a raid's squad - he is answered about a seat in the raid instead");
				}
				return;
			}
			// Companion (09.12, owner quiz): on service the owner's invitation is always taken (from another party too), anybody else's - refused.
			final int companion = AiCompanion.partyAnswer(bot, requestor);
			if (companion < 0)
			{
				AiSocial.declinePartyInvite(requestor);
				AiSocial.whisper(target, requestor, String.format(AiCompanion.SAY_SERVING_OTHER, AiCompanion.owner(bot)));
				return;
			}
			if ((companion > 0) && target.isInParty())
			{
				bot.leaveParty();
			}
			final boolean buffDeal = (companion == 0) && (bot != null) && bot.getBuffs().dealsWith(requestor.getName());
			if (buffDeal && target.isInParty())
			{
				AiSocial.declinePartyInvite(requestor);
				final String why = AiSocial.invite(target, requestor);
				AiSocial.whisper(target, requestor, why == null ? "я уже в пати - кинул" + bot.getPersona().g("", "а") + " тебе приглашение в свою" : "я в пати и не могу тебя позвать (" + why + ") - выйди из своей, кину сам");
				if (AiDebugLog.on(target.getName()))
				{
					AiDebugLog.log(target.getName(), "PARTY", "buff buyer " + requestor.getName() + " invited me while I am in a party - " + (why == null ? "invited him into mine" : "could not: " + why));
				}
				return;
			}
			if ((companion == 0) && AiSocial.hitBy(target, requestor))
			{
				// Core 26.11c (user quiz 26.11): he hit this bot lately - no party with him.
				if (AiDebugLog.on(target.getName()))
				{
					AiDebugLog.log(target.getName(), "PARTY", "declined " + requestor.getName() + ": he attacked me within " + (AiSocial.PARTY_GRUDGE_MS / 60_000) + " min");
				}
				AiSocial.declinePartyInvite(requestor);
				AiSocial.whisper(target, requestor, Rnd.get(2) == 0 ? "Ты меня только что бил — какая пати?" : "Сначала бьёшь, потом в пати зовёшь? Нет.");
				return;
			}
			if ((companion == 0) && !buffDeal && (bot != null) && AiChronicle.feud(target, requestor) && (Rnd.nextDouble() < AiChronicle.FEUD_REFUSAL))
			{
				// Core 03.12 (user quiz 03.12): elves and dark elves - a refusal for the race ~1 time in 6, the rest is in words.
				if (AiDebugLog.on(target.getName()))
				{
					AiDebugLog.log(target.getName(), "PARTY", "declined " + requestor.getName() + ": the old feud of the races (1 in 6)");
				}
				AiSocial.declinePartyInvite(requestor);
				AiSocial.whisper(target, requestor, AiChronicle.feudRefusal(target));
				return;
			}
			// Core 17.11 (user quiz: "not always, but most of the time"): raid / siege / event / own fight - no; else by character, ~85%.
			if ((companion == 0) && !buffDeal && !target.isInParty() && (bot != null) && (bot.getCombat().isGroupBusy() || (Rnd.nextDouble() > Math.min(0.95, 0.7 + (AiBuffs.socialOf(bot) * 0.3)))))
			{
				if (AiDebugLog.on(target.getName()))
				{
					AiDebugLog.log(target.getName(), "PARTY", "declined " + requestor.getName() + ": " + (bot.getCombat().isGroupBusy() ? "busy (raid / siege / event / fight)" : "not now (character roll)"));
				}
				AiSocial.declinePartyInvite(requestor);
				AiSocial.whisper(target, requestor, bot.getCombat().isGroupBusy() ? "Не сейчас - я в бою, который нельзя бросить. Позови чуть позже." : Rnd.get(2) == 0 ? "Прости, сейчас у меня своя тропа. Позови в другой раз." : "Не в этот час, друг. Позже - охотно.");
				return;
			}
			if ((companion == 0) && !buffDeal && (Math.abs(requestor.getLevel() - target.getLevel()) > 10))
			{
				if (AiDebugLog.on(target.getName()))
				{
					AiDebugLog.log(target.getName(), "PARTY", "declined " + requestor.getName() + ": level difference > 10");
				}
				AiSocial.declinePartyInvite(requestor);
				AiSocial.whisper(target, requestor, Rnd.get(2) == 0 ? "Наши пути слишком разные по силе - вместе нам не будет толку." : "Прости, друг, мы с тобой на разных ступенях силы.");
				return;
			}
			// User 25.12 ("a party - for an hour of farm"): a bot's invitation waits for the consumables; a live player's is taken, he is told (below).
			final String later = (companion == 0) && !buffDeal && (bot != null) && isBot(requestor) ? bot.getGroup().partyLater(target, System.currentTimeMillis()) : null;
			if (later != null)
			{
				if (AiDebugLog.on(target.getName()))
				{
					AiDebugLog.log(target.getName(), "PARTY", "declined " + requestor.getName() + ": " + later);
				}
				AiSocial.declinePartyInvite(requestor);
				return;
			}
			final String error = AiSocial.acceptPartyInvite(target, requestor);
			if (AiDebugLog.on(target.getName()))
			{
				AiDebugLog.log(target.getName(), "PARTY", error == null ? "joined the party of " + requestor.getName() : "could not join " + requestor.getName() + ": " + error);
			}
			if (error != null)
			{
				requestor.sendMessage(error);
			}
			else if (bot != null)
			{
				LOGGER.info("AiBotManager: " + target.getName() + " joined the party of " + requestor.getName() + ".");
				final String grumble = target.isInParty() ? AiChronicle.feudInParty(target, target.getParty().getMembers()) : null;
				if (grumble != null)
				{
					AiSocial.say(target, ChatType.PARTY, grumble);
				}
				if (!isBot(requestor) && !AiCompanion.serving(bot))
				{
					// ADR-0089 (owner quiz 20.12): the assist of a live leader is a mode he switches by a word - the bot says which.
					AiSocial.say(target, ChatType.PARTY, "Я с тобой. По твоей цели бью только по слову: «ассист» или «бей» — начну, «стоп» — перестану.");
					final String stock = buffDeal ? null : bot.getGroup().stockWarning(target);
					if (stock != null)
					{
						AiSocial.say(target, ChatType.PARTY, stock); // User 25.12.
					}
				}
				askPartyForHelp(bot, requestor);
			}
		}, 1500 + Rnd.get(2500)); // A human needs a moment to click "accept".
		return true;
	}

	/**
	 * R4-fix U7: an invitation does not end the bot's quest - it asks the party in its own words whether they help with it. The
	 * answer goes through the model like any line (plan quest_together / hunt_together / leave_party).
	 */
	private void askPartyForHelp(AiBot bot, Player requestor)
	{
		final String request = bot.getQuest().partyRequest();
		final Player bp = bot.getPlayer();
		if ((request == null) || (bp == null) || !bp.isInParty())
		{
			return;
		}
		bot.getQuest().askedParty(requestor.getName());
		final Conversation room = room("party:" + bp.getParty().getLeaderObjectId());
		room.join(bp.getName());
		room.focus(List.of(bp.getName()));
		if (AiDebugLog.on(bp.getName()))
		{
			AiDebugLog.log(bp.getName(), "PARTY", "asks " + requestor.getName() + " to help with " + request);
		}
		final String outcome = "ты вступил в группу к " + requestor.getName() + ". У тебя незаконченное дело: " + request + ". Спроси его в чате группы, поможет ли он тебе с этим заданием (скажи, что надо сделать)";
		_llm.requestReport(bot, AiLlm.persona(bot, requestor.getName()), bot.stateForPrompt(), requestor.getName(), "чат группы", room.lines(), outcome, "У меня незаконченное дело: " + request + ". Поможешь?", say -> deliver(bot, say, ChatType.PARTY, room, null, requestor, 0));
	}

	/** R4-fix2: is a real (non-bot) player online - the bots ask for help only when someone can hear it. */
	public boolean realPlayerOnline()
	{
		for (Player p : World.getPlayers())
		{
			if (p.isOnline() && !isBot(p))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * R4-fix2: the bot asks real players for help in the shout chat (AiBot.helpTick): the model words the need in character
	 * («кто проводит до Галлинта? сам не нахожу вход»). Answers come back as ordinary lines (the bot is named or offered help).
	 */
	void askForHelp(AiBot bot, String need)
	{
		final Player bp = bot.getPlayer();
		if ((bp == null) || !bot.isSpawned())
		{
			return;
		}
		final Conversation room = room("shout:" + bp.getName());
		room.join(bp.getName());
		// R4-fix3: the facts are said by code, word for word; the model only gives a short opener in character (30.10: the model's
		// own shouts were song lyrics, the instruction itself, or "у меня 100" for a bot holding 2783).
		final String facts = helpShoutText(need);
		final String outcome = "Сейчас ты крикнешь всем, что тебе нужна помощь (сам текст просьбы игра добавит после твоих слов). Скажи ТОЛЬКО короткое обращение к игрокам в своём характере, 2-6 слов, без подробностей, например «Эй, народ, выручайте!»";
		_llm.requestReport(bot, AiLlm.persona(bot, "все"), bot.stateForPrompt(), "все", "крик на весь сервер", room.lines(), outcome, outcome, opener ->
		{
			final String hello = helpOpener(opener, outcome);
			final String say = hello.isEmpty() ? facts : hello + " " + facts;
			if (AiDebugLog.on(bp.getName()))
			{
				AiDebugLog.log(bp.getName(), "CHAT", "help request (" + need + ") -> opener \"" + opener + "\" -> shouts \"" + say + "\"");
			}
			deliver(bot, say, ChatType.SHOUT, room, null, null, 0);
		});
	}

	/**
	 * R4-fix3: the bot an unnamed line near it is meant for: one that stays / follows / assists for this player, else one he
	 * talked to (any channel) within {@value #BOUND_MS} ms; the nearest of them, or {@code null}.
	 */
	private AiBot boundBot(List<AiBot> listeners, Player sender)
	{
		AiBot best = null;
		double bestD = Double.MAX_VALUE;
		boolean bestMode = false;
		final long now = System.currentTimeMillis();
		for (AiBot bot : listeners)
		{
			final Player bp = bot.getPlayer();
			if (bp == null)
			{
				continue;
			}
			final boolean mode = sender.getName().equalsIgnoreCase(String.valueOf(bot.getGoals().getModePlayer()));
			final Object[] talk = _lastTalk.get(bp.getName().toLowerCase());
			final boolean talked = (talk != null) && sender.getName().toLowerCase().equals(talk[0]) && ((now - (Long) talk[1]) < BOUND_MS);
			if (!mode && !talked)
			{
				continue;
			}
			final double d = bp.calculateDistance3D(sender);
			if ((best == null) || (mode && !bestMode) || ((mode == bestMode) && (d < bestD)))
			{
				best = bot;
				bestD = d;
				bestMode = mode;
			}
		}
		return best;
	}

	/** R4-fix3: the need as a shout: "Помогите: квест «X» брошен: ... - кто поможет?" (first letter up, one ending). */
	private static String helpShoutText(String need)
	{
		final String n = need.trim();
		final String body = n.isEmpty() ? n : Character.toUpperCase(n.charAt(0)) + n.substring(1);
		return body + (body.endsWith(".") ? "" : ".") + " Кто поможет?";
	}

	/** R4-fix3: the model's opener, cut to one short phrase; nothing if it echoed the instruction or wrote a speech. */
	private static String helpOpener(String opener, String instruction)
	{
		if ((opener == null) || opener.isBlank() || opener.equals(instruction))
		{
			return "";
		}
		String o = opener.trim();
		final String low = o.toLowerCase();
		if (low.contains("кому:") || low.contains("о чём сказать") || low.contains("помощь живых") || low.contains("текст просьбы") || low.contains("игра добавит"))
		{
			return "";
		}
		final int end = o.replaceAll("[!?.…]", ".").indexOf('.');
		if ((end > 0) && (end < (o.length() - 1)))
		{
			o = o.substring(0, end + 1);
		}
		if ((o.length() > 60) || (o.split("\\s+").length > 8))
		{
			return "";
		}
		return o;
	}

	/** R4-fix2: bots that need help, the most in need first (a quest given up, deaths, no potions...), at most {@code limit}. */
	private List<AiBot> needyBots(java.util.Collection<AiBot> among, int limit)
	{
		final List<AiBot> needy = new ArrayList<>();
		for (AiBot bot : among)
		{
			final Player bp = bot.getPlayer();
			if ((bp != null) && bot.isSpawned() && !bp.isDead() && !bot.needs().isEmpty())
			{
				needy.add(bot);
			}
		}
		needy.sort((a, b) -> Integer.compare(b.needs().size(), a.needs().size()));
		return needy.size() > limit ? needy.subList(0, limit) : needy;
	}

	/**
	 * Phase 2b, core hook H6 from RequestDuelStart (marked AIBOTS-HOOK H6, after the core's checks: both can duel, within 250):
	 * a player challenges a bot to a 1-vs-1 duel. The bot has no client to answer the window - it answers by character (AiPvp).
	 * @return {@code true} if the request was handled here (the caller must stop)
	 */
	public boolean onDuelRequest(Player requester, Player target)
	{
		if (!isBot(target) || isBot(requester))
		{
			return false;
		}
		final AiBot bot = _bots.get(target.getName().toLowerCase());
		if (bot == null)
		{
			return false;
		}
		if (AiQuestLab.is(target.getName()))
		{
			AiSocial.declineDuel(requester, target); // ADR-0059: a quest lab bot takes no duel.
			return true;
		}
		bot.getPvp().onDuelRequest(requester);
		return true;
	}

	/**
	 * Core hook H4 from TradeRequest (marked AIBOTS-HOOK): a player asks a bot to trade. The bot accepts and takes gifts
	 * (R4-fix U6: money for a teleport) - it confirms when the player confirmed and it gives nothing itself - then thanks him.
	 * @return {@code true} if the request was handled here (the caller must stop)
	 */
	public boolean onTradeRequest(Player requester, Player target)
	{
		if (!isBot(target) || isBot(requester))
		{
			return false;
		}
		final AiBot bot = _bots.get(target.getName().toLowerCase());
		if (AiDebugLog.on(target.getName()))
		{
			AiDebugLog.log(target.getName(), "TRADE", "trade request from " + requester.getName());
		}
		if ((bot != null) && AiCrystal.onTradeRequest(bot, requester))
		{
			return true; // ADR-0101: a crystal order - the player's pieces in, or the crystals back.
		}
		if ((bot != null) && bot.getShots().onTradeRequest(requester))
		{
			return true; // Core 15.11: the player buys shots - the bot puts them in the window.
		}
		if ((bot != null) && bot.getBazaar().onTradeRequest(requester))
		{
			return true; // Core 15.11e: a lot agreed in whispers, «2) trade» - the bot puts the goods in the window.
		}
		AiSocial.acceptGiftTrade(target, requester, gift ->
		{
			if (AiDebugLog.on(target.getName()))
			{
				AiDebugLog.log(target.getName(), "TRADE", "trade with " + requester.getName() + " ended" + (gift.isEmpty() ? " without a gift" : ": got " + gift));
			}
			if ((bot == null) || gift.isEmpty())
			{
				return;
			}
			if (bot.getGroup().onPaid(requester, gift))
			{
				bot.event("party", requester.getName() + " заплатил трейдом за час в группе: " + gift);
				return; // Core 17.11: the hour in a live player's party without exp, paid.
			}
			if (bot.getBuffs().onPaid(requester, gift))
			{
				bot.event("buffs", requester.getName() + " заплатил трейдом: " + gift);
				return; // Phase 2: payment for a buff deal - the deal goes on (casts), no thanks for a "gift".
			}
			bot.event("gift", requester.getName() + " подарил мне " + gift);
			bot.getPersona().adjust(requester.getName(), 8, 5, "подарил " + gift);
			if (AiCompanion.serving(bot))
			{
				bot.equipBestNow(); // Companion (09.12, owner quiz): on service she puts on what she was given, no shopping trip.
			}
			else
			{
				bot.getGoals().giftReceived(); // R4-fix2: spend it soon (potions, shots, gear, the teleport for the quest).
			}
			bot.getQuest().helpReceived();
			final Conversation room = room("pm:" + target.getName() + "|" + requester.getName());
			report(bot, requester.getName(), ChatType.WHISPER, "личка", room, requester, requester.getName() + " дал тебе трейдом: " + gift + " (подарок). Поблагодари его", "Спасибо за подарок: " + gift + ".", false);
		});
		return true;
	}
	
	/**
	 * Chat from real players. Conversation rules (like people standing together):
	 * <ul>
	 * <li>Private message to a bot - it always answers in private.</li>
	 * <li>General/party chat - bots named in the line answer and join the conversation; while the player keeps talking
	 * (within {@value #CONVERSATION_TIMEOUT_MS} ms, in hearing range) the joined bots get the following lines too and the LLM decides
	 * from context whether a line is meant for them (field "addressed"). Other bots stay silent until named.</li>
	 * <li>Shout/trade - only bots named in the line answer.</li>
	 * <li>If a bot's own line names another bot nearby, that bot may answer it (bot-to-bot talk), up to {@value #MAX_BOT_CHAIN} hops.</li>
	 * </ul>
	 */
	private void onPlayerChat(OnPlayerChat event)
	{
		heard(event.getPlayer(), event.getChatType(), event.getTarget(), event.getText());
	}

	/**
	 * A line of a live player in the chat (the listener above; ADR-0037: a line recognized by voice comes here the same way).
	 * @param target the receiver of a whisper, else {@code null}
	 */
	void heard(Player sender, ChatType type, Player target, String text)
	{
		if ((sender == null) || (text == null) || text.isBlank() || isBot(sender))
		{
			return;
		}
		if (AiDebugLog.on())
		{
			AiDebugLog.log("-", "CHAT", "IN " + type + " " + sender.getName() + (target != null ? " -> " + target.getName() : "") + " at " + AiBot.pos(sender) + ": " + text);
		}
		if (AiDungeonLabApi.heard(sender.isGM(), sender.getName(), text, sender.getX(), sender.getY(), sender.getZ(), () -> AiDungeonLab.mark(sender, AiDungeonLabApi.cut(text.trim().substring(1).trim()))))
		{
			return; // ADR-0143: "-text" - the GM's word to Claude, "=text" - his mark in the dungeon lab's timeline; the bots do not hear it.
		}
		AiVoice.whispered(sender.getName(), ((type == ChatType.WHISPER) && isBot(target) && !AiCompanion.relayed(target.getName(), text)) ? target.getName() : null); // ADR-0039: whom he whispered last (a voice "+" without a name goes there); not a power's relayed order.
		AiBanter.heard(sender.getName()); // ADR-0038: any line of the owner drops a running banter and restarts the silence.
		if (AiPuppet.onChat(sender, type, target, text))
		{
			return; // ADR-0037: the line was for a revived NPC (first: with an NPC targeted the service phrase is his, not the companion's).
		}
		if (AiAssist.heard(sender, type, target, text))
		{
			return; // ADR-0089 (owner quiz 20.12): «ассист», «по цели», «бей» / «не бей», «стоп» - the assist mode of his party's bots and companions (code, by the line as said).
		}
		if (AiModels.heard(sender, type, target, text))
		{
			return; // ADR-0092 (owner quiz 21.12): the full control of a bot with the cloud model, its end, back to the local model (code, by the line as said).
		}
		if (AiCompanion.onChat(sender, type, target, text))
		{
			return; // Companion (09.12, owner quiz): "Valar Morghulis" takes her into service, "Live long and prosper" sets her free.
		}
		if (((type != ChatType.WHISPER) || ((target != null) && AiCompanion.companionsOf(sender.getName()).stream().anyMatch(target.getName()::equalsIgnoreCase))) && AiBanter.request(sender, text))
		{
			return; // ADR-0038: "поговорите между собой" - after the code phrases and the puppets' lines; a whisper only to his own companion.
		}
		if (AiLoot.onWord(sender, type, text))
		{
			return; // ADR-0129 (user quiz 25.12): the living leader's yes / no to "let us share the loot at random".
		}
		if (AiSocial.lootRequest(sender, text))
		{
			return; // Core 17.11d (user quiz): "loot by turn" to the bot heading his party - the band's loot changed, it answered.
		}
		if (AiLimits.onChat(sender, type, target, text))
		{
			return; // Core 26.11c (user quiz 26.11): a Destroyer asks to be drained under the limits (or says "стоп").
		}
		switch (type)
		{
			case WHISPER:
			{
				if (isBot(target) && AiClanRecruit.onWord(_bots.get(target.getName().toLowerCase()), sender, text))
				{
					break; // Core 18.11c: "согласен" to a recruiter's offer. ADR-0055: to any bot of that clan, and he is in at once.
				}
				if (isBot(target) && AiClanTrial.onWord(_bots.get(target.getName().toLowerCase()), sender, text, true))
				{
					break; // Core 10.12 (owner quiz 10.12): the clan trial - "испытание клана", "готов", "прими в клан" to a leader / officer (code, not the model; after the recruiter's offer).
				}
				if (isBot(target) && AiRaid.onWhisper(_bots.get(target.getName().toLowerCase()), sender, text))
				{
					break; // Core 18.11d: "иду" of a live player asked to a clan raid.
				}
				if (isBot(target) && AiRaid.liveAsk(List.of(_bots.get(target.getName().toLowerCase())), List.of(), sender, text))
				{
					break; // ADR-0089 (owner quiz 20.12): «можно с вами», «дайте пати» to a bot of a raid's squad - a seat in the raid (code).
				}
				if (isBot(target) && AiCrystal.onWord(_bots.get(target.getName().toLowerCase()), sender, text))
				{
					break; // ADR-0101 (owner quiz 23.12): «разбей на кристаллы» to a crystallizer bot - the order in two trades (code).
				}
				if (isBot(target))
				{
					final Conversation room = room("pm:" + target.getName() + "|" + sender.getName());
					room.add(sender.getName(), text);
					ask(_bots.get(target.getName().toLowerCase()), sender.getName(), true, ChatType.WHISPER, "личка", room, text, true, 0, sender);
				}
				break;
			}
			case CLAN:
			case ALLIANCE:
			{
				AiClanTalk.onPlayerChat(sender, text, type == ChatType.ALLIANCE); // Core 18.11c: votes, commands, the clan answers.
				break;
			}
			case GENERAL:
			case PARTY:
			{
				final boolean party = type == ChatType.PARTY;
				if (party && !sender.isInParty())
				{
					break;
				}
				final Conversation room = room(party ? "party:" + sender.getParty().getLeaderObjectId() : "near:" + sender.getName());
				room.add(sender.getName(), text);
				final List<AiBot> listeners = new ArrayList<>();
				for (AiBot bot : _bots.values())
				{
					final Player bp = bot.getPlayer();
					if ((bp == null) || !bot.isSpawned() || bp.isDead())
					{
						continue;
					}
					if (party ? (bp.getParty() == sender.getParty()) : (bp.calculateDistance3D(sender) <= HEAR_RANGE))
					{
						listeners.add(bot);
					}
				}
				final String lower = text.toLowerCase();
				// ADR-0089 (owner report 20.12: «Берира, привет» and "Haldr можно с вами" for Haldir went to nobody): a name is heard by its
				// sound and with one wrong letter too (AiNameMatch); a line without a name is for the bot he holds in target (quiz 20.12).
				final List<AiBot> byName = AiNameMatch.named(text, listeners, AiBot::getName, true);
				final AiBot aimed = byName.isEmpty() && (sender.getTarget() instanceof Player) ? listeners.stream().filter(b -> b.getPlayer() == sender.getTarget()).findFirst().orElse(null) : null;
				final List<AiBot> named = aimed != null ? List.of(aimed) : byName;
				if (AiDebugLog.on())
				{
					AiDebugLog.log("-", "CHAT", "  heard by " + listeners.stream().map(AiBot::getName).toList() + (party ? " (party)" : " (within " + HEAR_RANGE + ")") + ", named " + named.stream().map(AiBot::getName).toList() + (aimed != null ? " (no name in the line - the bot in his target)" : "") + ", conversation participants " + listeners.stream().filter(b -> room.isParticipant(b.getName())).map(AiBot::getName).toList() + (named.isEmpty() && listeners.stream().noneMatch(b -> room.isParticipant(b.getName())) ? " -> NOBODY ANSWERS (no bot named, none in the conversation)" : ""));
				}
				if (!party && AiClanRecruit.onWord(null, sender, text))
				{
					break; // ADR-0055 (owner quiz 12.12): "согласен" said aloud next to the recruiter counts too.
				}
				if (!party && AiClanTrial.onNear(sender, text, named))
				{
					break; // Core 10.12 (owner quiz 10.12): the answer to the leader's "Готов?" nearby, or a trial / join request to a named leader / officer.
				}
				if (!party && AiRaid.liveAsk(named, listeners, sender, text))
				{
					break; // ADR-0089 (owner report 20.12: "Можно с вами на РБ? Дайте пати" - nobody answered): a seat in the raid of the squad he stands at (code).
				}
				if (!party && AiCrystal.onNear(sender, text, named))
				{
					break; // ADR-0101 (owner quiz 23.12): «разбей на кристаллы» aloud to the one crystallizer bot he named.
				}
				if (!party)
				{
					// R4-fix2: a bot named from afar does not hear the general chat - it answers in private, as if told (30.10:
					// "Oleok tebe nado pomosch?" from 1500+ away went unanswered).
					for (AiBot bot : _bots.values())
					{
						final Player bp = bot.getPlayer();
						// ADR-0089: from afar - the exact name, or (nobody near is named) the name by its sound; never by a wrong letter.
						if ((bp != null) && bot.isSpawned() && !bp.isDead() && !listeners.contains(bot) && (mentions(lower, bot.getName()) || (named.isEmpty() && AiNameMatch.mentions(text, bot.getName(), false))))
						{
							final Conversation pm = room("pm:" + bp.getName() + "|" + sender.getName());
							pm.add(sender.getName(), text);
							if (AiDebugLog.on(bp.getName()))
							{
								AiDebugLog.log(bp.getName(), "CHAT", "named by " + sender.getName() + " from " + (int) bp.calculateDistance3D(sender) + " away (beyond hearing) - answers in private");
							}
							ask(bot, sender.getName(), true, ChatType.WHISPER, "личка", pm, text, true, 0, sender);
						}
					}
				}
				final boolean nobodyInFocus = !party && named.isEmpty() && listeners.stream().noneMatch(b -> room.isParticipant(b.getName()) && room.isInFocus(b.getName()));
				final int[] nearBuffAsk = nobodyInFocus ? AiBuffs.buffRequest(text) : null;
				if (nobodyInFocus && (AiShots.request(text, sender) != null))
				{
					// Core 15.11: "куплю соски" aloud - the bots with shots to spare whisper a price.
					final List<String> offered = AiShots.answerMarket(sender, text);
					if (AiDebugLog.on())
					{
						AiDebugLog.log("-", "SHOTS", "  shots request in GENERAL from " + sender.getName() + ": " + (offered.isEmpty() ? "NO bot has spare shots" : "offers from " + offered));
					}
				}
				else if (nearBuffAsk != null)
				{
					// Core 08.11: "куплю бафы" said aloud to nobody in particular - the bots that can sell answer in private.
					final List<String> offered = AiBuffs.answerMarket(sender, nearBuffAsk[0] == 1, text);
					if (AiDebugLog.on())
					{
						AiDebugLog.log("-", "BUFFS", "  buff " + (nearBuffAsk[0] == 1 ? "request" : "offer") + " in GENERAL from " + sender.getName() + ": " + (offered.isEmpty() ? "NO bot can come now" : "offers from " + offered));
					}
				}
				else if (named.isEmpty() && HELP_OFFER.matcher(text).find() && listeners.stream().noneMatch(b -> room.isParticipant(b.getName()) && room.isInFocus(b.getName())))
				{
					// R4-fix2: "кому нужна помощь?" to everyone around - the bots that need help answer what exactly they need.
					final List<AiBot> needy = needyBots(listeners, HELP_OFFER_BOTS);
					if (AiDebugLog.on())
					{
						AiDebugLog.log("-", "CHAT", "  help offer heard by " + listeners.size() + " bot(s), needing help: " + needy.stream().map(AiBot::getName).toList());
					}
					room.focus(needy.stream().map(AiBot::getName).toList());
					for (AiBot bot : needy)
					{
						room.join(bot.getName());
						ask(bot, sender.getName(), true, type, party ? "чат группы" : "общий чат", room, text, true, 0, sender);
					}
				}
				else if (!named.isEmpty())
				{
					room.focus(named.stream().map(AiBot::getName).toList());
					for (AiBot bot : named)
					{
						room.join(bot.getName());
						ask(bot, sender.getName(), true, type, party ? "чат группы" : "общий чат", room, text, true, 0, sender);
					}
				}
				else
				{
					// A line without a name goes to the bots the player spoke to last (if recently), not to everyone in the talk.
					boolean answered = false;
					for (AiBot bot : listeners)
					{
						if (room.isParticipant(bot.getName()) && room.isInFocus(bot.getName()))
						{
							answered = true;
							ask(bot, sender.getName(), true, type, party ? "чат группы" : "общий чат", room, text, false, 0, sender);
						}
					}
					final AiBot bound = answered ? null : boundBot(listeners, sender);
					if (bound != null)
					{
						// R4-fix3: nobody in this talk, but a bot near him stays / follows for him or he talked to it lately (in
						// private too) - the line is for that bot (30.10: "ne za chto idi" to Zarard after a private talk: nobody answered).
						if (AiDebugLog.on(bound.getName()))
						{
							AiDebugLog.log(bound.getName(), "CHAT", "unnamed line from " + sender.getName() + " taken as addressed to me (I " + (sender.getName().equalsIgnoreCase(String.valueOf(bound.getGoals().getModePlayer())) ? bound.getGoals().getMode() + " for him" : "talked with him lately") + ")");
						}
						room.focus(List.of(bound.getName()));
						room.join(bound.getName());
						ask(bound, sender.getName(), true, type, party ? "чат группы" : "общий чат", room, text, true, 0, sender);
					}
				}
				break;
			}
			case SHOUT:
			case TRADE:
			{
				final Conversation room = room("near:" + sender.getName());
				room.add(sender.getName(), text);
				boolean anyNamed = false;
				for (AiBot bot : _bots.values())
				{
					if (bot.isSpawned() && AiNameMatch.mentions(text, bot.getName(), false)) // ADR-0089: the name by its sound too («Берира»).
					{
						anyNamed = true;
						room.join(bot.getName());
						ask(bot, sender.getName(), true, type, type == ChatType.SHOUT ? "крик на весь сервер" : "торговый чат", room, text, true, 0, sender);
					}
				}
				if (!anyNamed && (AiShots.request(text, sender) != null))
				{
					// Core 15.11: "WTB SS C" in the shout / trade chat - the bots with shots to spare whisper a price.
					final List<String> offered = AiShots.answerMarket(sender, text);
					if (AiDebugLog.on())
					{
						AiDebugLog.log("-", "SHOTS", "  shots request in " + type + " from " + sender.getName() + ": " + (offered.isEmpty() ? "NO bot has spare shots" : "offers from " + offered));
					}
					break;
				}
				final int[] buffAsk = anyNamed ? null : AiBuffs.buffRequest(text);
				if (buffAsk != null)
				{
					// Core 08.11 (08.11 00:37: "Kuplyu bafy na voina" in the shout chat - no bot heard it): the bots that can come answer
					// in private with their list and price, like players do.
					final List<String> offered = AiBuffs.answerMarket(sender, buffAsk[0] == 1, text);
					if (AiDebugLog.on())
					{
						AiDebugLog.log("-", "BUFFS", "  buff " + (buffAsk[0] == 1 ? "request" : "offer") + " in " + type + " from " + sender.getName() + (buffAsk[1] > 0 ? " (price " + buffAsk[1] + ")" : "") + ": " + (offered.isEmpty() ? "NO bot can come now" : "offers from " + offered));
					}
					break;
				}
				if (!anyNamed && (type == ChatType.SHOUT) && HELP_OFFER.matcher(text).find())
				{
					// R4-fix2: "Komu-to nado pomoch?" in the shout chat (30.10: nobody answered) - the bots most in need answer.
					final List<AiBot> needy = needyBots(_bots.values(), HELP_OFFER_BOTS);
					if (AiDebugLog.on())
					{
						AiDebugLog.log("-", "CHAT", "  help offer in shout, needing help: " + needy.stream().map(AiBot::getName).toList());
					}
					for (AiBot bot : needy)
					{
						room.join(bot.getName());
						ask(bot, sender.getName(), true, type, "крик на весь сервер", room, text, true, 0, sender);
					}
				}
				break;
			}
			default:
			{
				break;
			}
		}
	}

	/** Companion (09.12, owner quiz): on service she takes orders and plans only from her owner (words she may answer anybody). */
	private static boolean obeyed(AiBot bot, String speaker, String what)
	{
		if (AiCompanion.obeys(bot, speaker))
		{
			return true;
		}
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "COMPANION", "not obeyed: " + what + " from " + speaker + " (owner " + AiCompanion.owner(bot) + ")");
		}
		return false;
	}

	/**
	 * Asks the LLM for one bot and performs the result: chat line (after a "typing" delay), commanded plan,
	 * and bot-to-bot follow-ups when the line names another bot nearby.
	 */
	private void ask(AiBot bot, String speaker, boolean speakerIsPlayer, ChatType channel, String channelName, Conversation room, String text, boolean mentioned, int chain, Player privateTo)
	{
		ask(bot, speaker, speakerIsPlayer, channel, channelName, room, text, mentioned, chain, privateTo, false);
	}

	/** R4-fix2: a request for a player's lines starts unless one runs for this bot; then the line waits ({@link #_pending}). */
	private boolean begin(AiBot bot, String speaker, ChatType channel, String channelName, Conversation room, String text, boolean mentioned, Player privateTo)
	{
		final String key = bot.getName().toLowerCase();
		synchronized (_pending)
		{
			final Pending running = _pending.get(key);
			if ((running != null) && ((System.currentTimeMillis() - running.started) < PENDING_MAX_MS))
			{
				running.lines.add(text);
				running.speaker = speaker;
				running.channel = channel;
				running.channelName = channelName;
				running.room = room;
				running.mentioned |= mentioned;
				running.privateTo = privateTo;
				if (AiDebugLog.on(bot.getName()))
				{
					AiDebugLog.log(bot.getName(), "CHAT", "line WAITS for the answer being written (" + running.lines.size() + " waiting): " + text);
				}
				return false;
			}
			_pending.put(key, new Pending());
			return true;
		}
	}

	/** R4-fix2: the answer is out (or there is none) - the lines that came meanwhile get one request now, with a fresh transcript. */
	private void release(AiBot bot)
	{
		final Pending done;
		synchronized (_pending)
		{
			done = _pending.remove(bot.getName().toLowerCase());
		}
		if ((done == null) || done.lines.isEmpty())
		{
			return;
		}
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "CHAT", "answers the " + done.lines.size() + " line(s) that came meanwhile in one go");
		}
		ThreadPool.schedule(() -> ask(bot, done.speaker, true, done.channel, done.channelName, done.room, String.join(" / ", done.lines), done.mentioned, 0, done.privateTo, true), 300);
	}

	private void ask(AiBot bot, String speaker, boolean speakerIsPlayer, ChatType channel, String channelName, Conversation room, String text, boolean mentioned, int chain, Player privateTo, boolean followUp)
	{
		if ((bot == null) || !bot.isSpawned())
		{
			return;
		}
		if (AiDungeonLab.is(bot.getName()))
		{
			// ADR-0143: a dungeon lab bot does not talk by the model - a live player's line to it (a whisper, its name) is his word to Claude.
			if (speakerIsPlayer && (mentioned || (channel == ChatType.WHISPER)))
			{
				AiDungeonLabLog.add("OWNER", speaker, "(to " + bot.getName() + ") " + AiDungeonLabApi.cut(text));
			}
			return;
		}
		final Player bp = bot.getPlayer();
		final List<String> recent = room.lines();
		final String persona = AiLlm.persona(bot, speaker, text + " " + String.join(" ", recent.subList(Math.max(0, recent.size() - 4), recent.size())));
		if (!followUp)
		{
			bot.getPersona().talk(speaker, !speakerIsPlayer, speaker, text);
		}
		final List<String> transcript = room.lines();
		final long asked = System.currentTimeMillis();
		if (AiDebugLog.on(bp.getName()))
		{
			AiDebugLog.log(bp.getName(), "CHAT", "asks LLM: " + channelName + ", from " + speaker + (speakerIsPlayer ? "" : " (bot)") + ", mentioned " + mentioned + ", chain " + chain + ", transcript " + transcript.size() + " line(s): " + text);
		}
		final Player requester = speakerIsPlayer ? World.getPlayer(speaker) : null;
		if (speakerIsPlayer)
		{
			_lastTalk.put(bp.getName().toLowerCase(), new Object[]
			{
				speaker.toLowerCase(),
				System.currentTimeMillis()
			});
			bot.getGoals().heard(speaker); // R4-fix3: a STAY / SIT for him lasts on.
		}
		if (speakerIsPlayer && !followUp && (requester != null) && (mentioned || (room.focusCount() <= 1)) && NEW_SKILL.matcher(text).find())
		{
			// Core 06.11b: "Новый навык: собрать пачку - ..." in chat - the same as the GM panel's "New AI skill" (the model writes it).
			AiPanel.composeFromChat(requester, bot, text);
			return;
		}
		if (speakerIsPlayer && !followUp && (requester != null) && (mentioned || (room.focusCount() <= 1)) && AiCompanion.onOrder(bot, requester, text))
		{
			return; // Companion (09.12, owner quiz): "свободна" / "бафнись" to her on service - answered by code (no model, no buff deal).
		}
		// ADR-0094 (owner 21.12: "it is as if she works by a script only"): the cloud model hears every line of a live player itself; the code before it
		// keeps the exact short orders ("стой"), the answers to an open deal and the code phrases, it guesses nothing out of a word.
		final boolean mind = speakerIsPlayer && AiHands.can(bot);
		if (mind)
		{
			AiTutorDrive.heard(bot.getName(), text);
		}
		final java.util.function.Consumer<String> interim = line -> deliver(bot, line, channel, room, privateTo, requester, 0);
		// Core 08.11: a line about buffs ("куплю бафы", "почём баф?", "дам 10000 за Might и Shield", "ок" to the bot's price) is a deal
		// step now, answered by code with the list and the price - the model never chose sell_buffs (08.11, AnnaFrey and Aran).
		if (speakerIsPlayer && !followUp && (requester != null) && bot.getBuffs().consentAnswer(speaker, text))
		{
			return; // Core 15.11: «да / нет» to "Berserker Spirit too?" - the sale goes on (no model).
		}
		if (speakerIsPlayer && !followUp && (requester != null) && bot.getBuffs().debtLine(requester, text))
		{
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "BUFFS", "player DEBT line from " + speaker + ": \"" + text + "\" (no model)");
			}
			return; // Core 16.11e: «1) верну деньги 2) набафаю» - his answer about the bot's debt to him (no model).
		}
		if (speakerIsPlayer && !followUp && (requester != null) && (mentioned || (room.focusCount() <= 1)) && bot.getShots().playerLine(requester, text))
		{
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "SHOTS", "player SHOTS line from " + speaker + ": \"" + text + "\" (no model)");
			}
			return; // Core 15.11: shots for a player - answered by code (price, where, trade).
		}
		if (speakerIsPlayer && !followUp && (requester != null) && (mentioned || (room.focusCount() <= 1)) && bot.getBazaar().playerLine(requester, text))
		{
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "MARKET", "player MARKET line from " + speaker + ": \"" + text + "\" (no model)");
			}
			return; // Core 15.11e: a bargain about a lot of the bot - answered by code.
		}
		if (speakerIsPlayer && !followUp && (requester != null) && bot.getBuffs().dealStatusLine(speaker, text))
		{
			return; // Core 15.11f: «где ты?» / «ты идёшь?» during his deal - the road left and the minutes, by code (no new deal, no model).
		}
		if (speakerIsPlayer && !followUp && (requester != null) && (mentioned || (room.focusCount() <= 1)) && bot.getBuffs().mateAsk(requester, text))
		{
			return; // ADR-1011: a party mate names the buffs he wants («дай майт») - they are cast as asked, no deal (no model).
		}
		final AiGoals.Step buffStep = speakerIsPlayer && !followUp && (requester != null) && (mentioned || (room.focusCount() <= 1)) ? bot.getBuffs().playerBuffLine(speaker, text, mind) : null;
		if (buffStep != null)
		{
			if (AiDebugLog.on(bp.getName()))
			{
				AiDebugLog.log(bp.getName(), "BUFFS", "player BUFF line from " + speaker + ": \"" + text + "\" -> " + buffStep + ", count " + buffStep.count() + " (no model)");
			}
			AiHands.stop(bot.getName(), "a buff deal");
			bot.getGoals().command(List.of(buffStep));
			return;
		}
		// R4-fix P1: short commands ("стой", "за мной", "ко мне", "сядь", "иди качайся", "покажу", "вот он") run now, without the model.
		AiGoals.Action command = speakerIsPlayer && !followUp && (mentioned || (room.focusCount() == 1)) ? AiGoals.instant(text, bp.getName(), mind) : null;
		if ((command == null) && speakerIsPlayer && !followUp && (mentioned || (room.focusCount() <= 1)) && !bot.getGoals().isBeingLed() && (bot.getQuest().guideNeed() != null) && GUIDE_OFFER.matcher(text).find())
		{
			// R4-fix3: the bot needs a guide and the player offers to lead it (30.10: "Ulion tebya provesti kuda-to?" - Ulion
			// answered "иди за мной" and stood) - it follows him now and learns the way; the model only answers.
			command = AiGoals.Action.LEAD;
		}
		if ((command != null) && AiHands.placed(text) && AiHands.can(bot))
		{
			command = null; // ADR-0093: «встань слева от меня» is more than «встань» - the hands of a bot with the cloud model do the whole of it.
		}
		final AiGoals.Action instant = command;
		String state = bot.stateForPrompt();
		if ((instant != null) && obeyed(bot, speaker, "instant " + instant))
		{
			AiHands.stop(bot.getName(), "the order " + instant);
			final AiGoals.Step step = new AiGoals.Step(instant, speaker).withReporter(instant == AiGoals.Action.FOUND ? outcome -> report(bot, speaker, channel, channelName, room, privateTo, outcome) : null);
			bot.getGoals().command(List.of(step));
			state += "\nКоманда уже выполняется: " + instant.getDescription() + " (по просьбе " + speaker + ").";
			if (AiDebugLog.on(bp.getName()))
			{
				AiDebugLog.log(bp.getName(), "PLAN", "INSTANT command from " + speaker + ": \"" + text + "\" -> " + instant + " (no model), " + bot.getGoals().describe());
			}
		}
		if (speakerIsPlayer && (instant == null) && AiHands.hears(bot, speaker, text))
		{
			return; // ADR-0093: it does his request step by step now - the line is a remark to it («нет, правее»).
		}
		// ADR-0093: what the hands of a bot with the cloud model say goes to the chat he used.
		final java.util.function.Consumer<String> mouth = line ->
		{
			final Player to = World.getPlayer(speaker);
			if ((to != null) && to.isOnline())
			{
				deliver(bot, line, channel, room, privateTo != null ? privateTo : to, to, 1500);
			}
		};
		// ADR-0097: «Сцена: ...» / «Режиссёр, ...» of the owner in the powers mode - straight to the director (the cloud agent), no talking model.
		if (speakerIsPlayer && !followUp && (instant == null) && AiDirector.door(text, bp.getName()) && AiCloud.agentOn() && AiCompanion.powersFor(bot, speaker, text) && obeyed(bot, speaker, "director") && AiHands.start(bot, speaker, text, text, null, mouth))
		{
			if (AiDebugLog.on(bp.getName()))
			{
				AiDebugLog.log(bp.getName(), "PLAN", "DIRECTOR takes the scene of " + speaker + ": \"" + text + "\" (no talking model)");
			}
			return;
		}
		// ADR-0096: one request - one answer. What she has said to it decides whether a success needs a word more.
		final java.util.concurrent.atomic.AtomicBoolean spoke = new java.util.concurrent.atomic.AtomicBoolean();
		final boolean owns = speakerIsPlayer && (chain == 0);
		if (owns && !begin(bot, speaker, channel, channelName, room, text, mentioned, privateTo))
		{
			return; // R4-fix2: answered together with the next request, after the running one.
		}
		_llm.requestDecision(bot, persona, state, speaker, speakerIsPlayer, channelName, transcript, text, mentioned, interim, decision ->
		{
			if (AiDebugLog.on(bp.getName()))
			{
				AiDebugLog.log(bp.getName(), "CHAT", "decision after " + (System.currentTimeMillis() - asked) + " ms: addressed " + decision.addressed() + ", plan " + decision.plan() + ", say \"" + decision.say() + "\"");
			}
			if (!decision.addressed() || (decision.say() == null) || decision.say().isBlank())
			{
				if (owns)
				{
					ThreadPool.schedule(() -> release(bot), 200);
				}
			}
			if (!decision.addressed())
			{
				return;
			}
			final boolean loyal = AiModels.loyal(bot, speaker);
			if (loyal && (bot.getPersona().affinity(speaker) < 0))
			{
				bot.getPersona().adjust(speaker, -bot.getPersona().affinity(speaker), 0, null);
			}
			if (!loyal || List.of("рад", "тронут").contains(decision.feeling()))
			{
				bot.getPersona().feel(speaker, decision.feeling());
			}
			final String about = mind && (requester != null) && !"none".equals(decision.mind()) && obeyed(bot, speaker, "mind " + decision.mind()) ? AiModels.mind(bot, requester, decision.mind(), text) : null;
			if (about != null)
			{
				deliver(bot, about, channel, room, privateTo, requester, 1200); // The control / the model changed hands: the code says what really came of it.
				if (owns)
				{
					release(bot);
				}
				return;
			}
			if (decision.fight() && !loyal)
			{
				final Player target = World.getPlayer(speaker);
				final String refused = bot.getCombat().requestFight(target, "оскорблён " + speaker + " и бросился в драку");
				if (AiDebugLog.on(bp.getName()))
				{
					AiDebugLog.log(bp.getName(), "PVP", "chat: wants to FIGHT " + speaker + " (feeling " + decision.feeling() + ") -> " + (refused == null ? "ENGAGED" : "not now: " + refused));
				}
				if (refused == null)
				{
					AiChronicle.note(bp.getName(), bp.getName() + bot.getPersona().g(" не стерпел", " не стерпела") + " слов " + speaker + bot.getPersona().g(" и схватился", " и схватилась") + " за оружие", 2);
				}
			}
			if (!decision.lesson().isBlank())
			{
				// R4-fix3: the 4B model wrote "lessons" on almost every line (30.10: "Zarard stoi" banned Zarard's zone for 3 h).
				// A lesson is kept only if the player's words teach; a place is avoided only if a place is meant.
				if (!mind && !TEACH.matcher(text).find()) // ADR-0094: the cloud model keeps what a correction taught it.
				{
					if (AiDebugLog.on(bp.getName()))
					{
						AiDebugLog.log(bp.getName(), "PLAN", "LESSON IGNORED (the player's words teach nothing): \"" + decision.lesson() + "\", lever " + decision.lever());
					}
				}
				else
				{
					applyLesson(bot, speaker, decision.lesson(), "avoid_place".equals(decision.lever()) && !PLACE.matcher(text).find() ? "none" : decision.lever());
				}
			}
			if ((decision.plan().stream().anyMatch(step -> step.action() == AiGoals.Action.HANDS) || (mind && AiHands.instead(text, decision.plan()))) && obeyed(bot, speaker, "hands") && AiHands.start(bot, speaker, text, text, null, mouth))
			{
				if (owns)
				{
					release(bot); // The hands speak for themselves, after the game has answered.
				}
				return;
			}
			spoke.set((decision.say() != null) && !decision.say().isBlank());
			if (mind)
			{
				AiTutorDrive.answered(bot.getName(), decision.say(), decision.plan().toString());
			}
			if (!decision.plan().isEmpty())
			{
				// Each step reports its true outcome back to the player who asked (the model phrases it).
				final List<AiGoals.Step> steps = new ArrayList<>();
				for (AiGoals.Step step : decision.plan())
				{
					if (((instant != null) && INSTANT_LIKE.contains(step.action())) || (step.action() == AiGoals.Action.HANDS))
					{
						continue; // Already done by code (instant command); the model only answers.
					}
					steps.add(step.withReporter(outcome ->
					{
						// ADR-0093: a step failed at a bot with the cloud model - it looks for another way itself, then says what came of it.
						if (!AiHands.rescue(bot, speaker, text, step, outcome, mouth) && !AiHands.seen(step.action(), outcome, spoke.get()))
						{
							report(bot, speaker, channel, channelName, room, privateTo, outcome, AiEcho.plain(outcome), spoke.get() && !AiHands.bad(outcome) && AiModels.loyal(bot, speaker));
						}
					}));
				}
				if (!steps.isEmpty() && obeyed(bot, speaker, "plan " + steps))
				{
					bot.getGoals().setPlan(steps); // Companion: a new plan drops her call / buffer trip inside (AiGoals.setPlan).
				}
			}
			String said = decision.say();
			if ((said != null) && !said.isBlank() && (bot.getGoals().isBeingLed() || (bot.getQuest().guideNeed() != null)) && FALSE_GUIDE.matcher(said).find())
			{
				final String fixed = bot.guideLine();
				if (AiDebugLog.on(bp.getName()))
				{
					AiDebugLog.log(bp.getName(), "CHAT", "FALSE GUIDE CLAIM replaced (the bot does not know the way): \"" + said + "\" -> \"" + fixed + "\"");
				}
				said = fixed;
			}
			final String say = said;
			if ((say == null) || say.isBlank())
			{
				return;
			}
			room.join(bp.getName());
			// Humans type ~15 chars/s; the time the model already took counts as thinking/typing time.
			final long typingDelay = AiModels.loyal(bot, speaker) ? TALK_PAUSE_MS : Math.max(400, Math.min(800 + (say.length() * 60L) + Rnd.get(1200), 8000) - ((System.currentTimeMillis() - asked) / 2));
			ThreadPool.schedule(() ->
			{
				if (!bp.isOnline())
				{
					if (AiDebugLog.on(bp.getName()))
					{
						AiDebugLog.log(bp.getName(), "CHAT", "went offline before answering");
					}
					if (owns)
					{
						release(bot);
					}
					return;
				}
				room.add(bp.getName(), say);
				bot.noteSaid(say);
				bot.getPersona().talk(speaker, !speakerIsPlayer, bp.getName(), say);
				if (owns)
				{
					release(bot); // R4-fix2: the answer is in the transcript - the lines that came meanwhile now.
				}
				if (AiDebugLog.on(bp.getName()))
				{
					AiDebugLog.log(bp.getName(), "CHAT", "OUT " + channel + (channel == ChatType.WHISPER ? " -> " + (privateTo == null ? "?" : privateTo.getName()) : "") + " after typing " + typingDelay + " ms: " + say);
				}
				if (channel == ChatType.WHISPER)
				{
					AiSocial.whisperModel(bp, privateTo, say);
					return;
				}
				AiSocial.sayModel(bp, channel, say);
				// Ambient talk (AiLife): the partner answers without being named, a few lines each.
				final AiBot partner = room.partnerOf(bp.getName());
				if ((partner != null) && room.takeAmbientTurn())
				{
					final Player pp = partner.getPlayer();
					if ((pp != null) && partner.isSpawned() && !pp.isDead() && (pp.calculateDistance3D(bp) <= HEAR_RANGE))
					{
						answerNear(partner, bp, channel, () -> ask(partner, bp.getName(), false, channel, channelName, room, say, true, chain + 1, null));
					}
					return;
				}
				// Bot-to-bot: another bot named in this line may answer it.
				if (chain >= MAX_BOT_CHAIN)
				{
					return;
				}
				final String lower = say.toLowerCase();
				for (AiBot other : _bots.values())
				{
					final Player op = other.getPlayer();
					if ((other == bot) || (op == null) || !other.isSpawned() || op.isDead() || !mentions(lower, other.getName()))
					{
						continue;
					}
					final boolean canHear = (channel == ChatType.PARTY) ? (op.getParty() == bp.getParty()) : (channel != ChatType.GENERAL) || (op.calculateDistance3D(bp) <= HEAR_RANGE);
					if (AiDebugLog.on(other.getName()))
					{
						AiDebugLog.log(other.getName(), "CHAT", "named by bot " + bp.getName() + " (chain " + (chain + 1) + "), can hear " + canHear);
					}
					if (canHear)
					{
						room.join(other.getName());
						answerNear(other, bp, channel, () -> ask(other, bp.getName(), false, channel, channelName, room, say, true, chain + 1, null));
					}
				}
			}, typingDelay);
		});
	}

	/** Plan steps of the same kind as an instant command (dropped from the model's plan when code already ran one). */
	private static final java.util.Set<AiGoals.Action> INSTANT_LIKE = java.util.EnumSet.of(AiGoals.Action.STAY, AiGoals.Action.FOLLOW, AiGoals.Action.COME, AiGoals.Action.SIT, AiGoals.Action.STAND, AiGoals.Action.GO_HOME, AiGoals.Action.ASSIST, AiGoals.Action.HUNT_HERE, AiGoals.Action.LEAD, AiGoals.Action.FOUND, AiGoals.Action.UNSTUCK, AiGoals.Action.RESUME);

	/**
	 * R4-fix P1: a lesson in words goes to the bot's memory (every chat prompt shows it); only matched levers change the code:
	 * avoid_place - the current zone is avoided 3 h; rest_more - rest to 90%, sit below 55% HP; careful / bolder - career risk.
	 */
	private void applyLesson(AiBot bot, String from, String lesson, String lever)
	{
		final AiPersona persona = bot.getPersona();
		persona.addLesson(from, lesson);
		String effect = "";
		switch (lever)
		{
			case "avoid_place":
			{
				final String zone = bot.getHunt().avoidCurrentZone(from);
				effect = zone == null ? "" : " - не хожу в " + zone + " 3 часа";
				break;
			}
			case "rest_more":
			{
				persona.setCareer("lever.rest", "1");
				effect = " - отдыхаю дольше";
				break;
			}
			case "careful":
			{
				persona.setCareer("risk", "SAFE");
				effect = " - выбираю места полегче";
				break;
			}
			case "bolder":
			{
				persona.setCareer("risk", "BOLD");
				effect = " - выбираю места посильнее";
				break;
			}
			default:
			{
				break;
			}
		}
		bot.forgetZone();
		bot.event("lesson", from + " научил: " + lesson + effect);
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "PLAN", "LESSON from " + from + ": \"" + lesson + "\", lever " + lever + effect);
		}
	}

	/**
	 * The true outcome of a commanded step (AiGoals): the model phrases it in the bot's voice and the bot tells the player -
	 * in the same channel if he can hear it, otherwise in a private message.
	 */
	private void report(AiBot bot, String requester, ChatType channel, String channelName, Conversation room, Player privateTo, String outcome)
	{
		report(bot, requester, channel, channelName, room, privateTo, outcome, AiEcho.plain(outcome), false);
	}

	/** ADR-0096: a companion speaks to her owner aloud, she does not type (ms). */
	private static final long TALK_PAUSE_MS = 50;

	/**
	 * ADR-0090: {@code plain} - the line said when the model gives none (the outcome itself may hold a word meant for the model).
	 * @param quiet ADR-0096: she has answered already and it worked - only something new is said, else nothing
	 */
	private void report(AiBot bot, String requester, ChatType channel, String channelName, Conversation room, Player privateTo, String outcome, String plain, boolean quiet)
	{
		final Player bp = bot.getPlayer();
		if ((bp == null) || !bot.isSpawned())
		{
			return;
		}
		final String persona = AiLlm.persona(bot, requester);
		_llm.requestReport(bot, persona, bot.stateForPrompt(), requester, channelName, room.lines(), outcome, plain, quiet, say ->
		{
			final Player to = World.getPlayer(requester);
			if (AiDebugLog.on(bp.getName()))
			{
				AiDebugLog.log(bp.getName(), "CHAT", "report to " + requester + " (" + (to == null ? "offline" : "online") + "): outcome \"" + outcome + "\" -> says \"" + say + "\"");
			}
			if ((to != null) && to.isOnline())
			{
				deliver(bot, say, channel, room, privateTo != null ? privateTo : to, to, 0);
			}
		});
	}

	/**
	 * Says a line after a typing delay: whisper stays whisper; general/party chat goes to the channel when the player hears
	 * the bot (within {@value #HEAR_RANGE} / same party), otherwise as a private message to him.
	 */
	private void deliver(AiBot bot, String say, ChatType channel, Conversation room, Player privateTo, Player requester, long alreadyWaited)
	{
		final Player bp = bot.getPlayer();
		if ((bp == null) || (say == null) || say.isBlank())
		{
			return;
		}
		final long typingDelay = (requester != null) && AiModels.loyal(bot, requester.getName()) ? TALK_PAUSE_MS : Math.max(300, Math.min(600 + (say.length() * 50L) + Rnd.get(800), 6000) - alreadyWaited);
		ThreadPool.schedule(() ->
		{
			if (!bp.isOnline())
			{
				return;
			}
			ChatType out = channel;
			Player whisperTo = privateTo;
			if ((channel == ChatType.GENERAL) && (requester != null) && (bp.calculateDistance3D(requester) > HEAR_RANGE))
			{
				out = ChatType.WHISPER;
				whisperTo = requester;
			}
			else if ((channel == ChatType.PARTY) && ((bp.getParty() == null) || (requester == null) || (requester.getParty() != bp.getParty())))
			{
				out = ChatType.WHISPER;
				whisperTo = requester;
			}
			room.join(bp.getName());
			room.add(bp.getName(), say);
			bot.noteSaid(say);
			if (AiDebugLog.on(bp.getName()))
			{
				AiDebugLog.log(bp.getName(), "CHAT", "OUT " + out + (out == ChatType.WHISPER ? " -> " + (whisperTo == null ? "?" : whisperTo.getName()) : "") + " after typing " + typingDelay + " ms: " + say);
			}
			if (out == ChatType.WHISPER)
			{
				if (whisperTo != null)
				{
					AiSocial.whisperModel(bp, whisperTo, say);
				}
				return;
			}
			AiSocial.sayModel(bp, out, say);
		}, typingDelay);
	}

	/** Name match on word boundaries, so "Alex" does not match inside "Alexander". */
	private static boolean mentions(String lowerText, String name)
	{
		final String n = name.toLowerCase();
		int i = lowerText.indexOf(n);
		while (i >= 0)
		{
			final boolean startOk = (i == 0) || !Character.isLetterOrDigit(lowerText.charAt(i - 1));
			final int end = i + n.length();
			final boolean endOk = (end >= lowerText.length()) || !Character.isLetterOrDigit(lowerText.charAt(end));
			if (startOk && endOk)
			{
				return true;
			}
			i = lowerText.indexOf(n, i + 1);
		}
		return false;
	}

	private Conversation room(String key)
	{
		final Conversation room = _rooms.computeIfAbsent(key.toLowerCase(), k -> new Conversation());
		room.expire();
		return room;
	}

	/** Transcript and participants of one conversation (around a player, in a party, or a private chat). */
	private static final class Conversation
	{
		private final Deque<String> _lines = new ArrayDeque<>();
		private static final long FOCUS_MS = 120_000;
		private final Map<String, Long> _participants = new ConcurrentHashMap<>();
		private volatile String[] _pair; // Ambient talk of two bots (AiLife): the partner answers without being named.
		private volatile int _ambientTurns;
		private final java.util.Set<String> _focus = new java.util.HashSet<>();
		private long _focusAt;
		private volatile long _lastActivity = System.currentTimeMillis();

		synchronized void add(String who, String text)
		{
			_lines.addLast(who + ": " + text);
			while (_lines.size() > TRANSCRIPT_LINES)
			{
				_lines.removeFirst();
			}
			_lastActivity = System.currentTimeMillis();
			if (_participants.containsKey(who.toLowerCase()))
			{
				_participants.put(who.toLowerCase(), _lastActivity);
			}
		}

		synchronized List<String> lines()
		{
			return new ArrayList<>(_lines);
		}

		void join(String bot)
		{
			_participants.put(bot.toLowerCase(), System.currentTimeMillis());
		}

		/** The player named these bots: the next lines without a name are for them. */
		synchronized void focus(List<String> bots)
		{
			_focus.clear();
			for (String b : bots)
			{
				_focus.add(b.toLowerCase());
			}
			_focusAt = System.currentTimeMillis();
		}
		
		/** @return {@code true} if the bot was named last (within {@value #FOCUS_MS} ms) or nobody was named lately */
		synchronized int focusCount()
		{
			return _focus.size();
		}

		synchronized boolean isInFocus(String bot)
		{
			return _focus.isEmpty() || ((System.currentTimeMillis() - _focusAt) > FOCUS_MS) || _focus.contains(bot.toLowerCase());
		}
		
		boolean isParticipant(String bot)
		{
			final Long since = _participants.get(bot.toLowerCase());
			return (since != null) && ((System.currentTimeMillis() - since) < CONVERSATION_TIMEOUT_MS);
		}

		synchronized void expire()
		{
			if ((System.currentTimeMillis() - _lastActivity) > CONVERSATION_TIMEOUT_MS)
			{
				_lines.clear();
				_participants.clear();
				_focus.clear();
				_pair = null;
				_ambientTurns = 0;
			}
		}

		synchronized void startAmbient(String a, String b, int turns)
		{
			_pair = new String[]
			{
				a,
				b
			};
			_ambientTurns = turns;
			_lastActivity = System.currentTimeMillis();
		}

		/** @return the other bot of an ambient talk, or {@code null} */
		AiBot partnerOf(String bot)
		{
			final String[] pair = _pair;
			if (pair == null)
			{
				return null;
			}
			final String other = pair[0].equalsIgnoreCase(bot) ? pair[1] : pair[1].equalsIgnoreCase(bot) ? pair[0] : null;
			return other == null ? null : AiBotManager.getInstance().getBot(other);
		}

		synchronized boolean takeAmbientTurn()
		{
			if (_ambientTurns <= 0)
			{
				_pair = null;
				return false;
			}
			_ambientTurns--;
			return true;
		}
	}

	/**
	 * Ambient talk (AiLife, every AmbientTalkMinutes): a sociable bot starts a conversation with another bot standing near; they
	 * answer each other a few lines in the general chat, in their characters, from their story and relations. Players near hear it.
	 * @return what happened (for //aibot talk)
	 */
	String ambientTalk()
	{
		final List<AiBot> free = new ArrayList<>();
		for (AiBot b : _bots.values())
		{
			final Player p = b.getPlayer();
			if (b.isSpawned() && (p != null) && !p.isDead() && !p.isTeleporting() && !b.getCombat().isFighting() && !AiSocial.isSelling(p))
			{
				free.add(b);
			}
		}
		java.util.Collections.shuffle(free);
		AiBot bestA = null;
		AiBot bestB = null;
		double best = 0;
		for (AiBot a : free)
		{
			for (AiBot b : free)
			{
				if ((a == b) || (a.getPlayer().calculateDistance3D(b.getPlayer()) > AMBIENT_RANGE))
				{
					continue;
				}
				// The talkative start; old friends and old enemies have more to say.
				final double score = a.getPersona().traits().sociability() + (Math.abs(a.getPersona().affinity(b.getName())) / 100.0) + (Rnd.get(30) / 100.0);
				if (score > best)
				{
					best = score;
					bestA = a;
					bestB = b;
				}
			}
		}
		if (bestA == null)
		{
			return "no two free bots stand within " + AMBIENT_RANGE + " of each other";
		}
		return startTalk(bestA, bestB);
	}

	/** ADR-0123: in the general chat a bot first comes up to the bot it answers; one that cannot come keeps quiet. */
	private static void answerNear(AiBot bot, Player to, ChatType channel, Runnable answer)
	{
		if (channel != ChatType.GENERAL)
		{
			answer.run();
			return;
		}
		AiApproach.start(bot, to, TALK_RANGE, true, near ->
		{
			if (near)
			{
				answer.run();
			}
		});
	}

	private String startTalk(AiBot a, AiBot b)
	{
		if (AiDungeonLab.is(a.getName()) || AiDungeonLab.is(b.getName()))
		{
			return "a dungeon lab bot does not chat"; // ADR-0143: its lines are Claude's, by a command.
		}
		final Player ap = a.getPlayer();
		final Conversation room = room("talk:" + a.getName() + "|" + b.getName());
		final int turns = 2 + (int) Math.round((a.getPersona().traits().sociability() + b.getPersona().traits().sociability()) * 1.5);
		room.startAmbient(a.getName(), b.getName(), turns);
		room.join(a.getName());
		room.join(b.getName());
		if (AiDebugLog.on(a.getName()))
		{
			AiDebugLog.log(a.getName(), "CHAT", "AMBIENT talk starts with " + b.getName() + " (" + (int) ap.calculateDistance3D(b.getPlayer()) + " away, " + turns + " turns, " + a.getPersona().relationText(b.getName()) + ")");
		}
		final String[] seed = openerSeed(a, b);
		final boolean asked = _llm.requestOpener(a, AiLlm.persona(a, b.getName(), String.join(" ", room.lines())), a.stateForPrompt(), b.getName(), room.lines(), seed[0], say ->
		{
			if (say.isBlank() || !ap.isOnline() || !a.isSpawned())
			{
				return;
			}
			ThreadPool.schedule(() ->
			{
				room.add(a.getName(), say);
				a.getPersona().talk(b.getName(), true, a.getName(), say);
				if (seed[1] != null)
				{
					a.getPersona().told(b.getName(), seed[1]); // Core 18.11: that part of the past is told to him now.
				}
				if (AiDebugLog.on(a.getName()))
				{
					AiDebugLog.log(a.getName(), "CHAT", "OUT GENERAL (ambient to " + b.getName() + "): " + say);
				}
				AiSocial.sayModel(ap, ChatType.GENERAL, say);
				answerNear(b, ap, ChatType.GENERAL, () -> ask(b, a.getName(), false, ChatType.GENERAL, "общий чат", room, say, true, 1, null));
			}, 800 + (say.length() * 50L));
		});
		return asked ? a.getName() + " starts talking to " + b.getName() + " (" + turns + " turns)" : "LLM is down or the queue is full";
	}

	/**
	 * Core 18.11 (quiz 18.11: «боты между собой — в новом режиме»): what the bot starts an ambient talk with - a part of its past not
	 * told to the other yet (35 %), a question about the other's past (25 %), a brag / complaint about what happened lately (20 %),
	 * or the old free choice; kin talk as kin.
	 * @return {instruction, the section key told or null}
	 */
	private static String[] openerSeed(AiBot a, AiBot b)
	{
		final AiPersona p = a.getPersona();
		final AiDossier d = p.dossier();
		final AiPersona.Relation r = p.known(b.getName());
		final String kin = d == null ? null : d.kinOf(b.getName());
		final String start = "Рядом с тобой " + b.getName() + (kin != null ? ", тво" + (kin.contains("сестра") ? "я " : "й ") + kin + " по крови — говори как с родным" : "") + ". Заговори с ним первым в общий чат: одна-две живые реплики, обратись по нику. ";
		final double roll = Rnd.nextDouble();
		if ((d != null) && (roll < 0.35))
		{
			final AiDossier.Section s = d.nextToShare(r == null ? java.util.Set.of() : r.told, r == null ? 0 : r.trust);
			if (s != null)
			{
				return new String[]
				{
					start + "К слову расскажи ему о себе (" + s.title().toLowerCase(java.util.Locale.ROOT) + (s.fresh() ? ", ты вспомнил" + p.g("", "а") + " это недавно" : "") + "), своими словами, коротко: " + s.text,
					s.key
				};
			}
		}
		if (roll < 0.6)
		{
			final String[] asks =
			{
				"откуда он родом",
				"о его семье",
				"во что он верит",
				"кто его учил ремеслу",
				"о чём он мечтает",
				"что он помнит о себе до Пробуждения"
			};
			return new String[]
			{
				start + "Спроси его — тебе правда интересно — " + asks[Rnd.get(asks.length)] + ". Можно сначала пару слов о себе.",
				null
			};
		}
		final String mem = p.memoriesText(3, null);
		if ((roll < 0.8) && !mem.isEmpty())
		{
			return new String[]
			{
				start + "Похвастайся или пожалуйся (по характеру) на то, что с тобой было недавно: " + mem,
				null
			};
		}
		return new String[]
		{
			start + "Повод выбери сам по характеру и вашей истории: вспомни прошлую встречу или обиду, спроси о деле или о слухах саги, подколи, позови вместе поохотиться или поторгуйся. Не начинай каждый раз одинаково.",
			null
		};
	}

	// ---------------------------------------------------------------- Core 18.11: a known player comes near

	/** Core 18.11: bot|player -> when the greeting was last considered (once per {@link AiLlm#MEETING_GAP_MS}). */
	private final Map<String, Long> _greetRolls = new ConcurrentHashMap<>();
	/** Core 18.11: player -> when a bot last greeted him (one bot at a time, not a chorus). */
	private final Map<String, Long> _greeted = new ConcurrentHashMap<>();
	private static final int GREET_RANGE = 600;

	/**
	 * Core 18.11 (quiz 18.11: «узнаёт и вспоминает», приветствие «по характеру»): a live player comes near a bot that talked with him
	 * before and has not seen him for 2 h - the bot speaks first with a chance by character: friends and kin and the sociable often,
	 * the gloomy rarely, enemies with a jab or a threat (no fight). Once per pair in 2 h, one bot per player in a minute.
	 */
	private void greetTick()
	{
		final long now = System.currentTimeMillis();
		for (Player pl : World.getPlayers())
		{
			if ((pl == null) || !pl.isOnline() || pl.isDead() || _bots.containsKey(pl.getName().toLowerCase()) || pl.isInCombat() || ((now - _greeted.getOrDefault(pl.getName(), 0L)) < 60_000))
			{
				continue;
			}
			AiBot best = null;
			double bestChance = 0;
			boolean bestHostile = false;
			for (Player bp : World.getVisibleObjectsInRange(pl, Player.class, GREET_RANGE))
			{
				final AiBot bot = _bots.get(bp.getName().toLowerCase());
				if ((bot == null) || !bot.isSpawned() || bp.isDead() || bot.getCombat().isFighting() || AiSocial.isSelling(bp))
				{
					continue;
				}
				final AiPersona.Relation r = bot.getPersona().known(pl.getName());
				if ((r == null) || (r.meetings < 1) || ((now - r.lastTalk) < AiLlm.MEETING_GAP_MS))
				{
					continue;
				}
				final String key = bot.getName() + "|" + pl.getName();
				if ((now - _greetRolls.getOrDefault(key, 0L)) < AiLlm.MEETING_GAP_MS)
				{
					continue;
				}
				_greetRolls.put(key, now);
				final AiPersona.Traits t = bot.getPersona().traits();
				final boolean hostile = r.grudge || (r.affinity <= -40);
				final boolean kin = (bot.getPersona().dossier() != null) && (bot.getPersona().dossier().kinOf(pl.getName()) != null);
				final double chance = hostile ? 0.15 + (t.aggression() * 0.5) : Math.min(0.95, 0.1 + (t.sociability() * 0.6) + (Math.max(0, r.affinity) / 150.0) + (kin ? 0.3 : 0));
				final boolean go = Rnd.nextDouble() < chance;
				if (AiDebugLog.on(bot.getName()))
				{
					AiDebugLog.log(bot.getName(), "CHAT", "GREET roll for " + pl.getName() + " (" + r.label() + ", not seen " + ((now - r.lastTalk) / 60_000) + " min): chance " + String.format(java.util.Locale.ROOT, "%.2f", chance) + (go ? " -> speaks first" : " -> keeps quiet"));
				}
				if (go && (chance > bestChance))
				{
					best = bot;
					bestChance = chance;
					bestHostile = hostile;
				}
			}
			if (best != null)
			{
				_greeted.put(pl.getName(), now);
				greet(best, pl, bestHostile);
			}
		}
	}

	private void greet(AiBot bot, Player pl, boolean hostile)
	{
		final Player bp = bot.getPlayer();
		final AiPersona p = bot.getPersona();
		final AiPersona.Relation r = p.known(pl.getName());
		final Conversation room = room("near:" + pl.getName());
		final StringBuilder ask = new StringBuilder("Рядом появился ").append(pl.getName()).append(" — живой путник, вы давно не виделись. Заговори с ним первым в общий чат, 1-2 живые реплики: узнай его, назови по имени, коротко вспомни прошлую встречу (где, о чём — строка «Собеседник»).");
		if (hostile)
		{
			ask.append(" Он тебе неприятен или враг — по характеру: колкость, насмешка или угроза, но без драки.");
		}
		else if ((r != null) && (Rnd.nextDouble() < AiLlm.SHARE_CHANCE))
		{
			final AiDossier d = p.dossier();
			final AiDossier.Section s = d == null ? null : d.nextToShare(r.told, r.trust);
			if ((s != null) && Rnd.nextBoolean())
			{
				ask.append(" К месту поделись тем, что вспомнил").append(p.g("", "а")).append(" о себе (").append(s.title().toLowerCase(java.util.Locale.ROOT)).append("): ").append(s.text);
				p.told(pl.getName(), s.key);
			}
			else
			{
				final String mem = p.memoriesText(3, null);
				if (!mem.isEmpty())
				{
					ask.append(" К месту похвастайся или пожалуйся на недавнее: ").append(mem);
				}
			}
		}
		_llm.requestOpener(bot, AiLlm.persona(bot, pl.getName(), String.join(" ", room.lines())), bot.stateForPrompt(), pl.getName(), room.lines(), ask.toString(), say ->
		{
			if (say.isBlank() || !bp.isOnline() || !bot.isSpawned() || !pl.isOnline())
			{
				return;
			}
			room.add(bot.getName(), say);
			room.join(bot.getName());
			room.focus(List.of(bot.getName()));
			p.talk(pl.getName(), false, bot.getName(), say);
			p.greeted(pl.getName());
			bot.noteSaid(say);
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "CHAT", "OUT GENERAL (greets " + pl.getName() + (hostile ? ", hostile" : "") + "): " + say);
			}
			AiSocial.sayModel(bp, ChatType.GENERAL, say);
		});
	}

	private AiBot getOrCreateEntry(String name)
	{
		return _bots.computeIfAbsent(name.toLowerCase(), k -> new AiBot(name));
	}

	/**
	 * Creates the character if it does not exist yet, then spawns it.
	 * @param name bot name
	 * @param classId base class id, or -1 for a random base class (used only when the character is created)
	 * @param where spawn point for a newly created bot, or {@code null} for the race's starting village
	 * @return result message
	 */
	public String spawnBot(String name, int classId, Location where)
	{
		return spawnBot(name, classId, where, -1);
	}

	/**
	 * @param calling N1b: a 2nd profession the new bot will grow into (only when the character is created now), or -1 - its
	 *            traits choose ({@link AiCareer#ensureCalling})
	 */
	public String spawnBot(String name, int classId, Location where, int calling)
	{
		if (!AiBot.isValidName(name))
		{
			return "Invalid name: 3-16 latin letters/digits, starting with a letter.";
		}
		final AiBot bot = getOrCreateEntry(name);
		if (bot.isSpawned())
		{
			return name + " is already in the world.";
		}
		boolean created = false;
		try
		{
			if (org.l2jmobius.gameserver.data.sql.CharInfoTable.getInstance().getIdByName(name) <= 0)
			{
				final int cls = classId >= 0 ? classId : AiBot.BASE_CLASS_IDS[Rnd.get(AiBot.BASE_CLASS_IDS.length)];
				AiBot.createCharacter(name, cls);
				created = true;
				if ((calling >= 0) && (AiCareer.baseOf(calling) == cls))
				{
					AiCareer.presetCalling(bot.getPersona(), calling);
				}
				// N1c: a new character hears the stories of 1-2 bots of a past generation.
				final org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass pc = org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass.getPlayerClass(cls);
				if (pc != null)
				{
					bot.getPersona().setHeritage(AiLegacy.assign(pc.getRace().name(), name));
				}
			}
			bot.spawn();
			if (created && (where != null))
			{
				bot.relocate(where);
			}
			saveActiveList();
			return (created ? "Created and spawned " : "Spawned ") + bot.describe();
		}
		catch (Exception e)
		{
			if (!bot.isSpawned())
			{
				_bots.remove(name.toLowerCase());
			}
			LOGGER.log(Level.WARNING, "AiBotManager: spawn " + name + " failed", e);
			return "Spawn failed: " + e.getMessage();
		}
	}

	public String despawnBot(String name)
	{
		final AiBot bot = _bots.remove(name.toLowerCase());
		if (bot == null)
		{
			return "No such bot: " + name;
		}
		bot.despawn();
		saveActiveList();
		return name + " left the world.";
	}

	public AiBot getBot(String name)
	{
		return name == null ? null : _bots.get(name.toLowerCase());
	}

	public List<AiBot> getBots()
	{
		return new ArrayList<>(_bots.values());
	}

	private List<String> readActiveList()
	{
		final List<String> names = new ArrayList<>();
		if (!Files.exists(ACTIVE_FILE))
		{
			return names;
		}
		try
		{
			for (String line : Files.readAllLines(ACTIVE_FILE, StandardCharsets.UTF_8))
			{
				final String name = line.trim();
				if (!name.isEmpty() && !name.startsWith("#") && AiBot.isValidName(name))
				{
					names.add(name);
				}
			}
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiBotManager: cannot read " + ACTIVE_FILE, e);
		}
		return names;
	}

	private synchronized void saveActiveList()
	{
		final List<String> lines = new ArrayList<>();
		lines.add("# Bots that are brought online on server start. Managed by //aibot spawn / despawn.");
		for (AiBot bot : _bots.values())
		{
			if (bot.isSpawned())
			{
				lines.add(bot.getName());
			}
		}
		try
		{
			Files.createDirectories(ACTIVE_FILE.getParent());
			Files.write(ACTIVE_FILE, lines, StandardCharsets.UTF_8);
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiBotManager: cannot write " + ACTIVE_FILE, e);
		}
	}

	/**
	 * <pre>
	 * //aibot spawn &lt;name&gt; [classId]   create (if needed) and bring a bot online; a new bot appears next to you
	 * //aibot despawn &lt;name&gt;|all      save and remove from the world
	 * //aibot list                      all bots with level, HP, position, state
	 * //aibot goto &lt;name&gt;             teleport yourself to the bot
	 * //aibot recall &lt;name&gt;           teleport the bot to you and make your position its hunting home
	 * //aibot roster [n]                N1b: n new Lv 1 bots (default 31), callings by the shares of life.ini Mix* (ADR-0108)
	 * //aibot mix                       ADR-0108: the class groups - the share by the setting, the bots of the world and their share
	 * //aibot add &lt;profession&gt; [n]      11.12: n (1-100, default 1) new Lv 1 bots with one calling - a 2nd profession by id, name,
	 *                                   short name or the start of the name: add hawkeye 5, add 9 5, add ee 3, add silver ranger 2
	 * //aibot dynamic &lt;total&gt; &lt;max per batch&gt; &lt;hours&gt; &lt;min step minutes&gt; [now]   owner quiz 14.12 evening: [now] bots at once
	 *                                   (on top), then total in random batches of 1..max over the hours, batches at least the step apart;
	 *                                   callings by the shares of life.ini Mix*; survives a restart (dynamic.json); status | stop
	 * //aibot populate &lt;n&gt;              n (1-5) new Lv 1 bots of every base class, no calling given
	 * //aibot wipe confirm              N1b: delete every bot character, archive their memory; learned routes/skills/traps stay;
	 *                                   N1c: each becomes an ancestor (legacy.json), every new bot hears the stories of 1-2 of them
	 * //aibot kb &lt;text&gt;               what the LLM tool "kb" answers (slang, knowledge base, encyclopedia)
	 * //aibot guide &lt;name&gt; [level]    what the LLM tool "guide" answers for the bot (its class guide)
	 * //aibot web &lt;text&gt;              web search as the bots do it (agent.ini WebSearch), result cached
	 * //aibot classes                   base class ids and the 2nd professions with their ids
	 * //aibot bio &lt;bot&gt;               traits, biography, relations, memories (R4)
	 * //aibot career &lt;bot&gt;            calling, goals, strategy (R4); //aibot strategy &lt;bot&gt; - reconsider soon
	 * //aibot chronicle [n]             the last n chapters of the world chronicle (R4)
	 * //aibot talk &lt;bot&gt; &lt;bot&gt;         make two bots talk now; //aibot fight &lt;bot&gt; &lt;player&gt; - test a fight
	 * //aibot panel                     the GM window on the Community Board; //aibot skill &lt;bot&gt; &lt;words&gt; - a new AI skill
	 * //aibot tactics &lt;bot&gt;           its combat profile; //aibot signs &lt;bot&gt; - its Seven Signs side and the manor
	 * //aibot ssq [next|open]           the Seven Signs state; next - the next period now; open - straight to the competition (sign-up)
	 * //aibot routes [reload|clearbans] learned routes, dead ends, shared bans; //aibot rdbg - the route debugger
	 * //aibot map [reload]              the map editor in the browser; reload - the road graph with the edits
	 * //aibot doorpacket classic|mobius how the doors are shown to the client
	 * //aibot smiths                    delete the Warsmiths left by a test siege
	 * //aibot craftlab ...              the craft lab: start | status | report | level &lt;bot&gt; &lt;lv&gt; | end confirm
	 * //aibot questlab ...              ADR-0059: the quest lab: &lt;id&gt; | all | status | report | stop | end | clear
	 * //aibot quest &lt;bot&gt; ...          ADR-0059: a bot's quests: take &lt;id&gt; | drop | status | reset
	 * //aibot clanlevel &lt;0-8&gt;          the level of the GM's clan; //aibot crestref - the crest format of the client
	 * //aibot raid [cancel|other] ...   ADR-0058: the clan raids now; cancel &lt;clan&gt; (no town); other &lt;clan&gt; [boss name]
	 * //aibot reload                    the knowledge base and the settings again
	 * //aibot translit on|off           bot chat in Latin letters
	 * //aibot debug ...                 on | off | status | reload | bots &lt;names|*&gt; | cats &lt;names|*&gt;
	 * </pre>
	 * No argument or an unknown word prints this list in the game chat (four lines by topic).
	 */
	private class AdminAiBot implements IAdminCommandHandler
	{
		private final String[] COMMANDS =
		{
			"admin_aibot"
		};

		@Override
		public boolean onCommand(String command, Player gm)
		{
			final StringTokenizer st = new StringTokenizer(command);
			st.nextToken(); // admin_aibot
			final String sub = st.hasMoreTokens() ? st.nextToken().toLowerCase() : "help";
			final String arg = st.hasMoreTokens() ? st.nextToken() : null;
			switch (sub)
			{
				case "spawn":
				{
					if (arg == null)
					{
						gm.sendMessage("Usage: //aibot spawn <name> [classId]");
						return false;
					}
					int classId = -1;
					if (st.hasMoreTokens())
					{
						try
						{
							classId = Integer.parseInt(st.nextToken());
						}
						catch (NumberFormatException e)
						{
							gm.sendMessage("classId must be a number, see //aibot classes");
							return false;
						}
					}
					if (AiCompanion.is(arg))
					{
						// Companion (09.12, owner quiz): her name brings only her (her class and branch), never an ordinary bot.
						final AiBot companion = ensureCompanion();
						gm.sendMessage(companion != null ? AiCompanion.NAME + ": the companion is in the world (" + companion.describe() + ")" : AiCompanion.NAME + ": the companion is not spawned - see the server log");
						return true;
					}
					gm.sendMessage(spawnBot(arg, classId, new Location(gm.getX(), gm.getY(), gm.getZ())));
					return true;
				}
				case "despawn":
				{
					if (arg == null)
					{
						gm.sendMessage("Usage: //aibot despawn <name>|all");
						return false;
					}
					if (arg.equalsIgnoreCase("all"))
					{
						for (AiBot bot : getBots())
						{
							gm.sendMessage(despawnBot(bot.getName()));
						}
					}
					else
					{
						gm.sendMessage(despawnBot(arg));
					}
					return true;
				}
				case "list":
				{
					final List<AiBot> bots = getBots();
					gm.sendMessage("AI bots: " + bots.size() + "; LLM: " + _llm.laneText() + "; learned routes " + AiLearned.routeCount() + ", dead ends " + AiLearned.problemCount() + ", disputed " + AiDisputed.count() + (AiWorldHealth.sick() ? " (world sick: " + AiWorldHealth.why() + ")" : ""));
					for (AiBot bot : bots)
					{
						gm.sendMessage(bot.describe());
					}
					return true;
				}
				case "goto":
				{
					final AiBot bot = getBot(arg);
					if ((bot == null) || !bot.isSpawned())
					{
						gm.sendMessage("Bot is not online: " + arg);
						return false;
					}
					gm.teleToLocation(bot.getPlayer());
					return true;
				}
				case "ssq":
				{
					// Core 19.11b: //aibot ssq - the Seven Signs state; //aibot ssq next - the next period now (core hook H9).
					// ADR-0086 (owner quiz 19.12): //aibot ssq open - straight to the competition period (the priests sign up), as the
					// button of the settings page.
					final String ssq = arg == null ? "" : arg.trim();
					if ("open".equalsIgnoreCase(ssq))
					{
						final String why = AiSigns.openRegistration("GM " + gm.getName());
						gm.sendMessage(why == null ? "Seven Signs: the registration is open. " + AiSignsRules.periodLine() : why);
						return true;
					}
					gm.sendMessage("next".equalsIgnoreCase(ssq) ? AiSigns.forcePeriodChange(gm) : AiSignsRules.periodLine());
					gm.sendMessage(AiSocial.transliterate(AiFestival.describeTeams()));
					return true;
				}
				case "signs":
				{
					// Core 19.11b: //aibot signs <bot> - its side, seal, contribution, stones, Ancient Adena; the manor of its place.
					final AiBot sb = arg == null ? null : getBot(arg.trim());
					final Player sp = sb == null ? (gm.getTarget() instanceof Player t ? t : null) : sb.getPlayer();
					gm.sendMessage(sp == null ? "Usage: //aibot signs <bot> (or target a player)" : AiSocial.transliterate(sp.getName() + ": " + AiSigns.describe(sp) + "; " + AiManor.describe(sp)));
					return true;
				}
				case "tactics":
				{
					// Core 19.11: //aibot tactics <bot> - its combat profile (role, the skills by use, the weak ones it skips).
					final AiBot tb = arg == null ? null : getBot(arg.trim());
					final Player tp = tb == null ? (gm.getTarget() instanceof Player t ? t : null) : tb.getPlayer();
					gm.sendMessage(tp == null ? "Usage: //aibot tactics <bot> (or target a player)" : AiSocial.transliterate(AiTactics.describe(tp)));
					return true;
				}
				case "crestref":
				{
					// Core 18.11d: the client's crest format from the GM's own clan crest (tools\crest_test\crest_test.bmp).
					gm.sendMessage(AiClan.crestReference(gm));
					return true;
				}
				case "clanlevel":
				{
					try
					{
						gm.sendMessage(AiClanCore.setClanLevel(gm, arg == null ? 3 : Integer.parseInt(arg)));
					}
					catch (NumberFormatException e)
					{
						gm.sendMessage("Usage: //aibot clanlevel <0-8>");
					}
					return true;
				}
				case "recall":
				{
					final AiBot bot = getBot(arg);
					if ((bot == null) || !bot.isSpawned())
					{
						gm.sendMessage("Bot is not online: " + arg);
						return false;
					}
					bot.relocate(new Location(gm.getX(), gm.getY(), gm.getZ()));
					gm.sendMessage(bot.getName() + " recalled; this spot is its new hunting home.");
					return true;
				}
				case "populate":
				{
					int perClass = 1;
					if (arg != null)
					{
						try
						{
							perClass = Math.max(1, Math.min(5, Integer.parseInt(arg)));
						}
						catch (NumberFormatException e)
						{
							gm.sendMessage("Usage: //aibot populate <1-5 per class>");
							return false;
						}
					}
					gm.sendMessage("Creating " + (perClass * AiBot.BASE_CLASS_IDS.length) + " bots (" + perClass + " of each of 9 base classes) at their starting villages, one every 2 s...");
					populate(perClass, gm);
					return true;
				}
				case "roster":
				{
					int count = AiCareer.ROSTER.length;
					if (arg != null)
					{
						try
						{
							count = Math.max(1, Math.min(100, Integer.parseInt(arg)));
						}
						catch (NumberFormatException e)
						{
							gm.sendMessage("Usage: //aibot roster [count 1-100] - callings by the shares of life.ini Mix* (//aibot mix)");
							return false;
						}
					}
					gm.sendMessage("Creating " + count + " Lv 1 bots, callings by the shares of life.ini Mix* (//aibot mix), at their starting villages, one every 2 s (~" + ((count * 2) / 60) + " min)...");
					roster(count, gm);
					return true;
				}
				case "mix":
				{
					// ADR-0108 (owner quiz 24.12): //aibot mix - the shares of the class groups by life.ini Mix* and the bots of the world.
					for (String line : mixLines())
					{
						gm.sendMessage(line);
					}
					return true;
				}
				case "dynamic":
				{
					// Owner quiz 14.12 evening: //aibot dynamic <total> <max per batch> <hours> <min step minutes> [now] | status | stop.
					final List<String> words = new ArrayList<>();
					if (arg != null)
					{
						words.add(arg);
					}
					while (st.hasMoreTokens())
					{
						words.add(st.nextToken());
					}
					return dynamicCommand(words, gm);
				}
				case "add":
				{
					// Owner request 11.12 (quiz 11.12): //aibot add <2nd profession: name or id> [count] - new Lv 1 bots with this calling.
					final List<String> words = new ArrayList<>();
					if (arg != null)
					{
						words.add(arg);
					}
					while (st.hasMoreTokens())
					{
						words.add(st.nextToken());
					}
					int count = 1;
					if ((words.size() > 1) && words.get(words.size() - 1).matches("\\d{1,3}"))
					{
						count = Math.max(1, Math.min(100, Integer.parseInt(words.remove(words.size() - 1))));
					}
					final int target = words.isEmpty() ? -1 : AiCareer.rosterClass(String.join(" ", words));
					if (target < 0)
					{
						gm.sendMessage("Usage: //aibot add <2nd profession: name or id> [count 1-100] - new Lv 1 bots with this calling, e.g. //aibot add hawkeye 5");
						gm.sendMessage("2nd professions: " + AiCareer.rosterText());
						return false;
					}
					gm.sendMessage("Creating " + count + " Lv 1 bot(s) with the calling " + AiCareer.rosterName(target) + " (" + target + ") at the starting village, one every 2 s...");
					addOfClass(target, count, gm);
					return true;
				}
				case "doorpacket":
				{
					// Core 27.11d (hook H13): //aibot doorpacket classic | mobius - how the doors are shown to the client.
					gm.sendMessage(AiSocial.transliterate(AiDoorPacket.set(arg == null ? "classic" : arg)));
					return true;
				}
				case "smiths":
				{
					// Core 27.11 (user quiz 27.11): //aibot smiths. Core 03.12 (user quiz 03.12): Warsmiths only for a test siege (its page, button
					// Warsmiths) - this command deletes the old permanent ones and a test's leftovers.
					gm.sendMessage(AiSocial.transliterate(AiSiegeSmith.cleanup()));
					return true;
				}
				case "craftlab":
				{
					// Core 26.11b: //aibot craftlab start | status | report | level <bot> <lv> | end confirm (the craft lab, Alt+B -> Lab).
					final StringBuilder rest = new StringBuilder();
					while (st.hasMoreTokens())
					{
						rest.append(rest.length() == 0 ? "" : " ").append(st.nextToken());
					}
					for (String line : AiCraftLab.command(gm, arg, rest.toString()))
					{
						gm.sendMessage(AiSocial.transliterate(line));
					}
					return true;
				}
				case "questlab":
				{
					// ADR-0059: //aibot questlab <id> | all | status | report | stop | end | clear (the quest lab; the map editor's "Quests" page).
					final StringBuilder rest = new StringBuilder();
					while (st.hasMoreTokens())
					{
						rest.append(rest.length() == 0 ? "" : " ").append(st.nextToken());
					}
					for (String line : AiQuestLab.command(gm, arg, rest.toString()))
					{
						gm.sendMessage(AiSocial.transliterate(line));
					}
					return true;
				}
				case "quest":
				{
					// ADR-0059: //aibot quest <bot> take <id> | drop | status | reset - the quests of a live bot (not of a quest lab bot: take / drop).
					final AiBot qbot = arg == null ? null : getBot(arg);
					if (qbot == null)
					{
						gm.sendMessage(arg == null ? "Usage: //aibot quest <bot> take <id> | drop | status | reset" : "No such bot: " + arg);
						return false;
					}
					final String verb = st.hasMoreTokens() ? st.nextToken().toLowerCase() : "status";
					final boolean lab = AiQuestLab.is(qbot.getName());
					switch (verb)
					{
						case "take":
						{
							int questId = 0;
							try
							{
								questId = st.hasMoreTokens() ? Integer.parseInt(st.nextToken()) : 0;
							}
							catch (NumberFormatException e)
							{
								questId = 0;
							}
							if (lab)
							{
								gm.sendMessage(qbot.getName() + " is a quest lab bot - its quest is the lab's (//aibot questlab).");
							}
							else if (questId <= 0)
							{
								gm.sendMessage("Usage: //aibot quest <bot> take <quest id>");
							}
							else
							{
								final String why = qbot.getQuest().force(questId, false);
								gm.sendMessage(AiSocial.transliterate(why.isEmpty() ? qbot.getName() + " takes quest #" + questId + " next." : qbot.getName() + ": " + why));
							}
							return true;
						}
						case "drop":
						{
							if (lab)
							{
								gm.sendMessage(qbot.getName() + " is a quest lab bot - //aibot questlab end removes the lab's bots.");
							}
							else
							{
								final String why = qbot.getQuest().gmDrop("GM " + gm.getName());
								gm.sendMessage(AiSocial.transliterate(why.isEmpty() ? qbot.getName() + " gives up its quest on the next quest tick (code GM)." : qbot.getName() + ": " + why));
							}
							return true;
						}
						case "reset":
						{
							qbot.getQuest().resetBans();
							gm.sendMessage(qbot.getName() + ": the quest pauses are lifted, the choice runs now.");
							return true;
						}
						default:
						{
							for (String line : qbot.getQuest().status())
							{
								gm.sendMessage(AiSocial.transliterate(qbot.getName() + " " + line));
							}
							for (String line : AiQuestLog.botLines(qbot.getName()))
							{
								gm.sendMessage(AiSocial.transliterate(line));
							}
							return true;
						}
					}
				}
				case "wipe":
				{
					if ((arg == null) || !arg.equalsIgnoreCase("confirm"))
					{
						gm.sendMessage("//aibot wipe confirm - DELETES every bot character (" + getBots().size() + " in the world) with level, items, warehouse and quests, moves their memory to data/aibots/archive, removes their Market lots. Keeps learned routes, traps, skills, chronicle, KB.");
						return true;
					}
					for (String line : wipe())
					{
						gm.sendMessage(line);
					}
					return true;
				}
				case "reload":
				{
					AiData.loadKb();
					AiNames.reload(); // ADR-0128: kb\nicknames.json (the bots in the world keep their names).
					AiTemper.reload(); // ADR-0038: kb\tempers.json (the tempers already chosen stay).
					AiPuppet.reloadDoubles(); // ADR-0038: the map of the epic doubles (the doubles and their names).
					AiPowers.load(); // ADR-0037: kb\powers.json (the catalog of powers).
					AiMultisell.dropGmPrices(); // ADR-0052: the live GM shop prices are read again (after //reload multisell of the core).
					AiWeb.init();
					AiLife.init();
					AiCursed.auraSync(); // Core 12.12: life.ini CursedAura changed - the holders' clients are told at once.
					AiGmShop.sync(); // G1a: life.ini GmShop - the GM shop NPCs out of / back into the world, the open windows closed.
					AiTraders.load(adenaRate()); // T1: traders.json edited by hand, the adena rate of Rates.ini.
					farmLevelGap(); // F1: the level gap rule of Rates.ini.
					AiBrain.setXpRate(org.l2jmobius.gameserver.config.RatesConfig.RATE_XP); // ADR-0107
					AiKb.loadAsync();
					gm.sendMessage("KB reloaded: " + AiData.getZones().size() + " hunting zones, tempers, epic doubles, powers; agent.ini, synonyms.txt and the tool KB are reloading in the background.");
					return true;
				}
				case "translit":
				{
					if (arg != null)
					{
						AiSocial.setTranslit(arg.equalsIgnoreCase("on"));
					}
					gm.sendMessage("Bot output transliteration (Cyrillic -> Latin): " + (AiSocial.isTranslit() ? "ON" : "OFF") + ". Use //aibot translit on|off");
					return true;
				}
				case "debug":
				{
					// //aibot debug [on|off|status|reload|bots <names|*>|cats <names|*>]
					final String rest = st.hasMoreTokens() ? st.nextToken("").trim() : "";
					switch (arg == null ? "status" : arg.toLowerCase())
					{
						case "on" -> AiDebugLog.setEnabled(true);
						case "off" -> AiDebugLog.setEnabled(false);
						case "reload" -> AiDebugLog.reload();
						case "bots" -> AiDebugLog.setBots(rest.isEmpty() ? "*" : rest);
						case "cats" -> AiDebugLog.setCategories(rest.isEmpty() ? "*" : rest);
						default ->
						{
						}
					}
					gm.sendMessage(AiDebugLog.status());
					gm.sendMessage("//aibot debug on|off|status|reload|bots <names|*>|cats <names|*>");
					return true;
				}
				case "kb":
				case "web":
				{
					// //aibot kb <text> - what the LLM tool "kb" answers; //aibot web <text> - the web search (runs in the background)
					final String rest = ((arg == null ? "" : arg) + (st.hasMoreTokens() ? st.nextToken("") : "")).trim();
					if (rest.isEmpty())
					{
						gm.sendMessage("Usage: //aibot kb <text> | //aibot web <text>");
						return true;
					}
					final boolean web = sub.equals("web");
					final Thread t = new Thread(() ->
					{
						final String answer = web ? AiWeb.search(gm.getName(), rest) : AiLore.lookup(rest, gm.getLevel(), gm.getX(), gm.getY(), AiTools.MAX_RESULT);
						for (String line : answer.split("\n"))
						{
							for (int i = 0; i < line.length(); i += 200)
							{
								gm.sendMessage(line.substring(i, Math.min(line.length(), i + 200)));
							}
						}
					}, "AiBot-" + sub);
					t.setDaemon(true);
					t.start();
					return true;
				}
				case "guide":
				{
					// //aibot guide <bot> [level|question] - what the LLM tool "guide" answers for this bot (its class guide)
					final AiBot bot = getBot(arg);
					if ((bot == null) || !bot.isSpawned())
					{
						gm.sendMessage("Usage: //aibot guide <online bot> [level]");
						return false;
					}
					final String rest = st.hasMoreTokens() ? st.nextToken("").trim() : "";
					final Player bp = bot.getPlayer();
					final String answer = AiLore.guide(AiSocial.classChain(bp), bp.getLevel(), rest);
					for (int i = 0; i < answer.length(); i += 200)
					{
						gm.sendMessage(answer.substring(i, Math.min(answer.length(), i + 200)));
					}
					return true;
				}
				case "bio":
				case "career":
				case "strategy":
				{
					final AiBot bot = getBot(arg);
					if ((bot == null) || !bot.isSpawned())
					{
						gm.sendMessage("Usage: //aibot " + sub + " <online bot>");
						return false;
					}
					final String text;
					if (sub.equals("bio"))
					{
						text = bot.getPersona().describe();
					}
					else if (sub.equals("career"))
					{
						final Player bp = bot.getPlayer();
						final AiCareer c = bot.getCareer();
						text = "Путь: " + c.pathText(bp) + "\nЦели:\n" + c.goalsText(bp) + "\nОси: route " + c.route() + ", risk " + c.risk() + " (zone level " + (c.levelBias() >= 0 ? "+" : "") + c.levelBias() + "), money " + c.money() + " (" + c.saveShare() + "% to the bank), profession " + c.professionMethod() + ", stance " + c.stance() + "; deaths/h " + c.deathsLastHour();
					}
					else
					{
						bot.getCareer().markDue();
						text = bot.getName() + " will reconsider the strategy within a minute or two (when the LLM is idle).";
					}
					for (String line : text.split("\n"))
					{
						for (int i = 0; i < line.length(); i += 200)
						{
							gm.sendMessage(line.substring(i, Math.min(line.length(), i + 200)));
						}
					}
					return true;
				}
				case "chronicle":
				{
					int n = 2;
					try
					{
						n = arg == null ? 2 : Math.max(1, Math.min(10, Integer.parseInt(arg)));
					}
					catch (NumberFormatException e)
					{
						// default
					}
					final List<AiChronicle.Chapter> chapters = AiChronicle.lastChapters(n);
					gm.sendMessage("Сага «" + AiChronicle.sagaTitle() + "»: " + chapters.size() + " глав(ы) показано, событий ждёт главы: " + AiChronicle.pending().size() + " (вес " + AiChronicle.pendingWeight() + ")");
					for (AiChronicle.Chapter c : chapters)
					{
						final String text = "Глава " + c.number() + ". " + c.title() + ": " + c.text();
						for (int i = 0; i < text.length(); i += 200)
						{
							gm.sendMessage(text.substring(i, Math.min(text.length(), i + 200)));
						}
					}
					return true;
				}
				case "talk":
				{
					final AiBot a = getBot(arg);
					final AiBot b = getBot(st.hasMoreTokens() ? st.nextToken() : null);
					if ((a == null) || (b == null) || !a.isSpawned() || !b.isSpawned() || (a == b))
					{
						gm.sendMessage("Usage: //aibot talk <bot> <other bot> (both online)");
						return false;
					}
					gm.sendMessage(startTalk(a, b));
					return true;
				}
				case "fight":
				{
					final AiBot bot = getBot(arg);
					final Player target = st.hasMoreTokens() ? World.getPlayer(st.nextToken()) : null;
					if ((bot == null) || !bot.isSpawned() || (target == null))
					{
						gm.sendMessage("Usage: //aibot fight <bot> <player or bot near it>");
						return false;
					}
					final String refused = bot.getCombat().requestFight(target, "по приказу свыше бросился на " + target.getName());
					gm.sendMessage(refused == null ? bot.getName() + " attacks " + target.getName() : bot.getName() + " refuses: " + refused);
					return true;
				}
				case "routes":
				{
					if ("clearbans".equalsIgnoreCase(arg))
					{
						AiLearned.clearBans();
						gm.sendMessage("All shared bans lifted.");
						return true;
					}
					if ("reload".equalsIgnoreCase(arg))
					{
						AiLearned.load();
						AiDisputed.load(); // Core 07.12 (user quiz 07.12).
					}
					gm.sendMessage("Learned routes: " + AiLearned.routeCount() + ", dead ends: " + AiLearned.problemCount() + " (data\\aibots\\route_problems.json), disputed: " + AiDisputed.count() + " (route_disputed.json)");
					for (String line : AiLearned.describeRoutes(10))
					{
						gm.sendMessage("  " + line);
					}
					final List<String> bans = AiLearned.describeBans();
					gm.sendMessage("Shared bans: " + bans.size());
					for (String line : bans)
					{
						gm.sendMessage("  " + line);
					}
					return true;
				}
				case "rdbg":
				{
					AiRouteDebug.command(gm, arg, st.hasMoreTokens() ? st.nextToken() : null); // U4a: in-game route debugger.
					return true;
				}
				case "map":
				{
					// U4: the route map editor (a page in a browser on the server's computer).
					if ("reload".equalsIgnoreCase(arg))
					{
						AiData.reloadRoutes();
						gm.sendMessage("Road graph reloaded with the edits: " + AiRoutes.describe());
					}
					final String url = AiMap.openInBrowser();
					gm.sendMessage(url.isEmpty() ? "The map editor is off (life.ini MapPort = 0, or the port is busy - see the server log)." : "Map editor: opening " + url + " in the browser of this computer (Alt+Tab out of the game). No window? Type the address into any browser. Edits: " + AiRoutes.edits().size() + ".");
					return true;
				}
				case "panel":
				{
					AiPanel.command(gm, command); // Core 06.11b: the GM window (bots, inventory, quests, effects, AI skills).
					return true;
				}
				case "skill":
				{
					// Core 06.11b: //aibot skill <bot> <words> - the same as the panel's "New AI skill".
					AiPanel.command(gm, "admin_aibot panel newskill " + command.replaceFirst("(?i)^\\s*admin_aibot\\s+skill\\s*", ""));
					return true;
				}
				case "raid":
				{
					// ADR-0058 (owner quiz 13.12): //aibot raid - the clan raids now; raid cancel <clan> - the members go their own way where they
					// stand (no town); raid other <clan> [boss name...] - the next fitting boss or the named one. <clan> - a name (any case) or an id.
					final String action = arg == null ? "list" : arg.toLowerCase();
					if (action.equals("list"))
					{
						final List<AiRaid.RaidRow> rows = AiRaid.raids();
						gm.sendMessage("Clan raids now: " + rows.size());
						for (AiRaid.RaidRow row : rows)
						{
							gm.sendMessage(AiRaid.rowText(row) + " [clan id " + row.clanId() + "]");
						}
						return true;
					}
					final String clanWord = st.hasMoreTokens() ? st.nextToken() : "";
					final String bossWord = st.hasMoreTokens() ? st.nextToken("").trim() : "";
					final int clanId = AiRaid.clanIdOf(clanWord);
					if (!action.equals("cancel") && !action.equals("other"))
					{
						gm.sendMessage("Usage: //aibot raid | raid cancel <clan> | raid other <clan> [boss name]");
						return false;
					}
					if (clanId <= 0)
					{
						gm.sendMessage("No clan '" + clanWord + "'. Usage: //aibot raid cancel <clan> | raid other <clan> [boss name] (a clan name or id)");
						return false;
					}
					final boolean cancel = action.equals("cancel");
					gm.sendMessage(AiRaid.orderText(cancel ? AiRaid.cancel(clanId, "ГМ") : AiRaid.switchBoss(clanId, bossWord, "ГМ"), cancel, clanId, bossWord));
					return true;
				}
				case "classes":
				{
					gm.sendMessage("Base classes (//aibot spawn): 0 Human Fighter, 10 Human Mystic, 18 Elf Fighter, 25 Elf Mystic, 31 Dark Elf Fighter, 38 Dark Elf Mystic, 44 Orc Fighter, 49 Orc Mystic, 53 Dwarf Fighter");
					gm.sendMessage("2nd professions (//aibot add): " + AiCareer.rosterText());
					return true;
				}
				default:
				{
					// Owner request 11.12: every command of the switch above, by topic (one chat line each - a long line is cut by the client).
					gm.sendMessage("//aibot - bots: spawn <name> [classId] | despawn <name>|all | add <2nd profession> [n] | roster [n] | mix | populate <n> | classes | list | goto <name> | recall <name> | wipe confirm");
					gm.sendMessage("//aibot - bots over time: dynamic <total> <max per batch> <hours> <min step minutes> [now] | dynamic status | dynamic stop");
					gm.sendMessage("//aibot - one bot: panel (GM window, Alt+B) | skill <bot> <skill in words> | bio <bot> | career <bot> | strategy <bot> | tactics <bot> | signs <bot> | guide <bot> [level] | talk <bot> <bot> | fight <bot> <player>");
					gm.sendMessage("//aibot - world: chronicle [n] | ssq [next|open] | routes [reload|clearbans] | rdbg | map [reload] | doorpacket classic|mobius | smiths | craftlab start|status|report|level <bot> <lv>|end confirm | clanlevel <0-8> | crestref");
					gm.sendMessage("//aibot - clan raids: raid | raid cancel <clan> | raid other <clan> [boss name]");
					gm.sendMessage("//aibot - quests: quest <bot> take <id>|drop|status|reset | questlab <id>|all|status|report|stop|end|clear");
					gm.sendMessage("//aibot - service: reload | translit on|off | debug on|off|status|reload|bots <names|*>|cats <names|*> | kb <text> | web <text>");
					return true;
				}
			}
		}

		@Override
		public String[] getCommandList()
		{
			return COMMANDS;
		}
	}

	public static AiBotManager getInstance()
	{
		return SingletonHolder.INSTANCE;
	}

	private static class SingletonHolder
	{
		protected static final AiBotManager INSTANCE = new AiBotManager();
	}
}
