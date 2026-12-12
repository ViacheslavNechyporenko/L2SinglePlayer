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
			ORDERS.remove(key(bot.getName()));
			return holderTick(bot, me);
		}
		if (pickupTick(bot, me))
		{
			return true;
		}
		return hunterTick(bot, me, now);
	}

	/** {@code true} while the bot hunts a holder (AiBot: no town trips, parties or quests meanwhile). */
	static boolean hunting(AiBot bot)
	{
		final Order o = ORDERS.get(key(bot.getName()));
		return (o != null) && (o.until() > System.currentTimeMillis());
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
				ORDERS.remove(key(bot.getName()));
				bot.event("cursed", "поднял" + bot.getPersona().g("", "а") + " " + cw.getName() + " - теперь все вокруг враги");
				LOGGER.info("AiCursed: " + bot.getName() + " (Lv " + me.getLevel() + ") picked up " + cw.getName() + " at " + AiBot.pos(me) + ".");
			}
			return true;
		}
		return false;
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
		ORDERS.values().removeIf(o -> o.until() < now);
		WALKS.keySet().removeIf(k -> !ORDERS.containsKey(k));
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
			ORDERS.remove(key(bot.getName()));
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
		if (d <= 6000)
		{
			bot.go(holder.getX(), holder.getY(), holder.getZ(), 600, "идёт к держателю проклятого меча " + holder.getName());
			return true;
		}
		final AiRoutes.Field field = AiRoutes.field(me.getX(), me.getY(), me.getZ(), me.getLevel());
		final AiJourney.Plan plan = AiJourney.toPoint(AiJourney.reach(field, AiJourney.budget(me.getAdena()), bot.escapeArrival()), holder.getX(), holder.getY(), holder.getZ());
		if (!plan.exists() || plan.walkOnly())
		{
			final AiMove.Result r = bot.go(holder.getX(), holder.getY(), holder.getZ(), 600, "идёт к держателю проклятого меча " + holder.getName());
			if ((r == AiMove.Result.BLOCKED) && !plan.exists())
			{
				ORDERS.remove(key(bot.getName()));
				dbg(bot, "CURSED HUNT over: no way to " + holder.getName() + " at " + AiBot.pos(holder));
				return false;
			}
			return true;
		}
		if (AiJourney.advance(bot, me, plan, "к держателю проклятого меча " + holder.getName()) == AiJourney.Step.FAILED)
		{
			ORDERS.remove(key(bot.getName()));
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
			ORDERS.remove(k);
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
