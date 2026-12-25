package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.l2jmobius.gameserver.aibots.AiHuntPick.Access;
import org.l2jmobius.gameserver.aibots.AiHuntPick.Habit;
import org.l2jmobius.gameserver.aibots.AiHuntPick.Held;
import org.l2jmobius.gameserver.aibots.AiHuntPick.Hold;
import org.l2jmobius.gameserver.aibots.AiHuntPick.Mob;

/**
 * ADR-0108 harness (owner quiz 24.12). The choice of a monster by a bot hunting alone (AiHuntPick): the free ones first, different bots -
 * different monsters, a taken one only when no free one can be reached, the brazen and the helpers, "others finish it first" for a melee
 * bot, the claims and the kept choice on their own clock, the shares of the habits over random characters. The strength of a party (AiHunt:
 * partyWork, partySizeBonus, partyAverage, partyZoneFloor). The wiring by the text of the sources and spoiled rules / copies the checks must
 * catch. No game, no database, no KB. Argument: the folder of the module's sources.
 */
public class HuntPickTest
{
	private static final Habit CALM = new Habit(false, false, 1);
	private static final Habit BRAZEN = new Habit(true, false, 1);
	private static final Habit HELPER = new Habit(false, true, 1);
	/** A monster the three habits above (the seed 1) are not drawn to, and one they are. */
	private static final int PLAIN = first(false);
	private static final int DRAWN = first(true);
	private static final String[] RACES =
	{
		"HUMAN",
		"ELF",
		"DARK_ELF",
		"ORC",
		"DWARF"
	};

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
			party();
			access();
			round3();
			choice();
			spread();
			habits();
			claims();
			hold();
			wiring(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			check(false, "an exception: " + t);
		}
		System.out.println(bad == 0 ? "HUNT PICK TEST ALL OK (" + ok + ")" : "HUNT PICK TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- the strength of a party

	private static int[] of(int... values)
	{
		return values;
	}

	private static void party()
	{
		System.out.println("--- the strength of a party");
		boolean bonus = true;
		final int[] expected = of(0, 0, 0, 2, 2, 3, 3, 4, 4, 4, 4, 4);
		for (int size = 0; size < expected.length; size++)
		{
			bonus &= AiHunt.partySizeBonus(size) == expected[size];
		}
		check(bonus, "the quiz: 1-2 members - no bonus, 3-4 +2, 5-6 +3, 7-9 +4 (more - the same)");
		check((AiHunt.PARTY_BELOW_MAX == 3) && (AiHunt.PARTY_ABOVE_MAX == 4), "the quiz: not below the senior member - 3; not above him + 4");
		check((AiHunt.partyAverage(of(1, 2)) == 2) && (AiHunt.partyAverage(of(1, 1, 2)) == 1) && (AiHunt.partyAverage(of()) == 0), "the average to the nearest whole one, 0 for none");
		final int[] seven = of(31, 31, 29, 28, 27, 26, 26);
		final int[] dressed = new int[7];
		check(AiHunt.partyWork(seven, dressed, 0, 0) == 32, "the party of the owner's report, 31 31 29 28 27 26 26 - works at 32 (stood on 23-27)");
		check(AiHunt.partyWork(seven, of(0, 0, 0, 0, 0, 0, 7), 0, 0) == 31, "one of the seven with gear 7 behind - 31, one level off (the worst one's 7 gave 24-25)");
		check(AiHunt.partyWork(seven, of(3, 3, 3, 3, 3, 3, 3), 0, 0) == 29, "everybody 3 behind - 29");
		check(AiHunt.partyWork(of(30, 30), of(0, 0), 0, 0) == 30, "two of 30 - 30, no bonus");
		check(AiHunt.partyWork(of(30, 30, 30), of(0, 0, 0), 0, 0) == 32, "three of 30 - 32");
		check(AiHunt.partyWork(of(40, 25, 25), of(9, 9, 9), -2, 9) == 37, "a 40 with two of 25, every penalty - 37: never below the senior - 3");
		check(AiHunt.partyWork(of(40, 40, 40, 40, 40, 40, 40), new int[7], 2, 0) == 44, "seven of 40, a BOLD leader - 44: never above the senior + 4");
		check(AiHunt.partyWork(of(1, 1, 1), of(5, 5, 5), -2, 9) == 1, "newbies - 1, never less");
		check(AiHunt.partyWork(of(30, 30, 30), of(0, 0, 0), 0, 1) == 31, "the leader's personal penalty of 1 - 31");
		check((AiHunt.partyZoneFloor(31) == 26) && (AiHunt.partyZoneFloor(4) == 1), "the median of the zone - the senior's level - 5 at least");
		check(AiHunt.capLevel(26, seven, true) == 32, "the cap of the targets counts from the same strength (32), whoever leads");
		check(AiHunt.capLevel(26, seven, false) == 26, "not leading - its own level");
	}

	// ---------------------------------------------------------------- may it be taken

	private static void access()
	{
		System.out.println("--- whose the monster is");
		boolean open = true;
		boolean closed = true;
		for (Habit h : List.of(CALM, BRAZEN, HELPER))
		{
			for (double hp : new double[]
			{
				1,
				0.1
			})
			{
				for (double dist : new double[]
				{
					50,
					3000
				})
				{
					open &= (access(Held.FREE, h, hp, dist, false, PLAIN) == Access.OPEN) && (access(Held.MINE, h, hp, dist, false, PLAIN) == Access.OPEN);
					closed &= (access(Held.CLOSED, h, hp, dist, false, DRAWN) == Access.NO) && (access(Held.CLOSED, h, hp, dist, true, DRAWN) == Access.NO);
				}
			}
		}
		check(open, "a free one and one on the bot - open for everybody, any HP and distance");
		check(closed, "a lab bot's, a mate's way (CLOSED) - nobody, not the brazen and not the drawn either");
		check((PLAIN > 0) && (DRAWN > 0) && !AiHuntPick.drawn(1, PLAIN) && AiHuntPick.drawn(1, DRAWN), "the harness has a monster the bot is drawn to and one it is not");
		check(access(Held.BOT, CALM, 1, 500, false, PLAIN) == Access.LAST, "a strange bot's one - the last resort");
		check(access(Held.BOT, CALM, 1, 500, false, DRAWN) == Access.OPEN, "a strange bot's one an ordinary bot is drawn to - like a free one");
		check(access(Held.BOT, HELPER, 1, 500, false, PLAIN) == Access.LAST, "a helper - a strange bot's one is the last resort too");
		check(access(Held.BOT, BRAZEN, 1, 500, false, PLAIN) == Access.OPEN, "the brazen one - a strange bot's one like a free one");
		check((access(Held.PLAYER, BRAZEN, 1, 500, false, PLAIN) == Access.OPEN) && (access(Held.PLAYER, BRAZEN, 1, 500, false, DRAWN) == Access.OPEN), "the brazen one - a living player's one too");
		check((access(Held.PLAYER, CALM, 1, 500, false, DRAWN) == Access.NO) && (access(Held.PLAYER, HELPER, 1, 500, true, DRAWN) == Access.NO), "the others - never a living player's one, drawn or not");
		check(access(Held.MATE, HELPER, 1, 500, false, PLAIN) == Access.OPEN, "a helper assists its own side");
		check((access(Held.MATE, CALM, 1, 500, false, DRAWN) == Access.NO) && (access(Held.MATE, BRAZEN, 1, 500, false, DRAWN) == Access.NO), "the others leave a mate his monster");
		check(AiHuntPick.late(0.39, 301, false) && !AiHuntPick.late(0.40, 301, false) && !AiHuntPick.late(0.39, 300, false) && !AiHuntPick.late(0.01, 3000, true), "late: melee, HP below 40 %, farther than 300");
		check((access(Held.BOT, BRAZEN, 0.3, 800, false, DRAWN) == Access.NO) && (access(Held.BOT, CALM, 0.3, 800, false, DRAWN) == Access.NO) && (access(Held.PLAYER, BRAZEN, 0.3, 800, false, DRAWN) == Access.NO), "a melee bot, even a brazen one, does not run to a stranger's one others finish first");
		check((access(Held.BOT, BRAZEN, 0.3, 800, true, PLAIN) == Access.OPEN) && (access(Held.PLAYER, BRAZEN, 0.3, 800, true, PLAIN) == Access.OPEN), "a ranged brazen one shoots it");
		check(access(Held.BOT, BRAZEN, 0.3, 200, false, PLAIN) == Access.OPEN, "200 away - it is in time");
		check(access(Held.MATE, HELPER, 0.3, 800, false, PLAIN) == Access.OPEN, "a melee helper helps with a dying monster far away too (round 3: \"late\" is about strangers)");
	}

	private static Access access(Held held, Habit habit, double hp, double dist, boolean ranged, int mobId)
	{
		return AiHuntPick.access(held, habit, hp, dist, ranged, mobId);
	}

	/** The first monster id (from 1) the bot of the seed 1 is drawn to / is not drawn to. */
	private static int first(boolean drawn)
	{
		for (int id = 1; id < 10_000; id++)
		{
			if (AiHuntPick.drawn(1, id) == drawn)
			{
				return id;
			}
		}
		return 0;
	}

	private static void round3()
	{
		System.out.println("--- round 3: drawn to a taken one, the strike at the upstart");
		check((AiHuntPick.DRAWN_CHANCE == 0.25) && (AiHuntPick.STRIKE_CHANCE == 0.15), "the shares of the quiz: 25 % and 15 %");
		final Random rnd = new Random(2412);
		int drawn = 0;
		boolean stable = true;
		final int pairs = 20_000;
		for (int i = 0; i < pairs; i++)
		{
			final long seed = AiHuntPick.habit(name(rnd), traits(0.5, 0.5, 0.5)).seed();
			final int mob = 268_435_456 + rnd.nextInt(100_000);
			final boolean d = AiHuntPick.drawn(seed, mob);
			drawn += d ? 1 : 0;
			for (int again = 0; again < 5; again++)
			{
				stable &= AiHuntPick.drawn(seed, mob) == d;
			}
		}
		check(stable, "the same bot and monster - the same answer on every call of the socket");
		check(Math.abs((drawn / (double) pairs) - AiHuntPick.DRAWN_CHANCE) < 0.02, "about a quarter of the pairs (" + drawn + " of " + pairs + ")");
		int one = 0;
		int near = 0;
		for (int mob = 1; mob <= 4000; mob++)
		{
			final boolean d = AiHuntPick.drawn(1, mob);
			one += d ? 1 : 0;
			near += d && (AiHuntPick.spread(1, mob) < 1) ? 1 : 0;
		}
		check(Math.abs((one / 4000.0) - AiHuntPick.DRAWN_CHANCE) < 0.04, "one bot - a quarter of the monsters, not all or none (" + one + " of 4000)");
		check(Math.abs((near / (double) one) - 0.5) < 0.08, "the draw does not follow the bot's eye for the distance (" + near + " of " + one + " look nearer)");
		check(AiHuntPick.strikes(BRAZEN, true, 40, 40, 0.149) && AiHuntPick.strikes(BRAZEN, true, 40, 12, 0), "a brazen bot, a loner not stronger, the draw below 15 % - strikes");
		check(!AiHuntPick.strikes(BRAZEN, true, 40, 40, 0.15), "the draw of 15 % and more - goes for the monster");
		check(!AiHuntPick.strikes(CALM, true, 40, 40, 0) && !AiHuntPick.strikes(HELPER, true, 40, 40, 0), "not brazen - never");
		check(!AiHuntPick.strikes(BRAZEN, false, 40, 40, 0), "he is in a party - never");
		check(!AiHuntPick.strikes(BRAZEN, true, 40, 41, 0), "a level stronger - never");
	}

	// ---------------------------------------------------------------- the choice

	private static Mob mob(int id, double weight, boolean high, Access access)
	{
		return new Mob(id, weight, high, access);
	}

	private static int chosen(List<Mob> mobs, Set<Integer> blocked, double roll)
	{
		final Mob m = AiHuntPick.choose(mobs, id -> !blocked.contains(id), roll);
		return m == null ? 0 : m.id();
	}

	private static void choice()
	{
		System.out.println("--- the choice");
		final List<Mob> mixed = List.of(mob(1, 100, true, Access.LAST), mob(2, 3000, true, Access.OPEN), mob(3, 50, false, Access.OPEN), mob(4, 10, false, Access.LAST), mob(5, 1, true, Access.NO));
		boolean freeFirst = true;
		for (double roll = 0; roll < 1; roll += 0.05)
		{
			freeFirst &= chosen(mixed, Set.of(), roll) == 2;
		}
		check(freeFirst, "a free one 3000 away before a taken one at 100 and before a lower free one, whatever the roll");
		check(chosen(mixed, Set.of(2), 0) == 3, "no way to it - the lower free one, still before the taken ones");
		check(chosen(mixed, Set.of(2, 3), 0) == 1, "no free one can be reached - the taken one");
		check(chosen(mixed, Set.of(1, 2, 3), 0) == 4, "then the taken lower one");
		check(chosen(mixed, Set.of(1, 2, 3, 4), 0) == 0, "never the closed one");
		check(chosen(List.of(), Set.of(), 0.5) == 0, "no candidates - none");
		final List<Mob> near = List.of(mob(1, 600, true, Access.OPEN), mob(2, 700, true, Access.OPEN), mob(3, 900, true, Access.OPEN), mob(4, 950, true, Access.OPEN), mob(5, 1200, true, Access.OPEN));
		final int[] hits = new int[6];
		for (int i = 0; i < 1000; i++)
		{
			hits[chosen(near, Set.of(), i / 1000.0)]++;
		}
		check((Math.abs(hits[1] - 600) <= 2) && (Math.abs(hits[2] - 250) <= 2) && (Math.abs(hits[3] - 150) <= 2) && (hits[4] == 0) && (hits[5] == 0), "among the three best - 60 / 25 / 15 % (" + Arrays.toString(hits) + ")");
		final List<Mob> apart = List.of(mob(1, 100, true, Access.OPEN), mob(2, 700, true, Access.OPEN));
		check((chosen(apart, Set.of(), 0) == 1) && (chosen(apart, Set.of(), 0.999) == 1), "the second one 600 worse - not in the draw: always the near one");
		check((AiHuntPick.rank(1, 0.99) == 0) && (AiHuntPick.rank(2, 0) == 0) && (AiHuntPick.rank(2, 0.99) == 1) && (AiHuntPick.rank(3, 1.0) == 2), "the roll never leaves the list");
		// The way checks are dear: at most 5 + 5, whatever the number of the candidates.
		final List<Mob> many = new ArrayList<>();
		for (int i = 0; i < 300; i++)
		{
			many.add(mob(i + 1, i, (i % 2) == 0, (i % 3) == 0 ? Access.LAST : Access.OPEN));
		}
		final int[] asked = new int[1];
		final Mob none = AiHuntPick.choose(many, id ->
		{
			asked[0]++;
			return false;
		}, 0.5);
		check((none == null) && (asked[0] == 10), "300 candidates, none can be reached - 10 way checks (" + asked[0] + ")");
		asked[0] = 0;
		AiHuntPick.choose(many, id ->
		{
			asked[0]++;
			return true;
		}, 0.5);
		check(asked[0] <= 3, "300 candidates, all can be reached - 3 way checks at most (" + asked[0] + ")");
	}

	// ---------------------------------------------------------------- different bots - different monsters

	/** 100 bots at one place, ten free monsters 600-1050 away. @return object id -> how many bots chose it */
	private static Map<Integer, Integer> crowd(boolean spoiled)
	{
		final Random rnd = new Random(106);
		final Map<Integer, Integer> out = new HashMap<>();
		for (int bot = 0; bot < 100; bot++)
		{
			final Habit h = AiHuntPick.habit(name(rnd), traits(0.5, 0.5, 0.5));
			final List<Mob> mobs = new ArrayList<>();
			for (int i = 0; i < 10; i++)
			{
				final int id = 268_480_000 + (i * 37);
				final double dist = 600 + (i * 50);
				mobs.add(mob(id, spoiled ? dist : AiHuntPick.weight(dist, 0, h.seed(), id), true, Access.OPEN));
			}
			final Mob m = AiHuntPick.choose(mobs, id -> true, spoiled ? 0 : rnd.nextDouble());
			out.merge(m.id(), 1, Integer::sum);
		}
		return out;
	}

	private static int most(Map<Integer, Integer> counts)
	{
		return counts.values().stream().mapToInt(Integer::intValue).max().orElse(0);
	}

	private static void spread()
	{
		System.out.println("--- different bots - different monsters");
		double min = 2;
		double max = 0;
		double sum = 0;
		for (int i = 0; i < 10_000; i++)
		{
			final double s = AiHuntPick.spread(i * 7919L, 268_435_456 + (i % 97));
			min = Math.min(min, s);
			max = Math.max(max, s);
			sum += s;
		}
		check((min >= AiHuntPick.SPREAD_MIN) && (max <= AiHuntPick.SPREAD_MAX) && (min < 0.76) && (max > 1.24) && (Math.abs((sum / 10_000) - 1) < 0.02), "the bot's own factor on a distance: 0.75..1.25, 1 on the average");
		check(AiHuntPick.spread(42, 7) == AiHuntPick.spread(42, 7), "the same bot and monster - the same factor (the choice does not jump)");
		check(AiHuntPick.weight(1000, -400, 42, 7) == ((1000 * AiHuntPick.spread(42, 7)) - 400), "the weight - the distance by the bot's eye and the bonuses");
		final Map<Integer, Integer> own = crowd(false);
		check((most(own) <= 40) && (own.size() >= 5), "100 bots, 10 free monsters near: no monster gets more than 40 bots, 5 or more are chosen (" + own.values() + ")");
		final Map<Integer, Integer> nearest = crowd(true);
		check(!((most(nearest) <= 40) && (nearest.size() >= 5)), "spoiled (always the nearest): " + nearest.values() + " - the check above would fail");
		// With the claims: ten bots one after another, ten monsters - ten different ones.
		AiHuntPick.forget();
		final Random rnd = new Random(7);
		final Set<Integer> taken = new HashSet<>();
		for (int bot = 0; bot < 10; bot++)
		{
			final String who = "bot" + bot;
			final Habit h = AiHuntPick.habit(name(rnd), traits(0.5, 0.5, 0.5));
			final List<Mob> mobs = new ArrayList<>();
			for (int id = 1; id <= 10; id++)
			{
				final Held held = AiHuntPick.holder(id, who, 1000) == null ? Held.FREE : Held.BOT;
				mobs.add(mob(id, AiHuntPick.weight(600 + (id * 50), 0, h.seed(), id), true, held == Held.FREE ? Access.OPEN : Access.LAST)); // Nobody is drawn here: the claims alone.
			}
			final Mob m = AiHuntPick.choose(mobs, id -> true, rnd.nextDouble());
			AiHuntPick.claim(m.id(), who, 1000);
			taken.add(m.id());
		}
		check(taken.size() == 10, "ten bots one after another with the claims - ten different monsters");
		AiHuntPick.forget();
	}

	// ---------------------------------------------------------------- the habits

	private static AiPersona.Traits traits(double aggression, double honor, double sociability)
	{
		return new AiPersona.Traits(aggression, 0.5, sociability, 0.5, honor, 0.5, 0);
	}

	private static String name(Random rnd)
	{
		final StringBuilder sb = new StringBuilder();
		for (int i = 0; i < 7; i++)
		{
			sb.append((char) ((i == 0 ? 'A' : 'a') + rnd.nextInt(26)));
		}
		return sb.toString();
	}

	private static void habits()
	{
		System.out.println("--- the habits");
		check(AiHuntPick.habit("Aaa", traits(AiHuntPick.BRAZEN_AGGRESSION, AiHuntPick.BRAZEN_HONOR, 0.3)).brazen(), "aggressive and without honour - brazen");
		check(!AiHuntPick.habit("Aaa", traits(0.9, 0.41, 0.3)).brazen() && !AiHuntPick.habit("Aaa", traits(0.57, 0.1, 0.3)).brazen(), "aggressive with honour, or calm - not");
		check(AiHuntPick.habit("Aaa", traits(0.3, 0.7, 0.60)).helper() && !AiHuntPick.habit("Aaa", traits(0.3, 0.7, 0.59)).helper(), "sociable - a helper");
		check(AiHuntPick.habit("Aaa", traits(0.3, 0.7, 0.5)).seed() != AiHuntPick.habit("Bbb", traits(0.3, 0.7, 0.5)).seed(), "another name - another seed");
		final Random rnd = new Random(24_12);
		int brazen = 0;
		int helpers = 0;
		final int all = 1000;
		for (int i = 0; i < all; i++)
		{
			final String name = name(rnd);
			final Habit h = AiHuntPick.habit(name, AiPersona.roll(name, RACES[i % RACES.length]));
			brazen += h.brazen() ? 1 : 0;
			helpers += h.helper() ? 1 : 0;
		}
		// The quiz: 10-15 % and about a third; the bounds leave one percent for the chance of 1 000 rolls.
		check((brazen >= (all * 9 / 100)) && (brazen <= (all * 16 / 100)), "1000 random characters: the brazen 10-15 % (" + brazen + ")");
		check((helpers >= (all * 26 / 100)) && (helpers <= (all * 38 / 100)), "1000 random characters: about a third are helpers (" + helpers + ")");
	}

	// ---------------------------------------------------------------- the claims

	private static void claims()
	{
		System.out.println("--- the claims");
		AiHuntPick.forget();
		final long t = 1_000_000;
		check((AiHuntPick.CLAIM_MS >= 20_000) && (AiHuntPick.CLAIM_MS <= 30_000), "a claim lives 20-30 s");
		check(AiHuntPick.claim(1, "A", t), "A runs to the monster - its claim");
		check("A".equals(AiHuntPick.holder(1, "B", t + 1000)) && (AiHuntPick.holder(1, "A", t + 1000) == null), "B sees A there, for A it is its own");
		check(!AiHuntPick.claim(1, "B", t + 1000) && "A".equals(AiHuntPick.holder(1, "B", t + 1000)), "B's claim is refused, A's one stays");
		check(AiHuntPick.claim(1, "A", t + 20_000) && "A".equals(AiHuntPick.holder(1, "B", t + 40_000)), "A renews it - alive 40 s after the first one");
		check(AiHuntPick.holder(1, "B", t + 20_000 + AiHuntPick.CLAIM_MS) == null, "not renewed - over");
		check(AiHuntPick.claims() == 0, "a dead claim is removed by whoever meets it");
		AiHuntPick.claim(2, "A", t + 50_000);
		AiHuntPick.release(2, "B");
		check("A".equals(AiHuntPick.holder(2, "B", t + 50_000)), "B cannot release A's claim");
		AiHuntPick.release(2, "A");
		check((AiHuntPick.holder(2, "B", t + 50_000) == null) && (AiHuntPick.claims() == 0), "A releases its own");
		check(AiHuntPick.claim(3, "A", t + 60_000) && AiHuntPick.claim(3, "B", t + 60_000 + AiHuntPick.CLAIM_MS), "A's one ran out - B takes the monster");
		AiHuntPick.forget();
		for (int i = 0; i < 500; i++)
		{
			AiHuntPick.claim(i, "bot" + i, t);
		}
		final int before = AiHuntPick.claims();
		AiHuntPick.claim(9999, "late", t + (2 * AiHuntPick.CLAIM_MS));
		check((before == 500) && (AiHuntPick.claims() == 1), "500 forgotten claims are gone with the next one after their time - nothing leaks");
		AiHuntPick.forget();
	}

	// ---------------------------------------------------------------- the kept choice

	private static void hold()
	{
		System.out.println("--- the kept choice");
		final long t = 1_000_000;
		final Hold h = new Hold(false, 2000, t);
		check(!h.over(t + AiHuntPick.CLAIM_MS - 1) && h.over(t + AiHuntPick.CLAIM_MS), "kept as long as its claim");
		h.renew(t + 20_000);
		check(!h.over(t + 40_000), "renewed - kept on: the bot does not choose again");
		check(!h.lost(Access.OPEN) && h.lost(Access.LAST) && h.lost(Access.NO), "a free one that somebody else has now - let go");
		final Hold last = new Hold(true, 500, t);
		check(!last.lost(Access.LAST) && last.lost(Access.NO), "taken as the last resort - somebody on it is no news; a living player - let go");
		h.mine();
		check(h.isMine() && !h.lost(Access.LAST) && !h.lost(Access.NO), "it fights the bot already - finished whatever happens");
		check(!h.isSeen(), "not seen close yet - the autoplay is not given it");
		h.see();
		check(h.isSeen(), "seen - it is");
		// Progress, every 3 s like the hunt tick.
		final Hold walk = new Hold(false, 4000, t);
		boolean stalled = false;
		long now = t;
		for (int i = 1; i <= 12; i++)
		{
			now += 3000;
			stalled |= walk.stalled(4000 - (i * 300), false, now);
		}
		check(!stalled, "36 s of a long walk with progress - goes on");
		int ticks = 0;
		while (!walk.stalled(400, false, now += 3000) && (ticks < 100))
		{
			ticks++;
		}
		check((ticks >= 5) && (ticks <= 8), "no nearer for 20 s - given up (after " + (ticks + 1) + " ticks of 3 s)");
		final Hold fight = new Hold(false, 100, t);
		boolean dropped = false;
		for (int i = 1; i <= 100; i++)
		{
			dropped |= fight.stalled(100, true, t + (i * 3000L));
		}
		check(!dropped, "5 minutes of a fight at one place - not given up");
		final Hold rest = new Hold(false, 1000, t);
		check(!rest.stalled(1000, false, t + 3000) && !rest.stalled(1000, false, t + 60_000), "a pause (another fight, a rest) is no time without progress");
	}

	// ---------------------------------------------------------------- the wiring by the text

	private static String body(String source, String head)
	{
		final int from = source.indexOf(head);
		if (from < 0)
		{
			return "";
		}
		final int to = source.indexOf("\n\t}\n", from);
		return to < 0 ? "" : source.substring(from, to);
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

	private static int count(String text, String what)
	{
		return text.split(java.util.regex.Pattern.quote(what), -1).length - 1;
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

	private static List<String> broken(String hunt)
	{
		final List<String> out = new ArrayList<>();
		final String socket = body(hunt, "Creature autoPlayTarget(Player me, Creature core)");
		rule(out, "socket: the order of the rules", ordered(socket, "me.isCursedWeaponEquipped()", "_reflex.sweeping()", "assistPick(me, core)", "pressing(me)", "lootWaiting()", "humanPick(me))", "picked = ownPick(me, picked);", "AiPull.crewCrowded(_bot, me, pm)", "petFirst(me, fatFirst(me, picked))", "pressTarget("));
		rule(out, "socket: only while the bot hunts its zone", socket.contains("(System.currentTimeMillis() - _huntAt) < HUNT_FRESH_MS"));
		final String own = body(hunt, "private Creature ownPick(Player me, Creature picked)") + body(hunt, "private Pick keptPick(Player player, long now)") + body(hunt, "private AiHuntPick.Held held(Monster m, Player me)") + body(hunt, "private static boolean fights(Monster m)") + body(hunt, "private Player holderOf(Monster m, boolean fights)") + body(hunt, "private AiHuntPick.Held heldBy(Player me, Player other, boolean fights)") + body(hunt, "private static boolean livingSide(Player other)") + body(hunt, "private AiHuntPick.Access pickAccess(Monster m, Player player)") + body(hunt, "private void takePick(Player player, Monster m)");
		final String by = body(hunt, "private AiHuntPick.Held heldBy(Player me, Player other, boolean fights)");
		rule(out, "socket: no search, no way check, no character read", !own.isEmpty() && !own.contains("World.") && !own.contains("canReach") && !own.contains("GeoEngine") && !own.contains("getPersona") && !own.contains("findTarget") && !own.contains("hasRanged"));
		rule(out, "a far choice is not given to the autoplay", own.contains("pick.hold().isSeen() && (me.calculateDistance2D(pick.mob()) <= AutoPlayConfig.AUTO_PLAY_LONG_RANGE)"));
		rule(out, "the autoplay takes only an open one", own.contains("(pickAccess(m, me) != AiHuntPick.Access.OPEN)"));
		rule(out, "only alone, no red name, no dungeon, no cursed weapon", body(hunt, "private boolean humanPick(Player player)").contains("AiHuntPick.on() && !player.isInParty() && (player.getKarma() <= 0) && (_dungeonUntil == 0) && !player.isCursedWeaponEquipped()"));
		rule(out, "a lab bot's monster is closed, and every one for a lab bot", ordered(by, "AiCraftLab.isLab(other.getName())", "AiQuestLab.is(other.getName())", "AiCraftLab.isLab(_bot.getName())", "AiQuestLab.is(_bot.getName())", "return AiHuntPick.Held.CLOSED;", "AiCombat.own(me, other)"));
		rule(out, "the bot's own side: a fighting bot is a mate, a living player's side is closed", ordered(by, "if (AiCombat.own(me, other))", "return fights && !livingSide(other) ? AiHuntPick.Held.MATE : AiHuntPick.Held.CLOSED;", "AiRival.dividesPlace("));
		rule(out, "a stranger's one only behind dividesPlace and quarrelHere, a living player's side is PLAYER", ordered(by, "if (!AiRival.dividesPlace(me.getLevel(), other.getLevel()) || !AiRival.quarrelHere(", "return AiHuntPick.Held.CLOSED;", "return livingSide(other) ? AiHuntPick.Held.PLAYER : AiHuntPick.Held.BOT;"));
		rule(out, "the side of a living player: himself, his party's bot, his companion", body(hunt, "private static boolean livingSide(Player other)").contains("return !AiBotManager.getInstance().isBot(other) || withLivingPlayer(other) || AiCompanion.serving(other.getName());"));
		// Round 3: the strike is decided in one place - after the free search of the hunt tick; the choice only remembers the holder.
		final String tick = body(hunt, "private void hunt(Player player, AiData.Zone zone)");
		rule(out, "the strike: decided once, after the free search, before engage", (count(hunt, "AiHuntPick.strikes(") == 1) && (count(hunt, ".upstart(") == 1) && (count(tick, "strikesUpstart(player)") == 1) && (count(hunt, "strikesUpstart(player)") == 1) && ordered(tick, "_pickHolder = null;", "findTarget(player, zone, SEEK_RANGE);", "if (strikesUpstart(player))", "return;", "engage(player, monster);"));
		rule(out, "the strike: the choice remembers the holder of a BOT / PLAYER monster only", ordered(body(hunt, "private Monster choosePick(Player player, List<Monster> found, ToDoubleFunction<Monster> extra, Predicate<Monster> high)"), "_pickHolder = null;", "if ((held == AiHuntPick.Held.BOT) || (held == AiHuntPick.Held.PLAYER))", "_pickHolder = holderOf("));
		rule(out, "who it fights - only AiBot.victimOf", own.contains("AiBot.victimOf(m)") && !own.contains("m.getTarget()"));
		final String find = body(hunt, "private Monster findTarget(Player player, AiData.Zone zone, int range)");
		rule(out, "findTarget: the kept choice first", ordered(find, "return kept.mob();", "World.getVisibleObjectsInRange(player"));
		rule(out, "findTarget: the wide range only for a bot alone and only for its own search", find.contains("final int reach = human && (range >= SEEK_RANGE) ? AiHuntPick.range() : range;") && hunt.contains("findTarget(player, zone, human && (m.getLevel() < (level - GREY_LEVELS)) ? SEEK_RANGE : ENGAGE_RANGE * 2)"));
		rule(out, "findTarget: the neighbours out of the one search", find.contains("human ? around(aggressive, m, CROWD_RANGE") && find.contains("human ? around(aggressive, m, PULL_ONE_RANGE") && (count(find, "World.getVisibleObjectsInRange(") == 3));
		rule(out, "findTarget: the spoil bonus only for who can spoil", find.contains("(spoils && AiData.isSpoilable(m.getId()) ? SPOIL_TARGET_BONUS : 0)") && find.contains("final boolean spoils = AiSpoilRule.canSpoil(player);") && !hunt.contains("getKnownSkill(AiFarm.SPOIL_SKILL)"));
		rule(out, "findTarget: the old order without the rule", ordered(find, "if (human)", "return choosePick(player, found, extra, high);", "found.sort(", "higherFirst(found, high)", "highChecked++ >= 5"));
		rule(out, "followPick: yields to the sweep and to another fight", ordered(body(hunt, "private boolean followPick(Player player, WorldObject target)"), "_reflex.sweeping()", "(target != null) && (target != m)", "engage(player, m);"));
		rule(out, "engage: a mystic with a live pet leaves its new choice to the socket (the pet first)", ordered(body(hunt, "private void engage(Player player, Monster monster)"), "pick.hold().see();", "if (!engaged(player, monster) && (AiTactics.shieldPet(player) != null))", "return;", "player.setTarget(monster);"));
		for (String head : List.of("void onDeath(Player player, String killer, int killerLevel, boolean escaped)", "void stopHunting()", "void onKill(Attackable mob)"))
		{
			rule(out, head + " frees the claim", body(hunt, head).contains("dropPick(\"\");"));
		}
		return out;
	}

	/** What AiRival.upstart asks before it starts the fight. */
	private static final String[] UPSTART =
	{
		"me.isDead() || holder.isDead()",
		"!quarrel(me, holder)",
		"_bot.getGoals().isOnTrip()",
		"_bot.getCombat().isGroupBusy()",
		"_bot.getCombat().isFighting()",
		"(feudOf(me) != null)",
		"(feudOf(holder) != null)",
		"me.isInParty() || holder.isInParty()",
		"(holder.getLevel() > me.getLevel())",
		"AiCombat.own(me, holder)",
		"AiCompanion.serving(_bot)",
		"AiCompanion.serving(holder.getName())",
		"AiCraftLab.isLab(_bot.getName())",
		"AiCraftLab.isLab(holder.getName())",
		"AiQuestLab.is(_bot.getName())",
		"AiQuestLab.is(holder.getName())",
		"AiConflict.yields(_bot, holder)",
		"((now - _lastDispute) < DISPUTE_GAP_MS)"
	};

	private static List<String> upstartGaps(String rival)
	{
		final List<String> out = new ArrayList<>();
		final String upstart = body(rival, "boolean upstart(Player me, Player holder)");
		final int start = upstart.indexOf("_lastDispute = now;");
		for (String guard : UPSTART)
		{
			final int at = upstart.indexOf(guard);
			if ((at < 0) || (at > start))
			{
				out.add(guard);
			}
		}
		if (!ordered(upstart, "_lastDispute = now;", "say(me, pick(", "attack(me, holder, \"занял моба, на которого шёл\");", "return true;"))
		{
			out.add("the pause, the words, the fight");
		}
		return out;
	}

	private static void wiring(Path src) throws Exception
	{
		System.out.println("--- the wiring by the text");
		final String hunt = Files.readString(src.resolve("AiHunt.java")).replace("\r\n", "\n");
		final String pick = Files.readString(src.resolve("AiHuntPick.java")).replace("\r\n", "\n");
		final List<String> broken = broken(hunt);
		check(broken.isEmpty(), _rules + " rules of the wiring hold" + (broken.isEmpty() ? "" : " - BROKEN: " + broken));
		check(!pick.contains("import org.l2jmobius") && !pick.contains("System.currentTimeMillis"), "AiHuntPick: no core classes, the clock comes from the caller");
		check(pick.contains("return AiLife.humanTargets();") && pick.contains("return AiLife.huntSearchRange();"), "AiHuntPick: the switch and the range are the keys of life.ini");
		final List<String> strangers = new ArrayList<>();
		try (var files = Files.list(src))
		{
			for (Path p : files.filter(f -> f.toString().endsWith(".java")).sorted(Comparator.naturalOrder()).toList())
			{
				final String name = p.getFileName().toString();
				if (!name.equals("AiHunt.java") && !name.equals("AiHuntPick.java") && java.util.regex.Pattern.compile("AiHuntPick\\.\\w+\\(").matcher(Files.readString(p)).find())
				{
					strangers.add(name);
				}
			}
		}
		check(strangers.isEmpty(), "only AiHunt calls AiHuntPick " + strangers);
		final String rival = Files.readString(src.resolve("AiRival.java")).replace("\r\n", "\n");
		final List<String> open = upstartGaps(rival);
		check(open.isEmpty(), "AiRival.upstart: " + UPSTART.length + " guards before the fight" + (open.isEmpty() ? "" : " - MISSING: " + open));
		for (String guard : UPSTART)
		{
			check(upstartGaps(rival.replace(guard, "")).contains(guard), "spoiled (no " + guard + ") - caught");
		}
		check(rival.split("\n").length <= 800, "AiRival.java stays within 800 lines (" + rival.split("\n").length + ")");
		spoil(hunt, "picked = ownPick(me, picked);", "", "the order of the rules");
		spoil(hunt, "(pickAccess(m, me) != AiHuntPick.Access.OPEN)", "false", "only an open one");
		spoil(hunt, "return !AiBotManager.getInstance().isBot(other) || withLivingPlayer(other)", "return withLivingPlayer(other)", "the side of a living player");
		spoil(hunt, " || AiCompanion.serving(other.getName());", ";", "the side of a living player");
		spoil(hunt, "return fights && !livingSide(other) ?", "return fights ?", "the bot's own side");
		spoil(hunt, "return livingSide(other) ? AiHuntPick.Held.PLAYER : AiHuntPick.Held.BOT;", "return AiHuntPick.Held.BOT;", "a living player's side is PLAYER");
		spoil(hunt, "if (strikesUpstart(player))", "if (false)", "the strike: decided once");
		spoil(hunt, "if ((held == AiHuntPick.Held.BOT) || (held == AiHuntPick.Held.PLAYER))", "if (true)", "the strike: the choice remembers");
		spoil(hunt, "if (!engaged(player, monster) && (AiTactics.shieldPet(player) != null))", "if (false)", "the pet first");
		spoil(hunt, "final int reach = human && (range >= SEEK_RANGE) ? AiHuntPick.range() : range;", "final int reach = human ? Math.max(range, AiHuntPick.range()) : range;", "only for its own search");
		spoil(hunt, "if (!AiRival.dividesPlace(me.getLevel(), other.getLevel()) || !AiRival.quarrelHere(", "if (!AiRival.quarrelHere(", "behind dividesPlace");
		spoil(hunt, "pick.hold().isSeen() && ", "", "a far choice");
		spoil(hunt, "human ? around(aggressive, m, CROWD_RANGE, o -> true) : ", "", "the neighbours out of the one search");
		spoil(hunt, "spoils && AiData.isSpoilable", "AiData.isSpoilable", "the spoil bonus");
		spoil(hunt, "return AiHuntPick.on() && !player.isInParty() &&", "return AiHuntPick.on() &&", "only alone");
	}

	private static void spoil(String hunt, String what, String by, String rule)
	{
		final String copy = hunt.replace(what, by);
		check(!copy.equals(hunt) && broken(copy).stream().anyMatch(b -> b.contains(rule)), "spoiled (" + what + ") - caught: " + rule);
	}
}
