/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Companion (09.12, ADR-0037 section 6): the settings of the cloud lane - the Cloud* keys of life.ini (AiLife reads the file and hands
 * them here), their checks, and the settings page (status, apply, test, models). No Mobius core API here (JDK and the module only).
 * Called only by the AiCloud* family and by one delegate line of AiLife.readConfig; from outside - through AiCloud.
 */
package org.l2jmobius.gameserver.aibots;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.logging.Logger;

/**
 * The defaults here are the values of AiLife.DEFAULT_CONFIG (the harness compares them): a Cloud* key missing in life.ini reads as its
 * default, because {@link #reading()} resets them all before every read of the file.
 */
final class AiCloudSettings
{
	private static final Logger LOGGER = Logger.getLogger(AiCloudSettings.class.getName());
	static final List<String> KINDS = List.of("anthropic", "openai");
	static final List<String> EFFORTS = List.of("low", "medium", "high", "xhigh", "max");
	private static volatile boolean _enabled;
	private static volatile String _kind;
	private static volatile String _url;
	private static volatile String _model;
	private static volatile String _strongModel;
	private static volatile String _effort;
	private static volatile int _timeout;
	private static volatile long _tokensPerHour;
	private static volatile long _tokensPerDay;
	private static volatile double _usdPerDay;
	/** ADR-0091: the tutor's own money, US dollars an hour (0 - the tutor is off) and a day (0 - no limit); bots it controls at once. */
	private static volatile double _tutorUsdPerHour;
	private static volatile double _tutorUsdPerDay;
	private static volatile int _tutorDrives;
	/** ADR-0092: the tutor looks at every bot (general analysis); false - only at the bots that have the cloud model. */
	private static volatile boolean _tutorAll;
	/** ADR-0095: the agent with open commands (false - the hands and the tutor of before), questions to the model one work may take. */
	private static volatile boolean _agentOn;
	private static volatile int _agentSteps;
	private static volatile double _priceIn;
	private static volatile double _priceOut;
	private static volatile double _strongPriceIn;
	private static volatile double _strongPriceOut;
	private static volatile int _strongMinutes;

	static
	{
		reset();
	}

	private AiCloudSettings()
	{
	}

	// ---------------------------------------------------------------- life.ini

	private static void reset()
	{
		_enabled = false;
		_kind = "anthropic";
		_url = "https://api.anthropic.com";
		_model = "claude-haiku-5-5";
		_strongModel = "claude-opus-5-5";
		_effort = "low";
		_timeout = 20;
		_tokensPerHour = 200_000;
		_tokensPerDay = 1_500_000;
		_usdPerDay = 0.5;
		_tutorUsdPerHour = 1;
		_tutorUsdPerDay = 10;
		_tutorDrives = 1;
		_tutorAll = false;
		_agentOn = true;
		_agentSteps = 100;
		_priceIn = 0;
		_priceOut = 0;
		_strongPriceIn = 0;
		_strongPriceOut = 0;
		_strongMinutes = 10;
	}

	/**
	 * Called by AiLife.readConfig before it reads life.ini: every Cloud* setting goes back to its default.
	 * @return the reader of one line: (key in lower case, value) - keys not of the cloud are ignored
	 */
	static BiConsumer<String, String> reading()
	{
		reset();
		return AiCloudSettings::accept;
	}

	private static void accept(String key, String value)
	{
		switch (key)
		{
			case "cloudenabled" -> _enabled = value.equalsIgnoreCase("true");
			case "cloudkind" -> _kind = value.toLowerCase(Locale.ROOT);
			case "cloudurl" -> _url = value.trim().replaceAll("/+$", "");
			case "cloudmodel" -> _model = value;
			case "cloudstrongmodel" -> _strongModel = value;
			case "cloudeffort" -> _effort = value.toLowerCase(Locale.ROOT);
			case "cloudtimeoutseconds" -> _timeout = Math.max(5, Math.min(120, (int) num(value, 20)));
			case "cloudtokensperhour" -> _tokensPerHour = (long) Math.max(0, num(value, 200_000));
			case "cloudtokensperday" -> _tokensPerDay = (long) Math.max(0, num(value, 1_500_000));
			case "cloudusdperday" -> _usdPerDay = Math.max(0, num(value, 0.5));
			case "cloudtutorusdperhour" -> _tutorUsdPerHour = Math.max(0, num(value, 1));
			case "cloudtutorusdperday" -> _tutorUsdPerDay = Math.max(0, num(value, 10));
			case "cloudtutorall" -> _tutorAll = value.equalsIgnoreCase("true");
			case "cloudtutordrives" -> _tutorDrives = Math.max(0, Math.min(5, (int) num(value, 1)));
			case "cloudagent" -> _agentOn = !value.equalsIgnoreCase("false");
			case "cloudagentsteps" -> _agentSteps = Math.max(5, Math.min(300, (int) num(value, 100)));
			case "cloudpricein" -> _priceIn = Math.max(0, num(value, 0));
			case "cloudpriceout" -> _priceOut = Math.max(0, num(value, 0));
			case "cloudstrongpricein" -> _strongPriceIn = Math.max(0, num(value, 0));
			case "cloudstrongpriceout" -> _strongPriceOut = Math.max(0, num(value, 0));
			case "cloudstrongminutes" -> _strongMinutes = Math.max(1, Math.min(1440, (int) num(value, 10)));
			default ->
			{
				// Not a cloud key.
			}
		}
	}

	private static double num(String value, double def)
	{
		try
		{
			final double n = Double.parseDouble(value.replace(',', '.'));
			return Double.isNaN(n) || Double.isInfinite(n) ? def : n;
		}
		catch (NumberFormatException e)
		{
			return def;
		}
	}

	/** @return CloudEnabled - the cloud lane may be used at all */
	static boolean enabled()
	{
		return _enabled;
	}

	/** @return CloudKind in lower case ("anthropic" | "openai"; anything else - not ready) */
	static String kind()
	{
		return _kind;
	}

	/** @return CloudUrl without the trailing slashes */
	static String url()
	{
		return _url;
	}

	/** @return CloudModel - the model id of every cloud request */
	static String model()
	{
		return _model;
	}

	/** @return CloudStrongModel - the model id for a bot switched to the strong model ("" = none) */
	static String strongModel()
	{
		return _strongModel;
	}

	/** @return CloudEffort in lower case (kind anthropic) */
	static String effort()
	{
		return _effort;
	}

	/** @return CloudTimeoutSeconds, seconds of one cloud request (5..120) */
	static int timeoutSeconds()
	{
		return _timeout;
	}

	/** @return CloudTokensPerHour, tokens in + out in the current UTC hour (0 = no limit) */
	static long tokensPerHour()
	{
		return _tokensPerHour;
	}

	/** @return CloudTokensPerDay, tokens in + out in the last 24 hours (0 = no limit) */
	static long tokensPerDay()
	{
		return _tokensPerDay;
	}

	/** @return CloudUsdPerDay, US dollars in the last 24 hours (0 = no limit) */
	static double usdPerDay()
	{
		return _usdPerDay;
	}

	/** @return CloudPriceIn, US dollars per 1 million input tokens of CloudModel (0 = the built-in table) */
	static double tutorUsdPerHour()
	{
		return _tutorUsdPerHour;
	}

	static double tutorUsdPerDay()
	{
		return _tutorUsdPerDay;
	}

	static boolean tutorAll()
	{
		return _tutorAll;
	}

	static boolean agentOn()
	{
		return _agentOn;
	}

	static int agentSteps()
	{
		return _agentSteps;
	}

	static int tutorDrives()
	{
		return _tutorDrives;
	}

	static double priceIn()
	{
		return _priceIn;
	}

	/** @return CloudPriceOut, US dollars per 1 million output tokens of CloudModel (0 = the built-in table) */
	static double priceOut()
	{
		return _priceOut;
	}

	/** @return CloudStrongPriceIn, US dollars per 1 million input tokens of CloudStrongModel (0 = the built-in table) */
	static double strongPriceIn()
	{
		return _strongPriceIn;
	}

	/** @return CloudStrongPriceOut, US dollars per 1 million output tokens of CloudStrongModel (0 = the built-in table) */
	static double strongPriceOut()
	{
		return _strongPriceOut;
	}

	/** @return CloudStrongMinutes, minutes without requests after which the strong model switches off for a bot */
	static int strongMinutes()
	{
		return _strongMinutes;
	}

	// ---------------------------------------------------------------- checks

	/**
	 * Address check: https only (http only to the loopback, for the harness and local proxies), no login, password, query or fragment.
	 * @return the problem in Russian, or {@code null}
	 */
	static String urlProblem(String url)
	{
		if ((url == null) || url.isBlank())
		{
			return "адрес не задан (CloudUrl)";
		}
		final URI uri;
		try
		{
			uri = new URI(url);
		}
		catch (Exception e)
		{
			return "адрес не читается";
		}
		final String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		final String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
		if (host.isEmpty())
		{
			return "в адресе нет сервера";
		}
		if ((uri.getRawUserInfo() != null) || ((uri.getRawAuthority() != null) && uri.getRawAuthority().contains("@")))
		{
			return "логин и пароль в адресе запрещены";
		}
		if ((uri.getRawQuery() != null) || (uri.getRawFragment() != null))
		{
			return "параметры (?…, #…) в адресе запрещены";
		}
		final boolean loopback = host.equals("localhost") || host.equals("[::1]") || host.equals("::1") || host.matches("127(\\.\\d{1,3}){3}");
		if (scheme.equals("https") || (scheme.equals("http") && loopback))
		{
			return null;
		}
		return scheme.equals("http") ? "http:// только для 127.0.0.1 / localhost — нужен https://" : "нужен https://";
	}

	/** @return why this value cannot be written for this key (Russian), or {@code null} */
	private static String settingProblem(String key, String value)
	{
		final String k = key.toLowerCase(Locale.ROOT);
		final double n;
		switch (k)
		{
			case "cloudenabled":
			case "cloudtutorall":
			case "cloudagent":
				return value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false") ? null : "нужно true или false";
			case "cloudkind":
				return KINDS.contains(value.toLowerCase(Locale.ROOT)) ? null : "нужно anthropic или openai";
			case "cloudurl":
				return urlProblem(value.replaceAll("/+$", ""));
			case "cloudmodel":
			case "cloudstrongmodel":
				return (value.isEmpty() && k.equals("cloudstrongmodel")) || value.matches("[\\w.:/@+-]{1,100}") ? null : "id модели — латиница, цифры, . : / @ + - _ (до 100 знаков)";
			case "cloudeffort":
				return EFFORTS.contains(value.toLowerCase(Locale.ROOT)) ? null : "нужно low, medium, high, xhigh или max";
			case "cloudtimeoutseconds":
			case "cloudtokensperhour":
			case "cloudtokensperday":
			case "cloudusdperday":
			case "cloudtutorusdperhour":
			case "cloudtutorusdperday":
			case "cloudtutordrives":
			case "cloudagentsteps":
			case "cloudpricein":
			case "cloudpriceout":
			case "cloudstrongpricein":
			case "cloudstrongpriceout":
			case "cloudstrongminutes":
				try
				{
					n = Double.parseDouble(value.replace(',', '.'));
				}
				catch (NumberFormatException e)
				{
					return "нужно число";
				}
				if (Double.isNaN(n) || Double.isInfinite(n) || (n < 0))
				{
					return "нужно число не меньше 0";
				}
				if (k.equals("cloudtimeoutseconds") && ((n < 5) || (n > 120)))
				{
					return "от 5 до 120 секунд";
				}
				if (k.equals("cloudstrongminutes") && ((n < 1) || (n > 1440)))
				{
					return "от 1 до 1440 минут";
				}
				if (k.equals("cloudtutordrives") && (n > 5))
				{
					return "от 0 до 5 ботов";
				}
				if (k.equals("cloudagentsteps") && ((n < 5) || (n > 300)))
				{
					return "от 5 до 300 вопросов";
				}
				return (k.startsWith("cloudtokens") || k.equals("cloudtutordrives") || k.equals("cloudagentsteps")) && (n != Math.rint(n)) ? "нужно целое число" : null;
			default:
				return "неизвестная настройка (только Cloud*)";
		}
	}

	// ---------------------------------------------------------------- the settings page

	/** @return the state for the settings page (JSON): readiness, settings, the key only as set / not set, prices, usage, the last requests */
	static String statusJson()
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		final String why = AiCloud.block();
		m.put("ready", why == null);
		m.put("reason", why);
		m.put("enabled", _enabled);
		m.put("kind", _kind);
		m.put("url", _url);
		m.put("model", _model);
		m.put("strongModel", _strongModel);
		m.put("effort", _effort);
		m.put("timeoutSeconds", _timeout);
		m.put("strongMinutes", _strongMinutes);
		final String keyProblem = AiCloud.keyProblem();
		m.put("keySet", keyProblem == null);
		m.put("key", keyProblem == null ? "задан" : keyProblem);
		final List<String> notes = new ArrayList<>();
		for (boolean strong : new boolean[]
		{
			false,
			true
		})
		{
			final double[] p = AiCloudUsage.price(strong);
			final Map<String, Object> pm = new LinkedHashMap<>();
			pm.put("in", p[0]);
			pm.put("out", p[1]);
			pm.put("known", p[2] > 0);
			m.put(strong ? "strongPrice" : "price", pm);
			final String model = strong ? _strongModel : _model;
			if ((p[2] == 0) && !model.isEmpty())
			{
				notes.add("цена не задана: " + model);
			}
		}
		m.put("priceNote", notes.isEmpty() ? null : String.join("; ", notes));
		final Map<String, Object> limits = new LinkedHashMap<>();
		limits.put("tokensPerHour", _tokensPerHour);
		limits.put("tokensPerDay", _tokensPerDay);
		limits.put("usdPerDay", _usdPerDay);
		m.put("limits", limits);
		AiCloudUsage.describe(m);
		return AiCloudSchema.json(m);
	}

	/**
	 * Writes the settings of the page into life.ini (only Cloud* keys; all are checked before any is written).
	 * @param parsed a parsed JSON object {key: value}
	 * @return {@code {"ok": true|false, "error": null|"..."}}
	 */
	static String applySettings(Object parsed)
	{
		if (!(parsed instanceof Map<?, ?> map) || map.isEmpty())
		{
			return result(false, "нужен JSON-объект с настройками");
		}
		final Map<String, String> values = new LinkedHashMap<>();
		for (Map.Entry<?, ?> e : map.entrySet())
		{
			final String key = String.valueOf(e.getKey()).trim();
			final Object v = e.getValue();
			final String value = v instanceof Double d ? (d == Math.rint(d) && !d.isInfinite() ? String.valueOf(d.longValue()) : String.valueOf(d)) : v == null ? "" : String.valueOf(v).trim();
			final String problem = settingProblem(key, value);
			if (problem != null)
			{
				return result(false, key + ": " + problem);
			}
			values.put(key, value);
		}
		for (Map.Entry<String, String> e : values.entrySet())
		{
			if (!AiLife.setValue(e.getKey(), e.getValue()))
			{
				return result(false, "не удалось записать " + e.getKey() + " в life.ini");
			}
		}
		AiCloud.settingsChanged();
		LOGGER.info("AiCloud: settings changed from the page: " + values.keySet());
		return result(true, null);
	}

	private static String result(boolean ok, String error)
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", ok);
		m.put("error", error);
		return AiCloudSchema.json(m);
	}

	/**
	 * A short test request ("answer with one word"); works with CloudEnabled = false too (the rest of the checks apply).
	 * @param strong ask the strong model
	 * @return one line for the owner (Russian)
	 */
	static String test(boolean strong)
	{
		if (strong && _strongModel.isEmpty())
		{
			return "Сильная модель не задана (CloudStrongModel).";
		}
		final String why = AiCloud.blockFor(false);
		if (why != null)
		{
			return "Не готово: " + why;
		}
		final String model = strong ? _strongModel : _model;
		final long started = System.currentTimeMillis();
		final String answer = AiCloud.ask("-", List.of(new String[]
		{
			"system",
			"Проверка связи. Отвечай кратко."
		}, new String[]
		{
			"user",
			"Ответь одним словом: «готово». Поле word — это слово."
		}), "{\"type\":\"object\",\"properties\":{\"word\":{\"type\":\"string\",\"maxLength\":40}},\"required\":[\"word\"]}", 0, 32, strong, false);
		final long ms = System.currentTimeMillis() - started;
		if (answer == null)
		{
			final String result = AiCloudUsage.lastResult();
			return "Нет ответа от " + model + " (" + ms + " мс): " + (result.isEmpty() ? "без запроса" : result) + ".";
		}
		return "OK: " + model + " ответила «" + AiData.getString(AiData.parseJson(answer), "word", "") + "» за " + ms + " мс.";
	}

	/** @return {@code {"ok": true, "models": [ids]}} or {@code {"ok": false, "error": "..."}} - the models of the service */
	static String models()
	{
		final String bad = urlProblem(_url);
		if (bad != null)
		{
			return result(false, "адрес не годится: " + bad);
		}
		if (!KINDS.contains(_kind))
		{
			return result(false, "CloudKind «" + _kind + "» не поддерживается");
		}
		final AiCloud.Http h = AiCloud.modelsRequest();
		if (h.error() != null)
		{
			return result(false, h.error());
		}
		if (h.status() != 200)
		{
			return result(false, "HTTP " + h.status() + ": " + AiCloudSchema.errorMessage(h.body()));
		}
		final List<Object> ids = new ArrayList<>();
		try
		{
			for (Object model : AiData.getList(AiData.parseJson(h.body()), "data"))
			{
				final String id = AiData.getString(model, "id", null);
				if (id != null)
				{
					ids.add(id);
				}
			}
		}
		catch (IllegalArgumentException e)
		{
			return result(false, "мусор вместо JSON");
		}
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", true);
		m.put("models", ids);
		return AiCloudSchema.json(m);
	}
}
