/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0085 (owner quiz 19.12, package P6 of docs\craft_spec_2026-12-19.md): the meter of the economy - one ECONOMY line in debug.log every
 * 10 minutes: how the bots of every grade are dressed (requirement T5), the goals and pieces "to grow into" (ADR-0084), the items most
 * bots lack against what is on sale, and the gear made since the server start by its way (craft, GM shop, merchant, Luxury Shop, Market).
 * A hint for the owner and the run analysis: it changes no behaviour of a bot.
 * Logic file (CLAUDE.md 2.3): no Mobius core API - getters of Player, the counts of AiSocial, the rules of AiBrain / AiCraftGrade,
 * AiMarket.offered.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

import org.l2jmobius.gameserver.entity.actor.Player;

final class AiEconomy
{
	/** AiLife ticks (15 s each) between two ECONOMY lines: 10 minutes. */
	static final int EVERY_TICKS = 40;
	/** The grades of AiData.GRADES: No grade 0, D 1, C 2, B 3, A 4, S 5. */
	static final int GRADES = 6;
	/** Requirement T5: the level a bot is expected to be dressed in its grade by - D 25, C 45, B 56 (0 - no such mark). */
	static final int[] DRESSED_FROM =
	{
		0,
		25,
		45,
		56,
		0,
		0
	};
	/** The items of the "need" part of the line. */
	static final int TOP_NEEDS = 5;
	/** The last level counted (the bands are found by AiBrain.gradeForLevel up to it). */
	private static final int MAX_LEVEL = 85;
	private static final int ADENA = 57;
	private static final String[] GRADE_WORDS =
	{
		"NG",
		"D",
		"C",
		"B",
		"A",
		"S"
	};

	/** The way a piece of gear came to a bot. */
	enum Way
	{
		CRAFT("craft"),
		GM_SHOP("gm shop"),
		MERCHANT("merchant"),
		LUXURY("luxury"),
		MARKET("market");

		final String word;

		Way(String word)
		{
			this.word = word;
		}
	}

	/**
	 * One bot of the count.
	 * @param level its level
	 * @param weapon the grade of the weapon worn (AiCraftGrade.weaponGrade)
	 * @param armor the grade of its armor set (AiCraftGrade.armorGrade - the slots of the table's set)
	 * @param goal the grade of the item of its craft goal, 0 - no goal
	 * @param held the armor / weapon pieces of the next grade for its class in the bag and the warehouse
	 */
	record Row(int level, int weapon, int armor, int goal, int held)
	{
	}

	/**
	 * An item the bots lack.
	 * @param item the item id
	 * @param name its name
	 * @param bots the bots whose goal lacks it
	 * @param pieces how many they lack together
	 * @param onSale how many the bots hold to sell (AiMarket.offered)
	 */
	record Need(int item, String name, int bots, long pieces, int onSale)
	{
	}

	/** way * GRADES + grade -> the pieces since the server start. */
	private static final AtomicLongArray MADE = new AtomicLongArray(Way.values().length * GRADES);

	private AiEconomy()
	{
	}

	/**
	 * Pieces of gear came to a bot this way (counted since the server start). Not gear (a resource, a recipe, shots), a count below one and
	 * a bot of a laboratory are not counted.
	 */
	static void made(Way way, int itemId, int count, String bot)
	{
		final AiData.Gear g = AiData.getGear(itemId);
		if ((g == null) || (way == null) || (count <= 0) || AiCraftLab.isLab(bot))
		{
			return;
		}
		MADE.addAndGet((way.ordinal() * GRADES) + Math.max(0, Math.min(GRADES - 1, g.grade())), count);
	}

	/** The counters of {@link #made} now: way * GRADES + grade. */
	static long[] madeNow()
	{
		final long[] out = new long[MADE.length()];
		for (int i = 0; i < out.length; i++)
		{
			out[i] = MADE.get(i);
		}
		return out;
	}

	/** The harness: the counters back to zero. */
	static void reset()
	{
		for (int i = 0; i < MADE.length(); i++)
		{
			MADE.set(i, 0);
		}
	}

	// ---------------------------------------------------------------- the line (pure)

	/** The levels a grade is the grade of: {first, last}; {0, -1} - none. */
	static int[] band(int grade)
	{
		int first = 0;
		int last = -1;
		for (int level = 1; level <= MAX_LEVEL; level++)
		{
			if (AiBrain.gradeForLevel(level) == grade)
			{
				first = first == 0 ? level : first;
				last = level;
			}
		}
		return new int[]
		{
			first,
			last
		};
	}

	/** The levels a grade is planned ahead of the level at (AiCraftGrade.planGrade): {first, last}; {0, -1} - none. */
	static int[] aheadBand(int grade)
	{
		int first = 0;
		int last = -1;
		for (int level = 1; level <= MAX_LEVEL; level++)
		{
			if ((AiCraftGrade.planGrade(level) == grade) && (AiBrain.gradeForLevel(level) < grade))
			{
				first = first == 0 ? level : first;
				last = level;
			}
		}
		return new int[]
		{
			first,
			last
		};
	}

	private static String percent(int part, int all)
	{
		return all <= 0 ? "-" : Math.round((100.0 * part) / all) + "%";
	}

	/** "180 bots, weapon 41%, set 23%" of the rows of these levels for a grade; "0 bots" - none. */
	static String dressed(List<Row> rows, int grade, int from, int to)
	{
		int all = 0;
		int weapon = 0;
		int set = 0;
		for (Row r : rows)
		{
			if ((r.level() >= from) && (r.level() <= to))
			{
				all++;
				weapon += r.weapon() >= grade ? 1 : 0;
				set += r.armor() >= grade ? 1 : 0;
			}
		}
		return all == 0 ? "0 bots" : all + " bots, weapon " + percent(weapon, all) + ", set " + percent(set, all);
	}

	/** The items most bots lack, the first {@code top}: by the bots, then by the pieces, then by the id. */
	static List<Need> needs(Map<Integer, long[]> demand, IntFunction<String> name, IntUnaryOperator onSale, int top)
	{
		final List<Map.Entry<Integer, long[]>> all = new ArrayList<>(demand.entrySet());
		all.sort(Comparator.<Map.Entry<Integer, long[]>> comparingLong(e -> -e.getValue()[0]).thenComparingLong(e -> -e.getValue()[1]).thenComparingInt(Map.Entry::getKey));
		final List<Need> out = new ArrayList<>();
		for (int i = 0; (i < all.size()) && (i < top); i++)
		{
			final int id = all.get(i).getKey();
			out.add(new Need(id, name.apply(id), (int) all.get(i).getValue()[0], all.get(i).getValue()[1], onSale.applyAsInt(id)));
		}
		return out;
	}

	/** The whole line without the word ECONOMY: the dress by the grades, the goals ahead, the needs, the gear made. */
	static String line(List<Row> rows, List<Need> needs, long[] made)
	{
		final StringBuilder out = new StringBuilder("bots ").append(rows.size()).append(" | dress");
		for (int grade = 1; grade < GRADES; grade++)
		{
			final int[] band = band(grade);
			if (band[1] < band[0])
			{
				continue;
			}
			out.append(grade == 1 ? " " : "; ").append(GRADE_WORDS[grade]).append(' ').append(band[0]).append('-').append(band[1]).append(": ").append(dressed(rows, grade, band[0], band[1]));
			if ((DRESSED_FROM[grade] > band[0]) && (DRESSED_FROM[grade] <= band[1]))
			{
				out.append(" (").append(DRESSED_FROM[grade]).append("+: ").append(dressed(rows, grade, DRESSED_FROM[grade], band[1])).append(')');
			}
		}
		out.append(" | ahead");
		boolean first = true;
		for (int grade = 1; grade < GRADES; grade++)
		{
			final int[] band = aheadBand(grade);
			if (band[1] < band[0])
			{
				continue;
			}
			int all = 0;
			int goal = 0;
			int hold = 0;
			for (Row r : rows)
			{
				if ((r.level() >= band[0]) && (r.level() <= band[1]))
				{
					all++;
					goal += r.goal() >= grade ? 1 : 0;
					hold += r.held() > 0 ? 1 : 0;
				}
			}
			out.append(first ? " " : "; ").append(GRADE_WORDS[grade]).append(' ').append(band[0]).append('-').append(band[1]).append(": ").append(all).append(" bots, goal ").append(goal).append(", hold ").append(hold);
			first = false;
		}
		out.append(" | need");
		if (needs.isEmpty())
		{
			out.append(" -");
		}
		for (int i = 0; i < needs.size(); i++)
		{
			final Need n = needs.get(i);
			out.append(i == 0 ? " " : "; ").append(n.name()).append(": ").append(n.bots()).append(" bots, ").append(n.pieces()).append(" pcs, ").append(n.onSale()).append(" on sale");
		}
		out.append(" | made since start");
		for (Way way : Way.values())
		{
			out.append(way.ordinal() == 0 ? " " : "; ").append(way.word);
			boolean any = false;
			for (int grade = 0; grade < GRADES; grade++)
			{
				final long n = (made != null) && (made.length > ((way.ordinal() * GRADES) + grade)) ? made[(way.ordinal() * GRADES) + grade] : 0;
				if (n > 0)
				{
					out.append(any ? ", " : " ").append(GRADE_WORDS[grade]).append(' ').append(n);
					any = true;
				}
			}
			if (!any)
			{
				out.append(" -");
			}
		}
		return out.toString();
	}

	// ---------------------------------------------------------------- the bots

	/**
	 * What the grade rules read, from the live character: the level, the class profile, the bag and the warehouse, the worn scores. Not the
	 * planner's snapshot (AiSocial.snapshot sorts the bag and counts the road reserve - too much for every bot at once): the money, the
	 * supplies and the trip fields are empty.
	 */
	static AiBrain.Snapshot light(Player player)
	{
		final AiBrain.Profile profile = AiSocial.profile(player);
		return new AiBrain.Snapshot(player.getLevel(), profile, 0, AiSocial.bagCounts(player), AiSocial.warehouseCounts(player), AiSocial.lastingScores(player, profile, null), AiSocial.weaponGrade(player), false, 0, 0, 0, false, 0, 0, 0, 0, Map.of(), false, List.of(), false, Map.of());
	}

	/** The row of a bot: its grades by the rules of the craft goals (AiCraftGrade) and the grade of its craft goal. */
	static Row row(AiBrain.Snapshot s, AiBrain.Wish wish)
	{
		final AiData.Gear goal = (wish == null) || (wish.item() <= 0) ? null : AiData.getGear(wish.item());
		return new Row(s.level(), AiCraftGrade.weaponGrade(s), AiCraftGrade.armorGrade(s), goal == null ? 0 : goal.grade(), heldAhead(s));
	}

	/** The armor / weapon pieces of the grade after the level's one the bot's class wears, in the bag and the warehouse. */
	static int heldAhead(AiBrain.Snapshot s)
	{
		if (s.profile() == null)
		{
			return 0;
		}
		final int next = AiBrain.gradeForLevel(s.level()) + 1;
		int held = 0;
		for (Map<Integer, Integer> counts : List.of(s.bag(), s.wh()))
		{
			for (Map.Entry<Integer, Integer> e : counts.entrySet())
			{
				final AiData.Gear g = AiData.getGear(e.getKey());
				if ((g != null) && (e.getValue() > 0) && (g.grade() == next) && !AiBrain.isJewel(g.slot()) && (AiBrain.score(g, s.profile(), 99) > 0))
				{
					held += e.getValue();
				}
			}
		}
		return held;
	}

	/**
	 * What a goal still lacks goes into the demand: item -> {the bots that lack it, the pieces they lack together}. Adena is no item of the
	 * need.
	 */
	static void demand(Map<Integer, long[]> demand, AiBrain.Wish wish)
	{
		if (wish == null)
		{
			return;
		}
		for (Map.Entry<Integer, Integer> e : wish.missing().entrySet())
		{
			if ((e.getKey() != ADENA) && (e.getValue() > 0))
			{
				final long[] d = demand.computeIfAbsent(e.getKey(), k -> new long[2]);
				d[0]++;
				d[1] += e.getValue();
			}
		}
	}

	/**
	 * The ECONOMY line of the spawned bots (AiLife.tick, every {@link #EVERY_TICKS} ticks). A bot whose state cannot be read now (it leaves
	 * the world this moment) is skipped and counted at the end of the line; the bots of the laboratories are not counted.
	 */
	static void log(List<AiBot> bots)
	{
		final List<Row> rows = new ArrayList<>();
		final Map<Integer, long[]> demand = new HashMap<>();
		int skipped = 0;
		for (AiBot bot : bots)
		{
			final Player player = bot.getPlayer();
			if ((player == null) || AiCraftLab.isLab(bot.getName()))
			{
				continue;
			}
			try
			{
				final AiBrain.Wish wish = bot.getGoals().getWish();
				rows.add(row(light(player), wish));
				demand(demand, wish);
			}
			catch (RuntimeException e)
			{
				skipped++;
			}
		}
		AiDebugLog.log("-", "SYS", "ECONOMY " + line(rows, needs(demand, AiEconomy::nameOf, AiMarket::offered, TOP_NEEDS), madeNow()) + (skipped > 0 ? " | skipped " + skipped : ""));
	}

	/** The name for the "need" part: gear, a trade good (the run of 19.12 printed materials as "item 1870") or a supply. */
	private static String nameOf(int itemId)
	{
		final AiData.Gear gear = AiData.getGear(itemId);
		final AiData.Good good = gear == null ? AiData.getGood(itemId) : null;
		return gear != null ? gear.name() : good != null ? good.name() : AiBrain.itemName(itemId);
	}
}
