/*
 * L2_Bot_Build - harness of the companion's witnesses and elders (09.12, ADR-0037 section 10).
 * AiWitness: who is a witness (300, not on service, not herself, online), the limits on a fake clock (memory 10 min per witness, a line
 * 5 min in the world and 30 min per witness, a rumor 30 min in the world, nothing without a witness), the texts of the memory, the rumor
 * and the instruction. AiWeb elders: eldersQuery on many lines, names out of the query, the 10-minute cache of at most 50 answers, the
 * waiting lines never twice in a row. No server, no network, no model.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

public class WitnessTest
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
			witnesses();
			limits();
			texts();
			queries();
			names();
			cache();
			waits();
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

	private static AiWitness.Seen seen(String name, double distance)
	{
		return new AiWitness.Seen(name, true, false, distance);
	}

	// ---------------------------------------------------------------- witnesses

	private static void witnesses()
	{
		final List<AiWitness.Seen> around = List.of(seen("Near", 120), seen("Edge", 300), seen("Far", 300.5), seen("Farther", 2000), new AiWitness.Seen("Servant", true, true, 50), new AiWitness.Seen("Gone", false, false, 10), seen("claude", 0));
		final List<String> w = AiWitness.witnesses("Claude", around);
		same("witnesses: near and at 300 only", List.of("Near", "Edge"), w);
		check("witnesses: farther than 300 is not a witness", !w.contains("Far") && !w.contains("Farther"));
		check("witnesses: a companion on service is not a witness", !w.contains("Servant"));
		check("witnesses: an offline bot is not a witness", !w.contains("Gone"));
		check("witnesses: the companion herself (any case) is not a witness", !w.contains("claude"));
		check("witnesses: nobody around - empty", AiWitness.witnesses("Claude", List.of()).isEmpty());
		AiWitness.onPower(null, null, "подняла мёртвого");
		AiWitness.onPower(null, null, null);
		check("onPower: no actor - no exception", true);
	}

	// ---------------------------------------------------------------- limits on a fake clock

	private static void limits()
	{
		final long min = 60_000L;
		final long t0 = 1_000_000_000L;
		final Random rnd = new Random(7);
		final List<AiWitness.Seen> two = List.of(seen("Orard", 100), seen("Belka", 200), seen("Far", 900));
		final List<AiWitness.Seen> far = List.of(seen("Far", 900), new AiWitness.Seen("Servant", true, true, 10));
		final long[] now =
		{
			t0
		};
		AiWitness.setClock(() -> now[0]);
		AiWitness.reset();

		// No witness: nothing at all, and the limits are not spent.
		AiWitness.Plan p = AiWitness.plan("Claude", far, now[0], rnd);
		check("no witness: no witnesses", p.witnesses().isEmpty());
		check("no witness: nobody remembers", p.remember().isEmpty());
		same("no witness: no line", null, p.speaker());
		same("no witness: no rumor", null, p.teller());

		// t0: both remember, one speaks, the rumor is told by the speaker.
		p = AiWitness.plan("Claude", two, now[0], rnd);
		same("t0: witnesses", List.of("Orard", "Belka"), p.witnesses());
		same("t0: both remember", List.of("Orard", "Belka"), p.remember());
		check("t0: a witness speaks", (p.speaker() != null) && p.witnesses().contains(p.speaker()));
		check("t0: a witness tells the rumor (the speaker)", (p.teller() != null) && p.teller().equals(p.speaker()));
		check("t0: the far bot is not in the rumor", !"Far".equals(p.teller()));
		final String first = p.speaker();
		final String other = first.equals("Orard") ? "Belka" : "Orard";

		// t0 + 1 min: everything limited.
		now[0] = t0 + min;
		p = AiWitness.plan("Claude", two, now[0], rnd);
		check("t0+1: nobody remembers again (10 min per witness)", p.remember().isEmpty());
		same("t0+1: no line (5 min in the world)", null, p.speaker());
		same("t0+1: no rumor (30 min in the world)", null, p.teller());

		// t0 + 4:59: the world line still waits.
		p = AiWitness.plan("Claude", two, t0 + (5 * min) - 1, rnd);
		same("t0+4:59: no line yet", null, p.speaker());

		// t0 + 5 min: the world allows a line, the first speaker waits 30 min - the other one speaks.
		p = AiWitness.plan("Claude", two, t0 + (5 * min), rnd);
		same("t0+5: the other witness speaks", other, p.speaker());
		check("t0+5: nobody remembers yet", p.remember().isEmpty());
		same("t0+5: no rumor", null, p.teller());

		// t0 + 9:59: memory still limited.
		p = AiWitness.plan("Claude", two, t0 + (10 * min) - 1, rnd);
		check("t0+9:59: memory still limited", p.remember().isEmpty());

		// t0 + 10 min: both remember again; the world allows a line, but both spoke within 30 min.
		p = AiWitness.plan("Claude", two, t0 + (10 * min), rnd);
		same("t0+10: both remember again", List.of("Orard", "Belka"), p.remember());
		same("t0+10: both spoke within 30 min - no line", null, p.speaker());
		same("t0+10: no rumor", null, p.teller());

		// t0 + 29:59: no rumor yet.
		p = AiWitness.plan("Claude", two, t0 + (30 * min) - 1, rnd);
		same("t0+29:59: no rumor yet", null, p.teller());
		same("t0+29:59: the first speaker still waits", null, p.speaker());

		// t0 + 30 min: the first speaker may speak again, the rumor goes.
		p = AiWitness.plan("Claude", two, t0 + (30 * min), rnd);
		same("t0+30: the first speaker again", first, p.speaker());
		check("t0+30: a rumor again", p.teller() != null);

		// A new witness (never spoke) at t0 + 32: the world line waits for 5 min after t0+30.
		final List<AiWitness.Seen> three = List.of(seen("Orard", 100), seen("Belka", 200), seen("Newcomer", 250));
		p = AiWitness.plan("Claude", three, t0 + (32 * min), rnd);
		same("t0+32: world line limit holds for a new witness", null, p.speaker());
		same("t0+32: the new witness remembers (own 10 min)", List.of("Newcomer"), p.remember());

		// The rumor needs a witness: after 30 min with nobody near - no rumor; then a witness - rumor.
		AiWitness.reset();
		p = AiWitness.plan("Claude", far, t0, rnd);
		same("reset, nobody: no rumor", null, p.teller());
		p = AiWitness.plan("Claude", two, t0 + 1, rnd);
		check("then a witness: the rumor (limit not spent by nobody)", p.teller() != null);
	}

	// ---------------------------------------------------------------- texts

	private static void texts()
	{
		same("memory line", "Видел своими глазами: Claude по слову Vasya — подняла мёртвого.", AiWitness.memoryLine("Claude", "Vasya", "подняла мёртвого."));
		same("memory line without end punctuation", "Видел своими глазами: Claude по слову Vasya — призвала грозу.", AiWitness.memoryLine("Claude", "Vasya", "призвала грозу"));
		same("rumor line", "Orard рассказывает: Claude подняла мёртвого по слову Vasya", AiWitness.rumorLine("Orard", "Claude", "Vasya", "подняла мёртвого!"));
		final String ins = AiWitness.instruction("Claude", "Vasya", "подняла мёртвого");
		check("instruction: the miracle", ins.startsWith("Ты только что своими глазами видел чудо: Claude по слову Vasya — подняла мёртвого."));
		check("instruction: the manner", ins.endsWith("Одна короткая реплика по своему характеру — удивление, страх, зависть, шутка; не пересказывай дословно."));
		same("radius", 300, AiWitness.RADIUS);
		same("rumor weight", 2, AiWitness.RUMOR_WEIGHT);
	}

	// ---------------------------------------------------------------- elders: the question

	private static void query(String line, String expected)
	{
		same("eldersQuery \"" + line + "\"", expected, AiWeb.eldersQuery(line));
	}

	private static void queries()
	{
		query("а что говорят старейшины про Антараса?", "Антараса");
		query("спроси старейшин об осаде Гирана", "осаде Гирана");
		query("Старейшины, что известно о Баюме?", "Баюме");
		query("узнай у старейшин насчёт Валакаса", "Валакаса");
		query("узнай у старейшин насчет Валакаса", "Валакаса");
		query("СТАРЕЙШИНЫ ПРО КРЕПОСТЬ", "КРЕПОСТЬ");
		query("что говорят старейшины Гирана об Антарасе", "Антарасе");
		query("старейшин спросить бы про рейд на Закена", "рейд на Закена");
		query("Антарас — что говорят старейшины?", "Антарас");
		query("а старейшины Закен", "Закен");
		query("спроси у старейшин Фринтеза", "Фринтеза");
		query("sprosi stareishin pro Antharas", "Antharas");
		query("chto govoryat stareyshiny o Zaken?", "Zaken");
		query("starejshiny ob osade Aden", "osade Aden");
		query("uznaj u starejshin Baium", "Baium");
		query("ask the elders about Antharas", "Antharas");
		query("what do the elders say about Baium?", "Baium");
		query("спроси старейшин", null);
		query("а что говорят старейшины?", null);
		query("что говорят старейшины о", null);
		query("старейшины?", null);
		query("привет, как дела?", null);
		query("пойдём бить Антараса", null);
		query("расскажи про Антараса", null);
		query("", null);
		query("   ", null);
		query(null, null);
	}

	private static void names()
	{
		same("names: the companion's name out", "Антараса", AiWeb.stripNames("Claude Антараса", List.of("Vasya", "Claude")));
		same("names: the owner's name with a comma out", "осаде Гирана", AiWeb.stripNames("Vasya, осаде Гирана", List.of("Vasya", "Claude")));
		same("names: only a name - not a question", null, AiWeb.stripNames("Claude?", List.of("Vasya", "Claude")));
		same("names: no name - as is", "Антараса", AiWeb.stripNames("Антараса", List.of("Vasya", "Claude")));
		same("names: null query", null, AiWeb.stripNames(null, List.of("Vasya")));
		same("elders key: case, ё and punctuation", AiWeb.eldersKey("антараса"), AiWeb.eldersKey("Антараса?"));
		same("elders key: ё = е", "еж", AiWeb.eldersKey("Ёж"));
		check("found: results", AiWeb.found("- Antharas: a dragon (l2wiki.com)"));
		check("found: nothing found is not found", !AiWeb.found("в интернете ничего не нашлось"));
		check("found: unavailable is not found", !AiWeb.found("интернет сейчас недоступен (IOException)"));
		check("found: off is not found", !AiWeb.found("поиск в интернете выключен (agent.ini WebSearch)"));
		check("found: null", !AiWeb.found(null));
	}

	// ---------------------------------------------------------------- elders: the cache

	private static void cache()
	{
		final long min = 60_000L;
		final long t = 5_000_000L;
		same("cache: 10 minutes", 10 * min, AiWeb.ELDERS_CACHE_MS);
		same("cache: 50 answers", 50, AiWeb.ELDERS_CACHE_MAX);
		AiWeb.ElderCache c = new AiWeb.ElderCache(AiWeb.ELDERS_CACHE_MS, AiWeb.ELDERS_CACHE_MAX);
		c.put("антараса", "- A", t);
		same("cache: fresh answer", "- A", c.get("антараса", t + (10 * min) - 1));
		same("cache: expired after 10 min", null, c.get("антараса", t + (10 * min)));
		same("cache: the expired one is gone", 0, c.size());
		same("cache: unknown key", null, c.get("баюм", t));

		c = new AiWeb.ElderCache(AiWeb.ELDERS_CACHE_MS, AiWeb.ELDERS_CACHE_MAX);
		for (int i = 0; i < 50; i++)
		{
			c.put("q" + i, "- " + i, t + i);
		}
		same("cache: 50 kept", 50, c.size());
		c.put("q0", "- 0 again", t + 60);
		same("cache: refreshing a key does not grow it", 50, c.size());
		same("cache: refreshing keeps the others", "- 1", c.get("q1", t + 61));
		c.put("q50", "- 50", t + 62);
		same("cache: never more than 50", 50, c.size());
		same("cache: the oldest went out", null, c.get("q1", t + 63));
		same("cache: the refreshed one stayed", "- 0 again", c.get("q0", t + 63));
		same("cache: the newest is in", "- 50", c.get("q50", t + 63));
		for (int i = 51; i < 200; i++)
		{
			c.put("q" + i, "- " + i, t + 100 + i);
		}
		same("cache: 200 puts - still 50", 50, c.size());
		c.put("late", "- late", t + (10 * min) + 1000);
		same("cache: a late put drops the expired ones", 1, c.size());
	}

	// ---------------------------------------------------------------- elders: waiting lines

	private static void waits()
	{
		same("waits: six lines", 6, AiWeb.ELDERS_WAIT.size());
		same("waits: six different lines", 6, new HashSet<>(AiWeb.ELDERS_WAIT).size());
		final Random rnd = new Random(11);
		final Set<Integer> used = new HashSet<>();
		final List<Integer> repeats = new ArrayList<>();
		int last = -1;
		for (int i = 0; i < 10_000; i++)
		{
			final int next = AiWeb.nextWait(last, rnd);
			if ((next < 0) || (next >= 6) || (next == last))
			{
				repeats.add(next);
			}
			used.add(next);
			last = next;
		}
		check("waits: never the same twice in a row, in range (10 000 draws), bad " + repeats.size(), repeats.isEmpty());
		same("waits: every line is used", 6, used.size());
		check("waits: a broken last index - any line", (AiWeb.nextWait(17, rnd) >= 0) && (AiWeb.nextWait(-1, rnd) < 6));
		check("waits: busy line", AiWeb.ELDERS_BUSY.equals("Погоди, ещё первый ответ несу."));
		check("waits: off line", AiWeb.ELDERS_OFF.equals("Старейшины сегодня молчат."));
		check("waits: shrug line", AiWeb.ELDERS_SHRUG.equals("Старейшины развели руками."));
	}
}
