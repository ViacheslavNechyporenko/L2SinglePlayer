package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.l2jmobius.gameserver.aibots.AiClanWar.Choice;
import org.l2jmobius.gameserver.aibots.AiClanWar.Foe;

/**
 * ADR-0108 harness (owner quiz 24.12, round 3, item 4: "a living player as an enemy - like any bot enemy"). Which war enemy a bot goes for
 * (AiClanWar.choose): a fight already on - without the limits and over the truce; no fight - the limits of Core 30.11, the next one by
 * distance when the nearest does not pass; too many / too strong - the clan is called. The pause of the clan's answer to a war death
 * (AiClanRecruit.takeWarCall) on its own clock. The place that can be left (AiConflict.leavable). The wiring by the text of the sources and
 * spoiled copies the checks must catch. No game, no database, no KB. Argument: the folder of the module's sources.
 */
public class WarTest
{
	private static final long MIN = 60_000L;
	private static final long T0 = 1_000_000_000L;

	static int ok;
	static int bad;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("  FAIL " + what);
		}
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			fightOn();
			noFight();
			refusals();
			invariants();
			clanCall();
			place();
			wiring(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			check(false, "an exception: " + t);
		}
		System.out.println(bad == 0 ? "WAR TEST ALL OK (" + ok + ")" : "WAR TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	/** An enemy in a fight with our people; the worst case for the limits: attacked lately, the bot gave way to his side. */
	private static Foe fights(double distance, int gap)
	{
		return new Foe(distance, gap, true, true, false);
	}

	private static Foe idle(double distance, int gap, boolean ready)
	{
		return new Foe(distance, gap, false, false, ready);
	}

	private static Foe yielded(double distance)
	{
		return new Foe(distance, 0, false, true, true);
	}

	/** A bot without courage (the level limit is 6 + 2 per friend), limited by Core 30.11. */
	private static Choice choose(int friends, Foe... foes)
	{
		return AiClanWar.choose(List.of(foes), friends, false, 0);
	}

	private static boolean attacks(Choice c, int index)
	{
		return (c.index() == index) && !c.call();
	}

	private static boolean calls(Choice c, int index)
	{
		return (c.index() == index) && c.call();
	}

	private static boolean nobody(Choice c)
	{
		return (c.index() < 0) && !c.call();
	}

	// ---------------------------------------------------------------- a fight is on

	private static void fightOn()
	{
		System.out.println("--- a fight is on");
		check(attacks(choose(0, fights(900, 0)), 0), "an equal enemy fighting our people, no upper hand, attacked lately, in truce - attacked");
		check(attacks(choose(1, fights(900, 0), fights(500, 0)), 1), "two in the fight - the nearer one");
		check(attacks(choose(2, idle(100, 0, true), fights(2000, 0)), 1), "the one in the fight goes before a nearer idle one");
		check(attacks(choose(1, fights(300, 9), fights(800, 8)), 1), "the nearest in the fight is too strong - the next one in the fight");
		check(attacks(choose(2, fights(300, 20), idle(900, 0, true)), 1), "the only one in the fight is too strong - an idle one that passes the limits");
		check(attacks(choose(1, fights(300, 0), fights(400, 0), fights(500, 0)), 0), "3 enemies against 1 friend and the bot - still fought");
	}

	// ---------------------------------------------------------------- no fight: the limits of Core 30.11

	private static void noFight()
	{
		System.out.println("--- no fight: the limits of Core 30.11");
		check(nobody(choose(0)), "nobody around - nobody");
		check(nobody(choose(0, idle(500, 0, true))), "1 on 1, the same level - no upper hand, not attacked");
		check(attacks(choose(1, idle(500, 0, true)), 0), "2 on 1, ready - attacked");
		check(nobody(choose(1, idle(500, 0, false))), "2 on 1, attacked within 15 minutes - not again");
		check(attacks(choose(0, idle(500, -5, true)), 0), "1 on 1, 5 levels below - attacked");
		check(nobody(choose(0, idle(500, -4, true))), "1 on 1, 4 levels below - not yet");
		check(nobody(choose(1, yielded(500))), "2 on 1, the bot gave way to his side - not touched first");
		check(attacks(choose(2, idle(300, 0, false), idle(900, 0, true)), 1), "the nearest is not ready - the second by distance is attacked (was: nobody)");
		check(attacks(choose(2, idle(900, 0, true), idle(300, 0, true)), 1), "both pass - the nearer one, whatever the order of the list");
		check(nobody(choose(1, idle(300, 0, true), idle(900, 0, true))), "2 on 2 - no upper hand over anybody");
		check(calls(choose(1, idle(300, 9, true), idle(900, 0, true)), 0), "2 on 2, the nearest too strong - the clan is called against him (as before)");
		check(attacks(choose(1, yielded(200), yielded(300), yielded(400), idle(900, 0, true)), 3), "those the bot gave way to are not counted while no fight is on (as before)");
		check(attacks(AiClanWar.choose(List.of(idle(500, 0, false)), 0, true, 0), 0), "a free bot (Lv 70+, A / S weapon) - without the upper hand and the pause");
		check(nobody(AiClanWar.choose(List.of(yielded(500)), 3, true, 1)), "a free bot keeps its truce too");
	}

	// ---------------------------------------------------------------- too many, too strong

	private static void refusals()
	{
		System.out.println("--- too many, too strong");
		check(calls(choose(1, fights(900, 0), fights(400, 0), fights(500, 0), fights(600, 0)), 1), "4 fighting against 1 friend - not attacked, the clan is called against the nearest");
		check(calls(choose(1, idle(100, 0, true), idle(400, 0, true), idle(500, 0, true), fights(600, 0)), 3), "4 around, one of them in the fight - the clan is called against him");
		check(calls(choose(1, yielded(100), yielded(200), yielded(300), fights(600, 0)), 3), "a fight is on - every enemy around counts, those of a side in truce too");
		check(calls(choose(0, idle(400, 0, true), idle(500, 0, true), idle(600, 0, true)), 0), "3 idle against the bot alone - the clan is called (as before)");
		check(calls(choose(0, fights(400, 7)), 0), "7 levels above a bot without courage and friends - not attacked, the clan is called");
		check(attacks(choose(0, fights(400, 6)), 0), "6 levels above - attacked");
		check(nobody(choose(1, fights(400, 9))), "too strong, but he does not outnumber us - no call (as before)");
		check(attacks(AiClanWar.choose(List.of(fights(400, 12)), 0, false, 1), 0) && calls(AiClanWar.choose(List.of(fights(400, 13)), 0, false, 1), 0), "a brave bot: up to 12 levels above");
		check(calls(AiClanWar.choose(List.of(fights(1, 0), fights(2, 0), fights(3, 0)), 0, true, 1), 0), "a free and brave bot does not go alone against 3 either");
		check(nobody(choose(2, idle(300, 0, false), idle(400, 0, false))), "nobody ready, but safe - no call");
	}

	/** Random crowds: whatever is attacked is safe, a fight on is never left for an idle enemy, a truce and the pause hold without a fight. */
	private static void invariants()
	{
		System.out.println("--- random crowds");
		final Random rnd = new Random(24_12);
		int attacked = 0;
		int called = 0;
		String broken = null;
		for (int n = 0; (n < 20_000) && (broken == null); n++)
		{
			final List<Foe> foes = new ArrayList<>();
			final int size = rnd.nextInt(7);
			for (int i = 0; i < size; i++)
			{
				foes.add(new Foe(rnd.nextInt(2500), rnd.nextInt(30) - 12, rnd.nextInt(3) == 0, rnd.nextInt(3) == 0, rnd.nextBoolean()));
			}
			final int friends = rnd.nextInt(5);
			final boolean free = rnd.nextInt(4) == 0;
			final double bravery = rnd.nextDouble();
			final Choice c = AiClanWar.choose(foes, friends, free, bravery);
			if (c.index() < 0)
			{
				continue;
			}
			final Foe f = foes.get(c.index());
			final int maxGap = 6 + (int) (bravery * 6) + (friends * 2);
			if (c.call())
			{
				called++;
				continue;
			}
			attacked++;
			if (f.gap() > maxGap)
			{
				broken = "too strong " + f;
			}
			else if (!f.fighting() && (f.yielded() || (!free && !f.ready())))
			{
				broken = "an idle one against the limits " + f;
			}
			else if (!f.fighting() && foes.stream().anyMatch(o -> o.fighting() && (o.gap() <= maxGap)))
			{
				broken = "an idle one while a fight is on " + foes;
			}
			else if (f.fighting() && foes.stream().anyMatch(o -> o.fighting() && (o.gap() <= maxGap) && (o.distance() < f.distance())))
			{
				broken = "not the nearest in the fight " + foes;
			}
			else if (f.fighting() && (foes.size() > (friends + 2)))
			{
				broken = "too many " + foes;
			}
		}
		check(broken == null, "20 000 random crowds" + (broken == null ? "" : ": " + broken));
		check((attacked > 1000) && (called > 1000), "the crowds were not empty talk: attacked " + attacked + ", called " + called);
	}

	// ---------------------------------------------------------------- the clan's answer to a war death

	private static void clanCall()
	{
		System.out.println("--- the clan's answer to a war death");
		final Map<String, Long> calls = new HashMap<>();
		check(AiClanRecruit.takeWarCall(calls, "7>killer", T0), "the first death - the clan is called");
		check(!AiClanRecruit.takeWarCall(calls, "7>killer", T0 + MIN), "another death from him a minute later - no second call");
		check(!AiClanRecruit.takeWarCall(calls, "7>killer", T0 + (15 * MIN) - 1), "still none just before 15 minutes");
		check(AiClanRecruit.takeWarCall(calls, "7>other", T0 + MIN), "another killer - his own pause");
		check(AiClanRecruit.takeWarCall(calls, "8>killer", T0 + MIN), "another clan - its own pause");
		check(AiClanRecruit.takeWarCall(calls, "7>killer", T0 + (15 * MIN)), "15 minutes later - called again");
		check(!AiClanRecruit.takeWarCall(calls, "7>killer", T0 + (16 * MIN)), "the pause runs from the last call");
		final Map<String, Long> many = new HashMap<>();
		for (int i = 0; i < 1001; i++)
		{
			many.put("old" + i, T0);
		}
		check(AiClanRecruit.takeWarCall(many, "7>killer", T0 + (20 * MIN)) && (many.size() == 1), "a grown map drops the pairs whose pause is over");
	}

	// ---------------------------------------------------------------- the place

	private static AiData.Zone zone(int id)
	{
		return new AiData.Zone(id, "zone", 0, 0, 0, 1500, 20, 25, 22, 0, 0, "", null);
	}

	private static void place()
	{
		System.out.println("--- the place that can be left");
		check(AiConflict.leavable(zone(5)), "a hunting zone - left");
		check(AiConflict.leavable(zone(0)), "zone 0 is a zone too");
		check(!AiConflict.leavable(zone(-1)), "a manual spot - the truce stays");
		check(!AiConflict.leavable(null), "no zone - the truce stays");
	}

	// ---------------------------------------------------------------- the wiring by the text

	/** The text of a method: from its signature to the first closing brace at one tab; "" when the signature is not found. */
	private static String body(String text, String signature)
	{
		final int from = text.indexOf(signature);
		if (from < 0)
		{
			return "";
		}
		final int to = text.indexOf("\n\t}\n", from);
		return to < 0 ? text.substring(from) : text.substring(from, to);
	}

	private static boolean ordered(String text, String... parts)
	{
		int at = -1;
		for (String part : parts)
		{
			at = text.indexOf(part, at + 1);
			if (at < 0)
			{
				return false;
			}
		}
		return true;
	}

	private static int _rules;

	private static void rule(List<String> out, String name, boolean holds)
	{
		_rules++;
		if (!holds)
		{
			out.add(name);
		}
	}

	/** @return the rules of the wiring that do not hold in these texts */
	private static List<String> broken(String conflict, String recruit, String war)
	{
		final List<String> out = new ArrayList<>();
		final String killed = body(conflict, "static void onKilled(AiBot victim, Player killer)");
		rule(out, "onKilled: a siege, a fight over a place, the free ones and a living leader's party first, then the war, then the truce", ordered(killed, "AiSiege.busy(victim) || AiRaid.busy(victim)", "AiRival.enemies(me, killer)", "!tired || freeSide(me)", "botOf(me.getParty().getLeader()) == null", "if (AiClanCore.warFoes(me, killer))", "warDeath(victim, me, killer);", "return;", "giveWaySide(me, killer,"));
		final String death = body(conflict, "private static void warDeath(AiBot victim, Player me, Player killer)");
		rule(out, "warDeath: the duty against the killer ends", ordered(death, "AiClanDuty.of(victim)", "duty.target.equalsIgnoreCase(killer.getName())", "AiClanDuty.end(victim,"));
		rule(out, "warDeath: a place that cannot be left keeps the truce", ordered(death, "if (!leavable(zone))", "giveWaySide(me, killer, why);", "return;", "for (AiBot b : botsOf(me))"));
		final int loop = death.indexOf("for (AiBot b : botsOf(me))");
		final String away = loop < 0 ? "" : death.substring(loop);
		rule(out, "warDeath: the count is settled, the place is left", ordered(away, "t.settle();", "endRevenge()", "avoidPlace(zone.id(), until, why)"));
		rule(out, "warDeath: no truce where the place is left", !away.isEmpty() && !away.contains("close(") && !away.contains("truce(") && !away.contains("giveWay"));
		final String member = body(recruit, "static void onMemberKilled(AiBot victim, Player killer)");
		rule(out, "onMemberKilled: the clan answers in a mutual war, not in a siege", ordered(member, "if (war || AiSiege.busy(victim))", "if (!AiSiege.busy(victim) && AiClanCore.warFoes(vp, killer))", "answerWarDeath(victim, killer, clan);", "return;", "AiRival.enemies(vp, killer)"));
		rule(out, "answerWarDeath: the pause, then the usual call", ordered(body(recruit, "private static void answerWarDeath(AiBot victim, Player killer, Clan clan)"), "takeWarCall(WAR_CALLS, pair, now)", "callClan(victim, killer,", "WAR_CALLS.remove(pair, now);"));
		final String scan = body(war, "static void scan(AiBot bot, Player p)");
		rule(out, "scan: the refusals of safety stay", ordered(scan, "bot.getCombat().isFighting()", "p.isInsideZone(ZoneId.PEACE)", "p.getCurrentHpPercent() < 50", "AiRaid.busy(bot)", "AiSiege.busy(bot)", "AiClanCore.ClanPart.WAR", "return;"));
		rule(out, "scan: who is a war enemy", ordered(scan, "AiClanCore.warFoes(p, o)", "!AiRaid.truce(p, o)", "AiSiege.outsider(p, o) == null", "enemies.add(o);"));
		rule(out, "scan: the truce is weighed by choose, not a reason to look away", scan.contains("fightOn(p, o, ours), AiConflict.yields(bot, o), AiConflict.warReady(bot, o)") && !scan.contains("!AiConflict.yields("));
		rule(out, "scan: the choice, the call, the attack", ordered(scan, "choose(foes, ours.size(), AiConflict.free(p)", "if (choice.call())", "AiClanRecruit.callClan(bot, target,", "return;", "AiConflict.warEngaged(bot, target);", "getCombat().engage(target,"));
		final String on = body(war, "private static boolean fightOn(Player p, Player o, List<Player> ours)");
		rule(out, "fightOn: he hits ours or ours hit him", on.contains("mates(p, t) && hits(o, t)") && on.contains("hits(f, o)"));
		rule(out, "a duel, an event and the Olympiad are no war fight", ordered(on, "if (o.isInDuel() || o.isOnEvent() || o.isInOlympiadMode())", "return false;", "mates(p, t) && hits(o, t)"));
		rule(out, "hits: the target and an attack or a cast", body(war, "private static boolean hits(Player a, Player b)").contains("(a.getTarget() == b) && (a.isAttackingNow() || a.isCastingNow())"));
		rule(out, "a living player is no special enemy here", !(scan + on + killed + death + member).contains("isBot("));
		return out;
	}

	private static void wiring(Path src) throws Exception
	{
		System.out.println("--- the wiring by the text");
		final String conflict = Files.readString(src.resolve("AiConflict.java")).replace("\r\n", "\n");
		final String recruit = Files.readString(src.resolve("AiClanRecruit.java")).replace("\r\n", "\n");
		final String war = Files.readString(src.resolve("AiClanWar.java")).replace("\r\n", "\n");
		final List<String> broken = broken(conflict, recruit, war);
		check(broken.isEmpty(), _rules + " rules of the wiring hold" + (broken.isEmpty() ? "" : " - BROKEN: " + broken));
		final String[] sources =
		{
			conflict,
			recruit,
			war
		};
		spoil(sources, 0, "if (AiClanCore.warFoes(me, killer))", "if (false)", "onKilled:");
		spoil(sources, 0, "AiClanDuty.end(victim,", "log(victim,", "the duty against the killer");
		spoil(sources, 0, "if (!leavable(zone))", "if (false)", "keeps the truce");
		spoil(sources, 0, "t.settle();", "t.truce(until);", "the count is settled");
		spoil(sources, 0, "b.getHunt().endRevenge(); // A revenge", "close(b, killer); // A revenge", "no truce where the place is left");
		spoil(sources, 1, "\tanswerWarDeath(victim, killer, clan);", "\t//", "the clan answers");
		spoil(sources, 1, " && AiClanCore.warFoes(vp, killer))", ")", "the clan answers"); // A one-sided war: the killer is "white" for the clanmates.
		spoil(sources, 1, "takeWarCall(WAR_CALLS, pair, now) && ", "", "the pause");
		spoil(sources, 2, "(p.getCurrentHpPercent() < 50) || ", "", "the refusals of safety");
		spoil(sources, 2, "!AiRaid.truce(p, o) && ", "", "who is a war enemy");
		spoil(sources, 2, "fightOn(p, o, ours), AiConflict.yields(bot, o)", "false, AiConflict.yields(bot, o)", "weighed by choose");
		spoil(sources, 2, "mates(p, t) && hits(o, t)", "false", "fightOn:");
		spoil(sources, 2, "if (o.isInDuel() || o.isOnEvent() || o.isInOlympiadMode())", "if (false)", "no war fight");
		spoil(sources, 2, "enemies.add(o);", "if (AiBotManager.getInstance().isBot(o)) { enemies.add(o); }", "no special enemy");
	}

	private static void spoil(String[] sources, int which, String what, String by, String rule)
	{
		final String[] copy = sources.clone();
		copy[which] = sources[which].replace(what, by);
		check(!copy[which].equals(sources[which]) && broken(copy[0], copy[1], copy[2]).stream().anyMatch(b -> b.contains(rule)), "spoiled (" + what + ") - caught: " + rule);
	}
}
