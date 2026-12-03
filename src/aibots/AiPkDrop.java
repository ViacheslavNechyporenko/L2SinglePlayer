/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 03.12 (bug report 29.11 item 3, user quiz 03.12): what falls out of a player at his death (a red name's karma drop) - who picks it
 * up, who gets it back, how long it lies. Body: core calls allowed (World, Item, Player inventory, ThreadPool).
 */
package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.enums.ItemLocation;
import org.l2jmobius.gameserver.entity.item.instance.Item;

/**
 * The drop of a player's death (ARCHITECTURE 18zx):
 * <ul>
 * <li><b>Found</b> - {@value #SCAN_DELAY_MS} ms after any player's death (AiBotManager.onCreatureDeath) the items within
 * {@value #SCAN_RANGE} of the body dropped by him at that moment (the core's "dropper" of the item, read by reflection; the drop time
 * as a fallback) are written down: owner, killer, place, time. The core's 5-minute timer of such an item is switched off (drop time 0) -
 * the module removes it after {@value #KEEP_MS} ms ({@link #sweep}), whatever the server's DestroyPlayerDroppedItem /
 * DestroyEquipableItem (user quiz 03.12: "everything disappears after 30 min"). Monster drops keep the core's timer.</li>
 * <li><b>Picked up</b> - by anybody (AiHunt.loot / AiAct.pickup take free items: owner 0 or the bot, the core's drop protection
 * allowing). The owner itself, back on its feet, walks to the place ({@value #OWN_RANGE} at most) unless its killer stands there; its
 * party / clan / friends within {@value #FRIEND_RANGE} of the death go for it once the fight there is over ({@value #FRIEND_MS} ms).</li>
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
	private static final int SCAN_RANGE = 300;
	/** The drop time of an item may differ from the death by this much (the fallback when the dropper is not readable). */
	private static final long DROP_TIME_SLACK_MS = 2500;
	/** Friends of the dead this close to the body go for his things. */
	static final int FRIEND_RANGE = 2000;
	static final long FRIEND_MS = 5 * 60_000L;
	/** The owner goes back for its things from this far at most (straight). */
	static final int OWN_RANGE = 25_000;
	/** Nobody goes to the things while the killer stands this close to them. */
	static final int KILLER_NEAR = 2000;
	private static final int ARRIVE = 250;
	private static final int PICK_RANGE = 600;
	private static final long SWEEP_MS = 60_000;
	/** A finder tries to hand a friend's things over for this long, then keeps them. */
	static final long RETURN_MS = 60 * 60_000L;
	private static final long RETRY_MS = 2 * 60_000L;
	/** A live player farther than this: the finder whispers and waits (hunts) until he comes nearer. */
	private static final int PLAYER_WALK = 20_000;
	private static final int TRADE_RANGE = 120;

	/** One thing that fell out of a player. */
	record Drop(int objectId, int itemId, String itemName, long count, String owner, String killer, int x, int y, int z, long at)
	{
	}

	/** A bot's way to dropped things: whose, where, until when. */
	private record Pick(String owner, boolean own, int x, int y, int z, long until)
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

		Debt(String owner)
		{
			this.owner = owner;
		}
	}

	/** Item object id -> the drop (until it is picked up or removed). */
	private static final Map<Integer, Drop> DROPS = new ConcurrentHashMap<>();
	/** Lower-case bot name -> its way to dropped things. */
	private static final Map<String, Pick> PICKS = new ConcurrentHashMap<>();
	/** Lower-case finder name -> what it owes and to whom. */
	private static final Map<String, Debt> DEBTS = new ConcurrentHashMap<>();
	private static final AtomicBoolean SWEEP_ON = new AtomicBoolean();
	private static volatile Field _dropper;
	private static volatile boolean _dropperTried;

	private AiPkDrop()
	{
	}

	private static String key(String name)
	{
		return name == null ? "" : name.toLowerCase(Locale.ROOT);
	}

	private static void dbg(String bot, String text)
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
		ThreadPool.schedule(() ->
		{
			try
			{
				scan(victim, killerName, x, y, z, at);
			}
			catch (Exception e)
			{
				LOGGER.warning("AiPkDrop: scan after the death of " + victim.getName() + " failed: " + e);
			}
		}, SCAN_DELAY_MS);
	}

	private static void scan(Player victim, String killer, int x, int y, int z, long at)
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
			final int dropper = dropperOf(i);
			if ((dropper != 0) ? (dropper != victim.getObjectId()) : (Math.abs(i.getDropTime() - at) > DROP_TIME_SLACK_MS))
			{
				continue;
			}
			DROPS.put(i.getObjectId(), new Drop(i.getObjectId(), i.getId(), i.getName(), i.getCount(), victim.getName(), killer, i.getX(), i.getY(), i.getZ(), at));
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
		final AiBot owner = AiBotManager.getInstance().getBot(victim.getName());
		if ((owner != null) && (owner.getPlayer() == victim))
		{
			PICKS.put(key(victim.getName()), new Pick(victim.getName(), true, x, y, z, at + KEEP_MS));
			owner.event("loot", "при смерти выпало: " + list + " - вернусь подобрать, если там будет тихо");
			dbg(owner.getName(), "PK DROP: fell out of me: " + list + " at " + x + "," + y + "," + z + " - will go back for it");
		}
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			final Player p = b.getPlayer();
			if ((p == null) || (p == victim) || !b.isSpawned() || p.isDead() || (Math.hypot(p.getX() - x, p.getY() - y) > FRIEND_RANGE) || !b.getCombat().isFriendOf(p, victim) || key(p.getName()).equals(key(killer)))
			{
				continue;
			}
			PICKS.putIfAbsent(key(p.getName()), new Pick(victim.getName(), false, x, y, z, at + FRIEND_MS));
			dbg(b.getName(), "PK DROP: " + victim.getName() + " (a friend) lost " + list + " here - picks it up when the fight is over");
		}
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
			PICKS.values().removeIf(p -> p.until() < now);
			DEBTS.entrySet().removeIf(e -> (now - e.getValue().since) > (RETURN_MS + KEEP_MS));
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
		final Pick pick = PICKS.get(key(me.getName()));
		return (pick != null) && goPick(bot, me, pick);
	}

	/** A finder with a friend's things: a bot owner - a meeting; a live player - walk to him and trade. */
	private static boolean handOver(AiBot bot, Player me, Debt debt)
	{
		final long now = System.currentTimeMillis();
		if ((now - debt.since) > RETURN_MS)
		{
			DEBTS.remove(key(me.getName()));
			bot.event("loot", "так и не встретил" + bot.getPersona().g("", "а") + " " + debt.owner + " - " + AiMarket.describe(debt.goods) + " оставлю себе");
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
			DEBTS.remove(key(me.getName()));
			AiMeet.startBring(ownerBot, bot, goods, 0, AiMeet.Bring.RETURN, "вернуть выпавшее при смерти");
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
			if (it.isEquipped() && goods.containsKey(it.getId()))
			{
				me.getInventory().unEquipItemInSlot(it.getLocationSlot());
			}
		}
	}

	/** The way to dropped things (its own after the death, a friend's after his): walk there, pick them up one by one. */
	private static boolean goPick(AiBot bot, Player me, Pick pick)
	{
		final long now = System.currentTimeMillis();
		if (now > pick.until())
		{
			PICKS.remove(key(me.getName()));
			return false;
		}
		Drop target = null;
		double best = Double.MAX_VALUE;
		String killer = "";
		for (Drop d : DROPS.values())
		{
			if (key(d.owner()).equals(key(pick.owner())) && (Math.hypot(d.x() - pick.x(), d.y() - pick.y()) < SCAN_RANGE))
			{
				final double dist = Math.hypot(d.x() - me.getX(), d.y() - me.getY());
				killer = d.killer();
				if (dist < best)
				{
					best = dist;
					target = d;
				}
			}
		}
		if (target == null)
		{
			PICKS.remove(key(me.getName()));
			dbg(bot.getName(), "PK DROP: nothing of " + pick.owner() + " lies there any more");
			return false;
		}
		if (pick.own() && (best > OWN_RANGE))
		{
			PICKS.remove(key(me.getName()));
			dbg(bot.getName(), "PK DROP: my things lie " + (int) best + " away - too far, left");
			return false;
		}
		final Player k = killer.isEmpty() ? null : World.getPlayer(killer);
		if ((k != null) && !k.isDead() && (Math.hypot(k.getX() - pick.x(), k.getY() - pick.y()) < KILLER_NEAR) && !AiCombat.helpSide(me, k))
		{
			return false; // The killer is still there - not now (the hunt goes on; tried again on the next ticks).
		}
		final WorldObject o = World.findObject(target.objectId());
		if (!(o instanceof Item item) || !item.isSpawned())
		{
			DROPS.remove(target.objectId());
			return false;
		}
		if (best > PICK_RANGE)
		{
			bot.setHunting(false);
			final AiMove.Result r = bot.go(target.x(), target.y(), target.z(), ARRIVE, pick.own() ? "идёт подобрать своё выпавшее" : "идёт поднять выпавшее у " + pick.owner());
			if (r == AiMove.Result.BLOCKED)
			{
				PICKS.remove(key(me.getName()));
				dbg(bot.getName(), "PK DROP: no way to the things of " + pick.owner() + " at " + target.x() + "," + target.y() + " - left");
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

	private static String pick(String... options)
	{
		return options[Rnd.get(options.length)];
	}
}
