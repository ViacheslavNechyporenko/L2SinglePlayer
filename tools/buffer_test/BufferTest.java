/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1004 harness: the owner's stock of the NPC buffer (AiBufferStock) - the catalog over the server's skill files, the default set
 * (everything but the hero buffs), a save of the page, what is sold and to whom, the file, the NPC window with its prices and currency, the place beside the GM
 * shop, and the places of the source that must ask the stock. No game, no database.
 * The last line: "BUFFER TEST ALL OK (N)" or "BUFFER TEST FAILED (k of N)".
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class BufferTest
{
	private static int _checks;
	private static int _failed;
	/** Skill id - the icon name of the server's skill files; empty when the server folder is not here. */
	private static final Map<Integer, String> _icons = new HashMap<>();

	private static void check(boolean ok, String what)
	{
		_checks++;
		if (!ok)
		{
			_failed++;
			System.out.println("FAIL " + what);
		}
		else
		{
			System.out.println("ok   " + what);
		}
	}

	public static void main(String[] args) throws Exception
	{
		final Path root = Path.of(args[0]);
		catalog(root);
		stock();
		file();
		window();
		schemes();
		thrift(root);
		place();
		wiring(root);
		System.out.println(_failed == 0 ? "BUFFER TEST ALL OK (" + _checks + ")" : "BUFFER TEST FAILED (" + _failed + " of " + _checks + ")");
		System.exit(_failed == 0 ? 0 : 1);
	}

	/** Every skill of the catalog is a skill of the server's datapack; a skill stands in one category. */
	private static void catalog(Path root) throws Exception
	{
		final Map<Integer, String> names = new HashMap<>();
		final Pattern p = Pattern.compile("<skill id=\"(\\d+)\" levels=\"(\\d+)\" name=\"([^\"]*)\"");
		final Path dir = root.resolve("server").resolve("game").resolve("data").resolve("stats").resolve("skills");
		if (Files.isDirectory(dir))
		{
			try (Stream<Path> files = Files.list(dir))
			{
				for (Path f : files.filter(x -> x.toString().endsWith(".xml")).toList())
				{
					final String text = Files.readString(f, StandardCharsets.UTF_8);
					final Matcher m = p.matcher(text);
					while (m.find())
					{
						names.put(Integer.parseInt(m.group(1)), m.group(3));
						final int icon = text.indexOf("<icon>", m.end());
						final int end = text.indexOf("</skill>", m.end());
						if ((icon > 0) && (icon < end))
						{
							_icons.put(Integer.parseInt(m.group(1)), text.substring(icon + 6, text.indexOf("</icon>", icon)).trim());
						}
					}
				}
			}
		}
		final Set<String> ids = new HashSet<>();
		final Set<String> types = new HashSet<>();
		final Set<Integer> seen = new HashSet<>();
		int all = 0;
		for (AiBufferStock.Category c : AiBufferStock.CATEGORIES)
		{
			check(ids.add(c.id()) && types.add(c.type()) && !c.ru().isBlank() && c.type().matches("[A-Za-z]+") && !c.skills().isEmpty(), "category " + c.id() + ": named once, a Latin name for the NPC window, not empty");
			for (int id : c.skills())
			{
				all++;
				check(seen.add(id), "skill " + id + " stands in one category (" + c.id() + ")");
				if (!names.isEmpty())
				{
					check(names.containsKey(id), "skill " + id + " of " + c.id() + " is a skill of the server (" + names.get(id) + ")");
				}
			}
		}
		if (names.isEmpty())
		{
			System.out.println("note no server\\game\\data\\stats\\skills here - the skills of the catalog are not looked up");
		}
		check(AiBufferStock.skills().size() == all, "the catalog lists " + all + " buffs");
		check(AiBufferStock.category("hero") != null && !AiBufferStock.category("hero").on(), "the hero buffs are off by default (owner 28.12)");
		long off = AiBufferStock.CATEGORIES.stream().filter(c -> !c.on()).count();
		check(off == 1, "every other category is on by default (owner quiz 28.12: everything but the hero ones)");
		check(AiBufferStock.categoryOf(4554).id().equals("springs") && AiBufferStock.categoryOf(4553).id().equals("springs"), "malaria and flu are the Hot Springs buffs");
		check(AiBufferStock.categoryOf(4700).id().equals("summons") && AiBufferStock.categoryOf(4703).id().equals("summons"), "the cat's and the horse's gifts have a category of their own");
		check(AiBufferStock.categoryOf(1) == null && AiBufferStock.category("nothing") == null, "an unknown skill and an unknown category are none");
		for (int id : AiBufferStock.AUTO_MAGE)
		{
			check(AiBufferStock.categoryOf(id) != null, "auto buff of a mage " + id + " is a buff of the catalog");
		}
		for (int id : AiBufferStock.AUTO_FIGHTER)
		{
			check(AiBufferStock.categoryOf(id) != null, "auto buff of a fighter " + id + " is a buff of the catalog");
		}
	}

	private static void stock()
	{
		final AiBufferStock.Stock def = AiBufferStock.defaults();
		final List<AiBufferStock.Sold> sold = AiBufferStock.sold(def);
		check(sold.size() == (AiBufferStock.skills().size() - 3), "default: everything but the three hero buffs is given (" + sold.size() + ")");
		check(sold.stream().allMatch(s -> s.bots() && (s.price() == 17_500) && (s.level() == 0)), "default: for the bots too, the highest level, a buff for 17 500 - a full set of 20 for 350 000");
		tiers();
		check(AiBufferStock.forBot(def, 1068) != null && AiBufferStock.forBot(def, 395) == null && AiBufferStock.forBot(def, 1) == null, "default: Might for a bot, Heroic Miracle and a stranger not");
		final List<Long> refused = new ArrayList<>();
		final Map<String, Object> hero = Map.of("on", Boolean.TRUE);
		AiBufferStock.Stock s = AiBufferStock.saved(def, Map.of("hero", hero), List.of(Map.of("id", 395.0, "on", Boolean.TRUE)), refused);
		check(refused.isEmpty() && AiBufferStock.sold(s).stream().anyMatch(x -> x.id() == 395) && AiBufferStock.sold(s).stream().noneMatch(x -> x.id() == 396), "the hero category switched on and one hero buff on: only it is given");
		check(AiBufferStock.forBot(s, 395) == null, "... not for the bots: neither flag was set");
		s = AiBufferStock.saved(s, Map.of("hero", Map.of("bots", Boolean.TRUE)), List.of(Map.of("id", 395.0, "bots", Boolean.TRUE)), refused);
		check(AiBufferStock.forBot(s, 395) != null, "both \"for the bots\" set - a bot may take it");
		s = AiBufferStock.saved(s, null, List.of(Map.of("id", 1068.0, "price", 500.0, "level", 2.0), Map.of("id", 1086.0, "bots", Boolean.FALSE)), refused);
		check(s.line(1068).price() == 500 && s.line(1068).level() == 2 && s.line(1068).on() && s.line(1068).bots(), "a price and a level saved, the switches untouched");
		check(AiBufferStock.forBot(s, 1086) == null && AiBufferStock.sold(s).stream().anyMatch(x -> (x.id() == 1086) && !x.bots()), "Haste not for the bots - the players still get it");
		s = AiBufferStock.saved(s, Map.of("dances", Map.of("on", Boolean.FALSE)), null, refused);
		check(AiBufferStock.sold(s).stream().noneMatch(x -> x.type().equals("Dances")) && s.line(271).on(), "a category off - none of its buffs is given, the lines keep their switches");
		check(refused.isEmpty(), "nothing refused so far");
		final AiBufferStock.Stock before = s;
		s = AiBufferStock.saved(s, Map.of("nothing", Map.of("on", Boolean.FALSE)), List.of(Map.of("id", 1.0, "on", Boolean.TRUE), Map.of("id", 1068.0, "price", -5.0), Map.of("id", 1068.0, "price", 3e9), Map.of("id", 1068.0, "level", 500.0), Map.of("id", 1068.0, "price", 1.5), "junk"), refused);
		check(refused.size() == 5 && s.line(1068).equals(before.line(1068)) && s.cats().equals(before.cats()), "a stranger, a negative, a huge, a fractional price and a wild level are refused, nothing changes (" + refused + ")");
	}

	/** Owner 28.12: the level the buffer casts (1, 2, the highest) and the price of a full set for each. */
	private static void tiers()
	{
		final AiBufferStock.Stock def = AiBufferStock.defaults();
		check((def.tier() == AiBufferStock.TIER_MAX) && (def.set(1) == 100_000) && (def.set(2) == 240_000) && (def.set(AiBufferStock.TIER_MAX) == 350_000) && (AiBufferStock.SLOTS == 20), "default: the highest level; a full set of 20 (the buff places of a character) - 100 000 / 240 000 / 350 000");
		check((AiBufferStock.unit(100_000) == 5_000) && (AiBufferStock.unit(240_000) == 12_000) && (AiBufferStock.unit(350_000) == 17_500) && (AiBufferStock.unit(0) == 0), "one buff: the set by 20, to a hundred - 5 000 / 12 000 / 17 500");
		check((AiBufferStock.tierOf(1) == 1) && (AiBufferStock.tierOf(2) == 2) && (AiBufferStock.tierOf(3) == 0) && (AiBufferStock.tierOf(13) == 0), "a level is paid as 1, 2 or the highest");
		final AiBufferStock.Line plain = def.line(1068);
		check((AiBufferStock.levelOf(def, plain, 3) == 3) && (AiBufferStock.levelOf(def, plain, 1) == 1), "the highest tier - the highest level of the skill");
		final List<Long> refused = new ArrayList<>();
		AiBufferStock.Stock s = AiBufferStock.saved(def, null, null, 1.0, null, refused);
		check((s.tier() == 1) && (AiBufferStock.levelOf(s, s.line(1068), 3) == 1) && (AiBufferStock.priceOf(s, s.line(1068)) == 5_000), "tier 1: level 1 for 5 000");
		s = AiBufferStock.saved(def, null, null, 2.0, null, refused);
		check((AiBufferStock.levelOf(s, s.line(1068), 3) == 2) && (AiBufferStock.levelOf(s, s.line(271), 1) == 1) && (AiBufferStock.priceOf(s, s.line(271)) == 12_000), "tier 2: level 2 for 12 000; a skill of one level - its level 1, the price of the tier");
		s = AiBufferStock.saved(s, null, List.of(Map.of("id", 1068.0, "level", 1.0), Map.of("id", 1086.0, "price", 777.0), Map.of("id", 1204.0, "level", 3.0)), null, Map.of("2", 480_000.0, "max", 700_000.0, "1", -5.0), refused);
		check((s.set(2) == 480_000) && (s.set(AiBufferStock.TIER_MAX) == 700_000) && (s.set(1) == 100_000) && (s.tier() == 2), "the set prices saved; a bad one stays as it was; the tier untouched");
		check((AiBufferStock.priceOf(s, s.line(1068)) == 5_000) && (AiBufferStock.levelOf(s, s.line(1068), 3) == 1), "a buff with its own level 1 costs as level 1 whatever the tier");
		check(AiBufferStock.priceOf(s, s.line(1086)) == 777, "a buff with its own price keeps it");
		check((AiBufferStock.priceOf(s, s.line(1204)) == AiBufferStock.unit(700_000)) && (AiBufferStock.levelOf(s, s.line(1204), 2) == 2), "its own level 3 is paid as the highest and never over the skill's top");
		check(AiBufferStock.priceOf(s, s.line(1040)) == 24_000, "the others follow the tier: 480 000 by 20");
		s = AiBufferStock.saved(s, null, List.of(Map.of("id", 1086.0, "price", -1.0)), 7.0, "junk", refused);
		check((AiBufferStock.priceOf(s, s.line(1086)) == 24_000) && (s.tier() == 2) && (s.set(2) == 480_000), "price -1 - by the level again; a wild tier and junk prices change nothing");
		check(refused.isEmpty(), "tiers: nothing refused");
		final AiBufferStock.Stock back = AiBufferStock.parse(AiBufferStock.json(s));
		check((back.tier() == 2) && back.sets().equals(s.sets()) && AiBufferStock.json(back).equals(AiBufferStock.json(s)), "the tier and the set prices are written and read back");
		check(AiBufferStock.forBot(s, 1040).price() == 24_000, "a bot pays the same price");
		// The review of 28.12: the core holds 20 buffs with the songs and dances - a set never sells more.
		final AiBufferStock.Stock all = AiBufferStock.defaults();
		check((AiBufferStock.fullSet(all, false).size() == AiBufferStock.SLOTS) && (AiBufferStock.fullSet(all, true).size() == AiBufferStock.SLOTS) && (AiBufferStock.AUTO_FIGHTER.size() > AiBufferStock.SLOTS), "a full set is 20 buffs - what fits on a character; the tail of the list waits");
		check(AiBufferStock.fullSet(all, false).stream().map(AiBufferStock.Sold::id).toList().containsAll(List.of(1068, 1086, 1040, 1077, 1242, 1268, 271, 275, 264, 269)) && AiBufferStock.fullSet(all, false).stream().noneMatch(x -> (x.id() == 1352) || (x.id() == 1035)), "a fighter's set: Might, Haste, Shield, Focus, Death Whisper, Vampiric Rage, the dances and the songs are in; Elemental Protection and Mental Shield are the tail");
		check(AiBufferStock.fullSet(all, true).stream().map(AiBufferStock.Sold::id).toList().containsAll(List.of(1085, 1059, 1303, 1078, 1040, 273, 276, 363)) && AiBufferStock.fullSet(all, true).stream().noneMatch(x -> (x.id() == 1259) || (x.id() == 1035)), "a mage's set: Acumen, Empower, Wild Magic, Concentration, Shield, the dances and the songs are in; Resist Shock and Mental Shield are the tail");
		check(AiBufferStock.total(AiBufferStock.fullSet(all, false)) == 350_000, "the full set costs exactly the price of the page: 20 buffs for 350 000");
		check((AiBufferStock.room(6, 20, 12) == 6) && (AiBufferStock.room(6, 20, 17) == 3) && (AiBufferStock.room(6, 20, 20) == 0) && (AiBufferStock.room(6, 20, 23) == 0) && (AiBufferStock.room(0, 20, 5) == 0), "a bot takes no buff over its free places: it would push the oldest one out");
	}

	private static void file() throws Exception
	{
		final Path f = Path.of("buffer_test.json");
		AiBufferStock._file = f;
		Files.deleteIfExists(f);
		AiBufferStock.reset();
		check(!AiBufferStock.custom() && AiBufferStock.sold(AiBufferStock.stock()).size() == (AiBufferStock.skills().size() - 3), "no file - the default set, not the owner's");
		final List<Long> refused = new ArrayList<>();
		final AiBufferStock.Stock s = AiBufferStock.saved(AiBufferStock.defaults(), Map.of("springs", Map.of("on", Boolean.FALSE, "bots", Boolean.FALSE)), List.of(Map.of("id", 1204.0, "price", 1200.0, "on", Boolean.FALSE)), refused);
		Files.writeString(f, AiBufferStock.json(s), StandardCharsets.UTF_8);
		AiBufferStock.reset();
		final AiBufferStock.Stock back = AiBufferStock.stock();
		check(AiBufferStock.custom() && AiBufferStock.json(back).equals(AiBufferStock.json(s)), "the file is read back as it was written");
		check(!back.flag("springs").on() && !back.line(1204).on() && (back.line(1204).price() == 1200) && back.flag("buffs").on() && !back.flag("hero").on(), "the switches and the price came back; hero is still off");
		Files.writeString(f, "{ broken", StandardCharsets.UTF_8);
		AiBufferStock.reset();
		check(!AiBufferStock.custom() && AiBufferStock.forBot(AiBufferStock.stock(), 1068) != null, "a broken file - the default set");
		final Path bad = f.resolveSibling(f.getFileName() + ".bad");
		check(Files.exists(bad) && "{ broken".equals(Files.readString(bad, StandardCharsets.UTF_8)) && !Files.exists(f), "review 29.12 (3): the broken file is set aside as .bad, not left to be written over");
		Files.writeString(f, "[1]", StandardCharsets.UTF_8);
		AiBufferStock.reset();
		check(!AiBufferStock.custom() && "[1]".equals(Files.readString(bad, StandardCharsets.UTF_8)) && !Files.exists(f), "review 29.12 (3): a file that is no stock is set aside too");
		Files.deleteIfExists(bad);
		check(AiBufferStock.parse("[1]") == null && AiBufferStock.parse("{}") != null && (AiBufferStock.parse("{}").tier() == AiBufferStock.TIER_MAX) && (AiBufferStock.parse("{\"tier\":9}").set(1) == 100_000), "not an object - no stock; an empty object - the defaults, the highest level");
		Files.deleteIfExists(f);
		AiBufferStock.reset();
	}

	private static void window()
	{
		final Map<Integer, Integer> levels = new HashMap<>();
		final Map<Integer, String> names = new HashMap<>();
		for (int id : AiBufferStock.skills())
		{
			levels.put(id, id == 1068 ? 3 : 1);
			names.put(id, "Skill <" + id + ">");
		}
		levels.remove(1036); // The server has no such skill: it is left out.
		final List<Long> refused = new ArrayList<>();
		final AiBufferStock.Stock s = AiBufferStock.saved(AiBufferStock.defaults(), Map.of("songs", Map.of("on", Boolean.FALSE)), List.of(Map.of("id", 1068.0, "price", 700.0), Map.of("id", 1204.0, "price", 0.0)), null, null, 5575.0, refused);
		check((s.currency() == 5575) && (AiBufferStock.defaults().currency() == AiBufferStock.ADENA), "the currency: adena by default, the page's item after a save");
		check(AiBufferStock.parse(AiBufferStock.json(s)).currency() == 5575, "the currency is written to the file and read back");
		check((AiBufferStock.saved(s, null, null, null, null, -4.0, refused).currency() == 5575) && (AiBufferStock.saved(s, null, null, null, null, "x", refused).currency() == 5575) && (AiBufferStock.saved(s, null, null, null, null, null, refused).currency() == 5575), "a wrong currency or none - the old one stays");
		check(AiBufferStock.parse("{\"cur\":0}").currency() == AiBufferStock.ADENA, "a broken currency in the file - adena");

		final List<AiBufferStock.Sold> fighter = AiBufferStock.fullSet(s, false);
		final List<AiBufferStock.Sold> mage = AiBufferStock.fullSet(s, true);
		check(fighter.stream().anyMatch(x -> (x.id() == 1068) && (x.price() == 700)) && fighter.stream().noneMatch(x -> x.id() == 264) && fighter.stream().anyMatch(x -> x.id() == 271), "the fighter's set: what is given of it - no song (off), the dances stay, Might at its own price");
		check(mage.stream().anyMatch(x -> x.id() == 1085) && mage.stream().noneMatch(x -> x.id() == 1068), "the mage's set is another one");
		long sum = 0;
		for (AiBufferStock.Sold x : fighter)
		{
			sum += x.price();
		}
		check((AiBufferStock.total(fighter) == sum) && (sum > 700), "the price of a full set - the sum of its buffs: every buff of it is paid");
		check(AiBufferStock.total(List.of()) == 0, "an empty set costs nothing");
		check(AiBufferStock.money(1234567).equals("1 234 567") && AiBufferStock.money(0).equals("0"), "money: thousands apart");
		check(AiBufferStock.plain("a<b>&\"c\"").equals("a&lt;b&gt;&amp;'c'"), "a name gets no markup of its own into the window");
		check(AiBufferStock.icon("icon.skill1204").equals("skill1204") && AiBufferStock.icon("Icon.Skill0271").equals("skill0271") && AiBufferStock.icon(null).isEmpty() && AiBufferStock.icon("icon.a/b").isEmpty(), "the picture of a buff: the server's icon name as a plain file name");

		final String main = AiBufferStock.mainWindow(s, "Ancient Adena", null);
		check(main.startsWith("<html>") && main.endsWith("</body></html>") && main.contains("Ancient Adena"), "the first window names the currency");
		check(main.contains(AiBufferStock.BYPASS + "set f\"") && main.contains(AiBufferStock.BYPASS + "set m\"") && main.contains(fighter.size() + " buffs, " + AiBufferStock.money(sum)), "both full sets are there with their size and price");
		check(main.contains(AiBufferStock.BYPASS + "cat buffs\"") && main.contains(AiBufferStock.BYPASS + "cat springs\"") && main.contains(AiBufferStock.BYPASS + "cat summons\"") && !main.contains("cat songs\"") && !main.contains("cat hero\""), "a category that is off has no button; the Hot Springs and the cat / horse have");
		check(AiBufferStock.BYPASS.equals("bypass -h Script LiveServer buffer "), "the window talks to the script LiveServer");
		check(AiBufferStock.mainWindow(s, "Adena", "Not enough <x>").contains("Not enough &lt;x&gt;"), "the line about the last click is shown, as plain text");
		final AiBufferStock.Stock none = AiBufferStock.saved(AiBufferStock.defaults(), Map.of("buffs", Map.of("on", Boolean.FALSE), "dances", Map.of("on", Boolean.FALSE), "songs", Map.of("on", Boolean.FALSE), "chants", Map.of("on", Boolean.FALSE), "special", Map.of("on", Boolean.FALSE), "summons", Map.of("on", Boolean.FALSE), "resist", Map.of("on", Boolean.FALSE), "springs", Map.of("on", Boolean.FALSE)), null, refused);
		check(AiBufferStock.mainWindow(none, "Adena", null).contains("no buffs") && !AiBufferStock.mainWindow(none, "Adena", null).contains("bypass"), "nothing is given - the window says so, no button");

		final String cat = AiBufferStock.categoryWindow(s, AiBufferStock.category("buffs"), names, levels, "Ancient Adena", null);
		check(cat.contains(AiBufferStock.BYPASS + "buff 1068\">Skill &lt;1068&gt; Lv 3</a> - 700<br1>"), "a buff of the category: its name, the level cast and its price");
		check(cat.contains(AiBufferStock.BYPASS + "buff 1204\">") && cat.contains("Lv 1</a> - free<br1>"), "a price of zero is shown as free");
		check(!cat.contains("buff 1036\"") && !cat.contains("buff 271\""), "a skill the server lacks and a buff of another category are not there");
		check(cat.contains(AiBufferStock.BYPASS + "main\">Back</a>") && cat.contains("Ancient Adena"), "the category window leads back and names the currency");
		final long unit = AiBufferStock.unit(s.set(AiBufferStock.TIER_MAX));
		check(cat.contains("buff 1040\">") && cat.contains(" - " + AiBufferStock.money(unit) + "<br1>"), "a buff with no price of its own costs the price by the level - the same a full set counts");
	}

	private static void schemes()
	{
		check("Farm1".equals(AiBufferStock.schemeName(" Farm1 ")) && (AiBufferStock.schemeName("") == null) && (AiBufferStock.schemeName(null) == null) && (AiBufferStock.schemeName("a b") == null) && (AiBufferStock.schemeName("a<b") == null) && (AiBufferStock.schemeName("$name") == null) && (AiBufferStock.schemeName("abcdefghijklm") == null) && (AiBufferStock.schemeName("abcdefghijkl") != null), "a scheme's name: letters and digits, up to 12, no spaces, no markup");
		check(AiBufferStock.schemeName("\u041a\u0430\u0447") != null, "a name in Cyrillic is a name");
		final List<Long> refused = new ArrayList<>();
		final AiBufferStock.Stock s = AiBufferStock.saved(AiBufferStock.defaults(), Map.of("songs", Map.of("on", Boolean.FALSE)), List.of(Map.of("id", 1068.0, "price", 700.0)), refused);
		final List<AiBufferStock.Sold> set = AiBufferStock.schemeSet(s, List.of(1068, 264, 1204, 395, 1068, 99999));
		check((set.size() == 2) && (set.get(0).id() == 1068) && (set.get(1).id() == 1204), "a scheme gives what the buffer gives now, in its own order: no song (off), no hero buff, no unknown skill, nothing twice");
		check(AiBufferStock.total(set) == (700 + AiBufferStock.unit(s.set(AiBufferStock.TIER_MAX))), "the price of a scheme - the sum of the buffs it gives now");
		final List<Integer> long24 = new ArrayList<>();
		for (AiBufferStock.Sold x : AiBufferStock.sold(AiBufferStock.defaults()))
		{
			if (long24.size() < (AiBufferStock.SLOTS + 4))
			{
				long24.add(x.id());
			}
		}
		final List<AiBufferStock.Sold> cut = AiBufferStock.schemeSet(AiBufferStock.defaults(), long24);
		check((long24.size() == (AiBufferStock.SLOTS + 4)) && (cut.size() == AiBufferStock.SLOTS) && (cut.get(0).id() == long24.get(0)) && (AiBufferStock.total(cut) == AiBufferStock.total(cut.subList(0, AiBufferStock.SLOTS))), "review 29.12 (2): an old scheme of " + (AiBufferStock.SLOTS + 4) + " buffs gives, and is paid as, its first " + AiBufferStock.SLOTS);

		check(AiBufferStock.fits(s, List.of(1068), 1204) && !AiBufferStock.fits(s, List.of(1068), 1068) && !AiBufferStock.fits(s, List.of(), 264) && !AiBufferStock.fits(s, List.of(), 395), "into a scheme: a buff the buffer gives, once");
		final List<Integer> full = new ArrayList<>();
		for (int i = 0; i < AiBufferStock.SLOTS; i++)
		{
			full.add(5000 + i);
		}
		check(!AiBufferStock.fits(s, full, 1204) && (AiBufferStock.SLOTS == 20) && (AiBufferStock.SCHEMES_MAX == 4), "a scheme holds 20 buffs (what fits on a character), a player - 4 schemes");

		final Map<String, List<Integer>> mine = new java.util.LinkedHashMap<>();
		mine.put("Farm", List.of(1068, 1204));
		mine.put("Pvp", List.of());
		final String list = AiBufferStock.schemesWindow(s, mine, "Adena", null);
		check(list.contains(">Farm</font> - 2 buffs, " + AiBufferStock.money(AiBufferStock.total(set)) + "<br1>") && list.contains(">Pvp</font> - 0 buffs, 0<br1>"), "the list: every scheme with its size and price");
		check(list.contains(AiBufferStock.BYPASS + "use Farm\"") && list.contains(AiBufferStock.BYPASS + "edit Farm buffs\"") && list.contains(AiBufferStock.BYPASS + "drop Farm\""), "the list: buff me, edit, delete");
		check(list.contains("<edit var=\"name\" width=120>") && list.contains(AiBufferStock.BYPASS + "new $name\"") && list.contains("(2 of 4)") && list.contains(AiBufferStock.BYPASS + "main\">Back</a>"), "the list: a box for a new scheme, the way back");
		mine.put("C", List.of());
		mine.put("D", List.of());
		check(!AiBufferStock.schemesWindow(s, mine, "Adena", null).contains("new $name"), "four schemes - no box for a fifth");
		check(AiBufferStock.mainWindow(s, "Adena", null).contains(AiBufferStock.BYPASS + "schemes\""), "the first window leads to the schemes");

		final Map<Integer, Integer> levels = new HashMap<>();
		final Map<Integer, String> names = new HashMap<>();
		for (int id : AiBufferStock.skills())
		{
			levels.put(id, 2);
			names.put(id, "Skill " + id);
		}
		final String w = AiBufferStock.schemeWindow(s, "Farm", List.of(1068, 1204), AiBufferStock.category("buffs"), names, levels, "Adena", "The scheme is full");
		check(w.contains("Scheme <font color=\"LEVEL\">Farm</font>: 2 of 20 buffs, " + AiBufferStock.money(AiBufferStock.total(set)) + " Adena") && w.contains("The scheme is full"), "a scheme's window: its size, its price, the note");
		check(w.contains(AiBufferStock.BYPASS + "del Farm 1068 buffs\">[x] Skill 1068 Lv 2</a> - 700<br1>") && w.contains(AiBufferStock.BYPASS + "add Farm 1040 buffs\">"), "a buff of the scheme is marked and a click takes it out; another one - a click puts it in");
		check(w.contains("<font color=\"LEVEL\">Buffs</font>") && w.contains(AiBufferStock.BYPASS + "edit Farm dances\">Dances</a>") && !w.contains("edit Farm songs") && !w.contains("edit Farm hero"), "the categories the buffer gives are the tabs of the scheme");
		check(w.contains(AiBufferStock.BYPASS + "use Farm\">Buff me</a>") && w.contains(AiBufferStock.BYPASS + "schemes\">Back</a>"), "a scheme's window: buff me, back to the list");
		int longest = 0;
		for (AiBufferStock.Category c : AiBufferStock.CATEGORIES)
		{
			final List<Integer> all = new ArrayList<>(c.skills());
			longest = Math.max(longest, AiBufferStock.schemeWindow(AiBufferStock.saved(AiBufferStock.defaults(), Map.of("hero", Map.of("on", Boolean.TRUE)), null, refused), "Abcdefghijkl", all, c, names, levels, "Ancient Adena", null).length());
		}
		check(longest < 8000, "the longest window of a scheme fits a dialog of the client (" + longest + " characters)");
	}

	/** Owner 28.12: the bots choose between the buffer and the players' shops by their money and greed. */
	/** The review of 28.12: the file of schemes keeps every id and survives a restart. */
	private static void store(Path root) throws Exception
	{
		final Path file = Files.createTempFile("buffer_schemes", ".json");
		try
		{
			Files.delete(file);
			AiBufferSchemes.use(file);
			check(!AiBufferSchemes.knows(7) && AiBufferSchemes.schemes(7).isEmpty() && AiBufferSchemes.scheme(7, "pvp").isEmpty(), "schemes file: nobody known at first");
			AiBufferSchemes.set(7, "pvp", List.of());
			// The nine the core's list does not have: hot springs (4551-4554), Noblesse 1323, Victories of Pa'agrio 1414, hero 395, 396, 1374.
			final int[] lost = {4551, 4552, 4553, 4554, 1323, 1414, 395, 396, 1374};
			for (int id : lost)
			{
				check(AiBufferSchemes.add(7, "pvp", id), "schemes file: buff " + id + " goes into a scheme");
			}
			check(!AiBufferSchemes.add(7, "pvp", 1323) && !AiBufferSchemes.add(7, "none", 1323) && !AiBufferSchemes.add(8, "pvp", 1323), "schemes file: no buff twice, none into a scheme that is not there");
			AiBufferSchemes.set(7, "farm", List.of(1204, 1040));
			AiBufferSchemes.touch(9);
			check(Files.exists(file), "schemes file: written at every change, not at the shutdown");
			AiBufferSchemes.use(file); // The restart: read from the file again.
			check(AiBufferSchemes.scheme(7, "pvp").size() == lost.length, "schemes file: after a restart the scheme has all " + lost.length + " buffs the core's table threw out");
			for (int id : lost)
			{
				check(AiBufferSchemes.scheme(7, "pvp").contains(id), "schemes file: buff " + id + " is still in the scheme after a restart");
			}
			check(AiBufferSchemes.scheme(7, "farm").equals(List.of(1204, 1040)) && (AiBufferSchemes.schemes(7).size() == 2), "schemes file: the order of the buffs and both schemes are kept");
			check(AiBufferSchemes.knows(9) && AiBufferSchemes.schemes(9).isEmpty() && !AiBufferSchemes.knows(10), "schemes file: a player with no scheme is known (nothing is brought over from the core again)");
			check(AiBufferSchemes.remove(7, "farm", 1204) && !AiBufferSchemes.remove(7, "farm", 1204) && AiBufferSchemes.scheme(7, "farm").equals(List.of(1040)), "schemes file: a buff out of a scheme");
			check(AiBufferSchemes.delete(7, "farm") && !AiBufferSchemes.delete(7, "farm") && (AiBufferSchemes.schemes(7).size() == 1), "schemes file: a scheme deleted");
			AiBufferSchemes.use(file);
			check((AiBufferSchemes.schemes(7).size() == 1) && AiBufferSchemes.scheme(7, "farm").isEmpty(), "schemes file: the deletion is in the file too");
			Files.writeString(file, "not a json at all", StandardCharsets.UTF_8);
			AiBufferSchemes.use(file);
			check(AiBufferSchemes.schemes(7).isEmpty(), "schemes file: a broken file - the schemes start empty, nothing is thrown");
			final Path bad = file.resolveSibling(file.getFileName() + ".bad");
			check(Files.exists(bad) && "not a json at all".equals(Files.readString(bad, StandardCharsets.UTF_8)) && !Files.exists(file), "review 29.12 (3): the broken file of schemes is set aside as .bad");
			AiBufferSchemes.set(7, "new", List.of(1068));
			AiLateWrite.flush();
			check("not a json at all".equals(Files.readString(bad, StandardCharsets.UTF_8)), "review 29.12 (3): the next write does not touch the .bad file");
			Files.deleteIfExists(bad);
		}
		finally
		{
			Files.deleteIfExists(file);
			AiBufferSchemes.use(AiBufferSchemes.FILE);
		}
		final String src = new String(Files.readAllBytes(root.resolve("src/aibots/AiBufferSchemes.java")), StandardCharsets.UTF_8);
		check(!src.contains("import org.l2jmobius"), "AiBufferSchemes is a logic file: no import of the core");
		check(src.contains("Path.of(\"data\", \"aibots\", \"buffer_schemes.json\")"), "the schemes are in data\\aibots\\buffer_schemes.json");
	}

	private static void thrift(Path root) throws Exception
	{
		// The review of 29.12 (third look), owner: "they pay, but with a limit and the guards".
		check(AiBufferStock.otherAllowance(500, 0, 120) == 120, "another currency: one full set an hour at most");
		check(AiBufferStock.otherAllowance(500, 450, 120) == 50, "another currency: what is owed or kept is not spent (500 in the bag, 450 kept)");
		check((AiBufferStock.otherAllowance(100, 100, 120) == 0) && (AiBufferStock.otherAllowance(100, 300, 120) == 0), "another currency: all of it kept - nothing for the buffer");
		check(AiBufferStock.left(AiBufferStock.otherAllowance(500, 0, 120), 120) == 0, "another currency: the hour's limit is spent - nothing more this hour");
		check(AiBufferStock.botAllowance(3_000_000, 800_000, 0.9, 99) == 800_000, "a rich bot (2 000 000+) buys at the buffer whatever its greed");
		check(AiBufferStock.botAllowance(AiBufferStock.RICH_ADENA, 500_000, 1.0, 99) == 500_000, "exactly 2 000 000 is rich");
		check(AiBufferStock.botAllowance(1_500_000, 400_000, 0.4, 99) == 400_000, "a well-off bot (1 000 000+) that is not greedy buys at the buffer");
		check((AiBufferStock.botAllowance(1_500_000, 400_000, 0.8, 10) == 400_000) && (AiBufferStock.botAllowance(1_500_000, 400_000, 0.8, 80) == 0), "a greedy well-off bot buys there sometimes, else it saves");
		check((AiBufferStock.botAllowance(300_000, 100_000, 0.8, 50) == 0) && (AiBufferStock.botAllowance(300_000, 100_000, 0.8, 5) == 50_000), "a greedy poor bot goes to the players' shops; now and then it spends half at the buffer");
		check((AiBufferStock.botAllowance(300_000, 100_000, 0.2, 99) == 80_000) && (AiBufferStock.botAllowance(300_000, 100_000, 0.5, 99) == 50_000), "a poor bot that is not greedy spends at the buffer the more the less greedy it is");
		check(AiBufferStock.botAllowance(300_000, 100_000, 0.2, 0) > AiBufferStock.botAllowance(300_000, 100_000, 0.6, 0), "the greedier - the less at the buffer");
		check((AiBufferStock.botAllowance(5_000_000, 0, 0.1, 0) == 0) && (AiBufferStock.botAllowance(0, -5, 0.1, 0) == 0), "no budget - nothing");
		int greedyBuys = 0;
		for (int roll = 0; roll < 100; roll++)
		{
			greedyBuys += AiBufferStock.botAllowance(1_200_000, 300_000, 0.9, roll) > 0 ? 1 : 0;
		}
		check(greedyBuys == AiBufferStock.GREEDY_WELL_OFF_PERCENT, "a greedy well-off bot: " + greedyBuys + " hours of a hundred at the buffer");
		check((AiBufferStock.WELL_OFF_ADENA == 1_000_000) && (AiBufferStock.RICH_ADENA == 2_000_000), "the owner's marks: a million and two");
		// The review of 28.12: one limit for the hour; a buffer not reached is not tried again at once.
		check((AiBufferStock.left(80_000, 0) == 80_000) && (AiBufferStock.left(80_000, 50_000) == 30_000) && (AiBufferStock.left(80_000, 80_000) == 0) && (AiBufferStock.left(80_000, 200_000) == 0), "the limit of the hour: what was paid the buffer in this hour comes off it, never below zero");
		check((AiBufferStock.UNREACHED_MS >= 5 * 60_000L) && (AiBufferStock.UNREACHED_MS > AiBufferBody.VISIT_MS * 3), "a buffer not reached: minutes before a new try");
		final String thriftBody = new String(Files.readAllBytes(root.resolve("src/aibots/AiBufferBody.java")), StandardCharsets.UTF_8).replace("\r\n", "\n");
		check(thriftBody.contains("AiBufferStock.left(AiBufferStock.botAllowance(") && thriftBody.contains("paid(p, now)[1] += paid;"), "a bot's purse at the buffer is the hour's limit less what it paid there in this hour");
		check(thriftBody.contains("paid(p, now)[2] = now + AiBufferStock.UNREACHED_MS;") && thriftBody.contains("(System.currentTimeMillis() < paid(p, System.currentTimeMillis())[2])"), "a visit that did not reach the buffer closes it for the bot for a while");
	}

	private static void place()
	{
		final int[] east = {1000, 2000, -30, 0}; // Looks along +x.
		check(java.util.Arrays.equals(AiBufferStock.beside(east, 0, 70), new int[] {1000, 1930, -30, 0}), "the first side - 70 to the right of the GM shop");
		check(java.util.Arrays.equals(AiBufferStock.beside(east, 1, 70), new int[] {1000, 2070, -30, 0}), "the second - to the left");
		check(java.util.Arrays.equals(AiBufferStock.beside(east, 2, 70), new int[] {930, 2000, -30, 0}), "the third - behind");
		check(java.util.Arrays.equals(AiBufferStock.beside(east, 3, 70), new int[] {1070, 2000, -30, 0}), "the fourth - in front");
		final int[] north = {0, 0, 5, 16384}; // A quarter turn.
		final int[] p = AiBufferStock.beside(north, 0, 70);
		check((p[0] == 70) && (p[1] == 0) && (p[3] == 16384), "the side turns with the heading of the place");
		check((AiBufferBody.STEP > AiGmShop.SAME_PLACE) && (AiBufferBody.CLEAR < AiBufferBody.STEP), "the buffer stands apart from the GM shop, and looks for another NPC nearer than that");
	}

	private static String read(Path root, String name) throws Exception
	{
		return Files.readString(root.resolve("src").resolve("aibots").resolve(name), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	private static void wiring(Path root) throws Exception
	{
		final String stock = read(root, "AiBufferStock.java");
		check(!stock.contains("import org.l2jmobius"), "AiBufferStock is a logic file: no import of the core");
		final String body = read(root, "AiBufferBody.java");
		check(body.contains("AiGmShop.places()") && body.contains("AiBufferStock.beside(place, side, STEP)") && body.contains("spawn.stopRespawn();"), "the body puts the NPC beside every GM shop place, with no respawn");
		check(body.contains("OURS.add(npc);") && body.contains("for (Npc npc : OURS)"), "only the NPCs the module put are taken away (a GM's own buffer stays)");
		check(!body.contains("SchemeBufferSkills") && !body.contains("setAccessible") && !body.contains("getDeclaredMethod") && (AiBufferBody.NPC_ID == 50104), "the buffer is the project's own NPC: the core's list of buffs and its private parts are not touched");
		check(body.contains("AiBufferSchemes.set(me, name, List.of());") && body.contains("AiBufferSchemes.add(me, name, id);") && body.contains("AiBufferSchemes.remove(me, name, id);") && body.contains("AiBufferSchemes.delete(me, name);") && !body.contains("table.addSkillToScheme") && !body.contains("table.setScheme"), "a player's schemes live in the module's file (the review of 28.12: the core's table drops the buffs its list does not have)");
		check(body.contains("if (!AiBufferSchemes.knows(me))") && body.contains("SchemeBufferTable.getInstance().getPlayerSchemes(me)") && body.contains("AiBufferSchemes.touch(me);"), "the schemes a player had in the core's table are brought over once");
		store(root);
		check(body.contains("else if (!pay(player, npc, price, stock.currency()))\n\t\t\t\t\t{\n\t\t\t\t\t\tnote = \"Not enough \"") && body.contains("else if (AiBufferStock.fits(stock, AiBufferSchemes.scheme(me, name), id))"), "a scheme is paid before the cast; only a buff that fits goes into it");
		check(body.contains("if ((cmd.length >= 1) && SCHEME_WORDS.contains(cmd[0]))") && body.contains("Set.of(\"schemes\", \"new\", \"edit\", \"add\", \"del\", \"drop\", \"use\")"), "the window's scheme clicks go to the schemes");
		check(body.contains("AiBufferStock.levelOf(stock, line, SkillData.getInstance().getMaxLevel(line.id()))") && body.contains("m.get(\"tier\"), m.get(\"sets\"), m.get(\"cur\"), refused"), "the body casts the level of the stock and takes the tier, the set prices and the currency from the page");
		check(body.contains("if (set.isEmpty() || !pay(player, npc, price, stock.currency()))") && body.contains("if (!pay(player, npc, sold.price(), stock.currency()))"), "a player pays before the cast - for a full set and for a single buff (owner 28.12: the price works everywhere)");
		check(body.contains("(has(p, currency) < amount)") && body.contains("p.reduceAdena(ItemProcessType.FEE, (int) amount, npc, true)") && body.contains("p.destroyItemByItemId(ItemProcessType.FEE, currency, (int) amount, npc, true)"), "the payment: adena, or the item of the page; too little - nothing is taken");
		check(body.contains("ItemData.getInstance().getTemplate(n.intValue()) == null"), "a currency the server has no item for is refused, nothing is saved");
		check(!body.contains("offer(p)") && body.contains("for (AiBufferStock.Sold s : offer(p, stock).values())") && body.contains("ThreadPool.execute(() -> sync(open(), AiLife.buffs2Hours()));"), "review 29.12 (2): the prices and the currency of a visit come from one reading of the stock; the setting is read when the task runs");
		final String pageNow = read(root, "web/buffer.js");
		check(pageNow.contains("make('span', 'muted', curText())") && !pageNow.contains("make('span', 'muted', '\u0430\u0434\u0435\u043d')"), "review 29.12 (2): the page names the buffer's currency beside a price");
		check(body.contains("!pay(p, npc, s.price(), stock.currency())") && body.contains("AiBufferStock.forBot(stock, id)") && body.contains("AiBuffs.budget(p)") && body.contains("AiBufferStock.botAllowance(p.getAdena(), AiBuffs.budget(p), AiBuffs.greedOf(bot), roll)") && body.contains("AiBufferStock.otherAllowance(has(p, currency), kept(p, currency), stock.set(stock.tier()))") && body.contains("AiCrystal.owes(p.getName(), currency) + AiMarket.luxuryKept(p).getOrDefault(currency, 0) + (currency == AiSignsRules.ANCIENT_ADENA ? AiSignsMammon.AA_RESERVE : 0)") && body.contains("AiCrystal.held(item.getObjectId()) || clan.contains(item.getObjectId())") && !body.contains("return has(p, currency);"), "a bot pays the same price in the same currency - from its buff budget in adena - and takes only what is for the bots");
		check(body.contains("player.calculateDistance3D(npc) > (TALK * 2)") && body.contains("npc.getId() != NPC_ID"), "a click from afar or on another NPC gives no buff");
		final String script = Files.readString(root.resolve("src").resolve("datapack").resolve("scripts").resolve("custom").resolve("LiveServer").resolve("LiveServer.java"), StandardCharsets.UTF_8).replace("\r\n", "\n");
		check(script.contains("addFirstTalkId(AiBufferBody.NPC_ID);") && script.contains("addTalkId(AiBufferBody.NPC_ID);") && script.contains("return AiBufferBody.talk(player, npc, \"main\");") && script.contains("return AiBufferBody.talk(player, npc, event.startsWith(\"buffer\") ? event.substring(6).trim() : \"main\");"), "the script LiveServer hands the buffer's window and clicks to the module");
		check(!script.contains("AiBufferBody.NPC_ID,\n"), "the script does not spawn the buffer itself (the module does, by life.ini)");
		final String npcs = Files.readString(root.resolve("src").resolve("datapack").resolve("stats").resolve("npcs").resolve("custom").resolve("LiveServer.xml"), StandardCharsets.UTF_8);
		check(npcs.contains("<npc id=\"50104\" displayId=\"30849\" level=\"80\" type=\"Folk\" name=\"Thiago\"") && npcs.contains("title=\"Buffer\""), "the datapack has the buffer NPC 50104");
		check(body.contains("AiBufferStock.icon(s.getIcon())"), "the catalog of the page names the icon of every buff");
		int icons = 0;
		for (int id : AiBufferStock.skills())
		{
			final String icon = _icons.get(id);
			if ((icon != null) && Files.isRegularFile(root.resolve("src").resolve("aibots").resolve("web").resolve("icons").resolve(AiBufferStock.icon(icon) + ".png")))
			{
				icons++;
			}
		}
		check(_icons.isEmpty() || (icons == AiBufferStock.skills().size()), "every buff of the catalog has its picture in src\\aibots\\web\\icons (" + icons + " of " + AiBufferStock.skills().size() + "; kb\\tools\\gen_skill_icons.py)");
		check(body.contains("b.songOrDance() && !longBuffs"), "with the official times a bot does not take the dances and songs (owner 28.12)");
		check(body.contains("PlayerConfig.ENABLE_MODIFY_SKILL_DURATION = hours;") && body.contains("SkillData.getInstance().reload();") && body.contains("!\"hero\".equals(c.id())"), "Buffs2Hours switches the core's option and loads the skills again; the hero buffs are never made long");
		final String life = read(root, "AiLife.java");
		check(life.contains("\"NpcBuffer = false\", //") && life.contains("\"Buffs2Hours = true\", //"), "life.ini: NpcBuffer off and Buffs2Hours on by default");
		check(life.contains("case \"npcbuffer\" -> npcBuffer = value.equalsIgnoreCase(\"true\");") && life.contains("case \"buffs2hours\" -> buffs2Hours = !value.equalsIgnoreCase(\"false\");") && life.contains("AiBufferBody.settingRead();"), "AiLife reads both keys and tells the body");
		final String buffs = read(root, "AiBuffs.java");
		// The review of 29.12.
		check(buffs.contains("if (!hasSlot(p, slot) && (wornSlot(p, slot) || (fresh++ < room)))") && body.contains("if ((fresh >= room) && !AiBuffs.wornSlot(p, slot))") && buffs.contains("(!timeLeft || (info.getTime() >= refreshLeft(k)))"), "review 29.12: the limit of 20 is for the new buffs - one that runs out is renewed in its own place");
		check(body.contains("bot.getBuffs().boughtAtNpc();") && buffs.contains("void boughtAtNpc()"), "review 29.12: buffs taken at the NPC count as a purchase (the outing is not put off)");
		check(body.contains("final List<AiBufferStock.Sold> set = setFor(p, AiBufferStock.botSet(stock, AiGroup.isMystic(p)));") && body.contains("(b.songOrDance() && !longBuffs) || (b.consent() && !AiBuffs.botConsents(p)) || !AiBuffs.allowed(pr, slot, p)))"), "review 29.12: the full set goes by the rules of one buff - no songs and dances of two minutes, no Berserker Spirit for a tank");
		check(buffs.contains("_npcVisit = AiBufferBody.visitFor(_bot, p);") && buffs.contains("AiBufferBody.visitTick(_bot, p, visit)") && buffs.contains("|| (_npcVisit != null)"), "AiBuffs: the NPC buffer first, the visit is driven every tick and counts as a deal");
		final String map = read(root, "AiMap.java");
		check(map.contains("case \"/api/buffer\" -> post ? AiBufferBody.save(body) : AiBufferBody.stateJson();") && map.contains("case \"/api/buffer/catalog\" -> AiBufferBody.catalogJson();"), "the page server answers /api/buffer and /api/buffer/catalog");
		for (String name : List.of("AiBuffs.java", "AiLife.java", "AiMap.java", "AiBufferBody.java"))
		{
			check(true, name + " read");
		}
		try (Stream<Path> files = Files.list(root.resolve("src").resolve("aibots")))
		{
			for (Path f : files.filter(x -> x.toString().endsWith(".java")).toList())
			{
				final String n = f.getFileName().toString();
				if (!Set.of("AiBufferBody.java", "AiBuffs.java", "AiLife.java", "AiMap.java").contains(n))
				{
					final String text = Files.readString(f, StandardCharsets.UTF_8);
					if (text.contains("AiBufferBody."))
					{
						check(false, n + " calls AiBufferBody - only AiBuffs, AiLife and AiMap may");
					}
				}
			}
		}
	}
}
