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

	/** One bot's hunt for a weapon's holder. */
	private record Order(int weaponId, String holder, long until)
	{
	}

	/** Lower-case bot name -> its hunt. */
	private static final Map<String, Order> ORDERS = new ConcurrentHashMap<>();
	/** Weapon item id -> the last wave (time). */
	private static final Map<Integer, Long> LAST_WAVE = new ConcurrentHashMap<>();
	/** Weapon item id -> the holder of the last wave (a new holder - a new wave sooner). */
	private static final Map<Integer, String> WAVE_HOLDER = new ConcurrentHashMap<>();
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

	/** A bot of {@code level} may hunt a holder of {@code holderLevel}: not {@value #HUNTER_LEVEL_GAP}+ levels weaker. */
	static boolean strongEnough(int level, int holderLevel)
	{
		return level >= (holderLevel - HUNTER_LEVEL_GAP);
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
		if (now >= _nextDispatch)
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
		return !me.isCursedWeaponEquipped() && !bot.isEscaping() && !AiSiege.busy(bot) && !AiRaid.busy(bot) && !AiFestival.busy(bot) && (AiMeet.of(bot) == null) && !me.isInOlympiadMode() && !me.isOnEvent();
	}

	/** {@code me} is the nearest free bot to the item (live players pick it up themselves). */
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
			if ((other != null) && (other.getPlayer() == p) && free(other, p) && (p.calculateDistance2D(item) < mine))
			{
				return false;
			}
		}
		return true;
	}

	// ---------------------------------------------------------------- the hunters

	/** The waves: for every weapon held by a player (bot or live) - a part of the stronger bots goes for him. */
	private static void dispatch(long now)
	{
		ORDERS.values().removeIf(o -> o.until() < now);
		for (CursedWeapon cw : CursedWeaponsManager.getInstance().getCursedWeapons())
		{
			final Player holder = cw.isActivated() ? cw.getPlayer() : null;
			if ((holder == null) || !holder.isOnline() || holder.isDead())
			{
				continue;
			}
			final boolean newHolder = !holder.getName().equalsIgnoreCase(WAVE_HOLDER.getOrDefault(cw.getItemId(), ""));
			if (!waveDue(LAST_WAVE.getOrDefault(cw.getItemId(), 0L), now, newHolder))
			{
				continue;
			}
			wave(cw, holder, now);
		}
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
		if ((d <= FIGHT_RANGE) && !holder.isInsideZone(ZoneId.PEACE))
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
}
