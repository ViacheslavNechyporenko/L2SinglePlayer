package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;

/**
 * Core 01.12c harness (bug report 01.12 #1, "the bots throw the loot on the ground"): the pure decisions of AiBag - does an item need a
 * new bag slot and is there one (Player#addItem drops a new stack when the bag has more stacks than its limit after the add), is the bag
 * unloaded now (80 % of the slots, the retry pause after an unload that did not help), may outgrown gear wait for its Market lot, and the
 * unload of a bag over its limit on numbers (junk, a full / not full warehouse, the good ones, what nobody takes). No game, no database,
 * no KB: only the static rules.
 * <p>
 * Build the module and run: {@code javac -d <out> -cp <module classes>;L2J_Mobius\build\bin tools\bag_test\BagRoomTest.java},
 * {@code java -cp <out>;<the same> org.l2jmobius.gameserver.aibots.BagRoomTest}.
 */
public class BagRoomTest
{
	static int ok;
	static int bad;

	static final long MIN = 60_000L;
	static final long T0 = 1_000_000_000L;
	/** The bag's limit of this installation (Player.ini MaximumSlotsForNoDwarf = 250). */
	static final int LIMIT = 250;
	/** AiSocial.WH_FREE_SLOTS (private there): the warehouse counts as nearly full with this many free slots or fewer. */
	static final int WH_RESERVE = 10;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("FAIL " + what);
		}
	}

	/** One stack of the test bag: what AiBrain / AiBag.refine wanted for it and what the merchant / warehouse think of it. */
	record Stack(AiBrain.Use use, boolean sellable, boolean depositable, boolean newWh, boolean cheap)
	{
	}

	/** The unload of a bag: sold (merchant), stored (warehouse), market (stays for its lot), kept (stays), stuck (wanted out, nobody takes it). */
	record Plan(int sold, int stored, int market, int kept, int stuck, int after)
	{
	}

	/** The pass AiSocial.sortBag makes: AiBag.unloadTo per stack, the warehouse's free slots used up by the new stacks sent there. */
	static Plan unload(List<Stack> bag, int whLeft)
	{
		int left = whLeft;
		int sold = 0;
		int stored = 0;
		int market = 0;
		int kept = 0;
		int stuck = 0;
		for (Stack s : bag)
		{
			final AiBrain.Use u = AiBag.unloadTo(s.use(), s.sellable(), s.depositable(), !s.newWh() || (left > 0), s.newWh() && (left <= WH_RESERVE), s.cheap());
			if (s.newWh() && s.depositable() && (left > 0) && ((u == AiBrain.Use.STORE) || (u == AiBrain.Use.TRADE)))
			{
				left--;
				stored++;
			}
			else if ((u == AiBrain.Use.STORE) || ((u == AiBrain.Use.TRADE) && !s.newWh() && s.depositable()))
			{
				stored++; // Adds to a stack of the warehouse.
			}
			else if (u == AiBrain.Use.TRADE)
			{
				market++;
			}
			else if (u == AiBrain.Use.SELL)
			{
				sold++;
			}
			else
			{
				kept++;
				if ((s.use() == AiBrain.Use.SELL) || (s.use() == AiBrain.Use.STORE))
				{
					stuck++;
				}
			}
		}
		return new Plan(sold, stored, market, kept, stuck, bag.size() - sold - stored);
	}

	static void add(List<Stack> bag, int n, AiBrain.Use use, boolean sellable, boolean depositable, boolean newWh, boolean cheap)
	{
		for (int i = 0; i < n; i++)
		{
			bag.add(new Stack(use, sellable, depositable, newWh, cheap));
		}
	}

	public static void main(String[] args)
	{
		// ---- does the item need a new slot (AiBag.newSlots).
		check(AiBag.newSlots(true, true, 500) == 0, "a stackable item already in the bag takes no new slot");
		check(AiBag.newSlots(true, false, 500) == 1, "a stackable item not in the bag takes one new slot");
		check(AiBag.newSlots(false, false, 1) == 1, "a not stackable item takes one slot");
		check(AiBag.newSlots(false, false, 3) == 3, "three not stackable items take three slots");
		check(AiBag.newSlots(false, true, 0) == 1, "a not stackable item of count 0 still counts one slot");

		// ---- is there room (AiBag.roomFor on numbers): the stack in the bag at any size, a new stack only up to the limit.
		final int addToStack = AiBag.newSlots(true, true, 100);
		check(AiBag.roomFor(addToStack, 100, LIMIT, 0), "stack in the bag, bag 100/250 - fits");
		check(AiBag.roomFor(addToStack, LIMIT, LIMIT, 0), "stack in the bag, bag 250/250 - fits (the core adds to the stack)");
		check(AiBag.roomFor(addToStack, 400, LIMIT, 0), "stack in the bag, bag 400/250 - fits (no drop for a modified stack)");
		final int newStack = AiBag.newSlots(true, false, 100);
		check(AiBag.roomFor(newStack, 249, LIMIT, 0), "new stack, bag 249/250 - fits");
		check(!AiBag.roomFor(newStack, LIMIT, LIMIT, 0), "new stack, bag 250/250 - no room (the core would drop it)");
		check(!AiBag.roomFor(newStack, 400, LIMIT, 0), "new stack, bag 400/250 - no room");
		final int oneItem = AiBag.newSlots(false, false, 1);
		check(AiBag.roomFor(oneItem, 249, LIMIT, 0), "not stackable, bag 249/250 - fits");
		check(!AiBag.roomFor(oneItem, LIMIT, LIMIT, 0), "not stackable, bag 250/250 - no room");
		check(!AiBag.roomFor(oneItem, 300, LIMIT, 0), "not stackable, bag 300/250 - no room");
		final int twoItems = AiBag.newSlots(false, false, 2);
		check(AiBag.roomFor(twoItems, 248, LIMIT, 0), "two not stackable, bag 248/250 - fit");
		check(!AiBag.roomFor(twoItems, 249, LIMIT, 0), "two not stackable, bag 249/250 - no room for the second");
		check(AiBag.roomFor(newStack, LIMIT, LIMIT, 1), "crystallize at 250/250: the item goes out first, the crystals fit");
		check(!AiBag.roomFor(newStack, 251, LIMIT, 1), "crystallize at 251/250: still over the limit after the item - no room");
		check(AiBag.roomFor(oneItem, LIMIT, LIMIT, 1), "the last coupon exchanged at 250/250 - the product fits");

		// ---- is the bag unloaded now (80 % of the slots; the retry pause after an unload that did not help).
		check(!AiBag.mustUnload(199, LIMIT), "199/250 (79.6 %) - no unload");
		check(AiBag.mustUnload(200, LIMIT), "200/250 (80 %) - unload");
		check(AiBag.mustUnload(201, LIMIT), "201/250 - unload");
		check(AiBag.mustUnload(400, LIMIT), "400/250 (over the limit) - unload");
		// Core 03.12 (user quiz 03.12): 20 free slots kept - under them the unload goes whatever the share.
		check(!AiBag.mustUnload(60, 80) && AiBag.mustUnload(61, 80), "limit 80 (the core's default): 60 no (20 free), 61 yes (19 free)");
		check(!AiBag.mustUnload(79, 100) && AiBag.mustUnload(80, 100), "limit 100: 80 % first (79 no - 21 free, 80 yes)");
		check(!AiBag.mustUnload(25, 50) && AiBag.mustUnload(31, 50) && !AiBag.mustUnload(30, 50), "limit 50: the reserve first (30 no - 20 free, 31 yes)");
		// Core 03.12: the dear items of the map's tab - parsing of the user's text.
		check(AiBag.parseIds("57, 1234;5678").equals(java.util.Set.of(57, 1234, 5678)), "parseIds: commas and semicolons");
		check(AiBag.parseIds(" 6579\n6579 , 0, abc 7575 ").equals(java.util.Set.of(6579, 7575)), "parseIds: duplicates, 0 and words dropped");
		check(AiBag.parseIds("").isEmpty() && AiBag.parseIds(null).isEmpty(), "parseIds: empty / null - nothing");
		check(AiBag.parseIds("1234567").equals(java.util.Set.of(123456, 7)), "parseIds: 6 digits at most a number (no id above 999999)");
		check(!AiBag.npcWhenFull(999_999, java.util.Set.of()), "npcWhenFull: an unknown item (no KB) - never the merchant");
		check(!AiBag.npcWhenFull(1864, java.util.Set.of(1864)), "npcWhenFull: an item of the bot's goals - never the merchant");
		check(!AiBag.unloadNow(199, LIMIT, T0, 0), "below 80 % - not urgent");
		check(AiBag.unloadNow(200, LIMIT, T0, 0), "at 80 %, no unload before - urgent, the hourly pause does not hold it");
		check(AiBag.unloadNow(300, LIMIT, T0, 0), "over the limit - urgent");
		check(!AiBag.unloadNow(300, LIMIT, T0, T0 + (29 * MIN)), "the last unload did not help, 1 min after it - waits for FULL_RETRY");
		check(!AiBag.unloadNow(300, LIMIT, T0 + (29 * MIN), T0 + (30 * MIN)), "29 min after the failed unload - still waits");
		check(AiBag.unloadNow(300, LIMIT, T0 + (30 * MIN), T0 + (30 * MIN)), "30 min after the failed unload - urgent again");
		check(!AiBag.unloadNow(150, LIMIT, T0 + (40 * MIN), T0 + (30 * MIN)), "the retry time over but the bag below 80 % - not urgent");

		// ---- out of the warehouse (AiBag.roomToTake): a real slot for what is spent now, below 80 % for anything else.
		check(AiBag.roomToTake(0, 400, LIMIT, false), "withdraw onto a stack in the bag, bag 400/250 - taken (no new slot)");
		check(AiBag.roomToTake(1, 198, LIMIT, false), "withdraw a new stack, bag 198/250 -> 199 (79.6 %) - taken");
		check(!AiBag.roomToTake(1, 199, LIMIT, false), "withdraw a new stack, bag 199/250 -> 200 (80 %) - stays in the warehouse");
		check(AiBag.roomToTake(1, 199, LIMIT, true), "craft material, bag 199/250 - taken (spent on this trip)");
		check(AiBag.roomToTake(1, 249, LIMIT, true), "craft material, bag 249/250 - taken (the last slot)");
		check(!AiBag.roomToTake(1, LIMIT, LIMIT, true), "craft material, bag 250/250 - no slot, stays in the warehouse");
		check(!AiBag.roomToTake(1, 300, LIMIT, true), "craft material, bag 300/250 - no slot");
		check(!AiBag.roomToTake(3, 248, LIMIT, true), "three not stackable pieces, bag 248/250 - no room for all");

		// ---- may outgrown gear wait in the bag for its Market lot.
		check(AiBag.mayHold(true, false, false), "a roomy bag holds gear for its lot");
		check(AiBag.mayHold(false, true, false), "a listed piece waits for its lot in a bag below 80 %");
		check(!AiBag.mayHold(false, false, false), "an unlisted piece in a bag without room - the merchant");
		check(!AiBag.mayHold(false, true, true), "a listed piece in a bag at 80 %+ - the merchant (no holding at an overflow)");
		check(!AiBag.mayHold(true, true, true), "even roomy by the hold rule - a bag at 80 %+ holds nothing");

		// ---- where one item goes (AiBag.unloadTo).
		check(AiBag.unloadTo(AiBrain.Use.SELL, true, true, true, false, false) == AiBrain.Use.SELL, "junk - the merchant");
		check(AiBag.unloadTo(AiBrain.Use.SELL, false, true, true, false, false) == AiBrain.Use.STORE, "junk no merchant buys - the warehouse");
		check(AiBag.unloadTo(AiBrain.Use.SELL, false, true, false, true, false) == AiBrain.Use.KEEP, "junk no merchant buys, the warehouse full - stays");
		check(AiBag.unloadTo(AiBrain.Use.SELL, false, false, true, false, false) == AiBrain.Use.KEEP, "junk nobody takes - stays (never destroyed here)");
		check(AiBag.unloadTo(AiBrain.Use.STORE, true, true, true, false, false) == AiBrain.Use.STORE, "a resource - the warehouse");
		check(AiBag.unloadTo(AiBrain.Use.STORE, true, true, false, true, false) == AiBrain.Use.KEEP, "a resource, the warehouse full - stays (never the merchant)");
		check(AiBag.unloadTo(AiBrain.Use.STORE, true, true, true, true, false) == AiBrain.Use.STORE, "a resource, the warehouse nearly full but a slot left - the warehouse");
		check(AiBag.unloadTo(AiBrain.Use.STORE, true, true, true, false, true) == AiBrain.Use.STORE, "a cheap part, the warehouse has room - the warehouse");
		check(AiBag.unloadTo(AiBrain.Use.STORE, true, true, true, true, true) == AiBrain.Use.SELL, "a cheap part, the warehouse nearly full - the merchant (Core 16.11)");
		check(AiBag.unloadTo(AiBrain.Use.STORE, true, true, false, true, true) == AiBrain.Use.SELL, "a cheap part, the warehouse full - the merchant");
		check(AiBag.unloadTo(AiBrain.Use.STORE, false, true, false, true, true) == AiBrain.Use.KEEP, "a cheap part no merchant buys, the warehouse full - stays");
		check(AiBag.unloadTo(AiBrain.Use.STORE, true, false, true, false, false) == AiBrain.Use.KEEP, "a STORE item the warehouse does not take - stays");
		check(AiBag.unloadTo(AiBrain.Use.TRADE, true, true, true, false, false) == AiBrain.Use.TRADE, "good gear - the warehouse (listed from there)");
		check(AiBag.unloadTo(AiBrain.Use.TRADE, true, true, false, true, false) == AiBrain.Use.TRADE, "good gear, the warehouse full - stays for the Market, never the merchant");
		check(AiBag.unloadTo(AiBrain.Use.KEEP, true, true, true, false, false) == AiBrain.Use.KEEP, "a kept item stays");

		// ---- a bag over the limit (300/250) unloaded: 40 junk, 60 resources, 20 cheap parts, 30 good gear, 10 nobody takes, 140 kept.
		final List<Stack> bag = new ArrayList<>();
		add(bag, 40, AiBrain.Use.SELL, true, true, true, false);
		add(bag, 60, AiBrain.Use.STORE, true, true, true, false);
		add(bag, 20, AiBrain.Use.STORE, true, true, true, true);
		add(bag, 30, AiBrain.Use.TRADE, true, true, true, false);
		add(bag, 10, AiBrain.Use.SELL, false, false, true, false);
		add(bag, 140, AiBrain.Use.KEEP, true, true, true, false);
		check(bag.size() == 300, "the test bag has 300 stacks");
		Plan p = unload(bag, 200);
		check((p.sold() == 40) && (p.stored() == 110) && (p.market() == 0), "warehouse with 200 slots: junk 40 sold, 60 + 20 + 30 stored (" + p + ")");
		check((p.kept() == 150) && (p.stuck() == 10) && (p.after() == 150), "warehouse with 200 slots: 150 stay (10 nobody takes), the bag 300 -> 150 (" + p + ")");
		check(!AiBag.mustUnload(p.after(), LIMIT), "warehouse with 200 slots: the bag ends below 80 %");
		p = unload(bag, 50);
		check((p.sold() == 60) && (p.stored() == 50) && (p.market() == 30), "warehouse with 50 slots: junk 40 + cheap parts 20 sold, 50 resources stored, 30 good gear for the Market (" + p + ")");
		check((p.kept() == 160) && (p.stuck() == 20) && (p.after() == 190), "warehouse with 50 slots: 10 resources and 10 nobody takes stay, the bag 300 -> 190 (" + p + ")");
		check(!AiBag.mustUnload(p.after(), LIMIT), "warehouse with 50 slots: the bag ends at 76 %");
		p = unload(bag, 0);
		check((p.sold() == 60) && (p.stored() == 0) && (p.market() == 30), "warehouse full: junk and cheap parts sold, good gear for the Market, nothing stored (" + p + ")");
		check((p.kept() == 210) && (p.stuck() == 70) && (p.after() == 240), "warehouse full: 60 resources and 10 nobody takes stay, the bag 300 -> 240 (" + p + ")");
		check(AiBag.mustUnload(p.after(), LIMIT) && !AiBag.unloadNow(p.after(), LIMIT, T0 + MIN, T0 + (30 * MIN)), "warehouse full: still 96 % - the next unload waits for FULL_RETRY, no loop");

		// ---- resources that add to stacks of the warehouse go in even when it is full.
		final List<Stack> bag2 = new ArrayList<>();
		add(bag2, 5, AiBrain.Use.STORE, true, true, false, false);
		add(bag2, 5, AiBrain.Use.STORE, true, true, true, false);
		p = unload(bag2, 0);
		check((p.stored() == 5) && (p.kept() == 5), "warehouse full: 5 stacks already there stored, 5 new ones stay (" + p + ")");

		System.out.println((bad == 0 ? "ALL OK, " : "FAILED " + bad + " of ") + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
