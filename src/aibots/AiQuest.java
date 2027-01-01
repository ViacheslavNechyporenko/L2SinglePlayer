/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Quests and professions (R3): the bot takes quests like a player, walks the NPC dialogs itself, hunts quest monsters, brings
 * the items back, and changes its class at the village master with the quest's proof - or buys the profession when that is
 * cheaper for it. Part of the bot body (core calls allowed): the quest scripts are called through the same public Quest API
 * a player's click goes through (onTalk / onEvent / getHtm).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.data.SpawnTable;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.entity.spawns.Spawn;
import org.l2jmobius.gameserver.managers.ScriptManager;
import org.l2jmobius.gameserver.mechanics.script.Quest;
import org.l2jmobius.gameserver.mechanics.script.QuestState;

/**
 * Quest engine of one bot.
 * <ol>
 * <li><b>Data</b> - {@code kb\quest_plan.json} (kb_quest_plan.py): per quest the steps by cond from the client's journal
 * (talk to NPC / hunt items from monsters / kill monsters / ask the quest's NPCs), the dialog links that change the quest, and
 * the village master class changes (proof items, bypass event, masters).</li>
 * <li><b>Choice</b> ({@link #choose}) - a profession quest when the bot decided to earn its profession ({@link #prefersQuest});
 * otherwise the best quest for the level, race and class near the bot: value per minute, travel counted; one quest at a time.</li>
 * <li><b>Steps</b> ({@link #tick}) - far places are reached by AiHunt's travel (road / gatekeeper, {@link AiHunt#setQuestTarget});
 * talk = walk to the NPC and click through its dialog ({@link #dialog}); hunt/kill = AiHunt hunts the quest monsters until
 * the items are collected / the cond changes. A step that does nothing in {@value #STEP_TIMEOUT_MS} ms, an unreachable place or a
 * refused start bans the quest for this bot for {@value #BAN_MS} ms.</li>
 * <li><b>Profession</b> - with all proof items and the level: the nearest village master of the class change, the same event a
 * player's click sends ({@link #changeClass}).</li>
 * </ol>
 */
final class AiQuest
{
	private static final Logger LOGGER = Logger.getLogger(AiQuest.class.getName());
	/** Talk distance to an NPC. */
	private static final int NPC_INTERACT = 150;
	/** Beyond this the bot travels like to a hunting zone (road / gatekeeper); nearer it walks to the NPC itself. */
	private static final int NEAR_NPC = 1800;
	private static final int MEET_RANGE = 2500; // ADR-0137: the queue at the monster is up to 1 200 long (AiQuestQueue.REACH).
	private static final int NEAR_NPC_MARGIN = 900;
	/** Core 06.11b: the quest NPC the bot walks to by itself (within {@value #NEAR_NPC} + margin), 0 = none. */
	private int _nearNpc;
	private static final long CHOOSE_EVERY_MS = 60_000;
	private static final long STEP_TIMEOUT_MS = 25 * 60_000;
	private static final long QUEST_TIMEOUT_MS = 90 * 60_000;
	private static final long BAN_MS = 3 * 60 * 60_000;
	/**
	 * Core 07.11c: a start NPC refused the quest to this many different bots that met the plan's level / race / class - something the
	 * plan does not know is needed (a clan academy sponsor, an item from elsewhere): every bot skips the quest for {@value #REFUSED_BAN_MS}
	 * ms. 07.11: Hunt of the Black Lion (needs the Black Lion Mark), To Lead and Be Led / The Leader and the Follower (need a sponsor)
	 * were walked to by 29 bots one after another, each refused.
	 */
	private static final int REFUSED_BOTS = 2;
	private static final long REFUSED_BAN_MS = 24 * 60 * 60_000L;
	/** quest id -> names of the bots refused at the start (shared by every bot). */
	private static final Map<Integer, Set<String>> REFUSED = new ConcurrentHashMap<>();
	/** quest id -> until when every bot skips it. */
	private static final Map<Integer, Long> REFUSED_UNTIL = new ConcurrentHashMap<>();
	/** quest id -> the highest level of a refused bot (a bot above it may still try: the plan's minimum level may be wrong). */
	private static final Map<Integer, Integer> REFUSED_LEVEL = new ConcurrentHashMap<>();
	// ADR-0058 (owner quiz 13.12; run 12.12: 8 quests shut to all bots for 24 h, 53 bots dropped them at once): a quest is never shut
	// to everybody - the bots share the monsters like players do. A step several bots timed out at is only a log line for the developer
	// (AiQuestWork.noteStuck, the word TROUBLE); every bot keeps its own rules: timeout, rescue ladder, its own drop and pause (_banned).
	/** Core 07.11d: a start NPC's answer (would he give the quest to this bot) is kept this long, or until the bot's level changes. */
	private static final long OFFER_CACHE_MS = 10 * 60_000L;
	/** quest id -> [level, 1 = offered / 0 = refused, time] of {@link #offered}. */
	private final Map<Integer, long[]> _offers = new ConcurrentHashMap<>();
	/** Dialog links followed per talk (a player clicks 2-4). */
	private static final int MAX_CLICKS = 8;
	/** Quests whose start NPC is farther than this (walking cost incl. road) are not chosen. */
	private static final int MAX_START_WAY = 15_000; // R4-fix P2: was 30 000 (quests across the island, through the river).
	/** R4-fix P2: side quests take at most this share of the bot's time online; profession quests do not count. */
	private static final double MAX_QUEST_SHARE = 0.4;
	/**
	 * Core 06.11: quests at least this profitable (score = (value + 500) / minutes incl. the way) are done by every bot, whatever its
	 * character (career route) and the time share above - "a profitable quest is done, it pays" (user). 06.11 log: Bring Wolf Pelts
	 * 775, Into the City of Humans 398, Miner's Favor 180, Pleas of Pixies 175, Keen Claws 157; Nerupa's Request 70, Into the World 34.
	 */
	private static final double PROFIT_SCORE = 150;
	/** NG shot prices in the village shops (06.11 log: Soulshot: No Grade 7, Spiritshot: No Grade 15) - the value of beginner shots. */
	private static final int SOULSHOT_PRICE = 7;
	private static final int SPIRITSHOT_PRICE = 15;
	/**
	 * Quests that give the beginner shots only as the FIRST newbie reward (scripts: {@code NEWBIE_SHOTS_RECEIVED < 1}): 6000 SS /
	 * 3000 SpS on the first hand-in (Q257/260/265/273/293, level 6+). The level 9-12 race quests Q101-108 give theirs while the
	 * count is {@code < 2}: done first, they take the first reward and these give nothing - so these come first.
	 */
	private static final Set<Integer> FIRST_SHOT_QUESTS = Set.of(257, 260, 265, 273, 293);
	private static final Set<Integer> SECOND_SHOT_QUESTS = Set.of(101, 102, 103, 104, 105, 106, 107, 108);
	/** Open hunt steps (any of the items, handed in any time, repeatable): hand in at this many items (+1000 adena bonus at 10). */
	private static final int OPEN_HUNT_ITEMS = 10;
	/** Server variable of the newbie shot rewards a character got (PlayerVariables.NEWBIE_SHOTS_RECEIVED). */
	private static final String VAR_NEWBIE_SHOTS = "NEWBIE_SHOTS_RECEIVED";
	/** Walking cost units per minute (run speed ~120-130 units/s). */
	private static final double WAY_PER_MIN = 7000;
	/** Kills per minute of a bot (scorecard 29.10: 45 kills/h). */
	private static final double KILLS_PER_MIN = 0.75;
	/** Quest monsters may be this many levels above the bot (a party quest would kill it). */
	private static final int MOB_LEVEL_ABOVE = 5;
	private static final String VAR_DONE = "aibot_quests_done";
	/**
	 * Levels past the profession level after which a bot still without the proofs buys the profession. N1: was 4 - 31.10 night,
	 * 109 quests given up and 12 done; bots 21-28 still without a profession.
	 */
	/** Core 03.12 (user quiz 03.12: "up to 25 they strive for it with the quest; failed - buy it"): the quest from the profession level -1 up to +5 (was +2). */
	private static final int PROF_QUEST_GRACE = 5;
	/** Core 03.12: the profession quests start this many levels before the profession level (was 2: "at 19 the bot drops everything else"). */
	static final int PROF_QUEST_BEFORE = 1;
	/** Core 07.11: an NPC missing at its place this many times in a row drops the quest (and bans the NPC for every bot). */
	private static final int NOT_SPAWNED_DROP = 5;
	private final java.util.Map<Integer, Integer> _notSpawned = new java.util.concurrent.ConcurrentHashMap<>();
	private static final Pattern LINK = Pattern.compile("<a\\s+action=\"bypass\\s+(?:-h\\s+)?Script\\s+(\\S+)\\s+([^\"]+)\"[^>]*>(.*?)</a>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
	// Core 16.11d: + "stop collecting" (Q619 31538-10 ends the quest and drops the relics).
	private static final Pattern DECLINE = Pattern.compile("(?i)decline|refuse|no thanks|\\bquit|give up|abandon|not interested|reject|cancel|stop the quest|end the quest|stop collecting|want to stop");

	private final AiBot _bot;
	private volatile AiQuestPlan.Plan _active; // ADR-0059: volatile - the GM's force / status read it from another thread.
	private long _activeSince;
	private int _cond = -1;
	private long _condSince;
	private boolean _started;
	private boolean _openHandIn; // Core 06.11: on the way to hand in an open hunt step.
	private int _openTalks;
	private final Set<Integer> _asked = new HashSet<>(); // NPCs talked to in this cond.
	// ADR-0056 (run 12.12): the quest's items as the measure of progress, the kills by monster kind, the probe of the script's monsters.
	private final AiQuestWork.Probe _probe = new AiQuestWork.Probe();
	private final Map<Integer, Integer> _killsById = new ConcurrentHashMap<>();
	private final Map<Integer, Integer> _itemCounts = new HashMap<>();
	private final Map<Integer, Long> _crowdLogged = new HashMap<>();
	private List<Integer> _sigItems = List.of();
	private int _sigQuest;
	private long _itemSig;
	private boolean _itemSigSet;
	private int _lastAsked;
	private long _handInHave;
	private int _reasks;
	private volatile int _lastKillMob;
	private volatile long _lastKillAt;
	/** ADR-0056: an NPC gave / took a quest item with the cond unchanged - the other NPCs are asked again, at most this many times a cond. */
	private static final int REASKS_PER_COND = 6;
	private final Map<Integer, Long> _banned = new ConcurrentHashMap<>();
	private volatile long _isleUntil; // ADR-0138: the bot has left Devil's Isle - its quests there wait (set by the thread of the death).
	private volatile long _nextChoose; // ADR-0059: the GM's thread writes it too (force, unforce, resetBans).
	private volatile Boolean _profByQuest; // Decision for the current tier: earn (true) or buy (false); null = not decided.
	private volatile int _profTier = -1;
	private String _activity;
	// R4-fix P2: time spent on side quests vs time online.
	private long _lastTick;
	private long _onlineMs;
	private long _questMs;
	// R4-fix U7: the bot asked its party for help with the quest / the party agreed.
	private volatile boolean _partyQuest;
	private volatile String _partyAsked;
	// ADR-0059: the forced quest (the GM's "take" - strict false, the quest lab - strict true). The GM's thread sets these fields, the
	// bot's own tick applies them (the quest fields belong to the tick): a strict switch leaves the quest at hand, a GM drop gives it up.
	private volatile int _forced;
	private volatile boolean _forcedStrict;
	/** A strict forced quest was done / dropped / refused: the bot takes no other quest until {@link #unforce()}. */
	private volatile boolean _forcedOver;
	/** The GM's reason to drop the quest at hand, applied by the next tick; {@code null} = none. */
	private volatile String _gmDrop;
	/** The reason code of the problem the rescue ladder holds (its give-up drops the quest with it). */
	private String _rescueCode = AiQuestLog.CODE_OTHER;

	AiQuest(AiBot bot)
	{
		_bot = bot;
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String message)
	{
		AiDebugLog.log(_bot.getName(), "QUEST", message);
	}

	// ---------------------------------------------------------------- profession: earn or buy

	/** Class change the bot aims at for its current class (its branch, AiBrain.chooseNextClass), or {@code null}. */
	private AiQuestPlan.Change targetChange(Player player)
	{
		final PlayerClass current = player.getPlayerClass();
		final List<Integer> options = new ArrayList<>();
		for (PlayerClass next : current.getNextClasses())
		{
			options.add(next.getId());
		}
		final int chosen = AiBrain.chooseNextClass(options, _bot.getName());
		for (AiQuestPlan.Change c : AiQuestPlan.changes())
		{
			if ((c.from() == current.getId()) && (c.to() == chosen))
			{
				return c;
			}
		}
		return null;
	}

	private static boolean hasAll(Player player, int[] items)
	{
		for (int id : items)
		{
			if (player.getInventory().getInventoryItemCount(id, -1) < 1)
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * Owner quiz 18.12: the profession quests start at the level of the change's own proof quests that fit the class (KB quest_plan.json -
	 * the 2nd profession at 35 / 37 / 39), not {@value #PROF_QUEST_BEFORE} level before the profession: from 39 the bot never finished the
	 * three trials by +{@value #PROF_QUEST_GRACE} and bought the profession (run 17-18.12: 0 of 6 by quest). Never later than before.
	 */
	static int proofStart(AiQuestPlan.Change change, int classId)
	{
		int start = change.level() - PROF_QUEST_BEFORE;
		for (List<Integer> ids : change.quests().values())
		{
			for (int qid : ids)
			{
				final AiQuestPlan.Plan p = AiQuestPlan.get(qid);
				if ((p != null) && (p.classes().isEmpty() || p.classes().contains(classId)))
				{
					start = Math.min(start, p.min());
				}
			}
		}
		return start;
	}

	/** The level the bot's profession quests start at ({@link #proofStart(AiQuestPlan.Change, int)}); no change known - never. */
	int proofStart(Player player)
	{
		final AiQuestPlan.Change change = targetChange(player);
		return change == null ? Integer.MAX_VALUE : proofStart(change, player.getPlayerClass().getId());
	}

	/** Quests still needed for the proof items of a change (one per missing item, the first that fits the bot). */
	private List<AiQuestPlan.Plan> proofQuests(Player player, AiQuestPlan.Change change)
	{
		final List<AiQuestPlan.Plan> out = new ArrayList<>();
		for (int item : change.items())
		{
			if (player.getInventory().getInventoryItemCount(item, -1) > 0)
			{
				continue;
			}
			for (int qid : change.quests().getOrDefault(item, List.of()))
			{
				final AiQuestPlan.Plan p = AiQuestPlan.get(qid);
				if ((p != null) && (p.classes().isEmpty() || p.classes().contains(player.getPlayerClass().getId())) && !out.contains(p))
				{
					out.add(p);
					break;
				}
			}
		}
		return out;
	}

	/**
	 * Server rule C3: the 1st / 2nd profession is sold for 50 000 / 1 000 000 adena, or earned by the class quests (free, takes
	 * time). The bot earns it when it cannot pay (adena under fee + road reserve) or when the adena it would hunt in the quests'
	 * time is less than the fee; with all proofs already in the bag it never pays. Decided once per tier (logged with the numbers).
	 * @return {@code true} if AiReflex must not buy the profession
	 */
	/**
	 * A2 (owner quiz 14.12 evening): the decision {@link #prefersQuest} already made for the current tier - read only, no new decision (the
	 * planner's snapshot is built on other bots' threads too: AiGroup, AiCraftLab).
	 */
	boolean profByQuestNow()
	{
		final Player player = _bot.getPlayer();
		final Boolean decided = _profByQuest;
		return (player != null) && (decided != null) && decided && (_profTier == player.getPlayerClass().level());
	}

	boolean prefersQuest()
	{
		final Player player = _bot.getPlayer();
		if (player == null)
		{
			return false;
		}
		final int tier = player.getPlayerClass().level();
		// Core 03.12 (user quiz 03.12): no "the fee is in the bag - buy it" any more (Core 07.11) - the class quests first up to the
		// profession level +PROF_QUEST_GRACE whatever the bag holds, then the fee (saved for, the warehouse too: AiBrain.professionFund).
		// ADR-1001 (owner 28.12): the Class Manager closed - "buy it" is no way out: such a decision is made again and none of the
		// give-ups below turns the bot to the fee.
		final boolean sold = AiBrain.classManagerOpen();
		if ((tier == _profTier) && (_profByQuest != null) && (_profByQuest || sold))
		{
			if (sold && _profByQuest && (player.getLevel() >= (AiBrain.professionLevel(tier) + PROF_QUEST_GRACE)))
			{
				final AiQuestPlan.Change c = targetChange(player);
				if ((c == null) || !hasAll(player, c.items()))
				{
					_profByQuest = false; // Too long without the proofs: buy it.
					if (dbg())
					{
						dbg("PROFESSION: still no proof items at Lv " + player.getLevel() + " - buys it after all");
					}
				}
			}
			return _profByQuest;
		}
		final AiQuestPlan.Change change = targetChange(player);
		final int fee = AiBrain.professionFee(tier);
		boolean byQuest = false;
		String why;
		if ((change == null) || (fee < 0))
		{
			why = change == null ? "no class change data for " + player.getPlayerClass() : "tier " + tier + " is not sold";
		}
		else if (hasAll(player, change.items()))
		{
			byQuest = true;
			why = "has every proof item";
		}
		else if (!change.complete())
		{
			why = "a proof quest of " + change.to() + " is not in the plan";
		}
		else
		{
			double minutes = 0;
			for (AiQuestPlan.Plan p : proofQuests(player, change))
			{
				minutes += p.minutes();
			}
			final AiData.Zone zone = _bot.getHunt().currentZone();
			final double perMin = KILLS_PER_MIN * (zone == null ? 0 : AiData.zoneAdenaPerKill(zone.id()));
			final double lost = minutes * perMin;
			final int reserve = AiRoutes.travelReserve(player.getLevel(), player.getX(), player.getY(), player.getAdena());
			// Core 03.12 (user quiz 03.12: "from 19 the bot forgets every other quest and goes for the profession quest, up to 25 it strives
			// for it; failed - it buys it, saving the money"): the class quests first whatever the bag holds and whatever the career strategy;
			// at the profession level +PROF_QUEST_GRACE without the proofs - the fee (above). Was (Core 07.11): the fee in the bag - bought.
			byQuest = true;
			why = String.format("quests first (quiz 03.12): ~%.0f min x %.0f adena/min hunting = %.0f vs fee %d, adena %d (reserve %d); the fee from Lv %d", minutes, perMin, lost, fee, player.getAdena(), reserve, change.level() + PROF_QUEST_GRACE);
		}
		_profTier = tier;
		_profByQuest = byQuest;
		if (dbg())
		{
			dbg("PROFESSION " + player.getPlayerClass() + " -> " + (change == null ? "?" : PlayerClass.getPlayerClass(change.to())) + ": " + (byQuest ? "EARN by quest" : "BUY at the Class Manager") + " (" + why + ")");
		}
		if (byQuest && (change != null))
		{
			_bot.event("profession", "решил получить профессию " + PlayerClass.getPlayerClass(change.to()) + " квестом, а не покупать");
		}
		return byQuest;
	}

	/** The career strategy changed (AiCareer): the profession decision is made again. */
	void careerChanged()
	{
		_profTier = -1;
		_profByQuest = null;
		_nextChoose = 0;
	}

	/** Earn or buy the next profession, in words with numbers, for the strategy prompt (AiCareer). */
	String professionPlanText(Player player)
	{
		final int tier = player.getPlayerClass().level();
		final AiQuestPlan.Change change = targetChange(player);
		final int fee = AiBrain.professionFee(tier);
		if ((change != null) && !AiBrain.classManagerOpen())
		{
			return "Следующая профессия " + PlayerClass.getPlayerClass(change.to()) + " с " + change.level() + " уровня — только классовыми квестами: за адену профессии не продаются.";
		}
		if ((change == null) || (fee < 0))
		{
			return tier >= 2 ? "Следующая профессия — только квестами Саги с 76 уровня." : "Для следующей профессии нет данных.";
		}
		double minutes = 0;
		int quests = 0;
		for (AiQuestPlan.Plan p : proofQuests(player, change))
		{
			minutes += p.minutes();
			quests++;
		}
		return "Следующая профессия " + PlayerClass.getPlayerClass(change.to()) + " с " + change.level() + " уровня: " + (change.complete() ? quests + " поручений, ~" + Math.round(minutes) + " мин" : "квестами нельзя (нет плана)") + " или купить за " + fee + " адены (у тебя " + player.getAdena() + ").";
	}

	// ---------------------------------------------------------------- party (R4-fix U7)

	/** @return what the bot needs for its quest, for the question to the party ("квест «...»: добываешь ..."), or {@code null} */
	String partyRequest()
	{
		final AiQuestPlan.Plan plan = _active;
		final String activity = _activity;
		return (plan == null) || (activity == null) ? null : "квест «" + plan.name() + "» — " + activity.replaceFirst("^по квесту «[^»]*» ", "");
	}

	/** The bot asked {@code player} to help (AiBotManager); the chat prompt mentions it until he answers. */
	void askedParty(String player)
	{
		_partyAsked = player;
	}

	/** @return the player asked for help and not answered yet, or {@code null} */
	String partyAsked()
	{
		return _partyAsked;
	}

	/** The party agreed (plan step QUEST_TOGETHER): the quest goes on in the party. */
	void setPartyQuest(boolean on)
	{
		_partyQuest = on;
		_partyAsked = null;
	}

	/** ADR-0122: the step the bot is at; {@code collected} - the items of the hunt are in the bag. */
	record StepNow(AiQuestPlan.Plan plan, int cond, boolean hunt, boolean collected, String title)
	{
	}

	/** ADR-0122: the quest and the step now, {@code null} - no quest under way (read by other bots too: from the core's quest state). */
	StepNow stepNow()
	{
		final AiQuestPlan.Plan plan = _active;
		final Player player = _bot.getPlayer();
		final QuestState qs = (plan == null) || (player == null) ? null : player.getQuestState(plan.script());
		if ((qs == null) || !qs.isStarted())
		{
			return null;
		}
		final AiQuestPlan.Step step = plan.step(qs.getCond());
		final boolean hunt = (step != null) && ("hunt".equals(step.kind()) || "kill".equals(step.kind()) || "meet".equals(step.kind()));
		return new StepNow(plan, qs.getCond(), hunt, hunt && collected(player, step), step == null ? "" : step.title());
	}

	/** ADR-0122: the call for companions, heard by live players too (AiBot.helpTick shouts it); {@code null} - the call is over. */
	void callMates(String what)
	{
		_helpNeed = what;
		_helpNeedAt = System.currentTimeMillis();
		_helpTarget = null;
		_helpTargetName = null;
		_helpFee = 0;
		_helpGuide = false;
	}

	boolean isPartyQuest()
	{
		return _partyQuest;
	}

	// ---------------------------------------------------------------- tick

	/** @return what the bot does for a quest (chat persona), or {@code null} */
	String activity()
	{
		return _activity;
	}

	/**
	 * ADR-0146 (audit of the quest lab 27.12: "keep the reason of the stop and the last action apart; for a collection - the counters"):
	 * one line for the lab's log - what the bot was at: its action, the stage, the items of the step against the bag, why the hunt is blocked.
	 */
	String labNote(Player player)
	{
		final AiQuestPlan.Plan plan = _active;
		if ((plan == null) || (player == null))
		{
			return "no active quest";
		}
		final String act = _activity;
		final StringBuilder sb = new StringBuilder(act == null ? "no action" : act);
		AiQuestPlan.Step step = plan.step(_cond);
		if (step != null)
		{
			final List<AiQuestPlan.Stage> stages = step.more().stages();
			final int at = _stage;
			if ((at >= 0) && (at < stages.size()))
			{
				sb.append("; stage ").append(at + 1).append('/').append(stages.size()).append(" - ").append(stages.get(at).name());
				step = stages.get(at).step();
			}
			if (!step.items().isEmpty())
			{
				sb.append("; items ").append(needText(player, step));
			}
		}
		final String blocked = _bot.getHunt().questBlockReason();
		if (!blocked.isEmpty())
		{
			sb.append("; blocked: ").append(blocked);
		}
		return sb.append("; ").append((System.currentTimeMillis() - _condSince) / 60_000).append(" min at this step").toString();
	}

	/** Core 06.11b (GM panel): the quest the engine works on now - "#402 «Path to a Human Knight», cond 3: ...", or "". */
	String panelText()
	{
		final AiQuestPlan.Plan plan = _active;
		if (plan == null)
		{
			return "";
		}
		final String act = _activity;
		return "#" + plan.id() + " «" + plan.name() + "», cond " + _cond + ((act == null) || act.isEmpty() ? "" : ": " + act);
	}

	/** Core 06.11b (GM panel): the help the bot waits for with a quest, or "". */
	String panelHelp()
	{
		final String need = helpNeed();
		return need == null ? "" : need;
	}

	/**
	 * HUNT mode, before hunting (AiGoals). Returns {@code true} while the quest engine walks / talks itself; {@code false} lets
	 * AiHunt run - with the quest place set it travels there or hunts the quest monsters.
	 */
	boolean tick()
	{
		final Player player = _bot.getPlayer();
		final long now = System.currentTimeMillis();
		final long dt = _lastTick == 0 ? 0 : Math.min(10_000, now - _lastTick);
		_lastTick = now;
		requests();
		_onlineMs += dt;
		if ((_active != null) && !_active.kinds().contains("prof1") && !_active.kinds().contains("prof2"))
		{
			_questMs += dt;
		}
		if ((player != null) && !player.isInParty())
		{
			_partyQuest = false;
			_partyAsked = null;
		}
		// ADR-0059: a strict forced quest (the quest lab) knows no pause - AiCoach's weaker monsters first do not hold it.
		if ((player != null) && (_active != null) && ((player.getKarma() > 0) || (!strictOn(_active) && isPaused(player))))
		{
			// R4-fix2b: AiCoach sent the bot to weaker monsters after deaths at the quest place - the quest waits, its timers too.
			// Core 16.11: and while the name is red (no gatekeepers, no towns) - the karma is washed on monsters first (AiHunt.karmaHunt).
			_activeSince += dt;
			_condSince += dt;
			_bot.getHunt().setQuestTarget(null, null, false);
			_activity = "квест «" + _active.name() + "» подождёт: " + (player.getKarma() > 0 ? "отмываю карму на мобах" : "подкачиваюсь и подзарабатываю на мобах послабее");
			return false;
		}
		if ((player != null) && player.isInParty() && !_partyQuest && (_active != null))
		{
			// U7: a party invitation does not end the quest - its timers wait until the bot is on its own again (or the party helps).
			_activeSince += dt;
			_condSince += dt;
			// Core 15.11 (15.11 02:50: Kalus, Bladedancer leading a party, flew to the quest place "start of the road to Rafforty" at the
			// Frozen Labyrinth and stood there 7+ min with his party member - the quest engine waits in a party, but the hunt kept its
			// travel-only quest place): the party hunts a real zone; the quest place comes back when the bot is on its own.
			_bot.getHunt().setQuestTarget(null, null, false);
		}
		if ((player != null) && !strictOn(_active) && _bot.getGroup().waitsForParty(player) && !AiQuestMates.callsInTown(_bot, player))
		{
			// ADR-0130: in town, at a hunt of the profession quest, she goes on to AiQuestMates.holds and calls - before it she stood there silent.
			// ADR-0114: a Shillien Elder without a party goes alone only for her profession - the other quests wait, their timers too.
			_activeSince += dt;
			_condSince += dt;
			_bot.getHunt().setQuestTarget(null, null, false);
			return false;
		}
		if ((player == null) || player.isDead() || player.isTeleporting() || (player.isInParty() && !_partyQuest) || AiQuestPlan.all().isEmpty() || (player.getKarma() > 0))
		{
			return false; // Core 16.11: no quest (no profession run, no new quest) with a red name.
		}
		try
		{
			if ((_active != null) && _bot.getHunt().inQueue())
			{
				_activeSince += dt; // ADR-0131: the queue for the only monster of the step is not a stuck quest.
				_condSince += dt;
			}
			_visitMs += dt; // ADR-1010: the fights at the quest belong to the visit.
			if (_bot.isUnderAttack())
			{
				return false; // Fight first (AiHunt).
			}
			if (profession(player))
			{
				return true;
			}
			if ((_forced == 0) && (AiFarm.holds(_bot.getName(), now) || AiFarmPack.inPack(player)) && (proofPick(player) == null) && ((_active == null) || (!_active.kinds().contains("prof1") && !_active.kinds().contains("prof2"))))
			{
				// ADR-1006 (owner quiz 30.12: a hunt for an item is interrupted by "the profession quest", not by an ordinary one - 68 sessions
				// of a night ended by a quest's place): while the farm session is alive the ordinary quest waits, its clocks with it.
				if (_active != null)
				{
					_activeSince += dt;
					_condSince += dt;
					_visitMs -= dt;
				}
				return false;
			}
			if (AiQuestMates.holds(_bot, player))
			{
				// ADR-0122 (user 25.12): died 3-4 times alone at the quest of the 2nd profession - calls for companions in town, the timers wait.
				_activeSince += dt;
				_condSince += dt;
				_activity = "квест «" + _active.name() + "»: ищешь спутников, один не прошёл";
				if (player.isAutoPlaying())
				{
					_bot.setHunting(false);
				}
				return true;
			}
			if ((_active != null) && _bot.getRescue().holds())
			{
				// Core 06.11: the quest is stuck and being rescued (scout / money / the model / later) instead of dropped.
				switch (_bot.getRescue().tick(player))
				{
					case MOVING:
					{
						_activity = _bot.getRescue().activity();
						return true;
					}
					case WAITING:
					{
						_activity = _bot.getRescue().activity();
						_activeSince += dt;
						_condSince += dt;
						_questMs -= dt; // Waiting is hunting, not quest time.
						_bot.getHunt().setQuestTarget(null, null, false);
						return false;
					}
					case GIVE_UP:
					{
						drop("перепробовал" + _bot.getPersona().g("", "а") + " всё, что мог", "rescue ladder exhausted", _rescueCode);
						return false;
					}
					default:
					{
						_activeSince = System.currentTimeMillis();
						_condSince = _activeSince;
						_asked.clear();
						_cond = -1;
						if (dbg())
						{
							dbg("QUEST #" + _active.id() + " " + _active.name() + ": rescue says try again");
						}
						break;
					}
				}
			}
			if ((_active != null) && (_forced != _active.id()) && isleWaits(_active))
			{
				_bot.event("quest", "откладываю квест «" + _active.name() + "» на час - на острове меня убивают");
				if (dbg())
				{
					dbg("QUEST #" + _active.id() + " " + _active.name() + ": put aside - the bot has left Devil's Isle for " + ((_isleUntil - System.currentTimeMillis()) / 60_000) + " min");
				}
				end();
				_bot.getHunt().setQuestTarget(null, null, false);
			}
			if ((_active != null) && !strictOn(_active) && !_active.kinds().contains("prof1") && !_active.kinds().contains("prof2") && (proofPick(player) != null))
			{
				// Core 03.12 (user quiz 03.12): from the profession level -1 every other quest waits - the profession quest now.
				// ADR-0059: not a strict forced quest (the quest lab); the GM's "take" gives way to it (and is no longer forced).
				_bot.event("quest", "откладываю квест «" + _active.name() + "» - сначала профессия");
				if (dbg())
				{
					dbg("QUEST #" + _active.id() + " " + _active.name() + ": put aside - the profession quest comes first (Lv " + player.getLevel() + ")" + (_forced == _active.id() ? ", no longer forced" : ""));
				}
				if (_forced == _active.id())
				{
					_forced = 0;
				}
				end();
			}
			if (_active == null)
			{
				_activity = null;
				final AiQuestPlan.Plan forcedPlan = forcedPick();
				if ((forcedPlan == null) && (_forced > 0) && _forcedStrict)
				{
					_bot.getHunt().setQuestTarget(null, null, false);
					return false; // ADR-0059: the strict forced quest is over - this bot takes no other quest until it is unforced.
				}
				if (forcedPlan != null)
				{
					_active = forcedPlan; // ADR-0059: past choose() - no level / class / pause / crowd / way filter.
					_nextChoose = System.currentTimeMillis() + CHOOSE_EVERY_MS;
					if (dbg())
					{
						dbg("FORCED quest #" + forcedPlan.id() + " " + forcedPlan.name() + (_forcedStrict ? " (strict: only this quest)" : " (next quest)"));
					}
				}
				else
				{
					if (System.currentTimeMillis() < _nextChoose)
					{
						return false;
					}
					_nextChoose = System.currentTimeMillis() + CHOOSE_EVERY_MS;
					_active = choose(player);
					if (_active == null)
					{
						_bot.getHunt().setQuestTarget(null, null, false);
						return false;
					}
				}
				_activeSince = System.currentTimeMillis();
				_cond = -1;
				_started = false;
				_asked.clear();
				newVisit(player);
			}
			return work(player, _active);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBot: quest tick failed for " + _bot.getName(), e);
			if (_active != null)
			{
				drop("ошибка в квесте", "exception " + e, AiQuestLog.CODE_OTHER);
			}
			return false;
		}
	}

	private void newVisit(Player player)
	{
		final AiData.RecipeQuest q = AiData.getRecipeQuest(_active.id());
		_visitMs = 0;
		_visitCount = q == null ? 0 : AiRecipeQuest.count(q, player);
		_visitGained = false;
		_visitCalled = false;
		if (_active.id() == _suggested)
		{
			_suggested = 0;
		}
	}

	private boolean work(Player player, AiQuestPlan.Plan plan)
	{
		final QuestState qs = player.getQuestState(plan.script());
		if ((qs != null) && qs.isCompleted())
		{
			finished(player, plan);
			return false;
		}
		if ((qs == null) || !qs.isStarted())
		{
			if (_started)
			{
				finished(player, plan); // A repeatable quest exits with its state removed.
				return false;
			}
			_activity = "идёшь взять квест «" + plan.name() + "» у " + plan.startName();
			return talkTo(player, plan, plan.startNpc(), plan.startXyz(), "взять квест");
		}
		_started = true;
		final long now = System.currentTimeMillis();
		final int cond = qs.getCond();
		if (cond != _cond)
		{
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + ": cond " + _cond + " -> " + cond + (plan.step(cond) == null ? " (no journal step)" : " - " + plan.step(cond).kind() + " " + plan.step(cond).title()));
			}
			if (_cond > 0)
			{
				_bot.event("quest", "квест «" + plan.name() + "»: шаг " + cond);
				passed(plan.id(), _cond, now);
				AiAgentGuides.passed(_bot.getName(), plan.id(), _cond); // ADR-0095: a corrected step that worked is proven by this bot.
				journal(plan, AiQuestLog.Ev.COND, cond, "", "cond " + _cond + " -> " + cond);
			}
			_visitGained |= _cond > 0;
			_cond = cond;
			_condSince = now;
			_asked.clear();
			_probe.reset();
			_reasks = 0;
			_stage = -1;
			_placeMisses = 0;
			_huntMobs = null;
			scriptOver();
		}
		progress(player, plan, now);
		final AiData.RecipeQuest recipe = AiData.getRecipeQuest(plan.id());
		if (recipe != null)
		{
			final Boolean done = recipeQuest(player, plan, recipe, cond, now);
			if (done != null)
			{
				return done;
			}
		}
		// ADR-1010: the hunt of a recipe quest has visits instead of these clocks (Q647 given up 21 times in a night while the bot was away on
		// calls); its talk steps keep them.
		final AiQuestPlan.Step journal = AiAgentGuides.step(_bot.getName(), plan, cond);
		final boolean clocks = (recipe == null) || (_forced == plan.id()) || (journal == null) || !"hunt".equals(journal.kind());
		if (clocks && AiQuestWork.timedOut(now - _condSince, now - _activeSince, STEP_TIMEOUT_MS, AiQuestWork.questLimit(plan.minutes(), QUEST_TIMEOUT_MS)))
		{
			journal(plan, AiQuestLog.Ev.TIMEOUT, cond, AiQuestLog.CODE_TIMEOUT, (now - _condSince) >= STEP_TIMEOUT_MS ? "step " + ((now - _condSince) / 60_000) + " min" : "quest " + ((now - _activeSince) / 60_000) + " min");
			rescueOrDrop(AiRescue.Kind.CONFUSED, "слишком долго не выходит шаг " + cond, "timeout at cond " + cond, AiQuestLog.CODE_TIMEOUT);
			return false;
		}
		final AiAgentGuides.Fix fix = AiAgentGuides.fix(_bot.getName(), plan.id(), cond); // ADR-0095: what the agent has found out about this step.
		if ((fix != null) && !fix.run().isEmpty() && script(plan, fix.run()))
		{
			_activity = "по квесту «" + plan.name() + "» делаешь по гайду: " + (fix.text().isEmpty() ? "шаг " + cond : fix.text());
			return true;
		}
		if ((fix != null) && (fix.equip() > 0) && !_questGear && (player.getInventory().getInventoryItemCount(fix.equip(), -1) > 0))
		{
			_questGear = true;
			final AiKb.Item weapon = AiKb.getItem(fix.equip());
			final String worn = weapon == null ? "no such item" : AiAct.equip(_bot, weapon.name());
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + ": the guide's weapon " + fix.equip() + " - " + worn);
			}
		}
		AiQuestPlan.Step step = AiAgentGuides.step(_bot.getName(), plan, cond);
		if (step == null)
		{
			step = new AiQuestPlan.Step(cond, "ask", 0, null, List.of(), Set.of(), new int[0][], "", 0);
		}
		// ADR-0145: a cond of several chains - the stage the bag asks for now; then the weapon the script counts the kill with.
		final AiQuestPlan.Stage stage = stageNow(player, plan, step, now);
		if (stage != null)
		{
			if (!stage.run().isEmpty())
			{
				return stageRun(plan, stage);
			}
			if (stage.make() > 0)
			{
				return stageMake(player, plan, stage, now);
			}
			if (stage.buy() != null)
			{
				return stageMarket(player, plan, stage, now);
			}
			if (stage.quests() != null)
			{
				return stageQuests(player, plan, stage);
			}
			step = stage.step();
		}
		questWeapon(player, plan, step);
		if (_probe.mob() != 0)
		{
			return probeHunt(player, plan);
		}
		switch (step.kind())
		{
			case "talk":
			{
				_activity = "по квесту «" + plan.name() + "» идёшь к NPC (" + step.title() + ")";
				if (!_asked.contains(step.npc()))
				{
					final int[] at = (stage == null) || (stage.places().length == 0) ? step.xyz() : placeOf(player, stage, step);
					if (at == null)
					{
						drop("не нашёл нужного NPC ни в одном из его мест", "roaming NPC " + step.npc() + " was at none of its " + stage.places().length + " places (" + AiQuestWork.PLACE_ROUNDS + " rounds)", AiQuestLog.CODE_OTHER);
						return false;
					}
					return talkTo(player, plan, step.npc(), at, stage == null ? step.title() : stage.name());
				}
				return ask(player, plan); // Talked to him and nothing changed: the other NPCs of the quest.
			}
			case "hunt":
			{
				if (openHunt(plan, step))
				{
					return openHunt(player, plan, step);
				}
				if (collected(player, step))
				{
					final AiQuestPlan.Step back = step.npc() > 0 ? step : plan.nextTalk(cond);
					_activity = "по квесту «" + plan.name() + "» несёшь добытое";
					if ((back != null) && !_asked.contains(back.npc()))
					{
						return talkTo(player, plan, back.npc(), back.npc() == step.npc() ? npcXyz(plan, back.npc()) : back.xyz(), "отдать " + step.items().get(0).name());
					}
					return ask(player, plan);
				}
				_activity = "по квесту «" + plan.name() + "» (шаг: " + step.title() + ") добываешь " + needText(player, step) + targetText(step);
				return huntFor(player, plan, step);
			}
			case "kill":
			{
				_activity = "по квесту «" + plan.name() + "» (шаг: " + step.title() + ") охотишься" + targetText(step);
				return huntFor(player, plan, step);
			}
			case "meet":
			{
				_activity = "по квесту «" + plan.name() + "» (шаг: " + step.title() + ") ждёшь NPC, который появится, когда моб убит" + targetText(step);
				return meet(player, plan, step);
			}
			default:
			{
				_activity = "по квесту «" + plan.name() + "» расспрашиваешь NPC";
				return ask(player, plan);
			}
		}
	}

	// ---------------------------------------------------------------- ADR-0095: the steps of the agent's guide the plan has no words for

	private static final long SCRIPT_AGAIN_MS = 60_000;
	private static final int SCRIPT_TRIES = 3;
	private AiAgentRun _script;
	private int _scriptTries;
	private long _scriptEnded;
	private boolean _scriptBusy;
	private boolean _questGear;
	private int _met; // ADR-0137: the object id of the NPC of a "meet" step already talked to (each kill brings a new one).
	private int _stage = -1; // ADR-0145: the stage of the cond the bot is at, -1 - none.
	private int _placeMisses; // ADR-0145: the places of a roaming NPC found empty in this stage.
	private long _weaponTried; // ADR-0145: when the quest weapon was last put on (not every tick).
	/** ADR-0145: a monster the quest weapon is for is "in sight" within this distance. */
	private static final int QUEST_WEAPON_RANGE = 1500;
	private static final long QUEST_WEAPON_AGAIN_MS = 10_000;

	// ---------------------------------------------------------------- ADR-0145: stages of a cond, the quest weapon, a roaming NPC

	/**
	 * Quest lab 27.12 (Q216 cond 5, Q221 cond 1: the script keeps the cond while the items go from NPC to NPC - the bot talked to the
	 * NPC of the plan and walked round the others): the stage whose items fit the bag. A new stage is progress: the step timer starts
	 * again, every NPC may be talked to again, the hunt gets a new place.
	 * @return the stage, {@code null} - the step itself
	 */
	private AiQuestPlan.Stage stageNow(Player player, AiQuestPlan.Plan plan, AiQuestPlan.Step step, long now)
	{
		final List<AiQuestPlan.Stage> stages = step.more().stages();
		final int at = AiQuestWork.stage(stages, id -> (int) Math.min(Integer.MAX_VALUE, player.getInventory().getInventoryItemCount(id, -1)));
		if (at != _stage)
		{
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + ": cond " + step.cond() + " stage " + (at < 0 ? "none (the step itself)" : (at + 1) + "/" + stages.size() + " - " + stages.get(at).name()));
			}
			_stage = at;
			_condSince = now;
			_asked.clear();
			_placeMisses = 0;
			_makeFails = 0;
			_marketSince = 0;
			scriptOver();
			_bot.getHunt().setQuestTarget(null, null, false);
		}
		return at < 0 ? null : stages.get(at);
	}

	/** A stage of commands (a purchase): done like the commands of a guide; they changed nothing in every try - the quest is left. */
	private boolean stageRun(AiQuestPlan.Plan plan, AiQuestPlan.Stage stage)
	{
		_activity = "по квесту «" + plan.name() + "» делаешь: " + stage.name();
		if (script(plan, stage.run()))
		{
			return true;
		}
		if ((_scriptTries >= SCRIPT_TRIES) && ((System.currentTimeMillis() - _scriptEnded) >= SCRIPT_AGAIN_MS))
		{
			rescueOrDrop(AiRescue.Kind.CONFUSED, "не вышло: " + stage.name(), "the commands of stage '" + stage.name() + "' changed nothing in " + SCRIPT_TRIES + " tries", AiQuestLog.CODE_STUCK_STEP);
		}
		return false;
	}

	/** ADR-0146: {item, count} the quest wants from the Market right now, fresh until {@link #_marketNeedUntil} ({@link #marketNeeds}). */
	private volatile int[] _marketNeed;
	private volatile long _marketNeedUntil;
	private long _marketSince; // When the Market stage began (0 - not in one).
	/** ADR-0146: a Market stage waits this long for a seller, then the quest is left. */
	private static final long MARKET_WAIT_MS = 2 * 60 * 60_000L;
	private static final long MARKET_FRESH_MS = 60_000;

	/**
	 * ADR-0146 (owner quiz 28.12, Q221: 100 Animal Skin for Maryse - "it can simply be bought on the market"): a stage whose item no NPC
	 * sells. The bot says what it lacks ({@link #marketNeeds}; AiBazaarBot takes the lots and posts an order) and lives on - hunts by its
	 * level; the step timer waits. No seller in {@value #MARKET_WAIT_MS} ms - the quest is left.
	 */
	private boolean stageMarket(Player player, AiQuestPlan.Plan plan, AiQuestPlan.Stage stage, long now)
	{
		final int held = (int) Math.min(Integer.MAX_VALUE, player.getInventory().getInventoryItemCount(stage.buy()[0], -1));
		final int[] need = AiQuestWork.marketNeed(stage.buy(), held);
		_bot.getHunt().setQuestTarget(null, null, false);
		if (need == null)
		{
			return false; // Enough in the bag: the next stage takes over on the next tick (its "have" names the count).
		}
		if (_marketSince == 0)
		{
			_marketSince = now;
			_bot.getBazaar().lookSoon();
			_bot.event("quest", "квест «" + plan.name() + "»: " + stage.name() + " - куплю на рынке (" + need[1] + " шт.), пока охочусь");
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + ": stage '" + stage.name() + "' - " + need[1] + " of item " + need[0] + " from the Market, the bot hunts meanwhile");
			}
		}
		if ((now - _marketSince) > MARKET_WAIT_MS)
		{
			_marketNeed = null;
			rescueOrDrop(AiRescue.Kind.CONFUSED, "на рынке так и не продали: " + stage.name(), "stage '" + stage.name() + "': no seller on the Market in " + (MARKET_WAIT_MS / 60_000) + " min, still " + need[1] + " of " + need[0] + " short", AiQuestLog.CODE_STUCK_STEP);
			return false;
		}
		_marketNeed = need;
		_marketNeedUntil = now + MARKET_FRESH_MS;
		_condSince = now; // Waiting for a seller is not a stuck step.
		_activity = "по квесту «" + plan.name() + "» ждёшь товар с рынка: " + stage.name() + " (не хватает " + need[1] + ")";
		return false;
	}

	private volatile int _resume; // ADR-0147: the quest that waits for the one taken inside it (0 - none).

	/**
	 * ADR-0147 (owner 28.12: "the ears quest and the other accessories"): a stage whose item is the reward of another quest that its NPC
	 * gives only now (Q37 cond 6: the cloth, the jewels and the sewing kit by Q34 - Q36; cond 7: the shoes by Q33). This quest is put
	 * aside as it stands - the game keeps its cond - and the next of those quests is taken as the "next quest"; when it is done the bot
	 * comes back here ({@link #finished}). None of them is open to the bot - this quest is left. The quest lab (a strict forced quest)
	 * never comes here: its bot holds the rewards from its creation.
	 */
	private boolean stageQuests(Player player, AiQuestPlan.Plan plan, AiQuestPlan.Stage stage)
	{
		_bot.getHunt().setQuestTarget(null, null, false);
		if (_forcedStrict)
		{
			_activity = "по квесту «" + plan.name() + "» нужно: " + stage.name();
			return false;
		}
		final Set<Integer> closed = new HashSet<>(_banned.keySet());
		for (int id : stage.quests())
		{
			final AiQuestPlan.Plan q = AiQuestPlan.get(id);
			final QuestState qs = q == null ? null : player.getQuestState(q.script());
			if ((q == null) || ((qs != null) && qs.isCompleted()))
			{
				closed.add(id);
			}
		}
		final int next = AiQuestWork.nextInside(stage.quests(), closed);
		if (next == 0)
		{
			drop("не выходит: " + stage.name(), "stage '" + stage.name() + "': no quest of " + Arrays.toString(stage.quests()) + " is open to the bot", AiQuestLog.CODE_OTHER);
			return false;
		}
		final AiQuestPlan.Plan sub = AiQuestPlan.get(next);
		_bot.event("quest", "квест «" + plan.name() + "»: " + stage.name() + " - сначала квест «" + sub.name() + "»");
		if (dbg())
		{
			dbg("QUEST #" + plan.id() + " " + plan.name() + ": stage '" + stage.name() + "' - put aside at cond " + _cond + " for quest #" + sub.id() + " " + sub.name());
		}
		end();
		_resume = plan.id();
		_forcedOver = false;
		_forcedStrict = false;
		_forced = next; // Last: the tick reads _forced first.
		return false;
	}

	/** ADR-0146: what the active quest wants from the Market now (item -> count), for AiBazaarBot; empty - nothing. */
	Map<Integer, Integer> marketNeeds()
	{
		final int[] need = _marketNeed;
		return (need == null) || (System.currentTimeMillis() > _marketNeedUntil) ? Map.of() : Map.of(need[0], need[1]);
	}

	private Set<Integer> _huntMobs; // ADR-0146: the monsters of the items still missing the hunt was last sent to (huntFor).
	private long _makeAt; // ADR-0146: when the next piece may be made.
	private int _makeFails;
	private static final long MAKE_NEXT_MS = 3_000;
	private static final long MAKE_AGAIN_MS = 30_000;
	/** ADR-0146: so many tries in a row gave nothing ({@value #MAKE_AGAIN_MS} ms apart, the bot sits for its MP) - the quest is left. */
	private static final int MAKE_TRIES = 12;

	/**
	 * ADR-0146: a stage of the bot's own craft (Q216 cond 6, Q221 cond 8) - a piece every {@value #MAKE_NEXT_MS} ms while the stage holds
	 * (the materials are in the bag). A try that gave nothing: the bot sits (100 MP a piece) and tries again later.
	 */
	private boolean stageMake(Player player, AiQuestPlan.Plan plan, AiQuestPlan.Stage stage, long now)
	{
		_activity = "по квесту «" + plan.name() + "» делаешь по рецепту: " + stage.name();
		_bot.getHunt().setQuestTarget(null, null, false);
		_bot.getHunt().setHunting(false);
		if (now < _makeAt)
		{
			return true;
		}
		final String said = AiAct.makeByRecipe(_bot, stage.make());
		final boolean made = said.startsWith("сделал");
		if (dbg())
		{
			dbg("QUEST #" + plan.id() + " " + plan.name() + ": stage '" + stage.name() + "' - " + said + (made ? "" : " (" + (_makeFails + 1) + "/" + MAKE_TRIES + ")"));
		}
		if (made)
		{
			_makeFails = 0;
			_makeAt = now + MAKE_NEXT_MS;
			_bot.stand();
			return true;
		}
		_makeAt = now + MAKE_AGAIN_MS;
		if (++_makeFails >= MAKE_TRIES)
		{
			rescueOrDrop(AiRescue.Kind.CONFUSED, "не вышло сделать по рецепту: " + stage.name(), "stage '" + stage.name() + "': " + said, AiQuestLog.CODE_STUCK_STEP);
			return false;
		}
		if (!player.isInCombat())
		{
			_bot.sit();
		}
		return true;
	}

	/**
	 * The weapon the script counts a kill with (Q212 cond 2: Knight's Tear only when the Spirit of Sir Herod dies by the Old Knight Sword
	 * in the right hand; the bot killed the spirit with its own sword and the step timed out). For monsters the script brings - taken
	 * while one of them is in sight and put away after; otherwise held for the whole step ({@link #scriptOver} puts the own things on).
	 */
	private void questWeapon(Player player, AiQuestPlan.Plan plan, AiQuestPlan.Step step)
	{
		final int weapon = step.more().equip();
		if ((weapon <= 0) || (player.getInventory().getInventoryItemCount(weapon, -1) <= 0))
		{
			return;
		}
		final Set<Integer> rare = step.more().equipFor();
		final boolean due = rare.isEmpty() || (World.getNearestVisibleObjectInRange(player, Monster.class, QUEST_WEAPON_RANGE, m -> rare.contains(m.getId()) && !m.isAlikeDead()) != null);
		final Item hand = player.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		final boolean worn = (hand != null) && (hand.getId() == weapon);
		final long now = System.currentTimeMillis();
		if (due && !worn && ((now - _weaponTried) >= QUEST_WEAPON_AGAIN_MS))
		{
			_weaponTried = now;
			_questGear = true;
			final AiKb.Item known = AiKb.getItem(weapon);
			final String said = known == null ? "no such item" : AiAct.equip(_bot, known.name());
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + ": the weapon of cond " + step.cond() + " (" + weapon + ") - " + said);
			}
		}
		else if (!due && worn && _questGear)
		{
			_questGear = false;
			_bot.gearAgain();
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + ": the weapon of cond " + step.cond() + " (" + weapon + ") put away - none of " + rare + " in sight");
			}
		}
	}

	/**
	 * An NPC a script moves about (Q221: Toma stands at one of three places and is moved every 30 minutes): seen near - he is there;
	 * else the next place not found empty yet.
	 * @return where to go, {@code null} - every place was tried {@link AiQuestWork#PLACE_ROUNDS} times
	 */
	private int[] placeOf(Player player, AiQuestPlan.Stage stage, AiQuestPlan.Step step)
	{
		final Npc seen = World.getNearestVisibleObjectInRange(player, Npc.class, NEAR_NPC + 1500, n -> n.getId() == step.npc());
		if (seen != null)
		{
			return new int[]
			{
				seen.getX(),
				seen.getY(),
				seen.getZ()
			};
		}
		final int[][] places = stage.places();
		int at = AiQuestWork.place(places.length, _placeMisses);
		if ((at >= 0) && (Math.hypot(places[at][0] - player.getX(), places[at][1] - player.getY()) <= NEAR_NPC))
		{
			_placeMisses++;
			if (dbg())
			{
				dbg("QUEST: cond " + _cond + ", NPC " + step.npc() + " is not at " + places[at][0] + "," + places[at][1] + " (" + _placeMisses + ") - the next place");
			}
			_bot.getHunt().setQuestTarget(null, null, false); // The same NPC at another place is a new place for the travel.
			at = AiQuestWork.place(places.length, _placeMisses);
		}
		return at < 0 ? null : places[at];
	}

	/** The commands of the guide one after another. @return {@code true} while they lead the bot */
	private boolean script(AiQuestPlan.Plan plan, List<String> run)
	{
		if (_scriptBusy)
		{
			return true; // A command of the script runs the goals, and the goals come here again.
		}
		if (_script == null)
		{
			if ((_scriptTries >= SCRIPT_TRIES) || ((System.currentTimeMillis() - _scriptEnded) < SCRIPT_AGAIN_MS))
			{
				return false; // Done, the step has not changed yet: the usual ways of the step meanwhile.
			}
			_scriptTries++;
			_bot.getHunt().setQuestTarget(null, null, false);
			_bot.getHunt().setHunting(false);
			_script = new AiAgentRun(_bot, "", "", plan.id(), AiAgentRun.Right.HONEST);
			_script.order(run);
		}
		_scriptBusy = true;
		try
		{
			_script.pump();
		}
		finally
		{
			_scriptBusy = false;
		}
		if (!_script.idle())
		{
			return true;
		}
		if (dbg())
		{
			dbg("QUEST #" + plan.id() + " " + plan.name() + ": the guide's commands are over: " + AiChronicle.cut(String.join("; ", _script.take()), 600));
		}
		_script = null;
		_scriptEnded = System.currentTimeMillis();
		return false;
	}

	/** The step is over (or the quest): the script is forgotten, the bot wears its own things again. */
	private void scriptOver()
	{
		_script = null;
		_scriptTries = 0;
		_scriptEnded = 0;
		if (_questGear)
		{
			_questGear = false;
			_bot.gearAgain();
		}
	}

	/** The agent's guide has changed: a quest this bot had given up may be taken again. @return it had been given up */
	boolean allow(int questId)
	{
		if (_banned.remove(questId) == null)
		{
			return false;
		}
		_nextChoose = 0;
		return true;
	}

	// ---------------------------------------------------------------- ADR-0056: progress, passes, the probe of the script's monsters

	/** A monster this bot killed (AiBot.onKill): the kills by kind and the kill that explains the next quest item. */
	void onKill(int npcId)
	{
		if (_active != null)
		{
			_killsById.merge(npcId, 1, Integer::sum);
			_lastKillMob = npcId;
			_lastKillAt = System.currentTimeMillis();
		}
	}

	/** A bot went on from the cond: the step works - ADR-0058 (owner quiz 13.12): it silences the TROUBLE log line of the step. */
	private static void passed(int questId, int cond, long now)
	{
		AiQuestWork.notePassed(questId, cond, now);
	}

	/** The quest's items: the script's own and those the plan's hunt steps collect. */
	private List<Integer> sigItems(AiQuestPlan.Plan plan)
	{
		if (_sigQuest != plan.id())
		{
			final Set<Integer> ids = new LinkedHashSet<>(AiKb.questItems(plan.id()));
			for (AiQuestPlan.Step s : plan.steps())
			{
				for (AiQuestPlan.Need n : s.items())
				{
					ids.add(n.id());
				}
				for (AiQuestPlan.Stage g : s.more().stages()) // ADR-0145: what a stage collects or waits for is progress too.
				{
					for (AiQuestPlan.Need n : g.step().items())
					{
						ids.add(n.id());
					}
					for (int[] t : g.have())
					{
						ids.add(t[0]);
					}
				}
			}
			_sigItems = List.copyOf(ids);
			_sigQuest = plan.id();
			_itemSigSet = false;
			_itemCounts.clear();
		}
		return _sigItems;
	}

	private long itemSig(Player player, AiQuestPlan.Plan plan)
	{
		return AiQuestWork.signature(sigItems(plan), id -> (int) Math.min(Integer.MAX_VALUE, player.getInventory().getInventoryItemCount(id, -1)));
	}

	/**
	 * Run 12.12 (the step timeout closed hunts that were going on: 40 pelts in a crowd of 79 bots): a quest item that came is
	 * progress - the step timer starts again; the kill before it is remembered as the item's source ({@link AiQuestWork#learn}); an
	 * item an NPC gave or took with the cond unchanged sends the bot to the quest's other NPCs again.
	 */
	private void progress(Player player, AiQuestPlan.Plan plan, long now)
	{
		final long sig = itemSig(player, plan);
		if (_itemSigSet && (sig == _itemSig))
		{
			return;
		}
		final boolean afterKill = (now - _lastKillAt) <= AiQuestWork.DROP_AFTER_KILL_MS;
		boolean gained = false;
		for (int id : _sigItems)
		{
			final int count = (int) Math.min(Integer.MAX_VALUE, player.getInventory().getInventoryItemCount(id, -1));
			final Integer was = _itemCounts.put(id, count);
			if (_itemSigSet && (was != null) && (count > was))
			{
				gained = true;
				if (afterKill && (_lastKillMob != 0))
				{
					AiQuestWork.learn(id, _lastKillMob);
				}
			}
		}
		if (_itemSigSet)
		{
			_condSince = now;
			if (!afterKill && (_probe.mob() == 0) && !_asked.isEmpty() && (_reasks < REASKS_PER_COND))
			{
				_reasks++;
				_asked.clear();
				if (_lastAsked != 0)
				{
					_asked.add(_lastAsked); // Not the one who has just changed it.
				}
				if (dbg())
				{
					dbg("QUEST #" + plan.id() + " " + plan.name() + ": quest items changed at cond " + _cond + " by a talk (" + (gained ? "given" : "taken") + ") - the other NPCs are asked again (" + _reasks + "/" + REASKS_PER_COND + ")");
				}
			}
		}
		_itemSig = sig;
		_itemSigSet = true;
	}

	/** The quest's monsters the bot can go and hunt, the nearest spawn first. */
	private static List<Integer> probeMobs(Player player, AiQuestPlan.Plan plan)
	{
		final List<Integer> mobs = new ArrayList<>();
		for (int id : AiKb.questKills(plan.id()))
		{
			if ((AiKb.spawnTotal(id) > 0) && !mobs.contains(id))
			{
				mobs.add(id);
			}
		}
		mobs.sort((a, b) -> Double.compare(nearestSpawn(player, a), nearestSpawn(player, b)));
		return mobs;
	}

	private static double nearestSpawn(Player player, int npcId)
	{
		double best = Double.MAX_VALUE;
		for (int[] sp : AiKb.spawnsOf(npcId))
		{
			best = Math.min(best, Math.hypot(sp[0] - player.getX(), sp[1] - player.getY()));
		}
		return best;
	}

	/** Spots {x, y, z, count} of the monsters by their spawns, the nearest to {@code anchor} first, every kind covered. */
	static int[][] spotsOf(Set<Integer> mobs, int[] anchor)
	{
		final List<int[][]> byMob = new ArrayList<>();
		for (int id : mobs)
		{
			final int[][] sp = AiKb.spawnsOf(id);
			if (sp.length > 0)
			{
				byMob.add(sp);
			}
		}
		return AiQuestWork.spots(byMob, anchor);
	}

	/**
	 * Every NPC of the quest was asked at this cond and nothing changed (run 12.12: quests 170, 405, 412, 402, 159, 408 - the script
	 * waits for a kill the journal step does not name): the next monster kind of the script is hunted.
	 * @return {@code true} - a kind is being hunted now
	 */
	private boolean startProbe(Player player, AiQuestPlan.Plan plan)
	{
		final int mob = _probe.begin(probeMobs(player, plan), itemSig(player, plan), id -> _killsById.getOrDefault(id, 0), System.currentTimeMillis());
		if (mob == 0)
		{
			return false;
		}
		_condSince = System.currentTimeMillis(); // Each kind gets its own time.
		if (dbg())
		{
			final AiKb.Npc n = AiKb.getNpc(mob);
			dbg("QUEST #" + plan.id() + " " + plan.name() + ": asked every quest NPC at cond " + _cond + ", nothing changed - PROBE: hunts the quest's monster " + (n == null ? "#" + mob : n.name() + " Lv" + n.level()) + " (" + AiKb.spawnTotal(mob) + " in the world) until a quest item comes or " + AiQuestWork.PROBE_KILLS + " kills give nothing");
		}
		return true;
	}

	/** The probe's hunt: the kind in work until it gave nothing / stopped giving ({@link AiQuestWork.Probe#tick}). */
	private boolean probeHunt(Player player, AiQuestPlan.Plan plan)
	{
		final int mob = _probe.mob();
		final AiHunt hunt = _bot.getHunt();
		final boolean blocked = hunt.isQuestBlocked() || hunt.isQuestDeadly();
		final AiQuestWork.ProbeStep next = _probe.tick(itemSig(player, plan), _killsById.getOrDefault(mob, 0), blocked, System.currentTimeMillis());
		final AiKb.Npc n = AiKb.getNpc(mob);
		final String name = n == null ? "#" + mob : n.name();
		if (next == AiQuestWork.ProbeStep.HUNT)
		{
			final int[][] spots = spotsOf(Set.of(mob), new int[]
			{
				player.getX(),
				player.getY()
			});
			if (spots.length == 0)
			{
				return false;
			}
			AiQuestWork.noteHunting(plan.id(), _bot.getName(), System.currentTimeMillis());
			_activity = "по квесту «" + plan.name() + "» выясняешь, с кого добыть нужное: бьёшь " + name;
			hunt.setQuestTarget(new AiData.Zone(-700_000 - mob, "квест «" + plan.name() + "» (мобы квеста: " + name + ")", spots[0][0], spots[0][1], spots[0][2], 2000, Math.max(1, player.getLevel() - 5), player.getLevel() + 5, player.getLevel(), 0, 0, "", spots), Set.of(mob), false);
			return false;
		}
		hunt.setQuestTarget(null, null, false);
		if (dbg())
		{
			dbg("QUEST #" + plan.id() + " " + plan.name() + ": PROBE of " + name + " ended (" + (blocked ? "not reachable / deadly" : next == AiQuestWork.ProbeStep.ASK ? "it gave quest items" : "it gave nothing") + ") - " + (next == AiQuestWork.ProbeStep.ASK ? "asks the quest's NPCs again" : "the next monster"));
		}
		if (next == AiQuestWork.ProbeStep.ASK)
		{
			_asked.clear();
			_condSince = System.currentTimeMillis();
			return false; // The step's talk / ask runs on the next tick.
		}
		if (!startProbe(player, plan))
		{
			rescueOrDrop(AiRescue.Kind.CONFUSED, "не понял, что делать дальше на шаге " + _cond, "asked every quest NPC and hunted every quest monster at cond " + _cond + ", nothing changed", AiQuestLog.CODE_STUCK_STEP);
		}
		return false;
	}

	/** Monsters of the plan's first hunt / kill step that stand in the world (0 = none / spawned by the script). */
	private static int huntMonsters(AiQuestPlan.Plan plan)
	{
		final AiData.RecipeQuest recipe = AiData.getRecipeQuest(plan.id());
		if ((recipe != null) && !recipe.mobs().isEmpty())
		{
			return recipe.mobs().stream().mapToInt(AiKb::spawnTotal).sum(); // ADR-1010.
		}
		for (AiQuestPlan.Step s : plan.steps())
		{
			if ("hunt".equals(s.kind()) || "kill".equals(s.kind()))
			{
				int total = 0;
				for (int id : s.mobs())
				{
					total += AiKb.spawnTotal(id);
				}
				return total;
			}
		}
		return 0;
	}

	private static int[] npcXyz(AiQuestPlan.Plan plan, int npcId)
	{
		for (int[] n : plan.npcs())
		{
			if (n[0] == npcId)
			{
				return new int[]
				{
					n[1],
					n[2],
					n[3]
				};
			}
		}
		return npcId == plan.startNpc() ? plan.startXyz() : null;
	}

	private static boolean collected(Player player, AiQuestPlan.Step step)
	{
		for (AiQuestPlan.Need n : step.items())
		{
			if (player.getInventory().getInventoryItemCount(n.id(), -1) < n.count())
			{
				return false;
			}
		}
		return !step.items().isEmpty();
	}

	private static String needText(Player player, AiQuestPlan.Step step)
	{
		final StringBuilder sb = new StringBuilder();
		for (AiQuestPlan.Need n : step.items())
		{
			sb.append(sb.length() > 0 ? ", " : "").append(n.name()).append(' ').append(player.getInventory().getInventoryItemCount(n.id(), -1)).append('/').append(n.count());
		}
		return sb.toString();
	}

	/** R4-fix3: names of the step's monsters ("Kasha Bear"), for honest words (30.10: Jorka looked for a "totem NPC"). */
	private static String mobNames(AiQuestPlan.Step step)
	{
		final List<String> names = new java.util.ArrayList<>();
		for (int id : step.mobs())
		{
			final AiKb.Npc n = AiKb.getNpc(id);
			if ((n != null) && !names.contains(n.name()) && (names.size() < 3))
			{
				names.add(n.name());
			}
		}
		return String.join(", ", names);
	}

	/** R4-fix3: " с мобов Kasha Bear (Immortal Plateau)" for the activity / need lines. */
	private static String targetText(AiQuestPlan.Step step)
	{
		final String mobs = mobNames(step);
		final String area = step.spots().length > 0 ? AiRoutes.areaName(step.spots()[0][0], step.spots()[0][1]) : "";
		return (mobs.isEmpty() ? "" : ": мобы " + mobs) + (area.isEmpty() ? "" : (mobs.isEmpty() ? ": место " : ", место ") + area);
	}

	/** Hunt / kill step: AiHunt hunts the quest monsters at the step's spots; a place it cannot reach or that stays empty drops the quest. */
	private boolean huntFor(Player player, AiQuestPlan.Plan plan, AiQuestPlan.Step step)
	{
		final int deadly = AiCoach.deadlyLevel(plan.id());
		if ((player.getLevel() < deadly) && !strictOn(plan)) // ADR-0059: the quest lab's strict quest does not wait for the "deadly level".
		{
			// Core 16.11: 3+ other bots died at this hunting place from monsters far above them - the quest waits for the level.
			pause(AiCoach.deadlyUntil(plan.id()), deadly);
			_bot.getHunt().setQuestTarget(null, null, false);
			_bot.event("quest", "у места квеста «" + plan.name() + "» уже погибли другие (" + AiCoach.deadlyKiller(plan.id()) + ") - вернусь к нему на " + deadly + " ур.");
			return false;
		}
		if (_bot.getHunt().isQuestDeadly() && (AiData.getRecipeQuest(plan.id()) != null) && (_forced != plan.id()))
		{
			// ADR-1010: two deaths do not end a recipe quest - an hour of rest, and a group with a front and a healer is called.
			AiRecipeQuest.together(_bot, player, plan, true, System.currentTimeMillis());
			aside(plan, AiRecipeQuest.REST_MS, "погиб" + _bot.getPersona().g("", "ла") + " там два раза, зову группу", "2 deaths at its monsters");
			return false;
		}
		if (_bot.getHunt().isQuestDeadly())
		{
			// R4-fix2: died twice at the quest monsters - too strong now; the bot says what help it needs (a party, a stronger friend).
			needHelp(plan, "мобы квеста (" + step.title() + ") слишком сильные для меня - нужна пати или кто-то посильнее");
			rescueOrDrop(AiRescue.Kind.TOO_STRONG, "мобы квеста слишком сильные, погиб там два раза", "quest monsters too strong (2 deaths)", AiQuestLog.CODE_DIED);
			return false;
		}
		if (_bot.getHunt().isQuestBlocked())
		{
			// R4-fix3: the need says exactly what step, which monsters and where (the model words it, but cannot invent it).
			final String reason = _bot.getHunt().questBlockReason();
			final int fee = _bot.getHunt().questBlockFee();
			final String mobs = mobNames(step);
			final String area = step.spots().length > 0 ? AiRoutes.areaName(step.spots()[0][0], step.spots()[0][1]) : "";
			final String where = (mobs.isEmpty() ? "мобам квеста" : "мобам " + mobs) + (area.isEmpty() ? "" : " (" + area + ")");
			final String stepText = "шаг «" + step.title() + "»" + (step.items().isEmpty() ? "" : ", нужно добыть " + needText(player, step));
			final String g = _bot.getPersona().g("нашёл", "нашла");
			final int[] xyz = step.spots().length > 0 ? step.spots()[0] : null;
			if (fee > 0)
			{
				needHelp(plan, stepText + ": к " + where + " пешком не " + g + " дороги, а на телепорт нужно " + fee + " адены (у меня {adena})", xyz, where, fee, false);
			}
			else if (reason.contains("дорог"))
			{
				needHelp(plan, stepText + ": не " + g + " дорогу к " + where + " - нужен кто-то, кто проведёт («иди за мной, покажу»)", xyz, where, 0, true);
			}
			else
			{
				needHelp(plan, stepText + ": " + (reason.isEmpty() ? "не могу добраться до " + where : reason.replace("нашёл", g)), xyz, where, 0, false);
			}
			rescueOrDrop(fee > 0 ? AiRescue.Kind.NO_MONEY : AiRescue.Kind.NO_WAY, reason.isEmpty() ? "не дошёл до мобов квеста или их там нет" : reason, "quest monsters unreachable / absent / too far", fee > 0 ? AiQuestLog.CODE_NO_MONEY : AiQuestLog.CODE_NO_PATH);
			return false;
		}
		if (step.spots().length == 0)
		{
			drop("не знаю, где мобы квеста", "no spots", AiQuestLog.CODE_OTHER);
			return false;
		}
		// Core 16.11 (16.11 run: Skirmish with the Orcs 0 of 23 - Kendell's order names one Kaboo Chief, every bot hunted the nearest one,
		// Uoph: 10 kills, not one torque): the monster of the order in the bag, at its own spots.
		final AiQuestPlan.Pick pick = step.pickFor(id -> player.getInventory().getInventoryItemCount(id, -1) > 0);
		int[][] spots = (pick != null) && (pick.spots().length > 0) ? pick.spots() : step.spots();
		Set<Integer> mobs = pick != null ? pick.mobs() : step.mobs();
		int zoneId = -1000 - plan.id();
		if ((pick == null) && (step.items().size() > 1))
		{
			// ADR-0056 (run 12.12, quest 162: bones in full, not one skull - the plan's spots stand at the monsters of the bones): the
			// monsters of the items still missing, at their own spawns.
			// ADR-0145: the plan's own monsters of every item count as known before the first drop (quest 217).
			final Set<Integer> useful = AiQuestWork.useful(mobs, step.items(), id -> (int) Math.min(Integer.MAX_VALUE, player.getInventory().getInventoryItemCount(id, -1)), AiQuestWork.drops(step.more().sources()));
			if (useful != mobs)
			{
				final int[][] own = spotsOf(useful, spots[0]);
				if (own.length > 0)
				{
					mobs = useful;
					spots = own;
					zoneId = -300_000 - plan.id();
					// ADR-0146 (quest lab 27.12, Q222: Drone's Chitin 10/10, nine other counters at 0 - the bot stayed where the drones are; Q219,
					// Q220 the same): one more item is full - the place is a new one for the hunt (its spot, its empty spots, "in the zone").
					if ((_huntMobs != null) && !_huntMobs.equals(useful))
					{
						_bot.getHunt().setQuestTarget(null, null, false);
						if (dbg())
						{
							dbg("QUEST #" + plan.id() + " " + plan.name() + ": the monsters still needed changed " + _huntMobs + " -> " + useful + " - a new place, " + own.length + " spot(s), the first " + own[0][0] + "," + own[0][1] + "," + own[0][2]);
						}
					}
					_huntMobs = Set.copyOf(useful);
				}
			}
		}
		AiQuestWork.noteHunting(plan.id(), _bot.getName(), System.currentTimeMillis());
		final AiData.Zone together = AiQuestMates.place(player, plan, step);
		if (together != null)
		{
			_bot.getHunt().setQuestTarget(together, AiQuestMates.mobs(player), false); // ADR-0122: one place for the whole pack.
			return false;
		}
		final int[] c = spots[0];
		_bot.getHunt().setQuestTarget(new AiData.Zone(zoneId, "квест «" + plan.name() + "» (" + step.title() + ")", c[0], c[1], c[2], 2000, Math.max(1, player.getLevel() - 5), player.getLevel() + 5, player.getLevel(), 0, 0, "", spots), mobs, false);
		return false;
	}

	/**
	 * Core 06.11: an open hunt step (see {@link #openHunt(AiQuestPlan.Plan, AiQuestPlan.Step)}): hunts until {@value #OPEN_HUNT_ITEMS}
	 * items of any kind (or fewer when the bot outgrew the quest), hands them in to the start NPC (adena, +1000 at 10, the beginner
	 * shots on the first hand-in) and is done - the quest stays in the journal, the bot hunts where it pays most again.
	 */
	private boolean openHunt(Player player, AiQuestPlan.Plan plan, AiQuestPlan.Step step)
	{
		long have = 0;
		for (AiQuestPlan.Need n : step.items())
		{
			have += player.getInventory().getInventoryItemCount(n.id(), -1);
		}
		final boolean outgrown = (plan.max() > 0) && (player.getLevel() > plan.max());
		// Core 14.11: an exchange quest (Q640 fangs) hunts for the reward the goal needs and hands in while the fangs pay for one.
		final AiData.CraftQuest cq = AiData.getCraftQuest(plan.id());
		final boolean exchange = (cq != null) && "exchange".equals(cq.mode());
		final int target = openTarget(player, plan);
		// Core 16.11d: a recipe quest (Q617 torches, Q619 relics) hands in while the items pay for one more reward.
		// ADR-0056 (run 12.12, quest 293: Filaur took the ore, the map fragments he takes by four stayed - "refused 3 times"): an NPC
		// that took a part of the items has taken what he takes.
		if (_openHandIn && (exchange ? have < minCost(cq) : (cq != null) ? have < Math.max(1, cq.need()) : (have == 0) || (have < _handInHave)))
		{
			_openHandIn = false;
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + ": items handed in (shots received " + player.getVariables().getInt(VAR_NEWBIE_SHOTS, 0) + ")");
			}
			finished(player, plan);
			return false;
		}
		if ((have >= target) || (outgrown && (have > 0)) || _openHandIn)
		{
			if (!_openHandIn)
			{
				_handInHave = have;
			}
			_openHandIn = true;
			_activity = "по квесту «" + plan.name() + "» несёшь добытое (" + have + " шт.) " + plan.startName();
			if (!_asked.contains(plan.startNpc()))
			{
				return talkTo(player, plan, plan.startNpc(), plan.startXyz(), "сдать добытое");
			}
			if (++_openTalks > 3)
			{
				drop("сдать добытое не вышло: " + plan.startName() + " не берёт", "open hunt hand-in refused 3 times (" + have + " items)", AiQuestLog.CODE_STUCK_STEP);
				return false;
			}
			_asked.clear(); // Talked and the items are still here: talk again (the dialog may need one more click).
			return true;
		}
		if (outgrown)
		{
			finished(player, plan);
			return false;
		}
		_activity = "по квесту «" + plan.name() + "» добываешь любое из: " + needText(player, step) + " (" + have + "/" + target + ")" + targetText(step);
		return huntFor(player, plan, step);
	}

	/**
	 * ADR-0137 (Q211: Raldo stands for 100 s where Baraham has died, the bots went to ask Kash, Martien and Filaur - 23 came to this step,
	 * nobody passed it): the NPC the script spawns at the death of a monster. He stands here - talk to him, whoever has killed the
	 * monster; not here - to the place of the monster and hunt it again: every kill brings him. He has no spawn of his own, so
	 * {@link #talkTo} is not for him: it would call him "not spawned" and close the quest.
	 * @return {@code true} while this engine moves the bot itself
	 */
	private boolean meet(Player player, AiQuestPlan.Plan plan, AiQuestPlan.Step step)
	{
		final Npc npc = AiSocial.findNpc(player, MEET_RANGE, n -> (n.getId() == step.npc()) && (n.getObjectId() != _met));
		if (npc == null)
		{
			return huntFor(player, plan, step);
		}
		if (player.calculateDistance2D(npc) > NPC_INTERACT)
		{
			_bot.getHunt().setHunting(false);
			if (_bot.getMove().goNpc(npc, NPC_INTERACT - 40, "идёт к " + npc.getName() + " по квесту «" + plan.name() + "»") == AiMove.Result.BLOCKED)
			{
				_met = npc.getObjectId(); // No way to this one: the next one.
				return false;
			}
			return true;
		}
		_bot.getMove().reset();
		_met = npc.getObjectId();
		dialog(player, plan, npc, step.title());
		return true;
	}

	/** "ask": the quest's NPCs not asked in this cond yet, nearest first; none left = give the quest up. */
	private boolean ask(Player player, AiQuestPlan.Plan plan)
	{
		int[] best = null;
		for (int[] n : plan.npcs())
		{
			if (!_asked.contains(n[0]) && ((best == null) || (Math.hypot(n[1] - player.getX(), n[2] - player.getY()) < Math.hypot(best[1] - player.getX(), best[2] - player.getY()))))
			{
				best = n;
			}
		}
		if (best == null)
		{
			if (startProbe(player, plan))
			{
				return false; // ADR-0056: the script's monsters before the quest is called a dead end.
			}
			rescueOrDrop(AiRescue.Kind.CONFUSED, "не понял, что делать дальше на шаге " + _cond, "asked every quest NPC at cond " + _cond + ", nothing changed" + (AiKb.questKills(plan.id()).isEmpty() ? "" : ", the quest's monsters gave nothing"), AiQuestLog.CODE_STUCK_STEP);
			return false;
		}
		return talkTo(player, plan, best[0], new int[]
		{
			best[1],
			best[2],
			best[3]
		}, "расспросить");
	}

	/**
	 * Gets to the NPC: far = AiHunt travel (road, gatekeeper), near = walk, next to him = the dialog.
	 * @return {@code true} while this engine moves the bot itself
	 */
	private boolean talkTo(Player player, AiQuestPlan.Plan plan, int npcId, int[] xyz, String why)
	{
		if ((xyz == null) || (xyz.length < 3))
		{
			_asked.add(npcId);
			return false;
		}
		final AiHunt hunt = _bot.getHunt();
		// Core 06.11b: a margin at the 1800 border - once the bot walks to the NPC itself, it keeps doing so up to 1800 + 900
		// (a way round a house or a wall crossed the border back and forth: two goals in turn, seen as an oscillation).
		final double npcDistance = Math.hypot(xyz[0] - player.getX(), xyz[1] - player.getY());
		final boolean keepNear = (_nearNpc == npcId) && (npcDistance <= (NEAR_NPC + NEAR_NPC_MARGIN));
		if (!keepNear)
		{
			_nearNpc = npcDistance <= NEAR_NPC ? npcId : 0;
		}
		if ((npcDistance > NEAR_NPC) && !keepNear)
		{
			// Core 06.11b (Bezique): a learned way to this NPC (a player showed it to some bot) - travel to where it begins (road,
			// gatekeeper), then walk it; such an NPC is never "no way".
			// E10: an NPC with a goal road is walked to along it (the usual travel) - not to the start of a learned way.
			final int[] entry = AiGoalRoads.has(xyz[0], xyz[1], xyz[2]) ? null : AiLearned.entryTo(xyz[0], xyz[1]);
			if (entry != null)
			{
				final String who = npcText(npcId);
				final double toEntry = Math.hypot(entry[0] - player.getX(), entry[1] - player.getY());
				if ((toEntry <= 2500) || (npcDistance <= (entry[3] + 1500)))
				{
					hunt.setHunting(false);
					if (_bot.getMove().go(xyz[0], xyz[1], xyz[2], NPC_INTERACT - 40, "идёт к " + who + " по квесту «" + plan.name() + "» (выученной дорогой)") != AiMove.Result.BLOCKED)
					{
						return true;
					}
					if (dbg())
					{
						dbg("QUEST #" + plan.id() + ": the learned way to " + who + " is blocked from " + AiBot.pos(player) + " - the usual travel");
					}
				}
				else if (!hunt.isQuestBlocked())
				{
					hunt.setQuestTarget(new AiData.Zone(-600_000 - npcId, "начало выученной дороги к " + who + " (квест «" + plan.name() + "»)", entry[0], entry[1], entry[2], 500, 1, 99, 1, 0, 0, "", null), Set.of(), true);
					return false; // AiHunt travels to where the learned way begins.
				}
				// Core 07.11 (07.11 night: Isus 10 h in Dion - the start of the learned way to Bezique needed a 10 700 teleport): the
				// way's start cannot be reached either - the usual help ladder below (money / guide / later), the bot hunts meanwhile.
			}
			if (hunt.isQuestBlocked())
			{
				final String reason = hunt.questBlockReason();
				final String who = npcText(npcId);
				// R4-fix2: the bot remembers what help it needs (show the way / money for the teleport) and asks for it in chat.
				final int fee = hunt.questBlockFee();
				final boolean deadly = hunt.isQuestBlockedByDeadly(); // User quiz 25.12: asked before the target is dropped below.
				if (reason.startsWith("далеко") || (fee > 0))
				{
					needHelp(plan, "нужно к " + who + " (" + why + "): " + reason + (fee > 0 ? " (у меня {adena})" : ""), xyz, who, fee, false);
				}
				else
				{
					needHelp(plan, "нужно к " + who + " (" + why + "), но не могу найти к нему дорогу - нужен кто-то, кто проведёт («иди за мной, покажу»)", xyz, who, 0, true);
				}
				rescueOrDrop(fee > 0 ? AiRescue.Kind.NO_MONEY : AiRescue.Kind.NO_WAY, reason.isEmpty() ? "не смог дойти до " + who : reason, "NPC " + npcId + " at " + xyz[0] + "," + xyz[1] + " unreachable / too far: " + reason, fee > 0 ? AiQuestLog.CODE_NO_MONEY : AiQuestLog.CODE_NO_PATH);
				if (!_bot.getRescue().holds() && !deadly && !reason.startsWith("далеко") && !AiGoalRoads.has(xyz[0], xyz[1], xyz[2])) // E10: no ban for every bot of an NPC with a goal road.
				{
					AiLearned.ban("npc:" + npcId, "NPC " + npcId + " (quest " + plan.name() + ")", _bot.getName(), xyz[0], xyz[1]); // P2: for every bot - only once the rescue gave up.
				}
				return false;
			}
			hunt.setQuestTarget(new AiData.Zone(-500_000 - npcId, "NPC " + npcId + " (квест «" + plan.name() + "»)", xyz[0], xyz[1], xyz[2], 500, 1, 99, 1, 0, 0, "", null), Set.of(), true);
			return false; // AiHunt travels.
		}
		final Npc npc = AiSocial.findNpc(player, NEAR_NPC + 1500, n -> n.getId() == npcId);
		if (npc == null)
		{
			final int misses = _notSpawned.merge(npcId, 1, Integer::sum);
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + ": NPC " + npcId + " not spawned near " + xyz[0] + "," + xyz[1] + " (" + misses + ")");
			}
			_asked.add(npcId);
			if (misses >= NOT_SPAWNED_DROP)
			{
				// Core 07.11 (07.11 night: quest 117 "The Ocean of Distant Stars" - NPC 32053 is not spawned on this server; Elion, Halus,
				// Ulys stood there 1 026 checks, up to 33 min): an NPC that is not there is not waited for - the quest goes, for all bots.
				_notSpawned.remove(npcId);
				AiLearned.ban("npc:" + npcId, "NPC " + npcId + " (quest " + plan.name() + ") is not spawned", _bot.getName(), xyz[0], xyz[1]);
				drop("нужного NPC нет на месте - этот квест тут не пройти", "NPC " + npcId + " not spawned at " + xyz[0] + "," + xyz[1], AiQuestLog.CODE_OTHER);
			}
			return true;
		}
		_notSpawned.remove(npcId);
		if (player.calculateDistance2D(npc) > NPC_INTERACT)
		{
			hunt.setHunting(false);
			if (_bot.getMove().goNpc(npc, NPC_INTERACT - 40, "идёт к " + npc.getName() + " по квесту «" + plan.name() + "»") == AiMove.Result.BLOCKED)
			{
				needHelp(plan, "стою рядом с " + npc.getName() + ", но не могу к нему подойти (стена/здание) - покажи вход", new int[] {npc.getX(), npc.getY(), npc.getZ()}, npc.getName(), 0, true);
				rescueOrDrop(AiRescue.Kind.NO_WAY, "не смог подойти к " + npc.getName(), "NPC " + npc.getName() + " unreachable from " + AiBot.pos(player), AiQuestLog.CODE_NO_PATH);
			}
			return true;
		}
		_bot.getMove().reset();
		dialog(player, plan, npc, why);
		return true;
	}

	// ---------------------------------------------------------------- dialog

	/**
	 * Talks to the NPC like a player's click (Quest#notifyTalk without sending the window): the start-condition page or
	 * {@code onTalk}, then follows the quest's links ({@code onEvent}) - the links that change the quest first, then pages not
	 * seen yet, never "decline" ones - up to {@value #MAX_CLICKS} clicks. The NPC counts as asked in this cond.
	 */
	private void dialog(Player player, AiQuestPlan.Plan plan, Npc npc, String why)
	{
		final Quest quest = ScriptManager.getInstance().getScript(plan.script());
		_asked.add(npc.getId());
		_lastAsked = npc.getId();
		if (quest == null)
		{
			drop("квест не найден на сервере", "script " + plan.script() + " not loaded", AiQuestLog.CODE_OTHER);
			return;
		}
		final QuestState before = player.getQuestState(plan.script());
		final int condBefore = (before != null) && before.isStarted() ? before.getCond() : 0;
		final List<String> clicks = new ArrayList<>();
		final Set<String> seen = new HashSet<>();
		String res;
		final String startHtml = quest.getStartConditionHtml(player);
		if (!player.hasQuestState(plan.script()) && (startHtml != null))
		{
			res = startHtml;
		}
		else
		{
			res = quest.onTalk(npc, player);
		}
		player.setLastQuestNpcObject(npc.getObjectId());
		for (int i = 0; i < MAX_CLICKS; i++)
		{
			final String html = html(quest, player, res);
			if (html == null)
			{
				break;
			}
			final String event = craftLink(player, html, plan, seen); // Core 14.11: resource quests choose their reward.
			if (event == null)
			{
				break;
			}
			if (!isRewardEvent(plan, event))
			{
				seen.add(event); // A reward of an exchange quest may be taken again while the quest items last.
			}
			clicks.add(event);
			res = quest.onEvent(event, npc, player);
		}
		final QuestState after = player.getQuestState(plan.script());
		final String state = after == null ? "none" : after.isCompleted() ? "completed" : after.isStarted() ? "cond " + after.getCond() : "created";
		if (dbg())
		{
			dbg("QUEST #" + plan.id() + " " + plan.name() + ": talked to " + npc.getName() + " (" + why + "), cond " + condBefore + " -> " + state + ", clicks " + clicks + (res != null && !res.endsWith(".htm") && !res.endsWith(".html") && !res.startsWith("<html") ? ", says '" + res + "'" : ""));
		}
		if (condBefore == 0)
		{
			if ((after != null) && after.isStarted())
			{
				LOGGER.info("AiBot: " + _bot.getName() + " accepted quest " + plan.id() + " " + plan.name() + ".");
				_bot.event("quest", "взял квест «" + plan.name() + "» у " + npc.getName());
				journal(plan, AiQuestLog.Ev.TAKEN, after.getCond(), "", "taken at " + npc.getName());
				AiAgentGuides.passed(_bot.getName(), plan.id(), 0);
			}
			else if (npc.getId() == plan.startNpc())
			{
				if (!strictOn(plan))
				{
					noteRefused(plan, player); // ADR-0059: a quest lab bot's refusal is no fact for the live bots.
				}
				drop(npc.getName() + " не дал квест", "start refused (level / race / class / already done), state " + state, refusalCode(plan, player), AiQuestLog.Ev.REFUSED);
			}
		}
	}

	/**
	 * Core 07.11d (user: "look whether the quest is available to this character at all - and if it is, why not"): asks the start NPC's
	 * own script, without walking there, what it would show this character now - the same {@code onTalk} a player's click runs. A page
	 * with a link of the quest (accept, the next page) = offered; a page without one ("only for Dark Elves", "level 25 or above",
	 * "bring the Black Lion Mark", "sponsored Clan Academy members") = not. Race, class, level, items, finished earlier quests, clan -
	 * everything the script checks, in every quest, not only the starting ones. Only for plans with {@code probe} (the script's
	 * State.CREATED branch only reads, kb_quest_plan.py); the CREATED state the call makes is removed again (it is not in the database).
	 * @return {@code TRUE} / {@code FALSE}, or {@code null} if it cannot be asked (no probe, no script, no spawned NPC, quest started)
	 */
	private Boolean offered(AiQuestPlan.Plan plan, Player player)
	{
		if (!plan.probe())
		{
			return null;
		}
		final long now = System.currentTimeMillis();
		final long[] cached = _offers.get(plan.id());
		if ((cached != null) && (cached[0] == player.getLevel()) && ((now - cached[2]) < OFFER_CACHE_MS))
		{
			return cached[1] == 1;
		}
		final Quest quest = ScriptManager.getInstance().getScript(plan.script());
		final Spawn spawn = SpawnTable.getInstance().getAnySpawn(plan.startNpc());
		final Npc npc = spawn == null ? null : spawn.getLastSpawn();
		if ((quest == null) || (npc == null))
		{
			return null;
		}
		final QuestState before = player.getQuestState(plan.script());
		if ((before != null) && !before.isCreated())
		{
			return null; // Started or done: not a question of starting.
		}
		String html = null;
		try
		{
			final String startHtml = quest.getStartConditionHtml(player);
			html = html(quest, player, startHtml != null ? startHtml : quest.onTalk(npc, player));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.FINE, "AiQuest: start probe of " + plan.script() + " for " + player.getName() + " failed", e);
			return null;
		}
		finally
		{
			final QuestState after = player.getQuestState(plan.script());
			if ((before == null) && (after != null) && after.isCreated())
			{
				player.delQuestState(plan.script());
			}
		}
		final boolean ok = (html != null) && (pickLink(html, plan, new HashSet<>()) != null);
		_offers.put(plan.id(), new long[]
		{
			player.getLevel(),
			ok ? 1 : 0,
			now
		});
		if (!ok && dbg())
		{
			dbg("QUEST #" + plan.id() + " " + plan.name() + ": " + npcText(plan.startNpc()) + " would not give it now (" + pageText(html) + ") - not chosen");
		}
		return ok;
	}

	/** The text of a dialog page without tags, for the debug log (its last 120 characters: the condition is said at the end). */
	private static String pageText(String html)
	{
		if (html == null)
		{
			return "no page";
		}
		final String text = html.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
		return text.length() > 120 ? text.substring(text.length() - 120) : text;
	}

	/**
	 * Core 07.11c: the start NPC refused although the plan's level / race / class fit and the bot never did the quest - one more bot
	 * for {@link #REFUSED}; at {@value #REFUSED_BOTS} bots every bot skips the quest for {@value #REFUSED_BAN_MS} ms.
	 */
	private void noteRefused(AiQuestPlan.Plan plan, Player player)
	{
		final QuestState qs = player.getQuestState(plan.script());
		if ((qs != null) && qs.isCompleted())
		{
			return; // Done before: the bot's own reason, not the quest's.
		}
		final Set<String> bots = REFUSED.computeIfAbsent(plan.id(), k -> ConcurrentHashMap.newKeySet());
		bots.add(_bot.getName());
		REFUSED_LEVEL.merge(plan.id(), player.getLevel(), Math::max);
		if (bots.size() >= REFUSED_BOTS)
		{
			final boolean first = REFUSED_UNTIL.put(plan.id(), System.currentTimeMillis() + REFUSED_BAN_MS) == null;
			if (first)
			{
				LOGGER.info("AiBot: quest " + plan.id() + " " + plan.name() + " was refused at the start to " + bots + " - every bot up to Lv " + REFUSED_LEVEL.get(plan.id()) + " skips it for " + (REFUSED_BAN_MS / 3_600_000) + " h.");
			}
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + " REFUSED to " + bots.size() + " bots " + bots + " - every bot up to Lv " + REFUSED_LEVEL.get(plan.id()) + " skips it for " + (REFUSED_BAN_MS / 3_600_000) + " h (a sponsor / an item the plan does not know)");
			}
		}
	}

	/** Core 07.11c: a bot of this level skips the quest now (refused at the start to several bots, see {@link #noteRefused}). */
	static boolean refusedToAll(int questId, int level)
	{
		final Long until = REFUSED_UNTIL.get(questId);
		if (until == null)
		{
			return false;
		}
		if (until < System.currentTimeMillis())
		{
			REFUSED_UNTIL.remove(questId);
			REFUSED.remove(questId);
			REFUSED_LEVEL.remove(questId);
			return false;
		}
		return level <= REFUSED_LEVEL.getOrDefault(questId, Integer.MAX_VALUE);
	}

	/**
	 * ADR-0058 (owner quiz 13.12): this bot is stuck at the step - counted for the developer's signal only. At
	 * {@value AiQuestWork#TROUBLE_BOTS} different bots within {@value AiQuestWork#TROUBLE_WINDOW_MS} ms and nobody passing the step, one
	 * log line (the word TROUBLE), at most once a window per quest. Nothing of any bot's behavior depends on it.
	 */
	private void noteStuck(AiQuestPlan.Plan plan, int cond)
	{
		final Set<String> bots = AiQuestWork.noteStuck(plan.id(), cond, _bot.getName(), System.currentTimeMillis());
		if (bots == null)
		{
			return;
		}
		LOGGER.info("AiBot: quest " + plan.id() + " " + plan.name() + " TROUBLE at cond " + cond + ": " + bots.size() + " bots " + bots + " timed out, nobody passed (check the plan).");
		if (dbg())
		{
			dbg("QUEST #" + plan.id() + " " + plan.name() + " TROUBLE at cond " + cond + ": " + bots.size() + " bots " + bots + " timed out, nobody passed (check the plan)");
		}
	}

	/** @return the dialog page text, or {@code null} when the answer is not a page (chat text, nothing) */
	private static String html(Quest quest, Player player, String res)
	{
		if ((res == null) || res.isEmpty())
		{
			return null;
		}
		if (res.endsWith(".htm") || res.endsWith(".html"))
		{
			return quest.getHtm(player, res);
		}
		return res.startsWith("<html") ? res : null;
	}

	/** Core 14.11: a reward link of a resource quest. */
	private static boolean isRewardEvent(AiQuestPlan.Plan plan, String event)
	{
		final AiData.CraftQuest q = AiData.getCraftQuest(plan.id());
		if (q == null)
		{
			return false;
		}
		for (AiData.QuestOption o : q.options())
		{
			if (o.event().equals(event))
			{
				return true;
			}
		}
		return false;
	}

	/** Link of this quest to click: a quest-changing event first, then an unseen page; decline / quit links never. */
	private static String pickLink(String html, AiQuestPlan.Plan plan, Set<String> seen)
	{
		final Set<String> candidates = new LinkedHashSet<>();
		final Matcher m = LINK.matcher(html);
		while (m.find())
		{
			final String script = m.group(1);
			final String event = m.group(2).trim();
			final String text = m.group(3).replaceAll("<[^>]*>", "");
			if (script.equals(plan.script()) && !seen.contains(event) && !DECLINE.matcher(text).find())
			{
				candidates.add(event);
			}
		}
		// ADR-0147: the page offers rewards to choose from (Q32: cat / racoon / rabbit) - one at random, so the bots take different ones.
		final List<String> rewards = AiQuestWork.rewardLinks(AiQuestPlan.extra(plan.id()).choices(), candidates);
		if (!rewards.isEmpty())
		{
			return rewards.get(ThreadLocalRandom.current().nextInt(rewards.size()));
		}
		for (String e : candidates)
		{
			if (plan.events().contains(e) || plan.events().stream().anyMatch(x -> x.endsWith("*") && e.startsWith(x.substring(0, x.length() - 1))))
			{
				return e;
			}
		}
		return candidates.isEmpty() ? null : candidates.iterator().next();
	}

	// ---------------------------------------------------------------- choice / end

	/**
	 * Core 03.12: the profession quest the bot would take now (from {@link #proofStart(AiQuestPlan.Change, int)} to the profession level +{@value #PROF_QUEST_GRACE},
	 * the quest way chosen, a proof quest open to it), or {@code null}.
	 */
	AiQuestPlan.Plan proofPick(Player player)
	{
		final AiQuestPlan.Change change = targetChange(player);
		final int level = player.getLevel();
		if ((change == null) || (level < proofStart(change, player.getPlayerClass().getId())) || !change.complete() || !prefersQuest())
		{
			return null;
		}
		for (AiQuestPlan.Plan p : proofQuests(player, change))
		{
			final QuestState pq = player.getQuestState(p.script());
			if (!_banned.containsKey(p.id()) && (level >= p.min()) && (((pq != null) && !pq.isCreated()) || (offered(p, player) != Boolean.FALSE)))
			{
				return p; // ADR-0058 (owner quiz 13.12): only the bot's own give-up (_banned) leaves a proof quest out - no quest is closed for everybody.
			}
		}
		return null;
	}

	/** ADR-0130: every proof is in the bag and the level is there - it only has to walk to the master. */
	boolean classDue()
	{
		final Player player = _bot.getPlayer();
		final AiQuestPlan.Change change = player == null ? null : targetChange(player);
		return (change != null) && (player.getLevel() >= change.level()) && hasAll(player, change.items());
	}

	/** Core 03.12: the bot is busy with its profession quest now (AiGroup: no party for it). */
	boolean professionFocus()
	{
		final Player player = _bot.getPlayer();
		return (player != null) && (proofPick(player) != null);
	}

	/**
	 * Core 03.12 (user quiz 03.12): the profession is due and not taken - level of it reached (20 / 40 / 76), the class still the one
	 * before. AiHunt hunts 5 levels lower meanwhile (the skills of the class before are weaker).
	 */
	static boolean professionLate(Player player)
	{
		final int tier = player.getPlayerClass().level();
		return !player.isSubClassActive() && (tier < 3) && (AiBrain.professionFee(tier) >= 0) && (player.getLevel() >= AiBrain.professionLevel(tier));
	}

	/** ADR-1010: the recipe quests that rest after a visit (quest id -> until), the visit under way, the quest a group has asked to take. */
	private final Map<Integer, Long> _resting = new ConcurrentHashMap<>();
	private long _visitMs;
	private long _visitCount;
	private boolean _visitGained;
	private boolean _visitCalled;
	private volatile int _suggested;
	private volatile long _suggestedUntil;

	/**
	 * ADR-1010: a group goes for a recipe quest this bot does not have yet - it takes it next.
	 * @return {@code false} - busy with another quest, or this one was given up
	 */
	boolean suggest(int quest)
	{
		if ((_active != null) || (_forced > 0) || _banned.containsKey(quest))
		{
			return false;
		}
		_resting.remove(quest);
		_suggested = quest;
		_suggestedUntil = System.currentTimeMillis() + AiRecipeQuest.INVITE_MS;
		_nextChoose = 0;
		return true;
	}

	/** ADR-1010: the visit to a recipe quest is over: everything collected stays, the quest rests. */
	private void aside(AiQuestPlan.Plan plan, long ms, String say, String why)
	{
		_resting.put(plan.id(), System.currentTimeMillis() + ms);
		_bot.event("quest", "откладываю квест «" + plan.name() + "»: " + say);
		if (dbg())
		{
			dbg("QUEST #" + plan.id() + " " + plan.name() + " ASIDE: " + why + ", " + _visitCount + " item(s) in the bag, not chosen for " + (ms / 60_000) + " min");
		}
		_bot.getRescue().questEnded(plan.id());
		end();
	}

	/**
	 * ADR-1010: a quest of kb\craft_quests.json under way - the end of a visit, the group, and the hunt and hand-in of the quests whose journal
	 * has no hunt (Q374 - Q377).
	 * @return {@code null} - the plan's step goes on
	 */
	private Boolean recipeQuest(Player player, AiQuestPlan.Plan plan, AiData.RecipeQuest q, int cond, long now)
	{
		final long count = AiRecipeQuest.count(q, player);
		_visitGained |= count > _visitCount;
		_visitCount = count;
		final boolean pays = AiRecipeQuest.paysNow(player, plan.id());
		if ((_forced != plan.id()) && !pays && !_openHandIn && AiRecipeQuest.over(_visitMs))
		{
			aside(plan, AiRecipeQuest.rest(_visitGained), _visitGained ? "на сегодня хватит, добытое при мне, вернусь через час" : "за полтора часа ничего не добыл" + _bot.getPersona().g("", "а"), "visit over (" + (_visitGained ? "gained" : "nothing gained") + ")");
			return false;
		}
		final AiQuestPlan.Step now1 = AiAgentGuides.step(_bot.getName(), plan, cond);
		final boolean own = !q.items().isEmpty() && !AiRecipeQuest.keyHeld(q, id -> player.getInventory().getInventoryItemCount(id, -1));
		if (!own)
		{
			callForQuest(player, plan, !pays && (now1 != null) && "hunt".equals(now1.kind()) && (now1.npc() == 0), now);
			return null;
		}
		if (_openHandIn && (count < _handInHave))
		{
			_handInHave = count;
			_openTalks = 0;
			if (!pays)
			{
				_openHandIn = false;
				finished(player, plan);
				return false;
			}
		}
		if (pays)
		{
			_openHandIn = true;
			_handInHave = count;
			_activity = "по квесту «" + plan.name() + "» несёшь добытое " + plan.startName();
			if (!_asked.contains(plan.startNpc()))
			{
				return talkTo(player, plan, plan.startNpc(), plan.startXyz(), "сдать добытое");
			}
			if (++_openTalks > 3)
			{
				drop("сдать добытое не вышло: " + plan.startName() + " не берёт", "recipe quest hand-in refused 3 times (" + count + " items)", AiQuestLog.CODE_STUCK_STEP);
				return false;
			}
			_asked.clear(); // Talked and the full count is still here: once more.
			return true;
		}
		_openHandIn = false;
		callForQuest(player, plan, true, now);
		final AiQuestPlan.Step step = AiRecipeQuest.step(q, cond, now1 == null ? plan.name() : now1.title());
		_activity = "по квесту «" + plan.name() + "» добываешь: " + needText(player, step) + targetText(step);
		return huntFor(player, plan, step);
	}

	private void callForQuest(Player player, AiQuestPlan.Plan plan, boolean hunts, long now)
	{
		if (hunts && !_visitCalled && (_forced != plan.id()))
		{
			_visitCalled = true;
			AiRecipeQuest.together(_bot, player, plan, false, now);
		}
	}

	private AiQuestPlan.Plan choose(Player player)
	{
		final long now = System.currentTimeMillis();
		_banned.entrySet().removeIf(e -> e.getValue() < now);
		_resting.entrySet().removeIf(e -> e.getValue() < now);
		if (_suggestedUntil < now)
		{
			_suggested = 0;
		}
		final int level = player.getLevel();
		final int classId = player.getPlayerClass().getId();
		// 1. Profession quests the bot decided to do (owner quiz 18.12: from the level of the proof quests themselves, proofStart).
		final AiQuestPlan.Change change = targetChange(player);
		if ((change != null) && (level >= proofStart(change, classId)) && change.complete() && prefersQuest())
		{
			final List<AiQuestPlan.Plan> proofs = proofQuests(player, change);
			// ADR-0058 (owner quiz 13.12): every proof quest given up by this bot itself (_banned) - the profession is bought; no quest is
			// closed for everybody any more, so only the bot's own give-ups count.
			if (!proofs.isEmpty() && proofs.stream().allMatch(p -> _banned.containsKey(p.id())) && (level >= change.level()) && AiBrain.classManagerOpen())
			{
				_profByQuest = false; // Every proof quest failed: buy it now (AiReflex).
				if (dbg())
				{
					dbg("PROFESSION: every proof quest given up - buys it");
				}
				_bot.onLevelUp();
				return null;
			}
			for (AiQuestPlan.Plan p : proofs)
			{
				final QuestState pq = player.getQuestState(p.script());
				if (!_banned.containsKey(p.id()) && (level >= p.min()) && (((pq != null) && !pq.isCreated()) || (offered(p, player) != Boolean.FALSE)))
				{
					if (dbg())
					{
						dbg("CHOSE profession quest #" + p.id() + " " + p.name() + " for " + PlayerClass.getPlayerClass(change.to()));
					}
					_bot.event("quest", "иду делать квест на профессию: «" + p.name() + "»");
					return p;
				}
			}
		}
		for (AiData.RecipeQuest q : AiData.getRecipeQuests())
		{
			final AiQuestPlan.Plan p = _banned.containsKey(q.id()) || !AiRecipeQuest.paysNow(player, q.id()) ? null : AiQuestPlan.get(q.id());
			if (p != null)
			{
				if (dbg())
				{
					dbg("CHOSE quest #" + p.id() + " " + p.name() + ": the whole count is in the bag - hands it in first");
				}
				return p; // ADR-1010: collected in a pack or before the rest - no level, no pause counts any more.
			}
		}
		// 2. Best other quest near: value per minute (travel counted), monsters not too strong.
		// Core 06.11: profitable quests and the newbie milestones are for everybody (15 of 35 bots had route GRIND and took no
		// quest at all); the career route and the time share only limit the small ones.
		final boolean gearLacks = !AiFarm.leaves(wishOf(player)).isEmpty(); // ADR-1008: the goal of its gear lacks something it may farm.
		final boolean shareSpent = (_onlineMs > (20 * 60_000)) && (((double) _questMs / _onlineMs) > (gearLacks ? AiQuestWork.GEAR_QUEST_SHARE : MAX_QUEST_SHARE));
		final boolean smallOnes = _bot.getCareer().wantsSideQuests() && !shareSpent;
		final String done = player.getVariables().getString(VAR_DONE, "");
		final AiRoutes.Field field = AiRoutes.field(player.getX(), player.getY(), player.getZ(), player.getLevel(), _bot.getName());
		// R5-W: the way to the start NPC by the journey planner (walking, teleports within the bot's adena, SoE), not walking only.
		final AiJourney.Reach reach = AiJourney.reach(field, AiJourney.budget(player.getAdena()), _bot.escapeArrival());
		AiQuestPlan.Plan best = null;
		double bestScore = 0;
		double bestLoad = 1.0;
		int bestThere = 0;
		int candidates = 0;
		int crowded = 0;
		final int[] village = homeVillage(player); // ADR-0086: the start NPC of the race's own beginner-shot quest stands in its village.
		for (AiQuestPlan.Plan p : AiQuestPlan.all())
		{
			final boolean wanted = AiRecipeQuest.wanted(_bot, player, p.id()); // ADR-1010: one of its rewards is lacking.
			if (p.kinds().contains("prof1") || p.kinds().contains("prof2") || _banned.containsKey(p.id()) || _resting.containsKey(p.id()) || isleWaits(p) || refusedToAll(p.id(), level) || AiLearned.isNpcBanned(p.startNpc()) || (level < p.min()) || (level > (p.max() > 0 ? p.max() : p.min() + 12)) || (!p.classes().isEmpty() && !p.classes().contains(classId)) || (!wanted && done.contains("," + p.id() + ",")) || (p.startXyz().length < 3))
			{
				continue;
			}
			final QuestState qs = player.getQuestState(p.script());
			if ((qs != null) && qs.isCompleted())
			{
				continue;
			}
			if ((AiQuestPlan.extra(p.id()).inside() != null) && ((qs == null) || !qs.isStarted()))
			{
				continue; // ADR-0147: taken only inside its quest (stageQuests); one already begun is finished like any other.
			}
			if (!mobsFit(p, level) || (AiRecipeQuest.mobMax(p.id()) > (level + MOB_LEVEL_ABOVE)) || (level < AiCoach.deadlyLevel(p.id())))
			{
				continue; // Core 16.11: a hunting place where 3+ bots died from monsters far above them waits for the level.
			}
			// ADR-0086 (owner quiz 19.12, the run of 19.12: 89 of 101 bots of every race flew to Talking Island for Bring Wolf Pelts): below
			// level 10 a quest without beginner shots is taken only around the bot's own starting village. The shot quest of another
			// race (Q257 has no race check: the orcs of Talking Island fed every race) is "with shots" only when the bot's own one does
			// not fit it.
			if ((level < AiQuestWork.HOME_QUEST_BELOW) && AiQuestWork.awayFromHome(level, shotsFarFromHome(player, p, level, classId), (qs != null) && !qs.isCreated(), village, p.startXyz()))
			{
				continue;
			}
			double load = 1.0;
			int there = 0;
			if ((qs == null) || qs.isCreated())
			{
				// ADR-0056 (owner quiz 12.12): more bots at the quest's monsters than they can feed - another quest that fits is taken;
				// the word is CROWDED, never mixed with the broken ones (GIVEN UP / TROUBLE).
				there = AiQuestWork.huntingNow(p.id(), _bot.getName(), now);
				final int monsters = huntMonsters(p);
				load = AiQuestWork.loadFactor(there, monsters); // ADR-0086: the hunt takes this many times longer with the bots already there.
				if (AiQuestWork.crowded(there, monsters))
				{
					crowded++;
					if (dbg() && ((now - _crowdLogged.getOrDefault(p.id(), 0L)) > (10 * 60_000)))
					{
						_crowdLogged.put(p.id(), now);
						dbg("QUEST #" + p.id() + " " + p.name() + " CROWDED: " + there + " bots at its " + monsters + " monsters - skipped for another quest (the quest is fine)");
					}
					continue;
				}
			}
			final double way = AiJourney.toPoint(reach, p.startXyz()[0], p.startXyz()[1], p.startXyz()[2]).cost();
			if (way > MAX_START_WAY)
			{
				continue;
			}
			if (((qs == null) || qs.isCreated()) && (offered(p, player) == Boolean.FALSE))
			{
				continue; // Core 07.11d: the NPC would not give it to this character (race, class, level, an item, a quest before it).
			}
			if (SECOND_SHOT_QUESTS.contains(p.id()) && firstShotsPending(player, level, classId))
			{
				continue; // The first beginner-shot quest of the race first: done later, both rewards are got.
			}
			final AiData.CraftQuest cq = AiData.getCraftQuest(p.id());
			final AiData.QuestOption exGoal = (cq != null) && "exchange".equals(cq.mode()) ? exchangeGoal(player, cq) : null;
			// Core 16.11d: an open hunt of a random / choice reward (Q617 / Q619: 1000 items) takes its need of items.
			final boolean openCraft = (cq != null) && (exGoal == null) && !p.steps().isEmpty() && openHunt(p, p.steps().get(0));
			// ADR-0086 (owner quiz 19.12, "the price of a quest by its load"): the plan's minutes times the load of its monsters - the more
			// bots hunt them, the less the quest pays, and the bots part over the quests and the villages by themselves.
			final double minutes = (AiRecipeQuest.minutes(p) * load) + (way / WAY_PER_MIN) + 2 + (exGoal == null ? 0 : exGoal.cost() * EXCHANGE_MIN_PER_ITEM) + (openCraft ? cq.need() * EXCHANGE_MIN_PER_ITEM : 0); // Core 14.11
			final long value = value(player, p);
			final boolean milestone = newbieShots(player, p) > 0;
			final double score = ((value + 500.0) / minutes) * AiQuestWork.gearFactor(gearLacks, milestone || (cq != null)) * AiRecipeQuest.factor(wanted) * (p.id() == _suggested ? 100 : 1); // +500: every quest is also exp, journal and talk for the bot. ADR-1008.
			if (!milestone && !wanted && (score < PROFIT_SCORE) && !smallOnes)
			{
				continue;
			}
			if (AiQuestWork.moneyOnly(level, milestone || wanted || (cq != null) || (p.id() == _suggested), (qs != null) && qs.isStarted()))
			{
				continue; // ADR-1011 (owner quiz 01.01.2027): from 16 no quest for money and experience alone - the hunt and the farm of the gear.
			}
			candidates++;
			if (score > bestScore)
			{
				bestScore = score;
				best = p;
				bestLoad = load;
				bestThere = there;
			}
		}
		if (best != null)
		{
			// ADR-0086: the bot counts at the quest's monsters from the choice on (the first minutes of a new world: everybody chose
			// at once, nobody was "there" yet); the hunt itself keeps the mark fresh (huntFor), the end of the quest takes it away.
			AiQuestWork.noteHunting(best.id(), _bot.getName(), now);
		}
		if (dbg() && (best != null))
		{
			dbg("CHOSE quest #" + best.id() + " " + best.name() + " (Lv " + best.min() + "-" + (best.max() > 0 ? best.max() : "?") + ", " + best.steps().size() + " steps, ~" + (int) best.minutes() + " min, value " + value(player, best) + (newbieShots(player, best) > 0 ? " incl. " + newbieShots(player, best) + " beginner shots" : "") + ", score " + String.format("%.0f", bestScore) + (bestLoad > 1.0 ? ", load x" + String.format("%.1f", bestLoad) + " (" + bestThere + " bots at its monsters)" : "") + ") of " + candidates + " candidate(s), start " + best.startName() + (smallOnes ? "" : ", small quests off (" + (shareSpent ? "time share spent" : "route GRIND") + ")"));
		}
		else if (dbg() && (candidates == 0) && (crowded > 0))
		{
			dbg("QUESTS CROWDED: " + crowded + " fitting quest(s) are crowded and no other fits Lv " + level + " - hunts for the level, they are looked at again every minute");
		}
		else if (dbg() && (candidates == 0) && !smallOnes)
		{
			dbg("no profitable quest near (score >= " + (int) PROFIT_SCORE + " or newbie shots); small ones off: " + (shareSpent ? "quests took " + (100 * _questMs / Math.max(1, _onlineMs)) + "% of the time online" : "career route GRIND"));
		}
		return best;
	}

	/** Plan value for this bot: the plan's adena / items / exp plus the beginner shots the bot would still get. */
	private static long value(Player player, AiQuestPlan.Plan p)
	{
		final int shots = newbieShots(player, p);
		long base = p.value() + (shots == 0 ? 0 : shots * (long) (spiritShotsFor(player, p) ? SPIRITSHOT_PRICE : SOULSHOT_PRICE)) + (openHunt(p, p.steps().isEmpty() ? null : p.steps().get(0)) ? 1000 : 0);
		// ADR-0147 (owner 28.12: "let them do the ears quest too"): something to wear for the looks the bot does not own yet.
		final Set<Integer> wear = AiQuestPlan.extra(p.id()).wear();
		base += AiQuestWork.lookValue(!wear.isEmpty(), wear.stream().anyMatch(i -> player.getInventory().getItemByItemId(i) != null));
		final AiData.CraftQuest cq = AiData.getCraftQuest(p.id());
		return cq == null ? base : Math.max(base, craftValue(player, cq));
	}

	// ---------------------------------------------------------------- Core 14.11: resource quests (kb\craft_quests.json)

	/** Core 14.11: a reward the bot's craft goal still lacks is worth this many times its value (others: resale to the bots). */
	private static final double WISHED_WEIGHT = 3.0;
	private static final double SPARE_WEIGHT = 0.5;
	/** Core 14.11: minutes per quest item of an exchange quest (Q640: about one fang a kill). */
	private static final double EXCHANGE_MIN_PER_ITEM = 0.4;

	private static AiBrain.Wish wishOf(Player player)
	{
		final AiBot bot = AiBotManager.getInstance().getBot(player.getName());
		return bot == null ? new AiBrain.Wish(Map.of(), List.of()) : bot.getGoals().getWish();
	}

	/** Core 14.11: what one reward is worth to this bot (its goal's missing items count {@value #WISHED_WEIGHT} times). */
	private static long optionValue(AiData.QuestOption o, AiBrain.Wish wish)
	{
		if (o.item() <= 0)
		{
			return o.adena();
		}
		// Core 26.11b: the next grade's stock (S recipes and parts from Lv 70 - AiCraft.stock) is wished too.
		final int wished = Math.min(o.count(), wish.missing().getOrDefault(o.item(), 0) + wish.stock().getOrDefault(o.item(), 0));
		// Core 16.11d: at the market's price (an A / S recipe is worth millions to the bots and the players - kb/market_prices.json).
		final long market = AiBazaarBot.value(o.item());
		final long unit = market > 0 ? market : AiCraftChain.unitValue(o.item());
		return o.adena() + (long) ((wished * unit * WISHED_WEIGHT) + ((o.count() - wished) * unit * SPARE_WEIGHT));
	}

	/** Core 14.11: value of one turn-in of a resource quest for this bot (best choice; the average of a random reward). */
	private static long craftValue(Player player, AiData.CraftQuest q)
	{
		final AiBrain.Wish wish = wishOf(player);
		if ("random".equals(q.mode()) || "books".equals(q.mode()))
		{
			double v = 0;
			for (AiData.QuestOption o : q.options())
			{
				v += optionValue(o, wish) * (o.chance() > 0 ? o.chance() : 1.0 / q.options().size());
			}
			return (long) v;
		}
		long best = 0;
		for (AiData.QuestOption o : q.options())
		{
			best = Math.max(best, optionValue(o, wish));
		}
		return best;
	}

	/** Core 14.11: the reward an exchange quest hunts for - the most valuable to the bot per quest item. */
	private static AiData.QuestOption exchangeGoal(Player player, AiData.CraftQuest q)
	{
		final AiBrain.Wish wish = wishOf(player);
		AiData.QuestOption best = null;
		double bestPer = -1;
		for (AiData.QuestOption o : q.options())
		{
			final double per = optionValue(o, wish) / (double) Math.max(1, o.cost());
			if (per > bestPer)
			{
				bestPer = per;
				best = o;
			}
		}
		return best;
	}

	/** Core 14.11: quest items an open hunt collects before the hand-in (an exchange quest: the cost of the reward it hunts for). */
	private int openTarget(Player player, AiQuestPlan.Plan plan)
	{
		final AiData.CraftQuest q = AiData.getCraftQuest(plan.id());
		if (q == null)
		{
			return OPEN_HUNT_ITEMS;
		}
		if (!"exchange".equals(q.mode()))
		{
			return Math.max(1, q.need()); // Core 16.11d: a random / choice reward costs the quest's need (Q617: 1000 torches).
		}
		final AiData.QuestOption goal = exchangeGoal(player, q);
		return goal == null ? OPEN_HUNT_ITEMS : Math.max(1, goal.cost());
	}

	/** Core 14.11: the cheapest reward of an exchange quest (fewer items left than that = nothing more to hand in). */
	private static int minCost(AiData.CraftQuest q)
	{
		int min = Integer.MAX_VALUE;
		for (AiData.QuestOption o : q.options())
		{
			min = Math.min(min, Math.max(1, o.cost()));
		}
		return min == Integer.MAX_VALUE ? 1 : min;
	}

	private static final Pattern DONE_LINK = Pattern.compile("(?i)done with|i'?m done|no more|that'?s all|enough");

	/**
	 * Core 14.11: the link of a resource quest's page - a reward: the one the bot's goal needs most that it can pay (exchange: any
	 * number of times, while the quest items last); other pages as usual, never the "I'm done" link that ends the quest.
	 */
	private String craftLink(Player player, String html, AiQuestPlan.Plan plan, Set<String> seen)
	{
		final AiAgentGuides.Fix fix = AiAgentGuides.fix(_bot.getName(), plan.id(), Math.max(0, _cond));
		if ((fix != null) && !fix.buttons().isEmpty())
		{
			final List<String[]> links = new ArrayList<>();
			final Matcher m = LINK.matcher(html);
			while (m.find())
			{
				if (m.group(1).equals(plan.script()))
				{
					links.add(new String[]
					{
						m.group(2).trim(),
						m.group(3).replaceAll("<[^>]*>", "")
					});
				}
			}
			final String named = AiAgentGuides.button(fix, links, seen);
			if (named != null)
			{
				return named; // ADR-0095: the button the agent's guide names.
			}
		}
		final AiData.CraftQuest q = AiData.getCraftQuest(plan.id());
		if (q == null)
		{
			return pickLink(html, plan, seen);
		}
		final Map<String, AiData.QuestOption> byEvent = new HashMap<>();
		for (AiData.QuestOption o : q.options())
		{
			byEvent.putIfAbsent(o.event(), o);
		}
		final long have = player.getInventory().getInventoryItemCount(q.collect(), -1);
		final AiBrain.Wish wish = wishOf(player);
		String best = null;
		long bestValue = -1;
		final List<String> others = new ArrayList<>();
		final Matcher m = LINK.matcher(html);
		while (m.find())
		{
			if (!m.group(1).equals(plan.script()))
			{
				continue;
			}
			final String event = m.group(2).trim();
			final String text = m.group(3).replaceAll("<[^>]*>", "");
			final AiData.QuestOption o = byEvent.get(event);
			if ((o != null) && "random".equals(q.mode()) && !event.isEmpty())
			{
				// Core 16.11d: the reward link of a random reward (Q617 31539-05, Q619 31538-09) - when the items pay for it.
				if ((have >= q.need()) && (bestValue < 0))
				{
					bestValue = craftValue(player, q);
					best = event;
				}
				continue;
			}
			if ((o != null) && !"random".equals(q.mode()))
			{
				final boolean affordable = "exchange".equals(q.mode()) ? have >= o.cost() : have >= q.need();
				final long v = optionValue(o, wish);
				if (affordable && (v > bestValue))
				{
					bestValue = v;
					best = event;
				}
				continue;
			}
			if (!seen.contains(event) && !DECLINE.matcher(text).find() && !DONE_LINK.matcher(text).find())
			{
				others.add(event);
			}
		}
		if (best != null)
		{
			final AiData.QuestOption o = byEvent.get(best);
			final boolean random = "random".equals(q.mode());
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + ": reward " + (random ? "random (" + q.options().size() + " kinds)" : AiCraftChain.names(List.of(o.item())) + " x" + o.count()) + " (" + (o.cost() > 0 ? o.cost() : q.need()) + " of " + have + " quest items, value " + bestValue + ")");
			}
			_bot.event("quest", "сдал" + _bot.getPersona().g("", "а") + " добытое по квесту «" + plan.name() + "»" + (random ? " - награда наугад" : ": " + AiCraftChain.names(List.of(o.item())) + " x" + o.count()));
			return best;
		}
		for (String e : others)
		{
			if (plan.events().contains(e))
			{
				return e;
			}
		}
		return others.isEmpty() ? null : others.get(0);
	}

	/** Mystics get spiritshots, except orcs from the level 6 quests (Q257 etc.: {@code isMageClass() && race != ORC}). */
	private static boolean spiritShotsFor(Player player, AiQuestPlan.Plan p)
	{
		return player.isMageClass() && (SECOND_SHOT_QUESTS.contains(p.id()) || (player.getRace() != org.l2jmobius.gameserver.entity.actor.enums.creature.Race.ORC));
	}

	/** Beginner shots this quest still gives this bot (0: not a shot quest, not a newbie, or the reward was already taken). */
	private static int newbieShots(Player player, AiQuestPlan.Plan p)
	{
		final boolean first = FIRST_SHOT_QUESTS.contains(p.id());
		if ((!first && !SECOND_SHOT_QUESTS.contains(p.id())) || !player.isNewbie())
		{
			return 0;
		}
		final int got = player.getVariables().getInt(VAR_NEWBIE_SHOTS, 0);
		if (got >= (first ? 1 : 2))
		{
			return 0;
		}
		if (spiritShotsFor(player, p))
		{
			return 3000;
		}
		return first ? 6000 : 7000;
	}

	/** The bot still waits for its first beginner shots and a level 6 shot quest of its race fits (level, class). */
	private static boolean firstShotsPending(Player player, int level, int classId)
	{
		if (!player.isNewbie() || (player.getVariables().getInt(VAR_NEWBIE_SHOTS, 0) >= 1))
		{
			return false;
		}
		final int id = raceShotQuest(player);
		final AiQuestPlan.Plan p = AiQuestPlan.get(id);
		return (p != null) && (level <= p.max()) && (p.classes().isEmpty() || p.classes().contains(classId)) && !player.getVariables().getString(VAR_DONE, "").contains("," + id + ",");
	}

	/** The level 6 shot quest of the bot's own starting village (Q257 has no race check in its script, but stands on Talking Island). */
	private static int raceShotQuest(Player player)
	{
		return switch (player.getRace())
		{
			case HUMAN -> 257;
			case ELF -> 260;
			case DARK_ELF -> 265;
			case ORC -> 273;
			case DWARF -> 293;
			default -> 0;
		};
	}

	/**
	 * ADR-0086: the quest gives this bot beginner shots it has no nearer way to - the reason to go to another village for it. Its own
	 * race's shot quest and the level 9-12 ones always; the level 6 shot quest of another race only when its own does not fit it.
	 */
	private static boolean shotsFarFromHome(Player player, AiQuestPlan.Plan p, int level, int classId)
	{
		if (newbieShots(player, p) <= 0)
		{
			return false;
		}
		return !FIRST_SHOT_QUESTS.contains(p.id()) || (p.id() == raceShotQuest(player)) || !firstShotsPending(player, level, classId);
	}

	/** ADR-0086: the bot's own starting village - where the start NPC of its race's beginner-shot quest stands (the KB); null - not known. */
	private static int[] homeVillage(Player player)
	{
		final AiQuestPlan.Plan p = AiQuestPlan.get(raceShotQuest(player));
		return (p == null) || (p.startXyz().length < 3) ? null : p.startXyz();
	}

	/**
	 * Open hunt step: a repeatable quest whose only hunt step has items of count 1 and no talk step after it (Q257 The Guard is
	 * Busy: amulets, necklaces or fangs, any of them, handed in to the start NPC any time). The plan's "1 of each" never happened
	 * (three monster kinds at three places), so the bot collects {@value #OPEN_HUNT_ITEMS} of any of them and hands them in.
	 */
	private static boolean openHunt(AiQuestPlan.Plan plan, AiQuestPlan.Step step)
	{
		if ((step == null) || !plan.repeatable() || !"hunt".equals(step.kind()) || step.items().isEmpty() || (step.npc() > 0) || (plan.nextTalk(step.cond()) != null))
		{
			return false;
		}
		for (AiQuestPlan.Need n : step.items())
		{
			if (n.count() != 1)
			{
				return false;
			}
		}
		return true;
	}

	private static boolean mobsFit(AiQuestPlan.Plan p, int level)
	{
		for (AiQuestPlan.Step s : p.steps())
		{
			if (s.mobMax() > (level + MOB_LEVEL_ABOVE))
			{
				return false;
			}
		}
		return true;
	}

	private void finished(Player player, AiQuestPlan.Plan plan)
	{
		LOGGER.info("AiBot: " + _bot.getName() + " finished quest " + plan.id() + " " + plan.name() + ".");
		if (dbg())
		{
			dbg("QUEST #" + plan.id() + " " + plan.name() + " DONE in " + ((System.currentTimeMillis() - _activeSince) / 60_000) + " min, adena " + player.getAdena());
		}
		if (_cond > 0)
		{
			passed(plan.id(), _cond, System.currentTimeMillis());
			AiAgentGuides.passed(_bot.getName(), plan.id(), _cond);
		}
		_bot.event("quest", "сдал квест «" + plan.name() + "»");
		journal(plan, AiQuestLog.Ev.DONE, _cond, "", "done in " + ((System.currentTimeMillis() - _activeSince) / 60_000) + " min");
		forcedEnded(plan);
		_bot.getRescue().questEnded(plan.id());
		if (plan.repeatable())
		{
			final String done = player.getVariables().getString(VAR_DONE, ",");
			if (!done.contains("," + plan.id() + ",")) // ADR-1010: a recipe quest is done many times.
			{
				player.getVariables().set(VAR_DONE, (done.isEmpty() ? "," : done) + plan.id() + ",");
			}
		}
		end();
		_bot.equipBestNow(); // Rewards are often armor / weapons.
		// ADR-0147 (owner 28.12: "and put them on afterwards"): the hair accessory the quest gave.
		for (int item : AiQuestPlan.extra(plan.id()).wear())
		{
			if (AiAct.wear(_bot, item) && dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + ": put on the reward, item " + item);
			}
		}
		// ADR-0147: a quest taken inside another one is done - back to the one that waits (stageQuests).
		final int resume = _resume;
		if ((resume > 0) && (resume != plan.id()))
		{
			_resume = 0;
			if (_forced == 0)
			{
				_forcedOver = false;
				_forcedStrict = false;
				_forced = resume;
			}
		}
	}

	/** R4-fix2b: AiCoach - the quest waits until then or until this level (whichever comes first). */
	private volatile long _pausedUntil;
	private volatile int _pausedLevel;
	private volatile long _pauseBegan;
	private volatile int _pauseBeganLevel;

	void pause(long until, int level)
	{
		// ADR-0056 (owner quiz 12.12; run 12.12: 20 pauses of 3 h and 20 of 6 h - the bots forgot their quests): any pause is at most
		// PAUSE_MAX_MS or PAUSE_MAX_LEVELS levels, counted from its first death - one more death while it lasts does not make it longer.
		final long now = System.currentTimeMillis();
		final Player player = _bot.getPlayer();
		if ((_pausedUntil == 0) || (now >= _pausedUntil))
		{
			_pauseBegan = now;
			_pauseBeganLevel = player == null ? level - 1 : player.getLevel();
		}
		_pausedUntil = AiQuestWork.pauseUntil(until, _pauseBegan);
		_pausedLevel = AiQuestWork.pauseLevel(level, _pauseBeganLevel);
		until = _pausedUntil;
		level = _pausedLevel;
		if (dbg())
		{
			dbg("PAUSED until +" + ((until - System.currentTimeMillis()) / 60_000) + " min or Lv " + level + " (AiCoach: weaker monsters first)");
		}
	}

	/** ADR-0130: {@link #isPaused} without ending the pause - other bots' threads ask it too. */
	boolean waitsPause(Player player)
	{
		return (System.currentTimeMillis() < _pausedUntil) && (player.getLevel() < _pausedLevel);
	}

	private boolean isPaused(Player player)
	{
		if (_pausedUntil == 0)
		{
			return false;
		}
		if ((System.currentTimeMillis() >= _pausedUntil) || (player.getLevel() >= _pausedLevel))
		{
			_pausedUntil = 0;
			if (dbg())
			{
				dbg("RESUMED (Lv " + player.getLevel() + ") - back to the quest");
			}
			return false;
		}
		return true;
	}

	/** R4-fix2b: a need for help that is not about a dropped quest (AiCoach: "нужна пати"). */
	void noteHelp(String what)
	{
		_helpNeed = what;
		_helpNeedAt = System.currentTimeMillis();
	}

	/** R4-fix2: what help the bot needs and since when (kept {@value #HELP_KEEP_MS} ms; AiBot asks for it in chat). */
	private volatile String _helpNeed;
	private volatile long _helpNeedAt;
	private static final long HELP_KEEP_MS = 60 * 60_000;

	/** R4-fix3: where the help is needed (the place to be led to), its name, the teleport fee, whether a guide is wanted. */
	private volatile int[] _helpTarget;
	private volatile String _helpTargetName;
	private volatile int _helpFee;
	private volatile boolean _helpGuide;

	private void needHelp(AiQuestPlan.Plan plan, String what)
	{
		needHelp(plan, what, null, null, 0, false);
	}

	/**
	 * R4-fix3: the need with its facts: {@code {adena}} in the text is filled in with the bot's adena when read (30.10: Zarard
	 * shouted "у меня 100" holding 2783); a need for money ends by itself once the bot has it.
	 */
	private void needHelp(AiQuestPlan.Plan plan, String what, int[] target, String targetName, int fee, boolean guide)
	{
		_helpNeed = "квест «" + plan.name() + "» брошен: " + what;
		_helpNeedAt = System.currentTimeMillis();
		_helpTarget = target;
		_helpTargetName = targetName;
		_helpFee = fee;
		_helpGuide = guide;
		if (dbg())
		{
			dbg("QUEST #" + plan.id() + " NEEDS HELP: " + what + (guide ? " [guide wanted]" : "") + (fee > 0 ? " [fee " + fee + "]" : ""));
		}
	}

	/** R4-fix2: the help the bot needs with a quest it had to give up, or {@code null}. */
	String helpNeed()
	{
		final String need = _helpNeed;
		if ((need == null) || ((System.currentTimeMillis() - _helpNeedAt) >= HELP_KEEP_MS))
		{
			return null;
		}
		final Player player = _bot.getPlayer();
		final long adena = player == null ? 0 : player.getAdena();
		if (_helpGuide && (_helpTarget != null) && AiLearned.hasRouteTo(_helpTarget[0], _helpTarget[1]))
		{
			// Core 06.11b (Bezique): somebody showed the way to another bot meanwhile - every bot knows it now.
			if (dbg())
			{
				dbg("QUEST help need solved: the way to " + _helpTargetName + " was learned (by " + AiLearned.taughtBy(_helpTarget[0], _helpTarget[1]) + ") - the quest may be taken again");
			}
			helpReceived();
			return null;
		}
		if ((_helpFee > 0) && (adena >= (_helpFee + 300)))
		{
			if (dbg())
			{
				dbg("QUEST help need solved by itself: has " + adena + " adena for the " + _helpFee + " teleport - the quest may be taken again");
			}
			helpReceived();
			return null;
		}
		return need.replace("{adena}", String.valueOf(adena));
	}

	/** R4-fix3: the place the bot wants to be led to (a guide is wanted), or {@code null}. */
	String guideNeed()
	{
		return _helpGuide && (helpNeed() != null) ? _helpTargetName : null;
	}

	/** R4-fix3: coordinates of {@link #guideNeed()}, or {@code null}. */
	int[] guideTarget()
	{
		return _helpGuide && (helpNeed() != null) ? _helpTarget : null;
	}

	/** R4-fix2: a player helped (showed the way, gave money) - the given-up quests may be chosen again. */
	void helpReceived()
	{
		_helpNeed = null;
		_helpTarget = null;
		_helpTargetName = null;
		_helpFee = 0;
		_helpGuide = false;
		_banned.clear();
		_resting.clear();
		_nextChoose = 0;
	}

	private static String npcText(int npcId)
	{
		final AiKb.Npc npc = AiKb.getNpc(npcId);
		return npc == null ? "NPC " + npcId : npc.name() + (npc.region() == null || npc.region().isEmpty() ? "" : " (" + npc.region() + ")");
	}

	/**
	 * Core 06.11 (user: "the bot must try to finish the quest, not drop it"): a quest problem goes to the rescue ladder (AiRescue) -
	 * the quest waits, the need set by {@link #needHelp} (target, fee, guide) tells it where and what; only a quest that already had
	 * its climbs is dropped.
	 */
	private void rescueOrDrop(AiRescue.Kind kind, String say, String why, String code)
	{
		final AiQuestPlan.Plan plan = _active;
		final boolean deadly = (kind == AiRescue.Kind.NO_WAY) && (_bot.getHunt().isQuestBlockedByDeadly() || _bot.getMove().blockedByDeadly()); // User quiz 25.12.
		if (plan != null)
		{
			AiAgentGuides.failed(_bot.getName(), plan.id(), Math.max(0, _cond), why);
		}
		// ADR-0058 (owner quiz 13.12; run 12.12: 53 bots dropped 8 quests shut to all bots): a stuck step is counted for the
		// developer's TROUBLE log line only (a pass of the step silences it); the bot itself always goes on to the rescue ladder.
		if ((plan != null) && (kind == AiRescue.Kind.CONFUSED))
		{
			AiTutor.quest(_bot, plan.id(), plan.name(), _cond, _activity == null ? "" : _activity, why); // ADR-0091: the cloud tutor looks at this bot's step, off this thread.
			noteStuck(plan, _cond);
		}
		if ((plan != null) && _bot.getRescue().onProblem(plan, kind, say, _helpTarget, _helpTargetName, kind == AiRescue.Kind.NO_MONEY ? _helpFee : 0))
		{
			_bot.getHunt().setQuestTarget(null, null, false);
			_rescueCode = code; // ADR-0059: the ladder's give-up drops the quest with the code of this problem.
			journal(plan, AiQuestLog.Ev.PROBLEM, _cond, code, kind + ": " + why);
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + " PROBLEM (" + kind + "): " + why + " - not given up, rescue ladder");
			}
			return;
		}
		if ((plan != null) && deadly && AiQuestMates.covers(plan))
		{
			// User quiz 25.12: the way past monsters far above the bot is shut to it for a while - the quest of the second profession is
			// never given up for that (ADR-0122), the step waits until the closures end.
			_bot.getHunt().setQuestTarget(null, null, false);
			journal(plan, AiQuestLog.Ev.PROBLEM, _cond, code, kind + ": " + why);
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + ": deadly monsters on every way to the step - it waits, the quest stays");
			}
			pause(System.currentTimeMillis() + AiRoutes.SHUT_MS, (_bot.getPlayer() == null ? 1 : _bot.getPlayer().getLevel()) + 1);
			return;
		}
		drop(say, why, code);
	}

	/** ADR-0138: the bot gave Devil's Isle up until then - only this bot, only the quests hunted there, never a profession quest. */
	void leaveIsle(long until)
	{
		_isleUntil = until;
	}

	private boolean isleWaits(AiQuestPlan.Plan plan)
	{
		return (System.currentTimeMillis() < _isleUntil) && isleQuest(plan);
	}

	static boolean isleQuest(AiQuestPlan.Plan plan)
	{
		if (plan.kinds().contains("prof1") || plan.kinds().contains("prof2"))
		{
			return false;
		}
		for (AiQuestPlan.Step s : plan.steps())
		{
			if ((s.spots().length > 0) && AiConflict.onIsle(s.spots()[0][0], s.spots()[0][1]))
			{
				return true;
			}
		}
		return false;
	}

	/** Gives up the quest at hand with the reason code ({@link AiQuestLog#CODES}): the bot's own pause of it, the journal's DROPPED. */
	private void drop(String say, String why, String code)
	{
		drop(say, why, code, AiQuestLog.Ev.DROPPED);
	}

	/** @param ev DROPPED, or REFUSED for the start NPC's refusal (one journal event for one end of the quest) */
	private void drop(String say, String why, String code, AiQuestLog.Ev ev)
	{
		final AiQuestPlan.Plan plan = _active;
		if (plan != null)
		{
			_banned.put(plan.id(), System.currentTimeMillis() + BAN_MS);
			LOGGER.info("AiBot: " + _bot.getName() + " gives up quest " + plan.id() + " " + plan.name() + ": " + why + " [" + code + "].");
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + " GIVEN UP [" + code + "]: " + why + " (not chosen for " + (BAN_MS / 60_000) + " min)");
			}
			_bot.event("quest", "бросил квест «" + plan.name() + "»: " + say);
			journal(plan, ev, _cond, code, why);
			forcedEnded(plan);
			_bot.getRescue().questEnded(plan.id());
		}
		_rescueCode = AiQuestLog.CODE_OTHER;
		_resume = 0; // ADR-0147: a quest of a chain is given up - the one that waited is not gone back to by force.
		end();
	}

	// ---------------------------------------------------------------- ADR-0059: the quest journal, the forced quest, the GM

	/** One event of the quest journal (AiQuestLog) with the bot's place. */
	private void journal(AiQuestPlan.Plan plan, AiQuestLog.Ev ev, int cond, String code, String why)
	{
		final Player player = _bot.getPlayer();
		AiQuestLog.note(_bot.getName(), plan.id(), plan.name(), ev, cond, code, why, player == null ? 0 : player.getX(), player == null ? 0 : player.getY(), player == null ? 0 : player.getZ());
	}

	/**
	 * The start NPC refused: PREREQ when the plan's level, class and race fit the bot and it never did the quest (something the plan does not
	 * know is needed - an item or a quest before it, a sponsor), NPC_REFUSED otherwise (the plan's own conditions, done before).
	 */
	private static String refusalCode(AiQuestPlan.Plan plan, Player player)
	{
		final QuestState qs = player.getQuestState(plan.script());
		if ((qs != null) && qs.isCompleted())
		{
			return AiQuestLog.CODE_NPC_REFUSED;
		}
		final int level = player.getLevel();
		final Set<String> races = AiQuestPlan.races(plan.id());
		final boolean fits = (level >= plan.min()) && ((plan.max() <= 0) || (level <= plan.max())) && (plan.classes().isEmpty() || plan.classes().contains(player.getPlayerClass().getId())) && (races.isEmpty() || races.contains(player.getRace().name()));
		return fits ? AiQuestLog.CODE_PREREQ : AiQuestLog.CODE_NPC_REFUSED;
	}

	/** The plan is the strict forced quest (the quest lab): no pause, no "deadly level", the profession does not put it aside. */
	private boolean strictOn(AiQuestPlan.Plan plan)
	{
		return (plan != null) && _forcedStrict && (_forced == plan.id());
	}

	/** The forced quest to take now, or {@code null} (none, a strict one is over; gone from the plan - a GM's "take" is forgotten). */
	private AiQuestPlan.Plan forcedPick()
	{
		final int forced = _forced;
		if ((forced <= 0) || _forcedOver)
		{
			return null;
		}
		final AiQuestPlan.Plan plan = AiQuestPlan.get(forced);
		if ((plan == null) && !_forcedStrict)
		{
			_forced = 0;
		}
		return plan;
	}

	/** The forced quest was done / dropped / refused: a strict one stays over (no other quest), a GM's "take" is forgotten. */
	private void forcedEnded(AiQuestPlan.Plan plan)
	{
		if (_forced != plan.id())
		{
			return;
		}
		if (_forcedStrict)
		{
			_forcedOver = true;
		}
		else
		{
			_forced = 0;
		}
	}

	/** The GM's requests, in the bot's own tick: the drop of the quest at hand; a strict forced quest leaves the other quest without a pause. */
	private void requests()
	{
		final String gm = _gmDrop;
		if (gm != null)
		{
			_gmDrop = null;
			if (_active != null)
			{
				drop("ГМ велел бросить квест", "GM: " + gm, AiQuestLog.CODE_GM);
			}
		}
		final AiQuestPlan.Plan active = _active;
		final int forced = _forced;
		if ((forced > 0) && _forcedStrict && !_forcedOver && (active != null) && (active.id() != forced))
		{
			if (dbg())
			{
				dbg("QUEST #" + active.id() + " " + active.name() + ": left without a pause for the forced quest #" + forced);
			}
			journal(active, AiQuestLog.Ev.DROPPED, _cond, AiQuestLog.CODE_GM, "left for the forced quest #" + forced);
			_bot.getRescue().questEnded(active.id());
			end();
		}
	}

	/**
	 * Forces a quest on the bot. {@code strict} (the quest lab): only this quest - past {@link #choose}, no level / class / pause / crowd /
	 * "deadly level" filter, the profession does not put it aside, after it is done / dropped / refused no other quest is taken; the quest at
	 * hand is left without a pause. Not strict (the GM's "take"): the quest is the next one, its pause is lifted, after its end the bot lives
	 * as usual.
	 * @return "" = accepted, else why not (English: the GM's client has no Cyrillic)
	 */
	String force(int questId, boolean strict)
	{
		final AiQuestPlan.Plan plan = AiQuestPlan.get(questId);
		if (plan == null)
		{
			return "quest #" + questId + " is not in the quest plan";
		}
		final Player player = _bot.getPlayer();
		final QuestState qs = player == null ? null : player.getQuestState(plan.script());
		if ((qs != null) && qs.isCompleted() && !plan.repeatable())
		{
			return "quest #" + questId + " " + plan.name() + " is done already (not repeatable)";
		}
		final AiQuestPlan.Plan active = _active;
		if (!strict && (active != null) && (active.id() != questId))
		{
			return "another quest is on: #" + active.id() + " " + active.name() + " (drop it first)";
		}
		_banned.remove(questId);
		_forcedOver = false;
		_forcedStrict = strict;
		_forced = questId; // Last: the tick reads _forced first.
		_nextChoose = 0;
		LOGGER.info("AiBot: " + _bot.getName() + " is forced on quest " + questId + " " + plan.name() + (strict ? " (strict)." : " (next quest)."));
		if (dbg())
		{
			dbg("FORCE quest #" + questId + " " + plan.name() + (strict ? " (strict: only this quest)" : " (next quest)"));
		}
		return "";
	}

	/** @return the id of the forced quest (also a strict one that is over), or 0 */
	int forced()
	{
		return _forced;
	}

	/** The quest is no longer forced: the quest at hand goes on as a usual one, the bot chooses its quests again. */
	void unforce()
	{
		_forced = 0;
		_forcedStrict = false;
		_forcedOver = false;
		_nextChoose = 0;
	}

	/**
	 * The GM gives up the bot's quest: like its own give-up (its pause, code GM), applied by the bot's next quest tick.
	 * @return "" = done on the next tick, else why not
	 */
	String gmDrop(String why)
	{
		final AiQuestPlan.Plan active = _active;
		if (active == null)
		{
			return "the bot has no quest on";
		}
		_gmDrop = (why == null) || why.isBlank() ? "by the GM" : why.trim();
		return "";
	}

	/** The bot's own pauses of quests (its give-ups, AiCoach's pause, the start NPCs' cached answers) are lifted; the choice runs at once. */
	void resetBans()
	{
		_banned.clear();
		_resting.clear();
		_offers.clear();
		_pausedUntil = 0;
		_nextChoose = 0;
	}

	/** {@code //aibot quest <bot> status}: the quest at hand, the step, the minutes, the forced quest, the pauses with the minutes left. */
	List<String> status()
	{
		final List<String> out = new ArrayList<>();
		final long now = System.currentTimeMillis();
		final AiQuestPlan.Plan plan = _active;
		if (plan == null)
		{
			out.add("quest: none");
		}
		else
		{
			out.add("quest: #" + plan.id() + " " + plan.name() + ", cond " + _cond + ", " + ((now - _activeSince) / 60_000) + " min (step " + ((now - _condSince) / 60_000) + " min)" + (_bot.getRescue().holds() ? ", rescue ladder" : ""));
		}
		final int forced = _forced;
		if (forced > 0)
		{
			final AiQuestPlan.Plan f = AiQuestPlan.get(forced);
			out.add("forced: #" + forced + (f == null ? "" : " " + f.name()) + (_forcedStrict ? " (strict" + (_forcedOver ? ", over - no other quest)" : ")") : " (next quest)"));
		}
		else
		{
			out.add("forced: none");
		}
		if (_gmDrop != null)
		{
			out.add("GM drop waits for the next quest tick");
		}
		if (_pausedUntil > now)
		{
			out.add("paused (weaker monsters first): " + ((_pausedUntil - now) / 60_000) + " min more or Lv " + _pausedLevel);
		}
		final List<Map.Entry<Integer, Long>> bans = new ArrayList<>(_banned.entrySet());
		bans.sort(Map.Entry.comparingByKey());
		for (Map.Entry<Integer, Long> e : bans)
		{
			if (e.getValue() > now)
			{
				final AiQuestPlan.Plan b = AiQuestPlan.get(e.getKey());
				out.add("given up #" + e.getKey() + (b == null ? "" : " " + b.name()) + ": " + (((e.getValue() - now) / 60_000) + 1) + " min more");
			}
		}
		return out;
	}

	private void end()
	{
		scriptOver();
		if (_active != null)
		{
			AiQuestWork.leftHunting(_active.id(), _bot.getName());
		}
		_probe.reset();
		_killsById.clear();
		_reasks = 0;
		_lastAsked = 0;
		_openHandIn = false;
		_openTalks = 0;
		_active = null;
		_activity = null;
		_cond = -1;
		_started = false;
		_asked.clear();
		_nextChoose = 0;
		_bot.getHunt().setQuestTarget(null, null, false);
	}

	/** Forget decisions after a class change (the next tier decides again). */
	void onClassChanged()
	{
		_profByQuest = null;
		_profTier = -1;
	}

	// ---------------------------------------------------------------- class change at the village master

	/**
	 * Proof items + level: walk to the nearest village master of the change and send the class-change event, as a player's
	 * click on "I want to become ..." does.
	 * @return {@code true} while busy with it
	 */
	private boolean profession(Player player)
	{
		final AiQuestPlan.Change change = targetChange(player);
		if ((change == null) || (player.getLevel() < change.level()) || !hasAll(player, change.items()))
		{
			return false;
		}
		int[] master = null;
		for (int[] m : change.masters())
		{
			if ((master == null) || (Math.hypot(m[1] - player.getX(), m[2] - player.getY()) < Math.hypot(master[1] - player.getX(), master[2] - player.getY())))
			{
				master = m;
			}
		}
		if (master == null)
		{
			return false;
		}
		_activity = "идёшь к мастеру гильдии сменить профессию на " + PlayerClass.getPlayerClass(change.to());
		final AiHunt hunt = _bot.getHunt();
		if (Math.hypot(master[1] - player.getX(), master[2] - player.getY()) > NEAR_NPC)
		{
			hunt.setQuestTarget(new AiData.Zone(-600_000 - master[0], "мастер " + master[0], master[1], master[2], master[3], 500, 1, 99, 1, 0, 0, "", null), Set.of(), true);
			return false;
		}
		final int masterId = master[0];
		final Npc npc = AiSocial.findNpc(player, NEAR_NPC + 1500, n -> n.getId() == masterId);
		if (npc == null)
		{
			return false;
		}
		if (player.calculateDistance2D(npc) > NPC_INTERACT)
		{
			hunt.setHunting(false);
			_bot.getMove().goNpc(npc, NPC_INTERACT - 40, "идёт к " + npc.getName() + " сменить профессию");
			return true;
		}
		changeClass(player, change, npc);
		return true;
	}

	private void changeClass(Player player, AiQuestPlan.Change change, Npc npc)
	{
		final Quest script = ScriptManager.getInstance().getScript(change.script());
		final PlayerClass before = player.getPlayerClass();
		final String res = script == null ? "no script " + change.script() : script.onEvent(change.event(), npc, player);
		final boolean changed = player.getPlayerClass().getId() == change.to();
		if (dbg())
		{
			dbg("PROFESSION at " + npc.getName() + ": " + before + " -> event " + change.event() + " (" + change.script() + "): " + (changed ? "CHANGED to " + player.getPlayerClass() : "NOT changed, answer " + res));
		}
		_bot.getHunt().setQuestTarget(null, null, false);
		if (changed)
		{
			LOGGER.info("AiBot: " + _bot.getName() + " became " + player.getPlayerClass() + " by the class quest at " + npc.getName() + ".");
			_bot.event("profession", "сдал доказательства мастеру " + npc.getName() + " и стал " + player.getPlayerClass() + " (бесплатно, квестом)");
			player.storeMe();
			onClassChanged();
			_bot.onLevelUp(); // Skills of the new class, auto skills.
		}
		else
		{
			_profByQuest = !AiBrain.classManagerOpen(); // The master refused: buy it (AiReflex) next level check; ADR-1001: closed - tries again.
			_bot.event("profession", "мастер " + npc.getName() + " не сменил профессию");
		}
	}
}
