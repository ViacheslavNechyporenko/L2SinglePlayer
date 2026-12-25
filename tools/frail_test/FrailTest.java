package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * ADR-0117 harness (owner 25.12): the vulnerable supports - the pure rules of AiFrail and of the wait for a resurrection, and the places
 * of the source that must ask them. No game, no database, no KB. The project root is the argument.
 */
public class FrailTest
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

	private static double[] p(double x, double y)
	{
		return new double[]
		{
			x,
			y
		};
	}

	/** Eight points 1000 around the origin: 0 east, 2 north (+y), 4 west, 6 south. */
	private static double[][] ring()
	{
		final double[][] r = new double[8][];
		for (int i = 0; i < 8; i++)
		{
			r[i] = p(Math.round(Math.cos((Math.PI * i) / 4) * 1000), Math.round(Math.sin((Math.PI * i) / 4) * 1000));
		}
		return r;
	}

	private static boolean[] all(boolean v)
	{
		final boolean[] ok = new boolean[8];
		java.util.Arrays.fill(ok, v);
		return ok;
	}

	public static void main(String[] args) throws Exception
	{
		// Who: the owner's list 25.12 - Prophet, Shillien Elder, Elven Elder, Bishop, above them, and their first professions.
		for (int id : new int[]
		{
			15,
			16,
			97,
			17,
			98,
			29,
			30,
			105,
			42,
			43,
			112
		})
		{
			check(AiFrail.isClass(id), "class " + id + " is a vulnerable support");
		}
		// Not: Warlock 14, Elemental Summoner 28, Blade Dancer 34, Sword Singer 21, Warcryer 52, Overlord 51, Orc Shaman 50, Phantom Summoner 41,
		// Human Mage 10, Wizard 11, Elven Mage 25, Dark Mage 38, the third professions of the self-sufficient ones.
		for (int id : new int[]
		{
			14,
			28,
			34,
			21,
			52,
			51,
			50,
			41,
			10,
			11,
			25,
			38,
			96,
			104,
			107,
			100,
			116,
			115,
			0,
			53
		})
		{
			check(!AiFrail.isClass(id), "class " + id + " is not one");
		}
		check(AiFrail.CLASSES.size() == 11, "eleven classes");
		check(!AiFrail.is(null) && !AiFrail.alone(null), "no player");

		// When it leaves (quiz 25.12 "when it loses").
		check(!AiFrail.losing(0, 0.1), "nobody on it");
		check(!AiFrail.losing(1, 0.5), "one monster, half of the HP - fights on");
		check(AiFrail.losing(1, 0.49), "one monster, below half");
		check(!AiFrail.losing(2, 0.7), "two monsters, 70 %");
		check(AiFrail.losing(2, 0.69), "two monsters, below 70 %");
		check(AiFrail.losing(3, 0.6), "three monsters, 60 %");
		check(!AiFrail.losing(1, 0.6), "one monster, 60 %");
		check((AiFrail.PANIC_HP == 0.5) && (AiFrail.PANIC_HP_PACK == 0.7), "the numbers of the quiz");

		// A stopped monster.
		check(AiFrail.stopped(true, false, 50, 80), "asleep / stunned next to the bot");
		check(!AiFrail.stopped(false, true, 100, 80), "rooted within its reach");
		check(!AiFrail.stopped(false, true, 80 + AiFrail.SAFE_GAP, 80), "rooted at the edge of the gap");
		check(AiFrail.stopped(false, true, 80 + AiFrail.SAFE_GAP + 1, 80), "rooted and left behind");
		check(!AiFrail.stopped(false, false, 2000, 80), "free, however far");

		// The order.
		check(AiFrail.decide(true, false, 0) == AiFrail.Move.SAFE, "all stopped - reads");
		check(AiFrail.decide(true, true, AiFrail.RELOG_AFTER_MS * 2) == AiFrail.Move.SAFE, "all stopped beats everything");
		check(AiFrail.decide(false, true, AiFrail.RELOG_AFTER_MS * 2) == AiFrail.Move.CAST, "a cast is not cut by the relog");
		check(AiFrail.decide(false, false, AiFrail.RELOG_AFTER_MS - 1) == AiFrail.Move.RUN, "runs before the time");
		check(AiFrail.decide(false, false, AiFrail.RELOG_AFTER_MS) == AiFrail.Move.RELOG, "relogs at the time");
		check((AiFrail.RELOG_AFTER_MS >= 60_000) && (AiFrail.RELOG_AFTER_MS <= 120_000), "owner: within 1-2 minutes");
		check(AiFrail.STOP_LAND >= 50, "a high chance");

		// The run: away from the spawn.
		final double[][] ring = ring();
		final double[][] none = new double[0][];
		int best = AiFrail.choose(0, 0, ring, all(true), new double[][]
		{
			p(-3000, 0)
		}, new double[][]
		{
			p(-200, 0)
		}, none);
		check(best == 0, "spawn in the west - runs east, got " + best);
		// The monster stands in the east, its spawn in the west: the spawn decides.
		best = AiFrail.choose(0, 0, ring, all(true), new double[][]
		{
			p(-3000, 0)
		}, new double[][]
		{
			p(400, 0)
		}, none);
		check((best == 1) || (best == 7) || (best == 0), "past the monster, still away from the spawn, got " + best);
		// An aggressive monster's circle on the best way: another direction.
		best = AiFrail.choose(0, 0, ring, all(true), new double[][]
		{
			p(-3000, 0)
		}, new double[][]
		{
			p(-200, 0)
		}, new double[][]
		{
			{
				700,
				0,
				400
			}
		});
		check((best == 1) || (best == 7), "round the aggressive one, got " + best);
		// Circles everywhere but the west: the clean way wins though another leads farther from the spawn.
		final double[][] wall = new double[7][];
		int n = 0;
		for (int i = 0; i < 8; i++)
		{
			if (i != 4)
			{
				wall[n++] = new double[]
				{
					ring[i][0] * 0.7,
					ring[i][1] * 0.7,
					250
				};
			}
		}
		best = AiFrail.choose(0, 0, ring, all(true), new double[][]
		{
			p(0, -9000)
		}, new double[][]
		{
			p(0, -8000)
		}, wall);
		check(best == 4, "the only clean way, got " + best);
		// Only what can be walked.
		final boolean[] ok = all(false);
		ok[3] = true;
		best = AiFrail.choose(0, 0, ring, ok, new double[][]
		{
			p(-3000, 0)
		}, new double[][]
		{
			p(-200, 0)
		}, none);
		check(best == 3, "the only walkable one, got " + best);
		check(AiFrail.choose(0, 0, ring, all(false), none, none, none) == -1, "nowhere to walk");
		check(AiFrail.choose(0, 0, ring, all(true), none, none, none) == 0, "nobody known - the first");
		check(Math.abs(AiFrail.toSegment(0, 500, -1000, 0, 1000, 0) - 500) < 0.001, "the distance to a segment");
		check(Math.abs(AiFrail.toSegment(2000, 0, -1000, 0, 1000, 0) - 1000) < 0.001, "past its end");
		check(Math.abs(AiFrail.toSegment(3, 4, 0, 0, 0, 0) - 5) < 0.001, "a segment of no length");

		// The fighters of the party.
		check(!AiFrail.fightersDown(List.of()), "no fighters near - nobody to raise");
		check(AiFrail.fightersDown(List.of(true)), "the only fighter is dead");
		check(AiFrail.fightersDown(List.of(true, true, true)), "all three dead");
		check(!AiFrail.fightersDown(List.of(true, false)), "one still fights");
		check(!AiFrail.fightersDown(List.of(false)), "alive");

		// The wait for a resurrection.
		check(AiRevive.RES_WAIT_MS == 120_000, "owner quiz 25.12: two minutes");
		check(AiRevive.RES_CARRY == 20, "owner 25.12: twenty scrolls");
		check(AiRevive.waits(true, false, false, false, false), "a reviver near");
		check(AiRevive.waits(false, true, true, false, false), "in a party, a live member near");
		check(!AiRevive.waits(false, true, false, false, false), "in a party, everybody dead or far");
		check(!AiRevive.waits(false, false, true, true, false), "no party, an ally near, nothing to hand");
		check(AiRevive.waits(false, false, false, true, true), "its own scrolls and a live ally near");
		check(!AiRevive.waits(false, false, false, false, true), "its own scrolls, nobody alive");
		check((AiRevive.HAND_OVER > 0) && (AiRevive.HAND_OVER <= AiRevive.RES_CARRY), "the hand-over is a part of the stock");

		final Path root = Path.of(args[0]);
		has(root, "AiHunt.java", "if (AiFrail.alone(player))\n\t\t{\n\t\t\treturn AiFrail.losing(attackers, hp);");
		has(root, "AiHunt.java", "if (AiFrail.alone(player) && (player.getKarma() <= 0))");
		has(root, "AiHunt.java", "switch (AiFrail.step(_bot, player, on, ranMs))");
		has(root, "AiHunt.java", "_bot.relog(");
		has(root, "AiHunt.java", "_fleeTo = AiFrail.alone(player) ? frailPoint(player) : fleePoint(player);");
		has(root, "AiBot.java", "_hunt.clearChasers(p, runOut, now - _clearSince)");
		has(root, "AiBot.java", "if (!hasEscapeScroll() || !beginReading(true, \"PANIC: after a relog\"))");
		has(root, "AiBot.java", "AiRevive.handOver(this, player);");
		has(root, "AiBot.java", "|| AiFrail.alone(p);");
		has(root, "AiFrail.java", "AiMove.edgeSafe(x0, y0, x, y)");
		has(root, "AiFrail.java", "AiWalls.crosses(x0, y0, z0, x, y, zs[i])");
		has(root, "AiFrail.java", "AiTacticsOdds.landChance(me, target, x) >= STOP_LAND");
		has(root, "AiTacticsKite.java", "final boolean frail = AiFrail.is(me) && me.isInParty();");
		has(root, "AiTacticsKite.java", "if (!frail && !AiTactics.hasRanged(me))");
		has(root, "AiTacticsFight.java", "|| (role == Role.ARCHER) || AiFrail.is(me)))");
		has(root, "AiRevive.java", "final boolean desperate = AiFrail.is(me) && AiFrail.fightersDown(me);");
		has(root, "AiRevive.java", "if (fighting && !desperate && (role(me) != AiTactics.Role.HEALER))");
		has(root, "AiRevive.java", "AiSocial.giveFromDead(dead, p, scroll.getId(),");
		has(root, "AiSocial.java", "(donor.isDead() != deadDonor) || receiver.isDead()");
		has(root, "AiSocial.java", "if (AiCompanion.keeps(donor, itemId))");
		has(root, "AiBrain.java", "AiRevive.RES_CARRY - s.bag().getOrDefault(AiRevive.BLESSED_RES_SCROLL, 0), part, why, true);");
		has(root, "AiBrain.java", "if ((s.level() >= AiGroup.MIN_LEVEL) && AiFirstSet.due(s).isEmpty())\n\t\t{\n\t\t\t// ADR-0117");

		System.out.println(_bad == 0 ? "FRAIL TEST ALL OK (" + _ok + ")" : "FRAIL TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
		System.exit(_bad == 0 ? 0 : 1);
	}
}
