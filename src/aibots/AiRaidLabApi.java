/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Raid lab (owner quiz 27.12): the doors of the raid lab - the paths of its page (and of Claude, who writes the fight plans and
 * leads the squad over the same paths from the developer's machine).
 * Logic file: no core calls (the hands are AiRaidLab's).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The paths (family {@link AiRaidLab}). GET only shows: {@value #STATE}, {@value #META}; everything else changes something and is
 * POST only (AiMap lets a POST in only with its header, from 127.0.0.1). The squad's bots, the commands to them and the timeline
 * are the dungeon lab's paths ({@code /api/dlab/*}).
 */
final class AiRaidLabApi
{
	static final String PREFIX = "/api/rlab/";
	static final String STATE = "/api/rlab/state";
	static final String META = "/api/rlab/meta";
	static final String BOSS_SPAWN = "/api/rlab/boss/spawn";
	static final String BOSS_REMOVE = "/api/rlab/boss/remove";
	static final String BOSS_REVIVE = "/api/rlab/boss/revive";
	static final String BOSS_GOTO = "/api/rlab/boss/goto";
	static final String SQUAD_HERE = "/api/rlab/squad/here";
	static final String PLAN = "/api/rlab/plan";
	static final String PLAN_SETTLE = "/api/rlab/plan/settle";
	static final String PLAN_DELETE = "/api/rlab/plan/delete";
	static final String RULE = "/api/rlab/rule";
	static final String RULE_SETTLE = "/api/rlab/rule/settle";
	static final String RULE_DELETE = "/api/rlab/rule/delete";
	/** The paths that only show. */
	static final Set<String> READS = Set.of(STATE, META);
	/** The paths that change something: POST only. */
	static final String SQUAD_FIGHT = "/api/rlab/squad/fight";
	static final String SQUAD_STOP = "/api/rlab/squad/stop";
	static final String SQUAD_MANA = "/api/rlab/squad/mana";
	static final Set<String> WRITES = Set.of(BOSS_SPAWN, BOSS_REMOVE, BOSS_REVIVE, BOSS_GOTO, SQUAD_HERE, SQUAD_FIGHT, SQUAD_STOP, SQUAD_MANA, PLAN, PLAN_SETTLE, PLAN_DELETE, RULE, RULE_SETTLE, RULE_DELETE);

	/** The answer of every changing path while life.ini DebugLabs is false (the same words as the dungeon lab's). */
	static final String LABS_OFF = "the debug labs are switched off (settings page, the tab of the server: DebugLabs)";

	private AiRaidLabApi()
	{
	}

	static String error(String why)
	{
		return "{\"ok\":false,\"error\":" + AiLlm.jsonString(why) + "}";
	}

	private static String ok(String why)
	{
		return why == null ? "{\"ok\":true}" : error(why);
	}

	private static int num(Object body, String key, int def)
	{
		return (body instanceof Map<?, ?> m) && (m.get(key) instanceof Number n) ? n.intValue() : def;
	}

	private static String str(Object body, String key)
	{
		return (body instanceof Map<?, ?> m) && (m.get(key) instanceof String s) ? s.trim() : "";
	}

	private static boolean flag(Object body, String key)
	{
		return (body instanceof Map<?, ?> m) && Boolean.TRUE.equals(m.get(key));
	}

	/** Pure: the steps of a plan from the request body; a step that is not an object is an error ({@code null}). */
	static List<AiRaidLabState.Step> steps(Object raw)
	{
		final List<AiRaidLabState.Step> out = new ArrayList<>();
		if (!(raw instanceof List<?> l))
		{
			return raw == null ? out : null;
		}
		for (Object o : l)
		{
			if (!(o instanceof Map<?, ?>))
			{
				return null;
			}
			out.add(new AiRaidLabState.Step(str(o, "who"), str(o, "act"), str(o, "check"), str(o, "fail")));
		}
		return out;
	}

	/**
	 * One request.
	 * @return the JSON answer, or {@code null} for a path that is not the raid lab's
	 */
	static String handle(String path, boolean post, Map<String, String> q, Object body)
	{
		if ((path == null) || !path.startsWith(PREFIX) || (!READS.contains(path) && !WRITES.contains(path)))
		{
			return null;
		}
		if (WRITES.contains(path) && !post)
		{
			return error("POST only");
		}
		if (WRITES.contains(path) && !AiLife.debugLabs())
		{
			return error(LABS_OFF); // life.ini DebugLabs = false: the page only shows.
		}
		if (WRITES.contains(path) && !(body instanceof Map<?, ?>))
		{
			return error("the body is not a JSON object");
		}
		try
		{
			return switch (path)
			{
				case STATE -> AiRaidLab.stateJson();
				case META -> AiRaidLab.metaJson();
				case BOSS_SPAWN -> spawn(body);
				case BOSS_REMOVE -> remove(body);
				case BOSS_REVIVE -> ok(AiRaidLab.revive(num(body, "id", 0)));
				case BOSS_GOTO -> ok(AiRaidLab.gotoBoss(num(body, "id", 0), str(body, "gm")));
				case SQUAD_HERE -> ok(AiRaidLab.squadHere(num(body, "group", 0), str(body, "gm")));
				case SQUAD_FIGHT -> ok(AiRaidLab.squadFight(num(body, "group", 0), str(body, "gm")));
				case SQUAD_STOP -> ok(AiRaidLab.squadStop(num(body, "group", 0)));
				case SQUAD_MANA -> ok(AiRaidLab.squadMana(num(body, "group", 0), flag(body, "allowed")));
				case PLAN -> plan(body);
				case PLAN_SETTLE -> settlePlan(body);
				case PLAN_DELETE -> AiRaidLabState.dropPlan(num(body, "id", 0)) ? ok(null) : error("no such plan");
				case RULE -> rule(body);
				case RULE_SETTLE -> AiRaidLabState.settleRule(num(body, "id", 0), flag(body, "confirm")) ? ok(null) : error("no such rule");
				case RULE_DELETE -> AiRaidLabState.dropRule(num(body, "id", 0)) ? ok(null) : error("no such rule");
				default -> null;
			};
		}
		catch (RuntimeException e)
		{
			return error("server error (" + e + ")");
		}
	}

	private static String spawn(Object body)
	{
		final String key = AiRaidLab.spawnTest(num(body, "id", 0), str(body, "gm"));
		return key.startsWith("!") ? error(key.substring(1)) : "{\"ok\":true,\"key\":" + key + "}";
	}

	private static String remove(Object body)
	{
		final int key = flag(body, "all") ? 0 : num(body, "key", -1);
		if (key < 0)
		{
			return error("key of the test boss, or all");
		}
		final int removed = AiRaidLab.removeTest(key);
		return removed == 0 ? error("no such test boss") : "{\"ok\":true,\"removed\":" + removed + "}";
	}

	private static String plan(Object body)
	{
		final List<AiRaidLabState.Step> steps = steps(((Map<?, ?>) body).get("steps"));
		if (steps == null)
		{
			return error("steps must be a list of {who, act, check, fail}");
		}
		final StringBuilder why = new StringBuilder();
		final int id = AiRaidLabState.putPlan(num(body, "id", 0), num(body, "bossId", 0), str(body, "boss"), str(body, "title"), str(body, "note"), steps, why);
		return id < 0 ? error(why.toString()) : "{\"ok\":true,\"id\":" + id + "}";
	}

	/** A confirmation names the version the owner saw ("at"): a plan edited since is not confirmed blindly. */
	private static String settlePlan(Object body)
	{
		final int id = num(body, "id", 0);
		final boolean confirm = flag(body, "confirm");
		final long seenAt = ((Map<?, ?>) body).get("at") instanceof Number n ? n.longValue() : 0;
		if (confirm && AiRaidLabState.stale(seenAt, AiRaidLabState.planAt(id)))
		{
			return error("the plan was changed after you saw it - read it again and confirm");
		}
		return AiRaidLabState.settlePlan(id, confirm) ? ok(null) : error("no such plan");
	}

	private static String rule(Object body)
	{
		final StringBuilder why = new StringBuilder();
		final int id = AiRaidLabState.putRule(num(body, "id", 0), str(body, "scope"), str(body, "text"), why);
		return id < 0 ? error(why.toString()) : "{\"ok\":true,\"id\":" + id + "}";
	}
}
