/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 01.12b (user quiz 01.12, round 3; the architect's note, variant D2): the Seven Signs dungeon outings, out of AiSigns - the roll of a
 * town visit, the profession set bought before (AiBuffs' bot-bot market), the guide's job, the hunt inside by the working level (AiHunt),
 * the one end of an outing (death, SoE / unstuck, the time, outgrown, closed, empty everywhere, found outside).
 * Body file (CLAUDE.md 2.3): core calls allowed - NPC dialogs (AiAct), the player's Seven Signs dungeon flag.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * One outing at a time per bot: {@link #pick} (AiSigns' step 4) rolls it in a town, buys the buffs ({@link #prepTick}), gives AiSigns the
 * guide's job; {@link #tick} runs while {@link #busy}: the hunt inside (no quest walk) and {@link #outingTick}; {@link #endOuting} closes it.
 */
final class AiSignsDungeon
{
	private static final Logger LOGGER = Logger.getLogger(AiSignsDungeon.class.getName());

	/** User 19.11: "one of their spots" - one roll a town visit, 1 in 3, at most every this long. */
	private static final long OUTING_GAP_MS = 40 * 60_000L;
	private static final long OUTING_MIN_MS = 40 * 60_000L;
	private static final long OUTING_MAX_MS = 80 * 60_000L;
	/** Farther than this from the dungeon's entrance spot - the bot is out (SoE for supplies, a death, the change of the period). */
	private static final int OUT_OF_DUNGEON = 15_000;
	/** Core 01.12b (quiz round 3): the buffs before an outing are bought for at most this long (ms). */
	private static final long PREP_MAX_MS = 10 * 60_000L;
	/** Core 01.12b (quiz round 3): no buffs bought - the outing is tried again after this (ms; the next town visit, no roll). */
	private static final long POSTPONE_MS = 15 * 60_000L;
	/** Core 01.12b: a prep not ticked this long after {@link #PREP_MAX_MS} (ms) is stale - {@link #busy} drops it. */
	private static final long PREP_STALE_MS = 5 * 60_000L;

	/** Core 01.12b (user quiz 01.12): why a dungeon outing ended - the debug word, the bot's own words. */
	enum OutingEnd
	{
		TIME("time is over", "нагулялся"),
		OUTGREW("outgrew", "перерос"),
		CLOSED("closed for the side", "подземелье закрыто для моей стороны"),
		EMPTY("empty everywhere", "пусто везде"),
		DEATH("death", "погиб"),
		PANIC("panic", "убежал от мобов"),
		TRIP("trip for supplies", "ушёл за припасами"),
		OTHER("other", "оказался снаружи");

		final String key;
		final String words;

		OutingEnd(String key, String words)
		{
			this.key = key;
			this.words = words;
		}
	}

	/** Core 01.12b: the buffs before an outing - wait for a deal, go to the guide, or postpone to the next town visit. */
	enum PrepStep
	{
		WAIT,
		GO,
		POSTPONE
	}

	/** The outing state of a bot (memory only). */
	private static final class Outing
	{
		AiSignsRules.Dungeon dungeon;
		/** When the bot entered {@link #dungeon}; the top level of its zone (outgrown above it + 3). */
		long since;
		int zoneMax;
		long endLogged;
		long nextOuting;
		/** The guide's job waiting for the buffs, the purchases of the bot then, since when; {@code buffsDue} - postponed, no roll. */
		AiSigns.Job prep;
		int prepBought;
		long prepSince;
		boolean buffsDue;
	}

	private static final Map<String, Outing> OUTINGS = new ConcurrentHashMap<>();

	private AiSignsDungeon()
	{
	}

	private static Outing outing(AiBot bot)
	{
		return OUTINGS.computeIfAbsent(bot.getName().toLowerCase(), k -> new Outing());
	}

	private static boolean dbg(AiBot bot)
	{
		return AiDebugLog.on(bot.getName());
	}

	private static void dbg(AiBot bot, String message)
	{
		AiDebugLog.log(bot.getName(), "SIGNS", message);
	}

	/**
	 * In a dungeon, or buying the buffs for one in town (AiSigns, AiFestival: not taken for anything else). A prep nobody ticked for
	 * {@value #PREP_MAX_MS} + {@value #PREP_STALE_MS} ms (the bot left the HUNT mode, a trip took it) is dropped here.
	 */
	static boolean busy(AiBot bot)
	{
		if (bot.getHunt().dungeonUntil() > 0)
		{
			return true;
		}
		final Outing o = OUTINGS.get(bot.getName().toLowerCase());
		if ((o == null) || (o.prep == null))
		{
			return false;
		}
		if ((System.currentTimeMillis() - o.prepSince) > (PREP_MAX_MS + PREP_STALE_MS))
		{
			dropPrep(bot, "stale, not ticked for " + ((System.currentTimeMillis() - o.prepSince) / 60_000) + " min");
			return false;
		}
		return true;
	}

	/** Core 01.12b (invariant review): the buffs before an outing are given up - a death, an escape to town, a stale prep. */
	static void dropPrep(AiBot bot, String why)
	{
		final Outing o = OUTINGS.get(bot.getName().toLowerCase());
		if ((o == null) || (o.prep == null))
		{
			return;
		}
		o.prep = null;
		if (dbg(bot))
		{
			dbg(bot, "OUTING BUFFS dropped (" + why + ")");
		}
	}

	/** While {@link #busy} (AiSigns.tick): the outing's hunt and its end; the buffs before it. @return {@code true} - nothing else this tick */
	static boolean tick(AiBot bot, Player me)
	{
		final Outing st = outing(bot);
		if (bot.getHunt().dungeonUntil() > 0)
		{
			if (!me.isDead() && !me.isTeleporting() && !bot.isEscaping())
			{
				outingTick(bot, me, st);
			}
			if (bot.getHunt().dungeonUntil() == 0)
			{
				return false;
			}
			bot.huntTick(); // Core 01.12b (user quiz 01.12): the outing's hunt - no quest walk, no rescue ladder (AiQuest) until it ends.
			return true;
		}
		if ((st.prep == null) || me.isDead() || me.isTeleporting() || bot.isEscaping())
		{
			return false;
		}
		return prepTick(bot, me, st, false) != PrepStep.POSTPONE;
	}

	/** AiSigns' step 4 (solo, no karma; 1 roll of 3 a town visit, a postponed one without the roll): the guide's job, or {@code null}. */
	static AiSigns.Job pick(AiBot bot, Player me)
	{
		final Outing o = outing(bot);
		final long now = System.currentTimeMillis();
		if ((now < o.nextOuting) || me.isInParty() || (me.getKarma() != 0))
		{
			return null;
		}
		o.nextOuting = now + OUTING_GAP_MS;
		if (!o.buffsDue && (Rnd.get(3) != 0))
		{
			return null;
		}
		final AiSigns.Job j = outingJob(bot, me);
		if (j == null)
		{
			return null;
		}
		o.prep = j;
		o.prepBought = bot.getBuffs().boughtCount();
		o.prepSince = now;
		if (dbg(bot))
		{
			dbg(bot, "OUTING BUFFS before " + j.what + ": " + AiBuffs.wanted(me).size() + " buff(s) of the set missing - buying from the bots in town");
		}
		return prepTick(bot, me, o, true) == PrepStep.GO ? j : null; // WAIT: busy - AiSigns.pick stops here.
	}

	/**
	 * Core 01.12b (quiz round 3): the buffs before an outing, pure - a deal runs: wait (time up: postponed - the deal plays out, the guide's
	 * job does not lead the bot at the same time); a deal started now (anything a bot in town adds: renewal, songs / dances): wait; the set
	 * complete or anything bought: to the guide; else postponed. {@code timeUp} (10 min, the bot left the town): no new deal.
	 */
	static PrepStep prepStep(boolean dealing, boolean timeUp, int missing, boolean bought, BooleanSupplier shop)
	{
		if (dealing)
		{
			return timeUp ? PrepStep.POSTPONE : PrepStep.WAIT;
		}
		if (!timeUp && shop.getAsBoolean())
		{
			return PrepStep.WAIT;
		}
		return (missing == 0) || bought ? PrepStep.GO : PrepStep.POSTPONE;
	}

	/** One step of the buffs before the outing; GO not {@code fromPick} - the guide's job handed to AiSigns here. */
	private static PrepStep prepTick(AiBot bot, Player me, Outing o, boolean fromPick)
	{
		final AiSigns.Job j = o.prep;
		final long now = System.currentTimeMillis();
		final boolean timeUp = ((now - o.prepSince) > PREP_MAX_MS) || !me.isInsideZone(ZoneId.PEACE);
		final int missing = AiBuffs.wanted(me).size();
		final int bought = bot.getBuffs().boughtCount() - o.prepBought;
		final boolean dealing = bot.getBuffs().isDealing();
		PrepStep step = prepStep(dealing, timeUp, missing, bought > 0, () -> bot.getBuffs().shopNow(me));
		if (step == PrepStep.WAIT)
		{
			return step;
		}
		// Core 01.12b (invariant review): to the guide only from the town of the roll - in its peace zone, its guide near.
		final AiSigns.Stop guide = j.stops.peek();
		final boolean guideNear = me.isInsideZone(ZoneId.PEACE) && (guide != null) && (AiSocial.findNpc(me, AiSigns.TOWN_RANGE, guide.npc()) != null);
		if ((step == PrepStep.GO) && !guideNear)
		{
			step = PrepStep.POSTPONE;
		}
		o.prep = null;
		if (step == PrepStep.POSTPONE)
		{
			o.buffsDue = true;
			o.nextOuting = now + POSTPONE_MS;
			if (dbg(bot))
			{
				final String why = dealing ? "time up, a buff deal still running" : !guideNear && ((missing == 0) || (bought > 0)) ? "the guide is not near any more" : timeUp ? "time up / left the town" : "nobody in town sells them or the deal failed";
				dbg(bot, "OUTING POSTPONED - no buffs: " + j.what + ", " + missing + " of the set missing, deals bought " + bought + " (" + why + ") - again in " + (POSTPONE_MS / 60_000) + " min");
			}
			bot.event("signs", "не пошёл в подземелье: бафы перед ним не собрал - схожу в другой раз");
			return step;
		}
		o.buffsDue = false;
		j.started = now;
		j.stopStarted = now;
		if (dbg(bot))
		{
			dbg(bot, "OUTING BUFFS ready: " + j.what + " - " + (missing == 0 ? "the set is on me" : missing + " of the set missing, nobody in town adds more") + ", deals bought " + bought);
		}
		if (!fromPick)
		{
			final AiSigns.State st = AiSigns.state(bot);
			st.job = j; // Waited on its own ticks: AiSigns runs the guide's job from the next tick.
			st.nextJob = now + AiSigns.JOB_GAP_MS + Rnd.get(0, 300_000);
		}
		return step;
	}

	/**
	 * Core 01.12b (user quiz 01.12: "by the working level of the hunt"; 01.12 run: Oleeth Lv 57 with a D weapon in a zone of Lv 53-60 found
	 * nobody to hunt): how well a dungeon zone fits - {@code -1} if not at all: its monsters start above the working level + 3, or the bot
	 * outgrows it at once ({@code level} above {@code maxLevel} + 3 - the zone's and the dungeon's top, {@link #outingTick}); else the
	 * distance of its median from the working level + 1 (smaller - better).
	 */
	static int dungeonFit(int level, int work, int lvlMin, int maxLevel, int median)
	{
		if ((lvlMin > (work + 3)) || (level > (maxLevel + 3)))
		{
			return -1;
		}
		return Math.abs(median - (work + 1));
	}

	/** The dungeon zone for the bot's working level it may enter now and the guide of its kind in this town, as a job; {@code null} if none. */
	private static AiSigns.Job outingJob(AiBot bot, Player me)
	{
		final int level = me.getLevel();
		final int work = bot.getHunt().workLevel(me);
		AiSignsRules.Dungeon best = null;
		AiData.Zone bestZone = null;
		int bestDiff = Integer.MAX_VALUE;
		for (int zid : AiData.dungeonZones())
		{
			final AiData.Zone z = AiData.getZone(zid);
			final AiSignsRules.Dungeon d = AiSignsRules.bySpawnFile(AiData.dungeonOf(zid));
			final int fit = (z == null) || (d == null) ? -1 : dungeonFit(level, work, z.lvlMin(), Math.min(z.lvlMax(), d.maxLevel()), z.lvlMedian());
			if ((fit < 0) || !AiSignsRules.canEnter(me, d.necro()))
			{
				continue;
			}
			final int diff = fit + Rnd.get(3);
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
		if (AiSocial.findNpc(me, AiSigns.TOWN_RANGE, n -> n.getId() == guide) == null)
		{
			return null; // No guide in this town (a village): next town visit.
		}
		if (dbg(bot))
		{
			dbg(bot, "OUTING PICK " + d.name() + " zone #" + zone.id() + " lvl " + zone.lvlMin() + "-" + zone.lvlMax() + " (median " + zone.lvlMedian() + ") for Lv " + level + ", working level " + work);
		}
		final AiSigns.Job j = new AiSigns.Job("в подземелье Семи Печатей: " + d.name());
		j.stops.add(new AiSigns.Stop(d.necro() ? "Necropolis Guide" : "Catacomb Guide", n -> n.getId() == guide, (p, npc) -> enter(bot, p, d, zone), true));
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
		final Outing st = outing(bot);
		st.dungeon = d;
		st.since = System.currentTimeMillis();
		st.zoneMax = zone.lvlMax();
		LOGGER.info("AiSigns: " + bot.getName() + " (Lv " + me.getLevel() + ") entered " + d.name() + " for " + ((until - System.currentTimeMillis()) / 60_000) + " min.");
		return "гид перенёс меня в " + d.name() + " - охочусь там ~" + ((until - System.currentTimeMillis()) / 60_000) + " мин";
	}

	/** Core 01.12b: the end of an outing from inside (pure): outgrown, closed for the side, the time over, empty everywhere; {@code null} - stays. */
	static OutingEnd outingEnd(long now, long until, int level, int maxLevel, boolean canEnter, boolean empty)
	{
		return level > (maxLevel + 3) ? OutingEnd.OUTGREW : !canEnter ? OutingEnd.CLOSED : now > until ? OutingEnd.TIME : empty ? OutingEnd.EMPTY : null;
	}

	/** Core 01.12b: the escape to town (AiBot.teleportToTownNow, its {@code why}) as the end of an outing. */
	static OutingEnd endOf(String why)
	{
		if ((why != null) && (why.startsWith("PANIC") || why.startsWith("отступает от") || why.startsWith("уходит от")))
		{
			return OutingEnd.PANIC; // The hunt's panic run, a retreat from a stronger enemy (AiCombat, AiTacticsSupport).
		}
		return (why != null) && why.startsWith("town trip") ? OutingEnd.TRIP : OutingEnd.OTHER;
	}

	/**
	 * Core 01.12b (user quiz 01.12: "the outing is closed at once"): the one end of a dungeon outing - at the moment the bot leaves it (death,
	 * SoE / unstuck, the decision inside, found outside): the zone dropped, the next outing not before {@value #OUTING_GAP_MS} ms, a debug line.
	 */
	static void endOuting(AiBot bot, Player me, OutingEnd end, String detail)
	{
		final Outing st = outing(bot);
		final AiSignsRules.Dungeon d;
		final long now = System.currentTimeMillis();
		final long minutes;
		synchronized (st)
		{
			// Core 01.12b (invariant review): the core's death listener and the bot's tick may both end it - the second call is quiet.
			if ((st.dungeon == null) && (bot.getHunt().dungeonUntil() == 0))
			{
				return;
			}
			d = st.dungeon;
			minutes = st.since > 0 ? (now - st.since) / 60_000 : 0;
			st.dungeon = null;
			st.since = 0;
			st.nextOuting = Math.max(st.nextOuting, now + OUTING_GAP_MS);
			bot.getHunt().leaveDungeon();
		}
		if (me != null)
		{
			me.setIn7sDungeon(false);
		}
		final String name = d == null ? "the dungeon" : d.name();
		LOGGER.info("AiSigns: " + bot.getName() + " left " + name + " after " + minutes + " min (" + end.key + ").");
		if (dbg(bot))
		{
			dbg(bot, "OUTING END " + end.key + (detail == null ? "" : " (" + detail + ")") + ": " + name + ", " + minutes + " min inside");
		}
		bot.event("signs", "выхожу из " + (d == null ? "подземелья" : d.name()) + " - " + end.words + ", был там " + minutes + " мин");
	}

	/** Inside a dungeon: out when the time is over / outgrown / closed / empty - SoE, else /unstuck, in a quiet moment; found outside - over. */
	private static void outingTick(AiBot bot, Player me, Outing st)
	{
		final AiSignsRules.Dungeon d = st.dungeon;
		if ((d == null) || (Math.hypot(me.getX() - d.x(), me.getY() - d.y()) > OUT_OF_DUNGEON))
		{
			endOuting(bot, me, OutingEnd.OTHER, "found outside at " + AiBot.pos(me)); // The losers sent out at the change of the period.
			return;
		}
		final OutingEnd end = outingEnd(System.currentTimeMillis(), bot.getHunt().dungeonUntil(), me.getLevel(), Math.min(d.maxLevel(), st.zoneMax), AiSignsRules.canEnter(me, d.necro()), bot.getHunt().dungeonEmpty());
		if (end == null)
		{
			return;
		}
		final boolean quiet = !me.isInCombat() && !bot.isUnderAttack() && World.getVisibleObjectsInRange(me, Monster.class, 900, m -> AiBot.onMe(m, me)).isEmpty();
		if (!quiet)
		{
			if (dbg(bot) && ((System.currentTimeMillis() - st.endLogged) > 60_000))
			{
				st.endLogged = System.currentTimeMillis();
				dbg(bot, "OUTING end waits for a quiet moment (monsters on the bot)");
			}
			return;
		}
		bot.setHunting(false);
		endOuting(bot, me, end, bot.hasEscapeScroll() ? "Scroll of Escape" : "/unstuck");
		if (!bot.useEscapeScroll("Seven Signs dungeon outing over (" + end.key + ")"))
		{
			bot.teleportToTown("Seven Signs dungeon outing over (" + end.key + ") - no Scroll of Escape, /unstuck");
		}
	}
}
