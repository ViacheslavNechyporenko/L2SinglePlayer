/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11b (user 19.11 quiz "Seven Signs"): the bots live the Seven Signs - every bot of level 20+ registers with a priest (the side by
 * its character, leaning to the side that lost the last time; no fee, no castle rule for the bots), gives a part of its seal stones to its
 * side (by character, at least half stays its own), the winners take their Ancient Adena; about one town visit of three a bot of its own
 * goes to a necropolis / catacomb of its level through the guide next to the priests (by the rules of the week) and comes out with a Scroll
 * of Escape, else /unstuck, in a quiet moment. The Ancient Adena is spent by AiSignsTrade (Mammon in Giran, the priests' goods, the Market).
 * GM: the "next period" button (Alt+B -> Siege) through the core hook H9.
 * Body file (CLAUDE.md 2.3): core calls allowed - SevenSigns, NPC dialogs, inventory.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.mechanics.sevensigns.SevenSigns;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * A town job: one or more NPCs in a row - walk to it, talk to it (the window opens like a player's), act (the priest's own button or the
 * same core call its button makes); a road (an errand to a far town's gatekeeper) can come first. One job at a time, at most every
 * {@value #JOB_GAP_MS} ms, only in a town with priests, out of a fight, when the bot has nothing else to do in town (AiGoals, before
 * the hunt). The dungeon outing ends in {@link #outingTick}.
 */
final class AiSigns
{
	private static final Logger LOGGER = Logger.getLogger(AiSigns.class.getName());

	static final int MIN_LEVEL = 20;
	static final int[] STONES =
	{
		SevenSigns.SEAL_STONE_BLUE_ID,
		SevenSigns.SEAL_STONE_GREEN_ID,
		SevenSigns.SEAL_STONE_RED_ID
	};
	static final int[] STONE_VALUE =
	{
		SevenSigns.SEAL_STONE_BLUE_VALUE,
		SevenSigns.SEAL_STONE_GREEN_VALUE,
		SevenSigns.SEAL_STONE_RED_VALUE
	};
	static final Set<Integer> DAWN_PRIESTS = Set.of(31078, 31079, 31080, 31081, 31082, 31083, 31084, 31168, 31692, 31694, 31997);
	static final Set<Integer> DUSK_PRIESTS = Set.of(31085, 31086, 31087, 31088, 31089, 31090, 31091, 31169, 31693, 31695, 31998);
	/** A priest / guide this close counts as "in this town". */
	static final int TOWN_RANGE = 4000;
	private static final long JOB_GAP_MS = 15 * 60_000L;
	private static final long JOB_TIMEOUT_MS = 5 * 60_000L;
	private static final long ROAD_TIMEOUT_MS = 15 * 60_000L;
	/** User 19.11: "one of their spots" - one roll a town visit, 1 in 3, at most every this long. */
	private static final long OUTING_GAP_MS = 40 * 60_000L;
	private static final long OUTING_MIN_MS = 40 * 60_000L;
	private static final long OUTING_MAX_MS = 80 * 60_000L;
	/** Farther than this from the dungeon's entrance spot - the bot is out (SoE for supplies, a death, the change of the period). */
	private static final int OUT_OF_DUNGEON = 15_000;
	/** Stones worth less (points) are not carried to the priest. */
	private static final int MIN_CONTRIBUTION = 30;
	private static final int TALK_DISTANCE = 180;
	/** Milliseconds a clicked NPC's window is waited for (the same as AiErrand.TALK_WAIT_MS; a bot tick is ~3 s). */
	static final long WINDOW_WAIT_MS = 6000L;
	/** Clicks (count) on one NPC before the stop gives up: the first one may be lost (a fight broke the job, the bot was casting). */
	static final int WINDOW_CLICKS = 2;

	/**
	 * One NPC of a job: which, what to do there (the result sentence, {@code null} = nothing done). {@code window}: the act presses a
	 * button of the NPC's window, so the window must have come (scripts answer a click async, a moment later) before acting.
	 */
	record Stop(String npcName, Predicate<Npc> npc, BiFunction<Player, Npc, String> act, boolean window)
	{
		/** A stop that acts by a direct call - no window needed. */
		Stop(String npcName, Predicate<Npc> npc, BiFunction<Player, Npc, String> act)
		{
			this(npcName, npc, act, false);
		}
	}

	/** What a window stop does on this tick. */
	enum WindowStep
	{
		/** Click the NPC (first time, or once more after the wait ran out). */
		CLICK,
		/** Clicked, the window has not come yet - wait for the next tick. */
		WAIT,
		/** The window of this NPC came after the click - act. */
		ACT,
		/** Clicked {@value #WINDOW_CLICKS} times, no window - give the stop up. */
		FAIL
	}

	/**
	 * The window stop's decision, pure (no core, no clock): {@code clickedAt} 0 = not clicked yet (a window from before our click is not
	 * trusted), {@code windowHere} = the window of this NPC came at or after {@code clickedAt}.
	 */
	static WindowStep windowStep(long now, long clickedAt, int clicks, boolean windowHere)
	{
		if (clickedAt == 0)
		{
			return WindowStep.CLICK;
		}
		if (windowHere)
		{
			return WindowStep.ACT;
		}
		if ((now - clickedAt) <= WINDOW_WAIT_MS)
		{
			return WindowStep.WAIT;
		}
		return clicks < WINDOW_CLICKS ? WindowStep.CLICK : WindowStep.FAIL;
	}

	static final class Job
	{
		final String what;
		final Deque<Stop> stops = new ArrayDeque<>();
		/** A far town first: the gatekeeper / NPC name for an AiErrand GO_TO (Giran - "Clarissa"). */
		String road;
		AiErrand errand;
		long started = System.currentTimeMillis();
		long stopStarted = System.currentTimeMillis();
		/** When the current window stop's NPC was clicked last (0 = not clicked yet). */
		long clickedAt;
		/** Clicks on the current window stop's NPC. */
		int clicks;
		final List<String> done = new ArrayList<>();

		Job(String what)
		{
			this.what = what;
		}

		/** The current stop is over: the next one starts its clock, its clicks from zero. */
		private void nextStop(long now)
		{
			stops.poll();
			stopStarted = now;
			clickedAt = 0;
			clicks = 0;
		}
	}

	static final class State
	{
		volatile Job job;
		long nextJob;
		long nextOuting;
		int contribCycle = -1;
		long contribAt;
		AiSignsRules.Dungeon outing;
		long outingEndLogged;
	}

	private static final Map<String, State> STATES = new ConcurrentHashMap<>();

	private AiSigns()
	{
	}

	static State state(AiBot bot)
	{
		return STATES.computeIfAbsent(bot.getName().toLowerCase(), k -> new State());
	}

	private static boolean dbg(AiBot bot)
	{
		return AiDebugLog.on(bot.getName());
	}

	private static void dbg(AiBot bot, String message)
	{
		AiDebugLog.log(bot.getName(), "SIGNS", message);
	}

	// ---------------------------------------------------------------- the side, the seal, the stones (by character)

	/** The side that won the last cycle (the core keeps it; read for the "the loser gets more" lean), CABAL_NULL if none. */
	static int previousWinner()
	{
		final SevenSigns ss = SevenSigns.getInstance();
		if (ss.isSealValidationPeriod())
		{
			return ss.getCabalHighestScore();
		}
		try
		{
			final java.lang.reflect.Field f = SevenSigns.class.getDeclaredField("_previousWinner");
			f.setAccessible(true);
			return f.getInt(ss);
		}
		catch (Exception e)
		{
			return SevenSigns.CABAL_NULL;
		}
	}

	/**
	 * User 19.11 ("by character + the loser gets more"): Dawn - the order, the rich (greed, honor); Dusk - the rebels (aggression, bravery);
	 * a bot's own lean from its name; the side that lost the last cycle gets +0.35 - the wins alternate, but not for sure.
	 */
	static int chooseSide(AiBot bot)
	{
		final AiPersona.Traits t = bot.getPersona().traits();
		double lean = ((t.greed() + t.honor()) - (t.aggression() + t.bravery())) * 1.2;
		lean += (((bot.getName().hashCode() & 0xFF) / 255.0) - 0.5) * 0.6;
		final int last = previousWinner();
		if (last == SevenSigns.CABAL_DAWN)
		{
			lean -= 0.35;
		}
		else if (last == SevenSigns.CABAL_DUSK)
		{
			lean += 0.35;
		}
		final double pDawn = 1 / (1 + Math.exp(-3 * lean));
		return Rnd.get(1000) < (pDawn * 1000) ? SevenSigns.CABAL_DAWN : SevenSigns.CABAL_DUSK;
	}

	/** The seal a bot votes for: Avarice - greed, Gnosis - curiosity, Strife - aggression / bravery. */
	static int chooseSeal(AiBot bot)
	{
		final AiPersona.Traits t = bot.getPersona().traits();
		final double avarice = t.greed() + (Rnd.nextDouble() * 0.3);
		final double gnosis = t.curiosity() + (Rnd.nextDouble() * 0.3);
		final double strife = ((t.aggression() + t.bravery()) / 2) + (Rnd.nextDouble() * 0.3);
		return (avarice >= gnosis) && (avarice >= strife) ? SevenSigns.SEAL_AVARICE : gnosis >= strife ? SevenSigns.SEAL_GNOSIS : SevenSigns.SEAL_STRIFE;
	}

	/** User 19.11: "by character, at least 50% stays its own" - the part of the stones given to the side (0 - 0.5). */
	static double giveShare(AiBot bot)
	{
		final AiPersona.Traits t = bot.getPersona().traits();
		return 0.5 * Math.max(0, Math.min(1, (0.35 + (0.5 * t.honor()) + (0.3 * t.sociability())) - (0.6 * t.greed())));
	}

	static int stones(Player me, int index)
	{
		return me.getInventory().getInventoryItemCount(STONES[index], -1);
	}

	/** The worth of the bot's stones in Ancient Adena (= contribution points). */
	static int stoneValue(Player me)
	{
		int v = 0;
		for (int i = 0; i < STONES.length; i++)
		{
			v += stones(me, i) * STONE_VALUE[i];
		}
		return v;
	}

	// ---------------------------------------------------------------- tick (AiGoals, the hunt mode, before the quest / the hunt)

	/** @return {@code true} while a town job drives the bot */
	static boolean tick(AiBot bot, Player me)
	{
		if ((me == null) || me.isDead() || me.isTeleporting() || bot.isEscaping())
		{
			return false;
		}
		final State st = state(bot);
		if (bot.getHunt().dungeonUntil() > 0)
		{
			outingTick(bot, me, st);
			return false;
		}
		final Job job = st.job;
		if (job != null)
		{
			return jobTick(bot, me, st, job);
		}
		final long now = System.currentTimeMillis();
		if ((now < st.nextJob) || (me.getLevel() < MIN_LEVEL) || !me.isInsideZone(ZoneId.PEACE) || me.isInCombat() || bot.isUnderAttack() || me.isInStoreMode() || me.isInOlympiadMode() || me.isOnEvent())
		{
			return false;
		}
		st.nextJob = now + 60_000;
		final Job next = pick(bot, me, st);
		if (next == null)
		{
			return false;
		}
		st.job = next;
		st.nextJob = now + JOB_GAP_MS + Rnd.get(0, 300_000);
		if (dbg(bot))
		{
			dbg(bot, "JOB START " + next.what + (next.road != null ? " (road to " + next.road + ")" : "") + ", stops " + next.stops.size() + " at " + AiBot.pos(me));
		}
		return jobTick(bot, me, st, next);
	}

	private static Npc nearNpc(Player me, Set<Integer> ids)
	{
		return AiSocial.findNpc(me, TOWN_RANGE, n -> ids.contains(n.getId()));
	}

	/** The next town job, or {@code null}. */
	private static Job pick(AiBot bot, Player me, State st)
	{
		final SevenSigns ss = SevenSigns.getInstance();
		final int cabal = ss.getPlayerCabal(me.getObjectId());
		final boolean priestsHere = (nearNpc(me, DAWN_PRIESTS) != null) || (nearNpc(me, DUSK_PRIESTS) != null);
		// 1. Registration (the competition week).
		if ((cabal == SevenSigns.CABAL_NULL) && ss.isCompetitionPeriod() && priestsHere)
		{
			final int side = chooseSide(bot);
			final int seal = chooseSeal(bot);
			final Job j = new Job("записаться в Семь Печатей");
			j.stops.add(new Stop(side == SevenSigns.CABAL_DAWN ? "Priest of Dawn" : "Dusk Priestess", n -> (side == SevenSigns.CABAL_DAWN ? DAWN_PRIESTS : DUSK_PRIESTS).contains(n.getId()), (p, npc) -> register(bot, p, side, seal)));
			return j;
		}
		if (cabal == SevenSigns.CABAL_NULL)
		{
			final Job trade = AiSignsTrade.pick(bot, me, cabal); // Not a participant (the validation week): Mammon / the Market only.
			return trade != null ? trade : AiManor.pick(bot, me);
		}
		final Set<Integer> mine = cabal == SevenSigns.CABAL_DAWN ? DAWN_PRIESTS : DUSK_PRIESTS;
		final String priestName = cabal == SevenSigns.CABAL_DAWN ? "Priest of Dawn" : "Dusk Priestess";
		// 2. The winners' reward (the validation week).
		if (ss.isSealValidationPeriod() && (ss.getCabalHighestScore() == cabal) && (ss.getAncientAdenaReward(me.getObjectId(), false) > 0) && (nearNpc(me, mine) != null))
		{
			final Job j = new Job("забрать награду Семи Печатей");
			j.stops.add(new Stop(priestName, n -> mine.contains(n.getId()), (p, npc) -> reward(p, npc)));
			return j;
		}
		// 3. The stones for the side (the competition week).
		if (ss.isCompetitionPeriod() && (nearNpc(me, mine) != null) && (contribution(bot, me) != null))
		{
			final Job j = new Job("сдать печатные камни за свою сторону");
			j.stops.add(new Stop(priestName, n -> mine.contains(n.getId()), (p, npc) -> contribute(bot, p)));
			return j;
		}
		// 4. A dungeon outing (solo; 1 roll of 3 a town visit).
		final long now = System.currentTimeMillis();
		if ((now >= st.nextOuting) && !me.isInParty() && (me.getKarma() == 0))
		{
			st.nextOuting = now + OUTING_GAP_MS;
			if (Rnd.get(3) == 0)
			{
				final Job j = outingJob(bot, me);
				if (j != null)
				{
					return j;
				}
			}
		}
		// 5. Ancient Adena: Mammon, the priests' goods, the stones exchanged.
		final Job trade = AiSignsTrade.pick(bot, me, cabal);
		// 6. The manor: the crops to the castle, the seeds of the land.
		return trade != null ? trade : AiManor.pick(bot, me);
	}

	/** Runs the current job: the road, the next NPC (walk, talk, act). */
	private static boolean jobTick(AiBot bot, Player me, State st, Job job)
	{
		final long now = System.currentTimeMillis();
		if (me.isInCombat() || bot.isUnderAttack())
		{
			return false; // The fight first (AiCombat / the reflexes); the job waits.
		}
		if (job.road != null)
		{
			if ((now - job.started) > ROAD_TIMEOUT_MS)
			{
				return end(bot, st, job, "не дошёл до " + job.road + " - слишком долго");
			}
			if (job.errand == null)
			{
				job.errand = new AiErrand(bot, AiErrand.Kind.GO_TO, 0, 0, job.road);
			}
			final AiErrand.Status s = job.errand.tick();
			if (s == AiErrand.Status.RUNNING)
			{
				return true;
			}
			if (s == AiErrand.Status.FAILED)
			{
				return end(bot, st, job, job.errand.result());
			}
			job.road = null;
			job.errand = null;
			job.stopStarted = now;
		}
		final Stop stop = job.stops.peek();
		if (stop == null)
		{
			return end(bot, st, job, null);
		}
		if ((now - job.stopStarted) > JOB_TIMEOUT_MS)
		{
			job.nextStop(now);
			job.done.add("не дошёл до " + stop.npcName());
			return true;
		}
		final Npc npc = AiSocial.findNpc(me, TOWN_RANGE, stop.npc());
		if (npc == null)
		{
			job.nextStop(now);
			job.done.add("не нашёл " + stop.npcName() + " в этом городе");
			return true;
		}
		if (me.calculateDistance3D(npc) > TALK_DISTANCE)
		{
			if (bot.getMove().goNpc(npc, TALK_DISTANCE - 60, "идёт к " + npc.getName() + " (" + job.what + ")") == AiMove.Result.BLOCKED)
			{
				job.nextStop(now);
				job.done.add("не смог подойти к " + npc.getName());
			}
			return true;
		}
		me.stopMove(null);
		if (!stop.window())
		{
			final String why = AiAct.click(bot, npc); // The NPC's window opens like a player's (the priest remembers the visitor).
			final String out = why == null ? stop.act().apply(me, npc) : null;
			AiAct.closeDialog(bot);
			finishStop(bot, job, stop, npc, now, out, why);
			return true;
		}
		// The act presses a button of the window: it comes async (the script's first-talk), so wait for it on the next ticks, like a player.
		final AiAct.Dialog dialog = job.clickedAt > 0 ? AiAct.dialogSince(bot, job.clickedAt) : null;
		final boolean windowHere = (dialog != null) && (dialog.npcObjectId() == npc.getObjectId());
		switch (windowStep(System.currentTimeMillis(), job.clickedAt, job.clicks, windowHere))
		{
			case CLICK:
			{
				AiAct.closeDialog(bot); // An old window is not the answer to this click.
				job.clickedAt = System.currentTimeMillis(); // Before the click: the window may come in the same millisecond.
				job.clicks++;
				final String why = AiAct.click(bot, npc);
				if (why != null)
				{
					finishStop(bot, job, stop, npc, now, null, why);
				}
				else if (dbg(bot))
				{
					dbg(bot, "CLICK " + npc.getName() + ": waiting for the window (click " + job.clicks + ")");
				}
				return true;
			}
			case WAIT:
			{
				return true;
			}
			case ACT:
			{
				final String out = stop.act().apply(me, npc);
				AiAct.closeDialog(bot);
				finishStop(bot, job, stop, npc, now, out, null);
				return true;
			}
			default: // FAIL
			{
				finishStop(bot, job, stop, npc, now, npc.getName() + " не ответил (окно не пришло)", null);
				return true;
			}
		}
	}

	/** The stop is over with {@code out} (the result sentence, {@code null} = nothing done) or {@code why} (the click was refused). */
	private static void finishStop(AiBot bot, Job job, Stop stop, Npc npc, long now, String out, String why)
	{
		job.nextStop(now);
		if (out != null)
		{
			job.done.add(out);
		}
		if (dbg(bot))
		{
			dbg(bot, "STOP " + stop.npcName() + " (" + npc.getName() + "): " + (out == null ? (why == null ? "nothing to do" : why) : out));
		}
	}

	private static boolean end(AiBot bot, State st, Job job, String failure)
	{
		st.job = null;
		if (failure != null)
		{
			job.done.add(failure);
		}
		if (!job.done.isEmpty())
		{
			bot.event("signs", String.join("; ", job.done));
		}
		if (dbg(bot))
		{
			dbg(bot, "JOB END " + job.what + ": " + (job.done.isEmpty() ? "-" : String.join("; ", job.done)));
		}
		return false;
	}

	// ---------------------------------------------------------------- the priest

	/** User 19.11 ("bots without restrictions"): the same record as the priest's "participate" button, without the fee / castle rule. */
	private static String register(AiBot bot, Player me, int side, int seal)
	{
		final SevenSigns ss = SevenSigns.getInstance();
		if (!ss.isCompetitionPeriod() || (ss.getPlayerCabal(me.getObjectId()) != SevenSigns.CABAL_NULL))
		{
			return null;
		}
		ss.setPlayerInfo(me.getObjectId(), side, seal);
		LOGGER.info("AiSigns: " + bot.getName() + " joined the " + SevenSigns.getCabalName(side) + " (" + SevenSigns.getSealName(seal, false) + ").");
		return "записал" + bot.getPersona().g("ся", "ась") + " в Семь Печатей: " + (side == SevenSigns.CABAL_DAWN ? "Рассвет" : "Закат") + ", голос за " + sealRu(seal);
	}

	static String sealRu(int seal)
	{
		return switch (seal)
		{
			case SevenSigns.SEAL_AVARICE -> "Печать Алчности";
			case SevenSigns.SEAL_GNOSIS -> "Печать Познания";
			case SevenSigns.SEAL_STRIFE -> "Печать Раздора";
			default -> "-";
		};
	}

	/** The winners' Ancient Adena - the priest's own button ("SevenSigns 9"). */
	private static String reward(Player me, Npc priest)
	{
		final int before = me.getAncientAdena();
		priest.onBypassFeedback(me, "SevenSigns 9");
		final int got = me.getAncientAdena() - before;
		return got > 0 ? "получил награду Семи Печатей: " + got + " Ancient Adena" : null;
	}

	/** The stones the bot gives now {blue, green, red}, or {@code null} (nothing worth carrying / the cap of the contribution). */
	private static int[] contribution(AiBot bot, Player me)
	{
		final SevenSigns ss = SevenSigns.getInstance();
		final double share = giveShare(bot);
		final int room = FeatureConfig.ALT_MAXIMUM_PLAYER_CONTRIB - ss.getPlayerContribScore(me.getObjectId());
		final int[] give = new int[3];
		int points = 0;
		for (int i = 2; i >= 0; i--) // Red first: the most points for the least weight.
		{
			int n = (int) Math.floor(stones(me, i) * share);
			n = Math.min(n, Math.max(0, (room - points) / STONE_VALUE[i]));
			give[i] = n;
			points += n * STONE_VALUE[i];
		}
		return points >= MIN_CONTRIBUTION ? give : null;
	}

	/** The same as the priest's "contribute" (the stones destroyed, the side's score and the bot's contribution up) - only a part. */
	private static String contribute(AiBot bot, Player me)
	{
		final SevenSigns ss = SevenSigns.getInstance();
		final int[] give = contribution(bot, me);
		if (!ss.isCompetitionPeriod() || (give == null))
		{
			return null;
		}
		for (int i = 0; i < 3; i++)
		{
			if ((give[i] > 0) && !me.destroyItemByItemId(ItemProcessType.FEE, STONES[i], give[i], me, false))
			{
				give[i] = 0;
			}
		}
		final int score = ss.addPlayerStoneContrib(me.getObjectId(), give[0], give[1], give[2]);
		state(bot).contribAt = System.currentTimeMillis();
		state(bot).contribCycle = ss.getCurrentCycle();
		return "сдал за свою сторону печатные камни (синих " + give[0] + ", зелёных " + give[1] + ", красных " + give[2] + "), мой вклад " + score + "; остальное оставил себе";
	}

	// ---------------------------------------------------------------- the dungeons

	/** The dungeon zone for the bot's level it may enter now and the guide of its kind in this town, as a job; {@code null} if none. */
	private static Job outingJob(AiBot bot, Player me)
	{
		final int level = me.getLevel();
		AiSignsRules.Dungeon best = null;
		AiData.Zone bestZone = null;
		int bestDiff = Integer.MAX_VALUE;
		for (int zid : AiData.dungeonZones())
		{
			final AiData.Zone z = AiData.getZone(zid);
			final AiSignsRules.Dungeon d = AiSignsRules.bySpawnFile(AiData.dungeonOf(zid));
			if ((z == null) || (d == null) || (z.lvlMin() > (level + 3)) || (z.lvlMax() < (level - 6)) || !AiSignsRules.canEnter(me, d.necro()))
			{
				continue;
			}
			final int diff = Math.abs(z.lvlMedian() - (level + 1)) + Rnd.get(3);
			if (diff < bestDiff)
			{
				bestDiff = diff;
				best = d;
				bestZone = z;
			}
		}
		if (best == null)
		{
			return null;
		}
		final AiSignsRules.Dungeon d = best;
		final AiData.Zone zone = bestZone;
		final int guide = d.necro() ? AiSignsRules.NECRO_GUIDE : AiSignsRules.CATA_GUIDE;
		if (AiSocial.findNpc(me, TOWN_RANGE, n -> n.getId() == guide) == null)
		{
			return null; // No guide in this town (a village): next town visit.
		}
		final Job j = new Job("в подземелье Семи Печатей: " + d.name());
		j.stops.add(new Stop(d.necro() ? "Necropolis Guide" : "Catacomb Guide", n -> n.getId() == guide, (p, npc) -> enter(bot, p, d, zone), true));
		return j;
	}

	/** The guide's button of the dungeon (its window is open), then the hunt of its zone inside. */
	private static String enter(AiBot bot, Player me, AiSignsRules.Dungeon d, AiData.Zone zone)
	{
		final String label = d.name() + " (Lv " + d.minLevel() + "-" + d.maxLevel() + ")";
		final String result = AiAct.choose(bot, label);
		if (Math.hypot(me.getX() - d.x(), me.getY() - d.y()) > 1500)
		{
			return "не попал в " + d.name() + ": " + result;
		}
		final long until = System.currentTimeMillis() + OUTING_MIN_MS + Rnd.get(0, (int) (OUTING_MAX_MS - OUTING_MIN_MS));
		// The bot is at the entrance spot inside: the zone keeps its own spots plus this one (no journey planner under the ground).
		final int[][] spots = new int[zone.spots().length + 1][];
		spots[0] = new int[]
		{
			d.x(),
			d.y(),
			d.z(),
			1
		};
		System.arraycopy(zone.spots(), 0, spots, 1, zone.spots().length);
		final AiData.Zone inside = new AiData.Zone(zone.id(), d.name() + " (" + zone.name() + ")", d.x(), d.y(), d.z(), zone.radius(), zone.lvlMin(), zone.lvlMax(), zone.lvlMedian(), zone.aggroShare(), zone.expPerKill(), zone.region(), spots);
		bot.getHunt().dungeonAt(inside, until);
		state(bot).outing = d;
		LOGGER.info("AiSigns: " + bot.getName() + " (Lv " + me.getLevel() + ") entered " + d.name() + " for " + ((until - System.currentTimeMillis()) / 60_000) + " min.");
		return "гид перенёс меня в " + d.name() + " - охочусь там ~" + ((until - System.currentTimeMillis()) / 60_000) + " мин";
	}

	/** Inside a dungeon: out when the time is over / the bot outgrew it - SoE, else /unstuck, in a quiet moment; already out - forgotten. */
	private static void outingTick(AiBot bot, Player me, State st)
	{
		final AiSignsRules.Dungeon d = st.outing;
		final long until = bot.getHunt().dungeonUntil();
		if ((d == null) || (Math.hypot(me.getX() - d.x(), me.getY() - d.y()) > OUT_OF_DUNGEON))
		{
			bot.getHunt().leaveDungeon(); // Out already (a trip for supplies, a death, the losers sent out at the change of the period).
			me.setIn7sDungeon(false);
			st.outing = null;
			if (dbg(bot))
			{
				dbg(bot, "OUTING over - the bot is out of " + (d == null ? "the dungeon" : d.name()) + " (" + AiBot.pos(me) + ")");
			}
			return;
		}
		final boolean over = System.currentTimeMillis() > until;
		final boolean outgrew = me.getLevel() > (d.maxLevel() + 3);
		final boolean closed = !AiSignsRules.canEnter(me, d.necro());
		if (!over && !outgrew && !closed)
		{
			return;
		}
		final boolean quiet = !me.isInCombat() && !bot.isUnderAttack() && World.getVisibleObjectsInRange(me, Monster.class, 900, m -> AiBot.onMe(m, me)).isEmpty();
		if (!quiet)
		{
			if (dbg(bot) && ((System.currentTimeMillis() - st.outingEndLogged) > 60_000))
			{
				st.outingEndLogged = System.currentTimeMillis();
				dbg(bot, "OUTING end waits for a quiet moment (monsters on the bot)");
			}
			return;
		}
		final String why = "выхожу из " + d.name() + (outgrew ? " - перерос" : closed ? " - подземелье закрыто для моей стороны" : " - нагулялся");
		bot.getHunt().leaveDungeon();
		me.setIn7sDungeon(false);
		st.outing = null;
		bot.setHunting(false);
		bot.event("signs", why + (bot.hasEscapeScroll() ? ", читаю Scroll of Escape" : ", /unstuck"));
		if (!bot.useEscapeScroll("Seven Signs dungeon outing over"))
		{
			bot.teleportToTown("Seven Signs dungeon outing over - no Scroll of Escape, /unstuck");
		}
	}

	/** For the GM panel and the debug: the bot's Seven Signs state in a line. */
	static String describe(Player me)
	{
		final SevenSigns ss = SevenSigns.getInstance();
		final int cabal = ss.getPlayerCabal(me.getObjectId());
		final StringBuilder sb = new StringBuilder(cabal == SevenSigns.CABAL_NULL ? "не участвует" : (cabal == SevenSigns.CABAL_DAWN ? "Рассвет" : "Закат") + ", " + sealRu(ss.getPlayerSeal(me.getObjectId())) + ", вклад " + ss.getPlayerContribScore(me.getObjectId()));
		sb.append("; камни ").append(stones(me, 0)).append('/').append(stones(me, 1)).append('/').append(stones(me, 2)).append(", AA ").append(me.getAncientAdena());
		return sb.toString();
	}

	// ---------------------------------------------------------------- GM: the next period now (core hook H9)

	/** User 19.11 ("a GM button to switch the period"): the core's scheduled change runs now and is scheduled again (hook H9 of setup 09). */
	static String forcePeriodChange(Player gm)
	{
		final SevenSigns ss = SevenSigns.getInstance();
		final String before = ss.getCurrentPeriodName();
		try
		{
			SevenSigns.class.getMethod("aibotsForcePeriodChange").invoke(ss);
		}
		catch (NoSuchMethodException e)
		{
			return "The core has no hook H9 (setup 09 adds it to SevenSigns.java) - run setup 09 and start the server again.";
		}
		catch (Exception e)
		{
			LOGGER.warning("AiSigns: forced period change failed: " + e);
			return "The period change failed: " + e;
		}
		LOGGER.info("AiSigns: GM " + (gm == null ? "-" : gm.getName()) + " changed the Seven Signs period: " + before + " -> " + ss.getCurrentPeriodName());
		return "Seven Signs: " + before + " -> " + ss.getCurrentPeriodName() + ". " + AiSignsRules.periodLine();
	}
}
