/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Raid lab (owner quiz 27.12): what the raid lab remembers - the fight plans (steps "who - does what - what must become true - what
 * to do if not") and the rules of raid fights (general by the kind of a boss, personal for one boss). A plan and a rule act only
 * after the owner confirmed them; any edit takes the confirmation off.
 * Logic file: no core calls (JDK and the module's JSON helpers only).
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** The family of {@link AiRaidLab}: called only by the family. File {@code data\aibots\raid_lab.json} (format 1), written through a .tmp. */
final class AiRaidLabState
{
	static final int MAX_PLANS = 200;
	static final int MAX_RULES = 400;
	static final int MAX_STEPS = 40;
	/** The longest text of one field. */
	static final int TEXT_MAX = 2_000;
	static final String DRAFT = "DRAFT";
	static final String CONFIRMED = "CONFIRMED";

	/** One step of a plan. */
	record Step(String who, String act, String check, String fail)
	{
	}

	/** A fight plan: {@code bossId} 0 - for any boss. */
	record Plan(int id, int bossId, String boss, String title, String note, boolean confirmed, long at, List<Step> steps)
	{
	}

	/** A rule of raid fights: scope "all", "fighters", "mages", "healers", "mana" or "boss:ID". */
	record Rule(int id, String scope, String text, boolean confirmed, long at)
	{
	}

	private static final Map<Integer, Plan> PLANS = new TreeMap<>();
	private static final Map<Integer, Rule> RULES = new TreeMap<>();
	private static int _nextPlan = 1;
	private static int _nextRule = 1;
	static volatile Path file = Path.of("data", "aibots", "raid_lab.json");
	/** The last reason a write failed, "" - none (the page shows it). */
	static volatile String writeError = "";

	private AiRaidLabState()
	{
	}

	static String cut(String s)
	{
		final String v = s == null ? "" : s.trim();
		return v.length() > TEXT_MAX ? v.substring(0, TEXT_MAX) : v;
	}

	/** Pure: a scope the lab knows, or {@code null}. */
	static String scope(String raw)
	{
		final String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
		if (s.equals("all") || s.equals("fighters") || s.equals("mages") || s.equals("healers") || s.equals("mana"))
		{
			return s;
		}
		if (s.startsWith("boss:"))
		{
			try
			{
				final int id = Integer.parseInt(s.substring(5).trim());
				return id > 0 ? "boss:" + id : null;
			}
			catch (NumberFormatException e)
			{
				return null;
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- plans

	/**
	 * A new plan (id 0) or an edit of one: always a draft afterwards.
	 * @return the id, or -1 with the reason in {@code why}
	 */
	static synchronized int putPlan(int id, int bossId, String boss, String title, String note, List<Step> steps, StringBuilder why)
	{
		if ((steps == null) || steps.isEmpty())
		{
			why.append("a plan needs at least one step");
			return -1;
		}
		if (steps.size() > MAX_STEPS)
		{
			why.append("at most ").append(MAX_STEPS).append(" steps");
			return -1;
		}
		final List<Step> clean = new ArrayList<>();
		for (Step s : steps)
		{
			if (cut(s.act()).isEmpty())
			{
				why.append("step ").append(clean.size() + 1).append(" does not say what to do");
				return -1;
			}
			clean.add(new Step(cut(s.who()), cut(s.act()), cut(s.check()), cut(s.fail())));
		}
		if (id > 0)
		{
			if (!PLANS.containsKey(id))
			{
				why.append("no plan ").append(id);
				return -1;
			}
		}
		else
		{
			if (PLANS.size() >= MAX_PLANS)
			{
				why.append("at most ").append(MAX_PLANS).append(" plans - delete an old one");
				return -1;
			}
			id = _nextPlan++;
		}
		final String name = cut(title).isEmpty() ? "plan " + id : cut(title);
		PLANS.put(id, new Plan(id, Math.max(0, bossId), cut(boss), name, cut(note), false, System.currentTimeMillis(), List.copyOf(clean)));
		save();
		return id;
	}

	/** Pure: the owner confirms the version he saw - a plan edited since ({@code seenAt} is not its time; 0 - not told) is not confirmed. */
	static boolean stale(long seenAt, long at)
	{
		return (seenAt != 0) && (seenAt != at);
	}

	/** The time of the last edit of a plan, 0 - no such plan. */
	static synchronized long planAt(int id)
	{
		final Plan p = PLANS.get(id);
		return p == null ? 0 : p.at();
	}

	/** The owner's word about a plan: confirmed, or back to a draft. */
	static synchronized boolean settlePlan(int id, boolean confirm)
	{
		final Plan p = PLANS.get(id);
		if (p == null)
		{
			return false;
		}
		PLANS.put(id, new Plan(p.id(), p.bossId(), p.boss(), p.title(), p.note(), confirm, System.currentTimeMillis(), p.steps()));
		save();
		return true;
	}

	static synchronized boolean dropPlan(int id)
	{
		if (PLANS.remove(id) == null)
		{
			return false;
		}
		save();
		return true;
	}

	static synchronized Plan plan(int id)
	{
		return PLANS.get(id);
	}

	static synchronized List<Plan> plans()
	{
		return new ArrayList<>(PLANS.values());
	}

	// ---------------------------------------------------------------- rules

	/** A new rule (id 0) or an edit of one: always a draft afterwards. @return the id, or -1 with the reason */
	static synchronized int putRule(int id, String rawScope, String text, StringBuilder why)
	{
		final String sc = scope(rawScope);
		if (sc == null)
		{
			why.append("scope must be all, fighters, mages, healers, mana or boss:ID");
			return -1;
		}
		if (cut(text).isEmpty())
		{
			why.append("the rule is empty");
			return -1;
		}
		if (id > 0)
		{
			if (!RULES.containsKey(id))
			{
				why.append("no rule ").append(id);
				return -1;
			}
		}
		else
		{
			if (RULES.size() >= MAX_RULES)
			{
				why.append("at most ").append(MAX_RULES).append(" rules - delete an old one");
				return -1;
			}
			id = _nextRule++;
		}
		RULES.put(id, new Rule(id, sc, cut(text), false, System.currentTimeMillis()));
		save();
		return id;
	}

	static synchronized boolean settleRule(int id, boolean confirm)
	{
		final Rule r = RULES.get(id);
		if (r == null)
		{
			return false;
		}
		RULES.put(id, new Rule(r.id(), r.scope(), r.text(), confirm, System.currentTimeMillis()));
		save();
		return true;
	}

	static synchronized boolean dropRule(int id)
	{
		if (RULES.remove(id) == null)
		{
			return false;
		}
		save();
		return true;
	}

	static synchronized List<Rule> rules()
	{
		return new ArrayList<>(RULES.values());
	}

	// ---------------------------------------------------------------- JSON, the file

	private static String q(String s)
	{
		return AiLlm.jsonString(s == null ? "" : s);
	}

	static synchronized String plansJson()
	{
		final StringBuilder sb = new StringBuilder("[");
		int n = 0;
		for (Plan p : PLANS.values())
		{
			sb.append(n++ == 0 ? "" : ",").append("{\"id\":").append(p.id()).append(",\"bossId\":").append(p.bossId()).append(",\"boss\":").append(q(p.boss())).append(",\"title\":").append(q(p.title())).append(",\"note\":").append(q(p.note())).append(",\"status\":\"").append(p.confirmed() ? CONFIRMED : DRAFT).append("\",\"at\":").append(p.at()).append(",\"steps\":[");
			int k = 0;
			for (Step s : p.steps())
			{
				sb.append(k++ == 0 ? "" : ",").append("{\"who\":").append(q(s.who())).append(",\"act\":").append(q(s.act())).append(",\"check\":").append(q(s.check())).append(",\"fail\":").append(q(s.fail())).append('}');
			}
			sb.append("]}");
		}
		return sb.append(']').toString();
	}

	static synchronized String rulesJson()
	{
		final StringBuilder sb = new StringBuilder("[");
		int n = 0;
		for (Rule r : RULES.values())
		{
			sb.append(n++ == 0 ? "" : ",").append("{\"id\":").append(r.id()).append(",\"scope\":").append(q(r.scope())).append(",\"text\":").append(q(r.text())).append(",\"status\":\"").append(r.confirmed() ? CONFIRMED : DRAFT).append("\",\"at\":").append(r.at()).append('}');
		}
		return sb.append(']').toString();
	}

	static synchronized String fileJson()
	{
		return "{\"format\":1,\"nextPlan\":" + _nextPlan + ",\"nextRule\":" + _nextRule + ",\"plans\":" + plansJson() + ",\"rules\":" + rulesJson() + "}";
	}

	private static void save()
	{
		try
		{
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, fileJson(), StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
			writeError = "";
		}
		catch (IOException e)
		{
			writeError = "cannot write " + file.getFileName() + ": " + e.getMessage();
		}
	}

	private static int num(Object o, String key, int def)
	{
		return (o instanceof Map<?, ?> m) && (m.get(key) instanceof Number n) ? n.intValue() : def;
	}

	private static long numL(Object o, String key, long def)
	{
		return (o instanceof Map<?, ?> m) && (m.get(key) instanceof Number n) ? n.longValue() : def;
	}

	/** Server start (and the harness): a broken or missing file is an empty record. */
	static synchronized void load()
	{
		PLANS.clear();
		RULES.clear();
		_nextPlan = 1;
		_nextRule = 1;
		try
		{
			if (!Files.exists(file))
			{
				return;
			}
			final Object root = AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8));
			final List<?> plans = AiData.getList(root, "plans");
			for (Object o : plans == null ? List.of() : plans)
			{
				final int id = num(o, "id", 0);
				final List<Step> steps = new ArrayList<>();
				final List<?> raw = AiData.getList(o, "steps");
				for (Object s : raw == null ? List.of() : raw)
				{
					steps.add(new Step(AiData.getString(s, "who", ""), AiData.getString(s, "act", ""), AiData.getString(s, "check", ""), AiData.getString(s, "fail", "")));
				}
				if ((id > 0) && !steps.isEmpty())
				{
					PLANS.put(id, new Plan(id, num(o, "bossId", 0), AiData.getString(o, "boss", ""), AiData.getString(o, "title", "plan " + id), AiData.getString(o, "note", ""), CONFIRMED.equals(AiData.getString(o, "status", DRAFT)), numL(o, "at", 0), List.copyOf(steps)));
					_nextPlan = Math.max(_nextPlan, id + 1);
				}
			}
			final List<?> rules = AiData.getList(root, "rules");
			for (Object o : rules == null ? List.of() : rules)
			{
				final int id = num(o, "id", 0);
				final String sc = scope(AiData.getString(o, "scope", ""));
				final String text = AiData.getString(o, "text", "");
				if ((id > 0) && (sc != null) && !text.isBlank())
				{
					RULES.put(id, new Rule(id, sc, text, CONFIRMED.equals(AiData.getString(o, "status", DRAFT)), numL(o, "at", 0)));
					_nextRule = Math.max(_nextRule, id + 1);
				}
			}
			_nextPlan = Math.max(_nextPlan, num(root, "nextPlan", 1));
			_nextRule = Math.max(_nextRule, num(root, "nextRule", 1));
		}
		catch (IOException | RuntimeException e)
		{
			writeError = "raid_lab.json is not read: " + e;
		}
	}
}
