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
 * ADR-0101 harness (owner quiz 23.12): the bots break into crystals only the Low gear of its grade.
 * <ul>
 * <li>G - kb\gear_tier.json of kb\tools\gen_gear_tier.py on the real knowledge base: fresh, every grade has Low / Mid / Top, the class
 * table and the top marks are never Low, a variant has the tier of its base, the hand corrections;</li>
 * <li>V - the one rule AiCrystal.refusal (Top / Mid / no tier / enchanted / augmented / special ability / never / always_low / grades / off);</li>
 * <li>C - the owner's config data\aibots\crystals.json: written at the first start, read, broken files;</li>
 * <li>O - the words of an order to a crystallizer and the lines that are not one; the fee, the grade of the skill;</li>
 * <li>F - the record data\aibots\crystal_orders.json through a restart, what the second trade leaves owed;</li>
 * <li>W - the wiring by the text of the sources, with spoils (a broken copy of the text must fail a check).</li>
 * </ul>
 * No game, no database. Run by run.ps1 in its own working folder: args = the project root, the copy of src\aibots, the generator's
 * output folder. The last line: "CRYSTAL TEST ALL OK (N)" or "CRYSTAL TEST FAILED (...)".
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
			final Path gen = args.length > 2 ? Path.of(args[2]) : root.resolve("tools").resolve("crystal_test").resolve("build").resolve("gen");
			generator(root, gen);
			verdict();
			config();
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

	// ---------------------------------------------------------------- G

	static Map<?, ?> items(Object root)
	{
		return AiData.get(root, "items") instanceof Map<?, ?> m ? m : Map.of();
	}

	static String tierOf(Map<?, ?> items, int id)
	{
		return AiData.getString(items.get(String.valueOf(id)), "tier", null);
	}

	static int idByName(Map<?, ?> items, String name)
	{
		for (Map.Entry<?, ?> e : items.entrySet())
		{
			if (name.equals(AiData.getString(e.getValue(), "name", "")))
			{
				return Integer.parseInt(String.valueOf(e.getKey()));
			}
		}
		return -1;
	}

	static void ids(List<?> list, Set<Integer> out)
	{
		for (Object o : list)
		{
			if (o instanceof Double d)
			{
				out.add(d.intValue());
			}
		}
	}

	/** The ids the class table names, "grade|id" (the same walk as gen_gear_tier.py table_ids: a piece is named in the row of a grade). */
	static Set<String> tableIds(Object cg)
	{
		final Set<String> out = new HashSet<>();
		if (AiData.get(cg, "plan") instanceof Map<?, ?> plan)
		{
			for (Object grades : plan.values())
			{
				if (!(grades instanceof Map<?, ?> gm))
				{
					continue;
				}
				for (Map.Entry<?, ?> row : gm.entrySet())
				{
					final Set<Integer> ids = new HashSet<>();
					final Object pl = row.getValue();
					ids(AiData.getList(pl, "weapons"), ids);
					ids(AiData.getList(pl, "shields"), ids);
					if (AiData.get(pl, "jewels") instanceof Map<?, ?> jw)
					{
						for (Object l : jw.values())
						{
							ids(l instanceof List<?> x ? x : List.of(), ids);
						}
					}
					for (Object s : AiData.getList(pl, "sets"))
					{
						ids(AiData.getList(s, "parts"), ids);
					}
					ids.forEach(i -> out.add(row.getKey() + "|" + i));
				}
			}
		}
		if (AiData.get(cg, "class_plan") instanceof Map<?, ?> cp)
		{
			for (Object entry : cp.values())
			{
				if (!(AiData.get(entry, "grades") instanceof Map<?, ?> gm))
				{
					continue;
				}
				for (Map.Entry<?, ?> row : gm.entrySet())
				{
					final Set<Integer> ids = new HashSet<>();
					for (Object a : AiData.getList(row.getValue(), "armor"))
					{
						ids(AiData.getList(a, "parts"), ids);
					}
					for (Object w : AiData.getList(row.getValue(), "weapons"))
					{
						ids(AiData.getList(w, "ids"), ids);
					}
					ids.forEach(i -> out.add(row.getKey() + "|" + i));
				}
			}
		}
		if (AiData.get(cg, "jewels_common") instanceof Map<?, ?> jc)
		{
			for (Map.Entry<?, ?> row : jc.entrySet())
			{
				final Set<Integer> ids = new HashSet<>();
				for (Object l : row.getValue() instanceof List<?> x ? x : List.of())
				{
					ids(l instanceof List<?> y ? y : List.of(), ids);
				}
				ids.forEach(i -> out.add(row.getKey() + "|" + i));
			}
		}
		return out;
	}

	static void generator(Path root, Path gen) throws IOException
	{
		System.out.println("G kb\\gear_tier.json on the real knowledge base");
		final String kbText = read(root.resolve("kb").resolve("gear_tier.json"));
		final Object tiers = AiData.parseJson(kbText);
		final Map<?, ?> items = items(tiers);
		check(AiData.getInt(tiers, "format") == AiCrystal.FORMAT, "format " + AiCrystal.FORMAT);
		check(AiData.get(tiers, "_meta") instanceof Map<?, ?> m && !AiData.getList(m, "sources").isEmpty() && AiData.getString(m, "generator", "").contains("gen_gear_tier.py"), "_meta names the generator and the sources");
		check(read(gen.resolve("plain").resolve("gear_tier.json")).equals(kbText), "kb\\gear_tier.json is fresh (the generator gives the same file now)");
		check(items.size() > 1000, "every D-S piece has a tier (" + items.size() + ")");
		final Map<String, int[]> counts = new LinkedHashMap<>();
		for (String g : List.of("D", "C", "B", "A", "S"))
		{
			counts.put(g, new int[3]);
		}
		boolean known = true;
		for (Object v : items.values())
		{
			final int[] c = counts.get(AiData.getString(v, "grade", ""));
			final String t = AiData.getString(v, "tier", "");
			final int k = "Low".equals(t) ? 0 : "Mid".equals(t) ? 1 : "Top".equals(t) ? 2 : -1;
			if ((c == null) || (k < 0))
			{
				known = false;
				continue;
			}
			c[k]++;
		}
		check(known, "every piece is of a grade D-S and Low / Mid / Top");
		counts.forEach((g, c) -> check((c[0] > 0) && (c[1] > 0) && (c[2] > 0), g + ": Low " + c[0] + ", Mid " + c[1] + ", Top " + c[2] + " - each tier has pieces"));
		counts.forEach((g, c) -> check(c[0] < (c[0] + c[1] + c[2]) / 2, g + ": Low is the smaller part (" + c[0] + " of " + (c[0] + c[1] + c[2]) + ")"));
		final Set<String> table = tableIds(AiData.parseJson(read(root.resolve("kb").resolve("class_gear.json"))));
		int named = 0;
		int low = 0;
		int top = 0;
		final List<String> lows = new ArrayList<>();
		final Set<Integer> seen = new HashSet<>();
		for (String key : table)
		{
			final String grade = key.substring(0, key.indexOf('|'));
			final int id = Integer.parseInt(key.substring(key.indexOf('|') + 1));
			final String t = tierOf(items, id);
			if ((t == null) || !grade.equals(AiData.getString(items.get(String.valueOf(id)), "grade", "")) || !seen.add(id))
			{
				continue; // No grade, or named in the row of another grade (a D earring in the No grade row) - the rule of its own grade.
			}
			named++;
			if ("Low".equals(t))
			{
				low++;
				lows.add(String.valueOf(id));
			}
			if ("Top".equals(t))
			{
				top++;
			}
		}
		check((named > 300) && (low == 0), "the class table (" + named + " D-S pieces) is never Low" + (lows.isEmpty() ? "" : ": " + lows));
		check(top >= (named * 9) / 10, "the class table is Top (" + top + " of " + named + "; the rest - sealed / coupon pieces)");
		int marked = 0;
		int markedLow = 0;
		for (Object g : AiData.getList(AiData.parseJson(read(root.resolve("kb").resolve("gear.json"))), "items"))
		{
			if (Boolean.TRUE.equals(AiData.get(g, "top")) && (tierOf(items, AiData.getInt(g, "id")) != null))
			{
				marked++;
				markedLow += "Low".equals(tierOf(items, AiData.getInt(g, "id"))) ? 1 : 0;
			}
		}
		check((marked > 50) && (markedLow == 0), "gear.json top (" + marked + ") is never Low");
		int variants = 0;
		boolean sameAsBase = true;
		for (Object v : items.values())
		{
			if (AiData.get(v, "base") instanceof Double b)
			{
				variants++;
				sameAsBase &= AiData.getString(v, "tier", "").equals(tierOf(items, b.intValue())) || "override".equals(AiData.getString(v, "why", ""));
			}
		}
		check((variants > 100) && sameAsBase, "a special ability weapon has the tier of its base (" + variants + ")");
		boolean sealedNotLow = true;
		for (Object v : items.values())
		{
			if ("sealed".equals(AiData.getString(v, "why", "")))
			{
				sealedNotLow &= !"Low".equals(AiData.getString(v, "tier", ""));
			}
		}
		check(sealedNotLow, "a sealed piece is never Low");
		// The hand corrections of the harness (run.ps1): by name, any case of the tier, bad lines reported.
		final Object over = AiData.parseJson(read(gen.resolve("over").resolve("gear_tier.json")));
		final Map<?, ?> oi = items(over);
		final int saber = idByName(oi, "Saber");
		final int dle = idByName(oi, "Dark Legion's Edge");
		check((saber > 0) && "Top".equals(tierOf(oi, saber)) && "override".equals(AiData.getString(oi.get(String.valueOf(saber)), "why", "")), "a correction by name: Saber = Top");
		check((dle > 0) && "Low".equals(tierOf(oi, dle)), "a correction with the tier in small letters: Dark Legion's Edge = low");
		boolean variantFollows = false;
		for (Object v : oi.values())
		{
			if ((AiData.get(v, "base") instanceof Double b) && (b.intValue() == dle))
			{
				variantFollows = true;
				check("Low".equals(AiData.getString(v, "tier", "")), "a corrected base takes its variants along: " + AiData.getString(v, "name", ""));
				break;
			}
		}
		check(variantFollows, "Dark Legion's Edge has a special ability variant");
		final List<?> problems = AiData.get(over, "_meta") instanceof Map<?, ?> m ? AiData.getList(m, "problems") : List.of();
		check(problems.size() == 3, "three bad lines of the corrections reported (" + problems + ")");
		check(problems.toString().contains("No Such Thing Anywhere") && problems.toString().contains("no \"=\"") && problems.toString().contains("Low, Mid or Top"), "the problems name the line: no item, no \"=\", a bad tier");
		// The reader.
		check(AiCrystal.loadTiers(tiers) == null, "AiCrystal.loadTiers reads the file");
		check((AiCrystal.tier(saber) != null) && AiCrystal.tier(saber).name().equalsIgnoreCase(tierOf(items, saber)), "AiCrystal.tier = the file (Saber " + tierOf(items, saber) + ")");
		final Map<String, Object> wrong = new HashMap<>();
		wrong.put("format", 2.0);
		wrong.put("items", Map.of());
		check((AiCrystal.loadTiers(wrong) != null) && (AiCrystal.tier(saber) == null), "another format: refused, nothing is Low");
		check((AiCrystal.loadTiers(null) != null) && (AiCrystal.tier(saber) == null), "no file: refused, nothing is Low");
		AiCrystal.loadTiers(tiers);
	}

	// ---------------------------------------------------------------- V

	static void verdict()
	{
		System.out.println("V the one rule AiCrystal.refusal");
		final AiCrystal.Config d = AiCrystal.Config.DEFAULT;
		final AiCrystal.Tier low = AiCrystal.Tier.LOW;
		check(AiCrystal.refusal(1, "Saber", 1, 0, false, false, false, low, d) == null, "Low D, plain: broken");
		check(AiCrystal.refusal(1, "X", 5, 0, false, false, false, low, d) == null, "Low S, plain: broken");
		check("mid".equals(AiCrystal.refusal(1, "X", 2, 0, false, false, false, AiCrystal.Tier.MID, d)), "Mid: kept (the Market)");
		check("top".equals(AiCrystal.refusal(1, "X", 3, 0, false, false, false, AiCrystal.Tier.TOP, d)), "Top: kept");
		check("top".equals(AiCrystal.refusal(1, "X", 3, 0, false, false, true, low, d)), "a top mark of the server over a Low tier: kept");
		check("no tier".equals(AiCrystal.refusal(1, "X", 2, 0, false, false, false, null, d)), "no tier in the file: kept");
		check("enchanted +1".equals(AiCrystal.refusal(1, "X", 2, 1, false, false, false, low, d)), "enchanted +1: kept");
		check("augmented".equals(AiCrystal.refusal(1, "X", 2, 0, true, false, false, low, d)), "augmented: kept");
		check("special ability".equals(AiCrystal.refusal(1, "X", 2, 0, false, true, false, low, d)), "special ability: kept");
		check("grade not broken".equals(AiCrystal.refusal(1, "X", 0, 0, false, false, false, low, d)), "No grade: not broken");
		check("grade not broken".equals(AiCrystal.refusal(1, "X", 6, 0, false, false, false, low, d)), "a grade above S: not broken");
		final AiCrystal.Config owner = AiCrystal.parseConfig("{\"never\": [7, \"Saber\"], \"always_low\": [8, \"Big Sword\", 9]}");
		check("never (crystals.json)".equals(AiCrystal.refusal(7, "X", 1, 0, false, false, false, low, owner)), "never by id");
		check("never (crystals.json)".equals(AiCrystal.refusal(1, "SABER", 1, 0, false, false, false, low, owner)), "never by name, any case");
		check(AiCrystal.refusal(8, "X", 2, 0, false, false, false, AiCrystal.Tier.MID, owner) == null, "always_low by id over Mid: broken");
		check(AiCrystal.refusal(1, "big sword", 2, 0, false, false, true, AiCrystal.Tier.TOP, owner) == null, "always_low by name over Top: broken (the owner's word)");
		check("enchanted +3".equals(AiCrystal.refusal(8, "X", 2, 3, false, false, false, low, owner)), "always_low does not break an enchanted piece");
		final AiCrystal.Config both = AiCrystal.parseConfig("{\"never\": [9], \"always_low\": [9]}");
		check("never (crystals.json)".equals(AiCrystal.refusal(9, "X", 2, 0, false, false, false, low, both)), "never goes over always_low");
		check("crystallization off (crystals.json)".equals(AiCrystal.refusal(1, "X", 1, 0, false, false, false, low, AiCrystal.parseConfig("{\"enabled\": false}"))), "enabled false: nothing broken");
		final AiCrystal.Config onlyD = AiCrystal.parseConfig("{\"grades\": [\"D\"]}");
		check((AiCrystal.refusal(1, "X", 1, 0, false, false, false, low, onlyD) == null) && "grade not broken".equals(AiCrystal.refusal(1, "X", 2, 0, false, false, false, low, onlyD)), "grades [D]: D broken, C not");
		check("grade not broken".equals(AiCrystal.refusal(1, "X", 1, 0, false, false, false, low, AiCrystal.parseConfig("{\"grades\": []}"))), "grades []: nothing broken");
	}

	// ---------------------------------------------------------------- C

	static void config() throws IOException
	{
		System.out.println("C the owner's config data\\aibots\\crystals.json");
		final AiCrystal.Config def = AiCrystal.parseConfig(AiCrystal.DEFAULT_CONFIG);
		check(def.enabled() && def.grades().equals(Set.of(1, 2, 3, 4, 5)) && def.never().isEmpty() && def.alwaysLow().isEmpty() && (def.error() == null), "the text written at the first start reads as the defaults, without an error");
		check(AiCrystal.DEFAULT_CONFIG.contains("\"comment\"") && AiCrystal.DEFAULT_CONFIG.contains("always_low") && AiCrystal.DEFAULT_CONFIG.contains("Перечитать"), "the text explains itself (comment, the keys, the button)");
		final AiCrystal.Config off = AiCrystal.parseConfig("{\"enabled\": false}");
		check(!off.enabled() && off.grades().equals(Set.of(1, 2, 3, 4, 5)) && (off.error() == null), "a key that is not there - its default");
		final AiCrystal.Config broken = AiCrystal.parseConfig("{ enabled: tru");
		check(broken.enabled() && broken.grades().equals(Set.of(1, 2, 3, 4, 5)) && (broken.error() != null), "not JSON: the defaults with the error (never half-applied)");
		check(AiCrystal.parseConfig("[1, 2]").error() != null, "not an object: the error");
		final AiCrystal.Config mixed = AiCrystal.parseConfig("{\"grades\": [\"d\", \"X\"], \"never\": [1, \"Saber\", \"\"], \"always_low\": [\"2\"]}");
		check(mixed.grades().equals(Set.of(1)) && mixed.never().equals(Set.of(1)) && mixed.neverNames().equals(Set.of("saber")) && mixed.alwaysLow().equals(Set.of(2)), "grades by letter (any case), ids as numbers or text, names in lower case");
		check((mixed.error() != null) && mixed.error().contains("grade X") && mixed.error().contains("empty"), "an unknown grade and an empty name are named in the error: " + mixed.error());
		final AiCrystal.Config yes = AiCrystal.parseConfig("{\"enabled\": \"yes\"}");
		check(!yes.enabled() && (yes.error() != null), "enabled is true / false only: \"yes\" - off with the error");
		check(AiCrystal.parseConfig("{\"format\": 2}").error() != null, "another format is named");
		// The file in the working folder of the run (a server's data\aibots).
		Files.deleteIfExists(AiCrystal.CONFIG_FILE);
		check(AiCrystal.reloadConfig() == null, "no file: written with the defaults and read");
		check(Files.exists(AiCrystal.CONFIG_FILE) && read(AiCrystal.CONFIG_FILE).equals(AiCrystal.DEFAULT_CONFIG), "the file is the default text");
		Files.writeString(AiCrystal.CONFIG_FILE, "{\"enabled\": false, \"grades\": [\"C\"]}", StandardCharsets.UTF_8);
		check((AiCrystal.reloadConfig() == null) && !AiCrystal.config().enabled() && AiCrystal.config().grades().equals(Set.of(2)), "an edited file: read again by the button (reloadConfig)");
		final Map<String, Object> page = AiCrystal.reloadFromPage();
		check(Boolean.TRUE.equals(page.get("ok")) && (page.get("error") == null) && (page.get("crystals") instanceof Map<?, ?> st) && Boolean.FALSE.equals(st.get("enabled")) && List.of("C").equals(st.get("grades")), "POST /api/ai/crystals/reload: ok, the state as read");
		Files.writeString(AiCrystal.CONFIG_FILE, "{ broken", StandardCharsets.UTF_8);
		check((AiCrystal.reloadConfig() != null) && AiCrystal.config().enabled(), "a broken file: the defaults with the error, not the old half");
		final Map<String, Object> st = AiCrystal.state();
		check((st.get("error") != null) && (st.get("tiers") instanceof Map<?, ?> t) && (t.get("LOW") instanceof Double l) && (l > 0), "the state shows the error and the tiers");
		Files.writeString(AiCrystal.CONFIG_FILE, AiCrystal.DEFAULT_CONFIG, StandardCharsets.UTF_8);
		AiCrystal.reloadConfig();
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
		// Review 23.12: a Low piece a trip through Giran left unbroken rests 6 hours - no candidate, no loop to Giran.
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
		r.put("AiData.loadKb reads kb\\gear_tier.json into AiCrystal", data.contains("AiCrystal.load(readKb(\"gear_tier.json\"));"));
		final String crys = block(trip, "case CRYSTALLIZE:\n\t\t\t{", "case CRAFT:");
		r.put("AiTrip CRYSTALLIZE: only the candidates of AiCrystal at the Supply Crafter", crys.contains("for (Item item : AiCrystal.candidates(me, _wish.items()))") && crys.contains("AiSocial.crystallize(me, item.getObjectId(), crafter);") && !crys.contains("canCrystallize") && !crys.contains("AiSocial.junk("));
		r.put("AiTrip CRYSTALLIZE: a crystallizer bot standing there first", crys.contains("AiCrystal.orderNear(_bot, me, AiCrystal.candidates(me, _wish.items()), _wish.items(), false);"));
		final String shop = block(trip, "final Set<Integer> forCrystals", "AiSocial.sellToNpc(me, item, target)");
		r.put("AiTrip SHOP: only the Low pieces stay for the crystals", shop.contains("_trip.giran() ? AiCrystal.candidateIds(me, _wish.items()) : Set.of()") && shop.contains("if (!forCrystals.contains(item.getObjectId()))"));
		final String start = block(trip, "if (AiClanLife.luxuryWork(_bot))", "_trip = plan;");
		r.put("AiTrip start: a crystallizer breaks its own, the rest send the trip through Giran", start.contains("final int lowLeft = AiCrystal.breakOwn(_bot, me, wish.items());") && start.contains("plan = plan.toGiran(\"разбить на кристаллы вещи Low: \" + lowLeft);"));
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
		r.put("AiSocial.sortBag: a Low piece is not held for the Market", sort.contains("&& !AiCrystal.low(player, item) && AiBazaarBot.holdForMarket("));
		r.put("AiSocial.tradeGear: a Low piece is not listed", block(social, "public static List<Item> tradeGear(", END).contains("&& !AiCrystal.low(player, it))"));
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
		r.put("AiCrystalDeal.onWord: a live player's words only", block(deal, "static boolean onWord(AiBot bot, Player player, String text)", END).contains("AiBotManager.getInstance().isBot(player) || !order(text)"));
		r.put("AiBotManager.onTradeRequest: the crystal order first", before(manager, "AiCrystal.onTradeRequest(bot, requester)", "bot.getShots().onTradeRequest(requester)"));
		r.put("AiBotManager.heard: a whisper of an order before the model", before(manager, "AiCrystal.onWord(_bots.get(target.getName().toLowerCase()), sender, text)", "ask(_bots.get(target.getName().toLowerCase()), sender.getName(), true, ChatType.WHISPER"));
		r.put("AiBotManager.heard: an order aloud to the named bot", manager.contains("if (!party && AiCrystal.onNear(sender, text, named))"));
		r.put("AiBotManager.wipe: what a crystallizer owes goes to the player", manager.contains("out.addAll(AiCrystal.wipe(bot.getName(), bp));"));
		r.put("AiBot.tick: the crystallizer's tick and the gear watch", bot.contains("AiCrystal.tick(this, p);") && bot.contains("gearWatch(p, System.currentTimeMillis());"));
		r.put("AiConsole: the button's path and the state part", console.contains("case CRYSTALS_RELOAD_PATH -> json(AiCrystal.reloadFromPage());") && console.contains("m.put(\"crystals\", section(\"crystals\", AiCrystal::state));") && console.contains("CRYSTALS_RELOAD_PATH = \"/api/ai/crystals/reload\""));
		r.put("settings.js / settings.html: the button posts the reload", src.get("settings.js").contains("post(CRYSTALS_RELOAD_PATH, {})") && src.get("settings.js").contains("renderCrystals(s.crystals);") && src.get("settings.html").contains("id=\"crystalsReloadBtn\""));
		r.put("setup\\23_world.ps1: crystal_orders.json in the ledger, crystals.json in the settings", src.get("23_world.ps1").contains("'cloud_bots.json', 'crystal_orders.json')") && src.get("23_world.ps1").contains("'traders.json', 'crystals.json')"));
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
		src.put("23_world.ps1", read(root.resolve("setup").resolve("23_world.ps1")));
		final Map<String, Boolean> base = wires(src);
		base.forEach((name, ok) -> check(ok, name));
		System.out.println("S the spoils: a broken copy of the text fails a check");
		final String[][] spoils =
		{
			{"AiData.java", "AiCrystal.load(readKb(\"gear_tier.json\"));", ""},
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
			{"23_world.ps1", "'cloud_bots.json', 'crystal_orders.json')", "'cloud_bots.json')"},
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
