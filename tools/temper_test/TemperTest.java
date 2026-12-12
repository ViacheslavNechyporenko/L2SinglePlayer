/*
 * L2_Bot_Build - harness of the companion tempers (09.12, ADR-0038 sections 3 and 5).
 * The real kb\tempers.json: loads, at least 18 tempers, unique ids, all five lists of lines filled, lines up to 80 characters, prompt,
 * "for" words, five tempers per kind with three non-swearing, 3..4 swearing tempers, no swear words outside them; the epic temper:
 * list sizes, no "servant / thanks / apology" roots, all refusals different. AiTemper: the swearing switch in choose on every roll,
 * pick - the same on repeat (any case), another after forget, independent per owner, forgetOwner; empty / broken / missing / newer
 * file - null and an empty block without exceptions; block length and the swearing line only for the swearing tempers; line.
 * Argument: the project folder. No server, no model.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class TemperTest
{
	private static final int LINE_MAX = 80;
	private static final String SWEAR_MARK = "Мат допустим";
	/** Swear roots that must not appear in the lines of a non-swearing temper or of the epic. */
	private static final List<String> SWEAR_ROOTS = List.of("бля", "хрен", "нахер", "хер с", "пизд", "сука", "суки", "ёпт", "ёб ", "мать его", "мать её", "мать их", "дерьм", "сран");
	/** Roots the epic must never say: servant, slave, thanks, apology. */
	private static final List<String> EPIC_BANNED = List.of("раб", "слуг", "прости", "извин", "спасибо");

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
			final Path project = Path.of((args.length > 0) ? args[0] : ".");
			final Path real = project.resolve("kb").resolve("tempers.json");
			AiTemper.load(real);
			library(real);
			epicTemper();
			swearSwitch();
			picks();
			blocks();
			lines();
			broken();
			AiTemper.load(real);
			check("reload: the real file again after the broken ones", AiTemper.all().size() >= 18);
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

	private static List<List<String>> lists(AiTemper.Temper t)
	{
		return List.of(t.serve(), t.ack(), t.refuse(), t.idle(), t.bye());
	}

	private static final List<String> LIST_NAMES = List.of("serve", "ack", "refuse", "idle", "bye");

	// ---------------------------------------------------------------- the real library

	private static void library(Path real) throws Exception
	{
		final Object root = AiData.parseJson(Files.readString(real, StandardCharsets.UTF_8));
		same("file: format", 1, AiData.getInt(root, "format"));
		final List<?> raw = AiData.getList(root, "tempers");
		final List<AiTemper.Temper> all = AiTemper.all();
		same("file: every temper of the file is loaded (none skipped)", raw.size(), all.size());
		check("file: at least 18 tempers (" + all.size() + ")", all.size() >= 18);
		final Set<String> ids = new HashSet<>();
		int swearing = 0;
		for (Object o : raw)
		{
			for (Object k : AiData.getList(o, "for"))
			{
				check("file: " + AiData.getString(o, "id", "?") + " \"for\" word " + k + " is one of bot / npc / mob / raid", AiTemper.KINDS.contains(k));
			}
			check("file: " + AiData.getString(o, "id", "?") + " has a quarrel 0..1", (AiData.get(o, "quarrel") instanceof Double d) && (d >= 0) && (d <= 1));
			check("file: " + AiData.getString(o, "id", "?") + " has swear true / false", AiData.get(o, "swear") instanceof Boolean);
		}
		for (AiTemper.Temper t : all)
		{
			check("temper: id " + t.id() + " is unique", ids.add(t.id()));
			check("temper: id " + t.id() + " is latin", t.id().matches("[a-z][a-z0-9_]*"));
			check("temper " + t.id() + ": name of 1-2 words", !t.name().isBlank() && (t.name().trim().split("\\s+").length <= 2));
			check("temper " + t.id() + ": prompt", !t.prompt().isBlank());
			check("temper " + t.id() + ": fits some kind", !t.kinds().isEmpty());
			final List<List<String>> ls = lists(t);
			for (int i = 0; i < ls.size(); i++)
			{
				check("temper " + t.id() + ": " + LIST_NAMES.get(i) + " has 5-8 lines (" + ls.get(i).size() + ")", (ls.get(i).size() >= 5) && (ls.get(i).size() <= 8));
				for (String l : ls.get(i))
				{
					check("temper " + t.id() + ": line up to " + LINE_MAX + " (" + l.length() + "): " + l, !l.isBlank() && (l.length() <= LINE_MAX));
					if (!t.swear())
					{
						check("temper " + t.id() + ": no swearing in a non-swearing temper: " + l, noRoot(l, SWEAR_ROOTS) == null);
					}
				}
			}
			if (t.swear())
			{
				swearing++;
			}
		}
		check("library: 3-4 swearing tempers (" + swearing + ")", (swearing >= 3) && (swearing <= 4));
		for (String kind : AiTemper.KINDS)
		{
			int fit = 0;
			int clean = 0;
			for (AiTemper.Temper t : all)
			{
				if (t.fits(kind))
				{
					fit++;
					if (!t.swear())
					{
						clean++;
					}
				}
			}
			check("kind " + kind + ": at least 5 tempers (" + fit + ")", fit >= 5);
			check("kind " + kind + ": at least 3 without swearing (" + clean + ")", clean >= 3);
		}
		for (String beastless : List.of("trader", "pedant"))
		{
			for (AiTemper.Temper t : all)
			{
				if (t.id().equals(beastless))
				{
					check("kind mob: " + beastless + " is not for a beast", !t.fits("mob"));
				}
			}
		}
	}

	private static String noRoot(String line, List<String> roots)
	{
		final String low = line.toLowerCase(Locale.ROOT);
		for (String r : roots)
		{
			if (low.contains(r))
			{
				return r;
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- the epic

	private static void epicTemper()
	{
		final AiTemper.Temper e = AiTemper.epic();
		check("epic: present", e != null);
		if (e == null)
		{
			return;
		}
		check("epic: prompt", !e.prompt().isBlank());
		check("epic: serve 8+ (" + e.serve().size() + ")", e.serve().size() >= 8);
		check("epic: ack 12+ (" + e.ack().size() + ")", e.ack().size() >= 12);
		check("epic: refuse 12+ (" + e.refuse().size() + ")", e.refuse().size() >= 12);
		check("epic: idle 8+ (" + e.idle().size() + ")", e.idle().size() >= 8);
		check("epic: bye 6+ (" + e.bye().size() + ")", e.bye().size() >= 6);
		same("epic: every refusal different", e.refuse().size(), new HashSet<>(e.refuse()).size());
		check("epic: not a swearing temper", !e.swear());
		check("epic: never picked for any kind", e.kinds().isEmpty());
		final String banned = noRoot(e.prompt(), EPIC_BANNED);
		check("epic: prompt without servant / thanks / apology roots (" + banned + ")", banned == null);
		for (List<String> ls : lists(e))
		{
			for (String l : ls)
			{
				check("epic: line up to " + LINE_MAX + ": " + l, !l.isBlank() && (l.length() <= LINE_MAX));
				final String b = noRoot(l, EPIC_BANNED);
				check("epic: no root " + b + " in: " + l, b == null);
				final String s = noRoot(l, SWEAR_ROOTS);
				check("epic: no swearing in: " + l, s == null);
			}
		}
	}

	// ---------------------------------------------------------------- the swearing switch

	private static void swearSwitch()
	{
		final List<AiTemper.Temper> all = AiTemper.all();
		final List<Integer> rolls = new ArrayList<>();
		for (int r = -50; r < 1000; r++)
		{
			rolls.add(r);
		}
		rolls.add(Integer.MAX_VALUE);
		rolls.add(Integer.MIN_VALUE);
		for (String kind : List.of("bot", "npc", "mob", "raid", "BOT"))
		{
			boolean swearOff = false;
			boolean nullOff = false;
			boolean wrongKind = false;
			final Set<String> seenOff = new HashSet<>();
			final Set<String> seenOn = new HashSet<>();
			for (int r : rolls)
			{
				final AiTemper.Temper off = AiTemper.choose(all, kind, false, r);
				final AiTemper.Temper on = AiTemper.choose(all, kind, true, r);
				nullOff |= (off == null) || (on == null);
				if (off != null)
				{
					swearOff |= off.swear();
					wrongKind |= !off.fits(kind.toLowerCase(Locale.ROOT));
					seenOff.add(off.id());
				}
				if (on != null)
				{
					wrongKind |= !on.fits(kind.toLowerCase(Locale.ROOT));
					seenOn.add(on.id());
				}
			}
			check("choose " + kind + ": swearing off never gives a swearing temper", !swearOff);
			check("choose " + kind + ": always some temper", !nullOff);
			check("choose " + kind + ": only tempers that fit the kind", !wrongKind);
			int fitClean = 0;
			int fitAll = 0;
			for (AiTemper.Temper t : all)
			{
				if (t.fits(kind.toLowerCase(Locale.ROOT)))
				{
					fitAll++;
					fitClean += t.swear() ? 0 : 1;
				}
			}
			same("choose " + kind + ": every non-swearing fitting temper reachable", fitClean, seenOff.size());
			same("choose " + kind + ": every fitting temper reachable with swearing on", fitAll, seenOn.size());
		}
		same("choose: null kind = bot", AiTemper.choose(all, "bot", true, 7), AiTemper.choose(all, null, true, 7));
		check("choose: unknown kind - null", AiTemper.choose(all, "dragon", true, 3) == null);
		check("choose: empty list - null", AiTemper.choose(List.of(), "bot", true, 3) == null);
		check("choose: null list - null", AiTemper.choose(null, "bot", true, 3) == null);
	}

	// ---------------------------------------------------------------- pick / of / forget

	private static void picks()
	{
		AiTemper.setSwearing(true);
		final AiTemper.Temper first = AiTemper.pick("Orard", "Master", "bot");
		check("pick: some temper", first != null);
		same("pick: repeat gives the same", first, AiTemper.pick("Orard", "Master", "bot"));
		same("pick: any case gives the same", first, AiTemper.pick("ORARD", "master", "bot"));
		same("pick: repeat with another kind still the same", first, AiTemper.pick("orard", "MASTER", "raid"));
		same("of: the chosen one", first, AiTemper.of("orArd", "masTer"));
		check("of: nothing chosen - null", AiTemper.of("Nobody", "Master") == null);
		check("pick: blank who - null", AiTemper.pick(" ", "Master", "bot") == null);
		check("pick: null who - null", AiTemper.pick(null, "Master", "bot") == null);

		boolean other = false;
		for (int i = 0; (i < 200) && !other; i++)
		{
			AiTemper.forget("Orard", "Master");
			check("forget: of is null after forget", AiTemper.of("Orard", "Master") == null);
			final AiTemper.Temper again = AiTemper.pick("Orard", "Master", "bot");
			other = (again != null) && !again.id().equals(first.id());
		}
		check("forget: another temper within 200 tries", other);

		final AiTemper.Temper mine = AiTemper.pick("Orard", "Master", "bot");
		boolean differs = false;
		boolean kept = true;
		for (int i = 0; i < 200; i++)
		{
			AiTemper.forget("Orard", "Stranger");
			final AiTemper.Temper theirs = AiTemper.pick("Orard", "Stranger", "bot");
			differs |= (theirs != null) && !theirs.id().equals(mine.id());
			kept &= AiTemper.pick("Orard", "Master", "bot") == mine;
		}
		check("owners: another owner gets an independent choice (differs at least once in 200)", differs);
		check("owners: forgetting for another owner keeps this owner's choice", kept);

		final AiTemper.Temper mob = AiTemper.pick("Gremlin", "Master", "mob");
		check("pick: a mob gets a temper for a mob", (mob != null) && mob.fits("mob"));
		AiTemper.pick("Orard", "Stranger", "bot");
		AiTemper.forgetOwner("MASTER");
		check("forgetOwner: the owner's choices gone", (AiTemper.of("Orard", "Master") == null) && (AiTemper.of("Gremlin", "Master") == null));
		check("forgetOwner: another owner's choice kept", AiTemper.of("Orard", "Stranger") != null);
		AiTemper.forgetOwner("Stranger");

		// Swearing off: a swearing choice made before is replaced, and no new swearing temper is given.
		AiTemper.Temper swearer = null;
		for (int i = 0; (i < 1000) && (swearer == null); i++)
		{
			AiTemper.forget("Boris", "Master");
			final AiTemper.Temper t = AiTemper.pick("Boris", "Master", "bot");
			if ((t != null) && t.swear())
			{
				swearer = t;
			}
		}
		check("swearing on: a swearing temper comes up within 1000 tries", swearer != null);
		AiTemper.setSwearing(false);
		final AiTemper.Temper replaced = AiTemper.pick("Boris", "Master", "bot");
		check("swearing off: the swearing choice is replaced", (replaced != null) && !replaced.swear());
		same("swearing off: the replacement stays", replaced, AiTemper.pick("Boris", "Master", "bot"));
		boolean anySwear = false;
		for (int i = 0; i < 300; i++)
		{
			AiTemper.forget("Boris", "Master");
			final AiTemper.Temper t = AiTemper.pick("Boris", "Master", "bot");
			anySwear |= (t == null) || t.swear();
		}
		check("swearing off: 300 picks, no swearing temper", !anySwear);
		AiTemper.setSwearing(true);
		AiTemper.forgetOwner("Master");
	}

	// ---------------------------------------------------------------- texts

	private static void blocks()
	{
		same("block: null - empty", "", AiTemper.block(null));
		for (AiTemper.Temper t : AiTemper.all())
		{
			final String b = AiTemper.block(t);
			check("block " + t.id() + ": up to 500 (" + b.length() + ")", b.length() <= 500);
			check("block " + t.id() + ": has the name", b.contains(t.name()));
			check("block " + t.id() + ": has the whole prompt", b.contains(t.prompt()));
			same("block " + t.id() + ": swearing allowed only for swear", t.swear(), b.contains(SWEAR_MARK));
		}
		final AiTemper.Temper e = AiTemper.epic();
		if (e != null)
		{
			final String b = AiTemper.block(e);
			check("block epic: up to 500 (" + b.length() + ")", b.length() <= 500);
			check("block epic: no swearing line", !b.contains(SWEAR_MARK));
			check("block epic: has the whole prompt", b.contains(e.prompt()));
		}
		final String longPrompt = "Ты очень длинный нрав. ".repeat(60) + "Конец";
		final AiTemper.Temper big = new AiTemper.Temper("big", "Длинный", true, 0.5, longPrompt, List.of("a"), List.of("a"), List.of("a"), List.of("a"), List.of("a"));
		final String bb = AiTemper.block(big);
		check("block: a long prompt is cut to 500 (" + bb.length() + ")", bb.length() <= 500);
		check("block: the cut keeps the swearing line", bb.contains(SWEAR_MARK));
		final AiTemper.Temper noSpace = new AiTemper.Temper("ns", "Сплошной", false, 0.5, "а".repeat(2000), List.of("a"), List.of("a"), List.of("a"), List.of("a"), List.of("a"));
		check("block: a prompt without sentences is cut to 500", AiTemper.block(noSpace).length() <= 500);
		check("temper: the interface constructor fits every kind", big.fits("bot") && big.fits("npc") && big.fits("mob") && big.fits("raid"));
	}

	private static void lines()
	{
		final List<String> l = List.of("one", "two", "three");
		same("line: roll 0", "one", AiTemper.line(l, 0));
		same("line: roll 4", "two", AiTemper.line(l, 4));
		same("line: roll -1", "three", AiTemper.line(l, -1));
		check("line: MIN_VALUE roll", !AiTemper.line(l, Integer.MIN_VALUE).isEmpty());
		same("line: empty list", "", AiTemper.line(List.of(), 3));
		same("line: null list", "", AiTemper.line(null, 3));
		final Map<String, Integer> seen = new HashMap<>();
		final AiTemper.Temper t = AiTemper.all().isEmpty() ? null : AiTemper.all().get(0);
		if (t != null)
		{
			for (int r = 0; r < t.ack().size(); r++)
			{
				seen.merge(AiTemper.line(t.ack(), r), 1, Integer::sum);
			}
			same("line: every ack line reachable", t.ack().size(), seen.size());
		}
	}

	// ---------------------------------------------------------------- broken files

	private static void broken() throws Exception
	{
		final Path dir = Files.createTempDirectory("temper_test");
		final Map<String, String> cases = new HashMap<>();
		cases.put("empty", "");
		cases.put("broken", "{\"format\": 1, \"tempers\": [ {\"id\": ");
		cases.put("newer", "{\"format\": 2, \"tempers\": []}");
		cases.put("no format", "{\"tempers\": []}");
		cases.put("array", "[1, 2, 3]");
		cases.put("no tempers", "{\"format\": 1}");
		cases.put("bad tempers", "{\"format\": 1, \"tempers\": [{\"id\": \"x\", \"name\": \"Икс\", \"for\": [\"dragon\"], \"prompt\": \"p\", \"serve\": [\"a\"], \"ack\": [\"a\"], \"refuse\": [\"a\"], \"idle\": [\"a\"], \"bye\": [\"a\"]}, 5]}");
		for (Map.Entry<String, String> c : cases.entrySet())
		{
			final Path f = dir.resolve(c.getKey().replace(' ', '_') + ".json");
			Files.writeString(f, c.getValue(), StandardCharsets.UTF_8);
			AiTemper.setSwearing(true);
			AiTemper.pick("Keeper", "Master", "bot");
			AiTemper.load(f);
			emptyLibrary(c.getKey());
		}
		AiTemper.load(dir.resolve("missing.json"));
		emptyLibrary("missing");

		final Path one = dir.resolve("one.json");
		Files.writeString(one, "﻿{\"format\": 1, \"tempers\": [{\"id\": \"calm\", \"name\": \"Тихоня\", \"quarrel\": 0, \"for\": [\"npc\"], \"prompt\": \"Ты тих.\", \"serve\": [\"a\"], \"ack\": [\"b\"], \"refuse\": [\"c\"], \"idle\": [\"d\"], \"bye\": [\"e\"]}, {\"id\": \"calm\", \"name\": \"Дубль\", \"for\": [\"npc\"], \"prompt\": \"p\", \"serve\": [\"a\"], \"ack\": [\"a\"], \"refuse\": [\"a\"], \"idle\": [\"a\"], \"bye\": [\"a\"]}]}", StandardCharsets.UTF_8);
		AiTemper.load(one);
		same("small file: with BOM, the repeated id skipped", 1, AiTemper.all().size());
		same("small file: quarrel 0 stays 0", 0.0, AiTemper.all().isEmpty() ? null : AiTemper.all().get(0).quarrel());
		check("small file: no epic - null", AiTemper.epic() == null);
		check("small file: a bot gets no temper (only npc fits)", AiTemper.pick("Someone", "Master", "bot") == null);
		check("small file: an npc gets it", (AiTemper.pick("Guard", "Master", "npc") != null) && "calm".equals(AiTemper.pick("Guard", "Master", "npc").id()));
		AiTemper.forgetOwner("Master");
	}

	private static void emptyLibrary(String what)
	{
		try
		{
			check(what + ": no tempers", AiTemper.all().isEmpty());
			check(what + ": a choice made before is forgotten", AiTemper.of("Keeper", "Master") == null);
			check(what + ": pick - null", AiTemper.pick("Keeper", "Master", "bot") == null);
			check(what + ": epic - null", AiTemper.epic() == null);
			same(what + ": block of the pick - empty", "", AiTemper.block(AiTemper.pick("Keeper", "Master", "raid")));
			same(what + ": line of nothing - empty", "", AiTemper.line(null, 1));
		}
		catch (Throwable e)
		{
			check(what + ": no exception (" + e + ")", false);
		}
	}
}
