package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.l2jmobius.gameserver.config.NpcConfig;

/**
 * ADR-0037 (the settings page "AI and companions"): harness of AiConsole and of the page files.
 * <ul>
 * <li>"GET - only the state": every other path without POST is refused and changes nothing (state, life.ini, the key folder, the modes);</li>
 * <li>the key: after a real save (DPAPI, the key folder of -Daibots.vault) the state has neither the key nor its last 4 signs;</li>
 * <li>the white list of life.ini keys: each is a key of AiLife.DEFAULT_CONFIG, every other template key is MapPort, ChatUrl, LifeUrl or
 * Cloud*; a key outside the list and a bad value are refused; 0 is a legal value;</li>
 * <li>the state is valid JSON with every part; an unknown path is null; modes and the journal of powers;</li>
 * <li>by the text: AiConsole.java imports no org.l2jmobius.*; ai.js has no markup from strings and no outside address; ai.html, ai.css name
 * only local files; index.html links ai.html and keeps its tabs.</li>
 * <li>14.12 (owner, the page "server settings"): every key of the white list has one tab of server / bots / ai (the layout of the
 * decision memo), the state gives it; GmShop is a BOOL of the tab server (its template checks wait for the key in AiLife);
 * ChatTranslitToLatin is in the list; settings.html / settings.js by the text: four Russian tabs in order (the same strip on ai.html),
 * local files only, a bool is a switch saved at once, the write only by POST with the headers of ai.js.</li>
 * <li>T2 (owner 14.12, the tab "Traders"): five tabs in order, Traders the second (settings.html and ai.html); the block "traders" of the
 * state (AiTraders.state); POST /api/ai/traders only by POST; every action done and refused (below the reference price, 0, garbage, an
 * unknown id, added twice); traders.json only in the run folder; the key of the cloud not in any answer; AiConsoleTraders by its text.</li>
 * <li>ADR-0108 (owner quiz 24.12): POST /api/ai/signs/next (the button "next period"), refused while SignsAlwaysOpen is on without a call
 * of the body; "keeper" of the part "signs"; the pure rules of the keeper (AiSigns.keeperActs / keeperLogs / coreChangeDue).
 * Round 3: PartyPairs, ShowMobLevel, ShowMobAggro, MobDropInfo - written, read, put over the core's values by AiMobInfo.</li>
 * </ul>
 * Run from an empty folder (it writes data\aibots and log\aibots there; data\aibots\kb - a copy of kb\*.json put by run.ps1): args =
 * src\aibots folder.
 */
public class ConsoleTest
{
	static int ok;
	static int bad;

	static final String CANARY = "sk-canary-1234567890abcd";
	static final Set<String> EXCLUDED = Set.of("mapport", "chaturl", "lifeurl");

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

	public static void main(String[] args) throws Exception
	{
		final Path src = Path.of(args.length > 0 ? args[0] : "src/aibots");
		AiConsoleSigns.SOURCE = SIGNS; // ADR-0086: the Seven Signs of the core read the database - the harness has its own week.
		AiPowers.journalFile = Path.of("log", "aibots", "powers.log");
		Files.createDirectories(Path.of("data", "aibots"));
		// T2: the KB copy of the run folder (AiTraders.add asks the item base), then traders.json made in the run folder.
		AiData.loadKb();
		AiKb.load();
		check(AiKb.isReady(), "T2: the KB copy of the run folder is loaded");
		check(!Files.exists(TRADERS_FILE), "T2: the run folder has no traders.json before the load");
		AiTraders.load(25);
		check(Files.isRegularFile(TRADERS_FILE), "T2: traders.json made in the run folder (" + TRADERS_FILE.toAbsolutePath() + ")");

		sources(src);
		whitelist();
		unknownPaths();
		state();
		onlyPost();
		key();
		settings();
		modes();
		releaseAndBodies();
		traders();
		signs(src);

		if (bad == 0)
		{
			System.out.println("ALL OK, " + ok);
			System.exit(0);
		}
		System.out.println("FAILED " + bad + " of " + (ok + bad));
		System.exit(1);
	}

	static Object parse(String json)
	{
		try
		{
			return AiData.parseJson(json);
		}
		catch (RuntimeException e)
		{
			return null;
		}
	}

	static boolean refused(String answer, String error)
	{
		final Object o = parse(answer);
		return (o instanceof Map<?, ?> m) && Boolean.FALSE.equals(m.get("ok")) && ((error == null) || error.equals(m.get("error")));
	}

	static boolean accepted(String answer)
	{
		final Object o = parse(answer);
		return (o instanceof Map<?, ?> m) && Boolean.TRUE.equals(m.get("ok"));
	}

	static Map<String, Object> obj(Object... kv)
	{
		final Map<String, Object> m = new HashMap<>();
		for (int i = 0; i < kv.length; i += 2)
		{
			m.put((String) kv[i], kv[i + 1]);
		}
		return m;
	}

	static String post(String path, Object body)
	{
		return AiConsole.handle(path, true, Map.of(), body);
	}

	static String stateText()
	{
		return AiConsole.handle(AiConsole.STATE, false, Map.of(), null);
	}

	// ---------------------------------------------------------------- the texts of the sources

	static void sources(Path src) throws Exception
	{
		final String console = Files.readString(src.resolve("AiConsole.java"), StandardCharsets.UTF_8);
		check(!Pattern.compile("(?m)^\\s*import\\s+(static\\s+)?org\\.l2jmobius").matcher(console).find(), "AiConsole.java: no import of org.l2jmobius.*");
		check(!console.contains("TODO"), "AiConsole.java: no TODO");

		final Path web = src.resolve("web");
		final String js = Files.readString(web.resolve("ai.js"), StandardCharsets.UTF_8);
		for (String sink : List.of("innerHTML", "outerHTML", "insertAdjacentHTML", "document.write", "eval(", "new Function"))
		{
			check(!js.contains(sink), "ai.js: no " + sink);
		}
		check(!outside(js), "ai.js: no http:// / https:// address but 127.0.0.1");
		check(js.contains("'X-AiMap': '1'") && js.contains("'Content-Type': 'application/json'"), "ai.js: POST with X-AiMap and Content-Type");
		check(Pattern.compile("method:\\s*'POST'").matcher(js).results().count() == 1, "ai.js: one POST helper");
		check(js.contains("'/api/ai/state'"), "ai.js: reads /api/ai/state");
		for (String path : AiConsole.PATHS)
		{
			if (!path.equals(AiConsole.TRADERS_PATH) && !path.equals(AiConsole.SIGNS_OPEN_PATH) && !path.equals(AiConsole.SIGNS_NEXT_PATH) && !path.equals(AiConsole.CRYSTALS_RELOAD_PATH) && !path.equals(AiConsole.CRYSTALS_LIST_PATH) && !path.equals(AiConsole.CRYSTALS_SAVE_PATH)) // ADR-0101: the reload button is settings.js's; ADR-0103: the list and the save are crystals.js's
			{
				check(js.contains("'" + path + "'"), "ai.js: knows " + path);
			}
		}
		check(!js.contains("'" + AiConsole.SIGNS_OPEN_PATH + "'") && !js.contains("'" + AiConsole.SIGNS_NEXT_PATH + "'"), "ai.js: the Seven Signs buttons are not its own (the tab server of settings.js)");
		check(!js.contains("'" + AiConsole.TRADERS_PATH + "'"), "ai.js: the goods path is not its own (the tab Traders is settings.js)");
		traderSources(src, console);

		final String html = Files.readString(web.resolve("ai.html"), StandardCharsets.UTF_8);
		check(!outside(html), "ai.html: no outside address");
		final Set<String> files = localFiles("ai.html", html, web);
		check(files.containsAll(List.of("ai.css", "ai.js", "index.html")), "ai.html: ai.css, ai.js and the way back to index.html");
		check(labelsBound(html), "ai.html: every label for= names an element");
		settingsPage(web, html, js);

		final String css = Files.readString(web.resolve("ai.css"), StandardCharsets.UTF_8);
		check(!outside(css) && !css.contains("@import") && !Pattern.compile("url\\(\\s*['\"]?(?!data:)").matcher(css).find(), "ai.css: no outside file, no @import, no url()");
		check(css.contains(":focus-visible"), "ai.css: the focus is visible");

		final String index = Files.readString(web.resolve("index.html"), StandardCharsets.UTF_8);
		check(index.contains("href=\"ai.html\""), "index.html: a link to ai.html");
		check(Pattern.compile("<a href=\"settings\\.html\"[^>]*>Настройки сервера").matcher(index).find(), "index.html: a link \"Настройки сервера\" to settings.html");
		final Matcher nav = Pattern.compile("(?s)<nav class=\"tabs\">(.*?)</nav>").matcher(index);
		check(nav.find() && (Pattern.compile("data-tab=\"").matcher(nav.group(1)).results().count() == 10) && nav.group(1).contains("data-tab=\"reports\"") && !nav.group(1).contains("ai.html") && !nav.group(1).contains("quests.html"), "index.html: the 10 tabs (the 9 old ones and Reports of ADR-0059), the links to the other pages outside them");
	}

	/**
	 * The src / href references of a page: all local (no scheme, no //), each a file of src\aibots\web (a #fragment is not a part of the
	 * file name). @return the local files named
	 */
	static Set<String> localFiles(String name, String html, Path web)
	{
		final Matcher refs = Pattern.compile("(?i)\\b(?:src|href)\\s*=\\s*\"([^\"]*)\"").matcher(html);
		int count = 0;
		boolean local = true;
		final Set<String> files = new LinkedHashSet<>();
		while (refs.find())
		{
			count++;
			final String ref = refs.group(1);
			if (ref.contains("://") || ref.startsWith("//") || (ref.contains(":") && !ref.equals("data:,")))
			{
				local = false;
				System.out.println("     not local: " + ref);
			}
			else if (!ref.startsWith("data:") && !ref.startsWith("#"))
			{
				final int hash = ref.indexOf('#');
				files.add(hash < 0 ? ref : ref.substring(0, hash));
			}
		}
		check(local && (count > 0), name + ": " + count + " references, all local");
		for (String f : files)
		{
			check(Files.isRegularFile(web.resolve(f)), name + ": " + f + " is a file of src\\aibots\\web");
		}
		return files;
	}

	/** The texts of the links of {@code <nav class="pagetabs">} in their order, and their href in the same order. */
	static List<String[]> pageTabs(String html)
	{
		final List<String[]> out = new ArrayList<>();
		final Matcher nav = Pattern.compile("(?s)<nav class=\"pagetabs\"[^>]*>(.*?)</nav>").matcher(html);
		if (!nav.find())
		{
			return out;
		}
		final Matcher a = Pattern.compile("(?s)<a\\s+([^>]*)>(.*?)</a>").matcher(nav.group(1));
		while (a.find())
		{
			final Matcher href = Pattern.compile("href=\"([^\"]*)\"").matcher(a.group(1));
			out.add(new String[]
			{
				a.group(2).trim(),
				href.find() ? href.group(1) : "",
				a.group(1)
			});
		}
		return out;
	}

	static final List<String> TAB_TITLES = List.of("Настройки сервера", "Торговцы", "Настройки ботов", "Настройки фантомов", "Настройки ИИ");

	/** T2: AiConsoleTraders by its text - logic only, called only from AiConsole, the work done by the five methods of AiTraders. */
	static void traderSources(Path src, String console) throws Exception
	{
		final Path file = src.resolve("AiConsoleTraders.java");
		check(Files.isRegularFile(file), "AiConsoleTraders.java is a file of src\\aibots");
		if (!Files.isRegularFile(file))
		{
			return;
		}
		final String text = Files.readString(file, StandardCharsets.UTF_8);
		check(!Pattern.compile("(?m)^\\s*import\\s+(static\\s+)?org\\.l2jmobius").matcher(text).find(), "AiConsoleTraders.java: no import of org.l2jmobius.* (no core)");
		check(!text.contains("TODO"), "AiConsoleTraders.java: no TODO");
		for (String call : List.of("AiTraders.setOn(id, true)", "AiTraders.setOn(id, false)", "AiTraders.setPrice(id, price)", "AiTraders.resetPrice(id)", "AiTraders.add(id, -1)", "AiTraders.add(id, price)", "AiTraders.remove(id)", "AiTraders.state()"))
		{
			check(text.contains(call), "AiConsoleTraders.java: " + call);
		}
		check(console.contains("case TRADERS_PATH -> AiConsoleTraders.handle(body);") && console.contains("m.put(\"traders\", section(\"traders\", AiTraders::state));"), "AiConsole.java: the path goes to AiConsoleTraders.handle, the state block is AiTraders.state");
		final List<String> callers = new ArrayList<>();
		try (Stream<Path> files = Files.list(src))
		{
			for (Path p : files.filter(f -> f.getFileName().toString().endsWith(".java")).toList())
			{
				final String name = p.getFileName().toString();
				if (!name.equals("AiConsoleTraders.java") && Files.readString(p, StandardCharsets.UTF_8).contains("AiConsoleTraders."))
				{
					callers.add(name);
				}
			}
		}
		check(callers.equals(List.of("AiConsole.java")), "AiConsoleTraders is called only from AiConsole (" + callers + ")");
		final long lines = console.split("\r?\n", -1).length;
		check(lines <= 800, "AiConsole.java: " + lines + " lines, not over 800");
	}

	/** 14.12 (owner): the page "server settings" - settings.html + settings.js, the same tab strip on ai.html, ai.js shows the tab "ai" only. */
	static void settingsPage(Path web, String aiHtml, String aiJs) throws Exception
	{
		final Path htmlFile = web.resolve("settings.html");
		final Path jsFile = web.resolve("settings.js");
		check(Files.isRegularFile(htmlFile) && Files.isRegularFile(jsFile), "settings.html and settings.js are files of src\\aibots\\web");
		if (!Files.isRegularFile(htmlFile) || !Files.isRegularFile(jsFile))
		{
			return;
		}
		final String html = Files.readString(htmlFile, StandardCharsets.UTF_8);
		final String js = Files.readString(jsFile, StandardCharsets.UTF_8);

		// settings.html: local files only, the four tabs in order, the panes, the phantoms line.
		check(!outside(html), "settings.html: no outside address");
		final Set<String> files = localFiles("settings.html", html, web);
		check(files.containsAll(List.of("ai.css", "settings.js", "index.html", "ai.html")), "settings.html: ai.css, settings.js, the way back to index.html and the tab ai.html");
		final List<String[]> tabs = pageTabs(html);
		check(tabs.stream().map(t -> t[0]).toList().equals(TAB_TITLES), "settings.html: five tabs in order " + TAB_TITLES + " (" + tabs.stream().map(t -> t[0]).toList() + ")");
		check((tabs.size() == 5) && tabs.get(0)[1].equals("#server") && tabs.get(1)[1].equals("#traders") && tabs.get(2)[1].equals("#bots") && tabs.get(3)[1].equals("#phantoms") && tabs.get(4)[1].equals("ai.html"), "settings.html: the tabs lead to #server, #traders, #bots, #phantoms and ai.html");
		for (String pane : List.of("server", "traders", "bots", "phantoms"))
		{
			check(html.contains("data-pane=\"" + pane + "\""), "settings.html: the pane " + pane);
		}
		check(html.contains("id=\"serverList\"") && html.contains("id=\"botsList\"") && html.contains("id=\"serverErr\"") && html.contains("id=\"botsErr\""), "settings.html: the lists and error lines of the tabs server and bots");
		check(html.contains("id=\"tradersHead\"") && html.contains("id=\"tradersRate\"") && html.contains("id=\"tradersErr\"") && html.contains("id=\"tradersList\"") && html.contains("id=\"tradersAddId\"") && html.contains("id=\"tradersAddPrice\"") && html.contains("id=\"tradersAddBtn\"") && html.contains("id=\"tradersAddRes\""), "settings.html: the tab Traders - status, rate, file error, the table, the row \"add a good\"");
		final String traderPane = html.substring(html.indexOf("data-pane=\"traders\""), html.indexOf("data-pane=\"bots\""));
		for (String head : List.of("Товар", "Продаётся", "Цена сейчас", "Авто-цена", "Справочная", "Своя цена", "Убрать", "Итог"))
		{
			check(traderPane.contains("<th>" + head + "</th>"), "settings.html: the column \"" + head + "\" of the goods");
		}
		check(labelsBound(traderPane), "settings.html: every label for= of the tab Traders names an element");
		check(html.contains("Фантомы ещё не реализованы — настройки появятся вместе с ними."), "settings.html: the phantoms tab - the one line \"not yet\"");
		check(!Pattern.compile("(?i)<(input|select|button)\\b").matcher(html.substring(html.indexOf("data-pane=\"phantoms\""))).find(), "settings.html: the phantoms tab has no setting");
		check(!html.contains("<script>") && Pattern.compile("<script ").matcher(html).results().count() == 1, "settings.html: one script file, no inline script");

		// ai.html: the same strip, the tab AI is the current one.
		final List<String[]> aiTabs = pageTabs(aiHtml);
		check(aiTabs.stream().map(t -> t[0]).toList().equals(TAB_TITLES), "ai.html: the same five tabs in the same order");
		check((aiTabs.size() == 5) && aiTabs.get(0)[1].equals("settings.html#server") && aiTabs.get(1)[1].equals("settings.html#traders") && aiTabs.get(2)[1].equals("settings.html#bots") && aiTabs.get(3)[1].equals("settings.html#phantoms") && aiTabs.get(4)[1].equals("ai.html") && aiTabs.get(4)[2].contains("aria-current=\"page\""), "ai.html: the tabs lead to settings.html#server / #traders / #bots / #phantoms, AI is current");
		check(aiJs.contains("s.tab === 'ai'"), "ai.js: shows only the settings of the tab ai");

		// settings.js: text only, local only, POST only for the write with the headers of ai.js, the switch.
		for (String sink : List.of("innerHTML", "outerHTML", "insertAdjacentHTML", "document.write", "eval(", "new Function"))
		{
			check(!js.contains(sink), "settings.js: no " + sink);
		}
		check(!outside(js), "settings.js: no http:// / https:// address");
		check(js.contains("'X-AiMap': '1'") && js.contains("'Content-Type': 'application/json'"), "settings.js: POST with X-AiMap and Content-Type");
		check(Pattern.compile("method:\\s*'POST'").matcher(js).results().count() == 1, "settings.js: one POST helper");
		check(Pattern.compile("method:\\s*'(?!POST)").matcher(js).results().count() == 0, "settings.js: no other method");
		check(Pattern.compile("\\bfetch\\(").matcher(js).results().count() == 2 && js.contains("fetch(STATE_PATH, { cache: 'no-store' })") && js.contains("fetch(path, {"), "settings.js: two fetch - the state (GET) and the POST helper");
		final Matcher apis = Pattern.compile("'(/api/[^']*)'").matcher(js);
		final Set<String> used = new LinkedHashSet<>();
		while (apis.find())
		{
			used.add(apis.group(1));
		}
		check(used.equals(Set.of(AiConsole.SETTINGS_PATH, AiConsole.STATE, AiConsole.TRADERS_PATH, AiConsole.SIGNS_OPEN_PATH, AiConsole.SIGNS_NEXT_PATH, AiConsole.CRYSTALS_RELOAD_PATH)), "settings.js: only " + AiConsole.STATE + ", " + AiConsole.SETTINGS_PATH + ", " + AiConsole.TRADERS_PATH + ", " + AiConsole.SIGNS_OPEN_PATH + ", " + AiConsole.SIGNS_NEXT_PATH + " and " + AiConsole.CRYSTALS_RELOAD_PATH + " (" + used + ")");
		check(js.contains("post(CRYSTALS_RELOAD_PATH") && !js.contains("fetch(CRYSTALS_RELOAD_PATH"), "settings.js: the crystals reload only through the POST helper (ADR-0101)");
		check(js.contains("post(SIGNS_OPEN_PATH, ") && !js.contains("fetch(SIGNS_OPEN_PATH"), "settings.js: the Seven Signs registration is opened only through the POST helper");
		check(js.contains("post(SIGNS_NEXT_PATH, ") && !js.contains("fetch(SIGNS_NEXT_PATH"), "settings.js: the next Seven Signs period only through the POST helper (ADR-0108)");
		check(js.contains("post(SETTINGS_PATH, ") && !js.contains("fetch(SETTINGS_PATH"), "settings.js: a setting is written only through the POST helper");
		check(js.contains("post(TRADERS_PATH, ") && !js.contains("fetch(TRADERS_PATH"), "settings.js: a good is changed only through the POST helper");
		check(js.contains("renderTraders(s.traders)") && js.contains("result(res, false, 'отказ: ' + errText(e))"), "settings.js: the tab Traders draws the block traders, a refusal of the server is shown by its own text");
		for (String op : List.of("on", "off", "price", "auto", "remove", "add"))
		{
			check(js.contains("traderBody('" + op + "'") || (op.equals("on") || op.equals("off")) && js.contains("traderBody(want ? 'on' : 'off'"), "settings.js: the page sends the action " + op);
		}
		check(js.contains("field.type = 'checkbox'") && js.contains("field.className = 'switch'") && js.contains("addEventListener('change', () => saveBool("), "settings.js: a bool is a switch saved at once by its click");
		check(!Pattern.compile("kind === 'bool'[^\\n]*createElement\\('select'\\)").matcher(js).find(), "settings.js: a bool is not a drop-down list");
		check(js.contains("'сохранено") && js.contains("'ошибка: '"), "settings.js: the result is shown - saved / error");
		check(js.contains("title: 'ГМ-шоп включён'") && js.contains("hint: 'Выключено: торговец ГМ-шопа убран из мира для всех — ботов и игроков; боты добывают и крафтят вещи сами.'"), "settings.js: the Russian words of GmShop");
		check(js.contains("renderTab('server', s.settings)") && js.contains("renderTab('bots', s.settings)") && js.contains("s.tab === tab"), "settings.js: the tabs server and bots draw the settings of their tab");
		check(js.contains("renderTab('mix', s.settings)") && html.contains("id=\"mixList\"") && html.contains("id=\"mixErr\"") && html.contains("Доли классов новых ботов") && (html.indexOf("id=\"mixList\"") > html.indexOf("data-pane=\"bots\"")) && (html.indexOf("id=\"mixList\"") < html.indexOf("data-pane=\"phantoms\"")), "settings page: the shares of the classes are a block of their own on the tab bots (ADR-0108)");
		for (String group : AiLife.MIX_GROUPS)
		{
			check(js.contains("\t\t" + group + ": ['"), "settings.js: the Russian words of Mix" + group);
		}
		for (String key : List.of("SignsAlwaysOpen", "SignsDungeons", "Festival", "SpoilDwarvesOnly", "HumanTargets", "HuntSearchRange", "HumanWalk", "FastHunt", "PartyPairs", "ShowMobLevel", "ShowMobAggro", "MobDropInfo", "EpicsLevel80", "ClassManager"))
		{
			check(js.contains("\t\t" + key + ": {"), "settings.js: the Russian words of " + key);
		}
		final String css = Files.readString(web.resolve("ai.css"), StandardCharsets.UTF_8);
		check(css.contains(".pagetabs") && css.contains(".switch"), "ai.css: the tab strip and the switch");
	}

	/** A http:// or https:// address that is not 127.0.0.1. */
	static boolean outside(String text)
	{
		final Matcher m = Pattern.compile("(?i)https?://([^/\\s'\"`:]*)").matcher(text);
		while (m.find())
		{
			if (!m.group(1).equals("127.0.0.1"))
			{
				return true;
			}
		}
		return false;
	}

	static boolean labelsBound(String html)
	{
		final Matcher m = Pattern.compile("<label[^>]*\\bfor=\"([^\"]+)\"").matcher(html);
		int n = 0;
		while (m.find())
		{
			n++;
			if (!html.contains("id=\"" + m.group(1) + "\""))
			{
				System.out.println("     label for=" + m.group(1) + " has no element");
				return false;
			}
		}
		return n > 0;
	}

	// ---------------------------------------------------------------- the white list

	static List<String> templateKeys() throws Exception
	{
		final Field f = AiLife.class.getDeclaredField("DEFAULT_CONFIG");
		f.setAccessible(true);
		final String template = (String) f.get(null);
		final List<String> keys = new ArrayList<>();
		for (String line : template.split("\r?\n"))
		{
			final int eq = line.indexOf('=');
			if (!line.trim().startsWith("#") && (eq > 0))
			{
				keys.add(line.substring(0, eq).trim());
			}
		}
		return keys;
	}

	static void whitelist() throws Exception
	{
		final List<String> template = templateKeys();
		final Set<String> lower = new LinkedHashSet<>();
		template.forEach(k -> lower.add(k.toLowerCase(Locale.ROOT)));
		check(template.size() > 20, "AiLife.DEFAULT_CONFIG: " + template.size() + " keys read");
		for (String key : AiConsole.SETTINGS.keySet())
		{
			if (key.equals(GM_SHOP) && !template.contains(GM_SHOP))
			{
				// 14.12: the key GmShop comes into the life.ini template with the work of the GM shop switch (wave 1a); until then only noted.
				System.out.println("note GmShop is not in AiLife.DEFAULT_CONFIG yet (the switch of the GM shop) - its template checks are left out");
				continue;
			}
			check(template.contains(key), "white list: " + key + " is a key of DEFAULT_CONFIG (same spelling)");
		}
		for (String key : template)
		{
			final String k = key.toLowerCase(Locale.ROOT);
			final boolean listed = AiConsole.canonical(key) != null;
			if (EXCLUDED.contains(k) || k.startsWith("cloud"))
			{
				check(!listed, "white list: " + key + " is NOT in it");
			}
			else
			{
				check(listed, "white list: " + key + " is in it (every other template key)");
			}
		}
		check(AiConsole.canonical("mapport") == null, "white list: MapPort in any case - not in it");
		check(AiConsole.canonical("ambienttalkminutes").equals("AmbientTalkMinutes"), "white list: any case -> the template spelling");
		check(AiConsole.SETTINGS.get("ChatTranslitToLatin") == AiConsole.Kind.BOOL, "white list: ChatTranslitToLatin (step 26) is a BOOL key");
		tabs();
	}

	static final String GM_SHOP = "GmShop";

	/** 14.12 (owner): every key of the white list has exactly one tab of the three; the layout of the decision memo (F). */
	static void tabs()
	{
		check(AiConsole.TAB_IDS.equals(List.of("server", "bots", "ai")), "tabs: server, bots, ai");
		check(AiConsole.TABS.keySet().equals(AiConsole.SETTINGS.keySet()), "tabs: the keys of TABS = the keys of SETTINGS (" + AiConsole.TABS.size() + " / " + AiConsole.SETTINGS.size() + ")");
		for (String key : AiConsole.SETTINGS.keySet())
		{
			check(AiConsole.TAB_IDS.contains(AiConsole.TABS.get(key)), "tabs: " + key + " -> " + AiConsole.TABS.get(key));
		}
		check(AiConsole.SETTINGS.get(GM_SHOP) == AiConsole.Kind.BOOL && "server".equals(AiConsole.TABS.get(GM_SHOP)), "tabs: GmShop is a BOOL of the tab server");
		check("bots".equals(AiConsole.TABS.get("GoalRoads")), "tabs: GoalRoads - bots");
		check("ai".equals(AiConsole.TABS.get("ChatTranslitToLatin")), "tabs: ChatTranslitToLatin - ai");
		final List<String> server = List.of("GmShop", "KarmaWashRate", "KarmaDeathLossPercent", "ClassManager", "ProfessionFee1", "ProfessionFee2", "ProfessionFee3", "PanelWidth", "ClanCrests", "CursedAura", "SiegeHour", "ClanAnnounce", "SignsAlwaysOpen", "SignsDungeons", "Festival", "EpicsLevel80", "SpoilDwarvesOnly", "ShowMobLevel", "ShowMobAggro", "MobDropInfo", "MobChaseRange", "DebugLabs", "NpcBuffer", "Buffs2Hours");
		final List<String> bots = new ArrayList<>(List.of("PkPerHour", "PkPlayers", "DuelPerHour", "PvpPerHour", "BotProfessionFee1", "BotProfessionFee2", "BotProfessionFee3", "BotCraftFeePercent", "SupplyHoursMin", "SupplyHoursBase", "SupplyHoursMax", "SupplySharePercent", "ThriftSharePercent", "ClanChatMinutes", "AmbientTalkMinutes", "StrategyMinutes", "ChronicleWeight", "ChronicleMinutes", "GoalRoads", "HumanTargets", "HuntSearchRange", "HumanWalk", "FastHunt", "PartyPairs"));
		AiLife.MIX_GROUPS.forEach(g -> bots.add("Mix" + g)); // ADR-0108: the shares of the classes of the new bots.
		boolean layout = true;
		for (Map.Entry<String, String> e : AiConsole.TABS.entrySet())
		{
			final String want = server.contains(e.getKey()) ? "server" : bots.contains(e.getKey()) ? "bots" : "ai";
			if (!want.equals(e.getValue()))
			{
				layout = false;
				System.out.println("     " + e.getKey() + ": " + e.getValue() + ", the memo says " + want);
			}
		}
		check(layout, "tabs: the layout of the memo - server " + server.size() + ", bots " + bots.size() + ", the rest (models, cloud, translit, banter) ai");
		final long ai = AiConsole.TABS.values().stream().filter("ai"::equals).count();
		check(ai > 0, "tabs: the tab ai has keys (" + ai + ")");
	}

	// ---------------------------------------------------------------- paths and the state

	static void unknownPaths()
	{
		check(AiConsole.handle("/api/ai/nope", true, Map.of(), Map.of()) == null, "unknown /api/ai/nope (POST) -> null");
		check(AiConsole.handle("/api/ai/nope", false, Map.of(), null) == null, "unknown /api/ai/nope (GET) -> null");
		check(AiConsole.handle("/api/meta", false, Map.of(), null) == null, "a path of the map editor -> null");
		check(AiConsole.handle("/api/ai/state/", false, Map.of(), null) == null, "/api/ai/state/ (a slash more) -> null");
		check(AiConsole.handle(null, false, Map.of(), null) == null, "no path -> null");
	}

	static void state()
	{
		final String text = stateText();
		final Object o = parse(text);
		check(o instanceof Map<?, ?>, "state: valid JSON object");
		if (!(o instanceof Map<?, ?> s))
		{
			System.out.println("     " + text);
			return;
		}
		for (String part : List.of("cloud", "modes", "companions", "puppets", "banter", "voice", "local", "settings", "traders", "signs"))
		{
			check(s.get(part) != null, "state: part \"" + part + "\" is there");
		}
		// T2: the block traders = AiTraders.state() (the seven defaults after the load, the GM shop open - nothing sold).
		final Object t = s.get("traders");
		check((AiData.get(t, "open") instanceof Boolean) && (AiData.get(t, "adenaRate") instanceof Double) && ((Map<?, ?>) t).containsKey("error") && (AiData.get(t, "goods") instanceof List<?>), "state: traders has open, adenaRate, error, goods");
		check(Boolean.FALSE.equals(AiData.get(t, "open")) && Double.valueOf(25).equals(AiData.get(t, "adenaRate")) && (AiData.get(t, "error") == null), "state: traders - the GM shop open (not sold), rate 25, no file error");
		final List<?> goods = AiData.getList(t, "goods");
		check(goods.size() == AiTraders.DEFAULT_IDS.length, "state: traders - the " + AiTraders.DEFAULT_IDS.length + " default goods (" + goods.size() + ")");
		boolean goodShape = !goods.isEmpty();
		for (Object g : goods)
		{
			for (String k : List.of("id", "name", "on", "price", "auto", "ref", "live"))
			{
				goodShape &= ((Map<?, ?>) g).containsKey(k);
			}
			goodShape &= Double.valueOf(-1).equals(AiData.get(g, "live")) && (AiData.get(g, "price") == null);
		}
		check(goodShape, "state: every good has id, name, on, price (null - auto), auto, ref, live (-1 while the GM shop is open)");
		check(text.contains("\"traders\":" + AiConsole.json(AiTraders.state())), "state: the block is the text of AiTraders.state()");
		// ADR-0038: the banter - {"enabled","min","max","owners":[...]}, the numbers of life.ini.
		final Object banter = s.get("banter");
		check((AiData.get(banter, "enabled") instanceof Boolean) && (AiData.get(banter, "min") instanceof Double) && (AiData.get(banter, "max") instanceof Double) && (AiData.get(banter, "owners") instanceof List<?>), "state: banter has enabled / min / max / owners");
		AiBanter.heard("Hero");
		final List<?> owners = AiData.getList(AiData.get(parse(stateText()), "banter"), "owners");
		check((owners.size() == 1) && "Hero".equals(AiData.getString(owners.get(0), "owner", null)), "state: banter - an owner heard is a row");
		if (owners.size() == 1)
		{
			for (String k : List.of("owner", "running", "last", "topic", "speakers", "next"))
			{
				check(((Map<?, ?>) owners.get(0)).containsKey(k), "state: a banter row has \"" + k + "\"");
			}
			check(Double.valueOf(-1).equals(AiData.get(owners.get(0), "last")), "state: banter never yet - last -1");
		}
		AiBanter.reset();
		check((s.get("puppets") instanceof List<?> p) && p.isEmpty(), "state: puppets - an empty list");
		check((s.get("companions") instanceof List<?> c) && !c.isEmpty() && "Claude".equals(AiData.getString(c.get(0), "name", null)) && Boolean.TRUE.equals(AiData.get(c.get(0), "main")), "state: companions start with Claude (main)");
		if (s.get("companions") instanceof List<?> c && !c.isEmpty())
		{
			for (String k : List.of("name", "owner", "serving", "wait", "online", "main", "temper"))
			{
				check(((Map<?, ?>) c.get(0)).containsKey(k), "state: a companion has \"" + k + "\"");
			}
			check("".equals(AiData.getString(c.get(0), "temper", null)), "state: Claude's temper is \"\" (she keeps her own character)");
		}
		check(AiConsole.temperName(null).isEmpty() && AiConsole.temperName(new AiBot("Claude")).isEmpty() && AiConsole.temperName(new AiBot("Nobody")).isEmpty(), "state: temper of no bot / Claude / a free bot - \"\"");
		final String rows = AiPuppetTalk.statusJson(List.of(new AiPuppetTalk.Row("Gremlin", 20001, "Hero", "FOLLOW", "MOB", "Ворчун"), new AiPuppetTalk.Row("Wolf", 20120, "Hero", "STAY", "MOB")));
		check("Ворчун".equals(AiData.getString(AiData.getList(parse("{\"p\":" + rows + "}"), "p").get(0), "temper", null)) && "".equals(AiData.getString(AiData.getList(parse("{\"p\":" + rows + "}"), "p").get(1), "temper", null)), "state: an animated row has \"temper\" (\"\" - none)");
		check(AiData.get(s.get("modes"), "powers") instanceof Boolean && (AiData.get(s.get("modes"), "cloud") == null), "state: modes - powers only (21.12: the cloud has one switch, the list)");
		check(AiData.get(s.get("local"), "chatUrl") instanceof String && AiData.get(s.get("local"), "lifeUrl") instanceof String, "state: local chatUrl / lifeUrl");
		for (String k : List.of("helperSeenAgoSec", "queue", "lastHeard", "lastHeardAgoSec", "lastTo", "lastSaid"))
		{
			check(((Map<?, ?>) s.get("voice")).containsKey(k), "state: voice has \"" + k + "\"");
		}
		check(AiData.get(s.get("cloud"), "ready") instanceof Boolean && AiData.get(s.get("cloud"), "key") instanceof String && AiData.get(s.get("cloud"), "ini") instanceof Map<?, ?>, "state: cloud has ready, key, ini");
		final List<?> settings = s.get("settings") instanceof List<?> l ? l : List.of();
		check(settings.size() == AiConsole.SETTINGS.size(), "state: settings - " + settings.size() + " = the white list");
		boolean shaped = true;
		for (Object row : settings)
		{
			shaped &= (AiData.get(row, "key") instanceof String) && (AiData.get(row, "value") instanceof String) && (AiData.get(row, "note") instanceof String) && (AiData.get(row, "group") instanceof String) && (AiConsole.canonical(AiData.getString(row, "key", "")) != null);
		}
		check(shaped, "state: every setting has key (white list), value, note, group");
		boolean tabbed = !settings.isEmpty();
		for (Object row : settings)
		{
			final String key = AiData.getString(row, "key", "");
			tabbed &= AiConsole.TAB_IDS.contains(AiData.getString(row, "tab", null)) && AiData.getString(row, "tab", "").equals(AiConsole.TABS.get(key));
		}
		check(tabbed, "state: every setting has its tab (server / bots / ai, as TABS)");
		check(text.equals(AiConsole.handle(AiConsole.STATE, true, Map.of(), Map.of())), "state: the same by POST");
	}

	/** Everything that changes: the state text, life.ini, the key folder, the journal, the usage file. */
	static String world() throws Exception
	{
		final StringBuilder sb = new StringBuilder(stateText());
		for (Path p : List.of(AiConsole.LIFE_INI, AiPowers.journalFile, Path.of("data", "aibots", "companion.json"), Path.of("data", "aibots", "cloud_usage.json"), TRADERS_FILE))
		{
			sb.append('|').append(p).append('=').append(Files.isRegularFile(p) ? Files.readString(p, StandardCharsets.UTF_8) : "-");
		}
		final Path vault = Path.of(System.getProperty("aibots.vault", "."));
		if (Files.isDirectory(vault))
		{
			try (Stream<Path> files = Files.list(vault))
			{
				files.sorted().forEach(p -> sb.append('|').append(p.getFileName()));
			}
		}
		return sb.toString();
	}

	static void onlyPost() throws Exception
	{
		final Map<String, Object> bodies = new HashMap<>();
		bodies.put(AiConsole.CLOUD_SETTINGS, obj("CloudEnabled", "true"));
		bodies.put(AiConsole.CLOUD_KEY, obj("key", CANARY));
		bodies.put(AiConsole.CLOUD_TEST, obj("strong", false));
		bodies.put(AiConsole.CLOUD_MODELS, obj());
		bodies.put(AiConsole.CLOUD_USAGE_RESET, obj());
		bodies.put(AiConsole.MODES, obj("powers", true));
		bodies.put(AiConsole.RELEASE, obj("name", "Claude"));
		bodies.put(AiConsole.PUPPETS_RELEASE, obj("owner", "Hozyain", "name", ""));
		bodies.put(AiConsole.SETTINGS_PATH, obj("key", "AmbientTalkMinutes", "value", "9"));
		bodies.put(AiConsole.TRADERS_PATH, obj("op", "off", "id", (double) AiTraders.DEFAULT_IDS[0]));
		bodies.put(AiConsole.SIGNS_OPEN_PATH, obj());
		bodies.put(AiConsole.SIGNS_NEXT_PATH, obj()); // ADR-0108: the button "next period".
		bodies.put(AiConsole.CRYSTALS_RELOAD_PATH, obj()); // ADR-0101: rereads data\aibots\crystals.json.
		bodies.put(AiConsole.CRYSTALS_LIST_PATH, obj()); // ADR-0103: the rows of the page crystals.html.
		bodies.put(AiConsole.CRYSTALS_SAVE_PATH, obj()); // ADR-0103: a body without a list changes nothing.
		bodies.put(AiConsole.BOTS, obj());
		bodies.put(AiConsole.AGENT_PATH, obj("act", "approve", "kind", "quest", "id", 212.0));
		bodies.put(AiConsole.BOTS_SET, obj("name", "Nobody", "cloud", true));
		final int opensBefore = SIGNS.opens;
		final int nextsBefore = SIGNS.nexts;
		check(bodies.keySet().size() == (AiConsole.PATHS.size() - 1), "only POST: every path but the state is tried (" + bodies.size() + ")");
		final String before = world();
		for (String path : AiConsole.PATHS)
		{
			if (path.equals(AiConsole.STATE))
			{
				continue;
			}
			final String answer = AiConsole.handle(path, false, Map.of(), bodies.get(path));
			check(refused(answer, AiConsole.ERR_ONLY_POST), "only POST: " + path + " without POST -> " + answer);
		}
		check(before.equals(world()), "only POST: nothing changed (state, life.ini, journal, companion.json, usage, key folder)");
		check(!AiCompanion.powers(), "only POST: the mode stayed off");
		check((SIGNS.opens == opensBefore) && (SIGNS.nexts == nextsBefore), "only POST: the Seven Signs period was not touched by a GET");
	}

	// ---------------------------------------------------------------- ADR-0086: the Seven Signs block of the tab "server"

	/** The week of the harness in place of the core's (AiConsoleSigns.SOURCE). */
	static final class FakeSigns implements AiConsoleSigns.Source
	{
		int period = 3; // Seal Validation
		int opens;
		int nexts;
		String by;
		String refuse;
		Throwable stateFails;
		Throwable openFails;

		@Override
		public Map<String, Object> state()
		{
			raise(stateFails);
			final Map<String, Object> m = new java.util.LinkedHashMap<>();
			m.put("period", period);
			m.put("name", period == 1 ? "Competition" : "Seal Validation");
			m.put("cycle", 12);
			m.put("minutes", 2885L);
			m.put("open", period == 1);
			m.put("steps", AiSigns.stepsToCompetition(period));
			m.put("line", "the line of the GM page");
			return m;
		}

		@Override
		public String open(String who)
		{
			raise(openFails);
			opens++;
			by = who;
			if (refuse != null)
			{
				return refuse;
			}
			period = 1;
			return null;
		}

		@Override
		public String next(String who)
		{
			raise(openFails);
			nexts++;
			by = who;
			if (refuse != null)
			{
				return refuse;
			}
			period = (period + 1) % 4;
			return null;
		}

		private static void raise(Throwable t)
		{
			if (t instanceof RuntimeException r)
			{
				throw r;
			}
			if (t instanceof Error e)
			{
				throw e;
			}
		}
	}

	static final FakeSigns SIGNS = new FakeSigns();

	static void signs(Path src) throws Exception
	{
		// The pure rule of the body: how many period changes to the competition.
		check(AiSigns.stepsToCompetition(1) == 0, "signs: the competition - open already, no change");
		check(AiSigns.stepsToCompetition(0) == 1, "signs: the recruiting - one change");
		check(AiSigns.stepsToCompetition(3) == 2, "signs: the Seal Validation - two changes (the week ends, then the recruiting)");
		check(AiSigns.stepsToCompetition(2) == 3, "signs: the results - three changes");
		check((AiSigns.stepsToCompetition(4) == -1) && (AiSigns.stepsToCompetition(-1) == -1), "signs: not a period of the core - no change at all");

		// The part "signs" of the state.
		SIGNS.period = 3;
		Object s = AiData.get(parse(stateText()), "signs");
		check((s instanceof Map<?, ?>) && Double.valueOf(3).equals(AiData.get(s, "period")) && Boolean.FALSE.equals(AiData.get(s, "open")) && Double.valueOf(2).equals(AiData.get(s, "steps")) && Double.valueOf(2885).equals(AiData.get(s, "minutes")) && Double.valueOf(12).equals(AiData.get(s, "cycle")) && "Seal Validation".equals(AiData.get(s, "name")), "signs: the state has period, name, cycle, minutes, open, steps: " + s);
		final int opens = SIGNS.opens;
		stateText();
		check(SIGNS.opens == opens, "signs: reading the state opens nothing");

		// The button.
		String answer = post(AiConsole.SIGNS_OPEN_PATH, obj());
		check(accepted(answer) && (SIGNS.opens == (opens + 1)) && AiConsole.BY.equals(SIGNS.by), "signs: POST opens the registration once, by \"" + AiConsole.BY + "\": " + answer);
		check(Boolean.TRUE.equals(AiData.get(AiData.get(parse(answer), "signs"), "open")) && Double.valueOf(1).equals(AiData.get(AiData.get(parse(answer), "signs"), "period")), "signs: the answer carries the new week (the competition, open)");
		check(Boolean.TRUE.equals(AiData.get(AiData.get(parse(stateText()), "signs"), "open")), "signs: the state after it - open");
		check(accepted(post(AiConsole.SIGNS_OPEN_PATH, null)) && accepted(post(AiConsole.SIGNS_OPEN_PATH, "text")), "signs: the button has no arguments - any body is fine");
		SIGNS.period = 3;
		SIGNS.refuse = "The core has no hook H9";
		answer = post(AiConsole.SIGNS_OPEN_PATH, obj());
		check(refused(answer, "The core has no hook H9") && !((Map<?, ?>) parse(answer)).containsKey("signs"), "signs: the body's refusal comes by its own words, no week in the answer: " + answer);
		SIGNS.refuse = null;

		// The core is not there (a harness, a broken start): the part is null, the rest of the state comes; the button says so.
		SIGNS.stateFails = new IllegalStateException("no world");
		Object whole = parse(stateText());
		check((whole instanceof Map<?, ?> m) && m.containsKey("signs") && (m.get("signs") == null) && (m.get("settings") != null), "signs: the state fails with an exception - the part is null, the settings still come");
		SIGNS.stateFails = new NoClassDefFoundError("SevenSigns");
		whole = parse(stateText());
		check((whole instanceof Map<?, ?> m2) && m2.containsKey("signs") && (m2.get("signs") == null) && (m2.get("traders") != null), "signs: the core's class is not loaded - the part is null, the rest still comes");
		SIGNS.stateFails = null;
		SIGNS.openFails = new NoClassDefFoundError("SevenSigns");
		answer = post(AiConsole.SIGNS_OPEN_PATH, obj());
		check(refused(answer, null) && String.valueOf(AiData.get(parse(answer), "error")).contains("not loaded"), "signs: the core's class is not loaded - the button is refused in words: " + answer);
		SIGNS.openFails = new IllegalStateException("boom");
		answer = post(AiConsole.SIGNS_OPEN_PATH, obj());
		check(refused(answer, null) && !answer.contains("boom"), "signs: an exception of the body - the server's error line, not its text: " + answer);
		SIGNS.openFails = null;
		SIGNS.period = 3;
		signsNext();
		signsKeeper(src);

		// The texts: the path, the part, no core in the logic file, the block of the page.
		final String console = Files.readString(src.resolve("AiConsole.java"), StandardCharsets.UTF_8);
		check(console.contains("case SIGNS_OPEN_PATH -> AiConsoleSigns.open();") && console.contains("case SIGNS_NEXT_PATH -> AiConsoleSigns.next();") && console.contains("m.put(\"signs\", section(\"signs\", AiConsoleSigns::state));"), "AiConsole.java: the paths go to AiConsoleSigns.open / next, the state part is AiConsoleSigns.state");
		check("/api/ai/signs/open".equals(AiConsole.SIGNS_OPEN_PATH) && AiConsole.PATHS.contains(AiConsole.SIGNS_OPEN_PATH), "AiConsole: the path /api/ai/signs/open is one of the console's");
		check("/api/ai/signs/next".equals(AiConsole.SIGNS_NEXT_PATH) && AiConsole.PATHS.contains(AiConsole.SIGNS_NEXT_PATH), "AiConsole: the path /api/ai/signs/next is one of the console's");
		final String logic = Files.readString(src.resolve("AiConsoleSigns.java"), StandardCharsets.UTF_8);
		check(!Pattern.compile("(?m)^\\s*import\\s+(static\\s+)?org\\.l2jmobius").matcher(logic).find() && !logic.contains("SevenSigns.getInstance"), "AiConsoleSigns.java: no import of org.l2jmobius.*, no call of the core");
		check(logic.contains("return AiSigns.pageState();") && logic.contains("return AiSigns.openRegistration(by);") && logic.contains("return AiSigns.nextPeriod(by);"), "AiConsoleSigns.java: the week and the buttons are the body's (AiSigns)");
		final String body = Files.readString(src.resolve("AiSigns.java"), StandardCharsets.UTF_8).replace("\r\n", "\n");
		final int from = body.indexOf("static String openRegistration(String by)");
		check((from > 0) && body.substring(from).contains("getMethod(\"aibotsForcePeriodChange\")") && body.substring(from).contains("if (ss.getCurrentPeriod() == was)"), "AiSigns.openRegistration: the changes go through hook H9, a change that did not happen stops the row");
		final String html = Files.readString(src.resolve("web").resolve("settings.html"), StandardCharsets.UTF_8);
		final String serverPane = html.substring(html.indexOf("data-pane=\"server\""), html.indexOf("data-pane=\"traders\""));
		check(serverPane.contains("id=\"signsLine\"") && serverPane.contains("id=\"signsOpenBtn\"") && serverPane.contains("id=\"signsRes\"") && serverPane.contains("Семь Печатей"), "settings.html: the Seven Signs block (line, button, result) is on the tab server");
		check(Pattern.compile("<button[^>]*id=\"signsOpenBtn\"[^>]*\\bdisabled\\b").matcher(serverPane).find(), "settings.html: the button is off until the state comes");
		check(Pattern.compile("<button[^>]*id=\"signsNextBtn\"[^>]*\\bdisabled\\b[^>]*>Следующий период</button>").matcher(serverPane).find() && serverPane.contains("id=\"signsNextNote\""), "settings.html: the button \"next period\" (off until the state comes) and the line why it is off");
		final String js = Files.readString(src.resolve("web").resolve("settings.js"), StandardCharsets.UTF_8);
		check(js.contains("renderSigns(s.signs)") && js.contains("window.confirm("), "settings.js: the block is drawn from the part signs; the press asks first");
		final String manager = Files.readString(src.resolve("AiBotManager.java"), StandardCharsets.UTF_8);
		check(manager.contains("AiSigns.openRegistration(\"GM \" + gm.getName())") && manager.contains("AiSigns.forcePeriodChange(gm)"), "AiBotManager: //aibot ssq open is the same body call, //aibot ssq next is kept");
	}

	/** ADR-0108: POST /api/ai/signs/next and "keeper" of the part "signs". */
	static void signsNext()
	{
		check(accepted(setting("SignsAlwaysOpen", "false")) && !AiLife.signsAlwaysOpen(), "signs next: SignsAlwaysOpen = false written and read");
		check(Boolean.FALSE.equals(AiData.get(AiData.get(parse(stateText()), "signs"), "keeper")), "signs next: the state says keeper false");
		SIGNS.period = 1;
		final int opens = SIGNS.opens;
		int nexts = SIGNS.nexts;
		String answer = post(AiConsole.SIGNS_NEXT_PATH, obj());
		Object s = AiData.get(parse(answer), "signs");
		check(accepted(answer) && (SIGNS.nexts == (nexts + 1)) && (SIGNS.opens == opens) && AiConsole.BY.equals(SIGNS.by), "signs next: POST changes the period once, by \"" + AiConsole.BY + "\": " + answer);
		check(Double.valueOf(2).equals(AiData.get(s, "period")) && Boolean.FALSE.equals(AiData.get(s, "keeper")) && ((Map<?, ?>) parse(answer)).containsKey("error") && (AiData.get(parse(answer), "error") == null), "signs next: the answer carries ok, error null and the new week with keeper");
		check(accepted(post(AiConsole.SIGNS_NEXT_PATH, null)) && accepted(post(AiConsole.SIGNS_NEXT_PATH, "text")), "signs next: the button has no arguments - any body is fine");
		SIGNS.refuse = "The core has no hook H9";
		answer = post(AiConsole.SIGNS_NEXT_PATH, obj());
		check(refused(answer, "The core has no hook H9") && !((Map<?, ?>) parse(answer)).containsKey("signs"), "signs next: the body's refusal by its own words, no week in the answer: " + answer);
		SIGNS.refuse = null;
		SIGNS.openFails = new NoClassDefFoundError("SevenSigns");
		answer = post(AiConsole.SIGNS_NEXT_PATH, obj());
		check(refused(answer, null) && String.valueOf(AiData.get(parse(answer), "error")).contains("not loaded"), "signs next: the core's class is not loaded - refused in words: " + answer);
		SIGNS.openFails = null;

		// The keeper on: refused before the body, nothing called.
		check(accepted(setting("SignsAlwaysOpen", "true")) && AiLife.signsAlwaysOpen(), "signs next: SignsAlwaysOpen = true written and read");
		check(Boolean.TRUE.equals(AiData.get(AiData.get(parse(stateText()), "signs"), "keeper")), "signs next: the state says keeper true");
		SIGNS.period = 1;
		nexts = SIGNS.nexts;
		answer = post(AiConsole.SIGNS_NEXT_PATH, obj());
		check(refused(answer, AiSigns.KEPT_OPEN) && AiSigns.KEPT_OPEN.contains("SignsAlwaysOpen") && !((Map<?, ?>) parse(answer)).containsKey("signs"), "signs next: the keeper is on - refused, the key is named: " + answer);
		check((SIGNS.nexts == nexts) && (SIGNS.opens == opens) && (SIGNS.period == 1), "signs next: the keeper is on - the body was not called, the period stays");
		check(AiSigns.KEPT_OPEN.equals(AiSigns.nextPeriod("test")), "signs next: the body itself refuses too (before the core is touched)");
		check(accepted(setting("SignsAlwaysOpen", "false")) && !AiLife.signsAlwaysOpen(), "signs next: the key off again");
		SIGNS.period = 3;
	}

	/** ADR-0108: the pure rules of the keeper and its place in the sources. */
	static void signsKeeper(Path src) throws Exception
	{
		check(!AiSigns.keeperActs(1), "keeper: the competition - nothing to do");
		check(AiSigns.keeperActs(0) && AiSigns.keeperActs(2) && AiSigns.keeperActs(3), "keeper: the recruiting, the results, the Seal Validation - it acts");
		check(AiSigns.keeperActs(4) && AiSigns.keeperActs(-1), "keeper: not a period of the core - it asks and the reason goes to the log");
		final long now = 1_000_000_000_000L;
		check(AiSigns.KEEPER_LOG_MS == 300_000L, "keeper: a failure line at most once in 5 minutes");
		check(AiSigns.keeperLogs(now, 0), "keeper: the first failure is logged");
		check(!AiSigns.keeperLogs(now + 15_000, now) && !AiSigns.keeperLogs((now + AiSigns.KEEPER_LOG_MS) - 1, now), "keeper: the next ticks' failures are silent for 5 minutes");
		check(AiSigns.keeperLogs(now + AiSigns.KEEPER_LOG_MS, now), "keeper: after 5 minutes - logged again");
		check(AiSigns.coreChangeDue(0) && AiSigns.coreChangeDue(-5000) && AiSigns.coreChangeDue(AiSigns.CORE_CHANGE_MS - 1), "keeper: the core's own change is running or due within a minute - the module changes nothing");
		check(!AiSigns.coreChangeDue(AiSigns.CORE_CHANGE_MS) && !AiSigns.coreChangeDue(900_000), "keeper: the quarter of an hour of the results - free to act");

		final String body = Files.readString(src.resolve("AiSigns.java"), StandardCharsets.UTF_8).replace("\r\n", "\n");
		final int keep = body.indexOf("static void keepOpen()");
		check((keep > 0) && body.substring(keep).contains("why = openRegistration(KEEPER);") && body.substring(keep).contains("catch (RuntimeException | LinkageError e)"), "AiSigns.keepOpen: only through openRegistration, throws nothing");
		check(Pattern.compile("getMethod\\(\"aibotsForcePeriodChange\"\\)").matcher(body).results().count() == 1, "AiSigns: one place calls hook H9");
		check(Pattern.compile("synchronized \\(PERIOD_LOCK\\)").matcher(body).results().count() == 2, "AiSigns: both callers of the change hold the lock");
		final String life = Files.readString(src.resolve("AiLife.java"), StandardCharsets.UTF_8);
		check(life.contains("AiSigns.keepOpen();") && life.contains("if (!_signsAlwaysOpen)"), "AiLife: the keeper runs only while the key is on");
	}

	// ---------------------------------------------------------------- the key

	static void key() throws Exception
	{
		final String tail = CANARY.substring(CANARY.length() - 4);
		final String saved = post(AiConsole.CLOUD_KEY, obj("key", CANARY));
		check(accepted(saved), "key: saved (real DPAPI into -Daibots.vault) -> " + saved);
		check(!saved.contains(CANARY) && !saved.contains(tail), "key: the answer of the save has nothing of the key");
		final String state = stateText();
		check(!state.contains(CANARY), "key: the state has no key");
		check(!state.contains(tail), "key: the state has no last 4 signs of the key (" + tail + ")");
		check(Boolean.TRUE.equals(AiData.get(AiData.get(parse(state), "cloud"), "keySet")) && "задан".equals(AiData.getString(AiData.get(parse(state), "cloud"), "key", null)), "key: the state says \"задан\"");
		check(!AiCloud.statusJson().contains(tail), "key: AiCloud.statusJson itself has no last 4 signs");
		final String cleared = post(AiConsole.CLOUD_KEY, obj("clear", true));
		check(accepted(cleared), "key: cleared -> " + cleared);
		check(Boolean.FALSE.equals(AiData.get(AiData.get(parse(stateText()), "cloud"), "keySet")), "key: the state says not set after the clear");
		check(refused(post(AiConsole.CLOUD_KEY, obj()), null), "key: no key, no clear -> refused");
		check(refused(post(AiConsole.CLOUD_KEY, obj("key", 12.0)), null), "key: not a string -> refused");
		check(refused(post(AiConsole.CLOUD_KEY, obj("key", "a b c")), null), "key: with spaces -> refused by AiCloud");
		// No key now: the test answers "not ready" without a request out.
		final String test = post(AiConsole.CLOUD_TEST, obj("strong", false));
		check(refused(test, null) && (AiData.getString(parse(test), "line", "").startsWith("Не готово")), "test without a key: not ready, no request -> " + test);
		check(refused(post(AiConsole.CLOUD_TEST, obj("strong", "yes")), null), "test: strong not a boolean -> refused");
		check(accepted(post(AiConsole.CLOUD_USAGE_RESET, obj())), "usage reset -> ok");
		check(refused(post(AiConsole.CLOUD_SETTINGS, obj("MapPort", "1")), null), "cloud settings: a key not Cloud* -> refused by AiCloud");
		check(refused(post(AiConsole.CLOUD_SETTINGS, "text"), AiConsole.ERR_NOT_OBJECT), "cloud settings: body not an object -> refused");
	}

	// ---------------------------------------------------------------- life.ini

	static String setting(String key, Object value)
	{
		return post(AiConsole.SETTINGS_PATH, obj("key", key, "value", value));
	}

	static String stateValue(String key)
	{
		for (Object row : AiData.getList(parse(stateText()), "settings"))
		{
			if (key.equals(AiData.getString(row, "key", null)))
			{
				return AiData.getString(row, "value", null) + "\u0000" + AiData.getString(row, "note", null);
			}
		}
		return null;
	}

	static void settings() throws Exception
	{
		for (String key : List.of("MapPort", "mapport", "ChatUrl", "LifeUrl", "CloudEnabled", "CloudUrl", "Foo", ""))
		{
			check(refused(setting(key, "1"), null), "settings: " + (key.isEmpty() ? "an empty key" : key) + " -> refused");
		}
		check(!Files.exists(AiConsole.LIFE_INI) || !Files.readString(AiConsole.LIFE_INI, StandardCharsets.UTF_8).contains("MapPort = 1"), "settings: MapPort not written");
		check(accepted(setting("AmbientTalkMinutes", "0")), "settings: AmbientTalkMinutes = 0 (zero is legal) -> ok");
		final String ini = Files.readString(AiConsole.LIFE_INI, StandardCharsets.UTF_8);
		check(Pattern.compile("(?m)^AmbientTalkMinutes = 0\\r?$").matcher(ini).find(), "settings: life.ini has AmbientTalkMinutes = 0");
		final String[] ambient = String.valueOf(stateValue("AmbientTalkMinutes")).split("\u0000");
		check((ambient.length == 2) && ambient[0].equals("0") && ambient[1].contains("conversation"), "settings: the state shows 0 and the comment of the template");
		final String[] fee2 = String.valueOf(stateValue("ProfessionFee2")).split("\u0000");
		check((fee2.length == 2) && fee2[1].contains("Class Manager"), "settings: a key under another key shares its comment (ProfessionFee2)");
		check(accepted(setting("ambienttalkminutes", 7.0)), "settings: any case, a number value -> ok");
		check(String.valueOf(stateValue("AmbientTalkMinutes")).startsWith("7\u0000"), "settings: 7 written as 7");
		check(accepted(setting("PkPerHour", "0,25")) && String.valueOf(stateValue("PkPerHour")).startsWith("0.25\u0000"), "settings: 0,25 -> 0.25");
		check(refused(setting("AmbientTalkMinutes", "-1"), null), "settings: -1 -> refused");
		check(refused(setting("AmbientTalkMinutes", "abc"), null), "settings: not a number -> refused");
		check(refused(setting("AmbientTalkMinutes", "NaN"), null), "settings: NaN -> refused");
		check(refused(setting("ClanCrests", "maybe"), null), "settings: a boolean key, \"maybe\" -> refused");
		check(accepted(setting("ClanCrests", Boolean.FALSE)) && String.valueOf(stateValue("ClanCrests")).startsWith("false\u0000"), "settings: ClanCrests = false");
		check(refused(setting("PkPlayers", "all"), null), "settings: PkPlayers \"all\" -> refused");
		check(accepted(setting("PkPlayers", "Grudge")) && String.valueOf(stateValue("PkPlayers")).startsWith("grudge\u0000"), "settings: PkPlayers Grudge -> grudge");
		check(refused(setting("ChatLaneJobs", "a\nb"), null), "settings: a line break -> refused");
		check(accepted(setting("ChatLaneJobs", "")) && String.valueOf(stateValue("ChatLaneJobs")).startsWith("\u0000"), "settings: ChatLaneJobs empty (legal) -> ok");
		check(refused(setting("AmbientTalkMinutes", null), null), "settings: no value -> refused");
		check(accepted(setting("ChatTranslitToLatin", Boolean.FALSE)) && String.valueOf(stateValue("ChatTranslitToLatin")).startsWith("false\u0000"), "settings: ChatTranslitToLatin = false written and shown");
		check(accepted(setting("ChatTranslitToLatin", "true")) && String.valueOf(stateValue("ChatTranslitToLatin")).startsWith("true\u0000"), "settings: ChatTranslitToLatin = true again");
		check(refused(setting("ChatTranslitToLatin", "maybe"), null), "settings: ChatTranslitToLatin \"maybe\" -> refused");
		if (templateKeys().contains(GM_SHOP))
		{
			check(accepted(setting("gmshop", "false")) && String.valueOf(stateValue(GM_SHOP)).startsWith("false\u0000"), "settings: GmShop = false (the switch off) written and shown");
			check(accepted(setting(GM_SHOP, Boolean.TRUE)) && String.valueOf(stateValue(GM_SHOP)).startsWith("true\u0000"), "settings: GmShop = true again");
		}
		else
		{
			System.out.println("note GmShop is not in AiLife.DEFAULT_CONFIG yet - its write is not tried");
		}
		check(refused(setting(GM_SHOP, "maybe"), null), "settings: GmShop \"maybe\" -> refused");
		adr0038();
		signsOutings();
		mobInfo();
		final String after = Files.readString(AiConsole.LIFE_INI, StandardCharsets.UTF_8);
		check(Pattern.compile("(?m)^MapPort = 8787\\r?$").matcher(after).find(), "settings: MapPort stays 8787 in life.ini");
	}

	/** The three values of the core AiMobInfo writes: {level, marks, window}. */
	static List<Boolean> coreMobInfo()
	{
		return List.of(NpcConfig.SHOW_NPC_LEVEL, NpcConfig.SHOW_NPC_AGGRESSION, NpcConfig.ALT_GAME_VIEWNPC);
	}

	/** Owner 25.12: SignsDungeons, Festival - on by default, on the tab server, applied at once (AiSignsDungeon.on, AiFestival.on). */
	static void signsOutings()
	{
		for (String key : List.of("SignsDungeons", "Festival"))
		{
			check((AiConsole.SETTINGS.get(key) == AiConsole.Kind.BOOL) && "server".equals(AiConsole.TABS.get(key)) && String.valueOf(stateValue(key)).startsWith("true\u0000"), "outings: " + key + " is a BOOL key of the tab server, true by default");
			check(refused(setting(key, "maybe"), null), "outings: " + key + " \"maybe\" -> refused");
		}
		check(AiSignsDungeon.on() && AiFestival.on(), "outings: both keys are read as true");
		check(accepted(setting("SignsDungeons", "false")) && !AiSignsDungeon.on() && AiFestival.on(), "outings: SignsDungeons = false - the dungeons off, the festival stays");
		check(accepted(setting("Festival", "false")) && !AiFestival.on(), "outings: Festival = false - off");
		check(accepted(setting("SignsDungeons", "true")) && AiSignsDungeon.on() && !AiFestival.on(), "outings: SignsDungeons = true - on again, the festival stays off");
		check(accepted(setting("Festival", "true")) && AiFestival.on(), "outings: Festival = true - on again");
		epics();
		buffer();
	}

	/** ADR-1002 (owner 28.12): EpicsLevel80 - on by default, on the tab server; the levels of the minor epics and their retinue by it. */
	static void epics()
	{
		final String key = "EpicsLevel80";
		check((AiConsole.SETTINGS.get(key) == AiConsole.Kind.BOOL) && "server".equals(AiConsole.TABS.get(key)) && String.valueOf(stateValue(key)).startsWith("true\u0000"), "epics: " + key + " is a BOOL key of the tab server, true by default");
		check(refused(setting(key, "maybe"), null), "epics: \"maybe\" -> refused");
		check(AiLife.epicsLevel80(), "epics: read as true");
		check(accepted(setting(key, "false")) && !AiLife.epicsLevel80(), "epics: false - their own levels");
		check(accepted(setting(key, "true")) && AiLife.epicsLevel80(), "epics: true - on again");
		check(AiEpicLevels.OWN.size() == 23, "epics: 23 NPC - four bosses and their retinue (" + AiEpicLevels.OWN.size() + ")");
		check((AiEpicLevels.level(29001, true) == 80) && (AiEpicLevels.level(29001, false) == 40), "epics: Queen Ant - 80 while on, 40 while off");
		check((AiEpicLevels.level(29022, false) == 60) && (AiEpicLevels.level(29027, false) == 57) && (AiEpicLevels.level(29027, true) == 80), "epics: Zaken 60 and his zombie 57 while off; the guard is 80 while on too");
		check((AiEpicLevels.level(29019, true) == -1) && (AiEpicLevels.level(1, false) == -1), "epics: another NPC is not touched");
		check(AiEpicLevels.due(null, true) && AiEpicLevels.due(null, false) && AiEpicLevels.due(Boolean.TRUE, false) && !AiEpicLevels.due(Boolean.TRUE, true) && !AiEpicLevels.due(Boolean.FALSE, false), "epics: the templates are changed at the start and when the switch changes, not on every reading");
	}

	/** ADR-1004 (owner 28.12): NpcBuffer - off by default, Buffs2Hours - on by default, both on the tab server. */
	static void buffer()
	{
		check((AiConsole.SETTINGS.get("NpcBuffer") == AiConsole.Kind.BOOL) && "server".equals(AiConsole.TABS.get("NpcBuffer")) && String.valueOf(stateValue("NpcBuffer")).startsWith("false\u0000"), "buffer: NpcBuffer is a BOOL key of the tab server, false in the template");
		check((AiConsole.SETTINGS.get("Buffs2Hours") == AiConsole.Kind.BOOL) && "server".equals(AiConsole.TABS.get("Buffs2Hours")) && String.valueOf(stateValue("Buffs2Hours")).startsWith("true\u0000"), "buffer: Buffs2Hours is a BOOL key of the tab server, true in the template");
		check(!AiLife.npcBuffer() && AiLife.buffs2Hours(), "buffer: read as off / 2 hours");
		check(accepted(setting("NpcBuffer", "true")) && AiLife.npcBuffer(), "buffer: NpcBuffer = true - the buffer is on");
		check(accepted(setting("NpcBuffer", "false")) && !AiLife.npcBuffer(), "buffer: off again");
		check(accepted(setting("Buffs2Hours", "false")) && !AiLife.buffs2Hours(), "buffer: Buffs2Hours = false - the official times");
		check(accepted(setting("Buffs2Hours", "true")) && AiLife.buffs2Hours(), "buffer: 2 hours again");
		check(refused(setting("NpcBuffer", "maybe"), null) && refused(setting("Buffs2Hours", "maybe"), null), "buffer: \"maybe\" -> refused");
	}

	/** ADR-0108 (owner quiz 24.12, round 3): PartyPairs, ShowMobLevel, ShowMobAggro, MobDropInfo - on by default, applied at once, false = the core's own value. */
	static void mobInfo() throws Exception
	{
		for (String key : List.of("PartyPairs", "ShowMobLevel", "ShowMobAggro", "MobDropInfo"))
		{
			check((AiConsole.SETTINGS.get(key) == AiConsole.Kind.BOOL) && String.valueOf(stateValue(key)).startsWith("true\u0000"), "ADR-0108 round 3: " + key + " is a BOOL key, true by default");
			check(refused(setting(key, "maybe"), null), "ADR-0108 round 3: " + key + " \"maybe\" -> refused");
		}
		check(AiLife.partyPairs() && AiLife.showMobLevel() && AiLife.showMobAggro() && AiLife.mobDropInfo(), "ADR-0108 round 3: the four keys are read as true");
		check(coreMobInfo().equals(List.of(true, true, true)), "ADR-0108 round 3: the core shows the level, the marks and the window: " + coreMobInfo());
		check(accepted(setting("PartyPairs", "false")) && !AiLife.partyPairs() && coreMobInfo().equals(List.of(true, true, true)), "ADR-0108 round 3: PartyPairs = false - read, the core's values stay");
		check(accepted(setting("ShowMobLevel", "false")) && !AiLife.showMobLevel() && coreMobInfo().equals(List.of(false, true, true)), "ADR-0108 round 3: ShowMobLevel = false - only the level goes: " + coreMobInfo());
		check(accepted(setting("ShowMobAggro", "false")) && !AiLife.showMobAggro() && coreMobInfo().equals(List.of(false, false, true)), "ADR-0108 round 3: ShowMobAggro = false - the marks go: " + coreMobInfo());
		check(accepted(setting("MobDropInfo", "false")) && !AiLife.mobDropInfo() && coreMobInfo().equals(List.of(false, false, false)), "ADR-0108 round 3: MobDropInfo = false - the window goes: " + coreMobInfo());
		// NPC.ini of the core with True: a key that is false leaves the core's own value.
		final Field core = AiMobInfo.class.getDeclaredField("_core");
		core.setAccessible(true);
		final Object was = core.get(null);
		core.set(null, new boolean[]
		{
			true,
			false,
			true
		});
		AiMobInfo.plug(false, false, false);
		check(coreMobInfo().equals(List.of(true, false, true)), "ADR-0108 round 3: false = as NPC.ini of the core says: " + coreMobInfo());
		core.set(null, was);
		for (String key : List.of("PartyPairs", "ShowMobLevel", "ShowMobAggro", "MobDropInfo"))
		{
			check(accepted(setting(key, "true")), "ADR-0108 round 3: " + key + " = true again");
		}
		check(AiLife.partyPairs() && coreMobInfo().equals(List.of(true, true, true)), "ADR-0108 round 3: everything on again: " + coreMobInfo());
		// ADR-0117 (owner 25.12): MobChaseRange - 10000 by default, put over the core's own chase check at once; 0 - as NPC.ini says.
		check((AiConsole.SETTINGS.get("MobChaseRange") == AiConsole.Kind.NUMBER) && String.valueOf(stateValue("MobChaseRange")).startsWith("10000\u0000"), "ADR-0117: MobChaseRange is a NUMBER key, 10000 by default");
		check((AiLife.mobChaseRange() == 10_000) && NpcConfig.AGGRO_DISTANCE_CHECK_ENABLED && (NpcConfig.AGGRO_DISTANCE_CHECK_RANGE == 10_000) && NpcConfig.AGGRO_DISTANCE_CHECK_RESTORE_LIFE, "ADR-0117: the core's check is on at 10000 with the heal");
		check(accepted(setting("MobChaseRange", "6000")) && (AiLife.mobChaseRange() == 6000) && (NpcConfig.AGGRO_DISTANCE_CHECK_RANGE == 6000), "ADR-0117: MobChaseRange = 6000 - applied at once");
		final Field chase = AiMobInfo.class.getDeclaredField("_coreChase");
		chase.setAccessible(true);
		final int[] own = (int[]) chase.get(null);
		check(accepted(setting("MobChaseRange", "0")) && (AiLife.mobChaseRange() == 0) && (NpcConfig.AGGRO_DISTANCE_CHECK_ENABLED == (own[0] == 1)) && (NpcConfig.AGGRO_DISTANCE_CHECK_RANGE == own[1]), "ADR-0117: MobChaseRange = 0 - the core's own values are back");
		check(accepted(setting("MobChaseRange", "10000")) && (NpcConfig.AGGRO_DISTANCE_CHECK_RANGE == 10_000) && NpcConfig.AGGRO_DISTANCE_CHECK_ENABLED, "ADR-0117: MobChaseRange = 10000 again");
	}

	/** ADR-0038: the four keys - in the template with units, appended to an old life.ini, applied at once, 0 / false are values. */
	static void adr0038() throws Exception
	{
		final Map<String, String> wanted = new java.util.LinkedHashMap<>();
		wanted.put("TranslitToCyrillic", "True");
		wanted.put("CompanionSwearing", "True");
		wanted.put("BanterMinMinutes", "3");
		wanted.put("BanterMaxMinutes", "6");
		final Field f = AiLife.class.getDeclaredField("DEFAULT_CONFIG");
		f.setAccessible(true);
		final String template = (String) f.get(null);
		for (Map.Entry<String, String> e : wanted.entrySet())
		{
			check(Pattern.compile("(?m)^" + e.getKey() + " = " + e.getValue() + "\\r?$").matcher(template).find(), "ADR-0038 template: " + e.getKey() + " = " + e.getValue());
			check(AiConsole.canonical(e.getKey().toLowerCase(Locale.ROOT)).equals(e.getKey()), "ADR-0038 white list: " + e.getKey());
		}
		check(AiConsole.SETTINGS.get("TranslitToCyrillic") == AiConsole.Kind.BOOL && AiConsole.SETTINGS.get("CompanionSwearing") == AiConsole.Kind.BOOL && AiConsole.SETTINGS.get("BanterMinMinutes") == AiConsole.Kind.NUMBER && AiConsole.SETTINGS.get("BanterMaxMinutes") == AiConsole.Kind.NUMBER, "ADR-0038 white list: two booleans, two numbers");
		check(template.contains("(True / False, default True)") && template.contains("(minutes, default 3 and 6)") && template.contains("BanterMaxMinutes = 0 - no banter"), "ADR-0038 template: the units and defaults in the comments");
		// An old life.ini without the four keys: any write appends them with their comments.
		final String old = template.substring(0, template.indexOf("# ADR-0038"));
		Files.writeString(AiConsole.LIFE_INI, old, StandardCharsets.UTF_8);
		check(accepted(setting("AmbientTalkMinutes", "6")), "ADR-0038: a write into an old life.ini -> ok");
		final String grown = Files.readString(AiConsole.LIFE_INI, StandardCharsets.UTF_8);
		for (Map.Entry<String, String> e : wanted.entrySet())
		{
			check(Pattern.compile("(?m)^" + e.getKey() + " = " + e.getValue() + "\\r?$").matcher(grown).find(), "ADR-0038: the old life.ini got " + e.getKey() + " = " + e.getValue());
		}
		check(grown.contains("# ADR-0038: a live player's Russian written in Latin letters"), "ADR-0038: the old life.ini got the comments too");
		final String[] min = String.valueOf(stateValue("BanterMinMinutes")).split("\u0000");
		final String[] max = String.valueOf(stateValue("BanterMaxMinutes")).split("\u0000");
		check((min.length == 2) && min[0].equals("3") && min[1].contains("minutes") && (max.length == 2) && max[1].equals(min[1]), "ADR-0038: the state shows the banter keys with the shared comment");
		// Applied at once (AiLife reads the file again after a write).
		final String line = "privet kak dela";
		check(accepted(setting("TranslitToCyrillic", Boolean.FALSE)) && String.valueOf(stateValue("TranslitToCyrillic")).startsWith("false\u0000"), "ADR-0038: TranslitToCyrillic = false written");
		check(AiTranslit.read(line, w -> false).equals(line), "ADR-0038: translit off - the line reaches the model as written");
		check(accepted(setting("TranslitToCyrillic", "true")) && !AiTranslit.read(line, w -> false).equals(line), "ADR-0038: translit on again - Cyrillic (" + AiTranslit.read(line, w -> false) + ")");
		check(accepted(setting("CompanionSwearing", "false")) && !AiTemper.swearing(), "ADR-0038: CompanionSwearing = false - applied");
		check(accepted(setting("CompanionSwearing", "true")) && AiTemper.swearing(), "ADR-0038: CompanionSwearing = true - applied");
		check(accepted(setting("BanterMaxMinutes", "0")) && String.valueOf(stateValue("BanterMaxMinutes")).startsWith("0\u0000"), "ADR-0038: BanterMaxMinutes = 0 (banter off, zero is legal)");
		check(accepted(setting("BanterMinMinutes", "0")) && String.valueOf(stateValue("BanterMinMinutes")).startsWith("0\u0000"), "ADR-0038: BanterMinMinutes = 0 is a value");
		check(refused(setting("BanterMinMinutes", "-1"), null) && refused(setting("CompanionSwearing", "maybe"), null), "ADR-0038: -1 minutes / \"maybe\" - refused");
		// Corruption: the value of a key is the file's, not the default - True in the file read as true, False as false.
		Files.writeString(AiConsole.LIFE_INI, old + "TranslitToCyrillic = False\r\n", StandardCharsets.UTF_8);
		check(accepted(setting("CompanionSwearing", "true")) && AiTranslit.read(line, w -> false).equals(line), "ADR-0038 corruption: \"False\" in the file keeps translit off (the default is not put over it)");
		check(accepted(setting("TranslitToCyrillic", "true")) && accepted(setting("BanterMinMinutes", "3")) && accepted(setting("BanterMaxMinutes", "6")), "ADR-0038: the defaults back for the rest of the test");
	}

	// ---------------------------------------------------------------- modes, release, bodies

	static void modes() throws Exception
	{
		final String on = post(AiConsole.MODES, obj("powers", true));
		check(accepted(on) && AiCompanion.powers(), "modes: powers on -> " + on);
		check(Files.isRegularFile(AiPowers.journalFile) && Files.readString(AiPowers.journalFile, StandardCharsets.UTF_8).contains("owner browser") && Files.readString(AiPowers.journalFile, StandardCharsets.UTF_8).contains("powers ON"), "modes: a line in the journal of powers");
		check(refused(post(AiConsole.MODES, obj("cloud", true)), null) && AiCompanion.powers(), "modes: the cloud is not a mode any more");
		check(accepted(post(AiConsole.MODES, obj("powers", false))) && !AiCompanion.powers(), "modes: powers off");
		// The list of the bots: a marked name without a bot stays visible and can be taken off; "everybody back".
		AiModels.set("Gone", true);
		final Object list = parse(post(AiConsole.BOTS, obj()));
		check((AiData.getInt(list, "clouds") == 1) && (AiData.getList(list, "bots").size() == 1) && "Gone".equals(AiData.getString(AiData.getList(list, "bots").get(0), "name", "")) && Boolean.TRUE.equals(AiData.get(AiData.getList(list, "bots").get(0), "cloud")), "bots: a marked bot that is gone is shown -> " + list);
		check(accepted(post(AiConsole.BOTS_SET, obj("name", "Gone", "cloud", false))) && !AiModels.cloud("Gone"), "bots: and taken off");
		AiModels.set("One", true);
		AiModels.set("Two", true);
		check(accepted(post(AiConsole.BOTS_SET, obj("all", false))) && !AiModels.cloud("One") && !AiModels.cloud("Two"), "bots: everybody back to the local model");
		check(refused(post(AiConsole.BOTS_SET, obj("all", true)), null), "bots: \"everybody to the cloud\" - refused");
		check(Files.readString(AiPowers.journalFile, StandardCharsets.UTF_8).contains("powers OFF"), "modes: the journal has the off line");
		check(refused(post(AiConsole.MODES, obj()), null), "modes: nothing named -> refused");
		check(refused(post(AiConsole.MODES, obj("powers", "true")), null) && !AiCompanion.powers(), "modes: \"true\" as a string -> refused, nothing changed");
		check(refused(post(AiConsole.MODES, List.of()), AiConsole.ERR_NOT_OBJECT), "modes: a list body -> refused");
	}

	static void releaseAndBodies()
	{
		check(refused(post(AiConsole.RELEASE, obj("name", "Nobody")), null), "release: a name that does not serve -> refused");
		check(refused(post(AiConsole.RELEASE, obj()), null), "release: no name -> refused");
		check(refused(post(AiConsole.RELEASE, null), AiConsole.ERR_NOT_OBJECT), "release: no body -> refused");
		// The animated NPCs (no live NPC here: only the refusals of the page's request).
		check(refused(post(AiConsole.PUPPETS_RELEASE, null), AiConsole.ERR_NOT_OBJECT), "puppets release: no body -> refused");
		check(refused(post(AiConsole.PUPPETS_RELEASE, obj("name", "Gremlin")), null), "puppets release: no owner -> refused");
		check(refused(post(AiConsole.PUPPETS_RELEASE, obj("owner", "Hozyain", "name", 5)), null), "puppets release: a name not a string -> refused");
		final String none = post(AiConsole.PUPPETS_RELEASE, obj("owner", "Hozyain"));
		check(refused(none, null) && none.contains("нет оживлённых"), "puppets release: no name, nobody animated -> refused " + none);
		final String one = post(AiConsole.PUPPETS_RELEASE, obj("owner", "Hozyain", "name", "Gremlin"));
		check(refused(one, null) && one.contains("не служит"), "puppets release: a name that does not serve -> refused " + one);
		check(refused(post(AiConsole.SETTINGS_PATH, null), AiConsole.ERR_NOT_OBJECT), "settings: no body -> refused");
		check(refused(post(AiConsole.CLOUD_TEST, null), AiConsole.ERR_NOT_OBJECT), "test: no body -> refused");
	}

	// ---------------------------------------------------------------- T2: the goods of the Luxury Shop

	/** AiTraders.FILE, relative: the run folder of the harness (never server\). */
	static final Path TRADERS_FILE = Path.of("data", "aibots", "traders.json");

	static String trader(Object... kv)
	{
		return post(AiConsole.TRADERS_PATH, obj(kv));
	}

	/** The good of the block traders in an answer (a done POST or the state), {@code null} - not listed. */
	static Object goodIn(Object block, int id)
	{
		for (Object g : AiData.getList(block, "goods"))
		{
			if (Double.valueOf(id).equals(AiData.get(g, "id")))
			{
				return g;
			}
		}
		return null;
	}

	static Object answerGood(String answer, int id)
	{
		return goodIn(AiData.get(parse(answer), "traders"), id);
	}

	static Object stateGood(int id)
	{
		return goodIn(AiData.get(parse(stateText()), "traders"), id);
	}

	/** The good of traders.json on the disk, {@code null} - not in the file. */
	static Object fileGood(int id) throws Exception
	{
		final Object root = parse(Files.readString(TRADERS_FILE, StandardCharsets.UTF_8));
		for (Object t : AiData.getList(root, "traders"))
		{
			for (Object g : AiData.getList(t, "goods"))
			{
				if (Double.valueOf(id).equals(AiData.get(g, "id")))
				{
					return g;
				}
			}
		}
		return null;
	}

	/** The GM shop as life.ini of the run folder says: the "applied" state set first - no sync of the world, no thread pool. */
	static void gmShop(boolean open)
	{
		AiGmShop.applied(open);
		AiLife.setValue("GmShop", open ? "true" : "false");
	}

	static boolean refusedWith(String answer, String error)
	{
		return refused(answer, error) && !((Map<?, ?>) parse(answer)).containsKey("traders");
	}

	static void traders() throws Exception
	{
		final String where = TRADERS_FILE.toAbsolutePath().toString().toLowerCase(Locale.ROOT);
		check(!where.contains("\\server\\game\\") && !where.contains("/server/game/"), "traders: traders.json is in the run folder, not in server\\ (" + where + ")");
		final int mana = AiTraders.DEFAULT_IDS[0];
		final int crystal = AiTraders.DEFAULT_IDS[3];
		final int ref = AiTraders.ref(crystal);
		check(ref > 0, "traders: the default " + crystal + " has a reference price (" + ref + ")");
		gmShop(true);

		// on / off: a JSON number or a text of digits; the answer carries the new block; the file follows.
		String a = trader("op", "off", "id", (double) mana);
		check(accepted(a) && Boolean.FALSE.equals(AiData.get(answerGood(a, mana), "on")) && (AiData.get(parse(a), "error") == null), "traders off: done, the answer has the new block (on false) -> " + a);
		check(Boolean.FALSE.equals(AiData.get(fileGood(mana), "on")) && Boolean.FALSE.equals(AiData.get(stateGood(mana), "on")), "traders off: traders.json and the state say off");
		a = trader("op", "on", "id", " " + mana + " ");
		check(accepted(a) && Boolean.TRUE.equals(AiData.get(answerGood(a, mana), "on")) && Boolean.TRUE.equals(AiData.get(fileGood(mana), "on")), "traders on: done with the id as a text of digits");

		// price: done at the reference price and above; the refusals of AiTraders in its own words; nothing written on a refusal.
		a = trader("op", "price", "id", (double) crystal, "price", (double) (ref * 2));
		check(accepted(a) && Double.valueOf(ref * 2).equals(AiData.get(answerGood(a, crystal), "price")) && Double.valueOf(ref * 2).equals(AiData.get(fileGood(crystal), "price")), "traders price: " + (ref * 2) + " done, in the answer and in the file");
		check(accepted(trader("op", "price", "id", (double) crystal, "price", String.valueOf(ref))) && Double.valueOf(ref).equals(AiData.get(stateGood(crystal), "price")), "traders price: equal to the reference price (" + ref + ", as a text) - done");
		final String file = Files.readString(TRADERS_FILE, StandardCharsets.UTF_8);
		a = trader("op", "price", "id", (double) crystal, "price", (double) (ref - 1));
		check(refusedWith(a, AiTraders.badPrice(crystal, ref - 1)) && a.contains("below the reference price"), "traders price: below the reference price -> refused by AiTraders, its text -> " + a);
		check(refusedWith(trader("op", "price", "id", (double) crystal, "price", 0.0), AiTraders.badPrice(crystal, 0)), "traders price: 0 -> refused (nothing is given away)");
		check(refusedWith(trader("op", "price", "id", (double) crystal, "price", -5.0), AiTraders.badPrice(crystal, -5)), "traders price: -5 -> refused");
		for (Object junk : new Object[]
		{
			"12abc",
			"12.5",
			12.5,
			Boolean.TRUE,
			1e12,
			"99999999999",
			"",
			null,
			Double.NaN,
			List.of(5.0)
		})
		{
			check(refusedWith(trader("op", "price", "id", (double) crystal, "price", junk), AiConsoleTraders.ERR_PRICE), "traders price: garbage " + junk + " -> refused without an exception");
		}
		check(refusedWith(trader("op", "price", "id", (double) crystal), AiConsoleTraders.ERR_PRICE), "traders price: no price -> refused");
		check(file.equals(Files.readString(TRADERS_FILE, StandardCharsets.UTF_8)) && Double.valueOf(ref).equals(AiData.get(stateGood(crystal), "price")), "traders price: the refusals changed neither the file nor the state");

		// auto: back to the auto price.
		a = trader("op", "auto", "id", (double) crystal);
		check(accepted(a) && (AiData.get(answerGood(a, crystal), "price") == null) && !((Map<?, ?>) fileGood(crystal)).containsKey("price"), "traders auto: done, price null, no price in the file");

		// ids and actions: garbage, unknown.
		for (Object junk : new Object[]
		{
			"abc",
			1.5,
			1e12,
			"",
			null,
			Boolean.FALSE
		})
		{
			check(refusedWith(trader("op", "on", "id", junk), AiConsoleTraders.ERR_ID), "traders: id garbage " + junk + " -> refused");
		}
		for (Object junk : new Object[]
		{
			null,
			"delete",
			"ON",
			5.0,
			""
		})
		{
			check(refusedWith(trader("op", junk, "id", (double) mana), AiConsoleTraders.ERR_OP), "traders: op " + junk + " -> refused");
		}
		check(refusedWith(post(AiConsole.TRADERS_PATH, null), AiConsole.ERR_NOT_OBJECT) && refusedWith(post(AiConsole.TRADERS_PATH, List.of()), AiConsole.ERR_NOT_OBJECT) && refusedWith(post(AiConsole.TRADERS_PATH, "text"), AiConsole.ERR_NOT_OBJECT), "traders: a body not an object -> refused");
		int unknown = 999_999;
		while (AiKb.getItem(unknown) != null)
		{
			unknown++;
		}
		final String notListed = "Item " + unknown + " is not in the list.";
		for (String op : List.of("on", "off", "auto", "remove"))
		{
			check(refusedWith(trader("op", op, "id", (double) unknown), notListed), "traders " + op + ": an id not in the list -> refused (" + notListed + ")");
		}
		check(refusedWith(trader("op", "price", "id", (double) unknown, "price", 5000.0), notListed), "traders price: an id not in the list -> refused");
		check(refusedWith(trader("op", "add", "id", (double) unknown), "There is no item " + unknown + " in the item base."), "traders add: an id not in the item base -> refused");
		check(refusedWith(trader("op", "add", "id", 57.0), "Adena is not a good."), "traders add: adena -> refused");
		check(refusedWith(trader("op", "add", "id", (double) mana), "Item " + mana + " is in the list already."), "traders add: added twice -> refused");

		// add: an item of the KB with a reference price (auto), one without (only with a price of its own).
		int withRef = -1;
		int withoutRef = -1;
		final Set<Integer> defaults = new LinkedHashSet<>();
		for (int id : AiTraders.DEFAULT_IDS)
		{
			defaults.add(id);
		}
		for (int id = 1; (id < 20_000) && ((withRef < 0) || (withoutRef < 0)); id++)
		{
			if ((id == 57) || defaults.contains(id) || (AiKb.getItem(id) == null))
			{
				continue;
			}
			if ((withRef < 0) && (AiTraders.ref(id) > 0))
			{
				withRef = id;
			}
			else if ((withoutRef < 0) && (AiTraders.ref(id) < 0))
			{
				withoutRef = id;
			}
		}
		check(withRef > 0, "traders add: the KB has an item with a reference price outside the defaults (" + withRef + ")");
		if (withRef > 0)
		{
			final int r = AiTraders.ref(withRef);
			check(refusedWith(trader("op", "add", "id", (double) withRef, "price", (double) (r - 1)), AiTraders.badPrice(withRef, r - 1)), "traders add " + withRef + ": a price below the reference one -> refused");
			check(refusedWith(trader("op", "add", "id", (double) withRef, "price", "-1"), AiTraders.badPrice(withRef, -1)), "traders add " + withRef + ": a given -1 is a refused price, not the auto one");
			check(refusedWith(trader("op", "add", "id", (double) withRef, "price", "x9"), AiConsoleTraders.ERR_PRICE), "traders add " + withRef + ": a garbage price -> refused");
			check(stateGood(withRef) == null, "traders add " + withRef + ": the refusals added nothing");
			a = trader("op", "add", "id", String.valueOf(withRef), "price", "");
			check(accepted(a) && Boolean.TRUE.equals(AiData.get(answerGood(a, withRef), "on")) && (AiData.get(answerGood(a, withRef), "price") == null) && (fileGood(withRef) != null), "traders add " + withRef + ": no price -> added, on, the auto price, in the file");
			check(refusedWith(trader("op", "add", "id", (double) withRef), "Item " + withRef + " is in the list already."), "traders add " + withRef + ": the second time -> refused");
			a = trader("op", "remove", "id", (double) withRef);
			check(accepted(a) && (answerGood(a, withRef) == null) && (fileGood(withRef) == null), "traders remove " + withRef + ": gone from the answer and the file");
			check(refusedWith(trader("op", "remove", "id", (double) withRef), "Item " + withRef + " is not in the list."), "traders remove " + withRef + ": the second time -> refused");
		}
		check(withoutRef > 0, "traders add: the KB has an item without a reference price (" + withoutRef + ")");
		if (withoutRef > 0)
		{
			check(refusedWith(trader("op", "add", "id", (double) withoutRef), "Item " + withoutRef + " has no reference price - give it a price of its own."), "traders add " + withoutRef + ": no reference price, no price -> refused");
			a = trader("op", "add", "id", (double) withoutRef, "price", 777.0);
			check(accepted(a) && Double.valueOf(777).equals(AiData.get(answerGood(a, withoutRef), "price")) && Double.valueOf(-1).equals(AiData.get(answerGood(a, withoutRef), "ref")), "traders add " + withoutRef + ": a price of its own -> added (ref -1)");
			check(refusedWith(trader("op", "auto", "id", (double) withoutRef), "Item " + withoutRef + " has no reference price - it needs a price of its own."), "traders auto " + withoutRef + ": no reference price -> refused");
			check(accepted(trader("op", "remove", "id", (double) withoutRef)), "traders remove " + withoutRef + ": done");
		}

		// The GM shop closed: the goods are sold - live is the auto price of an on good, -1 of an off one.
		gmShop(false);
		check(accepted(trader("op", "off", "id", (double) mana)), "traders: the GM shop closed, Mana Potion off");
		final Object closed = AiData.get(parse(stateText()), "traders");
		check(Boolean.TRUE.equals(AiData.get(closed, "open")), "traders: the GM shop closed - open true");
		check(Double.valueOf(-1).equals(AiData.get(goodIn(closed, mana), "live")), "traders: the GM shop closed - an off good is not sold (live -1)");
		check(Double.valueOf(AiTraders.auto(crystal, ref, 25)).equals(AiData.get(goodIn(closed, crystal), "live")) && Double.valueOf(AiTraders.auto(crystal, ref, 25)).equals(AiData.get(goodIn(closed, crystal), "auto")) && (AiTraders.auto(crystal, ref, 25) == AiTraders.auto(ref, 1)), "traders: the GM shop closed - an on good at the auto price, a crystal without the rate (" + AiTraders.auto(crystal, ref, 25) + ")");
		check(accepted(trader("op", "on", "id", (double) mana)), "traders: Mana Potion on again");
		gmShop(true);
		check(Boolean.FALSE.equals(AiData.get(AiData.get(parse(stateText()), "traders"), "open")), "traders: the GM shop open again - open false");

		// The key of the cloud is in no answer of the path and not in the state.
		final String tail = CANARY.substring(CANARY.length() - 4);
		check(accepted(post(AiConsole.CLOUD_KEY, obj("key", CANARY))), "traders: a key saved for the check");
		final String withKey = trader("op", "off", "id", (double) crystal) + trader("op", "on", "id", (double) crystal) + trader("op", "price", "id", (double) crystal, "price", 1.0) + stateText();
		check(!withKey.contains(CANARY) && !withKey.contains(tail), "traders: the answers and the state have nothing of the key");
		check(accepted(post(AiConsole.CLOUD_KEY, obj("clear", true))), "traders: the key cleared");
	}
}
