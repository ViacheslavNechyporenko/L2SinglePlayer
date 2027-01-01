/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * 14.12 (owner quiz 14.12: "if it can no longer spoil, knock out or quest the item at its level - it does not come back to it, it asks
 * someone of a more fitting level (for a fee, they haggle)"): the request. The bot that outgrew every monster of a leaf of its craft goal
 * (AiFarm verdict ASK) marks its WTB lot of the item as a request; a free bot whose verdict for the item is MOBS haggles the price,
 * the lot is repriced and pinned to it, it farms the item in its plain AiFarm session and its surplus fills the lot (AiBazaarBot.fill ->
 * AiBazaar.take - the only way the goods and the adena move).
 * No core calls here: AiBazaar, AiMarket, AiFarm, the bots' getters and the Player getters (object id, name, party).
 * The state lives only in the memory of the process (no file): after a restart the customer gets the verdict ASK again and finds its lot.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntToLongFunction;
import java.util.function.IntUnaryOperator;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * The request for an outgrown item (ARCHITECTURE: the targeted farm, step F2).
 * <ol>
 * <li><b>The customer</b> (its own market tick): an item of its goal with the AiFarm verdict {@link AiFarm.Verdict#ASK} that no merchant
 * sells (AiMarket.wanted) gets its own one-line WTB lot - the lot of AiBazaarBot.order (a lot of several lines is split: removed and posted
 * again as the item alone + the rest), or a new one by the same price rule when order did not post it; the lot is marked as a request in
 * memory. At most {@value #ASKS_PER_BOT} requests a customer.</li>
 * <li><b>The executor</b> (its own market tick): free (AiMarket.free; ADR-1006: a party of the bots is no obstacle, a live player's is), no farm session of its own, no request taken, its own
 * goal does not use the item, its AiFarm verdict for the item MOBS (a quest-only source does not take it). A lab bot and a serving companion take no part on either
 * side; a live player's lot is never a request.</li>
 * <li><b>The haggle</b> before the work: AiMarket.haggle on the lot's whole count (the executor sells); the price a piece - the batch price
 * divided, rounded up. Under value x {@link AiBazaarBot#MIN_SELL} (the floor under which AiBazaarBot.fill never sells) the executor refuses;
 * else the customer reprices the lot (AiBazaar.reprice) and it is pinned to the executor: the other bots' fill skips it ({@link #pinnedAway}).</li>
 * <li><b>The work</b>: AiFarm takes the item into its session candidates ({@link #ordersOf}, the count the lot still asks). ADR-1006 (owner
 * 30.12: "at least 2 hours for an order", "it may last longer"): the request is the executor's main business - its session lasts
 * {@value AiFarm#ORDER_SESSION_MS} ms, starts without the hour of the plain hunt and anew while the request is held; meanwhile the executor
 * joins no party of the bots ({@link #holdsOrder}); a verdict that is no longer MOBS gives the request back ({@link #giveBack}).</li>
 * <li><b>The term</b>: {@value #ASK_TERM_MS} ms without a delivery - the pin goes, the price returns to the order rule, the executor is free
 * (it does not take this request again). One executor a request, one request an executor. The customer out of the world, the lot gone, the item
 * no longer needed - the request goes, the executor is free.</li>
 * </ol>
 */
final class AiFarmAsk
{
	/** Milliseconds: a taken request without a delivery this long loses its executor (owner quiz 14.12, the lead's term: 6 hours). */
	static final long ASK_TERM_MS = 6 * 60 * 60_000L;
	/** Requests one customer holds at most (each its own one-line WTB lot - like AiBazaarBot's 2 orders). */
	static final int ASKS_PER_BOT = 2;
	/** Open requests an executor rates in one market tick at most (each verdict runs the hunt's zone check). */
	static final int LOOK_MAX = 6;

	private static final Book BOOK = new Book();

	private AiFarmAsk()
	{
	}

	// ---------------------------------------------------------------- the book (pure on the caller's clock - the harness drives it)

	/** One request: the customer's item and its lot; the executor, the agreed price a piece, the start of the term. */
	static final class Ask
	{
		final String customer;
		final int item;
		final long base;
		final long posted;
		// Written under the book's monitor; read by every bot's thread without it (the sweep, the log lines) - volatile.
		volatile int lotId;
		volatile String executor;
		volatile boolean agreed;
		volatile long unit;
		volatile long since;
		volatile int left;
		/** Executors (lower case) that refused the price or let the term run out: they do not take this request again. */
		final Set<String> failed = new HashSet<>();

		Ask(String customer, int item, int lotId, long base, long posted)
		{
			this.customer = customer;
			this.item = item;
			this.lotId = lotId;
			this.base = base;
			this.posted = posted;
		}
	}

	/** The requests of the world; every method under the book's monitor. */
	static final class Book
	{
		private final List<Ask> _asks = new ArrayList<>();

		synchronized Ask of(String customer, int item)
		{
			for (Ask a : _asks)
			{
				if ((a.item == item) && a.customer.equalsIgnoreCase(customer))
				{
					return a;
				}
			}
			return null;
		}

		synchronized List<Ask> asksOf(String customer)
		{
			final List<Ask> out = new ArrayList<>();
			for (Ask a : _asks)
			{
				if (a.customer.equalsIgnoreCase(customer))
				{
					out.add(a);
				}
			}
			return out;
		}

		synchronized List<Ask> all()
		{
			return new ArrayList<>(_asks);
		}

		/** A new request of the customer, or {@code null}: it has one for the item already, or {@value #ASKS_PER_BOT}. */
		synchronized Ask mark(String customer, int item, int lotId, long base, long now)
		{
			if ((of(customer, item) != null) || (asksOf(customer).size() >= ASKS_PER_BOT))
			{
				return null;
			}
			final Ask a = new Ask(customer, item, lotId, base, now);
			_asks.add(a);
			return a;
		}

		synchronized Ask byLot(int lotId)
		{
			for (Ask a : _asks)
			{
				if (a.lotId == lotId)
				{
					return a;
				}
			}
			return null;
		}

		/** The request this bot works on (agreed or being haggled), or {@code null}. */
		synchronized Ask held(String executor)
		{
			for (Ask a : _asks)
			{
				if ((a.executor != null) && a.executor.equalsIgnoreCase(executor))
				{
					return a;
				}
			}
			return null;
		}

		/** The requests without an executor that this bot may take (not its own, not refused / run out by it), the oldest first. */
		synchronized List<Ask> open(String executor)
		{
			final List<Ask> out = new ArrayList<>();
			for (Ask a : _asks)
			{
				if ((a.executor == null) && !a.customer.equalsIgnoreCase(executor) && !a.failed.contains(executor.toLowerCase()))
				{
					out.add(a);
				}
			}
			out.sort((x, y) -> Long.compare(x.posted, y.posted));
			return out;
		}

		/** The executor takes the request for the haggle: one executor a request, one request an executor. */
		synchronized boolean claim(Ask a, String executor)
		{
			if (!_asks.contains(a) || (a.executor != null) || (held(executor) != null) || a.customer.equalsIgnoreCase(executor) || a.failed.contains(executor.toLowerCase()))
			{
				return false;
			}
			a.executor = executor;
			a.agreed = false;
			return true;
		}

		/**
		 * The haggle ended in a deal: the price a piece, the count the lot asks, the term starts.
		 * @return {@code false} - the request was closed or freed during the haggle (the customer's own thread): no deal, the caller puts the lot's price back
		 */
		synchronized boolean deal(Ask a, long unit, int left, long now)
		{
			if (!_asks.contains(a) || (a.executor == null))
			{
				return false;
			}
			a.agreed = true;
			a.unit = unit;
			a.left = left;
			a.since = now;
			return true;
		}

		/**
		 * The executor goes; {@code bar} - it does not take this request again (refused the price, the term ran out).
		 * @return {@code false} - nobody held it (another bot's sweep freed it a moment ago)
		 */
		synchronized boolean release(Ask a, boolean bar)
		{
			final boolean held = a.executor != null;
			if (bar && held)
			{
				a.failed.add(a.executor.toLowerCase());
			}
			a.executor = null;
			a.agreed = false;
			a.unit = 0;
			a.since = 0;
			return held;
		}

		/** A delivery: the lot asks {@code left} now; the executor's term starts anew. */
		synchronized void delivered(Ask a, int left, long now)
		{
			a.left = left;
			if (a.agreed)
			{
				a.since = now;
			}
		}

		synchronized void remove(Ask a)
		{
			_asks.remove(a);
		}

		/** The agreed requests whose term ran out at {@code now}. */
		synchronized List<Ask> due(long now)
		{
			final List<Ask> out = new ArrayList<>();
			for (Ask a : _asks)
			{
				if (a.agreed && expired(a.since, now))
				{
					out.add(a);
				}
			}
			return out;
		}

		/** The lot is pinned to another bot: an agreed request whose executor is not {@code name}. */
		synchronized boolean pinnedAway(int lotId, String name)
		{
			final Ask a = byLot(lotId);
			return (a != null) && a.agreed && (a.executor != null) && !a.executor.equalsIgnoreCase(name);
		}

		/** The executor's agreed request as item -> what the lot still asks ({@code leftOf} by the lot id; 0 or less - nothing). */
		synchronized Map<Integer, Integer> ordersOf(String executor, IntUnaryOperator leftOf)
		{
			final Ask a = held(executor);
			if ((a == null) || !a.agreed)
			{
				return Map.of();
			}
			final int left = leftOf.applyAsInt(a.lotId);
			return left > 0 ? Map.of(a.item, left) : Map.of();
		}
	}

	// ---------------------------------------------------------------- pure rules (harness)

	/**
	 * What decides whether a bot may take a request.
	 * @param free AiMarket.free - in the world, hunting on its own, no deal, meeting, trip, step or fight
	 * @param wantsItself its own craft goal uses the item (AiBazaarBot.fill would not sell it)
	 * @param verdict its AiFarm verdict for the item ({@code null} - no hunt tick yet, or a merchant sells it)
	 */
	record Candidate(boolean free, boolean inParty, boolean lab, boolean serving, boolean inSession, boolean holdsAsk, boolean wantsItself, AiFarm.Verdict verdict)
	{
	}

	/**
	 * Pure (harness): the bot may take the request - the verdict MOBS and nothing else in the way. A bot whose only source is a quest (QUEST)
	 * does not take it: AiFarm's session farms mobs only and AiQuest does not pick a quest for another bot's item - it would hold the
	 * request for the whole term for nothing (lead's decision 14.12).
	 */
	static boolean canServe(Candidate c)
	{
		return c.free() && !c.inParty() && !c.lab() && !c.serving() && !c.inSession() && !c.holdsAsk() && !c.wantsItself() && (c.verdict() == AiFarm.Verdict.MOBS);
	}

	/** Pure (harness): the rank of a verdict for the choice of a request - MOBS before QUEST (AiFarm's session farms only MOBS). */
	static int rank(AiFarm.Verdict v)
	{
		return v == AiFarm.Verdict.MOBS ? 0 : 1;
	}

	/** Pure (harness): a lot that may carry a request for the item - a bot's per-unit WTB lot without barter that asks for the item. */
	static boolean askable(AiBazaar.Lot lot, int itemId)
	{
		return (lot != null) && (lot.kind == AiBazaar.Kind.BUY) && lot.perUnit && lot.bot && !lot.barter() && (lineOf(lot, itemId) != null);
	}

	/** Pure (harness): the line of the item in the lot, or {@code null}. */
	static AiBazaar.Line lineOf(AiBazaar.Lot lot, int itemId)
	{
		if (lot == null)
		{
			return null;
		}
		for (AiBazaar.Line l : lot.lines)
		{
			if (l.itemId == itemId)
			{
				return l;
			}
		}
		return null;
	}

	/** Pure (harness): the price a piece of a haggled batch - rounded up (the executor never gets less than the batch price). */
	static long dealUnit(long batchPrice, int count)
	{
		return count <= 0 ? 0 : (batchPrice + count - 1) / count;
	}

	/** Pure (harness): the executor takes this price a piece - not under value x MIN_SELL, the floor of AiBazaarBot.fill. */
	static boolean takes(long unit, long value)
	{
		return (value > 0) && (unit > 0) && !(unit < (value * AiBazaarBot.MIN_SELL));
	}

	/** Pure (harness): the term of a taken request ran out - {@value #ASK_TERM_MS} ms since the deal or the last delivery. */
	static boolean expired(long since, long now)
	{
		return (now - since) >= ASK_TERM_MS;
	}

	// ---------------------------------------------------------------- the calls of the Market (AiBazaarBot)

	/** AiBazaarBot.fill: skip a request lot pinned to another bot. */
	static boolean pinnedAway(int lotId, String name)
	{
		return BOOK.pinnedAway(lotId, name);
	}

	/** AiFarm.look: the item of the request this bot took, item -> what its lot still asks (empty - none). */
	static Map<Integer, Integer> ordersOf(String bot)
	{
		return BOOK.ordersOf(bot, AiFarmAsk::leftOf);
	}

	/** ADR-1006: the bot holds a request it agreed on (AiGroup: no party of the bots meanwhile; AiHunt: the leader's session in its own party). */
	static boolean holdsOrder(String bot)
	{
		final Ask a = BOOK.held(bot);
		return (a != null) && a.agreed;
	}

	/**
	 * ADR-1006, AiFarm's look on the executor's own thread: its verdict for the item of the request it took was not MOBS
	 * {@value AiFarm#ORDER_MISSES} looks in a row - the request goes back to the book (this bot does not take it again), else the bot
	 * would stay out of every party of the bots for the whole term without farming anything.
	 */
	static void giveBack(String executor, String why)
	{
		final Ask a = BOOK.held(executor);
		if ((a == null) || !a.agreed || !BOOK.release(a, true))
		{
			return;
		}
		final Player cp = online(a.customer);
		if (cp != null)
		{
			restore(cp, a);
		}
		log("FARM ASK given back " + a.customer + ": " + AiBazaar.name(a.item) + " (#" + a.item + ") - " + executor + " cannot farm it now (" + why + "), the lot is common again at " + a.base, a.customer, executor);
	}

	/** What the lot still asks of its request's item (0 - the lot is gone or holds it no more). */
	private static int leftOf(int lotId)
	{
		final Ask a = BOOK.byLot(lotId);
		final AiBazaar.Line l = a == null ? null : lineOf(AiBazaar.get(lotId), a.item);
		return l == null ? 0 : l.count;
	}

	/** AiBazaarBot.fill, after a deal on a WTB lot: a delivery to a request - the term starts anew, a lot filled up ends the request. */
	static void onFilled(int lotId, String taker, int[] qty)
	{
		final Ask a = BOOK.byLot(lotId);
		if (a == null)
		{
			return;
		}
		int got = 0;
		for (int q : qty)
		{
			got += Math.max(0, q);
		}
		final int left = leftOf(lotId);
		final boolean byExecutor = a.agreed && taker.equalsIgnoreCase(a.executor);
		log("FARM ASK filled " + a.customer + " <- " + taker + (byExecutor ? " (the executor)" : "") + ": " + AiBazaar.name(a.item) + " (#" + a.item + ") x" + got + " at " + (a.agreed ? a.unit : a.base) + " a piece, the lot asks " + left + " more", a.customer, taker);
		if (left <= 0)
		{
			BOOK.remove(a);
			return;
		}
		BOOK.delivered(a, left, System.currentTimeMillis());
	}

	/**
	 * AiBazaarBot.tick after its own business (the bot's own thread): the requests of the world are checked, then this bot as a customer
	 * marks its outgrown items, then as an executor looks at the others' requests.
	 * @param budget the adena the bot may spend on the Market (AiBazaarBot.budget)
	 * @param orderUnit the order rule's price a piece (AiBazaarBot.orderUnit)
	 */
	static void marketTick(AiBot bot, Player p, AiBrain.Wish wish, long budget, IntToLongFunction orderUnit)
	{
		final long now = System.currentTimeMillis();
		sweep(now);
		final String name = bot.getName();
		if ((p == null) || (wish == null) || AiCraftLab.isLab(name) || AiQuestLab.is(name) || AiCompanion.serving(bot))
		{
			return;
		}
		customer(bot, p, wish, budget, orderUnit, now);
		executor(bot, p, wish, now);
	}

	// ---------------------------------------------------------------- the check of the requests

	/** The lot gone, the customer out of the world, the executor gone, the term run out. */
	private static void sweep(long now)
	{
		for (Ask a : BOOK.all())
		{
			final AiBazaar.Lot lot = AiBazaar.get(a.lotId);
			if (!askable(lot, a.item))
			{
				BOOK.remove(a);
				log("FARM ASK closed " + a.customer + ": " + AiBazaar.name(a.item) + " (#" + a.item + ") - the lot #" + a.lotId + " is gone" + (a.executor == null ? "" : ", " + a.executor + " is free"), a.customer, a.executor);
				continue;
			}
			final Player cp = online(a.customer);
			if (cp == null)
			{
				BOOK.remove(a);
				log("FARM ASK closed " + a.customer + ": " + AiBazaar.name(a.item) + " (#" + a.item + ") - the customer left the world" + (a.executor == null ? "" : ", " + a.executor + " is free"), a.customer, a.executor);
				continue;
			}
			final String executor = a.executor;
			if ((executor != null) && a.agreed && (online(executor) == null) && BOOK.release(a, false))
			{
				restore(cp, a);
				log("FARM ASK freed " + a.customer + ": " + AiBazaar.name(a.item) + " (#" + a.item + ") - " + executor + " left the world, the lot is common again at " + a.base, a.customer, executor);
			}
		}
		for (Ask a : BOOK.due(now))
		{
			final String executor = a.executor;
			final long unit = a.unit;
			if (!BOOK.release(a, true))
			{
				continue; // Another bot's sweep freed it a moment ago.
			}
			final Player cp = online(a.customer);
			if (cp != null)
			{
				restore(cp, a);
			}
			log("FARM ASK expired " + a.customer + ": " + AiBazaar.name(a.item) + " (#" + a.item + ") - " + executor + " delivered nothing in " + (ASK_TERM_MS / 3_600_000L) + " h, the pin goes, the price " + unit + " -> " + a.base, a.customer, executor);
		}
	}

	/** The lot back to the order rule's price (when a deal had changed it). */
	private static void restore(Player customer, Ask a)
	{
		final AiBazaar.Line l = lineOf(AiBazaar.get(a.lotId), a.item);
		if ((l != null) && (l.unitAdena != a.base))
		{
			AiBazaar.reprice(customer, a.lotId, a.base);
		}
	}

	/** The player of a spawned bot, or {@code null}. */
	private static Player online(String name)
	{
		final AiBot b = name == null ? null : AiBotManager.getInstance().getBot(name);
		return (b == null) || !b.isSpawned() ? null : b.getPlayer();
	}

	// ---------------------------------------------------------------- the customer

	private static void customer(AiBot bot, Player p, AiBrain.Wish wish, long budget, IntToLongFunction orderUnit, long now)
	{
		final String name = bot.getName();
		final Map<Integer, AiFarm.Verdict> verdicts = AiFarm.verdicts(name);
		final Map<Integer, Integer> wanted = AiMarket.wanted(wish);
		for (Ask a : BOOK.asksOf(name))
		{
			// A taken request lives while the item is needed (the executor's own surplus may turn the verdict into MARKET meanwhile).
			if (!wanted.containsKey(a.item) || ((a.executor == null) && (verdicts.get(a.item) != AiFarm.Verdict.ASK)))
			{
				final String executor = a.executor;
				BOOK.remove(a);
				restore(p, a);
				log("FARM ASK closed " + name + ": " + AiBazaar.name(a.item) + " (#" + a.item + ") - no longer needed" + (executor == null ? "" : ", " + executor + " is free"), name, executor);
			}
		}
		for (Map.Entry<Integer, AiFarm.Verdict> e : verdicts.entrySet())
		{
			final int item = e.getKey();
			if ((e.getValue() != AiFarm.Verdict.ASK) || !wanted.containsKey(item) || (BOOK.of(name, item) != null) || (BOOK.asksOf(name).size() >= ASKS_PER_BOT))
			{
				continue;
			}
			final long base = orderUnit.applyAsLong(item);
			if (base <= 0)
			{
				continue;
			}
			final int lotId = askLot(p, item, wanted.get(item), base, budget);
			if ((lotId > 0) && (BOOK.mark(name, item, lotId, base, now) != null))
			{
				final AiBazaar.Line l = lineOf(AiBazaar.get(lotId), item);
				log("FARM ASK post " + name + ": " + AiBazaar.name(item) + " (#" + item + ") x" + (l == null ? 0 : l.count) + " at " + base + " a piece, lot #" + lotId + " - every monster outgrown, a bot of a fitting level may take it", name, null);
			}
		}
	}

	/**
	 * The customer's one-line WTB lot of the item: its own lot (the price back to the order rule), a lot of several lines split (the item alone +
	 * the rest, both at their prices), or a new lot of the order rule within the budget.
	 * @return the lot id, 0 - none now
	 */
	private static int askLot(Player p, int item, int count, long base, long budget)
	{
		for (AiBazaar.Lot lot : AiBazaar.lotsOf(p.getObjectId()))
		{
			if ((lot.kind != AiBazaar.Kind.BUY) || (lineOf(lot, item) == null))
			{
				continue;
			}
			if (!askable(lot, item))
			{
				return 0; // A barter or whole-lot order of the item: it keeps its price, no request on it.
			}
			if (lot.lines.size() == 1)
			{
				if (lot.lines.get(0).unitAdena != base)
				{
					AiBazaar.reprice(p, lot.id, base);
				}
				return lot.id;
			}
			final List<AiBazaar.Line> rest = new ArrayList<>();
			AiBazaar.Line mine = null;
			for (AiBazaar.Line l : lot.lines)
			{
				final AiBazaar.Line copy = new AiBazaar.Line(l.itemId, l.count, l.enchant, 0, 0);
				copy.unitAdena = l.unitAdena;
				if (l.itemId == item)
				{
					mine = copy;
				}
				else
				{
					rest.add(copy);
				}
			}
			if ((mine == null) || !AiBazaar.remove(p, lot.id).ok())
			{
				return 0;
			}
			final AiBazaar.Result back = AiBazaar.post(p, AiBazaar.Kind.BUY, true, rest, 0, List.of(), null);
			if (!back.ok())
			{
				log("FARM ASK split of lot #" + lot.id + ": the rest was not posted again - " + back.text(), p.getName(), null);
			}
			mine.unitAdena = base;
			final AiBazaar.Result r = AiBazaar.post(p, AiBazaar.Kind.BUY, true, List.of(mine), 0, List.of(), null);
			return r.ok() ? r.lotId() : 0;
		}
		if ((count <= 0) || ((base * count) > budget))
		{
			return 0;
		}
		final AiBazaar.Line l = new AiBazaar.Line(item, count, 0, 0, 0);
		l.unitAdena = base;
		final AiBazaar.Result r = AiBazaar.post(p, AiBazaar.Kind.BUY, true, List.of(l), 0, List.of(), null);
		return r.ok() ? r.lotId() : 0;
	}

	// ---------------------------------------------------------------- the executor

	private static void executor(AiBot bot, Player p, AiBrain.Wish wish, long now)
	{
		final String name = bot.getName();
		final boolean holds = BOOK.held(name) != null;
		final boolean free = AiMarket.free(bot, true);
		final boolean inSession = AiFarm.inSession(name);
		// ADR-1006 (owner quiz 30.12: "alone or with its own party"): a party of the bots does not stop it - its leader takes the party along,
		// a member leaves for the request (AiGroup.orderCalls); with a live player in the party it takes none.
		final boolean party = p.isInParty() && (AiGroup.humanIn(p.getParty()) != null);
		if (holds || !free || party || inSession)
		{
			return;
		}
		Ask best = null;
		int bestRank = Integer.MAX_VALUE;
		int looked = 0;
		for (Ask a : BOOK.open(name))
		{
			if (looked++ >= LOOK_MAX)
			{
				break;
			}
			if (AiCraftLab.isLab(a.customer) || AiQuestLab.is(a.customer) || AiCompanion.serving(a.customer))
			{
				continue;
			}
			final AiFarm.Verdict v = AiFarm.judge(name, a.item);
			if (canServe(new Candidate(free, party, false, false, inSession, holds, wish.items().contains(a.item), v)) && (rank(v) < bestRank))
			{
				best = a;
				bestRank = rank(v);
			}
		}
		if (best != null)
		{
			deal(bot, best, now);
		}
	}

	/** The haggle before the work: the customer pays a price a piece not under the floor of fill - the lot repriced and pinned, or refused. */
	private static void deal(AiBot bot, Ask a, long now)
	{
		final String name = bot.getName();
		if (!BOOK.claim(a, name))
		{
			return;
		}
		final AiBot customer = AiBotManager.getInstance().getBot(a.customer);
		final Player cp = online(a.customer);
		final AiBazaar.Lot lot = AiBazaar.get(a.lotId);
		final AiBazaar.Line line = lineOf(lot, a.item);
		String why = null;
		long unit = 0;
		long before = 0;
		int count = 0;
		if ((customer == null) || (cp == null) || !askable(lot, a.item) || (lot.lines.size() != 1) || (line == null))
		{
			why = "the customer or the lot is gone";
		}
		else
		{
			count = line.count;
			before = line.unitAdena;
			final long value = AiBazaarBot.value(a.item);
			if (value <= 0)
			{
				why = "the item has no value";
			}
			else
			{
				final Map<Integer, Integer> goods = new LinkedHashMap<>();
				goods.put(a.item, count);
				final int price = AiMarket.haggle(customer, new AiMarket.Offer(bot, goods, value * count, 0));
				unit = dealUnit(price, count);
				if (!takes(unit, value))
				{
					why = "the price " + unit + " a piece is under the floor " + Math.round(Math.ceil(value * AiBazaarBot.MIN_SELL));
				}
				else
				{
					final AiBazaar.Result r = AiBazaar.reprice(cp, a.lotId, unit);
					if (!r.ok())
					{
						why = "the customer cannot pay: " + r.text();
					}
				}
			}
		}
		if (why != null)
		{
			BOOK.release(a, true);
			log("FARM ASK refused " + name + " -> " + a.customer + ": " + AiBazaar.name(a.item) + " (#" + a.item + ") x" + count + ", the lot " + before + " a piece, the haggle " + unit + " - " + why, a.customer, name);
			return;
		}
		if (!BOOK.deal(a, unit, count, now))
		{
			restore(cp, a); // The customer closed the request during the haggle (its own thread): the lot keeps the order rule's price.
			log("FARM ASK refused " + name + " -> " + a.customer + ": " + AiBazaar.name(a.item) + " (#" + a.item + ") - the request was closed during the haggle, the lot back to " + a.base + " a piece", a.customer, name);
			return;
		}
		log("FARM ASK deal " + name + " -> " + a.customer + ": " + AiBazaar.name(a.item) + " (#" + a.item + ") x" + count + ", the price a piece " + before + " -> " + unit + ", lot #" + a.lotId + " pinned for " + (ASK_TERM_MS / 3_600_000L) + " h", a.customer, name);
	}

	private static void log(String message, String customer, String executor)
	{
		if ((customer != null) && AiDebugLog.on(customer))
		{
			AiDebugLog.log(customer, "FARM", message);
		}
		if ((executor != null) && !executor.equalsIgnoreCase(customer) && AiDebugLog.on(executor))
		{
			AiDebugLog.log(executor, "FARM", message);
		}
	}
}
