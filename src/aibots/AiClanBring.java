/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0088 (package P2 of docs\craft_spec_2026-12-19.md, owner quizzes 19.12 "a live player stands in the common queue" and 20.12
 * "an officer brings it by trade"): a chief bot carries the clan's piece to the live player whose turn it is.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * A plain member cannot take a thing out of the clan warehouse by the client's rules - so the clan brings it. When the dressing queue
 * (AiClanNeeds, AiClanStock.assign) gives a piece of the clan warehouse to a live player in the game, a chief bot (the leader or an
 * officer; a clan without bot chiefs - any full member) takes it out at its own warehouse visit, whispers the player and, once the
 * player stands in a town, comes to him and hands the piece over by a real trade (AiSocial.giveItem). One piece per bot at a time. The
 * piece is the player's own after that (nobody can make a live player return it). A player that did not come to a town for
 * {@value #GIVE_UP_HOURS} hours is passed: the piece goes back into the clan warehouse at the bot's next visit and the next one of the
 * queue gets it. A piece on its way is no gear of the carrier (AiSocial.countsAsGear, sortBag, equipBest ask {@link #carried}).
 * Logic, no core calls: getters of Player, World.getPlayer, the road - AiClanDuty.travel, the warehouse - AiClanCore.
 */
final class AiClanBring
{
	static final int GIVE_UP_HOURS = 6;
	static final long GIVE_UP_MS = GIVE_UP_HOURS * 3_600_000L;
	/** The player is told again that his piece waits. */
	static final long TELL_EVERY_MS = 30 * 60_000L;
	static final long RETRY_MS = 60_000L;
	/** Failed trades in a row before the bot gives up (the player keeps a trade window open, his bag is full). */
	static final int TRADE_TRIES = 5;

	private static final class Carry
	{
		final String bot;
		final String player;
		final int objectId;
		final int itemId;
		final long since;
		volatile long told;
		volatile long nextTry;
		volatile int failed;

		Carry(String bot, String player, int objectId, int itemId, long since)
		{
			this.bot = bot;
			this.player = player;
			this.objectId = objectId;
			this.itemId = itemId;
			this.since = since;
		}
	}

	/** The key of AiClan.State.data of a carrier: "bring:<bot>" -> "objectId:itemId:player:since" - a carry lives through a restart. */
	static final String DATA_KEY = "bring:";

	/** Carrier bot name (lower case) -> what it carries. */
	private static final Map<String, Carry> CARRIES = new ConcurrentHashMap<>();
	/** Object id of a carried piece -> its carrier. */
	private static final Map<Integer, String> PIECES = new ConcurrentHashMap<>();
	/** Bots whose record of AiClan.State.data was looked at after the start. */
	private static final java.util.Set<String> RESTORED = ConcurrentHashMap.newKeySet();
	private static final AtomicLong BROUGHT = new AtomicLong();
	private static final AtomicLong RETURNED = new AtomicLong();

	private AiClanBring()
	{
	}

	/** The piece is on its way to a live player in some bot's bag. */
	static boolean carried(int objectId)
	{
		return PIECES.containsKey(objectId);
	}

	/** The piece this character carries for somebody (object id), or 0. */
	static int carriedBy(String name)
	{
		final Carry c = CARRIES.get(name.toLowerCase());
		return c == null ? 0 : c.objectId;
	}

	static boolean free(AiBot bot)
	{
		return !CARRIES.containsKey(bot.getName().toLowerCase());
	}

	/** The record of a carry (pure): "objectId:itemId:player:since". */
	static String record(int objectId, int itemId, String player, long since)
	{
		return objectId + ":" + itemId + ":" + player + ":" + since;
	}

	/** Pure: {objectId, itemId, since} and the player of a record, or {@code null} for a broken one. */
	static Object[] parse(String record)
	{
		final String[] w = record == null ? new String[0] : record.split(":");
		if (w.length != 4)
		{
			return null;
		}
		try
		{
			final int objectId = Integer.parseInt(w[0]);
			final int itemId = Integer.parseInt(w[1]);
			final long since = Long.parseLong(w[3]);
			return (objectId <= 0) || (itemId <= 0) || w[2].isEmpty() ? null : new Object[]
			{
				objectId,
				itemId,
				w[2],
				since
			};
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	/** After a restart: the carry written in the clan's state comes back (once per bot); a piece that is gone - the record is dropped. */
	private static Carry restore(AiBot bot, Player me)
	{
		final String key = bot.getName().toLowerCase();
		if (!RESTORED.add(key))
		{
			return CARRIES.get(key);
		}
		final AiClan.State s = me.getClan() == null ? null : AiClan.stateOf(me);
		final Object[] r = s == null ? null : parse(s.data.get(DATA_KEY + key));
		if (r == null)
		{
			return null;
		}
		if (me.getInventory().getItemByObjectId((int) r[0]) == null)
		{
			s.data.remove(DATA_KEY + key);
			s.dirty = true;
			return null;
		}
		final Carry c = new Carry(bot.getName(), (String) r[2], (int) r[0], (int) r[1], (long) r[3]);
		CARRIES.put(key, c);
		PIECES.put(c.objectId, bot.getName());
		return c;
	}

	/** Pure: who carries - a chief; in a clan where no bot is a chief, any full member. */
	static boolean mayCarry(boolean chief, boolean fullMember, boolean botChiefs)
	{
		return chief || (fullMember && !botChiefs);
	}

	static boolean mayCarry(AiClan.State s, Clan clan, AiBot bot)
	{
		final Player me = bot.getPlayer();
		if ((me == null) || AiClanStock.lab(bot.getName()))
		{
			return false;
		}
		boolean botChiefs = false;
		for (AiBot b : AiClan.bots(clan))
		{
			botChiefs |= AiClan.isChief(s, b.getName());
		}
		return mayCarry(AiClan.isChief(s, bot.getName()), AiClanCore.may(me, AiClanCore.ClanPart.DUTY), botChiefs);
	}

	/** Pure: the carrier waited long enough - the player is passed. */
	static boolean givesUp(long since, long now, int failedTrades)
	{
		return ((now - since) > GIVE_UP_MS) || (failedTrades >= TRADE_TRIES);
	}

	/**
	 * At the clan warehouse (AiClanStock.visit): a piece the bot could not hand over goes back; else, when it carries nothing, the first
	 * piece the queue gives to a live player comes out of the warehouse into its bag.
	 */
	static void pick(AiBot bot, Player me, AiClan.State s, Clan clan, Npc keeper, AiClanStock.Roll roll, List<String> done)
	{
		final Carry old = restore(bot, me);
		final long now = System.currentTimeMillis();
		if (old != null)
		{
			final Item piece = me.getInventory().getItemByObjectId(old.objectId);
			final Player owner = World.getPlayer(old.player);
			final boolean gone = (owner == null) || (owner.getClan() != clan);
			if ((piece == null) || gone || givesUp(old.since, now, old.failed))
			{
				drop(s, old);
				if ((piece != null) && !piece.isEquipped() && (AiClanCore.putItem(me, piece, 1, keeper) > 0))
				{
					AiClanStock.pass(clan, old.objectId, old.player);
					RETURNED.incrementAndGet();
					done.add("вернул" + bot.getPersona().g("", "а") + " в склад клана " + piece.getName() + " - " + old.player + (gone ? " не в клане или не в игре" : " так и не пришёл в город"));
					s.log(bot.getName() + " вернул" + bot.getPersona().g("", "а") + " в склад " + piece.getName() + ": " + old.player + " не забрал - очередь идёт дальше");
				}
			}
			return;
		}
		if (roll.live.isEmpty() || !mayCarry(s, clan, bot))
		{
			return;
		}
		for (Map.Entry<Integer, String> e : AiClanStock.assign(s, clan, roll, now).entrySet())
		{
			if (!roll.live.contains(e.getValue()) || carried(e.getKey()))
			{
				continue;
			}
			final Item got = AiClanCore.takeItem(me, e.getKey(), 1, keeper);
			if (got == null)
			{
				continue;
			}
			carry(bot, me, s, got, e.getValue());
			done.add("взял" + bot.getPersona().g("", "а") + " из склада клана " + got.getName() + " для " + e.getValue() + " - его очередь, отнесу");
			return;
		}
	}

	/** The piece (in the bot's bag) is for the live player: the bot carries it from now on; the player is told. */
	static void carry(AiBot bot, Player me, AiClan.State s, Item piece, String player)
	{
		final Carry c = new Carry(bot.getName(), player, piece.getObjectId(), piece.getId(), System.currentTimeMillis());
		RESTORED.add(bot.getName().toLowerCase());
		CARRIES.put(bot.getName().toLowerCase(), c);
		PIECES.put(piece.getObjectId(), bot.getName());
		s.data.put(DATA_KEY + bot.getName().toLowerCase(), record(c.objectId, c.itemId, c.player, c.since));
		s.dirty = true;
		s.log(bot.getName() + " несёт " + piece.getName() + " для " + player + " по очереди одевания");
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "CLAN", "BRING carries " + piece.getName() + " (" + piece.getObjectId() + ") to the live player " + player);
		}
		tell(bot, me, c, World.getPlayer(player));
	}

	private static void drop(AiClan.State s, Carry c)
	{
		CARRIES.remove(c.bot.toLowerCase(), c);
		PIECES.remove(c.objectId);
		if ((s != null) && (s.data.remove(DATA_KEY + c.bot.toLowerCase()) != null))
		{
			s.dirty = true;
		}
	}

	private static void tell(AiBot bot, Player me, Carry c, Player owner)
	{
		if ((owner == null) || !owner.isOnline())
		{
			return;
		}
		c.told = System.currentTimeMillis();
		final String item = AiBrain.itemName(c.itemId);
		AiSocial.whisper(me, owner, "Твоя очередь в клане: " + item + " из склада клана у меня. Зайди в любой город - я приду и отдам трейдом.");
	}

	/**
	 * Every tick of the carrier (AiBot, after AiPkDrop.tick): the player stands in a town and the bot is free - it travels to him and
	 * trades the piece over.
	 * @return {@code true} while the road or the hand-over drives the bot this tick
	 */
	static boolean tick(AiBot bot, Player me)
	{
		if (me == null)
		{
			return false;
		}
		final Carry c = restore(bot, me);
		if (c == null)
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		if (me.isDead() || (now < c.nextTry) || bot.getGoals().isOnTrip() || bot.isEscaping() || bot.getCombat().isFighting() || bot.isUnderAttack() || (AiMeet.of(bot) != null) || AiSiege.busy(bot) || AiRaid.busy(bot))
		{
			return false;
		}
		final Item piece = me.getInventory().getItemByObjectId(c.objectId);
		if (piece == null)
		{
			drop(AiClan.stateOf(me), c);
			return false;
		}
		final Player owner = World.getPlayer(c.player);
		if ((owner == null) || !owner.isOnline() || owner.isDead() || (owner.getClan() != me.getClan()) || givesUp(c.since, now, c.failed))
		{
			c.nextTry = now + RETRY_MS; // The next clan warehouse visit puts the piece back (pick).
			return false;
		}
		if (!owner.isInsideZone(ZoneId.PEACE))
		{
			if ((now - c.told) > TELL_EVERY_MS)
			{
				tell(bot, me, c, owner);
			}
			c.nextTry = now + RETRY_MS;
			return false;
		}
		if (me.calculateDistance3D(owner) > (AiSocial.TRADE_RANGE - 60))
		{
			bot.setHunting(false);
			final int r = AiClanDuty.travel(bot, me, owner.getX(), owner.getY(), owner.getZ(), AiSocial.TRADE_RANGE - 100, owner.getName() + " - несёт вещь из склада клана");
			if (r < 0)
			{
				c.nextTry = now + (5 * RETRY_MS);
				return false;
			}
			return true;
		}
		if (me.isInCombat() || owner.isInCombat() || owner.isProcessingTransaction() || me.isProcessingTransaction())
		{
			return true; // Next to him - waits for calm.
		}
		final AiClan.State s = AiClan.stateOf(me);
		final String item = piece.getName();
		// AiSocial.giveItem trades by the item id: the carried piece is the only one of its id in the bag that is not worn (a second one of
		// the bot's own would be as good - the same item).
		if (AiSocial.giveItem(me, owner, c.itemId, 1) > 0)
		{
			drop(s, c);
			BROUGHT.incrementAndGet();
			AiClanStock.countOut();
			if (s != null)
			{
				synchronized (s)
				{
					s.lent.remove(c.objectId); // A live player's piece is his own: nobody can make him return it.
				}
				s.dirty = true;
				s.log(bot.getName() + " отдал" + bot.getPersona().g("", "а") + " " + owner.getName() + " " + item + " по очереди одевания");
			}
			AiSocial.whisper(me, owner, "Держи, это тебе от клана: " + item + ". Носи на здоровье.");
			bot.event("help", "принёс" + bot.getPersona().g("", "ла") + " " + owner.getName() + " из склада клана " + item);
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "CLAN", "BRING handed " + item + " over to the live player " + owner.getName());
			}
			return true;
		}
		c.failed++;
		c.nextTry = now + RETRY_MS;
		return false;
	}

	static String line()
	{
		return "brought to live players " + BROUGHT.get() + ", taken back " + RETURNED.get();
	}
}
