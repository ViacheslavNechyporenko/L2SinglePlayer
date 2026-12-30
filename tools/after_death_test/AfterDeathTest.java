package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.aibots.AiAfterRes.Facts;
import org.l2jmobius.gameserver.aibots.AiAfterRes.Step;
import org.l2jmobius.gameserver.aibots.AiDeathMemory.Rec;

/**
 * User 25.12 (the run of 25.12: 3 062 deaths in 2 hours, 372 bots of 730 died 4+ times): what a bot does after a resurrection and what it
 * remembers about the monsters that killed it ({@link AiAfterRes}, {@link AiDeathMemory}). No game, no database, no KB.
 * <p>
 * Run: {@code tools\\after_death_test\\run.ps1}; the argument is the folder of the module sources.
 */
public class AfterDeathTest
{
	private static int ok;
	private static int bad;
	private static final long HOUR = 60 * 60_000L;

	private static void check(boolean c, String what)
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

	public static void main(String[] args) throws Exception
	{
		steps();
		clockRun();
		legs();
		buffs();
		cells();
		records();
		file();
		refusal();
		quests();
		model();
		wiring(Path.of(args[0]));
		System.out.println(bad == 0 ? "AFTER DEATH TEST ALL OK (" + ok + ")" : "AFTER DEATH TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- after a resurrection

	/** The facts of one moment, changed one by one. */
	private static final class F
	{
		double hp = 1;
		double mp = 1;
		boolean caster;
		boolean attacked;
		boolean busy;
		boolean far;
		int aggressive;
		int legs;
		boolean dry;
		boolean bare;
		boolean asked;
		boolean town = true;
		long since;
		long rested;
		long noSit;

		F hp(double v)
		{
			hp = v;
			return this;
		}

		F mp(double v)
		{
			mp = v;
			return this;
		}

		F caster()
		{
			caster = true;
			return this;
		}

		F near(int monsters, int stepsDone)
		{
			aggressive = monsters;
			legs = stepsDone;
			return this;
		}

		F noTown()
		{
			town = false;
			return this;
		}

		F dry()
		{
			dry = true;
			return this;
		}

		F bare(boolean lookedFor)
		{
			bare = true;
			asked = lookedFor;
			return this;
		}

		Facts facts()
		{
			return new Facts(hp, mp, caster, attacked, busy, far, aggressive, legs, dry, bare, asked, town, since, rested, noSit);
		}

		Step step()
		{
			return AiAfterRes.decide(facts());
		}
	}

	private static F f()
	{
		return new F();
	}

	private static void steps()
	{
		System.out.println("--- the next step after a resurrection");
		check(f().step() == Step.GO_ON, "whole, stocked, buffed - goes on");
		check(f().hp(0.1).step() == Step.REST, "10 % HP (the run of 25.12) - sits, does not walk on");
		check(f().hp(0.79).step() == Step.REST, "79 % HP - still sits");
		check(f().hp(0.8).step() == Step.GO_ON, "80 % HP - goes on");
		check(f().mp(0.05).step() == Step.GO_ON, "a fighter does not wait for MP");
		check(f().mp(0.79).caster().step() == Step.REST, "a caster with 79 % MP sits");
		check(f().mp(0.8).caster().step() == Step.GO_ON, "a caster with 80 % MP goes on");
		check(f().hp(0.1).near(1, 0).step() == Step.LEAVE, "an aggressive monster near - first away from it");
		check(f().hp(1).near(2, 3).step() == Step.LEAVE, "whole, monsters near, the 4th step - away too");
		check(f().hp(1).near(2, AiAfterRes.LEGS).step() == Step.GO_ON, "whole and still monsters near after the last step - goes on");
		check(f().hp(0.1).near(1, AiAfterRes.LEGS).step() == Step.TOWN, "weak, nowhere to sit - to town");
		check(f().hp(0.1).near(1, AiAfterRes.LEGS).noTown().step() == Step.GO_ON, "weak, nowhere to sit, no town - goes on (no endless hold)");
		check(f().hp(0.1).dry().step() == Step.TOWN, "no consumables - to town at once, not a rest first");
		check(f().hp(0.1).dry().near(1, 0).step() == Step.LEAVE, "no consumables, a monster near - away first");
		check(f().hp(0.1).dry().noTown().step() == Step.REST, "no consumables and no town (a party) - rests");
		check(f().dry().noTown().step() == Step.GO_ON, "... and goes on when rested");
		check(f().bare(false).step() == Step.BUFFS, "no buffs - looks for a seller near");
		check(f().hp(0.3).bare(false).step() == Step.REST, "no buffs and weak - the rest first");
		check(f().bare(true).step() == Step.TOWN, "no buffs, nobody near sells - to town");
		check(f().bare(true).noTown().step() == Step.GO_ON, "no buffs, no town now - goes on");
		final F attacked = f().hp(0.1).near(1, 0).dry();
		attacked.attacked = true;
		check(attacked.step() == Step.YIELD, "attacked - fights or runs as usual, whatever else");
		final F busy = f().hp(0.5);
		busy.busy = true;
		check(busy.step() == Step.YIELD, "a buff deal or a dead mate - not held");
		final F far = f().hp(0.1).noTown();
		far.far = true;
		check(far.step() == Step.GO_ON, "the leader is far - goes after him");
		final F tired = f().hp(0.4);
		tired.rested = AiAfterRes.REST_MAX_MS;
		check(tired.step() == Step.GO_ON, "5 minutes of rest are the limit");
		tired.rested--;
		check(tired.step() == Step.REST, "... a moment before - still sits");
		final F stands = f().hp(0.4);
		stands.noSit = AiAfterRes.NO_SIT_MS;
		check(stands.step() == Step.GO_ON, "cannot sit for 45 s - goes on");
		final F late = f().hp(0.1).near(3, 0).dry();
		late.attacked = true;
		late.since = AiAfterRes.HOLD_MAX_MS;
		check(late.step() == Step.GO_ON, "10 minutes in all - over, whatever is around");
	}

	/** The whole recovery on its own clock: whatever stays bad, it ends. */
	private static void clockRun()
	{
		System.out.println("--- a recovery on its own clock");
		check(run(0.001, true, 0) <= ((5 * 60) + 3), "HP comes back slowly, may sit: over in " + run(0.001, true, 0) + " s (the limit of 5 min and one tick of 3 s)");
		check(run(0.02, true, 0) < 150, "HP comes back as usual: over in " + run(0.02, true, 0) + " s");
		check(run(0, false, 0) <= 60, "cannot sit: over in " + run(0, false, 0) + " s");
		check(run(0, true, 2) <= 120, "monsters that never leave: over in " + run(0, true, 2) + " s");
	}

	/** @return seconds until GO_ON / TOWN: a tick of 3 s, {@code gain} of HP per tick of sitting, a step away takes 9 s */
	private static int run(double gain, boolean sits, int monsters)
	{
		final F f = f().hp(0.1).noTown();
		f.aggressive = monsters;
		long rest = 0;
		long noSit = 0;
		int leaving = 0;
		for (int s = 0; s < 3600; s += 3)
		{
			final long now = s * 1000L;
			f.since = now;
			f.rested = rest == 0 ? 0 : now - rest;
			f.noSit = noSit == 0 ? 0 : now - noSit;
			switch (f.step())
			{
				case GO_ON, TOWN ->
				{
					return s;
				}
				case LEAVE ->
				{
					if (++leaving == 3)
					{
						leaving = 0;
						f.legs++;
					}
				}
				case REST ->
				{
					rest = rest == 0 ? Math.max(1, now) : rest;
					noSit = sits ? 0 : noSit == 0 ? Math.max(1, now) : noSit;
					f.hp += sits ? gain : 0;
				}
				default ->
				{
					// Not in these runs.
				}
			}
		}
		return 3600;
	}

	private static void legs()
	{
		System.out.println("--- a step away");
		final double[][] one =
		{
			{
				300,
				0,
				600
			}
		};
		final List<double[]> away = AiAfterRes.legPoints(0, 0, one);
		check(!away.isEmpty() && (away.get(0)[0] < -700), "a monster to the east, the bot inside its circle - a point to the west first");
		check(away.stream().allMatch(p -> Math.hypot(p[0] - 300, p[1]) > 300), "every point is farther from the monster than now");
		final double[][] two =
		{
			{
				300,
				0,
				600
			},
			{
				-1000,
				0,
				600
			}
		};
		final List<double[]> side = AiAfterRes.legPoints(0, 0, two);
		check(!side.isEmpty() && side.stream().allMatch(p -> AiFrail.crossed(0, 0, p[0], p[1], new double[][]
		{
			two[1]
		}) == 0), "a second one to the west - no point leads through its circle");
		final double[][] ring = new double[12][];
		for (int i = 0; i < ring.length; i++)
		{
			ring[i] = new double[]
			{
				Math.cos((Math.PI * i) / 6) * 900,
				Math.sin((Math.PI * i) / 6) * 900,
				600
			};
		}
		check(AiAfterRes.legPoints(0, 0, ring).isEmpty(), "monsters all around - no step, the bot does not run through them");
	}

	private static void buffs()
	{
		System.out.println("--- the buffs");
		check(AiAfterRes.bare(40, 8, 1), "Lv 40: 1 missing before the death, 8 now - gone");
		check(!AiAfterRes.bare(40, 8, 7), "Lv 40: 7 missing before, 8 now - it fought without them anyway");
		check(!AiAfterRes.bare(40, 3, 1) && AiAfterRes.bare(40, 4, 1), "2 lost are fine, 3 are not (as for a Seven Signs crew)");
		check(!AiAfterRes.bare(19, 9, 0) && AiAfterRes.bare(20, 9, 0), "below 20 nobody sells buffs to it - no trip for them");
	}

	// ---------------------------------------------------------------- the memory

	private static Rec death(int x, int y, int mob, long at)
	{
		return new Rec(AiDeathMemory.cell(x), AiDeathMemory.cell(y), mob, 1, at, 40, 100, 1, "");
	}

	private static void cells()
	{
		System.out.println("--- the cell of a place");
		check((AiDeathMemory.cell(0) == 0) && (AiDeathMemory.cell(1999) == 0) && (AiDeathMemory.cell(2000) == 1), "0-1999 is one cell, 2000 the next");
		check((AiDeathMemory.cell(-1) == -1) && (AiDeathMemory.cell(-2000) == -1) && (AiDeathMemory.cell(-2001) == -2), "west of zero the cells are as wide");
		check(AiDeathMemory.cell(83_400) == AiDeathMemory.cell(82_100), "82 100 and 83 400 - one place");
	}

	private static List<Rec> after(Rec... deaths)
	{
		List<Rec> list = List.of();
		for (Rec d : deaths)
		{
			list = AiDeathMemory.add(list, d);
		}
		return list;
	}

	private static void records()
	{
		System.out.println("--- the count, the limit, the life");
		List<Rec> list = after(death(100, 100, 20_100, 1000), death(900, 1900, 20_100, 2000));
		check((list.size() == 1) && (list.get(0).count() == 2) && (list.get(0).last() == 2000), "two deaths on the road in one cell from one monster - one record, 2");
		list = after(death(100, 100, 20_100, 1000), death(100, 100, 20_200, 2000), death(2100, 100, 20_100, 3000));
		check((list.size() == 3) && list.stream().allMatch(r -> r.count() == 1), "another monster, another cell - their own records");
		check(AiDeathMemory.deathsAt(list, 500, 500, 3000) == 2, "the place counts the deaths from every monster");
		check(AiDeathMemory.deathsAt(list, 500, 500, 1000 + AiDeathMemory.LIFE_MS) == 1, "... that are not over");
		check(AiDeathMemory.deathsAt(list, 5000, 500, 3000) == 0, "another place - none");
		List<Rec> many = List.of();
		for (int i = 0; i < 25; i++)
		{
			many = AiDeathMemory.add(many, death(i * AiDeathMemory.CELL, 0, 20_100, i));
		}
		check((many.size() == AiDeathMemory.MAX_RECORDS) && (AiDeathMemory.MAX_RECORDS == 20), "25 places - 20 records");
		check((many.get(0).cx() == 5) && (many.get(19).cx() == 24), "the oldest went out");
		many = AiDeathMemory.add(many, death(5 * AiDeathMemory.CELL, 0, 20_100, 30));
		check((many.size() == 20) && (many.get(19).cx() == 5) && (many.get(19).count() == 2), "a death at the oldest place makes it the newest, nobody goes out");
		check(AiDeathMemory.LIFE_MS == (6 * HOUR), "a record lives 6 hours of the bot's clock");
		final Rec r = death(0, 0, 1, 1000);
		check(!AiDeathMemory.expired(r, (1000 + (6 * HOUR)) - 1) && AiDeathMemory.expired(r, 1000 + (6 * HOUR)), "... to the millisecond");
		list = after(death(0, 0, 20_100, 0), death(0, 0, 20_100, 6 * HOUR));
		check((list.size() == 1) && (list.get(0).count() == 1), "a death after 6 hours counts from one again");
	}

	private static void file()
	{
		System.out.println("--- the bot's file");
		final Rec a = new Rec(-41, 33, 20_100, 3, 77_000, 44, 123_456_789_012L, 2, "PACK+TOO_STRONG");
		final Rec b = new Rec(5, -7, 0, 1, 90_000, 44, 0, 0, "");
		final String text = AiDeathMemory.write(List.of(a, b), 95_000);
		check(AiDeathMemory.read(text).equals(List.of(a, b)) && (AiDeathMemory.readClock(text) == 95_000), "written and read - the same records and clock: " + text);
		check(AiDeathMemory.write(List.of(), 95_000).isEmpty(), "nothing to remember - an empty key");
		check(AiDeathMemory.read("").isEmpty() && (AiDeathMemory.readClock("") == 0), "a new bot - no records, clock 0");
		check(AiDeathMemory.read("5;1,2,3;x,y,z,1,1,1,1,1,;1,2,20100,2,3,40,5,1,PACK").equals(List.of(new Rec(1, 2, 20_100, 2, 3, 40, 5, 1, "PACK"))), "broken records are skipped, the good one stays");
	}

	private static boolean blocks(Rec r, int mob, int x, int level, long weapon, int armor, int party, long clock)
	{
		return AiDeathMemory.blocks(r, mob, x, 100, level, weapon, armor, party, clock);
	}

	private static void refusal()
	{
		System.out.println("--- the monster that killed twice");
		final Rec once = death(100, 100, 20_100, 1000);
		final Rec twice = after(once, death(100, 100, 20_100, 2000)).get(0);
		check(!blocks(once, 20_100, 100, 40, 100, 1, 0, 2000), "killed once - taken");
		check(blocks(twice, 20_100, 100, 40, 100, 1, 0, 2000), "killed twice here - not taken");
		check(!blocks(twice, 20_101, 100, 40, 100, 1, 0, 2000), "another monster - taken");
		check(!blocks(twice, 20_100, 2100, 40, 100, 1, 0, 2000), "the same monster in another cell - taken");
		check(!blocks(twice, 20_100, 100, 41, 100, 1, 0, 2000), "one level up - taken again");
		check(blocks(twice, 20_100, 100, 39, 100, 1, 0, 2000), "a level lost - not taken");
		check(!blocks(twice, 20_100, 100, 40, 101, 1, 0, 2000), "a better weapon - taken again");
		check(blocks(twice, 20_100, 100, 40, 99, 1, 0, 2000), "a worse one - not taken");
		check(!blocks(twice, 20_100, 100, 40, 100, 2, 0, 2000), "a set of the next grade - taken again");
		check(blocks(twice, 20_100, 100, 40, -1, -1, 0, 2000), "the gear not looked at yet (after a restart) - not taken");
		check(blocks(twice, 20_100, 100, 40, 100, 1, 2, 2000), "a party of two - its leader does not take it");
		check(!blocks(twice, 20_100, 100, 40, 100, 1, 3, 2000), "a party of three - taken");
		check(!blocks(twice, 20_100, 100, 40, 100, 1, 0, 2000 + AiDeathMemory.LIFE_MS), "6 hours of the game later - taken again");
		final Rec unknown = after(death(100, 100, 0, 1), death(100, 100, 0, 2)).get(0);
		check((unknown.count() == 2) && !blocks(unknown, 0, 100, 40, 100, 1, 0, 2), "an unknown killer counts for the place, refuses nothing");
		final Rec grown = after(twice, new Rec(0, 0, 20_100, 1, 3000, 41, 200, 1, "")).get(0);
		check((grown.count() == 3) && blocks(grown, 20_100, 100, 41, 200, 1, 0, 3000), "killed again after the level and the weapon - refused by the new ones");
	}

	private static AiQuestPlan.Plan plan(int id, String kind)
	{
		return new AiQuestPlan.Plan(id, "q" + id, "Q" + id, 1, 80, Set.of(), false, 0, "", new int[3], List.of(), Set.of(), List.of(), Set.of(kind), Set.of(), 1, 0, false);
	}

	private static void quests()
	{
		System.out.println("--- the quests of the 2nd profession");
		check(AiQuestMates.covers(plan(224, "prof2")), "a quest of the 2nd profession - never put off, its monster never refused");
		check(!AiQuestMates.covers(plan(105, "exp")) && !AiQuestMates.covers(plan(401, "prof1")), "the others - put off for a while");
		check(AiCoach.questOf(-1224) == 224, "the hunting place of a quest names it");
	}

	private static void model()
	{
		System.out.println("--- the line for the model");
		final String line = AiDeathMemory.facts(3, 2, "Ol Mahum Guard", List.of(AiCoach.words("PACK+TOO_STRONG")), 4, 7);
		check(line.contains("умирал 3 раз") && line.contains("(Ol Mahum Guard) - 2"), "how many times here and from this monster: " + line);
		check(line.contains("несколько мобов сразу, моб был заметно сильнее"), "the causes of the past in words");
		check(line.contains("MP 4%") && line.contains("бафов: 7"), "the state at the death");
		check(line.contains("не повторяй"), "the advice that did not help is not to be repeated");
		check(!AiDeathMemory.facts(1, 1, "", List.of(), 50, 0).contains("не повторяй"), "the first death - no such word, no monster - no name");
		check(AiCoach.words("OLD").equals("OLD"), "a cause of another version stays as it is");
	}

	// ---------------------------------------------------------------- the wiring

	private static final List<String[]> RULES = new ArrayList<>();

	private static void rule(String file, String method, String what, String name)
	{
		RULES.add(new String[]
		{
			file,
			method,
			what,
			name
		});
	}

	private static String body(String src, String method)
	{
		final int at = src.indexOf(method);
		final int end = at < 0 ? -1 : src.indexOf("\n\t}\n", at);
		return end < 0 ? "" : src.substring(at, end);
	}

	private static List<String> broken(Map<String, String> src)
	{
		final List<String> out = new ArrayList<>();
		for (String[] r : RULES)
		{
			if (!body(src.get(r[0]), r[1]).contains(r[2]))
			{
				out.add(r[3]);
			}
		}
		return out;
	}

	/** Every text stands before the next one in the method. */
	private static boolean order(String body, String... texts)
	{
		int at = -1;
		for (String t : texts)
		{
			final int next = body.indexOf(t, at + 1);
			if (next < 0)
			{
				return false;
			}
			at = next;
		}
		return true;
	}

	private static void wiring(Path dir) throws Exception
	{
		System.out.println("--- the wiring by the text");
		rule("AiBot.java", "private void resWait()", "if (_afterRes.afterRes(player))\n\t\t\t{\n\t\t\t\treturn;", "resurrected on the spot - looks at itself first");
		rule("AiBot.java", "private void reviveAt(", "_afterRes.afterTown(player);", "revived in town - buys what is missing");
		rule("AiBot.java", "private void tick()", "_deaths.watch(p);", "the clock of the memory");
		rule("AiBot.java", "private void tick()", "(p != null) && _afterRes.tick(p)", "the recovery leads the bot");
		rule("AiBot.java", "void onDeath(String killer, int killerLevel)", "_deaths.note(_player, killer, AiHunt.killerNpc(_player, killer, killerLevel));", "a death is written down");
		rule("AiHunt.java", "private Monster findTarget(Player player, AiData.Zone zone, int range)", "&& !killedMe(player, m) &&", "the bot's own search");
		rule("AiHunt.java", "Creature autoPlayTarget(Player me, Creature core)", "(picked instanceof Monster km) && killedMe(me, km)", "the autoplay's choice");
		rule("AiHunt.java", "private boolean killedMe(", "(pressTier(me, AiBot.victimOf(m), true) >= 0)", "a monster on the bot is fought");
		rule("AiHunt.java", "private boolean killedMe(", "AiQuestMates.covers(AiCoach.questOf(quest.id()))", "a quest of the 2nd profession is not refused");
		rule("AiHunt.java", "private boolean killedMe(", "(party.getLeader() == me)", "a follower fights what its leader chose");
		rule("AiHunt.java", "private void emptyZone(", "_bot.getDeaths().refusedLately(_questMobs)", "a refused quest monster is not an empty quest place");
		rule("AiCoach.java", "void onFailure(Report r)", "(r.escaped() ? 1 : _bot.getDeaths().deathsHere())", "a death on the road is counted by its place");
		rule("AiCoach.java", "void onFailure(Report r)", "_bot.getDeaths().cause(", "the cause goes into the memory");
		rule("AiCoach.java", "private boolean ask(Report last)", "_bot.getDeaths().facts()", "the model gets the line of the memory");
		rule("AiBot.java", "void onDeath(String killer, int killerLevel)", "_afterRes.died();", "dead again - the last recovery is over");
		rule("AiAfterRes.java", "boolean afterRes(Player me)", "AiDeathMemory.exempt(_bot, me)", "the same bots are left alone after a resurrection");
		rule("AiAfterRes.java", "private boolean bare(Player me)", "_bot.getDeaths().missingAtDeath()", "the buffs it died without are not a loss");
		rule("AiDeathMemory.java", "private void deferQuest(", "AiQuestMates.covers(step.plan())", "a quest of the 2nd profession is not put off");
		rule("AiDeathMemory.java", "void note(", "World.getPlayer(killer) != null", "a death by a player is not written here");
		rule("AiDeathMemory.java", "private void save()", "_bot.getPersona().setCareer(CAREER_KEY,", "the memory lives in the persona's career");
		rule("AiAfterRes.java", "boolean tick(Player me)", "if (me.isSitting())", "attacked while it sits - gets up");
		rule("AiAfterRes.java", "private void toTown(", "setMode(AiGoals.Mode.HUNT, run.modePlayer)", "its own change of the mode is not taken for an order");
		for (String who : new String[]
		{
			"AiCompanion.serving(bot)",
			"AiCraftLab.isLab(name)",
			"AiQuestLab.is(name)",
			"me.isCursedWeaponEquipped()",
			"AiRaid.busy(bot)",
			"AiSiege.busy(bot)",
			"me.isIn7sDungeon()",
			"me.isInOlympiadMode()",
			"me.isInDuel()"
		})
		{
			rule("AiDeathMemory.java", "static String exempt(AiBot bot, Player me)", who, "left alone: " + who);
		}
		rule("AiAfterRes.java", "private static String support(", "AiFrail.alone(me)", "left alone: a vulnerable support alone");
		final Map<String, String> src = new LinkedHashMap<>();
		for (String[] r : RULES)
		{
			if (!src.containsKey(r[0]))
			{
				src.put(r[0], Files.readString(dir.resolve(r[0])).replace("\r\n", "\n"));
			}
		}
		final List<String> broken = broken(src);
		for (String[] r : RULES)
		{
			check(!broken.contains(r[3]), r[0] + ": " + r[3]);
		}
		final String bot = src.get("AiBot.java");
		check(order(body(bot, "private void tick()"), "isEscaping()", "_hunt.isFleeing()", "AiCompanion.serving(this)", "AiCursed.tick(", "_afterRes.tick(p)", "AiClanLife.tick(", "_buffs.tick(p)", "_goals.tick()"), "the recovery comes after the escape and the run, before the clan, the group and the goals");
		check(order(body(bot, "void onDeath(String killer, int killerLevel)"), "_deaths.note(", "_hunt.onDeath("), "the memory is written before the coach reads it");
		check(order(body(src.get("AiHunt.java"), "Creature autoPlayTarget(Player me, Creature core)"), "press.isEmpty()", "killedMe(me, km)", "ownPick(me, picked)"), "the autoplay: the monsters on the bot first, then the refusal, then its own choice");
		check(order(body(src.get("AiCoach.java"), "void onFailure(Report r)"), "AiQuestMates.onFailure(", "r.placeId() == Integer.MIN_VALUE)\n\t\t{", "avoidPlace("), "the coach: on the road no place is given up");
		for (String file : new String[]
		{
			"AiDeathMemory.java",
			"AiAfterRes.java"
		})
		{
			final String logic = src.get(file);
			check(!logic.contains("GeoEngine") && !logic.contains("useMagic") && !logic.contains("teleToLocation") && !logic.contains("addItem"), file + ": the logic calls no body of the core");
			check(logic.split("\n", -1).length <= 800, file + ": not longer than 800 lines");
		}
		System.out.println("--- the spoils");
		for (String[] r : RULES)
		{
			final Map<String, String> spoiled = new LinkedHashMap<>(src);
			final String part = body(src.get(r[0]), r[1]);
			spoiled.put(r[0], src.get(r[0]).replace(part, part.replace(r[2], "SPOILED")));
			check(!part.isEmpty() && broken(spoiled).contains(r[3]), "caught without it: " + r[3]);
		}
		final String tick = body(bot, "private void tick()");
		check(!order(tick.replace("_afterRes.tick(p)", "") + "_afterRes.tick(p)", "AiCursed.tick(", "_afterRes.tick(p)", "AiClanLife.tick("), "caught: the recovery after the clan");
	}
}
