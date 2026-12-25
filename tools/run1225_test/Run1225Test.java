/*
 * L2_Bot_Build - ADR-0120 harness: the corrections after the 5-hour run of 25.12 (AiBot.watchStep, AiFestival, AiMove.rises, AiHunt.atSpot /
 * nearestSpot / walksOn, AiJourney: Mozella, no entry through a floor). Rules on numbers, plans on the real knowledge base, the wiring by the
 * text of the sources and its spoils. No game, no database, no geodata.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

public class Run1225Test
{
	private static int _done;
	private static int _failed;

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			run(Path.of(args[0], "src", "aibots"));
			code = (_failed == 0) && (_done > 0) ? 0 : 1;
			System.out.println(code == 0 ? "RUN 1225 TEST ALL OK (" + _done + ")" : "RUN 1225 TEST FAILED: " + _failed + " of " + _done);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("RUN 1225 TEST FAILED: exception");
		}
		System.exit(code);
	}

	private static void check(boolean ok, String what)
	{
		_done++;
		if (!ok)
		{
			_failed++;
		}
		System.out.println((ok ? "ok   " : "FAIL ") + what);
	}

	private static final long MIN = 60_000L;

	private static void run(Path src) throws Exception
	{
		System.out.println("--- 1. the watchdog of a group");
		check(AiBot.watchStep(true, 0, 9 * MIN) == AiBot.WatchStep.WAIT, "a group, 9 min - waits (before: a re-plan that hid the group's end)");
		check(AiBot.watchStep(true, 0, (10 * MIN) + 1) == AiBot.WatchStep.LEAVE_GROUP, "a group, 10 min - left");
		check(AiBot.watchStep(true, 1, 11 * MIN) == AiBot.WatchStep.LEAVE_GROUP, "a group, the re-plan already done - left all the same");
		check(AiBot.watchStep(false, 0, 7 * MIN) == AiBot.WatchStep.WAIT, "alone, 7 min - waits");
		check(AiBot.watchStep(false, 0, 9 * MIN) == AiBot.WatchStep.REPLAN, "alone, 9 min - re-plans");
		check(AiBot.watchStep(false, 1, 9 * MIN) == AiBot.WatchStep.WAIT, "alone, re-planned - waits");
		check(AiBot.watchStep(false, 1, 15 * MIN) == AiBot.WatchStep.ESCAPE, "alone, 15 min - escapes");
		check(AiBot.watchStep(false, 2, 60 * MIN) == AiBot.WatchStep.WAIT, "alone, escaped - nothing twice");

		System.out.println("--- 2. the Festival of Darkness");
		check(AiFestival.ORACLE_RANGE >= 5200, "the guides 4 163-5 200 away are found: " + AiFestival.ORACLE_RANGE);
		check(AiFestival.breaksUp("dunric", "Dunric", false), "the festival's own party ends with the team");
		check(!AiFestival.breaksUp("dunric", "Cedton", false), "a party of another leader stays");
		check(!AiFestival.breaksUp("dunric", "Dunric", true), "a party with a contract stays");

		System.out.println("--- 3. getting up before a walk");
		check(AiMove.rises(true, false, 0) && AiMove.rises(false, true, 2900), "sits / is getting up - the walk waits");
		check(!AiMove.rises(false, false, 0), "stands - walks");
		check(!AiMove.rises(true, false, 15_001) && !AiMove.rises(true, true, 60_000), "never gets up - the usual stuck rules");

		System.out.println("--- 4. the empty spots of a zone");
		AiData.loadKb();
		AiData.Zone two = null;
		for (AiData.Zone z : AiData.getZones())
		{
			if ((z.spots().length >= 3) && (z.spots()[0].length >= 3))
			{
				two = z;
				break;
			}
		}
		check(two != null, "a zone of three spots in the knowledge base");
		final int[] a = two.spots()[0];
		check(AiHunt.nearestSpot(two, Set.of(), a[0], a[1]) == a, "nothing failed - the nearest spot");
		check(AiHunt.nearestSpot(two, Set.of(0), a[0], a[1]) != a, "it is empty - another one");
		final Set<Integer> all = new java.util.HashSet<>();
		for (int i = 0; i < two.spots().length; i++)
		{
			all.add(i);
		}
		check(AiHunt.nearestSpot(two, all, a[0], a[1]) == a, "all empty - the nearest again");
		check(AiHunt.atSpot(two, Set.of(), a[0], a[1], a[2], 1800) == two.near(a[0], a[1], a[2], 1800), "nothing failed - the zone's own rule");
		check(!AiHunt.atSpot(two, all, a[0], a[1], a[2], 1800), "at an empty spot - not arrived, walks to the next");
		all.remove(1);
		final int[] b = two.spots()[1];
		check(AiHunt.atSpot(two, all, b[0], b[1], b[2], 1800), "at a good spot - arrived");
		check(!AiHunt.atSpot(two, all, b[0], b[1], b[2] + 900, 1800), "at a good spot, another floor - not arrived");
		// ADR-0126: the arrival of a walk - on the floor of the goal only (the basement of the Ivory Tower, 25.12).
		check(!AiMove.atGoal(490, 600, -5260 + 3762), "above the basement - not arrived");
		check(AiMove.atGoal(490, 600, 0) && AiMove.atGoal(600, 600, 800) && AiMove.atGoal(600, 600, -800), "the same floor, a slope up to 800 - arrived");
		check(!AiMove.atGoal(601, 600, 0) && !AiMove.atGoal(0, 600, 801), "too far / another floor - not arrived");
		check(AiHunt.walksOn(false, false, 1760), "Breka's Stronghold, 1 760 from the middle - walks on");
		check(!AiHunt.walksOn(false, false, 250) && !AiHunt.walksOn(true, false, 1760) && !AiHunt.walksOn(false, true, 1760), "in the middle / a dungeon / an empty spot - does not");

		System.out.println("--- 5. the Cruma Tower and the floors");
		AiJourney.Teleporter mozella = null;
		AiJourney.Teleporter cubic = null;
		for (AiJourney.Teleporter t : AiJourney.teleporters())
		{
			mozella = t.npc() == 30483 ? t : mozella;
			cubic = t.npc() == 31843 ? t : cubic;
		}
		check((mozella != null) && (mozella.maxLevel() == 55) && (mozella.dests().size() == 1) && (mozella.dests().get(0).fee() == 0), "Mozella: free, up to 55");
		check(mozella.takes(55) && !mozella.takes(56), "55 - let in, 56 - not");
		check((cubic != null) && (cubic.maxLevel() == 0) && cubic.takes(80), "the others take everybody");
		check(AiJourney.otherFloor(-3439, -6582) && AiJourney.otherFloor(0, 510) && !AiJourney.otherFloor(-3439, -3500), "above the Cubic / a floor of the Ivory Tower - another floor");
		final AiJourney.Dest first = mozella.dests().get(0);
		final AiJourney.Reach reach45 = AiJourney.reach(AiRoutes.field(15631, 142920, -2706, 45), 1_000_000, null);
		final AiJourney.Reach reach60 = AiJourney.reach(AiRoutes.field(15631, 142920, -2706, 60), 1_000_000, null);
		check(arrives(reach45, first), "from Dion, 45: in by Mozella");
		check(!arrives(reach60, first) || !byMozella(reach60), "from Dion, 60: not by Mozella");
		int inside = 0;
		int mozellaWays = 0;
		for (AiData.Zone z : AiData.getZones())
		{
			for (int[] s : z.spots())
			{
				if ((s.length >= 3) && (Math.hypot(s[0] - 17720, s[1] - 113900) < 7000) && (s[2] < -5500))
				{
					inside++;
					final AiJourney.Plan p = AiJourney.toZone(reach45, z);
					final boolean ok = (p != null) && p.exists() && p.legs().stream().anyMatch(l -> (l.tp() != null) && (l.tp().npc() == 30483));
					mozellaWays += ok ? 1 : 0;
					System.out.println("     zone #" + z.id() + " " + z.name() + ": " + (p == null ? "no plan" : p.exists() ? p.describe() : "no way"));
					break;
				}
			}
		}
		check((inside > 0) && (mozellaWays == inside), "every zone inside the tower is entered by Mozella: " + mozellaWays + " of " + inside);

		System.out.println("--- 5a. the closed floors of the Ivory Tower (proved by the geodata: only the lobby leads outside)");
		final int[] base = {84915, 15969, -4289};
		final int[] lobby = {85399, 16197, -3674};
		final int[] second = {85399, 16197, -2804};
		final int[] orb = {87681, 12715, -5250};
		check((AiRoutes.closedFloor(84915, 15969, -4289) == 1) && (AiRoutes.closedFloor(85399, 16197, -2804) == 2) && (AiRoutes.closedFloor(85399, 16197, -2288) == 3) && (AiRoutes.closedFloor(85399, 16197, -1771) == 4), "the basement and three guild floors are closed");
		check((AiRoutes.closedFloor(85399, 16197, -3674) == 0) && (AiRoutes.closedFloor(87681, 12715, -5250) == 0) && (AiRoutes.closedFloor(82480, 148600, -3459) == 0), "the lobby, the ground outside, Giran - open");
		check(!AiRoutes.offroad(85399, 16197, -2804, 85336, 16194, -3664, 3500), "no walk through the floor to Verona");
		for (int[] from : new int[][] {base, second})
		{
			final AiJourney.Reach r = AiJourney.reach(AiRoutes.field(from[0], from[1], from[2], 46), 100_000, null);
			final AiJourney.Plan p = AiJourney.toPoint(r, orb[0], orb[1], orb[2]);
			check(p.exists() && !p.legs().isEmpty() && (p.legs().get(p.legs().size() - 1).dest().z() < -3600) && (p.legs().get(p.legs().size() - 1).dest().z() > -3700), "from " + from[2] + " to the Nebulite Orb: a lift to the lobby, then a walk - " + p.describe());
			check(AiJourney.toPoint(AiJourney.reach(AiRoutes.field(from[0], from[1], from[2], 46), -1, null), orb[0], orb[1], orb[2]).cost() == Double.MAX_VALUE, "  without a teleport - no way");
			check(AiClosedPlace.offFloor(from[0], from[1], from[2], orb[0], orb[1], orb[2]), "  a blind walk out - leaves by the scroll");
		}
		check(AiJourney.toPoint(AiJourney.reach(AiRoutes.field(lobby[0], lobby[1], lobby[2], 46), -1, null), orb[0], orb[1], orb[2]).exists(), "from the lobby - on foot");
		check(!AiClosedPlace.offFloor(base[0], base[1], base[2], 84814, 15886, -4291) && !AiClosedPlace.offFloor(lobby[0], lobby[1], lobby[2], orb[0], orb[1], orb[2]), "to Karin in the basement, out of the lobby - an ordinary walk");
		// 5b. The closed decks near Heine (points of the log).
		check(AiClosedPlace.offDeck(113912, 222648, -3624, 83562, 207905, -3402) && AiClosedPlace.offDeck(114099, 222567, -3544, 111386, 219413, -3536) && AiClosedPlace.offDeck(113992, 217365, -3624, 83562, 207905, -3402), "on a closed deck, the goal outside - leaves by the scroll");
		check(!AiClosedPlace.offDeck(113881, 223336, -3797, 83562, 207905, -3402) && !AiClosedPlace.offDeck(111386, 219413, -3536, 83562, 207905, -3402) && !AiClosedPlace.offDeck(112632, 218984, -3536, 83562, 207905, -3402) && !AiClosedPlace.offDeck(113912, 222648, -3624, 113851, 223159, -3624), "in the water below, in the town, along the same deck - an ordinary walk");
		check(AiRoutes.plan(base[0], base[1], base[2], 82992, 53171, -1492, Set.of(), 46, false) == null, "no road from the basement to Oren");
		final AiJourney.Plan shop = AiJourney.toPoint(AiJourney.reach(AiRoutes.field(82971, 53207, -1488, 46), 100_000, null), 85005, 15638, -4271);
		check(shop.exists() && !shop.legs().isEmpty() && (shop.legs().get(shop.legs().size() - 1).dest().z() < -4200), "from Oren to Marty in the basement: by a lift - " + shop.describe());

		System.out.println("--- 6. every teleporter a road leads to is still reached");
		int reached = 0;
		final StringBuilder lost = new StringBuilder();
		for (AiJourney.Teleporter t : AiJourney.teleporters())
		{
			boolean ok = false;
			for (AiJourney.Arrival arr : reach45.arrivals())
			{
				ok |= AiJourney.walk(arr.field(), t) < Double.MAX_VALUE;
			}
			reached += ok ? 1 : 0;
			if (!ok)
			{
				lost.append(' ').append(t.npc()).append(' ').append(t.name());
			}
		}
		check(lost.isEmpty(), "from Dion by the planner: " + reached + " of " + AiJourney.teleporters().size() + (lost.isEmpty() ? "" : ", lost:" + lost));

		System.out.println("--- 7. the wiring");
		wire(src, "AiBot", "private boolean progressWatch(Player p)", "watchStep(botLed && (p.isInParty()");
		wire(src, "AiFestival", "private static void dissolve(Team t, String why)", "b.leaveParty();");
		wire(src, "AiMove", "private Result go(int x, int y, int z, int arrive, String why, Npc npc)", "if (getsUp(player, now))");
		wire(src, "AiHunt", "private void hunt(Player player, AiData.Zone zone)", "walkToSpot(player, zone)");
		wire(src, "AiHunt", "private void hunt(Player player, AiData.Zone zone)", "_toSpot = here;");
		wire(src, "AiHunt", "private void emptyZone(Player player, AiData.Zone zone)", "nearestSpot(zone, _failedSpots,");
		check(Files.readString(src.resolve("AiMove.java")).contains("if (atGoal(dist, arrive, z - player.getZ()))"), "AiMove.go asks atGoal");
		check(Files.readString(src.resolve("AiHunt.java")).contains("!atSpot(zone, zone == _dungeonZone ? Set.of() : _failedSpots,"), "AiHunt: the tick asks atSpot");
		check(!method(src, "AiJourney", "private static Stand entries(Teleporter t)").contains("RELAXED"), "AiJourney.entries: no entry without the slope check");
		final String journey = Files.readString(src.resolve("AiJourney.java"));
		check(journey.indexOf("if (otherFloor(me.getZ(), gz))") < journey.indexOf("bot.payAndTeleport(dest.fee()"), "AiJourney: the floor is asked before the teleport");
	}

	private static boolean arrives(AiJourney.Reach r, AiJourney.Dest d)
	{
		return r.arrivals().stream().anyMatch(a -> (a.field().x == d.x()) && (a.field().y == d.y()) && (a.field().z == d.z()));
	}

	private static boolean byMozella(AiJourney.Reach r)
	{
		return r.arrivals().stream().anyMatch(a -> a.legs().stream().anyMatch(l -> (l.tp() != null) && (l.tp().npc() == 30483)));
	}

	private static void wire(Path src, String file, String signature, String text) throws Exception
	{
		final String m = method(src, file, signature);
		check(m.contains(text), file + ": " + text);
		check(!m.replace(text, "").contains(text), "  spoiled - caught");
	}

	/** The text of a method: from its signature to the closing brace of its indent. */
	private static String method(Path src, String file, String signature) throws Exception
	{
		final String s = Files.readString(src.resolve(file + ".java")).replace("\r\n", "\n");
		final int from = s.indexOf("\t" + signature + "\n");
		final int to = from < 0 ? -1 : s.indexOf("\n\t}\n", from);
		return to < 0 ? "" : s.substring(from, to);
	}
}
