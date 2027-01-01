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

	private static String src(Path root, String file) throws Exception
	{
		return Files.readString(root.resolve("src").resolve("aibots").resolve(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** The body of a method: from its signature to the closing brace of the same indent. */
	private static String body(String src, String signature)
	{
		final int at = src.indexOf("\t" + signature);
		final int end = at < 0 ? -1 : src.indexOf("\n\t}\n", at);
		return end < 0 ? "" : src.substring(at, end);
	}

	/** The pieces stand in the method in this order; a copy without any one of them is caught. */
	private static boolean ordered(String body, String... pieces)
	{
		int at = -1;
		for (String p : pieces)
		{
			at = body.indexOf(p, at + 1);
			if (at < 0)
			{
				return false;
			}
		}
		return true;
	}

	private static void wired(Path root, String file, String signature, String what, String... pieces) throws Exception
	{
		final String b = body(src(root, file), signature);
		check(!b.isEmpty(), file + ": no method " + signature);
		check(ordered(b, pieces), file + " " + signature + ": " + what);
		for (String p : pieces)
		{
			check(!ordered(b.replace(p, ""), pieces), file + " " + signature + " without «" + p.strip() + "» is caught");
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

	/** User 25.12: "root, step away, get out of combat (15 s, poison too), relog, come in and think again"; "the sleep is a bad idea". */
	private static void leaving()
	{
		check(AiFrail.STOPS.equals(List.of("root", "paralyze", "stun", "fear")), "root first, no sleep: " + AiFrail.STOPS);
		check(AiFrail.quick(2500) && AiFrail.quick(3000) && !AiFrail.quick(3001) && !AiFrail.quick(10_000), "Dryad Root (2.5 s) stops, a 10 s cast does not");
		check((AiFrail.STOP_LAND == 15) && (AiFrail.STOP_TRIES == 5) && (AiFrail.AWAY == 900) && (AiFrail.CALM_MS == 15_000) && (AiFrail.RELOG_AFTER_MS == 90_000), "the numbers of the task");

		// decide(casting, free, far, calm, ms)
		check(AiFrail.decide(true, 2, false, false, 0) == AiFrail.Move.ROOT, "a cast goes on");
		check(AiFrail.decide(false, 1, false, false, 0) == AiFrail.Move.RUN, "a free monster and nothing to stop it with - runs");
		check(AiFrail.decide(false, 1, true, true, 0) == AiFrail.Move.RUN, "a free monster comes before the relog");
		check(AiFrail.decide(false, 0, false, true, 0) == AiFrail.Move.AWAY, "all held - away first, even out of combat");
		check(AiFrail.decide(false, 0, true, false, 0) == AiFrail.Move.WAIT, "far, in the stance - stands off");
		check(AiFrail.decide(false, 0, true, true, 0) == AiFrail.Move.RELOG, "far and out of combat - relogs");
		check(AiFrail.decide(true, 1, false, false, AiFrail.RELOG_AFTER_MS * 2) == AiFrail.Move.ROOT, "a cast is not cut by the time limit");
		check(AiFrail.decide(false, 3, false, false, AiFrail.RELOG_AFTER_MS - 1) == AiFrail.Move.RUN, "before the limit");
		check(AiFrail.decide(false, 3, false, false, AiFrail.RELOG_AFTER_MS) == AiFrail.Move.RELOG, "at the limit - whatever is on it");
		check(AiFrail.decide(false, 0, true, false, AiFrail.RELOG_AFTER_MS) == AiFrail.Move.RELOG, "at the limit in the stance too");

		// The whole way on a clock of its own: rooted at 3 s, 900 away at 11 s, the last hit at 2 s, the core's stance ends at 18 s.
		final StringBuilder way = new StringBuilder();
		AiFrail.Move last = null;
		final AiFrail.Flight f = new AiFrail.Flight(-1, false);
		for (long t = 0; t <= 30_000; t += 600)
		{
			final long sinceHurt = f.hurt(t < 2000 ? 1000 - (t / 10.0) : 800, t);
			final AiFrail.Move m = AiFrail.decide((t >= 600) && (t < 3000), t < 3000 ? 1 : 0, t >= 11_000, AiFrail.calm(t < 18_000, sinceHurt), t);
			if (m != last)
			{
				way.append(m).append(' ');
				last = m;
			}
			if (m == AiFrail.Move.RELOG)
			{
				break;
			}
		}
		check(way.toString().equals("RUN ROOT AWAY WAIT RELOG "), "the order of the steps: " + way);

		check((AiFrail.awayFrom(0) == 900) && (AiFrail.awayFrom(500) == 900) && (AiFrail.awayFrom(1000) == (1000 + AiFrail.AGGRO_MARGIN)), "900 away, farther from a wide aggro");
		check(!AiFrail.calm(true, 60_000), "the core's stance holds");
		check(!AiFrail.calm(false, 14_999) && AiFrail.calm(false, 15_000), "15 s since the last damage");
		final AiFrail.Flight poison = new AiFrail.Flight(-1, false);
		check(poison.hurt(500, 1000) == 0, "the first tick counts as hurt");
		check(poison.hurt(500, 9000) == 8000, "no loss - the time goes");
		check(poison.hurt(480, 10_000) == 0, "poison took HP - from the beginning");
		check(poison.hurt(490, 12_000) == 2000, "a potion is no damage");

		// refusal(chance, mana, cooldown, on, near, sees)
		check(AiFrail.refusal(25, true, false, false, true, true) == null, "25 %, the server's cap - cast");
		check(AiFrail.refusal(15, true, false, false, true, true) == null, "15 % - cast");
		check("chance 14%".equals(AiFrail.refusal(14.9, true, false, false, true, true)), "14 % - the chance is told");
		final AiFrail.Flight casts = new AiFrail.Flight(-1, false);
		for (int i = 1; i <= AiFrail.STOP_TRIES; i++)
		{
			check(!casts.spent(7) && (casts.tried(7, 1) == i), "try " + i);
		}
		check(casts.spent(7) && !casts.spent(8), "five casts at one monster - only runs from it, the other one is still tried");
		check((casts.tried(7, -1) == 4) && !casts.spent(7), "a cast that never began is no try");
		check("mana".equals(AiFrail.refusal(80, false, false, false, true, true)), "no mana");
		check("cooldown".equals(AiFrail.refusal(80, true, true, false, true, true)), "on reuse");
		check("on it already".equals(AiFrail.refusal(80, true, false, true, true, true)), "its effect is on the monster");
		check("too far".equals(AiFrail.refusal(80, true, false, false, false, true)), "out of the cast range");
		check("does not see it".equals(AiFrail.refusal(80, true, false, false, true, false)), "a wall between");
		check("chance 10%".equals(AiFrail.refusal(10, false, true, true, false, false)), "the chance is told first - the skill is no good here at all");

		final AiFrail.Flight say = new AiFrail.Flight(-1, false);
		check(say.tells("no skill", 100_000) && !say.tells("no skill", 101_000) && say.tells("mana", 101_500) && !say.tells("mana", 111_000) && say.tells("mana", 111_500), "a reason is written once, then every 10 s");
		check(say.changed(AiFrail.Move.RUN) && !say.changed(AiFrail.Move.RUN) && say.changed(AiFrail.Move.ROOT), "a step is written when it changes");
	}

	/** User 25.12: "maybe it is enough to go on where it was going, maybe the scroll is right". */
	private static void comingBack()
	{
		// afterRelog(hp, aggressive, goal, again)
		check(AiFrail.afterRelog(0.5, 0, 20_000, false) == null, "half of the HP, quiet, the goal is far from there - goes on");
		check(AiFrail.afterRelog(1, 0, AiFrail.SAME_PLACE + 1, false) == null, "the goal is just outside the place");
		check(AiFrail.afterRelog(0.49, 0, 20_000, false) != null, "HP 49 % - reads");
		check(AiFrail.afterRelog(1, 1, 20_000, false) != null, "an aggressive monster near - reads");
		check(AiFrail.afterRelog(1, 0, AiFrail.SAME_PLACE, false) != null, "it was going right there - reads");
		check(AiFrail.afterRelog(1, 0, 0, false) != null, "it hunted right there - reads");
		check(AiFrail.afterRelog(1, 0, -1, false) != null, "nothing is known of its goal - reads");
		check(AiFrail.afterRelog(1, 0, 20_000, true) != null, "beaten there for the second time - reads");
		check("HP 30%".equals(AiFrail.afterRelog(0.3, 4, 0, true)), "the reason is told");

		final int[] far =
		{
			30_000,
			0
		};
		final int[] close =
		{
			1000,
			0
		};
		final int[][] spots =
		{
			{
				9000,
				0
			},
			{
				0,
				-4000
			}
		};
		check(AiFrail.goalDistance(0, 0, far, null) == 30_000, "a walk past the place");
		check(AiFrail.goalDistance(0, 0, far, spots) == 30_000, "the walk comes before the zone");
		check(AiFrail.goalDistance(0, 0, close, spots) == 4000, "a step within the place says nothing - the nearest spot of the zone");
		check(AiFrail.goalDistance(0, 0, null, spots) == 4000, "no walk - the zone");
		check(AiFrail.goalDistance(0, -4000, null, spots) == 0, "it hunts there");
		check(AiFrail.goalDistance(0, 0, close, null) == -1, "neither");

		final List<long[]> places = List.of(new long[]
		{
			0,
			0,
			1000
		});
		check(AiFrail.beatenHere(places, 1500, 0, 2000), "1500 away a second later");
		check(!AiFrail.beatenHere(places, 1501, 0, 2000), "another place");
		check(!AiFrail.beatenHere(places, 0, 0, 1000 + AiFrail.PLACE_MS), "forgotten");
		check(!AiFrail.beatenHere(List.of(), 0, 0, 0), "never beaten");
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
		// ADR-0133: its party has no fighter near - at once, whatever the HP.
		check(AiFrail.leavesAtOnce(true, 1, 0), "abandoned, one monster - at once");
		check(!AiFrail.leavesAtOnce(true, 0, 0), "abandoned, nobody on it - stays");
		check(!AiFrail.leavesAtOnce(false, 3, 0), "a fighter near or no party at all - by HP");
		check(!AiFrail.leavesAtOnce(true, 1, 100), "a red name - as before");
		check(!AiFrail.abandoned(null), "no player is not abandoned");
		check((AiFrail.PANIC_HP == 0.5) && (AiFrail.PANIC_HP_PACK == 0.7), "the numbers of the quiz");

		leaving();
		comingBack();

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
		// A clean leg: what runPoint asks of the best point before it takes the long one.
		final double[][] ahead =
		{
			{
				700,
				0,
				400
			}
		};
		check((AiFrail.crossed(0, 0, 1000, 0, ahead) == 1) && (AiFrail.crossed(0, 0, 250, 0, ahead) == 0) && (AiFrail.crossed(0, 0, -1000, 0, ahead) == 0), "the leg into the circle, short of it, away from it");
		check(AiFrail.score(0, 0, p(1000, 0), new double[][]
		{
			p(-3000, 0)
		}, new double[][]
		{
			p(-200, 0)
		}, none) == 1500, "1000 from the spawn and half of 1000 from the monster");
		check(AiFrail.score(0, 0, p(1000, 0), new double[][]
		{
			p(-3000, 0)
		}, new double[][]
		{
			p(-200, 0)
		}, ahead) == (1500 - AiFrail.AGGRO_COST), "one circle costs AGGRO_COST");
		check(AiFrail.AGGRO_COST > (1.5 * AiFrail.RUN_STEPS[0]), "no gain of a leg pays for a circle");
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
		// onRaised(onBody, busy, aggressive, aggroRange, distance) - user 25.12: not raised under the blows of monsters.
		check(AiRevive.onRaised(true, false, false, 0, 1400), "the monster is on the body - not raised");
		check(AiRevive.onRaised(false, false, true, 500, 500 + AiFrail.AGGRO_MARGIN), "a free aggressive monster, the body in its range - not raised");
		check(!AiRevive.onRaised(false, false, true, 500, 501 + AiFrail.AGGRO_MARGIN), "farther than its range - raised");
		check(!AiRevive.onRaised(false, true, true, 500, 50), "it fights somebody else - raised");
		check(!AiRevive.onRaised(false, false, false, 500, 50) && !AiRevive.onRaised(false, false, true, 0, 0), "a peaceful one - raised");
		check((AiRevive.HAND_OVER > 0) && (AiRevive.HAND_OVER <= AiRevive.RES_CARRY), "the hand-over is a part of the stock");

		final Path root = Path.of(args[0]);
		has(root, "AiHunt.java", "if (AiFrail.alone(player))\n\t\t{\n\t\t\treturn AiFrail.losing(attackers, hp) || AiFrail.leavesAtOnce(AiFrail.abandoned(player), attackers, player.getKarma());");
		wired(root, "AiFrail.java", "static boolean abandoned(Player p)", "who is not abandoned", "!p.isInParty()", "!fighters(p, false).isEmpty()", "p.isIn7sDungeon()", "AiHunt.withLivingPlayer(p)", "AiRaid.busy(bot)", "AiSiege.busy(bot)", "AiFestival.busy(bot)");
		has(root, "AiFrail.java", "return is(p) && (!p.isInParty() || abandoned(p));");
		has(root, "AiFrail.java", "((farDead && p.isDead()) || (me.calculateDistance2D(p) <= FIGHTER_NEAR)))\n\t\t\t{\n\t\t\t\tdead.add(p.isDead());");
		has(root, "AiBot.java", "AiFrail.onItsOwn(p) && _combat.isFightingMonster() && _hunt.panicDue(p)");
		has(root, "AiBot.java", "if (AiFrail.onItsOwn(player) && _hunt.panic(player))");
		has(root, "AiBot.java", "!p.isInsideZone(ZoneId.PEACE) && AiFrail.abandoned(p) && _hunt.panic(p)");
		wired(root, "AiBot.java", "void relog(String why, AiFrail.Flight flight)", "the party is noted before the bot leaves it", "flight.party = player.isInParty();", "despawn();");
		wired(root, "AiBot.java", "private void lookAround()", "no lost leader is followed", "if (f.party)", "_goals.setMode(AiGoals.Mode.HUNT, null);");
		wired(root, "AiBot.java", "private void clearTick(Player p)", "a fighter near again ends the leaving", "if (AiFrail.alone(p))", "if ((_flight != null) && p.isInParty())", "_clearing = false;", "beginReading(");
		wired(root, "AiHunt.java", "boolean panic(Player player)", "not beaten - not a failure of the place", "if (AiFrail.losing(attackers, hp))", "onDeath(", "dropPick(");
		has(root, "AiHunt.java", "if (AiFrail.alone(player) && (player.getKarma() <= 0))");
		wired(root, "AiHunt.java", "boolean panic(Player player)", "the leaving, not the scroll", "if (AiFrail.alone(player) && (player.getKarma() <= 0))", "if (!_bot.leaveFight(why))", "\"PANIC at \"", "_fleeUntil = System.currentTimeMillis() + FLEE_MS;");
		final String panic = body(src(root, "AiHunt.java"), "boolean panic(Player player)");
		check(!panic.contains("useEscapeScroll") && !panic.contains("teleportToTown"), "panic reads nothing itself");
		wired(root, "AiHunt.java", "int clearChasers(Player player, boolean runOut, long ranMs)", "a support alone leaves before anything fights", "if (AiFrail.alone(player))", "return leaveFight(player, ranMs);", "killFirst(");
		wired(root, "AiHunt.java", "private int leaveFight(Player player, long ranMs)", "the steps", "setHunting(false);", "switch (AiFrail.step(_bot, player, flight, on, ranMs))", "case RUN -> runFrom(", "case AWAY -> runFrom(", "_bot.halt();", "_bot.relog(", "return Math.max(1, on.size());");
		check(!body(src(root, "AiHunt.java"), "private int leaveFight(Player player, long ranMs)").contains("setHunting(true)"), "a support alone never turns to fight");
		wired(root, "AiHunt.java", "void setHunting(boolean hunting)", "no autoplay while it leaves", "if (hunting && _bot.inFlight())", "startHunting();");
		check(src(root, "AiHunt.java").split("_bot\\.relog\\(", -1).length == 2, "one place relogs");
		wired(root, "AiFrail.java", "static Move step(AiBot bot, Player me, Flight f, List<Monster> on, long ranMs)", "roots before it decides", "f.hurt(me.getCurrentHp(), now)", "AiTactics.held(m)", "stopOne(bot, me, f, free, on.size(), now)", "free.size() + foes(me).size()", "me.isInCombat()");
		wired(root, "AiFrail.java", "private static List<Player> foes(Player me)", "the players who hit it", "p.getPvpFlag() > 0", "p.getKarma() > 0", "AiClanCore.warFoes(me, p)", "AiBot.onMe(p, me)", "!AiCombat.own(me, p)");
		wired(root, "AiFrail.java", "private static boolean stopOne(AiBot bot, Player me, Flight f, List<Free> free, int on, long now)", "casts and says so", "if (!me.useMagic(s, false, false))", "\"FRAIL root \"", "\"FRAIL no stop: \"");
		wired(root, "AiFrail.java", "private static Stop stop(AiBot bot, Player me, Monster target, double distance)", "what it asks of a skill", "!quick(s.getHitTime())", "AiTacticsOdds.sleepKind(s)", "AiTacticsOdds.landChance(me, target, s)", "AiTacticsOdds.allowed(bot, me, target, s, false)");
		check(!body(src(root, "AiFrail.java"), "private static Stop stop(AiBot bot, Player me, Monster target, double distance)").contains("AiTacticsPlan.pick"), "not the pick that counts the tries of a fight");
		wired(root, "AiTacticsOdds.java", "static boolean allowed(AiBot bot, Player me, Creature target, Skill s, boolean counted)", "the tries only when counted", "return !counted || (tries(bot, target, s) < limit);");
		has(root, "AiTacticsOdds.java", "return allowed(bot, me, target, s, true);");
		wired(root, "AiBot.java", "boolean escapeFirm()", "a hit does not break the leaving", "inFlight()");
		wired(root, "AiBot.java", "private void clearTick(Player p)", "the leaving reads nothing", "if (AiFrail.alone(p))", "synchronized (_flightLock)", "_hunt.clearChasers(p, runOut, now - _clearSince);", "return;", "beginReading(");
		wired(root, "AiBot.java", "private void clearFirst(Player p, boolean scroll, String why, int on)", "the goal is noted before the run", "flight(p);", "_clearing = true;", "_hunt.setHunting(false);");
		wired(root, "AiBot.java", "void relog(String why, AiFrail.Flight flight)", "out and back", "\"RELOG at \"", "_comeBack = flight;", "_clearing = false;", "despawn();", "spawn();", "RELOG_MS);");
		wired(root, "AiBot.java", "private void lookAround()", "thinks before it reads", "_comeBack = null;", "AiFrail.afterRelog(hp, AiFrail.aggressiveNear(p), f.goal, f.again)", "\"FRAIL after relog: \"", "if (why == null)", "_escapeBroken = true;", "_goals.setMode(_goals.getMode(), _goals.getModePlayer());", "return;", "useEscapeScroll(say)", "AiAct.canUseItems(p) && hasEscapeScroll() && beginReading(true, say)", "teleportToTown(");
		has(root, "AiBot.java", "if (_comeBack == null)\n\t\t{\n\t\t\t_goals.setMode(AiGoals.Mode.HUNT, null);\n\t\t}");
		has(root, "AiBot.java", "ThreadPool.schedule(this::lookAround, 1500);");
		has(root, "AiBot.java", "|| _rising || (_comeBack != null);");
		has(root, "AiHunt.java", "_fleeTo = AiFrail.alone(player) ? frailPoint(player) : fleePoint(player);");
		has(root, "AiBot.java", "AiRevive.handOver(this, player);");
		has(root, "AiBot.java", "|| AiFrail.alone(p);");
		has(root, "AiFrail.java", "AiMove.edgeSafe(x0, y0, x, y)");
		has(root, "AiFrail.java", "AiWalls.crosses(x0, y0, z0, x, y, zs[i])");
		has(root, "AiTacticsKite.java", "final boolean frail = AiFrail.is(me) && me.isInParty();");
		has(root, "AiTacticsKite.java", "if (!frail && !AiTactics.hasRanged(me))");
		has(root, "AiTacticsFight.java", "|| (role == Role.ARCHER) || AiFrail.is(me)))");
		has(root, "AiRevive.java", "final boolean desperate = (AiFrail.is(me) && AiFrail.fightersDown(me)) || AiDungeonLab.raidReviver(me);");
		has(root, "AiRevive.java", "if (fighting && !desperate && (role(me) != AiTactics.Role.HEALER))");
		has(root, "AiRevive.java", "(desperate || !underMonsters(bot, dead, now))");
		has(root, "AiRevive.java", "!AiBotManager.getInstance().isBot(dead) || AiRaid.busy(bot) || AiSiege.busy(bot) || AiFestival.busy(bot)");
		has(root, "AiRevive.java", "AiSocial.giveFromDead(dead, p, scroll.getId(),");
		has(root, "AiSocial.java", "(donor.isDead() != deadDonor) || receiver.isDead()");
		has(root, "AiSocial.java", "if (AiCompanion.keeps(donor, itemId))");
		has(root, "AiBrain.java", "(AiThrift.on(s) ? AiThrift.RES_CARRY : AiRevive.RES_CARRY) - s.bag().getOrDefault(AiRevive.BLESSED_RES_SCROLL, 0), part, why, true);"); // ADR-1011: fewer scrolls while not dressed.
		has(root, "AiBrain.java", "if ((s.level() >= AiGroup.MIN_LEVEL) && AiFirstSet.due(s).isEmpty())\n\t\t{\n\t\t\t// ADR-0117");

		System.out.println(_bad == 0 ? "FRAIL TEST ALL OK (" + _ok + ")" : "FRAIL TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
		System.exit(_bad == 0 ? 0 : 1);
	}
}
