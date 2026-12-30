package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * G1a (owner 14.12) harness: life.ini GmShop closes the whole GM shop. No game, no database, no KB, no datapack.
 * <ul>
 * <li>the key: default true, "false" in any case closes, any other value and a missing key keep it open (AiLife.setValue reads life.ini
 * of the run folder again);</li>
 * <li>the gates, closed and open: AiGmShop.open / sellsGear / sellers, AiBrain.isGmShopItem / gmBotPrice, AiMultisell.gmPrice (-1 while
 * closed), the Market cap AiBazaar.gmCapped / gmWorth (does not cut while closed);</li>
 * <li>the places of the NPC (AiGmShop.place / places / empty) and when a sync is due (AiGmShop.syncDue);</li>
 * <li>by the text of the sources: the literal 50100 and the gmShop() calls only in the white list, the only reader of the key, the
 * family facade, the sync after reading life.ini and in //aibot reload, no core import in AiGmShop, the LiveServer script; then spoiled
 * copies of the sources - each must be caught.</li>
 * </ul>
 * The parse checks set the "applied" state of AiGmShop to the value being written first, so reading life.ini schedules no sync (no
 * thread pool in a harness). Run: {@code powershell -NoProfile -ExecutionPolicy Bypass -File tools\gm_shop_test\run.ps1}, from an empty
 * folder (writes data\aibots\life.ini there), argument - the project folder. The last line: "GM SHOP TEST ALL OK (N)" or "GM SHOP TEST
 * FAILED: N of M".
 */
public class GmShopTest
{
	static int ok;
	static int bad;

	static final int GM_SHOP = 50100;
	static final int MANA_POTION = 728;
	static final int CRYSTAL_D = 1458;
	static final int ADENA = 57;

	/** Files of src\aibots allowed to carry the literal 50100 (their own constants) - and the facade. */
	static final Set<String> LITERAL_OK = Set.of("AiGmShop.java", "AiBrain.java", "AiTrip.java");
	/** Files allowed to call gmShop(): the facade (Gear) and AiMultisell (its own GmList record). */
	static final Set<String> GMSHOP_CALL_OK = Set.of("AiGmShop.java", "AiMultisell.java");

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
			keyChecks();
			gateChecks();
			placeChecks();
			dueChecks();
			final Map<String, String> src = sources(root);
			textChecks(src);
			spoilChecks(src);
		}
		catch (Throwable t)
		{
			bad++;
			System.out.println("FAIL exception: " + t);
			t.printStackTrace(System.out);
		}
		System.out.println(bad == 0 ? "GM SHOP TEST ALL OK (" + ok + ")" : "GM SHOP TEST FAILED: " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- the key

	/** Writes GmShop = value; the "applied" state is set to the expected one first - no sync is due, no thread pool is asked. */
	static boolean write(String value, boolean expectOpen)
	{
		AiGmShop.applied(expectOpen);
		return AiLife.setValue("GmShop", value);
	}

	static void keyChecks() throws Exception
	{
		final Path ini = Path.of("data", "aibots", "life.ini");
		check(!Files.exists(ini), "the run folder has no life.ini yet");
		check(AiLife.GM_SHOP_DEFAULT, "the default of GmShop is true (open)");
		check(AiGmShop.open(), "before life.ini is read the GM shop is open");
		AiGmShop.applied(true);
		check(AiLife.setValue("ClanCrests", "true"), "a setting written - life.ini made from the defaults");
		final String made = Files.readString(ini, StandardCharsets.UTF_8);
		check(Pattern.compile("(?m)^GmShop = true\\r?$").matcher(made).find(), "the default life.ini carries the line GmShop = true");
		check(Pattern.compile("(?m)^#[^\\n]*\\r?\\nGmShop = true").matcher(made).find(), "the key line comes right after its comment");
		check(AiGmShop.open(), "life.ini of the defaults: open");

		check(write("false", false) && !AiGmShop.open(), "GmShop = false: closed");
		check(write("FALSE", false) && !AiGmShop.open(), "GmShop = FALSE: closed (any case)");
		check(write("true", true) && AiGmShop.open(), "GmShop = true: open");
		for (String junk : List.of("yes", "no", "0", "off", "", "fals"))
		{
			write("false", false);
			check(write(junk, true) && AiGmShop.open(), "GmShop = '" + junk + "': open (only the word false closes)");
		}
		check(write("false", false) && !AiGmShop.open(), "(closed before the key is taken out)");
		final String text = Files.readString(ini, StandardCharsets.UTF_8);
		final String without = text.replaceAll("(?m)^GmShop\\s*=.*(\\r?\\n)?", "");
		check(!without.contains("GmShop ="), "the key line taken out of life.ini");
		Files.writeString(ini, without, StandardCharsets.UTF_8);
		// The missing key comes back by appendMissing (the default line) - and the value is the default before the file is read.
		AiGmShop.applied(true);
		check(AiLife.setValue("ClanCrests", "true") && AiGmShop.open(), "a missing key: open (the default)");
		AiGmShop.applied(false);
		check(AiLife.setValue("gmshop", "false") && !AiGmShop.open(), "the key is found in any case (gmshop)");
		check(Pattern.compile("(?m)^GmShop = false\\r?$").matcher(Files.readString(ini, StandardCharsets.UTF_8)).find(), "life.ini keeps the key's own spelling (GmShop = false)");
		check(write("true", true) && AiGmShop.open(), "(open again for the next checks)");
	}

	// ---------------------------------------------------------------- the gates

	static AiData.Gear gear(int id, boolean gm)
	{
		return new AiData.Gear(id, "Test Gear " + id, 1, "chest", false, "", "HEAVY", 1000, gm, List.of(), false, 0, 0);
	}

	static void gateChecks() throws Exception
	{
		// The live GM shop prices: a ready index (no multisell data in a harness).
		final Field prices = AiMultisell.class.getDeclaredField("_gmPrices");
		prices.setAccessible(true);
		final Field at = AiMultisell.class.getDeclaredField("_gmPricesAt");
		at.setAccessible(true);
		final Map<Integer, Long> index = new HashMap<>();
		index.put(CRYSTAL_D, 650L);
		prices.set(null, index);
		at.setLong(null, System.currentTimeMillis());

		final AiData.Gear gm = gear(352, true);
		final AiData.Gear plain = gear(353, false);
		for (boolean open : new boolean[]
		{
			true,
			false,
			true
		})
		{
			check(write(open ? "true" : "false", open) && (AiGmShop.open() == open), "---- the GM shop " + (open ? "open" : "closed"));
			check(AiGmShop.sellsGear(gm) == open, "sellsGear of a GM shop gear: " + open);
			check(!AiGmShop.sellsGear(plain), "sellsGear of a gear the GM shop does not sell: false");
			check(!AiGmShop.sellsGear(null), "sellsGear(null): false");
			check(AiBrain.isGmShopItem(MANA_POTION) == open, "AiBrain.isGmShopItem(Mana Potion): " + open);
			check(AiBrain.isGmShopItem(CRYSTAL_D) == open, "AiBrain.isGmShopItem(Crystal D): " + open);
			check(!AiBrain.isGmShopItem(ADENA), "AiBrain.isGmShopItem(adena): false");
			check(AiBrain.gmBotPrice(MANA_POTION) == (open ? AiBrain.MANA_PRICE : -1), "AiBrain.gmBotPrice(Mana Potion) = " + (open ? AiBrain.MANA_PRICE : -1) + " (got " + AiBrain.gmBotPrice(MANA_POTION) + ")");
			check(AiBrain.gmBotPrice(ADENA) == -1, "AiBrain.gmBotPrice(adena) = -1");
			// T1 (owner 14.12): closed - the Luxury Shop's price (AiTraders.price), -1 for what it does not sell (not loaded here: -1).
			check(AiMultisell.gmPrice(CRYSTAL_D) == (open ? 650 : AiTraders.price(CRYSTAL_D)), "AiMultisell.gmPrice(Crystal D) = " + (open ? "650" : "the Luxury Shop's price " + AiTraders.price(CRYSTAL_D)) + " (got " + AiMultisell.gmPrice(CRYSTAL_D) + ")");
			check(AiMultisell.gmPrice(ADENA) == -1, "AiMultisell.gmPrice of an item not in the index = -1");
			check(AiBazaar.gmCapped(CRYSTAL_D, 0, 824, 0.0) == (open ? 487 : 824), "the Market cap of Crystal D at 824, greed 0: " + (open ? "487" : "824 - not cut") + " (got " + AiBazaar.gmCapped(CRYSTAL_D, 0, 824, 0.0) + ")");
			check(AiBazaar.gmWorth(CRYSTAL_D, 0, 900) == (open ? 650 : 900), "the barter worth of Crystal D at 900: " + (open ? "650" : "900 - not cut"));
			check(AiBazaar.gmNote(CRYSTAL_D, 824, 824).isEmpty(), "no cap mark for an uncut price");
			final List<Integer> sellers = AiGmShop.sellers(List.of(GM_SHOP, 30001));
			check(sellers.equals(open ? List.of(GM_SHOP, 30001) : List.of(30001)), "sellers {GM shop, 30001}: " + sellers);
			check(AiGmShop.sellers(List.of(GM_SHOP)).isEmpty() != open, "sellers {GM shop only}: " + (open ? "the GM shop" : "nobody"));
		}
		check(AiGmShop.sellers(null).isEmpty(), "sellers(null): nobody");
		check(AiGmShop.sellers(List.of(30001, GM_SHOP), false).equals(List.of(30001)), "sellers for a closed shop (pure): the GM shop left out");
		check(AiGmShop.sellers(List.of(30001, GM_SHOP), true).equals(List.of(30001, GM_SHOP)), "sellers for an open shop (pure): all, in order");
		check(AiGmShop.NPC_ID == GM_SHOP, "AiGmShop.NPC_ID is the GM shop NPC 50100 (LiveServer.xml)");
		check(AiBrain.GM_SHOP_NPC == AiGmShop.NPC_ID, "AiBrain.GM_SHOP_NPC is the same NPC");
	}

	// ---------------------------------------------------------------- the places

	static void placeChecks()
	{
		check(AiGmShop.places().isEmpty(), "no place remembered yet");
		AiGmShop.place(83500, 148000, -3400, 16384);
		AiGmShop.place(83500, 148000, -3400, 16384);
		check(AiGmShop.places().size() == 1, "the same place twice - remembered once");
		AiGmShop.place(83500 + 30, 148000 + 39, -3390, 0);
		check(AiGmShop.places().size() == 1, "a place 49 away - the same place");
		AiGmShop.place(83500 + 50, 148000, -3400, 0);
		check(AiGmShop.places().size() == 2, "a place 50 away - a new place");
		AiGmShop.place(-12600, 122900, -3114, 49152);
		final List<int[]> places = AiGmShop.places();
		check(places.size() == 3, "three places");
		final int[] first = places.get(0);
		check((first[0] == 83500) && (first[1] == 148000) && (first[2] == -3400) && (first[3] == 16384), "a place keeps x, y, z, heading");
		first[0] = 0;
		check(AiGmShop.places().get(0)[0] == 83500, "places() is a copy - changing it changes nothing");
		final List<int[]> standing = new ArrayList<>();
		standing.add(new int[]
		{
			83490, // 14 from the first place, 61 from the second one (50 east of the first)
			147990
		});
		final List<int[]> empty = AiGmShop.empty(AiGmShop.places(), standing);
		check(empty.size() == 2, "an NPC stands at one place - two places are empty (got " + empty.size() + ")");
		check(empty.stream().noneMatch(p -> (p[0] == 83500) && (p[1] == 148000)), "the taken place is not empty");
		check(AiGmShop.empty(AiGmShop.places(), List.of()).size() == 3, "no NPC in the world - every place is empty");
		final List<int[]> all = new ArrayList<>();
		for (int[] p : AiGmShop.places())
		{
			all.add(new int[]
			{
				p[0],
				p[1]
			});
		}
		check(AiGmShop.empty(AiGmShop.places(), all).isEmpty(), "an NPC at every place - nothing to spawn (sync is idempotent)");
		check(AiGmShop.empty(List.of(), all).isEmpty(), "no place known - nothing to spawn");
	}

	static void dueChecks()
	{
		check(!AiGmShop.syncDue(null, true), "never synced, open: no sync (the script's NPCs stand)");
		check(AiGmShop.syncDue(null, false), "never synced, closed: sync (the script's NPCs go)");
		check(!AiGmShop.syncDue(true, true), "open and open: no sync");
		check(!AiGmShop.syncDue(false, false), "closed and closed: no sync");
		check(AiGmShop.syncDue(true, false), "open -> closed: sync");
		check(AiGmShop.syncDue(false, true), "closed -> open: sync");
	}

	// ---------------------------------------------------------------- the text of the sources

	static Map<String, String> sources(Path root) throws Exception
	{
		final Map<String, String> out = new LinkedHashMap<>();
		try (Stream<Path> files = Files.list(root.resolve("src").resolve("aibots")))
		{
			for (Path f : files.filter(p -> p.getFileName().toString().endsWith(".java")).sorted().toList())
			{
				out.put(f.getFileName().toString(), Files.readString(f, StandardCharsets.UTF_8).replace("\r\n", "\n"));
			}
		}
		out.put("LiveServer.java", Files.readString(root.resolve("src\\datapack\\scripts\\custom\\LiveServer\\LiveServer.java"), StandardCharsets.UTF_8).replace("\r\n", "\n"));
		return out;
	}

	/** The body of the first method whose text starts with {@code signature} (balanced braces), or "" if there is none. */
	static String body(String text, String signature)
	{
		final int at = text == null ? -1 : text.indexOf(signature);
		if (at < 0)
		{
			return "";
		}
		final int open = text.indexOf('{', at);
		if (open < 0)
		{
			return "";
		}
		int depth = 0;
		for (int i = open; i < text.length(); i++)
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

	/** Every rule of the text: name -> problem ("" = kept). */
	static Map<String, String> textRules(Map<String, String> src)
	{
		final Map<String, String> r = new LinkedHashMap<>();
		final Pattern literal = Pattern.compile("(?<![0-9])50100(?![0-9])");
		final Pattern gmShopCall = Pattern.compile("\\.gmShop\\(\\)");
		final Set<String> literalIn = new TreeSet<>();
		final Set<String> callIn = new TreeSet<>();
		final Set<String> keyIn = new TreeSet<>();
		final Set<String> bodyIn = new TreeSet<>();
		for (Map.Entry<String, String> e : src.entrySet())
		{
			if (e.getKey().equals("LiveServer.java"))
			{
				continue;
			}
			if (literal.matcher(e.getValue()).find() && !LITERAL_OK.contains(e.getKey()))
			{
				literalIn.add(e.getKey());
			}
			if (gmShopCall.matcher(e.getValue()).find() && !GMSHOP_CALL_OK.contains(e.getKey()))
			{
				callIn.add(e.getKey());
			}
			if (e.getValue().contains("AiLife.gmShop()") && !e.getKey().equals("AiGmShop.java"))
			{
				keyIn.add(e.getKey());
			}
			if (e.getValue().contains("AiGmShopBody.") && !e.getKey().equals("AiGmShop.java") && !e.getKey().equals("AiGmShopBody.java"))
			{
				bodyIn.add(e.getKey());
			}
		}
		r.put("the literal 50100 only in " + LITERAL_OK, literalIn.isEmpty() ? "" : "also in " + literalIn);
		r.put("gmShop() is called only in " + GMSHOP_CALL_OK, callIn.isEmpty() ? "" : "also in " + callIn);
		r.put("AiLife.gmShop() is read only by AiGmShop.open", src.getOrDefault("AiGmShop.java", "").contains("return AiLife.gmShop();") && keyIn.isEmpty() ? "" : "read in " + keyIn);
		r.put("AiGmShopBody is called only by its facade AiGmShop", bodyIn.isEmpty() ? "" : "called in " + bodyIn);

		final String shop = src.getOrDefault("AiGmShop.java", "");
		final Matcher imp = Pattern.compile("(?m)^import\\s+(?!java\\.)\\S+").matcher(shop);
		r.put("AiGmShop.java imports no core (JDK only)", imp.find() ? "imports " + imp.group() : "");
		r.put("AiGmShop.java names no core class", Pattern.compile("\\b(World|ThreadPool|Npc|Player|Spawn|NpcData)\\.").matcher(shop).find() ? "a core class is used" : "");

		final String life = src.getOrDefault("AiLife.java", "");
		final String read = body(life, "private static void readConfig()");
		final int reset = read.indexOf("boolean gmShop = GM_SHOP_DEFAULT;"); // 14.12 (review): a local - the field is written once, after the file.
		final int loop = read.indexOf("for (String raw : Files.readAllLines(CONFIG");
		r.put("AiLife.readConfig sets GmShop to the default before the file is read", (reset >= 0) && (loop > reset) ? "" : "no reset before the loop");
		r.put("AiLife.readConfig: case \"gmshop\" - only \"false\" closes", read.contains("case \"gmshop\" -> gmShop = !value.equalsIgnoreCase(\"false\");") ? "" : "no such case");
		r.put("AiLife.readConfig writes the GmShop field once, after the file (no moment of the default for the readers)", (read.split("_gmShop = ", -1).length == 2) && (read.indexOf("_gmShop = gmShop;") > loop) ? "" : "the field is written before the file is read or more than once");
		r.put("AiLife.readConfig asks AiGmShop.settingRead after the file", read.indexOf("AiGmShop.settingRead();") > loop ? "" : "no call after reading");
		// 14.12 (review): a seller chosen before the switch has no price after it (AiKb.shopPrice -1) - that must never be a free item.
		r.put("AiSocial.buyFromNpc refuses a negative price", body(src.getOrDefault("AiSocial.java", ""), "public static boolean buyFromNpc(Player player, int itemId, int count, int unitPrice, WorldObject npc)").contains("if ((count <= 0) || (unitPrice < 0) || (cost > player.getAdena())") ? "" : "a negative price is not refused before the adena check");
		r.put("AiLife.DEFAULT_CONFIG carries GmShop = true with a comment", Pattern.compile("\"#[^\"]*true / false[^\"]*\", //\\s*\\n(\\s*\"#[^\"]*\", //\\s*\\n)*\\s*\"GmShop = true\"").matcher(life).find() ? "" : "no key line or comment");
		final String settingRead = body(shop, "static void settingRead()");
		r.put("AiGmShop.settingRead: a sync in the thread pool only when due", settingRead.contains("syncDue()") && settingRead.contains("AiGmShopBody.syncSoon();") ? "" : "not so");
		r.put("AiGmShop.sync calls AiGmShopBody.sync", body(shop, "static void sync()").contains("AiGmShopBody.sync();") ? "" : "not so");
		final String bodyFile = src.getOrDefault("AiGmShopBody.java", "");
		r.put("AiGmShopBody.syncSoon hands the work to the thread pool", body(bodyFile, "static void syncSoon()").contains("ThreadPool.execute(AiGmShopBody::sync);") ? "" : "not so");
		final String sync = body(bodyFile, "static synchronized void sync()");
		r.put("AiGmShopBody.sync (closed): NPCs out, windows closed, prices dropped", sync.contains("close()") && sync.contains("closeWindows()") && sync.contains("AiMultisell.dropGmPrices();") ? "" : "not so");
		final String close = body(bodyFile, "private static int close()");
		r.put("AiGmShopBody.close: remembers the place, stops the respawn, deleteMe", close.contains("AiGmShop.place(") && close.contains("stopRespawn()") && close.contains("deleteMe()") ? "" : "not so");
		final String windows = body(bodyFile, "private static int closeWindows()");
		r.put("AiGmShopBody.closeWindows: a GM shop list -> setMultiSell(null)", windows.contains("isNpcAllowed(AiGmShop.NPC_ID)") && windows.contains("setMultiSell(null)") && windows.contains("World.getPlayers()") ? "" : "not so");
		final String reopen = body(bodyFile, "private static int reopen()");
		r.put("AiGmShopBody.reopen: only the empty places, no respawn", reopen.contains("AiGmShop.empty(") && reopen.contains("stopRespawn()") ? "" : "not so");

		final String reload = body(src.getOrDefault("AiBotManager.java", ""), "case \"reload\":");
		final int lifeInit = reload.indexOf("AiLife.init();");
		r.put("//aibot reload calls AiGmShop.sync after AiLife.init", (lifeInit >= 0) && (reload.indexOf("AiGmShop.sync();") > lifeInit) ? "" : "not so");

		r.put("gate: AiBrain.isGmShopItem - closed is false", body(src.getOrDefault("AiBrain.java", ""), "public static boolean isGmShopItem(int itemId)").contains("return AiGmShop.open() && GM_CONSUMABLES.contains(itemId);") ? "" : "not so");
		r.put("gate: AiBrain.gmBotPrice goes through isGmShopItem", body(src.getOrDefault("AiBrain.java", ""), "public static int gmBotPrice(int itemId)").contains("isGmShopItem(itemId) ?") ? "" : "not so");
		final String gmPrice = body(src.getOrDefault("AiMultisell.java", ""), "static long gmPrice(int itemId)").replaceAll("\\s+", " ");
		r.put("gate: AiMultisell.gmPrice - the first statement returns the Luxury Shop's price when closed", gmPrice.startsWith("{ if (!AiGmShop.open()) { return AiTraders.price(itemId);") ? "" : "not so");
		// 14.12 (craft goals D / C): the gear choice of planTrip moved to AiGearDeal - the GM shop channel is still gated by AiGmShop.sellsGear.
		r.put("gate: AiBrain.planTrip picks the gear by AiGearDeal.pickBuys, the GM shop channel by AiGmShop.sellsGear", src.getOrDefault("AiBrain.java", "").contains("AiGearDeal.pickBuys(") && src.getOrDefault("AiGearDeal.java", "").contains("if (!AiGmShop.sellsGear(g))") ? "" : "not so");
		r.put("gate: AiOutfit.reachable by AiGmShop.sellsGear", body(src.getOrDefault("AiOutfit.java", ""), "public static boolean reachable(int itemId)").contains("AiGmShop.sellsGear(g) ||") ? "" : "not so");
		r.put("gate: AiCraftChain.source counts the sellers of AiGmShop.sellers", body(src.getOrDefault("AiCraftChain.java", ""), "static String source(int itemId, int level)").contains("AiGmShop.sellers(itemId, sup.sellers())") ? "" : "not so"); // ADR-1002: the sellers of an item.
		final String trip = src.getOrDefault("AiTrip.java", "");
		r.put("gate: AiTrip step GM_SHOP only with the shop open", trip.contains("case GM_SHOP -> AiGmShop.open() && !_trip.townGear().isEmpty();") ? "" : "not so");
		// S (owner quiz 14.12): unless the Luxury Shop sells it while the GM shop is closed (AiShotKit.counterSells - tools\shot_kit_test).
		r.put("gate: AiTrip CRAFT_BUY plans no purchase only a closed GM shop sells", trip.contains("if ((sup == null) || (AiGmShop.sellers(sup.itemId(), sup.sellers()).isEmpty() && !AiShotKit.counterSells(sup)))") ? "" : "not so");

		final String live = body(src.getOrDefault("LiveServer.java", ""), "private void spawnServiceNpcs()");
		final int place = live.indexOf("AiGmShop.place(pos[0], pos[1], pos[2], gk[3] & 0xFFFF);");
		final int skip = live.indexOf("if (!AiGmShop.open())");
		final int spawn = live.indexOf("addSpawn(npcId,");
		final int used = live.indexOf("used.add(pos);");
		r.put("LiveServer: the spot is taken for the GM shop always (used.add before the skip)", (used >= 0) && (used < place) ? "" : "not so");
		r.put("LiveServer: the place is given before the open check, the spawn after it", (place >= 0) && (skip > place) && (spawn > skip) ? "" : "not so");
		r.put("LiveServer imports AiGmShop; AiGmShop is public with public open / place", src.getOrDefault("LiveServer.java", "").contains("import org.l2jmobius.gameserver.aibots.AiGmShop;") && shop.contains("public final class AiGmShop") && shop.contains("public static boolean open()") && shop.contains("public static void place(int x, int y, int z, int heading)") ? "" : "not so");
		return r;
	}

	static void textChecks(Map<String, String> src)
	{
		check(src.size() > 100, "the sources read (" + src.size() + " files)");
		for (Map.Entry<String, String> e : textRules(src).entrySet())
		{
			check(e.getValue().isEmpty(), "text: " + e.getKey() + (e.getValue().isEmpty() ? "" : " - " + e.getValue()));
		}
	}

	/** A spoiled copy: one file with one replacement; the rule named must catch it. */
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
		final Map<String, String> rules = textRules(copy);
		final String caught = rules.entrySet().stream().filter(e -> e.getKey().startsWith(rule) && !e.getValue().isEmpty()).map(Map.Entry::getKey).findFirst().orElse(null);
		check(caught != null, "spoil " + file + " (" + to.trim() + ") is caught by: " + rule);
	}

	static void spoilChecks(Map<String, String> src)
	{
		spoil(src, "AiBrain.java", "return AiGmShop.open() && GM_CONSUMABLES.contains(itemId);", "return GM_CONSUMABLES.contains(itemId);", "gate: AiBrain.isGmShopItem");
		spoil(src, "AiOutfit.java", "AiGmShop.sellsGear(g) ||", "g.gmShop() ||", "gmShop() is called only in");
		spoil(src, "AiCraftChain.java", "sellers.contains(AiGmShop.NPC_ID)", "sellers.contains(50100)", "the literal 50100 only in");
		spoil(src, "AiBotManager.java", "AiGmShop.sync();", "", "//aibot reload calls AiGmShop.sync");
		spoil(src, "AiLife.java", "AiGmShop.settingRead();", "", "AiLife.readConfig asks AiGmShop.settingRead");
		spoil(src, "AiSocial.java", "if ((count <= 0) || (unitPrice < 0) || (cost > player.getAdena())", "if ((count <= 0) || (cost > player.getAdena())", "AiSocial.buyFromNpc refuses a negative price");
		spoil(src, "AiLife.java", "case \"gmshop\" -> gmShop = !value.equalsIgnoreCase(\"false\");", "case \"gmshop\" -> gmShop = value.equalsIgnoreCase(\"true\");", "AiLife.readConfig: case \"gmshop\"");
		spoil(src, "AiLife.java", "boolean gmShop = GM_SHOP_DEFAULT;", "_gmShop = GM_SHOP_DEFAULT;\n\t\t\tboolean gmShop = GM_SHOP_DEFAULT;", "AiLife.readConfig writes the GmShop field once");
		spoil(src, "AiGmShop.java", "import java.util.ArrayList;", "import java.util.ArrayList;\nimport org.l2jmobius.gameserver.entity.World;", "AiGmShop.java imports no core");
		spoil(src, "AiMultisell.java", "if (!AiGmShop.open())\n\t\t{\n\t\t\treturn AiTraders.price(itemId);", "if (!AiGmShop.open())\n\t\t{\n\t\t\treturn -1;", "gate: AiMultisell.gmPrice");
		spoil(src, "AiTrip.java", "case GM_SHOP -> AiGmShop.open() && !_trip.townGear().isEmpty();", "case GM_SHOP -> !_trip.townGear().isEmpty();", "gate: AiTrip step GM_SHOP");
		spoil(src, "AiConsole.java", "final class AiConsole", "final class AiConsole // AiGmShopBody.sync();", "AiGmShopBody is called only by its facade");
		final String live = src.getOrDefault("LiveServer.java", "");
		final String placeLine = "AiGmShop.place(pos[0], pos[1], pos[2], gk[3] & 0xFFFF);";
		final int p = live.indexOf(placeLine);
		final int s = live.indexOf("if (!AiGmShop.open())");
		final int brace = s < 0 ? -1 : live.indexOf('{', s);
		if ((p >= 0) && (brace > p))
		{
			// The place moved inside the open check: a closed shop would forget it.
			final String moved = live.substring(0, p) + live.substring(p + placeLine.length(), brace + 1) + "\n" + placeLine + live.substring(brace + 1);
			final Map<String, String> copy = new HashMap<>(src);
			copy.put("LiveServer.java", moved);
			check(!textRules(copy).get("LiveServer: the place is given before the open check, the spawn after it").isEmpty(), "spoil LiveServer.java (the place inside the open check) is caught");
		}
		else
		{
			check(false, "spoil LiveServer.java: the place line and the open check are in the file");
		}
	}
}
