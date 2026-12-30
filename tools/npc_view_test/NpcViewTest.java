/*
 * L2_Bot_Build - ADR-0108: harness for the NPC window overlay (src\datapack\scripts\handlers\bypass\npc\NpcViewMod.java and
 * src\datapack\html\mods\NpcView\*.htm) - Shift + click on a mob, Show Drop / Show Spoil.
 * 1) the stock NpcViewMod.java of the core tree is the one the overlay was made from (SHA-256 over LF text);
 * 2) the copy differs from the stock in the HTML only: the rate calculations, the commands, the respawn and the choice of drops are the same text;
 * 3) the layout rules of the Interlude client (CLAUDE.md, 4b) on the output of every static builder, on the four .htm files and on whole
 *    pages put together as the server does; the checker itself is tried on broken samples and on the stock pages;
 * 4) every placeholder the code fills in is in its .htm and the other way round.
 * Run by tools\npc_view_test\run.ps1 (arguments: the project root, the root of the core tree L2J_Mobius_CT_0_Interlude).
 * The last line: "NPC VIEW TEST ALL OK (N)" or "NPC VIEW TEST FAILED (n of N)"; exit code 1 on a failure.
 */
package handlers.bypass.npc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NpcViewTest
{
	// Stock NpcViewMod.java of the pinned core, SHA-256 of the text with LF line ends. Empty - the harness prints the value and fails.
	private static final String STOCK_SHA256 = "3766aff852059aab2fa6126397b0346f9c894000aee1ae6b539c3e5cd73fc125";

	private static final String RATES_FROM = "// real time server rate calculations";
	private static final String RATES_TO = "// Do not display zero chance drops.";

	private static final int WINDOW_WIDTH = 290;
	private static final int OBJECT_ID = 268499999;
	private static final String LONG_NAME = "Recipe: Sealed Dark Crystal Leather Armor Pattern (60%)";

	private static final Pattern TAG = Pattern.compile("<[^>]*>");
	private static final Pattern ATTRIBUTE = Pattern.compile("([a-zA-Z]+)\\s*=\\s*(\"[^\"]*\"|[^\\s\">]+)");
	private static final Pattern PLACEHOLDER = Pattern.compile("%[A-Za-z_]+%");
	private static final Pattern CODE_PLACEHOLDER = Pattern.compile("\\.replace\\(\"(%[A-Za-z_]+%)\"");

	// Native sizes of the button textures (L2UI_CH3.utx).
	private static final Map<String, int[]> NATIVE = new LinkedHashMap<>();
	static
	{
		NATIVE.put("l2ui_ch3.smallbutton1", new int[]
		{
			49,
			23
		});
		NATIVE.put("l2ui_ch3.smallbutton2", new int[]
		{
			66,
			21
		});
		NATIVE.put("l2ui_ch3.bigbutton", new int[]
		{
			96,
			23
		});
		NATIVE.put("l2ui_ch3.bigbutton3", new int[]
		{
			136,
			23
		});
	}

	private static final String[] INFO =
	{
		"%name%",
		"%hpGauge%",
		"%mpGauge%",
		"%respawn%",
		"%atktype%",
		"%atkrange%",
		"%patk%",
		"%pdef%",
		"%matk%",
		"%mdef%",
		"%atkspd%",
		"%castspd%",
		"%critrate%",
		"%evasion%",
		"%accuracy%",
		"%speed%",
		"%dropListButtons%"
	};
	private static final String[] DROPS =
	{
		"%name%",
		"%dropListButtons%",
		"%pages%",
		"%items%"
	};
	private static final String[] SKILLS =
	{
		"%skills%",
		"%npc_name%",
		"%npcId%"
	};
	private static final String[] AGGRO =
	{
		"%aggrolist%",
		"%npc_name%",
		"%npcId%",
		"%objid%"
	};

	private static int _checks = 0;
	private static final List<String> FAILS = new ArrayList<>();

	public static void main(String[] args) throws Exception
	{
		if (args.length < 2)
		{
			System.out.println("NPC VIEW TEST FAILED: usage NpcViewTest <project root> <core root>");
			System.exit(2);
		}

		final Path data = Paths.get(args[0]).resolve(Paths.get("src", "datapack"));
		final Path stockData = Paths.get(args[1]).resolve(Paths.get("dist", "game", "data"));
		final Path file = Paths.get("scripts", "handlers", "bypass", "npc", "NpcViewMod.java");
		final Path pages = Paths.get("html", "mods", "NpcView");
		final String code = lf(data.resolve(file));
		final String stock = lf(stockData.resolve(file));

		stockGuard(stock);
		sameLogic(code, stock);
		overlayText(code);
		checkerItself(stockData.resolve(pages));
		builders();
		placeholders(code, data.resolve(pages));
		wholePages(data.resolve(pages));

		if (FAILS.isEmpty() && (_checks > 0))
		{
			System.out.println("NPC VIEW TEST ALL OK (" + _checks + ")");
			System.exit(0);
		}

		for (String f : FAILS)
		{
			System.out.println("  - " + f);
		}
		System.out.println("NPC VIEW TEST FAILED (" + FAILS.size() + " of " + _checks + ")");
		System.exit(1);
	}

	// ---- the stock file and the copy ----

	private static void stockGuard(String stock) throws Exception
	{
		final StringBuilder hex = new StringBuilder();
		for (byte b : MessageDigest.getInstance("SHA-256").digest(stock.getBytes(StandardCharsets.UTF_8)))
		{
			hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
		}

		if (STOCK_SHA256.isEmpty())
		{
			System.out.println("STOCK_SHA256 is empty, the stock NpcViewMod.java has: " + hex);
			check("STOCK_SHA256 is filled in (computed: " + hex + ")", false);
			return;
		}
		check("the stock NpcViewMod.java is unchanged (computed sha256 " + hex + ") - merge the overlay by hand", hex.toString().equals(STOCK_SHA256));
	}

	private static void sameLogic(String code, String stock)
	{
		same("the rate calculations", code, stock, RATES_FROM, RATES_TO);
		same("the commands", code, stock, "public boolean onCommand(", "public static void sendNpcView(");
		same("the respawn and the stats", code, stock, "final Spawn npcSpawn = npc.getSpawn();", "html.replace(\"%dropListButtons%\"");
		same("the choice of drops", code, stock, "List<DropHolder> dropList = null;", "final StringBuilder pagesSb", "final String pageButtons");
		same("the page of the list", code, stock, "int page = pageValue;", "final DecimalFormat amountFormat", "final double dropAmountAdenaEffectBonus");
		same("the player's bonuses", code, stock, "final double dropAmountAdenaEffectBonus", "final StringBuilder totalSb", "final List<String> rows = new ArrayList<>();\n\t\tfor (");
		same("the amounts", code, stock, "final long min = (long) (dropItem.getMin() * rateAmount);", "if (min == max)", "rows.add(itemRow(");
		check("the chance is capped as in the stock", code.contains("Math.min(dropItem.getChance() * rateChance, 100)") && stock.contains("Math.min(dropItem.getChance() * rateChance, 100)"));
		check("zero chances are skipped as in the stock", squeeze(code).contains("if(rateChance==0d){continue;}") && squeeze(stock).contains("if(rateChance==0d){continue;}"));

		// The comparison itself: a changed rate is seen.
		final String spoiled = code.replace("rateChance *= spoilRateEffectBonus;", "rateChance *= 2;");
		check("sabotage: a changed rate calculation is noticed", !spoiled.equals(code) && !squeeze(cut(spoiled, RATES_FROM, RATES_TO)).equals(squeeze(cut(stock, RATES_FROM, RATES_TO))));
	}

	/** The block between two marks is the same text in the copy and in the stock, spaces and line ends aside. */
	private static void same(String what, String code, String stock, String from, String to)
	{
		same(what, code, stock, from, to, to);
	}

	private static void same(String what, String code, String stock, String from, String stockTo, String codeTo)
	{
		final String own = cut(code, from, codeTo);
		final String original = cut(stock, from, stockTo);
		check(what + ": the block is found in the copy", !own.isEmpty());
		check(what + ": the block is found in the stock", !original.isEmpty());
		check(what + ": the same as in the stock", !own.isEmpty() && squeeze(own).equals(squeeze(original)));
	}

	private static String cut(String text, String from, String to)
	{
		final int start = text.indexOf(from);
		final int end = start < 0 ? -1 : text.indexOf(to, start + from.length());
		return end < 0 ? "" : text.substring(start, end);
	}

	private static String squeeze(String text)
	{
		return text.replaceAll("\\s+", "");
	}

	private static void overlayText(String code)
	{
		check("the package is handlers.bypass.npc", code.contains("\npackage handlers.bypass.npc;\n"));
		check("public class NpcViewMod implements IBypassHandler", code.contains("\npublic class NpcViewMod implements IBypassHandler\n"));
		check("public static void sendNpcView(Player player, Npc npc) - called by NpcShiftClick", code.contains("\tpublic static void sendNpcView(Player player, Npc npc)\n"));
		check("the copy does not name the bots' module", !code.toLowerCase(Locale.ROOT).contains("aibots"));
		check("the copy says what it is (ADR-0108)", code.contains("ADR-0108"));
		for (String bad : Arrays.asList("bgcolor", "background=", "sek.", "hs9", "fixwidth", "getHpGauge", "getMpGauge"))
		{
			check("the copy has no " + bad, !code.contains(bad));
		}

		// The GM's window (html\admin\npcinfo.htm) has Drop and Spoil on every NPC: the stock threw on Spoil of one that has nothing to spoil.
		final String list = cut(code, "private void sendNpcDropList(Player player, Npc npc, DropType dropType, int pageValue)", "List<DropHolder> dropList = null;");
		check("an NPC with nothing of the kind asked for gets the empty list before the stock choice of drops", squeeze(list).contains(squeeze("if (dropType == DropType.SPOIL ? npc.getTemplate().getSpoilList() == null : (npc.getTemplate().getDropList() == null) && (npc.getTemplate().getDropGroups() == null)) { sendEmptyDropList(player, npc); return; }")));
		final String none = cut(code, "private static void sendEmptyDropList(Player player, Npc npc)", "// The HTML builders");
		check("the empty list is the page of the list with no rows and no page buttons", none.contains("data/html/mods/NpcView/DropList.htm") && none.contains("html.replace(\"%pages%\", \"\")") && none.contains("listBody(new ArrayList<>(), listRoom(0), \"drops\")") && none.contains("getDropListButtons(npc)"));
	}

	// ---- the checker on broken samples ----

	private static void checkerItself(Path stockPages) throws Exception
	{
		final String cell = "<table width=100><tr><td width=100>x</td></tr></table>";
		check("a clean table passes: " + problems(cell), problems(cell).isEmpty());
		broken("three levels of tables", "<table><tr><td><table><tr><td><table><tr><td>x</td></tr></table></td></tr></table></td></tr></table>");
		broken("an empty cell", "<table><tr><td></td></tr></table>");
		broken("a cell with an empty font", "<table><tr><td><font color=\"LEVEL\"></font></td></tr></table>");
		broken("a table without rows", "<table width=100></table>");
		broken("a row without cells", "<table><tr></tr></table>");
		broken("bgcolor", "<table bgcolor=000000><tr><td>x</td></tr></table>");
		broken("a button without a value", "<button value=\"\" action=\"bypass x\" width=49 height=23 back=\"L2UI_ch3.smallbutton1_over\" fore=\"L2UI_ch3.smallbutton1\">");
		broken("a stretched button", "<button value=\"Refresh\" action=\"bypass x\" width=65 height=21 back=\"L2UI_ch3.smallbutton2_over\" fore=\"L2UI_ch3.smallbutton2\">");
		broken("a foreign button texture", "<button value=\"1\" action=\"bypass x\" width=20 height=15 back=\"sek.cbui94\" fore=\"sek.cbui92\">");
		broken("a cell narrower than its button", "<table width=100><tr><td width=40>" + NpcViewMod.button("1", "x") + "</td></tr></table>");
		broken("cells wider than the table", "<table width=100><tr><td width=60>x</td><td width=60>x</td></tr></table>");
		broken("a table wider than the window", "<table width=300><tr><td width=300>x</td></tr></table>");
		broken("an unclosed table", "<table><tr><td>x</td></tr>");
		broken("the hs9 font", "<font name=\"hs9\">x</font>");
		broken("an unknown texture", "<img src=\"sek.cbui94\" width=32 height=32>");
		for (String name : Arrays.asList("Info.htm", "Skills.htm", "AggroList.htm"))
		{
			check("the stock " + name + " breaks the rules (the checker sees it)", !problems(served(stockPages.resolve(name))).isEmpty());
		}
	}

	private static void broken(String what, String html)
	{
		check("sabotage: " + what + " is noticed", !problems(html).isEmpty());
	}

	// ---- the builders ----

	private static void builders()
	{
		equal("gauge", NpcViewMod.gauge(1234, 5678), "1234 / 5678");
		equal("gauge of a dead NPC", NpcViewMod.gauge(0, 5678), "0 / 5678");
		equal("amount, one number", NpcViewMod.amount(1, 1), "1");
		equal("amount, a range", NpcViewMod.amount(1500, 1234567), "1,500 - 1,234,567");
		equal("amount, zero", NpcViewMod.amount(0, 0), "0");
		equal("chance, a whole number", NpcViewMod.chance(70), "70.00%");
		equal("chance, small", NpcViewMod.chance(0.0125), "0.0125%");
		equal("chance, cut to 4 digits", NpcViewMod.chance(12.345678), "12.3457%");
		equal("text, null", NpcViewMod.text(null), "&nbsp;");
		equal("text, empty", NpcViewMod.text(""), "&nbsp;");
		equal("text, blank", NpcViewMod.text("  "), "&nbsp;");
		equal("text, a tag", NpcViewMod.text("<b>"), "&lt;b&gt;");
		check("icon, null", NpcViewMod.icon(null).contains("\"icon.NOIMAGE\""));
		check("icon, empty", NpcViewMod.icon("").contains("\"icon.NOIMAGE\""));
		check("icon, a name", NpcViewMod.icon("icon.skill0001").contains("\"icon.skill0001\""));
		clean("line", NpcViewMod.line());

		for (String label : Arrays.asList("1", "100", "Show", "Show Spoil", "Show Spoils", "Fifteen letters", "Sixteen letters!"))
		{
			clean("button '" + label + "'", NpcViewMod.button(label, "view 1"));
		}

		// The buttons of the lists.
		equal("list buttons, nothing", NpcViewMod.listButtons(OBJECT_ID, false, false), "");
		final String both = NpcViewMod.listButtons(OBJECT_ID, true, true);
		final String drop = NpcViewMod.listButtons(OBJECT_ID, true, false);
		final String spoil = NpcViewMod.listButtons(OBJECT_ID, false, true);
		clean("list buttons, both", both);
		clean("list buttons, drop", drop);
		clean("list buttons, spoil", spoil);
		final String dropAction = "action=\"bypass NpcViewMod dropList DROP " + OBJECT_ID + "\"";
		final String spoilAction = "action=\"bypass NpcViewMod dropList SPOIL " + OBJECT_ID + "\"";
		check("both: Show Drop and Show Spoil with the stock commands", both.contains("value=\"Show Drop\" " + dropAction) && both.contains("value=\"Show Spoil\" " + spoilAction));
		check("drop only", drop.contains(dropAction) && !drop.contains("SPOIL"));
		check("spoil only", spoil.contains(spoilAction) && !spoil.contains("DROP "));

		// The page buttons.
		equal("pages, none", NpcViewMod.pageButtons("DROP", OBJECT_ID, 0), "");
		equal("pages, one", NpcViewMod.pageButtons("DROP", OBJECT_ID, 1), "");
		for (int pages = 2; pages <= 21; pages++)
		{
			final String html = NpcViewMod.pageButtons("SPOIL", OBJECT_ID, pages);
			clean("pages, " + pages, html);
			boolean all = count(html, "<button ") == pages;
			for (int i = 0; i < pages; i++)
			{
				all &= html.contains("value=\"" + (i + 1) + "\" action=\"bypass NpcViewMod dropList SPOIL " + OBJECT_ID + " " + i + "\"");
			}
			check("pages, " + pages + ": a button for each page with the stock command", all);
		}

		// The rows.
		final String item = item();
		clean("item row", item);
		check("item row: icon, name, amount, chance", item.contains("icon.etc_recipe_blue_i00") && item.contains(LONG_NAME) && item.contains("1,000 - 2,000") && item.contains("12.3457%"));
		check("item row: one level of tables", count(item, "<table") == 1);
		clean("item row without a name and an icon", NpcViewMod.itemRow(null, null, "1", "0.00%"));
		clean("skill row", NpcViewMod.skillRow("icon.skill4045", "Resist Full Magic Attack", 4045, 1));
		clean("skill row without a name and an icon", NpcViewMod.skillRow(null, "", 4045, 1));
		clean("aggro row", NpcViewMod.aggroRow("Sixteenletters16", Long.MAX_VALUE, Long.MAX_VALUE));
		clean("aggro row without a name", NpcViewMod.aggroRow(null, 0, 0));

		// The lists.
		final int room = NpcViewMod.listRoom(0);
		final String empty = NpcViewMod.listBody(new ArrayList<>(), room, "drops");
		clean("an empty list", empty);
		check("an empty list says so", empty.contains("No drops to show."));
		final String ten = NpcViewMod.listBody(rows(item, 10), room, "drops");
		clean("ten items", ten);
		check("ten items fit into a page without a cut", (count(ten, "<table") == 10) && !ten.contains("Too many"));
		final String hundred = NpcViewMod.listBody(rows(item, 100), room, "drops");
		clean("a hundred items", hundred);
		check("a hundred items are cut by a whole row and the page says so", hundred.contains("Too many drops! Could not display them all!") && (count(hundred, "<table") < 100) && (count(hundred, "<table") == count(hundred, "</table>")));
		check("the cut keeps within the room", hundred.indexOf("<br><center>Too many") < room);
		check("the room counts the page buttons", NpcViewMod.listRoom(500) == (room - 500));
	}

	// ---- the pages ----

	private static void placeholders(String code, Path pages) throws Exception
	{
		final Set<String> known = new TreeSet<>();
		page(code, pages, "Info.htm", INFO, known);
		page(code, pages, "DropList.htm", DROPS, known);
		page(code, pages, "Skills.htm", SKILLS, known);
		page(code, pages, "AggroList.htm", AGGRO, known);

		final Set<String> filled = new TreeSet<>();
		final Matcher m = CODE_PLACEHOLDER.matcher(code);
		while (m.find())
		{
			filled.add(m.group(1));
		}
		equal("the placeholders of the code and of the harness", filled.toString(), known.toString());
	}

	private static void page(String code, Path pages, String name, String[] marks, Set<String> known) throws Exception
	{
		final String html = served(pages.resolve(name));
		clean(name + " as it is", html);
		check(name + ": ASCII only", StandardCharsets.US_ASCII.newEncoder().canEncode(html));
		check(name + ": opened by the code", code.contains("\"data/html/mods/NpcView/" + name + "\""));
		check(name + ": <html> and <body> are closed", html.startsWith("<html>") && html.trim().endsWith("</body></html>"));

		final Set<String> inside = new TreeSet<>();
		final Matcher m = PLACEHOLDER.matcher(html);
		while (m.find())
		{
			inside.add(m.group());
		}
		for (String mark : marks)
		{
			check(name + ": has " + mark, inside.contains(mark));
			check(name + ": the code fills in " + mark, code.contains(".replace(\"" + mark + "\""));
			known.add(mark);
		}
		check(name + ": no placeholder nobody fills in " + inside, new HashSet<>(Arrays.asList(marks)).containsAll(inside));
	}

	/** Whole pages, put together as the server does, at their longest. */
	private static void wholePages(Path pages) throws Exception
	{
		final String npc = "Sacrificed Soldier of the Ancient Kingdom";
		final String buttons = NpcViewMod.listButtons(OBJECT_ID, true, true);

		final Map<String, String> info = new LinkedHashMap<>();
		for (String mark : INFO)
		{
			info.put(mark, "12345");
		}
		info.put("%name%", npc);
		info.put("%hpGauge%", NpcViewMod.gauge(1234567, 1234567));
		info.put("%mpGauge%", NpcViewMod.gauge(12345, 12345));
		info.put("%respawn%", "129600-216000 Seconds");
		info.put("%atktype%", "Dualfist");
		info.put("%dropListButtons%", buttons);
		final String infoPage = whole("the NPC window", pages.resolve("Info.htm"), info);
		check("the NPC window: HP and MP as numbers", infoPage.contains("1234567 / 1234567") && infoPage.contains("12345 / 12345"));
		info.put("%dropListButtons%", "");
		whole("the NPC window without lists", pages.resolve("Info.htm"), info);

		for (int count : new int[]
		{
			1,
			3,
			12,
			25
		})
		{
			final String pageButtons = NpcViewMod.pageButtons("SPOIL", OBJECT_ID, count);
			final Map<String, String> list = new LinkedHashMap<>();
			list.put("%name%", npc);
			list.put("%dropListButtons%", buttons);
			list.put("%pages%", pageButtons);
			list.put("%items%", NpcViewMod.listBody(rows(item(), 10), NpcViewMod.listRoom(pageButtons.length()), "drops"));
			final String html = whole("the drop list, " + count + " pages", pages.resolve("DropList.htm"), list);
			if (count <= 12)
			{
				check("the drop list, " + count + " pages: all ten items are shown", count(html, "icon.etc_recipe_blue_i00") == 10);
			}
		}

		final Map<String, String> none = new LinkedHashMap<>();
		none.put("%name%", npc);
		none.put("%dropListButtons%", buttons);
		none.put("%pages%", "");
		none.put("%items%", NpcViewMod.listBody(new ArrayList<>(), NpcViewMod.listRoom(0), "drops"));
		whole("the drop list with nothing in it", pages.resolve("DropList.htm"), none);

		// The GM presses Drop or Spoil on an NPC that has neither: no buttons of the lists, no pages, no rows.
		final Map<String, String> bare = new LinkedHashMap<>();
		bare.put("%name%", npc);
		bare.put("%dropListButtons%", NpcViewMod.listButtons(OBJECT_ID, false, false));
		bare.put("%pages%", "");
		bare.put("%items%", NpcViewMod.listBody(new ArrayList<>(), NpcViewMod.listRoom(0), "drops"));
		whole("the drop list of an NPC with no drop and no spoil", pages.resolve("DropList.htm"), bare);

		for (int count : new int[]
		{
			0,
			5,
			80
		})
		{
			final Map<String, String> skills = new LinkedHashMap<>();
			skills.put("%skills%", NpcViewMod.listBody(rows(NpcViewMod.skillRow("icon.skill4045", "Resist Full Magic Attack", 4045, 1), count), NpcViewMod.listRoom(0), "skills"));
			skills.put("%npc_name%", npc);
			skills.put("%npcId%", "29022");
			whole("the skill list, " + count, pages.resolve("Skills.htm"), skills);

			final Map<String, String> aggro = new LinkedHashMap<>();
			aggro.put("%aggrolist%", NpcViewMod.listBody(rows(NpcViewMod.aggroRow("Sixteenletters16", 123456789L, 123456789L), count), NpcViewMod.listRoom(0), "attackers"));
			aggro.put("%npc_name%", npc);
			aggro.put("%npcId%", "29022");
			aggro.put("%objid%", String.valueOf(OBJECT_ID));
			whole("the aggro list, " + count, pages.resolve("AggroList.htm"), aggro);
		}
	}

	private static String whole(String what, Path file, Map<String, String> values) throws Exception
	{
		String html = served(file);
		for (Map.Entry<String, String> e : values.entrySet())
		{
			html = html.replace(e.getKey(), e.getValue());
		}
		clean(what, html);
		check(what + ": nothing is left to fill in", !PLACEHOLDER.matcher(html).find());
		check(what + ": " + html.length() + " characters, the limit is " + NpcViewMod.PAGE_LIMIT, html.length() < NpcViewMod.PAGE_LIMIT);
		return html;
	}

	private static String item()
	{
		return NpcViewMod.itemRow("icon.etc_recipe_blue_i00", LONG_NAME, NpcViewMod.amount(1000, 2000), NpcViewMod.chance(12.345678));
	}

	private static List<String> rows(String row, int count)
	{
		final List<String> rows = new ArrayList<>();
		for (int i = 0; i < count; i++)
		{
			rows.add(row);
		}
		return rows;
	}

	// ---- the layout rules ----

	private static class Table
	{
		final int width;
		int rows = 0;
		int cells = 0;
		int cellsWidth = 0;
		int cellWidth = -1;
		boolean inRow = false;
		boolean inCell = false;
		boolean filled = false;

		Table(int width)
		{
			this.width = width;
		}
	}

	/** What breaks the rules of the Interlude client in that HTML. */
	private static List<String> problems(String html)
	{
		final List<String> bad = new ArrayList<>();
		final Deque<Table> open = new ArrayDeque<>();
		final Matcher m = TAG.matcher(html);
		int last = 0;
		while (m.find())
		{
			words(html.substring(last, m.start()), open, bad);
			last = m.end();
			tag(m.group(), open, bad);
		}
		words(html.substring(last), open, bad);
		if (!open.isEmpty())
		{
			bad.add("a table is not closed");
		}
		for (String pair : Arrays.asList("center", "font", "title", "head", "body", "html"))
		{
			if (count(html, "<" + pair + ">") + count(html, "<" + pair + " ") != count(html, "</" + pair + ">"))
			{
				bad.add("<" + pair + "> is not closed");
			}
		}
		return bad;
	}

	private static void words(String text, Deque<Table> open, List<String> bad)
	{
		if (text.isBlank())
		{
			return;
		}
		if ((text.indexOf('<') >= 0) || (text.indexOf('>') >= 0))
		{
			bad.add("a broken tag near '" + text.trim() + "'");
		}
		if (!open.isEmpty())
		{
			if (!open.peek().inCell)
			{
				bad.add("a text outside the cells: '" + text.trim() + "'");
			}
			open.peek().filled = true;
		}
	}

	private static void tag(String tag, Deque<Table> open, List<String> bad)
	{
		final String lower = tag.toLowerCase(Locale.ROOT);
		final Map<String, String> attributes = new LinkedHashMap<>();
		final Matcher m = ATTRIBUTE.matcher(tag);
		while (m.find())
		{
			attributes.put(m.group(1).toLowerCase(Locale.ROOT), m.group(2).replace("\"", ""));
		}
		for (String banned : Arrays.asList("bgcolor", "background", "fixwidth"))
		{
			if (attributes.containsKey(banned))
			{
				bad.add(banned + " in " + tag);
			}
		}

		final Table table = open.peek();
		if (lower.startsWith("<table"))
		{
			if (table != null)
			{
				if (!table.inCell)
				{
					bad.add("a table outside the cells of the outer one");
				}
				table.filled = true;
			}
			final int width = number(attributes.get("width"));
			if (width > WINDOW_WIDTH)
			{
				bad.add("a table of " + width + " in a window of " + WINDOW_WIDTH);
			}
			open.push(new Table(width));
			if (open.size() > 2)
			{
				bad.add("tables " + open.size() + " levels deep");
			}
		}
		else if (lower.equals("</table>"))
		{
			if (table == null)
			{
				bad.add("</table> without a table");
				return;
			}
			if (table.inRow || table.inCell)
			{
				bad.add("a table closed inside a row");
			}
			if (table.rows == 0)
			{
				bad.add("a table without rows");
			}
			open.pop();
		}
		else if (lower.startsWith("<tr"))
		{
			if ((table == null) || table.inRow)
			{
				bad.add("a row outside a table or inside a row");
				return;
			}
			table.inRow = true;
			table.rows++;
			table.cells = 0;
			table.cellsWidth = 0;
		}
		else if (lower.equals("</tr>"))
		{
			if ((table == null) || !table.inRow || table.inCell)
			{
				bad.add("</tr> out of place");
				return;
			}
			if (table.cells == 0)
			{
				bad.add("a row without cells");
			}
			if ((table.width > 0) && (table.cellsWidth > table.width))
			{
				bad.add("cells of " + table.cellsWidth + " in a table of " + table.width);
			}
			table.inRow = false;
		}
		else if (lower.startsWith("<td"))
		{
			if ((table == null) || !table.inRow || table.inCell)
			{
				bad.add("a cell out of place");
				return;
			}
			table.inCell = true;
			table.filled = false;
			table.cells++;
			table.cellWidth = number(attributes.get("width"));
			table.cellsWidth += Math.max(0, table.cellWidth);
		}
		else if (lower.equals("</td>"))
		{
			if ((table == null) || !table.inCell)
			{
				bad.add("</td> out of place");
				return;
			}
			if (!table.filled)
			{
				bad.add("an empty cell");
			}
			table.inCell = false;
		}
		else if (lower.startsWith("<button"))
		{
			buttonTag(tag, attributes, bad);
			inside(tag, attributes, table, bad);
		}
		else if (lower.startsWith("<img"))
		{
			final String src = attributes.getOrDefault("src", "");
			if (!src.equals("L2UI.SquareGray") && !src.startsWith("icon."))
			{
				bad.add("an unknown texture in " + tag);
			}
			if ((number(attributes.get("width")) <= 0) || (number(attributes.get("height")) <= 0) || (number(attributes.get("width")) > WINDOW_WIDTH))
			{
				bad.add("no size or too wide: " + tag);
			}
			inside(tag, attributes, table, bad);
		}
		else if (lower.startsWith("<font") && attributes.containsKey("name"))
		{
			bad.add("a named font in " + tag);
		}
	}

	/** A button or a picture: fills its cell and is not wider than it. */
	private static void inside(String tag, Map<String, String> attributes, Table table, List<String> bad)
	{
		if (table == null)
		{
			return;
		}
		if (!table.inCell)
		{
			bad.add("outside the cells: " + tag);
			return;
		}
		table.filled = true;
		if ((table.cellWidth >= 0) && (number(attributes.get("width")) > table.cellWidth))
		{
			bad.add("a cell of " + table.cellWidth + " around " + tag);
		}
	}

	private static void buttonTag(String tag, Map<String, String> attributes, List<String> bad)
	{
		final String label = attributes.getOrDefault("value", "").trim();
		if (label.isEmpty())
		{
			bad.add("a button without a value: " + tag);
		}
		if (!attributes.getOrDefault("action", "").startsWith("bypass "))
		{
			bad.add("a button without a bypass: " + tag);
		}
		final String fore = attributes.getOrDefault("fore", "").toLowerCase(Locale.ROOT);
		final int[] size = NATIVE.get(fore);
		if (size == null)
		{
			bad.add("a button texture of an unknown size: " + tag);
			return;
		}
		if ((number(attributes.get("width")) != size[0]) || (number(attributes.get("height")) != size[1]))
		{
			bad.add("a button not in the native size: " + tag);
		}
		if (!attributes.getOrDefault("back", "").toLowerCase(Locale.ROOT).equals(fore + "_over"))
		{
			bad.add("back and fore of different textures: " + tag);
		}
		final int letters = label.length();
		if (size[0] != (letters <= 3 ? 49 : letters <= 10 ? 66 : letters <= 15 ? 96 : 136))
		{
			bad.add("a texture not for that label: " + tag);
		}
	}

	private static int number(String value)
	{
		return (value != null) && value.matches("\\d{1,6}") ? Integer.parseInt(value) : -1;
	}

	// ---- helpers ----

	private static int count(String text, String what)
	{
		int n = 0;
		for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
		{
			n++;
		}
		return n;
	}

	/** An .htm as HtmCache gives it: without comments, tabs and line ends. */
	private static String served(Path file) throws Exception
	{
		return lf(file).replaceAll("(?s)<!--.*?-->", "").replaceAll("[\\t\\n]", "");
	}

	private static String lf(Path file) throws Exception
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n").replace("\r", "\n");
	}

	private static void clean(String what, String html)
	{
		final List<String> bad = problems(html);
		check(what + ": " + bad, bad.isEmpty());
	}

	private static void equal(String what, String got, String expected)
	{
		check(what + ": expected '" + expected + "', got '" + got + "'", expected.equals(got));
	}

	private static void check(String name, boolean ok)
	{
		_checks++;
		if (!ok)
		{
			FAILS.add(name);
		}
	}
}
