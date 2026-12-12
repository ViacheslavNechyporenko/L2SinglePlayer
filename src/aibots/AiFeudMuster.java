/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 04.12 (user quiz 04.12, round 3: "killed by a group - first it calls its party, they buff and fly together to kill that group"):
 * the fallen of a fight over a place gather their party and free clanmates, buff and go back. Decision file with the bot's own moves -
 * getters of the core, World.getPlayer; the walk by AiClanDuty.travel (AiJourney), the buffs by AiCombat.partyBuff (the party buffer)
 * and AiBuffs.shopForFight, the fight by AiRival.fightWhenFree; the rounds and the end - AiFeud.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * The way back to a fight over a place (ARCHITECTURE 18zz2; user quiz 04.12).
 * <ul>
 * <li><b>Who comes</b> ({@link #call}) - a fallen fighter of the feud back on its feet far from the place: one enemy there and not
 * weaker by {@value #SOLO_LEVEL_GAP}+ levels - alone; else its party's bots away from the place and free clanmates (no party, not busy,
 * at most 5 levels below the strongest enemy; enough to outnumber the enemies by one, at most {@value #CLAN_HELP_MAX}). Nobody to call -
 * its side gives way (AiFeud.finish).</li>
 * <li><b>The gathering</b> - where the fallen stands (its revival town): all there, or {@value #GATHER_MS} ms; the buffs - the party
 * buffer casts (AiCombat.partyBuff), everyone buys what a bot near adds (AiBuffs.shopForFight), {@value #BUFF_MIN_MS} -
 * {@value #BUFF_MAX_MS} ms; then all set off at once (walk, gatekeepers, SoE).</li>
 * <li><b>Back at the place</b> ({@link #arrived}) - it hunts there till the feud ends (AiHunt.revengeAt) and goes at the nearest enemy;
 * the round starts when both sides stand there (AiFeud.watch).</li>
 * </ul>
 */
final class AiFeudMuster
{
	/** A lone fallen comes back alone against one enemy at most this many levels above it. */
	static final int SOLO_LEVEL_GAP = 2;
	/** At most this many free clanmates are called. */
	static final int CLAN_HELP_MAX = 4;
	/** The gathering waits for the called this long at most. */
	static final long GATHER_MS = 5 * 60_000L;
	/** The buffs before setting off: at least / at most. */
	static final long BUFF_MIN_MS = 20_000;
	static final long BUFF_MAX_MS = 90_000;
	/** Within this of the gathering point - gathered. */
	static final int GATHER_NEAR = 700;
	/** Within this of the place - back in the fight. */
	static final int ARRIVE = 900;

	enum Phase
	{
		GATHER,
		BUFF,
		GO
	}

	/** The gathering of one side to come back to the place: the point, who comes, who bought buffs. */
	static final class Muster
	{
		final int x;
		final int y;
		final int z;
		final String caller;
		final String where;
		final long since = System.currentTimeMillis();
		final Set<String> members = ConcurrentHashMap.newKeySet();
		final Set<String> shopped = ConcurrentHashMap.newKeySet();
		volatile Phase phase = Phase.GATHER;
		volatile long buffSince;

		Muster(int x, int y, int z, String caller, String where)
		{
			this.x = x;
			this.y = y;
			this.z = z;
			this.caller = caller;
			this.where = where;
		}
	}

	private AiFeudMuster()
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

	// ---------------------------------------------------------------- pure (harness)

	/** The fallen comes back alone: one enemy, and it is not weaker by {@value #SOLO_LEVEL_GAP}+ levels. */
	static boolean revengeAlone(int enemies, int myLevel, int enemyLevel)
	{
		return (enemies <= 1) && (myLevel >= (enemyLevel - SOLO_LEVEL_GAP));
	}

	/** Free clanmates called: enough to outnumber the enemies by one with the party's bots, at most {@value #CLAN_HELP_MAX}. */
	static int clanHelpers(int enemies, int partyBots)
	{
		return Math.max(0, Math.min(CLAN_HELP_MAX, (enemies + 1) - partyBots));
	}

	/** The gathering's next phase. */
	static Phase nextPhase(Phase phase, boolean allNear, long gatherFor, boolean anyDealing, long buffFor)
	{
		if (phase == Phase.GATHER)
		{
			return allNear || (gatherFor >= GATHER_MS) ? Phase.BUFF : Phase.GATHER;
		}
		if (phase == Phase.BUFF)
		{
			return (buffFor >= BUFF_MAX_MS) || (!anyDealing && (buffFor >= BUFF_MIN_MS)) ? Phase.GO : Phase.BUFF;
		}
		return Phase.GO;
	}

	// ---------------------------------------------------------------- the fallen come back (AiBot tick)

	/**
	 * AiBot.tick: a fallen fighter on its feet far from the place calls its people; a called one gathers, buffs, sets off with them, and
	 * back at the place goes at the nearest enemy.
	 * @return {@code true} while the gathering drives the bot
	 */
	static boolean tick(AiBot bot, Player me)
	{
		if (me.isDead() || me.isTeleporting() || bot.isEscaping())
		{
			return false;
		}
		final AiRival.Feud f = AiRival.feudOf(me);
		final int side = f == null ? 0 : f.index(me.getName());
		if (side == 0)
		{
			return false;
		}
		final String k = key(bot.getName());
		final double toPlace = Math.hypot(me.getX() - f.x, me.getY() - f.y);
		if (f.fallen.contains(k))
		{
			if ((toPlace <= AiRival.FEUD_RANGE) && !me.isInsideZone(ZoneId.PEACE))
			{
				f.fallen.remove(k); // Resurrected on the spot - in the fight again.
			}
			else if (me.getKarma() == 0)
			{
				final Muster m = f.muster(side);
				if ((m == null) || m.members.isEmpty())
				{
					call(bot, me, f, side);
				}
				else
				{
					m.members.add(k); // A gathering of its side runs - it joins (in GO - straight to the place).
				}
			}
		}
		final Muster m = f.muster(side);
		if ((m == null) || !m.members.contains(k))
		{
			return false;
		}
		if ((me.getKarma() > 0) || AiSiege.busy(bot) || AiRaid.busy(bot) || AiFestival.busy(bot) || me.isInOlympiadMode())
		{
			m.members.remove(k); // A red one does not wait in a town (the guards); a siege / raid / the festival holds it.
			return false;
		}
		if (bot.getCombat().isFighting() || bot.getCombat().isFleeing())
		{
			return false; // AiCombat first; the gathering waits.
		}
		advance(f, m);
		bot.setHunting(false);
		switch (m.phase)
		{
			case GATHER:
			{
				final int r = AiClanDuty.travel(bot, me, m.x, m.y, m.z, GATHER_NEAR - 200, "месту сбора (" + m.where + ")");
				if (r < 0)
				{
					m.members.remove(k);
					dbg(bot, "FEUD GATHERING: no way to " + m.where + " - stays out of it");
					return false;
				}
				return true; // On the way, or there - waits for the others.
			}
			case BUFF:
			{
				if ((Math.hypot(me.getX() - m.x, me.getY() - m.y) <= GATHER_NEAR) && m.shopped.add(k))
				{
					final boolean deal = bot.getBuffs().shopForFight(me);
					dbg(bot, "FEUD GATHERING: buffs before going back - " + (deal ? "buys from a bot near" : "nothing to buy here (the party buffer's buffs only)"));
				}
				return true;
			}
			default:
			{
				if (toPlace <= ARRIVE)
				{
					arrived(bot, me, f, side, m, k);
					return false;
				}
				final int r = AiClanDuty.travel(bot, me, f.x, f.y, f.z, ARRIVE - 100, "месту вражды");
				if (r < 0)
				{
					m.members.remove(k);
					f.fallen.remove(k);
					dbg(bot, "FEUD GATHERING: no way back to the place - stays out of it");
					return false;
				}
				if (r > 0)
				{
					arrived(bot, me, f, side, m, k);
					return false;
				}
				return true;
			}
		}
	}

	/** Back at the place: it hunts there till the feud ends, the nearest enemy first. */
	private static void arrived(AiBot bot, Player me, AiRival.Feud f, int side, Muster m, String k)
	{
		m.members.remove(k);
		f.fallen.remove(k);
		if (m.members.isEmpty() && (f.muster(side) == m))
		{
			f.muster(side, null);
		}
		bot.getHunt().revengeAt(f.zone, f.x, f.y, f.z, f.started + f.maxMs);
		Player best = null;
		for (String n : f.side(3 - side))
		{
			final Player e = World.getPlayer(n);
			if ((e != null) && !e.isDead() && !e.isInsideZone(ZoneId.PEACE) && (me.calculateDistance2D(e) <= AiRival.FEUD_RANGE) && ((best == null) || (me.calculateDistance2D(e) < me.calculateDistance2D(best))))
			{
				best = e;
			}
		}
		dbg(bot, "FEUD: back at the place" + (best == null ? " - no enemy in sight, hunts here" : " - goes at " + best.getName()));
		if (best != null)
		{
			bot.getRival().fightWhenFree(best, "вернулся отомстить " + best.getName() + " за бой за место");
		}
	}

	/** The gathering's phase moves on (any member's tick; once per tick of each). */
	private static void advance(AiRival.Feud f, Muster m)
	{
		synchronized (m)
		{
			final long now = System.currentTimeMillis();
			boolean allNear = true;
			boolean dealing = false;
			for (String n : m.members)
			{
				final AiBot b = botOf(n);
				final Player p = b == null ? null : b.getPlayer();
				if ((p == null) || p.isDead() || (AiRival.feudOf(p) != f))
				{
					m.members.remove(n);
					continue;
				}
				allNear &= Math.hypot(p.getX() - m.x, p.getY() - m.y) <= GATHER_NEAR;
				dealing |= b.getBuffs().isDealing();
			}
			final Phase next = nextPhase(m.phase, allNear, now - m.since, dealing, m.buffSince == 0 ? 0 : now - m.buffSince);
			if (next == m.phase)
			{
				return;
			}
			m.phase = next;
			final AiBot caller = botOf(m.caller);
			final Player cp = caller == null ? null : caller.getPlayer();
			if (next == Phase.BUFF)
			{
				m.buffSince = now;
				dbg(caller, "FEUD GATHERING at " + m.where + ": " + (allNear ? "all here" : "time up") + " - " + m.members + ", buffs");
				if ((cp != null) && cp.isInParty())
				{
					AiSocial.say(cp, ChatType.PARTY, pick("Все в сборе - бафаемся и выходим.", "Бафы, банки - и вперёд.", "Собрались. Обновите бафы, сейчас идём."));
				}
			}
			else if (next == Phase.GO)
			{
				dbg(caller, "FEUD GATHERING: sets off back to the place - " + m.members);
				if ((cp != null) && cp.isInParty())
				{
					AiSocial.say(cp, ChatType.PARTY, pick("Вперёд! Вернём своё.", "Выходим. Держимся вместе.", "Пошли - они нас не ждут."));
				}
			}
		}
	}

	/**
	 * The fallen calls its people (user quiz 04.12): one enemy at the place and it is not weaker - alone; else its party's bots and free
	 * clanmates; nobody to call - the side gives way.
	 */
	private static void call(AiBot bot, Player me, AiRival.Feud f, int side)
	{
		final Set<String> enemySide = f.side(3 - side);
		int enemies = 0;
		int enemyLevel = 0;
		for (String n : enemySide)
		{
			final Player e = World.getPlayer(n);
			if ((e != null) && !e.isDead() && (Math.hypot(e.getX() - f.x, e.getY() - f.y) <= AiRival.FEUD_RANGE))
			{
				enemies++;
				enemyLevel = Math.max(enemyLevel, e.getLevel());
			}
		}
		if (enemies == 0)
		{
			for (String n : enemySide)
			{
				final Player e = World.getPlayer(n);
				if (e != null)
				{
					enemies++;
					enemyLevel = Math.max(enemyLevel, e.getLevel());
				}
			}
		}
		enemies = Math.max(1, enemies);
		final String where = me.isInsideZone(ZoneId.PEACE) ? AiRoutes.areaName(me.getX(), me.getY()) : bot.placeName();
		final Muster m = new Muster(me.getX(), me.getY(), me.getZ(), bot.getName(), where.isEmpty() ? "здесь" : where);
		m.members.add(key(bot.getName()));
		final boolean alone = revengeAlone(enemies, me.getLevel(), enemyLevel);
		int clan = 0;
		if (!alone)
		{
			for (String n : f.side(side))
			{
				final AiBot b = botOf(n);
				final Player p = b == null ? null : b.getPlayer();
				// Those still at the place fight there (they are in the round); the ones away - in town, back from the dead - come.
				if ((b != null) && (b != bot) && free(b, p) && ((Math.hypot(p.getX() - f.x, p.getY() - f.y) > AiRival.FEUD_RANGE) || p.isInsideZone(ZoneId.PEACE)))
				{
					m.members.add(key(n));
				}
			}
			final int want = clanHelpers(enemies, m.members.size());
			if ((want > 0) && (me.getClan() != null))
			{
				final List<AiBot> mates = new ArrayList<>();
				for (AiBot b : AiClan.bots(me.getClan()))
				{
					final Player p = b.getPlayer();
					if ((b != bot) && free(b, p) && !p.isInParty() && (AiMeet.of(b) == null) && (AiClanDuty.of(b) == null) && (AiRival.feudOf(p) == null) && (p.getLevel() >= (enemyLevel - 5)) && ((AiConflict.anyOnline(enemySide) == null) || !AiConflict.yields(b, AiConflict.anyOnline(enemySide))))
					{
						mates.add(b);
					}
				}
				mates.sort(Comparator.comparingDouble(b -> b.getPlayer().calculateDistance2D(me)));
				for (AiBot b : mates)
				{
					if (clan >= want)
					{
						break;
					}
					AiRival.enlist(f, side, b.getName());
					if (f.index(b.getName()) == side)
					{
						m.members.add(key(b.getName()));
						b.event("clan", me.getName() + " зовёт на помощь: вражда за место у " + (f.zone == null ? AiRoutes.areaName(f.x, f.y) : f.zone.name()) + " - иду");
						clan++;
					}
				}
			}
			if (m.members.size() == 1)
			{
				dbg(bot, "FEUD: fell, " + enemies + " enemies (Lv up to " + enemyLevel + ") and nobody to call - gives way");
				AiFeud.finish(f, side, "некого позвать на помощь против " + (enemies > 1 ? "группы" : "сильного врага"));
				return;
			}
		}
		f.muster(side, m);
		bot.setHunting(false);
		final String target = String.join(", ", enemySide);
		bot.event("pvp", alone ? "иду мстить " + target + " в одиночку" : "собираю своих в " + m.where + " - бафаемся и идём мстить " + target);
		dbg(bot, "FEUD: fell, " + enemies + " enemies (Lv up to " + enemyLevel + ") - " + (alone ? "comes back alone" : "calls " + m.members + " (" + clan + " of the clan) to " + m.where));
		if (!alone)
		{
			final String line = pick("Нас разбили у " + (f.zone == null ? "места охоты" : f.zone.name()) + ". Собираемся в " + m.where + " - бафаемся и идём мстить!", "Все ко мне в " + m.where + "! Бафаемся и возвращаемся - отомстим " + target + ".", "Сбор в " + m.where + ". Вернём своё место!");
			if (me.isInParty())
			{
				AiSocial.say(me, ChatType.PARTY, line);
			}
			if (clan > 0)
			{
				AiSocial.say(me, ChatType.CLAN, line);
			}
		}
	}

	/** Free to come: alive, in the game, not held by a siege / raid / the festival / a cursed weapon's hunt, white. */
	private static boolean free(AiBot b, Player p)
	{
		return (p != null) && b.isSpawned() && !p.isDead() && !p.isTeleporting() && !b.isEscaping() && (p.getKarma() == 0) && !p.isCursedWeaponEquipped() && !p.isInOlympiadMode() && !p.isOnEvent() && !AiSiege.busy(b) && !AiRaid.busy(b) && !AiFestival.busy(b) && !AiCursed.hunting(b) && !AiCraftLab.isLab(b.getName()) && !AiCompanion.serving(b); // Companion (09.12, owner quiz): on service she is not mustered.
	}

	private static String pick(String... options)
	{
		return options[Rnd.get(options.length)];
	}
}
