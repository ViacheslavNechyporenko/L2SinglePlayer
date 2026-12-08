/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Quests and professions (R3): the bot takes quests like a player, walks the NPC dialogs itself, hunts quest monsters, brings
 * the items back, and changes its class at the village master with the quest's proof - or buys the profession when that is
 * cheaper for it. Part of the bot body (core calls allowed): the quest scripts are called through the same public Quest API
 * a player's click goes through (onTalk / onEvent / getHtm).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.data.SpawnTable;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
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
	/**
	 * Core 18.11 (18.11 run: 36 % of all bot time on quests, 5 handed in; #115 The Other Side of Truth alone 19 %, 0 done, 13 timeouts):
	 * a quest where this many different bots got stuck (step timeout / every NPC asked, nothing changed) within {@value #STALL_WINDOW_MS}
	 * ms is a plan problem, not a bot problem - every bot skips it for {@value #STALL_BAN_MS} ms, a bot on it at a stuck step drops it
	 * at once (no rescue ladder), and the server log says which quest and step so Claude fixes the plan.
	 */
	private static final int STALL_BOTS = 3;
	private static final long STALL_WINDOW_MS = 6 * 60 * 60_000L;
	private static final long STALL_BAN_MS = 24 * 60 * 60_000L;
	/** quest id -> stuck bot -> when (shared by every bot). */
	private static final Map<Integer, Map<String, Long>> STALLED = new ConcurrentHashMap<>();
	/** quest id -> the conds the bots got stuck at. */
	private static final Map<Integer, Set<Integer>> STALLED_CONDS = new ConcurrentHashMap<>();
	/** quest id -> until when every bot skips it. */
	private static final Map<Integer, Long> STALLED_UNTIL = new ConcurrentHashMap<>();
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
	private AiQuestPlan.Plan _active;
	private long _activeSince;
	private int _cond = -1;
	private long _condSince;
	private boolean _started;
	private boolean _openHandIn; // Core 06.11: on the way to hand in an open hunt step.
	private int _openTalks;
	private final Set<Integer> _asked = new HashSet<>(); // NPCs talked to in this cond.
	private final Map<Integer, Long> _banned = new ConcurrentHashMap<>();
	private long _nextChoose;
	private Boolean _profByQuest; // Decision for the current tier: earn (true) or buy (false); null = not decided.
	private int _profTier = -1;
	private String _activity;
	// R4-fix P2: time spent on side quests vs time online.
	private long _lastTick;
	private long _onlineMs;
	private long _questMs;
	// R4-fix U7: the bot asked its party for help with the quest / the party agreed.
	private volatile boolean _partyQuest;
	private volatile String _partyAsked;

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
		if ((tier == _profTier) && (_profByQuest != null))
		{
			if (_profByQuest && (player.getLevel() >= (AiBrain.professionLevel(tier) + PROF_QUEST_GRACE)))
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
		if ((player != null) && (_active != null) && ((player.getKarma() > 0) || isPaused(player)))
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
		if ((player == null) || player.isDead() || player.isTeleporting() || (player.isInParty() && !_partyQuest) || AiQuestPlan.all().isEmpty() || (player.getKarma() > 0))
		{
			return false; // Core 16.11: no quest (no profession run, no new quest) with a red name.
		}
		try
		{
			if (_bot.isUnderAttack())
			{
				return false; // Fight first (AiHunt).
			}
			if (profession(player))
			{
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
						drop("перепробовал" + _bot.getPersona().g("", "а") + " всё, что мог", "rescue ladder exhausted");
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
			if ((_active != null) && !_active.kinds().contains("prof1") && !_active.kinds().contains("prof2") && (proofPick(player) != null))
			{
				// Core 03.12 (user quiz 03.12): from the profession level -1 every other quest waits - the profession quest now.
				_bot.event("quest", "откладываю квест «" + _active.name() + "» - сначала профессия");
				if (dbg())
				{
					dbg("QUEST #" + _active.id() + " " + _active.name() + ": put aside - the profession quest comes first (Lv " + player.getLevel() + ")");
				}
				end();
			}
			if (_active == null)
			{
				_activity = null;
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
				_activeSince = System.currentTimeMillis();
				_cond = -1;
				_started = false;
				_asked.clear();
			}
			return work(player, _active);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBot: quest tick failed for " + _bot.getName(), e);
			if (_active != null)
			{
				drop("ошибка в квесте", "exception " + e);
			}
			return false;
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
			}
			_cond = cond;
			_condSince = now;
			_asked.clear();
		}
		if (stalledAt(plan.id(), cond))
		{
			drop("на этом шаге застряли уже многие - займусь другим", "cond " + cond + " is where " + STALL_BOTS + "+ bots got stuck (the quest is closed for every bot)");
			return false;
		}
		if (((now - _condSince) > STEP_TIMEOUT_MS) || ((now - _activeSince) > QUEST_TIMEOUT_MS))
		{
			rescueOrDrop(AiRescue.Kind.CONFUSED, "слишком долго не выходит шаг " + cond, "timeout at cond " + cond);
			return false;
		}
		AiQuestPlan.Step step = plan.step(cond);
		if (step == null)
		{
			step = new AiQuestPlan.Step(cond, "ask", 0, null, List.of(), Set.of(), new int[0][], "", 0);
		}
		switch (step.kind())
		{
			case "talk":
			{
				_activity = "по квесту «" + plan.name() + "» идёшь к NPC (" + step.title() + ")";
				if (!_asked.contains(step.npc()))
				{
					return talkTo(player, plan, step.npc(), step.xyz(), step.title());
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
			default:
			{
				_activity = "по квесту «" + plan.name() + "» расспрашиваешь NPC";
				return ask(player, plan);
			}
		}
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
		if (player.getLevel() < deadly)
		{
			// Core 16.11: 3+ other bots died at this hunting place from monsters far above them - the quest waits for the level.
			pause(AiCoach.deadlyUntil(plan.id()), deadly);
			_bot.getHunt().setQuestTarget(null, null, false);
			_bot.event("quest", "у места квеста «" + plan.name() + "» уже погибли другие (" + AiCoach.deadlyKiller(plan.id()) + ") - вернусь к нему на " + deadly + " ур.");
			return false;
		}
		if (_bot.getHunt().isQuestDeadly())
		{
			// R4-fix2: died twice at the quest monsters - too strong now; the bot says what help it needs (a party, a stronger friend).
			needHelp(plan, "мобы квеста (" + step.title() + ") слишком сильные для меня - нужна пати или кто-то посильнее");
			rescueOrDrop(AiRescue.Kind.TOO_STRONG, "мобы квеста слишком сильные, погиб там два раза", "quest monsters too strong (2 deaths)");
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
			rescueOrDrop(fee > 0 ? AiRescue.Kind.NO_MONEY : AiRescue.Kind.NO_WAY, reason.isEmpty() ? "не дошёл до мобов квеста или их там нет" : reason, "quest monsters unreachable / absent / too far");
			return false;
		}
		if (step.spots().length == 0)
		{
			drop("не знаю, где мобы квеста", "no spots");
			return false;
		}
		// Core 16.11 (16.11 run: Skirmish with the Orcs 0 of 23 - Kendell's order names one Kaboo Chief, every bot hunted the nearest one,
		// Uoph: 10 kills, not one torque): the monster of the order in the bag, at its own spots.
		final AiQuestPlan.Pick pick = step.pickFor(id -> player.getInventory().getInventoryItemCount(id, -1) > 0);
		final int[][] spots = (pick != null) && (pick.spots().length > 0) ? pick.spots() : step.spots();
		final Set<Integer> mobs = pick != null ? pick.mobs() : step.mobs();
		final int[] c = spots[0];
		_bot.getHunt().setQuestTarget(new AiData.Zone(-1000 - plan.id(), "квест «" + plan.name() + "» (" + step.title() + ")", c[0], c[1], c[2], 2000, Math.max(1, player.getLevel() - 5), player.getLevel() + 5, player.getLevel(), 0, 0, "", spots), mobs, false);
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
		if (_openHandIn && (exchange ? have < minCost(cq) : (cq != null) ? have < Math.max(1, cq.need()) : have == 0))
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
			_openHandIn = true;
			_activity = "по квесту «" + plan.name() + "» несёшь добытое (" + have + " шт.) " + plan.startName();
			if (!_asked.contains(plan.startNpc()))
			{
				return talkTo(player, plan, plan.startNpc(), plan.startXyz(), "сдать добытое");
			}
			if (++_openTalks > 3)
			{
				drop("сдать добытое не вышло: " + plan.startName() + " не берёт", "open hunt hand-in refused 3 times (" + have + " items)");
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
			rescueOrDrop(AiRescue.Kind.CONFUSED, "не понял, что делать дальше на шаге " + _cond, "asked every quest NPC at cond " + _cond + ", nothing changed");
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
			final int[] entry = AiLearned.entryTo(xyz[0], xyz[1]);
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
				if (reason.startsWith("далеко") || (fee > 0))
				{
					needHelp(plan, "нужно к " + who + " (" + why + "): " + reason + (fee > 0 ? " (у меня {adena})" : ""), xyz, who, fee, false);
				}
				else
				{
					needHelp(plan, "нужно к " + who + " (" + why + "), но не могу найти к нему дорогу - нужен кто-то, кто проведёт («иди за мной, покажу»)", xyz, who, 0, true);
				}
				rescueOrDrop(fee > 0 ? AiRescue.Kind.NO_MONEY : AiRescue.Kind.NO_WAY, reason.isEmpty() ? "не смог дойти до " + who : reason, "NPC " + npcId + " at " + xyz[0] + "," + xyz[1] + " unreachable / too far: " + reason);
				if (!_bot.getRescue().holds() && !reason.startsWith("далеко"))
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
				drop("нужного NPC нет на месте - этот квест тут не пройти", "NPC " + npcId + " not spawned at " + xyz[0] + "," + xyz[1]);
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
				rescueOrDrop(AiRescue.Kind.NO_WAY, "не смог подойти к " + npc.getName(), "NPC " + npc.getName() + " unreachable from " + AiBot.pos(player));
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
		if (quest == null)
		{
			drop("квест не найден на сервере", "script " + plan.script() + " not loaded");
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
			}
			else if (npc.getId() == plan.startNpc())
			{
				noteRefused(plan, player);
				drop(npc.getName() + " не дал квест", "start refused (level / race / class / already done), state " + state);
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

	/** Core 18.11: one more bot stuck at this quest (see {@link #STALLED}); at {@value #STALL_BOTS} bots every bot skips it. */
	private void noteStalled(AiQuestPlan.Plan plan, int cond)
	{
		final long now = System.currentTimeMillis();
		final Map<String, Long> bots = STALLED.computeIfAbsent(plan.id(), k -> new ConcurrentHashMap<>());
		synchronized (bots)
		{
			bots.values().removeIf(t -> (now - t) > STALL_WINDOW_MS);
			bots.put(_bot.getName(), now);
			STALLED_CONDS.computeIfAbsent(plan.id(), k -> ConcurrentHashMap.newKeySet()).add(cond);
			if ((bots.size() >= STALL_BOTS) && (STALLED_UNTIL.getOrDefault(plan.id(), 0L) < now))
			{
				STALLED_UNTIL.put(plan.id(), now + STALL_BAN_MS);
				LOGGER.info("AiBot: quest " + plan.id() + " " + plan.name() + " - " + bots.size() + " bots " + bots.keySet() + " got stuck at cond " + STALLED_CONDS.get(plan.id()) + ": every bot skips it for " + (STALL_BAN_MS / 3_600_000) + " h (fix the plan).");
				if (dbg())
				{
					dbg("QUEST #" + plan.id() + " " + plan.name() + " STALLED for " + bots.size() + " bots " + bots.keySet() + " at cond " + STALLED_CONDS.get(plan.id()) + " - every bot skips it for " + (STALL_BAN_MS / 3_600_000) + " h");
				}
			}
		}
	}

	/** Core 18.11: every bot skips the quest now (several bots got stuck at it, see {@link #noteStalled}). */
	static boolean stalledToAll(int questId)
	{
		final Long until = STALLED_UNTIL.get(questId);
		if (until == null)
		{
			return false;
		}
		if (until < System.currentTimeMillis())
		{
			STALLED_UNTIL.remove(questId);
			STALLED.remove(questId);
			STALLED_CONDS.remove(questId);
			return false;
		}
		return true;
	}

	/** Core 18.11: the step the bot is at is one the other bots got stuck at (a quest closed for everyone). */
	private static boolean stalledAt(int questId, int cond)
	{
		final Set<Integer> conds = STALLED_CONDS.get(questId);
		return stalledToAll(questId) && (conds != null) && conds.contains(cond);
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
	 * Core 03.12: the profession quest the bot would take now (the profession level -{@value #PROF_QUEST_BEFORE} .. +{@value #PROF_QUEST_GRACE},
	 * the quest way chosen, a proof quest open to it), or {@code null}.
	 */
	AiQuestPlan.Plan proofPick(Player player)
	{
		final AiQuestPlan.Change change = targetChange(player);
		final int level = player.getLevel();
		if ((change == null) || (level < (change.level() - PROF_QUEST_BEFORE)) || !change.complete() || !prefersQuest())
		{
			return null;
		}
		for (AiQuestPlan.Plan p : proofQuests(player, change))
		{
			final QuestState pq = player.getQuestState(p.script());
			if (!_banned.containsKey(p.id()) && !stalledToAll(p.id()) && (level >= p.min()) && (((pq != null) && !pq.isCreated()) || (offered(p, player) != Boolean.FALSE)))
			{
				return p; // Core 04.12: a quest closed for every bot neither is taken nor keeps the bot out of a party (professionFocus).
			}
		}
		return null;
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

	private AiQuestPlan.Plan choose(Player player)
	{
		final long now = System.currentTimeMillis();
		_banned.entrySet().removeIf(e -> e.getValue() < now);
		final int level = player.getLevel();
		final int classId = player.getPlayerClass().getId();
		// 1. Profession quests the bot decided to do (from 2 levels before the profession level).
		final AiQuestPlan.Change change = targetChange(player);
		if ((change != null) && (level >= (change.level() - PROF_QUEST_BEFORE)) && change.complete() && prefersQuest())
		{
			final List<AiQuestPlan.Plan> proofs = proofQuests(player, change);
			// Core 04.12 (user quiz 04.12; 04.12 run: 14 of 22 second-profession quests closed for everybody, the bots still took them, walked
			// half the map and dropped them at the closed step - 302 times): a quest closed for every bot (stalledToAll) counts as given up.
			if (!proofs.isEmpty() && proofs.stream().allMatch(p -> _banned.containsKey(p.id()) || stalledToAll(p.id())) && (level >= change.level()))
			{
				_profByQuest = false; // Every proof quest failed or is closed: buy it now (AiReflex).
				if (dbg())
				{
					dbg("PROFESSION: every proof quest given up or closed for every bot - buys it");
				}
				_bot.onLevelUp();
				return null;
			}
			for (AiQuestPlan.Plan p : proofs)
			{
				final QuestState pq = player.getQuestState(p.script());
				if (!_banned.containsKey(p.id()) && !stalledToAll(p.id()) && (level >= p.min()) && (((pq != null) && !pq.isCreated()) || (offered(p, player) != Boolean.FALSE)))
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
		// 2. Best other quest near: value per minute (travel counted), monsters not too strong.
		// Core 06.11: profitable quests and the newbie milestones are for everybody (15 of 35 bots had route GRIND and took no
		// quest at all); the career route and the time share only limit the small ones.
		final boolean shareSpent = (_onlineMs > (20 * 60_000)) && (((double) _questMs / _onlineMs) > MAX_QUEST_SHARE);
		final boolean smallOnes = _bot.getCareer().wantsSideQuests() && !shareSpent;
		final String done = player.getVariables().getString(VAR_DONE, "");
		final AiRoutes.Field field = AiRoutes.field(player.getX(), player.getY(), player.getZ(), player.getLevel());
		// R5-W: the way to the start NPC by the journey planner (walking, teleports within the bot's adena, SoE), not walking only.
		final AiJourney.Reach reach = AiJourney.reach(field, AiJourney.budget(player.getAdena()), _bot.escapeArrival());
		AiQuestPlan.Plan best = null;
		double bestScore = 0;
		int candidates = 0;
		for (AiQuestPlan.Plan p : AiQuestPlan.all())
		{
			if (p.kinds().contains("prof1") || p.kinds().contains("prof2") || _banned.containsKey(p.id()) || refusedToAll(p.id(), level) || stalledToAll(p.id()) || AiLearned.isNpcBanned(p.startNpc()) || (level < p.min()) || (level > (p.max() > 0 ? p.max() : p.min() + 12)) || (!p.classes().isEmpty() && !p.classes().contains(classId)) || done.contains("," + p.id() + ",") || (p.startXyz().length < 3))
			{
				continue;
			}
			final QuestState qs = player.getQuestState(p.script());
			if ((qs != null) && qs.isCompleted())
			{
				continue;
			}
			if (!mobsFit(p, level) || (level < AiCoach.deadlyLevel(p.id())))
			{
				continue; // Core 16.11: a hunting place where 3+ bots died from monsters far above them waits for the level.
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
			final double minutes = p.minutes() + (way / WAY_PER_MIN) + 2 + (exGoal == null ? 0 : exGoal.cost() * EXCHANGE_MIN_PER_ITEM) + (openCraft ? cq.need() * EXCHANGE_MIN_PER_ITEM : 0); // Core 14.11
			final long value = value(player, p);
			final double score = (value + 500.0) / minutes; // +500: every quest is also exp, journal and talk for the bot.
			final boolean milestone = newbieShots(player, p) > 0;
			if (!milestone && (score < PROFIT_SCORE) && !smallOnes)
			{
				continue;
			}
			candidates++;
			if (score > bestScore)
			{
				bestScore = score;
				best = p;
			}
		}
		if (dbg() && (best != null))
		{
			dbg("CHOSE quest #" + best.id() + " " + best.name() + " (Lv " + best.min() + "-" + (best.max() > 0 ? best.max() : "?") + ", " + best.steps().size() + " steps, ~" + (int) best.minutes() + " min, value " + value(player, best) + (newbieShots(player, best) > 0 ? " incl. " + newbieShots(player, best) + " beginner shots" : "") + ", score " + String.format("%.0f", bestScore) + ") of " + candidates + " candidate(s), start " + best.startName() + (smallOnes ? "" : ", small quests off (" + (shareSpent ? "time share spent" : "route GRIND") + ")"));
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
		final long base = p.value() + (shots == 0 ? 0 : shots * (long) (spiritShotsFor(player, p) ? SPIRITSHOT_PRICE : SOULSHOT_PRICE)) + (openHunt(p, p.steps().isEmpty() ? null : p.steps().get(0)) ? 1000 : 0);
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
		if ("random".equals(q.mode()))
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
		// The level 6 shot quest of the bot's own starting village (Q257 has no race check in its script, but stands on Talking Island).
		final int id = switch (player.getRace())
		{
			case HUMAN -> 257;
			case ELF -> 260;
			case DARK_ELF -> 265;
			case ORC -> 273;
			case DWARF -> 293;
			default -> 0;
		};
		final AiQuestPlan.Plan p = AiQuestPlan.get(id);
		return (p != null) && (level <= p.max()) && (p.classes().isEmpty() || p.classes().contains(classId)) && !player.getVariables().getString(VAR_DONE, "").contains("," + id + ",");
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
		_bot.event("quest", "сдал квест «" + plan.name() + "»");
		_bot.getRescue().questEnded(plan.id());
		if (plan.repeatable())
		{
			final String done = player.getVariables().getString(VAR_DONE, ",");
			player.getVariables().set(VAR_DONE, (done.isEmpty() ? "," : done) + plan.id() + ",");
		}
		end();
		_bot.equipBestNow(); // Rewards are often armor / weapons.
	}

	/** R4-fix2b: AiCoach - the quest waits until then or until this level (whichever comes first). */
	private volatile long _pausedUntil;
	private volatile int _pausedLevel;

	void pause(long until, int level)
	{
		_pausedUntil = until;
		_pausedLevel = level;
		if (dbg())
		{
			dbg("PAUSED until +" + ((until - System.currentTimeMillis()) / 60_000) + " min or Lv " + level + " (AiCoach: weaker monsters first)");
		}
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
	private void rescueOrDrop(AiRescue.Kind kind, String say, String why)
	{
		final AiQuestPlan.Plan plan = _active;
		if ((plan != null) && (kind == AiRescue.Kind.CONFUSED))
		{
			noteStalled(plan, _cond);
			if (stalledToAll(plan.id()))
			{
				drop("этот квест сейчас никому не даётся - займусь другим", why + "; the quest is closed for every bot (" + STALL_BOTS + "+ bots stuck)");
				return;
			}
		}
		if ((plan != null) && _bot.getRescue().onProblem(plan, kind, say, _helpTarget, _helpTargetName, kind == AiRescue.Kind.NO_MONEY ? _helpFee : 0))
		{
			_bot.getHunt().setQuestTarget(null, null, false);
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + " PROBLEM (" + kind + "): " + why + " - not given up, rescue ladder");
			}
			return;
		}
		drop(say, why);
	}

	private void drop(String say, String why)
	{
		final AiQuestPlan.Plan plan = _active;
		if (plan != null)
		{
			_banned.put(plan.id(), System.currentTimeMillis() + BAN_MS);
			LOGGER.info("AiBot: " + _bot.getName() + " gives up quest " + plan.id() + " " + plan.name() + ": " + why + ".");
			if (dbg())
			{
				dbg("QUEST #" + plan.id() + " " + plan.name() + " GIVEN UP: " + why + " (not chosen for " + (BAN_MS / 60_000) + " min)");
			}
			_bot.event("quest", "бросил квест «" + plan.name() + "»: " + say);
			_bot.getRescue().questEnded(plan.id());
		}
		end();
	}

	private void end()
	{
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
			_profByQuest = false; // The master refused: buy it (AiReflex) next level check.
			_bot.event("profession", "мастер " + npc.getName() + " не сменил профессию");
		}
	}
}
