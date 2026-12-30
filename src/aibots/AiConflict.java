/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 30.11 (user quiz 30.11; bug report 29.11 item 5): is a conflict with other players worth going on. Decision file - getters of
 * the core and World.getPlayer only; the place is left through AiHunt, the revenge is called off through AiRival.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;

/**
 * The worth of a conflict (user quiz 30.11, ARCHITECTURE 18zw). A bot keeps a ledger of the sides it is in conflict with - a side is
 * a clan and / or a party (its leader's name).
 * <ul>
 * <li><b>Who is limited</b> - everybody but a bot of Lv {@value #FREE_LEVEL}+ with an A / S weapon on ({@link #free}); a party counts
 * by its weakest member ({@link #freeSide}). The free ones fight as before.</li>
 * <li><b>The way out</b> - {@value #DEATHS} deaths from one side within {@value #DEATHS_WINDOW_MS} ms, or a conflict with it longer than
 * {@value #MAX_CONFLICT_MS} ms ({@link Track#tired}): the bot (every bot of its party) gives way - leaves the hunting zone for
 * {@value #AWAY_MS} ms and does not touch that side first for that long ({@link #yields}); it still hits back when hit (AiCombat).</li>
 * <li><b>Fights over a place</b> (AiRival, AiFeud - Core 04.12) - rounds; the feud decides who leaves, a death in it does not make the
 * bot give way by itself ({@link #onKilled}).</li>
 * <li><b>Clan wars</b> (AiClanWar) - a war enemy is attacked on sight only with the upper hand ({@link #superior}) and at most once in
 * {@value #WAR_ENGAGE_GAP_MS} ms per enemy (an enemy already fighting our people - without both, ADR-0108); a revenge squad of a weak
 * clan ({@link #weakClan}) at most once in {@value #SQUAD_GAP_MS} ms.</li>
 * </ul>
 * ADR-0108 (owner quiz 24.12, round 3, item 4: "a living player as an enemy - like any bot enemy, no indulgence"): a death from an enemy
 * of a mutual clan war no longer follows the rule of the quizzes 30.11 / 03.12 "one death - an hour without touching that side". The bot
 * (every bot of its party) only leaves the hunting place for {@value #AWAY_MS} ms, the count of the conflict starts anew
 * ({@link Track#settle}) and no truce is signed ({@link #warDeath}) - the war goes on, against bots and living players alike. A place that
 * cannot be left (a manual spot, none) keeps the truce. Deaths outside a mutual war follow the old rule.
 */
final class AiConflict
{
	static final int FREE_LEVEL = 70;
	/** Weapon grades as in AiBrain.gradeForLevel: 0 none, 1 D, 2 C, 3 B, 4 A, 5 S. */
	static final int FREE_WEAPON_GRADE = 4;
	/** Core 03.12 (user quiz 03.12: "5 min and 1 death"): one death from a side is enough to give way (was 2). */
	static final int DEATHS = 1;
	static final long DEATHS_WINDOW_MS = 30 * 60_000L;
	/** Core 03.12 (user quiz 03.12): a conflict lasts 10 min at most (was 20). */
	static final long MAX_CONFLICT_MS = 10 * 60_000L;
	/** No contact with the side for this long - the conflict is over, the next one starts its own clock. */
	static final long QUIET_MS = 30 * 60_000L;
	static final long AWAY_MS = 60 * 60_000L;
	static final long WAR_ENGAGE_GAP_MS = 15 * 60_000L;
	static final long SQUAD_GAP_MS = 60 * 60_000L;
	/** ADR-0138: Devil's Isle - seven hunting zones and one arrival of the gatekeeper; x, y, radius (the nearest zone outside is 22 900 away). */
	private static final int[] ISLE = {47_000, 208_500, 14_000};
	/** ADR-0138: this many deaths of one party from players on the isle within {@link #ISLE_WINDOW_MS} - its leader takes everybody away. */
	static final int ISLE_DEATHS = 2;
	static final long ISLE_WINDOW_MS = 15 * 60_000L;
	/** A lone war enemy this many levels below the bot is the upper hand too. */
	static final int EASY_LEVELS = 5;

	/** One side in the ledger of one bot. Data and time arithmetic only (the harness drives it with its own clock). */
	static final class Track
	{
		private long _first;
		private long _last;
		private long _truceUntil;
		private final ArrayDeque<Long> _deaths = new ArrayDeque<>();

		/** A hostile contact: a fight started, a death, an attack on sight. */
		synchronized void contact(long now)
		{
			if ((_first == 0) || ((now - _last) > QUIET_MS))
			{
				_first = now;
				_deaths.clear();
			}
			_last = now;
		}

		synchronized void death(long now)
		{
			contact(now);
			_deaths.addLast(now);
		}

		synchronized int deaths(long now)
		{
			while (!_deaths.isEmpty() && ((now - _deaths.peekFirst()) > DEATHS_WINDOW_MS))
			{
				_deaths.pollFirst();
			}
			return _deaths.size();
		}

		/** The conflict is not worth going on: too many deaths, or it lasts too long. */
		synchronized boolean tired(long now)
		{
			if ((_first == 0) || ((now - _last) > QUIET_MS))
			{
				return false;
			}
			return (deaths(now) >= DEATHS) || ((now - _first) > MAX_CONFLICT_MS);
		}

		/** Gave way: the conflict is closed, the side is not touched first until the truce is over. */
		synchronized void truce(long now)
		{
			_truceUntil = now + AWAY_MS;
			_first = 0;
			_last = 0;
			_deaths.clear();
		}

		/**
		 * ADR-0108 (owner quiz 24.12, round 3): the bot answered a war death by leaving the place - the count and the clock start anew
		 * without a truce (else AiRival.onSteal finds the side {@link #tired} and signs it). A truce signed earlier runs on.
		 */
		synchronized void settle()
		{
			_first = 0;
			_last = 0;
			_deaths.clear();
		}

		synchronized boolean inTruce(long now)
		{
			return now < _truceUntil;
		}

		synchronized boolean stale(long now)
		{
			return (now >= _truceUntil) && ((now - _last) > (QUIET_MS + AWAY_MS));
		}
	}

	/** Lower-case bot name -> side key -> its track. */
	private static final Map<String, Map<String, Track>> LEDGERS = new ConcurrentHashMap<>();
	/** "bot>enemy" (lower-case names) -> the last attack on sight of a war enemy. */
	private static final Map<String, Long> ENGAGED = new ConcurrentHashMap<>();
	/** ADR-0138: the leader of a party (key) -> the times its people were killed by players on the isle. */
	private static final Map<String, Deque<Long>> ISLE_LOSSES = new ConcurrentHashMap<>();

	private AiConflict()
	{
	}

	private static String key(String name)
	{
		return name == null ? "" : name.toLowerCase(Locale.ROOT);
	}

	private static AiBot botOf(Player p)
	{
		return p == null ? null : AiBotManager.getInstance().getBot(p.getName());
	}

	// ---------------------------------------------------------------- who is limited

	/** Lv {@value #FREE_LEVEL}+ with an A / S weapon on: long conflicts are fine for such a bot. */
	static boolean free(Player p)
	{
		return (p != null) && free(p.getLevel(), AiSocial.weaponGrade(p));
	}

	static boolean free(int level, int weaponGrade)
	{
		return (level >= FREE_LEVEL) && (weaponGrade >= FREE_WEAPON_GRADE);
	}

	/** A party counts by its weakest member. */
	static boolean freeSide(Player p)
	{
		if ((p != null) && p.isInParty())
		{
			for (Player m : p.getParty().getMembers())
			{
				if (!free(m))
				{
					return false;
				}
			}
			return true;
		}
		return free(p);
	}

	/** Most of the clan's people in the game are below the threshold. */
	static boolean weakClan(Clan clan)
	{
		int all = 0;
		int strong = 0;
		for (Player p : AiClanCore.online(clan))
		{
			all++;
			strong += free(p) ? 1 : 0;
		}
		return (strong * 2) <= all;
	}

	/**
	 * The upper hand for an attack on sight in a clan war.
	 * @param ours the bot and its clan / alliance mates around
	 * @param enemies war enemies around
	 * @param levelGap the target's level minus the bot's
	 */
	static boolean superior(int ours, int enemies, int levelGap)
	{
		return (ours > enemies) || ((enemies == 1) && (levelGap <= -EASY_LEVELS));
	}

	// ---------------------------------------------------------------- the ledger

	/** The sides a player stands for: his clan and his party (its leader's name, or his own). */
	private static List<String> sides(Player other)
	{
		final List<String> keys = new ArrayList<>(2);
		if (other.getClanId() > 0)
		{
			keys.add("c" + other.getClanId());
		}
		keys.add("p" + key(other.isInParty() && (other.getParty().getLeader() != null) ? other.getParty().getLeader().getName() : other.getName()));
		return keys;
	}

	private static List<Track> tracks(AiBot bot, Player other, boolean create)
	{
		final List<Track> list = new ArrayList<>(2);
		final String name = key(bot.getName());
		Map<String, Track> ledger = LEDGERS.get(name);
		if (ledger == null)
		{
			if (!create)
			{
				return list;
			}
			ledger = LEDGERS.computeIfAbsent(name, k -> new ConcurrentHashMap<>());
		}
		final long now = System.currentTimeMillis();
		if (create && (ledger.size() > 40))
		{
			ledger.values().removeIf(t -> t.stale(now));
		}
		for (String side : sides(other))
		{
			final Track t = create ? ledger.computeIfAbsent(side, k -> new Track()) : ledger.get(side);
			if (t != null)
			{
				list.add(t);
			}
		}
		return list;
	}

	/** A hostile contact of the bot with the side of {@code other}: the clock of the conflict starts (or goes on). */
	static void contact(AiBot bot, Player other)
	{
		if ((bot == null) || (other == null))
		{
			return;
		}
		final long now = System.currentTimeMillis();
		for (Track t : tracks(bot, other, true))
		{
			t.contact(now);
		}
	}

	/** The bot gave way to the side of {@code other}: it does not start anything against it. */
	static boolean yields(AiBot bot, Player other)
	{
		if ((bot == null) || (other == null))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		for (Track t : tracks(bot, other, false))
		{
			if (t.inTruce(now))
			{
				return true;
			}
		}
		return false;
	}

	static boolean tired(AiBot bot, Player other)
	{
		if ((bot == null) || (other == null))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		for (Track t : tracks(bot, other, false))
		{
			if (t.tired(now))
			{
				return true;
			}
		}
		return false;
	}

	/** The bot itself, or every bot of its party. */
	private static List<AiBot> botsOf(Player me)
	{
		final List<AiBot> list = new ArrayList<>();
		if (me == null)
		{
			return list;
		}
		if (me.isInParty())
		{
			for (Player m : me.getParty().getMembers())
			{
				final AiBot b = botOf(m);
				if (b != null)
				{
					list.add(b);
				}
			}
			return list;
		}
		final AiBot b = botOf(me);
		if (b != null)
		{
			list.add(b);
		}
		return list;
	}

	/** The first of the names who is in the game, or {@code null}. */
	static Player anyOnline(Set<String> names)
	{
		for (String n : names)
		{
			final Player p = World.getPlayer(n);
			if (p != null)
			{
				return p;
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- giving way

	/** The conflict with the side of {@code other} is closed: not touched first for {@value #AWAY_MS} ms, no revenge. */
	private static void close(AiBot bot, Player other)
	{
		final long now = System.currentTimeMillis();
		for (Track t : tracks(bot, other, true))
		{
			t.truce(now);
		}
		bot.getHunt().endRevenge();
	}

	/** A truce with the side of {@code other} without leaving the place. */
	static void truce(AiBot bot, Player other, String why)
	{
		close(bot, other);
		bot.event("pvp", why + " - первым " + other.getName() + " и его людей больше не трогаю");
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "PVP", "TRUCE with the side of " + other.getName() + " for " + (AWAY_MS / 60_000) + " min: " + why);
		}
	}

	/** The bot gives way to the side of {@code other}: a truce, and its hunting zone is left for {@value #AWAY_MS} ms. */
	static void giveWay(AiBot bot, Player other, String why)
	{
		giveWay(bot, other, bot.getHunt().currentZone(), why);
	}

	// ---------------------------------------------------------------- ADR-0138: Devil's Isle is left as a whole

	static boolean onIsle(int x, int y)
	{
		return Math.hypot(x - ISLE[0], y - ISLE[1]) <= ISLE[2];
	}

	/** Pure: one more death of the party at {@code now}. @return {@code true} - it is time to go (the count starts anew) */
	static boolean isleLoss(Deque<Long> deaths, long now)
	{
		synchronized (deaths)
		{
			deaths.removeIf(at -> (now - at) > ISLE_WINDOW_MS);
			deaths.addLast(now);
			if (deaths.size() < ISLE_DEATHS)
			{
				return false;
			}
			deaths.clear();
			return true;
		}
	}

	/**
	 * Every hunting zone of the isle and the bot's own quest there wait for {@value #AWAY_MS} ms. Run of 26.12: 211 of 733 bot kills were
	 * there, 138 of 287 who gave way were back - they closed one zone of seven, a quest place was not left at all, and the arrival is one.
	 */
	private static void leaveIsle(AiBot bot, String why)
	{
		final long until = System.currentTimeMillis() + AWAY_MS;
		for (AiData.Zone z : AiData.getZones())
		{
			if (onIsle(z.x(), z.y()))
			{
				bot.getHunt().avoidPlace(z.id(), until, why);
			}
		}
		bot.getQuest().leaveIsle(until);
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "PVP", "LEAVES THE ISLE for " + (AWAY_MS / 60_000) + " min: " + why);
		}
	}

	/** The party of a bot loses people on the isle again and again: the leader takes it away, whatever the count of each conflict says. */
	private static void isleParty(Player me, Player killer, long now)
	{
		if (!me.isInParty() || !onIsle(me.getX(), me.getY()))
		{
			return;
		}
		final Player leader = me.getParty().getLeader();
		if ((botOf(leader) == null) || !isleLoss(ISLE_LOSSES.computeIfAbsent(key(leader.getName()), k -> new ArrayDeque<>()), now))
		{
			return;
		}
		for (AiBot b : botsOf(me))
		{
			b.getHunt().endRevenge();
			leaveIsle(b, ISLE_DEATHS + " deaths of the party of " + leader.getName() + " in " + (ISLE_WINDOW_MS / 60_000) + " min, the last one from " + killer.getName());
		}
	}

	/** Core 04.12: the same, {@code zone} left (the place of a feud - the bot may be in town gathering to come back). */
	static void giveWay(AiBot bot, Player other, AiData.Zone zone, String why)
	{
		close(bot, other);
		final AiHunt hunt = bot.getHunt();
		if (leavable(zone))
		{
			hunt.avoidPlace(zone.id(), System.currentTimeMillis() + AWAY_MS, why); // A manual spot or a quest place (id below 0) is kept.
		}
		final Player me = bot.getPlayer();
		if (((zone != null) && onIsle(zone.x(), zone.y())) || ((me != null) && onIsle(me.getX(), me.getY())))
		{
			leaveIsle(bot, why);
		}
		bot.event("pvp", why + " - ухожу качаться в другое место на час, первым " + other.getName() + " и его людей не трогаю");
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "PVP", "GIVES WAY to the side of " + other.getName() + (zone == null ? "" : ", leaves " + zone.name()) + ": " + why);
		}
	}

	/** A hunting zone can be left for a while; a manual spot or a quest place (id below 0) and no zone at all cannot. */
	static boolean leavable(AiData.Zone zone)
	{
		return (zone != null) && (zone.id() >= 0);
	}

	/**
	 * ADR-0108 (owner quiz 24.12, round 3): a death from an enemy of a mutual clan war. The bot and every bot of its party leave the place
	 * for {@value #AWAY_MS} ms without a truce: the war goes on wherever they meet. The place of a party is its leader's zone (the members
	 * choose none, they follow him). A place that cannot be left - the truce as before, else the bot comes back into the same fight.
	 */
	private static void warDeath(AiBot victim, Player me, Player killer)
	{
		final AiClanDuty.Duty duty = AiClanDuty.of(victim);
		if ((duty != null) && duty.target.equalsIgnoreCase(killer.getName()))
		{
			AiClanDuty.end(victim, "погиб от цели по вару - второй раз за ней не идёт"); // Else it goes for him again right after the revival.
		}
		final AiBot leader = me.isInParty() ? botOf(me.getParty().getLeader()) : null;
		final AiData.Zone zone = (leader == null ? victim : leader).getHunt().currentZone();
		final String why = victim.getName() + victim.getPersona().g(" погиб", " погибла") + " по вару от " + killer.getName();
		if (!leavable(zone))
		{
			giveWaySide(me, killer, why);
			return;
		}
		final long until = System.currentTimeMillis() + AWAY_MS;
		for (AiBot b : botsOf(me))
		{
			for (Track t : tracks(b, killer, false))
			{
				t.settle();
			}
			b.getHunt().endRevenge(); // A revenge holds its place as a manual one - it would keep the bot there.
			b.getHunt().avoidPlace(zone.id(), until, why);
			if (onIsle(zone.x(), zone.y()) || onIsle(me.getX(), me.getY()))
			{
				leaveIsle(b, why);
			}
			b.event("pvp", why + " - ухожу качаться в другое место на час, но война продолжается");
			if (AiDebugLog.on(b.getName()))
			{
				AiDebugLog.log(b.getName(), "PVP", "WAR DEATH from " + killer.getName() + ": leaves " + zone.name() + " for " + (AWAY_MS / 60_000) + " min, no truce: " + why);
			}
		}
	}

	/** The bot and every bot of its party give way. */
	static void giveWaySide(Player me, Player other, String why)
	{
		for (AiBot b : botsOf(me))
		{
			giveWay(b, other, why);
		}
	}

	/**
	 * The conflict of the bot's side with the side of {@code other} lasts too long: a side that lost somebody to it gives way, a side
	 * without losses stays where it is and only stops touching them first.
	 */
	static void wearOut(Player me, Player other, String why)
	{
		final List<AiBot> bots = botsOf(me);
		final long now = System.currentTimeMillis();
		boolean losses = false;
		for (AiBot b : bots)
		{
			for (Track t : tracks(b, other, false))
			{
				losses |= t.deaths(now) > 0;
			}
		}
		for (AiBot b : bots)
		{
			if (losses)
			{
				giveWay(b, other, why);
			}
			else
			{
				truce(b, other, why);
			}
		}
	}

	// ---------------------------------------------------------------- events

	/**
	 * A bot was killed by a player (AiBotManager.onCreatureDeath): the death goes to the ledger; too many - the bot gives way (killed by an
	 * enemy of a mutual clan war - only leaves the place, {@link #warDeath}).
	 */
	static void onKilled(AiBot victim, Player killer)
	{
		final Player me = victim.getPlayer();
		if ((me == null) || (killer == null) || AiSiege.busy(victim) || AiRaid.busy(victim))
		{
			return; // A siege and a raid have their own rules.
		}
		final long now = System.currentTimeMillis();
		boolean tired = false;
		for (Track t : tracks(victim, killer, true))
		{
			t.death(now);
			tired |= t.tired(now);
		}
		if (!freeSide(me))
		{
			isleParty(me, killer, now);
		}
		if (AiRival.enemies(me, killer))
		{
			return; // Core 04.12 (user quiz 04.12): a death in a fight over a place - its rounds decide who leaves (AiFeud).
		}
		if (!tired || freeSide(me))
		{
			return;
		}
		if (me.isInParty() && (botOf(me.getParty().getLeader()) == null))
		{
			return; // In a live player's party he decides where to hunt.
		}
		if (AiClanCore.warFoes(me, killer))
		{
			warDeath(victim, me, killer); // ADR-0108 (owner quiz 24.12, round 3): a war death - away from the place, no truce with the enemy.
			return;
		}
		giveWaySide(me, killer, "снова " + victim.getPersona().g("погиб", "погибла") + " от " + killer.getName() + " - эта вражда не стоит потерянного времени");
	}

	/** A fight over a place started (AiRival.attack): the clock of the conflict of every bot of {@code side} with the other side. */
	static void feudStarted(Set<String> side, Player other)
	{
		for (String n : side)
		{
			contact(AiBotManager.getInstance().getBot(n), other);
		}
	}

	// ---------------------------------------------------------------- clan wars

	/** The bot did not attack this war enemy on sight within the last {@value #WAR_ENGAGE_GAP_MS} ms. */
	static boolean warReady(AiBot bot, Player target)
	{
		final Long at = ENGAGED.get(key(bot.getName()) + ">" + key(target.getName()));
		return (at == null) || ((System.currentTimeMillis() - at) >= WAR_ENGAGE_GAP_MS);
	}

	static void warEngaged(AiBot bot, Player target)
	{
		final long now = System.currentTimeMillis();
		if (ENGAGED.size() > 4000)
		{
			ENGAGED.values().removeIf(at -> (now - at) >= WAR_ENGAGE_GAP_MS);
		}
		ENGAGED.put(key(bot.getName()) + ">" + key(target.getName()), now);
		contact(bot, target);
	}
}
