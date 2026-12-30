package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ADR-0075 harness (owner quiz 16.12; the run 16.12: 58 % of the kills were 11+ levels below the bot - no exp): the floor of a zone by level
 * (AiHunt.zoneFloor / boundedWork, AiRoutes.chooseZone / easierZone with the floor on the real KB), the choice not repeated every tick
 * (AiHunt.choosesZone), the zone without exp (AiHunt.NoExp) on its own clock, the wiring by the text of the sources, and spoiled rules the
 * checks must catch. No game, no database, no geodata. Argument: the folder of the module's sources.
 */
public class HuntZoneTest
{
	private static final long MIN = 60_000L;
	private static final long TICK = 3000;
	private static final int[] LEVELS =
	{
		1, 6, 12, 16, 20, 22, 25, 28, 32, 36, 40, 44, 48, 52, 56, 61, 65, 70, 74, 76, 78, 80
	};

	static int ok;
	static int bad;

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

	public static void main(String[] args) throws Exception
	{
		try
		{
			numbers();
			choice();
			noExp();
			kb();
			wiring(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			check(false, "an exception: " + t);
		}
		System.out.println(bad == 0 ? "HUNT ZONE TEST ALL OK (" + ok + ")" : "HUNT ZONE TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- the floor on numbers

	private static void numbers()
	{
		// ADR-0115 (user quiz 25.12): the 15 s combat stance of the core alone does not hold a healthy bot by the corpse.
		check(!AiHunt.holdsStance(false, false, false), "stance only: a healthy bot nobody fights looks for monsters");
		check(AiHunt.holdsStance(true, false, false), "stance: still fighting - stays");
		check(AiHunt.holdsStance(false, true, false), "stance: sweeping a corpse - stays");
		check(AiHunt.holdsStance(false, false, true), "stance: wounded / out of mana / a tired member - waits to sit down");
		System.out.println("--- the floor and the working level");
		check(AiHunt.ZONE_BELOW_MAX == 8, "the quiz: at most 8 levels below the bot");
		check(AiHunt.zoneFloor(78) == 70, "Lv 78 - the median of a zone is 70 at least");
		check(AiHunt.zoneFloor(25) == 17, "Lv 25 - 17 at least");
		check((AiHunt.zoneFloor(5) == 1) && (AiHunt.zoneFloor(1) == 1), "a newbie - 1, never less");
		// Lv 78 (expects S / A by gearLag's grace): a C weapon, D armour - the lag is capped at 12; retreat -2.
		final int naked = AiHunt.boundedWork(78, 0, 12, 2);
		check(naked == 72, "Lv 78, gear lag 12, retreat - works at 72 (was 64)");
		check(AiHunt.boundedWork(78, -2, 12, 2 + 2 + AiHunt.PROF_LATE_LEVELS) == 72, "Lv 78, every penalty together (-23) - 72 still");
		check(AiHunt.boundedWork(25, 0, 5, 2) == 19, "Lv 25, lag 5, dry mage - 19 (the floor)");
		check(AiHunt.boundedWork(25, 0, 2, 0) == 23, "Lv 25, lag 2 - 23: a small penalty counts in full");
		check(AiHunt.boundedWork(25, 2, 0, 0) == 27, "Lv 25, BOLD, dressed - 27: up as before");
		check(AiHunt.boundedWork(40, -2, 0, 1) == 37, "Lv 40, SAFE, level cap - 37: as before");
		check(AiHunt.boundedWork(60, 2, 5, 0) == 57, "Lv 60, BOLD, lag 5 - 57: the sum, as before");
		check((AiHunt.boundedWork(3, -2, 12, 9) == 1) && (AiHunt.boundedWork(1, 0, 0, 0) == 1), "a newbie - 1, never less");
		// The party 60 + 50 (ADR-0108, owner quiz 24.12: by the strength of the pack, the bounds - from the senior member).
		final int[] pair =
		{
			50,
			60
		};
		final int base = AiHunt.partyBase(pair, 0);
		check(base == 60, "the party 60 + 50 - the bounds count from the senior member");
		check(AiHunt.partyZoneFloor(base) == 55, "the party 60 + 50 - the median 55 at least (was 52)");
		check(AiHunt.partyZoneFloor(3) == 1, "a newbie party - 1, never less");
		check(AiHunt.partyWork(pair, new int[]
		{
			0,
			12
		}, -2, 2) == 57, "the party 60 + 50, the worst gear, every penalty - works at 57, 3 below the senior one (was 54)");
		boolean partyWindow = true;
		boolean partyInWindow = true;
		for (int top = 1; top <= 80; top++)
		{
			for (int gap = 0; gap <= 12; gap += 3)
			{
				for (int lag = 0; lag <= 12; lag += 3)
				{
					for (int size = 2; size <= 9; size++)
					{
						final int[] levels = new int[size];
						final int[] lags = new int[size];
						java.util.Arrays.fill(levels, Math.max(1, top - gap));
						java.util.Arrays.fill(lags, lag);
						levels[0] = top;
						final int work = AiHunt.partyWork(levels, lags, 0, 0);
						partyWindow &= (work >= Math.max(1, top - 3)) && (work <= (top + 4));
						for (int median = 1; median <= 90; median++)
						{
							partyInWindow &= !AiRoutes.fits(median, median, work) || (median >= AiHunt.partyZoneFloor(top));
						}
					}
				}
			}
		}
		check(partyWindow, "parties of 2-9, the senior one Lv 1-80: the working level in [senior - 3, senior + 4]");
		check(partyInWindow, "parties of 2-9: a zone that fits the working level is never below the party's floor (no zone re-chosen every tick)");
		boolean window = true;
		boolean inWindow = true;
		for (int level = 1; level <= 80; level++)
		{
			for (int lag = 0; lag <= 12; lag++)
			{
				for (int penalty = 0; penalty <= 9; penalty++)
				{
					for (int career = -2; career <= 2; career += 2)
					{
						final int work = AiHunt.boundedWork(level, career, lag, penalty);
						window &= (work >= 1) && (work >= (level - 6)) && (work <= Math.max(1, level + career));
						for (int median = 1; median <= 85; median++)
						{
							inWindow &= !AiRoutes.fits(median, median, work) || (median >= AiHunt.zoneFloor(level));
						}
					}
				}
			}
		}
		check(window, "Lv 1-80, every lag / penalty / career: the working level in [level - 6, level + career]");
		check(inWindow, "Lv 1-80: every zone that fits the working level is above the floor (the window starts 2 below)");
		// The consumers of the working level.
		boolean wash = true;
		for (int level = 20; level <= 80; level++)
		{
			for (int lag = 0; lag <= 23; lag++)
			{
				wash &= AiKarma.washLevel(level, AiHunt.boundedWork(level, 0, lag, 0), false) == AiKarma.washLevel(level, Math.max(1, level - lag), false);
			}
		}
		check(wash, "AiKarma.washLevel: the same with and without the limit (its own floor is the level - 6 too)");
		// Spoiled: the arithmetic before ADR-0075.
		check(Math.max(1, 78 - 12 - 2) < (AiHunt.zoneFloor(78) + 2), "spoiled (no limit of the penalties): 64 for Lv 78 - the check above would fail");
	}

	// ---------------------------------------------------------------- when a zone is chosen again

	/** A zone that does not fit, 30 min of ticks, nothing changes: how many times it is chosen. */
	private static int choices(long keepMs, boolean belowFloor)
	{
		long chosenAt = -1_000_000_000L;
		int count = 0;
		for (long now = 0; now <= (30 * MIN); now += TICK)
		{
			final boolean again = keepMs == 0 || AiHunt.choosesZone(false, false, false, belowFloor, false, false, false, now - chosenAt);
			if (again)
			{
				count++;
				chosenAt = now;
			}
		}
		return count;
	}

	private static void choice()
	{
		System.out.println("--- the zone is not chosen again every tick");
		final long day = 24 * 60 * MIN;
		check(AiHunt.ZONE_KEEP_MS == (10 * MIN), "the period is 10 min");
		check(AiHunt.choosesZone(true, false, false, false, false, false, false, 0), "no zone (forgetZone, replan, retreat...) - at once");
		check(AiHunt.choosesZone(false, true, false, false, false, true, false, 0), "a bad zone - at once, even a fitting one");
		check(AiHunt.choosesZone(false, false, true, false, false, true, false, 0), "the aggressive-zone rule - at once");
		check(AiHunt.choosesZone(false, false, false, true, true, true, false, 0), "the bot grew and the zone is below the floor - at once");
		check(!AiHunt.choosesZone(false, false, false, true, false, false, false, TICK), "taken without the floor (nothing else) - not every tick");
		check(AiHunt.choosesZone(false, false, false, true, false, false, false, 10 * MIN), "taken without the floor - again after 10 min");
		check(!AiHunt.choosesZone(false, false, false, false, true, true, true, day), "a fitting zone above the floor - kept for any time, the levels changed or not");
		check(!AiHunt.choosesZone(false, false, false, false, false, false, false, (10 * MIN) - 1), "does not fit, nothing changed - kept for 10 min");
		check(AiHunt.choosesZone(false, false, false, false, false, false, false, 10 * MIN), "does not fit, 10 min passed - again");
		check(AiHunt.choosesZone(false, false, false, false, false, false, true, TICK), "does not fit and the working level changed - at once");
		check(choices(AiHunt.ZONE_KEEP_MS, false) == 4, "30 min in a zone that does not fit: 4 choices (the first and one per 10 min)");
		check(choices(AiHunt.ZONE_KEEP_MS, true) == 4, "30 min in a zone taken without the floor: 4 choices");
		check(choices(0, false) > 500, "spoiled (chosen every tick, as before): " + choices(0, false) + " choices - the check above would fail");
	}

	// ---------------------------------------------------------------- the zone without exp

	/** Ticks every {@code step} ms from {@code from} for {@code length} ms. @return the time the zone was given up, or -1 */
	private static long hunt(AiHunt.NoExp counter, int zone, long exp, long from, long length, long step)
	{
		for (long now = from; now <= (from + length); now += step)
		{
			if (counter.tick(zone, exp, now))
			{
				return now;
			}
		}
		return -1;
	}

	private static void noExp()
	{
		System.out.println("--- a zone without exp");
		final long t0 = 1_000_000_000L;
		check((AiHunt.NO_EXP_MS == (8 * MIN)) && (AiHunt.NO_EXP_AVOID_MS == (120 * MIN)), "8 min without exp, 2 hours avoided");
		check(hunt(new AiHunt.NoExp(), 5, 1000, t0, 20 * MIN, TICK) == (t0 + (8 * MIN)), "no exp - given up exactly after 8 min");
		AiHunt.NoExp c = new AiHunt.NoExp();
		check(hunt(c, 5, 1000, t0, (8 * MIN) - TICK, TICK) == -1, "7 min 57 s - not yet");
		check(hunt(c, 5, 1001, t0 + (8 * MIN), (8 * MIN) - TICK, TICK) == -1, "one point of exp then - from zero, 7 min 57 s more - not yet");
		check(c.tick(5, 1001, t0 + (16 * MIN)), "8 min after that point - given up");
		check(!c.tick(5, 1001, t0 + (16 * MIN) + TICK), "after it was given up - from zero again");
		c = new AiHunt.NoExp();
		hunt(c, 5, 1000, t0, 7 * MIN, TICK);
		check(hunt(c, 6, 1000, t0 + (7 * MIN) + TICK, 7 * MIN, TICK) == -1, "another zone - from zero");
		// A rest of 2 min, a trip of 40 min: not hunting.
		c = new AiHunt.NoExp();
		hunt(c, 5, 1000, t0, 4 * MIN, TICK);
		check(hunt(c, 5, 1000, t0 + (6 * MIN), 2 * MIN, TICK) == -1, "4 min, 2 min of rest, 2 min - the rest is not counted");
		final long back = t0 + (50 * MIN);
		check(hunt(c, 5, 1000, back, 10 * MIN, TICK) == (back + (2 * MIN)), "a trip of 40 min - not counted either, the 6 min before it are kept: 2 min more");
		// A death: the exp falls, the next gain counts.
		c = new AiHunt.NoExp();
		hunt(c, 5, 1000, t0, 6 * MIN, TICK);
		hunt(c, 5, 800, t0 + (6 * MIN) + TICK, MIN, TICK);
		check(hunt(c, 5, 810, t0 + (7 * MIN) + (2 * TICK), 7 * MIN, TICK) == -1, "a death took the exp, then a gain below the old value - from zero");
		check(!new AiHunt.NoExp().tick(0, 0, t0), "the first tick never gives up (zone #0, exp 0)");
		c = new AiHunt.NoExp();
		c.tick(5, 0, t0);
		check(!c.tick(5, 0, t0 - MIN) && !c.tick(5, 0, t0 - MIN), "the clock moved back - nothing is counted");
	}

	// ---------------------------------------------------------------- the real KB

	private static void kb()
	{
		System.out.println("--- the choice on the real KB");
		AiData.loadKb();
		check((AiData.getZones().size() > 100) && (AiData.getTowns().size() > 10), "the KB is loaded: " + AiData.getZones().size() + " zones, " + AiData.getTowns().size() + " towns");
		int asked = 0;
		int below = 0;
		int belowBefore = 0;
		int none = 0;
		int noneEven = 0;
		int easierBelow = 0;
		int lifted = 0;
		int strong = 0;
		int strongBefore = 0;
		int kept = 0;
		int worst = -99;
		int worstBefore = -99;
		String worstWhat = "";
		final StringBuilder nones = new StringBuilder();
		for (int level : LEVELS)
		{
			int levelBelow = 0;
			int levelAsked = 0;
			final int floor = AiHunt.zoneFloor(level);
			for (AiData.Town town : AiData.getTowns())
			{
				for (int work : new int[]
				{
					AiHunt.boundedWork(level, 0, 12, 2),
					level
				})
				{
					for (long adena : new long[]
					{
						0,
						50_000
					})
					{
						asked++;
						levelAsked++;
						final AiData.Zone before = AiRoutes.chooseZone(work, town.x(), town.y(), town.z(), Set.of(), Set.of(), adena, Map.of(), 0);
						final AiData.Zone now = AiRoutes.chooseZone(work, town.x(), town.y(), town.z(), Set.of(), Set.of(), adena, Map.of(), 0, floor);
						if ((before != null) && (before.lvlMedian() < floor))
						{
							belowBefore++;
						}
						if (before != null)
						{
							worstBefore = Math.max(worstBefore, before.lvlMedian() - level);
							strongBefore += before.lvlMedian() > (level + 5) ? 1 : 0;
							if (before.lvlMedian() >= floor)
							{
								kept += before == now ? 0 : 1;
							}
						}
						if (now == null)
						{
							none++;
							nones.append(' ').append(level).append('/').append(work).append('@').append(town.x()).append(',').append(town.y()).append('$').append(adena);
							final AiData.Zone easier = AiRoutes.easierZone(work, town.x(), town.y(), town.z(), Set.of(), true, floor);
							if (easier == null)
							{
								lifted++;
								noneEven += AiRoutes.easierZone(work, town.x(), town.y(), town.z(), Set.of(), true) == null ? 1 : 0;
							}
							else if (easier.lvlMedian() < floor)
							{
								easierBelow++;
							}
							continue;
						}
						if (now.lvlMedian() < floor)
						{
							below++;
							levelBelow++;
						}
						strong += now.lvlMedian() > (level + 5) ? 1 : 0;
						if ((now.lvlMedian() - level) > worst)
						{
							worst = now.lvlMedian() - level;
							worstWhat = "Lv " + level + " work " + work + ": #" + now.id() + " " + now.name() + " lvl " + now.lvlMin() + "-" + now.lvlMax() + " median " + now.lvlMedian();
						}
					}
				}
			}
			check((levelAsked > 0) && (levelBelow == 0), "Lv " + level + ": none of the " + levelAsked + " choices from the towns is below the median " + floor);
		}
		System.out.println("  info from the towns: asked " + asked + ", below the floor " + below + " (without it " + belowBefore + "), no zone " + none + " (easier with the floor lifted " + lifted + ", nothing even then " + noneEven + "), median above the level + 5: " + strong + " (before " + strongBefore + "), the strongest +" + worst + " (before +" + worstBefore + "): " + worstWhat);
		System.out.println("  info no zone:" + (nones.isEmpty() ? " -" : nones.toString()));
		check((strong == 0) && (worst <= 5), "the floor does not push a bot into a zone too strong: the strongest median is the level +" + worst + " (the limit +5)");
		check(easierBelow == 0, "easierZone with the floor never goes below it (" + none + " asked)");
		check(kept == 0, "a choice that was above the floor is the same zone as before");
		// From the hunting grounds too (a bot chooses where it stands): every 7th zone.
		asked = 0;
		below = 0;
		belowBefore = 0;
		none = 0;
		strong = 0;
		strongBefore = 0;
		lifted = 0;
		easierBelow = 0;
		int easierAsked = 0;
		int i = 0;
		for (AiData.Zone from : AiData.getZones())
		{
			if (((i++ % 7) != 0) || (AiData.dungeonOf(from.id()) != null))
			{
				continue;
			}
			// A bot that outgrew this very zone: 9 levels above its median.
			final int level = Math.min(80, from.lvlMedian() + 9);
			final int floor = AiHunt.zoneFloor(level);
			final int work = AiHunt.boundedWork(level, 0, 12, 2);
			asked++;
			final AiData.Zone before = AiRoutes.chooseZone(Math.max(1, level - 14), from.x(), from.y(), from.z(), Set.of(), Set.of(), 20_000, Map.of(), 0);
			final AiData.Zone now = AiRoutes.chooseZone(work, from.x(), from.y(), from.z(), Set.of(), Set.of(), 20_000, Map.of(), 0, floor);
			belowBefore += (before != null) && (before.lvlMedian() < floor) ? 1 : 0;
			if (now == null)
			{
				none++;
				final AiData.Zone easier = AiRoutes.easierZone(work, from.x(), from.y(), from.z(), Set.of(), true, floor);
				lifted += easier == null ? 1 : 0;
				easierAsked++;
				easierBelow += (easier != null) && (easier.lvlMedian() < floor) ? 1 : 0;
				continue;
			}
			below += now.lvlMedian() < floor ? 1 : 0;
			strong += now.lvlMedian() > (level + 3) ? 1 : 0;
		}
		System.out.println("  info from " + asked + " hunting grounds (Lv = median + 9, the worst gear): below the floor " + below + " (the old working level: " + belowBefore + "), no zone " + none + " (the floor lifted " + lifted + "), median above the level + 3: " + strong);
		check((easierAsked > 0) && (easierBelow == 0), "no zone with the floor in " + easierAsked + " grounds: the easier one is above the floor too, or there is none");
		check(strong == 0, "from the hunting grounds: no zone with the median above the level + 3");
		check((asked > 20) && (below == 0), "from " + asked + " hunting grounds the bot outgrew - none below the floor");
		check(belowBefore > 0, "spoiled (the old working level, no floor): " + belowBefore + " of " + asked + " choices below the floor - the check above would fail");
		// The floor itself, not only the working level: a low working level from a newbie town would take a weak zone.
		int spoiled = 0;
		int held = 0;
		for (AiData.Town town : AiData.getTowns())
		{
			final AiData.Zone weak = AiRoutes.chooseZone(60, town.x(), town.y(), town.z(), Set.of(), Set.of(), 50_000);
			spoiled += (weak != null) && (weak.lvlMedian() < 70) ? 1 : 0;
			final AiData.Zone strongZone = AiRoutes.chooseZone(60, town.x(), town.y(), town.z(), Set.of(), Set.of(), 50_000, Map.of(), 0, 70);
			held += (strongZone != null) && (strongZone.lvlMedian() < 70) ? 1 : 0;
		}
		check((held == 0) && (spoiled > 0), "AiRoutes.chooseZone holds the floor 70 even for the working level 60 (the old signature: " + spoiled + " zones below it)");
		// A zone without exp is excluded like any bad one.
		final AiData.Town town = AiData.getTowns().get(0);
		final AiData.Zone first = AiRoutes.chooseZone(40, town.x(), town.y(), town.z(), Set.of(), Set.of(), 50_000, Map.of(), 0, 32);
		final AiData.Zone second = first == null ? null : AiRoutes.chooseZone(40, town.x(), town.y(), town.z(), Set.of(), new HashSet<>(Set.of(first.id())), 50_000, Map.of(), 0, 32);
		check((second != null) && (second.id() != first.id()) && (second.lvlMedian() >= 32), "the avoided zone is replaced by another one above the floor");
	}

	// ---------------------------------------------------------------- the wiring by the text

	private static String body(String source, String head)
	{
		final int from = source.indexOf(head);
		if (from < 0)
		{
			return "";
		}
		final int to = source.indexOf("\n\t}\n", from);
		return to < 0 ? "" : source.substring(from, to);
	}

	private static boolean ordered(String text, String... parts)
	{
		int at = -1;
		for (String part : parts)
		{
			at = text.indexOf(part, at + 1);
			if (at < 0)
			{
				return false;
			}
		}
		return true;
	}

	/** The rules of the wiring that do not hold. */
	private static List<String> broken(String hunt, String routes)
	{
		final List<String> out = new ArrayList<>();
		final String choose = body(hunt, "private AiData.Zone chooseZone(Player player)");
		rule(out, "chooseZone: the floor from the base level", choose.contains("final int floor = player.isInParty() && _bot.getGroup().leadsHunt() ? partyZoneFloor(levelBase(player)) : zoneFloor(levelBase(player));"));
		rule(out, "chooseZone: the rule choosesZone decides", choose.contains("final boolean chooses = choosesZone(zone == null, (zone != null) && isBad(zone.id()), aggro, below, floor != _chosenFloor,") && choose.contains("final boolean below = (zone != null) && (zone.lvlMedian() < floor) && ((zone.lvlMedian() < listFloor) || !(fat || AiPopular.listed(zone.id())));") && choose.contains("final int listFloor = zoneFloor(levelBase(player));"));
		rule(out, "chooseZone: AiRoutes.chooseZone with the floor", choose.contains("crowd(player), aggroLevels, floor, listFloor, popular(player));"));
		rule(out, "chooseZone: an easier zone with the floor first, then without", ordered(choose, "excluded, inTown, floor, !walksOnly(player));", "if (lifted)", "excluded, inTown, 0, !walksOnly(player));"));
		rule(out, "chooseZone: the lifted floor is written", choose.contains("\" LIFTED)\""));
		rule(out, "chooseZone: the choice is remembered, the same zone returns before the reset", ordered(choose, "_chosenWork = biased;", "_chosenFloor = floor;", "_chosenAt = System.currentTimeMillis();", "if ((picked != null) && (picked == zone))", "return zone;", "_zone = zone = picked;", "_inZone = false;", "_spot = null;", "_failedSpots.clear();"));
		rule(out, "workLevel: through boundedWork", body(hunt, "int workLevel(Player player)").contains("return boundedWork(base, career, lag, penalty);"));
		rule(out, "workLevel: a party by its strength", body(hunt, "int workLevel(Player player)").contains("return partyWork(levels, lags, career, penalty);")); // ADR-0108.
		rule(out, "levelBase: the senior member without the career", body(hunt, "private int levelBase(Player player)").contains("return partyBase(levels, 0);"));
		final String tick = body(hunt, "private void hunt(Player player, AiData.Zone zone)");
		rule(out, "hunt: the counter after the rest and the autoplay start, before the targets", ordered(tick, "if (rest(player, false))", "setHunting(true);", "if (noExpHere(player, zone))", "return;", "player.getTarget()"));
		rule(out, "hunt: idle in the stance looks for monsters, after the monsters on the party", ordered(tick, "if (!paired && !press.isEmpty())", "if (!seek && ((target != null) || player.isMoving() || staysInStance(player)))", "if (loot(player))", "if (!seek && (++_idleTicks < SEEK_IDLE_TICKS))", "findTarget(player, zone, SEEK_RANGE)"));
		final String waits = body(hunt, "private boolean waitsToRest(Player player)");
		rule(out, "waitsToRest: the thresholds of the field rest", waits.contains("LESSON_FIELD_REST_BELOW_HP : FIELD_REST_BELOW_HP") && waits.contains("AiMana.lowOnMana(player)") && waits.contains("tiredMember(player) != null") && waits.contains("_noRestUntil") && waits.contains("AiLimits.underLimits(player)"));
		final String here = body(hunt, "private boolean noExpHere(Player player, AiData.Zone zone)");
		rule(out, "noExpHere: only the zone by level (no manual / revenge, farm or quest place, even the same zone), no karma, no living player, the autoplay on", here.contains("(zone != _zone) || (_manualZone != null) || (_farmZone != null) || (zone == _questZone) || (player.getKarma() > 0) || !player.isAutoPlaying() || withLivingPlayer(player)"));
		rule(out, "noExpHere: not when the exp is full", here.contains("table.getExpForLevel(table.getMaxLevel()) - 1"));
		rule(out, "noExpHere: avoided for 2 hours, chosen again", here.contains("_badZones.put(zone.id(), now + NO_EXP_AVOID_MS);") && here.contains("_zone = null;"));
		for (String head : List.of("void forgetZone()", "void replan(String why)", "void retreat(long until)", "void avoidPlace(int zoneId, long until, String reason)", "void leaveDungeon()", "private void startTownReplan(Player player, String why)", "String avoidCurrentZone(String who)"))
		{
			rule(out, head + " still clears the zone (a choice at once)", body(hunt, head).contains("_zone = null;"));
		}
		rule(out, "AiRoutes: both choices skip the zones below the floor", routes.split("\\(zone\\.lvlMedian\\(\\) < minMedian\\)", -1).length == 3);
		return out;
	}

	private static int _rules;

	private static void rule(List<String> out, String name, boolean holds)
	{
		_rules++;
		if (!holds)
		{
			out.add(name);
		}
	}

	private static void wiring(Path src) throws Exception
	{
		System.out.println("--- the wiring by the text");
		final String hunt = Files.readString(src.resolve("AiHunt.java")).replace("\r\n", "\n");
		final String routes = Files.readString(src.resolve("AiRoutes.java")).replace("\r\n", "\n");
		final List<String> broken = broken(hunt, routes);
		check(broken.isEmpty(), _rules + " rules of the wiring hold" + (broken.isEmpty() ? "" : " - BROKEN: " + broken));
		spoil(hunt, routes, "crowd(player), aggroLevels, floor, listFloor, popular(player));", "crowd(player), aggroLevels);", "AiRoutes.chooseZone with the floor");
		spoil(hunt, routes, "if ((picked != null) && (picked == zone))", "if (false)", "the same zone returns before the reset");
		spoil(hunt, routes, "if (noExpHere(player, zone))", "if (false)", "the counter after the rest");
		spoil(hunt, routes, "return boundedWork(base, career, lag, penalty);", "return Math.max(1, (base + career) - lag - penalty);", "through boundedWork");
		spoil(hunt, routes, "return partyWork(levels, lags, career, penalty);", "return boundedWork(partyBase(levels, 0), career, 0, penalty);", "a party by its strength");
		spoil(hunt, routes, "? partyZoneFloor(levelBase(player)) :", "? zoneFloor(levelBase(player)) :", "the floor from the base level");
		spoil(hunt, routes, "excluded, inTown, floor, !walksOnly(player));", "excluded, inTown, 0, !walksOnly(player));", "an easier zone with the floor first");
		spoil(hunt, routes, "player.isMoving() || staysInStance(player))", "player.isMoving() || player.isInCombat())", "idle in the stance");
		spoil(hunt, routes, "|| (tiredMember(player) != null);", ";", "the thresholds of the field rest");
		spoil(hunt, routes, "|| withLivingPlayer(player))", ")", "no living player");
		spoil(hunt, routes, "|| (_manualZone != null) || (_farmZone != null) || (zone == _questZone) ||", "|| (zone != currentZone()) ||", "no manual / revenge, farm or quest place");
	}

	private static void spoil(String hunt, String routes, String what, String by, String rule)
	{
		final String copy = hunt.replace(what, by);
		check(!copy.equals(hunt) && broken(copy, routes).stream().anyMatch(b -> b.contains(rule)), "spoiled (" + by + ") - caught: " + rule);
	}
}
