/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0101 (owner quiz 23.12: "by order - the bots and the player"): the orders to a crystallizer bot (the Artisan line - Crystallize
 * 248). A bot hands its piece of the owner's list to a crystallizer standing next to it when its craft needs the crystals (one call of the body: the
 * trade, the crystallization, the crystals back less the fee); a live player asks a crystallizer bot in words ("разбей", "кристаллизуй",
 * "crystallize") and trades twice - his pieces, then the crystals back; what the bot owes him in between is written to
 * data\aibots\crystal_orders.json (it lives through a restart; the bot reminds him when he is in the game). The crystallizer breaks its
 * own pieces of the list itself, without an NPC and a fee. Logic only: no Mobius core API - the getters of Player / Item, World.getPlayer, the
 * actions through AiSocial. Reached from outside only through the facade AiCrystal.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;

final class AiCrystalDeal
{
	private static final Logger LOGGER = Logger.getLogger(AiCrystalDeal.class.getName());

	/** The crystallizer keeps this share of the crystals of every piece, percent (rounded down - a small piece costs nothing). */
	static final int FEE_PERCENT = 10;
	/** A live player's request waits this long for his trade, ms. */
	static final long ASK_MS = 5 * 60_000L;
	/** The crystallizer reminds a live player it owes crystals at most this often, ms. */
	static final long REMIND_MS = 10 * 60_000L;
	/** The tick of a crystallizer (its orders) at most this often, ms. */
	static final long TICK_MS = 20_000L;
	/** A crystallizer breaks its own pieces of the list at most this often, ms. */
	static final long OWN_MS = 10 * 60_000L;
	static final Path ORDERS_FILE = Path.of("data", "aibots", "crystal_orders.json");

	static final String SAY_ASK = "Открой трейд и положи вещи - разобью на кристаллы и верну вторым трейдом. Себе беру десятую часть кристаллов. Моё умение берёт до %s-грейда.";
	static final String SAY_OWED_FIRST = "Сначала забери свои кристаллы - открой трейд, я их положу.";
	static final String SAY_REFUSED = "Это я разбить не могу (заточенное в аугменте, не тот грейд для моего умения или вещь не кристаллизуется). Положи другое.";
	static final String SAY_DONE = "Готово: %s. Открой трейд ещё раз - отдам.";
	static final String SAY_THANKS = "Держи. Обращайся.";
	static final String SAY_RETRY = "Трейд не прошёл - открой ещё раз, кристаллы твои.";
	static final String SAY_REMIND = "Я должен тебе кристаллы: %s. Подойди и открой трейд со мной.";
	static final String SAY_NOT_YET = "Ещё не разбил - сумка занята. Напомню, когда будет готово.";

	/** ASKED - the player asked, his trade is awaited (memory only); OWED - the pieces are taken, the crystals are his (written). */
	enum State
	{
		ASKED,
		OWED
	}

	/** One piece of an order: the object id in the crystallizer's bag, the item, its crystals (read when it came). */
	record Piece(int objectId, int itemId, String name, int crystalId, int crystals)
	{
	}

	/**
	 * An order of a live player at a crystallizer bot. {@code pieces} - taken, not broken yet; {@code owed} - crystal id -> count that are
	 * his; {@code back} - object ids of pieces that could not be broken (they go back as they are).
	 */
	record Order(String gnome, String player, State state, List<Piece> pieces, Map<Integer, Integer> owed, List<Integer> back, long since, long reminded)
	{
		Order with(State s, List<Piece> p, Map<Integer, Integer> o, List<Integer> b, long r)
		{
			return new Order(gnome, player, s, List.copyOf(p), Map.copyOf(o), List.copyOf(b), since, r);
		}

		boolean empty()
		{
			return pieces.isEmpty() && back.isEmpty() && owed.values().stream().allMatch(v -> v <= 0);
		}
	}

	private static final Map<String, Order> ORDERS = new ConcurrentHashMap<>();
	private static final Set<Integer> HELD = ConcurrentHashMap.newKeySet();
	private static final Map<String, long[]> TICKS = new ConcurrentHashMap<>();
	private static volatile boolean _loaded;
	/** Review 23.12: the last write of the file failed - nothing of an order is broken until a write goes through (settle). */
	private static volatile boolean _unsaved;

	// Owner quiz 23.12: the order in words, by the line as said. ADR-0058: \b next to Russian words only with the flag U.
	private static final Pattern RU_VERB = Pattern.compile("(?iuU)\\bкристал+из(?:уй|уйте|уешь|уете|уем|овать|ни|ните)\\b");
	private static final Pattern RU_BREAK = Pattern.compile("(?iuU)\\b(?:разбе[йи]|разбейте|разбить|разобь[её]шь|разобь[её]те)\\b");
	private static final Pattern RU_THING = Pattern.compile("(?iuU)\\b(?:кристал\\p{L}*|вещ\\p{L}*|шмот\\p{L}*|предмет\\p{L}*|оруж\\p{L}*|пушк\\p{L}*|брон\\p{L}*|бижу\\p{L}*|меч\\p{L}*|лук\\p{L}*|посох\\p{L}*|кольц\\p{L}*|серьг\\p{L}*|ожерель\\p{L}*)");
	private static final Pattern EN_VERB = Pattern.compile("(?iuU)\\b(?:crystall?i[sz]e|break\\s+(?:it|this|them|my\\s+\\p{L}+)\\s+(?:in)?to\\s+crystals?)\\b");
	private static final Pattern NOT = Pattern.compile("(?iuU)(?:\\bне\\s+(?:\\p{L}+\\s+)?(?:кристал|разб)|\\b(?:don'?t|do\\s+not|never)\\b)");

	private AiCrystalDeal()
	{
	}

	// ---------------------------------------------------------------- the words (pure, tools\crystal_test)

	/** @return the line asks a crystallizer to break things: a verb of crystallizing, or "разбей" with a thing; not a "не ..." / "don't" */
	static boolean order(String text)
	{
		if ((text == null) || text.isBlank() || NOT.matcher(text).find())
		{
			return false;
		}
		return RU_VERB.matcher(text).find() || EN_VERB.matcher(text).find() || (RU_BREAK.matcher(text).find() && RU_THING.matcher(text).find());
	}

	/** @return the crystals the order keeps for the crystallizer of one piece (pure) */
	static int fee(int crystals)
	{
		return Math.max(0, (crystals * FEE_PERCENT) / 100);
	}

	/** @return the highest grade letter a skill level of Crystallize breaks (the rule of RequestCrystallizeItem: C needs 2, B 3, A 4, S 5) */
	static String topGrade(int skillLevel)
	{
		return AiData.GRADES.get(Math.max(AiCrystal.GRADE_D, Math.min(AiCrystal.GRADE_S, skillLevel)));
	}

	// ---------------------------------------------------------------- who takes part

	/** A crystallizer that may take an order: the skill, not the companion on service, not a lab bot. */
	static boolean crystallizer(AiBot bot, Player p)
	{
		return (bot != null) && (p != null) && (AiSocial.crystallizeLevel(p) > 0) && !AiCompanion.serving(bot) && !lab(bot.getName());
	}

	/** ADR-0059: the bots of the labs are cut off from the living - they neither order nor take orders. */
	static boolean lab(String name)
	{
		return AiCraftLab.isLab(name) || AiQuestLab.is(name);
	}

	/** A piece of an order in a bag (the crystallizer's) - not its gear, not sold, stored or put on. */
	static boolean held(int objectId)
	{
		ensureLoaded(); // Review 23.12: after a restart the file holds the pieces again before the first gearWatch / sortBag of the crystallizer.
		return HELD.contains(objectId);
	}

	/**
	 * Review 23.12: the crystals (id -> count) the crystallizer {@code gnome} owes live players - they stay in its bag (AiSocial.sortBag
	 * KEEP), are not crafted (AiSocial.missingForCraft) and are not Market surplus (AiMarket.surplusOf) until the second trade.
	 */
	static Map<Integer, Integer> owedBy(String gnome)
	{
		ensureLoaded();
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		if (gnome == null)
		{
			return out;
		}
		for (Order o : ORDERS.values())
		{
			if ((o.state() == State.OWED) && o.gnome().equalsIgnoreCase(gnome))
			{
				o.owed().forEach((id, n) ->
				{
					if (n > 0)
					{
						out.merge(id, n, Integer::sum);
					}
				});
			}
		}
		return out;
	}

	static int openOrders()
	{
		ensureLoaded();
		return (int) ORDERS.values().stream().filter(o -> o.state() == State.OWED).count();
	}

	private static String key(String gnome, String player)
	{
		return gnome.toLowerCase(Locale.ROOT) + "|" + player.toLowerCase(Locale.ROOT);
	}

	// ---------------------------------------------------------------- a bot's own pieces and a bot's order

	/**
	 * A crystallizer breaks its own pieces of the list (no NPC, no fee). @return the candidates left (a crystallizer - the ones above its skill;
	 * another bot - all of them: the trip goes through Giran for them)
	 */
	static int breakOwn(AiBot bot, Player me, Set<Integer> wish)
	{
		final List<Item> items = AiCrystal.candidates(me, wish);
		if (items.isEmpty() || !crystallizer(bot, me))
		{
			return items.size();
		}
		int left = 0;
		final List<String> done = new ArrayList<>();
		for (Item item : items)
		{
			if (AiSocial.mayBreak(me, item) && AiSocial.crystallizeOwn(me, item.getObjectId()).success())
			{
				done.add(item.getName());
				continue;
			}
			left++;
		}
		if (!done.isEmpty())
		{
			bot.event("craft", "разбил на кристаллы своё: " + String.join(", ", done));
		}
		return left;
	}

	/**
	 * A bot's order: its pieces to the crystallizer bot next to it, one body call each (the trade, the crystallization, the crystals back
	 * less {@value #FEE_PERCENT} %). Only the pieces whose crystals its craft wants ({@code onlyWished}) or all.
	 * @return the pieces broken
	 */
	static int orderNear(AiBot bot, Player me, List<Item> items, Set<Integer> wish, boolean onlyWished)
	{
		if (items.isEmpty() || (bot == null) || AiCompanion.serving(bot) || lab(bot.getName()) || (AiSocial.crystallizeLevel(me) > 0))
		{
			return 0; // A crystallizer breaks its own (breakOwn); the companion and the labs' bots order nothing.
		}
		final Player gnome = gnomeNear(bot, me);
		if (gnome == null)
		{
			return 0;
		}
		int n = 0;
		for (Item item : items)
		{
			final int crystalId = item.getTemplate().getCrystalItemId();
			if ((onlyWished && !wish.contains(crystalId)) || !AiSocial.mayBreak(gnome, item))
			{
				continue;
			}
			final String name = item.getName();
			HELD.add(item.getObjectId());
			final int got;
			try
			{
				got = AiSocial.crystallizeFor(me, gnome, item.getObjectId(), FEE_PERCENT);
			}
			finally
			{
				HELD.remove(item.getObjectId());
			}
			if (got > 0)
			{
				n++;
				bot.event("craft", gnome.getName() + " разбил мне " + name + " на кристаллы (" + got + ")");
			}
		}
		return n;
	}

	/** The crystallizer bot within the trade range of {@code me} with the highest skill (free, not fighting), or {@code null}. */
	static Player gnomeNear(AiBot bot, Player me)
	{
		Player best = null;
		int bestLevel = 0;
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			final Player p = b.getPlayer();
			if ((b == bot) || (p == null) || !p.isOnline() || p.isDead() || p.isInCombat() || p.isProcessingTransaction() || !crystallizer(b, p) || (me.calculateDistance3D(p) > AiSocial.TRADE_RANGE))
			{
				continue;
			}
			final int level = AiSocial.crystallizeLevel(p);
			if (level > bestLevel)
			{
				best = p;
				bestLevel = level;
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- a live player's order

	/** A live player's line to a crystallizer bot (a whisper, or the bot named aloud). @return handled (the model does not answer) */
	static boolean onWord(AiBot bot, Player player, String text)
	{
		if ((bot == null) || (player == null) || AiBotManager.getInstance().isBot(player))
		{
			return false;
		}
		// ADR-0103: the answer to "your last piece of the kind - sure?" - his "yes" lets the next trade take it.
		if ((bot.getPlayer() != null) && AiCrystalAsk.answer(key(bot.getName(), player.getName()), text, System.currentTimeMillis()))
		{
			final Order asked = ORDERS.get(key(bot.getName(), player.getName()));
			if ((asked != null) && (asked.state() == State.ASKED))
			{
				ORDERS.replace(key(bot.getName(), player.getName()), asked, new Order(asked.gnome(), asked.player(), State.ASKED, List.of(), Map.of(), List.of(), System.currentTimeMillis(), asked.reminded()));
			}
			AiSocial.whisper(bot.getPlayer(), player, AiCrystalAsk.SAY_SURE_OK);
			return true;
		}
		if (!order(text))
		{
			return false;
		}
		final Player me = bot.getPlayer();
		if (!crystallizer(bot, me) || lab(player.getName()))
		{
			return false; // Not a crystallizer: the line goes on to the model.
		}
		ensureLoaded();
		final String k = key(bot.getName(), player.getName());
		final Order was = ORDERS.get(k);
		if ((was != null) && (was.state() == State.OWED))
		{
			AiSocial.whisper(me, player, SAY_OWED_FIRST);
			return true;
		}
		final long now = System.currentTimeMillis();
		ORDERS.put(k, new Order(bot.getName(), player.getName(), State.ASKED, List.of(), Map.of(), List.of(), now, now));
		AiSocial.whisper(me, player, String.format(SAY_ASK, topGrade(AiSocial.crystallizeLevel(me))));
		LOGGER.info("AiCrystalDeal: " + player.getName() + " asked " + bot.getName() + " to crystallize.");
		return true;
	}

	/** A live player's line aloud: the one bot he named (or holds in target). */
	static boolean onNear(Player player, String text, List<AiBot> named)
	{
		return (named != null) && (named.size() == 1) && onWord(named.get(0), player, text);
	}

	/** Hook H4 through AiBotManager: a live player opens a trade with a crystallizer that has his order. @return handled */
	static boolean onTradeRequest(AiBot bot, Player player)
	{
		if ((bot == null) || (player == null) || AiCompanion.serving(bot))
		{
			return false;
		}
		ensureLoaded();
		final String k = key(bot.getName(), player.getName());
		final Order o = ORDERS.get(k);
		final Player me = bot.getPlayer();
		if ((o == null) || (me == null))
		{
			return false;
		}
		if (o.state() == State.ASKED)
		{
			if ((System.currentTimeMillis() - o.since()) > ASK_MS)
			{
				ORDERS.remove(k, o);
				AiCrystalAsk.forget(k);
				return false;
			}
			// Review 23.12: a piece is held when the bot confirms - before the exchange, not a second after it (the crystallizer's own tick
			// must not sell, store or put it on in between); the ones that did not come are let go in received.
			// ADR-0103 (owner quiz 24.12): his last piece of a kind is not taken without his "yes" - it is named after the trade.
			final Set<Integer> marked = ConcurrentHashMap.newKeySet();
			final Set<Integer> seen = ConcurrentHashMap.newKeySet();
			final Map<Integer, String> doubted = new ConcurrentHashMap<>();
			AiSocial.takeItemsTrade(me, player, item ->
			{
				boolean fits = AiSocial.mayBreak(me, item);
				if (fits && !AiCrystalAsk.sure(k, item.getObjectId(), System.currentTimeMillis()) && AiCrystalAsk.lastOne(player, item, seen))
				{
					doubted.put(item.getObjectId(), item.getName());
					fits = false;
				}
				seen.add(item.getObjectId());
				if (fits && marked.add(item.getObjectId()))
				{
					HELD.add(item.getObjectId());
				}
				return fits;
			}, ids ->
			{
				if ((ids == null) && !doubted.isEmpty())
				{
					marked.forEach(HELD::remove); // The trade was cancelled over the doubted pieces: nothing came.
					AiCrystalAsk.doubt(k, doubted.keySet(), new ArrayList<>(doubted.values()), System.currentTimeMillis());
					AiSocial.whisper(me, player, AiCrystalAsk.question(k));
					return;
				}
				received(bot, me, player, ids, marked);
			});
			return true;
		}
		final Order now = settle(me, o);
		if (!hasToGive(me, now))
		{
			AiSocial.whisper(me, player, SAY_NOT_YET); // Review 23.12: nothing broken yet (busy, a full bag) - no trade window to cancel.
			return true;
		}
		AiSocial.giveItemsTrade(me, player, now.owed(), now.back(), (stacks, objects) -> paid(bot, me, player, stacks, objects));
		return true;
	}

	/** Review 23.12: the crystallizer has something of the order in its bag to put into the second trade. */
	private static boolean hasToGive(Player me, Order o)
	{
		for (Map.Entry<Integer, Integer> e : o.owed().entrySet())
		{
			if ((e.getValue() > 0) && (me.getInventory().getInventoryItemCount(e.getKey(), -1) > 0))
			{
				return true;
			}
		}
		for (int id : o.back())
		{
			if (AiSocial.crystalsOf(me, id) != null)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The first trade ended: {@code ids} - the object ids that came ({@code null} - refused or cancelled); {@code marked} - the pieces held
	 * when the bot confirmed (the ones that did not come are let go).
	 */
	static void received(AiBot bot, Player me, Player player, List<Integer> ids, Set<Integer> marked)
	{
		for (int id : marked)
		{
			if ((ids == null) || !ids.contains(id))
			{
				HELD.remove(id);
			}
		}
		received(bot, me, player, ids);
	}

	/** The first trade ended: {@code ids} - the object ids that came ({@code null} - refused or cancelled). */
	static void received(AiBot bot, Player me, Player player, List<Integer> ids)
	{
		final String k = key(bot.getName(), player.getName());
		if ((ids == null) || ids.isEmpty())
		{
			if (ids == null)
			{
				AiSocial.whisper(me, player, SAY_REFUSED);
			}
			return; // The request stays (until ASK_MS) - he may put another piece.
		}
		final List<Piece> pieces = new ArrayList<>();
		for (int id : ids)
		{
			final int[] c = AiSocial.crystalsOf(me, id);
			if (c != null)
			{
				pieces.add(new Piece(id, c[0], AiSocial.itemNameOf(c[0]), c[1], c[2]));
			}
		}
		HELD.addAll(ids);
		AiCrystalAsk.forget(k);
		final Order o = new Order(bot.getName(), player.getName(), State.OWED, List.copyOf(pieces), Map.of(), List.of(), System.currentTimeMillis(), 0);
		ORDERS.put(k, o);
		save(); // Written before anything is broken: a restart finds the pieces (or their crystals) owed.
		final Order done = settle(me, o);
		AiSocial.whisper(me, player, String.format(SAY_DONE, describe(done)));
		LOGGER.info("AiCrystalDeal: " + bot.getName() + " took " + pieces.size() + " piece(s) of " + player.getName() + " to crystallize - owes " + describe(done) + ".");
	}

	/**
	 * The pieces of an order not broken yet: a piece still in the bag is broken now (its crystals less the fee are his), a piece gone from
	 * the bag was broken before a restart (its crystals were recorded when it came); one that cannot be broken goes back as it is.
	 */
	static Order settle(Player me, Order o)
	{
		if (o.pieces().isEmpty())
		{
			return o;
		}
		if (_unsaved && !save())
		{
			return o; // Review 23.12: the order is not on the disk - nothing of it is broken until it is.
		}
		final Map<Integer, Integer> owed = new LinkedHashMap<>(o.owed());
		final List<Integer> back = new ArrayList<>(o.back());
		final List<Piece> pending = new ArrayList<>();
		for (Piece p : o.pieces())
		{
			if (AiSocial.crystalsOf(me, p.objectId()) == null)
			{
				owed.merge(p.crystalId(), p.crystals() - fee(p.crystals()), Integer::sum); // Broken before a restart.
			}
			else if (!AiSocial.mayBreak(me, p.objectId()))
			{
				back.add(p.objectId());
				continue; // Still held: it goes back as it is in the second trade.
			}
			else if (AiSocial.crystallizeOwn(me, p.objectId()).success())
			{
				owed.merge(p.crystalId(), p.crystals() - fee(p.crystals()), Integer::sum);
			}
			else
			{
				pending.add(p);
				continue; // Busy now (a trade window, a full bag): the crystallizer's tick tries again.
			}
			HELD.remove(p.objectId());
		}
		if (pending.size() == o.pieces().size())
		{
			return o;
		}
		final Order now = o.with(State.OWED, pending, owed, back, o.reminded());
		ORDERS.replace(key(o.gnome(), o.player()), o, now);
		save();
		return now;
	}

	/**
	 * The second trade ended: {@code stacks} - crystal id -> count that went to the player, {@code objects} - pieces given back
	 * ({@code stacks == null} - no exchange). What did not go stays owed.
	 */
	static void paid(AiBot bot, Player me, Player player, Map<Integer, Integer> stacks, List<Integer> objects)
	{
		final String k = key(bot.getName(), player.getName());
		final Order o = ORDERS.get(k);
		if (o == null)
		{
			return;
		}
		final Order rest = afterPay(o, stacks, objects);
		if (rest == o)
		{
			AiSocial.whisper(me, player, SAY_RETRY);
			return;
		}
		objects.forEach(HELD::remove);
		if (rest.empty())
		{
			ORDERS.remove(k, o);
			save();
			AiSocial.whisper(me, player, SAY_THANKS);
			bot.event("craft", "разбил вещи игроку " + player.getName() + " и отдал кристаллы: " + describe(o));
			LOGGER.info("AiCrystalDeal: " + bot.getName() + " gave " + player.getName() + " " + describe(o) + " - the order is closed.");
			return;
		}
		ORDERS.replace(k, o, rest);
		save();
		AiSocial.whisper(me, player, String.format(SAY_REMIND, describe(rest)));
	}

	/** The order after the second trade (pure, tools\crystal_test): {@code o} itself when nothing went. */
	static Order afterPay(Order o, Map<Integer, Integer> stacks, List<Integer> objects)
	{
		if ((stacks == null) || (objects == null) || (stacks.values().stream().allMatch(v -> v <= 0) && objects.isEmpty()))
		{
			return o;
		}
		final Map<Integer, Integer> owed = new LinkedHashMap<>();
		o.owed().forEach((id, n) ->
		{
			final int left = n - stacks.getOrDefault(id, 0);
			if (left > 0)
			{
				owed.put(id, left);
			}
		});
		final List<Integer> back = new ArrayList<>(o.back());
		back.removeAll(objects);
		return o.with(State.OWED, o.pieces(), owed, back, o.reminded());
	}

	/** The crystallizer's tick (AiBot, gated {@value #TICK_MS} ms): the requests that expired, the pieces left by a restart, the reminders, its own pieces. */
	static void tick(AiBot bot, Player me)
	{
		final long now = System.currentTimeMillis();
		final long[] t = TICKS.computeIfAbsent(bot.getName().toLowerCase(Locale.ROOT), x -> new long[2]);
		if ((now - t[0]) < TICK_MS)
		{
			return;
		}
		t[0] = now;
		if (!crystallizer(bot, me))
		{
			return;
		}
		ensureLoaded();
		for (Order o : new ArrayList<>(ORDERS.values()))
		{
			if (!o.gnome().equalsIgnoreCase(bot.getName()))
			{
				continue;
			}
			if (o.state() == State.ASKED)
			{
				if ((now - o.since()) > ASK_MS)
				{
					ORDERS.remove(key(o.gnome(), o.player()), o);
				}
				continue;
			}
			final Order s = settle(me, o);
			final Player player = World.getPlayer(o.player());
			if ((player == null) || !player.isOnline())
			{
				if (s.reminded() != 0)
				{
					ORDERS.replace(key(o.gnome(), o.player()), s, s.with(State.OWED, s.pieces(), s.owed(), s.back(), 0)); // He hears it at his next login.
				}
				continue;
			}
			if ((now - s.reminded()) > REMIND_MS)
			{
				ORDERS.replace(key(o.gnome(), o.player()), s, s.with(State.OWED, s.pieces(), s.owed(), s.back(), now));
				AiSocial.whisper(me, player, String.format(SAY_REMIND, describe(s)));
			}
		}
		if (((now - t[1]) >= OWN_MS) && !me.isInCombat() && !me.isDead())
		{
			t[1] = now;
			breakOwn(bot, me, bot.getGoals().getWish().items());
		}
	}

	/**
	 * //aibot wipe (step 0, the crystallizer still in the world): what it owes a live player online goes straight into his bag (the core's
	 * transfer, nothing is created); an offline player's order is lost - named in the answer.
	 */
	static List<String> wipe(String gnome, Player bp)
	{
		ensureLoaded();
		final List<String> out = new ArrayList<>();
		for (Order o : new ArrayList<>(ORDERS.values()))
		{
			if (!o.gnome().equalsIgnoreCase(gnome) || (o.state() != State.OWED))
			{
				continue;
			}
			final Player to = World.getPlayer(o.player());
			boolean all = (bp != null) && (to != null);
			if (all)
			{
				final Order s = settle(bp, o);
				for (Map.Entry<Integer, Integer> e : s.owed().entrySet())
				{
					all &= (e.getValue() <= 0) || (AiSocial.handOverStack(bp, to, e.getKey(), e.getValue()) >= e.getValue());
				}
				for (int id : s.back())
				{
					all &= AiSocial.handOver(bp, to, id) > 0;
				}
				for (Piece p : s.pieces())
				{
					all &= AiSocial.handOver(bp, to, p.objectId()) > 0; // Not broken yet: his piece goes back as it is.
				}
			}
			ORDERS.remove(key(o.gnome(), o.player()));
			o.pieces().forEach(p -> HELD.remove(p.objectId()));
			o.back().forEach(HELD::remove);
			out.add("Crystal order " + gnome + " -> " + o.player() + ": " + (all ? "the crystals went into his bag" : to == null ? "the player is offline - lost" : "given in part"));
		}
		if (!out.isEmpty())
		{
			save();
		}
		return out;
	}

	private static String describe(Order o)
	{
		final List<String> parts = new ArrayList<>();
		o.owed().forEach((id, n) ->
		{
			if (n > 0)
			{
				parts.add(AiSocial.itemNameOf(id) + " x" + n);
			}
		});
		if (!o.back().isEmpty())
		{
			parts.add("вещей назад: " + o.back().size());
		}
		return parts.isEmpty() ? "ничего" : String.join(", ", parts);
	}

	// ---------------------------------------------------------------- the file

	private static void ensureLoaded()
	{
		if (_loaded)
		{
			return;
		}
		synchronized (ORDERS)
		{
			if (_loaded)
			{
				return;
			}
			_loaded = true;
			load();
		}
	}

	/** data\aibots\crystal_orders.json into memory (the restart): the OWED orders; their pieces not broken yet are held again. */
	static void load()
	{
		ORDERS.clear();
		if (!Files.exists(ORDERS_FILE))
		{
			return;
		}
		boolean bad = false;
		try
		{
			final Object root = AiData.parseJson(Files.readString(ORDERS_FILE, StandardCharsets.UTF_8));
			for (Object o : AiData.getList(root, "orders"))
			{
				try
				{
					loadOrder(o);
				}
				catch (Exception e)
				{
					bad = true; // Review 23.12: one bad order does not lose the others.
					LOGGER.warning("AiCrystalDeal: an order of " + ORDERS_FILE.toAbsolutePath() + " is skipped: " + e);
				}
			}
			LOGGER.info("AiCrystalDeal: " + ORDERS.size() + " crystal order(s) of live players owed (" + ORDERS_FILE + ").");
		}
		catch (Exception e)
		{
			bad = true;
			LOGGER.warning("AiCrystalDeal: cannot read " + ORDERS_FILE.toAbsolutePath() + ": " + e);
		}
		if (bad)
		{
			keepBroken(); // Review 23.12: the next save writes over the file - its debts are kept beside it first.
		}
	}

	/** One order of the file into memory (its pieces held again). */
	private static void loadOrder(Object o)
	{
		final List<Piece> pieces = new ArrayList<>();
		for (Object p : AiData.getList(o, "pieces"))
		{
			pieces.add(new Piece(AiData.getInt(p, "objectId"), AiData.getInt(p, "itemId"), AiData.getString(p, "name", ""), AiData.getInt(p, "crystalId"), AiData.getInt(p, "crystals")));
		}
		final Map<Integer, Integer> owed = new LinkedHashMap<>();
		if (AiData.get(o, "owed") instanceof Map<?, ?> m)
		{
			m.forEach((id, n) -> owed.put(Integer.parseInt(String.valueOf(id)), n instanceof Double d ? d.intValue() : 0));
		}
		final List<Integer> back = new ArrayList<>();
		for (Object b : AiData.getList(o, "back"))
		{
			if (b instanceof Double d)
			{
				back.add(d.intValue());
			}
		}
		final Order order = new Order(AiData.getString(o, "gnome", ""), AiData.getString(o, "player", ""), State.OWED, List.copyOf(pieces), Map.copyOf(owed), List.copyOf(back), (long) AiData.getDouble(o, "since"), 0);
		if (!order.gnome().isEmpty() && !order.player().isEmpty() && !order.empty())
		{
			ORDERS.put(key(order.gnome(), order.player()), order);
			pieces.forEach(p -> HELD.add(p.objectId())); // Held only when the whole order was read.
			HELD.addAll(back);
		}
	}

	/**
	 * The OWED orders to the file (through a temporary copy). Review 23.12: a file read with errors is kept beside it first
	 * ({@code .broken}); a failed write is reported and remembered ({@code _unsaved}). @return written
	 */
	static synchronized boolean save()
	{
		final List<Object> list = new ArrayList<>();
		for (Order o : ORDERS.values())
		{
			if (o.state() != State.OWED)
			{
				continue;
			}
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("gnome", o.gnome());
			m.put("player", o.player());
			m.put("since", (double) o.since());
			final List<Object> pieces = new ArrayList<>();
			for (Piece p : o.pieces())
			{
				final Map<String, Object> pm = new LinkedHashMap<>();
				pm.put("objectId", (double) p.objectId());
				pm.put("itemId", (double) p.itemId());
				pm.put("name", p.name());
				pm.put("crystalId", (double) p.crystalId());
				pm.put("crystals", (double) p.crystals());
				pieces.add(pm);
			}
			m.put("pieces", pieces);
			final Map<String, Object> owed = new LinkedHashMap<>();
			o.owed().forEach((id, n) -> owed.put(String.valueOf(id), (double) n));
			m.put("owed", owed);
			final List<Object> back = new ArrayList<>();
			o.back().forEach(b -> back.add((double) b));
			m.put("back", back);
			list.add(m);
		}
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("format", 1.0);
		root.put("orders", list);
		try
		{
			Files.createDirectories(ORDERS_FILE.toAbsolutePath().getParent());
			final Path tmp = ORDERS_FILE.resolveSibling(ORDERS_FILE.getFileName() + ".tmp");
			Files.writeString(tmp, AiLlm.toJsonText(root), StandardCharsets.UTF_8);
			Files.move(tmp, ORDERS_FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			_unsaved = false;
			return true;
		}
		catch (Exception e)
		{
			_unsaved = true;
			LOGGER.warning("AiCrystalDeal: cannot write " + ORDERS_FILE.toAbsolutePath() + " - the pieces of the orders wait unbroken: " + e);
			return false;
		}
	}

	/** Review 23.12: a crystal_orders.json read with errors is copied beside it once ({@code .broken}, then {@code .broken.<time>}) before any write. */
	private static void keepBroken()
	{
		try
		{
			Path kept = ORDERS_FILE.resolveSibling(ORDERS_FILE.getFileName() + ".broken");
			if (Files.exists(kept))
			{
				kept = ORDERS_FILE.resolveSibling(ORDERS_FILE.getFileName() + ".broken." + System.currentTimeMillis());
			}
			Files.copy(ORDERS_FILE, kept);
			LOGGER.warning("AiCrystalDeal: " + ORDERS_FILE.toAbsolutePath() + " had errors - kept as " + kept.getFileName() + " (the debts there are fixed by hand).");
		}
		catch (Exception e)
		{
			LOGGER.warning("AiCrystalDeal: cannot keep the broken " + ORDERS_FILE.toAbsolutePath() + ": " + e);
		}
	}

	/** tools\crystal_test: the memory as after a restart (the file is read again on the next use). */
	static void forgetForTest()
	{
		ORDERS.clear();
		HELD.clear();
		_loaded = false;
	}

	/** tools\crystal_test: an order put as the first trade leaves it (no bot, no body). */
	static void putForTest(Order o)
	{
		ensureLoaded();
		ORDERS.put(key(o.gnome(), o.player()), o);
		o.pieces().forEach(p -> HELD.add(p.objectId()));
	}

	/** tools\crystal_test: the order of a crystallizer and a player, or {@code null}. */
	static Order orderOf(String gnome, String player)
	{
		ensureLoaded();
		return ORDERS.get(key(gnome, player));
	}
}
