/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 17.11c (user quiz 17.11): fights over monsters. Decision file - getters of the core; the fight itself goes through
 * AiCombat (engage, heals, debuffs), parties through AiGroup, hunting places through AiHunt.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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
 * <li><b>The end</b> - a side with nobody alive within {@value #FEUD_RANGE} of the place lost. The losers, back on their feet,
 * vote on revenge (character, hatred); yes - back to the place for {@value #REVENGE_MS} ms and the winners are attacked on sight; no -
 * the leader offers another place: the majority agrees - the place is avoided for an hour, else the party breaks up. A lone loser
 * decides alone.</li>
 * </ul>
 */
final class AiRival
{
	static final int SEE_RANGE = 1200;
	static final int MOB_LEVEL_BAND = 6;
	static final long STEAL_WINDOW_MS = 10 * 60_000L;
	static final double CHANCE_BASE = 0.05;
	static final double CHANCE_STEP = 0.01;
	static final double CHANCE_MAX_LOW = 0.20;
	static final double CHANCE_MAX_HIGH = 0.30;
	static final int HIGH_LEVEL = 40;
	static final int LEVEL_GAP = 10;
	/** A warned live player who takes another monster within this window is attacked. */
	static final long HUMAN_WARN_MS = 10 * 60_000L;
	/** A bot starts a dispute at most this often. */
	static final long DISPUTE_GAP_MS = 10 * 60_000L;
	static final long FINISH_MOBS_MS = 30_000;
	static final int FEUD_RANGE = 3000;
	/** Core 03.12 (user quiz 03.12: "5 min and 1 death"): a fight over a place lasts 5 min at most (was 10). */
	static final long FEUD_MAX_MS = 5 * 60_000L;
	static final long LOSER_AWAY_MS = 60 * 60_000L;
	static final long REVENGE_MS = 40 * 60_000L;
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
		/** Core 30.11: a fight of revenge - its losers below Lv 70 / A-grade get no round of their own. */
		volatile boolean revenge;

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
	}

	/** Lower-case name -> its running fight. */
	/** Core 18.11: below this courage a bot outnumbered by the other side does not start a dispute (see {@link #outnumbered}). */
	private static final double OUTNUMBERED_COURAGE = 0.45;
	private static final Map<String, Feud> FEUDS = new ConcurrentHashMap<>();

	private record Steals(int count, long first, long last)
	{
	}

	/** A lost fight, processed once the bot stands again. */
	private record Loss(Feud feud, Set<String> winners, long at)
	{
	}

	private final AiBot _bot;
	private final Map<String, Steals> _steals = new ConcurrentHashMap<>();
	private String _warned;
	private long _warnedAt;
	private boolean _warnedHuman;
	private long _lastDispute;
	private volatile Player _pending;
	private volatile String _pendingReason;
	private volatile long _pendingSince;
	private volatile Loss _loss;
	private volatile Set<String> _revengeOn;
	private volatile long _revengeUntil;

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
			if (bot == null)
			{
				continue;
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

	private void onSteal(Player killer, Attackable mob)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || me.isDead() || me.isInsideZone(ZoneId.PEACE) || _bot.getGoals().isOnTrip() || _bot.getCombat().isGroupBusy() || _bot.getCombat().isFighting() || (feudOf(me) != null))
		{
			return;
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
			if (outnumbered(me, killer))
			{
				return;
			}
			warn(me, killer, side);
		}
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
			ThreadPool.schedule(() -> ab.getRival().onWarned(warner, killer), 3000 + Rnd.get(3000));
		}
	}

	/** This bot (or its party) was warned off the place: leave it for an hour, or refuse - then the warner attacks. */
	private void onWarned(Player warner, Player taker)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || me.isDead() || (warner == null) || warner.isDead())
		{
			return;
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
		if ((me == null) || me.isDead() || (taker == null) || taker.isDead() || taker.isInsideZone(ZoneId.PEACE))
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
		attack(me, target, why, false);
	}

	private void attack(Player me, Player target, String why, boolean revenge)
	{
		final AiData.Zone zone = _bot.getHunt().currentZone();
		final Feud f = new Feud(ConcurrentHashMap.newKeySet(), ConcurrentHashMap.newKeySet(), zone, me.getX(), me.getY(), me.getZ());
		f.revenge = revenge;
		f.a.addAll(sideOf(me));
		f.b.addAll(sideOf(target));
		f.b.removeAll(f.a);
		AiConflict.feudStarted(f.a, target); // Core 30.11: the clock of the conflict of both sides.
		AiConflict.feudStarted(f.b, me);
		for (String n : f.a)
		{
			FEUDS.put(n, f);
		}
		for (String n : f.b)
		{
			FEUDS.put(n, f);
		}
		_bot.event("pvp", "схватка за место охоты с " + target.getName() + ": " + why);
		AiChronicle.note(_bot.getName(), _bot.getName() + _bot.getPersona().g(" сцепился", " сцепилась") + " с " + target.getName() + " за охотничьи угодья" + (_bot.placeName().isEmpty() ? "" : " у " + _bot.placeName()), 2);
		if (dbg())
		{
			dbg("FIGHT OVER THE PLACE with " + target.getName() + " (" + why + "): side " + f.a + " vs " + f.b);
		}
		rally(f, f.a, f.b, "бьётся с отрядом " + target.getName() + " за место охоты");
		rally(f, f.b, f.a, "отбивается от " + me.getName() + " - на нас напали за место охоты");
	}

	/** Every bot of {@code side} within reach of the place goes at the nearest one of {@code enemies}. */
	private static void rally(Feud f, Set<String> side, Set<String> enemies, String reason)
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
		if ((f != null) && ((now - f.started) > FEUD_MAX_MS) && end(f, null))
		{
			// Core 30.11 (user quiz 30.11): nobody won - the side with more deaths leaves; equal - a truce, both stay.
			if (dbg())
			{
				dbg("FIGHT OVER THE PLACE timed out: deaths " + f.deathsA.get() + " (" + f.a + ") vs " + f.deathsB.get() + " (" + f.b + ")");
			}
			AiConflict.feudTimedOut(f.a, f.b, f.deathsA.get(), f.deathsB.get());
		}
		final Loss loss = _loss;
		if ((loss != null) && !me.isDead() && ((now - loss.at()) > 5000))
		{
			_loss = null;
			afterLoss(me, loss);
		}
		final Set<String> revenge = _revengeOn;
		if ((revenge != null) && !me.isDead())
		{
			if (now > _revengeUntil)
			{
				_revengeOn = null;
			}
			else if (!me.isInsideZone(ZoneId.PEACE) && !_bot.getCombat().isFighting() && (feudOf(me) == null))
			{
				for (String n : revenge)
				{
					final Player e = World.getPlayer(n);
					if ((e != null) && !e.isDead() && !e.isInsideZone(ZoneId.PEACE) && (me.calculateDistance3D(e) <= SEE_RANGE) && ((e.getLevel() - me.getLevel()) < LEVEL_GAP))
					{
						_revengeOn = null;
						if (AiConflict.yields(_bot, e))
						{
							break; // Core 30.11: gave way to that side meanwhile - the revenge is off.
						}
						say(me, pick(e.getName() + ", мы вернулись. Теперь за всё ответишь!", "Помнишь нас, " + e.getName() + "? Расплата пришла!", "Должок за прошлый бой, " + e.getName() + "!"));
						attack(me, e, "месть за проигранный бой", true);
						break;
					}
				}
			}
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
		if (end(f, null))
		{
			final AiBot b = botOf(me);
			if ((b != null) && AiDebugLog.on(b.getName()))
			{
				AiDebugLog.log(b.getName(), "PVP", "FIGHT OVER THE PLACE - no answer: " + silent + " did not fight back (white) - the place is ours, they give way");
			}
			AiConflict.feudTimedOut(f.a, f.b, silent == f.a ? 1 : 0, silent == f.b ? 1 : 0);
		}
	}

	private static boolean mobsOnMe(Player me)
	{
		return !World.getVisibleObjectsInRange(me, Monster.class, 900, m -> !m.isDead() && AiBot.onMe(m, me)).isEmpty();
	}

	// ---------------------------------------------------------------- deaths (AiBotManager death listener)

	/** A player of a fight fell: a side with nobody standing near the place lost. */
	static void onPlayerKilled(Player victim)
	{
		final Feud f = feudOf(victim);
		if (f == null)
		{
			return;
		}
		final Set<String> side = f.sideOf(victim.getName());
		(side == f.a ? f.deathsA : f.deathsB).incrementAndGet(); // Core 30.11: the count of the fight.
		for (String n : side)
		{
			final Player p = World.getPlayer(n);
			if ((p != null) && !p.isDead() && (Math.hypot(p.getX() - f.x, p.getY() - f.y) <= FEUD_RANGE))
			{
				return; // Somebody of the side still stands.
			}
		}
		end(f, side);
	}

	/**
	 * The fight is over; {@code losers} = the side that fell ({@code null}: nobody won - time out).
	 * @return {@code true} if this call ended it
	 */
	private static synchronized boolean end(Feud f, Set<String> losers)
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
		if (losers == null)
		{
			return true;
		}
		final Set<String> winners = losers == f.a ? f.b : f.a;
		for (String n : winners)
		{
			final AiBot b = botOf(World.getPlayer(n));
			if (b != null)
			{
				b.event("pvp", "отстояли место охоты - отряд " + String.join(", ", losers) + " повержен");
				b.getPersona().addChapter(b.getPersona().g("Отстоял", "Отстояла") + " охотничьи угодья в схватке с " + String.join(", ", losers) + ".");
			}
		}
		for (String n : losers)
		{
			final AiBot b = botOf(World.getPlayer(n));
			if (b != null)
			{
				b.getRival()._loss = new Loss(f, winners, System.currentTimeMillis());
			}
		}
		return true;
	}

	// ---------------------------------------------------------------- after a lost fight: the vote

	/** Standing again after the lost fight: the party leader holds the vote (a lone bot decides alone); members wait for it. */
	private void afterLoss(Player me, Loss loss)
	{
		final boolean party = me.isInParty() && _bot.getGroup().isManaged();
		if (party && !_bot.getGroup().leadsHunt())
		{
			return; // The leader holds the vote for the party.
		}
		final AiData.Zone zone = loss.feud().zone;
		// Core 30.11 (user quiz 30.11; bug report 29.11 item 5): below Lv 70 / A-grade (a party - by its weakest) one round of revenge
		// at most, and none after 2 deaths from that side in half an hour or 20 minutes of the conflict - the place is left for an hour.
		final Player winner = AiConflict.anyOnline(loss.winners());
		if ((winner != null) && !AiConflict.freeSide(me) && (loss.feud().revenge || AiConflict.done(me, winner)))
		{
			if (dbg())
			{
				dbg("LOST the fight over " + (zone == null ? "the place" : zone.name()) + " - not worth going on (" + (loss.feud().revenge ? "the revenge is lost too" : "too many deaths or too long") + "): no vote, leaves for an hour");
			}
			if (party)
			{
				AiSocial.say(me, ChatType.PARTY, pick("Хватит. Здесь мы только теряем время - уходим качаться в другое место.", "Довольно. Эта вражда нас не кормит - идём туда, где можно расти.", "Отступаем. Вернёмся, когда окрепнем."));
			}
			if (zone != null)
			{
				_bot.getHunt().avoidPlace(zone.id(), System.currentTimeMillis() + LOSER_AWAY_MS, "проиграли бой за это место, продолжать невыгодно");
			}
			AiConflict.giveWaySide(me, winner, "проиграли бой за место, продолжать невыгодно");
			return;
		}
		if (!party)
		{
			final boolean revenge = Rnd.nextDouble() < revengeWill(_bot, loss.winners());
			if (dbg())
			{
				dbg("LOST the fight over " + (zone == null ? "the place" : zone.name()) + " - alone: " + (revenge ? "REVENGE" : "goes elsewhere for an hour"));
			}
			if (revenge)
			{
				goRevenge(loss);
			}
			else
			{
				leavePlace(zone, "проиграл" + _bot.getPersona().g("", "а") + " бой за это место");
			}
			return;
		}
		final List<AiBot> members = new ArrayList<>();
		for (Player m : me.getParty().getMembers())
		{
			final AiBot b = botOf(m);
			if (b != null)
			{
				members.add(b);
			}
		}
		AiSocial.say(me, ChatType.PARTY, pick("Нас разбили. Вернёмся и отомстим - или уйдём? Говорите.", "Отряд, мы проиграли бой. Мстим или ищем другие угодья?", "Нас прогнали с места. Кто за то, чтобы вернуться и поквитаться?"));
		int yes = 0;
		long delay = 2500;
		for (AiBot b : members)
		{
			final boolean v = Rnd.nextDouble() < revengeWill(b, loss.winners());
			yes += v ? 1 : 0;
			final Player bp = b.getPlayer();
			if ((bp != null) && (b != _bot))
			{
				final String line = v ? pick("Вернёмся. Такое не прощают.", "Я за месть!", "Отомстим - кровь за кровь.") : pick("Не стоит оно того.", "Хватит с нас, уйдём.", "Против них нам не выстоять.");
				ThreadPool.schedule(() -> AiSocial.say(bp, ChatType.PARTY, line), delay);
				delay += 1500 + Rnd.get(1500);
			}
		}
		final boolean revenge = (yes * 2) > members.size();
		if (dbg())
		{
			dbg("LOST the fight - vote on revenge: " + yes + " of " + members.size() + " -> " + (revenge ? "REVENGE" : "no"));
		}
		if (revenge)
		{
			ThreadPool.schedule(() -> AiSocial.say(me, ChatType.PARTY, pick("Решено. Возвращаемся!", "Отряд, за мной - вернём своё!")), delay);
			for (AiBot b : members)
			{
				b.getRival().goRevenge(loss);
			}
			return;
		}
		// The leader offers another place; the majority agrees - they go, else the party breaks up.
		ThreadPool.schedule(() -> AiSocial.say(me, ChatType.PARTY, pick("Тогда пойдём в другие угодья по силам. Согласны?", "Есть места и получше. Идём туда вместе?")), delay);
		int agree = 0;
		for (AiBot b : members)
		{
			agree += (b == _bot) || (Rnd.nextDouble() < (0.45 + (AiBuffs.socialOf(b) * 0.4))) ? 1 : 0;
		}
		if ((agree * 2) > members.size())
		{
			leavePlace(zone, "отряд проиграл бой за это место и ушёл в другие угодья");
			_bot.event("party", "после поражения отряд согласился идти в другое место (" + agree + " из " + members.size() + ")");
			return;
		}
		_bot.event("party", "после поражения отряд не договорился (" + agree + " из " + members.size() + ") - расходимся");
		final long d = delay + 3000;
		ThreadPool.schedule(() -> AiSocial.say(me, ChatType.PARTY, pick("Раз так - наши пути расходятся. Прощайте.", "Тогда каждый своей дорогой.")), d);
		for (AiBot b : members)
		{
			ThreadPool.schedule(() -> b.getGroup().leave("отряд проиграл бой за место и не договорился, куда идти", false), d + 2000);
		}
	}

	/** Chance of voting for revenge: aggression, courage, hatred of the winners. */
	private static double revengeWill(AiBot b, Set<String> winners)
	{
		final AiPersona.Traits t = b.getPersona().traits();
		double hate = 0;
		for (String w : winners)
		{
			hate = Math.max(hate, Math.max(0, -b.getPersona().affinity(w)) / 100.0);
		}
		return Math.min(0.9, (t.aggression() * 0.5) + (t.bravery() * 0.3) + (hate * 0.3));
	}

	private void goRevenge(Loss loss)
	{
		final Feud f = loss.feud();
		_revengeOn = new HashSet<>(loss.winners());
		_revengeUntil = System.currentTimeMillis() + REVENGE_MS;
		if (!_bot.getGroup().isManaged() || _bot.getGroup().leadsHunt())
		{
			_bot.getHunt().revengeAt(f.zone, f.x, f.y, f.z, _revengeUntil);
		}
		_bot.event("pvp", "возвращаюсь отомстить " + String.join(", ", loss.winners()));
	}

	/** Core 30.11: the revenge is called off (AiConflict - the bot gave way to that side). */
	void dropRevenge()
	{
		_revengeOn = null;
		_revengeUntil = 0;
	}

	private void leavePlace(AiData.Zone zone, String why)
	{
		if (zone != null)
		{
			_bot.getHunt().avoidPlace(zone.id(), System.currentTimeMillis() + LOSER_AWAY_MS, why);
		}
		_bot.event("pvp", why + " - ухожу оттуда на час");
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
