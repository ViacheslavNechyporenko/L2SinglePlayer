package org.l2jmobius.gameserver.aibots;

/**
 * Core 06.12 harness (owner quiz 06.12 "do not let in + lead out"; TEMPORARY - remove with the rules when the Dimensional Rift is
 * implemented): the pure rules of AiSignsRules - the box of the Dimensional Rift and its waiting hall (dimensional_rift.sql, type 0
 * rooms 1 and 0), the Rift Post / rift NPC ids, the dialog commands that put a player into the rift. No game, no database, no KB.
 * <p>
 * Build the module ({@code javac --release 27 --enable-preview -proc:none -d <module classes> -cp "server/libs/*" src/aibots/*.java}), then
 * {@code javac --release 27 --enable-preview -d <out> -cp "<module classes>;server/libs/*" tools/rift_test/RiftTest.java} and
 * {@code java --enable-preview -cp "<out>;<module classes>;server/libs/*" org.l2jmobius.gameserver.aibots.RiftTest}.
 */
public class RiftTest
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

	static void place(int x, int y, int z, boolean rift, boolean hall, String what)
	{
		check(AiSignsRules.inRift(x, y, z) == rift, what + " (" + x + "," + y + "," + z + "): inRift " + rift);
		check(AiSignsRules.inRiftHall(x, y, z) == hall, what + " (" + x + "," + y + "," + z + "): inRiftHall " + hall);
	}

	/** The points of the task: the scripts' entry spot and the hall's spot (SQL) in the hall, a room, Giran. */
	static void places()
	{
		place(-114755, -179466, -6752, true, true, "entry spot of the scripts");
		place(-114790, -180576, -6752, true, true, "waiting hall spot of the SQL");
		place(AiSignsRules.RIFT_HALL_X, AiSignsRules.RIFT_HALL_Y, AiSignsRules.RIFT_HALL_Z, true, true, "RIFT_HALL_X/Y/Z constants");
		place(-111976, -182448, -6752, true, false, "a room of the rift");
		place(83400, 147900, -3400, false, false, "Giran");
		place(-114790, -180576, -3400, false, false, "above the hall (z out of the box)");
	}

	/** Every edge of the rift's box and of the hall: the edge itself inside, one step past it outside. */
	static void edges()
	{
		final int y = -180000; // Inside both boxes by y.
		final int z = -6752;
		// The rift box by x (y, z inside; out of the hall by x).
		place(-120576, y, z, true, false, "rift min x");
		place(-120577, y, z, false, false, "rift min x - 1");
		place(-109024, y, z, true, false, "rift max x");
		place(-109023, y, z, false, false, "rift max x + 1");
		// The rift box by y (x out of the hall).
		final int x = -111976;
		place(x, -187328, z, true, false, "rift min y");
		place(x, -187329, z, false, false, "rift min y - 1");
		place(x, -172880, z, true, false, "rift max y");
		place(x, -172879, z, false, false, "rift max y + 1");
		// The z of both boxes (a point of the hall).
		place(-114790, y, -6816, true, true, "min z");
		place(-114790, y, -6817, false, false, "min z - 1");
		place(-114790, y, -6240, true, true, "max z");
		place(-114790, y, -6239, false, false, "max z + 1");
		// The hall by x and y (still in the rift past its edge).
		place(-115440, y, z, true, true, "hall min x");
		place(-115441, y, z, true, false, "hall min x - 1");
		place(-114160, y, z, true, true, "hall max x");
		place(-114159, y, z, true, false, "hall max x + 1");
		place(-114790, -182160, z, true, true, "hall min y");
		place(-114790, -182161, z, true, false, "hall min y - 1");
		place(-114790, -178048, z, true, true, "hall max y");
		place(-114790, -178047, z, true, false, "hall max y + 1");
	}

	static void entry(String command, boolean expected)
	{
		check(AiSignsRules.riftEntry(command) == expected, "riftEntry [" + command + "] = " + expected);
	}

	/** The commands that put a player into the rift (with / without "bypass", "-h", any case, spaces around) and the ones that do not. */
	static void commands()
	{
		// The Rift Post's own entry (npc bypass).
		entry("npc_268477312_EnterRift 1", true);
		entry("bypass -h npc_268477312_EnterRift 1", true);
		entry("bypass npc_268477312_EnterRift 1", true);
		entry("  NPC_5_enterrift 3  ", true);
		entry("BYPASS -H npc_5_ENTERRIFT", true);
		// OracleTeleport: Dimensional, 5.htm (the town priests' "I'll do it!", no -h), zigurratDimensional.
		entry("Script OracleTeleport Dimensional", true);
		entry("bypass -h Script OracleTeleport Dimensional", true);
		entry("script oracleteleport dimensional", true);
		entry("bypass Script OracleTeleport 5.htm", true);
		entry("Script OracleTeleport 5.htm", true);
		entry("bypass -h Script OracleTeleport 5.HTM", true);
		entry("Script OracleTeleport zigurratDimensional", true);
		entry("bypass -h Script OracleTeleport ZIGURRATDIMENSIONAL", true);
		entry("  Script   OracleTeleport   Dimensional  ", true);
		// Quest 635.
		entry("Script Q00635_IntoTheDimensionalRift TELEPORT", true);
		entry("bypass -h Script Q00635_IntoTheDimensionalRift teleport", true);
		entry("bypass Script q00635_intothedimensionalrift Teleport", true);
		// Not entries: the way out, the Blood Offering, the bare script, the Rift Post's chat pages, other things.
		entry("Script OracleTeleport Return", false);
		entry("bypass -h Script OracleTeleport Return", false);
		entry("Script OracleTeleport Festival", false);
		entry("bypass -h Script OracleTeleport Festival", false);
		entry("Script OracleTeleport", false);
		entry("bypass -h Script OracleTeleport", false);
		entry("npc_123_Chat 2", false);
		entry("bypass npc_123_Chat 3", false);
		entry("Script OracleTeleport 4.htm", false);
		entry("Script Q00635_IntoTheDimensionalRift 31494-02.htm", false);
		entry("Script SevenSignsGuides necro", false);
		entry("npc_abc_EnterRift 1", true); // AiAct.choose hands "EnterRift 1" to the NPC whatever the id is.
		entry("npc_%objectId%_EnterRift 1", true);
		entry("npc__EnterRift 1", false); // AiAct.choose does not run it (no "_" after the id).
		entry("link default/31488-1.htm", false);
		entry("", false);
		entry("   ", false);
		entry(null, false);
	}

	/** The Rift Post and the rift NPC ids on their edges. */
	static void npcs()
	{
		check(!AiSignsRules.riftPost(31487), "riftPost 31487 false");
		check(AiSignsRules.riftPost(31488), "riftPost 31488 true");
		check(AiSignsRules.riftPost(31493), "riftPost 31493 true");
		check(!AiSignsRules.riftPost(31494), "riftPost 31494 false (Dimensional Gate Keeper)");
		check(!AiSignsRules.riftPost(31507), "riftPost 31507 false");
		check(!AiSignsRules.riftPost(31508), "riftPost 31508 false");
		check(!AiSignsRules.riftNpc(31487), "riftNpc 31487 false");
		check(AiSignsRules.riftNpc(31488), "riftNpc 31488 true");
		check(AiSignsRules.riftNpc(31493), "riftNpc 31493 true");
		check(AiSignsRules.riftNpc(31494), "riftNpc 31494 true");
		check(AiSignsRules.riftNpc(31507), "riftNpc 31507 true");
		check(!AiSignsRules.riftNpc(31508), "riftNpc 31508 false");
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			places();
			edges();
			commands();
			npcs();
			if (bad == 0)
			{
				System.out.println("ALL OK, " + ok);
				code = 0;
			}
			else
			{
				System.out.println("FAILED " + bad + " of " + (ok + bad));
			}
		}
		catch (Throwable t)
		{
			t.printStackTrace();
		}
		System.exit(code);
	}
}
