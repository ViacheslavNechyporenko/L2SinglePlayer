package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * ADR-0123 harness: the floor of a lot bargain grows with the greed; the first line is said from afar, the answer after coming up (300, a threat 600) - the wiring by the
 * text of the sources, each check with a spoiled copy that must fail. Argument: the project root.
 */
public class BotTalkTest
{
	private static int ok;
	private static int bad;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
		}
		else
		{
			bad++;
		}
		System.out.println((c ? "ok   " : "FAIL ") + what);
	}

	static boolean near(double a, double b)
	{
		return Math.abs(a - b) < 1e-9;
	}

	/** The line is in the source, and a copy without it is told apart. */
	static void wired(String source, String line, String what)
	{
		check(source.contains(line), what);
		check(!source.replace(line, "").contains(line), what + " - the spoiled copy is caught");
	}

	/** In a deal the buyer's first line comes first, then the walk up to the seller, then the rest of the talk. */
	static boolean firstLineThenWalk(String buffs)
	{
		final int talk = buffs.indexOf("case TALK:");
		final int gate = buffs.indexOf("if ((d.line == 1) && !d.near)", talk);
		final int line = buffs.indexOf("d.lines.get(d.line++)", talk);
		return buffs.contains("State state = State.TALK;") && (talk > 0) && (gate > talk) && (line > gate) && buffs.substring(gate, line).contains("d.state = State.APPROACH;") && buffs.contains("walkToSeller(d, b, s, now, AiBotManager.TALK_RANGE - 30)");
	}

	public static void main(String[] args) throws Exception
	{
		check(near(AiBazaarBot.floorPart(0, 0), 0.80), "a generous bot gives in to 80 %");
		check(near(AiBazaarBot.floorPart(0, 0.5), 0.85), "a middle one - to 85 %");
		check(near(AiBazaarBot.floorPart(0, 1), 0.90), "a greedy one - to 90 %");
		check(near(AiBazaarBot.floorPart(29, 1), 0.90) && near(AiBazaarBot.floorPart(30, 1), 0.75) && near(AiBazaarBot.floorPart(100, 0), 0.75), "a friend (30+) - 75 % at any greed");
		boolean grows = true;
		for (int g = 1; g <= 10; g++)
		{
			grows &= AiBazaarBot.floorPart(0, g / 10.0) > AiBazaarBot.floorPart(0, (g - 1) / 10.0);
		}
		check(grows, "the greedier, the higher the floor");
		check(AiBotManager.TALK_RANGE == 300, "a bot answers another one within 300");
		check(AiRival.ANSWER_RANGE == 600, "the one threatened answers within 600");
		check(AiPvp.TALK_RANGE == 600, "a duel is offered within 600, as before");
		check(AiApproach.step(300, 300, false, false) == AiApproach.Step.THERE, "near enough - speaks at once");
		check(AiApproach.step(301, 300, false, true) == AiApproach.Step.WALK, "farther - walks up");
		check(AiApproach.step(301, 300, false, false) == AiApproach.Step.PAUSE, "busy (monsters, a duty) - the walk waits");
		check(AiApproach.step(301, 300, true, true) == AiApproach.Step.GIVE_UP, "too long - gives up");
		check(AiApproach.step(100, 300, true, false) == AiApproach.Step.THERE, "the other one came near by itself - speaks");
		check(AiApproach.GRANT_MS > 3000, "the walk is not broken off between two ticks of 3 s");

		final Path src = Path.of(args[0], "src", "aibots");
		final String buffs = Files.readString(src.resolve("AiBuffs.java")).replace("\r\n", "\n");
		check(firstLineThenWalk(buffs), "a buff deal: the first line, the walk, the haggle");
		check(!firstLineThenWalk(buffs.replace("if ((d.line == 1) && !d.near)", "")), "a haggle without the walk is caught");
		final String manager = Files.readString(src.resolve("AiBotManager.java"));
		wired(manager, "answerNear(partner, bp, channel,", "the partner of a talk comes up to answer");
		wired(manager, "answerNear(other, bp, channel,", "a bot named by a bot comes up to answer");
		wired(manager, "answerNear(b, ap, ChatType.GENERAL,", "the first answer of a talk - after the walk");
		wired(manager, "calculateDistance3D(b.getPlayer()) > AMBIENT_RANGE)", "the first line of a talk - from the old distance");
		final String bot = Files.readString(src.resolve("AiBot.java"));
		wired(bot, "AiApproach.tick(this, p)", "the walk in the tick");
		wired(bot, "AiApproach.pump(this, p)", "the walk in the pump");
		check(bot.indexOf("_combat.isFighting() || _combat.isFleeing()") < bot.indexOf("AiApproach.pump(this, p)"), "a fight goes before the walk");
		wired(Files.readString(src.resolve("AiGroup.java")), "AiApproach.start(_bot, payer, AiBotManager.TALK_RANGE, true,", "the haggle of a party: comes up after the first line");
		final String rival = Files.readString(src.resolve("AiRival.java"));
		wired(rival, "ab.getRival().answerWarning(warner, killer)", "a threat is answered after the walk");
		wired(rival, "AiApproach.start(_bot, warner, ANSWER_RANGE, false,", "the walk up to the one who threatened");

		System.out.println(bad == 0 ? "BOT TALK TEST ALL OK (" + ok + ")" : "BOT TALK TEST FAILED (" + bad + " of " + (ok + bad) + ")");
		System.exit(bad == 0 ? 0 : 1);
	}
}
