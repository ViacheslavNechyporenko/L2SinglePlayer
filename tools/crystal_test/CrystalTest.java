package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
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

/**
 * ADR-0101 / ADR-0103 harness (owner quiz 24.12): the bots break into crystals by themselves only the pieces of the owner's list.
 * <ul>
 * <li>V - the one rule AiCrystal.refusal (in the list / not / No grade / off; a special ability weapon follows its base);</li>
 * <li>C - the owner's list data\aibots\crystals.json: written empty at the first start, read, the old format, broken files;</li>
 * <li>P - the page crystals.html on the real knowledge base: the rows (grades, categories, no nameless and no special ability rows),
 * the save and what it writes, the icons of the project for every row;</li>
 * <li>A - the question to a live player about his last piece of a kind (AiCrystalAsk);</li>
 * <li>O - the words of an order to a crystallizer and the lines that are not one; the fee, the grade of the skill;</li>
 * <li>F - the record data\aibots\crystal_orders.json through a restart, what the second trade leaves owed;</li>
 * <li>W - the wiring by the text of the sources, with spoils (a broken copy of the text must fail a check).</li>
 * </ul>
 * No game, no database. Run by run.ps1 in its own working folder (a copy of kb\*.json in data\aibots\kb): args = the project root, the
 * copy of src\aibots. The last line: "CRYSTAL TEST ALL OK (N)" or "CRYSTAL TEST FAILED (...)".
 */
public class CrystalTest
{
	static int _ok;
	static int _bad;

	static void check(boolean c, String what)
	{
		if (c)
		{
			_ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			_bad++;
			System.out.println("  FAIL " + what);
		}
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			final Path root = Path.of(args.length > 0 ? args[0] : ".");
			final Path src = args.length > 1 ? Path.of(args[1]) : root.resolve("src").resolve("aibots");
			AiData.loadKb();
			verdict();
			config();
			page(root);
			ask();
			words();
			orders();
			wiring(root, src);
			System.out.println(_bad == 0 ? "CRYSTAL TEST ALL OK (" + _ok + ")" : "CRYSTAL TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("CRYSTAL TEST FAILED (exception " + e + ")");
		}
		System.exit(code);
	}

	static String read(Path file) throws IOException
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n');
	}

	// ---------------------------------------------------------------- V

	static AiCrystal.Config list(Integer... ids)
	{
		return new AiCrystal.Config(true, Set.of(ids), null);
	}

	static int gearByName(String name)
	{
		for (AiData.Gear g : AiData.getAllGear())
		{
			if (name.equals(g.name()))
			{
				return g.id();
			}
		}
		return -1;
	}

	static void verdict()
	{
		System.out.println("V the one rule AiCrystal.refusal");
		check("not in the owner's list".equals(AiCrystal.refusal(1, 1, AiCrystal.Config.DEFAULT)), "an empty list (the first start): nothing is broken");
		check(AiCrystal.refusal(7, 1, list(7)) == null, "a D piece of the list: broken");
		check(AiCrystal.refusal(7, 5, list(7, 8)) == null, "an S piece of the list: broken");
		check("not in the owner's list".equals(AiCrystal.refusal(9, 2, list(7, 8))), "a piece outside the list: kept (only by a live player's order)");
		check("grade not broken".equals(AiCrystal.refusal(7, 0, list(7))), "No grade: not broken, listed or not");
		check("grade not broken".equals(AiCrystal.refusal(7, 6, list(7))), "a grade above S: not broken");
		check("crystallization off (crystals.json)".equals(AiCrystal.refusal(7, 1, new AiCrystal.Config(false, Set.of(7), null))), "enabled false: nothing broken");
		// A special ability weapon follows its base (owner 24.12: "whatever SA stands on it").
		int base = -1;
		int variant = -1;
		for (AiData.Gear g : AiData.getAllGear())
		{
			final AiData.Bestow b = AiData.bestowOf(g.id());
			if ((b != null) && (AiData.getGear(b.weapon()) != null))
			{
				base = b.weapon();
				variant = g.id();
				break;
			}
		}
		check((base > 0) && (variant != base), "the knowledge base has a special ability weapon (" + variant + " of " + base + ")");
		check((AiCrystal.baseOf(variant) == base) && (AiCrystal.baseOf(base) == base), "baseOf: the variant - its base weapon, a plain piece - itself");
		check(AiCrystal.refusal(AiCrystal.baseOf(variant), 2, list(base)) == null, "the base in the list: its special ability variant is broken too");
		check(AiCrystal.refusal(AiCrystal.baseOf(variant), 2, list(variant)) != null, "the list holds bases only: a variant's own id does nothing");
	}

	// ---------------------------------------------------------------- C

	static void config() throws IOException
	{
		System.out.println("C the owner's list data\\aibots\\crystals.json");
		final String empty = AiCrystal.text(AiCrystal.Config.DEFAULT);
		final AiCrystal.Config def = AiCrystal.parseConfig(empty);
		check(def.enabled() && def.list().isEmpty() && (def.error() == null), "the text written at the first start: on, an empty list, no error");
		check(empty.contains("\"format\": 2") && empty.contains("\"comment\"") && empty.contains("crystals.html") && empty.contains("\"list\": []"), "the text explains itself (format 2, comment, the page)");
		final AiCrystal.Config some = new AiCrystal.Config(false, Set.of(30, 4, 1200, 17, 5, 6, 7, 8, 9, 10, 11, 12), null);
		final String text = AiCrystal.text(some);
		final AiCrystal.Config back = AiCrystal.parseConfig(text);
		check(!back.enabled() && back.list().equals(some.list()) && (back.error() == null), "text -> parse: the same config");
		check(text.indexOf(" 4,") < text.indexOf(" 5,") && text.indexOf("30") < text.indexOf("1200") && text.equals(AiCrystal.text(back)), "the ids are written sorted, the text is stable");
		check(AiData.parseJson(text) instanceof Map<?, ?>, "the text is JSON");
		final AiCrystal.Config off = AiCrystal.parseConfig("{\"enabled\": false}");
		check(!off.enabled() && off.list().isEmpty() && (off.error() == null), "a key that is not there - its default");
		final AiCrystal.Config old = AiCrystal.parseConfig("{\"format\": 1, \"enabled\": false, \"grades\": [\"D\"], \"never\": [7], \"always_low\": [8, \"Saber\"]}");
		check(!old.enabled() && old.list().isEmpty() && (old.error() == null), "the file of ADR-0101 (format 1): only enabled is taken, the list is empty, no error");
		final AiCrystal.Config broken = AiCrystal.parseConfig("{ enabled: tru");
		check(broken.list().isEmpty() && (broken.error() != null), "not JSON: an empty list with the error (never half-applied)");
		check(AiCrystal.parseConfig("[1, 2]").error() != null, "not an object: the error");
		final AiCrystal.Config mixed = AiCrystal.parseConfig("{\"list\": [1, \"2\", \"Saber\", -3, 1.5, 0, null]}");
		check(mixed.list().equals(Set.of(1, 2)) && (mixed.error() != null) && mixed.error().contains("Saber"), "ids as numbers or text; a name, a negative, a fraction, a zero are skipped and named: " + mixed.error());
		final AiCrystal.Config yes = AiCrystal.parseConfig("{\"enabled\": \"yes\"}");
		check(!yes.enabled() && (yes.error() != null), "enabled is true / false only: \"yes\" - off with the error");
		check(AiCrystal.parseConfig("{\"format\": 3}").error() != null, "another format is named");
		check((AiCrystal.idOf(5.0) == 5) && (AiCrystal.idOf("12") == 12) && (AiCrystal.idOf("x") == null) && (AiCrystal.idOf(1.5) == null) && (AiCrystal.idOf(-1.0) == null) && (AiCrystal.idOf(null) == null), "idOf: a whole positive number or its text");
		// The file in the working folder of the run (a server's data\aibots).
		Files.deleteIfExists(AiCrystal.CONFIG_FILE);
		// The default list of the project (kb\crystals_default.json, the owner's choice of 24.12) - the run copies kb\*.json next to the code.
		final Path keptDefault = AiCrystal.DEFAULT_FILE.resolveSibling("crystals_default.kept");
		check(Files.exists(AiCrystal.DEFAULT_FILE), "kb\\crystals_default.json is in the knowledge base of the run");
		final String defText = read(AiCrystal.DEFAULT_FILE);
		final AiCrystal.Config defFile = AiCrystal.parseConfig(defText);
		final Set<Integer> defaults = AiCrystal.defaultsOf(defText);
		check((defFile.error() == null) && defFile.enabled() && (defaults.size() > 100), "the default file: format 2, on, no error, " + defaults.size() + " ids");
		check(AiCrystal.defaultsOf(null).isEmpty() && AiCrystal.defaultsOf("{ broken").isEmpty(), "defaultsOf: no text or a broken one - no defaults");
		check(AiCrystal.firstConfig(Set.of(3, 4)).equals(new AiCrystal.Config(true, Set.of(3, 4), null)), "firstConfig: on, the default list");
		check(AiCrystal.reloadConfig() == null, "no file: written from the default list and read");
		check(Files.exists(AiCrystal.CONFIG_FILE) && read(AiCrystal.CONFIG_FILE).equals(AiCrystal.text(AiCrystal.firstConfig(defaults))) && AiCrystal.config().list().equals(defaults), "the first file is the default list");
		final Set<Integer> pageIds = new java.util.HashSet<>();
		AiCrystal.rows().forEach(r -> pageIds.add(r.id()));
		check(!pageIds.isEmpty() && pageIds.containsAll(defaults), "every default id is a row of the page (" + pageIds.size() + " rows)");
		check((AiCrystal.listForPage().get("defaults") instanceof List<?> dl) && (dl.size() == defaults.size()) && Double.valueOf(defaults.stream().min(Integer::compare).get()).equals(dl.get(0)), "POST /api/ai/crystals/list carries the defaults, sorted");
		// No default file (an old knowledge base): the first file is empty, the page has no defaults.
		Files.move(AiCrystal.DEFAULT_FILE, keptDefault, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		Files.deleteIfExists(AiCrystal.CONFIG_FILE);
		check((AiCrystal.reloadConfig() == null) && read(AiCrystal.CONFIG_FILE).equals(empty) && ((List<?>) AiCrystal.listForPage().get("defaults")).isEmpty(), "no default file: the first file is the empty list");
		Files.move(keptDefault, AiCrystal.DEFAULT_FILE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		Files.writeString(AiCrystal.CONFIG_FILE, empty, StandardCharsets.UTF_8);
		check((AiCrystal.reloadConfig() == null) && AiCrystal.config().list().isEmpty(), "an existing empty list stays empty (the default never overwrites the owner's file)");
		Files.writeString(AiCrystal.CONFIG_FILE, "{\"enabled\": false, \"list\": [5, 6]}", StandardCharsets.UTF_8);
		check((AiCrystal.reloadConfig() == null) && !AiCrystal.config().enabled() && AiCrystal.config().list().equals(Set.of(5, 6)), "a file edited by hand: read again by the button (reloadConfig)");
		final Map<String, Object> page = AiCrystal.reloadFromPage();
		check(Boolean.TRUE.equals(page.get("ok")) && (page.get("error") == null) && (page.get("crystals") instanceof Map<?, ?> st) && Boolean.FALSE.equals(st.get("enabled")) && Double.valueOf(2).equals(st.get("listed")), "POST /api/ai/crystals/reload: ok, the state as read");
		Files.writeString(AiCrystal.CONFIG_FILE, "{ broken", StandardCharsets.UTF_8);
		check((AiCrystal.reloadConfig() != null) && AiCrystal.config().list().isEmpty(), "a broken file: an empty list with the error, not the old half");
		check(AiCrystal.state().get("error") != null, "the state shows the error");
		Files.writeString(AiCrystal.CONFIG_FILE, empty, StandardCharsets.UTF_8);
		AiCrystal.reloadConfig();
	}

	// ---------------------------------------------------------------- P

	static void page(Path root) throws IOException
	{
		System.out.println("P the page crystals.html on the real knowledge base");
		final List<AiCrystal.Row> rows = AiCrystal.rows();
		check(rows.size() > 500, "the rows: every D-S piece of the knowledge base (" + rows.size() + ")");
		final Map<String, Integer> byGrade = new LinkedHashMap<>();
		final Map<String, Integer> byCat = new LinkedHashMap<>();
		boolean named = true;
		boolean plain = true;
		boolean kept = true;
		final Set<Integer> ids = new HashSet<>();
		for (AiCrystal.Row r : rows)
		{
			byGrade.merge(r.grade(), 1, Integer::sum);
			byCat.merge(r.grade() + " " + r.cat(), 1, Integer::sum);
			named &= (r.name().length() > 1) && r.name().chars().anyMatch(Character::isLetter);
			plain &= AiData.bestowOf(r.id()) == null;
			kept &= ids.add(r.id()) && (AiData.getGear(r.id()) != null) && (AiData.getGear(r.id()).temp() == 0);
		}
		check(byGrade.keySet().equals(new java.util.LinkedHashSet<>(List.of("D", "C", "B", "A", "S"))) && new ArrayList<>(byGrade.keySet()).equals(List.of("D", "C", "B", "A", "S")), "the grades D, C, B, A, S in this order: " + byGrade);
		for (String g : List.of("D", "C", "B", "A", "S"))
		{
			check((byCat.getOrDefault(g + " weapon", 0) > 0) && (byCat.getOrDefault(g + " armor", 0) > 0) && (byCat.getOrDefault(g + " jewel", 0) > 0), g + ": weapons " + byCat.get(g + " weapon") + ", armor " + byCat.get(g + " armor") + ", jewels " + byCat.get(g + " jewel"));
		}
		check(named, "no nameless row (\"0\", \"_\")");
		check(plain, "no special ability row (it follows its base weapon)");
		check(kept, "every row once, a piece of gear, no Shadow item");
		check("weapon".equals(AiCrystal.category("weapon")) && "jewel".equals(AiCrystal.category("neck")) && "jewel".equals(AiCrystal.category("ear")) && "jewel".equals(AiCrystal.category("finger")) && "armor".equals(AiCrystal.category("chest")) && "armor".equals(AiCrystal.category("shield")) && "armor".equals(AiCrystal.category(null)), "category: weapon / armor / jewel by the slot");
		boolean ordered = true;
		for (int i = 1; i < rows.size(); i++)
		{
			final AiCrystal.Row x = rows.get(i - 1);
			final AiCrystal.Row y = rows.get(i);
			ordered &= AiData.GRADES.indexOf(x.grade()) <= AiData.GRADES.indexOf(y.grade());
		}
		check(ordered, "the rows go by grade");
		// The save of the page.
		final int a = rows.get(0).id();
		final int b = rows.get(rows.size() - 1).id();
		final AiCrystal.Config was = new AiCrystal.Config(true, Set.of(a), null);
		final Map<String, Object> body = new HashMap<>();
		body.put("list", List.of((double) a, (double) b, 99_999_999.0, "x"));
		final AiCrystal.Config got = AiCrystal.fromPage(body, was, ids);
		check(got.list().equals(Set.of(a, b)) && got.enabled() && (got.error() != null) && got.error().startsWith("2 "), "fromPage: the rows are taken, two strangers are skipped and counted; enabled kept");
		final Map<String, Object> onlyOff = new HashMap<>();
		onlyOff.put("enabled", false);
		final AiCrystal.Config offNow = AiCrystal.fromPage(onlyOff, was, ids);
		check(!offNow.enabled() && offNow.list().equals(Set.of(a)) && (offNow.error() == null), "fromPage: only enabled - the list is kept");
		check((AiCrystal.fromPage("x", was, ids).error() != null) && AiCrystal.fromPage("x", was, ids).list().equals(was.list()), "fromPage: not an object - the error, nothing changed");
		Files.deleteIfExists(AiCrystal.CONFIG_FILE);
		AiCrystal.reloadConfig();
		final Map<String, Object> saved = AiCrystal.saveFromPage(body);
		check(Boolean.TRUE.equals(saved.get("ok")) && (saved.get("error") != null) && AiCrystal.config().list().equals(Set.of(a, b)), "POST /api/ai/crystals/save: taken at once, the strangers named");
		check(AiCrystal.parseConfig(read(AiCrystal.CONFIG_FILE)).list().equals(Set.of(a, b)) && (AiCrystal.parseConfig(read(AiCrystal.CONFIG_FILE)).error() == null), "the file holds the saved list");
		check((AiCrystal.reloadConfig() == null) && AiCrystal.config().list().equals(Set.of(a, b)), "the restart: the list is read back");
		final Map<String, Object> bad = new HashMap<>();
		bad.put("enabled", "yes");
		bad.put("list", List.of());
		final Map<String, Object> refused = AiCrystal.saveFromPage(bad);
		check(Boolean.FALSE.equals(refused.get("ok")) && (refused.get("error") != null) && AiCrystal.config().list().equals(Set.of(a, b)), "a bad body: refused, the list as it was");
		check(Boolean.FALSE.equals(AiCrystal.saveFromPage(null).get("ok")), "no body: refused");
		final Map<String, Object> forPage = AiCrystal.listForPage();
		int on = 0;
		final List<?> items = forPage.get("items") instanceof List<?> l ? l : List.of();
		for (Object o : items)
		{
			on += Boolean.TRUE.equals(AiData.get(o, "on")) ? 1 : 0;
		}
		check(Boolean.TRUE.equals(forPage.get("ok")) && (items.size() == rows.size()) && (on == 2) && (forPage.get("crystals") instanceof Map<?, ?>), "POST /api/ai/crystals/list: every row, two marked, the state");
		check((AiData.get(items.get(0), "name") instanceof String) && (AiData.get(items.get(0), "grade") instanceof String) && (AiData.get(items.get(0), "cat") instanceof String) && (AiData.get(items.get(0), "id") instanceof Double), "a row carries id, name, grade, cat");
		final Map<String, Object> clear = new HashMap<>();
		clear.put("list", List.of());
		clear.put("enabled", true);
		check(Boolean.TRUE.equals(AiCrystal.saveFromPage(clear).get("ok")) && AiCrystal.config().list().isEmpty() && (AiCrystal.saveFromPage(clear).get("error") == null), "an empty list is saved (nothing broken by the bots themselves)");
		// The icons of the project (kb\tools\gen_item_icons.py): every row has its picture.
		final Path icons = root.resolve("src").resolve("aibots").resolve("web").resolve("icons");
		final Object index = AiData.parseJson(read(icons.resolve("index.json")));
		final Map<?, ?> byId = AiData.get(index, "icons") instanceof Map<?, ?> m ? m : Map.of();
		int withIcon = 0;
		int files = 0;
		final Set<String> seen = new HashSet<>();
		for (AiCrystal.Row r : rows)
		{
			final Object name = byId.get(String.valueOf(r.id()));
			if (name instanceof String n)
			{
				withIcon++;
				if (seen.add(n) && Files.isRegularFile(icons.resolve(n + ".png")) && (Files.size(icons.resolve(n + ".png")) > 100))
				{
					files++;
				}
			}
		}
		check((AiData.getInt(index, "format") == 1) && (withIcon == rows.size()), "icons\\index.json names an icon for every row (" + withIcon + " of " + rows.size() + ")");
		check(files == seen.size(), "every named icon is a PNG file of the project (" + files + " of " + seen.size() + ")");
		final byte[] one = Files.readAllBytes(icons.resolve(seen.iterator().next() + ".png"));
		check((one.length > 24) && (one[1] == 'P') && (one[2] == 'N') && (one[3] == 'G') && (one[19] == 32) && (one[23] == 32), "an icon is a 32 x 32 PNG");
	}

	// ---------------------------------------------------------------- A

	static AiCrystalAsk.Piece piece(String slot, boolean full, int grade, int price)
	{
		return new AiCrystalAsk.Piece(slot, full, grade, price);
	}

	static void ask()
	{
		System.out.println("A the question about a live player's last piece (AiCrystalAsk)");
		final AiCrystalAsk.Piece sword = piece("weapon", false, 2, 1000);
		check(AiCrystalAsk.lastOne(sword, List.of()), "nothing else in the bag: the last one");
		check(AiCrystalAsk.lastOne(sword, List.of(piece("chest", false, 3, 9000), piece("finger", false, 5, 9000))), "only pieces of other places: the last one");
		check(!AiCrystalAsk.lastOne(sword, List.of(piece("weapon", false, 3, 10))), "a weapon of a higher grade is kept: no question");
		check(!AiCrystalAsk.lastOne(sword, List.of(piece("weapon", false, 2, 1000))), "the same grade and price (a twin): no question");
		check(!AiCrystalAsk.lastOne(sword, List.of(piece("weapon", false, 2, 5000))), "the same grade, dearer: no question");
		check(AiCrystalAsk.lastOne(sword, List.of(piece("weapon", false, 2, 999))), "the same grade, cheaper: the better one is leaving - the question");
		check(AiCrystalAsk.lastOne(sword, List.of(piece("weapon", false, 1, 999_999))), "a lower grade, whatever its price: the question");
		check(!AiCrystalAsk.lastOne(piece("legs", false, 2, 500), List.of(piece("chest", true, 2, 800))), "legs against a full body armor kept: no question");
		check(AiCrystalAsk.lastOne(piece("legs", false, 2, 500), List.of(piece("chest", false, 2, 800))), "legs against a plain chest: the question");
		check(!AiCrystalAsk.lastOne(piece("chest", true, 2, 500), List.of(piece("legs", false, 3, 100))), "a full body armor against better legs kept: no question");
		check(AiCrystalAsk.samePlace(piece("ear", false, 1, 1), piece("ear", false, 1, 1)) && !AiCrystalAsk.samePlace(piece("ear", false, 1, 1), piece("neck", false, 1, 1)), "samePlace: the slot");
		// The memory of a question on the harness's own clock.
		final long t = 1_000_000L;
		final String k = "gnomy|player1";
		AiCrystalAsk.forget(k);
		check((AiCrystalAsk.question(k) == null) && !AiCrystalAsk.sure(k, 501, t) && !AiCrystalAsk.answer(k, "да", t), "no question waits: a \"yes\" is not an answer");
		AiCrystalAsk.doubt(k, Set.of(501, 502), List.of("Saber", "Bone Helmet"), t);
		final String q = AiCrystalAsk.question(k);
		check((q != null) && q.contains("Saber") && q.contains("Bone Helmet") && q.contains("«да»"), "the question names the pieces and the word: " + q);
		check(!AiCrystalAsk.sure(k, 501, t + 1), "asked, not answered: the piece is not taken");
		check(!AiCrystalAsk.answer(k, "а сколько кристаллов выйдет?", t + 10) && !AiCrystalAsk.sure(k, 501, t + 11), "another line is not the answer, the question stays");
		check(AiCrystalAsk.answer(k, "да", t + 20) && AiCrystalAsk.sure(k, 501, t + 21) && AiCrystalAsk.sure(k, 502, t + 21), "\"да\": both pieces may be taken by the next trade");
		check(!AiCrystalAsk.sure(k, 503, t + 21), "another piece was not asked about: not sure");
		check(!AiCrystalAsk.sure("gnomy|player2", 501, t + 21), "another player: not sure");
		check(AiCrystalAsk.question(k) == null, "answered: no question waits");
		check(!AiCrystalAsk.sure(k, 501, t + 20 + AiCrystalAsk.SURE_MS + 1), "the \"yes\" goes old in 5 minutes");
		AiCrystalAsk.doubt(k, Set.of(501), List.of("Saber"), t);
		check(!AiCrystalAsk.answer(k, "да", t + AiCrystalAsk.SURE_MS + 1) && (AiCrystalAsk.question(k) == null), "a \"yes\" to an old question is not an answer (and the question is dropped)");
		AiCrystalAsk.doubt(k, Set.of(501), List.of("Saber"), t);
		check(AiCrystalAsk.answer(k, "yes", t + 5) && AiCrystalAsk.sure(k, 501, t + 6), "\"yes\" in English");
		AiCrystalAsk.forget(k);
		check(!AiCrystalAsk.sure(k, 501, t + 7), "the order is over: forgotten");
		check(AiCrystalAsk.SAY_SURE.contains("запасной нет") && AiCrystalAsk.SAY_SURE_OK.contains("трейд"), "the lines: no spare; open the trade");
	}

	// ---------------------------------------------------------------- O

	static void words()
	{
		System.out.println("O the words of an order");
		for (String s : List.of("разбей на кристаллы", "Кристаллизуй мне меч", "можешь кристаллизовать?", "кристаллизуйте пожалуйста", "crystallize this", "please Crystallize my sword", "Break it into crystals", "разбейте вещи на кристаллы", "разбей эту пушку", "разбей бижу"))
		{
			check(AiCrystalDeal.order(s), "an order: " + s);
		}
		for (String s : List.of("привет", "разбей ему лицо", "не кристаллизуй", "не надо разбивать вещи", "don't crystallize it", "кристаллы почём?", "разбить лагерь здесь", "Где купить кристаллы?", "crystal clear", "", " "))
		{
			check(!AiCrystalDeal.order(s), "not an order: \"" + s + "\"");
		}
		check(!AiCrystalDeal.order(null), "not an order: null");
		check((AiCrystalDeal.fee(100) == 10) && (AiCrystalDeal.fee(10) == 1) && (AiCrystalDeal.fee(9) == 0) && (AiCrystalDeal.fee(0) == 0), "the fee: a tenth of the crystals, rounded down (" + AiCrystalDeal.FEE_PERCENT + " %)");
		check("D".equals(AiCrystalDeal.topGrade(1)) && "C".equals(AiCrystalDeal.topGrade(2)) && "B".equals(AiCrystalDeal.topGrade(3)) && "A".equals(AiCrystalDeal.topGrade(4)) && "S".equals(AiCrystalDeal.topGrade(5)) && "S".equals(AiCrystalDeal.topGrade(9)), "the grade the skill breaks: level 1 D ... level 5 S (RequestCrystallizeItem)");
	}

	// ---------------------------------------------------------------- F

	static void orders() throws IOException
	{
		System.out.println("F the record data\\aibots\\crystal_orders.json");
		Files.deleteIfExists(AiCrystalDeal.ORDERS_FILE);
		AiCrystalDeal.forgetForTest();
		check(AiCrystalDeal.openOrders() == 0, "no file: no orders");
		final long now = System.currentTimeMillis();
		final AiCrystalDeal.Order owed = new AiCrystalDeal.Order("Gnomy", "Player1", AiCrystalDeal.State.OWED, List.of(new AiCrystalDeal.Piece(1001, 77, "Thing", 1458, 50)), Map.of(1459, 90), List.of(1002), now, 0);
		final AiCrystalDeal.Order asked = new AiCrystalDeal.Order("Gnomy", "Player2", AiCrystalDeal.State.ASKED, List.of(), Map.of(), List.of(), now, now);
		AiCrystalDeal.putForTest(owed);
		AiCrystalDeal.putForTest(asked);
		AiCrystalDeal.save();
		check(Files.exists(AiCrystalDeal.ORDERS_FILE) && read(AiCrystalDeal.ORDERS_FILE).contains("\"Player1\"") && !read(AiCrystalDeal.ORDERS_FILE).contains("Player2"), "written: the owed order, not the request in words");
		check(AiCrystalDeal.held(1001), "a piece of an order is held (not the crystallizer's gear)");
		AiCrystalDeal.forgetForTest();
		check(AiCrystalDeal.held(1002), "the restart: the first look at a piece reads the file - held at once (review 23.12: no window before the slow tick)");
		check(Map.of(1459, 90).equals(AiCrystal.owedBy("GNOMY")) && (AiCrystal.owes("gnomy", 1459) == 90) && (AiCrystal.owes("gnomy", 1458) == 0) && AiCrystal.owedBy("Other").isEmpty(), "owedBy: the crystals a crystallizer owes, any case of the name");
		final AiCrystalDeal.Order back = AiCrystalDeal.orderOf("gnomy", "PLAYER1");
		check((back != null) && (back.state() == AiCrystalDeal.State.OWED) && "Gnomy".equals(back.gnome()) && "Player1".equals(back.player()), "after the restart the order is there (names any case)");
		check((back != null) && (back.pieces().size() == 1) && (back.pieces().get(0).objectId() == 1001) && (back.pieces().get(0).crystals() == 50) && (back.pieces().get(0).crystalId() == 1458) && "Thing".equals(back.pieces().get(0).name()), "the piece not broken yet - whole");
		check((back != null) && Integer.valueOf(90).equals(back.owed().get(1459)) && back.back().equals(List.of(1002)) && (back.since() == now), "the crystals owed and the piece to give back - whole");
		check(AiCrystalDeal.held(1001) && AiCrystalDeal.held(1002), "the pieces are held again after the restart");
		check(AiCrystalDeal.orderOf("Gnomy", "Player2") == null, "the request in words does not live through a restart");
		check(AiCrystalDeal.openOrders() == 1, "one order owed");
		final AiCrystalDeal.Order paying = new AiCrystalDeal.Order("Gnomy", "Player3", AiCrystalDeal.State.OWED, List.of(), Map.of(1458, 90), List.of(1003), now, 0);
		check(AiCrystalDeal.afterPay(paying, null, null) == paying, "no exchange: the order as it was");
		check(AiCrystalDeal.afterPay(paying, Map.of(1458, 0), List.of()) == paying, "nothing went: the order as it was");
		final AiCrystalDeal.Order part = AiCrystalDeal.afterPay(paying, Map.of(1458, 40), List.of());
		check(!part.empty() && Integer.valueOf(50).equals(part.owed().get(1458)) && part.back().equals(List.of(1003)), "a part went: the rest stays owed");
		check(AiCrystalDeal.afterPay(paying, Map.of(1458, 90), List.of(1003)).empty(), "all went: the order is closed");
		// Review 23.12: the write that fails - nothing of an order is broken until a write goes through.
		final Path tmp = AiCrystalDeal.ORDERS_FILE.resolveSibling(AiCrystalDeal.ORDERS_FILE.getFileName() + ".tmp");
		Files.createDirectories(tmp);
		Files.writeString(tmp.resolve("x"), "x", StandardCharsets.UTF_8);
		check(!AiCrystalDeal.save(), "a write that fails: save says so");
		final AiCrystalDeal.Order unsaved = AiCrystalDeal.orderOf("Gnomy", "Player1");
		check((unsaved != null) && (AiCrystalDeal.settle(null, unsaved) == unsaved), "a write that failed: settle breaks nothing (the order as it was)");
		Files.delete(tmp.resolve("x"));
		Files.delete(tmp);
		check(AiCrystalDeal.save(), "the write goes through again");
		final Path broken = AiCrystalDeal.ORDERS_FILE.resolveSibling(AiCrystalDeal.ORDERS_FILE.getFileName() + ".broken");
		Files.deleteIfExists(broken);
		Files.writeString(AiCrystalDeal.ORDERS_FILE, "{ broken", StandardCharsets.UTF_8);
		AiCrystalDeal.forgetForTest();
		check(AiCrystalDeal.openOrders() == 0, "a broken file: no orders, no exception");
		check(Files.exists(broken) && read(broken).equals("{ broken"), "a broken file is kept beside it (.broken) before any write");
		Files.deleteIfExists(broken);
		Files.writeString(AiCrystalDeal.ORDERS_FILE, "{\"format\": 1, \"orders\": [{\"gnome\": \"G\", \"player\": \"Bad\", \"pieces\": [], \"owed\": {\"x\": 5}, \"back\": []}, {\"gnome\": \"G\", \"player\": \"Good\", \"pieces\": [{\"objectId\": 2001, \"itemId\": 77, \"name\": \"T\", \"crystalId\": 1458, \"crystals\": 9}], \"owed\": {}, \"back\": []}]}", StandardCharsets.UTF_8);
		AiCrystalDeal.forgetForTest();
		check((AiCrystalDeal.orderOf("G", "Good") != null) && (AiCrystalDeal.orderOf("G", "Bad") == null) && AiCrystalDeal.held(2001), "one bad order: the others are read, their pieces held");
		check(Files.exists(broken), "one bad order: the file is kept beside it too");
		Files.deleteIfExists(broken);
		Files.writeString(AiCrystalDeal.ORDERS_FILE, "{\"format\": 1, \"orders\": [{\"gnome\": \"G\", \"player\": \"P\", \"pieces\": [], \"owed\": {}, \"back\": []}, {\"gnome\": \"\", \"player\": \"P\", \"owed\": {\"1458\": 5}}]}", StandardCharsets.UTF_8);
		AiCrystalDeal.forgetForTest();
		check(AiCrystalDeal.openOrders() == 0, "an empty order and one without a crystallizer are dropped");
		check(!Files.exists(broken), "a file read without errors is not copied aside");
		Files.deleteIfExists(AiCrystalDeal.ORDERS_FILE);
		AiCrystalDeal.forgetForTest();
		// Review 23.12: a piece a trip through Giran left unbroken rests 6 hours - no candidate, no loop to Giran.
		final long t = System.currentTimeMillis();
		check(!AiCrystal.resting(3001, t), "a piece never tried does not rest");
		AiCrystal.restForTest(3001, t);
		check(AiCrystal.resting(3001, t + 60_000) && AiCrystal.resting(3001, t + AiCrystal.NOT_BROKEN_MS - 1), "left unbroken: rests within 6 hours");
		check(!AiCrystal.resting(3001, t + AiCrystal.NOT_BROKEN_MS) && !AiCrystal.resting(3001, t + 60_000), "after 6 hours: a candidate again (and forgotten)");
	}

	// ---------------------------------------------------------------- W

	static String block(String text, String from, String to)
	{
		final int a = text.indexOf(from);
		final int b = a < 0 ? -1 : text.indexOf(to, a + from.length());
		return (a < 0) || (b < 0) ? "" : text.substring(a, b);
	}

	static final String END = "\n\t}\n";

	static boolean before(String text, String first, String second)
	{
		final int a = text.indexOf(first);
		final int b = text.indexOf(second);
		return (a >= 0) && (b >= 0) && (a < b);
	}

	/** Every check of the wiring: name -> holds. */
	static Map<String, Boolean> wires(Map<String, String> src)
	{
		final Map<String, Boolean> r = new LinkedHashMap<>();
		final String data = src.get("AiData.java");
		final String trip = src.get("AiTrip.java");
		final String crystal = src.get("AiCrystal.java");
		final String deal = src.get("AiCrystalDeal.java");
		final String social = src.get("AiSocial.java");
		final String manager = src.get("AiBotManager.java");
		final String bot = src.get("AiBot.java");
		final String console = src.get("AiConsole.java");
		r.put("AiData.loadKb reads the owner's list (AiCrystal.load), no tier file", data.contains("AiCrystal.load();") && !data.contains("gear_tier.json"));
		final String crys = block(trip, "case CRYSTALLIZE:\n\t\t\t{", "case CRAFT:");
		r.put("AiTrip CRYSTALLIZE: only the candidates of AiCrystal at the Supply Crafter", crys.contains("for (Item item : AiCrystal.candidates(me, _wish.items()))") && crys.contains("AiSocial.crystallize(me, item.getObjectId(), crafter);") && !crys.contains("canCrystallize") && !crys.contains("AiSocial.junk("));
		r.put("AiTrip CRYSTALLIZE: a crystallizer bot standing there first", crys.contains("AiCrystal.orderNear(_bot, me, AiCrystal.candidates(me, _wish.items()), _wish.items(), false);"));
		final String shop = block(trip, "final Set<Integer> forCrystals", "AiSocial.sellToNpc(me, item, target)");
		r.put("AiTrip SHOP: only the pieces of the list stay for the crystals", shop.contains("_trip.giran() ? AiCrystal.candidateIds(me, _wish.items()) : Set.of()") && shop.contains("if (!forCrystals.contains(item.getObjectId()))"));
		final String start = block(trip, "if (AiClanLife.luxuryWork(_bot))", "_trip = plan;");
		r.put("AiTrip start: a crystallizer breaks its own, the rest send the trip through Giran", start.contains("final int lowLeft = AiCrystal.breakOwn(_bot, me, wish.items());") && start.contains("plan = plan.toGiran(\"разбить на кристаллы вещи из списка: \" + lowLeft);"));
		r.put("AiCrystal.candidates: only out of AiSocial.sortBag, its SELL and TRADE", crystal.contains("return candidates(p, AiSocial.sortBag(p, AiSocial.profile(p), wish));") && crystal.contains("for (AiBrain.Use u : List.of(AiBrain.Use.SELL, AiBrain.Use.TRADE))"));
		r.put("AiCrystal.refusal: the companion's kit, an order's piece, a dear item kept", crystal.contains("if (AiCompanion.keeps(p, item) || AiCrystalDeal.held(item.getObjectId()) || AiBag.expensive(item.getId()))"));
		r.put("AiCrystal.reloadConfig: the config field written once", block(crystal, "static String reloadConfig()", END).contains("_config = c; // One write after the whole file was read."));
		final String sort = block(social, "private static Map<AiBrain.Use, List<Item>> sortBag(", "\n\t/**");
		r.put("AiSocial.sortBag: an order's piece and the crystals owed to a live player are KEEP", sort.contains("final java.util.Set<Integer> owedCrystals = AiCrystal.owedBy(player.getName()).keySet();") && sort.contains("if (AiCrystal.held(item.getObjectId()) || owedCrystals.contains(item.getId()))"));
		r.put("AiSocial.missingForCraft: the crystals owed to a live player are not crafted", block(social, "public static String missingForCraft(", END).contains("- AiCrystal.owes(player.getName(), ing[0]);"));
		r.put("AiMarket.surplusOf: the crystals owed to a live player are no surplus", block(src.get("AiMarket.java"), "static Map<Integer, Integer> surplusOf(AiBot bot)", END).contains("AiCrystal.owedBy(p.getName()).forEach((id, n) -> out.computeIfPresent(id, (k, v) -> v > n ? v - n : null));"));
		final String kept = block(social, "static boolean keptFromBreak(Player player, Item item)", END);
		r.put("AiSocial.keptFromBreak: the spare, the PK spare, the clan's piece, the carried one, the kit, a dear item", kept.contains("AiCompanion.keeps(player, item)") && kept.contains("AiClanBring.carried(id)") && kept.contains("AiBag.expensive(item.getId())") && kept.contains("AiClanStock.heldForClan(player).contains(id)") && kept.contains("AiEnchantSpare.spareObjects(player).contains(id)") && kept.contains("(pkSpare(player, profile(player)) == id)"));
		r.put("AiSocial.crystallizeFor: the client's pieces asked by keptFromBreak", block(social, "static synchronized int crystallizeFor(", END).contains("keptFromBreak(client, item) || !mayBreak(gnome, item)"));
		r.put("AiCrystalDeal.held: the file read first (the restart)", block(deal, "static boolean held(int objectId)", END).contains("ensureLoaded();"));
		r.put("AiCrystalDeal.settle: nothing broken while the order is not on the disk", before(block(deal, "static Order settle(Player me, Order o)", END), "if (_unsaved && !save())", "AiSocial.crystallizeOwn(me, p.objectId())"));
		r.put("AiCrystalDeal.load: a file read with errors is kept aside", block(deal, "static void load()", END).contains("keepBroken();"));
		final String req = block(deal, "static boolean onTradeRequest(AiBot bot, Player player)", END);
		r.put("AiCrystalDeal.onTradeRequest: a piece held when the bot confirms; nothing to give - no trade window", req.contains("HELD.add(item.getObjectId());") && req.contains("if (!hasToGive(me, now))") && req.contains("SAY_NOT_YET"));
		final String taking = block(social, "static void takeItemsTrade(", "\n\t/**");
		r.put("AiSocial.takeItemsTrade / giveItemsTrade: an error still reports, once", taking.contains("report.run();\n\t\t\t\t}") && block(social, "static void giveItemsTrade(", "\n\t/**").contains("report.run();\n\t\t\t\t}") && taking.contains("if (state[2])"));
		r.put("AiTrip CRYSTALLIZE: what the crafter did not break rests (no loop to Giran)", crys.contains("AiCrystal.notBroken(me, _wish.items());"));
		r.put("AiCrystal.candidates: a resting piece is no candidate", crystal.contains("&& !resting(item.getObjectId(), now) && low(p, item)"));
		r.put("AiSocial.sortBag: a piece of the list is not held for the Market", sort.contains("&& !AiCrystal.low(player, item) && AiBazaarBot.holdForMarket("));
		r.put("AiSocial.tradeGear: a piece of the list is not listed", block(social, "public static List<Item> tradeGear(", END).contains("&& !AiCrystal.low(player, it))"));
		r.put("AiSocial.countsAsGear: an order's piece is not the crystallizer's gear", block(social, "public static boolean countsAsGear(Player player, Item item)", END).contains("if (!item.isEquipped() && AiCrystal.held(item.getObjectId()))"));
		final String best = block(social, "public static int equipBest(Player player, AiBrain.Profile profile)", END);
		r.put("AiSocial.equipBest: an order's piece is not put on; the jewels watched", best.contains("!AiCrystal.held(item.getObjectId()) && wearable(player, item)") && best.contains("jewelWatch(player, profile, tried, equipped >= 15);"));
		r.put("AiSocial.junkCrystals: the crystals of the candidates", block(social, "public static int junkCrystals(", END).contains("for (Item item : AiCrystal.candidates(player, wish))"));
		final String may = block(social, "static boolean mayBreak(Player gnome, Item item)", END);
		r.put("AiSocial.mayBreak: the rules of RequestCrystallizeItem (the skill level, hero / shadow / time-limited / augmented)", may.contains("(crystallizeLevel(gnome) >= grade)") && may.contains("item.isHeroItem() || item.isShadowItem() || item.isTimeLimitedItem() || item.isAugmented()"));
		r.put("AiSocial.crystallizeLevel: the skill CommonSkill.CRYSTALLIZE", social.contains("player.getSkillLevel(CommonSkill.CRYSTALLIZE.getId())"));
		r.put("AiSocial.crystallizeOwn: the companion's kit never; its own pieces by keptFromBreak, an order's by its owner's rules", block(social, "static synchronized CraftResult crystallizeOwn(Player player, int objectId)", END).contains("AiCompanion.keeps(player, item) || (!AiCrystal.held(objectId) && keptFromBreak(player, item)) || !mayBreak(player, item)"));
		r.put("AiSocial.giveObject: the quest lab cut off", block(social, "static int giveObject(Player donor, Player receiver, int objectId)", END).contains("(AiQuestLab.is(donor.getName()) != AiQuestLab.is(receiver.getName()))"));
		final String take = block(social, "static void takeItemsTrade(", "\n\t/**");
		r.put("AiSocial.takeItemsTrade: confirms only when every piece fits and the bot puts nothing", take.contains("all &= (item != null) && fits.test(item);") && take.contains("(mine.getItemCount() == 0)"));
		r.put("AiSocial.giveItemsTrade: confirms only when the player puts nothing", block(social, "static void giveItemsTrade(", "\n\t/**").contains("(theirs.getItemCount() == 0)"));
		r.put("AiCrystalDeal: the companion on service and the labs' bots take no orders", block(deal, "static boolean crystallizer(AiBot bot, Player p)", END).contains("!AiCompanion.serving(bot) && !lab(bot.getName())") && block(deal, "static boolean lab(String name)", END).contains("AiCraftLab.isLab(name) || AiQuestLab.is(name)"));
		final String received = block(deal, "static void received(AiBot bot, Player me, Player player, List<Integer> ids)\n", END);
		r.put("AiCrystalDeal.received: the record written before anything is broken", before(received, "save(); // Written before anything is broken", "final Order done = settle(me, o);"));
		final String word = block(deal, "static boolean onWord(AiBot bot, Player player, String text)", END);
		r.put("AiCrystalDeal.onWord: a live player's words only", word.contains("AiBotManager.getInstance().isBot(player))") && word.contains("if (!order(text))"));
		r.put("AiCrystalDeal.onWord: the \"yes\" to the last-piece question before the words of an order", before(word, "AiCrystalAsk.answer(key(bot.getName(), player.getName()), text, System.currentTimeMillis())", "if (!order(text))"));
		r.put("AiCrystalDeal.onTradeRequest: the last piece of a kind is not taken without the \"yes\"; the question after the trade", req.contains("!AiCrystalAsk.sure(k, item.getObjectId(), System.currentTimeMillis()) && AiCrystalAsk.lastOne(player, item, seen)") && req.contains("AiCrystalAsk.doubt(k, doubted.keySet()") && req.contains("AiSocial.whisper(me, player, AiCrystalAsk.question(k));"));
		r.put("AiCrystal.refusal: the list by the base weapon, nothing else", crystal.contains("return refusal(baseOf(item.getId()), g.grade(), _config);") && crystal.contains("return c.list().contains(baseId) ? null : \"not in the owner's list\";") && !crystal.contains("Tier"));
		r.put("AiCrystal.saveFromPage: written before it is taken", before(block(crystal, "static synchronized Map<String, Object> saveFromPage(Object body)", END), "AiChronicle.writeAtomic(CONFIG_FILE, text(clean));", "_config = clean;"));
		r.put("AiConsole: the page's two paths are POST handles", console.contains("case CRYSTALS_LIST_PATH -> json(AiCrystal.listForPage());") && console.contains("case CRYSTALS_SAVE_PATH -> json(AiCrystal.saveFromPage(body));") && console.contains("CRYSTALS_RELOAD_PATH, CRYSTALS_LIST_PATH, CRYSTALS_SAVE_PATH);"));
		r.put("crystals.html / crystals.js: the page posts the list and the save", src.get("crystals.js").contains("post(LIST_PATH, {})") && src.get("crystals.js").contains("post(SAVE_PATH,") && src.get("crystals.js").contains("'X-AiMap': '1'") && src.get("crystals.html").contains("crystals.js") && src.get("settings.html").contains("href=\"crystals.html\""));
		r.put("AiBotManager.onTradeRequest: the crystal order first", before(manager, "AiCrystal.onTradeRequest(bot, requester)", "bot.getShots().onTradeRequest(requester)"));
		r.put("AiBotManager.heard: a whisper of an order before the model", before(manager, "AiCrystal.onWord(_bots.get(target.getName().toLowerCase()), sender, text)", "ask(_bots.get(target.getName().toLowerCase()), sender.getName(), true, ChatType.WHISPER"));
		r.put("AiBotManager.heard: an order aloud to the named bot", manager.contains("if (!party && AiCrystal.onNear(sender, text, named))"));
		r.put("AiBotManager.wipe: what a crystallizer owes goes to the player", manager.contains("out.addAll(AiCrystal.wipe(bot.getName(), bp));"));
		r.put("AiBot.tick: the crystallizer's tick and the gear watch", bot.contains("AiCrystal.tick(this, p);") && bot.contains("gearWatch(p, System.currentTimeMillis());"));
		r.put("AiConsole: the button's path and the state part", console.contains("case CRYSTALS_RELOAD_PATH -> json(AiCrystal.reloadFromPage());") && console.contains("m.put(\"crystals\", section(\"crystals\", AiCrystal::state));") && console.contains("CRYSTALS_RELOAD_PATH = \"/api/ai/crystals/reload\""));
		r.put("settings.js / settings.html: the button posts the reload", src.get("settings.js").contains("post(CRYSTALS_RELOAD_PATH, {})") && src.get("settings.js").contains("renderCrystals(s.crystals);") && src.get("settings.html").contains("id=\"crystalsReloadBtn\""));
		r.put("setup\\23_world.ps1: crystal_orders.json in the ledger, crystals.json in the settings", src.get("23_world.ps1").contains("'cloud_bots.json', 'crystal_orders.json', 'buffer_schemes.json')") && src.get("23_world.ps1").contains("'traders.json', 'crystals.json', 'gmshop.json', 'buffer.json')"));
		return r;
	}

	static void wiring(Path root, Path dir) throws IOException
	{
		System.out.println("W the wiring by the text of the sources");
		final Map<String, String> src = new HashMap<>();
		for (String f : List.of("AiData.java", "AiTrip.java", "AiCrystal.java", "AiCrystalDeal.java", "AiSocial.java", "AiBotManager.java", "AiBot.java", "AiConsole.java", "AiMarket.java"))
		{
			src.put(f, read(dir.resolve(f)));
		}
		src.put("settings.js", read(root.resolve("src").resolve("aibots").resolve("web").resolve("settings.js")));
		src.put("settings.html", read(root.resolve("src").resolve("aibots").resolve("web").resolve("settings.html")));
		src.put("crystals.js", read(root.resolve("src").resolve("aibots").resolve("web").resolve("crystals.js")));
		src.put("crystals.html", read(root.resolve("src").resolve("aibots").resolve("web").resolve("crystals.html")));
		src.put("23_world.ps1", read(root.resolve("setup").resolve("23_world.ps1")));
		final Map<String, Boolean> base = wires(src);
		base.forEach((name, ok) -> check(ok, name));
		System.out.println("S the spoils: a broken copy of the text fails a check");
		final String[][] spoils =
		{
			{"AiData.java", "AiCrystal.load();", ""},
			{"AiCrystalDeal.java", " && AiCrystalAsk.lastOne(player, item, seen)", " && false"},
			{"AiCrystalDeal.java", "AiSocial.whisper(me, player, AiCrystalAsk.question(k));", ""},
			{"AiCrystal.java", "return refusal(baseOf(item.getId()), g.grade(), _config);", "return refusal(item.getId(), g.grade(), _config);"},
			{"AiCrystal.java", "return c.list().contains(baseId) ? null : \"not in the owner's list\";", "return null;"},
			{"AiConsole.java", "case CRYSTALS_SAVE_PATH -> json(AiCrystal.saveFromPage(body));", "case CRYSTALS_SAVE_PATH -> null;"},
			{"crystals.js", "'X-AiMap': '1'", "'X-Other': '1'"},
			{"AiTrip.java", "for (Item item : AiCrystal.candidates(me, _wish.items()))", "for (Item item : AiSocial.junk(me, AiSocial.profile(me), _wish.items()))"},
			{"AiTrip.java", "if (!forCrystals.contains(item.getObjectId()))", "if (true)"},
			{"AiTrip.java", "final int lowLeft = AiCrystal.breakOwn(_bot, me, wish.items());", "final int lowLeft = 0;"},
			{"AiCrystal.java", "List.of(AiBrain.Use.SELL, AiBrain.Use.TRADE)", "List.of(AiBrain.Use.SELL, AiBrain.Use.TRADE, AiBrain.Use.KEEP)"},
			{"AiCrystal.java", " || AiCrystalDeal.held(item.getObjectId())", ""},
			{"AiSocial.java", "if (AiCrystal.held(item.getObjectId()) || owedCrystals.contains(item.getId()))", "if (AiCrystal.held(item.getObjectId()))"},
			{"AiSocial.java", " - AiCrystal.owes(player.getName(), ing[0]);", ";"},
			{"AiMarket.java", "AiCrystal.owedBy(p.getName()).forEach(", "java.util.Map.<Integer, Integer>of().forEach("},
			{"AiSocial.java", " || AiEnchantSpare.spareObjects(player).contains(id)", ""},
			{"AiSocial.java", "keptFromBreak(client, item) || !mayBreak(gnome, item)", "!mayBreak(gnome, item)"},
			{"AiCrystalDeal.java", "\t\tensureLoaded(); // Review 23.12: after a restart", "\t\t// Review 23.12: after a restart"},
			{"AiCrystalDeal.java", "if (_unsaved && !save())", "if (false)"},
			{"AiCrystalDeal.java", "\t\t\tkeepBroken();", ""},
			{"AiCrystalDeal.java", "if (!hasToGive(me, now))", "if (false)"},
			{"AiTrip.java", "AiCrystal.notBroken(me, _wish.items());", "0;"},
			{"AiCrystal.java", "&& !resting(item.getObjectId(), now) && low(p, item)", "&& low(p, item)"},
			{"AiSocial.java", "&& !AiCrystal.low(player, item) && AiBazaarBot", "&& AiBazaarBot"},
			{"AiSocial.java", "if (!item.isEquipped() && AiCrystal.held(item.getObjectId()))", "if (false)"},
			{"AiSocial.java", "!AiCrystal.held(item.getObjectId()) && wearable(player, item)", "wearable(player, item)"},
			{"AiSocial.java", "(crystallizeLevel(gnome) >= grade)", "(crystallizeLevel(gnome) > 0)"},
			{"AiSocial.java", "all &= (item != null) && fits.test(item);", "all &= item != null;"},
			{"AiSocial.java", "AiCompanion.keeps(player, item) || (!AiCrystal.held(objectId) && keptFromBreak(player, item)) || !mayBreak(player, item)", "AiCompanion.keeps(player, item) || !mayBreak(player, item)"},
			{"AiCrystalDeal.java", "!AiCompanion.serving(bot) && !lab(bot.getName())", "!lab(bot.getName())"},
			{"AiCrystalDeal.java", "save(); // Written before anything is broken", "// no record"},
			{"AiBotManager.java", "AiCrystal.onTradeRequest(bot, requester)", "false"},
			{"AiBotManager.java", "out.addAll(AiCrystal.wipe(bot.getName(), bp));", ""},
			{"AiBot.java", "AiCrystal.tick(this, p);", ""},
			{"AiConsole.java", "case CRYSTALS_RELOAD_PATH -> json(AiCrystal.reloadFromPage());", "case CRYSTALS_RELOAD_PATH -> null;"},
			{"23_world.ps1", "'cloud_bots.json', 'crystal_orders.json', 'buffer_schemes.json')", "'cloud_bots.json', 'buffer_schemes.json')"},
		};
		for (String[] sp : spoils)
		{
			final String text = src.get(sp[0]);
			if (!text.contains(sp[1]))
			{
				check(false, "spoil of " + sp[0] + ": the text to break is not there - " + sp[1]);
				continue;
			}
			final Map<String, String> broken = new HashMap<>(src);
			broken.put(sp[0], text.replace(sp[1], sp[2]));
			check(wires(broken).containsValue(Boolean.FALSE), "spoil caught: " + sp[0] + " without \"" + (sp[1].length() > 70 ? sp[1].substring(0, 70) + "..." : sp[1]).replace("\n", " ").replace("\t", "") + "\"");
		}
	}
}
