package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.l2jmobius.gameserver.aibots.AiPkDropRally.Gather;
import org.l2jmobius.gameserver.aibots.AiPkDropWeigh.Pick;
import org.l2jmobius.gameserver.aibots.AiPkDropWeigh.Verdict;

/**
 * User 25.12 (run 25.12: Fenril, Elder 51, went back for its things 12 times in 30 minutes and died every time): the way back to the
 * things that fell out at a death - whom one bot can take, what is dear, the verdict, the attempts, the gathering on its own clock,
 * the wiring by the text of the sources with spoils. No game, no database, no KB.
 * <p>
 * Run: {@code tools\pk_drop_test\run.ps1}; the argument is the folder of the module sources.
 */
public class PkDropTest
{
	static int ok;
	static int bad;

	static final long MIN = 60_000L;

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
		System.out.println((c ? "  ok   " : "  FAIL ") + what);
	}

	static int[] lv(int... levels)
	{
		return levels;
	}

	public static void main(String[] args) throws Exception
	{
		strength();
		dear();
		verdicts();
		attempts();
		fit();
		helpers();
		gathering();
		final Path src = Path.of(args[0]);
		wiring(src);
		spoils(src);
		System.out.println(bad == 0 ? "PK DROP TEST ALL OK (" + ok + ")" : "PK DROP TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- the rules on numbers

	static void strength()
	{
		check(AiPkDropWeigh.manageable(51, 53, lv(53, 50)), "Lv 51: killer 53, two monsters 53 and 50 - can take them");
		check(!AiPkDropWeigh.manageable(51, 54, lv()), "Lv 51: killer 54 - too strong, though nobody else stood there");
		check(!AiPkDropWeigh.manageable(51, 50, lv(50, 54)), "Lv 51: one of two is 54 - too strong");
		check(!AiPkDropWeigh.manageable(51, 50, lv(40, 40, 40)), "three weaker ones - too many");
		check(AiPkDropWeigh.manageable(51, 50, lv()), "nobody near - free to go");
		check(AiPkDropWeigh.manageable(20, 0, lv(22)), "killed by a player (0) - only the monsters count");
		check(!AiPkDropWeigh.manageable(80, 0, lv(AiPkDropWeigh.RAID_LEVEL)), "a raid boss near - nobody goes, Lv 80 neither");
	}

	static void dear()
	{
		check(AiPkDropWeigh.valuable(true, 1), "a piece of gear - dear at any price");
		check(!AiPkDropWeigh.valuable(false, 99_999), "99 999 adena of trifles - not dear");
		check(AiPkDropWeigh.valuable(false, 100_000), "100 000 - dear");
		check(!AiPkDropWeigh.valuable(false, 0), "nothing left there - not dear");
	}

	static void verdicts()
	{
		check(AiPkDropWeigh.verdict(true, false, 0, false) == Verdict.CLEAR_AND_PICK, "can take them, a trifle - goes");
		check(AiPkDropWeigh.verdict(true, true, 0, false) == Verdict.CLEAR_AND_PICK, "can take them, dear - goes itself, calls nobody");
		check(AiPkDropWeigh.verdict(false, true, 0, false) == Verdict.CALL, "too strong, dear - calls its own");
		check(AiPkDropWeigh.verdict(false, false, 0, false) == Verdict.GIVE_UP, "too strong, a trifle - lets it lie at once");
		check(AiPkDropWeigh.verdict(true, false, 1, false) == Verdict.CLEAR_AND_PICK, "one death on the way - the second try");
		check(AiPkDropWeigh.verdict(true, false, 2, false) == Verdict.GIVE_UP, "two deaths, a trifle - the end");
		check(AiPkDropWeigh.verdict(true, true, 2, false) == Verdict.CALL, "two deaths, dear, nobody called yet - calls first");
		check(AiPkDropWeigh.verdict(true, true, 2, true) == Verdict.GIVE_UP, "two deaths and a call - the end");
		check(AiPkDropWeigh.verdict(false, true, 0, true) == Verdict.GIVE_UP, "too strong, the call fell through - no second call");
		// Fenril of the run: Elder 51, killed by a pack at Devil's Isle.
		check(AiPkDropWeigh.verdict(AiPkDropWeigh.manageable(51, 55, lv(54, 55, 55)), AiPkDropWeigh.valuable(false, 5_000), 0, false) == Verdict.GIVE_UP, "Fenril with 5 000 adena on the ground - does not go back at all");
	}

	static Pick own(int killer, int... near)
	{
		return new Pick("Fenril", true, 0, 0, 0, Long.MAX_VALUE, killer, 0, near);
	}

	static void attempts()
	{
		final Pick p = own(52, 52);
		check(!p.died(1000) && (p.attempts == 0), "a death elsewhere, not on the way - no attempt spent");
		p.out = true;
		check(p.died(2000) && (p.attempts == 1) && !p.out, "a death on the way - the first attempt, it has to set out anew");
		check(!p.died(2500) && (p.attempts == 1), "a death before it set out again - not counted");
		final Pick q = own(53, 53);
		q.goOnFrom(p, 2000);
		check((q.attempts == 1) && !q.called, "that death dropped something too - the new way keeps the attempt");
		q.out = true;
		q.called = true;
		check(q.died(9000) && (q.attempts == AiPkDropWeigh.MAX_ATTEMPTS), "the second death - the last attempt");
		final Pick r = own(53, 53);
		r.goOnFrom(q, 9000);
		check((r.attempts == 2) && r.called && (AiPkDropWeigh.verdict(true, true, r.attempts, r.called) == Verdict.GIVE_UP), "the third way of the chain is not walked, even for a dear thing: tried twice and called");
		final Pick s = own(53, 53);
		s.goOnFrom(q, 99_000);
		check((s.attempts == 0) && !s.called, "another death, not on the way - a new chain");
		final Pick friend = new Pick("Fenril", false, 0, 0, 0, Long.MAX_VALUE, 0, 0, lv());
		friend.out = true;
		friend.died(5000);
		final Pick mine = own(0);
		mine.goOnFrom(friend, 5000);
		check(mine.attempts == 0, "died on the way to a friend's things - its own drop starts from zero");
	}

	static void fit()
	{
		check(AiPkDropWeigh.fit(0.8, 0.8), "80 % HP and MP - sets out");
		check(!AiPkDropWeigh.fit(0.79, 1), "79 % HP - rests");
		check(!AiPkDropWeigh.fit(1, 0.5), "50 % MP - rests");
	}

	static void helpers()
	{
		check(AiPkDropRally.helperLevel(55, lv(54, 57)) == 53, "killer 55 - helpers from 53");
		check(AiPkDropRally.helperLevel(0, lv(50, 57)) == 55, "no monster killer - by the strongest near, 55");
		check(AiPkDropRally.helperLevel(55, lv(AiPkDropWeigh.RAID_LEVEL)) > 81, "a raid boss near - no level is enough, nobody is called");
	}

	static void gathering()
	{
		check(AiPkDropRally.gather(1, 0, 0) == Gather.FAIL, "one helper altogether - nobody waits");
		check(AiPkDropRally.gather(0, 5, MIN) == Gather.WAIT, "five on the way - waits");
		check(AiPkDropRally.gather(2, 0, 1000) == Gather.GO, "both are here - off at once");
		check(AiPkDropRally.gather(2, 3, MIN) == Gather.WAIT, "two here, three on the way, a minute - waits for the late ones");
		check(AiPkDropRally.gather(2, 3, 2 * MIN) == Gather.GO, "two minutes - goes with the two");
		check(AiPkDropRally.gather(12, 0, 0) == Gather.GO, "twelve are welcome - no upper limit");
		check(AiPkDropRally.gather(1, 4, (5 * MIN) - 1) == Gather.WAIT, "one here just before five minutes - still waits");
		check(AiPkDropRally.gather(1, 4, 5 * MIN) == Gather.FAIL, "five minutes, one here - it fell through");
		check((AiFeudMuster.GATHER_MS == (5 * MIN)) && (AiPkDropRally.HELPERS_MIN == 2), "the numbers: 5 minutes, 2 helpers");
	}

	// ---------------------------------------------------------------- the wiring by the text

	/** {file, method header ("" - the whole file), needles in this order separated by " >> ", what}. */
	static final List<String[]> WIRES = new ArrayList<>();
	static
	{
		wire("AiPkDrop.java", "private static boolean goPick(", "if (now > pick.until) >> open(bot, me, pick, goods, pick.x, pick.y, pick.z, toPlace) >> \"идёт проверить место своей смерти\"", "an empty place is weighed before it is checked");
		wire("AiPkDrop.java", "private static boolean goPick(", "open(bot, me, pick, goods, target.x(), target.y(), target.z(), best); >> if (open != Step.OPEN) >> return open == Step.HOLD; >> \"идёт подобрать своё выпавшее\" >> setIntentionMoveTo(item) >> me.doPickupItem(item)", "goPick: weighed and cleared before the walk, the step to the thing and the pick-up");
		wire("AiPkDrop.java", "private static boolean goPick(", "KILLER_NEAR) && !AiCombat.helpSide(me, k)", "goPick: a player who killed it and stands there - as before");
		wire("AiPkDrop.java", "private static Step open(", "AiPkDropRally.of(me) >> AiPkDropRally.rallyStep(bot, me, rally) >> sees ? levels(guards(me, x, y, z)) : pick.near >> !sees || killerThere(pick, x, y) ? pick.killerLevel : 0 >> sees && clear(bot, me, pick, x, y, z, true)", "open: the gathering, else the verdict - from afar by the death, near by the world - then the monsters near");
		wire("AiPkDropWeigh.java", "static Step weigh(", "manageable(me.getLevel(), killer, near) >> verdict(able, dear(goods), pick.attempts, pick.called)", "weigh: the verdict by the levels given and the deaths so far");
		wire("AiPkDropWeigh.java", "static Step weigh(", "prepareRoad(me) >> !fit( >> pick.out = true", "weigh: rested and buffed before it sets out");
		wire("AiPkDropWeigh.java", "static Step weigh(", "case CALL: >> me.getKarma() > 0 >> return Step.YIELD; >> AiPkDropRally.call(bot, me, pick, goods, near, x, y)", "weigh: a red name gathers nobody");
		wire("AiPkDropWeigh.java", "private static void giveUp(", "PICKS.remove(AiPkDrop.key(bot.getName()), pick);", "giveUp: the way is dropped at once");
		wire("AiPkDrop.java", "static boolean clear(", "AiPkDropWeigh.next(me, pick, guards(me, x, y, z)) >> AiPkDropWeigh.ready(bot, me, pick, target, lead) >> setPickup(false) >> bot.attack(target)", "clear: only monsters it may hit, nothing picked up meanwhile");
		wire("AiPkDropWeigh.java", "static Monster next(", "if (!mayHit(me, pick, m)) >> continue;", "next: only monsters the bot may hit");
		wire("AiPkDropWeigh.java", "private static boolean mayHit(", "AiHunt.otherPair(me, m) || AiQuestMates.handsOff(me, m)", "mayHit: not another pair's, not a quest mate's");
		wire("AiPkDropRally.java", "private static boolean helps(", "!AiRaid.free(b) >> AiCraftLab.isLab(b.getName())", "helps: no raid, siege, duty, academy, lab");
		wire("AiPkDropRally.java", "static boolean call(", "pick.called = true; >> AiCraftLab.isLab(bot.getName()) >> AiClan.bots(me.getClan()) >> AiClanCore.ClanPart.DUTY >> mates.size() < HELPERS_MIN >> ChatType.CLAN", "call: once, the free clanmates, a line in the clan chat");
		wire("AiPkDrop.java", "static void onPlayerDeath(", "way.died(at) >> scan(victim, killerName, killerLevel, killerId, x, y, z, at);", "a death on the way is counted before the new drop is looked for");
		wire("AiPkDrop.java", "private static void scan(", "levels(guards(victim, x, y, z)) >> fresh.goOnFrom(old, at) >> PICKS.put(key(victim.getName()), fresh)", "scan: what stood there is kept, the chain goes on");
		wire("AiHunt.java", "boolean prepareRoad(", "rest(player, true, true) || ((player.getKarma() <= 0) && _reflex.newbieBuffs(player))", "AiHunt.prepareRoad: the road rest and the newbie buffs");
	}

	static void wire(String file, String method, String needles, String what)
	{
		WIRES.add(new String[]
		{
			file,
			method,
			needles,
			what
		});
	}

	static String read(Path p) throws Exception
	{
		return Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	static boolean holds(String text, String[] w)
	{
		String part = text;
		if (!w[1].isEmpty())
		{
			final int from = text.indexOf(w[1]);
			if (from < 0)
			{
				return false;
			}
			final int to = text.indexOf("\n\t}\n", from);
			part = text.substring(from, to < 0 ? text.length() : to);
		}
		int at = 0;
		for (String needle : w[2].split(" >> "))
		{
			at = part.indexOf(needle, at);
			if (at < 0)
			{
				return false;
			}
			at += needle.length();
		}
		return true;
	}

	static void wiring(Path src) throws Exception
	{
		for (String[] w : WIRES)
		{
			check(holds(read(src.resolve(w[0])), w), "wiring: " + w[3]);
		}
		// The family: outside of it only the facade is named; the two logic files do not touch the live world.
		final List<String> outside = new ArrayList<>();
		int files = 0;
		try (Stream<Path> list = Files.list(src))
		{
			for (Path p : list.filter(f -> f.toString().endsWith(".java") && !f.getFileName().toString().startsWith("AiPkDrop")).toList())
			{
				files++;
				if (read(p).matches("(?s).*\\bAiPkDrop(Weigh|Rally)\\b.*"))
				{
					outside.add(p.getFileName().toString());
				}
			}
		}
		check((files > 100) && outside.isEmpty(), "the family: " + files + " files outside name only AiPkDrop " + outside);
		for (String name : List.of("AiPkDropWeigh.java", "AiPkDropRally.java"))
		{
			final String text = read(src.resolve(name));
			check(!text.matches("(?s).*\\b(World|GeoEngine|ThreadPool|Item|ItemData|CursedWeaponsManager)\\..*") && !text.contains("getAI()") && !text.contains("doPickupItem"), name + ": logic - no call to the live world");
		}
	}

	/** A damaged copy of a source must be caught. */
	static void spoils(Path src) throws Exception
	{
		final String[][] spoils =
		{
			{"AiPkDrop.java", "final Step open = open(bot, me, pick, goods, target.x(), target.y(), target.z(), best);", "final Step open = Step.OPEN;"},
			{"AiPkDrop.java", "final Step open = open(bot, me, pick, goods, pick.x, pick.y, pick.z, toPlace);", "final Step open = Step.OPEN;"},
			{"AiPkDrop.java", "sees && clear(bot, me, pick, x, y, z, true)", "false"},
			{"AiPkDrop.java", "sees ? levels(guards(me, x, y, z)) : pick.near", "pick.near"},
			{"AiPkDropWeigh.java", "if (bot.getHunt().prepareRoad(me))\n", "if (false)\n"},
			{"AiPkDropWeigh.java", "if (me.getKarma() > 0)", "if (false)"},
			{"AiPkDropWeigh.java", "PICKS.remove(AiPkDrop.key(bot.getName()), pick);", ""},
			{"AiPkDrop.java", "me.getAutoPlaySettings().setPickup(false);", ""},
			{"AiPkDropWeigh.java", "if (!mayHit(me, pick, m))", "if (false)"},
			{"AiPkDropWeigh.java", " || AiQuestMates.handsOff(me, m)", ""},
			{"AiPkDrop.java", "way.died(at)", "false"},
			{"AiPkDrop.java", "fresh.goOnFrom(old, at);", ""},
			{"AiPkDropRally.java", "pick.called = true;", ""},
			{"AiPkDropRally.java", "AiSocial.say(me, ChatType.CLAN, line);", ""},
			{"AiHunt.java", "rest(player, true, true)", "false"},
		};
		for (String[] s : spoils)
		{
			final String text = read(src.resolve(s[0]));
			final String spoiled = text.replace(s[1], s[2]);
			boolean caught = false;
			for (String[] w : WIRES)
			{
				caught |= w[0].equals(s[0]) && holds(text, w) && !holds(spoiled, w);
			}
			check(!spoiled.equals(text) && caught, "spoil caught: " + s[0] + " without \"" + s[1].trim() + "\"");
		}
	}
}
