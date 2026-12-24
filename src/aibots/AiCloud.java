/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Companion (09.12, ADR-0037 section 6): the cloud lane - one synchronous request to a cloud model (kind anthropic or openai), its
 * readiness, the key and the strong model. The facade of the AiCloud* family: the rest of the module calls only AiCloud.*.
 * No Mobius core API here (JDK and the module's AiCloudSettings / AiCloudUsage / AiCloudSchema / AiCloudKey / AiData / AiDebugLog only).
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * The cloud lane of the companion (ADR-0037 section 6). {@link #answer} is called by AiLlm for the companion's talks with her owner and
 * returns the JSON text of the answer (checked against the schema) or {@code null} - then the local model answers.
 * <ul>
 * <li>Family: {@link AiCloudSettings} (life.ini Cloud*, the settings page), {@link AiCloudUsage} (usage file, limits, prices, pauses),
 * {@link AiCloudSchema} (schema cleaning, answer check, JSON writer), {@link AiCloudKey} (the key under DPAPI - read only here).</li>
 * <li>Kind {@code anthropic}: {@code POST {CloudUrl}/v1/messages}, the system text as one cached block, the schema in
 * {@code output_config.format}, no sampling parameters. Kind {@code openai}: {@code POST {CloudUrl}/chat/completions},
 * {@code response_format}; a service that refuses {@code json_schema} gets {@code json_object} + the schema in the system text, one that
 * refuses {@code max_tokens} gets {@code max_completion_tokens} (both remembered for the address and model).</li>
 * <li>401 / 403 / 402 / 404 close the lane until the settings or the key change; 429 pauses it for {@code retry-after}; three failures in
 * a row pause it for 5 minutes.</li>
 * </ul>
 */
final class AiCloud
{
	private static final Logger LOGGER = Logger.getLogger(AiCloud.class.getName());
	static final String ANTHROPIC_VERSION = "2026-10-21";
	/** Tokens added to the caller's limit for the anthropic kind (room for the model's own reasoning). */
	private static final int EXTRA_TOKENS = 2048;
	private static final int RETRY_AFTER_DEFAULT = 60;
	private static final Object LOCK = new Object();
	private static volatile HttpClient _http;
	// Guarded by LOCK.
	private static String _hardBlock;
	private static String _hardPrint;
	private static final Set<String> JSON_OBJECT = new HashSet<>();
	private static final Set<String> COMPLETION_TOKENS = new HashSet<>();
	private static final Map<String, Long> STRONG = new HashMap<>();

	/** One HTTP answer: status 0 and {@code error} - no answer (timeout, connection). */
	record Http(int status, String body, String retryAfter, String error)
	{
	}

	/** @param paidIn the input tokens as they are paid for (the prompt cache: written x 1.25, read x 0.1) */
	private record Reply(String text, long in, long out, int requests, String result, double paidIn)
	{
		Reply(String text, long in, long out, int requests, String result)
		{
			this(text, in, out, requests, result, in);
		}
	}

	private AiCloud()
	{
	}

	// ---------------------------------------------------------------- facade of the family

	/** @return the state for the settings page (JSON) - {@link AiCloudSettings#statusJson()} */
	static String statusJson()
	{
		return AiCloudSettings.statusJson();
	}

	/** @return {@code {"ok", "error"}} - {@link AiCloudSettings#applySettings(Object)} */
	static String applySettings(Object parsed)
	{
		return AiCloudSettings.applySettings(parsed);
	}

	/** @return one line for the owner - {@link AiCloudSettings#test(boolean)} */
	static String test(boolean strong)
	{
		return AiCloudSettings.test(strong);
	}

	/** @return {@code {"ok", "models" | "error"}} - {@link AiCloudSettings#models()} */
	static String models()
	{
		return AiCloudSettings.models();
	}

	/** The owner's reset of the usage - {@link AiCloudUsage#reset()}. */
	static void resetUsage()
	{
		AiCloudUsage.reset();
	}

	/** Re-reads the usage file - {@link AiCloudUsage#reload()}. */
	static void reloadUsage()
	{
		AiCloudUsage.reload();
	}

	// ---------------------------------------------------------------- readiness

	/** @return {@code true} when a request may go to the cloud now */
	static boolean ready()
	{
		return block() == null;
	}

	/** @return why the cloud lane is closed now (Russian, for the owner), or {@code null} */
	static String block()
	{
		return blockFor(true);
	}

	/** @param needEnabled check CloudEnabled too (the page's test does not) */
	static String blockFor(boolean needEnabled)
	{
		return blockFor(needEnabled, false);
	}

	/** ADR-0091: the tutor's money in US dollars - spent in the last hours (this one is the first), its limits (0 an hour - off). */
	static double tutorSpent(int hours)
	{
		return AiCloudUsage.tutorUsd(hours);
	}

	static double tutorHourLimit()
	{
		return AiCloudSettings.tutorUsdPerHour();
	}

	static double tutorDayLimit()
	{
		return AiCloudSettings.tutorUsdPerDay();
	}

	/** Who spent it - {@link AiCloudUsage#spentBy()}. */
	static Map<String, double[]> spentBy()
	{
		return AiCloudUsage.spentBy();
	}

	/** ADR-0092: the general analysis of every bot; false - only of those with the cloud model (AiModels). */
	static boolean tutorAll()
	{
		return AiCloudSettings.tutorAll();
	}

	/** How many bots the tutor may lead at once. */
	static int tutorDrives()
	{
		return AiCloudSettings.tutorDrives();
	}

	/** ADR-0091: why the tutor may not ask now - the same readiness, its own limits of money. */
	static String tutorBlock()
	{
		return blockFor(true, true);
	}

	private static String blockFor(boolean needEnabled, boolean tutor)
	{
		if (needEnabled && !AiCloudSettings.enabled())
		{
			return "облако выключено (CloudEnabled = false)";
		}
		final String kind = AiCloudSettings.kind();
		if (!AiCloudSettings.KINDS.contains(kind))
		{
			return "CloudKind «" + kind + "» не поддерживается (anthropic или openai)";
		}
		final String bad = AiCloudSettings.urlProblem(AiCloudSettings.url());
		if (bad != null)
		{
			return "адрес не годится: " + bad;
		}
		if (AiCloudSettings.model().isEmpty())
		{
			return "модель не задана (CloudModel)";
		}
		if (kind.equals("anthropic") && !AiCloudSettings.EFFORTS.contains(AiCloudSettings.effort()))
		{
			return "CloudEffort «" + AiCloudSettings.effort() + "» — нужен low, medium, high, xhigh или max";
		}
		final String key = keyProblem();
		if (key != null)
		{
			return key;
		}
		synchronized (LOCK)
		{
			if (_hardBlock != null)
			{
				if (fingerprint().equals(_hardPrint))
				{
					return _hardBlock;
				}
				_hardBlock = null;
			}
		}
		return AiCloudUsage.block(tutor, MODE.get() != null);
	}

	/** @return {@code true} when the cloud is ready and a strong model is set */
	static boolean strongReady()
	{
		return !AiCloudSettings.strongModel().isEmpty() && ready();
	}

	private static String fingerprint()
	{
		return AiCloudSettings.kind() + "|" + AiCloudSettings.url() + "|" + AiCloudSettings.model() + "|" + AiCloudSettings.strongModel() + "|" + AiCloudKey.generation();
	}

	/** The page saved settings: a "the key does not fit / payment / no model" block is lifted. */
	static void settingsChanged()
	{
		synchronized (LOCK)
		{
			_hardBlock = null;
		}
	}

	// ---------------------------------------------------------------- key

	/** @return {@code null} when saved (for the current CloudUrl), else the reason in Russian */
	static String saveKey(String key)
	{
		final String why = AiCloudKey.save(key, AiCloudSettings.url());
		if (why == null)
		{
			settingsChanged();
		}
		return why;
	}

	/** @return {@code true} when a key is saved for the current CloudUrl (not decrypted by this call) */
	static boolean hasKey()
	{
		return keyProblem() == null;
	}

	/** @return {@code true} when no key file is left */
	static boolean clearKey()
	{
		settingsChanged();
		return AiCloudKey.clear();
	}

	/** @return {@code null} when a key is saved for the current CloudUrl, else why not (Russian); nothing of the key itself */
	static String keyProblem()
	{
		return AiCloudKey.state(AiCloudSettings.url());
	}

	// ---------------------------------------------------------------- strong model

	/** Switches the strong model (CloudStrongModel) on / off for this bot; on - it goes off by itself after CloudStrongMinutes without requests. */
	static void setStrong(String bot, boolean on)
	{
		synchronized (LOCK)
		{
			if (on)
			{
				STRONG.put(bot.toLowerCase(Locale.ROOT), AiCloudUsage.now());
			}
			else
			{
				STRONG.remove(bot.toLowerCase(Locale.ROOT));
			}
		}
		dbg(bot, "strong model " + (on ? "ON (" + AiCloudSettings.strongModel() + ")" : "off"));
	}

	/** @return {@code true} while the bot is on the strong model */
	static boolean isStrong(String bot)
	{
		if (bot == null)
		{
			return false;
		}
		synchronized (LOCK)
		{
			final Long since = STRONG.get(bot.toLowerCase(Locale.ROOT));
			if (since == null)
			{
				return false;
			}
			if ((AiCloudUsage.now() - since) < (AiCloudSettings.strongMinutes() * 60_000L))
			{
				return true;
			}
			STRONG.remove(bot.toLowerCase(Locale.ROOT));
		}
		dbg(bot, "strong model off (" + AiCloudSettings.strongMinutes() + " min without requests)");
		return false;
	}

	// ---------------------------------------------------------------- the request

	/**
	 * One synchronous request to the cloud (no stream).
	 * @param bot the bot (its strong model flag, the debug log)
	 * @param messages [role, content] in order, as AiLlm builds them
	 * @param schema JSON schema of the answer
	 * @return the answer's JSON text checked against the schema (long strings cut, numbers clamped), or {@code null} - not ready, an
	 *         error, a refusal, an answer that does not fit
	 */
	static String answer(String bot, List<String[]> messages, String schema, double temperature, int maxTokens)
	{
		return ask(bot, messages, schema, temperature, maxTokens, isStrong(bot), true, false, "разговор");
	}

	/** ADR-0093: one step of a request the bot does by its own hands (AiHands); {@code strong} - the usual model has failed at it. */
	static String hands(String bot, List<String[]> messages, String schema, int maxTokens, boolean strong)
	{
		return ask(bot, messages, schema, 0.4, maxTokens, isStrong(bot) || (strong && !AiCloudSettings.strongModel().isEmpty()), true, false, "просьба игрока");
	}

	/** The request itself (the page's test calls it with {@code needEnabled = false}). */
	static String ask(String bot, List<String[]> messages, String schema, double temperature, int maxTokens, boolean strong, boolean needEnabled)
	{
		return ask(bot, messages, schema, temperature, maxTokens, strong, needEnabled, false, needEnabled ? "разговор" : "проверка связи");
	}

	/** ADR-0091: a request of the tutor (AiTutor): its own limits, the strong model by the topic (none set - the quick one). */
	static String tutor(String bot, String what, List<String[]> messages, String schema, int maxTokens, boolean strong)
	{
		return ask(bot, messages, schema, 0.4, maxTokens, strong && !AiCloudSettings.strongModel().isEmpty(), true, true, what);
	}

	/** ADR-0095: a step of a long work of the agent - time to think, a cached conversation, only the day's limit of the tutor's money. */
	private record Mode(int timeoutSeconds, String effort, boolean cached)
	{
	}

	private static final ThreadLocal<Mode> MODE = new ThreadLocal<>();

	/** One step of the agent (AiAgent): {@code strong} - the strong model thinks longer; the whole conversation is cached by the service. */
	static String agent(String bot, String what, List<String[]> messages, String schema, int maxTokens, boolean strong, boolean ofPlayer)
	{
		MODE.set(new Mode(strong ? 120 : 60, strong ? "medium" : "low", true));
		try
		{
			return ask(bot, messages, schema, 0.4, maxTokens, strong && !AiCloudSettings.strongModel().isEmpty(), true, !ofPlayer, what);
		}
		finally
		{
			MODE.remove();
		}
	}

	/** Why the agent may not work on its own now: as the tutor, but without its limit of an hour. */
	static String agentBlock()
	{
		MODE.set(new Mode(120, "medium", true));
		try
		{
			return blockFor(true, true);
		}
		finally
		{
			MODE.remove();
		}
	}

	static boolean agentOn()
	{
		return AiCloudSettings.agentOn();
	}

	static int agentSteps()
	{
		return AiCloudSettings.agentSteps();
	}

	private static String ask(String bot, List<String[]> messages, String schema, double temperature, int maxTokens, boolean strong, boolean needEnabled, boolean tutor, String what)
	{
		// Owner 21.12 ("no bot is on the cloud and it eats tokens"): the one door to the money. Nobody is marked in the list - no request, whoever
		// calls; the tutor may also look at the others while the switch says so. Only the page's own test (needEnabled = false) goes past it.
		if (needEnabled && ((bot == null) || !(tutor ? AiModels.tutored(bot) : AiModels.cloud(bot))))
		{
			dbg(bot, "refused: the bot has the local model (" + what + ")");
			return null;
		}
		final String why = blockFor(needEnabled, tutor);
		if (why != null)
		{
			dbg(bot, "not ready: " + why);
			return null;
		}
		if ((messages == null) || messages.isEmpty() || (schema == null))
		{
			return null;
		}
		final Object schemaTree;
		try
		{
			schemaTree = AiData.parseJson(schema);
		}
		catch (IllegalArgumentException e)
		{
			LOGGER.warning("AiCloud: the schema is not JSON: " + e.getMessage());
			return null;
		}
		final String url = AiCloudSettings.url();
		final String key = AiCloudKey.read(url);
		if (key == null)
		{
			dbg(bot, "not ready: " + keyProblem());
			return null;
		}
		final String model = strong ? AiCloudSettings.strongModel() : AiCloudSettings.model();
		if (strong && !tutor && (bot != null))
		{
			synchronized (LOCK)
			{
				STRONG.computeIfPresent(bot.toLowerCase(Locale.ROOT), (name, since) -> AiCloudUsage.now()); // a request keeps the strong model on
			}
		}
		final String clean = AiCloudSchema.json(AiCloudSchema.clean(schemaTree));
		final long started = System.currentTimeMillis();
		dbg(bot, "request " + AiCloudSettings.kind() + " " + model + " (" + messages.size() + " messages)");
		final Reply reply = AiCloudSettings.kind().equals("openai") ? openai(bot, key, url, model, messages, clean, temperature, maxTokens) : anthropic(bot, key, url, model, messages, clean, maxTokens);
		final String text = reply.text == null ? null : AiCloudSchema.check(reply.text, schemaTree);
		final String result = reply.result != null ? reply.result : text == null ? "не по схеме" : "ok";
		final long ms = System.currentTimeMillis() - started;
		AiCloudUsage.account(bot == null ? "-" : bot, what, model, strong, reply.in, reply.paidIn, reply.out, reply.requests, result, ms, tutor);
		dbg(bot, "answer " + result + " in " + ms + " ms, tokens " + reply.in + " / " + reply.out);
		return text;
	}

	private static Reply anthropic(String bot, String key, String url, String model, List<String[]> messages, String clean, int maxTokens)
	{
		final Http h = send(url + "/v1/messages", anthropicBody(model, messages, clean, maxTokens), "x-api-key", key, "anthropic-version", ANTHROPIC_VERSION, "content-type", "application/json");
		final String trouble = trouble(h, model, bot, key);
		if (trouble != null)
		{
			return new Reply(null, 0, 0, 1, trouble);
		}
		final Object root = envelope(h, bot);
		if (root == null)
		{
			return new Reply(null, 0, 0, 1, "мусор вместо JSON");
		}
		final Object usage = AiData.get(root, "usage");
		final double paidIn = AiData.getDouble(usage, "input_tokens") + (AiData.getDouble(usage, "cache_creation_input_tokens") * 1.25) + (AiData.getDouble(usage, "cache_read_input_tokens") * 0.1);
		final long in = (long) (AiData.getDouble(usage, "input_tokens") + AiData.getDouble(usage, "cache_creation_input_tokens") + AiData.getDouble(usage, "cache_read_input_tokens"));
		final long out = (long) AiData.getDouble(usage, "output_tokens");
		final String stop = AiData.getString(root, "stop_reason", "");
		if (stop.equals("max_tokens") || stop.equals("refusal"))
		{
			return new Reply(null, in, out, 1, stop, paidIn);
		}
		final StringBuilder text = new StringBuilder();
		for (Object block : AiData.getList(root, "content"))
		{
			if ("text".equals(AiData.getString(block, "type", "")))
			{
				text.append(AiData.getString(block, "text", ""));
			}
		}
		return new Reply(text.toString(), in, out, 1, null, paidIn);
	}

	private static Reply openai(String bot, String key, String url, String model, List<String[]> messages, String clean, double temperature, int maxTokens)
	{
		final String pair = url + "|" + model;
		boolean object;
		boolean completion;
		synchronized (LOCK)
		{
			object = JSON_OBJECT.contains(pair);
			completion = COMPLETION_TOKENS.contains(pair);
		}
		boolean retriedFormat = false;
		boolean retriedTokens = false;
		int requests = 0;
		Http h;
		while (true)
		{
			h = send(url + "/chat/completions", openaiBody(model, messages, clean, temperature, maxTokens, object, completion), "Authorization", "Bearer " + key, "content-type", "application/json");
			requests++;
			if ((h.error == null) && (h.status == 400))
			{
				final String lower = h.body.toLowerCase(Locale.ROOT);
				if (!object && !retriedFormat && (lower.contains("response_format") || lower.contains("json_schema")))
				{
					retriedFormat = true;
					object = true;
					remember(JSON_OBJECT, pair);
					dbg(bot, "the service refuses json_schema - json_object + the schema in the system text from now on (" + model + ")");
					continue;
				}
				if (!completion && !retriedTokens && lower.contains("max_tokens"))
				{
					retriedTokens = true;
					completion = true;
					remember(COMPLETION_TOKENS, pair);
					dbg(bot, "the service refuses max_tokens - max_completion_tokens from now on (" + model + ")");
					continue;
				}
			}
			break;
		}
		final String trouble = trouble(h, model, bot, key);
		if (trouble != null)
		{
			return new Reply(null, 0, 0, requests, trouble);
		}
		final Object root = envelope(h, bot);
		if (root == null)
		{
			return new Reply(null, 0, 0, requests, "мусор вместо JSON");
		}
		final Object usage = AiData.get(root, "usage");
		final List<?> choices = AiData.getList(root, "choices");
		final Object message = choices.isEmpty() ? null : AiData.get(choices.get(0), "message");
		final String content = AiData.getString(message, "content", null);
		return new Reply(content, (long) AiData.getDouble(usage, "prompt_tokens"), (long) AiData.getDouble(usage, "completion_tokens"), requests, content == null ? "нет текста в ответе" : null);
	}

	private static void remember(Set<String> set, String pair)
	{
		synchronized (LOCK)
		{
			set.add(pair);
		}
	}

	/** The anthropic request body (package-private for the harness). */
	static String anthropicBody(String model, List<String[]> messages, String cleanSchema, int maxTokens)
	{
		final StringBuilder system = new StringBuilder();
		final List<String[]> turns = new ArrayList<>();
		for (String[] m : messages)
		{
			final String text = noThink(m[1]);
			if ("system".equals(m[0]))
			{
				system.append(system.length() > 0 ? "\n\n" : "").append(text);
				continue;
			}
			final String role = "assistant".equals(m[0]) ? "assistant" : "user";
			if (turns.isEmpty() && role.equals("assistant"))
			{
				turns.add(new String[]
				{
					"user",
					"(продолжение разговора)"
				});
			}
			final String[] last = turns.isEmpty() ? null : turns.get(turns.size() - 1);
			if ((last != null) && last[0].equals(role))
			{
				last[1] = last[1] + "\n\n" + text;
			}
			else
			{
				turns.add(new String[]
				{
					role,
					text
				});
			}
		}
		final Mode mode = MODE.get();
		final StringBuilder body = new StringBuilder("{\"model\":").append(AiCloudSchema.quote(model)).append(",\"max_tokens\":").append(maxTokens + (mode != null ? 3 * EXTRA_TOKENS : EXTRA_TOKENS));
		if (system.length() > 0)
		{
			body.append(",\"system\":[{\"type\":\"text\",\"text\":").append(AiCloudSchema.quote(system.toString())).append(",\"cache_control\":{\"type\":\"ephemeral\"}}]");
		}
		body.append(",\"messages\":[");
		for (int i = 0; i < turns.size(); i++)
		{
			final String quoted = AiCloudSchema.quote(turns.get(i)[1]);
			final boolean mark = (mode != null) && mode.cached() && (i == (turns.size() - 1));
			body.append(i > 0 ? "," : "").append("{\"role\":\"").append(turns.get(i)[0]).append("\",\"content\":").append(mark ? "[{\"type\":\"text\",\"text\":" + quoted + ",\"cache_control\":{\"type\":\"ephemeral\"}}]" : quoted).append('}');
		}
		return body.append("],\"output_config\":{\"effort\":").append(AiCloudSchema.quote(mode != null ? mode.effort() : AiCloudSettings.effort())).append(",\"format\":{\"type\":\"json_schema\",\"schema\":").append(cleanSchema).append("}}}").toString();
	}

	/** The openai request body (package-private for the harness). */
	static String openaiBody(String model, List<String[]> messages, String cleanSchema, double temperature, int maxTokens, boolean jsonObject, boolean completionTokens)
	{
		final List<String[]> list = new ArrayList<>();
		for (String[] m : messages)
		{
			list.add(new String[]
			{
				m[0],
				noThink(m[1])
			});
		}
		if (jsonObject)
		{
			final String tail = "Ответ — только JSON-объект по этой схеме: " + cleanSchema;
			final String[] system = list.stream().filter(m -> "system".equals(m[0])).findFirst().orElse(null);
			if (system != null)
			{
				system[1] = system[1] + "\n\n" + tail;
			}
			else
			{
				list.add(0, new String[]
				{
					"system",
					tail
				});
			}
		}
		final StringBuilder body = new StringBuilder("{\"model\":").append(AiCloudSchema.quote(model)).append(",\"messages\":[");
		for (int i = 0; i < list.size(); i++)
		{
			body.append(i > 0 ? "," : "").append("{\"role\":").append(AiCloudSchema.quote(list.get(i)[0])).append(",\"content\":").append(AiCloudSchema.quote(list.get(i)[1])).append('}');
		}
		body.append("],\"").append(completionTokens ? "max_completion_tokens" : "max_tokens").append("\":").append(maxTokens).append(",\"temperature\":").append(temperature);
		body.append(jsonObject ? ",\"response_format\":{\"type\":\"json_object\"}" : ",\"response_format\":{\"type\":\"json_schema\",\"json_schema\":{\"name\":\"reply\",\"schema\":" + cleanSchema + "}}");
		return body.append('}').toString();
	}

	private static String noThink(String text)
	{
		return text == null ? "" : text.replaceFirst("^\\s*/no_think\\s*", "");
	}

	private static HttpClient http()
	{
		if (_http == null)
		{
			_http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
		}
		return _http;
	}

	/** One HTTP request; {@code body == null} - GET. Headers in pairs. */
	private static Http send(String url, String body, String... headers)
	{
		final int timeout = MODE.get() != null ? MODE.get().timeoutSeconds() : AiCloudSettings.timeoutSeconds();
		try
		{
			final HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(timeout));
			for (int i = 0; (i + 1) < headers.length; i += 2)
			{
				builder.header(headers[i], headers[i + 1]);
			}
			final HttpRequest request = body == null ? builder.GET().build() : builder.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
			final HttpResponse<String> response = http().send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			return new Http(response.statusCode(), response.body() == null ? "" : response.body(), response.headers().firstValue("retry-after").orElse(null), null);
		}
		catch (HttpTimeoutException e)
		{
			return new Http(0, "", null, "таймаут " + timeout + " с");
		}
		catch (IOException | IllegalArgumentException e)
		{
			return new Http(0, "", null, "сбой связи (" + e.getClass().getSimpleName() + ")");
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
			return new Http(0, "", null, "прервано");
		}
	}

	/**
	 * The page's list of models: {@code GET /v1/models} (anthropic) or {@code GET /models} (openai) with the key; the key never leaves
	 * this class - it is masked in the answer's body.
	 */
	static Http modelsRequest()
	{
		final String url = AiCloudSettings.url();
		final String key = AiCloudKey.read(url);
		if (key == null)
		{
			return new Http(0, "", null, keyProblem());
		}
		final Http h = AiCloudSettings.kind().equals("openai") ? send(url + "/models", null, "Authorization", "Bearer " + key) : send(url + "/v1/models?limit=1000", null, "x-api-key", key, "anthropic-version", ANTHROPIC_VERSION);
		return new Http(h.status, h.body.replace(key, "***"), h.retryAfter, h.error);
	}

	/**
	 * Reacts to a failed request: blocks, pauses, the failure counter.
	 * @return the short result ("HTTP 401", "таймаут 20 с"), or {@code null} for HTTP 200
	 */
	private static String trouble(Http h, String model, String bot, String key)
	{
		if (h.error != null)
		{
			failure(bot, h.error);
			return h.error;
		}
		final int status = h.status;
		if (status == 200)
		{
			return null;
		}
		final String result = "HTTP " + status;
		switch (status)
		{
			case 401, 403 -> hardBlock("ключ не подходит (" + result + ") — смените ключ или настройки");
			case 402 -> hardBlock("оплата (" + result + ") — пополните счёт сервиса");
			case 404 -> hardBlock("модель не найдена (" + result + "): " + model);
			case 429 ->
			{
				int seconds = RETRY_AFTER_DEFAULT;
				if (h.retryAfter != null)
				{
					try
					{
						seconds = (int) Math.ceil(Double.parseDouble(h.retryAfter.trim()));
					}
					catch (NumberFormatException e)
					{
						seconds = RETRY_AFTER_DEFAULT; // An HTTP date - the default pause.
					}
				}
				AiCloudUsage.pause(Math.max(1, Math.min(86_400, seconds)) * 1000L, "сервис просит подождать, " + result);
			}
			default ->
			{
				if ((status >= 400) && (status < 500))
				{
					final String message = AiCloudSchema.errorMessage(h.body).replace(key, "***");
					LOGGER.warning("AiCloud: " + result + " from " + AiCloudSettings.kind() + " (" + model + "): " + message);
					dbg(bot, result + ": " + message);
				}
				failure(bot, result);
			}
		}
		return result;
	}

	/** @return the parsed answer, or {@code null} (not JSON - counted as a failure) */
	private static Object envelope(Http h, String bot)
	{
		try
		{
			final Object root = AiData.parseJson(h.body);
			if (root instanceof Map)
			{
				AiCloudUsage.success();
				return root;
			}
		}
		catch (IllegalArgumentException e)
		{
			// Counted below.
		}
		failure(bot, "мусор вместо JSON");
		return null;
	}

	private static void hardBlock(String why)
	{
		synchronized (LOCK)
		{
			_hardBlock = why;
			_hardPrint = fingerprint();
		}
		LOGGER.warning("AiCloud: the cloud lane is closed - " + why);
	}

	private static void failure(String bot, String what)
	{
		dbg(bot, "failure: " + what);
		AiCloudUsage.failure(what);
	}

	/** One line of the debug log, category CLOUD (never the key, the headers or the texts). */
	private static void dbg(String bot, String message)
	{
		final String who = bot == null ? "-" : bot;
		if (AiDebugLog.on(who))
		{
			AiDebugLog.log(who, "CLOUD", message);
		}
	}
}
