/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1010 (owner 31.12: "if a recipe of a quest they do not need comes to one of them, they offer it to the one in the clan or the group who
 * needs it for something they need"; "may a bot write to a live player of its group or clan ... - yes, once in 10 minutes to one player"): the
 * exchange of the things that lie idle. Logic file: no core calls - getters, AiSocial.swapGoods, AiBazaar.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;
import java.util.function.IntToLongFunction;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * The exchange (ARCHITECTURE 18zzzzn):
 * <ol>
 * <li><b>Between bots</b> ({@link #tick}): a bot looks at its party, its clanmates and friends standing next to it: a recipe (or a chapter of the
 * Giants' Cave) that lies here idle and is lacking there, for something that lies idle there and is lacking here ({@link #pick}). The difference
 * is paid in adena, clanmates and friends do not count it. Nobody walks anywhere for it and nothing waits for it: the trade is made at once or
 * not at all. Nothing to give back - the recipe is given or sold as in a farming group (AiFarmShare).</li>
 * <li><b>For the clan</b>: a recipe a clanmate's goal lacks counts as the bot's own need; it goes to the clan warehouse (AiClanWork).</li>
 * <li><b>A live player</b> ({@link #human}) of the bot's party or clan: a lot for him alone on the Market and one line in a whisper, at most once
 * in {@value #TELL_MS} ms to one player from all the bots together; on the page of the lot - what the bot takes instead of adena.</li>
 * </ol>
 */
final class AiSwap
{
	/** Milliseconds between two looks of a bot around itself; between its looks at the live players. */
	static final long GAP_MS = 60_000L;
	static final long HUMAN_GAP_MS = 3 * 60_000L;
	/** Milliseconds between two whispers to one player (the owner 31.12: "not more often than once in 10 minutes"). */
	static final long TELL_MS = 10 * 60_000L;
	/** Milliseconds: the same thing is not offered to the same player again. */
	static final long SAME_MS = 24 * 60 * 60_000L;
	/** The price for a live clanmate; for one of the party - by the affinity from {@value #PARTY_PRICE} of the value to it whole. */
	static final double CLAN_PRICE = 0.6;
	static final double PARTY_PRICE = 0.8;
	/** Things the bot names instead of adena. */
	static final int TAKES = 4;
	/** Neighbours looked through at a time (every one costs two looks at a bag). */
	static final int LOOK = 6;
	/** Pieces of a material in one exchange. */
	static final int PIECES = 500;

	/** What goes there and what comes back; {@code topUp} - adena the one who gives {@code out} gets (below 0 - pays). */
	record Trade(int out, int outCount, int in, int inCount, long topUp)
	{
	}

	/** What a bot takes from this player instead of adena for one line of its lot. */
	record Takes(int player, int line, int item, List<AiBazaar.Want> wants, long until)
	{
	}

	private static final Map<String, Long> NEXT = new ConcurrentHashMap<>();
	private static final Map<String, Long> NEXT_HUMAN = new ConcurrentHashMap<>();
	private static final Map<Integer, Long> TOLD = new ConcurrentHashMap<>();
	private static final Map<Long, Long> TOLD_ITEM = new ConcurrentHashMap<>();
	private static final Map<Integer, Takes> TAKES_FOR = new ConcurrentHashMap<>();

	private AiSwap()
	{
	}

	// ---------------------------------------------------------------- pure rules (harness)

	/** Pieces of an item that make up {@code worth}, no more than there are and are needed. */
	static int pieces(long worth, long unit, int most)
	{
		return unit <= 0 ? 0 : (int) Math.max(1, Math.min(Math.min(PIECES, most), Math.round((double) worth / unit)));
	}

	/**
	 * The best exchange of two: a pair with a recipe (or a chapter) on one side at least, the dearest thing changing hands, then the smallest
	 * difference in worth. {@code null} - they have nothing for each other.
	 * @param single a thing that goes one at a time (a recipe, a chapter)
	 * @param friends the difference is not counted
	 */
	static Trade pick(Map<Integer, Integer> mySpare, Map<Integer, Integer> hisLacks, Map<Integer, Integer> hisSpare, Map<Integer, Integer> myLacks, IntToLongFunction value, IntPredicate single, boolean friends)
	{
		Trade best = null;
		long bestTop = 0;
		long bestGap = 0;
		for (Map.Entry<Integer, Integer> a : mySpare.entrySet())
		{
			final int most = Math.min(a.getValue(), hisLacks.getOrDefault(a.getKey(), 0));
			final long va = value.applyAsLong(a.getKey());
			if ((most <= 0) || (va <= 0))
			{
				continue;
			}
			for (Map.Entry<Integer, Integer> b : hisSpare.entrySet())
			{
				final int back = Math.min(b.getValue(), myLacks.getOrDefault(b.getKey(), 0));
				final long vb = value.applyAsLong(b.getKey());
				final boolean oneA = single.test(a.getKey());
				final boolean oneB = single.test(b.getKey());
				if ((back <= 0) || (vb <= 0) || (!oneA && !oneB) || a.getKey().equals(b.getKey()))
				{
					continue;
				}
				final int out = oneA ? 1 : pieces(vb, va, most);
				final int in = oneB ? 1 : pieces(va, vb, back);
				final long gap = (va * out) - (vb * in);
				final long top = Math.max(oneA ? va : 0, oneB ? vb : 0);
				if ((best == null) || (top > bestTop) || ((top == bestTop) && (Math.abs(gap) < bestGap)))
				{
					best = new Trade(a.getKey(), out, b.getKey(), in, friends ? 0 : gap);
					bestTop = top;
					bestGap = Math.abs(gap);
				}
			}
		}
		return best;
	}

	/** One whisper to a player in {@value #TELL_MS} ms, the same thing once a day. */
	static boolean mayTell(Long lastToHim, Long lastOfItem, long now)
	{
		return ((lastToHim == null) || ((now - lastToHim) >= TELL_MS)) && ((lastOfItem == null) || ((now - lastOfItem) >= SAME_MS));
	}

	/** The price for a live player. */
	static long price(long value, boolean clan, int affinity)
	{
		return Math.max(1, Math.round(value * (clan ? CLAN_PRICE : 1.0 - ((1.0 - PARTY_PRICE) * Math.min(1.0, Math.max(0, affinity) / 50.0)))));
	}

	// ---------------------------------------------------------------- what lies idle, what is lacking

	/** A recipe or a chapter: goes one at a time, starts an exchange. */
	static boolean single(int item)
	{
		final AiData.Good g = AiData.getGood(item);
		return g != null ? "recipe".equals(g.cls()) : AiRecipeQuest.chapterValue(item) > 0;
	}

	static long value(int item)
	{
		final long v = AiBazaarBot.value(item);
		return v > 0 ? v : AiRecipeQuest.chapterValue(item);
	}

	/** What lies over the bot's own plan, in its bag. */
	private static Map<Integer, Integer> spare(AiBot bot, Player p)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		AiMarket.surplusOf(bot).forEach((id, n) ->
		{
			final int have = Math.min(n, p.getInventory().getInventoryItemCount(id, -1, false));
			if ((have > 0) && !AiClanWork.holds(bot.getName(), id) && !AiDwarfWork.holds(bot.getName(), id))
			{
				out.put(id, have);
			}
		});
		out.putAll(AiRecipeQuest.chaptersSpare(bot, p));
		return out;
	}

	/** What the bot's goal, the stock of its next grade and its quests lack. */
	private static Map<Integer, Integer> lacks(AiBot bot, Player p)
	{
		final AiBrain.Wish wish = bot.getGoals().getWish();
		final Map<Integer, Integer> out = new LinkedHashMap<>(AiMarket.wanted(wish));
		wish.stock().forEach((id, n) ->
		{
			if (single(id))
			{
				out.putIfAbsent(id, n);
			}
		});
		out.replaceAll((id, n) -> n - p.getInventory().getInventoryItemCount(id, -1, false));
		out.putAll(AiRecipeQuest.chaptersLacking(bot, p));
		out.values().removeIf(n -> n <= 0);
		return out;
	}

	/** The recipes of {@code offered} a clanmate lacks: the bot takes them for the clan while it carries no other task of it. */
	private static Set<Integer> forClan(AiBot bot, Player p, Set<Integer> offered, Map<Integer, Integer> lacks)
	{
		final Set<Integer> out = new LinkedHashSet<>();
		if ((p.getClanId() > 0) && AiClanWork.idle(bot.getName()))
		{
			for (int id : offered)
			{
				final AiData.Good g = AiData.getGood(id);
				if ((g != null) && "recipe".equals(g.cls()) && !lacks.containsKey(id) && AiClanWork.needs(p, id))
				{
					out.add(id);
				}
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- between bots

	/** AiGroup.slowTick: looks around; one exchange a look. */
	static void tick(AiBot bot, Player p, long now)
	{
		if ((NEXT.getOrDefault(bot.getName(), 0L) > now) || p.isInCombat() || p.isDead() || p.isProcessingTransaction() || AiQuestMates.outsider(bot))
		{
			return;
		}
		NEXT.put(bot.getName(), now + GAP_MS);
		if (NEXT_HUMAN.getOrDefault(bot.getName(), 0L) <= now)
		{
			NEXT_HUMAN.put(bot.getName(), now + HUMAN_GAP_MS);
			human(bot, p, now);
		}
		Map<Integer, Integer> spare = null;
		Map<Integer, Integer> lacks = null;
		int looked = 0;
		final List<AiBot> bots = new ArrayList<>(AiBotManager.getInstance().getBots());
		java.util.Collections.shuffle(bots); // In a crowd of clanmates - not the same few every time.
		for (AiBot other : bots)
		{
			final Player mate = other == bot ? null : other.getPlayer();
			if ((mate == null) || mate.isDead() || mate.isInCombat() || mate.isProcessingTransaction() || (p.calculateDistance3D(mate) > AiSocial.TRADE_RANGE) || AiQuestMates.outsider(other))
			{
				continue;
			}
			final boolean clan = AiFarmPack.sameClan(p, mate);
			final boolean party = p.isInParty() && (p.getParty() == mate.getParty());
			final int affinity = bot.getPersona().affinity(mate.getName());
			if ((affinity <= AiFarmShare.FOE) || (!clan && !party && (affinity < AiFarmShare.FRIEND)))
			{
				continue;
			}
			if (spare == null)
			{
				spare = spare(bot, p); // Counted only when somebody stands near.
				lacks = lacks(bot, p);
				if (spare.keySet().stream().noneMatch(AiSwap::single) && lacks.keySet().stream().noneMatch(AiSwap::single))
				{
					return; // No recipe and no chapter on either side: nothing starts an exchange.
				}
			}
			if ((++looked > LOOK) || exchange(bot, p, other, mate, spare, lacks, clan || (affinity >= AiFarmShare.FRIEND)))
			{
				return;
			}
		}
	}

	private static boolean exchange(AiBot bot, Player p, AiBot other, Player mate, Map<Integer, Integer> all, Map<Integer, Integer> lacks, boolean friends)
	{
		final Map<Integer, Integer> spare = forOthers(p, all, AiFarmPack.sameClan(p, mate));
		final Map<Integer, Integer> hisSpare = forOthers(mate, spare(other, mate), AiFarmPack.sameClan(p, mate));
		final Map<Integer, Integer> hisLacks = lacks(other, mate);
		final Set<Integer> myClan = forClan(bot, p, hisSpare.keySet(), lacks);
		final Set<Integer> hisClan = forClan(other, mate, spare.keySet(), hisLacks);
		final Map<Integer, Integer> need = new HashMap<>(lacks);
		final Map<Integer, Integer> hisNeed = new HashMap<>(hisLacks);
		if (!AiFarmPack.sameClan(p, mate))
		{
			// Between clanmates the clan's queue is served by the clan warehouse: whoever holds the recipe brings it there itself.
			myClan.forEach(id -> need.put(id, 1));
			hisClan.forEach(id -> hisNeed.put(id, 1));
		}
		final Trade t = pick(spare, hisNeed, hisSpare, need, AiSwap::value, AiSwap::single, friends);
		if (t != null)
		{
			return trade(bot, p, other, mate, t, need, hisNeed, lacks, hisLacks);
		}
		// Nothing to give back: a clanmate or a friend gets the recipe, one of the party buys it.
		for (Map.Entry<Integer, Integer> e : spare.entrySet())
		{
			if (single(e.getKey()) && (hisLacks.getOrDefault(e.getKey(), 0) > 0) && AiBag.roomToTake(mate, e.getKey(), 1, false) && AiFarmShare.hand(bot, p, other, mate, e.getKey(), 1, AiFarmShare.deal(AiFarmPack.sameClan(p, mate), bot.getPersona().affinity(mate.getName()), AiBuffs.greedOf(bot))))
			{
				return true;
			}
		}
		return false;
	}

	/** Outside the clan goes nothing a clanmate's goal lacks. */
	private static Map<Integer, Integer> forOthers(Player p, Map<Integer, Integer> spare, boolean sameClan)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>(spare);
		if (!sameClan && (p.getClanId() > 0))
		{
			out.keySet().removeIf(id -> single(id) && AiClanWork.needs(p, id));
		}
		return out;
	}

	private static boolean trade(AiBot bot, Player p, AiBot other, Player mate, Trade t, Map<Integer, Integer> need, Map<Integer, Integer> hisNeed, Map<Integer, Integer> lacks, Map<Integer, Integer> hisLacks)
	{
		final long pays = Math.max(0, -t.topUp());
		final long gets = Math.max(0, t.topUp());
		if ((p.getAdena() < pays) || (mate.getAdena() < gets) || !AiBag.roomToTake(mate, t.out(), t.outCount(), false) || !AiBag.roomToTake(p, t.in(), t.inCount(), false))
		{
			return false;
		}
		final String out = words(t.out(), t.outCount());
		final String in = words(t.in(), t.inCount());
		if (!AiSocial.swapGoods(p, Map.of(t.out(), t.outCount()), (int) pays, mate, Map.of(t.in(), t.inCount()), (int) gets))
		{
			return false;
		}
		if (!lacks.containsKey(t.in()))
		{
			AiClanWork.brings(bot, t.in());
		}
		if (!hisLacks.containsKey(t.out()))
		{
			AiClanWork.brings(other, t.out());
		}
		AiSocial.whisper(p, mate, "мне " + in + " нужнее, а тебе - " + out + ". меняемся" + (gets > 0 ? ", с тебя " + gets + " сверху" : pays > 0 ? ", " + pays + " доплачу" : ""));
		AiSocial.whisper(mate, p, "по рукам");
		bot.event("group", "обмен с " + mate.getName() + ": мой " + out + " на " + in + (gets > 0 ? " и " + gets + " адены" : pays > 0 ? " с доплатой " + pays : ""));
		other.event("group", "обмен с " + p.getName() + ": мой " + in + " на " + out);
		bot.getPersona().adjust(mate.getName(), 2, 2, null);
		other.getPersona().adjust(p.getName(), 2, 2, null);
		log(bot, "SWAP " + out + " (#" + t.out() + ") -> " + mate.getName() + " for " + in + " (#" + t.in() + "), top-up " + t.topUp());
		return true;
	}

	static String words(int item, int count)
	{
		return AiBazaar.name(item) + (count > 1 ? " x" + count : "");
	}

	// ---------------------------------------------------------------- a live player

	/** The live players of the bot's party and clan. */
	private static List<Player> humans(Player p)
	{
		final Set<Player> out = new LinkedHashSet<>();
		if (p.isInParty())
		{
			out.addAll(p.getParty().getMembers());
		}
		if (p.getClan() != null)
		{
			out.addAll(p.getClan().getOnlineMembers(p.getObjectId()));
		}
		out.removeIf(h -> (h == p) || AiBotManager.getInstance().isBot(h) || h.isDead() || h.isInCombat() || h.isInOlympiadMode());
		return new ArrayList<>(out);
	}

	/** A spare recipe a live player has a use for: he wants it on the Market, or its product is better than what he wears. */
	private static void human(AiBot bot, Player p, long now)
	{
		final List<Player> humans = humans(p);
		humans.removeIf(h -> !mayTell(TOLD.get(h.getObjectId()), null, now) || (bot.getPersona().affinity(h.getName()) <= AiFarmShare.FOE));
		if (humans.isEmpty())
		{
			return;
		}
		final Map<Integer, Integer> spare = new LinkedHashMap<>(AiMarket.surplusOf(bot)); // The warehouse too: the Market takes from both.
		spare.keySet().removeIf(id -> !single(id) || (value(id) <= 0) || AiClanWork.holds(bot.getName(), id));
		if (spare.isEmpty())
		{
			return;
		}
		for (Player h : humans)
		{
			final Map<Integer, Integer> asks = AiBazaar.wantsOf(h.getObjectId());
			final AiBrain.Profile prof = AiSocial.profile(h);
			final long[] worn = prof == null ? null : AiSocial.lastingScores(h, prof, null);
			int best = 0;
			long bestValue = 0;
			for (int id : spare.keySet())
			{
				final long v = value(id) * (asks.containsKey(id) ? 1000 : 1);
				if ((v > bestValue) && (AiFarmPack.sameClan(p, h) || !AiClanWork.needs(p, id)) && mayTell(null, TOLD_ITEM.get(itemKey(h, id)), now) && (asks.containsKey(id) || fits(h, prof, worn, id)))
				{
					best = id;
					bestValue = v;
				}
			}
			if ((best > 0) && offer(bot, p, h, best, now))
			{
				return;
			}
		}
	}

	private static boolean fits(Player h, AiBrain.Profile prof, long[] worn, int recipe)
	{
		final AiData.Good g = AiData.getGood(recipe);
		return (g != null) && g.products().stream().anyMatch(id -> AiBazaarBot.gearGain(h, prof, worn, AiBrain.gradeForLevel(h.getLevel()), AiCraft.nearNext(h.getLevel()), AiData.getGear(id)) > 0);
	}

	private static long itemKey(Player h, int item)
	{
		return ((long) h.getObjectId() << 32) | item;
	}

	private static boolean offer(AiBot bot, Player p, Player h, int item, long now)
	{
		final boolean clan = AiFarmPack.sameClan(p, h);
		long price = 0;
		AiBazaar.Lot lot = null;
		int line = 0;
		for (AiBazaar.Lot l : AiBazaar.lotsOf(p.getObjectId()))
		{
			for (int i = 0; i < l.lines.size(); i++)
			{
				if ((l.kind == AiBazaar.Kind.SELL) && l.perUnit && (l.lines.get(i).itemId == item) && l.visibleTo(h.getName()))
				{
					lot = l; // On the Market already: this very lot is named.
					line = i;
					price = l.lines.get(i).unitAdena;
				}
			}
		}
		int lotId = lot == null ? 0 : lot.id;
		if (lot == null)
		{
			price = price(value(item), clan, bot.getPersona().affinity(h.getName()));
			final AiBazaar.Result r = AiBazaar.post(p, AiBazaar.Kind.SELL, false, List.of(new AiBazaar.Line(item, 1, 0, 0, 0)), price, List.of(), h.getName());
			if (!r.ok())
			{
				log(bot, "SWAP no lot of " + AiBazaar.name(item) + " for " + h.getName() + ": " + r.text());
				return false;
			}
			lotId = r.lotId();
		}
		synchronized (TOLD)
		{
			if (!mayTell(TOLD.get(h.getObjectId()), null, now))
			{
				return false; // Another bot was faster; the lot waits its 15 minutes in silence.
			}
			TOLD.put(h.getObjectId(), now);
		}
		TOLD_ITEM.values().removeIf(at -> (now - at) >= SAME_MS);
		TOLD_ITEM.put(itemKey(h, item), now);
		TAKES_FOR.values().removeIf(x -> x.until() < now);
		final List<AiBazaar.Want> wants = takes(bot, p, price);
		if (!wants.isEmpty())
		{
			TAKES_FOR.put(lotId, new Takes(h.getObjectId(), line, item, wants, now + (15 * 60_000L)));
		}
		final StringBuilder names = new StringBuilder();
		wants.forEach(w -> names.append(names.isEmpty() ? "" : ", ").append(words(w.itemId(), w.count())));
		AiSocial.whisper(p, h, "у меня лежит " + AiBazaar.name(item) + ", мне не нужен, а тебе как раз. " + (clan ? "своим дешевле: " : "отдам за ") + AiBazaar.fmt(price) + " адены, рынок (Alt+B), лот #" + lotId + (names.isEmpty() ? "" : ". или меняю на: " + names));
		bot.event("market", "предложил" + bot.getPersona().g("", "а") + " игроку " + h.getName() + " " + AiBazaar.name(item) + " за " + price + " (лот #" + lotId + ")" + (names.isEmpty() ? "" : " или обмен на " + names));
		log(bot, "SWAP offer to the player " + h.getName() + ": " + AiBazaar.name(item) + " (#" + item + ") for " + price + ", lot #" + lotId + ", or " + names);
		return true;
	}

	/** What the bot takes instead of {@code price}: things its goal lacks, enough pieces to be worth it, the dearest first. */
	private static List<AiBazaar.Want> takes(AiBot bot, Player p, long price)
	{
		final List<AiBazaar.Want> out = new ArrayList<>();
		lacks(bot, p).entrySet().stream().filter(e -> AiBazaarBot.value(e.getKey()) > 0).sorted((a, b) -> Long.compare(AiBazaarBot.value(b.getKey()), AiBazaarBot.value(a.getKey()))).forEach(e ->
		{
			final long unit = AiBazaarBot.value(e.getKey());
			final int n = single(e.getKey()) ? 1 : (int) Math.min(Math.min(PIECES, e.getValue()), ((price + unit) - 1) / unit); // Whole pieces, not under the price.
			if ((out.size() < TAKES) && ((AiBazaarBot.value(e.getKey()) * n) >= price))
			{
				out.add(new AiBazaar.Want(e.getKey(), n, 0));
			}
		});
		return out;
	}

	/** AiBazaarBoard: what the bot takes from this player for the lot, {@code null} - adena only. */
	static Takes takes(int lotId, Player h)
	{
		final Takes t = TAKES_FOR.get(lotId);
		return (t != null) && (t.player() == h.getObjectId()) && (t.until() >= System.currentTimeMillis()) ? t : null;
	}

	/** AiBazaarBoard, the button "Swap": the player's offer by the rules of the Market - the bot answers it like any other. */
	static AiBazaar.Result swap(Player h, int lotId, int index)
	{
		final Takes t = takes(lotId, h);
		final AiBazaar.Lot lot = AiBazaar.get(lotId);
		if ((t == null) || (lot == null) || (index < 0) || (index >= t.wants().size()) || (t.line() >= lot.lines.size()) || (lot.lines.get(t.line()).itemId != t.item()))
		{
			return AiBazaar.Result.fail("The bot does not swap for it any more.");
		}
		final int[] qty = new int[lot.lines.size()];
		qty[t.line()] = 1;
		return AiBazaar.offer(h, lotId, qty, List.of(t.wants().get(index)), 0, "");
	}

	static void forget(AiBot bot)
	{
		NEXT.remove(bot.getName());
		NEXT_HUMAN.remove(bot.getName());
	}

	private static void log(AiBot bot, String text)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "TRADE", text);
		}
	}
}
