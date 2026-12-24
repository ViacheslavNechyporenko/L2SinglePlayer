/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0088 (package P2 of docs\craft_spec_2026-12-19.md, owner quizzes 19.12 and 20.12): the clan's book of needs and the dressing
 * queue - the rules. No core calls: class ids, numbers and maps.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * The clan dresses its own (owner 19.12: "the guild makes, the clans dress, the Market takes the rest").
 * <ul>
 * <li><b>The queue</b> (T1; owner quiz 20.12, round 6: "by the level"; ADR-0091, owner quiz 21.12: "the classes a raid needs first, the
 * battle mages too - the weapon and the set of the grade"): the front of a raid first - the tanks and the Destroyer line, then the damage
 * dealers with the battle mages, then the healers and the buffers (a raid asks no weapon of the grade of them - AiRaidGather.memberFits); inside one role - the higher level first (the merits do not move a
 * member), the name breaks a tie.</li>
 * <li><b>The book of needs</b> (T8): what every member lacks - for the craft goal of now ({@code Wish.missing}) and for the other pieces
 * of its plan (the set, the weapon, the jewels: AiCraft.Bill.planLacks); the clan's book is the sum over the members.</li>
 * <li><b>The common stock</b> (T9): a member gives the clan warehouse what lies over its own plan and the book asks for, and - for the
 * goals of now of those before it in the queue - everything its own goal of now does not take (never more than is asked); the stock
 * goes out by the queue - first to the goals of now, then to the plans. The one who gets the pieces crafts the item itself (owner
 * quiz 20.12: "the receiver itself" until the dwarves' guild).</li>
 * <li><b>Down the line</b> (T11): a ready piece of the clan warehouse goes to the first of the queue it is an upgrade for.</li>
 * </ul>
 * Pure rules, harness tools\clan_needs_test. The warehouse visits are AiClanStock.
 */
final class AiClanNeeds
{
	/** The front of a raid: the knights (AiGroup.isTank) and the Destroyer line. */
	static final int RANK_FRONT = 0;
	/** The damage dealers and the battle mages - everybody who is neither the front nor the support (ADR-0091: before the support). */
	static final int RANK_DAMAGE = 1;
	/** The healers and the buffers (AiGroup.isSupport). */
	static final int RANK_SUPPORT = 2;
	/** Orc Raider, Destroyer, Titan (PlayerClass ORC_RAIDER 45, DESTROYER 46, TITAN 113) - "the destroyers" of the owner's words. */
	static final Set<Integer> DESTROYERS = Set.of(45, 46, 113);
	/** Adena is no item of a need: the clan's money is the treasury. */
	static final int ADENA = 57;
	/** A piece is an upgrade when it beats the worn one by more than 1 / this (as the clan warehouse always asked: 5 %). */
	static final int UPGRADE_PART = 20;

	/** A member in the queue. */
	record Seat(String name, int rank, int level)
	{
	}

	/** A ready piece as one member sees it: the slot name of the KB and its score for this member (0 - it cannot wear it). */
	record View(int piece, String slot, long score)
	{
	}

	/** The front first, then the damage, then the support; the higher level first; the name breaks a tie. */
	static final Comparator<Seat> ORDER = Comparator.comparingInt(Seat::rank).thenComparing(Comparator.comparingInt(Seat::level).reversed()).thenComparing(Seat::name);

	private AiClanNeeds()
	{
	}

	static int rank(boolean front, boolean support)
	{
		return front ? RANK_FRONT : support ? RANK_SUPPORT : RANK_DAMAGE;
	}

	/** The rank of a character (a bot or a live player) by its class. */
	static int rankOf(Player p)
	{
		return rank(AiGroup.isTank(p) || DESTROYERS.contains(p.getPlayerClass().getId()), AiGroup.isSupport(p));
	}

	static List<Seat> queue(Collection<Seat> seats)
	{
		final List<Seat> out = new ArrayList<>(seats);
		out.sort(ORDER);
		return out;
	}

	/** A need without adena and without empty rows (the clan's money is the treasury, not the book). */
	static Map<Integer, Integer> items(Map<Integer, Integer> need)
	{
		final Map<Integer, Integer> out = new HashMap<>();
		for (Map.Entry<Integer, Integer> e : need.entrySet())
		{
			if ((e.getKey() != ADENA) && (e.getValue() > 0))
			{
				out.put(e.getKey(), e.getValue());
			}
		}
		return out;
	}

	/** A need less what the member took from the clan stock since its wish was counted (never below 0). */
	static Map<Integer, Integer> less(Map<Integer, Integer> need, Map<Integer, Integer> got)
	{
		if (got.isEmpty())
		{
			return need;
		}
		final Map<Integer, Integer> out = new HashMap<>();
		need.forEach((id, n) ->
		{
			final int left = n - got.getOrDefault(id, 0);
			if (left > 0)
			{
				out.put(id, left);
			}
		});
		return out;
	}

	/** What a member took over a need: item -> the count taken above it (only positive). */
	static Map<Integer, Integer> over(Map<Integer, Integer> need, Map<Integer, Integer> got)
	{
		if (got.isEmpty())
		{
			return got;
		}
		final Map<Integer, Integer> out = new HashMap<>();
		got.forEach((id, n) ->
		{
			final int more = n - need.getOrDefault(id, 0);
			if (more > 0)
			{
				out.put(id, more);
			}
		});
		return out;
	}

	/**
	 * What a member holds outside its goal of now: of every held item - what is over "the goal takes from the stocks + the goal still
	 * lacks" (the goal's whole need of it) and over what it keeps for the Luxury Shop; nothing of its hoard for the next grade; one
	 * recipe of the goal is always its own.
	 * @param held the bag (not worn) + the own warehouse, the items of the common stock only
	 * @param goalUsed AiCraft.Bill.goalUsed
	 * @param missing AiBrain.Wish.missing
	 * @param hoard kept whole (AiBrain.Wish.stock: the S recipes and parts from Lv 70)
	 * @param kept item -> count kept besides the goal (the crystals of the next Luxury piece)
	 * @param recipeItem the recipe item of the goal (0 - none)
	 */
	static Map<Integer, Integer> free(Map<Integer, Integer> held, Map<Integer, Integer> goalUsed, Map<Integer, Integer> missing, Set<Integer> hoard, Map<Integer, Integer> kept, int recipeItem)
	{
		final Map<Integer, Integer> out = new HashMap<>();
		for (Map.Entry<Integer, Integer> e : held.entrySet())
		{
			final int id = e.getKey();
			if (hoard.contains(id))
			{
				continue;
			}
			long own = (long) goalUsed.getOrDefault(id, 0) + missing.getOrDefault(id, 0) + kept.getOrDefault(id, 0);
			if (id == recipeItem)
			{
				own = Math.max(own, 1);
			}
			final long n = e.getValue() - own;
			if (n > 0)
			{
				out.put(id, (int) n);
			}
		}
		return out;
	}

	/** The first of the queue did not come for its piece for {@code limit} ms - the next one may take it. */
	static boolean passed(long since, long now, long limit)
	{
		return (now - since) > limit;
	}

	/** The clan's book as one giver sees it: item -> the pieces the goals and the plans of all the members but {@code skip} lack. */
	static Map<Integer, Integer> book(Map<String, Map<Integer, Integer>> goals, Map<String, Map<Integer, Integer>> plans, String skip)
	{
		final Map<Integer, Integer> out = new HashMap<>();
		for (Map<String, Map<Integer, Integer>> tier : List.of(goals, plans))
		{
			for (Map.Entry<String, Map<Integer, Integer>> m : tier.entrySet())
			{
				if (!m.getKey().equalsIgnoreCase(skip))
				{
					m.getValue().forEach((id, n) -> out.merge(id, n, AiClanNeeds::sum));
				}
			}
		}
		return out;
	}

	/** What the goals of now of the members that stand before {@code name} in the queue lack (item -> count). */
	static Map<Integer, Integer> above(List<Seat> queue, Map<String, Map<Integer, Integer>> goals, String name)
	{
		final Map<Integer, Integer> out = new HashMap<>();
		for (Seat seat : queue)
		{
			if (seat.name().equalsIgnoreCase(name))
			{
				break;
			}
			final Map<Integer, Integer> lack = goals.get(seat.name());
			if (lack != null)
			{
				lack.forEach((id, n) -> out.merge(id, n, AiClanNeeds::sum));
			}
		}
		return out;
	}

	private static int sum(int a, int b)
	{
		return (int) Math.min(Integer.MAX_VALUE, (long) a + b);
	}

	/**
	 * What a member gives to the clan stock (owner 19.12: "together"; the queue T1):
	 * <ul>
	 * <li>of its {@code spare} (what lies over its own plan) - what the book asks for (anybody's goal or plan);</li>
	 * <li>of its {@code help} (everything its goal of now does not take, the stock of its own plan too) - what the goals of now of the
	 * members before it in the queue lack: the front is dressed first.</li>
	 * </ul>
	 * Never more than is asked, less what the stock holds already.
	 * @param help item -> count; the spare is a part of it
	 */
	static Map<Integer, Integer> toGive(Map<Integer, Integer> spare, Map<Integer, Integer> help, Map<Integer, Integer> book, Map<Integer, Integer> above, Map<Integer, Integer> stock)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		final Map<Integer, Integer> all = new LinkedHashMap<>(help);
		spare.forEach((id, n) -> all.merge(id, n, Math::max));
		for (Map.Entry<Integer, Integer> e : all.entrySet())
		{
			final int id = e.getKey();
			final int held = stock.getOrDefault(id, 0);
			final int forBook = Math.min(spare.getOrDefault(id, 0), book.getOrDefault(id, 0) - held);
			final int forFront = Math.min(e.getValue(), above.getOrDefault(id, 0) - held);
			final int n = Math.max(forBook, forFront);
			if (n > 0)
			{
				out.put(id, n);
			}
		}
		return out;
	}

	/**
	 * The stock by the queue: every member, the first of the queue first, gets of what is left what it lacks.
	 * @param stock item -> count; what is given out is taken off it
	 * @return member -> item -> count (members that get nothing are not in it)
	 */
	static Map<String, Map<Integer, Integer>> allot(List<Seat> queue, Map<String, Map<Integer, Integer>> lacks, Map<Integer, Integer> stock)
	{
		final Map<String, Map<Integer, Integer>> out = new LinkedHashMap<>();
		for (Seat seat : queue)
		{
			final Map<Integer, Integer> lack = lacks.get(seat.name());
			if (lack == null)
			{
				continue;
			}
			for (Map.Entry<Integer, Integer> e : lack.entrySet())
			{
				final int n = Math.min(e.getValue(), stock.getOrDefault(e.getKey(), 0));
				if (n > 0)
				{
					out.computeIfAbsent(seat.name(), k -> new LinkedHashMap<>()).merge(e.getKey(), n, Integer::sum);
					stock.merge(e.getKey(), -n, Integer::sum);
				}
			}
		}
		return out;
	}

	/**
	 * Two tiers: the goals of now by the queue, then - of what is left - the other pieces of the plans by the queue.
	 * @param stock item -> count; not changed
	 * @return member -> item -> count of both tiers together
	 */
	static Map<String, Map<Integer, Integer>> allot(List<Seat> queue, Map<String, Map<Integer, Integer>> goals, Map<String, Map<Integer, Integer>> plans, Map<Integer, Integer> stock)
	{
		final Map<Integer, Integer> left = new HashMap<>(stock);
		final Map<String, Map<Integer, Integer>> out = allot(queue, goals, left);
		allot(queue, plans, left).forEach((name, items) -> items.forEach((id, n) -> out.computeIfAbsent(name, k -> new LinkedHashMap<>()).merge(id, n, Integer::sum)));
		return out;
	}

	static boolean upgrade(long score, long worn)
	{
		return (score > 0) && (score > (worn + (worn / UPGRADE_PART)));
	}

	/**
	 * Ready pieces by the queue: every member, the first of the queue first, gets the pieces that are an upgrade for it - its best one
	 * first, one per slot (a piece taken raises the slot, the next one of the same slot must beat it).
	 * @param worn member -> the scores of its slots (AiBrain.SLOTS order); not changed
	 * @param views member -> the pieces as it sees them
	 * @return piece -> the member that gets it (pieces nobody needs are not in it)
	 */
	static Map<Integer, String> assign(List<Seat> queue, Map<String, long[]> worn, Map<String, List<View>> views)
	{
		final Map<Integer, String> out = new LinkedHashMap<>();
		for (Seat seat : queue)
		{
			final long[] mine = worn.get(seat.name());
			final List<View> seen = views.get(seat.name());
			if ((mine == null) || (seen == null))
			{
				continue;
			}
			final long[] slots = mine.clone();
			final List<View> best = new ArrayList<>(seen);
			best.sort(Comparator.comparingLong(View::score).reversed().thenComparingInt(View::piece));
			for (View v : best)
			{
				if (out.containsKey(v.piece()))
				{
					continue;
				}
				final int slot = AiBrain.worstSlot(v.slot(), slots);
				if ((slot >= 0) && upgrade(v.score(), slots[slot]))
				{
					out.put(v.piece(), seat.name());
					slots[slot] = v.score();
				}
			}
		}
		return out;
	}
}
