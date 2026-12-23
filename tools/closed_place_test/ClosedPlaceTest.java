/*
 * L2_Bot_Build - harness of ADR-0091: AiClosedPlace (pure rules) on the real kb files, the memo AiRoutes.travelReserve and the clan queue's
 * neighbours are in their own harnesses. Run: tools\closed_place_test\run.ps1.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class ClosedPlaceTest
{
	private static int _n;
	private static int _bad;

	private static void check(boolean ok, String what)
	{
		_n++;
		if (!ok)
		{
			_bad++;
			System.out.println("FAIL " + what);
		}
	}

	private static int i(Object o)
	{
		return ((Number) o).intValue();
	}

	private static String text(Path p) throws Exception
	{
		return Files.readString(p).replace("\r\n", "\n");
	}

	public static void main(String[] args) throws Exception
	{
		final Path root = Path.of(args[0]);
		AiData.loadKb();
		// The spots of the run 21.12 (debug.log): the halls after a festival and the spot itself.
		check(AiClosedPlace.inOracleHall(-81261, 86531, -5147), "Dusk: the escape's landing");
		check(AiClosedPlace.inOracleHall(-80141, 86559, -5147), "Dusk: 1 100 away");
		check(AiClosedPlace.inOracleHall(-77200, 88200, -5152), "Dusk: an arena");
		check(AiClosedPlace.inOracleHall(-78000, 111500, -4896), "Dawn");
		check(!AiClosedPlace.inOracleHall(-80749, 149834, -3043), "Gludin is no Oracle");
		check(!AiClosedPlace.inOracleHall(-81261, 86531, -3000), "the ground above is no Oracle");
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			check(AiClosedPlace.insideOf(d.x(), d.y(), d.z()) == d, d.name() + ": its own spot");
			check(AiClosedPlace.closedOff(d.x(), d.y(), d.z(), d.x() + 900, d.y(), d.z()) == null, d.name() + ": a walk inside");
			check(AiClosedPlace.closedOff(d.x(), d.y(), d.z(), 82698, 148638, -3473) == d, d.name() + ": no walk to Giran");
			check(AiClosedPlace.closedOff(82698, 148638, -3473, d.x(), d.y(), d.z()) == null, d.name() + ": from Giran - the journey's own entrance");
			check(AiClosedPlace.insideOf(d.x(), d.y(), d.z() + 887) == null, d.name() + ": the ground above");
		}
		@SuppressWarnings("unchecked")
		final List<Map<String, Object>> towns = (List<Map<String, Object>>) ((Map<String, Object>) AiData.parseJson(text(root.resolve("kb/travel.json")))).get("towns");
		for (Map<String, Object> t : towns)
		{
			final int x = i(t.get("x"));
			final int y = i(t.get("y"));
			final int z = i(t.get("z"));
			check((AiClosedPlace.insideOf(x, y, z) == null) && !AiClosedPlace.inOracleHall(x, y, z), "a town is open: " + t.get("gk"));
		}
		@SuppressWarnings("unchecked")
		final List<Map<String, Object>> zones = (List<Map<String, Object>>) ((Map<String, Object>) AiData.parseJson(text(root.resolve("kb/hunting_zones.json")))).get("zones");
		int inside = 0;
		for (Map<String, Object> z : zones)
		{
			final List<?> c = (List<?>) z.get("center");
			final AiSignsRules.Dungeon d = AiClosedPlace.insideOf(i(c.get(0)), i(c.get(1)), i(c.get(2)));
			if (d != null)
			{
				inside++;
				System.out.println("  zone in " + d.name() + ": " + z.get("name") + " " + c);
			}
			check(!AiClosedPlace.inOracleHall(i(c.get(0)), i(c.get(1)), i(c.get(2))), "no hunting zone in an Oracle: " + z.get("name"));
		}
		System.out.println("zones " + zones.size() + ", in dungeons " + inside);
		// The memo of the travel reserve = the count, for poor and rich, twice, and after a change of the walking costs.
		final int[][] spots =
		{
			{
				82698,
				148638
			},
			{
				-80749,
				149834
			},
			{
				15600,
				142900
			},
			{
				147450,
				27000
			}
		};
		for (int round = 0; round < 3; round++)
		{
			for (int[] s : spots)
			{
				for (int level = 5; level <= 75; level += 10)
				{
					for (long adena : new long[]
					{
						0,
						900,
						15_000,
						AiRoutes.RESERVE_RICH,
						5_000_000
					})
					{
						check(AiRoutes.travelReserve(level, s[0], s[1], adena) == AiRoutes.countReserve(AiRoutes.nearestTownAnyDistance(s[0], s[1]), level, adena), "travelReserve " + s[0] + "," + s[1] + " lv " + level + " adena " + adena + " round " + round);
					}
				}
			}
			if (round == 1)
			{
				AiRoutes.costsChanged();
			}
		}
		// The wiring by the text of the sources.
		final Path src = root.resolve("src/aibots");
		check(text(src.resolve("AiMove.java")).contains("if (AiClosedPlace.leaveFor(_bot, player, x, y, z, why))"), "AiMove.go asks leaveFor");
		check(text(src.resolve("AiSignsDungeon.java")).contains("if (AiClosedPlace.oracleTick(bot, me))"), "riftTick calls oracleTick");
		check(text(src.resolve("AiClosedPlace.java")).contains("AiFestival.busy(bot) || AiCompanion.serving(bot)"), "a festival team and the companion on service stay");
		if (_bad > 0)
		{
			System.out.println("CLOSED PLACE TEST FAILED: " + _bad + " of " + _n);
			System.exit(1);
		}
		System.out.println("CLOSED PLACE TEST ALL OK, " + _n);
		System.exit(0);
	}
}
