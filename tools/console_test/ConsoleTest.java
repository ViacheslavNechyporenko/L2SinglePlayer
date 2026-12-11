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
 * </ul>
 * Run from an empty folder (it writes data\aibots and log\aibots there): args = src\aibots folder.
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
		AiPowers.journalFile = Path.of("log", "aibots", "powers.log");
		Files.createDirectories(Path.of("data", "aibots"));

		sources(src);
		whitelist();
		unknownPaths();
		state();
		onlyPost();
		key();
		settings();
		modes();
		releaseAndBodies();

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
			check(js.contains("'" + path + "'"), "ai.js: knows " + path);
		}

		final String html = Files.readString(web.resolve("ai.html"), StandardCharsets.UTF_8);
		check(!outside(html), "ai.html: no outside address");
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
			else if (!ref.startsWith("data:"))
			{
				files.add(ref);
			}
		}
		check(local && (count > 0), "ai.html: " + count + " references, all local");
		for (String f : files)
		{
			check(Files.isRegularFile(web.resolve(f)), "ai.html: " + f + " is a file of src\\aibots\\web");
		}
		check(files.containsAll(List.of("ai.css", "ai.js", "index.html")), "ai.html: ai.css, ai.js and the way back to index.html");
		check(labelsBound(html), "ai.html: every label for= names an element");

		final String css = Files.readString(web.resolve("ai.css"), StandardCharsets.UTF_8);
		check(!outside(css) && !css.contains("@import") && !Pattern.compile("url\\(\\s*['\"]?(?!data:)").matcher(css).find(), "ai.css: no outside file, no @import, no url()");
		check(css.contains(":focus-visible"), "ai.css: the focus is visible");

		final String index = Files.readString(web.resolve("index.html"), StandardCharsets.UTF_8);
		check(index.contains("href=\"ai.html\""), "index.html: a link to ai.html");
		final Matcher nav = Pattern.compile("(?s)<nav class=\"tabs\">(.*?)</nav>").matcher(index);
		check(nav.find() && (Pattern.compile("data-tab=\"").matcher(nav.group(1)).results().count() == 9) && !nav.group(1).contains("ai.html"), "index.html: the 9 tabs as they were, the link outside them");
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
		for (String part : List.of("cloud", "modes", "companions", "puppets", "banter", "voice", "local", "settings"))
		{
			check(s.get(part) != null, "state: part \"" + part + "\" is there");
		}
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
		check(AiData.get(s.get("modes"), "powers") instanceof Boolean && AiData.get(s.get("modes"), "cloud") instanceof Boolean, "state: modes powers / cloud are booleans");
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
		check(text.equals(AiConsole.handle(AiConsole.STATE, true, Map.of(), Map.of())), "state: the same by POST");
	}

	/** Everything that changes: the state text, life.ini, the key folder, the journal, the usage file. */
	static String world() throws Exception
	{
		final StringBuilder sb = new StringBuilder(stateText());
		for (Path p : List.of(AiConsole.LIFE_INI, AiPowers.journalFile, Path.of("data", "aibots", "companion.json"), Path.of("data", "aibots", "cloud_usage.json")))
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
		bodies.put(AiConsole.MODES, obj("powers", true, "cloud", true));
		bodies.put(AiConsole.RELEASE, obj("name", "Claude"));
		bodies.put(AiConsole.PUPPETS_RELEASE, obj("owner", "Hozyain", "name", ""));
		bodies.put(AiConsole.SETTINGS_PATH, obj("key", "AmbientTalkMinutes", "value", "9"));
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
		check(!AiCompanion.powers() && !AiCompanion.cloud(), "only POST: the modes stayed off");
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
		adr0038();
		final String after = Files.readString(AiConsole.LIFE_INI, StandardCharsets.UTF_8);
		check(Pattern.compile("(?m)^MapPort = 8787\\r?$").matcher(after).find(), "settings: MapPort stays 8787 in life.ini");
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
		check(accepted(on) && AiCompanion.powers() && !AiCompanion.cloud(), "modes: powers on, cloud untouched -> " + on);
		check(Files.isRegularFile(AiPowers.journalFile) && Files.readString(AiPowers.journalFile, StandardCharsets.UTF_8).contains("owner browser") && Files.readString(AiPowers.journalFile, StandardCharsets.UTF_8).contains("powers ON"), "modes: a line in the journal of powers");
		check(accepted(post(AiConsole.MODES, obj("cloud", true))) && AiCompanion.cloud() && AiCompanion.powers(), "modes: cloud on");
		check(Boolean.TRUE.equals(AiData.get(AiData.get(parse(stateText()), "modes"), "cloud")), "modes: the state shows the cloud on");
		check(accepted(post(AiConsole.MODES, obj("powers", false, "cloud", false))) && !AiCompanion.powers() && !AiCompanion.cloud(), "modes: both off in one request");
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
}
