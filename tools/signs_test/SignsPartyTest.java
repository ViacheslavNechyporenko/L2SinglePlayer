package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 14.12 harness (the owner: "open the catacombs and necropolises to them, and let them go there to farm in groups too"; the architect's note
 * E): a party of bots goes into a Seven Signs dungeon together (AiSignsParty). No game, no database, no KB: the pure choice by the youngest
 * and the oldest member (one rule with the solo outing), the refusals, the order and its clock on its own time, "the leader's end ends it for
 * all, a member's end only its own", the pause between outings, the Dimensional Rift never chosen; the wiring by the text of the sources and
 * spoiled copies of them (every spoil must be caught).
 * <p>
 * Run by {@code tools\signs_test\run.ps1}; the first argument - the folder of the module's sources (src\aibots). The last line:
 * {@code SIGNS PARTY TEST ALL OK (N)}, exit code 0.
 */
public class SignsPartyTest
{
	static int ok;
	static int bad;

	static final long T0 = 1_000_000_000L;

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

	/** The Core 01.12b solo rule as it stood before 14.12 (copied): -1 or the distance of the median from the working level + 1. */
	static int oldSoloFit(int level, int work, int lvlMin, int maxLevel, int median)
	{
		if ((lvlMin > (work + 3)) || (level > (maxLevel + 3)))
		{
			return -1;
		}
		return Math.abs(median - (work + 1));
	}

	/** A zone of the dungeon by its own levels (the median in the middle), 6 spots - as the KB's dungeon zones. */
	static AiData.Zone zoneOf(int id, AiSignsRules.Dungeon d)
	{
		final int[][] spots = new int[6][];
		for (int i = 0; i < spots.length; i++)
		{
			spots[i] = new int[]
			{
				d.x() + (i * 500),
				d.y(),
				d.z(),
				10
			};
		}
		return new AiData.Zone(id, d.name(), d.x(), d.y(), d.z(), 8000, d.minLevel(), d.maxLevel(), (d.minLevel() + d.maxLevel()) / 2, 0.5, 100, "dungeon", spots);
	}

	/** Every dungeon of the guide's list as a candidate (the KB maps the spawn files to them the same way - AiSignsRules.bySpawnFile). */
	static List<AiSignsParty.Pick> allCands()
	{
		final List<AiSignsParty.Pick> list = new ArrayList<>();
		int id = 900;
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			list.add(new AiSignsParty.Pick(d, zoneOf(id++, d)));
		}
		return list;
	}

	static AiSignsParty.Member member(String name, int level, int work)
	{
		return new AiSignsParty.Member(name, false, false, false, 0, true, true, true, level, work, true, true);
	}

	static AiSignsParty.Member with(AiSignsParty.Member m, String field, Object v)
	{
		return new AiSignsParty.Member(m.name(), field.equals("human") ? (Boolean) v : m.human(), field.equals("lab") ? (Boolean) v : m.lab(), field.equals("serving") ? (Boolean) v : m.serving(), field.equals("karma") ? (Integer) v : m.karma(), field.equals("near") ? (Boolean) v : m.near(), field.equals("free") ? (Boolean) v : m.free(), field.equals("rested") ? (Boolean) v : m.rested(), m.level(), m.work(), field.equals("cata") ? (Boolean) v : m.cata(), field.equals("necro") ? (Boolean) v : m.necro());
	}

	// ---------------------------------------------------------------- the choice

	static void fitRule()
	{
		int same = 0;
		int differ = 0;
		for (int level = 20; level <= 80; level += 3)
		{
			for (int work = level - 6; work <= level; work += 2)
			{
				for (int lvlMin = 20; lvlMin <= 78; lvlMin += 4)
				{
					final int max = lvlMin + 9;
					final int median = lvlMin + 4;
					final int a = AiSignsParty.dungeonFit(level, work, work, lvlMin, max, median);
					final int b = AiSignsDungeon.dungeonFit(level, work, lvlMin, max, median);
					final int c = oldSoloFit(level, work, lvlMin, max, median);
					if ((a == b) && (b == c))
					{
						same++;
					}
					else
					{
						differ++;
					}
				}
			}
		}
		check((differ == 0) && (same > 1000), "solo = party rule with one member = the Core 01.12b rule (" + same + " cases, " + differ + " differ)");
		// A party Lv 44-52, working levels 42-50.
		check(AiSignsParty.dungeonFit(52, 42, 50, 44, 55, 50) == 3, "Lv 44-52 / work 42-50, zone 44-55 (median 50): |50 - (46 + 1)| = 3");
		check(AiSignsParty.dungeonFit(52, 42, 50, 44, 48, 47) < 0, "the oldest Lv 52 outgrows a zone topped at 48 at once (52 > 51)");
		check(AiSignsParty.dungeonFit(52, 42, 50, 44, 49, 47) >= 0, "a zone topped at 49 still holds the oldest Lv 52 (52 <= 52)");
		check(AiSignsParty.dungeonFit(52, 42, 50, 46, 60, 53) < 0, "monsters from Lv 46 are too hard for the youngest working level 42 (46 > 45)");
		check(AiSignsParty.dungeonFit(52, 42, 50, 45, 60, 53) >= 0, "monsters from Lv 45 still fit the youngest working level 42 (45 <= 45)");
		check(AiSignsParty.dungeonFit(52, 42, 50, 45, 60, 53) == 6, "... the distance from the middle working level 46 + 1: |53 - 47| = 6");
	}

	static void choice()
	{
		final List<AiSignsParty.Pick> cands = allCands();
		check(cands.size() == 14, "14 dungeons of the guide's list as candidates");
		// Solo Lv 57 work 55 (Oleeth of the 01.12 run): The Patriot's Necropolis (52-60) or the Apostate (50-60) - median 56, fit 0.
		final AiSignsParty.Pick solo = AiSignsParty.choose(cands, 57, 55, 55, d -> true, () -> 0);
		check((solo != null) && (solo.zone().lvlMedian() == 56), "solo Lv 57 / work 55: a Lv 50-60 / 52-60 zone (median 56) - got " + (solo == null ? "none" : solo.dungeon().name()));
		// A party: the youngest Lv 41 (work 40), the oldest Lv 47 (work 46): the Branded (40-51, median 45) or Worship (42-51, median 46).
		final List<AiSignsParty.Member> party = List.of(member("Aa", 41, 40), member("Bb", 44, 44), member("Cc", 47, 46));
		final AiSignsParty.Pick p = AiSignsParty.partyPick(cands, party, () -> 0);
		check((p != null) && (p.dungeon().minLevel() <= 43) && (p.dungeon().maxLevel() + 3 >= 47), "party Lv 41-47 / work 40-46: a dungeon from <= Lv 43 the oldest does not outgrow - got " + (p == null ? "none" : p.dungeon().name()));
		check((p != null) && (p.dungeon().name().equals("Catacomb of the Branded") || p.dungeon().name().equals("Necropolis of Worship")), "... the Branded (40-51) or Worship (42-51)");
		// The same party, the youngest may not enter the necropolises - only catacombs.
		final List<AiSignsParty.Member> noNecro = List.of(with(member("Aa", 41, 40), "necro", false), member("Bb", 44, 44), member("Cc", 47, 46));
		final AiSignsParty.Pick c = AiSignsParty.partyPick(cands, noNecro, () -> 0);
		check((c != null) && !c.dungeon().necro(), "a member may not enter necropolises - a catacomb (" + (c == null ? "none" : c.dungeon().name()) + ")");
		check(!AiSignsParty.mayEnter(noNecro, true) && AiSignsParty.mayEnter(noNecro, false), "mayEnter: necro no, cata yes");
		// Too wide a party: Lv 25 (work 24) and Lv 60 - the oldest outgrows what the youngest can do.
		final List<AiSignsParty.Member> wide = List.of(member("Aa", 25, 24), member("Bb", 60, 60));
		check(AiSignsParty.partyPick(cands, wide, () -> 0) == null, "party Lv 25-60: no dungeon fits both - none");
		check(AiSignsParty.partyPick(cands, List.of(), () -> 0) == null, "no members - none");
		// Nobody may enter anything.
		check(AiSignsParty.choose(cands, 50, 50, 50, d -> false, () -> 0) == null, "no kind may be entered - none");
		// The jitter (0-2) only orders the fitting ones: a zone that does not fit is never taken whatever the jitter.
		int unfit = 0;
		for (int i = 0; i < 300; i++)
		{
			final int j = i % 3;
			final AiSignsParty.Pick q = AiSignsParty.partyPick(cands, party, () -> j);
			if ((q == null) || (AiSignsParty.dungeonFit(47, 40, 46, q.zone().lvlMin(), Math.min(q.zone().lvlMax(), q.dungeon().maxLevel()), q.zone().lvlMedian()) < 0))
			{
				unfit++;
			}
		}
		check(unfit == 0, "300 choices with the jitter - never a zone that does not fit");
	}

	/** The Dimensional Rift: not on the list of candidates, never chosen for any level, its spawn names map to nothing. */
	static void noRift()
	{
		final List<AiSignsParty.Pick> cands = allCands();
		int rift = 0;
		int chosen = 0;
		for (int low = 20; low <= 80; low++)
		{
			for (int high = low; high <= Math.min(80, low + 9); high++)
			{
				final AiSignsParty.Pick p = AiSignsParty.choose(cands, high, low, high, d -> true, () -> 0);
				if (p == null)
				{
					continue;
				}
				chosen++;
				final AiSignsRules.Dungeon d = p.dungeon();
				if (AiSignsRules.inRift(d.x(), d.y(), d.z()) || !AiSignsRules.DUNGEONS.contains(d) || AiSignsRules.riftEntry(d.name()))
				{
					rift++;
				}
			}
		}
		check((chosen > 300) && (rift == 0), "the rift is never chosen (" + chosen + " choices, Lv 20-80)");
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			check(!AiSignsRules.inRift(d.x(), d.y(), d.z()), "not in the rift box: " + d.name());
		}
		check((AiSignsRules.bySpawnFile("DimensionalRift") == null) && (AiSignsRules.bySpawnFile("dimensional_rift") == null), "a rift spawn name maps to no dungeon (candidates drop it)");
	}

	// ---------------------------------------------------------------- refusals

	static void refusals()
	{
		final AiSignsParty.Member a = member("Aa", 50, 50);
		final AiSignsParty.Member b = member("Bb", 52, 51);
		check(AiSignsParty.refusal(List.of(a, b)) == null, "two free bots in town, rested, may enter - no refusal");
		check(AiSignsParty.refusal(List.of(a)) != null, "one member - refused");
		check(String.valueOf(AiSignsParty.refusal(List.of(a, with(b, "human", true)))).contains("live player"), "a live player in the party - refused");
		check(String.valueOf(AiSignsParty.refusal(List.of(a, with(b, "lab", true)))).contains("lab bot"), "a lab bot (craft or quest lab) - refused");
		check(String.valueOf(AiSignsParty.refusal(List.of(a, with(b, "serving", true)))).contains("serves"), "a companion on service - refused");
		check(String.valueOf(AiSignsParty.refusal(List.of(a, with(b, "karma", 120)))).contains("karma 120"), "a red member (karma 120) - refused");
		check(String.valueOf(AiSignsParty.refusal(List.of(a, with(b, "near", false)))).contains("not in town"), "a member not in town with the leader - refused");
		check(String.valueOf(AiSignsParty.refusal(List.of(a, with(b, "free", false)))).contains("busy"), "a busy / dead member - refused");
		check(String.valueOf(AiSignsParty.refusal(List.of(a, with(b, "rested", false)))).contains("not long ago"), "a member within its pause after an outing - refused");
		check(String.valueOf(AiSignsParty.refusal(List.of(a, with(with(b, "cata", false), "necro", false)))).contains("no dungeon"), "a member without the right to enter either kind - refused");
		check(AiSignsParty.refusal(List.of(a, with(b, "necro", false))) == null, "may enter only catacombs - not refused (the choice keeps to catacombs)");
		check(String.valueOf(AiSignsParty.refusal(List.of(with(a, "karma", 1), b))).startsWith("Aa"), "the refusal names the member");
	}

	// ---------------------------------------------------------------- the order on its own clock

	static void orderClock()
	{
		check(AiSignsParty.MEMBERS_MS < AiSignsParty.ORDER_MS, "the members are in before the order's end (" + AiSignsParty.MEMBERS_MS + " < " + AiSignsParty.ORDER_MS + ")");
		check(AiSignsParty.ORDER_MS < AiGroup.WAIT_LEADER_MS, "the leader is in before the members inside stop waiting for him (AiGroup " + AiGroup.WAIT_LEADER_MS + ")");
		check((AiSignsParty.MEMBERS_MS + AiSignsParty.STALE_SEAT_MS) < AiSignsParty.ORDER_MS, "a stale seat is dropped before the order's end");
		final AiSignsRules.Dungeon d = AiSignsRules.DUNGEONS.get(2);
		final AiSignsParty.Order o = AiSignsParty.place("Lead", List.of("Lead", "Mema", "Memb"), d, zoneOf(1, d), T0);
		check(AiSignsParty.engaged("lead") && AiSignsParty.engaged("MEMA") && AiSignsParty.engaged("Memb"), "the order seats all three (any case of the name)");
		check(!AiSignsParty.engaged("Other"), "a bot outside the order is not engaged");
		check(o.seats.get("lead").phase == AiSignsParty.Phase.WAIT, "the leader waits");
		check((o.seats.get("mema").phase == AiSignsParty.Phase.GO) && (o.seats.get("memb").phase == AiSignsParty.Phase.GO), "the members go to the guide at once");
		check(!AiSignsParty.leaderMayGo(o), "the leader does not go while members walk to the guide");
		check(AiSignsParty.overdue(o, "Mema", T0 + AiSignsParty.MEMBERS_MS) == null, "a member exactly at its time - not late");
		check(AiSignsParty.overdue(o, "Mema", T0 + AiSignsParty.MEMBERS_MS + 1) != null, "a member 1 ms after its time - late (dropped)");
		check(AiSignsParty.overdue(o, "Lead", T0 + AiSignsParty.MEMBERS_MS + 1) == null, "the leader is not late at the members' time");
		check(AiSignsParty.overdue(o, "Lead", T0 + AiSignsParty.ORDER_MS + 1) != null, "the leader not in by the order's end - late (the order is off)");
		o.seats.get("mema").phase = AiSignsParty.Phase.INSIDE;
		check(AiSignsParty.overdue(o, "Mema", T0 + AiSignsParty.ORDER_MS + 1) == null, "a member inside is never late");
		check(!AiSignsParty.leaderMayGo(o), "one member still walking - the leader waits");
		AiSignsParty.unseat(o, "Memb");
		check(AiSignsParty.leaderMayGo(o) && AiSignsParty.inside(o).equals(List.of("mema")), "the other dropped - the leader's turn, one member inside");
		check(!AiSignsParty.engaged("Memb"), "the dropped member is out of the order");
		// The leader in, then its end.
		o.seats.get("lead").phase = AiSignsParty.Phase.INSIDE;
		final AiSignsParty.Order o2 = AiSignsParty.place("Lead2", List.of("Lead2", "M1", "M2", "M3"), d, zoneOf(2, d), T0);
		for (AiSignsParty.Seat s : o2.seats.values())
		{
			s.phase = AiSignsParty.Phase.INSIDE;
		}
		check(AiSignsParty.endsOf("M3", AiSignsDungeon.OutingEnd.DEATH).isEmpty(), "a member's death ends nobody else's outing");
		check(!AiSignsParty.engaged("M3") && AiSignsParty.engaged("M1") && AiSignsParty.engaged("Lead2"), "... only its own seat goes");
		check(AiSignsParty.endsOf("M2", AiSignsDungeon.OutingEnd.PANIC).isEmpty() && !AiSignsParty.engaged("M2"), "a member's panic - only its own");
		final List<String> ends = AiSignsParty.endsOf("Lead2", AiSignsDungeon.OutingEnd.TIME);
		check(ends.equals(List.of("m1")), "the leader's time is over - the member inside ends too (" + ends + ")");
		check((o2.seats.get("m1") != null) && (o2.seats.get("m1").phase == AiSignsParty.Phase.LEAVE), "... it walks out (LEAVE)");
		check(!AiSignsParty.engaged("Lead2") && AiSignsParty.engaged("M1"), "the leader is out of the order, the member until it walked out");
		check(AiSignsParty.endsOf("M1", AiSignsDungeon.OutingEnd.TIME).isEmpty() && AiSignsParty.engaged("M1"), "the member's own endOuting from the leader's end keeps its LEAVE seat");
		AiSignsParty.unseat(o2, "M1");
		check(!AiSignsParty.engaged("M1"), "walked out - no seat");
		// Each end of the leader.
		for (AiSignsDungeon.OutingEnd end : AiSignsDungeon.OutingEnd.values())
		{
			final AiSignsParty.Order o3 = AiSignsParty.place("Lead3", List.of("Lead3", "X1", "X2"), d, zoneOf(3, d), T0);
			for (AiSignsParty.Seat s : o3.seats.values())
			{
				s.phase = AiSignsParty.Phase.INSIDE;
			}
			final List<String> e = AiSignsParty.endsOf("Lead3", end);
			final boolean all = (end == AiSignsDungeon.OutingEnd.TIME) || (end == AiSignsDungeon.OutingEnd.EMPTY) || (end == AiSignsDungeon.OutingEnd.OUTGREW) || (end == AiSignsDungeon.OutingEnd.CLOSED) || (end == AiSignsDungeon.OutingEnd.OFF);
			check(AiSignsParty.endsAll(end) == all, "endsAll(" + end + ") = " + all);
			if (all)
			{
				check((e.size() == 2) && AiSignsParty.engaged("X1") && AiSignsParty.engaged("X2"), "the leader's " + end + " - both members walk out");
			}
			else
			{
				check(e.isEmpty() && !AiSignsParty.engaged("X1") && !AiSignsParty.engaged("X2"), "the leader's own " + end + " - the members stay inside on their own outings, out of the order");
			}
			AiSignsParty.unseat(o3, "X1");
			AiSignsParty.unseat(o3, "X2");
			AiSignsParty.unseat(o3, "Lead3");
		}
		// A member of an older order seated anew.
		final AiSignsParty.Order o4 = AiSignsParty.place("Lead4", List.of("Lead4", "Mema"), d, zoneOf(4, d), T0 + 1);
		check(AiSignsParty.orderOf("Mema") == o4, "a newer order takes the member's seat");
		check(AiSignsParty.endsOf("Nobody", AiSignsDungeon.OutingEnd.TIME).isEmpty(), "a bot without a seat - nothing");
	}

	// ---------------------------------------------------------------- owner 25.12: life.ini SignsDungeons, Festival

	/** AiRoutes' stamp of the costs: grows with every costsChanged. */
	static int costsStamp() throws Exception
	{
		final Field f = AiRoutes.class.getDeclaredField("COSTS_STAMP");
		f.setAccessible(true);
		return ((AtomicInteger) f.get(null)).get();
	}

	/** The keys in life.ini of the empty work folder: default, true, false, a broken value, a missing key; what follows the first one at once. */
	static void switches() throws Exception
	{
		final Path ini = Path.of("data", "aibots", "life.ini");
		check(AiSignsDungeon.on() && AiFestival.on(), "before life.ini is read both are on");
		check(AiLife.setValue("GmShop", "true"), "life.ini is written and read");
		final String fresh = Files.readString(ini, StandardCharsets.UTF_8);
		for (String key : new String[]
		{
			"SignsDungeons",
			"Festival"
		})
		{
			final boolean dungeons = key.equals("SignsDungeons");
			final BooleanSupplier on = dungeons ? AiSignsDungeon::on : AiFestival::on;
			final BooleanSupplier other = dungeons ? AiFestival::on : AiSignsDungeon::on;
			check(fresh.contains("\r\n" + key + " = true\r\n") && on.getAsBoolean(), key + ": a new life.ini says true, on");
			check(AiLife.setValue(key, "false") && !on.getAsBoolean() && other.getAsBoolean(), key + " = false: off, the other key stays on");
			check(AiLife.setValue(key, "FALSE") && !on.getAsBoolean(), key + " = FALSE: off (any case)");
			check(AiLife.setValue(key, "true") && on.getAsBoolean(), key + " = true: on");
			for (String broken : new String[]
			{
				"maybe",
				"0",
				"no",
				""
			})
			{
				check(AiLife.setValue(key, "false") && !on.getAsBoolean() && AiLife.setValue(key, broken) && on.getAsBoolean(), key + " = \"" + broken + "\": on (only the word false switches off)");
			}
			// An old life.ini without the key: on, the key is appended with its comment.
			check(AiLife.setValue(key, "false") && !on.getAsBoolean(), key + ": off before the key is lost");
			Files.writeString(ini, "GmShop = true\r\n", StandardCharsets.UTF_8);
			check(AiLife.setValue("GmShop", "true") && on.getAsBoolean() && other.getAsBoolean(), key + " missing in an old life.ini: on");
			final String grown = Files.readString(ini, StandardCharsets.UTF_8);
			check(grown.contains(key + " = true") && grown.contains("# Owner 25.12: the bots' outings of the Seven Signs"), key + ": appended to the old file with the comment");
		}
		// The journeys: no entrance through a guide while the dungeons are off, for the planner and for a bot alike; the caches dropped once a change.
		final AiJourney.Link entrance = AiJourney.builtInLinks().get(0);
		check(AiJourney.open(entrance, null), "SignsDungeons = true: the entrance of " + entrance.label() + " is open for the planner");
		int stamp = costsStamp();
		check(AiLife.setValue("SignsDungeons", "false") && (costsStamp() > stamp), "SignsDungeons true -> false: the cached roads are dropped");
		int open = 0;
		for (AiJourney.Link l : AiJourney.builtInLinks())
		{
			open += AiJourney.open(l, null) ? 1 : 0;
		}
		check(open == 0, "SignsDungeons = false: none of the " + AiJourney.builtInLinks().size() + " entrances is open");
		stamp = costsStamp();
		check(AiLife.setValue("SignsDungeons", "false") && AiLife.setValue("Festival", "false") && (costsStamp() == stamp), "the same value again, the festival's key - the caches stay");
		check(AiLife.setValue("SignsDungeons", "true") && (costsStamp() > stamp) && AiJourney.open(entrance, null), "SignsDungeons false -> true: the caches dropped, the entrance is open again");
		check(AiLife.setValue("Festival", "true") && AiFestival.on(), "both on again");
		// Which team is let go.
		check(!AiFestival.released(true, false, false, false) && !AiFestival.released(true, true, true, true), "the festival on - no team is let go");
		check(AiFestival.released(false, false, false, false), "off: a team on its way to the priest or in the hall - let go");
		check(AiFestival.released(false, false, true, false), "off: signed up, the festival not begun - let go");
		check(!AiFestival.released(false, false, true, true), "off: signed up and the festival has begun - it is played");
		check(!AiFestival.released(false, true, false, true) && !AiFestival.released(false, true, false, false), "off: played or being played - to the end, with the score");
	}

	/** The rules of the two keys in the sources (name - text); empty = every rule holds. */
	static List<String> switchWiring(Map<String, String> src)
	{
		final List<String> fails = new ArrayList<>();
		final String dungeon = src.get("AiSignsDungeon.java");
		final String party = src.get("AiSignsParty.java");
		final String crew = src.get("AiSignsCrew.java");
		final String fest = src.get("AiFestival.java");
		final String life = src.get("AiLife.java");
		// O1: the first question of the choice, before the pause is set: no way out of the three starts.
		final String pick = body(dungeon, "static AiSigns.Job pick(AiBot bot, Player me)");
		final int ask = pick.indexOf("if (!on() || ");
		if ((ask < 0) || (ask > pick.indexOf("o.nextOuting = now + AiSignsTactic.LOOK_MS")) || (ask > pick.indexOf("AiSignsCrew.joins(")))
		{
			fails.add("O1 AiSignsDungeon.pick: off - nothing starts, the pause is not touched");
		}
		// O2: the other doors: the entrances of the journeys, the guest's window, the button of a job already on its way, the buffs before it.
		if (!dungeon.contains("COND_SEVEN_SIGNS, (player, link) -> on() && ("))
		{
			fails.add("O2 the condition of the ENTER legs");
		}
		if (!body(dungeon, "private static AiJourney.EnterStep guestEnter(").contains("on() ? AiSignsRules.whyNot(me, d.necro()) : OutingEnd.OFF.words"))
		{
			fails.add("O2b guestEnter");
		}
		if (!body(dungeon, "static AiSigns.Job guideJob(").contains("!on() ? OutingEnd.OFF.words : enter("))
		{
			fails.add("O2c guideJob: the button");
		}
		if (!body(dungeon, "static boolean busy(AiBot bot)").contains("if (!on() || "))
		{
			fails.add("O2d busy: the buffs before an outing are dropped");
		}
		// O3: the bots inside leave by the ordinary end; the end itself does not ask the key.
		if (!body(dungeon, "static void outingTick(").contains("!on() ? OutingEnd.OFF : outingEnd("))
		{
			fails.add("O3 outingTick: off ends the outing");
		}
		if (!body(dungeon, "private static void guestWatch(").contains("if (on() && AiSignsRules.canEnter("))
		{
			fails.add("O3b guestWatch: off sends the guest out");
		}
		if (Pattern.compile("\\bon\\(\\)").matcher(body(dungeon, "static void endOuting(")).find())
		{
			fails.add("O3c endOuting asks the key");
		}
		// O4: a party's order on the way is off; the seats inside and walking out are served before the question.
		final String tick = body(party, "static boolean tick(AiBot bot, Player me)");
		final int off = tick.indexOf("final boolean off = !AiSignsDungeon.on();");
		if ((off < 0) || !tick.contains("if (off || me.isDead()") || (off < tick.indexOf("return leaveTick(bot, me, o);")) || (off < tick.indexOf("if (s.phase == Phase.INSIDE)")))
		{
			fails.add("O4 AiSignsParty.tick: the order is off, the members inside are led out first");
		}
		// O5: a crew at the guide breaks up before anything else of its tick.
		final String crewTick = body(crew, "static boolean tick(AiBot bot, Player me)");
		final int broken = crewTick.indexOf("if (!AiSignsDungeon.on())\n\t\t{\n\t\t\tdrop(bot, me, AiSignsDungeon.OutingEnd.OFF.key);");
		if ((broken < 0) || (broken > crewTick.indexOf("AiCompanion.serving(bot)")))
		{
			fails.add("O5 AiSignsCrew.tick: the crew breaks up");
		}
		// O6: the festival: the teams let go by one rule in both ticks, none formed; the pause of the coordinator is not touched.
		final String coordinate = body(fest, "static void coordinate()");
		final int none = coordinate.indexOf("if (!on() || !ss.isCompetitionPeriod()");
		if ((none < 0) || (none > coordinate.indexOf("_lastCycle = ")) || (none > coordinate.indexOf("form(ss);")))
		{
			fails.add("O6 AiFestival.coordinate: no team is formed");
		}
		final String rule = "released(on(), t.started, t.stage == Stage.SIGNED, fest.isFestivalInitialized())";
		final int free = coordinate.indexOf(rule);
		if ((free < 0) || (free > none))
		{
			fails.add("O6b AiFestival.coordinate: the teams are let go");
		}
		final String festTick = body(fest, "static boolean tick(AiBot bot, Player me)");
		if ((festTick.indexOf(rule) < festTick.indexOf("return scoreTick(")) || (festTick.indexOf(rule) > festTick.indexOf("switch (t.stage)")))
		{
			fails.add("O6c AiFestival.tick: let go after the arena and the score, before the road");
		}
		// O7: the way out of the Oracle's hall and the town business know nothing of the keys.
		for (String f : new String[]
		{
			"AiClosedPlace.java",
			"AiSigns.java",
			"AiSignsTrade.java",
			"AiSignsMammon.java",
			"AiManor.java",
			"AiManorTown.java"
		})
		{
			final String text = src.get(f);
			if (text.contains("AiSignsDungeon.on()") || text.contains("AiFestival.on()") || text.contains("AiLife.signsDungeons()") || text.contains("AiLife.festival()"))
			{
				fails.add("O7 " + f + " asks the keys of the outings");
			}
		}
		// O8: life.ini: a local while the file is read, the field written once after it, then the cached roads.
		final String read = body(life, "private static void readConfig()");
		if ((count(read, "_signsDungeons = ") != 1) || (count(read, "_festival = ") != 1) || (read.indexOf("_signsDungeons = signsDungeons;") < read.indexOf("Files.readAllLines(")) || (read.indexOf("_festival = festival;") < read.indexOf("Files.readAllLines(")))
		{
			fails.add("O8 AiLife.readConfig: each field is written once, after the file");
		}
		if ((read.indexOf("dungeonRoads();") < read.indexOf("_signsDungeons = signsDungeons;")) || !body(life, "private static void dungeonRoads()").contains("AiRoutes.costsChanged();"))
		{
			fails.add("O8b AiLife.readConfig: the cached roads are dropped after the field is written");
		}
		return fails;
	}

	// ---------------------------------------------------------------- wiring by the text of the sources

	static String body(String src, String head)
	{
		final int at = src.indexOf(head);
		if (at < 0)
		{
			return "";
		}
		final int open = src.indexOf('{', at);
		int depth = 0;
		for (int i = open; i < src.length(); i++)
		{
			final char ch = src.charAt(i);
			if (ch == '{')
			{
				depth++;
			}
			else if ((ch == '}') && (--depth == 0))
			{
				return src.substring(at, i + 1);
			}
		}
		return src.substring(at);
	}

	/** The failures of the wiring rules on these sources (name - text); empty = every rule holds. */
	static List<String> wiring(Map<String, String> src)
	{
		final List<String> fails = new ArrayList<>();
		final String party = src.get("AiSignsParty.java");
		final String dungeon = src.get("AiSignsDungeon.java");
		final String signs = src.get("AiSigns.java");
		final String rules = src.get("AiSignsRules.java");
		// W1: the logic file imports only java.* and the getter types Player / ZoneId (as AiMeet).
		final Matcher im = Pattern.compile("(?m)^import\\s+([\\w.]+);").matcher(party);
		while (im.find())
		{
			final String i = im.group(1);
			if (!i.startsWith("java.") && !i.equals("org.l2jmobius.gameserver.entity.actor.Player") && !i.equals("org.l2jmobius.gameserver.entity.zone.ZoneId"))
			{
				fails.add("W1 AiSignsParty imports " + i);
			}
		}
		// W2: no core calls in the logic file, nobody moved past the guide.
		for (String banned : new String[]
		{
			"World.",
			"teleToLocation",
			"setIn7sDungeon",
			"getAI()",
			"ThreadPool",
			"setXYZ",
			"jumpTo(",
			"dungeonAt("
		})
		{
			if (party.contains(banned))
			{
				fails.add("W2 AiSignsParty uses " + banned);
			}
		}
		// W3: the new driver yields to the fight, the flight and the sweep.
		final String tick = body(party, "static boolean tick(AiBot bot, Player me)");
		for (String yield : new String[]
		{
			"bot.getHunt().sweeping()",
			"bot.getCombat().isFighting()",
			"bot.getHunt().isFleeing()",
			"bot.isEscaping()"
		})
		{
			if (!tick.contains(yield))
			{
				fails.add("W3 AiSignsParty.tick does not yield to " + yield);
			}
		}
		// W4: the solo refusal of a party is gone; only a leader that may lead orders.
		final String pick = body(dungeon, "static AiSigns.Job pick(AiBot bot, Player me)");
		if (pick.contains("me.isInParty() ||") || !pick.contains("me.isInParty() && !AiSignsParty.mayLead(bot, me)") || !pick.contains("AiSignsParty.order(bot, me)"))
		{
			fails.add("W4 AiSignsDungeon.pick: the party branch");
		}
		if (!pick.contains("(now < o.nextOuting)") || !pick.contains("o.nextOuting = now + AiSignsTactic.LOOK_MS") || !pick.contains("(!o.buffsDue || me.isInParty()) && !(AiSignsTactic.goes(bot.getName(), now) && (Rnd.get(2) == 0))") || !pick.contains("me.getKarma() != 0"))
		{
			fails.add("W4b AiSignsDungeon.pick: the pause, the roll, the karma for the party too");
		}
		if (pick.indexOf("o.nextOuting = now + OUTING_GAP_MS") > pick.indexOf("AiSignsParty.order(bot, me)"))
		{
			fails.add("W4c AiSignsDungeon.pick: the pause is set after the order");
		}
		// W5: the tick of the order runs every brain tick, out of the rift only.
		final String rift = body(dungeon, "static boolean riftTick(AiBot bot, Player me)");
		final int outOfRift = rift.indexOf("if (!AiSignsRules.inRift(");
		final int call = rift.indexOf("return AiSignsParty.tick(bot, me);");
		final int companion = rift.indexOf("AiCompanion.serving(bot)");
		if ((outOfRift < 0) || (call < outOfRift) || (companion < call))
		{
			fails.add("W5 AiSignsDungeon.riftTick: AiSignsParty.tick in the out-of-the-rift branch");
		}
		// W6: the one end of an outing tells the party, after the quiet second call returned.
		final String end = body(dungeon, "static void endOuting(AiBot bot, Player me, OutingEnd end, String detail)");
		if (!end.contains("AiSignsParty.ended(bot, end);") || (end.indexOf("AiSignsParty.ended(bot, end);") < end.indexOf("bot.getHunt().leaveDungeon();")))
		{
			fails.add("W6 AiSignsDungeon.endOuting: AiSignsParty.ended after the outing really ended");
		}
		// W7: one choice for solo and party.
		final String job = body(dungeon, "private static AiSigns.Job outingJob(AiBot bot, Player me)");
		if (!job.contains("AiSignsParty.choose(AiSignsParty.candidates()") || dungeon.contains("AiData.dungeonZones()") || !party.contains("AiData.dungeonZones()"))
		{
			fails.add("W7 one choice (AiSignsParty.choose) for solo and party");
		}
		if (!body(dungeon, "static int dungeonFit(int level, int work").contains("AiSignsParty.dungeonFit(level, work, work,"))
		{
			fails.add("W7b AiSignsDungeon.dungeonFit is the solo form of AiSignsParty.dungeonFit");
		}
		// W8: a seat holds the bot for the dungeon.
		if (!body(dungeon, "static boolean busy(AiBot bot)").contains("AiSignsParty.engaged(bot.getName())"))
		{
			fails.add("W8 AiSignsDungeon.busy: AiSignsParty.engaged");
		}
		// W9: in only through the guide's window and button.
		final String guide = body(dungeon, "static AiSigns.Job guideJob(AiBot bot, AiSignsRules.Dungeon d, AiData.Zone zone)");
		if (!tick.contains("AiSignsDungeon.guideJob(bot, o.dungeon, o.zone)") || !guide.contains("enter(bot, p, d, zone), true)"))
		{
			fails.add("W9 the seat goes in only by the guide job (window stop, AiSignsDungeon.enter)");
		}
		if (!body(signs, "static boolean runJob(AiBot bot, Player me)").contains("jobTick(bot, me, st, job)") || !body(signs, "private static boolean jobTick(").contains("AiAct.dialogSince(bot, job.clickedAt)"))
		{
			fails.add("W9b AiSigns.runJob runs the window stop engine (waits for the window)");
		}
		// W10: the rift stays closed: the party file never touches it, the rules keep their TEMPORARY marks.
		if (party.contains("inRift") || party.contains("RIFT_") || party.contains("riftEntry") || party.contains("riftPost"))
		{
			fails.add("W10 AiSignsParty touches the rift");
		}
		if ((count(rules, "TEMPORARY (owner quiz 06.12)") != 6) || (count(dungeon, "TEMPORARY (owner quiz 06.12)") != 2))
		{
			fails.add("W10b the TEMPORARY marks of the rift (6 in AiSignsRules, 2 in AiSignsDungeon)");
		}
		// W11: who does not lead.
		final String lead = body(party, "static boolean mayLead(AiBot bot, Player me)");
		for (String rule : new String[]
		{
			"bot.getGroup().leadsHunt()",
			"AiGroup.humanIn(me.getParty()) == null",
			"!AiCraftLab.isLab(bot.getName())",
			"!AiQuestLab.is(bot.getName())",
			"!AiCompanion.serving(bot)"
		})
		{
			if (!lead.contains(rule))
			{
				fails.add("W11 AiSignsParty.mayLead without " + rule);
			}
		}
		final String facts = body(party, "private static Member facts(Player m, Player leader, long now)");
		if (!facts.contains("m.getKarma()") || !facts.contains("AiSignsRules.canEnter(m, false)") || !facts.contains("AiSignsRules.canEnter(m, true)") || !facts.contains("AiCompanion.serving(b)") || !facts.contains("AiQuestLab.is(m.getName())") || !facts.contains("AiSignsDungeon.rested(b, now)"))
		{
			fails.add("W11b AiSignsParty.facts: karma, the right to enter, service, lab, pause");
		}
		// W12: the body file does not grow.
		final long lines = dungeon.lines().count();
		if (lines > 849)
		{
			fails.add("W12 AiSignsDungeon.java has " + lines + " lines (849 before)");
		}
		fails.addAll(switchWiring(src));
		return fails;
	}

	static int count(String text, String what)
	{
		int n = 0;
		for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + 1))
		{
			n++;
		}
		return n;
	}

	static Map<String, String> spoil(Map<String, String> src, String file, String from, String to)
	{
		final Map<String, String> copy = new HashMap<>(src);
		final String text = copy.get(file);
		if (!text.contains(from))
		{
			throw new IllegalStateException("the spoil does not apply: " + file + " has no " + from);
		}
		copy.put(file, text.replace(from, to));
		return copy;
	}

	static void wiringChecks(Path srcDir) throws Exception
	{
		final Map<String, String> src = new HashMap<>();
		for (String f : new String[]
		{
			"AiSignsParty.java",
			"AiSignsDungeon.java",
			"AiSigns.java",
			"AiSignsRules.java",
			"AiSignsCrew.java",
			"AiSignsTrade.java",
			"AiSignsMammon.java",
			"AiFestival.java",
			"AiClosedPlace.java",
			"AiManor.java",
			"AiManorTown.java",
			"AiLife.java"
		})
		{
			src.put(f, Files.readString(srcDir.resolve(f), StandardCharsets.UTF_8).replace("\r\n", "\n"));
		}
		final List<String> real = wiring(src);
		check(real.isEmpty(), "wiring on the real sources: " + (real.isEmpty() ? "every rule holds" : real));
		final Object[][] spoils =
		{
			{ "AiSignsParty.java", "bot.getHunt().sweeping() || ", "", "W3" },
			{ "AiSignsDungeon.java", "(me.isInParty() && !AiSignsParty.mayLead(bot, me))", "me.isInParty()", "W4" },
			{ "AiSignsParty.java", "import org.l2jmobius.gameserver.entity.zone.ZoneId;", "import org.l2jmobius.gameserver.entity.zone.ZoneId;\nimport org.l2jmobius.gameserver.entity.World;", "W1" },
			{ "AiSignsDungeon.java", "AiSignsParty.ended(bot, end);", "", "W6" },
			{ "AiSignsParty.java", "s.job = AiSignsDungeon.guideJob(bot, o.dungeon, o.zone);", "me.teleToLocation(o.dungeon.x(), o.dungeon.y(), o.dungeon.z());", "W2" },
			{ "AiSignsParty.java", " && (AiGroup.humanIn(me.getParty()) == null)", "", "W11" },
			{ "AiSignsDungeon.java", "return AiSignsParty.tick(bot, me);", "return false;", "W5" },
			{ "AiSignsDungeon.java", "(!o.buffsDue || me.isInParty()) && !(AiSignsTactic.goes(", "!o.buffsDue && !(AiSignsTactic.goes(", "W4b" },
			{ "AiSignsParty.java", "m.getKarma(), near", "0, near", "W11b" },
			{ "AiSignsRules.java", "// TEMPORARY (owner quiz 06.12): remove when the Dimensional Rift is implemented.\n", "", "W10b" },
			{ "AiSignsDungeon.java", "if (!on() || (now < o.nextOuting)", "if ((now < o.nextOuting)", "O1" },
			{ "AiSignsDungeon.java", "(player, link) -> on() && (", "(player, link) -> (", "O2" },
			{ "AiSignsDungeon.java", "on() ? AiSignsRules.whyNot(me, d.necro()) : OutingEnd.OFF.words", "AiSignsRules.whyNot(me, d.necro())", "O2b" },
			{ "AiSignsDungeon.java", "!on() ? OutingEnd.OFF.words : enter(", "enter(", "O2c" },
			{ "AiSignsDungeon.java", "if (!on() || ((System", "if (((System", "O2d" },
			{ "AiSignsDungeon.java", "!on() ? OutingEnd.OFF : outingEnd(", "outingEnd(", "O3" },
			{ "AiSignsDungeon.java", "if (on() && AiSignsRules.canEnter(", "if (AiSignsRules.canEnter(", "O3b" },
			{ "AiSignsDungeon.java", "me.setIn7sDungeon(false);\n\t\t}\n\t\tfinal String name", "me.setIn7sDungeon(!on());\n\t\t}\n\t\tfinal String name", "O3c" },
			{ "AiSignsParty.java", "if (off || me.isDead()", "if (me.isDead()", "O4" },
			{ "AiSignsCrew.java", "if (!AiSignsDungeon.on())", "if (false)", "O5" },
			{ "AiFestival.java", "if (!on() || !ss.isCompetitionPeriod()", "if (!ss.isCompetitionPeriod()", "O6" },
			{ "AiFestival.java", "else if (released(on(), t.started, t.stage == Stage.SIGNED, fest.isFestivalInitialized()))", "else if (false)", "O6b" },
			{ "AiFestival.java", "\t\tif (released(on(), t.started, t.stage == Stage.SIGNED, fest.isFestivalInitialized()))\n\t\t{\n\t\t\tdissolve(t, OFF); // In", "\t\tif (false)\n\t\t{\n\t\t\tdissolve(t, OFF); // In", "O6c" },
			{ "AiClosedPlace.java", "AiFestival.busy(bot) || ", "!AiFestival.on() || AiFestival.busy(bot) || ", "O7" },
			{ "AiLife.java", "boolean festival = FESTIVAL_DEFAULT;", "boolean festival = FESTIVAL_DEFAULT;\n\t\t\t_festival = FESTIVAL_DEFAULT;", "O8" },
			{ "AiLife.java", "\t\t\tAiRoutes.costsChanged();", "", "O8b" }
		};
		for (Object[] s : spoils)
		{
			final List<String> f = wiring(spoil(src, (String) s[0], (String) s[1], (String) s[2]));
			final boolean caught = f.stream().anyMatch(x -> x.startsWith(s[3] + " "));
			check(caught, "spoil caught (" + s[3] + "): " + s[0] + " without \"" + ((String) s[1]).replace("\n", " ") + "\"");
		}
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			fitRule();
			choice();
			noRift();
			refusals();
			orderClock();
			switches();
			wiringChecks(Path.of(args.length > 0 ? args[0] : "src/aibots"));
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			bad++;
		}
		System.out.println(bad == 0 ? "SIGNS PARTY TEST ALL OK (" + ok + ")" : "SIGNS PARTY TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(code);
	}
}
