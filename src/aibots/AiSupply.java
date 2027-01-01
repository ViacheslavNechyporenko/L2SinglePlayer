/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 05.12 (user quiz 05.12, rounds 1-3): rational restock of the consumables. Nothing is free and nobody has a discount any more -
 * the GM shop sells the consumables at the reference price (bots and players alike), a merchant at his own price, the Market lot when
 * cheaper. How much: the stock is hours of the bot's OWN measured use (the meter) - 2 to 12 hours, the cheaper the consumables against
 * its own income the longer; never more than the need, whatever the bank holds. When: topped up on any trip below a third of the
 * stock; a trip of its own only for the weapon shots / arrows, HP potions, the pet's supplies and the reagents of its attack skills
 * below an eighth (at least 10 minutes of use) - and never during a raid, an event, the festival or while it helps a player (callers).
 * In a party it asks the party and the clan first (sold at the reference price or given), then goes by Scroll of Escape and comes back.
 * Every such choice is a {@link Decision} with the code's answer; {@link #director} is the seat of a model later (null - the code).
 * Logic file: no core calls - the bag counts of AiBrain.Snapshot, prices of AiKb / AiData; the party, the clan and the Market -
 * AiSupplyShare (Core 06.12: split out, the file limit).
 * User 25.12 ("a party - for an hour of farm without a stop at least"): one rule for a party of the bots - {@link #shortOf}: an hour of
 * every consumable the fight depends on to join, below 15 minutes it asks its own, below 10 it leaves for town with the return ticket.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.ToIntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;


final class AiSupply
{
	private static final Logger LOGGER = Logger.getLogger(AiSupply.class.getName());

	/** What a consumable is for - the budget pays the groups in this order. */
	enum Group
	{
		/** HP potions - survival: may start a trip, the bank pays their first hour. */
		HP("банки HP", true, true),
		/** The weapon's shots and the bow's arrows - the damage: may start a trip, the bank pays their first hour. */
		MAIN("заряды и стрелы", true, true),
		/** The pet's shots and the summon / cubic crystals - a summoner's weapon: may start a trip, the bank pays their first hour. */
		PET("припасы пета", true, true),
		/** Reagents of the attack and heal skills (Cursed Bone, Energy Stone, the ore of Aura Flash / Major Heal) - may start a trip. */
		FIGHT("реагенты атаки", true, false),
		/** CP potions - PvP only: topped up along the way. */
		CP("банки CP", false, false),
		/** Reagents of the buffs (the ore of Greater Might, chants, prophecies) - topped up along the way. */
		BUFF("руда бафов", false, false);

		final String words;
		final boolean trip;
		final boolean bank;

		Group(String words, boolean trip, boolean bank)
		{
			this.words = words;
			this.trip = trip;
			this.bank = bank;
		}
	}

	/** A consumable of the bot: its group and the use per hour before the meter knows the bot. */
	record Use(Group group, double perHour)
	{
	}

	/** One consumable in the plan: the use per hour, the price, the stock, the thresholds, what the bag has, what to buy. */
	record Line(int itemId, Group group, double perHour, int price, int target, int topUpBelow, int tripBelow, int urgentBelow, int have, int buy)
	{
		Line withBuy(int n)
		{
			return new Line(itemId, group, perHour, price, target, topUpBelow, tripBelow, urgentBelow, have, n);
		}

		/** Minutes of use the bag holds. */
		int minutesLeft()
		{
			return perHour <= 0 ? Integer.MAX_VALUE : (int) Math.min(Integer.MAX_VALUE, (have * 60.0) / perHour);
		}
	}

	/** The consumables of a trip: what to buy, its cost and the part of it the warehouse pays, the hours of stock, the lines. */
	record Plan(Map<Integer, Integer> buy, long cost, long fromBank, double hours, double costPerHour, String why, List<Line> lines)
	{
		static final Plan NONE = new Plan(Map.of(), 0, 0, 0, 0, "", List.of());
	}

	/**
	 * What the meter knows of the bot: use per hour by item, income per hour (below 0 - not known yet). Core 07.12 (user quiz 07.12):
	 * {@code unsold} - the items a trip could not buy anywhere (no town sells them, no money for the road, the road failed): for
	 * {@value #UNSOLD_PAUSE_MS} ms they start no trip of their own and are not urgent ({@link #needed}); bought along the way still.
	 */
	record Rates(Map<Integer, Double> perHour, double income, Set<Integer> unsold, long allowance)
	{
		static final Rates NONE = new Rates(Map.of(), -1);

		Rates(Map<Integer, Double> perHour, double income)
		{
			this(perHour, income, Set.of());
		}

		/** ADR-1011: no allowance is counted (AiThrift.FREE) - the harnesses, the copies of AiShotKit.tripRates keep their own. */
		Rates(Map<Integer, Double> perHour, double income, Set<Integer> unsold)
		{
			this(perHour, income, unsold, AiThrift.FREE);
		}

		double of(int itemId, double fallback)
		{
			final Double r = perHour.get(itemId);
			return r == null ? fallback : r;
		}
	}

	/** A choice the code made and a model may make later: the options in words, the code's answer, the facts it rests on. */
	record Decision(String bot, String topic, List<String> options, int byCode, String facts)
	{
	}

	/**
	 * The seat of a model (STATUS "Директор ИИ: точки решений"): given a decision it returns the option, or -1 to keep the code's
	 * answer. Null - the code decides (05.12). It is called on the bot's own thread - a model must answer from a cache, never wait.
	 */
	static volatile ToIntFunction<Decision> director;

	// ---------------------------------------------------------------- numbers (java1.log 03.12 22:24 - 04.12 12:12, ~150 bots)

	/** Measured: median use of the bots that refilled at least twice in 14 h - soulshots D 1 351 / C 1 383 an hour. */
	static final double SOULSHOTS_PER_HOUR = 1_350;
	/** Measured: blessed spiritshots D 821 / C 744 an hour. */
	static final double SPIRITSHOTS_PER_HOUR = 800;
	/** Measured: Bone Arrow 5 761 / Fine Steel Arrow 6 285 an hour. */
	static final double ARROWS_PER_HOUR = 6_000;
	/** Measured: Greater Healing Potion 10 an hour (Healing Potion 8, Lesser 13). */
	static final double HP_POTIONS_PER_HOUR = 10;
	/** Measured: Greater CP Potion 26 an hour (PvP). */
	static final double CP_POTIONS_PER_HOUR = 26;
	/**
	 * Core 07.12b (agent's assumption, no measure yet): a mystic's mana potions an hour before the meter knows it - the potion is only for a
	 * fight it cannot leave at AiMana.REST_AT of MP (AiMana.POTIONS_PER_FIGHT at most), the meter measures the rest.
	 */
	static final double MANA_POTIONS_PER_HOUR = 2;
	/** Estimate (no measure - the bots did not buy reagents): an attack skill with a reagent is cast this often an hour at most... */
	static final double FIGHT_CASTS_PER_HOUR = 60;
	/** ...or a quarter of the times its reuse allows, whichever is less. */
	static final double FIGHT_REUSE_SHARE = 0.25;
	/** Estimate: a buff with a reagent is cast this often an hour (2-hour buffs on a party) - Core 06.12: never more often than its reuse allows. */
	static final double BUFF_CASTS_PER_HOUR = 6;
	/** Core 06.12: a summon with a reagent (a necromancer's corpse servant, a mass cubic) is cast this often an hour - again when it dies. */
	static final double SUMMONS_PER_HOUR = 2;
	/**
	 * Core 06.12 (user quiz 06.12: "Spirit Ore, Soul Ore and Energy Stones - at least 500, more when there is money, without overdoing it";
	 * 05.12 for Cursed Bone: 500-1 500 at x1): a stock of at least {@value #REAGENT_FLOOR}, up to three times that (12 h of stock), when
	 * the bag's share pays for it.
	 */
	static final int ENERGY_STONE = 5589;
	static final int CURSED_BONE = 2508;
	static final Set<Integer> FLOOR_REAGENTS = Set.of(AiBrain.SPIRIT_ORE, AiBrain.SOUL_ORE, ENERGY_STONE, CURSED_BONE);
	static final int REAGENT_FLOOR = 500;
	/**
	 * Core 06.12 (user quiz 06.12 on the holy water: "from a few to a couple of dozen by the rates and the money - see for yourself"): an
	 * item of {@value #EXPENSIVE_PRICE} adena or more (holy water, Phoenix Blood, Summoning Crystal, crystals B / A / S) is kept at
	 * {@value #EXPENSIVE_MIN}-{@value #EXPENSIVE_MAX} by the same hours, topped up along the way only - never a trip of its own.
	 */
	static final int EXPENSIVE_PRICE = 5_000;
	static final int EXPENSIVE_MIN = 3;
	static final int EXPENSIVE_MAX = 20;
	/**
	 * Core 06.12 (user quiz 06.12): the meter counts the hours of fighting only - a pause without a fight longer than
	 * {@value #FIGHT_GAP_MS} ms (a quest, the town, the road, AFK, stuck) is dropped whole; a longer gap between two ticks counts as
	 * {@value #TICK_GAP_MS} ms at most.
	 */
	static final long FIGHT_GAP_MS = 120_000;
	static final long TICK_GAP_MS = 15_000;
	/**
	 * Core 07.12 (user quiz 07.12): an item a trip could not buy (no town with a seller, no money for the road, the road failed) starts no
	 * trip of its own and is not urgent for this many ms - the 06-07.12 run: 362 trips for Healing Potion in 5.4 h, 287 of them empty.
	 */
	static final long UNSOLD_PAUSE_MS = 2 * 60 * 60_000L;
	/**
	 * Core 07.12 (user quiz 07.12: "the best of those sold here; below 20 - the lesser ones, as now"): the HP potions of
	 * {@link AiBrain#potionFor}, the weakest first - Lesser Healing, Healing, Greater Healing. The HP line of a bot counts them all
	 * together (the bot drinks any of them, AiBot), and a town without the potion of the bot's level sells it the best lower one.
	 */
	static final List<Integer> HP_POTIONS = List.of(AiBrain.potionFor(1), AiBrain.potionFor(AiBrain.GHP_LEVEL - 1), AiBrain.potionFor(AiBrain.GHP_LEVEL));

	/**
	 * ADR-0074 (owner quiz 16.12: "while the weapon is below the grade of the level - consumables for 2 hours instead of 12, the least of the CP
	 * potions"; 16.12: 310 million adena went on consumables, 106 of them on Greater CP Potions): the stock of every line is for the least hours
	 * (life.ini SupplyHoursMin, not below {@value #BEHIND_HOURS} - the HP potions and the shots are the hunt itself), the CP potions - an hour of
	 * the bot's use, {@value #BEHIND_CP} at most.
	 */
	static final double BEHIND_HOURS = 2;
	static final int BEHIND_CP = 20;

	/** Below a third of the stock - topped up on any trip; at least a third - not bought at all (the user: "not while there are a couple of thousand"). */
	static final int TOP_UP_DIVISOR = 3;
	/** Below an eighth of the stock (and at least {@value #TRIP_MIN_MINUTES} minutes of use) - a trip of its own (groups that may start one). */
	static final int TRIP_DIVISOR = 8;
	static final int TRIP_MIN_MINUTES = 10;
	/** Below this many minutes of use - urgent: the hourly limit of own trips does not hold. */
	static final int URGENT_MINUTES = 10;
	/** The warehouse pays only the first hour of HP potions, shots / arrows and the pet's supplies. */
	static final double BANK_HOURS = 1;
	/**
	 * User 25.12 (the run of 25.12: 287 of 789 parties were left because the consumables ran out): a bot joins a party of the bots with at
	 * least this many minutes of every consumable the fight depends on ({@link #depends})...
	 */
	static final int PARTY_STOCK_MIN = 60;
	/** ...in a party it asks its own below this many minutes... */
	static final int PARTY_ASK_MIN = 15;
	/** ...and leaves for town (the return ticket) below this many, never earlier: an eighth of 12 hours of stock is 90 minutes. */
	static final int PARTY_LEAVE_MIN = 10;
	/** Before a raid / siege / festival: topped up when below this share (%) of the stock. */
	static final int PREP_TOP_UP_PCT = 75;
	/** Meter: a window of use is measured after this many hours of fighting; older windows weigh {@code 1 - ALPHA}. */
	static final double WINDOW_HOURS = 0.5;
	static final double ALPHA = 0.5;

	private AiSupply()
	{
	}

	// ---------------------------------------------------------------- prices

	/** The reference price of an item (the Mana Potion - {@link AiBrain#MANA_PRICE}); at least 1. */
	static int price(int itemId)
	{
		if (itemId == AiBrain.MANA_POTION)
		{
			return AiBrain.MANA_PRICE;
		}
		final AiKb.Item it = AiKb.getItem(itemId);
		if ((it != null) && (it.price() > 0))
		{
			return it.price();
		}
		final AiData.Supply s = AiData.getSupply(itemId);
		return (s != null) && (s.price() > 0) ? s.price() : 1;
	}

	/** The item's name from the KB ("item N" if unknown). */
	static String name(int itemId)
	{
		final AiKb.Item it = AiKb.getItem(itemId);
		return it == null ? AiBrain.itemName(itemId) : it.name();
	}

	// ---------------------------------------------------------------- what the bot burns

	/**
	 * The consumables of the bot: the HP potion of its level, the CP potion from {@link AiBrain#GHP_LEVEL}, the weapon's shots, the bow's
	 * arrows, and what its skills and pet burn ({@link AiBrain.Snapshot#reagents}, read by AiSocial.reagents).
	 */
	static Map<Integer, Use> catalogue(AiBrain.Snapshot s)
	{
		return catalogue(s, false);
	}

	/**
	 * ADR-1011 (owner quiz 01.01.2027): a bot not dressed yet (AiThrift.on) has no line of mana potions and, a mystic, the plain spiritshots
	 * for the blessed ones. {@code prep} - the stock before a raid / siege / festival: as a dressed one.
	 */
	static Map<Integer, Use> catalogue(AiBrain.Snapshot s, boolean prep)
	{
		final boolean thrift = !prep && AiThrift.on(s);
		final Map<Integer, Use> out = new LinkedHashMap<>();
		out.put(AiBrain.potionFor(s.level()), new Use(Group.HP, HP_POTIONS_PER_HOUR));
		if (s.level() >= AiBrain.GHP_LEVEL)
		{
			out.put(AiBrain.CP_POTION, new Use(Group.CP, CP_POTIONS_PER_HOUR));
		}
		if (s.profile() != null)
		{
			out.put(AiThrift.shot(s, prep), new Use(Group.MAIN, s.profile().mage() ? SPIRITSHOTS_PER_HOUR : SOULSHOTS_PER_HOUR));
			if (s.profile().mage() && !thrift)
			{
				// Core 07.12b (user quiz 07.12): the mana potions of a mystic - an ordinary line by its own use, topped up along the way only
				// like the CP potions (no trip of its own, the bank does not pay); drunk little - the rest at AiMana.REST_AT is the way.
				out.put(AiBrain.MANA_POTION, new Use(Group.CP, MANA_POTIONS_PER_HOUR));
			}
		}
		if (s.bow())
		{
			out.put(AiBrain.arrowFor(s.weaponGrade()), new Use(Group.MAIN, ARROWS_PER_HOUR));
		}
		for (Map.Entry<Integer, Use> e : s.reagents().entrySet())
		{
			out.merge(e.getKey(), e.getValue(), AiSupply::stronger);
		}
		return out;
	}

	/** Two uses of one item (a skill and the pet): the more important group, the sum of the uses. */
	static Use stronger(Use a, Use b)
	{
		return new Use(a.group().ordinal() <= b.group().ordinal() ? a.group() : b.group(), a.perHour() + b.perHour());
	}

	/** Use per hour of a skill's reagent before the meter knows it: {@code count} a cast, casts an hour by its kind and reuse. */
	static double skillUse(int count, boolean buff, int reuseMs)
	{
		if (buff)
		{
			return count * (reuseMs > 0 ? Math.min(BUFF_CASTS_PER_HOUR, 3_600_000.0 / reuseMs) : BUFF_CASTS_PER_HOUR); // Core 06.12: Salvation - once an hour.
		}
		final double byReuse = reuseMs > 0 ? (FIGHT_REUSE_SHARE * 3_600_000.0) / reuseMs : FIGHT_CASTS_PER_HOUR;
		return count * Math.min(FIGHT_CASTS_PER_HOUR, byReuse);
	}

	/** Core 06.12: the use of a summon with a reagent - {@value #SUMMONS_PER_HOUR} summons an hour, not an attack of every minute. */
	static double summonUse(int count)
	{
		return count * SUMMONS_PER_HOUR;
	}

	/**
	 * What the bag holds of a consumable: the weapon's shots count the beginner ones (No grade) and a mage's plain spiritshots of the grade;
	 * Core 07.12 (user quiz 07.12): the HP potion of the level counts every HP potion of the bag ({@link #HP_POTIONS}).
	 */
	static int have(AiBrain.Snapshot s, int itemId)
	{
		if (itemId == AiBrain.potionFor(s.level()))
		{
			return count(s.bag(), itemId);
		}
		int n = s.bag().getOrDefault(itemId, 0);
		// ADR-1011: the line of a thrifty mystic is the plain spiritshots - the blessed ones of the bag count for it as the plain for theirs.
		if ((s.profile() != null) && ((itemId == AiBrain.shotFor(s.profile(), s.weaponGrade())) || (s.profile().mage() && (itemId == AiBrain.plainSpiritshotFor(s.weaponGrade())))))
		{
			n = AiBrain.shotsHeld(s.bag(), s.profile(), s.weaponGrade());
			if (s.profile().mage())
			{
				n += s.bag().getOrDefault(AiBrain.plainSpiritshotFor(s.weaponGrade()), 0);
			}
		}
		return n;
	}

	/** Core 07.12: the count of one item in a bag - an HP potion counts every HP potion ({@link #HP_POTIONS}); the meter counts so too. */
	static int count(Map<Integer, Integer> bag, int itemId)
	{
		if (!HP_POTIONS.contains(itemId))
		{
			return bag.getOrDefault(itemId, 0);
		}
		long n = 0;
		for (int id : HP_POTIONS)
		{
			n += bag.getOrDefault(id, 0);
		}
		return (int) Math.min(Integer.MAX_VALUE, n);
	}

	/**
	 * Core 07.12 (review 07.12): the ids an "unsold" pause covers - an HP potion pauses the whole HP line ({@link #HP_POTIONS}: the
	 * stand-in Lesser Healing not bought pauses the line of the level, Healing), any other item itself.
	 */
	static Set<Integer> pauseIds(int itemId)
	{
		return HP_POTIONS.contains(itemId) ? Set.copyOf(HP_POTIONS) : Set.of(itemId);
	}

	/**
	 * Core 07.12 (user quiz 07.12: "the best of those sold here"): what to buy instead of {@code itemId} in a town - the item itself when
	 * sold here; an HP potion nobody here sells - the best lower HP potion sold here (a village sells a bot of 20-39 Lesser Healing
	 * instead of Healing), never a stronger one. @return the item to buy, or -1 - nothing of it is sold here
	 */
	static int hpStandIn(int itemId, IntPredicate soldHere)
	{
		if (soldHere.test(itemId))
		{
			return itemId;
		}
		for (int i = HP_POTIONS.indexOf(itemId) - 1; i >= 0; i--)
		{
			if (soldHere.test(HP_POTIONS.get(i)))
			{
				return HP_POTIONS.get(i);
			}
		}
		return -1;
	}

	// ---------------------------------------------------------------- how much

	/**
	 * Hours of stock: {@code base x income / cost} between {@code min} and {@code max} of life.ini (2 / 4 / 12) - a bot whose consumables
	 * cost a quarter of what it earns keeps 12 h (x100), half - 8 h, all of it - 4 h, more - 2 h (x1). Income not known yet - the base.
	 */
	static double hours(double costPerHour, double income)
	{
		final double min = AiLife.supplyHoursMin();
		final double max = Math.max(min, AiLife.supplyHoursMax());
		final double base = baseHours();
		if (costPerHour <= 0)
		{
			return max;
		}
		if (income < 0)
		{
			return base;
		}
		return Math.max(min, Math.min(max, (base * income) / costPerHour));
	}

	/** ADR-0074: the hours of stock of this bot - {@link #hours}, cut to the least ones while its weapon is {@code behind} (AiGearDeal.weaponBehind). */
	static double hours(double costPerHour, double income, boolean behind)
	{
		final double h = hours(costPerHour, income);
		return behind ? Math.min(h, Math.max(BEHIND_HOURS, AiLife.supplyHoursMin())) : h;
	}

	/** The base of the hours of stock (life.ini SupplyHoursBase within Min..Max). */
	static double baseHours()
	{
		final double min = AiLife.supplyHoursMin();
		return Math.max(min, Math.min(Math.max(min, AiLife.supplyHoursMax()), AiLife.supplyHoursBase()));
	}

	/**
	 * The stock of one item: its use for the hours. Core 06.12 (user quiz 06.12): the cheap reagents at least {@value #REAGENT_FLOOR}
	 * (x hours / base: 500 for a poor bot, up to 1 500 for a rich one) - before the first measure only that (the estimate of a skill used
	 * now and then, Banish Undead, would buy 1 800 Soul Ore blind); the expensive ones {@value #EXPENSIVE_MIN}-{@value #EXPENSIVE_MAX} by
	 * the measured use, {@value #EXPENSIVE_MIN} before it. {@code measured} - the use comes from the meter, not the estimate.
	 */
	static int stock(int itemId, double perHour, double hours, boolean measured)
	{
		if (price(itemId) >= EXPENSIVE_PRICE)
		{
			return measured ? (int) Math.max(EXPENSIVE_MIN, Math.min(EXPENSIVE_MAX, Math.ceil(perHour * hours))) : EXPENSIVE_MIN;
		}
		if (FLOOR_REAGENTS.contains(itemId))
		{
			final int floor = nice(REAGENT_FLOOR * Math.max(1, hours / baseHours()));
			return measured ? Math.max(floor, nice(perHour * hours)) : floor;
		}
		return nice(perHour * hours);
	}

	/** A round stock: up to 100 by 10, to 1 000 by 50, to 10 000 by 100, more by 500; at least 1. */
	static int nice(double n)
	{
		if (n <= 1)
		{
			return 1;
		}
		final int step = n < 100 ? 10 : n < 1_000 ? 50 : n < 10_000 ? 100 : 500;
		return (int) Math.min(Integer.MAX_VALUE, ((long) Math.ceil(n / step)) * step);
	}

	/** The lines of the bot: stock, thresholds and what the bag has, nothing bought yet. */
	static List<Line> lines(AiBrain.Snapshot s, Rates r)
	{
		return lines(s, r, false);
	}

	/** @param prep before a raid / siege / festival: 2 hours while the weapon is behind too, but the CP potions are not cut to the least (ADR-0074, review 16.12) */
	private static List<Line> lines(AiBrain.Snapshot s, Rates r, boolean prep)
	{
		final Map<Integer, Use> uses = catalogue(s, prep);
		double cost = 0;
		final Map<Integer, Double> rate = new LinkedHashMap<>();
		final int plain = (s.profile() != null) && s.profile().mage() ? AiBrain.plainSpiritshotFor(s.weaponGrade()) : -1;
		for (Map.Entry<Integer, Use> e : uses.entrySet())
		{
			// ADR-1011: the plain spiritshots not measured yet go by the measured use of the blessed ones - the same casts.
			final double before = e.getKey() == plain ? r.of(AiBrain.shotFor(s.profile(), s.weaponGrade()), e.getValue().perHour()) : e.getValue().perHour();
			final double perHour = Math.max(0, r.of(e.getKey(), before));
			rate.put(e.getKey(), perHour);
			cost += perHour * price(e.getKey());
		}
		final boolean behind = AiGearDeal.weaponBehind(s); // ADR-0074 (owner quiz 16.12): the weapon first.
		final double h = hours(cost, r.income(), behind);
		final List<Line> out = new ArrayList<>();
		for (Map.Entry<Integer, Use> e : uses.entrySet())
		{
			final int id = e.getKey();
			final double perHour = rate.get(id);
			if (perHour <= 0)
			{
				continue; // The meter saw no use - nothing to keep.
			}
			final int full = stock(id, perHour, h, r.perHour().containsKey(id));
			final int target = behind && !prep && (id == AiBrain.CP_POTION) ? Math.min(full, Math.max(1, (int) Math.min(BEHIND_CP, Math.ceil(perHour)))) : full; // ADR-0074.
			final int topUp = Math.max(1, (int) Math.ceil(target / (double) TOP_UP_DIVISOR));
			// Core 06.12: an expensive item never starts a trip of its own (holy water for a Cleanse) - along the way only.
			final int trip = price(id) >= EXPENSIVE_PRICE ? 0 : Math.min(topUp, Math.max((int) Math.ceil(target / (double) TRIP_DIVISOR), (int) Math.ceil((perHour * TRIP_MIN_MINUTES) / 60.0)));
			final int urgent = Math.min(trip, (int) Math.ceil((perHour * URGENT_MINUTES) / 60.0));
			out.add(new Line(id, e.getValue().group(), perHour, price(id), target, topUp, trip, urgent, have(s, id), 0));
		}
		out.sort((a, b) -> a.group().ordinal() - b.group().ordinal());
		return out;
	}

	/**
	 * The consumables of a trip. {@code cash} - the bag's adena free to spend (after the road and the debts), {@code bank} - the warehouse's.
	 * First the first hour of HP potions, shots / arrows and the pet's supplies (from the bag, what it lacks from the bank); then the
	 * rest of every line up to its stock, by the order of the groups, from at most {@code SupplySharePercent} (50) % of the bag. A line
	 * at a third of its stock or more is not bought ({@code prep}: below {@value #PREP_TOP_UP_PCT} % - before a raid / siege / festival).
	 * User 25.12 ("an hour of farm"): a line of {@link #depends} below an hour of use is bought too (a third of 2 hours is 40 minutes), and
	 * when the money pays an hour of all of them, the attack reagents get theirs before the share of the bag is counted.
	 */
	static Plan plan(AiBrain.Snapshot s, Rates r, long cash, long bank, boolean prep)
	{
		final List<Line> lines = lines(s, r, prep);
		if (lines.isEmpty())
		{
			return Plan.NONE;
		}
		double costPerHour = 0;
		for (Line l : lines)
		{
			costPerHour += l.perHour() * l.price();
		}
		final double h = hours(costPerHour, r.income(), AiGearDeal.weaponBehind(s));
		final Map<Integer, Integer> want = new LinkedHashMap<>();
		for (Line l : lines)
		{
			final boolean low = (prep ? ((l.have() * 100L) < ((long) l.target() * PREP_TOP_UP_PCT)) : (l.have() < l.topUpBelow())) || (depends(l) && !lasts(l, PARTY_STOCK_MIN));
			if (low && (l.target() > l.have()))
			{
				want.put(l.itemId(), l.target() - l.have());
			}
		}
		final Map<Integer, Integer> buy = new LinkedHashMap<>();
		long cashLeft = Math.max(0, cash);
		long bankLeft = Math.max(0, bank);
		long fromBank = 0;
		long cost = 0;
		// ADR-1011 (owner quiz 01.01.2027: "half of the income"): a bot not dressed yet pays the shots, the pet's supplies, the attack
		// reagents and the CP potions from its allowance only (AiThrift); the HP potions and the ore of the buffs as ever.
		final long allowance = AiThrift.allowance(s, r, prep);
		long allowLeft = allowance < 0 ? Long.MAX_VALUE : allowance;
		final boolean hourPaid = lack(lines, Set.of(), cash, bank, PARTY_STOCK_MIN) == 0; // User 25.12.
		// 1. The first hour of the groups the bank pays (user 25.12: and of the attack reagents from the bag, when it pays an hour of all).
		for (Line l : lines)
		{
			final int w = want.getOrDefault(l.itemId(), 0);
			if ((w <= 0) || !(l.group().bank || (hourPaid && depends(l))))
			{
				continue;
			}
			final int hour = Math.min(w, Math.max(0, (int) Math.ceil(l.perHour() * BANK_HOURS) - l.have()));
			final boolean capped = AiThrift.capped(l.group());
			int n = (int) Math.min(hour, Math.min(capped ? allowLeft : Long.MAX_VALUE, cashLeft + (l.group().bank ? bankLeft : 0)) / l.price());
			if (n <= 0)
			{
				continue;
			}
			final long pay = (long) n * l.price();
			allowLeft -= capped ? pay : 0;
			final long fromCash = Math.min(cashLeft, pay);
			cashLeft -= fromCash;
			bankLeft -= pay - fromCash;
			fromBank += pay - fromCash;
			cost += pay;
			buy.merge(l.itemId(), n, Integer::sum);
			want.put(l.itemId(), w - n);
		}
		// 2. The rest up to the stock from the share of the bag (the first hour counts against it).
		long share = Math.max(0, ((Math.max(0, cash) * AiLife.supplySharePercent()) / 100) - (Math.max(0, cash) - cashLeft));
		for (Line l : lines)
		{
			final int w = want.getOrDefault(l.itemId(), 0);
			if (w <= 0)
			{
				continue;
			}
			final boolean capped = AiThrift.capped(l.group());
			final int n = (int) Math.min(w, Math.min(capped ? allowLeft : Long.MAX_VALUE, Math.min(share, cashLeft)) / l.price());
			if (n <= 0)
			{
				continue;
			}
			final long pay = (long) n * l.price();
			allowLeft -= capped ? pay : 0;
			share -= pay;
			cashLeft -= pay;
			cost += pay;
			buy.merge(l.itemId(), n, Integer::sum);
		}
		final StringBuilder why = new StringBuilder();
		final List<Line> out = new ArrayList<>();
		for (Line l : lines)
		{
			final int n = buy.getOrDefault(l.itemId(), 0);
			out.add(l.withBuy(n));
			if (n > 0)
			{
				why.append(why.length() == 0 ? "" : " ").append(name(l.itemId())).append(" x").append(n).append(" (").append(l.price()).append(" each, stock ").append(l.target()).append(')');
			}
		}
		if (why.length() > 0)
		{
			why.append(String.format(Locale.ROOT, " [supplies %.1f h, %d adena/h%s%s]", h, Math.round(costPerHour), r.income() < 0 ? "" : ", income " + Math.round(r.income()) + "/h", allowance < 0 ? "" : ", thrift " + allowance));
		}
		return new Plan(buy, cost, fromBank, h, costPerHour, why.toString(), out);
	}

	/**
	 * A consumable that needs a trip of its own: the line below its trip threshold that runs out first, in a group that may start a
	 * trip, and the bag (with the bank for the groups it pays) can buy at least {@value #TRIP_MIN_MINUTES} minutes of it; null - none.
	 */
	static Line needed(AiBrain.Snapshot s, Rates r, long cash, long bank)
	{
		return worst(s, r, cash, bank, Line::tripBelow);
	}

	/**
	 * User 25.12: what makes a bot leave its party for town - as {@link #needed}, but below {@value #PARTY_LEAVE_MIN} minutes of use only,
	 * whatever the stock is ({@link Line#tripBelow} of a big one is an hour and a half); null - it stays.
	 */
	static Line leavesFor(AiBrain.Snapshot s, Rates r, long cash, long bank)
	{
		return worst(s, r, cash, bank, l -> depends(l) ? forMinutes(l, PARTY_LEAVE_MIN) : 0);
	}

	private static Line worst(AiBrain.Snapshot s, Rates r, long cash, long bank, ToIntFunction<Line> below)
	{
		Line worst = null;
		final List<Line> lines = lines(s, r);
		final Set<Integer> paused = paused(s, r, lines);
		for (Line l : lines)
		{
			if (!l.group().trip || (l.have() >= below.applyAsInt(l)) || paused.contains(l.itemId()))
			{
				continue; // Core 07.12: an item no town sold lately starts no trip (Rates.unsold); ADR-1011: nor one the thrift does not pay.
			}
			final long minimum = (long) Math.ceil((l.perHour() * TRIP_MIN_MINUTES) / 60.0) * l.price();
			if ((Math.max(0, cash) + (l.group().bank ? Math.max(0, bank) : 0)) < minimum)
			{
				continue; // No money for it - the trip would buy nothing.
			}
			if ((worst == null) || (l.minutesLeft() < worst.minutesLeft()))
			{
				worst = l;
			}
		}
		return worst;
	}

	// ---------------------------------------------------------------- an hour of farm (user 25.12)

	/** The fight depends on it: a group that may start a trip (HP potions, shots / arrows, the pet, attack reagents), not an expensive item. */
	static boolean depends(Line l)
	{
		return l.group().trip && (l.price() < EXPENSIVE_PRICE);
	}

	/** Its use for so many minutes of fighting, never more than its stock (a reagent before the first measure). */
	static int forMinutes(Line l, int minutes)
	{
		return (int) Math.min(l.target(), Math.ceil((l.perHour() * minutes) / 60.0));
	}

	/** The bag holds enough of the line for so many minutes of fighting. */
	static boolean lasts(Line l, int minutes)
	{
		return l.have() >= forMinutes(l, minutes);
	}

	/**
	 * The one rule "enough for so many minutes of fighting": the line of {@link #depends} that is not and runs out first, null - enough of
	 * all. Whether the bag can pay is not asked ({@link #lack}). An item no town sold lately (Rates.unsold) is not looked at: neither a trip
	 * nor a loan brings it.
	 */
	static Line shortOf(AiBrain.Snapshot s, Rates r, int minutes)
	{
		Line worst = null;
		final List<Line> lines = lines(s, r);
		final Set<Integer> paused = paused(s, r, lines);
		for (Line l : lines)
		{
			if (depends(l) && !lasts(l, minutes) && !paused.contains(l.itemId()) && ((worst == null) || (l.minutesLeft() < worst.minutesLeft())))
			{
				worst = l;
			}
		}
		return worst;
	}

	/** Adena missing to so many minutes of every line of {@link #depends}: the bag after the road and the debts, the bank for its groups. */
	static long lack(AiBrain.Snapshot s, Rates r, int minutes)
	{
		final List<Line> lines = lines(s, r);
		return lack(lines, paused(s, r, lines), Math.max(0, s.adena() - s.travelReserve()), s.bank(), minutes);
	}

	/** ADR-1011: the adena of a trip's list that goes off the allowance of a thrifty bot (AiTrip -> Meter.paid); 0 - nothing is counted. */
	static long thriftCost(AiBrain.Snapshot s, Rates r, Map<Integer, Integer> buy)
	{
		long cost = 0;
		if (AiThrift.allowance(s, r, false) >= 0)
		{
			for (Line l : lines(s, r))
			{
				cost += AiThrift.capped(l.group()) ? (long) buy.getOrDefault(l.itemId(), 0) * l.price() : 0;
			}
		}
		return cost;
	}

	/**
	 * The items that start no trip, are not urgent and hold nobody out of a party now: those no town sold lately (Rates.unsold) and,
	 * ADR-1011, the lines of a thrifty bot (AiThrift.on) whose hour of use its allowance does not pay - it hunts without them until the
	 * income of its fights pays them (bought along the way within the allowance, {@link #plan}).
	 */
	static Set<Integer> paused(AiBrain.Snapshot s, Rates r, List<Line> lines)
	{
		final long allowance = AiThrift.allowance(s, r, false);
		if (allowance < 0)
		{
			return r.unsold();
		}
		final Set<Integer> out = new HashSet<>(r.unsold());
		for (Line l : lines)
		{
			if (AiThrift.capped(l.group()) && (((long) Math.ceil(l.perHour()) * l.price()) > allowance))
			{
				out.add(l.itemId());
			}
		}
		return out;
	}

	private static long lack(List<Line> lines, Set<Integer> unsold, long cash, long bank, int minutes)
	{
		long cashLeft = Math.max(0, cash);
		long bankLeft = Math.max(0, bank);
		long lack = 0;
		for (Line l : lines) // In the order of the groups, as the plan pays.
		{
			if (!depends(l) || lasts(l, minutes) || unsold.contains(l.itemId()))
			{
				continue;
			}
			long pay = (long) (forMinutes(l, minutes) - l.have()) * l.price();
			final long fromCash = Math.min(cashLeft, pay);
			cashLeft -= fromCash;
			pay -= fromCash;
			if (l.group().bank)
			{
				final long fromBank = Math.min(bankLeft, pay);
				bankLeft -= fromBank;
				pay -= fromBank;
			}
			lack += pay;
		}
		return lack;
	}

	/** What the bag lacks to so many minutes of every line of {@link #depends}, in adena (Integer.MAX_VALUE minutes - to the full stock). */
	static long cost(AiBrain.Snapshot s, Rates r, int minutes)
	{
		long cost = 0;
		final List<Line> lines = lines(s, r);
		final Set<Integer> paused = paused(s, r, lines);
		for (Line l : lines)
		{
			cost += depends(l) && !lasts(l, minutes) && !paused.contains(l.itemId()) ? (long) (forMinutes(l, minutes) - l.have()) * l.price() : 0;
		}
		return cost;
	}

	/** The reason of a trip of its own in words (AiBrain.tripNeed), or null. */
	static String need(AiBrain.Snapshot s, Rates r, long cash, long bank)
	{
		final Line l = needed(s, r, cash, bank);
		return l == null ? null : words(l);
	}

	/** "Cursed Bone осталось 120 (~25 мин)". */
	static String words(Line l)
	{
		return name(l.itemId()) + " осталось " + l.have() + " (~" + l.minutesLeft() + " мин)";
	}

	/** Less than {@value #URGENT_MINUTES} minutes of a line that may start a trip (and money for it) - the hourly limit does not hold. */
	static boolean urgent(AiBrain.Snapshot s, Rates r, long cash, long bank)
	{
		final Line l = needed(s, r, cash, bank);
		return (l != null) && (l.have() < l.urgentBelow());
	}

	/** Core 05.12: the stock the bot keeps of one item for itself (AiShots sells only above it) - before the meter, the base hours. */
	static int reserve(int itemId, double perHour)
	{
		return nice(perHour * AiLife.supplyHoursBase());
	}

	// ---------------------------------------------------------------- the decision point

	/** The option chosen: the director's when it answers with a valid one, else the code's; logged as SUPPLY DECISION. */
	static int decide(AiBot bot, Decision d)
	{
		int pick = d.byCode();
		final ToIntFunction<Decision> f = director;
		if (f != null)
		{
			try
			{
				final int x = f.applyAsInt(d);
				if ((x >= 0) && (x < d.options().size()))
				{
					pick = x;
				}
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "AiSupply: the director failed on " + d.topic() + " of " + d.bot() + ": " + e.getMessage());
			}
		}
		if ((bot != null) && AiDebugLog.on(bot.getName()))
		{
			final List<String> opts = new ArrayList<>();
			for (int i = 0; i < d.options().size(); i++)
			{
				opts.add((i == pick ? "*" : "") + (i + 1) + ") " + d.options().get(i));
			}
			AiDebugLog.log(bot.getName(), "SUPPLY", "SUPPLY DECISION " + d.topic() + ": " + String.join(" ", opts) + (pick == d.byCode() ? " (code)" : " (director)") + " - " + d.facts());
		}
		return pick;
	}

	// ---------------------------------------------------------------- the meter

	/**
	 * Use per hour of every consumable of one bot and its income per hour, measured in the field: the bag is marked at the end of a
	 * trip; a check after {@value #WINDOW_HOURS} h of fighting or more (Core 06.12, user quiz 06.12: {@link #tick} counts only the
	 * fights and the pauses between them up to {@value #FIGHT_GAP_MS} ms) counts what each tracked item lost (a rise - loot, a gift - only
	 * moves the mark; none at the mark - it could not be used, the window says nothing; run out - the use was at least that) and the
	 * adena it gained, folds them in ({@value #ALPHA} new, the rest old) and marks again. Kept in memory: a restart starts from the defaults.
	 */
	static final class Meter
	{
		private final Map<Integer, Double> _rate = new HashMap<>();
		private final Map<Integer, Integer> _mark = new HashMap<>();
		private long _markAt;
		private long _markAdena = -1;
		private double _income = -1;
		/** ADR-1011: the fight time (ms) the thrift's allowance is counted from (AiThrift.allowance), the bot is where nothing is counted. */
		private double _thriftMs = AiThrift.START_HOURS * 3_600_000.0;
		private boolean _lavish;
		/** Core 06.12: the time of fighting since the mark, the pause going on now, the last tick, a fight seen since the mark. */
		private long _fightMs;
		private long _pauseMs;
		private long _tickAt;
		private boolean _fought;
		/** Core 07.12: item -> the time (ms) until which it starts no trip of its own (not sold to the bot on a trip). */
		private final Map<Integer, Long> _unsold = new HashMap<>();

		/**
		 * Every bot tick (AiBot, 3 s): a tick in a fight counts; the ticks without one are held as a pause and count only when the next
		 * fight comes within {@value #FIGHT_GAP_MS} ms (from one monster to the next - hunting; longer - a quest, the town, AFK, stuck).
		 */
		synchronized void tick(long now, boolean fighting)
		{
			final long dt = _tickAt <= 0 ? 0 : Math.max(0, Math.min(now - _tickAt, TICK_GAP_MS));
			_tickAt = now;
			if (fighting)
			{
				if (_fought && (_pauseMs <= FIGHT_GAP_MS))
				{
					_fightMs += _pauseMs;
				}
				_pauseMs = 0;
				_fightMs += dt;
				_thriftMs = Math.min(AiThrift.MAX_HOURS * 3_600_000.0, _thriftMs + dt);
				_fought = true;
			}
			else if (_fought)
			{
				_pauseMs += dt;
			}
		}

		/** Hours of fighting since the mark. */
		synchronized double fightHours()
		{
			return _fightMs / 3_600_000.0;
		}

		/** Not marked yet, or a window of fighting is full - time for {@link #observe}. */
		synchronized boolean due()
		{
			return (_markAt <= 0) || (fightHours() >= WINDOW_HOURS);
		}

		synchronized Rates rates()
		{
			return rates(System.currentTimeMillis());
		}

		/** The rates and, Core 07.12, the items not sold to the bot lately ({@link #unsold(int, long)}) that are still paused at {@code now}. */
		synchronized Rates rates(long now)
		{
			_unsold.values().removeIf(until -> until <= now);
			return new Rates(Map.copyOf(_rate), _income, Set.copyOf(_unsold.keySet()), _lavish ? AiThrift.FREE : AiThrift.allowance(_income, _thriftMs / 3_600_000.0, AiLife.thriftSharePercent()));
		}

		/** ADR-1011 (owner quiz 01.01.2027: "raid, siege, PvP, catacombs"): the bot is where the thrift counts nothing (AiBot, every tick). */
		synchronized void lavish(boolean on)
		{
			_lavish = on;
		}

		synchronized boolean lavish()
		{
			return _lavish;
		}

		/** ADR-1011: a trip planned so much adena of the allowance (AiTrip) - the fight hours that earned it are spent. */
		synchronized void paid(long adena)
		{
			_thriftMs = Math.max(0, _thriftMs - (AiThrift.hoursPaid(adena, _income, AiLife.thriftSharePercent()) * 3_600_000.0));
		}

		/**
		 * Core 07.12 (user quiz 07.12): a trip could not buy the item anywhere - no trip of its own for it, no urgency, until {@code until}
		 * (ms; {@link #UNSOLD_PAUSE_MS} after the failure). Kept in memory only.
		 */
		synchronized void unsold(int itemId, long until)
		{
			for (int id : pauseIds(itemId))
			{
				_unsold.merge(id, until, Long::max);
			}
		}

		/** The bag after a trip (purchases done) - the start of a window. Core 07.12: an HP potion counts every HP potion ({@link #count}). */
		synchronized void mark(long now, Map<Integer, Integer> bag, Set<Integer> items, long adena)
		{
			_mark.clear();
			for (int id : items)
			{
				_mark.put(id, count(bag, id));
			}
			_markAt = now;
			_markAdena = adena;
			_fightMs = 0;
			_pauseMs = 0;
			_fought = false;
		}

		/** A check: the window is measured once it holds {@value #WINDOW_HOURS} h of fighting. @return a window was measured */
		synchronized boolean observe(long now, Map<Integer, Integer> bag, Set<Integer> items, long adena)
		{
			if (_markAt <= 0)
			{
				mark(now, bag, items, adena);
				return false;
			}
			final double h = fightHours();
			if (h < WINDOW_HOURS)
			{
				return false;
			}
			for (int id : items)
			{
				final Integer was = _mark.get(id);
				if ((was == null) || (was <= 0))
				{
					continue; // Tracked since this window only (a new grade), or none at the mark: it could not be used - says nothing (Core 06.12).
				}
				// Core 07.12: the HP line counts all HP potions - a bot drinking the Lesser Healing it bought instead of Healing (or a
				// Greater one first, AiBot) is the use of the line, not "none used" that would drop the line (lines: perHour <= 0).
				final int left = count(bag, id);
				final int used = was - left;
				if (used < 0)
				{
					continue; // More than at the mark: loot or a gift - this window says nothing of the use.
				}
				if (left <= 0)
				{
					final Double old = _rate.get(id); // Core 06.12: run out within the window - the use was at least this much.
					_rate.put(id, old == null ? used / h : Math.max(old, used / h));
					continue;
				}
				fold(_rate, id, used / h);
			}
			if (_markAdena >= 0)
			{
				final double earned = Math.max(0, adena - _markAdena) / h;
				_income = _income < 0 ? earned : ((_income * (1 - ALPHA)) + (earned * ALPHA));
			}
			mark(now, bag, items, adena);
			return true;
		}

		private static void fold(Map<Integer, Double> map, int id, double value)
		{
			final Double old = map.get(id);
			map.put(id, old == null ? value : ((old * (1 - ALPHA)) + (value * ALPHA)));
		}

		/** The measured use per hour of an item, or -1. */
		synchronized double rateOf(int itemId)
		{
			final Double r = _rate.get(itemId);
			return r == null ? -1 : r;
		}

		/** For the debug lines and the GM panel. */
		synchronized String describe()
		{
			final StringBuilder sb = new StringBuilder("income ").append(_income < 0 ? "?" : Math.round(_income) + "/h").append(String.format(Locale.ROOT, ", fighting %.2f h", fightHours()));
			for (Map.Entry<Integer, Double> e : _rate.entrySet())
			{
				sb.append(", ").append(name(e.getKey())).append(' ').append(Math.round(e.getValue())).append("/h");
			}
			return sb.toString();
		}
	}

	/** The item ids the meter of a bot follows: its catalogue. */
	static Set<Integer> tracked(AiBrain.Snapshot s)
	{
		final Set<Integer> out = new HashSet<>(catalogue(s).keySet());
		out.addAll(catalogue(s, true).keySet()); // ADR-1011: the blessed spiritshots and the mana potions of a thrifty bot stay measured.
		return out;
	}
}
