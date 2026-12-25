/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 03.12 (bug report 29.11 item 3, user quiz 03.12): what falls out of a player at his death (a red name's karma drop) - who picks it
 * up, who gets it back, how long it lies. Body: core calls allowed (World, Item, Player inventory, ThreadPool, CursedWeaponsManager#isCursed).
 * Core 04.12 (user quiz 04.12): a cursed weapon is never written down nor removed (the core's CursedWeapon owns it); the owner always
 * goes to check its death place (no distance limit: walking with a red name, teleports when white); a friend's hand-over is repeated
 * until it went through ({@value #RETURN_BOT_MS} ms for a bot owner).
 * User 25.12: the way back is weighed first. The family: AiPkDrop (this body and the facade - outside only it is named), AiPkDropWeigh (is
 * it worth going, logic), AiPkDropRally (the way there and the called ones, logic).
 */
package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.aibots.AiPkDropWeigh.Goods;
import org.l2jmobius.gameserver.aibots.AiPkDropWeigh.Pick;
import org.l2jmobius.gameserver.aibots.AiPkDropWeigh.Step;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.enums.ItemLocation;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.managers.CursedWeaponsManager;

/**
 * The drop of a player's death (ARCHITECTURE 18zx):
 * <ul>
 * <li><b>Found</b> - {@value #SCAN_DELAY_MS} ms after any player's death (AiBotManager.onCreatureDeath) the items within
 * {@value #SCAN_RANGE} of the body dropped by him at that moment (the core's "dropper" of the item, read by reflection; the drop time
 * as a fallback) are written down: owner, killer, place, time. The core's 5-minute timer of such an item is switched off (drop time 0) -
 * the module removes it after {@value #KEEP_MS} ms ({@link #sweep}), whatever the server's DestroyPlayerDroppedItem /
 * DestroyEquipableItem (user quiz 03.12: "everything disappears after 30 min"). Monster drops keep the core's timer.</li>
 * <li><b>Picked up</b> - by anybody (AiHunt.loot / AiAct.pickup take free items: owner 0 or the bot, the core's drop protection
 * allowing). The owner itself, back on its feet, goes to the place from any distance (Core 04.12, {@link AiPkDropRally#travelOwn}) unless its killer stands there; its
 * party / clan / friends within {@value #FRIEND_RANGE} of the death go for it once the fight there is over ({@value #FRIEND_MS} ms).</li>
 * <li><b>Weighed first</b> (user 25.12, {@link #open}) - AiPkDropWeigh says by the live world given to it: go, clear the monsters around the
 * things ({@link #clear}) and only then pick up; call its own (AiPkDropRally); or let it lie.</li>
 * <li><b>Given back</b> ({@link #onPicked}) - a friend's thing: a live player always gets it back; a bot by the finder's character
 * ({@link #returns}: honor against greed, the clan / party, affinity) - else the finder keeps it. A stranger's thing is the finder's.
 * The hand-over: a bot owner - AiMeet {@link AiMeet.Bring#RETURN} (the finder walks to it); a live player - the finder whispers, walks
 * to him and gives it through a trade ({@link #tick}).</li>
 * </ul>
 */
final class AiPkDrop
{
	private static final Logger LOGGER = Logger.getLogger(AiPkDrop.class.getName());

	/** User quiz 03.12: a player's death drop nobody took disappears after this long. */
	static final long KEEP_MS = 30 * 60_000L;
	private static final long SCAN_DELAY_MS = 1500;
	static final int SCAN_RANGE = 300;
	/** The drop time of an item may differ from the death by this much (the fallback when the dropper is not readable). */
	private static final long DROP_TIME_SLACK_MS = 2500;
	/** Friends of the dead this close to the body go for his things. */
	static final int FRIEND_RANGE = 2000;
	static final long FRIEND_MS = 5 * 60_000L;
	/** Nobody goes to the things while the killer stands this close to them. */
	static final int KILLER_NEAR = 2000;
	static final int ARRIVE = 250;
	/** Core 04.12: the owner at this distance from its death place has "checked the place" (things there or not). */
	static final int PLACE_CHECKED = 350;
	private static final int PICK_RANGE = 600;
	private static final long SWEEP_MS = 60_000;
	/**
	 * Core 04.12 (user quiz 04.12: "repeat until it goes through, 20 minutes, then keep it"): a finder tries to hand a friend's things over
	 * to a bot owner for this long (a meeting that fell through - the owner died on the way - is tried again after {@link #RETRY_MS}).
	 */
	static final long RETURN_BOT_MS = 20 * 60_000L;
	/** A live player always gets his things back (quiz 03.12): the finder tries for this long. */
	static final long RETURN_PLAYER_MS = 60 * 60_000L;
	static final long RETRY_MS = 2 * 60_000L;
	/** A hand-over meeting with no answer from AiMeet for this long is taken for a failed one (a lost callback, a restart of the meeting). */
	private static final long MEETING_LOST_MS = 15 * 60_000L;
	/** A live player farther than this: the finder whispers and waits (hunts) until he comes nearer. */
	private static final int PLAYER_WALK = 20_000;
	private static final int TRADE_RANGE = 120;

	/** The monsters of the place are on the same floor. */
	private static final int FLOOR = 400;
	/** A monster in sight within this is given to the autoplay, a farther one is walked to. */
	private static final int HIT_RANGE = 900;

	/** One thing that fell out of a player; {@code gear} - a weapon, armor or jewel; {@code worth} - by the reference price, adena. */
	record Drop(int objectId, int itemId, String itemName, long count, String owner, String killer, int x, int y, int z, long at, boolean gear, long worth)
	{
	}

	/** Things a finder owes their owner. */
	static final class Debt
	{
		final String owner;
		final Map<Integer, Integer> goods = new LinkedHashMap<>();
		final long since = System.currentTimeMillis();
		long nextTry;
		boolean told;
		/** Core 04.12: a hand-over meeting runs (AiMeet RETURN) since then; 0 - none. The debt stays until the meeting went through. */
		long meetingSince;
		int meetings;

		Debt(String owner)
		{
			this.owner = owner;
		}
	}

	/**
	 * Core 04.12 (pure, harness): the hand-over of a friend's things is still tried - a bot owner for {@link #RETURN_BOT_MS}, a live player
	 * for {@link #RETURN_PLAYER_MS} since the pick-up.
	 */
	static boolean stillOwed(long since, long now, boolean livePlayer)
	{
		return (now - since) <= (livePlayer ? RETURN_PLAYER_MS : RETURN_BOT_MS);
	}

	/** Core 04.12 (pure, harness): the owner has checked its death place - it stands this close to it. */
	static boolean placeChecked(double distance)
	{
		return distance <= PLACE_CHECKED;
	}

	/** Item object id -> the drop (until it is picked up or removed). */
	private static final Map<Integer, Drop> DROPS = new ConcurrentHashMap<>();
	/** Lower-case finder name -> what it owes and to whom. */
	private static final Map<String, Debt> DEBTS = new ConcurrentHashMap<>();
	private static final AtomicBoolean SWEEP_ON = new AtomicBoolean();
	private static volatile Field _dropper;
	private static volatile boolean _dropperTried;

	private AiPkDrop()
	{
	}

	static String key(String name)
	{
		return name == null ? "" : name.toLowerCase(Locale.ROOT);
	}

	static void dbg(String bot, String text)
	{
		if (AiDebugLog.on(bot))
		{
			AiDebugLog.log(bot, "LOOT", text);
		}
	}

	// ---------------------------------------------------------------- pure rules (harness)

	/**
	 * User quiz 03.12 (pure): does a bot give a friend's thing back? Honor against greed, +0.3 for the same party / clan, + affinity / 200
	 * (at most +0.5): 0.2 and more - it gives it back.
	 */
	static boolean returns(double honor, double greed, int affinity, boolean side)
	{
		return ((honor - greed) + (side ? 0.3 : 0) + (Math.max(0, Math.min(100, affinity)) / 200.0)) >= 0.2;
	}

	/** Pure: the drop lay long enough to disappear. */
	static boolean expired(long at, long now)
	{
		return (now - at) > KEEP_MS;
	}

	// ---------------------------------------------------------------- found

	/** AiBotManager.onCreatureDeath: a player died (a bot or a live player) - his drop is looked for a moment later. */
	static void onPlayerDeath(Player victim, Creature killer)
	{
		if (victim == null)
		{
			return;
		}
		if (SWEEP_ON.compareAndSet(false, true))
		{
			ThreadPool.scheduleAtFixedRate(AiPkDrop::sweep, SWEEP_MS, SWEEP_MS);
		}
		final long at = System.currentTimeMillis();
		final int x = victim.getX();
		final int y = victim.getY();
		final int z = victim.getZ();
		final String killerName = killer == null ? "" : killer.getName();
		final int killerLevel = killer instanceof Monster ? killer.getLevel() : 0; // User 25.12: a player / a guard is not weighed by its level.
		final int killerId = killer instanceof Monster ? killer.getObjectId() : 0;
		final Pick way = AiPkDropWeigh.PICKS.get(key(victim.getName()));
		if ((way != null) && way.died(at))
		{
			if (way.own)
			{
				dbg(victim.getName(), "PK DROP: died on the way to my things (killed by " + (killerName.isEmpty() ? "?" : killerName) + ") - attempt " + way.attempts + " of " + AiPkDropWeigh.MAX_ATTEMPTS + " spent");
			}
			else
			{
				AiPkDropWeigh.PICKS.remove(key(victim.getName()), way); // A friend tries once.
			}
		}
		ThreadPool.schedule(() ->
		{
			try
			{
				scan(victim, killerName, killerLevel, killerId, x, y, z, at);
			}
			catch (Exception e)
			{
				LOGGER.warning("AiPkDrop: scan after the death of " + victim.getName() + " failed: " + e);
			}
		}, SCAN_DELAY_MS);
	}

	private static void scan(Player victim, String killer, int killerLevel, int killerId, int x, int y, int z, long at)
	{
		if (Math.hypot(victim.getX() - x, victim.getY() - y) > 100)
		{
			return; // Gone from the place already (to the village): the items are not looked for (rare).
		}
		final StringBuilder list = new StringBuilder();
		int n = 0;
		for (Item i : World.getVisibleObjectsInRange(victim, Item.class, SCAN_RANGE))
		{
			if (!i.isSpawned() || DROPS.containsKey(i.getObjectId()) || (i.getItemLocation() != ItemLocation.VOID))
			{
				continue;
			}
			if (CursedWeaponsManager.getInstance().isCursed(i.getId()))
			{
				continue; // Core 04.12 (04.12 run: Akamanah of Rylnyr "removed" after 30 min while the core still kept it as dropped): the core owns it.
			}
			final int dropper = dropperOf(i);
			if ((dropper != 0) ? (dropper != victim.getObjectId()) : (Math.abs(i.getDropTime() - at) > DROP_TIME_SLACK_MS))
			{
				continue;
			}
			if (AiCompanion.keeps(victim, i))
			{
				// ADR-0089 (owner quiz 20.12: "what is given does not drop at death"): a thing of the companion's kit is nobody's to pick up -
				// it leaves the ground at once, and the next round of her service gives the piece again (the kit of the companion).
				i.decayMe();
				dbg(victim.getName(), "PK DROP: " + i.getName() + " of the kit fell out - removed from the ground, given again by the service");
				continue;
			}
			DROPS.put(i.getObjectId(), new Drop(i.getObjectId(), i.getId(), i.getName(), i.getCount(), victim.getName(), killer, i.getX(), i.getY(), i.getZ(), at, i.getTemplate().isEquipable(), i.getCount() * AiPkDropWeigh.unitWorth(i.getId())));
			i.setDropTime(0); // The core's timer (ItemsAutoDestroyTaskManager) lets it go; this class removes it after KEEP_MS.
			n++;
			if (list.length() < 300)
			{
				list.append(list.length() == 0 ? "" : ", ").append(i.getName()).append(i.getCount() > 1 ? " x" + i.getCount() : "");
			}
		}
		if (n == 0)
		{
			return;
		}
		LOGGER.info("AiPkDrop: " + n + " item(s) fell out of " + victim.getName() + " (killed by " + (killer.isEmpty() ? "?" : killer) + ") at " + x + "," + y + "," + z + ": " + list + ".");
		final int[] near = levels(guards(victim, x, y, z)); // User 25.12: what stood around the body - the bot weighs it before it comes back.
		final AiBot owner = AiBotManager.getInstance().getBot(victim.getName());
		if ((owner != null) && (owner.getPlayer() == victim))
		{
			final Pick fresh = new Pick(victim.getName(), true, x, y, z, at + KEEP_MS, killerLevel, killerId, near);
			final Pick old = AiPkDropWeigh.PICKS.get(key(victim.getName()));
			fresh.goOnFrom(old, at);
			if ((old == null) || !old.own || (old.until < at) || !AiPkDropWeigh.dear(goods(old, x, y)) || AiPkDropWeigh.dear(goods(fresh, x, y)))
			{
				AiPkDropWeigh.PICKS.put(key(victim.getName()), fresh); // Else a trifle fell out on the way to a dear thing: the dear one stays the aim.
			}
			owner.event("loot", "при смерти выпало: " + list + " - вернусь подобрать, если там будет тихо");
			dbg(owner.getName(), "PK DROP: fell out of me: " + list + " at " + x + "," + y + "," + z + " - will go back for it");
		}
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			final Player p = b.getPlayer();
			if ((p == null) || (p == victim) || !b.isSpawned() || p.isDead() || (Math.hypot(p.getX() - x, p.getY() - y) > FRIEND_RANGE) || !b.getCombat().isFriendOf(p, victim) || key(p.getName()).equals(key(killer)) || AiCompanion.serving(b))
			{
				continue; // Companion (09.12, owner quiz): on service she picks up no one's drop for them.
			}
			AiPkDropWeigh.PICKS.putIfAbsent(key(p.getName()), new Pick(victim.getName(), false, x, y, z, at + FRIEND_MS, killerLevel, killerId, near));
			dbg(b.getName(), "PK DROP: " + victim.getName() + " (a friend) lost " + list + " here - picks it up when the fight is over");
		}
	}

	/** User 25.12: live aggressive monsters within {@link AiPkDropWeigh#GUARD_RANGE} of a point near {@code eyes} (within {@link AiPkDropWeigh#APPROACH}), on its floor. */
	private static List<Monster> guards(Player eyes, int x, int y, int z)
	{
		return World.getVisibleObjectsInRange(eyes, Monster.class, AiPkDropWeigh.APPROACH + AiPkDropWeigh.GUARD_RANGE, m -> !m.isAlikeDead() && m.isAggressive() && (Math.hypot(m.getX() - x, m.getY() - y) <= AiPkDropWeigh.GUARD_RANGE) && (Math.abs(m.getZ() - z) < FLOOR));
	}

	private static int[] levels(List<Monster> monsters)
	{
		return monsters.stream().mapToInt(m -> m.isRaid() ? AiPkDropWeigh.RAID_LEVEL : m.getLevel()).toArray();
	}

	/** User 25.12: what of the owner's things still lies at this place, the nearest to a point first. */
	private static Goods goods(Pick pick, int fromX, int fromY)
	{
		return AiPkDropWeigh.goods(DROPS.values(), pick, fromX, fromY);
	}

	/** The core's "dropper" of a dropped item (Item#_dropperObjectId has no getter): 0 if not readable. */
	private static int dropperOf(Item item)
	{
		if (!_dropperTried)
		{
			_dropperTried = true;
			try
			{
				final Field f = Item.class.getDeclaredField("_dropperObjectId");
				f.setAccessible(true);
				_dropper = f;
			}
			catch (Exception e)
			{
				LOGGER.warning("AiPkDrop: Item._dropperObjectId is not readable (" + e + ") - the drop time decides.");
			}
		}
		final Field f = _dropper;
		if (f == null)
		{
			return 0;
		}
		try
		{
			return f.getInt(item);
		}
		catch (Exception e)
		{
			return 0;
		}
	}

	/**
	 * Core 03.12: an item on the ground this bot may pick up - nobody's (a player's death drop, a monster's drop after its 15 s), its own or
	 * its looting party's, and the core's drop protection lets it (the old filter took only items without the core's "do not auto-destroy"
	 * flag - every player's drop has it when DestroyPlayerDroppedItem = False or it is worn gear: nobody picked those up, not even the owner).
	 */
	static boolean free(Item i, Player me)
	{
		final int owner = i.getOwnerId();
		return ((owner == 0) || (owner == me.getObjectId()) || me.isInLooterParty(owner)) && i.getDropProtection().tryPickUp(me);
	}

	/** The written-down drop of this item, or {@code null}. */
	static Drop of(Item item)
	{
		return item == null ? null : DROPS.get(item.getObjectId());
	}

	// ---------------------------------------------------------------- removed after KEEP_MS

	private static void sweep()
	{
		try
		{
			final long now = System.currentTimeMillis();
			int removed = 0;
			for (Drop d : DROPS.values())
			{
				final WorldObject o = World.findObject(d.objectId());
				if (!(o instanceof Item item) || !item.isSpawned() || (item.getItemLocation() != ItemLocation.VOID))
				{
					DROPS.remove(d.objectId()); // Picked up by somebody (or gone).
					continue;
				}
				if (CursedWeaponsManager.getInstance().isCursed(item.getId()))
				{
					DROPS.remove(d.objectId()); // Core 04.12: never removed here - the core's CursedWeapon ends its life itself.
					continue;
				}
				if (expired(d.at(), now))
				{
					DROPS.remove(d.objectId());
					item.decayMe();
					removed++;
				}
			}
			if (removed > 0)
			{
				LOGGER.info("AiPkDrop: " + removed + " item(s) of players' deaths lay " + (KEEP_MS / 60_000) + " min - removed.");
			}
			AiPkDropWeigh.PICKS.values().removeIf(p -> p.until < now);
			AiPkDropRally.sweep();
			DEBTS.entrySet().removeIf(e -> (now - e.getValue().since) > (RETURN_PLAYER_MS + KEEP_MS));
		}
		catch (Exception e)
		{
			LOGGER.warning("AiPkDrop: sweep failed: " + e);
		}
	}

	// ---------------------------------------------------------------- picked up

	/**
	 * A bot picked up a written-down drop (AiHunt.loot, AiAct.pickup, the way to it here): its own - glad; a friend's - give it back or
	 * keep it ({@link #returns}); a stranger's - its own now.
	 */
	static void onPicked(AiBot bot, Player me, Drop d)
	{
		if ((d == null) || (me == null))
		{
			return;
		}
		DROPS.remove(d.objectId());
		final String thing = d.itemName() + (d.count() > 1 ? " x" + d.count() : "");
		if (key(d.owner()).equals(key(me.getName())))
		{
			bot.event("loot", "подобрал" + bot.getPersona().g("", "а") + " своё выпавшее: " + thing);
			dbg(bot.getName(), "PK DROP: picked up my own " + thing);
			return;
		}
		final Player owner = World.getPlayer(d.owner());
		final AiBot ownerBot = AiBotManager.getInstance().getBot(d.owner());
		final boolean live = (owner != null) && (ownerBot == null);
		final boolean friend = (owner != null) && bot.getCombat().isFriendOf(me, owner);
		final AiPersona.Traits t = bot.getPersona().traits();
		final boolean back = friend && (live || returns(t.honor(), t.greed(), bot.getPersona().affinity(d.owner()), AiCombat.helpSide(me, owner)));
		if (!back)
		{
			bot.event("loot", "подобрал" + bot.getPersona().g("", "а") + " выпавшее у " + d.owner() + ": " + thing + (friend ? " - оставлю себе" : ""));
			if (friend)
			{
				bot.getPersona().remember("подобрал" + bot.getPersona().g("", "а") + " вещи " + d.owner() + " после " + bot.getPersona().g("его", "её") + " смерти и оставил" + bot.getPersona().g("", "а") + " себе: " + thing, d.owner());
			}
			dbg(bot.getName(), "PK DROP: picked up " + thing + " of " + d.owner() + (friend ? " (a friend) - keeps it (greed " + t.greed() + ", honor " + t.honor() + ")" : " (a stranger) - mine now"));
			return;
		}
		final Debt debt = DEBTS.computeIfAbsent(key(me.getName()), k -> new Debt(d.owner()));
		if (!key(debt.owner).equals(key(d.owner())))
		{
			bot.event("loot", "подобрал" + bot.getPersona().g("", "а") + " выпавшее у " + d.owner() + ": " + thing + " - пока занят" + bot.getPersona().g("", "а") + " вещами " + debt.owner + ", оставлю себе");
			return; // One owner at a time.
		}
		debt.goods.merge(d.itemId(), (int) Math.min(Integer.MAX_VALUE, d.count()), Integer::sum);
		bot.manualGear(); // Not to wear the owed ring / armor meanwhile (its own gear choice waits 30 min).
		bot.event("loot", "подобрал" + bot.getPersona().g("", "а") + " выпавшее у " + d.owner() + ": " + thing + " - верну");
		dbg(bot.getName(), "PK DROP: picked up " + thing + " of " + d.owner() + " (a friend" + (live ? ", a live player" : "") + ") - gives it back");
	}

	// ---------------------------------------------------------------- every tick (AiBot, after the meeting)

	/** @return {@code true} if a way to dropped things or a hand-over to a live player drives the bot this tick */
	static boolean tick(AiBot bot, Player me)
	{
		if ((me == null) || me.isDead() || bot.isEscaping() || bot.getCombat().isFighting() || bot.isUnderAttack() || (AiMeet.of(bot) != null) || AiSiege.busy(bot) || AiRaid.busy(bot))
		{
			return false;
		}
		final Debt debt = DEBTS.get(key(me.getName()));
		if ((debt != null) && handOver(bot, me, debt))
		{
			return true;
		}
		final AiPkDropRally.Rally rally = AiPkDropRally.of(me);
		if ((rally != null) && AiPkDropRally.called(rally, me))
		{
			return AiPkDropRally.rallyStep(bot, me, rally) == Step.HOLD; // User 25.12: called to help - with the others.
		}
		final Pick pick = AiPkDropWeigh.PICKS.get(key(me.getName()));
		return (pick != null) && goPick(bot, me, pick);
	}

	/** A finder with a friend's things: a bot owner - a meeting; a live player - walk to him and trade. */
	private static boolean handOver(AiBot bot, Player me, Debt debt)
	{
		final long now = System.currentTimeMillis();
		final AiBot ownerBotNow = AiBotManager.getInstance().getBot(debt.owner);
		if (debt.meetingSince > 0)
		{
			if ((now - debt.meetingSince) < MEETING_LOST_MS)
			{
				return false; // Core 04.12: the hand-over meeting runs - its end (AiMeet.end -> onReturnEnd) decides.
			}
			debt.meetingSince = 0; // No answer for long - taken for a failed one, tried again below.
		}
		if (!stillOwed(debt.since, now, ownerBotNow == null))
		{
			DEBTS.remove(key(me.getName()));
			bot.event("loot", "так и не смог" + bot.getPersona().g("", "ла") + " отдать " + debt.owner + " - " + AiMarket.describe(debt.goods) + " оставлю себе");
			bot.getPersona().remember("пытал" + bot.getPersona().g("ся", "ась") + " вернуть " + debt.owner + " выпавшее при смерти (" + AiMarket.describe(debt.goods) + "), но так и не вышло - оставил" + bot.getPersona().g("", "а") + " себе", debt.owner);
			dbg(bot.getName(), "PK DROP: gave up handing " + AiMarket.describe(debt.goods) + " over to " + debt.owner + " after " + debt.meetings + " meeting(s) - keeps it");
			return false;
		}
		if (now < debt.nextTry)
		{
			return false;
		}
		final Map<Integer, Integer> goods = owedInBag(me, debt);
		if (goods.isEmpty())
		{
			DEBTS.remove(key(me.getName()));
			dbg(bot.getName(), "PK DROP: the things of " + debt.owner + " are not in my bag any more - nothing to give back");
			return false;
		}
		final Player owner = World.getPlayer(debt.owner);
		if ((owner == null) || !owner.isOnline())
		{
			debt.nextTry = now + RETRY_MS;
			return false;
		}
		final AiBot ownerBot = AiBotManager.getInstance().getBot(debt.owner);
		if (ownerBot != null)
		{
			if (owner.isDead() || (AiMeet.of(ownerBot) != null))
			{
				debt.nextTry = now + RETRY_MS;
				return false;
			}
			unequip(me, goods);
			// Core 04.12 (04.12 run: Torys47 -> Galin35, the owner died on the way, the debt was already gone - the adena stayed): the debt
			// lives until the meeting went through (onReturnEnd).
			if (AiMeet.startBring(ownerBot, bot, goods, 0, AiMeet.Bring.RETURN, "вернуть выпавшее при смерти") != null)
			{
				debt.meetingSince = now;
				debt.meetings++;
			}
			else
			{
				debt.nextTry = now + RETRY_MS;
			}
			return false; // The meeting drives both from the next tick.
		}
		// A live player: always given back.
		final double dist = me.calculateDistance3D(owner);
		if (!debt.told)
		{
			debt.told = true;
			AiSocial.whisper(me, owner, pick("Подобрал" + bot.getPersona().g("", "а") + " твоё после смерти: " + AiMarket.describe(goods) + ". Иду к тебе, отдам.", "Твои вещи у меня (" + AiMarket.describe(goods) + ") - не бросать же. Сейчас принесу."));
		}
		if (dist > PLAYER_WALK)
		{
			debt.nextTry = now + RETRY_MS; // Far away - hunts meanwhile, tries again.
			return false;
		}
		if (dist > TRADE_RANGE)
		{
			bot.setHunting(false);
			final AiMove.Result r = bot.go(owner.getX(), owner.getY(), owner.getZ(), TRADE_RANGE - 40, "несёт " + owner.getName() + " его выпавшие вещи");
			if (r == AiMove.Result.BLOCKED)
			{
				debt.nextTry = now + RETRY_MS;
				return false;
			}
			return true;
		}
		if (me.isInCombat() || owner.isInCombat() || owner.isProcessingTransaction() || me.isProcessingTransaction())
		{
			return true; // Next to him - waits for calm.
		}
		unequip(me, goods);
		final StringBuilder given = new StringBuilder();
		for (Map.Entry<Integer, Integer> e : goods.entrySet())
		{
			final int got = AiSocial.giveItem(me, owner, e.getKey(), e.getValue());
			if (got > 0)
			{
				given.append(given.length() == 0 ? "" : ", ").append(AiBrain.itemName(e.getKey())).append(got > 1 ? " x" + got : "");
				debt.goods.computeIfPresent(e.getKey(), (k, v) -> (v - got) > 0 ? v - got : null);
			}
		}
		if (given.length() > 0)
		{
			AiSocial.sayNear(me, pick("Держи, " + owner.getName() + ", это твоё: " + given + ".", "Вот, подобрал" + bot.getPersona().g("", "а") + " за тобой: " + given + ".", "Твоё, забирай. Своих не бросаем."));
			bot.getPersona().remember("вернул" + bot.getPersona().g("", "а") + " " + owner.getName() + " вещи, выпавшие при смерти: " + given, owner.getName());
			bot.event("help", "вернул" + bot.getPersona().g("", "а") + " " + owner.getName() + " выпавшее: " + given);
			LOGGER.info("AiBot: " + bot.getName() + " returned " + given + " to " + owner.getName() + " (dropped at a death).");
		}
		if (debt.goods.isEmpty() || (given.length() == 0))
		{
			DEBTS.remove(key(me.getName()));
		}
		return true;
	}

	/**
	 * Core 04.12 (AiMeet.end of a {@link AiMeet.Bring#RETURN} meeting): handed over - the debt is closed; fell through (the owner died on
	 * the way, left the game) - the finder tries again after {@link #RETRY_MS}, while {@link #stillOwed}.
	 */
	static void onReturnEnd(AiBot finder, AiBot owner, boolean success)
	{
		final Debt debt = DEBTS.get(key(finder.getName()));
		if ((debt == null) || !key(debt.owner).equals(key(owner.getName())))
		{
			return;
		}
		debt.meetingSince = 0;
		if (success)
		{
			DEBTS.remove(key(finder.getName())); // The meeting gave what it carried (its own adena of the same id is not "owed" any more).
			dbg(finder.getName(), "PK DROP: handed " + debt.owner + " his things over (meeting " + debt.meetings + ")");
			return;
		}
		debt.nextTry = System.currentTimeMillis() + RETRY_MS;
		dbg(finder.getName(), "PK DROP: the hand-over to " + debt.owner + " fell through (meeting " + debt.meetings + ") - tries again in " + (RETRY_MS / 60_000) + " min (until " + (RETURN_BOT_MS / 60_000) + " min after the pick-up)");
	}

	// ---------------------------------------------------------------- ADR-0086: how fast the karma goes (kills and deaths)

	/** The core's RateKarmaLost as the core read it (kept at the first plug: life.ini KarmaWashRate 1 puts it back). */
	private static volatile float _coreKarmaRate = Float.NaN;
	/** The module takes its share of the karma this long after the death - the core has taken its quarter by then (Player.doDie), ms. */
	private static final long KARMA_DEATH_DELAY_MS = 1500;

	/**
	 * ADR-0086 (owner quiz 19.12: "make the karma rates much higher - they cannot wash it off at all; 2-3 monster kills"): the core
	 * divides the experience of a kill by RatesConfig.RATE_KARMA_LOST (Formulas.calculateKarmaLost) - the module writes RateXp / rate
	 * there ({@link AiKarma#washDivisor}); for the bots and the live players alike. Called after every read of life.ini.
	 */
	static void plugKarmaWash(int rate)
	{
		try
		{
			if (Float.isNaN(_coreKarmaRate))
			{
				_coreKarmaRate = RatesConfig.RATE_KARMA_LOST;
			}
			final float value = AiKarma.washDivisor(RatesConfig.RATE_XP, _coreKarmaRate, rate);
			if (RatesConfig.RATE_KARMA_LOST != value)
			{
				RatesConfig.RATE_KARMA_LOST = value;
				LOGGER.info("AiPkDrop: life.ini KarmaWashRate = " + rate + " - a monster kill washes the karma off " + (rate <= 1 ? "as in the core" : rate + " times faster than the core") + " (the core's RateKarmaLost is " + value + " now, RateXp " + RatesConfig.RATE_XP + ").");
			}
		}
		catch (RuntimeException | LinkageError e)
		{
			LOGGER.warning("AiPkDrop: the karma rate of a monster kill stays the core's own - " + e);
		}
	}

	/**
	 * ADR-0086 (owner quiz 19.12: "...or deaths"): a death takes life.ini KarmaDeathLossPercent of the karma. The core takes a quarter
	 * itself (Player.doDie); the rest is taken here a moment later ({@link AiKarma#afterDeath}). A bot or a live player; never the
	 * holder of a cursed weapon (its karma is the weapon's).
	 */
	static void karmaAtDeath(Player player)
	{
		final int loss = AiLife.karmaDeathLoss();
		if ((player == null) || (loss <= AiKarma.CORE_DEATH_LOSS) || (player.getKarma() <= 0) || (player.getKarma() >= AiKarma.CURSED_KARMA_FROM) || player.isCursedWeaponEquipped())
		{
			return;
		}
		ThreadPool.schedule(() ->
		{
			try
			{
				final int was = player.getKarma();
				if ((was <= 0) || (was >= AiKarma.CURSED_KARMA_FROM) || player.isCursedWeaponEquipped())
				{
					return;
				}
				final int left = AiKarma.afterDeath(was, loss);
				if (left < was)
				{
					player.setKarma(left);
					dbg(player.getName(), "KARMA after the death: " + was + " -> " + left + " (life.ini KarmaDeathLossPercent " + loss + ")");
				}
			}
			catch (RuntimeException e)
			{
				LOGGER.warning("AiPkDrop: the karma of " + player.getName() + " after its death: " + e);
			}
		}, KARMA_DEATH_DELAY_MS);
	}

	/** The owed things the finder still has (worn ones count - they are taken off before the hand-over). */
	private static Map<Integer, Integer> owedInBag(Player me, Debt debt)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		for (Map.Entry<Integer, Integer> e : debt.goods.entrySet())
		{
			final long have = me.getInventory().getInventoryItemCount(e.getKey(), -1, true);
			final int n = (int) Math.min(e.getValue(), have);
			if (n > 0)
			{
				out.put(e.getKey(), n);
			}
		}
		return out;
	}

	/** Takes off a worn owed thing (the trade gives only unworn ones). */
	private static void unequip(Player me, Map<Integer, Integer> goods)
	{
		for (Item it : me.getInventory().getItems())
		{
			if (it.isEquipped() && goods.containsKey(it.getId()) && AiSocial.mayChange(me, it)) // ADR-0055: never out of a cursed weapon holder's hands.
			{
				me.getInventory().unEquipItemInSlot(it.getLocationSlot());
			}
		}
	}

	/**
	 * The way to dropped things (its own after the death, a friend's after his): walk there, pick them up one by one. Core 04.12 (user quiz
	 * 04.12: "it must check the place of the drop - taken by somebody or gone, but checked"): the owner goes from any distance
	 * ({@link AiPkDropRally#travelOwn}) and, with nothing of its own written down any more, still walks to the place and only then knows it is gone.
	 * User 25.12: every step only while the place is open to it ({@link #open}).
	 */
	private static boolean goPick(AiBot bot, Player me, Pick pick)
	{
		final long now = System.currentTimeMillis();
		if (now > pick.until)
		{
			AiPkDropWeigh.PICKS.remove(key(me.getName()));
			if (pick.own)
			{
				dbg(bot.getName(), "PK DROP: did not get to my death place in " + (KEEP_MS / 60_000) + " min - whatever lay there is gone");
			}
			return false;
		}
		final Goods goods = goods(pick, me.getX(), me.getY());
		final Drop target = goods.nearest();
		final double best = goods.dist();
		if (target == null)
		{
			final double toPlace = Math.hypot(pick.x - me.getX(), pick.y - me.getY());
			if (pick.own && !placeChecked(toPlace))
			{
				final Step open = open(bot, me, pick, goods, pick.x, pick.y, pick.z, toPlace);
				if (open != Step.OPEN)
				{
					return open == Step.HOLD;
				}
				return AiPkDropRally.travelOwn(bot, me, pick, pick.x, pick.y, pick.z, "идёт проверить место своей смерти");
			}
			AiPkDropWeigh.gone(bot, me, pick);
			return false;
		}
		final Player k = goods.killer().isEmpty() ? null : World.getPlayer(goods.killer());
		if ((k != null) && !k.isDead() && (Math.hypot(k.getX() - pick.x, k.getY() - pick.y) < KILLER_NEAR) && !AiCombat.helpSide(me, k))
		{
			return false; // The killer is still there - not now (the hunt goes on; tried again on the next ticks).
		}
		final WorldObject o = World.findObject(target.objectId());
		if (!(o instanceof Item item) || !item.isSpawned())
		{
			DROPS.remove(target.objectId());
			return false;
		}
		final Step open = open(bot, me, pick, goods, target.x(), target.y(), target.z(), best);
		if (open != Step.OPEN)
		{
			return open == Step.HOLD;
		}
		if (best > PICK_RANGE)
		{
			if (pick.own)
			{
				return AiPkDropRally.travelOwn(bot, me, pick, target.x(), target.y(), target.z(), "идёт подобрать своё выпавшее");
			}
			bot.setHunting(false);
			final AiMove.Result r = bot.go(target.x(), target.y(), target.z(), ARRIVE, "идёт поднять выпавшее у " + pick.owner);
			if (r == AiMove.Result.BLOCKED)
			{
				AiPkDropWeigh.PICKS.remove(key(me.getName()));
				dbg(bot.getName(), "PK DROP: no way to the things of " + pick.owner + " at " + target.x() + "," + target.y() + " - left");
				return false;
			}
			return true;
		}
		if (me.calculateDistance2D(item) > 20)
		{
			bot.setHunting(false);
			if (!me.isMoving())
			{
				me.getAI().setIntentionMoveTo(item);
			}
			return true;
		}
		me.doPickupItem(item);
		if (!item.isSpawned())
		{
			onPicked(bot, me, target);
		}
		else
		{
			DROPS.remove(target.objectId()); // The core refused it (another's drop protection) - not tried again.
		}
		return true;
	}

	// ---------------------------------------------------------------- user 25.12: the live world for AiPkDropWeigh, the monsters around the things

	/** User 25.12: is the way to the things open - with the called ones, or by its own verdict; near them the monsters are killed first. */
	private static Step open(AiBot bot, Player me, Pick pick, Goods goods, int x, int y, int z, double dist)
	{
		final AiPkDropRally.Rally rally = AiPkDropRally.of(me);
		if (rally != null)
		{
			return AiPkDropRally.rallyStep(bot, me, rally);
		}
		final boolean sees = dist <= AiPkDropWeigh.APPROACH;
		if (!sees || !(World.findObject(pick.targetId) instanceof Monster m) || m.isAlikeDead()) // Else the fight for the place goes on - weighed before the next monster.
		{
			final int[] near = sees ? levels(guards(me, x, y, z)) : pick.near;
			final Step step = AiPkDropWeigh.weigh(bot, me, pick, goods, sees, near, !sees || killerThere(pick, x, y) ? pick.killerLevel : 0, x, y);
			if (step != Step.OPEN)
			{
				return step;
			}
		}
		return sees && clear(bot, me, pick, x, y, z, true) ? Step.HOLD : Step.OPEN;
	}

	/** The monster that killed the owner stands at the things now (it may not be an aggressive one). */
	private static boolean killerThere(Pick pick, int x, int y)
	{
		return (World.findObject(pick.killerId) instanceof Monster m) && !m.isAlikeDead() && (Math.hypot(m.getX() - x, m.getY() - y) <= AiPkDropWeigh.GUARD_RANGE);
	}

	/**
	 * User 25.12 ("first the monsters, around the drop too, then the drop"): the monsters within {@link AiPkDropWeigh#GUARD_RANGE} of the things, one by
	 * one - the one the bot's side already fights first, then the nearest; all of a gathering hit the same one. Those on the bot itself are
	 * fought by the hunt (this tick does not run then). Nobody else's monster is taken.
	 * @param lead the owner of the way (a called one does not mark a monster as out of reach)
	 * @return {@code true} while there is one to kill
	 */
	static boolean clear(AiBot bot, Player me, Pick pick, int x, int y, int z, boolean lead)
	{
		final Monster target = AiPkDropWeigh.next(me, pick, guards(me, x, y, z));
		final Step ready = AiPkDropWeigh.ready(bot, me, pick, target, lead);
		if (ready != Step.OPEN)
		{
			return ready == Step.HOLD;
		}
		if ((me.calculateDistance2D(target) <= HIT_RANGE) && GeoEngine.getInstance().canSeeTarget(me, target))
		{
			bot.setHunting(true);
			me.getAutoPlaySettings().setPickup(false); // The monsters first, the things after them.
			bot.attack(target);
			return true;
		}
		bot.setHunting(false);
		if ((bot.go(target.getX(), target.getY(), target.getZ(), ARRIVE, "идёт зачистить место у выпавшего") == AiMove.Result.BLOCKED) && lead)
		{
			pick.skip.add(target.getObjectId());
			pick.targetId = 0;
		}
		return true;
	}

	static String pick(String... options)
	{
		return options[Rnd.get(options.length)];
	}
}
