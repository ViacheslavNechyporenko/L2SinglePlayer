/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 04.12 (user quiz 04.12, round 3-4: "the fights over a place became too blunt"): the rounds of a fight over a place, the fallen
 * the end of the feud (the fallen gathering their people to come back - AiFeudMuster). Decision file - getters of the core,
 * World.getPlayer; the fight by AiRival / AiCombat, giving way by AiConflict.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * A fight over a place as a feud of rounds (ARCHITECTURE 18zz2; user quiz 04.12). A feud starts with a dispute over monsters
 * (AiRival.attack) or when a bot is killed in the field by players ({@link #onBotKilled}).
 * <ul>
 * <li><b>A round</b> - at most {@value #ROUND_MS} ms; lost by the side with nobody standing within AiRival.FEUD_RANGE of the place, or -
 * time up - by the side with more deaths in it; equal - a draw that does not count. A side away (gathering) - the round waits, the next
 * one starts when both stand at the place again.</li>
 * <li><b>The fallen</b> ({@link AiFeudMuster}) - back on its feet far from the place: one enemy and not weaker - it comes back alone;
 * else it calls its party and free clanmates, they gather where it stands, buff and set off together. Nobody to call against a group -
 * the side gives way.</li>
 * <li><b>The end</b> ({@link #finish}) - {@value #LOST_IN_A_ROW} rounds lost in a row: the losers leave the place for an hour, the
 * winners stay; {@value #NO_WINNER_MS} ms of fighting without a round's winner - a draw; the whole feud {@value #FEUD_MS} ms (both sides
 * Lv 70+ with A / S weapons: {@value #FREE_MIN_MS} - {@value #FREE_MAX_MS} ms at random). After a draw or the time limit the side with
 * more losses leaves, equal - the side that came to the place.</li>
 * </ul>
 */
final class AiFeud
{
	private static final Logger LOGGER = Logger.getLogger(AiFeud.class.getName());

	/** A round lasts this long at most. */
	static final long ROUND_MS = 5 * 60_000L;
	/** This long of fighting without a round's winner - a draw, the feud is over. */
	static final long NO_WINNER_MS = 10 * 60_000L;
	/** The whole feud lasts this long at most ... */
	static final long FEUD_MS = 20 * 60_000L;
	/** ... both sides Lv 70+ with A / S weapons (AiConflict.freeSide): random in [FREE_MIN_MS, FREE_MAX_MS]. */
	static final long FREE_MIN_MS = 20 * 60_000L;
	static final long FREE_MAX_MS = 60 * 60_000L;
	/** This many rounds lost in a row - the side leaves the place. */
	static final int LOST_IN_A_ROW = 2;
	/** Between rounds one side stands at the place and the other one is not coming back for this long - it left the place. */
	static final long LEFT_MS = 3 * 60_000L;
	/** The players around the victim hitting it are its offenders too. */
	static final int OFFENDER_RANGE = 1500;

	/** What a round's watch decided. */
	static final int NONE = 0;
	static final int DRAW = -1;
	static final int GONE = -2;

	private AiFeud()
	{
	}

	private static String key(String name)
	{
		return name == null ? "" : name.toLowerCase(Locale.ROOT);
	}

	private static AiBot botOf(String name)
	{
		final Player p = World.getPlayer(name);
		final AiBot b = p == null ? null : AiBotManager.getInstance().getBot(p.getName());
		return (b != null) && (b.getPlayer() == p) ? b : null;
	}

	private static void dbg(AiBot bot, String text)
	{
		if ((bot != null) && AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "PVP", text);
		}
	}

	private static void dbgAll(AiRival.Feud f, String text)
	{
		for (String n : f.a)
		{
			dbg(botOf(n), text);
		}
		for (String n : f.b)
		{
			dbg(botOf(n), text);
		}
	}

	// ---------------------------------------------------------------- pure (harness)

	/**
	 * The round's watch: 1 - side a lost it, 2 - side b, {@link #NONE} - goes on, {@link #DRAW} - time up with equal deaths (does not
	 * count), {@link #GONE} - nobody of either side stands at the place and the deaths are equal (the round waits for them).
	 */
	static int roundLoser(int standingA, int standingB, int deathsA, int deathsB, boolean timeUp)
	{
		if ((standingA == 0) && (standingB == 0))
		{
			return deathsA > deathsB ? 1 : deathsB > deathsA ? 2 : GONE;
		}
		if (standingA == 0)
		{
			return 1;
		}
		if (standingB == 0)
		{
			return 2;
		}
		if (!timeUp)
		{
			return NONE;
		}
		return deathsA > deathsB ? 1 : deathsB > deathsA ? 2 : DRAW;
	}

	/** The lost rounds in a row after a decided round: {side, count}. */
	static int[] streakAfter(int side, int count, int loser)
	{
		return loser == side ? new int[]
		{
			side,
			count + 1
		} : new int[]
		{
			loser,
			1
		};
	}

	/** The feud's end by a draw: {@value #NO_WINNER_MS} ms of fighting since {@code drawSince} (0 - between rounds, never). */
	static boolean drawOver(long drawSince, long now)
	{
		return (drawSince > 0) && ((now - drawSince) >= NO_WINNER_MS);
	}

	/** The whole feud's length: {@value #FEUD_MS}; both sides strong - random by {@code roll} in [0, 1). */
	static long feudMs(boolean bothFree, double roll)
	{
		return bothFree ? FREE_MIN_MS + (long) ((FREE_MAX_MS - FREE_MIN_MS) * Math.max(0, Math.min(1, roll))) : FEUD_MS;
	}

	/** Who leaves after a draw / the time limit: more losses; equal - {@code newcomer} (the side that came). */
	static int leaver(int lossesA, int lossesB, int newcomer)
	{
		return lossesA > lossesB ? 1 : lossesB > lossesA ? 2 : newcomer;
	}


	// ---------------------------------------------------------------- a bot killed in the field

	/**
	 * AiBotManager death listener (before the clan's revenge squad and AiConflict): a bot killed by players in the field outside a feud -
	 * a feud starts at the place of its death, round 1 is that fight. Not: a siege, a raid, the festival, the olympiad, a duel or an event,
	 * a war both ways, a cursed weapon's holder, a red victim (it washes the karma), a live player's party (he decides), a side it gave way
	 * to (the truce), a fighter already in another feud.
	 */
	static void onBotKilled(AiBot victim, Player killer)
	{
		final Player me = victim == null ? null : victim.getPlayer();
		if ((me == null) || (killer == null) || (killer == me) || (AiRival.feudOf(me) != null) || (AiRival.feudOf(killer) != null) || AiRival.sameSide(me, killer))
		{
			return;
		}
		if (AiSiege.busy(victim) || AiRaid.busy(victim) || AiFestival.busy(victim) || me.isInOlympiadMode() || me.isOnEvent() || me.isInDuel() || killer.isCursedWeaponEquipped() || me.isCursedWeaponEquipped() || (me.getKarma() > 0) || AiCraftLab.isLab(victim.getName()) || AiCompanion.serving(victim))
		{
			return; // Companion (09.12, owner quiz): on service she starts no feud over a place.
		}
		if (me.isInsideZone(ZoneId.PVP) || me.isInsideZone(ZoneId.SIEGE) || ((me.getClan() != null) && (killer.getClan() != null) && AiClanCore.mutualWar(me.getClan(), killer.getClan())))
		{
			return;
		}
		if ((me.isInParty() && ((me.getParty().getLeader() == null) || (AiBotManager.getInstance().getBot(me.getParty().getLeader().getName()) == null))) || AiConflict.yields(victim, killer))
		{
			return;
		}
		final Set<String> a = ConcurrentHashMap.newKeySet();
		final Set<String> b = ConcurrentHashMap.newKeySet();
		for (String n : AiRival.sideOf(me))
		{
			final Player p = World.getPlayer(n);
			if ((p == null) || (AiRival.feudOf(p) == null))
			{
				a.add(n);
			}
		}
		for (String n : AiRival.sideOf(killer))
		{
			final Player p = World.getPlayer(n);
			if ((p == null) || ((AiRival.feudOf(p) == null) && (p == killer || (p.calculateDistance2D(me) <= OFFENDER_RANGE))))
			{
				b.add(n);
			}
		}
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, OFFENDER_RANGE))
		{
			if (!p.isDead() && (p.getTarget() == me) && (p.isAttackingNow() || p.isCastingNow()) && !AiRival.sameSide(me, p) && (AiRival.feudOf(p) == null))
			{
				b.add(key(p.getName())); // Hitting the victim together with the killer.
			}
		}
		b.removeAll(a);
		if (b.isEmpty())
		{
			return;
		}
		final AiRival.Feud f = new AiRival.Feud(a, b, victim.getHunt().currentZone(), me.getX(), me.getY(), me.getZ());
		f.newcomer = 2; // The killers came to where the victim hunted.
		f.maxMs = feudMs(AiConflict.freeSide(me) && AiConflict.freeSide(killer), Rnd.nextDouble());
		AiRival.register(f);
		AiConflict.feudStarted(a, killer);
		AiConflict.feudStarted(b, me);
		final String place = victim.placeName();
		victim.event("pvp", "убит" + victim.getPersona().g("", "а") + " " + killer.getName() + (b.size() > 1 ? " с его людьми (" + b.size() + ")" : "") + " - вражда за место" + (place.isEmpty() ? "" : " у " + place) + ", вернусь");
		AiChronicle.note(victim.getName(), killer.getName() + " убил " + victim.getName() + (place.isEmpty() ? "" : " у " + place) + " - между ними вражда за место", 2);
		dbgAll(f, "FEUD STARTED by the death of " + victim.getName() + " from " + killer.getName() + ": " + a + " vs " + b + " at " + (f.zone == null ? AiRoutes.areaName(f.x, f.y) : f.zone.name()) + ", " + (f.maxMs / 60_000) + " min at most");
		if (standing(f, a) > 0)
		{
			// Its party is at the place - it answers at once (round 1 goes on); the fallen comes back to them.
			AiRival.rally(f, a, b, "мстит за " + victim.getName() + " прямо на месте");
			AiRival.rally(f, b, a, "отбивается от отряда " + victim.getName());
		}
	}

	// ---------------------------------------------------------------- deaths and rounds (AiRival)

	/** A fighter of the feud fell (AiRival.onPlayerKilled): the counts; a bot waits to come back. */
	static void onDeath(AiRival.Feud f, Player victim)
	{
		final int i = f.index(victim.getName());
		if (i == 0)
		{
			return;
		}
		(i == 1 ? f.deathsA : f.deathsB).incrementAndGet();
		if (f.roundStart > 0)
		{
			(i == 1 ? f.roundDeathsA : f.roundDeathsB).incrementAndGet();
		}
		final String k = key(victim.getName());
		if (botOf(victim.getName()) != null)
		{
			f.fallen.add(k);
		}
		final AiFeudMuster.Muster m = f.muster(i);
		if (m != null)
		{
			m.members.remove(k);
		}
		f.lastWatch = 0;
		watch(f, System.currentTimeMillis());
	}

	/** Fighters of {@code side} on their feet at the place. */
	private static int standing(AiRival.Feud f, Set<String> side)
	{
		int n = 0;
		for (String name : side)
		{
			final Player p = World.getPlayer(name);
			if ((p != null) && !p.isDead() && !p.isInsideZone(ZoneId.PEACE) && (Math.hypot(p.getX() - f.x, p.getY() - f.y) <= AiRival.FEUD_RANGE))
			{
				n++;
			}
		}
		return n;
	}

	/** Somebody of side {@code index} is coming back: a gathering runs, or a fallen bot has not come back yet. */
	private static boolean coming(AiRival.Feud f, int index)
	{
		final AiFeudMuster.Muster m = f.muster(index);
		if ((m != null) && !m.members.isEmpty())
		{
			return true;
		}
		for (String n : f.fallen)
		{
			if (f.index(n) == index)
			{
				return true;
			}
		}
		return false;
	}

	/** Every few seconds by any fighter's AiRival.tick: the round, the draw, the limits. */
	static void watch(AiRival.Feud f, long now)
	{
		synchronized (f)
		{
			if (f.over || ((now - f.lastWatch) < 1000))
			{
				return;
			}
			f.lastWatch = now;
			if ((now - f.started) >= f.maxMs)
			{
				finish(f, 0, "вражда длится " + (f.maxMs / 60_000) + " мин - пора расходиться");
				return;
			}
			final int sa = standing(f, f.a);
			final int sb = standing(f, f.b);
			if (f.roundStart == 0)
			{
				if ((sa > 0) && (sb > 0))
				{
					startRound(f, now);
					return;
				}
				final int away = (sa > 0) && (sb == 0) ? 2 : (sb > 0) && (sa == 0) ? 1 : 0;
				if ((away == 0) || coming(f, away))
				{
					f.aloneSince = 0;
				}
				else if (f.aloneSince == 0)
				{
					f.aloneSince = now;
				}
				else if ((now - f.aloneSince) >= LEFT_MS)
				{
					finish(f, away, "ушли с места и не вернулись");
				}
				return;
			}
			final int loser = roundLoser(sa, sb, f.roundDeathsA.get(), f.roundDeathsB.get(), (now - f.roundStart) >= ROUND_MS);
			if (loser == NONE)
			{
				if (drawOver(f.drawSince, now))
				{
					finish(f, 0, (NO_WINNER_MS / 60_000) + " мин боя без победителя - ничья");
				}
				return;
			}
			if ((loser == DRAW) || (loser == GONE))
			{
				dbgAll(f, "FEUD ROUND " + (f.rounds + 1) + (loser == DRAW ? " - a draw (deaths " + f.roundDeathsA.get() + ":" + f.roundDeathsB.get() + "), does not count" : " - nobody stands at the place, the round waits"));
				if (drawOver(f.drawSince, now))
				{
					finish(f, 0, (NO_WINNER_MS / 60_000) + " мин боя без победителя - ничья");
					return;
				}
				f.roundDeathsA.set(0);
				f.roundDeathsB.set(0);
				f.roundStart = loser == DRAW ? now : 0;
				return;
			}
			f.rounds++;
			final int[] st = streakAfter(f.streakSide, f.streak, loser);
			f.streakSide = st[0];
			f.streak = st[1];
			final Set<String> lost = f.side(loser);
			dbgAll(f, "FEUD ROUND " + f.rounds + " lost by " + lost + " (standing " + sa + ":" + sb + ", deaths in it " + f.roundDeathsA.get() + ":" + f.roundDeathsB.get() + ", in all " + f.deathsA.get() + ":" + f.deathsB.get() + ") - " + f.streak + " in a row");
			if (f.streak >= LOST_IN_A_ROW)
			{
				finish(f, loser, "проиграли " + f.streak + " раунда подряд");
				return;
			}
			f.drawSince = 0;
			f.roundDeathsA.set(0);
			f.roundDeathsB.set(0);
			if ((sa > 0) && (sb > 0))
			{
				startRound(f, now); // Decided by the deaths, both still there - the next round at once.
			}
			else
			{
				f.roundStart = 0; // The losers are down / away - the round waits for them to come back.
				f.aloneSince = 0;
			}
		}
	}

	private static void startRound(AiRival.Feud f, long now)
	{
		f.roundStart = now;
		f.roundDeathsA.set(0);
		f.roundDeathsB.set(0);
		if (f.drawSince == 0)
		{
			f.drawSince = now;
		}
		f.aloneSince = 0;
		dbgAll(f, "FEUD ROUND " + (f.rounds + 1) + " starts: " + f.a + " vs " + f.b + " (" + ((now - f.started) / 60_000) + " of " + (f.maxMs / 60_000) + " min)");
		AiRival.rally(f, f.a, f.b, "новый раунд боя за место");
		AiRival.rally(f, f.b, f.a, "новый раунд боя за место");
	}

	/**
	 * The feud is over: {@code leaver} (1 / 2) leaves the place for an hour and gives way, the other side stays (a truce); 0 - by the
	 * losses ({@link #leaver}).
	 */
	static void finish(AiRival.Feud f, int leaver, String why)
	{
		if (!AiRival.close(f))
		{
			return;
		}
		final int out = leaver != 0 ? leaver : leaver(f.deathsA.get(), f.deathsB.get(), f.newcomer);
		final Set<String> gone = f.side(out);
		final Set<String> stay = f.side(3 - out);
		final Player stayer = AiConflict.anyOnline(stay);
		final Player goner = AiConflict.anyOnline(gone);
		final String place = f.zone == null ? AiRoutes.areaName(f.x, f.y) : f.zone.name();
		for (String n : gone)
		{
			final AiBot b = botOf(n);
			if (b == null)
			{
				continue;
			}
			dbg(b, "FEUD OVER (" + why + "): we leave " + place + " for an hour; losses " + f.deathsA.get() + ":" + f.deathsB.get() + ", rounds " + f.rounds);
			if (stayer != null)
			{
				AiConflict.giveWay(b, stayer, f.zone, "бой за место: " + why);
			}
			else
			{
				b.getHunt().endRevenge();
				if ((f.zone != null) && (f.zone.id() >= 0))
				{
					b.getHunt().avoidPlace(f.zone.id(), System.currentTimeMillis() + AiConflict.AWAY_MS, "бой за место: " + why);
				}
			}
		}
		for (String n : stay)
		{
			final AiBot b = botOf(n);
			if (b == null)
			{
				continue;
			}
			dbg(b, "FEUD OVER (" + why + "): the place " + place + " is ours; losses " + f.deathsA.get() + ":" + f.deathsB.get() + ", rounds " + f.rounds);
			if (goner != null)
			{
				AiConflict.truce(b, goner, "бой за место окончен (" + why + "), место за нами");
			}
			b.getPersona().addChapter(b.getPersona().g("Отстоял", "Отстояла") + " охотничьи угодья у " + place + " в долгой вражде.");
		}
		final AiBot speaker = botOf(stayer == null ? "" : stayer.getName());
		if (speaker != null)
		{
			AiChronicle.note(speaker.getName(), "Вражда за " + place + " окончена: " + why + " - место осталось за " + String.join(", ", stay), 2);
		}
		LOGGER.info("AiFeud: the feud over " + place + " is over (" + why + "): " + gone + " leave, " + stay + " stay; losses " + f.deathsA.get() + ":" + f.deathsB.get() + ", rounds " + f.rounds + ", " + ((System.currentTimeMillis() - f.started) / 60_000) + " min.");
	}
}
