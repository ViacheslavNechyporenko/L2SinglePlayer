/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 17.11c (user quiz 17.11): fights over monsters. Decision file - getters of the core; the fight itself goes through
 * AiCombat (engage, heals, debuffs), parties through AiGroup, hunting places through AiHunt.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Fights over monsters (user quiz 17.11, ARCHITECTURE 18z).
 * <ul>
 * <li><b>A taken monster</b> - a monster of the bot's level band ({@value #MOB_LEVEL_BAND}) dies within {@value #SEE_RANGE} of a
 * hunting bot, killed by someone outside its party, clan and alliance (raid bosses and their minions never count - parties agree
 * on them). The party leader decides for its party; a bot in a live player's party never starts one.</li>
 * <li><b>The chance</b> - after 1-2 taken monsters (within {@value #STEAL_WINDOW_MS} ms of each other) {@value #CHANCE_BASE} per
 * monster, +{@value #CHANCE_STEP} for every further one, at most {@value #CHANCE_MAX_LOW} below Lv {@value #HIGH_LEVEL} and
 * {@value #CHANCE_MAX_HIGH} from it. Not against someone {@value #LEVEL_GAP}+ levels stronger.</li>
 * <li><b>The warning</b> - first a warning in the open chat. A bot (its leader) answers by courage: leaves the place for an hour, or
 * refuses - then the warner threatens and attacks. A live player is attacked when he takes another monster after the warning.</li>
 * <li><b>The fight</b> - both sides at once: every bot first finishes the monsters already on it (at most
 * {@value #FINISH_MOBS_MS} ms), then fights the nearest enemy of the other side; when one falls, the next one. No running away
 * unless the enemy is {@value #LEVEL_GAP}+ levels stronger. Healers keep the party above half HP, Warcryers / Overlords the CP,
 * supports debuff while nobody of theirs is in mortal danger (AiCombat). Karma as in L2 (the core: the first hit flags).</li>
 * <li><b>The rounds and the end</b> (Core 04.12, user quiz 04.12 - {@link AiFeud}): a round lasts 5 min at most and is lost by the
 * side with more deaths in it or with nobody standing at the place; the fallen come back with their party and free clanmates (gathered
 * and buffed in town); 2 rounds lost in a row - the place is left for an hour; 10 min without a round's winner - a draw; the whole feud
 * 20 min (both sides Lv 70+ with A / S - 20-60 at random), then the side with more losses leaves, equal - the one that came.</li>
 * </ul>
 */
final class AiRival
{
	static final int SEE_RANGE = 1200;
	/** ADR-0123 (user 25.12): the one threatened comes this close to the warner to answer. */
	static final int ANSWER_RANGE = 600;
	/** ADR-0123: an answer later than this is no answer. */
	private static final long ANSWER_LATE_MS = 60_000;
	static final int MOB_LEVEL_BAND = 6;
	static final long STEAL_WINDOW_MS = 10 * 60_000L;
	static final double CHANCE_BASE = 0.05;
	static final double CHANCE_STEP = 0.01;
	static final double CHANCE_MAX_LOW = 0.20;
	static final double CHANCE_MAX_HIGH = 0.30;
	static final int HIGH_LEVEL = 40;
	static final int LEVEL_GAP = 10;
	/**
	 * ADR-0055 (owner quiz 12.12: "below level 12 they do not divide a place"): the starter grounds are one place for every newcomer -
	 * a bot below this level neither warns nor is warned, and no fight over a place starts with it (log 12.12: Treanne Lv 3 lost the
	 * fight for the gremlins, avoided its only zone and went to town by /unstuck in a loop).
	 */
	static final int PLACE_MIN_LEVEL = 12;
	/** A warned live player who takes another monster within this window is attacked. */
	static final long HUMAN_WARN_MS = 10 * 60_000L;
	/** A bot starts a dispute at most this often. */
	static final long DISPUTE_GAP_MS = 10 * 60_000L;
	static final long FINISH_MOBS_MS = 30_000;
	static final int FEUD_RANGE = 3000;
	static final long LOSER_AWAY_MS = 60 * 60_000L;
	static final int PARTY_RANGE = 1500;

	/** One fight over a place: two sides (lower-case names), the place. */
	static final class Feud
	{
		final Set<String> a;
		final Set<String> b;
		final AiData.Zone zone;
		final int x;
		final int y;
		final int z;
		final long started = System.currentTimeMillis();
		volatile boolean over;
		/** Core 30.11: the deaths of each side in this fight (a fight nobody won - the side with more of them leaves). */
		final AtomicInteger deathsA = new AtomicInteger();
		final AtomicInteger deathsB = new AtomicInteger();
		/** Core 04.12: the side that came to the place - 1 (a) or 2 (b); it leaves on equal losses (user quiz 04.12). */
		volatile int newcomer = 2;
		/** Core 04.12: the whole feud lasts this long at most ({@link AiFeud#feudMs}). */
		volatile long maxMs = AiFeud.FEUD_MS;
		/** Core 04.12: the running round started at; 0 - between rounds (a side is away, gathering to come back). */
		volatile long roundStart = started;
		final AtomicInteger roundDeathsA = new AtomicInteger();
		final AtomicInteger roundDeathsB = new AtomicInteger();
		/** Core 04.12: the fight without a round's winner is counted from here; 0 - between rounds. */
		volatile long drawSince = started;
		/** Core 04.12: the side (1 / 2, 0 - none) that lost the last decided rounds in a row, and how many. */
		volatile int streakSide;
		volatile int streak;
		volatile int rounds;
		volatile long lastWatch;
		/** Core 04.12: between rounds one side stands at the place alone since (the other one is not coming back). */
		volatile long aloneSince;
		/** Core 04.12: the bots of this feud that fell and have not come back to the place yet (lower-case names). */
		final Set<String> fallen = ConcurrentHashMap.newKeySet();
		/** Core 04.12: the gathering of each side to come back (null - none). */
		volatile AiFeudMuster.Muster musterA;
		volatile AiFeudMuster.Muster musterB;

		Feud(Set<String> a, Set<String> b, AiData.Zone zone, int x, int y, int z)
		{
			this.a = a;
			this.b = b;
			this.zone = zone;
			this.x = x;
			this.y = y;
			this.z = z;
		}

		Set<String> sideOf(String name)
		{
			final String k = key(name);
			return a.contains(k) ? a : b.contains(k) ? b : null;
		}

		Set<String> otherSide(String name)
		{
			final String k = key(name);
			return a.contains(k) ? b : b.contains(k) ? a : null;
		}

		/** Core 04.12: 1 - {@code name} fights on side a, 2 - on side b, 0 - not in this feud. */
		int index(String name)
		{
			final String k = key(name);
			return a.contains(k) ? 1 : b.contains(k) ? 2 : 0;
		}

		Set<String> side(int index)
		{
			return index == 1 ? a : b;
		}

		AiFeudMuster.Muster muster(int index)
		{
			return index == 1 ? musterA : musterB;
		}

		void muster(int index, AiFeudMuster.Muster m)
		{
			if (index == 1)
			{
				musterA = m;
			}
			else
			{
				musterB = m;
			}
		}
	}

	/** Lower-case name -> its running fight. */
	/** Core 18.11: below this courage a bot outnumbered by the other side does not start a dispute (see {@link #outnumbered}). */
	private static final double OUTNUMBERED_COURAGE = 0.45;
	private static final Map<String, Feud> FEUDS = new ConcurrentHashMap<>();

	private record Steals(int count, long first, long last)
	{
	}

	private final AiBot _bot;
	private final Map<String, Steals> _steals = new ConcurrentHashMap<>();
	private String _warned;
	private long _warnedAt;
	private boolean _warnedHuman;
	private volatile long _lastDispute;
	private volatile Player _pending;
	private volatile String _pendingReason;
	private volatile long _pendingSince;

	AiRival(AiBot bot)
	{
		_bot = bot;
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String text)
	{
		AiDebugLog.log(_bot.getName(), "PVP", text);
	}

	static String key(String name)
	{
		return name == null ? "" : name.toLowerCase(Locale.ROOT);
	}

	private static AiBot botOf(Player p)
	{
		return p == null ? null : AiBotManager.getInstance().getBot(p.getName());
	}

	// ---------------------------------------------------------------- sides

	/** Party, clan or alliance - never rivals. */
	static boolean sameSide(Player a, Player b)
	{
		if ((a.getParty() != null) && (a.getParty() == b.getParty()))
		{
			return true;
		}
		if ((a.getClanId() > 0) && (a.getClanId() == b.getClanId()))
		{
			return true;
		}
		return (a.getAllyId() > 0) && (a.getAllyId() == b.getAllyId());
	}

	/** The player and his party members (lower-case names). */
	static Set<String> sideOf(Player p)
	{
		final Set<String> side = new HashSet<>();
		if (p.getParty() != null)
		{
			for (Player m : p.getParty().getMembers())
			{
				side.add(key(m.getName()));
			}
		}
		side.add(key(p.getName()));
		return side;
	}

	static Feud feudOf(Player p)
	{
		final Feud f = p == null ? null : FEUDS.get(key(p.getName()));
		return (f == null) || f.over ? null : f;
	}

	/** {@code a} and {@code b} fight on the two sides of one fight over a place. */
	static boolean enemies(Player a, Player b)
	{
		final Feud f = feudOf(a);
		final Set<String> other = f == null ? null : f.otherSide(a.getName());
		return (other != null) && other.contains(key(b.getName()));
	}

	/** Core 04.12: a new feud is known to all its fighters. */
	static void register(Feud f)
	{
		for (String n : f.a)
		{
			FEUDS.put(n, f);
		}
		for (String n : f.b)
		{
			FEUDS.put(n, f);
		}
	}

	/** Core 04.12: a clanmate called by the fallen joins side {@code index} of the feud (AiFeud). */
	static void enlist(Feud f, int index, String name)
	{
		final String k = key(name);
		if (f.over || (f.index(k) != 0) || (FEUDS.get(k) != null))
		{
			return;
		}
		f.side(index).add(k);
		FEUDS.put(k, f);
	}

	/** A party mate who came later joins the side of its friend. */
	static void join(Player me, Player friend)
	{
		final Feud f = feudOf(friend);
		final Set<String> side = f == null ? null : f.sideOf(friend.getName());
		if ((side != null) && (f.otherSide(me.getName()) == null))
		{
			side.add(key(me.getName()));
			FEUDS.put(key(me.getName()), f);
		}
	}

	/** The nearest standing enemy of the other side within {@value #FEUD_RANGE}, or {@code null}. */
	static Player nextEnemy(Player me)
	{
		final Feud f = feudOf(me);
		final Set<String> other = f == null ? null : f.otherSide(me.getName());
		if (other == null)
		{
			return null;
		}
		Player best = null;
		for (String n : other)
		{
			final Player e = World.getPlayer(n);
			if ((e != null) && !e.isDead() && !e.isInsideZone(ZoneId.PEACE) && (me.calculateDistance3D(e) <= FEUD_RANGE) && ((best == null) || (me.calculateDistance3D(e) < me.calculateDistance3D(best))))
			{
				best = e;
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- the taken monster (AiBotManager death listener)

	/** A monster died; {@code killer} took it. Every party / lone bot around that hunts monsters of that level counts it once. */
	static void onMobKilled(Attackable mob, Player killer)
	{
		if ((mob == null) || (killer == null) || mob.isRaid() || mob.isRaidMinion() || !(mob instanceof Monster))
		{
			return;
		}
		final Set<AiBot> deciders = new HashSet<>();
		for (Player p : World.getVisibleObjectsInRange(mob, Player.class, SEE_RANGE))
		{
			if ((p == killer) || p.isDead() || sameSide(p, killer))
			{
				continue;
			}
			final AiBot bot = botOf(p);
			if ((bot == null) || AiCompanion.serving(bot))
			{
				continue; // Companion (09.12, owner quiz): on service she takes up no rivalry over a monster.
			}
			AiBot decider = bot;
			if (p.isInParty())
			{
				decider = botOf(p.getParty().getLeader()); // The leader speaks for the party; a live player's party - he decides himself.
			}
			if ((decider != null) && deciders.add(decider))
			{
				decider.getRival().onSteal(killer, mob);
			}
		}
	}

	/** ADR-0055, the rule (pure): both sides of a dispute over a hunting place are of {@value #PLACE_MIN_LEVEL}+. */
	static boolean dividesPlace(int myLevel, int otherLevel)
	{
		return (myLevel >= PLACE_MIN_LEVEL) && (otherLevel >= PLACE_MIN_LEVEL);
	}

	/**
	 * ADR-0055, the rule (pure; owner quiz 12.12: "they quarrel over monsters and try to fight in a peace zone"): a warning, its answer,
	 * the threat and the fight itself - only while neither side stands in a peace zone.
	 */
	static boolean quarrelHere(boolean mePeace, boolean otherPeace)
	{
		return !mePeace && !otherPeace;
	}

	private static boolean quarrel(Player me, Player other)
	{
		return !AiQuestQueue.together(me, other) && quarrelHere(me.isInsideZone(ZoneId.PEACE), other.isInsideZone(ZoneId.PEACE)) && dividesPlace(me.getLevel(), other.getLevel());
	}

	private void onSteal(Player killer, Attackable mob)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || me.isDead() || me.isInsideZone(ZoneId.PEACE) || _bot.getGoals().isOnTrip() || _bot.getCombat().isGroupBusy() || _bot.getCombat().isFighting() || (feudOf(me) != null))
		{
			return;
		}
		if (!dividesPlace(me.getLevel(), killer.getLevel()) || AiQuestQueue.together(me, killer))
		{
			return; // ADR-0055: newcomers share their ground. ADR-0131: so does the queue for a quest monster.
		}
		if ((Math.abs(mob.getLevel() - me.getLevel()) > MOB_LEVEL_BAND) || ((killer.getLevel() - me.getLevel()) >= LEVEL_GAP) || killer.isInsideZone(ZoneId.PEACE))
		{
			return;
		}
		if (AiConflict.yields(_bot, killer))
		{
			return; // Core 30.11 (user quiz 30.11): gave way to that side - no new dispute with it.
		}
		if (!AiConflict.freeSide(me) && AiConflict.tired(_bot, killer))
		{
			AiConflict.wearOut(me, killer, "спор с " + killer.getName() + " за место тянется слишком долго");
			return;
		}
		final long now = System.currentTimeMillis();
		final String side = sideKey(killer);
		if (side.equals(_warned) && ((now - _warnedAt) < HUMAN_WARN_MS))
		{
			if (_warnedHuman && !AiBotManager.getInstance().isBot(killer))
			{
				_warned = null;
				say(me, pick("Я предупреждал" + _bot.getPersona().g("", "а") + ", " + killer.getName() + ". Теперь пеняй на себя!", killer.getName() + ", ты не внял" + " словам - ответишь сталью!"));
				attack(me, killer, "не послушал предупреждения и снова забрал добычу");
			}
			return; // A warned bot answers by itself.
		}
		Steals s = _steals.get(side);
		if ((s == null) || ((now - s.last()) > STEAL_WINDOW_MS))
		{
			s = new Steals(0, now, now);
		}
		s = new Steals(s.count() + 1, s.first(), now);
		_steals.put(side, s);
		final double max = me.getLevel() < HIGH_LEVEL ? CHANCE_MAX_LOW : CHANCE_MAX_HIGH;
		final double chance = Math.min(max, CHANCE_BASE + (Math.max(0, s.count() - 2) * CHANCE_STEP));
		final boolean roll = ((now - _lastDispute) >= DISPUTE_GAP_MS) && (Rnd.nextDouble() < chance);
		if (dbg())
		{
			dbg("monster " + mob.getName() + " Lv" + mob.getLevel() + " taken by " + killer.getName() + " Lv" + killer.getLevel() + " (side " + side + "): " + s.count() + " in " + ((now - s.first()) / 60_000) + " min, chance " + String.format("%.0f%%", chance * 100) + (roll ? " -> WARNS" : ""));
		}
		if (roll)
		{
			_lastDispute = now;
			_steals.remove(side);
			if (AiSignsWalk.givesWay(_bot, me, killer.getName()) || outnumbered(me, killer))
			{
				return; // ADR-1005 (owner 28.12): inside a dungeon a free room is tried first - a quarrel only when every room is taken.
			}
			warn(me, killer, side);
		}
	}

	/**
	 * ADR-0108 (owner quiz 24.12, round 3): the brazen bot strikes the lone upstart who holds the monster it was going for - a bot or a living
	 * player alike - instead of the monster (AiHunt decides by AiHuntPick.strikes). The guards of {@link #onSteal} and: both alone, he is not
	 * stronger, no lab bot, no serving companion, nobody of its own side, neither in another fight over a place; the pause of the disputes is
	 * one for both. The fight - the usual one over a place ({@link #attack}).
	 * @return {@code true} - the fight has started
	 */
	boolean upstart(Player me, Player holder)
	{
		if ((me == null) || (holder == null) || (me == holder) || me.isDead() || holder.isDead() || !quarrel(me, holder))
		{
			return false;
		}
		if (_bot.getGoals().isOnTrip() || _bot.getCombat().isGroupBusy() || _bot.getCombat().isFighting() || (feudOf(me) != null) || (feudOf(holder) != null))
		{
			return false;
		}
		if (me.isInParty() || holder.isInParty() || (holder.getLevel() > me.getLevel()) || AiCombat.own(me, holder))
		{
			return false;
		}
		if (AiCompanion.serving(_bot) || AiCompanion.serving(holder.getName()) || AiCraftLab.isLab(_bot.getName()) || AiCraftLab.isLab(holder.getName()) || AiQuestLab.is(_bot.getName()) || AiQuestLab.is(holder.getName()))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		if (AiConflict.yields(_bot, holder) || (!AiConflict.freeSide(me) && AiConflict.tired(_bot, holder)) || ((now - _lastDispute) < DISPUTE_GAP_MS) || AiSignsWalk.givesWay(_bot, me, holder.getName())) // ADR-1005: inside a dungeon - to a free room first.
		{
			return false;
		}
		_lastDispute = now;
		final String n = holder.getName();
		say(me, pick(n + ", это был мой зверь! Сейчас узнаешь, чья здесь охота.", "Шустро хватаешь чужое, " + n + ". Придётся проучить!", "Нет, " + n + ", сперва разберёмся с тобой, а потом с добычей."));
		if (dbg())
		{
			dbg("UPSTART " + n + " Lv" + holder.getLevel() + " holds the monster I was going for - strikes him, not the monster");
		}
		attack(me, holder, "занял моба, на которого шёл");
		return true;
	}

	/**
	 * Core 18.11 (18.11 run, 00:23: Olein + Norvin - 2 bots - warned a party of 5 off the place, refused, both dead in 3-5 s): the
	 * warner weighs the sides first, the same way the warned side does in {@link #onWarned} - with a big enough party against it and
	 * no heart for a hopeless fight it keeps quiet (the steals are forgotten, the next dispute only after the usual gap).
	 * @return {@code true} - the bot does not start the dispute
	 */
	private boolean outnumbered(Player me, Player killer)
	{
		final int mine = me.isInParty() ? me.getParty().getMemberCount() : 1;
		final int theirs = killer.isInParty() ? killer.getParty().getMemberCount() : 1;
		if (theirs <= mine)
		{
			return false;
		}
		final AiPersona.Traits t = _bot.getPersona().traits();
		final double courage = (t.bravery() * 0.6) + (t.aggression() * 0.3) + (("ORC".equals(_bot.getPersona().race()) ? t.honor() : 0) * 0.3) + ((mine - theirs) * 0.12) + ((me.getLevel() - killer.getLevel()) * 0.04);
		final boolean quiet = courage < OUTNUMBERED_COURAGE;
		if (dbg())
		{
			dbg("would warn " + killer.getName() + " (we " + mine + ", they " + theirs + "): courage " + String.format("%.2f", courage) + (quiet ? " -> too many of them, keeps quiet" : " -> warns anyway"));
		}
		return quiet;
	}

	/** The side of a player: its party leader's name, or its own. */
	private static String sideKey(Player p)
	{
		return key(p.isInParty() && (p.getParty().getLeader() != null) ? p.getParty().getLeader().getName() : p.getName());
	}

	private void warn(Player me, Player killer, String side)
	{
		_warned = side;
		_warnedAt = System.currentTimeMillis();
		_warnedHuman = !AiBotManager.getInstance().isBot(killer);
		final String n = killer.getName();
		say(me, warnLine(n));
		_bot.event("pvp", "предупредил" + _bot.getPersona().g("", "а") + " " + n + ": не отбирай мою добычу");
		if (dbg())
		{
			dbg("WARNING to " + n + (_warnedHuman ? " (player - attacked if he takes another one within " + (HUMAN_WARN_MS / 60_000) + " min)" : " (bot - answers)"));
		}
		if (_warnedHuman)
		{
			return;
		}
		Player answerer = killer;
		if (killer.isInParty() && (killer.getParty().getLeader() != null) && AiBotManager.getInstance().isBot(killer.getParty().getLeader()))
		{
			answerer = killer.getParty().getLeader();
		}
		final AiBot ab = botOf(answerer);
		if (ab != null)
		{
			final Player warner = me;
			ThreadPool.schedule(() -> ab.getRival().answerWarning(warner, killer), 3000 + Rnd.get(3000));
		}
	}

	/** ADR-0123 (user 25.12): comes closer to the warner and answers there; one that cannot come answers from its place. */
	private void answerWarning(Player warner, Player taker)
	{
		final long heard = System.currentTimeMillis();
		AiApproach.start(_bot, warner, ANSWER_RANGE, false, near ->
		{
			if (near || ((System.currentTimeMillis() - heard) < ANSWER_LATE_MS))
			{
				onWarned(warner, taker);
			}
		});
	}

	/** This bot (or its party) was warned off the place: leave it for an hour, or refuse - then the warner attacks. */
	private void onWarned(Player warner, Player taker)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || me.isDead() || (warner == null) || warner.isDead())
		{
			return;
		}
		if (!quarrel(me, warner))
		{
			return; // ADR-0055: one of them is in a peace zone by now (or a newcomer) - no answer, no fight.
		}
		final AiPersona.Traits t = _bot.getPersona().traits();
		final int mine = me.isInParty() ? me.getParty().getMemberCount() : 1;
		final int theirs = warner.isInParty() ? warner.getParty().getMemberCount() : 1;
		final double courage = (t.bravery() * 0.6) + (t.aggression() * 0.3) + (("ORC".equals(_bot.getPersona().race()) ? t.honor() : 0) * 0.3) + ((mine - theirs) * 0.12) + ((me.getLevel() - warner.getLevel()) * 0.04);
		final boolean gaveWay = AiConflict.yields(_bot, warner); // Core 30.11: already gave way to that side - no fight over it again.
		final boolean leaves = (courage < 0.45) || gaveWay;
		if (dbg())
		{
			dbg("WARNED by " + warner.getName() + " (we " + mine + ", they " + theirs + "): courage " + String.format("%.2f", courage) + (gaveWay ? ", gave way to them before" : "") + (leaves ? " -> LEAVES the place for an hour" : " -> REFUSES"));
		}
		if (leaves)
		{
			say(me, pick("Ладно, " + warner.getName() + ", угодья твои. Уходим.", "Не стану лить кровь из-за добычи. Уходим отсюда.", "Будь по-твоему, " + warner.getName() + ". Найдём другое место."));
			final AiData.Zone zone = _bot.getHunt().currentZone();
			if (zone != null)
			{
				_bot.getHunt().avoidPlace(zone.id(), System.currentTimeMillis() + LOSER_AWAY_MS, "уступил" + _bot.getPersona().g("", "а") + " место " + warner.getName());
			}
			_bot.event("pvp", "уступил" + _bot.getPersona().g("", "а") + " место охоты " + warner.getName() + " - ушли на час");
			return;
		}
		say(me, pick("Эти земли ничьи, " + warner.getName() + ". Охочусь, где хочу.", "Попробуй прогони, " + warner.getName() + "!", "Угрозы оставь для гоблинов, " + warner.getName() + "."));
		final AiBot wb = botOf(warner);
		if (wb != null)
		{
			ThreadPool.schedule(() -> wb.getRival().refused(taker), 2500 + Rnd.get(2000));
		}
	}

	/** The warned side refused: the threat, and the fight starts. */
	private void refused(Player taker)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || me.isDead() || (taker == null) || taker.isDead() || !quarrel(me, taker)) // ADR-0055: the warner in a peace zone too.
		{
			return;
		}
		say(me, threatLine(taker.getName()));
		attack(me, taker, "отказался уйти с места охоты");
	}

	/**
	 * The fight over the place starts: both sides at once - every bot of each side runs at the nearest enemy (after finishing the
	 * monsters already on it).
	 */
	void attack(Player me, Player target, String why)
	{
		if (!quarrel(me, target))
		{
			return; // ADR-0055: no fight over a place from / into a peace zone, none with a newcomer.
		}
		final AiData.Zone zone = _bot.getHunt().currentZone();
		final Feud f = new Feud(ConcurrentHashMap.newKeySet(), ConcurrentHashMap.newKeySet(), zone, me.getX(), me.getY(), me.getZ());
		f.a.addAll(sideOf(me));
		f.b.addAll(sideOf(target));
		f.b.removeAll(f.a);
		f.newcomer = 2; // Core 04.12 (user quiz 04.12): the side that took the monsters came to the place.
		f.maxMs = AiFeud.feudMs(AiConflict.freeSide(me) && AiConflict.freeSide(target), Rnd.nextDouble());
		AiConflict.feudStarted(f.a, target); // Core 30.11: the clock of the conflict of both sides.
		AiConflict.feudStarted(f.b, me);
		register(f);
		_bot.event("pvp", "схватка за место охоты с " + target.getName() + ": " + why);
		AiChronicle.note(_bot.getName(), _bot.getName() + _bot.getPersona().g(" сцепился", " сцепилась") + " с " + target.getName() + " за охотничьи угодья" + (_bot.placeName().isEmpty() ? "" : " у " + _bot.placeName()), 2);
		if (dbg())
		{
			dbg("FIGHT OVER THE PLACE with " + target.getName() + " (" + why + "): side " + f.a + " vs " + f.b + ", the feud lasts " + (f.maxMs / 60_000) + " min at most");
		}
		rally(f, f.a, f.b, "бьётся с отрядом " + target.getName() + " за место охоты");
		rally(f, f.b, f.a, "отбивается от " + me.getName() + " - на нас напали за место охоты");
	}

	/** Every bot of {@code side} within reach of the place goes at the nearest one of {@code enemies}. */
	static void rally(Feud f, Set<String> side, Set<String> enemies, String reason)
	{
		for (String n : side)
		{
			final Player p = World.getPlayer(n);
			final AiBot b = botOf(p);
			if ((b == null) || p.isDead() || (Math.hypot(p.getX() - f.x, p.getY() - f.y) > FEUD_RANGE))
			{
				continue;
			}
			Player best = null;
			for (String e : enemies)
			{
				final Player ep = World.getPlayer(e);
				if ((ep != null) && !ep.isDead() && ((best == null) || (p.calculateDistance3D(ep) < p.calculateDistance3D(best))))
				{
					best = ep;
				}
			}
			if (best != null)
			{
				b.getRival().fightWhenFree(best, reason);
			}
		}
	}

	/** Fight {@code enemy} once the monsters already on the bot are dead (at most {@value #FINISH_MOBS_MS} ms). */
	void fightWhenFree(Player enemy, String reason)
	{
		_pending = enemy;
		_pendingReason = reason;
		_pendingSince = System.currentTimeMillis();
	}

	// ---------------------------------------------------------------- every tick (AiBot)

	void tick(Player me)
	{
		final long now = System.currentTimeMillis();
		final Player enemy = _pending;
		if (enemy != null)
		{
			if (me.isDead() || enemy.isDead() || enemy.isInsideZone(ZoneId.PEACE) || me.isInsideZone(ZoneId.PEACE) || (me.calculateDistance3D(enemy) > FEUD_RANGE))
			{
				_pending = null;
			}
			else if (_bot.getCombat().isFighting() && !_bot.getCombat().isFightingMonster())
			{
				_pending = null; // Already in a fight with a player.
			}
			else if (mobsOnMe(me) && ((now - _pendingSince) < FINISH_MOBS_MS))
			{
				return; // The monsters on it first - else they hit its back in the fight.
			}
			else
			{
				_pending = null;
				_bot.getCombat().engageFeud(enemy, _pendingReason);
			}
		}
		final Feud f = feudOf(me);
		if (f != null)
		{
			AiFeud.watch(f, now); // Core 04.12 (user quiz 04.12): the rounds, the limits, the end of the feud.
		}
	}

	/**
	 * Core 03.12 (user quiz 03.12: "the first hit is allowed; no answer and he ran - the fight breaks off, the place is the attacker's"):
	 * {@code me} stopped hitting {@code foe} of its fight over a place - he is white (no flag, no karma). Nobody of his side near the place
	 * is flagged / red any more - the fight is over without karma, and his side gives way (leaves the place for an hour, AiConflict).
	 */
	static void noAnswer(Player me, Player foe)
	{
		final Feud f = feudOf(me);
		if ((f == null) || (foe == null))
		{
			return;
		}
		final Set<String> silent = f.sideOf(foe.getName());
		if ((silent == null) || (silent == f.sideOf(me.getName())))
		{
			return;
		}
		for (String n : silent)
		{
			final Player p = World.getPlayer(n);
			if ((p != null) && !p.isDead() && (Math.hypot(p.getX() - f.x, p.getY() - f.y) <= FEUD_RANGE) && !AiCombat.white(me, p))
			{
				return; // Somebody of that side fights back - the fight goes on.
			}
		}
		final AiBot b = botOf(me);
		if ((b != null) && AiDebugLog.on(b.getName()))
		{
			AiDebugLog.log(b.getName(), "PVP", "FIGHT OVER THE PLACE - no answer: " + silent + " did not fight back (white) - the place is ours, they give way");
		}
		AiFeud.finish(f, silent == f.a ? 1 : 2, "не ответили на удар - место за теми, кто бил");
	}

	private static boolean mobsOnMe(Player me)
	{
		return !World.getVisibleObjectsInRange(me, Monster.class, 900, m -> !m.isDead() && AiBot.onMe(m, me)).isEmpty();
	}

	// ---------------------------------------------------------------- deaths (AiBotManager death listener)

	/** A player of a fight fell (to anyone): the count of the feud and of its round (AiFeud). */
	static void onPlayerKilled(Player victim)
	{
		final Feud f = feudOf(victim);
		if (f != null)
		{
			AiFeud.onDeath(f, victim);
		}
	}

	/**
	 * Core 04.12: the feud is over - nobody of it is in it any more (AiFeud.finish decides who leaves).
	 * @return {@code true} if this call ended it
	 */
	static synchronized boolean close(Feud f)
	{
		if (f.over)
		{
			return false;
		}
		f.over = true;
		for (String n : f.a)
		{
			FEUDS.remove(n, f);
		}
		for (String n : f.b)
		{
			FEUDS.remove(n, f);
		}
		return true;
	}

	// ---------------------------------------------------------------- speech

	private static String pick(String... options)
	{
		return options[Rnd.get(options.length)];
	}

	private void say(Player me, String text)
	{
		AiSocial.say(me, ChatType.GENERAL, text);
	}

	private String warnLine(String n)
	{
		final int swearing = _bot.getPersona().traits().swearing();
		return switch (_bot.getPersona().race())
		{
			case "ORC" -> swearing >= 2 ? pick(n + ", это моя добыча, мать твою! Ещё раз - и Паагрио получит твою голову.", n + ", лапы прочь от моих мобов, сука, пока целы.") : pick(n + ", эти звери - добыча моего отряда. Уходи, пока Паагрио милостив.", n + ", не трогай мою добычу. Второго предупреждения не будет.");
			case "DARK_ELF" -> pick(n + ", ты охотишься на моей тропе. Уходи, или Шилен узнает твоё имя.", "Это мои угодья, " + n + ". Не испытывай моё терпение.");
			case "ELF" -> pick(n + ", этот лес кормит мой отряд. Найди иные угодья.", "Прошу тебя, " + n + ", оставь эту добычу нам. Не вынуждай поднимать оружие.");
			case "DWARF" -> swearing >= 1 ? pick(n + ", ёпт, это моя добыча! Вали отсюда, пока молотом не огрел.", n + ", чужое берёшь - платить кровью будешь.") : pick(n + ", это моя добыча. Ищи себе другую жилу.", n + ", Мафр свидетель - не трогай моих зверей.");
			default -> swearing >= 2 ? pick(n + ", какого хрена ты бьёшь моих мобов? Уходи по-хорошему.", n + ", ещё раз заберёшь мою добычу - пожалеешь.") : pick(n + ", это угодья моего отряда. Прошу - найди другое место.", n + ", ты забираешь нашу добычу. Уходи, пока прошу по-доброму.");
		};
	}

	private String threatLine(String n)
	{
		return switch (_bot.getPersona().race())
		{
			case "ORC" -> pick("Тогда умри, " + n + "! Слава Паагрио!", n + ", ты выбрал смерть. За мной, отряд!");
			case "DARK_ELF" -> pick("Как пожелаешь, " + n + ". Ты умрёшь здесь.", "Шилен примет тебя, " + n + ". К бою!");
			case "ELF" -> pick("Ты сам выбрал, " + n + ". Защищайся!", "Да простит меня Ева - к оружию!");
			case "DWARF" -> pick("Ну всё, " + n + ", доигрался! К бою!", "Сам напросился, " + n + "!");
			default -> pick("Тогда я убью тебя, " + n + "!", n + ", ты выбрал бой. Отряд, к оружию!");
		};
	}
}
