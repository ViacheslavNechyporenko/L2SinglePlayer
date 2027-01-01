/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * G1b (owner 14.12: "depending on the GM shop on or off they craft the gear or buy it in the GM shop; some D / C sets are sold by the
 * NPCs; when the GM shop has no such gear or it is dear - spoil, drop the recipe and the parts and craft it"; "dear" = "the prices compared
 * (+ the resources, recipes and parts on the Market)"): buy or craft a piece of the bot's plan below B - and where to buy it.
 * Logic (CLAUDE.md 2.3): no Mobius core API - the KB (AiData, AiKb), the GM shop switch (AiGmShop), the Market's lots (AiBazaar.lotsFor,
 * read only), the chain prices (AiCraftChain). The purchase itself is AiTripGear (AiSocial.buyFromNpc) and AiBazaarBot.buyGear (the Market).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntToLongFunction;

/**
 * Buy or craft (G1b): for a piece of grade NG - C the price of every open way - the GM shop, a merchant with a spawn in the world, a lot of
 * the Market, a craft (the missing leaves of its chain at their value, the Resource Crafter fees, the bot's craft fee; held items cost 0) -
 * and one way for it ({@link #decide}); one way a slot: a slot with a craft goal below B buys nothing ({@link #pickBuys}), a slot whose
 * first piece of the plan is bought gets no craft goal ({@link #craftPieces}). B and up stay as before G1b: the craft goals of AiCraft.
 * ADR-0074 (owner quiz 16.12): "the weapon first" - {@link #weaponBehind} and what follows from it.
 * ADR-0076 (owner quiz 16.12: "the Luxury Shop - yes, and buy the missing crystals"): one more way for a C piece - the crystals the bot holds
 * and the missing ones for adena (AiMultisell.luxuryPrice), one such piece a trip; the rule of the craft is as it was.
 */
final class AiGearDeal
{
	/** The way a piece comes to the bot. */
	enum Way
	{
		/** The GM shop (open, it sells the piece). */
		BUY_GM,
		/** A merchant of a town (kb buylists, an NPC with a spawn in the world). */
		BUY_MERCHANT,
		/** ADR-0076: the Luxury Shop of Giran, for C and D crystals (AiTripGear.luxuryStep). */
		BUY_LUXURY,
		/** A lot of the Market (AiBazaarBot.buyGear takes it). */
		BUY_MARKET,
		/** A craft goal (AiCraft: the parts, the recipe, the crafters of Giran). */
		CRAFT,
		/** No way now. */
		NONE
	}

	/** "No price": the way is closed (0 is a price - a free line). */
	static final long NO_PRICE = -1;

	/**
	 * The prices of one piece by way, {@link #NO_PRICE} - not this way.
	 * @param gm the GM shop (the live price of its multisells, else the KB gmPrice)
	 * @param merchant the cheapest merchant with a spawn in the world
	 * @param market the cheapest adena lot of the Market the bot may take
	 * @param craft the missing leaves at their value + the Resource Crafter fees + the bot's craft fee (a piece of the plan with a recipe)
	 * @param luxury ADR-0076: the crystals the bot lacks for the Luxury Shop's exchange (AiMultisell.luxuryPrice; 0 - all its own)
	 */
	record Prices(long gm, long merchant, long market, long craft, long luxury)
	{
		/** Without the Luxury Shop. */
		Prices(long gm, long merchant, long market, long craft)
		{
			this(gm, merchant, market, craft, NO_PRICE);
		}
	}

	/** The way chosen and its price ({@link #NO_PRICE} with {@link Way#NONE}). */
	record Deal(Way way, long price)
	{
		static final Deal NONE = new Deal(Way.NONE, NO_PRICE);

		/** Bought in a town on a trip (AiTripGear): the GM shop, a merchant or the Luxury Shop. */
		boolean inTown()
		{
			return (way == Way.BUY_GM) || (way == Way.BUY_MERCHANT) || (way == Way.BUY_LUXURY);
		}

		/** Bought at all (the GM shop, a merchant, the Market). */
		boolean buys()
		{
			return inTown() || (way == Way.BUY_MARKET);
		}
	}

	/** The gear a trip buys (item ids, the slot order) and what it costs; {@code luxury} - the one of them exchanged in the Luxury Shop, 0 - none (ADR-0076). */
	record Buys(List<Integer> ids, int cost, int luxury)
	{
	}

	/** The live GM shop price of an item (-1 - not sold for adena / closed); a harness puts its own instead of the core's multisells. */
	static volatile IntToLongFunction gmLive = AiMultisell::gmPrice;

	/** ADR-0074: the cheapest town weapon of a grade by the weapon kinds of a role is remembered this long (ms) - the KB and the merchants change on a reload. */
	private static final long TOWN_WEAPON_MS = 5 * 60_000L;
	/** ADR-0074: kinds + grade + the GM shop open -> {price, remembered until (ms)}. */
	private static final Map<String, long[]> TOWN_WEAPONS = new ConcurrentHashMap<>();
	/** ADR-0074 (owner quiz 16.12: "goes to town at once and buys"): an own trip for the weapon at most once in this many ms (other trips - AiTrip.TRIP_MIN_INTERVAL_MS). */
	static final long WEAPON_TRIP_MS = 10 * 60_000L;

	/**
	 * ADR-0074 (second pass 16.12): what the Market must know of a bot whose weapon is behind - written by its trip check (AiTrip), so the Market
	 * builds no snapshot of its own.
	 * @param price the town price of the weapon it saves for, 0 - no town sells one
	 * @param hand the grade of the weapon it fights with ({@link #handGrade})
	 * @param at when it was written (ms)
	 */
	record Saving(long price, int hand, long at)
	{
	}

	/** ADR-0074: bot name -> its {@link Saving}; no entry - the weapon is not behind. */
	private static final Map<String, Saving> SAVING = new ConcurrentHashMap<>();
	/** ADR-0074: a {@link Saving} no trip check renewed this long (ms) says nothing (a bot that only follows a player, a deleted bot). */
	static final long SAVING_TTL_MS = 60 * 60_000L;
	/** ADR-0074 (lead 16.12): while it saves for the weapon, one deal on the Market costs at most this part of the weapon's price (as {@link #pickBuys}). */
	static final int SAVING_PART = 20;
	/** ADR-1011: while it saves for the D body piece, a slot beside the body takes a thing of at most this part of its price ({@link #waitsForBody}). */
	static final int BODY_PART = 20;
	/** ADR-0074 (review 16.12): a weapon of a lower grade on the way to the town one - of a higher grade than the hand's and at most this part of its price. */
	static final int STEP_PART = 4;
	/** ADR-0076: bot name -> until when (ms) the Luxury Shop is no way for it (a step that failed); memory only, every bot its own. */
	private static final Map<String, Long> LUXURY_OFF = new ConcurrentHashMap<>();
	/** ADR-0076: after a failed exchange the bot buys as before for this long (ms). */
	static final long LUXURY_OFF_MS = 2 * 60 * 60_000L;

	private AiGearDeal()
	{
	}

	// ---------------------------------------------------------------- the rule

	/**
	 * G1b, the rule (pure): the purchase - the cheapest open way (a tie: the GM shop, then a merchant, the Luxury Shop, the Market) - when the money
	 * pays for it and it is not dearer than the craft; else the craft when there is one; else the purchase all the same (the bot saves for it);
	 * nothing - {@link Deal#NONE}. ADR-0076: no saving for the Luxury Shop alone - a piece no shop sells for adena counts there only when the money
	 * pays for its crystals now (the GM shop closed: ~17 000 000 for a C weapon).
	 * @param money adena the bot may spend on gear (bag + bank - the road)
	 */
	static Deal decide(Prices p, long money)
	{
		Way buy = Way.NONE;
		long best = NO_PRICE;
		if (p.gm() >= 0)
		{
			buy = Way.BUY_GM;
			best = p.gm();
		}
		if ((p.merchant() >= 0) && ((best < 0) || (p.merchant() < best)))
		{
			buy = Way.BUY_MERCHANT;
			best = p.merchant();
		}
		if ((p.luxury() >= 0) && ((best < 0) ? (p.luxury() <= money) : (p.luxury() < best)))
		{
			buy = Way.BUY_LUXURY;
			best = p.luxury();
		}
		if ((p.market() >= 0) && ((best < 0) || (p.market() < best)))
		{
			buy = Way.BUY_MARKET;
			best = p.market();
		}
		if ((best >= 0) && (best <= money) && ((p.craft() < 0) || (best <= p.craft())))
		{
			return new Deal(buy, best);
		}
		if (p.craft() >= 0)
		{
			return new Deal(Way.CRAFT, p.craft());
		}
		return best >= 0 ? new Deal(buy, best) : Deal.NONE;
	}

	/**
	 * ADR-1011 (owner quiz 01.01.2027: "D is bought, crafted by occasion; what is sold they buy, the rest of the set - Brigandine - they
	 * craft"), the rule of a D piece (pure): crafted by {@code occasion} (the recipe and a key part are in hand); else bought where anybody
	 * sells it - the bot saves for it, the craft is no way; nobody sells it - crafted.
	 */
	static Deal decideD(Prices p, long money, boolean occasion)
	{
		if (occasion && (p.craft() >= 0))
		{
			return new Deal(Way.CRAFT, p.craft());
		}
		final Deal buy = decide(new Prices(p.gm(), p.merchant(), p.market(), NO_PRICE, p.luxury()), money);
		return (buy.way() != Way.NONE) || (p.craft() < 0) ? buy : new Deal(Way.CRAFT, p.craft());
	}

	/** ADR-1011: the bot holds the recipe of the piece and a key part of it (a trade good of the class "part") - the occasion of {@link #decideD}. */
	static boolean occasion(AiData.Gear g, AiBrain.Snapshot s)
	{
		for (int rid : g.recipes())
		{
			final AiData.Recipe r = AiData.getRecipe(rid);
			if ((r == null) || (r.recipeItem() <= 0) || (s.have(r.recipeItem()) <= 0))
			{
				continue;
			}
			for (int[] ing : r.ingredients())
			{
				final AiData.Good good = AiData.getGood(ing[0]);
				if ((good != null) && "part".equals(good.cls()) && (s.have(ing[0]) > 0))
				{
					return true;
				}
			}
		}
		return false;
	}

	/** ADR-1011 (pure): the body armor - the chest and the legs. */
	static boolean body(String slot)
	{
		return slot.equals("chest") || slot.equals("legs");
	}

	/**
	 * ADR-1011 (owner quiz 01.01.2027, "the body first + a piece meanwhile"; pure): while the bot saves {@code bodySaving} for the D piece of
	 * its body, a helmet, gloves, boots, a shield or a jewel is bought only up to 1/{@value #BODY_PART} of that price.
	 */
	static boolean waitsForBody(String slot, long price, long bodySaving)
	{
		return (bodySaving > 0) && !slot.equals("weapon") && !body(slot) && (price > (bodySaving / BODY_PART));
	}

	/** Adena the bot may spend on gear: the bag + the bank - the road reserve (not below 0). */
	static long means(AiBrain.Snapshot s)
	{
		return Math.max(0, ((long) s.adena() + s.bank()) - s.travelReserve());
	}

	/** The deal of a piece for the bot ({@code bot} - its name for the Market, {@code null} - none); B and up: {@link Deal#NONE} (not this rule). */
	static Deal deal(AiData.Gear g, AiBrain.Snapshot s, String bot)
	{
		if ((g == null) || (g.grade() >= AiCraft.GRADE_B))
		{
			return Deal.NONE;
		}
		if (g.slot().equals("weapon") && (g.grade() > handGrade(s)) && weaponNow(s) && (g.grade() == townWeaponGrade(s)) && (townPrice(g, s) >= 0) && (townPrice(g, s) <= weaponMoney(s)) && suits(s.profile(), g))
		{
			return townDeal(g, s, weaponMoney(s)); // ADR-0074 (owner quiz 16.12): the money is there - bought at once, whatever the craft or the Market costs.
		}
		final Prices p = prices(g, s, bot);
		if (g.grade() == AiCraft.CRAFT_FROM) // ADR-1011: D is bought; crafted by occasion, or what nobody sells.
		{
			return decideD(p.luxury() > slotMoney(g, s) ? new Prices(p.gm(), p.merchant(), p.market(), p.craft()) : p, means(s), occasion(g, s));
		}
		if (p.luxury() > slotMoney(g, s)) // ADR-0076 (second pass): a slot leaves the craft for the Luxury Shop only when its trip can buy the piece.
		{
			final Deal before = decide(new Prices(p.gm(), p.merchant(), p.market(), p.craft()), means(s));
			if (before.way() == Way.CRAFT)
			{
				return before;
			}
		}
		return decide(p, means(s));
	}

	/**
	 * ADR-0076: adena a trip surely has for this piece of a slot - half of the gear money (the consumables may take the rest) without the trip's
	 * reserve (1/5, at most 200 000 - AiBrain.planTrip), the slot's share of it; beside the weapon - of what it leaves, while the bot saves for it - 1/20 of its price ({@link #pickBuys}).
	 */
	private static long slotMoney(AiData.Gear g, AiBrain.Snapshot s)
	{
		final boolean beside = !g.slot().equals("weapon") && weaponToBuy(s);
		final long half = Math.max(0, means(s) - s.professionFund() - (beside ? weaponHold(s) : 0)) / 2;
		final long money = (half - Math.min(half / 5, 200_000)) / (AiBrain.planSet(s.profile(), g, s.level()) == 1 ? 1 : slotShare(g.slot(), shadowCovered(s)));
		return beside && !weaponNow(s) ? Math.min(money, weaponPrice(s, townWeaponGrade(s)) / 20) : money;
	}

	/** The share of the gear money one slot may take: 1 / this ({@link #pickBuys}; a part of the plan's set - all that is left). */
	private static int slotShare(String slot, boolean shadowCovered)
	{
		return slot.equals("weapon") ? (shadowCovered ? 3 : 1) : (slot.equals("chest") || slot.equals("legs")) ? 4 : 10;
	}

	/** Core 08.11: Shadow weapons of the grade the GM shop could sell cover the weapon slot for hours - the armor comes first. */
	private static boolean shadowCovered(AiBrain.Snapshot s)
	{
		return AiBrain.shadowHours(s.bag(), Math.min(AiBrain.gradeForLevel(s.level()), 2)) >= AiBrain.shadowCoverHours();
	}

	/** ADR-0076: the Luxury Shop's price of a piece for the bot; while its crystals are for the weapon (bought or saved for there), no other piece has one. */
	private static long luxuryPrice(AiData.Gear g, AiBrain.Snapshot s)
	{
		final long price = AiMultisell.luxuryPrice(g.id(), s);
		return (price < 0) || g.slot().equals("weapon") || !weaponToBuy(s) || (weaponPrice(s, townWeaponGrade(s)) == townWeaponPrice(s.profile(), townWeaponGrade(s))) ? price : NO_PRICE;
	}

	/** The prices of every way of a piece for the bot. */
	static Prices prices(AiData.Gear g, AiBrain.Snapshot s, String bot)
	{
		return new Prices(gmPrice(g), merchantPrice(g.id()), marketPrice(g, bot), craftPrice(g, s), luxuryPrice(g, s));
	}

	// ---------------------------------------------------------------- the weapon first (ADR-0074)

	/**
	 * ADR-0074: the grade of the weapon the bot fights with - the lasting one (Snapshot.worn), the one in its hand (a Shadow weapon too) or, with
	 * Shadow weapons for {@link AiBrain#shadowCoverHours} hours in the bag, their grade (Core 08.11: the armor first then).
	 */
	static int handGrade(AiBrain.Snapshot s)
	{
		final int hand = Math.max(AiCraftGrade.weaponGrade(s), s.weaponGrade());
		final int shop = Math.min(AiBrain.gradeForLevel(s.level()), AiCraft.GRADE_B - 1);
		return (hand < shop) && (AiBrain.shadowHours(s.bag(), shop) >= AiBrain.shadowCoverHours()) ? shop : hand;
	}

	/**
	 * ADR-0074 (owner quiz 16.12: "the weapon first"), the one predicate: the weapon is below the best grade the bot can get
	 * (AiCraftGrade.weaponReach). While it is, the consumables are for 2 hours (AiSupply), the special ability, the re-rolls of the augment
	 * (AiCraft.smithJobs, waitsForWeapon) and the craft of the jewels ({@link #jewelWaits}) wait, the trip saves for the weapon ({@link #pickBuys}).
	 */
	static boolean weaponBehind(AiBrain.Snapshot s)
	{
		return weaponToBuy(s) || (AiCraftGrade.weaponReach(s) > handGrade(s));
	}

	/** ADR-0074: a town sells a weapon of a higher grade than the one in hand (up to C). */
	static boolean weaponToBuy(AiBrain.Snapshot s)
	{
		return townWeaponGrade(s) > handGrade(s);
	}

	/**
	 * ADR-0074: the best grade (D or C) up to the grade of the level of a weapon a town sells for the role; 0 - none. ADR-0076: a grade only the
	 * Luxury Shop has counts when its price is within the money now ({@link #decide}: nobody saves for it alone).
	 */
	static int townWeaponGrade(AiBrain.Snapshot s)
	{
		for (int grade = Math.min(AiBrain.gradeForLevel(s.level()), AiCraft.GRADE_B - 1); grade >= AiCraft.CRAFT_FROM; grade--)
		{
			final long luxury = townWeaponPrice(s.profile(), grade) >= 0 ? 0 : luxuryWeaponPrice(s, grade);
			if ((luxury >= 0) && (luxury <= weaponMoney(s)))
			{
				return grade;
			}
		}
		return 0;
	}

	/** ADR-0076: the cheapest weapon of a grade for this bot in the Luxury Shop (adena for the crystals it lacks); {@link #NO_PRICE} - none. */
	private static long luxuryWeaponPrice(AiBrain.Snapshot s, int grade)
	{
		long best = NO_PRICE;
		for (AiKb.LuxuryGood good : s.luxuryOff() ? List.<AiKb.LuxuryGood> of() : AiKb.luxuryGoods())
		{
			final AiData.Gear g = AiData.getGear(good.itemId());
			if ((g.grade() == grade) && g.slot().equals("weapon") && suits(s.profile(), g))
			{
				best = cheaper(best, AiMultisell.luxuryPrice(g.id(), s));
			}
		}
		return best;
	}

	/** ADR-0076: the weapon of a grade for this bot - the cheaper of {@link #townWeaponPrice} and the Luxury Shop; {@link #NO_PRICE} - no town has one. */
	static long weaponPrice(AiBrain.Snapshot s, int grade)
	{
		return cheaper(townWeaponPrice(s.profile(), grade), luxuryWeaponPrice(s, grade));
	}

	/** ADR-0074: adena for the weapon - {@link #means} without the saving for the 1st / 2nd profession (owner quiz 03.12), unless {@link #weaponFirst}. */
	static long weaponMoney(AiBrain.Snapshot s)
	{
		return Math.max(0, means(s) - (weaponFirst(s) ? 0 : s.professionFund()));
	}

	/** ADR-0074 (owner quiz 16.12): the money pays for a weapon of the best town grade - it is bought on a trip now. */
	static boolean weaponNow(AiBrain.Snapshot s)
	{
		return weaponToBuy(s) && (weaponPrice(s, townWeaponGrade(s)) <= weaponMoney(s));
	}

	/** ADR-0074: adena of the bag and the bank a trip keeps for the weapon before the consumables (AiBrain.planTrip); 0 - no weapon is bought now. */
	static long weaponHold(AiBrain.Snapshot s)
	{
		return weaponNow(s) ? weaponPrice(s, townWeaponGrade(s)) : 0;
	}

	/**
	 * ADR-0074 (review 16.12): what a weapon may cost while the bot saves for the one of the best town grade: that one - anything, one of a higher grade
	 * than the hand's - 1/{@value #STEP_PART} of its price (No grade - a cheap D on the way to C), any other - 1/{@value #SAVING_PART}.
	 */
	static long stepLimit(AiBrain.Snapshot s, AiData.Gear g, int townGrade)
	{
		return g.grade() >= townGrade ? Long.MAX_VALUE : weaponPrice(s, townGrade) / (g.grade() > handGrade(s) ? STEP_PART : SAVING_PART);
	}

	/** ADR-0074: the trip check tells the Market about the weapon of the bot ({@link #marketLimit}, {@link #stockWaits}). */
	static void noteSaving(String bot, AiBrain.Snapshot s)
	{
		if (weaponBehind(s))
		{
			SAVING.put(bot, new Saving(weaponToBuy(s) ? weaponPrice(s, townWeaponGrade(s)) : 0, handGrade(s), System.currentTimeMillis()));
		}
		else
		{
			SAVING.remove(bot);
		}
	}

	private static Saving savingOf(String bot)
	{
		final Saving v = SAVING.get(bot);
		return (v == null) || ((System.currentTimeMillis() - v.at()) > SAVING_TTL_MS) ? null : v;
	}

	/**
	 * ADR-0074 (second pass 16.12): adena of one deal on the Market - while a town sells the weapon the bot lacks, 1/{@value #SAVING_PART} of its price
	 * at most; a weapon of a better grade and a piece for an empty slot - all it may spend.
	 * @param g the piece it buys, {@code null} - something else
	 * @param worn AiSocial.lastingScores, {@code null} - not known
	 * @param funds adena the bot may spend
	 */
	static long marketLimit(String bot, AiData.Gear g, long[] worn, long funds)
	{
		final Saving v = savingOf(bot);
		if ((v == null) || (v.price() <= 0) || ((g != null) && g.slot().equals("weapon") && (g.grade() > v.hand())))
		{
			return funds;
		}
		final int slot = (g == null) || (worn == null) ? -1 : AiBrain.worstSlot(g.slot(), worn);
		return (slot >= 0) && (worn[slot] == 0) ? funds : Math.min(funds, v.price() / SAVING_PART);
	}

	/** ADR-0074 (second pass 16.12): the weapon is behind - the stock of the next grade (AiCraft.stock) is not bought on the Market. */
	static boolean stockWaits(String bot)
	{
		return savingOf(bot) != null;
	}

	/** ADR-0074: a weapon the role fights with - of its kinds or its plan; a caster's weapon is none for a fighter (as AiBrain.score judges it). */
	private static boolean suits(AiBrain.Profile p, AiData.Gear g)
	{
		if ((p == null) || !g.slot().equals("weapon") || (g.temp() > 0) || (AiBrain.score(g, p, Integer.MAX_VALUE) <= 0))
		{
			return false;
		}
		final int[] st = AiData.gearStats(g.id()); // {P.Atk, M.Atk, ...}
		return p.mage() || (st[1] <= st[0]) || inPlan(p, g);
	}

	/** ADR-0074: what the piece costs in a town - the cheaper of the GM shop and the merchants; {@link #NO_PRICE} - no town sells it. */
	static long townPrice(AiData.Gear g)
	{
		final long gm = gmPrice(g);
		final long merchant = merchantPrice(g.id());
		return (gm < 0) || ((merchant >= 0) && (merchant < gm)) ? merchant : gm;
	}

	/** ADR-0076: what the piece costs this bot in a town - {@link #townPrice(AiData.Gear)} or the Luxury Shop, the cheaper. */
	private static long townPrice(AiData.Gear g, AiBrain.Snapshot s)
	{
		return cheaper(townPrice(g), AiMultisell.luxuryPrice(g.id(), s));
	}

	/** ADR-0074: the purchase of a piece in a town alone (no craft, no Market). ADR-0076: the Luxury Shop by the bot's crystals. */
	private static Deal townDeal(AiData.Gear g, AiBrain.Snapshot s, long money)
	{
		return decide(new Prices(gmPrice(g), merchantPrice(g.id()), NO_PRICE, NO_PRICE, AiMultisell.luxuryPrice(g.id(), s)), money);
	}

	/**
	 * ADR-0074: the cheapest weapon of a grade a town sells for the role ({@link #suits}); {@link #NO_PRICE} - none. The weapons of the role's kinds
	 * are looked through once in {@value #TOWN_WEAPON_MS} ms, the plan's own every time.
	 */
	static long townWeaponPrice(AiBrain.Profile p, int grade)
	{
		if ((p == null) || (grade < 0) || (grade >= AiCraft.GRADE_B))
		{
			return NO_PRICE;
		}
		final long now = System.currentTimeMillis();
		final String key = p.weapons() + "|" + p.mage() + "|" + grade + "|" + AiGmShop.open() + "|" + System.identityHashCode(gmLive);
		long[] known = TOWN_WEAPONS.get(key);
		if ((known == null) || (known[1] < now))
		{
			final AiBrain.Profile kinds = new AiBrain.Profile(p.weapons(), p.armor(), p.shield(), p.mage(), "");
			long best = NO_PRICE;
			for (AiData.Gear g : AiData.getAllGear())
			{
				if ((g.grade() == grade) && suits(kinds, g))
				{
					best = cheaper(best, townPrice(g));
				}
			}
			known = new long[]
			{
				best,
				now + TOWN_WEAPON_MS
			};
			TOWN_WEAPONS.put(key, known);
		}
		long best = known[0];
		final AiData.GearPlan plan = p.plan(grade);
		for (int id : plan == null ? List.<Integer> of() : plan.weapons())
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g != null) && suits(p, g))
			{
				best = cheaper(best, townPrice(g));
			}
		}
		return best;
	}

	/** The lower of two prices, {@link #NO_PRICE} - no price. */
	private static long cheaper(long a, long b)
	{
		return a < 0 ? b : (b < 0) || (a <= b) ? a : b;
	}

	/**
	 * ADR-0074: what the weapon the bot lacks costs it - in a town, else the cheapest craft of its plan whose recipe is not hard (the missing leaves
	 * at their value and the fees); 0 - the weapon is not behind.
	 */
	static long weaponCost(AiBrain.Snapshot s)
	{
		if (weaponToBuy(s))
		{
			return weaponPrice(s, townWeaponGrade(s));
		}
		if (!weaponBehind(s))
		{
			return 0;
		}
		long best = NO_PRICE;
		for (AiData.Recipe r : AiCraftGrade.openRecipes(s, AiCraftGrade.weaponReach(s)))
		{
			best = cheaper(best, recipeCost(r, s));
		}
		return Math.max(0, best);
	}

	/**
	 * ADR-0074 (owner quiz 16.12: "the craft of the jewels waits for the weapon"): the craft of this piece for {@code cost} adena waits - a jewel while
	 * the weapon is behind, unless the money left after it still pays for the weapon ({@link #weaponCost}).
	 */
	static boolean jewelWaits(AiBrain.Snapshot s, int itemId, long cost)
	{
		final AiData.Gear g = AiData.getGear(itemId);
		return (g != null) && AiBrain.isJewel(g.slot()) && weaponBehind(s) && ((weaponMoney(s) - Math.max(0, cost)) < weaponCost(s));
	}

	/**
	 * ADR-0074 (owner quiz 16.12: "enough for a weapon of its grade - the bot goes to town at once"): the gear of a planned trip has a weapon of a
	 * higher grade than the one in hand and the last trip started {@value #WEAPON_TRIP_MS} ms ago or more - the hourly pause does not hold.
	 * @param gear the gear the trip buys (AiBrain.TripPlan.gmGear without the pieces nobody sold - AiTripGear.unpaused)
	 */
	static boolean weaponTripDue(AiBrain.Snapshot s, List<Integer> gear, long sinceLast)
	{
		if ((sinceLast < WEAPON_TRIP_MS) || !weaponBehind(s))
		{
			return false;
		}
		for (int id : gear)
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g != null) && g.slot().equals("weapon") && (g.grade() > handGrade(s)))
			{
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- the Luxury Shop (ADR-0076)

	/** ADR-0076: the Luxury Shop failed this bot (no road, no NPC, no money, no slot) - for {@value #LUXURY_OFF_MS} ms it buys as before; only this bot. */
	static void luxuryFailed(String bot, String why)
	{
		LUXURY_OFF.put(bot, System.currentTimeMillis() + LUXURY_OFF_MS);
		AiDebugLog.log(bot, "NPC", "LUXURY: " + why + " - no Luxury Shop for this bot for " + (LUXURY_OFF_MS / 60_000) + " min");
	}

	/** ADR-0076: the Luxury Shop is no way for this bot now (Snapshot.luxuryOff). */
	static boolean luxuryOff(String bot)
	{
		return LUXURY_OFF.getOrDefault(bot, 0L) > System.currentTimeMillis();
	}

	/**
	 * ADR-0076 (pure): the crystals (id -> count) a bot of a D / C level does not sell (AiMarket.surplusOf) - those of the cheapest Luxury Shop piece of the
	 * first slot (the weapon, the armor, the jewels) worn below C that has one for its role and plan; empty - none. A bot of 20-39 keeps them for 40.
	 * @param worn AiSocial.lastingScores
	 */
	static Map<Integer, Integer> luxuryKeep(AiBrain.Profile p, int level, long[] worn)
	{
		final int levelGrade = AiBrain.gradeForLevel(level);
		for (int i = 0; (i < AiBrain.SLOTS.length) && (levelGrade >= AiCraft.CRAFT_FROM) && (levelGrade < AiCraft.GRADE_B); i++)
		{
			Map<Integer, Integer> best = Map.of();
			for (AiKb.LuxuryGood good : (worn[i] / 1_000_000_000L) < (AiCraft.GRADE_B - 1) ? AiKb.luxuryGoods() : List.<AiKb.LuxuryGood> of())
			{
				final AiData.Gear g = AiData.getGear(good.itemId());
				final boolean fits = g.slot().equals(AiBrain.SLOTS[i]) && (AiBrain.score(g, p, Integer.MAX_VALUE) > worn[i]) && (g.slot().equals("weapon") ? suits(p, g) : inPlan(p, g) && AiBrain.slotOpen(p, g));
				if (fits && (best.isEmpty() || (good.pay().getOrDefault(AiPet.CRYSTAL_C, 0) < best.getOrDefault(AiPet.CRYSTAL_C, 0))))
				{
					best = good.pay();
				}
			}
			if (!best.isEmpty())
			{
				return best;
			}
		}
		return Map.of();
	}

	// ---------------------------------------------------------------- the ways

	/** The GM shop's price of the piece: closed / not sold - {@link #NO_PRICE}; the live price of its multisells, else the KB gmPrice. */
	static long gmPrice(AiData.Gear g)
	{
		if (!AiGmShop.sellsGear(g))
		{
			return NO_PRICE;
		}
		final long live = gmLive.applyAsLong(g.id());
		return live >= 0 ? live : g.gmPrice();
	}

	/**
	 * The cheapest merchant's price of the item (kb buylists, AiBrain.botPrice) among the merchants with a spawn in the world
	 * (AiKb.spawnTotal; a merchant spawned only by a script is not counted); the GM shop is not a merchant. {@link #NO_PRICE} - none.
	 */
	static long merchantPrice(int itemId)
	{
		long best = NO_PRICE;
		for (int npcId : AiKb.sellersOf(itemId))
		{
			if ((npcId == AiGmShop.NPC_ID) || (AiKb.spawnTotal(npcId) <= 0))
			{
				continue;
			}
			final int price = AiKb.shopPrice(npcId, itemId);
			if (price < 0)
			{
				continue;
			}
			final long pay = AiBrain.botPrice(itemId, price);
			if ((best < 0) || (pay < best))
			{
				best = pay;
			}
		}
		return best;
	}

	/** A line of the lot is this item. */
	private static boolean sells(AiBazaar.Lot lot, int itemId)
	{
		for (AiBazaar.Line l : lot.lines)
		{
			if (l.itemId == itemId)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The cheapest adena lot of the Market for the piece that AiBazaarBot.buyGear would take: a SELL lot of another owner the bot sees, no
	 * barter, one line (or per unit), at most the buyer's limit of a piece below B (the GM shop cap of its reference price, AiBazaar.gmCapped).
	 * {@link #NO_PRICE} - none.
	 */
	static long marketPrice(AiData.Gear g, String bot)
	{
		long best = NO_PRICE;
		// ADR-0091 (profile 21.12: 5 % of the server's CPU - every lot was asked "whose Market" twice for every piece of a plan): the lots of
		// this item only, the owner's side by Lot.visibleTo.
		for (AiBazaar.Lot lot : AiBazaar.lots())
		{
			if ((lot.kind != AiBazaar.Kind.SELL) || !lot.items.isEmpty() || (!lot.perUnit && (lot.lines.size() != 1)) || !sells(lot, g.id()) || ((bot != null) && lot.owner.equalsIgnoreCase(bot)) || !lot.visibleTo(bot))
			{
				continue;
			}
			for (AiBazaar.Line l : lot.lines)
			{
				final long price = lot.perUnit ? l.unitAdena : lot.adena;
				if ((l.itemId != g.id()) || !l.unitItems.isEmpty() || (price <= 0) || (price > AiBazaar.gmCapped(g.id(), 0, g.gmPrice(), 1.0)))
				{
					continue;
				}
				if ((best < 0) || (price < best))
				{
					best = price;
				}
			}
		}
		return best;
	}

	/**
	 * The craft of a piece of the bot's plan from D to C with a recipe: the cheapest recipe - the leaves of its chain still missing at their
	 * value (AiCraftChain.expand on a copy of the bag + the warehouse: a held item costs 0; the recipe item, when the recipe takes it, is such
	 * a leaf), the Resource Crafter fees, the bot's fee. {@link #NO_PRICE} - no craft (below D, B and up, out of the plan, no recipe).
	 */
	static long craftPrice(AiData.Gear g, AiBrain.Snapshot s)
	{
		if ((g.grade() < AiCraft.CRAFT_FROM) || (g.grade() >= AiCraft.GRADE_B) || g.recipes().isEmpty() || !inPlan(s.profile(), g))
		{
			return NO_PRICE;
		}
		long best = NO_PRICE;
		for (int rid : g.recipes())
		{
			final AiData.Recipe r = AiData.getRecipe(rid);
			if (r == null)
			{
				continue;
			}
			best = cheaper(best, recipeCost(r, s));
		}
		return best;
	}

	/** One craft for the bot: the missing leaves of its chain at their value, the Resource Crafter fees, the bot's fee (a held item costs 0). */
	private static long recipeCost(AiData.Recipe r, AiBrain.Snapshot s)
	{
		final AiCraftChain.Bom bom = AiCraftChain.expand(AiCraftChain.needOf(r, 1), AiCraftChain.holdings(s), -1);
		return bom.value() + bom.fees() + AiSocial.botCraftFee(r.fee());
	}

	/** The piece is in the bot's plan of its grade (kb\class_gear.json or the bot's choice: the weapons, the sets, the shields, the jewels). */
	static boolean inPlan(AiBrain.Profile p, AiData.Gear g)
	{
		final AiData.GearPlan plan = (p == null) || (g == null) ? null : p.plan(g.grade());
		if (plan == null)
		{
			return false;
		}
		final int id = g.id();
		return plan.weapons().contains(id) || plan.set1().contains(id) || plan.set2().contains(id) || plan.shields().contains(id) || plan.jewels().contains(id);
	}

	// ---------------------------------------------------------------- one way a slot

	/**
	 * G1b: of the plan's pieces for one slot (the plan order) those the bot crafts now. The way of the slot is the deal of its first piece
	 * the bot would wear over {@code worn}, does not hold and has a way for: a craft - the pieces whose deal is a craft; a purchase - none
	 * (the slot is bought). Pieces of B and up - all of them (the craft goals of AiCraft as before). ADR-0074: a D / C weapon the money pays for
	 * in a town now ({@link #weaponNow}) is bought, not crafted - also when it is not the plan's first one.
	 */
	static List<Integer> craftPieces(AiBrain.Snapshot s, String bot, long worn, List<Integer> ids)
	{
		final AiData.Gear first = ids.isEmpty() ? null : AiData.getGear(ids.get(0));
		if ((first != null) && first.slot().equals("weapon") && (first.grade() < AiCraft.GRADE_B) && weaponNow(s))
		{
			return List.of();
		}
		final List<Integer> out = new ArrayList<>();
		Way slot = null;
		for (int id : ids)
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g != null) && (g.grade() >= AiCraft.GRADE_B))
			{
				return ids;
			}
			// ADR-0084: a D / C piece planned ahead of its level is valued at the level it opens at (as AiCraft.addSlot).
			if ((g == null) || (s.have(id) > 0) || (AiBrain.score(g, s.profile(), AiCraftGrade.planLevel(s.level())) <= worn))
			{
				continue;
			}
			final Deal d = deal(g, s, bot);
			if (d.way() == Way.NONE)
			{
				continue;
			}
			if (slot == null)
			{
				slot = d.way();
			}
			if (slot != Way.CRAFT)
			{
				return List.of();
			}
			if (d.way() == Way.CRAFT)
			{
				out.add(id);
			}
		}
		return out;
	}

	/**
	 * G1b: the gear.json slots where the bot crafts a piece below B now (AiCraft.candidates) - no purchase there. A3: the craft goal of an
	 * enchant spare (an item of {@code s.spares()}) does not close its slot - the spare is the same piece the bot wears.
	 */
	static Set<String> craftSlots(AiBrain.Snapshot s)
	{
		final Set<String> out = new HashSet<>();
		for (AiCraft.Target t : AiCraft.candidates(s, null))
		{
			final AiData.Gear g = AiData.getGear(t.item());
			final int si = g == null ? -1 : AiBrain.worstSlot(t.slot(), s.worn());
			// ADR-0084: the C goal a bot of 45+ has over an armor / weapon slot still below D (D is no goal any more) does not close the slot -
			// the cheap D piece in between is still bought (ADR-0074: "No grade in the hand - a cheap D is a step").
			final boolean overNoGrade = (si >= 0) && !AiBrain.isJewel(t.slot()) && AiCraftGrade.overNoGrade(s.level(), g.grade(), s.worn()[si]);
			// ADR-0113: below 45 a D goal over an armor slot in No grade does not close it either.
			final boolean meanwhile = (si >= 0) && AiCraftGrade.armorMeanwhile(s.level(), g.grade(), t.slot(), s.worn()[si]);
			// ADR-0074: a hard piece is no goal - bought then. ADR-0084: a goal ahead of the level (a C piece at 32) does not close the slot -
			// the bot still buys what it can wear today.
			if ((g != null) && (g.grade() < AiCraft.GRADE_B) && !overNoGrade && !meanwhile && (g.grade() <= AiBrain.gradeForLevel(s.level())) && !t.hard() && !s.spares().contains(t.item()))
			{
				out.add(t.slot());
			}
		}
		return out;
	}

	/**
	 * A2 (owner quiz 14.12 evening, "both causes"): the weapon of the level's grade (AiBrain.gradeForLevel) is bought before the saving for the
	 * profession when the bot earns the profession by the class quests (AiQuest.prefersQuest - Snapshot.profByQuest) and its worn weapon is
	 * below that grade; the armor waits for the saving as before.
	 */
	static boolean weaponFirst(AiBrain.Snapshot s)
	{
		return s.profByQuest() && (s.professionFund() > 0) && (s.weaponGrade() < AiBrain.gradeForLevel(s.level()));
	}

	// ---------------------------------------------------------------- the trip's purchases (moved from AiBrain.planTrip)

	/**
	 * The gear of a trip (AiBrain.planTrip, step 2): for every paperdoll slot the best piece over the planned one whose deal is a purchase in
	 * town (the GM shop or a merchant: {@link #deal}), within the slot's share of the gear fund; a mage's set part may take the rest of the
	 * fund, a weapon out of reach is saved for (R4-fix2b, Core 06.11, 07.11, 08.11 - the rules as they were with the GM shop alone). A slot
	 * with a craft goal below B ({@link #craftSlots}) and a piece the Market sells cheapest buy nothing here. ADR-0074 (owner quiz 16.12: "the weapon
	 * first"): while a town sells a weapon of a higher grade ({@link #weaponToBuy}) it is bought with the money kept for it ({@link #weaponHold});
	 * the money does not reach it - the bot saves for it whatever it costs (was: at most 4 times the fund), only empty slots and things below
	 * 1/20 of its price are bought. ADR-0076: one piece of the Luxury Shop a trip - the bot's own crystals pay once.
	 * @param counts the bag + the warehouse
	 * @param planned the worn scores with the crafts of the trip and the set parts of the bag - changed: the bought pieces are put in
	 * @param gearFund adena for the gear
	 * @param weaponFund A2: adena for a weapon of the level's grade - above {@code gearFund} when {@link #weaponFirst} (the saving for the
	 *            profession does not stop it); the armor after it gets {@code gearFund} less the weapon, as before
	 * @param cash ADR-0076: adena left in the bag and the bank - no weapon is bought above it
	 */
	static Buys pickBuys(AiBrain.Snapshot s, Map<Integer, Integer> counts, long[] planned, int gearFund, int weaponFund, long cash, StringBuilder why)
	{
		final AiBrain.Profile p = s.profile();
		final Set<String> crafted = craftSlots(s);
		// ADR-0112: a mage without the Devotion set - its slots wait for no craft goal and take nothing else.
		final List<Integer> firstSet = AiFirstSet.due(s);
		if (!firstSet.isEmpty())
		{
			crafted.removeAll(AiFirstSet.slots(p));
		}
		final int levelGrade = AiBrain.gradeForLevel(s.level());
		final boolean firstWeapon = weaponFund > gearFund;
		final boolean weaponToBuy = weaponToBuy(s); // ADR-0074.
		final int townGrade = townWeaponGrade(s);
		final long hold = Math.min(weaponHold(s), Math.max(0L, cash)); // ADR-0076: the crystals of the shot kit may make the weapon dearer than what was kept.
		final Set<String> boughtSlots = new HashSet<>();
		final Map<String, List<AiData.Gear>> bySlot = new HashMap<>();
		final Map<Integer, Deal> deals = new HashMap<>();
		for (AiData.Gear g : AiData.getAllGear())
		{
			final boolean townWeapon = weaponToBuy && g.slot().equals("weapon") && (g.grade() == townGrade); // ADR-0074: saved for beside a craft goal too.
			if ((g.grade() >= AiCraft.GRADE_B) || (crafted.contains(g.slot()) && !townWeapon) || (townWeapon && !suits(p, g)) || (AiBrain.score(g, p, s.level()) <= 0) || (counts.getOrDefault(g.id(), 0) != 0) || !AiBrain.slotOpen(p, g) || AiFirstSet.waits(p, firstSet, g))
			{
				continue;
			}
			final Deal d = townWeapon ? townDeal(g, s, weaponMoney(s)) : deal(g, s, null);
			if (d.inTown() && (d.price() <= Integer.MAX_VALUE))
			{
				deals.put(g.id(), d);
				bySlot.computeIfAbsent(g.slot(), k -> new ArrayList<>()).add(g);
			}
		}
		final List<Integer> gm = new ArrayList<>();
		AiBrain.Snapshot left = s; // ADR-0076: without the Luxury Shop once the crystals are spent.
		int luxury = 0; // ADR-0076: the piece of the Luxury Shop of this trip.
		int gearCost = 0;
		// ADR-0112: the whole first set at once, before the other gear and before the saving for a weapon the money does not reach yet (a weapon
		// it pays for now keeps its price, the profession its fee; the reserve of the trip does not hold it back); a loose D piece in a slot does not matter - the whole set goes on over it (AiOutfitFit.target).
		long firstCost = 0;
		for (int id : firstSet)
		{
			firstCost += townPrice(AiData.getGear(id));
		}
		if (!firstSet.isEmpty() && (firstCost <= (cash - s.professionFund() - hold)))
		{
			for (int id : firstSet)
			{
				final AiData.Gear g = AiData.getGear(id);
				final int slotIndex = AiBrain.worstSlot(g.slot(), planned);
				gm.add(id);
				boughtSlots.add(g.slot());
				planned[slotIndex] = Math.max(planned[slotIndex], AiBrain.score(g, p, s.level()));
				why.append(" buy ").append(g.name());
			}
			gearCost += (int) firstCost;
			why.append(" (the first set of a mage)");
		}
		// Core 06.11 (user: "for a mage the weapon always comes before armor"): the weapon may take the whole fund; a mage whose next
		// weapon is not affordable yet saves for it - no armor for slots already covered, only cheap things (< 1/20 of the weapon).
		int savingFor = 0;
		long bodySaving = 0; // ADR-1011: the price of the D body piece the money does not reach - the slots after the body wait (waitsForBody).
		// Core 08.11 (08.11: at 55-66 every bot wore D armor and a Shadow C weapon from the class-change coupons, while it saved
		// 300 000+ "for" a lasting C weapon of ~2 000 000; 458 of 679 deaths at 45+ came from monsters 5+ levels below): while Shadow
		// weapons of the grade the GM shop could sell cover the weapon slot for hours, the armor comes first - no saving for a
		// weapon, and a lasting weapon may take a third of the fund at most.
		final int shopGrade = Math.min(AiBrain.gradeForLevel(s.level()), 2);
		final int shadowHours = AiBrain.shadowHours(s.bag(), shopGrade);
		final boolean shadowCovered = shadowCovered(s);
		if (shadowCovered)
		{
			why.append(" (weapon: Shadow ~").append(shadowHours).append(" h - armor first)");
		}
		if (firstWeapon)
		{
			why.append(" (the profession by the class quests - a ").append(AiData.GRADES.get(levelGrade)).append(" weapon before the saving for it)");
		}
		for (int slotIndex = 0; slotIndex < AiBrain.SLOTS.length; slotIndex++)
		{
			final String slot = AiBrain.SLOTS[slotIndex];
			final List<AiData.Gear> candidates = bySlot.getOrDefault(slot, new ArrayList<>());
			candidates.sort((x, y) -> Long.compare(AiBrain.score(y, p, s.level()), AiBrain.score(x, p, s.level())));
			final int share = slotShare(slot, shadowCovered);
			final int slotBudget = Math.max(0, Math.min(gearFund - gearCost, gearFund / share));
			// A2: a weapon of the level's grade on the weapon fund (the saving for the profession earned by quests does not stop it).
			final boolean weaponSlot = slot.equals("weapon") && firstWeapon;
			final int levelBudget = weaponSlot ? Math.max(0, Math.min(weaponFund - gearCost, weaponFund / share)) : slotBudget;
			final boolean town = weaponToBuy && slot.equals("weapon"); // ADR-0074: a weapon of the best town grade - with the money kept for it.
			AiData.Gear wanted = null;
			boolean bought = false;
			for (AiData.Gear g : candidates)
			{
				final long sc = AiBrain.score(g, p, s.level());
				if (sc <= planned[slotIndex])
				{
					break;
				}
				if ((g.full() && !slot.equals("chest")) || gm.contains(g.id()))
				{
					continue;
				}
				if (AiCraftGrade.dStopped(s.level(), g.grade(), planned[slotIndex]))
				{
					continue; // ADR-0084 (owner 19.12: "nobody walks in D after 45"): a slot with D or better takes no other piece below C.
				}
				final int price = (int) deals.get(g.id()).price();
				if (town && (planned[slotIndex] > 0) && (price > stepLimit(s, g, townGrade)))
				{
					continue; // ADR-0074 (review 16.12): the saving for the town weapon does not go on one in between.
				}
				// A mage's casting-speed set part may take the rest of the fund (06.11: Leather Helmet of the Devotion set was over the
				// 1/10 head share, a Wooden Helmet was bought instead).
				final boolean castPart = AiBrain.planSet(p, g, s.level()) == 1; // Core 07.11: the class plan's set (was: a mage's casting-speed set).
				final long budget = castPart ? Math.max(0, gearFund - gearCost) : (g.grade() == levelGrade) ? levelBudget : slotBudget;
				if (price > (town && (g.grade() == townGrade) ? Math.max(budget, hold) : budget))
				{
					if (wanted == null)
					{
						wanted = g; // The best upgrade (sorted best first) that the money does not reach yet.
					}
					continue;
				}
				if ((savingFor > 0) && (planned[slotIndex] > 0) && (price > (savingFor / 20)))
				{
					continue; // Saving for the weapon: this slot is covered already.
				}
				if (waitsForBody(slot, price, bodySaving))
				{
					continue; // ADR-1011: the body first.
				}
				// ADR-1011 ("a piece meanwhile"): a body slot that is empty or in No grade below 45 takes a cheap piece (the slot's quarter of
				// the fund) while the bot saves for the D one - as it did beside a craft goal (ADR-0113).
				final boolean meanwhile = body(slot) && (wanted != null) && AiCraftGrade.armorMeanwhile(s.level(), wanted.grade(), slot, planned[slotIndex]);
				if (!meanwhile && (wanted != null) && (AiBrain.planSet(p, wanted, s.level()) == 1) && (planned[slotIndex] > 0) && (deals.get(wanted.id()).price() <= (gearFund * 3L)))
				{
					if (!why.toString().contains("saving for " + wanted.name()))
					{
						why.append(" (saving for ").append(wanted.name()).append(')');
					}
					break; // Saving for the set part: the slot is covered, no lesser piece in between.
				}
				bought = true;
				boughtSlots.add(slot);
				gm.add(g.id());
				gearCost += price;
				planned[slotIndex] = sc;
				if (g.full())
				{
					planned[2] = sc;
				}
				why.append(" buy ").append(g.name()).append(where(deals.get(g.id())));
				if (deals.get(g.id()).way() == Way.BUY_LUXURY)
				{
					luxury = g.id();
					left = crystalsGone(s, bySlot, deals);
				}
				break;
			}
			if (body(slot) && (wanted != null) && (wanted.grade() == AiCraft.CRAFT_FROM) && ((planned[slotIndex] / 1_000_000_000L) < AiCraft.CRAFT_FROM))
			{
				bodySaving = Math.max(bodySaving, deals.get(wanted.id()).price()); // ADR-1011: the body of D is not worn after this trip either.
				why.append(" (the body first: saving for ").append(wanted.name()).append(' ').append(deals.get(wanted.id()).price()).append(')');
			}
			if (slot.equals("weapon") && !bought && (wanted != null) && (deals.get(wanted.id()).price() <= ((weaponSlot && (wanted.grade() == levelGrade) ? weaponFund : gearFund) * 4L)) && !shadowCovered)
			{
				savingFor = (int) deals.get(wanted.id()).price();
				why.append(" (saving for ").append(wanted.name()).append(' ').append(savingFor).append(')');
			}
			if (town && ((planned[slotIndex] / 1_000_000_000L) < townGrade))
			{
				savingFor = (int) Math.min(Integer.MAX_VALUE, weaponPrice(s, townGrade));
				why.append(" (the weapon first: saving for a ").append(AiData.GRADES.get(townGrade)).append(" weapon ").append(savingFor).append(')');
			}
		}
		// A3 (owner quiz 14.12 evening: "the spare is a goal"): a copy of a worn piece to enchant above +3 - after the gear, on the money left,
		// the way of any piece (a deal in town); a slot that changes on this trip or has a craft goal below B gets none.
		for (int id : s.spares())
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g == null) || (counts.getOrDefault(id, 0) != 0) || gm.contains(id) || crafted.contains(g.slot()) || boughtSlots.contains(g.slot()))
			{
				continue;
			}
			final Deal d = deal(g, left, null);
			if (!d.inTown() || (d.price() > Math.max(0, gearFund - gearCost)) || ((savingFor > 0) && (d.price() > (savingFor / 20)))) // ADR-0074: not while saving for the weapon.
			{
				continue;
			}
			gm.add(id);
			gearCost += (int) d.price();
			why.append(" buy ").append(g.name()).append(where(d)).append(" (запасная для заточки)");
			if (d.way() == Way.BUY_LUXURY)
			{
				luxury = id;
				left = s.withoutLuxury();
			}
		}
		return new Buys(gm, gearCost, luxury);
	}

	/** ADR-0076: the bot's crystals pay for one piece only - the other pieces of the Luxury Shop by their next way, those no town sells then are out. @return the bot without the shop */
	private static AiBrain.Snapshot crystalsGone(AiBrain.Snapshot s, Map<String, List<AiData.Gear>> bySlot, Map<Integer, Deal> deals)
	{
		final AiBrain.Snapshot out = s.withoutLuxury();
		for (List<AiData.Gear> pieces : bySlot.values())
		{
			pieces.removeIf(g -> (deals.get(g.id()).way() == Way.BUY_LUXURY) && !deals.compute(g.id(), (k, v) -> deal(g, out, null)).inTown());
		}
		return out;
	}

	/** The place of a purchase for the reason of the trip. */
	private static String where(Deal d)
	{
		return d.way() == Way.BUY_MERCHANT ? " at a merchant" : d.way() == Way.BUY_LUXURY ? " in the Luxury Shop" : "";
	}
}
