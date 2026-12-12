package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Owner 10.12 (quiz: the companions ran after the owner "like a train" on one line, the textures inside each other): the fan behind the
 * owner - every place 60-100 behind him, 50+ apart, behind his way when he moves and his back when he stands; a new point only when needed
 * (no new move order every tick); the pace of the owner; the jump spots of several companions apart. Pure rules of {@link AiCompanionCall}
 * and the order of the facade's follow by text. Called by {@link CompanionTest#main} (its counters).
 */
public class CompanionFollowTest
{
	static final int[] HEADINGS = { 0, 16384, 32768, 40000, 65000 };

	static void check(boolean c, String what)
	{
		CompanionTest.check(c, what);
	}

	/** The places of {@code total} companions around an owner at 0, 0 facing {@code heading}. */
	static List<int[]> fan(int total, int heading)
	{
		final List<int[]> out = new ArrayList<>();
		for (int i = 0; i < total; i++)
		{
			out.add(AiCompanionCall.slotOffset(i, total, heading));
		}
		return out;
	}

	/** The smallest distance between two of the points ({@code Double.MAX_VALUE} for one point). */
	static double minApart(List<int[]> points)
	{
		double min = Double.MAX_VALUE;
		for (int i = 0; i < points.size(); i++)
		{
			for (int j = i + 1; j < points.size(); j++)
			{
				min = Math.min(min, Math.hypot(points.get(i)[0] - points.get(j)[0], points.get(i)[1] - points.get(j)[1]));
			}
		}
		return min;
	}

	/** Every point behind an owner at 0, 0 facing {@code heading}: against his facing, within 90 degrees of straight behind. */
	static boolean behind(List<int[]> points, int heading)
	{
		final double a = (heading & 0xFFFF) * ((2 * Math.PI) / 65536.0);
		for (int[] p : points)
		{
			if (((p[0] * Math.cos(a)) + (p[1] * Math.sin(a))) >= 0)
			{
				return false;
			}
		}
		return true;
	}

	static boolean distances(List<int[]> points, int min, int max)
	{
		for (int[] p : points)
		{
			final double d = Math.hypot(p[0], p[1]);
			if ((d < (min - 1)) || (d > (max + 1)))
			{
				return false;
			}
		}
		return true;
	}

	static void run(Path src) throws Exception
	{
		slots();
		heading();
		repoint();
		pace();
		jumps();
		sources(src);
	}

	// ---------------------------------------------------------------- 1. the places of the fan

	static void slots()
	{
		for (int total = 1; total <= 5; total++)
		{
			for (int h : HEADINGS)
			{
				final List<int[]> f = fan(total, h);
				final double apart = minApart(f);
				check(distances(f, 60, 100), "fan " + total + " at heading " + h + ": every place 60-100 from the owner");
				check(behind(f, h), "fan " + total + " at heading " + h + ": every place behind his back");
				check((total == 1) || (apart >= 50), "fan " + total + " at heading " + h + ": the places at least 50 apart (" + (total == 1 ? "one" : (int) apart) + ")");
			}
		}
		check(Arrays.equals(AiCompanionCall.slotOffset(0, 1, 0), new int[] { -70, 0 }), "fan 1: heading 0 faces +x - straight behind at -x, 70 (" + Arrays.toString(AiCompanionCall.slotOffset(0, 1, 0)) + ")");
		check(Arrays.equals(AiCompanionCall.slotOffset(0, 1, 16384), new int[] { 0, -70 }), "fan 1: heading 16384 faces +y - behind at -y");
		final List<int[]> four = fan(4, 0);
		check((four.get(0)[1] != four.get(1)[1]) && (four.get(0)[0] == four.get(1)[0]), "fan 4: the two middle places one on each side of his line, mirrored (" + Arrays.toString(four.get(0)) + " " + Arrays.toString(four.get(1)) + ")");
		final List<int[]> five = fan(5, 0);
		check((Math.hypot(five.get(0)[0], five.get(0)[1]) < Math.hypot(five.get(1)[0], five.get(1)[1])) && (Math.hypot(five.get(1)[0], five.get(1)[1]) < Math.hypot(five.get(3)[0], five.get(3)[1])), "fan 5: the middle closer, the edges farther (60 < 85 < 100)");
		check(Arrays.equals(AiCompanionCall.slotOffset(1, 3, 12345), AiCompanionCall.slotOffset(1, 3, 12345)), "fan: the same number, total and heading - the same place (stable between ticks)");
		// More than the fan has (never on service: 1 + 3 at most) - the next row further behind, not on top of the first.
		final int[] extra = AiCompanionCall.slotOffset(5, 5, 0);
		check((Math.hypot(extra[0], extra[1]) > 100) && (minApart(List.of(extra, five.get(0))) >= 50), "fan: a 6th of 5 places - the next row 60 further (" + Arrays.toString(extra) + ")");
		// Corruption: everybody at the owner's own spot (the old way) - caught by the same checks.
		final List<int[]> train = List.of(new int[] { 0, 0 }, new int[] { 0, 0 }, new int[] { 0, 0 });
		check((minApart(train) < 50) && !distances(train, 60, 100), "corruption: three on one spot (the train) is caught");
		check(!behind(List.of(new int[] { 70, 0 }), 0), "corruption: a place in front of him is caught");

		check(AiCompanionCall.slotIndex(List.of("Claude", "Orard", "Bunny"), "orard") == 1, "slotIndex: the number in the list, any case");
		check(AiCompanionCall.slotIndex(List.of("Claude", "Orard"), "Nobody") == 0, "slotIndex: not in the list - 0");
		check(AiCompanionCall.slotIndex(null, "Claude") == 0, "slotIndex: no list - 0");
	}

	// ---------------------------------------------------------------- 2. behind his way when he moves, his back when he stands

	static void heading()
	{
		check(AiCompanionCall.followHeading(12000, false, 300, 0) == 12000, "followHeading: he stands - his heading");
		check(AiCompanionCall.followHeading(12000, true, 300, 0) == 0, "followHeading: moving to +x - 0");
		check(AiCompanionCall.followHeading(0, true, 0, 300) == 16384, "followHeading: moving to +y - 16384");
		check(AiCompanionCall.followHeading(0, true, -300, 0) == 32768, "followHeading: moving to -x - 32768");
		check(AiCompanionCall.followHeading(0, true, 0, -300) == 49152, "followHeading: moving to -y - 49152");
		check(AiCompanionCall.followHeading(7000, true, 20, 20) == 7000, "followHeading: moving, but less than " + AiCompanionCall.OFF_POINT + " since the anchor - his heading");
		// He faces +x (turned to look at something) and runs to +y: the fan stays behind his way (-y), not behind his face.
		final int way = AiCompanionCall.followHeading(0, true, 0, 450);
		boolean behindWay = true;
		for (int total = 1; total <= 5; total++)
		{
			for (int[] p : fan(total, way))
			{
				behindWay &= p[1] < 0;
			}
		}
		check(behindWay, "moving to +y, facing +x - every place of every fan behind his way (dy < 0)");
		check(!behind(fan(3, 0), way), "corruption: the fan of his face is not behind his way");
		check(AiCompanionCall.slotHeading(0, 1, 40000) == 40000, "slotHeading: one companion - his own heading (the jump as before)");
		check(AiCompanionCall.slotHeading(4, 5, 65000) == ((65000 + 13653) & 0xFFFF), "slotHeading: the turn wraps round 65536 (" + AiCompanionCall.slotHeading(4, 5, 65000) + ")");
	}

	// ---------------------------------------------------------------- 3. a new point only when needed

	static void repoint()
	{
		final int off = AiCompanionCall.OFF_POINT;
		check(AiCompanionCall.repoint(false, 0, off, 0, false), "repoint: no point yet - a new one");
		check(!AiCompanionCall.repoint(true, 30, off, 0, false), "repoint: at her point (30), he stands - none (she does not shuffle)");
		check(!AiCompanionCall.repoint(true, 50, off, 100, false), "repoint: 50 from her point, he went 100 - none (the edges)");
		check(AiCompanionCall.repoint(true, 51, off, 0, false), "repoint: stands 51 from her point - a new one");
		check(AiCompanionCall.repoint(true, 0, off, 101, false), "repoint: he went 101 from the anchor - a new one");
		check(!AiCompanionCall.repoint(true, 400, off, 60, true), "repoint: on the way to her point (400 left), he went 60 - none (no new order every tick)");
		check(AiCompanionCall.repoint(true, 400, off, 450, true), "repoint: on the way, he ran on 450 - a new one");
		check(!AiCompanionCall.repoint(true, 80, 85, 0, false), "repoint: his own spot (not straight to the place), 80 from it within 85 - none");

		// Ticks of 3 s, the bot reaches each point before the next tick. He stands and turns every tick: no orders after the first.
		int orders = 0;
		boolean has = false;
		for (int tick = 0; tick < 10; tick++)
		{
			if (AiCompanionCall.repoint(has, has ? 5 : 1000, off, 0, false))
			{
				orders++;
				has = true;
			}
		}
		check(orders == 1, "ticks: he stands 10 ticks turning round - one order only (" + orders + ")");
		// He runs 450 a tick: one new point per tick, not more (the order goes when the tick finds him 450 from the anchor).
		orders = 0;
		for (int tick = 0; tick < 10; tick++)
		{
			orders += AiCompanionCall.repoint(true, 20, off, 450, true) ? 1 : 0;
		}
		check(orders == 10, "ticks: he runs 10 ticks - 10 orders, one per tick (" + orders + ")");
		// He walks 90 a tick (slower than the threshold): points every second tick, as the anchor falls 100 behind.
		orders = 0;
		int anchor = 0;
		for (int tick = 1; tick <= 10; tick++)
		{
			final int x = 90 * tick;
			if (AiCompanionCall.repoint(true, 10, off, x - anchor, false))
			{
				orders++;
				anchor = x;
			}
		}
		check(orders == 5, "ticks: he walks 90 a tick for 10 ticks - 5 orders (" + orders + ")");
		check(AiCompanionCall.repoint(true, 20, off, 450, true) != AiCompanionCall.repoint(true, 20, off, 60, true), "corruption: his move decides a new point");
	}

	// ---------------------------------------------------------------- 4. the pace of the owner

	static void pace()
	{
		check(AiCompanionCall.runs(true, false, 10), "runs: he runs - she runs");
		check(!AiCompanionCall.runs(false, false, 10), "runs: he walks, she is near her point - she walks");
		check(!AiCompanionCall.runs(false, false, AiCompanionCall.CATCH_UP), "runs: he walks, she is 600 from her point - she walks");
		check(AiCompanionCall.runs(false, false, AiCompanionCall.CATCH_UP + 1), "runs: he walks, she is 601 from her point - she runs to catch up");
		check(AiCompanionCall.runs(false, true, 10), "runs: a fight - she runs");
		check(!AiCompanionCall.runsAgain(3_000, false), "runsAgain: the follow looked at a tick ago - the pace stays");
		check(!AiCompanionCall.runsAgain(AiCompanionCall.FOLLOW_GAP_MS, false), "runsAgain: 4.5 s ago - the pace stays");
		check(AiCompanionCall.runsAgain(AiCompanionCall.FOLLOW_GAP_MS + 1, false), "runsAgain: 4.5 s + 1 ms (a call, a wait, an order) - runs again");
		check(AiCompanionCall.runsAgain(System.currentTimeMillis(), false), "runsAgain: never looked at - runs");
		check(AiCompanionCall.runsAgain(10, true), "runsAgain: a fight - runs at once");
	}

	// ---------------------------------------------------------------- 5. jumping together: not onto one spot

	static void jumps()
	{
		final AiCompanionCall.Ground flat = (x, y, z) -> z;
		final AiCompanionCall.Straight open = (x, y, z, tx, ty, tz) -> true;
		for (int total = 1; total <= 5; total++)
		{
			for (int h : HEADINGS)
			{
				final List<int[]> spots = new ArrayList<>();
				boolean near = true;
				for (int i = 0; i < total; i++)
				{
					final int[] s = AiCompanionCall.nearSpot(5000, 7000, -100, AiCompanionCall.slotHeading(i, total, h), flat, open);
					spots.add(new int[] { s[0] - 5000, s[1] - 7000 });
					final double d = Math.hypot(s[0] - 5000, s[1] - 7000);
					near &= (d >= 99) && (d <= 201);
				}
				check(near, "jump: " + total + " together at heading " + h + " - every spot 100-200 from him");
				check((total == 1) || (minApart(spots) >= 50), "jump: " + total + " together at heading " + h + " - the spots at least 50 apart (" + (total == 1 ? "one" : (int) minApart(spots)) + ")");
				check(behind(spots, h), "jump: " + total + " together at heading " + h + " - every spot behind his back");
			}
		}
		check(Arrays.equals(AiCompanionCall.nearSpot(1000, 2000, -100, AiCompanionCall.slotHeading(0, 1, 0), flat, open), AiCompanionCall.nearSpot(1000, 2000, -100, 0, flat, open)), "jump: one companion - the same spot as before (behind him on 150)");
		final List<int[]> same = new ArrayList<>();
		for (int i = 0; i < 3; i++)
		{
			final int[] s = AiCompanionCall.nearSpot(5000, 7000, -100, 0, flat, open);
			same.add(new int[] { s[0], s[1] });
		}
		check(minApart(same) == 0, "corruption: three with his heading alone land on one spot - caught");
	}

	// ---------------------------------------------------------------- 6. the order of the follow by text

	static void sources(Path src) throws Exception
	{
		final String facade = Files.readString(src.resolve("AiCompanion.java"), StandardCharsets.UTF_8);
		final String call = Files.readString(src.resolve("AiCompanionCall.java"), StandardCharsets.UTF_8);
		final String service = Files.readString(src.resolve("AiCompanionService.java"), StandardCharsets.UTF_8);
		final String bot = Files.readString(src.resolve("AiBot.java"), StandardCharsets.UTF_8);
		final String lead = CompanionTest.body(facade, "static boolean leaderTick(");
		check(lead.indexOf("AiCompanionService.leaderTick(bot, me, leader) || ") > 0 && lead.indexOf("follow(bot, me, leader)") > lead.indexOf("AiCompanionService.leaderTick("), "sources: leaderTick - the service first (home, a call), then the fan");
		check(lead.contains("leader.getName().equalsIgnoreCase(owner(bot))"), "sources: the fan only behind her owner (another leader - the usual way)");
		final String follow = CompanionTest.body(facade, "private static boolean follow(");
		check(gate(follow), "sources: follow - the fight / threat first, the only move order after \"if (!fresh)\" (one order per new point)");
		check(!gate(follow.replace("if (!fresh)", "if (fresh && false)")), "corruption: a move order without the new-point gate is caught");
		check(!gate(follow.replace("if (!fresh)", "bot.go(0, 0, 0, 0, \"x\");\n\t\tif (!fresh)")), "corruption: a move order before the gate (every tick) is caught");
		check(follow.contains("AiCompanionCall.repoint(") && follow.contains("AiCompanionCall.slotOffset(") && follow.contains("AiCompanionCall.followHeading(boss.getHeading(), boss.isMoving(),"), "sources: follow - the point by repoint, the place by slotOffset, the way by followHeading");
		check(follow.contains("bot.pace(AiCompanionCall.runs(boss.isRunning(), "), "sources: follow - the pace of the owner");
		check(follow.contains("\"идёт за игроком \" + boss.getName()"), "sources: follow - the words of AiGoals (one owner of the walk for AiIntent)");
		check(CompanionTest.body(facade, "static boolean tick(").contains("AiCompanionCall.runsAgain("), "sources: the service tick runs again when the follow is not looked at");
		check(CompanionTest.body(service, "static void free(").contains("bot.pace(true);"), "sources: released - runs again");
		final int walkCase = call.indexOf("case WALK:");
		check((walkCase > 0) && (call.indexOf("bot.pace(true);", walkCase) > 0) && (call.indexOf("bot.pace(true);", walkCase) < call.indexOf("bot.go(tx, ty, tz, ARRIVE, ", walkCase)), "sources: a call walks at the run");
		final String pace = CompanionTest.body(bot, "void pace(boolean run)");
		check(pace.contains("player.isRunning() == run") && (pace.indexOf("return;") < pace.indexOf("player.setRunning()")), "sources: AiBot.pace changes the pace only when it differs");
		check(CompanionTest.jumpOrder(call), "sources: jump() - the spot from her own \"behind\" (slotHeading)");
		check(!CompanionTest.jumpOrder(call.replace("final int heading = slotHeading(slotIndex(fan, bot.getName()), fan.size(), target.getHeading());", "final int heading = target.getHeading();")), "corruption: the jump spot from his heading alone is caught");
	}

	/** The follow: the fight / threat guard first, then the gate "if (!fresh)", then the one move order. */
	static boolean gate(String follow)
	{
		final int guard = follow.indexOf("bot.findThreat(boss) != null");
		final int fresh = follow.indexOf("if (!fresh)");
		final int go = follow.indexOf("bot.go(");
		return (guard > 0) && (fresh > guard) && (go > fresh) && (follow.indexOf("bot.go(", go + 1) < 0);
	}
}
