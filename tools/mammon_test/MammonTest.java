package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/**
 * ADR-0101 harness (owner quiz 23.12: the gemstones D - S in the Luxury Shop, "no source" of the crystals C, the whole range of the Merchant of
 * Mammon, the Black Marketeer when it pays). On the real kb\*.json and the datapack multisells (copies in data\aibots\kb and data\multisell of
 * the run folder), without the game:
 * <ul>
 * <li>AiCraftChain.source sees the Luxury Shop (closed GM shop) and the Mineral Trader / grocers (gemstones D / C / B), and a gem seller stands
 * in Giran within the reach of the step CRAFT_BUY;</li>
 * <li>traders.json: a new file has the 12 defaults, an old file with the 7 gets the 5 gemstones once, a good the owner removed does not come
 * back, the format stays 1, other keys and records are kept, a broken file and another format are not touched;</li>
 * <li>the Merchant of Mammon on snapshots: a mage C 45, a fighter B 55, an A bot, the crafted shots, no Blank Scrolls, no AA;</li>
 * <li>the Black Marketeer: the urgent adena, the idle AA the Market does not take, the special ability taken off only for a ready fitting one;</li>
 * <li>the wiring by the text of the sources.</li>
 * </ul>
 * Arguments: the folder of the source copy (the text checks), optionally a folder with a spoiled copy (read instead of the source). The spoiled
 * copies are compiled and run by run.ps1 - each must fail here. The last line: "MAMMON TEST ALL OK (N)" or "MAMMON TEST FAILED: N of M".
 */
public class MammonTest
{
	static int ok;
	static int bad;
	static final Path FILE = Path.of("data", "aibots", "traders.json");
	static final int CRYSTAL_C = 1459;
	static final int CRYSTAL_A = 1461;
	static final int GEM_D = 2130;
	static final int GEM_C = 2131;
	static final int GEM_B = 2132;
	static final int GEM_A = 2133;
	static final int GEM_S = 2134;
	static final int BLANK = AiSignsRules.BLANK_SCROLL;
	static final int SCROLL_W_C = 951;
	static final int SCROLL_A_C = 952;
	static final int SCROLL_W_B = 947;
	static final int SCROLL_A_B = 948;
	static final int SCROLL_A_A = 730;
	static final int BLESSED_SOE = 1538;
	static final int BLESSED_RES = 3936;
	static final int GIRAN_GROCER = 30081;
	static final int GIRAN_MINERAL = 31442;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("  FAIL " + what);
		}
	}

	public static void main(String[] args)
	{
		try
		{
			final Path src = Path.of(args.length > 0 ? args[0] : ".");
			final Path spoil = args.length > 1 ? Path.of(args[1]) : null;
			Files.deleteIfExists(FILE);
			AiData.loadKb();
			AiKb.load();
			check(AiKb.isReady(), "the KB copy is loaded");
			shop(false);
			AiTraders.load(25);
			sourceChecks();
			traderChecks();
			merchantChecks();
			blackChecks();
			textChecks(src, spoil);
		}
		catch (Throwable t)
		{
			bad++;
			System.out.println("  FAIL exception: " + t);
			t.printStackTrace(System.out);
		}
		System.out.println(bad == 0 ? "MAMMON TEST ALL OK (" + ok + ")" : "MAMMON TEST FAILED: " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	static void shop(boolean open)
	{
		AiGmShop.applied(open);
		AiLife.setValue("GmShop", open ? "true" : "false");
		if (AiGmShop.open() != open)
		{
			throw new IllegalStateException("GmShop could not be set to " + open);
		}
	}

	static String read() throws Exception
	{
		return Files.readString(FILE, StandardCharsets.UTF_8);
	}

	static List<Integer> ids()
	{
		final List<Integer> out = new ArrayList<>();
		for (Object g : (List<?>) AiTraders.state().get("goods"))
		{
			out.add((Integer) ((Map<?, ?>) g).get("id"));
		}
		return out;
	}

	static List<Integer> fileOffered(String text)
	{
		final List<Integer> out = new ArrayList<>();
		for (Object o : AiData.getList(AiData.parseJson(text), "offered"))
		{
			out.add(((Double) o).intValue());
		}
		return out;
	}

	// ---------------------------------------------------------------- 1. the sources

	static void sourceChecks()
	{
		check("luxury".equals(AiCraftChain.source(CRYSTAL_C, 45)), "source: crystal C at Lv 45, the GM shop closed -> the Luxury Shop (" + AiCraftChain.source(CRYSTAL_C, 45) + ")");
		check("luxury".equals(AiCraftChain.source(1458, 25)) && "luxury".equals(AiCraftChain.source(1460, 55)), "source: crystals D / B -> the Luxury Shop");
		for (int gem : new int[]
		{
			GEM_D,
			GEM_C,
			GEM_B
		})
		{
			check("shop".equals(AiCraftChain.source(gem, 45)), "source: gemstone " + gem + " -> a merchant (Mineral Trader / grocer) (" + AiCraftChain.source(gem, 45) + ")");
		}
		check((AiData.getSupply(GEM_A) != null) && AiData.getSupply(GEM_A).sellers().isEmpty(), "gemstone A: a supplies.json record without a seller (the step CRAFT_BUY buys such a leaf at the counter)");
		check("luxury".equals(AiCraftChain.source(GEM_A, 70)) && "luxury".equals(AiCraftChain.source(GEM_S, 76)), "source: gemstones A / S -> the Luxury Shop (" + AiCraftChain.source(GEM_A, 70) + ", " + AiCraftChain.source(GEM_S, 76) + ")");
		check(AiShotKit.counterSells(AiData.getSupply(GEM_A)) && AiShotKit.sellsAt(AiData.getSupply(GEM_A), AiTraders.LUXURY_NPC), "the step CRAFT_BUY buys gemstone A at the Luxury Shop (AiShotKit.counterSells / sellsAt)");
		check(AiTraders.setOn(CRYSTAL_C, false) == null, "(crystal C switched off in the Luxury Shop)");
		check(!"luxury".equals(AiCraftChain.source(CRYSTAL_C, 45)), "source: crystal C switched off -> not the Luxury Shop (" + AiCraftChain.source(CRYSTAL_C, 45) + ")");
		check(AiTraders.setOn(CRYSTAL_C, true) == null, "(crystal C on again)");
		shop(true);
		check("GM shop".equals(AiCraftChain.source(CRYSTAL_C, 45)), "source: the GM shop open -> GM shop (" + AiCraftChain.source(CRYSTAL_C, 45) + ")");
		shop(false);
		// The step CRAFT_BUY buys in Giran within 9 000 of the bot (AiTrip NPC_SEARCH_RANGE): a gem seller stands near the Luxury Shop.
		final int[][] lux = AiKb.spawnsOf(AiTraders.LUXURY_NPC);
		check(lux.length > 0, "the Luxury Shop (30098) has a spawn in the KB");
		for (int gem : new int[]
		{
			GEM_C,
			GEM_B
		})
		{
			boolean near = false;
			for (int npc : AiData.getSupply(gem).sellers())
			{
				for (int[] sp : AiKb.spawnsOf(npc))
				{
					near |= (lux.length > 0) && (Math.hypot(sp[0] - lux[0][0], sp[1] - lux[0][1]) < 9000);
				}
			}
			check(near, "gemstone " + gem + ": a seller stands within 9 000 of the Luxury Shop of Giran");
		}
		check(AiData.getSupply(GEM_C).sellers().contains(GIRAN_GROCER) && AiData.getSupply(GEM_B).sellers().contains(GIRAN_MINERAL), "the Giran grocer 30081 and Mineral Trader 31442 sell gemstones C / B (kb\\supplies.json)");
	}

	// ---------------------------------------------------------------- 2. traders.json

	static void traderChecks() throws Exception
	{
		Files.deleteIfExists(FILE);
		AiTraders.load(25);
		final List<Integer> all = List.of(728, 5592, 1458, 1459, 1460, 1461, 1462, GEM_D, GEM_C, GEM_B, GEM_A, GEM_S);
		check(ids().equals(all), "a new file: the 12 defaults, the gemstones last (" + ids() + ")");
		String text = read();
		check(AiData.getInt(AiData.parseJson(text), "format") == 1, "a new file: format 1");
		check(fileOffered(text).equals(all), "a new file: all 12 offered");
		for (int i = 7; i < 12; i++)
		{
			final AiKb.Item it = AiKb.getItem(AiTraders.DEFAULT_IDS[i]);
			check((it != null) && it.name().equals(AiTraders.DEFAULT_NAMES[i]), "the default " + AiTraders.DEFAULT_IDS[i] + " is " + AiTraders.DEFAULT_NAMES[i] + " in kb\\items.json");
		}
		check(AiTraders.price(GEM_D) == 1_500 && AiTraders.price(GEM_A) == 45_000 && AiTraders.price(GEM_S) == 150_000, "x25: gemstone D 1 500, A 45 000, S 150 000 - no rate in the price of a gemstone, ADR-1011 (" + AiTraders.price(GEM_D) + ", " + AiTraders.price(GEM_A) + ", " + AiTraders.price(GEM_S) + ")");
		// An old file (before ADR-0101): the 7 goods, an own price of crystal C, CP off, a record of another NPC, a key of a newer build.
		final String old = "{\"format\": 1, \"future\": {\"a\": 1}, \"traders\": [{\"npc\": 30098, \"goods\": [" //
			+ "{\"id\": 728, \"on\": true}, {\"id\": 5592, \"on\": false}, {\"id\": 1458, \"on\": true}, {\"id\": 1459, \"on\": true, \"price\": 30000}, " //
			+ "{\"id\": 1460, \"on\": true}, {\"id\": 1461, \"on\": true}, {\"id\": 1462, \"on\": true}]}, {\"npc\": 30097, \"goods\": [{\"id\": 1461, \"on\": true}]}]}";
		Files.writeString(FILE, old, StandardCharsets.UTF_8);
		AiTraders.load(25);
		check(ids().equals(all), "an old file with 7 goods: the 5 gemstones added at the end (" + ids() + ")");
		check(AiTraders.price(CRYSTAL_C) == 30_000 && AiTraders.price(5592) == -1, "an old file: the own price of crystal C and CP off are kept");
		check(AiTraders.price(GEM_B) == 15_000, "an old file: a gemstone added on, auto price (B 15 000)");
		text = read();
		check(AiData.getInt(AiData.parseJson(text), "format") == 1, "an old file rewritten: still format 1");
		check(fileOffered(text).equals(all), "an old file rewritten: all 12 offered");
		check(text.contains("30097") && text.contains("\"future\""), "an old file rewritten: the record of NPC 30097 and the unknown key kept");
		final String once = read();
		AiTraders.load(25);
		check(read().equals(once), "a second load adds nothing and does not rewrite the file");
		// The owner removes a gemstone and Mana: neither comes back.
		check(AiTraders.remove(GEM_B) == null && AiTraders.remove(728) == null, "(the owner removes gemstone B and Mana)");
		AiTraders.load(25);
		check(!ids().contains(GEM_B) && !ids().contains(728) && (ids().size() == 10), "removed goods do not come back at the next load (" + ids() + ")");
		check(read().contains("\"future\""), "a write from the page keeps the unknown key");
		// An old file the owner had cut to 6 (Mana removed before ADR-0101): Mana stays out, the gemstones come in.
		final String cut = "{\"format\": 1, \"traders\": [{\"npc\": 30098, \"goods\": [{\"id\": 5592, \"on\": true}, {\"id\": 1458, \"on\": true}, {\"id\": 1459, \"on\": true}, {\"id\": 1460, \"on\": true}, {\"id\": 1461, \"on\": true}, {\"id\": 1462, \"on\": true}]}]}";
		Files.writeString(FILE, cut, StandardCharsets.UTF_8);
		AiTraders.load(25);
		check(!ids().contains(728) && ids().containsAll(List.of(GEM_D, GEM_C, GEM_B, GEM_A, GEM_S)) && (ids().size() == 11), "an old file without Mana: Mana not back, the gemstones in (" + ids() + ")");
		// A broken file and another format are not touched; the owner's save over a broken file counts every default offered.
		final String broken = "{\"format\": 1, \"traders\": [ broken";
		Files.writeString(FILE, broken, StandardCharsets.UTF_8);
		AiTraders.load(25);
		check(read().equals(broken) && AiTraders.offers().isEmpty(), "a broken file: not written over, nothing sold");
		check(AiTraders.add(728, -1) == null, "(the owner saves from the page: adds Mana)");
		AiTraders.load(25);
		check(ids().equals(List.of(728)), "after the save over a broken file: only Mana, no default sneaks in (" + ids() + ")");
		Files.deleteIfExists(FILE.resolveSibling("traders.json.broken"));
		final String format2 = "{\"format\": 2, \"traders\": []}";
		Files.writeString(FILE, format2, StandardCharsets.UTF_8);
		AiTraders.load(25);
		check(read().equals(format2), "another format: the file is kept as it is");
		Files.delete(FILE);
		AiTraders.load(25);
		check(AiTraders.offers().size() == 12, "file deleted -> the 12 defaults on sale");
	}

	// ---------------------------------------------------------------- 3. the Merchant of Mammon

	@SuppressWarnings("unchecked")
	static List<AiSignsTrade.Line> merchantLines() throws Exception
	{
		final Field f = AiSignsTrade.class.getDeclaredField("_lists");
		f.setAccessible(true);
		return ((Map<Integer, List<AiSignsTrade.Line>>) f.get(null)).getOrDefault(AiSignsTrade.LIST_MERCHANT, List.of());
	}

	@SuppressWarnings("unchecked")
	static List<AiSignsTrade.Line> blackLines() throws Exception
	{
		final Field f = AiSignsTrade.class.getDeclaredField("_lists");
		f.setAccessible(true);
		return ((Map<Integer, List<AiSignsTrade.Line>>) f.get(null)).getOrDefault(AiSignsMammon.LIST_BLACK_SA, List.of());
	}

	static Map<Integer, Integer> picks(List<AiSignsMammon.Pick> plan)
	{
		final Map<Integer, Integer> out = new java.util.LinkedHashMap<>();
		for (AiSignsMammon.Pick p : plan)
		{
			out.merge(p.line().product(), p.times(), Integer::sum);
		}
		return out;
	}

	static void merchantChecks() throws Exception
	{
		final List<AiSignsTrade.Line> lines = merchantLines();
		check(lines.size() == 73, "multisell 311132501: 73 lines read (" + lines.size() + ")");
		final IntUnaryOperator none = id -> -1;
		// A mage C 45: weapon and robe C, 300 Blank Scrolls, no resurrection scroll, no goal, shots bought.
		final AiSignsMammon.Bot mage = new AiSignsMammon.Bot(45, 2, 2, Map.of(BLANK, 300), Map.of(), -1, 0, 0);
		final List<AiSignsMammon.Pick> m = AiSignsMammon.merchant(mage, lines, none);
		final Map<Integer, Integer> mp = picks(m);
		check(mp.getOrDefault(SCROLL_W_C, 0) == 1, "mage C 45: Enchant Weapon C x1 (220 Blank Scrolls a piece, 300 held) " + mp);
		check(mp.getOrDefault(SCROLL_A_C, 0) == 2, "mage C 45: Enchant Armor C x2 - the 80 Blank Scrolls the weapon's scroll leaves (30 a piece)");
		check(!mp.containsKey(SCROLL_W_B) && !mp.containsKey(956) && !mp.containsKey(955), "mage C 45: no scroll of another grade");
		check(mp.getOrDefault(BLESSED_RES, 0) == 1 && (m.get(m.size() - 1).line().product() == BLESSED_RES), "mage C 45: a Blessed Scroll of Resurrection, the last of the plan");
		check(!mp.containsKey(BLESSED_SOE) && mp.keySet().stream().noneMatch(id -> AiSupply.name(id).contains("Dye")), "mage C 45: no Blessed Scroll of Escape, no dyes");
		check(m.get(0).line().product() == SCROLL_W_C, "mage C 45: the weapon's scroll first");
		check(m.stream().allMatch(p -> !p.because().isEmpty()) && m.get(0).because().contains("no adena way"), "every pick has its reason (" + m.get(0).because() + ")");
		// A fighter B 55: weapon and armor B, 1 500 Blank Scrolls, the goal lacks 10 gemstones A, 2 resurrection scrolls.
		final AiSignsMammon.Bot fighter = new AiSignsMammon.Bot(55, 3, 3, Map.of(BLANK, 1500, SCROLL_A_B, 1), Map.of(GEM_A, 10), -1, 0, 2);
		Map<Integer, Integer> fp = picks(AiSignsMammon.merchant(fighter, lines, id -> id == GEM_A ? 45_000 : -1));
		check(fp.getOrDefault(SCROLL_W_B, 0) == 1 && fp.getOrDefault(SCROLL_A_B, 0) == 2, "fighter B 55: Enchant Weapon B x1 (1 000 Blank Scrolls), Enchant Armor B x2 (one held, 500 left) " + fp);
		check(fp.getOrDefault(GEM_A, 0) == 10, "fighter B 55: the goal's 10 gemstones A at 30 000 AA (Luxury 45 000)");
		check(!fp.containsKey(BLESSED_RES), "fighter B 55: carries resurrection scrolls - none bought");
		fp = picks(AiSignsMammon.merchant(fighter, lines, id -> id == GEM_A ? 20_000 : -1));
		check(fp.getOrDefault(GEM_A, 0) == 10, "fighter B 55: the adena way cheaper (20 000) - gemstone A still for AA (owner 30.12, ADR-1010: for adena only without AA)");
		fp = picks(AiSignsMammon.merchant(fighter, lines, id -> id == SCROLL_W_B ? 1 : -1));
		check(!fp.containsKey(SCROLL_W_B) && (fp.getOrDefault(SCROLL_A_B, 0) > 0), "fighter B 55: the adena way cheaper for the weapon's scroll (1 adena) - none for AA, the armor's ones still bought " + fp);
		fp = picks(AiSignsMammon.merchant(fighter, lines, AiSignsMammon::adenaPrice));
		check(AiSignsMammon.adenaPrice(GEM_A) == 45_000 && fp.getOrDefault(GEM_A, 0) == 10, "fighter B 55, the live prices: gemstone A in the Luxury Shop 45 000 > 30 000 AA - bought for AA");
		check(AiSignsMammon.adenaPrice(GEM_C) > 0 && AiSignsMammon.adenaPrice(CRYSTAL_C) == 4_500, "the adena way: gemstone C at a merchant, crystal C in the Luxury Shop 4 500");
		// An A bot: no Enchant Weapon A in the list; armor A yes.
		final Map<Integer, Integer> ap = picks(AiSignsMammon.merchant(new AiSignsMammon.Bot(65, 4, 4, Map.of(BLANK, 1000), Map.of(), -1, 0, 1), lines, none));
		check(ap.getOrDefault(SCROLL_A_A, 0) == 2 && ap.size() == 1, "A bot: Enchant Armor A x2 (480 Blank Scrolls a piece) and nothing else " + ap);
		// The crafted shots: crystal A 5 a craft, 10 held -> 10 crafts' worth.
		final Map<Integer, Integer> sp = picks(AiSignsMammon.merchant(new AiSignsMammon.Bot(65, 4, 0, Map.of(CRYSTAL_A, 10), Map.of(), CRYSTAL_A, 5, 1), lines, none));
		check(sp.getOrDefault(CRYSTAL_A, 0) == (AiSignsMammon.SHOT_CRAFTS * 5) - 10, "crafted shots: crystal A x" + ((AiSignsMammon.SHOT_CRAFTS * 5) - 10) + " " + sp);
		// No Blank Scrolls, no goal, scrolls held: nothing.
		check(AiSignsMammon.merchant(new AiSignsMammon.Bot(45, 2, 2, Map.of(), Map.of(), -1, 0, 1), lines, none).isEmpty(), "no Blank Scrolls, no goal, a resurrection scroll: nothing to buy");
		check(AiSignsMammon.merchant(new AiSignsMammon.Bot(30, 0, 0, Map.of(BLANK, 5000), Map.of(), -1, 0, 1), lines, none).isEmpty(), "No grade gear: no enchant scroll");
		// The AA: AiSignsTrade.pick spends the plan in order by fitTimes.
		check(AiSignsMammon.fitTimes(30_000, 10, 0) == 0, "no AA: nothing bought");
		check(AiSignsMammon.fitTimes(30_000, 10, 100_000) == 3, "100 000 AA: 3 gemstones A of 10");
		check(AiSignsMammon.fitTimes(30_000, 10, 1_000_000) == 10, "1 000 000 AA: all 10");
		check(AiSignsMammon.fitTimes(0, 2, 5) == 2 && AiSignsMammon.fitTimes(15_000, 3, -5) == 0, "a free line by the wanted count; a negative rest buys nothing");
		// The shots: with the GM shop open the shots are bought - no crystal wanted.
		shop(true);
		final AiBrain.Profile archer = new AiBrain.Profile(List.of("BOW"), "LIGHT", false, false, "ARCHER");
		check(AiSignsMammon.shotCrystal(archer, 4)[0] == -1, "the GM shop open: the A shots are bought, no crystal of the kit");
		shop(false);
		final int[] kit = AiSignsMammon.shotCrystal(archer, 4);
		final AiData.Recipe r = AiBrain.shotRecipe(AiBrain.shotFor(archer, 4));
		check((r == null) || ((kit[0] == AiShotKit.crystalOf(r)) == (AiShotKit.buyPrice(AiBrain.shotFor(archer, 4)) <= 0)), "the GM shop closed: the crystal of the A shots when nobody sells them (" + kit[0] + " x" + kit[1] + ")");
	}

	// ---------------------------------------------------------------- 4. the Black Marketeer

	static void blackChecks() throws Exception
	{
		final long h = 60 * 60_000L;
		check(AiSignsMammon.blackMarket(10_000, 5_000, 0, 0, -1) == 5_000, "urgent: 10 000 adena, 5 000 AA -> all 5 000");
		check(AiSignsMammon.blackMarket(10_000, 100_000, 0, 0, -1) == 40_000, "urgent: up to 50 000 adena in the bag -> 40 000");
		check(AiSignsMammon.blackMarket(10_000, 500, 0, 0, -1) == 0, "urgent but under 1 000 AA -> 0");
		check(AiSignsMammon.blackMarket(1_000_000, 200_000, 50_000, 50_000, 49 * h) == 80_000, "idle: 200 000 - 50 000 plan - 50 000 lots - 20 000 reserve = 80 000, a lot unsold 49 h");
		check(AiSignsMammon.blackMarket(1_000_000, 200_000, 50_000, 50_000, 47 * h) == 0, "idle but the lot stands 47 h -> the Market may still take it, 0");
		check(AiSignsMammon.blackMarket(1_000_000, 200_000, 0, 0, -1) == 0, "idle without a lot -> the Market first (AiSignsTrade.marketTick), 0");
		check(AiSignsMammon.blackMarket(1_000_000, 35_000, 0, 10_000, 72 * h) == 0, "idle 5 000 < 10 000 -> 0");
		check(AiSignsMammon.blackMarketWhy(10_000, 5_000).contains("urgently") && AiSignsMammon.blackMarketWhy(500_000, 80_000).contains("48 h"), "the reasons of the log line");
		// Review 23.12: a lot lives 48 h and a new one is posted - the clock of the idle AA goes on over the lots.
		final long t0 = 1_000_000_000L;
		check(AiSignsTrade.aaIdleAge("IdleBot", false, 50_000, t0) == -1, "idle AA, no lot up yet: not counted (the Market first)");
		check(AiSignsTrade.aaIdleAge("IdleBot", true, 50_000, t0) == 0, "the first AA lot up: the clock starts");
		check(AiSignsTrade.aaIdleAge("IdleBot", false, 50_000, t0 + 48 * h + 1) == 48 * h + 1, "the lot expired, none up: the clock goes on (not the age of one lot)");
		check(AiSignsTrade.aaIdleAge("idlebot", true, 50_000, t0 + 49 * h) == 49 * h, "a new lot posted: the clock does not start again (any case of the name)");
		check(AiSignsMammon.blackMarket(1_000_000, 90_000, 0, 20_000, AiSignsTrade.aaIdleAge("IdleBot", true, 70_000, t0 + 49 * h)) == 50_000, "49 h idle over the lots: the Black Marketeer takes the idle AA not in a lot");
		check(AiSignsTrade.aaIdleAge("IdleBot", true, AiSignsMammon.MIN_IDLE_AA - 1, t0 + 50 * h) == -1, "the idle AA went (sold, spent): the clock stops");
		check(AiSignsTrade.aaIdleAge("IdleBot", true, 50_000, t0 + 51 * h) == 0, "idle again later: a fresh clock");
		// The special ability taken off: find an A weapon of the KB with a fighter-useless and a fighter-fitting Mammon ability.
		final List<AiSignsTrade.Line> black = blackLines();
		check(black.size() == 382, "multisell 310922001: 382 lines read (" + black.size() + ")");
		AiData.Bestow sBad = null;
		AiData.Bestow unknown = null;
		boolean swapDone = false;
		for (boolean mage : new boolean[] { false, true })
		{
			// ADR-0101 (lead): only an ability of the other kind comes off - a caster's on a fighter or a fighter's on a caster.
			final int useless = AiCraft.saScore("", mage, false, false);
			final int uselessOther = AiCraft.saScore("", !mage, false, false);
			AiData.Bestow bad1 = null;
			AiData.Bestow good1 = null;
			for (int id = 1; (id < 20_000) && (good1 == null); id++)
			{
				final AiData.Bestow b = AiData.bestowOf(id);
				final AiData.Gear g = AiData.getGear(id);
				if ((b == null) || !b.mammon() || (g == null) || "BOW".equals(g.kind()) || "DAGGER".equals(g.kind()) || (AiCraft.saScore(b.sa(), mage, false, false) > useless))
				{
					continue;
				}
				final int pid = id;
				final boolean listed = black.stream().anyMatch(l -> l.ingredients().containsKey(pid));
				if (AiCraft.saScore(b.sa(), !mage, false, false) <= uselessOther)
				{
					unknown = (unknown == null) && listed ? b : unknown; // Neither kind knows it (Wild Blow ...) - never taken off.
					continue;
				}
				if (!listed)
				{
					sBad = (sBad == null) && !mage && (g.grade() == 5) ? b : sBad; // An S weapon: not in the Black Marketeer's list.
					continue;
				}
				for (AiData.Bestow o : AiData.bestowFor(b.weapon()))
				{
					if (o.mammon() && (AiCraft.saScore(o.sa(), mage, false, false) > useless))
					{
						bad1 = b;
						good1 = o;
						break;
					}
				}
			}
			if (good1 == null)
			{
				continue;
			}
			swapDone = true;
			final boolean m = mage;
			final AiData.Bestow from = bad1;
			final AiData.Bestow to = good1;
			final String kind = AiData.getGear(from.product()).kind();
			final String who = mage ? "a caster" : "a fighter";
			final Map<Integer, Integer> bag = new HashMap<>(Map.of(to.crystal(), 1, to.gem(), to.gems()));
			final AiData.Bestow swap = AiSignsMammon.saSwap(from.product(), m, kind, id -> bag.getOrDefault(id, 0));
			check((swap != null) && (swap.weapon() == from.weapon()), who + " with " + from.sa() + ": taken off for a ready " + (swap == null ? "-" : swap.sa()));
			check(black.stream().anyMatch(l -> l.ingredients().containsKey(from.product()) && (l.product() == from.weapon())), "the Black Marketeer's list has the line " + from.product() + " -> " + from.weapon());
			bag.put(to.gem(), to.gems() - 1);
			check(AiSignsMammon.saSwap(from.product(), m, kind, id -> bag.getOrDefault(id, 0)) == null || (AiSignsMammon.saSwap(from.product(), m, kind, id -> bag.getOrDefault(id, 0)).gem() != to.gem()), "one gem short: not taken off for it");
			check(AiSignsMammon.saSwap(from.product(), m, kind, id -> 0) == null, "nothing ready in the bag: the ability stays");
			check(AiSignsMammon.saSwap(to.product(), m, kind, id -> 1_000) == null, "a fitting ability is never taken off");
			check(AiSignsMammon.saSwap(from.weapon(), m, kind, id -> 1_000) == null, "a plain weapon: nothing to take off");
			final AiSignsTrade.Line line = AiSignsMammon.saSwapLine(black, from.product(), m, kind, id -> 1_000);
			check((line != null) && (line.product() == from.weapon()) && (line.aa() > 0), "saSwapLine: the Black Marketeer's line " + from.product() + " -> " + from.weapon() + (line == null ? "" : " for " + line.aa() + " AA"));
		}
		// ADR-0101 (lead, 23.12): by the KB no C-A weapon of the Black Marketeer's list carries the other kind's ability with a fitting Mammon
		// one - the swap stays dormant until AiCraft.saScore learns the abilities it does not know (a question to the owner).
		System.out.println("  note the special ability swap " + (swapDone ? "has a case in the KB" : "has no case in the KB - dormant"));
		check(unknown != null, "the KB has a C-A weapon with an ability neither kind knows" + (unknown == null ? "" : " (" + unknown.product() + " " + unknown.sa() + ")"));
		if (unknown != null)
		{
			check(AiSignsMammon.saSwap(unknown.product(), false, AiData.getGear(unknown.product()).kind(), id -> 1_000) == null, "an ability unknown to both kinds (" + unknown.sa() + ") stays - no AA spent on a guess");
		}
		check(sBad != null, "the KB has an S weapon with a fighter-useless Mammon ability" + (sBad == null ? "" : " (" + sBad.product() + ")"));
		if (sBad != null)
		{
			check(AiSignsMammon.saSwapLine(black, sBad.product(), false, AiData.getGear(sBad.product()).kind(), id -> 1_000) == null, "an S weapon: the Black Marketeer has no line for it - nothing taken off");
		}
	}

	// ---------------------------------------------------------------- 5. the wiring by the text

	static String src(Path srcDir, Path spoil, String file) throws Exception
	{
		final Path p = (spoil != null) && Files.exists(spoil.resolve(file)) ? spoil.resolve(file) : srcDir.resolve(file);
		return Files.readString(p, StandardCharsets.UTF_8);
	}

	static void textChecks(Path srcDir, Path spoil) throws Exception
	{
		final String trade = src(srcDir, spoil, "AiSignsTrade.java");
		final String mammon = src(srcDir, spoil, "AiSignsMammon.java");
		final String traders = src(srcDir, spoil, "AiTraders.java");
		check(trade.contains("AiSignsMammon.merchant(mammonFacts(bot, me, profile), list(LIST_MERCHANT), AiSignsMammon::adenaPrice)"), "AiSignsTrade.plan: the merchant's lines by AiSignsMammon.merchant");
		check(!trade.contains("+ \"-Grade)\""), "AiSignsTrade: the old scroll name test is gone");
		check(trade.contains("AiSignsMammon.saSwapLine(list(AiSignsMammon.LIST_BLACK_SA)") && trade.matches("(?s).*LIST_UPGRADE,\\s*AiSignsMammon\\.LIST_BLACK_SA\\s*\\}\\).*"), "AiSignsTrade: the special ability off at the Black Marketeer by AiSignsMammon.saSwapLine, its list loaded");
		check(trade.contains("if (sellAa > 0)") && trade.contains("AiSignsMammon.blackMarket(me.getAdena(), aa, need, listed, oldest)"), "AiSignsTrade.pick: the Black Marketeer by AiSignsMammon.blackMarket");
		check(trade.contains("AiSignsMammon.fitTimes(b.line().aa(), b.times(), (long) aa + spare - need)"), "AiSignsTrade.pick: the AA spent by fitTimes");
		check(trade.contains("final long oldest = aaIdleAge(bot.getName(), listed > 0, (long) aa - need - AiSignsMammon.AA_RESERVE, now);") && !trade.contains("now - lot.created);\n") && trade.contains("aaIdleAge(bot.getName(), listed > 0, me.getAncientAdena() - reserve, now);"), "AiSignsTrade: the Black Marketeer reads the idle clock over the lots, marketTick keeps it (review 23.12)");
		check(trade.contains("\" MAMMON buy \""), "AiSignsTrade.buyAll: the log line MAMMON buy ... because ...");
		check(!trade.contains("only when the adena is urgently short"), "AiSignsTrade header: the Black Marketeer is no longer 'only when urgently short'");
		check(!mammon.contains("import org.l2jmobius"), "AiSignsMammon calls no core (no core import)");
		check(traders.contains("static final int FORMAT = 1;"), "AiTraders: the format stays 1");
		check(traders.contains("\"offered\""), "AiTraders: the file carries the offered defaults");
	}
}
