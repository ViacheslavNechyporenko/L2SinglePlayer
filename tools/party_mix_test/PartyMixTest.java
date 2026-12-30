package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.l2jmobius.gameserver.aibots.AiPartyMix.Kind;
import org.l2jmobius.gameserver.aibots.AiPartyMix.Style;
import org.l2jmobius.gameserver.aibots.AiPartyMix.Unit;
import org.l2jmobius.gameserver.aibots.AiPartyMix.Verdict;

/** Who levels with whom (ADR-0114): the table, the patience, a model of the world of 24.12, the statistics file, the wiring by text. */
public final class PartyMixTest
{
	private static int _ok;
	private static int _bad;

	private static final int WIZARD = 11, DARK_WIZARD = 39, ELVEN_WIZARD = 26, CLERIC = 15, PROPHET = 17, EE = 30, SE = 43, SHAMAN = 50, KNIGHT = 4, WARRIOR = 1, ROGUE = 7, RAIDER = 45, SCOUT = 22, SPOILER = 54, BISHOP = 16, OVERLORD = 51, WARCRYER = 52;
	private static final long LONG = Long.MAX_VALUE;

	static void check(boolean c, String what)
	{
		System.out.println((c ? "  ok   " : "  FAIL ") + what);
		if (c)
		{
			_ok++;
		}
		else
		{
			_bad++;
		}
	}

	static Unit u(int cls)
	{
		return new Unit(cls, 35, List.of(WIZARD, DARK_WIZARD, ELVEN_WIZARD, CLERIC, PROPHET, EE, SE, SHAMAN, BISHOP, OVERLORD, WARCRYER).contains(cls));
	}

	static List<Unit> party(int... cls)
	{
		final List<Unit> l = new ArrayList<>();
		for (int c : cls)
		{
			l.add(u(c));
		}
		return l;
	}

	static boolean joins(int cls, long waited, long owner, boolean bond, boolean luck, int... members)
	{
		return AiPartyMix.judge(u(cls), party(members), bond, waited, owner, luck, 6).refusal() == null;
	}

	static int score(int cls, int... members)
	{
		return AiPartyMix.judge(u(cls), party(members), false, LONG, LONG, true, 6).score();
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			table();
			patience();
			model();
			stats(Path.of(args[1]));
			wiring(Path.of(args[0]));
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			_bad++;
		}
		System.out.println(_bad == 0 ? "PARTY MIX TEST ALL OK (" + _ok + ")" : "PARTY MIX TEST FAILED " + _bad + " of " + (_ok + _bad));
		System.exit(_bad == 0 ? 0 : 1);
	}

	private static void table()
	{
		check((u(SE).kind() == Kind.CHARGER) && (u(EE).kind() == Kind.CHARGER) && (u(CLERIC).kind() == Kind.HEALER) && (u(PROPHET).kind() == Kind.HEALER) && (u(SHAMAN).kind() == Kind.BUFFER) && (u(KNIGHT).kind() == Kind.TANK) && (u(WIZARD).kind() == Kind.NUKER) && (u(ROGUE).kind() == Kind.FIGHTER), "the kinds; a Prophet is a healer, a shaman is not");
		check((AiPartyMix.style(party(WIZARD, WIZARD, SE)) == Style.NORMAL) && (AiPartyMix.style(party(WIZARD, EE)) == Style.NORMAL), "1-2 mages and mana help");
		check(AiPartyMix.style(party(WIZARD, WIZARD)) == Style.BAD, "two mages without mana help: no");
		check(AiPartyMix.style(party(WIZARD, WIZARD, DARK_WIZARD, SE)) == Style.BAD, "three mages: no");
		for (int dry : new int[] {CLERIC, BISHOP, PROPHET, SHAMAN, OVERLORD, WARCRYER})
		{
			check((AiPartyMix.style(party(WIZARD, dry)) == Style.BAD) && (AiPartyMix.style(party(WIZARD, WIZARD, dry)) == Style.BAD) && (AiPartyMix.style(party(WIZARD, SE, dry)) == Style.BAD) && (AiPartyMix.style(party(WIZARD, WIZARD, EE, dry)) == Style.BAD), "with mages alone never, class " + dry);
			check(!joins(dry, LONG, LONG, true, true, WIZARD) && !joins(WIZARD, LONG, LONG, true, true, dry) && !joins(dry, LONG, LONG, true, true, WIZARD, EE), "... no patience, clan or luck helps, class " + dry);
			check(joins(dry, 0, 0, false, false, WARRIOR) && joins(WARRIOR, 0, 0, false, false, dry), "... to a fighter at once, class " + dry);
			check(AiPartyMix.misplaced(u(dry), party(WIZARD, dry)) && AiPartyMix.misplaced(u(dry), party(WIZARD, SE, dry)) && !AiPartyMix.misplaced(u(dry), party(WIZARD, WARRIOR, dry)) && !AiPartyMix.misplaced(u(dry), party(WARRIOR, dry)), "... leaves the mages when the fighters are gone, class " + dry);
		}
		check(!AiPartyMix.misplaced(u(SE), party(WIZARD, SE)) && !AiPartyMix.misplaced(u(EE), party(WIZARD, EE)) && !AiPartyMix.misplaced(u(WIZARD), party(WIZARD, CLERIC)), "the mana help and the mage stay");
		check((AiPartyMix.style(party(SPOILER, SE)) == Style.NORMAL) && (AiPartyMix.style(party(SPOILER, WARRIOR, EE)) == Style.NORMAL) && (AiPartyMix.style(party(WARRIOR, EE)) == Style.SECOND), "a spoiler and mana help: by the table; fighters without him - the second choice");
		check(joins(SE, 0, 0, false, false, SPOILER) && joins(EE, 0, 0, false, false, SPOILER, WARRIOR) && joins(SPOILER, 0, 0, false, false, SE), "... at once");
		check(score(SE, WIZARD) > score(SE, SPOILER), "... a mage a little before him");
		check("лекарь или заливка".equals(AiPartyMix.need(party(SPOILER), 3)), "... and he calls it");
		check(AiPartyMix.style(party(WIZARD, DARK_WIZARD, WARRIOR)) == Style.MIXED, "2 mages and a warrior: mixed");
		check((AiPartyMix.style(party(WARRIOR, ROGUE, CLERIC)) == Style.NORMAL) && (AiPartyMix.style(party(WARRIOR, WARRIOR, WARRIOR, PROPHET)) == Style.NORMAL), "2-3 fighters and a healer, a Prophet too");
		check(AiPartyMix.style(party(WARRIOR, ROGUE, SE)) == Style.SECOND, "fighters with a Shillien Elder: the second choice");
		check(AiPartyMix.style(party(WARRIOR, WARRIOR, WARRIOR, WARRIOR)) == Style.BAD, "four Warriors: no");
		check((AiPartyMix.style(party(WARRIOR, ROGUE, SCOUT, CLERIC, CLERIC)) == Style.BAD) && (AiPartyMix.style(party(WARRIOR, ROGUE, SCOUT, RAIDER, CLERIC, PROPHET)) == Style.NORMAL), "a second healer from the fourth fighter");
		check((AiPartyMix.style(party(WARRIOR, WARRIOR, ROGUE, ROGUE, SCOUT, RAIDER, CLERIC, CLERIC, EE)) == Style.SECOND) && (AiPartyMix.style(party(WARRIOR, WARRIOR, ROGUE, SCOUT, RAIDER, CLERIC, CLERIC, CLERIC)) == Style.BAD), "three healers only with six fighters");
		check((AiPartyMix.style(party(KNIGHT, KNIGHT, CLERIC)) == Style.BAD) && (AiPartyMix.style(party(KNIGHT, WARRIOR, SHAMAN)) == Style.NORMAL) && (AiPartyMix.style(party(WARRIOR, SHAMAN, SHAMAN)) == Style.BAD), "one knight, one buffer");
		check((AiPartyMix.style(party(SE, EE)) == Style.BAD) && (AiPartyMix.style(party(CLERIC, SHAMAN)) == Style.BAD), "two supports: nobody to help");
		check(score(SE, WIZARD) > score(EE, WIZARD), "the mage takes a Shillien Elder before an Elven Elder");
		check(score(WIZARD, SE) > score(WARRIOR, SE), "a Shillien Elder takes a mage before a fighter");
		check((score(CLERIC, WARRIOR, ROGUE) > score(PROPHET, WARRIOR, ROGUE)) && (score(PROPHET, WARRIOR, ROGUE) > score(EE, WARRIOR, ROGUE)), "fighters: Cleric, Prophet, Elder");
		check(("заливка для магов".equals(AiPartyMix.need(party(WIZARD), 3))) && "маг".equals(AiPartyMix.need(party(WIZARD, SE), 3)) && (AiPartyMix.need(party(WIZARD, WIZARD, SE), 3) == null), "the mages call mana help, then the second mage");
		check("лекарь".equals(AiPartyMix.need(party(WARRIOR, ROGUE), 3)) && "боец".equals(AiPartyMix.need(party(WARRIOR, ROGUE, CLERIC), 3)) && (AiPartyMix.need(party(WARRIOR, ROGUE, SCOUT, CLERIC), 3) == null) && "лекарь".equals(AiPartyMix.need(party(WARRIOR, ROGUE, SCOUT, RAIDER, CLERIC), 6)), "the fighters call a healer, a fighter, the second healer");
		check((AiPartyMix.broken(party(WIZARD, WIZARD)) != null) && (AiPartyMix.broken(party(SE, CLERIC)) != null) && (AiPartyMix.broken(party(WARRIOR, ROGUE)) == null) && (AiPartyMix.broken(party(WIZARD, SE)) == null), "what falls apart when somebody left");
		check(AiPartyMix.judge(new Unit(WARRIOR, 41, false), party(WARRIOR), false, LONG, LONG, true, 6).refusal() != null, "the level band of fighters is 5");
		check((AiPartyMix.judge(new Unit(SE, 44, true), party(WIZARD), false, 0, 0, false, 6).refusal() == null) && (AiPartyMix.judge(new Unit(SE, 45, true), party(WIZARD), false, LONG, LONG, true, 6).refusal() != null), "... of a mystic 9");
		check((AiPartyMix.judge(u(ROGUE), party(WARRIOR, WARRIOR, SCOUT), true, LONG, LONG, true, 3).refusal() != null) && (AiPartyMix.judge(u(CLERIC), party(WARRIOR, WARRIOR, SCOUT), false, 0, 0, false, 3).refusal() == null), "a full small party takes no fighter, a healer it does");
		check((AiPartyMix.target(0.1, false) == 3) && (AiPartyMix.target(0.99, false) == 6) && (AiPartyMix.target(0.1, true) == 3) && (AiPartyMix.target(0.75, true) == 6), "small parties go to the fat monsters too, big ones more often");
		// ADR-0135: a party with an orc buffer.
		for (int orc : new int[] {SHAMAN, OVERLORD, WARCRYER})
		{
			check(score(orc, WARRIOR, ROGUE, SCOUT) > score(orc, WARRIOR), "the bigger party of fighters first, class " + orc);
			check(score(WARRIOR, ROGUE, orc) > score(WARRIOR, ROGUE), "a fighter: the party with the buffer first, class " + orc);
			check(AiPartyMix.buffed(party(WARRIOR, orc)), "buffed, class " + orc);
			check("боец".equals(AiPartyMix.need(party(WARRIOR, ROGUE, SCOUT, CLERIC, orc), 4)), "three fighters are few for him, class " + orc);
		}
		check(!AiPartyMix.buffed(party(WARRIOR, CLERIC, PROPHET)) && !AiPartyMix.buffed(party(WIZARD, SE)), "not a Prophet, not the mana help");
		final int[] sizes = new int[7];
		for (int i = 0; i < 100; i++)
		{
			sizes[AiPartyMix.buffedTarget((i + 0.5) / 100)]++;
		}
		check((sizes[3] == 15) && (sizes[4] == 25) && (sizes[5] == 25) && (sizes[6] == 35), "3-6 fighters, mostly 4-6");
		check(AiPartyMix.style(party(WARRIOR, WARRIOR, ROGUE, SCOUT, RAIDER, KNIGHT, CLERIC, PROPHET, WARCRYER)) == Style.NORMAL, "nine: six fighters, two healers and the buffer");
		check(AiPartyMix.shillien(42) && AiPartyMix.shillien(43) && AiPartyMix.shillien(112) && !AiPartyMix.shillien(30), "who never hunts alone");
	}

	private static void patience()
	{
		check(joins(SE, 0, 0, false, false, WIZARD), "a Shillien Elder to a mage: at once");
		check(!joins(SE, 0, LONG, false, false, WARRIOR, ROGUE) && joins(SE, AiPartyMix.SECOND_AFTER_MS, 0, false, false, WARRIOR, ROGUE), "... to fighters after three minutes");
		check(!joins(WARRIOR, LONG, 0, false, false, SE) && joins(WARRIOR, 0, AiPartyMix.SECOND_AFTER_MS, false, false, SE), "a fighter comes to a lone Shillien Elder: her patience counts");
		check(joins(WARRIOR, 0, 0, false, false, ROGUE, SE), "a fighter comes where an Elder heals already: at once");
		check(!joins(WARRIOR, LONG, LONG, false, false, WIZARD) && !joins(WARRIOR, 0, 0, true, false, WIZARD) && !joins(WARRIOR, LONG, LONG, true, false, WIZARD) && !joins(WARRIOR, LONG, LONG, false, true, WIZARD) && joins(WARRIOR, LONG, LONG, true, true, WIZARD), "a mage and a fighter: clanmates who found nobody, and now and then only");
	}

	private static final class Bot
	{
		Unit unit;
		double x;
		double y;
		int clan;
		long seek;
		double roll;
		long luck;
		long nextLuck;
		long post;
		long noSeek;
		Party party;
	}

	private static final class Party
	{
		final List<Bot> members = new ArrayList<>();
		long until;
		long broken;
	}

	private static List<Unit> units(List<Bot> l)
	{
		return l.stream().map(b -> b.unit).toList();
	}

	/** The bots of 30+ of the log of 24.12, six hours, a step of 15 s. */
	private static void model()
	{
		final Random r = new Random(12);
		final Map<Integer, Integer> census = new LinkedHashMap<>();
		census.putAll(Map.of(WIZARD, 72, DARK_WIZARD, 48, ELVEN_WIZARD, 49, CLERIC, 44, EE, 23, SE, 23, SHAMAN, 38, KNIGHT, 145, WARRIOR, 52, ROGUE, 47));
		census.put(RAIDER, 50);
		census.put(SCOUT, 137);
		final List<Bot> bots = new ArrayList<>();
		census.forEach((cls, n) ->
		{
			for (int i = 0; i < n; i++)
			{
				final Bot b = new Bot();
				b.unit = new Unit(cls, 30 + r.nextInt(9), u(cls).mystic());
				b.x = r.nextDouble() * 150_000;
				b.y = r.nextDouble() * 150_000;
				b.clan = r.nextInt(40);
				b.roll = r.nextDouble();
				b.post = -1_000_000;
				bots.add(b);
			}
		});
		final Map<Style, Double> hours = new java.util.EnumMap<>(Style.class);
		double pairs = 0;
		double pairsDry = 0;
		double seAlone = 0;
		double seAll = 0;
		double seMages = 0;
		double fightersHealed = 0;
		double dry = 0;
		double fighterParties = 0;
		boolean broke = false;
		for (long now = 0; now < (6 * 3_600_000L); now += 15_000)
		{
			final long t = now;
			Collections.shuffle(bots, r);
			for (Bot b : bots)
			{
				if (b.party != null)
				{
					final Party p = b.party;
					if (p.members.get(0) == b)
					{
						final String need = AiPartyMix.need(units(p.members), AiPartyMix.target(b.roll, false));
						b.post = need == null ? -1_000_000 : t;
						p.broken = AiPartyMix.broken(units(p.members)) == null ? 0 : p.broken == 0 ? t : p.broken;
						if ((t > p.until) || ((p.broken > 0) && ((t - p.broken) > AiPartyMix.BROKEN_MS)))
						{
							for (Bot m : p.members)
							{
								m.party = null;
								m.seek = 0;
								m.noSeek = t + (AiPartyMix.shillien(m.unit.cls()) ? 60_000 : 300_000 + r.nextInt(900_000)); // Town, supplies.
								m.roll = r.nextDouble();
								m.post = -1_000_000;
							}
						}
						else if ((p.members.size() > 2) && (r.nextDouble() < 0.0015))
						{
							final Bot gone = p.members.remove(p.members.size() - 1); // Somebody goes to town.
							gone.party = null;
							gone.seek = 0;
							gone.noSeek = t + 600_000;
						}
					}
					continue;
				}
				if (t < b.noSeek)
				{
					continue;
				}
				b.seek = b.seek == 0 ? t : b.seek;
				if (t >= b.nextLuck)
				{
					b.nextLuck = t + AiPartyMix.LUCK_ROLL_MS;
					b.luck = r.nextDouble() < AiPartyMix.LUCK ? b.nextLuck : 0;
				}
				Bot best = null;
				double top = -1e9;
				for (Bot o : bots)
				{
					final double d = Math.hypot(o.x - b.x, o.y - b.y);
					if ((o == b) || (o.post < (t - AiGroup.POST_TTL_MS)) || (d > 60_000))
					{
						continue;
					}
					final List<Bot> m = o.party == null ? List.of(o) : o.party.members;
					final Verdict v = AiPartyMix.judge(b.unit, units(m), o.clan == b.clan, t - b.seek, o.seek == 0 ? 0 : t - o.seek, (t < b.luck) || ((m.size() == 1) && (t < o.luck)), AiPartyMix.target(m.get(0).roll, false));
					if ((v.refusal() == null) && ((v.score() - (d / 1000)) > top))
					{
						top = v.score() - (d / 1000);
						best = o;
					}
				}
				if ((best != null) && (r.nextDouble() < 0.6))
				{
					if (best.party == null)
					{
						best.party = new Party();
						best.party.members.add(best);
						best.party.until = t + 3_600_000 + r.nextInt(3_600_000);
					}
					best.party.members.add(b);
					b.party = best.party;
					broke |= AiPartyMix.style(units(b.party.members)) == Style.BAD;
					b.post = -1_000_000;
				}
				else
				{
					b.post = t;
				}
			}
			if (now < 3_600_000)
			{
				continue; // The first hour the world gathers.
			}
			for (Bot b : bots)
			{
				final List<Unit> m = b.party == null ? List.of(b.unit) : units(b.party.members);
				if (AiPartyMix.shillien(b.unit.cls()))
				{
					seAll++;
					seAlone += b.party == null ? 1 : 0;
					seMages += AiPartyMix.count(m, Kind.NUKER) > 0 ? 1 : 0;
				}
				if ((b.party == null) || (b.party.members.get(0) != b))
				{
					continue;
				}
				hours.merge(AiPartyMix.style(m), 1.0, Double::sum);
				dry += m.stream().anyMatch(x -> AiPartyMix.misplaced(x, m)) ? 1 : 0;
				if (AiPartyMix.count(m, Kind.NUKER) >= 2)
				{
					pairs++;
					pairsDry += AiPartyMix.count(m, Kind.CHARGER) == 0 ? 1 : 0;
				}
				if (AiPartyMix.fighters(m) >= 2)
				{
					fighterParties++;
					fightersHealed += AiPartyMix.healers(m) > 0 ? 1 : 0;
				}
			}
		}
		final double all = hours.values().stream().mapToDouble(d -> d).sum();
		final Map<Style, Long> shares = new LinkedHashMap<>();
		hours.forEach((s, h) -> shares.put(s, Math.round((100 * h) / all)));
		System.out.println("  model: party time by style, % " + shares + "; 2 mages without mana help " + Math.round((100 * pairsDry) / Math.max(1, pairs)) + " %; Shillien Elders without a party " + Math.round((100 * seAlone) / seAll) + " %, with mages " + Math.round((100 * seMages) / seAll) + " %; parties of 2+ fighters with a healer " + Math.round((100 * fightersHealed) / fighterParties) + " %");
		final double byTable = (hours.getOrDefault(Style.NORMAL, 0.0) + hours.getOrDefault(Style.SECOND, 0.0)) / all;
		check(!broke, "model: nobody ever joins into a make-up that is BAD");
		check(byTable >= 0.80, "model: 80 % and more of the party time by the table");
		check((dry / all) < 0.01, "model: a healer or a buffer with mages alone below 1 % (9 % on 25.12): " + (dry / all));
		check((pairs > 0) && ((pairsDry / pairs) < 0.20), "model: two mages without mana help below 20 % (69 % on 24.12)");
		check((hours.getOrDefault(Style.MIXED, 0.0) / all) < 0.10, "model: mages with fighters below 10 % (52 % on 24.12)");
		check((seAlone / seAll) < 0.15, "model: a Shillien Elder waits below 15 % of the time");
		check((seMages / seAll) > 0.60, "model: a Shillien Elder is with mages most of the time");
	}

	private static void stats(Path work) throws Exception
	{
		AiPartyStats._writer = false;
		AiPartyStats._file = work.resolve("party_stats.jsonl");
		Files.deleteIfExists(AiPartyStats._file);
		check((AiPartyStats.hpIndex(0) == 1) && (AiPartyStats.hpIndex(9) == 1) && (AiPartyStats.hpIndex(10) == 2) && (AiPartyStats.hpIndex(12) == 4) && (AiPartyStats.hpIndex(14) == 4), "HP Increase: levels 10 - 12 are x2 - x4");
		final AiPartyStats.Terms duo = new AiPartyStats.Terms("N1 F0 H0 C1 B0", 2, 11, 35, 1, 3, 1, 8, 10);
		final AiPartyStats.Terms solo = new AiPartyStats.Terms("N1 F0 H0 C0 B0", 1, 11, 35, 1, 3, 1, 8, 10);
		// 25.12: no bot of the server came into the world - its group asked for its name before the bot had one. A real bot is made here.
		String made;
		try
		{
			made = new AiBot("Newbie").getName();
		}
		catch (Throwable t)
		{
			made = t.toString();
		}
		check("Newbie".equals(made), "a bot is made: " + made);
		final AiPartyStats.Segment s = new AiPartyStats.Segment();
		long now = 1_000_000;
		for (int i = 0; i <= 400; i++, now += 3000) // 20 min, every fourth tick sitting.
		{
			s.step("Tester", duo, (i % 4) == 0, 100, now);
			if ((i % 10) == 5)
			{
				s.kill(36, 10);
			}
		}
		s.death();
		for (int i = 0; i < 100; i++, now += 3000)
		{
			s.step("Tester", null, false, 5000, now); // Town: nothing counts.
		}
		for (int i = 0; i < 100; i++, now += 3000) // 5 min alone: too short.
		{
			s.step("Tester", solo, false, 100, now);
		}
		s.step("Tester", duo, false, 0, now);
		AiPartyStats.flush();
		final List<String> lines = Files.readAllLines(AiPartyStats._file);
		check(lines.size() == 1, "one line: the short segment is dropped (" + lines.size() + ")");
		final Object m = AiData.parseJson(lines.get(0));
		check("N1 F0 H0 C1 B0".equals(AiData.getString(m, "mix", "")) && (AiData.getInt(m, "huntMs") == 1_200_000) && (AiData.getInt(m, "exp") == 40_000) && (AiData.getInt(m, "kills") == 40) && (AiData.getInt(m, "deaths") == 1) && (AiData.getInt(m, "hp") == 2) && (AiData.getInt(m, "mobLvl") == 36), "the hour of the bot: " + lines.get(0));
		check(Math.abs(AiData.getInt(m, "restMs") - 300_000) <= 3000, "a quarter of it - rest");
		check(AiPartyStats.table().contains("N1 F0 H0 C1 B0 x2: 0.3 h, exp 120000, kills 120, deaths 3.00, rest 25%"), "the table: " + AiPartyStats.table());
		for (int i = 0; i <= 250; i++, now += 3000)
		{
			s.step("Tester", solo, false, 1, now);
		}
		AiPartyStats.closeAll();
		check(Files.readAllLines(AiPartyStats._file).size() == 2, "the shutdown closes and writes the running segment");
		check("party_stats.jsonl.1".equals(AiPartyStats.OLD.getFileName().toString()) && AiPartyStats._file.getFileName().toString().equals("party_stats.jsonl"), "the names of the file and of its older part");
	}

	private static int count(String text, String part)
	{
		return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
	}

	private static void wiring(Path src) throws Exception
	{
		final Map<String, List<String>> parts = new LinkedHashMap<>();
		parts.put("AiGroup.java", List.of("AiPartyMix.judge(AiPartyMix.unit(p), AiPartyMix.units(members), bond,", "if (affairs(p, now) != null)", "AiPartyMix.misplaced(AiPartyMix.unit(p), AiPartyMix.units(mates))", "|| (shillien(p) && !professionCalls(p))", "leave(\"собрался отряд на мой квест профессии - иду туда\", false);", "(verdictAt(p, op, now, false).refusal() != null) || !available(p)", "verdictAt(p, lp, now, true).refusal() != null", "AiPartyMix.need(AiPartyMix.units(members), targetOf(owner))", "AiPartyMix.buffed(AiPartyMix.units(membersOf(owner))) ? AiPartyMix.buffedTarget(roll)", "leave(broken, false);", "_segment.kill(mob.getLevel(), mob.getSkillLevel(4408));", "measure(p, now);", "_segment.close(_bot.getName(), System.currentTimeMillis());", "AiSignsCrew.signed(m.getName())"));
		parts.put("AiHunt.java", List.of("if (!_manualByPlayer && _bot.getGroup().waitsForParty(player))"));
		parts.put("AiQuest.java", List.of("!strictOn(_active) && _bot.getGroup().waitsForParty(player) && !AiQuestMates.callsInTown(_bot, player)"));
		parts.put("AiBot.java", List.of("final boolean watched = !_group.waitsForParty(p) &&"));
		parts.put("AiBuffs.java", List.of("shopEmpower(p);", "healer |= AiGroup.heals(m);"));
		parts.put("AiPopular.java", List.of("static final int PACK_MAX = 9;"));
		for (Map.Entry<String, List<String>> e : parts.entrySet())
		{
			final String text = Files.readString(src.resolve(e.getKey()));
			for (String part : e.getValue())
			{
				check(count(text, part) == 1, e.getKey() + ": " + part);
			}
		}
		check(Files.readString(src.resolve("AiRaid.java")).contains("AiGroup.isHealer(p)") && !Files.readString(src.resolve("AiRaid.java")).contains("AiPartyMix"), "raids keep their own roles");
		for (String f : List.of("AiPartyMix.java", "AiPartyStats.java"))
		{
			final String text = Files.readString(src.resolve(f));
			check(text.lines().filter(l -> l.startsWith("import org.l2jmobius")).allMatch(l -> l.contains("entity.actor.Player;")), f + ": no core API but the getters of Player");
		}
	}
}
