/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 04.12 (user quiz 04.12): the cursed weapons (Demonic Sword Zariche, Blood Sword Akamanah) - their holder, the hunt on him, the
 * sword on the ground. Body: core calls allowed (CursedWeaponsManager / CursedWeapon getters, World, Item, Player#doPickupItem); the
 * fight is AiCombat, the walk AiMove / AiJourney.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.holders.player.CursedWeapon;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.managers.CursedWeaponsManager;

/**
 * The cursed weapons (ARCHITECTURE 18zz; user quiz 04.12). The core does the weapon itself: whoever picks it up holds it (karma 9 999 999, a
 * stronger skill every {@code stageKills} kills, the map shows where it is), its time runs out ({@code duration}, shorter by every kill),
 * the holder's death drops it (or it disappears, {@code disapearChance}). The bots:
 * <ul>
 * <li><b>The holder</b> ({@link #holderTick}) - as bloodthirsty as it gets: every player within {@value #HOLDER_RANGE} - bots and live
 * players - is attacked, the nearest first, except its party, clan, alliance and friends (AiCombat.isFriendOf); nobody near - it hunts
 * monsters of its zone and waits. A kill with the weapon gives no karma (the core), so the white rules do not hold it back
 * (AiCombat.white).</li>
 * <li><b>The hunters</b> ({@link #dispatch}) - a part of the stronger bots goes to kill the holder (a bot or a live player): of the bots
 * not weaker than the holder by {@value #HUNTER_LEVEL_GAP}+ levels, not his side, free, about {@value #HUNTER_SHARE} by character
 * (bravery, aggression, greed), whole parties; each fights there for a random {@value #HUNT_MIN_MS} - {@value #HUNT_MAX_MS} ms, then
 * goes back to its business. The next wave for the same weapon not sooner than {@value #WAVE_GAP_MS} ms.</li>
 * <li><b>The sword on the ground</b> ({@link #pickupTick}) - the nearest free bot within {@value #PICKUP_RANGE} picks it up (the killer or
 * a hunter, usually) and becomes the holder; AiPkDrop never touches it (the core's CursedWeapon owns it).</li>
 * <li><b>Owner 10.12</b> - only bots of level {@value #MIN_LEVEL}+ pick the sword up and hunt; a holder in a peace zone is circled and
 * taunted ({@link #peaceTick}), not attacked, and after {@value #PEACE_COWARD_MS} ms called a coward and left - until he steps out.</li>
 * </ul>
 */
final class AiCursed
{
	private static final Logger LOGGER = Logger.getLogger(AiCursed.class.getName());

	/** The holder attacks players this close. */
	static final int HOLDER_RANGE = 3000;
	/** A hunter is at most this many levels below the holder. */
	static final int HUNTER_LEVEL_GAP = 5;
	/** This share of the fitting bots goes hunting (whole parties - a bit more). */
	static final double HUNTER_SHARE = 0.25;
	/** A hunter fights for the weapon this long at least ... */
	static final long HUNT_MIN_MS = 15 * 60_000L;
	/** ... and this long at most (random in between, user quiz 04.12: "usually not long, 15-30 minutes at random"). */
	static final long HUNT_MAX_MS = 30 * 60_000L;
	/** A new wave of hunters for the same weapon not sooner than this after the last one. */
	static final long WAVE_GAP_MS = 45 * 60_000L;
	/** The waves are looked at this often (any bot's tick does it). */
	private static final long DISPATCH_MS = 30_000;
	/** A sword on the ground is picked up by the nearest free bot this close. */
	static final int PICKUP_RANGE = 2500;
	/** Nearer than this a hunter fights the holder (farther - it travels). */
	private static final int FIGHT_RANGE = 2000;
	/**
	 * Owner 10.12: the lowest level that picks the sword up and hunts its holder. The core's rule (PlayableAI): an attacker of level 20 or
	 * lower cannot hit the holder, and nobody can cast on a holder of level 20 or lower - a low holder is untouchable and low hunters
	 * just stand there.
	 */
	static final int MIN_LEVEL = 21;
	/** Owner 10.12: the holder sits in a peace zone this long without a break (since a hunter found him there) - the hunters leave. */
	static final long PEACE_COWARD_MS = 5 * 60_000L;
	/** Owner 10.12: a hunter taunts the holder in a peace zone at most this often (ms) ... */
	static final long TAUNT_MIN_MS = 30_000L;
	/** ... and at least this often (ms), random in between. */
	static final long TAUNT_MAX_MS = 80_000L;
	/** Owner 10.12: a hunter's own spot around a holder in a peace zone - this far from him at least (game units) ... */
	static final int SPOT_MIN_RANGE = 150;
	/** ... and this far at most (game units). */
	static final int SPOT_MAX_RANGE = 400;
	/** Owner 10.12: the spot's angle (by the bot's name) shifts by up to this much each way (degrees). */
	static final double SPOT_JITTER_DEG = 25;
	/** Owner 10.12: a hunter picks a new spot at most this often (ms) ... */
	static final long SPOT_MIN_MS = 8_000L;
	/** ... and at least this often (ms), random in between. */
	static final long SPOT_MAX_MS = 15_000L;
	/** Owner 10.12: a holder in a peace zone this close - the hunter circles him (farther - it travels as usual; game units). */
	private static final int PEACE_NEAR = 6000;
	/** Owner 10.12: a hunter this close to the holder taunts him (game units). */
	private static final int TAUNT_RANGE = 1500;

	/** Owner 10.12: the taunts at a holder in a peace zone ({@code %s} - his name). */
	static final String[] TAUNTS =
	{
		"%s, выходи из города и дерись!",
		"%s, хватит прятаться за стражей!",
		"Эй, %s! Меч проклятый, а смелости ноль?",
		"%s, стража тебя вечно не спасёт.",
		"Выходи за ворота, %s, поговорим по-взрослому.",
		"%s, всех рубил, а теперь в городе отсиживаешься?",
		"Трус! %s прячется в мирной зоне!",
		"%s, меч тяжеловат? Выходи, облегчим.",
		"Люди, смотрите: %s боится выйти из города!",
		"%s, мы ждём тебя за воротами.",
		"Ну что, %s, кишка тонка выйти?",
		"%s, отдай меч по-хорошему - или выходи драться.",
		"За стражу прячутся только трусы, %s.",
		"%s, один шаг за ворота - и всё решим.",
		"Эй, держатель меча! %s, слышишь? Выходи!",
		"%s, долго ещё по городу бегать будешь?",
		"%s, с таким мечом - и боишься нас? Смешно.",
		"Мы никуда не уйдём, %s. Выходи.",
		"%s, стражники тебе не друзья, выходи сам.",
		"Кто тут у нас прячется? %s, выходи на бой!",
		"%s, хватит отсиживаться, выходи и сразись!",
		"%s, весь город видит, какой ты храбрец...",
		"Выходи, %s! Или меч только на слабых годится?"
	};
	/** Owner 10.12: the farewell of a hunter when the holder sat {@value #PEACE_COWARD_MS} ms in a peace zone ({@code %s} - his name). */
	static final String[] FAREWELLS =
	{
		"%s - трус. Не стоит моего времени.",
		"Сиди в городе, %s, трус. Ещё встретимся.",
		"%s так и не решается выйти. Трус, что с него взять.",
		"Прячься дальше за стражей, %s. Трус!",
		"Надоело ждать. %s - трус, ухожу.",
		"Трус ты, %s. Выйдешь - найдём."
	};

	/** One bot's hunt for a weapon's holder. */
	private record Order(int weaponId, String holder, long until)
	{
	}

	/** Owner 10.12: a hunter's walk around a holder in a peace zone (memory only). */
	private static final class PeaceWalk
	{
		int x;
		int y;
		long nextSpot;
		long nextTaunt;
		int lastLine = -1;
	}

	/** Lower-case bot name -> its hunt. */
	private static final Map<String, Order> ORDERS = new ConcurrentHashMap<>();
	/** ADR-0111: lower-case bot name -> when its hunt ended (memory only, {@value #HUNT_AFTER_MS} ms). */
	private static final Map<String, Long> HUNT_ENDED = new ConcurrentHashMap<>();
	/** ADR-0111: the crowd goes on hitting each other for a while after the holder fell - a death within this time is still one of the hunt. */
	static final long HUNT_AFTER_MS = 3 * 60_000L;
	/** Weapon item id -> the last wave (time). */
	private static final Map<Integer, Long> LAST_WAVE = new ConcurrentHashMap<>();
	/** Weapon item id -> the holder of the last wave (a new holder - a new wave sooner). */
	private static final Map<Integer, String> WAVE_HOLDER = new ConcurrentHashMap<>();
	/** Owner 10.12: weapon item id -> since when a hunter of the wave found the holder in a peace zone (without a break). */
	private static final Map<Integer, Long> PEACE_SINCE = new ConcurrentHashMap<>();
	/** Owner 10.12: weapon item id -> the holder the last wave left as a coward (a new wave the moment he leaves the peace zone). */
	private static final Map<Integer, String> COWARD = new ConcurrentHashMap<>();
	/** Owner 10.12: lower-case bot name -> its walk around a holder in a peace zone. */
	private static final Map<String, PeaceWalk> WALKS = new ConcurrentHashMap<>();
	private static volatile long _nextDispatch;
	/** ADR-0056 (owner 12.12): this many bots travel to a cursed weapon that lies on the ground, from anywhere in the world. */
	static final int FETCHERS = 3;
	/** A fetcher gives up after this long (a new one is sent by the next dispatch). */
	static final long FETCH_MS = 20 * 60_000L;

	/** A bot sent to a cursed weapon on the ground: the weapon and until when. */
	private record Fetch(int weaponId, long until)
	{
	}

	/** Bot name (lower case) -> its trip to a cursed weapon on the ground. */
	private static final Map<String, Fetch> FETCHES = new ConcurrentHashMap<>();

	private AiCursed()
	{
	}

	private static String key(String name)
	{
		return name == null ? "" : name.toLowerCase(Locale.ROOT);
	}

	private static void dbg(AiBot bot, String text)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "PVP", text);
		}
	}

	// ---------------------------------------------------------------- pure (harness)

	/** How many hunters a wave takes of {@code fitting} bots: {@value #HUNTER_SHARE} of them, at least 1 if any fit. */
	static int waveSize(int fitting)
	{
		return fitting <= 0 ? 0 : Math.max(1, (int) Math.ceil(fitting * HUNTER_SHARE));
	}

	/**
	 * A bot of {@code level} may hunt a holder of {@code holderLevel}: level {@value #MIN_LEVEL}+ (owner 10.12, the core's PlayableAI rule)
	 * and not {@value #HUNTER_LEVEL_GAP}+ levels weaker.
	 */
	static boolean strongEnough(int level, int holderLevel)
	{
		return (level >= MIN_LEVEL) && (level >= (holderLevel - HUNTER_LEVEL_GAP));
	}

	/**
	 * ADR-0056 (the run 12.12: Norlyn of level 13 took Zariche by the ordinary loot of the hunt and made 30 kills without a death - the
	 * core lets nobody attack a holder of level 20 or lower): the ordinary loot leaves a cursed weapon to those who may hold it.
	 */
	static boolean mayLoot(Player me, Item item)
	{
		return (me == null) || (item == null) || !CursedWeaponsManager.getInstance().isCursed(item.getId()) || mayPickup(me.getLevel());
	}

	/** The core's own autoplay pick-up is switched off for a bot that may not hold the sword while one lies this near ({@link #swordNear}). */
	static final int KEEP_OFF_RANGE = 1500;

	/** ADR-0056: a cursed weapon lies within {@value #KEEP_OFF_RANGE} of a bot that may not hold it - the autoplay picks nothing up meanwhile. */
	static boolean swordNear(Player me)
	{
		if ((me == null) || mayPickup(me.getLevel()))
		{
			return false;
		}
		for (CursedWeapon cw : CursedWeaponsManager.getInstance().getCursedWeapons())
		{
			final Location at = cw.isDropped() && !cw.isActivated() ? cw.getWorldPosition() : null;
			if ((at != null) && (Math.hypot(at.getX() - me.getX(), at.getY() - me.getY()) <= KEEP_OFF_RANGE))
			{
				return true;
			}
		}
		return false;
	}

	/** Owner 10.12: a bot of {@code level} may pick a cursed weapon up - level {@value #MIN_LEVEL}+ (live players - the core decides). */
	static boolean mayPickup(int level)
	{
		return level >= MIN_LEVEL;
	}

	/** Owner 10.12: the next taunt in [{@value #TAUNT_MIN_MS}, {@value #TAUNT_MAX_MS}] ms for {@code roll} in [0, 1). */
	static long tauntGapMs(double roll)
	{
		return TAUNT_MIN_MS + (long) ((TAUNT_MAX_MS - TAUNT_MIN_MS) * Math.max(0, Math.min(1, roll)));
	}

	/** Owner 10.12: the next own spot around the holder in [{@value #SPOT_MIN_MS}, {@value #SPOT_MAX_MS}] ms for {@code roll} in [0, 1). */
	static long spotGapMs(double roll)
	{
		return SPOT_MIN_MS + (long) ((SPOT_MAX_MS - SPOT_MIN_MS) * Math.max(0, Math.min(1, roll)));
	}

	/** Owner 10.12: the spot's distance from the holder in [{@value #SPOT_MIN_RANGE}, {@value #SPOT_MAX_RANGE}] for {@code roll} in [0, 1). */
	static int spotRange(double roll)
	{
		return SPOT_MIN_RANGE + (int) ((SPOT_MAX_RANGE - SPOT_MIN_RANGE) * Math.max(0, Math.min(1, roll)));
	}

	/**
	 * Owner 10.12: the spot's angle (radians) - the bot's own one by its name (the hunters stand around the holder, not in a line) shifted by
	 * up to {@value #SPOT_JITTER_DEG} degrees each way for {@code roll} in [0, 1].
	 */
	static double spotAngle(String name, double roll)
	{
		final int base = (key(name).hashCode() & 0x7fffffff) % 360;
		return Math.toRadians(base + (((2 * Math.max(0, Math.min(1, roll))) - 1) * SPOT_JITTER_DEG));
	}

	/** Owner 10.12: an index into a pool of {@code size} lines for {@code roll} in [0, 1), never {@code last} twice in a row (-1 - none yet). */
	static int pickLine(int size, int last, double roll)
	{
		if (size <= 1)
		{
			return 0;
		}
		final boolean skip = (last >= 0) && (last < size);
		final int n = skip ? size - 1 : size;
		int i = Math.min(n - 1, (int) (Math.max(0, roll) * n));
		if (skip && (i >= last))
		{
			i++;
		}
		return i;
	}

	/** Owner 10.12: a line of {@code pool} with the holder's name in it. */
	static String line(String[] pool, int index, String holder)
	{
		return pool[index].replace("%s", holder);
	}

	/** Owner 10.12: the holder sat in a peace zone {@value #PEACE_COWARD_MS} ms without a break since {@code peaceSince} (0 - not in one). */
	static boolean cowardDue(long peaceSince, long now)
	{
		return (peaceSince > 0) && ((now - peaceSince) >= PEACE_COWARD_MS);
	}

	/**
	 * Owner 10.12: {@link #waveDue(long, long, boolean)} with the cowardice: the last wave left this holder as a coward - no wave while he is in
	 * the peace zone, a new one the moment he leaves it (whatever the gap).
	 */
	static boolean waveDue(long lastWave, long now, boolean newHolder, boolean coward, boolean holderInPeace)
	{
		if (coward)
		{
			return !holderInPeace;
		}
		return waveDue(lastWave, now, newHolder);
	}

	/** The wish to hunt by character: bravery and aggression most, greed (the weapon) a bit; 0..1. */
	static double wish(double bravery, double aggression, double greed)
	{
		return Math.max(0, Math.min(1, (0.4 * bravery) + (0.4 * aggression) + (0.2 * greed)));
	}

	/** A random hunt time in [{@value #HUNT_MIN_MS}, {@value #HUNT_MAX_MS}] for {@code roll} in [0, 1). */
	static long huntMs(double roll)
	{
		return HUNT_MIN_MS + (long) ((HUNT_MAX_MS - HUNT_MIN_MS) * Math.max(0, Math.min(1, roll)));
	}

	/** A new wave now: none yet, the last one {@value #WAVE_GAP_MS} ago, or the weapon has a new holder since (a third of the gap). */
	static boolean waveDue(long lastWave, long now, boolean newHolder)
	{
		return (lastWave == 0) || ((now - lastWave) >= (newHolder ? WAVE_GAP_MS / 3 : WAVE_GAP_MS));
	}

	// ---------------------------------------------------------------- the tick (AiBot)

	/**
	 * AiBot.tick (not in a fight of its own, which AiCombat drives): the holder hunts players, a free bot near a sword on the ground picks
	 * it up, a hunter travels to the holder and fights him.
	 * @return {@code true} if this drove the bot this tick
	 */
	static boolean tick(AiBot bot, Player me)
	{
		if ((me == null) || me.isDead() || me.isTeleporting() || !bot.isSpawned())
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		if ((now >= _nextDispatch) || cowardOut())
		{
			_nextDispatch = now + DISPATCH_MS;
			dispatch(now);
		}
		if (me.isCursedWeaponEquipped())
		{
			endHunt(key(bot.getName()));
			return holderTick(bot, me);
		}
		if (fetchTick(bot, me, now) || pickupTick(bot, me))
		{
			return true;
		}
		return hunterTick(bot, me, now);
	}

	/** {@code true} while the bot hunts a holder (AiBot: no town trips, parties or quests meanwhile). */
	static boolean hunting(AiBot bot)
	{
		final Order o = ORDERS.get(key(bot.getName()));
		if ((o != null) && (o.until() > System.currentTimeMillis()))
		{
			return true;
		}
		final Fetch f = FETCHES.get(key(bot.getName()));
		return (f != null) && (f.until() > System.currentTimeMillis()); // ADR-0056: on the way to a sword on the ground.
	}

	// ---------------------------------------------------------------- the hunters gather (ADR-0111)

	/** The hunters wait this far from the holder - he attacks within {@value #HOLDER_RANGE}. */
	static final int WAIT_RANGE = 3800;
	/** A hunter this close to the holder is at the gathering (or in the fight). */
	static final int GATHER_RANGE = 4500;
	/** This many attack together (24.12: with 15+ on him the holder fell in seconds, with 1-14 he killed 25-59 in a row) ... */
	static final int GATHER_MIN = 15;
	/** ... a small wave - this share of its living hunters. */
	static final double GATHER_SHARE = 0.6;
	/** The first ones wait for the others this long at most. */
	static final long GATHER_MS = 90_000L;

	/** The gathering against the holder of one weapon (memory only). */
	private static final class Gathering
	{
		String holder = "";
		long since;
		long checked;
		boolean charging;
	}

	/** Weapon item id -> the gathering of its hunters. */
	private static final Map<Integer, Gathering> GATHERINGS = new ConcurrentHashMap<>();

	/** Pure: how many of {@code living} hunters attack together. */
	static int gatherNeed(int living)
	{
		return Math.max(1, Math.min(GATHER_MIN, (int) Math.ceil(living * GATHER_SHARE)));
	}

	/**
	 * Pure: do the hunters attack now. Waiting - when enough of them are there, the first ones waited long enough or the holder is on one of
	 * them already; attacking - until fewer than a third of the needed number is left (the others gather again).
	 */
	static boolean charge(boolean charging, int near, int need, long waitedMs, boolean attacked)
	{
		if (near <= 0)
		{
			return false;
		}
		return charging ? (near * 3) >= need : attacked || (near >= need) || (waitedMs >= GATHER_MS);
	}

	/** {@code true} when the hunters of the weapon go for the holder together; looked at once a second. */
	private static boolean charging(int weaponId, Player holder, long now)
	{
		final Gathering g = GATHERINGS.computeIfAbsent(weaponId, w -> new Gathering());
		synchronized (g)
		{
			if (g.holder.equals(holder.getName()) && ((now - g.checked) < 1000))
			{
				return g.charging;
			}
			if (!g.holder.equals(holder.getName()))
			{
				g.holder = holder.getName(); // The weapon changed hands: the crowd is there already - it goes on at once.
				g.since = 0;
				g.charging = false;
			}
			g.checked = now;
			int living = 0;
			int near = 0;
			AiBot one = null;
			for (Map.Entry<String, Order> e : ORDERS.entrySet())
			{
				final AiBot b = e.getValue().weaponId() == weaponId ? AiBotManager.getInstance().getBot(e.getKey()) : null;
				final Player p = b == null ? null : b.getPlayer();
				if ((p == null) || p.isDead() || (p == holder))
				{
					continue;
				}
				living++;
				if (p.calculateDistance2D(holder) <= GATHER_RANGE)
				{
					near++;
					one = b;
				}
			}
			g.since = near == 0 ? 0 : g.since == 0 ? now : g.since;
			final boolean attacked = (holder.getTarget() instanceof Player prey) && !prey.isDead() && (prey != holder) && ORDERS.containsKey(key(prey.getName())) && (prey.calculateDistance2D(holder) <= HOLDER_RANGE);
			final int need = gatherNeed(living);
			final boolean was = g.charging;
			g.charging = charge(was, near, need, g.since == 0 ? 0 : now - g.since, attacked);
			if (was != g.charging)
			{
				if (one != null)
				{
					dbg(one, "CURSED HUNT: " + (g.charging ? "attack " + holder.getName() + " together" : "too few left against " + holder.getName() + " - gather again") + ": " + near + " there of " + living + " alive, need " + need + (attacked ? ", he attacks" : ""));
				}
				g.since = g.charging || (near == 0) ? 0 : now;
			}
			return g.charging;
		}
	}

	/** The hunt of a bot is over (lower-case name): its order goes, the time stays for {@link #atHunt}. */
	private static void endHunt(String name)
	{
		if (ORDERS.remove(name) != null)
		{
			HUNT_ENDED.put(name, System.currentTimeMillis());
		}
	}

	/** ADR-0111, pure: the bot is on a hunt till {@code until} (0 - none), or its last one ended at {@code ended} (0 - never) not long ago. */
	static boolean atHunt(long until, long ended, long now)
	{
		return ((until > 0) && (now < (until + HUNT_AFTER_MS))) || ((ended > 0) && (now < (ended + HUNT_AFTER_MS)));
	}

	private static boolean atHunt(Player player, long now)
	{
		final String k = key(player.getName());
		final Order o = ORDERS.get(k);
		return atHunt(o == null ? 0 : o.until(), HUNT_ENDED.getOrDefault(k, 0L), now);
	}

	/**
	 * ADR-0111 (25.12: "solve it, but not by fewer hunters"): the hunters of a cursed weapon keep a truce - one does not hit another, whatever
	 * called the fight (a hit of the crowd, a help call, the leader's target, an old feud). Whoever holds the weapon is out of it: everybody
	 * hits him and he hits everybody. A mutual clan war goes on. AiCombat asks it for every fight with a player.
	 */
	static boolean truce(Player me, Player foe)
	{
		if (AiQuestQueue.together(me, foe) && !me.isCursedWeaponEquipped() && !foe.isCursedWeaponEquipped())
		{
			return true; // ADR-0131 (user 26.12): no fights inside the queue for a quest monster.
		}
		if ((me == null) || (foe == null) || (me == foe) || me.isCursedWeaponEquipped() || foe.isCursedWeaponEquipped() || (ORDERS.isEmpty() && HUNT_ENDED.isEmpty()))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		return atHunt(me, now) && atHunt(foe, now) && !AiClanCore.warFoes(me, foe);
	}

	/** ADR-0111: a bot that holds the weapon fights the hunters alone - its clan and friends stay out (a live player's side decides as before). */
	static boolean holderAlone(Player friend, Player enemy)
	{
		return (friend != null) && (enemy != null) && friend.isCursedWeaponEquipped() && AiBotManager.getInstance().isBot(friend) && atHunt(enemy, System.currentTimeMillis());
	}

	/**
	 * ADR-0111 (24.12: 275 of 378 deaths in half an hour around one sword, many by the other hunters): a hunter killed by another hunter in
	 * the crowd around the holder - nobody's hunting place and no offence: no feud, no revenge of the clan, nobody gives way. A clan war's death
	 * stays one. AiBotManager asks it before those rules.
	 */
	static boolean huntDeath(AiBot victim, Player killer)
	{
		final Player me = victim == null ? null : victim.getPlayer();
		if ((me == null) || (killer == null) || (killer == me) || AiClanCore.warFoes(me, killer))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		if (!atHunt(me, now) || !atHunt(killer, now))
		{
			return false;
		}
		dbg(victim, "CURSED HUNT: killed by the other hunter " + killer.getName() + " - no feud, no revenge");
		return true;
	}

	// ---------------------------------------------------------------- the holder

	/** The holder: the nearest player within {@value #HOLDER_RANGE} that is not its own side nor a friend - attacked. */
	private static boolean holderTick(AiBot bot, Player me)
	{
		if (me.isInsideZone(ZoneId.PEACE) || AiSiege.busy(bot))
		{
			return false;
		}
		Player prey = null;
		double best = Double.MAX_VALUE;
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, HOLDER_RANGE))
		{
			if (p.isDead() || p.isInsideZone(ZoneId.PEACE) || p.isInOlympiadMode() || (p.isGM() && p.isInvisible()) || AiCombat.own(me, p) || bot.getCombat().isFriendOf(me, p))
			{
				continue;
			}
			final double d = me.calculateDistance2D(p);
			if (d < best)
			{
				best = d;
				prey = p;
			}
		}
		if (prey == null)
		{
			return false; // Nobody near - it hunts monsters (its own zone) and waits.
		}
		dbg(bot, "CURSED HOLDER (" + me.getCursedWeaponEquippedId() + ", kills " + me.getPkKills() + ") attacks " + prey.getName() + " Lv" + prey.getLevel() + " d=" + (int) best);
		bot.getCombat().engage(prey, "проклятый меч: убивает всех вокруг");
		return true;
	}

	// ---------------------------------------------------------------- the sword on the ground

	/** A dropped cursed weapon within {@value #PICKUP_RANGE}: the nearest free bot walks to it and picks it up. */
	private static boolean pickupTick(AiBot bot, Player me)
	{
		if (!mayPickup(me.getLevel()))
		{
			return false; // Owner 10.12: a holder of level 20 or lower is untouchable (PlayableAI) - a low bot leaves the sword alone.
		}
		for (CursedWeapon cw : CursedWeaponsManager.getInstance().getCursedWeapons())
		{
			if (!cw.isDropped() || cw.isActivated())
			{
				continue;
			}
			final Location at = cw.getWorldPosition();
			if ((at == null) || (Math.hypot(at.getX() - me.getX(), at.getY() - me.getY()) > PICKUP_RANGE) || !free(bot, me))
			{
				continue;
			}
			final Item item = World.getVisibleObjectsInRange(me, Item.class, PICKUP_RANGE, i -> (i.getId() == cw.getItemId()) && i.isSpawned()).stream().findFirst().orElse(null);
			if (item == null)
			{
				continue;
			}
			if (!nearestFree(me, item))
			{
				continue; // Another bot is nearer - it goes.
			}
			bot.setHunting(false);
			if (me.calculateDistance2D(item) > 40)
			{
				final AiMove.Result r = bot.go(item.getX(), item.getY(), item.getZ(), 30, "идёт поднять " + cw.getName());
				if (r == AiMove.Result.BLOCKED)
				{
					me.getAI().setIntentionMoveTo(new Location(item.getX(), item.getY(), item.getZ()));
				}
				return true;
			}
			me.doPickupItem(item);
			if (me.isCursedWeaponEquipped())
			{
				endHunt(key(bot.getName()));
				bot.event("cursed", "поднял" + bot.getPersona().g("", "а") + " " + cw.getName() + " - теперь все вокруг враги");
				LOGGER.info("AiCursed: " + bot.getName() + " (Lv " + me.getLevel() + ") picked up " + cw.getName() + " at " + AiBot.pos(me) + ".");
			}
			return true;
		}
		return false;
	}

	/**
	 * ADR-0056 (owner report 12.12: "a dropped Zariche lay on the ground and nobody came - somebody of 20+ must fly there and pick it
	 * up, Akamanah too"; quiz 12.12: the three nearest): the {@value #FETCHERS} nearest free bots that may pick the sword up
	 * ({@link #mayPickup}) are sent to it from anywhere - on foot within 6 000, else by the gatekeepers (AiJourney, as a hunter goes to
	 * the holder). The first one there picks it up; the others' trips end with the sword off the ground.
	 * @return the indexes of {@code distances} (a negative one - the bot does not fit) of the bots to send, the nearest first
	 */
	static List<Integer> pickFetchers(double[] distances, int alreadySent)
	{
		final List<Integer> idx = new ArrayList<>();
		for (int i = 0; i < distances.length; i++)
		{
			if (distances[i] >= 0)
			{
				idx.add(i);
			}
		}
		idx.sort(Comparator.comparingDouble(i -> distances[i]));
		final int want = Math.max(0, FETCHERS - alreadySent);
		return idx.size() > want ? new ArrayList<>(idx.subList(0, want)) : idx;
	}

	/** dispatch: fetchers for every cursed weapon that lies on the ground. */
	private static void sendFetchers(long now)
	{
		FETCHES.values().removeIf(f -> f.until() < now);
		for (CursedWeapon cw : CursedWeaponsManager.getInstance().getCursedWeapons())
		{
			final Location at = cw.isDropped() && !cw.isActivated() ? cw.getWorldPosition() : null;
			if (at == null)
			{
				FETCHES.values().removeIf(f -> f.weaponId() == cw.getItemId());
				continue;
			}
			int sent = 0;
			for (Fetch f : FETCHES.values())
			{
				if (f.weaponId() == cw.getItemId())
				{
					sent++;
				}
			}
			if (sent >= FETCHERS)
			{
				continue;
			}
			final List<AiBot> bots = new ArrayList<>(AiBotManager.getInstance().getBots());
			final double[] distances = new double[bots.size()];
			for (int i = 0; i < distances.length; i++)
			{
				final AiBot b = bots.get(i);
				final Player p = b.getPlayer();
				final boolean fits = (p != null) && b.isSpawned() && !p.isDead() && mayPickup(p.getLevel()) && free(b, p) && (p.getKarma() == 0) && !ORDERS.containsKey(key(b.getName())) && !FETCHES.containsKey(key(b.getName()));
				distances[i] = fits ? Math.hypot(at.getX() - p.getX(), at.getY() - p.getY()) : -1;
			}
			final List<String> names = new ArrayList<>();
			for (int i : pickFetchers(distances, sent))
			{
				final AiBot b = bots.get(i);
				FETCHES.put(key(b.getName()), new Fetch(cw.getItemId(), now + FETCH_MS));
				names.add(b.getName());
				b.event("cursed", cw.getName() + " лежит на земле (" + AiRoutes.areaName(at.getX(), at.getY()) + ") - спешу поднять его первым");
				dbg(b, "CURSED FETCH: " + cw.getName() + " lies at " + at.getX() + "," + at.getY() + "," + at.getZ() + " (" + (int) distances[i] + " away) - goes to pick it up");
			}
			if (!names.isEmpty())
			{
				LOGGER.info("AiCursed: " + cw.getName() + " lies on the ground at " + at.getX() + "," + at.getY() + "," + at.getZ() + " (" + AiRoutes.areaName(at.getX(), at.getY()) + ") - " + names + " go to pick it up.");
			}
		}
	}

	/** A fetcher: travels to the sword on the ground and picks it up; the sword is taken / gone / the time is out - back to its business. */
	private static boolean fetchTick(AiBot bot, Player me, long now)
	{
		final String key = key(bot.getName());
		final Fetch f = FETCHES.get(key);
		if (f == null)
		{
			return false;
		}
		final CursedWeapon cw = CursedWeaponsManager.getInstance().getCursedWeapon(f.weaponId());
		final Location at = (cw != null) && cw.isDropped() && !cw.isActivated() ? cw.getWorldPosition() : null;
		if ((at == null) || (now > f.until()) || !mayPickup(me.getLevel()))
		{
			FETCHES.remove(key);
			dbg(bot, "CURSED FETCH over: " + (at == null ? "the sword is off the ground" : "the time is out"));
			bot.getMove().reset();
			return false;
		}
		if (!free(bot, me))
		{
			return false;
		}
		bot.setHunting(false);
		final double d = Math.hypot(at.getX() - me.getX(), at.getY() - me.getY());
		if (d <= PICKUP_RANGE)
		{
			final Item item = World.getVisibleObjectsInRange(me, Item.class, PICKUP_RANGE, i -> (i.getId() == cw.getItemId()) && i.isSpawned()).stream().findFirst().orElse(null);
			if ((item != null) && (me.calculateDistance2D(item) <= 40))
			{
				me.doPickupItem(item);
				if (me.isCursedWeaponEquipped())
				{
					FETCHES.remove(key);
					bot.event("cursed", "поднял" + bot.getPersona().g("", "а") + " " + cw.getName() + " - теперь все вокруг враги");
					LOGGER.info("AiCursed: " + bot.getName() + " (Lv " + me.getLevel() + ") came for " + cw.getName() + " and picked it up at " + AiBot.pos(me) + ".");
				}
				return true;
			}
		}
		if (d <= 6000)
		{
			final AiMove.Result r = bot.go(at.getX(), at.getY(), at.getZ(), 30, "идёт поднять " + cw.getName());
			if (r == AiMove.Result.BLOCKED)
			{
				if (d <= PICKUP_RANGE)
				{
					me.getAI().setIntentionMoveTo(new Location(at.getX(), at.getY(), at.getZ()));
					return true;
				}
				FETCHES.remove(key);
				dbg(bot, "CURSED FETCH over: no way to the sword at " + at.getX() + "," + at.getY() + "," + at.getZ());
				return false;
			}
			return true;
		}
		final AiRoutes.Field field = AiRoutes.field(me.getX(), me.getY(), me.getZ(), me.getLevel(), bot.getName());
		final AiJourney.Plan plan = AiJourney.toPoint(AiJourney.reach(field, AiJourney.budget(me.getAdena()), bot.escapeArrival()), at.getX(), at.getY(), at.getZ());
		if (!plan.exists() || plan.walkOnly())
		{
			final AiMove.Result r = bot.go(at.getX(), at.getY(), at.getZ(), 30, "идёт поднять " + cw.getName());
			if ((r == AiMove.Result.BLOCKED) && !plan.exists())
			{
				FETCHES.remove(key);
				dbg(bot, "CURSED FETCH over: no way to the sword at " + at.getX() + "," + at.getY() + "," + at.getZ());
				return false;
			}
			return true;
		}
		if (AiJourney.advance(bot, me, plan, "к проклятому мечу " + cw.getName()) == AiJourney.Step.FAILED)
		{
			FETCHES.remove(key);
			dbg(bot, "CURSED FETCH over: the way to the sword failed: " + AiJourney.lastFailure(bot));
			return false;
		}
		return true;
	}

	/** Not busy with something that may not be dropped (siege, raid, festival, a meeting, reading SoE). */
	private static boolean free(AiBot bot, Player me)
	{
		return !me.isCursedWeaponEquipped() && !bot.isEscaping() && !AiSiege.busy(bot) && !AiRaid.busy(bot) && !AiFestival.busy(bot) && (AiMeet.of(bot) == null) && !me.isInOlympiadMode() && !me.isOnEvent() && !AiCompanion.serving(bot); // Companion (09.12, owner quiz): on service she neither hunts the holder nor picks the weapon up.
	}

	/** {@code me} is the nearest free bot of level {@value #MIN_LEVEL}+ to the item (live players pick it up themselves). */
	private static boolean nearestFree(Player me, Item item)
	{
		final double mine = me.calculateDistance2D(item);
		for (Player p : World.getVisibleObjectsInRange(item, Player.class, (int) mine + 1))
		{
			if ((p == me) || p.isDead())
			{
				continue;
			}
			final AiBot other = AiBotManager.getInstance().getBot(p.getName());
			if ((other != null) && (other.getPlayer() == p) && mayPickup(p.getLevel()) && free(other, p) && (p.calculateDistance2D(item) < mine))
			{
				return false;
			}
		}
		return true;
	}

	// ---------------------------------------------------------------- the aura (core hook H20)

	/** Core 12.12: the life.ini CursedAura value the holders' clients were last told ({@code null} - not looked at yet). */
	private static Boolean _auraTold;

	/**
	 * @param told the value the clients were last told ({@code null} - never looked)
	 * @param aura the value of life.ini now
	 * @return must the holders' packets be sent again (the setting changed while the server runs)
	 */
	static boolean auraChanged(Boolean told, boolean aura)
	{
		return (told != null) && (told.booleanValue() != aura);
	}

	/**
	 * Core 12.12 (owner quiz 12.12): life.ini CursedAura turns the aura of a cursed sword on / off without a relog - after a change
	 * every holder in the world sends his UserInfo / CharInfo again (core hook H20 writes the level of the new setting into them).
	 * The first call only remembers the value: at the start the packets already carry it. Called after //aibot reload and from
	 * {@link #dispatch} (the settings page writes life.ini by itself).
	 */
	static synchronized void auraSync()
	{
		final boolean aura = AiLife.cursedAura();
		final boolean changed = auraChanged(_auraTold, aura);
		_auraTold = aura;
		if (!changed)
		{
			return;
		}
		int told = 0;
		for (CursedWeapon cw : CursedWeaponsManager.getInstance().getCursedWeapons())
		{
			final Player holder = cw.isActivated() ? cw.getPlayer() : null;
			if ((holder != null) && holder.isOnline())
			{
				holder.broadcastUserInfo();
				told++;
			}
		}
		LOGGER.info("AiCursed: life.ini CursedAura is now " + aura + " - " + told + " holder(s) of a cursed weapon sent their info again.");
	}

	// ---------------------------------------------------------------- the hunters

	/**
	 * The waves: for every weapon held by a player (bot or live) - a part of the stronger bots goes for him. Synchronized (owner 10.12):
	 * {@link #cowardOut} may start it from several bots' ticks at once.
	 */
	private static synchronized void dispatch(long now)
	{
		auraSync(); // Core 12.12: life.ini CursedAura changed on the settings page - told within DISPATCH_MS.
		ORDERS.forEach((name, o) ->
		{
			if (o.until() < now)
			{
				endHunt(name);
			}
		});
		HUNT_ENDED.values().removeIf(t -> (now - t) >= HUNT_AFTER_MS);
		WALKS.keySet().removeIf(k -> !ORDERS.containsKey(k));
		sendFetchers(now); // ADR-0056: a sword on the ground - the three nearest go for it.
		for (CursedWeapon cw : CursedWeaponsManager.getInstance().getCursedWeapons())
		{
			final Player holder = cw.isActivated() ? cw.getPlayer() : null;
			if ((holder == null) || !holder.isOnline() || holder.isDead())
			{
				PEACE_SINCE.remove(cw.getItemId());
				COWARD.remove(cw.getItemId());
				continue;
			}
			final boolean inPeace = holder.isInsideZone(ZoneId.PEACE);
			if (!inPeace)
			{
				PEACE_SINCE.remove(cw.getItemId()); // Owner 10.12: out of the peace zone - the coward's clock starts again.
			}
			final boolean coward = holder.getName().equalsIgnoreCase(COWARD.get(cw.getItemId()));
			if (!coward)
			{
				COWARD.remove(cw.getItemId()); // A new holder - the old one's cowardice does not count.
			}
			final boolean newHolder = !holder.getName().equalsIgnoreCase(WAVE_HOLDER.getOrDefault(cw.getItemId(), ""));
			if (!waveDue(LAST_WAVE.getOrDefault(cw.getItemId(), 0L), now, newHolder, coward, inPeace))
			{
				continue;
			}
			wave(cw, holder, now);
		}
	}

	/** Owner 10.12: a holder the last wave left as a coward is out of the peace zone - the waves are looked at right now. */
	private static boolean cowardOut()
	{
		if (COWARD.isEmpty())
		{
			return false;
		}
		for (Map.Entry<Integer, String> e : COWARD.entrySet())
		{
			final CursedWeapon cw = CursedWeaponsManager.getInstance().getCursedWeapon(e.getKey());
			final Player holder = (cw == null) || !cw.isActivated() ? null : cw.getPlayer();
			if ((holder == null) || !holder.getName().equalsIgnoreCase(e.getValue()) || !holder.isInsideZone(ZoneId.PEACE))
			{
				return true; // Gone, a new holder or out of the zone - dispatch sorts it out.
			}
		}
		return false;
	}

	/** One wave of hunters for {@code holder}. */
	private static void wave(CursedWeapon cw, Player holder, long now)
	{
		final List<AiBot> fitting = new ArrayList<>();
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			final Player p = b.getPlayer();
			if ((p == null) || (p == holder) || !b.isSpawned() || p.isDead() || !free(b, p) || AiCombat.own(holder, p) || !strongEnough(p.getLevel(), holder.getLevel()) || ORDERS.containsKey(key(b.getName())))
			{
				continue;
			}
			fitting.add(b);
		}
		LAST_WAVE.put(cw.getItemId(), now);
		WAVE_HOLDER.put(cw.getItemId(), holder.getName());
		COWARD.remove(cw.getItemId()); // Owner 10.12: a new wave - the coward's clock is its own.
		PEACE_SINCE.remove(cw.getItemId());
		final int want = waveSize(fitting.size());
		if (want == 0)
		{
			LOGGER.info("AiCursed: " + cw.getName() + " is held by " + holder.getName() + " (Lv " + holder.getLevel() + ", " + AiRoutes.areaName(holder.getX(), holder.getY()) + ") - no bot strong enough goes for him.");
			return;
		}
		// Whole parties: a party's wish is its most eager member's; the eager ones first (a little chance mixed in).
		final Map<String, List<AiBot>> groups = new LinkedHashMap<>();
		final Map<String, Double> wishes = new ConcurrentHashMap<>();
		for (AiBot b : fitting)
		{
			final Player p = b.getPlayer();
			final String g = p.isInParty() ? "party:" + p.getParty().getLeaderObjectId() : "solo:" + key(b.getName());
			groups.computeIfAbsent(g, k -> new ArrayList<>()).add(b);
			final AiPersona.Traits t = b.getPersona().traits();
			wishes.merge(g, wish(t.bravery(), t.aggression(), t.greed()) + (Rnd.nextDouble() * 0.2), Math::max);
		}
		final List<String> order = new ArrayList<>(groups.keySet());
		order.sort(Comparator.comparingDouble((String g) -> wishes.getOrDefault(g, 0.0)).reversed());
		final List<String> names = new ArrayList<>();
		for (String g : order)
		{
			if (names.size() >= want)
			{
				break;
			}
			final long until = now + huntMs(Rnd.nextDouble());
			for (AiBot b : groups.get(g))
			{
				ORDERS.put(key(b.getName()), new Order(cw.getItemId(), holder.getName(), until));
				names.add(b.getName());
				b.event("cursed", "у " + holder.getName() + " " + cw.getName() + " - иду с другими убить его и забрать меч");
				dbg(b, "CURSED HUNT: " + holder.getName() + " (Lv " + holder.getLevel() + ") holds " + cw.getName() + " - goes for him for " + ((until - now) / 60_000) + " min");
			}
		}
		LOGGER.info("AiCursed: " + cw.getName() + " is held by " + holder.getName() + " (Lv " + holder.getLevel() + ", " + AiRoutes.areaName(holder.getX(), holder.getY()) + ") - " + names.size() + " of " + fitting.size() + " fitting bot(s) go for him: " + names + ".");
	}

	/** A hunter: travels to the holder, fights him; the time is out / the holder is gone - back to its business. */
	private static boolean hunterTick(AiBot bot, Player me, long now)
	{
		final Order o = ORDERS.get(key(bot.getName()));
		if (o == null)
		{
			return false;
		}
		final CursedWeapon cw = CursedWeaponsManager.getInstance().getCursedWeapon(o.weaponId());
		final Player holder = (cw == null) || !cw.isActivated() ? null : cw.getPlayer();
		if ((now > o.until()) || (holder == null) || !holder.isOnline() || holder.isDead() || (holder == me) || AiCombat.own(holder, me))
		{
			endHunt(key(bot.getName()));
			WALKS.remove(key(bot.getName()));
			final String why = now > o.until() ? "время вышло" : (holder == null) || holder.isDead() ? "держатель меча повержен или меч пропал" : "охота окончена";
			bot.event("cursed", "охота на держателя проклятого меча окончена (" + why + ") - возвращаюсь к своим делам");
			dbg(bot, "CURSED HUNT over: " + why);
			bot.getMove().reset();
			return false;
		}
		if (AiSiege.busy(bot) || AiRaid.busy(bot) || bot.isEscaping())
		{
			return false;
		}
		final double d = me.calculateDistance2D(holder);
		final boolean inPeace = holder.isInsideZone(ZoneId.PEACE);
		if (inPeace && (d <= PEACE_NEAR))
		{
			return peaceTick(bot, me, o, holder, d, now);
		}
		if (!inPeace)
		{
			PEACE_SINCE.remove(o.weaponId()); // Owner 10.12: out of the peace zone - the hunt goes on at once, the coward's clock starts again.
			WALKS.remove(key(bot.getName()));
		}
		if ((d <= FIGHT_RANGE) && !inPeace)
		{
			bot.getCombat().engage(holder, "охотится на держателя проклятого меча " + holder.getName());
			return true;
		}
		bot.setHunting(false);
		if (!inPeace && (d <= 6000) && !charging(o.weaponId(), holder, now))
		{
			// ADR-0111: out of his reach until the others are there - one by one they only fall.
			if (d > WAIT_RANGE)
			{
				bot.go(holder.getX(), holder.getY(), holder.getZ(), WAIT_RANGE, "идёт к сбору охотников на держателя проклятого меча " + holder.getName());
			}
			else if (me.isMoving())
			{
				bot.getMove().reset();
				me.stopMove(null);
			}
			return true;
		}
		if (d <= 6000)
		{
			bot.go(holder.getX(), holder.getY(), holder.getZ(), 600, "идёт к держателю проклятого меча " + holder.getName());
			return true;
		}
		final AiRoutes.Field field = AiRoutes.field(me.getX(), me.getY(), me.getZ(), me.getLevel(), bot.getName());
		final AiJourney.Plan plan = AiJourney.toPoint(AiJourney.reach(field, AiJourney.budget(me.getAdena()), bot.escapeArrival()), holder.getX(), holder.getY(), holder.getZ());
		if (!plan.exists() || plan.walkOnly())
		{
			final AiMove.Result r = bot.go(holder.getX(), holder.getY(), holder.getZ(), 600, "идёт к держателю проклятого меча " + holder.getName());
			if ((r == AiMove.Result.BLOCKED) && !plan.exists())
			{
				endHunt(key(bot.getName()));
				dbg(bot, "CURSED HUNT over: no way to " + holder.getName() + " at " + AiBot.pos(holder));
				return false;
			}
			return true;
		}
		if (AiJourney.advance(bot, me, plan, "к держателю проклятого меча " + holder.getName()) == AiJourney.Step.FAILED)
		{
			endHunt(key(bot.getName()));
			dbg(bot, "CURSED HUNT over: the way to " + holder.getName() + " failed: " + AiJourney.lastFailure(bot));
			return false;
		}
		return true;
	}

	/**
	 * Owner 10.12: the holder hides in a peace zone (the guards, no fight there). The hunter does not attack: it walks about him - its own spot
	 * (the angle by its name, so the hunters stand around him, not in a line; {@value #SPOT_MIN_RANGE} - {@value #SPOT_MAX_RANGE} away, a new
	 * one every {@value #SPOT_MIN_MS} - {@value #SPOT_MAX_MS} ms) - and taunts him in the general chat every {@value #TAUNT_MIN_MS} -
	 * {@value #TAUNT_MAX_MS} ms. {@value #PEACE_COWARD_MS} ms in the zone without a break since a hunter found him there - every hunter calls
	 * him a coward and leaves; the next wave goes the moment he steps out (dispatch).
	 */
	private static boolean peaceTick(AiBot bot, Player me, Order o, Player holder, double d, long now)
	{
		final String k = key(bot.getName());
		final long since = PEACE_SINCE.computeIfAbsent(o.weaponId(), w -> now);
		if (cowardDue(since, now))
		{
			AiSocial.sayNear(me, line(FAREWELLS, pickLine(FAREWELLS.length, -1, Rnd.nextDouble()), holder.getName()));
			COWARD.put(o.weaponId(), holder.getName());
			endHunt(k);
			WALKS.remove(k);
			bot.event("cursed", "держатель проклятого меча " + holder.getName() + " прячется в мирной зоне - назвал" + bot.getPersona().g("", "а") + " его трусом и " + bot.getPersona().g("ушёл", "ушла"));
			dbg(bot, "CURSED HUNT over: coward in peace zone (" + holder.getName() + " sat there " + ((now - since) / 1000) + " s)");
			bot.getMove().reset();
			return false;
		}
		final PeaceWalk walk = WALKS.computeIfAbsent(k, n ->
		{
			final PeaceWalk w = new PeaceWalk();
			w.nextTaunt = now + (long) (Rnd.nextDouble() * TAUNT_MIN_MS); // The first taunts of a wave do not all come at once.
			return w;
		});
		bot.setHunting(false);
		if (now >= walk.nextSpot)
		{
			final double angle = spotAngle(bot.getName(), Rnd.nextDouble());
			final int range = spotRange(Rnd.nextDouble());
			walk.x = holder.getX() + (int) (Math.cos(angle) * range);
			walk.y = holder.getY() + (int) (Math.sin(angle) * range);
			walk.nextSpot = now + spotGapMs(Rnd.nextDouble());
		}
		final AiMove.Result r = bot.go(walk.x, walk.y, AiMove.groundZ(walk.x, walk.y, holder.getZ()), 60, "кружит вокруг держателя проклятого меча " + holder.getName() + " в мирной зоне");
		if (r == AiMove.Result.BLOCKED)
		{
			walk.nextSpot = 0; // No way to this spot - another one next tick.
		}
		if ((d <= TAUNT_RANGE) && (now >= walk.nextTaunt))
		{
			walk.lastLine = pickLine(TAUNTS.length, walk.lastLine, Rnd.nextDouble());
			walk.nextTaunt = now + tauntGapMs(Rnd.nextDouble());
			AiSocial.sayNear(me, line(TAUNTS, walk.lastLine, holder.getName()));
			dbg(bot, "CURSED HUNT: " + holder.getName() + " hides in a peace zone (" + ((now - since) / 1000) + " s) - taunts him");
		}
		return true;
	}
}
