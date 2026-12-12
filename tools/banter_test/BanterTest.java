/*
 * L2_Bot_Build - harness of the companions' banter (ADR-0038, section 3; owner quiz 09.12: "once in 3-6 minutes, the player's line is
 * more important"). The pure part of AiBanter / AiBanterTalk on its own clock: the schedule, the silence of the owner, who may speak, the
 * third speaker, the strict reading of the answer, the cancel by the owner's line, the quarrel by the tempers, the owner's request in
 * words, the memory limit of an ordinary bot, the prompt; and the family by the text of the sources (only AiBanter outside, <= 800 lines).
 * No server, no network, no model.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;

public class BanterTest
{
	private static int _checks;
	private static int _fails;

	private static void check(String what, boolean ok)
	{
		_checks++;
		if (!ok)
		{
			_fails++;
			System.out.println("FAIL: " + what);
		}
	}

	private static void same(String what, Object expected, Object actual)
	{
		final boolean ok = (expected == null) ? (actual == null) : expected.equals(actual);
		check(what + " (expected " + expected + ", got " + actual + ")", ok);
	}

	public static void main(String[] args)
	{
		try
		{
			schedule();
			silence();
			speakers();
			third();
			answers();
			cancel();
			quarrel();
			requests();
			memory();
			prompt();
			facade();
			family(args.length > 0 ? args[0] : null);
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			_fails++;
		}
		if (_fails == 0)
		{
			System.out.println("ALL OK, " + _checks);
			System.exit(0);
		}
		System.out.println("FAILED " + _fails + " of " + _checks);
		System.exit(1);
	}

	// ---------------------------------------------------------------- helpers

	private static AiBanterTalk.Member bot(String name, AiBanterTalk.Role role, int x, int y, double toOwner)
	{
		return new AiBanterTalk.Member(name, role, "спутник", "Характер: обычный.", false, -1, true, false, true, x, y, 0, toOwner);
	}

	private static AiBanterTalk.Member puppet(String name)
	{
		return new AiBanterTalk.Member(name, AiBanterTalk.Role.PUPPET, "оживлённый", "Нрав: свой.", false, -1, true, false, false, 0, 0, 0, 0);
	}

	private static AiBanterTalk.Member tempered(String name, double quarrel, boolean swear)
	{
		return new AiBanterTalk.Member(name, AiBanterTalk.Role.COMPANION, "спутник", "Нрав " + name + ".", swear, quarrel, true, false, true, 0, 0, 0, 100);
	}

	private static Map<String, Object> line(String who, String say)
	{
		final Map<String, Object> m = new HashMap<>();
		m.put("who", who);
		m.put("say", say);
		return m;
	}

	private static Object answer(List<Map<String, Object>> lines)
	{
		final Map<String, Object> m = new HashMap<>();
		m.put("lines", new ArrayList<Object>(lines));
		return m;
	}

	private static final List<String> NAMES = List.of("Claude", "Orard", "Gremlin");

	// ---------------------------------------------------------------- when

	private static void schedule()
	{
		final Random rnd = new Random(7);
		final long from = 1_000_000L;
		boolean inside = true;
		final Set<Long> seen = new HashSet<>();
		for (int i = 0; i < 1000; i++)
		{
			final long at = AiBanterTalk.nextAt(from, 3, 6, rnd);
			inside &= (at >= (from + (3 * 60_000L))) && (at <= (from + (6 * 60_000L)));
			seen.add(at);
		}
		check("schedule: the next banter always within [3, 6] minutes", inside);
		check("schedule: the times differ (" + seen.size() + " of 1000)", seen.size() > 900);
		same("schedule: max = 0 - never", Long.MAX_VALUE, AiBanterTalk.nextAt(from, 3, 0, rnd));
		same("schedule: min = max - exactly that", from + (5 * 60_000L), AiBanterTalk.nextAt(from, 5, 5, rnd));
		final long swapped = AiBanterTalk.nextAt(from, 9, 4, rnd);
		check("schedule: min above max - not later than max", swapped <= (from + (4 * 60_000L)));
		boolean pauses = true;
		for (int i = 0; i < 500; i++)
		{
			final long p = AiBanterTalk.pause(rnd);
			pauses &= (p >= 5_000L) && (p <= 10_000L);
		}
		check("schedule: the pause between lines within [5, 10] s", pauses);
	}

	private static void silence()
	{
		check("silence: never spoke - quiet", AiBanterTalk.quiet(AiBanterTalk.NONE, 0));
		check("silence: spoke 59 s ago - not quiet", !AiBanterTalk.quiet(100_000L, 159_000L));
		check("silence: spoke 60 s ago - quiet", AiBanterTalk.quiet(100_000L, 160_000L));
		final AiBanter.Run run = new AiBanter.Run("Owner", 0, 3, 3, new Random(1));
		check("silence: not due before the time", !run.due(179_000L));
		check("silence: due at the time, the owner never spoke", run.due(180_000L));
		run.heard(150_000L);
		check("silence: the owner spoke 30 s before - not due", !run.due(180_000L));
		check("silence: the owner silent 60 s - due", run.due(210_000L));
		final AiBanter.Run off = new AiBanter.Run("Owner", 0, 3, 0, new Random(1));
		check("silence: max = 0 - never due", !off.due(Long.MAX_VALUE - 1));
	}

	// ---------------------------------------------------------------- who

	private static void speakers()
	{
		final AiBanterTalk.Member a = bot("Claude", AiBanterTalk.Role.COMPANION, 0, 0, 100);
		final AiBanterTalk.Member b = bot("Orard", AiBanterTalk.Role.COMPANION, 300, 0, 200);
		same("speakers: one companion - fewer than two", 1, AiBanterTalk.speakers(List.of(a), null).size());
		same("speakers: two near - two", 2, AiBanterTalk.speakers(List.of(a, b), null).size());
		final AiBanterTalk.Member fighting = new AiBanterTalk.Member("Orard", AiBanterTalk.Role.COMPANION, "", "", false, -1, true, true, true, 300, 0, 0, 200);
		same("speakers: in a fight - out", 1, AiBanterTalk.speakers(List.of(a, fighting), null).size());
		final AiBanterTalk.Member dead = new AiBanterTalk.Member("Orard", AiBanterTalk.Role.COMPANION, "", "", false, -1, false, false, true, 300, 0, 0, 200);
		same("speakers: dead - out", 1, AiBanterTalk.speakers(List.of(a, dead), null).size());
		same("speakers: farther than 900 from the owner - out", 1, AiBanterTalk.speakers(List.of(a, bot("Orard", AiBanterTalk.Role.COMPANION, 300, 0, 950)), null).size());
		same("speakers: farther than 900 from each other - out", 1, AiBanterTalk.speakers(List.of(a, bot("Orard", AiBanterTalk.Role.COMPANION, 1000, 0, 500)), null).size());
		same("speakers: an animated one (no position) counts", 2, AiBanterTalk.speakers(List.of(a, puppet("Gremlin")), null).size());
		same("speakers: a third near all joins", 3, AiBanterTalk.speakers(List.of(a, b), bot("Passer", AiBanterTalk.Role.BOT, 100, 100, 150)).size());
		same("speakers: a third far from one of them stays out", 2, AiBanterTalk.speakers(List.of(a, b), bot("Passer", AiBanterTalk.Role.BOT, -700, 0, 500)).size());
		same("speakers: one companion and a third - two", 2, AiBanterTalk.speakers(List.of(a), bot("Passer", AiBanterTalk.Role.BOT, 100, 100, 150)).size());
		same("speakers: a third alone is nobody", 0, AiBanterTalk.speakers(List.of(), bot("Passer", AiBanterTalk.Role.BOT, 100, 100, 150)).size());
		final List<AiBanterTalk.Member> was = List.of(a, b);
		same("broken: all there - nobody", null, AiBanterTalk.broken(was, was, 1500, List.of("Claude", "Orard")));
		same("broken: released - its name", "Orard", AiBanterTalk.broken(was, was, 1500, List.of("Claude")));
		same("broken: in a fight - its name", "Orard", AiBanterTalk.broken(was, List.of(a, fighting), 1500, List.of("Claude", "Orard")));
		same("broken: gone from the world - its name", "Orard", AiBanterTalk.broken(was, List.of(a), 1500, List.of("Claude", "Orard")));
		same("broken: farther than 1500 from the owner - its name", "Orard", AiBanterTalk.broken(was, List.of(a, bot("Orard", AiBanterTalk.Role.COMPANION, 300, 0, 1600)), 1500, List.of("Claude", "Orard")));
	}

	private static void third()
	{
		final Random rnd = new Random(3);
		int since = AiBanterTalk.THIRD_EVERY - 1;
		int count = 0;
		int last = -10;
		boolean spaced = true;
		for (int i = 0; i < 300; i++)
		{
			if (AiBanterTalk.thirdDue(since, rnd))
			{
				count++;
				spaced &= (i - last) >= AiBanterTalk.THIRD_EVERY;
				last = i;
				since = 0;
			}
			else
			{
				since++;
			}
		}
		check("third: at most a third of 300 banters (" + count + ")", count <= 100);
		check("third: it does join sometimes (" + count + ")", count > 30);
		check("third: never twice within three banters", spaced);
	}

	// ---------------------------------------------------------------- the answer

	private static void answers()
	{
		final List<AiBanterTalk.Line> two = AiBanterTalk.parse(answer(List.of(line("Claude", "Тихо тут."), line("orard", "Слишком тихо."))), NAMES);
		same("answer: two good lines", 2, two.size());
		same("answer: the name as given in the list", "Orard", two.get(1).who());
		same("answer: a stranger's line dropped - fewer than two - none", 0, AiBanterTalk.parse(answer(List.of(line("Claude", "Тихо."), line("Stranger", "Кто тут?"))), NAMES).size());
		same("answer: an empty line dropped", 2, AiBanterTalk.parse(answer(List.of(line("Claude", "Тихо."), line("Orard", "   "), line("Gremlin", "Ага."))), NAMES).size());
		same("answer: one line - no banter", 0, AiBanterTalk.parse(answer(List.of(line("Claude", "Тихо."))), NAMES).size());
		same("answer: no answer of the model - none", 0, AiBanterTalk.parse(null, NAMES).size());
		final String longSay = "Слово ".repeat(40);
		final List<AiBanterTalk.Line> cut = AiBanterTalk.parse(answer(List.of(line("Claude", longSay), line("Orard", "Короче."))), NAMES);
		check("answer: a long line cut to 120", (cut.size() == 2) && (cut.get(0).say().length() <= AiBanterTalk.LINE_MAX) && cut.get(0).say().endsWith("…"));
		final List<Map<String, Object>> five = new ArrayList<>();
		for (int i = 0; i < 5; i++)
		{
			five.add(line(NAMES.get(i % 3), "Реплика " + i));
		}
		same("answer: five lines - four", 4, AiBanterTalk.parse(answer(five), NAMES).size());
		same("answer: \"Name:\" before the line and quotes are dropped", "Ну и денёк.", AiBanterTalk.parse(answer(List.of(line("Claude", "Claude: «Ну и денёк.»"), line("Orard", "Да."))), NAMES).get(0).say());
	}

	private static void cancel()
	{
		final List<AiBanterTalk.Line> three = List.of(new AiBanterTalk.Line("Claude", "Раз."), new AiBanterTalk.Line("Orard", "Два."), new AiBanterTalk.Line("Claude", "Три."));
		final Random rnd = new Random(5);
		AiBanter.Run run = new AiBanter.Run("Owner", 0, 3, 6, rnd);
		int gen = run.begin(1_000L, false);
		check("cancel: the owner speaks while the model writes - dropped", run.heard(2_000L));
		check("cancel: the answer after his line is thrown away", !run.answer(gen, 5_000L, three));
		check("cancel: nothing left to say", run.take(10_000L, rnd) == null);
		check("cancel: fresh - his line after the request is not fresh", !AiBanterTalk.fresh(1_000L, 2_000L, false));
		check("cancel: fresh - his line before the request is", AiBanterTalk.fresh(3_000L, 2_000L, false));

		run = new AiBanter.Run("Owner", 0, 3, 6, rnd);
		gen = run.begin(1_000L, false);
		check("cancel: an answer without his line is taken", run.answer(gen, 3_000L, three));
		check("cancel: the first line at once", run.take(3_000L, rnd) != null);
		check("cancel: the next line not before 5 s", run.take(7_000L, rnd) == null);
		check("cancel: the next line after 10 s", run.take(13_001L, rnd) != null);
		check("cancel: the owner speaks in the middle - the rest dropped", run.heard(14_000L) && (run.left() == 0));
		check("cancel: nothing said after his line", run.take(60_000L, rnd) == null);

		run = new AiBanter.Run("Owner", 0, 3, 6, rnd);
		gen = run.begin(1_000L, true);
		check("cancel: his own request - his line right after it does not drop it", !run.heard(1_500L));
		check("cancel: the answer to his request is taken", run.answer(gen, 4_000L, three));
		check("cancel: his next line drops the banter he asked for", run.heard(20_000L));

		run = new AiBanter.Run("Owner", 0, 3, 6, rnd);
		gen = run.begin(1_000L, false);
		run.expire(1_000L + AiBanterTalk.ANSWER_WAIT_MS + 1);
		check("cancel: an answer waited too long is given up", !run.busy() && !run.answer(gen, 200_000L, three));
		gen = run.begin(300_000L, false);
		run.abandon(gen);
		check("cancel: the model refused - nothing waits", !run.busy());
		gen = run.begin(400_000L, false);
		check("cancel: two good lines are needed", !run.answer(gen, 401_000L, List.of(new AiBanterTalk.Line("Claude", "Раз."))));
	}

	// ---------------------------------------------------------------- what

	private static void quarrel()
	{
		final List<AiBanterTalk.Member> hot = List.of(tempered("A", 0.9, true), tempered("B", 0.8, true));
		final List<AiBanterTalk.Member> calm = List.of(tempered("A", 0.05, false), tempered("B", 0.1, false));
		final Random rnd = new Random(11);
		int hotCount = 0;
		int calmCount = 0;
		for (int i = 0; i < 1000; i++)
		{
			hotCount += AiBanterTalk.quarrels(hot, rnd) ? 1 : 0;
			calmCount += AiBanterTalk.quarrels(calm, rnd) ? 1 : 0;
		}
		check("quarrel: high quarrel quarrels more (" + hotCount + " vs " + calmCount + " of 1000)", hotCount > (calmCount * 3));
		check("quarrel: high quarrel is not always a quarrel (" + hotCount + ")", hotCount < 900);
		same("quarrel: no temper - the base chance", AiBanterTalk.QUARREL_NO_TEMPER, AiBanterTalk.quarrelChance(List.of(bot("A", AiBanterTalk.Role.COMPANION, 0, 0, 0), bot("B", AiBanterTalk.Role.BOT, 0, 0, 0))));
		final AiBanterTalk.Facts few = new AiBanterTalk.Facts("Dragon Valley", null, "Owner, Paladin 40", null, "");
		same("topics: without a fight, a miracle and lore", List.of(AiBanterTalk.Topic.PLACE, AiBanterTalk.Topic.OWNER, AiBanterTalk.Topic.EACH_OTHER), AiBanterTalk.topics(few));
		final AiBanterTalk.Facts all = new AiBanterTalk.Facts("Dragon Valley", "Claude: Drake x3", "Owner", "подняла мёртвого", "Гиран — город");
		same("topics: every fact - six", 6, AiBanterTalk.topics(all).size());
		check("topics: the miracle goes into the text", AiBanterTalk.topicText(AiBanterTalk.Topic.MIRACLE, all, null).contains("подняла мёртвого"));
		check("topics: the owner's topic goes into the text", AiBanterTalk.topicText(AiBanterTalk.Topic.ASKED, all, "драконы").contains("драконы"));
		final Map<String, Object> lore = new HashMap<>();
		final Map<String, Object> place = new HashMap<>();
		place.put("name", "Гиран");
		place.put("note", "торговый город");
		lore.put("places", List.of(place));
		same("lore: a fact of the canon", "Гиран — торговый город", AiBanterTalk.loreFact(lore, rnd));
		same("lore: no canon - empty", "", AiBanterTalk.loreFact(null, rnd));
	}

	private static void requests()
	{
		final List<String> names = List.of("Claude", "Orard", "Queen Ant");
		AiBanterTalk.Ask a = AiBanterTalk.ask("Поговорите между собой", names);
		check("request: «поговорите между собой» - a talk without a topic", (a != null) && (a.tone() == AiBanterTalk.Tone.TALK) && (a.topic() == null));
		a = AiBanterTalk.ask("обсудите погоду в Гиране", names);
		check("request: «обсудите <тема>» - the topic", (a != null) && "погоду в Гиране".equals(a.topic()));
		a = AiBanterTalk.ask("Поругайтесь!", names);
		check("request: «поругайтесь» - a quarrel", (a != null) && (a.tone() == AiBanterTalk.Tone.QUARREL));
		a = AiBanterTalk.ask("поспорьте о драконах", names);
		check("request: «поспорьте о драконах» - a quarrel about dragons", (a != null) && (a.tone() == AiBanterTalk.Tone.QUARREL) && "драконах".equals(a.topic()));
		a = AiBanterTalk.ask("поболтайте", names);
		check("request: «поболтайте»", (a != null) && (a.tone() == AiBanterTalk.Tone.TALK));
		a = AiBanterTalk.ask("побеседуйте", names);
		check("request: «побеседуйте»", a != null);
		a = AiBanterTalk.ask("pogovorite mezhdu soboj", names);
		check("request: translit «pogovorite mezhdu soboj»", (a != null) && (a.topic() == null));
		a = AiBanterTalk.ask("porugajtes", names);
		check("request: translit «porugajtes» - a quarrel", (a != null) && (a.tone() == AiBanterTalk.Tone.QUARREL));
		a = AiBanterTalk.ask("obsudite drakonov", names);
		check("request: translit «obsudite drakonov» - the topic", (a != null) && "drakonov".equals(a.topic()));
		a = AiBanterTalk.ask("pospor'te", names);
		check("request: translit «pospor'te»", (a != null) && (a.tone() == AiBanterTalk.Tone.QUARREL));
		a = AiBanterTalk.ask("Claude, поговори с Orard о погоде", names);
		check("request: «Claude, поговори с Orard о погоде» - the partner Orard, the topic", (a != null) && "Orard".equals(a.named()) && "погоде".equals(a.topic()));
		a = AiBanterTalk.ask("Orard, поговори с ней о драконах", names);
		check("request: an address and no partner name - the addressed one, the topic", (a != null) && "Orard".equals(a.named()) && "ней о драконах".equals(a.topic()));
		a = AiBanterTalk.ask("поговори с Queen Ant", names);
		check("request: a name of two words", (a != null) && "Queen Ant".equals(a.named()) && (a.topic() == null));
		a = AiBanterTalk.ask("pogovori s Orard", names);
		check("request: translit «pogovori s Orard»", (a != null) && "Orard".equals(a.named()));
		check("request: «не обсуждайте» - no", AiBanterTalk.ask("не обсуждайте", names) == null);
		check("request: «не ругайтесь, не спорьте» - no", AiBanterTalk.ask("не поругайтесь и не поспорьте", names) == null);
		check("request: «ne porugajtes» - no", AiBanterTalk.ask("ne porugajtes", names) == null);
		check("request: «поговорим позже?» - no (he talks with them himself)", AiBanterTalk.ask("поговорим позже?", names) == null);
		check("request: «давайте поговорим» - no", AiBanterTalk.ask("давайте поговорим", names) == null);
		check("request: «хочу поговорить с Orard» - no (the infinitive)", AiBanterTalk.ask("хочу поговорить с Orard", names) == null);
		check("request: «поговори со мной» - no (no name: a talk with him)", AiBanterTalk.ask("поговори со мной", names) == null);
		check("request: «обсудим это» - no", AiBanterTalk.ask("обсудим это", names) == null);
		check("request: a plain line - no", AiBanterTalk.ask("как дела, Claude?", names) == null);
		same("tone of an act's topic: a quarrel word", AiBanterTalk.Tone.QUARREL, AiBanterTalk.toneOf("поругаться о деньгах"));
		same("tone of an act's topic: plain", AiBanterTalk.Tone.TALK, AiBanterTalk.toneOf("о погоде"));
	}

	private static void memory()
	{
		final Map<String, Long> marks = new HashMap<>();
		check("memory: the first banter - remembered", AiBanterTalk.memoryDue(marks, "Passer", 0));
		check("memory: 29 min later - not", !AiBanterTalk.memoryDue(marks, "passer", 29 * 60_000L));
		check("memory: another bot - its own limit", AiBanterTalk.memoryDue(marks, "Other", 29 * 60_000L));
		check("memory: 30 min later - remembered", AiBanterTalk.memoryDue(marks, "Passer", 30 * 60_000L));
		final String line = AiBanterTalk.memoryLine("Болтал", "Owner", List.of(bot("Claude", AiBanterTalk.Role.COMPANION, 0, 0, 0), bot("Passer", AiBanterTalk.Role.BOT, 0, 0, 0)), "Passer", "место");
		check("memory: the line names the others, not himself (" + line + ")", line.contains("Claude") && !line.contains("Passer") && line.contains("место"));
	}

	private static void prompt()
	{
		final List<AiBanterTalk.Member> who = List.of(tempered("Rude", 0.8, true), tempered("Kind", 0.05, false), puppet("Gremlin"));
		final String system = AiBanterTalk.system("Owner", who);
		for (AiBanterTalk.Member m : who)
		{
			String card = null;
			for (String row : system.split("\n"))
			{
				if (row.startsWith("— " + m.name() + ":"))
				{
					card = row;
				}
			}
			check("prompt: the card of " + m.name(), (card != null) && card.contains(m.card()));
			check("prompt: swearing of " + m.name() + " only if allowed", (card != null) && (card.contains("Мат: можно") == m.swear()) && (card.contains("Мат: нельзя") != m.swear()));
		}
		check("prompt: the rule of swearing by the card", system.contains("«Мат: можно»"));
		check("prompt: the owner's name at most once", system.contains("по имени — не больше одного раза"));
		check("prompt: the names of who", system.contains("Rude, Kind, Gremlin"));
		check("prompt: the tone of a quarrel", AiBanterTalk.user("место", AiBanterTalk.Tone.QUARREL).contains("ссора"));
		final String schema = AiBanterTalk.schema(List.of("Rude", "Kind"));
		check("schema: the names as an enum, 2-4 lines, 120 characters", schema.contains("\"enum\":[\"Rude\",\"Kind\"]") && schema.contains("\"minItems\":2") && schema.contains("\"maxItems\":4") && schema.contains("\"maxLength\":120"));
	}

	private static void facade()
	{
		AiBanter.reset();
		check("facade: on by default 3-6", AiBanter.statusJson().startsWith("{\"enabled\":true,\"min\":3,\"max\":6"));
		AiBanter.heard("Owner");
		check("facade: an owner heard is on the page", AiBanter.statusJson().contains("\"owner\":\"Owner\""));
		AiBanter.setMinutes(3, 0);
		check("facade: max = 0 - off, next -1", AiBanter.statusJson().contains("\"enabled\":false") && AiBanter.statusJson().contains("\"next\":-1"));
		AiBanter.setMinutes(3, 6);
		AiBanter.reset();
		same("witness: no miracle for an unknown owner", null, AiWitness.lastMiracle("Nobody", 60_000L));
		same("witness: no owner - none", null, AiWitness.lastMiracle(null, 60_000L));
	}

	// ---------------------------------------------------------------- the family by the text of the sources

	private static void family(String srcDir)
	{
		if (srcDir == null)
		{
			check("family: the source folder is given (argument)", false);
			return;
		}
		final List<Path> files = new ArrayList<>();
		try (Stream<Path> s = Files.list(Paths.get(srcDir)))
		{
			s.filter(p -> p.getFileName().toString().endsWith(".java")).forEach(files::add);
		}
		catch (IOException e)
		{
			check("family: the sources are read (" + e + ")", false);
			return;
		}
		int family = 0;
		for (Path p : files)
		{
			final String name = p.getFileName().toString();
			final String text;
			try
			{
				text = Files.readString(p, StandardCharsets.UTF_8);
			}
			catch (IOException e)
			{
				check("family: " + name + " is read", false);
				continue;
			}
			if (name.startsWith("AiBanter"))
			{
				family++;
				final int lines = text.split("\r?\n", -1).length;
				check("family: " + name + " <= 800 lines (" + lines + ")", lines <= 800);
				if (!name.equals("AiBanter.java") && !name.equals("AiBanterTalk.java"))
				{
					check("family: an unknown file " + name, false);
				}
				continue;
			}
			check("family: outside AiBanter*.java no AiBanterTalk (" + name + ")", !text.contains("AiBanterTalk"));
		}
		same("family: two files", 2, family);
		try
		{
			final String talk = Files.readString(Paths.get(srcDir, "AiBanterTalk.java"), StandardCharsets.UTF_8);
			check("family: AiBanterTalk calls no core (no org.l2jmobius imports besides the package)", !talk.contains("import org.l2jmobius"));
		}
		catch (IOException e)
		{
			check("family: AiBanterTalk.java is read", false);
		}
		try
		{
			// ADR-0038: a companion waiting for the owner's "да / нет" stops the banter of its own accord only; the owner's request goes on.
			final String facade = Files.readString(Paths.get(srcDir, "AiBanter.java"), StandardCharsets.UTF_8);
			final int tick = facade.indexOf("private static void tickOwner(");
			final int due = facade.indexOf("!run.due(now)", tick);
			final int asking = facade.indexOf("AiCompanion.asking(", tick);
			final int own = facade.indexOf("launch(owner, run, who, null,", tick);
			check("asking: tickOwner checks AiCompanion.asking with the due time, before the banter of its own accord", (tick > 0) && (due > tick) && (asking > due) && (own > asking) && (facade.substring(due, asking).indexOf('{') < 0));
			final int ask = facade.indexOf("launch(owner, run, who, ask, false, now);", tick);
			check("asking: the owner's request waiting (retried in the tick) comes before the check - not stopped by it", (ask > tick) && (ask < asking));
			final int req = facade.indexOf("static boolean request(Player owner, String text)");
			check("asking: the owner's own request is not stopped by a waiting answer", (req > 0) && !facade.substring(req, facade.indexOf("\n\t}", req)).contains("asking("));
			check("asking: one check in the family", facade.split("AiCompanion\\.asking\\(", -1).length == 2);
		}
		catch (IOException e)
		{
			check("asking: AiBanter.java is read", false);
		}
	}
}
