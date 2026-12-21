/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0088 (package P2 of docs\craft_spec_2026-12-19.md): the clan's treasury dresses its members by the queue - a D piece of a town
 * merchant, the clan's own: worn and returned (owner quizzes 19.12 "the first generation - the middle D together" and 20.12).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntUnaryOperator;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.item.instance.Item;

/**
 * "The middle D together" (owner quiz 19.12, the first generation: the tanks and the destroyers by 23 - 25, the others by 30; no
 * handouts - the money is the members' shares). At a clan warehouse visit the first of the dressing queue (AiClanNeeds) of the levels
 * {@value #FROM_LEVEL} - {@value #BELOW_LEVEL} that a merchant in reach has a better D piece for gets an order: the weapon first, then
 * the armor; the piece costs at most 1 / {@value #TREASURY_PART} of the treasury. The trip step CLAN_GEAR buys it - the treasury pays
 * at the merchant (AiSocial.buyFromNpc with the clan's share), no adena passes through the member's hands. The piece is the clan's
 * (AiClanStock.CLAN_OWNER): the member wears it, the one who outgrew it brings it back (AiClanStock.gear), the next of the queue gets
 * it. For a live player of the queue a chief bot buys the piece and brings it (AiClanBring). While somebody waits for a piece the
 * shares to the treasury are {@value #DRESS_SHARE} times higher (AiClanLife.share). Logic, no core calls.
 */
final class AiClanFund
{
	/** D may be worn from 20. */
	static final int FROM_LEVEL = 20;
	/** From 40 the member is on its way to C (ADR-0084) - the clan buys no D any more. */
	static final int BELOW_LEVEL = 40;
	static final int GRADE_D = 1;
	/** One piece takes at most this part of the treasury (the rest keeps growing for the clan's level and skills). */
	static final int TREASURY_PART = 2;
	/** The slots the clan dresses, in this order: the weapon first (owner 19.12: "a good D weapon and the sets"). */
	static final List<String> SLOTS = List.of("weapon", "chest", "legs", "head", "gloves", "feet");
	/** "The clan dresses its own" lasts this long after the last visit that found somebody waiting. */
	static final long DRESS_MS = 2 * 3_600_000L;
	/** The shares to the treasury while the clan dresses its own (owner quiz 20.12: "the shares are higher meanwhile"). */
	static final double DRESS_SHARE = 2.0;
	static final double SHARE_MAX = 0.40;
	/** An order lives one trip. */
	static final long ORDER_MS = 3_600_000L;
	/** The key of AiClan.State.data: until when (ms) the clan dresses its own. */
	static final String DRESS_KEY = "dressUntil";

	/** A piece a merchant in reach sells, as the member sees it. */
	record Offer(int item, String slot, long score, int price)
	{
	}

	/** The piece the treasury pays for on this trip: the buyer is the bot that holds the order. */
	record Order(int item, int price, String wearer, long at)
	{
	}

	private record Head(String name, long since, Set<String> passed)
	{
	}

	/**
	 * The town of a clan warehouse visit (AiTrip CLAN_WH).
	 * @param price item id -> what the cheapest merchant in reach asks a bot for it, -1 - nobody sells it here
	 * @param ownSlots the gear slots the visiting bot buys itself on this trip (its own plan) - the clan pays for none of them
	 */
	record Town(IntUnaryOperator price, Set<String> ownSlots)
	{
	}

	/** The gear slots of a list of pieces (item ids; an id that is no gear is skipped). */
	static Set<String> slotsOf(List<Integer> items)
	{
		final Set<String> out = new java.util.HashSet<>();
		for (int id : items)
		{
			final AiData.Gear g = AiData.getGear(id);
			if (g != null)
			{
				out.add(g.slot());
			}
		}
		return out;
	}

	private static final Map<String, Order> ORDERS = new ConcurrentHashMap<>();
	private static final Map<Integer, Head> HEADS = new ConcurrentHashMap<>();
	private static final AtomicLong BOUGHT = new AtomicLong();
	private static final AtomicLong SPENT = new AtomicLong();

	private AiClanFund()
	{
	}

	static boolean inBand(int level)
	{
		return (level >= FROM_LEVEL) && (level < BELOW_LEVEL);
	}

	/**
	 * The piece of the offers the clan buys (pure): by {@link #SLOTS} - the weapon first - the best piece of the first slot that has one
	 * within the budget; a slot whose pieces are all too dear is left for later, the next slot is looked at.
	 * @param offers the upgrades a merchant in reach sells
	 * @param budget adena one piece may cost
	 * @return the piece, or {@code null}
	 */
	static Offer choose(List<Offer> offers, long budget)
	{
		for (String slot : SLOTS)
		{
			Offer best = null;
			for (Offer o : offers)
			{
				if (o.slot().equals(slot) && (o.price() <= budget) && ((best == null) || (o.score() > best.score()) || ((o.score() == best.score()) && (o.price() < best.price()))))
				{
					best = o;
				}
			}
			if (best != null)
			{
				return best;
			}
		}
		return null;
	}

	/**
	 * What one piece may cost (pure): a part of the treasury without the adena the leader's errand is about to take out of it (the
	 * clan's level, its skills).
	 */
	static long budget(long treasury, long reserved)
	{
		return Math.max(0, treasury - Math.max(0, reserved)) / TREASURY_PART;
	}

	/** Pure: the offers without the slots the member buys itself on this trip. */
	static List<Offer> without(List<Offer> offers, Set<String> ownSlots)
	{
		if (ownSlots.isEmpty())
		{
			return offers;
		}
		final List<Offer> out = new ArrayList<>();
		for (Offer o : offers)
		{
			if (!ownSlots.contains(o.slot()))
			{
				out.add(o);
			}
		}
		return out;
	}

	/** The share to the treasury while the clan dresses its own (pure): {@value #DRESS_SHARE} times the usual one, at most {@value #SHARE_MAX}. */
	static double share(double usual, boolean dressing)
	{
		return dressing ? Math.min(SHARE_MAX, usual * DRESS_SHARE) : usual;
	}

	static boolean dressing(AiClan.State s)
	{
		return dressing(s == null ? null : s.data.get(DRESS_KEY), System.currentTimeMillis());
	}

	/** Pure: the mark of AiClan.State.data against the clock (no mark, a broken one - not dressing). */
	static boolean dressing(String until, long now)
	{
		try
		{
			return (until != null) && (Long.parseLong(until) > now);
		}
		catch (NumberFormatException e)
		{
			return false;
		}
	}

	/** The D pieces of {@link #SLOTS} a merchant in reach sells that are an upgrade for the member and that it does not hold. */
	static List<Offer> offers(AiClanStock.Roll roll, String member, IntUnaryOperator priceHere)
	{
		final List<Offer> out = new ArrayList<>();
		final Player p = roll.players.get(member);
		if (p == null)
		{
			return out;
		}
		final long[] worn = roll.worn(member);
		for (AiData.Gear g : AiData.getAllGear())
		{
			if ((g.grade() != GRADE_D) || !SLOTS.contains(g.slot()) || g.sealed() || (g.temp() > 0) || AiKb.sellersOf(g.id()).isEmpty() || (g.full() && !g.slot().equals("chest")))
			{
				continue;
			}
			final long sc = AiClanStock.view(roll, member, g);
			final int slot = sc <= 0 ? -1 : AiBrain.worstSlot(g.slot(), worn);
			if ((slot < 0) || !AiClanNeeds.upgrade(sc, worn[slot]) || (p.getInventory().getItemByItemId(g.id()) != null))
			{
				continue;
			}
			final int price = priceHere.applyAsInt(g.id());
			if (price >= 0)
			{
				out.add(new Offer(g.id(), g.slot(), sc, price));
			}
		}
		return out;
	}

	/**
	 * At the clan warehouse (AiClanStock.visit): whose turn is it to be dressed on the clan's money. The queue is strict: the first member
	 * of the band a merchant here has an upgrade for; nothing within the budget for him - everybody waits (the shares go up); he is this
	 * bot - the order; he is a live player and this bot may carry (AiClanBring) - the order for him; he is another bot - it is his turn
	 * ({@value AiClanStock#PASS_HOURS} hours, then the next one).
	 */
	static void plan(AiBot bot, Player me, AiClan.State s, Clan clan, AiClanStock.Roll roll, Town town, List<String> done)
	{
		final String name = me.getName();
		ORDERS.remove(key(name));
		if (town == null)
		{
			return;
		}
		final Map<Integer, Integer> prices = new HashMap<>();
		final IntUnaryOperator cached = id -> prices.computeIfAbsent(id, town.price()::applyAsInt);
		final long now = System.currentTimeMillis();
		final AiClan.Errand errand = s.errand;
		final long budget = budget(AiClanCore.treasury(clan), (errand == null) || errand.withdrawn ? 0 : errand.withdraw);
		final Head head = HEADS.get(clan.getId());
		for (AiClanNeeds.Seat seat : roll.queue)
		{
			if (!inBand(seat.level()) || ((head != null) && head.passed().contains(seat.name().toLowerCase())))
			{
				continue;
			}
			// The visiting bot's own purchases of this trip are its own business: the clan pays for the other slots.
			final List<Offer> offers = without(offers(roll, seat.name(), cached), seat.name().equalsIgnoreCase(name) ? town.ownSlots() : Set.of());
			if (offers.isEmpty())
			{
				continue; // Dressed in what this town sells (or buys it itself now) - the next one of the queue.
			}
			s.data.put(DRESS_KEY, Long.toString(now + DRESS_MS));
			s.dirty = true;
			final Offer piece = choose(offers, budget);
			if (piece == null)
			{
				if (AiDebugLog.on(name))
				{
					AiDebugLog.log(name, "CLAN", "FUND " + seat.name() + " is the first to dress (" + offers.size() + " D upgrade(s) sold here), nothing within " + budget + " adena (half the treasury) - the clan saves");
				}
				return;
			}
			final boolean mine = seat.name().equalsIgnoreCase(name);
			final boolean live = roll.live.contains(seat.name());
			if (mine || (live && AiClanBring.mayCarry(s, clan, bot) && AiClanBring.free(bot)))
			{
				ORDERS.put(key(name), new Order(piece.item(), piece.price(), seat.name(), now));
				HEADS.remove(clan.getId());
				done.add("казна клана оплатит " + AiBrain.itemName(piece.item()) + (mine ? " - твоя очередь одеваться (вещь клана: поносить и вернуть)" : " для " + seat.name() + " - его очередь одеваться, ты купишь и принесёшь"));
				if (AiDebugLog.on(name))
				{
					AiDebugLog.log(name, "CLAN", "FUND order: " + AiBrain.itemName(piece.item()) + " for " + seat.name() + " (seat " + AiClanStock.seatWords(roll, seat.name()) + "), " + piece.price() + " of the treasury's " + AiClanCore.treasury(clan));
				}
				return;
			}
			if (live)
			{
				return; // A live player's turn, this bot does not carry - a chief bot will.
			}
			// Another bot's turn: it gets the order at its own visit; one that does not come is passed.
			if ((head == null) || !head.name().equalsIgnoreCase(seat.name()))
			{
				HEADS.put(clan.getId(), new Head(seat.name(), now, head == null ? ConcurrentHashMap.newKeySet() : head.passed()));
				return;
			}
			if (!AiClanNeeds.passed(head.since(), now, AiClanStock.PASS_MS))
			{
				return;
			}
			head.passed().add(seat.name().toLowerCase());
			HEADS.put(clan.getId(), new Head("", now, head.passed()));
		}
	}

	private static String key(String name)
	{
		return name.toLowerCase();
	}

	/** The order of this trip, or {@code null} (none, or it is older than a trip). */
	static Order order(AiBot bot)
	{
		final Order o = ORDERS.get(key(bot.getName()));
		if ((o != null) && ((System.currentTimeMillis() - o.at()) > ORDER_MS))
		{
			ORDERS.remove(key(bot.getName()));
			return null;
		}
		return o;
	}

	/** The trip step CLAN_GEAR found no merchant or the purchase fell through: the order is dropped, the next visit plans anew. */
	static void missed(AiBot bot, String why)
	{
		final Order o = ORDERS.remove(key(bot.getName()));
		if ((o != null) && AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "CLAN", "FUND order of " + AiBrain.itemName(o.item()) + " for " + o.wearer() + " dropped: " + why);
		}
	}

	/** The trip step CLAN_GEAR bought the piece on the treasury's adena: it is the clan's; the wearer's turn in the queue is over. */
	static void bought(AiBot bot, Player me, Order o)
	{
		ORDERS.remove(key(bot.getName()));
		final AiClan.State s = AiClan.stateOf(me);
		if (s == null)
		{
			return;
		}
		Item piece = null;
		synchronized (s)
		{
			for (Item it : me.getInventory().getItems())
			{
				if ((it.getId() == o.item()) && !it.isEquipped() && !s.lent.containsKey(it.getObjectId()) && ((piece == null) || (it.getObjectId() > piece.getObjectId())))
				{
					piece = it; // The newest one: a piece just bought has the highest object id.
				}
			}
			if (piece != null)
			{
				s.lent.put(piece.getObjectId(), new String[]
				{
					AiClanStock.CLAN_OWNER,
					o.wearer().equalsIgnoreCase(me.getName()) ? me.getName() : ""
				});
			}
		}
		s.dirty = true;
		BOUGHT.incrementAndGet();
		SPENT.addAndGet(o.price());
		final String item = AiBrain.itemName(o.item());
		s.log("казна купила " + item + " для " + o.wearer() + " по очереди одевания: " + AiClan.fmt(o.price()));
		bot.event("buy", "купил" + bot.getPersona().g("", "а") + " " + item + " на деньги казны клана" + (o.wearer().equalsIgnoreCase(me.getName()) ? " - вещь клана, поносить и вернуть" : " для " + o.wearer()));
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "CLAN", "FUND bought " + item + " for " + o.wearer() + ": " + o.price() + " adena of the treasury (left " + AiClanCore.treasury(me.getClan()) + ")");
		}
		if ((piece != null) && !o.wearer().equalsIgnoreCase(me.getName()))
		{
			AiClanBring.carry(bot, me, s, piece, o.wearer());
		}
	}

	static String line()
	{
		return "fund bought " + BOUGHT.get() + " for " + SPENT.get() + " adena";
	}
}
