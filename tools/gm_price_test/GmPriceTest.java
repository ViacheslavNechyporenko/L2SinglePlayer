package org.l2jmobius.gameserver.aibots;

import java.util.List;
import java.util.Map;

/**
 * Owner report 11.12 (quiz 11.12) harness: the bots sell strictly cheaper than the GM shop, by the GM shop's live price. Checks the pure
 * parts: the cap (AiBazaar.gmCap / underGm / worthUnderGm) and the price index from multisell lines (AiMultisell.gmPriceIndex). No game,
 * no database, no KB, no datapack - the multisell lines are built by hand as AiMultisell.GmList records.
 * <p>
 * Run: {@code powershell -NoProfile -ExecutionPolicy Bypass -File tools\gm_price_test\run.ps1} (compiles the module with JDK 27).
 * The last line: "GM PRICE TEST ALL OK, N" or "GM PRICE TEST FAILED: N of M".
 */
public class GmPriceTest
{
	static int ok;
	static int bad;

	static final int ADENA = 57;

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

	static AiMultisell.GmPart part(int id, long count)
	{
		return new AiMultisell.GmPart(id, count, 0);
	}

	static AiMultisell.GmEntry line(List<AiMultisell.GmPart> pay, List<AiMultisell.GmPart> got)
	{
		return new AiMultisell.GmEntry(pay, got);
	}

	static AiMultisell.GmEntry adenaLine(long adena, int itemId, long count)
	{
		return line(List.of(part(ADENA, adena)), List.of(part(itemId, count)));
	}

	public static void main(String[] args)
	{
		try
		{
			capChecks();
			indexChecks();
		}
		catch (Throwable t)
		{
			bad++;
			System.out.println("FAIL exception: " + t);
			t.printStackTrace(System.out);
		}
		System.out.println(bad == 0 ? "GM PRICE TEST ALL OK, " + ok : "GM PRICE TEST FAILED: " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	static void capChecks()
	{
		// ---- the case of the owner's report: Crystal D at 824 while the GM shop has it at 650.
		check(AiBazaar.underGm(824, 650, 0.0) == 487, "greed 0: 824 -> 75% of 650 = 487 (got " + AiBazaar.underGm(824, 650, 0.0) + ")");
		check(AiBazaar.underGm(824, 650, 0.5) == 552, "greed 0.5: 824 -> 85% of 650 = 552 (got " + AiBazaar.underGm(824, 650, 0.5) + ")");
		check(AiBazaar.underGm(824, 650, 1.0) == 617, "greed 1: 824 -> 95% of 650 = 617 (got " + AiBazaar.underGm(824, 650, 1.0) + ")");
		check(AiBazaar.underGm(824, 650, -3.0) == 487, "greed under 0 counts as 0");
		check(AiBazaar.underGm(824, 650, 7.0) == 617, "greed over 1 counts as 1");

		// ---- a price under the cap stays; not in the GM shop (-1) - unchanged.
		check(AiBazaar.underGm(400, 650, 1.0) == 400, "a price under the cap is not changed (400)");
		check(AiBazaar.underGm(487, 650, 0.0) == 487, "a price equal to the cap is not changed (487)");
		check(AiBazaar.underGm(824, -1, 0.0) == 824, "GM shop does not sell it (-1) - unchanged");
		check(AiBazaar.underGm(Long.MAX_VALUE, -1, 1.0) == Long.MAX_VALUE, "-1 leaves even a huge price");
		check(AiBazaar.underGm(0, 650, 0.0) == 0, "zero is a legal price - stays 0");

		// ---- strictly under the GM shop's price for every gm > 1 and every greed.
		boolean under = true;
		String first = "";
		for (long gm = 2; gm <= 5000; gm++)
		{
			for (double g = 0; g <= 1.0001; g += 0.1)
			{
				final long r = AiBazaar.underGm(gm * 10, gm, g);
				if ((r >= gm) || (r < 1))
				{
					under = false;
					first = first.isEmpty() ? "gm " + gm + " greed " + g + " -> " + r : first;
				}
			}
		}
		check(under, "gm 2..5000, greed 0..1: the result is always under gm and at least 1" + (first.isEmpty() ? "" : " (first bad: " + first + ")"));
		check(AiBazaar.underGm(10_000_000_000L, 9_000_000_000L, 1.0) < 9_000_000_000L, "a price in the billions stays under gm");
		check(AiBazaar.underGm(3, 2, 1.0) == 1, "gm 2: the cap is 1");

		// ---- gm = 1 (and 0): a lot never goes under 1 adena (assumption) - the cap is 1; a lower price stays.
		check(AiBazaar.underGm(5, 1, 0.0) == 1, "gm 1: 5 -> 1");
		check(AiBazaar.underGm(5, 1, 1.0) == 1, "gm 1, greed 1: 5 -> 1");
		check(AiBazaar.underGm(0, 1, 1.0) == 0, "gm 1: 0 stays 0");
		check(AiBazaar.underGm(5, 0, 0.5) == 1, "gm 0 (a free line): 5 -> 1");

		// ---- enchant: the cap is for +0, +12% a level on top.
		check(AiBazaar.gmCap(1000, 1.0, 0) == 950, "gmCap 1000, greed 1, +0 = 950");
		check(AiBazaar.gmCap(1000, 1.0, 2) == 1178, "gmCap 1000, greed 1, +2 = 950 x 1.24 = 1178 (got " + AiBazaar.gmCap(1000, 1.0, 2) + ")");
		check(AiBazaar.underGm(2000, 1000, 0.0, 3) == Math.round(750 * 1.36), "underGm 2000, gm 1000, greed 0, +3 = 750 x 1.36");
		check(AiBazaar.underGm(800, 1000, 0.0, 3) == 800, "+3 under its cap stays");
		check(AiBazaar.gmCap(-1, 0.5, 0) == Long.MAX_VALUE, "gmCap of an item not in the GM shop - no cap");

		// ---- worth to me: at most the GM shop's price (not strictly under), +12% a level.
		check(AiBazaar.worthUnderGm(900, 650, 0) == 650, "worth 900 of a 650 GM item -> 650");
		check(AiBazaar.worthUnderGm(500, 650, 0) == 500, "worth 500 of a 650 GM item stays 500");
		check(AiBazaar.worthUnderGm(900, -1, 0) == 900, "worth of an item not in the GM shop - unchanged");
		check(AiBazaar.worthUnderGm(2000, 1000, 1) == 1120, "worth of a +1 piece: at most 1000 x 1.12");
		check(AiBazaar.worthUnderGm(0, 650, 0) == 0, "worth 0 stays 0");
	}

	static void indexChecks()
	{
		final int crystalD = 1458;
		final int crystalC = 1459;
		final int stackItem = 2000;
		final int bundleItem = 2001;
		final int barterItem = 2002;
		final int forAllItem = 2003;
		final int enchantedItem = 2004;
		final int twoProducts = 2005;
		final int freeItem = 2006;
		final int exactPack = 2007;

		final AiMultisell.GmList crystals = new AiMultisell.GmList(9100403, true, List.of(adenaLine(650, crystalD, 1), adenaLine(3000, crystalC, 1)));
		final AiMultisell.GmList other = new AiMultisell.GmList(9100499, true, List.of(
			adenaLine(2800, crystalC, 1), // cheaper in another GM list - the minimum wins
			adenaLine(1000, stackItem, 300), // 1000 / 300 = 3.33 -> 4
			adenaLine(900, exactPack, 300), // 900 / 300 = 3 exactly
			line(List.of(part(ADENA, 100), part(crystalD, 1)), List.of(part(bundleItem, 1))), // two ingredients - skipped
			line(List.of(part(crystalD, 2)), List.of(part(barterItem, 1))), // not for adena - skipped
			line(List.of(part(ADENA, 100)), List.of(new AiMultisell.GmPart(enchantedItem, 1, 3))), // product +3 - skipped
			line(List.of(part(ADENA, 100)), List.of(part(twoProducts, 1), part(crystalD, 1))), // two products - skipped
			line(List.of(part(ADENA, 100)), List.of(part(-200, 1))), // a special product id - skipped
			adenaLine(0, freeItem, 1))); // a free line - price 0
		final AiMultisell.GmList forAll = new AiMultisell.GmList(1, false, List.of(adenaLine(10, forAllItem, 1), adenaLine(1, crystalD, 1)));

		final Map<Integer, Long> index = AiMultisell.gmPriceIndex(List.of(crystals, other, forAll));
		check(index.get(crystalD) == 650, "one adena ingredient, one product: Crystal D = 650 (the 'for all' list at 1 does not count)");
		check(index.get(crystalC) == 2800, "two GM lists: the minimum (2800 of 3000 / 2800)");
		check(index.get(stackItem) == 4, "a pack of 300 for 1000: a piece rounded up = 4 (got " + index.get(stackItem) + ")");
		check(index.get(exactPack) == 3, "a pack of 300 for 900: a piece = 3");
		check(!index.containsKey(bundleItem), "two ingredients - not a GM shop price");
		check(!index.containsKey(barterItem), "not for adena - not a GM shop price");
		check(!index.containsKey(forAllItem), "a list without <npcs> ('for all') - not the GM shop");
		check(!index.containsKey(enchantedItem), "an enchanted product - skipped");
		check(!index.containsKey(twoProducts), "two products - skipped");
		check(!index.containsKey(-200), "a special product id - skipped");
		check(index.get(freeItem) == 0, "a free line: price 0 (legal, not 'missing')");
		check(index.size() == 5, "exactly 5 items in the index (got " + index.size() + ")");
		check(AiMultisell.gmPriceIndex(List.of()).isEmpty(), "no lists - an empty index");
		check(AiMultisell.gmPriceIndex(List.of(forAll)).isEmpty(), "only a 'for all' list - an empty index");
	}
}
