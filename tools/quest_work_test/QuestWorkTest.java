package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * ADR-0056 (run 12.12, owner quizzes 12.12): the pure rules of the "fresh world" patch - quest progress and timeouts, passes of a
 * step, the crowd, the monsters of the items still missing, spots by spawns, the probe of the script's monsters, the pause cap, the
 * fetchers of a dropped cursed sword, arrival by floor, the round-trip teleport, the pet first. ADR-0058 (owner quiz 13.12): no quest
 * is closed for everybody - the TROUBLE log line of a stuck step (a pass silences it) and the wiring of AiQuest by the text of
 * src\aibots (the project root is found upwards from the harness classes or the working folder; line endings do not matter).
 * No game, no database, no KB, no geodata. The last line: "QUEST WORK TEST ALL OK (N)" or "QUEST WORK TEST FAILED (...)".
 */
public final class QuestWorkTest
{
	private static int _ok;
	private static int _bad;
	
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
			progress();
			passes();
			trouble();
			wiring();
			crowd();
			load();
			home();
			drops();
			stages();
			spots();
			probe();
			pause();
			fetchers();
			floors();
			journey();
			pet();
			System.out.println(_bad == 0 ? "QUEST WORK TEST ALL OK (" + _ok + ")" : "QUEST WORK TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("QUEST WORK TEST FAILED: " + e);
		}
		System.out.flush();
		System.exit(code);
	}
	
	private static void progress()
	{
		final Map<Integer, Integer> bag = new HashMap<>();
		final List<Integer> items = List.of(702, 1158, 1159);
		final long empty = AiQuestWork.signature(items, id -> bag.getOrDefault(id, 0));
		bag.put(702, 1);
		final long one = AiQuestWork.signature(items, id -> bag.getOrDefault(id, 0));
		check(empty != one, "a quest item that came changes the signature");
		check(one == AiQuestWork.signature(items, id -> bag.getOrDefault(id, 0)), "the same bag - the same signature");
		bag.put(702, 0);
		bag.put(1158, 1);
		check(one != AiQuestWork.signature(items, id -> bag.getOrDefault(id, 0)), "one item of another kind is another signature");
		bag.put(9999, 5);
		bag.put(1158, 0);
		check(empty == AiQuestWork.signature(items, id -> bag.getOrDefault(id, 0)), "an item that is not the quest's does not count");
		final long step = 25 * 60_000L;
		final long quest = 90 * 60_000L;
		check(!AiQuestWork.timedOut(24 * 60_000L, 24 * 60_000L, step, quest), "24 min without an item - not yet");
		check(AiQuestWork.timedOut(26 * 60_000L, 26 * 60_000L, step, quest), "26 min without an item - the step is stuck");
		check(!AiQuestWork.timedOut(2 * 60_000L, 80 * 60_000L, step, quest), "run 12.12, quest 258: 80 min on the quest, an item 2 min ago - goes on");
		check(!AiQuestWork.timedOut(5 * 60_000L, 200 * 60_000L, step, quest), "a long quest with an item 5 min ago goes on");
		check(AiQuestWork.timedOut(13 * 60_000L, 91 * 60_000L, step, quest), "a quest over its time and nothing for half the step timeout - stuck");
		check(!AiQuestWork.timedOut(13 * 60_000L, 89 * 60_000L, step, quest), "the same idle time inside the quest's time - not stuck");
	}
	
	private static void passes()
	{
		final long now = 10_000_000_000L;
		check(!AiQuestWork.passedLately(990_258, 1, now), "nobody passed - not passed");
		AiQuestWork.notePassed(990_258, 1, now);
		check(AiQuestWork.passedLately(990_258, 1, now + 60_000), "run 12.12, quest 258: a bot passed cond 1 a minute ago - the step works");
		check(!AiQuestWork.passedLately(990_258, 2, now + 60_000), "another cond of the quest is not passed by it");
		check(!AiQuestWork.passedLately(990_257, 1, now + 60_000), "another quest is not passed by it");
		check(AiQuestWork.passedLately(990_258, 1, now + AiQuestWork.PASS_WINDOW_MS), "the pass counts for the whole window");
		check(!AiQuestWork.passedLately(990_258, 1, now + AiQuestWork.PASS_WINDOW_MS + 1), "an old pass no longer silences the TROUBLE line");
		check(AiQuestWork.PASS_WINDOW_MS == (6 * 60 * 60_000L), "the window is 6 h");
	}

	/** ADR-0058 (owner quiz 13.12): the developer's TROUBLE line - the pure rule and the counter of stuck bots. */
	private static void trouble()
	{
		final long w = AiQuestWork.TROUBLE_WINDOW_MS;
		final long now = 30_000_000_000L;
		check(AiQuestWork.TROUBLE_BOTS == 3, "three different bots");
		check(w == (6 * 60 * 60_000L), "the window is 6 h");
		check(!AiQuestWork.troubleSignal(2, false, null, now), "two bots stuck - no line");
		check(AiQuestWork.troubleSignal(3, false, null, now), "three bots stuck, nobody passed, no line before - the line");
		check(AiQuestWork.troubleSignal(22, false, null, now), "run 12.12, quest 162: 22 bots stuck, nobody passed - the line");
		check(!AiQuestWork.troubleSignal(3, true, null, now), "a bot passed the step lately - no line (the step works)");
		check(!AiQuestWork.troubleSignal(50, true, null, now), "many stuck bots and a pass - still no line");
		check(!AiQuestWork.troubleSignal(3, false, now - 60_000, now), "a line of the quest a minute ago - not again");
		check(!AiQuestWork.troubleSignal(3, false, now - w, now), "a line exactly a window ago - not yet");
		check(AiQuestWork.troubleSignal(3, false, now - w - 1, now), "a line over a window ago - again");
		check(!AiQuestWork.troubleSignal(3, false, 0L, 1000L), "a line at clock 0 is a real time, not 'never'");
		// The counter: one step of one quest, its own bots, once a window per quest.
		final long t = 40_000_000_000L;
		check(AiQuestWork.noteStuck(990_162, 1, "A", t) == null, "one stuck bot - no line");
		check(AiQuestWork.noteStuck(990_162, 1, "B", t + 1) == null, "two stuck bots - no line");
		check(AiQuestWork.noteStuck(990_162, 1, "A", t + 2) == null, "the same bot twice is one bot");
		final Set<String> first = AiQuestWork.noteStuck(990_162, 1, "C", t + 3);
		check((first != null) && first.equals(Set.of("A", "B", "C")), "the third bot - the line names all three: " + first);
		check(AiQuestWork.noteStuck(990_162, 1, "D", t + 4) == null, "a fourth bot inside the window - no second line");
		check(AiQuestWork.noteStuck(990_162, 2, "E", t + 5) == null, "another step of the quest: one bot - no line");
		AiQuestWork.noteStuck(990_162, 2, "F", t + 6);
		check(AiQuestWork.noteStuck(990_162, 2, "G", t + 7) == null, "three bots at another step of the same quest - not twice a window per quest");
		check(AiQuestWork.noteStuck(990_165, 2, "E", t + 5) == null, "the bots of quest 162 are not counted at another quest");
		final long later = t + w + 10;
		check(AiQuestWork.noteStuck(990_162, 1, "H", later) == null, "a window later the old bots are forgotten - one bot, no line");
		AiQuestWork.noteStuck(990_162, 1, "I", later);
		final Set<String> second = AiQuestWork.noteStuck(990_162, 1, "J", later);
		check((second != null) && second.equals(Set.of("H", "I", "J")), "a window later three new bots - the line again, only them: " + second);
		AiQuestWork.notePassed(990_163, 1, t);
		AiQuestWork.noteStuck(990_163, 1, "K", t + 1);
		AiQuestWork.noteStuck(990_163, 1, "L", t + 2);
		check(AiQuestWork.noteStuck(990_163, 1, "M", t + 3) == null, "run 12.12, quest 258: a bot passed the step - three slow bots give no line");
		AiQuestWork.noteStuck(990_163, 2, "K", t + 1);
		AiQuestWork.noteStuck(990_163, 2, "L", t + 2);
		check(AiQuestWork.noteStuck(990_163, 2, "M", t + 3) != null, "the pass of cond 1 does not silence cond 2");
	}

	/** ADR-0058: the wiring of AiQuest by the text of the sources - no quest closed for everybody on any path. */
	private static void wiring() throws IOException
	{
		final Path root = projectRoot();
		check(root != null, "the project root (src\\aibots\\AiQuest.java) is found from the harness classes or the working folder");
		if (root == null)
		{
			return;
		}
		final Path srcDir = root.resolve("src").resolve("aibots");
		final String quest = read(srcDir.resolve("AiQuest.java"));
		check(!quest.contains("closed for every bot"), "AiQuest: no 'closed for every bot'");
		for (String gone : new String[] {"stalledToAll", "stalledAt(", "noteStalled", "STALLED_UNTIL", "STALLED_CONDS", "STALL_BAN_MS", "STALL_BOTS"})
		{
			check(!quest.contains(gone), "AiQuest: no " + gone);
		}
		check(!quest.contains("никому не даётся") && !quest.contains("застряли уже многие"), "AiQuest: the bots no longer say 'the quest is closed for everybody'");
		final String choose = flat(body(quest, "private AiQuestPlan.Plan choose(Player player)"));
		check(!choose.isEmpty(), "AiQuest.choose is found");
		check(!choose.toLowerCase(Locale.ROOT).contains("stalled"), "the choice of a quest reads no shared ban");
		check(choose.contains("allMatch(p -> _banned.containsKey(p.id()))"), "the profession is bought when every proof quest is given up by the bot itself");
		check(choose.contains("refusedToAll(p.id(), level)"), "the start NPC's refusal (REFUSED) is kept");
		check(choose.contains("AiQuestWork.crowded("), "the crowd (CROWDED) is kept");
		// ADR-0086 (owner quiz 19.12): the load in the price, the village below level 10, the mark of the chooser.
		check(choose.contains("load = AiQuestWork.loadFactor(there, monsters);"), "the choice reads the load of the quest's monsters");
		check(choose.contains("final double minutes = (AiRecipeQuest.minutes(p) * load) + (way / WAY_PER_MIN)"), "the plan's minutes (a recipe quest: of one visit, ADR-1010) are multiplied by the load");
		check(choose.contains("AiQuestWork.awayFromHome(level, shotsFarFromHome(player, p, level, classId), (qs != null) && !qs.isCreated(), village, p.startXyz())"), "the choice keeps a small quest around the bot's own village");
		check(choose.contains("final int[] village = homeVillage(player);"), "the village is the start NPC of the race's shot quest");
		check(choose.contains("AiQuestWork.noteHunting(best.id(), _bot.getName(), now);"), "the bot counts at the quest's monsters from the choice on");
		final String far = flat(body(quest, "private static boolean shotsFarFromHome(Player player, AiQuestPlan.Plan p, int level, int classId)"));
		check(far.contains("!FIRST_SHOT_QUESTS.contains(p.id()) || (p.id() == raceShotQuest(player)) || !firstShotsPending(player, level, classId)"), "the shot quest of another race is no reason to leave the village while the bot's own one fits");
		final String raceQuest = flat(body(quest, "private static int raceShotQuest(Player player)"));
		check(raceQuest.contains("case HUMAN -> 257;") && raceQuest.contains("case ELF -> 260;") && raceQuest.contains("case DARK_ELF -> 265;") && raceQuest.contains("case ORC -> 273;") && raceQuest.contains("case DWARF -> 293;"), "every race has its own shot quest: 257 / 260 / 265 / 273 / 293");
		final String proof = flat(body(quest, "AiQuestPlan.Plan proofPick(Player player)"));
		check(!proof.isEmpty() && !proof.toLowerCase(Locale.ROOT).contains("stalled") && proof.contains("if (!_banned.containsKey(p.id()) && (level >= p.min())"), "proofPick: only the bot's own give-ups leave a proof quest out");
		// ADR-1010 (31.12): the visit of a recipe quest and the step clock's switch stand between the two - neither drops the quest.
		final String flatQuest = flat(quest);
		final int progressAt = flatQuest.indexOf("progress(player, plan, now);");
		final int clockAt = flatQuest.indexOf("if (clocks && AiQuestWork.timedOut(");
		final String between = (progressAt >= 0) && (clockAt > progressAt) ? flatQuest.substring(progressAt, clockAt) : "drop(";
		check(!between.contains("drop(") && !between.contains("rescueOrDrop(") && !between.contains("_banned.put(") && between.contains("final Boolean done = recipeQuest(player, plan, recipe, cond, now);") && between.contains("final boolean clocks = (recipe == null) || (_forced == plan.id()) || (journal == null) || !\"hunt\".equals(journal.kind());") && (between.length() < 900), "the step: nothing drops the quest between the progress and the bot's own timeout");
		// ADR-0059: rescueOrDrop carries the reason code of the drop (AiQuestLog.CODES).
		final String rescue = body(quest, "private void rescueOrDrop(AiRescue.Kind kind, String say, String why, String code)");
		check(!rescue.isEmpty(), "AiQuest.rescueOrDrop (with the reason code) is found");
		check(rescue.contains("noteStuck(plan, _cond);"), "rescueOrDrop counts a stuck bot for the TROUBLE line");
		check(count(rescue, "drop(") == 1, "rescueOrDrop drops only after the rescue ladder (one drop): " + count(rescue, "drop("));
		final String stuck = body(quest, "private void noteStuck(AiQuestPlan.Plan plan, int cond)");
		check(stuck.contains("TROUBLE at cond") && stuck.contains("LOGGER.info(") && stuck.contains("timed out, nobody passed (check the plan)"), "noteStuck writes the TROUBLE line");
		check(!stuck.contains("drop(") && !stuck.contains("_banned") && !stuck.contains("rescue") && !stuck.contains("return true"), "noteStuck changes nothing of the bot");
		final List<String> left = new ArrayList<>();
		final List<Path> sources;
		try (Stream<Path> files = Files.list(srcDir))
		{
			sources = files.filter(f -> f.toString().endsWith(".java")).toList();
		}
		check(sources.size() > 100, "the module sources are read: " + sources.size());
		for (Path p : sources)
		{
			final String text = read(p);
			if (text.contains("stalledToAll") || text.contains("stalledAt(") || text.contains("noteStalled"))
			{
				left.add(p.getFileName().toString());
			}
		}
		check(left.isEmpty(), "no file of src\\aibots calls the shared ban: " + left);
	}

	/** The project root: upwards from the harness classes, then from the working folder; {@code null} = not found. */
	private static Path projectRoot()
	{
		final List<Path> starts = new ArrayList<>();
		try
		{
			starts.add(Paths.get(QuestWorkTest.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
		}
		catch (Exception e)
		{
			System.out.println("note: the harness classes have no file location (" + e + "), the working folder is tried");
		}
		starts.add(Paths.get(System.getProperty("user.dir")));
		for (Path start : starts)
		{
			for (Path p = start.toAbsolutePath(); p != null; p = p.getParent())
			{
				if (Files.isRegularFile(p.resolve("src").resolve("aibots").resolve("AiQuest.java")))
				{
					return p;
				}
			}
		}
		return null;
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

	/** Every run of whitespace as one space. */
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
	
	/** ADR-0086 (owner quiz 19.12, "the price of a quest by its load"): the load of the quest's monsters makes its hunt longer. */
	private static void load()
	{
		check(AiQuestWork.LOAD_MOBS_PER_BOT == 3, "a bot hunts without waiting with 3 monsters to itself");
		check(AiQuestWork.loadFactor(0, 50) == 1.0, "nobody at 50 wolves - the plan's own minutes");
		check(AiQuestWork.loadFactor(10, 50) == 1.0, "10 bots at 50 wolves (16 have room) - no load yet");
		check(AiQuestWork.loadFactor(16, 50) > 1.0, "the 17th bot at 50 wolves waits");
		check(Math.abs(AiQuestWork.loadFactor(33, 50) - 2.04) < 0.01, "33 bots at 50 wolves - the quest takes twice the time: " + AiQuestWork.loadFactor(33, 50));
		check(Math.abs(AiQuestWork.loadFactor(79, 50) - 4.8) < 0.01, "run 12.12, quest 258: 79 bots at 50 wolves - 4.8 times longer (not CROWDED yet): " + AiQuestWork.loadFactor(79, 50));
		check(AiQuestWork.loadFactor(500, 50) == AiQuestWork.LOAD_MAX, "the load is capped at " + AiQuestWork.LOAD_MAX);
		check(AiQuestWork.loadFactor(1, 1) == 2.0, "a single quest monster and one bot at it - twice the time");
		check(AiQuestWork.loadFactor(500, 0) == 1.0, "monsters the script spawns itself (none in the world) - no load");
		check(AiQuestWork.loadFactor(-3, 6) == 1.0, "a negative count is nobody");
		boolean grows = true;
		for (int bots = 0; bots < 200; bots++)
		{
			grows &= AiQuestWork.loadFactor(bots + 1, 50) >= AiQuestWork.loadFactor(bots, 50);
		}
		check(grows, "more bots never make the quest cheaper");
		// The run of 19.12: Bring Wolf Pelts scored ~760 against the 150 of a profitable quest - 89 of 101 bots took it.
		final double score = 760.0 / AiQuestWork.loadFactor(89, 50);
		check(score < 150, "89 bots at the 50 wolves: the score 760 falls below the profitable 150 (" + (int) score + ")");
	}

	/** ADR-0086 (owner quiz 19.12, "small quests around its own village"): below level 10, no beginner shots, not started. */
	private static void home()
	{
		final int[] talking = {-82236, 241573, -3728}; // the start NPC of Q257 (kb\quest_plan.json)
		final int[] elven = {42812, 51138, -2992}; // Q260
		final int[] darkElven = {7644, 18048, -4376}; // Q265
		final int[] lector = {-86385, 243267, -3717}; // Q258 Bring Wolf Pelts, Talking Island
		check(AiQuestWork.HOME_QUEST_BELOW == 10, "the rule works below level 10");
		check(AiQuestWork.HOME_QUEST_RANGE == 30_000, "around the village - within 30 000");
		check(AiQuestWork.awayFromHome(5, false, false, elven, lector), "an elf of level 5 does not fly to Talking Island for the wolf pelts");
		check(!AiQuestWork.awayFromHome(5, false, false, talking, lector), "a human of level 5 takes them - its own village");
		check(!AiQuestWork.awayFromHome(5, true, false, elven, talking), "a quest with beginner shots is taken anywhere");
		check(!AiQuestWork.awayFromHome(5, false, true, elven, lector), "a quest already started is finished wherever it is");
		check(!AiQuestWork.awayFromHome(10, false, false, elven, lector), "from level 10 the rule is off");
		check(AiQuestWork.awayFromHome(9, false, false, elven, lector), "level 9 - still at home");
		check(AiQuestWork.awayFromHome(5, false, false, elven, darkElven), "the Elven and the Dark Elven villages (48 000 apart) are two villages");
		check(!AiQuestWork.awayFromHome(5, false, false, null, lector), "the village is not known - no rule");
		check(!AiQuestWork.awayFromHome(5, false, false, elven, null) && !AiQuestWork.awayFromHome(5, false, false, new int[1], lector), "no point of the start NPC - no rule");
		final int[] edge = {elven[0] + 30_000, elven[1], 0};
		check(!AiQuestWork.awayFromHome(5, false, false, elven, edge), "exactly 30 000 away - still the village");
		check(AiQuestWork.awayFromHome(5, false, false, elven, new int[] {elven[0] + 30_001, elven[1], 0}), "30 001 away - not the village");
	}

	private static void crowd()
	{
		check(AiQuestWork.CROWD_PER_MOB == 2, "owner quiz 12.12: monsters x 2");
		check(AiQuestWork.crowded(34, 6), "run 12.12, quest 291: 34 bots at 6 wolves - crowded");
		check(AiQuestWork.crowded(12, 6), "12 bots at 6 wolves - crowded (one more would be the 13th)");
		check(!AiQuestWork.crowded(11, 6), "11 bots at 6 wolves - room for one more");
		check(!AiQuestWork.crowded(79, 50), "run 12.12, quest 258: 79 bots at 50 wolves - not crowded yet");
		check(AiQuestWork.crowded(100, 50), "100 bots at 50 wolves - crowded");
		check(!AiQuestWork.crowded(3, 1), "a single quest monster: three bots are not a crowd");
		check(AiQuestWork.crowded(4, 1), "a single quest monster: the fifth bot looks for another quest");
		check(!AiQuestWork.crowded(500, 0), "monsters the script spawns itself (none in the world) - never crowded");
		final long now = 20_000_000_000L;
		AiQuestWork.noteHunting(990_291, "A", now);
		AiQuestWork.noteHunting(990_291, "B", now);
		AiQuestWork.noteHunting(990_291, "C", now - AiQuestWork.CROWD_SEEN_MS - 1);
		check(AiQuestWork.huntingNow(990_291, "Z", now) == 2, "two bots seen lately, the third long ago");
		check(AiQuestWork.huntingNow(990_291, "A", now) == 1, "the bot does not count itself");
		AiQuestWork.leftHunting(990_291, "B");
		check(AiQuestWork.huntingNow(990_291, "Z", now) == 1, "a bot that left the quest is not counted");
		check(AiQuestWork.huntingNow(990_292, "Z", now) == 0, "another quest - nobody");
	}
	
	private static void drops()
	{
		// Run 12.12, quest 162: bones from 20463 / 20464 / 20504, skulls from 20033 / 20345 / 20371; the plan names all six for both.
		final Set<Integer> mobs = Set.of(20033, 20345, 20371, 20463, 20464, 20504);
		final List<AiQuestPlan.Need> needs = List.of(new AiQuestPlan.Need(1158, 10, "Bone Fragment"), new AiQuestPlan.Need(1159, 3, "Elf Skull"));
		final Map<Integer, Set<Integer>> known = new HashMap<>();
		final Map<Integer, Integer> bag = new HashMap<>();
		check(AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), known) == mobs, "nothing learned - every monster of the step");
		known.put(1158, Set.of(20463, 20464, 20504));
		bag.put(1158, 4);
		check(AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), known) == mobs, "bones still missing - the skeletons stay");
		bag.put(1158, 10);
		final Set<Integer> left = AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), known);
		check(left.equals(Set.of(20033, 20345, 20371)), "bones in full - only the monsters not known for bones: " + left);
		known.put(1159, Set.of(20033));
		check(AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), known).equals(Set.of(20033, 20345, 20371)), "a skull monster known and wanted stays, the unknown ones too");
		bag.put(1159, 3);
		known.put(1159, Set.of(20033, 20345, 20371));
		check(AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), known) == mobs, "everything in full - the step's own list (nothing left out would mean nothing to hunt)");
		known.put(1158, Set.of(20463, 20464, 20504, 20033));
		bag.put(1159, 0);
		bag.put(1158, 10);
		check(AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), known).contains(20033), "a monster that gives both items stays while one is missing");
		AiQuestWork.learn(991_158, 20464);
		AiQuestWork.learn(991_158, 20463);
		check(AiQuestWork.droppers(991_158).equals(Set.of(20463, 20464)), "learned sources are kept by item");
		check(AiQuestWork.droppers(991_159).isEmpty(), "nothing learned for another item");
	}
	
	/** ADR-0145: the plan's monsters by item, the stages of a cond, the places of a roaming NPC. */
	private static void stages()
	{
		// Quest 217 cond 2: the Breath of Winds - Lireins and Luell, the Seed of Verdure - Dryads and Actea.
		final Set<Integer> mobs = Set.of(20013, 20019, 20036, 20044, 27120, 27121);
		final List<AiQuestPlan.Need> needs = List.of(new AiQuestPlan.Need(2746, 1, "Breath of Winds"), new AiQuestPlan.Need(2747, 1, "Seed of Verdure"));
		final Map<Integer, Set<Integer>> planned = Map.of(2746, Set.of(20036, 20044, 27120), 2747, Set.of(20013, 20019, 27121));
		final Map<Integer, Set<Integer>> none = new HashMap<>();
		final Map<Integer, Integer> bag = new HashMap<>();
		check(AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), AiQuestWork.drops(planned, none)) == mobs, "217: nothing in the bag - every monster of the step");
		bag.put(2747, 1);
		final Set<Integer> left = AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), AiQuestWork.drops(planned, none));
		check(left.equals(Set.of(20036, 20044, 27120)), "217: the seed is here - only the Lireins and Luell, before any drop was seen: " + left);
		check(AiQuestWork.useful(mobs, needs, id -> bag.getOrDefault(id, 0), none) == mobs, "217 without the plan's sources - all six, as it was (108 spiders)");
		// Quest 162: the plan names the same six monsters for both items - it tells nothing, only what was learned counts.
		final Map<Integer, Set<Integer>> same = Map.of(1158, Set.of(20033, 20463), 1159, Set.of(20033, 20463));
		final Map<Integer, Set<Integer>> learned = Map.of(1158, Set.of(20463));
		check(AiQuestWork.drops(same, learned) == learned, "a plan with the same monsters for every item - only the learned sources");
		check(AiQuestWork.drops(Map.of(1158, Set.of(20463)), learned) == learned, "one item - only the learned sources");
		check(AiQuestWork.drops(planned, Map.of(2746, Set.of(20999))).get(2746).equals(Set.of(20036, 20044, 27120, 20999)), "what the kills taught is added to the plan's monsters");
		// Stages: the first whose terms hold. Quest 216 cond 5, a part: Duning's keys.
		final AiQuestPlan.Step talk = new AiQuestPlan.Step(5, "talk", 30688, null, List.of(), Set.of(), new int[0][], "", 0);
		final List<AiQuestPlan.Stage> list = List.of( //
			new AiQuestPlan.Stage("receipt to Duning", List.<int[]> of(new int[] {3126, 1}), List.of(), talk, List.of(), new int[0][]), //
			new AiQuestPlan.Stage("30 keys to Duning", List.of(new int[] {3127, 1}, new int[] {3128, 30}), List.of(), talk, List.of(), new int[0][]), //
			new AiQuestPlan.Stage("keys of the orcs", List.<int[]> of(new int[] {3127, 1}), List.of(), talk, List.of(), new int[0][]), //
			new AiQuestPlan.Stage("the list of Bright", List.of(), List.of(new int[] {3243, 1}, new int[] {3264, 1}), talk, List.of(), new int[0][]));
		bag.clear();
		bag.put(3243, 1);
		check(AiQuestWork.stage(list, id -> bag.getOrDefault(id, 0)) == -1, "no stage fits - the step itself");
		bag.put(3126, 1);
		check(AiQuestWork.stage(list, id -> bag.getOrDefault(id, 0)) == 0, "the receipt in the bag - to Duning");
		bag.remove(3126);
		bag.put(3127, 1);
		bag.put(3128, 29);
		check(AiQuestWork.stage(list, id -> bag.getOrDefault(id, 0)) == 2, "29 keys - the hunt goes on");
		bag.put(3128, 30);
		check(AiQuestWork.stage(list, id -> bag.getOrDefault(id, 0)) == 1, "30 keys - the talk stands before the hunt and wins");
		bag.clear();
		check(AiQuestWork.stage(list, id -> bag.getOrDefault(id, 0)) == 3, "a stage of lacks only: neither the recipe nor the list");
		bag.put(3264, 1);
		check(AiQuestWork.stage(list, id -> bag.getOrDefault(id, 0)) == -1, "one lacked item is here - the stage does not fit");
		check(AiQuestWork.stage(List.of(), id -> 5) == -1, "a step without stages");
		// A roaming NPC: three places, each tried PLACE_ROUNDS times.
		check((AiQuestWork.place(3, 0) == 0) && (AiQuestWork.place(3, 1) == 1) && (AiQuestWork.place(3, 2) == 2) && (AiQuestWork.place(3, 3) == 0), "the places one after another, then again");
		check(AiQuestWork.place(3, (3 * AiQuestWork.PLACE_ROUNDS) - 1) == 2, "the last try of the last round");
		check(AiQuestWork.place(3, 3 * AiQuestWork.PLACE_ROUNDS) == -1, "every place tried in every round - no place");
		check(AiQuestWork.place(0, 0) == -1, "no places");
	}

	private static void spots()
	{
		final int[][] skeletons =
		{
			{24324, 76292, -4096, 3},
			{24099, 78901, -4096, 2},
			{25802, 81520, -4096, 2},
			{24177, 80545, -4096, 2},
			{22885, 79118, -4096, 2},
			{24400, 76300, -4096, 1},
			{23000, 77000, -4096, 1}
		};
		final int[][] horrors =
		{
			{18000, 76000, -4200, 2},
			{14000, 77000, -4200, 2}
		};
		final int[] anchor = {24324, 76292};
		final int[][] s = AiQuestWork.spots(List.of(skeletons, horrors), anchor);
		check(s.length == AiQuestWork.SPOTS_MAX, "six spots: " + s.length);
		boolean horror = false;
		for (int[] p : s)
		{
			horror |= p[0] <= 18000;
		}
		check(horror, "run 12.12, quest 162: a far monster kind gets a spot although six nearer points of another kind exist");
		check((s[0][0] == 24324) && (s[1][0] == 18000), "round robin: the nearest of each kind first");
		boolean apart = true;
		for (int i = 0; i < s.length; i++)
		{
			for (int j = i + 1; j < s.length; j++)
			{
				apart &= Math.hypot(s[i][0] - s[j][0], s[i][1] - s[j][1]) > AiQuestWork.SPOTS_GAP;
			}
		}
		check(apart, "spots are more than " + AiQuestWork.SPOTS_GAP + " apart");
		check(AiQuestWork.spots(List.of(), anchor).length == 0, "no spawns - no spots");
		final int[][] one = AiQuestWork.spots(List.<int[][]> of(new int[][] {{8837, 78441, -3727, 1}}), null);
		check((one.length == 1) && (one[0][2] == -3727), "a single spawn (Kirunak) is the only spot, with its height");
		final int[][] near = AiQuestWork.spots(List.<int[][]> of(new int[][] {{0, 0, 0, 1}, {100, 0, 0, 1}, {5000, 0, 0, 1}}), new int[] {0, 0});
		check(near.length == 2, "two points 100 apart are one spot: " + near.length);
	}
	
	private static void probe()
	{
		final AiQuestWork.Probe p = new AiQuestWork.Probe();
		final Map<Integer, Integer> kills = new HashMap<>();
		final List<Integer> mobs = List.of(20466, 20019, 20047);
		long now = 1_000_000L;
		long sig = 100;
		check(p.begin(mobs, sig, id -> kills.getOrDefault(id, 0), now) == 20466, "the first monster kind of the script");
		check(p.mob() == 20466, "it is hunted now");
		kills.put(20466, 5);
		check(p.tick(sig, 5, false, now += 60_000) == AiQuestWork.ProbeStep.HUNT, "5 kills, nothing yet - goes on");
		kills.put(20466, AiQuestWork.PROBE_KILLS);
		check(p.tick(sig, AiQuestWork.PROBE_KILLS, false, now += 60_000) == AiQuestWork.ProbeStep.NEXT, "12 kills gave nothing - the next kind");
		check(p.mob() == 0, "nothing hunted between the kinds");
		check(p.begin(mobs, sig, id -> kills.getOrDefault(id, 0), now) == 20019, "the second kind");
		check(p.tick(sig + 1, 2, false, now += 30_000) == AiQuestWork.ProbeStep.HUNT, "an item came after 2 kills - goes on with this kind");
		check(p.tick(sig + 2, 4, false, now += 30_000) == AiQuestWork.ProbeStep.HUNT, "another item - goes on");
		check(p.tick(sig + 2, 4 + AiQuestWork.PROBE_KILLS - 1, false, now += 30_000) == AiQuestWork.ProbeStep.HUNT, "11 kills since the last item - still on");
		check(p.tick(sig + 2, 4 + AiQuestWork.PROBE_KILLS, false, now += 30_000) == AiQuestWork.ProbeStep.ASK, "the kind stopped giving - the NPCs are asked again");
		sig += 2;
		check(p.begin(mobs, sig, id -> kills.getOrDefault(id, 0), now) == 20047, "nothing changed at the NPCs - the third kind");
		check(p.tick(sig, 0, true, now += 1000) == AiQuestWork.ProbeStep.NEXT, "a kind that cannot be reached - the next");
		check(p.begin(mobs, sig, id -> kills.getOrDefault(id, 0), now) == 0, "every kind tried, nothing changed - the probe ends (the quest is a dead end)");
		check(p.begin(mobs, sig + 5, id -> kills.getOrDefault(id, 0), now) == 20466, "an NPC changed the items - every kind may be tried again");
		check(p.tick(sig + 5, kills.get(20466), false, now + AiQuestWork.PROBE_IDLE_MS + 1) == AiQuestWork.ProbeStep.NEXT, "no kill of the kind for 12 min - the next");
		final AiQuestWork.Probe q = new AiQuestWork.Probe();
		q.begin(List.of(1), 0, id -> 0, 0);
		long s2 = 0;
		AiQuestWork.ProbeStep last = AiQuestWork.ProbeStep.HUNT;
		int k = 0;
		while ((last == AiQuestWork.ProbeStep.HUNT) && (k < 200))
		{
			k++;
			last = q.tick(++s2, k, false, k * 1000L); // An item with every kill, without an end.
		}
		check((last == AiQuestWork.ProbeStep.ASK) && (k == AiQuestWork.PROBE_KILLS_MAX), "a kind that gives an item with every kill: the NPCs are asked after " + AiQuestWork.PROBE_KILLS_MAX + " kills (" + k + ")");
		q.reset();
		check((q.mob() == 0) && !q.tried(1), "a new cond forgets the probe");
		check(new AiQuestWork.Probe().begin(List.of(), 0, id -> 0, 0) == 0, "a quest without monsters - no probe");
	}
	
	private static void pause()
	{
		final long began = 5_000_000L;
		check(AiQuestWork.PAUSE_MAX_MS == (30 * 60_000L), "owner quiz 12.12: 30 min");
		check(AiQuestWork.PAUSE_MAX_LEVELS == 2, "owner quiz 12.12: +2 levels");
		check(AiQuestWork.pauseUntil(began + (359 * 60_000L), began) == (began + (30 * 60_000L)), "run 12.12, Merdrin: a pause of 359 min becomes 30");
		check(AiQuestWork.pauseUntil(began + (25 * 60_000L), began) == (began + (25 * 60_000L)), "a pause of 25 min stays 25");
		check(AiQuestWork.pauseUntil(began + (50 * 60_000L), began) == AiQuestWork.pauseUntil(began + (180 * 60_000L), began), "one more death while it lasts does not make it longer");
		check(AiQuestWork.pauseLevel(16, 12) == 14, "run 12.12: 'until Lv 16' at Lv 12 becomes Lv 14");
		check(AiQuestWork.pauseLevel(13, 12) == 13, "'until the next level' stays");
	}
	
	private static void fetchers()
	{
		check(AiCursed.FETCHERS == 3, "owner quiz 12.12: three");
		final double[] d = {9000, -1, 1200, 40_000, 300, -1, 7000};
		check(AiCursed.pickFetchers(d, 0).equals(List.of(4, 2, 6)), "the three nearest that fit: " + AiCursed.pickFetchers(d, 0));
		check(AiCursed.pickFetchers(d, 2).equals(List.of(4)), "two are on the way - one more");
		check(AiCursed.pickFetchers(d, 3).isEmpty(), "three are on the way - nobody else");
		check(AiCursed.pickFetchers(new double[] {-1, -1}, 0).isEmpty(), "nobody fits - nobody goes");
		check(AiCursed.pickFetchers(new double[] {50_000}, 0).equals(List.of(0)), "the only one that fits goes from anywhere");
	}
	
	private static void floors()
	{
		// Owner report 12.12: Kirunak stands at 8837,78441,-3727, the bots were 1 000 above it "inside the zone".
		final AiData.Zone z = new AiData.Zone(-1164, "Blood Fiend", 8837, 78441, -3727, 2000, 1, 30, 20, 0, 0, "", new int[][] {{8837, 78441, -3727, 1}});
		check(!z.near(8900, 78500, -2700, 2000), "1 000 above the monster is not 'arrived'");
		check(z.near(8900, 78500, -3700, 2000), "the monster's floor is 'arrived'");
		check(z.near(8900, 78500, -3727 + AiData.Zone.FLOOR_GAP, 2000), "within the floor gap - arrived");
		check(!z.near(8900, 78500, -3727 + AiData.Zone.FLOOR_GAP + 1, 2000), "over the floor gap - not arrived");
		check(!z.near(8837 + 2500, 78441, -3727, 2000), "out of range on the same floor - not arrived");
	}
	
	private static void journey()
	{
		// Run 12.12, quest 260: the bot at 46942,50889 was sent "to Talking Island and back" to land at 46890,51531.
		check(AiJourney.roundTrip(46942, 50889, -2980, 46890, 51531, -2976), "a teleport that lands 644 from the bot is a round trip");
		check(!AiJourney.roundTrip(46942, 50889, -2980, -84141, 244623, -3729), "a teleport to another town is a way");
		check(!AiJourney.roundTrip(46942, 50889, -2980, 46942, 50889 + AiJourney.ROUND_TRIP + 1, -2980), "just over the range - a way");
		check(!AiJourney.roundTrip(46942, 50889, -2980, 46890, 51531, -5000), "the same x / y on another floor (a dungeon under the town) - a way");
	}
	
	private static void pet()
	{
		check(AiHunt.PET_FIRST_MS == 4000, "owner quiz 12.12: 4 s");
		check(AiHunt.petFirstWait(0, false), "a new monster: the owner waits for the pet");
		check(AiHunt.petFirstWait(3999, false), "3.9 s, the monster still idle - waits");
		check(!AiHunt.petFirstWait(4000, false), "4 s passed - the owner starts");
		check(!AiHunt.petFirstWait(500, true), "the monster fights already (hit the pet / lost HP / is on somebody) - the owner starts");
		// The monster at (0, 0), the pet at (100, 0): behind the pet is (300, 0).
		final double[] spot = AiTactics.behindPet(0, 50, 100, 0, 0, 0);
		check((spot != null) && (Math.abs(spot[0] - 300) < 0.001) && (Math.abs(spot[1]) < 0.001), "the point behind the pet, on the line from the monster");
		check(AiTactics.behindPet(290, 20, 100, 0, 0, 0) == null, "the owner is behind the pet already - no step");
		check(AiTactics.behindPet(0, 50, 100, 0, 100, 0) == null, "the monster stands on the pet - no step");
		final double[] diag = AiTactics.behindPet(0, 0, 100, 100, 0, 0);
		check((diag != null) && (Math.abs(Math.hypot(diag[0] - 100, diag[1] - 100) - AiTactics.BEHIND_PET) < 0.001), "the step is " + AiTactics.BEHIND_PET + " behind the pet on any line");
	}
}
