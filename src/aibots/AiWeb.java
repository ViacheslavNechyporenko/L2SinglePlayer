/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Agent settings (data/aibots/agent.ini) and the quiet web search of the LLM tools, with a local cache. No Mobius core API here.
 * Companion (09.12, ADR-0037): "the elders" - the owner asks his companion what the world says about something; the answer is a web search
 * retold as a rumor (only Player getters and methods of the module: AiSocial, AiLlm, AiBotManager).
 */
package org.l2jmobius.gameserver.aibots;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * Web search for the "web" tool: when the knowledge base has no answer, the model may look it up like a player googles.
 * <ul>
 * <li>Providers: DuckDuckGo HTML page (no key, default) or the Brave Search API (free key, {@code BraveApiKey} in agent.ini).</li>
 * <li>Every query gets {@code WebQueryPrefix} ("Lineage 2 Interlude") so answers are about this chronicle, not High Five / Essence.</li>
 * <li>Answers are titles + snippets of the first results (no page download), at most {@value #MAX_ANSWER} characters.</li>
 * <li>Cache: {@code data/aibots/web_cache.txt} (query, time, answer per line). The same question is not searched twice in
 * {@value #CACHE_DAYS} days, and {@link AiKb#lookup} also searches the cache - what one bot found, all bots know.</li>
 * <li>At most one request per {@value #MIN_GAP_MS} ms, timeout {@value #TIMEOUT_S} s; failures return a short reason.</li>
 * </ul>
 */
final class AiWeb
{
	private static final Logger LOGGER = Logger.getLogger(AiWeb.class.getName());
	private static final Path CONFIG = Path.of("data", "aibots", "agent.ini");
	private static final Path CACHE = Path.of("data", "aibots", "web_cache.txt");
	private static final int MAX_ANSWER = 900;
	private static final int RESULTS = 4;
	private static final long MIN_GAP_MS = 5000;
	private static final int TIMEOUT_S = 8;
	private static final int CACHE_DAYS = 30;
	private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36";
	private static final String DEFAULT_CONFIG = String.join("\r\n", //
		"# AI bots: LLM agent settings (read on start and by //aibot reload)", //
		"# How many tool calls (kb = knowledge base, shop = shops nearby, status = own bag, web = internet) the model may make", //
		"# before answering. 0 = no tools. Each call costs one more model request (~2 s).", //
		"MaxLookups = 2", //
		"# Web search when the knowledge base has no answer: ddg (DuckDuckGo, no key), brave (Brave Search API, needs a key), off", //
		"WebSearch = ddg", //
		"# Free key from https://api.search.brave.com (only for WebSearch = brave). Stays on this PC.", //
		"BraveApiKey =", //
		"# Added to every web query so results are about this chronicle", //
		"WebQueryPrefix = Lineage 2 Interlude");
	private static final Pattern DDG_LINK = Pattern.compile("class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", Pattern.DOTALL);
	private static final Pattern DDG_SNIPPET = Pattern.compile("class=\"result__snippet\"[^>]*>(.*?)</a>", Pattern.DOTALL);

	/** One cached answer. */
	private record Cached(String query, long time, String answer, String norm)
	{
	}

	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(TIMEOUT_S)).followRedirects(HttpClient.Redirect.NORMAL).build();
	private static final List<Cached> CACHED = new ArrayList<>();
	private static volatile int _maxLookups = 2;
	private static volatile String _provider = "ddg";
	private static volatile String _braveKey = "";
	private static volatile String _prefix = "Lineage 2 Interlude";
	private static long _lastRequest;

	private AiWeb()
	{
	}

	// ---------------------------------------------------------------- settings

	/** Reads (or creates) agent.ini and the web cache. Called by AiBotManager.init and //aibot reload. */
	static synchronized void init()
	{
		try
		{
			if (!Files.exists(CONFIG))
			{
				Files.createDirectories(CONFIG.getParent());
				Files.writeString(CONFIG, DEFAULT_CONFIG, StandardCharsets.UTF_8);
			}
			for (String raw : Files.readAllLines(CONFIG, StandardCharsets.UTF_8))
			{
				final String line = raw.trim();
				final int eq = line.indexOf('=');
				if (line.isEmpty() || line.startsWith("#") || (eq <= 0))
				{
					continue;
				}
				final String key = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
				final String value = line.substring(eq + 1).trim();
				switch (key)
				{
					case "maxlookups" -> _maxLookups = Math.max(0, Math.min(4, parseInt(value, 2)));
					case "websearch" -> _provider = value.toLowerCase(Locale.ROOT);
					case "braveapikey" -> _braveKey = value;
					case "webqueryprefix" -> _prefix = value;
					default ->
					{
					}
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiWeb: cannot read " + CONFIG.toAbsolutePath() + ": " + e.getMessage());
		}
		loadCache();
		LOGGER.info("AiWeb: MaxLookups " + _maxLookups + ", web search " + _provider + (_provider.equals("brave") && _braveKey.isEmpty() ? " (NO KEY - off)" : "") + ", cache " + CACHED.size() + " answer(s).");
	}

	private static int parseInt(String value, int def)
	{
		try
		{
			return Integer.parseInt(value);
		}
		catch (NumberFormatException e)
		{
			return def;
		}
	}

	static int maxLookups()
	{
		return _maxLookups;
	}

	static boolean enabled()
	{
		return _provider.equals("ddg") || (_provider.equals("brave") && !_braveKey.isEmpty());
	}

	// ---------------------------------------------------------------- cache

	private static void loadCache()
	{
		synchronized (CACHED)
		{
			CACHED.clear();
			try
			{
				if (!Files.exists(CACHE))
				{
					return;
				}
				final long oldest = System.currentTimeMillis() - (CACHE_DAYS * 86_400_000L);
				for (String line : Files.readAllLines(CACHE, StandardCharsets.UTF_8))
				{
					final String[] parts = line.split("\t", 3);
					if (parts.length == 3)
					{
						final long time = parseLong(parts[1]);
						if (time >= oldest)
						{
							CACHED.add(new Cached(parts[0], time, parts[2], AiKb.norm(parts[0] + " " + parts[2])));
						}
					}
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiWeb: cannot read " + CACHE.toAbsolutePath() + ": " + e.getMessage());
			}
		}
	}

	private static long parseLong(String value)
	{
		try
		{
			return Long.parseLong(value.trim());
		}
		catch (NumberFormatException e)
		{
			return 0;
		}
	}

	private static void remember(String query, String answer)
	{
		final long now = System.currentTimeMillis();
		synchronized (CACHED)
		{
			CACHED.add(new Cached(query, now, answer, AiKb.norm(query + " " + answer)));
			try
			{
				Files.createDirectories(CACHE.getParent());
				Files.writeString(CACHE, oneLine(query) + "\t" + now + "\t" + oneLine(answer) + "\r\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiWeb: cannot write " + CACHE.toAbsolutePath() + ": " + e.getMessage());
			}
		}
	}

	private static String oneLine(String text)
	{
		return text.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
	}

	/** Cached answers whose query/answer contain most of the words (for AiKb.lookup), newest first. */
	static List<String> searchCache(List<String> words, int limit)
	{
		final List<String> out = new ArrayList<>();
		if (words.isEmpty())
		{
			return out;
		}
		synchronized (CACHED)
		{
			for (int i = CACHED.size() - 1; (i >= 0) && (out.size() < limit); i--)
			{
				final Cached c = CACHED.get(i);
				int matched = 0;
				for (String w : words)
				{
					if ((" " + c.norm() + " ").contains(" " + w + " "))
					{
						matched++;
					}
				}
				if ((matched * 10) >= (words.size() * 7))
				{
					out.add("«" + c.query() + "»: " + (c.answer().length() > 400 ? c.answer().substring(0, 399) + "…" : c.answer()));
				}
			}
		}
		return out;
	}

	private static String cachedExact(String query)
	{
		final String q = AiKb.norm(query);
		synchronized (CACHED)
		{
			for (int i = CACHED.size() - 1; i >= 0; i--)
			{
				if (AiKb.norm(CACHED.get(i).query()).equals(q))
				{
					return CACHED.get(i).answer();
				}
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- search

	/**
	 * Searches the web (or the cache) for the model. Runs on the LLM worker thread (blocking, up to ~{@value #TIMEOUT_S} s).
	 * @param bot bot name for the debug log
	 * @param query the model's question
	 * @return answer text for the model (results or a short reason why there are none)
	 */
	static String search(String bot, String query)
	{
		if (!enabled())
		{
			return "поиск в интернете выключен (agent.ini WebSearch)";
		}
		final String cached = cachedExact(query);
		if (cached != null)
		{
			if (AiDebugLog.on(bot))
			{
				AiDebugLog.log(bot, "LLM", "web \"" + query + "\": from cache");
			}
			return cached;
		}
		synchronized (AiWeb.class)
		{
			final long wait = (_lastRequest + MIN_GAP_MS) - System.currentTimeMillis();
			if (wait > 0)
			{
				try
				{
					Thread.sleep(wait);
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
					return "поиск прерван";
				}
			}
			_lastRequest = System.currentTimeMillis();
		}
		final String full = (_prefix.isEmpty() ? "" : _prefix + " ") + query;
		final long started = System.currentTimeMillis();
		try
		{
			final List<String[]> results = _provider.equals("brave") ? brave(full) : duckDuckGo(bot, full);
			if (AiDebugLog.on(bot))
			{
				AiDebugLog.log(bot, "LLM", "web " + _provider + " \"" + full + "\": " + results.size() + " result(s) in " + (System.currentTimeMillis() - started) + " ms");
			}
			if (results.isEmpty())
			{
				return "в интернете ничего не нашлось";
			}
			final StringBuilder sb = new StringBuilder();
			for (String[] r : results)
			{
				final String line = "- " + r[0] + ": " + r[2] + " (" + host(r[1]) + ")\n";
				if ((sb.length() + line.length()) > MAX_ANSWER)
				{
					break;
				}
				sb.append(line);
			}
			final String answer = sb.toString().trim();
			remember(query, answer);
			return answer;
		}
		catch (Exception e)
		{
			if (AiDebugLog.on(bot))
			{
				AiDebugLog.log(bot, "LLM", "web " + _provider + " \"" + full + "\" FAILED after " + (System.currentTimeMillis() - started) + " ms: " + e);
			}
			return "интернет сейчас недоступен (" + e.getClass().getSimpleName() + ")";
		}
	}

	/** DuckDuckGo HTML results: [title, url, snippet]. */
	private static List<String[]> duckDuckGo(String bot, String query) throws Exception
	{
		final URI uri = URI.create("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8) + "&kl=wt-wt");
		final HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(TIMEOUT_S)).header("User-Agent", USER_AGENT).header("Accept", "text/html").header("Accept-Language", "ru,en;q=0.8").GET().build();
		final HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		final String html = response.body();
		final List<String[]> out = new ArrayList<>();
		final Matcher links = DDG_LINK.matcher(html);
		final Matcher snippets = DDG_SNIPPET.matcher(html);
		while (links.find() && (out.size() < RESULTS))
		{
			String url = links.group(1).replace("&amp;", "&");
			final int uddg = url.indexOf("uddg=");
			if (uddg >= 0)
			{
				final int end = url.indexOf('&', uddg);
				url = URLDecoder.decode(url.substring(uddg + 5, end < 0 ? url.length() : end), StandardCharsets.UTF_8);
			}
			final String snippet = snippets.find() ? text(snippets.group(1)) : "";
			if (url.contains("duckduckgo.com/y.js"))
			{
				continue; // Advertisement.
			}
			out.add(new String[]
			{
				text(links.group(2)),
				url,
				snippet
			});
		}
		if (out.isEmpty() && AiDebugLog.on(bot))
		{
			AiDebugLog.log(bot, "LLM", "web ddg: HTTP " + response.statusCode() + ", " + html.length() + " chars, no results parsed" + (html.contains("anomaly") ? " (DuckDuckGo asks for a captcha - try WebSearch = brave)" : "") + ", start: " + oneLine(html.substring(0, Math.min(300, html.length()))));
		}
		return out;
	}

	/** Brave Search API results: [title, url, snippet]. */
	private static List<String[]> brave(String query) throws Exception
	{
		final URI uri = URI.create("https://api.search.brave.com/res/v1/web/search?count=" + RESULTS + "&q=" + URLEncoder.encode(query, StandardCharsets.UTF_8));
		final HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(TIMEOUT_S)).header("Accept", "application/json").header("X-Subscription-Token", _braveKey).GET().build();
		final HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (response.statusCode() != 200)
		{
			throw new IllegalStateException("HTTP " + response.statusCode());
		}
		final List<String[]> out = new ArrayList<>();
		for (Object r : AiData.getList(AiData.get(AiData.parseJson(response.body()), "web"), "results"))
		{
			if (out.size() < RESULTS)
			{
				out.add(new String[]
				{
					text(AiData.getString(r, "title", "")),
					AiData.getString(r, "url", ""),
					text(AiData.getString(r, "description", ""))
				});
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- the elders (companion, ADR-0037)

	/** The roots that make a line a question to the elders. */
	private static final List<String> ELDERS_ROOTS = List.of("старейшин", "stareishin", "stareyshin", "starejshin", "elders");
	/** The words the question follows ("про Антараса"). */
	private static final Set<String> ELDERS_MARKERS = Set.of("про", "о", "об", "насчет", "pro", "o", "ob", "about");
	/** Lead-in words dropped from a question without a marker, longer phrases first. */
	private static final List<List<String>> ELDERS_INTROS = List.of(List.of("о", "чем", "говорят"), List.of("что", "говорят"), List.of("спроси", "у"), List.of("спроси"), List.of("узнай", "у"), List.of("а"), //
		List.of("chto", "govoryat"), List.of("sprosi", "u"), List.of("sprosi"), List.of("uznai", "u"), List.of("uznaj", "u"), List.of("uznay", "u"), List.of("a"), List.of("ask", "the"), List.of("ask"));
	/** The short waiting lines said at once (never the same twice in a row for a bot). */
	static final List<String> ELDERS_WAIT = List.of("Спрошу у старейшин, погоди.", "Сейчас узнаю у старейшин.", "Погоди, схожу к старейшинам.", "Старейшины знают многое. Сейчас спрошу.", "Дай минуту — спрошу у мудрых.", "Подожди, пошлю весточку старейшинам.");
	static final String ELDERS_OFF = "Старейшины сегодня молчат.";
	static final String ELDERS_SHRUG = "Старейшины развели руками.";
	static final String ELDERS_BUSY = "Погоди, ещё первый ответ несу.";
	/** A search result is kept this long, ms. */
	static final long ELDERS_CACHE_MS = 10 * 60_000L;
	/** At most this many cached search results. */
	static final int ELDERS_CACHE_MAX = 50;
	/** A question of a bot counts as unanswered at most this long, ms (a lost model job does not lock the bot for good). */
	static final long ELDERS_BUSY_MS = 3 * 60_000L;
	private static final String ELDERS_RULE = "\nПРАВИЛО. Хозяин спросил тебя, что говорят старейшины. Ниже результаты, которые принесли старейшины. Перескажи их хозяину как слух, услышанный от старейшин: 1–2 коротких предложения по-русски, только то, что есть в результатах; чисел и названий не выдумывай. В результатах пусто — скажи, что старейшины не знают. Ответ — JSON {\"say\": \"...\"}.";
	private static final String ELDERS_SCHEMA = "{\"type\":\"object\",\"properties\":{\"say\":{\"type\":\"string\",\"maxLength\":300}},\"required\":[\"say\"]}";
	private static final ElderCache ELDERS_CACHE = new ElderCache(ELDERS_CACHE_MS, ELDERS_CACHE_MAX);
	/** Lower-case bot name -> the time its question was taken (one question per bot at a time). */
	private static final Map<String, Long> ELDERS_ASKED = new LinkedHashMap<>();
	/** Lower-case bot name -> the index of its last waiting line. */
	private static final Map<String, Integer> ELDERS_LAST_WAIT = new LinkedHashMap<>();

	/** Search results of the elders by the normalized question, for a while and a limited number. */
	static final class ElderCache
	{
		private record Entry(String answer, long time)
		{
		}

		private final long _ttl;
		private final int _max;
		private final LinkedHashMap<String, Entry> _map = new LinkedHashMap<>();

		ElderCache(long ttl, int max)
		{
			_ttl = ttl;
			_max = max;
		}

		/** @return the fresh answer or {@code null} */
		synchronized String get(String key, long now)
		{
			final Entry e = _map.get(key);
			if (e == null)
			{
				return null;
			}
			if ((now - e.time()) >= _ttl)
			{
				_map.remove(key);
				return null;
			}
			return e.answer();
		}

		synchronized void put(String key, String answer, long now)
		{
			_map.remove(key);
			_map.values().removeIf(e -> (now - e.time()) >= _ttl);
			final Iterator<String> oldest = _map.keySet().iterator();
			while ((_map.size() >= _max) && oldest.hasNext())
			{
				oldest.next();
				oldest.remove();
			}
			_map.put(key, new Entry(answer, now));
		}

		synchronized int size()
		{
			return _map.size();
		}
	}

	/**
	 * A line of the owner to his companion, before the model: a question to the elders is answered here.
	 * @return {@code true} if the line was a question to the elders (answered or being answered)
	 */
	static boolean elders(AiBot bot, Player owner, String text)
	{
		try
		{
			final Player me = bot == null ? null : bot.getPlayer();
			if ((me == null) || (owner == null))
			{
				return false;
			}
			final String raw = eldersQuery(text);
			if (raw == null)
			{
				return false;
			}
			final List<String> names = new ArrayList<>();
			names.add(owner.getName());
			for (AiBot b : AiBotManager.getInstance().getBots())
			{
				names.add(b.getName());
			}
			final String query = stripNames(raw, names);
			if (query == null)
			{
				return false;
			}
			if (!enabled())
			{
				AiSocial.whisper(me, owner, ELDERS_OFF);
				return true;
			}
			final String key = bot.getName().toLowerCase(Locale.ROOT);
			final int wait;
			synchronized (ELDERS_ASKED)
			{
				final Long since = ELDERS_ASKED.get(key);
				if ((since != null) && ((System.currentTimeMillis() - since) < ELDERS_BUSY_MS))
				{
					AiSocial.whisper(me, owner, ELDERS_BUSY);
					return true;
				}
				ELDERS_ASKED.put(key, System.currentTimeMillis());
				final Integer last = ELDERS_LAST_WAIT.get(key);
				wait = nextWait(last == null ? -1 : last, ThreadLocalRandom.current());
				ELDERS_LAST_WAIT.put(key, wait);
			}
			AiSocial.whisper(me, owner, ELDERS_WAIT.get(wait));
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "LLM", "elders: \"" + text + "\" -> query \"" + query + "\"");
			}
			final Thread t = new Thread(() -> eldersAnswer(bot, me, owner, query), "AiWeb-elders");
			t.setDaemon(true);
			try
			{
				t.start();
			}
			catch (Exception e)
			{
				eldersDone(key);
				AiSocial.whisper(me, owner, ELDERS_SHRUG);
				LOGGER.log(Level.WARNING, "AiWeb: elders thread for " + bot.getName() + " not started", e);
			}
			return true;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiWeb: elders for " + (bot == null ? "?" : bot.getName()) + " failed", e);
			return false;
		}
	}

	/** The background part: search (or the cache), then the model retells it to the owner as a rumor. */
	private static void eldersAnswer(AiBot bot, Player me, Player owner, String query)
	{
		final String name = bot.getName();
		final String key = name.toLowerCase(Locale.ROOT);
		boolean handedOver = false;
		try
		{
			final String cacheKey = eldersKey(query);
			String found = ELDERS_CACHE.get(cacheKey, System.currentTimeMillis());
			if (found == null)
			{
				final String answer = search(name, query);
				if (found(answer))
				{
					ELDERS_CACHE.put(cacheKey, answer, System.currentTimeMillis());
					found = answer;
				}
			}
			else if (AiDebugLog.on(name))
			{
				AiDebugLog.log(name, "LLM", "elders \"" + query + "\": from the 10-minute cache");
			}
			final AiLlm llm = AiBotManager.getInstance().llm();
			if ((found != null) && (llm != null))
			{
				final String system = AiLlm.persona(bot, owner.getName()) + ELDERS_RULE;
				final String user = "Вопрос хозяина " + owner.getName() + " к старейшинам: " + query + "\nЧто принесли старейшины (результаты поиска):\n" + found;
				handedOver = llm.requestPlayerJson(name, "ELDERS", system, user, ELDERS_SCHEMA, 0.4, 200, json ->
				{
					try
					{
						final String say = json == null ? "" : AiData.getString(json, "say", "").trim();
						if (say.isEmpty())
						{
							AiSocial.whisper(me, owner, ELDERS_SHRUG);
						}
						else
						{
							AiSocial.whisperModel(me, owner, say.length() > 300 ? say.substring(0, 300) : say);
						}
					}
					finally
					{
						eldersDone(key);
					}
				});
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiWeb: elders answer for " + name + " failed", e);
		}
		if (!handedOver)
		{
			eldersDone(key);
			AiSocial.whisper(me, owner, ELDERS_SHRUG);
		}
	}

	private static void eldersDone(String key)
	{
		synchronized (ELDERS_ASKED)
		{
			ELDERS_ASKED.remove(key);
		}
	}

	/** A search answer with results (the reasons of {@link #search} - off, nothing, unavailable, interrupted - do not start with "- "). */
	static boolean found(String answer)
	{
		return (answer != null) && answer.startsWith("- ");
	}

	/** The next waiting line index, never {@code last} again (-1 = none before). */
	static int nextWait(int last, Random rnd)
	{
		if ((last < 0) || (last >= ELDERS_WAIT.size()))
		{
			return rnd.nextInt(ELDERS_WAIT.size());
		}
		final int r = rnd.nextInt(ELDERS_WAIT.size() - 1);
		return r >= last ? r + 1 : r;
	}

	/** The cache key of a question: lower case, ё = е, words only. */
	static String eldersKey(String query)
	{
		return query == null ? "" : query.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
	}

	/** A word without the punctuation around it, lower case, ё = е. */
	private static String bareWord(String token)
	{
		return token.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$", "");
	}

	/** A token without the punctuation around it (its case kept). */
	private static String cleanWord(String token)
	{
		return token.replaceAll("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$", "");
	}

	/**
	 * Is the line a question to the elders, and about what.
	 * @return the question (what follows "про / о / об / насчёт / pro / o / ob / about" after the elders; without such a word - the line without
	 *         the elders and the lead-in words), or {@code null} (not a question to the elders, or nothing to ask)
	 */
	static String eldersQuery(String text)
	{
		if ((text == null) || text.isBlank())
		{
			return null;
		}
		final List<String> tokens = Arrays.asList(text.trim().split("\\s+"));
		final List<String> bare = new ArrayList<>();
		int root = -1;
		for (int i = 0; i < tokens.size(); i++)
		{
			final String b = bareWord(tokens.get(i));
			bare.add(b);
			if (root < 0)
			{
				for (String r : ELDERS_ROOTS)
				{
					if (b.contains(r))
					{
						root = i;
						break;
					}
				}
			}
		}
		if (root < 0)
		{
			return null;
		}
		final List<String> out = new ArrayList<>();
		int marker = -1;
		for (int i = root + 1; i < tokens.size(); i++)
		{
			if (ELDERS_MARKERS.contains(bare.get(i)))
			{
				marker = i;
				break;
			}
		}
		if (marker >= 0)
		{
			for (int i = marker + 1; i < tokens.size(); i++)
			{
				if (!bare.get(i).isEmpty())
				{
					out.add(cleanWord(tokens.get(i)));
				}
			}
		}
		else
		{
			int i = 0;
			next: while (i < tokens.size())
			{
				for (List<String> intro : ELDERS_INTROS)
				{
					if (((i + intro.size()) <= tokens.size()) && bare.subList(i, i + intro.size()).equals(intro))
					{
						i += intro.size();
						continue next;
					}
				}
				if ((i != root) && !bare.get(i).isEmpty())
				{
					out.add(cleanWord(tokens.get(i)));
				}
				i++;
			}
		}
		return out.isEmpty() ? null : String.join(" ", out);
	}

	/** The question without the names of the owner and the bots (they never go to the search engine); nothing left - {@code null}. */
	static String stripNames(String query, Collection<String> names)
	{
		if (query == null)
		{
			return null;
		}
		final Set<String> drop = new HashSet<>();
		for (String n : names)
		{
			if (n != null)
			{
				drop.add(bareWord(n));
			}
		}
		final List<String> out = new ArrayList<>();
		for (String token : query.split("\\s+"))
		{
			final String b = bareWord(token);
			if (!b.isEmpty() && !drop.contains(b))
			{
				out.add(token);
			}
		}
		return out.isEmpty() ? null : String.join(" ", out);
	}

	/** HTML fragment -> plain text. */
	private static String text(String html)
	{
		return html.replaceAll("(?s)<[^>]+>", "").replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replaceAll("\\s+", " ").trim();
	}

	private static String host(String url)
	{
		try
		{
			final String h = URI.create(url).getHost();
			return h == null ? url : h.replaceFirst("^www\\.", "");
		}
		catch (Exception e)
		{
			return url;
		}
	}
}
