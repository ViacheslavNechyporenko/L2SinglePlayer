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
import org.l2jmobius.gameserver.entity.actor.Npc;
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
	/** Farther than this from the dungeon's entrance spot - the bot is out (SoE for supplies, a death, the change of the period). */
	static final int OUT_OF_DUNGEON = 15_000;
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
		OTHER("other", "оказался снаружи"),
		OFF("dungeons are switched off", "походы в подземелья выключены"); // Owner 25.12: life.ini SignsDungeons = false.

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
		long restUntil; // ADR-0101: the pause after the last outing (rested) - not the roll's gap above, which the order's own leader had just set.
		/** The guide's job waiting for the buffs, the purchases of the bot then, since when; {@code buffsDue} - postponed, no roll. */
		AiSigns.Job prep;
		int prepBought;
		long prepSince;
		boolean buffsDue;
	}

	private static final Map<String, Outing> OUTINGS = new ConcurrentHashMap<>();

	// TEMPORARY (owner quiz 06.12): remove when the Dimensional Rift is implemented.
	/** Core 06.12: a Rift Post is looked for this far in the rift's waiting hall (the hall is 1 280 x 4 112). */
	private static final int RIFT_POST_RANGE = 4500;
	/** Core 06.12: the Rift Post is talked to from this close (as AiSigns' stops). */
	private static final int RIFT_TALK_DISTANCE = 180;
	/** Core 06.12: a room of the rift - a Scroll of Escape / unstuck (both lead to the hall) at most this often (ms). */
	private static final long RIFT_ESCAPE_GAP_MS = 30_000L;
	/** Core 06.12: this many failures at the Rift Post in a row - back to the hall's spot, then the post again. */
	private static final int RIFT_FAILS = 3;

	/** Core 06.12 (owner quiz 06.12): a bot found in the Dimensional Rift, walking out (memory only). TEMPORARY until the rift is implemented. */
	private static final class RiftStay
	{
		long since;
		long lastEscape;
		long clickedAt;
		int clicks;
		int fails;
		int tries;
		int escapes;
		boolean toHall;
	}

	private static final Map<String, RiftStay> RIFTS = new ConcurrentHashMap<>();

	/** 11.12 (owner quiz 11.12c): the guide's window of a guest is clicked again after this long without an answer (ms). */
	private static final long GUEST_CLICK_STALE_MS = 60_000L;
	/** 11.12: the guide is talked to from this close (game units, 3D; as AiSigns' stops). */
	private static final int GUEST_TALK_DISTANCE = 180;

	/**
	 * 11.12 (owner quiz 11.12c): a guest - a bot let in by a journey's ENTER leg (a quest step, an errand inside a dungeon), no outing and
	 * no hunt of the zone; {@code inside} once the guide moved it in (the watch of {@link #guestWatch} then), else at the guide's window.
	 */
	private static final class Guest
	{
		AiSignsRules.Dungeon dungeon;
		boolean inside;
		long since;
		long clickedAt;
		int clicks;
		long endLogged;
	}

	private static final Map<String, Guest> GUESTS = new ConcurrentHashMap<>();

	static
	{
		// 11.12 (owner quiz 11.12c): the journey planner's dungeon entrances - who may enter now (the guides' own check) and the guide's
		// window for an ENTER leg. Plugged at the class load: the first bot tick calls riftTick (AiBot's brain tick).
		AiJourney.registerCond(AiJourney.COND_SEVEN_SIGNS, (player, link) -> on() && ((player == null) || AiSignsRules.canEnter(player, link.npc() == AiSignsRules.NECRO_GUIDE)));
		AiJourney.plugDoorman(AiSignsDungeon::guestEnter);
	}

	private AiSignsDungeon()
	{
	}

	/** Owner 25.12: life.ini SignsDungeons - false: no way into a dungeon (outing, party, crew, ENTER leg), the bots inside walk out. */
	static boolean on()
	{
		return AiLife.signsDungeons();
	}

	/** 11.12: the dungeon an entrance leads into - its spot inside and the guide of its kind, or {@code null}. */
	static AiSignsRules.Dungeon dungeonOf(AiJourney.Link link)
	{
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			if ((Math.hypot(link.tx() - d.x(), link.ty() - d.y()) <= AiJourney.LINK_MATCH) && (link.npc() == (d.necro() ? AiSignsRules.NECRO_GUIDE : AiSignsRules.CATA_GUIDE)))
			{
				return d;
			}
		}
		return null;
	}

	/**
	 * 11.12 (owner quiz 11.12c): the doorman of AiJourney's ENTER legs - the bot stands at the guide (the journey walked it there): the
	 * guide's window as AiSigns' window stops (click, wait for the window, the dungeon's button as {@link #enter} presses it); inside -
	 * a guest ({@link #guestWatch}), no outing.
	 */
	private static AiJourney.EnterStep guestEnter(AiBot bot, Player me, Npc npc, AiJourney.Link link, String why)
	{
		final AiSignsRules.Dungeon d = dungeonOf(link);
		if (d == null)
		{
			return new AiJourney.EnterStep(AiJourney.Step.FAILED, npc.getName() + " не водит в «" + link.label() + "»");
		}
		final String closed = on() ? AiSignsRules.whyNot(me, d.necro()) : OutingEnd.OFF.words;
		if (closed != null)
		{
			return new AiJourney.EnterStep(AiJourney.Step.FAILED, npc.getName() + " не пускает в " + d.name() + ": " + closed);
		}
		final String key = bot.getName().toLowerCase();
		final long now = System.currentTimeMillis();
		final Guest g = GUESTS.computeIfAbsent(key, k -> new Guest());
		if ((g.dungeon != d) || g.inside || ((g.clickedAt > 0) && ((now - g.clickedAt) > GUEST_CLICK_STALE_MS)))
		{
			g.dungeon = d;
			g.inside = false;
			g.clickedAt = 0;
			g.clicks = 0;
		}
		if (me.calculateDistance3D(npc) > GUEST_TALK_DISTANCE)
		{
			// The journey stops ~170 from the NPC (AiJourney.INTERACT): the last steps as AiSigns' stops (TALK_DISTANCE 180, to 120).
			g.clickedAt = 0;
			g.clicks = 0;
			if (bot.getMove().goNpc(npc, GUEST_TALK_DISTANCE - 60, "идёт к " + npc.getName() + " - войти в " + d.name()) == AiMove.Result.BLOCKED)
			{
				GUESTS.remove(key);
				return new AiJourney.EnterStep(AiJourney.Step.FAILED, "не смог подойти к " + npc.getName());
			}
			return new AiJourney.EnterStep(AiJourney.Step.MOVING, "");
		}
		me.stopMove(null);
		// The window comes async (hook H5, the script's first-talk) - wait for it on the next ticks, like AiSigns' window stops.
		final AiAct.Dialog dialog = g.clickedAt > 0 ? AiAct.dialogSince(bot, g.clickedAt) : null;
		final boolean windowHere = (dialog != null) && (dialog.npcObjectId() == npc.getObjectId());
		switch (AiSigns.windowStep(now, g.clickedAt, g.clicks, windowHere))
		{
			case CLICK:
			{
				AiAct.closeDialog(bot); // An old window is not the answer to this click.
				g.clickedAt = System.currentTimeMillis(); // Before the click: the window may come in the same millisecond.
				g.clicks++;
				final String refused = AiAct.click(bot, npc);
				if (refused != null)
				{
					GUESTS.remove(key);
					return new AiJourney.EnterStep(AiJourney.Step.FAILED, npc.getName() + " не отвечает: " + refused);
				}
				return new AiJourney.EnterStep(AiJourney.Step.MOVING, "");
			}
			case WAIT:
				return new AiJourney.EnterStep(AiJourney.Step.MOVING, "");
			case ACT:
			{
				final String result = AiAct.choose(bot, d.name() + " (Lv " + d.minLevel() + "-" + d.maxLevel() + ")");
				AiAct.closeDialog(bot); // The window stop engine closes it after the act (AiSigns.jobTick) - there is no engine here.
				if (Math.hypot(me.getX() - d.x(), me.getY() - d.y()) > 1500)
				{
					GUESTS.remove(key);
					return new AiJourney.EnterStep(AiJourney.Step.FAILED, "не попал в " + d.name() + ": " + result);
				}
				g.inside = true;
				g.since = System.currentTimeMillis();
				g.clickedAt = 0;
				g.clicks = 0;
				LOGGER.info("AiSigns: " + bot.getName() + " (Lv " + me.getLevel() + ") entered " + d.name() + " as a guest (" + why + ").");
				if (dbg(bot))
				{
					dbg(bot, "GUEST ENTER " + d.name() + " at " + AiBot.pos(me) + " (" + why + ")");
				}
				return new AiJourney.EnterStep(AiJourney.Step.TELEPORTED, "гид перенёс меня в " + d.name());
			}
			default: // FAIL
			{
				GUESTS.remove(key);
				return new AiJourney.EnterStep(AiJourney.Step.FAILED, npc.getName() + " не открыл окно после " + AiSigns.WINDOW_CLICKS + " кликов");
			}
		}
	}

	/**
	 * 11.12 (owner quiz 11.12c): the watch over a guest inside (riftTick - every brain tick): found outside (SoE, death, the losers sent
	 * out at the change of the period) - the dungeon flag off, no guest; closed for its side now or the dungeons switched off ({@link #on}) -
	 * out like an outing (in a quiet moment, SoE, else /unstuck).
	 */
	private static void guestWatch(AiBot bot, Player me)
	{
		final String key = bot.getName().toLowerCase();
		final Guest g = GUESTS.isEmpty() ? null : GUESTS.get(key);
		if ((g == null) || !g.inside || me.isDead() || me.isTeleporting() || bot.isEscaping())
		{
			return;
		}
		final AiSignsRules.Dungeon d = g.dungeon;
		final long minutes = (System.currentTimeMillis() - g.since) / 60_000;
		if (Math.hypot(me.getX() - d.x(), me.getY() - d.y()) > OUT_OF_DUNGEON)
		{
			GUESTS.remove(key);
			me.setIn7sDungeon(false);
			LOGGER.info("AiSigns: guest " + bot.getName() + " left " + d.name() + " after " + minutes + " min (found outside).");
			if (dbg(bot))
			{
				dbg(bot, "GUEST END found outside at " + AiBot.pos(me) + ": " + d.name() + ", " + minutes + " min inside");
			}
			return;
		}
		if (on() && AiSignsRules.canEnter(me, d.necro()))
		{
			return;
		}
		final OutingEnd end = on() ? OutingEnd.CLOSED : OutingEnd.OFF;
		if (!quiet(bot, me))
		{
			if (dbg(bot) && ((System.currentTimeMillis() - g.endLogged) > 60_000))
			{
				g.endLogged = System.currentTimeMillis();
				dbg(bot, "GUEST " + end.key + " - waits for a quiet moment (monsters on the bot)");
			}
			return;
		}
		GUESTS.remove(key);
		me.setIn7sDungeon(false);
		LOGGER.info("AiSigns: guest " + bot.getName() + " leaves " + d.name() + " after " + minutes + " min (" + end.key + ").");
		if (dbg(bot))
		{
			dbg(bot, "GUEST END " + end.key + ": " + d.name() + ", " + minutes + " min inside - " + (bot.hasEscapeScroll() ? "Scroll of Escape" : "/unstuck"));
		}
		bot.event("signs", "выхожу из " + d.name() + " - " + end.words + ", был там " + minutes + " мин");
		if (!bot.useEscapeScroll("Seven Signs dungeon guest (" + end.key + ")"))
		{
			bot.teleportToTown("Seven Signs dungeon guest (" + end.key + ") - no Scroll of Escape, /unstuck");
		}
	}

	private static Outing outing(AiBot bot)
	{
		return OUTINGS.computeIfAbsent(bot.getName().toLowerCase(), k -> new Outing());
	}

	/** No fight on the bot and no monster on it within 900: the moment to read a Scroll of Escape out (also AiSignsParty). */
	static boolean quiet(AiBot bot, Player me)
	{
		return !me.isInCombat() && !bot.isUnderAttack() && World.getVisibleObjectsInRange(me, Monster.class, 900, m -> AiBot.onMe(m, me)).isEmpty();
	}

	/** 14.12 (AiSignsParty): the bot's own pause after its last outing is over. */
	static boolean rested(AiBot bot, long now)
	{
		final Outing o = OUTINGS.get(bot.getName().toLowerCase());
		return (o == null) || (now >= o.restUntil);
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
	 * {@value #PREP_MAX_MS} + {@value #PREP_STALE_MS} ms (the bot left the HUNT mode, a trip took it) or with the dungeons off is dropped here.
	 */
	static boolean busy(AiBot bot)
	{
		if ((bot.getHunt().dungeonUntil() > 0) || AiSignsParty.engaged(bot.getName()))
		{
			return true;
		}
		final Outing o = OUTINGS.get(bot.getName().toLowerCase());
		if ((o == null) || (o.prep == null))
		{
			return false;
		}
		if (!on() || ((System.currentTimeMillis() - o.prepSince) > (PREP_MAX_MS + PREP_STALE_MS)))
		{
			dropPrep(bot, !on() ? OutingEnd.OFF.key : "stale, not ticked for " + ((System.currentTimeMillis() - o.prepSince) / 60_000) + " min");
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
			if (!me.isDead() && !me.isTeleporting() && !bot.isEscaping() && !AiSignsWalk.asks(bot))
			{
				outingTick(bot, me);
			}
			if (bot.getHunt().dungeonUntil() == 0)
			{
				return false;
			}
			AiSignsWalk.hunt(bot, me); // Core 01.12b (quiz 01.12): the outing's hunt - no quest walk, no rescue ladder until it ends. ADR-1005: by the lab's walk.
			return true;
		}
		if ((st.prep == null) || me.isDead() || me.isTeleporting() || bot.isEscaping())
		{
			return false;
		}
		return prepTick(bot, me, st, false) != PrepStep.POSTPONE;
	}

	/**
	 * AiSigns' step 4 (no karma; 1 roll of 3 a town visit, a postponed one without the roll): the guide's job, or {@code null}. 14.12: in a
	 * party only its leader, by the same pause and roll - the party's order (AiSignsParty, no buffs bought: the party's own support).
	 */
	static AiSigns.Job pick(AiBot bot, Player me)
	{
		final Outing o = outing(bot);
		final long now = System.currentTimeMillis();
		if (!on() || (now < o.nextOuting) || AiTutor.restsFromDungeons(bot, now) || (me.getKarma() != 0) || (me.isInParty() && !AiSignsParty.mayLead(bot, me)))
		{
			return null;
		}
		o.nextOuting = now + AiSignsTactic.LOOK_MS; // ADR-1005 (owner 28.12): the day's minutes of the bot, not a roll of three once in 40 min.
		if (!AiSignsTactic.goes(bot.getName(), now) || ((!o.buffsDue || me.isInParty()) && !(AiSignsTactic.goes(bot.getName(), now) && (Rnd.get(2) == 0)) && !AiSignsCrew.joins(bot, me, now))) // ADR-0101: an open crew takes it without the roll; the review of 29.12: but never a bot whose day's minutes are spent.
		{
			return null;
		}
		if (me.isInParty())
		{
			AiSignsParty.order(bot, me);
			return null; // The order drives every seat from AiSignsParty.tick; busy() holds the leader here.
		}
		final AiSigns.Job j = AiSignsCrew.takes(bot, me, now) ? null : outingJob(bot, me); // Owner quiz 21.12: alone only with a weapon, shots, potions (AiCoach.dungeonReady); ADR-0101: else a crew.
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

	/** Core 01.12b (user quiz 01.12: "by the working level of the hunt"): the solo form of the one rule, {@link AiSignsParty#dungeonFit}. */
	static int dungeonFit(int level, int work, int lvlMin, int maxLevel, int median)
	{
		return AiSignsParty.dungeonFit(level, work, work, lvlMin, maxLevel, median);
	}

	/** The dungeon zone for the bot's working level it may enter now and the guide of its kind in this town, as a job; {@code null} if none. */
	private static AiSigns.Job outingJob(AiBot bot, Player me)
	{
		final int level = me.getLevel();
		final int work = bot.getHunt().workLevel(me);
		final AiSignsParty.Pick pick = AiSignsParty.choose(AiSignsParty.candidates(), level, work, work, d -> AiSignsRules.canEnter(me, d.necro()), () -> Rnd.get(3));
		if ((pick == null) || !AiSignsParty.guideNear(me, pick.dungeon()))
		{
			return null; // Nothing fits, or no guide in this town (a village): next town visit.
		}
		final AiData.Zone zone = pick.zone();
		if (dbg(bot))
		{
			dbg(bot, "OUTING PICK " + pick.dungeon().name() + " zone #" + zone.id() + " lvl " + zone.lvlMin() + "-" + zone.lvlMax() + " (median " + zone.lvlMedian() + ") for Lv " + level + ", working level " + work);
		}
		return guideJob(bot, pick.dungeon(), zone);
	}

	/** The guide's job of a dungeon: its window (AiSigns' window stop), the dungeon's button, the hunt of the zone inside ({@link #enter}). */
	static AiSigns.Job guideJob(AiBot bot, AiSignsRules.Dungeon d, AiData.Zone zone)
	{
		final int guide = d.necro() ? AiSignsRules.NECRO_GUIDE : AiSignsRules.CATA_GUIDE;
		final AiSigns.Job j = new AiSigns.Job("в подземелье Семи Печатей: " + d.name());
		j.stops.add(new AiSigns.Stop(d.necro() ? "Necropolis Guide" : "Catacomb Guide", n -> n.getId() == guide, (p, npc) -> !on() ? OutingEnd.OFF.words : enter(bot, p, d, zone), true));
		return j;
	}

	/** The guide's button of the dungeon (its window is open), then the hunt of its zone inside. */
	private static String enter(AiBot bot, Player me, AiSignsRules.Dungeon d, AiData.Zone zone)
	{
		final String label = d.name() + " (Lv " + d.minLevel() + "-" + d.maxLevel() + ")";
		final String result = !AiSignsTactic.hasLeft(bot.getName(), System.currentTimeMillis()) ? "the day's minutes are spent" : AiAct.choose(bot, label); // The review of 29.12 (second look): asked at the way in too.
		if (Math.hypot(me.getX() - d.x(), me.getY() - d.y()) > 1500)
		{
			return "не попал в " + d.name() + ": " + result;
		}
		final long until = System.currentTimeMillis() + AiSignsTactic.outingMs(bot.getName(), System.currentTimeMillis(), Rnd.get(0, 1000));
		// The bot is at the entrance spot inside: the zone keeps its own spots plus this one (no journey planner under the ground).
		final int[][] spots = new int[zone.spots().length + 1][];
		spots[0] = new int[]
		{
			d.x(), d.y(), d.z(), 1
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
	 * SoE / unstuck, the decision inside, found outside): the zone dropped, the next outing not before the textbook's pause (AiSignsTactic.gapMs), a debug line.
	 */
	static void endOuting(AiBot bot, Player me, OutingEnd end, String detail)
	{
		final Outing st = outing(bot);
		final AiSignsRules.Dungeon d;
		final long now = System.currentTimeMillis();
		final long minutes;
		final boolean alone = (me == null) || !me.isInParty(); // The review of 29.12: asked before leaveDungeon takes it out of a party made inside.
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
			st.nextOuting = Math.max(st.nextOuting, now + AiSignsTactic.gapMs());
			st.restUntil = now + AiSignsTactic.gapMs();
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
		AiSignsTactic.ended(bot.getName(), end.key, (int) minutes, alone, now); // ADR-1005: the day's minutes; a quick death alone - help next time.
		AiTutor.dungeon(bot, name, end, minutes, detail); // ADR-0091: a death or a flight - the cloud tutor looks at it, off this thread.
		AiSignsParty.ended(bot, end); // 14.12: the party leader's end ends its members' outings too; a member's - only its seat.
	}

	/** Inside a dungeon: out when the time is over / outgrown / closed / empty / switched off - SoE, else /unstuck, in a quiet moment; found outside - over. */
	static void outingTick(AiBot bot, Player me)
	{
		final Outing st = outing(bot);
		final AiSignsRules.Dungeon d = st.dungeon;
		if ((d == null) || (Math.hypot(me.getX() - d.x(), me.getY() - d.y()) > OUT_OF_DUNGEON))
		{
			endOuting(bot, me, OutingEnd.OTHER, "found outside at " + AiBot.pos(me)); // The losers sent out at the change of the period.
			return;
		}
		final OutingEnd end = !on() ? OutingEnd.OFF : outingEnd(System.currentTimeMillis(), bot.getHunt().dungeonUntil(), me.getLevel(), Math.min(d.maxLevel(), st.zoneMax), AiSignsRules.canEnter(me, d.necro()), bot.getHunt().dungeonEmpty());
		if (end == null)
		{
			return;
		}
		if (!quiet(bot, me))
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

	// ---------------------------------------------------------------- the Dimensional Rift (TEMPORARY)

	private static void riftDbg(AiBot bot, String message)
	{
		AiDebugLog.log(bot.getName(), "RIFT", message);
	}

	/**
	 * Core 06.12 (owner quiz 06.12 "do not let in + lead out"). TEMPORARY (owner quiz 06.12): remove when the Dimensional Rift is
	 * implemented. A bot found in the Dimensional Rift walks out like a player: from a room - a Scroll of Escape, else /unstuck (both lead
	 * to the rift's waiting hall, map region rift_bitween_worlds); in the hall - to the nearest Rift Post, its window, "I want to go back to
	 * my world." ({@code Script OracleTeleport Return}). {@value #RIFT_FAILS} failures in a row - back to the hall's spot, then the post
	 * again. AiBot's brain tick, before the fight block (owner 10.12: a fight in a room never ended - the rooms respawn aggressive
	 * monsters - so the walk out now comes first and drops the fight).
	 * NOT temporary (11.12, ADR-0049): the first line below is the dungeon guests' watch, and the call from AiBot loads this class (the
	 * static block plugs the journey's NPC entrances) - when the rift is implemented, keep the method and the call, remove the rift body only.
	 * @return {@code true} - the bot is in the rift (alive), or a party's dungeon order drives it (AiSignsParty): nothing else this tick
	 */
	static boolean riftTick(AiBot bot, Player me)
	{
		guestWatch(bot, me); // 11.12 (owner quiz 11.12c): the dungeon guests - every brain tick, whatever the mode.
		final String key = bot.getName().toLowerCase();
		if (!AiSignsRules.inRift(me.getX(), me.getY(), me.getZ()))
		{
			final RiftStay gone = RIFTS.isEmpty() ? null : RIFTS.remove(key);
			if ((gone != null) && (gone.since > 0))
			{
				final long seconds = (System.currentTimeMillis() - gone.since) / 1000;
				LOGGER.info("AiSigns: " + bot.getName() + " left the Dimensional Rift after " + seconds + " s, " + gone.tries + " tries at the Rift Post, " + gone.escapes + " escapes.");
				if (dbg(bot))
				{
					riftDbg(bot, "left the rift after " + seconds + " s, " + gone.tries + " tries (" + gone.escapes + " escapes from a room), now at " + AiBot.pos(me));
				}
			}
			if (AiClosedPlace.oracleTick(bot, me))
			{
				return true; // ADR-0091: out of an Oracle's hall through the Festival Guide.
			}
			return AiSignsParty.tick(bot, me); // 14.12: a party's dungeon order - every brain tick, whatever the mode (a member assists its leader).
		}
		if (AiCompanion.serving(bot))
		{
			return false; // Owner 10.12: a companion on service follows her master - she does not walk out of the rift on her own.
		}
		if (me.isDead())
		{
			return false; // The death's own logic rises it (in the rift - in its hall).
		}
		final AiCombat combat = bot.getCombat();
		if (combat.isFighting() || combat.isFleeing())
		{
			// Owner 10.12: the rift's rooms respawn aggressive monsters - a fighting bot never got to the exit (the call in AiBot now
			// comes before the fight block). The fight is dropped once here, then the walk out goes on as usual.
			final boolean fought = combat.isFighting();
			combat.abandon("in the Dimensional Rift - walking out (owner 10.12)");
			if (fought && dbg(bot))
			{
				riftDbg(bot, "fight dropped at " + AiBot.pos(me) + " - walking out");
			}
		}
		final long now = System.currentTimeMillis();
		final RiftStay st = RIFTS.computeIfAbsent(key, k -> new RiftStay());
		final boolean hall = AiSignsRules.inRiftHall(me.getX(), me.getY(), me.getZ());
		if (st.since == 0)
		{
			st.since = now;
			final String how = AiAct.lastChoice(bot);
			LOGGER.info("AiSigns: " + bot.getName() + " found in the Dimensional Rift at " + AiBot.pos(me) + " (" + (hall ? "waiting hall" : "a room") + "), last dialog choice " + how + " - walks out (owner quiz 06.12, temporary).");
			if (dbg(bot))
			{
				riftDbg(bot, "FOUND inside at " + AiBot.pos(me) + " (" + (hall ? "waiting hall" : "a room") + "), mode " + bot.getGoals().getMode() + ", last choice " + how + " - walking out");
			}
		}
		if (me.isTeleporting() || bot.isEscaping())
		{
			return true;
		}
		if (!hall)
		{
			if ((now - st.lastEscape) < RIFT_ESCAPE_GAP_MS)
			{
				return true;
			}
			st.lastEscape = now;
			st.escapes++;
			final String why = "Dimensional Rift: out of a room to the waiting hall (owner quiz 06.12)";
			final boolean quiet = !me.isInCombat() && !bot.isUnderAttack();
			final boolean scroll = quiet && bot.useEscapeScroll(why);
			if (!scroll)
			{
				bot.teleportToTown(why + " - /unstuck");
			}
			if (dbg(bot))
			{
				riftDbg(bot, "ROOM at " + AiBot.pos(me) + ": " + (scroll ? "Scroll of Escape" : "/unstuck") + " to the waiting hall" + (quiet ? "" : " (something hits me)") + ", escape " + st.escapes);
			}
			return true;
		}
		if (st.toHall)
		{
			final AiMove.Result r = bot.getMove().go(AiSignsRules.RIFT_HALL_X, AiSignsRules.RIFT_HALL_Y, AiSignsRules.RIFT_HALL_Z, 150, "отходит к середине зала Разлома");
			if (r == AiMove.Result.MOVING)
			{
				return true;
			}
			st.toHall = false;
			st.fails = 0;
			if (dbg(bot))
			{
				riftDbg(bot, "HALL SPOT " + (r == AiMove.Result.ARRIVED ? "reached" : "blocked") + " at " + AiBot.pos(me) + " - looking for a Rift Post again");
			}
			return true;
		}
		final Npc post = AiSocial.findNpc(me, RIFT_POST_RANGE, n -> AiSignsRules.riftPost(n.getId()));
		if (post == null)
		{
			riftFail(bot, st, "no Rift Post within " + RIFT_POST_RANGE + " of " + AiBot.pos(me));
			return true;
		}
		if (me.calculateDistance3D(post) > RIFT_TALK_DISTANCE)
		{
			st.clickedAt = 0;
			st.clicks = 0;
			if (bot.getMove().goNpc(post, RIFT_TALK_DISTANCE - 60, "идёт к " + post.getName() + " - выйти из Разлома") == AiMove.Result.BLOCKED)
			{
				riftFail(bot, st, "cannot walk up to " + post.getName() + " at " + AiBot.pos(post));
			}
			return true;
		}
		me.stopMove(null);
		// The window comes async (hook H5, the script's first-talk) - wait for it on the next ticks, like AiSigns' window stops.
		final AiAct.Dialog dialog = st.clickedAt > 0 ? AiAct.dialogSince(bot, st.clickedAt) : null;
		final boolean windowHere = (dialog != null) && (dialog.npcObjectId() == post.getObjectId());
		switch (AiSigns.windowStep(System.currentTimeMillis(), st.clickedAt, st.clicks, windowHere))
		{
			case CLICK:
			{
				AiAct.closeDialog(bot); // An old window is not the answer to this click.
				st.clickedAt = System.currentTimeMillis(); // Before the click: the window may come in the same millisecond.
				st.clicks++;
				final String why = AiAct.click(bot, post);
				if (why != null)
				{
					riftFail(bot, st, "click on " + post.getName() + " refused: " + why);
				}
				return true;
			}
			case WAIT:
			{
				return true;
			}
			case ACT:
			{
				st.tries++;
				st.clickedAt = 0;
				st.clicks = 0;
				final String out = AiAct.choose(bot, AiSignsRules.RIFT_RETURN_LABEL);
				if (!me.isTeleporting() && AiSignsRules.inRift(me.getX(), me.getY(), me.getZ()))
				{
					riftFail(bot, st, post.getName() + " did not take me out: " + out);
					return true;
				}
				AiAct.closeDialog(bot);
				if (dbg(bot))
				{
					riftDbg(bot, "RETURN at " + post.getName() + " (try " + st.tries + "): " + out);
				}
				return true;
			}
			default: // FAIL
			{
				st.tries++;
				riftFail(bot, st, post.getName() + " did not answer (no window after " + AiSigns.WINDOW_CLICKS + " clicks)");
				return true;
			}
		}
	}

	/** Core 06.12 (TEMPORARY until the rift is implemented): one failure at the Rift Post; {@value #RIFT_FAILS} in a row - back to the hall's spot. */
	private static void riftFail(AiBot bot, RiftStay st, String why)
	{
		st.fails++;
		st.clickedAt = 0;
		st.clicks = 0;
		AiAct.closeDialog(bot);
		if (st.fails >= RIFT_FAILS)
		{
			st.toHall = true;
		}
		if (dbg(bot))
		{
			riftDbg(bot, "FAIL " + st.fails + "/" + RIFT_FAILS + ": " + why + (st.toHall ? " - back to the hall's spot " + AiSignsRules.RIFT_HALL_X + "," + AiSignsRules.RIFT_HALL_Y + "," + AiSignsRules.RIFT_HALL_Z + ", then the post again" : " - again"));
		}
	}
}
