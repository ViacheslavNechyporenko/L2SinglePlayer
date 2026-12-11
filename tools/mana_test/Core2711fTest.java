package org.l2jmobius.gameserver.aibots;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Core 27.11f harness: the mana potions in the plans (price, siege stock, never the bank, no own trip). Core 07.12b (user quiz 07.12): the
 * potions are a line of the mystics' consumables (AiSupply.catalogue) - the old top-up of every class to 20 is gone. Run from server\game.
 */
public class Core2711fTest
{
	static int ok;
	static int bad;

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

	static AiBrain.Snapshot snap(int level, AiBrain.Profile p, int adena, Map<Integer, Integer> bag, Map<Integer, Integer> wh)
	{
		return new AiBrain.Snapshot(level, p, adena, bag, wh, new long[]
		{
			9_000_000_000L,
			9_000_000_000L,
			9_000_000_000L,
			9_000_000_000L,
			9_000_000_000L,
			9_000_000_000L,
			9_000_000_000L,
			9_000_000_000L,
			9_000_000_000L,
			9_000_000_000L,
			9_000_000_000L,
			9_000_000_000L
		}, 3, false, 0, 0, 0, false, 0, 0, 0, 0);
	}

	static Map<Integer, Integer> bag(boolean mage, int mana)
	{
		final Map<Integer, Integer> b = new HashMap<>();
		b.put(AiBrain.GHP, 1000); // Core 05.12: plenty (the stock constants are gone - AiSupply).
		b.put(AiBrain.CP_POTION, 200);
		b.put(AiBrain.shotOf(mage, 3), 10_000);
		b.put(736, 10);
		b.put(AiRevive.RES_SCROLL, 10);
		if (mana > 0)
		{
			b.put(AiBrain.MANA_POTION, mana);
		}
		return b;
	}

	public static void main(String[] args)
	{
		try
		{
			AiData.loadKb();
			check(AiBrain.gmBotPrice(AiBrain.MANA_POTION) == 3000, "Mana Potion costs the bots 3 000 in the GM shop");
			check(AiBrain.isGmShopItem(AiBrain.MANA_POTION), "Mana Potion: GM shop");
			check(AiBrain.gmBotPrice(AiBrain.GHP) == 900, "GHP: the reference price 900 (Core 05.12 - was free)");
			check(AiBrain.gmBotPrice(1060) == -1, "Lesser Healing Potion is not a GM shop item");
			check(AiBrain.use(AiBrain.MANA_POTION, false, Set.of()) == AiBrain.Use.KEEP, "Mana Potion stays in the bag (never sold / stored)");
			check(AiBrain.itemName(AiBrain.MANA_POTION).equals("Mana Potion"), "name");
			check(AiClan.MANA_PRICE == 3000, "the clan's errand for the Bishops pays 3 000 too");
			final AiBrain.Profile mage = AiBrain.profile(List.of(12, 11, 10));
			final AiBrain.Profile fighter = AiBrain.profile(List.of(88, 2, 1, 0));
			check(mage.mage() && !fighter.mage(), "profiles: Sorcerer mage, Duelist fighter");
			check(AiBrain.manaSiegeStock(mage) == 500, "siege stock: caster 500");
			check(AiBrain.manaSiegeStock(fighter) == 200, "siege stock: fighter 200");
			// Core 07.12b (user quiz 07.12): the mana potions are a line of the consumables (AiSupply.catalogue) of the mystics only - the
			// old top-up of every class to 20 for at most 10 % of the cash (Core 27.11f) is gone.
			AiSupply.Line line = null;
			for (AiSupply.Line l : AiSupply.lines(snap(60, mage, 5_000_000, bag(true, 0), Map.of()), AiSupply.Rates.NONE))
			{
				if (l.itemId() == AiBrain.MANA_POTION)
				{
					line = l;
				}
			}
			check((line != null) && (line.group() == AiSupply.Group.CP) && (line.target() > 0), "a mage has the mana potion line (along the way), stock " + (line == null ? "-" : line.target()));
			// Rich mage with none: buys the line's stock.
			AiBrain.TripPlan t = AiBrain.planTrip(snap(60, mage, 5_000_000, bag(true, 0), Map.of()));
			System.out.println("     plan: " + t.reason());
			check((line != null) && (t.supplies().getOrDefault(AiBrain.MANA_POTION, 0) == line.target()), "rich mage 0 -> buys the stock of the line");
			// A third of the stock or more: nothing (the line's top-up rule).
			t = AiBrain.planTrip(snap(60, mage, 5_000_000, bag(true, line == null ? 20 : line.topUpBelow()), Map.of()));
			check(!t.supplies().containsKey(AiBrain.MANA_POTION), "a third of the stock in the bag - no mana potions");
			// Has 20: nothing.
			t = AiBrain.planTrip(snap(60, mage, 5_000_000, bag(true, 20), Map.of()));
			check(!t.supplies().containsKey(AiBrain.MANA_POTION), "20 in the bag - no mana potions");
			// The gift: 500 - nothing.
			t = AiBrain.planTrip(snap(60, fighter, 5_000_000, bag(false, 500), Map.of()));
			check(!t.supplies().containsKey(AiBrain.MANA_POTION), "500 (gift) - no mana potions");
			// A fighter does not buy them any more.
			t = AiBrain.planTrip(snap(60, fighter, 5_000_000, bag(false, 0), Map.of()));
			System.out.println("     fighter plan: " + t.reason());
			check(!t.supplies().containsKey(AiBrain.MANA_POTION), "a rich fighter with none - no mana potions (not a mystic)");
			// The bank is never used for them.
			t = AiBrain.planTrip(snap(60, mage, 0, bag(true, 0), Map.of(57, 50_000_000)));
			check(!t.supplies().containsKey(AiBrain.MANA_POTION), "0 cash, 50 kk in the bank - no mana potions from the bank");
			// No own trip for them.
			check(AiBrain.tripNeed(snap(60, mage, 5_000_000, bag(true, 0), Map.of())) == null, "0 mana potions do not start a trip");
			check(!AiBrain.tripUrgent(snap(60, mage, 5_000_000, bag(true, 0), Map.of())), "0 mana potions - not urgent");
		}
		catch (Throwable e)
		{
			e.printStackTrace();
			bad++;
		}
		System.out.println(bad == 0 ? "ALL OK, " + ok + " checks" : "FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
