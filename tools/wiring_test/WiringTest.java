package org.l2jmobius.gameserver.aibots;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ADR-0037 wave B3a harness: the powers and the cloud wired into the talk and the plan, without the game.
 * <ul>
 * <li>the grammar: without the right no {@code power} at all, with it exactly {@code AiPowers.actionNames()} (never the bare "power");</li>
 * <li>the plan entry ({@code AiTools.fromPlan}): a count of 5 000 000 reaches the power's check uncut; {@code power_*} without the right or
 * with a foreign verb - "no such action"; a skill file gives no POWER step; POWER is not teachable;</li>
 * <li>the "yes" machine ({@code AiCompanionService.reply}): yes / no / too late of a dangerous power, the offer of the strong model,
 * the power first;</li>
 * <li>the cloud lane ({@code AiLlm.talkVia}) against {@code tools\cloud_test\fake_cloud.py}: the cloud's answer is used, a failure goes
 * to the local path (two in a row - trouble), a bot's line, another speaker, the cloud mode off never reach the cloud;</li>
 * <li>by the text of the sources: the wrapper stands in exactly three places of AiLlm, both "the local model is down" conditions know the
 * cloud lane, the HTML windows of a power are muted first in AiBotManager.onHtml.</li>
 * </ul>
 * Arguments: the project folder, the port of the fake cloud. Run from an empty folder with {@code -Daibots.vault=<temp>} (run.ps1).
 */
public class WiringTest
{
	static int ok;
	static int bad;
	static final long T0 = 1_000_000_000L;
	static final String KEY = "sk-wiring-0123456789-ABCDEFghijkl";
	static final String SCHEMA = "{\"type\":\"object\",\"properties\":{\"say\":{\"type\":\"string\",\"maxLength\":200}},\"required\":[\"say\"]}";
	static final List<String[]> MESSAGES = List.of(new String[]
	{
		"system",
		"/no_think Ты — Claude."
	}, new String[]
	{
		"user",
		"Привет"
	});
	static final Object LOCAL = new Object();
	static final HttpClient HTTP = HttpClient.newHttpClient();
	static String _base;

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

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			final Path project = Path.of(args[0]);
			_base = "http://127.0.0.1:" + args[1];
			AiPowers.load(project.resolve("kb").resolve("powers.json"));
			grammar();
			plan();
			skills();
			machine();
			cloud();
			sources(project.resolve("src").resolve("aibots"));
			System.out.println(bad == 0 ? "ALL OK, " + ok : "FAILED " + bad + " of " + (ok + bad));
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("FAILED: exception after " + ok + " ok, " + bad + " failed");
		}
		System.exit(code);
	}

	// ---------------------------------------------------------------- the grammar

	static List<String> actionEnum(String schema)
	{
		final Object root = AiData.parseJson(schema);
		final Object action = AiData.get(AiData.get(AiData.get(AiData.get(AiData.get(root, "properties"), "plan"), "items"), "properties"), "action");
		final List<String> out = new ArrayList<>();
		for (Object o : AiData.getList(action, "enum"))
		{
			out.add(String.valueOf(o));
		}
		return out;
	}

	static void grammar()
	{
		final List<String> names = AiPowers.actionNames();
		check((names.size() >= 26) && (names.size() == AiPowers.all().size()), "the catalog gives a plan action power_<verb> for each of its " + AiPowers.all().size() + " powers (" + names.size() + ")");
		for (boolean lookups : new boolean[]
		{
			true,
			false
		})
		{
			final String s = AiLlm.schema(lookups, false);
			check(!s.toLowerCase().contains("power"), "schema(lookup " + lookups + ", no right): no \"power\" at all");
			check(!actionEnum(s).isEmpty() && actionEnum(s).contains("buy"), "schema(lookup " + lookups + ", no right): the usual actions stay");
		}
		final List<String> withRight = actionEnum(AiLlm.schema(true, true));
		final Set<String> powers = new HashSet<>();
		for (String a : withRight)
		{
			if (a.contains("power"))
			{
				powers.add(a);
			}
		}
		check(powers.equals(new HashSet<>(names)), "schema(right): the power actions are exactly AiPowers.actionNames() (" + powers.size() + ")");
		check(!withRight.contains("power"), "schema(right): never the bare \"power\"");
		check(withRight.size() == (actionEnum(AiLlm.schema(true, false)).size() + names.size()), "schema(right): the usual actions + the powers, nothing else");
		check(AiLlm.schema(false, true).contains("\"power_gm\""), "schema(right, no lookup): the powers too");
		// Corruption: an enum with the bare action would be caught.
		check(actionEnum("{\"properties\":{\"plan\":{\"items\":{\"properties\":{\"action\":{\"enum\":[\"stay\",\"power\"]}}}}}}").contains("power"), "corruption: a bare \"power\" in an enum is seen");
	}

	// ---------------------------------------------------------------- the plan entry

	static AiPowers.Facts facts()
	{
		return new AiPowers.Facts(80, List.of(), "Hero", "Hero", "HUMAN", 100);
	}

	static Object entry(String action, String item, long count, String target)
	{
		return AiData.parseJson("{\"action\":\"" + action + "\",\"item\":\"" + item + "\",\"count\":" + count + ",\"target\":\"" + target + "\"}");
	}

	static void plan()
	{
		final List<String> asked = new ArrayList<>();
		AiTools.Checked c = AiTools.fromPlan(entry("power_adena", "", 5_000_000, "я"), "Hero", true, (verb, who) ->
		{
			asked.add(verb + "|" + who);
			return facts();
		});
		check((c != null) && (c.step() != null) && (c.step().action() == AiGoals.Action.POWER), "power_adena with the right -> a POWER step" + (c != null && c.error() != null ? " (" + c.error() + ")" : ""));
		check((c != null) && (c.step() != null) && (c.step().count() == 5_000_000), "count 5 000 000 reaches the check uncut (" + (c == null || c.step() == null ? "-" : c.step().count()) + ")");
		check((c != null) && (c.step() != null) && AiCompanionService.packedPart(c.step().target(), 3).equals("5000000") && AiCompanionService.packedPart(c.step().target(), 0).equals("adena"), "the packed step keeps the verb and 5000000");
		check(asked.equals(List.of("adena|я")), "the facts asked once for (adena, я): " + asked);
		final AiPowers.Checked again = AiPowers.recheck(c == null || c.step() == null ? "" : c.step().target(), facts());
		check(again.ok() && (again.call().count() == 5_000_000), "the packed step checks again to the same count");
		check(AiTools.toStep(AiGoals.Action.SELL_BUFFS, "", 5_000_000, "", "Hero").step().count() == 5_000_000, "the other steps keep their own cut (sell_buffs, up to 9 999 999)");
		check(AiTools.toStep(AiGoals.Action.POWER, "", 5, "", "Hero").step() == null, "toStep refuses a bare POWER");
		// Without the right / a foreign verb / the bare action: "no such action", no facts asked.
		asked.clear();
		c = AiTools.fromPlan(entry("power_adena", "", 100, "я"), "Hero", false, (verb, who) ->
		{
			asked.add(verb);
			return facts();
		});
		check((c != null) && (c.step() == null) && c.error().contains("такого действия нет") && asked.isEmpty(), "power_adena without the right -> no such action, no facts: " + (c == null ? null : c.error()));
		c = AiTools.fromPlan(entry("power_ban", "", 0, "Vasya"), "Hero", true, (verb, who) -> facts());
		check((c != null) && (c.step() == null) && c.error().contains("такого действия нет"), "power_ban (not in the catalog) -> no such action");
		c = AiTools.fromPlan(entry("power", "", 0, ""), "Hero", true, (verb, who) -> facts());
		check((c != null) && (c.step() == null) && c.error().contains("такого действия нет"), "the bare power -> no such action");
		c = AiTools.fromPlan(entry("POWER_ADENA", "", 10, "я"), "Hero", true, (verb, who) -> facts());
		check((c != null) && (c.step() != null) && (c.step().count() == 10), "POWER_ADENA in another case - the same power");
		c = AiTools.fromPlan(entry("power_adena", "", 0, "я"), "Hero", true, (verb, who) -> facts());
		check((c != null) && (c.step() == null) && (c.error() != null) && c.error().startsWith("power_adena: "), "count 0 of adena (1.., no default) -> the power's own error: " + (c == null ? null : c.error()));
		c = AiTools.fromPlan(entry("power_sky", "night", 0, ""), "Hero", true, (verb, who) -> facts());
		check((c != null) && (c.step() != null) && (c.step().count() == 0), "count 0 of sky (0..600) is a value, not \"none\"");
		c = AiTools.fromPlan(entry("stay", "", 0, ""), "Hero", true, (verb, who) -> facts());
		check((c != null) && (c.step() != null) && (c.step().action() == AiGoals.Action.STAY), "an ordinary action -> toStep as before");
		check(AiTools.fromPlan(entry("none", "", 0, ""), "Hero", true, (verb, who) -> facts()) == null, "none -> skipped");
		check(AiTools.fromPlan(entry("fly_to_moon", "", 0, ""), "Hero", true, (verb, who) -> facts()) == null, "an unknown action -> skipped as before");
		final AiTools.Checked danger = AiTools.fromPlan(entry("power_sex", "", 0, ""), "Hero", true, (verb, who) -> facts());
		check((danger != null) && (danger.step() != null) && AiCompanionService.packedPart(danger.step().target(), 2).equals("Hero"), "a dangerous power keeps the name shown (the target of the owner): " + (danger == null || danger.step() == null ? null : danger.step().target().replace(AiGoals.ARG_SEP, "|")));
	}

	// ---------------------------------------------------------------- skills

	static void skills()
	{
		final List<AiGoals.Step> steps = AiGoals.skillSteps(List.of(new String[]
		{
			"power",
			"x",
			"0",
			"5"
		}, new String[]
		{
			"stay",
			"",
			"0",
			"0"
		}, new String[]
		{
			"power_adena",
			"",
			"0",
			"100"
		}, new String[]
		{
			"do_skill",
			"loop",
			"0",
			"0"
		}), "Hero");
		check((steps.size() == 1) && (steps.get(0).action() == AiGoals.Action.STAY), "a skill file with power lines gives only its STAY step (" + steps + ")");
		check(!AiGoals.TEACHABLE.contains(AiGoals.Action.POWER), "POWER is not teachable");
		check(AiGoals.TEACHABLE.contains(AiGoals.Action.BUY), "corruption: TEACHABLE is the real set (buy is in it)");
	}

	// ---------------------------------------------------------------- the "yes" machine

	static void machine()
	{
		final AiPowers.Call sex = AiPowers.check("sex", "", AiPowers.NO_COUNT, "", facts()).call();
		check((sex != null) && AiPowers.needsYes(sex), "sex is a dangerous call");
		final AiPowers.Pending p = new AiPowers.Pending();
		final AiCompanionService.Offer o = new AiCompanionService.Offer();
		p.ask(sex, T0);
		o.make("сделай мне меч и проводи", "Hero", T0);
		AiCompanionService.Reply r = AiCompanionService.reply(p, "Hero", o, "hero", "да", T0 + 1000);
		check((r.answer() == AiCompanionService.Answer.POWER_YES) && (r.call() == sex), "yes: the power first (any case of the owner)");
		check(o.waiting(T0 + 1000), "the offer still waits after the power took the yes");
		r = AiCompanionService.reply(p, "Hero", o, "Hero", "давай", T0 + 2000);
		check((r.answer() == AiCompanionService.Answer.STRONG_YES) && "сделай мне меч и проводи".equals(r.line()), "the next yes - the strong model with the kept line");
		check(!o.waiting(T0 + 2000) && (AiCompanionService.reply(p, "Hero", o, "Hero", "да", T0 + 3000).answer() == AiCompanionService.Answer.NONE), "nothing waits - a yes is a plain line");
		p.ask(sex, T0);
		r = AiCompanionService.reply(p, "Hero", o, "Hero", "нет, не надо", T0 + 1000);
		check((r.answer() == AiCompanionService.Answer.POWER_NO) && (p.call() == null), "no: the power dropped");
		p.ask(sex, T0);
		check(AiCompanionService.reply(p, "Hero", o, "Other", "да", T0 + 1000).answer() == AiCompanionService.Answer.NONE, "another player's yes - nothing");
		check(AiCompanionService.reply(p, "Hero", o, "Hero", "а что это значит", T0 + 2000).answer() == AiCompanionService.Answer.NONE && p.waiting(T0 + 2000), "another line of the owner - the power still waits");
		check(AiCompanionService.reply(p, "Hero", o, "Hero", "не уверен", T0 + 2500).answer() == AiCompanionService.Answer.NONE && p.waiting(T0 + 2500), "«не уверен» is no yes (and no no) - still waits");
		check(AiCompanionService.reply(p, "Hero", o, "Hero", "да", T0 + AiPowers.WAIT_YES_MS + 1).answer() == AiCompanionService.Answer.NONE, "too late: the yes does nothing");
		check((p.call() == null) && !p.waiting(T0 + AiPowers.WAIT_YES_MS + 2), "too late: the power dropped silently");
		o.make("line", "Hero", T0);
		check(AiCompanionService.reply(new AiPowers.Pending(), null, o, "Hero", "нет", T0 + 1000).answer() == AiCompanionService.Answer.STRONG_NO, "no to the offer");
		o.make("line", "Hero", T0);
		check(AiCompanionService.reply(new AiPowers.Pending(), null, o, "Hero", "да", T0 + AiCompanionService.STRONG_WAIT_MS + 1).answer() == AiCompanionService.Answer.NONE && !o.waiting(T0), "the offer too late - dropped");
		o.make("line", "Hero", T0);
		check(AiCompanionService.reply(new AiPowers.Pending(), null, o, "Other", "да", T0 + 1000).answer() == AiCompanionService.Answer.NONE && o.waiting(T0 + 1000), "another player's yes to the offer - nothing, it waits");
		// Corruption: without a waiting power the same yes goes to the offer.
		check(AiCompanionService.reply(new AiPowers.Pending(), "Hero", o, "Hero", "да", T0 + 1000).answer() == AiCompanionService.Answer.STRONG_YES, "corruption: no power waits - the yes is the offer's");
	}

	// ---------------------------------------------------------------- the cloud lane

	/** A cloud that answers {"say": "x"} and counts the times it was asked. */
	static java.util.function.Supplier<String> counting(AtomicInteger n)
	{
		return () ->
		{
			n.incrementAndGet();
			return "{\"say\":\"x\"}";
		};
	}

	static String http(String path, String body) throws Exception
	{
		final HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(_base + path));
		final HttpRequest request = body == null ? b.GET().build() : b.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
		return HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).body();
	}

	static int hits() throws Exception
	{
		int n = 0;
		for (Object h : (List<?>) AiData.parseJson(http("/hits", null)))
		{
			if (String.valueOf(AiData.getString(h, "path", "")).endsWith("/v1/messages"))
			{
				n++;
			}
		}
		return n;
	}

	static void set(String key, String value)
	{
		if (!AiLife.setValue(key, value))
		{
			throw new IllegalStateException("setValue " + key);
		}
	}

	static void state(boolean cloud) throws Exception
	{
		final Path dir = Path.of("companion").toAbsolutePath();
		Files.createDirectories(dir);
		Files.writeString(dir.resolve(AiCompanionState.FILE_NAME), AiCompanionState.toJson(new AiCompanionState.Data(cloud, List.of(new AiCompanionState.Entry("Claude", true, "Hero", false, 0, 0, 0, 1)))), StandardCharsets.UTF_8);
		AiCompanionState.dir = dir;
		AiCompanion.forgetLoaded();
		AiModels.set("Claude", cloud); // 21.12: the list of the bots is the only switch.
	}

	static void cloud() throws Exception
	{
		final Path ini = Path.of("data", "aibots", "life.ini");
		Files.createDirectories(ini.getParent());
		Files.writeString(ini, "# wiring test\r\n", StandardCharsets.UTF_8);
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
		check(AiCloud.saveKey(KEY) == null, "test key saved (temp vault)");
		state(true);
		check(AiCloud.ready(), "the cloud is ready: " + AiCloud.block());
		check(AiLlm.cloudLane("Claude", AiLlm.Prio.PLAYER, "hero"), "the lane: her owner's line (any case)");
		check(!AiLlm.cloudLane("Claude", AiLlm.Prio.BOT, "Hero") && !AiLlm.cloudLane("Claude", AiLlm.Prio.LIFE, "Hero"), "the lane: a bot's line / background - closed");
		check(AiLlm.cloudLane("Claude", AiLlm.Prio.PLAYER, "Other") && !AiLlm.cloudLane("Orard", AiLlm.Prio.PLAYER, "Hero"), "the lane: a marked bot - any live player; an unmarked one - closed");

		final AtomicInteger local = new AtomicInteger();
		final AtomicInteger asked = new AtomicInteger();
		http("/set", "{\"mode\":\"ok\",\"text\":\"{\\\"say\\\":\\\"из облака\\\"}\"}");
		http("/clear", null);
		AiLlm.CloudTurn turn = new AiLlm.CloudTurn("Hero");
		Object answer = AiLlm.talkVia("Claude", AiLlm.Prio.PLAYER, turn, () -> AiCloud.answer("Claude", MESSAGES, SCHEMA, 0.7, 100), () ->
		{
			local.incrementAndGet();
			return LOCAL;
		});
		check("из облака".equals(AiData.getString(answer, "say", null)) && (local.get() == 0), "the cloud's answer is used, the local model not called");
		check(turn.used && (turn.misses == 0) && !turn.trouble() && (hits() == 1), "one request reached the cloud, the turn knows it");

		http("/set", "{\"mode\":\"ok\",\"text\":\"{\\\"nope\\\":1}\"}");
		turn = new AiLlm.CloudTurn("Hero");
		answer = AiLlm.talkVia("Claude", AiLlm.Prio.PLAYER, turn, () -> AiCloud.answer("Claude", MESSAGES, SCHEMA, 0.7, 100), () ->
		{
			local.incrementAndGet();
			return LOCAL;
		});
		check((answer == LOCAL) && (local.get() == 1), "an answer not by the schema -> the local path is called");
		check(!turn.used && (turn.misses == 1) && !turn.trouble(), "one miss - no trouble yet");
		answer = AiLlm.talkVia("Claude", AiLlm.Prio.PLAYER, turn, () -> AiCloud.answer("Claude", MESSAGES, SCHEMA, 0.7, 100), () ->
		{
			local.incrementAndGet();
			return LOCAL;
		});
		check((answer == LOCAL) && (turn.misses == 2) && turn.trouble(), "two misses in a row - trouble (the strong model may be offered)");
		http("/set", "{\"mode\":\"ok\",\"text\":\"{\\\"say\\\":\\\"снова\\\"}\"}");
		turn = new AiLlm.CloudTurn("Hero");
		answer = AiLlm.talkVia("Claude", AiLlm.Prio.PLAYER, turn, () -> AiCloud.answer("Claude", MESSAGES, SCHEMA, 0.7, 100), () -> LOCAL);
		check("снова".equals(AiData.getString(answer, "say", null)) && (turn.misses == 0), "an answer again - the misses back to 0");
		turn.planErrors = true;
		check(turn.trouble(), "plan errors after the fix on the cloud - trouble");
		final AiLlm.CloudTurn localOnly = new AiLlm.CloudTurn("Hero");
		localOnly.planErrors = true;
		check(!localOnly.trouble(), "plan errors of the local model - no offer of the strong cloud model");

		// Never to the cloud: a bot's line, another speaker, no turn, the cloud mode off, CloudEnabled off.
		http("/clear", null);
		local.set(0);
		AiLlm.talkVia("Claude", AiLlm.Prio.BOT, new AiLlm.CloudTurn("Hero"), counting(asked), () ->
		{
			local.incrementAndGet();
			return LOCAL;
		});
		check((asked.get() == 0) && (local.get() == 1) && (hits() == 0), "a bot's line: the cloud not asked, the local model answers");
		AiLlm.talkVia("Orard", AiLlm.Prio.PLAYER, new AiLlm.CloudTurn("Hero"), counting(asked), () -> LOCAL);
		check(asked.get() == 0, "an unmarked bot: the cloud not asked");
		check(AiLlm.cloudAnswer("Claude", AiLlm.Prio.PLAYER, null, counting(asked)) == null && (asked.get() == 0), "no turn: the cloud not asked");
		state(false);
		AiLlm.talkVia("Claude", AiLlm.Prio.PLAYER, new AiLlm.CloudTurn("Hero"), counting(asked), () -> LOCAL);
		check(asked.get() == 0, "her mark is off: the cloud not asked");
		state(true);
		set("CloudEnabled", "false");
		check(!AiLlm.cloudLane("Claude", AiLlm.Prio.PLAYER, "Hero"), "CloudEnabled = false: the lane closed");
		set("CloudEnabled", "true");
		// Corruption: the counting supplier is really called when the lane is open.
		AiLlm.talkVia("Claude", AiLlm.Prio.PLAYER, new AiLlm.CloudTurn("Hero"), counting(asked), () -> LOCAL);
		check(asked.get() == 1, "corruption: the lane open - the supplier is asked");
		AiCloud.clearKey();
	}

	// ---------------------------------------------------------------- by the text of the sources

	static int count(String text, String regex)
	{
		final Matcher m = Pattern.compile(regex).matcher(text);
		int n = 0;
		while (m.find())
		{
			n++;
		}
		return n;
	}

	/** The body of the method whose signature starts with {@code signature} (up to the closing brace at one tab). */
	static String body(String text, String signature)
	{
		final int at = text.indexOf(signature);
		if (at < 0)
		{
			return "";
		}
		final Matcher m = Pattern.compile("\\n\\t\\}\\r?\\n").matcher(text);
		return m.find(at) ? text.substring(at, m.end()) : text.substring(at);
	}

	/** The refusal of the owner's own words, then the relay mark, then the whisper in the owner's name - in this order. */
	static boolean relayBeforeHeard(String text)
	{
		final int refuse = text.indexOf("AiPowersCheck.ownerOnly(said, bot.getName())");
		final int mark = text.indexOf("AiCompanion.relay(bot.getName(), said);");
		final int heard = text.indexOf(".heard(owner, ChatType.WHISPER, bot, said)");
		return (refuse >= 0) && (mark > refuse) && (heard > mark);
	}

	static void sources(Path src) throws Exception
	{
		final String llm = Files.readString(src.resolve("AiLlm.java"), StandardCharsets.UTF_8);
		check(count(llm, "\\bplayerCall\\(") == 4, "AiLlm: playerCall - the definition and three uses (" + count(llm, "\\bplayerCall\\(") + ")");
		check(count(llm, "private Object playerCall\\(") == 1, "AiLlm: one definition of the wrapper");
		for (String sig : new String[]
		{
			"void requestReport(",
			"private Decision agent(",
			"private Decision converse("
		})
		{
			final String b = body(llm, sig);
			check(!b.isEmpty() && (count(b, "\\bplayerCall\\(") == 1) && (count(b, "(?<![\\w.])call\\(") == 0), "AiLlm " + sig + "): the wrapper, no direct call()");
		}
		check(count(llm, "_llmDownUntil\\) \\|\\| cloudLane\\(") == 2, "AiLlm: both \"local model down\" conditions know the cloud lane");
		check(body(llm, "private static String systemPrompt(").contains("Action.POWER"), "AiLlm: the fallback list of actions leaves POWER out");
		check(body(llm, "private static String userPrompt(").contains("AiPowers.promptBlock(text)"), "AiLlm: the power cards in the user prompt");
		check(!body(llm, "private static String systemPrompt(").contains("promptBlock"), "AiLlm: no power cards in the system prompt");
		check(body(llm, "private Decision agent(").contains("AiTools.fromPlan("), "AiLlm: the plan entries through AiTools.fromPlan");
		// P4 (review 09.12): lock 1 asks the line too - an order a power relayed opens no powers; the two-argument right stays for the execution.
		// ADR-0038: the line as it was said ({@code said}) - not its Cyrillic reading for the prompt ({@code text} inside agent).
		check(body(llm, "private Decision agent(").contains("AiCompanion.powersFor(bot, speaker, said)"), "AiLlm.agent: the right to powers by the speaker AND the line as said (powersFor(bot, speaker, said))");
		check(count(llm, "AiCompanion\\.powersFor\\(") == 1, "AiLlm: one right to powers, the three-argument one (" + count(llm, "AiCompanion\\.powersFor\\(") + ")");
		check(!"final boolean powers = speakerIsPlayer && AiCompanion.powersFor(bot, speaker);".contains("powersFor(bot, speaker, said)"), "corruption: the old two-argument line is caught");
		translit(src, llm);
		banter(src);
		final String world = Files.readString(src.resolve("AiPowersWorld.java"), StandardCharsets.UTF_8);
		final String order = body(world, "private static AiPowersBody.Result order(");
		check(relayBeforeHeard(order), "AiPowersWorld.order: the code phrases / yes / no refused, then the mark AiCompanion.relay, then heard");
		check(!relayBeforeHeard("AiBotManager.getInstance().heard(owner, ChatType.WHISPER, bot, said);\n\t\tAiCompanion.relay(bot.getName(), said);"), "corruption: heard before the mark is caught");
		check(!relayBeforeHeard("AiCompanion.relay(bot.getName(), said);\n\t\tAiBotManager.getInstance().heard(owner, ChatType.WHISPER, bot, said);"), "corruption: the mark without the refusal of the owner's own words is caught");
		check(count(order, "\\.heard\\(") == 1, "AiPowersWorld.order: one whisper in the owner's name");
		final String manager = Files.readString(src.resolve("AiBotManager.java"), StandardCharsets.UTF_8);
		final String html = body(manager, "public void onHtml(");
		final Matcher first = Pattern.compile("\\bif \\(([^\\r\\n]*)").matcher(html);
		check(first.find() && first.group(1).contains("AiPowersBody.muted(player)"), "AiBotManager.onHtml: the first check mutes the windows of a power");
		final String goals = Files.readString(src.resolve("AiGoals.java"), StandardCharsets.UTF_8);
		check(body(goals, "private void startStep(").contains("AiCompanion.powerStep("), "AiGoals.startStep: POWER through AiCompanion.powerStep");
		check(body(goals, "private boolean stepDone(").contains("case POWER:"), "AiGoals.stepDone: POWER waits for its outcome");
		// Corruption: a fourth direct use would be counted.
		check(count(llm + "\nplayerCall(x);", "\\bplayerCall\\(") == 5, "corruption: one more use is counted");
	}

	// ---------------------------------------------------------------- ADR-0038: the banter of the companions wired (part B)

	/** {@code AiBanter.tick()} inside the try of the 5-second task, right after {@code greetTick()}. */
	static boolean tickWired(String manager)
	{
		final int greet = manager.indexOf("greetTick(); //");
		final int tick = manager.indexOf("AiBanter.tick();", Math.max(greet, 0));
		final int caught = manager.indexOf("catch (Exception e)", Math.max(greet, 0));
		final int every = manager.indexOf("}, 30_000, 5_000);", Math.max(greet, 0));
		return (greet > 0) && (tick > greet) && (caught > tick) && (every > caught) && !manager.substring(greet, tick).contains("}");
	}

	/** In {@code heard}: the owner heard before the puppets' line; the request after the code phrases (puppets, companions), a whisper only to his own companion. */
	static boolean heardWired(String heard)
	{
		final int mark = heard.indexOf("AiBanter.heard(sender.getName());");
		final int puppet = heard.indexOf("AiPuppet.onChat(");
		final int companion = heard.indexOf("AiCompanion.onChat(");
		final int request = heard.indexOf("AiBanter.request(sender, text)");
		final int line = heard.lastIndexOf('\n', Math.max(request, 0));
		return (mark > 0) && (puppet > mark) && (companion > puppet) && (request > companion) && heard.substring(line, request).contains("ChatType.WHISPER") && heard.substring(line, request).contains("AiCompanion.companionsOf(sender.getName())");
	}

	static void banter(Path src) throws Exception
	{
		final String manager = Files.readString(src.resolve("AiBotManager.java"), StandardCharsets.UTF_8);
		check(tickWired(manager), "AiBotManager.init: AiBanter.tick() in the 5-second task, right after greetTick(), inside its try");
		check(!tickWired(manager.replace("AiBanter.tick();", "")), "corruption: no tick in the task is caught");
		final String heard = body(manager, "void heard(Player sender, ChatType type, Player target, String text)");
		check(heardWired(heard), "AiBotManager.heard: AiBanter.heard before AiPuppet.onChat; AiBanter.request after the code phrases (puppets, companions), a whisper only to his own companion");
		check(count(heard, "AiBanter\\.heard\\(") == 1 && count(heard, "AiBanter\\.request\\(") == 1, "AiBotManager.heard: one AiBanter.heard, one AiBanter.request");
		final String swapped = heard.replace("AiBanter.heard(sender.getName());", "").replace("return; // ADR-0037: the line was for a revived NPC", "AiBanter.heard(sender.getName()); return; // ADR-0037: the line was for a revived NPC");
		check(!heardWired(swapped), "corruption: AiBanter.heard after AiPuppet.onChat is caught");
		final int req = heard.indexOf("AiBanter.request(sender, text)");
		final int line = heard.lastIndexOf('\n', Math.max(req, 0));
		final int end = heard.indexOf('\n', Math.max(req, 0));
		final String reqLine = (req > 0) ? heard.substring(line + 1, end) : "";
		final String early = heard.replace(reqLine, "").replace("\t\tif (AiPuppet.onChat(", reqLine + "\n\t\t{\n\t\t\treturn;\n\t\t}\n\t\tif (AiPuppet.onChat(");
		check(!reqLine.isEmpty() && !heardWired(early), "corruption: AiBanter.request before the code phrases is caught");
		final String life = Files.readString(src.resolve("AiLife.java"), StandardCharsets.UTF_8);
		final int swearing = life.indexOf("AiTemper.setSwearing(_swearing);");
		check((swearing > 0) && (life.indexOf("AiBanter.setMinutes(_banterMin, _banterMax);") > swearing) && (count(life, "AiBanter\\.setMinutes\\(") == 1), "AiLife.readConfig: AiBanter.setMinutes(_banterMin, _banterMax) after the swearing, once");
		final String perform = body(Files.readString(src.resolve("AiPuppetChat.java"), StandardCharsets.UTF_8), "static String perform(");
		final int talk = perform.indexOf("case TALK_TO:");
		check((talk > 0) && (perform.indexOf("AiBanter.request(owner.getName(), npc.getName(), name, \"\")", talk) > talk) && (perform.indexOf("AiPuppetTalk.SAY_NO_PARTNER", talk) > talk), "AiPuppetChat.perform: TALK_TO asks AiBanter.request, refused - the puppet's line SAY_NO_PARTNER");
		final List<String> talkOut = new ArrayList<>();
		try (java.util.stream.Stream<Path> all = Files.list(src))
		{
			for (Path f : all.filter(p -> p.toString().endsWith(".java")).toList())
			{
				final String name = f.getFileName().toString();
				if (!name.startsWith("AiBanter") && Files.readString(f, StandardCharsets.UTF_8).contains("AiBanterTalk."))
				{
					talkOut.add(name);
				}
			}
		}
		check(talkOut.isEmpty(), "outside AiBanter*.java no AiBanterTalk. " + talkOut);
	}

	// ---------------------------------------------------------------- ADR-0038: a live player's translit for the model, the checks on the raw line

	/** The line passed to agent: {@code heard} (the prompt's) then {@code text} (as said) - the two parameters, in this order. */
	static boolean agentGetsBoth(String decision)
	{
		return decision.contains("agent(bot, persona, state, speaker, speakerIsPlayer, channel, lines, heard, text, mentioned,");
	}

	/** ADR-0039: the line of the {@code if} right before {@code converse(}: the request words and the power named, the line as said. */
	static boolean converseGate(String decision)
	{
		final int call = decision.indexOf("decision = converse(");
		final int gate = decision.lastIndexOf("if (", Math.max(call, 0));
		if ((call < 0) || (gate < 0))
		{
			return false;
		}
		final String line = decision.substring(gate, decision.indexOf('\n', gate));
		return line.contains("!looksLikeRequest(text) && !looksLikeRequest(heard) && !AiPowersQuick.forAgent(bot, speaker, text)");
	}

	static void translit(Path src, String llm) throws Exception
	{
		final String decision = body(llm, "void requestDecision(AiBot bot,");
		check(!decision.isEmpty(), "AiLlm.requestDecision found");
		check(decision.contains("final String heard = speakerIsPlayer ? forModel(text, isName) : text;"), "requestDecision: a live player's line for the prompt through AiTranslit (forModel)");
		check(decision.contains("final List<String> lines = speakerIsPlayer ? forModel(transcript, isName) : transcript;"), "requestDecision: the transcript for the prompt through AiTranslit too");
		check(decision.contains("names(name, speaker, transcript)"), "requestDecision: the names never translated - the bot, the speaker, the transcript's");
		check(decision.contains("enqueue(name, text)"), "requestDecision: the queue gets the line as said");
		check(decision.contains("cloudAfter(bot, speaker, text, turn, decision)"), "requestDecision: the strong model's offer keeps the line as said");
		check(decision.contains("!looksLikeRequest(text) && !looksLikeRequest(heard)"), "requestDecision: a request by either reading goes to the agent");
		// ADR-0039: the owner names a power (the right of the line as said, inside AiPowersQuick) - the agent, not the talk prompt.
		check(converseGate(decision), "requestDecision: the talk prompt only when no power is named - AiPowersQuick.forAgent(bot, speaker, text) in the same condition");
		check(!converseGate(decision.replace("AiPowersQuick.forAgent(bot, speaker, text)", "AiPowersQuick.forAgent(bot, speaker, heard)")), "corruption: forAgent on the Cyrillic reading is caught");
		check(!converseGate(decision.replace(" && !AiPowersQuick.forAgent(bot, speaker, text)", "")), "corruption: the condition without forAgent is caught");
		check(decision.contains("converse(bot, persona, state, speaker, speakerIsPlayer, channel, lines, heard,"), "requestDecision: the talk prompt gets the Cyrillic line and transcript");
		check(agentGetsBoth(decision), "requestDecision: the agent gets the Cyrillic line for the prompt and the line as said for the checks");
		check(decision.contains("fallback(heard)"), "requestDecision: the canned answer by the Cyrillic reading");
		check(!agentGetsBoth("agent(bot, persona, state, speaker, speakerIsPlayer, channel, lines, text, heard, mentioned,"), "corruption: the two lines swapped are caught");
		final String agent = body(llm, "private Decision agent(");
		check(agent.startsWith("private Decision agent(AiBot bot, String persona, String state, String speaker, boolean speakerIsPlayer, String channel, List<String> transcript, String text, String said,"), "AiLlm.agent: the parameters text (prompt) and said (checks)");
		check(count(agent, "[(,] ?said[),]") == 1, "AiLlm.agent: the line as said is passed once - to powersFor (" + count(agent, "[(,] ?said[),]") + ")");
		check(agent.contains("userPrompt(state, own, transcript, channel, speaker, speakerIsPlayer, text, mentioned, powers)") && agent.contains("othersLines(name, transcript, text)"), "AiLlm.agent: the prompt and the echo check get the Cyrillic line");
		for (String sig : new String[] {"void requestReport(", "boolean requestOpener(AiBot bot, String persona, String state, String other, List<String> transcript, String instruction,"})
		{
			final String b = body(llm, sig);
			check(b.contains("final List<String> lines = forModel(transcript, names(") && !b.contains("for (String line : transcript)") && b.contains("for (String line : lines)"), "AiLlm " + sig + "): the transcript in the prompt through AiTranslit");
		}
		check(body(llm, "static List<String> forModel(List<String> transcript,").contains("AiTranslit.read") || body(llm, "static String forModel(String text,").contains("AiTranslit.read("), "AiLlm.forModel: AiTranslit.read");
		final String persona = body(llm, "static String persona(AiBot bot, String speaker, String context)");
		check(persona.contains("temper = AiCompanion.temper(bot)") && persona.contains("own ? temper + \"\\n\" + base : withTemper(base, temper)"), "AiLlm.persona: the temper block after the persona; Claude's own character before it (ADR-0096)");
		// The pure helpers: the name before the colon kept, the text read; names are never translated.
		final java.util.function.Predicate<String> names = AiLlm.names("Orard", "Vasya", List.of("Petya: hi", "Orard: привет"));
		check(names.test("orard") && names.test("VASYA") && names.test("Petya") && !names.test("privet") && !names.test(null) && !names.test(""), "names: the bot, the speaker, the transcript's names (any case); other words are not names");
		final List<String> read = AiLlm.forModel(List.of("Vasya: privet kak dela", "Orard: привет, Vasya", "no colon here"), names);
		check(read.get(0).startsWith("Vasya: ") && !read.get(0).equals("Vasya: privet kak dela") && read.get(0).matches("(?s)Vasya: .*\\p{IsCyrillic}.*"), "forModel: the transcript line - the name kept, the text in Cyrillic (" + read.get(0) + ")");
		check(read.get(1).equals("Orard: привет, Vasya") && read.get(2).equals("no colon here"), "forModel: Cyrillic and English untouched");
		check(AiLlm.forModel((List<String>) null, names) == null && AiLlm.forModel(List.<String> of(), names).isEmpty() && (AiLlm.forModel((String) null, names) == null), "forModel: null / empty - as given");
		final String said = "Orard, skol'ko adeny tebe nado?";
		final String heard = AiLlm.forModel(said, names);
		check(!heard.equals(said) && heard.startsWith("Orard"), "forModel: the line in Cyrillic, the bot's name kept (" + heard + ")");
		// AiClanTalk: the model reads the Cyrillic, votes / commands / the clan's log - the line as said.
		final String clan = Files.readString(src.resolve("AiClanTalk.java"), StandardCharsets.UTF_8);
		final String chat = body(clan, "static void onPlayerChat(Player sender, String text, boolean ally)");
		check(chat.contains("AiTranslit.read(text, AiLlm.names(sender.getName(), null, null))") && chat.contains("«\" + heard + \"»"), "AiClanTalk.onPlayerChat: the model's instruction gets AiTranslit.read of the line");
		check(chat.contains("s.chat(sender.getName(), text)") && chat.contains("AiClan.liveVote(s, sender, text)") && chat.contains("command(s, clan, sender, text)") && chat.contains("talk(sender.getName(), false, sender.getName(), text)"), "AiClanTalk.onPlayerChat: the log, the votes, the commands and the memory - the line as said");
		check(chat.indexOf("AiTranslit.read(") > chat.indexOf("command(s, clan, sender, text)"), "AiClanTalk.onPlayerChat: translated only after the commands");
	}
}
