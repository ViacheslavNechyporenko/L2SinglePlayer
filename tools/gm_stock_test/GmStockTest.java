/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1002 harness: the owner's stock of the GM shop (AiGmStock) - where an item belongs (over the real kb\items.json), the first
 * stock made of the datapack's GM shop, a save of the page, what is sold and to whom, the file, the multisell lists and the NPC
 * windows, and the places of the source that must ask the stock. No game, no database.
 * The last line: "GM STOCK TEST ALL OK (N)" or "GM STOCK TEST FAILED (k of N)".
 */
package org.l2jmobius.gameserver.aibots;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

public final class GmStockTest
{
	private static int _checks;
	private static int _failed;

	private static void check(boolean ok, String what)
	{
		_checks++;
		if (!ok)
		{
			_failed++;
			System.out.println("FAIL " + what);
		}
	}

	private static AiGmStock.Slot slot(String type, String sub, String part, String handler, List<String> roles, boolean quest, String name)
	{
		return AiGmStock.slotOf(new AiGmStock.Kind(type, sub, part, handler, roles, quest, name));
	}

	private static boolean is(AiGmStock.Slot s, String cat, String sub)
	{
		return s.cat().equals(cat) && s.sub().equals(sub);
	}

	public static void main(String[] args) throws Exception
	{
		final Path root = Path.of(args[0]);
		rules();
		final Map<Integer, String[]> places = catalog(root);
		stock(places);
		datapack(root, places);
		made();
		wiring(root);
		System.out.println(_failed == 0 ? "GM STOCK TEST ALL OK (" + _checks + ")" : "GM STOCK TEST FAILED (" + _failed + " of " + _checks + ")");
		System.exit(_failed == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- the categories

	private static void rules()
	{
		final Set<String> ids = new HashSet<>();
		for (AiGmStock.Category c : AiGmStock.CATEGORIES)
		{
			check(ids.add(c.id()), "category " + c.id() + " is named once");
			check(!c.ru().isBlank() && !c.en().isBlank() && !c.subs().isEmpty(), "category " + c.id() + " has its words and a part");
			check(c.en().matches("[ -~]+"), "category " + c.id() + ": the NPC button is plain Latin");
			final Set<String> subs = new HashSet<>();
			for (AiGmStock.Sub s : c.subs())
			{
				check(subs.add(s.id()) && s.en().matches("[ -~]+") && !s.ru().isBlank(), "part " + c.id() + "/" + s.id() + " is named once, with its words");
			}
		}
		check(AiGmStock.category("weapon").graded() && AiGmStock.category("armor").graded() && AiGmStock.category("jewel").graded(), "weapons, armor and jewels have the grade tabs");
		check(!AiGmStock.category("material").graded() && (AiGmStock.category("nothing") == null), "resources have no grade tabs; an unknown category is none");
		check(is(slot("Weapon", "SWORD", "rhand", "", List.of("weapon"), false, "Short Sword"), "weapon", "sword1"), "a one-handed sword");
		check(is(slot("Weapon", "SWORD", "lrhand", "", List.of("weapon"), false, "Two-Handed Sword"), "weapon", "sword2"), "a two-handed sword");
		check(is(slot("Weapon", "BLUNT", "lrhand", "", List.of(), false, "Staff"), "weapon", "blunt2"), "a two-handed blunt");
		check(is(slot("Weapon", "DUALFIST", "lrhand", "", List.of(), false, "Fists"), "weapon", "fist"), "fists");
		check(is(slot("Weapon", "ETC", "rhand", "", List.of(), false, "Book"), "weapon", "magic"), "a magic book");
		check(is(slot("Weapon", "FISHINGROD", "lrhand", "", List.of(), false, "Rod"), "fishing", "all"), "a fishing rod is fishing, not a weapon");
		check(is(slot("Armor", "HEAVY", "chest", "", List.of(), false, "Plate"), "armor", "heavy"), "a heavy chest");
		check(is(slot("Armor", "MAGIC", "onepiece", "", List.of(), false, "Robe"), "armor", "robe"), "a robe");
		check(is(slot("Armor", null, "lhand", "", List.of(), false, "Shield"), "armor", "shield"), "a shield");
		check(is(slot("Armor", null, "gloves", "", List.of(), false, "Gloves"), "armor", "gloves"), "gloves");
		check(is(slot("Armor", null, "rear;lear", "", List.of("jewelry"), false, "Earring"), "jewel", "ear"), "an earring");
		check(is(slot("Armor", null, "hairall", "", List.of(), false, "Hat"), "accessory", "all"), "a hat is an accessory");
		check(is(slot("EtcItem", null, null, "SoulShots", List.of("soulshot"), false, "Soulshot: D-grade"), "shots", "soulshot"), "a soulshot");
		check(is(slot("EtcItem", null, null, "BlessedSpiritShot", List.of("blessed_spiritshot"), false, "Blessed Spiritshot"), "shots", "blessed"), "a blessed spiritshot");
		check(is(slot("EtcItem", "SCRL_ENCHANT_AM", null, "EnchantScrolls", List.of("enchant_scroll"), false, "Scroll: Enchant Armor"), "enchant", "armor"), "an armor enchant");
		check(is(slot("EtcItem", "BLESS_SCRL_ENCHANT_WP", null, "EnchantScrolls", List.of("enchant_scroll"), false, "Blessed Scroll"), "enchant", "weapon"), "a blessed weapon enchant");
		check(is(slot("EtcItem", "MATERIAL", null, null, List.of("material", "gemstone"), false, "Gemstone C"), "crystal", "gem"), "a gemstone is a stone, not a resource");
		check(is(slot("EtcItem", "MATERIAL", null, null, List.of("material"), false, "Iron Ore"), "material", "all"), "a resource");
		check(is(slot("EtcItem", null, null, null, List.of(), false, "Red Soul Crystal - Stage 3"), "crystal", "soul"), "a soul crystal by its name");
		check(is(slot("EtcItem", "RECIPE", null, "Recipes", List.of("recipe"), false, "Recipe: Lance"), "recipe", "all"), "a recipe");
		check(is(slot("EtcItem", "POTION", null, "ItemSkills", List.of("potion"), false, "Healing Potion"), "consumable", "potion"), "a potion");
		check(is(slot("EtcItem", null, null, null, List.of("quest_item"), false, "Proof"), "quest", "all"), "a quest item by its role");
		check(is(slot("Weapon", "SWORD", "rhand", "", List.of(), true, "Quest Sword"), "quest", "all"), "a quest weapon is a quest item");
		check(is(slot(null, null, null, null, null, false, null), "other", "all"), "nothing known - other, never null");
	}

	/** kb\items.json: every item gets a place, every category is used; the catalog as AiGmStockBody builds it. */
	private static Map<Integer, String[]> catalog(Path root) throws Exception
	{
		final Object kb = AiData.parseJson(Files.readString(root.resolve("kb").resolve("items.json"), StandardCharsets.UTF_8));
		final List<?> items = (List<?>) ((Map<?, ?>) kb).get("items");
		final Map<Integer, String[]> places = new HashMap<>();
		final Map<String, Integer> perCat = new TreeMap<>();
		final Map<String, Integer> perSub = new TreeMap<>();
		boolean known = true;
		for (Object o : items)
		{
			final Map<?, ?> m = (Map<?, ?>) o;
			final List<String> roles = new ArrayList<>();
			if (m.get("roles") instanceof List<?> rl)
			{
				rl.forEach(r -> roles.add(String.valueOf(r)));
			}
			final AiGmStock.Slot s = AiGmStock.slotOf(new AiGmStock.Kind(AiData.getString(o, "type", ""), AiData.getString(o, "sub", ""), AiData.getString(o, "bodypart", ""), AiData.getString(o, "handler", ""), roles, AiData.getBoolean(o, "quest", false), AiData.getString(o, "name", "")));
			final AiGmStock.Category c = AiGmStock.category(s.cat());
			known &= (c != null) && (AiGmStock.subOf(c, s.sub()) != null);
			perCat.merge(s.cat(), 1, Integer::sum);
			perSub.merge(s.cat() + "/" + s.sub(), 1, Integer::sum);
			final String grade = AiData.getString(o, "grade", "NONE");
			places.put(AiData.getInt(o, "id"), new String[]
			{
				s.cat(),
				s.sub(),
				AiGmStock.GRADES.contains(grade) ? grade : "NONE",
				AiData.getString(o, "name", "")
			});
		}
		check(items.size() > 9000, "kb\\items.json: " + items.size() + " items read");
		check(known, "kb: every item lands in a category and a part the page knows");
		for (AiGmStock.Category c : AiGmStock.CATEGORIES)
		{
			check(perCat.getOrDefault(c.id(), 0) > 0, "kb: the category " + c.id() + " has items (" + perCat.getOrDefault(c.id(), 0) + ")");
			for (AiGmStock.Sub s : c.subs())
			{
				check(perSub.getOrDefault(c.id() + "/" + s.id(), 0) > 0, "kb: the part " + c.id() + "/" + s.id() + " has items");
			}
		}
		check(perCat.getOrDefault("other", 0) < 2500, "kb: \"other\" is not the dump of everything (" + perCat.getOrDefault("other", 0) + ")");
		check("weapon".equals(places.get(1)[0]) && "sword1".equals(places.get(1)[1]), "kb: item 1 (Short Sword) - a one-handed sword");
		check("shots".equals(places.get(1835)[0]), "kb: item 1835 (Soulshot: No Grade) - shots");
		check("crystal".equals(places.get(1458)[0]) && "grade".equals(places.get(1458)[1]), "kb: item 1458 (Crystal: D-Grade) - a grade crystal");
		check("consumable".equals(places.get(728)[0]), "kb: item 728 (Mana Potion) - a consumable");
		check(places.containsKey(AiGmStock.ADENA), "kb: adena is in the catalog (the currency of a line must be a known item)");
		return places;
	}

	// ---------------------------------------------------------------- the stock

	private static void stock(Map<Integer, String[]> places)
	{
		final Map<Integer, Long> prices = new HashMap<>();
		prices.put(1, 768L);
		prices.put(1835, 7L);
		prices.put(99_999_999, 5L);
		final AiGmStock.Stock first = AiGmStock.first(prices, places);
		check(first.lines().size() == 2, "first stock: the items of the shop the catalog knows (an unknown id is left out)");
		check(first.lines().get(1).on() && first.lines().get(1).bots() && (first.lines().get(1).currency() == AiGmStock.ADENA) && (first.lines().get(1).price() == 768), "first stock: on, for the bots too, adena, the shop's price");
		check(first.flag("weapon").on() && first.flag("weapon").bots(), "first stock: every category on, for the bots too");
		check((AiGmStock.price(first, 1) == 768) && (AiGmStock.botPrice(first, 1) == 768) && (AiGmStock.price(first, 2) == -1), "first stock: sold to everybody at 768; an item not in it is not sold");
		check((AiGmStock.price(null, 1) == -1) && (AiGmStock.botPrice(null, 1) == -1) && !AiGmStock.sold(null, first.lines().get(1)), "no stock - nothing is sold by it");

		// A save of the page: a new item for the players only, a price, a category switched off for the bots.
		final List<Integer> refused = new ArrayList<>();
		final List<Object> changes = new ArrayList<>();
		changes.add(map("id", 2, "on", true, "price", 5000, "cat", "quest", "name", "Hacked"));
		changes.add(map("id", 1, "price", 1000));
		changes.add(map("id", 77_777_777, "on", true));
		changes.add(map("id", 3, "on", true, "cur", 88_888_888, "price", 1));
		changes.add("junk");
		final AiGmStock.Stock next = AiGmStock.saved(first, map("shots", map("bots", false), "nothing", map("on", false)), changes, places, refused);
		final AiGmStock.Line two = next.lines().get(2);
		check((two != null) && two.on() && !two.bots() && (two.price() == 5000), "save: a new line is on, for the players only until the owner says else");
		check((two != null) && "weapon".equals(two.cat()) && !"Hacked".equals(two.name()), "save: the place and the name of a line are the catalog's, never the page's");
		check((AiGmStock.price(next, 2) == 5000) && (AiGmStock.botPrice(next, 2) == -1), "save: \"players only\" - sold, but not to a bot");
		check((next.lines().get(1).price() == 1000) && next.lines().get(1).on() && next.lines().get(1).bots(), "save: a change of the price keeps the rest of the line");
		check(refused.contains(77_777_777) && refused.contains(3) && !next.lines().containsKey(3), "save: an unknown item and an unknown currency are refused");
		check((AiGmStock.price(next, 1835) == 7) && (AiGmStock.botPrice(next, 1835) == -1), "save: a category switched off for the bots - its items are for the players only");
		check(!next.cats().containsKey("nothing"), "save: an unknown category is not written");
		check(first.lines().get(1).price() == 768, "save: the stock before is not changed (a snapshot)");

		final AiGmStock.Stock off = AiGmStock.saved(next, map("weapon", map("on", false)), List.of(), places, refused);
		check((AiGmStock.price(off, 1) == -1) && (AiGmStock.price(off, 1835) == 7), "save: a category switched off sells nothing, the others sell");
		final AiGmStock.Stock other = AiGmStock.saved(next, null, List.of(map("id", 1, "cur", 1458, "price", 3)), places, refused);
		check((AiGmStock.price(other, 1) == -1) && (AiGmStock.botPrice(other, 1) == -1) && AiGmStock.sold(other, other.lines().get(1)), "another currency: sold in the game, no adena price, not for the bots");
		check(AiGmStock.saved(next, null, List.of(map("id", 1, "cur", 1458, "price", 0)), places, refused).lines().get(1).price() == 1, "review 29.12 (2): another currency - one piece at least; \"free\" is adena 0 only");
		final AiGmStock.Stock gone = AiGmStock.saved(next, null, List.of(map("id", 1, "on", false)), places, refused);
		check((AiGmStock.price(gone, 1) == -1) && (gone.lines().get(1).price() == 1000), "a line switched off is not sold and keeps its price");
		final AiGmStock.Stock huge = AiGmStock.saved(next, null, List.of(map("id", 1, "price", 9_999_999_999_999L), map("id", 2, "price", -5)), places, refused);
		check((huge.lines().get(1).price() == AiGmStock.PRICE_MAX) && (huge.lines().get(2).price() == 0), "a price is kept within 0 .. 2 147 483 647");
		// The review of 29.12: the bounds of the core. Item 1835 here: stackable (at most 214 748 a piece), reference price 14 (at least 7 adena).
		final Map<Integer, String[]> bound = new HashMap<>(places);
		final String[] shot = places.get(1835);
		bound.put(1835, new String[]
		{
			shot[0],
			shot[1],
			shot[2],
			shot[3],
			"7",
			"214748"
		});
		final List<Integer> out = new ArrayList<>();
		final AiGmStock.Stock dear = AiGmStock.saved(next, null, List.of(map("id", 1835, "on", true, "price", 1_000_000)), bound, out);
		check((dear.lines().get(1835).price() == 214_748) && out.isEmpty() && ((214_748L * 10_000) <= Integer.MAX_VALUE), "review 29.12: a stackable item is never dearer than price x amount can hold (no adena out of nothing)");
		final AiGmStock.Stock cheap = AiGmStock.saved(next, null, List.of(map("id", 1835, "on", true, "price", 1)), bound, out);
		check((cheap.lines().get(1835).price() == 7) && (AiGmStock.price(cheap, 1835) == 7), "review 29.12: an adena price below half of the reference one is raised to it - the bots pay what the player pays");
		final AiGmStock.Stock crystal = AiGmStock.saved(next, null, List.of(map("id", 1835, "on", true, "cur", 1458, "price", 1)), bound, out);
		check(crystal.lines().get(1835).price() == 1, "review 29.12: the least price is for adena only");
		bound.put(1835, new String[]
		{
			shot[0],
			shot[1],
			shot[2],
			shot[3],
			"500000",
			"214748"
		});
		final AiGmStock.Stock never = AiGmStock.saved(next, null, List.of(map("id", 1835, "on", true, "price", 600_000)), bound, out);
		check(!never.lines().get(1835).on() && out.contains(1835) && (AiGmStock.price(never, 1835) == -1), "review 29.12: a stackable item whose least adena price cannot be held is not sold, the page is told");
		check((AiGmStock.bounds(places.get(1))[0] == 0) && (AiGmStock.bounds(places.get(1))[1] == AiGmStock.PRICE_MAX) && (AiGmStock.bounds(null)[1] == AiGmStock.PRICE_MAX), "a place without the bounds - none");

		// The file.
		final String json = AiGmStock.json(next);
		final AiGmStock.Stock back = AiGmStock.parse(json);
		check((back != null) && back.lines().equals(next.lines()), "file: the lines come back as written");
		check((back != null) && !back.flag("shots").bots() && back.flag("shots").on() && back.flag("weapon").bots(), "file: the switches of the categories come back");
		check(json.contains("\"format\": " + AiGmStock.FORMAT), "file: the format number is written");
		check(AiGmStock.parse("[1, 2]") == null, "file: a text that is no stock - none");
		final AiGmStock.Stock broken = AiGmStock.parse("{\"items\": [{\"id\": 1, \"on\": true, \"price\": 5, \"cat\": \"weapon\"}, {\"id\": -4, \"cat\": \"weapon\"}, {\"id\": 9, \"cat\": \"junk\"}, 7]}");
		check((broken != null) && (broken.lines().size() == 1) && (broken.lines().get(1).currency() == AiGmStock.ADENA), "file: a broken line is left out, a missing currency is adena");
		check(AiGmStock.quote("a\"b\\c\nd").equals("\"a\\\"b\\\\c\\nd\""), "file: a name is written as a JSON string");
		check(AiGmStock.readFile(Path.of("no_such_gmshop.json")) == null, "file: not there - no stock (the shop of the datapack)");

		// The facade of the bots.
		AiGmStock.set(null);
		check(!AiGmStock.custom(), "facade: no stock saved - the shop of the datapack");
		AiGmStock.set(next);
		check(AiGmStock.custom() && (AiGmStock.stock() == next), "facade: a saved stock is the truth");
		check(AiGmShop.open(), "facade: the GM shop is open in the harness");
		check((AiGmShop.botPrice(1) == 1000) && (AiGmShop.botPrice(2) == -1), "facade: the bots' price of the stock");
		check(AiGmShop.sellers(1, List.of(AiGmShop.NPC_ID, 30001)).contains(AiGmShop.NPC_ID), "facade: the GM shop is a seller of what it sells to the bots");
		check(!AiGmShop.sellers(2, List.of(AiGmShop.NPC_ID, 30001)).contains(AiGmShop.NPC_ID) && AiGmShop.sellers(2, List.of(AiGmShop.NPC_ID, 30001)).contains(30001), "facade: \"players only\" - the GM shop is no seller for a bot, a merchant still is");
		check(AiBrain.isGmShopItem(1) && !AiBrain.isGmShopItem(2) && (AiBrain.gmBotPrice(1) == 1000) && (AiBrain.gmBotPrice(2) == -1), "facade: AiBrain asks the stock");
		check((AiMultisell.gmPrice(2) == 5000) && (AiMultisell.gmPrice(4) == -1), "facade: the Market's cap is the price anybody can buy at");
		AiGmStock.set(null);
		check(AiGmShop.botPrice(1) == -1, "facade: no stock - no bots' price from it");
		check(AiGmShop.sellers(2, List.of(AiGmShop.NPC_ID)).contains(AiGmShop.NPC_ID), "facade: no stock - the GM shop sells as the knowledge base says");
	}

	private static Map<String, Object> map(Object... kv)
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2)
		{
			m.put(String.valueOf(kv[i]), kv[i + 1]);
		}
		return m;
	}

	/** The datapack's GM shop (src\datapack\multisell\custom\91*.xml) as the first stock: nothing of it is lost. */
	private static void datapack(Path root, Map<Integer, String[]> places) throws Exception
	{
		final Map<Integer, Long> prices = new HashMap<>();
		final Pattern line = Pattern.compile("<ingredient id=\"57\" count=\"(\\d+)\" />\\s*<production id=\"(\\d+)\" count=\"1\" />");
		int files = 0;
		try (Stream<Path> list = Files.list(root.resolve("src").resolve("datapack").resolve("multisell").resolve("custom")))
		{
			for (Path p : list.filter(f -> f.getFileName().toString().matches("91\\d{5}\\.xml")).toList())
			{
				files++;
				final Matcher m = line.matcher(Files.readString(p, StandardCharsets.UTF_8));
				while (m.find())
				{
					prices.merge(Integer.parseInt(m.group(2)), Long.parseLong(m.group(1)), Math::min);
				}
			}
		}
		check((files > 40) && (prices.size() > 500), "datapack: " + files + " GM shop lists, " + prices.size() + " items for adena");
		final AiGmStock.Stock first = AiGmStock.first(prices, places);
		check(first.lines().size() == prices.size(), "datapack: every item of today's shop is in the first stock (" + first.lines().size() + " of " + prices.size() + ")");
		int sold = 0;
		for (AiGmStock.Sheet s : AiGmStock.sheets(first))
		{
			sold += s.lines().size();
		}
		check(sold == prices.size(), "datapack: every item of today's shop is on a list of the new one (" + sold + ")");
		final Map<String, Integer> perCat = new TreeMap<>();
		first.lines().values().forEach(l -> perCat.merge(l.cat(), 1, Integer::sum));
		check((perCat.getOrDefault("weapon", 0) > 100) && (perCat.getOrDefault("armor", 0) > 100) && (perCat.getOrDefault("jewel", 0) > 20) && (perCat.getOrDefault("shots", 0) > 15), "datapack: weapons, armor, jewels and shots of today's shop land in their categories " + perCat);
		check(!perCat.containsKey("quest"), "datapack: nothing of today's shop is taken for a quest item " + perCat);
		System.out.println("note today's shop by category: " + perCat);
	}

	// ---------------------------------------------------------------- the lists and the windows

	private static void made() throws Exception
	{
		final Map<Integer, AiGmStock.Line> lines = new TreeMap<>();
		lines.put(1, new AiGmStock.Line(1, true, true, 57, 768, "weapon", "sword1", "NONE", "Short Sword"));
		lines.put(2, new AiGmStock.Line(2, true, true, 57, 100, "weapon", "sword1", "NONE", "Long <Sword> & Co -- x"));
		lines.put(3, new AiGmStock.Line(3, true, false, 5575, 9, "weapon", "bow", "S", "Draconic Bow"));
		lines.put(4, new AiGmStock.Line(4, true, true, 57, 50, "armor", "heavy", "D", "Plate"));
		lines.put(5, new AiGmStock.Line(5, false, true, 57, 50, "armor", "robe", "D", "Robe (off)"));
		lines.put(6, new AiGmStock.Line(6, true, true, 57, 3, "material", "all", "NONE", "Iron Ore"));
		lines.put(7, new AiGmStock.Line(7, true, true, 57, 3, "shots", "soulshot", "NONE", "Soulshot"));
		lines.put(8, new AiGmStock.Line(8, true, true, 57, 4, "shots", "arrow", "NONE", "Arrow"));
		lines.put(9, new AiGmStock.Line(9, true, true, 57, 4, "dye", "all", "NONE", "Dye (category off)"));
		final Map<String, AiGmStock.Flag> cats = new HashMap<>();
		cats.put("dye", new AiGmStock.Flag(false, true));
		final AiGmStock.Stock stock = new AiGmStock.Stock(cats, lines);
		final List<AiGmStock.Sheet> sheets = AiGmStock.sheets(stock);
		check(sheets.size() == 6, "lists: one per category - grade - part with a sold line (" + sheets.size() + ")");
		check(sheets.get(0).listId() == AiGmStock.LIST_BASE, "lists: the ids go from " + AiGmStock.LIST_BASE);
		check((sheets.get(0).lines().size() == 2) && (sheets.get(0).lines().get(0).id() == 2), "lists: the lines by the price");
		check(sheets.stream().noneMatch(s -> s.lines().stream().anyMatch(l -> (l.id() == 5) || (l.id() == 9))), "lists: a line switched off and a category switched off are on no list");
		check(sheets.stream().anyMatch(s -> s.title().equals("S grade - Bows")), "lists: a graded list is named by the grade and the part");
		check(AiGmStock.sheets(null).isEmpty(), "lists: no stock - no lists");
		// The review of 29.12 (third look), owner 29.12: a price of 0 - "1 adena" in the window; what the shop gives free or below the core's price is sold to an NPC for 0.
		final Map<Integer, AiGmStock.Line> free = new TreeMap<>();
		free.put(20, new AiGmStock.Line(20, true, true, 57, 0, "material", "all", "NONE", "Free Ore"));
		free.put(21, new AiGmStock.Line(21, true, true, 57, 1, "material", "all", "NONE", "Ore for 1"));
		free.put(22, new AiGmStock.Line(22, true, true, 57, 40, "material", "all", "NONE", "Cheap Ore"));
		free.put(23, new AiGmStock.Line(23, true, true, 57, 500, "material", "all", "NONE", "Usual Ore"));
		free.put(24, new AiGmStock.Line(24, true, true, 5575, 1, "material", "all", "NONE", "Ore for ancient adena"));
		free.put(25, new AiGmStock.Line(25, false, true, 57, 0, "material", "all", "NONE", "Ore not sold"));
		final AiGmStock.Stock gifts = new AiGmStock.Stock(new HashMap<>(), free);
		final String freeXml = AiGmStock.multisellXml(AiGmStock.sheets(gifts).get(0), AiGmShop.NPC_ID);
		check(freeXml.contains("<ingredient id=\"57\" count=\"1\" />\r\n\t\t<production id=\"20\" count=\"1\" />") && !freeXml.contains("count=\"0\""), "price 0: the list of the core gets \"1 adena\", never count 0");
		check(AiGmStock.botPrice(gifts, 20) == 0, "price 0: a bot takes the item for 0");
		check(AiGmStock.sellPrice(gifts, 20, 250) == 0, "sale: what the shop gives free is sold to an NPC for 0");
		check(AiGmStock.sellPrice(gifts, 21, 250) == 0, "sale: a price of 1 - sold for 0");
		check(AiGmStock.sellPrice(gifts, 22, 250) == 0, "sale: a price below what the core pays (40 against 250) - sold for 0");
		check((AiGmStock.sellPrice(gifts, 23, 250) == 250) && (AiGmStock.sellPrice(gifts, 23, 500) == 500) && (AiGmStock.sellPrice(gifts, 23, 501) == 0), "sale: a price not below the core's - the usual rules; one adena below - for 0");
		check((AiGmStock.sellPrice(gifts, 24, 250) == 250) && (AiGmStock.sellPrice(gifts, 25, 250) == 250) && (AiGmStock.sellPrice(gifts, 999, 250) == 250) && (AiGmStock.sellPrice(null, 20, 250) == 250), "sale: another currency, a line not sold, an item not in the shop, no stock - the core's price");
		for (int id = 20; id <= 23; id++)
		{
			final long buy = Math.max(1, AiGmStock.price(gifts, id));
			check(AiGmStock.sellPrice(gifts, id, 250) <= buy, "sale: item " + id + " bought in the shop and sold to an NPC gives no adena (bought " + buy + ")");
		}
		final Set<Integer> ids = new HashSet<>();
		for (AiGmStock.Sheet s : sheets)
		{
			ids.add(s.listId());
			final String xml = AiGmStock.multisellXml(s, AiGmShop.NPC_ID);
			boolean parsed = true;
			try
			{
				DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
			}
			catch (Exception e)
			{
				parsed = false;
			}
			check(parsed && xml.contains("<npc>" + AiGmShop.NPC_ID + "</npc>"), "lists: the file of " + s.title() + " is well-formed XML for the NPC of the shop");
		}
		final String bow = AiGmStock.multisellXml(sheets.stream().filter(s -> s.sub().equals("bow")).findFirst().orElseThrow(), AiGmShop.NPC_ID);
		check(bow.contains("<ingredient id=\"5575\" count=\"9\" />") && bow.contains("<production id=\"3\" count=\"1\" />"), "lists: a line - its currency, its price, one piece");

		final List<AiGmStock.Page> pages = AiGmStock.pages(sheets);
		check(pages.get(0).page() == 0, "windows: the first one is the main window");
		final Map<Integer, String> byPage = new HashMap<>();
		pages.forEach(p -> byPage.put(p.page(), p.html()));
		check(byPage.size() == pages.size(), "windows: every page number once");
		final Set<Integer> reached = new HashSet<>();
		final Set<Integer> seen = new HashSet<>();
		final List<Integer> queue = new ArrayList<>(List.of(0));
		boolean dangling = false;
		while (!queue.isEmpty())
		{
			final int page = queue.remove(0);
			if (!seen.add(page))
			{
				continue;
			}
			final String html = byPage.get(page);
			if (html == null)
			{
				dangling = true;
				continue;
			}
			Matcher m = Pattern.compile("_multisell (\\d+)\"").matcher(html);
			while (m.find())
			{
				reached.add(Integer.parseInt(m.group(1)));
			}
			m = Pattern.compile("_Chat (\\d+)\"").matcher(html);
			while (m.find())
			{
				queue.add(Integer.parseInt(m.group(1)));
			}
		}
		check(!dangling && seen.containsAll(byPage.keySet()), "windows: every button leads to a window that is there, no window is lost");
		check(reached.equals(ids), "windows: every list is reached from the main window, and only the lists of the stock");
		final String main = byPage.get(0);
		check(main.contains("value=\"Weapons\"") && main.contains("value=\"Armor\"") && main.contains("value=\"Materials\"") && !main.contains("Dyes") && !main.contains("Jewels"), "windows: the main one names the categories that sell something");
		check(main.contains("value=\"Armor\" action=\"bypass -h npc_%objectId%_multisell "), "windows: a category with one list opens it at once");
		check(main.contains("value=\"Materials\" action=\"bypass -h npc_%objectId%_multisell "), "windows: a category without grades and with one part opens its list at once");
		check(pages.stream().anyMatch(p -> p.html().contains("value=\"No grade\"") && p.html().contains("value=\"S grade\"")), "windows: a graded category opens its grades");
		check(pages.stream().anyMatch(p -> p.html().contains("value=\"Soulshots\"") && p.html().contains("value=\"Arrows\"")), "windows: a category without grades opens its parts");
		check(pages.stream().filter(p -> p.page() != 0).allMatch(p -> p.html().contains("_Chat 0\"")), "windows: every inner window has the way back");
		check(pages.stream().allMatch(p -> p.html().matches("(?s)[\\x00-\\x7f]*")), "windows: plain Latin only (the client of any language shows it)");
		// The review of 28.12 (CLAUDE.md 4b): an empty cell crashes the client - an odd number of buttons leaves none.
		check(pages.stream().noneMatch(p -> p.html().contains("<td width=135 align=center></td>")) && pages.stream().allMatch(p -> !java.util.regex.Pattern.compile("<td[^>]*>\\s*</td>").matcher(p.html()).find()), "windows: no empty cell in any window (an odd number of buttons - &nbsp; in the last cell)");
		final List<AiGmStock.Page> empty = AiGmStock.pages(List.of());
		check((empty.size() == 1) && empty.get(0).html().contains("sells nothing"), "windows: an empty stock - one window that says so");
		check(!empty.get(0).html().contains("<table width=270>\r\n</table>"), "windows: an empty stock - no table without rows (CLAUDE.md 4b)");
		final List<AiGmStock.Page> odd = AiGmStock.pages(sheets.subList(0, 1));
		check(odd.get(0).html().contains("<td width=135 align=center>&nbsp;</td>") && !odd.get(0).html().contains("<td width=135 align=center></td>"), "windows: one button in a row - the second cell is filled, not empty");
	}

	// ---------------------------------------------------------------- the source

	private static void wiring(Path root) throws Exception
	{
		final Path src = root.resolve("src").resolve("aibots");
		final String stock = Files.readString(src.resolve("AiGmStock.java"), StandardCharsets.UTF_8);
		final String body = Files.readString(src.resolve("AiGmStockBody.java"), StandardCharsets.UTF_8);
		final String shop = Files.readString(src.resolve("AiGmShop.java"), StandardCharsets.UTF_8);
		final String map = Files.readString(src.resolve("AiMap.java"), StandardCharsets.UTF_8);
		final String multisell = Files.readString(src.resolve("AiMultisell.java"), StandardCharsets.UTF_8);
		check(!stock.contains("import org.l2jmobius.gameserver.") && !stock.contains("import org.l2jmobius.commons."), "source: AiGmStock is a logic file - no core import");
		check(body.contains("MultisellData.getInstance().load()") && body.contains("HtmCache.getInstance().loadFile("), "source: the body makes the core read the lists and the windows again");
		check(body.contains("AiGmShop.listsChanged()") && body.contains("AiMultisell.dropGmPrices()"), "source: after new lists the open windows are closed and the live prices dropped");
		check(body.contains("\"<npc>\" + AiGmShop.NPC_ID + \"</npc>\""), "source: only a list of the GM shop's NPC is ever deleted or overwritten");
		check(shop.contains("AiGmStock.custom() ? botPrice(g.id()) >= 0 : g.gmShop()"), "source: the gear of the GM shop for a bot - by the stock once it is saved");
		check(shop.contains("AiGmStockBody.startSoon()"), "source: the stock is brought into the game at the server start");
		// The review of 29.12: the call is not under "a stock file exists" - with no file it is what deletes the lists the page left.
		check(!shop.replace("\r\n", "\n").contains("if (AiGmStock.custom())\n\t\t{\n\t\t\tAiGmStockBody.startSoon();"), "review 29.12: the start call is asked without a condition (back to the shipped shop works)");
		check(body.contains("GeneralConfig.CORRECT_PRICES ? Math.max(0, t.getReferencePrice() / 2) : 0") && body.contains("t.isStackable() ? Integer.MAX_VALUE / Math.max(1, GeneralConfig.MULTISELL_AMOUNT_LIMIT) : AiGmStock.PRICE_MAX") && body.contains("AiGmStock.bounded(read, places(), off)"), "review 29.12: the catalog gives the bounds of a price by the core's own numbers; a saved file is brought inside them at the start");
		// The review of 28.12: back to the shipped shop - the lists the page wrote do not stay behind.
		check(stock.contains("append(MADE_MARK)") && AiGmStock.madeByPage("<!-- L2_Bot_Build GM shop: Bows (" + AiGmStock.MADE_MARK + " from data, do not edit by hand) -->") && !AiGmStock.madeByPage("<?xml version=\"1.0\"?>\r\n<list>\r\n\t<npcs>\r\n\t\t<npc>" + AiGmShop.NPC_ID + "</npc>\r\n\t</npcs>\r\n</list>") && !AiGmStock.madeByPage(null), "a list the page wrote carries its mark; a list of the datapack does not");
		check(body.replace("\r\n", "\n").contains("else\n\t\t\t\t{\n\t\t\t\t\tshipped();") && body.replace("\r\n", "\n").contains("if (AiGmStock.madeByPage(Files.readString(p, StandardCharsets.UTF_8)))\n\t\t\t{\n\t\t\t\tFiles.delete(p);"), "source: no stock file at the start - the lists left by the page are deleted, the datapack's stay");
		final int back = body.indexOf("static synchronized int shipped()");
		check((back > 0) && (body.indexOf("AiMultisell.dropGmPrices();", back) > back) && (body.indexOf("MultisellData.getInstance().load();", back) > back) && (body.indexOf("AiGmShop.listsChanged();", back) > back), "source: after that the multisells are read again and the bots' GM shop prices counted anew (no bow for 1 adena left as the Market's cap)");
		check(map.contains("case \"/api/gmshop\" -> post ? AiGmStockBody.save(body) : AiGmStockBody.stateJson()") && map.contains("case \"/api/gmshop/catalog\" -> AiGmStockBody.catalogJson()"), "source: the paths of the page");
		check(multisell.contains("AiGmStock.custom()") && multisell.contains("static Map<Integer, Long> gmListPrices()"), "source: the Market's cap asks the stock; the first stock reads the live lists");
		for (String file : List.of("AiBrain.java", "AiCraftChain.java", "AiErrand.java", "AiShotKit.java", "AiTrip.java"))
		{
			final String text = Files.readString(src.resolve(file), StandardCharsets.UTF_8);
			check(!Pattern.compile("AiGmShop\\.sellers\\((?!\\w+(\\.itemId\\(\\))?, )").matcher(text).find(), "source: " + file + " asks the sellers of an item, not of a list alone");
		}
	}
}
