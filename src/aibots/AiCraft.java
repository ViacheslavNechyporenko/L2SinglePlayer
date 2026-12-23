/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 14.11 (user 14.11: "What did I add the crafters in Giran for? Let them craft the sets their profession needs and the
 * weapons. Add every level and colour of SA to the GM shop - let them buy it and insert it themselves. Resources: let them spoil,
 * run quests (molds at the farm, the stakato quest on high levels), and buy and sell resources among themselves").
 * No core calls here: the plan works on AiBrain.Snapshot and the KB; the hands are AiTrip / AiSocial.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The bot's own craft goal and its blacksmith jobs (ARCHITECTURE 18r):
 * <ol>
 * <li><b>Goal = the set and the weapon of the profession</b> (kb\class_gear.json plan of the role): slot by slot, one grade above what
 * is worn, from B (52+); G1b (owner 14.12) - from D for the bots of 20-51, a D / C piece only when AiGearDeal says craft (the GM shop, a
 * merchant or the Market is dearer or out of reach). The grade of the goal is AiCraftGrade. Gloves and boots of B+ are crafted Sealed
 * and unsealed by a blacksmith into the piece of the bot's armor type (kb\special_abilities.json unseal).</li>
 * <li><b>Which piece first</b>: the one whose missing items all have a source the bot can use now (spoil / drop in a zone of its
 * level, a resource quest of its level, a merchant or the GM shop, the Resource Crafter, another bot's surplus), then the least
 * missing value + fee. The goal sticks until it is made or another piece needs fewer unobtainable items. ADR-0074 (owner quiz 16.12): the
 * weapon before the armor before the jewels, a piece many bots build already later, a recipe that almost never drops is no goal
 * ({@link #better}). Core 06.12c (owner quiz 06.12):
 * the missing items are the leaves of the Resource Crafter chain ({@link AiCraftChain#expand}); the jewels are goals too, of the grade
 * the bot can afford ({@link #jewelTarget}), never an epic.</li>
 * <li><b>Blacksmith</b>: a crafted Sealed piece is unsealed; a C / B weapon gets the special ability of the role (the soul crystal from
 * the GM shop, the gemstones from a merchant, the fee) when the bot can afford it after its gear.</li>
 * <li>Core 26.11b (user quiz 26.11, ARCHITECTURE 18zk): <b>the set first</b> - every slot of the set reaches a grade before any slot goes
 * higher ({@link #craftGrade}: the lowest worn grade + 1, never above the level's grade - B 52, A 61, S 76); <b>one set</b> of the plan per
 * grade ({@link #chosenSet}: the guide's set 1 unless more of set 2 is held); A / S armor is crafted Sealed and unsealed by the
 * Blacksmith of Mammon for Ancient Adena ({@link #sealedOf}); <b>the S stock</b> from {@value #STOCK_LEVEL} ({@link #stock}: the S recipes
 * and parts kept, wished by the quests and bought on the Market); <b>the priority journal</b> of every bot (debug log CRAFT, the lab).</li>
 * </ol>
 */
final class AiCraft
{
	/**
	 * G1b (owner 14.12: "the D and C grade must craft too"): craft goals start at this grade (D) - for a bot of the D / C levels, a piece
	 * AiGearDeal does not buy (the GM shop, a merchant, the Market); a bot of 52+ starts at {@link #GRADE_B} (AiCraftGrade.floorFor).
	 */
	static final int CRAFT_FROM = 1;
	/**
	 * B grade (AiData.GRADES: NONE 0, D 1, C 2, B 3, A 4, S 5): the B path and the skip over B (AiCraftGrade), the clan's gifts and loans
	 * below it (AiClanLife), the clan's first offer from it (AiBazaarBot), the rule of AiGearDeal below it (the GM shop sells up to C).
	 */
	static final int GRADE_B = 3;
	/** Candidates looked at per slot (plan order: the role's best items first). */
	private static final int PER_SLOT = 4;
	/** SA: adena the bot keeps after paying for it (life goes on: shots, potions, teleports). */
	private static final int SA_RESERVE = 300_000;
	/** The slots of the set (AiCraftGrade.setGrade too). */
	static final String[] SLOTS =
	{
		"weapon",
		"chest",
		"legs",
		"head",
		"gloves",
		"feet",
		"shield"
	};

	/**
	 * Core 06.12c (owner quiz 06.12): the jewel slots of a goal, after the armor - with their places on the paperdoll (neck 1, ear 2, finger 2,
	 * AiBrain.SLOTS).
	 */
	private static final String[] JEWELS =
	{
		"neck",
		"ear",
		"finger"
	};
	/**
	 * Core 06.12c (owner quiz 06.12: "the jewels by the means"): a jewel set of a grade is within the bot's means when it costs no more than
	 * the adena + the bank + this many hours of its income.
	 */
	static final int MEANS_HOURS = 10;

	/**
	 * One craft candidate: the item worn ({@code item}), the item crafted ({@code crafted}: itself or its Sealed piece). Core 06.12c:
	 * {@code missing} - the leaves of the chain (AiCraftChain.expand), {@code make} - the intermediates the Resource Crafter makes for it,
	 * {@code blockers} - the leaves without a source at the bot's level, {@code missingValue} - the leaves and the Resource Crafter fees.
	 * ADR-0074 (owner quiz 16.12): {@code hard} - its recipe almost never drops and comes no other way ({@link AiCraft#hard}).
	 */
	record Target(int item, int crafted, AiData.Recipe recipe, String slot, Map<Integer, Integer> missing, Map<Integer, Integer> make, List<Integer> blockers, long missingValue, int fee, String name, boolean hard)
	{
		boolean unseal()
		{
			return crafted != item;
		}
	}

	/** Bot name -> item id of its craft goal (kept until made or a clearly easier piece appears). */
	private static final Map<String, Integer> STICKY = new ConcurrentHashMap<>();
	/** ADR-0074 (owner quiz 16.12): bot name -> when its goal was asked for last (ms) - the goal of a deleted bot leaves the crowd ({@link #forget}). */
	private static final Map<String, Long> SEEN = new ConcurrentHashMap<>();
	/** ADR-0074: a goal nobody asked for this long (ms) belongs to a bot that is gone - it is dropped. */
	static final long GOAL_TTL_MS = 6 * 60 * 60_000L;
	private static volatile long _lastForget;
	/**
	 * ADR-0074 (owner quiz 16.12: "a piece whose recipe almost never drops is skipped"): a recipe item whose best monster (kb\trade.json
	 * "mobs", percent of the datapack at x1) drops it below this is hard to get.
	 */
	static final double HARD_CHANCE = 0.05;
	/**
	 * ADR-0074 (owner quiz 16.12: "when many bots build the same piece already, the bot takes another"; 16.12: 432 of 433 bots built the same
	 * cheapest ring): the crowd of a piece - this many OTHER bots, or this share (%) of all the bots with a goal, whichever is more.
	 */
	static final int CROWD_MIN = 5;
	static final int CROWD_PERCENT = 2;
	/** ADR-0074 (second pass 16.12): the bots are spread over the pieces by the steps of the crowd - this many other bots with the goal a step. */
	static final int CROWD_STEP = 6;
	/**
	 * ADR-0074 (second pass 16.12): bot name -> the pieces of more important slots it could have taken when it chose its goal and left to the others -
	 * they do not take the goal away later, only new ones do ({@link #rival}): a bag that does not change never changes the goal.
	 */
	private static final Map<String, Set<Integer>> PASSED = new ConcurrentHashMap<>();
	/**
	 * ADR-0088 (the clan's book of needs): bot name -> the bill of its last wish - what the goal of now takes from its stocks and what the
	 * rest of its plan still lacks (the leaves). Read by the clanmates' threads (AiClanStock); dropped with the goal ({@link #forget}).
	 */
	private static final Map<String, Bill> BILLS = new ConcurrentHashMap<>();

	/**
	 * ADR-0088: the bill of a wish beyond what AiBrain.Wish carries.
	 * @param goalUsed item -> count the goal of now takes from the bag and the warehouse (AiCraftChain.Bom.used of the goal alone)
	 * @param planLacks item -> count the other pieces of the plan lack after the goal took its part (their leaves)
	 */
	record Bill(Map<Integer, Integer> goalUsed, Map<Integer, Integer> planLacks)
	{
		static final Bill NONE = new Bill(Map.of(), Map.of());
	}

	/** ADR-0088: the bill of the bot's last wish ({@link Bill#NONE} - no goal). */
	static Bill bill(String bot)
	{
		return bot == null ? Bill.NONE : BILLS.getOrDefault(bot, Bill.NONE);
	}

	/** Core 26.11b: bot name -> its last goal for the priority journal: {craft grade, item id, set name, goal words}. */
	private static final Map<String, String[]> LAST = new ConcurrentHashMap<>();
	/** Core 26.11b (user 26.11: "from 70 they save for S - S recipe quests, S resources and parts into the warehouse"): the stock level. */
	static final int STOCK_LEVEL = 70;
	/** S grade (AiData.GRADES: NONE 0, D 1, C 2, B 3, A 4, S 5). */
	static final int GRADE_S = 5;
	private static final String[] GRADE_NAMES =
	{
		"NG",
		"D",
		"C",
		"B",
		"A",
		"S"
	};

	private AiCraft()
	{
	}

	static String gradeName(int grade)
	{
		return (grade >= 0) && (grade < GRADE_NAMES.length) ? GRADE_NAMES[grade] : String.valueOf(grade);
	}

	// ---------------------------------------------------------------- the phase (AiCraftGrade)

	/** ADR-0084: the bot gets the pieces of its next grade already - D / C 10 levels before it opens, B and up 3 (AiCraftGrade.nearNext). */
	static boolean nearNext(int level)
	{
		return AiCraftGrade.nearNext(level);
	}

	/** ADR-0084: the grade the goals of a bot of this level are planned for - D from 10, C from 30 (AiCraftGrade.planGrade). */
	static int planGrade(int level)
	{
		return AiCraftGrade.planGrade(level);
	}

	/** ADR-0084: the bot holds a piece of this slot and grade to grow into already - the bag and the warehouse (AiCraftGrade.aheadHeld). */
	static boolean aheadHeld(AiBrain.Profile p, Map<Integer, Integer> bag, Map<Integer, Integer> bank, AiData.Gear g)
	{
		return AiCraftGrade.aheadHeld(p, bag, bank, g);
	}

	/** ADR-0084: from Lv 45 a slot that holds D or better takes no other piece below C (AiCraftGrade.dStopped). */
	static boolean dStopped(int level, int pieceGrade, long wornScore)
	{
		return AiCraftGrade.dStopped(level, pieceGrade, wornScore);
	}

	/** Core 26.11b: the grade of the bot's set - the lowest grade worn over the set slots (AiCraftGrade.setGrade). */
	static int setGrade(AiBrain.Snapshot s)
	{
		return AiCraftGrade.setGrade(s);
	}

	/** Core 26.11b: the grade the bot crafts now - one above its set grade, from D (B from Lv 52), 0 below D (AiCraftGrade.craftGrade). */
	static int craftGrade(AiBrain.Snapshot s)
	{
		return AiCraftGrade.craftGrade(s);
	}

	/** Core 26.11c: one of the bots that craft strictly grade by grade (AiCraftGrade.throughB). */
	static boolean throughB(String bot)
	{
		return AiCraftGrade.throughB(bot);
	}

	/** Core 26.11c: the B set was begun - a B piece worn or held (AiCraftGrade.holdsB). */
	static boolean holdsB(AiBrain.Snapshot s)
	{
		return AiCraftGrade.holdsB(s);
	}

	/** Core 26.11c: the grade of the armor the bot crafts now, 0 below D (AiCraftGrade.armorTarget). */
	static int armorTarget(AiBrain.Snapshot s, String bot)
	{
		return AiCraftGrade.armorTarget(s, bot);
	}

	/** Core 26.11c: the grade of the weapon the bot crafts now, 0 below D (AiCraftGrade.weaponTarget). */
	static int weaponTarget(AiBrain.Snapshot s, String bot)
	{
		return AiCraftGrade.weaponTarget(s, bot);
	}

	/** Core 26.11c: the grades in words - "B" or "B, weapon A" (AiCraftGrade.gradeWords). */
	static String gradeWords(int armor, int weapon)
	{
		return AiCraftGrade.gradeWords(armor, weapon);
	}

	/** Core 26.11b: the plan set the bot builds in this grade - 1 or 2 (AiCraftGrade.chosenSet). */
	static int chosenSet(AiData.GearPlan plan, AiBrain.Snapshot s, int grade)
	{
		return AiCraftGrade.chosenSet(plan, s, grade);
	}

	/** Core 26.11b: the Sealed piece a blacksmith unseals into this item, or {@code null} (AiCraftGrade.sealedOf). */
	static AiData.Gear sealedOf(int id)
	{
		return AiCraftGrade.sealedOf(id);
	}

	// ---------------------------------------------------------------- the goal

	/**
	 * The craft goal of the bot and what it still lacks. {@code bot} keeps the goal between calls ({@code null}: no memory).
	 * Core 26.11b: plus the stock of the next grade ({@link #stock} - from {@value #STOCK_LEVEL}) and the priority journal.
	 */
	static AiBrain.Wish wish(AiBrain.Snapshot s, String bot)
	{
		return wish(s, bot, -1);
	}

	/**
	 * Core 06.12c (owner quiz 06.12): the goal and the plan - the best target of every place of the plan (armor, shield, weapon, neck, the
	 * ears and the fingers below the jewel grade), expanded through the Resource Crafter on one copy of the stocks, the goal first:
	 * {@code make} - the plan's intermediates (the goal's first), {@code plan} - what the plan takes from the stocks (kept by count),
	 * {@code missing} - the goal's leaves.
	 * @param income the bot's income per hour (below 0 - not known: 0), for the jewel grade ({@link #jewelTarget})
	 */
	static AiBrain.Wish wish(AiBrain.Snapshot s, String bot, double income)
	{
		final Set<Integer> keep = new LinkedHashSet<>();
		final Map<Integer, Integer> stock = stock(s, bot, keep);
		final int jewels = jewelTarget(s, bot, income);
		final List<Target> found = candidatesAt(s, bot, jewels);
		// ADR-0074 (owner quiz 16.12): a piece whose recipe almost never drops is no goal - only the B path bots (throughB: "B without fail", owner
		// quiz 26.11) keep it, as the last one; nothing else left - no goal.
		final List<Target> all = throughB(bot) ? found : found.stream().filter(t -> !t.hard()).toList();
		if (all.isEmpty())
		{
			if (bot != null)
			{
				STICKY.remove(bot);
				SEEN.remove(bot);
				PASSED.remove(bot);
				BILLS.remove(bot);
				journal(bot, s, null, false, jewels, found.size());
			}
			return new AiBrain.Wish(Map.of(), List.of(), 0, 0, Set.copyOf(keep), stock);
		}
		final Crowd crowd = crowd(bot);
		final List<Target> open = open(all, s); // ADR-0074: the goal is one of these, the plan below looks at every place.
		Target best = open.get(0);
		for (Target t : open)
		{
			if (better(t, best, crowd))
			{
				best = t;
			}
		}
		final Integer stuck = bot == null ? null : STICKY.get(bot);
		boolean replaced = stuck != null;
		if (stuck != null)
		{
			for (Target t : open)
			{
				// ADR-0074 (owner quiz 16.12): the crowd never takes the goal away; a new piece of a more important slot, or a goal that became hard, does.
				if ((t.item() == stuck) && (!t.hard() || best.hard()))
				{
					final Target rival = rival(t, open, PASSED.getOrDefault(bot, Set.of()), crowd);
					best = rival == null ? t : rival;
					replaced = rival != null;
					break;
				}
			}
		}
		if (bot != null)
		{
			if ((stuck == null) || replaced)
			{
				PASSED.put(bot, rivals(best, open));
			}
			STICKY.put(bot, best.item());
			SEEN.put(bot, System.currentTimeMillis());
			journal(bot, s, best, replaced, jewels, 0);
		}
		for (int[] ing : best.recipe().ingredients())
		{
			keep.add(ing[0]);
		}
		keep.add(best.crafted());
		final List<String> targets = new ArrayList<>();
		final boolean mammon = best.unseal() && (AiData.unsealTo(best.item()) == null);
		targets.add(best.name() + " (" + best.recipe().rate() + "%" + (best.unseal() ? (mammon ? ", Sealed -> Blacksmith of Mammon, Ancient Adena" : ", Sealed -> blacksmith") : "") + (best.blockers().isEmpty() ? "" : ", no source yet: " + AiCraftChain.names(best.blockers())) + ")");
		// Core 06.12c: the goal first, then the rest of the plan - on one copy of the stocks.
		final Map<Integer, Integer> held = AiCraftChain.holdings(s);
		final AiCraftChain.Bom goal = AiCraftChain.expand(AiCraftChain.needOf(best.recipe(), 1), held, s.level());
		final Map<Integer, Integer> make = new LinkedHashMap<>(goal.make());
		final Map<Integer, Integer> plan = new LinkedHashMap<>(goal.used());
		final Map<Integer, Integer> planLacks = new LinkedHashMap<>();
		for (Map.Entry<Target, Integer> e : planTargets(all, best, s, jewels).entrySet())
		{
			final AiCraftChain.Bom more = AiCraftChain.expand(AiCraftChain.needOf(e.getKey().recipe(), e.getValue()), held, s.level());
			more.make().forEach((k, v) -> make.merge(k, v, Integer::sum));
			more.used().forEach((k, v) -> plan.merge(k, v, Integer::sum));
			more.leaves().forEach((k, v) -> planLacks.merge(k, v, Integer::sum));
		}
		if (bot != null)
		{
			BILLS.put(bot, new Bill(Map.copyOf(goal.used()), Map.copyOf(planLacks))); // ADR-0088: the clan's book of needs reads it.
		}
		// 14.12: the plan kept by count carries the spare kit of a recipe below 100 % (AiFarm.keepPlan) - the surplus is what lies above it.
		return new AiBrain.Wish(goal.leaves(), targets, best.recipe().id(), best.item(), Set.copyOf(keep), stock, make, AiFarm.keepPlan(plan, best.recipe().id()));
	}

	/**
	 * Core 06.12c: the rest of the plan besides the goal - the best target ({@link #better}) of every other slot, and of the goal's slot for its
	 * other places (the second ear / finger below the jewel grade) the goal again -> the crafts it takes.
	 */
	private static Map<Target, Integer> planTargets(List<Target> all, Target goal, AiBrain.Snapshot s, int jewels)
	{
		final Map<String, Target> bySlot = new LinkedHashMap<>();
		for (Target t : all)
		{
			final Target known = bySlot.get(t.slot());
			if ((known == null) || better(t, known, Crowd.NONE)) // ADR-0074: the plan of a slot does not change with the crowd.
			{
				bySlot.put(t.slot(), t);
			}
		}
		bySlot.put(goal.slot(), goal);
		final Map<Target, Integer> out = new LinkedHashMap<>();
		for (Target t : bySlot.values())
		{
			final int places = places(s, t.slot(), jewels) - (t == goal ? 1 : 0);
			if (places > 0)
			{
				out.put(t, places);
			}
		}
		return out;
	}

	/** Core 06.12c: the places of a slot the plan fills - 1, and for the ears / fingers those worn below the jewel grade. */
	private static int places(AiBrain.Snapshot s, String slot, int jewels)
	{
		if (!slot.equals("ear") && !slot.equals("finger"))
		{
			return 1;
		}
		int n = 0;
		for (int i = 0; i < AiBrain.SLOTS.length; i++)
		{
			if (AiBrain.SLOTS[i].equals(slot) && ((s.worn()[i] / 1_000_000_000L) < jewels))
			{
				n++;
			}
		}
		return n;
	}

	/**
	 * ADR-0074 (owner quiz 16.12: "use and the queue"): which goal comes first - a piece whose recipe drops before a hard one, a piece not crowded
	 * before a crowded one, the lower step of the crowd ({@link #CROWD_STEP}), fewer items without a source, the weapon before the armor before the
	 * jewels ({@link #slotClass}), then the cheaper one, then the higher rate. (Was: the blockers, then the price - every bot built the same
	 * cheapest ring; second pass 16.12: the blockers before the crowd still left 279 of 300 fighters on one earring.)
	 * @param crowd how many other bots build each piece ({@link #crowd}); {@link Crowd#NONE} - not looked at
	 */
	static boolean better(Target a, Target b, Crowd crowd)
	{
		if (a.hard() != b.hard())
		{
			return b.hard();
		}
		final boolean manyA = crowd.many(a.item());
		if (manyA != crowd.many(b.item()))
		{
			return !manyA;
		}
		if (crowd.step(a.item()) != crowd.step(b.item()))
		{
			return crowd.step(a.item()) < crowd.step(b.item());
		}
		if (a.blockers().size() != b.blockers().size())
		{
			return a.blockers().size() < b.blockers().size();
		}
		final int slotA = slotClass(a.slot());
		final int slotB = slotClass(b.slot());
		if (slotA != slotB)
		{
			return slotA < slotB;
		}
		final long ca = a.missingValue() + a.fee();
		final long cb = b.missingValue() + b.fee();
		if (ca != cb)
		{
			return ca < cb;
		}
		return a.recipe().rate() > b.recipe().rate();
	}

	/**
	 * ADR-0074 (owner quiz 16.12: "the craft of the jewels waits for the weapon"): the pieces that may be the goal - while the weapon is behind a
	 * jewel is one only with nothing else left: its craft would wait for the weapon all the same (AiGearDeal.jewelWaits).
	 */
	static List<Target> open(List<Target> all, AiBrain.Snapshot s)
	{
		if (!AiGearDeal.weaponBehind(s))
		{
			return all;
		}
		final List<Target> out = all.stream().filter(t -> slotClass(t.slot()) < 2).toList();
		return out.isEmpty() ? all : out;
	}

	/** ADR-0074 (owner quiz 16.12): how important a slot is - the weapon 0, the armor and the shield 1, the jewels 2. */
	static int slotClass(String slot)
	{
		return slot.equals("weapon") ? 0 : AiBrain.isJewel(slot) ? 2 : 1;
	}

	/** ADR-0074: the pieces that may take the goal {@code old} away - of a more important slot, not hard (unless it is), with no more items without a source. */
	static Set<Integer> rivals(Target old, List<Target> all)
	{
		final Set<Integer> out = new HashSet<>();
		for (Target t : all)
		{
			if ((slotClass(t.slot()) < slotClass(old.slot())) && (!t.hard() || old.hard()) && (t.blockers().size() <= old.blockers().size()))
			{
				out.add(t.item());
			}
		}
		return out;
	}

	/**
	 * ADR-0074 (second pass 16.12): the piece that takes the bot's goal {@code old} away - the best of {@link #rivals} that was not one when the goal
	 * was chosen ({@code passed}); {@code null} - the goal stays, whatever the crowd. The slot only gets more important - no swing back.
	 */
	static Target rival(Target old, List<Target> all, Set<Integer> passed, Crowd crowd)
	{
		final Set<Integer> found = rivals(old, all);
		Target out = null;
		for (Target t : all)
		{
			if (found.contains(t.item()) && !passed.contains(t.item()) && ((out == null) || better(t, out, crowd)))
			{
				out = t;
			}
		}
		return out;
	}

	/** ADR-0074: how many other bots have each piece as their goal; {@code many} - from this many the piece is crowded. */
	record Crowd(Map<Integer, Integer> count, double many)
	{
		/** Not looked at: the plan of a slot, the spares. */
		static final Crowd NONE = new Crowd(Map.of(), CROWD_MIN);

		boolean many(int item)
		{
			return count.getOrDefault(item, 0) >= many;
		}

		int step(int item)
		{
			return count.getOrDefault(item, 0) / CROWD_STEP;
		}
	}

	/** ADR-0074: the goals of the bots other than {@code bot} (one pass over the goals; {@link #CROWD_MIN}, {@link #CROWD_PERCENT}). */
	static Crowd crowd(String bot)
	{
		forget(System.currentTimeMillis());
		final Map<Integer, Integer> count = new HashMap<>();
		for (Map.Entry<String, Integer> e : STICKY.entrySet())
		{
			if (!e.getKey().equals(bot))
			{
				count.merge(e.getValue(), 1, Integer::sum);
			}
		}
		return new Crowd(count, Math.max(CROWD_MIN, (STICKY.size() * CROWD_PERCENT) / 100.0));
	}

	/** ADR-0074: drops the goals nobody asked for {@value #GOAL_TTL_MS} ms (deleted bots); looked at once in 10 minutes. */
	static void forget(long now)
	{
		if ((now - _lastForget) < 600_000)
		{
			return;
		}
		_lastForget = now;
		STICKY.keySet().removeIf(name -> (now - SEEN.getOrDefault(name, 0L)) > GOAL_TTL_MS);
		SEEN.keySet().retainAll(STICKY.keySet());
		PASSED.keySet().retainAll(STICKY.keySet());
		BILLS.keySet().retainAll(STICKY.keySet());
	}

	/**
	 * ADR-0074 (owner quiz 16.12): a piece whose recipe almost never drops - the craft takes a recipe item the bot does not hold, its best monster
	 * of the KB drops it below {@value #HARD_CHANCE} %, no merchant and no resource quest of the bot's level gives it (AiCraftChain.source) and
	 * no bot sells it (AiMarket.offered). A D / C piece the GM shop, a merchant or the Market sells is never hard (AiGearDeal chooses its way).
	 * A KB that knows zones of the recipe but no monsters says nothing - not hard.
	 */
	static boolean hard(AiData.Gear g, AiData.Recipe r, AiBrain.Snapshot s)
	{
		final int id = r.recipeItem();
		if ((id <= 0) || (s.have(id) > 0) || !dropsRarely(r))
		{
			return false;
		}
		if ((g != null) && (g.grade() < GRADE_B) && ((AiGearDeal.townPrice(g) >= 0) || (AiGearDeal.marketPrice(g, null) >= 0)))
		{
			return false;
		}
		final String from = AiCraftChain.source(id, s.level());
		return ((from == null) || from.startsWith("zone")) && (AiMarket.offered(id) <= 0);
	}

	/** ADR-0074: the recipe takes a recipe item that drops below {@value #HARD_CHANCE} % at best (0 - no monster drops it). */
	static boolean dropsRarely(AiData.Recipe r)
	{
		final int id = r.recipeItem();
		boolean taken = false;
		for (int[] ing : r.ingredients())
		{
			taken |= ing[0] == id;
		}
		final List<AiData.FarmMob> mobs = AiData.getFarmMobs(id);
		final AiData.Good good = AiData.getGood(id);
		if (!taken || (mobs.isEmpty() && (good != null) && !good.zones().isEmpty()))
		{
			return false;
		}
		double best = 0;
		for (AiData.FarmMob m : mobs)
		{
			best = Math.max(best, m.chance());
		}
		return best < HARD_CHANCE;
	}

	/**
	 * Every piece of the role's plan the bot could craft now. Core 26.11b: all of one grade ({@link #craftGrade} - the set is finished
	 * before the next grade), the armor of one set ({@link #chosenSet}; the other set only for a slot the chosen one cannot craft).
	 * Core 26.11c: the armor by {@link #armorTarget}, the weapon by {@link #weaponTarget} ({@code bot} - the B path; {@code null} = not).
	 * Core 06.12c: the jewels by {@link #jewelTarget} (the income not known).
	 */
	static List<Target> candidates(AiBrain.Snapshot s, String bot)
	{
		return candidates(s, bot, -1);
	}

	/** Core 06.12c: the candidates with the jewels of the bot's means ({@code income} per hour, below 0 - not known). */
	static List<Target> candidates(AiBrain.Snapshot s, String bot, double income)
	{
		return candidatesAt(s, bot, jewelTarget(s, bot, income));
	}

	private static List<Target> candidatesAt(AiBrain.Snapshot s, String bot, int jewels)
	{
		final List<Target> out = new ArrayList<>();
		final AiBrain.Profile p = s.profile();
		final int armor = armorTarget(s, bot);
		final int weapon = weaponTarget(s, bot);
		if ((armor < CRAFT_FROM) || (p == null) || p.role().isEmpty())
		{
			return out;
		}
		final AiData.GearPlan plan = p.plan(armor);
		final AiData.GearPlan weaponPlan = weapon == armor ? plan : p.plan(weapon);
		final int set = chosenSet(plan, s, armor);
		// G1b (owner 14.12): a D / C piece is a goal only where AiGearDeal says craft (one way a slot); B and up pass as they are.
		for (String slot : SLOTS)
		{
			if (slot.equals("shield") && !p.shield())
			{
				continue;
			}
			final int si = AiBrain.worstSlot(slot, s.worn());
			if (si < 0)
			{
				continue;
			}
			final long worn = s.worn()[si];
			final int grade = slot.equals("weapon") ? weapon : armor;
			if ((worn > 0) && ((worn / 1_000_000_000L) >= grade))
			{
				continue; // This slot has the grade already.
			}
			if (slot.equals("weapon"))
			{
				if (weaponPlan != null)
				{
					addSlot(out, s, p, slot, worn, AiGearDeal.craftPieces(s, bot, worn, weaponPlan.weapons()));
				}
			}
			else if (plan == null)
			{
				continue;
			}
			else if (slot.equals("shield"))
			{
				addSlot(out, s, p, slot, worn, AiGearDeal.craftPieces(s, bot, worn, plan.shields()));
			}
			else
			{
				if (slot.equals("legs") && AiCraftGrade.fullChest(plan, set))
				{
					continue; // A full armor / robe of the set covers the legs (Avadon Robe, Dark Crystal Robe...).
				}
				final List<Integer> mine = AiCraftGrade.setPieces(plan, set, slot);
				// ADR-0084: ahead of the level a slot whose piece of the plan is of a lower grade (ADR-0077: a No grade Devotion part in the D row)
				// is no goal - the bot may wear that piece today, the other set is not crafted in its place.
				if ((armor > AiBrain.gradeForLevel(s.level())) && mine.stream().map(AiData::getGear).anyMatch(g -> (g != null) && (g.grade() < armor)))
				{
					continue;
				}
				final List<Integer> pieces = mine.stream().anyMatch(AiCraftGrade::craftable) ? mine : AiCraftGrade.setPieces(plan, set == 1 ? 2 : 1, slot);
				addSlot(out, s, p, slot, worn, AiGearDeal.craftPieces(s, bot, worn, pieces));
			}
		}
		// Core 06.12c (owner quiz 06.12: "the jewels by the means"): neck, ears, fingers - like the armor, never an epic (a dream: the Market).
		final AiData.GearPlan jewelPlan = jewels < CRAFT_FROM ? null : p.plan(jewels);
		if (jewelPlan != null)
		{
			for (String slot : JEWELS)
			{
				final int si = AiBrain.worstSlot(slot, s.worn());
				if (si < 0)
				{
					continue;
				}
				final long worn = s.worn()[si];
				if ((worn > 0) && ((worn / 1_000_000_000L) >= jewels))
				{
					continue; // The worst of this slot has the grade already.
				}
				addSlot(out, s, p, slot, worn, AiGearDeal.craftPieces(s, bot, worn, jewelsOf(jewelPlan, slot)));
			}
		}
		// A3 (owner quiz 14.12 evening: "the spare is a goal - craft or buy the same piece"): with no goal of the plan, the enchant spare of a
		// worn piece (Snapshot.spares) - B and up by its recipe, D / C only where AiGearDeal says craft (one way a piece; else the trip buys it).
		for (int id : out.stream().allMatch(Target::hard) ? s.spares() : List.<Integer> of()) // ADR-0074: a hard piece is no goal of the plan.
		{
			final AiData.Gear gear = AiData.getGear(id);
			final long score = AiBrain.score(gear, p, s.level());
			if ((gear != null) && (score > 0) && ((gear.grade() >= GRADE_B) || (AiGearDeal.deal(gear, s, bot).way() == AiGearDeal.Way.CRAFT)))
			{
				addSlot(out, s, p, gear.slot(), score - 1, List.of(id));
			}
		}
		return out;
	}

	/** Core 06.12c: the plan's jewels of a gear.json slot, no epic (AiGearGift.EPIC). */
	private static List<Integer> jewelsOf(AiData.GearPlan plan, String slot)
	{
		final List<Integer> ids = new ArrayList<>();
		for (int id : plan.jewels())
		{
			final AiData.Gear gear = AiData.getGear(id);
			if ((gear != null) && gear.slot().equals(slot) && !AiGearGift.EPIC.contains(id))
			{
				ids.add(id);
			}
		}
		return ids;
	}

	/**
	 * Core 06.12c (owner quiz 06.12: "the jewels by the means"): the grade of the jewels the bot crafts - from the grade of its level down to
	 * the floor of its level (G1b, AiCraftGrade.floorFor: D for 20-51, B from 52), the first whose set costs no more than its means: adena +
	 * bank + {@value #MEANS_HOURS} h of its income (below 0 - not known: 0). The set of a grade - for every place (neck 1, ear 2, finger 2)
	 * worn below it, the cheapest craftable non-epic jewel of the plan (the leaves at the reference value, the Resource Crafter fees, the
	 * bot's fee). Nothing affordable - the floor; 0 below D (a D / C jewel is a goal only where AiGearDeal says craft).
	 */
	static int jewelTarget(AiBrain.Snapshot s, String bot, double income)
	{
		final int levelGrade = AiBrain.gradeForLevel(s.level());
		final int top = AiCraftGrade.planGrade(s.level()); // ADR-0084: D from Lv 10, C from 30 - a few levels before the grade opens.
		final AiBrain.Profile p = s.profile();
		if ((top < CRAFT_FROM) || (p == null) || p.role().isEmpty())
		{
			return 0;
		}
		final int floor = AiCraftGrade.floorFor(levelGrade); // The jewels go by the means (owner quiz 06.12): the D floor stays to Lv 51.
		final double means = (double) s.adena() + s.bank() + (Math.max(0, income) * MEANS_HOURS);
		for (int g = top; g > floor; g--)
		{
			final long cost = jewelSetCost(s, g);
			if ((cost >= 0) && (cost <= means))
			{
				return g;
			}
		}
		return floor;
	}

	/**
	 * Core 06.12c: what the jewels of grade {@code g} still cost the bot (one copy of its stocks for the grade): every place worn below
	 * {@code g} - a held jewel of the plan of that grade, else the cheapest craft. -1 = no plan of the grade.
	 */
	static long jewelSetCost(AiBrain.Snapshot s, int g)
	{
		final AiData.GearPlan plan = (s.profile() == null) || s.profile().role().isEmpty() ? null : s.profile().plan(g);
		if (plan == null)
		{
			return -1;
		}
		Map<Integer, Integer> held = AiCraftChain.holdings(s);
		long total = 0;
		for (int i = 0; i < AiBrain.SLOTS.length; i++)
		{
			final String slot = AiBrain.SLOTS[i];
			if ((!slot.equals("neck") && !slot.equals("ear") && !slot.equals("finger")) || ((s.worn()[i] / 1_000_000_000L) >= g))
			{
				continue;
			}
			final List<Integer> ids = jewelsOf(plan, slot);
			int spare = 0;
			for (int id : ids)
			{
				if (held.getOrDefault(id, 0) > 0)
				{
					spare = id;
					break;
				}
			}
			if (spare > 0)
			{
				held.merge(spare, -1, Integer::sum); // A jewel of the grade lies in the bag / the warehouse.
				continue;
			}
			long cheapest = Long.MAX_VALUE;
			Map<Integer, Integer> after = null;
			for (int id : ids)
			{
				final AiData.Gear gear = AiData.getGear(id);
				final AiData.Gear sealed = gear == null || !gear.recipes().isEmpty() ? null : sealedOf(id);
				final List<Integer> recipes = gear == null ? List.of() : sealed != null ? sealed.recipes() : gear.recipes();
				for (int rid : recipes)
				{
					final AiData.Recipe r = AiData.getRecipe(rid);
					if (r == null)
					{
						continue;
					}
					final Map<Integer, Integer> trial = new HashMap<>(held);
					final AiCraftChain.Bom bom = AiCraftChain.expand(AiCraftChain.needOf(r, 1), trial, -1);
					final long cost = bom.value() + bom.fees() + AiSocial.botCraftFee(r.fee());
					if (cost < cheapest)
					{
						cheapest = cost;
						after = trial;
					}
				}
			}
			if (after != null)
			{
				total += cheapest;
				held = after;
			}
		}
		return total;
	}

	/** The best recipe variant of up to {@value #PER_SLOT} pieces of the list (plan order) the bot does not hold and would wear. */
	private static void addSlot(List<Target> out, AiBrain.Snapshot s, AiBrain.Profile p, String slot, long worn, List<Integer> ids)
	{
		int looked = 0;
		for (int id : ids)
		{
			if (looked >= PER_SLOT)
			{
				break;
			}
			final AiData.Gear gear = AiData.getGear(id);
			// ADR-0084: a D / C piece planned ahead of its level is valued at the level it opens at (AiBrain.score gives 0 above the level's grade).
			if ((gear == null) || (s.have(id) > 0) || (AiBrain.score(gear, p, AiCraftGrade.planLevel(s.level())) <= worn))
			{
				continue;
			}
			int crafted = id;
			List<Integer> recipes = gear.recipes();
			if (recipes.isEmpty())
			{
				final AiData.Gear sealed = sealedOf(id);
				if ((sealed == null) || (s.have(sealed.id()) > 0))
				{
					continue; // Not craftable, or the Sealed piece is there already (the blacksmith job).
				}
				crafted = sealed.id();
				recipes = sealed.recipes();
			}
			Target best = null;
			for (int rid : recipes)
			{
				final AiData.Recipe r = AiData.getRecipe(rid);
				if (r == null)
				{
					continue;
				}
				final Target t = target(s, gear, crafted, r, slot);
				if ((best == null) || better(t, best, Crowd.NONE))
				{
					best = t;
				}
			}
			if (best != null)
			{
				out.add(best);
				looked++;
			}
		}
	}

	/**
	 * Core 26.11b (user 26.11: "from 70 they save for S"): the stock of S - from {@value #STOCK_LEVEL} while the bot does not craft S yet
	 * (the A set first, also at 76+): the recipes and the key parts of the S set and the S weapon of its plan that it does not hold
	 * (item -> count still lacking; the quests #623 / #617 / #619 and the Market look at it). Every ingredient of those pieces goes into
	 * {@code keepOut}: stored in the warehouse, never sold nor offered to other bots.
	 */
	static Map<Integer, Integer> stock(AiBrain.Snapshot s, String bot, Set<Integer> keepOut)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		final AiBrain.Profile p = s.profile();
		final boolean armorS = armorTarget(s, bot) >= GRADE_S;
		final boolean weaponS = weaponTarget(s, bot) >= GRADE_S;
		if ((s.level() < STOCK_LEVEL) || (p == null) || p.role().isEmpty() || (armorS && weaponS))
		{
			return out;
		}
		final AiData.GearPlan plan = p.plan(GRADE_S);
		if (plan == null)
		{
			return out;
		}
		final int set = chosenSet(plan, s, GRADE_S);
		final List<Integer> pieces = new ArrayList<>();
		for (int id : weaponS ? List.<Integer> of() : plan.weapons())
		{
			if (AiCraftGrade.craftable(id))
			{
				pieces.add(id); // One weapon: the plan's best craftable.
				break;
			}
		}
		for (String slot : SLOTS)
		{
			if (!armorS && !slot.equals("weapon") && !slot.equals("shield"))
			{
				pieces.addAll(AiCraftGrade.setPieces(plan, set, slot)); // Core 26.11c: only what is not crafted in S already.
			}
		}
		if (!armorS && p.shield() && !plan.shields().isEmpty())
		{
			pieces.add(plan.shields().get(0));
		}
		for (int id : pieces)
		{
			final AiData.Gear gear = AiData.getGear(id);
			if ((gear == null) || (s.have(id) > 0))
			{
				continue;
			}
			int crafted = id;
			List<Integer> recipes = gear.recipes();
			if (recipes.isEmpty())
			{
				final AiData.Gear sealed = sealedOf(id);
				if ((sealed == null) || (s.have(sealed.id()) > 0))
				{
					continue;
				}
				crafted = sealed.id();
				recipes = sealed.recipes();
			}
			AiData.Recipe cheapest = null;
			long cost = Long.MAX_VALUE;
			for (int rid : recipes)
			{
				final AiData.Recipe r = AiData.getRecipe(rid);
				if (r == null)
				{
					continue;
				}
				long v = 0;
				for (int[] ing : r.ingredients())
				{
					v += (long) Math.max(0, ing[1] - s.have(ing[0])) * AiCraftChain.unitValue(ing[0]);
				}
				if (v < cost)
				{
					cost = v;
					cheapest = r;
				}
			}
			if (cheapest == null)
			{
				continue;
			}
			keepOut.add(crafted);
			for (AiData.Recipe r : recipes.stream().map(AiData::getRecipe).filter(java.util.Objects::nonNull).toList())
			{
				keepOut.add(r.recipeItem()); // Any variant's recipe is worth keeping.
			}
			for (int[] ing : cheapest.ingredients())
			{
				keepOut.add(ing[0]);
				final AiData.Good good = AiData.getGood(ing[0]);
				final int lack = ing[1] - s.have(ing[0]);
				if ((lack > 0) && (good != null) && ("part".equals(good.cls()) || "recipe".equals(good.cls())))
				{
					out.merge(ing[0], lack, Integer::sum);
				}
			}
		}
		return out;
	}

	/**
	 * Core 26.11b (user 26.11: "watch for every bot whether its craft priorities changed"): one journal line per change of the goal -
	 * the grade, the set, the piece, and why (first goal, the piece is made, the grade changed, an easier piece, no goal). ADR-0074:
	 * {@code skipped} - the pieces left out because their recipes almost never drop (with no goal).
	 */
	private static void journal(String bot, AiBrain.Snapshot s, Target best, boolean replaced, int jewels, int skipped)
	{
		final int grade = armorTarget(s, bot);
		final int weapon = weaponTarget(s, bot);
		final AiData.Gear made = best == null ? null : AiData.getGear(best.item());
		final AiData.GearPlan plan = s.profile() == null || s.profile().role().isEmpty() || grade < CRAFT_FROM ? null : s.profile().plan(grade);
		final String set = AiCraftGrade.setName(plan, chosenSet(plan, s, grade));
		final String[] now =
		{
			grade + "/" + weapon,
			best == null ? "0" : String.valueOf(best.item()),
			set,
			best == null ? "-" : best.name() + " (" + gradeName(made != null ? made.grade() : grade) + ", " + best.recipe().rate() + "%" + (best.blockers().isEmpty() ? "" : ", no source: " + AiCraftChain.names(best.blockers())) + ")",
			String.valueOf(jewels) // Core 06.12c: the jewel grade - its change is a change of the grade too.
		};
		final String[] was = LAST.put(bot, now);
		if ((was != null) && was[1].equals(now[1]) && was[0].equals(now[0]) && was[4].equals(now[4]))
		{
			return;
		}
		final String why;
		if (was == null)
		{
			final String reason = AiCraftGrade.gradeReason(s, bot);
			why = "first goal (" + AiCraftGrade.gradeWords(grade, weapon, jewels) + (reason.isEmpty() ? "" : "; " + reason) + ")";
		}
		else if ((best == null) && (skipped > 0))
		{
			why = "the recipes of the rest (" + skipped + ") almost never drop (below " + HARD_CHANCE + "%) and nobody sells them - no goal";
		}
		else if (best == null)
		{
			why = AiCraftGrade.planGrade(s.level()) < CRAFT_FROM ? "below D" : "the set of " + gradeName(setGrade(s)) + " is complete for Lv " + s.level() + " (or its D / C pieces are bought - AiGearDeal)";
		}
		else if (!was[0].equals(now[0]) || !was[4].equals(now[4]))
		{
			final String[] g = was[0].split("/");
			final String reason = AiCraftGrade.gradeReason(s, bot);
			why = "grade " + (g.length == 2 ? AiCraftGrade.gradeWords(Integer.parseInt(g[0]), Integer.parseInt(g[1]), Integer.parseInt(was[4])) : was[0]) + " -> " + AiCraftGrade.gradeWords(grade, weapon, jewels) + " (Lv " + s.level() + ", set grade " + gradeName(setGrade(s)) + (reason.isEmpty() ? "" : "; " + reason) + ")";
		}
		else if (!was[2].equals(now[2]))
		{
			why = "set " + was[2] + " -> " + set;
		}
		else if (replaced)
		{
			why = "a more useful or an easier piece (the weapon, then the armor, then the jewels; fewer items without a source)";
		}
		else
		{
			why = "the last piece is made or held";
		}
		final String line = "PRIORITY Lv " + s.level() + ": " + (was == null ? "-" : was[3]) + " -> " + now[3] + (set.isEmpty() ? "" : " [set " + set + "]") + " - " + why;
		AiDebugLog.log(bot, "CRAFT", line);
		AiCraftLab.onPriority(bot, s.level(), line);
	}

	/**
	 * Core 06.12c (owner quiz 06.12: "the resources down to the base"): one candidate through the chain of the Resource Crafter on a copy of
	 * the bag + the warehouse - the missing leaves, the intermediates to make, the leaves without a source at the bot's level (blockers),
	 * their value with the Resource Crafter fees.
	 */
	private static Target target(AiBrain.Snapshot s, AiData.Gear gear, int crafted, AiData.Recipe r, String slot)
	{
		final AiCraftChain.Bom bom = AiCraftChain.expand(AiCraftChain.needOf(r, 1), AiCraftChain.holdings(s), s.level());
		final List<Integer> blockers = new ArrayList<>();
		for (int leaf : bom.leaves().keySet())
		{
			if (AiCraftChain.source(leaf, s.level()) == null)
			{
				blockers.add(leaf);
			}
		}
		return new Target(gear.id(), crafted, r, slot, bom.leaves(), bom.make(), blockers, bom.value() + bom.fees(), AiSocial.botCraftFee(r.fee()), gear.name(), hard(gear, r, s));
	}

	// ---------------------------------------------------------------- the blacksmith

	/**
	 * One blacksmith exchange: {@code from} + {@code extra} + {@code adena} -> {@code product} at one of {@code npcs}. Core 28.11b: {@code product}
	 * {@link AiEnchant#AUGMENT} - an augmentation of the worn weapon ({@code from} - the life stone, {@code extra} - the gemstones,
	 * {@code adena} - the removal fee of a re-roll; AiEnchant.augmentJob / augment).
	 */
	record SmithJob(boolean sa, int from, Map<Integer, Integer> extra, int adena, int product, Set<Integer> npcs, String what)
	{
		/** Adena for the job's purchases (crystal, gems) not in the bag, plus the fee. */
		int cost(Map<Integer, Integer> bag)
		{
			long c = adena;
			for (Map.Entry<Integer, Integer> e : extra.entrySet())
			{
				final int lack = e.getValue() - bag.getOrDefault(e.getKey(), 0);
				final AiData.Supply sup = AiData.getSupply(e.getKey());
				if ((lack > 0) && (sup != null))
				{
					c += (long) AiBrain.botPrice(e.getKey(), sup.price()) * lack;
				}
			}
			return (int) Math.min(Integer.MAX_VALUE, c);
		}
	}

	/**
	 * Blacksmith jobs the bot can do now: Sealed pieces of its plan to unseal (free), and the special ability of its worn C / B
	 * weapon (town blacksmiths) when the bank and the bag pay for it with {@value #SA_RESERVE} adena left. ADR-0074 (owner quiz 16.12: "the weapon
	 * first"): no special ability while the weapon is behind (AiGearDeal.weaponBehind).
	 * @param weaponId the worn weapon (0 = none)
	 */
	static List<SmithJob> smithJobs(AiBrain.Snapshot s, int weaponId)
	{
		final List<SmithJob> jobs = new ArrayList<>();
		final AiBrain.Profile p = s.profile();
		for (Map.Entry<Integer, Integer> e : s.bag().entrySet())
		{
			final List<AiData.Unseal> ways = AiData.unsealFrom(e.getKey());
			if (ways.isEmpty())
			{
				continue;
			}
			AiData.Unseal best = null;
			final AiData.Gear sealedGear = AiData.getGear(e.getKey());
			final String type = sealedGear == null ? p.armor() : p.armorFor(sealedGear.grade()); // Core 08.12: the type of the bot's variant.
			for (AiData.Unseal u : ways)
			{
				if (u.atype().equals(type))
				{
					best = u;
				}
			}
			if (best == null)
			{
				best = ways.get(0);
			}
			final AiData.Gear to = AiData.getGear(best.to());
			final int si = to == null ? -1 : AiBrain.worstSlot(to.slot(), s.worn());
			if ((to == null) || (si < 0) || (AiBrain.score(to, p, s.level()) <= s.worn()[si]))
			{
				continue; // Not better than what the bot wears (a Sealed piece to sell, or the grade is too high yet).
			}
			jobs.add(new SmithJob(false, e.getKey(), Map.of(), 0, best.to(), best.npcs(), "unseal " + to.name()));
		}
		final AiData.Bestow sa = chooseSa(p, weaponId);
		if ((sa != null) && !AiGearDeal.weaponBehind(s))
		{
			final Map<Integer, Integer> extra = new LinkedHashMap<>();
			extra.put(sa.crystal(), 1);
			if (sa.gem() > 0)
			{
				extra.put(sa.gem(), sa.gems());
			}
			final SmithJob job = new SmithJob(true, weaponId, extra, sa.adena(), sa.product(), sa.npcs(), "special ability " + sa.sa());
			final long money = s.adena() + s.wh().getOrDefault(57, 0);
			if ((job.cost(s.bag()) + SA_RESERVE + s.travelReserve()) <= money)
			{
				jobs.add(job);
			}
		}
		return jobs;
	}

	/**
	 * ADR-0074 (owner quiz 16.12: "the weapon first - the re-rolls of the augment wait"): a paid job on the old weapon ({@code adena} > 0 - the removal
	 * fee of a re-roll) waits while the weapon is behind; the first augmentation and an unseal (no fee) do not.
	 */
	static boolean waitsForWeapon(SmithJob job, AiBrain.Snapshot s)
	{
		return (job != null) && (job.product() == AiEnchant.AUGMENT) && (job.adena() > 0) && AiGearDeal.weaponBehind(s);
	}

	/** The special ability of the role for this weapon at a town blacksmith (not the Blacksmith of Mammon), or {@code null}. */
	static AiData.Bestow chooseSa(AiBrain.Profile p, int weaponId)
	{
		if ((weaponId <= 0) || (p == null) || (AiData.bestowOf(weaponId) != null))
		{
			return null; // No weapon, or it has an SA already.
		}
		final AiData.Gear g = AiData.getGear(weaponId);
		if ((g == null) || (g.temp() > 0))
		{
			return null; // Shadow weapons: no SA.
		}
		final AiData.Bestow table = p.outfit() == null ? null : p.outfit().saBestow(g.grade(), weaponId);
		if (table != null)
		{
			return table; // Core 08.12 (owner quiz 08.12): the special ability of the class table - the bot's pick first.
		}
		AiData.Bestow best = null;
		int bestScore = 0;
		for (AiData.Bestow b : AiData.bestowFor(weaponId))
		{
			if (b.mammon())
			{
				continue;
			}
			final int sc = saScore(b.sa(), p.mage(), "BOW".equals(g.kind()), "DAGGER".equals(g.kind()));
			if (sc > bestScore)
			{
				bestScore = sc;
				best = b;
			}
		}
		return best;
	}

	/** How much the role wants a special ability (0 = not at all). */
	static int saScore(String sa, boolean mage, boolean bow, boolean dagger)
	{
		final String n = sa.toLowerCase(Locale.ROOT);
		if (mage)
		{
			if (n.equals("acumen"))
			{
				return 10;
			}
			if (n.equals("empower") || n.equals("m. atk.") || n.equals("magic power"))
			{
				return 9;
			}
			if (n.equals("mana up") || n.equals("conversion"))
			{
				return 8;
			}
			if (n.equals("magic focus") || n.equals("mp regeneration") || n.equals("magic regeneration"))
			{
				return 6;
			}
			return n.startsWith("magic ") || n.equals("mental shield") ? 4 : 1;
		}
		if (bow)
		{
			return switch (n)
			{
				case "cheap shot" -> 10;
				case "focus" -> 9;
				case "guidance" -> 8;
				case "quick recovery" -> 6;
				case "critical bleed", "critical poison", "evasion" -> 5;
				default -> 2;
			};
		}
		return switch (n)
		{
			case "haste", "rsk. haste" -> 10;
			case "focus", "rsk. focus" -> dagger ? 10 : 9;
			case "critical damage", "back blow" -> dagger ? 9 : 8;
			case "health" -> 7;
			case "guidance", "anger", "critical anger" -> 6;
			case "towering blow", "wide blow", "hp drain", "critical drain" -> 5;
			case "evasion", "rsk. evasion", "light", "critical stun", "critical bleed", "critical poison" -> 4;
			default -> 2;
		};
	}

	/** Panel / log: the goal of every bot that has one. */
	static Map<String, Integer> stickyGoals()
	{
		return new HashMap<>(STICKY);
	}
}
