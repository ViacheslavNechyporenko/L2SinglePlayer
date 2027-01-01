/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1008 (owner quiz 30.12: "obliged, but not much on one member, and they may go together ... the point is that together they farm and spoil
 * the needed fast, and buy the gemstones and crystals there when a craft is possible"): the clan divides the work for its dressing queue.
 * Logic file: no core calls - Player getters; the book is AiClanStock.roll, the adena moves only through AiClanCore.pay.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;

/**
 * The tasks of a clan (ARCHITECTURE 18zzzzl). Nobody hands them out: a member whose turn it is takes a small one from the clan's book itself
 * ({@link #jobs}, asked by AiFarm on the member's own thread), farms it in a plain AiFarm session, brings it to the clan warehouse on its next
 * trip (AiClanStock.parts gives it to the first of the queue) and gets merits for it. Half of the members look at the needs of the mages first,
 * half at those of the fighters; what others already farm is not taken twice.
 */
final class AiClanWork
{
	/** One task at most: a recipe - 1, parts - {@value #PARTS}, materials - {@value #MATERIALS}. */
	static final int PARTS = 10;
	static final int MATERIALS = 60;
	/** Milliseconds a task taken counts as somebody's work (the hunt, the way to the clan warehouse). */
	static final long TASK_MS = 3 * 60 * 60_000L;
	/** Milliseconds the clan's book is kept. */
	static final long BOOK_MS = 5 * 60_000L;
	/** Different items offered to one look (every verdict costs). */
	static final int OFFERS = 12;
	/** The treasury pays for the shop part of a member's craft up to 1 / this of itself. */
	static final int TREASURY_PART = 2;
	/** Merits for a task brought. */
	static final int MERIT = 3;
	/** Points a raid boss gets for one needed item of its drop, and at most (a quest boss has 5). */
	static final double DROP_POINT = 1.0;
	static final double DROP_MAX = 4.0;

	/** What a member's goal lacks, in the order of the dressing queue. */
	record Need(String name, boolean mage, Map<Integer, Integer> lacks)
	{
	}

	private record Book(List<Need> needs, Map<Integer, Integer> stock, double dressed, long at)
	{
	}

	private record Task(int clan, int item, int count, long since)
	{
	}

	private static final Map<Integer, Book> BOOKS = new ConcurrentHashMap<>();
	private static final Map<String, Task> TASKS = new ConcurrentHashMap<>();

	private AiClanWork()
	{
	}

	// ---------------------------------------------------------------- pure rules (harness)

	/** The most one member takes of an item. */
	static int cap(String cls)
	{
		return "recipe".equals(cls) ? 1 : "part".equals(cls) ? PARTS : MATERIALS;
	}

	/**
	 * The tasks open to one member, the most wanted first: the needs of the members of its half (mages / fighters) by the queue, then the
	 * others'; of every item what is left after the clan stock and the work of others, at most {@link #cap}.
	 * @param classOf the class of a trade good; {@code null} - not farmed (crystals and gems too)
	 */
	static Map<Integer, Integer> open(List<Need> queue, String self, boolean magesFirst, Map<Integer, Integer> stock, Map<Integer, Integer> taken, java.util.function.IntFunction<String> classOf)
	{
		final Map<Integer, Integer> covered = new HashMap<>(stock);
		taken.forEach((id, n) -> covered.merge(id, n, Integer::sum));
		final Map<Integer, Integer> first = new LinkedHashMap<>();
		final Map<Integer, Integer> then = new LinkedHashMap<>();
		for (Need need : queue)
		{
			for (Map.Entry<Integer, Integer> e : need.lacks().entrySet())
			{
				final int id = e.getKey();
				final int have = Math.min(e.getValue(), covered.getOrDefault(id, 0));
				covered.merge(id, -have, Integer::sum); // The stock goes by the queue: the first is served first.
				final int left = e.getValue() - have;
				if ((left > 0) && !need.name().equalsIgnoreCase(self))
				{
					(need.mage() == magesFirst ? first : then).merge(id, left, Integer::sum);
				}
			}
		}
		then.forEach((id, n) -> first.merge(id, n, Integer::sum));
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		first.forEach((id, n) ->
		{
			final String cls = classOf.apply(id);
			if ((cls != null) && !cls.equals("crystal") && !cls.equals("gem"))
			{
				out.put(id, Math.min(n, cap(cls)));
			}
		});
		return out;
	}

	/** Points of a boss by the needed items of its drop. */
	static double dropBonus(int needed)
	{
		return Math.min(DROP_MAX, needed * DROP_POINT);
	}

	/** The clan saves for its gear first while fewer than half of its members wear the set of their grade. */
	static boolean poorlyDressed(double share)
	{
		return share < 0.5;
	}

	/** Adena the treasury adds to a craft: the whole shortfall, or nothing - half a gem crafts nothing. */
	static long help(long shortfall, long treasury, long reserved)
	{
		return (shortfall > 0) && (shortfall <= (Math.max(0, treasury - Math.max(0, reserved)) / TREASURY_PART)) ? shortfall : 0;
	}

	// ---------------------------------------------------------------- the book

	private static Book book(Player p)
	{
		final Clan clan = p == null ? null : p.getClan();
		if (clan == null)
		{
			return null;
		}
		final long now = System.currentTimeMillis();
		final Book old = BOOKS.get(clan.getId());
		if ((old != null) && ((now - old.at()) < BOOK_MS))
		{
			return old;
		}
		final AiClanStock.Roll roll = AiClanStock.roll(clan);
		final List<Need> needs = new ArrayList<>();
		int dressed = 0;
		int counted = 0;
		for (AiClanNeeds.Seat seat : roll.queue)
		{
			final Player m = roll.players.get(seat.name());
			if (roll.goals.containsKey(seat.name()))
			{
				needs.add(new Need(seat.name(), m.isMageClass(), roll.goals.get(seat.name())));
			}
			final int grade = AiBrain.gradeForLevel(seat.level());
			final AiBrain.Profile prof = grade > 0 ? roll.profile(seat.name()) : null;
			if (prof != null)
			{
				counted++;
				dressed += AiCraftGrade.setGrade(prof, roll.worn(seat.name())) >= grade ? 1 : 0;
			}
		}
		final Book book = new Book(needs, AiClanStock.stock(clan), counted == 0 ? 1 : (double) dressed / counted, now);
		BOOKS.put(clan.getId(), book);
		return book;
	}

	/** A clanmate's goal lacks the item (the clan of {@code p}; its own goal is asked elsewhere). */
	static boolean needs(Player p, int item)
	{
		final Book book = book(p);
		return (book != null) && book.needs().stream().anyMatch(n -> n.lacks().getOrDefault(item, 0) > 0);
	}

	/** AiClan.chooseGoal: the clan of the leader is poorly dressed. */
	static boolean poorlyDressed(Player leader)
	{
		final Book book = book(leader);
		return (book != null) && poorlyDressed(book.dressed());
	}

	/** AiRaid.candidates: the points of a boss whose drop the squad's clan needs. */
	static double dropBonus(Player p, java.util.Set<Integer> drop)
	{
		final Book book = drop.isEmpty() ? null : book(p);
		if (book == null)
		{
			return 0;
		}
		final java.util.Set<Integer> found = new java.util.HashSet<>();
		for (Need n : book.needs())
		{
			n.lacks().forEach((id, count) ->
			{
				if ((count > 0) && drop.contains(id))
				{
					found.add(id);
				}
			});
		}
		return dropBonus(found.size());
	}

	// ---------------------------------------------------------------- the tasks

	/** AiFarm.look: the clan's tasks for this bot (item -> count), then the work of a dwarf (AiDwarfWork). */
	static Map<Integer, Integer> jobs(AiBot bot)
	{
		final Player p = bot.getPlayer();
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		if ((p == null) || AiClanStock.lab(bot.getName()))
		{
			return out;
		}
		final Book book = AiClanCore.may(p, AiClanCore.ClanPart.SHARE) ? book(p) : null;
		if (book != null)
		{
			final long now = System.currentTimeMillis();
			TASKS.values().removeIf(t -> (now - t.since()) > TASK_MS);
			final Map<Integer, Integer> taken = new HashMap<>();
			TASKS.forEach((name, t) ->
			{
				if ((t.clan() == p.getClanId()) && !name.equals(key(bot.getName())))
				{
					taken.merge(t.item(), t.count(), Integer::sum);
				}
			});
			for (Map.Entry<Integer, Integer> e : open(book.needs(), bot.getName(), (key(bot.getName()).hashCode() & 1) == 0, book.stock(), taken, AiClanWork::classOf).entrySet())
			{
				if (out.size() >= OFFERS)
				{
					break;
				}
				out.put(e.getKey(), e.getValue());
			}
		}
		AiDwarfWork.jobs(bot, p).forEach(out::putIfAbsent);
		return out;
	}

	private static String classOf(int item)
	{
		final AiData.Good g = AiData.getGood(item);
		return g == null ? null : g.cls();
	}

	/** AiFarm: the session for a job starts - a clan's task is this bot's now. */
	static void started(AiBot bot, int item, int count)
	{
		final Player p = bot.getPlayer();
		if ((p != null) && needs(p, item))
		{
			TASKS.put(key(bot.getName()), new Task(p.getClanId(), item, count, System.currentTimeMillis()));
			bot.event("clan", "взял" + bot.getPersona().g("", "а") + " задание клана: добыть " + AiMarket.describe(Map.of(item, count)));
		}
	}

	/** AiBazaarBot.list: the item was farmed for the clan - it goes to the clan warehouse, not to the Market. */
	static boolean holds(String bot, int item)
	{
		final Task t = TASKS.get(key(bot));
		return (t != null) && (t.item() == item) && ((System.currentTimeMillis() - t.since()) <= TASK_MS);
	}

	/** The bot carries no task of its clan now. */
	static boolean idle(String bot)
	{
		final Task t = TASKS.get(key(bot));
		return (t == null) || ((System.currentTimeMillis() - t.since()) > TASK_MS);
	}

	/** AiSwap (ADR-1010): the bot has taken a recipe in an exchange that a clanmate lacks - it brings it like a task done. */
	static void brings(AiBot bot, int item)
	{
		final Player p = bot.getPlayer();
		if ((p != null) && needs(p, item))
		{
			TASKS.put(key(bot.getName()), new Task(p.getClanId(), item, 1, System.currentTimeMillis()));
			bot.event("clan", "выменял" + bot.getPersona().g("", "а") + " для клана " + AiMarket.describe(Map.of(item, 1)) + " - отнесу на склад");
		}
	}

	/** AiClanStock.parts: the visit is over - the merits of a task brought; the task is closed. */
	static void delivered(AiBot bot, AiClan.State s, Map<Integer, Integer> gave)
	{
		final Task t = TASKS.get(key(bot.getName()));
		if ((t != null) && gave.containsKey(t.item()))
		{
			TASKS.remove(key(bot.getName()), t);
			BOOKS.remove(t.clan());
			AiClan.merit(s, bot.getName(), MERIT, "выполнил задание клана: " + AiMarket.describe(Map.of(t.item(), gave.get(t.item()))));
		}
	}

	/**
	 * AiClanStock.visit: everything of the member's craft is there but the shop part (gems, crystals) and the adena for it - the treasury adds
	 * the shortfall, and the craft goes on this or the next trip.
	 */
	static void payCraft(AiBot bot, Player me, AiClan.State s, Clan clan, List<String> done)
	{
		final AiBrain.Wish wish = bot.getGoals().getWish();
		if ((wish.recipe() <= 0) || !AiClanCore.may(me, AiClanCore.ClanPart.SHARE))
		{
			return;
		}
		final AiClan.Errand errand = s.errand;
		final long treasury = AiClanCore.treasury(clan);
		final long help = help(AiCraftChain.shortfall(AiSocial.snapshot(me, 0, wish.items()), wish), treasury, (errand == null) || errand.withdrawn ? 0 : errand.withdraw);
		final int paid = help > 0 ? AiClanCore.pay(clan, me, (int) Math.min(Integer.MAX_VALUE, help)) : 0;
		if (paid <= 0)
		{
			return;
		}
		s.dirty = true;
		s.log("казна доплатила " + bot.getName() + " " + AiClan.fmt(paid) + " на гемы и кристаллы для крафта: " + String.join(", ", wish.targets()));
		done.add("казна клана доплатила " + AiClan.fmt(paid) + " на гемы и кристаллы для твоего крафта");
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "CLAN", "WORK treasury pays " + paid + " for the craft of " + wish.targets() + " (left " + AiClanCore.treasury(clan) + ")");
		}
	}

	private static String key(String name)
	{
		return name.toLowerCase();
	}
}
