package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * ADR-0059 (plan 12.12e, iteration 2): the quest journal of the live bots (AiQuestLog) - counters and the last failure by the events,
 * the ring of the last events, the file read back as after a restart, the write once a minute from the noting thread, a newer format
 * (the file untouched), a broken file (moved aside), the quest lab's sink (its bots never reach the journal), the filters of the editor
 * page, the GM's lines; the races of AiQuestPlan on the real kb\quest_plan.json; the wiring of AiQuest / AiGoals by the text of src\aibots.
 * Arguments: the work folder (temp files of the harness) and the project root. No game, no database. The last line:
 * "QUEST LOG TEST ALL OK (N)" or "QUEST LOG TEST FAILED (...)".
 */
public final class QuestLogTest
{
	private static int _ok;
	private static int _bad;
	private static Path _work;
	private static Path _root;

	private static void check(boolean cond, String what)
	{
		if (cond)
		{
			_ok++;
		}
		else
		{
			_bad++;
			System.out.println("FAILED: " + what);
		}
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			_work = Paths.get(args[0]).toAbsolutePath();
			_root = Paths.get(args[1]).toAbsolutePath();
			Files.createDirectories(_work);
			counters();
			ring();
			fileBack();
			throttle();
			newerFormat();
			brokenFile();
			sink();
			races();
			wiring();
			AiQuestLog.labSink(null);
			AiQuestLog.dir = _work.resolve("exit"); // The shutdown hook writes nothing outside the work folder.
			System.out.println(_bad == 0 ? "QUEST LOG TEST ALL OK (" + _ok + ")" : "QUEST LOG TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("QUEST LOG TEST FAILED: " + e);
		}
		System.out.flush();
		System.exit(code);
	}

	/** A fresh journal in its own folder of the work folder (as a server with no file yet). */
	private static Path fresh(String name) throws IOException
	{
		final Path dir = _work.resolve(name);
		Files.createDirectories(dir);
		try (Stream<Path> files = Files.list(dir))
		{
			for (Path p : files.toList())
			{
				Files.delete(p);
			}
		}
		AiQuestLog.labSink(null);
		AiQuestLog.dir = dir;
		AiQuestLog.forgetLoaded();
		return dir;
	}

	private static AiQuestLog.Event ev(long t, String bot, int quest, String name, AiQuestLog.Ev kind, int cond, String code, String why, int x)
	{
		return new AiQuestLog.Event(t, bot, quest, name, kind, cond, code, why, x, x + 1, x + 2);
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> json(Map<String, String> q)
	{
		return (Map<String, Object>) AiData.parseJson(AiQuestLog.json(q));
	}

	private static Map<String, Object> quest(Map<String, Object> root, int id)
	{
		for (Object o : AiData.getList(root, "quests"))
		{
			if (AiData.getInt(o, "id") == id)
			{
				@SuppressWarnings("unchecked")
				final Map<String, Object> m = (Map<String, Object>) o;
				return m;
			}
		}
		return null;
	}

	private static void counters() throws IOException
	{
		fresh("counters");
		final long t = System.currentTimeMillis();
		AiQuestLog.note(ev(t + 1, "Ann", 2, "What Women Want", AiQuestLog.Ev.TAKEN, 1, "", "taken", 100));
		AiQuestLog.note(ev(t + 2, "Bob", 2, "What Women Want", AiQuestLog.Ev.TAKEN, 1, "", "taken", 200));
		AiQuestLog.note(ev(t + 3, "Ann", 2, "What Women Want", AiQuestLog.Ev.COND, 2, "", "cond 1 -> 2", 110));
		AiQuestLog.note(ev(t + 4, "Ann", 2, "What Women Want", AiQuestLog.Ev.TIMEOUT, 2, AiQuestLog.CODE_TIMEOUT, "step 25 min", 120));
		AiQuestLog.note(ev(t + 5, "Ann", 2, "What Women Want", AiQuestLog.Ev.PROBLEM, 2, AiQuestLog.CODE_TIMEOUT, "CONFUSED: timeout at cond 2", 120));
		AiQuestLog.note(ev(t + 6, "Ann", 2, "What Women Want", AiQuestLog.Ev.DROPPED, 2, AiQuestLog.CODE_NO_PATH, "NPC unreachable", 130));
		AiQuestLog.note(ev(t + 7, "Bob", 2, "What Women Want", AiQuestLog.Ev.REFUSED, 0, AiQuestLog.CODE_PREREQ, "start refused", 210));
		AiQuestLog.note(ev(t + 8, "Cid", 2, "What Women Want", AiQuestLog.Ev.DONE, 3, "", "done in 30 min", 300));
		AiQuestLog.note(ev(t + 9, "Ann", 3, "Will the Seal be Broken?", AiQuestLog.Ev.DROPPED, 1, AiQuestLog.CODE_DIED, "quest monsters too strong", 140));
		final Map<String, Object> all = json(Map.of());
		final Map<String, Object> q2 = quest(all, 2);
		check(q2 != null, "quest 2 is in the summary");
		if (q2 != null)
		{
			check(AiData.getInt(q2, "taken") == 2, "two TAKEN - taken 2: " + q2.get("taken"));
			check(AiData.getInt(q2, "done") == 1, "one DONE - done 1");
			check(AiData.getInt(q2, "dropped") == 1, "one DROPPED - dropped 1 (TIMEOUT and PROBLEM count nothing)");
			check(AiData.getInt(q2, "refused") == 1, "one REFUSED - refused 1 (not a drop as well)");
			check("What Women Want".equals(AiData.getString(q2, "name", "")), "the quest's name in the summary");
			final Object fail = AiData.get(q2, "lastFail");
			check("Bob".equals(AiData.getString(fail, "bot", "")) && AiQuestLog.CODE_PREREQ.equals(AiData.getString(fail, "code", "")), "lastFail - the newest failure (Bob's refusal, PREREQ): " + fail);
			check((AiData.getInt(fail, "x") == 210) && (AiData.getInt(fail, "y") == 211) && (AiData.getInt(fail, "z") == 212) && ((long) AiData.getDouble(fail, "t") == (t + 7)), "lastFail keeps the place and the time of the failure");
		}
		final Map<String, Object> q3 = quest(all, 3);
		check((q3 != null) && AiQuestLog.CODE_DIED.equals(AiData.getString(AiData.get(q3, "lastFail"), "code", "")) && (AiData.getInt(AiData.get(q3, "lastFail"), "cond") == 1), "quest 3: a drop is its lastFail, with the cond and the code");
		final Map<String, Object> only2 = json(Map.of("quest", "2"));
		check(AiData.getList(only2, "quests").size() == 1, "the filter quest=2: one quest in the summary");
		check(AiData.getList(only2, "events").size() == 8, "the filter quest=2: its 8 events: " + AiData.getList(only2, "events").size());
		final List<?> ann = AiData.getList(json(Map.of("bot", "ann")), "events");
		check(ann.size() == 6, "the filter bot=ann (any case): Ann's 6 events: " + ann.size());
		check(!ann.isEmpty() && "DROPPED".equals(AiData.getString(ann.get(0), "ev", "")) && (AiData.getInt(ann.get(0), "q") == 3), "the newest event first");
		check(AiData.getList(json(Map.of("limit", "3")), "events").size() == 3, "the filter limit=3");
		final List<String> lines = AiQuestLog.botLines("ANN");
		check((lines.size() == 6) && lines.get(0).contains("DROPPED #3") && lines.get(0).contains(AiQuestLog.CODE_DIED) && lines.get(5).contains("TAKEN #2"), "the GM's lines of Ann: 6, the newest first: " + lines);
		final List<String> none = AiQuestLog.botLines("Nobody");
		check((none.size() == 1) && none.get(0).startsWith("no quest events"), "a bot without events - one line that says so");
	}

	private static void ring() throws IOException
	{
		fresh("ring");
		final long t = System.currentTimeMillis();
		final int total = AiQuestLog.MAX_EVENTS + 100;
		for (int i = 0; i < total; i++)
		{
			AiQuestLog.note(ev(t + 1 + i, "Bot" + (i % 7), 5, "Miner's Favor", AiQuestLog.Ev.TAKEN, i, "", "", i));
		}
		final Map<String, Object> root = json(Map.of("limit", String.valueOf(AiQuestLog.MAX_EVENTS + 500)));
		final List<?> events = AiData.getList(root, "events");
		check(AiQuestLog.MAX_EVENTS == 2_000, "the ring keeps 2 000 events (ADR-0059)");
		check(events.size() == AiQuestLog.MAX_EVENTS, "2 100 events - the last 2 000 are kept: " + events.size());
		check(!events.isEmpty() && (AiData.getInt(events.get(0), "cond") == (total - 1)) && (AiData.getInt(events.get(events.size() - 1), "cond") == 100), "the oldest 100 left the ring, the newest is first");
		check(AiData.getInt(quest(root, 5), "taken") == total, "the counters are forever: taken 2 100 although the ring holds 2 000");
	}

	private static void fileBack() throws IOException
	{
		final Path dir = fresh("file");
		final long t = System.currentTimeMillis();
		AiQuestLog.note(ev(t + 1, "Ann", 7, "A Trip Begins", AiQuestLog.Ev.TAKEN, 1, "", "taken at Mirabel", 10));
		AiQuestLog.note(ev(t + 2, "Ann", 7, "A Trip Begins", AiQuestLog.Ev.DROPPED, 2, AiQuestLog.CODE_STUCK_STEP, "asked every quest NPC", 20));
		final Path file = dir.resolve(AiQuestLog.FILE_NAME);
		check(!Files.exists(file), "within a minute of the last write the noting thread writes nothing");
		AiQuestLog.flush();
		check(Files.exists(file), "flush writes quest_log.json");
		final String text = Files.readString(file, StandardCharsets.UTF_8);
		check(text.startsWith("{\"format\":1,"), "\"format\": 1 is the first key: " + text.substring(0, Math.min(40, text.length())));
		check(!Files.exists(dir.resolve(AiQuestLog.FILE_NAME + ".tmp")), "no temp file is left after the move");
		AiQuestLog.forgetLoaded(); // As after a restart.
		final Map<String, Object> root = json(Map.of());
		final Map<String, Object> q7 = quest(root, 7);
		check((q7 != null) && (AiData.getInt(q7, "taken") == 1) && (AiData.getInt(q7, "dropped") == 1), "after the restart the counters are back");
		check((q7 != null) && AiQuestLog.CODE_STUCK_STEP.equals(AiData.getString(AiData.get(q7, "lastFail"), "code", "")) && (AiData.getInt(AiData.get(q7, "lastFail"), "x") == 20), "after the restart lastFail is back");
		final List<?> events = AiData.getList(root, "events");
		check((events.size() == 2) && "A Trip Begins".equals(AiData.getString(events.get(1), "name", "")) && "taken at Mirabel".equals(AiData.getString(events.get(1), "why", "")), "after the restart the events are back, their quest name from the summary");
		AiQuestLog.flush();
		check(Files.readString(file, StandardCharsets.UTF_8).equals(text), "nothing new - flush does not touch the file");
	}

	private static void throttle() throws IOException
	{
		final Path dir = fresh("throttle");
		final Path file = dir.resolve(AiQuestLog.FILE_NAME);
		final long t = System.currentTimeMillis();
		AiQuestLog.note(ev(t + 1_000, "Ann", 8, "An Adventure Begins", AiQuestLog.Ev.TAKEN, 1, "", "", 1));
		check(!Files.exists(file), "an event a second after the start - not written yet");
		AiQuestLog.note(ev(t + AiQuestLog.WRITE_EVERY_MS + 1_000, "Ann", 8, "An Adventure Begins", AiQuestLog.Ev.DONE, 2, "", "", 2));
		check(Files.exists(file), "an event a minute later - the noting thread writes the file");
		check(AiQuestLog.WRITE_EVERY_MS == 60_000, "at most once in 60 s (ADR-0059)");
	}

	private static void newerFormat() throws IOException
	{
		final Path dir = fresh("newer");
		final Path file = dir.resolve(AiQuestLog.FILE_NAME);
		final byte[] newer = "{\"format\":2,\"saved\":1,\"quests\":{\"9\":{\"name\":\"Into the City of Humans\",\"taken\":4}},\"events\":[]}".getBytes(StandardCharsets.UTF_8);
		Files.write(file, newer);
		final long t = System.currentTimeMillis();
		AiQuestLog.note(ev(t + AiQuestLog.WRITE_EVERY_MS * 3, "Ann", 9, "Into the City of Humans", AiQuestLog.Ev.TAKEN, 1, "", "", 1));
		AiQuestLog.flush();
		check(Arrays.equals(Files.readAllBytes(file), newer), "format 2 - the file is not touched (the noting thread and flush)");
		final Map<String, Object> root = json(Map.of());
		check(AiData.getBoolean(root, "memoryOnly", false), "format 2 - the journal says it lives in memory");
		check((AiData.getList(root, "events").size() == 1) && (AiData.getInt(quest(root, 9), "taken") == 1), "format 2 - the journal works in memory (the file's counters are not read)");
	}

	private static void brokenFile() throws IOException
	{
		final Path dir = fresh("broken");
		final Path file = dir.resolve(AiQuestLog.FILE_NAME);
		Files.writeString(file, "{\"format\":1,\"quests\":{", StandardCharsets.UTF_8);
		final Map<String, Object> root = json(Map.of());
		check(AiData.getList(root, "quests").isEmpty() && AiData.getList(root, "events").isEmpty(), "a broken file - the journal starts empty");
		check(!Files.exists(file), "a broken file is moved away");
		final List<Path> bad = new ArrayList<>();
		try (Stream<Path> files = Files.list(dir))
		{
			files.filter(p -> p.getFileName().toString().startsWith(AiQuestLog.FILE_NAME + ".bad-")).forEach(bad::add);
		}
		check((bad.size() == 1) && Files.readString(bad.get(0), StandardCharsets.UTF_8).equals("{\"format\":1,\"quests\":{"), "... to quest_log.json.bad-<time>, its text as it was: " + bad);
		AiQuestLog.note(ev(System.currentTimeMillis() + 1, "Ann", 10, "Into the World", AiQuestLog.Ev.TAKEN, 1, "", "", 1));
		AiQuestLog.flush();
		check(Files.exists(file) && Files.readString(file, StandardCharsets.UTF_8).startsWith("{\"format\":1,"), "after a broken file the next write is a new journal of format 1");
	}

	private static void sink() throws IOException
	{
		fresh("sink");
		final List<AiQuestLog.Event> got = new ArrayList<>();
		AiQuestLog.labSink(new AiQuestLog.Sink()
		{
			@Override
			public boolean owns(String bot)
			{
				return bot.startsWith("Ql");
			}

			@Override
			public void on(AiQuestLog.Event e)
			{
				got.add(e);
			}
		});
		final long t = System.currentTimeMillis();
		AiQuestLog.note(ev(t + 1, "Ql2Elf", 2, "What Women Want", AiQuestLog.Ev.TAKEN, 1, "", "", 1));
		AiQuestLog.note(ev(t + 2, "Ql2Elf", 2, "What Women Want", AiQuestLog.Ev.DROPPED, 2, AiQuestLog.CODE_NO_PATH, "unreachable", 2));
		AiQuestLog.note(ev(t + 3, "Ann", 2, "What Women Want", AiQuestLog.Ev.TAKEN, 1, "", "", 3));
		AiQuestLog.note("Ql2Human", 2, "What Women Want", AiQuestLog.Ev.DONE, 3, "", "done", 4, 5, 6);
		check(got.size() == 3, "the sink got the 3 events of its bots: " + got.size());
		check((got.size() == 3) && (got.get(1).ev() == AiQuestLog.Ev.DROPPED) && AiQuestLog.CODE_NO_PATH.equals(got.get(1).code()) && (got.get(2).x() == 4) && (got.get(2).z() == 6), "the sink's events are whole (kind, code, place)");
		final Map<String, Object> root = json(Map.of());
		final List<?> events = AiData.getList(root, "events");
		check((events.size() == 1) && "Ann".equals(AiData.getString(events.get(0), "bot", "")), "the journal holds only the live bot's event");
		final Map<String, Object> q2 = quest(root, 2);
		check((q2 != null) && (AiData.getInt(q2, "taken") == 1) && (AiData.getInt(q2, "dropped") == 0) && (AiData.getInt(q2, "done") == 0) && (AiData.get(q2, "lastFail") == null), "the lab bots' events change no counter and no lastFail");
		AiQuestLog.labSink(null);
		AiQuestLog.note(ev(t + 4, "Ql2Elf", 2, "What Women Want", AiQuestLog.Ev.TAKEN, 1, "", "", 1));
		check(AiData.getList(json(Map.of()), "events").size() == 2, "without a sink every bot goes to the journal");
	}

	private static void races() throws IOException
	{
		final Path plan = _root.resolve("kb").resolve("quest_plan.json");
		check(Files.isRegularFile(plan), "kb\\quest_plan.json is found: " + plan);
		if (!Files.isRegularFile(plan))
		{
			return;
		}
		AiQuestPlan.loadPlan(AiData.parseJson(Files.readString(plan, StandardCharsets.UTF_8)));
		check(AiQuestPlan.planCount() > 200, "the real plan is loaded: " + AiQuestPlan.planCount() + " quests");
		check(AiQuestPlan.races(2).equals(Set.of("ELF", "HUMAN")), "quest 2 What Women Want: ELF, HUMAN - " + AiQuestPlan.races(2));
		check(AiQuestPlan.races(3).equals(Set.of("DARK_ELF")), "quest 3: DARK_ELF - " + AiQuestPlan.races(3));
		check(AiQuestPlan.races(4).equals(Set.of("ORC")), "quest 4: ORC - " + AiQuestPlan.races(4));
		check(AiQuestPlan.races(1).isEmpty(), "quest 1 (races []): empty = any race");
		check(AiQuestPlan.races(999_999).isEmpty(), "a quest not in the plan: empty");
		int withRaces = 0;
		for (AiQuestPlan.Plan p : AiQuestPlan.all())
		{
			withRaces += AiQuestPlan.races(p.id()).isEmpty() ? 0 : 1;
		}
		check(withRaces > 10, "several quests of the real plan have races: " + withRaces);
		check((AiQuestPlan.get(2) != null) && "What Women Want".equals(AiQuestPlan.get(2).name()), "the Plan record reads as before");
	}

	private static void wiring() throws IOException
	{
		final Path src = _root.resolve("src").resolve("aibots");
		final String quest = read(src.resolve("AiQuest.java"));
		final String goals = read(src.resolve("AiGoals.java"));
		final String log = read(src.resolve("AiQuestLog.java"));
		final String planSrc = read(src.resolve("AiQuestPlan.java"));
		check(quest.contains("AiQuestLog.note("), "AiQuest writes to the quest journal");
		for (AiQuestLog.Ev e : AiQuestLog.Ev.values())
		{
			check(quest.contains("AiQuestLog.Ev." + e.name()), "AiQuest notes the event " + e);
		}
		final String dialog = body(quest, "private void dialog(Player player, AiQuestPlan.Plan plan, Npc npc, String why)");
		check(dialog.contains("AiQuestLog.Ev.TAKEN") && dialog.contains("AiQuestLog.Ev.REFUSED"), "TAKEN and REFUSED - in the NPC dialog");
		check(body(quest, "private void finished(Player player, AiQuestPlan.Plan plan)").contains("AiQuestLog.Ev.DONE"), "DONE - in finished");
		check(body(quest, "private void rescueOrDrop(AiRescue.Kind kind, String say, String why, String code)").contains("AiQuestLog.Ev.PROBLEM"), "PROBLEM - where the rescue ladder takes the quest");
		check(flat(quest).contains("if (clocks && AiQuestWork.timedOut(now - _condSince, now - _activeSince, STEP_TIMEOUT_MS, AiQuestWork.questLimit(plan.minutes(), QUEST_TIMEOUT_MS))) { journal(plan, AiQuestLog.Ev.TIMEOUT"), "TIMEOUT - at the bot's own timeout");
		for (String sig : new String[] {"String force(int questId, boolean strict)", "int forced()", "void unforce()", "String gmDrop(String why)", "void resetBans()", "List<String> status()"})
		{
			check(quest.contains("\n\t" + sig + "\n"), "AiQuest." + sig);
		}
		check(!quest.contains("drop(String say, String why)"), "no drop without a reason code is left");
		final List<String> uncoded = new ArrayList<>();
		for (String line : quest.split("\n"))
		{
			final String s = line.trim();
			if (s.startsWith("private ") || s.startsWith("/**") || s.startsWith("*") || s.startsWith("//"))
			{
				continue;
			}
			if ((s.startsWith("drop(") || s.startsWith("rescueOrDrop(")) && !(s.contains("AiQuestLog.CODE_") || s.contains("_rescueCode") || s.contains("refusalCode(") || s.contains(", code")))
			{
				uncoded.add(s);
			}
		}
		check(uncoded.isEmpty(), "every drop and rescueOrDrop names its reason code: " + uncoded);
		final String choose = body(quest, "private AiQuestPlan.Plan choose(Player player)");
		check(!choose.isEmpty() && !choose.contains("_forced"), "choose() is untouched: the forced quest goes past it");
		check(flat(quest).contains("final AiQuestPlan.Plan forcedPlan = forcedPick();"), "the tick takes the forced quest before choose()");
		check(quest.contains("!strictOn(_active) && isPaused(player)"), "a strict forced quest knows no pause");
		check(quest.contains("(_active != null) && !strictOn(_active) && !_active.kinds().contains(\"prof1\")"), "the profession does not put a strict forced quest aside");
		check(flat(body(quest, "private boolean huntFor(Player player, AiQuestPlan.Plan plan, AiQuestPlan.Step step)")).contains("if ((player.getLevel() < deadly) && !strictOn(plan))"), "a strict forced quest does not wait for the deadly level");
		final String tick = body(goals, "synchronized void tick()");
		final int forced = tick.indexOf("_bot.getQuest().forced() > 0");
		check((forced > 0) && (forced < tick.indexOf("switch (_mode)")), "AiGoals: a forced quest is ticked before the modes");
		check(count(tick, "_bot.getQuest().tick()") == 2, "AiGoals: the quest tick - the forced one and the HUNT one");
		check(tick.contains("case HUNT:") && flat(tick).contains("if (_bot.getQuest().tick()) { break; // Walking to / talking with a quest NPC (R3)."), "AiGoals: HUNT mode is as before for the bots without a forced quest");
		check(!log.contains("import org.l2jmobius"), "AiQuestLog calls no core (logic)");
		check(planSrc.contains("record Plan(int id, String name, String script, int min, int max, Set<Integer> classes, boolean repeatable, int startNpc, String startName, int[] startXyz, List<Step> steps, Set<String> events, List<int[]> npcs, Set<String> kinds, Set<Integer> marks, double minutes, long value, boolean probe)"), "AiQuestPlan.Plan is unchanged (races is a side map)");
	}

	/** A source as text with "\n" line ends whatever the file has. */
	private static String read(Path file) throws IOException
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n');
	}

	/** The text of a method: from its signature to the first closing brace at one tab; "" when the signature is not found. */
	private static String body(String text, String signature)
	{
		final int from = text.indexOf(signature);
		if (from < 0)
		{
			return "";
		}
		final int to = text.indexOf("\n\t}\n", from);
		return to < 0 ? text.substring(from) : text.substring(from, to);
	}

	private static String flat(String text)
	{
		return text.replaceAll("\\s+", " ");
	}

	private static int count(String text, String what)
	{
		int n = 0;
		for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + what.length()))
		{
			n++;
		}
		return n;
	}
}
