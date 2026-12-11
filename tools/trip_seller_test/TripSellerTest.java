package org.l2jmobius.gameserver.aibots;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Core 07.12 harness (user quiz 07.12: "the server knows who sells what, with prices - fly to the right merchant"): the choice of the
 * town the SHOP step flies to when nobody in this town sells what is left of the list - AiTrip.sellerTown over AiTrip.TownOffer (the
 * cheapest road among the towns that sell something of the list and whose road and purchase the bag pays; an equal fee - more items,
 * then fewer hops, then the list order). No database, KB or datapack: classes of the module and the core in the classpath.
 */
public class TripSellerTest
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

	static AiTrip.TownOffer town(int town, int fee, int hops, int covered, long cost)
	{
		return new AiTrip.TownOffer(town, fee, hops, covered, cost);
	}

	public static void main(String[] args)
	{
		try
		{
			System.out.println("T1 nothing to fly to");
			check(AiTrip.sellerTown(List.of(), 1_000_000) == -1, "no town sells it - no flight");
			check(AiTrip.sellerTown(List.of(town(5, 0, 1, 0, 0)), 1_000_000) == -1, "a town that sells nothing of the list - not a candidate");

			System.out.println("T2 the cheapest road");
			final List<AiTrip.TownOffer> two = List.of(town(3, 1_000, 1, 1, 4_000), town(7, 0, 2, 1, 4_000));
			check(AiTrip.sellerTown(two, 1_000_000) == 1, "a free road (two town hops) before a 1 000 one");
			check(AiTrip.sellerTown(List.of(town(3, 2_500, 2, 1, 100), town(7, 900, 1, 1, 9_000), town(9, 1_800, 1, 1, 100)), 1_000_000) == 1, "the road fee decides, not the purchase");

			System.out.println("T3 the money: the road and the purchase");
			check(AiTrip.sellerTown(two, 4_000) == 1, "exactly the free road + the purchase (4 000) - flies");
			check(AiTrip.sellerTown(two, 3_999) == -1, "1 adena short of the purchase - no flight (the list is dropped, the item paused)");
			final List<AiTrip.TownOffer> dearRoad = List.of(town(3, 3_000, 1, 1, 4_000), town(7, 6_000, 2, 1, 1_000));
			check(AiTrip.sellerTown(dearRoad, 7_000) == 0, "both cost 7 000 - the cheaper road");
			check(AiTrip.sellerTown(dearRoad, 6_999) == -1, "neither affordable");
			check(AiTrip.sellerTown(List.of(town(3, 0, 1, 1, 50_000), town(7, 1_000, 1, 1, 5_000)), 10_000) == 1, "the cheap road's purchase is too dear - the town the bag pays");
			check(AiTrip.sellerTown(two, -500) == -1, "below the road reserve (negative money) - no flight");

			System.out.println("T4 ties");
			check(AiTrip.sellerTown(List.of(town(3, 0, 1, 1, 100), town(7, 0, 1, 2, 300)), 1_000_000) == 1, "an equal fee - the town that sells more of the list");
			check(AiTrip.sellerTown(List.of(town(3, 0, 3, 2, 100), town(7, 0, 1, 2, 300)), 1_000_000) == 1, "an equal fee and items - fewer hops");
			check(AiTrip.sellerTown(List.of(town(3, 0, 1, 2, 100), town(7, 0, 1, 2, 300), town(8, 0, 1, 2, 50)), 1_000_000) == 0, "all equal - the first of the list, the same every time");
			check(AiTrip.sellerTown(List.of(town(3, 0, 1, 2, 100), town(7, 0, 1, 2, 300)), 1_000_000) == AiTrip.sellerTown(List.of(town(3, 0, 1, 2, 100), town(7, 0, 1, 2, 300)), 1_000_000), "deterministic");

			System.out.println("T5 what a flight is for (Core 07.12, review 07.12): not the paused items, not the Scroll: Recovery");
			final Map<Integer, Integer> list = new LinkedHashMap<>();
			final int healing = AiBrain.potionFor(30);
			final int soe = AiBrain.SOE; // any other item of a list - the Scroll of Escape constant of AiBrain
			final int cp = AiBrain.CP_POTION;
			final int recovery = AiBrain.recoveryFor(30);
			list.put(healing, 40);
			list.put(soe, 4);
			list.put(cp, 60);
			list.put(recovery, 3);
			final Set<Integer> hpLine = AiSupply.pauseIds(healing);
			check(AiTrip.flightItems(list, Set.of(), recovery).equals(Map.of(healing, 40, soe, 4, cp, 60)), "nothing paused - all but the Recovery scroll (the RECOVERY step flies for it)");
			check(AiTrip.flightItems(list, hpLine, recovery).equals(Map.of(soe, 4, cp, 60)), "the HP line paused - no flight for the potions (bought where the bot is anyway)");
			check(AiTrip.flightItems(list, Set.of(healing, soe, cp), recovery).isEmpty(), "everything paused - no flight at all (was: a flight every in-town trip, ~15 min)");
			check(AiTrip.flightItems(Map.of(soe, 0), Set.of(), recovery).isEmpty(), "a count of 0 - nothing to fly for");
			check(list.size() == 4, "the list itself is not changed (the paused items stay for the purchase along the way)");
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
