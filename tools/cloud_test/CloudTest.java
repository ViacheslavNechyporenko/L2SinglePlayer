/*
 * Companion (09.12, ADR-0037): harness of the cloud lane (AiCloud, AiCloudKey, AiLife.setValue) against tools\cloud_test\fake_cloud.py
 * on 127.0.0.1. Run by run.ps1 from an empty temp folder with -Daibots.vault=<temp folder> (the real DPAPI, never the owner's key).
 * Arguments: the port of the fake, the folder src\aibots (the family's borders are checked by the text). Exit code 0 = ALL OK.
 */
package org.l2jmobius.gameserver.aibots;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

public class CloudTest
{
	private static final String KEY = "sk-test-0123456789-ABCDEFghijkl-WXYZ";
	private static final String CANARY = "sk-canary-1234567890abcd";
	private static final int FILE_LIMIT = 800;
	private static final String SCHEMA = "{\"type\":\"object\",\"properties\":{" //
		+ "\"say\":{\"type\":\"string\",\"maxLength\":20}," //
		+ "\"count\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":10}," //
		+ "\"feeling\":{\"type\":\"string\",\"enum\":[\"calm\",\"angry\"]}," //
		+ "\"lookup\":{\"type\":\"object\",\"properties\":{\"tool\":{\"type\":\"string\",\"enum\":[\"none\",\"kb\"]},\"query\":{\"type\":\"string\",\"maxLength\":80}},\"required\":[\"tool\",\"query\"]}," //
		+ "\"plan\":{\"type\":\"array\",\"maxItems\":2,\"items\":{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\"},\"count\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":9999999}},\"required\":[\"action\",\"count\"]}}}," //
		+ "\"required\":[\"say\",\"count\",\"feeling\",\"lookup\",\"plan\"]}";
	private static final String VALID = "{\"say\":\"привет\",\"count\":3,\"feeling\":\"calm\",\"lookup\":{\"tool\":\"none\",\"query\":\"\"},\"plan\":[{\"action\":\"say\",\"count\":1}]}";
	private static final List<String[]> MESSAGES = List.of(new String[]
	{
		"system",
		"/no_think Ты — Claude."
	}, new String[]
	{
		"system",
		"Правила."
	}, new String[]
	{
		"assistant",
		"Я здесь."
	}, new String[]
	{
		"user",
		"Привет"
	}, new String[]
	{
		"user",
		"Как дела?"
	});
	private static final List<String> LOGS = Collections.synchronizedList(new ArrayList<>());
	private static final HttpClient HTTP = HttpClient.newHttpClient();
	private static int _checks;
	private static int _failed;
	private static long _now = Instant.parse("2026-12-09T10:00:00Z").toEpochMilli();
	private static String _base;
	private static String _section = "";

	public static void main(String[] args)
	{
		_base = "http://127.0.0.1:" + args[0];
		Logger.getLogger("").addHandler(new Handler()
		{
			@Override
			public void publish(LogRecord r)
			{
				LOGS.add(String.valueOf(r.getMessage()));
			}

			@Override
			public void flush()
			{
			}

			@Override
			public void close()
			{
			}
		});
		AiCloudUsage.setClock(() -> _now);
		try
		{
			lifeIni();
			urls();
			config();
			key();
			schema();
			anthropic();
			errors();
			openai();
			limits();
			usageFile();
			strong();
			page();
			logs();
			defaults();
			sources(args[1]);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			_failed++;
		}
		System.out.println(_failed == 0 ? "ALL OK, " + _checks : "FAILED: " + _failed + " of " + _checks);
		System.exit(_failed == 0 ? 0 : 1);
	}

	private static void ok(boolean condition, String what)
	{
		_checks++;
		if (!condition)
		{
			_failed++;
			System.out.println("FAIL [" + _section + "]: " + what);
		}
	}

	private static void section(String name)
	{
		_section = name;
		System.out.println("--- " + name);
	}

	// ---------------------------------------------------------------- helpers

	private static String http(String path, String body) throws Exception
	{
		final HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(_base + path));
		final HttpRequest request = body == null ? b.GET().build() : b.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
		return HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).body();
	}

	private static void fake(String conf) throws Exception
	{
		http("/set", conf);
	}

	private static List<?> hits() throws Exception
	{
		return (List<?>) AiData.parseJson(http("/hits", null));
	}

	private static void clearHits() throws Exception
	{
		http("/clear", null);
	}

	private static Object at(Object o, String... path)
	{
		Object v = o;
		for (String p : path)
		{
			v = v instanceof List<?> list ? (Integer.parseInt(p) < list.size() ? list.get(Integer.parseInt(p)) : null) : AiData.get(v, p);
		}
		return v;
	}

	private static Object last() throws Exception
	{
		final List<?> h = hits();
		return h.isEmpty() ? null : h.get(h.size() - 1);
	}

	private static void set(String key, String value)
	{
		if (!AiLife.setValue(key, value))
		{
			throw new IllegalStateException("setValue " + key + " failed");
		}
	}

	/** Owner 21.12: nobody is marked - no request, whoever calls; the switch "chosen + all" opens the others to the tutor only. */
	private static void oneDoor() throws Exception
	{
		AiModels.wipe();
		final int before = hits().size();
		ok((AiCloud.answer("Claude", MESSAGES, SCHEMA, 0.7, 300) == null) && (AiCloud.tutor("Orard", "смерти", MESSAGES, SCHEMA, 300, false) == null), "nobody is marked: a talk and the tutor are refused");
		ok(hits().size() == before, "nobody is marked: nothing went out");
		set("CloudTutorAll", "true");
		ok(AiCloud.answer("Orard", MESSAGES, SCHEMA, 0.7, 300) == null, "the analysis of all: a talk of an unmarked bot is still local");
		ok(hits().size() == before, "the analysis of all: that talk did not go out");
		AiCloud.tutor("Orard", "смерти", MESSAGES, SCHEMA, 300, false);
		ok(hits().size() <= (before + 1), "the analysis of all: the tutor may ask");
		set("CloudTutorAll", "false");
	}

	private static String ask()
	{
		AiModels.set("Claude", true);
		return AiCloud.answer("Claude", MESSAGES, SCHEMA, 0.7, 300);
	}

	private static boolean has(String text, String part)
	{
		return (text != null) && text.contains(part);
	}

	private static Object status()
	{
		return AiData.parseJson(AiCloud.statusJson());
	}

	/** Collects the names of the fields of a parsed JSON tree that have "key" in them (the status may carry only key / keySet). */
	private static void keyFields(Object node, List<String> out)
	{
		if (node instanceof Map<?, ?> map)
		{
			for (Map.Entry<?, ?> e : map.entrySet())
			{
				if (String.valueOf(e.getKey()).toLowerCase().contains("key"))
				{
					out.add(String.valueOf(e.getKey()));
				}
				keyFields(e.getValue(), out);
			}
		}
		else if (node instanceof List<?> list)
		{
			for (Object o : list)
			{
				keyFields(o, out);
			}
		}
	}

	/** Lifts a block left by an error check (the page's apply - the way the owner does it). */
	private static void lift()
	{
		AiCloud.applySettings(Map.of("CloudTimeoutSeconds", "5"));
	}

	// ---------------------------------------------------------------- life.ini

	private static void lifeIni() throws Exception
	{
		section("AiLife.setValue");
		final Path ini = Path.of("data", "aibots", "life.ini");
		Files.createDirectories(ini.getParent());
		// An old life.ini without the cloud keys: they are appended, the old lines stay.
		Files.writeString(ini, "# my comment\r\nChatUrl = http://127.0.0.1:8080\r\n# another\r\nPanelWidth = 620\r\n", StandardCharsets.UTF_8);
		ok(AiLife.setValue("CloudEnabled", "true"), "set into an old file");
		List<String> lines = Files.readAllLines(ini, StandardCharsets.UTF_8);
		ok(lines.get(0).equals("# my comment") && lines.get(1).equals("ChatUrl = http://127.0.0.1:8080") && lines.get(3).equals("PanelWidth = 620"), "old lines kept in their order");
		ok(lines.stream().filter(l -> l.startsWith("CloudEnabled")).count() == 1, "CloudEnabled once");
		ok(lines.contains("CloudEnabled = true") && AiCloudSettings.enabled(), "CloudEnabled = true written and read");
		ok(lines.contains("CloudTokensPerHour = 200000") && lines.stream().anyMatch(l -> l.startsWith("# Limits: tokens")), "missing keys appended with comments");
		final List<String> before = Files.readAllLines(ini, StandardCharsets.UTF_8);
		ok(AiLife.setValue("cloudmodel", "m-2"), "key in another case");
		final List<String> after = Files.readAllLines(ini, StandardCharsets.UTF_8);
		int changed = 0;
		for (int i = 0; i < Math.min(before.size(), after.size()); i++)
		{
			if (!before.get(i).equals(after.get(i)))
			{
				changed++;
				ok(after.get(i).equals("CloudModel = m-2"), "the changed line is CloudModel");
			}
		}
		ok((before.size() == after.size()) && (changed == 1), "one line changed, comments and order kept");
		ok(AiCloudSettings.model().equals("m-2"), "the new value is read at once");
		final String text = Files.readString(ini, StandardCharsets.UTF_8);
		ok(!AiLife.setValue("NoSuchKey", "1"), "unknown key refused");
		ok(!AiLife.setValue("CloudModel", "a\nb"), "value with a line break refused");
		ok(Files.readString(ini, StandardCharsets.UTF_8).equals(text), "refusals leave the file as it was");
		ok(text.contains("\r\n") && !text.replace("\r\n", "").contains("\n"), "line ends of the file kept (CRLF)");
	}

	private static void urls()
	{
		section("address check");
		ok(AiCloudSettings.urlProblem("https://api.anthropic.com") == null, "https ok");
		ok(AiCloudSettings.urlProblem("http://127.0.0.1:8080") == null, "http loopback ok");
		ok(AiCloudSettings.urlProblem("http://localhost:1") == null, "http localhost ok");
		ok(AiCloudSettings.urlProblem("http://example.com") != null, "http not loopback refused");
		ok(AiCloudSettings.urlProblem("https://user:pw@example.com") != null, "login and password refused");
		ok(AiCloudSettings.urlProblem("https://example.com/v1?key=1") != null, "query refused");
		ok(AiCloudSettings.urlProblem("ftp://example.com") != null, "ftp refused");
		ok(AiCloudSettings.urlProblem("") != null, "empty refused");
		set("CloudUrl", "http://example.com");
		ok(has(AiCloud.block(), "адрес не годится"), "block names the address: " + AiCloud.block());
	}

	private static void config()
	{
		set("CloudKind", "anthropic");
		set("CloudUrl", _base);
		set("CloudModel", "claude-haiku-5-5");
		set("CloudStrongModel", "claude-opus-5-5");
		set("CloudEffort", "low");
		set("CloudTimeoutSeconds", "5");
		set("CloudTokensPerHour", "0");
		set("CloudTokensPerDay", "0");
		set("CloudUsdPerDay", "0");
		set("CloudEnabled", "true");
	}

	// ---------------------------------------------------------------- key

	private static void key() throws Exception
	{
		section("key (DPAPI)");
		final Path vault = AiCloudKey.dir();
		ok((vault != null) && vault.toString().equals(System.getProperty("aibots.vault")), "vault folder from aibots.vault");
		ok(!AiCloud.hasKey() && has(AiCloud.block(), "ключ не задан"), "no key - not ready: " + AiCloud.block());
		ok(AiCloud.saveKey("bad key with spaces") != null, "a key with spaces refused");
		ok(AiCloud.saveKey(KEY) == null, "key saved");
		ok(AiCloud.hasKey(), "hasKey");
		final Object st = status();
		ok("задан".equals(at(st, "key")) && Boolean.TRUE.equals(at(st, "keySet")), "status: key set, nothing more: " + at(st, "key"));
		ok(AiCloud.saveKey(CANARY) == null, "canary key saved");
		final String canaryStatus = AiCloud.statusJson();
		ok(!canaryStatus.contains(CANARY) && !canaryStatus.contains(CANARY.substring(CANARY.length() - 4)), "status has neither the canary nor its last 4 chars");
		// The length of the key is checked by structure, not by a substring: a number of the status (a port, a counter) may hold "24" by chance.
		final Object canaryParsed = AiData.parseJson(canaryStatus);
		final List<String> keyNames = new ArrayList<>();
		keyFields(canaryParsed, keyNames);
		Collections.sort(keyNames);
		ok(keyNames.equals(List.of("key", "keySet")) && "задан".equals(at(canaryParsed, "key")) && Boolean.TRUE.equals(at(canaryParsed, "keySet")), "status says about the key only key / keySet, the same for a key of another length: " + keyNames);
		ok(AiCloud.saveKey(KEY) == null, "key saved again");
		final byte[] blob = Files.readAllBytes(vault.resolve("cloud_key.bin"));
		final String blobText = new String(blob, StandardCharsets.ISO_8859_1);
		ok((blob.length > 40) && !blobText.contains(KEY) && !blobText.contains("WXYZ") && !blobText.contains(Base64.getEncoder().encodeToString(KEY.getBytes(StandardCharsets.UTF_8)).substring(0, 16)), "no open key in the blob");
		ok(!new String(blob, StandardCharsets.UTF_16LE).contains(KEY), "no open key in the blob (UTF-16)");
		ok(Files.readString(vault.resolve("cloud_key.url"), StandardCharsets.UTF_8).equals(_base), "address of the key saved");
		AiCloudKey.forget();
		ok(KEY.equals(AiCloudKey.read(_base)), "decrypted again from the file");
		set("CloudUrl", _base + "/other");
		ok(!AiCloud.hasKey() && has(AiCloud.block(), "другого адреса"), "another address - no key: " + AiCloud.block());
		set("CloudUrl", _base);
		ok(AiCloud.hasKey() && (AiCloud.block() == null), "back to the address - ready: " + AiCloud.block());
	}

	// ---------------------------------------------------------------- schema

	private static void schema()
	{
		section("schema cleaning and answer check");
		final String clean = AiCloudSchema.json(AiCloudSchema.clean(AiData.parseJson(SCHEMA)));
		for (String word : new String[]
		{
			"maxLength",
			"minimum",
			"maximum",
			"maxItems"
		})
		{
			ok(!clean.contains("\"" + word + "\""), "no " + word + " in the cleaned schema");
		}
		final Object tree = AiData.parseJson(clean);
		ok(Boolean.FALSE.equals(at(tree, "additionalProperties")), "additionalProperties false at the root");
		ok(Boolean.FALSE.equals(at(tree, "properties", "lookup", "additionalProperties")), "additionalProperties false in lookup");
		ok(Boolean.FALSE.equals(at(tree, "properties", "plan", "items", "additionalProperties")), "additionalProperties false in plan items");
		ok(at(tree, "properties", "feeling", "enum") instanceof List<?> l && (l.size() == 2), "enum kept");
		ok(at(tree, "required") instanceof List<?> l && (l.size() == 5), "required kept");
		final Object named = AiData.parseJson(AiCloudSchema.json(AiCloudSchema.clean(AiData.parseJson("{\"type\":\"object\",\"properties\":{\"maximum\":{\"type\":\"integer\",\"maximum\":5}}}"))));
		ok((at(named, "properties", "maximum") != null) && (at(named, "properties", "maximum", "maximum") == null), "a property named maximum kept, its limit removed");
		final Object s = AiData.parseJson(SCHEMA);
		final String good = AiCloudSchema.check(VALID, s);
		ok((good != null) && "привет".equals(AiData.getString(AiData.parseJson(good), "say", "")), "valid answer passes");
		ok(has(AiCloudSchema.check("```json\n" + VALID + "\n```", s), "привет"), "fenced answer passes");
		final String longSay = AiCloudSchema.check(VALID.replace("привет", "абвгдежзийклмнопрстуфхцчшщ"), s);
		ok((longSay != null) && AiData.getString(AiData.parseJson(longSay), "say", "").equals("абвгдежзийклмнопрсту"), "long string cut to maxLength 20");
		ok(AiData.getInt(AiData.parseJson(AiCloudSchema.check(VALID.replace("\"count\":3", "\"count\":50"), s)), "count") == 10, "integer clamped to maximum");
		ok(AiData.getInt(AiData.parseJson(AiCloudSchema.check(VALID.replace("\"count\":3", "\"count\":-4"), s)), "count") == 0, "integer clamped to minimum");
		ok(AiCloudSchema.check(VALID.replace("\"count\":3", "\"count\":2.5"), s) == null, "fraction for an integer refused");
		ok(AiCloudSchema.check(VALID.replace("calm", "happy"), s) == null, "value out of enum refused");
		ok(AiCloudSchema.check(VALID.replace("\"say\":\"привет\"", "\"say\":5"), s) == null, "wrong type refused");
		ok(AiCloudSchema.check(VALID.replace(",\"query\":\"\"", ""), s) == null, "missing nested required refused");
		ok(AiCloudSchema.check("{\"say\":\"x\",\"count\":1,\"feeling\":\"calm\",\"lookup\":{\"tool\":\"none\",\"query\":\"\"}}", s) == null, "missing required refused");
		final String three = AiCloudSchema.check(VALID.replace("[{\"action\":\"say\",\"count\":1}]", "[{\"action\":\"a\",\"count\":1},{\"action\":\"b\",\"count\":2},{\"action\":\"c\",\"count\":3}]"), s);
		ok((three != null) && (AiData.getList(AiData.parseJson(three), "plan").size() == 2), "array cut to maxItems");
		final String extra = AiCloudSchema.check(VALID.replace("{\"say\"", "{\"x\":1,\"say\""), s);
		ok((extra != null) && (AiData.get(AiData.parseJson(extra), "x") == null), "unknown key dropped");
		ok(AiCloudSchema.check("[1,2]", s) == null, "not an object refused");
		ok(AiCloudSchema.check("not json", s) == null, "not JSON refused");
	}

	// ---------------------------------------------------------------- anthropic

	private static void anthropic() throws Exception
	{
		section("kind anthropic");
		fake("{\"mode\":\"ok\",\"thinking\":true,\"text\":" + AiCloudSchema.json(VALID) + ",\"usage\":{\"in\":100,\"out\":20,\"cache_write\":50,\"cache_read\":30}}");
		clearHits();
		final String r = ask();
		ok((r != null) && "привет".equals(AiData.getString(AiData.parseJson(r), "say", "")), "answer: " + r);
		ok(!has(r, "THINKING"), "thinking block skipped");
		final List<?> h = hits();
		ok(h.size() == 1, "one request");
		final Object hit = h.get(0);
		ok("/v1/messages".equals(at(hit, "path")), "path /v1/messages");
		ok(KEY.equals(at(hit, "headers", "x-api-key")), "key in x-api-key");
		ok(AiCloud.ANTHROPIC_VERSION.equals(at(hit, "headers", "anthropic-version")) && "2026-10-21".equals(AiCloud.ANTHROPIC_VERSION), "anthropic-version 2026-10-21");
		ok(has((String) at(hit, "headers", "content-type"), "application/json"), "content-type");
		ok(at(hit, "headers", "authorization") == null, "no Authorization header");
		final Object body = at(hit, "body");
		for (String no : new String[]
		{
			"temperature",
			"top_p",
			"top_k",
			"thinking",
			"stream",
			"cache_prompt"
		})
		{
			ok(AiData.get(body, no) == null, "no " + no + " in the body");
		}
		ok(AiData.getInt(body, "max_tokens") == 2348, "max_tokens = 300 + 2048");
		ok("claude-haiku-5-5".equals(at(body, "model")), "model");
		ok(AiData.getList(body, "system").size() == 1, "one system block");
		ok("ephemeral".equals(at(body, "system", "0", "cache_control", "type")) && "text".equals(at(body, "system", "0", "type")), "system block cached");
		ok("Ты — Claude.\n\nПравила.".equals(at(body, "system", "0", "text")), "system messages joined, /no_think removed: " + at(body, "system", "0", "text"));
		final List<?> msgs = AiData.getList(body, "messages");
		ok(msgs.size() == 3, "three turns");
		ok("user".equals(at(msgs, "0", "role")) && "assistant".equals(at(msgs, "1", "role")) && "user".equals(at(msgs, "2", "role")), "first user, roles alternate");
		ok("Я здесь.".equals(at(msgs, "1", "content")) && "Привет\n\nКак дела?".equals(at(msgs, "2", "content")), "neighbours of one role joined");
		ok("low".equals(at(body, "output_config", "effort")) && "json_schema".equals(at(body, "output_config", "format", "type")), "output_config effort and format");
		final String sentSchema = AiCloudSchema.json(at(body, "output_config", "format", "schema"));
		ok(!sentSchema.contains("maxLength") && !sentSchema.contains("minimum") && Boolean.FALSE.equals(at(body, "output_config", "format", "schema", "additionalProperties")), "cleaned schema sent");
		final Object st = status();
		ok(AiData.getInt(at(st, "hour"), "in") == 180, "cache tokens counted as input (100 + 50 + 30): " + at(st, "hour"));
		ok(Math.abs(AiData.getDouble(at(st, "hour"), "usd") - 0.00002655) < 1e-9, "dollars by the table (haiku 0.10 / 0.50; the cache: written x 1.25, read x 0.1)");
		fake("{\"mode\":\"stop\",\"stop\":\"max_tokens\",\"text\":" + AiCloudSchema.json(VALID) + "}");
		ok(ask() == null, "stop_reason max_tokens -> null");
		fake("{\"mode\":\"stop\",\"stop\":\"refusal\",\"text\":" + AiCloudSchema.json(VALID) + "}");
		ok(ask() == null, "stop_reason refusal -> null");
		fake("{\"mode\":\"garbage\"}");
		ok(ask() == null, "garbage -> null");
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json(VALID.replace("привет", "абвгдежзийклмнопрстуфхцчшщ")) + "}");
		final String cut = ask();
		ok((cut != null) && AiData.getString(AiData.parseJson(cut), "say", "").length() == 20, "long string from the service cut");
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json(VALID.replace("calm", "happy")) + "}");
		ok(ask() == null, "answer out of the schema -> null");
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json(VALID) + "}");
	}

	// ---------------------------------------------------------------- errors

	private static void errors() throws Exception
	{
		section("errors, blocks, pauses");
		ok(ask() != null, "ready before the errors");
		fake("{\"mode\":\"http\",\"status\":401}");
		ok(ask() == null, "401 -> null");
		ok(has(AiCloud.block(), "ключ не подходит"), "401 blocks: " + AiCloud.block());
		clearHits();
		ok((ask() == null) && hits().isEmpty(), "blocked - no request");
		ok(has(AiCloud.applySettings(Map.of("CloudTimeoutSeconds", "5")), "\"ok\":true") && (AiCloud.block() == null), "settings saved from the page lift the block");
		fake("{\"mode\":\"http\",\"status\":403}");
		ask();
		ok(has(AiCloud.block(), "ключ не подходит"), "403 blocks");
		ok(AiCloud.saveKey(KEY) == null && (AiCloud.block() == null), "a saved key lifts the block");
		fake("{\"mode\":\"http\",\"status\":402}");
		ask();
		ok(has(AiCloud.block(), "оплата"), "402 blocks: " + AiCloud.block());
		set("CloudModel", "claude-sonnet-5-5");
		ok(AiCloud.block() == null, "another model in life.ini lifts the block");
		set("CloudModel", "claude-haiku-5-5");
		ok(AiCloud.block() == null, "and it stays lifted");
		fake("{\"mode\":\"http\",\"status\":404}");
		ask();
		ok(has(AiCloud.block(), "модель не найдена"), "404 blocks: " + AiCloud.block());
		lift();
		fake("{\"mode\":\"http\",\"status\":429,\"retry_after\":2}");
		ask();
		ok(has(AiCloud.block(), "пауза до"), "429 pauses: " + AiCloud.block());
		_now += 1_000;
		ok(AiCloud.block() != null, "still paused after 1 s");
		_now += 1_500;
		ok(AiCloud.block() == null, "pause over after retry-after 2 s");
		fake("{\"mode\":\"http\",\"status\":429}");
		ask();
		_now += 59_000;
		ok(AiCloud.block() != null, "429 without retry-after - still paused after 59 s");
		_now += 2_000;
		ok(AiCloud.block() == null, "429 without retry-after - 60 s");
		fake("{\"mode\":\"http\",\"status\":500}");
		ask();
		ask();
		ok(AiCloud.block() == null, "two 500 - no pause yet");
		ask();
		ok(has(AiCloud.block(), "пауза до"), "three 500 in a row - pause: " + AiCloud.block());
		_now += 299_000;
		ok(AiCloud.block() != null, "still paused after 4:59");
		_now += 2_000;
		ok(AiCloud.block() == null, "pause of 5 minutes over");
		ask();
		ask();
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json(VALID) + "}");
		ok(ask() != null, "a good answer between failures");
		fake("{\"mode\":\"http\",\"status\":500}");
		ask();
		ok(AiCloud.block() == null, "a good answer reset the counter");
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json(VALID) + "}");
		ask();
		fake("{\"mode\":\"http\",\"status\":504}");
		ask();
		fake("{\"mode\":\"http\",\"status\":529}");
		ask();
		fake("{\"mode\":\"slow\",\"delay\":7,\"text\":" + AiCloudSchema.json(VALID) + "}");
		final long started = System.currentTimeMillis();
		ok(ask() == null, "slow service -> null");
		final long took = System.currentTimeMillis() - started;
		ok((took >= 4_500) && (took < 6_900), "timeout 5 s kept (" + took + " ms)");
		ok(has(AiCloud.block(), "пауза до") && has(AiCloud.block(), "таймаут"), "504 + 529 + timeout - pause: " + AiCloud.block());
		ok(has(AiCloud.statusJson(), "таймаут 5 с"), "timeout in the recent list");
		_now += 301_000;
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json(VALID) + "}");
		ask();
		fake("{\"mode\":\"http\",\"status\":400,\"error\":\"bad request XYZ " + KEY + " tail\"}");
		ok(ask() == null, "other 400 -> null");
		ok(LOGS.stream().anyMatch(l -> l.contains("bad request XYZ") && l.contains("***")), "first chars of the error logged, the key masked");
		ok(AiCloud.block() == null, "one 400 - no pause");
		// A connection failure: a port nobody listens on (the key saved for that address).
		final int closed;
		try (java.net.ServerSocket socket = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()))
		{
			closed = socket.getLocalPort();
		}
		set("CloudUrl", "http://127.0.0.1:" + closed);
		ok(AiCloud.saveKey(KEY) == null, "key for the dead address");
		ok(ask() == null, "connection failure -> null");
		ok(has(AiCloud.statusJson(), "сбой связи"), "connection failure in the recent list");
		set("CloudUrl", _base);
		ok(AiCloud.saveKey(KEY) == null, "key back for the fake");
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json(VALID) + "}");
		ok(ask() != null, "ready again");
	}

	// ---------------------------------------------------------------- openai

	private static void openai() throws Exception
	{
		section("kind openai");
		set("CloudKind", "openai");
		set("CloudUrl", _base + "/openai/v1");
		ok(AiCloud.saveKey(KEY) == null, "key for the openai address");
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json(VALID) + "}");
		clearHits();
		ok(ask() != null, "answer");
		Object hit = last();
		ok("/openai/v1/chat/completions".equals(at(hit, "path")), "path /chat/completions: " + at(hit, "path"));
		ok(("Bearer " + KEY).equals(at(hit, "headers", "authorization")) && (at(hit, "headers", "x-api-key") == null), "key in Authorization: Bearer");
		Object body = at(hit, "body");
		ok(Math.abs(AiData.getDouble(body, "temperature") - 0.7) < 1e-9 && (AiData.getInt(body, "max_tokens") == 300), "temperature and max_tokens");
		ok("json_schema".equals(at(body, "response_format", "type")) && "reply".equals(at(body, "response_format", "json_schema", "name")), "response_format json_schema named reply");
		ok(Boolean.FALSE.equals(at(body, "response_format", "json_schema", "schema", "additionalProperties")) && !AiCloudSchema.json(at(body, "response_format")).contains("maxLength"), "cleaned schema");
		ok(AiData.getList(body, "messages").size() == 5 && "Ты — Claude.".equals(at(body, "messages", "0", "content")) && "assistant".equals(at(body, "messages", "2", "role")), "messages as they are, /no_think removed");
		fake("{\"mode\":\"reject_schema\",\"text\":" + AiCloudSchema.json(VALID) + "}");
		clearHits();
		ok(ask() != null, "json_schema refused -> answer by json_object");
		List<?> h = hits();
		ok(h.size() == 2 && "json_schema".equals(at(h, "0", "body", "response_format", "type")) && "json_object".equals(at(h, "1", "body", "response_format", "type")), "two requests: json_schema, then json_object");
		ok(has((String) at(h, "1", "body", "messages", "0", "content"), "\"additionalProperties\":false"), "schema text in the system message");
		clearHits();
		ok((ask() != null) && (hits().size() == 1) && "json_object".equals(at(last(), "body", "response_format", "type")), "json_object remembered");
		fake("{\"mode\":\"reject_max_tokens\",\"text\":" + AiCloudSchema.json(VALID) + "}");
		clearHits();
		ok(ask() != null, "max_tokens refused -> answer");
		h = hits();
		ok(h.size() == 2 && (at(h, "1", "body", "max_completion_tokens") != null) && (at(h, "1", "body", "max_tokens") == null), "repeat with max_completion_tokens");
		clearHits();
		ask();
		ok(hits().size() == 1, "max_completion_tokens remembered");
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json(VALID) + "}");
	}

	// ---------------------------------------------------------------- limits

	private static void limits() throws Exception
	{
		section("limits (hour / day / dollars)");
		AiCloud.resetUsage();
		_now += 3_600_000;
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json(VALID) + ",\"usage\":{\"in\":600,\"out\":500}}");
		set("CloudTokensPerHour", "1000");
		ok(ask() != null, "first request under the hour limit");
		ok(has(AiCloud.block(), "лимит токенов за час"), "hour limit: " + AiCloud.block());
		clearHits();
		ok((ask() == null) && hits().isEmpty(), "over the limit - no request");
		_now += 3_600_000;
		ok(AiCloud.block() == null, "next hour - free");
		set("CloudTokensPerHour", "0");
		set("CloudTokensPerDay", "3000");
		ask();
		ok(AiCloud.block() == null, "2 200 of 3 000 a day");
		ask();
		ok(has(AiCloud.block(), "лимит токенов за сутки"), "day limit: " + AiCloud.block());
		_now += 25 * 3_600_000L;
		ok(AiCloud.block() == null, "a day later - free");
		set("CloudTokensPerDay", "0");
		set("CloudPriceIn", "10");
		set("CloudPriceOut", "10");
		set("CloudUsdPerDay", "0.01");
		ask();
		ok(has(AiCloud.block(), "лимит $ за сутки"), "dollar limit (0.011 of 0.01): " + AiCloud.block());
		_now += 25 * 3_600_000L;
		ok(AiCloud.block() == null, "a day later - free");
		set("CloudUsdPerDay", "0");
		set("CloudPriceIn", "0");
		set("CloudPriceOut", "0");
		set("CloudModel", "gpt-test");
		final Object st = status();
		ok(has((String) at(st, "priceNote"), "цена не задана") && Boolean.FALSE.equals(at(st, "price", "known")), "unknown model - price not set");
		set("CloudModel", "claude-haiku-5-5");
		ok((at(status(), "priceNote") == null) && Boolean.TRUE.equals(at(status(), "price", "known")), "table model - price known");
	}

	// ---------------------------------------------------------------- usage file

	private static void usageFile() throws Exception
	{
		section("usage file");
		final Path file = AiCloudUsage.USAGE;
		AiCloud.resetUsage();
		ok(!Files.exists(file) && (AiCloud.block() == null), "reset - no file, ready");
		ok(AiData.getInt(at(status(), "day"), "requests") == 0, "no file - zero");
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json(VALID) + ",\"usage\":{\"in\":7,\"out\":3}}");
		ask();
		Object root = AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8));
		ok(AiData.getInt(root, "format") == 1, "format 1");
		final String hourNow = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH").format(Instant.ofEpochMilli(_now).atZone(ZoneOffset.UTC));
		ok(AiData.getList(root, "hours").size() == 1 && hourNow.equals(at(root, "hours", "0", "hour")) && (AiData.getInt(at(root, "hours", "0"), "requests") == 1) && (AiData.getInt(at(root, "hours", "0"), "in") == 7), "one UTC hour written: " + at(root, "hours"));
		ok(!Files.exists(file.resolveSibling("cloud_usage.json.tmp")), "no temp file left");
		AiCloud.reloadUsage();
		ok(AiData.getInt(at(status(), "day"), "requests") == 1, "read back after a reload");
		_now += 30 * 3_600_000L;
		ask();
		root = AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8));
		ok(AiData.getList(root, "hours").size() == 1, "hours older than 24 h dropped");
		Files.writeString(file, "{\"format\":1,\"hours\":[{broken", StandardCharsets.UTF_8);
		AiCloud.reloadUsage();
		ok(has(AiCloud.block(), "битый"), "broken file blocks: " + AiCloud.block());
		clearHits();
		ok((ask() == null) && hits().isEmpty(), "broken - no request");
		ok(Files.readString(file, StandardCharsets.UTF_8).contains("broken"), "broken file kept");
		final long nextDay = ((_now / 86_400_000L) + 1) * 86_400_000L + 60_000L;
		_now = nextDay;
		ok(AiCloud.block() == null, "the UTC day changed - free");
		ok(Files.exists(file.resolveSibling("cloud_usage.json.bad")), "broken file moved aside");
		ask();
		ok(AiData.getInt(AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8)), "format") == 1, "new file written");
		Files.writeString(file, "[]", StandardCharsets.UTF_8);
		AiCloud.reloadUsage();
		ok(has(AiCloud.block(), "битый"), "not an object - broken");
		AiCloud.resetUsage();
		ok((AiCloud.block() == null) && !Files.exists(file), "reset lifts the broken file");
		Files.writeString(file, "{\"format\":2,\"hours\":[]}", StandardCharsets.UTF_8);
		AiCloud.reloadUsage();
		ok(has(AiCloud.block(), "битый"), "unknown format - broken");
		AiCloud.resetUsage();
		ok(AiCloud.block() == null, "reset again");
	}

	// ---------------------------------------------------------------- strong model

	private static void strong() throws Exception
	{
		section("strong model");
		set("CloudKind", "anthropic");
		set("CloudUrl", _base);
		ok(AiCloud.saveKey(KEY) == null, "key for anthropic again");
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json(VALID) + "}");
		ok(!AiCloud.isStrong("Claude") && AiCloud.strongReady(), "off by default, strong ready");
		AiCloud.setStrong("Claude", true);
		ok(AiCloud.isStrong("claude"), "on (name in any case)");
		ok(!AiCloud.isStrong("Other"), "only for this bot");
		ask();
		ok("claude-opus-5-5".equals(at(last(), "body", "model")), "the strong model asked");
		_now += 9 * 60_000L;
		ask();
		ok("claude-opus-5-5".equals(at(last(), "body", "model")), "9 min later - still strong");
		_now += 9 * 60_000L;
		ok(AiCloud.isStrong("Claude"), "a request kept it on (9 min after the last request)");
		_now += 2 * 60_000L;
		ok(!AiCloud.isStrong("Claude"), "off after 10 minutes without requests");
		ask();
		ok("claude-haiku-5-5".equals(at(last(), "body", "model")), "back to the fast model");
		AiCloud.setStrong("Claude", true);
		AiCloud.setStrong("Claude", false);
		ok(!AiCloud.isStrong("Claude"), "switched off by hand");
	}

	// ---------------------------------------------------------------- the settings page

	private static void page() throws Exception
	{
		section("settings page");
		Object st = status();
		ok(Boolean.TRUE.equals(at(st, "ready")) && (at(st, "reason") == null), "ready in the status");
		ok("задан".equals(at(st, "key")) && !AiCloud.statusJson().contains("WXYZ"), "key in the status - only \"set\"");
		final List<?> recent = AiData.getList(st, "recent");
		ok(recent.size() == 20, "last 20 requests: " + recent.size());
		ok(recent.stream().allMatch(r -> (r instanceof Map<?, ?> m) && m.keySet().equals(java.util.Set.of("time", "bot", "what", "model", "in", "out", "ms", "result"))), "recent entries without texts");
		ok(recent.stream().allMatch(r -> "Claude".equals(((Map<?, ?>) r).get("bot")) || "-".equals(((Map<?, ?>) r).get("bot"))), "recent entries say whose request it was");
		oneDoor();
		ok(!AiCloud.statusJson().contains(KEY) && !AiCloud.statusJson().contains("привет"), "no key and no answer text in the status");
		clearHits();
		final Object models = AiData.parseJson(AiCloud.models());
		ok(Boolean.TRUE.equals(at(models, "ok")) && AiData.getList(models, "models").contains("claude-opus-5-5"), "models of anthropic: " + models);
		ok("/v1/models?limit=1000".equals(at(last(), "path")) && KEY.equals(at(last(), "headers", "x-api-key")), "GET /v1/models with x-api-key");
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json("{\"word\":\"готово\"}") + "}");
		ok(has(AiCloud.test(false), "OK: claude-haiku-5-5"), "test of the fast model: " + AiCloud.test(false));
		ok(has(AiCloud.test(true), "OK: claude-opus-5-5") && "claude-opus-5-5".equals(at(last(), "body", "model")), "test of the strong model");
		set("CloudEnabled", "false");
		ok(has(AiCloud.block(), "выключено") && has(AiCloud.test(false), "OK"), "disabled - not ready, the test still works");
		set("CloudEnabled", "true");
		fake("{\"mode\":\"http\",\"status\":401}");
		ok(has(AiCloud.test(false), "HTTP 401"), "test shows the error");
		lift();
		fake("{\"mode\":\"ok\",\"text\":" + AiCloudSchema.json(VALID) + "}");
		ok(has(AiCloud.applySettings(Map.of("CloudKind", "gemini")), "\"ok\":false") && AiCloudSettings.kind().equals("anthropic"), "unknown kind refused, nothing written");
		ok(has(AiCloud.applySettings(Map.of("PanelWidth", 620d)), "\"ok\":false"), "non-cloud key refused");
		ok(has(AiCloud.applySettings(Map.of("CloudUrl", "http://example.com")), "\"ok\":false"), "http address refused");
		ok(has(AiCloud.applySettings(Map.of("CloudTimeoutSeconds", 3d)), "\"ok\":false"), "timeout under 5 refused");
		final Map<String, Object> good = new LinkedHashMap<>();
		good.put("CloudEffort", "high");
		good.put("CloudUsdPerDay", 0.25d);
		good.put("CloudTokensPerHour", 500000d);
		ok(has(AiCloud.applySettings(good), "\"ok\":true"), "good settings written");
		ok(AiCloudSettings.effort().equals("high") && (AiCloudSettings.usdPerDay() == 0.25) && (AiCloudSettings.tokensPerHour() == 500000), "read back");
		final String ini = Files.readString(Path.of("data", "aibots", "life.ini"), StandardCharsets.UTF_8);
		ok(ini.contains("CloudUsdPerDay = 0.25") && ini.contains("CloudTokensPerHour = 500000"), "written as numbers");
		ask();
		ok("high".equals(at(last(), "body", "output_config", "effort")), "effort sent");
		ok(AiCloud.clearKey(), "key cleared");
		ok(!AiCloud.hasKey() && !Files.exists(AiCloudKey.dir().resolve("cloud_key.bin")) && has(AiCloud.block(), "ключ не задан"), "no key file, not ready");
		clearHits();
		ok((ask() == null) && hits().isEmpty(), "no key - no request");
	}

	private static void logs()
	{
		section("logs");
		ok(!LOGS.isEmpty(), "log lines caught: " + LOGS.size());
		ok(LOGS.stream().noneMatch(l -> l.contains(KEY) || l.contains("Bearer") || l.contains(CANARY)), "no key in the logs");
	}

	// ---------------------------------------------------------------- defaults of Cloud* = DEFAULT_CONFIG of AiLife

	private static void defaults() throws Exception
	{
		section("Cloud* defaults");
		final java.lang.reflect.Field field = AiLife.class.getDeclaredField("DEFAULT_CONFIG");
		field.setAccessible(true);
		final Map<String, String> template = new LinkedHashMap<>();
		for (String line : ((String) field.get(null)).split("\r\n"))
		{
			final int eq = line.indexOf('=');
			if (!line.startsWith("#") && (eq > 0) && line.startsWith("Cloud"))
			{
				template.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
			}
		}
		ok(template.size() == 21, "21 Cloud* keys in DEFAULT_CONFIG: " + template.size());
		// Every key away from its default, then the file without the Cloud* lines: AiLife appends them again with the defaults.
		final Map<String, String> other = new LinkedHashMap<>();
		other.put("CloudEnabled", "true");
		other.put("CloudKind", "openai");
		other.put("CloudUrl", "https://example.org/v1");
		other.put("CloudModel", "x-1");
		other.put("CloudStrongModel", "x-2");
		other.put("CloudEffort", "max");
		other.put("CloudTimeoutSeconds", "60");
		other.put("CloudTokensPerHour", "7");
		other.put("CloudTokensPerDay", "8");
		other.put("CloudUsdPerDay", "9");
		other.put("CloudTutorUsdPerHour", "0.3");
		other.put("CloudTutorUsdPerDay", "4");
		other.put("CloudTutorAll", "true");
		other.put("CloudTutorDrives", "2");
		other.put("CloudAgent", "false");
		other.put("CloudAgentSteps", "40");
		other.put("CloudPriceIn", "1");
		other.put("CloudPriceOut", "2");
		other.put("CloudStrongPriceIn", "3");
		other.put("CloudStrongPriceOut", "4");
		other.put("CloudStrongMinutes", "5");
		ok(other.keySet().equals(template.keySet()), "the test covers every Cloud* key");
		for (Map.Entry<String, String> e : other.entrySet())
		{
			set(e.getKey(), e.getValue());
		}
		ok(!same(template, current()), "all Cloud* away from the defaults");
		final Path ini = Path.of("data", "aibots", "life.ini");
		final String text = Files.readString(ini, StandardCharsets.UTF_8);
		Files.writeString(ini, text.replaceAll("(?m)^CloudModel\\s*=.*\\r?\\n", ""), StandardCharsets.UTF_8);
		set("PanelWidth", "950");
		ok(AiCloudSettings.model().equals(template.get("CloudModel")), "CloudModel removed from life.ini reads as its default: " + AiCloudSettings.model());
		ok(AiCloudSettings.kind().equals("openai"), "the other keys keep their values");
		AiCloudSettings.reading(); // the reset before a read of the file, with no line read after it
		final Map<String, String> now = current();
		ok(same(template, now), "defaults of AiCloudSettings = DEFAULT_CONFIG: " + now);
	}

	private static Map<String, String> current()
	{
		final Map<String, String> m = new LinkedHashMap<>();
		m.put("CloudEnabled", String.valueOf(AiCloudSettings.enabled()));
		m.put("CloudKind", AiCloudSettings.kind());
		m.put("CloudUrl", AiCloudSettings.url());
		m.put("CloudModel", AiCloudSettings.model());
		m.put("CloudStrongModel", AiCloudSettings.strongModel());
		m.put("CloudEffort", AiCloudSettings.effort());
		m.put("CloudTimeoutSeconds", String.valueOf(AiCloudSettings.timeoutSeconds()));
		m.put("CloudTokensPerHour", String.valueOf(AiCloudSettings.tokensPerHour()));
		m.put("CloudTokensPerDay", String.valueOf(AiCloudSettings.tokensPerDay()));
		m.put("CloudUsdPerDay", String.valueOf(AiCloudSettings.usdPerDay()));
		m.put("CloudTutorUsdPerHour", String.valueOf(AiCloudSettings.tutorUsdPerHour()));
		m.put("CloudTutorUsdPerDay", String.valueOf(AiCloudSettings.tutorUsdPerDay()));
		m.put("CloudTutorAll", String.valueOf(AiCloudSettings.tutorAll()));
		m.put("CloudTutorDrives", String.valueOf(AiCloudSettings.tutorDrives()));
		m.put("CloudAgent", String.valueOf(AiCloudSettings.agentOn()));
		m.put("CloudAgentSteps", String.valueOf(AiCloudSettings.agentSteps()));
		m.put("CloudPriceIn", String.valueOf(AiCloudSettings.priceIn()));
		m.put("CloudPriceOut", String.valueOf(AiCloudSettings.priceOut()));
		m.put("CloudStrongPriceIn", String.valueOf(AiCloudSettings.strongPriceIn()));
		m.put("CloudStrongPriceOut", String.valueOf(AiCloudSettings.strongPriceOut()));
		m.put("CloudStrongMinutes", String.valueOf(AiCloudSettings.strongMinutes()));
		return m;
	}

	/** Every key equal (numbers by value, words without case). */
	private static boolean same(Map<String, String> a, Map<String, String> b)
	{
		for (Map.Entry<String, String> e : a.entrySet())
		{
			final String x = e.getValue();
			final String y = b.get(e.getKey());
			if (y == null)
			{
				return false;
			}
			boolean equal;
			try
			{
				equal = Double.parseDouble(x) == Double.parseDouble(y);
			}
			catch (NumberFormatException ex)
			{
				equal = x.equalsIgnoreCase(y);
			}
			if (!equal)
			{
				return false;
			}
		}
		return true;
	}

	// ---------------------------------------------------------------- the family's borders, by the text of the sources

	private static void sources(String srcDir) throws Exception
	{
		section("family borders (sources)");
		final String[] inner =
		{
			"AiCloudSchema.",
			"AiCloudUsage.",
			"AiCloudSettings.",
			"AiCloudKey."
		};
		int lifeLines = 0;
		int otherLines = 0;
		final List<String> readers = new ArrayList<>();
		int family = 0;
		try (java.util.stream.Stream<Path> files = Files.list(Path.of(srcDir)))
		{
			for (Path file : files.filter(f -> f.getFileName().toString().endsWith(".java")).sorted().toList())
			{
				final String name = file.getFileName().toString();
				final List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
				if (lines.stream().anyMatch(l -> l.contains("AiCloudKey.read")))
				{
					readers.add(name);
				}
				if (name.startsWith("AiCloud"))
				{
					family++;
					ok(lines.size() <= FILE_LIMIT, name + " has " + lines.size() + " lines (limit " + FILE_LIMIT + ")");
					continue;
				}
				for (String line : lines)
				{
					for (String word : inner)
					{
						if (line.contains(word))
						{
							if (name.equals("AiLife.java"))
							{
								lifeLines++;
							}
							else
							{
								otherLines++;
								System.out.println("  outside the family: " + name + ": " + line.trim());
							}
							break;
						}
					}
				}
				if (name.equals("AiLife.java"))
				{
					ok(lines.stream().noneMatch(l -> l.contains("_cloud") || l.matches(".*static \\w+ cloud\\w*\\(.*")), "no cloud fields or getters left in AiLife");
				}
			}
		}
		ok(family == 5, "five files of the family: " + family);
		ok(otherLines == 0, "no family class but AiCloud called from outside the family");
		ok(lifeLines == 1, "one delegate line in AiLife.java: " + lifeLines);
		ok(readers.equals(List.of("AiCloud.java")), "AiCloudKey.read only in AiCloud.java: " + readers);
	}
}
