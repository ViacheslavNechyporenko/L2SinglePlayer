/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * The background "life" of the bots: biographies, memories of conversations, chronicle chapters, legends, career strategy and
 * spontaneous talks - one low-priority LLM job at a time (life.ini). No Mobius core API here (Player getters only).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * Scheduler of the background LLM work (R4, ARCHITECTURE 18). Every {@value #TICK_MS} ms, when the model is idle, at most one job
 * is started, the most needed first:
 * <ol>
 * <li><b>biography</b> of a bot that has none yet (the bard writes it from the race canon, an origin seed, the calling and traits);</li>
 * <li><b>memory</b> of a finished conversation: one first-person line about the person, affinity / trust change, and - if it was
 * notable (an oath, a quarrel, a deal, a secret) - an event for the chronicle;</li>
 * <li><b>chronicle chapter</b> when enough event weight gathered ({@code ChronicleWeight}) or {@code ChronicleMinutes} passed with
 * events: the next chapter of the saga, plot threads moved, one biography line for every hero;</li>
 * <li><b>legend</b> - a bot with more than {@value AiPersona#MAX_CHAPTERS} biography lines gets the oldest pressed into a legend;</li>
 * <li><b>strategy</b> of a bot whose turn has come ({@code StrategyMinutes}, sooner after big events) - see {@link AiCareer};</li>
 * <li><b>ambient talk</b> every {@code AmbientTalkMinutes}: two bots standing near each other start talking (AiBotManager).</li>
 * </ol>
 * Settings: {@code data\aibots\life.ini} (created on first start, re-read by //aibot reload).
 */
final class AiLife
{
	private static final Logger LOGGER = Logger.getLogger(AiLife.class.getName());
	private static final Path CONFIG = Path.of("data", "aibots", "life.ini");
	private static final long TICK_MS = 15_000;
	private static final String DEFAULT_CONFIG = String.join("\r\n", //
		"# AI bots: life settings (R4) - read on start and by //aibot reload", //
		"# R4-fix: two models. Chat (players, bots talking) - the fast model on the GPU; background (biographies, memories, chronicle,", //
		"# strategy) - the 8B model on the CPU in its own window (llm\\start_llm.bat starts both). Empty LifeUrl = background shares the chat model", //
		"# (then a player's line interrupts a background generation and it runs again later).", //
		"ChatUrl = http://127.0.0.1:8080", //
		"LifeUrl = http://127.0.0.1:8081", //
		"# Seconds to wait for one chat answer (whole generation) and for one background answer (8B on the CPU is slow).", //
		"LlmTimeoutSeconds = 60", //
		"LifeTimeoutSeconds = 1200", // Core 20.11: the 8B reads ~8 tokens/s on the CPU - a job cut at 600 s burned the CPU for nothing.
		"# Every bot reconsiders its career strategy this often; sooner (15 min after the last one at the earliest) after a death by a player,", //
		"# two deaths in an hour, a profession, a round level, a new clan or a new weapon grade. After a restart the first ones are spread over an hour.", //
		"StrategyMinutes = 120", //
		"# A chronicle chapter is written when this much event weight gathered (1 small .. 5 legend) ...", //
		"ChronicleWeight = 8", //
		"# ... but not sooner than this many minutes after the last chapter or attempt (twice as long - with any event at all).", //
		"ChronicleMinutes = 30", //
		"# Two bots standing near each other start a conversation about this often (0 = never).", //
		"AmbientTalkMinutes = 6", //
		"# PK: chance per hour of a bot with the PREDATOR stance and aggression 0.5 (scaled by aggression) to attack a weaker innocent.", //
		"PkPerHour = 0.4", //
		"# Whom predator bots may PK besides other bots: never | grudge (only players they hate) | any", //
		"PkPlayers = any", //
		"# Phase 2b: a bot of level 20+ meeting someone (bot or player) within talk range offers a duel / a PvP by flag about this often", //
		"# per hour while someone fitting is near (scaled by character: sociable bots duel more, aggressive ones fight more).", //
		"DuelPerHour = 0.5", //
		"PvpPerHour = 0.25", //
		"# Core 07.11b (user 07.11): Class Manager fees for the 1st (Lv 20), 2nd (Lv 40) and 3rd (Lv 76) profession. ProfessionFee* - players", //
		"# at NPC 50101, BotProfessionFee* - the bots. Changes work after //aibot reload (no rebuild).", //
		"# Core 07.12b (user quiz 07.12): the 2nd and the 3rd profession half the price for everybody (players and bots).", //
		"# ADR-1001 (owner 28.12): the Class Manager sells professions (true / false, default true) - to the live players and to the", //
		"# bots alike; false - nobody buys a profession, it is earned by the class quests only. Works at once, no restart.", //
		"ClassManager = true", //
		"ProfessionFee1 = 50000", //
		"ProfessionFee2 = 250000", //
		"ProfessionFee3 = 500000000", //
		"BotProfessionFee1 = 50000", //
		"# Core 05.12 (user quiz 05.12: no discounts for the bots): the 1st and 2nd as for the players; the 3rd - 25 000 000 while the bots", //
		"# cannot do the Saga quests (the players' 500 000 000 would keep them on the 2nd profession for ever).", //
		"BotProfessionFee2 = 250000", //
		"BotProfessionFee3 = 25000000", //
		"# Core 14.11: the bots pay this share (%) of the Giran crafters' fee. Core 05.12 (user quiz 05.12): 100 - the same fee as players.", //
		"BotCraftFeePercent = 100", //
		"# Core 05.12 (user quiz 05.12): consumables (shots, arrows, the pet's supplies, ore, Cursed Bone, Energy Stone, potions) - the stock", //
		"# is hours of the bot's own measured use: SupplyHoursBase x income / cost of the consumables an hour, between SupplyHoursMin and", //
		"# SupplyHoursMax; a trip spends at most SupplySharePercent % of the bag on them (the first hour of shots / potions may take the bank).", //
		"SupplyHoursMin = 2", //
		"SupplyHoursBase = 4", //
		"SupplyHoursMax = 12", //
		"SupplySharePercent = 50", //
		"# ADR-1011 (owner quiz 01.01.2027): a bot not dressed for its level yet (the weapon and the body armor of the grade, from C the full", //
		"# set) pays shots, pet supplies, attack reagents and CP potions with at most this share (%) of its income; it buys no speed and", //
		"# mana potions, a mystic fires plain spiritshots. Not at a raid, a siege, in PvP, in the catacombs. 0 = off.", //
		"ThriftSharePercent = 50", //
		"# U4: the route map editor in the browser - http://127.0.0.1:<port>/ on this computer only (0 = off). Changes need a restart.", //
		"MapPort = 8787", //
		"# Core 07.11f: width of the GM panel (Alt+B) in pixels: 950 - the big board of setup\\13_board_window.bat (HTML area 987 px),", //
		"# 620 - the client's own board (HTML area 633 px). The Narrow / Wide button of the panel switches it until the server restarts.", //
		"PanelWidth = 950", //
		"# Core 18.11c (clans): crests drawn for the bots' clans from the founding (user 18.11) (false - no crests, if the client shows them broken),", //
		"ClanCrests = true", //
		"# Core 12.12 (owner quiz 12.12): the aura of a cursed sword (Zariche, Akamanah) on its holder. false - no aura: some clients fall", //
		"# with a General protection fault (FNCursedWeaponEffect::Init) when they draw it; the sword's skill, kills and power are the same.", //
		"# true - the aura as in the core (from 10 kills). Needs core hook H20 (setup 09); works after //aibot reload or the settings page.", //
		"CursedAura = false", //
		"# a bot clan talks in its clan chat by itself about this often (minutes, 0 = only on events),", //
		"ClanChatMinutes = 18", //
		"# the daily siege (one castle a day in turn, user 18.11) starts at this hour of the server's clock, 2 hours long,", //
		"SiegeHour = 20", //
		"# announcements to everybody: a new clan, a war, a castle taken, a new PvP leader (false - off).", //
		"ClanAnnounce = true", //
		"# Background jobs only when no chat is waiting (true) - keeps the answers to the player fast.", //
		"OnlyWhenIdle = true", //
		"# Core 28.11 (LLM quiz «вариант 2»): these background jobs run on the CHAT model (4B on the GPU, seconds) instead of the 8B (CPU, about", //
		"# a minute each; on 27.11 it was busy 99% and 241 death analyses were skipped). The rest is safe: such a job starts only when the chat", //
		"# model runs and awaits nothing (no player, bot talk or decision), not within ChatJobQuietSeconds after a player's line, at most", //
		"# ChatJobsPerMinute a minute, one at a time; a player's line interrupts it. Names: DEATH ANALYSIS, MEMORY, LEGEND, CHRONICLE, BIO.", //
		"# Empty = everything on the 8B, as before.", //
		"ChatLaneJobs = DEATH ANALYSIS, MEMORY", //
		"ChatJobsPerMinute = 3", //
		"ChatJobQuietSeconds = 60", //
		"# Owner quiz 14.12 evening: the jobs of ChatLaneJobs run in the second slot of the chat model beside the chat (true / false, default", //
		"# true) - at once, a player's line does not interrupt them; still one at a time and ChatJobsPerMinute. Works only when the chat model", //
		"# has 2+ slots (llm\\slots_4b.txt, default 2); false or one slot - they wait for a free and quiet chat model as above.", //
		"ParallelJobs = true", //
		"# Companion (09.12, ADR-0037): the companion's talks with her owner may go to a cloud model (code phrase in the game). Off by default.", //
		"# The key is not kept here: the settings page saves it encrypted by Windows (DPAPI) in %LOCALAPPDATA%\\L2SinglePlayer\\cloud_key.bin.", //
		"CloudEnabled = false", //
		"# Kind of the service: anthropic (Messages API) | openai (Chat Completions compatible).", //
		"CloudKind = anthropic", //
		"# Base address: https:// only (http:// only to 127.0.0.1 / localhost), no login, password or query. Kind openai - with the version path (.../v1).", //
		"CloudUrl = https://api.anthropic.com", //
		"# Model id of every request, and of the strong model (asked when the fast one cannot; back after CloudStrongMinutes without requests).", //
		"CloudModel = claude-haiku-5-5", //
		"CloudStrongModel = claude-opus-5-5", //
		"# Kind anthropic only: effort of the answer - low | medium | high | xhigh | max.", //
		"CloudEffort = low", //
		"# Seconds to wait for one cloud answer (5..120); no answer - the local model answers.", //
		"CloudTimeoutSeconds = 20", //
		"# Limits: tokens (in + out) in the current UTC hour, tokens in the last 24 hours, US dollars in the last 24 hours (0 = no limit).", //
		"CloudTokensPerHour = 200000", //
		"CloudTokensPerDay = 1500000", //
		"CloudUsdPerDay = 0.50", //
		"# The cloud tutor (ADR-0091; works while CloudEnabled = true): it reads lost raids, repeated deaths, stuck quests and failed dungeon outings, changes the bot by a closed list and may lead one step by step.", //
		"# Its own money, apart from the limits above: US dollars an hour (0 - the tutor is off) and a day (0 - no limit); bots it leads at once (0..5).", //
		"CloudTutorUsdPerHour = 1", //
		"CloudTutorUsdPerDay = 10", //
		"CloudTutorDrives = 1", //
		"# Whose troubles the tutor takes: true - every bot (the general analysis), false - only the bots with the cloud model (chosen on the settings page).", //
		"CloudTutorAll = false", //
		"# The cloud agent (ADR-0095): writes open commands for its characters - requests of players, quests nobody passes, raids. false - the closed list of actions of before.", //
		"# Its money is the tutor's day limit above; CloudTutorDrives = 0 or CloudTutorAll = false - it takes no work of its own, only requests.", //
		"CloudAgent = true", //
		"# Questions to the model one work may take (5..300).", //
		"CloudAgentSteps = 100", //
		"# Prices, US dollars per 1 million tokens in / out, of the model and of the strong model (0 = the built-in table by model id;", //
		"# a model not in the table - price 0, marked \"price not set\" in the status, the dollar limit does not see it).", //
		"CloudPriceIn = 0", //
		"CloudPriceOut = 0", //
		"CloudStrongPriceIn = 0", //
		"CloudStrongPriceOut = 0", //
		"# Minutes without requests after which a bot switched to the strong model goes back to CloudModel.", //
		"CloudStrongMinutes = 10", //
		"# ADR-0038: a live player's Russian written in Latin letters (\"skol'ko adeny?\") reaches the model in Cyrillic (True / False, default True);", //
		"# commands, code phrases and \"yes\" / \"no\" are always read from the line as it was written.", //
		"TranslitToCyrillic = True", //
		"# Step 26 (client russification): bot chat shown to the client - Cyrillic -> Latin transliteration (True / False, default True).", //
		"# After setup\\26_client_ru.bat (Russian glyphs in the client fonts) set False; //aibot translit on|off switches it until a restart.", //
		"ChatTranslitToLatin = True", //
		"# ADR-0038: the companions' tempers may swear (True / False, default True); False - the swearing tempers are not given.", //
		"CompanionSwearing = True", //
		"# ADR-0038: the companions of one owner chat among themselves after this many minutes of his silence - a random pause between", //
		"# BanterMinMinutes and BanterMaxMinutes (minutes, default 3 and 6); BanterMaxMinutes = 0 - no banter.", //
		"BanterMinMinutes = 3", //
		"BanterMaxMinutes = 6", //
		"# E10: the bots walk to a quest NPC, a quest hunting spot or a raid boss along its checked goal road (kb\\goal_roads.json,", //
		"# data\\aibots\\goal_roads_found.json) (true / false, default true); false - no goal road, the bots walk as before.", //
		"GoalRoads = true", //
		"# G1a (owner 14.12): the GM shop - its merchant by every town gatekeeper - for the bots and the live players (true / false,", //
		"# default true); false - the merchant leaves the world, an open GM shop window stops selling, the bots plan no GM shop purchase.", //
		"# Works at once after the settings page or //aibot reload, no restart.", //
		"GmShop = true", //
		"# ADR-0086 (owner quiz 19.12): how fast the karma is washed off, for the bots and the live players alike.", //
		"# KarmaWashRate - the karma a monster kill takes, times the core's own (1 - as the core: about 150 kills for the first PK;", //
		"# 60 - 2-3 kills of monsters of the player's level). KarmaDeathLossPercent - the share of the karma a death takes, percent", //
		"# (25 - as the core; 75 - the first PK is gone in two deaths). Both work after //aibot reload; the core's //reload config", //
		"# puts the core's own kill rate back until the next //aibot reload.", //
		"KarmaWashRate = 60", //
		"KarmaDeathLossPercent = 75", //
		"# ADR-0108 (owner quiz 24.12): the Seven Signs registration is kept open (true / false, default false - the core's calendar, as on", //
		"# the official server). true - at the server start and after every period change of the calendar the registration (the", //
		"# competition period) is opened again: the catacombs are always open, the sides and the seals are reset every time the core", //
		"# closes the week (a Monday 18:00), no Seal Validation week and no Mammons.", //
		"SignsAlwaysOpen = false", //
		"# Owner 25.12: the bots' outings of the Seven Signs (true / false, default true). SignsDungeons - the catacombs and necropolises:", //
		"# alone, with a party, with a crew gathered at the guide; false - no outing starts, the crews break up, the bots inside walk out,", //
		"# no road of a bot leads through the dungeon guides. Festival - the Festival of Darkness; false - no team is gathered, the ones on", //
		"# the way are let go (a festival already signed up and begun is played to its end). The town business of the Seven Signs (the", //
		"# registration, the reward, the stones, the Mammons) and the manor go on. Both work at once after the settings page or", //
		"# //aibot reload, no restart.", //
		"SignsDungeons = true", //
		"Festival = true", //
		"# ADR-1002 (owner 28.12): the minor epics (Queen Ant, Core, Orfen, Zaken) and their retinue - level 80, so the raid curse never", //
		"# fires on them (true, default); false - the levels of the datapack (40 / 50 / 50 / 60 and the retinue's own), and a character", //
		"# 9 levels over a boss or its guard is petrified. Works at once, also on the bosses already in the world.", //
		"EpicsLevel80 = true", //
		"# ADR-1004 (owner 28.12): the NPC buffer of the server - the core's Scheme Buffer beside the GM shop place of every town, for the", //
		"# bots and the live players (true / false, default false). What it gives, for what price and what of it the bots may take -", //
		"# the page \"Buffer\" (data\\aibots\\buffer.json). Works at once, no restart.", //
		"NpcBuffer = false", //
		"# ADR-1004 (owner 28.12): every buff, dance and song lasts 2 hours (true, default - the project's rule of setup step 10);", //
		"# false - the times of the official server (buffs 20 minutes, dances and songs 2). Works at once: the skills are loaded again.", //
		"Buffs2Hours = true", //
		"# ADR-0108 (owner quiz 24.12): Spoil and Sweeper only for the dwarves, as on the official server - for the bots and the live", //
		"# players alike (true / false, default true). false - every class has them again (the project's rule C1 of setup 10).", //
		"SpoilDwarvesOnly = true", //
		"# ADR-0108 (owner quiz 24.12): a bot out of a party chooses its monster as a player does - a free one (nobody else's fight, no", //
		"# other bot running to it), not always the nearest (true / false, default true); false - the core's nearest monster, as before.", //
		"HumanTargets = true", //
		"# How far a bot looks for its next monster, game units (1400 - the core's own search; 1400..6000, default 4500). The core", //
		"# sees only the neighbour regions of the world grid: about 2000 for sure, about 4000 at most - more than that changes nothing.", //
		"HuntSearchRange = 4500", //
		"# ADR-0108 (owner quiz 24.12): the bots walk as people do - each one off the road by its own drifting shift, short pauses and", //
		"# short runs in towns, a rare stop in the field (true / false, default true); false - the fixed lanes without pauses, as before.", //
		"HumanWalk = true", //
		"# ADR-0129 (user quiz 25.12): the fast hunt - from a dead monster to its drop and to the next monster without standing (true / false,", //
		"# default true); in a party the healer / recharger collects. false - by the core's autoplay (every 0.7 s) and the 3 s tick, as before.", //
		"# Works at once after the settings page or //aibot reload.", //
		"FastHunt = true", //
		"# ADR-0108 (owner quiz 24.12, round 3): a bots' party on a hunt splits into pairs, each pair on its own monster near the leader", //
		"# (true / false, default true); false - the whole party on one monster, as before.", //
		"PartyPairs = true", //
		"# ADR-0108 (owner quiz 24.12, round 3): what every player sees over the name of a monster and a raid boss (true / false, default", //
		"# true): ShowMobLevel - its level, \"Lv 25\"; ShowMobAggro - the marks [A] (aggressive) and [G] (calls its own for help).", //
		"# false - as config\\NPC.ini of the core says (ShowNpcLevel, ShowNpcAggression: False). Works at once, no restart.", //
		"ShowMobLevel = true", //
		"ShowMobAggro = true", //
		"# ADR-0108 (owner quiz 24.12, round 3): Shift + click on a monster opens the window with its drop and spoil (true / false, default", //
		"# true); for a GM - the buttons Drop and Spoil of the GM's own window. false - as config\\NPC.ini of the core says (AltGameViewNpc: False).", //
		"MobDropInfo = true", //
		"# ADR-0117 (owner 25.12): how far from its spawn a monster chases, game units (default 10000; 0 - as config\\NPC.ini of the core", //
		"# says, there the check is off; else 1000..50000). Farther than that it drops its target, walks home and is healed. The same for", //
		"# the bots and the live players; raid bosses and spawns with their own chase range are not changed. Works at once.", //
		"MobChaseRange = 10000", //
		"# ADR-0144 (owner 27.12): the debug tools - the dungeon lab and the raid lab (pages dlab.html, rlab.html) - true / false, default", //
		"# true. false - their pages only show: nothing is created, moved or started, the groups stand, the chat signs - and = are plain chat.", //
		"DebugLabs = true", //
		"# ADR-0108 (owner quiz 24.12): the shares of the classes of the new bots (//aibot roster, //aibot dynamic), by groups - weights,", //
		"# any numbers 0..1000 (the share of a group is its weight / the sum; inside a group the 2nd professions get equal shares; all", //
		"# zero - every profession equally, as before). The defaults: dwarves 15 % (spoilers 10, crafters 5), the rest by roles.", //
		"# MixSpoilers - Bounty Hunter; MixCrafters - Warsmith; MixNukers - Sorcerer, Necromancer, Spellsinger, Spellhowler;", //
		"# MixArchers - Hawkeye, Silver Ranger, Phantom Ranger; MixFighters - Gladiator, Warlord, Destroyer, Tyrant;", //
		"# MixBuffers - Prophet, Warcryer, Overlord, Bladedancer, Swordsinger; MixHealers - Bishop, Elven Elder, Shillien Elder;", //
		"# MixDaggers - Treasure Hunter, Plains Walker, Abyss Walker; MixTanks - Paladin, Dark Avenger, Temple Knight, Shillien Knight;", //
		"# MixSummoners - Warlock, Elemental Summoner, Phantom Summoner.", //
		"MixSpoilers = 10", //
		"MixCrafters = 5", //
		"MixNukers = 20", //
		"MixArchers = 12", //
		"MixFighters = 11", //
		"MixBuffers = 13", //
		"MixHealers = 10", //
		"MixDaggers = 7", //
		"MixTanks = 7", //
		"MixSummoners = 5");

	private static volatile int _timeout = 60;
	private static volatile int _lifeTimeout = 1200;
	private static volatile String _chatUrl = "http://127.0.0.1:8080";
	private static volatile String _lifeUrl = "http://127.0.0.1:8081";
	private static volatile long _strategyMs = 120 * 60_000L;
	private static volatile int _chronicleWeight = 8;
	private static volatile long _chronicleMs = 30 * 60_000L;
	private static volatile long _ambientMs = 6 * 60_000L;
	private static volatile double _pkPerHour = 0.4;
	private static volatile String _pkPlayers = "any";
	private static volatile double _duelPerHour = 0.5;
	private static volatile double _pvpPerHour = 0.25;
	/** Core 07.11b: [player, bot] x [1st, 2nd, 3rd profession] fees of the Class Manager (life.ini). */
	private static final int[][] PROFESSION_FEES =
	{
		{
			AiBrain.PROFESSION_FEE_1,
			AiBrain.PROFESSION_FEE_2,
			AiBrain.PROFESSION_FEE_3
		},
		{
			AiBrain.BOT_PROFESSION_FEE_1,
			AiBrain.BOT_PROFESSION_FEE_2,
			AiBrain.BOT_PROFESSION_FEE_3
		}
	};
	private static volatile boolean _onlyWhenIdle = true;
	/** Core 28.11: background jobs that run on the chat model (life.ini ChatLaneJobs, upper case), their limit a minute and the quiet after a player. */
	private static volatile java.util.Set<String> _chatLaneJobs = java.util.Set.of("DEATH ANALYSIS", "MEMORY");
	private static volatile int _chatJobsPerMinute = 3;
	private static volatile long _chatJobQuietMs = 60_000L;
	/** Owner quiz 14.12 evening: life.ini ParallelJobs - the jobs of ChatLaneJobs in the second slot of the chat model; only "false" stops it. */
	static final boolean PARALLEL_JOBS_DEFAULT = true;
	private static volatile boolean _parallelJobs = PARALLEL_JOBS_DEFAULT;
	/** Core 18.11c: clan settings (life.ini). */
	private static volatile boolean _clanCrests = true;
	private static volatile long _clanChatMs = 18 * 60_000L;
	private static volatile int _siegeHour = 20;
	private static volatile boolean _clanAnnounce = true;
	/** ADR-0038: translit -> Cyrillic for the model, swearing tempers, the pause of the companions' banter (minutes; max 0 - none). */
	static final boolean TRANSLIT_DEFAULT = true;
	/** Step 26 (client russification): bot output Cyrillic -> Latin; False once the client fonts carry Cyrillic. */
	static final boolean CHAT_TRANSLIT_DEFAULT = true;
	static final boolean SWEARING_DEFAULT = true;
	static final int BANTER_MIN_DEFAULT = 3;
	static final int BANTER_MAX_DEFAULT = 6;
	private static volatile boolean _translit = TRANSLIT_DEFAULT;
	private static volatile boolean _chatTranslit = CHAT_TRANSLIT_DEFAULT;
	private static volatile boolean _swearing = SWEARING_DEFAULT;
	private static volatile int _banterMin = BANTER_MIN_DEFAULT;
	private static volatile int _banterMax = BANTER_MAX_DEFAULT;
	/** E10: life.ini GoalRoads - the goal roads are offered (AiGoalRoads.on); only "false" switches them off. */
	static final boolean GOAL_ROADS_DEFAULT = true;
	private static volatile boolean _goalRoads = GOAL_ROADS_DEFAULT;
	/** G1a (owner 14.12): life.ini GmShop - the GM shop is open (AiGmShop.open); only "false" closes it. */
	static final boolean GM_SHOP_DEFAULT = true;
	private static volatile boolean _gmShop = GM_SHOP_DEFAULT;
	/** ADR-1001 (owner 28.12): life.ini ClassManager - professions are sold for adena (AiBrain.classManagerOpen); only "false" closes it. */
	static final boolean CLASS_MANAGER_DEFAULT = true;
	private static volatile boolean _classManager = CLASS_MANAGER_DEFAULT;

	/** ADR-0086 (owner quiz 19.12): life.ini KarmaWashRate (times the core's own, 1..1000) and KarmaDeathLossPercent (percent, 25..100). */
	private static volatile int _karmaWashRate = AiKarma.WASH_RATE_DEFAULT;
	private static volatile int _karmaDeathLoss = AiKarma.DEATH_LOSS_DEFAULT;

	// ---------------------------------------------------------------- ADR-0108 (owner quiz 24.12): the keys of the run 24.12

	static final boolean SIGNS_ALWAYS_OPEN_DEFAULT = false;
	static final boolean SPOIL_DWARVES_ONLY_DEFAULT = true;
	static final boolean HUMAN_TARGETS_DEFAULT = true;
	static final boolean HUMAN_WALK_DEFAULT = true;
	static final boolean FAST_HUNT_DEFAULT = true;
	/** ADR-0108 (owner quiz 24.12, round 3): the pairs of a party, the level and the marks over a monster, its drop window; only "false" switches off. */
	static final boolean PARTY_PAIRS_DEFAULT = true;
	static final boolean SHOW_MOB_LEVEL_DEFAULT = true;
	static final boolean SHOW_MOB_AGGRO_DEFAULT = true;
	static final boolean MOB_DROP_INFO_DEFAULT = true;
	static final boolean DEBUG_LABS_DEFAULT = true;
	/** Game units: the core's own search of the autoplay (AutoPlay.ini LongRange) - the lowest HuntSearchRange. */
	static final int HUNT_SEARCH_MIN = 1400;
	static final int HUNT_SEARCH_MAX = 6000;
	static final int HUNT_SEARCH_DEFAULT = 4500;
	/** ADR-0117 (owner 25.12): game units from its spawn a monster chases; 0 - the core's own NPC.ini. */
	static final int MOB_CHASE_DEFAULT = 10_000;
	static final int MOB_CHASE_MIN = 1000;
	static final int MOB_CHASE_MAX = 50_000;
	/** The start of the life.ini keys of the class mix: {@code MixSpoilers} ... {@code MixSummoners}. */
	static final String MIX_KEY = "Mix";
	/** The groups of life.ini Mix* in the order of {@link #classMix} (the keys are {@link #MIX_KEY} + the name). */
	static final List<String> MIX_GROUPS = List.of("Spoilers", "Crafters", "Nukers", "Archers", "Fighters", "Buffers", "Healers", "Daggers", "Tanks", "Summoners");
	/** The default weights of {@link #MIX_GROUPS} (owner quiz 24.12: dwarves 15 %, the rest by roles; the sum is 100). */
	private static final int[] MIX_DEFAULT =
	{
		10,
		5,
		20,
		12,
		11,
		13,
		10,
		7,
		7,
		5
	};
	/** Owner 25.12: the bots' outings into the Seven Signs dungeons and to the Festival of Darkness; only "false" switches them off. */
	static final boolean SIGNS_DUNGEONS_DEFAULT = true;
	static final boolean FESTIVAL_DEFAULT = true;
	private static volatile boolean _signsDungeons = SIGNS_DUNGEONS_DEFAULT;
	private static volatile boolean _festival = FESTIVAL_DEFAULT;
	/** ADR-1002 (owner 28.12): life.ini EpicsLevel80 - the minor epics and their retinue are level 80 (AiEpicLevels); only "false" gives their own levels. */
	static final boolean EPICS_LEVEL_80_DEFAULT = true;
	private static volatile boolean _epicsLevel80 = EPICS_LEVEL_80_DEFAULT;
	/** ADR-1004 (owner 28.12): life.ini NpcBuffer (only "true" puts the NPC buffer into the towns) and Buffs2Hours (only "false" gives the official times). */
	private static volatile boolean _npcBuffer;
	private static volatile boolean _buffs2Hours = true;
	private static volatile boolean _signsAlwaysOpen = SIGNS_ALWAYS_OPEN_DEFAULT;
	private static volatile boolean _spoilDwarvesOnly = SPOIL_DWARVES_ONLY_DEFAULT;
	private static volatile boolean _humanTargets = HUMAN_TARGETS_DEFAULT;
	private static volatile boolean _humanWalk = HUMAN_WALK_DEFAULT;
	private static volatile boolean _fastHunt = FAST_HUNT_DEFAULT;
	private static volatile boolean _partyPairs = PARTY_PAIRS_DEFAULT;
	private static volatile boolean _showMobLevel = SHOW_MOB_LEVEL_DEFAULT;
	private static volatile boolean _showMobAggro = SHOW_MOB_AGGRO_DEFAULT;
	private static volatile boolean _mobDropInfo = MOB_DROP_INFO_DEFAULT;
	private static volatile int _huntSearchRange = HUNT_SEARCH_DEFAULT;
	private static volatile int _mobChaseRange = MOB_CHASE_DEFAULT;
	private static volatile boolean _debugLabs = DEBUG_LABS_DEFAULT;
	/** Replaced as a whole after the file is read, never changed in place (the bots' creation reads it from other threads). */
	private static volatile int[] _classMix = MIX_DEFAULT.clone();

	/** @return life.ini SignsAlwaysOpen (true / false, default false): the consumer is AiSigns.keepOpen */
	static boolean signsAlwaysOpen()
	{
		return _signsAlwaysOpen;
	}

	/** @return life.ini SignsDungeons (true / false, default true): the only consumer is AiSignsDungeon.on */
	static boolean signsDungeons()
	{
		return _signsDungeons;
	}

	/** @return life.ini NpcBuffer (true / false, default false): AiBufferBody */
	static boolean npcBuffer()
	{
		return _npcBuffer;
	}

	/** @return life.ini Buffs2Hours (true / false, default true): AiBufferBody.durations, and a bot at the NPC buffer (dances and songs) */
	static boolean buffs2Hours()
	{
		return _buffs2Hours;
	}

	/** @return life.ini EpicsLevel80 (true / false, default true): the only consumer is AiEpicLevels (ADR-1002) */
	static boolean epicsLevel80()
	{
		return _epicsLevel80;
	}

	/** @return life.ini Festival (true / false, default true): the only consumer is AiFestival.on */
	static boolean festival()
	{
		return _festival;
	}

	/** @return life.ini SpoilDwarvesOnly (true / false, default true): the only consumer is AiSpoilRule.dwarvesOnly */
	static boolean spoilDwarvesOnly()
	{
		return _spoilDwarvesOnly;
	}

	/** @return life.ini HumanTargets (true / false, default true): the consumer is AiHuntPick.on */
	static boolean humanTargets()
	{
		return _humanTargets;
	}

	/** @return life.ini FastHunt (true / false, default true; ADR-0129): the consumer is AiLoot.on */
	static boolean fastHunt()
	{
		return _fastHunt;
	}

	/** @return life.ini HumanWalk (true / false, default true): the consumer is AiWalkStyle.on */
	static boolean humanWalk()
	{
		return _humanWalk;
	}

	/** @return life.ini PartyPairs (true / false, default true): the consumer is AiPartyPairs.on */
	static boolean partyPairs()
	{
		return _partyPairs;
	}

	/** @return life.ini ShowMobLevel (true / false, default true): the consumer is AiMobInfo.plug */
	static boolean showMobLevel()
	{
		return _showMobLevel;
	}

	/** @return life.ini ShowMobAggro (true / false, default true): the consumer is AiMobInfo.plug */
	static boolean showMobAggro()
	{
		return _showMobAggro;
	}

	/** @return life.ini DebugLabs (true / false, default true): the consumers are AiDungeonLabApi.handle / heard, AiRaidLabApi.handle, AiDungeonLab.started */
	static boolean debugLabs()
	{
		return _debugLabs;
	}

	/** @return life.ini MobDropInfo (true / false, default true): the consumer is AiMobInfo.plug */
	static boolean mobDropInfo()
	{
		return _mobDropInfo;
	}

	/** @return life.ini HuntSearchRange, game units ({@value #HUNT_SEARCH_MIN}..{@value #HUNT_SEARCH_MAX}): the consumer is AiHuntPick.range */
	static int huntSearchRange()
	{
		return _huntSearchRange;
	}

	/** @return life.ini MobChaseRange, game units (0 - the core's own; else {@value #MOB_CHASE_MIN}..{@value #MOB_CHASE_MAX}): the consumer is AiMobInfo.plugChase */
	static int mobChaseRange()
	{
		return _mobChaseRange;
	}

	/** ADR-0117 (pure): the value of the key - 0 stays 0 ("as the core"), anything else goes into the limits. */
	static int mobChase(int value)
	{
		return value <= 0 ? 0 : Math.max(MOB_CHASE_MIN, Math.min(MOB_CHASE_MAX, value));
	}

	/** @return life.ini Mix* - a copy of the weights 0..1000 of {@link #MIX_GROUPS}, in their order: the consumer is AiClassMix.shares */
	static int[] classMix()
	{
		return _classMix.clone();
	}

	/** @return life.ini KarmaWashRate - the karma a monster kill takes, times the core's own (1 - as the core); the consumer is AiPkDrop.plugKarmaWash */
	static int karmaWashRate()
	{
		return _karmaWashRate;
	}

	/** @return life.ini KarmaDeathLossPercent - the share of the karma a death takes, percent (25 - as the core); the consumer is AiPkDrop.karmaAtDeath */
	static int karmaDeathLoss()
	{
		return _karmaDeathLoss;
	}

	/** @return life.ini ClassManager (true / false, default true): the only consumer is AiBrain.classManagerOpen */
	static boolean classManager()
	{
		return _classManager;
	}

	/** @return life.ini GmShop (true / false, default true): the only consumer is AiGmShop.open */
	static boolean gmShop()
	{
		return _gmShop;
	}

	/** @return life.ini GoalRoads (true / false, default true): the consumer is AiGoalRoads.on */
	static boolean goalRoads()
	{
		return _goalRoads;
	}

	static boolean clanCrests()
	{
		return _clanCrests;
	}

	/** Core 12.12 (owner quiz 12.12): life.ini CursedAura - false until the file says "true" (a missing or broken value is "no aura"). */
	private static volatile boolean _cursedAura;

	/**
	 * @return is the aura of a cursed sword shown to the clients (life.ini CursedAura; false - some clients crash drawing it)
	 */
	static boolean cursedAura()
	{
		return _cursedAura;
	}

	/**
	 * Core 12.12: the function behind core hook H20 ({@code CursedWeaponsManager.AIBOTS_CURSED_AURA}) - runs inside the writing of
	 * CharInfo / UserInfo, so it only reads one flag and never throws.
	 * @param level the cursed weapon level of the core (kills / stage kills; 0 - no sword or its first stage)
	 * @return the level told to the client: the core's one with the aura on, 0 (the client builds no aura) with it off
	 */
	static int cursedAuraLevel(int level)
	{
		return (_cursedAura && (level > 0)) ? level : 0;
	}

	static long clanChatMs()
	{
		return _clanChatMs;
	}

	static int siegeHour()
	{
		return _siegeHour;
	}

	static boolean clanAnnounce()
	{
		return _clanAnnounce;
	}
	/** Core 14.11: share (%) of the Giran crafters' fee the bots pay (life.ini BotCraftFeePercent; Core 05.12 - 100, no discount). */
	private static volatile int _botCraftFeePercent = 100;

	static int botCraftFeePercent()
	{
		return _botCraftFeePercent;
	}

	/** Core 05.12: hours of stock of the consumables (AiSupply.hours) and the share (%) of the bag a trip may spend on them. */
	private static volatile double _supplyHoursMin = 2;
	private static volatile double _supplyHoursBase = 4;
	private static volatile double _supplyHoursMax = 12;
	private static volatile int _supplySharePercent = 50;
	/** ADR-1011: the share (%) of its income a bot not dressed yet pays for the capped consumables (AiThrift), 0 - no thrift. */
	private static volatile int _thriftSharePercent = 50;

	static double supplyHoursMin()
	{
		return _supplyHoursMin;
	}

	static double supplyHoursBase()
	{
		return _supplyHoursBase;
	}

	static double supplyHoursMax()
	{
		return _supplyHoursMax;
	}

	static int supplySharePercent()
	{
		return _supplySharePercent;
	}

	static int thriftSharePercent()
	{
		return _thriftSharePercent;
	}
	/** U4: port of the map editor (AiMap), 0 = off. */
	private static volatile int _mapPort = 8787;

	static int mapPort()
	{
		return _mapPort;
	}

	/** Core 07.11f: width of the GM panel on the board (AiPanel), px. */
	private static volatile int _panelWidth = AiPanel.WIDE;

	static int panelWidth()
	{
		return _panelWidth;
	}
	private static volatile ScheduledFuture<?> _task;
	private static volatile long _lastAmbient = System.currentTimeMillis();
	private static volatile boolean _chronicleRunning;
	/** Core 20.11: when the last chapter was asked (answered or not) - a failed chapter waits the same gap as a written one. */
	private static volatile long _chapterAskedAt;

	private AiLife()
	{
	}

	// ---------------------------------------------------------------- settings

	/** Reads life.ini and the chronicle, starts the scheduler. Called by AiBotManager.init and //aibot reload. */
	static synchronized void init()
	{
		readConfig();
		AiChronicle.load();
		AiDossier.load(); // Core 18.11: the library of the bots' pasts and the pieces already used.
		if (_task == null)
		{
			_task = ThreadPool.scheduleAtFixedRate(AiLife::tick, TICK_MS * 2, TICK_MS);
		}
	}

	private static void readConfig()
	{
		final boolean dungeonsBefore = _signsDungeons;
		try
		{
			if (!Files.exists(CONFIG))
			{
				Files.createDirectories(CONFIG.getParent());
				Files.writeString(CONFIG, DEFAULT_CONFIG, StandardCharsets.UTF_8);
			}
			appendMissing();
			// ADR-0038: the defaults count only for a key that is missing (0 / False are values).
			_cursedAura = false; // Core 12.12: no aura unless the file says "true".
			_translit = TRANSLIT_DEFAULT;
			_chatTranslit = CHAT_TRANSLIT_DEFAULT;
			_swearing = SWEARING_DEFAULT;
			_banterMin = BANTER_MIN_DEFAULT;
			_banterMax = BANTER_MAX_DEFAULT;
			// 14.12 (review): these two are read by the bots' threads at any moment - the default goes into a local and the field is
			// written once after the file (a closed GM shop must not open for a moment on every save of the settings page).
			boolean goalRoads = GOAL_ROADS_DEFAULT; // E10: a missing key - the goal roads on.
			boolean gmShop = GM_SHOP_DEFAULT; // G1a: a missing key - the GM shop open.
			boolean classManager = CLASS_MANAGER_DEFAULT; // ADR-1001: a missing key - professions are sold.
			boolean parallelJobs = PARALLEL_JOBS_DEFAULT; // Owner quiz 14.12 evening: a missing key - the second slot used.
			// ADR-0108: the same rule - read by the bots' threads, written once after the file.
			boolean signsAlwaysOpen = SIGNS_ALWAYS_OPEN_DEFAULT;
			boolean signsDungeons = SIGNS_DUNGEONS_DEFAULT;
			boolean festival = FESTIVAL_DEFAULT;
			boolean epicsLevel80 = EPICS_LEVEL_80_DEFAULT;
			boolean npcBuffer = false;
			boolean buffs2Hours = true;
			boolean spoilDwarvesOnly = SPOIL_DWARVES_ONLY_DEFAULT;
			boolean humanTargets = HUMAN_TARGETS_DEFAULT;
			boolean humanWalk = HUMAN_WALK_DEFAULT;
			boolean fastHunt = FAST_HUNT_DEFAULT;
			boolean partyPairs = PARTY_PAIRS_DEFAULT;
			boolean showMobLevel = SHOW_MOB_LEVEL_DEFAULT;
			boolean showMobAggro = SHOW_MOB_AGGRO_DEFAULT;
			boolean mobDropInfo = MOB_DROP_INFO_DEFAULT;
			int huntSearchRange = HUNT_SEARCH_DEFAULT;
			int mobChaseRange = MOB_CHASE_DEFAULT;
			boolean debugLabs = DEBUG_LABS_DEFAULT;
			final int[] classMix = MIX_DEFAULT.clone();
			final java.util.function.BiConsumer<String, String> cloud = AiCloudSettings.reading(); // Companion (09.12): Cloud* to their defaults, then read by AiCloudSettings
			for (String raw : Files.readAllLines(CONFIG, StandardCharsets.UTF_8))
			{
				final String line = raw.trim();
				final int eq = line.indexOf('=');
				if (line.isEmpty() || line.startsWith("#") || (eq <= 0))
				{
					continue;
				}
				final String key = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
				final String value = line.substring(eq + 1).trim();
				switch (key)
				{
					case "llmtimeoutseconds" -> _timeout = Math.max(10, Math.min(600, (int) num(value, 60)));
					case "lifetimeoutseconds" -> _lifeTimeout = Math.max(30, Math.min(1800, (int) num(value, 1200)));
					case "chaturl" -> _chatUrl = trimUrl(value.isEmpty() ? "http://127.0.0.1:8080" : value);
					case "lifeurl" -> _lifeUrl = trimUrl(value);
					case "strategyminutes" -> _strategyMs = (long) (Math.max(2, num(value, 120)) * 60_000);
					case "chronicleweight" -> _chronicleWeight = Math.max(1, (int) num(value, 8));
					case "chronicleminutes" -> _chronicleMs = (long) (Math.max(5, num(value, 30)) * 60_000);
					case "ambienttalkminutes" -> _ambientMs = (long) (Math.max(0, num(value, 6)) * 60_000);
					case "pkperhour" -> _pkPerHour = Math.max(0, Math.min(10, num(value, 0.4)));
					case "pkplayers" -> _pkPlayers = value.toLowerCase(Locale.ROOT);
					case "duelperhour" -> _duelPerHour = Math.max(0, Math.min(20, num(value, 0.5)));
					case "pvpperhour" -> _pvpPerHour = Math.max(0, Math.min(20, num(value, 0.25)));
					case "professionfee1" -> PROFESSION_FEES[0][0] = fee(value, AiBrain.PROFESSION_FEE_1);
					case "professionfee2" -> PROFESSION_FEES[0][1] = fee(value, AiBrain.PROFESSION_FEE_2);
					case "professionfee3" -> PROFESSION_FEES[0][2] = fee(value, AiBrain.PROFESSION_FEE_3);
					case "botprofessionfee1" -> PROFESSION_FEES[1][0] = fee(value, AiBrain.BOT_PROFESSION_FEE_1);
					case "botprofessionfee2" -> PROFESSION_FEES[1][1] = fee(value, AiBrain.BOT_PROFESSION_FEE_2);
					case "botprofessionfee3" -> PROFESSION_FEES[1][2] = fee(value, AiBrain.BOT_PROFESSION_FEE_3);
					case "onlywhenidle" -> _onlyWhenIdle = !value.equalsIgnoreCase("false");
					case "chatlanejobs" -> _chatLaneJobs = jobSet(value);
					case "chatjobsperminute" -> _chatJobsPerMinute = Math.max(1, Math.min(20, (int) num(value, 3)));
					case "chatjobquietseconds" -> _chatJobQuietMs = (long) (Math.max(0, Math.min(600, num(value, 60))) * 1000);
					case "paralleljobs" -> parallelJobs = !value.equalsIgnoreCase("false");
					case "botcraftfeepercent" -> _botCraftFeePercent = Math.max(0, Math.min(100, (int) num(value, 100)));
					case "supplyhoursmin" -> _supplyHoursMin = Math.max(0.5, Math.min(48, num(value, 2)));
					case "supplyhoursbase" -> _supplyHoursBase = Math.max(0.5, Math.min(48, num(value, 4)));
					case "supplyhoursmax" -> _supplyHoursMax = Math.max(0.5, Math.min(72, num(value, 12)));
					case "supplysharepercent" -> _supplySharePercent = Math.max(0, Math.min(100, (int) num(value, 50)));
					case "thriftsharepercent" -> _thriftSharePercent = Math.max(0, Math.min(100, (int) num(value, 50)));
					case "mapport" -> _mapPort = Math.max(0, Math.min(65535, (int) num(value, 8787)));
					case "clancrests" -> _clanCrests = !value.equalsIgnoreCase("false");
					case "cursedaura" -> _cursedAura = value.equalsIgnoreCase("true");
					case "clanchatminutes" -> _clanChatMs = (long) (Math.max(0, num(value, 18)) * 60_000);
					case "siegehour" -> _siegeHour = Math.max(0, Math.min(23, (int) num(value, 20)));
					case "clanannounce" -> _clanAnnounce = !value.equalsIgnoreCase("false");
					case "panelwidth" -> _panelWidth = Math.max(AiPanel.NARROW, Math.min(1880, (int) num(value, AiPanel.WIDE)));
					case "translittocyrillic" -> _translit = !value.equalsIgnoreCase("false");
					case "chattranslittolatin" -> _chatTranslit = !value.equalsIgnoreCase("false");
					case "companionswearing" -> _swearing = !value.equalsIgnoreCase("false");
					case "banterminminutes" -> _banterMin = Math.max(0, Math.min(240, (int) num(value, BANTER_MIN_DEFAULT)));
					case "bantermaxminutes" -> _banterMax = Math.max(0, Math.min(240, (int) num(value, BANTER_MAX_DEFAULT)));
					case "goalroads" -> goalRoads = !value.equalsIgnoreCase("false");
					case "gmshop" -> gmShop = !value.equalsIgnoreCase("false");
					case "classmanager" -> classManager = !value.equalsIgnoreCase("false");
					case "karmawashrate" -> _karmaWashRate = Math.max(1, Math.min(1000, (int) num(value, AiKarma.WASH_RATE_DEFAULT)));
					case "karmadeathlosspercent" -> _karmaDeathLoss = Math.max(AiKarma.CORE_DEATH_LOSS, Math.min(100, (int) num(value, AiKarma.DEATH_LOSS_DEFAULT)));
					case "signsalwaysopen" -> signsAlwaysOpen = value.equalsIgnoreCase("true");
					case "signsdungeons" -> signsDungeons = !value.equalsIgnoreCase("false");
					case "festival" -> festival = !value.equalsIgnoreCase("false");
					case "epicslevel80" -> epicsLevel80 = !value.equalsIgnoreCase("false");
					case "npcbuffer" -> npcBuffer = value.equalsIgnoreCase("true");
					case "buffs2hours" -> buffs2Hours = !value.equalsIgnoreCase("false");
					case "spoildwarvesonly" -> spoilDwarvesOnly = !value.equalsIgnoreCase("false");
					case "humantargets" -> humanTargets = !value.equalsIgnoreCase("false");
					case "humanwalk" -> humanWalk = !value.equalsIgnoreCase("false");
					case "fasthunt" -> fastHunt = !value.equalsIgnoreCase("false");
					case "partypairs" -> partyPairs = !value.equalsIgnoreCase("false");
					case "showmoblevel" -> showMobLevel = !value.equalsIgnoreCase("false");
					case "showmobaggro" -> showMobAggro = !value.equalsIgnoreCase("false");
					case "mobdropinfo" -> mobDropInfo = !value.equalsIgnoreCase("false");
					case "mobchaserange" -> mobChaseRange = mobChase((int) num(value, MOB_CHASE_DEFAULT));
					case "debuglabs" -> debugLabs = !value.equalsIgnoreCase("false");
					case "huntsearchrange" -> huntSearchRange = Math.max(HUNT_SEARCH_MIN, Math.min(HUNT_SEARCH_MAX, (int) num(value, HUNT_SEARCH_DEFAULT)));
					default ->
					{
						final int group = mixGroup(key);
						if (group >= 0)
						{
							classMix[group] = Math.max(0, Math.min(1000, (int) num(value, MIX_DEFAULT[group]))); // 0 is a value: the group gets no new bot.
						}
						else
						{
							cloud.accept(key, value); // Cloud* keys (the rest is ignored there)
						}
					}
				}
			}
			_goalRoads = goalRoads;
			_gmShop = gmShop;
			_classManager = classManager;
			_parallelJobs = parallelJobs;
			_signsAlwaysOpen = signsAlwaysOpen;
			_signsDungeons = signsDungeons;
			_festival = festival;
			_epicsLevel80 = epicsLevel80;
			_npcBuffer = npcBuffer;
			_buffs2Hours = buffs2Hours;
			_spoilDwarvesOnly = spoilDwarvesOnly;
			_humanTargets = humanTargets;
			_humanWalk = humanWalk;
			_fastHunt = fastHunt;
			_partyPairs = partyPairs;
			_showMobLevel = showMobLevel;
			_showMobAggro = showMobAggro;
			_mobDropInfo = mobDropInfo;
			_huntSearchRange = huntSearchRange;
			_mobChaseRange = mobChaseRange;
			_debugLabs = debugLabs;
			_classMix = classMix;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiLife: cannot read " + CONFIG.toAbsolutePath() + ": " + e.getMessage());
		}
		AiTranslit.setEnabled(_translit);
		AiSocial.setTranslit(_chatTranslit); // step 26: bot output to the client; //aibot translit on|off until a restart
		AiTemper.setSwearing(_swearing);
		AiBanter.setMinutes(_banterMin, _banterMax); // ADR-0038: max 0 - no banter (a legal value).
		AiGmShop.settingRead(); // G1a: GmShop changed - the NPCs and the open windows in the thread pool, not under this lock.
		plugKarma(); // ADR-0086: the core's karma rate of a monster kill follows life.ini KarmaWashRate.
		if (_signsDungeons != dungeonsBefore)
		{
			dungeonRoads(); // Owner 25.12: the entrances through the dungeon guides appeared / went - after the field is written.
		}
		epicLevels(); // ADR-1002: EpicsLevel80 changed - the NPC templates in the thread pool, not under this lock.
		npcBuffer(true); // ADR-1004: NpcBuffer / Buffs2Hours changed - the NPC and the skills in the thread pool, not under this lock.
		spoilRule(); // ADR-0108: SpoilDwarvesOnly changed - the players' Spoil / Sweeper in the thread pool, not under this lock.
		mobInfo(); // ADR-0108 (round 3): the level, the marks and the drop window of the monsters follow life.ini.
		LOGGER.info("AiLife: Seven Signs registration " + (_signsAlwaysOpen ? "kept open (SignsAlwaysOpen)" : "by the core's calendar") + ", outings into the Seven Signs dungeons " + (_signsDungeons ? "on" : "off (SignsDungeons)") + ", to the Festival of Darkness " + (_festival ? "on" : "off (Festival)") + ", Spoil and Sweeper " + (_spoilDwarvesOnly ? "only for the dwarves" : "for every class") + ", human choice of a monster " + (_humanTargets ? "on" : "off") + " (search " + _huntSearchRange + "), human walk " + (_humanWalk ? "on" : "off") + ", fast hunt " + (_fastHunt ? "on" : "off") + ", pairs in a party " + (_partyPairs ? "on" : "off") + ", over a monster: level " + (_showMobLevel ? "on" : "off") + ", marks " + (_showMobAggro ? "on" : "off") + ", drop window " + (_mobDropInfo ? "on" : "off") + ", class mix " + java.util.Arrays.toString(_classMix) + " (" + String.join(" / ", MIX_GROUPS) + ").");
		LOGGER.info("AiLife: translit to Cyrillic for the model " + (_translit ? "on" : "off") + ", bot chat to Latin " + (_chatTranslit ? "on" : "off") + ", swearing tempers " + (_swearing ? "on" : "off") + ", companions' banter " + (_banterMax == 0 ? "off" : "after " + _banterMin + ".." + _banterMax + " min of the owner's silence") + ".");
		LOGGER.info("AiLife: chat model " + _chatUrl + " (timeout " + _timeout + " s), background model " + (_lifeUrl.isEmpty() ? "none (shares chat)" : _lifeUrl + " (timeout " + _lifeTimeout + " s)") + ", strategy every " + (_strategyMs / 60_000) + " min, chapter at weight " + _chronicleWeight + ", not sooner than " + (_chronicleMs / 60_000) + " min after the last one, ambient talk " + (_ambientMs / 60_000) + " min, PK " + _pkPerHour + "/h (players: " + _pkPlayers + "), duel " + _duelPerHour + "/h, PvP " + _pvpPerHour + "/h, Class Manager players " + PROFESSION_FEES[0][0] + " / " + PROFESSION_FEES[0][1] + " / " + PROFESSION_FEES[0][2] + ", bots " + PROFESSION_FEES[1][0] + " / " + PROFESSION_FEES[1][1] + " / " + PROFESSION_FEES[1][2] + " adena, bots pay " + _botCraftFeePercent + "% of the crafters' fee, consumables " + _supplyHoursMin + " / " + _supplyHoursBase + " / " + _supplyHoursMax + " h, at most " + _supplySharePercent + "% of the bag a trip, on the chat model: " + (_chatLaneJobs.isEmpty() ? "none" : String.join(", ", new java.util.TreeSet<>(_chatLaneJobs)) + " (" + _chatJobsPerMinute + "/min, quiet " + (_chatJobQuietMs / 1000) + " s after a player)") + ", second slot of the chat model " + (_parallelJobs ? "used when it has one" : "off (ParallelJobs false)") + ".");
	}

	/** Owner 25.12: life.ini SignsDungeons changed - the cached walking fields and journeys are counted again (the ENTER legs, AiJourney.open). */
	private static void dungeonRoads()
	{
		try
		{
			AiRoutes.costsChanged();
		}
		catch (LinkageError | RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiLife: SignsDungeons - the cached roads were not dropped: " + e);
		}
	}

	/** ADR-1004: life.ini NpcBuffer and Buffs2Hours go to the world (AiBufferBody); a harness without the core's classes has no body to load. */
	private static void npcBuffer(boolean read)
	{
		try
		{
			if (read)
			{
				AiBufferBody.settingRead();
			}
		}
		catch (LinkageError | RuntimeException e)
		{
			LOGGER.fine("AiLife: no core here - NpcBuffer / Buffs2Hours are not applied (" + e + ").");
		}
	}

	/** ADR-1002: life.ini EpicsLevel80 goes to the NPC templates (AiEpicLevels, the body); a harness without the core's classes has no body to load. */
	private static void epicLevels()
	{
		try
		{
			AiEpicLevels.settingRead();
		}
		catch (LinkageError | RuntimeException e)
		{
			LOGGER.fine("AiLife: no core here - EpicsLevel80 is not applied (" + e + ").");
		}
	}

	/** ADR-0108: life.ini SpoilDwarvesOnly goes to the players' skills (AiSpoilRule, the body); a harness without the core's classes has no body to load. */
	private static void spoilRule()
	{
		try
		{
			AiSpoilRule.settingRead();
		}
		catch (LinkageError | RuntimeException e)
		{
			LOGGER.fine("AiLife: no core here - SpoilDwarvesOnly is not applied (" + e + ").");
		}
	}

	/** ADR-0108 (owner quiz 24.12, round 3): life.ini ShowMobLevel, ShowMobAggro, MobDropInfo go to the core (AiMobInfo, the body); a harness without the core's classes has no body to load. */
	private static void mobInfo()
	{
		try
		{
			AiMobInfo.plug(showMobLevel(), showMobAggro(), mobDropInfo());
			AiMobInfo.plugChase(mobChaseRange());
		}
		catch (LinkageError | RuntimeException e)
		{
			LOGGER.fine("AiLife: no core here - ShowMobLevel, ShowMobAggro and MobDropInfo are not applied (" + e + ").");
		}
	}

	/** ADR-0108: life.ini SignsAlwaysOpen - AiSigns (the body) opens the registration again when the core's calendar has closed it. */
	private static void signsKeeper()
	{
		if (!_signsAlwaysOpen)
		{
			return;
		}
		try
		{
			AiSigns.keepOpen();
		}
		catch (LinkageError | RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiLife: SignsAlwaysOpen - the Seven Signs registration was not opened: " + e);
		}
	}

	/** ADR-0108: the index of a life.ini key "mix<group>" (lower case) in {@link #MIX_GROUPS}, -1 - not such a key. */
	private static int mixGroup(String key)
	{
		if (!key.startsWith("mix"))
		{
			return -1;
		}
		for (int i = 0; i < MIX_GROUPS.size(); i++)
		{
			if (MIX_GROUPS.get(i).toLowerCase(Locale.ROOT).equals(key.substring(3)))
			{
				return i;
			}
		}
		return -1;
	}

	/** ADR-0086: life.ini KarmaWashRate goes to the core (AiPkDrop, the body); a harness without the core's classes has no body to load. */
	private static void plugKarma()
	{
		try
		{
			AiPkDrop.plugKarmaWash(_karmaWashRate);
		}
		catch (LinkageError e)
		{
			LOGGER.fine("AiLife: no core here - KarmaWashRate is not applied (" + e + ").");
		}
	}

	/** Core 28.11: "DEATH ANALYSIS, MEMORY" -> {DEATH ANALYSIS, MEMORY} (upper case); empty -> none. */
	private static java.util.Set<String> jobSet(String value)
	{
		final java.util.Set<String> set = new java.util.HashSet<>();
		for (String part : value.split("[,;]"))
		{
			final String name = part.trim().toUpperCase(Locale.ROOT);
			if (!name.isEmpty())
			{
				set.add(name);
			}
		}
		return java.util.Collections.unmodifiableSet(set);
	}

	/**
	 * Core 28.11 (LLM quiz «вариант 2»): does this background job run on the chat model (life.ini ChatLaneJobs)? By the first words of its
	 * name: "MEMORY of talk with X" is MEMORY.
	 */
	static boolean onChatLane(String what)
	{
		if (what == null)
		{
			return false;
		}
		final String w = what.toUpperCase(Locale.ROOT);
		for (String job : _chatLaneJobs)
		{
			if (w.startsWith(job))
			{
				return true;
			}
		}
		return false;
	}

	/** Core 28.11: chat-model background jobs a minute at most (life.ini ChatJobsPerMinute). */
	static int chatJobsPerMinute()
	{
		return _chatJobsPerMinute;
	}

	/** Core 28.11: no chat-model background job this long after a player's line (life.ini ChatJobQuietSeconds). */
	static long chatJobQuietMs()
	{
		return _chatJobQuietMs;
	}

	/** @return life.ini ParallelJobs (true / false, default true): the only consumer is AiLlm.parallelJobs (owner quiz 14.12 evening) */
	static boolean parallelJobs()
	{
		return _parallelJobs;
	}

	/** Phase 2b: keys added after the file was written (DuelPerHour, PvpPerHour) are appended with their comments. */
	private static void appendMissing() throws java.io.IOException
	{
		final String text = Files.readString(CONFIG, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
		final StringBuilder add = new StringBuilder();
		final String[] lines = DEFAULT_CONFIG.split("\r\n"); // Companion (09.12): was "\n" - every appended line ended with "\r\r\n".
		for (int i = 0; i < lines.length; i++)
		{
			final String line = lines[i].trim();
			final int eq = line.indexOf('=');
			if (line.startsWith("#") || (eq <= 0))
			{
				continue;
			}
			final String key = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
			if (java.util.regex.Pattern.compile("(?m)^\\s*" + java.util.regex.Pattern.quote(key) + "\\s*=").matcher(text).find())
			{
				continue;
			}
			int c = i;
			while ((c > 0) && lines[c - 1].trim().startsWith("#"))
			{
				c--;
			}
			for (int j = c; j <= i; j++)
			{
				add.append(lines[j]).append(System.lineSeparator());
			}
		}
		if (add.length() > 0)
		{
			Files.writeString(CONFIG, System.lineSeparator() + add, StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
			LOGGER.info("AiLife: added new settings to " + CONFIG.toAbsolutePath());
		}
	}

	/**
	 * Companion (09.12, ADR-0037): writes one setting into life.ini and reads the settings again. Every line with this key gets the new
	 * value; comments, the other lines and their order stay as they are; a key missing in the file is appended. Only keys of
	 * {@link #DEFAULT_CONFIG}.
	 * @param key a key of life.ini (any case)
	 * @param value the new value (one line)
	 * @return {@code false} for an unknown key, a value with a line break or a write error
	 */
	static synchronized boolean setValue(String key, String value)
	{
		if ((key == null) || (value == null) || (value.indexOf('\n') >= 0) || (value.indexOf('\r') >= 0))
		{
			return false;
		}
		String known = null;
		for (String line : DEFAULT_CONFIG.split("\r\n"))
		{
			final int eq = line.indexOf('=');
			if (!line.startsWith("#") && (eq > 0) && line.substring(0, eq).trim().equalsIgnoreCase(key.trim()))
			{
				known = line.substring(0, eq).trim();
				break;
			}
		}
		if (known == null)
		{
			return false;
		}
		try
		{
			if (!Files.exists(CONFIG))
			{
				Files.createDirectories(CONFIG.getParent());
				Files.writeString(CONFIG, DEFAULT_CONFIG, StandardCharsets.UTF_8);
			}
			appendMissing();
			final String text = Files.readString(CONFIG, StandardCharsets.UTF_8);
			final String newline = text.contains("\r\n") ? "\r\n" : System.lineSeparator();
			final String[] lines = text.split("\r?\n", -1);
			boolean found = false;
			for (int i = 0; i < lines.length; i++)
			{
				final String line = lines[i];
				final int eq = line.indexOf('=');
				if (!line.trim().startsWith("#") && (eq > 0) && line.substring(0, eq).trim().equalsIgnoreCase(known))
				{
					lines[i] = line.substring(0, eq).stripTrailing() + " = " + value.trim() + (line.endsWith("\r") ? "\r" : ""); // a stray CR of an old append stays
					found = true;
				}
			}
			String result = String.join(newline, lines);
			if (!found)
			{
				result += (result.isEmpty() || result.endsWith(newline) ? "" : newline) + known + " = " + value.trim() + newline;
			}
			final Path tmp = CONFIG.resolveSibling(CONFIG.getFileName() + ".tmp");
			Files.writeString(tmp, result, StandardCharsets.UTF_8);
			Files.move(tmp, CONFIG, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		}
		catch (java.io.IOException e)
		{
			LOGGER.warning("AiLife: cannot write " + known + " into " + CONFIG.toAbsolutePath() + ": " + e.getMessage());
			return false;
		}
		readConfig();
		return true;
	}

	/**
	 * Core 07.11b: Class Manager fee of the profession after this class tier (0 = the 1st, 1 = the 2nd, 2 = the 3rd) - life.ini.
	 * @param bot the bots' price (BotProfessionFee*), else the players' one (ProfessionFee*)
	 */
	static int professionFee(int tier, boolean bot)
	{
		return (tier < 0) || (tier > 2) ? -1 : PROFESSION_FEES[bot ? 1 : 0][tier];
	}

	/** An adena amount of life.ini (up to the adena limit of the game). */
	private static int fee(String value, int def)
	{
		return (int) Math.max(0, Math.min(Integer.MAX_VALUE, num(value, def)));
	}

	static double duelPerHour()
	{
		return _duelPerHour;
	}

	static double pvpPerHour()
	{
		return _pvpPerHour;
	}

	private static double num(String value, double def)
	{
		try
		{
			return Double.parseDouble(value.replace(',', '.'));
		}
		catch (NumberFormatException e)
		{
			return def;
		}
	}

	static int llmTimeoutSeconds()
	{
		return _timeout;
	}

	static int lifeTimeoutSeconds()
	{
		return _lifeTimeout;
	}

	static String chatUrl()
	{
		return _chatUrl;
	}

	/** @return the background model's base URL, or "" (none) */
	static String lifeUrl()
	{
		return _lifeUrl;
	}

	private static String trimUrl(String url)
	{
		String u = url.trim();
		while (u.endsWith("/"))
		{
			u = u.substring(0, u.length() - 1);
		}
		return u;
	}

	static double pkPerHour()
	{
		return _pkPerHour;
	}

	/** May a predator bot PK this real player (affinity of the bot to him)? */
	static boolean mayPk(int affinity)
	{
		return switch (_pkPlayers)
		{
			case "any" -> true;
			case "grudge" -> affinity <= -30;
			default -> false;
		};
	}

	// ---------------------------------------------------------------- scheduler

	private static void tick()
	{
		try
		{
			final AiBotManager manager = AiBotManager.getInstance();
			final List<AiBot> bots = new ArrayList<>();
			for (AiBot b : manager.getBots())
			{
				if (b.isSpawned() && (b.getPlayer() != null))
				{
					bots.add(b);
					b.getPersona().saveIfDirty();
				}
			}
			final AiLlm llm = manager.llm();
			// ADR-0054: a story that runs on the chat model (all of them without the 8B, the ChatLaneJobs with it) starts only on an idle
			// chat lane, and the decision queued just below kept it busy on 86 % of the ticks (run of 10-12.12). Every STORY_TURN-th tick
			// is the stories' when one is due: no new decision then, the lane is free and one story starts.
			final boolean storyTurn = storyTurn(++_tickNo, !bots.isEmpty() && storyDue(llm, bots));
			if (((_tickNo % PERF_EVERY) == 0) && AiDebugLog.on("-"))
			{
				// ADR-0054: the meter of the caches - how many walking fields were counted and how many came from the cache, the NPC searches.
				AiDebugLog.log("-", "SYS", "PERF " + AiRoutes.fieldStats() + "; " + AiSocial.npcIndexStats() + "; " + AiPath.stats());
			}
			signsKeeper(); // ADR-0108: life.ini SignsAlwaysOpen - the registration the core's calendar closed is opened again.
			if (((_tickNo % AiEconomy.EVERY_TICKS) == 0) && AiDebugLog.on("-"))
			{
				AiEconomy.log(bots); // ADR-0085: the meter of the economy - how the bots of every grade are dressed, what they lack, what was made.
				AiDebugLog.log("-", "SYS", AiClanStock.line()); // ADR-0088: the clans' common stocks - parts and gear in / out, the treasuries' purchases.
			}
			// Core 06.11: decisions first, on their own lane (the chat model on the GPU) - a quest the bot is stuck at, then the
			// career strategy of the bot whose turn is the most overdue (never asked first). The stories below never hold them up.
			if (!bots.isEmpty() && !llm.decisionBusy() && !storyTurn)
			{
				decide(llm, bots);
			}
			// Core 28.11 (LLM quiz «вариант 2»): memories of talks on the chat model (ChatLaneJobs) do not wait behind the 8B's legends.
			// Only when the chat model is free and quiet after a player's line, under its limit a minute (AiLlm.chatJobMayStart);
			// a decision queued just above makes it wait for the next tick. Owner quiz 14.12 evening: with the second slot of the chat
			// model it goes there at once, beside the chat.
			final boolean memoryOnChat = onChatLane("MEMORY") && llm.chatUp();
			if (memoryOnChat && !bots.isEmpty() && llm.chatJobMayStart())
			{
				for (AiBot b : bots)
				{
					final AiPersona.Relation r = b.getPersona().talkReady();
					if (r != null)
					{
						memory(llm, b, r);
						break;
					}
				}
			}
			if (llm.lifeBusy() || !llm.lifeMayStart(_onlyWhenIdle) || bots.isEmpty())
			{
				return;
			}
			// 1. Biographies first: a bot without a story cannot play its role.
			for (AiBot b : bots)
			{
				if (b.getPersona().needsBio())
				{
					bio(llm, b);
					return;
				}
			}
			// 2. Memories of finished conversations (Core 28.11: on the 8B only if they are not on the chat model).
			for (AiBot b : memoryOnChat ? List.<AiBot> of() : bots)
			{
				final AiPersona.Relation r = b.getPersona().talkReady();
				if (r != null)
				{
					memory(llm, b, r);
					return;
				}
			}
			// 3. The next chapter of the chronicle. Core 20.11 (LLM quiz «починить и замедлить»): not sooner than ChronicleMinutes after the last
			// chapter or attempt (on 19-20.11 every chapter timed out at 600 s and was asked again at once - the 8B burned the CPU for nothing).
			// ADR-0054: a chapter the model did not take does not end the tick - the legends below get their chance.
			if (chapterDue() && chapter(llm, bots.get(0).getName()))
			{
				return;
			}
			// 4. Legends of long biographies. ADR-0075 (run 16.12): in turn - the search goes on after the bot asked last (was: from the head
			// of the list every time; the request of the 48th bot always failed and the 385 bots behind it got no legend in 5 h 47 min).
			final List<String> names = bots.stream().map(AiBot::getName).toList();
			final int next = nextInTurn(names, _legendLast, _legendAt, i -> bots.get(i).getPersona().needsLegend());
			if (next >= 0)
			{
				if (legend(llm, bots.get(next)))
				{
					_legendLast = names.get(next);
					_legendAt = next;
				}
				return;
			}
			// 6. Two bots near each other talk.
			if ((_ambientMs > 0) && ((System.currentTimeMillis() - _lastAmbient) > _ambientMs))
			{
				_lastAmbient = System.currentTimeMillis();
				manager.ambientTalk();
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiLife: tick failed", e);
		}
	}

	/** ADR-0054: every this-many-th tick (15 s each) belongs to the stories on the chat model when one is due. */
	static final int STORY_TURN = 4;
	/** ADR-0054: the PERF line of the debug log every this many ticks (5 minutes). */
	static final int PERF_EVERY = 20;
	private static int _tickNo;
	/**
	 * ADR-0075 (run 16.12): the bot whose legend was asked last and its place in the list. A round over hundreds of bots takes hours, so
	 * after a start of the server it begins at a random place - otherwise the tail of the list would wait for a run longer than a round.
	 */
	private static String _legendLast;
	private static int _legendAt = java.util.concurrent.ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE);

	/**
	 * ADR-0075 (run 16.12): whose turn is it - the first due one after {@code last}, round the whole list ({@code last} itself comes at the end).
	 * @param lastAt where {@code last} stood: the search starts there when it is not in the list any more (or there was none yet)
	 * @return the index in {@code names}, -1 - nobody is due
	 */
	static int nextInTurn(List<String> names, String last, int lastAt, java.util.function.IntPredicate due)
	{
		final int size = names.size();
		final int found = last == null ? -1 : names.indexOf(last);
		for (int i = 0; i < size; i++)
		{
			final int index = (int) (((found >= 0 ? found + 1L : lastAt) + i) % size);
			if (due.test(index))
			{
				return index;
			}
		}
		return -1;
	}

	/** ADR-0054: is this tick the stories' (no new decision is queued, so the chat lane is free for one story)? */
	static boolean storyTurn(int tickNo, boolean due)
	{
		return due && ((tickNo % STORY_TURN) == 0);
	}

	/** The next chapter of the chronicle may be asked now (the rule of step 3 of the tick). */
	private static boolean chapterDue()
	{
		final int weight = AiChronicle.pendingWeight();
		final long gap = System.currentTimeMillis() - Math.max(AiChronicle.lastChapterTime(), _chapterAskedAt);
		return !_chronicleRunning && (weight > 0) && (gap >= _chronicleMs) && ((weight >= _chronicleWeight) || (gap >= (2 * _chronicleMs)));
	}

	/**
	 * ADR-0054: does a story wait that would run on the CHAT model? Without the background server every story does; with it only the
	 * jobs of life.ini ChatLaneJobs (by default the memories of talks). The 8B's own stories need no turn - it has its own lane.
	 */
	private static boolean storyDue(AiLlm llm, List<AiBot> bots)
	{
		if (!llm.chatUp())
		{
			return false;
		}
		// Without the background server every story shares the chat lane, one at a time: while one runs there (lifeBusy) nothing
		// starts beside it and the turn would be wasted. With the server only the jobs of ChatLaneJobs come here.
		final boolean shared = !llm.lifeServerUp();
		if (shared && llm.lifeBusy())
		{
			return false;
		}
		// Owner quiz 14.12 evening: a job of ChatLaneJobs in the second slot of the chat model needs no free chat lane - no turn for it.
		final boolean slot2 = llm.parallelJobs();
		if (needsTurn("CHRONICLE", shared, slot2) && chapterDue())
		{
			return true;
		}
		final boolean bio = needsTurn("BIO", shared, slot2);
		final boolean memory = needsTurn("MEMORY", shared, slot2);
		final boolean legend = needsTurn("LEGEND", shared, slot2);
		if (!bio && !memory && !legend)
		{
			return false;
		}
		for (AiBot b : bots)
		{
			final AiPersona p = b.getPersona();
			if ((bio && p.needsBio()) || (legend && p.needsLegend()) || (memory && (p.talkReady() != null)))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * ADR-0054 + owner quiz 14.12 evening: does a story of this kind need the stories' turn (a free chat lane)? A job of ChatLaneJobs
	 * needs it only without the second slot; any other one - only when it shares the chat lane (no background server).
	 */
	static boolean needsTurn(String job, boolean shared, boolean slot2)
	{
		return onChatLane(job) ? !slot2 : shared;
	}

	private static String schema(String... fields)
	{
		final StringBuilder props = new StringBuilder();
		final StringBuilder req = new StringBuilder();
		for (String f : fields)
		{
			final String[] kv = f.split(":", 2);
			props.append(props.length() > 0 ? "," : "").append('"').append(kv[0]).append("\":").append(kv[1]);
			req.append(req.length() > 0 ? "," : "").append('"').append(kv[0]).append('"');
		}
		return "{\"type\":\"object\",\"properties\":{" + props + "},\"required\":[" + req + "]}";
	}

	private static String bard()
	{
		return "Ты — " + AiChronicle.chronicler() + "\n" + AiChronicle.style() + "\nМир: " + AiChronicle.canonShort();
	}

	// ---------------------------------------------------------------- 1. biography

	private static void bio(AiLlm llm, AiBot bot)
	{
		final AiPersona p = bot.getPersona();
		final Player player = bot.getPlayer();
		p.bioTried();
		final String system = bard() + "\nТвой народ героя: " + AiChronicle.raceText(p.race());
		final StringBuilder user = new StringBuilder();
		user.append("Напиши биографию Пробуждённого.\nИмя: ").append(p.getName()).append(". Кто: ").append(p.raceWord()).append(". Сейчас: ").append(player.getPlayerClass()).append(", ").append(player.getLevel()).append(" уровень силы.\n");
		user.append("Призвание: ").append(bot.getCareer().role().text).append(". Характер: ").append(p.traitsText()).append(". Мат: ").append(p.swearingText()).append(".\n");
		user.append("Зерно происхождения: ").append(p.origin()).append(".\n");
		user.append("Сага: ").append(AiChronicle.sagaPrologue()).append('\n');
		final String heritage = p.heritageForBio();
		if (!heritage.isEmpty())
		{
			// N1c: the bot heard of 1-2 heroes of the past generation (AiLegacy) - kin or a friend; the bard weaves them in.
			user.append("Из прошлого поколения он знает по рассказам (вплети в биографию одной-двумя фразами: кем они ему приходились, что он о них слышал, что от них взял - но жил он своей жизнью):\n").append(heritage).append('\n');
		}
		final String chapters = String.join(" ", p.chapters());
		if (!chapters.isEmpty())
		{
			user.append("Что о нём уже известно: ").append(chapters).append('\n');
		}
		final AiDossier dossier = p.dossier();
		if (dossier != null)
		{
			// Core 18.11: the past is the dossier - the bard retells it, adds no kin, places or events of his own.
			user.append("Его прошлое — правда (перескажи образно, НЕ добавляй новой родни, мест и событий, не меняй имён): ").append(dossier.coreText()).append('\n');
		}
		user.append("Ответь JSON:\n- bio: 4-6 предложений от третьего лица — откуда он, что потерял, какая мечта или боль ведёт, чего боится, кому не доверяет, какую клятву дал себе; свяжи с тайной Пробуждения (он проснулся в деревне своего народа, помня лишь имя и сон о песне над тёмной водой, но обрывки прошлого возвращаются);\n");
		user.append("- motto: его присказка от первого лица, в его манере речи (с матом, если он матерится);\n- speech: как он говорит в чате — 1 фраза (слова-паразиты, обращения, клятвы своего бога).");
		final boolean ok = llm.requestJson(p.getName(), "BIO", system, user.toString(), schema("bio:{\"type\":\"string\",\"maxLength\":1000}", "motto:{\"type\":\"string\",\"maxLength\":140}", "speech:{\"type\":\"string\",\"maxLength\":180}"), 0.9, 600, json ->
		{
			final String text = AiLlm.cleanup(AiData.getString(json, "bio", ""));
			if ((text == null) || (text.length() < 40))
			{
				return;
			}
			p.setBio(text, AiLlm.cleanup(AiData.getString(json, "motto", "")), AiLlm.cleanup(AiData.getString(json, "speech", "")));
			LOGGER.info("AiLife: biography of " + p.getName() + " written (" + text.length() + " chars).");
			if (AiDebugLog.on(p.getName()))
			{
				AiDebugLog.log(p.getName(), "STORY", "BIO: " + text + " | motto: " + p.motto());
			}
			AiChronicle.note(p.getName(), p.getName() + ", " + p.raceWord() + p.g(", пробудился и вступил", ", пробудилась и вступила") + " на путь: " + bot.getCareer().role().text, 1);
		});
		if (ok && AiDebugLog.on(p.getName()))
		{
			AiDebugLog.log(p.getName(), "STORY", "asks the bard for a biography (origin «" + p.origin() + "»)");
		}
	}

	// ---------------------------------------------------------------- 2. memory of a conversation

	private static void memory(AiLlm llm, AiBot bot, AiPersona.Relation r)
	{
		final AiPersona p = bot.getPersona();
		final List<String> talk = p.takeTalk(r);
		if (talk.isEmpty())
		{
			return;
		}
		final String system = "Ты — память персонажа " + p.getName() + " (" + p.raceWord() + ", " + p.traitsText() + "). " + AiChronicle.style();
		final StringBuilder user = new StringBuilder();
		user.append("Разговор ").append(p.getName()).append(" с ").append(r.name).append(r.bot ? "" : " (странник из другого мира — игрок)").append(" (старые сверху):\n");
		for (String line : talk)
		{
			user.append(line).append('\n');
		}
		user.append("Прежде: ").append(p.relationText(r.name)).append('\n');
		user.append("Прежние записи не повторяй: запомни только новое из этого разговора. Нового нет — memory оставь пустой строкой.\n"); // ADR-0090.
		user.append("Ответь JSON:\n- memory: что ").append(p.getName()).append(" запомнит об этой встрече — одна фраза от первого лица, в его манере (не пересказ всего разговора, а суть: что узнал, что почувствовал, что обещано);\n");
		user.append("- affinity: изменение симпатии к ").append(r.name).append(" от -20 до 20;\n- trust: изменение доверия от -20 до 20;\n");
		user.append("- notable: true, если встреча достойна летописи (клятва, ссора, угроза, сделка, тайна, начало дружбы или вражды);\n- chronicle: если notable — одна фраза для летописи в голосе барда, иначе пустая строка.");
		final String other = r.name;
		llm.requestJson(p.getName(), "MEMORY of talk with " + other, system, user.toString(), schema("memory:{\"type\":\"string\",\"maxLength\":200}", "affinity:{\"type\":\"integer\",\"minimum\":-20,\"maximum\":20}", "trust:{\"type\":\"integer\",\"minimum\":-20,\"maximum\":20}", "notable:{\"type\":\"boolean\"}", "chronicle:{\"type\":\"string\",\"maxLength\":240}"), 0.6, 260, json ->
		{
			if (json == null)
			{
				return;
			}
			final String mem = AiLlm.cleanup(AiData.getString(json, "memory", ""));
			final int aff = Math.max(-20, Math.min(20, AiData.getInt(json, "affinity")));
			final int trust = Math.max(-20, Math.min(20, AiData.getInt(json, "trust")));
			final boolean kept = p.adjust(other, aff, trust, mem); // ADR-0090: a memory that loops or repeats a note already kept is dropped.
			if (kept)
			{
				p.remember(mem, other);
			}
			final String line = AiLlm.cleanup(AiData.getString(json, "chronicle", ""));
			if (AiData.getBoolean(json, "notable", false) && (line != null) && !line.isBlank())
			{
				AiChronicle.note(p.getName(), line, 2);
			}
			if (AiDebugLog.on(p.getName()))
			{
				AiDebugLog.log(p.getName(), "STORY", "MEMORY of " + other + ": \"" + mem + "\" affinity " + (aff >= 0 ? "+" : "") + aff + ", trust " + (trust >= 0 ? "+" : "") + trust + " -> " + p.relationText(other) + (kept || (mem == null) || mem.isBlank() ? "" : " | NOT KEPT: repeats what is remembered") + (AiData.getBoolean(json, "notable", false) ? " | CHRONICLE: " + line : ""));
			}
		});
	}

	// ---------------------------------------------------------------- 3. chronicle chapter

	/** Core 20.11: events given to one chapter (was 20) and heroes described in its prompt - the prompt was ~11k chars, 8.5 min of reading. */
	private static final int CHAPTER_EVENTS = 12;
	private static final int CHAPTER_HEROES = 6;
	/** Core 20.11: titles of this many last chapters are forbidden (on 19.11 twelve chapters in a row were «Имя, что зовёт...: I..XII»). */
	private static final int CHAPTER_TITLES = 5;
	/** After this many rejected chapters in a row, save the most important events of the last one. */
	static final int CHAPTER_REJECTS = 3;
	/** Rejected chapters in a row, carried only in memory. Guarded by the AiLife class monitor. */
	private static int _chapterRejected;

	/**
	 * ADR-0078 (owner quiz 17.12, run 17.12): the line about the last chapter in the request - its title only. With its first 240
	 * characters the 4B model began every new chapter with the same words, the copy was rejected and the same request came again.
	 */
	static String lastChapterLine(AiChronicle.Chapter last)
	{
		return last == null ? "Пролог: " + AiChronicle.sagaPrologue() : "Прошлая глава называлась «" + last.title() + "». Не повторяй её начало и фразы.";
	}

	/**
	 * A chapter was rejected (no hero named or a copy). The {@value #CHAPTER_REJECTS}th in a row saves a factual fallback
	 * from the last selection and starts the count again.
	 * @return the saved fallback, or null until one is saved
	 */
	static synchronized AiChronicle.Chapter chapterRejected(List<AiChronicle.Event> chosen)
	{
		if (++_chapterRejected < CHAPTER_REJECTS)
		{
			return null;
		}
		_chapterRejected = 0;
		return AiChronicle.addFallbackChapter(chosen);
	}

	/** ADR-0078: a written chapter ends the count of the rejected ones. */
	static synchronized void chapterAccepted()
	{
		_chapterRejected = 0;
	}

	/** @return {@code true} if the chapter was asked (the model took the request) */
	private static boolean chapter(AiLlm llm, String logBot)
	{
		final List<AiChronicle.Event> events = AiChronicle.pending();
		if (events.isEmpty())
		{
			return false;
		}
		// Core 20.11: the heaviest events (the newest among equals), told in their order.
		final List<AiChronicle.Event> chosen = new ArrayList<>(events);
		chosen.sort((a, b) -> a.weight() != b.weight() ? Integer.compare(b.weight(), a.weight()) : Long.compare(b.time(), a.time()));
		chosen.subList(Math.min(CHAPTER_EVENTS, chosen.size()), chosen.size()).clear();
		chosen.sort((a, b) -> Long.compare(a.time(), b.time()));
		final List<AiChronicle.Chapter> recent = AiChronicle.lastChapters(CHAPTER_TITLES);
		final AiChronicle.Chapter last = recent.isEmpty() ? null : recent.get(recent.size() - 1);
		// The static part first (bard, canon, the turns of the threads) - the same in every chapter, llama.cpp reuses it from its cache.
		final String system = bard() + "\nВозможные повороты нитей саги «" + AiChronicle.sagaTitle() + "»:\n" + AiChronicle.threadSeeds() + "Нити сейчас (id «название»: что сейчас):\n" + AiChronicle.threadsText();
		final StringBuilder user = new StringBuilder();
		// Core 20.11: the whole text of the last chapter was copied chapter after chapter; ADR-0078: its start was too - only the title now.
		user.append(lastChapterLine(last)).append('\n');
		if (!recent.isEmpty())
		{
			final List<String> titles = new ArrayList<>();
			for (AiChronicle.Chapter c : recent)
			{
				titles.add("«" + c.title() + "»");
			}
			user.append("Названия последних глав (НЕ повторяй их и не продолжай их нумерацией): ").append(String.join(", ", titles)).append('\n');
		}
		user.append("Что случилось с тех пор (кто — что):\n");
		final List<String> heroes = new ArrayList<>();
		for (AiChronicle.Event e : chosen)
		{
			user.append("- ").append(e.who()).append(": ").append(e.text()).append('\n');
			if (!heroes.contains(e.who()))
			{
				heroes.add(e.who());
			}
		}
		user.append("Герои: ").append(String.join(", ", heroes)).append('\n');
		int described = 0;
		for (String h : heroes)
		{
			final AiBot b = AiBotManager.getInstance().getBot(h);
			if ((b != null) && (described++ < CHAPTER_HEROES))
			{
				user.append("О ").append(h).append(": ").append(b.getPersona().raceWord()).append(", ").append(b.getPersona().storyText(140)).append('\n');
			}
		}
		user.append("Напиши следующую главу о ЭТИХ событиях. Ответь JSON:\n- title: новое название главы, не похожее на прошлые;\n- text: 4-7 предложений, художественно, связывая эти события в одну историю и развивая 1-2 нити саги. Назови героев по именам, как в списке (латиницей). Смерти, победы и встречи — только из списка; фантазия — в толковании, знамениях, слухах, чувствах и загадках;\n");
		user.append("- heroes: для героев главы — name и line (одна фраза в его личную биографию, в голосе барда);\n- threads: какие нити продвинулись — id и development (новое состояние нити, 1 фраза).");
		final String schema = schema("title:{\"type\":\"string\",\"maxLength\":80}", "text:{\"type\":\"string\",\"maxLength\":1000}", //
			"heroes:{\"type\":\"array\",\"maxItems\":6,\"items\":{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\",\"maxLength\":20},\"line\":{\"type\":\"string\",\"maxLength\":160}},\"required\":[\"name\",\"line\"]}}", //
			"threads:{\"type\":\"array\",\"maxItems\":2,\"items\":{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\",\"maxLength\":30},\"development\":{\"type\":\"string\",\"maxLength\":160}},\"required\":[\"id\",\"development\"]}}");
		_chronicleRunning = true;
		final long askedBefore = _chapterAskedAt;
		_chapterAskedAt = System.currentTimeMillis();
		final boolean ok = llm.requestJson(logBot, "CHRONICLE chapter (" + chosen.size() + " events)", system, user.toString(), schema, 0.85, 900, json ->
		{
			try
			{
				if (json == null)
				{
					LOGGER.info("AiLife: chronicle chapter response unavailable.");
					return;
				}
				String title = AiLlm.cleanup(AiData.getString(json, "title", ""));
				final String text = AiLlm.cleanup(AiData.getString(json, "text", ""));
				if ((text == null) || (text.length() < 80))
				{
					LOGGER.info("AiLife: chronicle chapter response missing or short (" + (text == null ? 0 : text.length()) + " characters).");
					return;
				}
				// Core 20.11: a chapter without the names of its heroes is the loop again («имя, что зовёт...») - not saved, the events wait.
				final String lower = text.toLowerCase(Locale.ROOT);
				if (heroes.stream().noneMatch(h -> lower.contains(h.toLowerCase(Locale.ROOT))) || ((last != null) && AiChronicle.cut(last.text(), 80).equals(AiChronicle.cut(text, 80))))
				{
					LOGGER.info("AiLife: chronicle chapter rejected - no hero of its events named or the last chapter copied: " + AiChronicle.cut(text, 160));
					if (AiDebugLog.on(logBot))
					{
						AiDebugLog.log(logBot, "STORY", "CHRONICLE chapter rejected (no hero named / a copy): " + text);
					}
					final AiChronicle.Chapter fallback = chapterRejected(chosen);
					if (fallback != null)
					{
						LOGGER.info("AiLife: chronicle fallback chapter " + fallback.number() + " after " + CHAPTER_REJECTS + " rejected chapters in a row.");
						if (AiDebugLog.on(logBot))
						{
							AiDebugLog.log(logBot, "STORY", "CHRONICLE fallback chapter " + fallback.number() + " after " + CHAPTER_REJECTS + " rejected chapters in a row");
						}
					}
					return;
				}
				chapterAccepted();
				if ((title == null) || title.isBlank() || recent.stream().anyMatch(c -> titleBase(c.title()).equals(titleBase(AiData.getString(json, "title", "")))))
				{
					title = AiChronicle.sagaTitle() + ", глава " + ((last == null ? 0 : last.number()) + 1);
				}
				final List<String> names = new ArrayList<>();
				for (Object h : AiData.getList(json, "heroes"))
				{
					final String name = AiData.getString(h, "name", "");
					final String line = AiLlm.cleanup(AiData.getString(h, "line", ""));
					final AiBot b = AiBotManager.getInstance().getBot(name);
					if (heroes.stream().anyMatch(x -> x.equalsIgnoreCase(name)))
					{
						names.add(name);
						if ((b != null) && (line != null) && !line.isBlank())
						{
							b.getPersona().addChapter(line);
						}
					}
				}
				final Map<String, String> threads = new LinkedHashMap<>();
				for (Object t : AiData.getList(json, "threads"))
				{
					threads.put(AiData.getString(t, "id", ""), AiLlm.cleanup(AiData.getString(t, "development", "")));
				}
				final AiChronicle.Chapter c = AiChronicle.addChapter(title, text, names.isEmpty() ? heroes : names, chosen, threads);
				for (String h : c.heroes())
				{
					if (AiDebugLog.on(h))
					{
						AiDebugLog.log(h, "STORY", "CHRONICLE chapter " + c.number() + " «" + c.title() + "»: " + c.text() + " | threads " + threads.keySet());
					}
				}
			}
			finally
			{
				_chronicleRunning = false;
			}
		});
		if (!ok)
		{
			// ADR-0054: a request the model did not take (the chat lane was busy) is not an attempt - the chapter does not wait
			// ChronicleMinutes for it; the pause is for chapters that ran and failed.
			_chronicleRunning = false;
			_chapterAskedAt = askedBefore;
		}
		return ok;
	}

	/** Core 20.11: a title without its numbering and punctuation («Имя, что зовёт: XII» -> «имя что зовёт»), to catch a repeated one. */
	private static String titleBase(String title)
	{
		if (title == null)
		{
			return "";
		}
		String t = title.toLowerCase(Locale.ROOT).replaceAll("[\\s:.,;!?«»\"'—–-]+[ivxlc0-9]+\\s*$", "");
		t = t.replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
		return t;
	}

	// ---------------------------------------------------------------- 4. legend

	/** The longest answer of a legend request, in tokens (800 characters of the schema). */
	static final int LEGEND_ANSWER_TOKENS = 450;
	/**
	 * ADR-0075 (run 16.12): characters of the old legend and the chapters in one legend request. The chat model has 8192 tokens for its two
	 * slots, a fair half is 4096. Measured on the run: 2.9 characters a token; counted with 2.0 (Russian prose without names and places in
	 * Latin): system 1409 + the frame of the request about 300 + 5000 = 6700 characters = 3350 tokens, with the answer 3800.
	 */
	static final int LEGEND_MAX_CHARS = 5000;

	/** ADR-0075 (run 16.12): the characters left for the chapters beside the old legend (at most half of the request is the legend's). */
	static int legendRoom(int legendChars)
	{
		return LEGEND_MAX_CHARS - Math.min(legendChars, LEGEND_MAX_CHARS / 2);
	}

	/** ADR-0075 (run 16.12): the request of a legend; the old legend is part of what is pressed, so a legend made of many portions keeps it. */
	static String legendPrompt(String who, String legend, List<String> chapters)
	{
		final String past = AiChronicle.cut(legend, LEGEND_MAX_CHARS / 2);
		return "Сожми в одну легенду (3-4 предложения, в голосе барда, без потери важных имён, клятв и врагов) прежнюю легенду и новые события героя " + who + ".\nПрежняя легенда: " + (past.isEmpty() ? "нет" : past) + "\nСобытия: " + AiChronicle.cut(String.join(" ", chapters), legendRoom(past.length())) + "\nОтветь JSON: legend.";
	}

	/** @return {@code false} if the model did not take the request (busy) - the bot keeps its turn */
	private static boolean legend(AiLlm llm, AiBot bot)
	{
		final AiPersona p = bot.getPersona();
		final String past = p.legend();
		final List<String> old = p.oldChapters(legendRoom(past.length()));
		final String system = bard();
		final String user = legendPrompt(p.getName() + " (" + p.raceWord() + ")", past, old);
		return llm.requestJson(p.getName(), "LEGEND", system, user, schema("legend:{\"type\":\"string\",\"maxLength\":800}"), 0.6, LEGEND_ANSWER_TOKENS, json ->
		{
			final String legend = AiLlm.cleanup(AiData.getString(json, "legend", ""));
			if ((legend == null) || (legend.length() <= 40))
			{
				p.legendFailed(); // ADR-0075 (run 16.12): the next try in LEGEND_RETRY_MS, the queue goes on without it.
				if (AiDebugLog.on(p.getName()))
				{
					AiDebugLog.log(p.getName(), "STORY", "LEGEND failed (" + old.size() + " chapters, " + user.length() + " chars) - the next try in " + (AiPersona.LEGEND_RETRY_MS / 60_000) + " min");
				}
				return;
			}
			if (p.setLegend(legend, old) && AiDebugLog.on(p.getName()))
			{
				AiDebugLog.log(p.getName(), "STORY", "LEGEND (" + old.size() + " chapters pressed): " + legend);
			}
		});
	}

	/**
	 * Core 06.11: one decision per tick - a quest rescue analysis (AiRescue) first, else the most overdue career strategy. Core 08.12: between
	 * them - the kit of a new grade (AiOutfitAsk, once a grade).
	 */
	private static void decide(AiLlm llm, List<AiBot> bots)
	{
		for (AiBot b : bots)
		{
			if (b.getRescue().analysisDue() && b.getRescue().analyse(llm))
			{
				return;
			}
		}
		if (AiOutfitAsk.ask(llm, bots))
		{
			return; // Core 08.12: the kit of a new grade, before the bot buys its first part.
		}
		AiBot best = null;
		long bestAge = -1;
		for (AiBot b : bots)
		{
			if (b.getCareer().strategyDue(_strategyMs))
			{
				final long age = b.getCareer().strategyAge();
				if (age > bestAge)
				{
					bestAge = age;
					best = b;
				}
			}
		}
		if (best != null)
		{
			strategy(llm, best);
		}
	}

	// ---------------------------------------------------------------- 5. strategy

	private static void strategy(AiLlm llm, AiBot bot)
	{
		final Player player = bot.getPlayer();
		final AiPersona p = bot.getPersona();
		final AiCareer career = bot.getCareer();
		career.strategyStarted();
		final String system = AiLlm.world() + AiLlm.persona(bot, null) + "\nСейчас ты наедине с собой обдумываешь свой путь: куда идти дальше и зачем. Решай как этот персонаж — по характеру, по своей истории и по здравому смыслу, глядя на цифры.";
		final StringBuilder user = new StringBuilder();
		user.append("Состояние: ").append(AiChronicle.cut(bot.stateForPrompt(), 1100)).append('\n');
		final String guide = AiLore.guide(AiSocial.classChain(player), player.getLevel(), "");
		if ((guide != null) && !guide.isBlank())
		{
			user.append("Наставление твоей школы (гайд класса): ").append(AiChronicle.cut(guide, 650)).append('\n');
		}
		user.append("Твои цели:\n").append(career.goalsText(player)).append('\n');
		final String people = p.peopleText(5);
		if (!people.isEmpty())
		{
			user.append("Люди в твоей жизни: ").append(people).append('\n');
		}
		user.append("Выбор (по каждой оси одно значение):\n").append(career.optionsText(player)).append('\n');
		user.append("Ответь JSON: route, risk, money, profession, stance и why — 1-2 фразы от первого лица, в своём характере и манере, зачем ты так решил (о цели, а не о цифрах); mood — твоё настроение одним-двумя словами.");
		final boolean ok = llm.requestDecision(p.getName(), "STRATEGY", system, user.toString(), career.strategySchema(), 0.7, 320, json ->
		{
			if (json != null)
			{
				career.applyStrategy(json);
			}
		});
		if (ok && AiDebugLog.on(p.getName()))
		{
			AiDebugLog.log(p.getName(), "CAREER", "strategy asked (Lv " + player.getLevel() + ", deaths/h " + career.deathsLastHour() + ", now " + career.route() + "/" + career.risk() + "/" + career.money() + "/" + career.professionMethod() + "/" + career.stance() + ")");
		}
	}
}
