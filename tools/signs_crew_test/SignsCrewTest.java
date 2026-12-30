package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ADR-0101 harness (owner 23.12: "the bots of a fitting level gather a pack for the catacombs themselves - from 5, a healer and a tank for
 * sure; everybody buffed before the entrance; inside they pull 1-2 monsters and never walk into the crowd of a room; they leave
 * together"): AiSignsCrew. No game, no database, no KB: the readiness of a crew on numbers (four without a healer - no; five with a
 * healer and a tank - yes), the seat kept for the missing roles, one dungeon for the spread of levels by the rule of dungeonFit, the
 * reason handed to AiGroup, the buffs before the order, the pull rule (1-2 monsters, a crowd of more - wait), the sign-up filters, the
 * clock of a sign; the wiring by the text of the sources and spoiled copies of them (every spoil must be caught).
 * <p>
 * Run by {@code tools\signs_crew_test\run.ps1}; the first argument - the folder of the module's sources. The last line:
 * {@code SIGNS CREW TEST ALL OK (N)}, exit code 0.
 */
public class SignsCrewTest
{
	static int ok;
	static int bad;

	static final long T0 = 1_000_000_000L;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("  FAIL " + what);
		}
	}

	/** A zone of the dungeon by its own levels (the median in the middle) - as SignsPartyTest and the KB's dungeon zones. */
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

	// ---------------------------------------------------------------- the crew on numbers

	static void readiness()
	{
		System.out.println("R the readiness of a crew");
		check(String.valueOf(AiSignsCrew.readiness(4, 0, 1, 0)).equals("4 of 5"), "four without a healer - not ready (\"4 of 5\")");
		check(AiSignsCrew.readiness(4, 1, 1, 0) != null, "four with a healer and a tank - still not ready (from five)");
		check(AiSignsCrew.readiness(5, 1, 1, 0) == null, "five with a healer and a tank - ready");
		check(String.valueOf(AiSignsCrew.readiness(5, 0, 1, 0)).equals("no healer"), "five without a healer - not ready");
		check(String.valueOf(AiSignsCrew.readiness(5, 1, 0, 0)).equals("no tank"), "five without a tank - not ready");
		check(String.valueOf(AiSignsCrew.readiness(5, 2, 1, 1)).contains("not at the guide"), "five with the roles, one not at the guide - not ready");
		check(AiSignsCrew.readiness(9, 2, 2, 0) == null, "nine with the roles - ready");
		// Owner quiz 28.12: the healer or the tank did not come in three minutes - the crew goes as it is, if its make-up may.
		final long role = AiSignsCrew.ROLE_WAIT_MS;
		final AiCrewMemory.Verdict fresh = AiCrewMemory.Verdict.NEW;
		check((role == (3 * 60_000L)) && (AiSignsCrew.STACK_WAIT_MS < role) && (AiSignsCrew.SMALL_CREW == 2), "the missing role is waited for three minutes, a remembered stack less, a crew is two and more");
		check(String.valueOf(AiSignsCrew.readiness(6, 0, 1, 0, role, true, fresh, false)).equals("no healer"), "six without a healer, three minutes sharp - still waits");
		check(AiSignsCrew.readiness(6, 0, 1, 0, role + 1, true, fresh, false) == null, "six without a healer, past three minutes - goes as it is");
		check(AiSignsCrew.readiness(8, 1, 0, 0, role + 1, true, fresh, false) == null, "eight without a tank, past three minutes - goes as it is");
		check(String.valueOf(AiSignsCrew.readiness(3, 0, 1, 0, role, true, fresh, false)).equals("3 of 5"), "three, three minutes sharp - still gathers");
		check(AiSignsCrew.readiness(3, 0, 1, 0, role + 1, true, fresh, false) == null, "three with a tank, past three minutes - go by three");
		check(AiSignsCrew.readiness(2, 0, 0, 0, role + 1, true, fresh, false) == null, "two with a mage, past three minutes - go by two");
		check(AiSignsCrew.readiness(1, 0, 1, 0, role + 1, true, fresh, false) != null, "one is no crew");
		check(String.valueOf(AiSignsCrew.readiness(2, 0, 0, 0, role + 1, false, fresh, false)).startsWith("fighters alone"), "two plain fighters (\"two poor rogues\") - do not go");
		check(String.valueOf(AiSignsCrew.readiness(6, 0, 0, 0, role + 1, false, AiCrewMemory.Verdict.STACK, false)).startsWith("fighters alone") == false, "... unless that make-up is a remembered stack");
		check(String.valueOf(AiSignsCrew.readiness(4, 0, 1, 0, role + 1, true, AiCrewMemory.Verdict.BAD, false)).startsWith("this make-up died before"), "a make-up remembered as bad - waits for one more member");
		check(AiSignsCrew.readiness(4, 0, 1, 0, role + 1, true, AiCrewMemory.Verdict.BAD, true) == null, "... but the one crew in a few tries it again");
		check(AiSignsCrew.readiness(5, 1, 1, 0, 0, true, AiCrewMemory.Verdict.BAD, false) == null, "the full crew goes whatever the memory says");
		check(AiSignsCrew.readiness(3, 0, 0, 0, AiSignsCrew.STACK_WAIT_MS + 1, true, AiCrewMemory.Verdict.STACK, false) == null, "a remembered stack of three goes after a minute");
		check(AiSignsCrew.readiness(3, 0, 0, 0, AiSignsCrew.STACK_WAIT_MS, true, AiCrewMemory.Verdict.STACK, false) != null, "... not before");
		check(AiSignsCrew.readiness(3, 0, 0, 0, AiSignsCrew.STACK_WAIT_MS + 1, true, AiCrewMemory.Verdict.FAIR, false) != null, "a fair make-up waits the three minutes");
		check(String.valueOf(AiSignsCrew.readiness(6, 0, 1, 1, role + 1, true, fresh, false)).contains("not at the guide"), "past three minutes, one not at the guide - waits for him");
		memory();
	}

	/** ADR-1003: what the crews remember of their make-ups. */
	static void memory()
	{
		final List<AiPartyMix.Unit> two = List.of(new AiPartyMix.Unit(7, 30, false), new AiPartyMix.Unit(7, 31, false)); // Two rogues.
		final List<AiPartyMix.Unit> mix = List.of(new AiPartyMix.Unit(4, 30, false), new AiPartyMix.Unit(11, 31, true), new AiPartyMix.Unit(7, 31, false)); // A knight, a wizard, a rogue.
		check(AiCrewMemory.key(mix).equals("T1 H0 N1 F1 C0 B0") && AiCrewMemory.key(two).equals("T0 H0 N0 F2 C0 B0"), "the key of a make-up counts the kinds: " + AiCrewMemory.key(mix));
		check(!AiCrewMemory.mixed(two) && AiCrewMemory.mixed(mix), "two rogues are fighters alone; a knight, a wizard and a rogue are mixed");
		check(AiCrewMemory.verdict(0, 0) == AiCrewMemory.Verdict.NEW, "never tried - new");
		check(AiCrewMemory.verdict(0, AiCrewMemory.MIN_SAMPLES - 1) == AiCrewMemory.Verdict.NEW, "five deaths - still an experiment");
		check(AiCrewMemory.verdict(1, 5) == AiCrewMemory.Verdict.BAD, "one of six lived - bad");
		check(AiCrewMemory.verdict(3, 3) == AiCrewMemory.Verdict.FAIR, "half lived - fair");
		check(AiCrewMemory.verdict(5, 1) == AiCrewMemory.Verdict.STACK, "five of six lived - a remembered stack");
		check(Boolean.FALSE.equals(AiCrewMemory.sample("death", 2)) && Boolean.FALSE.equals(AiCrewMemory.sample("panic", 9)), "died or fled early - a bad sample");
		check(Boolean.TRUE.equals(AiCrewMemory.sample("death", AiCrewMemory.GOOD_MINUTES)), "died after ten minutes inside - a good sample");
		check(Boolean.TRUE.equals(AiCrewMemory.sample("time is over", 3)) && Boolean.TRUE.equals(AiCrewMemory.sample("empty everywhere", 1)), "left by its own will - a good sample");
		check((AiCrewMemory.sample("other", 1) == null) && (AiCrewMemory.sample("dungeons are switched off", 1) == null), "thrown out or switched off early - says nothing");
		for (AiSignsDungeon.OutingEnd e : AiSignsDungeon.OutingEnd.values())
		{
			final Boolean b = AiCrewMemory.sample(e.key, 0);
			final boolean want = (e == AiSignsDungeon.OutingEnd.DEATH) || (e == AiSignsDungeon.OutingEnd.PANIC) ? Boolean.FALSE.equals(b) : (e == AiSignsDungeon.OutingEnd.TIME) || (e == AiSignsDungeon.OutingEnd.OUTGREW) || (e == AiSignsDungeon.OutingEnd.EMPTY) || (e == AiSignsDungeon.OutingEnd.TRIP) ? Boolean.TRUE.equals(b) : b == null;
			check(want, "the end \"" + e.key + "\" is read as the memory expects");
		}
		int retry = 0;
		for (int i = 0; i < 800; i++)
		{
			retry += AiCrewMemory.retries("Bot" + i, 1_000_000L + (i * 7919L)) ? 1 : 0;
		}
		check((retry > 50) && (retry < 160), "about one crew in " + AiCrewMemory.RETRY_ONE_IN + " tries a bad make-up again (" + retry + " of 800)");
		check(AiCrewMemory.retries("Abc", 5) == AiCrewMemory.retries("abc", 5), "the same crew gets the same answer every tick");
		// The file: samples are kept over a restart.
		AiCrewMemory._file = java.nio.file.Path.of("crew_mix_test.txt");
		try
		{
			java.nio.file.Files.deleteIfExists(AiCrewMemory._file);
		}
		catch (java.io.IOException e)
		{
			throw new IllegalStateException(e);
		}
		AiCrewMemory.reset();
		final String k = AiCrewMemory.key(mix);
		check(AiCrewMemory.verdict(k) == AiCrewMemory.Verdict.NEW, "an empty memory - every make-up is new");
		final long t0 = 1_000_000_000L;
		AiCrewMemory.started(List.of("A", "B", "C", "D", "E", "F"), k, t0);
		for (String n : List.of("A", "B", "C", "D", "E", "F"))
		{
			AiCrewMemory.entered(n, true, t0); // The review of 29.12 (third look): the run is counted from the entrance with the party.
		}
		for (String n : List.of("a", "B", "C", "D", "E"))
		{
			AiCrewMemory.ended(n, "death", t0 + 120_000);
		}
		check(AiCrewMemory.verdict(k) == AiCrewMemory.Verdict.NEW, "five members died - five samples, still new");
		AiCrewMemory.ended("F", "other", t0 + 120_000);
		check(AiCrewMemory.verdict(k) == AiCrewMemory.Verdict.NEW, "a member thrown out gives no sample");
		AiCrewMemory.ended("F", "death", t0 + 120_000);
		check(AiCrewMemory.verdict(k) == AiCrewMemory.Verdict.NEW, "a member's second end is not counted");
		AiCrewMemory.started(List.of("H", "I", "J"), k, t0);
		AiCrewMemory.ended("H", "death", t0 + 60_000);
		AiCrewMemory.entered("I", false, t0 + 60_000);
		AiCrewMemory.ended("I", "death", t0 + 120_000);
		AiCrewMemory.entered("J", true, t0 + AiCrewMemory.ENTER_MS + 1);
		AiCrewMemory.ended("J", "death", t0 + AiCrewMemory.ENTER_MS + 60_000);
		check(AiCrewMemory.verdict(k) == AiCrewMemory.Verdict.NEW, "review 29.12 (3): ordered but never inside, inside alone, inside too late - no sample of the make-up");
		AiCrewMemory.started(List.of("G"), k, t0);
		AiCrewMemory.entered("G", true, t0 + 600_000);
		AiCrewMemory.ended("G", "panic", t0 + 660_000);
		check(AiCrewMemory.verdict(k) == AiCrewMemory.Verdict.BAD, "the sixth death - the make-up is bad");
		AiCrewMemory.ended("Stranger", "death", t0);
		AiCrewMemory.reset();
		check((AiCrewMemory.verdict(k) == AiCrewMemory.Verdict.BAD) && AiCrewMemory.told(k).equals("0 good, 6 bad"), "the memory is read back from the file: " + AiCrewMemory.told(k));
		for (int i = 0; i < 200; i++)
		{
			AiCrewMemory.add(k, true);
		}
		check(AiCrewMemory.verdict(k) == AiCrewMemory.Verdict.STACK, "new good runs outweigh the old deaths: " + AiCrewMemory.told(k));
	}

	static void levels()
	{
		System.out.println("L one dungeon for the spread of levels (the rule of AiSignsParty.dungeonFit)");
		final List<AiSignsParty.Pick> cands = allCands();
		check(AiSignsCrew.fitsLevels(cands, new int[] { 30, 31, 32, 33, 34 }, new int[] { 28, 30, 31, 32, 34 }), "Lv 30-34 / working 28-34 - the Catacomb of the Heretic (30-40) fits");
		check(!AiSignsCrew.fitsLevels(cands, new int[] { 20, 30, 45, 40, 41 }, new int[] { 20, 30, 45, 40, 41 }), "Lv 20 and 45 in one crew - no dungeon fits both");
		check(AiSignsCrew.fitsLevels(cands, new int[] { 55, 56, 57, 58, 58 }, new int[] { 53, 55, 56, 56, 58 }), "Lv 55-58 - a dungeon of 50-60 fits");
		check(!AiSignsCrew.fitsLevels(cands, new int[0], new int[0]), "no members - nothing fits");
		check(!AiSignsCrew.fitsLevels(cands, new int[] { 40 }, new int[] { 40, 41 }), "levels and working levels of different lengths - refused");
		// Brute force: fitsLevels = "some candidate has dungeonFit >= 0 by the youngest working level and the oldest level".
		int cases = 0;
		int differ = 0;
		for (int low = 18; low <= 80; low += 2)
		{
			for (int spread = 0; spread <= 12; spread += 3)
			{
				for (int lag = 0; lag <= 6; lag += 3)
				{
					final int[] lv = { low, low + (spread / 2), low + spread, low + 1, low + spread };
					final int[] wk = { low - lag, low + (spread / 2) - lag, low + spread, low + 1, low + spread - lag };
					int top = 0;
					int wLow = Integer.MAX_VALUE;
					int wHigh = 0;
					for (int i = 0; i < lv.length; i++)
					{
						top = Math.max(top, lv[i]);
						wLow = Math.min(wLow, wk[i]);
						wHigh = Math.max(wHigh, wk[i]);
					}
					boolean any = false;
					for (AiSignsParty.Pick c : cands)
					{
						any |= AiSignsParty.dungeonFit(top, wLow, wHigh, c.zone().lvlMin(), Math.min(c.zone().lvlMax(), c.dungeon().maxLevel()), c.zone().lvlMedian()) >= 0;
					}
					cases++;
					differ += any == AiSignsCrew.fitsLevels(cands, lv, wk) ? 0 : 1;
				}
			}
		}
		check((differ == 0) && (cases > 300), "fitsLevels = the dungeonFit rule over " + cases + " crews (" + differ + " differ)");
	}

	static void reason()
	{
		System.out.println("W the reason for AiGroup, the registry");
		check(AiSignsCrew.WHY.contains("Семи Печатей") && !AiSignsCrew.WHY.equals(AiGroup.TOGETHER), "the crew post has its own reason (not \"together\")");
		AiSignsCrew.release(List.of("CrewA", "CrewB", "CrewC"));
		check(!AiSignsCrew.signed("CrewA") && !AiSignsCrew.gathering("CrewA"), "not signed - not gathering");
		final AiSignsCrew.Sign a = AiSignsCrew.sign("CrewA", 100, 200, -300, T0);
		AiSignsCrew.sign("crewb", 110, 210, -300, T0 + 5);
		check(AiSignsCrew.signed("crewa") && AiSignsCrew.gathering("CREWA") && (a.phase == AiSignsCrew.Phase.GATHER), "a fresh sign gathers (the name in any case)");
		check((a.x == 100) && (a.y == 200) && (a.z == -300), "the sign keeps its guide's spot");
		AiSignsCrew.phase(List.of("CrewA", "CrewB", "Nobody"), AiSignsCrew.Phase.BUFF, T0 + 60_000);
		check(!AiSignsCrew.gathering("CrewA") && (AiSignsCrew.signOf("CrewB").phase == AiSignsCrew.Phase.BUFF) && (AiSignsCrew.signOf("CrewB").buffSince == (T0 + 60_000)), "the crew complete: every sign to the buffs, one start; an unknown name is skipped");
		check(!AiSignsCrew.signed("Nobody"), "phase() places no sign");
		AiSignsCrew.phase(List.of("CrewA"), AiSignsCrew.Phase.GATHER, T0 + 70_000);
		check(AiSignsCrew.gathering("CrewA"), "a member lost during the buffs: back to gathering (the crew post goes up again)");
		AiSignsCrew.release(List.of("CrewA", "CREWB"));
		check(!AiSignsCrew.signed("CrewA") && !AiSignsCrew.signed("CrewB"), "release before the order: no sign left (the order's facts see free bots)");
	}

	static void clock()
	{
		System.out.println("T the clock of a sign");
		final long w = AiSignsCrew.WAIT_MS;
		final long hard = AiSignsCrew.WAIT_MS + AiSignsCrew.BUFF_MS + (2 * AiSignsCrew.DEAL_GRACE_MS);
		check(AiSignsCrew.expired(AiSignsCrew.Phase.GATHER, T0, true, T0 + w) == null, "the leader gathers " + (w / 60_000) + " min - still on");
		check(AiSignsCrew.expired(AiSignsCrew.Phase.GATHER, T0, true, T0 + w + 1) != null, "... a millisecond more - the crew is over");
		check(AiSignsCrew.expired(AiSignsCrew.Phase.GATHER, T0, false, T0 + w + 1) == null, "a member does not end the crew by the gathering time (its leader decides)");
		check(AiSignsCrew.expired(AiSignsCrew.Phase.BUFF, T0, true, T0 + w + 1) == null, "the buffs started - the gathering time does not end them");
		check(AiSignsCrew.expired(AiSignsCrew.Phase.BUFF, T0, false, T0 + hard + 1) != null, "anyone past the whole crew time - out");
		check((AiSignsCrew.WAIT_MS > 0) && (AiSignsCrew.BUFF_MS > 0) && (AiSignsCrew.SHOP_GAP_MS > 0) && (AiSignsCrew.GUIDE_NEAR < AiSigns.TOWN_RANGE / 2), "the times are positive; two signed bots at their guides are within the town range of each other");
	}

	static void buffs()
	{
		System.out.println("B the buffs before the order");
		final long t = AiSignsCrew.BUFF_MS;
		check(AiSignsCrew.buffStep(new int[] { 0, 1, 2, 0, 0 }, false, 1000) == AiSignsCrew.BuffStep.GO, "every member short of " + AiSignsCrew.BUFF_MISSING + " buffs at most - the order");
		check(AiSignsCrew.buffStep(new int[] { 0, 3, 0, 0, 0 }, false, 1000) == AiSignsCrew.BuffStep.WAIT, "a member short of 3 - wait");
		check(AiSignsCrew.buffStep(new int[] { 0, 3, 0, 0, 0 }, false, AiSignsCrew.BUFF_QUIET_MS) == AiSignsCrew.BuffStep.WAIT, "a member short of 3, a minute and a half sharp - wait");
		check((AiSignsCrew.BUFF_QUIET_MS == 90_000L) && (AiSignsCrew.buffStep(new int[] { 5, 3, 5, 4, 4 }, false, AiSignsCrew.BUFF_QUIET_MS + 1) == AiSignsCrew.BuffStep.GO), "nobody buys a buff for a minute and a half - the order as it is (owner quiz 28.12)");
		check(AiSignsCrew.buffStep(new int[] { 5, 3, 5, 4, 4 }, true, AiSignsCrew.BUFF_QUIET_MS + 1) == AiSignsCrew.BuffStep.WAIT, "... but a running deal plays out");
		check(AiSignsCrew.buffStep(new int[] { 0, 3, 0, 0, 0 }, false, t + 1) == AiSignsCrew.BuffStep.GO, "the buff time over - the order as it is (a healer goes with them)");
		check(AiSignsCrew.buffStep(new int[] { 0, 0, 0, 0, 0 }, true, 1000) == AiSignsCrew.BuffStep.WAIT, "a deal runs - wait even when the set is on");
		check(AiSignsCrew.buffStep(new int[] { 9, 9, 9, 9, 9 }, true, t + 1) == AiSignsCrew.BuffStep.WAIT, "a deal running at the end of the time plays out");
		check(AiSignsCrew.buffStep(new int[] { 9, 9, 9, 9, 9 }, true, t + AiSignsCrew.DEAL_GRACE_MS + 1) == AiSignsCrew.BuffStep.GO, "... but not longer than the grace");
		check(AiSignsCrew.buffed(0) && AiSignsCrew.buffed(AiSignsCrew.BUFF_MISSING) && !AiSignsCrew.buffed(AiSignsCrew.BUFF_MISSING + 1), "buffed: up to " + AiSignsCrew.BUFF_MISSING + " missing");
	}

	static void pull()
	{
		System.out.println("P the pull under the ground: 1-2 monsters, a crowd - wait");
		// The review of 29.12 (third look): the old rule "two at most" (AiSignsCrew.crowded) is gone - the pack is the textbook's.
		check(!AiSignsTactic.crowded(0, 1) && AiSignsTactic.crowded(1, 1), "alone: one at a time");
		check(!AiSignsTactic.crowded(1, 2) && AiSignsTactic.crowded(2, 2), "two: a monster with one neighbour is taken, with two - wait");
		check(AiSignsCrew.PULL_MAX == 2, "the owner's number: pull 1-2");
		check(AiSignsCrew.careful(true, true), "the leader of a party inside a dungeon pulls carefully");
		check(!AiSignsCrew.careful(false, true) && !AiSignsCrew.careful(true, false) && !AiSignsCrew.careful(false, false), "a solo bot inside, a party outside - the usual target choice");
	}

	static void filters()
	{
		System.out.println("F who signs up");
		check(AiSignsCrew.signRefusal(false, false, false, 0, 30, true, true, true) == null, "a free solo bot Lv 30 with a dungeon and its guide - signs up");
		check(String.valueOf(AiSignsCrew.signRefusal(true, false, false, 0, 30, true, true, true)).contains("party"), "in a party - no (its leader orders through AiSignsParty)");
		check(String.valueOf(AiSignsCrew.signRefusal(false, true, false, 0, 30, true, true, true)).contains("lab"), "a lab bot (AiCraftLab / AiQuestLab) - no");
		check(String.valueOf(AiSignsCrew.signRefusal(false, false, true, 0, 30, true, true, true)).contains("serves"), "the companion on service - no");
		check(String.valueOf(AiSignsCrew.signRefusal(false, false, false, 50, 30, true, true, true)).contains("karma"), "a red name - no");
		check(String.valueOf(AiSignsCrew.signRefusal(false, false, false, 0, AiSigns.MIN_LEVEL - 1, true, true, true)).contains("below"), "below Lv " + AiSigns.MIN_LEVEL + " - no");
		check(AiSignsCrew.signRefusal(false, false, false, 0, AiSigns.MIN_LEVEL, true, true, true) == null, "Lv " + AiSigns.MIN_LEVEL + " - yes");
		check(String.valueOf(AiSignsCrew.signRefusal(false, false, false, 0, 30, false, true, true)).contains("no dungeon now"), "no right to enter either kind this week - no");
		check(String.valueOf(AiSignsCrew.signRefusal(false, false, false, 0, 30, true, false, true)).contains("working level"), "no dungeon fits its working level - no");
		check(String.valueOf(AiSignsCrew.signRefusal(false, false, false, 0, 30, true, true, false)).contains("guide"), "no guide in this town (a village) - no");
	}

	// ---------------------------------------------------------------- the wiring by the text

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

	static final String[] FILES =
	{
		"AiSignsCrew.java",
		"AiSignsParty.java",
		"AiSignsDungeon.java",
		"AiGroup.java",
		"AiHunt.java",
		"AiPull.java"
	};

	/** The failures of the wiring rules on these sources; empty = every rule holds. */
	static List<String> wiring(Map<String, String> src)
	{
		final List<String> fails = new ArrayList<>();
		final String crew = src.get("AiSignsCrew.java");
		final String party = src.get("AiSignsParty.java");
		final String dungeon = src.get("AiSignsDungeon.java");
		final String group = src.get("AiGroup.java");
		final String hunt = src.get("AiHunt.java");
		final String pull = src.get("AiPull.java");
		// C1: the logic file imports only java.* and the getter types Player / Npc / ZoneId.
		final Matcher im = Pattern.compile("(?m)^import\\s+([\\w.]+);").matcher(crew);
		while (im.find())
		{
			final String i = im.group(1);
			if (!i.startsWith("java.") && !i.equals("org.l2jmobius.gameserver.entity.actor.Player") && !i.equals("org.l2jmobius.gameserver.entity.actor.Npc") && !i.equals("org.l2jmobius.gameserver.entity.zone.ZoneId"))
			{
				fails.add("C1 AiSignsCrew imports " + i);
			}
		}
		// C2: no core calls, no party made here (only AiGroup makes parties), the rift never touched.
		for (String banned : new String[]
		{
			"World.",
			"teleToLocation",
			"setIn7sDungeon",
			"getAI()",
			"ThreadPool",
			"dungeonAt(",
			"acceptPartyInvite",
			"AiSocial.invite",
			"inRift",
			"RIFT_",
			"riftEntry"
		})
		{
			if (crew.contains(banned))
			{
				fails.add("C2 AiSignsCrew uses " + banned);
			}
		}
		// C3: the crew's driver yields to the fight, the flight, the sweep and a buff deal.
		final String tick = body(crew, "static boolean tick(AiBot bot, Player me)");
		for (String yield : new String[]
		{
			"bot.getHunt().sweeping()",
			"bot.getCombat().isFighting()",
			"bot.getHunt().isFleeing()",
			"bot.isEscaping()",
			"bot.getBuffs().isDealing()"
		})
		{
			if (!tick.contains(yield))
			{
				fails.add("C3 AiSignsCrew.tick does not yield to " + yield);
			}
		}
		// C4: the crew runs every brain tick from AiSignsParty.tick while no order holds the bot.
		final String ptick = body(party, "static boolean tick(AiBot bot, Player me)");
		final int noOrder = ptick.indexOf("if (o == null)");
		final int crewCall = ptick.indexOf("return AiSignsCrew.tick(bot, me);");
		if ((noOrder < 0) || (crewCall < noOrder) || (crewCall > ptick.indexOf("final String k = key(bot.getName());")))
		{
			fails.add("C4 AiSignsParty.tick: AiSignsCrew.tick in the no-order branch");
		}
		// C5: the sign-up in AiSignsDungeon.pick - an open crew without the roll; after the roll the crew or the solo outing; the solo rule kept.
		final String pick = body(dungeon, "static AiSigns.Job pick(AiBot bot, Player me)");
		if (!pick.contains("!(AiSignsTactic.goes(bot.getName(), now) && (Rnd.get(2) == 0)) && !AiSignsCrew.joins(bot, me, now)") || !pick.contains("AiSignsCrew.takes(bot, me, now) ? null : outingJob(bot, me)"))
		{
			fails.add("C5 AiSignsDungeon.pick: the crew's sign-up");
		}
		final String takes = body(crew, "static boolean takes(AiBot bot, Player me, long now)");
		if (!takes.contains("AiCoach.dungeonReady(bot, me)") || (takes.indexOf("joins(bot, me, now)") > takes.indexOf("AiCoach.dungeonReady(bot, me)")))
		{
			fails.add("C5b AiSignsCrew.takes: an open crew first, then the solo rule of AiCoach.dungeonReady");
		}
		// C6: the pause of the order's facts is the pause after an outing, not the roll's gap the leader has just set.
		if (!body(dungeon, "static boolean rested(AiBot bot, long now)").contains("now >= o.restUntil") || !body(dungeon, "static void endOuting(AiBot bot, Player me, OutingEnd end, String detail)").contains("st.restUntil = now + AiSignsTactic.gapMs();"))
		{
			fails.add("C6 AiSignsDungeon.rested: the pause after the last outing");
		}
		// C7: AiGroup makes the crew party: the reason of the signed bot, the crew post only for the signed, the leader keeps it up.
		final String slow = body(group, "void slowTick(Player p)");
		if (!slow.contains("AiSignsCrew.wish(_bot, p)") || !slow.contains("crewTick(p, now, crew);") || (slow.indexOf("AiSignsCrew.wish(_bot, p)") < slow.indexOf("if (p.isInParty() || (p.getLevel() < MIN_LEVEL) || !available(p))")))
		{
			fails.add("C7 AiGroup.slowTick: the crew's reason after the free-bot check");
		}
		if (!body(group, "private boolean answer(Player p, long now, boolean struggling)").contains("AiSignsCrew.WHY.equals(post.why())"))
		{
			fails.add("C7b AiGroup.answer: a crew post is not answered by an unsigned bot");
		}
		final String crewTick = body(group, "private void crewTick(Player p, long now, String why)");
		if (!crewTick.contains("(fit(p, members) == null) && AiSignsCrew.mayJoin(p, members) && join(p, owner, now)"))
		{
			fails.add("C7c AiGroup.crewTick: the fit, the crew's rule, the one join");
		}
		if (!body(group, "private void wantMore(Player p, long now, int deaths)").contains("AiSignsCrew.gathering(_bot.getName())"))
		{
			fails.add("C7d AiGroup.wantMore: the crew post while the crew gathers");
		}
		final String dropSrc = body(crew, "private static void drop(AiBot bot, Player me, String why)");
		if (!dropSrc.contains("signed(lead.getName())") || !dropSrc.contains("AiSocial.leaveParty(me);"))
		{
			fails.add("C7e AiSignsCrew.drop: a member out of a gathering crew leaves its party (owner 28.12)");
		}
		// C8: the leader - complete, buffed, released, then the old party order (the filters of AiSignsParty.mayLead / facts stay).
		final String lead = body(crew, "private static boolean leadTick(AiBot bot, Player me, Sign s, long now)");
		final int rel = lead.indexOf("release(names);");
		final int may = lead.indexOf("AiSignsParty.mayLead(bot, me)");
		final int ord = lead.indexOf("AiSignsParty.order(bot, me)");
		if ((rel < 0) || (may < rel) || (ord < may) || !lead.contains("readiness(party.size(), healers, tanks, away, now - s.since, AiCrewMemory.mixed(AiPartyMix.units(party)), AiCrewMemory.verdict(mix), AiCrewMemory.retries(bot.getName(), s.since))") || !lead.contains("AiCrewMemory.started(names, mix, now);") || !lead.contains("AiSocial.leaveParty(m);") || !lead.contains("buffStep(missing, dealing, now - s.buffSince)"))
		{
			fails.add("C8 AiSignsCrew.leadTick: readiness, buffs, release, mayLead, order");
		}
		if (!lead.contains("AiGroup.isHealer(m)") || !lead.contains("AiGroup.isTank(m)"))
		{
			fails.add("C8b AiSignsCrew.leadTick: the roles by AiGroup.isHealer / isTank");
		}
		if (!body(crew, "private static boolean leadTick(").contains("AiBuffs.wanted(") || !tick.contains("bot.getBuffs().shopForFight(me)"))
		{
			fails.add("C8c the buffs: AiBuffs.wanted counts, AiBuffs.shopForFight buys");
		}
		// C9: who never signs up.
		final String sign = body(crew, "private static boolean signUp(AiBot bot, Player me, long now, String how)");
		for (String rule : new String[]
		{
			"AiCraftLab.isLab(bot.getName())",
			"AiQuestLab.is(bot.getName())",
			"AiCompanion.serving(bot)",
			"me.getKarma()",
			"AiSignsRules.canEnter(me, false) || AiSignsRules.canEnter(me, true)"
		})
		{
			if (!sign.contains(rule))
			{
				fails.add("C9 AiSignsCrew.signUp without " + rule);
			}
		}
		if (!body(party, "static boolean mayLead(AiBot bot, Player me)").contains("!AiCraftLab.isLab(bot.getName()) && !AiQuestLab.is(bot.getName()) && !AiCompanion.serving(bot)"))
		{
			fails.add("C9b AiSignsParty.mayLead keeps the labs and the companion out");
		}
		// C10: the careful pull in AiHunt's target choice; AiPull counts the neighbours by the crew's rule.
		final String find = body(hunt, "private Monster findTarget(Player player, AiData.Zone zone, int range)");
		if (!find.contains("if ((_dungeonUntil > 0) && (leadsParty || !player.isInParty()))") || !find.contains("found.removeIf(m -> AiPull.crewCrowded(_bot, player, m));"))
		{
			fails.add("C10 AiHunt.findTarget: the crew's crowd rule inside");
		}
		if (!body(hunt, "Creature autoPlayTarget(Player me, Creature core)").contains("(picked instanceof Monster pm) && AiPull.crewCrowded(_bot, me, pm)"))
		{
			fails.add("C10b AiHunt.autoPlayTarget: no crowd for the autoplay of the leader inside");
		}
		final String crowd = body(pull, "static boolean crewCrowded(AiBot bot, Player me, Monster m)");
		final String look = body(pull, "private static int[] crewLookNow(AiBot bot, Player me, Monster m)"); // Owner 29.12: the crowd is who would come with the monster.
		if (!look.contains("AiSignsCrew.careful(") || !crowd.contains("AiSignsTactic.crowded(") || !look.contains("joiners(me, m, reach(me))") || !look.contains("AiBot.onMe(m, me)") || !look.contains("bot.getHunt().dungeonUntil() > 0"))
		{
			fails.add("C11 AiPull.crewCrowded: the crew's rule, only inside, a monster on the bot is no crowd");
		}
		// C12: the sizes.
		if (crew.lines().count() > 800)
		{
			fails.add("C12 AiSignsCrew.java has " + crew.lines().count() + " lines");
		}
		if (dungeon.lines().count() > 849)
		{
			fails.add("C12b AiSignsDungeon.java has " + dungeon.lines().count() + " lines (SignsPartyTest W12: 849)");
		}
		return fails;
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
		System.out.println("C the wiring by the text of the sources");
		final Map<String, String> src = new HashMap<>();
		for (String f : FILES)
		{
			src.put(f, Files.readString(srcDir.resolve(f), StandardCharsets.UTF_8).replace("\r\n", "\n"));
		}
		final List<String> real = wiring(src);
		check(real.isEmpty(), "wiring on the real sources: " + (real.isEmpty() ? "every rule holds" : real));
		final Object[][] spoils =
		{
			{ "AiSignsCrew.java", "import org.l2jmobius.gameserver.entity.zone.ZoneId;", "import org.l2jmobius.gameserver.entity.zone.ZoneId;\nimport org.l2jmobius.gameserver.entity.World;", "C1" },
			{ "AiSignsCrew.java", "bot.setHunting(false);\n\t\tdbg(bot.getName(), \"CREW SIGN-UP", "AiSocial.acceptPartyInvite(me, me);\n\t\tdbg(bot.getName(), \"CREW SIGN-UP", "C2" },
			{ "AiSignsCrew.java", "bot.getHunt().sweeping() || ", "", "C3" },
			{ "AiSignsCrew.java", " || bot.getBuffs().isDealing())", ")", "C3" },
			{ "AiSignsParty.java", "return AiSignsCrew.tick(bot, me);", "return false;", "C4" },
			{ "AiSignsDungeon.java", " && !AiSignsCrew.joins(bot, me, now)", "", "C5" },
			{ "AiSignsDungeon.java", "AiSignsCrew.takes(bot, me, now) ? null : outingJob(bot, me)", "outingJob(bot, me)", "C5" },
			{ "AiSignsCrew.java", "if (AiCoach.dungeonReady(bot, me))", "if (false)", "C5b" },
			{ "AiSignsDungeon.java", "(now >= o.restUntil)", "(now >= o.nextOuting)", "C6" },
			{ "AiGroup.java", "crewTick(p, now, crew);", "", "C7" },
			{ "AiGroup.java", " || AiSignsCrew.WHY.equals(post.why()))", ")", "C7b" },
			{ "AiGroup.java", " && AiSignsCrew.mayJoin(p, members)", "", "C7c" },
			{ "AiGroup.java", "if (AiSignsCrew.gathering(_bot.getName()))", "if (false)", "C7d" },
			{ "AiSignsCrew.java", "release(names); // Before the order", "// Before the order", "C8" },
			{ "AiSignsCrew.java", "if (!AiSignsParty.mayLead(bot, me))", "if (false)", "C8" },
			{ "AiSignsCrew.java", "tanks += AiGroup.isTank(m) ? 1 : 0;\n\t\t\taway", "tanks += 1;\n\t\t\taway", "C8b" },
			{ "AiSignsCrew.java", "bot.getBuffs().shopForFight(me);", "", "C8c" },
			{ "AiSignsCrew.java", "AiCraftLab.isLab(bot.getName()) || AiQuestLab.is(bot.getName())", "false", "C9" },
			{ "AiSignsCrew.java", "me.isInParty(), lab, AiCompanion.serving(bot), me.getKarma()", "me.isInParty(), lab, false, 0", "C9" },
			{ "AiSignsParty.java", " && !AiCompanion.serving(bot) && !engaged", " && !engaged", "C9b" },
			{ "AiHunt.java", "found.removeIf(m -> AiPull.crewCrowded(_bot, player, m));", "", "C10" },
			{ "AiHunt.java", "(picked instanceof Monster pm) && AiPull.crewCrowded(_bot, me, pm)", "false", "C10b" },
			{ "AiPull.java", " || AiBot.onMe(m, me) || (AiBot.victimOf(m) != null))", ")", "C11" }
		};
		for (Object[] s : spoils)
		{
			final List<String> f = wiring(spoil(src, (String) s[0], (String) s[1], (String) s[2]));
			final boolean caught = f.stream().anyMatch(x -> x.startsWith(s[3] + " "));
			check(caught, "spoil caught (" + s[3] + "): " + s[0] + " without \"" + ((String) s[1]).replace("\n", " ").replace("\t", "") + "\"");
		}
		final StringBuilder big = new StringBuilder(src.get("AiSignsCrew.java"));
		while (big.toString().lines().count() <= 800)
		{
			big.append("\n// filler");
		}
		final Map<String, String> grown = new HashMap<>(src);
		grown.put("AiSignsCrew.java", big.toString());
		check(wiring(grown).stream().anyMatch(x -> x.startsWith("C12 ")), "spoil caught (C12): the logic file over 800 lines");
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			readiness();
			levels();
			reason();
			clock();
			buffs();
			pull();
			filters();
			wiringChecks(Path.of(args.length > 0 ? args[0] : "src/aibots"));
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			bad++;
		}
		System.out.println(bad == 0 ? "SIGNS CREW TEST ALL OK (" + ok + ")" : "SIGNS CREW TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? code : 1);
	}
}
