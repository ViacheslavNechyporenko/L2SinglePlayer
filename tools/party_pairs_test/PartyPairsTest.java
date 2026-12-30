package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.l2jmobius.gameserver.aibots.AiPartyPairs.Board;
import org.l2jmobius.gameserver.aibots.AiPartyPairs.Member;
import org.l2jmobius.gameserver.aibots.AiPartyPairs.Plan;
import org.l2jmobius.gameserver.aibots.AiPartyPairs.Role;

/**
 * ADR-0108 harness (owner quiz 24.12, round 3): a party of bots splits into pairs (AiPartyPairs) - who is with whom, when all hit one target, the
 * plan (a pair keeps its monster, helps with a tough one, one new monster a plan), the board on its own clock, the wiring by the text of the
 * sources and spoiled copies the checks must catch. No game, no database, no KB. Argument: the folder of the module's sources.
 */
public class PartyPairsTest
{
	private static final long T = 1_000_000;
	private static final int LEADER = 100;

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
			numbers();
			pairs();
			splits();
			tough();
			plan();
			board();
			wiring(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			check(false, "an exception: " + t);
		}
		System.out.println(bad == 0 ? "PARTY PAIRS TEST ALL OK (" + ok + ")" : "PARTY PAIRS TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	private static void numbers()
	{
		System.out.println("--- the numbers");
		check((AiPartyPairs.SPLIT_FIGHTERS == 4) && (AiPartyPairs.PAIR_RANGE == 900) && (AiPartyPairs.LEASH == 1500), "from 4 fighters, a monster within 900 of the leader, 1500 at most");
		check((AiPartyPairs.TOUGH_MS == 15_000) && (AiPartyPairs.TOUGH_HP == 0.30) && (AiPartyPairs.STALE_MS == 10_000) && (AiPartyPairs.SEARCH_GAP_MS == 2_000), "tough 15 s / 30 %, the board 10 s, a search every 2 s");
	}

	// ---------------------------------------------------------------- the pairs

	/** M - melee, R - ranged, S - support; the first one is the leader; the ids 100, 101, ... */
	private static List<Member> party(String roles)
	{
		final List<Member> out = new ArrayList<>();
		for (int i = 0; i < roles.length(); i++)
		{
			final char c = roles.charAt(i);
			out.add(new Member(LEADER + i, c == 'M' ? Role.MELEE : c == 'R' ? Role.RANGED : Role.SUPPORT, i == 0));
		}
		return out;
	}

	private static void pairsAre(String roles, String expected, String what)
	{
		final String got = AiPartyPairs.pairs(party(roles)).toString();
		check(got.equals(expected), what + " (" + roles + "): " + got + (got.equals(expected) ? "" : " - expected " + expected));
	}

	private static void pairs()
	{
		System.out.println("--- the pairs");
		pairsAre("MRM", "[]", "3 fighters - no pairs");
		pairsAre("MRMSS", "[]", "3 fighters with a healer and a buffer - no pairs");
		pairsAre("MRMR", "[[100, 101], [102, 103]]", "4 fighters - two mixed pairs");
		pairsAre("RMMR", "[[100, 101], [102, 103]]", "a ranged leader takes the first melee one");
		pairsAre("MMMRR", "[[100, 103], [101, 104, 102]]", "5 fighters - the odd one joins the last pair");
		pairsAre("MMRMRMR", "[[100, 102], [101, 104], [103, 106, 105]]", "7 fighters - three pairs, the last of three");
		pairsAre("MMMMMRRRR", "[[100, 105], [101, 106], [102, 107], [103, 108, 104]]", "9 fighters - four pairs");
		pairsAre("MMMM", "[[100, 101], [102, 103]]", "only melee ones - two by two");
		pairsAre("MMMMM", "[[100, 101], [102, 103, 104]]", "5 melee ones - a pair and three");
		pairsAre("RRRRRR", "[[100, 101], [102, 103], [104, 105]]", "only ranged ones - two by two");
		pairsAre("MRRRR", "[[100, 101], [102, 103, 104]]", "one melee leader and four ranged ones");
		pairsAre("SMRMR", "[[101, 102], [103, 104]]", "a healer leads - he is in no pair, the first pair hits his monster");
		pairsAre("SMRM", "[]", "a healer leads three fighters - no pairs");
		pairsAre("MSRSMR", "[[100, 102], [104, 105]]", "the healer and the buffer are left out of the pairs");
		boolean same = true;
		boolean whole = true;
		final Random rnd = new Random(3);
		for (int i = 0; i < 2000; i++)
		{
			final StringBuilder roles = new StringBuilder();
			final int size = 1 + rnd.nextInt(9);
			int fighters = 0;
			for (int k = 0; k < size; k++)
			{
				final char c = "MRS".charAt(rnd.nextInt(3));
				fighters += c == 'S' ? 0 : 1;
				roles.append(c);
			}
			final List<Member> members = party(roles.toString());
			final List<List<Integer>> pairs = AiPartyPairs.pairs(members);
			final List<Member> mixed = new ArrayList<>(members);
			Collections.shuffle(mixed, rnd);
			same &= pairs.equals(AiPartyPairs.pairs(mixed));
			final Set<Integer> seen = new HashSet<>();
			int all = 0;
			boolean sizes = true;
			for (List<Integer> pair : pairs)
			{
				seen.addAll(pair);
				all += pair.size();
				sizes &= (pair.size() == 2) || (pair.size() == 3);
			}
			whole &= sizes && (seen.size() == all) && (all == (fighters < 4 ? 0 : fighters));
			whole &= pairs.isEmpty() || (roles.charAt(0) == 'S') || (pairs.get(0).get(0) == LEADER);
		}
		check(same, "2000 random parties: the order of the members does not matter");
		check(whole, "2000 random parties: every fighter in one pair of 2-3, the leader first, nobody else");
	}

	private static void splits()
	{
		System.out.println("--- when the party splits");
		check(AiPartyPairs.splits(4, false, false, false, false) && AiPartyPairs.splits(9, false, false, false, false), "4 and 9 fighters on a hunt - split");
		check(!AiPartyPairs.splits(3, false, false, false, false), "3 fighters - one target");
		check(!AiPartyPairs.splits(9, true, false, false, false), "a living player in the party - one target");
		check(!AiPartyPairs.splits(9, false, true, false, false), "a Seven Signs dungeon - one target");
		check(!AiPartyPairs.splits(9, false, false, true, false), "a raid - one target");
		check(!AiPartyPairs.splits(9, false, false, false, true), "monsters press the party - one target");
		check(AiPartyPairs.whyNot(4, false, false, false, false).isEmpty() && !AiPartyPairs.whyNot(4, false, false, false, true).isEmpty(), "the reason is named exactly when it does not split");
	}

	private static void tough()
	{
		System.out.println("--- a tough monster");
		check(AiPartyPairs.tough(T, T + 15_000, 0.31), "15 s and 31 % left - tough");
		check(!AiPartyPairs.tough(T, T + 14_999, 1), "less than 15 s - not yet");
		check(!AiPartyPairs.tough(T, T + 60_000, 0.30), "30 % left - dies soon anyway");
	}

	// ---------------------------------------------------------------- the plan

	/** The world of the plan: the id of a living monster -> its HP share. */
	private static final Map<Integer, Double> WORLD = new HashMap<>();

	private static Plan plan(List<List<Integer>> pairs, int leaderMob, Board old, long now)
	{
		return AiPartyPairs.plan(pairs, leaderMob, old, WORLD::containsKey, id -> WORLD.getOrDefault(id, 0.0), now);
	}

	private static void plan()
	{
		System.out.println("--- the plan");
		final List<List<Integer>> three = AiPartyPairs.pairs(party("MRMRMR")); // [100,101] [102,103] [104,105]
		WORLD.clear();
		WORLD.put(1, 1.0);
		WORLD.put(2, 1.0);
		WORLD.put(3, 1.0);
		Plan p = plan(three, 1, null, T);
		check(p.mobs().equals(List.of(1, 0, 0)) && (p.needs() == 1), "the first plan: the leader's pair on his monster, one pair needs a new one - the first of the two");
		Board b = p.board(T);
		check((b.mobOf().get(100) == 1) && (b.mobOf().get(101) == 1) && !b.mobOf().containsKey(102) && !b.mobOf().containsKey(104), "no monster yet - not on the board: the pair hits the leader's one as before");
		p = p.with(2, T);
		check(p.mobs().equals(List.of(1, 2, 0)) && (p.needs() == -1), "the one found goes to the pair that needed it");
		check(p.with(3, T).mobs().equals(List.of(1, 2, 0)), "nobody needs - nothing is given");
		check(plan(three, 1, null, T).with(0, T).mobs().equals(List.of(1, 0, 0)), "nothing found - the pair stays with the leader");
		b = p.board(T);
		p = plan(three, 1, b, T + 3000);
		check(p.mobs().equals(List.of(1, 2, 0)) && (p.needs() == 2), "3 s later: the second pair keeps its monster, the third one needs");
		check((p.since().get(1) == T) && (p.since().get(2) == T), "the clocks go on");
		p = p.with(3, T + 3000);
		b = p.board(T + 3000);
		check((b.since().get(3) == (T + 3000)) && (b.mobOf().get(105) == 3), "the new one - its clock from now, both of the pair read it");
		// The second pair's monster dies; nothing is tough yet - a new one.
		WORLD.remove(2);
		p = plan(three, 1, b, T + 9000);
		check(p.mobs().equals(List.of(1, 0, 3)) && (p.needs() == 1) && !p.since().containsKey(2), "its monster is dead, none is tough - the pair needs a new one");
		// Later both others are tough; the older one is helped.
		p = plan(three, 1, b, T + 20_000);
		check(p.mobs().equals(List.of(1, 1, 3)) && (p.needs() == -1), "done, and the leader's monster fights 20 s with all its HP - the pair helps there");
		WORLD.put(1, 0.2);
		p = plan(three, 1, b, T + 20_000);
		check(p.mobs().equals(List.of(1, 3, 3)) && (p.needs() == -1), "the leader's one is almost dead - it helps the third pair (17 s, all its HP)");
		check(p.board(T + 20_000).since().get(3) == (T + 3000), "helping does not start its clock anew");
		WORLD.put(3, 0.1);
		p = plan(three, 1, b, T + 20_000);
		check((p.mobs().get(1) == 0) && (p.needs() == 1), "both almost dead - a new one, no help");
		// The leader between two monsters.
		WORLD.put(3, 0.9);
		p = plan(three, 0, b, T + 20_000);
		check(p.mobs().equals(List.of(3, 3, 3)) && (p.needs() == -1), "the leader without a target - his pair helps with a tough one too");
		WORLD.put(3, 0.1);
		p = plan(three, 0, b, T + 20_000);
		check((p.mobs().get(0) == 0) && (p.needs() == 1), "none is tough - the leader looks for his own himself: the pair that needs is another one");
		check(plan(three, 77, b, T + 20_000).mobs().get(0) == 0, "the leader's target is a corpse - none");
		// The leader changes his target: the old one is left by his pair only.
		WORLD.put(4, 1.0);
		p = plan(three, 4, b, T + 9000);
		check((p.mobs().get(0) == 4) && (p.since().get(4) == (T + 9000)) && !p.since().containsKey(1), "the leader's new target - his pair follows, the clock from now");
		// One pair a plan, whatever the number of the free ones.
		final List<List<Integer>> four = AiPartyPairs.pairs(party("MMMMRRRR"));
		p = plan(four, 4, null, T);
		check((four.size() == 4) && p.mobs().equals(List.of(4, 0, 0, 0)) && (p.needs() == 1), "three free pairs - one search a plan");
		// The pairs are made anew (a member fell): the monster stays with those who hit it.
		WORLD.put(2, 1.0);
		final Board two = plan(AiPartyPairs.pairs(party("MRMRM")), 4, null, T).with(2, T).board(T);
		final List<Member> left = new ArrayList<>(party("MRMRM"));
		left.remove(2);
		p = plan(AiPartyPairs.pairs(left), 4, two, T + 3000);
		check((p.mobs().get(1) == 2) && (p.needs() == -1), "a member fell - the pair of the others keeps the monster");
		// The same clock: the answer does not depend on the order of the map.
		WORLD.clear();
		WORLD.put(8, 1.0);
		WORLD.put(9, 1.0);
		final Board twins = new Board(T, Map.of(100, 9, 101, 9, 102, 8, 103, 8), Map.of(9, T, 8, T));
		check(plan(three, 9, twins, T + 20_000).mobs().equals(List.of(9, 8, 8)), "two tough ones of one age - the smaller id");
		check(AiPartyPairs.text(plan(three, 9, twins, T + 1000), id -> "p" + id, id -> "mob" + id).equals("p100 + p101 -> mob9; p102 + p103 -> mob8; p104 + p105 -> the leader's monster"), "the words of the debug line");
	}

	// ---------------------------------------------------------------- the board

	private static void board()
	{
		System.out.println("--- the board");
		AiPartyPairs.clear(LEADER);
		check((AiPartyPairs.mobOf(LEADER, 101, T) == 0) && !AiPartyPairs.assigned(LEADER, 1, T) && !AiPartyPairs.busy(LEADER, T), "no board - nothing");
		final Map<Integer, Integer> mobs = new HashMap<>(Map.of(100, 1, 101, 1, 102, 2));
		final Map<Integer, Long> since = new HashMap<>(Map.of(1, T, 2, T));
		AiPartyPairs.publish(LEADER, new Board(T, mobs, since));
		mobs.put(101, 99);
		since.clear();
		check((AiPartyPairs.mobOf(LEADER, 101, T) == 1) && (AiPartyPairs.mobOf(LEADER, 102, T) == 2) && (AiPartyPairs.mobOf(LEADER, 105, T) == 0), "a member reads its monster, a member without one - 0; the board is a copy");
		check(AiPartyPairs.assigned(LEADER, 1, T) && AiPartyPairs.assigned(LEADER, 2, T) && !AiPartyPairs.assigned(LEADER, 3, T) && AiPartyPairs.busy(LEADER, T), "the monsters of the pairs, the leader's too");
		check(AiPartyPairs.mobOf(LEADER + 1, 101, T) == 0, "another leader - another board");
		check((AiPartyPairs.mobOf(LEADER, 101, T + 9_999) == 1) && (AiPartyPairs.mobOf(LEADER, 101, T + 10_000) == 0) && !AiPartyPairs.assigned(LEADER, 1, T + 10_000) && !AiPartyPairs.busy(LEADER, T + 10_000) && (AiPartyPairs.board(LEADER, T + 10_000) == null), "not renewed for 10 s - there is none (the leader sits, loots, is dead)");
		for (int i = 0; i < 300; i++)
		{
			AiPartyPairs.publish(5000 + i, new Board(T, Map.of(), Map.of()));
		}
		AiPartyPairs.publish(LEADER, new Board(T + 60_000, Map.of(100, 1), Map.of(1, T)));
		check((AiPartyPairs.boards() == 1) && (AiPartyPairs.mobOf(LEADER, 100, T + 60_000) == 1), "300 boards nobody renews are gone with the next one - nothing leaks");
		AiPartyPairs.clear(LEADER);
		check((AiPartyPairs.boards() == 0) && (AiPartyPairs.mobOf(LEADER, 100, T + 60_000) == 0), "cleared - the party hits one target at once");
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

	private static int _rules;

	private static void rule(List<String> out, String name, boolean holds)
	{
		_rules++;
		if (!holds)
		{
			out.add(name);
		}
	}

	private static List<String> broken(Map<String, String> src)
	{
		final List<String> out = new ArrayList<>();
		final String hunt = src.get("AiHunt.java");
		rule(out, "findThreat: the pair's monster before the peel and the leader's target", ordered(body(src.get("AiBot.java"), "Creature findThreat(Player leader)"), "AiHunt.pairMob(player, leader)", "_hunt.unshared(player, _hunt.pressing(player)).isEmpty()", "AiHunt.petLeads(player, ofPair) ? null : ofPair", "AiCombat.peelTarget(", "AiAssist.monster(player, leader)"));
		final String goals = src.get("AiGoals.java");
		rule(out, "idleHunt: the target stays while the pair has a monster, a tired one sits", ordered(body(goals, "private boolean idleHunt(Player me, Player leader, boolean pick)"), "if (AiHunt.pairMob(me, leader) != null)", "pick || _assistResting || (_bot.getHunt().manaStep(me) == AiMana.Step.SIT)", "_bot.setHunting(true);", "return true;", "supportOnly()"));
		rule(out, "leaderTick: idleHunt before the target is cleared", ordered(body(goals, "private void leaderTick(Player me)"), "if (idleHunt(me, leader, false))", "_bot.clearTarget();"));
		rule(out, "assistPick: a living member's word, then the pair, then the leader", ordered(body(hunt, "static Creature assistPick(Player me, Creature core)"), "AiAssist.giver(me)", "final Monster ofPair = pairMob(me, leader);", "return ofPair;", "final Creature led = AiAssist.monster(me, leader);", "return tooStrong(me, led) ? null : led;"));
		rule(out, "pressTarget: the pair's monster instead of the leader's target", ordered(body(hunt, "Monster pressTarget(Player me, List<Monster> press, WorldObject keep)"), "final Monster ofPair = member ? pairMob(me, leader) : null;", "leaderTarget = ofPair != null ? ofPair : member ? leader.getTarget() : null;", "choosePress("));
		rule(out, "findTarget: the skipped monsters in the filter", ordered(body(hunt, "private Monster findTarget(Player player, AiData.Zone zone, int range)"), "World.getVisibleObjectsInRange(player, Monster.class, reach", "!_pairSkip.contains(m.getObjectId())", "// R4-fix P3"));
		final String socket = body(hunt, "Creature autoPlayTarget(Player me, Creature core)");
		rule(out, "socket: another pair's monster is not given, the pet first", ordered(socket, "assistPick(me, core)", "unshared(me, pressing(me))", "otherPair(me, om)", "return null;", "petFirst(me, fatFirst(me, picked))"));
		final String mob = body(hunt, "static Monster pairMob(Player me, Player leader)") + body(hunt, "static boolean otherPair(Player me, Monster m)");
		rule(out, "pairMob / otherPair: O(1), behind the switch, only of a bot leader of the party", mob.contains("AiPartyPairs.on()") && mob.contains("(party.getLeader() != leader) || !AiBotManager.getInstance().isBot(leader)") && mob.contains("World.findObject(id)") && !mob.contains("getVisibleObjects") && !mob.contains("canReach") && !mob.contains("GeoEngine"));
		rule(out, "hunt: the pairs before the press, the press only without them", ordered(body(hunt, "private void hunt(Player player, AiData.Zone zone)"), "pressing(player);", "final boolean paired = pairTick(player, zone, press);", "if (!paired && !press.isEmpty())", "paired && AiPartyPairs.busy("));
		final String tick = body(hunt, "private boolean pairTick(Player player, AiData.Zone zone, List<Monster> press)");
		rule(out, "pairTick: the switch first, then the leader of the hunt, no party quest", ordered(tick, "_pairSkip = Set.of();", "if (!AiPartyPairs.on())", "return false;", "!_bot.getGroup().leadsHunt() || _bot.getQuest().isPartyQuest()", "party.getMembers()"));
		rule(out, "pairTick: the reasons not to split - and the board is cleared", ordered(tick, "AiPartyPairs.whyNot(fighters, AiGroup.humanIn(party) != null, _dungeonUntil > 0, AiRaid.busy(_bot), loose)", "AiPartyPairs.clear(me);", "return false;", "AiPartyPairs.plan("));
		rule(out, "pairTick: one search, not oftener than the gap, without the monsters of the plan", ordered(tick, "(plan.needs() >= 0) && ((now - _pairSearchAt) >= AiPartyPairs.SEARCH_GAP_MS)", "_pairSkip = new HashSet<>(plan.since().keySet());", "findTarget(player, zone, AiPartyPairs.PAIR_RANGE)", "AiPartyPairs.publish(me,", "AiHuntPick.claim(id, _bot.getName(), now);", "_pairSkip.remove(plan.mobs().get(0));") && (tick.split("findTarget\\(", -1).length == 2));
		rule(out, "defendPets: another pair's monster is not the leader's business", body(hunt, "private boolean defendPets(Player player)").contains("if (!otherPair(player, m) &&"));
		// The review of 25.12: a member whose pair waits for a new monster hits the leader's one - not the ones of the other pairs.
		rule(out, "waiting pair: no peel, no pet's threat and no press of another pair's monster", ordered(body(src.get("AiBot.java"), "Creature findThreat(Player leader)"), "(peel != null) && !AiHunt.otherPair(player, peel)", "(onPet != null) && !AiHunt.otherPair(player, onPet)", "press.removeIf(m -> AiHunt.otherPair(player, m));", "_hunt.pressTarget(player, press,"));
		rule(out, "unshared: a member without a pair's monster loses the other pairs' ones", ordered(body(hunt, "List<Monster> unshared(Player me, List<Monster> press)"), "if ((leader != me) && (pairMob(me, leader) == null))", "press.removeIf(m -> otherPair(me, m));", "return press;", "AiPartyPairs.assigned(leader.getObjectId(), m.getObjectId(), now)"));
		rule(out, "pairTick: the leader's own search leaves out the monsters no pair could reach", ordered(tick, "_pairSkip.remove(plan.mobs().get(0));", "_pairSkip.addAll(_pickIgnore.keySet());", "return true;") && (tick.split("_pairSkip\\.addAll\\(_pickIgnore\\.keySet\\(\\)\\);", -1).length == 3));
		return out;
	}

	private static void wiring(Path dir) throws Exception
	{
		System.out.println("--- the wiring by the text");
		final Map<String, String> src = new LinkedHashMap<>();
		for (String f : List.of("AiHunt.java", "AiBot.java", "AiGoals.java"))
		{
			src.put(f, Files.readString(dir.resolve(f)).replace("\r\n", "\n"));
		}
		final List<String> broken = broken(src);
		check(broken.isEmpty(), _rules + " rules of the wiring hold" + (broken.isEmpty() ? "" : " - BROKEN: " + broken));
		final String own = Files.readString(dir.resolve("AiPartyPairs.java")).replace("\r\n", "\n");
		check(!own.contains("import org.l2jmobius") && !own.contains("System.currentTimeMillis") && own.contains("return AiLife.partyPairs();"), "AiPartyPairs: no core classes, the clock from the caller, the switch - the key of life.ini");
		final List<String> writers = new ArrayList<>();
		try (var files = Files.list(dir))
		{
			for (Path p : files.filter(f -> f.toString().endsWith(".java")).sorted(Comparator.naturalOrder()).toList())
			{
				final String name = p.getFileName().toString();
				if (!name.equals("AiHunt.java") && !name.equals("AiPartyPairs.java") && java.util.regex.Pattern.compile("AiPartyPairs\\.(publish|clear|plan)\\(").matcher(Files.readString(p)).find())
				{
					writers.add(name);
				}
			}
		}
		check(writers.isEmpty(), "one writer of the board - AiHunt " + writers);
		spoil(src, "AiBot.java", "AiHunt.pairMob(player, leader)", "null", "findThreat");
		spoil(src, "AiBot.java", "AiHunt.petLeads(player, ofPair) ? null : ofPair", "ofPair", "findThreat");
		spoil(src, "AiGoals.java", "if (AiHunt.pairMob(me, leader) != null)", "if (false)", "idleHunt");
		spoil(src, "AiHunt.java", "			return ofPair; // ", "			// ", "assistPick");
		spoil(src, "AiHunt.java", "ofPair != null ? ofPair : member ?", "member ?", "pressTarget");
		spoil(src, "AiHunt.java", "!_pairSkip.contains(m.getObjectId()) && ", "", "findTarget");
		spoil(src, "AiHunt.java", "unshared(me, pressing(me))", "pressing(me)", "socket");
		spoil(src, "AiHunt.java", "if (!paired && !press.isEmpty())", "if (!press.isEmpty())", "hunt: the pairs");
		spoil(src, "AiHunt.java", "_dungeonUntil > 0, AiRaid.busy(_bot), loose)", "false, false, loose)", "pairTick: the reasons");
		spoil(src, "AiHunt.java", "if (!otherPair(player, m) && ", "if (", "defendPets");
		spoil(src, "AiBot.java", "(peel != null) && !AiHunt.otherPair(player, peel)", "(peel != null)", "waiting pair");
		spoil(src, "AiBot.java", "(onPet != null) && !AiHunt.otherPair(player, onPet)", "(onPet != null)", "waiting pair");
		spoil(src, "AiBot.java", "press.removeIf(m -> AiHunt.otherPair(player, m));", "", "waiting pair");
		spoil(src, "AiHunt.java", "press.removeIf(m -> otherPair(me, m));", "", "unshared: a member");
		spoil(src, "AiHunt.java", "_pairSkip.addAll(_pickIgnore.keySet()); // ...", "// ...", "pairTick: the leader's own search");
	}

	private static void spoil(Map<String, String> src, String file, String what, String by, String rule)
	{
		final Map<String, String> copy = new HashMap<>(src);
		copy.put(file, src.get(file).replace(what, by));
		check(!copy.get(file).equals(src.get(file)) && broken(copy).stream().anyMatch(b -> b.startsWith(rule)), "spoiled " + file + " (" + what.trim() + ") - caught: " + rule);
	}
}
