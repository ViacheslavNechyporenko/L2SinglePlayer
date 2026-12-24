/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Companion (09.12, ADR-0037 section 6): the schema side of the cloud lane - the schema cleaned for the cloud, the answer checked by
 * the code against the original schema, a plain JSON writer. No Mobius core API here (JDK and AiData only). Called only by the
 * AiCloud* family; from outside - through AiCloud.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The clouds do not take the limits of a JSON schema (lengths, number bounds, array sizes): {@link #clean(Object)} removes them and
 * closes every object ({@code "additionalProperties": false}); {@link #check(String, Object)} keeps them by itself - strings cut, numbers
 * clamped, arrays cut, wrong types / enum values / missing required keys refused.
 */
final class AiCloudSchema
{
	/** Schema keywords the clouds do not take - removed before sending, checked by the code. */
	private static final Set<String> STRIPPED = Set.of("minimum", "maximum", "multipleOf", "minLength", "maxLength", "minItems", "maxItems");
	private static final Object BAD = new Object();

	private AiCloudSchema()
	{
	}

	/** @return a copy of the schema without {@link #STRIPPED} and with {@code "additionalProperties": false} in every object */
	static Object clean(Object schema)
	{
		if (schema instanceof List<?> list)
		{
			final List<Object> copy = new ArrayList<>();
			for (Object o : list)
			{
				copy.add(clean(o));
			}
			return copy;
		}
		if (!(schema instanceof Map<?, ?> map))
		{
			return schema;
		}
		final Map<String, Object> copy = new LinkedHashMap<>();
		for (Map.Entry<?, ?> e : map.entrySet())
		{
			final String key = String.valueOf(e.getKey());
			final Object value = e.getValue();
			if (STRIPPED.contains(key))
			{
				continue;
			}
			switch (key)
			{
				case "properties", "$defs", "definitions" ->
				{
					// A map of names -> schemas: a property may be called "maximum".
					final Map<String, Object> named = new LinkedHashMap<>();
					if (value instanceof Map<?, ?> props)
					{
						for (Map.Entry<?, ?> p : props.entrySet())
						{
							named.put(String.valueOf(p.getKey()), clean(p.getValue()));
						}
					}
					copy.put(key, named);
				}
				case "items", "anyOf", "oneOf", "allOf", "not", "additionalProperties" -> copy.put(key, clean(value));
				default -> copy.put(key, value); // enum, required, type, description - as they are
			}
		}
		if (("object".equals(copy.get("type")) || (copy.get("properties") instanceof Map)) && !copy.containsKey("additionalProperties"))
		{
			copy.put("additionalProperties", false);
		}
		return copy;
	}

	/**
	 * Checks the model's text against the original schema: a JSON object, the required keys, the types, the enum values; strings over
	 * {@code maxLength} are cut, numbers clamped to their bounds, arrays cut to {@code maxItems}, unknown keys dropped.
	 * @return the fitted JSON text, or {@code null} when it does not fit
	 */
	static String check(String text, Object schema)
	{
		if (text == null)
		{
			return null;
		}
		String t = text.trim();
		if (t.startsWith("```"))
		{
			final int nl = t.indexOf('\n');
			t = nl < 0 ? "" : t.substring(nl + 1);
			t = t.endsWith("```") ? t.substring(0, t.length() - 3).trim() : t;
		}
		final Object value;
		try
		{
			value = AiData.parseJson(t);
		}
		catch (IllegalArgumentException e)
		{
			return null;
		}
		if (!(value instanceof Map))
		{
			return null;
		}
		final Object fitted = fit(value, schema);
		return fitted == BAD ? null : json(fitted);
	}

	private static Object fit(Object value, Object schema)
	{
		if (!(schema instanceof Map<?, ?> s))
		{
			return value;
		}
		if (s.get("type") instanceof List<?> types)
		{
			for (Object type : types)
			{
				final Object r = fitType(value, s, String.valueOf(type));
				if (r != BAD)
				{
					return r;
				}
			}
			return BAD;
		}
		return fitType(value, s, s.get("type") instanceof String type ? type : null);
	}

	private static Object fitType(Object value, Map<?, ?> s, String type)
	{
		Object r = value;
		if (type != null)
		{
			switch (type)
			{
				case "object" ->
				{
					if (!(value instanceof Map<?, ?> map))
					{
						return BAD;
					}
					for (Object required : s.get("required") instanceof List<?> list ? list : List.of())
					{
						if (!map.containsKey(String.valueOf(required)))
						{
							return BAD;
						}
					}
					final Map<String, Object> out = new LinkedHashMap<>();
					final Map<?, ?> props = s.get("properties") instanceof Map<?, ?> p ? p : null;
					for (Map.Entry<?, ?> e : map.entrySet())
					{
						if (props == null)
						{
							out.put(String.valueOf(e.getKey()), e.getValue());
						}
						else if (props.containsKey(e.getKey()))
						{
							final Object v = fit(e.getValue(), props.get(e.getKey()));
							if (v == BAD)
							{
								return BAD;
							}
							out.put(String.valueOf(e.getKey()), v);
						}
					}
					r = out;
				}
				case "array" ->
				{
					if (!(value instanceof List<?> list))
					{
						return BAD;
					}
					final int max = s.get("maxItems") instanceof Double d ? d.intValue() : Integer.MAX_VALUE;
					final List<Object> out = new ArrayList<>();
					for (int i = 0; (i < list.size()) && (i < max); i++)
					{
						final Object v = fit(list.get(i), s.get("items"));
						if (v == BAD)
						{
							return BAD;
						}
						out.add(v);
					}
					r = out;
				}
				case "string" ->
				{
					if (!(value instanceof String str))
					{
						return BAD;
					}
					final int max = s.get("maxLength") instanceof Double d ? d.intValue() : Integer.MAX_VALUE;
					r = str.codePointCount(0, str.length()) > max ? str.substring(0, str.offsetByCodePoints(0, max)) : str;
				}
				case "integer", "number" ->
				{
					if (!(value instanceof Double d) || d.isNaN() || d.isInfinite() || (type.equals("integer") && (d != Math.rint(d))))
					{
						return BAD;
					}
					double n = d;
					n = s.get("minimum") instanceof Double min ? Math.max(min, n) : n;
					n = s.get("maximum") instanceof Double max ? Math.min(max, n) : n;
					r = type.equals("integer") ? (Object) Long.valueOf((long) n) : (Object) Double.valueOf(n);
				}
				case "boolean" ->
				{
					if (!(value instanceof Boolean))
					{
						return BAD;
					}
				}
				case "null" ->
				{
					if (value != null)
					{
						return BAD;
					}
				}
				default ->
				{
					// Unknown type word - taken as it is.
				}
			}
		}
		if (s.get("enum") instanceof List<?> allowed)
		{
			for (Object a : allowed)
			{
				if ((a == null) ? (r == null) : (r instanceof Number n && a instanceof Number m) ? (n.doubleValue() == m.doubleValue()) : a.equals(r))
				{
					return r;
				}
			}
			return BAD;
		}
		return r;
	}

	/** Plain JSON writer: maps, lists, strings, numbers, booleans, null. */
	static String json(Object v)
	{
		if (v == null)
		{
			return "null";
		}
		if (v instanceof String s)
		{
			return quote(s);
		}
		if (v instanceof Double d)
		{
			return d.isNaN() || d.isInfinite() ? "0" : (d == Math.rint(d)) && (Math.abs(d) < 1e15) ? String.valueOf(d.longValue()) : String.valueOf(d);
		}
		if ((v instanceof Number) || (v instanceof Boolean))
		{
			return String.valueOf(v);
		}
		final StringBuilder sb = new StringBuilder();
		if (v instanceof Map<?, ?> map)
		{
			sb.append('{');
			for (Map.Entry<?, ?> e : map.entrySet())
			{
				sb.append(sb.length() > 1 ? "," : "").append(quote(String.valueOf(e.getKey()))).append(':').append(json(e.getValue()));
			}
			return sb.append('}').toString();
		}
		if (v instanceof List<?> list)
		{
			sb.append('[');
			for (int i = 0; i < list.size(); i++)
			{
				sb.append(i > 0 ? "," : "").append(json(list.get(i)));
			}
			return sb.append(']').toString();
		}
		return quote(String.valueOf(v));
	}

	/** @return a JSON string literal */
	static String quote(String s)
	{
		final StringBuilder sb = new StringBuilder(s.length() + 16).append('"');
		for (int i = 0; i < s.length(); i++)
		{
			final char c = s.charAt(i);
			switch (c)
			{
				case '"' -> sb.append("\\\"");
				case '\\' -> sb.append("\\\\");
				case '\n' -> sb.append("\\n");
				case '\r' -> sb.append("\\r");
				case '\t' -> sb.append("\\t");
				default -> sb.append(c < 0x20 ? String.format("\\u%04x", (int) c) : String.valueOf(c));
			}
		}
		return sb.append('"').toString();
	}

	/** @return the error message of a service's answer, one line, at most 200 chars (the caller masks the key) */
	static String errorMessage(String body)
	{
		String message = body == null ? "" : body;
		try
		{
			final Object root = AiData.parseJson(message);
			final Object error = AiData.get(root, "error");
			message = error instanceof String s ? s : AiData.getString(error, "message", message);
		}
		catch (IllegalArgumentException e)
		{
			// Not JSON - the raw text.
		}
		message = message.replaceAll("\\s+", " ").trim();
		return message.length() > 200 ? message.substring(0, 200) : message;
	}
}
