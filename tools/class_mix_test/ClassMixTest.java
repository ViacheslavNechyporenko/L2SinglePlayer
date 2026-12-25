package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * ADR-0108 harness (owner quiz 24.12): the callings of the new bots of {@code //aibot roster} and {@code //aibot dynamic} by the shares of the
 * class groups in life.ini Mix* (dwarves 15 %). Checks {@link AiClassMix} on numbers - the table of the groups, the shares, the plan of a batch
 * from an empty and from a skewed world, weights of 0, equal shares, the round for equal ones, the lines of {@code //aibot mix} - and the
 * wiring in AiBotManager by the text of the sources, with spoiled copies that must fail. No game, no database, no KB.
 * <p>
 * Run: {@code tools\class_mix_test\run.ps1}. Argument: the folder with the module sources.
 */
public class ClassMixTest
{
	private static final int ALL = AiCareer.ROSTER.length;
	private static final int[] DEFAULT =
	{
		10, 5, 20, 12, 11, 13, 10, 7, 7, 5
	};

	private static int _ok;
	private static int _bad;

	private static void check(boolean c, String what)
	{
		if (c)
		{
			_ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			_bad++;
			System.out.println("  FAIL " + what);
		}
	}

	public static void main(String[] args)
	{
		try
		{
			groups();
			shares();
			batch();
			prefixes();
			skew();
			zeros();
			ties();
			texts();
			wiring(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			_bad++;
		}
		if (_bad == 0)
		{
			System.out.println("CLASS MIX TEST ALL OK (" + _ok + ")");
			System.exit(0);
		}
		System.out.println("CLASS MIX TEST FAILED: " + _bad + " of " + (_ok + _bad));
		System.exit(1);
	}

	// ---------------------------------------------------------------- helpers

	private static boolean near(double a, double b)
	{
		return Math.abs(a - b) < 1e-9;
	}

	private static double sum(double[] a)
	{
		return Arrays.stream(a).sum();
	}

	/** @return the bots by the index of the roster after the plan */
	private static int[] count(int[] before, int[] plan, int n)
	{
		final int[] counts = before.clone();
		for (int k = 0; k < n; k++)
		{
			counts[AiClassMix.indexOf(plan[k])]++;
		}
		return counts;
	}

	private static int inGroup(int[] counts, String group)
	{
		int n = 0;
		for (int id : AiClassMix.classes(AiLife.MIX_GROUPS.indexOf(group)))
		{
			n += counts[AiClassMix.indexOf(id)];
		}
		return n;
	}

	private static double shareOf(double[] shares, int classId)
	{
		return shares[AiClassMix.indexOf(classId)];
	}

	private static double groupShare(double[] shares, String group)
	{
		double s = 0;
		for (int id : AiClassMix.classes(AiLife.MIX_GROUPS.indexOf(group)))
		{
			s += shareOf(shares, id);
		}
		return s;
	}

	// ---------------------------------------------------------------- the table

	private static void groups()
	{
		final Map<Integer, Integer> seen = new HashMap<>();
		for (int g = 0; g < AiLife.MIX_GROUPS.size(); g++)
		{
			for (int id : AiClassMix.classes(g))
			{
				seen.merge(id, 1, Integer::sum);
				check(AiClassMix.groupOf(id) == g, AiCareer.rosterName(id) + " (" + id + ") is of the group " + AiLife.MIX_GROUPS.get(g));
			}
		}
		boolean once = true;
		for (int id : AiCareer.ROSTER)
		{
			once &= Integer.valueOf(1).equals(seen.get(id));
		}
		check(once, "every profession of the roster is in exactly one group");
		check((seen.size() == ALL) && (ALL == 31), "the groups name the 31 professions of the roster and nothing else (" + seen.size() + ")");
		check((AiClassMix.groupOf(88) == -1) && (AiClassMix.indexOf(88) == -1) && (AiClassMix.groupOf(-1) == -1), "Duelist (88) and -1 are in no group");
		// The groups are the roles of AiCareer: a class added to one table only is caught here.
		final Map<Integer, AiCareer.Role> role = new HashMap<>();
		boolean same = true;
		for (int id : AiCareer.ROSTER)
		{
			final AiCareer.Role r = AiCareer.ROLE_BY_CLASS.get(id);
			final AiCareer.Role known = role.putIfAbsent(AiClassMix.groupOf(id), r);
			same &= (r != null) && ((known == null) || (known == r));
		}
		check(same && (role.values().stream().distinct().count() == 10), "a group is one role of AiCareer.ROLE_BY_CLASS, ten groups - ten roles");
		final int[] copy = AiClassMix.classes(0);
		copy[0] = 0;
		check(AiClassMix.classes(0)[0] == 55, "classes() gives a copy");
	}

	// ---------------------------------------------------------------- the shares

	private static void shares()
	{
		check(Arrays.equals(AiLife.classMix(), DEFAULT), "the default weights of life.ini: " + Arrays.toString(AiLife.classMix()));
		final double[] s = AiClassMix.shares(DEFAULT);
		check((s.length == ALL) && near(sum(s), 1), "31 shares, 1 in all (" + sum(s) + ")");
		check(near(shareOf(s, 55), 0.10) && near(shareOf(s, 57), 0.05), "the dwarves 15 %: Bounty Hunter 10, Warsmith 5");
		for (int id : new int[]
		{
			12, 13, 27, 40
		})
		{
			check(near(shareOf(s, id), 0.05), "a nuker " + AiCareer.rosterName(id) + " 5 %");
		}
		for (int g = 0; g < DEFAULT.length; g++)
		{
			final String group = AiLife.MIX_GROUPS.get(g);
			check(near(groupShare(s, group), DEFAULT[g] / 100.0), group + " " + DEFAULT[g] + " %");
			final double[] in = Arrays.stream(AiClassMix.classes(g)).mapToDouble(id -> shareOf(s, id)).toArray();
			check(near(Arrays.stream(in).min().getAsDouble(), Arrays.stream(in).max().getAsDouble()), group + ": equal inside the group");
		}
		final int[] big = DEFAULT.clone();
		for (int g = 0; g < big.length; g++)
		{
			big[g] *= 50;
		}
		boolean equal = true;
		final double[] b = AiClassMix.shares(big);
		for (int i = 0; i < ALL; i++)
		{
			equal &= near(b[i], s[i]);
		}
		check(equal, "the weights are relative: x50 gives the same shares");
	}

	// ---------------------------------------------------------------- the plan

	private static void batch()
	{
		final double[] s = AiClassMix.shares(DEFAULT);
		final int[] zero = new int[ALL];
		final int[] plan = AiClassMix.plan(zero, s, 100, 0);
		check(plan.length == 100, "a plan of 100 bots");
		check(Arrays.stream(zero).sum() == 0, "the counts given are not changed");
		final int[] c = count(zero, plan, 100);
		boolean close = true;
		for (int i = 0; i < ALL; i++)
		{
			close &= Math.abs(c[i] - (s[i] * 100)) < 1;
		}
		check(close, "100 bots from an empty world: every class nearer than 1 to its share");
		check((c[AiClassMix.indexOf(55)] == 10) && (c[AiClassMix.indexOf(57)] == 5), "...10 Bounty Hunters and 5 Warsmiths");
		check(inGroup(c, "Nukers") == 20, "...20 nukers (" + inGroup(c, "Nukers") + ")");
		check(Arrays.equals(plan, AiClassMix.plan(zero, s, 100, 0)), "the same input - the same plan");
		check((AiClassMix.plan(zero, s, 0, 0).length == 0) && (AiClassMix.plan(zero, s, -3, 0).length == 0), "0 or fewer bots - an empty plan");
		// One by one (dynamic) and in one batch (roster) - the same bots.
		final int[] have = new int[ALL];
		boolean same = true;
		for (int k = 0; k < 100; k++)
		{
			final int id = AiClassMix.next(have, s, 0);
			same &= id == plan[k];
			have[AiClassMix.indexOf(id)]++;
		}
		check(same, "one by one with the counts kept - the same as the batch at once");
		// The error this replaces: the counts of the bots not in the world yet are forgotten - everybody gets one calling.
		check((AiClassMix.next(zero, s, 0) == 55) && (AiClassMix.next(zero, s, 0) == 55), "without the bots on their way every bot would be a Bounty Hunter - they must be in the counts");
	}

	private static void prefixes()
	{
		final double[] s = AiClassMix.shares(DEFAULT);
		final int[] plan = AiClassMix.plan(new int[ALL], s, 1000, 0);
		final int[] c = new int[ALL];
		double worst100 = 0;
		double over = 0;
		double under = 0;
		for (int k = 1; k <= plan.length; k++)
		{
			c[AiClassMix.indexOf(plan[k - 1])]++;
			for (int i = 0; i < ALL; i++)
			{
				final double d = c[i] - (s[i] * k);
				over = Math.max(over, d);
				under = Math.max(under, -d);
				if (k <= 100)
				{
					worst100 = Math.max(worst100, Math.abs(d));
				}
			}
		}
		System.out.println(String.format(java.util.Locale.ROOT, "     prefixes: worst of 1..100 %.3f; of 1..1000 above %.3f, below %.3f", worst100, over, under));
		check(worst100 < 1, "every prefix of 1..100 bots: every class nearer than 1 to its share");
		check((over < 1) && (under < 1.5), "every prefix of 1..1000 bots: never a bot too many, never 1.5 bots short");
		final int dwarves = inGroup(c, "Spoilers") + inGroup(c, "Crafters");
		check(Math.abs(dwarves - 150) <= 1, "1000 bots - 150 dwarves (" + dwarves + ")");
	}

	private static void skew()
	{
		final double[] s = AiClassMix.shares(DEFAULT);
		// The world before ADR-0108: 10 bots of every profession.
		final int[] world = new int[ALL];
		Arrays.fill(world, 10);
		final int[] first = AiClassMix.plan(world, s, 20, 0);
		check(first[0] == 55, "310 bots, 10 of each: the first new bot is a Bounty Hunter (31 wanted, 10 there)");
		final int[] all = count(world, AiClassMix.plan(world, s, 690, 0), 690);
		boolean close = true;
		for (int i = 0; i < ALL; i++)
		{
			close &= Math.abs(all[i] - (s[i] * 1000)) < 1.5;
		}
		check(close, "...and at 1000 bots every class is at its share again");
		// A GM's //aibot add bountyhunter 40: no Bounty Hunter until the world has grown to them.
		final int[] hunters = new int[ALL];
		hunters[AiClassMix.indexOf(55)] = 40;
		check(Arrays.stream(AiClassMix.plan(hunters, s, 300, 0)).noneMatch(id -> id == 55), "40 Bounty Hunters added by the GM: the next 300 bots have none");
		final int[] later = count(hunters, AiClassMix.plan(hunters, s, 460, 0), 460);
		check(Math.abs(later[AiClassMix.indexOf(55)] - 50) <= 1, "...at 500 bots there are 50 again (" + later[AiClassMix.indexOf(55)] + ")");
		// Two batches are one plan: the first is counted in the second.
		final int[] a = AiClassMix.plan(new int[ALL], s, 37, 0);
		final int[] b = AiClassMix.plan(count(new int[ALL], a, 37), s, 63, 0);
		final int[] one = AiClassMix.plan(new int[ALL], s, 100, 0);
		check(Arrays.equals(Arrays.copyOfRange(one, 0, 37), a) && Arrays.equals(Arrays.copyOfRange(one, 37, 100), b), "37 bots, then 63 - the same as 100 at once");
	}

	// ---------------------------------------------------------------- weights of 0, equal shares, the round

	private static void zeros()
	{
		final int[] w = DEFAULT.clone();
		w[0] = 0;
		w[2] = 0;
		final double[] s = AiClassMix.shares(w);
		check(near(sum(s), 1) && (shareOf(s, 55) == 0) && (shareOf(s, 12) == 0), "a weight of 0 is a value: the group's share is 0, the rest makes 1");
		final int[] c = count(new int[ALL], AiClassMix.plan(new int[ALL], s, 500, 7), 500);
		check((inGroup(c, "Spoilers") == 0) && (inGroup(c, "Nukers") == 0), "...and not one new bot of it in 500");
		final int[] full = new int[ALL];
		Arrays.fill(full, 50);
		full[AiClassMix.indexOf(55)] = 0;
		check(Arrays.stream(AiClassMix.plan(full, s, 500, 0)).noneMatch(id -> id == 55), "...not even when the world has none and the others are many");
		final int[] only = new int[10];
		only[1] = 3;
		check(Arrays.stream(AiClassMix.plan(new int[ALL], AiClassMix.shares(only), 20, 0)).allMatch(id -> id == 57), "one weight only: every bot of that group");
		final double[] even = AiClassMix.shares(new int[10]);
		boolean equal = near(sum(even), 1);
		for (double e : even)
		{
			equal &= near(e, 1.0 / 31);
		}
		check(equal, "every weight 0: the 31 professions equally");
		check(Arrays.equals(AiClassMix.plan(new int[ALL], even, 31, 0), AiCareer.ROSTER), "...the round of the roster, as before ADR-0108");
		check(near(sum(AiClassMix.shares(new int[]
		{
			-5, 5, 0, 0, 0, 0, 0, 0, 0, 0
		})), 1) && (shareOf(AiClassMix.shares(new int[]
		{
			-5, 5, 0, 0, 0, 0, 0, 0, 0, 0
		}), 55) == 0), "a negative weight counts as 0");
	}

	private static void ties()
	{
		final double[] even = AiClassMix.shares(new int[10]);
		for (int start : new int[]
		{
			0, 7, 30, 31, 62 + 5
		})
		{
			final int[] plan = AiClassMix.plan(new int[ALL], even, 62, start);
			boolean round = true;
			for (int k = 0; k < 62; k++)
			{
				round &= plan[k] == AiCareer.ROSTER[(start + k) % 31];
			}
			check(round, "equal shares from the index " + start + ": twice round the roster in its order");
		}
		// The defaults: the second bot is one of five with 5 % - the round decides which.
		final double[] s = AiClassMix.shares(DEFAULT);
		final int[] one = new int[ALL];
		one[AiClassMix.indexOf(55)] = 1;
		check(AiClassMix.next(one, s, 0) == 12, "the second bot, the round at 0: Sorcerer (the first 5 % of the roster)");
		check(AiClassMix.next(one, s, AiClassMix.indexOf(13)) == 13, "...the round at Necromancer: Necromancer");
		check(AiClassMix.next(one, s, AiClassMix.indexOf(57) + 1) == 12, "...the round after the last of them: from the start again");
		// Any weights and worlds: a plan is always complete, never of a group with the weight 0, the same twice.
		final Random r = new Random(106);
		String wrong = null;
		for (int t = 0; (t < 300) && (wrong == null); t++)
		{
			final int[] w = new int[10];
			for (int g = 0; g < w.length; g++)
			{
				w[g] = r.nextInt(3) == 0 ? 0 : r.nextInt(1001);
			}
			final int[] world = new int[ALL];
			for (int i = 0; i < ALL; i++)
			{
				world[i] = r.nextInt(40);
			}
			final double[] shares = AiClassMix.shares(w);
			final int start = r.nextInt(100);
			final int[] plan = AiClassMix.plan(world, shares, 60, start);
			if (!near(sum(shares), 1) || (plan.length != 60) || !Arrays.equals(plan, AiClassMix.plan(world, shares, 60, start)))
			{
				wrong = "weights " + Arrays.toString(w);
			}
			for (int id : plan)
			{
				if ((AiClassMix.indexOf(id) < 0) || (shareOf(shares, id) <= 0))
				{
					wrong = "class " + id + " of the weights " + Arrays.toString(w);
				}
			}
		}
		check(wrong == null, "300 random settings and worlds: a full plan, only of groups with a weight, the same twice" + (wrong == null ? "" : " - " + wrong));
	}

	// ---------------------------------------------------------------- //aibot mix

	private static void texts()
	{
		final int[] c = count(new int[ALL], AiClassMix.plan(new int[ALL], AiClassMix.shares(DEFAULT), 100, 0), 100);
		final List<String> lines = AiClassMix.lines(DEFAULT, c, 3, 2);
		boolean ascii = true;
		for (String line : lines)
		{
			System.out.println("     " + line);
			ascii &= line.chars().allMatch(ch -> (ch >= 32) && (ch < 127));
		}
		check(ascii && (lines.size() == 11), "a head and ten groups, English ASCII");
		check(lines.get(0).contains("100 bot(s) counted, 3 of them on the way; 2 without a calling left out"), "the head: the bots, the ones on their way, the ones without a calling");
		check(lines.get(1).equals("Spoilers: 10.0 % by the setting, now 10 bot(s) = 10.0 %"), "the line of a group: " + lines.get(1));
		final List<String> empty = AiClassMix.lines(new int[10], new int[ALL], 0, 0);
		check(empty.get(0).contains("every weight is 0 - all professions equally") && empty.get(1).equals("Spoilers: 3.2 % by the setting, now 0 bot(s)"), "an empty world and weights of 0: no division by zero, the head says so");
	}

	// ---------------------------------------------------------------- the wiring by the text of the sources

	private static String read(Path src, String file) throws Exception
	{
		return new String(Files.readAllBytes(src.resolve(file)), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** @return the body of the method that starts with {@code signature} up to the first line "\t}" after it, or "" */
	private static String method(String src, String signature)
	{
		final int start = src.indexOf(signature);
		final int end = start < 0 ? -1 : src.indexOf("\n\t}\n", start);
		return end < 0 ? "" : src.substring(start, end);
	}

	/** @return the names of the rules these sources break */
	private static List<String> fails(String mgr, String dyn, String mix)
	{
		final List<String> f = new ArrayList<>();
		final String roster = method(mgr, "public void roster(int count, Player gm)");
		if (!roster.contains("synchronized (_mixLock)") || !roster.contains("AiClassMix.plan(callings(), AiClassMix.shares(AiLife.classMix()), count, 0)") || !roster.contains("newBotOf(targets[i], 2000L * i, gm);"))
		{
			f.add("roster");
		}
		final String one = method(mgr, "private void newBotByMix(int index)");
		if (!one.contains("synchronized (_mixLock)") || !one.contains("AiClassMix.next(callings(), AiClassMix.shares(AiLife.classMix()), index)"))
		{
			f.add("one");
		}
		if (!method(mgr, "private void dynamicStep(AiDynamic plan)").contains("newBotByMix(index);"))
		{
			f.add("dynamic");
		}
		final String add = method(mgr, "public void addOfClass(int target, int count, Player gm)");
		if (!add.contains("newBotOf(target, 2000L * i, gm);") || add.contains("AiClassMix"))
		{
			f.add("add");
		}
		final String make = method(mgr, "private void newBotOf(int target, long delayMs, Player gm)");
		final int before = make.indexOf("coming(target, null, 1);");
		final int task = make.indexOf("ThreadPool.schedule(");
		final int last = make.indexOf("finally");
		if ((before < 0) || (task < before) || (last < task) || (make.indexOf("coming(target, name, -1);") < last) || !make.contains("if (task == null)"))
		{
			f.add("coming");
		}
		final String census = method(mgr, "private int[] callings()");
		final String mixed = method(mgr, "private boolean mixed(AiBot bot)");
		if (!census.contains("_coming.clone()") || !census.contains("bot.getCareer().targetClass()") || !census.contains("mixed(bot)"))
		{
			f.add("census");
		}
		if (mixed.contains("AiCompanion") || !mixed.contains("!AiCraftLab.isLab(name)") || !mixed.contains("!AiQuestLab.is(name)") || !mixed.contains("!_comingNames.contains("))
		{
			f.add("left out");
		}
		if (!mgr.contains("case \"mix\":") || !mgr.contains("| roster [n] | mix |") || !mgr.contains("\t * //aibot mix ") || mgr.contains("round robin over"))
		{
			f.add("command");
		}
		if (!dyn.contains("static final int FORMAT = 1;") || !dyn.contains("root.put(\"nextRoster\", (double) nextRoster);") || !dyn.contains("nextRoster = (index + 1) % rosterSize;") || dyn.contains("AiClassMix"))
		{
			f.add("format");
		}
		if (mix.replace("package org.l2jmobius.gameserver.aibots;", "").contains("org.l2jmobius.") || mix.contains("Player ") || mix.contains("World."))
		{
			f.add("logic");
		}
		return f;
	}

	private static void wiring(Path src) throws Exception
	{
		final String mgr = read(src, "AiBotManager.java");
		final String dyn = read(src, "AiDynamic.java");
		final String mix = read(src, "AiClassMix.java");
		final List<String> f = fails(mgr, dyn, mix);
		check(f.isEmpty(), "the wiring: roster and dynamic by the shares, add as the GM says, the bots on their way, the census, the command, the format of dynamic.json, no core in AiClassMix" + (f.isEmpty() ? "" : " - broken: " + f));
		spoil("roster round robin again", fails(mgr.replace("newBotOf(targets[i], 2000L * i, gm);", "newBotOf(AiCareer.ROSTER[i % AiCareer.ROSTER.length], 2000L * i, gm);"), dyn, mix), "roster");
		spoil("roster without the lock", fails(mgr.replace("\t\tsynchronized (_mixLock)\n\t\t{\n\t\t\tfinal int[] targets", "\t\t{\n\t\t\tfinal int[] targets"), dyn, mix), "roster");
		spoil("dynamic by the round again", fails(mgr.replace("newBotByMix(index);", "newBotOf(AiCareer.ROSTER[index], 0, null);"), dyn, mix), "dynamic");
		spoil("add takes another calling", fails(mgr.replace("newBotOf(target, 2000L * i, gm);", "newBotOf(AiClassMix.next(callings(), AiClassMix.shares(AiLife.classMix()), i), 2000L * i, gm);"), dyn, mix), "add");
		spoil("the bots on their way are not counted", fails(mgr.replace("coming(target, null, 1);", ""), dyn, mix), "coming");
		spoil("a refused bot stays on its way", fails(mgr.replace("coming(target, name, -1);", ""), dyn, mix), "coming");
		spoil("the census forgets the bots on their way", fails(mgr.replace("_coming.clone()", "new int[AiCareer.ROSTER.length]"), dyn, mix), "census");
		spoil("a lab bot in the census", fails(mgr.replace("return !AiCraftLab.isLab(name) && !AiQuestLab.is(name)", "return !AiQuestLab.is(name)"), dyn, mix), "left out");
		spoil("the companion cut out by her name", fails(mgr.replace("return !AiCraftLab.isLab(name) && !AiQuestLab.is(name)", "return !AiCompanion.is(name) && !AiCraftLab.isLab(name) && !AiQuestLab.is(name)"), dyn, mix), "left out");
		spoil("another format of dynamic.json", fails(mgr, dyn.replace("FORMAT = 1;", "FORMAT = 2;"), mix), "format");
	}

	private static void spoil(String what, List<String> fails, String want)
	{
		check(fails.contains(want), "spoiled copy (" + what + ") is caught by the rule '" + want + "' " + fails);
	}
}
