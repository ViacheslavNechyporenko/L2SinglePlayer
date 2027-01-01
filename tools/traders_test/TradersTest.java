package org.l2jmobius.gameserver.aibots;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * T1 / T3 (owner quiz 14.12) harness: the goods of the Luxury Shop while the GM shop is closed (AiTraders, data\aibots\traders.json).
 * No game, no database, no datapack: the KB is a copy of kb\*.json in data\aibots\kb of the run folder (run.ps1 puts it there).
 * <ul>
 * <li>the defaults (a missing file is made: 728, 5592, 1458 - 1462, ADR-0101 - the gemstones 2130 - 2134, all on, auto prices, format 1);</li>
 * <li>the auto price at the adena rates 0.5 / 1 / 5 / 25 / 100, the rounding up to three significant figures (an own BigDecimal rule
 * and the owner's table at x25);</li>
 * <li>the thresholds and the refusals (a price 0, below the reference one, an unknown item, adena, the count, a cost over int);</li>
 * <li>the file there and back, the records of other NPCs kept, a hand-edited bad price not sold, a broken file not written over;</li>
 * <li>a good switched off -> -1; the GM shop open -> -1 and the counter 50100; closed -> the counter 30098; the Market cap at the Luxury
 * price (AiMultisell.gmPrice -> AiBazaar.gmWorth);</li>
 * <li>readers against a writer;</li>
 * <li>by the text of the sources: the script buys only by AiTraders.buy, AiTraders calls no core, AiMultisell.gmPrice goes to
 * AiTraders.price while closed, AiTrip / AiErrand buy the Luxury goods by AiTraders.buy, the loads in AiBotManager, the overlay
 * 30098.htm is the stock file plus one line; then spoiled copies of the sources that the rules must catch.</li>
 * </ul>
 * Run: {@code powershell -NoProfile -ExecutionPolicy Bypass -File tools\traders_test\run.ps1} (from the run folder, argument - the
 * project folder). The last line: "TRADERS TEST ALL OK (N)" or "TRADERS TEST FAILED: N of M".
 */
public class TradersTest
{
	static int ok;
	static int bad;

	static final int MANA = 728;
	static final int CP = 5592;
	static final int[] CRYSTALS =
	{
		1458,
		1459,
		1460,
		1461,
		1462
	};
	static final int SOULSHOT_D = 1463;
	static final Path FILE = Path.of("data", "aibots", "traders.json");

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

	public static void main(String[] args)
	{
		try
		{
			final Path root = Path.of(args.length > 0 ? args[0] : "..\\..\\..\\..");
			AiData.loadKb();
			AiKb.load();
			check(AiKb.isReady(), "the KB copy is loaded (items.json)");
			shop(false);
			defaultChecks();
			autoChecks();
			thresholdChecks();
			fileChecks();
			brokenChecks();
			counterChecks();
			concurrencyChecks();
			final Map<String, String> src = sources(root);
			textChecks(src, root);
			spoilChecks(src);
		}
		catch (Throwable t)
		{
			bad++;
			System.out.println("FAIL exception: " + t);
			t.printStackTrace(System.out);
		}
		System.out.println(bad == 0 ? "TRADERS TEST ALL OK (" + ok + ")" : "TRADERS TEST FAILED: " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	/** life.ini GmShop of the run folder; the "applied" state set first - no sync, no thread pool. */
	static void shop(boolean open)
	{
		AiGmShop.applied(open);
		AiLife.setValue("GmShop", open ? "true" : "false");
		if (AiGmShop.open() != open)
		{
			throw new IllegalStateException("GmShop could not be set to " + open);
		}
	}

	// ---------------------------------------------------------------- the rule written again here

	/** ref x 1.5 x sqrt(max(1, rate)) rounded up to three significant figures, never below ref x 1.5 (also rounded up) - BigDecimal. */
	static long expected(int ref, double rate)
	{
		final BigDecimal base = BigDecimal.valueOf(ref).multiply(new BigDecimal("1.5"));
		final BigDecimal raw = base.multiply(new BigDecimal(Math.sqrt(Math.max(1, rate)), MathContext.DECIMAL64), MathContext.DECIMAL64);
		return Math.max(sig3(base), sig3(raw));
	}

	static long sig3(BigDecimal v)
	{
		final BigDecimal whole = v.setScale(0, RoundingMode.CEILING);
		if (whole.compareTo(BigDecimal.valueOf(1000)) < 0)
		{
			return whole.longValueExact();
		}
		return whole.round(new MathContext(3, RoundingMode.CEILING)).longValue();
	}

	// ---------------------------------------------------------------- checks

	static void defaultChecks() throws Exception
	{
		check(!Files.exists(FILE), "the run folder has no traders.json yet");
		check(AiTraders.price(MANA) == -1, "before load nothing is sold (not loaded)");
		AiTraders.load(25);
		check(Files.exists(FILE), "load without a file: traders.json made");
		final Object rootJson = AiData.parseJson(Files.readString(FILE, StandardCharsets.UTF_8));
		check(AiData.getInt(rootJson, "format") == 1, "the made file has format 1");
		final List<?> traders = AiData.getList(rootJson, "traders");
		check((traders.size() == 1) && (AiData.getInt(traders.get(0), "npc") == 30098), "one trader record, NPC 30098");
		final List<?> goods = AiData.getList(traders.get(0), "goods");
		final List<Integer> ids = new ArrayList<>();
		boolean allOn = true;
		boolean noPrice = true;
		for (Object g : goods)
		{
			ids.add(AiData.getInt(g, "id"));
			allOn &= AiData.getBoolean(g, "on", false);
			noPrice &= AiData.get(g, "price") == null;
		}
		check(ids.equals(List.of(728, 5592, 1458, 1459, 1460, 1461, 1462, 2130, 2131, 2132, 2133, 2134)), "the defaults: Mana Potion, Greater CP Potion, crystals D - S, gemstones D - S (ADR-0101) (" + ids + ")");
		check(allOn, "the defaults are all on");
		check(noPrice, "the defaults have no price (auto)");
		check(AiData.getString(goods.get(0), "name", "").equals("Mana Potion") && AiData.getString(goods.get(6), "name", "").equals("Crystal: S Grade"), "the names written for the reader (kb\\items.json)");
		check(AiTraders.state().get("error") == null, "the made file: no error");
		check(!ids.contains(SOULSHOT_D) && (AiTraders.price(SOULSHOT_D) == -1), "the ready shots are not sold by default");
		final Map<Integer, String> names = new HashMap<>();
		for (int i = 0; i < AiTraders.DEFAULT_IDS.length; i++)
		{
			names.put(AiTraders.DEFAULT_IDS[i], AiTraders.DEFAULT_NAMES[i]);
		}
		for (Map.Entry<Integer, String> e : names.entrySet())
		{
			final AiKb.Item it = AiKb.getItem(e.getKey());
			check((it != null) && it.name().equals(e.getValue()), "the default " + e.getKey() + " is " + e.getValue() + " in kb\\items.json");
		}
	}

	static void autoChecks()
	{
		final int[] refs =
		{
			3000,
			500,
			650,
			3000,
			9000,
			15000,
			25000
		};
		final int[] goods =
		{
			MANA,
			CP,
			1458,
			1459,
			1460,
			1461,
			1462
		};
		for (int i = 0; i < goods.length; i++)
		{
			check(AiTraders.ref(goods[i]) == refs[i], "the reference price of " + goods[i] + " is " + refs[i] + " (got " + AiTraders.ref(goods[i]) + ")");
		}
		final long[] at25 =
		{
			22_500,
			3_750,
			975, // ADR-1011: the crystals and gemstones - the reference price x 1.5 at any rate.
			4_500,
			13_500,
			22_500,
			37_500
		};
		for (int i = 0; i < goods.length; i++)
		{
			check(AiTraders.auto(goods[i], refs[i], 25) == at25[i], "x25: " + goods[i] + " -> " + at25[i] + " (got " + AiTraders.auto(goods[i], refs[i], 25) + ")");
			check(AiTraders.price(goods[i]) == at25[i], "x25 price() of " + goods[i] + " = " + at25[i] + " (got " + AiTraders.price(goods[i]) + ")");
		}
		for (double rate : new double[]
		{
			0.5,
			1,
			5,
			25,
			100
		})
		{
			for (int ref : refs)
			{
				check(AiTraders.auto(ref, rate) == expected(ref, rate), "auto(" + ref + ", x" + rate + ") = " + expected(ref, rate) + " (got " + AiTraders.auto(ref, rate) + ")");
				check(AiTraders.auto(ref, rate) >= (ref * 3L + 1) / 2, "auto(" + ref + ", x" + rate + ") is not below ref x 1.5");
			}
		}
		check(AiTraders.auto(3000, 0.5) == 4_500 && AiTraders.auto(3000, 1) == 4_500, "x0.5 counts as x1: Mana 4 500");
		check(AiTraders.auto(3000, 0) == 4_500, "x0 counts as x1 (0 is a legal rate, never cheaper)");
		check(AiTraders.auto(3000, 100) == 45_000 && AiTraders.auto(25000, 100) == 375_000, "x100: Mana 45 000, crystal S 375 000");
		check(AiTraders.auto(3000, 5) == 10_100 && AiTraders.auto(500, 5) == 1_680 && AiTraders.auto(650, 5) == 2_190, "x5: 10 062 -> 10 100, 1 677 -> 1 680, 2 180 -> 2 190");
		check(AiTraders.auto(0, 25) == -1 && AiTraders.auto(-3, 25) == -1, "no reference price - no auto price");
		check(AiTraders.auto(1, 25) == 8, "a reference price 1 at x25: 7.5 -> 8");
		check(AiTraders.up3(1) == 1 && AiTraders.up3(999) == 999 && AiTraders.up3(1000) == 1000 && AiTraders.up3(1001) == 1010 && AiTraders.up3(4875) == 4880 && AiTraders.up3(99_999) == 100_000 && AiTraders.up3(112_500) == 113_000, "up3: 1, 999, 1000, 1001 -> 1010, 4875 -> 4880, 99 999 -> 100 000, 112 500 -> 113 000");
	}

	static void thresholdChecks()
	{
		check(contains(AiTraders.setPrice(1459, 0), "1 adena"), "a price 0 is refused (" + AiTraders.setPrice(1459, 0) + ")");
		check(AiTraders.setPrice(1459, -5) != null, "a negative price is refused");
		check(contains(AiTraders.setPrice(1459, 2999), "reference"), "a price below the reference 3 000 is refused (" + AiTraders.setPrice(1459, 2999) + ")");
		check(AiTraders.price(1459) == 4_500, "a refused price changes nothing (4 500)");
		check(AiTraders.setPrice(1459, 3000) == null && AiTraders.price(1459) == 3000, "a price equal to the reference one is taken");
		check(AiTraders.setPrice(1459, 30_000) == null && AiTraders.price(1459) == 30_000, "an own price 30 000");
		check(AiTraders.resetPrice(1459) == null && AiTraders.price(1459) == 4_500, "back to auto: 4 500");
		check(contains(AiTraders.setPrice(SOULSHOT_D, 100), "not in the list"), "a price of a good not in the list is refused");
		check(AiTraders.setOn(1460, false) == null && AiTraders.price(1460) == -1, "a good switched off: -1");
		check(AiTraders.offers().stream().noneMatch(o -> o.id() == 1460) && (AiTraders.offers().size() == 11), "the window shows the 11 goods on");
		check(contains(AiTraders.buy(null, null, 1460, 1), "not sold"), "buying a good switched off is refused");
		check(AiTraders.setOn(1460, true) == null && AiTraders.price(1460) == 13_500, "switched on again: 13 500");
		check(contains(AiTraders.add(57, -1), "Adena"), "adena is not added");
		check(contains(AiTraders.add(1458, -1), "already"), "a good twice is not added");
		check(contains(AiTraders.add(99_999_999, -1), "no item"), "an item the KB does not know is not added");
		check(AiTraders.add(SOULSHOT_D, -1) == null && AiTraders.price(SOULSHOT_D) == 75, "the owner adds Soulshot D: auto 10 x 1.5 x 5 = 75");
		check(AiTraders.remove(SOULSHOT_D) == null && AiTraders.price(SOULSHOT_D) == -1, "removed: -1");
		check(AiTraders.remove(SOULSHOT_D) != null, "removing it again is refused");
		final int noRef = noRefItem();
		check(noRef > 0, "the KB has an item without a reference price (" + noRef + ")");
		if (noRef > 0)
		{
			check(contains(AiTraders.add(noRef, -1), "no reference price"), "an item without a reference price needs an own price");
			check(contains(AiTraders.add(noRef, 0), "1 adena"), "... and 0 is not one");
			check(AiTraders.add(noRef, 5) == null && AiTraders.price(noRef) == 5, "added with an own price 5");
			check(AiTraders.resetPrice(noRef) != null && AiTraders.price(noRef) == 5, "it cannot go back to auto");
			check(AiTraders.remove(noRef) == null, "removed again");
		}
		check(contains(AiTraders.buy(null, null, MANA, 0), "1 to 10,000"), "0 pieces are refused");
		check(contains(AiTraders.buy(null, null, MANA, 10_001), "1 to 10,000"), "10 001 pieces are refused");
		check(contains(AiTraders.buy(null, null, MANA, 10_000), "Nobody"), "10 000 pieces of Mana (225 000 000) pass the checks up to the buyer");
		check(AiTraders.setPrice(1462, 1_000_000) == null && contains(AiTraders.buy(null, null, 1462, 10_000), "Too dear"), "a cost over int (10 000 x 1 000 000) is refused, the cost is a long");
		check(AiTraders.resetPrice(1462) == null, "(crystal S back to auto)");
	}

	/** An item of the KB with no reference price (items.json price 0, no supplies.json price), not adena. */
	static int noRefItem()
	{
		for (int id = 1; id < 20_000; id++)
		{
			if ((id != 57) && (AiKb.getItem(id) != null) && (AiTraders.ref(id) < 0))
			{
				return id;
			}
		}
		return -1;
	}

	static void fileChecks() throws Exception
	{
		check(AiTraders.setPrice(1459, 30_000) == null, "(an own price for the file)");
		check(AiTraders.setOn(5592, false) == null, "(Greater CP Potion off for the file)");
		final String text = Files.readString(FILE, StandardCharsets.UTF_8);
		check(text.contains("\"id\": 1459, \"name\": \"Crystal: C-Grade\", \"on\": true, \"price\": 30000"), "the file carries the own price of crystal C");
		check(text.contains("\"id\": 5592, \"name\": \"Greater CP Potion\", \"on\": false}"), "the file carries the CP potion off, without a price");
		check(!Files.exists(FILE.resolveSibling("traders.json.tmp")), "no temporary file left");
		AiTraders.load(25);
		check(AiTraders.price(1459) == 30_000 && AiTraders.price(5592) == -1 && AiTraders.price(MANA) == 22_500, "read back: crystal C 30 000, CP off, Mana auto");
		AiTraders.load(100);
		check(AiTraders.price(MANA) == 45_000 && AiTraders.price(1459) == 30_000, "load at x100: the auto price follows the rate, the own price stays");
		AiTraders.load(25);
		// A hand edit: a record of another NPC, a price 0, a price below the reference one, a name that lies, a good twice.
		final String hand = "{\"format\": 1, \"traders\": [{\"npc\": 30098, \"goods\": [" //
			+ "{\"id\": 728, \"name\": \"whatever\", \"on\": true}," //
			+ "{\"id\": 1458, \"on\": true, \"price\": 0}," //
			+ "{\"id\": 1459, \"on\": true, \"price\": 100}," //
			+ "{\"id\": 1460, \"on\": true, \"price\": 12.5}," //
			+ "{\"id\": 728, \"on\": false}]}," //
			+ "{\"npc\": 30097, \"goods\": [{\"id\": 1461, \"on\": true}]}]}";
		Files.writeString(FILE, hand, StandardCharsets.UTF_8);
		AiTraders.load(25);
		check(AiTraders.state().get("error") == null, "the hand-edited file is readable");
		check(AiTraders.price(MANA) == 22_500, "a good twice: the first one (on) is used");
		check(AiTraders.price(1458) == -1, "a price 0 in the file: not sold (nothing is given away)");
		check(AiTraders.price(1459) == -1, "a price below the reference one in the file: not sold");
		check(AiTraders.price(1460) == -1, "a price that is not a whole number: not sold");
		check(AiTraders.price(1461) == -1, "the record of NPC 30097 is not used");
		check(AiTraders.setOn(MANA, true) == null, "(a write from the page)");
		final String after = Files.readString(FILE, StandardCharsets.UTF_8);
		check(after.contains("30097") && after.contains("1461"), "the record of NPC 30097 is kept in the file after a write");
		check(after.contains("\"name\": \"Mana Potion\""), "the name is written by the server (the KB name)");
		final Object reread = AiData.parseJson(after);
		check((AiData.getInt(reread, "format") == 1) && (AiData.getList(reread, "traders").size() == 2), "the written file parses: format 1, two records");
		Files.delete(FILE);
		AiTraders.load(25);
		check(AiTraders.price(1459) == 4_500 && AiTraders.offers().size() == 12, "file deleted -> the defaults again");
	}

	static void brokenChecks() throws Exception
	{
		final String broken = "{\"format\": 1, \"traders\": [ broken";
		Files.writeString(FILE, broken, StandardCharsets.UTF_8);
		AiTraders.load(25);
		final Object error = AiTraders.state().get("error");
		check((error instanceof String s) && s.contains("not readable JSON"), "a broken file: the error says so (" + error + ")");
		check(AiTraders.price(MANA) == -1 && AiTraders.offers().isEmpty(), "a broken file: nothing is sold");
		check(Files.readString(FILE, StandardCharsets.UTF_8).equals(broken), "a broken file is not written over by load");
		AiTraders.load(25);
		check(Files.readString(FILE, StandardCharsets.UTF_8).equals(broken), "... nor by a second load (//aibot reload)");
		final String format2 = "{\"format\": 2, \"traders\": []}";
		Files.writeString(FILE, format2, StandardCharsets.UTF_8);
		AiTraders.load(25);
		check((AiTraders.state().get("error") instanceof String s) && s.contains("format"), "another format: the error says so");
		check(AiTraders.price(MANA) == -1 && Files.readString(FILE, StandardCharsets.UTF_8).equals(format2), "another format: nothing is sold, the file is kept");
		check(contains(AiTraders.setOn(MANA, true), "not in the list"), "a broken file has no goods to switch");
		check(AiTraders.add(MANA, -1) == null, "the owner saves from the page (adds Mana)");
		final Path kept = FILE.resolveSibling("traders.json.broken");
		check(Files.exists(kept) && Files.readString(kept, StandardCharsets.UTF_8).equals(format2), "the unreadable file is kept beside it once");
		check(AiTraders.state().get("error") == null && AiTraders.price(MANA) == 22_500 && AiTraders.offers().size() == 1, "after the save: no error, Mana sold");
		Files.delete(kept);
		Files.delete(FILE);
		AiTraders.load(25);
		check(AiTraders.offers().size() == 12, "(the defaults again)");
	}

	static void counterChecks()
	{
		shop(true);
		check(!AiTraders.open(), "the GM shop open: the Luxury Shop does not sell");
		check(AiTraders.price(MANA) == -1 && AiTraders.price(1458) == -1, "the GM shop open: price() = -1");
		check(AiTraders.offers().isEmpty(), "the GM shop open: the window offers nothing");
		check(AiTraders.counterNpc() == 50100 && AiTraders.counterNpc() == AiGmShop.NPC_ID, "the GM shop open: the counter is NPC 50100");
		check(AiTraders.counterPrice(MANA) == AiBrain.gmBotPrice(MANA) && AiTraders.counterPrice(MANA) == 3000, "the GM shop open: the counter price is the GM shop's (Mana 3 000)");
		check(!AiTraders.luxuryAt(30098), "the GM shop open: no Luxury purchase at 30098");
		check(contains(AiTraders.buy(null, null, MANA, 1), "GM Shop"), "the GM shop open: buy is refused");
		check(((Boolean) AiTraders.state().get("open")) == Boolean.FALSE, "state(): open false");
		shop(false);
		check(AiTraders.open() && AiTraders.counterNpc() == 30098, "the GM shop closed: the counter is NPC 30098");
		check(AiTraders.counterPrice(MANA) == 22_500 && AiTraders.counterPrice(57) == -1, "the GM shop closed: the counter price is the Luxury Shop's");
		check(AiTraders.luxuryAt(30098) && !AiTraders.luxuryAt(50100) && !AiTraders.luxuryAt(30097), "the GM shop closed: the Luxury purchase only at 30098");
		check(AiMultisell.gmPrice(1458) == 975 && AiMultisell.gmPrice(57) == -1 && AiMultisell.gmPrice(SOULSHOT_D) == -1, "the Market cap price while closed: Luxury 975, -1 for what it does not sell");
		check(AiBazaar.gmWorth(1458, 0, 100_000) == 975, "the barter worth of crystal D is cut to the Luxury price");
		check(AiBazaar.gmCapped(1458, 0, 100_000, 0.0) < 975, "a bot sells crystal D on the Market under the Luxury price");
		check(AiBazaar.gmWorth(SOULSHOT_D, 0, 900) == 900, "an item the Luxury Shop does not sell is not cut");
		final Map<String, Object> st = AiTraders.state();
		check(((Boolean) st.get("open")) && ((Double) st.get("adenaRate")) == 25.0 && ((List<?>) st.get("goods")).size() == 12, "state(): open, x25, 12 goods");
		@SuppressWarnings("unchecked")
		final Map<String, Object> first = (Map<String, Object>) ((List<?>) st.get("goods")).get(0);
		check(first.keySet().equals(Set.of("id", "name", "on", "price", "auto", "ref", "live")) && first.get("price") == null && Integer.valueOf(22_500).equals(first.get("auto")) && Integer.valueOf(3000).equals(first.get("ref")) && Integer.valueOf(22_500).equals(first.get("live")), "state(): a good {id, name, on, price null, auto, ref, live} " + first);
	}

	static void concurrencyChecks() throws Exception
	{
		final AtomicBoolean stop = new AtomicBoolean();
		final AtomicInteger wrong = new AtomicInteger();
		final AtomicInteger reads = new AtomicInteger();
		final List<Throwable> errors = java.util.Collections.synchronizedList(new ArrayList<>());
		final List<Thread> readers = new ArrayList<>();
		for (int i = 0; i < 4; i++)
		{
			final Thread t = new Thread(() ->
			{
				try
				{
					while (!stop.get())
					{
						final int p = AiTraders.price(1459);
						if ((p != 4_500) && (p != 30_000))
						{
							wrong.incrementAndGet();
						}
						if (AiTraders.offers().size() != 12)
						{
							wrong.incrementAndGet();
						}
						AiTraders.state();
						reads.incrementAndGet();
					}
				}
				catch (Throwable e)
				{
					errors.add(e);
				}
			});
			readers.add(t);
			t.start();
		}
		int writes = 0;
		String failed = null;
		for (int i = 0; i < 200; i++)
		{
			final String r = (i % 2) == 0 ? AiTraders.setPrice(1459, 30_000) : AiTraders.resetPrice(1459);
			if (r != null)
			{
				failed = r;
			}
			writes++;
		}
		stop.set(true);
		for (Thread t : readers)
		{
			t.join(10_000);
		}
		check(failed == null && writes == 200, "the writer wrote 200 times (" + failed + ")");
		check(errors.isEmpty(), "the readers threw nothing " + errors);
		check(wrong.get() == 0 && reads.get() > 0, "the readers saw only whole states (" + reads.get() + " reads, " + wrong.get() + " wrong)");
		check(AiTraders.price(1459) == 4_500, "the last write (back to auto) is the state");
		final Object reread = AiData.parseJson(Files.readString(FILE, StandardCharsets.UTF_8));
		check(AiData.getList(AiData.getList(reread, "traders").get(0), "goods").size() == 12, "the file after the writes is whole");
	}

	static boolean contains(String reason, String part)
	{
		return (reason != null) && reason.contains(part);
	}

	// ---------------------------------------------------------------- the text of the sources

	static Map<String, String> sources(Path root) throws Exception
	{
		final Map<String, String> out = new LinkedHashMap<>();
		try (Stream<Path> files = Files.list(root.resolve("src").resolve("aibots")))
		{
			for (Path f : files.filter(p -> p.getFileName().toString().endsWith(".java")).sorted().toList())
			{
				out.put(f.getFileName().toString(), norm(Files.readString(f, StandardCharsets.UTF_8)));
			}
		}
		out.put("LuxuryGoods.java", norm(Files.readString(root.resolve("src\\datapack\\scripts\\custom\\LuxuryGoods\\LuxuryGoods.java"), StandardCharsets.UTF_8)));
		out.put("30098.htm", norm(Files.readString(root.resolve("src\\datapack\\html\\merchant\\30098.htm"), StandardCharsets.UTF_8)));
		// 29.12 (owner): the stock file is the core's own one; the server's folder holds our overlay after setup 09 (it compared ours with ours).
		final Path core = root.resolve("L2J_Mobius\\L2J_Mobius_CT_0_Interlude\\dist\\game\\data\\html\\merchant\\30098.htm");
		final Path stock = Files.exists(core) ? core : root.resolve("server\\game\\data\\html\\merchant\\30098.htm");
		out.put("stock 30098.htm", Files.exists(stock) ? norm(Files.readString(stock, StandardCharsets.UTF_8)) : "");
		return out;
	}

	static String norm(String text)
	{
		return text.replace("\r\n", "\n");
	}

	/** The body of the first method whose text starts with {@code signature} (balanced braces), or "". */
	static String body(String text, String signature)
	{
		final int at = text == null ? -1 : text.indexOf(signature);
		if (at < 0)
		{
			return "";
		}
		final int open = text.indexOf('{', at);
		int depth = 0;
		for (int i = open; (open >= 0) && (i < text.length()); i++)
		{
			final char c = text.charAt(i);
			if (c == '{')
			{
				depth++;
			}
			else if ((c == '}') && (--depth == 0))
			{
				return text.substring(open, i + 1);
			}
		}
		return "";
	}

	static String code(String text)
	{
		// Comments out: block comments and line comments (no "//" inside the strings these rules look at).
		return text.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
	}

	static Map<String, String> textRules(Map<String, String> src)
	{
		final Map<String, String> r = new LinkedHashMap<>();
		final String script = code(src.getOrDefault("LuxuryGoods.java", ""));
		final Matcher money = Pattern.compile("AiSocial|buyFromNpc|addItem|reduceAdena|destroyItem|transferItem").matcher(script);
		r.put("the script buys only by AiTraders.buy", script.contains("AiTraders.buy(player, npc, id, count)") && !money.find() ? "" : "moves items or adena itself");
		final String onEvent = body(script, "public String onEvent(");
		final int npcCheck = onEvent.indexOf("npc.getId() != AiTraders.LUXURY_NPC");
		final int openCheck = onEvent.indexOf("!AiTraders.open()");
		final int sw = onEvent.indexOf("switch (args[0])");
		r.put("the script: NPC 30098 only, the GM shop open -> its own page, before any event", (npcCheck >= 0) && (openCheck > npcCheck) && (sw > openCheck) && onEvent.contains("These goods are sold by the GM Shop now.") ? "" : "not so");
		r.put("the script: its links call Script LuxuryGoods", script.contains("bypass -h Script LuxuryGoods item ") && script.contains("bypass -h Script LuxuryGoods buy ") && !script.contains("Quest LuxuryGoods") ? "" : "not so");

		final String traders = src.getOrDefault("AiTraders.java", "");
		final Matcher imp = Pattern.compile("(?m)^import\\s+(?!java\\.)(\\S+);").matcher(traders);
		final List<String> core = new ArrayList<>();
		while (imp.find())
		{
			if (!Set.of("org.l2jmobius.gameserver.entity.WorldObject", "org.l2jmobius.gameserver.entity.actor.Player").contains(imp.group(1)))
			{
				core.add(imp.group(1));
			}
		}
		r.put("AiTraders imports only the core types Player / WorldObject", core.isEmpty() ? "" : "imports " + core);
		final String tcode = code(traders);
		final Matcher call = Pattern.compile("\\b(player|npc)\\s*\\.\\s*\\w+\\s*\\(|\\b(World|ThreadPool|Npc|Player|WorldObject|ItemData|RatesConfig)\\s*\\.\\s*\\w+").matcher(tcode);
		r.put("AiTraders calls no core (the player and the NPC are only handed on)", call.find() ? "calls " + call.group() : "");
		r.put("AiTraders.buy hands the purchase to AiSocial.buyFromNpc", body(traders, "public static String buy(").contains("AiSocial.buyFromNpc(player, itemId, count, price, npc)") ? "" : "not so");
		r.put("AiTraders: public final class, writes under one lock", traders.contains("public final class AiTraders") && traders.contains("private static volatile State _state") && traders.contains("StandardCopyOption.ATOMIC_MOVE") ? "" : "not so");

		final String gmPrice = body(src.getOrDefault("AiMultisell.java", ""), "static long gmPrice(int itemId)").replaceAll("\\s+", " ");
		r.put("AiMultisell.gmPrice: closed -> AiTraders.price", gmPrice.startsWith("{ if (!AiGmShop.open()) { return AiTraders.price(itemId);") ? "" : "not so");

		final String trip = src.getOrDefault("AiTrip.java", "");
		r.put("AiTrip: the counter goods at 30098 only by AiTraders.buy", trip.contains("(AiTraders.luxuryAt(npcId) ? AiTraders.buy(me, target, e.getKey(), n) == null : AiSocial.buyFromNpc(me, e.getKey(), n, price, target))") ? "" : "not so");
		final int gmCalls = count(code(trip), "AiBrain.gmBotPrice(");
		final int shopNpc = count(code(trip), "AiBrain.GM_SHOP_NPC");
		r.put("AiTrip: no AiBrain.gmBotPrice left, GM_SHOP_NPC only in the two KB seller lines", (gmCalls == 0) && (shopNpc == 2) ? "" : gmCalls + " gmBotPrice, " + shopNpc + " GM_SHOP_NPC");
		r.put("AiTrip: the flight finds the towns of the counter NPC", trip.contains("AiSocial.townsWith(List.of(AiTraders.counterNpc()))") ? "" : "not so");
		final String errand = src.getOrDefault("AiErrand.java", "");
		r.put("AiErrand: the Luxury goods by AiTraders.buy", errand.contains("luxury ? AiTraders.buy(me, seller, _itemId, n)") ? "" : "not so");
		r.put("AiClanLife: no CLAN_SHOP step while the GM shop is closed", body(src.getOrDefault("AiClanLife.java", ""), "static boolean shopWork(AiBot bot)").contains("AiGmShop.open()") ? "" : "not so");
		final String clanNeed = body(src.getOrDefault("AiClanLife.java", ""), "static String tripNeed(AiBot bot)");
		r.put("AiClanLife: a GM shop errand is dropped while the shop is closed, no trip for it", clanNeed.contains("if (gmShopOnly(e) && !AiGmShop.open())") && clanNeed.contains("AiClan.errandDone(") ? "" : "not so");
		final String chain = src.getOrDefault("AiCraftChain.java", "");
		r.put("AiCraftChain: readyCost and shopSells count only the sellers of AiGmShop.sellers", body(chain, "static int readyCost(").contains("goalCost(s, wish)") && body(chain, "private static long goalCost(").contains("leafPrice(e.getKey())") && body(chain, "private static boolean shopSells(").contains("leafPrice(itemId)") && body(chain, "private static int leafPrice(").contains("AiGmShop.sellers(itemId, sup.sellers())") ? "" : "not so");
		final String brain = src.getOrDefault("AiBrain.java", "");
		r.put("AiBrain: want / recovery plan only what can be bought now (buyable)", (count(code(brain), "buyable(") >= 5) && !code(brain).contains("recovery.sellers().isEmpty()") && body(brain, "private static boolean buyable(").contains("AiGmShop.sellers(s.itemId(), s.sellers())") ? "" : "not so");
		final String manager = src.getOrDefault("AiBotManager.java", "");
		final String reload = body(manager, "case \"reload\":");
		r.put("AiBotManager: AiTraders.load at the start and in //aibot reload", manager.contains("AiTraders.load(adenaRate()); // T1 (owner 14.12)") && reload.contains("AiTraders.load(adenaRate());") ? "" : "not so");
		final String rate = body(manager, "private static double adenaRate()");
		r.put("AiBotManager.adenaRate: RatesConfig.RATE_DROP_AMOUNT_BY_ID of 57, no record -> the common DeathDropAmountMultiplier (as the core)", rate.contains("RatesConfig.RATE_DROP_AMOUNT_BY_ID") && rate.contains("get(57)") && rate.contains("rate == null ? org.l2jmobius.gameserver.config.RatesConfig.RATE_DEATH_DROP_AMOUNT_MULTIPLIER :") ? "" : "not so");

		final String stock = src.getOrDefault("stock 30098.htm", "");
		final String overlay = src.getOrDefault("30098.htm", "");
		final String line = "<a action=\"bypass -h Script LuxuryGoods list\">Buy supplies for adena.</a><br>\n";
		r.put("the overlay 30098.htm is the stock file plus the one link", !stock.isEmpty() && overlay.contains(line) && overlay.replace(line, "").equals(stock) ? "" : "differs");
		return r;
	}

	static int count(String text, String part)
	{
		int n = 0;
		for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
		{
			n++;
		}
		return n;
	}

	static void textChecks(Map<String, String> src, Path root)
	{
		check(src.size() > 100, "the sources read (" + src.size() + " files)");
		check(!src.get("stock 30098.htm").isEmpty(), "the stock server\\game\\data\\html\\merchant\\30098.htm is there (read only)");
		for (Map.Entry<String, String> e : textRules(src).entrySet())
		{
			check(e.getValue().isEmpty(), "text: " + e.getKey() + (e.getValue().isEmpty() ? "" : " - " + e.getValue()));
		}
	}

	static void spoil(Map<String, String> src, String file, String from, String to, String rule)
	{
		final String text = src.getOrDefault(file, "");
		if (!text.contains(from))
		{
			check(false, "spoil " + file + ": the text to spoil is in the file (" + from + ")");
			return;
		}
		final Map<String, String> copy = new HashMap<>(src);
		copy.put(file, text.replace(from, to));
		final String caught = textRules(copy).entrySet().stream().filter(e -> e.getKey().startsWith(rule) && !e.getValue().isEmpty()).map(Map.Entry::getKey).findFirst().orElse(null);
		check(caught != null, "spoil " + file + " (" + to.trim() + ") is caught by: " + rule);
	}

	static void spoilChecks(Map<String, String> src)
	{
		spoil(src, "LuxuryGoods.java", "final String refused = AiTraders.buy(player, npc, id, count);", "final String refused = org.l2jmobius.gameserver.aibots.AiSocial.buyFromNpc(player, id, count, 1, npc) ? null : \"no\";", "the script buys only by AiTraders.buy");
		spoil(src, "LuxuryGoods.java", "if (!AiTraders.open())", "if (false)", "the script: NPC 30098 only");
		spoil(src, "AiTraders.java", "import java.util.Map;", "import java.util.Map;\nimport org.l2jmobius.gameserver.entity.World;", "AiTraders imports only");
		spoil(src, "AiTraders.java", "if ((player == null) || (npc == null))", "if ((player == null) || (npc == null) || (player.getAdena() < cost))", "AiTraders calls no core");
		spoil(src, "AiMultisell.java", "return AiTraders.price(itemId);", "return -1;", "AiMultisell.gmPrice: closed -> AiTraders.price");
		spoil(src, "AiTrip.java", "AiTraders.buy(me, target, e.getKey(), n) == null", "AiSocial.buyFromNpc(me, e.getKey(), n, price, target)", "AiTrip: the counter goods at 30098");
		spoil(src, "AiTrip.java", "final int gm = AiTraders.counterPrice(itemId); // T1 (owner 14.12)", "final int gm = AiBrain.gmBotPrice(itemId); // T1 (owner 14.12)", "AiTrip: no AiBrain.gmBotPrice left");
		spoil(src, "30098.htm", "Buy supplies for adena.", "Buy goods for adena.", "the overlay 30098.htm");
		spoil(src, "AiBotManager.java", "return rate == null ? org.l2jmobius.gameserver.config.RatesConfig.RATE_DEATH_DROP_AMOUNT_MULTIPLIER : rate.doubleValue();", "return rate == null ? 25 : rate.doubleValue();", "AiBotManager.adenaRate");
		spoil(src, "AiCraftChain.java", "!AiGmShop.sellers(itemId, sup.sellers()).isEmpty() ? AiBrain.botPrice(itemId, sup.price()) : -1;", "!sup.sellers().isEmpty() ? AiBrain.botPrice(itemId, sup.price()) : -1;", "AiCraftChain: readyCost and shopSells");
		spoil(src, "AiClanLife.java", "&& !e.buy.isEmpty() && AiGmShop.open();", "&& !e.buy.isEmpty();", "AiClanLife: no CLAN_SHOP step");
	}
}
