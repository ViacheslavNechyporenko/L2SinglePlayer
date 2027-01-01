/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * R4-fix2b: the bot's own analysis of its failures (deaths and escapes) and what it changes because of them.
 * Decisions only: no core calls (the facts come from AiHunt, the fixes go through AiHunt / AiQuest / AiGoals / AiPersona).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * "Why did I die?" - like a player, and like a developer reading a bug report (user, 30.10): the cause is found first, the cause is
 * fixed, and only when the bot still fails at the same place it goes to weaker monsters for a while (to level up, to earn money for
 * shots and gear); a place that keeps killing it after that is given up (a quest - dropped, and the bot asks players for help).
 * <ol>
 * <li><b>Facts</b> ({@link Report}, from AiHunt at the death or escape): potions and shots left, how many monsters were on the
 * bot, the killer's level against the bot's, missing weapon / body armor, a weapon below the level's grade, death penalty, adena.</li>
 * <li><b>Causes</b> ({@link #causes}): NO_POTIONS, NO_SHOTS, PACK (2+ monsters), TOO_STRONG (killer 2+ levels above), GEAR,
 * UNLUCKY (nothing found).</li>
 * <li><b>Ladder</b> per place (zone id, quest places included) within {@value #PLACE_WINDOW_MS} ms:
 * 1st failure - fix the causes and try again; 2nd - fix + weaker monsters for {@value #RETREAT_MS} ms (zone 2 levels lower,
 * monsters not above the bot), the quest waits ({@link AiQuest#pause}), and the background model analyses the reports of THIS bot
 * (only a bot that struggles) - its fix and its lesson in words are applied too; 3rd - the place is given up
 * ({@link AiHunt#avoidPlace}: a hunting zone for {@value #GIVE_UP_MS} ms, a quest is dropped with a "need help").</li>
 * </ol>
 * User 25.12: a death on the road has no place id - its step of the ladder is the number of deaths in that cell of the bot's own memory
 * ({@link AiDeathMemory}): from the 2nd - weaker monsters and the analysis, nothing to give up.<br>
 * Fixes: NO_POTIONS / NO_SHOTS - a town trip becomes urgent ({@link AiHunt#markSupplyDeath}, user: only after dying without them);
 * PACK - one monster at a time ({@link AiHunt#pullOne}); TOO_STRONG - monsters not above the bot ({@link AiHunt#levelCap});
 * GEAR - a gear trip is urgent, without money - weaker monsters to earn it.
 */
final class AiCoach
{
	private static final java.util.logging.Logger LOGGER = java.util.logging.Logger.getLogger(AiCoach.class.getName());
	/** Failures at one place closer together than this climb the ladder. */
	private static final long PLACE_WINDOW_MS = 40 * 60_000;
	private static final long FIX_MS = 30 * 60_000;
	private static final long RETREAT_MS = 25 * 60_000;
	private static final long GIVE_UP_MS = 60 * 60_000;
	/** Core 07.11c: a quest whose place has monsters far above the bot waits at most this long for the bot to outgrow them. */
	private static final long OUTGROW_MS = 3 * 60 * 60_000L;
	/** Levels the killer was above the bot that make it "too strong". */
	private static final int TOO_STRONG_LEVELS = 2;
	/** Adena below which "no gear" means "earn first" (no money for even a no-grade set). */
	private static final int BROKE_ADENA = 5_000;
	/**
	 * Core 16.11 (16.11 run: Forgotten Truth, Lv 10-15 - 29 of the 75 deaths of 100 bots by Venomous Spider 18 / Prowler 17 at its
	 * hunting place; every bot learnt it by its own death): the quest's hunting place where this many different bots died from a monster
	 * at least {@value #DEADLY_LEVELS} levels above them within {@value #DEADLY_WINDOW_MS} ms is closed for every bot below
	 * "the strongest killer - {@value #TOO_STRONG_LEVELS}" for {@value #DEADLY_MS} ms (AiQuest: not chosen, a bot at that step waits).
	 */
	private static final int DEADLY_BOTS = 3;
	private static final int DEADLY_LEVELS = 3;
	private static final long DEADLY_WINDOW_MS = 2 * 60 * 60_000L;
	private static final long DEADLY_MS = 6 * 60 * 60_000L;
	private static final Map<Integer, Deadly> DEADLY = new ConcurrentHashMap<>();
	/**
	 * Owner quiz 14.12 (the 14.12 run lost 564 model analyses to a busy chat model): a refused analysis is not lost - it waits up to
	 * {@value #ANALYSIS_WAIT_MS} ms, at most one per bot, and is asked again from {@link #tick} not more often than once per this many ms.
	 */
	static final long ANALYSIS_RETRY_MS = 15_000;
	/**
	 * Owner quiz 14.12: a waiting model analysis "waits up to 10 minutes, at most one per bot"; counted from its last posting (a new
	 * failure replaces the waiting report), then it is dropped - the code's fixes stand.
	 */
	static final long ANALYSIS_WAIT_MS = 10 * 60_000;

	/** Owner quiz 14.12: what {@link #tick} does with the waiting analysis now ({@link #waitStep}). */
	enum WaitStep
	{
		/** Nothing waits. */
		NONE,
		/** It waits; too early to ask again. */
		WAIT,
		/** Ask the model again. */
		RETRY,
		/** Waited too long - dropped. */
		DROP
	}

	/** Core 16.11: the deaths at one quest's hunting place (bot -> when, the strongest killer, closed until). */
	private static final class Deadly
	{
		final Map<String, Long> bots = new ConcurrentHashMap<>();
		volatile int killerLevel;
		volatile String killer = "";
		volatile long until;
	}

	/** What happened (filled by AiHunt from the live character at the moment of the death / escape). */
	record Report(long at, boolean escaped, String place, int placeId, boolean quest, int level, String killer, int killerLevel, int attackers, int potions, int shots, boolean noWeapon, boolean noChest, boolean weaponLow, int deathPenalty, int adena, int maxHp)
	{
		String text()
		{
			return (escaped ? "сбежал" : "погиб") + " (" + place + "), уровень " + level + ", убийца " + killer + (killerLevel > 0 ? " " + killerLevel + " ур." : "") + ", мобов на мне " + attackers + ", банок HP " + potions + ", зарядов " + shots + (noWeapon ? ", без оружия" : "") + (noChest ? ", без брони на тело" : "") + (weaponLow ? ", оружие ниже грейда по уровню" : "") + (deathPenalty > 0 ? ", штраф смерти " + deathPenalty : "") + ", адены " + adena;
		}
	}

	enum Cause
	{
		NO_POTIONS("кончились банки HP"),
		NO_SHOTS("кончились заряды"),
		PACK("на мне было несколько мобов сразу"),
		TOO_STRONG("моб был заметно сильнее меня"),
		GEAR("плохой шмот"),
		UNLUCKY("явной причины нет - не повезло");

		final String words;

		Cause(String words)
		{
			this.words = words;
		}
	}

	/** Fixes the background model may choose (also what the code applies for each cause). */
	private static final String[] FIXES =
	{
		"buy_potions",
		"buy_shots",
		"pull_one",
		"weaker_mobs",
		"farm_gear",
		"ask_party",
		"nothing"
	};

	private final AiBot _bot;
	private final ArrayDeque<Report> _reports = new ArrayDeque<>();
	private int _placeId = Integer.MIN_VALUE;
	private int _stage;
	private long _stageAt;
	/** Owner quiz 14.12: the waiting model analysis (null = none); the three fields change together under this object's monitor. */
	private Report _pending;
	/** When the waiting analysis was last posted, 0 = none waits (volatile: {@link #tick} reads it without the monitor first). */
	private volatile long _pendingSince;
	/** When the model was last asked for the waiting analysis. */
	private long _pendingTryAt;

	AiCoach(AiBot bot)
	{
		_bot = bot;
	}

	private void dbg(String message)
	{
		AiDebugLog.log(_bot.getName(), "COACH", message);
	}

	/** The last reports in words (the chat state can tell what went wrong). */
	synchronized List<String> recent(int n)
	{
		final List<String> out = new ArrayList<>();
		final long now = System.currentTimeMillis();
		for (Report r : _reports)
		{
			if ((now - r.at()) < PLACE_WINDOW_MS)
			{
				out.add(r.text());
			}
		}
		return out.size() > n ? out.subList(out.size() - n, out.size()) : out;
	}

	static Set<Cause> causes(Report r)
	{
		final Set<Cause> causes = EnumSet.noneOf(Cause.class);
		if (r.potions() == 0)
		{
			causes.add(Cause.NO_POTIONS);
		}
		if (r.shots() == 0)
		{
			causes.add(Cause.NO_SHOTS);
		}
		if (r.attackers() >= 2)
		{
			causes.add(Cause.PACK);
		}
		if ((r.killerLevel() - r.level()) >= TOO_STRONG_LEVELS)
		{
			causes.add(Cause.TOO_STRONG);
		}
		if (r.noWeapon() || r.noChest() || r.weaponLow())
		{
			causes.add(Cause.GEAR);
		}
		if (causes.isEmpty())
		{
			causes.add(Cause.UNLUCKY);
		}
		return causes;
	}

	/** Owner quiz 21.12: what a bot alone takes into a Seven Signs dungeon at least - shots of its weapon, HP potions. */
	static final int DUNGEON_SHOTS = 300;
	static final int DUNGEON_POTIONS = 20;

	/**
	 * Owner quiz 21.12 (8 of 8 failed outings of the run: alone, a weapon without a grade, no shots): may this bot go into a dungeon alone?
	 * The weapon is of the grade of the level up to C (B and above come from crafting only - they would close the dungeons for good).
	 */
	static boolean dungeonReady(int level, int weaponGrade, int shots, int potions)
	{
		return (weaponGrade >= Math.min(2, AiBrain.gradeForLevel(level))) && (shots >= DUNGEON_SHOTS) && (potions >= DUNGEON_POTIONS);
	}

	/**
	 * ADR-1005 (owner's quiz 28.12: "alone - only strong melee classes in the set of the grade ... a destroyer in D grade at
	 * 40-49 with a good two-hander, a dwarf of 40 in the full Brigandine"): for a strong class the grade asked is the grade of
	 * this many levels below its own - D lasts to 49, C is asked from 50.
	 */
	static final int STRONG_GRADE_LAG = 10;

	static boolean dungeonReady(AiBot bot, Player me)
	{
		final long now = System.currentTimeMillis();
		final AiSignsTactic.Solo kind = AiSignsTactic.soloKind(AiData.roleOfClass(me.getPlayerClass().getId()));
		final int level = kind == AiSignsTactic.Solo.STRONG ? Math.max(1, me.getLevel() - STRONG_GRADE_LAG) : me.getLevel();
		final int need = Math.min(2, AiBrain.gradeForLevel(level));
		final int grade = AiSocial.weaponGrade(me);
		final int armor = AiSocial.armorGrade(me);
		final int shots = (int) (me.getInventory().getInventoryItemCount(AiBrain.shotFor(AiSocial.profile(me), grade), -1) + (AiSocial.profile(me).mage() ? me.getInventory().getInventoryItemCount(AiBrain.plainSpiritshotFor(grade), -1) : 0)); // ADR-1011: a thrifty mystic's plain ones.
		final int potions = (int) (me.getInventory().getInventoryItemCount(1060, -1) + me.getInventory().getInventoryItemCount(1061, -1) + me.getInventory().getInventoryItemCount(1539, -1));
		final boolean geared = dungeonReady(level, grade, shots, potions);
		final boolean help = AiSignsTactic.help(bot.getName(), now);
		// ADR-1005: on top of the weapon, the shots and the potions - who may stand alone at all, and has it managed lately.
		final boolean ready = geared && AiSignsTactic.solo(kind, grade, armor, need, help, (me.getObjectId() * 31) + (int) (now / 3_600_000L));
		if (!ready && AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "SIGNS", !geared ? "OUTING not alone yet: weapon grade " + grade + " at Lv " + me.getLevel() + ", shots " + shots + " of " + DUNGEON_SHOTS + ", HP potions " + potions + " of " + DUNGEON_POTIONS : "OUTING not alone (" + kind + "): " + AiSignsTactic.soloWhy(kind, grade, armor, need, help));
		}
		return ready;
	}

	/** A death or an escape (AiHunt). */
	void onFailure(Report r)
	{
		final long now = System.currentTimeMillis();
		final Set<Cause> causes = causes(r);
		final int stage;
		synchronized (this)
		{
			_reports.addLast(r);
			while (_reports.size() > 8)
			{
				_reports.pollFirst();
			}
			if ((r.placeId() == Integer.MIN_VALUE) || (r.placeId() != _placeId) || ((now - _stageAt) > PLACE_WINDOW_MS))
			{
				_placeId = r.placeId();
				_stage = 0;
			}
			// User 25.12 (the run of 25.12: every death on the road was "failure #1"): on the road the deaths of this place count (AiDeathMemory).
			stage = r.placeId() == Integer.MIN_VALUE ? (r.escaped() ? 1 : _bot.getDeaths().deathsHere()) : ++_stage;
			_stageAt = now;
		}
		if (!r.escaped())
		{
			_bot.getDeaths().cause(String.join("+", causes.stream().map(Cause::name).toList()));
		}
		noteDeadly(r, _bot.getName()); // Core 16.11: other bots learn from this death too.
		final StringBuilder did = new StringBuilder();
		fix(causes, r, did);
		// Core 07.11 (07.11 night: Elos died 3 times in 3 minutes at the Crokian Lads, 2 100 adena of teleport each time; 2 976 deaths in
		// 10 h): a hunting place where the bot died twice is given up at the 2nd death; a quest place keeps the 3rd chance.
		final int giveUpAt = r.quest() ? 3 : 2;
		if (r.quest() && AiQuestMates.onFailure(_bot, r.escaped()))
		{
			did.append("; квест на профессию не откладываю"); // ADR-0122 (user 25.12): 3-4 deaths alone, then it calls for companions - no pause, no giving up.
		}
		else if (r.placeId() == Integer.MIN_VALUE)
		{
			if (stage >= 2)
			{
				// User 25.12: dying again at one place of the road - weaker monsters for a while; there is no hunting place to give up.
				retreat(r, causes, did);
				if ((stage % 2) == 0)
				{
					analyse(r); // Not at every death: the model gets a new line of the memory each time.
				}
			}
		}
		else if ((stage == 2) && (giveUpAt > 2))
		{
			retreat(r, causes, did);
			analyse(r);
		}
		else if (stage >= giveUpAt)
		{
			retreat(r, causes, did);
			if (stage == 2)
			{
				analyse(r);
			}
			_bot.getHunt().avoidPlace(r.placeId(), now + GIVE_UP_MS, "погиб там " + stage + " раза, даже после того, как исправил " + causesText(causes) + " и подкачался");
			did.append(r.quest() ? "; бросаю квест и прошу помощи" : "; ухожу с этого места на час");
			synchronized (this)
			{
				_stage = 0;
			}
		}
		final String text = "разбор: " + r.text() + " -> причина: " + causesText(causes) + " -> " + did;
		if (AiDebugLog.on(_bot.getName()))
		{
			dbg("failure #" + stage + " at " + r.place() + ": " + r.text() + " | causes " + causes + " | " + did);
		}
		_bot.event("analysis", text);
	}

	/** Core 16.11: the quest of a quest hunting place (AiQuest: zone id -1000 - quest id), 0 for any other place. */
	static int questOf(int placeId)
	{
		return (placeId <= -1001) && (placeId > -100_000) ? -1000 - placeId : 0;
	}

	/** Core 16.11: a death at a quest's hunting place from a monster far above the bot - one more bot for {@link #DEADLY}. */
	static void noteDeadly(Report r, String bot)
	{
		final int questId = questOf(r.placeId());
		if (r.escaped() || !r.quest() || (questId <= 0) || ((r.killerLevel() - r.level()) < DEADLY_LEVELS))
		{
			return;
		}
		if (AiQuestMates.covers(questId))
		{
			return; // ADR-0122: a quest of the 2nd profession is never closed for others.
		}
		final long now = r.at();
		final Deadly d = DEADLY.computeIfAbsent(questId, k -> new Deadly());
		synchronized (d)
		{
			d.bots.values().removeIf(t -> (now - t) > DEADLY_WINDOW_MS);
			d.bots.put(bot, now);
			if (r.killerLevel() > d.killerLevel)
			{
				d.killerLevel = r.killerLevel();
				d.killer = r.killer();
			}
			if ((d.bots.size() >= DEADLY_BOTS) && (d.until < now))
			{
				d.until = now + DEADLY_MS;
				LOGGER.info("AiBot: quest " + questId + " - " + d.bots.size() + " bots " + d.bots.keySet() + " died at its hunting place from " + d.killer + " Lv " + d.killerLevel + ": closed for every bot below Lv " + (d.killerLevel - TOO_STRONG_LEVELS) + " for " + (DEADLY_MS / 3_600_000) + " h.");
			}
		}
	}

	/** Core 16.11: the level a bot needs for the quest's hunting place now (0 = open to all), see {@link #noteDeadly}. */
	static int deadlyLevel(int questId)
	{
		final Deadly d = DEADLY.get(questId);
		if ((d == null) || (d.until < System.currentTimeMillis()))
		{
			return 0;
		}
		return d.killerLevel - TOO_STRONG_LEVELS;
	}

	/** Core 16.11: until when the place is closed (0 = open). */
	static long deadlyUntil(int questId)
	{
		final Deadly d = DEADLY.get(questId);
		return (d == null) || (d.until < System.currentTimeMillis()) ? 0 : d.until;
	}

	/** Core 16.11: "Venomous Spider Lv 18" - the strongest killer at the closed place. */
	static String deadlyKiller(int questId)
	{
		final Deadly d = DEADLY.get(questId);
		return d == null ? "" : d.killer + " " + d.killerLevel + " ур.";
	}

	/** User 25.12: "PACK+TOO_STRONG" of the memory of deaths in words; an unknown name stays as it is. */
	static String words(String names)
	{
		final List<String> words = new ArrayList<>();
		for (String name : names.split("\\+"))
		{
			words.add(java.util.Arrays.stream(Cause.values()).filter(c -> c.name().equals(name)).map(c -> c.words).findFirst().orElse(name));
		}
		return String.join(", ", words);
	}

	private static String causesText(Set<Cause> causes)
	{
		final List<String> words = new ArrayList<>();
		for (Cause c : causes)
		{
			words.add(c.words);
		}
		return String.join(", ", words);
	}

	/** Stage 1+: fix what the facts show. */
	private void fix(Set<Cause> causes, Report r, StringBuilder did)
	{
		final long now = System.currentTimeMillis();
		final AiHunt hunt = _bot.getHunt();
		if (causes.contains(Cause.NO_POTIONS) || causes.contains(Cause.NO_SHOTS))
		{
			hunt.markSupplyDeath();
			_bot.getGoals().checkTripSoon();
			did.append(did.length() > 0 ? ", " : "").append("срочно в город за ").append(causes.contains(Cause.NO_POTIONS) ? "банками" : "зарядами");
		}
		if (causes.contains(Cause.PACK))
		{
			hunt.pullOne(now + FIX_MS);
			did.append(did.length() > 0 ? ", " : "").append("беру мобов по одному");
		}
		if (causes.contains(Cause.TOO_STRONG))
		{
			hunt.levelCap(now + FIX_MS);
			did.append(did.length() > 0 ? ", " : "").append("мобов не выше своего уровня");
		}
		if (causes.contains(Cause.GEAR))
		{
			hunt.markGearDeath();
			_bot.getGoals().checkTripSoon();
			if (r.adena() < BROKE_ADENA)
			{
				hunt.retreat(now + RETREAT_MS);
				did.append(did.length() > 0 ? ", " : "").append("денег на шмот нет - зарабатываю на мобах послабее");
			}
			else
			{
				did.append(did.length() > 0 ? ", " : "").append("иду за шмотом");
			}
		}
		if (did.length() == 0)
		{
			did.append("пробую ещё раз осторожнее");
		}
	}

	/**
	 * Stage 2+: weaker monsters for a while; a quest waits for the next level or {@value #RETREAT_MS} ms. Core 07.11c: killed at the quest
	 * place by a monster much stronger than the bot (not the quest's own one) - the quest waits until the bot is at most
	 * {@value #TOO_STRONG_LEVELS} levels below that monster, up to {@value #OUTGROW_MS} ms (07.11: Forgotten Truth at Lv 10-12 next
	 * to Venomous Spiders Lv 18 - 50 of 118 deaths of the run, the quest resumed after one level each time).
	 */
	private void retreat(Report r, Set<Cause> causes, StringBuilder did)
	{
		final long now = System.currentTimeMillis();
		final long until = now + RETREAT_MS;
		_bot.getHunt().retreat(until);
		final int outgrow = r.killerLevel() - TOO_STRONG_LEVELS;
		if (r.quest() && causes.contains(Cause.TOO_STRONG) && (outgrow > (r.level() + 1)))
		{
			_bot.getQuest().pause(now + OUTGROW_MS, outgrow);
			did.append("; подкачаюсь на мобах послабее, квест подождёт до ").append(outgrow).append(" ур. (там бьют ").append(r.killer()).append(" ").append(r.killerLevel()).append(" ур.)");
			return;
		}
		if (r.quest())
		{
			_bot.getQuest().pause(until, r.level() + 1);
		}
		did.append("; подкачаюсь и подзаработаю на мобах послабее ").append(RETREAT_MS / 60_000).append(" мин").append(r.quest() ? ", квест подождёт" : "");
	}

	/**
	 * Stage 2: the background model reads this bot's failures (only a bot that struggles) like a bug report and picks the cause and
	 * the fix; the fix is applied in addition to the code's, the lesson goes to the bot's memory (every chat prompt shows it).
	 * Owner quiz 14.12: refused by the model lane (the chat model busy, another job waiting, the per-minute limit, the quiet after a
	 * player's line) - the analysis waits for {@link #tick} (at most one per bot; a new failure replaces the waiting report).
	 */
	private void analyse(Report last)
	{
		final long now = System.currentTimeMillis();
		final boolean queued = ask(last);
		final boolean first;
		synchronized (this)
		{
			if (queued)
			{
				// The fresh analysis covers the waiting one: its report is among recent(5) too.
				first = false;
				clearPending();
			}
			else
			{
				first = _pending == null;
				_pending = last;
				_pendingTryAt = now;
				_pendingSince = now;
			}
		}
		if (first && AiDebugLog.on(_bot.getName()))
		{
			dbg("model analysis waits for a free chat model (up to " + (ANALYSIS_WAIT_MS / 60_000) + " min) - the code's fixes stand");
		}
	}

	/** Owner quiz 14.12: the bot's tick - asks the model again for the waiting analysis or drops it after {@value #ANALYSIS_WAIT_MS} ms. */
	void tick()
	{
		if (_pendingSince == 0)
		{
			return;
		}
		final long now = System.currentTimeMillis();
		final WaitStep step;
		final Report report;
		synchronized (this)
		{
			step = waitStep(_pendingSince, _pendingTryAt, now);
			report = _pending;
			if (step == WaitStep.RETRY)
			{
				_pendingTryAt = now; // Claimed: no second posting of the same report from a parallel call.
			}
			else if (step == WaitStep.DROP)
			{
				clearPending();
			}
		}
		if (step == WaitStep.DROP)
		{
			if (AiDebugLog.on(_bot.getName()))
			{
				dbg("model analysis dropped after " + (ANALYSIS_WAIT_MS / 60_000) + " min of waiting - the code's fixes stand");
			}
			return;
		}
		if ((step != WaitStep.RETRY) || (report == null) || !ask(report))
		{
			return; // A refused retry writes no line (it would be noise every 15 s).
		}
		synchronized (this)
		{
			if (_pending == report)
			{
				clearPending(); // A failure that came meanwhile replaced the report - that one keeps waiting.
			}
		}
	}

	/**
	 * Owner quiz 14.12: the step of the waiting analysis on the given clock (pure: no system time, no core).
	 * @param pendingSince when the waiting analysis was last posted, 0 = none waits
	 * @param lastTryAt when the model was last asked for it
	 * @param now the clock
	 * @return {@link WaitStep#NONE} - nothing waits; {@link WaitStep#DROP} - {@value #ANALYSIS_WAIT_MS} ms or more since the posting;
	 *         {@link WaitStep#RETRY} - {@value #ANALYSIS_RETRY_MS} ms or more since the last try; else {@link WaitStep#WAIT}
	 */
	static WaitStep waitStep(long pendingSince, long lastTryAt, long now)
	{
		if (pendingSince == 0)
		{
			return WaitStep.NONE;
		}
		if ((now - pendingSince) >= ANALYSIS_WAIT_MS)
		{
			return WaitStep.DROP;
		}
		if ((now - lastTryAt) >= ANALYSIS_RETRY_MS)
		{
			return WaitStep.RETRY;
		}
		return WaitStep.WAIT;
	}

	/** Owner quiz 14.12: nothing waits any more (under this object's monitor). */
	private void clearPending()
	{
		_pending = null;
		_pendingTryAt = 0;
		_pendingSince = 0;
	}

	/**
	 * Asks the model to analyse the failures (fresh {@link #recent} reports, the given one for the level and HP).
	 * @return {@code false} if the model lane refused the request
	 */
	private boolean ask(Report last)
	{
		final AiLlm llm = AiBotManager.getInstance().llm();
		final List<String> reports = recent(5);
		final String system = "Ты разбираешь неудачи персонажа Lineage 2 Interlude, как разработчик разбирает баг-репорт: по фактам найди главную причину смертей и одно исправление. "
			+ "Факты — правда из игры. Причины: банки HP кончились, заряды кончились, несколько мобов сразу, моб сильнее на 2+ уровня, плохой шмот (нет оружия/брони, оружие ниже грейда), невезение. "
			+ "Исправления (fix): buy_potions (купить банки), buy_shots (купить заряды), pull_one (брать мобов по одному), weaker_mobs (качаться на мобах послабее), farm_gear (заработать и купить шмот), ask_party (просить пати), nothing. "
			+ "Поле lesson — урок себе на будущее одной короткой фразой от первого лица, по-русски.";
		final String user = "Персонаж " + _bot.getName() + ", " + last.level() + " ур., HP " + last.maxHp() + ".\nНеудачи (старые сверху):\n- " + String.join("\n- ", reports) + "\n" + _bot.getDeaths().facts() + "\nКод уже сделал: исправил очевидное и отправил качаться на мобах послабее. Что главное?";
		// ADR-0091 (owner quizzes 21.12): the cloud tutor only for what the code does not see or its fixes did not cure; else the local model.
		if (AiTutor.death(_bot, user, last.placeId(), !causes(last).contains(Cause.UNLUCKY)))
		{
			return true;
		}
		final String schema = "{\"type\":\"object\",\"properties\":{\"cause\":{\"type\":\"string\",\"maxLength\":120},\"fix\":{\"type\":\"string\",\"enum\":[\"" + String.join("\",\"", FIXES) + "\"]},\"lesson\":{\"type\":\"string\",\"maxLength\":140}},\"required\":[\"cause\",\"fix\",\"lesson\"]}";
		return llm.requestJson(_bot.getName(), "DEATH ANALYSIS", system, user, schema, 0.3, 160, json ->
		{
			if (json == null)
			{
				return;
			}
			final String cause = AiData.getString(json, "cause", "");
			final String fix = AiData.getString(json, "fix", "nothing");
			final String lesson = AiLlm.cleanup(AiData.getString(json, "lesson", ""));
			applyModelFix(fix, last);
			if ((lesson != null) && !lesson.isBlank())
			{
				_bot.getPersona().addLesson("опыт", lesson);
			}
			if (AiDebugLog.on(_bot.getName()))
			{
				dbg("MODEL ANALYSIS: cause \"" + cause + "\", fix " + fix + ", lesson \"" + lesson + "\"");
			}
			_bot.event("analysis", "подумал над смертями: " + cause + (lesson == null || lesson.isBlank() ? "" : " - " + lesson));
		});
	}

	private void applyModelFix(String fix, Report r)
	{
		final long now = System.currentTimeMillis();
		final AiHunt hunt = _bot.getHunt();
		switch (fix)
		{
			case "buy_potions", "buy_shots" ->
			{
				hunt.markSupplyDeath();
				_bot.getGoals().checkTripSoon();
			}
			case "pull_one" -> hunt.pullOne(now + FIX_MS);
			case "weaker_mobs" -> hunt.levelCap(now + FIX_MS);
			case "farm_gear" ->
			{
				hunt.markGearDeath();
				hunt.retreat(now + RETREAT_MS);
			}
			case "ask_party" -> _bot.getQuest().noteHelp("нужна пати: погибаю у " + r.place() + " (" + r.killer() + ")");
			default ->
			{
				// nothing
			}
		}
	}
}
