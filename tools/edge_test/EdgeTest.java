package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.l2jmobius.gameserver.entity.World;

/**
 * ADR-0117 harness (owner report 25.12: Ulanor stepped back off the map): the pure rules of the edge of the world and of the monsters'
 * chase range (life.ini MobChaseRange), and the places of the source that must ask them. No game, no database, no KB. The project root is the argument.
 */
public class EdgeTest
{
	private static int _ok;
	private static int _bad;

	private static void check(boolean cond, String what)
	{
		if (cond)
		{
			_ok++;
		}
		else
		{
			_bad++;
			System.out.println("FAIL: " + what);
		}
	}

	private static void has(Path root, String file, String text) throws Exception
	{
		final String src = Files.readString(root.resolve("src").resolve("aibots").resolve(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
		check(src.contains(text), file + " lacks: " + text);
	}

	private static void lacks(Path root, String file, String text) throws Exception
	{
		final String src = Files.readString(root.resolve("src").resolve("aibots").resolve(file), StandardCharsets.UTF_8);
		check(!src.contains(text), file + " still has: " + text);
	}

	public static void main(String[] args) throws Exception
	{
		final int x0 = World.WORLD_X_MIN;
		check(AiMove.edgeDistance(x0, 0) == 0, "distance on the edge");
		check(AiMove.edgeDistance(-131076, 94219) == -4, "Ulanor 25.12 is beyond");
		check(AiMove.edgeDistance(World.WORLD_X_MAX - 10, 0) == 10, "east edge");
		check(AiMove.edgeDistance(0, World.WORLD_Y_MIN + 7) == 7, "north edge");
		check(AiMove.edgeDistance(0, World.WORLD_Y_MAX - 7) == 7, "south edge");
		check(AiMove.EDGE_RESCUE < AiMove.EDGE_STEP, "the rescue is inside the strip of no steps");
		check(AiMove.edgeSafe(0, 0, 650, 0), "a step in the middle");
		check(!AiMove.edgeSafe(x0 + 2100, 0, x0 + 1900, 0), "no step into the strip");
		check(!AiMove.edgeSafe(x0 + 1800, 0, x0 + 1600, 0), "in the strip - no step towards the edge");
		check(AiMove.edgeSafe(x0 + 1600, 0, x0 + 1900, 0), "in the strip - a step out is taken");
		check(AiMove.edgeSafe(x0 + 1600, 0, x0 + 1600, 400), "in the strip - along the edge");

		check(AiLife.MOB_CHASE_DEFAULT == 10_000, "owner 25.12: a monster gives up 10000 from its spawn");
		check(AiLife.mobChase(10_000) == 10_000, "the default passes");
		check(AiLife.mobChase(0) == 0, "0 - the core's own rule");
		check(AiLife.mobChase(-5) == 0, "a negative number is 0");
		check(AiLife.mobChase(300) == AiLife.MOB_CHASE_MIN, "too short a range is raised");
		check(AiLife.mobChase(900_000) == AiLife.MOB_CHASE_MAX, "too long a range is cut");

		final Path root = Path.of(args[0]);
		has(root, "AiTactics.java", "AiMove.edgeSafe(me.getX(), me.getY(), x, y) && canWalk(me, x, y, z)");
		has(root, "AiLife.java", "AiMobInfo.plugChase(mobChaseRange())");
		has(root, "AiMobInfo.java", "NpcConfig.AGGRO_DISTANCE_CHECK_ENABLED = on");
		has(root, "AiMobInfo.java", "NpcConfig.AGGRO_DISTANCE_CHECK_RESTORE_LIFE = ");
		lacks(root, "AiTacticsKite.java", "LEASH");
		has(root, "AiTacticsKite.java", "!AiMove.edgeSafe(me.getX(), me.getY(), x, y)");
		has(root, "AiHunt.java", "AiMove.edgeSafe(player.getX(), player.getY(), x, y) && geo.canMoveToTarget(");
		has(root, "AiHunt.java", "AiMove.edgeSafe(player.getX(), player.getY(), x, y) && _bot.getMove().canReach(x, y, z)");
		has(root, "AiCombat.java", "!AiMove.edgeSafe(me.getX(), me.getY(), x, y)");
		has(root, "AiBot.java", "if (edgeRescue(p))");
		has(root, "AiBot.java", "p.getLocation().setXYZ(");

		System.out.println(_bad == 0 ? "EDGE TEST ALL OK (" + _ok + ")" : "EDGE TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
		System.exit(_bad == 0 ? 0 : 1);
	}
}
