package org.l2jmobius.gameserver.aibots;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Core 05.12 / 06.12 harness (user quiz 05.12, 06.12): rational restock of the consumables (AiSupply) on the real kb - prices (reference, nothing
 * free), hours of stock by income / cost, the thresholds (a third - along the way, an eighth - a trip of its own), the budget (the first
 * hour from the bank, the rest from SupplySharePercent of the bag, never more than the need), the meter, the decision point, the user's
 * numbers for a necromancer's Cursed Bone (x1 / x25 / x100+), the plans of AiBrain without freebies. Core 07.12 (user quiz 07.12): a
 * share of 10-30 % once (no ping-pong), one HP line of all HP potions and the best lower one where the level's is not sold, an item not
 * sold anywhere - 2 h without a trip of its own. User 25.12: a party for an hour of farm (60 minutes to join, 15 to ask, 10 to leave), a loan
 * of a clanmate for that hour and its repayment in parts. Run from a folder with data/aibots/kb (the kb\*.json); classes of the module
 * and the core in the classpath. The argument - the folder of the module's sources (the wiring by text, left out without it). The record
 * of a debt over a restart writes data/aibots/memory: only where that folder does not exist (never in the folder of the server).
 */
public class SupplyTest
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

	static long[] worn()
	{
		final long[] w = new long[12];
		java.util.Arrays.fill(w, 9_000_000_000L);
		return w;
	}

	static AiBrain.Snapshot snap(int level, AiBrain.Profile p, int adena, Map<Integer, Integer> bag, Map<Integer, Integer> wh, int grade, boolean bow, Map<Integer, AiSupply.Use> reagents)
	{
		return new AiBrain.Snapshot(level, p, adena, bag, wh, worn(), grade, bow, 0, 0, 0, false, 0, 0, 0, 0, reagents);
	}

	static AiSupply.Line line(List<AiSupply.Line> lines, int id)
	{
		for (AiSupply.Line l : lines)
		{
			if (l.itemId() == id)
			{
				return l;
			}
		}
		return null;
	}

	static long fight(AiSupply.Meter m, long t, long ms)
	{
		for (long e = 0; e < ms; e += 3_000)
		{
			t += 3_000;
			m.tick(t, true);
		}
		return t;
	}

	static long idle(AiSupply.Meter m, long t, long ms)
	{
		for (long e = 0; e < ms; e += 3_000)
		{
			t += 3_000;
			m.tick(t, false);
		}
		return t;
	}

	/** User 25.12: what a snapshot holds of an item with the plan bought. */
	static AiSupply.Line bought(AiBrain.Snapshot s, AiSupply.Rates r, AiSupply.Plan pl, int id)
	{
		final AiSupply.Line l = line(AiSupply.lines(s, r), id);
		return new AiSupply.Line(id, l.group(), l.perHour(), l.price(), l.target(), l.topUpBelow(), l.tripBelow(), l.urgentBelow(), l.have() + pl.buy().getOrDefault(id, 0), 0);
	}

	static void partyHour(AiBrain.Profile fighter, AiBrain.Profile mage, AiBrain.Profile necro)
	{
		System.out.println("P15 a party for an hour of farm (user 25.12): 60 minutes to join, 15 to ask, 10 to leave - never earlier");
		check((AiSupply.PARTY_STOCK_MIN == 60) && (AiSupply.PARTY_ASK_MIN == 15) && (AiSupply.PARTY_LEAVE_MIN == 10), "60 / 15 / 10 minutes");
		final AiSupply.Rates none = AiSupply.Rates.NONE; // 1 350 soulshots and 10 potions an hour, a stock of 4 h.
		check(AiSupply.shortOf(snap(50, fighter, 0, Map.of(1463, 1_350, AiBrain.GHP, 10), Map.of(), 1, false, Map.of()), none, 60) == null, "1 350 soulshots and 10 potions - exactly an hour: joins (0 CP potions do not matter)");
		final AiSupply.Line shots = AiSupply.shortOf(snap(50, fighter, 0, Map.of(1463, 1_349, AiBrain.GHP, 10), Map.of(), 1, false, Map.of()), none, 60);
		check((shots != null) && (shots.itemId() == 1463) && (shots.minutesLeft() == 59), "one soulshot less - 59 minutes: to town first");
		final AiSupply.Line potions = AiSupply.shortOf(snap(50, fighter, 0, Map.of(1463, 900, AiBrain.GHP, 3), Map.of(), 1, false, Map.of()), none, 60);
		check((potions != null) && (potions.itemId() == AiBrain.GHP) && (potions.minutesLeft() == 18), "40 min of soulshots, 18 of potions - the potions run out first");
		check(AiSupply.shortOf(snap(50, fighter, 0, Map.of(1463, 338, AiBrain.GHP, 3), Map.of(), 1, false, Map.of()), none, 15) == null, "15 minutes of everything - does not ask its party yet");
		check(AiSupply.shortOf(snap(50, fighter, 0, Map.of(1463, 337, AiBrain.GHP, 3), Map.of(), 1, false, Map.of()), none, 15) != null, "less than 15 - asks");
		final AiSupply.Rates rich = new AiSupply.Rates(Map.of(1463, 1_350.0, AiBrain.GHP, 10.0, AiBrain.CP_POTION, 0.0), 50_000_000);
		final AiBrain.Snapshot shots44 = snap(50, fighter, 1_000_000, Map.of(1463, 1_000, AiBrain.GHP, 200), Map.of(), 1, false, Map.of());
		check((AiSupply.needed(shots44, rich, 1_000_000, 0) != null) && (AiSupply.leavesFor(shots44, rich, 1_000_000, 0) == null), "a stock of 12 h, 44 minutes left: a trip on its own (an eighth is 90 minutes), but it does not leave a party (was: it left)");
		int early = 0;
		int looked = 0;
		for (double income : new double[] { -1, 0, 100_000, 50_000_000 })
		{
			for (int have = 0; have <= 3_000; have += 25)
			{
				final AiSupply.Line l = AiSupply.leavesFor(snap(50, fighter, 1_000_000, Map.of(1463, have, AiBrain.GHP, 200), Map.of(), 1, false, Map.of()), new AiSupply.Rates(rich.perHour(), income), 1_000_000, 0);
				looked++;
				early += (l != null) != (have < 225) ? 1 : 0;
			}
		}
		check((early == 0) && (looked > 400), "whatever the stock, it leaves below 225 soulshots (10 minutes) and never earlier (" + looked + " bags, " + early + " wrong)");
		check(AiSupply.leavesFor(snap(50, fighter, 0, Map.of(1463, 0, AiBrain.GHP, 200), Map.of(), 1, false, Map.of()), rich, 0, 0) == null, "no money - it does not leave: the town would give nothing");
		check(AiSupply.shortOf(snap(50, fighter, 0, Map.of(1463, 0, AiBrain.GHP, 10), Map.of(), 1, false, Map.of()), new AiSupply.Rates(Map.of(), -1, Set.of(1463)), 60) == null, "an item no town sold lately keeps nobody from a party");
		final AiBrain.Snapshot water = snap(78, mage, 5_000_000, Map.of(3952, 5_000, AiBrain.GHP, 200, AiBrain.CP_POTION, 100), Map.of(), 5, false, Map.of(8874, new AiSupply.Use(AiSupply.Group.FIGHT, 30)));
		check(AiSupply.shortOf(water, none, 60) == null, "neither does holy water (20 000 a piece)");

		System.out.println("P15b the trip and the loan bring that hour");
		final AiSupply.Rates poor = new AiSupply.Rates(Map.of(1463, 1_350.0, AiBrain.GHP, 10.0, AiBrain.CP_POTION, 0.0), 1_000); // 2 h of stock, a third - 40 minutes
		final AiBrain.Snapshot window = snap(50, fighter, 1_000_000, Map.of(1463, 1_000, AiBrain.GHP, 20), Map.of(), 1, false, Map.of());
		check(AiSupply.lines(window, poor).stream().anyMatch(l -> (l.itemId() == 1463) && (l.have() > l.topUpBelow())) && (AiSupply.plan(window, poor, 1_000_000, 0, false).buy().getOrDefault(1463, 0) == 1_700), "44 minutes, above a third of 2 h: bought to the full stock (was: not bought - no party for ever)");
		check(AiSupply.plan(snap(50, fighter, 1_000_000, Map.of(1463, 1_350, AiBrain.GHP, 20), Map.of(), 1, false, Map.of()), poor, 1_000_000, 0, false).buy().isEmpty(), "an hour in the bag - a trip buys nothing, as before");
		check(AiSupply.lack(snap(50, fighter, 0, Map.of(), Map.of(), 1, false, Map.of()), none, 60) == ((1_350 * 10) + (10 * 900)), "nothing in the bag, no adena: 1 350 soulshots and 10 potions - 22 500 short");
		check(AiSupply.lack(snap(50, fighter, 22_499, Map.of(), Map.of(), 1, false, Map.of()), none, 60) == 1, "22 499 adena - exactly 1 short");
		check(AiSupply.lack(snap(50, fighter, 22_500, Map.of(), Map.of(), 1, false, Map.of()), none, 60) == 0, "22 500 - no loan");
		check(AiSupply.lack(snap(50, fighter, 0, Map.of(), Map.of(57, 22_500), 1, false, Map.of()), none, 60) == 0, "the bank pays them too");
		final Map<Integer, AiSupply.Use> bones = Map.of(2508, new AiSupply.Use(AiSupply.Group.FIGHT, 60));
		final AiSupply.Rates bonesRate = new AiSupply.Rates(Map.of(2508, 300.0, 3948, 800.0, AiBrain.GHP, 10.0, AiBrain.CP_POTION, 0.0), 1_000);
		check(AiSupply.lack(snap(50, necro, 0, Map.of(), Map.of(57, 50_000_000), 1, false, bones), bonesRate, 60) == (300 * 240), "...but not the attack reagents");
		final long lack = AiSupply.lack(snap(50, necro, 0, Map.of(), Map.of(), 1, false, bones), bonesRate, 60);
		final AiBrain.Snapshot lent = snap(50, necro, (int) lack, Map.of(), Map.of(), 1, false, bones);
		final AiSupply.Plan pl = AiSupply.plan(lent, bonesRate, lack, 0, false);
		System.out.println("     a necromancer with a loan of " + lack + ": " + pl.why());
		check((pl.cost() <= lack) && AiSupply.lasts(bought(lent, bonesRate, pl, 2508), 60) && AiSupply.lasts(bought(lent, bonesRate, pl, 3948), 60) && AiSupply.lasts(bought(lent, bonesRate, pl, AiBrain.GHP), 60), "the loan buys an hour of everything, the bones too");
		check(AiSupply.cost(snap(50, fighter, 0, Map.of(1463, 5_400, AiBrain.GHP, 30), Map.of(), 1, false, Map.of()), none, Integer.MAX_VALUE) == (10 * 900), "what the full stock still costs: 10 potions");
	}

	static void loan() throws Exception
	{
		System.out.println("P16 a loan of a clanmate (user 25.12): who may lend, the parts, one at a time, the record");
		check(AiSupplyShare.spareAdena(100_000, 5_000, 20_000, 60_000, 10_000) == 25_000, "a lender keeps the road, its own stock and what its bank lacks to its profession fund: 25 000 of 100 000");
		check(AiSupplyShare.spareAdena(100_000, 5_000, 20_000, 60_000, 500_000) == 75_000, "the fund is in the bank - 75 000");
		check(AiSupplyShare.spareAdena(10_000, 5_000, 20_000, 0, 0) < 0, "a poor one lends nothing");
		final AiSupplyShare.Debt d = new AiSupplyShare.Debt("Turgrim", 10_000, 10_000, 1_900_000_000_000L);
		check((AiSupplyShare.payment(d, 20_000) == 10_000) && (AiSupplyShare.payment(d, 5_000_000) == 10_000), "twice the debt is free - all of it, never more");
		check(AiSupplyShare.payment(d, 6_000) == 3_000, "less - half of what is free");
		check((AiSupplyShare.payment(d, 4_999) == 0) && (AiSupplyShare.payment(d, 0) == 0) && (AiSupplyShare.payment(d, -50_000) == 0), "a part below a quarter of the loan - farms on; below its own hour - pays nothing");
		AiSupplyShare.Debt left = d;
		long paid = 0;
		int parts = 0;
		while ((left != null) && (parts < 100))
		{
			final long now = AiSupplyShare.payment(left, 8_000);
			paid += now;
			parts++;
			left = left.after(now);
		}
		check((left == null) && (paid == 10_000) && (parts > 1), "8 000 free each time: paid off in " + parts + " parts, " + paid + " in all");
		check(d.equals(AiSupplyShare.Debt.of(d.text())), "the record is read as it was written: " + d.text());
		check((AiSupplyShare.Debt.of("") == null) && (AiSupplyShare.Debt.of(null) == null) && (AiSupplyShare.Debt.of("Turgrim|x|1|1") == null) && (AiSupplyShare.Debt.of("Turgrim|0|100|1") == null) && (AiSupplyShare.Debt.of("|5|5|5") == null), "nothing, a broken record, a paid one - no debt");
		String mirror = AiSupplyShare.lent("", "Fenka", 5_000);
		mirror = AiSupplyShare.lent(mirror, "Dimok", 700);
		mirror = AiSupplyShare.lent(mirror, "Fenka", 1_000);
		check(AiSupplyShare.lentOf(mirror).equals(Map.of("Fenka", 1_000L, "Dimok", 700L)), "the lender's side: " + mirror);
		check(AiSupplyShare.lent(AiSupplyShare.lent(mirror, "Fenka", 0), "Dimok", 0).isEmpty(), "paid off - nothing is left of it");
		if (java.nio.file.Files.exists(AiPersona.DIR))
		{
			System.out.println("     the record over a restart: left out, " + AiPersona.DIR.toAbsolutePath() + " exists");
			return;
		}
		final AiBot debtor = new AiBot("LoanDebtor");
		final AiBot lender = new AiBot("LoanLender");
		check(!AiSupplyShare.handed(lender, debtor, 9_000, "телепорт к квесту") && (AiSupplyShare.debt(debtor) == null), "a gift for a quest is no debt");
		check(AiSupplyShare.handed(lender, debtor, 9_000, AiSupplyShare.LOAN), "9 000 handed over as a loan");
		check((AiSupplyShare.debt(debtor).left() == 9_000) && AiSupplyShare.debt(debtor).lender().equals("LoanLender") && (AiSupplyShare.lentOf(lender.getPersona().career(AiSupplyShare.LENT_KEY, "")).get("LoanDebtor") == 9_000L), "written on both sides");
		check(AiSupplyShare.handed(debtor, lender, 4_000, AiSupplyShare.REPAY) && (AiSupplyShare.debt(debtor).left() == 5_000), "4 000 paid back - 5 000 left");
		debtor.getPersona().save();
		lender.getPersona().save();
		final AiSupplyShare.Debt read = AiSupplyShare.Debt.of(AiPersona.load("LoanDebtor").career(AiSupplyShare.DEBT_KEY, ""));
		check((read != null) && (read.left() == 5_000) && (read.total() == 9_000) && read.lender().equals("LoanLender"), "after a restart the debtor remembers: " + read);
		check(AiSupplyShare.lentOf(AiPersona.load("LoanLender").career(AiSupplyShare.LENT_KEY, "")).equals(Map.of("LoanDebtor", 5_000L)), "...and the lender");
		check(!AiSupplyShare.handed(debtor, new AiBot("LoanOther"), 1_000, AiSupplyShare.REPAY) && (AiSupplyShare.debt(debtor).left() == 5_000), "only the lender is paid");
		check(AiSupplyShare.handed(debtor, lender, 5_000, AiSupplyShare.REPAY) && (AiSupplyShare.debt(debtor) == null) && lender.getPersona().career(AiSupplyShare.LENT_KEY, "").isEmpty(), "paid off - both sides are clean, a new loan is possible");
	}

	/** The wiring by text; a copy without the part is caught. */
	static void wiring(java.nio.file.Path src) throws Exception
	{
		System.out.println("P17 the wiring");
		final Map<String, List<String>> parts = Map.of(
			"AiGroup.java", List.of("AiSupply.shortOf(s, rates, AiSupply.PARTY_STOCK_MIN);", "AiSupplyShare.borrow(_bot, p, low, lack, now)", "AiSupply.shortOf(s, rates, AiSupply.PARTY_ASK_MIN);", "AiSupply.leavesFor(s, rates,", "if (AiSupplyShare.repayTick(_bot, p, now))", "AiSignsCrew.wish(_bot, p) == null ? partyLater(p, now) != null : stocksUp(p, now)"),
			"AiMeet.java", List.of("if (AiSupplyShare.handed(m.donor, m.asker, got, m.purpose))"),
			"AiQuestMates.java", List.of("if (!b.getGroup().packReady(o, now))", "if (bot.getGroup().stocksUp(p, now))"),
			"AiBotManager.java", List.of("isBot(requestor) ? bot.getGroup().partyLater(target,", "bot.getGroup().stockWarning(target)"),
			"AiSupplyShare.java", List.of("final Debt old = debt(bot);\n\t\tif (old != null)", "&& (debt(b) == null)", "handed(bot, lender, AiSocial.giveAdena(me, lp, pay), REPAY)"));
		for (Map.Entry<String, List<String>> e : parts.entrySet())
		{
			final String text = java.nio.file.Files.readString(src.resolve(e.getKey())).replace("\r\n", "\n");
			for (String part : e.getValue())
			{
				check(text.contains(part) && !text.replace(part, "").contains(part), e.getKey() + ": " + part.replaceAll("\\s+", " "));
			}
		}
		// The debt has one writer.
		try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.list(src))
		{
			for (java.nio.file.Path f : files.filter(x -> x.toString().endsWith(".java")).toList())
			{
				if (!f.endsWith("AiSupplyShare.java") && java.nio.file.Files.readString(f).matches("(?s).*(DEBT_KEY|LENT_KEY|supply\\.debt|supply\\.lent).*"))
				{
					check(false, f.getFileName() + " touches the record of a loan");
				}
			}
		}
	}

	public static void main(String[] args)
	{
		try
		{
			AiData.loadKb();
			AiKb.load();
			final AiBrain.Profile fighter = AiBrain.profile(List.of(88, 2, 1, 0)); // Duelist
			final AiBrain.Profile mage = AiBrain.profile(List.of(12, 11, 10)); // Sorcerer
			final AiBrain.Profile necro = AiBrain.profile(List.of(13, 11, 10)); // Necromancer
			check(!fighter.mage() && mage.mage() && necro.mage(), "profiles");

			System.out.println("P1 prices: the reference price, nothing free, no bot discount");
			check(AiBrain.gmBotPrice(1463) == 10, "Soulshot D in the GM shop: 10 (was free)");
			check(AiBrain.gmBotPrice(3949) == 90, "Blessed Spiritshot C: 90");
			check(AiBrain.gmBotPrice(1345) == 10, "Shining Arrow: 10");
			check(AiBrain.gmBotPrice(AiBrain.GHP) == 900, "Greater Healing Potion: 900 (was free for bots, 2 000 for players)");
			check(AiBrain.gmBotPrice(AiBrain.CP_POTION) == 500, "Greater CP Potion: 500");
			check(AiBrain.gmBotPrice(AiBrain.MANA_POTION) == 3000, "Mana Potion: the user's 3 000");
			check(AiBrain.gmBotPrice(2508) == 240, "Cursed Bone: 240 in the GM shop (was only Cema in Giran)");
			check(AiBrain.gmBotPrice(5589) == 100, "Energy Stone: 100");
			check(AiBrain.gmBotPrice(1459) == 3000, "Crystal C: 3 000 (was free for the summoners)");
			check(AiBrain.gmBotPrice(AiBrain.SPIRIT_ORE) == 400, "Spirit Ore: 400 (was 1 adena for bots)");
			check(AiBrain.gmBotPrice(AiBrain.GEMSTONE_C) == 3000, "Gemstone C: 3 000 (was free)");
			check(AiBrain.gmBotPrice(1060) == -1, "Lesser Healing Potion: a grocer's, not the GM shop's");
			check(AiBrain.botPrice(AiBrain.SPIRIT_ORE, 400) == 400, "a merchant's ore: his price for bots too");
			check(AiBrain.isShot(1463) && AiBrain.isShot(6645) && !AiBrain.isShot(17) && AiBrain.isArrow(17), "isShot / isArrow");
			final AiData.Gear anyC = AiData.getAllGear().stream().filter(g -> g.gmShop() && (g.grade() == 2)).findFirst().orElse(null);
			check((anyC != null) && (anyC.gmPrice() == anyC.price()), "C gear in the GM shop at the reference price (" + (anyC == null ? "-" : anyC.name() + " " + anyC.gmPrice()) + ")");
			check(AiLife.botCraftFeePercent() == 100, "the crafters' fee: 100 % for the bots");
			check((AiBrain.BOT_PROFESSION_FEE_2 == 250_000) && (AiBrain.BOT_PROFESSION_FEE_3 == 25_000_000), "professions: the 2nd 250 000, the 3rd 25 000 000 for the bots (Core 07.12b)");

			System.out.println("P2 hours of stock: base x income / cost, 2 .. 12");
			check(AiSupply.hours(10_000, -1) == 4, "income unknown - 4 h");
			check(AiSupply.hours(10_000, 10_000) == 4, "cost = income - 4 h");
			check(AiSupply.hours(10_000, 20_000) == 8, "cost = half the income - 8 h");
			check(AiSupply.hours(10_000, 1_000_000) == 12, "rich - at most 12 h");
			check(AiSupply.hours(100_000, 10_000) == 2, "poor - at least 2 h");
			check(AiSupply.hours(0, 10_000) == 12, "nothing costs anything - 12 h");
			check((AiSupply.nice(37) == 40) && (AiSupply.nice(301) == 350) && (AiSupply.nice(2_401) == 2_500) && (AiSupply.nice(12_001) == 12_500) && (AiSupply.nice(0.3) == 1), "round stocks");

			System.out.println("P3 the user's Cursed Bone numbers (necromancer, Death Spike measured 300 / h)");
			final Map<Integer, AiSupply.Use> boneSkill = Map.of(2508, new AiSupply.Use(AiSupply.Group.FIGHT, AiSupply.skillUse(1, false, 0)));
			final Map<Integer, Integer> necroBag = new HashMap<>(Map.of(3948, 3_000, AiBrain.GHP, 200, AiBrain.CP_POTION, 100, 2508, 0));
			final Map<Integer, Double> measured = new HashMap<>(Map.of(2508, 300.0, 3948, 800.0, AiBrain.GHP, 10.0, AiBrain.CP_POTION, 0.0));
			final AiBrain.Snapshot necroSnap = snap(50, necro, 1_000_000, necroBag, Map.of(), 1, false, boneSkill);
			double cost = 0;
			for (AiSupply.Line l : AiSupply.lines(necroSnap, new AiSupply.Rates(measured, -1)))
			{
				cost += l.perHour() * l.price();
			}
			System.out.println("     consumables of the necromancer: " + Math.round(cost) + " adena / h");
			final AiSupply.Line x1 = line(AiSupply.lines(necroSnap, new AiSupply.Rates(measured, cost / 4)), 2508);
			final AiSupply.Line x25 = line(AiSupply.lines(necroSnap, new AiSupply.Rates(measured, cost * 2)), 2508);
			final AiSupply.Line x100 = line(AiSupply.lines(necroSnap, new AiSupply.Rates(measured, cost * 10)), 2508);
			System.out.println("     x1  stock " + x1.target() + ", trip below " + x1.tripBelow() + ", along the way below " + x1.topUpBelow());
			System.out.println("     x25 stock " + x25.target() + ", trip below " + x25.tripBelow());
			System.out.println("     x100 stock " + x100.target() + ", trip below " + x100.tripBelow());
			check((x1.target() >= 500) && (x1.target() <= 1_500) && (x1.tripBelow() <= 100), "x1 (income a quarter of the cost): 500-1 500 bones, a trip below ~50-100 (user: <50)");
			check((x25.target() >= 2_000) && (x25.target() <= 3_000) && (x25.tripBelow() >= 250) && (x25.tripBelow() <= 400), "x25 (income twice the cost): 2-3 thousand, a trip below ~300 (user)");
			check((x100.target() >= 3_000) && (x100.target() <= 5_000) && (x100.tripBelow() >= 400) && (x100.tripBelow() <= 600), "x100+ (rich): 3-5 thousand, a trip below ~500 (user)");
			check(x1.group() == AiSupply.Group.FIGHT, "Cursed Bone of Death Spike - an attack reagent (may start a trip)");

			System.out.println("P4 the plan: the first hour from the bank, the rest from half the bag, never more than the need");
			final AiSupply.Rates necroRates = new AiSupply.Rates(measured, cost * 2);
			AiSupply.Plan pl = AiSupply.plan(necroSnap, necroRates, 1_000_000, 0, false);
			System.out.println("     1 000 000 in the bag: " + pl.why());
			check(pl.buy().getOrDefault(2508, 0) == Math.min(x25.target(), 500_000 / 240), "0 bones, 1 000 000 in the bag - the stock " + x25.target() + " as far as half the bag pays (" + (500_000 / 240) + ")");
			check(pl.cost() <= 500_000, "at most 50 % of the bag (" + pl.cost() + ")");
			check(!pl.buy().containsKey(3948), "3 000 spiritshots (above a third of the stock) - none bought");
			pl = AiSupply.plan(necroSnap, necroRates, 50_000, 0, false);
			System.out.println("     50 000 in the bag: " + pl.why());
			final int poorBones = pl.buy().getOrDefault(2508, 0);
			check((poorBones > 0) && (poorBones < x25.target()) && (pl.cost() <= 25_000), "50 000 in the bag - fewer bones (" + poorBones + "), at most 25 000");
			pl = AiSupply.plan(necroSnap, necroRates, 0, 50_000_000, false);
			System.out.println("     0 in the bag, 50 000 000 in the bank: " + pl.why());
			check(pl.buy().getOrDefault(2508, 0) == 0, "the bank does not pay the reagents (only the first hour of shots / HP potions / the pet)");
			final Map<Integer, Integer> emptyMage = new HashMap<>(Map.of(AiBrain.GHP, 200));
			final AiBrain.Snapshot mageEmpty = snap(50, mage, 0, emptyMage, Map.of(), 2, false, Map.of());
			pl = AiSupply.plan(mageEmpty, AiSupply.Rates.NONE, 0, 50_000_000, false);
			System.out.println("     mage, 0 shots, 0 in the bag, 50 kk in the bank: " + pl.why());
			check((pl.buy().getOrDefault(3949, 0) == 800) && (pl.fromBank() == 800L * 90), "the bank pays the first hour of shots only (800 x 90)");
			final AiBrain.Snapshot richFighter = snap(40, fighter, 50_000_000, new HashMap<>(Map.of(AiBrain.GHP, 0, AiBrain.CP_POTION, 0, 1463, 0)), Map.of(), 1, false, Map.of());
			pl = AiSupply.plan(richFighter, new AiSupply.Rates(Map.of(1463, 1_350.0, AiBrain.GHP, 10.0, AiBrain.CP_POTION, 26.0), 1_000), 50_000_000, 0, false);
			System.out.println("     x1 fighter with 50 kk: " + pl.why());
			check((pl.buy().getOrDefault(1463, 0) == 2_700) && (pl.cost() < 100_000), "50 kk, x1 income - 2 h of soulshots (2 700), not millions (" + pl.cost() + ")");
			pl = AiSupply.plan(necroSnap, necroRates, 10_000_000, 0, true);
			System.out.println("     prep, 10 000 000 in the bag: " + pl.why());
			check(pl.buy().containsKey(2508) && pl.buy().containsKey(3948), "before a raid (prep): below 75 % of the stock - bought (3 000 of 6 400 spiritshots too)");
			check(!AiSupply.plan(necroSnap, necroRates, 10_000_000, 0, false).buy().containsKey(3948), "...an ordinary trip leaves 3 000 of 6 400 spiritshots (above a third)");

			System.out.println("P5 trips: an eighth for shots / potions / the pet / attack reagents, never for CP / buff ore, no money - no trip");
			final AiBrain.Snapshot boneLow = snap(50, necro, 1_000_000, new HashMap<>(Map.of(3948, 3_000, AiBrain.GHP, 200, AiBrain.CP_POTION, 100, 2508, x25.tripBelow() - 1)), Map.of(), 1, false, boneSkill);
			String need = AiSupply.need(boneLow, necroRates, 1_000_000, 0);
			System.out.println("     " + need);
			check((need != null) && need.startsWith("Cursed Bone"), "bones below the threshold - a trip of its own");
			check(AiSupply.need(boneLow, necroRates, 0, 0) == null, "no money - no trip");
			final AiBrain.Snapshot boneOk = snap(50, necro, 1_000_000, new HashMap<>(Map.of(3948, 3_000, AiBrain.GHP, 200, AiBrain.CP_POTION, 100, 2508, x25.tripBelow() + 10)), Map.of(), 1, false, boneSkill);
			check(AiSupply.need(boneOk, necroRates, 1_000_000, 0) == null, "bones above the threshold - no trip (user: not while there are some)");
			final AiBrain.Snapshot cpOut = snap(50, fighter, 1_000_000, new HashMap<>(Map.of(1463, 5_000, AiBrain.GHP, 200, AiBrain.CP_POTION, 0)), Map.of(), 1, false, Map.of(AiBrain.SPIRIT_ORE, new AiSupply.Use(AiSupply.Group.BUFF, 18)));
			check(AiSupply.need(cpOut, AiSupply.Rates.NONE, 1_000_000, 0) == null, "0 CP potions, 0 buff ore - no trip (along the way only)");
			final AiBrain.TripPlan cpPlan = AiBrain.planTrip(cpOut);
			check(cpPlan.supplies().containsKey(AiBrain.CP_POTION) && cpPlan.supplies().containsKey(AiBrain.SPIRIT_ORE), "...but a trip tops them up");
			final AiBrain.Snapshot shotsOut = snap(50, fighter, 1_000_000, new HashMap<>(Map.of(1463, 100, AiBrain.GHP, 200, AiBrain.CP_POTION, 100)), Map.of(), 1, false, Map.of());
			check(AiSupply.urgent(shotsOut, AiSupply.Rates.NONE, 1_000_000, 0), "100 soulshots (~4 min) - urgent");
			check(AiBrain.tripUrgent(shotsOut) && (AiBrain.tripNeed(shotsOut) != null), "AiBrain: urgent, needed");

			System.out.println("P6 the meter (Core 06.12): only the hours of fighting, pauses over 2 min dropped, empty items skipped, run out - at least");
			final AiSupply.Meter m = new AiSupply.Meter();
			final Set<Integer> tracked = Set.of(1463, 2508, AiBrain.GHP);
			final long t0 = 1_800_000_000_000L;
			long tm = t0;
			m.tick(tm, false);
			m.mark(tm, Map.of(1463, 5_000, 2508, 1_000, AiBrain.GHP, 0), tracked, 100_000);
			check(!m.due(), "marked - no window yet");
			tm = fight(m, tm, 20 * 60_000L); // 20 min of monsters
			tm = idle(m, tm, 90_000L); // 1.5 min to the next one - hunting, counts
			tm = fight(m, tm, 60_000L);
			System.out.println("     20 min + a pause of 1.5 min + 1 min: " + String.format(java.util.Locale.ROOT, "%.3f", m.fightHours()) + " h");
			check(Math.abs(m.fightHours() - (22.5 / 60)) < 0.002, "a pause under 2 min between monsters counts (22.5 min)");
			tm = idle(m, tm, 40 * 60_000L); // a quest / the town / AFK for 40 min
			tm = fight(m, tm, 3_000L);
			check(Math.abs(m.fightHours() - (22.55 / 60)) < 0.002, "40 min without a fight - not counted (" + String.format(java.util.Locale.ROOT, "%.1f", m.fightHours() * 60) + " min)");
			check(!m.due() && !m.observe(tm, Map.of(1463, 4_000, 2508, 900, AiBrain.GHP, 0), tracked, 120_000), "22.6 min of fighting - not a window yet (an hour of wall time passed)");
			tm = fight(m, tm, 447_000L); // to exactly 30 min of fighting
			check(m.due(), "30 min of fighting - a window");
			check(m.observe(tm, Map.of(1463, 2_975, 2508, 850, AiBrain.GHP, 0), tracked, 145_000), "the window is measured");
			AiSupply.Rates r = m.rates();
			System.out.println("     " + m.describe());
			check((Math.round(r.of(1463, -1)) == 4_050) && (Math.round(r.of(2508, -1)) == 300) && (Math.round(r.income()) == 90_000), "2 025 soulshots / 150 bones / 45 000 adena in 30 min of fighting - 4 050, 300, 90 000 an hour");
			check(r.of(AiBrain.GHP, -1) == -1, "0 potions at the mark - could not be used, no measure (was: 0 an hour, never bought again)");
			tm = fight(m, tm, 30 * 60_000L);
			m.observe(tm, Map.of(1463, 2_975, 2508, 0, AiBrain.GHP, 0), tracked, 145_000);
			r = m.rates();
			check((Math.round(r.of(1463, -1)) == 2_025) && (Math.round(r.of(2508, -1)) == 1_700), "no soulshots used - halved; bones run out (850 in 30 min) - at least 1 700, not the average");
			m.observe(fight(m, tm, 30 * 60_000L), Map.of(1463, 3_100, 2508, 0, AiBrain.GHP, 0), tracked, 145_000);
			check((Math.round(m.rates().of(1463, -1)) == 2_025) && (Math.round(m.rates().of(2508, -1)) == 1_700), "soulshots looted (more than the mark) / bones 0 at the mark - the window says nothing of them");

			System.out.println("P9 estimates before a measure (Core 06.12): the reuse of a buff, a summon is not an attack");
			check(AiSupply.skillUse(2, true, 3_600_000) == 2, "Salvation (2 water, reuse 1 h) - 2 an hour (was 12 = 240 000 adena)");
			check(AiSupply.skillUse(1, true, 3_600_000) == 1, "Soul of the Phoenix - 1 an hour (was 6)");
			check(AiSupply.skillUse(40, true, 1_200_000) == 120, "Chant of Victory (40 ore, reuse 20 min) - 120 an hour (was 240)");
			check(AiSupply.skillUse(3, true, 6_000) == 18, "a short buff - still 6 casts an hour");
			check(AiSupply.skillUse(1, false, 6_000) == 60, "Death Spike - 60 an hour");
			check(AiSupply.summonUse(52) == 104, "Mass Summon Storm Cubic (52 crystals D) - 2 summons an hour, 104 (was 2 340)");
			check(AiSupply.summonUse(4) == 8, "a necromancer's corpse servant (4 crystals C) - 8 an hour (was 180 = 540 000 adena)");

			System.out.println("P10 stock (Core 06.12): ore / soul ore / energy stones / bones at least 500 (rich up to 1 500), expensive 3-20, no trip");
			check(AiSupply.stock(AiBrain.SPIRIT_ORE, 18, 2, true) == 500, "Spirit Ore for buffs (18 / h), a poor bot (2 h) - 500");
			check(AiSupply.stock(AiBrain.SOUL_ORE, 18, 12, true) == 1_500, "Soul Ore, a rich bot (12 h) - 1 500");
			check(AiSupply.stock(AiSupply.ENERGY_STONE, 180, 4, true) == 750, "Energy Stone of a Gladiator measured 180 / h, 4 h - 750 (the use is above 500)");
			check(AiSupply.stock(AiSupply.ENERGY_STONE, 180, 4, false) == 500, "...before the first measure - 500 (the floor, not the estimate)");
			check(AiSupply.stock(AiSupply.CURSED_BONE, 300, 8, true) == 2_400, "Cursed Bone 300 / h, 8 h - 2 400 (05.12 numbers kept)");
			check(AiSupply.stock(8874, 2, 2, true) == 4, "holy water measured 2 / h, a poor bot - 4");
			check(AiSupply.stock(8874, 2, 12, true) == 20, "holy water, a rich bot - at most 20");
			check(AiSupply.stock(8874, 0.2, 2, true) == 3, "holy water barely used - at least 3");
			check(AiSupply.stock(8874, 7.5, 4, false) == 3, "holy water before the first measure - 3 (not 30 x 20 000 blind)");
			check(AiSupply.stock(1459, 8, 4, false) == 40, "crystals C (3 000) - by the use, no floor (40)");
			final Map<Integer, AiSupply.Use> cardinalSkills = Map.of(8874, new AiSupply.Use(AiSupply.Group.FIGHT, AiSupply.skillUse(1, false, 120_000)));
			final AiBrain.Snapshot cardinal = snap(78, mage, 5_000_000, new HashMap<>(Map.of(3952, 5_000, AiBrain.GHP, 200, AiBrain.CP_POTION, 100, 8874, 0)), Map.of(), 5, false, cardinalSkills);
			final AiSupply.Line water = line(AiSupply.lines(cardinal, AiSupply.Rates.NONE), 8874);
			System.out.println("     Cardinal, Cleanse: holy water stock " + water.target() + ", trip below " + water.tripBelow());
			check((water.target() == 3) && (water.tripBelow() == 0), "Cardinal, no measure yet: holy water 3, never a trip of its own");
			check(AiSupply.need(cardinal, AiSupply.Rates.NONE, 5_000_000, 0) == null, "0 holy water - no trip for it");
			check(AiBrain.planTrip(cardinal).supplies().getOrDefault(8874, 0) == water.target(), "...a trip for something else brings " + water.target());
			final Map<Integer, AiSupply.Use> paladinSkills = Map.of(AiBrain.SOUL_ORE, new AiSupply.Use(AiSupply.Group.FIGHT, AiSupply.skillUse(10, false, 20_000)));
			final AiBrain.Snapshot paladin = snap(55, fighter, 1_000_000, new HashMap<>(Map.of(1465, 5_000, AiBrain.GHP, 200, AiBrain.CP_POTION, 100, AiBrain.SOUL_ORE, 0)), Map.of(), 3, false, paladinSkills);
			final AiSupply.Line soul = line(AiSupply.lines(paladin, AiSupply.Rates.NONE), AiBrain.SOUL_ORE);
			System.out.println("     Paladin, Banish Undead (estimate " + Math.round(soul.perHour()) + " / h): Soul Ore stock " + soul.target() + ", trip below " + soul.tripBelow());
			check((soul.target() == 500) && (soul.tripBelow() <= 100), "Paladin, no measure yet: Soul Ore 500 (the estimate 450 / h is not trusted), a trip below ~75");
			final AiSupply.Line soulRich = line(AiSupply.lines(paladin, new AiSupply.Rates(Map.of(AiBrain.SOUL_ORE, 20.0), 1_000_000)), AiBrain.SOUL_ORE);
			check(soulRich.target() == 1_500, "Paladin, measured 20 / h, rich (12 h) - 1 500");

			System.out.println("P11 resurrection (Core 06.12): one reviver per body");
			check((AiRevive.rank(true, true, 500) < AiRevive.rank(true, false, 100)) && (AiRevive.rank(true, false, 800) < AiRevive.rank(false, true, 50)) && (AiRevive.rank(false, false, 100) < AiRevive.rank(false, false, 300)), "a skill before a scroll, a healer before the others, the nearer first");
			final long now = System.currentTimeMillis();
			check(!AiRevive.bookedByOther(77, "A", now), "a free body");
			AiRevive.book(77, "A", now + 9_000);
			check(AiRevive.bookedByOther(77, "B", now) && !AiRevive.bookedByOther(77, "A", now), "booked by A - B leaves it, A goes on");
			check(!AiRevive.bookedByOther(77, "B", now + 10_000), "the cast broke - after its time the body is free");
			AiRevive.book(78, "A", now + 9_000);
			AiRevive.release("A");
			check(!AiRevive.bookedByOther(78, "B", now), "A stopped (a fight) - its body is free at once");
			check(AiRevive.seen(90, now) == now && AiRevive.seen(90, now + 3_000) == now && AiRevive.seen(90, now + (6 * 60_000L)) == now + (6 * 60_000L), "the first sight of a body; 5 min later - a new death");
			boolean noSiegeBlessed = true;
			for (java.lang.reflect.Method mm : AiRevive.class.getDeclaredMethods())
			{
				noSiegeBlessed &= !mm.getName().equals("siegeScrolls");
			}
			check(noSiegeBlessed, "no Blessed Scrolls bought for a siege (user 06.12)");

			System.out.println("P12 a donor in the party / clan (Core 06.12b): only the ones near, the most spare first, the next after a refusal");
			check(AiSupplyShare.HAND_OVER_RANGE == 150, "the hand-over range is AiSocial.giveItem's 150");
			final List<AiSupplyShare.Offer> farRich = List.of(new AiSupplyShare.Offer(5_000, 3_000), new AiSupplyShare.Offer(300, 80));
			check(java.util.Arrays.equals(AiSupplyShare.donorOrder(farRich, 100), new int[]
			{
				1
			}), "a rich donor 3 000 away - never chosen; the poorer one 80 away - chosen (was: the far one, a refusal, a silent trip)");
			check(AiSupplyShare.donorOrder(List.of(new AiSupplyShare.Offer(5_000, 151)), 1).length == 0, "151 away - out of range (giveItem refuses above 150)");
			check(AiSupplyShare.donorOrder(List.of(new AiSupplyShare.Offer(5_000, 150)), 1).length == 1, "exactly 150 away - in range");
			final List<AiSupplyShare.Offer> order = List.of(new AiSupplyShare.Offer(200, 50), new AiSupplyShare.Offer(900, 120), new AiSupplyShare.Offer(500, 10), new AiSupplyShare.Offer(700, 900), new AiSupplyShare.Offer(400, 100));
			check(java.util.Arrays.equals(AiSupplyShare.donorOrder(order, 100), new int[]
			{
				1,
				2,
				4,
				0
			}), "the order of the tries: 900, 500, 400, 200 (the far 700 left out) - " + java.util.Arrays.toString(AiSupplyShare.donorOrder(order, 100)));
			final List<AiSupplyShare.Offer> ties = List.of(new AiSupplyShare.Offer(300, 120), new AiSupplyShare.Offer(300, 40), new AiSupplyShare.Offer(300, 40));
			check(java.util.Arrays.equals(AiSupplyShare.donorOrder(ties, 100), new int[]
			{
				1,
				2,
				0
			}) && java.util.Arrays.equals(AiSupplyShare.donorOrder(ties, 100), AiSupplyShare.donorOrder(ties, 100)), "an equal spare - the nearer first, then the list order, the same every time");
			check(AiSupplyShare.donorOrder(List.of(new AiSupplyShare.Offer(99, 10), new AiSupplyShare.Offer(50, 20)), 100).length == 0, "a spare below the threshold (100) - nobody, the chat asks");
			check(AiSupplyShare.donorOrder(List.of(new AiSupplyShare.Offer(100, 10)), 100).length == 1, "a spare equal to the threshold - a donor");
			check(AiSupplyShare.donorOrder(List.of(new AiSupplyShare.Offer(0, 10)), 1).length == 0, "nothing to spare (threshold at least 1) - nobody");
			check(AiSupplyShare.donorOrder(List.of(), 1).length == 0, "nobody in the party / clan - nobody, the chat asks");

			System.out.println("P12b a share (Core 07.12, user quiz 07.12): once, a random 10-30 % of the donor's stock, no ping-pong");
			check((AiSupplyShare.SHARE_MIN_PCT == 10) && (AiSupplyShare.SHARE_MAX_PCT == 30) && (AiSupplyShare.SHARE_PAUSE_MS == 30 * 60_000L), "10-30 %, a pause of 30 min");
			check((AiSupplyShare.share(3_130, 10) == 313) && (AiSupplyShare.share(3_130, 30) == 939), "Fenka's 3 130 Beast Soulshots: 313-939 (was: all 3 130)");
			check((AiSupplyShare.share(23_708, 10) == 2_370) && (AiSupplyShare.share(23_708, 30) == 7_112), "Turgrim's 23 708 SS C: 2 370-7 112 (was: all of them)");
			check((AiSupplyShare.share(0, 30) == 0) && (AiSupplyShare.share(-5, 30) == 0) && (AiSupplyShare.share(9, 10) == 0), "nothing held / too little - 0");
			int pMin = 100;
			int pMax = 0;
			for (int i = 0; i < 20_000; i++)
			{
				final int pc = AiSupplyShare.sharePercent();
				pMin = Math.min(pMin, pc);
				pMax = Math.max(pMax, pc);
			}
			check((pMin == 10) && (pMax == 30), "the random percent covers 10..30, both ends (" + pMin + ".." + pMax + " in 20 000 draws)");
			final int bss = AiPet.BEAST_SOULSHOT;
			final long ts = 1_900_000_000_000L;
			check(AiSupplyShare.mayGive("Fenka", bss, ts) && AiSupplyShare.mayAsk("Fenka", bss, ts) && AiSupplyShare.mayGive("Fenis", bss, ts), "before a share - everyone may give and ask");
			AiSupplyShare.noteShare("Fenka", "Fenis", bss, ts);
			check(!AiSupplyShare.mayAsk("Fenka", bss, ts + 4_000), "Fenka gave Beast Soulshots - 4 s later she does not ask them back (06-07.12: asked x3 614)");
			check(!AiSupplyShare.mayGive("Fenis", bss, ts + 4_000), "Fenis got them by a share - he does not give them back (no ping-pong)");
			check(!AiSupplyShare.mayGive("Fenka", bss, ts + (29 * 60_000L)), "Fenka does not give them again within 30 min (once)");
			check(AiSupplyShare.mayAsk("Fenis", bss, ts + 4_000), "Fenis may still ask others for more");
			check(AiSupplyShare.mayGive("Fenka", 1463, ts + 4_000) && AiSupplyShare.mayAsk("Fenka", 1463, ts + 4_000), "another item - no pause");
			check(AiSupplyShare.mayGive("Fenka", bss, ts + (30 * 60_000L)) && AiSupplyShare.mayAsk("Fenka", bss, ts + (30 * 60_000L)) && AiSupplyShare.mayGive("Fenis", bss, ts + (30 * 60_000L)), "after 30 min - free again");
			AiSupplyShare.noteShare("Turgrim", "Dimok", 1464, ts);
			check(!AiSupplyShare.mayAsk("Turgrim", 1464, ts + 45_000) && !AiSupplyShare.mayGive("Dimok", 1464, ts + 45_000), "Turgrim -> Dimok SS C: no asking back after 45 s, Dimok does not hand them back");

			System.out.println("P13 HP potions (Core 07.12, user quiz 07.12): one line of all HP potions, the best lower one where the level's is not sold");
			check(AiSupply.HP_POTIONS.equals(List.of(1060, 1061, AiBrain.GHP)), "the HP line: Lesser, Healing, Greater (AiBrain.potionFor)");
			final AiBrain.Snapshot hp30 = snap(30, fighter, 1_000_000, new HashMap<>(Map.of(1463, 5_000, 1060, 40, 1061, 5, AiBrain.GHP, 2)), Map.of(), 1, false, Map.of());
			check(AiSupply.have(hp30, 1061) == 47, "a bot of 30 with 40 Lesser + 5 Healing + 2 Greater holds 47 HP potions (was: 5)");
			check(line(AiSupply.lines(hp30, AiSupply.Rates.NONE), 1061).have() == 47, "...and its HP line says so");
			check(AiSupply.have(hp30, 1463) == 5_000, "the shots are counted as before");
			check(AiSupply.hpStandIn(1061, id -> id == 1060) == 1060, "a village (Lesser only) - Lesser Healing instead of Healing");
			check(AiSupply.hpStandIn(1061, id -> true) == 1061, "the level's potion sold here - itself");
			check(AiSupply.hpStandIn(1061, id -> id == AiBrain.GHP) == -1, "never a stronger one than the level's (Greater for a bot of 30)");
			check(AiSupply.hpStandIn(AiBrain.GHP, id -> (id == 1060) || (id == 1061)) == 1061, "a bot of 40+ without the GM shop - the best of the lower ones (Healing)");
			check((AiSupply.hpStandIn(1060, id -> false) == -1) && (AiSupply.hpStandIn(1463, id -> false) == -1) && (AiSupply.hpStandIn(1463, id -> true) == 1463), "nothing sold - -1; not an HP potion - no stand-in");
			check(!AiKb.sellersOf(1061).contains(30004) && AiKb.sellersOf(1060).contains(30004), "kb: merchant 30004 sells Lesser Healing, not Healing");
			check(AiSupply.hpStandIn(1061, id -> AiKb.shopPrice(30004, id) > 0) == 1060, "kb: at merchant 30004 a bot of 20-39 buys Lesser Healing");
			final AiSupply.Meter hm = new AiSupply.Meter();
			final Set<Integer> hpTracked = AiSupply.tracked(hp30);
			check(hpTracked.contains(1061) && !hpTracked.contains(1060), "the meter follows the level's id (1061)");
			long th = 1_800_000_000_000L;
			hm.tick(th, false);
			hm.mark(th, Map.of(1060, 40, 1061, 0), hpTracked, 100_000);
			th = fight(hm, th, 30 * 60_000L);
			check(hm.observe(th, Map.of(1060, 34, 1061, 0), hpTracked, 100_000) && (Math.round(hm.rates().of(1061, -1)) == 12), "Healing 0, drinks the Lesser it bought instead: 6 in 30 min - the HP line uses 12 / h (was: no measure)");
			th = fight(hm, th, 30 * 60_000L);
			hm.observe(th, Map.of(1061, 5, AiBrain.GHP, 14, 1060, 34), hpTracked, 100_000);
			th = fight(hm, th, 30 * 60_000L);
			hm.observe(th, Map.of(1061, 5, AiBrain.GHP, 8, 1060, 34), hpTracked, 100_000);
			final double hpRate = hm.rates().of(1061, -1);
			check(hpRate > 0, "Healing untouched, Greater drunk first (AiBot): the use is counted, not 0 (" + Math.round(hpRate) + " / h)");
			check(line(AiSupply.lines(hp30, hm.rates()), 1061) != null, "...so the HP line never disappears (lines: 'the meter saw no use')");

			System.out.println("P14 not sold (Core 07.12, user quiz 07.12): 2 h without an own trip / urgency for it, still bought along the way");
			check(AiSupply.UNSOLD_PAUSE_MS == 2 * 60 * 60_000L, "the pause is 2 h");
			final AiBrain.Snapshot hpOut = snap(30, fighter, 1_000_000, new HashMap<>(Map.of(1463, 5_000, 1061, 0)), Map.of(), 1, false, Map.of());
			final AiSupply.Meter um = new AiSupply.Meter();
			final long tu = 1_800_000_000_000L;
			final AiSupply.Line hpLow = AiSupply.needed(hpOut, um.rates(tu), 1_000_000, 0);
			check((hpLow != null) && (hpLow.itemId() == 1061) && AiSupply.urgent(hpOut, um.rates(tu), 1_000_000, 0), "0 HP potions - a trip of its own, urgent");
			um.unsold(1061, tu + AiSupply.UNSOLD_PAUSE_MS);
			final AiSupply.Rates ur = um.rates(tu + 60_000);
			check(ur.unsold().contains(1061), "a trip could not buy Healing - paused");
			check(AiSupply.needed(hpOut, ur, 1_000_000, 0) == null, "no trip of its own for it (was: a new trip every ~2 min, 287 empty)");
			check(!AiSupply.urgent(hpOut, ur, 1_000_000, 0), "not urgent either");
			check((AiBrain.tripNeed(hpOut, ur) == null) && !AiBrain.tripUrgent(hpOut, ur), "AiBrain.tripNeed / tripUrgent (and AiGroup through AiSupply.needed) do not send it to town");
			check(AiSupply.plan(hpOut, ur, 1_000_000, 0, false).buy().getOrDefault(1061, 0) > 0, "a trip for something else still buys it along the way");
			check(AiSupply.needed(hpOut, um.rates(tu + AiSupply.UNSOLD_PAUSE_MS), 1_000_000, 0) != null, "after 2 h - a trip again");
			check(um.rates(tu + AiSupply.UNSOLD_PAUSE_MS).unsold().isEmpty() && AiSupply.Rates.NONE.unsold().isEmpty(), "the pause is gone from the rates");

			System.out.println("P14b a stand-in not bought pauses the HP line of the level (Core 07.12, review 07.12)");
			check(AiSupply.pauseIds(1060).equals(Set.of(1060, 1061, AiBrain.GHP)) && AiSupply.pauseIds(AiBrain.GHP).equals(Set.of(1060, 1061, AiBrain.GHP)), "an HP potion pauses the whole HP line");
			check(AiSupply.pauseIds(1463).equals(Set.of(1463)), "another item - itself only");
			final AiSupply.Meter sm = new AiSupply.Meter();
			sm.unsold(1060, tu + AiSupply.UNSOLD_PAUSE_MS); // the SHOP list held Lesser Healing instead of Healing, not bought
			final AiSupply.Rates sr = sm.rates(tu + 60_000);
			check(sr.unsold().contains(1061), "Lesser Healing (the stand-in) not bought - the line of the level (Healing) is paused");
			check((AiSupply.needed(hpOut, sr, 1_000_000, 0) == null) && !AiSupply.urgent(hpOut, sr, 1_000_000, 0), "needed / urgent do not raise a trip for the HP line");
			check((AiBrain.tripNeed(hpOut, sr) == null) && !AiBrain.tripUrgent(hpOut, sr), "AiBrain.tripNeed / tripUrgent neither");
			check(AiSupply.plan(hpOut, sr, 1_000_000, 0, false).buy().getOrDefault(1061, 0) > 0, "...still bought along the way");
			final AiSupply.Meter sm2 = new AiSupply.Meter();
			sm2.unsold(1463, tu + AiSupply.UNSOLD_PAUSE_MS);
			check(!sm2.rates(tu).unsold().contains(1061) && (AiSupply.needed(hpOut, sm2.rates(tu), 1_000_000, 0) != null), "soulshots paused - the HP line is not");

			System.out.println("P7 the decision point: the code without a director, the director's valid answer, a broken one");
			final AiSupply.Decision d = new AiSupply.Decision("Test", "supply trip", List.of("go", "wait"), 0, "facts");
			check(AiSupply.decide(null, d) == 0, "no director - the code's 0");
			AiSupply.director = x -> 1;
			check(AiSupply.decide(null, d) == 1, "the director's 1");
			AiSupply.director = x -> 7;
			check(AiSupply.decide(null, d) == 0, "an invalid answer - the code's");
			AiSupply.director = x ->
			{
				throw new IllegalStateException("model down");
			};
			check(AiSupply.decide(null, d) == 0, "a failing director - the code's");
			AiSupply.director = null;

			System.out.println("P8 AiBrain.planTrip: nothing free any more");
			final AiBrain.TripPlan t = AiBrain.planTrip(snap(45, fighter, 300_000, new HashMap<>(Map.of(1463, 0, AiBrain.GHP, 0, AiBrain.CP_POTION, 0, 736, 4, AiRevive.RES_SCROLL, 5)), Map.of(), 1, false, Map.of()));
			System.out.println("     " + t.reason());
			check(t.supplies().getOrDefault(1463, 0) > 0, "soulshots planned");
			check(t.reason().contains("each"), "with their price (no 'free')");
			check(!t.reason().contains("free"), "no free items");
			final AiBrain.TripPlan broke = AiBrain.planTrip(snap(45, fighter, 0, new HashMap<>(Map.of(1463, 0, AiBrain.GHP, 0)), Map.of(), 1, false, Map.of()));
			check(broke.supplies().isEmpty(), "0 adena - nothing planned (was: 10 000 free soulshots and 1 000 GHP)");
			check(AiSupply.reserve(1463, AiSupply.SOULSHOTS_PER_HOUR) == 5_400, "AiShots keeps 4 h of soulshots (5 400) before it sells");

			partyHour(fighter, mage, necro);
			loan();
			if (args.length > 0)
			{
				wiring(java.nio.file.Path.of(args[0]));
			}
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
