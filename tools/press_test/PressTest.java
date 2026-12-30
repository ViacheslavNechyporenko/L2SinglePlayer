package org.l2jmobius.gameserver.aibots;

import java.util.List;
import java.util.function.BiFunction;

/**
 * Core 04.12b harness (user 04.12, quiz 04.12b): the pure rules of "the monsters on us first" - which pressing monster a bot fights
 * (AiHunt.choosePress: the leader's target for a member, the kept one, the tiers of a member, the lowest HP share of the leader / a solo bot,
 * the nearest on a tie) and when a target out of reach is let go (AiHunt.pressStuck: 30 s with no HP lost - 2 min not counted). Core 04.12c
 * (user quiz 05.12): the socket of core hook H17 - the field AutoPlayTaskManager.AIBOTS_TARGET exists (the core built with setup 09's hooks),
 * is empty before the module plugs itself in, and a non-bot keeps the core's choice. Owner 10.12 (quiz 10.12: "the bots level too
 * slowly"): the bounds of a party's working level by its senior member (AiHunt.partyBase), ADR-0108 (owner quiz 24.12) the level itself by the
 * strength of the pack (AiHunt.partyWork / partyAverage; its bounds - tools\\hunt_zone_test and hunt_pick_test), the zone aimed two levels above (AiRoutes.fits /
 * levelMismatch), the targets not below the bot's level first (AiHunt.notBelow / higherFirst / dropsForBetter). No game, no database, no KB.
 * <p>
 * Run: {@code javac -d <out> -cp <module classes>;<core classes> PressTest.java}, {@code java -cp <out>;<module classes>;<core classes>
 * org.l2jmobius.gameserver.aibots.PressTest}.
 */
public class PressTest
{
	static int ok;
	static int bad;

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

	static AiHunt.Press p(int id, double hp, int tier, double dist)
	{
		return new AiHunt.Press(id, hp, tier, dist);
	}

	public static void main(String[] args)
	{
		// ---- the numbers of the quiz.
		check(AiHunt.PRESS_STUCK_MS == 30_000, "no HP lost for 30 s - out of reach");
		check(AiHunt.PRESS_IGNORE_MS == 120_000, "out of reach - not counted for 2 min");
		check((AiHunt.PRESS_RANGE == 1500) && (AiHunt.PRESS_MATE_RANGE == 1500), "the monsters and the mates within 1 500");
		check((AiHunt.TIER_ME < AiHunt.TIER_MY_PET) && (AiHunt.TIER_MY_PET < AiHunt.TIER_SUPPORT) && (AiHunt.TIER_SUPPORT < AiHunt.TIER_MATE) && (AiHunt.TIER_MATE < AiHunt.TIER_MATE_PET), "a member's own order: me, my pet, a healer / mage, the others, their pets");

		// ---- nothing presses.
		check(AiHunt.choosePress(List.of(), 5, 6, true) == -1, "nobody presses - no choice (the core's target stays)");

		// ---- the leader and a solo bot: the kept one, else the lowest HP share, a tie - the nearest.
		final List<AiHunt.Press> three = List.of(p(1, 0.9, AiHunt.TIER_ME, 100), p(2, 0.3, AiHunt.TIER_MATE, 900), p(3, 0.6, AiHunt.TIER_SUPPORT, 400));
		check(AiHunt.choosePress(three, -1, -1, false) == 2, "the leader takes the lowest HP share (30 % on a mate) - not the one on itself (90 %)");
		check(AiHunt.choosePress(three, 3, -1, false) == 3, "the leader keeps the pressing one it fights (no flip-flop)");
		check(AiHunt.choosePress(three, 99, -1, false) == 2, "the leader fights a new monster (not pressing) - takes a pressing one");
		check(AiHunt.choosePress(three, -1, 1, false) == 2, "the leader's own target is not a 'leader target' for itself - the lowest HP");
		check(AiHunt.choosePress(List.of(p(1, 0.5, AiHunt.TIER_ME, 300), p(2, 0.5, AiHunt.TIER_MY_PET, 100)), -1, -1, false) == 2, "a tie of HP - the nearest");

		// ---- a member: the leader's target if it presses, else the kept one, else by tier, then the lowest HP.
		check(AiHunt.choosePress(three, -1, 3, true) == 3, "a member hits the leader's target - it presses the party (focus)");
		check(AiHunt.choosePress(three, 1, 3, true) == 3, "a member drops its own pressing target for the leader's pressing one");
		check(AiHunt.choosePress(three, -1, 77, true) == 1, "the leader took a new monster - the member fights the one on itself first");
		check(AiHunt.choosePress(three, 2, 77, true) == 2, "the leader took a new monster - the member keeps the pressing one it fights");
		check(AiHunt.choosePress(List.of(p(4, 0.2, AiHunt.TIER_MATE, 200), p(5, 0.8, AiHunt.TIER_SUPPORT, 600)), -1, -1, true) == 5, "a member: the one on a healer / mage before a weaker one on another mate");
		check(AiHunt.choosePress(List.of(p(4, 0.2, AiHunt.TIER_MATE_PET, 200), p(5, 0.8, AiHunt.TIER_MATE, 600)), -1, -1, true) == 5, "a member: the one on a mate before the one on a mate's pet");
		check(AiHunt.choosePress(List.of(p(6, 0.7, AiHunt.TIER_MATE, 200), p(7, 0.4, AiHunt.TIER_MATE, 600)), -1, -1, true) == 7, "a member, the same tier - the lowest HP share");

		// ---- out of reach: 30 s with no HP lost.
		final long t0 = 1_000_000L;
		check(!AiHunt.pressStuck(t0, t0 + 29_000, 1000, 1000), "29 s with no HP lost - still tries");
		check(AiHunt.pressStuck(t0, t0 + 30_000, 1000, 1000), "30 s with no HP lost - out of reach");
		check(AiHunt.pressStuck(t0, t0 + 40_000, 1000, 1010), "30 s and the HP grew (regeneration) - out of reach");
		check(!AiHunt.pressStuck(t0, t0 + 60_000, 1000, 990), "the HP went down - it is being killed, kept");
		check(!AiHunt.pressStuck(0, t0, 1000, 1000), "not kept yet - nothing to judge");

		// ---- Owner 10.12: a party hunts by its senior member (the highest level), with the leader's career risk.
		check(AiHunt.partyBase(new int[] { 35, 40, 30 }, 0) == 40, "a party of 35 / 40 / 30 (leader 35) - works at 40, the senior one, not the leader's 35");
		check(AiHunt.partyBase(new int[] { 40, 35 }, -2) == 38, "the senior 40, a SAFE career (-2) - 38");
		check(AiHunt.partyBase(new int[] { 40, 35 }, 2) == 42, "the senior 40, a BOLD career (+2) - 42");
		check(AiHunt.partyBase(new int[] { 20 }, 0) == 20, "one member - its own level");
		check(AiHunt.partyBase(new int[] { 1, 1 }, -2) == 1, "never below 1");
		// ADR-0108 (owner quiz 24.12): the gear lag of a party - the average of the members, not the worst one's (partyLag before).
		check(AiHunt.partyAverage(new int[] { 5, 0 }) == 3, "one of two with gear 5 levels behind - the party 3 lower (was 5)");
		check(AiHunt.partyAverage(new int[] { 0, 5, 0, 0, 0 }) == 1, "one of five with gear 5 behind - 1 lower (was 5)");
		check(AiHunt.partyAverage(new int[] { 1, 4, 9 }) == 5, "gear 1 / 4 / 9 behind - 5 lower (was 9)");
		check(AiHunt.partyAverage(new int[0]) == 0, "no members - no penalty");

		// ---- Owner 10.12: the zone aimed two levels above the working level; fits moved one level up.
		check(AiRoutes.ZONE_LEVEL_ABOVE == 2, "the aim of the zone - two levels above (was one)");
		check(AiRoutes.levelMismatch(42, 40) == 0, "Lv 40: a zone of median 42 - no mismatch");
		check(AiRoutes.levelMismatch(41, 40) > AiRoutes.levelMismatch(42, 40), "Lv 40: median 42 beats median 41");
		check(AiRoutes.levelMismatch(43, 40) == AiRoutes.levelMismatch(41, 40), "Lv 40: medians 41 and 43 are both one level off");
		check(AiRoutes.fits(42, 40, 40), "Lv 40: median 42, the weakest 40 - fits");
		check(AiRoutes.fits(43, 41, 40), "Lv 40: median 43 (the aim +1) - fits");
		check(!AiRoutes.fits(44, 41, 40), "Lv 40: median 44 - too strong");
		check(AiRoutes.fits(38, 35, 40), "Lv 40: median 38 (the level -2) - still fits");
		check(!AiRoutes.fits(37, 35, 40), "Lv 40: median 37 (the level -3) - no longer fits (was the lower edge)");
		check(!AiRoutes.fits(42, 44, 40), "Lv 40: the weakest monster 44 (above the level +3) - too strong");
		boolean aimFits = true;
		for (int level = 1; level <= 80; level++)
		{
			aimFits &= AiRoutes.fits(level + AiRoutes.ZONE_LEVEL_ABOVE, level + AiRoutes.ZONE_LEVEL_ABOVE, level) && (AiRoutes.levelMismatch(level + AiRoutes.ZONE_LEVEL_ABOVE, level) == 0);
		}
		check(aimFits, "Lv 1-80: the aimed zone always fits (chooseZone and fits agree)");

		// ---- Owner 10.12: the targets not below the bot's level first; a lower one only when there is none.
		check(AiHunt.notBelow(40, 40) && AiHunt.notBelow(45, 40) && !AiHunt.notBelow(39, 40), "Lv 40: 40 and 45 are not below, 39 is");
		check(AiHunt.higherFirst(List.of(38, 41, 39, 40, 35), x -> AiHunt.notBelow(x, 40)).equals(List.of(41, 40, 38, 39, 35)), "Lv 40, the nearest first 38 41 39 40 35 - takes 41 40, then 38 39 35 (order kept)");
		check(AiHunt.higherFirst(List.of(38, 36, 39), x -> AiHunt.notBelow(x, 40)).equals(List.of(38, 36, 39)), "Lv 40, all below - the nearest lower one stays first");
		check(AiHunt.higherFirst(List.of(42, 40), x -> AiHunt.notBelow(x, 40)).equals(List.of(42, 40)), "Lv 40, all not below - the nearest first");
		check(AiHunt.higherFirst(List.<Integer> of(), x -> AiHunt.notBelow(x, 40)).isEmpty(), "no candidates - none");
		check(AiHunt.dropsForBetter(39, 41, 40), "Lv 40: the autoplay took a 39, a 41 near - takes the 41");
		check(!AiHunt.dropsForBetter(39, 38, 40), "Lv 40: the autoplay took a 39, only lower ones near - keeps it");
		check(!AiHunt.dropsForBetter(40, 42, 40), "Lv 40: the autoplay took a 40 - keeps it");
		check(AiHunt.dropsForBetter(34, 36, 40), "Lv 40: a grey 34 - any better one, as before");

		// ---- Owner 10.12 (reviewer): the cap of the candidates of a party leader counts from the party (ADR-0108: its strength, as the zone); a solo bot - its own level.
		check(AiHunt.capLevel(30, new int[] { 30, 40, 35 }, true) == 37, "a leader 30 in a party of 30 / 40 / 35 - the cap counts from 37: the average 35, three members +2 (was 40)");
		check(AiHunt.capLevel(45, new int[] { 45, 40 }, true) == 43, "the leader 45 with a 40 - 43, the average, two members give nothing (was 45)");
		check(AiHunt.capLevel(30, new int[0], false) == 30, "a solo bot - its own level");
		check(AiHunt.capLevel(30, new int[] { 30, 40 }, false) == 30, "not leading the hunt - its own level");

		// ---- Owner 10.12 (reviewer): the search for a better target than a lower one - once per 10 s; a grey one every tick.
		final long s0 = 5_000_000L;
		check(AiHunt.BETTER_RETRY_MS == 10_000, "a better target than a lower one - searched at most once per 10 s");
		check(AiHunt.triesBetter(39, 40, 0, s0), "Lv 40, a 39 - never searched yet: searches");
		check(!AiHunt.triesBetter(39, 40, s0, s0 + 3_000), "Lv 40, a 39 - searched 3 s ago (one tick): waits");
		check(!AiHunt.triesBetter(39, 40, s0, s0 + 9_999), "Lv 40, a 39 - 9.999 s after the search: waits");
		check(AiHunt.triesBetter(39, 40, s0, s0 + 10_000), "Lv 40, a 39 - 10 s after the search: searches again");
		check(AiHunt.triesBetter(34, 40, s0, s0 + 3_000), "Lv 40, a grey 34 - every tick, as before");
		check(!AiHunt.triesBetter(40, 40, 0, s0), "Lv 40, a 40 - never searches (not below)");

		// ---- Core 04.12c: the socket of core hook H17 (the core classes must be built with setup 09's hooks).
		try
		{
			final java.lang.reflect.Field socket = org.l2jmobius.gameserver.taskmanagers.AutoPlayTaskManager.class.getField("AIBOTS_TARGET");
			check(java.lang.reflect.Modifier.isStatic(socket.getModifiers()) && java.lang.reflect.Modifier.isVolatile(socket.getModifiers()), "H17a: the socket is a static volatile field of the core");
			check(socket.getType() == BiFunction.class, "H17a: the socket is a BiFunction (no class of the module in the core)");
			check(socket.get(null) == null, "before the module starts the socket is empty - the core's choice");
			check(AiBotManager.plugAutoPlayTarget(), "the module plugs itself in");
			@SuppressWarnings("unchecked")
			final BiFunction<Object, Object, Object> plugged = (BiFunction<Object, Object, Object>) socket.get(null);
			check(plugged != null, "after the start the socket is set");
			final Object marker = null;
			check(plugged.apply(null, marker) == marker, "a player that is not a bot keeps the core's choice");
		}
		catch (NoSuchFieldException e)
		{
			check(false, "H17a: the core has no AutoPlayTaskManager.AIBOTS_TARGET - build the core with setup 09 (hooks) first");
		}
		catch (Exception e)
		{
			check(false, "the socket test failed: " + e);
		}

		System.out.println((bad == 0 ? "ALL OK, " : "FAILED " + bad + " of ") + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
