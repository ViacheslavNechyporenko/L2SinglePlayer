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
 * <li>ADR-2003 (owner quiz 26.12): POST /api/ai/world/stop, /restart, /cancel and the part "world" of the state on a model of the core's
 * countdown thread (FakeWorld): the core is never asked to start while a countdown thread lives; the body reads the fields of the real
 * class Shutdown. Nothing is ever stopped here: the real start, cancel and player list are not called. The review of 26.12: a saving that
 * broke off (phase "broken"), two countdown threads at once, a start and a cancel the core did not do, one action at a time without a
 * queue, the JVM going out under a countdown of ours; no file of the module ends the JVM itself.</li>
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
		AiConsoleWorld.SOURCE = WORLD; // ADR-2003: nothing real is counted down here.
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
		worldActions();
		worldReview();
		worldBusy();
		worldState();
		worldSources(src);
		worldCore();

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
			if (!path.equals(AiConsole.TRADERS_PATH) && !path.equals(AiConsole.SIGNS_OPEN_PATH) && !path.equals(AiConsole.SIGNS_NEXT_PATH) && !path.equals(AiConsole.CRYSTALS_RELOAD_PATH) && !path.equals(AiConsole.CRYSTALS_LIST_PATH) && !path.equals(AiConsole.CRYSTALS_SAVE_PATH) && !WORLD_PATHS.contains(path)) // ADR-0101: the reload button is settings.js's; ADR-0103: the list and the save are crystals.js's; ADR-2003: the world is stopped by the launcher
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
		for (String part : List.of("cloud", "modes", "companions", "puppets", "banter", "voice", "local", "settings", "traders", "signs", "world"))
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
		WORLD_PATHS.forEach(path -> bodies.put(path, obj())); // ADR-2003: the countdown of the core.
		final int callsBefore = WORLD.begins + WORLD.aborts + WORLD.waits;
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
		check((WORLD.begins + WORLD.aborts + WORLD.waits) == callsBefore, "only POST: the core was not asked to stop, restart or cancel by a GET");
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

	// ---------------------------------------------------------------- ADR-2003: the world stopped, restarted, the countdown cancelled

	static final Set<String> WORLD_PATHS = Set.of("/api/ai/world/stop", "/api/ai/world/restart", "/api/ai/world/cancel");
	static final String HOME = "D:\\Мир \"L2\"\\server\\game";

	/** The countdown thread of the core as a model: alive or not, what it does, the seconds, whose it is; every call is counted. */
	static final class FakeWorld implements AiConsoleWorld.Source
	{
		// The thread.
		boolean alive;
		boolean ours;
		AiConsoleWorld.Mode mode;
		int left;
		/** One more countdown thread lives beside it (a double start of the server window). */
		boolean second;
		/** The core is through with counting. */
		boolean finished;
		/** What the core does instead of the asked start / cancel. */
		Runnable onBegin;
		Runnable onAbort;
		// The rest of the world.
		String blind;
		boolean exiting;
		int players;
		/** A cancelled thread ends within the wait. */
		boolean ends = true;
		/** What happens while a request waits (somebody else's hand). */
		Runnable meanwhile;
		Throwable stateFails;
		Throwable callFails;
		// The calls since clear().
		int begins;
		int aborts;
		int waits;
		int seconds;
		boolean restart;
		long waitMs;
		// Of all the scenarios.
		int allBegins;
		int allAborts;
		/** begin() while the thread lives: the one thing that must never happen. */
		int overLive;
		/** abort() without a running countdown. */
		int idleAborts;

		void clear()
		{
			alive = false;
			ours = false;
			mode = null;
			left = 0;
			second = false;
			finished = false;
			onBegin = null;
			onAbort = null;
			blind = null;
			exiting = false;
			players = 0;
			ends = true;
			meanwhile = null;
			stateFails = null;
			callFails = null;
			begins = 0;
			aborts = 0;
			waits = 0;
			seconds = -1;
			restart = false;
			waitMs = -1;
		}

		void thread(boolean mine, AiConsoleWorld.Mode what, int secondsLeft)
		{
			alive = true;
			ours = mine;
			mode = what;
			left = secondsLeft;
		}

		boolean calls(int b, int a, int w)
		{
			return (begins == b) && (aborts == a) && (waits == w);
		}

		@Override
		public AiConsoleWorld.Countdown countdown()
		{
			FakeSigns.raise(stateFails);
			if (blind != null)
			{
				return AiConsoleWorld.Countdown.blind(blind);
			}
			if (alive || second)
			{
				return new AiConsoleWorld.Countdown(null, true, alive && ours && !second, mode, left, finished);
			}
			return finished ? AiConsoleWorld.Countdown.BROKEN : AiConsoleWorld.Countdown.NONE;
		}

		@Override
		public int players()
		{
			return players;
		}

		@Override
		public String home()
		{
			return HOME;
		}

		@Override
		public boolean exiting()
		{
			return exiting;
		}

		@Override
		public void begin(int secondsLeft, boolean again)
		{
			FakeSigns.raise(callFails);
			begins++;
			allBegins++;
			overLive += alive || second ? 1 : 0;
			seconds = secondsLeft;
			restart = again;
			if (onBegin != null)
			{
				onBegin.run();
				return;
			}
			thread(true, again ? AiConsoleWorld.Mode.RESTART : AiConsoleWorld.Mode.STOP, secondsLeft);
		}

		@Override
		public void abort()
		{
			FakeSigns.raise(callFails);
			aborts++;
			allAborts++;
			idleAborts += alive && !finished && (mode != AiConsoleWorld.Mode.ABORT) ? 0 : 1;
			if (onAbort != null)
			{
				onAbort.run();
				return;
			}
			mode = AiConsoleWorld.Mode.ABORT;
		}

		@Override
		public void awaitEnd(long ms)
		{
			waits++;
			waitMs = ms;
			if ((alive || second) && (mode == AiConsoleWorld.Mode.ABORT) && ends)
			{
				alive = false;
				second = false;
			}
			if (meanwhile != null)
			{
				meanwhile.run();
			}
		}
	}

	static final FakeWorld WORLD = new FakeWorld();
	/** The source the server runs with (the static order: read before main puts WORLD there). */
	static final AiConsoleWorld.Source REAL_WORLD = AiConsoleWorld.SOURCE;

	/** The part "world" is this: eight fields in their order; left and players are numbers. */
	static boolean part(Object world, boolean stop, String phase, String kind, String by, int left, int players)
	{
		if (!(world instanceof Map<?, ?> m) || !m.keySet().equals(Set.of("stop", "why", "home", "phase", "kind", "by", "left", "players")))
		{
			return false;
		}
		return Boolean.valueOf(stop).equals(m.get("stop")) && (stop == (m.get("why") == null)) && HOME.equals(m.get("home")) && java.util.Objects.equals(phase, m.get("phase")) && java.util.Objects.equals(kind, m.get("kind")) && java.util.Objects.equals(by, m.get("by")) && Double.valueOf(left).equals(m.get("left")) && Double.valueOf(players).equals(m.get("players"));
	}

	static Object worldOf(String answer)
	{
		return AiData.get(parse(answer), "world");
	}

	/** The answer has ok, error and world - with a refusal too. */
	static boolean shaped(String answer)
	{
		return (parse(answer) instanceof Map<?, ?> m) && m.keySet().equals(Set.of("ok", "error", "world")) && (Boolean.TRUE.equals(m.get("ok")) == (m.get("error") == null)) && (m.get("world") instanceof Map<?, ?>);
	}

	static void worldActions()
	{
		final AiConsoleWorld.Mode stop = AiConsoleWorld.Mode.STOP;
		final AiConsoleWorld.Mode restart = AiConsoleWorld.Mode.RESTART;
		final AiConsoleWorld.Mode abort = AiConsoleWorld.Mode.ABORT;
		check((AiConsoleWorld.SECONDS_PLAYERS == 30) && (AiConsoleWorld.SECONDS_EMPTY == 1) && (AiConsoleWorld.LEFT_MIN == 2) && (AiConsoleWorld.WAIT_MS == 3000), "world: 30 s with players, 1 s without, no cancel under 2 s, a wait of 3 s");
		check(Set.of(AiConsole.WORLD_STOP_PATH, AiConsole.WORLD_RESTART_PATH, AiConsole.WORLD_CANCEL_PATH).equals(WORLD_PATHS) && AiConsole.PATHS.containsAll(WORLD_PATHS), "world: the three paths are the console's");

		// The seconds by the live players, the restart flag; the same request again.
		for (boolean again : new boolean[]
		{
			false,
			true
		})
		{
			final String path = again ? AiConsole.WORLD_RESTART_PATH : AiConsole.WORLD_STOP_PATH;
			final String kind = again ? "restart" : "stop";
			WORLD.clear();
			WORLD.players = 2;
			String a = post(path, obj());
			check(accepted(a) && shaped(a) && WORLD.calls(1, 0, 0) && (WORLD.seconds == 30) && (WORLD.restart == again), "world " + kind + ": a live player - 30 s, the flag restart " + again + ": " + a);
			check(part(worldOf(a), true, "countdown", kind, "console", 30, 2), "world " + kind + ": the answer carries the countdown of the console");
			for (int i = 0; i < 4; i++)
			{
				a = post(path, obj());
				check(accepted(a) && shaped(a), "world " + kind + ": the same request again (" + (i + 2) + ") - ok");
			}
			check(WORLD.calls(1, 0, 0), "world " + kind + ": five requests - one call of the core");
			WORLD.left = 0;
			check(accepted(post(path, obj())) && WORLD.calls(1, 0, 0), "world " + kind + ": the same request while the world is saving - ok, no call");
			WORLD.clear();
			a = post(path, obj());
			check(accepted(a) && WORLD.calls(1, 0, 0) && (WORLD.seconds == 1) && (WORLD.restart == again) && part(worldOf(a), true, "countdown", kind, "console", 1, 0), "world " + kind + ": nobody in the game - 1 s: " + a);

			// The other kind of ours.
			WORLD.clear();
			WORLD.thread(true, again ? stop : restart, 20);
			a = post(path, obj());
			check(refused(a, again ? AiConsoleWorld.ERR_STOP_GOES : AiConsoleWorld.ERR_RESTART_GOES) && shaped(a) && WORLD.calls(0, 0, 0) && part(worldOf(a), true, "countdown", again ? "stop" : "restart", "console", 20, 0), "world " + kind + ": the other countdown of ours runs - refused, no call: " + a);

			// Somebody else's countdown of either kind.
			for (AiConsoleWorld.Mode foreign : List.of(stop, restart))
			{
				WORLD.clear();
				WORLD.thread(false, foreign, 100);
				a = post(path, obj());
				check(refused(a, AiConsoleWorld.ERR_FOREIGN) && shaped(a) && WORLD.calls(0, 0, 0) && part(worldOf(a), true, "countdown", foreign == restart ? "restart" : "stop", "other", 100, 0), "world " + kind + ": a " + foreign + " of the server window runs - refused, no call, by other");
			}

			// After a cancel (ours or not) the old thread still lives.
			for (boolean mine : new boolean[]
			{
				true,
				false
			})
			{
				final String whose = mine ? "ours" : "the server window's";
				WORLD.clear();
				WORLD.players = 1;
				WORLD.thread(mine, abort, 12);
				a = post(path, obj());
				check(accepted(a) && WORLD.calls(1, 0, 1) && (WORLD.waitMs == AiConsoleWorld.WAIT_MS) && (WORLD.seconds == 30) && (WORLD.restart == again), "world " + kind + ": a cancelled thread (" + whose + ") ends within the wait - one call after it");
				WORLD.clear();
				WORLD.thread(mine, abort, 12);
				WORLD.ends = false;
				a = post(path, obj());
				check(refused(a, AiConsoleWorld.ERR_CANCELLING) && shaped(a) && WORLD.calls(0, 0, 1) && part(worldOf(a), true, "cancelling", null, mine ? "console" : "other", 12, 0), "world " + kind + ": a cancelled thread (" + whose + ") does not end - refused after one wait, no call: " + a);
			}
			WORLD.clear();
			WORLD.thread(true, abort, 12);
			WORLD.meanwhile = () -> WORLD.thread(false, stop, 60);
			a = post(path, obj());
			check(refused(a, AiConsoleWorld.ERR_FOREIGN) && WORLD.calls(0, 0, 1), "world " + kind + ": the server window starts its own during the wait - refused, no call");
			WORLD.clear();
			WORLD.thread(true, abort, 12);
			WORLD.meanwhile = () -> WORLD.exiting = true;
			a = post(path, obj());
			check(refused(a, AiConsoleWorld.ERR_EXITING) && WORLD.calls(0, 0, 1), "world " + kind + ": the JVM goes out during the wait - refused, no call");

			// The JVM goes out; the core cannot be read; the body fails.
			WORLD.clear();
			WORLD.exiting = true;
			a = post(path, obj());
			check(refused(a, AiConsoleWorld.ERR_EXITING) && shaped(a) && WORLD.calls(0, 0, 0) && part(worldOf(a), true, "saving", "stop", "other", 0, 0), "world " + kind + ": the JVM goes out - refused, saving, by other: " + a);
			WORLD.clear();
			WORLD.blind = "no fields (NoSuchFieldException)";
			WORLD.players = 3;
			a = post(path, obj());
			check(refused(a, AiConsoleWorld.ERR_BLIND) && shaped(a) && WORLD.calls(0, 0, 0) && part(worldOf(a), false, null, null, null, 0, 3), "world " + kind + ": blind - refused, no call: " + a);
			for (Throwable t : List.of(new IllegalStateException("boom"), new NoClassDefFoundError("boom")))
			{
				WORLD.clear();
				WORLD.callFails = t;
				a = post(path, obj());
				check(refused(a, null) && shaped(a) && !a.contains("boom") && a.contains(t.getClass().getSimpleName()) && (WORLD.begins == 0), "world " + kind + ": the body fails - refused in words without the text of the exception: " + a);
			}

			// Any body; the seconds of a body are not taken.
			for (Object body : new Object[]
			{
				null,
				"text",
				obj("seconds", 0.0),
				obj("seconds", 600.0, "restart", !again),
				List.of(0.0)
			})
			{
				WORLD.clear();
				WORLD.players = 1;
				check(accepted(post(path, body)) && WORLD.calls(1, 0, 0) && (WORLD.seconds == 30) && (WORLD.restart == again), "world " + kind + ": the body " + body + " - not read, 30 s");
			}
			WORLD.clear();
			check(refused(AiConsole.handle(path, false, Map.of(), obj()), AiConsole.ERR_ONLY_POST) && WORLD.calls(0, 0, 0), "world " + kind + ": a GET - refused, no call");
		}

		// The cancel.
		final String cancel = AiConsole.WORLD_CANCEL_PATH;
		WORLD.clear();
		String a = post(cancel, obj());
		check(accepted(a) && shaped(a) && WORLD.calls(0, 0, 0) && part(worldOf(a), true, "up", null, null, 0, 0), "world cancel: no countdown - ok, the core is not asked: " + a);
		for (int left : new int[]
		{
			30,
			2
		})
		{
			for (AiConsoleWorld.Mode mode : List.of(stop, restart))
			{
				WORLD.clear();
				WORLD.thread(true, mode, left);
				a = post(cancel, obj());
				check(accepted(a) && shaped(a) && WORLD.calls(0, 1, 1) && (WORLD.waitMs == AiConsoleWorld.WAIT_MS) && part(worldOf(a), true, "up", null, null, 0, 0), "world cancel: a " + mode + " of ours, " + left + " s left - one cancel, the end awaited, the world is up");
			}
		}
		for (int left : new int[]
		{
			1,
			0
		})
		{
			WORLD.clear();
			WORLD.thread(true, stop, left);
			a = post(cancel, obj());
			check(refused(a, AiConsoleWorld.ERR_LATE) && shaped(a) && WORLD.calls(0, 0, 0), "world cancel: " + left + " s left - too late, no call: " + a);
		}
		for (AiConsoleWorld.Mode mode : AiConsoleWorld.Mode.values())
		{
			WORLD.clear();
			WORLD.thread(false, mode, 100);
			a = post(cancel, obj());
			check(refused(a, AiConsoleWorld.ERR_FOREIGN) && shaped(a) && WORLD.calls(0, 0, 0) && "other".equals(AiData.get(worldOf(a), "by")), "world cancel: a " + mode + " of the server window - refused, no call, by other");
		}
		WORLD.clear();
		WORLD.thread(true, stop, 30);
		WORLD.ends = false;
		a = post(cancel, obj());
		check(accepted(a) && WORLD.calls(0, 1, 1) && part(worldOf(a), true, "cancelling", null, "console", 30, 0), "world cancel: the thread has not ended within the wait - ok, the phase says cancelling: " + a);
		a = post(cancel, obj());
		check(accepted(a) && WORLD.calls(0, 1, 2), "world cancel: again while cancelling - ok, only waits");
		WORLD.clear();
		WORLD.exiting = true;
		a = post(cancel, obj());
		check(refused(a, AiConsoleWorld.ERR_LATE) && shaped(a) && WORLD.calls(0, 0, 0), "world cancel: the JVM goes out - too late: " + a);
		WORLD.thread(true, stop, 20);
		check(refused(post(cancel, obj()), AiConsoleWorld.ERR_LATE) && WORLD.calls(0, 0, 0), "world cancel: the JVM goes out during a countdown of ours - too late");
		WORLD.clear();
		WORLD.blind = "no fields (NoSuchFieldException)";
		a = post(cancel, obj());
		check(refused(a, AiConsoleWorld.ERR_BLIND) && shaped(a) && WORLD.calls(0, 0, 0), "world cancel: blind - refused, no call: " + a);
		WORLD.clear();
		WORLD.thread(true, stop, 30);
		WORLD.callFails = new IllegalStateException("boom");
		a = post(cancel, obj());
		check(refused(a, null) && shaped(a) && !a.contains("boom"), "world cancel: the body fails - refused in words without the text of the exception: " + a);
		for (Object body : new Object[]
		{
			null,
			"text",
			obj("seconds", 0.0)
		})
		{
			WORLD.clear();
			WORLD.thread(true, stop, 30);
			check(accepted(post(cancel, body)) && WORLD.calls(0, 1, 1), "world cancel: the body " + body + " - not read");
		}
		WORLD.clear();
		WORLD.thread(true, stop, 30);
		check(refused(AiConsole.handle(cancel, false, Map.of(), obj()), AiConsole.ERR_ONLY_POST) && WORLD.calls(0, 0, 0), "world cancel: a GET - refused, no call");

		// One life of the world: stop, cancel, restart at once.
		WORLD.clear();
		WORLD.players = 1;
		check(accepted(post(AiConsole.WORLD_STOP_PATH, null)) && refused(post(AiConsole.WORLD_RESTART_PATH, null), AiConsoleWorld.ERR_STOP_GOES) && accepted(post(cancel, null)) && accepted(post(AiConsole.WORLD_RESTART_PATH, null)) && WORLD.calls(2, 1, 1) && WORLD.restart, "world: stop, restart refused, cancel, restart - two starts, one cancel");

		// Starts: 9 of each kind (players, nobody, 2 after a cancel, 5 bodies) + 2 of the last scenario; cancels: 4 + 1 + 3 bodies + 1.
		check((WORLD.allBegins == 20) && (WORLD.allAborts == 9), "world: the scenarios started " + WORLD.allBegins + " countdowns, cancelled " + WORLD.allAborts);
		check(WORLD.overLive == 0, "world: in all the scenarios the core was never asked to start while a countdown thread lives");
		check(WORLD.idleAborts == 0, "world: in all the scenarios the core was never asked to cancel nothing");
		WORLD.clear();
	}

	/** The review of 26.12: what the core does behind our back. */
	static void worldReview()
	{
		final AiConsoleWorld.Mode stop = AiConsoleWorld.Mode.STOP;
		final AiConsoleWorld.Mode restart = AiConsoleWorld.Mode.RESTART;
		final AiConsoleWorld.Mode abort = AiConsoleWorld.Mode.ABORT;
		final String cancel = AiConsole.WORLD_CANCEL_PATH;

		// 1. The saving broke off: no thread, the core will never count again.
		WORLD.clear();
		WORLD.finished = true;
		check(part(statePart(), true, "broken", null, null, 0, 0), "world broken: the countdown is over, its thread is gone, the JVM stays - broken: " + statePart());
		for (String path : WORLD_PATHS)
		{
			final String a = post(path, obj());
			check(refused(a, AiConsoleWorld.ERR_BROKEN) && shaped(a) && WORLD.calls(0, 0, 0) && part(worldOf(a), true, "broken", null, null, 0, 0), "world broken: " + path + " - refused, no call: " + a);
		}
		WORLD.exiting = true;
		check(part(statePart(), true, "saving", "stop", "other", 0, 0), "world broken: the JVM goes out (the core's hook saves or the window was closed after all) - saving, not broken");
		check(refused(post(AiConsole.WORLD_STOP_PATH, null), AiConsoleWorld.ERR_EXITING) && refused(post(cancel, null), AiConsoleWorld.ERR_LATE) && WORLD.calls(0, 0, 0), "world broken: the JVM goes out - the words of a leaving JVM, no call");
		for (boolean mine : new boolean[]
		{
			true,
			false
		})
		{
			WORLD.clear();
			WORLD.finished = true;
			WORLD.thread(mine, restart, 0);
			check(part(statePart(), true, "saving", "restart", mine ? "console" : "other", 0, 0), "world finished: the thread lives and saves (" + (mine ? "ours" : "the server window's") + ") - saving, not broken");
			check(refused(post(cancel, null), mine ? AiConsoleWorld.ERR_LATE : AiConsoleWorld.ERR_FOREIGN) && WORLD.calls(0, 0, 0), "world finished: a cancel - refused, no call");
			WORLD.left = 5; // Somebody's late start wrote the counter: the world is saving all the same.
			check("saving".equals(AiData.get(statePart(), "phase")) && refused(post(cancel, null), mine ? AiConsoleWorld.ERR_LATE : AiConsoleWorld.ERR_FOREIGN) && WORLD.calls(0, 0, 0), "world finished: the seconds do not matter any more");
		}
		WORLD.clear();
		WORLD.thread(true, abort, 12);
		WORLD.meanwhile = () -> WORLD.finished = true;
		check(refused(post(AiConsole.WORLD_STOP_PATH, null), AiConsoleWorld.ERR_BROKEN) && WORLD.calls(0, 0, 1), "world broken: found out after the wait - refused, no call");

		// 2. Two countdown threads live.
		for (boolean first : new boolean[]
		{
			true,
			false
		})
		{
			final String who = first ? "two threads, the last one ours" : "the last one has ended, an earlier one lives";
			for (AiConsoleWorld.Mode mode : List.of(stop, restart))
			{
				for (String path : WORLD_PATHS)
				{
					WORLD.clear();
					WORLD.thread(true, mode, 40);
					WORLD.alive = first;
					WORLD.second = true;
					final String a = post(path, obj());
					check(refused(a, AiConsoleWorld.ERR_FOREIGN) && shaped(a) && WORLD.calls(0, 0, 0) && part(worldOf(a), true, "countdown", mode == restart ? "restart" : "stop", "other", 40, 0), "world two: " + who + ", " + mode + " - " + path + " refused, no call, by other");
				}
			}
			for (String path : List.of(AiConsole.WORLD_STOP_PATH, AiConsole.WORLD_RESTART_PATH))
			{
				WORLD.clear();
				WORLD.thread(true, abort, 12);
				WORLD.alive = first;
				WORLD.second = true;
				WORLD.ends = false;
				check(refused(post(path, null), AiConsoleWorld.ERR_CANCELLING) && WORLD.calls(0, 0, 1), "world two: " + who + ", cancelled - " + path + " waits, one still lives - refused, no call");
				WORLD.clear();
				WORLD.thread(true, abort, 12);
				WORLD.alive = first;
				WORLD.second = true;
				WORLD.ends = false;
				WORLD.meanwhile = () -> WORLD.alive = false; // Only the last one ends.
				check(refused(post(path, null), AiConsoleWorld.ERR_CANCELLING) && WORLD.calls(0, 0, 1), "world two: " + who + ", cancelled - only the last one ends within the wait - refused, no call");
				WORLD.clear();
				WORLD.thread(true, abort, 12);
				WORLD.alive = first;
				WORLD.second = true;
				check(accepted(post(path, null)) && WORLD.calls(1, 0, 1), "world two: " + who + ", cancelled - all ended within the wait - one call after it");
			}
			WORLD.clear();
			WORLD.thread(false, abort, 12);
			WORLD.alive = first;
			WORLD.second = true;
			check(refused(post(cancel, null), AiConsoleWorld.ERR_FOREIGN) && WORLD.calls(0, 0, 0), "world two: " + who + ", cancelled - a cancel is refused, no call");
		}

		// 3. The core did not begin.
		for (String path : List.of(AiConsole.WORLD_STOP_PATH, AiConsole.WORLD_RESTART_PATH))
		{
			final Map<String, Runnable> odd = new java.util.LinkedHashMap<>();
			odd.put("no thread", () ->
			{
			});
			odd.put("the thread ended at once, finished", () -> WORLD.finished = true);
			odd.put("only somebody else's thread", () -> WORLD.thread(false, stop, 60));
			odd.put("ours and somebody else's", () ->
			{
				WORLD.thread(true, stop, 60);
				WORLD.second = true;
			});
			odd.put("cannot be read any more", () -> WORLD.blind = "no fields");
			for (Map.Entry<String, Runnable> e : odd.entrySet())
			{
				WORLD.clear();
				WORLD.onBegin = e.getValue();
				final String[] a = new String[1];
				final List<String> log = logged(() -> a[0] = post(path, null));
				// A living countdown that is not ours alone: somebody else started one in the same moment - his words, not "the core did not begin".
				final String words = e.getKey().contains("somebody else's") ? AiConsoleWorld.ERR_FOREIGN : AiConsoleWorld.ERR_NOT_STARTED;
				check(refused(a[0], words) && shaped(a[0]) && WORLD.calls(1, 0, 0) && log.stream().noneMatch(line -> line.contains("asked from the page:")) && log.stream().anyMatch(line -> line.contains("did not begin")), "world not started: " + path + ", " + e.getKey() + " - refused, the log does not say it was done: " + a[0]);
			}
			// The countdown of ours is over by the time it is read again (a pause of the JVM): it has begun all the same.
			WORLD.clear();
			WORLD.onBegin = () ->
			{
				WORLD.thread(true, path.equals(AiConsole.WORLD_RESTART_PATH) ? restart : stop, 0);
				WORLD.finished = true;
			};
			final String over = post(path, null);
			check(accepted(over) && WORLD.calls(1, 0, 0) && "saving".equals(AiData.get(worldOf(over), "phase")) && "console".equals(AiData.get(worldOf(over), "by")), "world started: " + path + " - over already when read again, still done: " + over);
			WORLD.clear();
			final List<String> log = logged(() -> post(path, null));
			check((log.size() == 1) && log.get(0).endsWith(" 1 s, 0 live player(s)."), "world started: " + path + " - one line of the log: " + log);
			check(logged(() -> post(path, null)).isEmpty(), "world started: " + path + " again - no line");
		}

		// 4. The core did not cancel.
		final Map<String, Runnable> late = new java.util.LinkedHashMap<>();
		late.put("the thread counts on", () ->
		{
		});
		late.put("the thread saves already", () ->
		{
			WORLD.finished = true;
			WORLD.left = 0;
		});
		late.put("finished and gone", () ->
		{
			WORLD.finished = true;
			WORLD.alive = false;
		});
		late.put("the JVM goes out", () ->
		{
			WORLD.mode = abort;
			WORLD.exiting = true;
		});
		for (Map.Entry<String, Runnable> e : late.entrySet())
		{
			WORLD.clear();
			WORLD.thread(true, restart, 2);
			WORLD.onAbort = e.getValue();
			final String[] a = new String[1];
			final List<String> log = logged(() -> a[0] = post(cancel, null));
			check(refused(a[0], AiConsoleWorld.ERR_LATE) && shaped(a[0]) && WORLD.calls(0, 1, 1) && log.isEmpty(), "world not cancelled: " + e.getKey() + " - too late, not \"done\": " + a[0]);
		}
		WORLD.clear();
		WORLD.thread(true, stop, 9);
		final List<String> log = logged(() -> post(cancel, null));
		check((log.size() == 1) && log.get(0).contains("stop cancelled from the page, 9 s"), "world cancelled: one line of the log: " + log);

		// 6. The server window closed during a countdown of ours: that restart will not happen.
		for (AiConsoleWorld.Mode mode : List.of(stop, restart))
		{
			WORLD.clear();
			WORLD.thread(true, mode, 20);
			WORLD.exiting = true;
			check(part(statePart(), true, "saving", "stop", "other", 0, 0), "world: the JVM goes out, 20 s of our " + mode + " are left - saving, stop, by other, 0 s");
			WORLD.finished = true;
			check(part(statePart(), true, "saving", "stop", "other", 0, 0), "world: the same after the core's hook began to save");
			WORLD.left = 0;
			check(part(statePart(), true, "saving", mode == restart ? "restart" : "stop", "console", 0, 0), "world: the JVM goes out at 0 s of our " + mode + " - it is ours");
		}

		check((WORLD.overLive == 0) && (WORLD.idleAborts == 0), "world review: the core was never asked to start over a living thread (one or two) nor to cancel nothing");
		WORLD.clear();
	}

	/** The lines AiConsoleWorld logs while {@code work} runs. */
	static List<String> logged(Runnable work)
	{
		final List<String> out = new ArrayList<>();
		final java.util.logging.Handler handler = new java.util.logging.Handler()
		{
			@Override
			public void publish(java.util.logging.LogRecord line)
			{
				out.add(line.getMessage());
			}

			@Override
			public void flush()
			{
			}

			@Override
			public void close()
			{
			}
		};
		final java.util.logging.Logger logger = java.util.logging.Logger.getLogger(AiConsoleWorld.class.getName());
		logger.addHandler(handler);
		try
		{
			work.run();
		}
		finally
		{
			logger.removeHandler(handler);
		}
		return out;
	}

	/** The answer of a POST made by another thread (the lock of the actions belongs to a thread). */
	static String elsewhere(String path) throws Exception
	{
		final java.util.concurrent.FutureTask<String> task = new java.util.concurrent.FutureTask<>(() -> post(path, null));
		final Thread thread = new Thread(task, "ConsoleTest-other");
		thread.setDaemon(true);
		thread.start();
		return task.get(20, java.util.concurrent.TimeUnit.SECONDS);
	}

	/** 5. One action at a time, and nobody stands in a queue: two real threads. */
	static void worldBusy() throws Exception
	{
		WORLD.clear();
		WORLD.thread(true, AiConsoleWorld.Mode.ABORT, 12);
		final java.util.concurrent.CountDownLatch waiting = new java.util.concurrent.CountDownLatch(1);
		final java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
		WORLD.meanwhile = () ->
		{
			waiting.countDown();
			try
			{
				go.await(30, java.util.concurrent.TimeUnit.SECONDS);
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
			}
		};
		final java.util.concurrent.FutureTask<String> first = new java.util.concurrent.FutureTask<>(() -> post(AiConsole.WORLD_RESTART_PATH, null));
		final Thread thread = new Thread(first, "ConsoleTest-first");
		thread.setDaemon(true);
		thread.start();
		try
		{
			check(waiting.await(20, java.util.concurrent.TimeUnit.SECONDS), "world busy: the first request waits for a cancelled thread");
			for (String path : WORLD_PATHS)
			{
				final String a = elsewhere(path);
				check(refused(a, AiConsoleWorld.ERR_BUSY) && shaped(a) && WORLD.calls(0, 0, 1) && !first.isDone(), "world busy: " + path + " meanwhile - refused at once, the core not asked, the state is there: " + a);
			}
			check((statePart() instanceof Map<?, ?>) && !first.isDone(), "world busy: the state comes meanwhile");
		}
		finally
		{
			go.countDown();
		}
		check(accepted(first.get(20, java.util.concurrent.TimeUnit.SECONDS)) && WORLD.calls(1, 0, 1) && WORLD.restart, "world busy: the first request goes on to its start");
		check(accepted(elsewhere(AiConsole.WORLD_RESTART_PATH)) && WORLD.calls(1, 0, 1), "world busy: the lock is free after it");
		WORLD.clear();
		WORLD.callFails = new IllegalStateException("boom");
		check(refused(post(AiConsole.WORLD_STOP_PATH, null), null), "world busy: a request that fails");
		WORLD.callFails = null;
		check(accepted(elsewhere(AiConsole.WORLD_STOP_PATH)) && WORLD.calls(1, 0, 0), "world busy: the lock is free after a failure too");
		WORLD.clear();
	}

	static Object statePart()
	{
		return AiData.get(parse(stateText()), "world");
	}

	static void worldState()
	{
		WORLD.clear();
		WORLD.players = 4;
		check(part(statePart(), true, "up", null, null, 0, 4), "world state: up - no kind, no by, 0 s, 4 players: " + statePart());
		check(stateText().contains("\"world\":{\"stop\":true,\"why\":null,\"home\":\"D:\\\\Мир \\\"L2\\\"\\\\server\\\\game\",\"phase\":\"up\",\"kind\":null,\"by\":null,\"left\":0,\"players\":4}"), "world state: the order of the fields, the folder quoted for JSON");
		WORLD.thread(true, AiConsoleWorld.Mode.STOP, 17);
		check(part(statePart(), true, "countdown", "stop", "console", 17, 4), "world state: a stop of ours, 17 s");
		WORLD.thread(false, AiConsoleWorld.Mode.RESTART, 1);
		check(part(statePart(), true, "countdown", "restart", "other", 1, 4), "world state: a restart of the server window, 1 s");
		WORLD.thread(true, AiConsoleWorld.Mode.RESTART, 0);
		check(part(statePart(), true, "saving", "restart", "console", 0, 4), "world state: 0 s - saving");
		WORLD.thread(true, AiConsoleWorld.Mode.STOP, -1);
		check(part(statePart(), true, "saving", "stop", "console", 0, 4), "world state: the seconds are never below 0");
		WORLD.thread(true, AiConsoleWorld.Mode.ABORT, 9);
		check(part(statePart(), true, "cancelling", null, "console", 9, 4), "world state: cancelled, the thread lives - cancelling");
		WORLD.exiting = true;
		check(part(statePart(), true, "saving", "stop", "other", 0, 4), "world state: the JVM goes out after a cancel - saving, by other");
		WORLD.thread(true, AiConsoleWorld.Mode.RESTART, 0);
		check(part(statePart(), true, "saving", "restart", "console", 0, 4), "world state: the JVM goes out at the end of our restart - saving, still the console's");
		WORLD.clear();
		WORLD.exiting = true;
		check(part(statePart(), true, "saving", "stop", "other", 0, 0), "world state: the JVM goes out without a countdown - saving, stop, by other");
		WORLD.exiting = false;
		WORLD.blind = "no fields (NoSuchFieldException)";
		check(part(statePart(), false, null, null, null, 0, 0) && "no fields (NoSuchFieldException)".equals(AiData.get(statePart(), "why")), "world state: blind - stop false, why says it, no phase");
		check(WORLD.calls(0, 0, 0), "world state: reading calls nothing");

		for (Throwable t : List.of(new IllegalStateException("no world"), new NoClassDefFoundError("Shutdown")))
		{
			WORLD.clear();
			WORLD.stateFails = t;
			final Object whole = parse(stateText());
			check((whole instanceof Map<?, ?> m) && m.containsKey("world") && (m.get("world") == null) && (m.get("settings") != null) && (m.get("signs") != null), "world state: " + t.getClass().getSimpleName() + " - the part is null, the rest still comes");
			for (String path : WORLD_PATHS)
			{
				final String a = post(path, obj());
				check(refused(a, null) && ((Map<?, ?>) parse(a)).containsKey("world") && (worldOf(a) == null) && !a.contains("no world") && WORLD.calls(0, 0, 0), "world state: " + t.getClass().getSimpleName() + " - " + path + " refused in words, world null: " + a);
			}
		}
		WORLD.clear();
	}

	static void worldSources(Path src) throws Exception
	{
		final String console = Files.readString(src.resolve("AiConsole.java"), StandardCharsets.UTF_8);
		for (String line : List.of("case WORLD_STOP_PATH -> AiConsoleWorld.stop();", "case WORLD_RESTART_PATH -> AiConsoleWorld.restart();", "case WORLD_CANCEL_PATH -> AiConsoleWorld.cancel();", "m.put(\"world\", section(\"world\", AiConsoleWorld::state));"))
		{
			check(console.contains(line), "AiConsole.java: " + line);
		}
		final String logic = Files.readString(src.resolve("AiConsoleWorld.java"), StandardCharsets.UTF_8);
		check(!logic.contains("import org.l2jmobius") && !logic.contains("Shutdown."), "AiConsoleWorld.java: no import of org.l2jmobius.*, no Shutdown of the core");
		final String body = Files.readString(src.resolve("AiConsoleWorldBody.java"), StandardCharsets.UTF_8);
		check(!logic.contains("TODO") && !body.contains("TODO"), "AiConsoleWorld.java, AiConsoleWorldBody.java: no TODO");
		final List<String> stops = new ArrayList<>();
		final List<String> exits = new ArrayList<>();
		final List<String> bodyCallers = new ArrayList<>();
		final List<String> callers = new ArrayList<>();
		int files = 0;
		try (Stream<Path> list = Files.list(src))
		{
			for (Path p : list.filter(f -> f.getFileName().toString().endsWith(".java")).toList())
			{
				files++;
				final String name = p.getFileName().toString();
				final String text = Files.readString(p, StandardCharsets.UTF_8);
				if (text.contains("Shutdown.getInstance()"))
				{
					stops.add(name);
				}
				if (text.contains("System.exit(") || Pattern.compile("getRuntime\\(\\)\\s*\\.(halt|exit)\\(").matcher(text).find())
				{
					exits.add(name);
				}
				if (text.contains("AiConsoleWorldBody.") && !name.equals("AiConsoleWorldBody.java"))
				{
					bodyCallers.add(name);
				}
				if (Pattern.compile("AiConsoleWorld\\.(stop|restart|cancel)\\(").matcher(text).find())
				{
					callers.add(name);
				}
			}
		}
		check((files > 100) && stops.equals(List.of("AiConsoleWorldBody.java")), "the module (" + files + " files): the shutdown of the core is called only from AiConsoleWorldBody (" + stops + ")");
		// 7. The page gets "why" in Russian with the class of the exception only; the English words and the exception go to the log.
		check(body.contains("_blind = \"не читаются поля отсчёта в Shutdown ядра (\" + e.getClass().getSimpleName() + \")\";") && Pattern.compile("LOGGER\\.warning\\(\"AiConsoleWorldBody: the countdown fields[^\\r\\n]*cannot be read \\(\" \\+ e \\+").matcher(body).find(), "AiConsoleWorldBody.java: why there is no countdown - Russian for the page, English for the log");
		check(exits.isEmpty(),"the module: no file ends the JVM itself - System.exit, Runtime.halt, Runtime.exit (" + exits + ")");
		check(!body.contains("getAllStackTraces") && logic.contains("LOCK.tryLock()") && !logic.contains("synchronized ("), "the body looks for threads without their stacks; the actions never queue for the lock");
		check(bodyCallers.equals(List.of("AiConsoleWorld.java")), "AiConsoleWorldBody is called only from AiConsoleWorld (" + bodyCallers + ")");
		check(callers.equals(List.of("AiConsole.java")), "AiConsoleWorld.stop / restart / cancel are called only from AiConsole (" + callers + ")");
	}

	static Field coreField(Class<?> c, String name, Class<?> type) throws Exception
	{
		final Field f = c.getDeclaredField(name);
		f.setAccessible(true);
		check(java.lang.reflect.Modifier.isStatic(f.getModifiers()) && (f.getType() == type), "the core's Shutdown: static " + type.getSimpleName() + " " + name);
		return f;
	}

	/** A living thread of the core's class that counts nothing and ends nothing: its run() is not the core's - it only waits to be let go. */
	static final class StandIn extends org.l2jmobius.gameserver.Shutdown
	{
		final java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);

		StandIn()
		{
			super(45, false);
			setDaemon(true);
		}

		@Override
		public void run()
		{
			try
			{
				go.await();
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
			}
		}

		void end() throws InterruptedException
		{
			go.countDown();
			join(20_000);
		}
	}

	/** The body looks for the living countdown threads itself: the core remembers only the last one. The caller puts the fields back. */
	static void worldThreads(Field counter, Field finished, Field seconds, Field mode, int stop) throws Exception
	{
		final Field mine = AiConsoleWorldBody.class.getDeclaredField("_mine");
		mine.setAccessible(true);
		final StandIn a = new StandIn();
		final StandIn b = new StandIn();
		try
		{
			mode.setInt(null, stop);
			seconds.setInt(null, 45);
			check(AiConsoleWorldBody.countdown() == AiConsoleWorld.Countdown.NONE, "the body: threads nobody started and the core does not remember - no countdown");
			a.start();
			counter.set(null, a);
			mine.set(null, a);
			check(AiConsoleWorldBody.countdown().equals(new AiConsoleWorld.Countdown(null, true, true, AiConsoleWorld.Mode.STOP, 45, false)), "the body: one living thread, started here - ours (" + AiConsoleWorldBody.countdown() + ")");
			b.start();
			check(AiConsoleWorldBody.countdown().alive() && !AiConsoleWorldBody.countdown().ours(), "the body: one more living thread the core does not remember - not ours any more");
			counter.set(null, b);
			mine.set(null, b);
			check(AiConsoleWorldBody.countdown().alive() && !AiConsoleWorldBody.countdown().ours(), "the body: two living threads, the last one started here - not ours");
			long t = System.nanoTime();
			AiConsoleWorldBody.awaitEnd(1000);
			t = (System.nanoTime() - t) / 1_000_000;
			check((t >= 900) && (t < 1900) && a.isAlive() && b.isAlive(), "the body: the wait for two threads that do not end is one second together, not each (" + t + " ms)");
			b.end();
			check(!b.isAlive() && AiConsoleWorldBody.countdown().alive() && !AiConsoleWorldBody.countdown().ours(), "the body: the last one has ended, an earlier one lives - a countdown still goes, not ours");
			finished.setBoolean(null, true);
			check(AiConsoleWorldBody.countdown().finished() && AiConsoleWorldBody.countdown().alive(), "the body: finished, the thread lives (it saves)");
			a.go.countDown();
			AiConsoleWorldBody.awaitEnd(20_000);
			check(!a.isAlive() && (AiConsoleWorldBody.countdown() == AiConsoleWorld.Countdown.BROKEN), "the body: the wait takes the earlier thread too; finished and nobody lives - broken");
			finished.setBoolean(null, false);
			check(AiConsoleWorldBody.countdown() == AiConsoleWorld.Countdown.NONE, "the body: both have ended - no countdown");
			check(!AiConsoleWorldBody.leaving() && !REAL_WORLD.exiting(), "the body: the core's shutdown hook does not run - the JVM stays");
		}
		finally
		{
			mine.set(null, null);
			a.go.countDown();
			b.go.countDown();
		}
	}

	/** The real class of the core (server\libs): the fields and methods the body needs. Nothing is started, cancelled or listed. */
	static void worldCore() throws Exception
	{
		final Class<?> c = org.l2jmobius.gameserver.Shutdown.class;
		check(Thread.class.isAssignableFrom(c), "the core's Shutdown is a thread");
		final Field counter = coreField(c, "_counterInstance", c);
		final Field seconds = coreField(c, "_secondsShut", int.class);
		final Field mode = coreField(c, "_shutdownMode", int.class);
		final Field finished = coreField(c, "_countdownFinished", boolean.class);
		final int stop = coreField(c, "GM_SHUTDOWN", int.class).getInt(null);
		final int restart = coreField(c, "GM_RESTART", int.class).getInt(null);
		final int abort = coreField(c, "ABORT", int.class).getInt(null);
		check((stop != restart) && (stop != abort) && (restart != abort), "the core's Shutdown: three different modes");
		check(c.getMethod("getInstance").getReturnType() == c, "the core's Shutdown: getInstance()");
		final Class<?> player = org.l2jmobius.gameserver.entity.actor.Player.class;
		check((c.getMethod("startShutdown", player, int.class, boolean.class) != null) && (c.getMethod("abort", player) != null), "the core's Shutdown: startShutdown(Player, int, boolean), abort(Player)");

		check((counter.get(null) == null) && (AiConsoleWorldBody.countdown() == AiConsoleWorld.Countdown.NONE), "the body on the real class: no countdown, not blind (" + AiConsoleWorldBody.countdown() + ")");
		check((REAL_WORLD != WORLD) && (REAL_WORLD.countdown() == AiConsoleWorld.Countdown.NONE) && !REAL_WORLD.exiting() && REAL_WORLD.home().equals(Path.of("").toAbsolutePath().toString()), "the source of the server: the body's countdown, the JVM stays, the working folder " + REAL_WORLD.home());
		// A countdown made by somebody else but never started (no thread runs): the modes and the seconds as the body reads them.
		final int modeBefore = mode.getInt(null);
		final int secondsBefore = seconds.getInt(null);
		try
		{
			counter.set(null, new org.l2jmobius.gameserver.Shutdown(45, true));
			check(AiConsoleWorldBody.countdown().equals(new AiConsoleWorld.Countdown(null, true, false, AiConsoleWorld.Mode.RESTART, 45, false)), "the body: a restart of somebody else, 45 s (" + AiConsoleWorldBody.countdown() + ")");
			mode.setInt(null, stop);
			check(AiConsoleWorldBody.countdown().mode() == AiConsoleWorld.Mode.STOP, "the body: a stop");
			mode.setInt(null, abort);
			seconds.setInt(null, -1);
			check(AiConsoleWorldBody.countdown().cancelled() && (AiConsoleWorldBody.countdown().left() == 0), "the body: cancelled, the seconds not below 0");
			counter.set(null, null);
			worldThreads(counter, finished, seconds, mode, stop);
		}
		finally
		{
			finished.setBoolean(null, false);
			counter.set(null, null);
			mode.setInt(null, modeBefore);
			seconds.setInt(null, secondsBefore);
		}
		check(AiConsoleWorldBody.countdown() == AiConsoleWorld.Countdown.NONE, "the body: no countdown again");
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
