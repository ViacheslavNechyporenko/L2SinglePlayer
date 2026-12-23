package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * ADR-0075 harness - the fixes of the run of 16.12 (433 bots, 5 h 47 min): the queue of the legends ({@link AiLife#nextInTurn},
 * {@link AiPersona#legendDue}), the portion of chapters of one request ({@link AiPersona#legendPortion}, {@link AiLife#legendPrompt}), what
 * leaves the biography after it ({@link AiPersona#dropPressed}), the weighted order of the clan talkers ({@link AiClanTalk#sortByWeight}), who
 * is named as the killer ({@link AiBotManager#killerOf}); the wiring - by the source text, with spoiled copies that must fail.
 * ADR-0078 (run 17.12, owner quiz 17.12): the request of a chapter names the last chapter by its title only
 * ({@link AiLife#lastChapterLine}), three rejected chapters in a row save a factual fallback ({@link AiLife#chapterRejected},
 * {@link AiChronicle#addFallbackChapter}), a written chapter ends the count ({@link AiLife#chapterAccepted}).
 * <p>
 * Run: {@code tools\run_fixes_test\run.ps1}. Argument: the folder with the sources of the module.
 */
public class RunFixesTest
{
	static int ok;
	static int bad;

	static final long T0 = 1_800_000_000_000L;
	static final long MINUTE = 60_000;
	static final int BOTS = 433;
	/** The place of Ralis in the list of the run: its request always failed. */
	static final int BROKEN = 47;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
		}
		else
		{
			bad++;
		}
		System.out.println((c ? "ok   " : "FAIL ") + what);
	}

	public static void main(String[] args)
	{
		try
		{
			queue();
			portion();
			persona();
			sorting();
			killer();
			chronicle();
			wiring(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			bad++;
		}
		System.out.println(bad == 0 ? "RUN FIXES TEST ALL OK (" + ok + ")" : "RUN FIXES TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- the queue of the legends

	/** What a simulated run gave: how many requests every bot got and when the broken one was asked. */
	record Round(int[] served, List<Long> brokenAsked, int longestGap)
	{
		long unserved()
		{
			return java.util.stream.IntStream.range(0, served.length).filter(i -> (i != BROKEN) && (served[i] == 0)).count();
		}
	}

	/** One request a minute (the stories' turn of the real tick); every bot always has chapters to press, {@link #BROKEN} always fails. */
	static Round simulate(int minutes, boolean inTurn, boolean pause, int startAt)
	{
		final List<String> names = new ArrayList<>();
		for (int i = 0; i < BOTS; i++)
		{
			names.add("Bot" + i);
		}
		final int[] served = new int[BOTS];
		final int[] lastAsked = new int[BOTS];
		Arrays.fill(lastAsked, -1);
		final long[] failedAt = new long[BOTS];
		final List<Long> broken = new ArrayList<>();
		String last = null;
		int lastAt = startAt;
		int gap = 0;
		for (int m = 0; m < minutes; m++)
		{
			final long now = T0 + (m * MINUTE);
			final int next = AiLife.nextInTurn(names, inTurn ? last : null, inTurn ? lastAt : 0, i -> AiPersona.legendDue(30, pause ? failedAt[i] : 0, now) && (inTurn || (i >= BROKEN)));
			if (next < 0)
			{
				continue;
			}
			last = names.get(next);
			lastAt = next;
			if (lastAsked[next] >= 0)
			{
				gap = Math.max(gap, m - lastAsked[next]);
			}
			lastAsked[next] = m;
			if (next == BROKEN)
			{
				failedAt[next] = now;
				broken.add(now);
			}
			else
			{
				served[next]++;
			}
		}
		return new Round(served, broken, gap);
	}

	static void queue()
	{
		System.out.println("--- the queue of the legends");
		for (int start : new int[] {0, BROKEN, BOTS - 1, 1_999_999_999, Integer.MAX_VALUE})
		{
			final Round round = simulate(BOTS, true, true, start);
			check((round.unserved() == 0) && (round.brokenAsked().size() == 1), "one round of " + BOTS + " requests from place " + start + ": all the other bots got a legend, the failing one was asked once");
		}
		final Round day = simulate(5 * BOTS, true, true, 0);
		check((day.unserved() == 0) && (day.longestGap() <= BOTS), "five rounds: nobody waits longer than one round (the longest " + day.longestGap() + ")");
		check(Arrays.stream(day.served()).filter(n -> n == 5).count() == (BOTS - 1), "five rounds: five legends for each of the healthy bots");

		// Only the failing one and a few others are due: the pause holds it, not them.
		final List<String> few = List.of("Ralis", "Ralin", "Ralix");
		long failed = 0;
		String last = null;
		int at = 0;
		final List<Long> asked = new ArrayList<>();
		final int[] other = new int[3];
		for (int m = 0; m < 180; m++)
		{
			final long now = T0 + (m * MINUTE);
			final long f = failed;
			final int next = AiLife.nextInTurn(few, last, at, i -> (i != 0) || AiPersona.legendDue(520, f, now));
			last = few.get(next);
			at = next;
			other[next]++;
			if (next == 0)
			{
				failed = now;
				asked.add(now);
			}
		}
		boolean apart = true;
		for (int i = 1; i < asked.size(); i++)
		{
			apart &= (asked.get(i) - asked.get(i - 1)) >= AiPersona.LEGEND_RETRY_MS;
		}
		check(apart && (asked.size() >= 5) && (asked.size() <= 6), "three bots, three hours: the failing one is asked every 30 min and not sooner (" + asked.size() + " times)");
		check(Math.abs(other[1] - other[2]) <= 6, "the two others share the rest of the turns (" + other[1] + " / " + other[2] + ")");

		check(!AiPersona.legendDue(AiPersona.MAX_CHAPTERS, 0, T0) && AiPersona.legendDue(AiPersona.MAX_CHAPTERS + 1, 0, T0), "a legend is due above " + AiPersona.MAX_CHAPTERS + " chapters");
		check(!AiPersona.legendDue(30, T0, (T0 + AiPersona.LEGEND_RETRY_MS) - 1) && AiPersona.legendDue(30, T0, T0 + AiPersona.LEGEND_RETRY_MS), "after a failure it is due again exactly in LEGEND_RETRY_MS");
		check(AiPersona.LEGEND_RETRY_MS == (30 * MINUTE), "the pause is 30 min");

		check(AiLife.nextInTurn(List.of(), "A", 3, i -> true) == -1, "no bots - nobody's turn");
		check(AiLife.nextInTurn(List.of("A", "B"), "A", 0, i -> false) == -1, "nobody is due - nobody's turn");
		check(AiLife.nextInTurn(List.of("A", "B", "C"), "B", 1, i -> i == 1) == 1, "the only one due is taken again, though it was the last one");
		check(AiLife.nextInTurn(List.of("A", "C", "D"), "B", 1, i -> true) == 1, "the last one left the world - its place goes on (C, not A)");
		check(AiLife.nextInTurn(List.of("A", "B"), "Z", 5, i -> true) == 1, "the last one left and the list is shorter than its place - no error");
		check(AiLife.nextInTurn(List.of("X", "A", "B", "C"), "B", 1, i -> true) == 3, "a newcomer moved the list - the search goes by the name, not by the place");

		// Spoiled: the old queue (always from the head, no pause) must be caught by the same measure.
		final Round old = simulate(5 * BOTS, false, false, 0);
		final int behind = (int) java.util.stream.IntStream.range(BROKEN + 1, BOTS).filter(i -> old.served()[i] == 0).count();
		check((behind == (BOTS - BROKEN - 1)) && (old.brokenAsked().size() == (5 * BOTS)), "spoiled (the old queue - from the head, no pause): the failing bot takes all the " + old.brokenAsked().size() + " turns, the " + behind + " bots behind it get nothing");
	}

	// ---------------------------------------------------------------- the portion of one request

	/** A chapter of the real kind and length (87 characters on the average in the run, the longest 137). */
	static String chapter(int i)
	{
		return "Пал от руки Daror" + i + " у Varangka's Dre Vanul / Varangka's Succubus (Town of Schuttgart) — поднялся, но обиду помнит.";
	}

	static List<String> chapters(int count)
	{
		final List<String> list = new ArrayList<>();
		for (int i = 0; i < count; i++)
		{
			list.add(chapter(i));
		}
		return list;
	}

	static void portion()
	{
		System.out.println("--- the portion of one request");
		final List<String> all = chapters(520); // Ralis on the run.
		for (int legend : new int[] {0, 400, 800, 2500, 9000})
		{
			final int room = AiLife.legendRoom(legend);
			final List<String> part = AiPersona.legendPortion(all, room);
			final String prompt = AiLife.legendPrompt("Ralis (тёмная эльфийка)", "л".repeat(legend), part);
			check(!part.isEmpty() && part.equals(all.subList(0, part.size())) && (String.join(" ", part).length() <= room), "520 chapters, legend of " + legend + ": " + part.size() + " oldest ones within " + room + " characters");
			check(prompt.contains(String.join(" ", part)) && (prompt.length() <= (AiLife.LEGEND_MAX_CHARS + 300)), "  every one of them is whole in the request, the request is " + prompt.length() + " characters");
		}
		final int room = AiLife.legendRoom(800);
		final List<String> part = AiPersona.legendPortion(all, room);
		check((String.join(" ", all.subList(0, part.size() + 1)).length() + 1) > room, "one chapter more would not fit - the portion is full");

		// The size in tokens: system of the run (1409 characters, debug log) + the longest request, 2.0 characters a token, + the answer.
		final int longest = 1409 + AiLife.LEGEND_MAX_CHARS + 300;
		check(((longest / 2) + AiLife.LEGEND_ANSWER_TOKENS) < 4096, "the longest request with its answer is below 4096 tokens: " + ((longest / 2) + AiLife.LEGEND_ANSWER_TOKENS));
		check(((1409 + String.join(" ", all.subList(0, 260)).length()) / 2.91) > 8000, "spoiled (the whole half, as on the run): above 8000 tokens of the 8192 - the answer was cut");

		check(AiPersona.legendPortion(chapters(11), room).size() == 5, "11 chapters: the oldest half (5), the last ones stay for \"Недавно\"");
		check(AiPersona.legendPortion(List.of(), room).isEmpty() && AiPersona.legendPortion(List.of("a"), room).isEmpty(), "none / one chapter - nothing to press");
		final List<String> huge = new ArrayList<>(List.of("г ".repeat(6000).trim(), "b", "c", "d"));
		final List<String> one = AiPersona.legendPortion(huge, room);
		check((one.size() == 1) && (AiLife.legendPrompt("X", "", one).length() <= (AiLife.LEGEND_MAX_CHARS + 300)), "a chapter longer than the limit goes alone and is cut in the request - the bot does not get stuck on it");
		check(AiLife.legendPrompt("X", "Былое Ралис.", List.of("a")).contains("Прежняя легенда: Былое Ралис.") && AiLife.legendPrompt("X", "", List.of("a")).contains("Прежняя легенда: нет"), "the old legend is in the request; none - \"нет\"");
		final String long800 = "слово ".repeat(133).trim();
		check(AiLife.legendPrompt("X", long800, part).contains(long800), "a legend of the schema's length (800) goes whole");
	}

	static AiPersona newPersona(String name) throws Exception
	{
		final Constructor<AiPersona> c = AiPersona.class.getDeclaredConstructor(String.class);
		c.setAccessible(true);
		return c.newInstance(name);
	}

	static void persona() throws Exception
	{
		System.out.println("--- what leaves the biography");
		final AiPersona p = newPersona("Ralis");
		final List<String> all = chapters(520);
		all.forEach(p::addChapter);
		int requests = 0;
		final List<String> pressedAll = new ArrayList<>();
		boolean exact = true;
		while (p.needsLegend() && (requests < 500))
		{
			final List<String> before = p.chapters();
			final List<String> part = p.oldChapters(AiLife.legendRoom(p.legend().length()));
			p.addChapter("новая " + requests); // The life goes on while the model writes.
			exact &= p.setLegend("Легенда номер " + requests, part);
			pressedAll.addAll(part);
			final List<String> want = new ArrayList<>(before.subList(part.size(), before.size()));
			want.add("новая " + requests);
			exact &= p.chapters().equals(want) && p.legend().equals("Легенда номер " + requests);
			requests++;
		}
		check(exact && (requests > 5) && (requests < 500), "520 chapters are pressed in " + requests + " requests: each time exactly the asked ones leave, the rest and the new ones stay in order");
		final List<String> life = new ArrayList<>(pressedAll);
		life.addAll(p.chapters());
		final List<String> want = new ArrayList<>(all);
		for (int i = 0; i < requests; i++)
		{
			want.add("новая " + i);
		}
		check(life.equals(want), "no chapter was lost or pressed twice: " + want.size() + " in all");

		final AiPersona q = newPersona("Ulvin");
		chapters(40).forEach(q::addChapter);
		final List<String> first = q.oldChapters(1000);
		check(q.setLegend("Первая", first) && !q.setLegend("Вторая по тем же главам", first) && q.legend().equals("Первая") && (q.chapters().size() == (40 - first.size())), "a second answer for the same chapters changes nothing - the first legend is not lost");
		q.legendFailed();
		check(!q.needsLegend() && (q.chapters().size() == (40 - first.size())) && q.legend().equals("Первая"), "a failure: the chapters and the legend stay, the bot waits");
		check(q.setLegend("Третья", q.oldChapters(1000)) && q.needsLegend(), "a success ends the pause");

		final Deque<String> deque = new ArrayDeque<>(List.of("a", "b", "c"));
		check(!AiPersona.dropPressed(deque, List.of()) && !AiPersona.dropPressed(deque, List.of("b")) && !AiPersona.dropPressed(deque, List.of("a", "b", "c", "d")) && (deque.size() == 3), "nothing asked / not the head / more than there is - nothing leaves");
		check(AiPersona.dropPressed(deque, List.of("a", "b")) && new ArrayList<>(deque).equals(List.of("c")), "the asked ones leave");
	}

	// ---------------------------------------------------------------- the weighted order

	record Talker(int id, double sociability)
	{
	}

	static List<Talker> talkers(Random rnd, int count)
	{
		final List<Talker> list = new ArrayList<>();
		for (int i = 0; i < count; i++)
		{
			list.add(new Talker(i, Math.round(rnd.nextDouble() * 10) / 10.0));
		}
		return list;
	}

	static void sorting()
	{
		System.out.println("--- the weighted order");
		final Random rnd = new Random(1612);
		int errors = 0;
		int lost = 0;
		int wrong = 0;
		int calls = 0;
		final Set<Integer> speakers = new HashSet<>();
		for (int run = 0; run < 5000; run++)
		{
			final List<Talker> list = talkers(rnd, 200);
			final Set<Talker> before = new HashSet<>(list);
			final Map<Integer, Double> drawn = new TreeMap<>();
			final int[] asked = new int[1];
			try
			{
				AiClanTalk.sortByWeight(list, t ->
				{
					asked[0]++;
					final double w = t.sociability() + (rnd.nextDouble() * 0.6);
					drawn.put(t.id(), w);
					return w;
				});
			}
			catch (IllegalArgumentException e)
			{
				errors++;
			}
			calls += asked[0] == 200 ? 0 : 1;
			lost += new HashSet<>(list).equals(before) && (list.size() == 200) ? 0 : 1;
			for (int i = 1; i < list.size(); i++)
			{
				if (drawn.get(list.get(i - 1).id()) < drawn.get(list.get(i).id()))
				{
					wrong++;
				}
			}
			speakers.add(list.get(0).id());
		}
		check(errors == 0, "5000 sortings of 200 bots - no exception");
		check((calls == 0) && (lost == 0) && (wrong == 0), "the weight is drawn once for every bot, nobody is lost, the heaviest first");
		check(speakers.size() > 150, "chance stays: " + speakers.size() + " different bots spoke first");
		final List<Talker> none = new ArrayList<>();
		AiClanTalk.sortByWeight(none, t -> 1);
		final Talker same = new Talker(1, 0.5);
		final List<Talker> twice = new ArrayList<>(List.of(same, same));
		AiClanTalk.sortByWeight(twice, t -> rnd.nextDouble());
		check(none.isEmpty() && (twice.size() == 2), "an empty list and one bot twice - no error");

		int oldErrors = 0;
		for (int run = 0; run < 5000; run++)
		{
			final List<Talker> list = talkers(rnd, 200);
			try
			{
				list.sort(Comparator.comparingDouble((Talker t) -> t.sociability() + (rnd.nextDouble() * 0.6)).reversed());
			}
			catch (IllegalArgumentException e)
			{
				oldErrors++;
			}
		}
		check(oldErrors > 0, "spoiled (chance inside the comparator, as on the run): \"violates its general contract\" " + oldErrors + " times in 5000");
	}

	// ---------------------------------------------------------------- who killed

	static void killer()
	{
		System.out.println("--- who is named as the killer");
		check(AiBotManager.killerOf("Kat the Cat", "Olera", "Ralis").equals("Olera"), "the summon of a player - the owner");
		check(AiBotManager.killerOf("Olera", "Olera", "Ralis").equals("Olera"), "a player - itself");
		check(AiBotManager.killerOf("Doom Warrior", null, "Ralis").equals("Doom Warrior"), "a monster - itself");
		check(AiBotManager.killerOf("Kat the Cat", "Ralis", "Ralis").equals("Kat the Cat"), "its own summon - the summon, as before (nobody is its own killer)");
		check(AiBotManager.killerOf("Ralis", "Ralis", "Ralis").equals("Ralis"), "itself - itself, as before");
	}

	// ---------------------------------------------------------------- the chronicle (ADR-0078)

	/** The chapter 10 of the run of 17.12 - the 4B model began 14 new chapters in a row with its words. */
	static final String CHAPTER_10 = "В тенях Адена, где имя и смерть тают, сражаются те, кто вспомнил обеты. Орчиха Silka отстояла охотничьи угодья у Doom Trooper, и ветер унёс её клич к стенам Гирана.";

	static List<AiChronicle.Event> queue(String prefix, int... weights) throws Exception
	{
		for (int i = 0; i < weights.length; i++)
		{
			AiChronicle.note("Silka", prefix + " " + i, weights[i]);
			Thread.sleep(2); // The time of an event is part of it - two events of one millisecond would be equal.
		}
		final List<AiChronicle.Event> all = new ArrayList<>();
		for (AiChronicle.Event e : AiChronicle.pending())
		{
			if (e.text().startsWith(prefix + " "))
			{
				all.add(e);
			}
		}
		return all;
	}

	static boolean waiting(List<AiChronicle.Event> events)
	{
		final List<AiChronicle.Event> pending = AiChronicle.pending();
		return events.stream().allMatch(pending::contains);
	}

	static boolean gone(List<AiChronicle.Event> events)
	{
		final List<AiChronicle.Event> pending = AiChronicle.pending();
		return events.stream().noneMatch(pending::contains);
	}

	static void chronicle() throws Exception
	{
		System.out.println("--- the chronicle: the request and three rejected chapters");
		final AiChronicle.Chapter last = new AiChronicle.Chapter(10, T0, "Обеты в тенях Адена", CHAPTER_10, List.of("Silka"));
		final String line = AiLife.lastChapterLine(last);
		check(line.contains("«Обеты в тенях Адена»"), "the request names the last chapter by its title: " + line);
		final String start = CHAPTER_10.substring(0, 20);
		check(!line.contains(start) && !line.contains("Silka") && !line.contains("Doom Trooper"), "  and has no words of its text");
		final String old = "Прошлая глава «" + last.title() + "» начиналась так: " + AiChronicle.cut(last.text(), 240);
		check(old.contains(start), "spoiled (the old line, as on the run): the start of the last chapter is in the request");
		check(AiLife.lastChapterLine(null).startsWith("Пролог: "), "the first chapter - the prologue, as before");
		check(AiLife.CHAPTER_REJECTS == 3, "three rejected chapters in a row");

		AiLife.chapterAccepted();
		final List<AiChronicle.Event> a = queue("событие A", 4, 5, 5, 4, 5);
		final List<AiChronicle.Event> chosenA = a.subList(0, 4);
		final List<AiChronicle.Event> usedA = a.subList(1, 4);
		final List<AiChronicle.Event> restA = List.of(a.get(0), a.get(4));
		check(a.size() == 5, "five events wait");
		final AiChronicle.Chapter r1 = AiLife.chapterRejected(chosenA);
		final AiChronicle.Chapter r2 = AiLife.chapterRejected(chosenA);
		check((r1 == null) && (r2 == null) && waiting(a), "two rejected chapters - nothing leaves the queue");
		final AiChronicle.Chapter r3 = AiLife.chapterRejected(chosenA);
		check((r3 != null) && gone(usedA) && waiting(restA), "the third rejection saves three events from its own selection");
		check((r3 != null) && r3.text().equals("Silka: событие A 1\nSilka: событие A 2\nSilka: событие A 3") && r3.heroes().equals(List.of("Silka")), "weight first, newest on a tie, then the attributed event texts in chronological order");
		final Path file = Path.of("data", "aibots", "chronicle.json");
		final String saved = Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
		check((r3 != null) && saved.contains(r3.title()) && saved.contains("событие A 0") && saved.contains("событие A 4"), "the chapter and remaining events are saved to chronicle.json");
		check(saved.contains("\"pending\"") && saved.contains("\"chapters\"") && saved.contains("\"threads\"") && !saved.toLowerCase().contains("reject"), "  the file keeps its format - no count in it");
		check((AiLife.chapterRejected(restA) == null) && (AiLife.chapterRejected(restA) == null) && waiting(restA), "the count starts again after the fallback: two more - nothing leaves");
		AiLife.chapterAccepted();

		final List<AiChronicle.Event> b = queue("событие B", 3, 3);
		check((AiLife.chapterRejected(b) == null) && (AiLife.chapterRejected(b) == null) && waiting(b), "two rejected chapters ...");
		AiLife.chapterAccepted();
		check((AiLife.chapterRejected(b) == null) && (AiLife.chapterRejected(b) == null) && waiting(b), "  a written one between - two more rejected keep the events (the count began again)");
		check((AiLife.chapterRejected(b) != null) && gone(b) && waiting(restA), "the third rejection saves both events of a shorter selection");
		final List<AiChronicle.Chapter> latest = AiChronicle.lastChapters(1);
		check((AiLife.chapterRejected(b) == null) && (AiLife.chapterRejected(b) == null) && (AiLife.chapterRejected(b) == null) && AiChronicle.lastChapters(1).equals(latest) && waiting(restA), "events already saved - no duplicate chapter, other events stay");
		AiLife.chapterAccepted();
	}

	// ---------------------------------------------------------------- the wiring

	static String read(Path dir, String file) throws Exception
	{
		return Files.readString(dir.resolve(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** @return the text from {@code from} to the first {@code to} after it, or "" */
	static String part(String src, String from, String to)
	{
		final int start = src.indexOf(from);
		final int end = start < 0 ? -1 : src.indexOf(to, start);
		return end < 0 ? "" : src.substring(start, end);
	}

	/** Chance in the arguments of a sort / comparing call. */
	static final Pattern CHANCE_IN_SORT = Pattern.compile("(?:\\.sort\\(|\\.sorted\\(|[cC]omparing\\w*\\()[^;\\n]*(?:\\bnext(?:Double|Int|Boolean|Long|Float|Gaussian)\\(|Math\\.random|\\bRnd\\.)");

	static void wire(String src, String what, Predicate<String> rule, String from, String to)
	{
		check(rule.test(src), what);
		check(src.contains(from) && !rule.test(src.replace(from, to)), "  spoiled copy is caught");
	}

	static void wiring(Path dir) throws Exception
	{
		System.out.println("--- the wiring");
		final String manager = read(dir, "AiBotManager.java");
		final String life = read(dir, "AiLife.java");
		final String persona = read(dir, "AiPersona.java");
		final String talk = read(dir, "AiClanTalk.java");

		wire(manager, "AiBotManager.onCreatureDeath: the death of a bot goes with the name and the level of killerOf", s ->
		{
			final String body = part(s, "private void onCreatureDeath(", "\n\t}\n");
			return body.contains("killerOf(attacker, attacker.asPlayer(), target)") && body.contains("bot.onDeath(killer == null ? \"неизвестно кого\" : killer.getName(), killer == null ? 0 : killer.getLevel());");
		}, "killerOf(attacker, attacker.asPlayer(), target)", "attacker");
		check((manager.split("bot\\.onDeath\\(", -1).length == 2) && (manager.split("AiConflict\\.onKilled\\(", -1).length == 2) && (manager.split("AiFeud\\.onBotKilled\\(", -1).length == 2), "one death - one report of the death, one count of the conflict, one of the feud");

		wire(life, "AiLife.tick: the legends go by nextInTurn after the bot asked last", s ->
		{
			final String body = part(s, "// 4. Legends of long biographies.", "// 6. Two bots near");
			return body.contains("nextInTurn(names, _legendLast, _legendAt, i -> bots.get(i).getPersona().needsLegend())") && body.contains("_legendLast = names.get(next);") && body.contains("_legendAt = next;") && !body.contains("for (AiBot b : bots)");
		}, "_legendLast = names.get(next);", "");
		wire(life, "AiLife.legend: the chapters are asked with the limit and the same list goes to setLegend", s ->
		{
			final String body = part(s, "private static boolean legend(", "\n\t}\n");
			return body.contains("old = p.oldChapters(legendRoom(past.length()));") && body.contains("p.setLegend(legend, old)") && body.contains("legendPrompt(p.getName() + \" (\" + p.raceWord() + \")\", past, old)");
		}, "p.oldChapters(legendRoom(past.length()))", "p.chapters()");
		wire(life, "AiLife.legend: no answer or too short a one starts the pause", s -> part(s, "private static boolean legend(", "\n\t}\n").matches("(?s).*\\(legend == null\\) \\|\\| \\(legend\\.length\\(\\) <= 40\\)\\)\\s*\\{\\s*p\\.legendFailed\\(\\);.*return;.*setLegend.*"), "p.legendFailed();", "");
		wire(life, "AiLife.storyDue asks the same needsLegend - no turn is held for a bot in its pause", s -> part(s, "private static boolean storyDue(", "\n\t}\n").contains("(legend && p.needsLegend())"), "(legend && p.needsLegend())", "legend");
		wire(persona, "AiPersona.needsLegend: the pause counts", s -> part(s, "synchronized boolean needsLegend()", "\n\t}\n").contains("legendDue(_chapters.size(), _legendFailedAt, System.currentTimeMillis())"), "legendDue(_chapters.size(), _legendFailedAt,", "legendDue(_chapters.size(), 0,");
		wire(persona, "AiPersona: the pause is not in the file (the format is the same)", s -> !s.contains("root.put(\"legendFailed") && s.contains("root.put(\"legend\", _legend);") && s.contains("root.put(\"chapters\", new ArrayList<Object>(_chapters));"), "root.put(\"legend\", _legend);", "root.put(\"legend\", _legend);\n\t\troot.put(\"legendFailedAt\", _legendFailedAt);");
		final String chronicle = read(dir, "AiChronicle.java");
		final Predicate<String> titleOnly = s ->
		{
			final String body = part(s, "private static boolean chapter(", "\n\t}\n");
			return body.contains("user.append(lastChapterLine(last)).append('\\n');") && !body.contains("last.text(), 240") && !body.contains("начиналась так");
		};
		wire(life, "AiLife.chapter: the last chapter goes into the request by lastChapterLine - its title, no text", titleOnly, "user.append(lastChapterLine(last))", "user.append(last == null ? \"Пролог: \" + AiChronicle.sagaPrologue() : \"Прошлая глава «\" + last.title() + \"» начиналась так: \" + AiChronicle.cut(last.text(), 240))");
		final Predicate<String> rejectCount = s ->
		{
			final String body = part(s, "private static boolean chapter(", "\n\t}\n");
			final int rejected = body.indexOf("CHRONICLE chapter rejected (no hero named / a copy)");
			final int count = body.indexOf("final AiChronicle.Chapter fallback = chapterRejected(chosen);");
			final int accepted = body.indexOf("chapterAccepted();");
			final int added = body.indexOf("AiChronicle.addChapter(");
			final int released = body.lastIndexOf("finally");
			return (rejected > 0) && (count > rejected) && (accepted > count) && (added > accepted) && (released > added) && body.contains("chronicle chapter response unavailable") && body.contains("chronicle chapter response missing or short");
		};
		wire(life, "AiLife.chapter: a rejected chapter is counted with the events it was written from", rejectCount, "final AiChronicle.Chapter fallback = chapterRejected(chosen);", "final AiChronicle.Chapter fallback = null;");
		wire(life, "AiLife.chapter: a written chapter ends the count", rejectCount, "\t\t\t\tchapterAccepted();\n", "");
		wire(chronicle, "AiChronicle.addFallbackChapter: the fallback saves only events still pending through addChapter", s -> part(s, "static synchronized Chapter addFallbackChapter(", "\n\t}\n").contains("filter(PENDING::contains)") && part(s, "static synchronized Chapter addFallbackChapter(", "\n\t}\n").contains("addChapter(title, text, heroes, used, Map.of())"), "addChapter(title, text, heroes, used, Map.of())", "addChapter(title, text, heroes, chosen, Map.of())");
		check(!part(chronicle, "private static synchronized void save()", "\n\t}\n").isEmpty() && !chronicle.contains("root.put(\"reject") && !life.contains("root.put(\"reject"), "the count of rejected chapters is not in chronicle.json (its format is the same)");

		wire(talk, "AiClanTalk: no chance inside a comparator", s -> !CHANCE_IN_SORT.matcher(s).find() && (s.split("\\bsortByWeight\\(", -1).length == 4), "sortByWeight(bots, b ->", "bots.sort(Comparator.comparingDouble((AiBot b) ->");

		// The whole module: the same trick anywhere else.
		final List<String> found = new ArrayList<>();
		int files = 0;
		try (java.util.stream.Stream<Path> list = Files.list(dir))
		{
			for (Path file : list.filter(f -> f.toString().endsWith(".java")).sorted().toList())
			{
				files++;
				if (CHANCE_IN_SORT.matcher(read(dir, file.getFileName().toString())).find())
				{
					found.add(file.getFileName().toString());
				}
			}
		}
		check((files > 100) && found.isEmpty(), "no file of the module draws chance inside a sort: " + files + " files, found " + found);
	}
}
