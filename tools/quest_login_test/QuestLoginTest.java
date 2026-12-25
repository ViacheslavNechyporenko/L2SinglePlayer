/*
 * L2_Bot_Build - ADR-0127 harness: the quests are loaded when a bot enters the world (AiBot.spawn, by the text of the sources), and the journeys
 * from the hall of the Cruma Tower's 1st floor do not leave the tower to come back (AiJourney.reach) - on the real knowledge base, at the places
 * of the log of 25.12. No game, no database, no geodata.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class QuestLoginTest
{
	private static int _done;
	private static int _failed;

	/** Where the bots of the run of 25.12 planned (Nymynn, Valmar, Maznak, Belkas, Skarra), and the way they walk to Penelope. */
	private static final int[][] HALL =
	{
		{17776, 113968, -11667},
		{17733, 114238, -11678},
		{17809, 114636, -11698},
		{17766, 115113, -11743},
		{17699, 115264, -11775},
		{17591, 115513, -11784},
		{17655, 115682, -11813},
		{17595, 115625, -11802},
		{17827, 115872, -11845},
		{17655, 116309, -11909},
		{16600, 117160, -12160}
	};

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			run(Path.of(args[0], "src", "aibots"));
			code = (_failed == 0) && (_done > 0) ? 0 : 1;
			System.out.println(code == 0 ? "QUEST LOGIN TEST ALL OK (" + _done + ")" : "QUEST LOGIN TEST FAILED: " + _failed + " of " + _done);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("QUEST LOGIN TEST FAILED: exception");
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

	/** The quests are loaded after the character and before it stands in the world. */
	private static boolean loads(String source)
	{
		final int from = source.indexOf("synchronized void spawn()");
		final int load = source.indexOf("Player.load(objectId)", from);
		final int quests = source.indexOf("Quest.playerEnter(player);", from);
		final int world = source.indexOf("player.spawnMe(", from);
		return (from >= 0) && (from < load) && (load < quests) && (quests < world);
	}

	/** The chain lands in the hall of the gatekeeper it began at. */
	private static boolean returns(AiJourney.Plan plan)
	{
		final List<AiJourney.Leg> legs = plan.legs();
		if (legs.isEmpty() || (legs.get(0).kind() != AiJourney.Kind.TELEPORT))
		{
			return false;
		}
		for (AiJourney.Leg leg : legs)
		{
			if ((leg.kind() == AiJourney.Kind.TELEPORT) && AiJourney.sameHall(legs.get(0).tp(), leg.dest()))
			{
				return true;
			}
		}
		return false;
	}

	private static void run(Path src) throws Exception
	{
		System.out.println("--- 1. the quests of a bot that enters the game");
		final String bot = Files.readString(src.resolve("AiBot.java"));
		check(loads(bot), "AiBot.spawn loads the quests after the character, before the world");
		check(!loads(bot.replace("Quest.playerEnter(player);", "")), "spoil: without the call it is noticed");
		int loaders = 0;
		try (java.util.stream.Stream<Path> files = Files.list(src))
		{
			for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList())
			{
				loaders += Files.readString(f).split("[^.\\w]Player\\.load\\(", -1).length - 1;
			}
		}
		check(loaders == 1, "a character is loaded in one place only: " + loaders);

		System.out.println("--- 2. the hall of the Cruma Tower");
		AiData.loadKb();
		final AiData.Zone second = zone(541);
		final AiData.Zone first = zone(457);
		check((second != null) && (first != null), "zones 541 (2nd floor) and 457 (1st floor) are in the base");
		double before = 0;
		for (int[] at : HALL)
		{
			final String where = at[0] + "," + at[1] + "," + at[2];
			final AiJourney.Reach reach = AiJourney.reach(AiRoutes.field(at[0], at[1], at[2], 47), 500_000, new int[]
			{
				15631,
				142885,
				-2696,
				1
			});
			final AiJourney.Plan up = AiJourney.toZone(reach, second);
			check(!up.walkOnly() && (up.legs().size() == 1) && "Penelope".equals(up.first().tp().name()), where + " to the 2nd floor: " + up.describe() + ", cost " + (int) up.cost());
			check(up.firstWalk() < 20_000, where + ": the walk to Penelope is counted alike everywhere: " + (int) up.firstWalk());
			check((before == 0) || (Math.abs(up.cost() - before) < 3500), where + ": no jump of the cost from the place before");
			before = up.cost();
			final AiJourney.Plan here = AiJourney.toZone(reach, first);
			check(here.exists() && here.walkOnly(), where + " to a zone of the 1st floor: " + here.describe());
		}
		final AiJourney.Plan walk = AiJourney.toZone(AiJourney.reach(AiRoutes.field(17655, 115682, -11813, 47), Long.MIN_VALUE, null), first);
		check(walk.walkOnly(), "\"on foot only\" stays on foot");

		System.out.println("--- 3. the whole world: no journey comes back to the hall it began in");
		int plans = 0;
		int back = 0;
		int none = 0;
		final StringBuilder bad = new StringBuilder();
		for (AiJourney.Teleporter t : AiJourney.teleporters())
		{
			for (int level : new int[]
			{
				25,
				47
			})
			{
				if ((level == 25) && ((t.npc() % 3) != 0))
				{
					continue; // A third of the places for the low level: the rule does not know levels.
				}
				final AiJourney.Reach reach = AiJourney.reach(AiRoutes.field(t.x(), t.y(), t.z(), level), 500_000, null);
				for (AiData.Zone z : AiData.getZones())
				{
					final AiJourney.Plan p = AiJourney.toZone(reach, z);
					plans++;
					if (!p.exists())
					{
						none++;
					}
					else if (returns(p) && (back++ < 5))
					{
						bad.append("\n     ").append(t.name()).append(" -> ").append(z.id()).append(": ").append(p.describe());
					}
				}
			}
		}
		check((plans > 10_000) && (back == 0), plans + " journeys, coming back " + back + ", no way " + none + bad);
	}

	private static AiData.Zone zone(int id)
	{
		for (AiData.Zone z : AiData.getZones())
		{
			if (z.id() == id)
			{
				return z;
			}
		}
		return null;
	}
}
