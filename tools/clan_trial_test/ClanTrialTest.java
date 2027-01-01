package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Core 10.12 (owner quiz 10.12): harness of AiClanTrial - the player's words, the war-kill count (mutual war mapping, 30, the same
 * victim again), the keys in the clan's free data through AiClan save / load (and an old clans.json without them), the fight trial's
 * state machine on made-up views (the road, 10 minutes of waiting, "Готов?", the arena, the outcomes, the time-outs, the 5 s wait for
 * the death event), the refusal on a siege / raid / festival, two requests to one leader (the atomic claim), and by the text of the
 * sources: the death guard, the chat wiring (the recruiter first in a whisper), the trade distance. Run from an EMPTY
 * folder (writes data\aibots\clans.json). Args: the folder src\aibots.
 */
public class ClanTrialTest
{
	private static int _checks;
	private static int _fails;

	private static void check(boolean ok, String what)
	{
		_checks++;
		if (!ok)
		{
			_fails++;
			System.out.println("FAIL: " + what);
		}
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			final Path src = Path.of(args[0]);
			words();
			kills();
			storage();
			machine();
			busy();
			claims();
			sources(src);
			System.out.println("checks " + _checks + ", failed " + _fails);
			System.out.println(_fails == 0 ? "ALL OK" : "FAILED");
			System.exit(_fails == 0 ? 0 : 1);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.exit(2);
		}
	}

	// ---------------------------------------------------------------- words

	private static void words()
	{
		// Narrow on purpose (reviewer 10.12): the trial needs both roots - a trial and the clan / joining.
		for (String s : new String[]
		{
			"хочу испытание клана",
			"clan trial",
			"испытание на вступление",
			"Хочу пройти испытание клана",
			"ИСПЫТАНИЕ КЛАНА",
			"испытанье в клан хочу",
			"испитание клана",
			"ispytanie klana",
			"trial to join",
			"прими в клан на испытание"
		})
		{
			check(AiClanTrialWords.asksTrial(s), "trial request: " + s);
		}
		for (String s : new String[]
		{
			"испытание",
			"Trial of Scholar как пройти",
			"испытание дуэлью",
			"Хочу пройти испытание",
			"привет",
			"дуэль?",
			"прими в клан",
			"вступлю",
			"вступай в пати",
			""
		})
		{
			check(!AiClanTrialWords.asksTrial(s), "not a trial request: " + s);
		}
		check(!AiClanTrialWords.asksTrial(null) && !AiClanTrialWords.asksJoin(null), "null - nothing");
		for (String s : new String[]
		{
			"прими в клан",
			"Примите меня в клан",
			"возьми меня в клан",
			"хочу вступить в клан",
			"ВСТУПИТЬ в клан можно?",
			"primi v klan",
			"vozmi v klan",
			"can i join your clan?",
			"join your clan",
			"take me into the clan",
			"прими меня в клан, испытание пройдено"
		})
		{
			check(AiClanTrialWords.asksJoin(s), "join request: " + s);
		}
		for (String s : new String[]
		{
			"вступай в пати",
			"join my party",
			"вступлю",
			"согласен, вступлю",
			"возьми меня к себе",
			"привет",
			"примерно так",
			"возьми банку",
			"испытание",
			"клан",
			"joiner"
		})
		{
			check(!AiClanTrialWords.asksJoin(s), "not a join request: " + s);
		}
		for (String s : new String[]
		{
			"да",
			"Да!",
			"дааа",
			"готов",
			"Готова",
			"конечно",
			"всегда готов",
			"го",
			"гоу",
			"давай",
			"ДАВАЙ!!",
			"погнали",
			"ага",
			"ok",
			"da",
			"gotov",
			"yes",
			"ну давай, начнём"
		})
		{
			check(AiClanTrialWords.readyAnswer(s) == 1, "ready yes: " + s);
		}
		for (String s : new String[]
		{
			"нет",
			"не готов",
			"Не готова ещё",
			"подожди",
			"позже",
			"не сейчас",
			"no",
			"net",
			"ne gotov",
			"да нет, не готов"
		})
		{
			check(AiClanTrialWords.readyAnswer(s) == -1, "ready no: " + s);
		}
		for (String s : new String[]
		{
			"что?",
			"а где мы",
			"",
			"   "
		})
		{
			check(AiClanTrialWords.readyAnswer(s) == 0, "ready other: '" + s + "'");
		}
		check(AiClanTrialWords.readyAnswer(null) == 0, "ready null");
	}

	// ---------------------------------------------------------------- war kills

	private static void kills()
	{
		final Set<String> mutual = Set.of("1-10", "2-10", "3-11", "4-1");
		final List<Integer> bots = List.of(1, 2, 3, 4);
		final java.util.function.BiPredicate<Integer, Integer> war = (a, b) -> mutual.contains(a + "-" + b) || mutual.contains(b + "-" + a);
		check(AiClanTrial.credited(10, 0, bots, war).equals(List.of(1, 2)), "a kill in clan 10 counts for 1 and 2: " + AiClanTrial.credited(10, 0, bots, war));
		check(AiClanTrial.credited(10, 2, bots, war).equals(List.of(1)), "the killer's own clan 2 gets nothing: " + AiClanTrial.credited(10, 2, bots, war));
		check(AiClanTrial.credited(11, 0, bots, war).equals(List.of(3)), "a kill in clan 11 counts for 3");
		check(AiClanTrial.credited(12, 0, bots, war).isEmpty(), "a clan without wars - nobody");
		check(AiClanTrial.credited(0, 0, bots, war).isEmpty(), "a clanless victim - nobody");
		check(AiClanTrial.credited(1, 0, bots, war).equals(List.of(4)), "a victim of a bot clan counts for its war enemy 4, never for 1 itself");
		check(AiClanTrial.credited(10, 0, bots, (a, b) -> mutual.contains(a + "-" + b) && !a.equals(2)).equals(List.of(1)), "no mutual war - no count");

		final AiClan.State s = new AiClan.State(1);
		final long now = 1_700_000_000_000L;
		check(AiClanTrial.kills(s, "Hero") == 0, "no data - 0 kills");
		check(!AiClanTrial.passed(s, "Hero"), "no data - not passed");
		check("Trial: 0/30 war kills".equals(AiClanTrial.boardText(s, "Hero", true)), "board 0/30: " + AiClanTrial.boardText(s, "Hero", true));
		boolean early = false;
		for (int i = 0; i < 29; i++)
		{
			early |= AiClanTrial.countKill(s, i % 2 == 0 ? "Hero" : "HERO", now + i); // The same victim again counts; the name in any case.
		}
		check(!early, "29 kills - not passed yet");
		check(AiClanTrial.kills(s, "hero") == 29, "29 kills counted: " + AiClanTrial.kills(s, "hero"));
		check(s.data.containsKey("trialat:hero") && "1700000000000".equals(s.data.get("trialat:hero")), "trialat - the first kill: " + s.data.get("trialat:hero"));
		check("Trial: 29/30 war kills".equals(AiClanTrial.boardText(s, "Hero", true)), "board 29/30");
		check(AiClanTrial.countKill(s, "Hero", now + 100), "the 30th kill passes");
		check(AiClanTrial.passed(s, "hero") && (AiClanTrial.how(s, "hero") == AiClanTrial.HOW_KILLS), "passed by war kills (how 1)");
		check(s.data.containsKey("trialok:hero"), "trialok key");
		check(!AiClanTrial.countKill(s, "Hero", now + 200) && (AiClanTrial.kills(s, "Hero") == 30), "after the pass - no more counting");
		check("Trial passed - ask the leader or an officer to join".equals(AiClanTrial.boardText(s, "Hero", true)), "board passed");
		check("Trial: beat the clan leader in an arena fight (no clan wars)".equals(AiClanTrial.boardText(s, "Other", false)), "board no wars");
		AiClanTrial.pass(s, "Duelist", AiClanTrial.HOW_FIGHT, now);
		check(AiClanTrial.passed(s, "duelist") && (AiClanTrial.how(s, "Duelist") == AiClanTrial.HOW_FIGHT), "passed by the fight (how 2)");
		s.data.put("trial:zero", "0");
		check((AiClanTrial.kills(s, "zero") == 0) && !AiClanTrial.passed(s, "zero"), "0 kills stored is 0, not a default");
		for (String t : new String[]
		{
			AiClanTrial.boardText(s, "Hero", true),
			AiClanTrial.boardText(s, "Other", true),
			AiClanTrial.boardText(s, "Other", false)
		})
		{
			check(t.chars().allMatch(c -> (c >= 32) && (c < 127)), "board text is ASCII (NA client): " + t);
		}
	}

	// ---------------------------------------------------------------- clans.json round trip

	@SuppressWarnings("unchecked")
	private static void storage() throws Exception
	{
		final Field statesField = AiClan.class.getDeclaredField("STATES");
		statesField.setAccessible(true);
		final Map<Integer, AiClan.State> states = (Map<Integer, AiClan.State>) statesField.get(null);
		final Method load = AiClan.class.getDeclaredMethod("load");
		load.setAccessible(true);
		final Path file = Path.of("data", "aibots", "clans.json");

		states.clear();
		final AiClan.State s = new AiClan.State(5);
		s.name = "Wolves";
		s.data.put("war:9", "3");
		for (int i = 0; i < 12; i++)
		{
			AiClanTrial.countKill(s, "Hero", 1_000 + i);
		}
		AiClanTrial.pass(s, "Duelist", AiClanTrial.HOW_FIGHT, 2_000);
		states.put(5, s);
		AiClan.save();
		check(Files.exists(file), "clans.json written");
		final String text = Files.readString(file, StandardCharsets.UTF_8);
		check(text.contains("\"trial:hero\":\"12\"") && text.contains("\"trialok:duelist\":\"2000\"") && text.contains("\"trialhow:duelist\":\"2\""), "the keys are in the data of the clan");
		check(!text.contains("\"trial\":") && text.contains("\"data\":{"), "no new top-level field - the format is the same");
		states.clear();
		load.invoke(null);
		final AiClan.State back = states.get(5);
		check(back != null, "the clan read back");
		if (back != null)
		{
			check(AiClanTrial.kills(back, "Hero") == 12, "kills read back: " + AiClanTrial.kills(back, "Hero"));
			check(!AiClanTrial.passed(back, "Hero"), "not passed read back");
			check(AiClanTrial.passed(back, "Duelist") && (AiClanTrial.how(back, "Duelist") == 2), "passed by the fight read back");
			check("1000".equals(back.data.get("trialat:hero")) && "3".equals(back.data.get("war:9")), "trialat and other data read back");
		}

		// An old clans.json (before 10.12): no trial keys; one clan without the "data" block at all.
		states.clear();
		Files.writeString(file, "{\"clans\":[\n{\"id\":7,\"name\":\"Old\",\"motto\":\"\",\"style\":\"HONOR\",\"founder\":\"X\",\"founded\":1,\"officers\":[],\"merit\":{},\"discontent\":{},\"given\":{},\"joined\":{},\"loans\":{},\"lent\":{},\"goal\":\"\",\"goalCost\":0,\"goalSince\":0,\"goalWhy\":\"\",\"log\":[],\"data\":{\"war:3\":\"5\"}},\n{\"id\":8,\"name\":\"Older\",\"motto\":\"\",\"style\":\"KIND\",\"founder\":\"Y\",\"founded\":2,\"officers\":[],\"merit\":{},\"discontent\":{},\"given\":{},\"joined\":{},\"loans\":{},\"lent\":{},\"goal\":\"\",\"goalCost\":0,\"goalSince\":0,\"goalWhy\":\"\",\"log\":[]}\n]}", StandardCharsets.UTF_8);
		load.invoke(null);
		final AiClan.State old = states.get(7);
		final AiClan.State older = states.get(8);
		check((old != null) && (older != null), "an old clans.json is read");
		if ((old != null) && (older != null))
		{
			check((AiClanTrial.kills(old, "Hero") == 0) && !AiClanTrial.passed(old, "Hero") && "5".equals(old.data.get("war:3")), "old file: no trial, its data kept");
			check(older.data.isEmpty() && "Trial: 0/30 war kills".equals(AiClanTrial.boardText(older, "Hero", true)), "old file without data: 0/30");
		}
		states.clear();
	}

	// ---------------------------------------------------------------- the fight trial

	private static AiClanTrial.View view(double toPoint, double toLeader, double toArena, boolean step, boolean fighting)
	{
		return new AiClanTrial.View(true, false, true, false, false, toPoint, toLeader, toArena, step, fighting);
	}

	private static void machine()
	{
		final long t0 = 5_000_000L;
		final long min = 60_000L;
		final AiClanTrial.View far = view(9000, 9000, 90000, true, false);

		// A: the road, the waiting, "Готов?", yes, the arena, the leader falls - passed.
		AiClanTrial.Run r = new AiClanTrial.Run("Kael", "Hero", 1, AiClanTrial.Phase.TRAVEL, t0);
		check(AiClanTrial.decide(r, far, t0 + 1000) == AiClanTrial.Act.NONE, "on the road - nothing");
		check(AiClanTrial.decide(r, view(120, 9000, 90000, true, false), t0 + (3 * min)) == AiClanTrial.Act.ARRIVED && (r.phase == AiClanTrial.Phase.WAIT), "arrived within 400 - waits");
		check(AiClanTrial.decide(r, view(120, 500, 90000, false, false), t0 + (4 * min)) == AiClanTrial.Act.NONE, "the player at 500 - not yet");
		check(AiClanTrial.decide(r, view(120, 290, 90000, false, false), t0 + (5 * min)) == AiClanTrial.Act.ASK_READY && (r.phase == AiClanTrial.Phase.ASKED), "the player within 300 - Готов?");
		check(AiClanTrial.answer(r, "давай!", t0 + (5 * min) + 5000) == AiClanTrial.Act.TELEPORT && (r.phase == AiClanTrial.Phase.ARENA), "yes - to the arena");
		final long arena = t0 + (5 * min) + 5000;
		check(AiClanTrial.decide(r, view(90000, 80, 40, false, false), arena + (5 * min)) == AiClanTrial.Act.NONE, "on the arena, 5 min without a strike - waits");
		check(AiClanTrial.decide(r, view(90000, 80, 40, false, true), arena + (6 * min)) == AiClanTrial.Act.NONE && r.struck, "the player struck - the fight");
		check(AiClanTrial.decide(r, view(90000, 80, 40, false, false), arena + (11 * min)) == AiClanTrial.Act.NONE, "a fight on - no 10 min time-out");
		check(AiClanTrial.death(r, true, arena + (12 * min)) == AiClanTrial.Act.NONE && (r.phase == AiClanTrial.Phase.PASSED), "the leader killed by the player - passed");
		check(AiClanTrial.decide(r, new AiClanTrial.View(true, true, true, false, false, 90000, 80, 40, false, false), arena + (12 * min) + 2000) == AiClanTrial.Act.NONE, "the leader still dead - waits to rise");
		check(AiClanTrial.decide(r, view(5000, 9000, 9000, false, false), arena + (13 * min)) == AiClanTrial.Act.CONGRATULATE && (r.phase == AiClanTrial.Phase.DONE), "the leader up - congratulations and the invitation");
		check(AiClanTrial.decide(r, far, arena + (14 * min)) == AiClanTrial.Act.NONE, "a finished run does nothing");

		// B: no road - two new plans, then the honest failure; the 15 min of the road.
		r = new AiClanTrial.Run("Kael", "Hero", 1, AiClanTrial.Phase.TRAVEL, t0);
		final AiClanTrial.View stuck = view(9000, 9000, 90000, false, false);
		check(AiClanTrial.decide(r, stuck, t0 + 1000) == AiClanTrial.Act.REPLAN, "the plan ended away - a new plan (1)");
		check(AiClanTrial.decide(r, stuck, t0 + 2000) == AiClanTrial.Act.REPLAN, "a new plan (2)");
		check(AiClanTrial.decide(r, stuck, t0 + 3000) == AiClanTrial.Act.TRAVEL_FAILED && (r.phase == AiClanTrial.Phase.DONE), "the third time - could not get there");
		r = new AiClanTrial.Run("Kael", "Hero", 1, AiClanTrial.Phase.TRAVEL, t0);
		check(AiClanTrial.decide(r, far, t0 + (15 * min) + 1) == AiClanTrial.Act.TRAVEL_FAILED, "15 min on the road - gives up");
		r = new AiClanTrial.Run("Kael", "Hero", 1, AiClanTrial.Phase.TRAVEL, t0);
		check(AiClanTrial.decide(r, new AiClanTrial.View(true, true, true, false, false, 9000, 9000, 90000, false, false), t0 + 1000) == AiClanTrial.Act.NONE && (r.replans == 0), "the leader dead on the road - waits, no new plan");
		check(AiClanTrial.decide(r, new AiClanTrial.View(true, false, false, false, false, 9000, 9000, 90000, true, false), t0 + 2000) == AiClanTrial.Act.LOST, "the player left the game on the road - over");
		r = new AiClanTrial.Run("Kael", "Hero", 1, AiClanTrial.Phase.TRAVEL, t0);
		check(AiClanTrial.decide(r, new AiClanTrial.View(false, false, true, false, false, 9000, 9000, 90000, true, false), t0 + 1000) == AiClanTrial.Act.LOST && (r.phase == AiClanTrial.Phase.DONE), "the leader gone - over");
		r = new AiClanTrial.Run("Kael", "Hero", 1, AiClanTrial.Phase.TRAVEL, t0);
		check(AiClanTrial.decide(r, new AiClanTrial.View(true, false, true, false, true, 100, 9000, 90000, true, false), t0 + 1000) == AiClanTrial.Act.NONE && (r.phase == AiClanTrial.Phase.TRAVEL), "teleporting - nothing decided");

		// C: the waiting - 10 minutes.
		r = new AiClanTrial.Run("Kael", "Hero", 1, AiClanTrial.Phase.WAIT, t0);
		check(AiClanTrial.decide(r, view(100, 9000, 90000, false, false), t0 + (9 * min)) == AiClanTrial.Act.NONE, "9 min - still waits");
		check(AiClanTrial.decide(r, view(100, 9000, 90000, false, false), t0 + (10 * min) + 1) == AiClanTrial.Act.WAIT_OVER && (r.phase == AiClanTrial.Phase.DONE), "10 min - back to business");
		r = new AiClanTrial.Run("Kael", "Hero", 1, AiClanTrial.Phase.WAIT, t0);
		check(AiClanTrial.decide(r, new AiClanTrial.View(true, false, true, true, false, 100, 50, 90000, false, false), t0 + min) == AiClanTrial.Act.NONE, "a dead player near - no Готов?");

		// D: the answers to "Готов?".
		r = asked(t0);
		check(AiClanTrial.answer(r, "не готов", t0 + 1000) == AiClanTrial.Act.NOT_READY && (r.phase == AiClanTrial.Phase.DONE), "no - not ready, the leader goes");
		r = asked(t0);
		check(AiClanTrial.answer(r, "а где мы?", t0 + 1000) == AiClanTrial.Act.NOT_READY, "something else - not ready");
		r = asked(t0);
		check(AiClanTrial.decide(r, view(100, 100, 90000, false, false), t0 + (2 * min) + 1) == AiClanTrial.Act.NOT_READY, "no answer in 2 min - not ready");
		r = asked(t0);
		check(AiClanTrial.decide(r, new AiClanTrial.View(true, false, false, false, false, 100, 100, 90000, false, false), t0 + 1000) == AiClanTrial.Act.NOT_READY, "the player left the game - over");
		r = new AiClanTrial.Run("Kael", "Hero", 1, AiClanTrial.Phase.WAIT, t0);
		check(AiClanTrial.answer(r, "да", t0) == AiClanTrial.Act.NONE && (r.phase == AiClanTrial.Phase.WAIT), "an answer before Готов? - nothing");

		// E: the arena without the outcome.
		r = arena(t0);
		check(AiClanTrial.decide(r, view(90000, 80, 40, false, false), t0 + (10 * min) + 1) == AiClanTrial.Act.NO_STRIKE && (r.phase == AiClanTrial.Phase.DONE), "no strike in 10 min - the leader goes, not counted");
		r = arena(t0);
		check(AiClanTrial.decide(r, view(90000, 80, 2500, false, false), t0 + min) == AiClanTrial.Act.ARENA_GONE, "the player left the arena (2000+) - over");
		r = arena(t0);
		check(AiClanTrial.decide(r, view(90000, 80, 1900, false, false), t0 + min) == AiClanTrial.Act.NONE, "1900 from the middle - still on the arena");
		r = arena(t0);
		check(AiClanTrial.decide(r, new AiClanTrial.View(true, false, false, false, false, 90000, 80, 40, false, false), t0 + min) == AiClanTrial.Act.ARENA_GONE, "the player logged out - over");
		r = arena(t0);
		final AiClanTrial.View playerDown = new AiClanTrial.View(true, false, true, true, false, 90000, 80, 40, false, false);
		check(AiClanTrial.decide(r, playerDown, t0 + min) == AiClanTrial.Act.NONE && (r.phase == AiClanTrial.Phase.ARENA), "the player dead, no death event yet - waits for it");
		check(AiClanTrial.decide(r, playerDown, t0 + min + AiClanTrial.DEATH_GRACE_MS + 1) == AiClanTrial.Act.ARENA_GONE && (r.phase == AiClanTrial.Phase.DONE), "no death event in 5 s - the player killed by somebody else, not counted");
		r = arena(t0);
		AiClanTrial.decide(r, view(90000, 80, 40, false, true), t0 + min);
		check(AiClanTrial.decide(r, view(90000, 80, 40, false, false), t0 + (25 * min) + 1) == AiClanTrial.Act.NO_STRIKE, "a fight too long (25 min) - over");

		// F: the player falls - failed; a death out of the arena phase is not the trial's.
		r = arena(t0);
		check(AiClanTrial.death(r, false, t0 + min) == AiClanTrial.Act.FAILED && (r.phase == AiClanTrial.Phase.DONE), "the player killed by the leader - failed");
		r = asked(t0);
		check(AiClanTrial.death(r, true, t0 + min) == AiClanTrial.Act.NONE && (r.phase == AiClanTrial.Phase.ASKED), "a death before the arena - not the trial's");
		r = arena(t0);
		AiClanTrial.death(r, true, t0 + min);
		check(AiClanTrial.decide(r, new AiClanTrial.View(true, true, true, false, false, 9000, 9000, 9000, false, false), t0 + min + (5 * min) + 1) == AiClanTrial.Act.CONGRATULATE, "passed, the leader not up in 5 min - the invitation anyway");
		check(AiClanTrial.death(r, false, t0 + (7 * min)) == AiClanTrial.Act.NONE, "after the outcome another death changes nothing");

		// G: the tick sees a dead side before the death event (the core marks the death first) - it waits up to 5 s for arenaDeath.
		final AiClanTrial.View leaderDown = new AiClanTrial.View(true, true, true, false, false, 90000, 80, 40, false, true);
		r = arena(t0);
		check(AiClanTrial.decide(r, leaderDown, t0 + min) == AiClanTrial.Act.NONE && (r.phase == AiClanTrial.Phase.ARENA), "the leader dead, no death event yet - the fight is not closed");
		check(AiClanTrial.decide(r, leaderDown, t0 + min + 4000) == AiClanTrial.Act.NONE && (r.phase == AiClanTrial.Phase.ARENA), "4 s later - still waits");
		check(AiClanTrial.decide(r, leaderDown, t0 + min + AiClanTrial.DEATH_GRACE_MS) == AiClanTrial.Act.NONE && (r.phase == AiClanTrial.Phase.ARENA), "5 s - still waits");
		check(AiClanTrial.death(r, true, t0 + min + 4500) == AiClanTrial.Act.NONE && (r.phase == AiClanTrial.Phase.PASSED), "the death event within the grace - passed");
		r = arena(t0);
		AiClanTrial.decide(r, leaderDown, t0 + min);
		check(AiClanTrial.decide(r, leaderDown, t0 + min + AiClanTrial.DEATH_GRACE_MS + 1) == AiClanTrial.Act.ARENA_GONE && (r.phase == AiClanTrial.Phase.DONE), "no death event in 5 s - somebody else's kill, not counted");
		check(AiClanTrial.death(r, true, t0 + min + 6000) == AiClanTrial.Act.NONE && (r.phase == AiClanTrial.Phase.DONE), "a late death event after the grace - not the trial's");
		r = arena(t0);
		check(AiClanTrial.decide(r, playerDown, t0 + min) == AiClanTrial.Act.NONE, "the player dead first - waits");
		check(AiClanTrial.death(r, false, t0 + min + 2000) == AiClanTrial.Act.FAILED && (r.phase == AiClanTrial.Phase.DONE), "the defeat comes through the death event - failed");
		r = arena(t0);
		AiClanTrial.decide(r, playerDown, t0 + min);
		check(AiClanTrial.decide(r, view(90000, 80, 40, false, true), t0 + min + 1000) == AiClanTrial.Act.NONE && (r.downSince == 0), "both alive again - the grace is reset");
		check(AiClanTrial.decide(r, playerDown, t0 + min + 7000) == AiClanTrial.Act.NONE && (r.phase == AiClanTrial.Phase.ARENA), "a new death - a new grace");
		check(AiClanTrial.DEATH_GRACE_MS == 5000L, "the grace is 5 s");

		// The places: the arena points in giran_pvp_battle, 60-100 apart; the Aden point of kb\travel.json.
		final int px = AiClanTrial.ARENA_X - AiClanTrial.ARENA_SIDE;
		final int lx = AiClanTrial.ARENA_X + AiClanTrial.ARENA_SIDE;
		check((px > 72493) && (lx < 73493) && (AiClanTrial.ARENA_Y > 142263) && (AiClanTrial.ARENA_Y < 143261), "both arena points inside giran_pvp_battle");
		check(((lx - px) >= 60) && ((lx - px) <= 100), "the two arena points 60-100 apart: " + (lx - px));
		check((AiClanTrial.ADEN_X == 146705) && (AiClanTrial.ADEN_Y == 25840) && (AiClanTrial.ADEN_Z == -2000), "the Aden teleport point");
		check((AiClanTrial.WAIT_MS == 600_000L) && (AiClanTrial.STRIKE_MS == 600_000L) && (AiClanTrial.READY_RANGE == 300) && (AiClanTrial.ARENA_LEAVE == 2000) && (AiClanTrial.KILLS == 30), "the numbers of the quiz");
	}

	private static AiClanTrial.Run asked(long t0)
	{
		final AiClanTrial.Run r = new AiClanTrial.Run("Kael", "Hero", 1, AiClanTrial.Phase.WAIT, t0);
		AiClanTrial.decide(r, view(100, 100, 90000, false, false), t0);
		return r;
	}

	private static AiClanTrial.Run arena(long t0)
	{
		final AiClanTrial.Run r = asked(t0);
		AiClanTrial.answer(r, "го", t0);
		return r;
	}

	// ---------------------------------------------------------------- busy

	private static void busy()
	{
		for (int i = 0; i < 6; i++)
		{
			final String siege = AiClanTrialWords.busyRefusal(true, true, true);
			final String raid = AiClanTrialWords.busyRefusal(false, true, false);
			final String fest = AiClanTrialWords.busyRefusal(false, false, true);
			check((siege != null) && siege.contains("осад") && siege.contains("апиши"), "siege - write after: " + siege);
			check((raid != null) && raid.contains("рейд") && raid.contains("апиши"), "raid - write after: " + raid);
			check((fest != null) && fest.contains("фестивал") && fest.contains("апиши"), "festival - write after: " + fest);
		}
		check(AiClanTrialWords.busyRefusal(false, false, false) == null, "free - no refusal");
	}

	// ---------------------------------------------------------------- two requests to one leader

	private static void claims() throws Exception
	{
		final long t0 = 9_000_000L;
		final AiClanTrial.Run first = new AiClanTrial.Run("Claimer", "Hero", 1, AiClanTrial.Phase.TRAVEL, t0);
		final AiClanTrial.Run second = new AiClanTrial.Run("CLAIMER", "Other", 1, AiClanTrial.Phase.TRAVEL, t0 + 10);
		check(AiClanTrial.claim(first) == first, "the first request takes the leader");
		check(AiClanTrial.claim(second) == first, "the second request (another player, the leader's name in another case) gets the holder - refused");
		check((AiClanTrial.runOfPlayer("hero") == first) && (AiClanTrial.runOfPlayer("Other") == null), "only the first player has a run");
		final String taken = AiClanTrialWords.otherTaken(first.player);
		check(taken.contains("Hero") && taken.toLowerCase().contains("подожди"), "the honest refusal names who has the trial: " + taken);
		check(AiClanTrialWords.agreedAlready().contains("Аден"), "the same player again - already agreed");
		first.phase = AiClanTrial.Phase.DONE;
		check(AiClanTrial.claim(second) == second, "a finished run frees the leader");
		AiClanTrial.forget(second);
		check(AiClanTrial.runOfPlayer("Other") == null, "forget lets the leader go");

		// The race: two threads ask one leader at the same moment - exactly one gets him, every time.
		int bad = 0;
		for (int i = 0; i < 300; i++)
		{
			final AiClanTrial.Run a = new AiClanTrial.Run("Race" + i, "A" + i, 1, AiClanTrial.Phase.TRAVEL, t0);
			final AiClanTrial.Run b = new AiClanTrial.Run("race" + i, "B" + i, 1, AiClanTrial.Phase.TRAVEL, t0);
			final java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
			final AiClanTrial.Run[] got = new AiClanTrial.Run[2];
			final Thread ta = new Thread(() ->
			{
				await(go);
				got[0] = AiClanTrial.claim(a);
			});
			final Thread tb = new Thread(() ->
			{
				await(go);
				got[1] = AiClanTrial.claim(b);
			});
			ta.start();
			tb.start();
			go.countDown();
			ta.join();
			tb.join();
			if ((got[0] != got[1]) || ((got[0] != a) && (got[0] != b)))
			{
				bad++;
			}
			AiClanTrial.forget(a);
			AiClanTrial.forget(b);
		}
		check(bad == 0, "300 races: one leader, one holder, the other refused (bad " + bad + ")");
	}

	private static void await(java.util.concurrent.CountDownLatch latch)
	{
		try
		{
			latch.await();
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
		}
	}

	// ---------------------------------------------------------------- the sources

	private static int count(String text, String what)
	{
		int n = 0;
		for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + 1))
		{
			n++;
		}
		return n;
	}

	private static void sources(Path src) throws Exception
	{
		final String trial = Files.readString(src.resolve("AiClanTrial.java"), StandardCharsets.UTF_8);
		final int req = trial.indexOf("private static String request(");
		check((req > 0) && (trial.indexOf("busyRefusal(", req) > 0) && (trial.indexOf("busyRefusal(", req) < trial.indexOf("new Run(", req)), "request: the siege / raid / festival refusal before the run starts");
		final int claim = trial.indexOf("claim(run)", req);
		check((claim > trial.indexOf("new Run(", req)) && (claim < trial.indexOf("started(s, ", req)) && (claim < trial.indexOf("AiClanDuty.end(", req)), "request: the leader is claimed before anything starts");
		check(trial.contains("otherTaken(holder.player)") && trial.contains("RUNS.compute("), "request: the claim is atomic, the second gets the honest refusal");
		final String words = Files.readString(src.resolve("AiClanTrialWords.java"), StandardCharsets.UTF_8);
		check(!words.contains("import org.l2jmobius"), "AiClanTrialWords imports nothing of the core");
		check(!trial.contains("Pattern.compile") && !trial.contains("pick("), "AiClanTrial keeps no words of its own (all in AiClanTrialWords)");
		for (String core : new String[]
		{
			".teleToLocation(",
			"getRequest()",
			"DuelManager",
			"sendPacket(",
			"ClanTable"
		})
		{
			check(!trial.contains(core), "AiClanTrial (logic) does not call the core: " + core);
			check(!words.contains(core), "AiClanTrialWords does not call the core: " + core);
		}
		for (String name : new String[]
		{
			"AiClanTrial.java",
			"AiClanTrialWords.java"
		})
		{
			final long lines = Files.readAllLines(src.resolve(name), StandardCharsets.UTF_8).size();
			check(lines < 800, name + " under 800 lines: " + lines);
		}

		final String man = Files.readString(src.resolve("AiBotManager.java"), StandardCharsets.UTF_8);
		check(count(man, "AiClanTrial.arenaDeath(") == 1, "one death guard");
		check(count(man, "AiClanTrial.onKill(") == 1, "one kill count");
		final int guard = man.indexOf("!AiClanTrial.arenaDeath(killer, victim)");
		final int lineStart = man.lastIndexOf('\n', guard);
		check((guard > 0) && man.substring(lineStart, guard).contains("!victim.isInDuel() && !victim.isOnEvent()"), "the guard sits with the duel / event exceptions");
		final int kill = man.indexOf("AiClanTrial.onKill(killer, victim)");
		check(kill > guard, "the kill count is inside the guarded block");
		for (String call : new String[]
		{
			"AiFeud.onBotKilled(",
			".getCombat().onKilledByPlayer(killer)",
			"AiClanRecruit.onMemberKilled(",
			"AiConflict.onKilled(",
			"AiClanWar.onWarKill(killer, victim)",
			".getCombat().onKilledPlayer(victim)",
			"AiClanRecruit.onKill("
		})
		{
			final int at = man.indexOf(call);
			check((at > guard) && (at < kill), "a consequence of a death by a player is behind the guard: " + call);
		}
		final int whisper = man.indexOf("AiClanTrial.onWord(");
		final int recruit = man.indexOf("AiClanRecruit.onWord(_bots.get("); // ADR-0055: was onWhisper - the word to any bot of the offering clan.
		check((recruit > 0) && (whisper > recruit), "whisper: the recruiter's \"вступлю\" / \"согласен\" first, the trial words after it");
		check((whisper > 0) && (whisper < man.indexOf("AiRaid.onWhisper(")) && (count(man, "AiClanTrial.onWord(") == 1), "whisper: the trial words once, before the raid call and the model");
		final int near = man.indexOf("AiClanTrial.onNear(sender, text, named)");
		check((near > man.indexOf("case GENERAL:")) && (near < man.indexOf("ask(bot, sender.getName(), true, ChatType.WHISPER, \"личка\", pm, text, true, 0, sender)")), "general chat: the trial words before the model");
		check(man.contains("plugTradeRange(); //") && man.contains("getField(\"AIBOTS_TRADE_RANGE\")"), "the H19 socket is plugged at start");
		check(man.contains("AiClanTrial.init();"), "the trial tick starts");

		final String pvp = Files.readString(src.resolve("AiPvp.java"), StandardCharsets.UTF_8);
		check(!pvp.contains("AiClanTrial"), "AiPvp is not touched (no duel in the trial)");

		final String social = Files.readString(src.resolve("AiSocial.java"), StandardCharsets.UTF_8);
		check(social.contains("public static final int TRADE_RANGE = 300;"), "TRADE_RANGE = 300");
		check(!java.util.regex.Pattern.compile("calculateDistance3D\\([a-z]+\\) > 150").matcher(social).find(), "no trade distance 150 left in AiSocial");
		check(count(social, "> TRADE_RANGE)") == 9, "nine trade / hand-over checks use TRADE_RANGE (29.12: five of 10.12 and the three of the trades by stacks, ADR-0101; 31.12: swapGoods, ADR-1010): " + count(social, "> TRADE_RANGE)"));
		final String buffs = Files.readString(src.resolve("AiBuffs.java"), StandardCharsets.UTF_8);
		check(buffs.contains("b.calculateDistance3D(s) <= AiSocial.TRADE_RANGE") && !buffs.contains("b.calculateDistance3D(s) <= 150"), "the refund hand-over in AiBuffs uses TRADE_RANGE");

		final String board = Files.readString(src.resolve("AiClanBoard.java"), StandardCharsets.UTF_8);
		check(board.contains("AiClanTrial.boardLine(viewer, c)") && board.contains("clans(sb, w, p)"), "the board line for the viewing player");
		final int line = board.indexOf("AiClanTrial.boardLine(viewer, c)");
		final String block = board.substring(line, board.indexOf("}", board.indexOf("sb.append", line)));
		check(block.contains("<td width=20>&nbsp;</td>") && !block.contains("bgcolor") && !block.contains("<table width=\").append(w).append(\"><tr><td><table"), "the board line: no empty cell, no bgcolor, one table level");
	}
}
